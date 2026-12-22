#!/usr/bin/env node
// KHANDAQ (task 46, 22.12.2026): draws the picture of each link preview in tools/link-preview/previews.json,
// web/assets/og/link-<kind>-v<N>.jpg, 1200 by 630 (docs/LINKS.md section 11.4): the Khandaq mark of the app icon
// (brand/icon/Layers/Pine) on the icon's own background, what the link is in Russian and in English, and chat
// bubbles at the sides. No person, face or animal. Everything that matters is inside the middle 630 by 630, which
// some apps cut the picture down to; the bubbles at the sides may go.
//
// It runs headless Edge on the Windows machine, like the site's checks (scripts/site-edge.mjs): the page is served
// from this checkout on 127.0.0.1 and nothing else is fetched. The screenshot becomes a JPEG of quality 95 with full
// colour resolution (4:4:4) through ImageMagick, as tools/site-shots/build_assets.py makes the home page's screens:
// a PNG of these gradients came to 350 KB, the JPEG to under 100 KB and looks the same. A picture that changes
// gets a new name in previews.json (crawlers keep a picture by its address); scripts/generate-link-page.py then
// writes the pages.
// With --mockups DIR it also draws, for each kind, how the preview looks in a chat: the wide card, the middle
// square and the small picture beside the text (for review, not published).
//
// Usage: node --experimental-websocket tools/link-preview/render-cards.mjs [--kind u] [--mockups DIR] [--chrome PATH]

import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { Cdp, Page, launchChrome, sleep } from "../../design/system/cdp.mjs";
import { EDGE } from "../../scripts/site-edge.mjs";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..");
const PREVIEWS = JSON.parse(readFileSync(path.join(ROOT, "tools", "link-preview", "previews.json"), "utf8"));
const WIDTH = 1200;
const HEIGHT = 630;
// The text of a picture stays inside the middle square, with a margin.
const TEXT_MAX = 590;
const FILES = {
  "/brand/mark.svg": path.join(ROOT, "brand", "icon", "Layers", "Pine", "iOS-Foreground.svg"),
  "/brand/ground.svg": path.join(ROOT, "brand", "icon", "Layers", "Pine", "iOS-Background.svg"),
  "/fonts/400.woff2": path.join(ROOT, "web", "assets", "fonts", "ibm-plex-sans-400.woff2"),
  "/fonts/600.woff2": path.join(ROOT, "web", "assets", "fonts", "ibm-plex-sans-600.woff2"),
};
const TYPES = { ".svg": "image/svg+xml", ".woff2": "font/woff2", ".jpg": "image/jpeg", ".html": "text/html; charset=utf-8" };
// What a sender's app writes before the link (docs/LINKS.md section 5); an appearance goes as the link alone.
const SHARED = {
  u: "Добавьте меня в Khandaq: https://khandaq.org/u#1.ABCD",
  g: "Вступайте в группу в Khandaq: https://khandaq.org/g#1.ABCD",
  a: "https://khandaq.org/a#1.ABCD",
};

function parseArgs(argv) {
  const args = { chrome: EDGE, kind: null, mockups: null };
  for (let i = 0; i < argv.length; i += 2) {
    const key = argv[i];
    if (!["--chrome", "--kind", "--mockups"].includes(key) || argv[i + 1] === undefined) {
      throw new Error("usage: node --experimental-websocket tools/link-preview/render-cards.mjs [--kind u] [--mockups DIR] [--chrome PATH]");
    }
    args[key.slice(2)] = argv[i + 1];
  }
  if (args.kind && !PREVIEWS.kinds[args.kind]) {
    throw new Error(`no kind ${args.kind} in tools/link-preview/previews.json`);
  }
  return args;
}

const escape = (text) => text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

const FONTS = `
@font-face { font-family: "Plex"; font-weight: 400; src: url("/fonts/400.woff2") format("woff2"); }
@font-face { font-family: "Plex"; font-weight: 600; src: url("/fonts/600.woff2") format("woff2"); }`;

