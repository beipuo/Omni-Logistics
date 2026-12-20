package dev.jiuqian.omni;

import java.awt.Rectangle;
import java.io.IOException;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.relauncher.*;
import static dev.jiuqian.omni.NodeButton.*;

/** One acknowledged server snapshot and one local channel draft, including all child editors. */
@SideOnly(Side.CLIENT)
public final class MatrixPanel extends GuiScreen {
    private static final int W=312,H=232,HOME_WIDTH=304,HOME_HEIGHT=268;
    private int panelHeight,inventoryY,rowStep;
    private int row(int index){return 66+index*rowStep;}
    private boolean shortScreen(){return panelHeight<HOME_HEIGHT;}
    private int panelWidth(){return page==Page.HOME?HOME_WIDTH:W;}
    private static final int TEXT=0xfffcf5f1,MUTED=0xffd0c5c0;
    private enum Page { HOME, TITLE, TOOLS, PASTE, DIMENSION, NETWORK, BRIDGE, LIMITS, DIRTY, CONFIRM }
    private Page page=Page.HOME,previous=Page.HOME;
    private MatrixEdit.View model;
    private NBTTagCompound initial,data;
    private UUID network,bridge;
    private int bridgeLane,x,y;
    private String label,newName="",delay,priority,warning="";
    private final String[] amount=new String[4],batch=new String[4];
    private final List<GuiTextField> fields=new ArrayList<>();
    private final ItemStack[] ghosts=new ItemStack[RouteFilter.SIZE];
    private final Rectangle[] slots=new Rectangle[36],targets=new Rectangle[RouteFilter.SIZE];
    private Rectangle socket;
    private ItemStack installed=ItemStack.EMPTY;
    private int picked=-1;
    private Upgrade pickedTier=Upgrade.BASE;
    private boolean drag;
    private long waitingSince;
    private boolean hidden,waiting;
    private record Action(int op,int arg,String text,Page result){}
    private Action deferred,pending;
    private static final Action CLOSE=new Action(-1,0,"",Page.HOME);

    static void open(MatrixEdit.View view){
        var mc=Minecraft.getMinecraft();
        mc.addScheduledTask(()->{
            if(mc.player==null)return;
            var current=mc.currentScreen;
            if(view.scan){
                if(current instanceof FilterScan scan)scan.receive(view.ticket,GhostData.decode(view.config));
            }else if(view.pattern){
                if(current instanceof RecipeEditor editor)editor.replace(view.ticket,GhostData.decode(view.config));
            }else if(view.rejected){
                if(current instanceof MatrixPanel p&&p.model.ticket==view.ticket){
                    p.waiting=false;p.pending=p.deferred=null;p.warning=I18n.format("omni.rejected");p.redraw();
                }
            }else if(view.previous!=0){
                if(current instanceof MatrixPanel p&&p.waiting&&p.model.ticket==view.previous)p.acknowledge(view);
            }else mc.displayGuiScreen(new MatrixPanel(view));
        });
    }

    private MatrixPanel(MatrixEdit.View view){
        adopt(view);
        if(view.copyMode)page=Page.PASTE;
    }

    private void adopt(MatrixEdit.View view){
        model=view;
        installed=view.tier.stack();picked=-1;drag=false;
        network=view.net;label=view.label;hidden=view.hidden;
        bridge=view.bridge;bridgeLane=view.bridgeLane;
        initial=GhostData.decode(view.config);
        data=initial.copy();
        delay=""+data.getInteger("Delay");priority=""+data.getInteger("Priority");
        for(int i=0;i<4;i++){
            amount[i]=data.getString("Amount"+i);batch[i]=""+data.getInteger("Batch"+i);
        }
        refreshGhosts();
    }

    private static String tr(String key,Object... args){return I18n.format("omni.matrix."+key,args);}
    private static String side(int value){return I18n.format("omni."+EnumFacing.byIndex(value).getName());}
    private String channelName(int i){
        if(i==model.lane){
            String name=data.getString("Title");
            if(!name.isEmpty()||!initial.getString("Title").isEmpty())return name;
        }
        return network.equals(model.net)?model.names[i]:"";
    }
    private boolean sending(){return data.getBoolean("Send");}
    private boolean medium(int k){return (data.getInteger("Media")&(1<<k))!=0;}
    private static String networkName(MatrixEdit.View v,UUID id){
        return MatrixEdit.NONE.equals(id)?I18n.format("omni.ext.network_none"):MatrixEdit.name(v,id);
    }
    Rectangle panelArea(){return new Rectangle(x,y,panelWidth(),panelHeight);}
    Rectangle ghostArea(int i){return targets[i];}
    boolean acceptsGhosts(){return page==Page.HOME&&!model.lock&&!waiting;}

