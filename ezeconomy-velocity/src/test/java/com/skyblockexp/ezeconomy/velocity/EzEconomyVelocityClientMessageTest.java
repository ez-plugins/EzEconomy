package com.skyblockexp.ezeconomy.velocity;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

/** A modded client must not be able to speak to backends on the plugin's own channel. */
class EzEconomyVelocityClientMessageTest {

    @Test
    void messageFromAPlayer_isNotForwarded() {
        EzEconomyVelocity plugin = new EzEconomyVelocity(null, null);
        PluginMessageEvent event = new PluginMessageEvent(mock(Player.class), mock(ServerConnection.class),
                MinecraftChannelIdentifier.create("ezeconomy", "notify"), new byte[0]);

        plugin.onPluginMessage(event);

        assertFalse(event.getResult().isAllowed());
    }
}
