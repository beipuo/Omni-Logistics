package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ae2s.AeBridge;
import dev.jiuqian.omni.integration.ports.ResourcePort;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import java.util.*;

public final class Relay extends TileEntity implements ITickable {
    private record Address(UUID network, int channel, int medium) {}
    // This is an index of *loaded* receivers, never the authoritative state.
    private static final Map<Address, List<Relay>> routes = new HashMap<>();
    private Address registered;
    UUID owner;
    Clip mount;
    Matrix.Lane lane;
    FilterPolicy filter = FilterPolicy.of(0, ItemStack.EMPTY, "");
    String resource = "";
    int medium;
    NBTTagCompound bulk = new NBTTagCompound();
    private NBTTagCompound unidentified = new NBTTagCompound();
    String channel = "";
    EnumFacing face = EnumFacing.DOWN;
    boolean source, across, ae, fault;
    int chips;
    ItemStack sample = ItemStack.EMPTY, pending = ItemStack.EMPTY;
    long token, expires;
    int cursor;
    private int nextReceiver, scan;
    private boolean busy;

    void claim(UUID id) {
        unregister();
        owner = id;
        channel = "";
        face = EnumFacing.DOWN;
        source = across = ae = fault = false;
        sample = pending = ItemStack.EMPTY;
        filter = FilterPolicy.of(0, ItemStack.EMPTY, "");
        bulk = new NBTTagCompound();
        unidentified = new NBTTagCompound();
        medium = 0;
        resource = "";
        token = expires = chips = 0;
        save();
    }

    @Override public boolean onlyOpsCanSetNbt() { return true; }
    static void clearRoutes() { routes.clear(); }

    private void unregister() {
        if (registered == null) return;
        List<Relay> group = routes.get(registered);
        if (group != null) {
            group.remove(this);
            if (group.isEmpty()) routes.remove(registered);
        }
        registered = null;
    }

    void reindex() {
        unregister();
        if (world instanceof WorldServer && !isInvalid() && !source && !fault && owner != null && configured()) {
            registered = address();
            if (registered == null) return;
            routes.computeIfAbsent(registered, k -> new ArrayList<>()).add(this);
        }
    }

    @Override public void onLoad() { super.onLoad(); reindex(); }
    @Override public void onChunkUnload() { unregister(); super.onChunkUnload(); }
    @Override public void invalidate() { unregister(); super.invalidate(); }

    void save() {
        // No comparator side effects for an internal, non-exposed parcel.
        if (world != null && world.isBlockLoaded(pos)) world.getChunk(pos).markDirty();
    }

    boolean hasCargo() { return !pending.isEmpty() || !bulk.isEmpty() || !unidentified.isEmpty(); }
    int quantity() { return medium == 0 ? pending.getCount() : bulk.getInteger("Amount"); }
    BlockPos target() { return mount == null ? pos.offset(face) : mount.host(); }
    EnumFacing accessFace() { return mount == null ? face.getOpposite() : lane == null ? mount.outward() : face; }
    BlockPos protectedAnchor() { return mount == null ? pos : mount.host(); }

    boolean live() {
        return world instanceof WorldServer && !isInvalid()
                && DimensionManager.getWorld(world.provider.getDimension()) == world
                && world.isBlockLoaded(pos) && (mount == null ? world.getTileEntity(pos) == this
                        : mount.isAddedToWorld() && !mount.isDead);
    }

    boolean mayEdit(EntityPlayerMP player) {
        return !(player instanceof FakePlayer) && !player.isSpectator() && player.isEntityAlive()
                && player.world == world && player.getUniqueID().equals(owner)
                && player.getDistanceSq(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) <= 36
                && live() && world.isBlockModifiable(player, pos) && world.isBlockModifiable(player, protectedAnchor())
                && player.canPlayerEdit(protectedAnchor(), accessFace(), player.getHeldItemMainhand());
    }

    void release() {
        unregister();
        ItemStack stash = pending;
        pending = ItemStack.EMPTY;
        if (!fault && !busy && !stash.isEmpty()) InventoryHelper.spawnItemStack(world,
                pos.getX(), pos.getY(), pos.getZ(), stash);
        int count = chips;
        chips = 0;
        if (count > 0) InventoryHelper.spawnItemStack(world, pos.getX(), pos.getY(), pos.getZ(),
                new ItemStack(Omni.accelerator, count));
    }

    private boolean configured() { return lane == null ? Policy.valid(channel) : lane.running(this); }

    private Address address() {
        if (!(world instanceof WorldServer server) || !configured()) return null;
        NetworkBook b = NetworkBook.get(server);
        if (b == null) return null;
        UUID id = lane == null ? b.migrate(owner,channel) : mount.matrix.net;
        return b.canUse(id,owner) ? new Address(id,lane == null ? 0 : lane.index,medium) : null;
    }