    private void refreshGhosts(){
        for(int i=0;i<ghosts.length;i++){
            var n=data.getCompoundTag("Filter").getCompoundTag("S"+i);
            ghosts[i]=!n.isEmpty()&&n.getByte("K")==RouteFilter.ITEM?RouteFilter.ghostItem(n):ItemStack.EMPTY;
        }
    }
    void acceptGhost(int slot,Object ingredient){
        if(!acceptsGhosts())return;
        try{
            var bank=data.getCompoundTag("Filter").copy();
            var sample=ingredient instanceof ItemStack stack?RouteFilter.itemGhost(stack):RouteFilter.fluidGhost((FluidStack)ingredient);
            if(bank.getCompoundTag("S"+slot).getBoolean("D"))sample.setBoolean("D",true);
            bank.setTag("S"+slot,sample);
            data.setTag("Filter",RouteFilter.read(bank).write());
            refreshGhosts();warning="";
        }catch(RuntimeException invalid){warning=I18n.format("omni.filters.invalid_ghost");}
    }

    private NodeButton add(int id,int u,int v,int w,int h,String title,boolean enabled){
        var b=new NodeButton(id,x+u,y+v,w,h,title);
        b.graphite=page==Page.HOME;b.enabled=enabled&&!waiting;buttonList.add(b);return b;
    }
    private void input(int id,int u,int v,int w,int max,String text,boolean enabled){
        int height=page==Page.HOME&&id!=0?rowStep:14;
        var f=new OreSkin.Field(id,fontRenderer,x+u,y+v,w,height);
        f.graphite=page==Page.HOME;
        f.setMaxStringLength(max);f.setText(text);
        f.setEnabled(enabled&&!waiting);f.setTextColor(TEXT);fields.add(f);
    }
    private void remember(){
        for(var f:fields){
            int id=f.getId();String s=f.getText();
            if(id==0)label=s;
            else if(id==1)delay=s;
            else if(id==2)priority=s;
            else if(id==3)newName=s;
            else if(id==4)data.setString("Title",s);
            else if(id>=10&&id<14)amount[id-10]=s;
            else if(id>=20&&id<24)batch[id-20]=s;
        }
    }
    @Override public void initGui(){
        remember();redraw();
    }
    private void redraw(){
        buttonList.clear();fields.clear();
        boolean home=page==Page.HOME;
        panelHeight=home?Math.min(HOME_HEIGHT,Math.max(240,height)):H;
        x=(width-panelWidth())/2;y=(height-panelHeight)/2;
        rowStep=shortScreen()?10:13;
        inventoryY=home?panelHeight-(shortScreen()?92:96):130;
        socket=new Rectangle(x+272,y+inventoryY-27,18,18);
        for(int i=0;i<targets.length;i++)targets[i]=new Rectangle(x+176+i*20,y+(shortScreen()?77:86),18,18);
        for(int i=0;i<slots.length;i++){
            int row=i<9?3:i/9-1;
            slots[i]=new Rectangle(x+(home?63:10)+20*(i%9),y+inventoryY+row*18+(row==3?3:0),19,17);
        }
        boolean edit=!model.lock;
        if(page==Page.HOME){
            add(5,9,5,60,15,tr(hidden?"hidden":"visible"),edit).mark(hidden?0:MINT).hint(tr("visibility_help"));
            add(0,72,5,160,15,networkName(model,network)+" ▾",!model.allLock);
            add(53,247,5,48,15,tr("new"),!model.allLock);
            for(int i=0;i<9;i++){
                boolean selected=i==model.lane;
                int bits=model.summary[i];
                boolean on=selected?data.getBoolean("On"):(bits&16)!=0;
                boolean send=selected?sending():(bits&32)!=0;
                var tab=add(100+i,9+32*i,23,30,15,"0"+(i+1),!selected||edit)
                        .mark(selected?AMBER:0).hint(tr("header",i+1,channelName(i))+" / "+tr(on?(send?"send":"receive"):"off")+(selected?"\n"+tr("rename_hint"):""));
                tab.dot=(bits&64)!=0?RED:on?(send?AMBER:MINT):0;
            }
            String title=channelName(model.lane);
            add(9,9,41,142,14,title.isEmpty()?tr("header",model.lane+1,""):title,edit).hint(tr("rename_hint"));
            input(0,176,41,118,32,label,edit);
            int h=rowStep;
            add(1,111,row(0)-h/2,46,h,tr(data.getBoolean("On")?"on":"off"),edit).mark(data.getBoolean("On")?MINT:0);
            add(2,111,row(1)-h/2,46,h,tr(sending()?"send":"receive"),edit).mark(sending()?AMBER:MINT).hint(tr("direction_help"));
            add(4,107,row(2)-h/2,50,h,side(data.getInteger("Face"))+" ▾",edit).hint(tr("face_help",side(model.outward)));
            mediumButton(0,42,28,"Item",edit);
            mediumButton(1,72,34,"Fluid",edit);
            mediumButton(3,108,26,"Gas",edit&&(Loader.isModLoaded("mekanism")||medium(3)));
            mediumButton(2,136,22,"RF",edit);
            if(sending())add(30,74,row(4)-h/2,83,h,tr("d"+data.getInteger("Mode"))+" ▾",edit);
            input(sending()?1:2,108,row(5)-h/2,38,3,sending()?delay:priority,edit);
            add(7,74,row(6)-h/2,83,h,tr("r"+data.getInteger("Signal"))+" ▾",edit);
            add(6,74,row(7)-h/2,83,h,tr(data.getBoolean("Across")?"dim_any":"dim_local")+" ▾",edit).hint(tr("dim_help"));
            boolean blacklist=data.getCompoundTag("Filter").getBoolean("Blacklist");
            add(24,222,59,72,14,tr(blacklist?"blacklist":"whitelist")+" ▾",edit)
                    .mark(blacklist?RED:MINT).hint(tr("blacklist_help"));
            add(20,248,shortScreen()?98:114,46,14,tr("ui.edit"),edit);
            add(21,9,inventoryY+1,47,20,tr("limits"),edit);
            add(35,9,inventoryY+26,47,20,tr("ui.recipe")+(data.getCompoundTag("Recipe").isEmpty()?"":" *"),edit&&sending());
            add(23,9,inventoryY+51,47,20,tr("tools"),true);
            boolean wrench=model.local&&mc.player.getHeldItemMainhand().getItem()==Omni.wrench;
            add(86,248,inventoryY+1,47,20,tr("ui.copy"),wrench).hint(tr("ui.wrench"));
            add(87,248,inventoryY+26,47,20,tr("ui.paste"),wrench&&model.hasTemplate&&!model.allLock).hint(tr("ui.wrench"));
            add(79,248,inventoryY+51,47,20,tr("ui.bridge"),edit&&sending());
            add(51,9,panelHeight-16,45,13,I18n.format("omni.cancel"),true);
            add(52,250,panelHeight-16,45,13,tr("save"),edit);
            return;
        }

        if(page==Page.DIRTY||page==Page.CONFIRM){
            add(90,13,144,86,20,tr("back"),true);
            if(page==Page.DIRTY){
                add(91,104,144,94,20,tr("discard"),true).mark(AMBER);
                add(92,203,144,96,20,tr("save_next"),true).mark(MINT);
            }else add(93,172,144,127,20,tr("confirm"),true).mark(AMBER);
            return;
        }
        add(51,10,205,70,18,tr("back"),true);
        switch(page){
            case TOOLS -> {
                add(79,14,45,283,19,tr("bridge"),!model.lock&&sending());
                add(84,14,70,283,19,tr("return_escrow"),model.recoverable);
            }
            case PASTE -> {
                add(75,14,70,139,19,tr("paste"),model.hasTemplate&&!model.allLock);
                add(76,158,70,139,19,tr("batchpaste")+" ("+model.groupSize+")",model.groupSize>0&&model.groupSize<=64&&!model.allLock);
                add(85,14,94,139,19,tr("chain")+" ("+model.chainSize+")",model.chainSize>0&&model.chainSize<=64&&!model.allLock);
                add(77,158,94,139,19,tr("clear_copy"),NodeTemplate.present(mc.player.getHeldItemMainhand()));
            }
            case DIMENSION -> {
                add(55,14,51,138,21,tr("dim_local"),edit).mark(!data.getBoolean("Across")?MINT:0);
                add(56,158,51,138,21,tr("dim_any"),edit).mark(data.getBoolean("Across")?MINT:0);
            }
            case TITLE -> {
                input(4,18,82,276,24,data.getString("Title"),true);
                fields.getFirst().setFocused(true);
                add(54,17,112,278,20,I18n.format("omni.filters.done"),true).mark(MINT);
            }
            case NETWORK -> {
                input(3,18,82,276,40,newName,true);
                add(78,17,112,278,20,tr("create"),!model.allLock).mark(MINT);
            }
            case BRIDGE -> {
                add(80,14,45,283,19,networkName(model,bridge),true);
                add(81,14,69,283,19,tr("target_lane",bridgeLane+1),true);
                add(82,14,105,139,19,tr("bridge_apply"),!MatrixEdit.NONE.equals(bridge));
                add(83,158,105,139,19,tr("bridge_clear"),!MatrixEdit.NONE.equals(model.bridge));
            }
            case LIMITS -> {
                for(int i=0;i<4;i++){
                    input(10+i,91,43+i*19,81,Policy.DIGITS,amount[i],edit&&sending());
                    input(20+i,178,43+i*19,60,10,batch[i],edit&&sending());
                    if(i<2)add(32+i,244,42+i*19,58,16,"ME "+tr((data.getInteger("Native")&(1<<i))!=0?"on":"off"),
                            edit&&medium(i)&&(Loader.isModLoaded("ae2")||(data.getInteger("Native")&(1<<i))!=0)).hint(tr("native_help"));
                }
                add(52,218,205,84,18,tr("save"),edit).mark(MINT);
            }
            default -> {}
        }
    }

