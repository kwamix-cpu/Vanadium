package com.vanadium.mixin.client.gui;

import com.vanadium.mixin.ClientMixinIntrospection;
import com.vanadium.render.gui.GuiItemBakingManager;
import com.vanadium.render.gui.GuiRetainedFrameInvalidator;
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
	@Unique private static final int VANADIUM$CACHE_SETS = 32;
	@Unique private static final int VANADIUM$CACHE_SET_MASK = VANADIUM$CACHE_SETS - 1;
	@Unique private static final int VANADIUM$CACHE_SLOTS = VANADIUM$CACHE_SETS * 2;
	@Unique private static volatile Thread vanadium$renderThread;
	@Unique private static int vanadium$mruAllowedState; // 0 = unknown, 1 = allowed, -1 = blocked

	@Unique private final AtomicInteger vanadium$clearEpoch = new AtomicInteger();
	@Unique private int vanadium$seenEpoch;
	@Unique private volatile boolean vanadium$closing;
	@Unique private final Object[] vanadium$keys = new Object[VANADIUM$CACHE_SLOTS];
	@Unique private final Object[] vanadium$vals = new Object[VANADIUM$CACHE_SLOTS];
	@Unique private final byte[] vanadium$victim = new byte[VANADIUM$CACHE_SETS];

	@Unique
	private static boolean vanadium$isOnRenderThread() {
		Thread cur = Thread.currentThread();
		if (cur == vanadium$renderThread) {
			return true;
		}
		if (vanadium$renderThread == null && RenderSystem.isOnRenderThread()) {
			vanadium$renderThread = cur;
			return true;
		}
		return false;
	}

	@Unique
	private static boolean vanadium$mruAllowed() {
		int state = vanadium$mruAllowedState;
		if (state != 0) {
			return state > 0;
		}
		boolean allowed = !ClientMixinIntrospection.hasForeignMixins(TextureManager.class);
		vanadium$mruAllowedState = allowed ? 1 : -1;
		return allowed;
	}

	@Unique
	private void vanadium$clearSlotsOnRenderThread(int epoch) {
		this.vanadium$seenEpoch = epoch;
		Arrays.fill(this.vanadium$keys, null);
		Arrays.fill(this.vanadium$vals, null);
	}

	@WrapOperation(
		method = "getTexture",
		at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;")
	)
	private Object vanadium$lookupTextureMru(Map<?, ?> map, Object key, Operation<Object> original) {
		if (key == null || this.vanadium$closing || !vanadium$isOnRenderThread() || !vanadium$mruAllowed()) {
			return original.call(map, key);
		}
		int epoch = this.vanadium$clearEpoch.get();
		int set = ((System.identityHashCode(key) * 0x9E3779B9) >>> 27) & VANADIUM$CACHE_SET_MASK;
		int s0 = set << 1;
		if (epoch != this.vanadium$seenEpoch) {
			vanadium$clearSlotsOnRenderThread(epoch);
		} else {
			Object[] keys = this.vanadium$keys;
			if (keys[s0] == key) {
				this.vanadium$victim[set] = 1;
				return this.vanadium$vals[s0];
			}
			int s1 = s0 + 1;
			if (keys[s1] == key) {
				this.vanadium$victim[set] = 0;
				return this.vanadium$vals[s1];
			}
		}
		Object value = original.call(map, key);
		if (value != null && !this.vanadium$closing && this.vanadium$clearEpoch.get() == epoch) {
			int victim = this.vanadium$victim[set] & 1;
			int slot = s0 + victim;
			this.vanadium$victim[set] = (byte) (victim ^ 1);
			this.vanadium$keys[slot] = key;
			this.vanadium$vals[slot] = value;
		}
		return value;
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void vanadium$countTextureTick(CallbackInfo ci) {
		GuiItemBakingManager.onTextureTick();
	}

	@Inject(method = {"register", "release"}, at = {@At("HEAD"), @At("TAIL")})
	private void vanadium$invalidateGuiRetainedOnTextureChange(CallbackInfo ci) {
		this.vanadium$clearEpoch.incrementAndGet();
		GuiRetainedFrameInvalidator.bump();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$beginClose(CallbackInfo ci) {
		this.vanadium$closing = true;
		this.vanadium$clearEpoch.incrementAndGet();
		GuiRetainedFrameInvalidator.bump();
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void vanadium$endClose(CallbackInfo ci) {
		int epoch = this.vanadium$clearEpoch.incrementAndGet();
		if (vanadium$isOnRenderThread()) {
			vanadium$clearSlotsOnRenderThread(epoch);
		}
		this.vanadium$closing = false;
	}

	@ModifyReturnValue(method = "reload", at = @At("RETURN"))
	private CompletableFuture<Void> vanadium$invalidateGuiRetainedOnReloadComplete(CompletableFuture<Void> future) {
		this.vanadium$clearEpoch.incrementAndGet();
		GuiRetainedFrameInvalidator.bump();
		return future == null ? null : future.whenComplete((v, t) -> {
			this.vanadium$clearEpoch.incrementAndGet();
			GuiRetainedFrameInvalidator.bump();
		});
	}
}
