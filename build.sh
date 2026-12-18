#!/bin/sh
set -e
cd /root/workspace/rootapk
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf out
mkdir -p out/classes out/dex out/tmp
echo "== javac"
javac -source 8 -target 8 -encoding UTF-8 -nowarn -d out/classes -cp "$AJ" src/com/dsh/perf/root/*.java
echo "== d8 ($(ls out/classes/com/dsh/perf/root/*.class | wc -l) 个 class)"
java -cp r8.jar com.android.tools.r8.D8 --release --min-api 23 --lib "$AJ" --output out/dex out/classes/com/dsh/perf/root/*.class
echo "== aapt"
aapt package -f -M AndroidManifest.xml -S res -A assets -I "$AJ" -F out/app.unsigned.apk
echo "== dex into apk"
python3 - <<'PY2'
import zipfile
src='out/app.unsigned.apk'
dst='out/app.aligned.apk'
with zipfile.ZipFile(src) as zi, zipfile.ZipFile(dst,'w') as zo:
    for it in zi.infolist():
        zo.writestr(it, zi.read(it.filename))
    zo.write('out/dex/classes.dex','classes.dex')
PY2
echo "== align+sign"
zipalign -f 4 out/app.aligned.apk out/aligned2.apk
apksigner sign --ks dsh.keystore --ks-pass pass:dshpass --key-pass pass:dshpass --out out/root.apk out/aligned2.apk
ls -l out/root.apk
sha256sum out/root.apk
