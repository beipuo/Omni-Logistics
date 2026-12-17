package dev.jiuqian.omni;

import java.io.IOException;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fml.relauncher.*;

@SideOnly(Side.CLIENT)
public final class MatrixPanel extends GuiScreen {
    private final MatrixEdit.View model;
    private NBTTagCompound data;
    private int x,y,page;
    private String label, proposedName="";
    private GuiTextField field,delay,rate,batch,priority;
    private String warning="";

    static void open(MatrixEdit.View view) {
        Minecraft mc=Minecraft.getMinecraft();
        mc.addScheduledTask(() -> { if (mc.player != null) mc.displayGuiScreen(new MatrixPanel(view)); });
    }

    private MatrixPanel(MatrixEdit.View view) {
        model=view;
        label=view.label;
        data=GhostData.decode(view.config);
    }

    private String tr(String key,Object... args) {return I18n.format("omni.matrix."+key,args);}
    private void add(int id,int col,int row,int w,String text,boolean enabled) {
        GuiButton b=new GuiButton(id,x+col,y+row,w,18,fontRenderer.trimStringToWidth(text,w-6));
        b.enabled=enabled;
        buttonList.add(b);
    }

    private GuiTextField text(int id,int col,int row,int w,int max,String value) {
        GuiTextField t=new GuiTextField(id,fontRenderer,x+col,y+row,w,15);
        t.setMaxStringLength(max);
        t.setText(value);
        return t;
    }

    private void redraw() {buttonList.clear(); drawControls();}
    @Override public void initGui() {
        x=(width-224)/2; y=(height-196)/2;
        drawControls();
    }

    private void drawControls() {
        field=delay=rate=batch=priority=null;
        boolean active=!model.lock;
        add(51,12,165,50,tr("close"),true);
        add(52,164,165,48,tr("save"),active && page < 2);
        if (page==0) {
            for(int i=0;i<9;i++) add(100+i,12+i*22,25,21,i==model.lane ? "["+i+"]" : ""+i,i!=model.lane);
            add(0,12,46,152,MatrixEdit.name(model),!model.allLock);
            add(53,166,46,46,tr("new"),!model.allLock);
            add(1,12,67,48,tr(data.getBoolean("On")?"on":"off"),active);
            add(2,63,67,48,tr(data.getBoolean("Send")?"send":"receive"),active);
            add(3,114,67,48,I18n.format("omni."+EnumFacing.byIndex(data.getInteger("Face")).getName()),active);
            add(4,165,67,47,tr(data.getBoolean("Across")?"xdim":"local"),active && model.dim);
            for(int i=0;i<4;i++) add(10+i,12+i*51,88,47,tr("m"+i)+((data.getInteger("Media")&(1<<i))!=0?"+":"−"),active);
            add(20,12,109,64,tr("filters"),active);
            add(21,79,109,64,tr("routing"),active);
            add(22,146,109,66,tr("upgrades"),true);
            field=text(30,13,132,198,32,label);
            add(23,66,165,93,tr("tools"),true);
        } else if(page==1) {
            add(30,12,27,98,tr("d"+data.getInteger("Mode")),active);
            add(31,114,27,98,tr("r"+data.getInteger("Signal")),active);
            delay=text(41,117,53,95,4,""+data.getInteger("Delay"));
            rate=text(42,117,73,95,5,""+data.getInteger("Amount"));
            batch=text(43,117,93,95,5,""+data.getInteger("Batch"));
            priority=text(44,117,113,95,3,""+data.getInteger("Priority"));
            add(32,12,137,98,"AE Item "+((data.getInteger("Native")&1)!=0?"+":"−"),
                    active && model.nativeModule && (data.getInteger("Media")&1)!=0);
            add(33,114,137,98,"AE Fluid "+((data.getInteger("Native")&2)!=0?"+":"−"),
                    active && model.nativeModule && (data.getInteger("Media")&2)!=0);
        } else if(page==2) {
            for(int i=0;i<6;i++) {
                boolean installed=i<4 ? i<model.chips : i==4 ? model.dim : model.nativeModule;
                add(60+i,12+i%2*102,42+i/2*23,98,
                        tr(i<4?"chip":i==4?"dimchip":"aechip",i+1)+" "+(installed?"−":"+"),
                        !model.allLock && !(i==3 && model.eternal) && (i>=4 || i==model.chips || i==model.chips-1));
            }
            add(66,12,112,200,tr("eternal")+(model.eternal?" −":" +"),!model.allLock && model.chips<4);
        } else if(page==3) {
            add(74,12,28,200,tr("copy"),true);
            add(75,12,50,200,tr("paste"),!model.allLock);
            add(76,12,72,200,tr("batchpaste"),!model.allLock && !label.isEmpty());
            add(77,12,94,200,tr("batchyes"),!model.allLock && !label.isEmpty() && "batch".equals(warning));
            add(79,12,116,200,tr("bridge"),!model.lock);
        } else if(page==5) {
            add(80,12,42,200,MatrixEdit.name(model,model.bridge),!model.lock);
            add(81,12,64,200,tr("target_lane",model.bridgeLane),!model.lock);
            add(82,12,86,98,tr("bridge_apply"),!model.lock && model.bridge.getMostSignificantBits()!=0);
            add(83,114,86,98,tr("bridge_clear"),!model.lock);
        } else {
            field=text(31,13,52,198,40,proposedName);
            add(78,12,78,200,tr("create"),!model.allLock);
        }
    }

