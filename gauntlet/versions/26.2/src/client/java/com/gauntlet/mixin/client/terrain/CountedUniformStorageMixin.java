package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.backend.UniformTransformSnapshot;
import com.gauntlet.render.backend.VulkanPersistentWriteAccess;
import com.gauntlet.render.terrain.CountedUniformStorage;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import java.nio.ByteBuffer;
import java.util.Arrays;
import net.minecraft.client.renderer.DynamicUniformStorage;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.util.Mth;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Bulk upload into vanilla's ring using the occupied prefix of the terrain batcher's scratch array,
 * plus per-ring-buffer immutable {@link GpuBufferSlice} caching across {@code writeUniform},
 * {@code writeUniforms}, and {@code gauntlet$writeUniforms} (~25 MB / 6s fewer slice allocations).
 */
@Mixin(DynamicUniformStorage.class)
abstract class CountedUniformStorageMixin implements CountedUniformStorage {
	@Shadow @Final private static Logger LOGGER;
	@Shadow @Final private String label;
	@Shadow @Final private int blockSize;
	@Shadow private int nextBlock;
	@Shadow private int capacity;
	@Shadow private MappableRingBuffer ringBuffer;
	@Shadow private DynamicUniformStorage.DynamicUniform lastUniform;
	@Shadow private void resizeBuffers(int size) { throw new AssertionError(); }

	// MappableRingBufferDepthMixin can give the uniform ring a fourth buffer.
	@Unique private static final int GAUNTLET$RING_SLOTS = 4;
	@Unique private static final int GAUNTLET$MAX_CACHED_BLOCKS = 1024;
	@Unique private final GpuBuffer[] gauntlet$sliceBuffers = new GpuBuffer[GAUNTLET$RING_SLOTS];
	@Unique private final GpuBufferSlice[][] gauntlet$sliceTables = new GpuBufferSlice[GAUNTLET$RING_SLOTS][];
	@Unique private int gauntlet$sliceCursor;
	@Unique private UniformTransformSnapshot gauntlet$transformKey;

	// Only the last uploaded value participates in vanilla's equality check. Borrowed matrices
	// can change in place before the next call, including after a bulk write. Snapshot on a
	// successful upload, leaving cache hits, failed writes and non-transform uniforms alone.
	@Redirect(method = "writeUniforms", at = @At(value = "FIELD",
		target = "Lnet/minecraft/client/renderer/DynamicUniformStorage;lastUniform:Lnet/minecraft/client/renderer/DynamicUniformStorage$DynamicUniform;",
		opcode = Opcodes.PUTFIELD), require = 1)
	private void gauntlet$rememberUpload(DynamicUniformStorage<?> storage, DynamicUniformStorage.DynamicUniform value) {
		gauntlet$cacheUploadedValue(value);
	}

	@Unique
	private void gauntlet$cacheUploadedValue(DynamicUniformStorage.DynamicUniform value) {
		if (value instanceof DynamicUniforms.Transform transform) {
			if (gauntlet$transformKey == null) gauntlet$transformKey = new UniformTransformSnapshot();
			lastUniform = gauntlet$transformKey.capture(transform);
		} else {
			lastUniform = value;
		}
	}

	@Unique
	private GpuBufferSlice gauntlet$cachedBlockSlice(GpuBuffer buffer, long offset, long length) {
		int bs = this.blockSize;
		if (bs <= 0 || length != bs || offset < 0L) {
			return buffer.slice(offset, length);
		}
		long blockLong = offset / bs;
		if (blockLong * bs != offset || blockLong >= GAUNTLET$MAX_CACHED_BLOCKS) {
			return buffer.slice(offset, length);
		}
		int block = (int) blockLong;
		GpuBuffer[] bufs = this.gauntlet$sliceBuffers;
		GpuBufferSlice[][] tables = this.gauntlet$sliceTables;
		int slot = -1;
		for (int i = 0; i < GAUNTLET$RING_SLOTS; i++) {
			if (bufs[i] == buffer) {
				slot = i;
				break;
			}
		}
		if (slot < 0) {
			slot = this.gauntlet$sliceCursor;
			this.gauntlet$sliceCursor = (slot + 1) % GAUNTLET$RING_SLOTS;
			bufs[slot] = buffer;
			tables[slot] = new GpuBufferSlice[Math.max(16, Math.min(GAUNTLET$MAX_CACHED_BLOCKS, Math.max(this.capacity, block + 1)))];
		}
		GpuBufferSlice[] table = tables[slot];
		if (block >= table.length) {
			int nextLen = Math.min(GAUNTLET$MAX_CACHED_BLOCKS, Math.max(block + 1, table.length << 1));
			table = Arrays.copyOf(table, nextLen);
			tables[slot] = table;
		}
		GpuBufferSlice slice = table[block];
		if (slice == null) {
			slice = buffer.slice(offset, length);
			table[block] = slice;
		}
		return slice;
	}

	/**
	 * @author Gauntlet
	 * @reason Writes directly into persistently mapped Vulkan ring buffers without allocating
	 *         transient {@code GpuBufferSlice$MappedView} or {@code PersistentUnmap} wrappers, while
	 *         reusing cached per-block slices and falling back to vanilla {@code slice.map} on OpenGL
	 *         or non-persistent buffers.
	 */
	@Overwrite
	public GpuBufferSlice writeUniform(DynamicUniformStorage.DynamicUniform uniform) {
		if (uniform instanceof DynamicUniforms.Transform t) {
			return gauntlet$writeTransform(t.modelView(), t.colorModulator(), t.modelOffset(), t.textureMatrix());
		}
		return gauntlet$writeBlock(this.lastUniform != null && this.lastUniform.equals(uniform),
			uniform, null, null, null, null);
	}

