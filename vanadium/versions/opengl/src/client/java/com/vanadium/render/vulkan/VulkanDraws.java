package com.vanadium.render.vulkan;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.vanadium.render.terrain.DrawList;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.util.Arrays;

import static org.lwjgl.vulkan.VK12.*;

/**
 * Records draws. A pass that draws into the same images as the one before it goes on in the same place,
 * so the card does not have to finish and start over in between.
 */
final class VulkanDraws implements DrawList.Many {
	/** Descriptors one draw can need. */
	private static final int MAX_BINDINGS = 32;

	private final VkGpu gpu;
	private final VulkanPipelines pipelines;
	private final VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(MAX_BINDINGS);
	private final VkDescriptorBufferInfo.Buffer bufferInfos = VkDescriptorBufferInfo.calloc(MAX_BINDINGS);
	private final VkDescriptorImageInfo.Buffer imageInfos = VkDescriptorImageInfo.calloc(MAX_BINDINGS);
	private final java.nio.LongBuffer texelViews = MemoryUtil.memCallocLong(MAX_BINDINGS);
	private final java.nio.LongBuffer vertexBuffer = MemoryUtil.memCallocLong(1), vertexOffset = MemoryUtil.memCallocLong(1);
	/** Bound where the game left something out, which OpenGL lets pass. */
	private final VulkanTexture blank;
	private final VulkanTextureView blankView;
	private final VulkanSampler blankSampler;
	private final VulkanBuffer blankBuffer;

	// The images being drawn into, and whether the card is between begin and end.
	private @Nullable VulkanTexture color, depth;
	private int colorLevel, depthLevel, width, height;
	private boolean rendering, inPass, drawn, usesDepth;
	private VkCommandBuffer commands;

	// What the pass has set.
	private VulkanPipelines.@Nullable Compiled pipeline;
	private @Nullable VulkanBuffer vertices, indices;
	private int indexType;
	private int scissorX, scissorY, scissorWidth, scissorHeight;
	private boolean scissorDirty, texturesDirty;
	private VulkanBuffer[] buffers = new VulkanBuffer[64];
	private long[] offsets = new long[64], lengths = new long[64];
	private VulkanTextureView[] views = new VulkanTextureView[64];
	private VulkanSampler[] samplers = new VulkanSampler[64];
	private boolean[] dirty = new boolean[64];
	private boolean anyDirty;

	// What the card has.
	private long boundPipeline, boundVertices, boundVertexOffset, boundIndices, boundIndexOffset;
	private int boundIndexType;
	private VulkanPipelines.@Nullable Compiled boundLayout;

