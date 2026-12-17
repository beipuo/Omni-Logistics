package dev.jiuqian.omni;

import java.util.*;
import net.minecraft.init.Items;
import net.minecraft.item.*;
import net.minecraft.nbt.*;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;

/** Exact, count-bearing logistics inputs, never a machine crafting action. */
public final class RecipeSpec {
    static final RecipeSpec NONE=new RecipeSpec(new NBTTagCompound(),false,0,List.of());
    record Need(int kind,ItemStack item,NBTTagCompound fluid,int count,RouteFilter.Target target) {
        NBTTagCompound parcel(int amount) {NBTTagCompound n=fluid.copy();n.setInteger("Amount",amount);return n;}
    }
    final boolean blocking;
    final int sets;
    final List<Need> needs;
    private final NBTTagCompound data;
    private final int kinds;

    private RecipeSpec(NBTTagCompound data,boolean blocking,int sets,List<Need> needs) {
        this.data=data;this.blocking=blocking;this.sets=sets;this.needs=List.copyOf(needs);
        int bits=0;for(Need n:needs)bits|=1<<n.kind;
        kinds=bits;
    }

    public boolean empty(){return needs.isEmpty();}
    int kinds(){return kinds;}
    int driver(){return Integer.numberOfTrailingZeros(kinds);}
    boolean uses(int kind){return (kinds & 1<<kind)!=0;}
    public NBTTagCompound write(){return data.copy();}

    public static RecipeSpec read(NBTTagCompound n) {
        if (n==null || n.isEmpty()) return NONE;
        if (!Set.of("Blocking","Sets","Needs").containsAll(n.getKeySet()) || !n.hasKey("Needs",9)
                || n.hasKey("Blocking") && (!n.hasKey("Blocking",1) || n.getByte("Blocking")<0 || n.getByte("Blocking")>1)
                || n.hasKey("Sets") && !n.hasKey("Sets",3)) throw new IllegalArgumentException("recipe fields");
        GhostNbt.checkBank(n);
        int sets=n.getInteger("Sets");
        NBTTagList list=n.getTagList("Needs",10);
        if (list.tagCount()<1 || list.tagCount()>8 || sets<0 || sets>64) throw new IllegalArgumentException("recipe size");
        List<Need> needs=new ArrayList<>();
        for(int i=0;i<list.tagCount();i++) {
            NBTTagCompound raw=list.getCompoundTagAt(i);
            if (!Set.of("Kind","Id","Damage","Tag","Count","T").containsAll(raw.getKeySet())
                    || !raw.hasKey("Kind",3)||!raw.hasKey("Id",8)||!raw.hasKey("Count",3)
                    || raw.hasKey("Tag")&&!raw.hasKey("Tag",10))
                throw new IllegalArgumentException("recipe ingredient");
            int kind=raw.getInteger("Kind"),count=raw.getInteger("Count");
            String id=raw.getString("Id");
            if ((kind!=0&&kind!=1)||count<1||count>(kind==0?4096:64000)||!Policy.validResource(id))
                throw new IllegalArgumentException("recipe input");
            ItemStack item=ItemStack.EMPTY;
            NBTTagCompound parcel=new NBTTagCompound();
            if(kind==0){
                int damage=raw.getShort("Damage");
                if(!raw.hasKey("Damage",2)||damage<0||damage>=32767)throw new IllegalArgumentException("recipe metadata");
                Item key=Item.REGISTRY.getObject(new ResourceLocation(id));
                if(key==null||key==Items.AIR||!id.equals(String.valueOf(key.getRegistryName())))throw new IllegalArgumentException("recipe item");
                item=new ItemStack(key,1,damage);
                if(raw.hasKey("Tag",10))item.setTagCompound(raw.getCompoundTag("Tag").copy());
            }else{
                if(raw.hasKey("Damage") || FluidRegistry.getFluid(id)==null
                        || !id.equals(FluidRegistry.getFluidName(FluidRegistry.getFluid(id))))
                    throw new IllegalArgumentException("recipe fluid");
                parcel.setInteger("Type",1);
                parcel.setString("Id",id);
                parcel.setInteger("Amount",1);
                if(raw.hasKey("Tag",10))parcel.setTag("Tag",raw.getCompoundTag("Tag").copy());
            }
            if ((long)Math.max(1,sets)*count>(kind==0?4096:64000))throw new IllegalArgumentException("recipe amount bound");
            for(Need prior:needs) if(prior.kind==kind&&(kind==0?ItemPort.equal(prior.item,item):prior.fluid.equals(parcel)))
                throw new IllegalArgumentException("duplicate exact input");
            needs.add(new Need(kind,item,parcel,count,RouteFilter.targetOptions(raw)));
        }
        return new RecipeSpec(n.copy(),n.getBoolean("Blocking"),sets,needs);
    }
}
