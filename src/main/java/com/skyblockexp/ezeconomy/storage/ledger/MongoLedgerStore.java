package com.skyblockexp.ezeconomy.storage.ledger;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Indexes;
import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;
import com.skyblockexp.ezeconomy.api.ledger.LedgerStore;
import org.bson.Document;
import org.bson.types.ObjectId;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Ledger in the {@code ezeconomy_ledger} collection of the MongoDB database that holds the balances. */
public final class MongoLedgerStore implements LedgerStore {
    public static final String COLLECTION = "ezeconomy_ledger";
    private static final int PRUNE_EVERY = 50;

    private final Supplier<MongoDatabase> database;
    private final int maxEntriesPerAccount;
    private final AtomicInteger appendsSincePrune = new AtomicInteger();
    private volatile boolean indexed;

    public MongoLedgerStore(Supplier<MongoDatabase> database, int maxEntriesPerAccount) {
        this.database = database;
        this.maxEntriesPerAccount = Math.max(10, maxEntriesPerAccount);
    }

    private MongoCollection<Document> collection() throws IOException {
        MongoDatabase db = database.get();
        if (db == null) throw new IOException("MongoDB is not connected");
        MongoCollection<Document> col = db.getCollection(COLLECTION);
        if (!indexed) {
            col.createIndex(Indexes.compoundIndex(Indexes.ascending("account"), Indexes.descending("ts")));
            indexed = true;
        }
        return col;
    }

    @Override
    public void append(LedgerEntry e) throws IOException {
        try {
            MongoCollection<Document> col = collection();
            col.insertOne(new Document("account", e.getAccount().toString())
                    .append("currency", e.getCurrency())
                    .append("amount", e.getAmount().toPlainString())
                    .append("balanceAfter", e.getBalanceAfter() == null ? null : e.getBalanceAfter().toPlainString())
                    .append("category", e.getCategory().name())
                    .append("counterparty", e.getCounterparty())
                    .append("details", e.getDetails())
                    .append("ts", e.getTimestamp()));
            if (appendsSincePrune.incrementAndGet() >= PRUNE_EVERY) {
                appendsSincePrune.set(0);
                prune(col, e.getAccount());
            }
        } catch (RuntimeException ex) {
            throw new IOException("Could not write ledger entry", ex);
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
        try {
            MongoCollection<Document> col = collection();
            Document filter = new Document();
            if (account != null) filter.append("account", account.toString());
            if (query.getCategory() != null) filter.append("category", query.getCategory().name());
            if (query.getCurrency() != null) filter.append("currency", query.getCurrency());
            if (query.getSince() > 0) filter.append("ts", new Document("$gte", query.getSince()));
            if (query.getActor() != null) {
                filter.append("counterparty", java.util.regex.Pattern.compile(
                        "^" + java.util.regex.Pattern.quote(query.getActor()) + "$", java.util.regex.Pattern.CASE_INSENSITIVE));
            }
            long total = col.countDocuments(filter);
            List<LedgerEntry> entries = new ArrayList<>();
            for (Document d : col.find(filter).sort(new Document("ts", -1).append("_id", -1))
                    .skip((query.getPage() - 1) * query.getPageSize()).limit(query.getPageSize())) {
                LedgerEntry entry = read(d);
                if (entry != null) entries.add(entry);
            }
            return new LedgerPage(entries, query.getPage(), query.getPageSize(), (int) total);
        } catch (RuntimeException ex) {
            throw new IOException("Could not read ledger", ex);
        }
    }

    private static LedgerEntry read(Document d) {
        LedgerCategory category = LedgerCategory.parse(d.getString("category"));
        if (category == null) return null;
        try {
            String after = d.getString("balanceAfter");
            return new LedgerEntry(UUID.fromString(d.getString("account")), d.getString("currency"),
                    new BigDecimal(d.getString("amount")), after == null ? null : new BigDecimal(after), category,
                    d.getString("counterparty"), d.getString("details"), d.getLong("ts"));
        } catch (RuntimeException ex) {
            return null; // one unreadable document must not hide the rest of the history
        }
    }

    /** Deletes everything but the newest {@code maxEntriesPerAccount} documents of the account. */
    private void prune(MongoCollection<Document> col, UUID account) {
        Document filter = new Document("account", account.toString());
        Document cutoff = col.find(filter).sort(new Document("_id", -1)).skip(maxEntriesPerAccount).limit(1).first();
        if (cutoff == null) return;
        ObjectId id = cutoff.getObjectId("_id");
        col.deleteMany(new Document("account", account.toString()).append("_id", new Document("$lte", id)));
    }
}
