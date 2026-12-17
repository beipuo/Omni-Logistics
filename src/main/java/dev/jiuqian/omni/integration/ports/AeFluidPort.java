package dev.jiuqian.omni.integration.ports;

import ae2.api.stacks.AEFluidKey;
import dev.jiuqian.omni.integration.ae2s.AeNetwork;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import java.util.UUID;

/** Only plain, exact registry-keyed fluids; explicit AE mode never falls back. */
final class AeFluidPort extends ResourcePort {
    private final AeNetwork network;
    private final AEFluidKey key;
    private final String id;

    private AeFluidPort(AeNetwork network, AEFluidKey key, String id) {
        super(FLUID, () -> true); // AeNetwork checks node identity and authorization on each operation.
        this.network = network;
        this.key = key;
        this.id = id;
    }

    static ResourcePort open(TileEntity tile, EnumFacing face, UUID owner, String id) {
        if (id == null || id.isEmpty()) return null;
        var fluid = FluidRegistry.getFluid(id);
        if (fluid == null || !id.equals(FluidRegistry.getFluidName(fluid))) return null;
        var network = AeNetwork.open(tile, face, owner);
        if (network == null) return null;
        var plain = new FluidStack(fluid, 1);
        AEFluidKey key = AEFluidKey.of(plain);
        if (key == null || !key.matches(plain) || key.toStack(1).tag != null) return null;
        return new AeFluidPort(network, key, id);
    }

    @Override Object storageIdentity() { return network.storageIdentity(); }

    @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
        int moved = network.transfer(key, amount, false, simulate);
        return moved > 0 ? makeParcel(FLUID, id, moved, null) : empty();
    }

    @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
        if (!id.equals(parcel.getString("Id")) || parcel.hasKey("Tag")) return 0;
        return network.transfer(key, amount, true, simulate);
    }
}