    private void mediumButton(int kind,int left,int width,String name,boolean edit){
        add(10+kind,left,row(3)-rowStep/2,width,rowStep,name,edit)
                .mark(medium(kind)?AMBER:0).hint(tr("limit_hint",tr("m"+kind),model.tier.capacity(kind)));
    }
    private static int number(String raw,int min,int max){
        int n=Integer.parseInt(raw);
        if(n<min||n>max)throw new NumberFormatException();
        return n;
    }
    private boolean changed(){
        if(!label.equals(model.label)||!network.equals(model.net)||hidden!=model.hidden||!initial.equals(data)
                ||!delay.equals(""+initial.getInteger("Delay"))||!priority.equals(""+initial.getInteger("Priority")))return true;
        for(int i=0;i<4;i++)if(!amount[i].equals(initial.getString("Amount"+i))||!batch[i].equals(""+initial.getInteger("Batch"+i)))return true;
        return false;
    }

    private String problem(){
        if(data.getBoolean("On")&&data.getInteger("Media")==0)return tr("choose_medium");
        if(!NetworkBook.text(label,0,32)||!NetworkBook.text(data.getString("Title"),0,24))return tr("bad_label");
        if(!sending()&&!data.getCompoundTag("Recipe").isEmpty())return tr("recipe_sender");
        try{
            number(delay,model.tier.minDelay,Policy.MAX_DELAY);number(priority,-99,99);
            for(int i=0;i<4;i++){
                var cap=Policy.parse(amount[i]);
                int min=number(batch[i],0,Integer.MAX_VALUE);
                if(cap.compareTo(Policy.capacity(i,model.tier))>0)return tr("over_limit",tr("m"+i),model.tier.capacity(i));
                var effective=Policy.limit(i,model.tier,cap);
                if(min>Policy.slice(effective))return tr("batch_limit",tr("m"+i),effective);
            }
        }catch(NumberFormatException ex){return tr("bad_number",model.tier.minDelay);}
        return "";
    }

