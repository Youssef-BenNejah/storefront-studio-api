#!/bin/bash
# B1.3 baseline: ramp runs + docker stats sampling. Output: frontend/docs/perf/k6-<name>.json and stats-<name>.txt
OUT="D:/store generator/frontend/docs/perf"
run() { name=$1; script=$2; store=$3
  ( while true; do echo "$(date +%T) $(docker stats --no-stream --format '{{.Name}} cpu={{.CPUPerc}} mem={{.MemUsage}}' audit-mongo store-redis | tr '\n' ' ')" >> "$OUT/stats-$name.txt"; sleep 10; done ) & SP=$!
  MSYS_NO_PATHCONV=1 docker run --rm -i -v "D:/store generator/backend/perf:/perf" -v "$OUT:/out" -w /perf -e SHAPE=ramp -e STORE=$store grafana/k6 run --summary-export=/out/k6-$name.json $script > "$OUT/k6-$name.txt" 2>&1
  kill $SP 2>/dev/null; sleep 20
}
run browse-100 browse.js perf-100
run browse-5k browse.js perf-5k
run browse-50k browse.js perf-50k
run mixed-100 mixed.js perf-100
run cart-checkout-100 cart-checkout.js perf-100
run admin admin.js ridge-outdoor
echo done > "$OUT/baseline-done.txt"
