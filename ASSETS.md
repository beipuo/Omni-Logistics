# Omni Logistics | Signal steel

Original pixel designs for this local project. The pixel grids, color ramps,
panel geometry and model bindings were authored from scratch. The PNGs
were encoded directly from pixel coordinates and grids with Python's standard
library. No external art, fonts, logos, mod files or model geometry were used.
Vanilla model parents are referenced by name; they are not bundled.

* Relay: a cyan annular socket on each side, four spokes around a lit hub
  on top and a recessed copper connector underneath. All faces are opaque.
* Wrench: open steel jaws with a turquoise collar and a copper grip.
* Accelerator: two amber chevrons on a three-pin cartridge.
* GUI: 224 x 196 at (0, 0) on a 256 x 256 transparent sheet. The frame has
  cyan edge lighting and amber registration marks, not interactive controls.
  Buttons, input and translated text are drawn separately by the client.

Sprites: 16 x 16. Panel: #152331. Signal: #5FE4DC. Copper: #ED8C4A.

* Installed Clip: the renderer builds an open, installation-face-only frame
  around the visible connected outline. The original 64 × 64 signal-steel
  material is periodic across both UV axes; steel and teal edge bands are
  generated in the mesh, not by copying a connected-texture atlas.
