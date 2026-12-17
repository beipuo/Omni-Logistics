package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ae2s.AeWrench;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Single-placement, two-corner survey, and explicit native ME supply modes. */
@Mod.EventBusSubscriber(modid = Omni.ID)
public final class WrenchItem extends Item {
    private static final String DATA = "OmniWrench";
    private static final int SINGLE = 0, ARRAY = 1, SUPPLY = 2;
    private static final Map<UUID, AeWrench.Pending> JOBS = new HashMap<>();

    @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        if (hand != EnumHand.MAIN_HAND) return new ActionResult<>(EnumActionResult.PASS,stack);
        if (!world.isRemote && player instanceof EntityPlayerMP server && allowed(server)) {
            if (player.isSneaking()) {
                var tag = stack.getOrCreateSubCompound(DATA);
                int next = (mode(stack) + 1) % 3;
                tag.setInteger("Mode", next);
                tag.removeTag("Array");
                message(server, "omni.wrench.mode." + next);
            } else if (mode(stack) == SUPPLY) {
                Item hold = player.getHeldItemOffhand().getItem();
                Item wanted = hold == Omni.clip || hold == Omni.accelerator || hold == Omni.dimensional
                        || hold == Omni.nativeChip || hold == Omni.eternal ? hold : Omni.clip;
                ItemStack sample = new ItemStack(wanted);
                try {
                    int n = pull(server,stack,sample,1,false);
                    if (n > 0) {
                        sample.setCount(n);
                        ClipItem.returnInventory(server,sample);
                        message(server,"omni.wrench.received",n,sample.getDisplayName());
                    } else request(server,stack,sample,1);
                } catch (RuntimeException | LinkageError error) {
                    Omni.log.error("Native Omnilogistics supply stopped", error);
                    message(server,"omni.wrench.job_lost");
                }
            } else return new ActionResult<>(EnumActionResult.PASS,stack);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS,stack);
    }

    @Override public EnumActionResult onItemUseFirst(EntityPlayer player, World world, BlockPos pos, EnumFacing side,
            float x, float y, float z, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        int mode = mode(stack);
        if (hand != EnumHand.MAIN_HAND || mode == SINGLE) return EnumActionResult.PASS;
        if (world.isRemote) return EnumActionResult.SUCCESS;
        if (!(player instanceof EntityPlayerMP server) || !allowed(server)) return EnumActionResult.FAIL;
        try {
            if (mode == ARRAY) {
                WrenchArray.use(server,stack,pos,side);
            } else {
                NBTTagCompound link = Loader.isModLoaded("ae2") ? AeWrench.bind(server,pos,side) : null;
                if (link == null) {
                    message(server,"omni.wrench.link_denied");
                    return EnumActionResult.FAIL;
                }
                stack.getOrCreateSubCompound(DATA).setTag("Link",link);
                message(server,"omni.wrench.linked");
            }
        } catch (RuntimeException | LinkageError error) {
            Omni.log.error("Omnilogistics native or array operation stopped", error);
            message(server,"omni.wrench.job_lost");
            return EnumActionResult.FAIL;
        }
        return EnumActionResult.SUCCESS;
    }

    @Override public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
            EnumFacing side,float x,float y,float z) {
        ItemStack tool = player.getHeldItem(hand);
        if (hand != EnumHand.MAIN_HAND || !player.isSneaking() || mode(tool) != SINGLE) return EnumActionResult.PASS;
        ItemStack clip = player.getHeldItemOffhand();
        if (!WrenchArray.plainClip(clip)) {
            clip = ItemStack.EMPTY;
            for (ItemStack stack : player.inventory.mainInventory) {
                if (WrenchArray.plainClip(stack)) { clip=stack; break; }
            }
        }
        if (!clip.isEmpty()) return ClipItem.attach(player,world,pos,side,clip);
        if (world.isRemote) return EnumActionResult.SUCCESS;
        if (!(player instanceof EntityPlayerMP server) || !allowed(server)) return EnumActionResult.FAIL;
        String reason = ClipItem.invalid(server,world,pos,side);
        if (reason != null) {
            message(server,reason);
            return EnumActionResult.FAIL;
        }
        ItemStack supply = new ItemStack(Omni.clip);
        if (server.capabilities.isCreativeMode) return ClipItem.attach(server,world,pos,side,supply);
        try {
            if (pull(server,tool,supply,1,false) == 0) {
                request(server,tool,supply,1);
                return EnumActionResult.FAIL;
            }
            EnumActionResult result = ClipItem.attach(server,world,pos,side,supply);
            // If placement failed before staging the supply, it remains available to return.
            ClipItem.returnInventory(server,supply);
            return result;
        } catch (RuntimeException | LinkageError error) {
            Omni.log.error("Omnilogistics clip supply stopped", error);
            message(server,"omni.wrench.job_lost");
            return EnumActionResult.FAIL;
        }
    }

    private static boolean allowed(EntityPlayerMP player) {
        return !(player instanceof FakePlayer) && !player.isSpectator() && player.isEntityAlive()
                && player.getServerWorld().isCallingFromMinecraftThread();
    }

    private static int mode(ItemStack stack) {
        var tag = stack.getSubCompound(DATA);
        int mode = tag == null ? 0 : tag.getInteger("Mode");
        return mode >= SINGLE && mode <= SUPPLY ? mode : SINGLE;
    }

    private static NBTTagCompound location(ItemStack wrench) {
        var tag = wrench.getSubCompound(DATA);
        return tag != null && tag.hasKey("Link",10) ? tag.getCompoundTag("Link") : null;
    }

    static int pull(EntityPlayerMP player, ItemStack wrench, ItemStack sample, int amount, boolean simulate) {
        var link = location(wrench);
        return link != null && Loader.isModLoaded("ae2") ? AeWrench.pull(player,link,sample,amount,simulate) : 0;
    }

    static void request(EntityPlayerMP player, ItemStack wrench, ItemStack sample, int amount) {
        if (amount <= 0) return;
        if (JOBS.containsKey(player.getUniqueID())) { message(player,"omni.wrench.job_running"); return; }
        var link = location(wrench);
        if (link == null || !Loader.isModLoaded("ae2")) { message(player,"omni.wrench.not_linked"); return; }
        int stock = AeWrench.stock(player,link,sample);
        if (stock < 0) { message(player,"omni.wrench.link_denied"); return; }
        if (stock >= amount) { message(player,"omni.wrench.stock_power"); return; }
        var pending = AeWrench.craft(player,link,sample,amount-stock);
        if (pending == null) { message(player,"omni.wrench.job_missing"); return; }
        JOBS.put(player.getUniqueID(),pending);
        message(player,"omni.wrench.job_planning");
    }

    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof EntityPlayerMP player)) return;
        var pending = JOBS.get(player.getUniqueID());
        if (pending == null) return;
        String status;
        try {
            status = allowed(player) ? pending.status().get() : "omni.wrench.job_lost";
        } catch (RuntimeException | LinkageError error) {
            Omni.log.error("Omnilogistics could not submit native ME crafting", error);
            status = "omni.wrench.job_lost";
        }
        if (status == null) return;
        JOBS.remove(player.getUniqueID());
        pending.cancel().run();
        message(player,status);
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.player.world.isRemote) return;
        var pending = JOBS.remove(e.player.getUniqueID());
        if (pending != null) pending.cancel().run();
    }

    static void message(EntityPlayerMP player, String key, Object... args) {
        player.sendStatusMessage(new TextComponentTranslation(key,args),true);
    }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, World world, List<String> tooltip, ITooltipFlag flag) {
        tooltip.add(new TextComponentTranslation("omni.wrench.mode." + mode(stack)).getFormattedText());
        tooltip.add(new TextComponentTranslation("omni.wrench.instructions").getFormattedText());
    }
}
