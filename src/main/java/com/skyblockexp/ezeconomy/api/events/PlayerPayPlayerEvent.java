package com.skyblockexp.ezeconomy.api.events;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Fired before a player-to-player payment moves any money.
 *
 * <p>Listeners may cancel the payment, or add a fee with {@link #setFee(BigDecimal)}. The payer is
 * then charged {@code amount + fee} while the payee receives {@code amount}. The fee is in the
 * payment currency and is removed from the economy unless a fee recipient is set.</p>
 *
 * <p>Always fired on the server main thread, once per payee. A successful payment is followed by a
 * {@link PostTransactionEvent} of type {@link TransactionType#PAY}.</p>
 */
public class PlayerPayPlayerEvent extends PreTransactionEvent {
    private final String currency;
    private BigDecimal fee = BigDecimal.ZERO;
    private UUID feeRecipient;

    public PlayerPayPlayerEvent(UUID payer, UUID payee, BigDecimal amount) {
        this(payer, payee, amount, null);
    }

    public PlayerPayPlayerEvent(UUID payer, UUID payee, BigDecimal amount, String currency) {
        super(payer, payee, amount, TransactionType.PAY);
        this.currency = currency;
    }

    /** Currency the payer pays in, or {@code null} if the event was created without one. */
    public String getCurrency() {
        return currency;
    }

    /** Fee charged to the payer on top of {@link #getAmount()}. Never {@code null}. */
    public BigDecimal getFee() {
        return fee;
    }

    /**
     * Sets the total fee for this payment. This replaces any fee set by an earlier listener; to
     * stack fees, use {@code setFee(getFee().add(myFee))}.
     *
     * @param fee zero or positive amount in the payment currency
     * @throws IllegalArgumentException if {@code fee} is {@code null} or negative
     */
    public void setFee(BigDecimal fee) {
        if (fee == null || fee.signum() < 0) {
            throw new IllegalArgumentException("fee must be zero or positive, got " + fee);
        }
        this.fee = fee;
    }

    /** Account that receives the fee, or {@code null} if the fee is removed from the economy. */
    public UUID getFeeRecipient() {
        return feeRecipient;
    }

    public void setFeeRecipient(UUID feeRecipient) {
        this.feeRecipient = feeRecipient;
    }
}
