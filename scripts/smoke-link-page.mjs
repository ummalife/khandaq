#!/usr/bin/env node
// Smoke run of the invitation page (web/link.html, docs/LINKS.md section 11) in headless Chrome, with
// the DevTools driver of design/system/cdp.mjs. Not part of the deploy: it needs Chrome.
//
// The page reads the address it is opened at, so it is opened at https://khandaq.org itself: the
// browser's requests are answered from this checkout through DevTools (Fetch.fulfillRequest), never
// from the network. The page comes at /<one letter> with the headers of
// infra/nginx/khandaq-link-security-headers.conf, and the long-cached files as published, minified
// (scripts/version-site-assets.py --out). Routing itself is nginx's and is not exercised here: run
// nginx -t and a request per path against the real config for that. The page is opened as an iPhone, an
// Android phone, Windows and macOS, in both themes and both languages, and for a group link, a damaged
// link, a link of a newer version, browsers inside other apps and a clipboard that refuses; and for a link
// of an appearance (kind a, 10.12.2026) on each platform, in Russian, English, Arabic and Japanese.
//
// The run fails on any script error, console error (a CSP refusal is one), failed resource, sideways
// scroll, a name from the link anywhere on the page, or a button that does not lead where the
// contract says. Nothing leaves the machine and nothing reaches the clipboard: every request that is
// not to khandaq.org fails in the browser, every press on a link is held in the page (an app scheme
// would otherwise start an installed app), and both ways to copy are replaced by a recorder. The frame
// a computer's page hands the link to the app with (section 11.6) is recorded and never loads.
//
// Usage: node scripts/smoke-link-page.mjs [--out DIR] [--chrome PATH]

import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";
import { Cdp, Page, launchChrome, sleep } from "../design/system/cdp.mjs";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const WEB = path.join(ROOT, "web");
const SNIPPET = path.join(ROOT, "infra", "nginx", "khandaq-link-security-headers.conf");
const VECTORS = JSON.parse(readFileSync(path.join(ROOT, "tools", "links", "link_vectors.json"), "utf8"));
const VECTORS_TEXT = createRequire(import.meta.url)(path.join(WEB, "assets", "link.js")).text;
const APPEARANCE_LINKS = JSON.parse(readFileSync(path.join(ROOT, "tools", "appearance", "exchange_vectors.json"), "utf8")).links;
const PLAY_PLAIN = "https://play.google.com/store/apps/details?id=com.khandaq.messenger";
const DEFAULT_CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome";

const TYPES = {
  ".html": "text/html; charset=utf-8", ".css": "text/css", ".js": "application/javascript",
  ".png": "image/png", ".svg": "image/svg+xml", ".woff2": "font/woff2", ".json": "application/json",
  ".txt": "text/plain",
};

const AGENTS = {
  iphone: {
    view: { width: 390, height: 844, deviceScaleFactor: 2, mobile: true },
    touch: true,
    userAgent: "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1",
    platform: "iPhone",
  },
  android: {
    view: { width: 412, height: 915, deviceScaleFactor: 2, mobile: true },
    touch: true,
    userAgent: "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
    platform: "Linux armv8l",
    metadata: { platform: "Android", platformVersion: "14", architecture: "", model: "Pixel 8", mobile: true },
  },
  windows: {
    view: { width: 1366, height: 900, deviceScaleFactor: 1, mobile: false },
    userAgent: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    platform: "Win32",
    metadata: { platform: "Windows", platformVersion: "15.0.0", architecture: "x86", model: "", mobile: false },
  },
  macos: {
    view: { width: 1440, height: 900, deviceScaleFactor: 1, mobile: false },
    userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
    platform: "MacIntel",
    metadata: { platform: "macOS", platformVersion: "15.1.0", architecture: "arm", model: "", mobile: false },
  },
};

// In-app browsers: what section 11.5 asks the page to recognise.
const IN_APP = {
  "iphone-instagram": { ...AGENTS.iphone, userAgent: "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Instagram 330.0.0.0" },
  "android-telegram": { ...AGENTS.android, userAgent: "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36 Telegram-Android/11.0.0" },
};

