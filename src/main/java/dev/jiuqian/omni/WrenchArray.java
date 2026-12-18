package dev.jiuqian.omni;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.ArrayList;
import java.util.List;

/** Server-side survey and deliberately separate confirmation of one parallel-face rectangle. */
final class WrenchArray {
    private static final int MAX_EDGE = 9;
    private WrenchArray() {}

    static void use(EntityPlayerMP player, ItemStack wrench, BlockPos pos, EnumFacing face) {
        WorldServer world = player.getServerWorld();
        NBTTagCompound settings = wrench.getOrCreateSubCompound(WrenchItem.DATA);
        NBTTagCompound array = settings.getCompoundTag("Array");
        if (!array.hasUniqueId("Owner") || !player.getUniqueID().equals(array.getUniqueId("Owner"))
                || array.getInteger("Dim") != world.provider.getDimension()) {
            String reason = ClipItem.invalid(player, world, pos, face);
            if (reason != null) { WrenchItem.message(player, reason); return; }
            array = new NBTTagCompound();
            array.setUniqueId("Owner", player.getUniqueID());
            array.setInteger("Dim", world.provider.getDimension());
            array.setLong("First", pos.toLong());
            array.setInteger("Face", face.getIndex());
            settings.setTag("Array", array);
            WrenchItem.message(player, "omni.wrench.array_first");
            return;
        }
        if (array.getInteger("Face") != face.getIndex() || !array.hasKey("First", 4)) {
            WrenchItem.message(player, "omni.wrench.array_plane");
            return;
        }
        List<BlockPos> points = plane(BlockPos.fromLong(array.getLong("First")), pos, face);
        if (points.isEmpty()) {
            WrenchItem.message(player, "omni.wrench.array_plane");
            return;
        }

        NodeTemplate plan=settings.getBoolean("UseTemplate")?NodeTemplate.read(player):null;
        if(settings.getBoolean("UseTemplate")&&plan==null){
            WrenchItem.message(player,"omni.wrench.no_template");return;
        }
        int failures = renderAndCheck(player, points, face);
        boolean creative = player.capabilities.isCreativeMode;
        int carried = creative ? points.size() : NodeTemplate.count(player,Omni.clip);
        int shortfall = Math.max(0, points.size() - carried);
        ItemStack clip = new ItemStack(Omni.clip);
        int meReady = shortfall > 0 ? WrenchItem.pull(player, wrench, clip, shortfall, true) : 0;
        boolean confirmed = array.hasKey("Last", 4) && array.getLong("Last") == pos.toLong();
        array.setLong("Last", pos.toLong());
        if(plan!=null&&plan.tier()!=Upgrade.BASE){
            int missing=NodeTemplate.missing(player,plan.tier().item(),points.size());
            if(missing>0){
                array.removeTag("Last");
                WrenchItem.message(player,"omni.wrench.missing",missing,plan.tier().stack().getDisplayName());
                return;
            }
        }
        if (!confirmed || failures > 0) {
            WrenchItem.message(player, "omni.wrench.array_preview", points.size(), failures,
                    Math.min(carried, points.size()), meReady, Math.max(0, shortfall - meReady));
            return;
        }
        if (shortfall > meReady) {
            WrenchItem.request(player, wrench, clip, shortfall);
            return;
        }

        int material = 0;
        boolean accepted = false;
        List<Clip> installed = new ArrayList<>(points.size());
        try {
            if (!creative) {
                material = NodeTemplate.take(player, Omni.clip, points.size());
                int missing = points.size() - material;
                if (missing > 0) material += WrenchItem.pull(player, wrench, clip, missing, false);
                if (material != points.size()) return;
            }
            for (BlockPos target : points) {
                if (ClipItem.invalid(player, world, target, face) != null) return;
                Clip part = ClipItem.spawn(player, world, target, face);
                if (part == null) return;
                installed.add(part);
            }
            if(plan!=null&&!plan.paste(player,installed.stream().map(c->c.matrix).toList(),false))return;
            accepted = true;
            settings.removeTag("Array");
            WrenchItem.message(player, "omni.wrench.array_done", installed.size());
        } catch (RuntimeException | LinkageError error) {
            Omni.log.error("Omnilogistics array placement stopped; inspect the native supply if it failed mid-operation", error);
        } finally {
            if (!accepted) {
                for (Clip created : installed) created.setDead();
                while (material > 0) {
                    int batch = Math.min(material, clip.getMaxStackSize());
                    ClipItem.returnInventory(player, new ItemStack(Omni.clip, batch));
                    material -= batch;
                }
                WrenchItem.message(player, "omni.wrench.array_failed");
            }
        }
    }

    private static List<BlockPos> plane(BlockPos a, BlockPos b, EnumFacing facing) {
        if (switch (facing.getAxis()) {
            case X -> a.getX() != b.getX();
            case Y -> a.getY() != b.getY();
            case Z -> a.getZ() != b.getZ();
        }) return List.of();
        if (Math.abs((long) a.getX() - b.getX()) >= MAX_EDGE
                || Math.abs((long) a.getY() - b.getY()) >= MAX_EDGE
                || Math.abs((long) a.getZ() - b.getZ()) >= MAX_EDGE) return List.of();
        List<BlockPos> result = new ArrayList<>();
        for (BlockPos p : BlockPos.getAllInBox(a,b)) result.add(p.toImmutable());
        return result;
    }

    private static int renderAndCheck(EntityPlayerMP player, List<BlockPos> points, EnumFacing face) {
        WorldServer world = player.getServerWorld();
        int failures = 0;
        for (BlockPos p : points) {
            boolean ok = ClipItem.invalid(player, world, p, face) == null;
            if (!ok) failures++;
            if (!Clip.usable(world,p) || player.getDistanceSqToCenter(p) > 100) continue;
            world.spawnParticle(player, ok ? EnumParticleTypes.VILLAGER_HAPPY : EnumParticleTypes.SMOKE_NORMAL,
                    true, p.getX()+.5+face.getXOffset()*.57,
                    p.getY()+.5+face.getYOffset()*.57, p.getZ()+.5+face.getZOffset()*.57,
                    4, .14, .14, .14, .01);
        }
        return failures;
    }

    static boolean plainClip(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() == Omni.clip && stack.getItemDamage() == 0
                && !stack.hasTagCompound();
    }
}
