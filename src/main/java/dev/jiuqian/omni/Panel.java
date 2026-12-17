package dev.jiuqian.omni;

import java.awt.Rectangle;
import java.io.IOException;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.*;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.RenderingRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.*;

@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(value = Side.CLIENT, modid = Omni.ID)
public final class Panel extends GuiScreen implements GhostReceiver {
    private final Edit.Snapshot data;
    private GuiTextField frequency, selection;
    private int x, y;
    private String ghostLabel = "";
    private boolean largeGhost;

    @SubscribeEvent
    public static void models(ModelRegistryEvent event) {
        RenderingRegistry.registerEntityRenderingHandler(Clip.class, ClipRender::new);
        for (Item item : new Item[]{Omni.shell, Omni.wrench, Omni.accelerator, Omni.clip, Omni.dimensional, Omni.nativeChip, Omni.eternal, ConsoleControl.shell}) {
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
    private GuiButton button(int id) { return buttonList.get(id); }

    private void add(int id, int col, int row, int width) {
        buttonList.add(new GuiButton(id, x + col, y + row, width, 19, ""));
    }

    @Override public Rectangle panelArea() { return new Rectangle(x,y,224,196); }

    @Override public Rectangle ghostArea() {
        return data.kind == 0 && !data.fault && data.pending == 0
                ? new Rectangle(x + 12,y + 111,139,19) : null;
    }

    @Override public void acceptGhost(ItemStack sample) {
        if (ghostArea() == null || sample.isEmpty()) return;
        try {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("id", sample.getItem().getRegistryName().toString());
            tag.setShort("Damage",(short) sample.getItemDamage());
            if (sample.hasTagCompound()) tag.setTag("tag",sample.getTagCompound());
            GhostNbt.check(tag);
            data.ghost = GhostData.encode(tag);
            data.action = 2;
            if (data.filter == 0) data.filter = 1;
            ghostLabel = sample.getDisplayName();
            largeGhost = false;
        } catch (RuntimeException oversized) {
            largeGhost = true;
        }
        refresh();
    }

    @Override public void initGui() {
        x = (width - 224) / 2;
        y = (height - 196) / 2;
        String cached = frequency == null ? data.channel : frequency.getText();
        String sel = selection == null ? data.selection : selection.getText();
        frequency = new GuiTextField(20, fontRenderer, x + 13, y + 24, 198, 16);
        frequency.setMaxStringLength(24);
        frequency.setText(cached);
        frequency.setFocused(true);
        selection = new GuiTextField(21, fontRenderer, x + 13, y + 135, 198, 15);
        selection.setMaxStringLength(96);
        selection.setText(sel);
        add(0,12,44,98); add(1,114,44,98);
        add(2,12,66,98); add(3,114,66,98);
        add(4,12,88,98); add(5,114,88,98);
        add(6,12,111,139); add(7,159,111,22); add(8,190,111,22);
        add(9,12,164,98); add(10,114,164,98);
        refresh();
    }

    private void refresh() {
        String name = data.label.isEmpty() ? tr("sample_none") : data.label;
        int count = data.chips + data.boost;
        boolean editable = !data.fault && data.pending == 0;
        String[] labels = {
            tr(data.source ? "source" : "sink"),
            tr(data.entity == 0 ? "side" : "fixed_face", tr(EnumFacing.byIndex(data.side).getName())),
            tr(data.across ? "remote" : "local"),
            data.ae ? "AE2 Supergiant" : data.kind == 3 ? "Mekanism CE" : "Forge",
            tr("medium" + data.kind),
            data.kind == 0 ? tr("filter" + data.filter) : tr("chips",count),
            data.kind == 0 ? (data.action == 1 ? tr("offhand") : data.action == 2 ? ghostLabel : name) : tr("chips",count),
            "-", "+", tr("cancel"), tr("apply")
        };
        for (GuiButton b : buttonList)
            b.displayString = fontRenderer.trimStringToWidth(labels[b.id], b.width - 6);
        for (int i=0;i<9;i++) button(i).enabled = editable;
        button(1).enabled &= data.entity == 0;
        button(3).enabled &= data.kind <= 1;
        button(4).enabled &= data.entity != 0;
        button(5).enabled &= data.kind == 0;
        button(6).enabled &= data.kind == 0;
        button(7).enabled &= data.boost > -1 && count > 0;
        button(8).enabled &= data.boost < 1 && count < 4;
        selection.setVisible((data.kind == 0 && (data.filter == 2 || data.filter == 3))
                || data.kind == 1 || data.kind == 3);
        if (!selection.getVisible()) selection.setFocused(false);
    }

    @Override protected void actionPerformed(GuiButton b) {
        switch (b.id) {
            case 0 -> data.source = !data.source;
            case 1 -> data.side = (data.side + 1) % 6;
            case 2 -> data.across = !data.across;
            case 3 -> data.ae = !data.ae;
            case 4 -> { data.kind = (data.kind + 1) % 4; data.ae = false; selection.setText(""); }
            case 5 -> { data.filter = (data.filter + 1) % 5; selection.setText(""); }
            case 6 -> { data.action = data.action == 0 ? 1 : 0; largeGhost = false;
                        if (data.action == 1 && data.filter == 0) data.filter = 1; }
            case 7 -> data.boost--;
            case 8 -> data.boost++;
            case 9 -> mc.displayGuiScreen(null);
            case 10 -> {
                Edit.Request m = new Edit.Request();
                m.where = data.where;
                m.entity = data.entity;
                m.token = data.token;
                m.channel = frequency.getText().toLowerCase(Locale.ROOT);
                m.selection = selection.getText();
                m.filter = data.filter;
                m.action = data.action;
                m.ghost = data.action == 2 && data.kind == 0 && data.filter != 0 ? data.ghost : new byte[0];
                m.kind = data.kind;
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
        drawString(fontRenderer,tr("title"),x+12,y+9,0x5fe4dc);
        String name = frequency.getText().toLowerCase(Locale.ROOT);
        boolean valid = name.isEmpty() || Policy.valid(name);
        button(10).enabled = valid && !data.fault && data.pending == 0 && !largeGhost;
        String info = data.fault ? tr("fault") : data.pending > 0 ? tr("pending",data.pending)
             : largeGhost ? tr("ghost_large") : !valid ? tr("invalid")
             : data.kind == 1 && data.ae ? tr("ae_fluid")
             : data.kind != 0 && selection.getVisible() ? tr("resource")
             : data.filter == 2 ? tr("nbt_keys") : data.filter == 3 ? tr("ore_key")
             : data.ae ? tr("exact") : tr("rate",data.chips+data.boost,Policy.rate(data.kind,data.chips+data.boost));
        drawString(fontRenderer,fontRenderer.trimStringToWidth(info,200),x+12,y+152,
                button(10).enabled ? 0xddedf0 : 0xffac86);
        frequency.drawTextBox();
        selection.drawTextBox();
        super.drawScreen(mx,my,partial);
    }

    @Override public void updateScreen() { frequency.updateCursorCounter(); selection.updateCursorCounter(); }
    @Override public boolean doesGuiPauseGame() { return false; }
    @Override protected void mouseClicked(int mx, int my, int button) throws IOException {
        frequency.mouseClicked(mx,my,button);
        if (selection.getVisible()) selection.mouseClicked(mx,my,button);
        super.mouseClicked(mx,my,button);
    }
    @Override protected void keyTyped(char c,int key) throws IOException {
        if (!frequency.textboxKeyTyped(c,key) && !selection.textboxKeyTyped(c,key)) super.keyTyped(c,key);
    }
}
