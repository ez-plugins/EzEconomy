package com.skyblockexp.ezeconomy.security;

import com.skyblockexp.ezeconomy.api.events.BankPreTransactionEvent;
import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.core.Money;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import com.skyblockexp.ezeconomy.gui.GuiListener;
import com.skyblockexp.ezeconomy.gui.PayConfirmGui;
import com.skyblockexp.ezeconomy.service.PaymentExecutor;
import com.skyblockexp.ezeconomy.util.CurrencyUtil;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Security audit: each test performs an abuse a normal player (or plugin) could attempt. */
class EconomyAbuseTest {
    private static final String DOLLAR = "dollar";

    private ServerMock server;
    private EzEconomyPlugin plugin;
    private PlayerMock owner;
    private PlayerMock attacker;

    @BeforeEach
    void setup() {
        server = (ServerMock) TestSupport.setupMockServer();
        plugin = MockBukkit.load(EzEconomyPlugin.class);
        plugin.getConfig().set("banking.auto-create-on-join", false);
        plugin.loadMessageProvider();
        owner = server.addPlayer("owner");
        attacker = server.addPlayer("attacker");
        storage().setBalance(owner.getUniqueId(), DOLLAR, 1000.0);
        storage().setBalance(attacker.getUniqueId(), DOLLAR, 50.0);
    }

    @AfterEach
    void teardown() {
        TestSupport.tearDown();
    }

    private StorageProvider storage() {
        return plugin.getStorageOrWarn();
    }

    private double wallet(PlayerMock player) {
        return storage().getBalance(player.getUniqueId(), DOLLAR);
    }

    private double bank(String name) {
        return storage().getBankBalance(name, DOLLAR);
    }

    private void createBankWith(String name, double funds) {
        assertTrue(storage().createBank(name, owner.getUniqueId()));
        storage().setBankBalance(name, DOLLAR, funds);
    }

    // ---- banks ----

    @Test
    void bankWithdraw_byStranger_leavesBankUntouched() {
        createBankWith("vault", 500.0);

        attacker.performCommand("bank withdraw vault 500");

        assertEquals(500.0, bank("vault"), 1e-9);
        assertEquals(50.0, wallet(attacker), 1e-9);
    }

    @Test
    void bankWithdraw_byOwnerAndMember_works() {
        createBankWith("vault", 500.0);
        storage().addBankMember("vault", attacker.getUniqueId());

        owner.performCommand("bank withdraw vault 100");
        attacker.performCommand("bank withdraw vault 25");

        assertEquals(375.0, bank("vault"), 1e-9);
        assertEquals(1100.0, wallet(owner), 1e-9);
        assertEquals(75.0, wallet(attacker), 1e-9);
    }

    @Test
    void bankDeposit_isAllowedForDefaultPlayers() {
        createBankWith("vault", 0.0);

        owner.performCommand("bank deposit vault 100");

        assertEquals(100.0, bank("vault"), 1e-9);
        assertEquals(900.0, wallet(owner), 1e-9);
    }

    @Test
    void bankDeposit_shorthand_doesNotPayIntoSomeoneElsesBankWithYourName() {
        assertTrue(storage().createBank("attacker", owner.getUniqueId()));

        attacker.performCommand("bank deposit 50");

        assertEquals(50.0, wallet(attacker), 1e-9);
        assertEquals(0.0, bank("attacker"), 1e-9);
    }

    @Test
    void bankDeposit_unparseableAmount_changesNothing() {
        owner.setOp(true);
        createBankWith("vault", 500.0);

        owner.performCommand("bank deposit vault abc");

        assertEquals(1000.0, wallet(owner), 1e-9);
        assertEquals(500.0, bank("vault"), 1e-9);
    }

    @Test
    void bankWithdraw_unparseableAmount_changesNothing() {
        createBankWith("vault", 500.0);

        owner.performCommand("bank withdraw vault abc");

        assertEquals(1000.0, wallet(owner), 1e-9);
        assertEquals(500.0, bank("vault"), 1e-9);
    }

