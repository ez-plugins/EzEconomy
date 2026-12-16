package com.skyblockexp.ezeconomy.service;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.storage.TransferResult;
import com.skyblockexp.ezeconomy.service.format.CurrencyFormatter;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class PaymentExecutorIntegrationTest {

    private org.mockbukkit.mockbukkit.ServerMock server;

    @BeforeEach
    void setup() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void execute_simpleTransfer_callsStorageTransfer() {
        EzEconomyPlugin plugin = mock(EzEconomyPlugin.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        StorageProvider storage = mock(StorageProvider.class);
        when(plugin.getStorageOrWarn()).thenReturn(storage);

        CurrencyFormatter fmt = mock(CurrencyFormatter.class);
        when(fmt.formatPriceForMessage(anyDouble(), anyString())).thenReturn("10$");
        when(plugin.getCurrencyFormatter()).thenReturn(fmt);
        when(plugin.getDefaultCurrency()).thenReturn("dollar");

        // No recipient currency preference
        var pref = mock(com.skyblockexp.ezeconomy.manager.CurrencyPreferenceManager.class);
        when(pref.getPreferredCurrency(any())).thenReturn(null);
        when(plugin.getCurrencyPreferenceManager()).thenReturn(pref);

        PlayerMock from = server.addPlayer("alice");
        PlayerMock to = server.addPlayer("bob");

        when(storage.transfer(from.getUniqueId(), to.getUniqueId(), "dollar", 10.0)).thenReturn(TransferResult.success(0.0, 10.0));

        boolean res = PaymentExecutor.execute(plugin, from, "bob", BigDecimal.valueOf(10), "dollar");
        assertTrue(res);
        verify(storage).transfer(from.getUniqueId(), to.getUniqueId(), "dollar", 10.0);
    }
}
