package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.command.ezeconomy.CleanupSubcommand;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/** {@code /ezeconomy cleanup} deletes files, so it may only ever touch unknown players without banks. */
class YmlCleanupTest {

    @TempDir
    File pluginFolder;

    private final UUID known = UUID.randomUUID();
    private final UUID unknown = UUID.randomUUID();
    private final UUID unknownBankOwner = UUID.randomUUID();
    private EzEconomyPlugin plugin;
    private YMLStorageProvider storage;
    private File data;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setup() throws IOException {
        plugin = mock(EzEconomyPlugin.class);
        when(plugin.getDataFolder()).thenReturn(pluginFolder);
        storage = new YMLStorageProvider(plugin, new YamlConfiguration());
        data = new File(pluginFolder, "data");
        write(known + ".yml", "balances.dollar", 5.0);
        write(unknown + ".yml", "balances.dollar", 5.0);
        write(unknownBankOwner + ".yml", "banks.vault.balances.dollar", 50.0);
        write("pending_notifications.yml", known.toString(), "hello");

        OfflinePlayer named = mock(OfflinePlayer.class);
        when(named.getName()).thenReturn("Alex");
        OfflinePlayer nameless = mock(OfflinePlayer.class);
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class)))
                .thenAnswer(call -> known.equals(call.getArgument(0)) ? named : nameless);
    }

    @AfterEach
    void teardown() {
        bukkit.close();
    }

    private void write(String file, String path, Object value) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set(path, value);
        yaml.save(new File(data, file));
    }

    @Test
    void cleanup_removesOnlyUnknownPlayersWithoutBanks() {
        Set<String> removed = storage.cleanupOrphanedPlayers();

        assertEquals(Set.of(unknown + ".yml"), removed);
        assertEquals(3, data.list().length);
    }

    @Test
    void command_deletesNothingUntilConfirmed() {
        when(plugin.getStorageOrWarn()).thenReturn(storage);
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("ezeconomy.admin.cleanup")).thenReturn(true);
        CleanupSubcommand command = new CleanupSubcommand(plugin);

        command.execute(sender, new String[0]);
        assertTrue(new File(data, unknown + ".yml").exists());

        command.execute(sender, new String[] {"confirm"});
        assertEquals(3, data.list().length);
    }
}
