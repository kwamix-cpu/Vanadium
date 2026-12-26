package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.IdentityMapFastEntrySet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates per-frame {@code IdentityHashMap$EntryIterator} and {@code EntryIterator$Entry}
 * allocations inside {@link FeatureRenderDispatcher#prepareFrameWithContext} (~2.1 MB/6 s saved in
 * crowded scenes) by snapshotting entries through {@link IdentityMapFastEntrySet}.
 */
@Mixin(FeatureRenderDispatcher.class)
abstract class FeatureRenderDispatcherPrepareFastMixin {
	@Unique
	private final IdentityMapFastEntrySet<Object, Object> gauntlet$featureEntryView = new IdentityMapFastEntrySet<>();

	@SuppressWarnings({"unchecked", "rawtypes"})
	@Redirect(
		method = "prepareFrameWithContext",
		at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;")
	)
	private Set gauntlet$fastFeatureEntries(Map map) {
		return this.gauntlet$featureEntryView.snapshot(map);
	}
}
