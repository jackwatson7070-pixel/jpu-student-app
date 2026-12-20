// JPU Student — Course + Mere Documents server (Node stdlib only, no deps)
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';

const ROOT = path.dirname(fileURLToPath(import.meta.url));
const PUB = path.join(ROOT, 'public');
const DATA = process.env.DATA_DIR || path.join(ROOT, 'data');
const FILES = path.join(DATA, 'files');
fs.mkdirSync(FILES, { recursive: true });
const DBF = path.join(DATA, 'db.json');
let db = { documents: [], profile: {}, watch: { checkedAt: null, notices: [], seen: [] } };
try { db = { documents: [], profile: {}, watch: { checkedAt: null, notices: [], seen: [] }, ...JSON.parse(fs.readFileSync(DBF, 'utf8')) }; } catch {}
db.watch = db.watch || { checkedAt: null, notices: [], seen: [] };
db.documents = db.documents || []; db.profile = db.profile || {};
// Form flow: details save -> paisa dalna hai -> company confirm -> payment+submit
// -> receipt semester folder me -> print chahiye?
db.formFlow = db.formFlow || { status: 'not_started' };
db.shops = db.shops || []; // print shops — user baad me add karega
const saveDb = () => fs.writeFileSync(DBF, JSON.stringify(db));
const ACCESS_KEY = (process.env.APP_ACCESS_KEY || '').trim();
const PORT = process.env.PORT || 3000;

const MIME = { '.html':'text/html; charset=utf-8', '.js':'text/javascript', '.css':'text/css',
  '.json':'application/json', '.png':'image/png', '.jpg':'image/jpeg', '.jpeg':'image/jpeg',
  '.pdf':'application/pdf', '.svg':'image/svg+xml', '.ico':'image/x-icon' };

function send(res, code, body, type='application/json') {
  const b = Buffer.isBuffer(body) ? body : Buffer.from(typeof body === 'string' ? body : JSON.stringify(body));
  res.writeHead(code, { 'Content-Type': type, 'Content-Length': b.length, 'Cache-Control':'no-store' });
  res.end(b);
}
function readBody(req, cap = 12 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = []; let n = 0;
    req.on('data', c => { n += c.length; if (n > cap) { reject(new Error('too-large')); req.destroy(); } else chunks.push(c); });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}
const authed = req => !ACCESS_KEY || String(req.headers['x-access-key'] || '').trim() === ACCESS_KEY;

const CLASSIFY_PROMPT = `You are reading a photo of an Indian university student's document (Jai Prakash University, Chapra).
Reply with ONLY a JSON object, no other text:
{"docType":"Admit Card|Marksheet|Registration Slip|Fee Receipt|Exam Form|Payment Slip|Aadhaar Card|PAN Card|Voter ID|Birth Certificate|Other",
"semester": <1-8 or null>, "session":"e.g. 2025-29 or null", "title":"short title",
"name":null,"rollNumber":null,"registrationNumber":null,"examCentre":null,"dob":null,
"course":"B.Sc/B.A/B.Com or null","college":null,"subjects":["subject names printed on document"],
"result":"PASS/FAIL or null",
"backPapers":["subject names failed/back, empty if none or not a marksheet"],
"confidence":0.0-1.0, "readable":true}
Rules: personal ID cards (Aadhaar/PAN/Voter ID/Birth Certificate) have semester null.
FAIL CHECK (only when docType is Marksheet): read every subject row and its result/grade.
Put a subject in backPapers ONLY if the marksheet clearly prints F / FAIL / BACK / promoted-with-back
against that subject. If result is FAIL but the failed subject names are not clearly readable,
leave backPapers empty and set confidence low — never guess a subject name.
For every document that is NOT a marksheet: backPapers must be [] and result must be null.
Never invent values you cannot read; use null. If image is too blurry to read reliably set readable=false and confidence low.`;

