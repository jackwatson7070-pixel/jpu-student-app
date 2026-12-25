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
  server restart/redeploy par server ke documents mit jate hain (yahi "baar baar
  fail/gayab" ki asal wajah thi). **Pakka ilaaj (bina paise, bina naya account):**
  har document phone ke IndexedDB me bhi backup hota hai, profile + form-flow
  localStorage me. App khulne par server par jo document gayab ho, wo phone se
  khud wapas upload ho jata hai (`clientId` se duplicate nahi banta). Dhyaan:
  app uninstall / app-data clear karne par phone backup bhi jayega, isliye bahut
  important document ka Download karke gallery/files me bhi rakhna achha hai.
  Aage kai students aayein to Cloudflare R2 / Supabase free storage jodna hoga.
- Payment/captcha hamesha user khud official site par karega. PIN kabhi nahi.

## Form flow (save → paisa → confirm → submit → document → print)
- User form khud nahi bharega. App/server website check karega, backend me
  details bhar kar **SAVE (draft)** karega, phir user ko paisa dalne ko kahega.
- Paisa: exam fee + fee ka 30% service charge. Fee notice ke hisaab se ₹600,
  to kul ₹780 (₹600 + ₹180). Fee badle to `POST /api/form-flow/fee` se asli
  fee bharo (ya Render env `EXAM_FEE`), 30% khud jud jayega.
- Scanner: asal QR photo user/admin `POST /api/scanner` se upload karega.
  QR na ho to screen par "Scanner jald lagega" dikhega — jhootha QR/UPI id kabhi nahi.
- User "Maine paisa daal diya" (+ screenshot) dabayega → status
  `payment_submitted` ("confirm ho raha hai"). Company PIN se confirm kare
  (`/api/form-flow/confirm-payment`) tabhi aage badhega.
- **Backend Chrome automation design:** company backend me Chrome khulega,
  saved details pehle se bhari jayengi, form save/draft hoga; paisa confirm
  hone par company ki taraf se payment + submit hoga. Asli JPU site
  (jpv.bihar-ums.com) par **login OTP/captcha user ka hi lagega** — wahan
  automation rukega aur user ko popup jayega. OTP/captcha bypass nahi hoga,
  PIN/OTP kabhi store nahi hoga.
- Submit ke baad receipt/acknowledgement usi **semester folder** me add hogi.
- Phir print poochha jayega: haan to din, print college ke paas wali shop par.
  Shop abhi placeholder hai — `POST /api/shops` (PIN) se baad me add hogi.
- Fail pata chalte hi beech screen me formal popup (Yes/No): Yes = reminder
  server me save (`POST /api/reminder-consent`), No = save nahi. Reminder
  baar-baar app me nahi dikhaya jata; sirf kaam ka link aane par popup aata
  hai — "Form main bhar dun ya aap bharenge?" "Aap bhar dijiye" par payment
  screen (fee + 30%) khulti hai.
- Backend check: server EVERY 2 HOURS JPU website ke saare link check karta
  hai (exam form, registration, semester se juda kaam). Check ke time app me
  bilkul nahi dikhaye jate — ye backend ka kaam hai. Keep-alive ping
  `/api/watch/ping` par aata hai taaki soya server check miss na kare.

## Deploy
1. Render → New → Blueprint → ye repo chuno → Apply.
2. Server URL `https://jpu-student-app.onrender.com` se alag mile to
   `MainActivity.java` me `APP_URL` badlo (ya workflow me APP_URL env do), phir APK dobara banao.
3. APK: GitHub Actions `Build JPU Student APK` → release `apk-latest` → `JPU-Student.apk`.

## Document photo fix (2026-12-21)
- **Auto-crop:** photo aate hi document ke chaar kone pehchankar sirf document
  wala hissa cut + perspective seedha hota hai (Otsu + sabse bada chamkila
  hissa). Crop pakka na ho to asal photo waisa hi rehta hai, screen par sach
  bataya jata hai — photo kabhi gayab nahi hota.
- **Camera Document mode:** EXTRA_OUTPUT Uri ki permission ClipData + har
  camera package ko grant karke di jati hai (pehle sirf flag tha, isliye
  Document mode me camera photo likh hi nahi pata tha). Photo save karke
  RESULT_CANCELED bhejne wale camera ka photo bhi le liya jata hai.
- **Theory/Practical fail:** marksheet column-by-column padhi jati hai,
  `failPapers` me subject + component (Theory/Practical/Both/Unknown) +
  number/grade aata hai. Confirm screen par har fail subject ke saath
  Theory/Practical/Dono radio dikhta hai; tick pehle se kabhi nahi laga
  hota — user confirm kare tabhi reminder save hota hai. Wahi subject ki
  purani galat entry (jaise Physics Practical) sahi entry (Physics Theory)
  aane par hat jati hai, phone backup se wapas nahi aati.
