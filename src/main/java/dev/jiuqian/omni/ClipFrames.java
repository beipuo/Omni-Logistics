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

/** Client-side planes, joined borders and matching ray-trace boxes for loaded attachments. */
@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(modid=Omni.ID,value=Side.CLIENT)
public final class ClipFrames {
    static final int SCALE=4096;
    private static final int BORDER=320, RIM=51, BEVEL=88, TRIM=105;
    private static final int DRAW_CELL_LIMIT=2304;
    private static World current;
    private static final Map<Key,Face> faces=new HashMap<>();
    private static final Map<Clip,Key> tracked=new IdentityHashMap<>();
    private static final Map<Clip,AxisAlignedBB> boxes=new IdentityHashMap<>();
    private static final Map<Key,Mesh> cache=new HashMap<>();


    private record Key(BlockPos host,EnumFacing side) {}
    private record Face(Clip clip,int plane,Rect rect,boolean connect) {}
    private record Rect(int l,int b,int r,int t) {
        Rect shift(int x,int y){return new Rect(l+x,b+y,r+x,t+y);}
        Rect expanded(int z){return new Rect(l-z,b-z,r+z,t+z);}
        boolean intersects(Rect other){return l<other.r&&r>other.l&&b<other.t&&t>other.b;}
        boolean contains(double x,double y){return l<x&&x<r&&b<y&&y<t;}
        double distance(double x,double y){return Math.max(Math.max(l-x,x-r),Math.max(b-y,y-t));}
    }
    record Point(double u,double v) {}
    record Triangle(Point a,Point b,Point c,int shade) {}
    record Mesh(double plane,double centerU,double centerV,double scale,List<Triangle> triangles) {}

    private record Corner(int u,int v,int dx,int dy,int trim) {}

    private ClipFrames() {}
    private static void reset(World world){
        current=world;
        tracked.clear();boxes.clear();faces.clear();cache.clear();
    }
    static void track(Clip clip){
        if(current!=clip.world)reset(clip.world);
        tracked.put(clip,null);
    }
    static void untrack(Clip clip){remove(clip,tracked.remove(clip));}
    private static void remove(Clip clip,Key key){
        boxes.remove(clip);
        if(key!=null&&faces.containsKey(key)&&faces.get(key).clip==clip){
            faces.remove(key);invalidate(key);
        }
    }
    private static void invalidate(Key key){
        for(int u=-1;u<=1;u++)for(int v=-1;v<=1;v++)for(int n=-1;n<=1;n++)
            cache.remove(new Key(offset(key.host,key.side.getAxis(),u,v,n),key.side));
    }

    static AxisAlignedBB hitbox(Clip clip){return boxes.get(clip);}
    private static double scale(Rect rect){
        return Math.min(1,Math.min(rect.r-rect.l,rect.t-rect.b)/(SCALE*.65));
    }
    private static AxisAlignedBB socket(Key key,Face face){
        var rect=face.rect;
        double u=(rect.l+rect.r)*.5/SCALE,v=(rect.b+rect.t)*.5/SCALE;
        double radius=SocketMesh.SIZE*.5*scale(rect);
        double plane=(double)face.plane/SCALE+
                (key.side.getAxisDirection()==EnumFacing.AxisDirection.POSITIVE?1:-1)*(ClipRender.LIFT+radius);
        AxisAlignedBB box=switch(key.side.getAxis()){
            case X->new AxisAlignedBB(plane-radius,v-radius,u-radius,plane+radius,v+radius,u+radius);
            case Y->new AxisAlignedBB(u-radius,plane-radius,v-radius,u+radius,plane+radius,v+radius);
            case Z->new AxisAlignedBB(u-radius,v-radius,plane-radius,u+radius,v+radius,plane+radius);
        };
        return box.offset(key.host);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var world=Minecraft.getMinecraft().world;
        if(world!=current)reset(world);
        if(world==null||tracked.isEmpty())return;
        boolean wrench=NodeClient.holdingWrench();
        for(var it=tracked.entrySet().iterator();it.hasNext();){
            var entry=it.next();
            Clip clip=entry.getKey();
            Key old=entry.getValue();
            if(clip.isDead||clip.world!=world){
                remove(clip,old);it.remove();continue;
            }
            if(!wrench&&clip.hidden()){
                if(old!=null){remove(clip,old);entry.setValue(null);}
                continue;
            }
            if(old!=null&&(!old.host.equals(clip.host())||old.side!=clip.outward())){
                remove(clip,old);entry.setValue(null);old=null;
            }
            if(old!=null&&(clip.ticksExisted+clip.getEntityId())%10!=0)continue;
            Face face=shape(clip);
            if(face==null){remove(clip,old);entry.setValue(null);continue;}
            Key key=old==null?new Key(clip.host(),clip.outward()):old;
            entry.setValue(key);
            if(!face.equals(faces.get(key))){
                faces.put(key,face);boxes.put(clip,socket(key,face));invalidate(key);
            }
        }
    }

