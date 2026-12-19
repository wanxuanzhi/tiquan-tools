#!/bin/sh
# DeviceTools 纯 JVM 主机测试：不安装 APK，不操作手机/模拟器，不联网，不初始化 Root/Shizuku。
# 注意：test/tools/run.sh 由 APK 安装助手测试占用，本测试使用独立入口，互不覆盖。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/devicetools-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT

AJ=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
if [ ! -f "$AJ" ]; then
  echo "未找到 android.jar：$AJ（可用 ANDROID_JAR=/path/to/android.jar 指定）" >&2
  exit 2
fi
JAVAC=${JAVAC:-javac}
JAVA=${JAVA:-java}

"$JAVAC" -encoding UTF-8 -source 8 -target 8 -nowarn -d "$OUT" -cp "$AJ" \
  "$ROOT/test/tools/stubs/com/dsh/perf/root/RootBridge.java" \
  "$ROOT/src/com/dsh/perf/root/DeviceTools.java" \
  "$ROOT/test/tools/java/com/dsh/perf/root/DeviceToolsHostTest.java"

# 运行时带上 android.jar 只是为了让类加载器解析签名里出现的 android.* 类型；
# 测试只调用纯 Java 解析/格式化辅助，不会进入 Android 运行时。
"$JAVA" -cp "$OUT:$AJ" com.dsh.perf.root.DeviceToolsHostTest
