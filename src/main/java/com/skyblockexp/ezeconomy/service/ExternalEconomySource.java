package com.skyblockexp.ezeconomy.service;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * Reads player balances from the data of another economy plugin, without changing it. Each reader
 * returns lines in the format of {@link BalanceTransferService}, with the currency left empty so the
 * default currency applies.
 */
public enum ExternalEconomySource {
    /** EssentialsX: one YAML file per player in {@code Essentials/userdata}. */
    ESSENTIALS("Essentials") {
        @Override
        List<String> read(File folder) throws IOException {
            File[] files = new File(folder, "userdata").listFiles((dir, name) -> name.endsWith(".yml"));
            if (files == null) throw new IOException("there is no userdata folder in " + folder);
            List<String> lines = header();
            for (File file : files) {
                String id = file.getName().substring(0, file.getName().length() - ".yml".length());
                YamlConfiguration data = load(file);
                if (data == null) {
                    lines.add(row(file.getName(), "", "")); // reported as invalid
                    continue;
                }
                // NPC accounts belong to other plugins; no money key means no balance was ever set.
                if (data.getBoolean("npc", false) || !data.contains("money")) continue;
                lines.add(row(id, data.getString("last-account-name", ""), data.getString("money", "")));
            }
            return lines;
        }
    },

    /**
     * CMI: the users table of its SQLite database. CMI is closed source; the layout is the one its
     * MySQL tables have, so it is checked before reading.
     */
    CMI("CMI") {
        @Override
        List<String> read(File folder) throws IOException, SQLException {
            try (Connection connection = sqlite(new File(folder, "cmi.sqlite.db"))) {
                return query(connection, "SELECT player_uuid, username, Balance FROM \"" + cmiTable(connection) + "\"");
            }
        }
    },

    /** XConomy: its {@code xconomy} table, in SQLite or MySQL/MariaDB as set in {@code database.yml}. */
    XCONOMY("XConomy") {
        @Override
        List<String> read(File folder) throws IOException, SQLException {
            File settings = new File(folder, "database.yml");
            YamlConfiguration config = settings.isFile() ? load(settings) : new YamlConfiguration();
            if (config == null) throw new IOException("cannot read " + settings);
            String type = config.getString("Settings.storage-type", "SQLite");
            if (type.equalsIgnoreCase("SQLite")) {
                String path = config.getString("SQLite.path", "Default");
                File custom = new File(path);
                File data = !path.equalsIgnoreCase("Default") && custom.isDirectory() ? custom : new File(folder, "playerdata");
                try (Connection connection = sqlite(new File(data, "data.db"))) {
                    return query(connection, "SELECT UID, player, balance FROM xconomy");
                }
            }
            String suffix = config.getString("MySQL.table-suffix", "");
            // %sign% stands for XConomy's server id, which is only in its main config.
            if (suffix.contains("%sign%")) {
                File main = new File(folder, "config.yml");
                YamlConfiguration mainConfig = main.isFile() ? load(main) : null;
                String sign = mainConfig == null ? null : mainConfig.getString("BungeeCord.sign");
                if (sign == null) throw new IOException("table-suffix uses %sign%; replace it in database.yml");
                suffix = suffix.replace("%sign%", sign);
            }
            if (!suffix.matches("[A-Za-z0-9_]*")) throw new IOException("unexpected table-suffix: " + suffix);
            Properties login = new Properties();
            login.setProperty("user", config.getString("MySQL.user", "root"));
            login.setProperty("password", config.getString("MySQL.pass", ""));
            String url = "jdbc:mysql://" + config.getString("MySQL.host", "localhost") + ":"
                    + config.getInt("MySQL.port", 3306) + "/" + config.getString("MySQL.database", "data");
            try (Connection connection = DriverManager.getConnection(url, login)) {
                return query(connection, "SELECT UID, player, balance FROM "
                        + (suffix.isEmpty() ? "xconomy" : "xconomy_" + suffix));
            }
        }
    };

    private final String folderName;

    ExternalEconomySource(String folderName) {
        this.folderName = folderName;
    }

    /** The source with this command name, or null. */
    public static ExternalEconomySource byName(String name) {
        for (ExternalEconomySource source : values()) {
            if (source.name().equalsIgnoreCase(name)) return source;
        }
        return null;
    }

    public String getCommandName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param pluginsFolder the server's plugins folder
     * @throws IOException  if the plugin's data is missing or not as expected
     * @throws SQLException if its database cannot be read
     */
    public List<String> readLines(File pluginsFolder) throws IOException, SQLException {
        File folder = new File(pluginsFolder, folderName);
        if (!folder.isDirectory()) throw new IOException("there is no folder " + folder);
        return read(folder);
    }

    abstract List<String> read(File folder) throws IOException, SQLException;

    private static List<String> header() {
        List<String> lines = new ArrayList<>();
        lines.add(BalanceTransferService.HEADER);
        return lines;
    }

    private static String row(String uuid, String name, String balance) {
        return clean(uuid) + "," + clean(name) + ",," + clean(balance);
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("[,\\r\\n]", "");
    }

    private static YamlConfiguration load(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            return null;
        }
    }

    private static Connection sqlite(File file) throws IOException, SQLException {
        // Opening a missing file would create an empty database in the other plugin's folder.
        if (!file.isFile()) throw new IOException("there is no database " + file);
        return DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    /** CMI's users table: its name starts with the configurable table prefix. */
    private static String cmiTable(Connection connection) throws IOException, SQLException {
        List<String> found = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet tables = statement.executeQuery(
                     "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE '%users'")) {
            while (tables.next()) {
                String table = tables.getString(1);
                if (table.equalsIgnoreCase("CMI_users")) return table;
                found.add(table);
            }
        }
        if (found.size() == 1) return found.get(0).replace("\"", "\"\"");
        throw new IOException(found.isEmpty() ? "no users table in the database"
                : "several users tables in the database: " + String.join(" ", found));
    }

    /** Runs a query that selects UUID, name and balance. A row without a balance is left out. */
    private static List<String> query(Connection connection, String sql) throws SQLException {
        List<String> lines = header();
        try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                double balance = rows.getDouble(3);
                if (rows.wasNull()) continue;
                lines.add(row(rows.getString(1), rows.getString(2), BigDecimal.valueOf(balance).toPlainString()));
            }
        }
        return lines;
    }
}
