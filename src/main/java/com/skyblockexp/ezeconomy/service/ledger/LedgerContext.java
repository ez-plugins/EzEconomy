package com.skyblockexp.ezeconomy.service.ledger;

/**
 * Marks the current thread as "already recorded by the caller". The Vault hook records every
 * balance change made by other plugins as SHOP; code that records its own, more precise entry
 * (pay, /eco, bank) wraps its Vault calls here so the change is not logged twice.
 */
public final class LedgerContext {
    private static final ThreadLocal<Boolean> SUPPRESSED = new ThreadLocal<>();

    private LedgerContext() {}

    public static boolean isSuppressed() { return Boolean.TRUE.equals(SUPPRESSED.get()); }

    /** Runs {@code action} with automatic (Vault) recording switched off on this thread. */
    public static void suppressed(Runnable action) {
        Boolean previous = SUPPRESSED.get();
        SUPPRESSED.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            if (previous == null) SUPPRESSED.remove(); else SUPPRESSED.set(previous);
        }
    }

    public static <T> T suppressed(java.util.function.Supplier<T> action) {
        Boolean previous = SUPPRESSED.get();
        SUPPRESSED.set(Boolean.TRUE);
        try {
            return action.get();
        } finally {
            if (previous == null) SUPPRESSED.remove(); else SUPPRESSED.set(previous);
        }
    }

    /** Like {@link #suppressed(java.util.function.Supplier)} for work that may throw. */
    public static <T> T callSuppressed(java.util.concurrent.Callable<T> action) throws Exception {
        Boolean previous = SUPPRESSED.get();
        SUPPRESSED.set(Boolean.TRUE);
        try {
            return action.call();
        } finally {
            if (previous == null) SUPPRESSED.remove(); else SUPPRESSED.set(previous);
        }
    }
}
