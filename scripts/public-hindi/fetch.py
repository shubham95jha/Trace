"""Streams a public .tgz, keeps only its recordings we want, and stops when it has enough (decisions 940-954).

    python -I scripts/public-hindi/fetch.py look  <url> <new folder> [members=40]     the first members, to learn the format
    python -I scripts/public-hindi/fetch.py keep  <url> <folder> [hours=99] [kinds=Conversation,Extempore] [max_gb=…]
    python -I scripts/public-hindi/fetch.py file  <url> <folder>                      one plain file, resumable

Nothing in an archive is run or trusted: only regular .wav/.json members are read, under names made here, with a size
limit, into a folder of their own. A dropped connection goes on where it stopped (HTTP ranges). Only with the user's yes.
"""
import json
import re
import sys
import tarfile
import time
import urllib.request
from pathlib import Path

HEADERS = {"User-Agent": "curl/8"}
LIMIT = 400 << 20  # no single recording is near this


class HttpFile:
    """A URL as a readable stream that reconnects at the same byte."""

    def __init__(self, url, start=0):
        if not url.startswith("https://"):
            raise ValueError("https only")
        self.url, self.pos, self.r = url, start, None
        with urllib.request.urlopen(urllib.request.Request(url, method="HEAD", headers=HEADERS), timeout=60) as h:
            self.size = int(h.headers["Content-Length"])

    def read(self, n=-1):
        for attempt in range(8):
            try:
                if self.pos >= self.size:
                    return b""
                if self.r is None:
                    req = urllib.request.Request(self.url, headers={**HEADERS, "Range": f"bytes={self.pos}-"})
                    self.r = urllib.request.urlopen(req, timeout=60)
                    if self.r.status != 206:
                        raise ValueError("server ignored the range")
                data = self.r.read(n if n > 0 else 1 << 20)
                if not data:
                    raise OSError("connection ended early")
                self.pos += len(data)
                return data
            except (OSError, TimeoutError) as e:
                self.r = None
                time.sleep(min(60, 2 ** attempt))
                print(f"  reconnect at {self.pos / 1e9:.2f} GB ({type(e).__name__})", flush=True)
        raise OSError("gave up after 8 tries")


def safe(name):
    """The member's last two path parts, letters, digits, dot, dash and underscore only."""
    parts = [re.sub(r"[^A-Za-z0-9._-]", "_", p).lstrip(".") for p in name.split("/") if p not in ("", ".", "..")]
    return "__".join(parts[-2:])[-150:]


class LocalFile:
    def __init__(self, path):
        self.f, self.size, self.pos = open(path, "rb"), Path(path).stat().st_size, 0

    def read(self, n=-1):
        data = self.f.read(n)
        self.pos += len(data)
        return data


def members(url):
    src = HttpFile(url) if "://" in url else LocalFile(url)
    with tarfile.open(fileobj=src, mode="r|gz") as tar:
        for m in tar:
            yield src, tar, m


def look(url, out, count=40):
    out.mkdir(parents=True, exist_ok=False)
    for i, (src, tar, m) in enumerate(members(url)):
        print(m.name[-110:], m.size, "" if m.isreg() else "(not a file)")
        if m.isreg() and m.name.lower().endswith((".json", ".wav")) and m.size < LIMIT:
            (out / safe(m.name)).write_bytes(tar.extractfile(m).read())
        if i + 1 >= count:
            break


def keep(url, out, hours=99.0, kinds=("Conversation", "Extempore"), max_gb=1e9):
    """Keeps pairs whose scenario is wanted. The .json and .wav of a recording may come in either order."""
    out.mkdir(parents=True, exist_ok=True)
    meta, seconds, n, last = {}, 0.0, 0, 0.0
    for src, tar, m in members(url):
        ext = Path(m.name).suffix.lower()
        if not m.isreg() or ext not in (".json", ".wav") or m.size > LIMIT:
            continue
        name = safe(m.name)
        dst, stem = out / name, name[: -len(ext)]
        if ext == ".json":
            info = json.loads(tar.extractfile(m).read())
            meta[stem] = str(info.get("scenario", "")).lower() in {k.lower() for k in kinds}
            if meta[stem]:
                dst.write_text(json.dumps(info, ensure_ascii=False), encoding="utf-8")
                seconds += float(info.get("audio_segmented_duration") or 0)
                n += 1
            elif (out / f"{stem}.wav").exists():
                (out / f"{stem}.wav").unlink()  # written a moment ago by this run, before its .json came
        elif meta.get(stem, True) and not (dst.exists() and dst.stat().st_size == m.size):
            dst.write_bytes(tar.extractfile(m).read())
        if time.time() - last > 60:
            last = time.time()
            print(f"  {src.pos / 1e9:.2f} of {src.size / 1e9:.1f} GB read, kept {n} recordings, {seconds / 3600:.1f} h", flush=True)
        if seconds / 3600 >= hours or src.pos / 1e9 >= max_gb:
            break
    for w in out.glob("*.wav"):  # cut off between the two halves of a pair
        if w.stem in meta and not meta[w.stem]:
            w.unlink()
    print(f"done: {n} recordings, {seconds / 3600:.1f} h, {src.pos / 1e9:.2f} GB read")


def plain(url, out):
    out.mkdir(parents=True, exist_ok=True)
    dst = out / safe(url.split("/")[-1])
    part = dst.with_name(dst.name + ".part")
    src = HttpFile(url, part.stat().st_size if part.exists() else 0)
    with open(part, "ab") as f:
        while data := src.read(1 << 22):
            f.write(data)
    if part.stat().st_size != src.size:
        sys.exit(f"wrong size: {part.stat().st_size} of {src.size}")
    part.rename(dst)
    print(dst, src.size)


def main():
    sys.stdout.reconfigure(encoding="utf-8")
    mode, url, out = sys.argv[1], sys.argv[2], Path(sys.argv[3])
    kw = dict(a.split("=", 1) for a in sys.argv[4:])
    if mode == "look":
        look(url, out, int(kw.get("members", 40)))
    elif mode == "keep":
        keep(url, out, float(kw.get("hours", 99)), tuple(kw.get("kinds", "Conversation,Extempore").split(",")), float(kw.get("max_gb", 1e9)))
    elif mode == "file":
        plain(url, out)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
