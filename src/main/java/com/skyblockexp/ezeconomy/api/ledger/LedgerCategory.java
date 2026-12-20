package com.skyblockexp.ezeconomy.api.ledger;

import java.util.Locale;

/** Why a balance changed. Used to filter a player's transaction history. */
public enum LedgerCategory {
    /** Player-to-player payments ({@code /pay}), including fees. */
    PAY,
    /** Money moved between a wallet and a bank account. */
    BANK,
    /** Changes made by staff through {@code /eco give|take|set}. */
    ADMIN,
    /** Changes made by other plugins through Vault (shops, jobs, quests, ...). */
    SHOP,
    /** Currency conversions made with {@code /currency}. */
    CONVERSION,
    /** A rollback by staff ({@code /ezeconomy rollback}) that undid earlier entries. */
    ROLLBACK;

    /** Parses a user-supplied filter name; returns {@code null} for unknown or empty input. */
    public static LedgerCategory parse(String input) {
        if (input == null) return null;
        String trimmed = input.trim().toUpperCase(Locale.ROOT);
        for (LedgerCategory category : values()) {
            if (category.name().equals(trimmed)) return category;
        }
        return null;
    }
}
