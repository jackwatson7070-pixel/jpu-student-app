// JPU Student — Course + Mere Documents server (Node stdlib only, no deps)
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import zlib from 'node:zlib';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';
// QR banana server par hi hota hai (public/qrcode.js, MIT license,
// Kazuhiko Arase) — koi bahari QR site nahi, UPI ID kahin bahar nahi jati.
const qrcode = (() => {
  const sandbox = {};
  vm.runInNewContext(fs.readFileSync(path.join(
    path.dirname(fileURLToPath(import.meta.url)), 'public', 'qrcode.js'), 'utf8'), sandbox);
  return sandbox.qrcode;
})();

const ROOT = path.dirname(fileURLToPath(import.meta.url));
const PUB = path.join(ROOT, 'public');
const DATA = process.env.DATA_DIR || path.join(ROOT, 'data');
const FILES = path.join(DATA, 'files');
fs.mkdirSync(FILES, { recursive: true });
const DBF = path.join(DATA, 'db.json');
let raw = {};
try { raw = JSON.parse(fs.readFileSync(DBF, 'utf8')); } catch {}
// Account system (PIN hata diya gaya): har student ka data uske account se bandha hai.
// Account ya to Google login se banta hai, ya phone ke device token se (beech ka rasta).
// Purana single-user data 'legacy' account me rehta hai aur pehle asli account me mil jata hai.
let db = { watch: raw.watch || { checkedAt: null, notices: [], seen: [] },
  accounts: raw.accounts || {}, oauthStates: raw.oauthStates || {},
  // Admin setting: owner ki ek hi UPI ID (admin panel se badalti hai)
  admin: raw.admin || { upiId: null, upiName: null, updatedAt: null },
  // Checking ke logs (user ke personal logs nahi, sirf system/checking)
  watchLog: Array.isArray(raw.watchLog) ? raw.watchLog.slice(-200) : [],
  // Document files ke bytes (base64): server disk temporary hai, isliye
  // file bhi db ke saath Supabase par jati hai — deploy/reset se nahi mitti.
  files: (raw.files && typeof raw.files === 'object') ? raw.files : {} };
if (!db.accounts.legacy && (raw.documents || raw.profile || raw.formFlow || raw.shops)) {
  db.accounts.legacy = { id: 'legacy', documents: raw.documents || [], profile: raw.profile || {},
    formFlow: raw.formFlow || { status: 'not_started' }, shops: raw.shops || [],
    googleSub: null, googleEmail: null, googleName: null, tokenHashes: [], createdAt: Date.now() };
}
db.watch = db.watch || { checkedAt: null, notices: [], seen: [] };
/* ---------- Supabase: asal permanent jagah ----------
   Saara data (profile, documents+files, reminder, form status, orders,
   admin UPI, checking logs) Supabase ki jpu_state table me save hota hai.
   Render disk temporary hai — deploy/reset par local db mit sakta hai,
   par server khulte hi Supabase se data wapas aa jata hai.
   Keys sirf Render env me: SUPABASE_URL + SUPABASE_SERVICE_KEY.
   Service key server par hi rehti hai, app/browser ko kabhi nahi jati. */
const SUPABASE_URL = (process.env.SUPABASE_URL || '').trim().replace(/\/$/, '');
const SUPABASE_KEY = (process.env.SUPABASE_SERVICE_KEY
  || process.env.SUPABASE_SERVICE_ROLE_KEY || '').trim();
const supabaseConfigured = () => !!(SUPABASE_URL && SUPABASE_KEY);
const supaState = { ok: null, lastSavedAt: null, lastLoadedAt: null, error: null };
async function supaFetch(pathQ, opts = {}) {
  const r = await fetch(SUPABASE_URL + '/rest/v1/' + pathQ, {
    ...opts,
    headers: { apikey: SUPABASE_KEY, Authorization: 'Bearer ' + SUPABASE_KEY,
      'Content-Type': 'application/json', ...(opts.headers || {}) } });
  if (!r.ok) throw new Error('supabase-' + r.status);
  return r;
}
let supaTimer = null, supaSaving = false, supaDirty = false;
async function supaSaveNow() {
  if (!supabaseConfigured()) return;
  if (supaSaving) { supaDirty = true; return; }
  supaSaving = true;
  try {
    await supaFetch('jpu_state', { method: 'POST',
      headers: { Prefer: 'resolution=merge-duplicates,return=minimal' },
      body: JSON.stringify({ id: 'main', data: db,
        updated_at: new Date().toISOString() }) });
    supaState.ok = true; supaState.error = null;
    supaState.lastSavedAt = Date.now();
  } catch (e) {
    supaState.ok = false; supaState.error = String(e.message || e);
    console.error('Supabase save fail:', supaState.error);
  } finally {
    supaSaving = false;
    if (supaDirty) { supaDirty = false; scheduleSupaSave(); }
  }
}
function scheduleSupaSave() {
  if (!supabaseConfigured()) return;
  if (supaTimer) clearTimeout(supaTimer);
  supaTimer = setTimeout(() => { supaTimer = null; supaSaveNow(); }, 1200);
}
/* Server khulte hi: Supabase me data hai to wahi asal hai (local disk
   reset ho chuka ho sakta hai). Supabase khaali hai to local/Drive/phone
   se aaya purana data pehli baar Supabase me chala jata hai (migration). */
async function supaLoad() {
  if (!supabaseConfigured()) return;
  try {
    const r = await supaFetch('jpu_state?id=eq.main&select=data');
    const rows = await r.json();
    if (rows && rows[0] && rows[0].data && rows[0].data.accounts) {
      const remote = rows[0].data;
      db = { watch: remote.watch || db.watch, accounts: remote.accounts || {},
        oauthStates: remote.oauthStates || {},
        admin: remote.admin || db.admin,
        watchLog: Array.isArray(remote.watchLog) ? remote.watchLog.slice(-200) : [],
        files: (remote.files && typeof remote.files === 'object') ? remote.files : {} };
      supaState.ok = true; supaState.error = null;
      supaState.lastLoadedAt = Date.now();
      try { fs.writeFileSync(DBF, JSON.stringify(db)); } catch {}
      console.log('Supabase se data load ho gaya');
    } else {
      console.log('Supabase khaali hai — purana data migration me ja raha hai');
      await supaSaveNow();
    }
  } catch (e) {
    supaState.ok = false; supaState.error = String(e.message || e);
    console.error('Supabase load fail, local data se chalenge:', supaState.error);
  }
}
const saveDb = () => {
  try { fs.writeFileSync(DBF, JSON.stringify(db)); } catch {}
  scheduleSupaSave();
  scheduleDriveSync();
};
const ACCESS_KEY = (process.env.APP_ACCESS_KEY || '').trim(); // sirf purane app ke restore ke liye
// Admin kaun hai: sirf Render env ADMIN_EMAIL me likha email. Code/repo me
// email hardcode nahi hota. Server par check hota hai — app me chhupana
// kaafi nahi, admin API bhi sirf admin login par khulti hai.
const ADMIN_EMAILS = (process.env.ADMIN_EMAIL || '').split(',')
  .map(x => x.trim().toLowerCase()).filter(Boolean);
const adminConfigured = () => ADMIN_EMAILS.length > 0;
function isAdmin(acct) {
  return !!(acct && acct.googleSub && acct.googleEmail
    && acct.googleEmailVerified !== false
    && ADMIN_EMAILS.includes(String(acct.googleEmail).trim().toLowerCase()));
}
function watchLog(level, source, message) {
  db.watchLog = db.watchLog || [];
  db.watchLog.push({ at: Date.now(), level, source: source || 'System',
    message: String(message).slice(0, 300) });
  if (db.watchLog.length > 200) db.watchLog = db.watchLog.slice(-200);
}
const GOOGLE_CLIENT_ID = (process.env.GOOGLE_CLIENT_ID || '').trim();
const GOOGLE_CLIENT_SECRET = (process.env.GOOGLE_CLIENT_SECRET || '').trim();
const PUBLIC_URL = (process.env.PUBLIC_URL || 'https://jpu-student-app.onrender.com').replace(/\/$/, '');
const googleConfigured = () => !!(GOOGLE_CLIENT_ID && GOOGLE_CLIENT_SECRET);
const tokenHash = t => crypto.createHash('sha256').update(String(t)).digest('hex');
const GOOGLE_API = (process.env.GOOGLE_API_BASE || 'https://www.googleapis.com').replace(/\/$/, '');
const OAUTH_API = (process.env.OAUTH_API_BASE || 'https://oauth2.googleapis.com').replace(/\/$/, '');
const DRIVE_SCOPE = 'https://www.googleapis.com/auth/drive.appdata';

