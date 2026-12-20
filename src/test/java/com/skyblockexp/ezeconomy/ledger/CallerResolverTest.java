package com.skyblockexp.ezeconomy.ledger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.skyblockexp.ezeconomy.service.ledger.CallerResolver;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Names the plugin behind a Vault change in the history. The class-to-plugin lookup is faked here;
 * the real one is {@code JavaPlugin.getProvidingPlugin}.
 */
class CallerResolverTest {
    private static class ShopCode {}
    private static class OwnCode {}
    private static class VaultCode {}
    private static class ServerCode {}

    private String nameOf(Class<?> c) {
        if (c == ShopCode.class) return "ShopPlugin";
        if (c == OwnCode.class) return "EzEconomy";
        if (c == VaultCode.class) return "Vault";
        return null;
    }

    private final CallerResolver resolver = new CallerResolver(this::nameOf, Set.of("EzEconomy", "Vault"));

    private String resolveStack(Class<?>... stack) {
        return resolver.resolve(java.util.Arrays.<Class<?>>asList(stack).iterator());
    }

    @Test
    void returnsTheFirstForeignPluginSkippingEzEconomyVaultAndServerFrames() {
        assertEquals("ShopPlugin", resolveStack(OwnCode.class, VaultCode.class, ServerCode.class, ShopCode.class));
    }

    @Test
    void returnsNullWhenNoPluginIsOnTheStack() {
        assertNull(resolveStack(OwnCode.class, ServerCode.class));
    }

    @Test
    void realStackOfThisTest_hasNoPluginClassesSoItResolvesToNull() {
        // JUnit/JDK frames only: the production lookup answers null for them.
        CallerResolver real = new CallerResolver(c -> null, Set.of());
        assertNull(real.resolve());
    }
}
