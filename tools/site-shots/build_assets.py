#!/usr/bin/env python3
"""The screens of khandaq.org's home page (site shots, 09.12.2026): web/assets/shots from the raw captures.

Raw captures are real screens of the apps with the made-up demo world of tools/site-shots/world (never drawn UI):
the desktop from a test build (KHANDAQ_SCREENSHOT_HOOK) with profiles seeded by desk_seed.py, Android from a debug
build of the release code with AirDemoWorld in each language, the iPad from the iOS UI test of the store captures.

    <raw>/desk/<code>/conv-light.png, transit-dark.png            2480 x 1560 (window 1240 x 780 at scale 2), written 1240 and 2160 wide
    <raw>/android/<code>/contact.png, profile.png, lock.png, themes.png, group.png, chats.png   1080 x 2400
    <raw>/ipad/<code>/ipad.png                                    en, ru, ar: the App Store frames of 07.12.2026
                                                                  (the iPad speaks these and zh; zh shows the English one)

Written: <scene>-<code>-<width>.webp in two widths for every language that has the scene, and one JPEG per scene,
<scene>-en-<width>.jpg, the fallback of every language (a browser without WebP sees the English screen). The
"languages" scene is one picture for every page: the chat list on Android in LANGUAGES_SHOWN, side by side.

    python3 -I tools/site-shots/build_assets.py --raw <dir>     # write the files (needs cwebp and magick)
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
IPAD_LANGUAGES = ("en", "ru", "ar")
# The chat list in these, left to right on a page read left to right: six scripts.
LANGUAGES_SHOWN = ("en", "ar", "zh", "hi", "ru", "am")
# Everything in web/assets/shots this builder owns; nothing else may be there but khatam.svg.
SCENES = {
    # scene: (raw folder, raw file, widths of the WebP, width of the JPEG, languages)
    "desk-light": ("desk", "conv-light.png", (1240, 2160), 1240, LANGUAGES),
    "desk-dark": ("desk", "transit-dark.png", (1240, 2160), 1240, LANGUAGES),
    "contact": ("android", "contact.png", (400, 800), 400, LANGUAGES),
    "profile": ("android", "profile.png", (400, 800), 400, LANGUAGES),
    "lock": ("android", "lock.png", (400, 800), 400, LANGUAGES),
    "themes": ("android", "themes.png", (400, 800), 400, LANGUAGES),
    "group": ("android", "group.png", (400, 800), 400, LANGUAGES),
    "ipad": ("ipad", "ipad.png", (800, 1600), 800, IPAD_LANGUAGES),
}
LANGUAGES_WIDTHS = (900, 1800)
LANGUAGES_JPEG = 900
WEBP_QUALITY = "78"
JPEG_QUALITY = "76"
BUDGET = 20 * 1024 * 1024
KEEP = {"khatam.svg"}


def expected() -> set[str]:
    names = set(KEEP)
    for scene, (_, _, widths, jpeg, codes) in SCENES.items():
        names |= {f"{scene}-{code}-{width}.webp" for code in codes for width in widths}
        names.add(f"{scene}-en-{jpeg}.jpg")
    names |= {f"languages-{width}.webp" for width in LANGUAGES_WIDTHS}
    names.add(f"languages-{LANGUAGES_JPEG}.jpg")
    return names


def run(*command: str) -> None:
    subprocess.run(command, check=True, stdout=subprocess.DEVNULL)


def webp(source: Path, width: int, out: Path, scratch: Path) -> None:
    step = scratch / f"{out.stem}.png"
    run("magick", str(source), "-strip", "-resize", f"{width}x", str(step))
    run("cwebp", "-quiet", "-q", WEBP_QUALITY, "-m", "6", "-sharp_yuv", "-metadata", "none", str(step), "-o", str(out))


def jpeg(source: Path, width: int, out: Path, background: str = "white") -> None:
    run("magick", str(source), "-strip", "-background", background, "-flatten", "-resize", f"{width}x",
        "-quality", JPEG_QUALITY, "-sampling-factor", "4:2:0", "-interlace", "JPEG", str(out))


def languages_picture(raw: Path, scratch: Path) -> Path:
    """The chat lists side by side with rounded corners on a transparent ground (WebP keeps the alpha)."""
    tiles = []
    for code in LANGUAGES_SHOWN:
        tile = scratch / f"lang-{code}.png"
        source = raw / "android" / code / "chats.png"
        # The top two thirds of the screen: the header, the filters and the first rows.
        run("magick", str(source), "-gravity", "north", "-crop", "100%x66%+0+0", "+repage", "-resize", "540x",
            "(", "+clone", "-alpha", "transparent", "-fill", "white",
            "-draw", "roundrectangle 0,0 %[fx:w-1],%[fx:h-1] 36,36", ")", "-compose", "DstIn", "-composite", str(tile))
        tiles.append(str(tile))
    out = scratch / "languages.png"
    run("magick", "-background", "none", *tiles, "-splice", "36x0", "+append", "-chop", "36x0", str(out))
    return out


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
        picture = languages_picture(raw, scratch)
        for width in LANGUAGES_WIDTHS:
            webp(picture, width, SHOTS / f"languages-{width}.webp", scratch)
        jpeg(picture, LANGUAGES_JPEG, SHOTS / f"languages-{LANGUAGES_JPEG}.jpg")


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
        for tool in ("cwebp", "magick"):
            if not shutil.which(tool):
                raise SystemExit(f"{tool} is needed to write the screens")
        build(args.raw)
    return check()


if __name__ == "__main__":
    raise SystemExit(main())
