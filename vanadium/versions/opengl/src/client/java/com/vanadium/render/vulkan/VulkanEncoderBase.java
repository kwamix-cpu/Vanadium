package com.vanadium.render.vulkan;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.GpuQuery;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

import static org.lwjgl.vulkan.VK12.*;

/** Everything the game does with buffers and textures besides drawing. */
abstract class VulkanEncoderBase {
	private static final int QUERIES = 64;

	final VkGpu gpu;
	final VulkanDraws draws;
	private final VulkanPresenter presenter;
	private long queryPool;
	private int nextQuery;

	VulkanEncoderBase(VkGpu gpu, VulkanDraws draws, VulkanPresenter presenter) {
		this.gpu = gpu;
		this.draws = draws;
		this.presenter = presenter;
	}

	void open(GpuTextureView color, OptionalInt clearColor, @Nullable GpuTextureView depth, OptionalDouble clearDepth) {
		outsidePass();
		draws.openPass((VulkanTexture) color.texture(), color.baseMipLevel(), depth == null ? null : (VulkanTexture) depth.texture(),
			depth == null ? 0 : depth.baseMipLevel(), clearColor.isPresent() ? clearColor.getAsInt() : null, clearDepth.isPresent() ? clearDepth.getAsDouble() : null);
	}

	private void outsidePass() {
		if (draws.inPass()) throw new IllegalStateException("Close the existing render pass before performing additional commands!");
	}

	public boolean isInRenderPass() {
		return draws.inPass();
	}

	// --- clearing --------------------------------------------------------------------------------

	public void clearColorTexture(GpuTexture texture, int argb) {
		outsidePass();
		VulkanTexture target = (VulkanTexture) texture;
		if ((texture.usage() & GpuTexture.USAGE_RENDER_ATTACHMENT) != 0) {
			draws.openPass(target, 0, null, 0, argb, null);
			draws.closePass();
			return;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var value = VkClearColorValue.calloc(stack);
			VulkanDraws.color(value, argb, stack);
			var range = VkImageSubresourceRange.calloc(1, stack);
			range.get(0).set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
			vkCmdClearColorImage(gpu.transfer(target, null), target.image, VK_IMAGE_LAYOUT_GENERAL, value, range);
		}
	}

	public void clearColorAndDepthTextures(GpuTexture color, int argb, GpuTexture depth, double value) {
		outsidePass();
		// The pass that follows usually draws into the same two and goes on from here.
		draws.openPass((VulkanTexture) color, 0, (VulkanTexture) depth, 0, argb, value);
		draws.closePass();
	}

	public void clearColorAndDepthTextures(GpuTexture color, int argb, GpuTexture depth, double value, int x, int y, int width, int height) {
		outsidePass();
		draws.clearRegion((VulkanTexture) color, argb, (VulkanTexture) depth, value, x, y, width, height);
	}

