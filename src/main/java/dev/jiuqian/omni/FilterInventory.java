package dev.jiuqian.omni;

import java.io.IOException;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Renders the player's live inventory without opening or mutating a container. */
@SideOnly(Side.CLIENT)
final class FilterInventory extends GuiScreen {
    private final ChannelFilters parent;
    private final Consumer<ItemStack> choose;
    private int x, y;

    FilterInventory(ChannelFilters parent, Consumer<ItemStack> choose) {
        this.parent = parent;
        this.choose = choose;
    }

    @Override public void initGui() {
        x = (width - 216) / 2;
        y = (height - 150) / 2;
        buttonList.add(new GuiButton(0, x + 128, y + 120, 74, 18, FilterConditions.tr("cancel")));
    }

    private ItemStack stack(int i) {
        if (mc.player == null) return ItemStack.EMPTY;
        if (i == 36) return mc.player.getHeldItemOffhand();
        int slot = i < 27 ? i + 9 : i - 27;
        var inventory = mc.player.inventory.mainInventory;
        return slot < inventory.size() ? inventory.get(slot) : ItemStack.EMPTY;
    }

    private int left(int i) { return x + 15 + (i % 9) * 21; }
    private int top(int i) { return y + 27 + (i / 9) * 21 + (i >= 27 ? 6 : 0); }

    private int hit(int mx, int my) {
        for (int i = 0; i <= 36; i++) {
            int sx = left(i), sy = top(i);
            if (mx >= sx && mx < sx + 18 && my >= sy && my < sy + 18) return i;
        }
        return -1;
    }

    @Override public void drawScreen(int mx, int my, float partial) {
        drawDefaultBackground();
        drawRect(x, y, x + 216, y + 150, 0xf4111c25);
        drawRect(x, y, x + 216, y + 2, 0xff5fe4dc);
        drawString(fontRenderer, FilterConditions.tr("inventory_title"), x + 15, y + 9, 0xff6ee8dd);
        int hover = hit(mx, my);
        for (int i = 0; i <= 36; i++) {
            int sx = left(i), sy = top(i);
            drawRect(sx, sy, sx + 18, sy + 18, i == hover ? 0xff47796d : 0xff354757);
            ItemStack stack = stack(i);
            if (!stack.isEmpty()) {
                RenderHelper.enableGUIStandardItemLighting();
                itemRender.renderItemAndEffectIntoGUI(stack, sx + 1, sy + 1);
                RenderHelper.disableStandardItemLighting();
            }
        }
        drawString(fontRenderer, FilterConditions.tr("offhand_label"), x + 39, top(36) + 5, 0xffb2c2cf);
        super.drawScreen(mx, my, partial);
        if (hover >= 0 && !stack(hover).isEmpty()) renderToolTip(stack(hover), mx, my);
    }

    @Override protected void mouseClicked(int mx, int my, int mouse) throws IOException {
        int slot = hit(mx, my);
        if (mouse == 0 && slot >= 0) {
            ItemStack sample = stack(slot);
            if (!sample.isEmpty()) {
                choose.accept(sample);
                mc.displayGuiScreen(parent);
            }
            return;
        }
        super.mouseClicked(mx, my, mouse);
    }

    @Override protected void actionPerformed(GuiButton button) { mc.displayGuiScreen(parent); }

    @Override protected void keyTyped(char c, int key) throws IOException {
        if (key == 1) mc.displayGuiScreen(parent);
        else super.keyTyped(c, key);
    }

    @Override public boolean doesGuiPauseGame() { return false; }
}
