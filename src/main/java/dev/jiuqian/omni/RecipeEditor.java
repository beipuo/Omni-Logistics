package dev.jiuqian.omni;

import java.awt.Rectangle;
import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.*;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraftforge.fluids.*;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Local draft; saving a card or a lane is always handled on the server. */
@SideOnly(Side.CLIENT)
public final class RecipeEditor extends GuiScreen {
    static final int SIZE=8, W=300, H=220;
    private final GuiScreen parent;
    private final Consumer<NBTTagCompound> save;
    private final Runnable importPattern;
    private final boolean lane;
    private final NBTTagCompound[] needs=new NBTTagCompound[SIZE];
    private final ItemStack[] icons=new ItemStack[SIZE];
    private String error="";
    private int selected,x,y,sets;
    private boolean blocking,closed;
    private GuiTextField count,setCount,fluidName;
    private GuiButton delivery,clear,paste,pattern;

    RecipeEditor(GuiScreen parent,NBTTagCompound initial,Consumer<NBTTagCompound> save,Runnable importPattern,boolean lane){
        this.parent=parent;this.save=save;this.importPattern=importPattern;this.lane=lane;
        read(initial);
    }

    private void read(NBTTagCompound data){
        NBTTagList list=data.getTagList("Needs",10);
        for(int i=0;i<SIZE;i++){
            needs[i]=i<list.tagCount()?list.getCompoundTagAt(i).copy():new NBTTagCompound();
            cache(i);
        }
        sets=data.getInteger("Sets");blocking=data.getBoolean("Blocking");
    }

    void replace(NBTTagCompound recipe){
        read(recipe);
        if(setCount!=null){setCount.setText(Integer.toString(sets));select(selected);}
    }

    private String tr(String k,Object... a){return I18n.format("omni.ext."+k,a);}
    Rectangle panelArea(){return new Rectangle(x,y,W,H);}
    Rectangle ghostArea(int i){return new Rectangle(x+12+i*35,y+32,31,29);}

    static NBTTagCompound need(Object ingredient){
        NBTTagCompound sample;
        if(ingredient instanceof ItemStack item) sample=RouteFilter.itemGhost(item);
        else if(ingredient instanceof FluidStack fluid) sample=RouteFilter.fluidGhost(fluid);
        else throw new IllegalArgumentException("Recipe ingredient type");
        if(sample.getBoolean("C"))throw new IllegalArgumentException("Ingredient has unsupported capability state");
        sample.setInteger("Kind",sample.getByte("K"));
        sample.removeTag("K");sample.removeTag("M");
        sample.setInteger("Count",1);
        return sample;
    }

    void acceptGhost(int i,Object ingredient){
        if(!capture()){error=tr("bad_recipe");return;}
        try{
            needs[i]=need(ingredient);cache(i);select(i);error="";
        }catch(RuntimeException invalid){error=tr("bad_sample");}
    }

    private void cache(int i){
        icons[i]=ItemStack.EMPTY;
        NBTTagCompound n=needs[i];
        if(!n.isEmpty() && n.getInteger("Kind")==0){
            try {icons[i]=RouteFilter.ghostItem(n);}catch(RuntimeException ignored){}
        }
    }

    @Override public void initGui(){
        x=(width-W)/2;y=(height-H)/2;
        button(0,12,83,84,"inventory");
        button(1,108,83,120,"fluid_add");
        clear=button(2,234,83,54,"clear");
        delivery=button(3,12,107,84,"delivery");
        button(4,108,107,180,blocking?"blocking_on":"blocking_off");
        paste=button(5,12,159,135,"load_card");
        pattern=button(6,153,159,135,"load_pattern"); pattern.visible=importPattern!=null;
        button(7,12,194,101,"cancel");
        button(8,187,194,101,"done");
        count=field(20,193,132,95,5);
        setCount=field(21,66,132,30,2);setCount.setText(Integer.toString(sets));
        fluidName=field(22,109,62,179,96);
        select(selected);
    }

    private GuiButton button(int id,int cx,int cy,int w,String text){
        GuiButton b=new GuiButton(id,x+cx,y+cy,w,18,tr(text));buttonList.add(b);return b;
    }
    private GuiTextField field(int id,int cx,int cy,int w,int max){
        GuiTextField f=new GuiTextField(id,fontRenderer,x+cx,y+cy,w,16);
        f.setMaxStringLength(max);return f;
    }

    private void select(int i){
        selected=i;boolean present=!needs[i].isEmpty();
        count.setText(present?Integer.toString(needs[i].getInteger("Count")):"");
        count.setVisible(present);count.setFocused(false);
        clear.enabled=delivery.enabled=present;
        paste.visible=lane;
    }

    private boolean capture(){
        if(count==null)return true;
        try{
            int s=Integer.parseInt(setCount.getText());
            if(s<0||s>64)return false;
            if(!needs[selected].isEmpty()){
                int n=Integer.parseInt(count.getText());
                if(n<=0||n>(needs[selected].getInteger("Kind")==0?4096:64000))return false;
                needs[selected].setInteger("Count",n);
            }
            sets=s;return true;
        }catch(NumberFormatException invalid){return false;}
    }

    private void loadCard(){
        mc.displayGuiScreen(new FilterInventory(this,stack->{
            try{
                NBTTagCompound value=RecipeCardItem.ghostRecipe(stack);
                if(value==null){error=tr("not_card");return;}
                replace(value);error="";
            }catch(RuntimeException bad){error=tr("bad_recipe");}
        }));
    }

