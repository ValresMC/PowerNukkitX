package org.powernukkitx.network.process.handler;

import org.powernukkitx.Server;
import org.powernukkitx.network.process.PacketHandler;
import org.powernukkitx.network.process.PlayerSessionHolder;
import org.cloudburstmc.protocol.bedrock.packet.SetLocalPlayerAsInitializedPacket;

/**
 * @author Kaooot
 */
public class SetLocalPlayerAsInitializedHandler implements PacketHandler<SetLocalPlayerAsInitializedPacket> {
    @Override
    public void handle(SetLocalPlayerAsInitializedPacket packet, PlayerSessionHolder holder, Server server) {
        Runnable initialize = () -> {
            var player = holder.getPlayer();
            if (holder.isDisconnected() || player == null || !player.isOnline()) {
                return;
            }

            player.onPlayerLocallyInitialized();
            if (player.isOnline()) {
                player.scheduleUpdate();
            }
        };

        if (server.isPrimaryThread()) {
            initialize.run();
        } else {
            server.getScheduler().scheduleTask(initialize);
        }
    }
}
