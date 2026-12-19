#!/bin/sh
# 纯 JVM 测试：不访问设备、不写工作区文件（临时编译目录放 TMPDIR）。
# 新增源用 android-23 android.jar 编译，验证与现有 Android 目标兼容。
set -e
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${TMPDIR:-/tmp}/isolation-audit-test.$$"
AJ="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
mkdir -p "$OUT"
trap 'rm -rf "$OUT"' EXIT
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
cd "$ROOT"
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT" -cp "$AJ" \
  "src/com/dsh/perf/root/KernelPulse.java" \
  "src/com/dsh/perf/root/IsolationAudit.java" \
  "test/isolation/KernelPulseTest.java" \
  "test/isolation/IsolationAuditTest.java"
"$JAVA" -cp "$OUT:$AJ" com.dsh.perf.root.KernelPulseTest
"$JAVA" -cp "$OUT:$AJ" com.dsh.perf.root.IsolationAuditTest
