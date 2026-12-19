#!/bin/sh
# 纯 JVM 测试：不依赖 Android，不安装 APK，不触碰设备。
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${TMPDIR:-/tmp}/module-safety-test.$$"
mkdir -p "$OUT"
trap 'rm -rf "$OUT"' EXIT
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT" \
  -cp "$ROOT/test/libs/json-20240303.jar" \
  "$ROOT/src/com/dsh/perf/root/ModuleSafety.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleStateSnapshot.java" \
  "$ROOT/src/com/dsh/perf/root/BootStorm.java" \
  "$ROOT/src/com/dsh/perf/root/RootScriptFrame.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleUpdateCheck.java" \
  "$ROOT/test/module/ModuleSafetyTest.java" \
  "$ROOT/test/module/ModuleStateSnapshotTest.java" \
  "$ROOT/test/module/BootStormTest.java" \
  "$ROOT/test/module/RootScriptFrameTest.java" \
  "$ROOT/test/module/ModuleUpdateCheckTest.java"
"$JAVA" -cp "$OUT:$ROOT/test/libs/json-20240303.jar" com.dsh.perf.root.ModuleSafetyTest
"$JAVA" -cp "$OUT:$ROOT/test/libs/json-20240303.jar" com.dsh.perf.root.ModuleStateSnapshotTest
"$JAVA" -cp "$OUT:$ROOT/test/libs/json-20240303.jar" com.dsh.perf.root.BootStormTest
"$JAVA" -cp "$OUT:$ROOT/test/libs/json-20240303.jar" com.dsh.perf.root.RootScriptFrameTest
"$JAVA" -cp "$OUT:$ROOT/test/libs/json-20240303.jar" com.dsh.perf.root.ModuleUpdateCheckTest
