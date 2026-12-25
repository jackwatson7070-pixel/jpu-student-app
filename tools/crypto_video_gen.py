#!/usr/bin/env python3
"""Crypto lecture video generator: Botany-style slides + Hindi narration,
line highlight synced to actual per-sentence audio timing."""
import asyncio, hashlib, json, os, random, re, subprocess, sys
from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.environ.get("CRYPTO_VIDEO_OUT", os.path.join(ROOT, "crypto-videos"))
CACHE = os.path.join(OUT, ".tts-cache")
W, H = 1280, 720
BG = (10, 26, 48); PANEL = (16, 40, 72); AMBER = (245, 158, 11)
WHITE = (255, 255, 255); DIM = (170, 185, 210); GREEN = (34, 197, 94); RED = (239, 68, 68)

def font(sz, bold=False):
    names = ["NotoSansDevanagari-Bold.ttf" if bold else "NotoSansDevanagari-Regular.ttf",
             "NotoSans-Bold.ttf" if bold else "NotoSans-Regular.ttf"]
    for base in ["/usr/share/fonts/truetype/noto/", "/usr/share/fonts/truetype/dejavu/"]:
        for n in names:
            p = base + n
            if os.path.exists(p):
                return ImageFont.truetype(p, sz)
    return ImageFont.load_default()

F_TITLE, F_HEAD, F_BODY, F_SMALL = font(46, True), font(36, True), font(31), font(24)
F_BODY_B = font(31, True)


_LAT = {}
def _lat_font(sz, bold):
    if (sz, bold) not in _LAT:
        _LAT[(sz, bold)] = font(sz, bold)  # placeholder replaced below
    return _LAT[(sz, bold)]
def _is_lat(ch):
    return ord(ch) < 0x900
def _runs(text):
    runs, cur, lat = [], "", None
    for ch in text:
        l = _is_lat(ch)
        if lat is None or l == lat:
            cur += ch; lat = l
        else:
            runs.append((cur, lat)); cur, lat = ch, l
    if cur: runs.append((cur, lat))
    return runs
def _font_for(fnt, lat):
    if not lat: return fnt
    sz = fnt.size
    bold = "Bold" in str(getattr(fnt, "path", ""))
    key = (sz, bold)
    if key not in _LAT:
        name = "NotoSans-Bold.ttf" if bold else "NotoSans-Regular.ttf"
        _LAT[key] = ImageFont.truetype("/usr/share/fonts/truetype/noto/" + name, sz)
    return _LAT[key]
def TL(d, text, fnt):
    return sum(d.textlength(r, font=_font_for(fnt, lat)) for r, lat in _runs(text))
def T(d, xy, text, fnt, fill):
    if "\n" in text:
        for i, part in enumerate(text.split("\n")):
            T(d, (xy[0], xy[1] + i * (fnt.size + 14)), part, fnt, fill)
        return
    x, y = xy
    for r, lat in _runs(text):
        f = _font_for(fnt, lat)
        d.text((x, y), r, font=f, fill=fill)
        x += d.textlength(r, font=f)

def wrap(draw, text, fnt, maxw):
    words, lines, cur = text.split(), [], ""
    for w in words:
        t = (cur + " " + w).strip()
        if TL(draw, t, fnt) <= maxw or not cur:
            cur = t
        else:
            lines.append(cur); cur = w
    if cur: lines.append(cur)
    return lines

