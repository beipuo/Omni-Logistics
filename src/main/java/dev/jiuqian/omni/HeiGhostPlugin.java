package dev.jiuqian.omni;

import java.awt.Rectangle;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IGhostIngredientHandler;
import mezz.jei.api.gui.IGuiProperties;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

@JEIPlugin
@SideOnly(Side.CLIENT)
public final class HeiGhostPlugin implements IModPlugin, IGhostIngredientHandler<Panel> {
    @Override public void register(IModRegistry registry) {
        // Panel is a GuiScreen, not a GuiContainer: HEI needs its occupied area too.
        registry.addGuiScreenHandler(Panel.class, p -> new Bounds(p.panelArea(), p.width, p.height));
        registry.addGhostIngredientHandler(Panel.class, this);
    }

    private record Bounds(Rectangle area, int width, int height) implements IGuiProperties {
        @Override public Class<? extends GuiScreen> getGuiClass() { return Panel.class; }
        @Override public int getGuiLeft() { return area.x; }
        @Override public int getGuiTop() { return area.y; }
        @Override public int getGuiXSize() { return area.width; }
        @Override public int getGuiYSize() { return area.height; }
        @Override public int getScreenWidth() { return width; }
        @Override public int getScreenHeight() { return height; }
    }

    @Override public <I> List<Target<I>> getTargets(Panel panel, I ingredient, boolean doStart) {
        if (!(ingredient instanceof ItemStack item) || item.isEmpty()) return List.of();
        Rectangle area = panel.ghostArea();
        if (area == null || area.isEmpty()) return List.of();
        return List.of(new Target<I>() {
            @Override public Rectangle getArea() { return new Rectangle(area); }
            @Override public void accept(I value) {
                if (!(value instanceof ItemStack stack) || Minecraft.getMinecraft().currentScreen != panel
                        || !area.equals(panel.ghostArea())) return;
                ItemStack sample;
                try {
                    sample = FilterPolicy.copyOne(stack);
                } catch (IllegalArgumentException invalid) {
                    return; // Unsupported wildcard or excessive tag: leave the draft unchanged.
                }
                panel.acceptGhost(sample);
            }
        });
    }

    @Override public void onComplete() {}
}
