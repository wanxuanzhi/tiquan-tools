#!/bin/sh
# 本地自动化规则/优先级/回差/前台包名解析的纯 JVM 回归。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/automation-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/AutomationPolicy.java" \
  "$ROOT/src/com/dsh/perf/root/ForegroundAppParser.java" \
  "$ROOT/src/com/dsh/perf/root/AutomationFailure.java" \
  "$ROOT/test/automation/AutomationPolicyTest.java" \
  "$ROOT/test/automation/AutomationFailureTest.java"

java -cp "$OUT" com.dsh.perf.root.AutomationPolicyTest
java -cp "$OUT" com.dsh.perf.root.AutomationFailureTest
