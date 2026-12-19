#!/bin/sh
# 纯 JVM：回滚记录判定、模块日志聚合、能力包导出。
# 不联网、不安装 APK、不调用 ksud、不触碰设备；android.jar 只用于解析类型签名。
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d "${TMPDIR:-/tmp}/moduleplus-test.XXXXXX")"
trap 'rm -rf "$TMP"' EXIT

AJ="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
CP="$ROOT/test/libs/json-20240303.jar"

javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$CP:$AJ" -d "$TMP" \
  "$ROOT/test/moduleplus/stubs/com/dsh/perf/root/RootBridge.java" \
  "$ROOT/test/moduleplus/stubs/com/dsh/perf/root/ModuleInstaller.java" \
  "$ROOT/test/moduleplus/stubs/com/dsh/perf/root/SecurityLog.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleRollback.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleLogAggregator.java" \
  "$ROOT/src/com/dsh/perf/root/SessionSpoofPolicy.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityYaml.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityPack.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityExporter.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleSafety.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityConflictCheck.java" \
  "$ROOT/src/com/dsh/perf/root/PrivacyRedact.java" \
  "$ROOT/test/moduleplus/ModuleRollbackTest.java" \
  "$ROOT/test/moduleplus/ModuleLogAggregatorTest.java" \
  "$ROOT/test/moduleplus/CapabilityExporterTest.java" \
  "$ROOT/test/moduleplus/CapabilityConflictTest.java"

java -cp "$TMP:$CP:$AJ" com.dsh.perf.root.ModuleRollbackTest
java -cp "$TMP:$CP:$AJ" com.dsh.perf.root.ModuleLogAggregatorTest
java -cp "$TMP:$CP:$AJ" com.dsh.perf.root.CapabilityExporterTest
java -cp "$TMP:$CP:$AJ" com.dsh.perf.root.CapabilityConflictTest
