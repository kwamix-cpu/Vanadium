package com.gauntlet.render.gui;

import com.mojang.blaze3d.systems.GpuDevice;
import net.minecraft.client.gui.render.TextureSetup;

/** Exposes GPU liveness and staging-pool fencing for retained static-frame GUI replay. */
public interface StagedVertexBufferRetainAccess {
	boolean gauntlet$hasLiveUploadedBuffer();
	void gauntlet$endStagingFrame();

	interface PoolEndFrame {
		void gauntlet$endFrame(GpuDevice device);
	}

	interface DrawAccess {
		TextureSetup gauntlet$textureSetup();
	}
}
