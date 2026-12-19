package dev.jiuqian.omni;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Flat controls shared by the node and its draft editors. Accent and text both carry state. */
@SideOnly(Side.CLIENT)
final class NodeButton extends GuiButton {
    static final int MINT=0xff86d562, AMBER=0xffffd953, RED=0xffff925b;
    int accent, dot;
    String hint="";
    NodeButton(int id,int x,int y,int width,int height,String text){super(id,x,y,width,height,text);}
    NodeButton mark(int color){accent=color;return this;}
    NodeButton hint(String value){hint=value;return this;}

    @Override public void drawButton(Minecraft mc,int mx,int my,float partial){
        if(!visible)return;
        hovered=mx>=x&&my>=y&&mx<x+width&&my<y+height;
        OreSkin skin=!enabled?OreSkin.DISABLED:hovered?OreSkin.HOVER:accent==MINT?OreSkin.ACTIVE:
                accent==AMBER?OreSkin.WARNING:accent==RED?OreSkin.DANGER:OreSkin.BUTTON;
        skin.blit(x,y,x+width,y+height);
        if(dot!=0)OreSkin.icon(x+4,y+4,3,3,dot,false);
        int color=!enabled?0xffaba09c:skin==OreSkin.BUTTON?0xff171615:0xffffffff;
        var font=mc.fontRenderer;
        String text=font.trimStringToWidth(displayString,width-4);
        font.drawString(text,x+(width-font.getStringWidth(text))/2,y+(height-8)/2,color);
    }
}
