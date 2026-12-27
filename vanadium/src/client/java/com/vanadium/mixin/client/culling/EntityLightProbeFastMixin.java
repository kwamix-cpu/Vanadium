package com.vanadium.mixin.client.culling;

import com.vanadium.mixin.ClientMixinIntrospection;
import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.reflect.Method;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.Position;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

/**
 * Zero-alloc entity light probe: vanilla {@code EntityRenderer.getPackedLightCoords} resolves
 * {@code entity.getLightProbePosition(partialTick)} (a lerped {@code Vec3} from
 * {@code getEyePosition}) and {@code BlockPos.containing} it, allocating both objects for every
 * rendered entity on every frame (~97 MB of {@code Vec3} alone in {@code dense_world_crowd}).
 *
 * <p>Uses two zero-alloc {@code @Redirect}s (no {@code CallbackInfoReturnable} or boxed
 * {@code Integer}) to compute the floored eye coordinates directly into a single render-thread
 * {@link MutableBlockPos} scratch handed to the untouched {@code getBlockLightLevel}/
 * {@code getSkyLightLevel} calls and any downstream {@code @ModifyReturnValue} hooks
 * ({@code EntityRendererLightMixin}).
 *
 * <p>Stand-downs: foreign mixins merged into {@code EntityRenderer}, dynamic-light mods via the
 * mixin plugin yield, renderer subclasses overriding {@code getBlockLightLevel}/
 * {@code getSkyLightLevel}, entity subclasses overriding {@code getLightProbePosition}, and
 * {@code MixinMerged} on {@code Entity.getLightProbePosition}/{@code getEyePosition(float)}.
 */
@Mixin(EntityRenderer.class)
abstract class EntityLightProbeFastMixin {
	@Unique private static final MutableBlockPos VANADIUM$LIGHT_POS = new MutableBlockPos();
	@Unique private static final Vec3 VANADIUM$SENTINEL_VEC3 = new Vec3(0.0d, 0.0d, 0.0d);
	@Unique private static volatile Thread VANADIUM$RENDER_THREAD;
	@Unique private static int VANADIUM$TARGET_GATE = -1; // -1 = unknown, 1 = clean, 0 = foreign mixins
	@Unique private static int VANADIUM$ENTITY_BASE_GATE = -1; // -1 = unknown, 1 = clean, 0 = merged/missing

	// Only the render thread gets as far as these.
	@Unique private Class<?> vanadium$cleanFor;
	@Unique private boolean vanadium$clean;

	/** Renderer subclasses may override the light levels and retain the passed position. */
	@Unique
	private static final ClassValue<Boolean> VANADIUM$RENDERER_CLEAN = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			for (Class<?> c = type; c != null && c != EntityRenderer.class; c = c.getSuperclass()) {
				for (Method m : c.getDeclaredMethods()) {
					if ("getBlockLightLevel".equals(m.getName()) || "getSkyLightLevel".equals(m.getName())) {
						return Boolean.FALSE;
					}
				}
			}
			return Boolean.TRUE;
		}
	};

	/** Only entities whose resolved {@code getLightProbePosition} is Entity's own vanilla body. */
	@Unique
	private static final ClassValue<Boolean> VANADIUM$ENTITY_CLEAN = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			for (Class<?> c = type; c != null; c = c.getSuperclass()) {
				boolean declares = false;
				for (Method m : c.getDeclaredMethods()) {
					if ("getLightProbePosition".equals(m.getName())) {
						declares = true;
						break;
					}
				}
				if (declares) {
					return Boolean.valueOf(c == Entity.class && vanadium$entityBaseClean());
				}
			}
			return Boolean.FALSE;
		}
	};

	/**
	 * A foreign {@code MixinMerged} overwrite or body replacement on the base Entity methods would
	 * diverge from the replicated {@code getEyePosition(float)} math, so gate on them once.
	 */
	@Unique
	private static boolean vanadium$entityBaseClean() {
		int gate = VANADIUM$ENTITY_BASE_GATE;
		if (gate >= 0) {
			return gate == 1;
		}
		boolean clean;
		try {
			Method probe = Entity.class.getDeclaredMethod("getLightProbePosition", float.class);
			Method eye = Entity.class.getDeclaredMethod("getEyePosition", float.class);
			clean = !probe.isAnnotationPresent(MixinMerged.class) && !eye.isAnnotationPresent(MixinMerged.class);
		} catch (Throwable t) {
			clean = false;
		}
		VANADIUM$ENTITY_BASE_GATE = clean ? 1 : 0;
		return clean;
	}

	@Redirect(
		method = "getPackedLightCoords",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;getLightProbePosition(F)Lnet/minecraft/world/phys/Vec3;"
		)
	)
	private Vec3 vanadium$captureLightProbe(Entity entity, float partialTick) {
		if (!vanadium$fastAllowed(entity)) {
			return entity.getLightProbePosition(partialTick);
		}
		double delta = (double) partialTick;
		double x = Mth.lerp(delta, entity.xo, entity.getX());
		double y = Mth.lerp(delta, entity.yo, entity.getY()) + (double) entity.getEyeHeight();
		double z = Mth.lerp(delta, entity.zo, entity.getZ());
		VANADIUM$LIGHT_POS.set(Mth.floor(x), Mth.floor(y), Mth.floor(z));
		return VANADIUM$SENTINEL_VEC3;
	}

	@Redirect(
		method = "getPackedLightCoords",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/core/BlockPos;containing(Lnet/minecraft/core/Position;)Lnet/minecraft/core/BlockPos;"
		)
	)
	private BlockPos vanadium$reuseLightPos(Position pos) {
		if (pos == VANADIUM$SENTINEL_VEC3) {
			return VANADIUM$LIGHT_POS;
		}
		return BlockPos.containing(pos);
	}

	@Unique
	private boolean vanadium$fastAllowed(Entity entity) {
		if (entity == null) {
			return false;
		}
		Thread cur = Thread.currentThread();
		if (cur != VANADIUM$RENDER_THREAD) {
			if (VANADIUM$RENDER_THREAD != null || !RenderSystem.isOnRenderThread()) {
				return false;
			}
			VANADIUM$RENDER_THREAD = cur;
		}
		int gate = VANADIUM$TARGET_GATE;
		if (gate < 0) {
			gate = ClientMixinIntrospection.hasForeignMethodHooks(EntityRenderer.class) ? 0 : 1;
			VANADIUM$TARGET_GATE = gate;
		}
		if (gate != 1) {
			return false;
		}
		// A renderer almost always draws one kind of entity.
		Class<?> type = entity.getClass();
		if (type != this.vanadium$cleanFor) {
			this.vanadium$clean = VANADIUM$ENTITY_CLEAN.get(type) && VANADIUM$RENDERER_CLEAN.get(this.getClass());
			this.vanadium$cleanFor = type;
		}
		return this.vanadium$clean;
	}
}
