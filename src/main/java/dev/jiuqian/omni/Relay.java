package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ae2s.AeBridge;
import dev.jiuqian.omni.integration.ports.ResourcePort;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import java.util.*;
import java.math.BigInteger;

/** Internal resource port of a mounted channel. Lifecycle and persistence belong to the clip. */
final class Relay {
    FreightScheduler.Route route;
    Relay prev,next;
    int bucket=-1;
    private long earliest;
    private float backoff;
    private boolean progressed;
    private long lastDirty=Long.MIN_VALUE;
    private List<Relay> candidates;
    ItemPort.Sweep sweep;
    UUID owner;
    final Clip mount;
    final Matrix.Lane lane;
    final int medium;
    private WorldServer world;
    private BlockPos pos;
    String resource = "";
    NBTTagCompound bulk;
    private NBTTagCompound unidentified;
    EnumFacing face = EnumFacing.DOWN;
    boolean source, across, ae, fault, returning;
    ItemStack sample = ItemStack.EMPTY, pending = ItemStack.EMPTY;
    int cursor;
    private int splitStart, scan, tried, slotStep, keyStep;
    private boolean moreTargets;
    private static final int PAGE=64, ATTEMPTS=8;
    int rank;
    private int rotation;
    int nativeCursor;
    // Native parcels store a one-unit key and a separate quantity. Never stuff a long into ItemStack.Count.
    long nativeAmount;
    int energy;
    private boolean busy;

    Relay(Clip mount,Matrix.Lane lane,int medium){
        this.mount=mount;
        this.lane=lane;
        this.medium=medium;
    }

    void attach(WorldServer world){this.world=world;pos=mount.anchor();}
    void detach(){
        FreightScheduler.leave(this);
        world=null;
        if(candidates!=null)candidates.clear();
    }

    void reindex(){
        FreightScheduler.leave(this);
        if(candidates!=null)candidates.clear();
        if(world==null||owner==null||fault)return;
        if(lane.running(this)){
            var book=NetworkBook.get(world);
            UUID network=mount.matrix.net;
            if(book!=null&&book.canUse(network,owner)){
                var redirect=source?book.bridge(mount.matrix.id(),lane.index,network,owner):null;
                var key=redirect==null?new FreightScheduler.Key(network,lane.index,medium)
                        :new FreightScheduler.Key(redirect.network(),redirect.lane(),medium);
                route=FreightScheduler.join(this,key);
            }
        }
        if(source&&(route!=null||lane.repairing||lane.recipe.uses(medium)))connectionsChanged();
    }

    private boolean driver(){
        return !lane.recipe.uses(medium)||lane.recipe.driver()==medium;
    }

    private boolean scheduled(){
        if(world==null||!source||fault||!driver())return false;
        if(lane.repairing)return returning || lane.recipe.uses(medium)&&lane.ledger.returning&&!lane.ledger.fault;
        if(lane.recipe.uses(medium)){
            if(lane.ledger.fault)return false;
            for(Relay r:lane.peers)if(lane.recipe.uses(r.medium)&&(r.route==null||r.route.receivers.isEmpty()))return false;
        }
        return route!=null&&!route.receivers.isEmpty();
    }

    void connectionsChanged(){
        if(lane.recipe.uses(medium)&&!driver()){
            lane.peers[lane.recipe.driver()].connectionsChanged();
            return;
        }
        backoff=0;
        scan=tried=slotStep=keyStep=0;
        if(scheduled()){
            long wait=earliest-FreightScheduler.clock();
            if(earliest==0)wait=1+Math.floorMod(pos.hashCode()+31*lane.index+medium,lane.delay);
            FreightScheduler.schedule(this,(int)Math.clamp(wait,1,lane.delay));
        }else{
            FreightScheduler.cancel(this);
            if(route!=null&&source&&!lane.repairing)lane.note(medium,"no_target");
        }
    }

