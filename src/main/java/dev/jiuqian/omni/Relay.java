package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ae2s.AeBridge;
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

import java.util.*;

public final class Relay extends TileEntity implements ITickable {
    private record Address(UUID user, String name) {}
    // This is an index of *loaded* receivers, never the authoritative state.
    private static final Map<Address, List<Relay>> routes = new HashMap<>();
    private Address registered;
    UUID owner;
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
            registered = new Address(owner, channel);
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

    boolean live() {
        return world instanceof WorldServer && !isInvalid()
                && DimensionManager.getWorld(world.provider.getDimension()) == world
                && world.isBlockLoaded(pos) && world.getTileEntity(pos) == this;
    }

    boolean mayEdit(EntityPlayerMP player) {
        return !(player instanceof FakePlayer) && !player.isSpectator() && player.isEntityAlive()
                && player.world == world && player.getUniqueID().equals(owner)
                && player.getDistanceSq(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) <= 36
                && live() && world.isBlockModifiable(player, pos)
                && player.canPlayerEdit(pos, EnumFacing.UP, player.getHeldItemMainhand());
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
        List<Relay> sinks = routes.get(new Address(owner, channel));
        if (sinks == null || sinks.isEmpty()) return;
        nextReceiver = Math.floorMod(nextReceiver, sinks.size());
        Relay dest = sinks.get(nextReceiver++);
        if (dest == this || dest.source || dest.fault || !dest.live()
                || !Policy.linked(owner, dest.owner, channel, dest.channel, world == dest.world, across, dest.across)
                || (world == dest.world && pos.offset(face).equals(dest.pos.offset(dest.face)))) return;
        busy = true;
        try {
            IItemHandler from = pending.isEmpty() ? endpoint() : null;
            if (from == null && pending.isEmpty()) return;
            IItemHandler to = dest.endpoint();
            if (to == null || to == from) return;
            if (from != null && ae && dest.ae && AeBridge.sameGrid(from, to)) return;
            Dispatch.once(new ItemPort(this, dest, from, to), pending, Policy.cap(chips));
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

    private IItemHandler endpoint() {
        BlockPos other = pos.offset(face);
        // Leave a margin for vanilla double-chest adjacency checks.
        if (!world.isAreaLoaded(other, 1, false)) return null;
        TileEntity tile = world.getTileEntity(other);
        if (tile == null || tile instanceof Relay || tile.isInvalid()) return null;
        if (ae) return Loader.isModLoaded("ae2") ?
                AeBridge.open(tile, face.getOpposite(), owner, sample) : null;
        return tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, face.getOpposite());
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
        super.writeToNBT(nbt);
        if (owner != null) nbt.setUniqueId("User", owner);
        nbt.setString("Line", channel);
        nbt.setBoolean("From", source);
        nbt.setBoolean("Remote", across);
        nbt.setBoolean("AE", ae);
        nbt.setBoolean("Stopped", fault);
        nbt.setByte("Side", (byte)face.getIndex());
        nbt.setByte("Boost", (byte)chips);
        if (!sample.isEmpty()) nbt.setTag("Exact", sample.serializeNBT());
        if (!pending.isEmpty()) nbt.setTag("InTransit", pending.serializeNBT());
        return nbt;
    }

    @Override public void readFromNBT(NBTTagCompound nbt) {
        super.readFromNBT(nbt);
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
        if (nbt.hasKey("Exact") && sample.isEmpty()) channel = ""; // removed item must not widen a filter
        if (world != null) reindex();
    }
}
