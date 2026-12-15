---
title: PostTransactionEvent
nav_order: 3
parent: API Guide
grand_parent: Developer Reference
---

# PostTransactionEvent

Class: `com.skyblockexp.ezeconomy.api.events.PostTransactionEvent`

Overview:

- Fired after an attempted transaction completes (successfully or not).
- Not cancellable — this event is informational and intended for logging, metrics, UI updates, and integrations.
- Fired synchronously on the server main thread.

Fields / Accessors:

- `UUID getSource()` — the initiating account (may be `null`).
- `UUID getTarget()` — the target account (may be `null`).
- `BigDecimal getAmount()` — the amount involved in the attempted transaction.
- `TransactionType getType()` — the operation type.
- `boolean isSuccess()` — whether the operation succeeded.
- `BigDecimal getSourceBefore()` / `getSourceAfter()` — source balance before/after the operation.
- `BigDecimal getTargetBefore()` / `getTargetAfter()` — target balance before/after the operation.
- `String getCurrency()` — currency of the amount; set for `PAY`, may be `null` for other types.
- `BigDecimal getFee()` — fee paid on top of the amount; zero when none was charged.
- `UUID getFeeRecipient()` — who received the fee, or `null` if there was none or it was removed.

Player payments (`TransactionType.PAY`):

- Fired only after a successful payment, once per payee.
- `getAmount()` excludes the fee. The source balances reflect the debit of `amount + fee`.
- If the payee was paid in their preferred currency, the target balances are in that currency.
- See [`PlayerPayPlayerEvent`](PlayerPayPlayerEvent.md) for the fee contract.

Behavior and Guidance:

- Use `isSuccess()` to decide if follow-up work (e.g., notifications, external hooks) should run.
- Because both pre- and post-events run on the main thread, keep listeners fast and non-blocking.

Example usage (listener):

```java
@EventHandler
public void onPostTx(PostTransactionEvent e) {
    if (e.isSuccess() && e.getType() == TransactionType.PAY) {
        // increment metric or notify external system
    }
}
```
