package com.skyblockexp.ezeconomy.command.bank;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.skyblockexp.ezeconomy.command.bank.BankResponseMessages.Outcome;
import com.skyblockexp.ezeconomy.core.VaultEconomyImpl;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.junit.jupiter.api.Test;

/** Follow-up to PR #199: Vault keeps stable English errors, the command layer localizes them. */
class BankResponseMessagesTest {

    @Test
    void classify_successResponse_isSuccess() {
        assertEquals(Outcome.SUCCESS, BankResponseMessages.classify(new EconomyResponse(1, 1, ResponseType.SUCCESS, null)));
    }

    @Test
    void classify_bankDoesNotExist_mapsToBankNotFound() {
        EconomyResponse r = new EconomyResponse(0, 0, ResponseType.FAILURE, VaultEconomyImpl.BANK_DOES_NOT_EXIST);
        assertEquals(Outcome.BANK_NOT_FOUND, BankResponseMessages.classify(r));
    }

    @Test
    void classify_insufficientFunds_mapsToInsufficientFunds() {
        EconomyResponse r = new EconomyResponse(0, 5, ResponseType.FAILURE, VaultEconomyImpl.INSUFFICIENT_FUNDS);
        assertEquals(Outcome.INSUFFICIENT_FUNDS, BankResponseMessages.classify(r));
    }

    @Test
    void classify_nullOrBlankMessage_isGenericFailure() {
        assertEquals(Outcome.GENERIC_FAILURE, BankResponseMessages.classify(null));
        assertEquals(Outcome.GENERIC_FAILURE,
                BankResponseMessages.classify(new EconomyResponse(0, 0, ResponseType.FAILURE, "  ")));
    }

    @Test
    void classify_notImplemented_usesCustomizableMessage() {
        EconomyResponse r = new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, "Bank support not implemented");
        assertEquals(Outcome.KEYED_MESSAGE, BankResponseMessages.classify(r));
        assertEquals("vault_bank_support_not_implemented", VaultEconomyImpl.messageKeyFor(r.errorMessage));
    }

    @Test
    void classify_knownVaultError_usesCustomizableMessage() {
        EconomyResponse r = new EconomyResponse(0, 0, ResponseType.FAILURE, "Unable to create bank");
        assertEquals(Outcome.KEYED_MESSAGE, BankResponseMessages.classify(r));
        assertEquals("vault_bank_create_failed", VaultEconomyImpl.messageKeyFor(r.errorMessage));
    }

    @Test
    void classify_unknownError_isPassedThrough() {
        EconomyResponse r = new EconomyResponse(0, 0, ResponseType.FAILURE, "Some third-party error");
        assertEquals(Outcome.RAW_MESSAGE, BankResponseMessages.classify(r));
    }
}
