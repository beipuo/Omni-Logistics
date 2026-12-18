package dev.jiuqian.omni;

import java.util.*;
import java.math.BigInteger;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.fml.common.Loader;

/** One server-owned attachment; one shared NetworkId and nine independent routing programs. */
public final class Matrix {
    static final int LANES = 9, MEDIA = 4;
    private static final Map<UUID,Matrix> LOADED = new LinkedHashMap<>();
    final Clip clip;
    final Lane[] lanes = new Lane[LANES];
    UUID owner, net;
    String label = "";
    Upgrade tier=Upgrade.BASE;
    boolean hidden;
    private long signalTick=Long.MIN_VALUE;
    private boolean signalHigh;

    public record ChannelView(int index, boolean send, boolean enabled, int mask, BigInteger[] moved) {}
    public record LaneTelemetry(BigInteger[] last30,BigInteger[] last60,BigInteger[] last120,long[] escrow,String[] reason,boolean[] fault) {}

    public LaneTelemetry telemetry(int lane) {
        if (lane<0||lane>=LANES)throw new IllegalArgumentException("lane");
        Lane l=lanes[lane];
        BigInteger[][] t=l.stats.totals(clip.world.getTotalWorldTime());
        long[] cargo=new long[MEDIA];boolean[] fault=new boolean[MEDIA];String[] status=l.stats.reason.clone();
        for(int k=0;k<MEDIA;k++){
            Relay r=l.peers[k];
            cargo[k]=r.quantity()+l.ledger.outstanding(k,l.recipe);
            fault[k]=r.fault||(l.recipe.uses(k)&&l.ledger.fault);
            if(fault[k])status[k]="fault";
            else if(!l.enabled||(l.mask&(1<<k))==0)status[k]="off";
            else if(cargo[k]>0&&"idle".equals(status[k]))status[k]="escrow";
        }
        return new LaneTelemetry(t[0],t[1],t[2],cargo,status,fault);
    }
    public record TopologyEdge(UUID from, int fromLane, UUID to, int toLane, int mediaMask, boolean bridge) {}

    /** Configuration adjacency, not measured traffic or device availability. */
    public static List<TopologyEdge> topology(WorldServer world,UUID viewer,UUID selectedNetwork) {
        return topology(world,viewer,selectedNetwork,e->true);
    }
    public static List<TopologyEdge> topology(WorldServer world,UUID viewer,UUID selectedNetwork,
                                              java.util.function.Predicate<TopologyEdge> query) {
        NetworkBook b=NetworkBook.get(world);
        if (b==null || !b.canUse(selectedNetwork,viewer)) return List.of();
        List<Matrix> visible=LOADED.values().stream().filter(m -> m.onServer() && !m.clip.restricted() && b.canUse(m.net,viewer)
                && b.canUse(m.net,m.owner)).sorted(Comparator.comparing(m->!selectedNetwork.equals(m.net))).limit(192).toList();
        List<TopologyEdge> result=new ArrayList<>();
        Map<UUID,List<Matrix>> byNetwork=new HashMap<>();
        for(Matrix node:visible)byNetwork.computeIfAbsent(node.net,k->new ArrayList<>()).add(node);
        int probes=0;
        for (Matrix a:visible) for(Lane send:a.lanes) {
            if(!send.enabled || !send.send || send.mask==0) continue;
            NetworkBook.Point change=b.bridge(a.id(),send.index,a.net,a.owner);
            NetworkBook.Point home=new NetworkBook.Point(a.net,send.index);
            NetworkBook.Point route=change==null?home:change;
            UUID net=route.network();
            if(!selectedNetwork.equals(a.net)&&!selectedNetwork.equals(net))continue;
            int destLane=route.lane();
            for(Matrix z:byNetwork.getOrDefault(net,List.of())) {
                if(++probes>20000)return List.copyOf(result);
                if(z==a || !net.equals(z.net) || a.clip.world==z.clip.world && a.position().equals(z.position())) continue;
                Lane receive=z.lanes[destLane];
                int overlap=send.mask & receive.mask;
                if(!receive.enabled || receive.send || overlap==0) continue;
                if(a.dimension()!=z.dimension() && !(send.across && receive.across)) continue;
                TopologyEdge edge=new TopologyEdge(a.id(),send.index,z.id(),destLane,overlap,!home.equals(route));
                if(query.test(edge))result.add(edge);
                if(result.size()==96) return List.copyOf(result);
            }
        }
        return List.copyOf(result);
    }
    public static List<Matrix> loaded() { return List.copyOf(LOADED.values()); }
    static void reset() { LOADED.clear(); }
    static Matrix find(UUID id) { return LOADED.get(id); }