    private void apply(Action next){
        warning=problem();
        if(!warning.isEmpty()||model.lock)return;
        data.setInteger("Delay",Integer.parseInt(delay));data.setInteger("Priority",Integer.parseInt(priority));
        for(int i=0;i<4;i++){
            data.setString("Amount"+i,Policy.parse(amount[i]).toString());
            data.setInteger("Batch"+i,Integer.parseInt(batch[i]));
        }
        deferred=next;
        submit(new Action(0,hidden?1:0,label,Page.HOME));
    }
    private void request(int op,int arg,String text){
        var c=new MatrixEdit.Command();
        c.ticket=model.ticket;c.op=op;c.arg=arg;c.network=op==7?bridge:network;c.label=text;
        if(op==0)c.config=GhostData.encode(data);
        Omni.wire.sendToServer(c);
    }
    private void submit(Action action){
        if(action==CLOSE){mc.displayGuiScreen(null);return;}
        try{
            request(action.op,action.arg,action.text);
            pending=action;waiting=true;waitingSince=System.nanoTime();redraw();
        }catch(RuntimeException invalid){warning=tr("too_large");deferred=null;}
    }
    private void acknowledge(MatrixEdit.View reply){
        var action=pending;pending=null;waiting=false;
        UUID requestedBridge=bridge;
        int requestedLane=bridgeLane;
        adopt(reply);page=action.result;warning="";
        if(action.op==2)newName="";
        var next=deferred;deferred=null;
        if(next!=null){
            if(next.op==7){bridge=requestedBridge;bridgeLane=requestedLane;}
            perform(next);return;
        }
        redraw();
    }
    private void guard(Action action){
        if(changed()){
            previous=page;page=Page.DIRTY;deferred=action;redraw();
        }else perform(action);
    }
    private void perform(Action action){
        if(action.op==4||action.op==5||action.op==6||action.op==13||action.op==11||action.op==12||action.op==7||action.op==8){
            previous=page;page=Page.CONFIRM;deferred=action;redraw();
        }else submit(action);
    }
    private void back(){
        picked=-1;drag=false;
        if(page==Page.DIRTY||page==Page.CONFIRM){deferred=null;page=previous;}
        else if(page==Page.PASTE&&model.copyMode){mc.displayGuiScreen(null);return;}
        else if(page==Page.HOME){guard(CLOSE);return;}
        else page=page==Page.BRIDGE?Page.TOOLS:Page.HOME;
        redraw();
    }