    NBTTagCompound draft(){
        NBTTagCompound data=new NBTTagCompound();
        NBTTagList rows=new NBTTagList();
        for(NBTTagCompound n:needs) if(!n.isEmpty()) rows.appendTag(n.copy());
        if(rows.tagCount()>0){
            data.setTag("Needs",rows);data.setBoolean("Blocking",blocking);data.setInteger("Sets",sets);
        }
        return RecipeSpec.read(data).write();
    }

    @Override protected void actionPerformed(GuiButton b){
        if(b.id==7){closed=true;mc.displayGuiScreen(parent);return;}
        if(b.id==2){needs[selected]=new NBTTagCompound();cache(selected);select(selected);error="";return;}
        if(!capture()){error=tr("bad_recipe");return;}
        error="";
        switch(b.id){
            case 0 -> {
                int slot=selected;mc.displayGuiScreen(new FilterInventory(this,stack->acceptGhost(slot,stack)));
            }
            case 1 -> {
                var fluid=FluidRegistry.getFluid(fluidName.getText().strip());
                if(fluid==null)error=tr("bad_sample");
                else acceptGhost(selected,new FluidStack(fluid,1));
            }
            case 3 -> {
                int slot=selected;
                mc.displayGuiScreen(new RuleTargetPanel(this,needs[slot].getInteger("Kind"),needs[slot],t->{
                    if(t.isEmpty())needs[slot].removeTag("T"); else needs[slot].setTag("T",t);
                }));
            }
            case 4 -> {blocking=!blocking;b.displayString=tr(blocking?"blocking_on":"blocking_off");}
            case 5 -> loadCard();
            case 6 -> importPattern.run();
            case 8 -> {
                try{save.accept(draft());closed=true;mc.displayGuiScreen(parent);}
                catch(RuntimeException invalid){error=tr("bad_recipe");}
            }
            default -> {}
        }
    }

    @Override public void drawScreen(int mx,int my,float delta){
        drawDefaultBackground();drawRect(x,y,x+W,y+H,0xf4111c25);
        drawString(fontRenderer,tr("recipe"),x+12,y+9,0xff6ee8dd);
        int hover=-1;
        for(int i=0;i<SIZE;i++){
            var r=ghostArea(i);
            if(r.contains(mx,my))hover=i;
            drawRect(r.x,r.y,r.x+r.width,r.y+r.height,i==selected?0xff6ee8dd:0xff506278);
            drawRect(r.x+1,r.y+1,r.x+r.width-1,r.y+r.height-1,0xff1e2c35);
            if(!icons[i].isEmpty()){
                RenderHelper.enableGUIStandardItemLighting();
                itemRender.renderItemAndEffectIntoGUI(icons[i],r.x+7,r.y+3);
                RenderHelper.disableStandardItemLighting();
            }else drawCenteredString(fontRenderer,needs[i].isEmpty()?Integer.toString(i+1):"F",r.x+15,r.y+9,0xffabc8d4);
        }
        drawString(fontRenderer,tr("fluid_name"),x+12,y+66,0xffb2c5cf);
        drawString(fontRenderer,tr("sets"),x+12,y+136,0xffb2c5cf);
        if(count.getVisible())drawString(fontRenderer,tr("per_set",selected+1),x+108,y+136,0xffb2c5cf);
        for(GuiTextField f:java.util.List.of(count,setCount,fluidName))f.drawTextBox();
        drawString(fontRenderer,fontRenderer.trimStringToWidth(error.isEmpty()?tr("recipe_help"):error,276),
                x+12,y+181,error.isEmpty()?0xffafc1cd:0xffff9a85);
        super.drawScreen(mx,my,delta);
        if(hover>=0&&!needs[hover].isEmpty()){
            NBTTagCompound n=needs[hover];
            String name=icons[hover].isEmpty()?n.getString("Id"):icons[hover].getDisplayName();
            drawHoveringText(java.util.List.of(name,tr("quantity",n.getInteger("Count"),tr(n.getInteger("Kind")==0?"items":"millibuckets"))),mx,my);
        }else if(mx>=x+12&&mx<x+288&&my>=y+179&&my<y+191)drawHoveringText(
                fontRenderer.listFormattedStringToWidth(error.isEmpty()?tr("recipe_help"):error,226),mx,my);
    }

    @Override protected void mouseClicked(int mx,int my,int key)throws IOException{
        if(key==0)for(int i=0;i<SIZE;i++)if(ghostArea(i).contains(mx,my)){
            if(capture()){select(i);error="";}else error=tr("bad_recipe");return;
        }
        for(GuiTextField f:java.util.List.of(count,setCount,fluidName))if(f.getVisible())f.mouseClicked(mx,my,key);
        super.mouseClicked(mx,my,key);
    }
    @Override protected void keyTyped(char c,int key)throws IOException{
        if(key==1){closed=true;mc.displayGuiScreen(parent);return;}
        for(GuiTextField f:java.util.List.of(count,setCount,fluidName))if(f.getVisible()&&f.textboxKeyTyped(c,key))return;
        super.keyTyped(c,key);
    }
    @Override public void updateScreen(){for(GuiTextField f:java.util.List.of(count,setCount,fluidName))f.updateCursorCounter();}
    @Override public boolean doesGuiPauseGame(){return false;}
}