    final class Lane {
        final int index;
        final Relay[] peers = new Relay[MEDIA];
        final BigInteger[] moved = new BigInteger[MEDIA];
        boolean enabled, send, across;
        String name="";
        int mask = 1, face, delay = 20, redstone, distribution, priority, nativeBits;
        RouteFilter bank = RouteFilter.ANY;
        final BigInteger[] amountByKind=new BigInteger[MEDIA],effective=new BigInteger[MEDIA];
        final int[] batchByKind=new int[MEDIA];
        final FreightStats stats=new FreightStats();
        RecipeSpec recipe=RecipeSpec.NONE;
        final RecipeLedger ledger=new RecipeLedger();
        boolean repairing;

        Lane(int index) {
            this.index = index;
            Arrays.fill(amountByKind,BigInteger.ZERO);
            Arrays.fill(moved,BigInteger.ZERO);
            for(int k=0;k<MEDIA;k++)effective[k]=Policy.capacity(k,tier);
            for (int m = 0; m < MEDIA; ++m) {
                peers[m] = new Relay(clip,this,m);
            }
        }

        boolean busy() { return ledger.active() || Arrays.stream(peers).anyMatch(r -> r.hasCargo() || r.fault); }
        boolean returnable(){
            return ledger.active()&&!ledger.fault&&!ledger.armed&&!ledger.returning
                    ||Arrays.stream(peers).anyMatch(Relay::returnable);
        }
        boolean recover(){
            if(!returnable())return false;
            repairing=true;
            if(ledger.active()&&!ledger.fault&&!ledger.armed)ledger.returning=true;
            for(Relay r:peers)r.askReturn();
            apply();save();return true;
        }
        void finishRepair(){
            if(!repairing||ledger.returning&&!ledger.fault)return;
            for(Relay r:peers)if(r.returning&&!r.fault)return;
            repairing=false;enabled=false;apply();save();
        }
        boolean running(Relay r) {
            return enabled && (mask & (1 << r.medium)) != 0 && net != null && !clip.restricted() && (r.medium != 3 || Loader.isModLoaded("mekanism"));
        }
        BigInteger budget(int kind){return effective[kind];}
        int limit(int kind){return Policy.slice(budget(kind));}

        void adapt(){
            delay=Math.clamp(delay,tier.minDelay,Policy.MAX_DELAY);
            for(int k=0;k<MEDIA;k++){
                if(amountByKind[k].compareTo(Policy.capacity(k,tier))>0)amountByKind[k]=BigInteger.ZERO;
                effective[k]=Policy.limit(k,tier,amountByKind[k]);
                batchByKind[k]=Math.min(batchByKind[k],limit(k));
            }
        }
        boolean powered() {
            if(redstone==0)return true;
            long now=FreightScheduler.clock();
            if(signalTick!=now){
                signalHigh=clip.world.isBlockPowered(clip.host());
                signalTick=now;
            }
            return signalHigh==(redstone==1);
        }
        void count(int kind,BigInteger added) {
            if(added.signum()<=0)return;
            moved[kind]=moved[kind].add(added);
            stats.accept(clip.world.getTotalWorldTime(),kind,added);
            clip.transferred(send);
        }
        void note(int kind,String why){stats.reason[kind]=why;}

        void apply() {
            adapt();
            for (Relay r : peers) {
                r.owner = owner;
                r.face = EnumFacing.byIndex(face);
                r.source = send;
                r.across = across;
                r.ae = (nativeBits & (1 << r.medium)) != 0;
                r.sample = r.medium == 0 ? bank.exactSample() : ItemStack.EMPTY;
                r.resource = r.medium == 1 && r.ae ? bank.aeFluidName() : "";
                r.reindex();
            }
        }
    }

    Matrix(Clip clip) {
        this.clip = clip;
        for (int i = 0; i < LANES; i++) lanes[i] = new Lane(i);
    }

    public UUID id() { return clip.getUniqueID(); }
    public UUID owner() { return owner; }
    public UUID network() { return net; }
    public String label() { return label; }
    public int dimension() { return clip.world.provider.getDimension(); }
    public BlockPos position() { return clip.host(); }
    public List<ChannelView> summary() {
        List<ChannelView> result = new ArrayList<>(LANES);
        for (Lane l : lanes) result.add(new ChannelView(l.index,l.send,l.enabled,l.mask,l.moved.clone()));
        return result;
    }

    boolean onServer() {
        return clip.world instanceof WorldServer w && w.isCallingFromMinecraftThread()
                && clip.isAddedToWorld() && !clip.isDead && Clip.usable(w,clip.anchor());
    }

    boolean permits(EntityPlayerMP player, boolean local) {
        return onServer() && player.isEntityAlive() && !(player instanceof FakePlayer) && !player.isSpectator()
                && player.getUniqueID().equals(owner)
                && (!local || player.world == clip.world && player.getDistanceSq(clip) <= 36
                    && clip.world.isBlockModifiable(player,clip.host())
                    && player.canPlayerEdit(clip.host(),clip.outward(),player.getHeldItemMainhand()));
    }

