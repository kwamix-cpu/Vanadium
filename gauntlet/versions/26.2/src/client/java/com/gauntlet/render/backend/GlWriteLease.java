package com.gauntlet.render.backend;

import com.mojang.blaze3d.buffers.GpuBufferSlice;

/** Internal call sites own the view for exactly one try-with-resources scope and never expose it. */
public interface GlWriteLease {
	GpuBufferSlice.MappedView gauntlet$tryWrite(long offset, long length);

	/** Coherent mappings can reuse one stable view even as the written prefix changes. */
	default GpuBufferSlice.MappedView gauntlet$writePrefix(long used, long capacity) {
		return gauntlet$tryWrite(0, capacity);
	}

	static GpuBufferSlice.MappedView map(GpuBufferSlice slice, boolean read, boolean write) {
		if (write && !read && slice.buffer() instanceof GlWriteLease lease) {
			var view = lease.gauntlet$tryWrite(slice.offset(), slice.length());
			if (view != null) return view;
		}
		return slice.map(read, write);
	}
}
