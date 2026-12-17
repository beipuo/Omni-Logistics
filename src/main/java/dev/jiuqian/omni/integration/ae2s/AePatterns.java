package dev.jiuqian.omni.integration.ae2s;

import ae2.api.crafting.PatternDetailsHelper;
import ae2.api.stacks.AEFluidKey;
import ae2.api.stacks.AEItemKey;
import ae2.api.stacks.AEKey;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Decode the installed Supergiant pattern format through its public decoder, not raw item tags. */
public final class AePatterns {
    private AePatterns() {}

    public record Ingredient(ItemStack item, FluidStack fluid, long amount) {}

    /** Null means not encoded, invalid, or more expressive than an Omni input recipe. */
    public static List<Ingredient> ingredients(ItemStack encoded, World world) {
        if (encoded == null || encoded.isEmpty() || world == null || world.isRemote) return null;
        try {
            if (!PatternDetailsHelper.isEncodedPattern(encoded)) return null;
            var details = PatternDetailsHelper.decodePattern(encoded.copy(), world);
            if (details == null || details.getInputs() == null) return null;
            var quantities = new LinkedHashMap<AEKey, Long>();
            for (var input : details.getInputs()) {
                if (input == null) continue; // Empty crafting slots are not requirements.
                var alternatives = input.possibleInputs();
                if (alternatives == null || alternatives.length != 1 || alternatives[0] == null) return null;
                var part = alternatives[0];
                if (part.what() == null || part.amount() <= 0 || input.getMultiplier() <= 0
                        || !input.isValid(part.what(), world) || input.getRemainingKey(part.what()) != null) return null;
                long count = Math.multiplyExact(part.amount(), input.getMultiplier());
                quantities.merge(part.what(), count, Math::addExact);
                if (quantities.size() > 8 || quantities.get(part.what()) > Integer.MAX_VALUE) return null;
            }
            if (quantities.isEmpty()) return null;
            var result = new ArrayList<Ingredient>(quantities.size());
            for (var entry : quantities.entrySet()) {
                if (entry.getKey() instanceof AEItemKey item) {
                    var stack = item.toStack(1);
                    if (stack.isEmpty() || stack.getItem().getRegistryName() == null || !item.matches(stack)
                            || stack.getItemDamage() < 0 || stack.getItemDamage() > Short.MAX_VALUE
                            || stack.serializeNBT().hasKey("ForgeCaps")) return null;
                    result.add(new Ingredient(stack.copy(), null, entry.getValue()));
                } else if (entry.getKey() instanceof AEFluidKey fluid) {
                    var stack = fluid.toStack(1);
                    if (stack == null || FluidRegistry.getFluidName(stack) == null || !fluid.matches(stack)) return null;
                    result.add(new Ingredient(null, new FluidStack(stack.getFluid(), 1,
                            stack.tag == null ? null : stack.tag.copy()), entry.getValue()));
                } else return null;
            }
            return List.copyOf(result);
        } catch (RuntimeException | LinkageError badPattern) {
            // External pattern providers can reject corrupt or old encodings.
            return null;
        }
    }

    public static NBTTagCompound recipe(ItemStack encoded, World world) {
        var list = ingredients(encoded, world);
        if (list == null) return null;
        var needs = new NBTTagList();
        for (var in : list) {
            NBTTagCompound row = new NBTTagCompound();
            row.setInteger("Count", (int) in.amount());
            if (in.item() != null) {
                row.setInteger("Kind", 0);
                row.setString("Id", in.item().getItem().getRegistryName().toString());
                row.setShort("Damage", (short) in.item().getItemDamage());
                if (in.item().hasTagCompound()) row.setTag("Tag", in.item().getTagCompound().copy());
            } else {
                row.setInteger("Kind", 1);
                row.setString("Id", FluidRegistry.getFluidName(in.fluid()));
                if (in.fluid().tag != null) row.setTag("Tag", in.fluid().tag.copy());
            }
            needs.appendTag(row);
        }
        var result = new NBTTagCompound();
        result.setBoolean("Blocking", false);
        result.setTag("Needs", needs);
        return result;
    }
}