    public boolean label(EntityPlayerMP player,String value) {
        if (!permits(player,false) || !NetworkBook.text(value,0,32)) return false;
        label = value;
        save();
        return true;
    }

    void init(UUID user) {
        owner = user;
        hidden = NetworkBlacklist.defaultHidden();
        for (Lane l : lanes) l.face = clip.outward().getIndex();
    }

    void attach() {
        if (!(clip.world instanceof WorldServer w)) return;
        LOADED.put(id(),this);
        for (Lane l : lanes) {
            for (Relay r : l.peers) r.attach(w);
            l.apply();
            l.finishRepair();
        }
    }

    void detach() {
        LOADED.remove(id(),this);
        for (Lane l : lanes) for (Relay r : l.peers) r.detach();
    }

    boolean hasUnsettled() { return Arrays.stream(lanes).anyMatch(Lane::busy); }

    boolean changeNetwork(UUID id) {
        if (Objects.equals(id,net)) return true;
        if (hasUnsettled()) return false;
        NetworkBook b = NetworkBook.get((WorldServer) clip.world);
        if (id != null && (b == null || !b.canUse(id,owner))) return false;
        if (b != null) b.clearBridges(id(),owner);
        net = id;
        apply();
        return true;
    }

    void apply() { for (Lane l : lanes) l.apply(); clip.refreshSignal(); save(); }
    void save() { if (Clip.usable(clip.world,clip.anchor())) clip.world.getChunk(clip.anchor()).markDirty(); }
    void release(){release(null);}
    void release(EntityPlayerMP recipient) {
        detach();
        if (clip.world instanceof WorldServer w) {
            NetworkBook book=NetworkBook.get(w);
            if (book!=null) book.clearBridges(id(),owner);
        }
        if(tier!=Upgrade.BASE)returnUpgrade(recipient,tier.stack());
        tier=Upgrade.BASE;
    }

    private void returnUpgrade(EntityPlayerMP p,ItemStack stack) {
        if(p!=null)ClipItem.returnInventory(p,stack);
        else drop(stack);
    }

    void drop(ItemStack stack) {
        InventoryHelper.spawnItemStack(clip.world,clip.posX,clip.posY,clip.posZ,stack);
    }

    /** Use the new minimum for a previously automatic interval. Respect slower custom intervals. */
    void changeTier(Upgrade replacement){
        if(tier==replacement)return;
        for(Lane l:lanes)if(l.delay==tier.minDelay)l.delay=replacement.minDelay;
        tier=replacement;
        apply();
    }

    NBTTagCompound write() {
        NBTTagCompound box = new NBTTagCompound();
        if (owner != null) box.setUniqueId("Owner",owner);
        if (net != null) box.setUniqueId("Route",net);
        box.setString("Name",label);
        box.setBoolean("Hidden",hidden);
        box.setInteger("Tier",tier.ordinal());
        for (Lane l : lanes) {
            NBTTagCompound n = config(l);
            for (int m = 0; m < MEDIA; m++) {
                Relay r = l.peers[m];
                if (r.hasCargo() || r.fault) n.setTag("Escrow" + m,r.writeCargo());
            }
            if(l.ledger.active())n.setTag("Ledger",l.ledger.write());
            if(l.repairing)n.setBoolean("Repairing",true);
            box.setTag("Lane" + l.index,n);
        }
        return box;
    }

    static NBTTagCompound config(Lane l) {
        NBTTagCompound n = new NBTTagCompound();
        n.setString("Title",l.name);
        n.setBoolean("On",l.enabled);
        n.setBoolean("Send",l.send);
        n.setBoolean("Across",l.across);
        n.setInteger("Media",l.mask);
        n.setInteger("Face",l.face);
        n.setInteger("Delay",l.delay);
        n.setInteger("Signal",l.redstone);
        n.setInteger("Mode",l.distribution);
        n.setInteger("Priority",l.priority);
        n.setInteger("Native",l.nativeBits);
        n.setTag("Filter",l.bank.write());
        n.setTag("Recipe",l.recipe.write());
        for(int k=0;k<MEDIA;k++){
            n.setString("Amount"+k,l.amountByKind[k].toString());n.setInteger("Batch"+k,l.batchByKind[k]);
        }
        return n;
    }

