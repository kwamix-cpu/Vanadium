package com.vanadium.mixin;

import com.vanadium.core.diagnostics.MixinHealth;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Records failed Vanadium mixins into {@link MixinHealth} without altering Mixin's configured
 * {@link ErrorAction} (so fail-soft {@code required: false} configs continue gracefully while
 * partner mixins and diagnostics immediately see the failure).
 */
public final class VanadiumMixinErrorHandler implements IMixinErrorHandler {
	private static final String MIXIN_PREFIX = "com.vanadium.mixin.";

	@Override
	public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin, ErrorAction action) {
		recordIfVanadium(mixin, th);
		return action;
	}

	@Override
	public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin, ErrorAction action) {
		recordIfVanadium(mixin, th);
		return action;
	}

	static void recordIfVanadium(IMixinInfo mixin, Throwable th) {
		if (mixin == null) {
			return;
		}
		String className = mixin.getClassName();
		if (className == null || !className.startsWith(MIXIN_PREFIX)) {
			return;
		}
		String simple = className.substring(className.lastIndexOf('.') + 1);
		String reason = th != null ? (th.getMessage() != null ? th.getClass().getSimpleName() + ": " + th.getMessage() : th.toString()) : "unknown";
		MixinHealth.recordFailed(simple, reason);
	}
}
