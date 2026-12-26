#!/bin/bash
# FnTV Lite 构建脚本（无 Gradle，aapt2 + javac + R8 + apksigner）
# 用法: ./build.sh        产物: build/fntv-lite.apk
# 依赖: JDK 17（JAVA_HOME 或 PATH 里的 java/javac/keytool）、Android SDK：
#       platforms/android-34、build-tools/34.0.0、cmdline-tools/latest/lib/r8.jar
set -e
umask 077
HERE=$(cd "$(dirname "$0")" && pwd)
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
# 不指定就自动挑 SDK 里最新的 build-tools / platform / r8
BT="${BUILD_TOOLS:-$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)}"
AJ="${ANDROID_JAR:-$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1)}"
if [ -z "$R8_JAR" ]; then
    R8JAR=$(ls "$SDK"/cmdline-tools/*/lib/r8.jar 2>/dev/null | head -1)
    [ -f "$R8JAR" ] || R8JAR=$(ls "$SDK"/build-tools/*/lib/d8.jar 2>/dev/null | sort -V | tail -1)
else
    R8JAR="$R8_JAR"
fi
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
KEYTOOL="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"

[ -x "$BT/aapt2" ] || { echo "找不到 build-tools: $BT（可用 BUILD_TOOLS=... 指定）"; exit 1; }
[ -f "$AJ" ] || { echo "找不到 android.jar: $AJ（可用 ANDROID_JAR=... 指定）"; exit 1; }
[ -f "$R8JAR" ] || { echo "找不到 r8.jar: $R8JAR（可用 R8_JAR=... 指定）"; exit 1; }

# 签名：首次构建自动生成 keystore/（不进 git；换机器要沿用同一个，否则无法覆盖安装升级）
KEY="${KEYSTORE:-$HERE/keystore/release.jks}"
PASS_FILE="$HERE/keystore/pass.txt"
if [ ! -f "$KEY" ]; then
    echo "首次构建：生成签名密钥 $KEY"
    mkdir -p "$(dirname "$KEY")"
    PASS=$(head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \n')
    echo "$PASS" > "$PASS_FILE"; chmod 600 "$PASS_FILE"
    "$KEYTOOL" -genkeypair -keystore "$KEY" -alias release -keyalg RSA -keysize 2048 \
        -validity 10000 -storepass "$PASS" -keypass "$PASS" -dname "CN=fntv-lite" >/dev/null 2>&1
    chmod 600 "$KEY"
fi
PASS=$(cat "$PASS_FILE")

cd "$HERE"
rm -rf build && mkdir -p build/classes build/dex

"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$AJ" --manifest AndroidManifest.xml \
    --min-sdk-version 18 --target-sdk-version 18 build/res.zip
if ! "$JAVAC" -nowarn -source 8 -target 8 -bootclasspath "$AJ" -d build/classes \
    $(find src -name '*.java') > build/javac.log 2>&1; then
    grep -v 'bootstrap class path' build/javac.log
    echo "JAVAC FAILED"
    exit 1
fi
"$JAVA" -cp "$R8JAR" com.android.tools.r8.R8 --debug --min-api 18 --lib "$AJ" \
    --pg-conf "$HERE/proguard.cfg" --pg-map-output build/mapping.txt \
    --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
FNKSPASS="$PASS" "$BT/apksigner" sign --ks "$KEY" --ks-pass "env:FNKSPASS" --key-pass "env:FNKSPASS" \
    --out build/fntv-lite.apk build/aligned.apk
"$BT/apksigner" verify build/fntv-lite.apk >/dev/null && echo "OK build/fntv-lite.apk"
ls -l build/fntv-lite.apk