    private void filters(int slot){
        mc.displayGuiScreen(new ChannelFilters(this,data.getCompoundTag("Filter"),bank->{
            data.setTag("Filter",bank);refreshGhosts();
        },model.ticket,data.getInteger("Face"),(face,offset)->request(9,face,Integer.toString(offset)),slot));
    }
    private void setRecipe(NBTTagCompound recipe){
        data.setTag("Recipe",recipe);
        data.setInteger("Media",data.getInteger("Media")|RecipeSpec.read(recipe).kinds());
    }
    private void flip(String key){data.setBoolean(key,!data.getBoolean(key));}
    private void cycle(String key,int size){data.setInteger(key,Math.floorMod(data.getInteger(key)+(isShiftKeyDown()?-1:1),size));}
    @Override protected void actionPerformed(GuiButton button){
        if(waiting)return;
        remember();warning="";
        int id=button.id;
        if(id==9||id==100+model.lane){page=Page.TITLE;redraw();return;}
        if(id>=100){guard(new Action(1,id-100,"",Page.HOME));return;}
        if(id>=10&&id<=13){
            int mask=data.getInteger("Media")^(1<<(id-10));
            if((RecipeSpec.read(data.getCompoundTag("Recipe")).kinds()&~mask)!=0){warning=tr("recipe_medium");return;}
            data.setInteger("Media",mask);data.setInteger("Native",data.getInteger("Native")&mask);
        }else switch(id){
            case 0,80 -> {
                mc.displayGuiScreen(new NetworkPicker(this,model.choices,id==0?network:bridge,id==0,
                        chosen->{if(id==0)network=chosen;else bridge=chosen;}));return;
            }
            case 1 -> flip("On");
            case 2 -> {
                if(sending()&&!data.getCompoundTag("Recipe").isEmpty()){warning=tr("recipe_sender");return;}
                flip("Send");
            }
            case 4 -> cycle("Face",6);
            case 5 -> hidden=!hidden;
            case 6 -> page=Page.DIMENSION;
            case 55,56 -> {data.setBoolean("Across",id==56);page=Page.HOME;}
            case 7 -> cycle("Signal",3);
            case 20 -> {filters(0);return;}
            case 21 -> page=Page.LIMITS;
            case 23 -> page=Page.TOOLS;
            case 24 -> {
                var bank=data.getCompoundTag("Filter");
                if(bank.getBoolean("Blacklist"))bank.removeTag("Blacklist");else bank.setBoolean("Blacklist",true);
                data.setTag("Filter",bank);
            }
            case 30 -> cycle("Mode",5);
            case 32,33 -> data.setInteger("Native",data.getInteger("Native")^(1<<(id-32)));
            case 35 -> {
                mc.displayGuiScreen(new RecipeEditor(this,data.getCompoundTag("Recipe"),this::setRecipe,
                        ()->request(10,0,""),model.ticket));return;
            }
            case 51,90 -> {back();return;}
            case 52 -> {apply(page==Page.LIMITS?null:CLOSE);return;}
            case 53 -> page=Page.NETWORK;
            case 54 -> page=Page.HOME;
            case 75,76,77,84,85 -> {
                int op=switch(id){case 77->12;case 84->11;case 85->13;default->id-70;};
                guard(new Action(op,0,"",op==11?Page.TOOLS:Page.PASTE));return;
            }
            case 78 -> {
                if(!NetworkBook.text(newName,1,40)){warning=tr("bad_label");return;}
                guard(new Action(2,0,newName,Page.HOME));return;
            }
            case 86 -> {guard(new Action(4,0,"",Page.HOME));return;}
            case 87 -> page=Page.PASTE;
            case 79 -> page=Page.BRIDGE;
            case 81 -> bridgeLane=Math.floorMod(bridgeLane+(isShiftKeyDown()?-1:1),9);
            case 82,83 -> {guard(new Action(id==82?7:8,bridgeLane,"",Page.TOOLS));return;}
            case 91,92,93 -> {
                var action=deferred;deferred=null;page=previous;
                if(id==92)apply(action);
                else if(id==91){
                    var chosen=bridge;int lane=bridgeLane;
                    adopt(model);bridge=chosen;bridgeLane=lane;
                    perform(action);
                }else submit(action);
                if(mc.currentScreen==this&&!waiting)redraw();
                return;
            }
        }
        redraw();
    }