// ---- Pakka backup: user ke apne Google Drive ke appDataFolder me ----
// Render free disk temporary hai: har deploy/reset par server ka data mit jata
// tha, isliye onboarding baar-baar aata tha aur documents gayab ho jate the.
// Ab har Google account ka data (profile + documents + scanner + form status)
// usi user ke Drive appData me save hota hai. Login karte hi wahan se wapas
// aa jata hai — logout-login, naya APK, server reset, kisi par gayab nahi.
// appDataFolder sirf is app ko dikhta hai, user ki Drive me bheed nahi hoti.
async function googleAccessToken(acct) {
  if (!acct?.refreshToken) return null;
  const r = await fetch(OAUTH_API + '/token', { method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    signal: AbortSignal.timeout(20000),
    body: new URLSearchParams({ refresh_token: acct.refreshToken,
      client_id: GOOGLE_CLIENT_ID, client_secret: GOOGLE_CLIENT_SECRET,
      grant_type: 'refresh_token' }) });
  if (!r.ok) return null;
  return (await r.json()).access_token || null;
}
async function driveList(access) {
  const r = await fetch(GOOGLE_API + '/drive/v3/files?spaces=appDataFolder&pageSize=200&fields=files(id,name,mimeType,size)',
    { headers: { Authorization: 'Bearer ' + access }, signal: AbortSignal.timeout(20000) });
  if (!r.ok) throw new Error('drive-list-' + r.status);
  return (await r.json()).files || [];
}
async function driveUpload(access, existingId, name, mime, buffer) {
  if (existingId) {
    const r = await fetch(GOOGLE_API + '/upload/drive/v3/files/' + existingId + '?uploadType=media',
      { method: 'PATCH', headers: { Authorization: 'Bearer ' + access, 'Content-Type': mime },
        signal: AbortSignal.timeout(60000), body: buffer });
    if (!r.ok) throw new Error('drive-update-' + r.status);
    return;
  }
  const boundary = 'jpu' + crypto.randomBytes(12).toString('hex');
  const head = Buffer.from('--' + boundary + '\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n'
    + JSON.stringify({ name, parents: ['appDataFolder'] })
    + '\r\n--' + boundary + '\r\nContent-Type: ' + mime + '\r\n\r\n');
  const tail = Buffer.from('\r\n--' + boundary + '--');
  const r = await fetch(GOOGLE_API + '/upload/drive/v3/files?uploadType=multipart', {
    method: 'POST', signal: AbortSignal.timeout(60000),
    headers: { Authorization: 'Bearer ' + access,
      'Content-Type': 'multipart/related; boundary=' + boundary },
    body: Buffer.concat([head, buffer, tail]) });
  if (!r.ok) throw new Error('drive-upload-' + r.status);
}
async function driveDownload(access, id) {
  const r = await fetch(GOOGLE_API + '/drive/v3/files/' + id + '?alt=media',
    { headers: { Authorization: 'Bearer ' + access }, signal: AbortSignal.timeout(60000) });
  if (!r.ok) throw new Error('drive-download-' + r.status);
  return Buffer.from(await r.arrayBuffer());
}
function docDriveName(doc) {
  const ext = path.extname(doc.file || '') || (doc.mime === 'application/pdf' ? '.pdf' : '.jpg');
  return (doc.clientId || doc.id) + ext;
}
function accountSnapshot(acct) {
  return { version: 1, savedAt: Date.now(), googleEmail: acct.googleEmail || null,
    profile: acct.profile || {}, formFlow: acct.formFlow || { status: 'not_started' },
    shops: acct.shops || [], scannerDataUrl: acct.scannerDataUrl || null,
    // Admin ki UPI setting usi ke Drive backup me: server reset par bhi rahe
    adminSettings: isAdmin(acct) ? db.admin : null,
    documents: (acct.documents || []).map(({ file, ...d }) => d) };
}
async function syncAccountToDrive(acct) {
  if (!acct.refreshToken || !acct.googleSub) return false;
  const snap = accountSnapshot(acct);
  const indexBuf = Buffer.from(JSON.stringify(snap));
  const hash = crypto.createHash('sha256').update(indexBuf).digest('hex');
  // savedAt har baar badalta hai, isliye hash bina savedAt ke banao
  const { savedAt, ...stable } = snap;
  const stableHash = crypto.createHash('sha256').update(JSON.stringify(stable)).digest('hex');
  if (acct._driveHash === stableHash) return true;
  const access = await googleAccessToken(acct);
  if (!access) return false;
  const files = await driveList(access);
  const byName = new Map(files.map(f => [f.name, f]));
  for (const doc of acct.documents || []) {
    const name = docDriveName(doc);
    if (byName.has(name)) continue;
    const fp = path.join(FILES, doc.file || '');
    if (!doc.file || !fs.existsSync(fp)) continue;
    await driveUpload(access, null, name, doc.mime || 'image/jpeg', fs.readFileSync(fp));
  }
  await driveUpload(access, byName.get('index.json')?.id || null,
    'index.json', 'application/json', indexBuf);
  acct._driveHash = stableHash;
  return true;
}
let driveTimer = null;
function scheduleDriveSync() {
  if (!Object.values(db.accounts).some(a => a.refreshToken)) return;
  clearTimeout(driveTimer);
  driveTimer = setTimeout(() => {
    for (const acct of Object.values(db.accounts))
      if (acct.refreshToken) syncAccountToDrive(acct).catch(e =>
        console.error('Drive sync failed', String(e.message || e)));
  }, 4000);
}
const isEmptyVal = v => v == null || v === '' || v === 0;
async function restoreAccountFromDrive(acct) {
  const out = { restored: false, documents: 0 };
  if (!acct.refreshToken) return out;
  const access = await googleAccessToken(acct);
  if (!access) return out;
  const files = await driveList(access);
  const byName = new Map(files.map(f => [f.name, f]));
  const idx = byName.get('index.json');
  if (!idx) return out;
  const snap = JSON.parse((await driveDownload(access, idx.id)).toString('utf8'));
  acct.profile = acct.profile || {};
  const sp = snap.profile || {};
  for (const [k, v] of Object.entries(sp)) {
    if (k === 'backPapers') continue;
    if (isEmptyVal(acct.profile[k]) && !isEmptyVal(v)) acct.profile[k] = v;
  }
  // Onboarding ek baar bhar diya to dobara kabhi nahi: Drive wala profile jeetega
  if (sp.onboarded && !acct.profile.onboarded)
    for (const k of ['course', 'semester', 'university', 'college', 'session', 'onboarded'])
      if (!isEmptyVal(sp[k])) acct.profile[k] = sp[k];
  const backs = acct.profile.backPapers || [];
  for (const b of sp.backPapers || []) {
    if (!b?.paper) continue;
    const ex = backs.find(x => String(x.paper).toLowerCase() === String(b.paper).toLowerCase()
      && (x.semester ?? null) === (b.semester ?? null));
    if (ex) { if (b.reminderPermission === true) ex.reminderPermission = true; }
    else backs.push(b);
  }
  if (backs.length) acct.profile.backPapers = backs;
  if ((!acct.formFlow || acct.formFlow.status === 'not_started')
      && snap.formFlow?.status && snap.formFlow.status !== 'not_started')
    acct.formFlow = snap.formFlow;
  if (!(acct.shops || []).length && (snap.shops || []).length) acct.shops = snap.shops;
  if (!acct.scannerDataUrl && snap.scannerDataUrl) acct.scannerDataUrl = snap.scannerDataUrl;
  if (isAdmin(acct) && snap.adminSettings?.upiId && !db.admin.upiId)
    db.admin = snap.adminSettings;
  const have = new Set((acct.documents || []).map(d => d.clientId || d.id));
  for (const meta of snap.documents || []) {
    const cid = meta.clientId || meta.id;
    if (!cid || have.has(cid)) continue;
    const ext = meta.mime === 'application/pdf' ? '.pdf'
      : String(meta.mime || '').includes('png') ? '.png' : '.jpg';
    const f = byName.get(cid + ext) || byName.get(cid + '.jpg') || byName.get(cid + '.pdf');
    if (!f) continue;
    const bytes = await driveDownload(access, f.id);
    const id = crypto.randomUUID();
    const file = id + path.extname(f.name);
    fs.writeFileSync(path.join(FILES, file), bytes);
    acct.documents.unshift({ ...meta, id, clientId: cid, file });
    out.documents++;
  }
  out.restored = true;
  saveDb();
  return out;
}
// Google pehchan milne ke baad ka ek hi rasta (web login, native popup, Drive restore)
async function finishGoogleLogin(info, linkToken, refreshToken) {
  let acct = Object.values(db.accounts).find(a => a.googleSub === info.sub);
  const linkAcct = linkToken ? accountForToken(linkToken) : null;
  if (linkAcct && linkAcct.id !== 'legacy') {
    if (acct && acct.id !== linkAcct.id) { // Google account dusre account se bandha tha: data mila do
      const have = new Set(linkAcct.documents.map(d => d.clientId || d.id));
      for (const d of acct.documents) if (!have.has(d.clientId || d.id)) linkAcct.documents.push(d);
      for (const [k, v] of Object.entries(acct.profile || {}))
        if (isEmptyVal(linkAcct.profile?.[k]) && !isEmptyVal(v)) linkAcct.profile[k] = v;
      if (!linkAcct.scannerDataUrl && acct.scannerDataUrl) linkAcct.scannerDataUrl = acct.scannerDataUrl;
      if (!linkAcct.refreshToken && acct.refreshToken) linkAcct.refreshToken = acct.refreshToken;
      delete db.accounts[acct.id];
    }
    acct = linkAcct;
  }
  if (!acct) acct = newAccount();
  acct.googleSub = info.sub; acct.googleEmail = info.email || acct.googleEmail || null;
  acct.googleEmailVerified = info.email_verified === true
    || info.email_verified === 'true' || info.email_verified == null
    ? acct.googleEmailVerified !== false : false;
  acct.googleName = info.name || acct.googleName || null;
  if (refreshToken) acct.refreshToken = refreshToken;
  claimLegacy(acct);
  // Server reset ke baad khaali account: Drive backup se profile+documents wapas
  let restored = { restored: false, documents: 0 };
  try { restored = await restoreAccountFromDrive(acct); }
  catch (e) { console.error('Drive restore failed', String(e.message || e)); }
  const token = crypto.randomBytes(32).toString('hex');
  acct.tokenHashes = acct.tokenHashes || [];
  acct.tokenHashes.push(tokenHash(token));
  saveDb();
  return { acct, token, restored };
}

