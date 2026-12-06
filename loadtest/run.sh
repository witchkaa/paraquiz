#!/usr/bin/env bash
# Runs one load test against the docker compose cluster (nginx :8080 -> 2 instances -> Redis).
#   ./loadtest/run.sh 500 4      # 500 players in 4 rooms
set -euo pipefail
cd "$(dirname "$0")/.."
PLAYERS=${1:-500}
ROOMS=${2:-4}
mkdir -p loadtest/out
rm -f loadtest/out/pins.json
node loadtest/host-driver.mjs --base http://localhost:8080 --rooms "$ROOMS" --players "$PLAYERS" > loadtest/out/host.log 2>&1 &
DRIVER=$!
until [ -s loadtest/out/pins.json ]; do sleep 0.5; done
docker run --rm -i --add-host=host.docker.internal:host-gateway \
  -v "$PWD/loadtest:/scripts" -w /scripts \
  grafana/k6:1.4.2 run --summary-export=/scripts/out/k6-summary.json \
  -e BASE=ws://host.docker.internal:8080 -e PLAYERS="$PLAYERS" players.js | tee loadtest/out/k6.log
wait $DRIVER
cat loadtest/out/host.log
