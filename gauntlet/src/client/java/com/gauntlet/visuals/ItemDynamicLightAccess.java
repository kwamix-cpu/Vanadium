package com.gauntlet.visuals;

/** Direct primitive cache field on {@code Item} for zero-lookup dynamic light emission queries. */
public interface ItemDynamicLightAccess {
	int gauntlet$getDynamicLight();
	void gauntlet$setDynamicLight(int level);
}