    void runDue(long tick){
        if(!scheduled())return;
        progressed=moreTargets=false;
        try{
            if(live()&&Clip.usable(world,target()))dispatch();
        }catch(RuntimeException|LinkageError problem){
            fault=true;save();
            Omni.log.error("Stopped transfer at {} on channel {}",target(),lane.index+1,problem);
        }finally{
            if(sweep!=null)sweep.clear();
            if(candidates!=null)candidates.clear();
        }
        if(lane.repairing)lane.finishRepair();
        if(!scheduled())return;
        int interval=lane.delay;
        earliest=tick+interval;
        if(progressed){
            backoff=Math.max(interval,backoff/3f);
        }else if(!moreTargets){
            int ceiling=medium==2?5:40;
            backoff=Math.min(ceiling,backoff<=interval?Math.max(interval+.1f,(interval+1.05f)/1.3f):backoff*1.3f);
        }
        FreightScheduler.schedule(this,moreTargets?interval:Math.max(interval,(int)backoff));
    }

    void recipeProgress(){lane.peers[lane.recipe.driver()].progressed=true;}

    void save() {
        // No comparator side effects for an internal, non-exposed parcel.
        mount.cargoChanged();
        if(world!=null&&lastDirty!=FreightScheduler.clock()&&world.isBlockLoaded(pos,false)){
            world.getChunk(pos).markDirty();lastDirty=FreightScheduler.clock();
        }
    }

    boolean hasBulk(){return bulk!=null&&!bulk.isEmpty();}
    private boolean unknown(){return unidentified!=null&&!unidentified.isEmpty();}
    boolean hasCargo(){return energy>0||nativeAmount>0||!pending.isEmpty()||hasBulk()||unknown();}
    long quantity(){
        if(nativeAmount>0)return nativeAmount;
        return switch(medium){
            case 0->pending.getCount();
            case ResourcePort.ENERGY->energy;
            default->hasBulk()?bulk.getInteger("Amount"):0;
        };
    }
    BlockPos target(){return mount.host();}
    EnumFacing accessFace(){return face;}

    boolean live() {
        return world!=null && DimensionManager.getWorld(world.provider.getDimension())==world
                && world.isBlockLoaded(pos) && mount.isAddedToWorld() && !mount.isDead;
    }

    boolean canReach(Relay dest) {
        return route!=null && route==dest.route && !dest.source && !dest.fault && !dest.busy
                && (world==dest.world || across&&dest.across)
                && (world!=dest.world || !target().equals(dest.target()))
                && dest.live() && dest.signal();
    }

    boolean signal() {
        return lane.redstone == 0 || (world.isAreaLoaded(target(),1,false) && lane.powered());
    }

    private int priority() { return lane.priority; }
    private double distance(Relay dest) { return world == dest.world ? pos.distanceSq(dest.pos) : Double.MAX_VALUE; }

    List<Relay> recipients() {
        List<Relay> group=route==null?List.of():route.ranked;
        if(group.isEmpty())return List.of();
        if(group.size()==1)return canReach(group.getFirst())?group:List.of();
        int len=group.size(),start=scan<len?scan:0;
        if(candidates==null)candidates=new ArrayList<>(Math.min(len,PAGE));
        List<Relay> sinks=candidates;
        sinks.clear();
        int mode=lane.distribution;
        int offset=mode==3||mode==4?Math.floorMod(rotation,len):0;
        for(int i=start;i<Math.min(start+PAGE,len);i++){
            Relay dest=group.get((offset+i)%len);
            if(canReach(dest))sinks.add(dest);
        }
        scan=start;
        if(!sinks.isEmpty()&&mode==3){
            Collections.rotate(sinks,-Math.floorMod(splitStart,sinks.size()));
            sinks.sort(Comparator.comparingInt(Relay::priority).reversed());
        }
        if(mode==1)sinks.sort(Comparator.comparingDouble(this::distance).thenComparing(Comparator.comparingInt(Relay::priority).reversed()));
        if(mode==2)sinks.sort(Comparator.comparing((Relay d)->world!=d.world).thenComparing(Comparator.comparingDouble(this::distance).reversed()));
        // Keep the ordering stable across bounded attempts, including nearest/farthest order.
        if(tried>=sinks.size())tried=0;
        if(tried>0)Collections.rotate(sinks,-tried);
        return sinks;
    }

