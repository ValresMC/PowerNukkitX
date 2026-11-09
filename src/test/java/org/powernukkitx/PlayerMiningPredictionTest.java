package org.powernukkitx;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType;
import org.cloudburstmc.protocol.bedrock.data.PlayerBlockActionData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.powernukkitx.block.Block;
import org.powernukkitx.block.BlockState;
import org.powernukkitx.entity.Entity;
import org.powernukkitx.entity.data.warden.WardenWarningData;
import org.powernukkitx.level.Level;
import org.powernukkitx.math.BlockFace;
import org.powernukkitx.math.BlockVector3;
import org.powernukkitx.math.Vector3;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class PlayerMiningPredictionTest {
    private final BlockVector3 position = new BlockVector3(1, 0, 0);
    private Player player;
    private Level level;
    private Block target;
    private Block air;

    @BeforeEach
    void setUp() {
        this.player = mock(Player.class);
        this.level = mock(Level.class);
        this.target = mock(Block.class);
        this.air = mock(Block.class);
        BlockState state = mock(BlockState.class);
        this.player.level = this.level;
        this.player.loggedIn = true;
        this.player.spawned = true;
        this.player.breakingBlock = this.target;
        this.player.breakingBlockFace = BlockFace.UP;
        this.player.blockBreakProgress = 0.99;
        TestUtils.setField(Player.class, this.player, "breakingBlockState", state);
        TestUtils.setField(Player.class, this.player, "wardenWarningData", new WardenWarningData());
        TestUtils.setField(Entity.class, this.player, "server", mock(Server.class, RETURNS_DEEP_STUBS));
        doReturn(true).when(this.player).isAlive();
        doReturn(true).when(this.player).canInteract(any(Vector3.class));
        doReturn(1).when(this.target).getFloorX();
        doReturn(this.level).when(this.target).getLevel();
        doReturn(this.position).when(this.target).asBlockVector3();
        doReturn(state).when(this.level).getBlockState(1, 0, 0, 0, false);
        doReturn(true).when(this.level).isChunkLoaded(0, 0);
        doReturn(this.target).when(this.level).getBlock(any(Vector3.class), eq(false));
        doReturn(this.air).when(this.level).getBlock(any(Vector3.class), eq(1), eq(false));
        doReturn(true).when(this.air).isAir();
        doCallRealMethod().when(this.player).onBlockBreakPrediction(any(BlockVector3.class), any(BlockFace.class));
        doCallRealMethod().when(this.player).onBlockBreakAction(any(PlayerBlockActionData.class));
        doCallRealMethod().when(this.player).onUpdate(anyInt());

        // End the update after inbound handling, before unrelated movement and entity logic.
        doAnswer(invocation -> {
            this.player.level = mock(Level.class);
            return null;
        }).when(this.player).drainInboundPackets();
    }

    @Test
    void idlePredictionsWaitForTheMiningTickWithoutAddingProgress() {
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);

        assertEquals(0.99, this.player.blockBreakProgress);
        verify(this.level, never()).sendBlocks(any(Player[].class), any(Vector3[].class), any(Set.class), anyInt());

        finishMiningOnNextTick();
        this.player.onUpdate(1);

        assertCorrectionContains(this.air);
        verify(this.player).onBlockBreakContinue(this.target, BlockFace.UP);
    }

    @Test
    void queuedPredictionSeesTheBlockAfterTheMiningTick() {
        finishMiningOnNextTick();
        doAnswer(invocation -> {
            this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
            this.player.level = mock(Level.class);
            return null;
        }).when(this.player).drainInboundPackets();

        this.player.onUpdate(1);

        assertCorrectionContains(this.air);
    }

    @Test
    void predictionStillAheadOfTheServerIsCorrectedOnTheNextTick() {
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);

        this.player.onUpdate(1);

        assertCorrectionContains(this.target);
    }

    @Test
    void nextTargetWaitsUntilThePredictedBlockHasHadItsTick() {
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
        PlayerBlockActionData next = new PlayerBlockActionData();
        next.setPlayerActionType(PlayerActionType.START_DESTROY_BLOCK);
        next.setBlockPosition(Vector3i.from(2, 0, 0));
        next.setFacing(1);
        this.player.onBlockBreakAction(next);
        verify(this.player, never()).onBlockBreakStart(any(Vector3.class), any(BlockFace.class));
        assertSame(this.target, this.player.breakingBlock);

        finishMiningOnNextTick();
        this.player.onUpdate(1);

        var order = inOrder(this.player);
        order.verify(this.player).onBlockBreakContinue(this.target, BlockFace.UP);
        order.verify(this.player).onBlockBreakStart(eq(new Vector3(2, 0, 0)), eq(BlockFace.UP));
        assertCorrectionContains(this.air);
    }

    @Test
    void releaseAfterPredictionWaitsUntilThePredictedBlockHasHadItsTick() {
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
        PlayerBlockActionData stop = new PlayerBlockActionData();
        stop.setPlayerActionType(PlayerActionType.STOP_DESTROY_BLOCK);
        stop.setBlockPosition(Vector3i.from(1, 0, 0));
        stop.setFacing(1);
        this.player.onBlockBreakAction(stop);
        verify(this.player, never()).onBlockBreakAbort(any(Vector3.class));

        finishMiningOnNextTick();
        this.player.onUpdate(1);

        var order = inOrder(this.player);
        order.verify(this.player).onBlockBreakContinue(this.target, BlockFace.UP);
        order.verify(this.player).onBlockBreakAbort(eq(this.position.asVector3()));
        assertCorrectionContains(this.air);
    }

    private void finishMiningOnNextTick() {
        doAnswer(invocation -> {
            this.player.breakingBlock = null;
            doReturn(this.air).when(this.level).getBlock(any(Vector3.class), eq(false));
            return null;
        }).when(this.player).onBlockBreakContinue(this.target, BlockFace.UP);
    }

    private void assertCorrectionContains(Block expected) {
        ArgumentCaptor<Vector3[]> blocks = ArgumentCaptor.forClass(Vector3[].class);
        verify(this.level).sendBlocks(any(Player[].class), blocks.capture(), any(Set.class), eq(0));
        assertSame(expected, blocks.getValue()[0]);
    }
}
