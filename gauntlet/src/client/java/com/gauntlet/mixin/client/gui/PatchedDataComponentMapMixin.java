package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.GuiPatchSnapshot;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.PatchedDataComponentMap;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PatchedDataComponentMap.class)
abstract class PatchedDataComponentMapMixin implements GuiPatchSnapshot {
	@Unique private static final byte GAUNTLET$FLAG_DURABILITY_VALID = 1;
	@Unique private static final byte GAUNTLET$FLAG_DAMAGEABLE = 2;
	@Unique private static final byte GAUNTLET$FLAG_DAMAGED = 4;
	@Unique private static final byte GAUNTLET$FLAG_LODESTONE_VALID = 8;
	@Unique private static final byte GAUNTLET$FLAG_HAS_LODESTONE = 16;

	@Shadow private Reference2ObjectMap<DataComponentType<?>, ?> patch;
	@Shadow private boolean copyOnWrite;
	@Shadow public abstract <T> @Nullable T get(DataComponentType<? extends T> type);

	@Unique private byte gauntlet$fastFlags;
	@Unique private int gauntlet$cachedMaxDamage;

	@Inject(method = "ensureMapOwnership", at = @At("HEAD"))
	private void gauntlet$invalidateFastFlags(CallbackInfo ci) {
		this.gauntlet$fastFlags = 0;
	}

	@Unique
	private byte gauntlet$ensureDurabilityFlags() {
		byte flags = this.gauntlet$fastFlags;
		if ((flags & GAUNTLET$FLAG_DURABILITY_VALID) != 0) {
			return flags;
		}
		Integer maxObj = this.get(DataComponents.MAX_DAMAGE);
		int maxDmg = maxObj != null ? maxObj : 0;
		this.gauntlet$cachedMaxDamage = maxDmg;
		byte computed = (byte) ((flags & (GAUNTLET$FLAG_LODESTONE_VALID | GAUNTLET$FLAG_HAS_LODESTONE))
			| GAUNTLET$FLAG_DURABILITY_VALID);
		if (maxObj != null && this.get(DataComponents.UNBREAKABLE) == null) {
			Integer dmgObj = this.get(DataComponents.DAMAGE);
			if (dmgObj != null) {
				computed |= GAUNTLET$FLAG_DAMAGEABLE;
				if (Math.clamp(dmgObj, 0, maxDmg) > 0) {
					computed |= GAUNTLET$FLAG_DAMAGED;
				}
			}
		}
		this.gauntlet$fastFlags = computed;
		return computed;
	}

	@Override
	public Object gauntlet$patchToken() {
		return patch;
	}

	@Override
	public Object gauntlet$armPatchToken() {
		copyOnWrite = true;
		return patch;
	}

	@Override
	public boolean gauntlet$isDamageable() {
		return (gauntlet$ensureDurabilityFlags() & GAUNTLET$FLAG_DAMAGEABLE) != 0;
	}

	@Override
	public boolean gauntlet$isDamaged() {
		return (gauntlet$ensureDurabilityFlags() & GAUNTLET$FLAG_DAMAGED) != 0;
	}

	@Override
	public int gauntlet$getMaxDamage() {
		gauntlet$ensureDurabilityFlags();
		return this.gauntlet$cachedMaxDamage;
	}

	@Override
	public boolean gauntlet$hasLodestoneTracker() {
		byte flags = this.gauntlet$fastFlags;
		if ((flags & GAUNTLET$FLAG_LODESTONE_VALID) != 0) {
			return (flags & GAUNTLET$FLAG_HAS_LODESTONE) != 0;
		}
		boolean has = this.get(DataComponents.LODESTONE_TRACKER) != null;
		this.gauntlet$fastFlags = (byte) (flags | GAUNTLET$FLAG_LODESTONE_VALID | (has ? GAUNTLET$FLAG_HAS_LODESTONE : 0));
		return has;
	}
}
