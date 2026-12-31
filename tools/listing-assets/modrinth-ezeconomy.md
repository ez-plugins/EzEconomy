# EzEconomy – Minecraft Economy Plugin for Vault

**EzEconomy** is a modern **Minecraft economy plugin** and **Vault economy provider** for servers on **1.17 – 26.4.1**. It supports **multi-currency**, **player banks**, **async caching** and **MySQL, SQLite, MongoDB or YML storage**. It works with every Vault-compatible plugin: shops, auctions, jobs, land claims and more.

[![EzEconomy – Minecraft economy plugin for Vault](https://i.ibb.co/jvx09srX/ez-economy-plugin-header.png)](https://github.com/ez-plugins/EzEconomy/blob/main/README.md)

[![Documentation](https://i.ibb.co/dskCvgLP/documentation-button-1.png)](https://github.com/ez-plugins/EzEconomy/blob/main/README.md)
[![Discord support](https://i.ibb.co/Wpy2w1cH/support-button-1.png)](https://discord.gg/yWP95XfmBS)

**Languages:** English, Español, Nederlands, 中文, Français

---

## Why choose EzEconomy as your Minecraft economy plugin?

- **Vault economy provider:** registers automatically, with no extra setup
- **Multi-currency:** optional per-player currencies with configurable conversion rates, one-way if you want (set a rate to `0`)
- **Player banks:** create, deposit, withdraw and manage members
- **Thread-safe:** balance changes are applied atomically
- **Flexible storage:** YML, SQLite, MySQL, MongoDB or your own custom provider
- **PlaceholderAPI support:** show balances in chat, scoreboards and tab lists
- **Wide version support:** Minecraft 1.17 to 26.4.1 on Spigot and Paper
- **Transaction history:** see where money went, per player, with filters and a paged GUI
- **Audit log and rollback:** staff can review any account and undo a time window safely
- **Granular permissions:** per command and per bank action

## Commands

| Command | Description |
|---|---|
| `/balance [player]` | View your balance or another player's |
| `/balance history [page] [filter]` | Your transaction history (pay, bank, admin, shop, conversion) |
| `/pay <player> <amount>` | Pay another player |
| `/baltop [amount]` | Top balances leaderboard |
| `/bank <create/delete/balance/deposit/withdraw/addmember/removemember/info>` | Manage banks |
| `/currency [currency]` | View or set your preferred currency |
| `/eco <give/take/set/history> <player> <amount>` | Admin economy control and any player's history |
| `/eco give * <amount> [currency]` | Give money to every online player |
| `/ezeconomy <reload/cleanup/database/audit/rollback>` | Admin tools, audit log and rollback |
| `/ezeconomy <export/import>` | Move balances as CSV, or import from EssentialsX, CMI or XConomy |

Full command and permission list: [documentation](https://github.com/ez-plugins/EzEconomy/blob/main/README.md)

## Transaction history, audit log and rollback

"Where did my money go?" now has an answer. Every payment, bank deposit and withdrawal, `/eco` change, currency conversion and balance change made by other plugins through Vault is recorded with the other party and the balance afterwards. The history is stored in your configured storage backend.

![Paged transaction history GUI](https://raw.githubusercontent.com/ez-plugins/EzEconomy/v3.x/docs/assets/listing/history-gui.png)

![/balance history in chat](https://raw.githubusercontent.com/ez-plugins/EzEconomy/v3.x/docs/assets/listing/history-chat.png)

Staff can review any account with `/ezeconomy audit <player|*>` and undo a mistake with `/ezeconomy rollback <player> <time>`. Rollbacks show a preview first, never take a balance below zero, and are safe to repeat.

![Audit log](https://raw.githubusercontent.com/ez-plugins/EzEconomy/v3.x/docs/assets/listing/audit-chat.png)

## Installation

1. Install [Vault](https://www.spigotmc.org/resources/vault.34315/)
2. Drop `EzEconomy.jar` into your `plugins` folder
3. Choose your storage type in `config.yml`
4. Restart your server

## PlaceholderAPI placeholders

`%ezeconomy_balance%` · `%ezeconomy_balance_<currency>%` · `%ezeconomy_bank_<bank>%` · `%ezeconomy_top_<rank>%` · `%ezeconomy_currency%`

## Benchmark

**Operation:** one Vault `getBalance` call followed by one `has` call for the same player, timed on the server thread.

**Setup:** Paper 1.21.1, one player account, 100 warm-up and 1000 measured iterations, GitHub-hosted runner, six runs on EzEconomy 3.4.0.

| Plugin | Storage | Median time (ms) | Range (ms) |
|---|---|---:|---:|
| EzEconomy 3.4.0 | SQLite | 0.005 | 0.003 to 0.006 |
| EssentialsX 2.21.1 | file | 0.004 | 0.003 to 0.008 |

Balance lookups take about the same time in both. Run it yourself: [benchmark script and full method](https://github.com/ez-plugins/EzEconomy/blob/v3.x/tools/benchmark/README.md).

## For developers

You can plug in any database through the `StorageProvider` interface. See the [StorageProvider reference](https://github.com/ez-plugins/EzEconomy/blob/main/docs/api/storage-provider.md).

## Support

Join the [community Discord](https://discord.gg/yWP95XfmBS).

## More EzPlugins

- [EzAuction](https://modrinth.com/plugin/ezauction): buy orders and an advanced auction GUI
- [EzShops](https://modrinth.com/plugin/ezshops): dynamic shops, player shops, sell hand/inventory
- [EzTax](https://modrinth.com/plugin/eztax): tax system (moved out of EzEconomy)
- [EzBounty](https://modrinth.com/plugin/ezplugins-ezbounty): put money on a player's head
- [EzFlyTime](https://modrinth.com/plugin/ezflytime): sell flight time with vouchers
- [EzAfk](https://modrinth.com/plugin/ezafk): AFK management with an economy angle
- [EzMine](https://modrinth.com/plugin/ezmine): mining ranks, ore drops and custom pickaxes
- [Teams API](https://modrinth.com/plugin/teams-api): a Vault-style bridge for team plugins

[![More Minecraft plugins in the EzPlugins series](https://i.ibb.co/PzfjNjh0/ezplugins-try-other-plugins.png)](https://modrinth.com/collection/Q98Ov6dA)
