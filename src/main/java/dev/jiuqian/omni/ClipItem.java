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
        BlockPos anchor = pos.offset(side);
        if (w.isRemote) return EnumActionResult.SUCCESS;
        if (!(p instanceof EntityPlayerMP) || p instanceof FakePlayer || p.isSpectator()
                || p.getDistanceSqToCenter(pos) > 36 || !Clip.usable(w,pos) || !Clip.usable(w,anchor)
                || !w.getWorldBorder().contains(anchor) || !w.isBlockModifiable(p,pos)
                || !w.isBlockModifiable(p,anchor) || !p.canPlayerEdit(anchor,side,clipStack)
                || !w.isAreaLoaded(pos,1,false) || !w.getBlockState(anchor).getBlock().isReplaceable(w, anchor)) return EnumActionResult.FAIL;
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
        if (!supported) {
            p.sendStatusMessage(new TextComponentTranslation("omni.no_host"), true);
            return EnumActionResult.FAIL;
        }
        if (!w.getEntitiesWithinAABB(Clip.class,new AxisAlignedBB(pos).grow(1),
                c -> !c.isDead && c.host().equals(pos)).isEmpty()) {
            p.sendStatusMessage(new TextComponentTranslation("omni.occupied"), true);
            return EnumActionResult.FAIL;
        }
        Clip clip = new Clip(w);
        clip.bind(pos,side,p.getUniqueID());
        if (!w.spawnEntity(clip)) return EnumActionResult.FAIL;
        if (!p.capabilities.isCreativeMode) clipStack.shrink(1);
        return EnumActionResult.SUCCESS;
    }
}
