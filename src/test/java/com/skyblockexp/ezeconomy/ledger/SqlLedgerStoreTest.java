package com.skyblockexp.ezeconomy.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;
import com.skyblockexp.ezeconomy.storage.ledger.SqlLedgerStore;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import org.junit.jupiter.api.AfterEach;

/** Runs the shared ledger contract against a real SQLite database file. */
class SqlLedgerStoreTest extends LedgerStoreContractTest {
    private Connection connection;

    @Override
    protected LedgerStore create(Path dir, int max) throws Exception {
        Files.createDirectories(dir);
        Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("ledger.db"));
        if (connection == null) connection = conn;
        try (java.sql.Statement st = conn.createStatement()) {
            st.execute("PRAGMA synchronous=OFF"); // fsync per insert makes the retention test take a minute
            st.execute("PRAGMA journal_mode=MEMORY");
        }
        return new SqlLedgerStore(new SqlLedgerStore.ConnectionSource() {
            @Override public Connection acquire() { return conn; }
            @Override public void release(Connection c) { }
        }, SqlLedgerStore.Dialect.SQLITE, max, new Object());
    }

    @AfterEach
    void closeConnection() throws SQLException {
        if (connection != null) connection.close();
    }
}
