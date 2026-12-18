package dev.jiuqian.omni;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.config.Configuration;

/** Server pack policy. Applied to node freight before any per-channel allow rule. */
final class NetworkBlacklist {
    private static Set<ResourceLocation> hosts=Set.of(),items=Set.of();
    private static Set<String> fluids=Set.of(),gases=Set.of();
    private static boolean defaultHidden=true;

    private NetworkBlacklist(){}

    static void load(File file){
        var config=new Configuration(file);
        defaultHidden=config.getBoolean("defaultHidden","general",true,
                "Hide newly placed logistics nodes until shown with the wrench.");
        hosts=ids(config,"blocks","Block IDs that cannot host active nodes, e.g. minecraft:chest.");
        items=ids(config,"items","Item IDs excluded from freight. Includes all metadata and tag variants.");
        fluids=names(config,"fluids","Forge fluid registry names excluded from freight, e.g. water.");
        gases=names(config,"gases","Mekanism CE gas registry names excluded from freight.");
        if(config.hasChanged())config.save();
    }

    private static Set<String> names(Configuration config,String key,String description){
        var names=new HashSet<String>();
        for(String entry:config.getStringList(key,"blacklist",new String[0],description)){
            String name=entry.strip();
            if(!name.isEmpty())names.add(name);
        }
        return Set.copyOf(names);
    }

    private static Set<ResourceLocation> ids(Configuration config,String key,String description){
        var ids=new HashSet<ResourceLocation>();
        for(String name:names(config,key,description)){
            if(!name.matches("[a-z0-9_.-]+:[a-z0-9_.\\-/]+")){
                Omni.log.warn("Invalid {} blacklist ID {}",key,name);
                continue;
            }
            if(key.equals("blocks")&&name.equals("minecraft:lit_furnace"))name="minecraft:furnace";
            ids.add(new ResourceLocation(name));
        }
        return Set.copyOf(ids);
    }

    static boolean host(ResourceLocation id){return id!=null&&!hosts.isEmpty()&&hosts.contains(id);}
    static boolean item(ItemStack stack){
        if(items.isEmpty()||stack.isEmpty())return false;
        var id=stack.getItem().getRegistryName();
        return id!=null&&items.contains(id);
    }
    static boolean resource(int medium,NBTTagCompound box){
        return switch(medium){
            case RouteFilter.FLUID->!fluids.isEmpty()&&fluids.contains(box.getString("Id"));
            case RouteFilter.GAS->!gases.isEmpty()&&gases.contains(box.getString("Id"));
            default->false;
        };
    }
    static boolean defaultHidden(){return defaultHidden;}
}
