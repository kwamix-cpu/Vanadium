package com.vanadium.render.vulkan;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.OptionalDouble;
import java.util.function.Supplier;

/** Vulkan behind the interface the game made for OpenGL. */
abstract class VulkanDeviceBase {
	final VkGpu gpu;
	private final VulkanPipelines pipelines;
	final VulkanPresenter presenter;
	final VulkanDraws draws;

	VulkanDeviceBase(VkGpu gpu, long window, ShaderSource source) {
		this.gpu = gpu;
		pipelines = new VulkanPipelines(gpu, source);
		presenter = new VulkanPresenter(gpu, window);
		draws = new VulkanDraws(gpu, pipelines);
		Vulkan.device = this;
		presenter.setVsync(Vulkan.vsync());
		VkGpu.LOGGER.info("Drawing with Vulkan on {} ({}){}", gpu.name, gpu.driver.strip(), gpu.multiDraw ? ", multi-draw" : "");
	}

	public GpuSampler createSampler(AddressMode u, AddressMode v, FilterMode min, FilterMode mag, int anisotropy, OptionalDouble maxLod) {
		return new VulkanSampler(gpu, u, v, min, mag, anisotropy, maxLod);
	}

	public GpuTexture createTexture(@Nullable Supplier<String> label, int usage, TextureFormat format, int width, int height, int layers, int levels) {
		return createTexture(label == null ? null : label.get(), usage, format, width, height, layers, levels);
	}

	public GpuTexture createTexture(@Nullable String label, int usage, TextureFormat format, int width, int height, int layers, int levels) {
		return new VulkanTexture(gpu, usage, label == null ? "texture" : label, format, width, height, layers, levels);
	}

	public GpuTextureView createTextureView(GpuTexture texture) {
		return createTextureView(texture, 0, texture.getMipLevels());
	}

	public GpuTextureView createTextureView(GpuTexture texture, int baseLevel, int levels) {
		return new VulkanTextureView(gpu, (VulkanTexture) texture, baseLevel, levels);
	}

	public GpuBuffer createBuffer(@Nullable Supplier<String> label, int usage, long size) {
		return new VulkanBuffer(gpu, usage, size);
	}

	public GpuBuffer createBuffer(@Nullable Supplier<String> label, int usage, ByteBuffer data) {
		VulkanBuffer buffer = new VulkanBuffer(gpu, usage, data.remaining());
		buffer.fill(data);
		return buffer;
	}

	public String getImplementationInformation() {
		return gpu.name + " Vulkan version " + gpu.driver + ", " + gpu.vendor;
	}

	public List<String> getLastDebugMessages() {
		return List.of();
	}

	public boolean isDebuggingEnabled() {
		return false;
	}

	public String getVendor() {
		return gpu.vendor;
	}

	public String getBackendName() {
		return "Vulkan";
	}

	public String getVersion() {
		return gpu.driver;
	}

	public String getRenderer() {
		return gpu.name;
	}

	public int getMaxTextureSize() {
		return gpu.maxTextureSize;
	}

	public int getUniformOffsetAlignment() {
		return gpu.uniformAlignment;
	}

	public CompiledRenderPipeline precompilePipeline(RenderPipeline pipeline, @Nullable ShaderSource source) {
		return pipelines.precompile(pipeline, source);
	}

	public void clearPipelineCache() {
		pipelines.clear();
	}

	public List<String> getEnabledExtensions() {
		return List.copyOf(gpu.extensions);
	}

	public int getMaxSupportedAnisotropy() {
		return (int) gpu.maxAnisotropy;
	}

	public void setVsync(boolean enabled) {
		presenter.setVsync(enabled);
	}

	public void presentFrame() {
		presenter.present();
	}

	/** The vertex shaders are changed instead, so every matrix stays as OpenGL needs it. */
	public boolean isZZeroToOne() {
		return false;
	}

	public void close() {
		presenter.close();
		pipelines.clear();
		gpu.close();
	}
}
