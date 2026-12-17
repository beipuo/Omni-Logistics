package dev.jiuqian.omni.integration.ports;

import ae2.api.stacks.AEFluidKey;
import dev.jiuqian.omni.integration.ae2s.AeNetwork;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import java.util.*;
import java.util.function.Predicate;

/** Powered plain fluids on an owner-checked grid; optional exact preselection. */
final class AeFluidPort extends ResourcePort {
    private final AeNetwork network;
    private final AEFluidKey fixed;
    private final int offset;

    private AeFluidPort(AeNetwork network,AEFluidKey fixed,int offset){
        super(FLUID,()->true);
        this.network=network;this.fixed=fixed;this.offset=offset;
    }
    private static AEFluidKey resolve(String id){
        var fluid=FluidRegistry.getFluid(id);
        if(fluid==null||!id.equals(FluidRegistry.getFluidName(fluid)))return null;
        FluidStack plain=new FluidStack(fluid,1);
        AEFluidKey key=AEFluidKey.of(plain);
        return key!=null&&key.matches(plain)&&key.toStack(1).tag==null?key:null;
    }
    static ResourcePort open(TileEntity tile,EnumFacing face,UUID owner,String id,int offset){
        if(id==null)return null;
        AEFluidKey key=id.isEmpty()?null:resolve(id);
        if(!id.isEmpty()&&key==null)return null;
        AeNetwork net=AeNetwork.open(tile,face,owner);
        return net==null?null:new AeFluidPort(net,key,offset);
    }
    private AEFluidKey key(NBTTagCompound parcel){
        if(count(parcel)<=0||parcel.hasKey("Tag"))return null;
        AEFluidKey key=resolve(parcel.getString("Id"));
        return fixed==null||fixed.equals(key)?key:null;
    }
    @Override public int stock(NBTTagCompound parcel){
        AEFluidKey key=key(parcel);
        return key==null?-1:network.stock(key);
    }
    @Override Object storageIdentity(){return network.storageIdentity();}
    private NBTTagCompound offer(AEFluidKey key,int amount,boolean simulate){
        FluidStack stack=key.toStack(1);
        if(stack.tag!=null)return empty();
        String id=FluidRegistry.getFluidName(stack);
        if(id==null)return empty();
        int got=network.transfer(key,amount,false,simulate);
        return got>0?makeParcel(FLUID,id,got,null):empty();
    }
    @Override NBTTagCompound preview(int amount,Predicate<NBTTagCompound> accept,List<String> hints){
        if(fixed!=null)return super.preview(amount,accept,hints);
        Set<AEFluidKey> keys=new LinkedHashSet<>();
        for(String hint:hints.stream().limit(12).toList()){
            AEFluidKey key=resolve(hint);
            if(key!=null)keys.add(key);
        }
        keys.addAll(network.keys(AEFluidKey.class,offset,72));
        for(AEFluidKey key:keys){
            NBTTagCompound n=offer(key,amount,true);
            if(!n.isEmpty()&&accept.test(n))return n;
        }
        return empty();
    }
    @Override NBTTagCompound withdraw(int amount,boolean simulate,NBTTagCompound chosen){
        AEFluidKey key=chosen.isEmpty()?fixed:key(chosen);
        return key==null?empty():offer(key,amount,simulate);
    }
    @Override int deposit(NBTTagCompound parcel,int amount,boolean simulate){
        AEFluidKey k=key(parcel);
        return k==null?0:network.transfer(k,amount,true,simulate);
    }
}
