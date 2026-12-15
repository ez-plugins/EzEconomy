---
title: PlayerPayPlayerEvent
nav_order: 4
parent: API Guide
grand_parent: Developer Reference
---

# PlayerPayPlayerEvent

Class: `com.skyblockexp.ezeconomy.api.events.PlayerPayPlayerEvent`

Overview:

- Specialized event that extends `PreTransactionEvent` for player-to-player payments.
- Fired before any money moves by `/pay`, `/pay confirm`, the pay GUI and `/pay *` / `/payall`.
- Cancellable; cancelling prevents the payment and tells the payer why.

Fields / Accessors:

- Inherits all fields from `PreTransactionEvent` (`getSource`, `getTarget`, `getAmount`, `getType`, cancellation helpers).
- `String getCurrency()`: the currency the payer pays in.
- `BigDecimal getFee()` / `setFee(BigDecimal)`: fee charged on top of the amount. Defaults to zero; negative or `null` values throw `IllegalArgumentException`.
- `UUID getFeeRecipient()` / `setFeeRecipient(UUID)`: who receives the fee. With no recipient the fee is removed from the economy.

## Timing and threading

- Always fired on the server main thread, also when the payment itself runs on a background thread.
- `/pay *` and `/payall` fire one event per recipient, all before any money moves. Cancelled recipients are skipped and the others are still paid.
- After a successful payment a [`PostTransactionEvent`](PostTransactionEvent.md) of type `PAY` is fired. If the payment fails or is cancelled, no `PAY` post event is fired.
- Do not record or charge anything in this event: the payment can still fail. Use the post event.

## Fee semantics

- The payer is debited `amount + fee`; the payee receives `amount` (converted if they prefer another currency).
- The fee is in the payment currency and is never converted.
- If the payer cannot cover `amount + fee`, nothing moves and they get the `not_enough_money` message. For `/pay *` this applies to the total of all recipients.
- The payer debit and payee credit happen together in the transfer. The fee recipient is credited right after; if that fails, the fee is refunded to the payer.
- Setting a fee replaces any earlier one. To stack fees use `setFee(getFee().add(myFee))`.
- Round the fee to the currency's decimals yourself.
- Payers with `ezeconomy.payall.bypasswithdraw` are not debited by `/pay *`, so no fee is charged.
- The built-in payment messages show the amount without the fee. Send your own message if the payer should see it.
- On the single-payee path the storage provider also fires its `TRANSFER` events, whose amount is `amount + fee`.

## Example

Charge a 5% tax and record it only once the payment succeeded:

```java
@EventHandler(ignoreCancelled = true)
public void onPlayerPay(PlayerPayPlayerEvent e) {
    BigDecimal tax = e.getAmount().multiply(new BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP);
    e.setFee(e.getFee().add(tax));
    e.setFeeRecipient(treasuryUuid); // omit to burn the tax
}

@EventHandler
public void onPaid(PostTransactionEvent e) {
    if (e.getType() == TransactionType.PAY && e.getFee().signum() > 0) {
        stats.record(e.getSource(), e.getCurrency(), e.getFee());
    }
}
```

Keep listeners fast and non-blocking.
