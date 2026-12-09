#!/usr/bin/env bash
# Runs the benchmark. With no --nodes argument it starts its own 5-node cluster in-process.
#   scripts/bench.sh                                   # 16 threads, 30 s, 50% reads
#   scripts/bench.sh --threads 32 --read-ratio 0.9
#   scripts/bench.sh --nodes 127.0.0.1:7001,127.0.0.1:7002,127.0.0.1:7003,127.0.0.1:7004,127.0.0.1:7005
set -euo pipefail
cd "$(dirname "$0")/.."
if command -v mvn >/dev/null; then mvn -q -B compile; else ./mvnw -q -B compile; fi
java -cp target/classes kvstore.bench.Benchmark "$@"
