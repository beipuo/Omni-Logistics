package dev.jiuqian.omni;

import java.util.StringJoiner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.math.Vec3d;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.RenderingRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.*;

@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(value=Side.CLIENT,modid=Omni.ID)
public final class NodeClient {
    private NodeClient(){}
    private static Clip target;
    private static NodeInspection.View info;
    private static int cooldown,lifetime;
    private static String tier="";
    @SubscribeEvent public static void models(ModelRegistryEvent event) {
        RenderingRegistry.registerEntityRenderingHandler(Clip.class, ClipRender::new);
        model(Omni.wrench);model(Omni.clip);
        for(Upgrade tier:Upgrade.TIERS)if(tier!=Upgrade.BASE)model(tier.item());
    }

    private static void model(Item item){
        ModelLoader.setCustomModelResourceLocation(item,0,new ModelResourceLocation(item.getRegistryName(),"inventory"));
    }

    @SubscribeEvent public static void colors(net.minecraftforge.client.event.ColorHandlerEvent.Item event){
        int[] colors={0xffffff,0xf29863,0xdbe5ea,0xffdf52,0x4bf2e8,0xab89bc,0xff69bf};
        for(Upgrade tier:Upgrade.TIERS)if(tier!=Upgrade.BASE){
            int color=colors[tier.ordinal()];
            event.getItemColors().registerItemColorHandler((stack,index)->switch(index){
                case 0 -> color;
                case 1 -> 0x263746;
                default -> index-1<=tier.ordinal()?0xf5fff5:0x405567;
            },tier.item());
        }
    }

    static boolean holdingWrench(){
        var player=Minecraft.getMinecraft().player;
        return player!=null && player.getHeldItemMainhand().getItem()==Omni.wrench;
    }
    static boolean canSelect(Clip clip){
        if(!holdingWrench()||ClipFrames.hitbox(clip)==null)return false;
        int mode=WrenchItem.mode(Minecraft.getMinecraft().player.getHeldItemMainhand());
        return mode==WrenchItem.SINGLE||mode==WrenchItem.COPY;
    }
    static boolean visible(Clip clip){return !clip.hidden()||holdingWrench();}
    static boolean focused(Clip clip){
        var hit=Minecraft.getMinecraft().objectMouseOver;
        return hit!=null && hit.entityHit==clip;
    }

    static void receive(NodeInspection.View view){
        Minecraft mc=Minecraft.getMinecraft();
        mc.addScheduledTask(()->{
            if(target!=null && target.world==mc.world && target.getEntityId()==view.entity && focused(target)){
                info=view;lifetime=30;
                tier=view.tier==Upgrade.BASE?I18n.format("omni.matrix.base"):view.tier.stack().getDisplayName();
            }
        });
    }

    @SubscribeEvent public static void inspect(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getMinecraft();
        var hit=mc.objectMouseOver;
        Clip current=mc.currentScreen==null&&holdingWrench()&&hit!=null&&hit.entityHit instanceof Clip c&&!c.isDead?c:null;
        if(target!=current){target=current;info=null;cooldown=0;}
        if(current==null)return;
        if(--lifetime<=0)info=null;
        if(--cooldown<=0){
            Omni.wire.sendToServer(new NodeInspection.Query(current.getEntityId()));
            cooldown=info==null?6:20;
        }
    }

    private static Vec3d point(Clip clip){
        var box=ClipFrames.hitbox(clip);
        if(box==null)return null;
        var side=clip.outward();
        return box.getCenter().add(side.getXOffset()*(box.maxX-box.minX)*.5,
                side.getYOffset()*(box.maxY-box.minY)*.5,side.getZOffset()*(box.maxZ-box.minZ)*.5);
    }

