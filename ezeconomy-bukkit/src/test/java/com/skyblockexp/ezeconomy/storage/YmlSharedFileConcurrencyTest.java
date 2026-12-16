package com.skyblockexp.ezeconomy.storage;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.feature.support.TestSupport;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A bank lives in its owner's player file, so wallet and bank writes from different threads
 * (offline payments, bank creation on join) must not overwrite each other.
 */
class YmlSharedFileConcurrencyTest {

    private static final int ROUNDS = 300;
    private YMLStorageProvider storage;

    @BeforeEach
    void setup() throws Exception {
        TestSupport.setupMockServer();
        EzEconomyPlugin plugin = MockBukkit.load(EzEconomyPlugin.class);
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("yml.data-folder", "concurrency-" + UUID.randomUUID());
        storage = new YMLStorageProvider(plugin, cfg);
    }

    @AfterEach
    void teardown() {
        MockBukkit.unmock();
    }

    @Test
    void walletAndBankDeposits_fromTwoThreads_keepEveryDeposit() throws Exception {
        UUID owner = UUID.randomUUID();
        storage.createBank("vault", owner);
        Thread wallet = new Thread(() -> {
            for (int i = 0; i < ROUNDS; i++) {
                storage.deposit(owner, "dollar", 1.0);
            }
        });

        wallet.start();
        for (int i = 0; i < ROUNDS; i++) {
            storage.depositBank("vault", "dollar", 1.0);
        }
        wallet.join();

        assertEquals(ROUNDS, storage.getBalance(owner, "dollar"), 0.0001);
        assertEquals(ROUNDS, storage.getBankBalance("vault", "dollar"), 0.0001);
    }
}
