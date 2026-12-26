#!/usr/bin/env bash
# Reproduces the EzEconomy / EssentialsX / XConomy comparison on your own machine.
# Method and what is measured: tools/benchmark/README.md
#
# Usage: bash tools/benchmark/reproduce.sh
# BENCH_LANES picks the plugins (default: "ezeconomy essentialsx xconomy").
# Jars already in $BENCH_WORKDIR/downloads are used instead of downloaded.
# Needs: JDK 21, Maven, curl, python3, and a free port 25565.
# Running it accepts the Minecraft EULA for the throwaway test servers.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WORK="${BENCH_WORKDIR:-$(mktemp -d)}"

export PAPER_MC_VERSION="${PAPER_MC_VERSION:-1.21.1}"
ESSENTIALSX_VERSION="2.21.1"
XCONOMY_VERSION="2.26.3"
export BENCH_WARMUP="${BENCH_WARMUP:-100}"
export BENCH_ITERATIONS="${BENCH_ITERATIONS:-1000}"
export BENCH_REDIS="off"
LANES="${BENCH_LANES:-ezeconomy essentialsx xconomy}"

for tool in java mvn curl python3; do
  command -v "$tool" >/dev/null || { echo "Missing required tool: $tool" >&2; exit 1; }
done

cd "$ROOT"
echo "Building EzEconomy and the benchmark harness..."
mvn -B -q -Dmaven.test.skip=true -pl ezeconomy-bukkit -am package
mvn -B -q -f tools/economy-benchmark-harness/pom.xml package
VERSION="$(mvn -q -DforceStdout help:evaluate -Dexpression=project.version | tail -n 1)"

mkdir -p "$WORK/downloads"
cd "$WORK"
USER_AGENT="EzEconomy-benchmark/1.0 (https://github.com/ez-plugins/EzEconomy)"

fetch() { # fetch <file> <url>
  [[ -f "downloads/$1" ]] && return 0
  echo "Downloading $1..."
  curl -sSfL -H "User-Agent: $USER_AGENT" -o "downloads/$1" "$2"
}

if [[ ! -f downloads/paper.jar ]]; then
  PAPER_URL="$(curl -sSf -H "User-Agent: $USER_AGENT" \
    "https://fill.papermc.io/v3/projects/paper/versions/$PAPER_MC_VERSION/builds" \
    | python3 -c 'import json,sys; b=json.load(sys.stdin); b.sort(key=lambda x: x["channel"] != "STABLE"); print(b[0]["downloads"]["server:default"]["url"])')"
  fetch paper.jar "$PAPER_URL"
fi
fetch Vault.jar "https://cdn.modrinth.com/data/ayRaM8J7/versions/ypDodbNn/VaultUnlocked-2.19.1.jar"
[[ " $LANES " == *" essentialsx "* ]] && fetch EssentialsX.jar "https://github.com/EssentialsX/Essentials/releases/download/$ESSENTIALSX_VERSION/EssentialsX-$ESSENTIALSX_VERSION.jar"
[[ " $LANES " == *" xconomy "* ]] && fetch XConomy.jar "https://github.com/YiC200333/XConomy/releases/download/$XCONOMY_VERSION/XConomy-Paper-$XCONOMY_VERSION.jar"

export PAPER_JAR_PATH="$WORK/downloads/paper.jar"
export VAULT_JAR_PATH="$WORK/downloads/Vault.jar"
export ESSENTIALSX_JAR_PATH="$WORK/downloads/EssentialsX.jar"
export XCONOMY_JAR_PATH="$WORK/downloads/XConomy.jar"
export HARNESS_JAR_PATH="$(ls "$ROOT"/tools/economy-benchmark-harness/target/economy-benchmark-harness-*.jar | head -n 1)"
export EZECONOMY_JAR_PATH="$ROOT/ezeconomy-bukkit/target/ezeconomy-bukkit-$VERSION.jar"

run_lane() {
  export BENCH_PLUGIN="$1" BENCH_STORAGE="$2" BENCH_PLUGIN_VERSION="$3"
  local lane="$BENCH_PLUGIN-$BENCH_STORAGE"
  echo "Running $lane..."
  rm -rf "server-$lane" "results-$lane"
  bash "$ROOT/.github/benchmark/setup-server.sh" "server-$lane"
  bash "$ROOT/.github/benchmark/run-benchmark.sh" "server-$lane" "results-$lane" > "run-$lane.log" 2>&1
}

for lane in $LANES; do
  case "$lane" in
    ezeconomy) run_lane ezeconomy sqlite "$VERSION" ;;
    essentialsx) run_lane essentialsx file "$ESSENTIALSX_VERSION" ;;
    xconomy) run_lane xconomy sqlite "$XCONOMY_VERSION" ;;
    *) echo "Unknown lane: $lane" >&2; exit 1 ;;
  esac
done

echo
python3 - results-*/result.json <<'PY'
import json, sys
row = "{:<12} {:<8} {:<7} {:<7} {:>12} {:>12} {:>16}"
print(row.format("plugin", "version", "storage", "status", "deposit ms", "withdraw ms", "balance+has ms"))
for path in sys.argv[1:]:
    with open(path) as f:
        r = json.load(f)
    m = r.get("metrics", {})
    avg = lambda k: m.get(k, {}).get("averageMs", "-")
    print(row.format(r["plugin"], r["pluginVersion"], r["storage"], r["status"],
                     avg("deposit"), avg("withdraw"), avg("balance_has")))
    if "reason" in r:
        print("  reason: " + r["reason"])
PY
echo
echo "Raw results and server logs: $WORK"