// Pehchan result ko surakshit karo: fail check sirf marksheet par, jhootha fail kabhi nahi
function sanitizeClassify(meta) {
  const m = (meta && typeof meta === 'object') ? { ...meta } : {};
  const types = ['Admit Card','Marksheet','Registration Slip','Fee Receipt','Exam Form','Payment Slip','Aadhaar Card','PAN Card','Voter ID','Birth Certificate','Other'];
  if (!types.includes(m.docType)) m.docType = 'Other';
  m.semester = (Number.isInteger(+m.semester) && +m.semester >= 1 && +m.semester <= 8) ? +m.semester : null;
  m.subjects = Array.isArray(m.subjects) ? m.subjects.filter(x => typeof x === 'string' && x.trim()).map(x => x.trim()).slice(0, 20) : [];
  m.confidence = Math.max(0, Math.min(1, +m.confidence || 0));
  m.readable = m.readable !== false;
  if (m.docType !== 'Marksheet') { m.backPapers = []; m.result = null; }
  else {
    m.result = /^(PASS|FAIL)$/i.test(String(m.result || '')) ? String(m.result).toUpperCase() : null;
    const seen = new Set();
    m.backPapers = (Array.isArray(m.backPapers) ? m.backPapers : [])
      .filter(x => typeof x === 'string' && x.trim())
      .map(x => x.trim())
      .filter(x => { const k = x.toLowerCase(); if (seen.has(k)) return false; seen.add(k); return true; })
      .slice(0, 10);
    if (m.result === 'PASS') m.backPapers = [];
  }
  return m;
}

async function classify(imageDataUrl) {
  // Preferred: Gemini free tier if user added a key in Render env
  const geminiKey = (process.env.GEMINI_API_KEY || '').trim();
  let geminiErr = '';
  if (geminiKey) {
    const m = imageDataUrl.match(/^data:(image\/\w+);base64,(.+)$/s);
    if (m) {
      try {
        const r = await fetch('https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', 'x-goog-api-key': geminiKey },
          signal: AbortSignal.timeout(30000),
          body: JSON.stringify({ contents: [{ parts: [{ text: CLASSIFY_PROMPT },
            { inline_data: { mime_type: m[1], data: m[2] } }] }],
            generationConfig: { responseMimeType: 'application/json' } })
        });
        if (r.ok) {
          const j = await r.json();
          const t = j.candidates?.[0]?.content?.parts?.[0]?.text || '';
          return sanitizeClassify(JSON.parse(t.replace(/```json|```/g, '').trim()));
        }
        const body = await r.text().catch(() => '');
        console.error('Gemini classify failed', r.status, body.slice(0, 300));
        geminiErr = r.status === 429 ? 'Gemini ki aaj ki free limit khatam ho gayi hai — kal phir try karo'
          : (r.status === 400 || r.status === 401 || r.status === 403)
            ? 'Gemini key sahi nahi lag rahi — Render me GEMINI_API_KEY dobara paste karo (aage-peeche space na ho)'
            : 'Gemini se jawab nahi aaya (error ' + r.status + ') — thodi der baad try karo';
      } catch (e) {
        console.error('Gemini classify error', String(e.message || e));
        geminiErr = 'Gemini tak pahunch nahi hua — internet/server ki dikkat, thodi der baad try karo';
      }
    }
  } else {
    geminiErr = 'Gemini key server me nahi mili — Render me GEMINI_API_KEY daalo';
  }
  // Free routes (best-effort; shared-IP quotas can exhaust — Gemini key above is the reliable path)
  const attempts = [
    { url: 'https://api.llm7.io/v1/chat/completions', model: process.env.LLM7_MODEL || 'default',
      key: process.env.LLM7_API_KEY || 'unused' },
    { url: 'https://text.pollinations.ai/openai', model: 'openai', key: process.env.POLLINATIONS_API_KEY || '' },
  ];
  let lastErr = 'no-route';
  for (const a of attempts) {
    try {
      const r = await fetch(a.url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', ...(a.key ? { Authorization: 'Bearer ' + a.key } : {}) },
        signal: AbortSignal.timeout(25000),
        body: JSON.stringify({ model: a.model, messages: [{ role: 'user', content: [
          { type: 'text', text: CLASSIFY_PROMPT },
          { type: 'image_url', image_url: { url: imageDataUrl } } ] }], max_tokens: 500 })
      });
      if (!r.ok) { lastErr = a.url.split('/')[2] + '-' + r.status; continue; }
      const j = await r.json();
      const t = j.choices?.[0]?.message?.content || '';
      const match = t.match(/\{[\s\S]*\}/);
      if (!match) { lastErr = 'parse'; continue; }
      return sanitizeClassify(JSON.parse(match[0]));
    } catch (e) { lastErr = String(e.message || e); }
  }
  throw new Error(geminiErr || ('Pehchan nahi hui (' + lastErr + ') — kripya saaf photo lekar dobara koshish karen'));
}


