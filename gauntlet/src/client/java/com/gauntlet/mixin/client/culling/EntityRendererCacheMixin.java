package com.gauntlet.mixin.client.culling;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.culling.EntityExtractPassCache;
import com.gauntlet.render.culling.FastShadowCache;
import com.gauntlet.render.culling.RenderStatePool;
import com.gauntlet.render.culling.RendererTypeCache;
import com.gauntlet.render.gui.WorldPreparedTextCache;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.entity.ClientMannequin;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.PlayerModelType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Zero-allocation direct-field {@link EntityRenderer} lookup on {@link EntityType} and direct
 * {@code WIDE}/{@code SLIM} {@link AvatarRenderer} fields for crowded multiplayer lobbies, plus a
 * pass-scoped single-entity identity cache during {@code LevelExtractor.extractVisibleEntities}.
 * Uses {@code @Overwrite} to eliminate both {@code CallbackInfoReturnable} (~110 MB) and
 * {@code @WrapMethod} {@code Operation} lambda (~122 MB) allocations. Stands down for BadOptimizations.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRendererCacheMixin implements EntityExtractPassCache {
    @Shadow private Map<EntityType<?>, EntityRenderer<?, ?>> renderers;
    @Shadow private Map<PlayerModelType, AvatarRenderer<AbstractClientPlayer>> playerRenderers;
    @Shadow private Map<PlayerModelType, AvatarRenderer<ClientMannequin>> mannequinRenderers;

    @Shadow
    protected abstract <T extends Avatar & ClientAvatarEntity> AvatarRenderer<T> getAvatarRenderer(
            Map<PlayerModelType, AvatarRenderer<T>> renderers, T avatar);

    @Unique private long gauntlet$generation;
    @Unique private boolean gauntlet$inExtractPass;
    @Unique private Entity gauntlet$lastEntity;
    @Unique private EntityRenderer<?, ?> gauntlet$lastRenderer;
    @Unique private AvatarRenderer<AbstractClientPlayer> gauntlet$widePlayerRenderer;
    @Unique private AvatarRenderer<AbstractClientPlayer> gauntlet$slimPlayerRenderer;
    @Unique private AvatarRenderer<ClientMannequin> gauntlet$wideMannequinRenderer;
    @Unique private AvatarRenderer<ClientMannequin> gauntlet$slimMannequinRenderer;
    @Unique private boolean gauntlet$avatarCachePopulated;

    @Override
    public void gauntlet$beginExtractPass() {
        gauntlet$inExtractPass = true;
        gauntlet$lastEntity = null;
        gauntlet$lastRenderer = null;
    }

    @Override
    public void gauntlet$endExtractPass() {
        gauntlet$inExtractPass = false;
        gauntlet$lastEntity = null;
        gauntlet$lastRenderer = null;
    }

    @Unique
    private void gauntlet$ensureAvatarCache() {
        if (gauntlet$avatarCachePopulated) {
            return;
        }
        Map<PlayerModelType, AvatarRenderer<AbstractClientPlayer>> players = this.playerRenderers;
        if (players != null && !players.isEmpty()) {
            gauntlet$widePlayerRenderer = players.get(PlayerModelType.WIDE);
            gauntlet$slimPlayerRenderer = players.get(PlayerModelType.SLIM);
            if (gauntlet$slimPlayerRenderer == null) {
                gauntlet$slimPlayerRenderer = gauntlet$widePlayerRenderer;
            }
            Map<PlayerModelType, AvatarRenderer<ClientMannequin>> mannequins = this.mannequinRenderers;
            if (mannequins != null && !mannequins.isEmpty()) {
                gauntlet$wideMannequinRenderer = mannequins.get(PlayerModelType.WIDE);
                gauntlet$slimMannequinRenderer = mannequins.get(PlayerModelType.SLIM);
                if (gauntlet$slimMannequinRenderer == null) {
                    gauntlet$slimMannequinRenderer = gauntlet$wideMannequinRenderer;
                }
            }
            gauntlet$avatarCachePopulated = gauntlet$widePlayerRenderer != null;
        }
    }

    /**
     * @author Gauntlet
     * @reason Zero-allocation direct EntityType &amp; WIDE/SLIM player renderer lookup (eliminates 122 MB Operation lambdas).
     */
    @SuppressWarnings("unchecked")
    @Overwrite
    public <T extends Entity> EntityRenderer<? super T, ?> getRenderer(T entity) {
        Objects.requireNonNull(entity);
        boolean fast = GauntletCommon.config().entityRendererDirectCache;
        if (fast && gauntlet$inExtractPass && entity == gauntlet$lastEntity && gauntlet$lastRenderer != null) {
            return (EntityRenderer<? super T, ?>) gauntlet$lastRenderer;
        }
        if (entity instanceof AbstractClientPlayer player) {
            if (fast) {
                if (!gauntlet$avatarCachePopulated) {
                    gauntlet$ensureAvatarCache();
                }
                AvatarRenderer<AbstractClientPlayer> r = player.getSkin().model() == PlayerModelType.SLIM
                        ? gauntlet$slimPlayerRenderer
                        : gauntlet$widePlayerRenderer;
                if (r != null) {
                    if (gauntlet$inExtractPass) {
                        gauntlet$lastEntity = entity;
                        gauntlet$lastRenderer = r;
                    }
                    return (EntityRenderer<? super T, ?>) r;
                }
            }
            AvatarRenderer<AbstractClientPlayer> fallback = this.getAvatarRenderer(this.playerRenderers, player);
            if (fast && gauntlet$inExtractPass && fallback != null) {
                gauntlet$lastEntity = entity;
                gauntlet$lastRenderer = fallback;
            }
            return (EntityRenderer<? super T, ?>) fallback;
        }
        if (entity instanceof ClientMannequin mannequin) {
            if (fast) {
                if (!gauntlet$avatarCachePopulated) {
                    gauntlet$ensureAvatarCache();
                }
                AvatarRenderer<ClientMannequin> r = mannequin.getSkin().model() == PlayerModelType.SLIM
                        ? gauntlet$slimMannequinRenderer
                        : gauntlet$wideMannequinRenderer;
                if (r != null) {
                    if (gauntlet$inExtractPass) {
                        gauntlet$lastEntity = entity;
                        gauntlet$lastRenderer = r;
                    }
                    return (EntityRenderer<? super T, ?>) r;
                }
            }
            AvatarRenderer<ClientMannequin> fallback = this.getAvatarRenderer(this.mannequinRenderers, mannequin);
            if (fast && gauntlet$inExtractPass && fallback != null) {
                gauntlet$lastEntity = entity;
                gauntlet$lastRenderer = fallback;
            }
            return (EntityRenderer<? super T, ?>) fallback;
        }
        RendererTypeCache local = fast && entity instanceof RendererTypeCache c ? c : null;
        if (local != null) {
            Object renderer = local.gauntlet$renderer(this, gauntlet$generation);
            if (renderer != null) return (EntityRenderer<? super T, ?>) renderer;
        }
        EntityType<?> type = entity.getType();
        if (fast && type instanceof RendererTypeCache cache) {
            Object renderer = cache.gauntlet$renderer(this, gauntlet$generation);
            if (renderer != null) {
                if (local != null) local.gauntlet$renderer(this, gauntlet$generation, renderer);
                return (EntityRenderer<? super T, ?>) renderer;
            }
        }
        EntityRenderer<? super T, ?> resolved = (EntityRenderer<? super T, ?>) this.renderers.get(type);
        if (fast && resolved != null) {
            if (local != null) local.gauntlet$renderer(this, gauntlet$generation, resolved);
            if (gauntlet$inExtractPass) {
                gauntlet$lastEntity = entity;
                gauntlet$lastRenderer = resolved;
            }
            if (type instanceof RendererTypeCache cache) {
                cache.gauntlet$renderer(this, gauntlet$generation, resolved);
            }
        }
        return resolved;
    }

    /**
     * @author Gauntlet
     * @reason Zero-allocation direct EntityType &amp; AvatarRenderState renderer lookup.
     */
    @SuppressWarnings("unchecked")
    @Overwrite
    public <S extends EntityRenderState> EntityRenderer<?, ? super S> getRenderer(S state) {
        boolean fast = GauntletCommon.config().entityRendererDirectCache;
        if (state instanceof AvatarRenderState avatarState) {
            PlayerModelType model = avatarState.skin.model();
            if (fast) {
                if (!gauntlet$avatarCachePopulated) {
                    gauntlet$ensureAvatarCache();
                }
                AvatarRenderer<AbstractClientPlayer> r = model == PlayerModelType.SLIM
                        ? gauntlet$slimPlayerRenderer
                        : gauntlet$widePlayerRenderer;
                if (r != null) {
                    return (EntityRenderer<?, ? super S>) r;
                }
            }
            EntityRenderer<?, ? super S> r = (EntityRenderer<?, ? super S>) this.playerRenderers.get(model);
            return r != null ? r : (EntityRenderer<?, ? super S>) this.playerRenderers.get(PlayerModelType.WIDE);
        }
        EntityType<?> type = state.entityType;
        if (fast && type instanceof RendererTypeCache cache) {
            Object renderer = cache.gauntlet$renderer(this, gauntlet$generation);
            if (renderer != null) {
                return (EntityRenderer<?, ? super S>) renderer;
            }
        }
        EntityRenderer<?, ? super S> resolved = (EntityRenderer<?, ? super S>) this.renderers.get(type);
        if (fast && resolved != null && type instanceof RendererTypeCache cache) {
            cache.gauntlet$renderer(this, gauntlet$generation, resolved);
        }
        return resolved;
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void gauntlet$reloadHead(CallbackInfo ci) {
        com.gauntlet.engine.common.SectionHintAccess.Generation.current++;
        gauntlet$endExtractPass();
        gauntlet$avatarCachePopulated = false;
        gauntlet$widePlayerRenderer = null;
        gauntlet$slimPlayerRenderer = null;
        gauntlet$wideMannequinRenderer = null;
        gauntlet$slimMannequinRenderer = null;
        for (EntityType<?> type : renderers.keySet()) ((RendererTypeCache) type).gauntlet$clearRenderer();
        gauntlet$generation++;
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void gauntlet$reloadReturn(CallbackInfo ci) {
        gauntlet$avatarCachePopulated = false;
        gauntlet$widePlayerRenderer = null;
        gauntlet$slimPlayerRenderer = null;
        gauntlet$wideMannequinRenderer = null;
        gauntlet$slimMannequinRenderer = null;
        gauntlet$generation++;
        RenderStatePool.clear();
        FastShadowCache.invalidate();
        WorldPreparedTextCache.invalidate();
    }
}
