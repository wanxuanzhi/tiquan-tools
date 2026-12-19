#!/bin/sh
# v0.35.2 实验性能力状态/门禁/路由的纯 JVM 回归。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
AJ=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
if [ ! -f "$AJ" ]; then
  echo "android.jar not found: $AJ" >&2
  exit 1
fi
OUT=$(mktemp -d "${TMPDIR:-/tmp}/experimental-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$AJ" -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/Experimental.java" \
  "$ROOT/src/com/dsh/perf/root/FeatureStore.java" \
  "$ROOT/test/experimental/ExperimentalTest.java"
java -cp "$OUT:$AJ" com.dsh.perf.root.ExperimentalTest
