package com.skyblockexp.ezeconomy.command;

import com.skyblockexp.ezeconomy.api.ledger.LedgerCategory;
import com.skyblockexp.ezeconomy.api.ledger.LedgerQuery;

import java.util.Collection;

/**
 * Parses the optional arguments of the history and audit commands: any mix of a page number, a
 * category ({@code pay|bank|admin|shop|conversion|rollback|all}), a configured currency,
 * {@code since:<duration>} (such as {@code since:2h}) and {@code by:<name>}, in any order.
 */
public final class HistoryArgs {
    private HistoryArgs() {}

    /** Returns the query, or {@code null} if a token is none of page, category, or currency. */
    public static LedgerQuery parse(String[] tokens, Collection<String> currencies) {
        return parse(tokens, currencies, System.currentTimeMillis());
    }

    /** Same as above with an explicit "now", so {@code since:} can be tested. */
    public static LedgerQuery parse(String[] tokens, Collection<String> currencies, long now) {
        long since = 0L;
        String actor = null;
        int page = 1;
        LedgerCategory category = null;
        String currency = null;
        for (String token : tokens) {
            if (token.matches("\\d{1,6}")) {
                page = Integer.parseInt(token);
            } else if (token.toLowerCase().startsWith("since:")) {
                long millis = com.skyblockexp.ezeconomy.util.DurationParser.parseMillis(token.substring("since:".length()));
                if (millis < 0) return null;
                since = Math.max(1L, now - millis);
            } else if (token.toLowerCase().startsWith("by:") && token.length() > 3) {
                actor = token.substring(3);
            } else if (token.equalsIgnoreCase("all")) {
                category = null;
            } else if (LedgerCategory.parse(token) != null) {
                category = LedgerCategory.parse(token);
            } else if (containsIgnoreCase(currencies, token)) {
                currency = token.toLowerCase();
            } else {
                return null;
            }
        }
        return new LedgerQuery(currency, category, since, actor, page, LedgerQuery.DEFAULT_PAGE_SIZE);
    }

    private static boolean containsIgnoreCase(Collection<String> values, String token) {
        for (String value : values) {
            if (value.equalsIgnoreCase(token)) return true;
        }
        return false;
    }
}
