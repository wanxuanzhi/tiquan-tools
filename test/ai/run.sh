#!/bin/sh
# 纯 JVM：AI 预算估算测试。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$TMP" \
  "$ROOT/src/com/dsh/perf/root/AiBudget.java" \
  "$ROOT/test/ai/AiBudgetTest.java"
java -cp "$TMP" com.dsh.perf.root.AiBudgetTest
