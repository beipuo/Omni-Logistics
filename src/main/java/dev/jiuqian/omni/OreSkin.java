package dev.jiuqian.omni;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
enum OreSkin {
    PANEL, BUTTON, HOVER, DISABLED, ACTIVE, WARNING, DANGER, SLOT, SELECTED, ROW, FOCUS;

    private static final ResourceLocation ATLAS=Omni.id("textures/gui/widgets.png");

    private static final java.util.Map<String,ResourceLocation> SCREENS=new java.util.HashMap<>();

    static void background(String name,int x,int y,int width,int height){
        var texture=SCREENS.computeIfAbsent(name,key->Omni.id("textures/gui/"+key+".png"));
        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        GlStateManager.color(1,1,1,1);
        Gui.drawModalRectWithCustomSizedTexture(x,y,0,0,width,height,width,height);
    }

    // Each 8px sprite has a fixed three-pixel border and a stretchable center.
    void blit(int x,int y,int right,int bottom){
        Minecraft.getMinecraft().getTextureManager().bindTexture(ATLAS);
        GlStateManager.color(1,1,1,1);
        int w=right-x,h=bottom-y;
        for(int j=0;j<3;j++){
            int dy=j==0?0:j==1?3:h-3;
            for(int i=0;i<3;i++){
                int dx=i==0?0:i==1?3:w-3;
                Gui.drawScaledCustomSizeModalRect(x+dx,y+dy,ordinal()*8+Math.min(5,i*3),Math.min(5,j*3),
                        i==1?2:3,j==1?2:3,i==1?w-6:3,j==1?h-6:3,256,256);
            }
        }
    }

    static void icon(int x,int y,int w,int h,int color,boolean arrow){
        Minecraft.getMinecraft().getTextureManager().bindTexture(ATLAS);
        GlStateManager.enableAlpha();
        GlStateManager.color((color>>16&255)/255f,(color>>8&255)/255f,(color&255)/255f,1);
        Gui.drawScaledCustomSizeModalRect(x,y,arrow?0:w==3?13:16,8,arrow?12:w,arrow?7:w==3?3:16,w,h,256,256);
        GlStateManager.color(1,1,1,1);
    }

    static final class Field extends GuiTextField {
        private final int left,top,right,bottom;
        boolean graphite;
        Field(int id,FontRenderer font,int x,int y,int w,int h){
            super(id,font,x+4,y+(h-8)/2,w-8,8);
            left=x;top=y;right=x+w;bottom=y+h;
            setEnableBackgroundDrawing(false);
        }
        @Override public void drawTextBox(){
            if(!getVisible())return;
            if(graphite){
                Gui.drawRect(left,top,right,bottom,0xff262624);
                Gui.drawRect(left,bottom-1,right,bottom,isFocused()?0xffec965e:0xff514e49);
            }else (isFocused()?FOCUS:SLOT).blit(left,top,right,bottom);
            super.drawTextBox();
        }
        @Override public boolean mouseClicked(int x,int y,int button){
            if(x>=left&&x<right&&y>=top&&y<bottom){
                x=Math.max(left+4,Math.min(right-5,x));
                y=(top+bottom)/2;
            }
            return super.mouseClicked(x,y,button);
        }
    }
}
