package dev.jiuqian.omni;

import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.gui.*;
import net.minecraft.client.resources.I18n;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** World-authorized snapshot only; selection is validated again on apply. */
@SideOnly(Side.CLIENT)
final class NetworkPicker extends GuiScreen {
    private record Row(String label,UUID id,String group){}
    private final GuiScreen parent;
    private final List<MatrixEdit.Choice> choices;
    private final Consumer<UUID> select;
    private final Set<String> collapsed=new HashSet<>();
    private final UUID current;
    private final boolean allowNone;
    private List<Row> rows=List.of();
    private GuiTextField search;
    private GuiButton previous,next;
    private int x,y,page;
    private String query="";

    NetworkPicker(GuiScreen parent,List<MatrixEdit.Choice> choices,UUID current,boolean allowNone,Consumer<UUID> select){
        this.parent=parent;this.choices=choices;this.current=current;this.allowNone=allowNone;this.select=select;
    }

    private String tr(String key){return I18n.format("omni.ext."+key);}
    @Override public void initGui(){
        x=(width-280)/2;y=(height-210)/2;
        search=new OreSkin.Field(10,fontRenderer,x+10,y+27,260,16);
        search.setMaxStringLength(64);search.setText(query);
        previous=new NodeButton(0,x+10,y+181,40,18,"<");
        next=new NodeButton(1,x+68,y+181,40,18,">");
        buttonList.addAll(List.of(previous,next,new NodeButton(2,x+172,y+181,98,18,tr("cancel"))));
        refresh();
    }
    private void refresh(){
        String needle=query.strip().toLowerCase(Locale.ROOT);
        List<Row> result=new ArrayList<>();
        if(allowNone&&needle.isEmpty())result.add(new Row(tr("network_none"),new UUID(0,0),null));
        Map<String,List<MatrixEdit.Choice>> grouped=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for(var choice:choices){
            if(!(choice.label()+" "+choice.id()).toLowerCase(Locale.ROOT).contains(needle))continue;
            int slash=choice.label().indexOf('/');
            String group=slash>0?choice.label().substring(0,slash):"";
            grouped.computeIfAbsent(group,k->new ArrayList<>()).add(choice);
        }
        for(var group:grouped.entrySet()){
            boolean fold=needle.isEmpty()&&collapsed.contains(group.getKey());
            if(!group.getKey().isEmpty())result.add(new Row((fold?"+ ":"− ")+group.getKey(),null,group.getKey()));
            if(!fold)for(var e:group.getValue()){
                String label=group.getKey().isEmpty()?e.label():e.label().substring(e.label().indexOf('/')+1);
                result.add(new Row((group.getKey().isEmpty()?"":"  ")+label+" #"+e.id().toString().substring(0,6),e.id(),null));
            }
        }
        rows=List.copyOf(result);
        page=Math.max(0,Math.min(page,(rows.size()-1)/8));
        previous.enabled=page>0;next.enabled=(page+1)*8<rows.size();
    }
    @Override protected void actionPerformed(GuiButton button){
        if(button.id==2){mc.displayGuiScreen(parent);return;}
        page+=button.id==0?-1:1;refresh();
    }
    @Override public void drawScreen(int mx,int my,float dt){
        drawDefaultBackground();OreSkin.PANEL.blit(x,y,x+280,y+210);
        drawString(fontRenderer,tr("network_pick"),x+10,y+9,0xff86d562);
        drawString(fontRenderer,tr("network_search"),x+129,y+9,0xffd0c5c0);
        search.drawTextBox();
        if(rows.isEmpty())drawString(fontRenderer,tr("network_empty"),x+12,y+54,0xffd0c5c0);
        for(int i=0;i<8&&page*8+i<rows.size();i++){
            Row row=rows.get(page*8+i);int cy=y+49+i*16;
            (Objects.equals(row.id,current)?OreSkin.SELECTED:OreSkin.ROW).blit(x+10,cy,x+270,cy+15);
            drawString(fontRenderer,fontRenderer.trimStringToWidth(row.label,250),x+14,cy+4,
                    row.group==null?0xfffcf5f1:0xff86d562);
        }
        super.drawScreen(mx,my,dt);
    }
    @Override protected void mouseClicked(int mx,int my,int mouse)throws IOException{
        search.mouseClicked(mx,my,mouse);
        if(mouse==0&&mx>=x+10&&mx<x+270&&my>=y+49&&my<y+177){
            int row=page*8+(my-y-49)/16;
            if(row<rows.size()){
                Row pick=rows.get(row);
                if(pick.group!=null){
                    if(query.isBlank()&&!collapsed.add(pick.group))collapsed.remove(pick.group);
                    refresh();
                }else{select.accept(pick.id);mc.displayGuiScreen(parent);}
            }
            return;
        }
        super.mouseClicked(mx,my,mouse);
    }
    @Override protected void keyTyped(char c,int key)throws IOException{
        if(key==1){mc.displayGuiScreen(parent);return;}
        if(search.textboxKeyTyped(c,key)){query=search.getText();page=0;refresh();}
        else super.keyTyped(c,key);
    }
    @Override public void updateScreen(){search.updateCursorCounter();}
    @Override public boolean doesGuiPauseGame(){return false;}
}
