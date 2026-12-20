package com.skyblockexp.ezeconomy.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.skyblockexp.ezeconomy.bootstrap.component.ConfigComponent;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/**
 * Regression: language files in the data folder are never updated on upgrade, so keys added by a new
 * version (for example the transaction history messages) showed up as "Missing message".
 */
class BundledMessageDefaultsTest {
    private static java.io.InputStream yaml(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void keyMissingFromTheServersFile_comesFromTheBundledCopy() throws Exception {
        FileConfiguration onDisk = new YamlConfiguration();
        onDisk.loadFromString("old_key: \"old\"\n");

        ConfigComponent.applyBundledDefaults(onDisk, yaml("old_key: \"bundled old\"\nhistory_empty: \"nothing yet\"\n"));

        assertEquals("nothing yet", onDisk.getString("history_empty"));
    }

    @Test
    void keyTheServerEdited_keepsTheServersText() throws Exception {
        FileConfiguration onDisk = new YamlConfiguration();
        onDisk.loadFromString("old_key: \"my wording\"\n");

        ConfigComponent.applyBundledDefaults(onDisk, yaml("old_key: \"bundled old\"\n"));

        assertEquals("my wording", onDisk.getString("old_key"));
    }

    @Test
    void noBundledCopy_leavesTheFileUntouched() throws Exception {
        FileConfiguration onDisk = new YamlConfiguration();
        onDisk.loadFromString("a: \"x\"\n");

        ConfigComponent.applyBundledDefaults(onDisk, null);

        assertEquals("x", onDisk.getString("a"));
        assertEquals(null, onDisk.getString("missing"));
    }
}
