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
const saveDb = () => fs.writeFileSync(DBF, JSON.stringify(db));
const ACCESS_KEY = process.env.APP_ACCESS_KEY || '';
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
const authed = req => !ACCESS_KEY || req.headers['x-access-key'] === ACCESS_KEY;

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
Never invent values you cannot read; use null. If image is too blurry to read reliably set readable=false and confidence low.`;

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
          return JSON.parse(t.replace(/```json|```/g, '').trim());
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
      return JSON.parse(match[0]);
    } catch (e) { lastErr = String(e.message || e); }
  }
  throw new Error(geminiErr || ('Pehchan nahi hui (' + lastErr + ') — photo saaf karke dobara try karo'));
}


// Document se nikli details profile me yaad rakho — agli baar form me khud bharegi
function mergeDetails(src) {
  const prof = db.profile = db.profile || {};
  for (const k of ['name','rollNumber','registrationNumber','dob','college','session','examCentre'])
    if (src[k] && !prof[k]) prof[k] = src[k];
  if (src.course && !prof.course) prof.course = src.course;
  if (Array.isArray(src.subjects) && src.subjects.length && !prof.subjects)
    prof.subjects = src.subjects.join(', ');
  if (Array.isArray(src.backPapers) && src.backPapers.length) {
    prof.backPapers = prof.backPapers || [];
    for (const paper of src.backPapers)
      if (!prof.backPapers.some(b => b.paper === paper && b.semester === (src.semester ?? null)))
        prof.backPapers.push({ semester: src.semester ?? null, paper, formNeeded: true });
  }
  if (src.result) prof.lastResult = src.result;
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
setInterval(() => { checkJpuWatch().catch(() => {}); }, 6 * 60 * 60 * 1000);

const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://x');
    const p = url.pathname;

    if (p === '/api/health') return send(res, 200, { ok: true, app: 'jpu-student', docs: db.documents.length, keyRequired: !!ACCESS_KEY, geminiConfigured: !!(process.env.GEMINI_API_KEY || '').trim() });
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
      const m = (body.dataUrl || '').match(/^data:([\w/+.-]+);base64,(.+)$/s);
      if (!m) return send(res, 400, { error: 'file-required' });
      const ext = m[1] === 'application/pdf' ? '.pdf' : m[1].includes('png') ? '.png' : '.jpg';
      const id = crypto.randomUUID();
      fs.writeFileSync(path.join(FILES, id + ext), Buffer.from(m[2], 'base64'));
      const doc = { id, file: id + ext, mime: m[1], createdAt: Date.now(),
        docType: body.docType || 'Other', semester: body.semester ?? null,
        section: body.section || (body.semester ? 'semester' : 'personal'),
        title: body.title || body.docType || 'Document', session: body.session || null,
        name: body.name || null, rollNumber: body.rollNumber || null,
        registrationNumber: body.registrationNumber || null, examCentre: body.examCentre || null,
        backPapers: Array.isArray(body.backPapers) ? body.backPapers : [],
        dob: body.dob || null, course: body.course || null, college: body.college || null,
        subjects: Array.isArray(body.subjects) ? body.subjects : [], result: body.result || null };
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
        for (const k of ['docType','semester','section','title','session','name','rollNumber','registrationNumber','examCentre','backPapers'])
          if (k in body) doc[k] = body[k];
        saveDb(); const { file, ...pub } = doc; return send(res, 200, pub);
      }
      if (req.method === 'DELETE') {
        try { fs.unlinkSync(path.join(FILES, doc.file)); } catch {}
        db.documents = db.documents.filter(d => d.id !== doc.id); saveDb();
        return send(res, 200, { ok: true });
      }
    }

    if (p === '/api/profile' && req.method === 'GET') return send(res, 200, db.profile || {});
    if (p === '/api/profile' && req.method === 'PUT') {
      db.profile = { ...(db.profile || {}), ...JSON.parse((await readBody(req)).toString()) }; saveDb();
      return send(res, 200, db.profile);
    }
    if (p === '/api/watch' && req.method === 'GET') {
      const stale = !db.watch.checkedAt || Date.now() - db.watch.checkedAt > 6 * 60 * 60 * 1000;
      if (stale || url.searchParams.get('force')) { try { await checkJpuWatch(); } catch {} }
      const newSet = new Set(db.watch.newUrls || []);
      return send(res, 200, { checkedAt: db.watch.checkedAt,
        notices: (db.watch.notices || []).map(n => ({ ...n, isNew: newSet.has(n.url) })),
        formSite: 'https://jpv.bihar-ums.com/' });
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