def sentences(text):
    parts = re.split(r"(?<=[।!?])\s+", text.strip())
    out = []
    for p in parts:
        p = p.strip()
        if not p: continue
        # split very long sentences at commas for slide fit
        while len(p.split()) > 26:
            cut = p.rfind(",", 0, len(p)//2 + 40)
            if cut < 20: break
            out.append(p[:cut+1].strip()); p = p[cut+1:].strip()
        if p: out.append(p)
    return out

# ---------- diagrams ----------
def diagram(draw, kind, x, y, w, h, seed):
    draw.rounded_rectangle([x, y, x+w, y+h], 16, fill=PANEL, outline=(50, 80, 120), width=2)
    rnd = random.Random(seed)
    px, py, pw, ph = x+24, y+54, w-48, h-90
    label = {"candle":"Candlestick Chart","trend":"Trend","support":"Support / Resistance",
             "volume":"Volume","risk":"Risk हिसाब","rules":"Funded Rules","plan":"Trading Plan",
             "diary":"Trade Diary","generic":"Chart"}.get(kind, "Chart")
    T(draw, (x+24, y+14), label, font(25, True), AMBER)
    if kind == "risk":
        rows = [("Account", "$10,000"), ("1% Risk", "$100"), ("Stop-loss", "पहले तय"),
                ("Target 1:2", "$200"), ("Max trades", "रोज़ 2")]
        for i, (a, b) in enumerate(rows):
            yy = py + i*52
            T(draw, (px, yy), a, F_SMALL, DIM)
            T(draw, (px+pw-150, yy), b, font(25, True), WHITE)
            draw.line([px, yy+38, px+pw, yy+38], fill=(50,80,120), width=1)
        return
    if kind == "rules":
        rows = [("Profit Target", "8–10%"), ("Daily Loss", "3–5%"), ("Max Loss", "10%"),
                ("Profit Split", "80%+"), ("नियम तोड़ा", "Account बंद")]
        for i, (a, b) in enumerate(rows):
            yy = py + i*52
            T(draw, (px, yy), a, F_SMALL, DIM)
            T(draw, (px+pw-150, yy), b, font(25, True), WHITE)
            draw.line([px, yy+38, px+pw, yy+38], fill=(50,80,120), width=1)
        return
    if kind in ("plan", "diary"):
        items = ["- Entry नियम", "- Stop-loss", "- Position size", "- रोज़ की limit", "- Diary में लिखना"]
        for i, t in enumerate(items):
            T(draw, (px, py + i*54), t, font(27), WHITE)
        return
    # price series
    n = 18; price = 0.45; pts = []
    drift = 0.012 if kind == "trend" else 0.0
    for i in range(n):
        price = max(0.12, min(0.88, price + drift + rnd.uniform(-0.09, 0.09)))
        pts.append(price)
    lo_v, hi_v = min(pts), max(pts)
    def Y(v): return py + ph - ((v-lo_v)/max(0.01,(hi_v-lo_v))*0.8+0.1)*ph
    if kind == "support":
        for v, c, t in [(0.78, RED, "Resistance"), (0.25, GREEN, "Support")]:
            draw.line([px, Y(v), px+pw, Y(v)], fill=c, width=3)
            T(draw, (px+6, Y(v)-30), t, font(22, True), c)
    if kind == "trend":
        draw.line([px, Y(pts[0])-10, px+pw, Y(pts[-1])-10], fill=AMBER, width=3)
        T(draw, (px+pw-150, Y(pts[-1])-52), "Uptrend", font(23, True), AMBER)
    cw = pw / n
    for i, v in enumerate(pts):
        o = pts[i-1] if i else v - 0.03
        hi, lo = max(o, v) + rnd.uniform(0.01, 0.05), min(o, v) - rnd.uniform(0.01, 0.05)
        cx = px + i*cw + cw/2
        col = GREEN if v >= o else RED
        draw.line([cx, Y(hi), cx, Y(lo)], fill=col, width=3)
        draw.rectangle([cx-cw*0.32, Y(max(o, v)), cx+cw*0.32, Y(min(o, v))], fill=col)
        if kind == "volume":
            vh = rnd.uniform(0.1, 0.45) * ph * 0.5
            draw.rectangle([cx-cw*0.32, py+ph-vh, cx+cw*0.32, py+ph], fill=(90, 130, 190))

KIND = {1:"generic",2:"generic",3:"candle",4:"trend",5:"support",6:"trend",7:"volume",
        8:"candle",9:"risk",10:"risk",11:"risk",12:"rules",13:"trend",14:"candle",
        15:"diary",16:"diary",17:"support",18:"generic",19:"generic",20:"diary",
        21:"rules",22:"rules",23:"plan",24:"rules",25:"plan",26:"plan",27:"plan",
        28:"diary",29:"diary",30:"rules"}

def slide(ch, heading, lines, active_idx, kind, seed):
    img = Image.new("RGB", (W, H), BG); d = ImageDraw.Draw(img)
    d.rectangle([0, 0, W, 64], fill=(7, 18, 36))
    T(d, (36, 14), f"Crypto Learning · Chapter {ch['n']} · Week {ch['week']}",
           font(25, True), AMBER)
    T(d, (36, 82), heading, F_HEAD, WHITE)
    d.line([36, 138, 700, 138], fill=AMBER, width=4)
    y = 162
    for i, (text, wrapped) in enumerate(lines):
        active = (i == active_idx)
        for ln in wrapped:
            T(d, (44, y), ln, F_BODY_B if active else F_BODY,
                   WHITE if active else DIM)
            if active:
                tw = TL(d, ln, F_BODY_B)
                d.line([44, y+42, 44+tw, y+42], fill=AMBER, width=4)
            y += 46
        y += 14
    diagram(d, kind, 820, 160, 424, 430, seed)
    T(d, (36, H-42), "Crypto Learning Chapters · JPU Student", font(20), (110,130,165))
    return img

def title_slide(ch):
    img = Image.new("RGB", (W, H), BG); d = ImageDraw.Draw(img)
    T(d, (60, 120), f"WEEK {ch['week']} · CHAPTER {ch['n']}", font(30, True), AMBER)
    y = 190
    for ln in wrap(d, ch["title"], F_TITLE, 1120):
        T(d, (60, y), ln, F_TITLE, WHITE); y += 64
    diagram(d, KIND.get(int(ch["n"]), "generic"), 60, y+30, 560, 300, int(ch["n"])*7)
    T(d, (660, y+90), "आसान Hindi में\nzero level से", font(34, True), DIM)
    return img

# ---------- TTS ----------
_PIPER = None
def tts_sync(text, path):
    if os.path.exists(path) and os.path.getsize(path) > 1000:
        return
    if os.environ.get("CRYPTO_TTS") == "piper":
        global _PIPER
        if _PIPER is None:
            from piper import PiperVoice
            _PIPER = PiperVoice.load(os.environ.get(
                "PIPER_MODEL", "hi_IN-pratham-medium.onnx"))
        import wave
        wav = path + ".wav"
        from piper import SynthesisConfig
        with wave.open(wav, "wb") as wf:
            _PIPER.synthesize_wav(text, wf, syn_config=SynthesisConfig(length_scale=1.18))
        subprocess.run(["ffmpeg", "-y", "-v", "error", "-i", wav,
                        "-codec:a", "libmp3lame", "-q:a", "5", path], check=True)
        os.remove(wav)
        return
    from gtts import gTTS
    for attempt in range(5):
        try:
            gTTS(text, lang="hi").save(path)
            if os.path.getsize(path) > 1000: return
        except Exception as e:
            print("tts retry", attempt, e, flush=True)
            import time; time.sleep(3 * (attempt + 1))
    raise RuntimeError("TTS failed: " + text[:60])

def _tts_pair(tp):
    tts_sync(tp[0], tp[1])

def dur(path):
    r = subprocess.run(["ffprobe", "-v", "quiet", "-show_entries", "format=duration",
                        "-of", "csv=p=0", path], capture_output=True, text=True)
    return float(r.stdout.strip())

async def build(ch):
    n = int(ch["n"]); kind = KIND.get(n, "generic")
    work = os.path.join(OUT, f".work-{n:02d}"); os.makedirs(work, exist_ok=True)
    os.makedirs(CACHE, exist_ok=True)
    # segments: (spoken_text, image_builder)
    segs = []
    segs.append((f"Chapter {n}. {ch['title']}", lambda: title_slide(ch)))
    dummy = ImageDraw.Draw(Image.new("RGB", (10, 10)))
    for si, sec in enumerate(ch["sections"]):
        sents = sentences(sec["t"])
        chunks, cur, cur_lines = [], [], 0
        for s in sents:
            wl = wrap(dummy, s, F_BODY_B, 720)
            if cur and cur_lines + len(wl) > 7:
                chunks.append(cur); cur, cur_lines = [], 0
            cur.append((s, wl)); cur_lines += len(wl)
        if cur: chunks.append(cur)
        for chunk in chunks:
            for idx, (s, wl) in enumerate(chunk):
                segs.append((s, (lambda c=chunk, i=idx, h=sec["h"], sd=n*100+si:
                                 slide(ch, h, c, i, kind, sd))))
    # key points + questions
    kp = [(p, wrap(dummy, "- " + p, F_BODY_B, 720)) for p in ch["keyPoints"]]
    for idx, (p, wl) in enumerate(kp):
        segs.append((p, (lambda i=idx: slide(ch, "याद रखने की बातें", kp, i, kind, n*100+50))))
    qs = [(q, wrap(dummy, f"{i+1}. {q}", F_BODY_B, 720)) for i, q in enumerate(ch["questions"])]
    for idx, (q, wl) in enumerate(qs):
        segs.append((q, (lambda i=idx: slide(ch, "अपने आप से सवाल पूछिए", qs, i, kind, n*100+60))))
    # TTS all
    paths = []
    for text, _ in segs:
        h = hashlib.sha1(text.encode()).hexdigest()[:20]
        paths.append(os.path.join(CACHE, h + ".mp3"))
    from concurrent.futures import ThreadPoolExecutor, ProcessPoolExecutor
    pairs = list(zip([t for t, _ in segs], paths))
    if os.environ.get("CRYPTO_TTS") == "piper":
        with ProcessPoolExecutor(max_workers=4) as ex:
            list(ex.map(_tts_pair, pairs))
    else:
        with ThreadPoolExecutor(max_workers=16) as ex:
            list(ex.map(lambda tp: tts_sync(tp[0], tp[1]), pairs))
    # images + concat lists
    img_list, aud_list = [], []
    for i, ((text, maker), mp3) in enumerate(zip(segs, paths)):
        img_path = os.path.join(work, f"{i:03d}.jpg")
        maker().save(img_path, quality=82)
        img_list.append((img_path, dur(mp3)))
        aud_list.append(mp3)
    with open(os.path.join(work, "imgs.txt"), "w") as f:
        for p, dd in img_list:
            f.write(f"file '{p}'\nduration {dd:.3f}\n")
        f.write(f"file '{img_list[-1][0]}'\n")
    with open(os.path.join(work, "auds.txt"), "w") as f:
        for p in aud_list:
            f.write(f"file '{p}'\n")
    out_mp4 = os.path.join(OUT, f"crypto-{n:02d}.mp4")
    subprocess.run(["ffmpeg", "-y", "-v", "error",
                    "-f", "concat", "-safe", "0", "-i", os.path.join(work, "imgs.txt"),
                    "-f", "concat", "-safe", "0", "-i", os.path.join(work, "auds.txt"),
                    # Botany videos jaisa format: 10fps, limited-range yuv420p.
                    # Pehle 2fps + full-range yuvj420p banta tha (JPEG images ka
                    # range aage badh jata tha) — Redmi par sirf black screen
                    # dikhta tha, audio chalta rehta tha.
                    "-vf", "fps=10,scale=in_range=pc:out_range=tv,format=yuv420p",
                    "-c:v", "libx264", "-profile:v", "high", "-level", "3.1",
                    "-preset", "veryfast", "-crf", "28", "-g", "50",
                    "-c:a", "aac", "-b:a", "64k", "-ac", "2", "-ar", "48000",
                    "-movflags", "+faststart", "-shortest", out_mp4], check=True)
    total = dur(out_mp4)
    print(f"chapter {n}: {total:.0f}s {os.path.getsize(out_mp4)//1024}KB segs={len(segs)}", flush=True)
    return {"n": n, "durationSec": round(total), "file": f"crypto-{n:02d}.mp4"}

async def main():
    chapters = json.load(open(os.path.join(ROOT, "public", "crypto.json")))
    want = [int(x) for x in sys.argv[1:]] or list(range(1, 31))
    os.makedirs(OUT, exist_ok=True)
    results = []
    for ch in chapters:
        if int(ch["n"]) in want:
            results.append(await build(ch))
    meta_path = os.path.join(OUT, "durations.json")
    meta = {}
    if os.path.exists(meta_path):
        meta = {r["n"]: r for r in json.load(open(meta_path))}
    for r in results: meta[r["n"]] = r
    json.dump([meta[k] for k in sorted(meta)], open(meta_path, "w"), ensure_ascii=False, indent=1)
    base = os.environ.get("CRYPTO_VIDEO_BASE",
        "https://github.com/jackwatson7070-pixel/jpu-student-app/releases/download/crypto-videos-v1/")
    manifest = []
    old_path = os.environ.get("OLD_MANIFEST", "")
    if old_path and os.path.exists(old_path):
        try:
            for e in json.load(open(old_path)).get("chapters", []):
                if e["n"] not in meta:
                    manifest.append(e)
        except Exception:
            pass
    for ch in chapters:
        n = int(ch["n"])
        if n in meta:
            manifest.append({"n": n, "week": int(ch["week"]), "title": ch["title"],
                             "durationSec": meta[n]["durationSec"],
                             "video": base + meta[n]["file"]})
    manifest.sort(key=lambda e: e["n"])
    json.dump({"v": 3, "chapters": manifest}, open(os.path.join(OUT, "manifest.json"), "w"),
              ensure_ascii=False, indent=1)
    print("DONE", results)

if __name__ == "__main__":
    asyncio.run(main())
