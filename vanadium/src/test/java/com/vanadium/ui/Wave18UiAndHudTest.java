package com.vanadium.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class Wave18UiAndHudTest {
	@Test
	void keyboardNavigationKeepsTooltipPriorityOverStationaryCursor() {
		String hovered = "row-hovered";
		String focused = "row-focused";

		// Keyboard navigation active: focused row wins even if the stationary mouse sits on another row.
		assertSame(focused, VanadiumSettingsScreen.selectDescribedRow(hovered, focused, true));
		// Once the mouse moves (keyboardActive == false), hover regains priority.
		assertSame(hovered, VanadiumSettingsScreen.selectDescribedRow(hovered, focused, false));
		// Fallbacks when either side is absent.
		assertSame(hovered, VanadiumSettingsScreen.selectDescribedRow(hovered, null, true));
		assertSame(focused, VanadiumSettingsScreen.selectDescribedRow(null, focused, false));
		assertNull(VanadiumSettingsScreen.selectDescribedRow(null, null, false));
	}
}
