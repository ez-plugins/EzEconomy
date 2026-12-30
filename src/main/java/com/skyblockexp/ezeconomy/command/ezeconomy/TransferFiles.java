package com.skyblockexp.ezeconomy.command.ezeconomy;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;

import java.nio.file.Path;
import java.util.Locale;

/** Where {@code /ezeconomy export} and {@code import} keep their files. */
final class TransferFiles {
    private TransferFiles() {}

    static Path folder(EzEconomyPlugin plugin) {
        return plugin.getDataFolder().toPath().resolve("exports");
    }

    /** A plain CSV file name, or null if the input could point outside the folder. */
    static String fileName(String input) {
        if (!input.matches("[A-Za-z0-9_-][A-Za-z0-9._-]*")) return null;
        return input.toLowerCase(Locale.ROOT).endsWith(".csv") ? input : input + ".csv";
    }
}