// Document se nikli details profile me yaad rakho — agli baar form me khud bharegi
function mergeDetails(src) {
  const prof = db.profile = db.profile || {};
  for (const k of ['name','rollNumber','registrationNumber','dob','college','session','examCentre'])
    if (src[k] && !prof[k]) prof[k] = src[k];
  if (src.course && !prof.course) prof.course = src.course;
  if (Array.isArray(src.subjects) && src.subjects.length && !prof.subjects)
    prof.subjects = src.subjects.join(', ');
  // Back-paper reminder: sirf marksheet se, user ke confirm ke baad save hue document se.
  // Server par sthayi reminder; phone backup (document meta + profile) se deploy ke baad bhi wapas aata hai.
  if (src.docType === 'Marksheet' && Array.isArray(src.backPapers) && src.backPapers.length) {
    prof.backPapers = prof.backPapers || [];
    for (const paper of src.backPapers) {
      const sem = src.semester ?? null;
      const ex = prof.backPapers.find(b => String(b.paper).toLowerCase() === String(paper).toLowerCase()
        && (b.semester ?? null) === sem);
      if (ex) { ex.session = ex.session || src.session || null; ex.status = ex.status || 'waiting'; ex.formNeeded = true; }
      else prof.backPapers.push({ semester: sem, paper, session: src.session || null,
        status: 'waiting', formNeeded: true, createdAt: Date.now(),
        sourceDocId: src.clientId || src.id || null });
    }
  }
  if (src.docType === 'Marksheet' && src.result) prof.lastResult = src.result;
}

// ---- JPU website watch: exam form notice/link khula ya nahi ----
const WATCH_URLS = ['https://www.jpv.ac.in/notification/categories/examination', 'https://www.jpv.ac.in/'];
async function checkJpuWatch() {
  const found = new Map();
  for (const u of WATCH_URLS) {
    try {
      const r = await fetch(u, { headers: { 'User-Agent': 'Mozilla/5.0' }, signal: AbortSignal.timeout(25000) });
      if (!r.ok) continue;
      const html = await r.text();
      for (const m of html.matchAll(/href="(https:\/\/www\.jpv\.ac\.in\/post\/[a-z0-9-]+)"/gi)) {
        const slug = m[1].split('/post/')[1];
        if (/exam|form/.test(slug)) found.set(m[1], slug.replace(/-/g, ' '));
      }
    } catch (e) { console.error('JPU watch fetch failed', u, String(e.message || e)); }
  }
  const notices = [...found].map(([url, title]) => ({ url, title }));
  const seen = new Set(db.watch.seen || []);
  const fresh = notices.filter(n => !seen.has(n.url));
  db.watch = { checkedAt: Date.now(), notices, seen: [...seen, ...fresh.map(n => n.url)],
    newUrls: fresh.map(n => n.url) };
  saveDb();
  return db.watch;
}
// Central check schedule (user ka pakka order): roz 4 baar IST — 12:10 AM, 6:10 AM, 12:10 PM, 6:10 PM
// Har profile ke liye alag check NAHI; ek central check, phir profile matching.
const CHECK_SLOTS_IST = [[0,10],[6,10],[12,10],[18,10]];
function istNow(now = Date.now()) { return new Date(now + 5.5 * 60 * 60 * 1000); } // UTC -> IST wall clock
function slotTimeUtc(istDate, h, m) {
  return Date.UTC(istDate.getUTCFullYear(), istDate.getUTCMonth(), istDate.getUTCDate(), h, m) - 5.5 * 60 * 60 * 1000;
}
function lastSlotDue(now = Date.now()) {
  const ist = istNow(now); let due = null;
  for (const [h, m] of CHECK_SLOTS_IST) { const t = slotTimeUtc(ist, h, m); if (t <= now) due = t; }
  if (due === null) { const y = new Date(ist.getTime() - 86400000); due = slotTimeUtc(y, 18, 10); }
  return due;
}
function nextSlot(now = Date.now()) {
  const ist = istNow(now);
  for (const [h, m] of CHECK_SLOTS_IST) { const t = slotTimeUtc(ist, h, m); if (t > now) return t; }
  const tm = new Date(ist.getTime() + 86400000); return slotTimeUtc(tm, 0, 10);
}
function checkDue() { return !db.watch.checkedAt || db.watch.checkedAt < lastSlotDue(); }
// Automatic schedule: roz 12:10 AM / 6:10 AM / 12:10 PM / 6:10 PM IST par JPU check.
// Server chalte hi due check turant, phir har 30 second me due-slot ki jaanch —
// app band ho tab bhi server par chalta hai (keep-alive ping server ko jagaye rakhta hai).
function runDueCheck() { if (checkDue()) checkJpuWatch().catch(() => {}); }
setInterval(runDueCheck, 30 * 1000);
setTimeout(runDueCheck, 3000);
console.log('[schedule] JPU check slots (IST): 12:10 AM, 6:10 AM, 12:10 PM, 6:10 PM; next:', new Date(nextSlot()).toISOString());


