#!/bin/sh
# 能力包 YAML 子集解析器 + 模块 ZIP → 声明式能力包转换器 的纯 JVM 单测。
# 不安装 APK、不触碰设备、不执行任何模块脚本。
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

CP="$ROOT/test/libs/json-20240303.jar"

javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$TMP" -cp "$CP" \
  "$ROOT/src/com/dsh/perf/root/CapabilityYaml.java" \
  "$ROOT/src/com/dsh/perf/root/CapabilityPack.java" \
  "$ROOT/src/com/dsh/perf/root/SessionSpoofPolicy.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleSafety.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleStateSnapshot.java" \
  "$ROOT/src/com/dsh/perf/root/BootStorm.java" \
  "$ROOT/src/com/dsh/perf/root/RootScriptFrame.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleUpdateCheck.java" \
  "$ROOT/src/com/dsh/perf/root/ModuleCapabilityConverter.java" \
  "$ROOT/test/convert/CapabilityYamlTest.java" \
  "$ROOT/test/convert/ModuleCapabilityConverterTest.java"

java -cp "$TMP:$CP" com.dsh.perf.root.CapabilityYamlTest
java -cp "$TMP:$CP" com.dsh.perf.root.ModuleCapabilityConverterTest
