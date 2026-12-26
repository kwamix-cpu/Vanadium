package com.vanadium.engine.client;

import com.vanadium.engine.common.ZigguratGaussian;
import com.vanadium.mixin.common.LegacyRandomSourceGaussianAccess;
import net.minecraft.util.RandomSource;

public final class ClientGaussian {
	private ClientGaussian() {}

	/** Only for random sources that nothing but client effects reads. */
	public static void install(RandomSource random) {
		if (random instanceof LegacyRandomSourceGaussianAccess access) access.vanadium$setGaussianSource(new ZigguratGaussian(random));
	}
}
