#!/bin/sh
# 纯 JVM：内存/IO 调校白名单与解析测试。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
javac -source 8 -target 8 -encoding UTF-8 -nowarn -d "$TMP" \
  "$ROOT/src/com/dsh/perf/root/PlatformPolicy.java" \
  "$ROOT/test/platform/PlatformPolicyTest.java"
java -cp "$TMP" com.dsh.perf.root.PlatformPolicyTest