    private static int q(double x){return (int)Math.round(x*SCALE);}
    private static boolean bounded(AxisAlignedBB b){
        return b!=null&&b.minX>=0&&b.minY>=0&&b.minZ>=0&&b.maxX<=1&&b.maxY<=1&&b.maxZ<=1
                &&b.minX<b.maxX&&b.minY<b.maxY&&b.minZ<b.maxZ
                &&b.minX<=.5&&b.minY<=.5&&b.minZ<=.5&&b.maxX>=.5&&b.maxY>=.5&&b.maxZ>=.5;
    }
    private static Face shape(Clip clip){
        var pos=clip.host();var world=clip.world;var side=clip.outward();
        if(!Clip.usable(world,pos)||!Clip.usable(world,clip.anchor()))return null;
        var tile=world.getTileEntity(pos);
        if(tile==null||tile.isInvalid()){
            // Keep stranded freight discoverable even if the machine was removed.
            return (clip.signal()&(Clip.CARGO|Clip.FAULT))!=0&&NodeClient.holdingWrench()?fallback(clip):null;
        }
        try{
            var state=world.getBlockState(pos);
            var size=state.getBoundingBox(world,pos);
            if(!bounded(size))return fallback(clip);
            // A multipart selection AABB does not promise a solid, joinable flat face.
            var collision=new ArrayList<AxisAlignedBB>(2);
            state.addCollisionBoxToList(world,pos,new AxisAlignedBB(pos).grow(.002),collision,null,false);
            boolean join=collision.size()==1;
            Rect rect=switch(side.getAxis()){
                case X -> new Rect(q(size.minZ),q(size.minY),q(size.maxZ),q(size.maxY));
                case Y -> new Rect(q(size.minX),q(size.minZ),q(size.maxX),q(size.maxZ));
                case Z -> new Rect(q(size.minX),q(size.minY),q(size.maxX),q(size.maxY));
            };
            int plane=q(switch(side){
                case EAST -> size.maxX;case WEST -> size.minX;case UP -> size.maxY;
                case DOWN -> size.minY;case SOUTH -> size.maxZ;case NORTH -> size.minZ;
            });
            if(rect.r-rect.l<64||rect.t-rect.b<64)return fallback(clip);
            if(!join){
                int cx=(rect.l+rect.r)/2,cy=(rect.b+rect.t)/2;
                int hx=Math.min(1147,(rect.r-rect.l)/2),hy=Math.min(1147,(rect.t-rect.b)/2);
                rect=new Rect(cx-hx,cy-hy,cx+hx,cy+hy);
            }
            return new Face(clip,plane,rect,join);
        } catch(RuntimeException | LinkageError unsupported){return fallback(clip);}
    }

    private static Face fallback(Clip clip){
        return new Face(clip,clip.outward().getAxisDirection()==EnumFacing.AxisDirection.POSITIVE?SCALE:0,
                new Rect(901,901,3195,3195),false);
    }
    private static BlockPos offset(BlockPos p,EnumFacing.Axis axis,int u,int v,int n){
        return switch(axis){
            case X -> p.add(n,v,u);
            case Y -> p.add(u,n,v);
            case Z -> p.add(u,v,n);
        };
    }

    static Mesh mesh(Clip clip){
        Key self=new Key(clip.host(),clip.outward());
        Face own=current==clip.world?faces.get(self):null;
        if(own==null||own.clip!=clip){
            // A new spawn or changing data watcher can lead the next client tick.
            own=shape(clip);
            if(own==null)return null;
        }
        if(!Clip.usable(clip.world,self.host)||!Clip.usable(clip.world,clip.anchor()))return null;
        Mesh drawn=current==clip.world&&faces.get(self)==own?cache.get(self):null;
        if(drawn!=null)return drawn;
        Rect rect=own.rect;
        List<Rect> joined=new ArrayList<>(10);
        joined.add(rect);
        if(own.connect&&current==clip.world){
            var axis=self.side.getAxis();
            Rect region=rect.expanded(BORDER+1);
            for(int u=-1;u<=1;u++)for(int v=-1;v<=1;v++)for(int n=-1;n<=1;n++){
                if(u==0&&v==0&&n==0)continue;
                BlockPos pos=offset(self.host,axis,u,v,n);
                Face adj=faces.get(new Key(pos,self.side));
                if(adj==null||!adj.connect||adj.clip.isDead||!NodeClient.visible(adj.clip)||adj.plane+n*SCALE!=own.plane
                        ||!Clip.usable(clip.world,pos)||!Clip.usable(clip.world,adj.clip.anchor()))continue;
                Rect projected=adj.rect.shift(u*SCALE,v*SCALE);
                if(projected.intersects(region))joined.add(projected);
            }
        }
        Mesh result=new Mesh((double)own.plane/SCALE,(rect.l+rect.r)*.5/SCALE,(rect.b+rect.t)*.5/SCALE,
                scale(rect),border(rect,joined));
        if(current==clip.world&&faces.get(self)==own)cache.put(self,result);
        return result;
    }

