package com.vanadium.render.gui;

import com.mojang.blaze3d.systems.GpuDevice;
import net.minecraft.client.gui.render.TextureSetup;

/** Exposes GPU liveness and staging-pool fencing for retained static-frame GUI replay. */
public interface StagedVertexBufferRetainAccess {
	boolean vanadium$hasLiveUploadedBuffer();
	void vanadium$endStagingFrame();

	interface PoolEndFrame {
		void vanadium$endFrame(GpuDevice device);
	}

	interface DrawAccess {
		TextureSetup vanadium$textureSetup();
	}
}
