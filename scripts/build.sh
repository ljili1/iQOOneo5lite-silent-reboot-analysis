#!/usr/bin/env bash
# 构建 LSPosed 模块 APK（不依赖 Gradle）
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

VERSION="2.1"
OUT_NAME="NoSilentReboot-v${VERSION}.apk"
SRC="module/java"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
JAR="$SDK/platforms/android-34/android.jar"

[ -x "$BT/aapt2" ] || { echo "找不到 aapt2，检查 ANDROID_HOME"; exit 1; }
[ -f "$JAR" ] || { echo "找不到 android.jar: $JAR"; exit 1; }
[ -f "$SRC/com/doubao/nosilentreboot/Hook.java" ] || { echo "找不到 $SRC/com/doubao/nosilentreboot/Hook.java"; exit 1; }

echo "build-tools: $BT"
echo "version: $VERSION"
rm -rf build dist
mkdir -p build/gen build/classes build/dex build/stubcls dist

javac -nowarn -source 8 -target 8 -classpath "$JAR" -d build/stubcls \
  $(find module/stubapi -name '*.java')
(cd build/stubcls && jar cf ../stubapi.jar .)

"$BT/aapt2" compile --dir module/res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$JAR" \
  --manifest module/AndroidManifest.xml -R build/res.zip -A module/assets \
  --java build/gen --min-sdk-version 29 --target-sdk-version 34 --auto-add-overlay

javac -nowarn -source 8 -target 8 -classpath "$JAR:build/stubapi.jar" -d build/classes \
  $(find build/gen "$SRC" -name '*.java')

"$BT/d8" --release --min-api 29 --lib "$JAR" --output build/dex \
  $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk

keytool -genkeypair -keystore build/ks.jks -storepass nosilentrebooot -keypass nosilentrebooot \
  -alias key0 -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=NoSilentReboot" >/dev/null 2>&1
"$BT/apksigner" sign --ks build/ks.jks --ks-pass pass:nosilentrebooot --key-pass pass:nosilentrebooot \
  --out "dist/$OUT_NAME" build/aligned.apk
"$BT/apksigner" verify --print-certs "dist/$OUT_NAME" | head -3

for cls in nosilentreboot/Hook nosilentreboot/ConfigActivity; do
  unzip -p "dist/$OUT_NAME" classes.dex | grep -aq "$cls" \
    || { echo "dex 里没有 $cls，构建异常"; exit 1; }
done

echo "OK: dist/$OUT_NAME ($(stat -c%s "dist/$OUT_NAME") bytes)"
