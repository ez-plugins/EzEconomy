package com.skyblockexp.ezeconomy.tabcomplete;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import com.skyblockexp.ezeconomy.core.EzEconomyPlugin;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Tab completion for /ezeconomy admin command and its subcommands.
 * Professional, context-aware, and permission-sensitive.
 */
public class EzEconomyCommandTabCompleter implements TabCompleter {
    private final EzEconomyPlugin plugin;
    private static final List<String> SUBCOMMANDS = Arrays.asList(
            "cleanup", "dailyreset", "reload", "reloadmessages", "database", "spool", "audit", "rollback", "export", "import"
    );
    private static final List<String> DATABASE_SUBS = Arrays.asList(
            "info"
    );
        private static final List<String> SPOOL_SUBS = Arrays.asList(
            "size", "replay"
        );

    public EzEconomyCommandTabCompleter(EzEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return SUBCOMMANDS.stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase()))
                    // Do not offer the balance files to someone who may not use them.
                    .filter(s -> !(s.equals("export") || s.equals("import")) || sender.hasPermission("ezeconomy." + s))
                    .collect(Collectors.toList());
        }
        if (args[0].equalsIgnoreCase("import") && sender.hasPermission("ezeconomy.import")) {
            if (args.length == 2) {
                return Arrays.stream(com.skyblockexp.ezeconomy.service.ExternalEconomySource.values())
                        .map(com.skyblockexp.ezeconomy.service.ExternalEconomySource::getCommandName)
                        .filter(s -> s.startsWith(args[1].toLowerCase()))
                        .collect(Collectors.toList());
            }
            if (args.length == 3 && "confirm".startsWith(args[2].toLowerCase())) {
                return Collections.singletonList("confirm");
            }
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("database")) {
            return DATABASE_SUBS.stream()
                    .filter(s -> s.startsWith(args[1].toLowerCase()))
                    .collect(Collectors.toList());
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("spool")) {
            return SPOOL_SUBS.stream()
                    .filter(s -> s.startsWith(args[1].toLowerCase()))
                    .collect(Collectors.toList());
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("audit") || args[0].equalsIgnoreCase("rollback"))) {
            List<String> names = new ArrayList<>(PlayerNameSuggester.suggest(plugin, args[1]));
            if (args[0].equalsIgnoreCase("audit") && "*".startsWith(args[1])) names.add("*");
            return names;
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("rollback")) {
            return Arrays.asList("30m", "1h", "6h", "1d", "1w").stream()
                    .filter(s -> s.startsWith(args[2].toLowerCase())).collect(Collectors.toList());
        }
        if (args.length == 4 && args[0].equalsIgnoreCase("rollback") && "confirm".startsWith(args[3].toLowerCase())) {
            return Collections.singletonList("confirm");
        }
        if (args.length >= 3 && args[0].equalsIgnoreCase("audit")) {
            String lower = args[args.length - 1].toLowerCase();
            List<String> out = new ArrayList<>();
            for (com.skyblockexp.ezeconomy.api.ledger.LedgerCategory c : com.skyblockexp.ezeconomy.api.ledger.LedgerCategory.values()) {
                if (c.name().toLowerCase().startsWith(lower)) out.add(c.name().toLowerCase());
            }
            for (String s : Arrays.asList("all", "since:1h", "since:1d", "by:")) {
                if (s.startsWith(lower)) out.add(s);
            }
            return out;
        }
        return Collections.emptyList();
    }
}