const EXPECT_MAIN = {
  iphone: /^https:\/\/apps\.apple\.com\/us\/app\/khandaq-secure-messenger\/id6778094710$/,
  android: /^https:\/\/play\.google\.com\/store\/apps\/details\?id=com\.khandaq\.messenger&referrer=khandaq%3A%2F%2F/,
  windows: /^https:\/\/github\.com\/ummalife\/khandaq\/releases\/download\/v[0-9.]+\/khandaq-windows-installer\.exe$/,
  macos: /^https:\/\/github\.com\/ummalife\/khandaq\/releases\/download\/v[0-9.]+\/khandaq-macos\.zip$/,
};

// Recorded copies instead of the clipboard, presses on links held in the page, and the address of a
// frame recorded instead of loaded (an installed app would take it).
const STUBS = `(() => {
  const copies = [];
  window.__copies = copies;
  window.__presses = [];
  window.__frames = [];
  Object.defineProperty(HTMLIFrameElement.prototype, "src", {
    set(value) { window.__frames.push(String(value)); },
    get() { return ""; },
    configurable: true,
  });
  const recorder = {
    writeText(value) {
      copies.push(["writeText", String(value)]);
      return window.__clipboardRefuses ? Promise.reject(new Error("refused")) : Promise.resolve();
    },
  };
  Object.defineProperty(Navigator.prototype, "clipboard", { get: () => recorder, configurable: true });
  const exec = Document.prototype.execCommand;
  Document.prototype.execCommand = function (command) {
    if (String(command).toLowerCase() === "copy") {
      const active = document.activeElement;
      const selected = active && "value" in active ? active.value.slice(active.selectionStart, active.selectionEnd) : String(getSelection());
      copies.push(["execCommand", selected]);
      return !window.__clipboardRefuses;
    }
    return exec.apply(this, arguments);
  };
  addEventListener("click", (event) => {
    const anchor = event.target.closest && event.target.closest("a[href]");
    if (anchor) {
      window.__presses.push(anchor.href);
      event.preventDefault();
    }
  }, true);
})();`;

function parseArgs(argv) {
  const args = { out: path.join(tmpdir(), "khandaq-link-page-smoke"), chrome: process.env.CHROME || DEFAULT_CHROME };
  for (let i = 0; i < argv.length; i += 2) {
    const key = argv[i];
    if (!["--out", "--chrome"].includes(key) || argv[i + 1] === undefined) {
      throw new Error(`usage: node scripts/smoke-link-page.mjs [--out DIR] [--chrome PATH] (got ${key})`);
    }
    args[key.slice(2)] = argv[i + 1];
  }
  return args;
}

function linkHeaders() {
  const headers = [];
  for (const m of readFileSync(SNIPPET, "utf8").matchAll(/^add_header\s+(\S+)\s+(?:"([^"]*)"|(\S+))\s+always;$/gm)) {
    headers.push({ name: m[1], value: m[2] ?? m[3] });
  }
  if (!headers.some((h) => h.name === "Content-Security-Policy" && h.value.includes("script-src 'self'"))) {
    throw new Error(`${SNIPPET} has no script-src 'self'`);
  }
  return headers;
}

// What the site answers for a path, from this checkout: the page at /<one letter>, the published
// long-cached files, the rest of web/ as it is.
function respond(published, pageHeaders, address) {
  let file = null;
  let headers = [];
  if (/^\/[a-z]$/.test(address)) {
    // KHANDAQ (task 46): as nginx's try_files, the kind's copy with its own link preview, or else link.html.
    const own = path.join(WEB, `link-${address.slice(1)}.html`);
    file = statSync(own, { throwIfNoEntry: false })?.isFile() ? own : path.join(WEB, "link.html");
    headers = pageHeaders;
  }
  else if (address !== "/link.html" && !address.startsWith("/link-")) {
    for (const base of [published, WEB]) {
      const candidate = path.resolve(base, `.${address}`);
      if (candidate.startsWith(base + path.sep) && statSync(candidate, { throwIfNoEntry: false })?.isFile()) {
        file = candidate;
        break;
      }
    }
  }
  if (!file) {
    return { responseCode: 404, responseHeaders: [{ name: "Content-Type", value: "text/plain" }], body: Buffer.from("not found").toString("base64") };
  }
  return {
    responseCode: 200,
    responseHeaders: [{ name: "Content-Type", value: TYPES[path.extname(file)] || "application/octet-stream" }, ...headers],
    body: readFileSync(file).toString("base64"),
  };
}

