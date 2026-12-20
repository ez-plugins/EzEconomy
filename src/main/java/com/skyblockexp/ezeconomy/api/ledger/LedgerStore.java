package com.skyblockexp.ezeconomy.api.ledger;

import java.io.IOException;
import java.util.UUID;

/**
 * Append-only persistence for ledger entries. A {@link com.skyblockexp.ezeconomy.api.storage.StorageProvider}
 * hands one out so the history lives next to the balances. Implementations may block; callers run
 * them off the main thread.
 */
public interface LedgerStore {
    void append(LedgerEntry entry) throws IOException;

    /** Returns the requested page of an account's entries, newest first. */
    LedgerPage query(UUID account, LedgerQuery query) throws IOException;

    /** Same as {@link #query} across every account (the audit view); entries say which account they belong to. */
    LedgerPage queryAll(LedgerQuery query) throws IOException;
}
