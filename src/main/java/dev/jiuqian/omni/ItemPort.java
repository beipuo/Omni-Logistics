package dev.jiuqian.omni;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.items.IItemHandler;

/** At most eight input probes and eight output probes. Commit to one slot only. */
final class ItemPort implements Dispatch.Port<ItemStack> {
    private final Relay from, to;
    private final IItemHandler src, dst;
    private final TileEntity sourceTile, destTile;
    private int input, output;

    ItemPort(Relay from, Relay to, TileEntity sourceTile, TileEntity destTile, IItemHandler src, IItemHandler dst) {
        this.sourceTile = sourceTile;
        this.destTile = destTile;
        this.from = from;
        this.to = to;
        this.src = src;
        this.dst = dst;
    }

    @Override public int count(ItemStack stack) { return stack.isEmpty() ? 0 : stack.getCount(); }

    @Override public boolean matches(ItemStack a, ItemStack b) {
        return ItemStack.areItemsEqual(a, b) && ItemStack.areItemStackTagsEqual(a, b)
                && a.areCapsCompatible(b);
    }

    private boolean allowed(ItemStack item) {
        return !item.isEmpty() && from.filter.matches(item) && to.filter.matches(item);
    }

    @Override public ItemStack peek(int limit) {
        int slots = src.getSlots();
        for (int i = 0; i < Math.min(slots, 8); ++i) {
            input = Math.floorMod(from.cursor++, slots);
            ItemStack item = src.extractItem(input, limit, true);
            if (allowed(item)) return item.copy();
        }
        return ItemStack.EMPTY;
    }

    @Override public int space(ItemStack offer, int amount) {
        if (!allowed(offer)) return 0;
        int slots = dst.getSlots();
        for (int i = 0; i < Math.min(slots, 8); ++i) {
            output = Math.floorMod(to.cursor++, slots);
            ItemStack rest = dst.insertItem(output, offer.copy(), true);
            int room = amount - count(rest);
            if (room > 0) return room;
        }
        return 0;
    }

    @Override public ItemStack take(int limit) {
        if (!from.live() || !to.live() || from.targetTile() != sourceTile || to.targetTile() != destTile)
            return ItemStack.EMPTY;
        return src.extractItem(input, limit, false);
    }

    @Override public ItemStack send(ItemStack item) {
        if (!from.live() || !to.live() || to.targetTile() != destTile || !allowed(item)) return item;
        ItemStack rest = dst.insertItem(output, item.copy(), false);
        if (!rest.isEmpty() && (!matches(item, rest) || count(rest) > count(item)))
            throw new IllegalStateException("Invalid item remainder");
        return rest;
    }

    @Override public void retain(ItemStack item) {
        from.pending = item;
        from.save();
    }
}