	@Override
	public GpuBufferSlice gauntlet$writeTransform(Matrix4fc view, Vector4fc color, Vector3fc offset, Matrix4fc texture) {
		if (gauntlet$transformKey == null) gauntlet$transformKey = new UniformTransformSnapshot();
		return gauntlet$writeBlock(gauntlet$transformKey.matches(lastUniform, view, color, offset, texture),
			null, view, color, offset, texture);
	}

	@Unique
	private GpuBufferSlice gauntlet$writeBlock(boolean hit, DynamicUniformStorage.DynamicUniform uniform,
			Matrix4fc modelView, Vector4fc color, Vector3fc translation, Matrix4fc texture) {
		if (hit) {
			return gauntlet$cachedBlockSlice(
				this.ringBuffer.currentBuffer(),
				(long) (this.nextBlock - 1) * this.blockSize,
				this.blockSize
			);
		}
		if (this.nextBlock >= this.capacity) {
			int nextCap = this.capacity * 2;
			LOGGER.info("Resizing {}, capacity limit of {} reached during a single frame. New capacity will be {}.",
				this.label, this.capacity, nextCap);
			this.resizeBuffers(nextCap);
		}
		long offset = (long) this.nextBlock * this.blockSize;
		GpuBuffer current = this.ringBuffer.currentBuffer();
		GpuBufferSlice slice = gauntlet$cachedBlockSlice(current, offset, this.blockSize);
		ByteBuffer persistent = current instanceof VulkanPersistentWriteAccess pbuf
			? pbuf.gauntlet$borrowPersistentWrite(offset, this.blockSize)
			: null;
		if (persistent != null) {
			try {
				if (uniform != null) uniform.write(persistent);
				else UniformTransformSnapshot.write(persistent, modelView, color, translation, texture);
			} finally {
				((VulkanPersistentWriteAccess) current).gauntlet$releasePersistentWrite();
			}
		} else {
			try (GpuBufferSlice.MappedView view = com.gauntlet.render.backend.GlWriteLease.map(slice, false, true)) {
				if (uniform != null) uniform.write(view.data());
				else UniformTransformSnapshot.write(view.data(), modelView, color, translation, texture);
			}
		}
		this.nextBlock++;
		this.lastUniform = uniform != null ? uniform
			: gauntlet$transformKey.capture(modelView, color, translation, texture);
		return slice;
	}

	@Redirect(
		method = "writeUniforms",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/buffers/GpuBuffer;slice(JJ)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;")
	)
	private GpuBufferSlice gauntlet$reuseUniformSlice(GpuBuffer buffer, long offset, long length) {
		return gauntlet$cachedBlockSlice(buffer, offset, length);
	}

	@Inject(method = {"resizeBuffers", "close"}, at = @At("HEAD"))
	private void gauntlet$clearCachedSlices(CallbackInfo ci) {
		Arrays.fill(this.gauntlet$sliceBuffers, null);
		Arrays.fill(this.gauntlet$sliceTables, null);
		this.gauntlet$sliceCursor = 0;
	}

	@Override
	public GpuBufferSlice[] gauntlet$writeUniforms(DynamicUniformStorage.DynamicUniform[] uniforms, int count) {
		if (count <= 0) {
			return new GpuBufferSlice[0];
		}
		if (count > capacity - nextBlock) {
			resizeBuffers(Mth.smallestEncompassingPowerOfTwo(Math.max(capacity + 1, nextBlock + count)));
		}
		GpuBuffer buffer = ringBuffer.currentBuffer();
		long start = (long) nextBlock * blockSize;
		long totalLen = (long) count * blockSize;
		GpuBufferSlice[] slices = new GpuBufferSlice[count];
		ByteBuffer persistent = buffer instanceof VulkanPersistentWriteAccess pbuf
			? pbuf.gauntlet$borrowPersistentWrite(start, totalLen)
			: null;
		if (persistent != null) {
			try {
				for (int i = 0; i < count; i++) {
					int offset = i * blockSize;
					slices[i] = gauntlet$cachedBlockSlice(buffer, start + offset, blockSize);
					uniforms[i].write(persistent.position(offset));
				}
			} finally {
				((VulkanPersistentWriteAccess) buffer).gauntlet$releasePersistentWrite();
			}
		} else {
			try (GpuBufferSlice.MappedView view = com.gauntlet.render.backend.GlWriteLease.map(buffer.slice(start, totalLen), false, true)) {
				ByteBuffer data = view.data();
				for (int i = 0; i < count; i++) {
					int offset = i * blockSize;
					slices[i] = gauntlet$cachedBlockSlice(buffer, start + offset, blockSize);
					uniforms[i].write(data.position(offset));
				}
			}
		}
		nextBlock += count;
		gauntlet$cacheUploadedValue(uniforms[count - 1]);
		return slices;
	}

	@Redirect(method = "writeUniforms",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/buffers/GpuBufferSlice;map(ZZ)Lcom/mojang/blaze3d/buffers/GpuBufferSlice$MappedView;"))
	private GpuBufferSlice.MappedView gauntlet$mapBulkWrite(GpuBufferSlice slice, boolean read, boolean write) {
		return com.gauntlet.render.backend.GlWriteLease.map(slice, read, write);
	}
}
