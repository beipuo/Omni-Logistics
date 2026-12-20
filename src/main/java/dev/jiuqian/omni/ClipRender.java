package dev.jiuqian.omni;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;


import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Surface strips surrounding the host block. */
@SideOnly(Side.CLIENT)
final class ClipRender extends Render<Clip> {
    private static final ResourceLocation FRAME=Omni.id("textures/entity/graphite_frame.png");
    ClipRender(RenderManager manager){super(manager);}

    @Override public boolean shouldRender(Clip clip,ICamera camera,double x,double y,double z){
        var box=ClipFrames.hitbox(clip);
        return box!=null&&clip.isInRangeToRender3d(x,y,z)&&camera.isBoundingBoxInFrustum(box);
    }

    @Override public void doRender(Clip clip,double x,double y,double z,float yaw,float partial){
        if(!NodeClient.visible(clip))return;
        var mesh=ClipFrames.mesh(clip);
        if(mesh.isEmpty())return;
        boolean focus=NodeClient.focused(clip);
        var host=clip.host();
        // Incoming coordinates are entity-relative to the camera at this partial tick.
        x+=host.getX()-interpolate(clip.lastTickPosX,clip.posX,partial);
        y+=host.getY()-interpolate(clip.lastTickPosY,clip.posY,partial);
        z+=host.getZ()-interpolate(clip.lastTickPosZ,clip.posZ,partial);
        EnumFacing side=clip.outward();
        EnumFacing right=switch(side){
            case WEST -> EnumFacing.SOUTH;
            case EAST -> EnumFacing.NORTH;
            case UP,NORTH -> EnumFacing.WEST;
            case DOWN,SOUTH -> EnumFacing.EAST;
        };
        bindTexture(FRAME);
        Tessellator tess=Tessellator.getInstance();
        BufferBuilder out=tess.getBuffer();
        out.begin(7,DefaultVertexFormats.POSITION_TEX_COLOR_NORMAL);
        int signal=clip.signal();
        int base=focus?6:clip.hidden()?7:0;
        for(var face:mesh){
            var n=face.normal();
            var edge=face.edge();
            int tile=base;
            if(n==side && (edge==right||edge==right.getOpposite())){
                tile=NodeSignal.frameTile(signal,edge==right,base);
            }
            int u=(tile%2)*32,v=(tile/2)*32;
            for(var p:face.points()){
                out.pos(x+p.x(),y+p.y(),z+p.z()).tex((u+p.u())/64.0,(v+p.v())/128.0)
                        .color(255,255,255,255)
                        .normal(n.getXOffset(),n.getYOffset(),n.getZOffset()).endVertex();
            }
        }
        tess.draw();
    }

    private static double interpolate(double last,double now,float part){return last+(now-last)*part;}
    @Override protected ResourceLocation getEntityTexture(Clip clip){return FRAME;}
}
