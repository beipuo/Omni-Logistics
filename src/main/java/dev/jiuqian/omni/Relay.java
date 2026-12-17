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
    private record Address(UUID user, String name, int medium) {}
    // This is an index of *loaded* receivers, never the authoritative state.
    private static final Map<Address, List<Relay>> routes = new HashMap<>();
    private Address registered;
    UUID owner;
    Clip mount;
    FilterPolicy filter = FilterPolicy.of(0, ItemStack.EMPTY, "");
    String resource = "";
    int medium;
    NBTTagCompound bulk = new NBTTagCompound();
    String channel = "";
    EnumFacing face = EnumFacing.DOWN;
    boolean source, across, ae, fault;
    int chips;
    ItemStack sample = ItemStack.EMPTY, pending = ItemStack.EMPTY;
    long token, expires;
    int cursor;
    private int nextReceiver;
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
        if (!world.isRemote && !isInvalid() && !source && !fault && owner != null && Policy.valid(channel)) {
            registered = new Address(owner, channel, medium);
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

    boolean hasCargo() { return !pending.isEmpty() || !bulk.isEmpty(); }
    int quantity() { return medium == 0 ? pending.getCount() : bulk.getInteger("Amount"); }
    BlockPos target() { return mount == null ? pos.offset(face) : mount.host(); }
    EnumFacing accessFace() { return mount == null ? face.getOpposite() : mount.outward(); }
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

    @Override public void update() {
        if (world.isRemote || !source || owner == null || fault || busy || !Policy.valid(channel)
                || (world.getTotalWorldTime() + pos.toLong()) % 10 != 0 || !live()) return;
        List<Relay> sinks = routes.get(new Address(owner, channel, medium));
        if (sinks == null || sinks.isEmpty()) return;
        nextReceiver = Math.floorMod(nextReceiver, sinks.size());
        Relay dest = sinks.get(nextReceiver++);
        if (dest == this || dest.source || dest.fault || !dest.live() || dest.busy
                || !Policy.linked(owner, dest.owner, channel, dest.channel, world == dest.world, across, dest.across)
                || dest.medium != medium || (world == dest.world && target().equals(dest.target()))) return;
        busy = true;
        try {
            if (medium != 0) {
                BulkPort.route(this, dest);
                return;
            }
            TileEntity srcTile = pending.isEmpty() ? targetTile() : null;
            IItemHandler from = srcTile == null ? null : endpoint(srcTile);
            if (from == null && pending.isEmpty()) return;
            TileEntity dstTile = dest.targetTile();
            if (dstTile == null || dstTile == srcTile) return;
            IItemHandler to = dest.endpoint(dstTile);
            if (to == null || to == from) return;
            if (from != null && ae && dest.ae && AeBridge.sameGrid(from, to)) return;
            Dispatch.once(new ItemPort(this,dest,srcTile,dstTile,from,to), pending, Policy.cap(chips));
        } catch (RuntimeException | LinkageError e) {
            // A throwing mod may have committed a write. Never replay an ambiguous parcel.
            fault = true;
            save();
            Omni.log.error("Relay stopped at {}:{}; inspect endpoints before recovery",
                    world.provider.getDimension(), pos, e);
        } finally {
            busy = false;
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