// ---- Profile matching: notice kis student ke kaam ka hai ----
// Design: ek central website check, phir har profile se match, sirf zaroorat wale ko popup.
// Abhi ek profile hai (db.profile); aage kai student hon to db.profiles[] me wahi logic chalega.
function parseNotice(n) {
  const t = (n.title + ' ' + n.url).toLowerCase();
  const semM = t.match(/sem(?:ester)?[- ]?([1-8])/) || t.match(/sem([1-8])/);
  const sessions = [...t.matchAll(/(20\d{2})[-–](\d{2,4})/g)].map(m => m[1] + '-' + m[2].slice(-2));
  return { semester: semM ? +semM[1] : null, sessions,
    isExamForm: /exam[- ]?form|examform/.test(t),
    isBack: /back|promoted|ex[- ]?student/.test(t) };
}
function matchProfile(profile, notice) {
  const info = parseNotice(notice), reasons = [];
  if (!profile || !info.isExamForm) return { matched: false, reasons, info };
  const backs = profile.backPapers || [];
  // Back paper: usi semester ka form khula = bharna padega (session ek saal aage ka ho tab bhi,
  // jaise Sem-1 form 2026-29/2026-30 khule to 2025-29 session ke Sem-1 fail walo ko isi me dena hoga)
  for (const b of backs)
    if (info.semester && b.semester === info.semester)
      reasons.push(`आपका Semester ${b.semester} back-paper form भरना है (${b.paper})`);
  // Regular: apne current semester ka exam form
  if (info.semester && profile.semester === info.semester && !reasons.length)
    reasons.push(`आपके Semester ${info.semester} का exam form आ गया है`);
  // Session match ho to pakka karo, na ho to bhi back wala rule upar se lagta hai
  if (reasons.length && info.sessions.length && profile.session && info.sessions.includes(profile.session))
    reasons.push(`Session ${profile.session} match हुआ है`);
  return { matched: reasons.length > 0, reasons, info };
}
function allProfiles() {
  const list = Array.isArray(db.profiles) ? [...db.profiles] : [];
  if (db.profile && Object.keys(db.profile).length) list.unshift(db.profile);
  return list;
}
// Back-paper reminder ki haalat: notice nahi aaya = 'waiting' (pratiksha me, jhoothi taareekh nahi);
// usi semester ka exam-form notice central check me mil gaya = 'active' (form bharna hai).
function backPaperReminders() {
  const backs = db.profile?.backPapers || [];
  return backs.map(b => {
    const hit = (db.watch.notices || []).find(n => {
      const info = parseNotice(n);
      return info.isExamForm && info.semester && b.semester === info.semester;
    });
    return { semester: b.semester ?? null, paper: b.paper, session: b.session || null,
      status: hit ? 'active' : 'waiting', formNeeded: true,
      noticeTitle: hit ? hit.title : null, noticeUrl: hit ? hit.url : null };
  });
}

