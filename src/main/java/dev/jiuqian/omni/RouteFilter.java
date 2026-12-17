package dev.jiuqian.omni;

import dev.jiuqian.omni.integration.ports.ResourcePort;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Loader;

/**
 * Immutable six-slot rule bank for one lane. Rules apply only to their resource
 * kind. A matching deny wins. Otherwise, any allow in that kind makes at least
 * one allow match mandatory by default, or all when requested.
 */
final class RouteFilter {
    static final int SIZE = 6;
    static final int ITEM = 0;
    static final int FLUID = ResourcePort.FLUID;
    static final int GAS = ResourcePort.GAS;
    static final int NAME = FilterPolicy.ITEM;
    static final RouteFilter ANY = new RouteFilter(new NBTTagCompound(), new Rule[SIZE]);

    private static final Set<String> FIELDS = Set.of("K", "M", "D", "A", "L", "P", "Id", "Damage", "Tag", "C", "Rules", "T");

    static final int MAX_STOCK = 1_000_000_000;
    record Target(int face, int[] slots, int keep, int stock, int limit, boolean split) {
        static final Target DEFAULT = new Target(-1, new int[0], 0, -1, 0, false);

        Target {
            if (face < -1 || face > 5 || slots.length > 16 || keep < 0 || keep > MAX_STOCK
                    || stock < -1 || stock > MAX_STOCK || limit < 0 || limit > MAX_STOCK
                    || (split && slots.length == 0)) throw new IllegalArgumentException("Invalid rule destination");
            slots = slots.clone();
            Set<Integer> distinct = new java.util.HashSet<>();
            for (int slot : slots) if (slot < 0 || slot > 65535 || !distinct.add(slot))
                throw new IllegalArgumentException("Invalid or repeated target slot");
        }

        Target(int face, int[] slots, int keep, int stock, int limit) {
            this(face, slots, keep, stock, limit, false);
        }

        @Override public int[] slots() { return slots.clone(); }

        boolean plain() {
            return face == -1 && slots.length == 0 && keep == 0 && stock == -1 && limit == 0;
        }

        NBTTagCompound write() {
            NBTTagCompound n = new NBTTagCompound();
            if (face != -1) n.setByte("Face", (byte) face);
            if (slots.length > 0) n.setIntArray("Slots", slots);
            if (keep != 0) n.setInteger("Keep", keep);
            if (stock != -1) n.setInteger("Stock", stock);
            if (limit != 0) n.setInteger("Limit", limit);
            if (split) n.setBoolean("Split", true);
            return n;
        }
    }

    static Target targetOptions(NBTTagCompound entry) {
        if (!entry.hasKey("T")) return Target.DEFAULT;
        if (!entry.hasKey("T", 10)) throw new IllegalArgumentException("Invalid target schema");
        NBTTagCompound n = entry.getCompoundTag("T");
        if (!Set.of("Face", "Slots", "Keep", "Stock", "Limit", "Split").containsAll(n.getKeySet()))
            throw new IllegalArgumentException("Unknown target field");
        return new Target(integer(n, "Face", 1, -1), slots(n), integer(n, "Keep", 3, 0),
                integer(n, "Stock", 3, -1), integer(n, "Limit", 3, 0), flag(n, "Split"));
    }

    private static int[] slots(NBTTagCompound n) {
        if (!n.hasKey("Slots")) return new int[0];
        if (!n.hasKey("Slots", 11)) throw new IllegalArgumentException("Invalid target slots");
        return n.getIntArray("Slots");
    }

    private static int integer(NBTTagCompound n, String key, int type, int absent) {
        if (!n.hasKey(key)) return absent;
        if (!n.hasKey(key, type)) throw new IllegalArgumentException("Wrong target integer type");
        return n.getInteger(key);
    }

    private record Rule(int kind, int mode, boolean deny, String name, boolean plain,
                        ItemStack sample, Predicate<ItemStack> item, Predicate<NBTTagCompound> resource, Target target) {}

    private final NBTTagCompound data;
    private final Rule[] rules;

    private RouteFilter(NBTTagCompound data, Rule[] rules) {
        this.data = data;
        this.rules = rules;
    }

