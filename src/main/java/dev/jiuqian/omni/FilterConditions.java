package dev.jiuqian.omni;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraftforge.oredict.OreDictionary;

@SideOnly(Side.CLIENT)
final class FilterConditions extends GuiScreen {
    private static final int WIDTH = 308, HEIGHT = 232, PAGE = 8, ROW = 13, TOP = 50, LEFT = 141;
    private final ChannelFilters parent;
    private final Consumer<NBTTagCompound> save;
    private final NBTTagCompound entry, sample;
    private final boolean ore;
    private final List<SelectedNbt.Leaf> leaves;
    private final List<String> names;
    private final List<SelectedNbt.Check> checks = new ArrayList<>();
    private List<Integer> visible = List.of();
    private List<ItemStack> members = List.of();
    private int x, y, page, selectedCheck = -1;
    private String chosenName, query = "", error = "", valueText = "";
    private boolean any, dirty, custom;
    private SelectedNbt.Leaf leaf;
    private SelectedNbt.Comparison op = SelectedNbt.Comparison.EQ;
    private GuiButton previous, next, comparison, source, add, remove, combine, done;
    private GuiTextField search, value;

    FilterConditions(ChannelFilters parent, NBTTagCompound initial, Consumer<NBTTagCompound> save) {
        this.parent = parent;
        this.save = save;
        this.entry = initial.copy();
        this.ore = entry.getByte("M") == FilterPolicy.ORE;
        this.sample = entry.getCompoundTag("Tag");
        this.any = entry.getBoolean("A");
        this.chosenName = entry.getString("P");
        if (ore) {
            ItemStack stack = RouteFilter.ghostItem(entry);
            names = java.util.Arrays.stream(OreDictionary.getOreIDs(stack))
                    .mapToObj(OreDictionary::getOreName)
                    .filter(name -> !name.isBlank() && name.length() <= FilterPolicy.MAX_SELECTION
                            && name.indexOf(',') < 0 && name.chars().noneMatch(Character::isISOControl))
                    .distinct().sorted().toList();
            leaves = List.of();
            readMembers();
        } else {
            leaves = SelectedNbt.leaves(sample);
            names = List.of();
            if (entry.hasKey("P") || entry.hasKey("Rules")) {
                try {
                    checks.addAll(RouteFilter.selected(entry).checks());
                } catch (RuntimeException malformedDraft) {
                    // An incomplete raw draft can be replaced by choosing real leaves.
                }
            }
        }
    }

    static String tr(String key, Object... args) { return I18n.format("omni.filters." + key, args); }

    private GuiButton button(int id, int cx, int cy, int w, String key) {
        GuiButton button = new GuiButton(id, x + cx, y + cy, w, 18, tr(key));
        buttonList.add(button);
        return button;
    }

    @Override public void initGui() {
        x = (width - WIDTH) / 2;
        y = (height - HEIGHT) / 2;
        search = new GuiTextField(100, fontRenderer, x + 10, y + 27, LEFT, 16);
        search.setMaxStringLength(96);
        search.setText(query);
        value = new GuiTextField(101, fontRenderer, x + 10, y + 180, 141, 16);
        value.setMaxStringLength(4096);
        value.setText(valueText);
        previous = button(0, 10, 156, 25, "previous");
        next = button(1, 126, 156, 25, "next");
        comparison = button(2, 160, 156, 28, "compare");
        source = button(3, 192, 156, 106, "sample_value");
        add = button(4, 160, 179, 75, "add_condition");
        remove = button(5, 240, 179, 58, "remove_condition");
        combine = button(6, 160, 26, 138, "all");
        button(7, 10, 205, 68, "cancel");
        done = button(8, 81, 205, 70, "done");
        filter();
    }

    private String left(int index) {
        if (ore) return names.get(index);
        var choice = leaves.get(index);
        return choice.label() + "  " + type(choice.sample());
    }

