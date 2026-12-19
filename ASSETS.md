# Omni Logistics | Signal steel

The item and world models share a steel housing, teal signal lights and copper accents. The project includes eight PNGs. No external fonts, models or mod textures are bundled.

| Resource | Use |
| --- | --- |
| `textures/items/wrench.png` | Network wrench sprite with steel jaws, a teal collar and a copper grip. |
| `textures/items/upgrade.png` | Pixel artwork for the card badge and contacts. The six item models inherit `models/item/upgrade_card.json`. Each tier has a colored frame and one to six lit marks. |
| `textures/blocks/relay_side.png`, `relay_top.png`, `relay_bottom.png`, `relay_out.png` | Only relay_side is used for all twelve rails in `models/item/clip.json`. |
| `textures/entity/clip_frame.png` | 64 × 64 card material. The mounted frame and joined outlines sample one fixed texel for flat colors. |
| `textures/gui/ore.png` | 256 × 256 GUI atlas. The first row contains 8 × 8 nine-slice sprites in OreSkin enum order. The second contains a direction arrow and a status pixel. |

Both node models have twelve rails. The mounted frame spans 7/16 of a block before scaling to fit its host. All rails share one idle color. Front uprights show active transfers or warnings. The selection box includes the hollow center. The joined perimeter remains separate.

The GUI uses the [Minecraft component palette](https://www.minecraft.net/webui/mc-components.min.css) with core greens and greys, plus Dungeons warning and error colors. The layout and texture artwork are specific to Omni. Minecraft handles text, items and text editing.
