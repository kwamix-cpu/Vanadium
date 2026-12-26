package com.gauntlet.mixin.client.backend;

import com.gauntlet.mixin.ClientMixinIntrospection;
import com.gauntlet.render.backend.BufferBuilderDirectFinishAccess;
import com.gauntlet.render.backend.StagedDrawDirectAppend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.util.Arrays;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reuses finished {@link BufferBuilder}s across the draws of one {@link StagedVertexBuffer}
 * instead of allocating a builder plus its {@code VertexFormatElement[]} for every
 * {@code getVertexBuilder} draw switch (JFR: ~54 MB + ~44.5 MB per 10 s on the render thread).
 *
 * <p>In MC 26.2 and 26.3 a builder's {@code buffer} is always this instance's final
 * {@code stagingBuffer}, and its topology, format and every derived field (including Gauntlet's
 * fast-write layout) are fixed by the constructor, so a builder parked under the identical
 * (topology, format) pair needs only the four fields a build changes put back to their
 * constructor values. Builders are parked only at the {@code lastVertexBuilder = null} store in
 * {@code finishLastVertexBuilder}, reached after {@code build()} (which clears {@code building})
 * and {@code Draw.append} return normally; anything still holding the old builder would already
 * get vanilla's "Not building!" error. The pool is instance-local, like vanilla's
 * {@code lastVertexBuilder}, so it adds no cross-thread sharing.
 *
 * <p>Topology and format are taken as {@code Object} and compared by identity, and misses
 * construct through a {@link MethodHandle}, because 26.3 moved both types to
 * {@code com.mojang.renderpearl}. Foreign mixins on either class keep vanilla allocation.
 */
@Mixin(StagedVertexBuffer.class)
abstract class StagedVertexBufferBuilderPoolMixin {
	@Unique private static final int GAUNTLET$IDLE_SLOTS = 8;
	@Unique private static final int GAUNTLET$ALL_SLOTS_MASK = (1 << GAUNTLET$IDLE_SLOTS) - 1;
	@Unique private static final MethodHandle GAUNTLET$NEW_BUILDER = gauntlet$resolveBuilderConstructor();
	@Unique private static int gauntlet$poolGate = -1; // -1 = unknown, 1 = allowed, 0 = foreign mixins
	@Unique private static int gauntlet$directFinishGate = -1; // -1 = unknown, 1 = allowed, 0 = foreign mixins

	@Shadow private BufferBuilder lastVertexBuilder;
	@Shadow private StagedVertexBuffer.Draw lastBuildingDraw;

	@Unique private final BufferBuilder[] gauntlet$idleBuilders = new BufferBuilder[GAUNTLET$IDLE_SLOTS];
	@Unique private final Object[] gauntlet$idleTopologies = new Object[GAUNTLET$IDLE_SLOTS];
	@Unique private final Object[] gauntlet$idleFormats = new Object[GAUNTLET$IDLE_SLOTS];
	@Unique private int gauntlet$freeMask = GAUNTLET$ALL_SLOTS_MASK;
	@Unique private int gauntlet$lastParkedSlot;
	@Unique private int gauntlet$idleEvictCursor;
	@Unique private BufferBuilder gauntlet$activeBuilder;
	@Unique private Object gauntlet$activeTopology;
	@Unique private Object gauntlet$activeFormat;

	@Unique
	private static MethodHandle gauntlet$resolveBuilderConstructor() {
		for (Constructor<?> ctor : BufferBuilder.class.getConstructors()) {
			Class<?>[] params = ctor.getParameterTypes();
			if (params.length == 3 && params[0] == ByteBufferBuilder.class) {
				try {
					return MethodHandles.publicLookup().unreflectConstructor(ctor).asType(
						MethodType.methodType(BufferBuilder.class, ByteBufferBuilder.class, Object.class, Object.class));
				} catch (IllegalAccessException e) {
					throw new ExceptionInInitializerError(e);
				}
			}
		}
		throw new ExceptionInInitializerError("No BufferBuilder(ByteBufferBuilder, PrimitiveTopology, VertexFormat) constructor");
	}

	@Unique
	private static boolean gauntlet$poolAllowed() {
		int gate = gauntlet$poolGate;
		if (gate < 0) {
			gate = ClientMixinIntrospection.hasForeignMixins(StagedVertexBuffer.class)
				|| ClientMixinIntrospection.hasForeignMixins(BufferBuilder.class) ? 0 : 1;
			gauntlet$poolGate = gate;
		}
		return gate == 1;
	}

	@Redirect(
		method = "getVertexBuilder",
		at = @At(value = "NEW", target = "com/mojang/blaze3d/vertex/BufferBuilder"),
		require = 1
	)
	private BufferBuilder gauntlet$reuseIdleBuilder(ByteBufferBuilder buffer, @Coerce Object topology, @Coerce Object format) {
		if (!gauntlet$poolAllowed()) {
			return gauntlet$newBuilder(buffer, topology, format);
		}
		BufferBuilder builder = gauntlet$takeIdle(topology, format);
		if (builder != null) {
			BufferBuilderResetAccess reset = (BufferBuilderResetAccess) builder;
			reset.gauntlet$resetVertexPointer(-1L);
			reset.gauntlet$resetVertices(0);
			reset.gauntlet$resetElementsToFill(0);
			reset.gauntlet$resetBuilding(true);
		} else {
			builder = gauntlet$newBuilder(buffer, topology, format);
		}
		gauntlet$activeBuilder = builder;
		gauntlet$activeTopology = topology;
		gauntlet$activeFormat = format;
		return builder;
	}

