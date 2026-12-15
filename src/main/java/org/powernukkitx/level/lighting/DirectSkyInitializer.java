package org.powernukkitx.level.lighting;

import org.powernukkitx.level.format.Chunk;
import org.powernukkitx.level.format.ChunkSection;
import org.powernukkitx.level.format.IChunk;

import java.util.Arrays;

/**
 * Initializes direct sky light values for chunk columns before normal propagation runs.
 *
 * @author Curse
 */
public final class DirectSkyInitializer {
    private static final int MAX_LIGHT = 15;
    private DirectSkyInitializer() {}

    /**
     * Prepares the chunk.
     *
     * @param chunk value for this API
     */
    public static void prepare(Chunk chunk) {
        if (chunk == null || chunk.isLightingReady()) return;

        int minHeight = chunk.getDimensionData().getMinHeight();
        int maxHeight = chunk.getDimensionData().getMaxHeight();
        int minSectionY = chunk.getDimensionData().getMinSectionY();
        int maxSectionY = chunk.getDimensionData().getMaxSectionY();

        if (!chunk.isOverWorld()) {
            for (int sectionY = minSectionY; sectionY <= maxSectionY; sectionY++) {
                ChunkSection section = chunk.getSection(sectionY);
                if (section == null) {
                    continue;
                }
                section.setAllSkyLight((byte) 0);
            }
            return;
        }

        int[] skyStarts = new int[16 * 16];
        int minimumSkyStart = Integer.MAX_VALUE;
        int maximumSkyStart = Integer.MIN_VALUE;
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                int skyStart = chunk.getHeightMap(x, z);
                skyStarts[(z << 4) | x] = skyStart;
                if (skyStart < minimumSkyStart) {
                    minimumSkyStart = skyStart;
                }

                if (skyStart > maximumSkyStart) {
                    maximumSkyStart = skyStart;
                }
            }
        }

        byte[] skyLight = null;
        for (int sectionY = minSectionY; sectionY <= maxSectionY; sectionY++) {
            int sectionBaseY = sectionY << 4;
            int sectionMinY = Math.max(sectionBaseY, minHeight);
            int sectionMaxY = Math.min(sectionBaseY + 15, maxHeight);
            ChunkSection section = chunk.getSection(sectionY);

            if (sectionMaxY < minimumSkyStart) {
                if (section != null) section.setAllSkyLight((byte) 0);
                continue;
            }

            if (sectionMinY >= maximumSkyStart) {
                if (section != null) section.setAllSkyLight((byte) MAX_LIGHT);
                continue;
            }

            if (section == null) section = chunk.getOrCreateSectionForLighting(sectionY);
            if (section == null) continue;

            if (skyLight == null) {
                skyLight = new byte[ChunkSection.SIZE];
            } else {
                Arrays.fill(skyLight, (byte) 0);
            }
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    int skyStart = skyStarts[(z << 4) | x];
                    int firstY = Math.max(sectionMinY, skyStart);
                    if (firstY > sectionMaxY) continue;
                    int columnStart = IChunk.index(x, 0, z);
                    Arrays.fill(skyLight, columnStart + firstY - sectionBaseY,
                            columnStart + sectionMaxY - sectionBaseY + 1, (byte) MAX_LIGHT);
                }
            }
            section.lighting().replaceSkyLightFrom(skyLight);
        }
    }
}
