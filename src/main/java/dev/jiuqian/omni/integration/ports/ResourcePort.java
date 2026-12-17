package dev.jiuqian.omni.integration.ports;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.Loader;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Internal sided server-only endpoint, resolved anew for each dispatch. */
public abstract class ResourcePort {
    public static final int FLUID = 1;
    public static final int ENERGY = 2;
    public static final int GAS = 3;

    private final int medium;
    private final BooleanSupplier live;
    private NBTTagCompound selected;

    ResourcePort(int medium, BooleanSupplier live) {
        this.medium = medium;
        this.live = live;
    }

    public static ResourcePort open(TileEntity tile, EnumFacing face, UUID owner, int medium,
                                    boolean ae, ItemStack sample) {
        return open(tile, face, owner, medium, ae, "");
    }

    public static ResourcePort open(TileEntity tile, EnumFacing face, UUID owner, int medium,
                                    boolean ae, String resource) {
        if (face == null || owner == null || (owner.getMostSignificantBits() == 0
                && owner.getLeastSignificantBits() == 0) || tile == null
                || !(tile.getWorld() instanceof WorldServer world)) return null;
        BooleanSupplier live = () -> world.isCallingFromMinecraftThread() && tile.getWorld() == world
                && !tile.isInvalid() && world.isBlockLoaded(tile.getPos(), false)
                && world.getTileEntity(tile.getPos()) == tile;
        if (!live.getAsBoolean()) return null;
        if (ae) return medium == FLUID && Loader.isModLoaded("ae2")
                ? AeFluidPort.open(tile, face, owner, resource) : null;
        return switch (medium) {
            case FLUID -> {
                var cap = CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY;
                var handler = cap == null ? null : tile.getCapability(cap, face);
                yield handler == null ? null : fluid(handler, live);
            }
            case ENERGY -> {
                var cap = CapabilityEnergy.ENERGY;
                var handler = cap == null ? null : tile.getCapability(cap, face);
                yield handler == null ? null : energy(handler, live);
            }
            case GAS -> Loader.isModLoaded("mekanism") ? GasPort.open(tile, face, live) : null;
            default -> null;
        };
    }

    public final NBTTagCompound peek(int amount) {
        selected = empty();
        if (amount <= 0 || !live.getAsBoolean()) return empty();
        selected = observed(withdraw(amount, true, empty()), amount).copy();
        return selected.copy();
    }

    public final NBTTagCompound take(int amount) {
        NBTTagCompound chosen = selected;
        selected = empty();
        if (amount <= 0 || count(chosen) == 0 || !live.getAsBoolean()) return empty();
        int requested = Math.min(amount, count(chosen));
        // Preserve the actual returned key and amount even if a third-party source returns a different key.
        return observed(withdraw(requested, false, chosen), requested).copy();
    }

    public final int count(NBTTagCompound parcel) {
        return parcelCount(medium, parcel);
    }

    /** Does not consult registries, so an unknown resource can remain in persisted escrow. */
    public static int parcelCount(int medium, NBTTagCompound parcel) {
        if (parcel == null || medium < FLUID || medium > GAS || !parcel.hasKey("Type", NBT.TAG_INT)
                || parcel.getInteger("Type") != medium || !parcel.hasKey("Amount", NBT.TAG_INT)) return 0;
        if (medium != ENERGY && (!parcel.hasKey("Id", NBT.TAG_STRING) || parcel.getString("Id").isEmpty())) return 0;
        if (medium == ENERGY && parcel.hasKey("Id")) return 0;
        if (parcel.hasKey("Tag") && (medium != FLUID || !parcel.hasKey("Tag", NBT.TAG_COMPOUND))) return 0;
        return Math.max(0, parcel.getInteger("Amount"));
    }

    public final boolean matches(NBTTagCompound a, NBTTagCompound b) {
        return sameParcelKey(medium, a, b);
    }