    private String type(NBTBase tag) { return NBTBase.getTypeName(tag.getId()); }

    private void filter() {
        String q = query.strip().toLowerCase(Locale.ROOT);
        List<Integer> found = new ArrayList<>();
        int n = ore ? names.size() : leaves.size();
        for (int i = 0; i < n; i++) {
            String label = left(i);
            if (!ore) label += " " + SelectedNbt.display(leaves.get(i).sample());
            if (label.toLowerCase(Locale.ROOT).contains(q)) found.add(i);
        }
        visible = List.copyOf(found);
        page = Math.max(0, Math.min(page, pages() - 1));
        refresh();
    }

    private int pages() { return Math.max(1, (visible.size() + PAGE - 1) / PAGE); }

    private void refresh() {
        previous.enabled = page > 0;
        next.enabled = page + 1 < pages();
        combine.visible = !ore;
        combine.enabled = !entry.getBoolean("L") || dirty;
        combine.displayString = tr(any ? "any" : "all");
        comparison.visible = source.visible = add.visible = remove.visible = !ore;
        comparison.displayString = op.symbol;
        comparison.enabled = leaf != null;
        source.displayString = tr(custom ? "custom_value" : "sample_value");
        source.enabled = leaf != null && SelectedNbt.scalar(leaf.sample());
        add.displayString = tr(selectedCheck < 0 ? "add_condition" : "update_condition");
        add.enabled = leaf != null && (selectedCheck >= 0 || checks.size() < SelectedNbt.MAX_PATHS);
        remove.enabled = selectedCheck >= 0;
        value.setVisible(!ore && leaf != null && custom);
        if (!value.getVisible()) value.setFocused(false);
        done.enabled = ore ? names.contains(chosenName) : !checks.isEmpty();
    }

    private void choose(SelectedNbt.Leaf selected, int editing) {
        leaf = selected;
        selectedCheck = editing;
        op = editing < 0 ? SelectedNbt.Comparison.EQ : checks.get(editing).op();
        NBTBase reference = editing < 0 ? selected == null ? null : selected.sample() : checks.get(editing).expected();
        custom = selected != null && reference != null && !selected.sample().equals(reference)
                && SelectedNbt.scalar(selected.sample());
        valueText = reference == null ? "" : textValue(reference);
        value.setText(valueText);
        value.setFocused(false);
        error = "";
        refresh();
    }

    private static String textValue(NBTBase tag) {
        if (tag instanceof NBTTagString s) return s.getString();
        String encoded = tag.toString();
        return switch (tag.getId()) {
            case 1, 2, 4, 5, 6 -> encoded.substring(0, encoded.length() - 1);
            default -> encoded;
        };
    }

    private void readMembers() {
        // Only the selected registered name; no registry scan or OreDictionary ID creation.
        members = names.contains(chosenName) ? OreDictionary.getOres(chosenName, false).stream()
                .filter(stack -> !stack.isEmpty()).limit(8).toList() : List.of();
    }

    private void useSelection() {
        if (leaf == null) return;
        try {
            NBTBase reference = custom ? SelectedNbt.scalarValue(leaf.sample(), valueText) : leaf.sample();
            var check = new SelectedNbt.Check(leaf.path(), op, reference.copy());
            int duplicate = checks.indexOf(check);
            if (duplicate >= 0 && duplicate != selectedCheck) {
                error = tr("duplicate_condition");
                return;
            }
            if (selectedCheck < 0) {
                if (checks.size() >= SelectedNbt.MAX_PATHS) return;
                checks.add(check);
                selectedCheck = checks.size() - 1;
            } else checks.set(selectedCheck, check);
            dirty = true;
            error = "";
            value.setFocused(false);
        } catch (RuntimeException invalid) {
            error = tr("bad_value", type(leaf.sample()));
        }
    }

