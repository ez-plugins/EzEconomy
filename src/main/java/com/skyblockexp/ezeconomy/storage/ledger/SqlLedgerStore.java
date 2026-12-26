package com.skyblockexp.ezeconomy.storage.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ledger in the {@code ezeconomy_ledger} table of the SQLite or MySQL database that holds the
 * balances. Amounts are stored as text so a {@link BigDecimal} survives exactly. The table is
 * created on first use.
 */
public final class SqlLedgerStore implements LedgerStore {
    public static final String TABLE = "ezeconomy_ledger";
    private static final int PRUNE_EVERY = 50;
    private static final int ROWS_PER_INSERT = 100;

    /** Hands out connections; {@link #release} closes pooled ones and leaves a shared one open. */
    public interface ConnectionSource {
        Connection acquire() throws SQLException;
        void release(Connection connection);
    }

    public enum Dialect { SQLITE, MYSQL }

    private final ConnectionSource source;
    private final Dialect dialect;
    private final int maxEntriesPerAccount;
    private final Object lock;
    private final AtomicInteger appendsSincePrune = new AtomicInteger();
    private volatile boolean schemaReady;

    /**
     * @param lock guards a connection shared with other code (SQLite); pass any object when
     *             connections come from a pool
     */
    public SqlLedgerStore(ConnectionSource source, Dialect dialect, int maxEntriesPerAccount, Object lock) {
        this.source = source;
        this.dialect = dialect;
        this.maxEntriesPerAccount = Math.max(10, maxEntriesPerAccount);
        this.lock = lock;
    }

    @Override
    public void append(LedgerEntry entry) throws IOException {
        appendAll(Collections.singletonList(entry));
    }

    /** One multi-row INSERT, so a burst costs one commit and not one per entry. */
    @Override
    public void appendAll(List<LedgerEntry> entries) throws IOException {
        synchronized (lock) {
            Connection c = null;
            try {
                c = source.acquire();
                ensureSchema(c);
                for (int from = 0; from < entries.size(); from += ROWS_PER_INSERT) {
                    insert(c, entries.subList(from, Math.min(entries.size(), from + ROWS_PER_INSERT)));
                }
                // Trim in batches so a busy server does not run a DELETE for every entry.
                if (appendsSincePrune.addAndGet(entries.size()) >= PRUNE_EVERY) {
                    appendsSincePrune.set(0);
                    Set<UUID> accounts = new LinkedHashSet<>();
                    for (LedgerEntry e : entries) accounts.add(e.getAccount());
                    for (UUID account : accounts) prune(c, account);
                }
            } catch (SQLException ex) {
                throw new IOException("Could not write ledger entry", ex);
            } finally {
                if (c != null) source.release(c);
            }
        }
    }

