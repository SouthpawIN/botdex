#!/usr/bin/env bash
# Build Hermes VA without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
set -euo pipefail
VA="$HOME/.hermes/va"
APP="$VA/app"
JDK=$(ls -d "$VA"/jdk-* | head -1)
BT="$VA/sdk/build-tools/34.0.0"
AJAR="$VA/sdk/platforms/android-34/android.jar"
OUT="$VA/build"
KS="$VA/va.keystore"

export JAVA_HOME="$JDK"
export PATH="$JDK/bin:$PATH"

rm -rf "$OUT" && mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "-- aapt2 compile"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res.zip"

echo "-- aapt2 link"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$AJAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -R "$OUT/res.zip" --java "$OUT/gen" \
  -A "$APP/assets" \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 1 --version-name 0.1 \
  --debug-mode

echo "-- javac"
find "$APP/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
javac -source 17 -target 17 -nowarn -cp "$AJAR" \
  -d "$OUT/classes" @"$OUT/sources.txt" 2>&1 | grep -vE 'bootstrap class path|source value 17 is obsolete|target value 17 is obsolete' || true

echo "-- d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --lib "$AJAR" --min-api 26 --release --output "$OUT/dex" @"$OUT/classes.txt"

echo "-- package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X "$OUT/unsigned.apk" classes.dex)

echo "-- align + sign"
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
# Keystore password: taken from VA_KS_PASS, else a random one kept next to the keystore
# and ignored by git. Never a fixed literal — a shared password protects nothing.
KSPASS="$VA/va.keystore.pass"
if [ -z "${VA_KS_PASS:-}" ]; then
  if [ ! -s "$KSPASS" ]; then ( umask 077; head -c 24 /dev/urandom | base64 | tr -d '/+=' > "$KSPASS" ); fi
  VA_KS_PASS=$(cat "$KSPASS")
fi
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias va -storepass "$VA_KS_PASS" -keypass "$VA_KS_PASS" \
    -dname "CN=Hermes Pet, O=Hermes" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$VA_KS_PASS" --key-pass "pass:$VA_KS_PASS" \
  --out "$VA/HermesVA.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --print-certs "$VA/HermesVA.apk" | head -3
ls -la "$VA/HermesVA.apk"
echo BUILD_DONE