    int attempts(List<Relay> sinks){
        int available=sinks.size()-tried;
        return lane.distribution==3&&!lane.recipe.uses(medium)?available:Math.min(ATTEMPTS,available);
    }

    int nextPage(int size){
        int start=nativeCursor;
        nativeCursor+=size;
        return start;
    }

    private static int commonStep(int step,int examined){
        return examined>0&&(step==0||examined<step)?examined:step;
    }

    private void finishSearch(){
        cursor+=slotStep;
        nativeCursor+=keyStep;
        slotStep=keyStep=0;
        scan=tried=0;
    }

    /** Resume behind blocked targets, not at the head of a full priority queue every tick. */
    void blocked(List<Relay> sinks,int attempts){
        tried+=attempts;
        if(tried<sinks.size()){
            moreTargets=true;
            return;
        }
        tried=0;
        scan+=PAGE;
        if(route!=null&&scan<route.ranked.size())moreTargets=true;
        else finishSearch();
    }

    void selected(Relay dest){
        tried=slotStep=keyStep=0;
        if(route!=null&&!route.ranked.isEmpty()){
            int size=route.ranked.size();
            if(lane.distribution==4)rotation=(dest.rank+1)%size;
            if(lane.distribution==3){
                splitStart++;
                if(size>PAGE)rotation=(rotation+scan+PAGE)%size;
            }
        }
        scan=0;
    }

    private void dispatch() {
        if(busy)return;
        if(returning){restore();return;}
        if(!signal()&&!lane.ledger.returning){lane.note(medium,"redstone");return;}
        if(lane.recipe.uses(medium)){
            if(lane.recipe.driver()==medium)RecipeTransfer.tick(this,lane);
            return;
        }
        List<Relay> sinks=recipients();
        if(sinks.isEmpty()){blocked(sinks,0);lane.note(medium,"no_target");return;}
        int mode=lane.distribution;
        lane.note(medium,hasCargo()?"escrow":"blocked");
        BigInteger budget=lane.budget(medium);
        int visits=attempts(sinks);
        // A call moves a legal stack, one Forge parcel or one native long-sized key.
        // Bound the work even when a creative source and receiver both have unlimited capacity.
        int calls=0,checked=0;
        Relay firstDelivery=null;
        if(ae&&medium==0)cursor=0;
        int firstSlot=cursor,firstKey=nativeCursor;
        if(medium==0&&sweep==null)sweep=new ItemPort.Sweep();
        for(int i=0;i<visits && budget.signum()>0 && !fault && calls<128;i++){
            Relay dest=sinks.get(i);
            BigInteger share=budget;
            if(mode==3&&!hasCargo()){
                int left=visits-i;
                share=budget.add(BigInteger.valueOf(left-1)).divide(BigInteger.valueOf(left))
                        .max(BigInteger.valueOf(batch())).min(budget);
            }
            BigInteger allocated=share;
            boolean buffered=hasCargo();
            checked++;
            ItemPort.Window window=medium==0?sweep.window:null;
            if(window!=null)window.reset();
            NativeFreight direct=ae&&dest.ae&&Loader.isModLoaded("ae2")?new NativeFreight():null;
            while(share.signum()>0&&calls<128&&!fault&&canReach(dest)){
                if(nativeAmount>0&&direct==null)break;
                long quota=direct!=null?Policy.nativeSlice(share):Policy.slice(share);
                calls++;
                long moved=transfer(dest,quota,window,direct);
                if(moved<=0)break;
                share=share.subtract(BigInteger.valueOf(moved));
                // A partially acknowledged transfer must stay in escrow until the next pass.
                if(hasCargo())break;
                if(direct!=null){
                    if(!direct.more())break;
                    continue;
                }
                if(moved<quota&&medium!=0)break;
                if(window!=null){
                    window.accept(Math.toIntExact(moved));
                    if(window.limited&&window.remaining==0)break;
                }
            }
            // Settle once per recipient. Per-stack escrow still records each real write.
            boolean delivered=share.compareTo(allocated)<0;
            if(delivered){
                BigInteger accepted=allocated.subtract(share);
                budget=budget.subtract(accepted);
                lane.count(medium,accepted);
                dest.lane.count(medium,accepted);
                progressed=true;
                if(firstDelivery==null)firstDelivery=dest;
            }else if(firstDelivery==null){
                // Try the same source page against every candidate before advancing. Advancing
                // both cursors together can permanently skip complementary source/sink pairs.
                slotStep=commonStep(slotStep,cursor-firstSlot);
                keyStep=commonStep(keyStep,nativeCursor-firstKey);
                cursor=firstSlot;nativeCursor=firstKey;
            }
            if(hasCargo()&&(!buffered||delivered)||delivered&&mode==4||sweep!=null&&sweep.absent())break;
        }
        if(firstDelivery!=null)selected(firstDelivery);
        else if(sweep!=null&&sweep.absent())finishSearch();
        else blocked(sinks,checked);
    }