    private boolean fits(Relay dest, Address address) {
        return dest != this && !dest.source && !dest.fault && dest.live() && !dest.busy
                && (world == dest.world || across && dest.across)
                && (world != dest.world || !target().equals(dest.target()))
                && address.equals(dest.address()) && dest.signal();
    }

    private boolean signal() {
        return lane == null || lane.redstone == 0 || (world.isAreaLoaded(target(),1,false) && lane.powered());
    }

    private int priority() { return lane == null ? 0 : lane.priority; }
    private double distance(Relay dest) { return world == dest.world ? pos.distanceSq(dest.pos) : Double.MAX_VALUE; }

    @Override public void update() {
        int delay = lane == null ? 10 : mount.matrix.eternal ? 1 : lane.delay;
        if (world == null || world.isRemote || !source || owner == null || fault || busy || !configured()
                || Math.floorMod(world.getTotalWorldTime() + pos.toLong(),delay) != 0 || !live() || !signal()) return;
        Address key = address();
        if (key != null && lane != null) {
            NetworkBook book=NetworkBook.get((WorldServer)world);
            NetworkBook.Point redirected=book == null ? null : book.bridge(mount.matrix.id(),lane.index,key.network,owner);
            if (redirected != null) key=new Address(redirected.network(),redirected.lane(),medium);
        }
        List<Relay> group = key == null ? null : routes.get(key);
        if (group == null || group.isEmpty()) return;
        List<Relay> sinks = new ArrayList<>();
        int len = group.size();
        int start = Math.floorMod(scan,len);
        for (int i = 0; i < Math.min(64,len); i++) {
            Relay dest = group.get((start+i)%len);
            if (fits(dest,key)) sinks.add(dest);
        }
        if (len > 64) scan = (start + 64) % len;
        if (sinks.isEmpty()) return;
        int mode = lane == null ? 4 : lane.distribution;
        if (mode == 3 || mode == 4) Collections.rotate(sinks,-Math.floorMod(nextReceiver++,sinks.size()));
        if (mode == 0 || mode == 4) sinks.sort(Comparator.comparingInt(Relay::priority).reversed());
        if (mode == 1) sinks.sort(Comparator.comparingDouble(this::distance).thenComparing(Comparator.comparingInt(Relay::priority).reversed()));
        if (mode == 2) sinks.sort(Comparator.comparing((Relay d) -> world != d.world)
                .thenComparing(Comparator.comparingDouble(this::distance).reversed()));
        int budget = lane == null ? Policy.rate(medium,chips) : lane.limit(medium);
        for (int i = 0; i < Math.min(sinks.size(),8) && budget > 0 && !fault; i++) {
            Relay dest = sinks.get(i);
            if (!fits(dest,key)) continue;
            boolean held = hasCargo();
            int quota = mode == 3 && !held ? Math.max(1,budget / Math.min(sinks.size()-i,8-i)) : budget;
            int moved = transfer(dest,quota);
            budget -= moved;
            if (mode != 3 && moved > 0) break;
            // A new parcel becomes part of the remaining budget; try another sink next time.
            if (hasCargo() && (!held || moved > 0)) break;
        }
    }

    boolean matches(ItemStack item) { return lane == null ? filter.matches(item) : lane.bank.matches(item); }
    boolean matches(NBTTagCompound parcel) { return lane == null || lane.bank.matches(medium,parcel); }
    int batch() { return lane == null ? 0 : lane.batch; }

    private int transfer(Relay dest,int quota) {
        busy = dest.busy = true;
        int moved = 0;
        try {
            if (medium != 0) {
                moved = BulkPort.route(this,dest,quota);
                return moved;
            }
            TileEntity srcTile = pending.isEmpty() ? targetTile() : null;
            IItemHandler from = srcTile == null ? null : endpoint(srcTile);
            if (from == null && pending.isEmpty()) return 0;
            TileEntity dstTile = dest.targetTile();
            if (dstTile == null || dstTile == srcTile) return 0;
            IItemHandler to = dest.endpoint(dstTile);
            if (to == null || to == from) return 0;
            if (from != null && ae && dest.ae && AeBridge.sameGrid(from, to)) return 0;
            moved = Dispatch.once(new ItemPort(this,dest,srcTile,dstTile,from,to),pending,quota,batch());
            return moved;
        } catch (RuntimeException | LinkageError e) {
            // A throwing mod may have committed a write. Never replay an ambiguous parcel.
            fault = true;
            save();
            Omni.log.error("Relay stopped at {}:{}; inspect endpoints before recovery",
                    world.provider.getDimension(), pos, e);
            return 0;
        } finally {
            busy = dest.busy = false;
            if (lane != null) lane.count(medium,moved);
            if (dest.lane != null) dest.lane.count(medium,moved);
        }
    }

    TileEntity targetTile() {
        if (mount != null && !mount.hasHost()) return null;
        BlockPos other = target();
        // Leave a margin for vanilla double-chest adjacency checks.
        if (!world.isAreaLoaded(other, 1, false)) return null;
        TileEntity tile = world.getTileEntity(other);
        return tile == null || tile instanceof Relay || tile.isInvalid() ? null : tile;
    }

