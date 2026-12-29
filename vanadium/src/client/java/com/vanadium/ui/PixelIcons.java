package com.vanadium.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** KwamiX's 8 by 8 pixel icons from Vantage, drawn as plain rectangles so they stay sharp at every size. */
final class PixelIcons {
	private static final int SIZE = 8;
	static final int[] SEARCH = icon(".####...", "#....#..", "#....#..", "#....#..", ".####...", ".....##.", "......##", "........");
	static final int[] CHANGED = icon(".....###", "....####", "...####.", "..###...", ".##.....", "###.....", "##......", "........");
	private static final int[][] TABS = new int[SettingsTab.values().length][];

	static {
		for (SettingsTab tab : SettingsTab.values()) {
			TABS[tab.ordinal()] = switch (tab) {
				case SETUP -> icon("....##..", "...##...", "..##....", ".######.", "....##..", "...##...", "..##....", "........");
				case FRAMES -> icon("......##", "......##", "....####", "....####", "..######", "..######", "########", "........");
				case DISTANCE -> icon("...#....", "..###...", "...#....", "#.###.#.", "#######.", "#.###.#.", "...#....", "..###...");
				case CULLING -> icon("......#.", "..####..", ".#..#.#.", "#..#...#", "#.#....#", ".#....#.", "#.####..", "........");
				case ENGINE -> icon("..#..#..", ".######.", "##.##.##", ".##..##.", ".##..##.", "##.##.##", ".######.", "..#..#..");
				case WORLD -> icon("..####..", ".#.##.#.", "#..##..#", "########", "#..##..#", "#..##..#", ".#.##.#.", "..####..");
				case LIGHT -> icon("...#....", "#..#..#.", ".#####..", "##...##.", ".#####..", "#..#..#.", "...#....", "........");
				case HUD -> icon("########", "#......#", "#.##...#", "#......#", "#...##.#", "#......#", "########", "........");
				case DISPLAY -> icon("#.####.#", "########", "#......#", "#......#", "#......#", "########", "#.####.#", "........");
				case MOUSE -> icon("...##...", "...##...", "........", "##.##.##", "##.##.##", "........", "...##...", "...##...");
				case STATS -> icon("##.#####", "........", "##.#####", "........", "##.#####", "........", "##.#####", "........");
			};
		}
	}

	private PixelIcons() {}

	static int[] tab(SettingsTab tab) {
		return TABS[tab.ordinal()];
	}

	/** Centers the icon in the box. */
	static void draw(GuiGraphicsExtractor g, int[] icon, int x, int y, int w, int h, int color) {
		int left = x + (w - SIZE) / 2;
		int top = y + (h - SIZE) / 2;
		for (int run : icon) {
			int row = top + (run >> 8);
			g.fill(left + (run >> 4 & 15), row, left + (run & 15), row + 1, color);
		}
	}

	/** One number for each horizontal run: row, first column and the column after the last, four bits each. */
	static int[] icon(String... rows) {
		var runs = java.util.stream.IntStream.builder();
		for (int y = 0; y < rows.length; y++) {
			for (int x = 0; x < SIZE; x++) {
				if (rows[y].charAt(x) != '#') continue;
				int from = x;
				while (x < SIZE && rows[y].charAt(x) == '#') x++;
				runs.add(y << 8 | from << 4 | x);
			}
		}
		return runs.build().toArray();
	}
}
