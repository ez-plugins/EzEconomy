package com.skyblockexp.ezeconomy.service.ledger;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerEntry;
import com.skyblockexp.ezeconomy.api.ledger.LedgerPage;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Undoes what the ledger recorded for one account since a point in time: the net of those entries is
 * reversed per currency. Rollbacks are ledger entries too, so repeating the same rollback finds a
 * net of zero and changes nothing. Only the account itself is touched; the other side of a payment
 * keeps its money. A balance never goes below zero, so a rollback can fall short of the full amount.
 */
public final class RollbackService {
    /** The most entries one rollback reads; beyond this the plan says so and covers only the newest ones. */
    public static final int MAX_ENTRIES = 10_000;

    /** The balance operations a rollback needs; backed by the storage provider. */
    public interface Balances {
        double get(UUID account, String currency);
        boolean tryWithdraw(UUID account, String currency, double amount);
        void deposit(UUID account, String currency, double amount);
    }

    /** What a rollback would do. {@code net} is the sum of the entries; positive means the account gained. */
    public static final class Plan {
        private final UUID account;
        private final long since;
        private final int entryCount;
        private final Map<String, BigDecimal> net;
        private final boolean truncated;

        Plan(UUID account, long since, int entryCount, Map<String, BigDecimal> net, boolean truncated) {
            this.account = account;
            this.since = since;
            this.entryCount = entryCount;
            this.net = Collections.unmodifiableMap(net);
            this.truncated = truncated;
        }

        public UUID getAccount() { return account; }
        public long getSince() { return since; }
        public int getEntryCount() { return entryCount; }
        public Map<String, BigDecimal> getNet() { return net; }
        /** True when more than {@link #MAX_ENTRIES} entries matched and the oldest were not read. */
        public boolean isTruncated() { return truncated; }
        public boolean isEmpty() { return net.isEmpty(); }
    }

    /** What a rollback did. Amounts are positive; direction follows the plan's net. */
    public static final class Result {
        private final Map<String, BigDecimal> applied;
        private final Map<String, BigDecimal> shortfall;

        Result(Map<String, BigDecimal> applied, Map<String, BigDecimal> shortfall) {
            this.applied = Collections.unmodifiableMap(applied);
            this.shortfall = Collections.unmodifiableMap(shortfall);
        }

        /** Per currency, how much was actually reversed (absolute value). */
        public Map<String, BigDecimal> getApplied() { return applied; }
        /** Per currency, how much could not be reversed (the account no longer had the money). */
        public Map<String, BigDecimal> getShortfall() { return shortfall; }
    }

    private final LedgerService ledger;
    private final Balances balances;

    public RollbackService(LedgerService ledger, Balances balances) {
        this.ledger = ledger;
        this.balances = balances;
    }

    /** Reads the account's entries since {@code since} and works out what to reverse. */
    public CompletableFuture<Plan> plan(UUID account, long since) {
        LedgerQuery query = new LedgerQuery(null, null, since, null, 1, LedgerQuery.MAX_PAGE_SIZE);
        return collect(account, query, new ArrayList<LedgerEntry>()).thenApply(entries -> {
            boolean truncated = entries.size() >= MAX_ENTRIES;
            Map<String, BigDecimal> net = new LinkedHashMap<>();
            for (LedgerEntry entry : entries) {
                net.merge(entry.getCurrency(), entry.getAmount(), BigDecimal::add);
            }
            net.values().removeIf(v -> v.signum() == 0);
            return new Plan(account, since, entries.size(), net, truncated);
        });
    }

    private CompletableFuture<List<LedgerEntry>> collect(UUID account, LedgerQuery query, List<LedgerEntry> acc) {
        return ledger.query(account, query).thenCompose((LedgerPage page) -> {
            acc.addAll(page.getEntries());
            if (page.hasNext() && acc.size() < MAX_ENTRIES) return collect(account, query.withPage(page.getPage() + 1), acc);
            return CompletableFuture.completedFuture(acc);
        });
    }

    /**
     * Reverses {@code plan}. Blocks on storage, so call it off the main thread.
     *
     * @param actor name of the staff member, written to the ledger as the other party
     */
    public Result execute(Plan plan, String actor) {
        Map<String, BigDecimal> applied = new LinkedHashMap<>();
        Map<String, BigDecimal> shortfall = new LinkedHashMap<>();
        UUID account = plan.getAccount();
        for (Map.Entry<String, BigDecimal> e : plan.getNet().entrySet()) {
            String currency = e.getKey();
            BigDecimal net = e.getValue();
            BigDecimal done;
            if (net.signum() > 0) {
                // The account gained money: take it back, but never more than it has.
                BigDecimal have = BigDecimal.valueOf(balances.get(account, currency));
                BigDecimal take = net.min(have.max(BigDecimal.ZERO));
                done = take.signum() > 0 && balances.tryWithdraw(account, currency, take.doubleValue())
                        ? take : BigDecimal.ZERO;
            } else {
                balances.deposit(account, currency, net.negate().doubleValue());
                done = net.negate();
            }
            BigDecimal missing = net.abs().subtract(done);
            if (done.signum() > 0) {
                BigDecimal signed = net.signum() > 0 ? done.negate() : done;
                ledger.record(account, currency, signed, BigDecimal.valueOf(balances.get(account, currency)),
                        LedgerCategory.ROLLBACK, actor,
                        "undid " + plan.getEntryCount() + " entries since " + new java.util.Date(plan.getSince()));
            }
            applied.put(currency, done);
            if (missing.signum() > 0) shortfall.put(currency, missing);
        }
        return new Result(applied, shortfall);
    }
}
