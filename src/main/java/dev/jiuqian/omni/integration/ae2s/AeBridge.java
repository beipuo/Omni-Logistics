package dev.jiuqian.omni.integration.ae2s;

import ae2.api.stacks.AEItemKey;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.items.IItemHandler;

import java.util.UUID;

/**
 * One exact key on one exposed AE2 Supergiant node. Internal server-side view only;
 * never expose this as a public capability or retain it across ticks.
 */
public final class AeBridge implements IItemHandler {
    private final AeNetwork network;
    private final AEItemKey key;

    private AeBridge(AeNetwork network, AEItemKey key) {
        this.network = network;
        this.key = key;
    }

    /** Only call in explicit AE mode when mod id ae2 is present. Null means denied. */
    public static IItemHandler open(TileEntity tile, EnumFacing face, UUID owner, ItemStack sample) {
        if (sample == null || sample.isEmpty()) return null;
        AeNetwork network = AeNetwork.open(tile, face, owner);
        if (network == null) return null;
        AEItemKey key = AEItemKey.of(sample.copy());
        if (key == null || !exact(key, sample)) return null;
        return new AeBridge(network, key);
    }

    /** Read-only answer for placement checks; does not expose inventory or create a node. */
    public static boolean hasAccess(TileEntity tile, EnumFacing face, UUID owner) {
        return AeNetwork.open(tile, face, owner) != null;
    }

    public static IItemHandler openAny(TileEntity tile,EnumFacing face,UUID owner,int offset) {
        AeNetwork grid=AeNetwork.open(tile,face,owner);
        return grid==null?null:new ReadPage(grid,grid.keys(AEItemKey.class,offset,64));
    }
    private record ReadPage(AeNetwork network,java.util.List<AEItemKey> keys) implements IItemHandler {
        public int getSlots(){return keys.size();}
        public int getSlotLimit(int slot){return slot<0||slot>=keys.size()?0:keys.get(slot).getMaxStackSize();}
        public boolean isItemValid(int slot,ItemStack stack){return false;}
        public ItemStack insertItem(int slot,ItemStack stack,boolean simulate){return stack;}
        public ItemStack getStackInSlot(int slot){
            if(slot<0||slot>=keys.size())return ItemStack.EMPTY;
            AEItemKey key=keys.get(slot);int available=network.stock(key);
            return available<=0?ItemStack.EMPTY:key.toStack(Math.min(available,key.getMaxStackSize()));
        }
        public ItemStack extractItem(int slot,int amount,boolean simulate){
            if(slot<0||slot>=keys.size()||amount<=0)return ItemStack.EMPTY;
            AEItemKey key=keys.get(slot);
            int got=network.transfer(key,Math.min(amount,key.getMaxStackSize()),false,simulate);
            return got>0?key.toStack(got):ItemStack.EMPTY;
        }
    }
    private static AeNetwork nativeGrid(IItemHandler handle){
        return handle instanceof AeBridge a?a.network:handle instanceof ReadPage p?p.network:null;
    }
    /** -2 denotes a non-AE capability; -1 is unknown/refused native stock. */
    public static int nativeStock(IItemHandler handle,ItemStack candidate,boolean unrestricted){
        if(handle instanceof AeBridge a)return a.stock(candidate);
        if(!(handle instanceof ReadPage p))return -2;
        if(!unrestricted)return -1;
        AEItemKey key=AEItemKey.of(candidate);
        return key!=null&&exact(key,candidate)?p.network.stock(key):-1;
    }
    public static boolean virtualCatalogue(IItemHandler handle){return handle instanceof ReadPage;}

    /** Different cables may be faces of the same underlying inventory. */
    public static boolean sameGrid(IItemHandler first,IItemHandler second){
        AeNetwork a=nativeGrid(first),b=nativeGrid(second);
        return a!=null&&b!=null&&a.storageIdentity()==b.storageIdentity();
    }

    private static boolean exact(AEItemKey key, ItemStack candidate) {
        if (candidate.isEmpty() || !key.matches(candidate)) return false;
        ItemStack restored = key.toStack(1);
        return ItemStack.areItemsEqual(restored, candidate)
                && ItemStack.areItemStackTagsEqual(restored, candidate)
                && restored.areCapsCompatible(candidate);
    }

    public int stock(ItemStack candidate) {
        return candidate == null || !exact(key, candidate) ? -1 : network.stock(key);
    }

    public int previewWhole(ItemStack sample,int count,boolean insert){
        return exact(key,sample)?network.transfer(key,count,insert,true):0;
    }

    /** The recipe journal owns the quantity separately from its one-item sample. */
    public int commitWhole(ItemStack sample,int count,boolean insert){
        return exact(key,sample)?network.transfer(key,count,insert,false):0;
    }

    private int move(int requested, boolean insert, boolean simulate) {
        return network.transfer(key, Math.min(requested, key.getMaxStackSize()), insert, simulate);
    }

    @Override public int getSlots() { return 1; }

    @Override public int getSlotLimit(int slot) { return slot == 0 ? key.getMaxStackSize() : 0; }

    @Override public boolean isItemValid(int slot, ItemStack stack) {
        return slot == 0 && exact(key, stack);
    }

    @Override public ItemStack getStackInSlot(int slot) {
        return extractItem(slot, getSlotLimit(slot), true);
    }

    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (slot != 0 || amount <= 0) return ItemStack.EMPTY;
        int moved = move(amount, false, simulate);
        return moved == 0 ? ItemStack.EMPTY : key.toStack(moved);
    }

    @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (!isItemValid(slot, stack)) return stack;
        int accepted = move(stack.getCount(), true, simulate);
        if (accepted == 0) return stack;
        if (accepted == stack.getCount()) return ItemStack.EMPTY;
        ItemStack remainder = stack.copy();
        remainder.setCount(stack.getCount() - accepted);
        return remainder;
    }
}