// Answer khandaq.org from the checkout; fail everything else in the browser.
async function intercept(page, published) {
  const pageHeaders = linkHeaders();
  page.cdp.listen((message) => {
    if (message.sessionId !== page.sessionId || message.method !== "Fetch.requestPaused") {
      return;
    }
    const { requestId, request } = message.params;
    const url = new URL(request.url);
    if (url.protocol === "https:" && url.host === "khandaq.org") {
      page.send("Fetch.fulfillRequest", { requestId, ...respond(published, pageHeaders, decodeURIComponent(url.pathname)) });
    }
    else {
      page.blocked.push(request.url);
      page.send("Fetch.failRequest", { requestId, errorReason: "BlockedByClient" });
    }
  });
  await page.send("Fetch.enable", { patterns: [{ urlPattern: "*", requestStage: "Request" }] });
}

function vector(section, id) {
  const found = VECTORS[section].find((v) => v.id === id);
  if (!found) {
    throw new Error(`no ${section} vector ${id}`);
  }
  return found;
}

async function open(page, agent, theme, lang, link, extra = "", settle = true) {
  await page.send("Emulation.setDeviceMetricsOverride", agent.view);
  await page.send("Emulation.setTouchEmulationEnabled", { enabled: Boolean(agent.touch), maxTouchPoints: agent.touch ? 5 : 1 });
  await page.send("Emulation.setEmulatedMedia", { features: [{ name: "prefers-color-scheme", value: theme }, { name: "prefers-reduced-motion", value: "reduce" }] });
  const accept = { ru: "ru-RU,ru", en: "en-US,en" }[lang] || lang;
  const override = { userAgent: agent.userAgent, acceptLanguage: accept, platform: agent.platform };
  if (agent.metadata) {
    override.userAgentMetadata = { brands: [{ brand: "Chromium", version: "131" }], fullVersion: "131.0.0.0", ...agent.metadata };
  }
  await page.send("Emulation.setUserAgentOverride", override);
  const blank = page.waitFor("Page.loadEventFired");
  await page.send("Page.navigate", { url: "about:blank" });
  await blank;
  const loaded = page.waitFor("Page.loadEventFired");
  await page.send("Page.navigate", { url: link });
  await loaded;
  if (extra) {
    await page.evaluate(extra);
  }
  await page.evaluate("document.fonts ? document.fonts.ready.then(() => true) : true");
  await sleep(500);
  if (settle) {
    await settled(page);
  }
}

// The words of "Opening Khandaq" in every language of the page (Russian and English in the script, the others in
// their link.json).
const OPENING_TITLES = VECTORS_TEXT.en && createRequire(import.meta.url)(path.join(WEB, "assets", "link.js")).languages
  .map((l) => (VECTORS_TEXT[l] ? VECTORS_TEXT[l].titleOpening : JSON.parse(readFileSync(path.join(WEB, l, "link.json"), "utf8")).text.titleOpening));
const OPENING = new RegExp(`^(${OPENING_TITLES.map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")).join("|")})$`);

// A computer's page first waits to see whether the app took the link (section 11.6); most checks are
// about what it shows after that.
async function settled(page) {
  for (let i = 0; i < 40; i += 1) {
    if (!OPENING.test(await page.evaluate("document.querySelector('[data-inv-title]').textContent"))) {
      return;
    }
    await sleep(100);
  }
}