    private boolean keepFields() {
        if(page==0 && field!=null) label=field.getText();
        if(page==4 && field!=null) proposedName=field.getText();
        if(page==1) {
            try {
                int d=Integer.parseInt(delay.getText()),a=Integer.parseInt(rate.getText()),
                    b=Integer.parseInt(batch.getText()),p=Integer.parseInt(priority.getText());
                if(d<1||d>1200||a<0||a>16000||b<0||b>16000||p<-32||p>32) return false;
                data.setInteger("Delay",d); data.setInteger("Amount",a);
                data.setInteger("Batch",b); data.setInteger("Priority",p);
            } catch(NumberFormatException e) {return false;}
        }
        return true;
    }

    private void request(int op,int arg,String text) {
        MatrixEdit.Command c=new MatrixEdit.Command();
        c.ticket=model.ticket; c.op=op; c.arg=arg; c.network=op==7?model.bridge:model.net; c.label=text;
        if(op==0) c.config=GhostData.encode(data);
        Omni.wire.sendToServer(c);
        if (op==0) mc.displayGuiScreen(null);
    }

    private void flip(String name) { data.setBoolean(name,!data.getBoolean(name)); }

    @Override protected void actionPerformed(GuiButton button) {
        int id=button.id;
        if (id==51 && page==0) {mc.displayGuiScreen(null);return;}
        if(!keepFields()) {warning="bad_number";return;}
        warning="";
        if(id>=100) {request(1,id-100,"");return;}
        if(id>=60&&id<=66) {
            int slot=id-60;
            boolean installed=slot<4?slot<model.chips:slot==4?model.dim:slot==5?model.nativeModule:model.eternal;
            request(3,slot|(installed?8:0),"");return;
        }
        if(id>=10&&id<=13) {
            int mask=data.getInteger("Media")^(1<<(id-10));
            data.setInteger("Media",mask);
            data.setInteger("Native",data.getInteger("Native")&mask);
        } else switch(id) {
            case 0 -> MatrixEdit.next(model);
            case 1 -> flip("On");
            case 2 -> flip("Send");
            case 3 -> data.setInteger("Face",(data.getInteger("Face")+1)%6);
            case 4 -> flip("Across");
            case 20 -> {mc.displayGuiScreen(new ChannelFilters(this,data.getCompoundTag("Filter"),draft -> data.setTag("Filter",draft)));return;}
            case 21 -> page=1;
            case 22 -> page=2;
            case 23 -> page=3;
            case 30 -> data.setInteger("Mode",(data.getInteger("Mode")+1)%5);
            case 31 -> data.setInteger("Signal",(data.getInteger("Signal")+1)%3);
            case 32 -> data.setInteger("Native",data.getInteger("Native")^1);
            case 33 -> data.setInteger("Native",data.getInteger("Native")^2);
            case 51 -> page=0;
            case 52 -> {
                try {request(0,0,label);} catch(RuntimeException oversized) {warning="too_large";}
                return;
            }
            case 53 -> page=4;
            case 74 -> {request(4,0,"");return;}
            case 75 -> {request(5,0,"");return;}
            case 76 -> warning="batch";
            case 77 -> {request(6,0,"");return;}
            case 78 -> {request(2,0,proposedName);return;}
            case 79 -> page=5;
            case 80 -> model.bridge=MatrixEdit.next(model,model.bridge);
            case 81 -> model.bridgeLane=(model.bridgeLane+1)%9;
            case 82 -> {request(7,model.bridgeLane,"");return;}
            case 83 -> {request(8,0,"");return;}
        }
        redraw();
    }

    private List<GuiTextField> fields() {
        if(field!=null) return List.of(field);
        if(delay!=null) return List.of(delay,rate,batch,priority);
        return List.of();
    }

    @Override public void drawScreen(int mx,int my,float partial) {
        drawDefaultBackground();
        GlStateManager.color(1,1,1,1);
        mc.getTextureManager().bindTexture(Omni.id("textures/gui/relay.png"));
        drawTexturedModalRect(x,y,0,0,224,196);
        drawString(fontRenderer,tr("header",model.lane,model.laneName),x+12,y+10,0x5fe4dc);
        if(page==1) {
            String[] keys={"delay","rate","batch","priority"};
            for(int i=0;i<4;i++) drawString(fontRenderer,tr(keys[i]),x+12,y+56+i*20,0xddedf0);
        }
        if(page==4) drawString(fontRenderer,tr("unique"),x+12,y+34,0xddedf0);
        String status=!warning.isEmpty()?tr(warning):model.lock?tr("locked"):
                page==0?tr("label"):page==2?tr("chip_inventory"):page==3?tr("copy_scope"):page==5?tr("bridge_scope"):"";
        drawString(fontRenderer,fontRenderer.trimStringToWidth(status,200),x+12,y+153,0xddedf0);
        for(GuiTextField t:fields()) t.drawTextBox();
        super.drawScreen(mx,my,partial);
    }

    @Override public void updateScreen() { for(GuiTextField t:fields()) t.updateCursorCounter(); }
    @Override public boolean doesGuiPauseGame(){return false;}
    @Override protected void mouseClicked(int mx,int my,int b) throws IOException {
        for(GuiTextField t:fields()) t.mouseClicked(mx,my,b);
        super.mouseClicked(mx,my,b);
    }
    @Override protected void keyTyped(char c,int k) throws IOException {
        for(GuiTextField t:fields()) if(t.textboxKeyTyped(c,k)) return;
        super.keyTyped(c,k);
    }
}
