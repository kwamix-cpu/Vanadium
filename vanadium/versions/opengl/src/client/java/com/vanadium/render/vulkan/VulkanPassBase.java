package com.vanadium.render.vulkan;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** One of the game's render passes. What it draws with is kept in {@link VulkanDraws}. */
abstract class VulkanPassBase {
	private final VulkanDraws draws;
	private boolean closed;

	VulkanPassBase(VulkanDraws draws) {
		this.draws = draws;
	}

	public void pushDebugGroup(Supplier<String> label) {}

	public void popDebugGroup() {}

	public void setPipeline(RenderPipeline pipeline) {
		draws.pipeline(pipeline);
	}

	public void bindTexture(String name, @Nullable GpuTextureView view, @Nullable GpuSampler sampler) {
		draws.texture(VulkanPipelines.Names.of(name), (VulkanTextureView) view, (VulkanSampler) sampler);
	}

	public void setUniform(String name, GpuBuffer value) {
		draws.uniform(VulkanPipelines.Names.of(name), (VulkanBuffer) value, 0L, value.size());
	}

	public void setUniform(String name, GpuBufferSlice value) {
		draws.uniform(VulkanPipelines.Names.of(name), (VulkanBuffer) value.buffer(), value.offset(), value.length());
	}

	public void enableScissor(int x, int y, int width, int height) {
		draws.scissor(x, y, width, height);
	}

	public void disableScissor() {
		draws.noScissor();
	}

	public void setVertexBuffer(int slot, GpuBuffer buffer) {
		if (slot != 0) throw new IllegalArgumentException("Vertex buffer slot is out of range: " + slot);
		draws.vertices((VulkanBuffer) buffer);
	}

	public void setIndexBuffer(@Nullable GpuBuffer buffer, VertexFormat.IndexType type) {
		draws.indices((VulkanBuffer) buffer, type);
	}

	public void drawIndexed(int baseVertex, int firstIndex, int indexCount, int instanceCount) {
		open();
		draws.drawIndexed(baseVertex, firstIndex, indexCount, instanceCount);
	}

	public void draw(int firstVertex, int vertexCount) {
		open();
		draws.draw(firstVertex, vertexCount);
	}

	public <T> void drawMultipleIndexed(Collection<RenderPass.Draw<T>> list, @Nullable GpuBuffer defaultIndices,
			VertexFormat.@Nullable IndexType defaultType, Collection<String> dynamicUniforms, T argument) {
		open();
		VertexFormat.IndexType fallback = defaultType == null ? VertexFormat.IndexType.SHORT : defaultType;
		RenderPass.UniformUploader uploader = this::setUniform;
		for (RenderPass.Draw<T> draw : list) {
			draws.indices((VulkanBuffer) (draw.indexBuffer() == null ? defaultIndices : draw.indexBuffer()), draw.indexType() == null ? fallback : draw.indexType());
			setVertexBuffer(draw.slot(), draw.vertexBuffer());
			BiConsumer<T, RenderPass.UniformUploader> uniforms = draw.uniformUploaderConsumer();
			if (uniforms != null) uniforms.accept(argument, uploader);
			draws.drawIndexed(PipelineState.baseVertex(draw), draw.firstIndex(), draw.indexCount(), 1);
		}
	}

	private void open() {
		if (closed) throw new IllegalStateException("Can't use a closed render pass");
	}

	public boolean isClosed() {
		return closed;
	}

	public void close() {
		if (closed) return;
		closed = true;
		draws.closePass();
	}
}
