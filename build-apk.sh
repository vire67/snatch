#!/bin/bash
# Lightweight manual build (no Gradle daemon): aapt2 + javac + d8 + apksigner.
# v0.0.1 (first public release; internal versionCode 5): universal APK by default (arm64-v8a + armeabi-v7a + x86_64) so one file
# installs on modern/old phones, foldables, tablets, Chromebooks, emulators
# and Android TV. Build a single-ABI split with e.g.:
#   ABIS="arm64-v8a" OUT_APK=video-downloader-arm64.apk ./build-apk.sh
# The 66.8MB MDX-Net vocal-separation model is NOT bundled; the app
# downloads it once on first use and verifies its SHA-256.
# Requirements: JDK 17, Android SDK build-tools 34 + platform android-34.
# Override locations with ANDROID_SDK / JAVA_HOME if they differ.
set -e
cd "$(dirname "$0")"
SDK=${ANDROID_SDK:-${ANDROID_HOME:-$HOME/workspace/nite-android/android-sdk}}
BT=$SDK/build-tools/34.0.0
JDK=${JAVA_HOME:-$HOME/workspace/nite-android/tools/jdk}
export JAVA_HOME=$JDK
export PATH=$JDK/bin:$PATH
AJAR=$SDK/platforms/android-34/android.jar
OUT=build-manual
OUT_APK=${OUT_APK:-video-downloader.apk}
ABIS=${ABIS:-"arm64-v8a armeabi-v7a x86_64"}
VERSION_CODE=${VERSION_CODE:-6}
VERSION_NAME=${VERSION_NAME:-0.0.2}
MIN_SDK=${MIN_SDK:-24}
ORT_AAR=libs/onnxruntime-android-1.19.2.aar
ORT_DIR=libs/ort
if [ ! -f "$ORT_AAR" ]; then
  mkdir -p libs
  curl -sL -o "$ORT_AAR" \
    "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.19.2/onnxruntime-android-1.19.2.aar"
fi
# Always refresh native libs so every requested ABI is present.
rm -rf "$ORT_DIR" && mkdir -p "$ORT_DIR"
unzip -o -q "$ORT_AAR" classes.jar "jni/*/*.so" -d "$ORT_DIR"
rm -rf $OUT && mkdir -p $OUT/compiled $OUT/classes $OUT/dex

$BT/aapt2 compile --dir app/src/main/res -o $OUT/compiled
$BT/aapt2 link -o $OUT/unsigned.apk -I $AJAR \
  --manifest app/src/main/AndroidManifest.xml --rename-manifest-package com.bksc.videodownloader \
  --min-sdk-version $MIN_SDK --target-sdk-version 34 \
  --version-code $VERSION_CODE --version-name $VERSION_NAME \
  $OUT/compiled/*.flat

$JDK/bin/javac -encoding UTF-8 -source 11 -target 11 -cp $AJAR:$ORT_DIR/classes.jar -d $OUT/classes \
  $(find app/src/main/java -name '*.java')

$JDK/bin/java -Xmx512m -cp $BT/lib/d8.jar com.android.tools.r8.D8 \
  --lib $AJAR --min-api $MIN_SDK --output $OUT/dex \
  $(find $OUT/classes -name '*.class') $ORT_DIR/classes.jar

cd $OUT/dex && zip -q ../unsigned.apk classes*.dex && cd ../..
for abi in $ABIS; do
  mkdir -p $OUT/lib/$abi
  cp $ORT_DIR/jni/$abi/*.so $OUT/lib/$abi/
  (cd $OUT && zip -q -9 unsigned.apk lib/$abi/libonnxruntime.so lib/$abi/libonnxruntime4j_jni.so)
done
$BT/zipalign -f -p 4 $OUT/unsigned.apk $OUT/aligned.apk

KS=${KEYSTORE:-debug.keystore}
if [ ! -f "$KS" ]; then
  $JDK/bin/keytool -genkeypair -keystore $KS -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Personal,C=SA" >/dev/null 2>&1
fi
$BT/apksigner sign --ks $KS --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_APK" $OUT/aligned.apk
echo "Built: $(pwd)/$OUT_APK ($(du -h "$OUT_APK" | cut -f1)) ABIs: $ABIS"
