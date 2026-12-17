package dev.jiuqian.omni.integration.ae2s;

import ae2.api.networking.GridHelper;
import ae2.api.networking.IGrid;
import ae2.api.networking.IGridNode;
import ae2.api.networking.security.IActionSource;
import ae2.api.stacks.AEKey;
import ae2.api.storage.StorageHelper;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.WorldServer;

import java.util.UUID;

/** Internal handle to exactly one owner-checked Supergiant grid, for a single dispatch. */
public final class AeNetwork {
    private final TileEntity tile;
    private final EnumFacing face;
    private final UUID owner;
    private final IGridNode node;
    private final IGrid grid;
    private final IActionSource source;

    private AeNetwork(TileEntity tile, EnumFacing face, UUID owner, IGridNode node, IGrid grid) {
        this.tile = tile;
        this.face = face;
        this.owner = owner;
        this.node = node;
        this.grid = grid;
        this.source = IActionSource.ofMachine(() -> node);
    }

    public static AeNetwork open(TileEntity tile, EnumFacing face, UUID owner) {
        IGridNode node = accessible(tile, face, owner);
        IGrid grid = node == null ? null : node.grid();
        return grid == null ? null : new AeNetwork(tile, face, owner, node, grid);
    }

    private static IGridNode accessible(TileEntity tile, EnumFacing face, UUID owner) {
        if (tile == null || face == null || owner == null || tile.isInvalid()
                || !(tile.getWorld() instanceof WorldServer world)) return null;
        if (!world.isCallingFromMinecraftThread() || !world.isBlockLoaded(tile.getPos(), false)
                || world.getTileEntity(tile.getPos()) != tile) return null;
        IGridNode node = GridHelper.getExposedNode(world, tile.getPos(), face);
        if (node == null || node.getLevel() != world || !node.isActive()
                || !AeTransfer.sameOwner(owner, node.getOwningPlayerProfileId())) return null;
        return node;
    }

    public Object storageIdentity() { return grid; }

    public int transfer(AEKey key, int requested, boolean insert, boolean simulate) {
        return AeTransfer.run(requested, simulate, (count, mode) -> {
            if (accessible(tile, face, owner) != node || node.grid() != grid) return 0;
            var energy = grid.getEnergyService();
            var inventory = grid.getStorageService().getInventory();
            return insert ? StorageHelper.poweredInsert(energy, inventory, key, count, source, mode)
                    : StorageHelper.poweredExtraction(energy, inventory, key, count, source, mode);
        });
    }
}
