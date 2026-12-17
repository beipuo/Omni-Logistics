package dev.jiuqian.omni;

import java.awt.Rectangle;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Draft editor. Nothing reaches the server until the owner applies the parent lane. */
@SideOnly(Side.CLIENT)
public final class ChannelFilters extends GuiScreen {
    private static final int WIDTH = 268, HEIGHT = 210;
    private final GuiScreen parent;
    private final Consumer<NBTTagCompound> submit;
    private final NBTTagCompound draft;
    private final long ticket;
    private final int deviceFace;
    private final java.util.function.BiConsumer<Integer,Integer> scanRequest;
    private final Consumer<NBTTagCompound> recipeDraft;
    private NBTTagCompound pickedRecipe;
    private final int[] kinds = new int[RouteFilter.SIZE];
    private final ItemStack[] icons = new ItemStack[RouteFilter.SIZE];
    private final String[] labels = new String[RouteFilter.SIZE];
    private int x, y, selected;
    private GuiTextField resource, paths;
    private GuiButton type, mode, deny, any, hand, clear, save, bankMode, choose, inventory, scan, target;
    private NBTTagCompound valid;
    private String error = "";

    public ChannelFilters(GuiScreen parent, NBTTagCompound initial, Consumer<NBTTagCompound> submit, long ticket,
                          int face, java.util.function.BiConsumer<Integer,Integer> scanRequest, Consumer<NBTTagCompound> recipeDraft) {
        this.parent = parent;
        this.submit = submit;
        this.ticket=ticket;
        this.deviceFace=face;
        this.scanRequest=scanRequest;
        this.recipeDraft=recipeDraft;
        draft = initial.copy();
        for (int i = 0; i < RouteFilter.SIZE; ++i) {
            kinds[i] = entry(i).getByte("K");
            updateIcon(i);
        }
    }

    private String tr(String key, Object... args) { return I18n.format("omni.filters." + key, args); }

    private NBTTagCompound entry(int slot) { return draft.getCompoundTag("S" + slot); }
    private void write(int slot, NBTTagCompound entry) {
        String key = "S" + slot;
        if (entry.isEmpty()) draft.removeTag(key);
        else draft.setTag(key, entry);
        updateIcon(slot);
        revalidate();
    }

    private void updateIcon(int slot) {
        NBTTagCompound entry = entry(slot);
        icons[slot] = ItemStack.EMPTY;
        labels[slot] = entry.getString("Id");
        if (!entry.isEmpty() && entry.getByte("K") == RouteFilter.ITEM) {
            try {
                icons[slot] = RouteFilter.ghostItem(entry);
                labels[slot] = icons[slot].getDisplayName();
            } catch (RuntimeException malformed) {
                // Keep the raw slot visible so the user can clear it.
            }
        }
    }

    Rectangle panelArea() { return new Rectangle(x, y, WIDTH, HEIGHT); }

    Rectangle ghostArea(int slot) {
        return new Rectangle(x + 13 + 41 * slot, y + 27, 36, 25);
    }

    void acceptGhost(int slot, Object ingredient) {
        try {
            NBTTagCompound newGhost;
            if (ingredient instanceof ItemStack stack) {
                NBTTagCompound card=RecipeCardItem.ghostRecipe(stack);
                if(card!=null&&!card.isEmpty()){
                    pickedRecipe=card;error="";
                    refresh();return;
                }
                newGhost=RouteFilter.itemGhost(stack);
            }
            else if (ingredient instanceof FluidStack fluid) newGhost = RouteFilter.fluidGhost(fluid);
            else return;
            NBTTagCompound prior = entry(slot);
            // Preserve the chosen allow/deny disposition, but bindings tied to the
            // previous sample cannot silently follow a new ingredient.
            if (prior.getBoolean("D")) newGhost.setBoolean("D", true);
            kinds[slot] = newGhost.getByte("K");
            write(slot, newGhost);
            select(slot);
        } catch (RuntimeException incompatible) {
            error = tr("invalid_ghost");
        }
    }

    private GuiButton button(int id, int row, int col, int width) {
        GuiButton created = new GuiButton(id, x + col, y + row, width, 18, "");
        buttonList.add(created);
        return created;
    }

