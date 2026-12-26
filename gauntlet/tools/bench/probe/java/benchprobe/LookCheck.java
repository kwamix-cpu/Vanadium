package benchprobe;

import java.lang.reflect.Field;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * Takes the same picture of a frozen world with a feature off and on, so the two can be compared pixel by pixel.
 * Suite {@code look}; pictures are named {@code <scene>-<feature>-off/on}.
 */
final class LookCheck {
	private static final String[] FEATURES = System.getProperty("gauntlet.bench.look",
		"none,entityGpuInstancing,particleGpuInstancing,terrainDirectMeshing,terrainMultiDraw").split(",");
	private static final int SETTLE = 30;
	private static int step = -1, wait, loaded, conductorStage;

	private LookCheck() {}

	/** Once per tick. True when finished. */
	static boolean tick(Minecraft mc, Consumer<String> send, BiConsumer<Minecraft, String> capture) {
		if (step < 0) {
			// Commands fail in chunks that the server has not loaded yet.
			if (!MeshBench.ready(mc) || ++loaded < 40) return false;
			if (wait == 0) {
				send.accept("kill @e[type=!player]");
				send.accept("fill -18 130 -3 18 140 14 minecraft:air");
				send.accept("item replace entity @s hotbar.0 with minecraft:air");
				send.accept("fill -9 129 -2 9 129 12 minecraft:grass_block");
				send.accept("fill -9 130 11 9 134 11 minecraft:stone_bricks");
				String[] blocks = {"oak_leaves", "glass", "oak_stairs", "stone_slab", "torch", "poppy", "water", "ice", "sea_lantern", "oak_fence", "redstone_wire", "cactus", "ladder", "vine", "lantern", "glow_lichen"};
				for (int i = 0; i < blocks.length; i++) send.accept("setblock " + (i - 8) + " 130 2 minecraft:" + blocks[i]);
				send.accept("fill -8 130 7 -3 130 7 minecraft:chest[facing=north]");
				send.accept("fill 3 130 7 7 131 7 minecraft:red_bed[facing=east]");
				for (int i = 0; i < 6; i++) send.accept("summon minecraft:pig " + (i * 1.5 - 5) + " 130 4.5 {NoAI:1b,Silent:1b,Rotation:[" + i * 40 + "f,0f]}");
				for (int i = 0; i < 4; i++) send.accept("summon minecraft:villager " + (i * 1.5 + 4) + " 130 4.5 {NoAI:1b,Silent:1b,PersistenceRequired:1b,Rotation:[180f,0f]}");
				for (int i = 0; i < 4; i++) send.accept("summon minecraft:armor_stand " + (i * 1.5 - 8) + " 130 5.5 {Rotation:[180f,0f]}");
			}
			mc.player.getAbilities().flying = true;
			if (wait == 40) send.accept("tick freeze");
			if (++wait < 60) {
				mc.player.absSnapTo(0.5, 132.0, -2.5, 0.0f, 24.0f);
				return false;
			}
			step = 0;
			wait = 0;
			mc.gui.hud.getChat().clearMessages(true);
		}
		mc.player.absSnapTo(0.5, 132.0, -2.5, 0.0f, 24.0f);
		// Without a window manager nothing gives the window focus, and the conductor rests in the background.
		if (!mc.isWindowActive()) org.lwjgl.glfw.GLFW.glfwFocusWindow(mc.getWindow().handle());
		reportConductor();
		if (wait == 1) System.out.println("[LOOK] " + mc.getFps() + " FPS, window active: " + mc.isWindowActive() + ", screen: " + mc.gui.screen());
		int feature = step / 2;
		if (feature >= FEATURES.length) return true;
		boolean on = step % 2 == 1;
		if (wait++ == 0) {
			if (!"none".equals(FEATURES[feature])) set(FEATURES[feature], on);
			mc.levelExtractor.allChanged();
		}
		if (wait == SETTLE) capture.accept(mc, FEATURES[feature] + (on ? "-on" : "-off"));
		if (wait > SETTLE + 3) {
			wait = 0;
			step++;
		}
		return false;
	}

	/** The conductor should notice that a software renderer is slower than its target. */
	private static void reportConductor() {
		try {
			int stage = (int) Class.forName("com.gauntlet.render.pacing.ConductorRuntime").getMethod("stage").invoke(null);
			if (stage != conductorStage) System.out.println("[LOOK] conductor stage " + conductorStage + " -> " + stage);
			conductorStage = stage;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void set(String name, boolean value) {
		try {
			Object config = Class.forName("com.gauntlet.GauntletCommon").getMethod("config").invoke(null);
			Field field = config.getClass().getField(name);
			field.setBoolean(config, value);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
}
