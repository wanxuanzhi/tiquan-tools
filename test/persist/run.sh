#!/bin/sh
# v0.31 持久化路线契约测试：严格解析/验签 + Dry-Run 纯逻辑 + 步骤级推演报告。
# 纯 JVM，不读写设备、不执行 shell；不使用 JUnit，沿用本仓库 main 方法断言风格。
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
cd "$ROOT"

# PersistRoute 自带严格 JSON 解析器，不依赖 org.json；仍把仓库统一测试 jar 放进 classpath。
CP="$ROOT/test/libs/json-20240303.jar"

javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$CP" -d "$TMP" \
  "$ROOT/src/com/dsh/perf/root/PersistSignature.java" \
  "$ROOT/src/com/dsh/perf/root/PersistRoute.java" \
  "$ROOT/src/com/dsh/perf/root/PersistDryRun.java" \
  "$ROOT/src/com/dsh/perf/root/PersistReport.java" \
  "$ROOT/test/persist/PersistRouteTest.java" \
  "$ROOT/test/persist/PersistDryRunTest.java" \
  "$ROOT/test/persist/PersistReportTest.java"

java -cp "$TMP:$CP" com.dsh.perf.root.PersistRouteTest
java -cp "$TMP:$CP" com.dsh.perf.root.PersistDryRunTest
java -cp "$TMP:$CP" com.dsh.perf.root.PersistReportTest
