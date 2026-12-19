#!/bin/sh
# 功能注册表/元数据纯 JVM 回归。不启动 Android 运行时，不触碰设备。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/feature-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
AJ=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}

javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT" -cp "$AJ" \
  "$ROOT/src/com/dsh/perf/root/FeatureMeta.java" \
  "$ROOT/src/com/dsh/perf/root/FeatureData.java" \
  "$ROOT/src/com/dsh/perf/root/FeaturePlugin.java" \
  "$ROOT/src/com/dsh/perf/root/FeatureRegistry.java" \
  "$ROOT/test/feature/FeatureRegistryTest.java"

java -cp "$OUT:$AJ" com.dsh.perf.root.FeatureRegistryTest
