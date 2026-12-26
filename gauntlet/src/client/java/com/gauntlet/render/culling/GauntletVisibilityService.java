package com.gauntlet.render.culling;

import com.gauntlet.GauntletClient;
import com.gauntlet.GauntletCommon;
import com.gauntlet.api.GauntletVisibilityProvider;

public final class GauntletVisibilityService implements GauntletVisibilityProvider {
    private static final GauntletVisibilityService INSTANCE = new GauntletVisibilityService();
    private GauntletVisibilityService() { }
    public static void init() { GauntletClient.setVisibilityProvider(INSTANCE); }
    @Override public boolean isSectionVisible(int x, int y, int z) {
        return !(GauntletCommon.config().entityOcclusionCulling || GauntletCommon.config().blockEntityOcclusionCulling)
                || EntityOcclusionManager.sectionVisible(x, y, z);
    }
    @Override public boolean isBoxOccluded(double x0, double y0, double z0, double x1, double y1, double z1) {
        return (GauntletCommon.config().entityOcclusionCulling || GauntletCommon.config().blockEntityOcclusionCulling)
                && EntityOcclusionManager.boxOccluded(x0, y0, z0, x1, y1, z1);
    }
    @Override public long terrainRevisionStamp() { return EntityOcclusionManager.terrainStamp(); }
    @Override public int visibleSectionCount() { return EntityOcclusionManager.visibleSections(); }
    @Override public int occludedEntityCount() { return EntityOcclusionManager.occludedEntities(); }
    @Override public int occludedBlockEntityCount() { return EntityOcclusionManager.occludedBlockEntities(); }
}
