#!/usr/bin/env node
// Layout shift of the home page (Cumulative Layout Shift, the Web Vital), as a lab run measures it: the English
// and Russian home pages, by default, at 390 px as a phone on a slow network with a slow processor and at 1440 px as
// a computer, in the light and the dark theme, each time with a fresh profile and no cache. Every layout shift a
// PerformanceObserver sees from the start of the page to 5 s after its load is added up (no input happens, so all
// count); the sum must stay under 0.1, and the elements that moved are named when it does not. On 19.12.2026 a lab
// run gave 0.693 at 1440 px: the gallery's script turned its row of stories into one story after the first paint
// (style.css, the class js).
//
// Each page is also loaded at both widths in the light theme with site.js held until the page has painted and its
// fonts have come, as on a slow line where it comes last: until then the theme button of the header is not seen, and
// what site.js changes then may move no element of the header. Without the hold site.js came after the first paint in
// some loads and before it in others; when after, the theme button it shows moved the menu button 46 px on a phone,
// and the load gave CLS 0.029 at 390 px instead of 0.000 (27.12.2026). The sum of these late loads is printed and not
// held to the limit: the main button, named then for the visitor's platform, can take a row more (0.113 on /ru/ at
// 390 px). Last, /downloads/, a page without site.js: its theme button, which nothing shows, takes no place there.
//
// The pages, the browser and where it runs: scripts/site-edge.mjs. Under two minutes.
//
// Usage: node --experimental-websocket scripts/check-site-cls.mjs [--pages "/ /ru/"] [--limit 0.1] [--chrome PATH]

import { Cdp, Page, launchChrome, sleep } from "../design/system/cdp.mjs";
import { EDGE, browserOrFail, onlyFrom, serve } from "./site-edge.mjs";

const USAGE = 'usage: node --experimental-websocket scripts/check-site-cls.mjs [--pages "/ /ru/"] [--limit 0.1] [--chrome PATH]';
// Throttling as the lab runs of PageSpeed do: a phone on a slow 4G with a processor four times slower, a computer on
// a fast line.
const VIEWS = {
  390: { metrics: { width: 390, height: 844, deviceScaleFactor: 2, mobile: true },
         network: { offline: false, latency: 150, downloadThroughput: 1.6 * 1024 * 1024 / 8, uploadThroughput: 750 * 1024 / 8 },
         cpu: 4 },
  1440: { metrics: { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false },
          network: { offline: false, latency: 40, downloadThroughput: 10 * 1024 * 1024 / 8, uploadThroughput: 10 * 1024 * 1024 / 8 },
          cpu: 1 },
};
// Runs in the page before anything else: every layout shift, with the elements that moved and how, and apart those
// of the header with both coordinates (they move sideways).
const OBSERVER = `(() => {
  window.__shifts = [];
  const name = (node) => !node || !node.nodeName ? "?" : node.nodeName.toLowerCase() +
    (node.id ? "#" + node.id : node.classList && node.classList.length ? "." + node.classList[0] : "");
  const inHead = (node) => {
    const element = node && node.nodeType === 1 ? node : node && node.parentElement;
    return !!(element && element.closest(".site-head"));
  };
  const place = (rect) => Math.round(rect.x) + "," + Math.round(rect.y);
  new PerformanceObserver((list) => {
    for (const entry of list.getEntries()) {
      if (entry.hadRecentInput) continue;
      const sources = entry.sources || [];
      window.__shifts.push({ value: entry.value, at: Math.round(entry.startTime), moved: sources.map((s) =>
        name(s.node) + " " + Math.round(s.previousRect.y) + "->" + Math.round(s.currentRect.y)),
        head: sources.filter((s) => inHead(s.node)).map((s) =>
          name(s.node) + " " + place(s.previousRect) + "->" + place(s.currentRect)) });
    }
  }).observe({ type: "layout-shift", buffered: true });
})();`;
// The theme button of the header: whether it is seen, whether it is still hidden, how wide it is.
const BUTTON = `(() => {
  const button = document.querySelector("[data-theme-toggle]");
  if (!button) return null;
  const style = getComputedStyle(button);
  return { seen: style.display !== "none" && style.visibility === "visible", hidden: button.hidden,
           width: Math.round(button.getBoundingClientRect().width) };
})()`;
// Null until the page has painted; then, once its fonts have come and a frame has been drawn with them, the time and
// the theme button. A late run lets site.js come at that time.
const READY = `(async () => {
  if (!performance.getEntriesByName("first-paint").length) return null;
  await document.fonts.ready;
  await new Promise((done) => { requestAnimationFrame(() => requestAnimationFrame(done)); setTimeout(done, 500); });
  return { at: Math.round(performance.now()), button: ${BUTTON} };
})()`;

function parseArgs(argv) {
  const args = { chrome: EDGE, pages: "/ /ru/", limit: "0.1" };
  for (let i = 0; i < argv.length; i += 2) {
    const key = argv[i];
    if (!["--chrome", "--pages", "--limit"].includes(key) || argv[i + 1] === undefined) {
      throw new Error(USAGE);
    }
    args[key.slice(2)] = argv[i + 1];
  }
  if (!(Number(args.limit) > 0) || !args.pages.trim()) {
    throw new Error(USAGE);
  }
  return args;
}

