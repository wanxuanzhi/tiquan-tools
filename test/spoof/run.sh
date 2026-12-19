#!/bin/sh
# v0.30 会话属性白名单/值校验/预设的纯 JVM 回归。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/spoof-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$AJ" -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/SessionSpoofPolicy.java" \
  "$ROOT/src/com/dsh/perf/root/SessionHideMask.java" \
  "$ROOT/src/com/dsh/perf/root/FeatureStore.java" \
  "$ROOT/test/spoof/SessionSpoofPolicyTest.java" \
  "$ROOT/test/spoof/SessionHideMaskTest.java" \
  "$ROOT/test/spoof/FeatureDefaultTest.java"
java -cp "$OUT:$AJ" com.dsh.perf.root.SessionSpoofPolicyTest
java -cp "$OUT:$AJ" com.dsh.perf.root.SessionHideMaskTest
java -cp "$OUT:$AJ" com.dsh.perf.root.FeatureDefaultTest
