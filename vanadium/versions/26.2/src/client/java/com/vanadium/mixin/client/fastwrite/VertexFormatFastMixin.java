package com.vanadium.mixin.client.fastwrite;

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

	@Unique private VertexFormatElement vanadium$pos;
	@Unique private VertexFormatElement vanadium$color;
	@Unique private VertexFormatElement vanadium$uv0;
	@Unique private VertexFormatElement vanadium$uv1;
	@Unique private VertexFormatElement vanadium$uv2;
	@Unique private VertexFormatElement vanadium$uv3;
	@Unique private VertexFormatElement vanadium$normal;
	@Unique private VertexFormatElement vanadium$lineWidth;
	@Unique private int vanadium$elementsHash;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$cacheStandardElements(CallbackInfo ci) {
		vanadium$pos = elements.get("Position");
		vanadium$color = elements.get("Color");
		vanadium$uv0 = elements.get("UV0");
		vanadium$uv1 = elements.get("UV1");
		vanadium$uv2 = elements.get("UV2");
		vanadium$uv3 = elements.get("UV3");
		vanadium$normal = elements.get("Normal");
		vanadium$lineWidth = elements.get("LineWidth");
		vanadium$elementsHash = elements.hashCode();
	}

	@Inject(method = "equals(Ljava/lang/Object;)Z", at = @At("HEAD"), cancellable = true)
	private void vanadium$fastEquals(Object other, CallbackInfoReturnable<Boolean> cir) {
		if (other == (Object) this) {
			cir.setReturnValue(true);
			return;
		}
		if (!(other instanceof VertexFormat)) {
			cir.setReturnValue(false);
			return;
		}
		VertexFormatFastMixin o = (VertexFormatFastMixin) other;
		if (this.vertexSize != o.vertexSize || this.vanadium$elementsHash != o.vanadium$elementsHash) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "contains(Ljava/lang/String;)Z", at = @At("HEAD"), cancellable = true)
	private void vanadium$fastContains(String name, CallbackInfoReturnable<Boolean> cir) {
		if (name == "Position") { cir.setReturnValue(vanadium$pos != null); return; }
		if (name == "Color") { cir.setReturnValue(vanadium$color != null); return; }
		if (name == "UV0") { cir.setReturnValue(vanadium$uv0 != null); return; }
		if (name == "UV1") { cir.setReturnValue(vanadium$uv1 != null); return; }
		if (name == "UV2") { cir.setReturnValue(vanadium$uv2 != null); return; }
		if (name == "UV3") { cir.setReturnValue(vanadium$uv3 != null); return; }
		if (name == "Normal") { cir.setReturnValue(vanadium$normal != null); return; }
		if (name == "LineWidth") { cir.setReturnValue(vanadium$lineWidth != null); }
	}

	@Inject(method = "getElement(Ljava/lang/String;)Lcom/mojang/blaze3d/vertex/VertexFormatElement;", at = @At("HEAD"), cancellable = true)
	private void vanadium$fastGetElement(String name, CallbackInfoReturnable<VertexFormatElement> cir) {
		if (name == "Position") { cir.setReturnValue(vanadium$pos); return; }
		if (name == "Color") { cir.setReturnValue(vanadium$color); return; }
		if (name == "UV0") { cir.setReturnValue(vanadium$uv0); return; }
		if (name == "UV1") { cir.setReturnValue(vanadium$uv1); return; }
		if (name == "UV2") { cir.setReturnValue(vanadium$uv2); return; }
		if (name == "UV3") { cir.setReturnValue(vanadium$uv3); return; }
		if (name == "Normal") { cir.setReturnValue(vanadium$normal); return; }
		if (name == "LineWidth") { cir.setReturnValue(vanadium$lineWidth); }
	}
}
