package com.vanadium.render.vulkan;

import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFWVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.lwjgl.vulkan.VK12.*;

/**
 * The graphics card as Vulkan sees it: the queue, its memory, and the commands of the current frame.
 *
 * <p>The game speaks in OpenGL's order, where every call sees what the calls before it did. Here that
 * order is kept by one command buffer and by barriers between the kinds of work. Images stay in the
 * general layout, so no draw has to know where an image was used before. Render thread only.
 */
final class VkGpu implements AutoCloseable {
	static final Logger LOGGER = LoggerFactory.getLogger("Vanadium/Vulkan");
	private static final int FRAMES_IN_FLIGHT = 2;
	private static final int STAGING = 8 << 20;
	private static final List<String> REQUIRED = List.of(KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME,
		KHRDynamicRendering.VK_KHR_DYNAMIC_RENDERING_EXTENSION_NAME, KHRPushDescriptor.VK_KHR_PUSH_DESCRIPTOR_EXTENSION_NAME);

	private enum Work { NONE, TRANSFER, PASS }

	/** One submission: what goes ahead of the frame, and the frame itself. */
	private static final class Batch {
		long pool;
		VkCommandBuffer early, main;
		boolean earlyUsed;
		long value;
	}

	private static final class Staging {
		long buffer, allocation, address;
		int size, used;
		long value;
	}

	private record Doomed(long value, Runnable destroy) {}

	final VkInstance instance;
	final long surface;
	final VkPhysicalDevice physical;
	final VkDevice device;
	final VkQueue queue;
	final int family;
	final long allocator;
	final String name, vendor, driver;
	final int maxTextureSize, uniformAlignment, maxUniformRange;
	final float maxAnisotropy, timestampPeriod;
	final boolean wireframe, logicOps, multiDraw;
	final int maxMultiDraw;
	final List<String> extensions = new ArrayList<>();
	private final long timeline;
	private final ArrayDeque<Batch> running = new ArrayDeque<>(), idle = new ArrayDeque<>();
	private final ArrayDeque<Staging> stagingRunning = new ArrayDeque<>(), stagingIdle = new ArrayDeque<>();
	private final ArrayDeque<Doomed> doomed = new ArrayDeque<>();
	private final long[] frames = new long[FRAMES_IN_FLIGHT];
	private int frame;
	private @Nullable Batch batch;
	private @Nullable Staging staging;
	/** The value the timeline gets once the commands recorded now are done. */
	private long next = 1L;
	private long completed;
	private Work last = Work.NONE;
	/** Written or read by the copies since the last barrier. */
	private final Set<VulkanResource> touched = new HashSet<>();
	/** Ends the pass that is still open, before anything that cannot be inside one. */
	@Nullable Runnable openPass;

