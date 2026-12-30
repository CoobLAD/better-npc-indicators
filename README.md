# Better NPC Indicators

A RuneLite plugin that draws the **Highlight Tile** and **Highlight True Tile** overlays from the
built-in [NPC Indicators](https://github.com/runelite/runelite/wiki/NPC-Indicators) plugin
*underneath* the NPC, instead of over the top of it. It is the NPC Indicators equivalent of the
"Draw overlays below NPC" option in [Improved Tile Indicators](https://github.com/LeikvollE/tileindicators).

**Requires the GPU plugin** (or 117 HD). Without GPU the overlay is painted straight onto the
scene, so there is no way to put the NPC "on top", and the plugin does nothing.

Keep NPC Indicators turned on and configured as normal. This plugin does not draw anything of its
own; it just moves what NPC Indicators draws behind the NPC.

## How it works

NPC Indicators draws its tiles onto RuneLite's 2D overlay layer, which the GPU plugin composites
over the 3D scene. This plugin runs immediately after that overlay and erases the NPC's projected
model triangles out of the overlay layer, so the game scene - and therefore the NPC - shows through
on top of the highlight.

To know which NPCs to apply this to, the plugin applies the same rules NPC Indicators does, using
NPC Indicators' own settings:

- the "NPCs to highlight" list, wildcards included (Tag-All / Un-tag-All write to this list)
- the plain right-click **Tag** / **Un-tag** options, mirrored by watching for those menu clicks
- the global highlight style toggles (Tile, True Tile, South West Tile, South West True Tile, Hull, Outline)
- the per-NPC style chosen from the colour picker's style menu
- "Ignore dead NPCs" and "Ignore pets"

Tags behave as they do in NPC Indicators: they last until you log out or hop, and are not kept
inside instances.

## Config

| Option | Default | What it does |
| --- | --- | --- |
| Draw highlights below NPCs | on | The main toggle. Turn off to get standard NPC Indicators behaviour back. |
| Tile styles only | on | Only affect NPCs highlighted with Tile, True Tile, SW Tile or SW True Tile. Turn off to also push Hull / Outline highlights behind the model. |
| NPC limit | 10 | Max highlighted NPCs processed per frame, closest first. Each one costs FPS, so keep it low in crowded areas. Best used for bosses. |

## Building / running

Standard RuneLite external plugin layout. Open the folder in IntelliJ and run
`BetterNpcIndicatorsPluginTest` to launch the client with the plugin loaded, or `./gradlew build`
to produce a jar.

## Notes

- Anything drawn on the overlay layer at or below priority 0.6 (NPC Indicators tiles, player tile
  indicators, ground markers, etc.) will be covered by the NPC. Overlays with a higher priority still
  draw on top.
- NPC name labels from NPC Indicators are drawn at the same time as the tiles, so where a name overlaps
  the model it will be covered too. Same behaviour as Improved Tile Indicators.
- Can run alongside Improved Tile Indicators; both erase at the same priority.

Erase technique adapted from Improved Tile Indicators by LeikvollE (BSD-2-Clause).
