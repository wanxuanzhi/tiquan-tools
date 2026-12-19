#!/bin/sh
# 纯 JVM 测试：诊断规则矩阵、本机记忆、候选 profile 排序。不依赖 Android、不联网。
set -e
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/diag-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/DiagEngine.java" \
  "$ROOT/src/com/dsh/perf/root/PrivacyRedact.java" \
  "$ROOT/src/com/dsh/perf/root/LocalMemory.java" \
  "$ROOT/src/com/dsh/perf/root/KernelRelease.java" \
  "$ROOT/src/com/dsh/perf/root/ProfileMatcher.java" \
  "$ROOT/test/diag/DiagEngineTest.java"

java -cp "$OUT" com.dsh.perf.root.DiagEngineTest "$ROOT"
