# Vanadium

One Fabric performance mod for Minecraft 1.21.11 to 26.3, in place of several. It covers chunk building, terrain drawing, mobs, particles, the HUD, memory, loading, world generation, networking and frame pacing.

Beta. Needs Fabric Loader 0.20 or newer. Fabric API is optional. Use it instead of Ephemera and Sodium: it refuses to start next to Ephemera, and switches its own terrain engine off next to Sodium.

It runs next to Polydium, ImmediatelyFast, Lithium, C2ME, BadOptimizations, Particle Core and similar mods. Where one of them changes the same code, Vanadium's version switches itself off and theirs is used.

Settings are under **Options → Video Settings**.

## Minecraft versions

Each Minecraft version has its own jar. Take the one that names your version.

| Jar | Minecraft | Java | Graphics |
|---|---|---|---|
| `mc26.3` | 26.3 | 25 | Vulkan and OpenGL |
| `mc26.2` | 26.2 | 25 | Vulkan and OpenGL |
| `mc26.1-26.1.2` | 26.1, 26.1.1 and 26.1.2 | 25 | Vanadium's own Vulkan, and OpenGL |
| `mc1.21.11` | 1.21.11 | 21 | Vanadium's own Vulkan, and OpenGL |

Minecraft itself has no Vulkan before 26.2, so the two older jars bring a Vulkan renderer that Vanadium wrote for them. The whole game draws through it, with Vanadium's terrain and mob drawing on top. It needs Vulkan 1.2 with dynamic rendering and push descriptors, on Windows or Linux (x64). The game starts on OpenGL instead when the graphics card can't run it, when a mod that draws with OpenGL itself is installed (Sodium, Iris, Distant Horizons and others), when **Vulkan Renderer** is off under Screen, or when the last start on Vulkan did not get as far as drawing.

The older jars have the same menu, Auto Setup, Hold my FPS, culling, mob and particle drawing, frame pacing and engine parts, and their own terrain drawing. They leave out what is built on the newer renderer: the direct chunk builder, kept name tags and world text, the late sky, the vignette skip and Reflex. Minecraft 26.3 already draws its sky sparingly by itself, so that part is left out there too.

## What is new here

Vanadium starts from Ephemera, which already does most of the above. These parts are new or fixed:

