package com.skyblockexp.ezeconomy.command.bank;

import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import com.skyblockexp.ezeconomy.core.VaultEconomyImpl;
import com.skyblockexp.ezeconomy.util.MessageUtils;
import java.util.Map;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.command.CommandSender;

/**
 * Translates failed Vault {@link EconomyResponse}s into localized player messages.
 * The Vault layer keeps stable English error strings; localization happens here only.
 */
final class BankResponseMessages {

    /** How a Vault response should be presented to the player. */
    enum Outcome { SUCCESS, BANK_NOT_FOUND, INSUFFICIENT_FUNDS, GENERIC_FAILURE, KEYED_MESSAGE, RAW_MESSAGE }

    private BankResponseMessages() {}

    static Outcome classify(EconomyResponse response) {
        if (response != null && response.type != EconomyResponse.ResponseType.FAILURE
                && response.type != EconomyResponse.ResponseType.NOT_IMPLEMENTED) {
            return Outcome.SUCCESS;
        }
        String message = response == null ? null : response.errorMessage;
        if (message == null || message.isBlank()) {
            return Outcome.GENERIC_FAILURE;
        }
        if (message.startsWith(VaultEconomyImpl.BANK_DOES_NOT_EXIST)) {
            return Outcome.BANK_NOT_FOUND;
        }
        if (message.startsWith(VaultEconomyImpl.INSUFFICIENT_FUNDS)) {
            return Outcome.INSUFFICIENT_FUNDS;
        }
        if (VaultEconomyImpl.messageKeyFor(message) != null) {
            return Outcome.KEYED_MESSAGE;
        }
        return Outcome.RAW_MESSAGE;
    }

    /**
     * Sends a localized message when the response is a failure.
     *
     * @return {@code true} if the response was a failure and the sender was notified
     */
    static boolean handleFailure(CommandSender sender, EzEconomyPlugin plugin, EconomyResponse response, String bankName) {
        switch (classify(response)) {
            case SUCCESS:
                return false;
            case BANK_NOT_FOUND:
                MessageUtils.send(sender, plugin, "bank_not_found", Map.of("name", String.valueOf(bankName)));
                return true;
            case INSUFFICIENT_FUNDS:
                MessageUtils.send(sender, plugin, "not_enough_money");
                return true;
            case KEYED_MESSAGE:
                MessageUtils.send(sender, plugin, VaultEconomyImpl.messageKeyFor(response.errorMessage),
                        Map.of("name", String.valueOf(bankName)));
                return true;
            case RAW_MESSAGE:
                sender.sendMessage(MessageUtils.color(plugin, response.errorMessage));
                return true;
            default:
                MessageUtils.send(sender, plugin, "bank_operation_failed");
                return true;
        }
    }
}
