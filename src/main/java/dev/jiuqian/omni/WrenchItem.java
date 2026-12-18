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

/** The held wrench owns its mode, supply link, survey, and node template. */
@Mod.EventBusSubscriber(modid = Omni.ID)
public final class WrenchItem extends Item {
    static final String DATA = "OmniWrench";
    static final int SINGLE=0, ARRAY=1, SUPPLY=2, COPY=3, MODES=4;
    private static final Map<UUID, AeWrench.Pending> JOBS = new HashMap<>();

    @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        if (hand != EnumHand.MAIN_HAND) return new ActionResult<>(EnumActionResult.PASS,stack);
        if (!world.isRemote && player instanceof EntityPlayerMP server && allowed(server)) {
            if (player.isSneaking()) {
                message(server,"omni.wrench.scroll");
            } else if(mode(stack)==SINGLE || mode(stack)==COPY){
                ConsoleControl.open(server);
            } else if(mode(stack)==ARRAY){
                var tag=stack.getOrCreateSubCompound(DATA);
                boolean apply=!tag.getBoolean("UseTemplate");
                if(apply&&NodeTemplate.read(server)==null){message(server,"omni.wrench.no_template");}
                else {
                    tag.setBoolean("UseTemplate",apply);
                    tag.removeTag("Array");
                    message(server,apply?"omni.wrench.template_on":"omni.wrench.template_off");
                }
            } else if (mode(stack) == SUPPLY) {
                Upgrade card=Upgrade.of(player.getHeldItemOffhand());
                Item wanted=card==Upgrade.BASE?Omni.clip:card.item();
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
        if (hand != EnumHand.MAIN_HAND) return EnumActionResult.PASS;
        if (mode==SINGLE || mode==COPY) {
            Clip clip=ClipItem.at(world,pos);
            // The whole attached face is a convenient open/copy target. Dismount only at the socket.
            if(clip!=null&&clip.outward()==side){
                if(mode!=SINGLE || !player.isSneaking())clip.processInitialInteract(player,hand);
                else if(player instanceof EntityPlayerMP mp)message(mp,"omni.wrench.aim");
                return EnumActionResult.SUCCESS;
            }
            return EnumActionResult.PASS;
        }
        if (world.isRemote) return EnumActionResult.SUCCESS;
        if (!(player instanceof EntityPlayerMP server) || !allowed(server)) return EnumActionResult.FAIL;
        try {
            if (mode == ARRAY) {
                WrenchArray.use(server,stack,pos,side);
            } else {
                var old=location(stack);
                if(old!=null && old.getInteger("Dimension")==player.dimension && old.getLong("Pos")==pos.toLong()
                        && old.getInteger("Face")==side.getIndex()){
                    stack.getOrCreateSubCompound(DATA).removeTag("Link");
                    message(server,"omni.wrench.unlinked");
                    return EnumActionResult.SUCCESS;
                }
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

    static void cycle(EntityPlayerMP player,int delta){
        var stack=player.getHeldItemMainhand();
        if(!allowed(player)||stack.getItem()!=Omni.wrench||Math.abs(delta)!=1)return;
        var tag=stack.getOrCreateSubCompound(DATA);
        int next=Math.floorMod(mode(stack)+delta,MODES);
        tag.setInteger("Mode",next);
        tag.removeTag("Array");
        player.inventory.markDirty();
        message(player,"omni.wrench.mode."+next);
    }

    public static final class Scroll implements net.minecraftforge.fml.common.network.simpleimpl.IMessage {
        int delta;
        public Scroll(){}
        Scroll(int delta){this.delta=delta;}
        @Override public void toBytes(io.netty.buffer.ByteBuf b){b.writeByte(delta);}
        @Override public void fromBytes(io.netty.buffer.ByteBuf b){delta=b.readByte();}
    }
    public static final class Switch implements net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler<Scroll,net.minecraftforge.fml.common.network.simpleimpl.IMessage>{
        @Override public net.minecraftforge.fml.common.network.simpleimpl.IMessage onMessage(Scroll m,net.minecraftforge.fml.common.network.simpleimpl.MessageContext ctx){
            var p=ctx.getServerHandler().player;
            p.getServerWorld().addScheduledTask(()->cycle(p,m.delta));
            return null;
        }
    }

    static int mode(ItemStack stack) {
        var tag = stack.getSubCompound(DATA);
        int mode = tag == null ? 0 : tag.getInteger("Mode");
        return mode >= SINGLE && mode < MODES ? mode : SINGLE;
    }

    static boolean linked(ItemStack wrench){return location(wrench)!=null;}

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

    static void stop(){
        for(var job:JOBS.values())job.cancel().run();
        JOBS.clear();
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
        if(NodeTemplate.present(stack))tooltip.add(new TextComponentTranslation("omni.wrench.template_ready").getFormattedText());
        if(location(stack)!=null)tooltip.add(new TextComponentTranslation("omni.wrench.linked").getFormattedText());
        tooltip.add(new TextComponentTranslation("omni.wrench.scroll").getFormattedText());
        tooltip.add(new TextComponentTranslation("omni.wrench.help."+mode(stack)).getFormattedText());
    }
}
