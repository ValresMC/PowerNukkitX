package org.powernukkitx.level.lighting;

import org.junit.jupiter.api.Test;
import org.powernukkitx.level.DimensionEnum;
import org.powernukkitx.level.format.Chunk;
import org.powernukkitx.level.format.ChunkSection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DirectSkyInitializerTest {
    @Test
    void replacesMixedColumnsInANegativeSection() {
        Chunk chunk = mock(Chunk.class);
        ChunkSection section = new ChunkSection((byte) -2);
        section.setAllSkyLight((byte) 15);
        when(chunk.getDimensionData()).thenReturn(DimensionEnum.OVERWORLD.getDimensionData());
        when(chunk.isOverWorld()).thenReturn(true);
        when(chunk.getSection(-2)).thenReturn(section);
        when(chunk.getHeightMap(anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0);
            int z = call.getArgument(1);
            return -32 + x + z / 4;
        });

        DirectSkyInitializer.prepare(chunk);

        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < 16; y++) {
                    assertEquals(y >= x + z / 4 ? 15 : 0, section.getBlockSkyLight(x, y, z));
                }
            }
        }
    }
}
