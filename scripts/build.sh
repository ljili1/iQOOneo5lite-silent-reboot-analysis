#!/usr/bin/env bash
# 构建 LSPosed 模块 APK（不依赖 Gradle）
# 依赖：JDK 8+（含 javac/keytool）、Android build-tools、platforms/android-34/android.jar
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
JAR="$SDK/platforms/android-34/android.jar"

[ -x "$BT/aapt2" ] || { echo "找不到 aapt2，检查 ANDROID_HOME"; exit 1; }
[ -f "$JAR" ] || { echo "找不到 android.jar: $JAR"; exit 1; }

echo "build-tools: $BT"
rm -rf build dist
mkdir -p build/gen build/classes build/dex build/stubcls dist

# 1. 编译期 Xposed API 桩（不进包）
javac -nowarn -source 8 -target 8 -classpath "$JAR" -d build/stubcls \
  $(find module/stubapi -name '*.java')
(cd build/stubcls && jar cf ../stubapi.jar .)

# 2. 资源与清单
"$BT/aapt2" compile --dir module/res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$JAR" \
  --manifest module/AndroidManifest.xml -R build/res.zip -A module/assets \
  --java build/gen --min-sdk-version 29 --target-sdk-version 34 --auto-add-overlay

# 3. 模块代码
javac -nowarn -source 8 -target 8 -classpath "$JAR:build/stubapi.jar" -d build/classes \
  $(find build/gen module/java -name '*.java')

# 4. dex + 打包 + 对齐
"$BT/d8" --release --min-api 29 --lib "$JAR" --output build/dex \
  $(find build/classes -name '*.class')
(cd build/dex && zip -q ../base.apk classes.dex)
"$BT/zipalign" -f 4 build/base.apk build/aligned.apk

# 5. 签名（CI 与本地都用一次性密钥，仅用于安装，不用于身份校验）
keytool -genkeypair -keystore build/ks.jks -storepass nosilentrebooot -keypass nosilentrebooot \
  -alias key0 -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=NoSilentReboot" >/dev/null 2>&1
"$BT/apksigner" sign --ks build/ks.jks --ks-pass pass:nosilentrebooot --key-pass pass:nosilentrebooot \
  --out dist/NoSilentReboot-1.0.apk build/aligned.apk
"$BT/apksigner" verify --print-certs dist/NoSilentReboot-1.0.apk | head -3

echo "OK: dist/NoSilentReboot-1.0.apk ($(stat -c%s dist/NoSilentReboot-1.0.apk) bytes)"
