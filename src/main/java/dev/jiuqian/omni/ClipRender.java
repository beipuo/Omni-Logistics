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

/** Draw only the flat installation-face frame. Clip placement and ray target remain unchanged. */
@SideOnly(Side.CLIENT)
final class ClipRender extends Render<Clip> {
    private static final ResourceLocation FRAME=Omni.id("textures/entity/clip_frame.png");
    private static final int TRIANGLES=4;
    private static final double LIFT=1.0/128.0;
    private static final int[] SHADES={0x233643,0x5fe4dc,0x536e81,0x293e50};

    ClipRender(RenderManager manager){super(manager);}

    @Override public boolean shouldRender(Clip clip,ICamera camera,double x,double y,double z){
        // Wider visual bounds only; vanilla continues to select the original 0.44-block entity.
        return super.shouldRender(clip,camera,x,y,z) ||
            clip.isInRangeToRender3d(x,y,z) && camera.isBoundingBoxInFrustum(new AxisAlignedBB(clip.host()).grow(.02));
    }

    @Override public void doRender(Clip clip,double x,double y,double z,float yaw,float partial){
        ClipFrames.Mesh mesh=ClipFrames.mesh(clip);
        if(mesh==null||mesh.triangles().isEmpty())return;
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
            int tint=SHADES[t.shade()];
            emit(out,t.a(),side,x,y,z,plane,tint);
            emit(out,front?t.b():t.c(),side,x,y,z,plane,tint);
            emit(out,front?t.c():t.b(),side,x,y,z,plane,tint);
        }
        tess.draw();
    }

    private static double interpolate(double last,double now,float part){return last+(now-last)*part;}
    private static void emit(BufferBuilder out,ClipFrames.Point local,EnumFacing side,double x,double y,double z,double plane,int tint){
        double u=local.u()/ClipFrames.SCALE,v=local.v()/ClipFrames.SCALE;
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