    /** A checked configuration can be shared during a batch. Mutable counters stay on the lane. */
    record Program(String name,boolean enabled,boolean send,boolean across,int mask,int face,int delay,
                   int redstone,int distribution,int priority,int nativeBits,RouteFilter bank,RecipeSpec recipe,
                   BigInteger[] amounts,int[] batches) {
        static Program capture(Lane l){
            return new Program(l.name,l.enabled,l.send,l.across,l.mask,l.face,l.delay,l.redstone,
                    l.distribution,l.priority,l.nativeBits,l.bank,l.recipe,l.amountByKind.clone(),l.batchByKind.clone());
        }

        static Program read(NBTTagCompound n,RouteFilter bank){
            if(!validConfig(n))throw new IllegalArgumentException("Channel settings");
            var amounts=new BigInteger[MEDIA];
            var batches=new int[MEDIA];
            for(int k=0;k<MEDIA;k++){
                amounts[k]=Policy.parse(n.getString("Amount"+k));
                batches[k]=n.getInteger("Batch"+k);
            }
            return new Program(n.getString("Title"),n.getBoolean("On"),n.getBoolean("Send"),n.getBoolean("Across"),
                    n.getInteger("Media"),n.getInteger("Face"),n.getInteger("Delay"),n.getInteger("Signal"),
                    n.getInteger("Mode"),n.getInteger("Priority"),n.getInteger("Native"),bank,
                    RecipeSpec.read(n.getCompoundTag("Recipe")),amounts,batches);
        }

        void install(Lane l){
            if(l.send!=send)l.stats.reset();
            l.name=name;l.enabled=enabled;l.send=send;l.across=across;l.mask=mask;l.face=face;l.delay=delay;
            l.redstone=redstone;l.distribution=distribution;l.priority=priority;l.nativeBits=nativeBits;
            l.bank=bank;l.recipe=recipe;
            System.arraycopy(amounts,0,l.amountByKind,0,MEDIA);
            System.arraycopy(batches,0,l.batchByKind,0,MEDIA);
        }
    }

    static void configure(Lane l,NBTTagCompound n,RouteFilter bank) {
        Program.read(n,bank).install(l);
    }

    static boolean validConfig(NBTTagCompound n) {
        int mask = n.getInteger("Media");
        try {
            if(!n.hasKey("Recipe",10))return false;
            RecipeSpec recipe=RecipeSpec.read(n.getCompoundTag("Recipe"));
            if((mask&recipe.kinds())!=recipe.kinds()||!recipe.empty()&&!n.getBoolean("Send"))return false;
            for(int k=0;k<MEDIA;k++){
                if(!n.hasKey("Amount"+k,8)||!between(n,"Batch"+k,0,Integer.MAX_VALUE))return false;
                var cap=Policy.parse(n.getString("Amount"+k));
                if(cap.signum()>0&&n.getInteger("Batch"+k)>Policy.slice(cap))return false;
            }
        }catch(RuntimeException|LinkageError malformed){return false;}
        return n.hasKey("Title",8) && NetworkBook.text(n.getString("Title"),0,24)
                && n.hasKey("On",1) && n.hasKey("Send",1) && n.hasKey("Across",1) && n.hasKey("Filter",10)
                && n.hasKey("Media",3) && mask >= (n.getBoolean("On")?1:0) && mask <= 15 && between(n,"Face",0,5)
                && between(n,"Delay",1,Policy.MAX_DELAY) && between(n,"Signal",0,2)
                && between(n,"Mode",0,4) && between(n,"Priority",-99,99)
                && between(n,"Native",0,3) && (n.getInteger("Native") & mask) == n.getInteger("Native");
    }

    private static boolean between(NBTTagCompound n,String key,int lo,int hi) {
        return n.hasKey(key,3) && n.getInteger(key) >= lo && n.getInteger(key) <= hi;
    }

    void read(NBTTagCompound box) {
        owner = box.hasUniqueId("Owner") ? box.getUniqueId("Owner") : null;
        net = box.hasUniqueId("Route") ? box.getUniqueId("Route") : null;
        label = NetworkBook.text(box.getString("Name"),0,32) ? box.getString("Name") : "";
        hidden = box.getBoolean("Hidden");
        tier=Upgrade.byId(box.getInteger("Tier"));
        for (Lane l : lanes) {
            NBTTagCompound n = box.getCompoundTag("Lane" + l.index);
            for (int m = 0; m < MEDIA; m++) if (n.hasKey("Escrow" + m,10)) {
                l.peers[m].readCargo(n.getCompoundTag("Escrow" + m));
            }
            if (!n.isEmpty()) {
                try { configure(l,n,RouteFilter.read(n.getCompoundTag("Filter"))); }
                catch (RuntimeException | LinkageError malformed) {
                    l.enabled = false;
                    for (Relay r : l.peers) r.fault = r.hasCargo() || r.fault;
                }
                if(n.hasKey("Ledger",10))l.ledger.read(n.getCompoundTag("Ledger"),l.recipe);
                l.repairing=n.getBoolean("Repairing");
            }
        }
    }
}
