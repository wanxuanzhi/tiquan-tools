#!/bin/sh
# GhostRoot 多内核 profile 纯 JVM 测试：不依赖 Android 运行时、不联网、不启动 native。
# 编译 GhostRoot + 最小 android.* 桩 + 测试；读取真实 assets/ghostroot/profiles/。
set -e
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/root-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

javac -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" \
  "$ROOT/test/root/stubs/android/content/Context.java" \
  "$ROOT/test/root/stubs/android/content/pm/ApplicationInfo.java" \
  "$ROOT/test/root/stubs/android/content/pm/PackageManager.java" \
  "$ROOT/test/root/stubs/android/content/res/AssetManager.java" \
  "$ROOT/test/root/stubs/android/os/Build.java" \
  "$ROOT/src/com/dsh/perf/root/GhostRoot.java" \
  "$ROOT/test/root/com/dsh/perf/root/GhostRootProfilesTest.java"

java -cp "$OUT" com.dsh.perf.root.GhostRootProfilesTest "$ROOT"
