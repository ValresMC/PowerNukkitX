package org.powernukkitx.network.process;

import io.netty.channel.Channel;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.ScheduledFuture;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.packet.SetLocalPlayerAsInitializedPacket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.powernukkitx.config.category.network.RateLimitSettings;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlayerSessionHolderTest {
    private BedrockServerSession session;
    private BedrockPeer peer;
    private EventLoop eventLoop;
    private PlayerSessionHolder holder;

    @BeforeEach
    void setUp() {
        this.session = mock(BedrockServerSession.class);
        this.peer = mock(BedrockPeer.class);
        Channel channel = mock(Channel.class);
        this.eventLoop = mock(EventLoop.class);
        when(this.session.getPeer()).thenReturn(this.peer);
        when(this.session.isConnected()).thenReturn(true);
        when(this.peer.getChannel()).thenReturn(channel);
        when(channel.eventLoop()).thenReturn(this.eventLoop);
        this.holder = new PlayerSessionHolder(this.session, new RateLimitSettings());
    }

    @Test
    void closesAnIdleSessionAtTheDeadline() {
        final ArgumentCaptor<Runnable> action = ArgumentCaptor.forClass(Runnable.class);
        this.holder.startLoginDeadline(30);
        this.holder.setState(SessionState.LOGIN);

        verify(this.eventLoop).schedule(action.capture(), eq(30L), eq(TimeUnit.SECONDS));
        action.getValue().run();

        verify(this.session).close("Login timed out");
    }

    @Test
    void authenticationCancelsTheDeadline() {
        ScheduledFuture<?> deadline = mock(ScheduledFuture.class);
        doReturn(deadline).when(this.eventLoop).schedule(any(Runnable.class), eq(30L), eq(TimeUnit.SECONDS));
        final ArgumentCaptor<Runnable> action = ArgumentCaptor.forClass(Runnable.class);

        this.holder.startLoginDeadline(30);
        this.holder.setState(SessionState.AUTHENTICATING);

        verify(deadline).cancel(false);
        verify(this.eventLoop).schedule(action.capture(), eq(30L), eq(TimeUnit.SECONDS));
        action.getValue().run();
        verify(this.session, never()).close("Login timed out");
    }

    @Test
    void disconnectDropsTheBacklog() {
        this.holder.setState(SessionState.SPAWNING);
        this.holder.deferUntilSpawned(new SetLocalPlayerAsInitializedPacket());

        this.holder.discardSpawnBacklog();
        this.holder.setState(SessionState.CHUNKS);

        assertFalse(this.holder.shouldDeferUntilSpawned());
    }

    @Test
    void aFullBacklogClosesTheConnection() {
        this.holder.setState(SessionState.SPAWNING);
        for (int i = 0; i < PlayerSessionHolder.MAX_SPAWN_BACKLOG; i++) {
            this.holder.deferUntilSpawned(new SetLocalPlayerAsInitializedPacket());
        }
        verify(this.peer, never()).close("Too many packets while joining");

        this.holder.deferUntilSpawned(new SetLocalPlayerAsInitializedPacket());

        verify(this.peer).close("Too many packets while joining");
    }
}