    private boolean inventoryVisible(){return page==Page.HOME||page==Page.LIMITS;}
    private static String tierName(Upgrade tier){return tier==Upgrade.BASE?tr("base"):tier.stack().getDisplayName();}
    private boolean canInstall(){return page==Page.HOME&&model.local&&!model.allLock&&!waiting;}
    private Rectangle cardSlot(){return socket;}
    private Rectangle slotArea(int slot){return slots[slot];}
    private int inventoryHit(int mx,int my){
        if(inventoryVisible())for(int i=0;i<36;i++)if(slotArea(i).contains(mx,my))return i;
        return -1;
    }
    private ItemStack stack(int slot){return mc.player.inventory.getStackInSlot(slot);}
    private void placeCard(){
        if(!canInstall())return;
        int slot=picked;
        picked=-1;drag=false;
        if(slot<0||Upgrade.of(stack(slot))!=pickedTier||pickedTier==Upgrade.BASE)return;
        if(pickedTier!=model.tier)guard(new Action(3,slot,model.tier.id+"/"+pickedTier.id,Page.HOME));
    }
    private void selectFromInventory(int slot){
        var stack=stack(slot);
        Upgrade tier=Upgrade.of(stack);
        if(canInstall()&&tier!=Upgrade.BASE){
            if(picked==slot){picked=-1;drag=false;return;}
            picked=slot;pickedTier=tier;drag=true;
            if(isShiftKeyDown())placeCard();
        }else if(acceptsGhosts()&&!stack.isEmpty()){
            var bank=data.getCompoundTag("Filter");
            for(int i=0;i<RouteFilter.SIZE;i++)if(!bank.hasKey("S"+i)){
                acceptGhost(i,stack);return;
            }
            warning=tr("full_filters");
        }
    }
    @Override protected void mouseClicked(int mx,int my,int button)throws IOException{
        if(waiting)return;
        remember();
        for(var f:fields)f.mouseClicked(mx,my,button);
        if(canInstall()&&cardSlot().contains(mx,my)){
            if(button!=0&&button!=1)return;
            if(button==0&&picked>=0)placeCard();
            else if(picked>=0)picked=-1;
            else if(model.tier!=Upgrade.BASE)guard(new Action(3,255,model.tier.id,Page.HOME));
            return;
        }
        int slot=inventoryHit(mx,my);
        if(slot>=0){
            if(button==0)selectFromInventory(slot);else picked=-1;
            return;
        }
        if(picked>=0&&button==0&&acceptsGhosts()){
            for(int i=0;i<targets.length;i++)if(ghostArea(i).contains(mx,my)){
                acceptGhost(i,stack(picked));picked=-1;drag=false;return;
            }
        }
        picked=-1;drag=false;
        if(acceptsGhosts()){
            for(int i=0;i<RouteFilter.SIZE;i++)if(ghostArea(i).contains(mx,my)){
                if(button==0)filters(i);
                else if(button==1&&isShiftKeyDown()){data.getCompoundTag("Filter").removeTag("S"+i);refreshGhosts();}
                return;
            }
        }
        // Rebuilding a page mutates buttonList. Stop after one hit so Back cannot also trigger Cancel.
        if(button==0)for(var b:buttonList)if(b.mousePressed(mc,mx,my)){
            b.playPressSound(mc.getSoundHandler());
            actionPerformed(b);
            return;
        }
    }
    @Override protected void mouseReleased(int mx,int my,int button){
        if(drag&&button==0&&canInstall()&&cardSlot().contains(mx,my))placeCard();
        drag=false;
    }

    @Override protected void keyTyped(char c,int k)throws IOException{
        if(waiting){
            if(k==1&&System.nanoTime()-waitingSince>5_000_000_000L)mc.displayGuiScreen(null);
            return;
        }
        remember();
        if(k==1&&picked>=0){picked=-1;drag=false;return;}
        if(k==1){warning="";back();return;}
        if(k==15&&!fields.isEmpty()){
            int current=-1;
            for(int i=0;i<fields.size();i++)if(fields.get(i).isFocused())current=i;
            if(current>=0)fields.get(current).setFocused(false);
            fields.get(Math.floorMod(current+(isShiftKeyDown()?-1:1),fields.size())).setFocused(true);
            return;
        }
        if(k==28||k==156){
            if(page==Page.TITLE)back();
            else if(page==Page.NETWORK)buttonList.stream().filter(b->b.id==78&&b.enabled).findFirst().ifPresent(this::actionPerformed);
            else if(!model.lock&&(page==Page.HOME||page==Page.LIMITS))apply(page==Page.LIMITS?null:CLOSE);
            return;
        }
        for(var f:fields)if(f.textboxKeyTyped(c,k)){remember();warning="";return;}
        super.keyTyped(c,k);
    }
    @Override public void updateScreen(){
        for(var f:fields)f.updateCursorCounter();
        if(picked>=0&&Upgrade.of(stack(picked))!=pickedTier){picked=-1;drag=false;}
    }
    @Override public boolean doesGuiPauseGame(){return false;}

