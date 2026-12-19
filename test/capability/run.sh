#!/bin/sh
# 能力包解析校验 + 已应用记录往返 + 执行器纯 JVM 测试；不读写设备。
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

CP="$ROOT/test/libs/json-20240303.jar"

javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$CP" -d "$TMP" \
  "$ROOT/test/capability/stubs/android/content/Context.java" \
  "$ROOT/test/capability/stubs/com/dsh/perf/root/RootBridge.java" \
  "$ROOT/src/com/dsh/perf/root/SessionSpoofPolicy.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityYaml.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityPack.java" \
  "$ROOT/src/com/dsh/perf/root/AppliedPack.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityReport.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityReportStore.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityExecutor.java" \
  "$ROOT/test/capability/CapabilityPackTest.java" \
  "$ROOT/test/capability/AppliedPackTest.java" \
  "$ROOT/test/capability/CapabilityExecutorTest.java" \
  "$ROOT/test/capability/CapabilityRollbackTest.java"

java -cp "$TMP:$CP" com.dsh.perf.root.CapabilityPackTest
java -cp "$TMP:$CP" com.dsh.perf.root.AppliedPackTest
java -cp "$TMP:$CP" com.dsh.perf.root.CapabilityExecutorTest
java -cp "$TMP:$CP" com.dsh.perf.root.CapabilityRollbackTest
