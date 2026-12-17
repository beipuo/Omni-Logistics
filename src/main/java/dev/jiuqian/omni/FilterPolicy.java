package dev.jiuqian.omni;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.oredict.OreDictionary;

/**
 * One immutable selection, not an inventory. Compile only after the server has
 * authorized the edit. A failed compilation must never become a wildcard.
 */
public final class FilterPolicy {
    public static final int ANY = 0, EXACT = 1, SELECTED = 2, ORE = 3, ITEM = 4;
    public static final int MAX_SELECTION = 96;

    private final int mode;
    private final ItemStack ghost;
    private final String selection;
    private final Predicate<ItemStack> test;

    private FilterPolicy(int mode, ItemStack ghost, String selection, Predicate<ItemStack> test) {
        this.mode = mode;
        this.ghost = ghost;
        this.selection = selection;
        this.test = test;
    }

    public int mode() { return mode; }
    public String selection() { return selection; }
    public ItemStack sample() { return ghost.isEmpty() ? ItemStack.EMPTY : ghost.copy(); }

    public boolean matches(ItemStack candidate) {
        return candidate != null && !candidate.isEmpty() && test.test(candidate);
    }

    public static FilterPolicy of(int mode, ItemStack sample, String selection) {
        if (sample == null || selection == null || selection.length() > MAX_SELECTION
                || mode < ANY || mode > ITEM
                || (mode != SELECTED && mode != ORE && !selection.isEmpty())) {
            throw new IllegalArgumentException("Invalid filter fields");
        }
        if (mode == ANY) {
            if (!sample.isEmpty()) throw new IllegalArgumentException("Unexpected ghost");
            return new FilterPolicy(ANY, ItemStack.EMPTY, "", s -> true);
        }
        ItemStack ghost = copyOne(sample);
        return switch (mode) {
            case EXACT -> new FilterPolicy(mode, ghost, "", Loader.isModLoaded("ae2")
                    ? Supergiant.exact(ghost)
                    : s -> sameItem(ghost, s) && ItemStack.areItemStackTagsEqual(ghost, s)
                            && ghost.areCapsCompatible(s));
            case SELECTED -> {
                NBTTagCompound tag = ghost.getTagCompound();
                Set<String> keys = selectedKeys(tag, selection);
                yield new FilterPolicy(mode, ghost, String.join(",", keys),
                        s -> sameItem(ghost, s) && selectedMatch(tag, s.getTagCompound(), keys));
            }
            case ORE -> {
                // Do not call getOreID(String): it allocates IDs for unknown user input.
                if (selection.isBlank() || selection.indexOf(',') >= 0
                        || selection.chars().anyMatch(Character::isISOControl)
                        || !member(ghost, selection)) {
                    throw new IllegalArgumentException("Unknown ore or ghost is not a member");
                }
                yield new FilterPolicy(mode, ghost, selection, s -> member(s, selection));
            }
            case ITEM -> new FilterPolicy(mode, ghost, "", s -> sameItem(ghost, s));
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

    static Set<String> selectedKeys(NBTTagCompound tag, String selection) {
        Set<String> keys = new LinkedHashSet<>();
        for (String raw : selection.split(",", -1)) {
            String key = raw.strip();
            if (tag == null || key.isEmpty() || key.chars().anyMatch(Character::isISOControl)
                    || !tag.hasKey(key) || !keys.add(key) || keys.size() > 8) {
                throw new IllegalArgumentException("Select 1-8 distinct existing top-level tags");
            }
        }
        return java.util.Collections.unmodifiableSet(keys);
    }

    static boolean selectedMatch(NBTTagCompound expected, NBTTagCompound actual, Set<String> keys) {
        if (actual == null) return false;
        for (String key : keys) {
            if (!expected.getTag(key).equals(actual.getTag(key))) return false;
        }
        return true;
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
