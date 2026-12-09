#!/usr/bin/env bash
# Talks to the local cluster:  scripts/kv.sh put color blue   |   scripts/kv.sh get color
set -euo pipefail
cd "$(dirname "$0")/.."
NODES="127.0.0.1:7001,127.0.0.1:7002,127.0.0.1:7003,127.0.0.1:7004,127.0.0.1:7005"
java -cp target/classes kvstore.Cli "$NODES" "$@"
