#!/bin/sh
# 语言偏好归一化、英文短语目录与动态拼接的纯 JVM 回归。
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
OUT=$(mktemp -d "${TMPDIR:-/tmp}/i18n-test.XXXXXX")
trap 'rm -rf "$OUT"' EXIT
CP="$ROOT/test/libs/json-20240303.jar"

javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$CP" -d "$OUT" \
  "$ROOT/src/com/dsh/perf/root/LanguagePolicy.java" \
  "$ROOT/src/com/dsh/perf/root/PhraseCatalog.java" \
  "$ROOT/test/i18n/LanguagePolicyTest.java" \
  "$ROOT/test/i18n/PhraseCatalogTest.java"

java -cp "$OUT:$CP" com.dsh.perf.root.LanguagePolicyTest
java -cp "$OUT:$CP" com.dsh.perf.root.PhraseCatalogTest
