#!/bin/sh
# WizardStateMachine 纯 JVM 测试：不依赖 Android 运行时、不构建 APK、不联网。
# 只编译 WizardStateMachine.java 和测试本身，输出到临时目录，结束后删除。
set -e
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/wizard-sm-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"

"$JAVAC" -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/WizardStateMachine.java" \
  "$ROOT/test/wizard/WizardStateMachineTest.java"

"$JAVA" -cp "$OUT" com.dsh.perf.root.WizardStateMachineTest
