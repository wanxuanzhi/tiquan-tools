#!/bin/sh
# 纯 JVM 测试：不依赖 Android，不安装 APK，不触碰设备。
set -eu
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -nowarn -d "$TMP" \
  "$ROOT/src/com/dsh/perf/root/BootGuardCore.java" \
  "$ROOT/src/com/dsh/perf/root/RecoveryPlan.java" \
  "$ROOT/test/bootguard/BootGuardCoreTest.java" \
  "$ROOT/test/bootguard/RecoveryPlanTest.java"
"$JAVA" -cp "$TMP" com.dsh.perf.root.BootGuardCoreTest
"$JAVA" -cp "$TMP" com.dsh.perf.root.RecoveryPlanTest
