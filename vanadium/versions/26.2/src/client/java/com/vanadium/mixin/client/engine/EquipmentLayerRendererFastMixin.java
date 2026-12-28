package com.vanadium.mixin.client.engine;

import com.vanadium.mixin.ClientMixinIntrospection;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Arrays;
import java.util.function.Function;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.resources.model.EquipmentClientInfo;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Eliminates per-armor-piece {@code EquipmentLayerRenderer$LayerTextureKey} allocations and
 * {@code Util.memoize} {@code ConcurrentHashMap} lookups on every rendered armored player/entity.
 *
 * <p>Uses a small bounded renderer-owned identity cache keyed by exact {@link EquipmentClientInfo.LayerType}
 * and {@link EquipmentClientInfo.Layer} object identity (resource reloads produce fresh {@code Layer}
 * instances, so reloaded packs never observe stale textures). Delegates misses to vanilla's
 * {@code layerTextureLookup} without {@code @Overwrite} so companion equipment/trim mods compose cleanly.
 */
@Mixin(EquipmentLayerRenderer.class)
abstract class EquipmentLayerRendererFastMixin {
	@Unique private static final int VANADIUM$CACHE_CAP = 128;
	@Unique private static final int VANADIUM$CACHE_MASK = VANADIUM$CACHE_CAP - 1;
	@Unique private static final String VANADIUM$RENDER_LAYERS =
		"renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;"
			+ "Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;"
			+ "Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;"
			+ "Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V";

	@Unique private static volatile int vanadium$vanillaClean = -1;

	@Shadow @Final private Function<EquipmentLayerRenderer.LayerTextureKey, Identifier> layerTextureLookup;

	@Unique private EquipmentClientInfo.LayerType[] vanadium$keyTypes;
	@Unique private EquipmentClientInfo.Layer[] vanadium$keyLayers;
	@Unique private EquipmentLayerRenderer.LayerTextureKey[] vanadium$keys;
	@Unique private Identifier[] vanadium$textures;
	@Unique private int vanadium$cachedCount;
	@Unique private int vanadium$lastHitSlotPlusOne;

	@Unique
	private void vanadium$ensureCache() {
		if (this.vanadium$keys == null) {
			this.vanadium$keyTypes = new EquipmentClientInfo.LayerType[VANADIUM$CACHE_CAP];
			this.vanadium$keyLayers = new EquipmentClientInfo.Layer[VANADIUM$CACHE_CAP];
			this.vanadium$keys = new EquipmentLayerRenderer.LayerTextureKey[VANADIUM$CACHE_CAP];
			this.vanadium$textures = new Identifier[VANADIUM$CACHE_CAP];
		}
	}

	@Unique
	private boolean vanadium$canUseFastCache() {
		if (((Object) this).getClass() != EquipmentLayerRenderer.class) {
			return false;
		}
		int clean = vanadium$vanillaClean;
		if (clean < 0) {
			clean = ClientMixinIntrospection.hasForeignMethodHooks(EquipmentLayerRenderer.class) ? 0 : 1;
			vanadium$vanillaClean = clean;
		}
		return clean == 1;
	}

	@WrapOperation(
		method = VANADIUM$RENDER_LAYERS,
		at = @At(
			value = "NEW",
			target = "(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/client/resources/model/EquipmentClientInfo$Layer;)Lnet/minecraft/client/renderer/entity/layers/EquipmentLayerRenderer$LayerTextureKey;"
		)
	)
	private EquipmentLayerRenderer.LayerTextureKey vanadium$internLayerTextureKey(
			EquipmentClientInfo.LayerType layerType, EquipmentClientInfo.Layer layer,
			Operation<EquipmentLayerRenderer.LayerTextureKey> original) {
		if (layerType == null || layer == null || !vanadium$canUseFastCache()) {
			vanadium$lastHitSlotPlusOne = 0;
			return original.call(layerType, layer);
		}
		vanadium$ensureCache();
		int slot = vanadium$slot(layerType, layer);
		for (int p = 0; p < 8; p++) {
			int idx = (slot + p) & VANADIUM$CACHE_MASK;
			EquipmentLayerRenderer.LayerTextureKey existing = vanadium$keys[idx];
			if (existing == null) {
				if (vanadium$cachedCount >= (VANADIUM$CACHE_CAP >> 1)) {
					vanadium$clearLayerCache();
					idx = slot;
				}
				EquipmentLayerRenderer.LayerTextureKey created = original.call(layerType, layer);
				vanadium$keyTypes[idx] = layerType;
				vanadium$keyLayers[idx] = layer;
				vanadium$keys[idx] = created;
				vanadium$textures[idx] = null;
				vanadium$cachedCount++;
				vanadium$lastHitSlotPlusOne = idx + 1;
				return created;
			}
			if (vanadium$keyTypes[idx] == layerType && vanadium$keyLayers[idx] == layer) {
				vanadium$lastHitSlotPlusOne = idx + 1;
				return existing;
			}
		}
		vanadium$lastHitSlotPlusOne = 0;
		return original.call(layerType, layer);
	}

	@WrapOperation(
		method = VANADIUM$RENDER_LAYERS,
		at = @At(
			value = "INVOKE",
			target = "Ljava/util/function/Function;apply(Ljava/lang/Object;)Ljava/lang/Object;",
			ordinal = 0
		)
	)
	private Object vanadium$lookupLayerTextureFast(Function<?, ?> fn, Object key, Operation<Object> original) {
		int idx = vanadium$lastHitSlotPlusOne - 1;
		vanadium$lastHitSlotPlusOne = 0;
		if (fn == this.layerTextureLookup && idx >= 0 && vanadium$keys != null && vanadium$keys[idx] == key) {
			Identifier cached = vanadium$textures[idx];
			if (cached != null) {
				return cached;
			}
			Object resolved = original.call(fn, key);
			if (resolved instanceof Identifier id) {
				vanadium$textures[idx] = id;
			}
			return resolved;
		}
		return original.call(fn, key);
	}

	@Unique
	private static int vanadium$slot(EquipmentClientInfo.LayerType layerType, EquipmentClientInfo.Layer layer) {
		int h = (layerType.ordinal() * 0x9E3779B9) ^ System.identityHashCode(layer);
		h ^= (h >>> 16);
		return h & VANADIUM$CACHE_MASK;
	}

	@Unique
	private void vanadium$clearLayerCache() {
		Arrays.fill(vanadium$keyTypes, null);
		Arrays.fill(vanadium$keyLayers, null);
		Arrays.fill(vanadium$keys, null);
		Arrays.fill(vanadium$textures, null);
		vanadium$cachedCount = 0;
	}
}
