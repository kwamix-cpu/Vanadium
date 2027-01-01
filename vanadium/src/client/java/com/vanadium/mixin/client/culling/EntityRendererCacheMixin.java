package com.vanadium.mixin.client.culling;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.culling.EntityExtractPassCache;
import com.vanadium.render.culling.FastShadowCache;
import com.vanadium.render.culling.RenderStatePool;
import com.vanadium.render.culling.RendererTypeCache;
import com.vanadium.render.gui.WorldPreparedTextCache;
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
@Mixin(value = EntityRenderDispatcher.class, priority = 500)
public abstract class EntityRendererCacheMixin implements EntityExtractPassCache {
    @Shadow private Map<EntityType<?>, EntityRenderer<?, ?>> renderers;
    @Shadow private Map<PlayerModelType, AvatarRenderer<AbstractClientPlayer>> playerRenderers;
    @Shadow private Map<PlayerModelType, AvatarRenderer<ClientMannequin>> mannequinRenderers;

    @Shadow
    protected abstract <T extends Avatar & ClientAvatarEntity> AvatarRenderer<T> getAvatarRenderer(
            Map<PlayerModelType, AvatarRenderer<T>> renderers, T avatar);

    @Unique private long vanadium$generation;
    @Unique private boolean vanadium$inExtractPass;
    @Unique private Entity vanadium$lastEntity;
    @Unique private EntityRenderer<?, ?> vanadium$lastRenderer;
    @Unique private AvatarRenderer<AbstractClientPlayer> vanadium$widePlayerRenderer;
    @Unique private AvatarRenderer<AbstractClientPlayer> vanadium$slimPlayerRenderer;
    @Unique private AvatarRenderer<ClientMannequin> vanadium$wideMannequinRenderer;
    @Unique private AvatarRenderer<ClientMannequin> vanadium$slimMannequinRenderer;
    @Unique private boolean vanadium$avatarCachePopulated;

    @Override
    public void vanadium$beginExtractPass() {
        vanadium$inExtractPass = true;
        vanadium$lastEntity = null;
        vanadium$lastRenderer = null;
    }

    @Override
    public void vanadium$endExtractPass() {
        vanadium$inExtractPass = false;
        vanadium$lastEntity = null;
        vanadium$lastRenderer = null;
    }

    @Unique
    private void vanadium$ensureAvatarCache() {
        if (vanadium$avatarCachePopulated) {
            return;
        }
        Map<PlayerModelType, AvatarRenderer<AbstractClientPlayer>> players = this.playerRenderers;
        if (players != null && !players.isEmpty()) {
            vanadium$widePlayerRenderer = players.get(PlayerModelType.WIDE);
            vanadium$slimPlayerRenderer = players.get(PlayerModelType.SLIM);
            if (vanadium$slimPlayerRenderer == null) {
                vanadium$slimPlayerRenderer = vanadium$widePlayerRenderer;
            }
            Map<PlayerModelType, AvatarRenderer<ClientMannequin>> mannequins = this.mannequinRenderers;
            if (mannequins != null && !mannequins.isEmpty()) {
                vanadium$wideMannequinRenderer = mannequins.get(PlayerModelType.WIDE);
                vanadium$slimMannequinRenderer = mannequins.get(PlayerModelType.SLIM);
                if (vanadium$slimMannequinRenderer == null) {
                    vanadium$slimMannequinRenderer = vanadium$wideMannequinRenderer;
                }
            }
            vanadium$avatarCachePopulated = vanadium$widePlayerRenderer != null;
        }
    }

