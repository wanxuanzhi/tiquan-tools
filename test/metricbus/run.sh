#!/bin/sh
# MetricBus 单采样结构回归：每个 1.5 秒周期只调用一次 DeviceMetrics.sample，单线程 scheduleWithFixedDelay，不重复/并行采样。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
FILE="$ROOT/src/com/dsh/perf/root/MetricBus.java"
n=$(grep -c 'DeviceMetrics.sample(c, wantGpu)' "$FILE" || true)
[ "$n" -eq 1 ] || { echo "FAIL MetricBus: DeviceMetrics.sample called $n times"; exit 1; }
grep -q 'scheduleWithFixedDelay' "$FILE" || { echo "FAIL MetricBus: not fixed-delay"; exit 1; }
grep -q 'newSingleThreadScheduledExecutor' "$FILE" || { echo "FAIL MetricBus: not single thread"; exit 1; }
grep -q 'hasLiveListener(GPU_FREQ) || hasLiveListener(GPU_FREQ_STATE)' "$FILE" || { echo "FAIL MetricBus: GPU gating"; exit 1; }
[ "$(grep -c 'Thread t = new Thread' "$FILE" || true)" -eq 1 ] || { echo "FAIL MetricBus: unexpected extra sample thread"; exit 1; }
echo "MetricBusSingleSampleTest: 5 checks passed"