    @SubscribeEvent public static void links(RenderWorldLastEvent event){
        var mc=Minecraft.getMinecraft();
        if(info==null||info.links.isEmpty()||target==null||target.world!=mc.world||!focused(target)
                ||mc.gameSettings.hideGUI||mc.currentScreen!=null||!holdingWrench())return;
        var viewer=mc.getRenderViewEntity();
        Vec3d origin=point(target);
        if(viewer==null||origin==null)return;
        Vec3d camera=viewer.getPositionEyes(event.getPartialTicks()).subtract(0,viewer.getEyeHeight(),0);
        Vec3d center=origin.subtract(camera);
        GlStateManager.disableTexture2D();
        GlStateManager.depthMask(false);
        try{
            for(var link:info.links){
                if(!(mc.world.getEntityByID(link.entity()) instanceof Clip other)||other.isDead)continue;
                Vec3d end=point(other);
                if(end==null||end.equals(origin))continue;
                end=end.subtract(camera);
                if(link.outbound())ConsoleDashboard.flow(center,end,0xffad61);
                else ConsoleDashboard.flow(end,center,0x61f2dd);
            }
        }finally{GlStateManager.depthMask(true);GlStateManager.enableTexture2D();}
    }

    private static String channels(int mask){
        StringJoiner result=new StringJoiner(",");
        for(int i=0;i<Matrix.LANES;i++)if((mask&1<<i)!=0)result.add(""+(i+1));
        return result.toString();
    }

    @SubscribeEvent public static void scroll(MouseEvent event){
        var mc=Minecraft.getMinecraft();
        if(event.getDwheel()==0||mc.currentScreen!=null||!holdingWrench()
                ||!(net.minecraft.client.gui.GuiScreen.isShiftKeyDown()||mc.gameSettings.keyBindSneak.isKeyDown()))return;
        event.setCanceled(true);
        Omni.wire.sendToServer(new WrenchItem.Scroll(event.getDwheel()<0?1:-1));
    }

    @SubscribeEvent public static void overlay(RenderGameOverlayEvent.Post event){
        Minecraft mc=Minecraft.getMinecraft();
        if(event.getType()!=RenderGameOverlayEvent.ElementType.ALL||mc.currentScreen!=null
                ||mc.gameSettings.hideGUI||mc.gameSettings.showDebugInfo||!holdingWrench())return;
        var tool=mc.player.getHeldItemMainhand();
        int mode=WrenchItem.mode(tool);
        String title=I18n.format("omni.wrench.mode."+mode);
        var data=tool.getSubCompound(WrenchItem.DATA);
        if(data!=null && data.hasKey("Link",10))title+="  / ME";
        if(mode==WrenchItem.ARRAY && data!=null && data.getBoolean("UseTemplate"))title+="  + "+I18n.format("omni.wrench.template");
        int color=switch(mode){case WrenchItem.ARRAY->0xffffd953;case WrenchItem.COPY->0xff86d562;
            case WrenchItem.SUPPLY->0xffa0e081;default->0xff86d562;};
        String detail="",identity="",lanes="";
        if(mc.objectMouseOver!=null&&mc.objectMouseOver.entityHit instanceof Clip clip){
            detail=I18n.format("omni.indicator."+NodeSignal.state(clip.signal()));
            if(clip.hidden())detail+=" / "+I18n.format("omni.matrix.hidden");
            if(target==clip&&info!=null){
                identity=info.network.isEmpty()?info.label:info.network+(info.label.isEmpty()?"":" / "+info.label);
                detail+="  /  "+tier;
                if(info.send!=0)lanes=I18n.format("omni.matrix.send")+" "+channels(info.send);
                if(info.receive!=0)lanes+=(lanes.isEmpty()?"":"   ")+I18n.format("omni.matrix.receive")+" "+channels(info.receive);
            }
        }
        var font=mc.fontRenderer;
        int maxWidth=Math.min(205,event.getResolution().getScaledWidth()-24);
        var rows=java.util.List.of(title,identity,lanes,detail);
        int[] colors={color,0xfffcf5f1,0xffd0c5c0,0xffd0c5c0};
        int h=5,w=0;
        for(var row:rows)if(!row.isEmpty()){h+=12;w=Math.max(w,font.getStringWidth(row));}
        int y=event.getResolution().getScaledHeight()-69-h;
        OreSkin.PANEL.blit(5,y,18+Math.min(maxWidth,w),y+h);
        OreSkin.icon(5,y,2,h,color,false);
        for(int i=0;i<rows.size();i++)if(!rows.get(i).isEmpty()){
            font.drawStringWithShadow(font.trimStringToWidth(rows.get(i),maxWidth),11,y+4,colors[i]);y+=12;
        }
    }
}