// One chat bubble: a rounded box with a tail at the bottom, toward its side, and two lines of "text".
function bubble({ x, y, w, h, side, fill, line, accent = null }) {
  const r = 26;
  const tail = side === "left"
    ? `M${x + 6} ${y + h - 22} Q${x + 2} ${y + h + 4} ${x - 14} ${y + h + 8} Q${x + 16} ${y + h + 6} ${x + 34} ${y + h - 6} Z`
    : `M${x + w - 6} ${y + h - 22} Q${x + w - 2} ${y + h + 4} ${x + w + 14} ${y + h + 8} Q${x + w - 16} ${y + h + 6} ${x + w - 34} ${y + h - 6} Z`;
  const top = accent ? 22 : 26;
  const bars = [
    accent ? `<rect x="${x + 24}" y="${y + 16}" width="${Math.round(w * 0.34)}" height="10" rx="5" fill="${accent}"/>` : "",
    `<rect x="${x + 24}" y="${y + top + (accent ? 14 : 0)}" width="${Math.round(w * 0.72)}" height="11" rx="5.5" fill="${line}"/>`,
    `<rect x="${x + 24}" y="${y + top + (accent ? 34 : 22)}" width="${Math.round(w * 0.48)}" height="11" rx="5.5" fill="${line}"/>`,
  ].join("");
  return `<g><rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}" fill="${fill}"/><path d="${tail}" fill="${fill}"/>${bars}</g>`;
}

const INCOMING = { fill: "#f5fff8", line: "#00675a33" };
const OUTGOING = { fill: "url(#out)", line: "#ffffffa6" };

// The bubbles of each kind: a chat between two, a group chat (a coloured line names each sender, as the apps
// do, no picture of anyone), and the same bubble in the colours of several themes.
const BUBBLES = {
  chat: [
    { x: 70, y: 150, w: 208, h: 84, side: "left", ...INCOMING },
    { x: 92, y: 268, w: 164, h: 84, side: "left", ...INCOMING },
    { x: 922, y: 330, w: 208, h: 84, side: "right", ...OUTGOING },
  ],
  group: [
    { x: 70, y: 112, w: 200, h: 96, side: "left", ...INCOMING, accent: "#e0a43a" },
    { x: 70, y: 236, w: 172, h: 96, side: "left", ...INCOMING, accent: "#4f8fd6" },
    { x: 70, y: 360, w: 212, h: 96, side: "left", ...INCOMING, accent: "#d9675a" },
    { x: 922, y: 300, w: 208, h: 84, side: "right", ...OUTGOING },
  ],
  themes: [
    { x: 70, y: 150, w: 208, h: 84, side: "left", ...INCOMING },
    { x: 92, y: 268, w: 186, h: 84, side: "left", fill: "#16262b", line: "#ffffff40" },
    { x: 922, y: 132, w: 208, h: 84, side: "right", fill: "#4f8fd6", line: "#ffffffa6" },
    { x: 944, y: 250, w: 186, h: 84, side: "right", fill: "#c98a2a", line: "#ffffffa6" },
    { x: 922, y: 368, w: 208, h: 84, side: "right", ...OUTGOING },
  ],
};

function cardPage(kind) {
  const card = PREVIEWS.kinds[kind].card;
  const bubbles = BUBBLES[card.bubbles];
  if (!bubbles) {
    throw new Error(`kind ${kind}: no bubbles called ${card.bubbles}`);
  }
  // The mark of the icon is 755 of its 1024 high, from 138 down: 250 px high, its top 62 px down.
  const scale = 250 / 755;
  const size = Math.round(1024 * scale);
  return `<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8"><style>${FONTS}
html, body { margin: 0; width: ${WIDTH}px; height: ${HEIGHT}px; overflow: hidden; background: #003e38; }
.card { position: relative; width: ${WIDTH}px; height: ${HEIGHT}px; overflow: hidden; font-family: "Plex", sans-serif; }
.ground { position: absolute; left: 0; top: -285px; width: ${WIDTH}px; height: ${WIDTH}px; }
.shade { position: absolute; inset: 0; background: radial-gradient(ellipse 420px 300px at 600px 330px, #00332f66, #00332f00); }
.mark { position: absolute; left: ${Math.round(WIDTH / 2 - size / 2)}px; top: ${Math.round(62 - 138 * scale)}px; width: ${size}px; height: ${size}px; }
.bubbles { position: absolute; inset: 0; }
.words { position: absolute; left: 0; right: 0; top: 352px; text-align: center; }
.ru { display: inline-block; margin: 0; color: #ffffff; font-weight: 600; font-size: 50px; line-height: 64px; letter-spacing: -0.2px; white-space: nowrap; }
.en { display: inline-block; margin: 10px 0 0; color: #b8fce0; font-weight: 400; font-size: 32px; line-height: 42px; white-space: nowrap; }
</style></head><body><div class="card">
<img class="ground" src="/brand/ground.svg" alt="">
<div class="shade"></div>
<svg class="bubbles" width="${WIDTH}" height="${HEIGHT}" viewBox="0 0 ${WIDTH} ${HEIGHT}" xmlns="http://www.w3.org/2000/svg">
<defs><linearGradient id="out" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#86dfbf"/><stop offset="100%" stop-color="#25b196"/></linearGradient></defs>
${bubbles.map(bubble).join("\n")}
</svg>
<img class="mark" src="/brand/mark.svg" alt="">
<div class="words"><div><p class="ru">${escape(card.ru)}</p></div><div><p class="en">${escape(card.en)}</p></div></div>
</div><script>
// A line wider than the middle square gets a smaller size, a pixel at a time, never under 36 and 24 px.
window.fitted = document.fonts.ready.then(() => {
  for (const [selector, least] of [[".ru", 36], [".en", 24]]) {
    const line = document.querySelector(selector);
    let size = parseFloat(getComputedStyle(line).fontSize);
    while (line.getBoundingClientRect().width > ${TEXT_MAX} && size > least) {
      size -= 1;
      line.style.fontSize = size + "px";
    }
  }
  return true;
});
</script></body></html>`;
}

