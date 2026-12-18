package dev.jiuqian.omni;

import io.netty.buffer.ByteBuf;
import java.util.*;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.network.simpleimpl.*;

/** Owner only. Links are compatible local channel settings, never a promise of available stock. */
public final class NodeInspection {
    private static final int MAX_LINKS=12;
    private static final Map<UUID,Long> next=new HashMap<>();
    private NodeInspection(){}
    static void logout(UUID player){next.remove(player);}
    static void reset(){next.clear();}

    public static final class Query implements IMessage {
        int entity;
        public Query(){}
        Query(int entity){this.entity=entity;}
        @Override public void toBytes(ByteBuf b){b.writeInt(entity);}
        @Override public void fromBytes(ByteBuf b){entity=b.readInt();}
    }
    record Link(int entity,boolean outbound){}
    public static final class View implements IMessage {
        int entity,send,receive;
        Upgrade tier=Upgrade.BASE;
        String network="",label="";
        List<Link> links=new ArrayList<>();
        @Override public void toBytes(ByteBuf b){
            b.writeInt(entity).writeShort(send).writeShort(receive).writeByte(tier.ordinal());
            Edit.put(b,network,40);Edit.put(b,label,32);
            b.writeByte(links.size());
            for(Link link:links)b.writeInt(link.entity).writeBoolean(link.outbound);
        }
        @Override public void fromBytes(ByteBuf b){
            entity=b.readInt();send=b.readUnsignedShort();receive=b.readUnsignedShort();tier=Upgrade.byId(b.readUnsignedByte());
            network=Edit.get(b,40);label=Edit.get(b,32);
            int count=b.readUnsignedByte();
            if(count>MAX_LINKS||send>511||receive>511)throw new IllegalArgumentException("Inspection size");
            for(int i=0;i<count;i++)links.add(new Link(b.readInt(),b.readBoolean()));
        }
    }
    public static final class Ask implements IMessageHandler<Query,IMessage>{
        @Override public IMessage onMessage(Query q,MessageContext ctx){
            var player=ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(()->inspect(player,q.entity));
            return null;
        }
    }
    public static final class Show implements IMessageHandler<View,IMessage>{
        @Override public IMessage onMessage(View view,MessageContext ctx){NodeClient.receive(view);return null;}
    }

    private static void inspect(EntityPlayerMP p,int entity){
        UUID user=p.getUniqueID();
        long now=System.nanoTime();
        if(p.getHeldItemMainhand().getItem()!=Omni.wrench||now-next.getOrDefault(user,now)<0)return;
        next.put(user,now+240_000_000L);
        if(!(p.world.getEntityByID(entity) instanceof Clip clip) || !clip.matrix.permits(p,true))return;
        var m=clip.matrix;
        View v=new View();
        v.entity=entity;v.label=m.label;v.tier=m.tier;
        for(var l:m.lanes)if(l.enabled){
            if(l.send)v.send|=1<<l.index;else v.receive|=1<<l.index;
        }
        var book=NetworkBook.get(p.getServerWorld());
        if(book!=null&&book.canUse(m.net,user)){
            v.network=book.entry(m.net).name();
            if(!clip.restricted()&&(v.send|v.receive)!=0){
                var nearby=p.world.getEntitiesWithinAABB(Clip.class,clip.getEntityBoundingBox().grow(24),
                        n->n!=clip&&!n.isDead&&!n.restricted()&&n.matrix.onServer()&&book.canUse(n.matrix.net,user)
                                &&book.canUse(n.matrix.net,n.matrix.owner));
                nearby.sort(Comparator.comparingDouble(n->n.getDistanceSq(clip)));
                for(int i=0;i<Math.min(nearby.size(),128);i++){
                    Clip other=nearby.get(i);
                    if(connected(book,m,other.matrix))v.links.add(new Link(other.getEntityId(),true));
                    if(v.links.size()==MAX_LINKS)break;
                    if(connected(book,other.matrix,m))v.links.add(new Link(other.getEntityId(),false));
                    if(v.links.size()==MAX_LINKS)break;
                }
            }
        }
        Omni.wire.sendTo(v,p);
    }

    private static boolean connected(NetworkBook book,Matrix from,Matrix to){
        for(var out:from.lanes){
            if(!out.send||!out.enabled)continue;
            var redirect=book.bridge(from.id(),out.index,from.net,from.owner);
            if(!to.net.equals(redirect==null?from.net:redirect.network()))continue;
            var in=to.lanes[redirect==null?out.index:redirect.lane()];
            if(in.enabled&&!in.send&&(in.mask&out.mask)!=0)return true;
        }
        return false;
    }
}
