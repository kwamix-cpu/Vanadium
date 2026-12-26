package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiPatchSnapshot;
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
	@Unique private static final byte VANADIUM$FLAG_DURABILITY_VALID = 1;
	@Unique private static final byte VANADIUM$FLAG_DAMAGEABLE = 2;
	@Unique private static final byte VANADIUM$FLAG_DAMAGED = 4;
	@Unique private static final byte VANADIUM$FLAG_LODESTONE_VALID = 8;
	@Unique private static final byte VANADIUM$FLAG_HAS_LODESTONE = 16;

	@Shadow private Reference2ObjectMap<DataComponentType<?>, ?> patch;
	@Shadow private boolean copyOnWrite;
	@Shadow public abstract <T> @Nullable T get(DataComponentType<? extends T> type);

	@Unique private byte vanadium$fastFlags;
	@Unique private int vanadium$cachedMaxDamage;

	@Inject(method = "ensureMapOwnership", at = @At("HEAD"))
	private void vanadium$invalidateFastFlags(CallbackInfo ci) {
		this.vanadium$fastFlags = 0;
	}

	@Unique
	private byte vanadium$ensureDurabilityFlags() {
		byte flags = this.vanadium$fastFlags;
		if ((flags & VANADIUM$FLAG_DURABILITY_VALID) != 0) {
			return flags;
		}
		Integer maxObj = this.get(DataComponents.MAX_DAMAGE);
		int maxDmg = maxObj != null ? maxObj : 0;
		this.vanadium$cachedMaxDamage = maxDmg;
		byte computed = (byte) ((flags & (VANADIUM$FLAG_LODESTONE_VALID | VANADIUM$FLAG_HAS_LODESTONE))
			| VANADIUM$FLAG_DURABILITY_VALID);
		if (maxObj != null && this.get(DataComponents.UNBREAKABLE) == null) {
			Integer dmgObj = this.get(DataComponents.DAMAGE);
			if (dmgObj != null) {
				computed |= VANADIUM$FLAG_DAMAGEABLE;
				if (Math.clamp(dmgObj, 0, maxDmg) > 0) {
					computed |= VANADIUM$FLAG_DAMAGED;
				}
			}
		}
		this.vanadium$fastFlags = computed;
		return computed;
	}

	@Override
	public Object vanadium$patchToken() {
		return patch;
	}

	@Override
	public Object vanadium$armPatchToken() {
		copyOnWrite = true;
		return patch;
	}

	@Override
	public boolean vanadium$isDamageable() {
		return (vanadium$ensureDurabilityFlags() & VANADIUM$FLAG_DAMAGEABLE) != 0;
	}

	@Override
	public boolean vanadium$isDamaged() {
		return (vanadium$ensureDurabilityFlags() & VANADIUM$FLAG_DAMAGED) != 0;
	}

	@Override
	public int vanadium$getMaxDamage() {
		vanadium$ensureDurabilityFlags();
		return this.vanadium$cachedMaxDamage;
	}

	@Override
	public boolean vanadium$hasLodestoneTracker() {
		byte flags = this.vanadium$fastFlags;
		if ((flags & VANADIUM$FLAG_LODESTONE_VALID) != 0) {
			return (flags & VANADIUM$FLAG_HAS_LODESTONE) != 0;
		}
		boolean has = this.get(DataComponents.LODESTONE_TRACKER) != null;
		this.vanadium$fastFlags = (byte) (flags | VANADIUM$FLAG_LODESTONE_VALID | (has ? VANADIUM$FLAG_HAS_LODESTONE : 0));
		return has;
	}
}
