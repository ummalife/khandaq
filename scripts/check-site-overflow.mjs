#!/usr/bin/env node
// Sideways scroll on a phone: every page of khandaq.org in every language (the home page, the
// changelog, the privacy policy, the download mirror and the 404 page) is opened at 360 px in headless
// Chrome, with the DevTools driver of design/system/cdp.mjs, and must be no wider than the screen. On
// 19.12.2026 three things made a page wider: a long language name in the header pushed the menu off the
// screen, the mirror's link back did the same, and a key's fingerprint in a release note widened the
// changelog.
//
// The pages come from this checkout through a server of its own on 127.0.0.1, at nginx's addresses
// (/changelog, /<code>/, /downloads/). Every other request fails in the browser: nothing leaves the
// machine. Needs Chrome, or Edge, and a Node with WebSocket (22, or 20 and 21 with
// --experimental-websocket).
//
// Usage: node scripts/check-site-overflow.mjs [--chrome PATH] [--width 360] [--theme light|dark] [--tabs 6] [--optional]
// --optional: without Chrome, say so and pass (design/check.sh runs it so on a machine that has none).

import { existsSync, readFileSync, statSync } from "node:fs";
import { createServer } from "node:http";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { Cdp, Page, launchChrome, sleep } from "../design/system/cdp.mjs";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const WEB = path.join(ROOT, "web");
const LANGS = JSON.parse(readFileSync(path.join(ROOT, "tools", "site-i18n", "languages.json"), "utf8")).languages;
const CHROMES = [
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
  "C:/Program Files/Google/Chrome/Application/chrome.exe",
  "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe",
  "/usr/bin/google-chrome",
  "/usr/bin/chromium",
];
const TYPES = {
  ".html": "text/html; charset=utf-8", ".css": "text/css", ".js": "application/javascript", ".json": "application/json",
  ".svg": "image/svg+xml", ".png": "image/png", ".jpg": "image/jpeg", ".webp": "image/webp", ".woff2": "font/woff2",
  ".ico": "image/x-icon", ".txt": "text/plain; charset=utf-8", ".xml": "application/xml",
};

const USAGE = "usage: node scripts/check-site-overflow.mjs [--chrome PATH] [--width 360] [--theme light|dark] [--tabs 6] [--optional]";

function parseArgs(argv) {
  const args = { chrome: process.env.CHROME || CHROMES.find((file) => existsSync(file)), width: "360", theme: "light", tabs: "6",
                 optional: false };
  for (let i = 0; i < argv.length; i += 1) {
    const key = argv[i];
    if (key === "--optional") {
      args.optional = true;
      continue;
    }
    if (!["--chrome", "--width", "--theme", "--tabs"].includes(key) || argv[i + 1] === undefined) {
      throw new Error(USAGE);
    }
    args[key.slice(2)] = argv[i + 1];
    i += 1;
  }
  if (!/^[1-9]\d*$/.test(args.width) || !/^[1-9]\d*$/.test(args.tabs) || !["light", "dark"].includes(args.theme)) {
    throw new Error(USAGE);
  }
  return args;
}

// The addresses of every page, as the sitemap and the picker write them (scripts/build-site-languages.py).
function addresses() {
  const out = [];
  for (const { code } of LANGS) {
    const base = code === "en" ? "/" : `/${code}/`;
    out.push(base, code === "en" ? "/changelog" : `${base}changelog.html`, `${base}privacy.html`, `${base}404.html`);
    if (code !== "ru") {
      out.push(`${base}downloads/`);
    }
  }
  return out;
}

