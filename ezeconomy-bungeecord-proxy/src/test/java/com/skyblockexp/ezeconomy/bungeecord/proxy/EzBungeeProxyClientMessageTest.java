package com.skyblockexp.ezeconomy.bungeecord.proxy;

import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PluginMessageEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

/** A modded client must not be able to speak to backends on the plugin's own channels. */
class EzBungeeProxyClientMessageTest {

    private final EzBungeeProxyPlugin plugin = mock(EzBungeeProxyPlugin.class, CALLS_REAL_METHODS);

    @Test
    void notifyMessageFromAPlayer_isNotForwarded() {
        assertTrue(sentByPlayer("ezeconomy:notify").isCancelled());
    }

    @Test
    void lockMessageFromAPlayer_isNotForwarded() {
        assertTrue(sentByPlayer("ezeconomy:locks").isCancelled());
    }

    @Test
    void otherPluginsChannels_areLeftAlone() {
        assertFalse(sentByPlayer("other:channel").isCancelled());
    }

    private PluginMessageEvent sentByPlayer(String channel) {
        PluginMessageEvent event = new PluginMessageEvent(mock(ProxiedPlayer.class), mock(Server.class), channel, new byte[0]);
        plugin.onPluginMessage(event);
        return event;
    }
}
