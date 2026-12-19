#!/bin/sh
# 工具箱主机测试（AppInventory / LogTools）：纯 JVM，不安装 APK，不触碰设备。
# 先用 android.jar 编译检查全项目源码，再跑 ToolboxTest。
set -e
ROOT="$(CDPATH= cd -- "$(dirname "$0")/../.." && pwd)"
AJ="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
AIDL="${AIDL:-/usr/bin/aidl}"
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
OUT="$(mktemp -d "${TMPDIR:-/tmp}/toolbox-test.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
mkdir -p "$OUT/classes" "$OUT/gen" "$OUT/tests"

LIBS=""
for j in "$ROOT"/libs/*.jar; do
  [ -f "$j" ] || continue
  LIBS="$LIBS:$j"
done
CP="$AJ$LIBS"

echo "== aidl"
"$AIDL" -o "$OUT/gen" "$ROOT/src/com/dsh/perf/root/IShellService.aidl"

echo "== javac (all project sources)"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT/classes" -cp "$CP" \
  "$ROOT"/src/com/dsh/perf/root/*.java \
  "$OUT/gen/com/dsh/perf/root/IShellService.java"

echo "== javac (tests)"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT/tests" \
  -cp "$OUT/classes:$CP" "$ROOT/test/tools/ToolboxTest.java"

echo "== run"
"$JAVA" -cp "$OUT/tests:$OUT/classes:$CP" com.dsh.perf.root.ToolboxTest
