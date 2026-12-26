package com.gauntlet.mixin.client.fastwrite;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates repeated linear {@code Object2ObjectArrayMap} string scans ({@code Objects.equals})
 * inside {@code BufferBuilder.<init>} by caching the 7 standard immutable vertex element lookups
 * directly on {@link VertexFormat} using O(1) interned-reference identity checks.
 */
@Mixin(VertexFormat.class)
abstract class VertexFormatFastMixin {
	@Shadow @Final private Map<String, VertexFormatElement> elements;
	@Shadow @Final private int vertexSize;

	@Unique private VertexFormatElement gauntlet$pos;
	@Unique private VertexFormatElement gauntlet$color;
	@Unique private VertexFormatElement gauntlet$uv0;
	@Unique private VertexFormatElement gauntlet$uv1;
	@Unique private VertexFormatElement gauntlet$uv2;
	@Unique private VertexFormatElement gauntlet$uv3;
	@Unique private VertexFormatElement gauntlet$normal;
	@Unique private VertexFormatElement gauntlet$lineWidth;
	@Unique private int gauntlet$elementsHash;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$cacheStandardElements(CallbackInfo ci) {
		gauntlet$pos = elements.get("Position");
		gauntlet$color = elements.get("Color");
		gauntlet$uv0 = elements.get("UV0");
		gauntlet$uv1 = elements.get("UV1");
		gauntlet$uv2 = elements.get("UV2");
		gauntlet$uv3 = elements.get("UV3");
		gauntlet$normal = elements.get("Normal");
		gauntlet$lineWidth = elements.get("LineWidth");
		gauntlet$elementsHash = elements.hashCode();
	}

	@Inject(method = "equals(Ljava/lang/Object;)Z", at = @At("HEAD"), cancellable = true)
	private void gauntlet$fastEquals(Object other, CallbackInfoReturnable<Boolean> cir) {
		if (other == (Object) this) {
			cir.setReturnValue(true);
			return;
		}
		if (!(other instanceof VertexFormat)) {
			cir.setReturnValue(false);
			return;
		}
		VertexFormatFastMixin o = (VertexFormatFastMixin) other;
		if (this.vertexSize != o.vertexSize || this.gauntlet$elementsHash != o.gauntlet$elementsHash) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "contains(Ljava/lang/String;)Z", at = @At("HEAD"), cancellable = true)
	private void gauntlet$fastContains(String name, CallbackInfoReturnable<Boolean> cir) {
		if (name == "Position") { cir.setReturnValue(gauntlet$pos != null); return; }
		if (name == "Color") { cir.setReturnValue(gauntlet$color != null); return; }
		if (name == "UV0") { cir.setReturnValue(gauntlet$uv0 != null); return; }
		if (name == "UV1") { cir.setReturnValue(gauntlet$uv1 != null); return; }
		if (name == "UV2") { cir.setReturnValue(gauntlet$uv2 != null); return; }
		if (name == "UV3") { cir.setReturnValue(gauntlet$uv3 != null); return; }
		if (name == "Normal") { cir.setReturnValue(gauntlet$normal != null); return; }
		if (name == "LineWidth") { cir.setReturnValue(gauntlet$lineWidth != null); }
	}

	@Inject(method = "getElement(Ljava/lang/String;)Lcom/mojang/blaze3d/vertex/VertexFormatElement;", at = @At("HEAD"), cancellable = true)
	private void gauntlet$fastGetElement(String name, CallbackInfoReturnable<VertexFormatElement> cir) {
		if (name == "Position") { cir.setReturnValue(gauntlet$pos); return; }
		if (name == "Color") { cir.setReturnValue(gauntlet$color); return; }
		if (name == "UV0") { cir.setReturnValue(gauntlet$uv0); return; }
		if (name == "UV1") { cir.setReturnValue(gauntlet$uv1); return; }
		if (name == "UV2") { cir.setReturnValue(gauntlet$uv2); return; }
		if (name == "UV3") { cir.setReturnValue(gauntlet$uv3); return; }
		if (name == "Normal") { cir.setReturnValue(gauntlet$normal); return; }
		if (name == "LineWidth") { cir.setReturnValue(gauntlet$lineWidth); }
	}
}
