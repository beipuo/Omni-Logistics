package dev.jiuqian.omni;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(modid=Omni.ID,value=Side.CLIENT)
public final class ClipFrames {
    private static final AxisAlignedBB UNIT=new AxisAlignedBB(0,0,0,1,1,1);
    private static final EnumFacing[] SIDES=EnumFacing.values();
    private static final Map<Clip,Placement> tracked=new IdentityHashMap<>();
    private static final Map<BlockPos,Placement> visible=new HashMap<>();
    private static World current;

    private static final class Placement {
        final BlockPos host;
        final AxisAlignedBB box,hit;
        long mask=-1;
        List<SocketMesh.Face> faces=List.of();
        Placement(BlockPos host,AxisAlignedBB box){
            this.host=host;
            this.box=box;
            hit=box.grow(SocketMesh.EPS).offset(host);
        }
    }

    private ClipFrames(){}
    private static void reset(World world){current=world;tracked.clear();visible.clear();}
    static void track(Clip clip){
        if(current!=clip.world)reset(clip.world);
        tracked.put(clip,null);
    }
    static void untrack(Clip clip){
        var old=tracked.remove(clip);
        if(old!=null)visible.remove(old.host,old);
    }
    static AxisAlignedBB hitbox(Clip clip){
        var p=tracked.get(clip);
        return p==null?null:p.hit;
    }
    static List<SocketMesh.Face> mesh(Clip clip){
        var p=tracked.get(clip);
        return p==null?List.of():p.faces;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var world=Minecraft.getMinecraft().world;
        if(current!=world)reset(world);
        visible.clear();
        if(world==null)return;
        boolean wrench=NodeClient.holdingWrench();
        for(var it=tracked.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            Clip clip=entry.getKey();
            if(clip.isDead||clip.world!=world){it.remove();continue;}
            BlockPos host=clip.host();
            if((clip.hidden()&&!wrench)||!Clip.usable(world,host)){
                entry.setValue(null);
                continue;
            }
            var p=entry.getValue();
            if(p==null||!p.host.equals(host)||(clip.ticksExisted+clip.getEntityId())%10==0){
                var box=bounds(clip,wrench);
                if(box==null){entry.setValue(null);continue;}
                if(p==null||!p.host.equals(host)||!p.box.equals(box)){
                    p=new Placement(host,box);
                    entry.setValue(p);
                }
            }
            visible.put(host,p);
        }
        // Resolve joins only after the visibility and bounds of every host are known.
        for(var p:visible.values()){
            long mask=connections(p);
            if(p.mask!=mask){
                p.mask=mask;
                p.faces=SocketMesh.build(p.box,mask);
            }
        }
    }

    private static AxisAlignedBB bounds(Clip clip,boolean wrench){
        var pos=clip.host();
        var tile=clip.world.getTileEntity(pos);
        if(tile==null||tile.isInvalid())return wrench&&(clip.signal()&(Clip.CARGO|Clip.FAULT))!=0?UNIT:null;
        try{
            var b=clip.world.getBlockState(pos).getBoundingBox(clip.world,pos);
            if(b!=null&&b.minX>=0&&b.minY>=0&&b.minZ>=0&&b.maxX<=1&&b.maxY<=1&&b.maxZ<=1
                    &&b.minX<b.maxX&&b.minY<b.maxY&&b.minZ<b.maxZ)return b;
        }catch(RuntimeException|LinkageError unsupported){return UNIT;}
        return UNIT;
    }

    private static double limit(AxisAlignedBB b,EnumFacing side){
        return switch(side){
            case WEST -> b.minX; case EAST -> b.maxX;
            case DOWN -> b.minY; case UP -> b.maxY;
            case NORTH -> b.minZ; case SOUTH -> b.maxZ;
        };
    }
    private static boolean touches(AxisAlignedBB box,EnumFacing face){
        return Math.abs(limit(box,face)-(face.getAxisDirection().getOffset()>0?1:0))<1e-4;
    }
    private static boolean matches(AxisAlignedBB box,Placement other,EnumFacing a,EnumFacing b){
        if(other==null||!touches(other.box,a.getOpposite())||
                (b!=null&&!touches(other.box,b.getOpposite())))return false;
        for(var side:SIDES){
            if(side.getAxis()==a.getAxis()||b!=null&&side.getAxis()==b.getAxis())continue;
            if(Math.abs(limit(box,side)-limit(other.box,side))>1e-4)return false;
        }
        return true;
    }
    private static long connections(Placement p){
        long mask=0;
        for(var a:SIDES){
            if(!touches(p.box,a))continue;
            var pos=p.host.offset(a);
            if(!matches(p.box,visible.get(pos),a,null))continue;
            for(var b:SIDES){
                if(a.getAxis()==b.getAxis()||(mask&SocketMesh.bit(b))==0)continue;
                if(!matches(p.box,visible.get(pos.offset(b)),a,b))mask|=SocketMesh.corner(a,b);
            }
            mask|=SocketMesh.bit(a);
        }
        return mask;
    }
}