- **Direct chunk builder.** Ordinary blocks are written straight into the chunk mesh, using models flattened once and one light lookup per block. With Fabric API installed, Ephemera still sent every block through Fabric's general renderer. Blocks that other mods customise keep the normal path.
- **Hold my FPS.** While the game runs slower than your target (60 by default), distant mobs, dropped items, chests, sign text and particles are hidden sooner, in three stages. Detail returns when there is room. A stage that does not make frames faster is undone. Players and name tags are never hidden. It is under **Culling**.
- **GPU-drawn mobs on Mesa.** The shader behind them did not compile on Mesa, the usual Linux graphics driver, so mobs silently fell back to the slow path.
- **Cheaper mobs beside Polydium and ImmediatelyFast.** Held and dropped items keep Vanadium's fast writer next to both mods, and mobs no longer go through a check meant for paintings and item frames.
- **Name tags and other text in the world stay ready to draw.** Their letters are placed once and then only moved, also next to ImmediatelyFast, where Vanadium's text cache used to switch itself off. A mob's name is read about once a tick instead of every frame. This comes from Vantix, an older mod by the same author.
- **The HUD keeps its last picture next to ImmediatelyFast and Gnetum.** It is laid out again at most once per screen refresh, and Vanadium leaves every frame alone in which Gnetum is still painting.
- **No second Reflex.** The Max FPS setup now turns Reflex off, since it can hold frames back. Next to PolyReflex, which drives the same thing, Vanadium leaves it alone.
- **Regular Vulkan terrain instead of mesh shaders.** Chunk draws go to the graphics card as one list per region, straight from memory (`VK_EXT_multi_draw`), without a buffer upload first. Mesh shader terrain is off. To try it, start the game with `-Dvanadium.terrain.meshShaders=true`.
- **Works together with the FPS mods around it.** 31 parts that used to stand down next to BadOptimizations, ImmediatelyFast, Gnetum, Particle Core, Lithium or C2ME now run beside them, because each changes something those mods leave alone. That leaves a third less garbage per frame near mobs.
- **Faster mob turning.** Minecraft wraps every head and body angle with a slow remainder. Vanadium gives the same result, bit for bit, without it.
- **Sets your other FPS mods up.** Auto Setup finds settings of BadOptimizations, ImmediatelyFast, Gnetum, Particle Core and Ixeris that cost frames, shows them, and changes them only when you apply. One button puts them back.
- **Terrain has no settings.** One wrong press there could cost frames or break the picture, so the Terrain page is gone and those options always start at their safe values.
- **Looks like Vantage.** The settings are now a centered dark glass window with a cyan accent, Minecraft's font, switches in front of their names and cyan to violet sliders, at the same size as Vantage's menu whatever GUI scale you use.
- **Pages and icons of its own.** The menu is sorted into Speed, Look and Game, with pixel icons drawn by Vanadium. The button next to Done names only the graphics API.
- **Auto Setup covers Minecraft too.** Every goal now also decides Minecraft's own video settings, such as distances, clouds, particles, shadows, filtering, VSync and the FPS limit. Review shows each change first and Undo puts all of them back.
- **The sky is drawn last.** It used to be painted over the whole screen and then covered by the world. Now only the parts you can see are painted, and a sun or moon outside the view is left out. `-Dvanadium.lateSky=false` brings back the old order.
- **No invisible vignette.** In bright places Minecraft's dark screen edges change nothing, so they are no longer drawn there.
- **Ephemera 1.14.0 underneath.** Everything Ephemera changed for Minecraft 26.2 since 1.13.3 is merged in, next to Vanadium's own parts. Where both kept name tags ready, Vanadium's version stays, because it also keeps the placed letters.
- **Small engine speed-ups.** Mobs looking for a target compare distance before the costly line-of-sight test. Particles and client effects use a faster random generator, while the server and world generation keep vanilla's sequence. Composters reuse their slot lists, item data uses lighter maps, and equal names in identifiers share memory.
- **Smooth-lighting strength works with Fabric API.** Fabric's renderer used to skip that setting for blocks.

## Measured

Time to build one 16×16×16 chunk section, one thread, the same 1,134 to 1,141 sections of a real world, Fabric API installed:

| | Median of the runs | Range | Against vanilla |
|---|---:|---:|---:|
| Minecraft 26.2 | 1,014 µs | 992 to 1,020 | 1.0× |
| Ephemera 1.13.3 | 609 µs | 596 to 613 | 1.7× |
| **Vanadium** | **378 µs** | 349 to 445 | **2.7×** |

All vertices of 660,000 faces came out identical to vanilla's, with Fabric's corner-light correction and Vanadium's region layout turned off for the comparison.

**Frame rates have not been measured on a real graphics card.** The test machine has none, and frame rates there varied by up to 40% between runs of the same mod.

To repeat it: `./gradlew -I tools/bench/bench.init.gradle runClient -Pvanadium.benchSuite=mesh` with a singleplayer world called `New World` in the run folder. Add `-Pvanadium.extraJvmArgs="-Dvanadium.bench.verify=true"` for the comparison with vanilla. The suite `look` takes pictures of a frozen scene with each feature off and on.

## Building

`./gradlew build` with JDK 25 builds the jar for 26.2 into `build/libs`. For another version add `-Pvanadium.minecraft=1.21.11`, `26.1.2` or `26.3`; its jar goes to `build/minecraft-<version>/libs`. `26.1` and `26.1.1` also work there, to test the 26.1.2 code against those games. The list is in `gradle/minecraft-versions.json`.

Shared code is in `src`. `versions/<version>` holds what differs, `versions/opengl` is shared by 1.21.11 and 26.1.x, and most of 26.3 is derived from 26.2 while building.

## Licence and credits

Made by KwamiX. Licensed under LGPL-3.0.

Parts come from Ephemera (MIT). The notice is in `src/main/resources/licenses` and ships inside the jar.
