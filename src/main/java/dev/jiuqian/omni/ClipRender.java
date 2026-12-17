package dev.jiuqian.omni;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.ItemStack;
import net.minecraft.util.*;
import net.minecraftforge.fml.relauncher.*;

@SideOnly(Side.CLIENT)
final class ClipRender extends Render<Clip> {
    ClipRender(RenderManager manager) { super(manager); }

    @Override public void doRender(Clip clip,double x,double y,double z,float yaw,float partial) {
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(x,y + clip.height / 2,z);
            EnumFacing side = clip.outward();
            if (side == EnumFacing.UP) GlStateManager.rotate(-90,1,0,0);
            else if (side == EnumFacing.DOWN) GlStateManager.rotate(90,1,0,0);
            else GlStateManager.rotate(side.getHorizontalAngle(),0,1,0);
            GlStateManager.scale(.44,.44,.20);
            bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            Minecraft.getMinecraft().getRenderItem().renderItem(new ItemStack(Omni.clip),
                    ItemCameraTransforms.TransformType.FIXED);
        } finally { GlStateManager.popMatrix(); }
    }

    @Override protected ResourceLocation getEntityTexture(Clip clip) {return TextureMap.LOCATION_BLOCKS_TEXTURE;}
}
