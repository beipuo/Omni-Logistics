package dev.jiuqian.omni;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Flat controls shared by the node and its draft editors. Accent and text both carry state. */
@SideOnly(Side.CLIENT)
final class NodeButton extends GuiButton {
    static final int MINT=0xff67e1d3, AMBER=0xffffb66e, RED=0xffff9081;
    int accent, dot;
    String hint="";
    NodeButton(int id,int x,int y,int width,int height,String text){super(id,x,y,width,height,text);}
    NodeButton mark(int color){accent=color;return this;}
    NodeButton hint(String value){hint=value;return this;}

    @Override public void drawButton(Minecraft mc,int mx,int my,float partial){
        if(!visible)return;
        hovered=mx>=x&&my>=y&&mx<x+width&&my<y+height;
        int fill=!enabled?0xff1b2b37:hovered?0xff385567:accent==MINT?0xff204946:
                accent==AMBER?0xff50392a:accent==RED?0xff4b3034:0xff263c4c;
        drawRect(x,y,x+width,y+height,fill);
        if(accent!=0||hovered&&enabled)drawRect(x,y+height-2,x+width,y+height,accent==0?0xff91b2c5:accent);
        if(dot!=0)drawRect(x+4,y+4,x+7,y+7,dot);
        int color=accent!=0?accent:enabled?0xffe1eff5:0xff849ba9;
        var font=mc.fontRenderer;
        String text=font.trimStringToWidth(displayString,width-4);
        font.drawString(text,x+(width-font.getStringWidth(text))/2,y+(height-8)/2,color);
    }
}