    static RouteFilter read(NBTTagCompound raw) {
        if (raw == null) throw new IllegalArgumentException("Missing rule bank");
        if (raw.isEmpty()) return ANY;
        GhostNbt.checkBank(raw);
        if (raw.getSize() > SIZE + (raw.hasKey("All") ? 1 : 0)) throw new IllegalArgumentException("Too many filter slots");
        NBTTagCompound immutable = raw.copy();
        Rule[] rules = new Rule[SIZE];
        for (String key : immutable.getKeySet()) {
            if ("All".equals(key)) {flag(immutable,key); continue;}
            if (key.length() != 2 || key.charAt(0) != 'S' || !immutable.hasKey(key, 10)) {
                throw new IllegalArgumentException("Invalid filter slot");
            }
            int slot = key.charAt(1) - '0';
            if (slot < 0 || slot >= SIZE) throw new IllegalArgumentException("Filter slot out of bounds");
            rules[slot] = compile(immutable.getCompoundTag(key));
        }
        return new RouteFilter(immutable, rules);
    }

    NBTTagCompound write() { return data.copy(); }

    private static Rule compile(NBTTagCompound draft) {
        if (!FIELDS.containsAll(draft.getKeySet()) || !draft.hasKey("K", 1) || !draft.hasKey("M", 1)
                || !draft.hasKey("Id", 8) || (draft.hasKey("P") && !draft.hasKey("P", 8))
                || (draft.hasKey("Tag") && !draft.hasKey("Tag", 10))) {
            throw new IllegalArgumentException("Invalid filter entry");
        }
        int kind = draft.getByte("K"), mode = draft.getByte("M");
        boolean deny = flag(draft, "D"), any = flag(draft, "A"), legacy = flag(draft, "L");
        String name = draft.getString("Id"), selection = draft.getString("P");
        if (selection.length() > FilterPolicy.MAX_SELECTION || name.isEmpty() || name.length() > 128
                || (mode != FilterPolicy.SELECTED && (any || legacy))
                || (mode != FilterPolicy.SELECTED && mode != FilterPolicy.ORE && !selection.isEmpty())
                || (legacy && any)) {
            throw new IllegalArgumentException("Invalid filter mode fields");
        }
        if (draft.hasKey("Rules") && (mode != FilterPolicy.SELECTED || draft.hasKey("P") || legacy)) {
            throw new IllegalArgumentException("Conflicting NBT selectors");
        }
        NBTTagCompound tag = draft.hasKey("Tag") ? draft.getCompoundTag("Tag") : null;
        Target target = targetOptions(draft);
        if ((deny && !target.plain()) || (kind != ITEM && target.slots().length != 0))
            throw new IllegalArgumentException("Target cannot apply to this kind of rule");
        boolean capsOmitted = flag(draft, "C");
        if (capsOmitted && (kind != ITEM || mode == FilterPolicy.EXACT)) {
            throw new IllegalArgumentException("Ghost capability state is not captured");
        }
        if (kind == ITEM) {
            ItemStack sample = ghostItem(draft);
            Predicate<ItemStack> check;
            if (mode == FilterPolicy.SELECTED) {
                SelectedNbt chosen = selected(draft);
                check = candidate -> sameItem(sample, candidate) && chosen.matches(candidate.getTagCompound());
            } else {
                if (mode != FilterPolicy.EXACT && mode != FilterPolicy.ITEM && mode != FilterPolicy.ORE) {
                    throw new IllegalArgumentException("Invalid item filter mode");
                }
                FilterPolicy compiled = FilterPolicy.of(mode, sample, selection);
                check = compiled::matches;
            }
            return new Rule(kind, mode, deny, name, tag == null, sample, check, null, target);
        }
        if (draft.hasKey("Damage") || (kind != FLUID && kind != GAS) || !Policy.validResource(name)) {
            throw new IllegalArgumentException("Invalid resource filter");
        }
        if (kind == GAS) {
            if (mode != NAME || tag != null || !Loader.isModLoaded("mekanism") || !GasNames.valid(name)) {
                throw new IllegalArgumentException("Unknown gas or invalid mode");
            }
        } else {
            var fluid = FluidRegistry.getFluid(name);
            if (fluid == null || !name.equals(FluidRegistry.getFluidName(fluid))) {
                throw new IllegalArgumentException("Unknown fluid");
            }
        }
        Predicate<NBTTagCompound> check = switch (mode) {
            case NAME -> parcel -> name.equals(parcel.getString("Id"));
            case FilterPolicy.EXACT -> parcel -> name.equals(parcel.getString("Id"))
                    && Objects.equals(tag, parcel.getTag("Tag"));
            case FilterPolicy.SELECTED -> {
                if (legacy) throw new IllegalArgumentException("Invalid old resource rule");
                SelectedNbt chosen = selected(draft);
                yield parcel -> name.equals(parcel.getString("Id"))
                        && parcel.hasKey("Tag", 10) && chosen.matches(parcel.getCompoundTag("Tag"));
            }
            default -> throw new IllegalArgumentException("Invalid resource mode");
        };
        return new Rule(kind, mode, deny, name, tag == null, ItemStack.EMPTY, null, check, target);
    }

