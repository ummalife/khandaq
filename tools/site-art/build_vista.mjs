#!/usr/bin/env node
// The landscape of the home page's first band (Website/Artwork's Alpine panorama, light and dark) as raster copies,
// which web/style.css draws in place of the vector (inbox #251). The panorama is an SVG of 1,054 shapes; drawn as a
// background, it is drawn again, every shape of it, for each tile of the page the browser rasterizes, so its cost
// grows with the area and the density of the screen. A raster copy is decoded once and drawn as one picture.
//
// Each copy is drawn here by the browser itself from the SVG beside this file, exactly as the band drew it: stretched
// to the band (the SVG does not keep its aspect), then cut to what the band shows. The band shows a different part of
// the panorama in each width class of the stylesheet (.hero-vista):
//   wide, above 820 px    the whole width of the panorama;
//   tablet, up to 820 px  x 284.02 to 1230.77 of its 1600, as inset: 34% -39% 0 -30% showed it;
//   phone, up to 520 px   x 502.39 to 1048.46, as inset: 30% -101% 0 -92% showed it;
// and the rows 270 to 900 of its 900 (nothing is drawn above row 272), so the band draws each copy at 100% x 70%
// from its bottom. The sizes cover the band at its widest in each class for the densities named: the band is 393 x
// 633 to 751 px on a phone 393 px wide, by language, 768 x 696 to 777 on a tablet, 1440 x 563 to 595 on a computer.
// Each copy is a WebP for image-set() and a PNG at one density for a browser without it.
//
// Usage: node --experimental-websocket tools/site-art/build_vista.mjs [--chrome PATH]
// On the Windows machine with Edge (scripts/site-edge.mjs) and ImageMagick (magick); about a minute.

import { spawnSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { Cdp, launchChrome } from "../../design/system/cdp.mjs";
import { EDGE, browserOrFail } from "../../scripts/site-edge.mjs";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, "..", "..");
const OUT = path.join(ROOT, "web", "assets", "art");
const LOOKS = ["light", "dark"];
// The panorama's viewBox is 1600 x 900; the first row any copy keeps, and the share of the band's height it fills.
const VIEW_WIDTH = 1600;
const VIEW_HEIGHT = 900;
const TOP_ROW = 270;
// A class: the part of the panorama's width it shows, its copies (density: width, height in pixels) and the
// density of its PNG.
const CLASSES = {
  wide: { from: 0, to: VIEW_WIDTH, sizes: { "1x": [1920, 600], "2x": [2880, 1200] }, png: "1x" },
  // inset: 34% -39% 0 -30% made the band 1.69 times as wide as the hero, starting 0.3 of the hero to its left.
  tablet: { from: (VIEW_WIDTH * 0.3) / 1.69, to: (VIEW_WIDTH * 1.3) / 1.69,
            sizes: { "1x": [820, 760], "2x": [1640, 1520] }, png: "1x" },
  // inset: 30% -101% 0 -92%: 2.93 times as wide, starting 0.92 of the hero to its left.
  phone: { from: (VIEW_WIDTH * 0.92) / 2.93, to: (VIEW_WIDTH * 1.92) / 2.93,
           sizes: { "2x": [800, 1500], "3x": [1200, 2250] }, png: "2x" },
};
// The panorama is soft art: at quality 70 a copy differs from the vector by less than one level of 255 on average,
// and every copy a browser takes weighs less than the SVG did on the wire (126 KB gzipped), the 2x copy of the wide
// class too, which at 75 came out heavier.
const WEBP_QUALITY = "70";
const USAGE = "usage: node --experimental-websocket tools/site-art/build_vista.mjs [--chrome PATH]";

function parseArgs(argv) {
  if (argv.length === 0) {
    return { chrome: EDGE };
  }
  if (argv.length === 2 && argv[0] === "--chrome") {
    return { chrome: argv[1] };
  }
  throw new Error(USAGE);
}

function magick(...args) {
  const run = spawnSync("magick", args, { encoding: "utf8" });
  if (run.error || run.status !== 0) {
    throw new Error(`magick ${args.join(" ")} failed: ${run.error ? run.error.message : run.stderr.trim()}`);
  }
}

function pngSize(file) {
  const data = readFileSync(file);
  return [data.readUInt32BE(16), data.readUInt32BE(20)];
}

