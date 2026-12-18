package dev.jiuqian.omni;

import java.util.function.Predicate;

import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.oredict.OreDictionary;

/**
 * One immutable selection, not an inventory. Compile only after the server has
 * authorized the edit. A failed compilation must never become a wildcard.
 */
public final class FilterPolicy {
    public static final int EXACT = 1, SELECTED = 2, ORE = 3, ITEM = 4;
    public static final int MAX_SELECTION = 96;

    private final Predicate<ItemStack> test;

    private FilterPolicy(Predicate<ItemStack> test) { this.test = test; }

    public boolean matches(ItemStack candidate) {
        return candidate != null && !candidate.isEmpty() && test.test(candidate);
    }

    public static FilterPolicy of(int mode, ItemStack sample, String selection) {
        if (sample == null || selection == null || selection.length() > MAX_SELECTION
                || mode < EXACT || mode > ITEM
                || (mode != ORE && !selection.isEmpty())) {
            throw new IllegalArgumentException("Invalid filter fields");
        }
        ItemStack ghost = copyOne(sample);
        return switch (mode) {
            case EXACT -> new FilterPolicy(Loader.isModLoaded("ae2")
                    ? Supergiant.exact(ghost)
                    : s -> sameItem(ghost, s) && ItemStack.areItemStackTagsEqual(ghost, s)
                            && ghost.areCapsCompatible(s));
            case ORE -> {
                // Do not call getOreID(String): it allocates IDs for unknown user input.
                if (selection.isBlank() || selection.indexOf(',') >= 0
                        || selection.chars().anyMatch(Character::isISOControl)
                        || !member(ghost, selection)) {
                    throw new IllegalArgumentException("Unknown ore or ghost is not a member");
                }
                yield new FilterPolicy(s -> member(s, selection));
            }
            case ITEM -> new FilterPolicy(s -> sameItem(ghost, s));
            default -> throw new IllegalArgumentException("Unknown mode");
        };
    }

    static ItemStack copyOne(ItemStack source) {
        if (source == null || source.isEmpty() || source.getItemDamage() < 0
                || source.getItemDamage() >= OreDictionary.WILDCARD_VALUE) {
            throw new IllegalArgumentException("Expected a concrete item");
        }
        GhostNbt.check(source.getTagCompound());
        ItemStack copy = source.copy();
        copy.setCount(1);
        return copy;
    }

    private static boolean sameItem(ItemStack a, ItemStack b) {
        return a.getItem() == b.getItem() && a.getMetadata() == b.getMetadata()
                && a.getItemDamage() == b.getItemDamage();
    }

    private static boolean member(ItemStack candidate, String name) {
        for (int id : OreDictionary.getOreIDs(candidate)) {
            if (name.equals(OreDictionary.getOreName(id))) return true;
        }
        return false;
    }

    // Keep the optional API out of the outer class's method signatures.
    private static final class Supergiant {
        static Predicate<ItemStack> exact(ItemStack sample) {
            var key = ae2.api.stacks.AEItemKey.of(sample);
            if (key == null || !key.matches(sample)) throw new IllegalArgumentException("Invalid AE key");
            return candidate -> key.matches(candidate) && sample.areCapsCompatible(candidate);
        }
    }
}
