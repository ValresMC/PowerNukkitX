package org.powernukkitx.scheduler;

import org.junit.jupiter.api.Test;
import org.powernukkitx.block.Block;
import org.powernukkitx.block.BlockID;
import org.powernukkitx.block.BlockState;
import org.powernukkitx.level.Level;
import org.powernukkitx.level.format.IChunk;
import org.powernukkitx.level.generator.ChunkGenerationState;
import org.powernukkitx.math.Vector3;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BlockUpdateSchedulerTest {
    @Test
    void lavaKeepsTheEarliestTickAndCanScheduleItsNextFlow() {
        IChunk chunk = mock(IChunk.class);
        Level level = mock(Level.class);
        Block lava = mockBlock(BlockID.LAVA);
        Vector3 pos = new Vector3(8, 64, 8);
        BlockUpdateScheduler scheduler = new BlockUpdateScheduler(chunk, 0);
        when(chunk.getLevel()).thenReturn(level);
        when(chunk.getGenerationState()).thenReturn(ChunkGenerationState.COMPLETE);
        when(level.getPhysicalChunkIfLoaded(anyInt(), anyInt())).thenReturn(chunk);
        when(level.getBlock(8, 64, 8, 0)).thenReturn(lava);
        doAnswer(invocation -> {
            if (scheduler.getLastTick() == 30) {
                scheduler.add(lava, pos, 60, 0, true);
                scheduler.add(lava, pos, 61, 0, true);
            }
            return 0;
        }).when(lava).onUpdate(Level.BLOCK_UPDATE_SCHEDULED);

        scheduler.add(lava, pos, 31, 0, true);
        scheduler.add(lava, pos, 30, 0, true);
        scheduler.add(lava, pos, 32, 0, true);
        scheduler.tick(29);
        verify(lava, never()).onUpdate(Level.BLOCK_UPDATE_SCHEDULED);

        scheduler.tick(30);
        scheduler.tick(32);
        scheduler.tick(59);
        verify(lava).onUpdate(Level.BLOCK_UPDATE_SCHEDULED);

        scheduler.tick(60);
        scheduler.tick(61);
        verify(lava, times(2)).onUpdate(Level.BLOCK_UPDATE_SCHEDULED);
    }

    @Test
    void loadingDuplicateLavaTicksKeepsTheEarliestAndMarksTheQueueDirty() {
        IChunk chunk = mock(IChunk.class);
        BlockUpdateScheduler scheduler = new BlockUpdateScheduler(chunk, 100);
        Block lava = mockBlock(BlockID.FLOWING_LAVA);

        scheduler.addLoaded(lava, 8, 64, 8, 132, 0, true);
        assertFalse(scheduler.hasStorageChanges());
        scheduler.addLoaded(lava, 8, 64, 8, 130, 0, true);
        scheduler.addLoaded(lava, 8, 64, 8, 131, 0, true);

        List<Long> ticks = new ArrayList<>();
        scheduler.forEachPending((x, y, z, state, tick) -> ticks.add(tick));
        assertEquals(List.of(130L), ticks);
        assertTrue(scheduler.hasStorageChanges());
    }

    @Test
    void coalescingLeavesOtherBlocksAndSpecialLavaUpdatesInTheQueue() {
        BlockUpdateScheduler scheduler = new BlockUpdateScheduler(mock(IChunk.class), 0);
        Vector3 pos = new Vector3(8, 64, 8);
        Block lava = mockBlock(BlockID.LAVA);
        Block water = mockBlock(BlockID.WATER);

        scheduler.add(lava, pos, 30, 0, true);
        scheduler.add(lava, pos, 31, 0, true);
        scheduler.add(lava, pos, 31, 1, true);
        scheduler.add(lava, pos, 31, 0, false);
        scheduler.add(mockBlock(BlockID.FLOWING_LAVA), pos, 31, 0, true);
        scheduler.add(water, pos, 5, 0, true);
        scheduler.add(water, pos, 6, 0, true);

        assertEquals(6, scheduler.forEachPending((x, y, z, state, tick) -> { }));
    }

    private static Block mockBlock(String id) {
        Block block = mock(Block.class);
        BlockState state = mock(BlockState.class);
        when(block.getId()).thenReturn(id);
        when(block.getBlockState()).thenReturn(state);
        when(state.getIdentifier()).thenReturn(id);
        return block;
    }
}
