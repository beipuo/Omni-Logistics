package dev.jiuqian.omni;

import net.minecraft.block.Block;
import net.minecraft.block.material.*;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.*;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;

final class RelayBlock extends Block {
    RelayBlock() {
        super(Material.IRON);
        setHardness(2.5f);
        setResistance(8);
        setHarvestLevel("pickaxe", 0);
    }

    @Override public EnumPushReaction getPushReaction(IBlockState state) { return EnumPushReaction.BLOCK; }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new Relay(); }

    @Override public void onBlockPlacedBy(World w, BlockPos pos, IBlockState state,
                                          EntityLivingBase by, ItemStack stack) {
        if (!w.isRemote && w.getTileEntity(pos) instanceof Relay node)
            node.claim(by instanceof EntityPlayerMP && !(by instanceof FakePlayer) ? by.getUniqueID() : null);
    }

    @Override public boolean onBlockActivated(World w, BlockPos pos, IBlockState state,
            EntityPlayer player, EnumHand hand, EnumFacing side, float x, float y, float z) {
        if (hand != EnumHand.MAIN_HAND) return false;
        if (!w.isRemote && player instanceof EntityPlayerMP p && w.getTileEntity(pos) instanceof Relay r) {
            if (!r.mayEdit(p)) {
                p.sendStatusMessage(new TextComponentTranslation("omni.denied"), true);
            } else if (p.getHeldItemMainhand().getItem() == Omni.wrench) {
                Edit.show(p, r);
            } else {
                p.sendStatusMessage(new TextComponentTranslation("omni.hint"), true);
            }
        }
        return true;
    }

    @Override public void breakBlock(World w, BlockPos pos, IBlockState state) {
        if (!w.isRemote && w.getTileEntity(pos) instanceof Relay r) r.release();
        super.breakBlock(w, pos, state);
    }
}
