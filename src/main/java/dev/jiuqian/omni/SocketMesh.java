package dev.jiuqian.omni;

import java.util.ArrayList;
import java.util.List;

/** Face-local coordinates in sixteenths. Rings are wound counter-clockwise when viewed from outside. */
final class SocketMesh {
    static final int RIM=-1,IN=-2,OUT=-3;
    record Vertex(double u,double v,double h){}
    record Face(int material,List<Vertex> points){}
    static final List<Face> FACES=build();
    private SocketMesh(){}

    private static Vertex point(double u,double v,double h){return new Vertex(u/16,v/16,h/16);}
    private static Vertex[] ring(double r,double cut,double h){
        double k=r-cut;
        return new Vertex[]{point(-k,-r,h),point(k,-r,h),point(r,-k,h),point(r,k,h),
                point(k,r,h),point(-k,r,h),point(-r,k,h),point(-r,-k,h)};
    }
    private static void band(List<Face> faces,Vertex[] outer,Vertex[] inner,int color){
        for(int i=0;i<8;i++){
            int j=(i+1)%8;
            faces.add(new Face(color,List.of(outer[i],outer[j],inner[j], outer[i],inner[j],inner[i])));
        }
    }
    private static void plate(List<Face> faces,Vertex[] edge,int color){
        for(int i=1;i<edge.length-1;i++)
            faces.add(new Face(color,List.of(edge[0],edge[i],edge[i+1])));
    }
    /** Two opposed arrows: intake down the left, export up the right. */
    private static void arrow(List<Face> faces,double x,int material){
        int sign=material==IN?-1:1;
        double z=1.19;
        Vertex a=point(x-.31*sign,-1.22*sign,z),b=point(x+.31*sign,-1.22*sign,z);
        Vertex c=point(x+.31*sign,.24*sign,z),d=point(x-.31*sign,.24*sign,z);
        Vertex e=point(x-.76*sign,.24*sign,z),f=point(x+.76*sign,.24*sign,z);
        Vertex tip=point(x,1.32*sign,z);
        faces.add(new Face(material,List.of(a,b,c,a,c,d,e,f,tip)));
    }
    private static List<Face> build(){
        List<Face> result=new ArrayList<>();
        var foot=ring(3.45,1.1,-.12);
        var base=ring(3.45,1.1,.48);
        var lip=ring(2.88,.96,1.32);
        var rim=ring(2.46,.8,1.32);
        var well=ring(2.14,.7,1.10);
        band(result,foot,base,0x152430);
        band(result,base,lip,0x385367);
        band(result,lip,rim,RIM);
        band(result,rim,well,0x263b4a);
        plate(result,well,0x101e28);
        arrow(result,-.89,IN);
        arrow(result,.89,OUT);
        return List.copyOf(result);
    }
}
