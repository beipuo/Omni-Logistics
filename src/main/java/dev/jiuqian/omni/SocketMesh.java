package dev.jiuqian.omni;

import java.util.ArrayList;
import java.util.List;

/** Twelve rails in the mounting face coordinate system. */
final class SocketMesh {
    static final int RIM=-1,IN=-2,OUT=-3;
    static final double SIZE=7.0/16;
    record Vertex(double u,double v,double h){}
    record Face(int material,List<Vertex> points){}
    static final List<Face> FACES=build();
    private SocketMesh(){}

    private static List<Face> build(){
        List<Face> faces=new ArrayList<>();
        for(int y:new int[]{0,6})for(int z:new int[]{0,6})
            rail(faces,0,y,z,7,1,1,RIM);
        for(int x:new int[]{0,6}){
            for(int z:new int[]{0,6})
                rail(faces,x,1,z,1,5,1,z==0?RIM:x==0?IN:OUT);
            for(int y:new int[]{0,6})rail(faces,x,y,1,1,1,5,RIM);
        }
        return List.copyOf(faces);
    }

    private static void rail(List<Face> faces,int x,int y,int z,int w,int h,int d,int material){
        Vertex[] p=new Vertex[8];
        for(int i=0;i<8;i++)p[i]=new Vertex((x-3.5+(i&1)*w)/16,
                (y-3.5+((i>>1)&1)*h)/16,(z+(i>>2)*d)/16.0);
        for(int[] q:new int[][]{{0,2,3,1},{4,5,7,6},{0,4,6,2},{1,3,7,5},{0,1,5,4},{2,6,7,3}})
            faces.add(new Face(material,List.of(p[q[0]],p[q[1]],p[q[2]],p[q[0]],p[q[2]],p[q[3]])));
    }
}
