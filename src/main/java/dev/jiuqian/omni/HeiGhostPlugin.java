package dev.jiuqian.omni;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IGhostIngredientHandler;
import mezz.jei.api.gui.IGuiProperties;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

@JEIPlugin
@SideOnly(Side.CLIENT)
public final class HeiGhostPlugin implements IModPlugin, IGhostIngredientHandler<ChannelFilters> {
    @Override public void register(IModRegistry registry) {
        // HEI needs the occupied screen bounds for plain GuiScreen as well as the targets.
        registry.addGuiScreenHandler(MatrixPanel.class,p->new Bounds(MatrixPanel.class,p.panelArea(),p.width,p.height));
        registry.addGhostIngredientHandler(MatrixPanel.class,new NodeGhost());
        registry.addGuiScreenHandler(ChannelFilters.class, p -> new Bounds(ChannelFilters.class, p.panelArea(), p.width, p.height));
        registry.addGhostIngredientHandler(ChannelFilters.class, this);
        registry.addGuiScreenHandler(RecipeEditor.class, p -> new Bounds(RecipeEditor.class, p.panelArea(), p.width, p.height));
        registry.addGhostIngredientHandler(RecipeEditor.class, new RecipeGhost());
    }

    private record Bounds(Class<? extends GuiScreen> type, Rectangle area, int width, int height) implements IGuiProperties {
        @Override public Class<? extends GuiScreen> getGuiClass() { return type; }
        @Override public int getGuiLeft() { return area.x; }
        @Override public int getGuiTop() { return area.y; }
        @Override public int getGuiXSize() { return area.width; }
        @Override public int getGuiYSize() { return area.height; }
        @Override public int getScreenWidth() { return width; }
        @Override public int getScreenHeight() { return height; }
    }

    private static boolean supported(Object ingredient) {
        return (ingredient instanceof ItemStack stack && !stack.isEmpty())
                || (ingredient instanceof FluidStack fluid && fluid.getFluid() != null);
    }

    @Override public <I> List<Target<I>> getTargets(ChannelFilters panel, I ingredient, boolean doStart) {
        if (!supported(ingredient)) return List.of();
        List<Target<I>> targets = new ArrayList<>(RouteFilter.SIZE);
        for (int i = 0; i < RouteFilter.SIZE; ++i) {
            int slot = i;
            Rectangle area = panel.ghostArea(slot);
            targets.add(new Target<I>() {
                @Override public Rectangle getArea() { return new Rectangle(area); }
                @Override public void accept(I value) {
                    if (supported(value) && Minecraft.getMinecraft().currentScreen == panel
                            && area.equals(panel.ghostArea(slot))) panel.acceptGhost(slot, value);
                }
            });
        }
        return List.copyOf(targets);
    }

    @Override public void onComplete() {}

    private static final class NodeGhost implements IGhostIngredientHandler<MatrixPanel> {
        @Override public <I> List<Target<I>> getTargets(MatrixPanel panel,I ingredient,boolean start){
            if(!supported(ingredient)||!panel.acceptsGhosts())return List.of();
            List<Target<I>> targets=new ArrayList<>();
            for(int i=0;i<RouteFilter.SIZE;i++){
                int slot=i;
                Rectangle area=panel.ghostArea(slot);
                targets.add(new Target<I>(){
                    @Override public Rectangle getArea(){return new Rectangle(area);}
                    @Override public void accept(I value){
                        if(supported(value)&&Minecraft.getMinecraft().currentScreen==panel
                                &&panel.acceptsGhosts()&&area.equals(panel.ghostArea(slot)))panel.acceptGhost(slot,value);
                    }
                });
            }
            return List.copyOf(targets);
        }
        @Override public void onComplete(){}
    }

    private static final class RecipeGhost implements IGhostIngredientHandler<RecipeEditor> {
        @Override public <I> List<Target<I>> getTargets(RecipeEditor editor,I ingredient,boolean start){
            if(!supported(ingredient))return List.of();
            List<Target<I>> targets=new ArrayList<>(RecipeEditor.SIZE);
            for(int i=0;i<RecipeEditor.SIZE;i++){
                int slot=i;
                Rectangle area=editor.ghostArea(slot);
                targets.add(new Target<I>(){
                    @Override public Rectangle getArea(){return new Rectangle(area);}
                    @Override public void accept(I value){
                        if(supported(value)&&Minecraft.getMinecraft().currentScreen==editor
                                &&area.equals(editor.ghostArea(slot)))editor.acceptGhost(slot,value);
                    }
                });
            }
            return List.copyOf(targets);
        }
        @Override public void onComplete(){}
    }
}
