# Changelog

All notable changes to EzEconomy are documented here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.0.0/).
Versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
Release tags use the `v` prefix (e.g. `v3.0.3`).

## [Unreleased]

---

## [3.7.0] - 2026-12-31

One-way currency conversion.

**Before upgrading:** only if your `multi-currency.conversion` has a rate of `0`, read the point under Changed.

### Added

- One-way currency conversion: a `multi-currency.conversion` rate of `0` blocks that direction. `/pay` and `/pay *` then pay a recipient who prefers the blocked currency in the currency that was sent.

### Changed

- A rate of `0` used to be ignored, so the reverse of the opposite rate still applied. If you have a `0` rate, that direction is now blocked.

---

## [3.6.0] - 2026-12-30

Balance export and import, giving money to everyone, daily rewards in several currencies, and faster SQLite writes.

**Before upgrading:** SQLite servers, read the two points under Changed (backups and network drives). MySQL servers, the connection pool has a major version update, so try it on a test server first.

### Changed

- Bundled libraries updated: HikariCP 4.0.3 to 7.1.0 (MySQL connection pool), Micrometer 1.17.0 to 1.18.1, Lettuce 7.6.0 to 7.9.0 (Redis add-on).
- SQLite storage now uses WAL journal mode, with full sync kept on. No config change is required.
  - `ezeconomy.db-wal` and `ezeconomy.db-shm` appear next to the database while the server runs. Include them in live backups, or stop the server first.
  - WAL does not work on network drives. There, set `sqlite.journal-mode: DELETE` in `config-sqlite.yml` before starting. This also restores the old behaviour.

### Added

- `/ezeconomy export [file]` and `/ezeconomy import <file> [confirm]` move balances as CSV. An import only adds balances an account does not have yet, and can read EssentialsX, CMI and XConomy data directly (`/ezeconomy import essentials|cmi|xconomy`). Permissions: `ezeconomy.export`, `ezeconomy.import`.
- `/eco give * <amount> [currency]` gives money to every online player without taking it from anyone. `eco.give_all.include_offline` includes all stored accounts.
- `daily-reward.rewards` pays the daily reward in several currencies at once. Without it, `amount` and `currency` work as before.

---

## [3.5.1] - 2026-12-29

Stops the MySQL latency messages that filled the console every 60 seconds. No config changes are required.

### Fixed

- MySQL storage logged average deposit and withdraw latency every 60 seconds even with `debug: false`. These lines now appear only with `debug: true`.
- Console messages from the plugin showed the prefix twice (`[EzEconomy] [EzEconomy]`).

---

## [3.5.0] - 2026-12-26

Fixes server freezes when other plugins pay or charge players and banks through Vault, and transaction history lost on shutdown. No config changes are required.

### Fixed

- MongoDB storage did not start: the MongoDB driver was missing from the plugin jar, so enabling failed with `NoClassDefFoundError`. The driver is now included, which makes the main jar about 2.5 MB larger.
- Deposits and withdrawals made by other plugins through Vault could freeze the server while the database was busy, because a change to an account waited for the previous write to that account. They no longer wait.
- Vault bank deposits and withdrawals wrote to the database on the server thread, which could freeze the server on a slow disk. With the built-in storage types they are now written in the background, under the same settings as player balances (`performance.fast-vault-mutations`, `locking-strategy: NONE`). Bank events still fire when the call is made. A write that fails afterwards is logged; the calling plugin has already been told it succeeded. Plugins that read storage directly may see the previous balance for a moment.
- A bank that was deleted and created again could show its old balance for a few seconds on SQLite and MySQL.
- Transaction history could be lost on shutdown after many changes in a short time. Entries are now saved in batches, and a warning says how many could not be saved if shutdown still runs out of time.

### Added

- `LedgerStore.appendAll` for custom storage providers that can save several history entries in one commit. It has a default, so existing providers need no change.
- `StorageProvider.supportsQueuedBankWrites` lets a custom storage provider opt in to background bank writes. The default is `false`, which keeps the old behavior.

---

## [3.4.0] - 2026-12-19

New features for staff and players: a transaction history, an audit log and rollback. No config changes are required; the new `ledger` section in `config.yml` is optional.

### Fixed

