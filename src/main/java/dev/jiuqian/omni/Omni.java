package dev.jiuqian.omni;

import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.Logger;

@Mod(modid = Omni.ID, name = "Omni Logistics", version = "0.4.0-alpha",
     acceptedMinecraftVersions = "[1.12.2]", acceptableRemoteVersions = "[0.4.0-alpha]", dependencies = "required-after:forge@[14.23.5.2864,);after:ae2")
@Mod.EventBusSubscriber(modid = Omni.ID)
public final class Omni {
    public static final String ID = "omnilogistics";
    static Block relay;
    static Item shell, wrench, accelerator, clip, dimensional, nativeChip, eternal;
    static SimpleNetworkWrapper wire;
    static Logger log;

    @Mod.EventHandler
    public void start(FMLPreInitializationEvent event) {
        log = event.getModLog();
        GameRegistry.registerTileEntity(Relay.class, id("relay"));
        ConsoleControl.init(this);
        BridgeRack.init();
        RecipeCardItem.init();
        wire = NetworkRegistry.INSTANCE.newSimpleChannel("omni_relay_v4");
        wire.registerMessage(Edit.Show.class, Edit.Snapshot.class, 0, Side.CLIENT);
        wire.registerMessage(Edit.Apply.class, Edit.Request.class, 1, Side.SERVER);
        wire.registerMessage(MatrixEdit.Show.class, MatrixEdit.View.class, 2, Side.CLIENT);
        wire.registerMessage(MatrixEdit.Apply.class, MatrixEdit.Command.class, 3, Side.SERVER);
    }

    @Mod.EventHandler
    public void stop(FMLServerStoppedEvent event) { Relay.clearRoutes(); Matrix.reset(); MatrixEdit.reset(); ConsoleControl.stop(); BridgeRack.stop(); RecipeCardItem.clear(); }

    @SubscribeEvent
    public static void logout(net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent event) {
        if (!event.player.world.isRemote) {
            MatrixEdit.logout(event.player.getUniqueID());
            ConsoleControl.logout(event.player.getUniqueID());
        }
    }

    static ResourceLocation id(String key) { return new ResourceLocation(ID, key); }

    @SubscribeEvent
    public static void blocks(RegistryEvent.Register<Block> event) {
        relay = new RelayBlock().setRegistryName(id("relay"))
                .setTranslationKey(ID + ".relay");
        event.getRegistry().register(relay);
    }

    @SubscribeEvent
    public static void items(RegistryEvent.Register<Item> event) {
        shell = new ItemBlock(relay).setRegistryName(id("relay"));
        wrench = new WrenchItem().setRegistryName(id("wrench")).setTranslationKey(ID+".wrench")
                .setCreativeTab(CreativeTabs.REDSTONE).setMaxStackSize(1);
        accelerator = accessory("accelerator");
        clip = new ClipItem().setRegistryName(id("clip")).setTranslationKey(ID + ".clip")
                .setCreativeTab(CreativeTabs.REDSTONE);
        dimensional = accessory("dimensional");
        nativeChip = accessory("native_chip");
        eternal = accessory("eternal_module");
        event.getRegistry().registerAll(shell, wrench, accelerator, clip, dimensional, nativeChip, eternal);
    }

    @SubscribeEvent
    public static void entities(RegistryEvent.Register<EntityEntry> event) {
        event.getRegistry().register(EntityEntryBuilder.<Clip>create().entity(Clip.class)
                .id(id("clip"), 0).name(ID + ".clip").tracker(64, 20, false).build());
    }

    private static Item accessory(String key) {
        return new Item().setRegistryName(id(key)).setTranslationKey(ID + "." + key)
                .setCreativeTab(CreativeTabs.REDSTONE);
    }
}
