package com.vanadium.visuals;

/** Direct primitive cache field on {@code Item} for zero-lookup dynamic light emission queries. */
public interface ItemDynamicLightAccess {
	int vanadium$getDynamicLight();
	void vanadium$setDynamicLight(int level);
}