function mockupPage(kind) {
  const preview = PREVIEWS.kinds[kind];
  const image = `/og/${path.basename(preview.image)}`;
  const text = (cls) => `<div class="text ${cls}"><div class="site">${escape(PREVIEWS.siteName)}</div>
<div class="title">${escape(preview.title)}</div><div class="desc">${escape(preview.description)}</div></div>`;
  const message = `<div class="said">${escape(SHARED[kind])}</div>`;
  return `<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8"><style>
html, body { margin: 0; background: #dfe7e4; font-family: "Segoe UI", system-ui, sans-serif; color: #10201c; }
.sheet { display: flex; gap: 36px; padding: 36px; align-items: flex-start; }
.col { width: 420px; }
h2 { font-size: 17px; font-weight: 600; margin: 0 0 12px; color: #33514a; }
.msg { background: #ffffff; border-radius: 18px; padding: 10px; box-shadow: 0 1px 2px #0000001f; }
.said { font-size: 15px; line-height: 21px; padding: 4px 6px 10px; color: #0b5cad; word-break: break-all; }
.preview { border-left: 3px solid #00675a; border-radius: 4px; background: #f2f6f4; overflow: hidden; }
.wide img { display: block; width: 100%; aspect-ratio: 1200 / 630; }
.square .crop { width: 100%; aspect-ratio: 1; background-image: url(${image}); background-size: auto 100%; background-position: center; }
.small { display: flex; gap: 10px; padding: 8px; }
.small .crop { flex: none; width: 76px; height: 76px; border-radius: 6px; background-image: url(${image}); background-size: auto 100%; background-position: center; }
.text { padding: 8px 10px 10px; }
.small .beside { padding: 0; }
.site { font-size: 13px; color: #00675a; font-weight: 600; }
.title { font-size: 15px; font-weight: 600; margin-top: 2px; }
.desc { font-size: 14px; line-height: 19px; margin-top: 2px; color: #33514a; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
</style></head><body><div class="sheet">
<div class="col"><h2>Широкая карточка</h2><div class="msg">${message}<div class="preview wide"><img src="${image}" alt="">${text("")}</div></div></div>
<div class="col"><h2>Квадрат по центру</h2><div class="msg">${message}<div class="preview square"><div class="crop"></div>${text("")}</div></div></div>
<div class="col"><h2>Маленькая картинка</h2><div class="msg">${message}<div class="preview small"><div class="crop"></div>${text("beside")}</div></div></div>
</div></body></html>`;
}

function serveLocal() {
  const server = createServer((request, response) => {
    const url = new URL(request.url, "http://127.0.0.1");
    let body = null;
    let type = TYPES[".html"];
    const card = /^\/card\/([a-z])$/.exec(url.pathname);
    const mockup = /^\/mockup\/([a-z])$/.exec(url.pathname);
    const og = /^\/og\/([a-z0-9-]+\.jpg)$/.exec(url.pathname);
    if (card && PREVIEWS.kinds[card[1]]) {
      body = cardPage(card[1]);
    } else if (mockup && PREVIEWS.kinds[mockup[1]]) {
      body = mockupPage(mockup[1]);
    } else if (og) {
      body = readFileSync(path.join(ROOT, "web", "assets", "og", og[1]));
      type = TYPES[".jpg"];
    } else if (FILES[url.pathname]) {
      body = readFileSync(FILES[url.pathname]);
      type = TYPES[path.extname(url.pathname)];
    }
    response.writeHead(body === null ? 404 : 200, { "content-type": type });
    response.end(body === null ? "not found" : body);
  });
  return new Promise((resolve) => server.listen(0, "127.0.0.1", () => resolve(server)));
}

