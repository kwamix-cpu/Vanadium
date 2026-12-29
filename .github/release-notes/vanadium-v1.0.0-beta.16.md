# Meet Vanadium

Vanadium is a new performance mod for Minecraft on Fabric, made by KwamiX. One mod speeds up the parts that usually take several: terrain, mobs, particles, the HUD, memory, loading and frame pacing. This is its first public release, for Minecraft 1.21.11 to 26.3.

## What it does

- **Auto Setup.** Pick a goal such as Maximum FPS, Balanced or Best Quality. Vanadium then sets itself and Minecraft's video settings up for it. You can review every change first and undo it afterwards.
- **Vulkan on every version.** Minecraft itself only has Vulkan from 26.2. On 1.21.11 and 26.1.x Vanadium brings its own Vulkan renderer. OpenGL works too.
- **Hold my FPS.** When the game drops below your target, distant mobs, items and particles are hidden sooner. They come back when there is room. Players and name tags always stay.
- **Less wasted drawing.** Things you can't see are skipped, and the graphics card draws groups of mobs together.
- **Faster chunk building on 26.2 and 26.3.** In a test on 26.2, building a piece of the world took 378 µs instead of Minecraft's 1,014 µs.
- **A menu of its own.** A dark glass window with search, under **Options > Video Settings**.
- **Gets along with other mods.** It runs next to ImmediatelyFast, Lithium and similar mods. Where one of them changes the same code, Vanadium lets it go first.

## Download

Take the one file for your Minecraft version:

| Minecraft | File | Java |
|---|---|---|
| 26.3 | `vanadium-1.0.0-beta.16-mc26.3.jar` | 25 |
| 26.2 | `vanadium-1.0.0-beta.16-mc26.2.jar` | 25 |
| 26.1, 26.1.1, 26.1.2 | `vanadium-1.0.0-beta.16-mc26.1-26.1.2.jar` | 25 |
| 1.21.11 | `vanadium-1.0.0-beta.16-mc1.21.11.jar` | 21 |

1. Install Fabric Loader 0.20.0 or newer. Fabric API is optional.
2. Put the file in your `mods` folder.
3. Start the game, open **Options > Video Settings** and choose a goal in **Auto Setup**.

## Good to know

- This is a beta. How much FPS you gain depends on your PC and your other mods.
- The Vulkan renderer for 1.21.11 and 26.1.x is brand new and hasn't been tested on a real graphics card yet. You can turn it off with **Vulkan Renderer** on the Screen page. It needs 64-bit Windows or Linux, and the game uses OpenGL where it can't run.
- Use Vanadium instead of Sodium. Next to Sodium, its own terrain drawing turns off, and 1.21.11 and 26.1.x use OpenGL.
- It doesn't start together with Ephemera.

Found a problem? Open an issue here with your `latest.log`, your Minecraft version and your graphics card.

Vanadium is free software under LGPL-3.0.