	@Unique
	private static boolean gauntlet$directFinishAllowed() {
		int gate = gauntlet$directFinishGate;
		if (gate < 0) {
			gate = !ClientMixinIntrospection.hasForeignMixins(StagedVertexBuffer.class)
				&& !ClientMixinIntrospection.hasForeignMixins(StagedVertexBuffer.Draw.class)
				&& !ClientMixinIntrospection.hasForeignMixins(BufferBuilder.class)
				&& !ClientMixinIntrospection.hasForeignMixins(ByteBufferBuilder.class)
				&& !ClientMixinIntrospection.hasForeignMixins(ByteBufferBuilder.Result.class)
				&& !ClientMixinIntrospection.hasForeignMixins(MeshData.class) ? 1 : 0;
			gauntlet$directFinishGate = gate;
		}
		return gate == 1;
	}

	@Redirect(
		method = "finishLastVertexBuilder",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;build()Lcom/mojang/blaze3d/vertex/MeshData;"),
		require = 1
	)
	private MeshData gauntlet$directFinishBuilder(BufferBuilder builder) {
		if (gauntlet$directFinishAllowed() && RenderSystem.isOnRenderThread()
				&& builder instanceof BufferBuilderDirectFinishAccess direct
				&& this.lastBuildingDraw instanceof StagedDrawDirectAppend draw) {
			direct.gauntlet$finishIntoStagedDraw(draw);
			return null;
		}
		return builder.build();
	}

	@Redirect(
		method = "finishLastVertexBuilder",
		at = @At(
			value = "FIELD",
			target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;lastVertexBuilder:Lcom/mojang/blaze3d/vertex/BufferBuilder;",
			opcode = 181 /* PUTFIELD */
		),
		require = 1
	)
	private void gauntlet$parkFinishedBuilder(StagedVertexBuffer self, BufferBuilder value) {
		BufferBuilder finished = this.lastVertexBuilder;
		this.lastVertexBuilder = value;
		if (value == null && finished != null && finished == gauntlet$activeBuilder) {
			gauntlet$parkIdle(finished, gauntlet$activeTopology, gauntlet$activeFormat);
		}
		gauntlet$activeBuilder = null;
		gauntlet$activeTopology = null;
		gauntlet$activeFormat = null;
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void gauntlet$dropIdleBuilders(CallbackInfo ci) {
		Arrays.fill(gauntlet$idleBuilders, null);
		Arrays.fill(gauntlet$idleTopologies, null);
		Arrays.fill(gauntlet$idleFormats, null);
		gauntlet$freeMask = GAUNTLET$ALL_SLOTS_MASK;
		gauntlet$lastParkedSlot = 0;
		gauntlet$activeBuilder = null;
		gauntlet$activeTopology = null;
		gauntlet$activeFormat = null;
	}

	@Unique
	private BufferBuilder gauntlet$takeIdle(Object topology, Object format) {
		int occupied = GAUNTLET$ALL_SLOTS_MASK & ~gauntlet$freeMask;
		if (occupied == 0) {
			return null;
		}
		BufferBuilder[] idle = gauntlet$idleBuilders;
		int last = gauntlet$lastParkedSlot;
		if ((occupied & (1 << last)) != 0
				&& gauntlet$idleTopologies[last] == topology
				&& gauntlet$idleFormats[last] == format) {
			BufferBuilder hit = idle[last];
			idle[last] = null;
			gauntlet$idleTopologies[last] = null;
			gauntlet$idleFormats[last] = null;
			gauntlet$freeMask |= 1 << last;
			return hit;
		}
		while (occupied != 0) {
			int i = Integer.numberOfTrailingZeros(occupied);
			occupied &= occupied - 1;
			if (gauntlet$idleTopologies[i] == topology && gauntlet$idleFormats[i] == format) {
				BufferBuilder builder = idle[i];
				idle[i] = null;
				gauntlet$idleTopologies[i] = null;
				gauntlet$idleFormats[i] = null;
				gauntlet$freeMask |= 1 << i;
				return builder;
			}
		}
		return null;
	}

	@Unique
	private void gauntlet$parkIdle(BufferBuilder builder, Object topology, Object format) {
		int free = gauntlet$freeMask;
		int slot;
		if (free != 0) {
			slot = Integer.numberOfTrailingZeros(free);
			gauntlet$freeMask = free & ~(1 << slot);
		} else {
			slot = gauntlet$idleEvictCursor;
			gauntlet$idleEvictCursor = (slot + 1) & (GAUNTLET$IDLE_SLOTS - 1);
		}
		gauntlet$idleBuilders[slot] = builder;
		gauntlet$idleTopologies[slot] = topology;
		gauntlet$idleFormats[slot] = format;
		gauntlet$lastParkedSlot = slot;
	}

	@Unique
	private static BufferBuilder gauntlet$newBuilder(ByteBufferBuilder buffer, Object topology, Object format) {
		try {
			return (BufferBuilder) GAUNTLET$NEW_BUILDER.invokeExact(buffer, topology, format);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable t) {
			throw new IllegalStateException(t);
		}
	}
}