    @Override public void initGui() {
        x = (width - WIDTH) / 2;
        y = (height - HEIGHT) / 2;
        bankMode = button(8,4,147,109);
        type = button(0, 67, 12, 116);
        mode = button(1, 67, 140, 116);
        deny = button(2, 89, 12, 116);
        any = button(3, 89, 140, 116);
        hand = button(4, 111, 12, 53);
        inventory = button(10, 111, 68, 60);
        clear = button(5, 111, 140, 116);
        button(6, 184, 12, 116).displayString = tr("cancel");
        save = button(7, 184, 140, 116);
        save.displayString = tr("done");
        resource = new GuiTextField(20, fontRenderer, x + 13, y + 113, 114, 16);
        resource.setMaxStringLength(96);
        paths = new GuiTextField(21, fontRenderer, x + 13, y + 133, 114, 16);
        choose = button(9, 132, 140, 116);
        scan = button(11,153,12,116);
        target = button(12,153,140,116);
        paths.setMaxStringLength(FilterPolicy.MAX_SELECTION);
        revalidate();
        select(selected);
    }

    private void select(int slot) {
        selected = slot;
        NBTTagCompound entry = entry(slot);
        resource.setText(kinds[slot] == RouteFilter.ITEM ? "" : entry.getString("Id"));
        paths.setText(entry.getString("P"));
        resource.setFocused(false);
        paths.setFocused(false);
        refresh();
    }

    private void refresh() {
        NBTTagCompound chosen = entry(selected);
        int kind = kinds[selected], rule = chosen.getByte("M");
        boolean present = !chosen.isEmpty();
        type.displayString = tr("kind" + kind);
        type.enabled = !present;
        mode.displayString = present ? tr(rule == RouteFilter.NAME && kind != RouteFilter.ITEM
                ? "mode_name" : "mode" + rule) : tr("empty");
        mode.enabled = present && kind != RouteFilter.GAS;
        deny.displayString = tr(chosen.getBoolean("D") ? "deny" : "allow");
        deny.enabled = present;
        any.displayString = tr(chosen.getBoolean("A") ? "any" : "all");
        any.enabled = present && rule == FilterPolicy.SELECTED && !chosen.getBoolean("L");
        hand.displayString = tr("offhand_short");
        hand.visible = kind == RouteFilter.ITEM;
        hand.enabled = hand.visible;
        inventory.displayString = tr("inventory");
        inventory.visible = hand.visible;
        inventory.enabled = inventory.visible;
        clear.displayString = tr("clear");
        clear.enabled = present;
        resource.setVisible(kind != RouteFilter.ITEM);
        choose.visible = present && (rule == FilterPolicy.SELECTED || rule == FilterPolicy.ORE);
        choose.enabled = choose.visible;
        choose.displayString = tr(rule == FilterPolicy.ORE ? "choose_ore" : "choose_nbt");
        paths.setVisible(choose.visible && !chosen.hasKey("Rules"));
        if (!resource.getVisible()) resource.setFocused(false);
        if (!paths.getVisible()) paths.setFocused(false);
        bankMode.displayString = tr(draft.getBoolean("All") ? "bank_all" : "bank_any");
        scan.displayString=I18n.format("omni.ext.machine_scan");
        scan.enabled=scanRequest!=null;
        target.displayString=I18n.format("omni.ext.delivery")+(chosen.hasKey("T")?" *":"");
        target.enabled=present&&!chosen.getBoolean("D");
        save.enabled = valid != null;
    }

    private void revalidate() {
        valid = null;
        error = "";
        for (int i = 0; i < RouteFilter.SIZE; ++i) {
            NBTTagCompound candidate = entry(i);
            if (candidate.isEmpty()) continue;
            NBTTagCompound one = new NBTTagCompound();
            one.setTag("S0", candidate);
            try {
                RouteFilter.read(one);
            } catch (RuntimeException incomplete) {
                error = tr("invalid_rule", i + 1);
                return;
            }
        }
        try {
            valid = RouteFilter.read(draft).write();
        } catch (RuntimeException oversized) {
            error = tr("bank_limit");
        }
    }

