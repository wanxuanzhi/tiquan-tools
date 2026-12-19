#!/bin/sh
# 纯 JVM 数据层测试：不依赖 Android 运行时、不联网。
# 只编译 Scheme/SchemeBrand/SchemeParser 和测试本身；SchemeIndex 需要 android.jar，由 build.sh 覆盖编译。
set -e
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/scheme-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/Scheme.java" \
  "$ROOT/src/com/dsh/perf/root/SchemeBrand.java" \
  "$ROOT/src/com/dsh/perf/root/SchemeParser.java" \
  "$ROOT/test/scheme/com/dsh/perf/root/SchemeDataTest.java"

java -cp "$OUT" com.dsh.perf.root.SchemeDataTest