async function measure(cdp, origin, address, width, theme, late) {
  const { browserContextId } = await cdp.send("Target.createBrowserContext");
  try {
    const { targetId } = await cdp.send("Target.createTarget", { url: "about:blank", browserContextId });
    const { sessionId } = await cdp.send("Target.attachToTarget", { targetId, flatten: true });
    const page = new Page(cdp, sessionId, {});
    page.step = `${address} ${width} ${theme}`;
    await page.send("Page.enable");
    await page.send("Runtime.enable");
    await page.send("Network.enable");
    await page.send("Network.setCacheDisabled", { cacheDisabled: true });
    await page.send("Network.emulateNetworkConditions", VIEWS[width].network);
    await page.send("Emulation.setCPUThrottlingRate", { rate: VIEWS[width].cpu });
    await page.send("Emulation.setDeviceMetricsOverride", VIEWS[width].metrics);
    await page.send("Emulation.setEmulatedMedia", { features: [{ name: "prefers-color-scheme", value: theme }] });
    await page.send("Page.addScriptToEvaluateOnNewDocument", { source: OBSERVER });
    let held = null;
    const ready = async () => {
      for (let tries = 0; tries < 600 && !held; tries += 1) {
        held = await page.evaluate(READY).catch(() => null);
        if (!held) {
          await sleep(50);
        }
      }
    };
    await onlyFrom(page, origin, (url) => late && new URL(url).pathname === "/assets/site.js" ? ready() : null);
    const loaded = page.waitFor("Page.loadEventFired", 60000);
    await page.send("Page.navigate", { url: origin + address });
    await loaded;
    await sleep(5000);
    const shifts = await page.evaluate("window.__shifts");
    const button = await page.evaluate(BUTTON);
    return { cls: shifts.reduce((sum, shift) => sum + shift.value, 0), shifts, held, button };
  }
  finally {
    await cdp.send("Target.disposeBrowserContext", { browserContextId }).catch(() => {});
  }
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  browserOrFail(args.chrome, "check-site-cls.mjs");
  const limit = Number(args.limit);
  const server = await serve();
  const origin = `http://127.0.0.1:${server.address().port}`;
  const chrome = launchChrome(args.chrome);
  const pages = args.pages.split(/\s+/).filter(Boolean);
  const runs = [];
  for (const address of pages) {
    for (const width of [390, 1440]) {
      for (const theme of ["light", "dark"]) {
        runs.push({ address, width, theme, late: false });
      }
    }
  }
  for (const address of pages) {
    for (const width of [390, 1440]) {
      runs.push({ address, width, theme: "light", late: true });
    }
  }
  runs.push({ address: "/downloads/", width: 1440, theme: "light", late: false });
  const lines = [];
  let worst = 0;
  const problems = [];
  try {
    const cdp = await Cdp.connect(await chrome.endpoint);
    for (const { address, width, theme, late } of runs) {
      const { cls, shifts, held, button } = await measure(cdp, origin, address, width, theme, late);
      const where = `${address} at ${width} px, ${theme}${late ? ", site.js late" : ""}`;
      worst = late ? worst : Math.max(worst, cls);
      lines.push(`${address} ${width} px ${theme}${late ? " late" : ""}: ${cls.toFixed(3)}`);
      if (!late && cls >= limit) {
        const moved = shifts.filter((s) => s.value >= 0.01).slice(0, 3)
          .map((s) => `${s.value.toFixed(3)} at ${s.at} ms (${s.moved.slice(0, 4).join(", ")})`);
        problems.push(`${where}: CLS ${cls.toFixed(3)}, not under ${limit}: ${moved.join("; ")}`);
      }
      if (late && !held) {
        problems.push(`${where}: site.js could not be held until the page had painted`);
      }
      if (late && held && held.button && held.button.seen) {
        problems.push(`${where}: the theme button was seen before site.js came`);
      }
      const head = late && held ? shifts.filter((s) => s.at >= held.at).flatMap((s) => s.head) : [];
      if (head.length) {
        problems.push(`${where}: what site.js changed moved the header: ${head.slice(0, 4).join(", ")}`);
      }
      if (button && button.hidden && button.width > 0) {
        problems.push(`${where}: the theme button takes ${button.width} px, though nothing shows it`);
      }
    }
    cdp.close();
  }
  finally {
    chrome.stop();
    server.close();
  }
  if (problems.length) {
    console.error("ERROR: the pages move as they load:");
    problems.forEach((line) => console.error(`  ${line}`));
    process.exit(1);
  }
  console.log(`ok: CLS under ${limit} (at most ${worst.toFixed(3)}; late loads not held to it), the header still as ` +
              `site.js comes late: ${lines.join("; ")}`);
}

main().catch((err) => {
  console.error(`ERROR: ${err.message}`);
  process.exit(1);
});
