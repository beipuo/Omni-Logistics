package dev.jiuqian.omni.integration.ae2s;

import ae2.api.networking.GridHelper;
import ae2.api.networking.IGrid;
import ae2.api.networking.IGridNode;
import ae2.api.networking.security.IActionSource;
import ae2.api.stacks.AEItemKey;
import ae2.api.storage.StorageHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.IItemHandler;

import java.util.UUID;

/**
 * One exact key on one exposed AE2 Supergiant node. Internal server-side view only;
 * never expose this as a public capability or retain it across ticks.
 */
public final class AeBridge implements IItemHandler {
    private final TileEntity tile;
    private final EnumFacing face;
    private final UUID owner;
    private final IGridNode node;
    private final IGrid grid;
    private final IActionSource source;
    private final AEItemKey key;

    private AeBridge(TileEntity tile, EnumFacing face, UUID owner, IGridNode node, AEItemKey key) {
        this.tile = tile;
        this.face = face;
        this.owner = owner;
        this.node = node;
        this.grid = node.grid();
        this.source = IActionSource.ofMachine(() -> node);
        this.key = key;
    }

    /** Only call in explicit AE mode when mod id ae2 is present. Null means denied. */
    public static IItemHandler open(TileEntity tile, EnumFacing face, UUID owner, ItemStack sample) {
        if (sample == null || sample.isEmpty()) return null;
        IGridNode node = accessible(tile, face, owner);
        if (node == null) return null;
        AEItemKey key = AEItemKey.of(sample.copy());
        if (key == null || !exact(key, sample)) return null;
        return new AeBridge(tile, face, owner, node, key);
    }

    /** Different cables may be faces of the same underlying inventory. */
    public static boolean sameGrid(IItemHandler first, IItemHandler second) {
        return first instanceof AeBridge a && second instanceof AeBridge b && a.grid == b.grid;
    }

    private static IGridNode accessible(TileEntity tile, EnumFacing face, UUID owner) {
        if (tile == null || face == null || owner == null || tile.isInvalid()
                || !(tile.getWorld() instanceof WorldServer)) return null;
        WorldServer world = (WorldServer) tile.getWorld();
        if (!world.isCallingFromMinecraftThread() || !world.isBlockLoaded(tile.getPos())
                || world.getTileEntity(tile.getPos()) != tile) return null;
        IGridNode node = GridHelper.getExposedNode(world, tile.getPos(), face);
        if (node == null || node.getLevel() != world || !node.isActive()
                || !AeTransfer.sameOwner(owner, node.getOwningPlayerProfileId())) return null;
        return node;
    }

    private static boolean exact(AEItemKey key, ItemStack candidate) {
        if (candidate.isEmpty() || !key.matches(candidate)) return false;
        ItemStack restored = key.toStack(1);
        return ItemStack.areItemsEqual(restored, candidate)
                && ItemStack.areItemStackTagsEqual(restored, candidate)
                && restored.areCapsCompatible(candidate);
    }

    private int move(int requested, boolean insert, boolean simulate) {
        return AeTransfer.run(Math.min(requested, key.getMaxStackSize()), simulate, (count, mode) -> {
            // A simulated result does not reserve either storage or power.
            if (accessible(tile, face, owner) != node || node.grid() != grid) return 0;
            return insert
                    ? StorageHelper.poweredInsert(grid.getEnergyService(), grid.getStorageService().getInventory(),
                            key, count, source, mode)
                    : StorageHelper.poweredExtraction(grid.getEnergyService(), grid.getStorageService().getInventory(),
                            key, count, source, mode);
        });
    }

    @Override public int getSlots() { return 1; }

    @Override public int getSlotLimit(int slot) { return slot == 0 ? key.getMaxStackSize() : 0; }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        return slot == 0 && exact(key, stack);
    }

    @Override public ItemStack getStackInSlot(int slot) {
        return extractItem(slot, getSlotLimit(slot), true);
    }

    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (slot != 0 || amount <= 0) return ItemStack.EMPTY;
        int moved = move(amount, false, simulate);
        return moved == 0 ? ItemStack.EMPTY : key.toStack(moved);
    }

    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (!isItemValid(slot, stack)) return stack;
        int accepted = move(stack.getCount(), true, simulate);
        if (accepted == 0) return stack;
        if (accepted == stack.getCount()) return ItemStack.EMPTY;
        ItemStack remainder = stack.copy();
        remainder.setCount(stack.getCount() - accepted);
        return remainder;
    }
}
