#!/bin/sh
# APK 安装助手纯 JVM 逻辑测试：android.jar 只用于解析 Android 类型的签名，
# 测试只调用纯逻辑方法，不启动 Android 运行时、不安装 APK、不触碰设备。
set -e
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)"
OUT="${TMPDIR:-/tmp}/apk-install-test.$$"
AJ="${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}"
JAVAC="${JAVAC:-javac}"
JAVA="${JAVA:-java}"
mkdir -p "$OUT"
trap 'rm -rf "$OUT"' EXIT

# 1) javac 编译检查：新类必须能与 build.sh 相同的 android-23 jar 一起编译。
"$JAVAC" -source 8 -target 8 -encoding UTF-8 -nowarn -d "$OUT" -cp "$AJ" \
  "$ROOT/src/com/dsh/perf/root/ApkInstallHelper.java" \
  "$ROOT/src/com/dsh/perf/root/InstallResultReceiver.java" \
  "$ROOT/test/tools/ApkInstallHelperTest.java"

# 2) 纯 JVM 运行：android.jar 在类路径上只为通过 JVM 类校验；
#    测试没有调用任何 Android 方法（调用会触发 "Stub!" 运行时异常）。
"$JAVA" -cp "$OUT:$AJ" com.dsh.perf.root.ApkInstallHelperTest