    private void finish() {
        NBTTagCompound result = entry.copy();
        if (ore) result.setString("P", chosenName);
        else {
            if (dirty) {
                result.removeTag("L");
                result.removeTag("P");
                result.setTag("Rules", SelectedNbt.write(checks, sample));
            }
            result.setBoolean("A", any);
        }
        try {
            NBTTagCompound bank = new NBTTagCompound();
            bank.setTag("S0", result);
            RouteFilter.read(bank);
        } catch (RuntimeException invalid) {
            error = tr("invalid_conditions");
            return;
        }
        save.accept(result);
        mc.displayGuiScreen(parent);
    }

    @Override protected void actionPerformed(GuiButton button) {
        switch (button.id) {
            case 0 -> page--;
            case 1 -> page++;
            case 2 -> {
                int n = SelectedNbt.finiteNumber(leaf.sample()) ? SelectedNbt.Comparison.values().length : 2;
                op = SelectedNbt.Comparison.values()[(op.ordinal() + 1) % n];
            }
            case 3 -> {
                custom = !custom;
                if (custom) {
                    valueText = textValue(leaf.sample());
                    value.setText(valueText);
                }
                value.setFocused(custom);
            }
            case 4 -> useSelection();
            case 5 -> {
                if (selectedCheck >= 0) {
                    checks.remove(selectedCheck);
                    dirty = true;
                    choose(null, -1);
                }
            }
            case 6 -> any = !any;
            case 7 -> mc.displayGuiScreen(parent);
            case 8 -> finish();
            default -> {}
        }
        refresh();
    }

    private void line(String msg, int xx, int yy, int max, int color) {
        drawString(fontRenderer, fontRenderer.trimStringToWidth(msg, max), x + xx, y + yy, color);
    }

    private void row(String label, int tx, int ty, int w, boolean selected, boolean hover) {
        drawRect(x + tx, y + ty, x + tx + w, y + ty + ROW - 1,
                selected ? 0xff35645e : hover ? 0xff334756 : 0xff202f3c);
        line(label, tx + 3, ty + 2, w - 6, 0xffe2edf3);
    }

