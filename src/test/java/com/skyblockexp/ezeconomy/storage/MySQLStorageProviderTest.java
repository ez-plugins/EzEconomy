package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Method;
import java.util.logging.Logger;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MySQLStorageProviderTest {

    @Mock
    EzEconomyPlugin plugin;

    /** Issue #227: latency metrics must not reach the console unless debug is on. */
    @Test
    void latencyMetrics_areSilentWhenDebugIsOff() throws Exception {
        MySQLStorageProvider provider = providerWithOneDeposit();
        when(plugin.isDebugEnabled()).thenReturn(false);

        provider.logLatencyMetrics();

        verify(plugin, never()).getLogger();
    }

    /** Issue #227: with debug on the metrics are logged, without a second plugin prefix. */
    @Test
    void latencyMetrics_areLoggedWithoutPrefixWhenDebugIsOn() throws Exception {
        MySQLStorageProvider provider = providerWithOneDeposit();
        Logger logger = mock(Logger.class);
        when(plugin.isDebugEnabled()).thenReturn(true);
        when(plugin.getLogger()).thenReturn(logger);

        provider.logLatencyMetrics();

        verify(logger).info("Deposit avg latency: 2.0 ms over 1 ops");
        verifyNoMoreInteractions(logger);
    }

    private MySQLStorageProvider providerWithOneDeposit() throws Exception {
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        MySQLStorageProvider provider = new MySQLStorageProvider(plugin, new YamlConfiguration());
        Method record = MySQLStorageProvider.class.getDeclaredMethod("recordDeposit", long.class);
        record.setAccessible(true);
        record.invoke(provider, 2_000_000L);
        return provider;
    }

    @Test
    @Disabled("Integration: requires MySQL/Testcontainers")
    void testConnection_andTransactions() {
        // TODO: use Testcontainers MySQL or H2 compatibility mode to test connection and transaction/rollback behavior.
    }
}
