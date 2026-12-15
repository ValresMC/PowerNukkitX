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
import org.powernukkitx.entity.EntityHumanType;
import org.powernukkitx.entity.data.warden.WardenWarningData;
import org.powernukkitx.inventory.HumanInventory;
import org.powernukkitx.item.Item;
import org.powernukkitx.level.Level;
import org.powernukkitx.level.Position;
import org.powernukkitx.math.BlockFace;
import org.powernukkitx.math.BlockVector3;
import org.powernukkitx.math.Vector3;
import org.powernukkitx.recipe.unlock.PlayerRecipeBook;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class PlayerMiningPredictionTest {
    private final BlockVector3 position = new BlockVector3(1, 0, 0);
    private Player player;
    private Server server;
    private Level level;
    private Block target;
    private Block air;

    @BeforeEach
    void setUp() {
        this.player = mock(Player.class);
        this.server = mock(Server.class, RETURNS_DEEP_STUBS);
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
        TestUtils.setField(Entity.class, this.player, "server", this.server);
        doReturn(20).when(this.server).getBaseTps();
        doReturn(true).when(this.player).isAlive();
        doReturn(true).when(this.player).canInteract(any(Vector3.class));
        doReturn(1).when(this.target).getFloorX();
        doReturn(this.level).when(this.target).getLevel();
        doReturn(this.position).when(this.target).asBlockVector3();
        doReturn(Position.fromObject(this.position.add(0.5, 0.5, 0.5), this.level)).when(this.target).add(0.5, 0.5, 0.5);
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
    void repeatedPredictionDoesNotExtendTheCorrectionDeadline() {
        preparePlayerTick();
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
        this.player.onUpdate(1);
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
        this.player.onUpdate(4);

        verify(this.level, never()).sendBlocks(any(Player[].class), any(Vector3[].class), any(Set.class), anyInt());

        this.player.onUpdate(5);
        assertCorrectionContains(this.target);
    }

    @Test
    void earlyPredictionWaitsForTheAuthoritativeBreak() {
        prepareTrackedBreak(0.25, true);
        this.player.blockBreakProgress = 0;
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);

        for (int tick = 1; tick < 5; tick++) {
            this.player.onUpdate(tick);
        }
        verify(this.level, never()).sendBlocks(any(Player[].class), any(Vector3[].class), any(Set.class), anyInt());

        doReturn(this.air).when(this.level).getBlock(any(Vector3.class), eq(false));
        this.player.onUpdate(5);

        assertCorrectionContains(this.air);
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
        preparePlayerTick();
        doCallRealMethod().when(this.player).onBlockBreakAbort(any(Vector3.class));
        this.player.onBlockBreakPrediction(this.position, BlockFace.UP);
        PlayerBlockActionData stop = new PlayerBlockActionData();
        stop.setPlayerActionType(PlayerActionType.STOP_DESTROY_BLOCK);
        this.player.onBlockBreakAction(stop);
        verify(this.player, never()).onBlockBreakAbort(any(Vector3.class));

        this.player.onUpdate(1);

        var order = inOrder(this.player);
        order.verify(this.player).onBlockBreakContinue(this.target, BlockFace.UP);
        order.verify(this.player).onBlockBreakAbort(eq(this.position.asVector3()));
        assertCorrectionContains(this.target);
    }

    @Test
    void heldMiningStartsTheLatestTargetFiveTicksAfterTheBreak() {
        prepareTrackedBreak(0.5, true);
        this.player.onUpdate(1);
        this.player.onBlockBreakAction(continueMiningAt(2));
        this.player.onBlockBreakAction(continueMiningAt(3));
        this.player.onUpdate(5);

        verify(this.player, never()).onBlockBreakStart(any(Vector3.class), any(BlockFace.class));

        this.player.onUpdate(6);

        verify(this.player).onBlockBreakStart(eq(new Vector3(3, 0, 0)), eq(BlockFace.UP));
    }

    @Test
    void releaseWithoutCoordinatesCancelsTheDeferredTargetBeforeItStarts() {
        prepareTrackedBreak(0.5, true);
        this.player.onUpdate(1);
        this.player.onBlockBreakAction(continueMiningAt(2));
        this.player.onUpdate(5);
        doReturn(this.target).when(this.level).getBlock(2, 0, 0, false);
        this.player.onBlockBreakPrediction(new BlockVector3(2, 0, 0), BlockFace.UP);
        verify(this.level, never()).sendBlocks(any(Player[].class), any(Vector3[].class), any(Set.class), anyInt());
        doAnswer(invocation -> {
            PlayerBlockActionData stop = new PlayerBlockActionData();
            stop.setPlayerActionType(PlayerActionType.STOP_DESTROY_BLOCK);
            this.player.onBlockBreakAction(stop);
            return null;
        }).when(this.player).drainInboundPackets();

        this.player.onUpdate(6);

        verify(this.player, never()).onBlockBreakStart(any(Vector3.class), any(BlockFace.class));
        assertCorrectionContains(this.target);
    }

    @Test
    void aNewClickStartsImmediatelyDuringTheHeldMiningDelay() {
        prepareTrackedBreak(0.5, true);
        this.player.onUpdate(1);
        PlayerBlockActionData start = continueMiningAt(2);
        start.setPlayerActionType(PlayerActionType.START_DESTROY_BLOCK);

        this.player.onBlockBreakAction(start);

        verify(this.player).onBlockBreakStart(eq(new Vector3(2, 0, 0)), eq(BlockFace.UP));
    }

    @Test
    void abandoningTheDeferredTargetAllowsAnImmediateRetarget() {
        prepareTrackedBreak(0.5, true);
        this.player.onUpdate(1);
        this.player.onBlockBreakAction(continueMiningAt(2));
        PlayerBlockActionData abort = continueMiningAt(2);
        abort.setPlayerActionType(PlayerActionType.ABORT_DESTROY_BLOCK);
        doCallRealMethod().when(this.player).onBlockBreakAbort(any(Vector3.class));

        this.player.onBlockBreakAction(abort);
        this.player.onBlockBreakAction(continueMiningAt(3));

        verify(this.player).onBlockBreakStart(eq(new Vector3(3, 0, 0)), eq(BlockFace.UP));
    }

    @Test
    void oneTickBreakDoesNotDelayTheNextTarget() {
        prepareTrackedBreak(0.05, true);
        this.player.blockBreakProgress = 0;
        this.player.onUpdate(1);

        this.player.onBlockBreakAction(continueMiningAt(2));

        verify(this.player).onBlockBreakStart(eq(new Vector3(2, 0, 0)), eq(BlockFace.UP));
    }

    @Test
    void rejectedBreakDoesNotDelayTheNextTarget() {
        prepareTrackedBreak(0.5, false);
        this.player.onUpdate(1);

        this.player.onBlockBreakAction(continueMiningAt(2));

        verify(this.player).onBlockBreakStart(eq(new Vector3(2, 0, 0)), eq(BlockFace.UP));
    }

    private void prepareTrackedBreak(double seconds, boolean accepted) {
        Item hand = preparePlayerTick();
        doReturn(50_000_000L).when(this.server).getNanosPerTick();
        doReturn(hand).when(hand).clone();
        doReturn(mock(PlayerFood.class)).when(this.player).getFoodData();
        doReturn(true).when(this.player).isOnGround();
        doReturn(true).when(this.player).isSurvival();
        doReturn(seconds).when(this.target).calculateBreakTime(hand);
        doReturn(accepted ? hand : null).when(this.level)
            .useBreakOn(any(Vector3.class), eq(BlockFace.UP), eq(hand), eq(this.player), eq(true), any(Player.CompletedMining.class));
        doCallRealMethod().when(this.player).onBlockBreakContinue(any(), any());
    }

    private Item preparePlayerTick() {
        HumanInventory inventory = mock(HumanInventory.class);
        Item hand = mock(Item.class);
        this.player.dummyBossBars = Map.of();
        TestUtils.setField(EntityHumanType.class, this.player, "inventory", inventory);
        TestUtils.setField(Player.class, this.player, "clientMovements", new ArrayDeque<>());
        TestUtils.setField(Player.class, this.player, "recipeBook", mock(PlayerRecipeBook.class));
        doReturn(inventory).when(this.player).getInventory();
        doReturn(hand).when(inventory).getItemInMainHand();
        doCallRealMethod().when(this.player).resetBlockBreak();
        doNothing().when(this.player).drainInboundPackets();
        return hand;
    }

    private static PlayerBlockActionData continueMiningAt(int x) {
        PlayerBlockActionData action = new PlayerBlockActionData();
        action.setPlayerActionType(PlayerActionType.CONTINUE_DESTROY_BLOCK);
        action.setBlockPosition(Vector3i.from(x, 0, 0));
        action.setFacing(1);
        return action;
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
