package dev.jiuqian.omni;

import java.io.IOException;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.*;

@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(value=Side.CLIENT,modid=Omni.ID)
public final class ConsoleDashboard extends GuiScreen {
    private static final int GL_LINES=1, KEY_RETURN=28, KEY_NUMPAD_ENTER=156;
    private static final int W=312,H=236,TEAL=0x8ce8df, TEXT=0xd1e1e5,MUTE=0xa6bac5, COPPER=0xf1ae78;
    private static World marksWorld;
    private static List<ConsoleControl.Mark> marks=List.of();
    private static boolean drawFlow;
    private static long expiry;
    private ConsoleControl.View model;
    private GuiTextField search,value;
    private UUID selected=ConsoleControl.NONE;
    private UUID from=ConsoleControl.NONE,to=ConsoleControl.NONE;
    private int x,y;
    private int focused=-1;
    private String pendingValue="";
    private String pendingSearch="";

    private ConsoleDashboard(ConsoleControl.View model){this.model=model;}
    static void open(ConsoleControl.View update){
        var mc=Minecraft.getMinecraft();
        mc.addScheduledTask(()->{
            if(mc.player==null)return;
            if(update.initial){
                mc.displayGuiScreen(new ConsoleDashboard(update));
            } else if(mc.currentScreen instanceof ConsoleDashboard screen && screen.model.token==update.token){
                screen.receive(update);
            }
        });
    }
    private void receive(ConsoleControl.View v){
        var mc=Minecraft.getMinecraft();
        if(v.marksChanged){
            marks=v.marks;drawFlow=v.flow;marksWorld=marks.isEmpty()?null:mc.world;
            expiry=System.nanoTime()+12_000_000_000L;
        }
        if(!v.code.isEmpty()){
            setClipboardString(v.code);
            mc.player.sendStatusMessage(new net.minecraft.util.text.TextComponentTranslation("omni.console.copied"),true);
        }
        boolean different=!model.net.equals(v.net);
        if(model.tab!=v.tab||model.page!=v.page||model.lane!=v.lane||model.role!=v.role||!model.search.equals(v.search)){from=ConsoleControl.NONE;to=ConsoleControl.NONE;}
        if(different){selected=ConsoleControl.NONE;from=selected;to=selected;pendingValue="";}
        else pendingValue=value==null?"":value.getText();
        pendingSearch=v.search;model=v;focused=-1;initGui();
    }
    private static String tr(String key,Object... args){return I18n.format("omni.console."+key,args);}
    private void b(int id,int u,int v,int w,String text,boolean enabled){
        GuiButton button=new NodeButton(id,x+u,y+v,w,16,text);
        button.enabled=enabled;buttonList.add(button);
    }
    private GuiTextField field(int id,int u,int v,int w,int max,String text){
        var f=new GuiTextField(id,fontRenderer,x+u,y+v,w,15);
        f.setMaxStringLength(max);f.setText(text);
        f.setTextColor(0xdbe9eb);return f;
    }
    private boolean chosen(){return !ConsoleControl.NONE.equals(selected);}
    private boolean edge(){return !ConsoleControl.NONE.equals(from)&&!ConsoleControl.NONE.equals(to);}
    private boolean hasNetwork(){return !ConsoleControl.NONE.equals(model.net);}
    @Override public void initGui(){
        x=(width-W)/2;y=(height-H)/2;
        buttonList.clear();
        for(int i=0;i<=ConsoleControl.LAST_TAB;i++)
            b(i,8+i*49,20,48,tr("tab"+i),i!=model.tab&&(i==0||hasNetwork()));
        search=field(90,9,42,138,56,pendingSearch.isEmpty()?model.search:pendingSearch);
        b(30,151,42,55,tr("search"),true);
        boolean filters=model.tab==1||model.tab==2||model.tab==3;
        if(filters){
            b(31,210,42,45,model.lane==9?tr("allLanes"):"CH "+(model.lane+1),true);
            b(32,257,42,46,tr("role"+model.role),true);
        }
        if(model.tab==2){
            b(33,161,59,54,new String[]{"30 s","60 s","120 s"}[model.window],true);
            b(34,218,59,85,tr("medium"+model.medium),true);
        }
        int yPage=172;
        b(11,9,yPage,28,"<",model.page>0);b(12,41,yPage,28,">",model.more);
        b(13,74,yPage,64,tr("refresh"),true);
        b(39,207,yPage,96,tr("clearVisual"),true);
        int actions=191;
        if(model.tab==0)b(21,9,actions,95,tr("create"),true);
        if(model.tab==1){
            b(25,9,actions,57,tr("edit"),chosen());b(26,68,actions,57,tr("label"),chosen());
            b(27,127,actions,57,tr("focus"),chosen());b(29,186,actions,57,tr("batch"),chosen());
            b(40,245,actions,58,tr("locateGroup"),chosen());
        }
        if(model.tab==2)b(27,9,actions,73,tr("focus"),chosen());
        if(model.tab==3){
            b(27,9,actions,110,tr("focus"),chosen());
            b(41,123,actions,100,tr("flow"),edge());
        }
        if(model.tab==4&&model.owns){
            b(22,9,actions,70,tr("rename"),true);b(23,83,actions,70,tr("invite"),true);
            b(24,157,actions,70,tr("remove"),true);b(28,231,actions,72,tr("lane"),true);
        }
        if(model.tab==5){
            b(43,9,actions,60,tr("capture"),chosen()); b(44,71,actions,57,tr("presetApply"),chosen());
            b(45,130,actions,57,tr("presetGroup"),chosen());b(46,189,actions,55,tr("bind"),chosen());
            b(47,246,actions,57,tr("unbind"),chosen());
            b(48,164,211,32,tr("export"),true);b(49,198,211,32,tr("import"),true);
            b(50,232,211,32,tr("erase"),true);
        }
        int valueWidth=model.tab==5?150:238;
        value=field(91,9,211,valueWidth,64,pendingValue);
        b(99,model.tab==5?266:250,211,model.tab==5?37:53,tr("close"),true);
    }

