#!/usr/bin/env python3
"""Draws every Android drawable of the icon set next to its source SVG and fails when they differ.

The SVGs are drawn by Edge (headless), from the source files as they are, with the stroke the drawables
use; the drawables by Android Studio's own VectorDrawable renderer (VdPreview of sdk-common, from the
Gradle cache), in tools/icons/RenderVectors.java. Both go into the same grid; each cell is compared as
the share of ink that differs, and by the amount of ink, which catches a line of another width (1.8
against 1.7 is about 5 per cent more ink; drawings of the same width stay within 1). A developer's check, not a gate of design/check.sh: it needs Edge, a JDK
and a Gradle cache with the Android Gradle plugin.

Usage: verify_render.py --out DIR [--size 192] [--limit 0.15] [--ink 0.03] [--stroke W] [--drawables DIR]
"""

import argparse
import html
import json
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import kit_icons  # noqa: E402

ROOT = HERE.parent.parent
DRAWABLES = ROOT / "khandaq-android-trifa" / "android-refimpl-app" / "app" / "src" / "main" / "res" / "drawable"
TOKENS = ROOT / "design" / "system" / "tokens.json"
EDGE_PATHS = [
    Path(os.environ.get("PROGRAMFILES(X86)", r"C:\Program Files (x86)")) / "Microsoft" / "Edge" / "Application" / "msedge.exe",
    Path(os.environ.get("PROGRAMFILES", r"C:\Program Files")) / "Microsoft" / "Edge" / "Application" / "msedge.exe",
]
# The jars VdPreview needs, newest version in the Gradle cache.
JARS = [
    ("com.android.tools", "sdk-common"),
    ("com.android.tools", "common"),
    ("com.google.guava", "guava"),
    ("org.jetbrains.kotlin", "kotlin-stdlib"),
]


def gradle_jar(group, artifact):
    cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches" / "modules-2" / "files-2.1"
    found = [path for path in (cache / group / artifact).glob(f"*/*/{artifact}-*.jar")
             if not path.name.endswith(("-sources.jar", "-javadoc.jar"))]
    if not found:
        raise SystemExit(f"verify_render: {group}:{artifact} is not in the Gradle cache {cache}")

    def version(path):
        return [int(part) if part.isdigit() else -1 for part in path.parent.parent.name.replace("-", ".").split(".")]

    return max(found, key=version)


def edge():
    for path in EDGE_PATHS:
        if path.is_file():
            return path
    found = shutil.which("msedge") or shutil.which("microsoft-edge")
    if not found:
        raise SystemExit("verify_render: Microsoft Edge is not installed")
    return Path(found)


def svg_sheet(items, size, columns, stroke, target, work):
    cells = []
    for item in items:
        text = item["source"].read_text(encoding="utf-8")
        if item.get("ink"):
            # A source drawn in its own colour (the brand mark) is compared in black, as the drawable is drawn here.
            text = text.replace(f'"{item["ink"]}"', '"#000000"')
        # A filled variant is drawn as the kit's page draws it: its source under svg{fill:currentColor}.
        kind = "c f" if item.get("fill") else "c"
        cells.append(f'<div class="{kind}" title="{html.escape(item["resource"])}">{text}</div>')
    page = work / "svgs.html"
    page.write_text(
        "<!doctype html><html><head><meta charset='utf-8'><style>"
        "html,body{margin:0;padding:0;background:#fff;color:#000}"
        f".g{{display:grid;grid-template-columns:repeat({columns},{size}px);grid-auto-rows:{size}px}}"
        f".c svg{{display:block;width:{size}px;height:{size}px}}"
        ".f svg{fill:currentColor}"
        + (f"svg{{stroke-width:{stroke}px}}" if stroke else "")
        + "</style></head><body><div class='g'>" + "".join(cells) + "</div></body></html>",
        encoding="utf-8")
    rows = (len(items) + columns - 1) // columns
    profile = work / "edge-profile"
    subprocess.run([str(edge()), "--headless=new", "--disable-gpu", "--hide-scrollbars", "--force-device-scale-factor=1",
                    f"--user-data-dir={profile}", f"--window-size={columns * size},{rows * size}",
                    f"--screenshot={target}", page.as_uri()],
                   check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=180)
    if not target.is_file():
        raise SystemExit("verify_render: Edge wrote no screenshot")


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--size", type=int, default=192)
    parser.add_argument("--columns", type=int, default=16)
    parser.add_argument("--limit", type=float, default=0.15, help="the largest share of differing ink allowed")
    parser.add_argument("--ink", type=float, default=0.03,
                        help="the largest difference of the amount of ink allowed (a share of the SVG's)")
    parser.add_argument("--stroke", type=float, help="the stroke of the drawables (default: stroke.icon of tokens.json)")
    parser.add_argument("--drawables", type=Path, default=DRAWABLES, help="the folder of the drawables")
    args = parser.parse_args()
    drawables = args.drawables
    stroke = args.stroke or float(json.loads(TOKENS.read_text(encoding="utf-8"))["stroke"]["icon"])
    items = [item for item in kit_icons.android_drawables() if (drawables / f"{item['resource']}.xml").is_file()]
    if not items:
        raise SystemExit("verify_render: no drawable of the set is in res/drawable yet; run design/system/build.py")
    args.out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="kit-icons-render-") as folder:
        work = Path(folder)
        sheet = args.out / "svgs.png"
        svg_sheet(items, args.size, args.columns, stroke, sheet, work)
        listing = work / "list.tsv"
        listing.write_text("".join(f"{item['resource']}\t{drawables / (item['resource'] + '.xml')}\n" for item in items),
                           encoding="utf-8")
        classpath = os.pathsep.join(str(gradle_jar(group, artifact)) for group, artifact in JARS)
        java = Path(os.environ["JAVA_HOME"]) / "bin" / "java" if os.environ.get("JAVA_HOME") else Path("java")
        result = subprocess.run([str(java), "-Djava.awt.headless=true", "-cp", classpath, str(HERE / "RenderVectors.java"),
                                 str(listing), str(args.size), str(args.columns), str(sheet), str(args.out)],
                                check=True, capture_output=True, text=True, timeout=600)
    scores = {}
    lines = {}
    failures = []
    for line in result.stdout.splitlines():
        fields = line.split("\t")
        name, value = fields[:2]
        scores[name] = value
        lines[name] = line
        if value == "ERROR" or float(value) > args.limit or abs(float(fields[2]) - 1) > args.ink:
            failures.append(line)
    report = args.out / "scores.tsv"
    report.write_text("resource\tdiffering ink\tink of the vector / ink of the SVG\n"
                      + "".join(lines[name] + "\n" for name in sorted(lines)), encoding="utf-8")
    numbers = sorted(float(value) for value in scores.values() if value != "ERROR")
    print(f"verify_render: {len(scores)} drawables, stroke {stroke}, worst {numbers[-1]:.4f}, "
          f"median {numbers[len(numbers) // 2]:.4f}; sheets in {args.out}")
    for line in failures:
        print("  differs: " + line, file=sys.stderr)
    missing = set(item["resource"] for item in items) - set(scores)
    for name in sorted(missing):
        print(f"  not drawn: {name}", file=sys.stderr)
    return 1 if failures or missing else 0


if __name__ == "__main__":
    sys.exit(main())