    static SelectedNbt selected(NBTTagCompound entry) {
        NBTTagCompound sample = entry.hasKey("Tag", 10) ? entry.getCompoundTag("Tag") : null;
        boolean any = entry.getBoolean("A");
        return entry.hasKey("Rules") ? SelectedNbt.visual(sample, entry.getTag("Rules"), any)
                : SelectedNbt.of(sample, entry.getString("P"), any, entry.getBoolean("L"));
    }

    private static boolean flag(NBTTagCompound entry, String key) {
        if (!entry.hasKey(key)) return false;
        if (!entry.hasKey(key, 1) || (entry.getByte(key) != 0 && entry.getByte(key) != 1)) {
            throw new IllegalArgumentException("Invalid filter flag");
        }
        return entry.getBoolean(key);
    }

    private static boolean sameItem(ItemStack ghost, ItemStack other) {
        return ghost.getItem() == other.getItem()
                && ghost.getMetadata() == other.getMetadata()
                && ghost.getItemDamage() == other.getItemDamage();
    }

    boolean matches(ItemStack candidate) {
        if (candidate == null || candidate.isEmpty()) return false;
        return matchesKind(ITEM, rule -> rule.item.test(candidate));
    }

    boolean matches(int kind, NBTTagCompound parcel) {
        if (ResourcePort.parcelCount(kind, parcel) <= 0) return false;
        return kind == ResourcePort.ENERGY || matchesKind(kind, rule -> rule.resource.test(parcel));
    }

    private boolean matchesKind(int kind, Predicate<Rule> match) {
        boolean all = data.getBoolean("All");
        boolean hasAllow = false, allowed = false;
        for (Rule rule : rules) {
            if (rule == null || rule.kind != kind) continue;
            if (rule.deny) {
                if (match.test(rule)) return false;
            } else {
                hasAllow = true;
                boolean one = match.test(rule);
                if (all && !one) return false;
                allowed |= one;
            }
        }
        return !hasAllow || allowed;
    }

    Target target(ItemStack item) {
        if (item == null || item.isEmpty()) return Target.DEFAULT;
        for (Rule rule : rules) if (rule != null && rule.kind == ITEM && !rule.deny && rule.item.test(item))
            return rule.target;
        return Target.DEFAULT;
    }

    Target target(int kind, NBTTagCompound parcel) {
        if (ResourcePort.parcelCount(kind, parcel) <= 0 || kind == ResourcePort.ENERGY) return Target.DEFAULT;
        for (Rule rule : rules) if (rule != null && rule.kind == kind && !rule.deny && rule.resource.test(parcel))
            return rule.target;
        return Target.DEFAULT;
    }

    java.util.List<String> allowedIds(int kind) {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        for (Rule rule:rules) if (rule != null && rule.kind == kind && !rule.deny) ids.add(rule.name);
        return java.util.List.copyOf(ids);
    }

    private Rule uniqueAllow(int kind) {
        Rule result = null;
        for (Rule rule : rules) {
            if (rule == null || rule.kind != kind || rule.deny) continue;
            if (result != null) return null;
            result = rule;
        }
        return result;
    }

    /** The native AE endpoint operates on only one explicitly allowed exact item key. */
    ItemStack exactSample() {
        Rule rule = uniqueAllow(ITEM);
        return rule != null && rule.mode == FilterPolicy.EXACT && matches(rule.sample)
                ? rule.sample.copy() : ItemStack.EMPTY;
    }