async function shoot(page, url, width, height) {
  await page.send("Emulation.setDeviceMetricsOverride", { width, height, deviceScaleFactor: 1, mobile: false });
  const loaded = page.waitFor("Page.loadEventFired");
  await page.send("Page.navigate", { url });
  await loaded;
  await page.evaluate("document.fonts.ready.then(() => Promise.all(Array.from(document.images, (i) => i.decode().catch(() => null))))"
                      + ".then(() => window.fitted || true)");
  await sleep(300);
  const { data } = await page.send("Page.captureScreenshot", { format: "png", clip: { x: 0, y: 0, width, height, scale: 1 } });
  return Buffer.from(data, "base64");
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  // The browser it may start: Edge, or the one named, never someone's own (scripts/site-edge.mjs).
  if (!existsSync(args.chrome)) {
    throw new Error(`no browser at ${args.chrome}: this runs on the Windows machine with Edge, or name one with --chrome`);
  }
  const kinds = args.kind ? [args.kind] : Object.keys(PREVIEWS.kinds);
  const server = await serveLocal();
  const origin = `http://127.0.0.1:${server.address().port}`;
  const chrome = launchChrome(args.chrome);
  const failures = [];
  try {
    const cdp = await Cdp.connect(await chrome.endpoint);
    const page = await Page.open(cdp, {});
    for (const kind of kinds) {
      const out = path.join(ROOT, "web", PREVIEWS.kinds[kind].image);
      const png = await shoot(page, `${origin}/card/${kind}`, WIDTH, HEIGHT);
      // The words must fit the middle square, and the fonts must be the site's, not a fallback.
      const measured = await page.evaluate(`(() => {
        const box = (s) => document.querySelector(s).getBoundingClientRect();
        return { ru: box(".ru").width, en: box(".en").width, fonts: document.fonts.check('600 50px "Plex"') && document.fonts.check('400 32px "Plex"'),
                 images: Array.from(document.images).every((i) => i.complete && i.naturalWidth > 0) };
      })()`);
      const wrong = page.problems.splice(0).map((p) => `${kind}: ${p}`);
      if (measured.ru > TEXT_MAX || measured.en > TEXT_MAX) {
        wrong.push(`${kind}: the words are ${Math.round(measured.ru)} and ${Math.round(measured.en)} px wide, over ${TEXT_MAX}`);
      }
      if (!measured.fonts || !measured.images) {
        wrong.push(`${kind}: a font or a picture did not load`);
      }
      if (wrong.length) {
        // A picture that is wrong is not written: the one before stays.
        failures.push(...wrong);
        continue;
      }
      mkdirSync(path.dirname(out), { recursive: true });
      const made = spawnSync("magick", ["png:-", "-strip", "-sampling-factor", "4:4:4", "-quality", "95", `jpg:${out}`],
                             { input: png });
      if (made.status !== 0) {
        throw new Error(`ImageMagick (magick) could not write ${out}: ${made.error ? made.error.message : made.stderr}`);
      }
      console.log(`${path.relative(ROOT, out)}: ${readFileSync(out).length} B, words ${Math.round(measured.ru)} and ${Math.round(measured.en)} px`);
    }
    if (args.mockups) {
      mkdirSync(args.mockups, { recursive: true });
      for (const kind of kinds) {
        const png = await shoot(page, `${origin}/mockup/${kind}`, 1404, 760);
        failures.push(...page.problems.splice(0).map((p) => `mockup ${kind}: ${p}`));
        const file = path.join(args.mockups, `mockup-${kind}.png`);
        writeFileSync(file, png);
        console.log(`${file}: ${png.length} B`);
      }
    }
  }
  finally {
    chrome.stop();
    server.close();
  }
  if (failures.length) {
    console.error(`FAIL:\n  ${failures.join("\n  ")}`);
    process.exit(1);
  }
}

main().catch((err) => {
  console.error(`FAIL: ${err.message}`);
  process.exit(1);
});
