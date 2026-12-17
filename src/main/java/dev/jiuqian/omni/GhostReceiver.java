package dev.jiuqian.omni;

import java.awt.Rectangle;
import net.minecraft.item.ItemStack;

/** Screen coordinates. Receiving a ghost changes only a draft until the user applies it. */
interface GhostReceiver {
    Rectangle panelArea();
    Rectangle ghostArea(); // null if disabled
    void acceptGhost(ItemStack sample);
}