    @Override protected void actionPerformed(GuiButton button) {
        NBTTagCompound chosen = entry(selected).copy();
        switch (button.id) {
            case 0 -> {
                kinds[selected] = switch (kinds[selected]) {
                    case RouteFilter.ITEM -> RouteFilter.FLUID;
                    case RouteFilter.FLUID -> RouteFilter.GAS;
                    default -> RouteFilter.ITEM;
                };
                select(selected);
            }
            case 1 -> {
                int prior = chosen.getByte("M");
                int kind = kinds[selected];
                int next = switch (prior) {
                    case FilterPolicy.EXACT -> FilterPolicy.ITEM;
                    case FilterPolicy.ITEM -> kind == RouteFilter.ITEM ? FilterPolicy.ORE : FilterPolicy.SELECTED;
                    case FilterPolicy.ORE -> FilterPolicy.SELECTED;
                    default -> chosen.getBoolean("C") ? FilterPolicy.ITEM : FilterPolicy.EXACT;
                };
                chosen.setByte("M", (byte) next);
                chosen.removeTag("A");
                chosen.removeTag("L");
                chosen.removeTag("P");
                chosen.removeTag("Rules");
                write(selected, chosen);
                select(selected);
            }
            case 2 -> {
                chosen.setBoolean("D", !chosen.getBoolean("D"));
                if(chosen.getBoolean("D"))chosen.removeTag("T");
                write(selected, chosen);
            }
            case 3 -> {
                chosen.setBoolean("A", !chosen.getBoolean("A"));
                write(selected, chosen);
            }
            case 4 -> {
                if (mc.player != null) {
                    ItemStack sample = mc.player.getHeldItemOffhand();
                    if (sample.isEmpty() || sample.getItem() == Items.AIR) error = tr("invalid_ghost");
                    else acceptGhost(selected, sample);
                }
            }
            case 5 -> {
                write(selected, new NBTTagCompound());
                select(selected);
            }
            case 6 -> mc.displayGuiScreen(parent);
            case 7 -> {
                if (valid == null) return;
                submit.accept(valid.copy());
                if(pickedRecipe!=null)recipeDraft.accept(pickedRecipe.copy());
                mc.displayGuiScreen(parent);
            }
            case 8 -> {draft.setBoolean("All", !draft.getBoolean("All")); revalidate();}
            case 9 -> {
                int slot = selected;
                try {
                    mc.displayGuiScreen(new FilterConditions(this, chosen, edited -> write(slot, edited)));
                } catch (RuntimeException invalid) {
                    error = tr("invalid_rule", slot + 1);
                }
            }
            case 10 -> {
                int slot = selected;
                mc.displayGuiScreen(new FilterInventory(this, sample -> acceptGhost(slot, sample)));
            }
            case 11 -> {
                int slot=selected;
                mc.displayGuiScreen(new FilterScan(this,ticket,deviceFace,scanRequest,ghost->{
                    if(entry(slot).getBoolean("D"))ghost.setBoolean("D",true);
                    kinds[slot]=ghost.getByte("K");
                    write(slot,ghost);
                    select(slot);
                }));
            }
            case 12 -> {
                int slot=selected;
                mc.displayGuiScreen(new RuleTargetPanel(this,kinds[slot],chosen,t->{
                    if(t.isEmpty())chosen.removeTag("T");else chosen.setTag("T",t);
                    write(slot,chosen);
                }));
            }
            default -> {}
        }
        refresh();
    }

