#!/bin/sh
# 纯 JVM：通道排序/切换/持久化、命令失败与不可用区分、退避、rootd 死亡分类。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/resilience-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/ChannelSupervisor.java" \
  "$ROOT/src/com/dsh/perf/root/RecoveryPolicy.java" \
  "$ROOT/src/com/dsh/perf/root/DaemonHealth.java" \
  "$ROOT/test/resilience/ResilienceTest.java"

java -cp "$OUT" com.dsh.perf.root.ResilienceTest
