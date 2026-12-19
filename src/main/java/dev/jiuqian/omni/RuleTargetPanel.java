package dev.jiuqian.omni;

import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Sided delivery and stock controls shared by ordinary and recipe rules. */
@SideOnly(Side.CLIENT)
final class RuleTargetPanel extends GuiScreen {
    private final GuiScreen parent;
    private final int kind;
    private final Consumer<NBTTagCompound> apply;
    private final RouteFilter.Target initial;
    private int x,y,face;
    private boolean split,error;
    private GuiTextField slots,keep,stock,limit;
    private GuiButton sides,division;

    RuleTargetPanel(GuiScreen parent,int kind,NBTTagCompound rule,Consumer<NBTTagCompound> apply) {
        this.parent=parent;this.kind=kind;this.apply=apply;
        initial=RouteFilter.targetOptions(rule);
        face=initial.face();split=initial.split();
    }

    private String tr(String k,Object... a){return I18n.format("omni.ext."+k,a);}
    private GuiTextField field(int id,int row,int len,String value){
        GuiTextField t=new OreSkin.Field(id,fontRenderer,x+134,y+row,144,17);
        t.setMaxStringLength(len);t.setText(value);return t;
    }
    private GuiButton button(int id,int cx,int cy,int w,String text){
        GuiButton b=new NodeButton(id,x+cx,y+cy,w,18,text);buttonList.add(b);return b;
    }

    @Override public void initGui(){
        String a=slots==null?java.util.Arrays.stream(initial.slots()).mapToObj(Integer::toString)
                .collect(java.util.stream.Collectors.joining(",")):slots.getText();
        String k=keep==null?Integer.toString(initial.keep()):keep.getText();
        String s=stock==null?(initial.stock()<0?"":Integer.toString(initial.stock())):stock.getText();
        String l=limit==null?Integer.toString(initial.limit()):limit.getText();
        x=(width-290)/2;y=(height-212)/2;
        sides=button(0,134,25,144,"");
        division=button(1,134,70,144,"");
        slots=field(11,48,96,a);slots.setVisible(kind==RouteFilter.ITEM||kind==RouteFilter.GAS);
        division.visible=kind==RouteFilter.ITEM;
        keep=field(12,93,10,k); stock=field(13,115,10,s);limit=field(14,137,10,l);
        button(2,12,183,99,tr("cancel"));
        button(3,179,183,99,tr("done"));
        captions();
    }

    private void captions(){
        sides.displayString=face<0?tr("default_face"):I18n.format("omni."+EnumFacing.byIndex(face).getName());
        division.displayString=tr(split?"split_slots":"ordered_slots");
    }

    private int parse(GuiTextField f,int blank){String s=f.getText().strip();return s.isEmpty()?blank:Integer.parseInt(s);}

    @Override protected void actionPerformed(GuiButton b){
        switch(b.id){
            case 0 -> face=face==5?-1:face+1;
            case 1 -> split=!split;
            case 2 -> mc.displayGuiScreen(parent);
            case 3 -> {
                try{
                    String raw=slots.getText().strip();
                    int[] ids=raw.isEmpty()?new int[0]:java.util.Arrays.stream(raw.split(",",-1))
                        .map(String::strip).mapToInt(Integer::parseInt).toArray();
                    RouteFilter.Target target=new RouteFilter.Target(face,ids,parse(keep,0),parse(stock,-1),parse(limit,0),
                            split&&ids.length>0);
                    apply.accept(target.write());
                    mc.displayGuiScreen(parent);
                }catch(RuntimeException invalid){error=true;}
            }
            default -> {}
        }
        captions();
    }

    @Override public void drawScreen(int mx,int my,float delta){
        drawDefaultBackground();OreSkin.background("delivery",x,y,290,212);
        drawString(fontRenderer,tr("delivery"),x+12,y+8,0xff86d562);
        line("recv_face",30);
        if(slots.getVisible())line(kind==RouteFilter.GAS?"gas_tanks":"slot_numbers",53);
        if(division.visible)line("distribution",75);
        line("keep_stock",98);line("max_stock",120);line("move_limit",142);
        for(GuiTextField f:fields()) f.drawTextBox();
        String help=tr(error?"bad_target":kind==RouteFilter.ITEM?"target_help":kind==RouteFilter.GAS?"gas_help":"stock_help");
        drawString(fontRenderer,fontRenderer.trimStringToWidth(help,266),x+12,y+163,error?0xffff925b:0xffd0c5c0);
        super.drawScreen(mx,my,delta);
        if(mx>=x+12&&mx<x+280&&my>=y+160&&my<y+176)drawHoveringText(fontRenderer.listFormattedStringToWidth(help,232),mx,my);
    }

    private void line(String key,int row){drawString(fontRenderer,fontRenderer.trimStringToWidth(tr(key),118),x+12,y+row,0xffd0c5c0);}
    private java.util.List<GuiTextField> fields(){return java.util.List.of(slots,keep,stock,limit);}
    @Override protected void mouseClicked(int mx,int my,int key)throws IOException{
        for(GuiTextField f:fields())if(f.getVisible())f.mouseClicked(mx,my,key);super.mouseClicked(mx,my,key);
    }
    @Override protected void keyTyped(char c,int key)throws IOException{
        if(key==1){mc.displayGuiScreen(parent);return;}
        for(GuiTextField f:fields())if(f.getVisible()&&f.textboxKeyTyped(c,key)){error=false;return;}
        super.keyTyped(c,key);
    }
    @Override public void updateScreen(){for(GuiTextField f:fields())f.updateCursorCounter();}
    @Override public boolean doesGuiPauseGame(){return false;}
}