	VkGpu(long window) throws VulkanUnavailable {
		if (!GLFWVulkan.glfwVulkanSupported()) throw new VulkanUnavailable("No Vulkan driver is installed");
		VkInstance createdInstance = null;
		VkDevice createdDevice = null;
		long createdSurface = 0L;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer needed = GLFWVulkan.glfwGetRequiredInstanceExtensions();
			if (needed == null) throw new VulkanUnavailable("The window system has no Vulkan surface");
			if (VK.getInstanceVersionSupported() < VK_API_VERSION_1_2) throw new VulkanUnavailable("The driver is older than Vulkan 1.2");
			var app = VkApplicationInfo.calloc(stack).sType$Default().apiVersion(VK_API_VERSION_1_2)
				.pApplicationName(stack.UTF8("Minecraft")).pEngineName(stack.UTF8("Vanadium"));
			var info = VkInstanceCreateInfo.calloc(stack).sType$Default().pApplicationInfo(app).ppEnabledExtensionNames(needed);
			if (Boolean.getBoolean("vanadium.vulkan.validate")) info.ppEnabledLayerNames(stack.pointers(stack.UTF8("VK_LAYER_KHRONOS_validation")));
			PointerBuffer pointer = stack.mallocPointer(1);
			check(vkCreateInstance(info, null, pointer), "create the Vulkan instance");
			createdInstance = instance = new VkInstance(pointer.get(0), info);
			LongBuffer handle = stack.mallocLong(1);
			check(GLFWVulkan.glfwCreateWindowSurface(instance, window, null, handle), "create the window surface");
			createdSurface = surface = handle.get(0);

			Choice choice = choose(stack);
			physical = choice.device;
			family = choice.family;
			var properties2 = VkPhysicalDeviceProperties2.calloc(stack).sType$Default();
			var driverInfo = VkPhysicalDeviceDriverProperties.calloc(stack).sType$Default();
			var multiInfo = VkPhysicalDeviceMultiDrawPropertiesEXT.calloc(stack).sType$Default();
			Set<String> available = extensions(physical, stack);
			boolean multi = available.contains(EXTMultiDraw.VK_EXT_MULTI_DRAW_EXTENSION_NAME);
			properties2.pNext(driverInfo.address());
			if (multi) driverInfo.pNext(multiInfo.address());
			vkGetPhysicalDeviceProperties2(physical, properties2);
			VkPhysicalDeviceProperties properties = properties2.properties();
			name = properties.deviceNameString();
			vendor = vendor(properties.vendorID());
			int api = properties.apiVersion();
			driver = VK_API_VERSION_MAJOR(api) + "." + VK_API_VERSION_MINOR(api) + "." + VK_API_VERSION_PATCH(api) + " " + driverInfo.driverInfoString();
			maxTextureSize = properties.limits().maxImageDimension2D();
			uniformAlignment = (int) Math.max(16L, properties.limits().minUniformBufferOffsetAlignment());
			maxUniformRange = properties.limits().maxUniformBufferRange();
			timestampPeriod = properties.limits().timestampPeriod();

			var multiFeature = VkPhysicalDeviceMultiDrawFeaturesEXT.calloc(stack).sType$Default();
			var found = VkPhysicalDeviceFeatures2.calloc(stack).sType$Default();
			if (multi) found.pNext(multiFeature.address());
			vkGetPhysicalDeviceFeatures2(physical, found);
			multiDraw = multi && multiFeature.multiDraw();
			maxMultiDraw = multiDraw ? Math.max(1, multiInfo.maxMultiDrawCount()) : 0;
			wireframe = found.features().fillModeNonSolid();
			logicOps = found.features().logicOp();
			maxAnisotropy = found.features().samplerAnisotropy() ? properties.limits().maxSamplerAnisotropy() : 1f;

			extensions.addAll(REQUIRED);
			if (multiDraw) extensions.add(EXTMultiDraw.VK_EXT_MULTI_DRAW_EXTENSION_NAME);
			if (available.contains("VK_KHR_portability_subset")) extensions.add("VK_KHR_portability_subset");
			PointerBuffer names = stack.mallocPointer(extensions.size());
			for (String extension : extensions) names.put(stack.UTF8(extension));
			names.flip();
			var enabled = VkPhysicalDeviceFeatures.calloc(stack).fillModeNonSolid(wireframe).logicOp(logicOps)
				.samplerAnisotropy(maxAnisotropy > 1f);
			var timelines = VkPhysicalDeviceTimelineSemaphoreFeatures.calloc(stack).sType$Default().timelineSemaphore(true);
			var rendering = VkPhysicalDeviceDynamicRenderingFeaturesKHR.calloc(stack).sType$Default().dynamicRendering(true)
				.pNext(timelines.address());
			var multiEnabled = VkPhysicalDeviceMultiDrawFeaturesEXT.calloc(stack).sType$Default().multiDraw(true).pNext(rendering.address());
			var queues = VkDeviceQueueCreateInfo.calloc(1, stack);
			queues.get(0).sType$Default().queueFamilyIndex(family).pQueuePriorities(stack.floats(1f));
			var create = VkDeviceCreateInfo.calloc(stack).sType$Default().pQueueCreateInfos(queues).pEnabledFeatures(enabled)
				.ppEnabledExtensionNames(names).pNext(multiDraw ? multiEnabled.address() : rendering.address());
			check(vkCreateDevice(physical, create, null, pointer), "open the graphics card");
			createdDevice = device = new VkDevice(pointer.get(0), physical, create);
			vkGetDeviceQueue(device, family, 0, pointer);
			queue = new VkQueue(pointer.get(0), device);

			var functions = VmaVulkanFunctions.calloc(stack).set(instance, device);
			var memory = VmaAllocatorCreateInfo.calloc(stack).instance(instance).physicalDevice(physical).device(device)
				.vulkanApiVersion(VK_API_VERSION_1_2).pVulkanFunctions(functions)
				.flags(Vma.VMA_ALLOCATOR_CREATE_EXTERNALLY_SYNCHRONIZED_BIT);
			check(Vma.vmaCreateAllocator(memory, pointer), "create the memory allocator");
			allocator = pointer.get(0);

			var type = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default().semaphoreType(VK_SEMAPHORE_TYPE_TIMELINE).initialValue(0L);
			check(vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(type.address()), null, handle), "create a semaphore");
			timeline = handle.get(0);
		} catch (Throwable t) {
			if (createdDevice != null) vkDestroyDevice(createdDevice, null);
			if (createdSurface != 0L) KHRSurface.vkDestroySurfaceKHR(createdInstance, createdSurface, null);
			if (createdInstance != null) vkDestroyInstance(createdInstance, null);
			if (t instanceof VulkanUnavailable unavailable) throw unavailable;
			throw new VulkanUnavailable(String.valueOf(t.getMessage()), t);
		}
	}

	// --- choosing a card -------------------------------------------------------------------------

	private record Choice(VkPhysicalDevice device, int family, int score) {}

	private Choice choose(MemoryStack stack) throws VulkanUnavailable {
		var count = stack.mallocInt(1);
		check(vkEnumeratePhysicalDevices(instance, count, null), "list the graphics cards");
		if (count.get(0) == 0) throw new VulkanUnavailable("No graphics card supports Vulkan");
		PointerBuffer devices = stack.mallocPointer(count.get(0));
		vkEnumeratePhysicalDevices(instance, count, devices);
		Choice best = null;
		StringBuilder refused = new StringBuilder();
		for (int i = 0; i < devices.limit(); i++) {
			try (MemoryStack inner = stack.push()) {
				var candidate = new VkPhysicalDevice(devices.get(i), instance);
				var properties = VkPhysicalDeviceProperties.calloc(inner);
				vkGetPhysicalDeviceProperties(candidate, properties);
				String problem = problem(candidate, properties, inner);
				int queues = problem == null ? family(candidate, inner) : -1;
				if (problem == null && queues < 0) problem = "cannot draw to this window";
				if (problem != null) {
					refused.append(refused.isEmpty() ? "" : "; ").append(properties.deviceNameString()).append(' ').append(problem);
					continue;
				}
				int score = switch (properties.deviceType()) {
					case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> 4;
					case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> 3;
					case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU -> 2;
					default -> 1;
				};
				if (best == null || score > best.score) best = new Choice(candidate, queues, score);
			}
		}
		if (best == null) throw new VulkanUnavailable(refused.toString());
		return best;
	}

	private static @Nullable String problem(VkPhysicalDevice candidate, VkPhysicalDeviceProperties properties, MemoryStack stack) {
		if (properties.apiVersion() < VK_API_VERSION_1_2) return "is older than Vulkan 1.2";
		Set<String> available = extensions(candidate, stack);
		for (String extension : REQUIRED) if (!available.contains(extension)) return "lacks " + extension;
		var timelines = VkPhysicalDeviceTimelineSemaphoreFeatures.calloc(stack).sType$Default();
		var rendering = VkPhysicalDeviceDynamicRenderingFeaturesKHR.calloc(stack).sType$Default().pNext(timelines.address());
		vkGetPhysicalDeviceFeatures2(candidate, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(rendering.address()));
		return timelines.timelineSemaphore() && rendering.dynamicRendering() ? null : "lacks a needed feature";
	}

	/** One queue family that both draws and presents. Every desktop card has it. */
	private int family(VkPhysicalDevice candidate, MemoryStack stack) {
		var count = stack.mallocInt(1);
		vkGetPhysicalDeviceQueueFamilyProperties(candidate, count, null);
		var families = VkQueueFamilyProperties.calloc(count.get(0), stack);
		vkGetPhysicalDeviceQueueFamilyProperties(candidate, count, families);
		var presents = stack.mallocInt(1);
		for (int i = 0; i < families.capacity(); i++) {
			if ((families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) == 0) continue;
			KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, surface, presents);
			if (presents.get(0) != 0) return i;
		}
		return -1;
	}

	private static Set<String> extensions(VkPhysicalDevice device, MemoryStack stack) {
		var count = stack.mallocInt(1);
		vkEnumerateDeviceExtensionProperties(device, (ByteBuffer) null, count, null);
		Set<String> names = new HashSet<>();
		try (var list = VkExtensionProperties.calloc(count.get(0))) {
			vkEnumerateDeviceExtensionProperties(device, (ByteBuffer) null, count, list);
			list.forEach(extension -> names.add(extension.extensionNameString()));
		}
		return names;
	}

	private static String vendor(int id) {
		return switch (id) {
			case 0x10DE -> "NVIDIA Corporation";
			case 0x1002 -> "AMD";
			case 0x8086 -> "Intel";
			case 0x10005 -> "Mesa";
			default -> "0x" + Integer.toHexString(id);
		};
	}

	static void check(int result, String what) {
		if (result < 0) throw new VulkanFailure(result, what);
	}

	// --- commands --------------------------------------------------------------------------------

	private Batch batch() {
		Batch current = batch;
		if (current != null) return current;
		current = idle.poll();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			if (current == null) {
				current = new Batch();
				LongBuffer pool = stack.mallocLong(1);
				check(vkCreateCommandPool(device, VkCommandPoolCreateInfo.calloc(stack).sType$Default().queueFamilyIndex(family)
					.flags(VK_COMMAND_POOL_CREATE_TRANSIENT_BIT), null, pool), "create a command pool");
				current.pool = pool.get(0);
				PointerBuffer buffers = stack.mallocPointer(2);
				check(vkAllocateCommandBuffers(device, VkCommandBufferAllocateInfo.calloc(stack).sType$Default().commandPool(current.pool)
					.level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(2), buffers), "create command buffers");
				current.early = new VkCommandBuffer(buffers.get(0), device);
				current.main = new VkCommandBuffer(buffers.get(1), device);
			} else {
				vkResetCommandPool(device, current.pool, 0);
			}
			var begin = VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
			check(vkBeginCommandBuffer(current.early, begin), "begin commands");
			check(vkBeginCommandBuffer(current.main, begin), "begin commands");
		}
		current.earlyUsed = false;
		batch = current;
		return current;
	}

	/** Commands that run ahead of all others of this submission: filling and preparing what is new. */
	VkCommandBuffer early() {
		Batch current = batch();
		current.earlyUsed = true;
		return current.early;
	}

	/** For writing to {@code target}: ahead of this submission if nothing in it has used the target yet. */
	VkCommandBuffer write(VulkanResource target) {
		if (target.used() == next) return transfer(target, null);
		VkCommandBuffer commands = early();
		if (target.filled() == next) barrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
		target.filled(next);
		return commands;
	}

	/** For a copy or a clear. Waits for whatever last used the same buffers and textures. */
	VkCommandBuffer transfer(VulkanResource first, @Nullable VulkanResource second) {
		endPass();
		first.used(next);
		if (second != null) second.used(next);
		VkCommandBuffer commands = batch().main;
		if (last != Work.TRANSFER) {
			if (last == Work.PASS) barrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
			last = Work.TRANSFER;
			touched.clear();
		} else if (touched.contains(first) || second != null && touched.contains(second)) {
			barrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
			touched.clear();
		}
		touched.add(first);
		if (second != null) touched.add(second);
		return commands;
	}

	/** For drawing. Waits for the copies and passes before it. */
	VkCommandBuffer pass() {
		VkCommandBuffer commands = batch().main;
		if (last != Work.NONE) barrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_GRAPHICS_BIT);
		last = Work.PASS;
		return commands;
	}

	/** The buffer that is being recorded, without any waiting. */
	VkCommandBuffer commands() {
		return batch().main;
	}

	private void endPass() {
		Runnable open = openPass;
		if (open != null) {
			openPass = null;
			open.run();
		}
	}

	static void barrier(VkCommandBuffer commands, int from, int to) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var memory = VkMemoryBarrier.calloc(1, stack);
			memory.get(0).sType$Default().srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT)
				.dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
			vkCmdPipelineBarrier(commands, from, to, 0, memory, null, null);
		}
	}

	/** Hands the recorded commands to the card. Both semaphores belong to showing a frame. */
	void submit(long waitFor, long signal) {
		endPass();
		Batch current = batch();
		if (current.earlyUsed) barrier(current.early, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
		// The processor may read what was copied for it.
		barrier(current.main, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_HOST_BIT);
		check(vkEndCommandBuffer(current.early), "end commands");
		check(vkEndCommandBuffer(current.main), "end commands");
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer signals = signal == 0L ? stack.longs(timeline) : stack.longs(timeline, signal);
			LongBuffer values = signal == 0L ? stack.longs(next) : stack.longs(next, 0L);
			var timelines = VkTimelineSemaphoreSubmitInfo.calloc(stack).sType$Default().pSignalSemaphoreValues(values);
			var info = VkSubmitInfo.calloc(stack).sType$Default().pSignalSemaphores(signals)
				.pCommandBuffers(current.earlyUsed ? stack.pointers(current.early, current.main) : stack.pointers(current.main));
			if (waitFor != 0L) {
				info.waitSemaphoreCount(1).pWaitSemaphores(stack.longs(waitFor)).pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_TRANSFER_BIT));
				timelines.waitSemaphoreValueCount(1).pWaitSemaphoreValues(stack.longs(0L));
			}
			info.pNext(timelines.address());
			check(vkQueueSubmit(queue, info, VK_NULL_HANDLE), "submit commands");
		}
		current.value = next;
		running.add(current);
		batch = null;
		if (staging != null) {
			staging.value = next;
			stagingRunning.add(staging);
			staging = null;
		}
		next++;
		last = Work.NONE;
		touched.clear();
		collect();
	}

	/** Ends a frame, and waits when the card is too far behind. */
	void endFrame() {
		frames[frame] = next - 1L;
		frame = (frame + 1) % FRAMES_IN_FLIGHT;
		awaitValue(frames[frame], -1L);
		collect();
	}

	long nextValue() {
		return next;
	}

	/** Whether the card is done with everything up to {@code value}. Waits up to this long; below zero, for good. */
	boolean awaitValue(long value, long timeoutNanos) {
		if (completed >= value) return true;
		if (value >= next) {
			if (timeoutNanos == 0L) return false;
			submit(0L, 0L);
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			if (timeoutNanos == 0L) {
				LongBuffer now = stack.mallocLong(1);
				check(vkGetSemaphoreCounterValue(device, timeline, now), "read the timeline");
				completed = now.get(0);
				return completed >= value;
			}
			var info = VkSemaphoreWaitInfo.calloc(stack).sType$Default().semaphoreCount(1).pSemaphores(stack.longs(timeline)).pValues(stack.longs(value));
			int result = vkWaitSemaphores(device, info, timeoutNanos);
			check(result, "wait for the graphics card");
			if (result == VK_TIMEOUT) return false;
			completed = Math.max(completed, value);
			return true;
		}
	}

	private void collect() {
		awaitValue(next - 1L, 0L);
		while (!running.isEmpty() && running.peek().value <= completed) idle.add(running.poll());
		while (!stagingRunning.isEmpty() && stagingRunning.peek().value <= completed) {
			Staging done = stagingRunning.poll();
			done.used = 0;
			if (done.size == STAGING && stagingIdle.size() < 8) stagingIdle.add(done);
			else Vma.vmaDestroyBuffer(allocator, done.buffer, done.allocation);
		}
		while (!doomed.isEmpty() && doomed.peek().value <= completed) doomed.poll().destroy.run();
	}

	/** Runs once no command that was recorded until now can still use it. */
	void later(Runnable destroy) {
		doomed.add(new Doomed(next, destroy));
	}

	void idle() {
		if (batch != null) submit(0L, 0L);
		vkDeviceWaitIdle(device);
		collect();
	}

	// --- memory ----------------------------------------------------------------------------------

	/** Where the last {@link #stage} put its bytes. */
	long stagedBuffer;
	long stagedOffset;

	/** Memory to write {@code bytes} to, for a copy recorded in this submission. */
	long stage(int bytes) {
		Staging current = staging;
		int start = current == null ? 0 : current.used + 15 & ~15;
		if (current == null || start + (long) bytes > current.size) {
			if (current != null) {
				current.value = next;
				stagingRunning.add(current);
			}
			current = bytes <= STAGING ? stagingIdle.poll() : null;
			if (current == null) {
				current = new Staging();
				current.size = Math.max(STAGING, bytes);
				try (MemoryStack stack = MemoryStack.stackPush()) {
					var info = VmaAllocationInfo.calloc(stack);
					long[] made = buffer(current.size, VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT, true, false, info, stack);
					current.buffer = made[0];
					current.allocation = made[1];
					current.address = info.pMappedData();
				}
			}
			staging = current;
			start = 0;
		}
		current.used = start + bytes;
		stagedBuffer = current.buffer;
		stagedOffset = start;
		return current.address + start;
	}

	/** A buffer and its memory. Mapped memory keeps its address for as long as it lives. */
	long[] buffer(long size, int usage, boolean mapped, boolean read, @Nullable VmaAllocationInfo result, MemoryStack stack) {
		var info = VkBufferCreateInfo.calloc(stack).sType$Default().size(Math.max(4L, size)).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE);
		var memory = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO);
		if (mapped) {
			memory.flags(Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT | (read ? Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT
				: Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT)).requiredFlags(VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
		}
		LongBuffer handle = stack.mallocLong(1);
		PointerBuffer allocation = stack.mallocPointer(1);
		check(Vma.vmaCreateBuffer(allocator, info, memory, handle, allocation, result), "allocate a buffer of " + size + " bytes");
		return new long[] {handle.get(0), allocation.get(0)};
	}

	/** Fills a buffer nothing has used yet, even while a pass is open. */
	void fill(long buffer, ByteBuffer data) {
		int bytes = data.remaining();
		if (bytes == 0) return;
		MemoryUtil.memCopy(MemoryUtil.memAddress(data), stage(bytes), bytes);
		copyBuffer(early(), stagedBuffer, stagedOffset, buffer, 0L, bytes);
	}

	static void copyBuffer(VkCommandBuffer commands, long from, long fromOffset, long to, long toOffset, long bytes) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var region = VkBufferCopy.calloc(1, stack);
			region.get(0).srcOffset(fromOffset).dstOffset(toOffset).size(bytes);
			vkCmdCopyBuffer(commands, from, to, region);
		}
	}

	@Override
	public void close() {
		idle();
		for (Batch each : idle) vkDestroyCommandPool(device, each.pool, null);
		for (Staging each : stagingIdle) Vma.vmaDestroyBuffer(allocator, each.buffer, each.allocation);
		idle.clear();
		stagingIdle.clear();
		// The game may still close buffers after this, so the card itself goes with the process.
	}

	/** Gives everything back, after a look at what the card can do. */
	void dispose() {
		close();
		Vma.vmaDestroyAllocator(allocator);
		vkDestroySemaphore(device, timeline, null);
		vkDestroyDevice(device, null);
		KHRSurface.vkDestroySurfaceKHR(instance, surface, null);
		vkDestroyInstance(instance, null);
	}
}
