package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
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
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.*;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.*;

@Mod.EventBusSubscriber(modid=Omni.ID)
public final class ConsoleControl {
    static final int PAGE=7,LAST_TAB=5,RACK_TAB=6;
    static final UUID NONE=new UUID(0,0);
    private static SimpleNetworkWrapper wire;
    private static Block block;
    static Item shell;
    private static final Map<UUID,Session> sessions=new HashMap<>();

    private static final class Session {
        final long key=ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE);
        final Desk desk;
        final BridgeRack.Tile rack;
        final long end;
        long last=Long.MIN_VALUE;
        Session(EntityPlayerMP p,Desk d,BridgeRack.Tile r){desk=d;rack=r;end=p.world.getTotalWorldTime()+12000;}
    }
    record Row(UUID id,UUID other,String label,String dest,String detail,String key) {
        Row(UUID id,String label,String detail){this(id,NONE,label,"",detail,"");}
    }
    record Mark(int dimension,long pos,int face,int style) {}

    static void init(Object instance) {
        GameRegistry.registerTileEntity(Desk.class,Omni.id("console"));
        wire=NetworkRegistry.INSTANCE.newSimpleChannel("omni_console_v2");
        wire.registerMessage(QueryHandler.class,Query.class,0,Side.SERVER);
        wire.registerMessage(ViewHandler.class,View.class,1,Side.CLIENT);
    }
    static void logout(UUID player){sessions.remove(player);}
    static void stop(){sessions.clear();}

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> e) {
        block=new DeskBlock().setRegistryName(Omni.id("console"))
                .setTranslationKey(Omni.ID+".console").setCreativeTab(CreativeTabs.REDSTONE);
        e.getRegistry().register(block);
    }
    @SubscribeEvent public static void items(RegistryEvent.Register<Item> e) {
        shell=new ItemBlock(block).setRegistryName(Omni.id("console"));e.getRegistry().register(shell);
    }
    public static final class Desk extends TileEntity {
        private UUID owner;
        @Override public boolean onlyOpsCanSetNbt(){return true;}
        @Override public NBTTagCompound writeToNBT(NBTTagCompound tag){
            super.writeToNBT(tag);if(owner!=null)tag.setUniqueId("Owner",owner);return tag;
        }
        @Override public void readFromNBT(NBTTagCompound tag){
            super.readFromNBT(tag);owner=tag.hasUniqueId("Owner")?tag.getUniqueId("Owner"):null;
        }
    }
    private static final class DeskBlock extends Block {
        DeskBlock(){super(Material.IRON);setHardness(3f);setResistance(8f);}
        @Override public boolean hasTileEntity(IBlockState state){return true;}
        @Override public TileEntity createTileEntity(World w,IBlockState state){return new Desk();}
        @Override public void onBlockPlacedBy(World w,BlockPos pos,IBlockState state,EntityLivingBase by,ItemStack stack){
            if(!w.isRemote && w.getTileEntity(pos) instanceof Desk desk){
                desk.owner=by instanceof EntityPlayerMP && !(by instanceof net.minecraftforge.common.util.FakePlayer)?by.getUniqueID():null;
                desk.markDirty();
            }
        }
        @Override public boolean onBlockActivated(World w,BlockPos pos,IBlockState state,EntityPlayer p,
                EnumHand hand,EnumFacing face,float x,float y,float z){
            if(hand!=EnumHand.MAIN_HAND)return false;
            if(!w.isRemote && p instanceof EntityPlayerMP real && w.getTileEntity(pos) instanceof Desk d && near(real,d)){
                Session s=new Session(real,d,null);sessions.put(real.getUniqueID(),s);
                publish(real,s,new Query(),List.of(),false,"",true);
            }
            return true;
        }
    }
    public static void openRack(EntityPlayerMP p,BridgeRack.Tile rack){
        if(p==null||rack==null||!rack.allows(p))return;
        Session s=new Session(p,null,rack);sessions.put(p.getUniqueID(),s);
        rackView(p,s,true);
    }
    private static boolean near(EntityPlayerMP p,Desk d){
        World w=d.getWorld();BlockPos a=d.getPos();
        return w==p.world && !p.isSpectator() && p.isEntityAlive() && p.getUniqueID().equals(d.owner)
                && p.getDistanceSqToCenter(a)<=36 && Clip.usable(w,a) && w.getTileEntity(a)==d
                && w.isBlockModifiable(p,a) && !(p instanceof net.minecraftforge.common.util.FakePlayer);
    }
    private static boolean valid(EntityPlayerMP p,Session s){
        return sessions.get(p.getUniqueID())==s && p.world.getTotalWorldTime()<=s.end &&
                (s.rack==null?near(p,s.desk):s.rack.allows(p));
    }

    private static void uuid(ByteBuf b,UUID id){b.writeLong(id.getMostSignificantBits()).writeLong(id.getLeastSignificantBits());}
    private static UUID uuid(ByteBuf b){return new UUID(b.readLong(),b.readLong());}
    static void send(Query q){wire.sendToServer(q);}

    public static final class Query implements IMessage {
        long token;int tab,page,op,window,medium,lane=9,role;
        UUID net=NONE,node=NONE,other=NONE;
        String value="",search="",code="";
        @Override public void toBytes(ByteBuf b){
            b.writeLong(token).writeByte(tab).writeInt(page).writeByte(op)
                .writeByte(window).writeByte(medium).writeByte(lane).writeByte(role);
            uuid(b,net);uuid(b,node);uuid(b,other);Edit.put(b,value,64);Edit.put(b,search,56);
            if(op==19)Edit.put(b,code,ConsolePresets.CODE_LIMIT);
        }
        @Override public void fromBytes(ByteBuf b){
            token=b.readLong();tab=b.readUnsignedByte();page=b.readInt();op=b.readUnsignedByte();
            window=b.readUnsignedByte();medium=b.readUnsignedByte();lane=b.readUnsignedByte();role=b.readUnsignedByte();
            net=uuid(b);node=uuid(b);other=uuid(b);value=Edit.get(b,64);search=Edit.get(b,56);
            if(op==19)code=Edit.get(b,ConsolePresets.CODE_LIMIT);
            if(tab>RACK_TAB||page<0||page>16384||lane>9||role>2||window>2||medium>3||b.isReadable())
                throw new IllegalArgumentException("Console query");
        }
    }
    public static final class View implements IMessage {
        long token;int tab,page,window,medium,lane,role;
        UUID net=NONE;
        String title="",search="",code="";
        boolean more,owns,initial,marksChanged,flow;
        List<Mark> marks=List.of();
        List<Row> rows=List.of();
        List<Row> choices=List.of();
        UUID first=NONE,second=NONE;
        int[] a={-1,-1,-1},b={-1,-1,-1};
        @Override public void toBytes(ByteBuf w){
            w.writeLong(token).writeByte(tab).writeInt(page).writeByte(window).writeByte(medium).writeByte(lane).writeByte(role)
                .writeBoolean(more).writeBoolean(owns).writeBoolean(initial).writeBoolean(marksChanged).writeBoolean(flow);
            uuid(w,net);Edit.put(w,title,80);Edit.put(w,search,56);Edit.put(w,code,ConsolePresets.CODE_LIMIT);
            w.writeByte(rows.size());
            for(Row r:rows){uuid(w,r.id);uuid(w,r.other);Edit.put(w,r.label,80);Edit.put(w,r.dest,80);Edit.put(w,r.detail,110);Edit.put(w,r.key,48);}
            w.writeByte(marks.size());
            for(Mark m:marks)w.writeInt(m.dimension).writeLong(m.pos).writeByte(m.face).writeByte(m.style);
            if(tab==RACK_TAB){
                uuid(w,first);uuid(w,second);
                for(int i=0;i<3;i++){w.writeByte(a[i]);w.writeByte(b[i]);}
                w.writeByte(choices.size());
                for(Row r:choices){uuid(w,r.id);Edit.put(w,r.label,52);}
            }
        }
        @Override public void fromBytes(ByteBuf w){
            token=w.readLong();tab=w.readUnsignedByte();page=w.readInt();window=w.readUnsignedByte();
            medium=w.readUnsignedByte();lane=w.readUnsignedByte();role=w.readUnsignedByte();
            more=w.readBoolean();owns=w.readBoolean();initial=w.readBoolean();marksChanged=w.readBoolean();flow=w.readBoolean();
            net=uuid(w);title=Edit.get(w,80);search=Edit.get(w,56);code=Edit.get(w,ConsolePresets.CODE_LIMIT);
            int sz=w.readUnsignedByte();if(sz>PAGE||tab>RACK_TAB||page<0||window>2||medium>3||lane>9||role>2)throw new IllegalArgumentException("Console page");
            List<Row> r=new ArrayList<>();
            for(int i=0;i<sz;i++)r.add(new Row(uuid(w),uuid(w),Edit.get(w,80),Edit.get(w,80),Edit.get(w,110),Edit.get(w,48)));
            rows=List.copyOf(r);
            List<Mark> m=new ArrayList<>();int s=w.readUnsignedByte();
            if(s>32)throw new IllegalArgumentException("Console mark count");
            for(int i=0;i<s;i++){int dim=w.readInt();long pos=w.readLong();int face=w.readUnsignedByte(),style=w.readUnsignedByte();
                if(face>5||style>2)throw new IllegalArgumentException("Console mark style");m.add(new Mark(dim,pos,face,style));}
            marks=List.copyOf(m);
            if(tab==RACK_TAB){
                first=uuid(w);second=uuid(w);for(int i=0;i<3;i++){a[i]=w.readByte();b[i]=w.readByte();}
                int c=w.readUnsignedByte();if(c>128)throw new IllegalArgumentException("Console networks");
                var out=new ArrayList<Row>();for(int i=0;i<c;i++)out.add(new Row(uuid(w),Edit.get(w,52),""));
                choices=List.copyOf(out);
            }
        }
    }
    public static final class QueryHandler implements IMessageHandler<Query,IMessage> {
        @Override public IMessage onMessage(Query q,MessageContext c){
            EntityPlayerMP p=c.getServerHandler().player;
            p.getServerWorld().addScheduledTask(()->{try{handle(p,q);}catch(RuntimeException malformed){reject(p);}});
            return null;
        }
    }
    public static final class ViewHandler implements IMessageHandler<View,IMessage> {
        @Override public IMessage onMessage(View v,MessageContext c){ConsoleDashboard.open(v);return null;}
    }
    private static void reject(EntityPlayerMP p){p.sendStatusMessage(new TextComponentTranslation("omni.rejected"),true);}
    private static boolean visible(NetworkBook b,Matrix m,UUID viewer){
        return m!=null&&m.onServer()&&b.canUse(m.network(),viewer)&&b.canUse(m.network(),m.owner());
    }
    private static List<Matrix> nodes(NetworkBook b,UUID net,UUID user){
        if(!b.canUse(net,user))return List.of();
        return Matrix.loaded().stream().filter(m->net.equals(m.network())&&visible(b,m,user))
            .sorted(Comparator.comparing((Matrix m)->m.label()).thenComparing(Matrix::id)).toList();
    }
    private static Mark mark(Matrix m,int style){return new Mark(m.dimension(),m.position().toLong(),m.clip.outward().getIndex(),style);}
    private static void handle(EntityPlayerMP p,Query q){
        Session s=sessions.get(p.getUniqueID());
        if(s==null||s.key!=q.token||!valid(p,s)){reject(p);return;}
        long now=p.world.getTotalWorldTime();if(s.last==now)return;s.last=now;
        var book=NetworkBook.get(p.getServerWorld());if(book==null){reject(p);return;}
        UUID user=p.getUniqueID();
        if(s.rack!=null){if(q.tab!=RACK_TAB){reject(p);return;}updateRack(p,s,q);return;}
        if(q.tab>LAST_TAB){reject(p);return;}
        UUID net=book.canUse(q.net,user)?q.net:NONE;q.net=net;
        Matrix node=Matrix.find(q.node);
        if(!visible(book,node,user)||!net.equals(node.network()))node=null;
        Matrix target=Matrix.find(q.node);
        if(!visible(book,target,user))target=null;
        Matrix other=Matrix.find(q.other);
        List<Mark> marks=new ArrayList<>();
        boolean ok=true,changed=q.op==7||q.op>=10&&q.op<=12,flow=false;
        String transfer="";
        switch(q.op){
            case 0 -> {}
            case 1 -> {
                UUID newId=book.create(user,q.value);ok=newId!=null;
                if(ok){q.net=newId;q.tab=1;q.page=0;q.search="";}
            }
            case 2 -> ok=book.rename(net,user,q.value);
            case 3,4 -> ok=book.member(net,user,UUID.fromString(q.value),q.op==3);
            case 5 -> {
                if(node==null||!Edit.remote(p,node.id(),()->valid(p,s)&&book.canUse(net,user)&&net.equals(Matrix.find(q.node)==null?null:Matrix.find(q.node).network())))reject(p);
                return;
            }
            case 6 -> ok=node!=null&&node.label(p,q.value);
            case 7 -> {ok=target!=null&&target.dimension()==p.dimension;if(ok)marks.add(mark(target,0));}
            case 8 -> {
                int split=q.value.indexOf(':');
                ok=split>0&&book.label(net,user,Integer.parseInt(q.value.substring(0,split))-1,q.value.substring(split+1));
            }
            case 9 -> {
                ok=node!=null&&user.equals(node.owner())&&!node.label().isEmpty()&&NetworkBook.text(q.value,0,32);
                if(ok){
                    String old=node.label();
                    var all=nodes(book,net,user).stream().filter(n->n.permits(p,false)&&old.equals(n.label())).limit(65).toList();
                    ok=all.size()<=64;
                    if(ok)for(Matrix m:all)m.label(p,q.value);
                }
            }
            case 10 -> {
                ok=node!=null&&!node.label().isEmpty();
                if(ok){
                    String label=node.label();
                    var local=nodes(book,net,user).stream().filter(n->n.dimension()==p.dimension&&n.label().equals(label)).limit(33).toList();
                    ok=!local.isEmpty()&&local.size()<=32;
                    if(ok)for(Matrix m:local)marks.add(mark(m,0));
                }
            }
            case 11 -> {
                ok=target!=null&&visible(book,other,user)&&target.dimension()==p.dimension&&other.dimension()==p.dimension
                        && !Matrix.topology(p.getServerWorld(),user,net,
                            e->e.from().equals(q.node)&&e.to().equals(q.other)&&edgePass(e,net,q)).isEmpty();
                if(ok){marks.add(mark(target,1));marks.add(mark(other,2));flow=true;}
            }
            case 12 -> {}
            case 13,14,15,16,17,18,19,20 -> {
                var presets=ConsolePresets.get(p.getServerWorld());
                if(presets==null){reject(p);return;}
                switch(q.op){
                    case 13 -> ok=presets.capture(p,node,q.value);
                    case 14,15 -> ok=presets.apply(p,book,node,net,q.value,q.op==15);
                    case 16,17 -> ok=presets.bind(p,book,node,net,q.value,q.op==17);
                    case 18 -> {transfer=presets.export(user,q.value);ok=!transfer.isEmpty();}
                    case 19 -> ok=presets.ingest(user,q.value,q.code);
                    case 20 -> ok=presets.erase(user,q.value);
                    default -> throw new IllegalStateException();
                }
            }
            default -> ok=false;
        }
        if(!ok){reject(p);return;}
        if(q.op!=0&&q.op!=7&&q.op!=10&&q.op!=11&&q.op!=12&&q.op!=18)
            p.sendStatusMessage(new TextComponentTranslation("omni.saved"),true);
        publish(p,s,q,marks,flow,transfer,false);
    }

    private static String shortId(UUID id){return id.toString().substring(0,8);}
    private static String name(Matrix m){return m.label().isEmpty()?shortId(m.id()):m.label();}
    private static String where(Matrix m){
        BlockPos a=m.position();return "D"+m.dimension()+"  "+a.getX()+", "+a.getY()+", "+a.getZ()+" "+m.clip.outward().getName()+" #"+shortId(m.id());
    }
    private static String mediaLabel(int mask){
        StringBuilder s=new StringBuilder();
        String letters="IFEG";
        for(int i=0;i<4;i++)if((mask&(1<<i))!=0)s.append(letters.charAt(i));
        return s.toString();
    }
    private static boolean matches(String search,String... terms){
        String probe=search.strip().toLowerCase(Locale.ROOT);
        if(probe.isEmpty())return true;
        for(String term:terms)if(term.toLowerCase(Locale.ROOT).contains(probe))return true;
        return false;
    }
    private static boolean lanePass(Matrix.ChannelView lane,Query q){
        return lane.enabled()&&(q.lane==9||q.lane==lane.index())&&(q.role==0||lane.send()==(q.role==1));
    }
    private static boolean edgePass(Matrix.TopologyEdge e,UUID net,Query q){
        Matrix from=Matrix.find(e.from()),to=Matrix.find(e.to());
        if(from==null||to==null)return false;
        boolean outgoing=net.equals(from.network()),incoming=net.equals(to.network());
        return (q.role!=2&&outgoing&&(q.lane==9||q.lane==e.fromLane())||
                q.role!=1&&incoming&&(q.lane==9||q.lane==e.toLane()))&&
            matches(q.search,name(from),name(to),where(from),where(to),from.id().toString(),to.id().toString());
    }
    private static void publish(EntityPlayerMP p,Session s,Query q,List<Mark> marks,boolean flow,String code,boolean initial){
        var b=NetworkBook.get(p.getServerWorld());if(b==null)return;
        UUID user=p.getUniqueID(),net=q.net;
        View v=new View();v.token=s.key;v.tab=q.tab;v.net=net;
        v.window=q.window;v.medium=q.medium;v.lane=q.lane;v.role=q.role;v.search=q.search;
        v.initial=initial;v.flow=flow;v.marks=List.copyOf(marks);v.marksChanged=q.op==7||q.op>=10&&q.op<=12;v.code=code;
        var e=b.entry(net);
        v.title=e==null?"—":e.name()+" #"+shortId(net);
        v.owns=e!=null&&e.owner().equals(user);
        List<Row> rows=new ArrayList<>();
        if(q.tab==0){
            for(var n:b.visible(user))if(matches(q.search,n.name(),n.id().toString()))rows.add(new Row(n.id(),n.name(),"#"+n.id()));
        } else if(e!=null&&b.canUse(net,user)){
            var nodes=nodes(b,net,user);
            if(q.tab==1||q.tab==5)for(Matrix m:nodes){
                if(matches(q.search,name(m),where(m),m.id().toString())&&
                        (q.role==0&&q.lane==9||m.summary().stream().anyMatch(l->lanePass(l,q))))rows.add(new Row(m.id(),name(m),where(m)));
            }
            if(q.tab==2)outer:for(Matrix m:nodes)for(Matrix.ChannelView l:m.summary()){
                if(!lanePass(l,q)||!matches(q.search,name(m),where(m),m.id().toString()))continue;
                var t=m.telemetry(l.index());
                int[] amount=q.window==0?t.last30():q.window==1?t.last60():t.last120();
                int k=q.medium;
                String unit=new String[]{"items","mB","FE","gas"}[k];
                rows.add(new Row(m.id(),NONE,name(m)+" /"+(l.index()+1)+(l.send()?" OUT":" IN "),"",
                    amount[k]+" "+unit+" | escrow "+t.escrow()[k]+" | "+(t.fault()[k]?"! ":"")+t.reason()[k],""));
                if(rows.size()>=8192)break outer;
            }
            if(q.tab==3)for(var edge:Matrix.topology(p.getServerWorld(),user,net,e1->edgePass(e1,net,q))){
                var from=Matrix.find(edge.from());var to=Matrix.find(edge.to());
                rows.add(new Row(edge.from(),edge.to(),name(from)+" /"+(edge.fromLane()+1),name(to)+" /"+(edge.toLane()+1),
                    (edge.bridge()?"B  ":"")+mediaLabel(edge.mediaMask()),""));
            }
            if(q.tab==4){
                for(int i=0;i<9;i++)rows.add(new Row(NONE,(i+1)+": "+e.labels().get(i),""));
                if(v.owns)for(UUID member:e.members())rows.add(new Row(member,member.toString(),""));
            }
        }
        if(q.tab==5&&e!=null&&b.canUse(net,user)){
            var store=ConsolePresets.get(p.getServerWorld());
            if(store!=null)for(var option:store.list(user,net)){
                if(matches(q.search,option.name(),option.description()))
                    rows.add(new Row(NONE,NONE,option.name(),"",option.description(),option.name()));
            }
            rows.sort(Comparator.comparing((Row r)->r.key.isEmpty()).thenComparing(Row::label));
        }
        int skip=Math.min(q.page*PAGE,Math.max(0,((rows.size()-1)/PAGE)*PAGE));
        v.page=skip/PAGE;v.more=skip+PAGE<rows.size();
        v.rows=List.copyOf(rows.subList(skip,Math.min(rows.size(),skip+PAGE)));
        wire.sendTo(v,p);
    }

    private static void rackView(EntityPlayerMP p,Session s,boolean initial){
        var book=NetworkBook.get(p.getServerWorld());if(book==null)return;
        var data=s.rack.view();View v=new View();v.token=s.key;v.tab=RACK_TAB;v.initial=initial;
        v.first=data.first();v.second=data.second();v.a=data.lanesA();v.b=data.lanesB();
        v.choices=book.visible(p.getUniqueID()).stream().filter(e->e.owner().equals(p.getUniqueID())).limit(128)
            .map(e->new Row(e.id(),e.name()+" #"+shortId(e.id()),"")).toList();
        wire.sendTo(v,p);
    }
    private static void updateRack(EntityPlayerMP p,Session s,Query q){
        if(q.op==0){rackView(p,s,false);return;}
        if(q.op!=21){reject(p);return;}
        String[] parts=q.value.split(":",-1);
        if(parts.length!=6){reject(p);return;}
        int[] a=new int[3],b=new int[3];
        for(int i=0;i<3;i++){a[i]=Integer.parseInt(parts[2*i]);b[i]=Integer.parseInt(parts[2*i+1]);
            if(a[i]<-1||a[i]>8||b[i]<-1||b[i]>8||(a[i]==-1)!=(b[i]==-1)){reject(p);return;}}
        if(!s.rack.edit(p,q.net,q.node,a,b)){reject(p);return;}
        p.sendStatusMessage(new TextComponentTranslation("omni.saved"),true);
        rackView(p,s,false);
    }
}
