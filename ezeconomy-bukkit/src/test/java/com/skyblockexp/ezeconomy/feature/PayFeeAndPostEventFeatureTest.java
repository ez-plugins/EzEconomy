package com.skyblockexp.ezeconomy.feature;

import com.skyblockexp.ezeconomy.api.events.PlayerPayPlayerEvent;
import com.skyblockexp.ezeconomy.api.events.PostTransactionEvent;
import com.skyblockexp.ezeconomy.api.events.TransactionType;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.manager.CurrencyPreferenceManager;
import com.skyblockexp.ezeconomy.service.PaymentExecutor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Issue #211: listeners can add a fee to /pay and observe successful payments. */
class PayFeeAndPostEventFeatureTest {
    private static final String DOLLAR = "dollar";

    private ServerMock server;
    private EzEconomyPlugin plugin;
    private TestSupport.MockStorage storage;
    private PlayerMock payer;
    private PlayerMock payee;
    private final UUID treasury = UUID.randomUUID();
    private final List<PostTransactionEvent> payPosts = new ArrayList<>();

    @BeforeEach
    void setup() {
        server = (ServerMock) TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        storage = new TestSupport.MockStorage();
        TestSupport.injectField(plugin, "storage", storage);
        plugin.loadMessageProvider();
        payer = server.addPlayer("payer");
        payee = server.addPlayer("payee");
        storage.setBalance(payer.getUniqueId(), DOLLAR, 100.0);
        register(new Listener() {
            @EventHandler
            public void onPost(PostTransactionEvent event) {
                if (event.getType() == TransactionType.PAY) payPosts.add(event);
            }
        });
    }

    @AfterEach
    void teardown() {
        TestSupport.tearDown();
    }

    private void register(Listener listener) {
        server.getPluginManager().registerEvents(listener, plugin);
    }

    private void chargeFee(String fee, UUID recipient) {
        register(new Listener() {
            @EventHandler
            public void onPay(PlayerPayPlayerEvent event) {
                event.setFee(new BigDecimal(fee));
                event.setFeeRecipient(recipient);
            }
        });
    }

    private void pay(String amount) {
        PaymentExecutor.execute(plugin, payer, "payee", new BigDecimal(amount), DOLLAR);
    }

    private double balance(UUID uuid) {
        return storage.getBalance(uuid, DOLLAR);
    }

    @Test
    void fee_isDebitedOnTopOfAmountAndCreditedToFeeRecipient() {
        chargeFee("2.5", treasury);

        pay("10");

        assertEquals(87.5, balance(payer.getUniqueId()), 1e-9);
        assertEquals(10.0, balance(payee.getUniqueId()), 1e-9);
        assertEquals(2.5, balance(treasury), 1e-9);
        assertEquals(1, payPosts.size());
        PostTransactionEvent post = payPosts.get(0);
        assertEquals(payer.getUniqueId(), post.getSource());
        assertEquals(payee.getUniqueId(), post.getTarget());
        assertEquals(0, post.getAmount().compareTo(BigDecimal.TEN));
        assertEquals(0, post.getFee().compareTo(new BigDecimal("2.5")));
        assertEquals(treasury, post.getFeeRecipient());
        assertEquals(DOLLAR, post.getCurrency());
        assertEquals(100.0, post.getSourceBefore().doubleValue(), 1e-9);
        assertEquals(87.5, post.getSourceAfter().doubleValue(), 1e-9);
    }

    @Test
    void feeWithoutRecipient_isRemovedFromTheEconomy() {
        chargeFee("2.5", null);

        pay("10");

        assertEquals(87.5, balance(payer.getUniqueId()), 1e-9);
        assertEquals(10.0, balance(payee.getUniqueId()), 1e-9);
    }

    @Test
    void balanceBelowAmountPlusFee_movesNothingAndFiresNoPostEvent() {
        chargeFee("1", treasury);

        pay("100");

        assertEquals(100.0, balance(payer.getUniqueId()), 1e-9);
        assertEquals(0.0, balance(payee.getUniqueId()), 1e-9);
        assertEquals(0.0, balance(treasury), 1e-9);
        assertTrue(payPosts.isEmpty());
    }

