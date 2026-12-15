package com.skyblockexp.ezeconomy.command.bank;

import com.skyblockexp.ezeconomy.api.storage.StorageProvider;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Who may act on a bank. Console and holders of {@code ezeconomy.bank.admin} may act on any bank. */
final class BankAccess {
    private BankAccess() {}

    static boolean isOwner(StorageProvider storage, CommandSender sender, String bank) {
        if (!(sender instanceof Player) || sender.hasPermission("ezeconomy.bank.admin")) return true;
        return storage.isBankOwner(bank, ((Player) sender).getUniqueId());
    }

    static boolean isOwnerOrMember(StorageProvider storage, CommandSender sender, String bank) {
        if (isOwner(storage, sender, bank)) return true;
        return storage.isBankMember(bank, ((Player) sender).getUniqueId());
    }
}
