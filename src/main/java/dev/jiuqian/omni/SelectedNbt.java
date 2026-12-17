package dev.jiuqian.omni;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

/** A bounded selection of reference values copied from one ghost sample. */
final class SelectedNbt {
    private static final int MAX_PATHS = 8, MAX_STEPS = 16, MAX_INDEX = 511;
    private static final Pattern SELECTOR = Pattern.compile("([^!=<>]+?)(!=|<=|>=|=|<|>)?");
    private static final Pattern STEP = Pattern.compile("([^/\\[\\]]+)((?:\\[[0-9]{1,3}\\])*)");
    private static final Pattern INDEX = Pattern.compile("\\[([0-9]{1,3})\\]");

    private record Node(String key, int index) {
        NBTBase at(NBTBase parent) {
            if (key != null && parent instanceof NBTTagCompound compound) return compound.getTag(key);
            if (key == null && parent instanceof NBTTagList list && index < list.tagCount()) return list.get(index);
            return null;
        }
    }

    private enum Comparison {
        EQ, NE, LT, LE, GT, GE;

        static Comparison parse(String op) {
            if (op == null) return EQ;
            return switch (op) {
                case "!=" -> NE;
                case "<" -> LT;
                case "<=" -> LE;
                case ">" -> GT;
                case ">=" -> GE;
                default -> EQ;
            };
        }

        boolean compare(NBTBase candidate, NBTBase reference) {
            if (candidate == null || candidate.getId() != reference.getId()) return false;
            if (this == EQ) return reference.equals(candidate);
            if (this == NE) return !reference.equals(candidate);
            if (!(candidate instanceof NBTPrimitive actual) || !(reference instanceof NBTPrimitive expected)) {
                return false;
            }
            int c;
            if (candidate.getId() == 5 || candidate.getId() == 6) {
                double a = actual.getDouble(), b = expected.getDouble();
                if (!Double.isFinite(a) || !Double.isFinite(b)) return false;
                c = a < b ? -1 : a > b ? 1 : 0;
            } else {
                c = Long.compare(actual.getLong(), expected.getLong());
            }
            return switch (this) {
                case LT -> c < 0;
                case LE -> c <= 0;
                case GT -> c > 0;
                case GE -> c >= 0;
                default -> false;
            };
        }
    }

    private record Check(List<Node> path, Comparison op, NBTBase expected) {}

    private final List<Check> checks;
    private final boolean any;

    private SelectedNbt(List<Check> checks, boolean any) {
        this.checks = List.copyOf(checks);
        this.any = any;
    }

    /**
     * Examples: display/Name,ench[0]/lvl>=. Operators compare candidate to the
     * ghost's value; no literal values need to be serialized separately.
     * Legacy paths are v0.2's literal top-level keys, including compound values.
     */
    static SelectedNbt of(NBTTagCompound sample, String selection, boolean any, boolean legacy) {
        if (sample == null || selection == null || selection.length() > FilterPolicy.MAX_SELECTION) {
            throw new IllegalArgumentException("NBT sample/selection");
        }
        String[] entries = selection.split(",", -1);
        if (entries.length > MAX_PATHS) throw new IllegalArgumentException("Too many NBT paths");
        Set<Check> checks = new LinkedHashSet<>();
        for (String raw : entries) {
            String name = raw.strip();
            if (name.isEmpty() || name.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Empty or invalid NBT path");
            }
            List<Node> path;
            Comparison op = Comparison.EQ;
            if (legacy) {
                path = List.of(new Node(name, -1));
            } else {
                Matcher match = SELECTOR.matcher(name);
                if (!match.matches()) throw new IllegalArgumentException("Invalid comparison operator");
                path = parsePath(match.group(1));
                op = Comparison.parse(match.group(2));
            }
            NBTBase expected = resolve(sample, path);
            if (expected == null || (!legacy && (expected instanceof NBTTagCompound || expected instanceof NBTTagList))) {
                throw new IllegalArgumentException("NBT path must address an existing leaf");
            }
            if (op != Comparison.EQ && op != Comparison.NE
                    && (!(expected instanceof NBTPrimitive n) || !Double.isFinite(n.getDouble()))) {
                throw new IllegalArgumentException("Ordered comparison needs finite numeric leaf");
            }
            if (!checks.add(new Check(path, op, expected.copy()))) {
                throw new IllegalArgumentException("Duplicate NBT comparison");
            }
        }
        return new SelectedNbt(List.copyOf(checks), any);
    }

    private static List<Node> parsePath(String path) {
        List<Node> steps = new ArrayList<>();
        for (String segment : path.split("/", -1)) {
            Matcher match = STEP.matcher(segment);
            if (!match.matches() || match.group(1).isBlank()) throw new IllegalArgumentException("Invalid NBT path");
            steps.add(new Node(match.group(1), -1));
            Matcher indexes = INDEX.matcher(match.group(2));
            while (indexes.find()) {
                int index = Integer.parseInt(indexes.group(1));
                if (index > MAX_INDEX) throw new IllegalArgumentException("NBT index");
                steps.add(new Node(null, index));
            }
            if (steps.size() > MAX_STEPS) throw new IllegalArgumentException("NBT path too deep");
        }
        return List.copyOf(steps);
    }

    private static NBTBase resolve(NBTTagCompound root, List<Node> path) {
        NBTBase value = root;
        for (Node step : path) {
            value = step.at(value);
            if (value == null) return null;
        }
        return value;
    }

    boolean matches(NBTTagCompound candidate) {
        if (candidate == null) return false;
        for (Check check : checks) {
            boolean matches = check.op.compare(resolve(candidate, check.path), check.expected);
            if (matches == any) return any;
        }
        return !any;
    }
}
