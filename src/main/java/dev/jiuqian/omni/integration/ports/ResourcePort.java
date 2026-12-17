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
import java.util.function.Supplier;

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
        return open(tile,face,owner,medium,ae,resource,0);
    }
    public static ResourcePort open(TileEntity tile, EnumFacing face, UUID owner, int medium,
                                    boolean ae, String resource,int offset) {
        if (face == null || owner == null || (owner.getMostSignificantBits() == 0
                && owner.getLeastSignificantBits() == 0) || tile == null
                || !(tile.getWorld() instanceof WorldServer world)) return null;
        BooleanSupplier live = () -> world.isCallingFromMinecraftThread() && tile.getWorld() == world
                && !tile.isInvalid() && world.isBlockLoaded(tile.getPos(), false)
                && world.getTileEntity(tile.getPos()) == tile;
        if (!live.getAsBoolean()) return null;
        String selectedId = resource == null ? "" : resource;
        if (ae) return medium == FLUID && Loader.isModLoaded("ae2")
                ? AeFluidPort.open(tile, face, owner, selectedId,offset) : null;
        return switch (medium) {
            case FLUID -> {
                var cap = CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY;
                yield cap == null || tile.getCapability(cap, face) == null ? null
                        : fluid(() -> tile.getCapability(cap, face), live, selectedId);
            }
            case ENERGY -> {
                var cap = CapabilityEnergy.ENERGY;
                yield cap == null || tile.getCapability(cap, face) == null ? null
                        : energy(() -> tile.getCapability(cap, face), live);
            }
            case GAS -> Loader.isModLoaded("mekanism") ? GasPort.open(tile, face, live, selectedId) : null;
            default -> null;
        };
    }

    public final NBTTagCompound peek(int amount) {
        return peek(amount,p -> true,java.util.List.of());
    }

    public final NBTTagCompound peek(int amount, java.util.function.Predicate<NBTTagCompound> desirable,
                                    java.util.List<String> suggested) {
        selected = empty();
        if (amount <= 0 || !live.getAsBoolean()) return empty();
        selected = observed(preview(amount,desirable,suggested),amount).copy();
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

    /** Unknown stock returns -1; callers with an upper/floor rule fail closed. */
    public int stock(NBTTagCompound parcel){return -1;}
    /** Unknown binding cannot be replaced by whole-side access. */
    public ResourcePort restrictSlots(int[] slots){return slots.length==0?this:null;}
    public final int exactPreview(NBTTagCompound key,int limit){
        int n=Math.min(count(key),limit);
        if(n<=0||!live.getAsBoolean())return 0;
        NBTTagCompound sample=observed(withdraw(n,true,key),n);
        return matches(key,sample)?count(sample):0;
    }
    public final NBTTagCompound takeExact(NBTTagCompound key,int limit){
        int n=exactPreview(key,limit);
        return n<=0||!live.getAsBoolean()?empty():observed(withdraw(n,false,key),n);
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
        return send(parcel, Integer.MAX_VALUE);
    }

    /** Try at most limit from this parcel and return the entire undelivered remainder. */
    public final NBTTagCompound send(NBTTagCompound parcel, int limit) {
        if (parcel == null || parcel.isEmpty()) return empty();
        int amount = count(parcel);
        int requested = Math.min(amount, limit);
        if (requested <= 0 || !live.getAsBoolean()) return parcel.copy();
        int accepted = checked(deposit(parcel, requested, false), requested);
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

    NBTTagCompound preview(int amount,java.util.function.Predicate<NBTTagCompound> desirable,java.util.List<String> suggested) {
        NBTTagCompound offer=observed(withdraw(amount,true,empty()),amount);
        return !offer.isEmpty() && desirable.test(offer) ? offer : empty();
    }

    abstract NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen);
    abstract int deposit(NBTTagCompound parcel, int amount, boolean simulate);

    final NBTTagCompound observed(NBTTagCompound parcel, int requested) {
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

    private static ResourcePort fluid(Supplier<IFluidHandler> endpoint, BooleanSupplier live, String selectedId) {
        return new ResourcePort(FLUID, live) {
            @Override NBTTagCompound preview(int amount,java.util.function.Predicate<NBTTagCompound> desirable,
                                             java.util.List<String> suggested) {
                NBTTagCompound ordinary=super.preview(amount,desirable,suggested);
                if(!ordinary.isEmpty()) return ordinary;
                IFluidHandler handler=endpoint.get();
                if(handler==null) return empty();
                var tanks=handler.getTankProperties();
                if(tanks!=null) for(int i=0;i<Math.min(tanks.length,16);i++) {
                    if(tanks[i]==null) continue;
                    FluidStack contents=tanks[i].getContents();
                    if(contents==null || contents.amount<=0) continue;
                    String id=FluidRegistry.getFluidName(contents);
                    if(id==null || !selectedId.isEmpty() && !selectedId.equals(id)) continue;
                    NBTTagCompound key=makeParcel(FLUID,id,amount,contents.tag);
                    NBTTagCompound offer=observed(withdraw(amount,true,key),amount);
                    if(!offer.isEmpty() && matches(key,offer) && desirable.test(offer)) return offer;
                }
                for (String id:suggested.stream().limit(12).toList()) {
                    if(!selectedId.isEmpty() && !selectedId.equals(id)) continue;
                    NBTTagCompound key=makeParcel(FLUID,id,amount,null);
                    NBTTagCompound offer=observed(withdraw(amount,true,key),amount);
                    if(!offer.isEmpty() && matches(key,offer) && desirable.test(offer)) return offer;
                }
                return empty();
            }
            @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
                IFluidHandler handler = endpoint.get();
                if (handler == null) return empty();
                FluidStack result;
                if (chosen.isEmpty()) {
                    result = selectedId.isEmpty() ? handler.drain(amount, false)
                            : previewFluid(handler, selectedId, amount);
                } else {
                    FluidStack exact = fluidStack(chosen, amount);
                    result = exact == null ? null : handler.drain(exact, !simulate);
                }
                if (result == null) return empty();
                checked(result.amount, amount);
                if (result.amount == 0) return empty();
                return makeParcel(FLUID, FluidRegistry.getFluidName(result), result.amount, result.tag);
            }

            @Override public int stock(NBTTagCompound parcel){
                IFluidHandler handler=live.getAsBoolean()?endpoint.get():null;
                FluidStack key=fluidStack(parcel,1);
                if(handler==null||key==null)return -1;
                var props=handler.getTankProperties();
                if(props==null||props.length==0||props.length>512)return -1;
                long stock=0;
                for(var tank:props)if(tank!=null){
                    FluidStack stack=tank.getContents();
                    if(stack!=null&&key.isFluidEqual(stack))stock+=Math.max(stack.amount,0);
                }
                return (int)Math.min(Integer.MAX_VALUE,stock);
            }
            @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
                IFluidHandler handler = endpoint.get();
                if (handler == null || (!selectedId.isEmpty() && !selectedId.equals(parcel.getString("Id")))) return 0;
                FluidStack stack = fluidStack(parcel, amount);
                return stack == null ? 0 : handler.fill(stack, !simulate);
            }
        };
    }

    /** Tank properties are only used to discover variants, never to promise a drain. */
    private static FluidStack previewFluid(IFluidHandler handler, String id, int amount) {
        var fluid = FluidRegistry.getFluid(id);
        if (fluid == null || !id.equals(FluidRegistry.getFluidName(fluid))) return null;
        var tanks = handler.getTankProperties();
        if (tanks != null) for (var tank : tanks) {
            if (tank == null) continue;
            FluidStack contents = tank.getContents();
            if (contents == null || contents.amount <= 0 || contents.getFluid() != fluid) continue;
            FluidStack key = new FluidStack(fluid, amount, contents.tag == null ? null : contents.tag.copy());
            FluidStack result = handler.drain(key.copy(), false);
            if (result != null && result.amount != 0 && result.isFluidEqual(key)) return result;
        }
        // A handler can implement keyed drain without advertising detailed tank properties.
        FluidStack plain = new FluidStack(fluid, amount);
        FluidStack result = handler.drain(plain.copy(), false);
        return result != null && result.isFluidEqual(plain) ? result : null;
    }

    private static FluidStack fluidStack(NBTTagCompound parcel, int amount) {
        var fluid = FluidRegistry.getFluid(parcel.getString("Id"));
        return fluid == null ? null : new FluidStack(fluid, amount,
                parcel.hasKey("Tag") ? parcel.getCompoundTag("Tag").copy() : null);
    }

    private static ResourcePort energy(Supplier<IEnergyStorage> endpoint, BooleanSupplier live) {
        return new ResourcePort(ENERGY, live) {
            @Override public int stock(NBTTagCompound parcel){
                IEnergyStorage h=live.getAsBoolean()?endpoint.get():null;
                return h==null?-1:Math.max(0,h.getEnergyStored());
            }
            @Override NBTTagCompound withdraw(int amount, boolean simulate, NBTTagCompound chosen) {
                IEnergyStorage handler = endpoint.get();
                int got = handler != null && handler.canExtract() ? checked(handler.extractEnergy(amount, simulate), amount) : 0;
                return got == 0 ? empty() : makeParcel(ENERGY, null, got, null);
            }

            @Override int deposit(NBTTagCompound parcel, int amount, boolean simulate) {
                IEnergyStorage handler = endpoint.get();
                return handler != null && handler.canReceive() ? handler.receiveEnergy(amount, simulate) : 0;
            }
        };
    }
}