    private static boolean solid(List<Rect> layout,double x,double y){
        for(Rect face:layout)if(face.contains(x,y))return true;
        return false;
    }
    private static void cut(Set<Integer> set,int pos,int min,int max){if(pos>min&&pos<max)set.add(pos);}
    private static List<Triangle> border(Rect own,List<Rect> layout){
        int w=Math.min(BORDER,Math.min(own.r-own.l,own.t-own.b)/4);
        int rim=Math.max(1,Math.min(RIM,w/4)),bevel=Math.max(rim+1,Math.min(BEVEL,w/2));
        Rect domain=own.expanded(w);
        Set<Integer> xs=new TreeSet<>(List.of(domain.l,domain.r));
        Set<Integer> ys=new TreeSet<>(List.of(domain.b,domain.t));
        for(Rect r:layout){
            cut(xs,r.l,domain.l,domain.r);cut(xs,r.r,domain.l,domain.r);
            cut(ys,r.b,domain.b,domain.t);cut(ys,r.t,domain.b,domain.t);
        }
        var x1=new ArrayList<>(xs);var y1=new ArrayList<>(ys);
        var empty=new ArrayList<Rect>();
        for(int i=0;i+1<x1.size();i++)for(int j=0;j+1<y1.size();j++){
            Rect r=new Rect(x1.get(i),y1.get(j),x1.get(i+1),y1.get(j+1));
            if(!solid(layout,(r.l+r.r)*.5,(r.b+r.t)*.5)&&r.expanded(w).intersects(own))empty.add(r);
        }
        xs=new TreeSet<>(List.of(own.l,own.r));ys=new TreeSet<>(List.of(own.b,own.t));
        for(Rect r:empty)for(int d:new int[]{0,rim,bevel,w-rim,w}){
            cut(xs,r.l-d,own.l,own.r);cut(xs,r.r+d,own.l,own.r);
            cut(ys,r.b-d,own.b,own.t);cut(ys,r.t+d,own.b,own.t);
        }
        var x2=new ArrayList<>(xs);var y2=new ArrayList<>(ys);
        if((x2.size()-1)*(y2.size()-1)>DRAW_CELL_LIMIT&&layout.size()>1)
            return border(own,List.of(own)); // resource-hardened fallback for pathological machine shapes
        List<Corner> corners=new ArrayList<>(4);
        for(int dx:new int[]{1,-1})for(int dy:new int[]{1,-1}){
            int u=dx==1?own.l:own.r,v=dy==1?own.b:own.t;
            // Bevel only convex exposed corners. Two diagonal-only tiles do not touch visually.
            if(!solid(layout,u-dx*.5,v+dy*.5)&&!solid(layout,u+dx*.5,v-dy*.5))
                corners.add(new Corner(u,v,dx,dy,Math.min(TRIM,w/2)));
        }
        var triangles=new ArrayList<Triangle>();
        for(int i=0;i+1<x2.size();i++)for(int j=0;j+1<y2.size();j++){
            int l=x2.get(i),r=x2.get(i+1),b=y2.get(j),t=y2.get(j+1);
            double d=Double.POSITIVE_INFINITY;
            for(Rect gap:empty)d=Math.min(d,gap.distance((l+r)*.5,(b+t)*.5));
            if(d>=w)continue;
            int shade=d<rim?0:d<bevel?1:d>=w-rim?3:2;
            List<Point> poly=new ArrayList<>(List.of(new Point(l,b),new Point(r,b),new Point(r,t),new Point(l,t)));
            for(Corner c:corners)poly=chamfer(poly,c);
            for(int k=1;k+1<poly.size();k++)triangles.add(new Triangle(poly.get(0),poly.get(k),poly.get(k+1),shade));
        }
        return List.copyOf(triangles);
    }
    private static double dist(Point p,Corner c){
        return (p.u-c.u)*c.dx+(p.v-c.v)*c.dy-c.trim;
    }
    private static List<Point> chamfer(List<Point> poly,Corner c){
        if(poly.isEmpty())return poly;
        List<Point> out=new ArrayList<>(5);
        Point a=poly.getLast();double d1=dist(a,c);
        for(Point b:poly){
            double d2=dist(b,c);
            if((d1>=0)!=(d2>=0)){
                double f=d1/(d1-d2);
                out.add(new Point(a.u+(b.u-a.u)*f,a.v+(b.v-a.v)*f));
            }
            if(d2>=0)out.add(b);
            a=b;d1=d2;
        }
        return out;
    }
}