function newAccount() {
  const acct = { id: crypto.randomUUID(), documents: [], profile: {},
    formFlow: { status: 'not_started' }, shops: [], googleSub: null,
    googleEmail: null, googleName: null, tokenHashes: [], createdAt: Date.now() };
  db.accounts[acct.id] = acct;
  return acct;
}
// Purana (PIN wale app ka) data asli account me mila do — data kabhi gayab nahi hoga
function claimLegacy(acct) {
  const leg = db.accounts.legacy;
  if (!leg || acct.id === 'legacy') return;
  const have = new Set(acct.documents.map(d => d.clientId || d.id));
  for (const d of leg.documents || []) if (!have.has(d.clientId || d.id)) acct.documents.push(d);
  for (const [k, v] of Object.entries(leg.profile || {})) {
    if (k === 'backPapers') continue;
    if (acct.profile[k] == null || acct.profile[k] === '') acct.profile[k] = v;
  }
  const backs = acct.profile.backPapers || [];
  for (const b of leg.profile?.backPapers || [])
    if (!backs.some(x => basePaper(x.paper) === basePaper(b.paper)
        && (x.semester ?? null) === (b.semester ?? null))) backs.push(b);
  if (backs.length) acct.profile.backPapers = backs;
  if ((!acct.formFlow || acct.formFlow.status === 'not_started') && leg.formFlow?.status !== 'not_started')
    acct.formFlow = leg.formFlow;
  if (!(acct.shops || []).length && (leg.shops || []).length) acct.shops = leg.shops;
  delete db.accounts.legacy;
  saveDb();
}
function accountForToken(token) {
  if (!token || String(token).length < 32) return null;
  const h = tokenHash(token);
  for (const acct of Object.values(db.accounts))
    if ((acct.tokenHashes || []).includes(h)) { claimLegacy(acct); return acct; }
  // Naya device token = naya account (phone pehli baar khula hai)
  const acct = newAccount();
  acct.tokenHashes.push(h);
  claimLegacy(acct);
  saveDb();
  return acct;
}
function legacyAccount() {
  if (!db.accounts.legacy) {
    db.accounts.legacy = { id: 'legacy', documents: [], profile: {},
      formFlow: { status: 'not_started' }, shops: [], googleSub: null,
      googleEmail: null, googleName: null, tokenHashes: [], createdAt: Date.now() };
  }
  return db.accounts.legacy;
}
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
function authAccount(req) {
  const auth = String(req.headers.authorization || '');
  if (auth.startsWith('Bearer ')) return accountForToken(auth.slice(7).trim());
  // Purana PIN wala app: sirf data restore ke liye legacy account khulta hai
  if (ACCESS_KEY && String(req.headers['x-access-key'] || '').trim() === ACCESS_KEY)
    return legacyAccount();
  return null;
}

