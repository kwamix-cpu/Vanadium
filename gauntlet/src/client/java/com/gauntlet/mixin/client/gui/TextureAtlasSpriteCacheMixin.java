package com.gauntlet.mixin.client.gui;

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
	@Unique private static final int GAUNTLET$SETS = 32;
	@Unique private static final int GAUNTLET$SET_MASK = GAUNTLET$SETS - 1;
	@Unique private static final int GAUNTLET$SLOTS = GAUNTLET$SETS * 2;
	@Unique private static volatile Thread gauntlet$renderThread;

	@Unique private final AtomicInteger gauntlet$epoch = new AtomicInteger();
	@Unique private int gauntlet$seenEpoch;
	@Unique private final Identifier[] gauntlet$keys = new Identifier[GAUNTLET$SLOTS];
	@Unique private final TextureAtlasSprite[] gauntlet$vals = new TextureAtlasSprite[GAUNTLET$SLOTS];
	@Unique private final byte[] gauntlet$victim = new byte[GAUNTLET$SETS];

	@Unique
	private static boolean gauntlet$isRenderThread() {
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
	private void gauntlet$clearCache(int epoch) {
		this.gauntlet$seenEpoch = epoch;
		Arrays.fill(this.gauntlet$keys, null);
		Arrays.fill(this.gauntlet$vals, null);
	}

	@WrapOperation(
		method = "getSprite",
		at = @At(value = "INVOKE", target = "Ljava/util/Map;getOrDefault(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
	)
	private Object gauntlet$lookupSpriteIdentity(
		Map<?, ?> map,
		Object key,
		Object defaultValue,
		Operation<Object> original
	) {
		if (!(key instanceof Identifier id) || defaultValue == null || !gauntlet$isRenderThread()) {
			return original.call(map, key, defaultValue);
		}
		int epoch = this.gauntlet$epoch.get();
		if (epoch != this.gauntlet$seenEpoch) {
			gauntlet$clearCache(epoch);
		}
		int set = ((System.identityHashCode(id) * 0x9E3779B9) >>> 27) & GAUNTLET$SET_MASK;
		int s0 = set << 1;
		Identifier[] keys = this.gauntlet$keys;
		TextureAtlasSprite[] vals = this.gauntlet$vals;
		if (keys[s0] == id) {
			this.gauntlet$victim[set] = 1;
			return vals[s0];
		}
		int s1 = s0 + 1;
		if (keys[s1] == id) {
			this.gauntlet$victim[set] = 0;
			return vals[s1];
		}
		Object resolved = original.call(map, key, defaultValue);
		if (resolved instanceof TextureAtlasSprite sprite && this.gauntlet$epoch.get() == epoch) {
			int victim = this.gauntlet$victim[set] & 1;
			int slot = s0 + victim;
			this.gauntlet$victim[set] = (byte) (victim ^ 1);
			keys[slot] = id;
			vals[slot] = sprite;
		}
		return resolved;
	}

	@Inject(method = "upload", at = {@At("HEAD"), @At("RETURN")})
	private void gauntlet$invalidateOnUpload(CallbackInfo ci) {
		this.gauntlet$epoch.incrementAndGet();
	}

	@Inject(method = "clearTextureData", at = @At("HEAD"))
	private void gauntlet$invalidateOnClear(CallbackInfo ci) {
		int epoch = this.gauntlet$epoch.incrementAndGet();
		if (gauntlet$isRenderThread()) {
			gauntlet$clearCache(epoch);
		}
	}
}
