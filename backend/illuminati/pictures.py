"""Pictures a model makes with its own plan's image tool (for example Codex on a paid ChatGPT plan, or
Antigravity on a Google AI plan). Standard library only.

The model runs exactly as its safety tests vouch for (same command, same restrictions). Whatever picture its
CLI produced is collected afterwards: image files that appeared in its empty work folder or under its own home
folders during the call, or an image carried inside its JSON output. Only real PNG/JPEG/WebP files are kept,
copied into ~/.illuminati/attachments/generated/ for the app. Nothing is downloaded from the network here.
"""
import base64
import json
import os
import re
import shutil
import time

HOME = os.path.expanduser("~")
OUT_ROOT = os.path.join(HOME, ".illuminati", "attachments", "generated")
EXT = (".png", ".jpg", ".jpeg", ".webp")
MAX_BYTES = 15 * 1024 * 1024
MAX_PICTURES = 4
SKIP = {"node_modules", ".npm", ".illuminati", "proc", "sys", "dev", ".git", "site-packages", "lib", "share"}
B64_START = ("iVBORw0KGgo", "/9j/", "UklGR", "data:image/png;base64,", "data:image/jpeg;base64,",
             "data:image/webp;base64,")


def kind(data):
    """'png', 'jpg' or 'webp' when the bytes really are a picture, else None."""
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "png"
    if data[:3] == b"\xff\xd8\xff":
        return "jpg"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "webp"
    return None


def new_files(roots, since, depth=6, limit=20000):
    """Picture files changed at or after `since` under the given folders (newest first)."""
    found, seen = [], 0
    for root in roots:
        if not os.path.isdir(root):
            continue
        base = root.rstrip(os.sep).count(os.sep)
        for d, dirs, files in os.walk(root):
            dirs[:] = [x for x in dirs if x not in SKIP and d.count(os.sep) - base < depth]
            for f in files:
                seen += 1
                if seen > limit:
                    break
                if not f.lower().endswith(EXT):
                    continue
                p = os.path.join(d, f)
                try:
                    st = os.stat(p)
                except OSError:
                    continue
                if st.st_mtime >= since and 1000 < st.st_size <= MAX_BYTES and not os.path.islink(p):
                    found.append((st.st_mtime, p))
    return [p for _, p in sorted(found, reverse=True)]


def from_output(stdout):
    """Pictures carried in a CLI's JSON output as base64 (any field, any depth)."""
    blobs = []

    def walk(v):
        if isinstance(v, dict):
            for x in v.values():
                walk(x)
        elif isinstance(v, list):
            for x in v:
                walk(x)
        elif isinstance(v, str) and len(v) > 2000 and v.startswith(B64_START):
            raw = v.split(",", 1)[1] if v.startswith("data:") else v
            try:
                data = base64.b64decode(re.sub(r"\s+", "", raw), validate=False)
            except ValueError:
                return
            if kind(data) and len(data) <= MAX_BYTES:
                blobs.append(data)
    for line in (stdout or "").splitlines():
        line = line.strip()
        if line.startswith("{") or line.startswith("["):
            try:
                walk(json.loads(line))
            except ValueError:
                pass
    return blobs


def keep(paths, blobs, run_id, agent):
    """Copies real pictures into the app's folder; returns their paths (at most MAX_PICTURES)."""
    out_dir = os.path.join(OUT_ROOT, re.sub(r"[^A-Za-z0-9_-]", "", run_id or "run"))
    os.makedirs(out_dir, exist_ok=True)
    saved, n = [], 0
    for item in list(paths) + list(blobs):
        if len(saved) >= MAX_PICTURES:
            break
        try:
            if isinstance(item, bytes):
                data = item
            else:
                with open(item, "rb") as f:
                    data = f.read(MAX_BYTES + 1)
        except OSError:
            continue
        k = kind(data)
        if not k or len(data) > MAX_BYTES:
            continue
        n += 1
        dest = os.path.join(out_dir, f"{re.sub(r'[^A-Za-z0-9_-]', '', agent)}-{int(time.time())}-{n}.{k}")
        with open(dest, "wb") as f:
            f.write(data)
        saved.append(dest)
    return saved


def roots_for(work):
    """Where a CLI may have put a picture: its work folder and its own folders in the home folder."""
    return [work] + [os.path.join(HOME, d) for d in sorted(os.listdir(HOME)) if d not in SKIP
                     and os.path.isdir(os.path.join(HOME, d))] if os.path.isdir(HOME) else [work]


def cleanup(work):
    """The work folder goes; files a CLI keeps in its own folders are left as they are."""
    shutil.rmtree(work, ignore_errors=True)