// ---- Form flow helpers ----
// Backend Chrome automation design (README me bhi): company backend me Chrome khulega,
// saved details pehle se bhari jayengi, form SAVE/draft hoga, phir user ko paisa dalne
// ko kaha jayega. Paisa confirm hone par company ki taraf se payment + submit hoga.
// Asli JPU site (jpv.bihar-ums.com) par login OTP/captcha user ka hi lagega —
// wahan automation rukega aur user ko popup jayega; OTP/captcha bypass nahi hoga.
const pinOk = pin => ACCESS_KEY ? String(pin || '') === ACCESS_KEY : String(pin || '').length >= 4;
function flowView() {
  const f = db.formFlow || { status: 'not_started' };
  const examFee = f.examFee ?? (process.env.EXAM_FEE ? +process.env.EXAM_FEE : null);
  const serviceCharge = f.serviceCharge ?? (process.env.SERVICE_CHARGE ? +process.env.SERVICE_CHARGE : null);
  return { ...f, examFee, serviceCharge,
    total: (examFee != null && serviceCharge != null) ? examFee + serviceCharge : null,
    shops: db.shops || [], formSite: 'https://jpv.bihar-ums.com/' };
}
function saveUploadedDoc(dataUrl, meta) {
  const m = (dataUrl || '').match(/^data:([\w/+.-]+);base64,(.+)$/s);
  if (!m) return null;
  const ext = m[1] === 'application/pdf' ? '.pdf' : m[1].includes('png') ? '.png' : '.jpg';
  const id = crypto.randomUUID();
  fs.writeFileSync(path.join(FILES, id + ext), Buffer.from(m[2], 'base64'));
  const doc = { id, file: id + ext, mime: m[1], createdAt: Date.now(),
    docType: meta.docType || 'Other', semester: meta.semester ?? null,
    section: meta.semester ? 'semester' : 'personal',
    title: meta.title || meta.docType || 'Document', session: db.profile?.session || null,
    name: db.profile?.name || null, rollNumber: db.profile?.rollNumber || null,
    registrationNumber: db.profile?.registrationNumber || null, examCentre: null,
    backPapers: [], dob: null, course: db.profile?.course || null,
    college: db.profile?.college || null, subjects: [], result: null };
  db.documents.unshift(doc);
  const { file, ...pub } = doc; return pub;
}

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://x');
    const p = url.pathname;

    if (p === '/api/watch/ping') { // bahari free pinger ke liye: slot due ho to check chalao
      if (checkDue()) { try { await checkJpuWatch(); } catch {} }
      return send(res, 200, { ok: true, checkedAt: db.watch.checkedAt, nextCheckAt: nextSlot() });
    }
    if (p === '/api/health') return send(res, 200, { ok: true, app: 'jpu-student', docs: db.documents.length, keyRequired: !!ACCESS_KEY, geminiConfigured: !!(process.env.GEMINI_API_KEY || '').trim(), schedule: { slotsIST: ['12:10 AM', '6:10 AM', '12:10 PM', '6:10 PM'], lastCheckedAt: db.watch.checkedAt, nextCheckAt: nextSlot() } });
    if (p.startsWith('/api/') && !authed(req)) return send(res, 401, { error: 'access-key-required' });

    if (p === '/api/classify' && req.method === 'POST') {
      const { image } = JSON.parse((await readBody(req)).toString());
      if (!image || !image.startsWith('data:image/')) return send(res, 400, { error: 'image-required' });
      try { return send(res, 200, await classify(image)); }
      catch (e) { return send(res, 502, { error: 'classify-failed', detail: String(e.message || e) }); }
    }

    if (p === '/api/documents' && req.method === 'GET')
      return send(res, 200, { documents: db.documents.map(({ file, ...d }) => d) });

    if (p === '/api/documents' && req.method === 'POST') {
      const body = JSON.parse((await readBody(req)).toString());
      // Phone backup se restore: wahi document dobara aaye to duplicate mat banao
      if (body.clientId) { const ex = db.documents.find(d => d.clientId === body.clientId);
        if (ex) { const { file, ...pub } = ex; return send(res, 200, pub); } }
      const m = (body.dataUrl || '').match(/^data:([\w/+.-]+);base64,(.+)$/s);
      if (!m) return send(res, 400, { error: 'file-required' });
      const ext = m[1] === 'application/pdf' ? '.pdf' : m[1].includes('png') ? '.png' : '.jpg';
      const id = crypto.randomUUID();
      fs.writeFileSync(path.join(FILES, id + ext), Buffer.from(m[2], 'base64'));
      const doc = { id, clientId: body.clientId || null, file: id + ext, mime: m[1], createdAt: body.createdAt || Date.now(),
        docType: body.docType || 'Other', semester: body.semester ?? null,
        section: body.section || (body.semester ? 'semester' : 'personal'),
        title: body.title || body.docType || 'Document', session: body.session || null,
        name: body.name || null, rollNumber: body.rollNumber || null,
        registrationNumber: body.registrationNumber || null, examCentre: body.examCentre || null,
        backPapers: (body.docType === 'Marksheet' && Array.isArray(body.backPapers))
          ? [...new Map(body.backPapers.filter(x => typeof x === 'string' && x.trim())
              .map(x => [x.trim().toLowerCase(), x.trim()])).values()].slice(0, 10) : [],
        dob: body.dob || null, course: body.course || null, college: body.college || null,
        subjects: Array.isArray(body.subjects) ? body.subjects : [],
        result: body.docType === 'Marksheet' ? (body.result || null) : null };
      db.documents.unshift(doc); mergeDetails(doc); saveDb();
      const { file, ...pub } = doc; return send(res, 201, pub);
    }

    const docMatch = p.match(/^\/api\/documents\/([\w-]+)(\/file)?$/);
    if (docMatch) {
      const doc = db.documents.find(d => d.id === docMatch[1]);
      if (!doc) return send(res, 404, { error: 'not-found' });
      if (docMatch[2] && req.method === 'GET') {
        const fp = path.join(FILES, doc.file);
        if (!fs.existsSync(fp)) return send(res, 404, { error: 'file-missing' });
        return send(res, 200, fs.readFileSync(fp), doc.mime);
      }
      if (req.method === 'PUT') {
        const body = JSON.parse((await readBody(req)).toString());
        for (const k of ['docType','semester','section','title','session','name','rollNumber','registrationNumber','examCentre','backPapers','clientId','result'])
          if (k in body) doc[k] = body[k];
        if (doc.docType !== 'Marksheet') { doc.backPapers = []; doc.result = null; }
        // Is document se bana purana reminder hata kar taaza haalat se dobara banao
        if (db.profile?.backPapers) {
          const srcIds = [doc.clientId, doc.id].filter(Boolean);
          db.profile.backPapers = db.profile.backPapers.filter(b => !srcIds.includes(b.sourceDocId));
        }
        mergeDetails(doc);
        saveDb(); const { file, ...pub } = doc; return send(res, 200, pub);
      }
      if (req.method === 'DELETE') {
        try { fs.unlinkSync(path.join(FILES, doc.file)); } catch {}
        db.documents = db.documents.filter(d => d.id !== doc.id);
        if (db.profile?.backPapers) {
          const srcIds = [doc.clientId, doc.id].filter(Boolean);
          db.profile.backPapers = db.profile.backPapers.filter(b => !srcIds.includes(b.sourceDocId));
        }
        saveDb();
        return send(res, 200, { ok: true });
      }
    }

    if (p === '/api/profile' && req.method === 'GET') return send(res, 200, db.profile || {});
    if (p === '/api/profile' && req.method === 'PUT') {
      const incoming = JSON.parse((await readBody(req)).toString());
      const oldBacks = db.profile?.backPapers || [];
      db.profile = { ...(db.profile || {}), ...incoming };
      const merged = [...oldBacks];
      for (const b of (Array.isArray(incoming.backPapers) ? incoming.backPapers : []))
        if (b && b.paper && !merged.some(x => String(x.paper).toLowerCase() === String(b.paper).toLowerCase()
            && (x.semester ?? null) === (b.semester ?? null)))
          merged.push({ status: 'waiting', formNeeded: true, ...b });
      if (merged.length) db.profile.backPapers = merged;
      saveDb();
      return send(res, 200, db.profile);
    }
    if (p === '/api/watch' && req.method === 'GET') {
      const stale = checkDue(); // app khulne par bhi: slot nikal gaya aur check nahi hua to turant check
      if (stale || url.searchParams.get('force')) { try { await checkJpuWatch(); } catch {} }
      const newSet = new Set(db.watch.newUrls || []);
      return send(res, 200, { checkedAt: db.watch.checkedAt, nextCheckAt: nextSlot(), slots: '12:10 AM, 6:10 AM, 12:10 PM, 6:10 PM IST',
        notices: (db.watch.notices || []).map(n => {
          const m = matchProfile(db.profile, n);
          return { ...n, isNew: newSet.has(n.url), matched: m.matched, reasons: m.reasons,
            semester: m.info.semester, sessions: m.info.sessions, isExamForm: m.info.isExamForm };
        }),
        backPaperReminders: backPaperReminders(),
        formSite: 'https://jpv.bihar-ums.com/' });
    }
    // ---- Form flow: save -> paisa -> confirm -> submit -> document -> print ----
    if (p === '/api/form-flow' && req.method === 'GET') return send(res, 200, flowView());
    if (p.startsWith('/api/form-flow/') && req.method === 'POST') {
      const body = JSON.parse((await readBody(req)).toString() || '{}');
      const f = db.formFlow = db.formFlow || { status: 'not_started' };
      const act = p.split('/').pop();
      if (act === 'save-details') {
        // Backend me details bhar kar SAVE (draft) — user khud form nahi bharega
        const d = body.details || {};
        for (const k of ['name','rollNumber','registrationNumber','dob','college','subjects','session','course'])
          if (d[k]) db.profile[k] = d[k];
        if (d.semester) db.profile.semester = +d.semester;
        const missing = ['name','rollNumber','registrationNumber','dob','college']
          .filter(k => !db.profile[k]);
        if (missing.length) return send(res, 400, { error: 'details-kam-hain', missing });
        Object.assign(f, { status: 'payment_due', savedAt: Date.now(),
          semester: db.profile.semester || null,
          backPapers: db.profile.backPapers || [] });
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'fee') { // company/admin PIN se asli fee bharega, jhootha amount nahi
        if (!pinOk(body.pin)) return send(res, 403, { error: 'pin-galat' });
        f.examFee = body.examFee === '' || body.examFee == null ? null : +body.examFee;
        f.serviceCharge = body.serviceCharge === '' || body.serviceCharge == null ? null : +body.serviceCharge;
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'payment') { // user: "Maine paisa daal diya" (+ screenshot)
        if (!['payment_due','payment_submitted'].includes(f.status))
          return send(res, 400, { error: 'pehle-details-save-karo' });
        if (body.screenshotDataUrl) {
          const doc = saveUploadedDoc(body.screenshotDataUrl,
            { docType: 'Payment Slip', semester: f.semester || db.profile.semester || null,
              title: 'Form payment screenshot' });
          if (doc) f.paymentScreenshotDocId = doc.id;
        }
        Object.assign(f, { status: 'payment_submitted', paidAt: Date.now() });
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'confirm-payment') { // company/admin PIN se confirm kare tab aage
        if (!pinOk(body.pin)) return send(res, 403, { error: 'pin-galat' });
        if (f.status !== 'payment_submitted')
          return send(res, 400, { error: 'paisa-abhi-dala-nahi-gaya' });
        Object.assign(f, { status: 'payment_confirmed', confirmedAt: Date.now() });
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'submit') { // payment confirm ke baad company payment + submit
        if (!['payment_confirmed','submitted'].includes(f.status))
          return send(res, 400, { error: 'pehle-paisa-confirm-ho' });
        f.submittedAt = f.submittedAt || Date.now();
        f.status = 'submitted';
        if (body.receiptDataUrl) {
          const doc = saveUploadedDoc(body.receiptDataUrl,
            { docType: 'Exam Form', semester: f.semester || db.profile.semester || null,
              title: body.receiptTitle || 'Exam form receipt / acknowledgement' });
          if (doc) { f.receiptDocId = doc.id; f.status = 'document_added'; f.documentAt = Date.now(); }
        }
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'receipt') { // submit ke baad receipt semester folder me
        if (!['submitted','document_added'].includes(f.status))
          return send(res, 400, { error: 'pehle-submit-ho' });
        const doc = saveUploadedDoc(body.receiptDataUrl,
          { docType: 'Exam Form', semester: f.semester || db.profile.semester || null,
            title: body.receiptTitle || 'Exam form receipt / acknowledgement' });
        if (!doc) return send(res, 400, { error: 'file-required' });
        Object.assign(f, { receiptDocId: doc.id, status: 'document_added', documentAt: Date.now() });
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'print') { // print chahiye? haan to kis din
        f.print = { wanted: !!body.wanted, date: body.wanted ? (body.date || null) : null,
          shopId: body.shopId || null, askedAt: Date.now() };
        if (f.status === 'document_added') f.status = 'completed';
        saveDb(); return send(res, 200, flowView());
      }
      if (act === 'restore') { // server reset ke baad phone backup se status wapas (PIN)
        if (!pinOk(body.pin)) return send(res, 403, { error: 'pin-galat' });
        const ok = ['payment_due','payment_submitted','payment_confirmed','submitted','document_added','completed'];
        if (f.status === 'not_started' && body.flow && ok.includes(body.flow.status)) {
          const { shops, examFee, serviceCharge, total, formSite, ...rest } = body.flow;
          db.formFlow = rest;
          if (Array.isArray(shops) && shops.length && !(db.shops || []).length) db.shops = shops;
          saveDb();
        }
        return send(res, 200, flowView());
      }
      if (act === 'reset') { // test ke liye, PIN se
        if (!pinOk(body.pin)) return send(res, 403, { error: 'pin-galat' });
        db.formFlow = { status: 'not_started' }; saveDb(); return send(res, 200, flowView());
      }
      return send(res, 404, { error: 'not-found' });
    }
    if (p === '/api/shops' && req.method === 'POST') { // print shop baad me add hogi (PIN)
      const body = JSON.parse((await readBody(req)).toString() || '{}');
      if (!pinOk(body.pin)) return send(res, 403, { error: 'pin-galat' });
      if (!body.name) return send(res, 400, { error: 'shop-naam-chahiye' });
      const shop = { id: crypto.randomUUID(), name: body.name, area: body.area || '',
        phone: body.phone || '', createdAt: Date.now() };
      db.shops = db.shops || []; db.shops.push(shop); saveDb();
      return send(res, 201, flowView());
    }
    if (p === '/api/watch/ack' && req.method === 'POST') {
      db.watch.newUrls = []; saveDb(); return send(res, 200, { ok: true });
    }
    if (p.startsWith('/api/')) return send(res, 404, { error: 'not-found' });

    // static
    let fp = path.join(PUB, p === '/' ? 'index.html' : p);
    if (!fp.startsWith(PUB) || !fs.existsSync(fp) || fs.statSync(fp).isDirectory())
      fp = path.join(PUB, 'index.html');
    send(res, 200, fs.readFileSync(fp), MIME[path.extname(fp)] || 'application/octet-stream');
  } catch (e) {
    send(res, e.message === 'too-large' ? 413 : 500, { error: String(e.message || e) });
  }
});
server.listen(PORT, () => console.log('JPU Student server on', PORT));
