package com.skyblockexp.ezeconomy.core;

import com.skyblockexp.ezeconomy.api.storage.EconomyMutationResult;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class VaultEconomyImplTest {

    @Mock
    EzEconomyPlugin plugin;

    @Mock
    StorageProvider storage;

    VaultEconomyImpl vault;

    @org.junit.jupiter.api.BeforeEach
    void setup() {
        org.bukkit.configuration.file.YamlConfiguration config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("banking.enabled", true);
        // These tests cover the path that writes straight to storage
        config.set("performance.fast-vault-mutations.enabled", false);
        org.mockito.Mockito.lenient().when(plugin.getConfig()).thenReturn(config);
        org.mockito.Mockito.lenient().when(plugin.getStorageOrWarn()).thenReturn(storage);
        org.mockito.Mockito.lenient().when(plugin.getStorage()).thenReturn(storage);
        org.mockito.Mockito.lenient().when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        vault = new VaultEconomyImpl(plugin);
    }

    @Test
    void testDeposit_increasesPlayerBalance() {
        java.util.UUID id = java.util.UUID.randomUUID();
        org.bukkit.OfflinePlayer offline = org.mockito.Mockito.mock(org.bukkit.OfflinePlayer.class);
        org.mockito.Mockito.lenient().when(offline.getUniqueId()).thenReturn(id);

        org.bukkit.Server server = org.mockito.Mockito.mock(org.bukkit.Server.class);
        org.mockito.Mockito.lenient().when(plugin.getServer()).thenReturn(server);
        org.mockito.Mockito.lenient().when(server.getOfflinePlayer(org.mockito.Mockito.anyString())).thenReturn(offline);
        org.mockito.Mockito.lenient().when(plugin.getDefaultCurrency()).thenReturn("dollar");

        org.mockito.Mockito.when(storage.depositAndGetBalance(org.mockito.Mockito.eq(id), org.mockito.Mockito.eq("dollar"), org.mockito.Mockito.eq(25.0)))
                .thenReturn(EconomyMutationResult.success(25.0));

        var res = vault.depositPlayer(offline, 25.0);
        assertEquals(net.milkbowl.vault.economy.EconomyResponse.ResponseType.SUCCESS, res.type);
        org.mockito.Mockito.verify(storage).depositAndGetBalance(id, "dollar", 25.0);
        org.mockito.Mockito.verify(storage, never()).getBalance(id, "dollar");
    }

    @Test
    void testWithdraw_insufficientFunds_returnsFailure() {
        java.util.UUID id = java.util.UUID.randomUUID();
        org.bukkit.OfflinePlayer offline = org.mockito.Mockito.mock(org.bukkit.OfflinePlayer.class);
        org.mockito.Mockito.lenient().when(offline.getUniqueId()).thenReturn(id);

        org.bukkit.Server server = org.mockito.Mockito.mock(org.bukkit.Server.class);
        org.mockito.Mockito.lenient().when(plugin.getServer()).thenReturn(server);
        org.mockito.Mockito.lenient().when(server.getOfflinePlayer(org.mockito.Mockito.anyString())).thenReturn(offline);
        org.mockito.Mockito.lenient().when(plugin.getDefaultCurrency()).thenReturn("dollar");

        org.mockito.Mockito.when(storage.withdrawAndGetBalance(org.mockito.Mockito.eq(id), org.mockito.Mockito.eq("dollar"), org.mockito.Mockito.eq(100.0)))
                .thenReturn(EconomyMutationResult.failure(10.0, "Insufficient funds"));

        var res = vault.withdrawPlayer(offline, 100.0);
        assertEquals(net.milkbowl.vault.economy.EconomyResponse.ResponseType.FAILURE, res.type);
        assertEquals("Insufficient funds", res.errorMessage);
        org.mockito.Mockito.verify(storage).withdrawAndGetBalance(id, "dollar", 100.0);
        org.mockito.Mockito.verify(storage, never()).getBalance(id, "dollar");
    }

    @Test
    void testBankDeposit_usesMutationFastPath() {
        org.mockito.Mockito.lenient().when(plugin.getDefaultCurrency()).thenReturn("dollar");
        org.mockito.Mockito.when(storage.depositBankAndGetBalance("guild", "dollar", 5.0))
                .thenReturn(EconomyMutationResult.success(105.0));

        var res = vault.bankDeposit("guild", 5.0);
        assertEquals(net.milkbowl.vault.economy.EconomyResponse.ResponseType.SUCCESS, res.type);
        org.mockito.Mockito.verify(storage).depositBankAndGetBalance("guild", "dollar", 5.0);
        org.mockito.Mockito.verify(storage, never()).bankExists("guild");
        org.mockito.Mockito.verify(storage, never()).getBankBalance("guild", "dollar");
    }
}