// The page that draws one copy: a box of the copy's size in pixels, and inside it the whole panorama stretched so
// that the part of the class falls on the box.
function pageOf(svg, part, width, height) {
  const fullWidth = (width * VIEW_WIDTH) / (part.to - part.from);
  const fullHeight = (height * VIEW_HEIGHT) / (VIEW_HEIGHT - TOP_ROW);
  const left = (-fullWidth * part.from) / VIEW_WIDTH;
  const top = (-fullHeight * TOP_ROW) / VIEW_HEIGHT;
  return `<!DOCTYPE html><html><head><style>
html, body { margin: 0; background: transparent; }
#box { position: absolute; left: 0; top: 0; width: ${width}px; height: ${height}px; overflow: hidden; }
#art { position: absolute; left: ${left}px; top: ${top}px; width: ${fullWidth}px; height: ${fullHeight}px;
       background: url("${svg}") 0 0 / 100% 100% no-repeat; }
</style></head><body><div id="box"><div id="art"></div></div></body></html>`;
}

async function draw(cdp, svg, part, width, height, file) {
  const { targetId } = await cdp.send("Target.createTarget", { url: "about:blank" });
  try {
    const { sessionId } = await cdp.send("Target.attachToTarget", { targetId, flatten: true });
    const send = (method, params = {}) => cdp.send(method, params, sessionId);
    await send("Page.enable");
    await send("Emulation.setDeviceMetricsOverride", { width, height, deviceScaleFactor: 1, mobile: false });
    await send("Emulation.setDefaultBackgroundColorOverride", { color: { r: 0, g: 0, b: 0, a: 0 } });
    const { frameTree } = await send("Page.getFrameTree");
    await send("Page.setDocumentContent", { frameId: frameTree.frame.id, html: pageOf(svg, part, width, height) });
    // The background is the SVG the image below decodes; two frames later it is on the screen.
    const ready = await send("Runtime.evaluate", {
      awaitPromise: true, returnByValue: true,
      expression: `(async () => { const img = new Image(); img.src = ${JSON.stringify(svg)}; await img.decode();
        for (let i = 0; i < 3; i++) await new Promise((r) => requestAnimationFrame(r)); return img.naturalWidth; })()`,
    });
    if (ready.exceptionDetails || !(ready.result.value > 0)) {
      throw new Error(`the panorama did not load for ${path.basename(file)}`);
    }
    const shot = await send("Page.captureScreenshot",
                            { format: "png", fromSurface: true, clip: { x: 0, y: 0, width, height, scale: 1 } });
    writeFileSync(file, Buffer.from(shot.data, "base64"));
    const [w, h] = pngSize(file);
    if (w !== width || h !== height) {
      throw new Error(`${path.basename(file)} came out ${w} x ${h}, not ${width} x ${height}`);
    }
  }
  finally {
    await cdp.send("Target.closeTarget", { targetId }).catch(() => {});
  }
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  browserOrFail(args.chrome, "../tools/site-art/build_vista.mjs");
  const scratch = mkdtempSync(path.join(tmpdir(), "khandaq-vista-"));
  const chrome = launchChrome(args.chrome);
  const written = [];
  try {
    const cdp = await Cdp.connect(await chrome.endpoint);
    for (const look of LOOKS) {
      const svg = `data:image/svg+xml;base64,${readFileSync(path.join(HERE, `alpine-${look}.svg`)).toString("base64")}`;
      for (const [name, part] of Object.entries(CLASSES)) {
        for (const [density, [width, height]] of Object.entries(part.sizes)) {
          const drawn = path.join(scratch, `alpine-${name}-${look}-${density}.png`);
          await draw(cdp, svg, part, width, height, drawn);
          const webp = path.join(OUT, `alpine-${name}-${look}-${density}.webp`);
          magick(drawn, "-strip", "-quality", WEBP_QUALITY, "-define", "webp:method=6",
                 "-define", "webp:use-sharp-yuv=true", "-define", "webp:alpha-quality=100", webp);
          written.push(webp);
          if (density === part.png) {
            const png = path.join(OUT, `alpine-${name}-${look}.png`);
            magick(drawn, "-strip", "-define", "png:compression-level=9", png);
            written.push(png);
          }
        }
      }
    }
    cdp.close();
  }
  finally {
    chrome.stop();
    rmSync(scratch, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
  }
  for (const file of written) {
    console.log(`${path.relative(ROOT, file).replaceAll("\\", "/")}: ${statSync(file).size} bytes`);
  }
}

main().catch((err) => {
  console.error(`ERROR: ${err.message}`);
  process.exit(1);
});