// The file nginx answers an address with: a folder's index.html, /changelog is changelog.html.
function fileOf(address) {
  const name = decodeURIComponent(address.split(/[?#]/)[0]);
  const file = path.join(WEB, name.endsWith("/") ? `${name}index.html` : name);
  if (!file.startsWith(WEB + path.sep)) {
    return null;
  }
  for (const candidate of [file, `${file}.html`]) {
    if (existsSync(candidate) && statSync(candidate).isFile()) {
      return candidate;
    }
  }
  return null;
}

function serve() {
  const server = createServer((request, response) => {
    const file = fileOf(request.url);
    response.writeHead(file ? 200 : 404, { "content-type": TYPES[path.extname(file || ".html")] || "application/octet-stream" });
    response.end(readFileSync(file || path.join(WEB, "404.html")));
  });
  return new Promise((resolve) => server.listen(0, "127.0.0.1", () => resolve(server)));
}

// Runs in the page: its width and, when it is wider than the screen, the outermost elements that stick out.
function measure() {
  const screen = document.documentElement.clientWidth;
  const out = [];
  for (const el of document.body.querySelectorAll("*")) {
    const box = el.getBoundingClientRect();
    if (box.width === 0 || (box.right <= screen + 1 && box.left >= -1)) {
      continue;
    }
    let parent = el.parentElement;
    while (parent && parent !== document.body) {
      const outer = parent.getBoundingClientRect();
      if (outer.right > screen + 1 || outer.left < -1) {
        break;
      }
      parent = parent.parentElement;
    }
    if (parent === document.body || !parent) {
      const name = el.getAttribute("class") ? `.${el.getAttribute("class").trim().split(/\s+/)[0]}` : "";
      out.push(`${el.tagName.toLowerCase()}${name} ${Math.round(box.left)}..${Math.round(box.right)}`);
    }
  }
  return { width: document.documentElement.scrollWidth, screen, out: out.slice(0, 3) };
}

async function check(page, origin, address) {
  page.step = address;
  const loaded = page.waitFor("Page.loadEventFired", 30000);
  await page.send("Page.navigate", { url: origin + address });
  await loaded;
  await page.evaluate("document.fonts ? document.fonts.ready.then(() => true) : true");
  // The changelog draws its releases from /changelog.json once the page is there.
  await page.evaluate(`new Promise((done) => { const t0 = Date.now(); (function wait() {
    if (!document.querySelector(".cl-root") || document.querySelector(".cl-release, .cl-status:not([hidden])") || Date.now() - t0 > 4000) done(true);
    else setTimeout(wait, 100); })(); })`);
  await sleep(150);
  return page.evaluate(`(${measure})()`);
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (!args.chrome || !existsSync(args.chrome)) {
    if (args.optional) {
      console.log(`site at ${args.width} px: no Chrome found, skipped (pass --chrome PATH or set CHROME)`);
      return;
    }
    throw new Error("no Chrome found: pass --chrome PATH or set CHROME");
  }
  const width = Number(args.width);
  const server = await serve();
  const origin = `http://127.0.0.1:${server.address().port}`;
  const chrome = launchChrome(args.chrome);
  const problems = [];
  const queue = addresses();
  const total = queue.length;
  try {
    const cdp = await Cdp.connect(await chrome.endpoint);
    const tabs = await Promise.all(Array.from({ length: Number(args.tabs) }, async () => {
      const page = await Page.open(cdp, {});
      await page.send("Emulation.setDeviceMetricsOverride", { width, height: 800, deviceScaleFactor: 1, mobile: true });
      await page.send("Emulation.setEmulatedMedia", { features: [{ name: "prefers-color-scheme", value: args.theme }] });
      await page.send("Fetch.enable", { patterns: [{ urlPattern: "*" }] });
      page.cdp.listen((message) => {
        if (message.sessionId === page.sessionId && message.method === "Fetch.requestPaused") {
          const local = message.params.request.url.startsWith(origin);
          page.send(local ? "Fetch.continueRequest" : "Fetch.failRequest",
                    local ? { requestId: message.params.requestId } : { requestId: message.params.requestId, errorReason: "BlockedByClient" })
            .catch(() => {});
        }
      });
      return page;
    }));
    await Promise.all(tabs.map(async (page) => {
      while (queue.length) {
        const address = queue.shift();
        const seen = await check(page, origin, address);
        if (seen.width > seen.screen) {
          problems.push(`${address}: ${seen.width} px wide on a ${seen.screen} px screen (${seen.out.join(", ")})`);
        }
      }
    }));
    cdp.close();
  }
  finally {
    chrome.stop();
    server.close();
  }
  if (problems.length) {
    console.error(`ERROR: ${problems.length} of ${total} pages scroll sideways at ${width} px (${args.theme}):`);
    problems.sort().forEach((line) => console.error(`  ${line}`));
    process.exit(1);
  }
  console.log(`ok: ${total} pages at ${width} px (${args.theme}), none wider than the screen`);
}

main().catch((err) => {
  console.error(`ERROR: ${err.message}`);
  process.exit(1);
});
