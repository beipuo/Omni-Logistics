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
    @Override public EnumActionResult onItemUseFirst(EntityPlayer p, World w, BlockPos pos, EnumFacing side,
            float x, float y, float z,EnumHand hand) {
        if(!w.isBlockLoaded(pos,false)||w.getTileEntity(pos)==null)return EnumActionResult.PASS;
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
        w.playSound(null,pos,net.minecraft.init.SoundEvents.BLOCK_STONE_BUTTON_CLICK_ON,SoundCategory.BLOCKS,.5f,1.35f);
        return EnumActionResult.SUCCESS;
    }

    static Clip at(World w,BlockPos pos) {
        var matches=w.getEntitiesWithinAABB(Clip.class,new AxisAlignedBB(pos).grow(1),
                c -> !c.isDead && c.host().equals(pos));
        return matches.isEmpty()?null:matches.get(0);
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
        if(NetworkBlacklist.host(Clip.hostType(w,pos)))return "omni.indicator.restricted";
        TileEntity tile = w.getTileEntity(pos);
        boolean supported = false;
        try {
            if (tile != null && !tile.isInvalid()) {
                for (EnumFacing candidate : EnumFacing.values()) {
                    if (Relay.compatible(tile,candidate,p.getUniqueID())) {supported = true; break;}
                }
            }
        } catch (RuntimeException | LinkageError e) {
            Omni.log.warn("Could not inspect Omnilogistics attachment face at {}",pos,e);
        }
        if (!supported) return "omni.no_host";
        if (at(w,pos)!=null) return "omni.occupied";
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

    /** The vanilla helper can discard overflow in creative mode. Keep the true remainder. */
    static boolean store(EntityPlayer player,ItemStack stack){
        var inventory=player.inventory;
        int limit=Math.min(stack.getMaxStackSize(),inventory.getInventoryStackLimit());
        for(int pass=0;pass<2&&!stack.isEmpty();pass++){
            for(int i=0;i<inventory.mainInventory.size()&&!stack.isEmpty();i++){
                ItemStack current=inventory.getStackInSlot(i);
                if(pass==0){
                    if(!ItemPort.equal(stack,current)||current.getCount()>=limit)continue;
                    int n=Math.min(limit-current.getCount(),stack.getCount());
                    current.grow(n);
                    stack.shrink(n);
                }else if(current.isEmpty()){
                    inventory.setInventorySlotContents(i,stack.splitStack(Math.min(limit,stack.getCount())));
                }
            }
        }
        inventory.markDirty();
        return stack.isEmpty();
    }

    static void returnInventory(EntityPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        store(player,stack);
        while(!stack.isEmpty()){
            var drop = player.dropItem(stack.splitStack(Math.min(stack.getMaxStackSize(),stack.getCount())), false, false);
            if (drop != null) drop.setOwner(player.getName());
        }
        if (player instanceof EntityPlayerMP server) server.inventoryContainer.detectAndSendChanges();
    }
}
