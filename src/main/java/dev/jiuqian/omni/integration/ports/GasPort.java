package dev.jiuqian.omni.integration.ports;

import mekanism.api.Action;
import mekanism.api.gas.Gas;
import mekanism.api.gas.GasRegistry;
import mekanism.api.gas.GasStack;
import mekanism.api.gas.IExtendedGasHandler;
import mekanism.api.gas.IGasHandler;
import mekanism.api.gas.ISidedGasHandler;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Isolate optional Mekanism CE linkage behind Loader.isModLoaded. */
final class GasPort extends ResourcePort {
    private final Supplier<IGasHandler> endpoint;
    private final EnumFacing face;
    private final String selectedId;
    private final BooleanSupplier check;
    private final int[] tanks;

    private GasPort(Supplier<IGasHandler> endpoint, EnumFacing face, BooleanSupplier live, String selectedId,int[] tanks) {
        super(GAS, live);
        this.endpoint = endpoint;
        this.face = face;
        this.selectedId = selectedId;
        this.check=live;this.tanks=tanks.clone();
    }

    static ResourcePort open(TileEntity tile, EnumFacing face, BooleanSupplier live, String selectedId) {
        var cap = Capabilities.GAS_HANDLER_CAPABILITY;
        return cap == null || tile.getCapability(cap, face) == null ? null
                : new GasPort(() -> tile.getCapability(cap, face), face, live, selectedId,new int[0]);
    }

    @Override Object storageIdentity(){return check.getAsBoolean()?endpoint.get():null;}
    @Override public ResourcePort restrictSlots(int[] selection) {
        if(selection.length==0)return this;
        return check.getAsBoolean()&&endpoint.get() instanceof IExtendedGasHandler
                ? new GasPort(endpoint,face,check,selectedId,selection):null;
    }
    private int size(IExtendedGasHandler h){
        return h instanceof ISidedGasHandler s?s.getCountGasTanks(face):h.getCountGasTanks();
    }
    private GasStack contents(IExtendedGasHandler h,int i){
        return h instanceof ISidedGasHandler s?s.getGasInTank(i,face):h.getGasInTank(i);
    }
    @Override public int visibleTanks(){
        return check.getAsBoolean()&&endpoint.get() instanceof IExtendedGasHandler h?Math.max(0,size(h)):0;
    }
    @Override public String gasInTank(int index){
        if(!check.getAsBoolean()||!(endpoint.get() instanceof IExtendedGasHandler h)||index<0||index>=size(h))return "";
        GasStack gas=contents(h,index);
        return gas==null||gas.amount<=0?"":gas.getGas().getName();
    }
    @Override public int stock(NBTTagCompound parcel){
        var h=check.getAsBoolean()?endpoint.get():null;
        if(h==null)return -1;
        String id=parcel.getString("Id");long count=0;
        if(h instanceof IExtendedGasHandler x){
            int n=size(x);
            if(tanks.length==0&&n>512)return -1;
            if(tanks.length>0)for(int i:tanks){
                if(i<0||i>=n)continue;
                GasStack k=contents(x,i);
                if(k!=null&&id.equals(k.getGas().getName()))count+=Math.max(k.amount,0);
            }else for(int i=0;i<n;i++){
                GasStack k=contents(x,i);
                if(k!=null&&id.equals(k.getGas().getName()))count+=Math.max(k.amount,0);
            }
        }else{
            int n=h.getLegacyTankCount();
            if(n<=0||n>512)return -1;
            for(int i=0;i<n;i++){
                GasStack current=h.getLegacyGasInTank(i);
                if(current!=null&&id.equals(current.getGas().getName()))count+=Math.max(0,current.amount);
            }
        }
        return (int)Math.min(Integer.MAX_VALUE,count);
    }
    @Override NBTTagCompound preview(int amount,java.util.function.Predicate<NBTTagCompound> desirable,
                                     java.util.List<String> suggested) {
        NBTTagCompound ordinary=super.preview(amount,desirable,suggested);
        if(!ordinary.isEmpty()) return ordinary;
        if(!selectedId.isEmpty()||!check.getAsBoolean()||!(endpoint.get() instanceof IExtendedGasHandler h))return empty();
        // A blocked first gas must not prevent another matching tank from being considered.
        var candidates=new java.util.LinkedHashSet<String>();
        for(String id:suggested)if(candidates.size()<12)candidates.add(id);
        int n=Math.min(64,size(h));
        for(int i=0;i<n;i++){
            GasStack current=contents(h,i);
            if(current!=null&&current.amount>0)candidates.add(current.getGas().getName());
        }
        for(String id:candidates){
            NBTTagCompound key=makeParcel(GAS,id,amount,null);
            NBTTagCompound offer=withdraw(amount,true,key);
            if(!offer.isEmpty() && matches(key,offer) && desirable.test(offer)) return offer;
        }
        return empty();
    }

