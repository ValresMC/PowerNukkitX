package org.powernukkitx.block;

import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.powernukkitx.GameMockExtension;
import org.powernukkitx.level.Level;
import org.powernukkitx.math.Vector3;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.powernukkitx.block.BlockID.*;
import static org.powernukkitx.block.property.CommonBlockProperties.GROWTH;

@ExtendWith(GameMockExtension.class)
class CropGrowthTest {

    @ParameterizedTest
    @ValueSource(strings = {WHEAT, BEETROOT, CARROTS, POTATOES, MELON_STEM, PUMPKIN_STEM, TORCHFLOWER_CROP, SWEET_BERRY_BUSH})
    void advancesGrowthInDarkness(String cropId) {
        Level level = mock(Level.class);
        when(level.getFullLight(any(Vector3.class))).thenReturn(0);
        Block crop = Block.get(cropId, level, 0, 64, 0).setPropertyValue(GROWTH, 0);

        runRandomUpdates(crop);

        verify(level, atLeastOnce()).setBlock(eq(crop), argThat(newState ->
                newState.getId().equals(cropId) && newState.getPropertyValue(GROWTH) == 1), anyBoolean(), anyBoolean());
    }

    @ParameterizedTest
    @CsvSource({
            MELON_STEM + ",7," + MELON_BLOCK,
            PUMPKIN_STEM + ",7," + PUMPKIN,
            TORCHFLOWER_CROP + ",1," + TORCHFLOWER
    })
    void producesMatureBlockInDarkness(String cropId, int growth, String matureBlockId) {
        Level level = mock(Level.class);
        when(level.getFullLight(any(Vector3.class))).thenReturn(0);
        when(level.getBlock(anyInt(), anyInt(), anyInt(), eq(0))).thenAnswer(invocation -> {
            int y = invocation.getArgument(1);
            return Block.get(y == 63 ? FARMLAND : AIR, level, invocation.getArgument(0), y, invocation.getArgument(2));
        });
        Block crop = Block.get(cropId, level, 0, 64, 0).setPropertyValue(GROWTH, growth);

        runRandomUpdates(crop);

        verify(level, atLeastOnce()).setBlock(any(Vector3.class), argThat(newState ->
                newState.getId().equals(matureBlockId)), anyBoolean(), anyBoolean());
    }

    private static void runRandomUpdates(Block crop) {
        // Repeated random ticks make missing every growth roll negligible.
        for (int tick = 0; tick < 128; tick++) {
            crop.onUpdate(Level.BLOCK_UPDATE_RANDOM);
        }
    }
}
