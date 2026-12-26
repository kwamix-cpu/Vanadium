package com.gauntlet.mixin.client.gui;

import com.gauntlet.mixin.ClientMixinIntrospection;
import com.gauntlet.render.gui.GuiItemBakingManager;
import com.gauntlet.render.gui.GuiRetainedFrameInvalidator;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureManager.class)
abstract class TextureManagerMixin {
	// Render-thread-only 2-way x 32-set (64-slot) reference-identity cache for TextureManager.getTexture(Identifier).
	// Holds all hot atlases plus Aurora's UiLayerCache HUD panels simultaneously with zero conflict thrashing,
	// while standing down if any foreign mixin touches TextureManager.
	@Unique private static final int GAUNTLET$CACHE_SETS = 32;
	@Unique private static final int GAUNTLET$CACHE_SET_MASK = GAUNTLET$CACHE_SETS - 1;
	@Unique private static final int GAUNTLET$CACHE_SLOTS = GAUNTLET$CACHE_SETS * 2;
	@Unique private static volatile Thread gauntlet$renderThread;
	@Unique private static int gauntlet$mruAllowedState; // 0 = unknown, 1 = allowed, -1 = blocked

	@Unique private final AtomicInteger gauntlet$clearEpoch = new AtomicInteger();
	@Unique private int gauntlet$seenEpoch;
	@Unique private volatile boolean gauntlet$closing;
	@Unique private final Object[] gauntlet$keys = new Object[GAUNTLET$CACHE_SLOTS];
	@Unique private final Object[] gauntlet$vals = new Object[GAUNTLET$CACHE_SLOTS];
	@Unique private final byte[] gauntlet$victim = new byte[GAUNTLET$CACHE_SETS];

	@Unique
	private static boolean gauntlet$isOnRenderThread() {
		Thread cur = Thread.currentThread();
		if (cur == gauntlet$renderThread) {
			return true;
		}
		if (gauntlet$renderThread == null && RenderSystem.isOnRenderThread()) {
			gauntlet$renderThread = cur;
			return true;
		}
		return false;
	}

	@Unique
	private static boolean gauntlet$mruAllowed() {
		int state = gauntlet$mruAllowedState;
		if (state != 0) {
			return state > 0;
		}
		boolean allowed = !ClientMixinIntrospection.hasForeignMixins(TextureManager.class);
		gauntlet$mruAllowedState = allowed ? 1 : -1;
		return allowed;
	}

	@Unique
	private void gauntlet$clearSlotsOnRenderThread(int epoch) {
		this.gauntlet$seenEpoch = epoch;
		Arrays.fill(this.gauntlet$keys, null);
		Arrays.fill(this.gauntlet$vals, null);
	}

	@WrapOperation(
		method = "getTexture",
		at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;")
	)
	private Object gauntlet$lookupTextureMru(Map<?, ?> map, Object key, Operation<Object> original) {
		if (key == null || this.gauntlet$closing || !gauntlet$isOnRenderThread() || !gauntlet$mruAllowed()) {
			return original.call(map, key);
		}
		int epoch = this.gauntlet$clearEpoch.get();
		int set = ((System.identityHashCode(key) * 0x9E3779B9) >>> 27) & GAUNTLET$CACHE_SET_MASK;
		int s0 = set << 1;
		if (epoch != this.gauntlet$seenEpoch) {
			gauntlet$clearSlotsOnRenderThread(epoch);
		} else {
			Object[] keys = this.gauntlet$keys;
			if (keys[s0] == key) {
				this.gauntlet$victim[set] = 1;
				return this.gauntlet$vals[s0];
			}
			int s1 = s0 + 1;
			if (keys[s1] == key) {
				this.gauntlet$victim[set] = 0;
				return this.gauntlet$vals[s1];
			}
		}
		Object value = original.call(map, key);
		if (value != null && !this.gauntlet$closing && this.gauntlet$clearEpoch.get() == epoch) {
			int victim = this.gauntlet$victim[set] & 1;
			int slot = s0 + victim;
			this.gauntlet$victim[set] = (byte) (victim ^ 1);
			this.gauntlet$keys[slot] = key;
			this.gauntlet$vals[slot] = value;
		}
		return value;
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void gauntlet$countTextureTick(CallbackInfo ci) {
		GuiItemBakingManager.onTextureTick();
	}

	@Inject(method = {"register", "release"}, at = {@At("HEAD"), @At("TAIL")})
	private void gauntlet$invalidateGuiRetainedOnTextureChange(CallbackInfo ci) {
		this.gauntlet$clearEpoch.incrementAndGet();
		GuiRetainedFrameInvalidator.bump();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$beginClose(CallbackInfo ci) {
		this.gauntlet$closing = true;
		this.gauntlet$clearEpoch.incrementAndGet();
		GuiRetainedFrameInvalidator.bump();
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void gauntlet$endClose(CallbackInfo ci) {
		int epoch = this.gauntlet$clearEpoch.incrementAndGet();
		if (gauntlet$isOnRenderThread()) {
			gauntlet$clearSlotsOnRenderThread(epoch);
		}
		this.gauntlet$closing = false;
	}

	@ModifyReturnValue(method = "reload", at = @At("RETURN"))
	private CompletableFuture<Void> gauntlet$invalidateGuiRetainedOnReloadComplete(CompletableFuture<Void> future) {
		this.gauntlet$clearEpoch.incrementAndGet();
		GuiRetainedFrameInvalidator.bump();
		return future == null ? null : future.whenComplete((v, t) -> {
			this.gauntlet$clearEpoch.incrementAndGet();
			GuiRetainedFrameInvalidator.bump();
		});
	}
}
