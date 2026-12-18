package dev.jiuqian.omni;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;

import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Joined steel perimeter and individual beveled socket on the physical installation face. */
@SideOnly(Side.CLIENT)
final class ClipRender extends Render<Clip> {
    private static final ResourceLocation FRAME=Omni.id("textures/entity/clip_frame.png");
    private static final int TRIANGLES=4;
    private static final double LIFT=1.0/128.0;
    private static final int[] SHADES={0x233643,0x5fe4dc,0x536e81,0x293e50};

    ClipRender(RenderManager manager){super(manager);}

    @Override public boolean shouldRender(Clip clip,ICamera camera,double x,double y,double z){
        // The perimeter extends beyond the socket used by the client ray trace.
        return super.shouldRender(clip,camera,x,y,z) ||
            clip.isInRangeToRender3d(x,y,z) && camera.isBoundingBoxInFrustum(new AxisAlignedBB(clip.host()).grow(.02));
    }

    @Override public void doRender(Clip clip,double x,double y,double z,float yaw,float partial){
        if(!NodeClient.visible(clip))return;
        ClipFrames.Mesh mesh=ClipFrames.mesh(clip);
        if(mesh==null)return;
        boolean focus=NodeClient.focused(clip);
        var host=clip.host();
        // Incoming coordinates are entity-relative to the camera at this partial tick.
        x+=host.getX()-interpolate(clip.lastTickPosX,clip.posX,partial);
        y+=host.getY()-interpolate(clip.lastTickPosY,clip.posY,partial);
        z+=host.getZ()-interpolate(clip.lastTickPosZ,clip.posZ,partial);
        EnumFacing side=clip.outward();
        double plane=mesh.plane()+LIFT*(side.getAxisDirection()==EnumFacing.AxisDirection.POSITIVE?1:-1);
        // Local tangent basis X:(Z,Y), Y:(X,Z), Z:(X,Y). Reverse winding for the opposite normal.
        boolean front=switch(side){case WEST,DOWN,SOUTH -> true;default -> false;};
        bindTexture(FRAME);
        Tessellator tess=Tessellator.getInstance();
        BufferBuilder out=tess.getBuffer();
        out.begin(TRIANGLES,DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        for(var t:mesh.triangles()){
            int tint=focus&&t.shade()==2?0x89dbd4:SHADES[t.shade()];
            emit(out,t.a(),side,x,y,z,plane,tint);
            emit(out,front?t.b():t.c(),side,x,y,z,plane,tint);
            emit(out,front?t.c():t.b(),side,x,y,z,plane,tint);
        }
        // An interior tile has no exposed border. Its socket must still be visible and selectable.
        int signal=clip.signal();
        for(var face:SocketMesh.FACES){
            int tint=switch(face.material()){
                case SocketMesh.RIM -> focus?0xcffff5:clip.hidden()?0xa897ce:0x7398a7;
                case SocketMesh.IN -> NodeSignal.light(signal,false);
                case SocketMesh.OUT -> NodeSignal.light(signal,true);
                default -> face.material();
            };
            for(var point:face.points())socket(out,point,mesh,side,front,x,y,z,plane,tint);
        }
        tess.draw();
    }

    private static void socket(BufferBuilder out,SocketMesh.Vertex point,ClipFrames.Mesh mesh,
            EnumFacing side,boolean front,double x,double y,double z,double plane,int tint){
        // Mirror the local horizontal axis so both winding and indicator order face the viewer.
        double u=mesh.centerU()+point.u()*mesh.scale()*(front?1:-1);
        double v=mesh.centerV()+point.v()*mesh.scale();
        plane+=point.h()*mesh.scale()*(side.getAxisDirection()==EnumFacing.AxisDirection.POSITIVE?1:-1);
        vertex(out,u,v,side,x,y,z,plane,tint);
    }

    private static double interpolate(double last,double now,float part){return last+(now-last)*part;}
    private static void emit(BufferBuilder out,ClipFrames.Point local,EnumFacing side,double x,double y,double z,double plane,int tint){
        double u=local.u()/ClipFrames.SCALE,v=local.v()/ClipFrames.SCALE;
        vertex(out,u,v,side,x,y,z,plane,tint);
    }
    private static void vertex(BufferBuilder out,double u,double v,EnumFacing side,double x,double y,double z,double plane,int tint){
        // Periodic UVs are tangent-grid aligned. A neighboring segment never restarts a partial strip.
        switch(side.getAxis()){
            case X -> {x+=plane;y+=v;z+=u;}
            case Y -> {x+=u;y+=plane;z+=v;}
            case Z -> {x+=u;y+=v;z+=plane;}
        }
        out.pos(x,y,z).tex(u,v).color(tint>>16&255,tint>>8&255,tint&255,255)
            .normal(side.getXOffset(),side.getYOffset(),side.getZOffset()).endVertex();
    }

    @Override protected ResourceLocation getEntityTexture(Clip clip){return FRAME;}
}
