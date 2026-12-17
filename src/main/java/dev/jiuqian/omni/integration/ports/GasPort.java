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

    private GasPort(Supplier<IGasHandler> endpoint, EnumFacing face, BooleanSupplier live, String selectedId) {
        super(GAS, live);
        this.endpoint = endpoint;
        this.face = face;
        this.selectedId = selectedId;
    }

    static ResourcePort open(TileEntity tile, EnumFacing face, BooleanSupplier live, String selectedId) {
        var cap = Capabilities.GAS_HANDLER_CAPABILITY;
        return cap == null || tile.getCapability(cap, face) == null ? null
                : new GasPort(() -> tile.getCapability(cap, face), face, live, selectedId);
    }

    @Override NBTTagCompound preview(int amount,java.util.function.Predicate<NBTTagCompound> desirable,
                                     java.util.List<String> suggested) {
        NBTTagCompound ordinary=super.preview(amount,desirable,suggested);
        if(!ordinary.isEmpty()) return ordinary;
        for (String id:suggested.stream().limit(12).toList()) {
            if(!selectedId.isEmpty() && !selectedId.equals(id)) continue;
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
        if (id.isEmpty()) {
            result = handler.drawGas(face, amount, false);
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
        return handler.receiveGas(face, new GasStack(gas, amount), !simulate);
    }
}