    @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
        // Do not execute unkeyed extraction against a legacy-only source.
        IGasHandler handler = endpoint.get();
        if (!(handler instanceof IExtendedGasHandler extended)) return empty();
        String id = chosen.isEmpty() ? selectedId : chosen.getString("Id");
        GasStack result;
        if(tanks.length>0){
            int n=size(extended);
            for(int index:tanks){
                if(index<0||index>=n)continue;
                GasStack current=contents(extended,index);
                if(current==null||current.amount<=0||!id.isEmpty()&&!id.equals(current.getGas().getName())
                        ||!handler.canDrawGas(face,current.getGas()))continue;
                Action action=simulate?Action.SIMULATE:Action.EXECUTE;
                GasStack actual=extended instanceof ISidedGasHandler s?s.extractGas(index,amount,face,action)
                        :extended.extractGas(index,amount,action);
                if(actual==null)continue;
                checked(actual.amount,amount);
                if(actual.amount>0)return makeParcel(GAS,actual.getGas().getName(),actual.amount,null);
            }
            return empty();
        }
        if (id.isEmpty()) {
            result=extended instanceof ISidedGasHandler sided?sided.extractGas(amount,face,Action.SIMULATE)
                    :extended.extractGas(amount,Action.SIMULATE);
        } else {
            Gas gas = GasRegistry.getGas(id);
            if (gas == null || !id.equals(gas.getName()) || !handler.canDrawGas(face, gas)) return empty();
            GasStack exact = new GasStack(gas, amount);
            Action action = simulate ? Action.SIMULATE : Action.EXECUTE;
            result = extended instanceof ISidedGasHandler sided
                    ? sided.extractGas(exact, face, action)
                    : extended.extractGas(exact, action);
            if (simulate && result != null && !result.isGasEqual(gas)) return empty();
        }
        if (result == null) return empty();
        checked(result.amount, amount);
        if (result.amount == 0) return empty();
        return makeParcel(GAS, result.getGas().getName(), result.amount, null);
    }

    @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
        String id = parcel.getString("Id");
        if (!selectedId.isEmpty() && !selectedId.equals(id)) return 0;
        IGasHandler handler = endpoint.get();
        Gas gas = GasRegistry.getGas(id);
        if (handler == null || gas == null || !id.equals(gas.getName()) || !handler.canReceiveGas(face, gas)) return 0;
        if(tanks.length>0){
            if(!(handler instanceof IExtendedGasHandler h))return 0;
            int n=size(h);
            for(int index:tanks){
                if(index<0||index>=n)continue;
                GasStack left=h instanceof ISidedGasHandler s?s.insertGas(index,new GasStack(gas,amount),face,
                        simulate?Action.SIMULATE:Action.EXECUTE):h.insertGas(index,new GasStack(gas,amount),simulate?Action.SIMULATE:Action.EXECUTE);
                if(left!=null&&!left.isGasEqual(gas))throw new IllegalStateException("Unexpected gas residue");
                int moved=amount-checked(left==null?0:left.amount,amount);
                if(moved>0)return moved; // only one external commit per acknowledgment
            }
            return 0;
        }
        if(handler instanceof ISidedGasHandler sided){
            GasStack rest=sided.insertGas(new GasStack(gas,amount),face,simulate?Action.SIMULATE:Action.EXECUTE);
            if(rest!=null&&!rest.isGasEqual(gas))throw new IllegalStateException("Unexpected gas residue");
            return amount-checked(rest==null?0:rest.amount,amount);
        }
        return handler.receiveGas(face,new GasStack(gas,amount),!simulate);
    }
}
