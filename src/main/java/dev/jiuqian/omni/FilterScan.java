package dev.jiuqian.omni;

import java.io.IOException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.gui.*;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class FilterScan extends GuiScreen {
    private final GuiScreen parent;
    private final long ticket;
    private final BiConsumer<Integer,Integer> query;
    private final Consumer<NBTTagCompound> choose;
    private NBTTagCompound data;
    private int face,page,x,y;
    private GuiButton next,prev,side;
    private long pending;

    FilterScan(GuiScreen parent,long ticket,int face,BiConsumer<Integer,Integer> query,Consumer<NBTTagCompound> choose){
        this.parent=parent;this.ticket=ticket;this.face=face;this.query=query;this.choose=choose;
    }

    private String tr(String k,Object... args){return I18n.format("omni.ext."+k,args);}

    @Override public void initGui(){
        x=(width-268)/2;y=(height-205)/2;
        side=button(0,10,26,128,"");prev=button(1,152,26,34,"<");
        next=button(2,223,26,34,">");
        button(3,10,178,105,tr("cancel"));button(4,152,178,105,tr("refresh"));
        ask();
    }
    private GuiButton button(int id,int cx,int cy,int w,String label){
        GuiButton b=new NodeButton(id,x+cx,y+cy,w,18,label);buttonList.add(b);return b;
    }
    private void ask(){
        data=null;pending=System.nanoTime();update();
        query.accept(face,page);
    }
    private void update(){
        side.displayString=I18n.format("omni."+EnumFacing.byIndex(face).getName());
        prev.enabled=page>0;
        next.enabled=data!=null&&data.getBoolean("More");
    }

    void receive(long key,NBTTagCompound result){
        if(key!=ticket||result.getInteger("Face")!=face||result.getInteger("Page")!=page)return;
        data=result;update();
    }

    @Override protected void actionPerformed(GuiButton b){
        switch(b.id){
            case 0 -> {face=(face+1)%6;page=0;ask();}
            case 1 -> {page=Math.max(0,page-1);ask();}
            case 2 -> {if(next.enabled){page++;ask();}}
            case 3 -> mc.displayGuiScreen(parent);
            case 4 -> ask();
            default -> {}
        }
    }

    @Override public void drawScreen(int mx,int my,float delta){
        drawDefaultBackground();OreSkin.PANEL.blit(x,y,x+268,y+205);
        drawString(fontRenderer,tr("machine_scan"),x+10,y+8,0xff86d562);
        drawString(fontRenderer,Integer.toString(page+1),x+192,y+30,0xffd0c5c0);
        if(data!=null)for(int i=0;i<8;i++){
            NBTTagCompound row=data.getCompoundTag("R"+i);if(row.isEmpty())continue;
            int cy=y+50+i*14;
            (my>=cy&&my<cy+13&&mx>=x+10&&mx<x+258?OreSkin.SELECTED:OreSkin.ROW).blit(x+10,cy,x+258,cy+13);
            String label=row.getString("Id");
            if(row.getByte("K")==RouteFilter.ITEM){
                try{
                    ItemStack stack=RouteFilter.ghostItem(row);label=stack.getDisplayName();
                    RenderHelper.enableGUIStandardItemLighting();itemRender.renderItemAndEffectIntoGUI(stack,x+12,cy-2);
                    RenderHelper.disableStandardItemLighting();
                }catch(RuntimeException invalid){}
            }else drawString(fontRenderer,I18n.format("omni.filters.icon"+row.getByte("K")),x+15,cy+3,0xffd0c5c0);
            label="#"+data.getInteger("Index"+i)+"  "+label;
            drawString(fontRenderer,fontRenderer.trimStringToWidth(label,218),x+31,cy+3,0xfffcf5f1);
        }
        String status=data==null?tr(System.nanoTime()-pending>5_000_000_000L?"scan_failed":"scan_pending"):
                tr(data.getBoolean("Trimmed")?"scan_trimmed":data.getBoolean("Empty")?"scan_empty":"scan_pick");
        drawString(fontRenderer,fontRenderer.trimStringToWidth(status,248),x+10,y+167,0xffd0c5c0);
        super.drawScreen(mx,my,delta);
    }

    @Override protected void mouseClicked(int mx,int my,int key)throws IOException{
        if(key==0&&data!=null&&mx>=x+10&&mx<x+258&&my>=y+50&&my<y+162){
            NBTTagCompound row=data.getCompoundTag("R"+((my-y-50)/14));
            if(!row.isEmpty()){choose.accept(row.copy());mc.displayGuiScreen(parent);}
            return;
        }
        super.mouseClicked(mx,my,key);
    }
    @Override protected void keyTyped(char c,int key)throws IOException{
        if(key==1)mc.displayGuiScreen(parent);else super.keyTyped(c,key);
    }
    @Override public boolean doesGuiPauseGame(){return false;}
}
