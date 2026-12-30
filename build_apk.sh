#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="/home/antigravity/AlpRcKontrol"
SDK_DIR="/opt/android-sdk"
BUILD_TOOLS="$SDK_DIR/build-tools/35.0.0"
ANDROID_JAR="$SDK_DIR/platforms/android-34/android.jar"

OUT_DIR="$PROJECT_DIR/build_direct"
GEN_DIR="$OUT_DIR/gen"
OBJ_DIR="$OUT_DIR/obj"
DEX_DIR="$OUT_DIR/dex"
RES_ZIP="$OUT_DIR/res.zip"
UNALIGNED_APK="$OUT_DIR/app-unaligned.apk"
ALIGNED_APK="$OUT_DIR/app-aligned.apk"
FINAL_APK="$PROJECT_DIR/Alp-RC-kontrol.apk"
KEYSTORE="$PROJECT_DIR/debug.keystore"

rm -rf "$OUT_DIR"
mkdir -p "$GEN_DIR" "$OBJ_DIR" "$DEX_DIR"

# Prepare manifest with package="com.ramazan.wificar" for aapt2
MANIFEST_BUILD="$OUT_DIR/AndroidManifest.xml"
python3 - "$PROJECT_DIR/app/src/main/AndroidManifest.xml" "$MANIFEST_BUILD" <<'PY'
import sys
src, dst = sys.argv[1], sys.argv[2]
with open(src, "r", encoding="utf-8") as f:
    text = f.read()
if 'package="' not in text:
    text = text.replace(
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.ramazan.wificar" android:versionCode="5" android:versionName="1.2.0">'
    )
with open(dst, "w", encoding="utf-8") as f:
    f.write(text)
PY

echo "[1/6] Compiling resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/app/src/main/res" -o "$RES_ZIP"

echo "[2/6] Linking resources with aapt2..."
"$BUILD_TOOLS/aapt2" link \
    -I "$ANDROID_JAR" \
    --manifest "$MANIFEST_BUILD" \
    --min-sdk-version 21 \
    --target-sdk-version 34 \
    --version-code 5 \
    --version-name "1.2.0" \
    --java "$GEN_DIR" \
    -o "$UNALIGNED_APK" \
    "$RES_ZIP"

echo "[3/6] Compiling Java sources..."
JAVA_FILES=$(find "$PROJECT_DIR/app/src/main/java" "$GEN_DIR" -name "*.java")
javac -source 11 -target 11 -encoding UTF-8 \
    -classpath "$ANDROID_JAR" \
    -d "$OBJ_DIR" \
    $JAVA_FILES

echo "[4/6] Converting bytecode to DEX with d8..."
CLASS_FILES=$(find "$OBJ_DIR" -name "*.class")
"$BUILD_TOOLS/d8" \
    --min-api 21 \
    --lib "$ANDROID_JAR" \
    --output "$DEX_DIR" \
    $CLASS_FILES

echo "[5/6] Packaging DEX and native libraries into APK..."
python3 - "$UNALIGNED_APK" "$DEX_DIR/classes.dex" "$PROJECT_DIR/app/src/main/jniLibs" <<'PY'
import os, sys, zipfile

apk_path, dex_path, jni_dir = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk_path, "a") as zf:
    zf.write(dex_path, "classes.dex", compress_type=zipfile.ZIP_DEFLATED)
    if os.path.isdir(jni_dir):
        for root, _, files in os.walk(jni_dir):
            for fn in files:
                if fn.endswith(".so"):
                    full = os.path.join(root, fn)
                    rel = os.path.relpath(full, jni_dir).replace(os.sep, "/")
                    arc = f"lib/{rel}"
                    print(f"  + Adding native library: {arc}")
                    # Store uncompressed with 4096-byte alignment handled by zipalign -p 4
                    zf.write(full, arc, compress_type=zipfile.ZIP_STORED)
PY

echo "[6/6] Aligning and signing APK..."
"$BUILD_TOOLS/zipalign" -f -p 4 "$UNALIGNED_APK" "$ALIGNED_APK"

if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -storepass android \
        -alias androiddebugkey \
        -keypass android \
        -keyalg RSA \
        -keysize 2048 \
        -validity 10000 \
        -dname "CN=Alp RC kontrol,O=Android,C=TR" >/dev/null 2>&1
fi

"$BUILD_TOOLS/apksigner" sign \
    --ks "$KEYSTORE" \
    --ks-pass pass:android \
    --key-pass pass:android \
    --ks-key-alias androiddebugkey \
    --out "$FINAL_APK" \
    "$ALIGNED_APK"

"$BUILD_TOOLS/apksigner" verify --verbose "$FINAL_APK"
ls -lh "$FINAL_APK"
echo "APK built successfully: $FINAL_APK"
