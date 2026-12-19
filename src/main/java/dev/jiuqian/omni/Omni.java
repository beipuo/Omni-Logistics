package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ae2s.AeCatalogue;
import net.minecraftforge.fml.common.Loader;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.Logger;

@Mod(modid = Omni.ID, name = "Omni Logistics", version = OmniData.VERSION,
     acceptedMinecraftVersions = "[1.12.2]", acceptableRemoteVersions = "[" + OmniData.VERSION + "]", dependencies = "required-after:forge@[14.23.5.2864,);after:ae2")
@Mod.EventBusSubscriber(modid = Omni.ID)
public final class Omni {
    public static final String ID = "omnilogistics";
    static Item wrench, clip;
    static SimpleNetworkWrapper wire;
    static Logger log;

    @Mod.EventHandler
    public void start(FMLPreInitializationEvent event) {
        log = event.getModLog();
        NetworkBlacklist.load(event.getSuggestedConfigurationFile());
        ConsoleControl.init();
        wire = NetworkRegistry.INSTANCE.newSimpleChannel("omni_node_v5");
        wire.registerMessage(WrenchItem.Switch.class,WrenchItem.Scroll.class,1,Side.SERVER);
        wire.registerMessage(MatrixEdit.Show.class, MatrixEdit.View.class, 2, Side.CLIENT);
        wire.registerMessage(MatrixEdit.Apply.class, MatrixEdit.Command.class, 3, Side.SERVER);
        wire.registerMessage(NodeInspection.Ask.class,NodeInspection.Query.class,4,Side.SERVER);
        wire.registerMessage(NodeInspection.Show.class,NodeInspection.View.class,5,Side.CLIENT);
    }

    @Mod.EventHandler
    public void stop(FMLServerStoppedEvent event) {
        FreightScheduler.reset(); Matrix.reset(); MatrixEdit.reset(); NodeInspection.reset(); ConsoleControl.stop(); WrenchItem.stop();
        if(Loader.isModLoaded("ae2"))AeCatalogue.reset();
    }

    @SubscribeEvent
    public static void dispatch(net.minecraftforge.fml.common.gameevent.TickEvent.ServerTickEvent event) {
        if(event.phase!=net.minecraftforge.fml.common.gameevent.TickEvent.Phase.END)return;
        FreightScheduler.tick();
        if(Loader.isModLoaded("ae2"))AeCatalogue.endTick();
    }

    @SubscribeEvent
    public static void logout(net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent event) {
        if (!event.player.world.isRemote) {
            NodeInspection.logout(event.player.getUniqueID());
            MatrixEdit.logout(event.player.getUniqueID());
            ConsoleControl.logout(event.player.getUniqueID());
        }
    }

    static ResourceLocation id(String key) { return new ResourceLocation(ID, key); }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> event) {
        wrench = new WrenchItem().setRegistryName(id("wrench")).setTranslationKey(ID+".wrench")
                .setCreativeTab(CreativeTabs.REDSTONE).setMaxStackSize(1);
        clip = new ClipItem().setRegistryName(id("clip")).setTranslationKey(ID + ".clip")
                .setCreativeTab(CreativeTabs.REDSTONE);
        event.getRegistry().registerAll(wrench,clip);
        for(Upgrade tier:Upgrade.TIERS)if(tier!=Upgrade.BASE)event.getRegistry().register(tier.register());
    }

    @SubscribeEvent
    public static void entities(RegistryEvent.Register<EntityEntry> event) {
        event.getRegistry().register(EntityEntryBuilder.<Clip>create().entity(Clip.class)
                .id(id("clip"), 0).name(ID + ".clip").tracker(64, 20, false).build());
    }
}
