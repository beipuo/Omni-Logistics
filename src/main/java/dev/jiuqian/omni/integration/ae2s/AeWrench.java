package dev.jiuqian.omni.integration.ae2s;

import ae2.api.networking.crafting.CalculationStrategy;
import ae2.api.networking.crafting.ICraftingSimulationRequester;
import ae2.api.networking.security.IActionSource;
import ae2.api.stacks.AEItemKey;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.function.Supplier;

/** One wrench binding to a particular, player-owned native ME face. Never loads a chunk. */
public final class AeWrench {
    private static final String SEAL = "OmniLogisticsWrenchLink";
    private AeWrench() {}

    public record Pending(Supplier<String> status, Runnable cancel) {}

    public static NBTTagCompound bind(EntityPlayerMP player, BlockPos pos, EnumFacing face) {
        WorldServer world = player.getServerWorld();
        if (player.getDistanceSqToCenter(pos) > 36 || !permitted(player, pos)) return null;
        TileEntity tile = world.getTileEntity(pos);
        if (AeNetwork.open(tile, face, player.getUniqueID()) == null) return null;
        var id = tile.getTileData();
        if (!id.hasUniqueId(SEAL)) {
            id.setUniqueId(SEAL, java.util.UUID.randomUUID());
            tile.markDirty();
        }
        var link = new NBTTagCompound();
        link.setInteger("Dimension", world.provider.getDimension());
        link.setLong("Pos", pos.toLong());
        link.setInteger("Face", face.getIndex());
        link.setUniqueId("Owner", player.getUniqueID());
        link.setUniqueId("Seal", id.getUniqueId(SEAL));
        return link;
    }

    private static boolean permitted(EntityPlayerMP player, BlockPos pos) {
        WorldServer world = player.getServerWorld();
        return world.isCallingFromMinecraftThread() && !player.isSpectator() && player.isEntityAlive()
                && !world.isOutsideBuildHeight(pos) && world.isBlockLoaded(pos, false)
                && world.getWorldBorder().contains(pos) && world.isBlockModifiable(player, pos);
    }

    private static AeNetwork resolve(EntityPlayerMP player, NBTTagCompound link) {
        WorldServer world = player.getServerWorld();
        if (link == null || !link.hasKey("Dimension", 3) || !link.hasKey("Pos", 4) || !link.hasKey("Face", 3)
                || !link.hasUniqueId("Owner") || !link.hasUniqueId("Seal")
                || !player.getUniqueID().equals(link.getUniqueId("Owner"))
                || link.getInteger("Dimension") != world.provider.getDimension()) return null;
        int face = link.getInteger("Face");
        BlockPos pos = BlockPos.fromLong(link.getLong("Pos"));
        if (face < 0 || face >= 6 || !permitted(player, pos)) return null;
        TileEntity tile = world.getTileEntity(pos);
        if (tile == null || !tile.getTileData().hasUniqueId(SEAL)
                || !link.getUniqueId("Seal").equals(tile.getTileData().getUniqueId(SEAL))) return null;
        return AeNetwork.open(tile, EnumFacing.byIndex(face), player.getUniqueID());
    }

    public static int stock(EntityPlayerMP player, NBTTagCompound link, ItemStack sample) {
        var network = resolve(player, link);
        return network == null || sample.isEmpty() ? -1 : network.stock(AEItemKey.of(sample));
    }

    public static int pull(EntityPlayerMP player, NBTTagCompound link, ItemStack sample, int amount, boolean simulate) {
        var network = resolve(player, link);
        if (network == null || sample.isEmpty() || amount <= 0) return 0;
        return network.transfer(AEItemKey.of(sample), amount, false, simulate);
    }

    public static Pending craft(EntityPlayerMP player, NBTTagCompound location, ItemStack sample, int amount) {
        var link = location.copy();
        var network = resolve(player, link);
        if (network == null || sample.isEmpty() || amount <= 0 || amount > 128) return null;
        var crafting = network.grid().getCraftingService();
        var key = AEItemKey.of(sample);
        if (!crafting.isCraftable(key)) return null;
        if (crafting.isRequesting(key)) return new Pending(() -> "omni.wrench.job_running", () -> {});
        long desiredStock = (long) Math.max(0, network.stock(key)) + amount;
        var source = IActionSource.ofPlayer(player, network::node);
        var future = crafting.beginCraftingCalculation(player.world, new ICraftingSimulationRequester() {
            @Override public IActionSource getActionSource() { return source; }
            @Override public ae2.api.networking.IGridNode getGridNode() { return network.node(); }
        }, key, amount, CalculationStrategy.REPORT_MISSING_ITEMS);
        long deadline = System.nanoTime() + 30_000_000_000L;
        return new Pending(() -> {
            var current = resolve(player, link);
            if (current == null || current.storageIdentity() != network.storageIdentity()
                    || current.node() != network.node() || System.nanoTime() - deadline >= 0) {
                future.cancel(true);
                return "omni.wrench.job_lost";
            }
            if (!future.isDone()) return null;
            try {
                var plan = future.get();  // Future is already done; server tick never waits on calculation.
                if (plan == null || plan.simulation() || !plan.missingItems().isEmpty()
                        || plan.finalOutput() == null || !key.equals(plan.finalOutput().what()))
                    return "omni.wrench.job_missing";
                if (network.stock(key) >= desiredStock) return "omni.wrench.stock_ready";
                if (crafting.isRequesting(key)) return "omni.wrench.job_running";
                // A standalone CPU job returns output to ME storage, never to an untracked receiver.
                var result = crafting.submitJob(plan, null, null, true, source);
                return result != null && result.successful() ? "omni.wrench.job_queued" : "omni.wrench.job_cpu";
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.CancellationException failed) {
                return "omni.wrench.job_lost";
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return "omni.wrench.job_lost";
            }
        }, () -> future.cancel(true));
    }
}
