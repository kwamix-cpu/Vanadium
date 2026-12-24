# Vantix

**Vantix** is KwamiX's FPS mod: more FPS, and every video setting on one screen. It has its own jar, version and settings,
and works with or without Vantage. Up to Vantage 1.3.13 the FPS boosts were part of Vantage. When you move to Vantix, it
takes over your FPS settings from there.

Open it from **Options > Video Settings**, or from Vantage's sidebar.

| Page | What it's for |
|---|---|
| **Boost** | **Boost my FPS** in one click (and undo), or a preset, plus the boosts themselves |
| **Screen**, **Quality**, **Details**, **Performance** | Minecraft's video settings and Vantix's own, sorted by what they change |
| **Distances** | How far mobs, objects, chests, signs, nametags and particles are drawn |
| **Advanced** | How the menu looks without Vantage, and resetting Vantix |

* **Hide what's behind walls:** mobs, objects, chests, signs, heads and banners you can't see aren't drawn. Players always are.
* **Boost when FPS drops:** while you're under the FPS you want, far things stop drawing a step at a time.
* **Fight boost:** with Vantage installed, mobs, objects and particles are drawn half as far while you fight.
* **Quicker drawing:** still blocks, items, mobs, armour, text, maps and the HUD take less work to draw.
* **Less input delay:** on Vulkan, clicks and mouse moves show sooner.
* **Lower FPS when you don't need it:** in the background, when minimized, when idle and, if you want, in menus.
* **Your own worlds:** eating, mining and cooldowns keep their time when the world lags.
* **Looks:** connected and glowing textures from resource packs, and softer shadows on path and slabs.

## State of this repository

Vantix is on hold. This is its last version, 2.0.0-beta.23, for Minecraft 26.3, 26.2 and 1.21.11, kept here after it was
taken out of the [Vantage](https://github.com/kwamix-cpu/Vantage) repository.

Vantix keeps its settings in `config/vantix/settings.json`.

## Building

    ./gradlew build                  # Minecraft 26.2 (the default)
    ./gradlew build -Pmc=26.3        # Minecraft 26.3
    ./gradlew build -Pmc=1.21.11     # Minecraft 1.21.11

Building needs Java 25 for every version. The jar is in `build/libs/`. Shared code is in `src/main`, and what differs between
Minecraft versions is in `versions/`.

## Credits and license

Made by **KwamiX**. All rights are reserved, see [LICENSE](LICENSE). Work by others that's inside the jar is listed, with the
licences, in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