- Messages added by a new version (for example the history messages) showed as "Missing message" on servers upgraded from an older version, because the language files in the data folder are never rewritten. Missing keys now fall back to the copy bundled in the jar; edited messages are kept.

### Added

- Audit log and rollback for staff. `/ezeconomy audit <player|*> [page] [filter] [currency] [since:<time>] [by:<name>]` shows the ledger of one or all accounts, and `/ezeconomy rollback <player> <time> [confirm]` previews, then undoes, a player's recorded changes in that time window. Rollbacks are ledger entries themselves (`rollback`), never take a balance below zero, and are safe to repeat. New permissions `ezeconomy.audit` and `ezeconomy.rollback` (op).
- Transaction history. `/balance history [page] [pay|bank|admin|shop|conversion|all] [currency]` shows your own ledger, `/eco history <player> ...` shows another player's, and the History button in the `/eco` GUI is now paged with a category filter. Payments, `/eco give|take|set`, bank deposits and withdrawals, currency conversions and balance changes made by other plugins through Vault are recorded with the other party and the balance afterwards. New permissions `ezeconomy.history` (default: everyone) and `ezeconomy.eco.history`; new `ledger` section in `config.yml`. The history is stored in the configured storage backend (SQLite, MySQL, MongoDB or YML), so servers sharing a database share the history. Vault changes name the calling plugin, conversions show the rate, and payments show fees and cross-currency amounts. See `docs/feature/transaction-history.md`.

---

## [3.3.1] - 2026-12-16

**For developers only.** The plugin itself behaves the same as 3.3.0, so servers already on 3.3.0 do not need to update. If you are on an older version, read the 3.3.0 notes before upgrading.

### Fixed

- JitPack builds work again. They ran on Java 17, which cannot read the Java 25 class files of the Paper API.
- The developer docs pointed to a Maven dependency that does not exist. They now use the JitPack coordinates.

---

## [3.3.0] - 2026-12-16

**Security release: update as soon as you can.** It closes ways to take, create or lose money, including one that let any player empty any bank.

### Before you upgrade

1. Stop the server and back up the `plugins/EzEconomy` folder and your database.
2. Replace the Bukkit jar on every server: `-legacy` for Java 17 (MC 1.17-1.20), `-modern` for Java 21+ (MC 1.21+).
3. On a network, replace the BungeeCord or Velocity proxy jar too. The server jar alone does not fix the proxy problem.
4. Start the server and read the `[EzEconomy]` warnings in the console.

**Done automatically on start**

- SQLite: negative or empty balances are reset to 0, and each old value is logged.
- A `euro -> gem` conversion rate still at the old default `0.012` is changed to `0.01` in `config.yml`. Other rates are not touched.

**Check yourself**

- SQLite servers: money duplicated by the old bug that is still a positive balance cannot be told apart from real money. Look through `/baltop` for unlikely amounts.
- YML, MySQL and MongoDB: if a balance shows `NaN`, set it with `/eco set`.

**What your players will notice**

- Everyone with `ezeconomy.user.bank.deposit` (granted by default) can now use `/bank deposit`.
- Only a bank's owner or `ezeconomy.bank.admin` can add or remove members.
- `/bank withdraw` only works for owners and members.

### Security

- Any player could empty any bank with `/bank withdraw`.
- An invalid amount in `/bank deposit` or `/bank withdraw` could set a balance to `NaN`, which could then be spent without limit.
- Negative or `NaN` amounts were accepted by the pay GUI, payments, storage transfers and Vault.
- Converting currencies back and forth could make a profit.
- Through BungeeCord or Velocity, players could send forged `ezeconomy:*` messages.
- The `/bank deposit <amount>` shorthand could pay into another player's bank that carried your name.
- A chest renamed by a player could be treated as a plugin menu.

### Fixed

**Money created or lost**

- SQLite counted pending deposits twice, so players could spend money that did not exist.
- YML lost money when a wallet and a bank changed at the same moment. Saving is now also crash-safe, and bank actions are faster.
- MySQL could run a deposit or withdrawal twice after a dropped connection.
- Bank interest could restore money that had already been spent.
- A failed conversion, payment or bank deposit no longer takes the money.
- Vault changes no longer overwrite changes made by `/eco`, `/pay` and other commands.
- Decimal amounts are exact: 0.30 minus 0.10 leaves 0.20 that can be spent (not on MongoDB).