    @Test
    void convertedCurrencyPayment_chargesFeeInPaymentCurrency() {
        plugin.getConfig().set("multi-currency.conversion.dollar.euro", "2.0");
        plugin.getConfig().set("multi-currency.currencies.dollar.decimals", 2);
        plugin.getConfig().set("multi-currency.currencies.euro.decimals", 2);
        plugin.setCurrencyPreferenceManager(new CurrencyPreferenceManager(plugin) {
            @Override
            public String getPreferredCurrency(UUID uuid) {
                return uuid.equals(payee.getUniqueId()) ? "euro" : DOLLAR;
            }
        });
        chargeFee("2", treasury);

        pay("10");

        assertEquals(88.0, balance(payer.getUniqueId()), 1e-9);
        assertEquals(20.0, storage.getBalance(payee.getUniqueId(), "euro"), 1e-9);
        assertEquals(2.0, balance(treasury), 1e-9);
        assertEquals(1, payPosts.size());
        assertEquals(20.0, payPosts.get(0).getTargetAfter().doubleValue(), 1e-9);
    }

    @Test
    void payAll_appliesFeesAndSkipsCancelledRecipients() {
        PlayerMock other = server.addPlayer("other");
        payer.addAttachment(plugin, "ezeconomy.pay", true);
        payer.addAttachment(plugin, "ezeconomy.payall", true);
        chargeFee("1", treasury);
        register(new Listener() {
            @EventHandler
            public void onPay(PlayerPayPlayerEvent event) {
                if (event.getTarget().equals(other.getUniqueId())) event.setCancelled(true);
            }
        });

        payer.performCommand("payall 10");

        assertEquals(89.0, balance(payer.getUniqueId()), 1e-9);
        assertEquals(10.0, balance(payee.getUniqueId()), 1e-9);
        assertEquals(0.0, balance(other.getUniqueId()), 1e-9);
        assertEquals(1.0, balance(treasury), 1e-9);
        assertEquals(1, payPosts.size());
        assertEquals(payee.getUniqueId(), payPosts.get(0).getTarget());
    }

    @Test
    void payAll_balanceCoveringAmountsButNotFees_movesNothing() {
        PlayerMock other = server.addPlayer("other");
        payer.addAttachment(plugin, "ezeconomy.pay", true);
        payer.addAttachment(plugin, "ezeconomy.payall", true);
        chargeFee("1", treasury);

        payer.performCommand("payall 50");

        assertEquals(100.0, balance(payer.getUniqueId()), 1e-9);
        assertEquals(0.0, balance(payee.getUniqueId()), 1e-9);
        assertEquals(0.0, balance(other.getUniqueId()), 1e-9);
        assertTrue(payPosts.isEmpty());
    }

    @Test
    void confirmedPayAll_paysEveryoneThroughTheSameEvents() {
        payer.addAttachment(plugin, "ezeconomy.pay", true);
        payer.addAttachment(plugin, "ezeconomy.payall", true);
        plugin.getConfig().set("pay.confirmation.threshold", 5.0);
        chargeFee("1", treasury);

        payer.performCommand("payall 10");
        payer.performCommand("pay confirm");

        assertEquals(89.0, balance(payer.getUniqueId()), 1e-9);
        assertEquals(10.0, balance(payee.getUniqueId()), 1e-9);
        assertEquals(1, payPosts.size());
    }

    @Test
    void setFee_rejectsNegativeAndNullFees() {
        PlayerPayPlayerEvent event = new PlayerPayPlayerEvent(treasury, treasury, BigDecimal.ONE, DOLLAR);

        assertThrows(IllegalArgumentException.class, () -> event.setFee(new BigDecimal("-1")));
        assertThrows(IllegalArgumentException.class, () -> event.setFee(null));
        assertEquals(BigDecimal.ZERO, event.getFee());
    }
}
