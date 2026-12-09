#!/usr/bin/env bash
# Starts N nodes (default 5) as separate Java processes on ports 7001..700N.
# Logs and PIDs go to ./.cluster/. Stop them with scripts/stop-cluster.sh.
set -euo pipefail
cd "$(dirname "$0")/.."

N="${1:-5}"
BASE_PORT=7000

if [ ! -d target/classes ]; then
  if command -v mvn >/dev/null; then mvn -q -B compile; else ./mvnw -q -B compile; fi
fi

MEMBERS=""
for i in $(seq 1 "$N"); do
  MEMBERS+="node-$i=127.0.0.1:$((BASE_PORT + i)),"
done
MEMBERS="${MEMBERS%,}"

mkdir -p .cluster
for i in $(seq 1 "$N"); do
  java -cp target/classes kvstore.NodeMain "node-$i" "$MEMBERS" > ".cluster/node-$i.log" 2>&1 &
  echo $! > ".cluster/node-$i.pid"
  echo "started node-$i on port $((BASE_PORT + i)) (pid $!)"
done
echo "cluster: $MEMBERS"
