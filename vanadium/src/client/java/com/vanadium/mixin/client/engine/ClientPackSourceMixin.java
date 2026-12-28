package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.resources.ClientPackSource;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.VanillaPackResourcesBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Exposes Vanadium's bundled client assets (translations, settings blur post-effect, custom fonts,
 * and shaders) through the built-in pack when Fabric API's resource loader is not installed.
 *
 * <p>Stands down completely whenever {@code fabric-resource-loader-v0} or
 * {@code fabric-resource-loader-v1} is present so Fabric's mod resource pack handles asset mounting
 * normally without duplication.
 */
@Mixin(ClientPackSource.class)
abstract class ClientPackSourceMixin {
	@Unique
	private static boolean vanadium$loggedStandaloneMount;

	@WrapOperation(
		method = "createVanillaPackSource",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/packs/VanillaPackResourcesBuilder;build(Lnet/minecraft/server/packs/PackLocationInfo;)Lnet/minecraft/server/packs/VanillaPackResources;"
		)
	)
	private static VanillaPackResources vanadium$mountBundledAssetsWhenStandalone(
		VanillaPackResourcesBuilder builder,
		PackLocationInfo info,
		Operation<VanillaPackResources> original
	) {
		try {
			FabricLoader loader = FabricLoader.getInstance();
			if (!loader.isModLoaded("fabric-resource-loader-v0") && !loader.isModLoaded("fabric-resource-loader-v1")) {
				loader.getModContainer("vanadium").ifPresent(mod -> {
					boolean exposed = false;
					String assetsDir = PackType.CLIENT_RESOURCES.getDirectory();
					for (Path root : mod.getRootPaths()) {
						Path assets = root.resolve(assetsDir);
						if (Files.isDirectory(assets)) {
							if (!exposed) {
								builder.exposeNamespace("vanadium");
								exposed = true;
							}
							builder.pushAssetPath(PackType.CLIENT_RESOURCES, assets);
						}
					}
					if (exposed && !vanadium$loggedStandaloneMount) {
						vanadium$loggedStandaloneMount = true;
						VanadiumCommon.LOGGER.info("Mounted bundled Vanadium client assets into built-in pack (Fabric Resource Loader not installed)");
					}
				});
			}
		} catch (Throwable t) {
			VanadiumCommon.LOGGER.debug("Standalone Vanadium client asset mount skipped: {}", t.toString());
		}
		return original.call(builder, info);
	}
}
