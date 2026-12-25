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

# --- Crypto lecture videos: server (crypto-videos branch) par rakho ---
# App manifest.json se list uthata hai, isliye naye lecture ke liye naya APK
# nahi chahiye. Branch par 30 lectures pehle se hon to generation skip.
if [ -n "${GITHUB_ACTIONS:-}" ]; then
  # Crypto video ka kaam fail ho jaye to bhi APK publish rukna nahi chahiye
  # (crash-fix APK user tak pahunchna sabse zaroori hai).
  set +e
  EXISTING=$(git ls-remote origin refs/heads/crypto-videos | wc -l)
  NEED=1
  if [ "$EXISTING" -gt 0 ]; then
    if curl -sf "https://raw.githubusercontent.com/jackwatson7070-pixel/jpu-student-app/crypto-videos/manifest.json" -o /tmp/old-manifest.json; then
      COUNT=$(python3 -c "import json;print(len(json.load(open('/tmp/old-manifest.json'))['chapters']))" 2>/dev/null || echo 0)
      MVER=$(python3 -c "import json;print(json.load(open('/tmp/old-manifest.json')).get('v',1))" 2>/dev/null || echo 1)
      echo "crypto-videos branch par $COUNT lectures pehle se hain (manifest v$MVER)"
      if [ "$COUNT" -ge 30 ] && [ "$MVER" -ge 4 ]; then NEED=0; fi
      if [ "$COUNT" -ge 1 ] && [ "$MVER" -lt 3 ]; then
        # Purane videos 2fps + full-range yuvj420p the — Redmi par black
        # screen, audio chalta tha (manifest v2 me video fix hua). Audio
        # ab bhi 22050Hz mono tha, Botany ka 48000Hz stereo hai — kuch
        # phone decoder is par atak/crash karte hain. Dono ko Botany
        # jaisa format karke server par badal do (manifest v3).
        echo "Purane crypto videos sahi format me re-encode kar raha hu"
        sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg >/dev/null
        git config user.name "github-actions[bot]"
        git config user.email "github-actions[bot]@users.noreply.github.com"
        git fetch origin crypto-videos --depth=1
        # Alag worktree: main checkout me build ki badli files hain,
        # wahi checkout karne se git ruk jata hai.
        rm -rf /tmp/cv && git worktree add -f --detach /tmp/cv FETCH_HEAD
        cd /tmp/cv
        export MVER
        ls crypto-*.mp4 | xargs -P 4 -I{} sh -c '
          if [ "$MVER" -lt 2 ]; then VOPTS="-vf fps=10,scale=in_range=pc:out_range=tv,format=yuv420p -c:v libx264 -profile:v high -level 3.1 -preset veryfast -crf 28 -g 50"; else VOPTS="-c:v copy"; fi
          ffmpeg -y -v error -i "{}" $VOPTS \
            -c:a aac -b:a 64k -ac 2 -ar 48000 \
            -movflags +faststart "/tmp/fixed-{}" && mv "/tmp/fixed-{}" "{}" \
          && echo "re-encoded {}"'
        python3 -c "import json;d=json.load(open('manifest.json'));d['v']=3;json.dump(d,open('manifest.json','w'),ensure_ascii=False,indent=1)"
        git add crypto-*.mp4 manifest.json
        git commit -q -m "Crypto videos re-encode v3: Botany format video + 48kHz stereo audio (crash fix)"
        git push -f origin HEAD:crypto-videos
        cd - >/dev/null
        echo "Re-encoded videos server par upload ho gaye"
        if [ "$COUNT" -ge 30 ]; then NEED=0; fi
      fi
    fi
  fi
  # Manifest v4: crypto videos raw.githubusercontent branch file se phone par
  # kaali screen par atke rahe (Botany Release assets se chalta hai). Videos
  # ko GitHub Release (crypto-videos-v1) par le jao, manifest URL badlo.
  if [ "$NEED" = "1" ] && [ "${COUNT:-0}" -ge 30 ] && [ "${MVER:-0}" -lt 4 ]; then
    echo "Crypto videos ko Release hosting par le ja raha hu (manifest v4)"
    git config user.name "github-actions[bot]"
    git config user.email "github-actions[bot]@users.noreply.github.com"
    git fetch origin crypto-videos --depth=1
    rm -rf /tmp/cv4 && git worktree add -f --detach /tmp/cv4 FETCH_HEAD
    # Checkout wala token nikalo (echo kabhi mat karo)
    GH_TOKEN=$(git config --get http.https://github.com/.extraheader | sed 's/.*basic //' | base64 -d 2>/dev/null | cut -d: -f2-)
    export GH_TOKEN
    if python3 tools/publish_crypto_release.py /tmp/cv4; then
      cd /tmp/cv4
      git add manifest.json
      git commit -q -m "Crypto manifest v4: video URL GitHub Release par (Botany jaisi hosting, black screen fix)"
      git push -f origin HEAD:crypto-videos
      cd - >/dev/null
      echo "Manifest v4 server par upload ho gaya"
      NEED=0
    else
      echo "Release publish fail hua, agli build me dobara koshish hogi"
      NEED=0
    fi
    unset GH_TOKEN
  fi
  if [ "$NEED" = "1" ]; then
    COUNT=${COUNT:-0}
    if [ "$COUNT" -lt 4 ]; then CHAPTERS="1 2 3 4"; else CHAPTERS=$(seq 5 30); fi
    echo "Crypto lecture videos bana raha hu: $CHAPTERS (server par pehle se $COUNT)"
    sudo apt-get update -qq && sudo apt-get install -y -qq fonts-noto-core ffmpeg >/dev/null
    pip install -q gTTS Pillow piper-tts
    python3 -m piper.download_voices hi_IN-pratham-medium
    CRYPTO_TTS=piper PIPER_MODEL="$PWD/hi_IN-pratham-medium.onnx" OLD_MANIFEST=/tmp/old-manifest.json CRYPTO_VIDEO_OUT="$PWD/crypto-videos-out" python3 tools/crypto_video_gen.py $CHAPTERS
    ls -lh crypto-videos-out/*.mp4 | head -35
    git config user.name "github-actions[bot]"
    git config user.email "github-actions[bot]@users.noreply.github.com"
    git checkout --orphan crypto-videos-publish
    git rm -r --cached . >/dev/null 2>&1 || true
    if [ "$EXISTING" -gt 0 ]; then
      git fetch origin crypto-videos --depth=1 || true
      git checkout FETCH_HEAD -- crypto-*.mp4 2>/dev/null || true
    fi
    cp crypto-videos-out/crypto-*.mp4 crypto-videos-out/manifest.json crypto-videos-out/durations.json .
    git add crypto-*.mp4 manifest.json durations.json
    git commit -q -m "Crypto lecture videos (30) + manifest"
    git push -f origin HEAD:crypto-videos
    echo "Crypto videos server branch par upload ho gaye"
  fi
fi
