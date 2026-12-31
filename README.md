# Tellus LOD

Far terrain (LOD) for [Tellus Orogeny](https://github.com/DLAutyba/tellus-orogeny) on **Minecraft 1.21.1 / NeoForge**.
The land is worked out straight from the generator, without generating chunks.

> **Status: experimental test mod (0.29.0).** A small "child" project of Tellus Orogeny by the same author, to try
> out far terrain. It is not finished, may break, is slower and coarser than mature LOD mods, and is not a part of
> the main mod. Back up worlds you care about. Описание по-русски: [docs/HANDOFF.md](docs/HANDOFF.md).

![Forest and mountains in the far terrain (0.25.0, cloud test, software rendering)](docs/images/0.25-forest-and-mountains.png)

## Versions it works with

| | |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.72 or newer (21.1); built with 21.1.269 |
| Java | 21 |
| Tellus Orogeny | 0.8.18 or newer; built and run with 0.8.26. With 0.8.18 the tests pass, the game was not run |

Client side. Single player and the host of a LAN game, only in the overworld of a Tellus Orogeny world.

## Download and install

The jar is in [`dist/`](dist). Put it into `mods` next to Tellus Orogeny and remove older `tellus_lod` jars.

- **K** turns the far terrain on and off, **F3** shows its counters (`Tellus LOD` lines).
- Settings: with Sodium, a **Tellus LOD** section in Video Settings; else Mods → Tellus LOD → Config, or `config/tellus_lod-client.toml`.

## Reporting a problem

`dist/tellus_report-1.0.0.jar` is a separate little mod, not needed to play. With it in `mods`:

1. Say what is wrong in chat: `/tellusreport the forest flickers when I turn`.
2. Press **F8** while the problem is on the screen.
3. Send `tellus_report/report-….txt` and the picture in `tellus_report/screenshots/` from the game folder.

The file holds the machine (processor threads, memory, video card), the mods, the frame rate of the last 30 seconds
with its 1% low, the settings and counters of Tellus LOD, the warnings and errors since the start and the last crash.
The computer user's name, tokens and addresses are taken out. Nothing is sent anywhere. Read the file before you send it.

## Features (current)

- Own renderer and quadtree of tiles; distance 32768 chunks by default, up to 262144 (experimental)
- A quick draft first, then the full picture; disk cache in the world's folder, with a size limit
- Close by: the game's blocks and textures, trees block by block, grass and flowers
- Real chunks: where you have been, the far land shows what is really there, buildings too
- Finer through a zoom (up to 100×) and the spyglass
- Sharpness and video memory set themselves
- Land hidden behind mountains is not drawn; haze, optional world curvature, half or double resolution

## What it does not do yet

- Far from where you have been, trees and ground are worked out and differ from the real ones
- Cells far away are several pixels large, not one; colours there are taken from one point (speckle)
- Slow generation of new far land; it costs much FPS in software rendering (see [docs/PLAN.md](docs/PLAN.md))
- No shaders support; Iris, resource packs and long sessions are **not tested**; Sodium 0.8.15 was only started and its menu used
- No other generators, no caves, no dedicated servers
- FPS on real video cards has not been measured by the developer (there is none in the build machine)

## Roadmap

1. **Speed:** draw only the sides that can be seen, fewer draw calls, cheaper far trees
2. **Sharpness:** smaller cells once they are cheap, averaged far colours, a real upscaler
3. **Faster generation:** less work per point, later part of it on the video card
4. **Fit with the game:** soft edge at the chunks, clouds, Sodium and Iris
5. **Wider:** other generators, multiplayer, 3D detail (arches, overhangs, cave mouths)

The analysis behind it: [docs/PLAN.md](docs/PLAN.md). History: [CHANGELOG.md](CHANGELOG.md).

## Building

Requires JDK 21.

```
./gradlew build                          # jar in build/libs
./gradlew runClient -PquickWorld=<name>  # start straight into a world of run/saves
```

## Credits

- Made by DLAutyba with the help of Claude (Anthropic), which wrote the code.
- Visual goals taken from what Voxy, Distant Horizons and SeedGen Vulkanite show and describe. **This mod contains
  no code of theirs**; all rights to them belong to their authors.
- `libs/tellus_orogeny-*.jar` is Tellus Orogeny (MPL-2.0, same author), used to build against.

## License

Copyright (c) 2026 DLAutyba. [MPL-2.0](LICENSE), the same as Tellus Orogeny: use and share the mod freely, also in
modpacks; whoever changes its files and passes them on keeps those files open under the same licence and keeps the
notice of the author. Versions before 0.26.1 were given out with all rights reserved. Contains template files from the
NeoForge MDK, MIT, see [TEMPLATE_LICENSE.txt](TEMPLATE_LICENSE.txt). The Gradle wrapper is Apache-2.0.

Minecraft is a trademark of Mojang AB. This project is not affiliated with Mojang or Microsoft.