	VulkanDraws(VkGpu gpu, VulkanPipelines pipelines) {
		this.gpu = gpu;
		this.pipelines = pipelines;
		for (int i = 0; i < MAX_BINDINGS; i++) writes.get(i).sType$Default().descriptorCount(1);
		blank = new VulkanTexture(gpu, 5, "Vanadium blank", com.mojang.blaze3d.textures.TextureFormat.RGBA8, 1, 1, 1, 1);
		blankView = new VulkanTextureView(gpu, blank, 0, 1);
		blankSampler = new VulkanSampler(gpu, com.mojang.blaze3d.textures.AddressMode.REPEAT, com.mojang.blaze3d.textures.AddressMode.REPEAT,
			com.mojang.blaze3d.textures.FilterMode.NEAREST, com.mojang.blaze3d.textures.FilterMode.NEAREST, 1, java.util.OptionalDouble.empty());
		blankBuffer = new VulkanBuffer(gpu, 8 | 128 | 256, 65536L);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var white = VkClearColorValue.calloc(stack).float32(stack.floats(1f, 1f, 1f, 1f));
			var range = VkImageSubresourceRange.calloc(1, stack);
			range.get(0).set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
			vkCmdClearColorImage(gpu.transfer(blank, null), blank.image, VK_IMAGE_LAYOUT_GENERAL, white, range);
			vkCmdFillBuffer(gpu.transfer(blankBuffer, null), blankBuffer.handle, 0L, VK_WHOLE_SIZE, 0);
		}
	}

	boolean inPass() {
		return inPass;
	}

	// --- passes ----------------------------------------------------------------------------------

	/** {@code clearColor} and {@code clearDepth} are null for keeping what is there. */
	void openPass(VulkanTexture color, int colorLevel, @Nullable VulkanTexture depth, int depthLevel, @Nullable Integer clearColor, @Nullable Double clearDepth) {
		boolean same = rendering && color == this.color && colorLevel == this.colorLevel && (depth == null || depth == this.depth && depthLevel == this.depthLevel)
			&& commands == gpu.commands();
		if (!same || clearColor != null || clearDepth != null) {
			endRendering();
			this.color = color;
			this.colorLevel = colorLevel;
			this.depth = depth;
			this.depthLevel = depthLevel;
			width = color.getWidth(colorLevel);
			height = color.getHeight(colorLevel);
			begin(clearColor, clearDepth);
		}
		inPass = true;
		usesDepth = depth != null;
		pipeline = null;
		vertices = null;
		indices = null;
		Arrays.fill(buffers, null);
		Arrays.fill(views, null);
		Arrays.fill(samplers, null);
		Arrays.fill(dirty, true);
		anyDirty = texturesDirty = true;
		noScissor();
	}

	void closePass() {
		inPass = false;
	}

	private void begin(@Nullable Integer clearColor, @Nullable Double clearDepth) {
		commands = gpu.pass();
		color.used(gpu.nextValue());
		if (depth != null) depth.used(gpu.nextValue());
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var colors = VkRenderingAttachmentInfoKHR.calloc(1, stack);
			colors.get(0).sType$Default().imageView(color.target(colorLevel)).imageLayout(VK_IMAGE_LAYOUT_GENERAL)
				.loadOp(clearColor != null ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
			if (clearColor != null) color(colors.get(0).clearValue().color(), clearColor, stack);
			var info = VkRenderingInfoKHR.calloc(stack).sType$Default().layerCount(1).pColorAttachments(colors);
			info.renderArea().extent().set(width, height);
			if (depth != null) {
				var depths = VkRenderingAttachmentInfoKHR.calloc(stack).sType$Default().imageView(depth.target(depthLevel)).imageLayout(VK_IMAGE_LAYOUT_GENERAL)
					.loadOp(clearDepth != null ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
				if (clearDepth != null) depths.clearValue().depthStencil().depth(clearDepth.floatValue());
				info.pDepthAttachment(depths);
			}
			KHRDynamicRendering.vkCmdBeginRenderingKHR(commands, info);
			var viewport = VkViewport.calloc(1, stack);
			viewport.get(0).set(0f, 0f, width, height, 0f, 1f);
			vkCmdSetViewport(commands, 0, viewport);
		}
		rendering = true;
		drawn = false;
		gpu.openPass = this::endRendering;
		boundPipeline = boundVertices = boundIndices = 0L;
		boundLayout = null;
		scissorDirty = true;
	}

	static void color(VkClearColorValue value, int argb, MemoryStack stack) {
		value.float32(stack.floats((argb >> 16 & 255) / 255f, (argb >> 8 & 255) / 255f, (argb & 255) / 255f, (argb >>> 24) / 255f));
	}

	/** Clears depth inside the pass that is open, if it is the one that uses it. */
	boolean clearDepth(VulkanTexture target, double value) {
		if (!rendering || commands != gpu.commands() || depth != target || depthLevel != 0) return false;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var clears = VkClearAttachment.calloc(1, stack);
			clears.get(0).aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT);
			clears.get(0).clearValue().depthStencil().depth((float) value);
			var area = VkClearRect.calloc(1, stack).layerCount(1);
			area.rect().extent().set(width, height);
			vkCmdClearAttachments(commands, clears, area);
		}
		drawn = true;
		return true;
	}

	private void endRendering() {
		if (!rendering) return;
		rendering = false;
		gpu.openPass = null;
		KHRDynamicRendering.vkCmdEndRenderingKHR(commands);
	}

	/** Clears a part of both images. */
	void clearRegion(VulkanTexture color, int clearColor, VulkanTexture depth, double clearDepth, int x, int y, int width, int height) {
		openPass(color, 0, depth, 0, null, null);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			int left = Math.clamp(x, 0, this.width), top = Math.clamp(y, 0, this.height);
			int right = Math.clamp((long) x + width, left, this.width), bottom = Math.clamp((long) y + height, top, this.height);
			if (right > left && bottom > top) {
				var clears = VkClearAttachment.calloc(2, stack);
				clears.get(0).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
				color(clears.get(0).clearValue().color(), clearColor, stack);
				clears.get(1).aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT);
				clears.get(1).clearValue().depthStencil().depth((float) clearDepth);
				var area = VkClearRect.calloc(1, stack).layerCount(1);
				area.rect().offset().set(left, top);
				area.rect().extent().set(right - left, bottom - top);
				vkCmdClearAttachments(commands, clears, area);
				drawn = true;
			}
		}
		closePass();
	}

	// --- state -----------------------------------------------------------------------------------

	void pipeline(RenderPipeline wanted) {
		if (pipeline == null || pipeline.info != wanted) pipeline = pipelines.get(wanted);
	}

	void vertices(VulkanBuffer buffer) {
		vertices = buffer;
	}

	void indices(@Nullable VulkanBuffer buffer, VertexFormat.IndexType type) {
		indices = buffer;
		indexType = type == VertexFormat.IndexType.SHORT ? VK_INDEX_TYPE_UINT16 : VK_INDEX_TYPE_UINT32;
	}

	private void room(int id) {
		if (id < buffers.length) return;
		int size = Math.max(id + 1, buffers.length * 2);
		buffers = Arrays.copyOf(buffers, size);
		offsets = Arrays.copyOf(offsets, size);
		lengths = Arrays.copyOf(lengths, size);
		views = Arrays.copyOf(views, size);
		samplers = Arrays.copyOf(samplers, size);
		int old = dirty.length;
		dirty = Arrays.copyOf(dirty, size);
		Arrays.fill(dirty, old, size, true);
	}

	void uniform(int id, VulkanBuffer buffer, long offset, long length) {
		room(id);
		if (buffers[id] == buffer && offsets[id] == offset && lengths[id] == length) return;
		buffers[id] = buffer;
		offsets[id] = offset;
		lengths[id] = length;
		dirty[id] = anyDirty = true;
	}

	void texture(int id, @Nullable VulkanTextureView view, @Nullable VulkanSampler sampler) {
		room(id);
		if (views[id] == view && samplers[id] == sampler) return;
		views[id] = view;
		samplers[id] = sampler;
		dirty[id] = anyDirty = texturesDirty = true;
	}

	void scissor(int x, int y, int width, int height) {
		scissorX = x;
		scissorY = y;
		scissorWidth = width;
		scissorHeight = height;
		scissorDirty = true;
	}

	void noScissor() {
		scissor(0, 0, width, height);
	}

	// --- draws -----------------------------------------------------------------------------------

	void drawIndexed(int baseVertex, int firstIndex, int count, int instances) {
		if (indices == null || !prepare()) return;
		if (boundIndices != indices.handle || boundIndexOffset != indices.offset || boundIndexType != indexType) {
			boundIndices = indices.handle;
			boundIndexOffset = indices.offset;
			indices.used(gpu.nextValue());
			boundIndexType = indexType;
			vkCmdBindIndexBuffer(commands, indices.handle, indices.offset, indexType);
		}
		if (!DrawList.replace(this)) vkCmdDrawIndexed(commands, count, Math.max(1, instances), firstIndex, baseVertex, 0);
	}

	/** Draws that all begin at the first index. */
	@Override
	public void drawMany(long counts, long bases, int size) {
		if (!gpu.multiDraw) {
			for (int i = 0; i < size; i++) {
				vkCmdDrawIndexed(commands, MemoryUtil.memGetInt(counts + i * 4L), 1, 0, MemoryUtil.memGetInt(bases + i * 4L), 0);
			}
			return;
		}
		int stride = VkMultiDrawIndexedInfoEXT.SIZEOF;
		int most = Math.min(gpu.maxMultiDraw, 1024);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long list = stack.nmalloc(4, Math.min(most, size) * stride);
			for (int from = 0; from < size; from += most) {
				int amount = Math.min(most, size - from);
				for (int i = 0; i < amount; i++) {
					long at = list + (long) i * stride;
					MemoryUtil.memPutInt(at + VkMultiDrawIndexedInfoEXT.FIRSTINDEX, 0);
					MemoryUtil.memPutInt(at + VkMultiDrawIndexedInfoEXT.INDEXCOUNT, MemoryUtil.memGetInt(counts + (from + i) * 4L));
					MemoryUtil.memPutInt(at + VkMultiDrawIndexedInfoEXT.VERTEXOFFSET, MemoryUtil.memGetInt(bases + (from + i) * 4L));
				}
				EXTMultiDraw.nvkCmdDrawMultiIndexedEXT(commands, amount, list, 1, 0, stride, 0L);
			}
		}
	}

	void draw(int first, int count) {
		if (prepare()) vkCmdDraw(commands, count, 1, first, 0);
	}

	private boolean prepare() {
		var current = pipeline;
		if (current == null || !current.valid) return false;
		if (current.hasVertices && vertices == null) throw new IllegalStateException("Missing vertex buffer at slot 0");
		// Something else was recorded since, such as a wait for the card.
		if (!rendering || commands != gpu.commands()) begin(null, null);
		if (texturesDirty) {
			texturesDirty = false;
			if (readsTarget(current)) {
				boolean unused = !usesDepth && depth != null;
				if (unused) depth = null;
				if (drawn || unused) {
					endRendering();
					begin(null, null);
				}
			}
		}
		long handle = pipelines.handle(current, depth == null ? VulkanPipelines.Depth.NONE : usesDepth ? VulkanPipelines.Depth.USED : VulkanPipelines.Depth.IGNORED);
		if (handle != boundPipeline) {
			boundPipeline = handle;
			vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, handle);
			texturesDirty = false;
		}
		if (anyDirty || boundLayout != current) bind(current);
		if (current.hasVertices && (boundVertices != vertices.handle || boundVertexOffset != vertices.offset)) {
			boundVertices = vertices.handle;
			boundVertexOffset = vertices.offset;
			vertices.used(gpu.nextValue());
			vertexBuffer.put(0, boundVertices);
			vertexOffset.put(0, boundVertexOffset);
			vkCmdBindVertexBuffers(commands, 0, vertexBuffer, vertexOffset);
		}
		if (scissorDirty) {
			scissorDirty = false;
			int left = Math.clamp(scissorX, 0, width), top = Math.clamp(scissorY, 0, height);
			int right = Math.clamp((long) scissorX + scissorWidth, left, width), bottom = Math.clamp((long) scissorY + scissorHeight, top, height);
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var area = VkRect2D.calloc(1, stack);
				area.get(0).offset().set(left, top);
				area.get(0).extent().set(right - left, bottom - top);
				vkCmdSetScissor(commands, 0, area);
			}
		}
		drawn = true;
		return true;
	}

	private boolean readsTarget(VulkanPipelines.Compiled current) {
		for (int id : current.names) {
			VulkanTextureView view = id < views.length ? views[id] : null;
			if (view != null && (view.texture() == color || view.texture() == depth)) return true;
		}
		return false;
	}

	/** Tells the card what changed. Another pipeline forgets everything. */
	private void bind(VulkanPipelines.Compiled current) {
		boolean all = boundLayout != current;
		boundLayout = current;
		int count = 0;
		int[] names = current.names;
		for (int i = 0; i < names.length; i++) {
			int id = names[i];
			room(id);
			if (!all && !dirty[id]) continue;
			long write = writes.address(count);
			VkWriteDescriptorSet.ndstBinding(write, i);
			VkWriteDescriptorSet.ndescriptorType(write, VulkanPipelines.type(current.kinds[i]));
			switch (current.kinds[i]) {
				case BLOCK -> {
					VulkanBuffer buffer = buffers[id];
					if (buffer != null) buffer.used(gpu.nextValue());
					long info = bufferInfos.address(count);
					VkDescriptorBufferInfo.nbuffer(info, buffer == null ? blankBuffer.own() : buffer.own());
					VkDescriptorBufferInfo.noffset(info, buffer == null ? 0L : offsets[id]);
					VkDescriptorBufferInfo.nrange(info, buffer == null ? 16384L : Math.min(lengths[id], gpu.maxUniformRange & 0xFFFFFFFFL));
					MemoryUtil.memPutAddress(write + VkWriteDescriptorSet.PBUFFERINFO, info);
				}
				case TEXELS -> {
					VulkanBuffer buffer = buffers[id] == null ? blankBuffer : buffers[id];
					buffer.used(gpu.nextValue());
					texelViews.put(count, buffer.texels(current.texelFormats[i]));
					MemoryUtil.memPutAddress(write + VkWriteDescriptorSet.PTEXELBUFFERVIEW, MemoryUtil.memAddress(texelViews, count));
				}
				case SAMPLER -> {
					VulkanTextureView view = views[id];
					VulkanSampler sampler = samplers[id];
					if (view != null) ((VulkanTexture) view.texture()).used(gpu.nextValue());
					long info = imageInfos.address(count);
					VkDescriptorImageInfo.nimageView(info, view == null ? blankView.handle : view.handle);
					VkDescriptorImageInfo.nsampler(info, sampler == null ? blankSampler.handle : sampler.handle);
					VkDescriptorImageInfo.nimageLayout(info, VK_IMAGE_LAYOUT_GENERAL);
					MemoryUtil.memPutAddress(write + VkWriteDescriptorSet.PIMAGEINFO, info);
				}
			}
			dirty[id] = false;
			count++;
		}
		anyDirty = false;
		if (count > 0) {
			KHRPushDescriptor.nvkCmdPushDescriptorSetKHR(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, current.layout, 0, count, writes.address());
		}
	}
}
