package dev.jiuqian.omni;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** Sneak-use feeds a real clip from the player's carried inventory. */
final class WrenchItem extends Item {
    @Override public EnumActionResult onItemUse(EntityPlayer player,World world,BlockPos pos,EnumHand hand,
                                                EnumFacing side,float x,float y,float z) {
        if (hand != EnumHand.MAIN_HAND || !player.isSneaking()) return EnumActionResult.PASS;
        ItemStack candidate=player.getHeldItemOffhand();
        if (candidate.getItem() != Omni.clip) {
            candidate=ItemStack.EMPTY;
            for (ItemStack stack:player.inventory.mainInventory) if (stack.getItem()==Omni.clip) {candidate=stack;break;}
        }
        return candidate.isEmpty() ? EnumActionResult.PASS : ClipItem.attach(player,world,pos,side,candidate);
    }
}
