#!/bin/sh
set -e
cd /root/workspace/rootapk
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
AIDL=${AIDL:-/usr/bin/aidl}
LIBS="libs/shizuku-api-13.1.5.jar:libs/shizuku-provider-13.1.5.jar:libs/shizuku-aidl-13.1.5.jar:libs/shizuku-shared-13.1.5.jar:libs/androidx-annotation-1.3.0.jar"
rm -rf out gen
mkdir -p out/classes out/dex out/tmp out/stub gen
echo "== aidl"
$AIDL -o gen src/com/dsh/perf/root/IShellService.aidl
echo "== compile-only tile stub (API 24; not packaged)"
javac -source 8 -target 8 -encoding UTF-8 -nowarn -d out/stub -cp "$AJ" \
  tools/stubs/android/service/quicksettings/TileService.java \
  tools/stubs/android/service/quicksettings/Tile.java
echo "== javac"
javac -source 8 -target 8 -encoding UTF-8 -nowarn -d out/classes -cp "$AJ:$LIBS:out/stub" src/com/dsh/perf/root/*.java gen/com/dsh/perf/root/IShellService.java
echo "== diag rules self-test"
sh test/diag/run.sh
echo "== self-heal plan self-test"
sh test/selfheal/run.sh
echo "== wizard state-machine self-test"
sh test/wizard/run.sh
echo "== capability pack self-test"
sh test/capability/run.sh
echo "== persist route contract self-test"
sh test/persist/run.sh
echo "== yaml and module conversion self-test"
sh test/convert/run.sh
echo "== compatibility matrix self-test"
sh test/compat/run.sh
echo "== ai budget self-test"
sh test/ai/run.sh
echo "== session window self-test"
sh test/session/run.sh
echo "== resilience self-test"
sh test/resilience/run.sh
echo "== boot guard self-test"
sh test/bootguard/run.sh
echo "== module rollback/export self-test"
sh test/moduleplus/run.sh
echo "== feature registry self-test"
sh test/feature/run.sh
echo "== spoof property policy self-test"
sh test/spoof/run.sh
echo "== experimental gate self-test"
sh test/experimental/run.sh
echo "== automation policy self-test"
sh test/automation/run.sh
echo "== GPU clock policy self-test"
sh test/gpu/run.sh
echo "== language policy self-test"
sh test/i18n/run.sh
echo "== MetricBus single-sample self-test"
sh test/metricbus/run.sh
echo "== module safety self-test"
sh test/module/run.sh
echo "== scheme/profile self-test"
sh test/scheme/run.sh
echo "== isolation audit self-test"
sh test/isolation/run.sh
echo "== background verification harness static self-test"
sh test/background/run.sh
echo "== platform policy self-test"
sh test/platform/run.sh
echo "== terminal guard self-test"
sh test/terminal/run.sh
echo "== d8 ($(ls out/classes/com/dsh/perf/root/*.class | wc -l) 个 class)"
java -cp r8.jar com.android.tools.r8.D8 --release --min-api 24 --lib "$AJ" --output out/dex \
  out/classes/com/dsh/perf/root/*.class \
  libs/shizuku-api-13.1.5.jar libs/shizuku-provider-13.1.5.jar \
  libs/shizuku-aidl-13.1.5.jar libs/shizuku-shared-13.1.5.jar
echo "== aapt"
aapt package -f -M AndroidManifest.xml -S res -A assets -I "$AJ" -F out/app.unsigned.apk
echo "== dex into apk"
python3 - <<'PY2'
import glob, os, zipfile
src='out/app.unsigned.apk'
dst='out/app.aligned.apk'
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst,'w') as zo:
    for it in zi.infolist():
        zo.writestr(it, zi.read(it.filename))
    for dex in sorted(glob.glob('out/dex/classes*.dex')):
        zo.write(dex, os.path.basename(dex))
    # GhostLock / LSPrivilege prebuilt arm64 executable (not a JNI .so).
    # extractNativeLibs=true makes PackageManager extract it to nativeLibraryDir.
    native = 'libs/ghostlock/arm64-v8a/libghostlock.so'
    if not os.path.isfile(native):
        raise SystemExit('missing native engine: ' + native)
    info = zipfile.ZipInfo('lib/arm64-v8a/libghostlock.so', date_time=(1980, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_DEFLATED
    info.create_system = 3
    info.external_attr = 0o100755 << 16
    with open(native, 'rb') as fh:
        zo.writestr(info, fh.read())
PY2
echo "== align+sign"
zipalign -f 4 out/app.aligned.apk out/aligned2.apk
KEYSTORE=${KEYSTORE:-/root/.dsh/keys/dsh.keystore}
KS_PASS=${KS_PASS:-$(cat /root/.dsh/keys/dsh.pass 2>/dev/null)}
if [ ! -f "$KEYSTORE" ] || [ -z "$KS_PASS" ]; then
  echo "missing signing key or password (set KEYSTORE and KS_PASS; never commit the keystore)" >&2
  exit 1
fi
apksigner sign --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" --out out/root.apk out/aligned2.apk
ls -l out/root.apk
sha256sum out/root.apk
