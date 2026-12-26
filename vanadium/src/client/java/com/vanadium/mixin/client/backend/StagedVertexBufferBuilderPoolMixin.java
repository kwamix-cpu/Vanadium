package com.vanadium.mixin.client.backend;

import com.vanadium.mixin.ClientMixinIntrospection;
import com.vanadium.render.backend.BufferBuilderDirectFinishAccess;
import com.vanadium.render.backend.StagedDrawDirectAppend;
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
 * {@code stagingBuffer}, and its topology, format and every derived field (including Vanadium's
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
	@Unique private static final int VANADIUM$IDLE_SLOTS = 8;
	@Unique private static final int VANADIUM$ALL_SLOTS_MASK = (1 << VANADIUM$IDLE_SLOTS) - 1;
	@Unique private static final MethodHandle VANADIUM$NEW_BUILDER = vanadium$resolveBuilderConstructor();
	@Unique private static int vanadium$poolGate = -1; // -1 = unknown, 1 = allowed, 0 = foreign mixins
	@Unique private static int vanadium$directFinishGate = -1; // -1 = unknown, 1 = allowed, 0 = foreign mixins

	@Shadow private BufferBuilder lastVertexBuilder;
	@Shadow private StagedVertexBuffer.Draw lastBuildingDraw;

	@Unique private final BufferBuilder[] vanadium$idleBuilders = new BufferBuilder[VANADIUM$IDLE_SLOTS];
	@Unique private final Object[] vanadium$idleTopologies = new Object[VANADIUM$IDLE_SLOTS];
	@Unique private final Object[] vanadium$idleFormats = new Object[VANADIUM$IDLE_SLOTS];
	@Unique private int vanadium$freeMask = VANADIUM$ALL_SLOTS_MASK;
	@Unique private int vanadium$lastParkedSlot;
	@Unique private int vanadium$idleEvictCursor;
	@Unique private BufferBuilder vanadium$activeBuilder;
	@Unique private Object vanadium$activeTopology;
	@Unique private Object vanadium$activeFormat;

	@Unique
	private static MethodHandle vanadium$resolveBuilderConstructor() {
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
	private static boolean vanadium$poolAllowed() {
		int gate = vanadium$poolGate;
		if (gate < 0) {
			gate = ClientMixinIntrospection.hasForeignMixins(StagedVertexBuffer.class)
				|| ClientMixinIntrospection.hasForeignMixins(BufferBuilder.class) ? 0 : 1;
			vanadium$poolGate = gate;
		}
		return gate == 1;
	}

	@Redirect(
		method = "getVertexBuilder",
		at = @At(value = "NEW", target = "com/mojang/blaze3d/vertex/BufferBuilder"),
		require = 1
	)
	private BufferBuilder vanadium$reuseIdleBuilder(ByteBufferBuilder buffer, @Coerce Object topology, @Coerce Object format) {
		if (!vanadium$poolAllowed()) {
			return vanadium$newBuilder(buffer, topology, format);
		}
		BufferBuilder builder = vanadium$takeIdle(topology, format);
		if (builder != null) {
			BufferBuilderResetAccess reset = (BufferBuilderResetAccess) builder;
			reset.vanadium$resetVertexPointer(-1L);
			reset.vanadium$resetVertices(0);
			reset.vanadium$resetElementsToFill(0);
			reset.vanadium$resetBuilding(true);
		} else {
			builder = vanadium$newBuilder(buffer, topology, format);
		}
		vanadium$activeBuilder = builder;
		vanadium$activeTopology = topology;
		vanadium$activeFormat = format;
		return builder;
	}

	@Unique
	private static boolean vanadium$directFinishAllowed() {
		int gate = vanadium$directFinishGate;
		if (gate < 0) {
			gate = !ClientMixinIntrospection.hasForeignMixins(StagedVertexBuffer.class)
				&& !ClientMixinIntrospection.hasForeignMixins(StagedVertexBuffer.Draw.class)
				&& !ClientMixinIntrospection.hasForeignMixins(BufferBuilder.class)
				&& !ClientMixinIntrospection.hasForeignMixins(ByteBufferBuilder.class)
				&& !ClientMixinIntrospection.hasForeignMixins(ByteBufferBuilder.Result.class)
				&& !ClientMixinIntrospection.hasForeignMixins(MeshData.class) ? 1 : 0;
			vanadium$directFinishGate = gate;
		}
		return gate == 1;
	}

	@Redirect(
		method = "finishLastVertexBuilder",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/BufferBuilder;build()Lcom/mojang/blaze3d/vertex/MeshData;"),
		require = 1
	)
	private MeshData vanadium$directFinishBuilder(BufferBuilder builder) {
		if (vanadium$directFinishAllowed() && RenderSystem.isOnRenderThread()
				&& builder instanceof BufferBuilderDirectFinishAccess direct
				&& this.lastBuildingDraw instanceof StagedDrawDirectAppend draw) {
			direct.vanadium$finishIntoStagedDraw(draw);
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
	private void vanadium$parkFinishedBuilder(StagedVertexBuffer self, BufferBuilder value) {
		BufferBuilder finished = this.lastVertexBuilder;
		this.lastVertexBuilder = value;
		if (value == null && finished != null && finished == vanadium$activeBuilder) {
			vanadium$parkIdle(finished, vanadium$activeTopology, vanadium$activeFormat);
		}
		vanadium$activeBuilder = null;
		vanadium$activeTopology = null;
		vanadium$activeFormat = null;
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void vanadium$dropIdleBuilders(CallbackInfo ci) {
		Arrays.fill(vanadium$idleBuilders, null);
		Arrays.fill(vanadium$idleTopologies, null);
		Arrays.fill(vanadium$idleFormats, null);
		vanadium$freeMask = VANADIUM$ALL_SLOTS_MASK;
		vanadium$lastParkedSlot = 0;
		vanadium$activeBuilder = null;
		vanadium$activeTopology = null;
		vanadium$activeFormat = null;
	}

	@Unique
	private BufferBuilder vanadium$takeIdle(Object topology, Object format) {
		int occupied = VANADIUM$ALL_SLOTS_MASK & ~vanadium$freeMask;
		if (occupied == 0) {
			return null;
		}
		BufferBuilder[] idle = vanadium$idleBuilders;
		int last = vanadium$lastParkedSlot;
		if ((occupied & (1 << last)) != 0
				&& vanadium$idleTopologies[last] == topology
				&& vanadium$idleFormats[last] == format) {
			BufferBuilder hit = idle[last];
			idle[last] = null;
			vanadium$idleTopologies[last] = null;
			vanadium$idleFormats[last] = null;
			vanadium$freeMask |= 1 << last;
			return hit;
		}
		while (occupied != 0) {
			int i = Integer.numberOfTrailingZeros(occupied);
			occupied &= occupied - 1;
			if (vanadium$idleTopologies[i] == topology && vanadium$idleFormats[i] == format) {
				BufferBuilder builder = idle[i];
				idle[i] = null;
				vanadium$idleTopologies[i] = null;
				vanadium$idleFormats[i] = null;
				vanadium$freeMask |= 1 << i;
				return builder;
			}
		}
		return null;
	}

	@Unique
	private void vanadium$parkIdle(BufferBuilder builder, Object topology, Object format) {
		int free = vanadium$freeMask;
		int slot;
		if (free != 0) {
			slot = Integer.numberOfTrailingZeros(free);
			vanadium$freeMask = free & ~(1 << slot);
		} else {
			slot = vanadium$idleEvictCursor;
			vanadium$idleEvictCursor = (slot + 1) & (VANADIUM$IDLE_SLOTS - 1);
		}
		vanadium$idleBuilders[slot] = builder;
		vanadium$idleTopologies[slot] = topology;
		vanadium$idleFormats[slot] = format;
		vanadium$lastParkedSlot = slot;
	}

	@Unique
	private static BufferBuilder vanadium$newBuilder(ByteBufferBuilder buffer, Object topology, Object format) {
		try {
			return (BufferBuilder) VANADIUM$NEW_BUILDER.invokeExact(buffer, topology, format);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable t) {
			throw new IllegalStateException(t);
		}
	}
}