    @Test
    void bankDeposit_refusedByAnotherPlugin_keepsWalletMoney() {
        owner.setOp(true);
        createBankWith("vault", 0.0);
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onBank(BankPreTransactionEvent event) {
                event.setCancelled(true);
            }
        }, plugin);

        owner.performCommand("bank deposit vault 100");

        assertEquals(1000.0, wallet(owner), 1e-9);
        assertEquals(0.0, bank("vault"), 1e-9);
    }

    @Test
    void bankDeposit_intoABankThatDoesNotExist_keepsWalletMoney() {
        owner.performCommand("bank deposit typo 100");

        assertEquals(1000.0, wallet(owner), 1e-9);
    }

    @Test
    void bankAddMember_byNonOwnerHoldingThePermission_isRefused() {
        createBankWith("vault", 500.0);
        attacker.addAttachment(plugin, "ezeconomy.user.bank.addmember", true);

        attacker.performCommand("bank addmember vault attacker");

        assertFalse(storage().isBankMember("vault", attacker.getUniqueId()));
    }

    @Test
    void bankCreate_rejectsNamesThatBreakTheStorageLayout() {
        attacker.performCommand("bank create owner.balances");

        assertFalse(storage().bankExists("owner"));
        assertFalse(storage().bankExists("owner.balances"));
    }

    // ---- amounts from plugins through Vault ----

    @Test
    void vault_rejectsNegativeAndNonFiniteAmounts() {
        Economy economy = plugin.getEconomy();
        createBankWith("vault", 500.0);

        assertFalse(economy.withdrawPlayer(attacker, -100.0).transactionSuccess());
        assertFalse(economy.withdrawPlayer(attacker, Double.NaN).transactionSuccess());
        assertFalse(economy.depositPlayer(attacker, -100.0).transactionSuccess());
        assertFalse(economy.depositPlayer(attacker, Double.NaN).transactionSuccess());
        assertFalse(economy.depositPlayer(attacker, Double.POSITIVE_INFINITY).transactionSuccess());
        assertFalse(economy.bankWithdraw("vault", -100.0).transactionSuccess());
        assertFalse(economy.bankDeposit("vault", Double.NaN).transactionSuccess());

        assertEquals(50.0, economy.getBalance(attacker), 1e-9);
        assertEquals(500.0, bank("vault"), 1e-9);
    }

    @Test
    void corruptedNaNBalance_cannotBeSpent() {
        storage().setBalance(attacker.getUniqueId(), DOLLAR, Double.NaN);

        assertFalse(storage().tryWithdraw(attacker.getUniqueId(), DOLLAR, 1_000_000.0));
    }

    // ---- negative payments ----

    private void chat(PlayerMock player, String message) {
        new GuiListener(plugin).onPlayerChat(
                new AsyncPlayerChatEvent(false, player, message, new HashSet<>()));
    }

    @Test
    void guiCustomAmount_negative_createsNoPendingPayment() {
        plugin.getPayFlowManager().startAwaiting(attacker.getUniqueId(), owner.getUniqueId(), "owner");

        chat(attacker, "-500");

        assertFalse(plugin.getPayFlowManager().isPendingConfirm(attacker.getUniqueId()));
    }

    @Test
    void guiCustomAmount_keepsTheSelectedCurrency() {
        plugin.getPayFlowManager().setCurrency(attacker.getUniqueId(), "euro");
        plugin.getPayFlowManager().startAwaiting(attacker.getUniqueId(), owner.getUniqueId(), "owner");

        chat(attacker, "5");

        assertEquals("euro", plugin.getPayFlowManager().getPendingTransfer(attacker.getUniqueId()).getCurrency());
    }

    @Test
    void payment_negativeAmount_toPlayerPreferringAnotherCurrency_takesNothing() {
        plugin.getConfig().set("multi-currency.enabled", true);
        plugin.getCurrencyPreferenceManager().setPreferredCurrency(owner.getUniqueId(), "euro");
        storage().setBalance(owner.getUniqueId(), "euro", 800.0);

        PaymentExecutor.execute(plugin, attacker, "owner", new BigDecimal("-500"), DOLLAR);

        assertEquals(800.0, storage().getBalance(owner.getUniqueId(), "euro"), 1e-9);
        assertEquals(50.0, wallet(attacker), 1e-9);
    }

    // ---- currency conversion ----

    @Test
    void conversion_roundTripNeverCreatesMoney() {
        plugin.getConfig().set("multi-currency.enabled", true);

        attacker.performCommand("currency convert dollar gem 50");
        double gems = storage().getBalance(attacker.getUniqueId(), "gem");
        if (gems > 0) {
            attacker.performCommand("currency convert gem dollar " + (long) gems);
        }

        assertTrue(wallet(attacker) <= 50.0 + 1e-9, "wallet grew to " + wallet(attacker));
    }

    @Test
    void shippedConversionRates_haveNoProfitableCycle() {
        String[] currencies = {DOLLAR, "euro", "gem"};
        for (String a : currencies) {
            for (String b : currencies) {
                for (String c : currencies) {
                    if (a.equals(b) || b.equals(c) || a.equals(c)) continue;
                    double start = 1_000_000.0;
                    double end = CurrencyUtil.convert(plugin,
                            CurrencyUtil.convert(plugin, CurrencyUtil.convert(plugin, start, a, b), b, c), c, a);
                    assertTrue(end <= start, a + " -> " + b + " -> " + c + " -> " + a + " gives " + end);
                }
            }
        }
    }

    // ---- GUI spoofing ----

    @Test
    void chestRenamedToAPluginTitle_cannotTriggerPayments() {
        InventoryHolder chestLikeHolder = () -> null;
        Inventory fake = Bukkit.createInventory(chestLikeHolder, 9, "EzEconomy - Confirm Pay");
        attacker.openInventory(fake);
        InventoryClickEvent click = new InventoryClickEvent(attacker.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, InventoryAction.PICKUP_ALL);

        new GuiListener(plugin).onInventoryClick(click);

        assertFalse(click.isCancelled(), "a player-made container must not be treated as a plugin menu");
    }

    // ---- GUI permissions and item safety ----

    @Test
    void guiConfirm_withoutPayPermission_movesNothing() {
        attacker.addAttachment(plugin, "ezeconomy.user.pay", false);
        plugin.getPayFlowManager().createPendingTransfer(attacker.getUniqueId(), owner.getUniqueId(), "owner",
                Money.of(BigDecimal.TEN, DOLLAR), DOLLAR, System.currentTimeMillis() + 30_000L);
        PayConfirmGui.open(plugin, attacker, "owner", "10", DOLLAR);
        Inventory menu = attacker.getOpenInventory().getTopInventory();
        int confirm = -1;
        for (int slot = 0; slot < menu.getSize(); slot++) {
            ItemStack item = menu.getItem(slot);
            if (item != null && item.getItemMeta().getDisplayName().contains("Confirm")) confirm = slot;
        }
        assertTrue(confirm >= 0, "confirm button not found");

        new GuiListener(plugin).onInventoryClick(new InventoryClickEvent(attacker.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, confirm, ClickType.LEFT, InventoryAction.PICKUP_ALL));

        assertEquals(50.0, wallet(attacker), 1e-9);
        assertEquals(1000.0, wallet(owner), 1e-9);
    }

    @Test
    void draggingItemsIntoAMenu_isCancelled() {
        PayConfirmGui.open(plugin, attacker, "owner", "10", DOLLAR);
        ItemStack dirt = new ItemStack(Material.DIRT, 2);
        InventoryDragEvent drag = new InventoryDragEvent(attacker.getOpenInventory(), null, dirt, false,
                Map.of(0, new ItemStack(Material.DIRT, 1)));

        new GuiListener(plugin).onInventoryDrag(drag);

        assertTrue(drag.isCancelled());
    }

    @Test
    void conversionToAWholeUnitCurrency_takesOnlyWhatWasConverted() {
        plugin.getConfig().set("multi-currency.enabled", true);
        storage().setBalance(attacker.getUniqueId(), DOLLAR, 150.0);

        attacker.performCommand("currency convert dollar gem 150");

        assertEquals(1.0, storage().getBalance(attacker.getUniqueId(), "gem"), 1e-9);
        assertEquals(50.0, wallet(attacker), 1e-9);
    }

    // ---- amount parsing ----

    @Test
    void amountParsing_rejectsTrailingGarbageInsteadOfReadingAPrefix() {
        for (String input : new String[] {"1O00", "10abc", "5..5"}) {
            assertNull(com.skyblockexp.ezeconomy.util.NumberUtil.parseMoney(input, DOLLAR), input);
        }
        Money ok = com.skyblockexp.ezeconomy.util.NumberUtil.parseMoney("1,234.50", DOLLAR);
        assertEquals(0, ok.getAmount().compareTo(new BigDecimal("1234.50")));
    }
}
