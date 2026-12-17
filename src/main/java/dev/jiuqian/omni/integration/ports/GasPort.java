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

/** Isolate optional Mekanism CE linkage behind Loader.isModLoaded. */
final class GasPort extends ResourcePort {
    private final IGasHandler handler;
    private final EnumFacing face;

    private GasPort(IGasHandler handler, EnumFacing face, BooleanSupplier live) {
        super(GAS, live);
        this.handler = handler;
        this.face = face;
    }

    static ResourcePort open(TileEntity tile, EnumFacing face, BooleanSupplier live) {
        var cap = Capabilities.GAS_HANDLER_CAPABILITY;
        var handler = cap == null ? null : tile.getCapability(cap, face);
        return handler == null ? null : new GasPort(handler, face, live);
    }

    static ResourcePort of(IGasHandler handler, EnumFacing face, BooleanSupplier live) {
        return new GasPort(handler, face, live);
    }

    @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
        // Do not execute unkeyed extraction against a legacy-only source.
        if (!(handler instanceof IExtendedGasHandler extended)) return empty();
        GasStack result;
        if (chosen.isEmpty()) {
            result = handler.drawGas(face, amount, false);
        } else {
            Gas gas = GasRegistry.getGas(chosen.getString("Id"));
            if (gas == null || !handler.canDrawGas(face, gas)) return empty();
            GasStack exact = new GasStack(gas, amount);
            Action action = simulate ? Action.SIMULATE : Action.EXECUTE;
            result = extended instanceof ISidedGasHandler sided
                    ? sided.extractGas(exact, face, action)
                    : extended.extractGas(exact, action);
        }
        if (result == null) return empty();
        checked(result.amount, amount);
        if (result.amount == 0) return empty();
        return makeParcel(GAS, result.getGas().getName(), result.amount, null);
    }

    @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
        Gas gas = GasRegistry.getGas(parcel.getString("Id"));
        if (gas == null || !handler.canReceiveGas(face, gas)) return 0;
        return handler.receiveGas(face, new GasStack(gas, amount), !simulate);
    }
}
