package com.gauntlet.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class Wave18UiAndHudTest {
	@Test
	void keyboardNavigationKeepsTooltipPriorityOverStationaryCursor() {
		String hovered = "row-hovered";
		String focused = "row-focused";

		// Keyboard navigation active: focused row wins even if the stationary mouse sits on another row.
		assertSame(focused, GauntletSettingsScreen.selectDescribedRow(hovered, focused, true));
		// Once the mouse moves (keyboardActive == false), hover regains priority.
		assertSame(hovered, GauntletSettingsScreen.selectDescribedRow(hovered, focused, false));
		// Fallbacks when either side is absent.
		assertSame(hovered, GauntletSettingsScreen.selectDescribedRow(hovered, null, true));
		assertSame(focused, GauntletSettingsScreen.selectDescribedRow(null, focused, false));
		assertNull(GauntletSettingsScreen.selectDescribedRow(null, null, false));
	}
}
