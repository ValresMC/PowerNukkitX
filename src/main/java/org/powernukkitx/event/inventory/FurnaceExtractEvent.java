package org.powernukkitx.event.inventory;

import org.powernukkitx.Player;
import org.powernukkitx.event.HandlerList;
import org.powernukkitx.event.player.PlayerEvent;

public final class FurnaceExtractEvent extends PlayerEvent {
    private static final HandlerList handlers = new HandlerList();

    private final String itemId;
    private final int itemCount;

    public FurnaceExtractEvent(Player player, String itemId, int itemCount) {
        this.player = player;
        this.itemId = itemId;
        this.itemCount = itemCount;
    }

    public static HandlerList getHandlers() {
        return handlers;
    }

    public String getItemId() {
        return this.itemId;
    }

    public int getItemCount() {
        return this.itemCount;
    }
}
