#!/bin/sh
# 纯 JVM 安全自愈测试：原因映射、白名单/可用性、成功记忆、确认文案、脱敏、执行前复查。
# 不依赖 Android、不联网、不执行任何命令。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/selfheal-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/DiagEngine.java" \
  "$ROOT/src/com/dsh/perf/root/PrivacyRedact.java" \
  "$ROOT/src/com/dsh/perf/root/LocalMemory.java" \
  "$ROOT/src/com/dsh/perf/root/RecoveryPlan.java" \
  "$ROOT/src/com/dsh/perf/root/SelfHealPlan.java" \
  "$ROOT/src/com/dsh/perf/root/SelfHealRunnerLogic.java" \
  "$ROOT/test/selfheal/SelfHealPlanTest.java"

java -cp "$OUT" com.dsh.perf.root.SelfHealPlanTest "$ROOT"