    private void text(String text,int u,int v,int max,int color){
        fontRenderer.drawString(fontRenderer.trimStringToWidth(text,max),x+u,y+v,color);
    }
    private void lines(String text,int u,int v,int max,int color){
        for(String line:fontRenderer.listFormattedStringToWidth(text,max)){
            this.text(line,u,v,max,color);v+=12;
        }
    }
    private void icon(ItemStack stack,int u,int v){
        icon(stack,u,v,false,null);
    }
    private void icon(ItemStack stack,int u,int v,boolean overlay,String count){
        RenderHelper.enableGUIStandardItemLighting();
        try{
            itemRender.renderItemAndEffectIntoGUI(stack,u,v);
            // Counts, durability and cooldown overlays can turn lighting back on.
            if(overlay)itemRender.renderItemOverlayIntoGUI(fontRenderer,stack,u,v,count);
        }finally{
            RenderHelper.disableStandardItemLighting();
            GlStateManager.enableAlpha();
            GlStateManager.color(1,1,1,1);
        }
    }
    private String home(int mx,int my){
        text("#",164,44,10,MUTED);
        String[] names={"state","mode","side","type","distribution",sending()?"delay":"priority","signal","range"};
        for(int i=0;i<names.length;i++){
            if(i==4&&!sending())continue;
            int v=row(i);
            if(i%2==0)drawRect(x+9,y+v-rowStep/2,x+160,y+v-rowStep/2+rowStep,0xff262624);
            text(tr("ui."+names[i]),12,v-4,i==3?29:62,MUTED);
        }
        if(sending())text("t",149,row(5)-4,10,MUTED);
        text(tr("ui.filter"),176,62,46,TEXT);
        text(tr("ui.rules"),176,shortScreen()?101:117,72,MUTED);
        text(tr("ui.upgrade"),176,inventoryY-22,92,MUTED);
        boolean overCard=socket.contains(mx,my);
        slotBackground(socket,canInstall()&&(overCard||picked>=0));
        if(installed.isEmpty())drawCenteredString(fontRenderer,"+",socket.x+9,socket.y+5,MUTED);
        else icon(installed,socket.x+1,socket.y+1);
        var filter=data.getCompoundTag("Filter");
        String tooltip=mx>=x+108&&mx<x+158&&my>=y+row(5)-rowStep/2&&my<y+row(5)+(rowStep+1)/2
                ?sending()?tr("delay_range",model.tier.minDelay):tr("priority_help"):"";
        if(mx>=x+164&&mx<x+294&&my>=y+41&&my<y+55)tooltip=tr("tag")+" "+label;
        for(int i=0;i<ghosts.length;i++){
            var area=ghostArea(i);
            var n=filter.getCompoundTag("S"+i);
            boolean hover=area.contains(mx,my);
            boolean deny=filter.getBoolean("Blacklist")||n.getBoolean("D");
            int color=deny?RED:MINT;
            int u=area.x,v=area.y;
            slotBackground(area,hover);
            if(n.isEmpty())drawCenteredString(fontRenderer,"+",u+9,v+5,0xff90887f);
            else{
                if(ghosts[i].isEmpty())text(I18n.format("omni.filters.icon"+n.getByte("K")),u-x+1,v-y+5,16,TEXT);
                else icon(ghosts[i],u+1,v+1);
                drawRect(u,v+17,u+18,v+18,color);
            }
            if(hover){
                String name=n.isEmpty()?I18n.format("omni.filters.empty"):ghosts[i].isEmpty()?n.getString("Id"):ghosts[i].getDisplayName();
                tooltip=I18n.format("omni.filters.slot",i+1,name)+"\n"+tr("ghost_help");
            }
        }
        if(overCard){
            String help=tr(model.allLock?"locked":model.local?"card_help":"local_only");
            return tierName(model.tier)+"\n"+help+"\n"+tr("one_card")+"\n"+tr("delay_range",model.tier.minDelay);
        }
        return tooltip;
    }
    private void slotBackground(Rectangle r,boolean highlight){
        drawRect(r.x,r.y,r.x+r.width,r.y+r.height,highlight?0xffec965e:0xff514e49);
        drawRect(r.x+1,r.y+1,r.x+r.width-1,r.y+r.height-1,highlight?0xff49382e:0xff191918);
    }
    private void inventory(int mx,int my){
        if(page==Page.LIMITS)text(I18n.format("container.inventory"),10,119,65,MUTED);
        int hover=inventoryHit(mx,my);
        for(int i=0;i<36;i++){
            var rect=slotArea(i);
            ItemStack item=stack(i);
            boolean card=canInstall()&&Upgrade.of(item)!=Upgrade.BASE;
            int u=rect.x,v=rect.y;
            if(page==Page.HOME)slotBackground(rect,i==picked||i==hover||card);
            else if(i==picked||i==hover)OreSkin.SELECTED.blit(u,v,u+rect.width,v+rect.height);
            else if(card)OreSkin.ROW.blit(u,v,u+rect.width,v+rect.height);
            if(!item.isEmpty()&&(i!=picked||item.getCount()>1)){
                String count=i!=picked?null:item.getCount()==2?"":Integer.toString(item.getCount()-1);
                icon(item,u+1,v,true,count);
            }
        }
    }
    private String details(int mx,int my){
        text(tr("page_"+page.name().toLowerCase(Locale.ROOT)),12,10,285,MINT);
        switch(page){
            case LIMITS -> {
                text(tr("rate"),91,30,81,MUTED);text(tr("batch"),178,30,60,MUTED);
                text(tr("cap"),12,30,76,MUTED);
                for(int i=0;i<4;i++)text(tr("m"+i)+"  "+model.tier.capacity(i),12,46+i*19,75,TEXT);
                lines(sending()?I18n.format("omni.ext.quota_help"):tr("receiver_hint"),199,130,102,MUTED);
                if(mx>=x+91&&mx<x+172&&my>=y+43&&my<y+119){
                    int i=(my-y-43)/19;
                    if(amount[i].length()>12)return amount[i];
                }
            }
            case DIMENSION -> lines(tr("dim_help"),16,97,275,MUTED);
            case TITLE -> {
                lines(tr("title_help"),17,42,276,MUTED);
                text(tr("header",model.lane+1,""),17,67,276,TEXT);
            }
            case NETWORK -> {
                lines(tr("unique"),17,46,276,MUTED);
                text(tr("network_label"),17,67,276,TEXT);
            }
            case TOOLS -> lines(tr("tools_help"),15,109,277,MUTED);
            case PASTE -> {
                text(model.hasTemplate?tr("template_label",model.templateLabel):tr("no_copy"),15,40,282,TEXT);
                if(model.hasTemplate)text(tr("cost",tierName(model.templateTier),model.needs),15,53,282,MUTED);
                lines(tr("copy_scope"),15,127,280,MUTED);
            }
            case BRIDGE -> lines(tr("bridge_scope"),14,145,280,MUTED);
            case DIRTY -> lines(tr("draft_help"),16,65,277,TEXT);
            case CONFIRM -> {
                String key=switch(deferred.op){
                    case 4 -> "ui.copy_confirm";case 13 -> "chain_confirm";case 6 -> "batch_confirm";case 11 -> "return_confirm";case 12 -> "clear_confirm";
                    case 7,8 -> "bridge_confirm";default -> "paste_confirm";
                };
                lines(tr(key,deferred.op==13?model.chainSize:model.groupSize),16,44,277,TEXT);
                if(deferred.op==5||deferred.op==6||deferred.op==13){
                    int cost=deferred.op==6?model.groupNeeds:deferred.op==13?model.chainNeeds:model.needs;
                    text(tr("cost",tierName(model.templateTier),cost),16,121,277,AMBER);
                }
            }
            default -> {}
        }
        return "";
    }

