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
    boolean graphite;
    String hint="";
    NodeButton(int id,int x,int y,int width,int height,String text){super(id,x,y,width,height,text);}
    NodeButton mark(int color){accent=color;return this;}
    NodeButton hint(String value){hint=value;return this;}

    @Override public void drawButton(Minecraft mc,int mx,int my,float partial){
        if(!visible)return;
        hovered=mx>=x&&my>=y&&mx<x+width&&my<y+height;
        if(graphite){
            boolean tab=id>=100,medium=id>=10&&id<=13;
            int ink=accent==MINT?0xff63d4bd:accent==RED?RED:accent==AMBER?0xffec965e:0xfffcf3e5;
            int fill=tab||id==21||id==23||id==35||id==79||id==86||id==87?0xff292927:0;
            if(accent!=0&&(tab||medium||id==1||id==2))fill=accent==MINT?0xff293b35:0xff50372c;
            if(id==52&&enabled){fill=0xffd97757;ink=0xff141413;}
            if(hovered&&enabled){fill=0xff645044;ink=0xffffffff;}
            if(fill!=0)drawRect(x,y,x+width,y+height,fill);
            if((tab||medium)&&accent!=0)drawRect(x,y+height-1,x+width,y+height,0xffec965e);
            if(dot!=0)drawRect(x+3,y+5,x+5,y+8,dot==MINT?0xff63d4bd:dot==AMBER?0xffec965e:RED);
            var font=mc.fontRenderer;
            String value=font.trimStringToWidth(displayString,width-2);
            font.drawString(value,x+(id==9?3:(width-font.getStringWidth(value))/2),y+(height-8)/2,enabled?ink:0xff938c82);
            return;
        }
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
