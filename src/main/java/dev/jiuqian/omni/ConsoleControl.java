package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.entity.player.*;
import net.minecraft.item.*;
import net.minecraft.util.*;
import net.minecraft.util.math.*;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.*;
import net.minecraftforge.fml.relauncher.*;

public final class ConsoleControl {
    static final int PAGE=7,LAST_TAB=5;
    static final UUID NONE=new UUID(0,0);
    private static SimpleNetworkWrapper wire;
    private static final Map<UUID,Session> sessions=new HashMap<>();

    private static final class Session {
        final long key=ThreadLocalRandom.current().nextLong(1,Long.MAX_VALUE);
        final World world;
        final ItemStack tool;
        final long end;
        long last=Long.MIN_VALUE;
        Session(EntityPlayerMP p) {
            world=p.world;
            tool=p.getHeldItemMainhand();
            end=world.getTotalWorldTime()+12000;
        }
    }
    record Row(UUID id,UUID other,String label,String dest,String detail,String key) {
        Row(UUID id,String label,String detail){this(id,NONE,label,"",detail,"");}
    }
    record Mark(int dimension,long pos,int face,int style) {}

    static void init() {
        wire=NetworkRegistry.INSTANCE.newSimpleChannel("omni_wrench_v3");
        wire.registerMessage(QueryHandler.class,Query.class,0,Side.SERVER);
        wire.registerMessage(ViewHandler.class,View.class,1,Side.CLIENT);
    }
    static void logout(UUID player){sessions.remove(player);}
    static void stop(){sessions.clear();}

    static void open(EntityPlayerMP p) {
        if (!holding(p)) return;
        Session session=new Session(p);
        sessions.put(p.getUniqueID(),session);
        publish(p,session,new Query(),List.of(),false,"",true);
    }
    private static boolean holding(EntityPlayerMP p) {
        return !p.isSpectator() && p.isEntityAlive() && !(p instanceof net.minecraftforge.common.util.FakePlayer)
                && p.getHeldItemMainhand().getItem()==Omni.wrench;
    }
    private static boolean valid(EntityPlayerMP p,Session s){
        return sessions.get(p.getUniqueID())==s && p.world==s.world && p.world.getTotalWorldTime()<=s.end
                && holding(p) && p.getHeldItemMainhand()==s.tool;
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
            if(tab>LAST_TAB||page<0||page>16384||lane>9||role>2||window>2||medium>3||b.isReadable())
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
        @Override public void toBytes(ByteBuf w){
            w.writeLong(token).writeByte(tab).writeInt(page).writeByte(window).writeByte(medium).writeByte(lane).writeByte(role)
                .writeBoolean(more).writeBoolean(owns).writeBoolean(initial).writeBoolean(marksChanged).writeBoolean(flow);
            uuid(w,net);Edit.put(w,title,80);Edit.put(w,search,56);Edit.put(w,code,ConsolePresets.CODE_LIMIT);
            w.writeByte(rows.size());
            for(Row r:rows){uuid(w,r.id);uuid(w,r.other);Edit.put(w,r.label,80);Edit.put(w,r.dest,80);Edit.put(w,r.detail,110);Edit.put(w,r.key,48);}
            w.writeByte(marks.size());
            for(Mark m:marks)w.writeInt(m.dimension).writeLong(m.pos).writeByte(m.face).writeByte(m.style);
        }
        @Override public void fromBytes(ByteBuf w){
            token=w.readLong();tab=w.readUnsignedByte();page=w.readInt();window=w.readUnsignedByte();
            medium=w.readUnsignedByte();lane=w.readUnsignedByte();role=w.readUnsignedByte();
            more=w.readBoolean();owns=w.readBoolean();initial=w.readBoolean();marksChanged=w.readBoolean();flow=w.readBoolean();
            net=uuid(w);title=Edit.get(w,80);search=Edit.get(w,56);code=Edit.get(w,ConsolePresets.CODE_LIMIT);
            int sz=w.readUnsignedByte();if(sz>PAGE||tab>LAST_TAB||page<0||window>2||medium>3||lane>9||role>2)throw new IllegalArgumentException("Console page");
            List<Row> r=new ArrayList<>();
            for(int i=0;i<sz;i++)r.add(new Row(uuid(w),uuid(w),Edit.get(w,80),Edit.get(w,80),Edit.get(w,110),Edit.get(w,48)));
            rows=List.copyOf(r);
            List<Mark> m=new ArrayList<>();int s=w.readUnsignedByte();
            if(s>32)throw new IllegalArgumentException("Console mark count");
            for(int i=0;i<s;i++){int dim=w.readInt();long pos=w.readLong();int face=w.readUnsignedByte(),style=w.readUnsignedByte();
                if(face>5||style>2)throw new IllegalArgumentException("Console mark style");m.add(new Mark(dim,pos,face,style));}
            marks=List.copyOf(m);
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
    private static boolean lanePass(Matrix.Lane lane,Query q){
        return lane.enabled&&(q.lane==9||q.lane==lane.index)&&(q.role==0||lane.send==(q.role==1));
    }

    /** Page before aggregating history. Only seven rolling windows can be visible at once. */
    private static void telemetry(View view,List<Matrix> nodes,Query q){
        record Entry(Matrix node,Matrix.Lane lane){}
        var matching=new ArrayList<Entry>();
        int start=q.page*PAGE;
        outer:for(var node:nodes){
            if(!matches(q.search,name(node),where(node),node.id().toString()))continue;
            for(var lane:node.lanes){
                if(!lanePass(lane,q)||(lane.mask&(1<<q.medium))==0)continue;
                matching.add(new Entry(node,lane));
                if(matching.size()>start+PAGE)break outer;
            }
        }
        start=Math.min(start,Math.max(0,(matching.size()-1)/PAGE*PAGE));
        view.page=start/PAGE;
        view.more=start+PAGE<matching.size();
        var rows=new ArrayList<Row>(PAGE);
        for(int i=start;i<Math.min(start+PAGE,matching.size());i++){
            var entry=matching.get(i);
            var lane=entry.lane;
            var t=entry.node.telemetry(lane.index);
            var amounts=q.window==0?t.last30():q.window==1?t.last60():t.last120();
            String label=name(entry.node)+" /"+(lane.index+1)+(lane.send?" ↑":" ↓");
            rows.add(new Row(entry.node.id(),NONE,label,Long.toString(t.escrow()[q.medium]),
                    amounts[q.medium].toString(),t.reason()[q.medium]));
        }
        view.rows=List.copyOf(rows);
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
            var nodes=q.tab==1||q.tab==2||q.tab==5?nodes(b,net,user):List.<Matrix>of();
            if(q.tab==1||q.tab==5)for(Matrix m:nodes){
                if(matches(q.search,name(m),where(m),m.id().toString())&&
                        (q.role==0&&q.lane==9||Arrays.stream(m.lanes).anyMatch(l->lanePass(l,q))))rows.add(new Row(m.id(),name(m),where(m)));
            }
            if(q.tab==2){
                telemetry(v,nodes,q);
                wire.sendTo(v,p);
                return;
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
}