function state(page) {
  return page.evaluate(`(() => {
    const q = (s) => document.querySelector(s);
    const shown = (s) => { const n = q(s); return Boolean(n && !n.hidden && n.getClientRects().length); };
    return {
      lang: document.documentElement.lang,
      title: document.title,
      h1: q("[data-inv-title]").textContent,
      label: shown("[data-inv-label]") ? q("[data-inv-label]").textContent : null,
      caption: shown("[data-inv-caption]"),
      steps: shown("[data-inv-steps]") ? Array.from(document.querySelectorAll("[data-inv-steps] li"), (li) => li.textContent) : null,
      lead: q("[data-inv-lead]").textContent,
      main: shown("[data-inv-main]") ? q("[data-inv-main]").getAttribute("href") : null,
      mainText: q("[data-inv-main]").textContent,
      choose: shown("[data-inv-choose]"),
      open: shown("[data-inv-open]") ? q("[data-inv-open]").getAttribute("href") : null,
      openText: q("[data-inv-open]").textContent,
      copy: shown("[data-inv-copy]"),
      inApp: shown("[data-inv-inapp]") ? q("[data-inv-inapp-text]").textContent : null,
      browser: shown("[data-inv-browser]") ? q("[data-inv-browser]").getAttribute("href") : null,
      yours: (q(".dl-row.is-yours") || {}).dataset?.platform || null,
      status: q("[data-inv-status]").textContent,
      field: shown("[data-inv-field]") ? q("[data-inv-field-input]").value : null,
      text: document.body.innerText,
      html: document.documentElement.outerHTML,
      sideways: document.documentElement.scrollWidth > innerWidth,
    };
  })()`);
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  mkdirSync(args.out, { recursive: true });
  const published = mkdtempSync(path.join(tmpdir(), "khandaq-link-published-"));
  const built = spawnSync("python3", ["-I", path.join(ROOT, "scripts", "version-site-assets.py"), "--out", published], { encoding: "utf8" });
  if (built.status !== 0) {
    throw new Error(`version-site-assets.py --out failed: ${built.stderr}`);
  }
  const chrome = launchChrome(args.chrome);
  const failures = [];
  let page = null;
  let cdp = null;
  const check = (condition, what) => {
    if (!condition) {
      failures.push(`${page.step}: ${what}`);
    }
  };

  try {
    cdp = await Cdp.connect(await chrome.endpoint);
    page = await Page.open(cdp, args);
    page.blocked = [];
    await intercept(page, published);
    await page.send("Page.addScriptToEvaluateOnNewDocument", { source: STUBS });

    const named = vector("build_cases", "build-u-name");
    const userLink = named.expect.web;
    const hint = userLink.split("#")[1].split(".")[2];
    const nameWords = named.name.split(/\s+/);

    // The matrix: four platforms, two themes, two languages, a contact's link that carries a name.
    for (const [platform, agent] of Object.entries(AGENTS)) {
      for (const theme of ["light", "dark"]) {
        for (const lang of ["ru", "en"]) {
          page.step = `${platform}-${theme}-${lang}`;
          await open(page, agent, theme, lang, userLink);
          const s = await state(page);
          check(s.lang === lang, `html lang is ${s.lang}`);
          check(s.yours === (platform === "iphone" ? "ios" : platform), `the platform row is ${s.yours}`);
          check(EXPECT_MAIN[platform].test(s.main || ""), `the main button leads to ${s.main}`);
          check(!/0JjRg|%30%4A|Иса|Дагестани/.test((s.main || "") + s.text + s.title), "the name from the link shows on the page or in the main address");
          for (const word of nameWords) {
            check(!s.html.includes(word), `the name word ${word} is in the document`);
          }
          check(s.label && /^(Контакт|Contact) #529308$/.test(s.label.trim()), `the key label is ${s.label}`);
          if (platform === "android") {
            check(s.open && s.open.startsWith("intent://u/1.") && s.open.includes(";package=com.khandaq.messenger;") && s.open.includes("S.browser_fallback_url=https%3A%2F%2Fplay.google.com"), `the open button leads to ${s.open}`);
            check(!/0JjRg/.test(decodeURIComponent(s.main)), "the Play referrer carries the name");
          }
          else {
            check(s.open && s.open.startsWith("khandaq://u/1.") && s.open.includes(hint), `the open button leads to ${s.open}`);
            check(/Уже установили|Installed already/.test(s.openText), `the open button says ${s.openText}`);
          }
          check(s.copy, "no Copy link button for a valid link");
          check(!s.sideways, "the page scrolls sideways");
          await page.shot(`user-${platform}-${theme}-${lang}`);
        }
      }
    }

    // A press on an install button copies the full web link (LINKS.md 9.2), on a press, not before.
    page.step = "iphone-install-press";
    await open(page, AGENTS.iphone, "light", "ru", userLink);
    check((await page.evaluate("window.__copies.length")) === 0, "something was copied before any press");
    await page.click(null, "[data-inv-main]");
    await sleep(300);
    const copies = await page.evaluate("window.__copies");
    check(copies.length >= 1 && copies[0][1] === userLink, `the install press copied ${JSON.stringify(copies)}`);
    check((await page.evaluate("window.__presses")).length === 1, "the install press did not go on to the store");
    await page.shot("press-iphone-install-ru");

    // The Android install press needs no copy: the Play referrer carries the link.
    page.step = "android-install-press";
    await open(page, AGENTS.android, "light", "ru", userLink);
    await page.click(null, "[data-inv-main]");
    await sleep(300);
    check((await page.evaluate("window.__copies.length")) === 0, "the Android install press copied the link");

    // A clipboard that refuses both ways: the link is shown to copy by hand.
    page.step = "macos-copy-refused";
    await open(page, AGENTS.macos, "light", "ru", userLink, "window.__clipboardRefuses = true");
    await page.click(null, "[data-inv-copy]");
    await sleep(400);
    let s = await state(page);
    check(s.field === userLink, `the fallback field holds ${s.field}`);
    await page.shot("copy-refused-macos-ru");

    // Copy works: the status says so.
    page.step = "windows-copy";
    await open(page, AGENTS.windows, "dark", "en", userLink);
    await page.click(null, "[data-inv-copy]");
    await sleep(300);
    s = await state(page);
    check(/copied/i.test(s.status), `the status after Copy is ${s.status}`);
    await page.shot("copy-windows-dark-en");

    // A group, a damaged link, a link of a newer version.
    page.step = "group-android";
    await open(page, AGENTS.android, "light", "ru", vector("build_cases", "build-g-name").expect.web);
    s = await state(page);
    check(/групп/.test(s.h1) && /^Группа #FE6604$/.test((s.label || "").trim()), `the group page says ${s.h1} / ${s.label}`);
    check(!s.html.includes("Семья"), "the group name is in the document");
    await page.shot("group-android-light-ru");

    page.step = "damaged-iphone";
    await open(page, AGENTS.iphone, "dark", "ru", vector("parse_cases", "edited-id-digit").input);
    s = await state(page);
    check(s.lead === VECTORS.messages.damaged.ru && !s.open && !s.copy && !s.label, `the damaged page: ${s.lead} open=${s.open} copy=${s.copy}`);
    await page.shot("damaged-iphone-dark-ru");

    page.step = "update-windows";
    await open(page, AGENTS.windows, "light", "en", vector("parse_cases", "version-2").input);
    s = await state(page);
    check(s.lead === VECTORS.messages.update.en && !s.open, `the update page: ${s.lead}`);
    await page.shot("update-windows-light-en");

    // A link of an appearance (docs/LINKS.md 11.2): what it carries and how to import it, no key label, no
    // invitation caption, no referrer to Google Play, no copy on an install press, no word of updating.
    const appearanceLink = APPEARANCE_LINKS.find((v) => v.case === "a link this version makes").input;
    const appearanceBody = appearanceLink.split("#")[1];
    const wordsOf = (lang) => (VECTORS_TEXT[lang] ? VECTORS_TEXT[lang] : JSON.parse(readFileSync(path.join(WEB, lang, "link.json"), "utf8")).text);
    for (const [platform, agent, theme, lang] of [["android", AGENTS.android, "light", "ru"], ["android", AGENTS.android, "dark", "en"],
      ["iphone", AGENTS.iphone, "light", "en"], ["iphone", AGENTS.iphone, "dark", "ar"], ["windows", AGENTS.windows, "light", "en"],
      ["windows", AGENTS.windows, "dark", "ja"], ["macos", AGENTS.macos, "light", "ru"]]) {
      page.step = `appearance-${platform}-${theme}-${lang}`;
      const t = wordsOf(lang);
      await open(page, agent, theme, lang, appearanceLink);
      s = await state(page);
      const phone = platform === "android" || platform === "iphone";
      check(s.h1 === t.titleAppearance && s.lead === t.leadAppearance, `the appearance page says ${s.h1} / ${s.lead}`);
      check(!s.label && !s.caption, `an appearance shows a key label (${s.label}) or the invitation caption (${s.caption})`);
      check(JSON.stringify(s.steps) === JSON.stringify(phone ? t.stepsAppearancePhone : t.stepsAppearanceCopy), `the steps are ${JSON.stringify(s.steps)}`);
      check(!/Update|Обновите/.test(s.h1 + s.lead + (s.steps || []).join(" ")), "the appearance page asks to update the app");
      check(s.copy, "no Copy link button for an appearance");
      if (platform === "android") {
        check(s.open === `intent://a/${appearanceBody}#Intent;scheme=khandaq;package=com.khandaq.messenger;S.browser_fallback_url=${encodeURIComponent(PLAY_PLAIN)};end`, `the open button leads to ${s.open}`);
        check(s.main === PLAY_PLAIN, `the main button leads to ${s.main}, with a referrer`);
      }
      else {
        check(s.open === `khandaq://a/${appearanceBody}`, `the open button leads to ${s.open}`);
        check(EXPECT_MAIN[platform].test(s.main || ""), `the main button leads to ${s.main}`);
      }
      const playButtons = await page.evaluate(`Array.from(document.querySelectorAll('[data-dl-list] [data-store="play"]'), (a) => a.href)`);
      check(playButtons.every((href) => href === PLAY_PLAIN), `a Play button of the list carries ${JSON.stringify(playButtons)}`);
      check(!s.sideways, "the page scrolls sideways");
      await page.shot(`appearance-${platform}-${theme}-${lang}`);
      await page.click(null, "[data-inv-main]");
      await sleep(300);
      check((await page.evaluate("window.__copies.length")) === 0, "the install press copied the appearance link");
    }

    page.step = "appearance-copy-macos";
    await open(page, AGENTS.macos, "dark", "en", appearanceLink);
    await page.click(null, "[data-inv-copy]");
    await sleep(300);
    s = await state(page);
    const appearanceCopies = await page.evaluate("window.__copies");
    check(appearanceCopies.length >= 1 && appearanceCopies[0][1] === appearanceLink, `Copy link copied ${JSON.stringify(appearanceCopies)}`);
    check(/copied/i.test(s.status), `the status after Copy is ${s.status}`);
    await page.shot("appearance-copy-macos-dark-en");

    page.step = "appearance-opening-windows";
    await open(page, AGENTS.windows, "light", "ru", appearanceLink, "", false);
    s = await state(page);
    check(s.h1 === VECTORS_TEXT.ru.titleOpening && !s.label && !s.caption, `while opening an appearance the page says ${s.h1}, label ${s.label}`);
    check(JSON.stringify(await page.evaluate("window.__frames")) === JSON.stringify([`khandaq://a/${appearanceBody}`]), "the appearance was not handed to the app once");
    await page.shot("appearance-opening-windows-light-ru");

    for (const [name, wanted] of [["a version from the future (its check right)", VECTORS.messages.update.en],
      ["a payload above its limit", VECTORS.messages.damaged.en], ["a check that does not match", VECTORS.messages.damaged.en]]) {
      page.step = `appearance-refused-${name}`;
      await open(page, AGENTS.windows, "light", "en", APPEARANCE_LINKS.find((v) => v.case === name).input);
      s = await state(page);
      check(s.lead === wanted && !s.open && !s.copy, `the page for ${name}: ${s.lead}`);
    }

    // hashchange: a new fragment in the same document is read again (a damaged link, then the fixed one).
    page.step = "hashchange";
    await open(page, AGENTS.macos, "light", "en", vector("parse_cases", "edited-id-digit").input);
    s = await state(page);
    check(/damaged/.test(s.h1), `before hashchange the page says ${s.h1}`);
    await page.evaluate(`location.hash = ${JSON.stringify(userLink.split("#")[1])}; true`);
    await sleep(500);
    await settled(page);
    s = await state(page);
    check(/invited/.test(s.h1) && s.copy, `after hashchange the page says ${s.h1}`);
    check((await page.evaluate("window.__frames.length")) === 1, "the fixed link was not handed to the app once");

    // Section 11.6: on a computer the link goes to an installed app at once, through one hidden frame.
    const scheme = vector("build_cases", "build-u-name").expect.scheme;
    for (const [platform, agent] of [["windows", AGENTS.windows], ["macos", AGENTS.macos]]) {
      for (const lang of ["ru", "en"]) {
        page.step = `opening-${platform}-${lang}`;
        await open(page, agent, "light", lang, userLink, "", false);
        s = await state(page);
        const frames = await page.evaluate("window.__frames");
        check(s.h1 === VECTORS_TEXT[lang].titleOpening && s.lead === VECTORS_TEXT[lang].leadOpening, `while opening the page says ${s.h1} / ${s.lead}`);
        check(s.label && /#529308$/.test(s.label.trim()) && !s.main && !s.open && !s.copy, "while opening the page offers buttons or no key label");
        check(frames.length === 1 && frames[0] === scheme, `the frames handed over: ${JSON.stringify(frames)}`);
        check((await page.evaluate("window.__presses.length")) === 0, "the hand-over pressed a link");
        await page.shot(`opening-${platform}-light-${lang}`);
        await sleep(1700);
        s = await state(page);
        check(/invited|пригласили/.test(s.h1) && s.main && s.open && s.copy, `after the wait the page says ${s.h1}, main ${s.main}`);
        check((await page.evaluate("window.__frames.length")) === 1, "the link was handed over more than once");
      }
    }

    // The prompt or the app takes the focus: the page waits for the visitor to come back.
    page.step = "opening-windows-left";
    await open(page, AGENTS.windows, "dark", "ru", userLink, "", false);
    await page.evaluate("document.hasFocus = () => false; dispatchEvent(new Event('blur')); true");
    await sleep(2300);
    s = await state(page);
    check(s.h1 === VECTORS_TEXT.ru.titleOpening, `away from the page, after the wait it says ${s.h1}`);
    await page.shot("opening-windows-dark-ru");
    await page.evaluate("document.hasFocus = () => true; dispatchEvent(new Event('focus')); true");
    await sleep(200);
    s = await state(page);
    check(/пригласили/.test(s.h1) && s.open, `back on the page it says ${s.h1}`);

    // Safari on a Mac, a phone and a browser inside an app: nothing is handed over, the invitation at once.
    const safari = { ...AGENTS.macos, userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15" };
    for (const [name, agent] of [["safari-macos", safari], ["android", AGENTS.android], ["iphone", AGENTS.iphone],
      ["inapp-telegram-android", IN_APP["android-telegram"]]]) {
      page.step = `no-hand-over-${name}`;
      await open(page, agent, "light", "en", userLink, "", false);
      s = await state(page);
      check(/invited/.test(s.h1), `the page says ${s.h1}`);
      check((await page.evaluate("window.__frames.length")) === 0, "the link was handed to an app");
    }

    // Browsers inside other apps.
    page.step = "inapp-instagram-ios17";
    await open(page, IN_APP["iphone-instagram"], "light", "ru", userLink);
    s = await state(page);
    check(s.inApp && /Instagram/.test(s.inApp), `the in-app note: ${s.inApp}`);
    check(s.browser === `x-safari-${userLink}`, `the browser button leads to ${s.browser}`);
    await page.shot("inapp-instagram-iphone-ru");

    page.step = "inapp-telegram-android";
    await open(page, IN_APP["android-telegram"], "dark", "en", userLink);
    s = await state(page);
    check(s.inApp && /Telegram/.test(s.inApp), `the in-app note: ${s.inApp}`);
    check(s.browser === `intent://khandaq.org/u#${userLink.split("#")[1]}#Intent;scheme=https;end`, `the browser button leads to ${s.browser}`);
    await page.shot("inapp-telegram-android-dark-en");

    failures.push(...page.problems);
    failures.push(...page.blocked.map((url) => `the page asked for ${url}, off khandaq.org`));
  }
  finally {
    if (cdp) {
      cdp.close();
    }
    chrome.stop();
    rmSync(published, { recursive: true, force: true });
  }

  if (failures.length) {
    console.error(`FAIL: ${failures.length} problems on the invitation page`);
    for (const line of failures) {
      console.error(`  - ${line}`);
    }
    process.exit(1);
  }
  console.log(`ok: the invitation page, ${page.shots.length} screenshots in ${args.out}`);
}

main().catch((err) => {
  console.error(`FAIL: ${err.stack || err.message}`);
  process.exit(1);
});
