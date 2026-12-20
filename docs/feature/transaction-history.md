---
title: Transaction history
nav_order: 8
parent: Features
---

# Transaction history

EzEconomy keeps a per-account ledger so players and staff can answer "where did my money go".
Every entry records when it happened, the signed amount, the balance afterwards, a category and
the other side of the transaction.

## Commands

| Command | Description | Permission |
| --- | --- | --- |
| `/balance history [page] [filter] [currency]` | Your own history, newest first, 10 entries per page. | `ezeconomy.history` (default: everyone) |
| `/eco history <player> [page] [filter] [currency]` | Another player's history. | `ezeconomy.eco.history` (or `ezeconomy.eco`) |
| `/eco` GUI -> History | Paged GUI (45 entries per page) with a filter button that cycles through the categories. | - |

The optional arguments can be given in any order. `filter` is one of `pay`, `bank`, `admin`,
`shop`, `conversion` or `all`; `currency` is any configured currency.

## Audit log and rollback (staff)

| Command | Description | Permission |
| --- | --- | --- |
| `/ezeconomy audit <player\|*> [page] [filter] [currency] [since:<time>] [by:<name>]` | The ledger of one player, or of every account (`*`), newest first, with the player named on each line. `since:2h` limits it to the last 2 hours; `by:Steve` to changes made by that staff member, plugin or player. | `ezeconomy.audit` (op) |
| `/ezeconomy rollback <player> <time>` | Shows what undoing the player's recorded changes of the last `<time>` (`30m`, `2h`, `1d`, `1w`, ...) would do. | `ezeconomy.rollback` (op) |
| `/ezeconomy rollback <player> <time> confirm` | Applies it. | `ezeconomy.rollback` (op) |

How a rollback works:

- It adds up everything the ledger recorded for that player in the window, per currency, and reverses
  the total. A player who was given 100 and spent 30 of it has 70 taken back.
- It is written to the ledger as a `rollback` entry with the staff member as the other party, so it
  shows up in history and in the audit log, and repeating the same command finds nothing left to undo.
- A balance never goes below zero. If the player already spent the money, only what they still have
  is taken back and the command says how much was left over.
- Only the player you name is changed. The other side of a payment, such as the person who received
  money, keeps it; use the audit log to find them and roll them back too.
- It can only undo what was recorded. Changes made before the ledger existed, or older than
  `ledger.max-entries-per-account` entries, are not included.

## Categories

| Category | Recorded when |
| --- | --- |
| `pay` | `/pay` and `/pay *`, for the payer, the payee and any fee recipient. |
| `bank` | `/bank deposit` and `/bank withdraw`, for the player who moved the money. |
| `admin` | `/eco give`, `/eco take` and `/eco set` (counterparty is the staff member or `CONSOLE`). |
| `shop` | Any other plugin changing a balance through Vault (shops, jobs, quests, ...). The other party is the plugin that made the call. |
| `conversion` | `/currency convert`, one entry per currency, with the amounts and the rate used. |
| `rollback` | A staff rollback (see above). |

Entries can carry a short note, shown after the balance in chat and as "Note" in the GUI:

- conversions: `100 dollar -> 50 gems (1 dollar = 0.5 gems)`
- `/eco set`: `balance set from 500 to 100`
- payments: `includes fee of 2`, and for a payee with another preferred currency `recipient got 50 gems` / `sent as 100 dollar`

## Configuration

```yaml
ledger:
  enabled: true
  max-entries-per-account: 1000   # oldest entries are dropped beyond this
  date-format: "yyyy-MM-dd HH:mm"
  resolve-calling-plugin: true    # name the plugin behind Vault changes
```

## Storage and limits

- The history is stored in the same place as the balances: the `ezeconomy_ledger` table for SQLite
  and MySQL, the `ezeconomy_ledger` collection for MongoDB, and `ledger/<uuid>.log` files in the data
  folder for YML. With a shared MySQL or MongoDB store, every server shows the same, network-wide history.
- Custom `StorageProvider` implementations get a file ledger in `plugins/EzEconomy/ledger/` unless they
  override `ledgerStore(int)`.
- Entries are written on a background thread. Payments never wait for the ledger and never fail because of it.
- Servers that ran the first, file-only version have their `ledger/` files copied into the storage
  backend automatically on the next start; the folder is then renamed to `ledger.imported`.
- History starts when the feature is first used; earlier changes are not reconstructed.
- Direct calls to `StorageProvider.deposit/withdraw` by other plugins bypass Vault and are not
  recorded. Changes made through Vault are recorded as `shop`.
- The plugin name on `shop` entries is a best guess from the call stack. Vault passes no caller, so a
  call routed through another plugin's wrapper economy is credited to that wrapper, and a call with no
  plugin on the stack has no name. Set `ledger.resolve-calling-plugin: false` to turn it off.
- Bank interest and changes to a bank's own balance are not part of a player's history.
