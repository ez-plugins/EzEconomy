package com.skyblockexp.ezeconomy.service;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;

import java.io.BufferedWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Moves player balances to and from CSV files with the columns {@code uuid,name,currency,balance}.
 * An import only adds balances the storage does not have yet. Bank balances are not included.
 */
public final class BalanceTransferService {
    public static final String HEADER = "uuid,name,currency,balance";

    private BalanceTransferService() {}

    /** One balance to add. */
    public static final class Entry {
        private final UUID account;
        private final String currency;
        private final double balance;

        private Entry(UUID account, String currency, double balance) {
            this.account = account;
            this.currency = currency;
            this.balance = balance;
        }

        public UUID getAccount() { return account; }
        public String getCurrency() { return currency; }
        public double getBalance() { return balance; }
    }

    /** What an import of a file would do. */
    public static final class Plan {
        private final List<Entry> entries = new ArrayList<>();
        private final List<Integer> invalidLines = new ArrayList<>();
        private int existing;

        public List<Entry> getEntries() { return entries; }
        /** Line numbers, from 1, that cannot be imported. */
        public List<Integer> getInvalidLines() { return invalidLines; }
        /** Rows left out because that account already has a balance in that currency. */
        public int getExisting() { return existing; }
    }

    /**
     * Writes every stored balance of the given currencies to a new file.
     *
     * @return the number of balances written
     * @throws java.nio.file.FileAlreadyExistsException if the file exists
     */
    public static int export(StorageProvider storage, Collection<String> currencies,
                             Function<UUID, String> names, Path file) throws IOException {
        int count = 0;
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)) {
            out.write(HEADER);
            out.newLine();
            for (String currency : currencies) {
                for (Map.Entry<UUID, Double> balance : storage.getStoredBalances(currency).entrySet()) {
                    String name = names.apply(balance.getKey());
                    out.write(balance.getKey() + "," + (name == null ? "" : name) + "," + currency + ","
                            + BigDecimal.valueOf(balance.getValue()).toPlainString());
                    out.newLine();
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * Reads CSV lines and decides what to add, without changing anything.
     *
     * @param currencies      currencies that may be imported
     * @param defaultCurrency used for rows with an empty currency
     * @param uuidByName      finds the account for a row without a UUID; returns null if unknown
     */
    public static Plan plan(StorageProvider storage, List<String> lines, Collection<String> currencies,
                            String defaultCurrency, Function<String, UUID> uuidByName) {
        Plan plan = new Plan();
        Map<String, Set<UUID>> taken = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).replace("\uFEFF", "").trim();
            if (line.isEmpty()) continue;
            String[] columns = line.split(",", -1);
            for (int c = 0; c < columns.length; c++) columns[c] = unquote(columns[c].trim());
            if (i == 0 && columns[0].equalsIgnoreCase("uuid")) continue;

            UUID account = columns.length == 4 ? account(columns[0], columns[1], uuidByName) : null;
            String currency = columns.length == 4 ? match(columns[2], currencies, defaultCurrency) : null;
            double balance = columns.length == 4 ? amount(columns[3]) : -1;
            if (account == null || currency == null || balance < 0) {
                plan.invalidLines.add(i + 1);
                continue;
            }
            // Also catches a second row for the same account and currency.
            Set<UUID> present = taken.computeIfAbsent(currency,
                    key -> new HashSet<>(storage.getStoredBalances(key).keySet()));
            if (!present.add(account)) {
                plan.existing++;
                continue;
            }
            plan.entries.add(new Entry(account, currency, balance));
        }
        return plan;
    }

    private static String unquote(String value) {
        return value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")
                ? value.substring(1, value.length() - 1) : value;
    }

    private static UUID account(String uuid, String name, Function<String, UUID> uuidByName) {
        if (uuid.isEmpty()) return name.isEmpty() ? null : uuidByName.apply(name);
        try {
            return UUID.fromString(uuid);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String match(String value, Collection<String> currencies, String defaultCurrency) {
        if (value.isEmpty()) return defaultCurrency;
        for (String currency : currencies) {
            if (currency.equalsIgnoreCase(value)) return currency;
        }
        return null;
    }

    /** The balance, or -1 if it is not a number of zero or more. */
    private static double amount(String value) {
        try {
            double parsed = new BigDecimal(value).doubleValue();
            return parsed >= 0 && !Double.isInfinite(parsed) ? parsed : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}
