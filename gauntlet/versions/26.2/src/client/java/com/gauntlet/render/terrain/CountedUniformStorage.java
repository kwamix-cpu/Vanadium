package com.gauntlet.render.terrain;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.DynamicUniformStorage;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4fc;

public interface CountedUniformStorage {
	GpuBufferSlice gauntlet$writeTransform(Matrix4fc view, Vector4fc color, Vector3fc offset, Matrix4fc texture);

	GpuBufferSlice[] gauntlet$writeUniforms(DynamicUniformStorage.DynamicUniform[] uniforms, int count);
}