    @Override public void drawScreen(int mx, int my, float partial) {
        drawDefaultBackground();
        drawRect(x, y, x + WIDTH, y + HEIGHT, 0xf4111c25);
        drawRect(x, y, x + WIDTH, y + 2, 0xff5fe4dc);
        line(tr(ore ? "ore_title" : "nbt_title"), 10, 9, LEFT, 0xff6ee8dd);
        line(tr("search"), 160, 9, 138, 0xffb2c2cf);
        search.drawTextBox();
        value.drawTextBox();
        String hover = "";
        int ry = (my - y - TOP) / ROW;
        int hovered = my >= y + TOP && ry < PAGE ? ry : -1;
        for (int r = 0; r < PAGE; r++) {
            int i = page * PAGE + r;
            if (i >= visible.size()) break;
            int index = visible.get(i);
            boolean over = hovered == r && mx >= x + 10 && mx < x + 151;
            boolean on = ore ? names.get(index).equals(chosenName)
                    : leaf != null && leaves.get(index).path().equals(leaf.path());
            row(left(index), 10, TOP + r * ROW, LEFT, on, over);
            if (over) hover = ore ? names.get(index)
                    : left(index) + " = " + SelectedNbt.display(leaves.get(index).sample());
        }
        if (visible.isEmpty()) {
            line(tr((ore ? names.isEmpty() : leaves.isEmpty()) ? "no_choices" : "no_results"),
                    11, TOP + 3, LEFT - 4, 0xffffb19c);
        }
        line((page + 1) + " / " + pages(), 60, 161, 58, 0xffb2c2cf);
        if (ore) {
            line(tr("member_preview"), 160, 27, 138, 0xffb2c2cf);
            line(chosenName, 160, TOP + 1, 138, 0xffe2edf3);
            for (int i = 0; i < members.size(); i++) {
                ItemStack stack = members.get(i);
                int px = x + 161 + (i % 6) * 22, py = y + 69 + (i / 6) * 21;
                drawRect(px - 1, py - 1, px + 17, py + 17, 0xff354757);
                RenderHelper.enableGUIStandardItemLighting();
                itemRender.renderItemAndEffectIntoGUI(stack, px, py);
                RenderHelper.disableStandardItemLighting();
                if (mx >= px && mx < px + 16 && my >= py && my < py + 16) hover = stack.getDisplayName();
            }
            if (members.isEmpty()) line(tr("select_tag"), 160, 72, 138, 0xffb2c2cf);
            else line(tr("registry_variants"), 160, 117, 138, 0xffb2c2cf);
        } else {
            for (int i = 0; i < checks.size(); i++) {
                boolean over = hovered == i && mx >= x + 160 && mx < x + 298;
                var chosen = checks.get(i);
                row(chosen.label(), 160, TOP + i * ROW, 138, selectedCheck == i, over);
                if (over) hover = chosen.label() + "  " + type(chosen.expected());
            }
            if (checks.isEmpty()) line(tr("select_leaf"), 161, TOP + 3, 135, 0xffb2c2cf);
            if (leaf != null && !value.getVisible()) line(SelectedNbt.display(leaf.sample()), 11, 183, 139, 0xffe2edf3);
        }
        String verdict = ore ? chosenName : preview();
        String detail = error.isEmpty() ? verdict : error;
        line(detail, 160, 210, 138, error.isEmpty() ? 0xffb9e2db : 0xffffa48c);
        super.drawScreen(mx, my, partial);
        if (!hover.isEmpty()) {
            if (hover.length() > 240) hover = hover.substring(0, 239) + "…";
            drawHoveringText(fontRenderer.listFormattedStringToWidth(hover, 215), mx, my);
        } else if (!detail.isEmpty() && mx >= x + 159 && my >= y + 204) {
            drawHoveringText(fontRenderer.listFormattedStringToWidth(detail, 210), mx, my);
        }
    }

    private String preview() {
        if (checks.isEmpty()) return "";
        boolean result = !any;
        for (var check : checks) {
            boolean accepted = check.op().compare(SelectedNbt.resolve(sample, check.path()), check.expected());
            result = any ? (result || accepted) : (result && accepted);
        }
        return tr(result ? "sample_matches" : "sample_differs");
    }

    @Override protected void mouseClicked(int mx, int my, int mouse) throws IOException {
        search.mouseClicked(mx, my, mouse);
        if (value.getVisible()) value.mouseClicked(mx, my, mouse);
        if (mouse == 0 && my >= y + TOP && my < y + TOP + PAGE * ROW) {
            int row = (my - y - TOP) / ROW;
            if (mx >= x + 10 && mx < x + 151) {
                int index = page * PAGE + row;
                if (index < visible.size()) {
                    if (ore) {
                        chosenName = names.get(visible.get(index));
                        readMembers();
                        error = "";
                        refresh();
                    } else choose(leaves.get(visible.get(index)), -1);
                }
                return;
            }
            if (!ore && mx >= x + 160 && mx < x + 298 && row < checks.size()) {
                var path = checks.get(row).path();
                choose(leaves.stream().filter(candidate -> candidate.path().equals(path)).findFirst().orElse(null), row);
                return;
            }
        }
        super.mouseClicked(mx, my, mouse);
    }

    @Override protected void keyTyped(char c, int key) throws IOException {
        if (key == 1) mc.displayGuiScreen(parent);
        else if (search.textboxKeyTyped(c, key)) {
            query = search.getText();
            page = 0;
            filter();
        } else if (value.getVisible() && value.textboxKeyTyped(c, key)) valueText = value.getText();
        else super.keyTyped(c, key);
    }

    @Override public void updateScreen() {
        search.updateCursorCounter();
        value.updateCursorCounter();
    }

    @Override public boolean doesGuiPauseGame() { return false; }
}
