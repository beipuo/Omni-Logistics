package dev.jiuqian.omni.integration.ae2s;

import ae2.api.config.Actionable;
import ae2.api.networking.energy.IEnergySource;
import ae2.api.networking.security.IActionSource;
import ae2.api.stacks.AEKey;
import ae2.api.stacks.AEKeyType;
import ae2.api.storage.MEStorage;
import ae2.api.storage.StorageHelper;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;

/** Real Supergiant powered helpers, fake inventory, power source and key. No game bootstrap. */
public final class NativePowerProbe {
    private static final ResourceLocation ID = new ResourceLocation("omnilogistics", "test");
    private static final ITextComponent NAME = new TextComponentString("test");
    private static final AEKeyType TYPE = new AEKeyType(ID, TestKey.class, NAME) {
        @Override public int getAmountPerOperation() { return 1; }
        @Override public AEKey readFromPacket(PacketBuffer data) { throw new UnsupportedOperationException(); }
        @Override public AEKey loadKeyFromTag(NBTTagCompound data) { throw new UnsupportedOperationException(); }
    };

    private static final class TestKey extends AEKey {
        @Override protected ITextComponent computeDisplayName() { return NAME; }
        @Override public AEKeyType getType() { return TYPE; }
        @Override public AEKey dropSecondary() { return this; }
        @Override public NBTTagCompound toTag() { throw new UnsupportedOperationException(); }
        @Override public Object getPrimaryKey() { return ID; }
        @Override public ResourceLocation getId() { return ID; }
        @Override public void writeToPacket(PacketBuffer data) { throw new UnsupportedOperationException(); }
        @Override public Object getReadOnlyStack() { return this; }
        @Override public NBTBase get(String name) { return null; }
    }

    private static final AEKey KEY = new TestKey();
    private static final IActionSource SOURCE = IActionSource.ofMachine(() -> null);

    private static final class Inventory implements MEStorage {
        long held;
        @Override public ITextComponent getDescription() { return NAME; }
        @Override public long insert(AEKey key, long amount, Actionable mode, IActionSource source) {
            if (key != KEY || source != SOURCE) throw new AssertionError("identity changed");
            long n = Math.min(10 - held, amount);
            if (mode == Actionable.MODULATE) held += n;
            return n;
        }
        @Override public long extract(AEKey key, long amount, Actionable mode, IActionSource source) {
            if (key != KEY || source != SOURCE) throw new AssertionError("identity changed");
            long n = Math.min(held, amount);
            if (mode == Actionable.MODULATE) held -= n;
            return n;
        }
    }

    public static void main(String[] args) {
        Inventory inv = new Inventory();
        double[] power = {12};
        IEnergySource energy = (requested, mode, multiplier) -> {
            double n = Math.min(power[0], requested);
            if (mode == Actionable.MODULATE) power[0] -= n;
            return n;
        };
        AeTransfer.Operation put = (n, mode) -> StorageHelper.poweredInsert(energy, inv, KEY, n, SOURCE, mode);
        AeTransfer.Operation take = (n, mode) -> StorageHelper.poweredExtraction(energy, inv, KEY, n, SOURCE, mode);
        if (AeTransfer.run(16, true, put) != 10 || power[0] != 12 || inv.held != 0) throw new AssertionError("preview insert");
        if (AeTransfer.run(16, false, put) != 10 || power[0] != 2 || inv.held != 10) throw new AssertionError("insert");
        if (AeTransfer.run(10, true, take) != 2 || power[0] != 2 || inv.held != 10) throw new AssertionError("preview extract");
        if (AeTransfer.run(10, false, take) != 2 || power[0] != 0 || inv.held != 8) throw new AssertionError("extract");
        if (AeTransfer.run(1, false, take) != 0 || inv.held != 8) throw new AssertionError("unpowered extract");
        if (AeTransfer.run(1, false, put) != 0 || inv.held != 8) throw new AssertionError("unpowered insert");
        System.out.println("AE2S native powered helpers: 6 scenarios passed");
    }
}
