package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.*;
import net.minecraft.item.*;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.*;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.*;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.*;

@Mod.EventBusSubscriber(modid=Omni.ID)
public final class ConsoleControl {
    private static final int PAGE=7;
    private static final UUID NONE=new UUID(0,0);
    private static SimpleNetworkWrapper wire;
    private static Block block;
    static Item shell;
    private static final Map<UUID,Session> sessions=new HashMap<>();

    private record Session(long key,Desk desk,long end) {}
    private record Row(UUID id,String text) {}

    static void init(Object instance) {
        GameRegistry.registerTileEntity(Desk.class,Omni.id("console"));
        wire=NetworkRegistry.INSTANCE.newSimpleChannel("omni_console_v1");
        wire.registerMessage(QueryHandler.class,Query.class,0,Side.SERVER);
        wire.registerMessage(ViewHandler.class,View.class,1,Side.CLIENT);
    }
    static void logout(UUID player) {sessions.remove(player);}
    static void stop() {sessions.clear();}

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> e) {
        block=new DeskBlock().setRegistryName(Omni.id("console"))
                .setTranslationKey(Omni.ID+".console").setCreativeTab(CreativeTabs.REDSTONE);
        e.getRegistry().register(block);
    }
    @SubscribeEvent public static void items(RegistryEvent.Register<Item> e) {
        shell=new ItemBlock(block).setRegistryName(Omni.id("console"));
        e.getRegistry().register(shell);
    }
    public static final class Desk extends TileEntity {
        private UUID owner;
        @Override public boolean onlyOpsCanSetNbt() {return true;}
        @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
            super.writeToNBT(tag); if(owner!=null) tag.setUniqueId("Owner",owner); return tag;
        }
        @Override public void readFromNBT(NBTTagCompound tag) {
            super.readFromNBT(tag); owner=tag.hasUniqueId("Owner")?tag.getUniqueId("Owner"):null;
        }
    }
    private static final class DeskBlock extends Block {
        DeskBlock(){super(Material.IRON);setHardness(3f);setResistance(8f);}
        @Override public boolean hasTileEntity(IBlockState state){return true;}
        @Override public TileEntity createTileEntity(World w,IBlockState state){return new Desk();}
        @Override public void onBlockPlacedBy(World w,BlockPos pos,IBlockState state,EntityLivingBase by,ItemStack stack){
            if (!w.isRemote && w.getTileEntity(pos) instanceof Desk desk) {
                desk.owner=by instanceof EntityPlayerMP && !(by instanceof net.minecraftforge.common.util.FakePlayer)
                        ? by.getUniqueID():null;
                desk.markDirty();
            }
        }
        @Override public boolean onBlockActivated(World world,BlockPos pos,IBlockState state,EntityPlayer player,
                EnumHand hand,EnumFacing face,float x,float y,float z) {
            if(hand!=EnumHand.MAIN_HAND) return false;
            if(!world.isRemote && player instanceof EntityPlayerMP p && world.getTileEntity(pos) instanceof Desk d && near(p,d)) {
                Session s=new Session(ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE),d,world.getTotalWorldTime()+3600);
                sessions.put(p.getUniqueID(),s);
                publish(p,s,NONE,0,0,null);
            }
            return true;
        }
    }

    private static boolean near(EntityPlayerMP p,Desk d) {
        World w=d.getWorld(); BlockPos a=d.getPos();
        return w==p.world && !p.isSpectator() && p.isEntityAlive() && p.getUniqueID().equals(d.owner)
                && p.getDistanceSqToCenter(a)<=36 && Clip.usable(w,a) && w.getTileEntity(a)==d
                && w.isBlockModifiable(p,a) && !(p instanceof net.minecraftforge.common.util.FakePlayer);
    }
    private static boolean valid(EntityPlayerMP p,Session s) {
        return sessions.get(p.getUniqueID())==s && near(p,s.desk) && p.world.getTotalWorldTime()<=s.end;
    }

    private static void uuid(ByteBuf b,UUID id){b.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits());}
    private static UUID uuid(ByteBuf b){return new UUID(b.readLong(),b.readLong());}

    public static final class Query implements IMessage {
        long token; int tab,page,op;
        UUID net=NONE,node=NONE;
        String value="";
        @Override public void toBytes(ByteBuf b){
            b.writeLong(token).writeByte(tab).writeInt(page).writeByte(op);
            uuid(b,net);uuid(b,node);Edit.put(b,value,64);
        }
        @Override public void fromBytes(ByteBuf b){
            token=b.readLong();tab=b.readUnsignedByte();page=b.readInt();op=b.readUnsignedByte();
            net=uuid(b);node=uuid(b);value=Edit.get(b,64);
        }
    }
    public static final class View implements IMessage {
        long token; int tab,page;
        UUID net=NONE;
        String title="";
        boolean more,focus,owns;
        int dimension; long pos;
        List<Row> rows=List.of();
        @Override public void toBytes(ByteBuf b){
            b.writeLong(token).writeByte(tab).writeInt(page).writeBoolean(more).writeBoolean(owns).writeBoolean(focus)
                    .writeInt(dimension).writeLong(pos);
            uuid(b,net);Edit.put(b,title,52);
            b.writeByte(rows.size());
            for(Row r:rows){uuid(b,r.id);Edit.put(b,r.text,110);}
        }
        @Override public void fromBytes(ByteBuf b){
            token=b.readLong();tab=b.readUnsignedByte();page=b.readInt();more=b.readBoolean();owns=b.readBoolean();
            focus=b.readBoolean();dimension=b.readInt();pos=b.readLong();net=uuid(b);title=Edit.get(b,52);
            int n=b.readUnsignedByte();if(n>PAGE||tab>4||page<0) throw new IllegalArgumentException("console page");
            List<Row> out=new ArrayList<>();
            for(int i=0;i<n;i++)out.add(new Row(uuid(b),Edit.get(b,110)));
            rows=out;
        }
    }
    public static final class QueryHandler implements IMessageHandler<Query,IMessage> {
        @Override public IMessage onMessage(Query q,MessageContext c){
            EntityPlayerMP p=c.getServerHandler().player;
            p.getServerWorld().addScheduledTask(()->{
                try{ handle(p,q); } catch(RuntimeException malformed){reject(p);}
            });
            return null;
        }
    }
    public static final class ViewHandler implements IMessageHandler<View,IMessage> {
        @Override public IMessage onMessage(View v,MessageContext c){ConsoleUI.open(v);return null;}
    }

    private static void reject(EntityPlayerMP p){p.sendStatusMessage(new TextComponentTranslation("omni.rejected"),true);}

    private static void handle(EntityPlayerMP p,Query q) {
        Session s=sessions.get(p.getUniqueID());
        if(s==null || s.key!=q.token || !valid(p,s) || q.tab>4 || q.page<0 || q.page>16384){reject(p);return;}
        NetworkBook book=NetworkBook.get(p.getServerWorld());
        if(book==null){reject(p);return;}
        UUID user=p.getUniqueID();
        UUID net=book.canUse(q.net,user)?q.net:NONE;
        Matrix node=Matrix.find(q.node);
        if(node!=null && (!Objects.equals(net,node.network()) || !book.canUse(net,node.owner()) || !node.onServer()))node=null;
        Matrix focus=null;
        boolean ok=true;
        switch(q.op) {
            case 0 -> {}
            case 1 -> {
                UUID newId=book.create(user,q.value);
                ok=newId!=null;
                if(ok){net=newId;q.tab=1;q.page=0;}
            }
            case 2 -> ok=book.rename(net,user,q.value);
            case 3,4 -> ok=book.member(net,user,UUID.fromString(q.value),q.op==3);
            case 5 -> {
                if(node==null || !Edit.remote(p,node.id(),()->valid(p,s))){reject(p);}
                return;
            }
            case 6 -> ok=node!=null && node.label(p,q.value);
            case 7 -> {ok=node!=null && node.dimension()==p.dimension;if(ok)focus=node;}
            case 8 -> {
                int split=q.value.indexOf(':');
                ok=split>0 && book.label(net,user,Integer.parseInt(q.value.substring(0,split)),q.value.substring(split+1));
            }
            case 9 -> {
                if(node==null || !user.equals(node.owner()) || node.label().isEmpty() || !NetworkBook.text(q.value,0,32)) ok=false;
                else {
                    String old=node.label(); UUID group=net;
                    List<Matrix> all=Matrix.loaded().stream().filter(n->user.equals(n.owner()) && group.equals(n.network())
                            && old.equals(n.label()) && n.onServer()).limit(65).toList();
                    ok=!all.isEmpty() && all.size()<=64;
                    if(ok)for(Matrix target:all)target.label(p,q.value);
                }
            }
            default -> ok=false;
        }
        if(!ok){reject(p);return;}
        publish(p,s,net,q.tab,q.page,focus);
    }

    private static String shortId(UUID id){return id.toString().substring(0,8);}
    private static void publish(EntityPlayerMP p,Session s,UUID net,int tab,int page,Matrix focus){
        NetworkBook b=NetworkBook.get(p.getServerWorld());
        if(b==null) return;
        View v=new View();
        v.token=s.key;v.tab=tab;v.net=net;
        var e=b.entry(net);
        v.title=e==null?"—":e.name()+" #"+shortId(net);
        v.owns=e!=null && e.owner().equals(p.getUniqueID());
        List<Row> rows=new ArrayList<>();
        if(tab==0) {
            for(var name:b.visible(p.getUniqueID())) rows.add(new Row(name.id(),name.name()+" #"+shortId(name.id())));
        } else if(e!=null && b.canUse(net,p.getUniqueID())) {
            List<Matrix> nodes=Matrix.loaded().stream().filter(m->net.equals(m.network()) && b.canUse(net,m.owner())&&m.onServer()).toList();
            if(tab==1) for(Matrix m:nodes) {
                BlockPos a=m.position();
                rows.add(new Row(m.id(),(m.label().isEmpty()?shortId(m.id()):m.label())+
                    "  D"+m.dimension()+"  "+a.getX()+","+a.getY()+","+a.getZ()));
            }
            if(tab==2) outer: for(Matrix m:nodes)for(Matrix.ChannelView lane:m.summary()) {
                if(!lane.enabled())continue;
                rows.add(new Row(m.id(),(m.label().isEmpty()?shortId(m.id()):m.label())+
                   " /"+lane.index()+(lane.send()?" OUT ":" IN ")+" I/F/FE/G "+Arrays.toString(lane.moved())));
                if(rows.size()>=4096)break outer;
            }
            if(tab==3) for(var edge:Matrix.topology(p.getServerWorld(),p.getUniqueID(),net)) {
                rows.add(new Row(edge.to(),shortId(edge.from())+":"+edge.fromLane()+" → "+shortId(edge.to())+
                    ":"+edge.toLane()+"  "+(edge.bridge()?"B ":"")+"M"+Integer.toBinaryString(edge.mediaMask())));
            }
            if(tab==4) {
                for(int i=0;i<9;i++) rows.add(new Row(NONE,i+": "+e.labels().get(i)));
                if(v.owns)for(UUID member:e.members())rows.add(new Row(member,member.toString()));
            }
        }
        int skip=Math.min(page*PAGE,Math.max(0,((rows.size()-1)/PAGE)*PAGE));
        v.page=skip/PAGE;v.more=skip+PAGE<rows.size();
        v.rows=List.copyOf(rows.subList(skip,Math.min(rows.size(),skip+PAGE)));
        if(focus!=null){v.focus=true;v.dimension=focus.dimension();v.pos=focus.position().toLong();}
        wire.sendTo(v,p);
    }

    @SideOnly(Side.CLIENT)
    static final class ConsoleUI extends net.minecraft.client.gui.GuiScreen {
        private static BlockPos focus;
        private static World focusWorld;
        private static int focusDim;
        private static long until;
        private final View model;
        private int x,y,picked=-1;
        private net.minecraft.client.gui.GuiTextField entry;

        private ConsoleUI(View m){model=m;}
        static void open(View m){
            var client=net.minecraft.client.Minecraft.getMinecraft();
            client.addScheduledTask(()->{
                if(client.player==null)return;
                if(m.focus){focus=BlockPos.fromLong(m.pos);focusWorld=client.world;focusDim=m.dimension;until=System.nanoTime()+10_000_000_000L;}
                client.displayGuiScreen(new ConsoleUI(m));
            });
        }

        private String tr(String key,Object... args){return net.minecraft.client.resources.I18n.format("omni.console."+key,args);}
        private void button(int id,int a,int b,int w,String label){
            buttonList.add(new net.minecraft.client.gui.GuiButton(id,x+a,y+b,w,17,fontRenderer.trimStringToWidth(label,w-5)));
        }
        @Override public void initGui(){
            x=(width-312)/2;y=(height-224)/2;
            for(int i=0;i<5;i++)button(i,9+i*59,24,57,tr("tab"+i));
            button(11,9,152,45,"<");
            button(12,56,152,45,">");
            button(13,106,152,60,tr("refresh"));
            if(model.tab==0)button(21,9,174,96,tr("create"));
            if(model.tab==1 || model.tab==2 || model.tab==3) {
                button(25,9,174,68,tr("edit"));
                button(26,79,174,73,tr("label"));
                button(27,154,174,71,tr("focus"));
                button(29,227,174,76,tr("batch"));
            }
            if(model.tab==4 && model.owns){
                button(22,9,174,70,tr("rename"));
                button(23,81,174,70,tr("invite"));
                button(24,153,174,70,tr("remove"));
                button(28,225,174,78,tr("lane"));
            }
            entry=new net.minecraft.client.gui.GuiTextField(99,fontRenderer,x+10,y+194,202,16);
            entry.setMaxStringLength(64);
            button(90,220,194,83,tr("close"));
        }

        private static void inspect(long token,int tab,int page,int op,UUID net,UUID node,String text){
            Query q=new Query();
            q.token=token;q.tab=tab;q.page=page;q.op=op;q.net=net;q.node=node;q.value=text;
            wire.sendToServer(q);
        }

        @Override protected void actionPerformed(net.minecraft.client.gui.GuiButton b){
            if(b.id==90){mc.displayGuiScreen(null);return;}
            int tab=model.tab,page=model.page,op=0;
            UUID net=model.net,node=picked>=0?model.rows.get(picked).id:NONE;
            String value=entry.getText();
            if(b.id<5){
                if(b.id!=0 && net.equals(NONE))return;
                tab=b.id;page=0;
            } else if(b.id==11) page=Math.max(0,page-1);
            else if(b.id==12) page+=model.more?1:0;
            else if(b.id>=21&&b.id<=29){
                op=b.id-20;
                if(op>=5&&op<=7&&node.equals(NONE)||op==9&&node.equals(NONE))return;
            }
            inspect(model.token,tab,page,op,net,node,value);
        }
        @Override protected void mouseClicked(int mx,int my,int button) throws IOException{
            if(button==0 && mx>=x+9&&mx<x+303&&my>=y+44&&my<y+149){
                int row=(my-y-44)/15;
                if(row<model.rows.size()){
                    picked=row;UUID id=model.rows.get(row).id;
                    if(model.tab==0){inspect(model.token,1,0,0,id,NONE,"");return;}
                    if(model.tab==4&&!NONE.equals(id))entry.setText(id.toString());
                }
            }
            entry.mouseClicked(mx,my,button);
            super.mouseClicked(mx,my,button);
        }
        @Override protected void keyTyped(char c,int k) throws IOException{
            if(!entry.textboxKeyTyped(c,k))super.keyTyped(c,k);
        }
        @Override public void updateScreen(){entry.updateCursorCounter();}
        @Override public boolean doesGuiPauseGame(){return false;}
        @Override public void drawScreen(int mx,int my,float partial){
            drawDefaultBackground();
            drawRect(x,y,x+312,y+224,0xf5121e29);
            drawRect(x,y,x+312,y+2,0xff5fe4dc);
            drawString(fontRenderer,fontRenderer.trimStringToWidth(tr("title",model.title),290),x+9,y+10,0x5fe4dc);
            for(int i=0;i<model.rows.size();i++){
                int row=y+44+15*i;
                drawRect(x+9,row,x+303,row+14,i==picked?0xff305161:0xff192a39);
                drawString(fontRenderer,fontRenderer.trimStringToWidth(model.rows.get(i).text,284),x+13,row+4,0xcddee5);
            }
            drawString(fontRenderer,(model.page+1)+" · "+tr("hint"+model.tab),x+172,y+156,0xaabccf);
            entry.drawTextBox();
            super.drawScreen(mx,my,partial);
        }

        static void render(net.minecraftforge.client.event.RenderWorldLastEvent event){
            var mc=net.minecraft.client.Minecraft.getMinecraft();
            if(focus==null || System.nanoTime()>until || mc.player==null || mc.player.dimension!=focusDim
                    || mc.world!=focusWorld) {
                focus=null; focusWorld=null; return;
            }
            var view=mc.getRenderViewEntity();
            if(view==null)return;
            float partial=event.getPartialTicks();
            double cx=view.lastTickPosX+(view.posX-view.lastTickPosX)*partial;
            double cy=view.lastTickPosY+(view.posY-view.lastTickPosY)*partial;
            double cz=view.lastTickPosZ+(view.posZ-view.lastTickPosZ)*partial;
            net.minecraft.client.renderer.GlStateManager.pushMatrix();
            try {
                net.minecraft.client.renderer.GlStateManager.disableTexture2D();
                net.minecraft.client.renderer.GlStateManager.disableDepth();
                net.minecraft.client.renderer.RenderGlobal.drawSelectionBoundingBox(new AxisAlignedBB(focus).grow(.035).offset(-cx,-cy,-cz),
                        .35f,1f,.85f,1f);
            } finally {
                net.minecraft.client.renderer.GlStateManager.enableDepth();
                net.minecraft.client.renderer.GlStateManager.enableTexture2D();
                net.minecraft.client.renderer.GlStateManager.popMatrix();
            }
        }
    }

    @SideOnly(Side.CLIENT)
    @Mod.EventBusSubscriber(value=Side.CLIENT,modid=Omni.ID)
    public static final class ConsoleClientEvents {
        @SubscribeEvent public static void render(net.minecraftforge.client.event.RenderWorldLastEvent e){ConsoleUI.render(e);}
    }
}
