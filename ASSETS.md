# Omni Logistics | Signal steel

The item and world models share a steel housing, teal signal lights and copper accents. The project includes six PNGs. No external fonts, models or mod textures are bundled.

| Resource | Use |
| --- | --- |
| `textures/items/wrench.png` | Network wrench sprite with steel jaws, a teal collar and a copper grip. |
| `textures/items/upgrade.png` | Pixel artwork for the card badge and contacts. The six item models inherit `models/item/upgrade_card.json`. Each tier has a colored frame and one to six lit marks. |
| `textures/blocks/relay_side.png`, `relay_top.png`, `relay_bottom.png` | Steel, socket and connector surfaces referenced by `models/item/clip.json`. |
| `textures/entity/clip_frame.png` | Periodic 64 × 64 material for joined outlines, beveled sockets and tinted card surfaces. |

The item sprites and component surfaces are 16 × 16. The mounted node is drawn by `ClipRender` using the connected perimeter in `ClipFrames` and the beveled geometry in `SocketMesh`. The client traces the socket separately from the full visual border.

The 312 × 232 node screen uses Minecraft fonts, item rendering and client-drawn controls. `NodeButton` carries the selection and hover colors. The inventory, hotbar and six filter targets share the same relative coordinates for drawing and mouse input.