    String aeFluidName() {
        Rule rule = uniqueAllow(FLUID);
        if (rule == null || (rule.mode != NAME && (rule.mode != FilterPolicy.EXACT || !rule.plain))) return "";
        NBTTagCompound parcel = new NBTTagCompound();
        parcel.setInteger("Type", FLUID);
        parcel.setInteger("Amount", 1);
        parcel.setString("Id", rule.name);
        return matches(FLUID, parcel) ? rule.name : "";
    }

    static RouteFilter legacy(int mode, ItemStack sample, String selection) {
        if (sample == null || mode < FilterPolicy.ANY || mode > FilterPolicy.ITEM) {
            throw new IllegalArgumentException("Invalid v0.2 sample");
        }
        if (mode == FilterPolicy.ANY && sample.isEmpty()) return ANY;
        NBTTagCompound draft = itemGhost(sample);
        draft.setByte("M", (byte) mode);
        if (!selection.isEmpty()) draft.setString("P", selection);
        if (mode == FilterPolicy.SELECTED) draft.setBoolean("L", true);
        return read(one(draft));
    }

    static RouteFilter legacyResource(int kind, String name) {
        return name.isEmpty() || kind == ResourcePort.ENERGY ? ANY : read(one(resourceGhost(kind, name, null)));
    }

    static NBTTagCompound itemGhost(ItemStack sample) {
        if (sample == null || sample.isEmpty() || sample.getItem().getRegistryName() == null
                || sample.getItemDamage() < 0 || sample.getItemDamage() >= 32767) {
            throw new IllegalArgumentException("Ghost is not a registered concrete item");
        }
        NBTTagCompound tag = sample.getTagCompound();
        GhostNbt.check(tag);
        NBTTagCompound ghost = resourceGhost(ITEM, sample.getItem().getRegistryName().toString(), tag);
        ghost.setByte("M", (byte) FilterPolicy.EXACT);
        ghost.setShort("Damage", (short) sample.getItemDamage());
        if (!sample.areCapsCompatible(ghostItem(ghost))) {
            // Capability blobs are never accepted from client data. Keep the
            // item selectable for non-exact modes without widening exact rules.
            ghost.setBoolean("C", true);
            ghost.setByte("M", (byte) FilterPolicy.ITEM);
        }
        return ghost;
    }

    static NBTTagCompound fluidGhost(FluidStack sample) {
        String id = sample == null ? null : FluidRegistry.getFluidName(sample);
        if (id == null || sample.getFluid() == null) throw new IllegalArgumentException("Unregistered fluid");
        NBTTagCompound result = resourceGhost(FLUID, id, sample.tag);
        result.setByte("M", (byte) FilterPolicy.EXACT);
        return result;
    }

    static NBTTagCompound resourceGhost(int kind, String id, NBTTagCompound tag) {
        GhostNbt.check(tag);
        NBTTagCompound ghost = new NBTTagCompound();
        ghost.setByte("K", (byte) kind);
        ghost.setByte("M", (byte) NAME);
        ghost.setString("Id", id);
        if (tag != null) ghost.setTag("Tag", tag.copy());
        return ghost;
    }

    static ItemStack ghostItem(NBTTagCompound entry) {
        if (!entry.hasKey("Damage", 2)) throw new IllegalArgumentException("Missing item metadata");
        int damage = entry.getShort("Damage");
        if (damage < 0 || damage >= 32767) throw new IllegalArgumentException("Invalid item metadata");
        String id = entry.getString("Id");
        ResourceLocation key = new ResourceLocation(id);
        Item item = Item.REGISTRY.getObject(key);
        if (item == null || item == Items.AIR || !id.equals(String.valueOf(item.getRegistryName()))) {
            throw new IllegalArgumentException("Unknown item");
        }
        ItemStack sample = new ItemStack(item, 1, damage);
        if (entry.hasKey("Tag", 10)) sample.setTagCompound(entry.getCompoundTag("Tag").copy());
        return sample;
    }

    private static NBTTagCompound one(NBTTagCompound entry) {
        NBTTagCompound bank = new NBTTagCompound();
        bank.setTag("S0", entry);
        return bank;
    }

    private static final class GasNames {
        static boolean valid(String name) {
            var gas = mekanism.api.gas.GasRegistry.getGas(name);
            return gas != null && name.equals(gas.getName());
        }
    }
}
