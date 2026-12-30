---
title: Commands
nav_order: 4
---

# Commands

Permissions shown in parentheses are required to run the command. Commands without explicit permissions are available to all players by default.

| Command | Description | Permission |
| --- | --- | --- |
| `/balance` | View your balance. | - |
| `/balance <currency>` | View your balance in the specified currency (player only). | - |
| `/balance <player>` | View another player's balance. | `ezeconomy.balance.others` |
| `/balance <player> <currency>` | View another player's balance in the specified currency. | `ezeconomy.balance.others` |
| `/balance history [page] [pay\|bank\|admin\|shop\|conversion\|all] [currency]` | View your transaction history. See [Transaction history](feature/transaction-history.md). | `ezeconomy.history` |
| `/baltop [amount]` | View the top balances. | - |
| `/pay <player\|*> <amount>` | Send money to another player or all players (`*`). | `ezeconomy.pay` (all: `ezeconomy.payall` if enabled) |
| `/currency [currency]` | View or set your preferred currency. | `ezeconomy.currency` |
| `/currency convert <from> <to> <amount>` | Use  to convert between currencies. | `ezeconomy.currency` |
| `/eco give <player> <amount> [currency]` | Add funds to a player. Optional currency (multi-currency). | `ezeconomy.eco.give` (or `ezeconomy.eco`) |
| `/eco give * <amount> [currency]` | Create funds for every online player; nothing is taken from the sender. See [Give to all](#give-to-all-eco-give-). | `ezeconomy.eco.give` (or `ezeconomy.eco`) |
| `/eco take <player> <amount> [currency]` | Remove funds from a player. Optional currency (multi-currency). | `ezeconomy.eco.take` (or `ezeconomy.eco`) |
| `/eco set <player> <amount> [currency]` | Set a player's balance. Optional currency (multi-currency). | `ezeconomy.eco.set` (or `ezeconomy.eco`) |
| `/eco history <player> [page] [filter] [currency]` | View a player's transaction history. | `ezeconomy.eco.history` (or `ezeconomy.eco`) |
| `/ezeconomy audit <player\|*> [page] [filter] [currency] [since:<time>] [by:<name>]` | Audit log of one or all accounts. See [Transaction history](feature/transaction-history.md). | `ezeconomy.audit` |
| `/ezeconomy rollback <player> <time> [confirm]` | Preview or apply a rollback of a player's recorded changes. | `ezeconomy.rollback` |
| `/ezeconomy export [file]` | Write all player balances to a CSV file. See [Export and import](#export-and-import-balances). | `ezeconomy.export` |
| `/ezeconomy import <file\|essentials\|cmi\|xconomy> [confirm]` | Preview or add balances from a CSV file or another economy plugin, without overwriting any. | `ezeconomy.import` |
| `/eco gui` | Open the administrative economy GUI (if enabled). | `ezeconomy.eco.gui` (or `ezeconomy.eco`) |

## Bank Commands

| Command | Description | Permission |
| --- | --- | --- |
| `/bank create <name>` | Create a new bank. | `ezeconomy.bank.create` |
| `/bank delete <name>` | Delete a bank. | `ezeconomy.bank.delete` |
| `/bank balance <name> [currency]` | View bank balance (optional currency). | `ezeconomy.bank.balance` |
| `/bank deposit <name> <amount> [currency]` | Deposit to a bank (players may also run `/bank deposit <amount>` to deposit into their own bank). | `ezeconomy.bank.deposit` |
| `/bank withdraw <name> <amount> [currency]` | Withdraw from a bank. | `ezeconomy.bank.withdraw` |
| `/bank addmember <name> <player>` | Add a bank member. | `ezeconomy.bank.addmember` |
| `/bank removemember <name> <player>` | Remove a bank member. | `ezeconomy.bank.removemember` |
| `/bank info <name> [currency]` | View bank details (optional currency). | `ezeconomy.bank.info` |

## /ezeconomy Admin Command

| Command | Description | Permission |
| --- | --- | --- |
| `/ezeconomy cleanup` | Remove orphaned player data from all storage types. | `ezeconomy.admin` |
| `/ezeconomy daily reset` | Reset all daily rewards for all players. | `ezeconomy.admin` |
| `/ezeconomy reload` | Reload the plugin configuration. | `ezeconomy.admin` |
| `/ezeconomy reload messages` | Reload only the message file. | `ezeconomy.admin` |
| `/ezeconomy database info` | Show current database connection info. | `ezeconomy.admin` |
| `/ezeconomy database` | Show the storage type and connection status. | `ezeconomy.database` |

### Tab Completion

- `/ezeconomy` now supports professional tab completion for all subcommands and database actions.
- Suggestions are context-aware and permission-sensitive.

### Tips

- Use a permissions plugin to control which groups can access administrative commands.
- For multi-currency servers, `/currency` controls each player's preferred display currency.

## Paying through Vault (`pay.use_vault`)

By default player payments move money through EzEconomy's storage in one atomic transfer, which other
plugins cannot intercept through the Vault API. Set `pay.use_vault: true` (default: `false`) to make
`/pay`, the pay GUI and `/pay *` call `withdrawPlayer` and `depositPlayer` on the registered Vault
economy instead, so a plugin that wraps that economy sees the payments.

- While the option is on, `performance.fast-vault-mutations` is not used: every Vault deposit and
  withdrawal, from any plugin, is written to storage immediately. This is slower, but a payment is saved when it
  completes and a failed deposit can be refunded.
- Vault calls cannot name a currency, so only default-currency payments go through Vault. Other
  currencies, and recipients who prefer another currency, are handled by EzEconomy as usual. In
  `/pay *` the total is still withdrawn through Vault and only those recipients are credited directly.
- A single payment is two calls instead of one atomic transfer. A failed deposit is refunded, but a
  server crash between the two calls can lose money. The storage `TRANSFER` events are not fired.
- The wrapper must be the economy Vault returns. EzEconomy registers with priority `Highest`, so a
  wrapper needs that priority and must register after EzEconomy.
- Refunds are Vault deposits too, so a wrapper that charges on deposit also sees those.
- Do not charge the same tax in a Vault wrapper and in a `PlayerPayPlayerEvent` listener.

## Pay All (`/pay *`)

Using `/pay * <amount>` sends the specified amount to multiple recipients at once. This feature is configurable and permission-gated.

- **Default behavior:** Targets online players only.
- **Config keys:**
  - `pay.pay_all.enabled` (boolean, default: `true`) - enable/disable the pay-all feature.
  - `pay.pay_all.require_permission` (boolean, default: `true`) - require `ezeconomy.payall` to use `/pay *`.
  - `pay.pay_all.include_offline` (boolean, default: `false`) - when `true`, include stored offline players (server storage) in the recipient list; when `false` only currently online players are paid.
- **Permissions:**
  - `ezeconomy.pay` - standard pay permission for `/pay <player>`.
  - `ezeconomy.payall` - (optional) grant access to `/pay *` when `pay.pay_all.require_permission` is `true`.
  - `ezeconomy.payall.bypasswithdraw` - optional permission that lets the command credit recipients without withdrawing the total from the sender (useful for admin/gift operations).
- **Behavior notes:**
  - Unless `bypasswithdraw` is granted, the sender is charged the total amount (amount * recipients) before recipients are credited; failure to withdraw aborts the operation.
  - Recipients are credited in their preferred currency (conversion applied where needed).
  - By default the command enumerates online players via the server; enabling `pay.pay_all.include_offline` uses the storage provider to enumerate stored balances and may include offline-only accounts.
  - A summary message (`paid_all_summary`) is sent to the sender after successful execution. Recipients receive the standard payment notification if they are online.
  - Large recipient sets or mixed-currency conversions may increase execution time; consider enabling the feature only for trusted admins and ensure backup/monitoring is in place.

## Give to all (`/eco give *`)

`/eco give * <amount> [currency]` gives the amount to every online player, the sender included. Unlike
`/pay *`, the money is created, not taken from anyone. Set `eco.give_all.include_offline: true`
(default: `false`) to include every account in storage.

## Export and import balances

Files live in `plugins/EzEconomy/exports/`.

1. `/ezeconomy export [file]` writes `uuid,name,currency,balance` rows for the currencies in use. An
   existing file is never replaced.
2. Put the file (or one made from another plugin's data) in the `exports` folder of the new server.
3. `/ezeconomy import <file>` shows how many balances would be added, how many accounts already have
   one, and which lines are invalid. Add `confirm` to import.

- An account that already has a balance in that currency keeps it, even if that balance is zero. Import
  before players join if your server creates balances on join (`store-on-join.enabled`).
- Leave `uuid` empty to match a row by player name. Only players the server or storage knows are found.
  Do this when the two servers differ in online mode, as the UUIDs differ then.
- An empty `currency` means the default currency. Unknown currencies are reported as invalid.
- Bank balances and transaction history are not included.

### Import from another economy plugin

`/ezeconomy import essentials`, `cmi` or `xconomy` reads that plugin's data directly into the default
currency. As with a file, it only previews until you add `confirm`, and it never overwrites a balance.
The other plugin's data is only read.

1. Stop the server, remove the other economy plugin's jar but keep its folder in `plugins/`, and start
   again. This stops it from changing balances during the move.
2. Run `/ezeconomy import <plugin>`, check the counts, then add `confirm`.

| Plugin | What is read |
| --- | --- |
| EssentialsX | `plugins/Essentials/userdata/*.yml`. NPC accounts are skipped. |
| XConomy | SQLite (`playerdata/data.db`) or MySQL/MariaDB, as set in `plugins/XConomy/database.yml`. Non-player accounts are skipped. |
| CMI | `plugins/CMI/cmi.sqlite.db`. If CMI uses MySQL, first run `/cmi migratedatabase` to move it to SQLite, while CMI is still installed. |

Negative balances (debt) are not imported and are listed as left out.

Large imports run in the background and report progress to the server log. If the server stops during
one, run the same command again: it adds only the balances that are still missing.

### Command Aliases

| Command | Alias |
| --- | --- |
| `/pay` | `/ezpay` |
