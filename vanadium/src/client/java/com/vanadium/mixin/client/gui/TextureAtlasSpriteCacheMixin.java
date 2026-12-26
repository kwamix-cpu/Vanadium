package com.vanadium.mixin.client.gui;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Render-thread 2-way set-associative identity cache (64 slots) for
 * {@link TextureAtlas#getSprite(Identifier)}.
 *
 * <p>GUI rendering calls {@code GuiGraphicsExtractor.blitSprite} tens to hundreds of times per
 * frame with static {@link Identifier} constants, probing {@code ImmutableCollections$MapN} with
 * string hashing and equality on every call. Caching by reference identity cuts GUI sprite lookup
 * cost to a single array load and pointer comparison, and invalidates immediately on atlas
 * upload or teardown.
 */
@Mixin(TextureAtlas.class)
abstract class TextureAtlasSpriteCacheMixin {
	@Unique private static final int VANADIUM$SETS = 32;
	@Unique private static final int VANADIUM$SET_MASK = VANADIUM$SETS - 1;
	@Unique private static final int VANADIUM$SLOTS = VANADIUM$SETS * 2;
	@Unique private static volatile Thread vanadium$renderThread;

	@Unique private final AtomicInteger vanadium$epoch = new AtomicInteger();
	@Unique private int vanadium$seenEpoch;
	@Unique private final Identifier[] vanadium$keys = new Identifier[VANADIUM$SLOTS];
	@Unique private final TextureAtlasSprite[] vanadium$vals = new TextureAtlasSprite[VANADIUM$SLOTS];
	@Unique private final byte[] vanadium$victim = new byte[VANADIUM$SETS];

	@Unique
	private static boolean vanadium$isRenderThread() {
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
	private void vanadium$clearCache(int epoch) {
		this.vanadium$seenEpoch = epoch;
		Arrays.fill(this.vanadium$keys, null);
		Arrays.fill(this.vanadium$vals, null);
	}

	@WrapOperation(
		method = "getSprite",
		at = @At(value = "INVOKE", target = "Ljava/util/Map;getOrDefault(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
	)
	private Object vanadium$lookupSpriteIdentity(
		Map<?, ?> map,
		Object key,
		Object defaultValue,
		Operation<Object> original
	) {
		if (!(key instanceof Identifier id) || defaultValue == null || !vanadium$isRenderThread()) {
			return original.call(map, key, defaultValue);
		}
		int epoch = this.vanadium$epoch.get();
		if (epoch != this.vanadium$seenEpoch) {
			vanadium$clearCache(epoch);
		}
		int set = ((System.identityHashCode(id) * 0x9E3779B9) >>> 27) & VANADIUM$SET_MASK;
		int s0 = set << 1;
		Identifier[] keys = this.vanadium$keys;
		TextureAtlasSprite[] vals = this.vanadium$vals;
		if (keys[s0] == id) {
			this.vanadium$victim[set] = 1;
			return vals[s0];
		}
		int s1 = s0 + 1;
		if (keys[s1] == id) {
			this.vanadium$victim[set] = 0;
			return vals[s1];
		}
		Object resolved = original.call(map, key, defaultValue);
		if (resolved instanceof TextureAtlasSprite sprite && this.vanadium$epoch.get() == epoch) {
			int victim = this.vanadium$victim[set] & 1;
			int slot = s0 + victim;
			this.vanadium$victim[set] = (byte) (victim ^ 1);
			keys[slot] = id;
			vals[slot] = sprite;
		}
		return resolved;
	}

	@Inject(method = "upload", at = {@At("HEAD"), @At("RETURN")})
	private void vanadium$invalidateOnUpload(CallbackInfo ci) {
		this.vanadium$epoch.incrementAndGet();
	}

	@Inject(method = "clearTextureData", at = @At("HEAD"))
	private void vanadium$invalidateOnClear(CallbackInfo ci) {
		int epoch = this.vanadium$epoch.incrementAndGet();
		if (vanadium$isRenderThread()) {
			vanadium$clearCache(epoch);
		}
	}
}
