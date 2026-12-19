#!/bin/sh
# GPU 频率单位解析、0=空闲、缓存与失败门限的纯 JVM 回归。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/gpu-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/GpuClockPolicy.java" \
  "$ROOT/test/gpu/GpuClockPolicyTest.java"

java -cp "$OUT" com.dsh.perf.root.GpuClockPolicyTest
