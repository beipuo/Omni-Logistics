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
        BlockPos anchor = pos.offset(side);
        if (w.isRemote) return EnumActionResult.SUCCESS;
        if (!(p instanceof EntityPlayerMP) || p instanceof FakePlayer || p.isSpectator()
                || p.getDistanceSqToCenter(pos) > 36 || !Clip.usable(w,pos) || !Clip.usable(w,anchor)
                || !w.getWorldBorder().contains(anchor) || !w.isBlockModifiable(p,pos)
                || !w.isBlockModifiable(p,anchor) || !p.canPlayerEdit(anchor,side,p.getHeldItem(hand))
                || !w.getBlockState(anchor).getBlock().isReplaceable(w, anchor)) return EnumActionResult.FAIL;
        TileEntity tile = w.getTileEntity(pos);
        boolean supported = false;
        try {
            supported = tile != null && !tile.isInvalid() && !(tile instanceof Relay)
                    && Relay.compatible(tile,side,p.getUniqueID());
        } catch (RuntimeException | LinkageError e) {
            Omni.log.warn("Could not inspect Omnilogistics attachment face at {}",pos,e);
        }
        if (!supported) {
            p.sendStatusMessage(new TextComponentTranslation("omni.no_host"), true);
            return EnumActionResult.FAIL;
        }
        if (!w.getEntitiesWithinAABB(Clip.class,new AxisAlignedBB(anchor),
                c -> !c.isDead && c.host().equals(pos) && c.outward() == side).isEmpty()) {
            p.sendStatusMessage(new TextComponentTranslation("omni.occupied"), true);
            return EnumActionResult.FAIL;
        }
        Clip clip = new Clip(w);
        clip.bind(pos,side,p.getUniqueID());
        if (!w.spawnEntity(clip)) return EnumActionResult.FAIL;
        if (!p.capabilities.isCreativeMode) p.getHeldItem(hand).shrink(1);
        return EnumActionResult.SUCCESS;
    }
}
