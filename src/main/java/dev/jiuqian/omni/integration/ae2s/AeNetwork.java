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

    boolean live() { return accessible(tile, face, owner) == node && node.grid() == grid; }
    IGrid grid() { return grid; }
    IGridNode node() { return node; }

    /** A read-only snapshot of exact keyed availability, independent of a single powered operation. */
    public int stock(AEKey key) {
        if (!live()) return -1;
        long count = grid.getStorageService().getCachedInventory().get(key);
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, count));
    }

    /** Bounded page of cache keys; each actual mutation must still use a powered keyed operation. */
    public <T extends AEKey> java.util.List<T> keys(Class<T> type,int offset,int page) {
        if(!live())return java.util.List.of();
        var cached=grid.getStorageService().getCachedInventory();
        int size=cached.size();if(size<=0)return java.util.List.of();
        int start=Math.floorMod(offset,size),limit=Math.min(Math.max(page,1),512);
        var iterator=cached.keySet().iterator();
        for(int i=0;i<start&&iterator.hasNext();i++)iterator.next();
        java.util.List<T> result=new java.util.ArrayList<>();
        for(int i=0;i<limit;i++){
            if(!iterator.hasNext())break;
            AEKey key=iterator.next();
            if(type.isInstance(key)&&cached.get(key)>0)result.add(type.cast(key));
        }
        return result;
    }

    public int transfer(AEKey key, int requested, boolean insert, boolean simulate) {
        return AeTransfer.run(requested, simulate, (count, mode) -> {
            if (!live()) return 0;
            var energy = grid.getEnergyService();
            var inventory = grid.getStorageService().getInventory();
            return insert ? StorageHelper.poweredInsert(energy, inventory, key, count, source, mode)
                    : StorageHelper.poweredExtraction(energy, inventory, key, count, source, mode);
        });
    }
}
