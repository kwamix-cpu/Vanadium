package com.vanadium.mixin.client.engine;

import com.google.common.collect.ImmutableList;
import com.mojang.blaze3d.systems.SamplerCache;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Caches {@code RenderSetup.prepareTextures(...)} results on the immutable {@link RenderSetup}
 * instance, validating overlay, lightmap, sampler cache, and live texture view/sampler identity
 * via pointer checks before returning the cached {@code ImmutableList} with zero allocations
 * (including zero {@code @WrapMethod} {@code Operation} closure allocations).
 */
@Mixin(value = RenderSetup.class, priority = 500)
abstract class RenderSetupFastMixin {
	@Shadow @Final Map<String, ?> textures;
	@Shadow @Final boolean useLightmap;
	@Shadow @Final boolean useOverlay;

	@Unique private List<PreparedRenderType.Texture> vanadium$cachedList;
	@Unique private TextureManager vanadium$cachedTexMgr;
	@Unique private SamplerCache vanadium$cachedSamplerCache;
	@Unique private GpuTextureView vanadium$cachedOverlay;
	@Unique private GpuTextureView vanadium$cachedLightmap;
	// Flattened binding arrays built once on first miss so hits and misses avoid Map.entrySet() iterators.
	@Unique private String[] vanadium$bindingNames;
	@Unique private Identifier[] vanadium$bindingIds;
	@Unique private java.util.function.Supplier<GpuSampler>[] vanadium$bindingSamplers;
	@Unique private GpuTextureView[] vanadium$cachedViews;
	@Unique private GpuSampler[] vanadium$cachedSamplers;
	@Unique private boolean vanadium$flattened;

	/**
	 * @author Vanadium
	 * @reason Eliminates per-call {@code @WrapMethod} closure, {@code ImmutableList.Builder},
	 *         {@code PreparedRenderType.Texture}, and {@code Map.entrySet} iterator allocations on
	 *         {@code RenderType.prepare()} cache hits while preserving exact vanilla miss output.
	 */
	@SuppressWarnings("unchecked")
	@Overwrite
	public List<PreparedRenderType.Texture> prepareTextures(
		TextureManager textureManager,
		SamplerCache samplerCache,
		GpuTextureView overlay,
		GpuTextureView lightmap
	) {
		if (this.textures.isEmpty() && !this.useOverlay && !this.useLightmap) {
			return List.of();
		}

		List<PreparedRenderType.Texture> cached = vanadium$cachedList;
		if (cached != null
			&& textureManager == vanadium$cachedTexMgr
			&& samplerCache == vanadium$cachedSamplerCache
			&& (!useOverlay || overlay == vanadium$cachedOverlay)
			&& (!useLightmap || lightmap == vanadium$cachedLightmap)) {
			Identifier[] ids = vanadium$bindingIds;
			boolean match = true;
			if (ids != null) {
				java.util.function.Supplier<GpuSampler>[] suppliers = vanadium$bindingSamplers;
				GpuTextureView[] views = vanadium$cachedViews;
				GpuSampler[] samplers = vanadium$cachedSamplers;
				for (int i = 0; i < ids.length; i++) {
					AbstractTexture tex = textureManager.getTexture(ids[i]);
					if (tex.getTextureView() != views[i]) {
						match = false;
						break;
					}
					GpuSampler custom = suppliers[i].get();
					GpuSampler resolved = custom != null ? custom : tex.getSampler();
					if (resolved != samplers[i]) {
						match = false;
						break;
					}
				}
			}
			if (match) {
				return cached;
			}
		}

		int n = this.textures.size();
		if (!vanadium$flattened) {
			vanadium$flattened = true;
			if (n > 0) {
				String[] names = new String[n];
				Identifier[] ids = new Identifier[n];
				java.util.function.Supplier<GpuSampler>[] suppliers = new java.util.function.Supplier[n];
				int idx = 0;
				boolean ok = true;
				for (Map.Entry<String, ?> entry : this.textures.entrySet()) {
					Object val = entry.getValue();
					if (!(val instanceof RenderSetupTextureBindingAccess access)) {
						ok = false;
						break;
					}
					names[idx] = entry.getKey();
					ids[idx] = access.vanadium$location();
					suppliers[idx] = access.vanadium$sampler();
					idx++;
				}
				if (ok) {
					vanadium$bindingNames = names;
					vanadium$bindingIds = ids;
					vanadium$bindingSamplers = suppliers;
					vanadium$cachedViews = new GpuTextureView[n];
					vanadium$cachedSamplers = new GpuSampler[n];
				}
			}
		}

		ImmutableList.Builder<PreparedRenderType.Texture> builder = ImmutableList.builderWithExpectedSize(n + 2);
		if (this.useOverlay) {
			builder.add(new PreparedRenderType.Texture("Sampler1", overlay, samplerCache.getClampToEdge(FilterMode.LINEAR)));
		}
		if (this.useLightmap) {
			builder.add(new PreparedRenderType.Texture("Sampler2", lightmap, samplerCache.getClampToEdge(FilterMode.LINEAR)));
		}

		Identifier[] ids = vanadium$bindingIds;
		if (n > 0 && ids != null) {
			String[] names = vanadium$bindingNames;
			java.util.function.Supplier<GpuSampler>[] suppliers = vanadium$bindingSamplers;
			GpuTextureView[] views = vanadium$cachedViews;
			GpuSampler[] samplers = vanadium$cachedSamplers;
			for (int i = 0; i < n; i++) {
				AbstractTexture tex = textureManager.getTexture(ids[i]);
				GpuTextureView view = tex.getTextureView();
				GpuSampler custom = suppliers[i].get();
				GpuSampler sampler = custom != null ? custom : tex.getSampler();
				views[i] = view;
				samplers[i] = sampler;
				builder.add(new PreparedRenderType.Texture(names[i], view, sampler));
			}
		} else if (n > 0) {
			for (Map.Entry<String, ?> entry : this.textures.entrySet()) {
				Object raw = entry.getValue();
				Identifier loc;
				Supplier<GpuSampler> samplerSup;
				if (raw instanceof RenderSetupTextureBindingAccess access) {
					loc = access.vanadium$location();
					samplerSup = access.vanadium$sampler();
				} else {
					try {
						Method locMethod = raw.getClass().getDeclaredMethod("location");
						Method sampMethod = raw.getClass().getDeclaredMethod("sampler");
						locMethod.setAccessible(true);
						sampMethod.setAccessible(true);
						loc = (Identifier) locMethod.invoke(raw);
						samplerSup = (Supplier<GpuSampler>) sampMethod.invoke(raw);
					} catch (ReflectiveOperationException e) {
						throw new IllegalStateException("Unsupported RenderSetup texture binding: " + raw.getClass().getName(), e);
					}
				}
				AbstractTexture tex = textureManager.getTexture(loc);
				GpuSampler custom = samplerSup.get();
				builder.add(new PreparedRenderType.Texture(
					entry.getKey(), tex.getTextureView(), custom != null ? custom : tex.getSampler()));
			}
		}

		List<PreparedRenderType.Texture> result = builder.build();
		if (n == 0 || ids != null) {
			vanadium$cachedTexMgr = textureManager;
			vanadium$cachedSamplerCache = samplerCache;
			vanadium$cachedOverlay = useOverlay ? overlay : null;
			vanadium$cachedLightmap = useLightmap ? lightmap : null;
			vanadium$cachedList = result;
		}
		return result;
	}
}
