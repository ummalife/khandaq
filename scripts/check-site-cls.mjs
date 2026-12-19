#!/usr/bin/env node
// Layout shift of the home page (Cumulative Layout Shift, the Web Vital), as a lab run measures it: the English
// and Russian home pages, by default, at 390 px as a phone on a slow network with a slow processor and at 1440 px as
// a computer, in the light and the dark theme, each time with a fresh profile and no cache. Every layout shift a
// PerformanceObserver sees from the start of the page to 5 s after its load is added up (no input happens, so all
// count); the sum must stay under 0.1, and the elements that moved are named when it does not. On 19.12.2026 a lab
// run gave 0.693 at 1440 px: the gallery's script turned its row of stories into one story after the first paint
// (style.css, the class js).
//
// The pages, the browser and where it runs: scripts/site-edge.mjs. About a minute.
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
// Runs in the page before anything else: every layout shift, with the elements that moved and how.
const OBSERVER = `(() => {
  window.__shifts = [];
  const name = (node) => !node || !node.nodeName ? "?" : node.nodeName.toLowerCase() +
    (node.id ? "#" + node.id : node.classList && node.classList.length ? "." + node.classList[0] : "");
  new PerformanceObserver((list) => {
    for (const entry of list.getEntries()) {
      if (entry.hadRecentInput) continue;
      window.__shifts.push({ value: entry.value, at: Math.round(entry.startTime), moved: (entry.sources || []).map((s) =>
        name(s.node) + " " + Math.round(s.previousRect.y) + "->" + Math.round(s.currentRect.y)) });
    }
  }).observe({ type: "layout-shift", buffered: true });
})();`;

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

async function measure(cdp, origin, address, width, theme) {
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
    await onlyFrom(page, origin);
    const loaded = page.waitFor("Page.loadEventFired", 60000);
    await page.send("Page.navigate", { url: origin + address });
    await loaded;
    await sleep(5000);
    const shifts = await page.evaluate("window.__shifts");
    return { cls: shifts.reduce((sum, shift) => sum + shift.value, 0), shifts };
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
  const lines = [];
  let worst = 0;
  const problems = [];
  try {
    const cdp = await Cdp.connect(await chrome.endpoint);
    for (const address of args.pages.split(/\s+/).filter(Boolean)) {
      for (const width of [390, 1440]) {
        for (const theme of ["light", "dark"]) {
          const { cls, shifts } = await measure(cdp, origin, address, width, theme);
          worst = Math.max(worst, cls);
          lines.push(`${address} ${width} px ${theme}: ${cls.toFixed(3)}`);
          if (cls >= limit) {
            const moved = shifts.filter((s) => s.value >= 0.01).slice(0, 3)
              .map((s) => `${s.value.toFixed(3)} at ${s.at} ms (${s.moved.slice(0, 4).join(", ")})`);
            problems.push(`${address} at ${width} px, ${theme}: CLS ${cls.toFixed(3)}, not under ${limit}: ${moved.join("; ")}`);
          }
        }
      }
    }
    cdp.close();
  }
  finally {
    chrome.stop();
    server.close();
  }
  if (problems.length) {
    console.error("ERROR: the home page shifts as it loads:");
    problems.forEach((line) => console.error(`  ${line}`));
    process.exit(1);
  }
  console.log(`ok: CLS under ${limit} (at most ${worst.toFixed(3)}): ${lines.join("; ")}`);
}

main().catch((err) => {
  console.error(`ERROR: ${err.message}`);
  process.exit(1);
});
