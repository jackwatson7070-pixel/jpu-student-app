#!/usr/bin/env bash
# Manual APK build (no Gradle): aapt2 + javac + d8 + zipalign + apksigner
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/android-sdk}}"
BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
PLATFORM=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)
echo "build-tools=$BT platform=$PLATFORM"
rm -rf build && mkdir -p build/classes build/gen
# Optional: override server URL at build time
if [ -n "${APP_URL:-}" ]; then
  sed -i "s|https://jpu-student-app.onrender.com|$APP_URL|" android/app/src/main/java/com/jpustudent/app/Api.java
fi
mkdir -p android/app/src/main/assets
python3 -c "import json;d=json.load(open('public/course.json'));open('android/app/src/main/assets/course.json','w').write(json.dumps(d,separators=(',',':'),ensure_ascii=False))" 2>/dev/null || cp public/course.json android/app/src/main/assets/course.json
cp public/crypto.json android/app/src/main/assets/crypto.json
"$BT/aapt2" compile --dir android/app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$PLATFORM/android.jar" \
  --manifest android/app/src/main/AndroidManifest.xml \
  --java build/gen --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "${VERSION_CODE:-1}" --version-name "${VERSION_NAME:-1.0}" \
  -A android/app/src/main/assets \
  build/res.zip
find android/app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -g:none -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM/android.jar" -d build/classes @build/sources.txt
"$BT/d8" --release --min-api 24 --lib "$PLATFORM/android.jar" --output build $(find build/classes -name '*.class')
cd build && zip -q unsigned.apk classes.dex && cd ..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
# Stable signing key: encrypted keystore repo me hai (android/release.keystore.enc,
# openssl aes-256-cbc + pbkdf2, base64 text me lapeta hua). Decrypt ka password
# GitHub secret ANDROID_KEYSTORE_PASSWORD se aata hai — wahi key har build me
# use hogi, SHA-1 same rahega, update bina uninstall ke lagega.
# NOTE: secret ENCRYPTION password hai; keystore ka apna password jpustudent hai.
KS_PASS="jpustudent"
if [ -n "${CI:-}" ] && [ -z "${ANDROID_KEYSTORE_PASSWORD:-}" ]; then
  # CI me secret na ho to NAYI random key mat banao — SHA-1 badal jayega aur
  # Google native login popup phir fail hoga. Build yahin rok do.
  echo "ERROR: ANDROID_KEYSTORE_PASSWORD secret set nahi hai. Stable signing key ke bina APK nahi banega." >&2
  exit 1
fi
if [ -n "${ANDROID_KEYSTORE_PASSWORD:-}" ] && [ -f android/release.keystore.enc ]; then
  base64 -d android/release.keystore.enc | openssl enc -d -aes-256-cbc -pbkdf2 \
    -pass env:ANDROID_KEYSTORE_PASSWORD -out release.keystore
fi
if [ ! -f release.keystore ]; then
  keytool -genkeypair -keystore release.keystore -alias jpu -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass jpustudent -keypass jpustudent \
    -dname "CN=JPU Student, O=Rahul Raj, C=IN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks release.keystore --ks-pass pass:$KS_PASS --key-pass pass:$KS_PASS \
  --out JPU-Student.apk build/aligned.apk
"$BT/apksigner" verify --print-certs JPU-Student.apk | grep -i "SHA-1" || true
ls -lh JPU-Student.apk
