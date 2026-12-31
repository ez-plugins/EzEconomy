package com.skyblockexp.ezeconomy.feature;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.service.PayAllExecutor;
import com.skyblockexp.ezeconomy.service.PaymentExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A conversion rate of 0 blocks one direction: cash cannot become gems, gems can become cash. */
class OneWayConversionFeatureTest {
    private TestSupport.MockStorage storage;
    private EzEconomyPlugin plugin;
    private PlayerMock payer;
    private PlayerMock payee;

    @BeforeEach
    void setup() {
        ServerMock server = MockBukkit.mock();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        storage = new TestSupport.MockStorage();
        TestSupport.injectField(plugin, "storage", storage);
        plugin.loadMessageProvider();
        new com.skyblockexp.ezeconomy.bootstrap.component.CommandsComponent(plugin).start();

        plugin.getConfig().set("multi-currency.enabled", true);
        plugin.getConfig().set("multi-currency.currencies.cash.decimals", 2);
        plugin.getConfig().set("multi-currency.currencies.gem.decimals", 0);
        plugin.getConfig().set("multi-currency.conversion.gem.cash", 100);
        plugin.getConfig().set("multi-currency.conversion.cash.gem", 0);

        payer = server.addPlayer("payer");
        payee = server.addPlayer("payee");
        plugin.getCurrencyPreferenceManager().setPreferredCurrency(payee.getUniqueId(), "gem");
        storage.setBalance(payer.getUniqueId(), "cash", 500.0);
    }

    @AfterEach
    void teardown() {
        TestSupport.tearDown();
    }

    @Test
    void convertCommand_refusesBlockedDirection() {
        payer.performCommand("currency convert cash gem 200");

        assertEquals(500.0, storage.getBalance(payer.getUniqueId(), "cash"), 0.0001);
        assertEquals(0.0, storage.getBalance(payer.getUniqueId(), "gem"), 0.0001);
    }

    @Test
    void pay_blockedConversion_creditsTheSentCurrency() {
        PaymentExecutor.execute(plugin, payer, "payee", BigDecimal.valueOf(200), "cash");

        assertEquals(300.0, storage.getBalance(payer.getUniqueId(), "cash"), 0.0001);
        assertEquals(200.0, storage.getBalance(payee.getUniqueId(), "cash"), 0.0001);
        assertEquals(0.0, storage.getBalance(payee.getUniqueId(), "gem"), 0.0001);
    }

    @Test
    void payAll_blockedConversion_creditsTheSentCurrency() {
        payer.addAttachment(plugin, "ezeconomy.payall", true);

        PayAllExecutor.execute(plugin, payer, BigDecimal.valueOf(200), "cash");

        assertEquals(200.0, storage.getBalance(payee.getUniqueId(), "cash"), 0.0001);
        assertEquals(0.0, storage.getBalance(payee.getUniqueId(), "gem"), 0.0001);
    }
}
