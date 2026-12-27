#!/usr/bin/env node
// Sideways scroll on a phone: every page of khandaq.org in every language (the home page, the
// changelog, the privacy policy, the download mirror and the 404 page) is opened at 360 px in headless
// Chrome, with the DevTools driver of design/system/cdp.mjs, and must be no wider than the screen. On
// 19.12.2026 three things made a page wider: a long language name in the header pushed the menu off the
// screen, the mirror's link back did the same, and a key's fingerprint in a release note widened the
// changelog. The tools of the header (the language, the theme, the menu) must also stand at the end of its
// row, as on the phone of the design kit: under 820 px, with the links hidden, they stood after the mark
// until 27.12.2026, 40 px short of the end at 390 px.
//
// The pages, the browser and where it runs: scripts/site-edge.mjs. About 15 s.
//
// Usage: node --experimental-websocket scripts/check-site-overflow.mjs [--width 360] [--theme light|dark] [--tabs 6]
//        [--chrome PATH]   (another browser than Edge, one that is nobody's own)

import { Cdp, Page, launchChrome, sleep } from "../design/system/cdp.mjs";
import { EDGE, LANGS, browserOrFail, onlyFrom, serve } from "./site-edge.mjs";

const USAGE = "usage: node --experimental-websocket scripts/check-site-overflow.mjs [--width 360] [--theme light|dark] [--tabs 6] [--chrome PATH]";

function parseArgs(argv) {
  const args = { chrome: EDGE, width: "360", theme: "light", tabs: "6" };
  for (let i = 0; i < argv.length; i += 2) {
    const key = argv[i];
    if (!["--chrome", "--width", "--theme", "--tabs"].includes(key) || argv[i + 1] === undefined) {
      throw new Error(USAGE);
    }
    args[key.slice(2)] = argv[i + 1];
  }
  if (!/^[1-9]\d*$/.test(args.width) || !/^[1-9]\d*$/.test(args.tabs) || !["light", "dark"].includes(args.theme)) {
    throw new Error(USAGE);
  }
  return args;
}

// The addresses of every page, as the sitemap and the picker write them (scripts/build-site-languages.py):
// /ru/downloads/ too since 19.12.2026.
function addresses() {
  const out = [];
  for (const { code } of LANGS) {
    const base = code === "en" ? "/" : `/${code}/`;
    out.push(base, code === "en" ? "/changelog" : `${base}changelog.html`, `${base}privacy.html`, `${base}downloads/`,
             `${base}404.html`);
  }
  return out;
}

// Runs in the page: its width and, when it is wider than the screen, the outermost elements that stick out; and how
// far short of the end of the header's row its tools stop.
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
  const row = document.querySelector(".site-head > .wrap");
  const tools = row && row.querySelector(":scope > .head-tools");
  let short = 0;
  if (tools) {
    const style = getComputedStyle(row);
    const edge = row.getBoundingClientRect();
    const box = tools.getBoundingClientRect();
    short = style.direction === "rtl" ? box.left - (edge.left + parseFloat(style.paddingLeft))
                                      : edge.right - parseFloat(style.paddingRight) - box.right;
  }
  return { width: document.documentElement.scrollWidth, screen, out: out.slice(0, 3), short: Math.round(short) };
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
  browserOrFail(args.chrome, "check-site-overflow.mjs");
  const width = Number(args.width);
  const server = await serve();
  const origin = `http://127.0.0.1:${server.address().port}`;
  const chrome = launchChrome(args.chrome);
  const problems = [];
  const short = [];
  const queue = addresses();
  const total = queue.length;
  try {
    const cdp = await Cdp.connect(await chrome.endpoint);
    const tabs = await Promise.all(Array.from({ length: Number(args.tabs) }, async () => {
      const page = await Page.open(cdp, {});
      await page.send("Emulation.setDeviceMetricsOverride", { width, height: 800, deviceScaleFactor: 1, mobile: true });
      await page.send("Emulation.setEmulatedMedia", { features: [{ name: "prefers-color-scheme", value: args.theme }] });
      await onlyFrom(page, origin);
      return page;
    }));
    await Promise.all(tabs.map(async (page) => {
      while (queue.length) {
        const address = queue.shift();
        const seen = await check(page, origin, address);
        if (seen.width > seen.screen) {
          problems.push(`${address}: ${seen.width} px wide on a ${seen.screen} px screen (${seen.out.join(", ")})`);
        }
        if (seen.short > 1) {
          short.push(`${address}: ${seen.short} px short`);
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
  }
  if (short.length) {
    console.error(`ERROR: on ${short.length} of ${total} pages at ${width} px the tools of the header stop short of ` +
                  "the end of its row:");
    short.sort().slice(0, 12).forEach((line) => console.error(`  ${line}`));
    if (short.length > 12) {
      console.error(`  and ${short.length - 12} more`);
    }
  }
  if (problems.length || short.length) {
    process.exit(1);
  }
  console.log(`ok: ${total} pages at ${width} px (${args.theme}), none wider than the screen, the tools of the header ` +
              "at the end of its row");
}

main().catch((err) => {
  console.error(`ERROR: ${err.message}`);
  process.exit(1);
});