    private IItemHandler endpoint(TileEntity tile) {
        if (ae) return Loader.isModLoaded("ae2") ?
                AeBridge.open(tile, accessFace(), owner, sample) : null;
        return tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, accessFace());
    }

    static boolean compatible(TileEntity tile, EnumFacing side, UUID user) {
        return tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side)
                || tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side)
                || tile.hasCapability(CapabilityEnergy.ENERGY, side)
                || ResourcePort.open(tile, side, user, 3, false, "") != null
                || (Loader.isModLoaded("ae2") && AeBridge.hasAccess(tile, side, user));
    }

    NBTTagCompound writeCargo() {
        NBTTagCompound n = new NBTTagCompound();
        n.setBoolean("Fault",fault);
        if (!pending.isEmpty()) n.setTag("Item",pending.serializeNBT());
        if (!unidentified.isEmpty()) n.setTag("Unidentified",unidentified.copy());
        if (!bulk.isEmpty()) n.setTag("Bulk",bulk.copy());
        return n;
    }

    void readCargo(NBTTagCompound n) {
        fault = n.getBoolean("Fault");
        unidentified=n.getCompoundTag("Unidentified").copy();
        pending=ItemStack.EMPTY;
        if (n.hasKey("Item",10)) {
            pending=new ItemStack(n.getCompoundTag("Item"));
            if (pending.isEmpty()) unidentified=n.getCompoundTag("Item").copy();
        }
        bulk=n.getCompoundTag("Bulk").copy();
        if (!unidentified.isEmpty() || (!pending.isEmpty() && medium!=0)
                || (!bulk.isEmpty() && (medium==0 || ResourcePort.parcelCount(medium,bulk)<=0))) fault=true;
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
        super.writeToNBT(nbt);
        return writeState(nbt);
    }

    NBTTagCompound writeState(NBTTagCompound nbt) {
        if (owner != null) nbt.setUniqueId("User", owner);
        nbt.setString("Line", channel);
        nbt.setBoolean("From", source);
        nbt.setBoolean("Remote", across);
        nbt.setBoolean("AE", ae);
        nbt.setBoolean("Stopped", fault);
        nbt.setByte("Side", (byte)face.getIndex());
        nbt.setByte("Boost", (byte)chips);
        nbt.setInteger("Medium", medium);
        nbt.setString("Resource", resource);
        nbt.setInteger("FilterMode", filter.mode());
        nbt.setString("Select", filter.selection());
        if (!sample.isEmpty()) nbt.setTag("Exact", sample.serializeNBT());
        if (!bulk.isEmpty()) nbt.setTag("Bulk", bulk.copy());
        if (!pending.isEmpty()) nbt.setTag("InTransit", pending.serializeNBT());
        else if (!unidentified.isEmpty()) nbt.setTag("InTransit",unidentified.copy());
        return nbt;
    }

    @Override public void readFromNBT(NBTTagCompound nbt) {
        super.readFromNBT(nbt);
        readState(nbt);
        if (world != null) reindex();
    }

    void readState(NBTTagCompound nbt) {
        owner = nbt.hasUniqueId("User") ? nbt.getUniqueId("User") : null;
        String line = nbt.getString("Line");
        channel = Policy.valid(line) ? line : "";
        source = nbt.getBoolean("From");
        across = nbt.getBoolean("Remote");
        ae = nbt.getBoolean("AE");
        fault = nbt.getBoolean("Stopped");
        face = EnumFacing.byIndex(nbt.getByte("Side"));
        chips = Math.max(0, Math.min(4, nbt.getByte("Boost")));
        sample = nbt.hasKey("Exact") ? new ItemStack(nbt.getCompoundTag("Exact")) : ItemStack.EMPTY;
        pending = nbt.hasKey("InTransit") ? new ItemStack(nbt.getCompoundTag("InTransit")) : ItemStack.EMPTY;
        if (nbt.hasKey("InTransit",10) && pending.isEmpty()) {
            unidentified=nbt.getCompoundTag("InTransit").copy();
            fault=true;
        }
        medium = nbt.getInteger("Medium");
        resource = nbt.getString("Resource");
        bulk = nbt.getCompoundTag("Bulk").copy();
        try {
            if (medium < 0 || medium > 3 || (medium == 0 && !bulk.isEmpty())
                    || (!bulk.isEmpty() && ResourcePort.parcelCount(medium, bulk) <= 0)
                    || (medium != 0 && !pending.isEmpty())) throw new IllegalArgumentException("relay medium");
            int mode = nbt.hasKey("FilterMode") ? nbt.getInteger("FilterMode") : (nbt.hasKey("Exact") ? 1 : 0);
            filter = FilterPolicy.of(mode, sample, nbt.getString("Select"));
        } catch (RuntimeException e) { fault = true; }
    }
}
