package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ae2s.AePatterns;
import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.*;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.*;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Physical card stores a template, not the ingredients it represents. */
@Mod.EventBusSubscriber(modid=Omni.ID)
public final class RecipeCardItem extends Item {
    private static final String DATA="OmniRecipe";
    private static RecipeCardItem item;
    private static SimpleNetworkWrapper wire;
    private record Session(long ticket,EnumHand hand,ItemStack card,World world,long until){}
    private static final Map<UUID,Session> sessions=new HashMap<>();

    static void init(){
        wire=NetworkRegistry.INSTANCE.newSimpleChannel("omni_card_v1");
        wire.registerMessage(Open.class,View.class,0,Side.CLIENT);
        wire.registerMessage(Apply.class,Command.class,1,Side.SERVER);
    }

    @SubscribeEvent public static void register(RegistryEvent.Register<Item> e){
        item=new RecipeCardItem();
        item.setRegistryName(Omni.id("recipe_card")).setTranslationKey(Omni.ID+".recipe_card")
                .setCreativeTab(CreativeTabs.REDSTONE).setMaxStackSize(1);
        e.getRegistry().register(item);
    }

    @SubscribeEvent public static void logout(net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent e){
        if(!e.player.world.isRemote)sessions.remove(e.player.getUniqueID());
    }

    static void clear(){sessions.clear();}

    @SideOnly(Side.CLIENT)
    @Mod.EventBusSubscriber(modid=Omni.ID,value=Side.CLIENT)
    public static final class Models {
        @SubscribeEvent public static void register(net.minecraftforge.client.event.ModelRegistryEvent e){
            net.minecraftforge.client.model.ModelLoader.setCustomModelResourceLocation(item,0,
                    new net.minecraft.client.renderer.block.model.ModelResourceLocation(item.getRegistryName(),"inventory"));
        }
    }

    static NBTTagCompound ghostRecipe(ItemStack stack){
        if(stack==null||stack.isEmpty()||stack.getItem()!=item)return null;
        NBTTagCompound tag=stack.getTagCompound();
        if(tag==null||!tag.hasKey(DATA))return new NBTTagCompound();
        if(!tag.hasKey(DATA,10))throw new IllegalArgumentException("Invalid card data");
        return RecipeSpec.read(tag.getCompoundTag(DATA)).write();
    }

    @Override public ActionResult<ItemStack> onItemRightClick(World w,EntityPlayer p,EnumHand hand){
        ItemStack stack=p.getHeldItem(hand);
        if(!w.isRemote&&p instanceof EntityPlayerMP mp&&!(mp instanceof FakePlayer)&&!p.isSpectator()){
            try{
                NBTTagCompound recipe=ghostRecipe(stack);
                if(recipe==null)return new ActionResult<>(EnumActionResult.FAIL,stack);
                Session s=new Session(ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE),hand,stack,w,w.getTotalWorldTime()+2400);
                sessions.put(mp.getUniqueID(),s);
                show(mp,s,recipe,false);
            }catch(RuntimeException malformed){rejected(mp,"bad_recipe");}
        }
        return new ActionResult<>(EnumActionResult.SUCCESS,stack);
    }

    private static void show(EntityPlayerMP p,Session s,NBTTagCompound recipe,boolean update){
        View v=new View();v.ticket=s.ticket;v.update=update;v.raw=GhostData.encode(recipe);
        wire.sendTo(v,p);
    }

    private static void rejected(EntityPlayerMP player,String k){
        player.sendStatusMessage(new TextComponentTranslation("omni.ext."+k),true);
    }

    public static final class View implements IMessage {
        long ticket;boolean update;byte[] raw=new byte[0];
        @Override public void toBytes(ByteBuf b){b.writeLong(ticket).writeBoolean(update);GhostData.write(b,raw);}
        @Override public void fromBytes(ByteBuf b){ticket=b.readLong();update=b.readBoolean();raw=GhostData.read(b);}
    }

    public static final class Command implements IMessage {
        long ticket;int action;byte[] raw=new byte[0];
        @Override public void toBytes(ByteBuf b){b.writeLong(ticket).writeByte(action);GhostData.write(b,raw);}
        @Override public void fromBytes(ByteBuf b){ticket=b.readLong();action=b.readUnsignedByte();raw=GhostData.read(b);}
    }

    public static final class Open implements IMessageHandler<View,IMessage> {
        @Override public IMessage onMessage(View view,MessageContext c){Client.show(view);return null;}
    }

    @SideOnly(Side.CLIENT)
    private static final class Client {
        private static long active;
        private static RecipeEditor activeScreen;
        static void show(View view){
            var mc=net.minecraft.client.Minecraft.getMinecraft();
            mc.addScheduledTask(()->{
                if(mc.player==null)return;
                NBTTagCompound data=GhostData.decode(view.raw);
                if(view.update){
                    if(active==view.ticket&&activeScreen!=null&&mc.currentScreen==activeScreen)activeScreen.replace(data);
                    return;
                }
                active=view.ticket;
                activeScreen=new RecipeEditor(mc.currentScreen,data,recipe->send(view.ticket,0,recipe),
                        ()->send(view.ticket,1,new NBTTagCompound()),false);
                mc.displayGuiScreen(activeScreen);
            });
        }

        static void send(long ticket,int action,NBTTagCompound recipe){
            Command c=new Command();c.ticket=ticket;c.action=action;c.raw=GhostData.encode(recipe);wire.sendToServer(c);
        }
    }

    public static final class Apply implements IMessageHandler<Command,IMessage> {
        @Override public IMessage onMessage(Command c,MessageContext ctx){
            EntityPlayerMP p=ctx.getServerHandler().player;
            p.getServerWorld().addScheduledTask(()->{
                Session s=sessions.get(p.getUniqueID());
                if(s==null||s.ticket!=c.ticket||p.world!=s.world||p.world.getTotalWorldTime()>s.until
                        ||p.getHeldItem(s.hand)!=s.card||s.card.getItem()!=item||!p.isEntityAlive()||p.isSpectator())return;
                try{
                    if(c.action==0){
                        RecipeSpec plan=RecipeSpec.read(GhostData.decode(c.raw));
                        NBTTagCompound tag=s.card.getTagCompound();
                        if(plan.empty()){
                            if(tag!=null)tag.removeTag(DATA);
                        }else{
                            if(tag==null){tag=new NBTTagCompound();s.card.setTagCompound(tag);}
                            tag.setTag(DATA,plan.write());
                        }
                        sessions.remove(p.getUniqueID(),s);p.inventory.markDirty();
                        p.sendStatusMessage(new TextComponentTranslation("omni.saved"),true);
                    }else if(c.action==1&&c.raw.length==0){
                        EnumHand other=s.hand==EnumHand.MAIN_HAND?EnumHand.OFF_HAND:EnumHand.MAIN_HAND;
                        NBTTagCompound raw=Loader.isModLoaded("ae2")?Native.recipe(p.getHeldItem(other),p.world):null;
                        if(raw==null){rejected(p,"pattern_unavailable");return;}
                        show(p,s,RecipeSpec.read(raw).write(),true);
                    }else rejected(p,"bad_recipe");
                }catch(RuntimeException | LinkageError invalid){rejected(p,c.action==1?"pattern_unavailable":"bad_recipe");}
            });
            return null;
        }
    }

    private static final class Native {
        static NBTTagCompound recipe(ItemStack pattern,World world){return AePatterns.recipe(pattern,world);}
    }
}
