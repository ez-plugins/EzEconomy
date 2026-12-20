package com.skyblockexp.ezeconomy.storage.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Keeps one append-only, tab-separated file per account ({@code <uuid>.log}). The ledger is
 * independent of the balance storage backend, so it works the same for YML, SQLite, MySQL and
 * MongoDB. Each file is trimmed to {@code maxEntriesPerAccount} lines (the oldest are dropped).
 *
 * <p>Line format: {@code timestamp, currency, amount, balanceAfter|-, category, counterparty, details}.
 * Lines written before {@code details} existed have six fields and still parse.
 */
public final class FileLedgerStore implements LedgerStore {
    private static final String NONE = "-";

    private final Path directory;
    private final int maxEntriesPerAccount;
    private final Map<UUID, Object> locks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lineCounts = new ConcurrentHashMap<>();

    public FileLedgerStore(Path directory, int maxEntriesPerAccount) {
        this.directory = directory;
        this.maxEntriesPerAccount = Math.max(10, maxEntriesPerAccount);
    }

    @Override
    public void append(LedgerEntry entry) throws IOException {
        synchronized (lock(entry.getAccount())) {
            Files.createDirectories(directory);
            Path file = fileFor(entry.getAccount());
            int count = lineCounts.containsKey(entry.getAccount())
                    ? lineCounts.get(entry.getAccount())
                    : readLines(file).size();
            Files.write(file, (serialize(entry) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            count++;
            // Trim in batches so a busy account is not rewritten on every append.
            if (count > maxEntriesPerAccount + Math.max(1, maxEntriesPerAccount / 10)) {
                List<String> lines = readLines(file);
                lines = lines.subList(lines.size() - maxEntriesPerAccount, lines.size());
                Files.write(file, (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                count = lines.size();
            }
            lineCounts.put(entry.getAccount(), count);
        }
    }

    @Override
    public LedgerPage query(UUID account, LedgerQuery query) throws IOException {
        List<String> lines;
        synchronized (lock(account)) {
            lines = readLines(fileFor(account));
        }
        List<LedgerEntry> matching = new ArrayList<>();
        for (int i = lines.size() - 1; i >= 0; i--) { // newest first
            LedgerEntry entry = parse(account, lines.get(i));
            if (entry != null && query.matches(entry)) matching.add(entry);
        }
        int from = Math.min(matching.size(), (query.getPage() - 1) * query.getPageSize());
        int to = Math.min(matching.size(), from + query.getPageSize());
        return new LedgerPage(new ArrayList<>(matching.subList(from, to)),
                query.getPage(), query.getPageSize(), matching.size());
    }

    @Override
    public LedgerPage queryAll(LedgerQuery query) throws IOException {
        List<LedgerEntry> matching = new ArrayList<>();
        if (Files.isDirectory(directory)) {
            try (java.nio.file.DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.log")) {
                for (Path file : files) {
                    UUID account;
                    try {
                        String name = file.getFileName().toString();
                        account = UUID.fromString(name.substring(0, name.length() - ".log".length()));
                    } catch (IllegalArgumentException notAnAccount) {
                        continue;
                    }
                    List<String> lines;
                    synchronized (lock(account)) {
                        lines = readLines(file);
                    }
                    for (String line : lines) {
                        LedgerEntry entry = parse(account, line);
                        if (entry != null && query.matches(entry)) matching.add(entry);
                    }
                }
            }
        }
        Collections.sort(matching, (a, b) -> Long.compare(b.getTimestamp(), a.getTimestamp())); // newest first
        int from = Math.min(matching.size(), (query.getPage() - 1) * query.getPageSize());
        int to = Math.min(matching.size(), from + query.getPageSize());
        return new LedgerPage(new ArrayList<>(matching.subList(from, to)),
                query.getPage(), query.getPageSize(), matching.size());
    }

    private Object lock(UUID account) {
        return locks.computeIfAbsent(account, k -> new Object());
    }

    private Path fileFor(UUID account) {
        return directory.resolve(account + ".log");
    }

    private static List<String> readLines(Path file) throws IOException {
        if (!Files.exists(file)) return Collections.emptyList();
        List<String> lines = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isEmpty()) lines.add(line);
        }
        return lines;
    }

    static String serialize(LedgerEntry e) {
        return e.getTimestamp()
                + "\t" + escape(e.getCurrency())
                + "\t" + e.getAmount().toPlainString()
                + "\t" + (e.getBalanceAfter() == null ? NONE : e.getBalanceAfter().toPlainString())
                + "\t" + e.getCategory().name()
                + "\t" + (e.getCounterparty() == null ? "" : escape(e.getCounterparty()))
                + "\t" + (e.getDetails() == null ? "" : escape(e.getDetails()));
    }

    /** Returns {@code null} for a corrupt line so one bad line never hides the rest of the history. */
    static LedgerEntry parse(UUID account, String line) {
        String[] f = line.split("\t", -1);
        if (f.length < 5) return null;
        try {
            LedgerCategory category = LedgerCategory.parse(f[4]);
            if (category == null) return null;
            BigDecimal after = NONE.equals(f[3]) ? null : new BigDecimal(f[3]);
            String counterparty = f.length > 5 && !f[5].isEmpty() ? unescape(f[5]) : null;
            String details = f.length > 6 && !f[6].isEmpty() ? unescape(f[6]) : null;
            return new LedgerEntry(account, unescape(f[1]), new BigDecimal(f[2]), after,
                    category, counterparty, details, Long.parseLong(f[0]));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unescape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                out.append(n == 't' ? '\t' : n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