    @Override public void drawScreen(int mx,int my,float partial){
        drawDefaultBackground();
        if(page==Page.HOME){
            drawRect(x,y,x+HOME_WIDTH,y+panelHeight,0xff141413);
            drawRect(x+1,y+1,x+303,y+panelHeight-1,0xff514e49);
            drawRect(x+2,y+2,x+302,y+panelHeight-2,0xff302e2d);
            drawRect(x+3,y+3,x+301,y+56,0xff191919);
            drawRect(x+166,y+60,x+167,y+inventoryY-8,0xff514e49);
            int divider=shortScreen()?114:141;
            drawRect(x+176,y+divider,x+293,y+divider+1,0xff514e49);
            for(int line:new int[]{56,inventoryY-5,panelHeight-19})
                drawRect(x+9,y+line,x+295,y+line+1,0xff514e49);
        }else OreSkin.background("node_"+page.name().toLowerCase(java.util.Locale.ROOT),x,y,W,H);
        String tip=page==Page.HOME?home(mx,my):details(mx,my);
        if(inventoryVisible())inventory(mx,my);
        String status=warning;
        if(status.isEmpty()&&(page==Page.HOME||page==Page.LIMITS))status=problem();
        int color=RED;
        if(waiting){status=tr("waiting");color=MUTED;}
        else if(status.isEmpty()&&model.lock)status=tr("locked");
        else if(status.isEmpty()&&model.restricted)status=I18n.format("omni.indicator.restricted");
        else if(status.isEmpty()&&page==Page.HOME){
            var pos=BlockPos.fromLong(model.host);
            status=changed()?tr("draft"):network.equals(MatrixEdit.NONE)?tr("choose_network"):
                    side(model.outward)+"  /  "+pos.getX()+", "+pos.getY()+", "+pos.getZ();
            color=changed()?AMBER:MUTED;
        }
        int left=page==Page.HOME?68:85;
        int width=page==Page.LIMITS?128:page==Page.HOME?170:215;
        int statusY=page==Page.HOME?panelHeight-14:211;
        if(page==Page.HOME)left=(HOME_WIDTH-Math.min(width,fontRenderer.getStringWidth(status)))/2;
        text(status,left,statusY,width,color);
        if(mx>=x+left&&mx<x+left+width&&my>=y+statusY-3&&my<y+statusY+11)tip=status;
        for(var f:fields){
            f.drawTextBox();
            if(page==Page.HOME&&f.getId()==0&&f.getText().isEmpty()&&!f.isFocused())text(tr("tag"),180,44,100,MUTED);
        }
        super.drawScreen(mx,my,partial);
        for(var b:buttonList)if(b instanceof NodeButton button&&button.isMouseOver()){
            if(!button.hint.isEmpty())tip=button.hint;
            else if(fontRenderer.getStringWidth(button.displayString)>button.width-4)tip=button.displayString;
        }
        int hovered=inventoryHit(mx,my);
        if(picked>=0)icon(pickedTier.stack(),mx-8,my-8);
        else if(hovered>=0&&!stack(hovered).isEmpty())renderToolTip(stack(hovered),mx,my);
        else if(!tip.isEmpty())drawHoveringText(fontRenderer.listFormattedStringToWidth(tip,215),mx,my);
    }
}
