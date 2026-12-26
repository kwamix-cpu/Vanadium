package com.vanadium.mixin.client.model;

import com.vanadium.render.model.SinglePartModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ModelPart.class)
abstract class ModelPartKeptModelMixin implements SinglePartModel.Holder {
	@Unique private Model.@Nullable Simple vanadium$model;
	@Unique private @Nullable RenderType vanadium$modelType;

	@Override
	public Model.Simple vanadium$singlePartModel(RenderType type) {
		Model.Simple model = this.vanadium$model;
		if (model == null || this.vanadium$modelType != type) {
			this.vanadium$model = model = SinglePartModel.create((ModelPart) (Object) this, type);
			this.vanadium$modelType = type;
		}
		return model;
	}
}
