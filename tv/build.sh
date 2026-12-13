#!/usr/bin/env bash
# 电视 SSH 手工构建（不依赖 Gradle）：aapt2 + javac + d8 + zipalign + apksigner
# 产物：dist/TVSSH_v1.8.4_arm32-Android12.apk
# 纯 Java、无 native 库，arm32(armeabi-v7a)/arm64/x86 电视通吃。
set -euo pipefail
cd "$(dirname "$0")"

# 工具链：优先用环境变量，否则用本机 ~/workspace/android-toolchain
if [ -z "${JAVA_HOME:-}" ] && [ -d "$HOME/workspace/android-toolchain/jdk-21.0.13.1+2" ]; then
  export JAVA_HOME="$HOME/workspace/android-toolchain/jdk-21.0.13.1+2"
fi
if [ -z "${ANDROID_HOME:-}" ] && [ -d "$HOME/workspace/android-toolchain/sdk" ]; then
  export ANDROID_HOME="$HOME/workspace/android-toolchain/sdk"
fi
: "${JAVA_HOME:?需要 JAVA_HOME（JDK 17+）}"
: "${ANDROID_HOME:?需要 ANDROID_HOME（Android SDK）}"
export PATH="$JAVA_HOME/bin:$PATH"
unset JAVA_TOOL_OPTIONS || true

PLATFORM="$(ls -d "$ANDROID_HOME"/platforms/android-* | sort -V | tail -1)"
BUILD_TOOLS="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
ANDROID_JAR="$PLATFORM/android.jar"
echo "JDK: $JAVA_HOME"
echo "平台: $PLATFORM"
echo "build-tools: $BUILD_TOOLS"

rm -rf build dist
mkdir -p build/gen build/classes build/dex dist

echo "[1/6] aapt2 编译资源"
"$BUILD_TOOLS/aapt2" compile --dir app/src/main/res -o build/res.zip

echo "[2/6] aapt2 链接 APK 骨架"
"$BUILD_TOOLS/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --java build/gen \
  -A app/src/main/assets \
  -o build/app-unsigned.apk \
  build/res.zip

echo "[3/6] javac 编译源码（Java 8 字节码，兼容 Android 12）"
find app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 \
  -bootclasspath "$ANDROID_JAR" \
  -classpath libs/jsch.jar:libs/zxing-core.jar \
  -d build/classes @build/sources.txt

echo "[4/6] d8 转 dex（min-api 26）"
(cd build/classes && jar cf ../classes.jar .)
"$BUILD_TOOLS/d8" --release --min-api 26 \
  --lib "$ANDROID_JAR" \
  --output build/dex \
  build/classes.jar libs/jsch.jar libs/zxing-core.jar

echo "[5/6] 打包 dex + zipalign"
python3 - <<'PY'
import zipfile, shutil
shutil.copy("build/app-unsigned.apk", "build/app-with-dex.apk")
with zipfile.ZipFile("build/app-with-dex.apk", "a", zipfile.ZIP_DEFLATED) as z:
    z.write("build/dex/classes.dex", "classes.dex")
PY
"$BUILD_TOOLS/zipalign" -p -f 4 build/app-with-dex.apk build/app-aligned.apk

echo "[6/6] 签名（release 自签名，首次自动生成 keystore）"
KEYSTORE="tvssh-release.keystore"
KS_PASS="${KS_PASS:-change-me}"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias tvssh -keyalg RSA -keysize 2048 -validity 10950 \
    -dname "CN=TV SSH, OU=OpenSource, O=TVSSH, C=CN" >/dev/null
  echo "已生成签名 keystore: $KEYSTORE（请妥善保管，更新安装需要同一签名）"
fi
OUT="dist/TVSSH_v1.8.4_arm32-Android12.apk"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$OUT" build/app-aligned.apk

echo
echo "构建完成: $OUT"
"$BUILD_TOOLS/apksigner" verify --print-certs "$OUT" | head -5
"$BUILD_TOOLS/aapt" dump badging "$OUT" | head -8
ls -lh "$OUT"
