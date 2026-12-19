#!/bin/sh
# 离线兼容矩阵测试：矩阵与 profile 索引一致性 + 解析器。
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
CP="$ROOT/test/libs/json-20240303.jar"

if command -v python3 >/dev/null 2>&1; then
  python3 "$ROOT/tools/gen_compat_matrix.py" --check
fi

javac -source 8 -target 8 -encoding UTF-8 -nowarn -cp "$CP" -d "$TMP" \
  "$ROOT/src/com/dsh/perf/root/CompatMatrix.java" \
  "$ROOT/test/compat/CompatMatrixTest.java"

java -cp "$TMP:$CP" com.dsh.perf.root.CompatMatrixTest "$ROOT"
