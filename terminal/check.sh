#!/bin/bash
# Smoke check: both scripts must show the over-budget warning and both limits.
cd "$(dirname "$0")" || exit 1
for agent in claude antigravity; do
  out=$(./$agent.sh < ../fixtures/$agent.json) || exit 1
  for want in "160.0k/150.0k OVER" "5h 13%" "7d 75%"; do
    [[ "$out" == *"$want"* ]] || { echo "FAIL $agent: no '$want'"; exit 1; }
  done
  echo "ok $agent"
done
./claude.sh < ../fixtures/claude.json | grep -q "(16% of 1.0M)" || { echo "FAIL claude: wrong share of the window"; exit 1; }
