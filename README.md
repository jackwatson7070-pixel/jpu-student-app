# JPU Student — Course + Mere Documents

Rahul ka apna app: JPU B.Sc. course (Botany MJC-1 30 lectures + Physics MIC-1 11 lectures)
aur document wallet (Semester 1–8 + Personal Details), ek hi app me.

## Hissay
- `server.mjs` — Node server (koi dependency nahi): web UI + document API + photo pehchan
- `public/index.html` — app UI (Home / Course / Documents)
- `public/course.json` — 41 lectures, video/notes GitHub release `jpu-course-app/videos-v1` se stream
- `android/` — native WebView shell, logo ke saath
- `build-apk.sh` — bina Gradle APK build (aapt2 + javac + d8)
- `.github/workflows/build-apk.yml` — push par APK build + `apk-latest` release
- `render.yaml` — Render blueprint (free plan, Singapore)

## Photo pehchan
- Default: Pollinations free vision (koi key nahi). Rate limit aa sakti hai.
- Behtar: Render env me `GEMINI_API_KEY` daalo (aistudio.google.com se free key,
  sirf Render dashboard me paste karo, chat me kabhi nahi).

## Suraksha / data
- `APP_ACCESS_KEY` Render blueprint khud bana dega. App pehli baar key maangega —
  Render dashboard → jpu-student-app → Environment se dekh kar daalo.
- Documents server par save hote hain. **Render free plan par disk temporary hai** —
  server restart/redeploy par documents mit sakte hain. Isiliye important document
  ka Download karke phone me bhi rakho. Pakka storage ke liye baad me
  Cloudflare R2 / Supabase jodna hoga.
- Payment/captcha hamesha user khud official site par karega. PIN kabhi nahi.

## Deploy
1. Render → New → Blueprint → ye repo chuno → Apply.
2. Server URL `https://jpu-student-app.onrender.com` se alag mile to
   `MainActivity.java` me `APP_URL` badlo (ya workflow me APP_URL env do), phir APK dobara banao.
3. APK: GitHub Actions `Build JPU Student APK` → release `apk-latest` → `JPU-Student.apk`.
