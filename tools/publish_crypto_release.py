#!/usr/bin/env python3
"""Crypto lecture videos ko GitHub Release par rakho (Botany jaisi hosting).

Botany lectures GitHub Release assets se chalte hain (release-assets CDN).
Crypto videos raw.githubusercontent branch file se the — phone par video
kaali screen par atka raha, koi error bhi nahi. Isliye crypto videos bhi
wahi Release hosting par le jao aur manifest ke video URL badal do.

CI me chalta hai: GH_TOKEN env me checkout wala token, pehla argument
crypto-videos branch ke worktree ka path (jisme crypto-*.mp4 + manifest.json).
Manifest v=4 karke wahi file badal deta hai; branch push build-apk.sh karta hai.
"""
import json
import os
import sys
import urllib.request
import urllib.error

REPO = "jackwatson7070-pixel/jpu-student-app"
TAG = "crypto-videos-v1"
TOKEN = os.environ.get("GH_TOKEN", "")
BASE = f"https://github.com/{REPO}/releases/download/{TAG}/"


def api(method, url, data=None, ctype="application/json"):
    req = urllib.request.Request(url, method=method, data=data)
    req.add_header("Authorization", "Bearer " + TOKEN)
    req.add_header("Accept", "application/vnd.github+json")
    if data is not None:
        req.add_header("Content-Type", ctype)
    with urllib.request.urlopen(req, timeout=120) as r:
        body = r.read()
        return json.loads(body) if body else {}


def main():
    workdir = sys.argv[1]
    if not TOKEN:
        print("GH_TOKEN nahi mila, release publish skip")
        return 1
    # Release banao ya purana lo
    try:
        rel = api("GET", f"https://api.github.com/repos/{REPO}/releases/tags/{TAG}")
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise
        rel = api("POST", f"https://api.github.com/repos/{REPO}/releases",
                  json.dumps({"tag_name": TAG, "name": "Crypto lecture videos",
                              "body": "Crypto Learning Chapters ke video lectures"}).encode())
    rel_id = rel["id"]
    existing = {a["name"]: a["id"] for a in rel.get("assets", [])}
    files = sorted(f for f in os.listdir(workdir)
                   if f.startswith("crypto-") and f.endswith(".mp4"))
    print(f"release {TAG}: {len(files)} videos upload kar raha hu")
    for name in files:
        if name in existing:
            api("DELETE",
                f"https://api.github.com/repos/{REPO}/releases/assets/{existing[name]}")
        path = os.path.join(workdir, name)
        with open(path, "rb") as fh:
            data = fh.read()
        up = (f"https://uploads.github.com/repos/{REPO}/releases/{rel_id}"
              f"/assets?name={name}")
        api("POST", up, data, "video/mp4")
        print("uploaded", name, len(data))
    # Manifest ke video URL release wale karo, v=4
    mpath = os.path.join(workdir, "manifest.json")
    manifest = json.load(open(mpath))
    for ch in manifest.get("chapters", []):
        ch["video"] = BASE + f"crypto-{ch['n']:02d}.mp4"
    manifest["v"] = 4
    json.dump(manifest, open(mpath, "w"), ensure_ascii=False, indent=1)
    print("manifest v4 taiyaar, video URL release wale")
    return 0


if __name__ == "__main__":
    sys.exit(main())
