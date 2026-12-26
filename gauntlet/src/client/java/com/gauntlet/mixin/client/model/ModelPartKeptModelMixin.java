package com.gauntlet.mixin.client.model;

import com.gauntlet.render.model.SinglePartModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ModelPart.class)
abstract class ModelPartKeptModelMixin implements SinglePartModel.Holder {
	@Unique private Model.@Nullable Simple gauntlet$model;
	@Unique private @Nullable RenderType gauntlet$modelType;

	@Override
	public Model.Simple gauntlet$singlePartModel(RenderType type) {
		Model.Simple model = this.gauntlet$model;
		if (model == null || this.gauntlet$modelType != type) {
			this.gauntlet$model = model = SinglePartModel.create((ModelPart) (Object) this, type);
			this.gauntlet$modelType = type;
		}
		return model;
	}
}
