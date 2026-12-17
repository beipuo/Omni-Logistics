package dev.jiuqian.omni;

import java.io.IOException;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.*;

@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(value = Side.CLIENT, modid = Omni.ID)
public final class Panel extends GuiScreen {
    private final Edit.Snapshot data;
    private GuiTextField field;
    private int x, y;
    private GuiButton save;

    @SubscribeEvent
    public static void models(ModelRegistryEvent event) {
        for (Item item : new Item[]{Omni.shell, Omni.wrench, Omni.accelerator}) {
            ModelLoader.setCustomModelResourceLocation(item, 0,
                    new ModelResourceLocation(item.getRegistryName(), "inventory"));
        }
    }

    static void open(Edit.Snapshot snapshot) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> {
            if (client.player != null) client.displayGuiScreen(new Panel(snapshot));
        });
    }

    private Panel(Edit.Snapshot snapshot) { data = snapshot; }

    private String tr(String key, Object... args) { return I18n.format("omni." + key, args); }

    private void add(int id, int col, int row, int width) {
        buttonList.add(new GuiButton(id, x + col, y + row, width, 20, ""));
    }

    @Override public void initGui() {
        x = (width - 224) / 2;
        y = (height - 196) / 2;
        String cached = field == null ? data.channel : field.getText();
        field = new GuiTextField(0, fontRenderer, x + 13, y + 29, 198, 16);
        field.setMaxStringLength(24);
        field.setText(cached);
        field.setFocused(true);
        add(0, 12, 51, 98);
        add(1, 114, 51, 98);
        add(2, 12, 74, 98);
        add(3, 114, 74, 98);
        add(4, 12, 97, 200);
        add(5, 12, 120, 24);
        add(6, 188, 120, 24);
        add(7, 12, 164, 98);
        add(8, 114, 164, 98);
        save = buttonList.get(8);
        refresh();
    }

    private void refresh() {
        String name = data.label.isEmpty() ? tr("any") : data.label;
        String[] labels = {
            tr(data.source ? "source" : "sink"),
            tr("side", tr(EnumFacing.byIndex(data.side).getName())),
            tr(data.across ? "remote" : "local"),
            data.ae ? "AE2 Supergiant" : "Forge",
            data.filter == 0 ? tr("keep", name) : tr(data.filter == 1 ? "offhand" : "clear"),
            "-", "+", tr("cancel"), tr("apply")
        };
        for (GuiButton b : buttonList) b.displayString = fontRenderer.trimStringToWidth(labels[b.id], b.width - 6);
        buttonList.get(5).enabled = data.boost > -1 && data.chips + data.boost > 0;
        buttonList.get(6).enabled = data.boost < 1 && data.chips + data.boost < 4;
    }

    @Override protected void actionPerformed(GuiButton b) {
        switch (b.id) {
            case 0 -> data.source = !data.source;
            case 1 -> data.side = (data.side + 1) % 6;
            case 2 -> data.across = !data.across;
            case 3 -> data.ae = !data.ae;
            case 4 -> data.filter = (data.filter + 1) % 3;
            case 5 -> data.boost--;
            case 6 -> data.boost++;
            case 7 -> mc.displayGuiScreen(null);
            case 8 -> {
                Edit.Request m = new Edit.Request();
                m.where = data.where;
                m.token = data.token;
                m.channel = field.getText().toLowerCase(Locale.ROOT);
                m.filter = data.filter;
                m.boost = data.boost;
                m.side = data.side;
                m.ae = data.ae;
                m.source = data.source;
                m.across = data.across;
                Omni.wire.sendToServer(m);
                mc.displayGuiScreen(null);
            }
        }
        refresh();
    }

    @Override public void drawScreen(int mx, int my, float partial) {
        drawDefaultBackground();
        GlStateManager.color(1, 1, 1, 1);
        mc.getTextureManager().bindTexture(Omni.id("textures/gui/relay.png"));
        drawTexturedModalRect(x, y, 0, 0, 224, 196);
        drawString(fontRenderer, tr("title"), x + 12, y + 12, 0x5fe4dc);
        int count = data.chips + data.boost;
        drawCenteredString(fontRenderer, tr("boost", count, Policy.cap(count)), x + 112, y + 126, 0xddedf0);
        String value = field.getText().toLowerCase(Locale.ROOT);
        boolean valid = value.isEmpty() || Policy.valid(value);
        save.enabled = valid && !data.fault && data.pending == 0;
        String info = data.fault ? tr("fault") : data.pending > 0 ? tr("pending", data.pending)
                : !valid ? tr("invalid") : data.ae ? tr("exact") : value.isEmpty() ? tr("off") : tr("ready");
        drawString(fontRenderer, fontRenderer.trimStringToWidth(info, 200),
                x + 12, y + 148, save.enabled ? 0xddedf0 : 0xffac86);
        field.drawTextBox();
        super.drawScreen(mx, my, partial);
    }

    @Override public void updateScreen() { field.updateCursorCounter(); }
    @Override public boolean doesGuiPauseGame() { return false; }
    @Override protected void mouseClicked(int mx, int my, int button) throws IOException {
        field.mouseClicked(mx, my, button);
        super.mouseClicked(mx, my, button);
    }
    @Override protected void keyTyped(char c, int key) throws IOException {
        if (!field.textboxKeyTyped(c, key)) super.keyTyped(c, key);
    }
}
