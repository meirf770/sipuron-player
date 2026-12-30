#!/bin/bash
set -e
cd "$(dirname "$0")"
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf gen obj out && mkdir -p gen obj out
aapt package -f -m -J gen -M AndroidManifest.xml -S res -I $AJ
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d obj gen/com/claude/sipuron/R.java src/com/claude/sipuron/*.java
dalvik-exchange --dex --min-sdk-version=24 --output=out/classes.dex obj
aapt package -f -M AndroidManifest.xml -S res -A assets -I $AJ -F out/unsigned.apk
(cd out && aapt add unsigned.apk classes.dex >/dev/null)
python3 patch_manifest.py out/unsigned.apk
zipalign -f -p 4 out/unsigned.apk out/aligned.apk
[ -f player.keystore ] || keytool -genkeypair -keystore player.keystore -storepass sipuron -keypass sipuron -alias player -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Sipuron Player" 2>/dev/null
apksigner sign --min-sdk-version 21 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --ks player.keystore --ks-pass pass:sipuron --key-pass pass:sipuron --out out/sipuron.apk out/aligned.apk
apksigner verify --verbose out/sipuron.apk | head -4
ls -la out/sipuron.apk