	public void clearDepthTexture(GpuTexture depth, double value) {
		outsidePass();
		VulkanTexture target = (VulkanTexture) depth;
		if (draws.clearDepth(target, value)) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var range = VkImageSubresourceRange.calloc(1, stack);
			range.get(0).set(VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1);
			vkCmdClearDepthStencilImage(gpu.transfer(target, null), target.image, VK_IMAGE_LAYOUT_GENERAL,
				VkClearDepthStencilValue.calloc(stack).depth((float) value), range);
		}
	}

	// --- buffers ---------------------------------------------------------------------------------

	public void writeToBuffer(GpuBufferSlice slice, ByteBuffer data) {
		outsidePass();
		VulkanBuffer buffer = (VulkanBuffer) slice.buffer();
		int bytes = data.remaining();
		if (buffer.isClosed()) throw new IllegalStateException("Buffer already closed");
		if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) throw new IllegalStateException("Buffer needs USAGE_COPY_DST to be a destination for a copy");
		if (bytes > slice.length()) {
			throw new IllegalArgumentException("Cannot write more data than the slice allows (attempting to write " + bytes + " bytes into a slice of length " + slice.length() + ")");
		}
		if (bytes == 0) return;
		MemoryUtil.memCopy(MemoryUtil.memAddress(data), gpu.stage(bytes), bytes);
		long staged = gpu.stagedBuffer, from = gpu.stagedOffset;
		VkGpu.copyBuffer(gpu.write(buffer), staged, from, buffer.own(), slice.offset(), bytes);
	}

	public GpuBuffer.MappedView mapBuffer(GpuBufferSlice slice, boolean read, boolean write) {
		return ((VulkanBuffer) slice.buffer()).map(slice.offset(), slice.length());
	}

	public void copyToBuffer(GpuBufferSlice source, GpuBufferSlice target) {
		outsidePass();
		VulkanBuffer from = (VulkanBuffer) source.buffer(), to = (VulkanBuffer) target.buffer();
		VkGpu.copyBuffer(gpu.transfer(from, to), from.own(), source.offset(), to.own(), target.offset(), source.length());
	}

	// --- textures --------------------------------------------------------------------------------

	public void writeToTexture(GpuTexture texture, NativeImage image, int level, int layer, int x, int y, int width, int height, int sourceX, int sourceY) {
		int components = image.format().components();
		long address = image.getPointer() + ((long) sourceY * image.getWidth() + sourceX) * components;
		upload((VulkanTexture) texture, address, (long) image.getWidth() * components, components, level, layer, x, y, width, height);
	}

	public void writeToTexture(GpuTexture texture, ByteBuffer data, NativeImage.Format format, int level, int layer, int x, int y, int width, int height) {
		int components = format.components();
		upload((VulkanTexture) texture, MemoryUtil.memAddress(data), (long) width * components, components, level, layer, x, y, width, height);
	}

	private void upload(VulkanTexture texture, long source, long stride, int components, int level, int layer, int x, int y, int width, int height) {
		outsidePass();
		if (width <= 0 || height <= 0 || level >= texture.levels) return;
		int texel = texture.getFormat().pixelSize();
		long target = gpu.stage(width * height * texel);
		if (components == texel) {
			if (stride == (long) width * texel) MemoryUtil.memCopy(source, target, (long) width * height * texel);
			else for (int row = 0; row < height; row++) MemoryUtil.memCopy(source + row * stride, target + (long) row * width * texel, (long) width * texel);
		} else {
			convert(source, stride, components, target, texel, width, height);
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var region = region(texture, gpu.stagedOffset, level, (texture.usage() & GpuTexture.USAGE_CUBEMAP_COMPATIBLE) != 0 ? layer % 6 : 0, x, y, width, height, stack);
			vkCmdCopyBufferToImage(gpu.write(texture), gpu.stagedBuffer, texture.image, VK_IMAGE_LAYOUT_GENERAL, region);
		}
	}

	/** Missing colors are zero and missing alpha is one, as in OpenGL. */
	private static void convert(long source, long stride, int components, long target, int texel, int width, int height) {
		for (int row = 0; row < height; row++) {
			for (int column = 0; column < width; column++) {
				long from = source + row * stride + (long) column * components;
				for (int i = 0; i < texel; i++) {
					MemoryUtil.memPutByte(target++, i < components ? MemoryUtil.memGetByte(from + i) : i == 3 ? (byte) -1 : 0);
				}
			}
		}
	}

	private static VkBufferImageCopy.Buffer region(VulkanTexture texture, long offset, int level, int layer, int x, int y, int width, int height, MemoryStack stack) {
		var region = VkBufferImageCopy.calloc(1, stack);
		region.get(0).bufferOffset(offset).imageSubresource().set(texture.aspect, level, layer, 1);
		region.get(0).imageOffset().set(x, y, 0);
		region.get(0).imageExtent().set(width, height, 1);
		return region;
	}

	public void copyTextureToBuffer(GpuTexture source, GpuBuffer target, long offset, Runnable callback, int level) {
		copyTextureToBuffer(source, target, offset, callback, level, 0, 0, source.getWidth(level), source.getHeight(level));
	}

	public void copyTextureToBuffer(GpuTexture source, GpuBuffer target, long offset, Runnable callback, int level, int x, int y, int width, int height) {
		outsidePass();
		VulkanTexture texture = (VulkanTexture) source;
		VulkanBuffer buffer = (VulkanBuffer) target;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdCopyImageToBuffer(gpu.transfer(texture, buffer), texture.image, VK_IMAGE_LAYOUT_GENERAL, buffer.own(),
				region(texture, offset, level, 0, x, y, width, height, stack));
		}
		RenderSystem.queueFencedTask(callback);
	}

	public void copyTextureToTexture(GpuTexture source, GpuTexture target, int level, int targetX, int targetY, int sourceX, int sourceY, int width, int height) {
		outsidePass();
		VulkanTexture from = (VulkanTexture) source, to = (VulkanTexture) target;
		if (level >= Math.min(from.levels, to.levels)) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var region = VkImageCopy.calloc(1, stack);
			region.get(0).srcSubresource().set(from.aspect, level, 0, 1);
			region.get(0).dstSubresource().set(to.aspect, level, 0, 1);
			region.get(0).srcOffset().set(sourceX, sourceY, 0);
			region.get(0).dstOffset().set(targetX, targetY, 0);
			region.get(0).extent().set(width, height, 1);
			vkCmdCopyImage(gpu.transfer(from, to), from.image, VK_IMAGE_LAYOUT_GENERAL, to.image, VK_IMAGE_LAYOUT_GENERAL, region);
		}
	}

	public void presentTexture(GpuTextureView view) {
		outsidePass();
		presenter.blit((VulkanTexture) view.texture(), view.baseMipLevel());
	}

	// --- waiting and measuring -------------------------------------------------------------------

	public GpuFence createFence() {
		long value = gpu.nextValue();
		return new GpuFence() {
			@Override
			public void close() {}

			@Override
			public boolean awaitCompletion(long timeoutMs) {
				return gpu.awaitValue(value, timeoutMs > Long.MAX_VALUE / 1_000_000L ? -1L : timeoutMs * 1_000_000L);
			}
		};
	}

	public GpuQuery timerQueryBegin() {
		if (queryPool == 0L) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var pointer = stack.mallocLong(1);
				VkGpu.check(vkCreateQueryPool(gpu.device, VkQueryPoolCreateInfo.calloc(stack).sType$Default().queryType(VK_QUERY_TYPE_TIMESTAMP)
					.queryCount(QUERIES * 2), null, pointer), "create timer queries");
				queryPool = pointer.get(0);
			}
		}
		Timer timer = new Timer(nextQuery++ % QUERIES * 2);
		// Resetting is not allowed inside a pass, and nothing else in this submission needs it earlier.
		vkCmdResetQueryPool(gpu.early(), queryPool, timer.query, 2);
		vkCmdWriteTimestamp(gpu.commands(), VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, queryPool, timer.query);
		return timer;
	}

	public void timerQueryEnd(GpuQuery query) {
		Timer timer = (Timer) query;
		vkCmdWriteTimestamp(gpu.commands(), VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, queryPool, timer.query + 1);
		timer.value = gpu.nextValue();
	}

	private final class Timer implements GpuQuery {
		private final int query;
		private long value = Long.MAX_VALUE;

		Timer(int query) {
			this.query = query;
		}

		@Override
		public OptionalLong getValue() {
			if (value == Long.MAX_VALUE || !gpu.awaitValue(value, 0L)) return OptionalLong.empty();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var times = stack.mallocLong(2);
				if (vkGetQueryPoolResults(gpu.device, queryPool, query, 2, times, 8L, VK_QUERY_RESULT_64_BIT) != VK_SUCCESS) return OptionalLong.empty();
				return OptionalLong.of((long) ((times.get(1) - times.get(0)) * (double) gpu.timestampPeriod));
			}
		}

		@Override
		public void close() {}
	}
}
