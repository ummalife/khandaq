#!/usr/bin/env python3
"""The screens of khandaq.org's home page (site shots; redesign v2, 19.12.2026): web/assets/shots from raw captures.

Raw captures are real screens of the Android app in the new design (a debug build of the release code) with the
made-up demo world of tools/site-shots/world (AirDemoWorld), never drawn UI and never the design kit's frames.
The computer's app is not in the new design yet, so the site shows phones only.

    <raw>/android/<code>/<story>-<look>.png     1080 x 2340, story: chat group files calls themes, look: light dark
    <raw>/android/<code>/profile-dark.png       My profile in the dark theme

Written: <story>-<look>-<code>-<width>.webp in two widths for every language captured, and one JPEG per scene,
<story>-<look>-en-<width>.jpg, the fallback of every language (a browser without WebP sees the English screen).
A page in a language with no capture shows the English one (scripts/build-site-languages.py).

    python3 -I tools/site-shots/build_assets.py --raw <dir>     # write the files (needs magick, and cwebp if present)
    python3 -I tools/site-shots/build_assets.py --check         # every file the page names is there; the weight
"""
from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
SHOTS = ROOT / "web" / "assets" / "shots"
LANGUAGES = [lang["code"] for lang in
             json.loads((ROOT / "tools" / "site-i18n" / "languages.json").read_text(encoding="utf-8"))["languages"]]
# The languages captured so far; the others show the English screens until their emulator window comes.
CAPTURED = ("en", "ru", "ar", "tr", "id", "ms")
STORIES = ("chat", "group", "files", "calls", "themes")
LOOKS = ("light", "dark")
# Everything in web/assets/shots this builder owns; nothing else may be there but khatam.svg.
SCENES = {
    # scene: (raw folder, raw file, widths of the WebP, width of the JPEG, languages)
    f"{story}-{look}": ("android", f"{story}-{look}.png", (400, 800), 400, CAPTURED)
    for story in STORIES for look in LOOKS
}
# My profile, dark, the exhibit of "Your profile lives on your device".
SCENES["profile-dark"] = ("android", "profile-dark.png", (400, 800), 400, CAPTURED)
WEBP_QUALITY = "78"
JPEG_QUALITY = "76"
BUDGET = 20 * 1024 * 1024
KEEP = {"khatam.svg"}


def expected() -> set[str]:
    names = set(KEEP)
    for scene, (_, _, widths, jpeg, codes) in SCENES.items():
        names |= {f"{scene}-{code}-{width}.webp" for code in codes for width in widths}
        names.add(f"{scene}-en-{jpeg}.jpg")
    return names


def run(*command: str) -> None:
    subprocess.run(command, check=True, stdout=subprocess.DEVNULL)


def webp(source: Path, width: int, out: Path, scratch: Path) -> None:
    step = scratch / f"{out.stem}.png"
    run("magick", str(source), "-strip", "-resize", f"{width}x", str(step))
    if shutil.which("cwebp"):
        run("cwebp", "-quiet", "-q", WEBP_QUALITY, "-m", "6", "-sharp_yuv", "-metadata", "none", str(step), "-o", str(out))
    else:
        # The same settings through ImageMagick's own libwebp (Windows has no cwebp by default).
        run("magick", str(step), "-quality", WEBP_QUALITY, "-define", "webp:method=6", "-define", "webp:use-sharp-yuv=true",
            str(out))


def jpeg(source: Path, width: int, out: Path, background: str = "white") -> None:
    run("magick", str(source), "-strip", "-background", background, "-flatten", "-resize", f"{width}x",
        "-quality", JPEG_QUALITY, "-sampling-factor", "4:2:0", "-interlace", "JPEG", str(out))


def build(raw: Path) -> None:
    SHOTS.mkdir(parents=True, exist_ok=True)
    keep = expected()
    for old in SHOTS.iterdir():
        if old.name not in keep:
            old.unlink()
    with tempfile.TemporaryDirectory() as folder:
        scratch = Path(folder)
        for scene, (where, file, widths, jpeg_width, codes) in SCENES.items():
            for code in codes:
                source = raw / where / code / file
                if not source.is_file():
                    raise SystemExit(f"no raw capture {source}")
                for width in widths:
                    webp(source, width, SHOTS / f"{scene}-{code}-{width}.webp", scratch)
            jpeg(raw / where / "en" / file, jpeg_width, SHOTS / f"{scene}-en-{jpeg_width}.jpg")


def check() -> int:
    present = {path.name for path in SHOTS.iterdir()} if SHOTS.is_dir() else set()
    want = expected()
    missing, extra = sorted(want - present), sorted(present - want)
    total = sum((SHOTS / name).stat().st_size for name in present)
    for name in missing[:40]:
        print(f"ERROR: missing web/assets/shots/{name}", file=sys.stderr)
    for name in extra[:40]:
        print(f"ERROR: not a screen of this builder: web/assets/shots/{name}", file=sys.stderr)
    named = set()
    for page in (ROOT / "web").rglob("*.html"):
        named |= set(re.findall(r"/assets/shots/([A-Za-z0-9._-]+)", page.read_text(encoding="utf-8")))
    unnamed = sorted(name for name in named if name not in present)
    for name in unnamed[:40]:
        print(f"ERROR: a page names web/assets/shots/{name}, which is not there", file=sys.stderr)
    print(f"web/assets/shots: {len(present)} files, {total / 1024 / 1024:.1f} MB (budget {BUDGET // 1024 // 1024} MB)")
    if total > BUDGET:
        print("ERROR: over the budget", file=sys.stderr)
    return 1 if missing or extra or unnamed or total > BUDGET else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--raw", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    if args.raw:
        if not shutil.which("magick"):
            raise SystemExit("magick is needed to write the screens")
        build(args.raw)
    return check()


if __name__ == "__main__":
    raise SystemExit(main())
