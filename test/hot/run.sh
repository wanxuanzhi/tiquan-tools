#!/bin/sh
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(CDPATH= cd -- "$HERE/../.." && pwd)
OUT="$HERE/out"
cd "$ROOT"
rm -rf "$OUT"
mkdir -p "$OUT/classes"
javac -source 8 -target 8 -encoding UTF-8 -Xlint:-options -d "$OUT/classes" \
  "$HERE/stubs/android/util/Base64.java" \
  "$HERE/stubs/com/dsh/perf/root/RootBridge.java" \
  "src/com/dsh/perf/root/HotStartModules.java" \
  "$HERE/java/com/dsh/perf/root/HotStartModulesHostTest.java"
java -cp "$OUT/classes" com.dsh.perf.root.HotStartModulesHostTest