    /**
     * @author Vanadium
     * @reason Zero-allocation direct EntityType &amp; WIDE/SLIM player renderer lookup (eliminates 122 MB Operation lambdas).
     */
    @SuppressWarnings("unchecked")
    @Overwrite
    public <T extends Entity> EntityRenderer<? super T, ?> getRenderer(T entity) {
        Objects.requireNonNull(entity);
        boolean fast = VanadiumCommon.config().entityRendererDirectCache;
        if (fast && vanadium$inExtractPass && entity == vanadium$lastEntity && vanadium$lastRenderer != null) {
            return (EntityRenderer<? super T, ?>) vanadium$lastRenderer;
        }
        if (entity instanceof AbstractClientPlayer player) {
            if (fast) {
                if (!vanadium$avatarCachePopulated) {
                    vanadium$ensureAvatarCache();
                }
                AvatarRenderer<AbstractClientPlayer> r = player.getSkin().model() == PlayerModelType.SLIM
                        ? vanadium$slimPlayerRenderer
                        : vanadium$widePlayerRenderer;
                if (r != null) {
                    if (vanadium$inExtractPass) {
                        vanadium$lastEntity = entity;
                        vanadium$lastRenderer = r;
                    }
                    return (EntityRenderer<? super T, ?>) r;
                }
            }
            AvatarRenderer<AbstractClientPlayer> fallback = this.getAvatarRenderer(this.playerRenderers, player);
            if (fast && vanadium$inExtractPass && fallback != null) {
                vanadium$lastEntity = entity;
                vanadium$lastRenderer = fallback;
            }
            return (EntityRenderer<? super T, ?>) fallback;
        }
        if (entity instanceof ClientMannequin mannequin) {
            if (fast) {
                if (!vanadium$avatarCachePopulated) {
                    vanadium$ensureAvatarCache();
                }
                AvatarRenderer<ClientMannequin> r = mannequin.getSkin().model() == PlayerModelType.SLIM
                        ? vanadium$slimMannequinRenderer
                        : vanadium$wideMannequinRenderer;
                if (r != null) {
                    if (vanadium$inExtractPass) {
                        vanadium$lastEntity = entity;
                        vanadium$lastRenderer = r;
                    }
                    return (EntityRenderer<? super T, ?>) r;
                }
            }
            AvatarRenderer<ClientMannequin> fallback = this.getAvatarRenderer(this.mannequinRenderers, mannequin);
            if (fast && vanadium$inExtractPass && fallback != null) {
                vanadium$lastEntity = entity;
                vanadium$lastRenderer = fallback;
            }
            return (EntityRenderer<? super T, ?>) fallback;
        }
        RendererTypeCache local = fast && entity instanceof RendererTypeCache c ? c : null;
        if (local != null) {
            Object renderer = local.vanadium$renderer(this, vanadium$generation);
            if (renderer != null) return (EntityRenderer<? super T, ?>) renderer;
        }
        EntityType<?> type = entity.getType();
        if (fast && type instanceof RendererTypeCache cache) {
            Object renderer = cache.vanadium$renderer(this, vanadium$generation);
            if (renderer != null) {
                if (local != null) local.vanadium$renderer(this, vanadium$generation, renderer);
                return (EntityRenderer<? super T, ?>) renderer;
            }
        }
        EntityRenderer<? super T, ?> resolved = (EntityRenderer<? super T, ?>) this.renderers.get(type);
        if (fast && resolved != null) {
            if (local != null) local.vanadium$renderer(this, vanadium$generation, resolved);
            if (vanadium$inExtractPass) {
                vanadium$lastEntity = entity;
                vanadium$lastRenderer = resolved;
            }
            if (type instanceof RendererTypeCache cache) {
                cache.vanadium$renderer(this, vanadium$generation, resolved);
            }
        }
        return resolved;
    }

    /**
     * @author Vanadium
     * @reason Zero-allocation direct EntityType &amp; AvatarRenderState renderer lookup.
     */
    @SuppressWarnings("unchecked")
    @Overwrite
    public <S extends EntityRenderState> EntityRenderer<?, ? super S> getRenderer(S state) {
        boolean fast = VanadiumCommon.config().entityRendererDirectCache;
        if (state instanceof AvatarRenderState avatarState) {
            PlayerModelType model = avatarState.skin.model();
            if (fast) {
                if (!vanadium$avatarCachePopulated) {
                    vanadium$ensureAvatarCache();
                }
                AvatarRenderer<AbstractClientPlayer> r = model == PlayerModelType.SLIM
                        ? vanadium$slimPlayerRenderer
                        : vanadium$widePlayerRenderer;
                if (r != null) {
                    return (EntityRenderer<?, ? super S>) r;
                }
            }
            EntityRenderer<?, ? super S> r = (EntityRenderer<?, ? super S>) this.playerRenderers.get(model);
            return r != null ? r : (EntityRenderer<?, ? super S>) this.playerRenderers.get(PlayerModelType.WIDE);
        }
        EntityType<?> type = state.entityType;
        if (fast && type instanceof RendererTypeCache cache) {
            Object renderer = cache.vanadium$renderer(this, vanadium$generation);
            if (renderer != null) {
                return (EntityRenderer<?, ? super S>) renderer;
            }
        }
        EntityRenderer<?, ? super S> resolved = (EntityRenderer<?, ? super S>) this.renderers.get(type);
        if (fast && resolved != null && type instanceof RendererTypeCache cache) {
            cache.vanadium$renderer(this, vanadium$generation, resolved);
        }
        return resolved;
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void vanadium$reloadHead(CallbackInfo ci) {
        com.vanadium.engine.common.SectionHintAccess.Generation.current++;
        vanadium$endExtractPass();
        vanadium$avatarCachePopulated = false;
        vanadium$widePlayerRenderer = null;
        vanadium$slimPlayerRenderer = null;
        vanadium$wideMannequinRenderer = null;
        vanadium$slimMannequinRenderer = null;
        for (EntityType<?> type : renderers.keySet()) ((RendererTypeCache) type).vanadium$clearRenderer();
        vanadium$generation++;
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void vanadium$reloadReturn(CallbackInfo ci) {
        vanadium$avatarCachePopulated = false;
        vanadium$widePlayerRenderer = null;
        vanadium$slimPlayerRenderer = null;
        vanadium$wideMannequinRenderer = null;
        vanadium$slimMannequinRenderer = null;
        vanadium$generation++;
        RenderStatePool.clear();
        FastShadowCache.invalidate();
        WorldPreparedTextCache.invalidate();
    }
}
