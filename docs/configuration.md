---
title: Configuration
nav_order: 3
---

# Configuration

EzEconomy uses a main `config.yml` plus a storage-specific configuration file. Only enable the storage provider you plan to use.

## `config.yml`

```yaml
storage: yml
multi-currency:
  enabled: false
  default: "dollar"
  currencies:
    dollar:
      display: "Dollar"
      symbol: "$"
      decimals: 2
    euro:
      display: "Euro"
      symbol: "€"
      decimals: 2
    gem:
      display: "Gem"
      symbol: "♦"
      decimals: 0
  conversion:
    dollar:
      euro: 0.95
      gem: 0.01
    euro:
      dollar: 1.05
      gem: 0.01
    gem:
      dollar: 100
      euro: 80
```

### Banking toggle

Enable or disable the built-in bank subsystem (commands, GUIs, Vault bank methods, and bank placeholders).

```yaml
banking:
  enabled: true
```

Set `banking.enabled` to `false` if you prefer using a different bank plugin or want to disable shared bank accounts.

### Caching strategy

Configure how EzEconomy caches frequently-read values (placeholders, top lists, GUI data).

```yaml
# Available options: LOCAL, REDIS, BUNGEECORD, DATABASE
caching-strategy: LOCAL
```

- `LOCAL`: in-process memory cache only (default)
- `REDIS`: use the Redis extension for a central cache shared across servers
- `BUNGEECORD`: proxy-backed cache using plugin messaging to a proxy-side store
- `DATABASE`: use the configured database as a cache backend (uses `ezeconomy_cache` table)

If `caching-strategy` is not present, the plugin will fallback to the older `locking-strategy` value for backward compatibility.

### Locking

Configure how EzEconomy handles distributed lock acquisition for transfer operations.

```yaml
locking:
  ttl-ms: 5000         # How long a lock is held before automatic expiry
  retry-ms: 50         # Delay between lock acquisition retries
  max-attempts: 100    # Maximum retry attempts before giving up
```

These values apply regardless of the chosen `locking-strategy` (`LOCAL`, `REDIS`, or `BUNGEECORD`).

### Cross-server messaging

Enable cross-server payment notifications and player list synchronisation. Requires a shared storage backend (MySQL or MongoDB) for full functionality.

```yaml
cross-server:
  enabled: true
```

The transport is auto-detected based on which extensions are loaded (Velocity, BungeeCord, or Redis). See [Cross-server messaging](feature/cross-server.md) for details.

### Debug logging

Enable verbose diagnostic output from EzEconomy and its internal libraries.

```yaml
debug: false
```

When `true`:

- Jaloquent SQL operations are logged to the server console.
- Cross-server messaging events (relay, delivery, pending notifications) are printed.
- Daily-reward diagnostics (invalid sounds, timing) are logged.

Leave `false` in production to keep your console clean.

### Notes

- `storage` must match one of the supported providers: `yml`, `mysql`, `sqlite`, `mongodb`, or `custom`.
- When `multi-currency.enabled` is `false`, EzEconomy uses only the `default` currency.
- Conversion rates: a rate in one direction also allows the reverse (`1 / rate`), unless the reverse
  has its own rate.

### One-way conversion

Set a rate to `0` to block that direction. This lets players turn gems into cash, but not cash into gems:

```yaml
multi-currency:
  conversion:
    gem:
      cash: 100
    cash:
      gem: 0
```

- `/currency convert cash gem <amount>` is refused.
- `/pay` and `/pay *` of cash to a player who prefers gems pay them in cash, without converting.
- The block also covers routes through a third currency (cash to tokens to gems). A player can still
  convert in two commands if both of those steps are allowed, so block those too if needed.

## YML Storage

`config-yml.yml`

```yaml
yml:
  file: balances.yml
  per-player-file-naming: uuid
  data-folder: data
```

**Recommended for**: small servers, quick setup, and testing.

## MySQL Storage

`config-mysql.yml`

```yaml
mysql:
  host: localhost
  port: 3306
  database: ezeconomy
  username: root
  password: password
  table: balances
```

**Recommended for**: shared hosting, large servers, and cross-server networks.

Additional recommended MySQL tuning options (also present in `config.yml` under `performance.mysql`):

```yaml
mysql:
  jdbc-params: "..."
  pool:
    enabled: true
    maximum-pool-size: 32
    minimum-idle: 8
    connection-timeout-ms: 8000
    idle-timeout-ms: 240000
    max-lifetime-ms: 1200000
  balance-background-queue-size: 10000
  balance-background-batch-size: 128
  balance-background-flush-interval-ms: 200
```

Notes:

- `balance-background-flush-interval-ms` controls how frequently aggregated balance deltas are flushed to the database; lower values increase persistence frequency at the cost of extra DB activity.
- `balance-background-batch-size` controls how many deltas are grouped per upsert batch. Increase on busy servers to amortize DB writes.
- Hikari pool tuning values should be adjusted to match your server's connection capacity and the database server's limits.

## SQLite Storage

`config-sqlite.yml`

```yaml
sqlite:
  file: ezeconomy.db
  table: balances
  banksTable: banks
  journal-mode: WAL   # or DELETE, see database.md
```

**Recommended for**: single-server environments that want a lightweight database.

## MongoDB Storage

`config-mongodb.yml`

```yaml
mongodb:
  uri: mongodb://localhost:27017
  database: ezeconomy
  collection: balances
  banksCollection: banks
```

**Recommended for**: teams already using MongoDB in their infrastructure.

## Custom Storage

Set `storage: custom` and register a provider from another plugin.

```java
EzEconomy.registerStorageProvider(new YourProvider(...));
```

See the Developer API page for details.