    boolean matches(ItemStack item) { return !NetworkBlacklist.item(item)&&lane.bank.matches(item); }
    boolean matches(NBTTagCompound parcel) { return !NetworkBlacklist.resource(medium,parcel)&&lane.bank.matches(medium,parcel); }
    int batch() { return lane.batchByKind[medium]; }

    private long transfer(Relay dest,long allowance,ItemPort.Window window,NativeFreight direct) {
        busy = dest.busy = true;
        try {
            if(direct!=null)return direct.route(this,dest,allowance);
            int quota=Math.toIntExact(allowance);
            if(medium==ResourcePort.ENERGY)return EnergyPort.route(this,dest,quota);
            if(medium!=0)return BulkPort.route(this,dest,quota);
            TileEntity srcTile = pending.isEmpty() ? targetTile() : null;
            ItemStack requested=window.remaining>0?window.key:dest.sample;
            IItemHandler from=srcTile==null?null:ae&&!requested.isEmpty()
                    ?endpointFor(srcTile,accessFace(),requested):sweep.source(this,srcTile);
            if (from == null && pending.isEmpty()) return 0;
            TileEntity dstTile = dest.targetTile();
            if (dstTile == null || dstTile == srcTile) return 0;
            return Dispatch.once(new ItemPort(this,dest,srcTile,dstTile,from,window),pending,quota);
        } catch (RuntimeException | LinkageError e) {
            // A throwing mod may have committed a write. Never replay an ambiguous parcel.
            fault = true;
            save();
            Omni.log.error("Relay stopped at {}:{}; inspect endpoints before recovery",
                    world.provider.getDimension(), pos, e);
            return 0;
        } finally {
            busy = dest.busy = false;
        }
    }

    TileEntity targetTile() {
        // Leave a margin for vanilla double-chest adjacency checks.
        return world!=null&&world.isAreaLoaded(target(),1,false)?mount.hostTile():null;
    }

    IItemHandler endpoint(TileEntity tile) {return endpoint(tile,accessFace());}
    IItemHandler endpointFor(TileEntity tile,EnumFacing side,ItemStack exact) {
        if(!ae)return endpoint(tile,side);
        if(!Loader.isModLoaded("ae2")||exact.isEmpty()||!sample.isEmpty()&&!ItemPort.equal(sample,exact))return null;
        return AeBridge.open(tile,side,owner,exact);
    }

