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
  sed -i "s|https://jpu-student-app.onrender.com|$APP_URL|" android/app/src/main/java/com/jpustudent/app/MainActivity.java
fi
"$BT/aapt2" compile --dir android/app/src/main/res -o build/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$PLATFORM/android.jar" \
  --manifest android/app/src/main/AndroidManifest.xml \
  --java build/gen --min-sdk-version 24 --target-sdk-version 34 \
  --version-code "${VERSION_CODE:-1}" --version-name "${VERSION_NAME:-1.0}" \
  build/res.zip
find android/app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM/android.jar" -d build/classes @build/sources.txt
"$BT/d8" --lib "$PLATFORM/android.jar" --output build $(find build/classes -name '*.class')
cd build && zip -q unsigned.apk classes.dex && cd ..
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
if [ ! -f release.keystore ]; then
  keytool -genkeypair -keystore release.keystore -alias jpu -keyalg RSA -keysize 2048 \
    -validity 10000 -storepass jpustudent -keypass jpustudent \
    -dname "CN=JPU Student, O=Rahul Raj, C=IN" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks release.keystore --ks-pass pass:jpustudent --key-pass pass:jpustudent \
  --out JPU-Student.apk build/aligned.apk
"$BT/apksigner" verify JPU-Student.apk
ls -lh JPU-Student.apk