    @Override public void drawScreen(int mx, int my, float partial) {
        drawDefaultBackground();
        drawRect(x, y, x + WIDTH, y + HEIGHT, 0xf4111c25);
        drawRect(x, y, x + WIDTH, y + 2, 0xff5fe4dc);
        drawString(fontRenderer, tr("title"), x + 12, y + 9, 0xff5fe4dc);
        String label = labels[selected].isEmpty() ? tr("empty") : labels[selected];
        drawString(fontRenderer, fontRenderer.trimStringToWidth(tr("slot", selected + 1, label), 242), x + 12, y + 55, 0xffd4e2ea);
        int hovered = -1;
        for (int i = 0; i < RouteFilter.SIZE; i++) {
            var r = ghostArea(i);
            if (r.contains(mx, my)) hovered = i;
            drawRect(r.x, r.y, r.x + r.width, r.y + r.height,
                    selected == i ? 0xff50c8bf : 0xff506278);
            drawRect(r.x + 1, r.y + 1, r.x + r.width - 1, r.y + r.height - 1, 0xff1a2938);
            NBTTagCompound chosen = entry(i);
            if (chosen.isEmpty()) {
                drawCenteredString(fontRenderer, Integer.toString(i + 1), r.x + 18, r.y + 9, 0xff7f97a8);
            } else {
                if (!icons[i].isEmpty()) itemRender.renderItemAndEffectIntoGUI(icons[i], r.x + 8, r.y + 3);
                else drawCenteredString(fontRenderer, tr("icon" + chosen.getByte("K")), r.x + 17, r.y + 8, 0xffcfdee9);
                boolean denied = chosen.getBoolean("D");
                drawString(fontRenderer, denied ? "-" : "+", r.x + 27, r.y + 14, denied ? 0xffff9a85 : 0xff97ead4);
            }
        }
        resource.drawTextBox();
        paths.drawTextBox();
        if (entry(selected).hasKey("Rules", 9)) {
            int n = entry(selected).getTagList("Rules", 10).tagCount();
            drawString(fontRenderer, fontRenderer.trimStringToWidth(tr("condition_count", n), 115),
                    x + 13, y + 136, 0xffb9e2db);
        }
        String help = help();
        String footer = !error.isEmpty()?error:pickedRecipe!=null?I18n.format("omni.ext.card_selected"):help;
        drawString(fontRenderer, fontRenderer.trimStringToWidth(footer, 242), x + 12, y + 168,
                error.isEmpty() ? 0xffafc1cd : 0xffffa48c);
        super.drawScreen(mx, my, partial);
        if (hovered >= 0) {
            List<String> tooltip = new ArrayList<>();
            tooltip.add(labels[hovered].isEmpty() ? tr("empty") : labels[hovered]);
            tooltip.add(tr("drop"));
            if (entry(hovered).hasKey("Tag", 10)) {
                String keys = String.join(", ", entry(hovered).getCompoundTag("Tag").getKeySet().stream().sorted().limit(6).toList());
                if (!keys.isEmpty()) tooltip.add(fontRenderer.trimStringToWidth(tr("tag_keys", keys), 240));
            }
            drawHoveringText(tooltip, mx, my);
        } else if (mx >= x + 12 && mx < x + 256 && my >= y + 152 && my <= y + 164) {
            List<String> helpLines = fontRenderer.listFormattedStringToWidth(help, 235);
            if (entry(selected).getByte("M") == FilterPolicy.SELECTED && !entry(selected).getBoolean("L")) {
                helpLines = new ArrayList<>(helpLines);
                helpLines.addAll(fontRenderer.listFormattedStringToWidth(tr("operators"), 235));
            }
            drawHoveringText(helpLines, mx, my);
        }
    }

    private String help() {
        NBTTagCompound entry = entry(selected);
        if (entry.getByte("M") == FilterPolicy.SELECTED) {
            return tr(entry.hasKey("Rules") ? "visual_ready" : entry.getBoolean("L") ? "legacy" : "nbt_paths");
        }
        if (entry.getByte("M") == FilterPolicy.ORE) return tr("ore_name");
        if (kinds[selected] != RouteFilter.ITEM) return tr("registry_name");
        return tr("drop");
    }

    @Override public void updateScreen() {
        paths.updateCursorCounter();
        resource.updateCursorCounter();
    }

    @Override public boolean doesGuiPauseGame() { return false; }

    @Override protected void mouseClicked(int mx, int my, int mouse) throws IOException {
        if (mouse == 0) {
            for (int slot = 0; slot < RouteFilter.SIZE; ++slot) if (ghostArea(slot).contains(mx, my)) {
                select(slot);
                if(isCtrlKeyDown()&&choose.enabled&&choose.visible)actionPerformed(choose);
                else if(isCtrlKeyDown()&&target.enabled)actionPerformed(target);
                return;
            }
        }
        if (resource.getVisible()) resource.mouseClicked(mx, my, mouse);
        if (paths.getVisible()) paths.mouseClicked(mx, my, mouse);
        super.mouseClicked(mx, my, mouse);
    }

    @Override protected void keyTyped(char c, int key) throws IOException {
        if (key == 1) {
            mc.displayGuiScreen(parent);
            return;
        }
        if (resource.getVisible() && resource.textboxKeyTyped(c, key)) {
            NBTTagCompound editing = entry(selected).copy();
            String id = resource.getText().strip();
            if (id.isEmpty()) editing = new NBTTagCompound();
            else if (editing.isEmpty()) editing = RouteFilter.resourceGhost(kinds[selected], id, null);
            else if (!id.equals(editing.getString("Id"))) {
                boolean denied = editing.getBoolean("D");
                editing = RouteFilter.resourceGhost(kinds[selected], id, null);
                editing.setBoolean("D", denied);
                paths.setText("");
            }
            write(selected, editing);
            refresh();
        } else if (paths.getVisible() && paths.textboxKeyTyped(c, key)) {
            NBTTagCompound editing = entry(selected).copy();
            String input = paths.getText();
            if (!input.equals(editing.getString("P"))) {
                editing.removeTag("L");
                editing.setString("P", input);
                write(selected, editing);
                refresh();
            }
        } else {
            super.keyTyped(c, key);
        }
    }
}