const CLASSIFY_PROMPT = `You are reading a photo of an Indian university student's document (Jai Prakash University, Chapra).
Reply with ONLY a JSON object, no other text:
{"docType":"Admit Card|Marksheet|Registration Slip|Fee Receipt|Exam Form|Payment Slip|Aadhaar Card|PAN Card|Voter ID|Birth Certificate|Other",
"semester": <1-8 or null>, "session":"e.g. 2025-29 or null", "title":"short title",
"name":null,"rollNumber":null,"registrationNumber":null,"examCentre":null,"dob":null,
"course":"B.Sc/B.A/B.Com or null","college":null,"subjects":["subject names printed on document"],
"result":"PASS/FAIL or null",
"failPapers":[{"subject":"Physics","component":"Theory|Practical|Both|Unknown","marks":"marks obtained as printed or null","maxMarks":"full marks as printed or null","grade":"grade/result printed for that component or null"}],
"backPapers":["failed subject with component, e.g. Physics (Theory) — empty if none or not a marksheet"],
"confidence":0.0-1.0, "readable":true}
Rules: personal ID cards (Aadhaar/PAN/Voter ID/Birth Certificate) have semester null.
FAIL CHECK (only when docType is Marksheet): read the table COLUMN BY COLUMN.
Indian university marksheets print Theory and Practical as SEPARATE columns (or separate
rows/paper codes) for the same subject. The F / FAIL / BACK mark belongs to the column it is
printed under — an F under the Theory column means Theory fail, NEVER Practical, and vice versa.
For each failed subject fill failPapers with subject, component (Theory / Practical / Both),
and the marks/maxMarks/grade printed in THAT component's column.
Put a subject in failPapers/backPapers ONLY if the marksheet clearly prints F / FAIL / BACK /
promoted-with-back against that subject component. If the subject is failed but you cannot tell
whether it is Theory or Practical, set component "Unknown" and confidence low — never guess
the component. If result is FAIL but the failed subject names are not clearly readable,
leave failPapers and backPapers empty and set confidence low — never guess a subject name.
For every document that is NOT a marksheet: failPapers must be [], backPapers must be [] and result must be null.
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
  if (m.docType !== 'Marksheet') { m.backPapers = []; m.failPapers = []; m.result = null; }
  else {
    const comps = { theory: 'Theory', practical: 'Practical', both: 'Both', unknown: 'Unknown' };
    const seenF = new Set();
    m.failPapers = (Array.isArray(m.failPapers) ? m.failPapers : [])
      .filter(x => x && typeof x.subject === 'string' && x.subject.trim())
      .map(x => ({ subject: x.subject.trim().replace(/\s*\((theory|practical|both|unknown)\)\s*$/i, ''),
        component: comps[String(x.component || 'unknown').trim().toLowerCase()] || 'Unknown',
        marks: x.marks == null ? null : String(x.marks), maxMarks: x.maxMarks == null ? null : String(x.maxMarks),
        grade: x.grade == null ? null : String(x.grade) }))
      .filter(x => { const k = (x.subject + '|' + x.component).toLowerCase();
        if (seenF.has(k)) return false; seenF.add(k); return true; })
      .slice(0, 10);
    m.result = /^(PASS|FAIL)$/i.test(String(m.result || '')) ? String(m.result).toUpperCase() : null;
    const seen = new Set();
    m.backPapers = (Array.isArray(m.backPapers) ? m.backPapers : [])
      .filter(x => typeof x === 'string' && x.trim())
      .map(x => x.trim())
      .filter(x => { const k = x.toLowerCase(); if (seen.has(k)) return false; seen.add(k); return true; })
      .slice(0, 10);
    if (m.result === 'PASS') { m.backPapers = []; m.failPapers = []; }
    // backPapers hamesha component ke saath: "Physics (Theory)" — galat paper na bhare
    if (m.failPapers.length)
      m.backPapers = m.failPapers.flatMap(f => f.component === 'Both'
        ? [f.subject + ' (Theory)', f.subject + ' (Practical)']
        : f.component === 'Unknown' ? [f.subject] : [f.subject + ' (' + f.component + ')']);
    else if (m.backPapers.length)
      m.failPapers = m.backPapers.map(b => {
        const mm = b.match(/^(.*?)\s*\((theory|practical)\)\s*$/i);
        return mm ? { subject: mm[1].trim(), component: mm[2][0].toUpperCase() + mm[2].slice(1).toLowerCase(),
                      marks: null, maxMarks: null, grade: null }
                  : { subject: b, component: 'Unknown', marks: null, maxMarks: null, grade: null };
      });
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


// "Physics (Theory)" -> "physics" (purani galat entry pehchanne ke liye)
function basePaper(paper) {
  return String(paper || '').replace(/\s*\((theory|practical|theory \+ practical)\)\s*$/i, '')
    .replace(/\s+(theory|practical)$/i, '').trim().toLowerCase();
}

// Document se nikli details profile me yaad rakho — agli baar form me khud bharegi
function mergeDetails(acct, src) {
  const prof = acct.profile = acct.profile || {};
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
      // Sudhaar: wahi subject+semester ki purani galat entry (jaise Physics Practical
      // jab asal me Theory fail hai) hata do — do reminder ek saath kabhi na rahen
      prof.backPapers = prof.backPapers.filter(b =>
        !(basePaper(b.paper) === basePaper(paper)
          && String(b.paper).toLowerCase() !== String(paper).toLowerCase()
          && ((b.semester ?? null) === sem || b.semester == null || sem == null)));
      const ex = prof.backPapers.find(b => String(b.paper).toLowerCase() === String(paper).toLowerCase()
        && (b.semester ?? null) === sem);
      if (ex) { ex.session = ex.session || src.session || null; ex.status = ex.status || 'waiting'; ex.formNeeded = true;
        if (ex.reminderPermission === undefined) ex.reminderPermission = null; }
      else prof.backPapers.push({ semester: sem, paper, session: src.session || null,
        status: 'waiting', formNeeded: true, reminderPermission: null, createdAt: Date.now(),
        sourceDocId: src.clientId || src.id || null });
    }
  }
  if (src.docType === 'Marksheet' && src.result) prof.lastResult = src.result;
}

// ---- Website watch: exam form notice/link khula ya nahi ----
// Teen source, har 2 ghante: JPU website, Samarth portal, aur Ganga Singh
// College ki website. User ne bataya: college site par message/notice aata
// hai, click karne par andar poori details (kya paper lagega, kya details
// lagegi) aur wahin form ka link milta hai — jab tak wahan notice nahi
// aayega, form kahin nahi bharega. College ki official site AISHE record
// me gangasinghcollege.ac.in hai; purani gscchapra.com ab college ki nahi
// rahi (dusri site khulti hai), isliye wo watch me NAHI jodi gayi.
const WATCH_SOURCES = [
  { source: 'JPU', urls: ['https://www.jpv.ac.in/notification/categories/examination',
    'https://www.jpv.ac.in/notification/categories/admission', 'https://www.jpv.ac.in/'] },
  { source: 'Samarth', urls: ['https://jpv.samarth.edu.in/'] },
  // College homepage ke andar UG student portal ka link bhi hai
  // (gscug.harmoniousinfotech.info) — student login/message wahin hota hai,
  // isliye wo bhi college source me check hoga.
  { source: 'Ganga Singh College', urls: ['http://www.gangasinghcollege.ac.in/',
    'https://gangasinghcollege.ac.in/', 'http://gscug.harmoniousinfotech.info/'] },
];
const NOTICE_KEYWORDS = /exam|form|registration|admission|semester|back|promoted|notice|परीक्षा|फॉर्म|प्रपत्र|पंजीयन/i;
function stripHtml(html) {
  return html.replace(/<script[\s\S]*?<\/script>/gi, ' ').replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]+>/g, ' ').replace(/&nbsp;/gi, ' ').replace(/&amp;/gi, '&')
    .replace(/\s+/g, ' ').trim();
}
// Notice ke andar ki details: aakhri taareekh, fee aur kya-kya document
// lagega — jo page par sach me likha ho wahi, kuch banaya nahi jata.
const REQUIRED_DOC_TYPES = [
  { key: 'aadhaar', label: 'Aadhaar Card', re: /aadhaar|aadhar|आधार/i },
  { key: 'marksheet', label: 'Marksheet', re: /marksheet|mark sheet|अंकपत्र|अंक पत्र/i },
  { key: 'admit-card', label: 'Admit Card', re: /admit card|प्रवेश पत्र/i },
  { key: 'photo', label: 'Photo', re: /passport.*photo|photograph|फोटो/i },
  { key: 'signature', label: 'Signature', re: /signature|हस्ताक्षर/i },
  { key: 'migration', label: 'Migration Certificate', re: /migration|प्रव्रजन/i },
  { key: 'registration', label: 'Registration Card/Slip', re: /registration (card|slip|certificate)|पंजीयन (कार्ड|पर्ची)/i },
  { key: 'id-card', label: 'College ID Card', re: /id card|identity card|पहचान पत्र/i },
  { key: 'caste', label: 'Caste Certificate', re: /caste certificate|जाति प्रमाण/i },
  { key: 'income', label: 'Income Certificate', re: /income certificate|आय प्रमाण/i },
  { key: 'bank', label: 'Bank Passbook', re: /bank passbook|passbook|पासबुक/i },
];
function requiredDocumentsFrom(text) {
  return REQUIRED_DOC_TYPES.filter(d => d.re.test(text || ''))
    .map(d => ({ key: d.key, label: d.label }));
}
function noticeDetails(text) {
  const dateM = text.match(/(?:last date|अंतिम तिथि|आखिरी तारीख|तक)[^0-9]{0,40}(\d{1,2}[-/. ]\d{1,2}[-/. ]\d{2,4})/i)
    || text.match(/(\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4})/);
  const feeM = text.match(/(?:fee|शुल्क|रुपये|रु\.?)[^0-9₹]{0,30}₹?\s*(\d{2,5})/i)
    || text.match(/₹\s*(\d{2,5})/);
  const docLines = text.split(/(?<=[।.])\s+/).filter(s =>
    /document|certificate|marksheet|admit card|photo|aadhaar|migration|दस्तावेज|प्रमाण|अंकपत्र|फोटो/i.test(s)
    && s.length > 15 && s.length < 300).slice(0, 4);
  return { lastDate: dateM ? dateM[1] : null,
    fee: feeM ? +feeM[1] : null,
    requiredDocuments: requiredDocumentsFrom(text),
    documents: docLines,
    detailText: text.slice(0, 600) || null };
}
async function fetchText(u, timeoutMs = 20000) {
  const r = await fetch(u, { headers: { 'User-Agent': 'Mozilla/5.0' },
    signal: AbortSignal.timeout(timeoutMs), redirect: 'follow' });
  if (!r.ok) return null;
  return { html: await r.text(), finalUrl: r.url };
}
async function checkJpuWatch() {
  const found = new Map();
  const sourceStatus = [];
  watchLog('info', 'System', 'Website check shuru hua (har 2 ghante wala)');
  for (const { source, urls } of WATCH_SOURCES) {
    const st = { source, ok: false, urlsChecked: 0, urlsOk: 0,
      noticesFound: 0, error: null, checkedAt: Date.now() };
    for (const u of urls) {
      st.urlsChecked++;
      try {
        const page = await fetchText(u);
        if (!page) { st.error = 'Site ne jawab nahi diya: ' + u; continue; }
        st.urlsOk++; st.ok = true;
        const { html } = page;
        // Har link ka text + URL dono dekho: college site par notice ka
        // message text me hota hai, sirf URL ke slug me nahi.
        for (const m of html.matchAll(/<a[^>]+href=["']([^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi)) {
          let href; try { href = new URL(m[1], u).href; } catch { continue; }
          if (!/^https?:/i.test(href)) continue;
          const title = stripHtml(m[2]).slice(0, 200);
          const hay = title + ' ' + href;
          if (source === 'JPU' && !/jpv\.ac\.in\/post\//i.test(href)) continue;
          // Samarth ke login/registration page khud notice nahi hain
          if (/studentlogin|reset-password|\/login\b/i.test(href)) continue;
          if (!NOTICE_KEYWORDS.test(hay)) continue;
          if (!found.has(href)) {
            found.set(href, { url: href, title: title || href.split('/').pop().replace(/-/g, ' '),
              source });
            st.noticesFound++;
          }
        }
      } catch (e) {
        console.error('Watch fetch failed', source, u, String(e.message || e));
        st.error = String(e.message || e);
        watchLog('error', source, 'Check fail: ' + u + ' — ' + String(e.message || e));
      }
    }
    sourceStatus.push(st);
    watchLog(st.ok ? 'info' : 'error', source,
      st.ok ? `Check ho gaya: ${st.urlsOk}/${st.urlsChecked} page khule, ${st.noticesFound} notice mile`
            : 'Check nahi ho paya: ' + (st.error || 'site band lagti hai'));
  }
  // Naye notice ke andar jaakar details nikalo (paper/documents, last date).
  // Sirf naye notice par, taaki har check me site par bojh na pade.
  const seenBefore = new Set(db.watch.seen || []);
  const notices = [...found.values()];
  let detailBudget = 8;
  for (const n of notices) {
    if (seenBefore.has(n.url) || /\.(pdf|jpg|png)$/i.test(n.url) || detailBudget-- <= 0) continue;
    try {
      const page = await fetchText(n.url, 12000);
      if (page) Object.assign(n, noticeDetails(stripHtml(page.html)));
    } catch (e) {
      console.error('Notice detail fetch failed', n.url, String(e.message || e));
      watchLog('error', n.source || 'JPU', 'Notice ki details nahi mili: ' + n.title);
    }
  }
  // Purane notice ki details bani rahen (seen wale dobara fetch nahi hote)
  for (const old of db.watch.notices || []) {
    const cur = notices.find(n => n.url === old.url);
    if (cur && !cur.detailText && old.detailText)
      Object.assign(cur, { lastDate: old.lastDate, fee: old.fee,
        requiredDocuments: old.requiredDocuments,
        documents: old.documents, detailText: old.detailText });
  }
  const seen = new Set(db.watch.seen || []);
  const fresh = notices.filter(n => !seen.has(n.url));
  db.watch = { checkedAt: Date.now(), notices, seen: [...seen, ...fresh.map(n => n.url)],
    newUrls: fresh.map(n => n.url), sources: sourceStatus };
  for (const n of fresh)
    watchLog('notice', n.source || 'JPU', 'Naya notice mila: ' + n.title
      + (n.lastDate ? ' (aakhri taareekh ' + n.lastDate + ')' : '')
      + (n.fee ? ' (fee ₹' + n.fee + ')' : ''));
  watchLog('info', 'System', `Check poora hua: kul ${notices.length} notice, ${fresh.length} naye`);
  saveDb();
  return db.watch;
}
// Central check schedule (user ka naya order): backend EVERY 2 HOURS JPU website
// par jayega, saare link check karega. Ye backend ka kaam hai — app me check ke
// time bilkul nahi dikhaye jate. Ek central check, phir profile matching.
const CHECK_INTERVAL_MS = 2 * 60 * 60 * 1000;
function nextSlot(now = Date.now()) {
  return db.watch.checkedAt ? db.watch.checkedAt + CHECK_INTERVAL_MS : now;
}
function checkDue(now = Date.now()) {
  return !db.watch.checkedAt || now - db.watch.checkedAt >= CHECK_INTERVAL_MS;
}
// Server chalte hi due check turant, phir har 30 second me due ki jaanch —
// app band ho tab bhi server par chalta hai (keep-alive ping server ko jagaye
// rakhta hai aur /api/watch/ping due check ko trigger bhi karta hai).
function runDueCheck() { if (checkDue()) checkJpuWatch().catch(() => {}); }
setInterval(runDueCheck, 30 * 1000);
setTimeout(runDueCheck, 3000);
console.log('[schedule] JPU backend check: every 2 hours');

// ---- Profile matching: notice kis student ke kaam ka hai ----
// Design: ek central website check, phir har profile se match, sirf zaroorat wale ko popup.
// Abhi ek profile hai (db.profile); aage kai student hon to db.profiles[] me wahi logic chalega.
function parseNotice(n) {
  const t = (n.title + ' ' + n.url).toLowerCase();
  const semM = t.match(/sem(?:ester)?[- ]?([1-8])/) || t.match(/sem([1-8])/);
  const sessions = [...t.matchAll(/(20\d{2})[-–](\d{2,4})/g)].map(m => m[1] + '-' + m[2].slice(-2));
  const isExamForm = /exam[- ]?form|examform|परीक्षा\s*फॉर्म|परीक्षा\s*प्रपत्र/.test(t);
  const isRegistration = /registration|admission|पंजीयन/.test(t);
  return { semester: semM ? +semM[1] : null, sessions, isExamForm, isRegistration,
    isRelevant: isExamForm || isRegistration || /semester|सेमेस्टर/.test(t)
      || (n.source === 'Ganga Singh College' && /form|फॉर्म|प्रपत्र|back/.test(t)),
    isBack: /back|promoted|ex[- ]?student/.test(t) };
}
function matchProfile(profile, notice) {
  const info = parseNotice(notice), reasons = [];
  if (!profile || !info.isRelevant) return { matched: false, reasons, info };
  // Reminder sirf unhi ka jinhone formal popup me Yes karke permission di hai
  const backs = (profile.backPapers || []).filter(b => b.reminderPermission === true);
  // College site ka notice sirf usi college ke student ko: profile me dusra
  // college likha ho to Ganga Singh ka notice use nahi jayega.
  const isCollegeNotice = notice.source === 'Ganga Singh College';
  if (isCollegeNotice && profile.college && !/ganga\s*singh/i.test(profile.college))
    return { matched: false, reasons, info };
  // Back paper: usi semester ka form khula = bharna padega (session ek saal aage ka ho tab bhi,
  // jaise Sem-1 form 2026-29/2026-30 khule to 2025-29 session ke Sem-1 fail walo ko isi me dena hoga)
  for (const b of backs)
    if (info.semester && b.semester === info.semester)
      reasons.push(`आपका Semester ${b.semester} back-paper form भरना है (${b.paper})`);
  // College site par exam-form/back-paper notice aaya par semester title me
  // saaf nahi likha: college ke back-paper wale student ko phir bhi batao,
  // kyunki user ke hisaab se form ka link wahin milta hai.
  if (!reasons.length && isCollegeNotice && backs.length
      && (info.isExamForm || info.isBack || /form|फॉर्म|प्रपत्र/i.test(notice.title)))
    for (const b of backs)
      reasons.push(`College ki site par form ka notice aaya hai — aapka Semester ${b.semester} back-paper form (${b.paper}) isse jud sakta hai`);
  // Regular: apne current semester ka exam form / registration
  if (info.semester && profile.semester === info.semester && !reasons.length)
    reasons.push(info.isRegistration && !info.isExamForm
      ? `आपके Semester ${info.semester} का registration आ गया है`
      : `आपके Semester ${info.semester} का exam form आ गया है`);
  // Session match ho to pakka karo, na ho to bhi back wala rule upar se lagta hai
  if (reasons.length && info.sessions.length && profile.session && info.sessions.includes(profile.session))
    reasons.push(`Session ${profile.session} match हुआ है`);
  return { matched: reasons.length > 0, reasons, info };
}
function allProfiles() {
  return Object.values(db.accounts).map(a => a.profile).filter(p => p && Object.keys(p).length);
}
// Back-paper reminder ki haalat: notice nahi aaya = 'waiting' (pratiksha me, jhoothi taareekh nahi);
// usi semester ka exam-form notice central check me mil gaya = 'active' (form bharna hai).
function backPaperReminders(acct) {
  const backs = (acct.profile?.backPapers || []).filter(b => b.reminderPermission === true);
  return backs.map(b => {
    const hit = (db.watch.notices || []).find(n => {
      const info = parseNotice(n);
      if (!info.isRelevant) return false;
      if (info.semester) return b.semester === info.semester;
      // College site ka form notice, semester saaf nahi: phir bhi active maano
      return n.source === 'Ganga Singh College' && (info.isExamForm || info.isBack);
    });
    return { semester: b.semester ?? null, paper: b.paper, session: b.session || null,
      status: hit ? 'active' : 'waiting', formNeeded: true,
      noticeTitle: hit ? hit.title : null, noticeUrl: hit ? hit.url : null,
      noticeSource: hit ? (hit.source || 'JPU') : null,
      lastDate: hit ? (hit.lastDate || null) : null,
      documents: hit ? (hit.documents || []) : [] };
  });
}

// ---- Form flow helpers ----
// Backend Chrome automation design (README me bhi): company backend me Chrome khulega,
// saved details pehle se bhari jayengi, form SAVE/draft hoga, phir user ko paisa dalne
// ko kaha jayega. Paisa confirm hone par company ki taraf se payment + submit hoga.
// Asli JPU site (jpv.bihar-ums.com) par login OTP/captcha user ka hi lagega —
// wahan automation rukega aur user ko popup jayega; OTP/captcha bypass nahi hoga.
// Notice me mange gaye documents ko user ke saved documents se milao:
// jo save hai wo mat mango, jo save nahi sirf wahi mango.
function documentChecklist(acct, notice) {
  const required = notice?.requiredDocuments?.length
    ? notice.requiredDocuments
    : requiredDocumentsFrom((notice?.title || '') + ' ' + (notice?.detailText || ''));
  const saved = acct.documents || [];
  return required.map(req => {
    const type = REQUIRED_DOC_TYPES.find(d => d.key === req.key);
    const hit = saved.find(doc => type && type.re.test(
      (doc.docType || '') + ' ' + (doc.title || '')));
    return { ...req, saved: !!hit, savedDocId: hit ? hit.id : null,
      savedTitle: hit ? (hit.title || hit.docType) : null };
  });
}
const PRINT_RATE_PER_PAGE = 5; // xerox wala: ₹5/page (user ka rate)
// ---- UPI scanner: admin ki UPI ID se QR automatic banta hai, amount bhara hua ----
const UPI_RE = /^[a-zA-Z0-9._-]{2,}@[a-zA-Z][a-zA-Z0-9]{1,}$/;
function upiUri(amount) {
  if (!db.admin?.upiId) return null;
  let u = 'upi://pay?pa=' + db.admin.upiId
    + '&pn=' + encodeURIComponent(db.admin.upiName || 'JPU Student')
    + '&cu=INR&tn=' + encodeURIComponent('JPU exam form');
  if (amount > 0) u += '&am=' + amount;
  return u;
}
const CRC_TABLE = Array.from({ length: 256 }, (_, n) => {
  let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
  return c >>> 0;
});
function pngChunk(type, data) {
  const len = Buffer.alloc(4); len.writeUInt32BE(data.length);
  const body = Buffer.concat([Buffer.from(type), data]);
  let crc = 0xFFFFFFFF;
  for (const b of body) crc = CRC_TABLE[(crc ^ b) & 0xFF] ^ (crc >>> 8);
  const crcBuf = Buffer.alloc(4); crcBuf.writeUInt32BE((crc ^ 0xFFFFFFFF) >>> 0);
  return Buffer.concat([len, body, crcBuf]);
}
function qrPngDataUrl(text) {
  try {
    const qr = qrcode(0, 'M'); qr.addData(text); qr.make();
    const n = qr.getModuleCount(), scale = 8, margin = 4;
    const size = (n + margin * 2) * scale;
    const rawRows = [];
    for (let y = 0; y < size; y++) {
      const row = Buffer.alloc(1 + size); // filter byte + grayscale pixels
      const my = Math.floor(y / scale) - margin;
      for (let x = 0; x < size; x++) {
        const mx = Math.floor(x / scale) - margin;
        row[1 + x] = (mx >= 0 && my >= 0 && mx < n && my < n && qr.isDark(my, mx)) ? 0 : 255;
      }
      rawRows.push(row);
    }
    const ihdr = Buffer.alloc(13);
    ihdr.writeUInt32BE(size, 0); ihdr.writeUInt32BE(size, 4);
    ihdr[8] = 8; ihdr[9] = 0; // 8-bit grayscale
    const png = Buffer.concat([
      Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
      pngChunk('IHDR', ihdr),
      pngChunk('IDAT', zlib.deflateSync(Buffer.concat(rawRows), { level: 9 })),
      pngChunk('IEND', Buffer.alloc(0))]);
    return 'data:image/png;base64,' + png.toString('base64');
  } catch (e) { console.error('QR banana fail', String(e.message || e)); return null; }
}
function flowView(acct) {
  const f = acct.formFlow || { status: 'not_started' };
  const notice = (db.watch.notices || []).find(n => n.url === f.noticeUrl) || null;
  // Exam fee: notice ke andar se mili fee pehle, warna ₹600 (admin badal sakta hai).
  const examFee = f.examFee ?? notice?.fee
    ?? (process.env.EXAM_FEE ? +process.env.EXAM_FEE : 600);
  // Hamara commission hamesha fee ka 30%.
  const serviceCharge = Math.round(examFee * 0.30);
  // Print haan ho tabhi xerox ka paisa judega; na ho to bilkul nahi.
  const printWanted = f.print?.wanted === true;
  const printPages = Math.max(1, +(f.print?.pages || f.printPages || 4));
  const xeroxCharge = printWanted ? printPages * PRINT_RATE_PER_PAGE : 0;
  const checklist = documentChecklist(acct, notice);
  return { ...f, examFee, serviceCharge, servicePercent: 30,
    printWanted, printPages, printRatePerPage: PRINT_RATE_PER_PAGE, xeroxCharge,
    breakup: { universityFee: examFee, commission: serviceCharge,
      commissionPercent: 30, xerox: xeroxCharge, printPages,
      printRatePerPage: PRINT_RATE_PER_PAGE, printWanted,
      total: examFee + serviceCharge + xeroxCharge },
    total: examFee + serviceCharge + xeroxCharge,
    notice: notice ? { title: notice.title, url: notice.url,
      source: notice.source || 'JPU', lastDate: notice.lastDate || null,
      fee: notice.fee || null, documents: notice.documents || [] } : null,
    documentChecklist: checklist,
    missingDocuments: checklist.filter(d => !d.saved),
    savedDocuments: checklist.filter(d => d.saved),
    // Admin ki UPI lagi ho to scanner amount ke saath automatic banta hai;
    // warna purani upload ki hui QR photo (ho to) dikhti hai.
    scannerDataUrl: db.admin?.upiId
      ? qrPngDataUrl(upiUri(examFee + serviceCharge + xeroxCharge))
      : (acct.scannerDataUrl || null),
    upiId: db.admin?.upiId || null,
    upiName: db.admin?.upiName || null,
    upiUri: upiUri(examFee + serviceCharge + xeroxCharge),
    shops: acct.shops || [], formSite: 'https://jpv.bihar-ums.com/' };
}
function saveUploadedDoc(acct, dataUrl, meta) {
  const m = (dataUrl || '').match(/^data:([\w/+.-]+);base64,(.+)$/s);
  if (!m) return null;
  const ext = m[1] === 'application/pdf' ? '.pdf' : m[1].includes('png') ? '.png' : '.jpg';
  const id = crypto.randomUUID();
  fs.writeFileSync(path.join(FILES, id + ext), Buffer.from(m[2], 'base64'));
  db.files = db.files || {};
  db.files[id + ext] = m[2]; // Supabase ke saath jayega, reset se nahi mitega
  const doc = { id, file: id + ext, mime: m[1], createdAt: Date.now(),
    docType: meta.docType || 'Other', semester: meta.semester ?? null,
    section: meta.semester ? 'semester' : 'personal',
    title: meta.title || meta.docType || 'Document', session: acct.profile?.session || null,
    name: acct.profile?.name || null, rollNumber: acct.profile?.rollNumber || null,
    registrationNumber: acct.profile?.registrationNumber || null, examCentre: null,
    backPapers: [], dob: null, course: acct.profile?.course || null,
    college: acct.profile?.college || null, subjects: [], result: null };
  acct.documents.unshift(doc); saveDb();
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
    if (p === '/api/health') return send(res, 200, { ok: true, app: 'jpu-student',
      docs: Object.values(db.accounts).reduce((n, a) => n + (a.documents || []).length, 0),
      keyRequired: false, googleConfigured: googleConfigured(),
      geminiConfigured: !!(process.env.GEMINI_API_KEY || '').trim(),
      adminConfigured: adminConfigured(), upiConfigured: !!db.admin?.upiId,
      supabaseConfigured: supabaseConfigured(), supabaseOk: supaState.ok,
      supabaseLastSavedAt: supaState.lastSavedAt,
      schedule: { everyHours: 2, lastCheckedAt: db.watch.checkedAt, nextCheckAt: nextSlot(),
        sources: WATCH_SOURCES.map(s => s.source) } });
    if (p === '/api/auth/config') return send(res, 200, { googleConfigured: googleConfigured(),
      clientId: googleConfigured() ? GOOGLE_CLIENT_ID : null });

    // ---- Google login (OAuth): browser me Google account chunein, app me wapas ----
    if (p === '/auth/google/start') {
      if (!googleConfigured()) return send(res, 200,
        '<meta charset="utf-8"><body style="font-family:sans-serif;padding:24px">' +
        '<h2>Google login abhi chalu nahi hua hai</h2>' +
        '<p>Ek baar ka Google setup baki hai. Tab tak app bina PIN ke chalega aur aapka data phone backup me surakshit rahega.</p></body>',
        'text/html; charset=utf-8');
      const state = crypto.randomBytes(16).toString('hex');
      db.oauthStates[state] = { linkCode: url.searchParams.get('code') || null, exp: Date.now() + 10 * 60 * 1000 };
      saveDb();
      const q = new URLSearchParams({ client_id: GOOGLE_CLIENT_ID,
        redirect_uri: PUBLIC_URL + '/auth/google/callback', response_type: 'code',
        scope: 'openid email profile ' + DRIVE_SCOPE, state,
        access_type: 'offline', prompt: 'select_account consent' });
      res.writeHead(302, { Location: 'https://accounts.google.com/o/oauth2/v2/auth?' + q });
      return res.end();
    }
    if (p === '/auth/google/callback') {
      const fail = msg => send(res, 200,
        '<meta charset="utf-8"><body style="font-family:sans-serif;padding:24px"><h2>Login nahi ho paya</h2><p>' +
        msg + '</p><p>Kripya app me wapas jakar dobara prayas karen.</p></body>', 'text/html; charset=utf-8');
      try {
        if (!googleConfigured()) return fail('Google setup baki hai.');
        const gErr = url.searchParams.get('error');
        if (gErr) return fail('Google ne login roka: ' + gErr
          + (gErr === 'access_denied'
            ? ' — anumati nahi mili. App me dobara dabakar anumati den.' : ''));
        const st = db.oauthStates[url.searchParams.get('state') || ''];
        delete db.oauthStates[url.searchParams.get('state') || ''];
        if (!st || st.exp < Date.now()) return fail('Login ka samay khatam ho gaya.');
        const tr = await fetch(OAUTH_API + '/token', { method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({ code: url.searchParams.get('code') || '',
            client_id: GOOGLE_CLIENT_ID, client_secret: GOOGLE_CLIENT_SECRET,
            redirect_uri: PUBLIC_URL + '/auth/google/callback', grant_type: 'authorization_code' }) });
        if (!tr.ok) {
          let detail = '';
          try { const ej = await tr.json(); detail = ej.error || ''; } catch {}
          console.error('Google token exchange fail', tr.status, detail);
          return fail('Google se jawab nahi aaya (wajah: ' + (detail || tr.status) + ').');
        }
        const tj = await tr.json();
        const vr = await fetch(OAUTH_API + '/tokeninfo?id_token=' + encodeURIComponent(tj.id_token || ''));
        if (!vr.ok) return fail('Google pehchan verify nahi hui.');
        const info = await vr.json();
        if (info.aud !== GOOGLE_CLIENT_ID || !info.sub) return fail('Google pehchan sahi nahi hai.');
        const { acct, token } = await finishGoogleLogin(info, st.linkCode, tj.refresh_token || null);
        const back = 'jpustudent://auth?token=' + token +
          '&email=' + encodeURIComponent(acct.googleEmail || '');
        return send(res, 200,
          '<meta charset="utf-8"><body style="font-family:sans-serif;padding:24px">' +
          '<h2>Login ho gaya hai ✓</h2><p>App khul raha hai… na khule to neeche dabayen.</p>' +
          '<p><a href="' + back + '" style="font-size:18px">JPU Student app kholen</a></p>' +
          '<script>location.href=' + JSON.stringify(back) + '</script></body>',
          'text/html; charset=utf-8');
      } catch (e) {
        console.error('Google callback fail', String(e.message || e));
        return fail('Kuch dikkat aa gayi hai (wajah: ' + String(e.message || e) + ').');
      }
    }

    // ---- Native Google popup: app ke andar account chunein, id token yahan verify ----
    if (p === '/api/auth/google-token' && req.method === 'POST') {
      try {
        if (!googleConfigured()) return send(res, 400, { error: 'google-setup-baki' });
        const body = JSON.parse((await readBody(req)).toString() || '{}');
        const vr = await fetch(OAUTH_API + '/tokeninfo?id_token=' + encodeURIComponent(body.idToken || ''));
        if (!vr.ok) return send(res, 401, { error: 'google-pehchan-nahi-hui' });
        const info = await vr.json();
        if (info.aud !== GOOGLE_CLIENT_ID || !info.sub)
          return send(res, 401, { error: 'google-pehchan-sahi-nahi' });
        const { acct, token, restored } = await finishGoogleLogin(info, body.linkToken || null, null);
        return send(res, 200, { token, email: acct.googleEmail, name: acct.googleName,
          restored: restored.restored, restoredDocuments: restored.documents,
          profileDone: !!(acct.profile?.onboarded && acct.profile?.course && acct.profile?.college),
          documents: (acct.documents || []).length,
          driveLinked: !!acct.refreshToken });
      } catch (e) { return send(res, 500, { error: String(e.message || e) }); }
    }
    // ---- Server reset ke baad: phone me rakhi Drive chaabi se backup wapas ----
    if (p === '/api/auth/drive-restore' && req.method === 'POST') {
      try {
        if (!googleConfigured()) return send(res, 400, { error: 'google-setup-baki' });
        const body = JSON.parse((await readBody(req)).toString() || '{}');
        if (!body.refreshToken) return send(res, 400, { error: 'drive-chaabi-nahi' });
        const probe = { refreshToken: body.refreshToken };
        const access = await googleAccessToken(probe);
        if (!access) return send(res, 401, { error: 'drive-chaabi-kaam-nahi-kar-rahi' });
        const ur = await fetch(GOOGLE_API + '/oauth2/v3/userinfo',
          { headers: { Authorization: 'Bearer ' + access } });
        if (!ur.ok) return send(res, 401, { error: 'google-pehchan-nahi-hui' });
        const info = await ur.json();
        if (!info.sub) return send(res, 401, { error: 'google-pehchan-sahi-nahi' });
        const { acct, token, restored } = await finishGoogleLogin(info,
          body.linkToken || null, body.refreshToken);
        return send(res, 200, { token, email: acct.googleEmail, name: acct.googleName,
          restored: restored.restored, restoredDocuments: restored.documents,
          profileDone: !!(acct.profile?.onboarded && acct.profile?.course && acct.profile?.college),
          documents: (acct.documents || []).length, driveLinked: true });
      } catch (e) { return send(res, 500, { error: String(e.message || e) }); }
    }

    const acct = p.startsWith('/api/') ? authAccount(req) : null;
    if (p.startsWith('/api/') && !acct) return send(res, 401, { error: 'login-required' });
    if (p === '/api/auth/me') return send(res, 200,
      { email: acct.googleEmail || null, name: acct.googleName || null,
        googleLinked: !!acct.googleSub, googleConfigured: googleConfigured(),
        isAdmin: isAdmin(acct) });

    // ---- Admin panel: sirf admin email wale login par khulta hai ----
    // Server par check hai; koi aur user admin API ko haath lagaye to 403.
    if (p.startsWith('/api/admin/')) {
      if (!isAdmin(acct)) return send(res, 403,
        { error: 'Ye hissa sirf admin ke liye hai. Kripya admin email se login karen.' });
      if (p === '/api/admin/overview' && req.method === 'GET') {
        const orders = Object.values(db.accounts)
          .filter(a => a.formFlow && a.formFlow.status && a.formFlow.status !== 'not_started')
          .map(a => {
            const fv = flowView(a);
            return { accountId: a.id, name: a.profile?.name || a.googleName || null,
              email: a.googleEmail || null, college: a.profile?.college || null,
              course: a.profile?.course || null, semester: a.profile?.semester || null,
              session: a.profile?.session || null,
              backPapers: (a.profile?.backPapers || []).map(b => b.paper),
              status: fv.status, total: fv.total, breakup: fv.breakup,
              paidAt: fv.paidAt || null, confirmedAt: fv.confirmedAt || null,
              submittedAt: fv.submittedAt || null,
              print: fv.print || null,
              hasScreenshot: !!fv.paymentScreenshotDocId,
              notice: fv.notice };
          })
          .sort((x, y) => (y.paidAt || 0) - (x.paidAt || 0));
        return send(res, 200, {
          watch: { checkedAt: db.watch.checkedAt, nextCheckAt: nextSlot(),
            everyHours: 2, sources: db.watch.sources
              || WATCH_SOURCES.map(x => ({ source: x.source, ok: null,
                   urlsChecked: x.urls.length, urlsOk: 0, noticesFound: 0,
                   error: null, checkedAt: db.watch.checkedAt })),
            notices: (db.watch.notices || []).map(n => ({ title: n.title,
              url: n.url, source: n.source || 'JPU', lastDate: n.lastDate || null,
              fee: n.fee || null })) },
          logs: [...(db.watchLog || [])].reverse().slice(0, 100),
          upi: { upiId: db.admin?.upiId || null, upiName: db.admin?.upiName || null,
            updatedAt: db.admin?.updatedAt || null,
            previewDataUrl: db.admin?.upiId ? qrPngDataUrl(upiUri(0)) : null },
          orders,
          users: Object.values(db.accounts).filter(a => a.googleSub).length });
      }
      if (p === '/api/admin/upi' && req.method === 'POST') {
        const body = JSON.parse((await readBody(req)).toString() || '{}');
        const upiId = String(body.upiId || '').trim();
        if (!UPI_RE.test(upiId)) return send(res, 400,
          { error: 'UPI ID sahi nahi lag rahi. Kripya aisi ID dalen: naam@bank — beech me space na ho.' });
        db.admin = { upiId, upiName: String(body.upiName || '').trim() || null,
          updatedAt: Date.now() };
        watchLog('info', 'Admin', 'UPI ID badli gayi, scanner automatic naya banega');
        saveDb();
        return send(res, 200, { ok: true, upi: { upiId: db.admin.upiId,
          upiName: db.admin.upiName, updatedAt: db.admin.updatedAt,
          previewDataUrl: qrPngDataUrl(upiUri(0)) } });
      }
      if (p === '/api/admin/check-now' && req.method === 'POST') {
        watchLog('info', 'Admin', 'Admin ne abhi check chalaya');
        try { await checkJpuWatch(); } catch (e) {
          watchLog('error', 'System', 'Check fail: ' + String(e.message || e)); }
        saveDb();
        return send(res, 200, { ok: true, checkedAt: db.watch.checkedAt,
          nextCheckAt: nextSlot() });
      }
      const ordMatch = p.match(/^\/api\/admin\/orders\/([\w-]+)\/(confirm-payment|screenshot)$/);
      if (ordMatch) {
        const target = db.accounts[ordMatch[1]];
        if (!target) return send(res, 404, { error: 'Order nahi mila.' });
        if (ordMatch[2] === 'confirm-payment' && req.method === 'POST') {
          const f = target.formFlow || {};
          if (f.status !== 'payment_submitted') return send(res, 400,
            { error: 'Is order me paisa abhi dala nahi gaya hai, confirm nahi ho sakta.' });
          Object.assign(f, { status: 'payment_confirmed', confirmedAt: Date.now() });
          target.formFlow = f;
          watchLog('info', 'Admin', 'Payment confirm hua: '
            + (target.profile?.name || target.googleName || 'student')
            + ' (₹' + flowView(target).total + ')');
          saveDb();
          return send(res, 200, { ok: true, status: f.status });
        }
        if (ordMatch[2] === 'screenshot' && req.method === 'GET') {
          const doc = (target.documents || [])
            .find(d => d.id === target.formFlow?.paymentScreenshotDocId);
          if (!doc) return send(res, 404, { error: 'Screenshot nahi mila.' });
          const fp = path.join(FILES, doc.file);
          if (!fs.existsSync(fp) && db.files && db.files[doc.file]) {
            try { fs.writeFileSync(fp, Buffer.from(db.files[doc.file], 'base64')); } catch {}
          }
          if (!fs.existsSync(fp)) return send(res, 404, { error: 'Screenshot file nahi mili.' });
          return send(res, 200, fs.readFileSync(fp), doc.mime || 'image/jpeg');
        }
      }
      return send(res, 404, { error: 'not-found' });
    }
    if (p === '/api/auth/drive-key' && req.method === 'GET')
      return send(res, 200, { refreshToken: acct.refreshToken || null,
        driveLinked: !!acct.refreshToken });
    if (p === '/api/auth/link-code' && req.method === 'POST') {
      // App apna token ek baar browser login se jodne ke liye bhejta hai
      const auth = String(req.headers.authorization || '');
      const tok = auth.startsWith('Bearer ') ? auth.slice(7).trim() : '';
      return send(res, 200, { url: PUBLIC_URL + '/auth/google/start?code=' + encodeURIComponent(tok) });
    }

    if (p === '/api/classify' && req.method === 'POST') {
      const { image } = JSON.parse((await readBody(req)).toString());
      if (!image || !image.startsWith('data:image/')) return send(res, 400, { error: 'image-required' });
      try { return send(res, 200, await classify(image)); }
      catch (e) { return send(res, 502, { error: 'classify-failed', detail: String(e.message || e) }); }
    }

    if (p === '/api/documents' && req.method === 'GET')
      return send(res, 200, { documents: acct.documents.map(({ file, ...d }) => d) });

    if (p === '/api/documents' && req.method === 'POST') {
      const body = JSON.parse((await readBody(req)).toString());
      // Phone backup se restore: wahi document dobara aaye to duplicate mat banao
      if (body.clientId) { const ex = acct.documents.find(d => d.clientId === body.clientId);
        if (ex) { const { file, ...pub } = ex; return send(res, 200, pub); } }
      const m = (body.dataUrl || '').match(/^data:([\w/+.-]+);base64,(.+)$/s);
      if (!m) return send(res, 400, { error: 'file-required' });
      const ext = m[1] === 'application/pdf' ? '.pdf' : m[1].includes('png') ? '.png' : '.jpg';
      const id = crypto.randomUUID();
      fs.writeFileSync(path.join(FILES, id + ext), Buffer.from(m[2], 'base64'));
      db.files = db.files || {}; db.files[id + ext] = m[2];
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
        failPapers: body.docType === 'Marksheet' && Array.isArray(body.failPapers) ? body.failPapers.slice(0, 10) : [],
        result: body.docType === 'Marksheet' ? (body.result || null) : null };
      acct.documents.unshift(doc); mergeDetails(acct, doc); saveDb();
      const { file, ...pub } = doc; return send(res, 201, pub);
    }

    const docMatch = p.match(/^\/api\/documents\/([\w-]+)(\/file)?$/);
    if (docMatch) {
      const doc = acct.documents.find(d => d.id === docMatch[1]);
      if (!doc) return send(res, 404, { error: 'not-found' });
      if (docMatch[2] && req.method === 'GET') {
        const fp = path.join(FILES, doc.file);
        if (!fs.existsSync(fp) && db.files && db.files[doc.file]) {
          try { fs.writeFileSync(fp, Buffer.from(db.files[doc.file], 'base64')); } catch {}
        }
        if (!fs.existsSync(fp)) return send(res, 404, { error: 'file-missing' });
        return send(res, 200, fs.readFileSync(fp), doc.mime);
      }
      if (req.method === 'PUT') {
        const body = JSON.parse((await readBody(req)).toString());
        for (const k of ['docType','semester','section','title','session','name','rollNumber','registrationNumber','examCentre','backPapers','clientId','result'])
          if (k in body) doc[k] = body[k];
        if (doc.docType !== 'Marksheet') { doc.backPapers = []; doc.result = null; }
        // Is document se bana purana reminder hata kar taaza haalat se dobara banao
        if (acct.profile?.backPapers) {
          const srcIds = [doc.clientId, doc.id].filter(Boolean);
          acct.profile.backPapers = acct.profile.backPapers.filter(b => !srcIds.includes(b.sourceDocId));
        }
        mergeDetails(acct, doc);
        saveDb(); const { file, ...pub } = doc; return send(res, 200, pub);
      }
      if (req.method === 'DELETE') {
        try { fs.unlinkSync(path.join(FILES, doc.file)); } catch {}
        if (db.files) delete db.files[doc.file];
        acct.documents = acct.documents.filter(d => d.id !== doc.id);
        if (acct.profile?.backPapers) {
          const srcIds = [doc.clientId, doc.id].filter(Boolean);
          acct.profile.backPapers = acct.profile.backPapers.filter(b => !srcIds.includes(b.sourceDocId));
        }
        saveDb();
        return send(res, 200, { ok: true });
      }
    }

    if (p === '/api/profile' && req.method === 'GET') return send(res, 200, acct.profile || {});
    if (p === '/api/profile' && req.method === 'PUT') {
      const incoming = JSON.parse((await readBody(req)).toString());
      const oldBacks = acct.profile?.backPapers || [];
      const oldProfile = acct.profile || {};
      acct.profile = { ...oldProfile, ...incoming };
      // Ek baar bhari onboarding jaankari khaali value se kabhi na ude
      for (const k of ['course', 'semester', 'university', 'college', 'session', 'onboarded'])
        if (isEmptyVal(acct.profile[k]) && !isEmptyVal(oldProfile[k]))
          acct.profile[k] = oldProfile[k];
      const merged = [...oldBacks];
      for (const b of (Array.isArray(incoming.backPapers) ? incoming.backPapers : [])) {
        if (!b || !b.paper) continue;
        const ex = merged.find(x => String(x.paper).toLowerCase() === String(b.paper).toLowerCase()
          && (x.semester ?? null) === (b.semester ?? null));
        if (ex) { // phone backup se permission wapas aaye to server par bhi save ho
          if (typeof b.reminderPermission === 'boolean') ex.reminderPermission = b.reminderPermission;
          if (b.consentAt) ex.consentAt = b.consentAt;
          continue;
        }
        if (!merged.some(x => basePaper(x.paper) === basePaper(b.paper)
            && (x.semester ?? null) === (b.semester ?? null)))
          merged.push({ status: 'waiting', formNeeded: true, reminderPermission: null, ...b });
      }
      if (merged.length) acct.profile.backPapers = merged;
      saveDb();
      return send(res, 200, acct.profile);
    }
    if (p === '/api/watch' && req.method === 'GET') {
      const stale = checkDue(); // app khulne par bhi: slot nikal gaya aur check nahi hua to turant check
      if (stale || url.searchParams.get('force')) { try { await checkJpuWatch(); } catch {} }
      const newSet = new Set(db.watch.newUrls || []);
      return send(res, 200, { checkedAt: db.watch.checkedAt, nextCheckAt: nextSlot(),
        notices: (db.watch.notices || []).map(n => {
          const m = matchProfile(acct.profile, n);
          return { ...n, isNew: newSet.has(n.url), matched: m.matched, reasons: m.reasons,
            semester: m.info.semester, sessions: m.info.sessions, isExamForm: m.info.isExamForm,
            isRegistration: m.info.isRegistration, isRelevant: m.info.isRelevant };
        }),
        backPaperReminders: backPaperReminders(acct),
        formSite: 'https://jpv.bihar-ums.com/' });
    }
    // ---- Reminder permission: formal popup me Yes = reminder server me save,
    // No = reminder save nahi hoga. Baar-baar app me nahi dikhaya jayega. ----
    if (p === '/api/reminder-consent' && req.method === 'POST') {
      const body = JSON.parse((await readBody(req)).toString() || '{}');
      const granted = body.granted === true;
      const papers = Array.isArray(body.papers) ? body.papers : [];
      acct.profile = acct.profile || {};
      acct.profile.backPapers = acct.profile.backPapers || [];
      for (const it of papers) {
        const paper = typeof it === 'string' ? it : it?.paper;
        const sem = typeof it === 'string' ? null : (it?.semester ?? null);
        if (!paper) continue;
        let ex = acct.profile.backPapers.find(b =>
          String(b.paper).toLowerCase() === String(paper).toLowerCase()
          && ((b.semester ?? null) === sem || sem == null || b.semester == null));
        if (!ex) { ex = { semester: sem, paper, session: acct.profile.session || null,
          status: 'waiting', formNeeded: true, createdAt: Date.now() };
          acct.profile.backPapers.push(ex); }
        ex.reminderPermission = granted;
        ex.consentAt = Date.now();
        if (sem != null && ex.semester == null) ex.semester = sem;
      }
      saveDb();
      return send(res, 200, { ok: true, granted, backPapers: acct.profile.backPapers });
    }
    // ---- Payment scanner (QR) photo: sirf admin (UPI wala scanner admin panel se) ----
    if (p === '/api/scanner' && req.method === 'POST') {
      if (!isAdmin(acct)) return send(res, 403,
        { error: 'Scanner sirf admin laga sakta hai.' });
      const body = JSON.parse((await readBody(req)).toString() || '{}');
      if (!body.dataUrl || !String(body.dataUrl).startsWith('data:image/'))
        return send(res, 400, { error: 'scanner-photo-chahiye' });
      if (String(body.dataUrl).length > 3 * 1024 * 1024)
        return send(res, 413, { error: 'scanner-photo-bahut-badi-hai' });
      acct.scannerDataUrl = body.dataUrl;
      acct.scannerAt = Date.now();
      saveDb();
      return send(res, 200, flowView(acct));
    }
    // ---- Form flow: save -> paisa -> confirm -> submit -> document -> print ----
    if (p === '/api/form-flow' && req.method === 'GET') return send(res, 200, flowView(acct));
    if (p.startsWith('/api/form-flow/') && req.method === 'POST') {
      const body = JSON.parse((await readBody(req)).toString() || '{}');
      const f = acct.formFlow = acct.formFlow || { status: 'not_started' };
      const act = p.split('/').pop();
      if (act === 'save-details') {
        // Backend me details bhar kar SAVE (draft) — user khud form nahi bharega
        const d = body.details || {};
        for (const k of ['name','rollNumber','registrationNumber','dob','college','subjects','session','course'])
          if (d[k]) acct.profile[k] = d[k];
        if (d.semester) acct.profile.semester = +d.semester;
        const missing = ['name','rollNumber','registrationNumber','dob','college']
          .filter(k => !acct.profile[k]);
        if (missing.length) return send(res, 400, { error: 'details-kam-hain', missing });
        Object.assign(f, { status: 'payment_due', savedAt: Date.now(),
          semester: acct.profile.semester || null,
          backPapers: acct.profile.backPapers || [] });
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'fee') { // asli fee; service charge fee ka 30% khud judta hai
        if (!isAdmin(acct)) return send(res, 403, { error: 'Fee sirf admin bhar sakta hai.' });
        f.examFee = body.examFee === '' || body.examFee == null ? null : +body.examFee;
        delete f.serviceCharge;
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'choice') { // link aane par: "main bhar dun ya aap bharenge?"
        if (body.choice === 'company') {
          // Permission mil gayi. Pehle notice ke documents saved se milao:
          // missing ho to sirf wahi mango; poore hon to print poochho,
          // uske baad scanner/payment.
          Object.assign(f, { choice: 'company', noticeUrl: body.noticeUrl || f.noticeUrl || null,
            savedAt: f.savedAt || Date.now(),
            semester: acct.profile.semester || f.semester || null,
            backPapers: (acct.profile.backPapers || []).filter(b => b.reminderPermission === true) });
          if (!['payment_submitted','payment_confirmed','submitted','document_added','completed'].includes(f.status)) {
            const missing = flowView(acct).missingDocuments;
            f.status = missing.length ? 'documents_needed' : 'print_ask';
          }
        } else if (body.choice === 'self') {
          Object.assign(f, { choice: 'self', noticeUrl: body.noticeUrl || null, choiceAt: Date.now() });
        } else return send(res, 400, { error: 'choice-chahiye' });
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'payment') { // user: "Maine paisa daal diya" (+ screenshot)
        if (!['payment_due','payment_submitted'].includes(f.status))
          return send(res, 400, { error: 'pehle-details-save-karo' });
        if (body.screenshotDataUrl) {
          const doc = saveUploadedDoc(acct, body.screenshotDataUrl,
            { docType: 'Payment Slip', semester: f.semester || acct.profile.semester || null,
              title: 'Form payment screenshot' });
          if (doc) f.paymentScreenshotDocId = doc.id;
        }
        Object.assign(f, { status: 'payment_submitted', paidAt: Date.now() });
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'confirm-payment') { // paisa confirm admin kare tab aage
        if (!isAdmin(acct)) return send(res, 403,
          { error: 'Paisa sirf admin confirm kar sakta hai.' });
        if (f.status !== 'payment_submitted')
          return send(res, 400, { error: 'paisa-abhi-dala-nahi-gaya' });
        Object.assign(f, { status: 'payment_confirmed', confirmedAt: Date.now() });
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'submit') { // payment confirm ke baad company payment + submit
        if (!isAdmin(acct)) return send(res, 403, { error: 'Submit sirf admin mark kar sakta hai.' });
        if (!['payment_confirmed','submitted'].includes(f.status))
          return send(res, 400, { error: 'pehle-paisa-confirm-ho' });
        f.submittedAt = f.submittedAt || Date.now();
        f.status = 'submitted';
        if (body.receiptDataUrl) {
          const doc = saveUploadedDoc(acct, body.receiptDataUrl,
            { docType: 'Exam Form', semester: f.semester || acct.profile.semester || null,
              title: body.receiptTitle || 'Exam form receipt / acknowledgement' });
          if (doc) { f.receiptDocId = doc.id; f.status = 'document_added'; f.documentAt = Date.now(); }
        }
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'receipt') { // submit ke baad receipt semester folder me
        if (!isAdmin(acct)) return send(res, 403, { error: 'Receipt sirf admin add kar sakta hai.' });
        if (!['submitted','document_added'].includes(f.status))
          return send(res, 400, { error: 'pehle-submit-ho' });
        const doc = saveUploadedDoc(acct, body.receiptDataUrl,
          { docType: 'Exam Form', semester: f.semester || acct.profile.semester || null,
            title: body.receiptTitle || 'Exam form receipt / acknowledgement' });
        if (!doc) return send(res, 400, { error: 'file-required' });
        Object.assign(f, { receiptDocId: doc.id, status: 'document_added', documentAt: Date.now() });
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'documents-done') { // missing document upload ho gaya, phir se milao
        const missing = flowView(acct).missingDocuments;
        if (missing.length) return send(res, 400,
          { error: 'documents-abhi-kam-hain', missingDocuments: missing });
        if (f.status === 'documents_needed') f.status = 'print_ask';
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'print') { // print/paper chahiye? college ke paas shop par milega
        f.print = { wanted: !!body.wanted, date: body.wanted ? (body.date || null) : null,
          pages: Math.max(1, +(body.pages || f.print?.pages || 4)),
          shopId: body.shopId || null, askedAt: Date.now() };
        // Payment se pehle print poochha gaya ho to ab scanner/payment ki baari.
        // Print na ho to xerox ka paisa total me nahi judega (flowView).
        if (f.status === 'print_ask') f.status = 'payment_due';
        else if (f.status === 'document_added') f.status = 'completed';
        saveDb(); return send(res, 200, flowView(acct));
      }
      if (act === 'restore') { // server reset ke baad phone backup se status wapas
        const ok = ['documents_needed','print_ask','payment_due','payment_submitted','payment_confirmed','submitted','document_added','completed'];
        if (f.status === 'not_started' && body.flow && ok.includes(body.flow.status)) {
          const { shops, examFee, serviceCharge, total, formSite, breakup,
            documentChecklist, missingDocuments, savedDocuments, notice, ...rest } = body.flow;
          acct.formFlow = rest;
          if (Array.isArray(shops) && shops.length && !(acct.shops || []).length) acct.shops = shops;
          saveDb();
        }
        return send(res, 200, flowView(acct));
      }
      if (act === 'reset') { // test ke liye
        acct.formFlow = { status: 'not_started' }; saveDb(); return send(res, 200, flowView(acct));
      }
      return send(res, 404, { error: 'not-found' });
    }
    if (p === '/api/shops' && req.method === 'POST') { // print shop admin add karega
      if (!isAdmin(acct)) return send(res, 403, { error: 'Shop sirf admin add kar sakta hai.' });
      const body = JSON.parse((await readBody(req)).toString() || '{}');
      if (!body.name) return send(res, 400, { error: 'shop-naam-chahiye' });
      const shop = { id: crypto.randomUUID(), name: body.name, area: body.area || '',
        phone: body.phone || '', createdAt: Date.now() };
      acct.shops = acct.shops || []; acct.shops.push(shop); saveDb();
      return send(res, 201, flowView(acct));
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
process.on('SIGTERM', async () => { try { await supaSaveNow(); } catch {} process.exit(0); });
supaLoad().finally(() => {
  server.listen(PORT, () => console.log('JPU Student server on', PORT,
    supabaseConfigured() ? '(Supabase permanent data)' : '(local data)'));
});
