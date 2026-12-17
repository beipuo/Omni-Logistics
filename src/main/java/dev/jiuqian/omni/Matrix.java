package dev.jiuqian.omni;

import java.util.*;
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
    String label = "", legacyLine = "";
    int chips;
    boolean dimModule, aeModule, eternal, legacyDim, legacyAE;

    public record ChannelView(int index, boolean send, boolean enabled, int mask, int[] moved) {}
    public record LaneTelemetry(int[] last30,int[] last60,int[] last120,int[] escrow,String[] reason,boolean[] fault) {}

    public LaneTelemetry telemetry(int lane) {
        if (lane<0||lane>=LANES)throw new IllegalArgumentException("lane");
        Lane l=lanes[lane];
        int[][] t=l.stats.totals(clip.world.getTotalWorldTime());
        int[] cargo=new int[MEDIA];boolean[] fault=new boolean[MEDIA];String[] status=l.stats.reason.clone();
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
        List<Matrix> visible=LOADED.values().stream().filter(m -> m.onServer() && b.canUse(m.net,viewer)
                && b.canUse(m.net,m.owner)).sorted(Comparator.comparing(m->!selectedNetwork.equals(m.net))).limit(192).toList();
        List<TopologyEdge> result=new ArrayList<>();
        Map<UUID,List<Matrix>> byNetwork=new HashMap<>();
        for(Matrix node:visible)byNetwork.computeIfAbsent(node.net,k->new ArrayList<>()).add(node);
        int probes=0;
        for (Matrix a:visible) for(Lane send:a.lanes) {
            if(!send.enabled || !send.send || send.mask==0) continue;
            NetworkBook.Point change=b.bridge(a.id(),send.index,a.net,a.owner);
            NetworkBook.Point home=new NetworkBook.Point(a.net,send.index);
            Set<NetworkBook.Point> routes=new LinkedHashSet<>();
            if(change!=null)routes.add(change);else{routes.add(home);routes.addAll(b.rackLinks(home));}
            for(NetworkBook.Point route:routes){
            UUID net=route.network();
            if(!selectedNetwork.equals(a.net)&&!selectedNetwork.equals(net))continue;
            int destLane=route.lane();
            for(Matrix z:byNetwork.getOrDefault(net,List.of())) {
                if(++probes>20000)return List.copyOf(result);
                if(z==a || !net.equals(z.net) || a.clip.world==z.clip.world && a.position().equals(z.position())) continue;
                Lane receive=z.lanes[destLane];
                int overlap=send.mask & receive.mask;
                if(!receive.enabled || receive.send || overlap==0) continue;
                if(a.dimension()!=z.dimension() && !(send.across && receive.across
                        && (a.dimModule||a.legacyDim) && (z.dimModule||z.legacyDim))) continue;
                TopologyEdge edge=new TopologyEdge(a.id(),send.index,z.id(),destLane,overlap,!home.equals(route));
                if(query.test(edge))result.add(edge);
                if(result.size()==96) return List.copyOf(result);
            }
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
        final int[] moved = new int[MEDIA];
        boolean enabled, send, across;
        int mask = 1, face, delay = 10, amount, batch, redstone, distribution, priority, nativeBits;
        RouteFilter bank = RouteFilter.ANY;
        final int[] amountByKind=new int[MEDIA],batchByKind=new int[MEDIA];
        final FreightStats stats=new FreightStats();
        RecipeSpec recipe=RecipeSpec.NONE;
        final RecipeLedger ledger=new RecipeLedger();
        boolean repairing;

        Lane(int index) {
            this.index = index;
            for (int m = 0; m < MEDIA; ++m) {
                Relay r = new Relay();
                r.mount = clip;
                r.lane = this;
                r.medium = m;
                peers[m] = r;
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
            save();return true;
        }
        boolean running(Relay r) {
            return enabled && (mask & (1 << r.medium)) != 0 && net != null && (r.medium != 3 || Loader.isModLoaded("mekanism"));
        }
        int limit(int kind) {
            int max = Policy.rate(kind,chips);
            int amount=amountByKind[kind];
            return amount <= 0 ? max : Math.min(max,amount);
        }
        boolean powered() {
            return redstone == 0 || clip.world.isBlockPowered(clip.host()) == (redstone == 1);
        }
        void count(int kind,int added) {
            moved[kind] = (int)Math.min(Integer.MAX_VALUE,(long)moved[kind] + Math.max(0,added));
            if(added>0)note(kind,added,"moving");
        }
        void note(int kind,int added,String why) {stats.mark(clip.world.getTotalWorldTime(),kind,added,why);}

        void apply() {
            for (Relay r : peers) {
                r.owner = owner;
                r.face = EnumFacing.byIndex(face);
                r.source = send;
                r.across = across && (dimModule || legacyDim);
                r.ae = (nativeBits & (1 << r.medium)) != 0 && (aeModule || legacyAE);
                r.chips = chips;
                r.sample = r.ae && r.medium == 0 ? bank.exactSample() : ItemStack.EMPTY;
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
        for (Lane l : lanes) l.face = clip.outward().getIndex();
    }

    void attach() {
        if (!(clip.world instanceof WorldServer w)) return;
        NetworkBook book = NetworkBook.get(w);
        if (book != null && net == null && !legacyLine.isEmpty()) {
            net = book.migrate(owner,legacyLine);
            if (net != null) legacyLine = "";
        }
        LOADED.put(id(),this);
        for (Lane l : lanes) {
            for (Relay r : l.peers) { r.setPos(clip.anchor()); r.setWorld(w); }
            l.apply();
        }
    }

    void detach() {
        LOADED.remove(id(),this);
        for (Lane l : lanes) for (Relay r : l.peers) r.onChunkUnload();
    }

    void tick(boolean host) {
        if (clip.world instanceof WorldServer world) ConsolePresets.sync(this,world);
        for(Lane lane:lanes){
            if(lane.repairing){
                boolean active=false;
                for(Relay r:lane.peers){
                    boolean want=!r.fault&&r.returning || lane.recipe.uses(r.medium)&&lane.recipe.driver()==r.medium
                            &&lane.ledger.returning&&!lane.ledger.fault;
                    if(want){r.update();active=true;}
                }
                if(!active){lane.repairing=false;lane.enabled=false;lane.apply();save();}
                continue;
            }
            if(lane.send&&lane.enabled)for(Relay r:lane.peers)if(host||r.hasCargo()||lane.ledger.active())r.update();
        }
    }

    boolean hasUnsettled() { return Arrays.stream(lanes).anyMatch(Lane::busy); }

    boolean changeNetwork(UUID id) {
        if (Objects.equals(id,net)) return true;
        if (hasUnsettled()) return false;
        NetworkBook b = NetworkBook.get((WorldServer) clip.world);
        if (id != null && (b == null || !b.canUse(id,owner))) return false;
        if (b != null) b.clearBridges(id(),owner);
        net = id;
        legacyLine = "";
        apply();
        return true;
    }

    void apply() { for (Lane l : lanes) l.apply(); save(); }
    void save() { if (Clip.usable(clip.world,clip.anchor())) clip.world.getChunk(clip.anchor()).markDirty(); }
    void release(){release(null);}
    void release(EntityPlayerMP recipient) {
        detach();
        if (clip.world instanceof WorldServer w) {
            NetworkBook book=NetworkBook.get(w);
            if (book!=null) book.clearBridges(id(),owner);
        }
        if (chips > 0) returnUpgrade(recipient,new ItemStack(Omni.accelerator,chips));
        if (dimModule) returnUpgrade(recipient,new ItemStack(Omni.dimensional));
        if (aeModule) returnUpgrade(recipient,new ItemStack(Omni.nativeChip));
        if (eternal) returnUpgrade(recipient,new ItemStack(Omni.eternal));
        chips = 0;
        dimModule = aeModule = eternal = false;
    }

    private void returnUpgrade(EntityPlayerMP p,ItemStack stack) {
        if (p!=null) {p.inventory.addItemStackToInventory(stack);p.inventory.markDirty();}
        if (!stack.isEmpty()) drop(stack);
    }

    void drop(ItemStack stack) {
        InventoryHelper.spawnItemStack(clip.world,clip.posX,clip.posY,clip.posZ,stack);
    }

    boolean module(EntityPlayerMP p, int slot, boolean remove) {
        if (!permits(p,true) || hasUnsettled()) return false;
        if (slot < 4) {
            if (slot == 3 && eternal || (remove ? slot != chips - 1 : slot != chips)) return false;
            chips += remove ? -1 : 1;
        } else if (slot == 4 && dimModule == remove && !legacyDim) {
            dimModule = !remove;
        } else if (slot == 5 && aeModule == remove && !legacyAE) {
            aeModule = !remove;
        } else if (slot == 6 && chips < 4 && eternal == remove) {
            eternal = !remove;
        } else return false;
        apply();
        return true;
    }

    NBTTagCompound write() {
        NBTTagCompound box = new NBTTagCompound();
        if (owner != null) box.setUniqueId("Owner",owner);
        if (net != null) box.setUniqueId("Route",net);
        box.setString("Name",label);
        box.setString("Legacy",legacyLine);
        box.setInteger("Chips",chips);
        box.setBoolean("Dim",dimModule);
        box.setBoolean("Native",aeModule);
        box.setBoolean("Eternal",eternal);
        box.setBoolean("LegacyDim",legacyDim);
        box.setBoolean("LegacyAE",legacyAE);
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
        n.setBoolean("On",l.enabled);
        n.setBoolean("Send",l.send);
        n.setBoolean("Across",l.across);
        n.setInteger("Media",l.mask);
        n.setInteger("Face",l.face);
        n.setInteger("Delay",l.delay);
        n.setInteger("Amount",l.amount);
        n.setInteger("Batch",l.batch);
        n.setInteger("Signal",l.redstone);
        n.setInteger("Mode",l.distribution);
        n.setInteger("Priority",l.priority);
        n.setInteger("Native",l.nativeBits);
        n.setTag("Filter",l.bank.write());
        n.setTag("Recipe",l.recipe.write());
        for(int k=0;k<MEDIA;k++){
            n.setInteger("Amount"+k,l.amountByKind[k]);n.setInteger("Batch"+k,l.batchByKind[k]);
        }
        return n;
    }

    static void configure(Lane l,NBTTagCompound n,RouteFilter bank) {
        if (!validConfig(n)) throw new IllegalArgumentException("Channel settings");
        l.enabled = n.getBoolean("On");
        if(l.send!=n.getBoolean("Send"))l.stats.reset();
        l.send = n.getBoolean("Send");
        l.across = n.getBoolean("Across");
        l.mask = n.getInteger("Media");
        l.face = n.getInteger("Face");
        l.delay = n.getInteger("Delay");
        l.amount = n.getInteger("Amount");
        l.batch = n.getInteger("Batch");
        l.redstone = n.getInteger("Signal");
        l.distribution = n.getInteger("Mode");
        l.priority = n.getInteger("Priority");
        l.nativeBits = n.getInteger("Native");
        l.bank = bank;
        l.recipe = RecipeSpec.read(n.getCompoundTag("Recipe"));
        for(int k=0;k<MEDIA;k++){
            l.amountByKind[k]=n.hasKey("Amount"+k,3)?n.getInteger("Amount"+k):l.amount;
            l.batchByKind[k]=n.hasKey("Batch"+k,3)?n.getInteger("Batch"+k):l.batch;
        }
    }

    static boolean validConfig(NBTTagCompound n) {
        int mask = n.getInteger("Media");
        try {
            if(n.hasKey("Recipe")&&!n.hasKey("Recipe",10))return false;
            RecipeSpec recipe=RecipeSpec.read(n.getCompoundTag("Recipe"));
            if((mask&recipe.kinds())!=recipe.kinds())return false;
            for(int k=0;k<MEDIA;k++){
                if(n.hasKey("Amount"+k)&&!between(n,"Amount"+k,0,16000))return false;
                if(n.hasKey("Batch"+k)&&!between(n,"Batch"+k,0,16000))return false;
            }
        }catch(RuntimeException|LinkageError malformed){return false;}
        return n.hasKey("Filter",10) && mask >= 0 && mask <= 15 && between(n,"Face",0,5)
                && between(n,"Delay",1,1200) && between(n,"Amount",0,16000)
                && between(n,"Batch",0,16000) && between(n,"Signal",0,2)
                && between(n,"Mode",0,4) && between(n,"Priority",-32,32)
                && between(n,"Native",0,3) && (n.getInteger("Native") & mask) == n.getInteger("Native");
    }

    private static boolean between(NBTTagCompound n,String key,int lo,int hi) {
        return n.hasKey(key,3) && n.getInteger(key) >= lo && n.getInteger(key) <= hi;
    }

    void read(NBTTagCompound box) {
        owner = box.hasUniqueId("Owner") ? box.getUniqueId("Owner") : null;
        net = box.hasUniqueId("Route") ? box.getUniqueId("Route") : null;
        label = NetworkBook.text(box.getString("Name"),0,32) ? box.getString("Name") : "";
        legacyLine = box.getString("Legacy");
        chips = Math.max(0,Math.min(4,box.getInteger("Chips")));
        dimModule = box.getBoolean("Dim");
        aeModule = box.getBoolean("Native");
        eternal = chips < 4 && box.getBoolean("Eternal");
        legacyDim = box.getBoolean("LegacyDim");
        legacyAE = box.getBoolean("LegacyAE");
        for (Lane l : lanes) {
            NBTTagCompound n = box.getCompoundTag("Lane" + l.index);
            for (int m = 0; m < MEDIA; m++) if (n.hasKey("Escrow" + m,10)) {
                l.peers[m].readCargo(n.getCompoundTag("Escrow" + m));
                l.peers[m].medium = m;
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

    void migrate(NBTTagCompound old) {
        init(old.hasUniqueId("User") ? old.getUniqueId("User") : null);
        legacyLine = old.getString("Line");
        chips = Math.max(0,Math.min(4,old.getInteger("Boost")));
        legacyDim = old.getBoolean("Remote");
        legacyAE = old.getBoolean("AE");
        Lane l = lanes[0];
        l.enabled = Policy.valid(legacyLine);
        l.send = old.getBoolean("From");
        l.across = legacyDim;
        int kind = Math.max(0,Math.min(3,old.getInteger("Medium")));
        l.mask = 1 << kind;
        l.nativeBits = legacyAE && kind <= 1 ? 1 << kind : 0;
        Relay parcel = l.peers[kind];
        parcel.readState(old);
        parcel.medium = kind;
        try {
            l.bank = kind == 0 ? RouteFilter.legacy(parcel.filter.mode(),parcel.sample,parcel.filter.selection())
                    : RouteFilter.legacyResource(kind,parcel.resource);
        } catch (RuntimeException | LinkageError e) { parcel.fault = true; }
    }
}