    public static boolean sameParcelKey(int medium, NBTTagCompound a, NBTTagCompound b) {
        return parcelCount(medium, a) > 0 && parcelCount(medium, b) > 0
                && a.getString("Id").equals(b.getString("Id"))
                && Objects.equals(a.getTag("Tag"), b.getTag("Tag"));
    }

    public final int space(NBTTagCompound offer, int amount) {
        int requested = Math.min(amount, count(offer));
        if (requested <= 0 || !live.getAsBoolean()) return 0;
        return checked(deposit(offer, requested, true), requested);
    }

    public final NBTTagCompound send(NBTTagCompound parcel) {
        if (parcel == null || parcel.isEmpty()) return empty();
        int amount = count(parcel);
        if (amount <= 0 || !live.getAsBoolean()) return parcel.copy();
        int accepted = checked(deposit(parcel, amount, false), amount);
        if (accepted == amount) return empty();
        NBTTagCompound residue = parcel.copy();
        residue.setInteger("Amount", amount - accepted);
        return residue;
    }

    Object storageIdentity() { return null; }

    public static boolean sameGrid(ResourcePort first, ResourcePort second) {
        if (first == null || second == null) return false;
        Object identity = first.storageIdentity();
        return identity != null && identity == second.storageIdentity();
    }

    abstract NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen);
    abstract int deposit(NBTTagCompound parcel, int amount, boolean simulate);

    private NBTTagCompound observed(NBTTagCompound parcel, int requested) {
        if (parcel.isEmpty()) return parcel;
        if (count(parcel) == 0) throw new IllegalStateException("Malformed resource parcel returned");
        checked(count(parcel), requested);
        return parcel;
    }

    static int checked(int transferred, int requested) {
        if (transferred < 0 || transferred > requested) {
            throw new IllegalStateException("Capability returned " + transferred + " for " + requested);
        }
        return transferred;
    }

    static NBTTagCompound empty() {
        return new NBTTagCompound();
    }

    static NBTTagCompound makeParcel(int medium, String id, int amount, NBTTagCompound tag) {
        NBTTagCompound result = empty();
        result.setInteger("Type", medium);
        result.setInteger("Amount", amount);
        if (id != null) result.setString("Id", id);
        if (tag != null) result.setTag("Tag", tag.copy());
        if (parcelCount(medium, result) <= 0) throw new IllegalStateException("Invalid capability resource");
        return result;
    }

    static ResourcePort fluid(IFluidHandler handler, BooleanSupplier live) {
        return new ResourcePort(FLUID, live) {
            @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
                FluidStack result;
                if (chosen.isEmpty()) {
                    result = handler.drain(amount, false);
                } else {
                    FluidStack exact = fluidStack(chosen, amount);
                    result = exact == null ? null : handler.drain(exact, !simulate);
                }
                if (result == null) return empty();
                checked(result.amount, amount);
                if (result.amount == 0) return empty();
                return makeParcel(FLUID, FluidRegistry.getFluidName(result), result.amount, result.tag);
            }

            @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
                FluidStack stack = fluidStack(parcel, amount);
                return stack == null ? 0 : handler.fill(stack, !simulate);
            }
        };
    }

    private static FluidStack fluidStack(NBTTagCompound parcel, int amount) {
        var fluid = FluidRegistry.getFluid(parcel.getString("Id"));
        return fluid == null ? null : new FluidStack(fluid, amount,
                parcel.hasKey("Tag") ? parcel.getCompoundTag("Tag").copy() : null);
    }

    static ResourcePort energy(IEnergyStorage handler, BooleanSupplier live) {
        return new ResourcePort(ENERGY, live) {
            @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
                int got = handler.canExtract() ? checked(handler.extractEnergy(amount, simulate), amount) : 0;
                return got == 0 ? empty() : makeParcel(ENERGY, null, got, null);
            }

            @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
                return handler.canReceive() ? handler.receiveEnergy(amount, simulate) : 0;
            }
        };
    }
}