    IItemHandler endpoint(TileEntity tile,EnumFacing side) {
        if (ae) return Loader.isModLoaded("ae2") ?
                (sample.isEmpty()?AeBridge.openAny(tile,side,owner,nativeCursor):AeBridge.open(tile,side,owner,sample)) : null;
        return tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side);
    }

    static boolean compatible(TileEntity tile, EnumFacing side, UUID user) {
        return tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side)
                || tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side)
                || tile.hasCapability(CapabilityEnergy.ENERGY, side)
                || ResourcePort.open(tile, side, user, 3, false, "") != null
                || (Loader.isModLoaded("ae2") && AeBridge.hasAccess(tile, side, user));
    }

    void quarantine(NBTTagCompound extra){
        if(!extra.isEmpty()){
            if(unidentified==null)unidentified=new NBTTagCompound();
            unidentified.setTag("BulkExtra",extra.copy());fault=true;save();
        }
    }

    void quarantine(ItemStack extra) {
        if(!extra.isEmpty()){
            NBTTagCompound held=extra.serializeNBT();
            held.setInteger("SnapshotCount",extra.getCount());
            if(unidentified==null)unidentified=new NBTTagCompound();
            unidentified.setTag("Extra",held);
            fault=true;save();
        }
    }

    boolean returnable(){return !fault&&!returning&&!unknown()&&hasCargo();}
    void askReturn(){if(returnable()){returning=true;save();}}
    private void restore(){
        lane.note(medium,"return_pending");
        TileEntity host=targetTile();
        if(host==null)return;
        try{
            if(energy>0){
                progressed=EnergyPort.restore(this,host,lane.limit(medium));
            }else if(nativeAmount>0){
                if(ae&&Loader.isModLoaded("ae2"))progressed=NativeFreight.restore(this,host);
            }else if(medium==0&&!pending.isEmpty()){
                var target=endpointFor(host,accessFace(),pending);
                if(target==null)return;
                int budget=lane.limit(medium);
                int[] allowed=ItemPort.slots(target,lane.bank.target(pending));
                for(int slot:ItemPort.insertionOrder(target,pending,allowed)){
                    if(pending.isEmpty()||budget==0||targetTile()!=host)break;
                    int size=Math.min(pending.getCount(),budget);
                    int n=ItemPort.accepted(pending,size,target.insertItem(slot,ItemPort.stackOf(pending,size),false));
                    if(n>0){pending=ItemPort.stackOf(pending,pending.getCount()-n);budget-=n;save();}
                }
            }else if(hasBulk()){
                var rule=lane.bank.target(medium,bulk);
                var h=BulkPort.exactEndpoint(this,false,rule,bulk);
                if(h==null)return;
                bulk=h.send(bulk,lane.limit(medium));save();
            }
            if(!hasCargo()){returning=false;progressed=true;save();}
        }catch(RuntimeException|LinkageError uncertain){
            fault=true;save();
            Omni.log.error("Recovery paused after ambiguous host response",uncertain);
        }
    }
    NBTTagCompound writeCargo() {
        NBTTagCompound n = new NBTTagCompound();
        n.setBoolean("Fault",fault);
        n.setBoolean("Returning",returning);
        if(energy>0)n.setInteger("Energy",energy);
        if(nativeAmount>0)n.setLong("NativeAmount",nativeAmount);
        if (!pending.isEmpty()) n.setTag("Item",pending.serializeNBT());
        if (unknown()) n.setTag("Unidentified",unidentified.copy());
        if (hasBulk()) n.setTag("Bulk",bulk.copy());
        return n;
    }

    void readCargo(NBTTagCompound n) {
        fault = n.getBoolean("Fault");
        returning=n.getBoolean("Returning");
        unidentified=n.hasKey("Unidentified",10)?n.getCompoundTag("Unidentified").copy():null;
        pending=ItemStack.EMPTY;
        if (n.hasKey("Item",10)) {
            pending=new ItemStack(n.getCompoundTag("Item"));
            if (pending.isEmpty()) unidentified=n.getCompoundTag("Item").copy();
        }
        bulk=n.hasKey("Bulk",10)?n.getCompoundTag("Bulk").copy():null;
        energy=n.getInteger("Energy");
        if(n.hasKey("Energy")&&(!n.hasKey("Energy",3)||energy<=0||medium!=ResourcePort.ENERGY))fault=true;
        nativeAmount=n.getLong("NativeAmount");
        if(n.hasKey("NativeAmount")&&(!n.hasKey("NativeAmount",4)||nativeAmount<=0||
                !(medium==0&&pending.getCount()==1||medium==1&&ResourcePort.parcelCount(1,bulk)==1)))fault=true;
        if (unknown() || (!pending.isEmpty() && medium!=0)
                || (hasBulk() && (medium==0 || medium==ResourcePort.ENERGY || ResourcePort.parcelCount(medium,bulk)<=0))) fault=true;
    }
}
