package dev.jiuqian.omni;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.nbt.*;

final class SelectedNbt {
    static final int MAX_PATHS = 8;
    private static final int MAX_STEPS = 16, MAX_INDEX = 511;
    private static final Pattern SELECTOR = Pattern.compile("([^!=<>]+?)(!=|<=|>=|=|<|>)?");
    private static final Pattern STEP = Pattern.compile("([^/\\[\\]]+)((?:\\[[0-9]{1,3}\\])*)");
    private static final Pattern INDEX = Pattern.compile("\\[([0-9]{1,3})\\]");

    record Node(String key, int index) {
        NBTBase at(NBTBase parent) {
            if (key != null && parent instanceof NBTTagCompound compound) return compound.getTag(key);
            if (key == null && parent instanceof NBTTagList list && index < list.tagCount()) return list.get(index);
            return null;
        }
    }

    enum Comparison {
        EQ("="), NE("!="), LT("<"), LE("<="), GT(">"), GE(">=");
        final String symbol;

        Comparison(String symbol) { this.symbol = symbol; }

        static Comparison parse(String op) {
            if (op != null) for (Comparison c : values()) if (op.equals(c.symbol)) return c;
            return EQ;
        }

        boolean ordered() { return this != EQ && this != NE; }

        boolean compare(NBTBase candidate, NBTBase reference) {
            if (candidate == null || candidate.getId() != reference.getId()) return false;
            if (this == EQ) return reference.equals(candidate);
            if (this == NE) return !reference.equals(candidate);
            if (!(candidate instanceof NBTPrimitive actual) || !(reference instanceof NBTPrimitive expected)) return false;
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

    record Leaf(List<Node> path, NBTBase sample) {
        String label() { return pathLabel(path); }
    }

    record Check(List<Node> path, Comparison op, NBTBase expected) {
        String label() { return pathLabel(path) + " " + op.symbol + " " + display(expected); }
    }

    private final List<Check> checks;
    private final boolean any;

    private SelectedNbt(List<Check> checks, boolean any) {
        this.checks = List.copyOf(checks);
        this.any = any;
    }

    List<Check> checks() { return checks; }

    /** Original text syntax remains valid for v0.2 and v0.3 saves. */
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
            if (expected == null || (!legacy && !isLeaf(expected))) {
                throw new IllegalArgumentException("NBT path must address an existing leaf");
            }
            if (op.ordered() && !finiteNumber(expected)) throw new IllegalArgumentException("Invalid comparison type");
            if (!checks.add(new Check(path, op, expected.copy()))) throw new IllegalArgumentException("Duplicate comparison");
        }
        return new SelectedNbt(List.copyOf(checks), any);
    }

    /** Server-side validation of the visual selector. No free-form SNBT enters this path. */
    static SelectedNbt visual(NBTTagCompound sample, NBTBase raw, boolean any) {
        if (sample == null || !(raw instanceof NBTTagList rules) || rules.getTagType() != 10
                || rules.tagCount() < 1 || rules.tagCount() > MAX_PATHS) {
            throw new IllegalArgumentException("Invalid visual rule count or type");
        }
        List<Check> checks = new ArrayList<>();
        for (int i = 0; i < rules.tagCount(); i++) {
            NBTTagCompound rule = rules.getCompoundTagAt(i);
            NBTTagList pathTag = rule.getTagList("Path", 10);
            int ordinal = rule.getByte("Op");
            int fields = rule.hasKey("Value") ? 3 : 2;
            if (rule.getSize() != fields || !rule.hasKey("Op", 1) || !rule.hasKey("Path", 9)
                    || ordinal < 0 || ordinal >= Comparison.values().length
                    || pathTag.tagCount() == 0 || pathTag.tagCount() > MAX_STEPS) {
                throw new IllegalArgumentException("Invalid visual rule");
            }
            List<Node> path = new ArrayList<>();
            for (int j = 0; j < pathTag.tagCount(); j++) {
                NBTTagCompound node = pathTag.getCompoundTagAt(j);
                if (node.getSize() != 1) throw new IllegalArgumentException("Invalid path component");
                if (node.hasKey("K", 8)) path.add(new Node(node.getString("K"), -1));
                else if (node.hasKey("I", 2) && node.getShort("I") >= 0 && node.getShort("I") <= MAX_INDEX)
                    path.add(new Node(null, node.getShort("I")));
                else throw new IllegalArgumentException("Invalid path component");
            }
            NBTBase found = resolve(sample, path);
            NBTBase reference = rule.hasKey("Value") ? rule.getTag("Value") : found;
            Comparison op = Comparison.values()[ordinal];
            if (found == null || !isLeaf(found) || found.getId() != reference.getId()
                    || (!scalar(found) && !found.equals(reference))
                    || (op.ordered() && (!finiteNumber(reference) || !finiteNumber(found)))) {
                throw new IllegalArgumentException("Invalid visual reference");
            }
            Check check = new Check(List.copyOf(path), op, reference.copy());
            if (checks.contains(check)) throw new IllegalArgumentException("Duplicate visual rule");
            checks.add(check);
        }
        return new SelectedNbt(checks, any);
    }

