package com.vanadium.mixin.client.ui;

import com.vanadium.ui.VanadiumSettingsScreen;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Set;

/** Keep the normal GUI blur boundary and target pool. Other screens use their own effect. */
@Mixin(GameRenderer.class)
abstract class VideoSettingsBlurMixin {
	@Unique private static final Identifier VANADIUM_BLUR = Identifier.fromNamespaceAndPath("vanadium", "video_settings");
	@Unique private static final Identifier VANADIUM_BLUR_ASSET = Identifier.fromNamespaceAndPath("vanadium", "post_effect/video_settings.json");

	@WrapOperation(method = "processBlurEffect", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/ShaderManager;getPostChain(Lnet/minecraft/resources/Identifier;Ljava/util/Set;)Lnet/minecraft/client/renderer/PostChain;"))
	private PostChain vanadium$videoBlur(ShaderManager shaders, Identifier id, Set<Identifier> targets, Operation<PostChain> original) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui.screen() instanceof VanadiumSettingsScreen
			&& mc.getResourceManager().getResource(VANADIUM_BLUR_ASSET).isPresent()) {
			PostChain blur = shaders.getPostChain(VANADIUM_BLUR, targets);
			if (blur != null) return blur;
		}
		return original.call(shaders, id, targets);
	}
}
