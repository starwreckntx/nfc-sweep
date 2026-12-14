#!/usr/bin/env bash
# Build NFC Sweep without Gradle. Needs ANDROID_HOME with platforms;android-34 and build-tools;36.0.0.
# Signing: set KS (keystore path), KS_PASS, KS_ALIAS.
set -euo pipefail
BT=$ANDROID_HOME/build-tools/36.0.0; AJ=$ANDROID_HOME/platforms/android-34/android.jar
rm -rf build && mkdir -p build/res build/classes build/gen build/dex
$BT/aapt2 compile --dir res -o build/res/res.zip
$BT/aapt2 link -I $AJ --manifest AndroidManifest.xml -o build/base.apk build/res/res.zip --java build/gen
javac -Xlint:-options -source 8 -target 8 -bootclasspath $AJ -classpath $AJ -d build/classes $(find src build/gen -name '*.java')
(cd build/classes && jar cf ../classes.jar .)
$BT/d8 --min-api 21 --lib $AJ --output build/dex build/classes.jar
cp build/base.apk build/unsigned.apk && (cd build/dex && zip -q ../unsigned.apk classes.dex)
$BT/zipalign -f 4 build/unsigned.apk build/aligned.apk
$BT/apksigner sign --ks "$KS" --ks-pass "pass:$KS_PASS" --ks-key-alias "$KS_ALIAS" --out NFC-Sweep.apk build/aligned.apk
$BT/apksigner verify NFC-Sweep.apk && sha256sum NFC-Sweep.apk
