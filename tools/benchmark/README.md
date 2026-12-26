# Economy benchmark

```bash
bash tools/benchmark/reproduce.sh
```

Needs JDK 21, Maven, curl, python3 and a free port 25565. The script builds EzEconomy from your checkout, downloads Paper, Vault, EssentialsX and XConomy, starts one throwaway server per plugin and prints a table. Running it accepts the Minecraft EULA for those servers.

- `BENCH_LANES="ezeconomy essentialsx"` picks the plugins.
- `BENCH_WORKDIR=/some/dir` keeps results there. Jars already in its `downloads/` folder are not downloaded again.
- `BENCH_ITERATIONS` and `BENCH_WARMUP` default to 1000 and 100.

## What is timed

The harness in `tools/economy-benchmark-harness` calls the Vault API on the server thread, for one player account and then one bank, back to back.

| Metric | One timed operation |
|---|---|
| deposit | `depositPlayer(player, world, 1.0)` |
| withdraw | `withdrawPlayer(player, world, 1.0)` |
| balance+has | `getBalance(player, world)` followed by `has(player, world, 1.0)` |

The time is how long the call holds the server thread. It does not include writes that a plugin finishes later on another thread. A rejected deposit or withdrawal fails the run.

One account in a tight loop is a worst case for write contention and is not how a live server behaves. The results do not measure many players, `/pay`, or server TPS.

## Results

No public deposit or withdrawal speed claim is supported yet: the only figures for the current code and default configuration come from one developer machine.

### Deposits and withdrawals, default configuration

WSL2, 12 threads, JDK 25, Paper 1.21.1, EzEconomy 3.5.0 before release (SQLite), 2026-12-26, six runs. EssentialsX was 2.21.2, taken from the local Maven cache (the script labels it 2.21.1).

| Plugin | Deposit median and range (ms) | Withdraw median and range (ms) |
|---|---|---|
| EzEconomy | 0.019 (0.017 to 0.026) | 0.013 (0.011 to 0.019) |
| EssentialsX | 0.37 (0.30 to 0.50) | 0.19 (0.14 to 0.23) |

Before the fix, the same machine averaged 242 to 278 ms per EzEconomy deposit, or did not finish within 6 minutes: each call waited for the previous database write to that account. A disk write is slow on this machine, so the stall would be smaller on a faster one.

### Balance lookups (balance+has)

GitHub-hosted runners, Paper 1.21.1, EzEconomy 3.4.0 before the fix, six runs, 2026-12-20 to 2026-12-21.

| Plugin | Storage | Median (ms) | Range (ms) |
|---|---|---:|---:|
| EzEconomy 3.4.0 | SQLite | 0.005 | 0.003 to 0.006 |
| EzEconomy 3.4.0 | MySQL | 0.004 | 0.003 to 0.004 |
| EssentialsX 2.21.1 | file | 0.004 | 0.003 to 0.008 |

The deposit figures from those runs are not used. They wrote `locking-strategy: OFF`, which YAML reads as `false`, so EzEconomy did not run its default write path, and they did not check that calls succeeded. Both are fixed now.

### Bank operations

The same machine as for deposits and withdrawals, EzEconomy only (SQLite), three runs, 2026-12-26. Each figure is the middle one of three run averages.

| Operation | Time on the server thread (ms) | Range (ms) |
|---|---:|---:|
| `bankDeposit` | 0.004 | 0.004 to 0.004 |
| `bankWithdraw` | 0.003 | 0.002 to 0.003 |
| `bankBalance` followed by `bankHas` | 0.002 | 0.002 to 0.003 |

With the default configuration, bank deposits and withdrawals are written to the database in the background, so these figures leave the write out. A rejected bank call fails the run. Before this change, the bank part of the harness did not finish on this machine before the server watchdog stopped the server. No other plugin's bank calls were measured.
