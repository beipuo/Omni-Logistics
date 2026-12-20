package dev.jiuqian.omni;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;

/** Exposed strips on the six faces of the host, in block-local coordinates. */
final class SocketMesh {
    static final double EPS=.001;
    static final double WIDTH=OmniData.FRAME_WIDTH/16.0;
    static final EnumFacing[] LOW={EnumFacing.WEST,EnumFacing.DOWN,EnumFacing.NORTH};
    static final EnumFacing[] HIGH={EnumFacing.EAST,EnumFacing.UP,EnumFacing.SOUTH};
    record Vertex(double x,double y,double z,int u,int v){}
    record Face(EnumFacing normal,EnumFacing edge,Vertex[] points){}
    private SocketMesh(){}

    static int bit(EnumFacing side){return 1<<side.ordinal();}
    static long corner(EnumFacing a,EnumFacing b){
        return 1L<<(6+Math.min(a.ordinal(),b.ordinal())*6+Math.max(a.ordinal(),b.ordinal()));
    }
    private static double[] cuts(double min,double max,int axis,long mask){
        double width=Math.min(WIDTH,(max-min)*.5);
        return new double[]{(mask&bit(LOW[axis]))==0?min-EPS:min,min+width,
                max-width,(mask&bit(HIGH[axis]))==0?max+EPS:max};
    }
    private static EnumFacing edge(int axis,int index){
        return index==0?LOW[axis]:index==2?HIGH[axis]:null;
    }
    // Keep the four-pixel rail and the bolt corners intact even on smaller hosts.
    private static final int[] UV={0,4,28,32};
    private static Vertex point(int axis,double plane,double[][] grid,int i,int k){
        double u=grid[(axis+1)%3][i],v=grid[(axis+2)%3][k];
        return switch(axis){
            case 0 -> new Vertex(plane,u,v,UV[k],32-UV[i]);
            case 1 -> new Vertex(v,plane,u,UV[k],UV[i]);
            default -> new Vertex(u,v,plane,UV[i],32-UV[k]);
        };
    }
    static List<Face> build(AxisAlignedBB box,long mask){
        var faces=new ArrayList<Face>(48);
        double[][] grid={cuts(box.minX,box.maxX,0,mask),cuts(box.minY,box.maxY,1,mask),
                cuts(box.minZ,box.maxZ,2,mask)};
        for(int axis=0;axis<3;axis++)for(int sign:new int[]{-1,1}){
            EnumFacing normal=sign<0?LOW[axis]:HIGH[axis];
            if((mask&bit(normal))!=0)continue;
            int u=(axis+1)%3,v=(axis+2)%3;
            double plane=grid[axis][sign<0?0:3];
            for(int i=0;i<3;i++)for(int j=0;j<3;j++){
                double l=grid[u][i],r=grid[u][i+1],b=grid[v][j],t=grid[v][j+1];
                if(l>=r||b>=t)continue;
                EnumFacing a=edge(u,i),c=edge(v,j);
                boolean drawA=a!=null&&(mask&bit(a))==0;
                boolean drawC=c!=null&&(mask&bit(c))==0;
                if(!drawA&&!drawC&&(a==null||c==null||(mask&corner(a,c))==0))continue;
                Vertex p=point(axis,plane,grid,i,j),q=point(axis,plane,grid,i+1,j);
                Vertex s=point(axis,plane,grid,i+1,j+1),w=point(axis,plane,grid,i,j+1);
                faces.add(new Face(normal,drawA==drawC?null:drawA?a:c,
                        sign>0?new Vertex[]{p,q,s,w}:new Vertex[]{p,w,s,q}));
            }
        }
        return List.copyOf(faces);
    }
}
