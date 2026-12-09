#!/usr/bin/env bash
# Stops all nodes started by start-cluster.sh. Pass a node id (e.g. node-3) to kill just one.
set -euo pipefail
cd "$(dirname "$0")/.."
for f in .cluster/${1:-*}.pid; do
  [ -e "$f" ] || continue
  kill "$(cat "$f")" 2>/dev/null && echo "stopped $(basename "$f" .pid)"
  rm -f "$f"
done