**Commands and menus**

- `/pay confirm` after `/pay *` pays everyone, and a failure halfway no longer refunds the payer while others keep the money.
- `/ezeconomy cleanup` on YML looks in the right folder and keeps files that hold banks.
- `/eco give` and `/eco take` no longer report success when they failed.
- Amounts with typos such as `1O00` are rejected instead of being read as `1`.
- The pay menu keeps the chosen currency, and dragging items into a menu no longer loses them.
- Currency ids with capitals work in `/balance`.
- SQLite and MySQL bank changes fire the bank events again, so other plugins can block them.

### Added

- `pay.use_vault` (off by default): send player payments in the default currency through Vault.
- `baltop.cache-seconds` (default 10): `/baltop` and ranking placeholders reuse the ranking, so spamming them no longer reads every balance.

### Changed

- `/ezeconomy cleanup` only lists what it would delete. `/ezeconomy cleanup confirm` deletes it.
- `/ezeconomy database test` and `reset` are gone from help and tab completion. They never did anything.
- Bank names are limited to letters, digits, `_` and `-`.

### For developers

- `PlayerPayPlayerEvent` has `setFee`, `setFeeRecipient` and `getCurrency`, so plugins can charge a fee or tax ([#211](https://github.com/ez-plugins/EzEconomy/issues/211)).
- `/pay *` and `/payall` fire `PlayerPayPlayerEvent` for each recipient.
- Every successful player payment fires a `PostTransactionEvent` of type `PAY`, with `getCurrency`, `getFee` and `getFeeRecipient`.

---

## [3.2.1] - 2026-12-15

### Added

- `tab-complete.include-offline` and `tab-complete.min-offline-chars` options in `config.yml` to control offline player name suggestions.
- `StorageProvider#getKnownPlayers()` so each backend (YML, SQLite, MySQL, MongoDB) can supply stored player names for the name cache.

### Changed

- Tab completion for `/eco`, `/pay`, `/payall` and `/balance` now suggests online players only by default. Offline names are opt-in and need at least 3 typed characters.
- The offline player name cache is refreshed on a background thread (from the storage backend when it has names, otherwise from the server) and is warmed at startup.
- Updated the bundled SQLite JDBC driver (`org.xerial:sqlite-jdbc`) from 3.46.1.3 to 3.55.0.0.
- Build and test dependency updates: `maven-jar-plugin` 3.5.1 and JUnit Jupiter 6.1.3.

### Fixed

- Fixed TPS drops when tab-completing player names: the full offline player list was scanned on the main thread, and `/eco` returned every match without a limit.

---

## [3.2.0] - 2026-12-14

### Server owner quick guide

| If your server runs... | Use this Bukkit jar | Paper API lane |
| --- | --- | --- |
| Java 17 + MC `1.17.x`-`1.20.x` | `ezeconomy-bukkit-<version>-legacy.jar` | `26.1.x` |
| Java 21+ + MC `1.21.x` | `ezeconomy-bukkit-<version>-modern.jar` | `26.4.x` |

Only install one EzEconomy Bukkit jar at a time.

### Added
- Large-number abbreviations are now supported up to decillion (`k`, `m`, `b`, `t`, `qa`, `qi`, `sx`, `sp`, `oc`, `no`, `dc`) when parsing amounts and in short formats (`%ezeconomy_balance_short%`).
- `money-format` is now fully wired into formatting and placeholders:
	- `compact.suffixes` / `compact.thresholds` accept every tier from `thousand` to `decillion`, so custom suffixes such as `千` or `百万` work.
	- `roundingMode`, `showTrailingZeros` and `negativeFormat` (`-amount` or `(amount)`) are now honoured.
	- `colors.positive` / `colors.negative` color prices in chat messages (opt-in with `colors.useColors: true`; placeholders never get color codes).
- Vault-related messages are now translatable through the language files.
- New plain PlaceholderAPI balance outputs for scoreboards, chat, and external formatting plugins: `%ezeconomy_balance_plain%` and `%ezeconomy_balance_plain_<currency>%`.
- Dual Bukkit release artifacts for runtime compatibility across both supported lanes:
	- `ezeconomy-bukkit-<version>-legacy.jar` for Java 17 / MC `1.17.x`-`1.20.x`
	- `ezeconomy-bukkit-<version>-modern.jar` for Java 21+ / MC `1.21+`

### Changed
- **Paper/MC compatibility baseline updated** for this release line: builds and CI now target the current Paper 26.4 lane for modern MC `1.21.x+` servers while keeping the plugin output on Java 17 bytecode for `1.17+` compatibility.
- PlaceholderAPI balance placeholders now follow your configured currency suffix placement more consistently.
- Build configuration now uses a bytecode/version split for Adventure dependencies:
	- default lane resolves Adventure `4.26.1` (Java 17-safe)
	- `-Dbytecode.split=modern` lane resolves Adventure `5.2.0`
- Paper API compatibility is now explicitly split by Java runtime lane:
	- Java 17 artifact lane (`-legacy` jar) targets Paper API `26.1.x`
	- Java 21+ artifact lane (`-modern` jar) targets Paper API `26.4.x`
	- Both are modern Paper API branches; `legacy/modern` naming refers only to the artifact/runtime lane.
- Smoke tests now build both artifacts and select the correct plugin JAR per Java lane.
- Release pipeline now publishes both Bukkit artifacts on GitHub Releases and Modrinth.
- Modern lane now targets Paper API `26.4` (Minecraft 26.4 support); CI builds MockBukkit 26.4 from source until a release is published.

### Fixed
- `money-format.pattern`, `locale`, `compact.suffixes` and other `money-format` settings were ignored by `/baltop`, chat messages and placeholders; they now apply (#190).
- EzEconomy could load after plugins that look up an economy provider on startup (SweetPlayerMarket, SweetMail, PlayerTitle), so they did not detect it. EzEconomy now declares `loadbefore` for them (#191, #192).
- Fixed inconsistent balance display formatting between servers with different locale settings (for example comma vs dot decimal separators).
- Improved reliability of top-balance placeholder output under heavy cache churn.
- Prevented Java 17 startup failures on MC `1.19.x` caused by loading Adventure `5.x` classes (class file version `65`) in Java 17 runtimes (max class file version `61`).

### Server owner notes
- Recommended for Paper `1.21.x` networks that want the latest tested API lane.
- If your scoreboard/tab/chat setup currently appends suffixes externally, switch to `%ezeconomy_balance_plain%` to avoid duplicate suffixes.
- No config migration is required for this release. To customise the new higher compact tiers (`quadrillion` to `decillion`), copy them from the default `config.yml` into your `money-format.compact` section; tiers you do not set keep their built-in suffix.
- `money-format.colors.useColors` defaults to `false`; enable it to color prices in chat messages.
- `money-format.roundingMode` now defaults to `HALF_UP` as documented.
- Existing Java 17 servers should use the `-legacy` jar.
- Existing Java 21+ servers should use the `-modern` jar.

---

## [3.1.2] - 2026-05-30

### Added
- Performance and reliability improvements to balance fast-path caching and background persistence.

### Changed
- Reduced DB contention and improved fast-path caching semantics for balances to provide more consistent immediate responses under load.
- Withdraw fast-path: added per-key striped locking to prevent concurrent over-reservations.
- Shutdown ordering: background persistence flush now runs before closing JDBC pools to guarantee pending deltas are persisted.

![EzEconomy benchmark](https://i.ibb.co/9HnrVq30/image.png)

- Configuration: moved MySQL tuning keys into `performance.mysql` in the main `config.yml`. The plugin now prefers `performance.mysql.*` with fallbacks to `mysql.*` in `config-mysql.yml`; documentation and default configs were updated.

- Added MySQL tuning options and safer defaults: background persistence batching/queueing settings and additional Hikari pool tuning keys (`leak-detection-threshold-ms`, `validation-timeout-ms`, `initialization-fail-timeout-ms`, `auto-commit`). JDBC params now include UTF-8 encoding by default.
- Security: `/eco` command permissions tightened. New granular permission nodes added: `ezeconomy.eco.give`, `ezeconomy.eco.take`, `ezeconomy.eco.set`, `ezeconomy.eco.gui` (GUI opens require `ezeconomy.eco.gui`), and `ezeconomy.eco` remains the umbrella admin node. Console execution still allowed.

### Fixed
- Race conditions where multiple concurrent withdraws could exceed the persisted balance.
- Background flush failures during shutdown caused by closed connections.

---

## [3.1.1] - 2026-05-28

### Added
- **Global `debug` flag** — new top-level `debug: false` option in `config.yml` controls all verbose/diagnostic logging in one place. When enabled, Jaloquent's internal SQL logging and plugin-level debug messages (cross-server messaging, daily-reward diagnostics) are written to the server console.

### Changed
- `DailyRewardManager` and `MessagingService` now respect the unified `debug` flag instead of the previous per-feature toggles (`daily-reward.debug` and `cross-server.verbose-logging`).

### Removed
- Per-feature debug flags `daily-reward.debug` and `cross-server.verbose-logging` from `config.yml` — superseded by the new top-level `debug` option.

---

## [3.1.0] - 2026-05-27

![Bungeecord and Velocity support](https://i.ibb.co/cXcFX7g9/velocity-and-bungeecord.png)

### Added
- **Velocity proxy support** - New `ezeconomy-velocity` module provides a Velocity proxy plugin for cross-server payment notifications and global player list broadcasting. Deploy `ezeconomy-velocity.jar` on your Velocity proxy alongside the main plugin on backend servers.
- **Cross-server messaging layer** - New `MessagingService`, `MessagingTransport`, and `MessageType` abstractions in core. Supports three transports: Velocity plugin messaging, BungeeCord plugin messaging, and Redis pub/sub.
- **Redis pub/sub messaging** - New `RedisMessagingTransport` in the `ezeconomy-redis` module enables proxy-independent cross-server messaging via Redis pub/sub. Ideal for multi-proxy setups or networks already running Redis.
- **Pending notifications** - Payment notifications for offline players are now stored in the database and delivered on next join. Implemented in all four storage backends (YML, MySQL, SQLite, MongoDB).
- **Player info persistence** - `StorageProvider.persistPlayerInfo()` stores UUID/name/display name on join, enabling `resolvePlayerByName()` for cross-server name lookups.
- **Configurable lock timing** - New `locking` section in `config.yml` with `ttl-ms`, `retry-ms`, and `max-attempts` settings, replacing hardcoded values.
- **VaultEconomyImpl distributed locking** - Withdraw and bank withdraw operations now acquire distributed locks (with local fallback) to prevent race conditions in multi-server environments.
- **Cross-server documentation** - New `docs/feature/cross-server.md` and `docs/integration/velocity.md` covering all three messaging transports, configuration, and deployment.
- **Velocity CI workflow** - GitHub Actions workflow for the `ezeconomy-velocity` module.
- **MessagingComponent** - Bootstrap component that initialises cross-server messaging during plugin startup.
- New message keys: `eco_give`, `baltop_footer`, `payment_cancelled`, `recipient_offline_queued`.
- `/pay` alias: `ezpay`.
- `MySQLStorageProvider.persistPlayerInfo()` implementation for explicit player data upserts.

### Changed
- **BungeeCord proxy overhaul** - `EzBungeeProxyPlugin` now implements `Listener`, registers both `ezeconomy:locks` and `ezeconomy:notify` channels, handles payment notification forwarding, sends `RECIPIENT_OFFLINE` responses, and broadcasts the global player list every 3 seconds.
- **BungeeCord proxy plugin.yml** - Fixed `main` class reference, added `description`, enabled resource filtering for `${project.version}`.
- All sub-module POM versions now inherit from the parent (removed explicit `<version>` tags).
- Updated README with cross-server messaging, Velocity integration, and distributed locking documentation links.
- Updated `docs/feature/proxy-network.md` and `docs/integration/bungeecord.md` to reflect Velocity support and cross-server messaging.
- `StorageProvider.transfer()` now uses configurable lock timing via `EzEconomyPlugin.getLockTtlMs/RetryMs/MaxAttempts()`.

### Fixed
- **BungeeCord proxy `plugin.yml`** - Main class was pointing to the wrong class (`EzBungeeProxy` instead of `EzBungeeProxyPlugin`).
- **BungeeCord channel mismatches** - Unified lock and notification channels across server and proxy modules.
- **PaymentExecutor cross-server notifications** - Offline recipients now receive payment notifications via cross-server messaging instead of silently dropping the message.
- **Cross-server `/pay` failing silently** - Payments to players on other backend servers failed because the recipient was looked up only in Bukkit's local player cache. `PayCommand` now checks `MessagingService.isNetworkPlayer()` and `StorageProvider.resolvePlayerByName()` when local lookups fail.
- **Incorrect UUID for cross-server recipients** - `PaymentExecutor` was using `Bukkit.getOfflinePlayer(name)` which generates an offline-mode UUID for players who have never joined the local server. It now resolves the correct UUID from the messaging service or shared database.
- **`MySQLStorageProvider.resolvePlayerByName()` not implemented** - The default no-op from the `StorageProvider` interface was being used. Now queries the `players` table by name to return the correct UUID.

---

## [3.0.5] - 2026-05-27

### Changed
- **Java 17 release line** - project now compiles to Java 17 bytecode by default and enforces Java 17+ build/runtime tooling compatibility in Maven.
- **Modern compatibility docs** - README/docs/listings now document the dual lane support policy: Java 17 for MC 1.17-1.20.x and Java 21+ for MC 1.21.x.
- **Smoke test matrix** - CI smoke workflow now uses tiered PR/nightly startup validation lanes for Java 17-era and current MC targets.

### Fixed
- **Smoke test build reliability** - packaging no longer depends on locally-published `dev-*` MockBukkit artifacts, preventing transient dependency-resolution failures in CI.
- **Paper API compatibility for Java 21 build lane** - default `paper.version` is pinned to `1.21.11-R0.1-SNAPSHOT` to avoid accidental resolution of Java 25-only Paper 26.x APIs during compile.

---

## [3.0.4] - 2026-05-17

### Fixed
- **Folia compatibility**  `plugin.yml` now declares `folia-supported: true` so EzEconomy loads on Folia servers without being rejected as an unsupported plugin.
- **API version format**  `api-version` changed from `26.1.2` to `1.21` in both the main and PAPI module `plugin.yml` files. Paper build 69 introduced strict Minecraft-version format validation that rejected the old dotted build-number form.
- **Java 21 runtime compatibility**  The `jdk25` Maven profile was setting `maven.compiler.release=25`, producing class file version 69 that Java 21 JVMs cannot load (`UnsupportedClassVersionError`). Lowered the release target to `21` (class file version 65) in both the default properties and the profile; the build JDK requirement (`[25,)`) is unchanged.

---

## [3.0.3] - 2026-05-13

### Added
- **Auto-create bank on join** - Players now automatically get a personal bank named after themselves on first join. Controlled by `banking.auto-create-on-join` (default `true`); respects the existing `banking.enabled` gate. Idempotent: no duplicate bank is created if one already exists.
- **`bank_not_found` message key** - "Bank does not exist" errors now route through a localised `bank_not_found` message key (`&c` prefix) instead of a raw white string. Added to both `en` and `nl` locales.
- **`/bank deposit` / `/bank withdraw` optional name** - Both commands now accept `[name] <amount> [currency]` so players can run `/bank deposit 100` to deposit into their own bank without having to type their name.
- **`usage_bank_deposit` / `usage_bank_withdraw` message keys** - Matching usage hint messages added to `en` and `nl` locales.

### Fixed
- **Server deadlock** - `callSyncMethod(...).get()` was called unconditionally from the main thread during bank commands, causing the server to hang indefinitely. An `isPrimaryThread()` guard now ensures events fired from the main thread are dispatched directly, while background-thread calls still schedule and await a sync task.
- **`autoCreateBank` early-return bug** - `autoCreateBank()` was placed after the `store-on-join` gate in `PlayerJoinListener`, meaning it was never called when `store-on-join.enabled` is false (the default). It now runs independently of that gate.

### Refactored
- Introduced `util/EventDispatcher` - a single, reusable utility class that encapsulates the thread-safe Bukkit event dispatch pattern (`fireSync` / `fireSyncAndAllow`). All storage providers and `PaymentExecutor` now delegate to this class instead of duplicating the guard inline.

### Tests
- Added `PlayerJoinListenerAutoCreateBankTest` (4 tests) covering: bank created on join, creation skipped when `auto-create-on-join: false`, creation skipped when `banking.enabled: false`, and no duplicate creation for a pre-existing bank.

---

