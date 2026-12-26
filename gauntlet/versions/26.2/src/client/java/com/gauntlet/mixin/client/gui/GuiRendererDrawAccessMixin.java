package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.StagedVertexBufferRetainAccess;
import net.minecraft.client.gui.render.TextureSetup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.render.GuiRenderer$Draw")
public interface GuiRendererDrawAccessMixin extends StagedVertexBufferRetainAccess.DrawAccess {
	@Override
	@Accessor("textureSetup")
	TextureSetup gauntlet$textureSetup();
}