    @Override protected void actionPerformed(GuiButton button){
        int id=button.id;if(id==99){mc.displayGuiScreen(null);return;}
        var q=query();
        if(id<=ConsoleControl.LAST_TAB){
            q.tab=id;q.page=0;q.search="";q.lane=9;q.role=0;
            if(id==0)q.net=ConsoleControl.NONE;
        } else switch(id){
            case 11 -> q.page=Math.max(0,q.page-1);
            case 12 -> {if(model.more)q.page++;}
            case 13 -> {}
            case 30 -> {q.search=search.getText();q.page=0;}
            case 31 -> {q.lane=(q.lane+1)%10;q.page=0;}
            case 32 -> {q.role=(q.role+1)%3;q.page=0;}
            case 33 -> {q.window=(q.window+1)%3;q.page=0;}
            case 34 -> {q.medium=(q.medium+1)%4;q.page=0;}
            case 39 -> q.op=12;
            case 40 -> q.op=10;
            case 41 -> {q.op=11;q.node=from;q.other=to;}
            case 43,44,45,46,47,48,49,50 -> {
                q.op=id-30;
                if(id==50){
                    if(q.value.isBlank())return;
                    mc.displayGuiScreen(new GuiYesNo((yes,unused)->{
                        mc.displayGuiScreen(this);
                        if(yes)ConsoleControl.send(q);
                    },tr("confirmErase",q.value),tr("confirmEraseHint"),1));
                    return;
                }
                if(id==49){
                    q.code=getClipboardString().strip();
                    if(!q.code.startsWith("OMNI-P1.")||q.code.length()>ConsolePresets.CODE_LIMIT){
                        mc.player.sendStatusMessage(new net.minecraft.util.text.TextComponentTranslation("omni.console.badImport"),true);
                        return;
                    }
                }
            }
            default -> {if(id>=21&&id<=29)q.op=id-20;else return;}
        }
        ConsoleControl.send(q);
    }
    private ConsoleControl.Query query(){
        var q=new ConsoleControl.Query();
        q.token=model.token;q.tab=model.tab;q.page=model.page;q.net=model.net;q.node=selected;
        q.window=model.window;q.medium=model.medium;q.lane=model.lane;q.role=model.role;
        q.value=value==null?"":value.getText();q.search=model.search;
        return q;
    }
    @Override protected void mouseClicked(int mx,int my,int click)throws IOException{
        if(click==0&&mx>=x+9&&mx<x+303&&my>=y+78&&my<y+170){
            int i=(my-y-78)/13;
            if(i<model.rows.size()){
                var r=model.rows.get(i);focused=i;
                if(model.tab==0){
                    var q=query();q.net=r.id();q.tab=1;q.page=0;q.search="";ConsoleControl.send(q);return;
                }
                if(model.tab==4){
                    if(!r.id().equals(ConsoleControl.NONE))value.setText(r.id().toString());
                    else {int sep=r.label().indexOf(':');if(sep>0)value.setText(r.label().substring(0,sep)+":");}
                } else if(model.tab==5&&!r.key().isEmpty())value.setText(r.key());
                else if(model.tab==3){
                    from=r.id();to=r.other();selected=mx<x+155?from:to;
                } else selected=r.id();
                pendingValue=value.getText();pendingSearch=search.getText();
                initGui();
            }
        }
        search.mouseClicked(mx,my,click);value.mouseClicked(mx,my,click);
        super.mouseClicked(mx,my,click);
    }
    @Override protected void keyTyped(char c,int k)throws IOException{
        if(search.isFocused()&&(k==KEY_RETURN||k==KEY_NUMPAD_ENTER)){
            var q=query();q.search=search.getText();q.page=0;ConsoleControl.send(q);return;
        }
        if(!search.textboxKeyTyped(c,k)&&!value.textboxKeyTyped(c,k))super.keyTyped(c,k);
    }
    @Override public void updateScreen(){search.updateCursorCounter();value.updateCursorCounter();}
    @Override public boolean doesGuiPauseGame(){return false;}
    private void label(String text,int a,int b,int color,int max){
        drawString(fontRenderer,fontRenderer.trimStringToWidth(text,max),x+a,y+b,color);
    }
    @Override public void drawScreen(int mx,int my,float partial){
        drawDefaultBackground();
        drawRect(x,y,x+W,y+H,0xf6111e29);drawRect(x,y,x+W,y+2,0xff5fe4dc);
        label(tr("title",model.title),8,7,TEAL,296);
        if(model.tab==2)label(tr("windowHint"),9,62,MUTE,147);
        else if(model.tab==3)label(tr("hint3"),9,62,MUTE,287);
        else if(model.tab==5)label(tr("presetHint"),9,62,MUTE,287);
        else if(model.tab==1&&chosen())label(tr("selected",selected.toString()),9,62,MUTE,286);
        else label(tr("hint"+model.tab),9,62,MUTE,286);
        List<String> hover=null;
        for(int i=0;i<model.rows.size();i++){
            var r=model.rows.get(i);int row=78+13*i;
            boolean pick=i==focused||!r.id().equals(ConsoleControl.NONE)&&r.id().equals(selected)&&model.tab!=3;
            drawRect(x+9,y+row,x+303,y+row+12,pick?0xff315460:0xff192b38);
            if(model.tab==3){
                label(r.label(),13,row+2,pick&&selected.equals(r.id())?TEAL:TEXT,122);
                arrow(x+146,y+row+6,0xff70cfbd);
                label(r.dest(),161,row+2,pick&&selected.equals(r.other())?TEAL:TEXT,103);
                label(r.detail(),270,row+2,COPPER,31);
            } else if(model.tab==2){
                String unit=switch(model.medium){case 0->I18n.format("omni.ext.items");case 2->"RF";default->"mB";};
                String amount=r.detail()+" "+unit;
                String state=tr("status."+r.key());
                boolean held=!"0".equals(r.dest());
                label(r.label(),13,row+2,TEXT,103);
                label(amount,119,row+2,TEAL,94);
                label(state,217,row+2,held||"fault".equals(r.key())?COPPER:MUTE,83);
                if(mx>=x+9&&mx<x+303&&my>=y+row&&my<y+row+12){
                    hover=List.of(r.label(),amount,tr("held",r.dest(),unit),state);
                }
            } else if(model.tab==0||model.tab==4)
                label(r.label()+(r.detail().isEmpty()?"":"  "+r.detail()),13,row+2,TEXT,285);
            else {
                String lead=model.tab==5&&!r.key().isEmpty()?"P  ":"";
                label(lead+r.label(),13,row+2,lead.isEmpty()?TEXT:TEAL,112);
                label(r.detail(),129,row+2,MUTE,170);
            }
        }
        label((model.page+1)+(model.more?" +":""),146,176,TEXT,59);
        search.drawTextBox();value.drawTextBox();
        super.drawScreen(mx,my,partial);
        if(hover!=null)drawHoveringText(hover,mx,my);
    }
    private void arrow(int a,int b,int color){
        drawRect(a-6,b,a+6,b+1,color);
        for(int i=0;i<4;i++){
            drawRect(a+5-i,b-i,a+6-i,b-i+1,color);
            drawRect(a+5-i,b+i,a+6-i,b+i+1,color);
        }
    }
    @SubscribeEvent public static void render(RenderWorldLastEvent event){
        var mc=Minecraft.getMinecraft();
        if(marks.isEmpty())return;
        if(mc.player==null||mc.world!=marksWorld||System.nanoTime()>expiry){
            marks=List.of();marksWorld=null;return;
        }
        var view=mc.getRenderViewEntity();if(view==null)return;
        float partial=event.getPartialTicks();
        double cx=view.lastTickPosX+(view.posX-view.lastTickPosX)*partial;
        double cy=view.lastTickPosY+(view.posY-view.lastTickPosY)*partial;
        double cz=view.lastTickPosZ+(view.posZ-view.lastTickPosZ)*partial;
        GlStateManager.pushMatrix();
        try{
            GlStateManager.disableTexture2D();GlStateManager.disableDepth();
            var rendered=new ArrayList<Vec3d>();
            for(var m:marks){
                if(m.dimension()!=mc.player.dimension)continue;
                var p=BlockPos.fromLong(m.pos());
                if(p.distanceSq(cx,cy,cz)>4096*4)continue;
                var facing=net.minecraft.util.EnumFacing.byIndex(m.face());
                double ox=facing.getXOffset(),oy=facing.getYOffset(),oz=facing.getZOffset();
                Vec3d point=new Vec3d(p.getX()+.5+.75*ox-cx,p.getY()+.5+.75*oy-cy,p.getZ()+.5+.75*oz-cz);
                rendered.add(point);
                double ax=ox==0?.29:.11,ay=oy==0?.29:.11,az=oz==0?.29:.11;
                RenderGlobal.drawSelectionBoundingBox(new AxisAlignedBB(
                    point.x-ax,point.y-ay,point.z-az,point.x+ax,point.y+ay,point.z+az),
                    m.style()==1?1f:.36f,m.style()==1?.62f:1f,.84f,1f);
            }
            if(drawFlow&&rendered.size()==2&&!rendered.get(0).equals(rendered.get(1)))
                flow(rendered.get(0),rendered.get(1),0x78f4d3);
        } finally {GlStateManager.enableDepth();GlStateManager.enableTexture2D();GlStateManager.popMatrix();}
    }
    static void flow(Vec3d from,Vec3d to,int color){
        Vec3d dir=to.subtract(from).normalize();
        Vec3d across=dir.crossProduct(new Vec3d(0,1,0)).normalize();
        if(across.x*across.x+across.y*across.y+across.z*across.z<.01)across=new Vec3d(1,0,0);
        double length=Math.min(.38,from.distanceTo(to)*.22);
        Vec3d tip=from.add(to.subtract(from).scale(.65));
        Vec3d tickA=tip.subtract(dir.scale(length)).add(across.scale(length*.42));
        Vec3d tickB=tip.subtract(dir.scale(length)).subtract(across.scale(length*.42));
        Tessellator t=Tessellator.getInstance();BufferBuilder v=t.getBuffer();
        v.begin(GL_LINES,DefaultVertexFormats.POSITION_COLOR);
        vertex(v,from,color);vertex(v,to,color);
        vertex(v,tickA,color);vertex(v,tip,color);vertex(v,tickB,color);vertex(v,tip,color);
        t.draw();
    }
    private static void vertex(BufferBuilder v,Vec3d p,int color){
        v.pos(p.x,p.y,p.z).color(color>>16&255,color>>8&255,color&255,255).endVertex();
    }
}
