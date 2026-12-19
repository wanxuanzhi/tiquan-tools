#!/bin/sh
# 纯 JVM：终端高风险命令提示（含触发任务禁止的高风险模式）。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$TMP" \
  "$ROOT/src/com/dsh/perf/root/TerminalGuard.java" \
  "$ROOT/src/com/dsh/perf/root/SlidePolicy.java" \
  "$ROOT/src/com/dsh/perf/root/TriggerPolicy.java" \
  "$ROOT/test/terminal/TerminalGuardTest.java" \
  "$ROOT/test/terminal/SlidePolicyTest.java" \
  "$ROOT/test/terminal/TriggerPolicyTest.java"
java -cp "$TMP" com.dsh.perf.root.TerminalGuardTest
java -cp "$TMP" com.dsh.perf.root.SlidePolicyTest
java -cp "$TMP" com.dsh.perf.root.TriggerPolicyTest