    private static void insert(Connection c, List<LedgerEntry> rows) throws SQLException {
        String values = String.join(",", Collections.nCopies(rows.size(), "(?,?,?,?,?,?,?,?)"));
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + TABLE
                + " (account, currency, amount, balance_after, category, counterparty, details, ts)"
                + " VALUES " + values)) {
            int i = 1;
            for (LedgerEntry e : rows) {
                ps.setString(i++, e.getAccount().toString());
                ps.setString(i++, e.getCurrency());
                ps.setString(i++, e.getAmount().toPlainString());
                ps.setString(i++, e.getBalanceAfter() == null ? null : e.getBalanceAfter().toPlainString());
                ps.setString(i++, e.getCategory().name());
                ps.setString(i++, e.getCounterparty());
                ps.setString(i++, e.getDetails());
                ps.setLong(i++, e.getTimestamp());
            }
            ps.executeUpdate();
        }
    }

    @Override
    public LedgerPage query(UUID account, LedgerQuery query) throws IOException {
        return run(account, query);
    }

    @Override
    public LedgerPage queryAll(LedgerQuery query) throws IOException {
        return run(null, query);
    }

    /** {@code account == null} reads every account. */
    private LedgerPage run(UUID account, LedgerQuery query) throws IOException {
        synchronized (lock) {
            Connection c = null;
            try {
                c = source.acquire();
                ensureSchema(c);
                StringBuilder where = new StringBuilder(" WHERE 1 = 1");
                List<Object> params = new ArrayList<>();
                if (account != null) {
                    where.append(" AND account = ?");
                    params.add(account.toString());
                }
                if (query.getCategory() != null) {
                    where.append(" AND category = ?");
                    params.add(query.getCategory().name());
                }
                if (query.getCurrency() != null) {
                    where.append(" AND currency = ?");
                    params.add(query.getCurrency());
                }
                if (query.getSince() > 0) {
                    where.append(" AND ts >= ?");
                    params.add(query.getSince());
                }
                if (query.getActor() != null) {
                    where.append(" AND LOWER(counterparty) = ?");
                    params.add(query.getActor());
                }
                int total;
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + TABLE + where)) {
                    bind(ps, params);
                    try (ResultSet rs = ps.executeQuery()) {
                        total = rs.next() ? rs.getInt(1) : 0;
                    }
                }
                List<LedgerEntry> entries = new ArrayList<>();
                List<Object> pageParams = new ArrayList<>(params);
                pageParams.add(query.getPageSize());
                pageParams.add((query.getPage() - 1) * query.getPageSize());
                try (PreparedStatement ps = c.prepareStatement("SELECT account, currency, amount, balance_after,"
                        + " category, counterparty, details, ts FROM " + TABLE + where
                        + " ORDER BY ts DESC, id DESC LIMIT ? OFFSET ?")) {
                    bind(ps, pageParams);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            LedgerEntry entry = read(rs);
                            if (entry != null) entries.add(entry);
                        }
                    }
                }
                return new LedgerPage(entries, query.getPage(), query.getPageSize(), total);
            } catch (SQLException ex) {
                throw new IOException("Could not read ledger", ex);
            } finally {
                if (c != null) source.release(c);
            }
        }
    }

    private static LedgerEntry read(ResultSet rs) throws SQLException {
        LedgerCategory category = LedgerCategory.parse(rs.getString(5));
        if (category == null) return null;
        try {
            String after = rs.getString(4);
            return new LedgerEntry(UUID.fromString(rs.getString(1)), rs.getString(2), new BigDecimal(rs.getString(3)),
                    after == null ? null : new BigDecimal(after), category,
                    rs.getString(6), rs.getString(7), rs.getLong(8));
        } catch (IllegalArgumentException ex) {
            return null; // one unreadable row must not hide the rest of the history
        }
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object p = params.get(i);
            if (p instanceof Integer) ps.setInt(i + 1, (Integer) p);
            else if (p instanceof Long) ps.setLong(i + 1, (Long) p);
            else ps.setString(i + 1, String.valueOf(p));
        }
    }

    /** Deletes everything but the newest {@code maxEntriesPerAccount} rows of the account. */
    private void prune(Connection c, UUID account) throws SQLException {
        // The inner SELECT is wrapped once more because MySQL rejects LIMIT inside IN/subquery otherwise.
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + TABLE + " WHERE account = ? AND id <= ("
                + "SELECT cutoff FROM (SELECT id AS cutoff FROM " + TABLE + " WHERE account = ?"
                + " ORDER BY id DESC LIMIT 1 OFFSET ?) AS t)")) {
            ps.setString(1, account.toString());
            ps.setString(2, account.toString());
            ps.setInt(3, maxEntriesPerAccount);
            ps.executeUpdate();
        }
    }

    private void ensureSchema(Connection c) throws SQLException {
        if (schemaReady) return;
        try (Statement st = c.createStatement()) {
            if (dialect == Dialect.MYSQL) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                        + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                        + "account VARCHAR(36) NOT NULL, "
                        + "currency VARCHAR(32) NOT NULL, "
                        + "amount VARCHAR(64) NOT NULL, "
                        + "balance_after VARCHAR(64), "
                        + "category VARCHAR(16) NOT NULL, "
                        + "counterparty VARCHAR(128), "
                        + "details VARCHAR(255), "
                        + "ts BIGINT NOT NULL, "
                        + "INDEX idx_ezeconomy_ledger_account (account, ts)"
                        + ")");
            } else {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS " + TABLE + " ("
                        + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                        + "account TEXT NOT NULL, "
                        + "currency TEXT NOT NULL, "
                        + "amount TEXT NOT NULL, "
                        + "balance_after TEXT, "
                        + "category TEXT NOT NULL, "
                        + "counterparty TEXT, "
                        + "details TEXT, "
                        + "ts INTEGER NOT NULL)");
                st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_ezeconomy_ledger_account ON " + TABLE + " (account, ts)");
            }
        }
        schemaReady = true;
    }
}