    static NBTTagList write(List<Check> checks, NBTTagCompound sample) {
        NBTTagList rules = new NBTTagList();
        for (Check check : checks) {
            NBTTagCompound rule = new NBTTagCompound();
            NBTTagList path = new NBTTagList();
            for (Node step : check.path) {
                NBTTagCompound node = new NBTTagCompound();
                if (step.key != null) node.setString("K", step.key);
                else node.setShort("I", (short) step.index);
                path.appendTag(node);
            }
            rule.setTag("Path", path);
            rule.setByte("Op", (byte) check.op.ordinal());
            if (!check.expected.equals(resolve(sample, check.path))) rule.setTag("Value", check.expected.copy());
            rules.appendTag(rule);
        }
        return rules;
    }

    static List<Leaf> leaves(NBTTagCompound root) {
        List<Leaf> leaves = new ArrayList<>();
        collect(root, List.of(), leaves);
        return List.copyOf(leaves);
    }

    private static void collect(NBTBase value, List<Node> path, List<Leaf> leaves) {
        if (value == null || leaves.size() >= 496 || path.size() > MAX_STEPS) return;
        if (value instanceof NBTTagCompound compound) {
            for (String key : compound.getKeySet().stream().sorted().toList()) {
                collect(compound.getTag(key), append(path, new Node(key, -1)), leaves);
            }
        } else if (value instanceof NBTTagList list) {
            for (int i = 0; i < list.tagCount() && i <= MAX_INDEX; i++) {
                collect(list.get(i), append(path, new Node(null, i)), leaves);
            }
        } else if (!path.isEmpty() && isLeaf(value)) {
            leaves.add(new Leaf(path, value.copy()));
        }
    }

    private static List<Node> append(List<Node> path, Node child) {
        List<Node> result = new ArrayList<>(path);
        result.add(child);
        return List.copyOf(result);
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

    static NBTBase resolve(NBTTagCompound root, List<Node> path) {
        NBTBase value = root;
        for (Node step : path) {
            value = step.at(value);
            if (value == null) return null;
        }
        return value;
    }

    private static boolean isLeaf(NBTBase tag) {
        return tag.getId() >= 1 && tag.getId() <= 12 && tag.getId() != 9 && tag.getId() != 10;
    }

    static boolean scalar(NBTBase tag) { return tag instanceof NBTPrimitive || tag instanceof NBTTagString; }

    static boolean finiteNumber(NBTBase tag) {
        return tag instanceof NBTPrimitive n && Double.isFinite(n.getDouble());
    }

    static NBTBase scalarValue(NBTBase type, String input) {
        String numeric = input.strip();
        if (type instanceof NBTTagString) return new NBTTagString(input);
        if (!numeric.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"))
            throw new IllegalArgumentException("Invalid number");
        NBTBase tag = switch (type.getId()) {
            case 1 -> new NBTTagByte(Byte.parseByte(numeric));
            case 2 -> new NBTTagShort(Short.parseShort(numeric));
            case 3 -> new NBTTagInt(Integer.parseInt(numeric));
            case 4 -> new NBTTagLong(Long.parseLong(numeric));
            case 5 -> new NBTTagFloat(Float.parseFloat(numeric));
            case 6 -> new NBTTagDouble(Double.parseDouble(numeric));
            default -> throw new IllegalArgumentException("Not a scalar");
        };
        if (!finiteNumber(tag)) throw new IllegalArgumentException("Nonfinite number");
        return tag;
    }

    static String pathLabel(List<Node> path) {
        StringBuilder name = new StringBuilder();
        for (Node step : path) {
            if (step.key == null) name.append('[').append(step.index).append(']');
            else {
                if (!name.isEmpty()) name.append('/');
                String key = clean(step.key);
                if (key.isEmpty() || key.chars().anyMatch(c -> "/[]\"".indexOf(c) >= 0)) {
                    name.append('"').append(key.replace("\"", "\\\"")).append('"');
                } else name.append(key);
            }
        }
        return name.toString();
    }

    static String display(NBTBase tag) {
        return switch (tag.getId()) {
            case 9, 10 -> NBTBase.getTypeName(tag.getId());
            default -> {
                String value = clean(tag.toString());
                yield value.length() > 180 ? value.substring(0, 179) + "…" : value;
            }
        };
    }

    private static String clean(String value) {
        return value.replace('\u00a7', '?').replaceAll("\\p{Cntrl}", "?");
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
