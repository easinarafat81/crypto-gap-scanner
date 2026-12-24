#!/usr/bin/env bash
# Crypto Gap Scanner native Kotlin build (manual: kotlinc -> d8 -> aapt2 ->
# zip resources.arsc STORED -> zipalign -p -> apksigner v2+v3)
set -euo pipefail
PROJ="$HOME/workspace/crypto-arbitrage-scanner/android"
TOOLS="$HOME/workspace/tools"
export JAVA_HOME="$TOOLS/jdk-17.0.21.1+2"
export PATH="$JAVA_HOME/bin:$PATH"
JAVA="$JAVA_HOME/bin/java"
BT="$TOOLS/android-sdk/build-tools/36.0.0"
ANDROID_JAR="$TOOLS/android-sdk/platforms/android-36/android.jar"
KOTLIN_DIR="$TOOLS/kotlin"
KEYSTORE="$PROJ/hidden_files/crypto-scanner.keystore"
export KS_PASS="$(cat "$PROJ/hidden_files/keystore-password.txt")"
OUT_APK="$HOME/workspace/crypto-arbitrage-scanner/crypto-gap-scanner-v1.0.2.apk"
BUILD="$PROJ/build"

rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex" "$BUILD/res"

echo "== 1. kotlinc =="
"$JAVA" -Xmx2g -cp "$KOTLIN_DIR/kotlin-compiler-embeddable.jar:$KOTLIN_DIR/kotlin-stdlib.jar:$KOTLIN_DIR/coroutines.jar:$KOTLIN_DIR/annotations.jar:$KOTLIN_DIR/trove4j.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -no-reflect -jvm-target 1.8 \
  -cp "$ANDROID_JAR:$KOTLIN_DIR/kotlin-stdlib.jar" \
  -d "$BUILD/classes" \
  "$PROJ"/app/src/main/java/com/easin/cryptoscanner/*.kt

echo "== 2. d8 =="
cd "$BUILD/classes" && jar cf "$BUILD/app.jar" . && cd "$PROJ"
"$BT/d8" --release --min-api 24 --lib "$ANDROID_JAR" \
  --output "$BUILD/dex" "$BUILD/app.jar" "$KOTLIN_DIR/kotlin-stdlib.jar"

echo "== 3. aapt2 =="
"$BT/aapt2" compile --dir "$PROJ/app/src/main/res" -o "$BUILD/res/res.zip"
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$PROJ/app/src/main/AndroidManifest.xml" \
  -0 arsc \
  --min-sdk-version 24 --target-sdk-version 36 \
  --version-code 3 --version-name 1.0.2 \
  -o "$BUILD/resources.apk" \
  "$BUILD/res/res.zip"

echo "== 4. package (resources.arsc STORED) =="
python3 - "$BUILD" <<'PYEOF'
import sys, zipfile, pathlib
build = pathlib.Path(sys.argv[1])
src = zipfile.ZipFile(build / "resources.apk")
out = zipfile.ZipFile(build / "unsigned.apk", "w")
for name in src.namelist():
    if name == "resources.arsc":
        out.writestr(zipfile.ZipInfo(name), src.read(name), compress_type=zipfile.ZIP_STORED)
for name in src.namelist():
    if name == "resources.arsc":
        continue
    out.writestr(name, src.read(name), compress_type=zipfile.ZIP_DEFLATED)
for dex in sorted((build / "dex").glob("*.dex")):
    out.writestr(dex.name, dex.read_bytes(), compress_type=zipfile.ZIP_DEFLATED)
out.close()
print("unsigned.apk written")
PYEOF

echo "== 5. zipalign =="
"$BT/zipalign" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
"$BT/zipalign" -c -p 4 "$BUILD/aligned.apk" && echo "zipalign OK"

echo "== 6. apksigner v2+v3 =="
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-key-alias cryptoscanner \
  --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT_APK" "$BUILD/aligned.apk"

echo "== 7. verify =="
"$BT/apksigner" verify --verbose "$OUT_APK" | grep -E "v2 scheme|v3 scheme|Number of signers"
"$BT/zipalign" -c -p 4 "$OUT_APK" && echo "zipalign APK OK"
unzip -v "$OUT_APK" resources.arsc | grep -E "Stored|resources.arsc"
"$BT/aapt2" dump badging "$OUT_APK" | head -5
"$BT/aapt2" dump permissions "$OUT_APK" || true

echo "== done =="
ls -lh "$OUT_APK"
sha256sum "$OUT_APK"
