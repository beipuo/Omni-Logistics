package dev.jiuqian.omni;

import net.minecraft.entity.player.*;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.*;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;

final class ClipItem extends Item {
    @Override public EnumActionResult onItemUse(EntityPlayer p, World w, BlockPos pos, EnumHand hand,
            EnumFacing side, float x, float y, float z) {
        return attach(p,w,pos,side,p.getHeldItem(hand));
    }

    static EnumActionResult attach(EntityPlayer p,World w,BlockPos pos,EnumFacing side,ItemStack clipStack) {
        if (clipStack.isEmpty() || clipStack.getItem() != Omni.clip) return EnumActionResult.FAIL;
        if (w.isRemote) return EnumActionResult.SUCCESS;
        String reason = invalid(p,w,pos,side);
        if (reason != null) {
            p.sendStatusMessage(new TextComponentTranslation(reason), true);
            return EnumActionResult.FAIL;
        }
        boolean take = !p.capabilities.isCreativeMode;
        if (take) clipStack.shrink(1);
        if (spawn(p,w,pos,side) == null) {
            if (take) returnInventory(p, new ItemStack(Omni.clip));
            return EnumActionResult.FAIL;
        }
        return EnumActionResult.SUCCESS;
    }

    /** Shared preflight for single and array placement. Never changes any inventory or host. */
    static String invalid(EntityPlayer p, World w, BlockPos pos, EnumFacing side) {
        BlockPos anchor = pos.offset(side);
        if (!(p instanceof EntityPlayerMP) || p instanceof FakePlayer || p.isSpectator() || p.world != w
                || !p.isEntityAlive() || p.getDistanceSqToCenter(pos) > 36
                || !Clip.usable(w,pos) || !Clip.usable(w,anchor)
                || !w.getWorldBorder().contains(pos) || !w.getWorldBorder().contains(anchor)
                || !w.isBlockModifiable(p,pos) || !w.isBlockModifiable(p,anchor)
                || !p.canPlayerEdit(anchor,side,new ItemStack(Omni.clip))
                || !w.isAreaLoaded(pos,1,false) || !w.getBlockState(anchor).getBlock().isReplaceable(w, anchor))
            return "omni.wrench.host_denied";
        TileEntity tile = w.getTileEntity(pos);
        boolean supported = false;
        try {
            if (tile != null && !tile.isInvalid() && !(tile instanceof Relay)) {
                for (EnumFacing candidate : EnumFacing.values()) {
                    if (Relay.compatible(tile,candidate,p.getUniqueID())) {supported = true; break;}
                }
            }
        } catch (RuntimeException | LinkageError e) {
            Omni.log.warn("Could not inspect Omnilogistics attachment face at {}",pos,e);
        }
        if (!supported) return "omni.no_host";
        if (!w.getEntitiesWithinAABB(Clip.class,new AxisAlignedBB(pos).grow(1),
                c -> !c.isDead && c.host().equals(pos)).isEmpty()) return "omni.occupied";
        return null;
    }

    static Clip spawn(EntityPlayer p, World w, BlockPos pos, EnumFacing side) {
        Clip clip = new Clip(w);
        try {
            clip.bind(pos,side,p.getUniqueID());
            if (w.spawnEntity(clip)) return clip;
        } catch (RuntimeException | LinkageError failed) {
            Omni.log.warn("Omni clip placement failed at {}", pos, failed);
        }
        clip.setDead();
        return null;
    }

    static void returnInventory(EntityPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        player.inventory.addItemStackToInventory(stack);
        if (!stack.isEmpty()) {
            var drop = player.dropItem(stack, false, false);
            if (drop != null) drop.setOwner(player.getName());
        }
        if (player instanceof EntityPlayerMP server) server.inventoryContainer.detectAndSendChanges();
    }
}
