#!/usr/bin/env python3
"""Hold the invitation page to the link contract: every vector, under Node, in the bytes served.

KHANDAQ (links, task 11). web/link.html is what every https://khandaq.org/<kind>#<body> link opens
when the app does not, and web/assets/link.js reads the link there (docs/LINKS.md section 11). The
contract says the page MUST pass tools/links/link_vectors.json under Node, so this checks:

  1. web/assets/link.js answers every vector of tools/links/link_vectors.json, read from the
     repository (no copy to drift): parse_link, find_link, the builders (web, scheme, Play with the
     referrer, the Android intent), route and pending_decision, plus the constants and the two
     messages the page shows. Twice: the source, and the minified bytes deploy-site.sh publishes
     (scripts/site_minify.py), so a minifier slip cannot ship a page that reads links differently.
     display_name is not compared: it needs docs/NAMES.md, which the page does not carry because it
     never shows the name. A builder vector whose name only a NAMES cleaning turns into the hint is
     checked with the hint its expected link carries.
  2. The page helpers that read the visitor's browser: in-app browsers, the iOS version, the language.
     And a link of an appearance (kind a, 10.12.2026): readAppearanceLink answers every link of
     tools/appearance/exchange_vectors.json as exchange.link_payload does (the envelope and the form of
     the payload, not the look, which the app reads), with the canonical link and the addresses its
     buttons carry, and its limit is that of design/tokens.json.
  3. The page and the script stay inside what section 11.3 allows: one inline script (the shared
     theme bootstrap), the two deferred scripts, no statistics, noindex, no referrer, the shared
     preview, and no way in the published script to write markup, run text as code or navigate on
     its own.
  4. KHANDAQ (task 46): every copy of the page with a link preview of its own kind, web/link-<kind>.html,
     keeps to 3 as well and is link.html but for the preview; the preview is the one of
     tools/link-preview/previews.json, whole and once, within the lengths a card shows (title 70,
     description 200), its picture a JPEG or PNG of 1200 by 630 on khandaq.org of at most 300 KB with no
     query or fragment, and no tag on any of the pages gives it an address of its own (og:url,
     rel=canonical and the like), which a service could take for the link and lose the key after #.
     nginx serves the copy at /<kind> and answers 404 at its file name, and the deploy uploads it.
     The pictures go out with the site's headers but Cross-Origin-Resource-Policy cross-origin
     (other sites and apps show them); the rest of /assets/ keeps same-origin.

    scripts/check-link-page.py              # the checks above
    scripts/check-link-page.py --js PATH    # part 1 and 2 against another copy of link.js (mutants)
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import html
import importlib.util
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unicodedata
from pathlib import Path
from urllib.parse import quote

sys.path.insert(0, str(Path(__file__).resolve().parent))
import site_minify  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "web"
PAGE = WEB / "link.html"
SCRIPT = WEB / "assets" / "link.js"
VECTORS = ROOT / "tools" / "links" / "link_vectors.json"
APPEARANCE_VECTORS = ROOT / "tools" / "appearance" / "exchange_vectors.json"
# The language a browser's tags name (docs/APP-LANGUAGES.md, 2.1): the cases the apps read too.
LANGUAGE_VECTORS = ROOT / "tools" / "app-languages" / "system_language_vectors.json"

GENERATOR = ROOT / "scripts" / "generate-link-page.py"
LOCATIONS = ROOT / "infra" / "nginx" / "khandaq-static-site.locations.conf"
DEPLOY = ROOT / "scripts" / "deploy-site.sh"
SITE_HEADERS = ROOT / "infra" / "nginx" / "khandaq-security-headers.conf"
OG_HEADERS = ROOT / "infra" / "nginx" / "khandaq-og-security-headers.conf"
CORP = "add_header Cross-Origin-Resource-Policy "
# KHANDAQ (task 46): what a large card shows whole, the limits of the twitter: tags (title 70, description 200);
# the picture 1200 by 630 (1.91:1), and light enough for every crawler.
PREVIEW_SIZE = (1200, 630)
PREVIEW_MAX_BYTES = 300 * 1024
TITLE_MAX = 70
DESCRIPTION_MAX = 200
# A tag that gives a page an address of its own, which a service may then use in place of the link,
# dropping the part after #, the key: never on an invitation page.
ADDRESS_TAGS = {
    r"<link\b[^>]*\brel=[\"']?canonical": "rel=canonical",
    r"<meta\b[^>]*\b(?:property|name)=[\"']?og:url": "og:url",
    r"<meta\b[^>]*\b(?:property|name)=[\"']?twitter:url": "twitter:url",
    r"<meta\b[^>]*\b(?:property|name)=[\"']?al:": "an App Links tag (al:*)",
    r"<base\b": "<base>",
    r"http-equiv=[\"']?refresh": "a refresh",
}
# The owner's rules for texts: no long dash, no ellipsis, no "100%".
FORBIDDEN_WORDS = ("\u2014", "\u2013", "\u2026", "100%")

THEME_BOOTSTRAP = ("try{var t=localStorage.getItem('kq-theme');if(t)document.documentElement"
                   ".setAttribute('data-theme',t);}catch(e){}")
SHARED_TITLE = "Вас пригласили в Khandaq"
# In the published script: no markup from strings, no strings run as code, no navigation of its own.
FORBIDDEN_IN_SCRIPT = {
    r"\.innerHTML\b": "writes markup",
    r"\.outerHTML\b": "writes markup",
    r"insertAdjacentHTML": "writes markup",
    r"document\.write": "writes markup",
    r"\bDOMParser\b": "parses markup",
    r"\beval\s*\(": "runs text as code",
    r"\bnew\s+Function\b": "runs text as code",
    r"\bset(?:Timeout|Interval)\s*\(\s*['\"]": "runs text as code",
    r"\blocation\s*\.\s*(?:assign|replace)\b": "navigates by itself",
    r"\blocation\s*(?:\.\s*href\s*)?=(?!=)": "navigates by itself",
    r"\bwindow\s*\.\s*open\b": "opens windows by itself",
    r"\.click\s*\(\s*\)": "presses a button by itself",
    r"\.submit\s*\(": "submits by itself",
}

PROBE = r"""
'use strict';
const fs = require('fs');
const util = require('util');

const api = require(process.argv[2]);
const vectors = JSON.parse(fs.readFileSync(process.argv[3], 'utf8'));
const languageVectors = JSON.parse(fs.readFileSync(process.argv[4], 'utf8'));
const appearance = JSON.parse(fs.readFileSync(process.argv[5], 'utf8'));
const failures = [];
const counts = { parse: 0, find: 0, build: 0, build_hint_from_link: 0, route: 0, pending: 0,
                 page: 0, appearance: 0, display_name_skipped: 0 };

function same(a, b) {
  return util.isDeepStrictEqual(a, b);
}

function withoutName(expect) {
  if (expect && typeof expect === 'object' && Object.prototype.hasOwnProperty.call(expect, 'display_name')) {
    const copy = Object.assign({}, expect);
    delete copy.display_name;
    counts.display_name_skipped += 1;
    return copy;
  }
  return expect;
}

function show(value) {
  return JSON.stringify(value);
}

async function rejection(promise) {
  try {
    await promise;
    return null;
  } catch (err) {
    return err.message;
  }
}

async function main() {
  const c = vectors.constants;
  const mine = api.constants;
  for (const key of ['host', 'app_scheme', 'legacy_scheme', 'android_package', 'max_input_chars',
                     'check_hex_chars', 'pending_ttl_seconds', 'kinds']) {
    if (!same(mine[key], c[key])) {
      failures.push(`constant ${key}: ${show(mine[key])}, the vectors say ${show(c[key])}`);
    }
  }
  for (const letter of c.reserved_kinds) {
    if (Object.prototype.hasOwnProperty.call(mine.kinds, letter)) {
      failures.push(`reserved kind ${letter} has a handler on the page`);
    }
  }
  if (vectors.contract_version !== 1) {
    failures.push(`contract_version ${vectors.contract_version}: this port is of version 1`);
  }

  for (const v of vectors.parse_cases) {
    const got = await api.parseLink(v.input);
    if (!same(got, withoutName(v.expect))) {
      failures.push(`parse ${v.id}: ${show(got)}`);
    }
    counts.parse += 1;
  }

  for (const v of vectors.find_cases) {
    const got = await api.findLink(v.text);
    if (!same(got, withoutName(v.expect))) {
      failures.push(`find ${v.id}: ${show(got)}`);
    }
    counts.find += 1;
  }

  for (const v of vectors.build_cases) {
    const e = v.expect;
    if (e.error !== undefined) {
      const builders = [
        api.buildLink(v.kind, v.ident, null, 'web'), api.buildLink(v.kind, v.ident, null, 'scheme'),
        api.playStoreUrl(v.kind, v.ident), api.androidIntentUrl(v.kind, v.ident, null),
      ];
      for (const [i, made] of builders.entries()) {
        const message = await rejection(made);
        if (message !== e.error) {
          failures.push(`build ${v.id} [${i}]: refused with ${show(message)}, the vectors say ${show(e.error)}`);
        }
      }
      counts.build += 1;
      continue;
    }
    // The hint the expected link carries: the name itself when no cleaning changes it.
    const parsed = await api.parseLink(e.web);
    if (!parsed.ok) {
      failures.push(`build ${v.id}: its expected web link does not parse (${show(parsed)})`);
      continue;
    }
    const hint = parsed.target.name_hint;
    if ((v.name || null) !== hint) {
      counts.build_hint_from_link += 1;
    }
    const got = {
      web: await api.buildLink(v.kind, v.ident, hint, 'web'),
      scheme: await api.buildLink(v.kind, v.ident, hint, 'scheme'),
      play_store: await api.playStoreUrl(v.kind, v.ident),
      android_intent: await api.androidIntentUrl(v.kind, v.ident, hint),
    };
    for (const key of Object.keys(got)) {
      if (got[key] !== e[key]) {
        failures.push(`build ${v.id} ${key}: ${got[key]}`);
      }
    }
    counts.build += 1;
  }

  for (const v of vectors.route_cases) {
    const got = await api.route(v.link, v.state);
    if (!same(got, v.expect)) {
      failures.push(`route ${v.id}: ${show(got)}`);
    }
    counts.route += 1;
  }

  for (const v of vectors.pending_cases) {
    const got = api.pendingDecision(v.stored_at, v.now);
    if (got !== v.expect) {
      failures.push(`pending ${v.id}: ${got}`);
    }
    counts.pending += 1;
  }

  // What the page tells the visitor for a link it cannot open: the contract's own words.
  for (const lang of ['ru', 'en']) {
    if (api.text[lang].leadDamaged !== vectors.messages.damaged[lang]) {
      failures.push(`the page's ${lang} text for a damaged link is not the contract's message`);
    }
    if (api.text[lang].leadUpdate !== vectors.messages.update[lang]) {
      failures.push(`the page's ${lang} text for a link of a newer version is not the contract's message`);
    }
    counts.page += 2;
  }

  const agents = [
    ['Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Instagram 330.0.0.0', 'instagram', 17],
    ['Mozilla/5.0 (iPhone; CPU iPhone OS 16_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 [FBAN/FBIOS;FBAV/450.0.0]', 'facebook', 16],
    ['Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0 Mobile Safari/537.36 musical_ly_2023', 'tiktok', 0],
    ['Mozilla/5.0 (Linux; Android 13; SM-S911B Build/TP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/125.0 Mobile Safari/537.36 Telegram-Android/11.0.0', 'telegram', 0],
    ['Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0 Mobile Safari/537.36', 'webview', 0],
    ['Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36', null, 0],
    ['Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1', null, 18],
    ['Mozilla/5.0 (iPad; CPU OS 15_8 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.6 Mobile/15E148 Safari/604.1', null, 15],
    ['Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15', null, 0],
    ['Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36', null, 0],
  ];
  for (const [ua, app, ios] of agents) {
    if (api.inAppBrowser(ua) !== app) {
      failures.push(`inAppBrowser(${ua}) = ${api.inAppBrowser(ua)}, expected ${app}`);
    }
    if (api.iosMajor(ua) !== ios) {
      failures.push(`iosMajor(${ua}) = ${api.iosMajor(ua)}, expected ${ios}`);
    }
    counts.page += 2;
  }
  // Task 25: the 32 languages of the site, the visitor's saved choice first.
  const languages = [
    [{ languages: ['ru-RU', 'en'] }, null, 'ru'], [{ languages: ['uk-UA', 'ru-RU'] }, null, 'uk'],
    [{ languages: ['de-DE', 'en-GB'] }, null, 'de'], [{ languages: ['ar'] }, null, 'ar'], [{ language: 'ru' }, null, 'ru'],
    [{}, null, 'en'], [{ languages: ['hr-HR', 'sr', 'bs-BA'] }, null, 'bs'], [{ languages: ['zh-TW', 'ja-JP'] }, null, 'ja'],
    [{ languages: ['zh-Hant-HK'] }, null, 'en'], [{ languages: ['zh-CN'] }, null, 'zh'], [{ languages: ['pt-PT'] }, null, 'pt'],
    [{ languages: ['ru-RU'] }, 'tr', 'tr'], [{ languages: ['ru-RU'] }, 'xx', 'ru'], [{ languages: ['fil', 'en-US'] }, null, 'en'],
  ];
  for (const [nav, saved, want] of languages) {
    if (api.pickLanguage(nav, saved) !== want) {
      failures.push(`pickLanguage(${show(nav)}, ${saved}) = ${api.pickLanguage(nav, saved)}, expected ${want}`);
    }
    counts.page += 1;
  }
  // 09.12.2026: the tags that name a language (tools/app-languages/system_language_vectors.json), the cases of
  // the whole set the site answers as the apps do (not those of an offered subset, nor "site": false).
  for (const c of languageVectors.cases) {
    if (c.offered || c.site === false) {
      continue;
    }
    const got = api.pickLanguage({ languages: c.tags }, null);
    if (got !== c.expect) {
      failures.push(`pickLanguage(${show(c.tags)}) = ${got}, the language vectors say ${c.expect} (${c.why})`);
    }
    counts.page += 1;
  }

  // Section 11.6: which visitors get the link handed to an installed app at once, and how.
  const chromeWin = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
  const edgeWin = chromeWin + ' Edg/131.0.0.0';
  const yandexWin = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 YaBrowser/24.12.0.0 Safari/537.36';
  const firefoxWin = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0';
  const chromeMac = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
  const safariMac = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15';
  const firefoxLinux = 'Mozilla/5.0 (X11; Linux x86_64; rv:133.0) Gecko/20100101 Firefox/133.0';
  const electron = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) SomeApp/1.0 Chrome/120.0.0.0 Electron/28.0.0 Safari/537.36';
  const chromeAndroid = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36';
  const safariIphone = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1';
  const instagramWin = chromeWin + ' Instagram 330.0.0.0';
  const ways = [
    ['windows', chromeWin, 'frame'], ['windows', edgeWin, 'frame'], ['windows', yandexWin, 'frame'],
    ['windows', firefoxWin, 'frame'], ['macos', chromeMac, 'frame'], ['linux', firefoxLinux, 'frame'],
    ['macos', safariMac, null], ['windows', electron, null], ['windows', instagramWin, null],
    ['android', chromeAndroid, null], ['ios', safariIphone, null], [null, chromeWin, null], ['linux', '', null],
  ];
  for (const [platform, ua, want] of ways) {
    if (api.autoOpenWay(platform, ua) !== want) {
      failures.push(`autoOpenWay(${platform}, ${ua}) = ${api.autoOpenWay(platform, ua)}, expected ${want}`);
    }
    counts.page += 1;
  }

  // The wait after the hand-over, on a fake window with a clock of its own.
  function fakePage(focused) {
    const listeners = { win: {}, doc: {} };
    let now = 0;
    const timers = [];
    const target = (side) => ({
      addEventListener(type, fn) { (listeners[side][type] = listeners[side][type] || []).push(fn); },
      removeEventListener(type, fn) { listeners[side][type] = (listeners[side][type] || []).filter((f) => f !== fn); },
    });
    const win = Object.assign(target('win'), {
      setTimeout(fn, ms) { timers.push({ at: now + ms, fn, id: timers.length + 1 }); return timers.length; },
      clearTimeout(id) { const t = timers.find((x) => x.id === id); if (t) { t.fn = null; } },
    });
    const doc = Object.assign(target('doc'), { visibilityState: 'visible', hasFocus: () => page.focused });
    const page = {
      win, doc, focused,
      fire(side, type) { (listeners[side][type] || []).slice().forEach((fn) => fn({ type })); },
      advance(ms) {
        now += ms;
        timers.filter((t) => t.fn && t.at <= now).forEach((t) => { const fn = t.fn; t.fn = null; fn(); });
      },
      listening() { return Object.values(listeners).reduce((n, side) => n + Object.values(side).reduce((m, l) => m + l.length, 0), 0); },
    };
    return page;
  }
  const wait = api.constants.open_wait_ms;
  if (!(wait >= 1500 && wait <= 2000)) {
    failures.push(`the page waits ${wait} ms after the hand-over; section 11.6 says 1.5 to 2 s`);
  }
  const handoffCases = [
    ['nothing happens: the invitation after the wait', (pg) => { pg.advance(wait - 1); }, [], (pg) => { pg.advance(1); }, ['stayed']],
    ['the prompt or the app takes the focus', (pg) => { pg.advance(300); pg.fire('win', 'blur'); }, ['left'], (pg) => { pg.advance(wait); }, ['left']],
    ['the tab is hidden', (pg) => { pg.doc.visibilityState = 'hidden'; pg.fire('doc', 'visibilitychange'); }, ['left'], () => {}, ['left']],
    ['shown again is not leaving', (pg) => { pg.fire('doc', 'visibilitychange'); pg.advance(100); }, [], (pg) => { pg.advance(wait); }, ['stayed']],
    ['the page is left', (pg) => { pg.fire('win', 'pagehide'); pg.fire('win', 'blur'); }, ['left'], () => {}, ['left']],
    ['a blur after the wait changes nothing', (pg) => { pg.advance(wait); pg.fire('win', 'blur'); }, ['stayed'], () => {}, ['stayed']],
  ];
  for (const [what, during, mid, after, end] of handoffCases) {
    const pg = fakePage(true);
    const said = [];
    api.watchHandoff(pg.win, pg.doc, wait, (outcome) => said.push(outcome));
    during(pg);
    const atMid = said.slice();
    after(pg);
    if (!same(atMid, mid) || !same(said, end)) {
      failures.push(`watchHandoff, ${what}: ${show(atMid)} then ${show(said)}, expected ${show(mid)} then ${show(end)}`);
    }
    if (pg.listening() !== 0) {
      failures.push(`watchHandoff, ${what}: ${pg.listening()} listener(s) left behind`);
    }
    counts.page += 1;
  }
  {
    const pg = fakePage(true);
    let calls = 0;
    api.whenBack(pg.win, pg.doc, () => { calls += 1; });
    const away = fakePage(false);
    let later = 0;
    api.whenBack(away.win, away.doc, () => { later += 1; });
    const before = later;
    away.focused = true;
    away.fire('win', 'focus');
    away.fire('win', 'focus');
    if (calls !== 1 || before !== 0 || later !== 1 || away.listening() !== 0) {
      failures.push(`whenBack: at once ${calls}, before the return ${before}, after it ${later}, listeners left ${away.listening()}`);
    }
    counts.page += 1;
  }
  for (const lang of ['ru', 'en']) {
    if (!api.text[lang].titleOpening || !api.text[lang].leadOpening) {
      failures.push(`the page has no ${lang} words for opening the app`);
    }
    counts.page += 1;
  }

  // 10.12.2026: a link of an appearance, read as exchange.link_payload reads it (computed by the reference
  // for every link of tools/appearance/exchange_vectors.json), and the addresses its buttons carry.
  if (!api.readAppearanceLink || !api.appearanceAddresses) {
    failures.push('the page does not read a link of an appearance (readAppearanceLink, appearanceAddresses)');
  } else {
    const mine = api.constants.appearance || {};
    for (const [key, want] of Object.entries(appearance.constants)) {
      if (mine[key] !== want) {
        failures.push(`appearance constant ${key}: ${show(mine[key])}, the reference says ${show(want)}`);
      }
    }
    for (const v of appearance.cases) {
      const got = await api.readAppearanceLink(v.input);
      const seen = got.ok
        ? { ok: true, payload: got.payload, canonical: got.canonical, addresses: api.appearanceAddresses(got.body) }
        : { ok: false, code: got.code, detail: got.detail };
      if (!same(seen, v.expect)) {
        failures.push(`appearance ${v.case}: ${show(seen)}, the reference says ${show(v.expect)}`);
      }
      counts.appearance += 1;
    }
    for (const lang of ['ru', 'en']) {
      const t = api.text[lang];
      if (!t.titleAppearance || !t.leadAppearance || !(t.stepsAppearancePhone || []).length ||
          !(t.stepsAppearanceCopy || []).length) {
        failures.push(`the page has no ${lang} words for a link of an appearance`);
      }
      if (/Update|Обновите/.test([t.titleAppearance, t.leadAppearance].concat(t.stepsAppearancePhone || [],
          t.stepsAppearanceCopy || []).join(' '))) {
        failures.push(`the ${lang} words for a link of an appearance ask to update the app`);
      }
      counts.page += 1;
    }
  }

  process.stdout.write(JSON.stringify({ counts, failures }));
}

main().catch((err) => {
  process.stdout.write(JSON.stringify({ counts, failures: failures.concat([`probe crashed: ${err.stack}`]) }));
});
"""


def appearance_cases() -> dict:
    """What the page must answer for a link of an appearance: exchange.link_payload of every link of the
    appearance vectors, with the canonical link, the body made again and the addresses of its buttons."""
    sys.path.insert(0, str(ROOT / "tools" / "appearance"))
    import derive  # noqa: E402
    import exchange  # noqa: E402

    model = derive.Model.load()
    play = "https://play.google.com/store/apps/details?id=com.khandaq.messenger"
    def checked(head: str) -> str:
        return f"{head}.{hashlib.sha256(f'a#{head}'.encode('ascii')).hexdigest()[:6].upper()}"

    links = json.loads(APPEARANCE_VECTORS.read_text(encoding="utf-8"))["links"]
    # Refusals the vectors reach only past a wrong check: here with the check right, so the page's own rule
    # decides them.
    links += [{"case": "two fields, the check right", "input": "https://khandaq.org/a#" + checked("1.e30.e30")},
              {"case": "no field, the check right", "input": "https://khandaq.org/a#" + checked("1")},
              {"case": "a payload whose last bits are not zero, the check right",
               "input": "https://khandaq.org/a#" + checked("1.e31")},
              {"case": "a payload of 1501 bytes, the check right",
               "input": "https://khandaq.org/a#" + checked("1." + base64.urlsafe_b64encode(b"a" * 1501).decode("ascii").rstrip("="))},
              {"case": "a payload of 1500 bytes, the check right",
               "input": "https://khandaq.org/a#" + checked("1." + base64.urlsafe_b64encode(b"a" * 1500).decode("ascii").rstrip("="))},
              {"case": "the scheme form in capitals of its kind", "input": "khandaq://A/" + checked("1.e30")}]
    cases = []
    for v in links:
        read = exchange.link_payload(model, v["input"])
        if read["ok"]:
            payload = base64.urlsafe_b64encode(read["payload"]).decode("ascii").rstrip("=")
            body = checked(f"1.{payload}")
            expect = {"ok": True, "payload": payload, "canonical": f"https://khandaq.org/a#{body}",
                      "addresses": {"scheme": f"khandaq://a/{body}",
                                    "intent": f"intent://a/{body}#Intent;scheme=khandaq;package=com.khandaq.messenger;"
                                              f"S.browser_fallback_url={quote(play, safe='')};end",
                                    "play": play}}
        else:
            expect = {"ok": False, "code": read["code"], "detail": read["detail"]}
        cases.append({"case": v["case"], "input": v["input"], "expect": expect})
    constants = {"kind": exchange.LINK_KIND, "max_version": exchange.LINK_VERSION,
                 "payload_max_bytes": exchange.limits(model)["link-payload-max-bytes"]}
    return {"constants": constants, "cases": cases}


def run_probe(node: str, script: Path, work: Path) -> tuple[dict, list[str]]:
    probe = work / "probe.cjs"
    probe.write_text(PROBE, encoding="utf-8")
    cases = work / "appearance.json"
    cases.write_text(json.dumps(appearance_cases()), encoding="utf-8")
    done = subprocess.run([node, str(probe), str(script.resolve()), str(VECTORS), str(LANGUAGE_VECTORS),
                           str(cases)], capture_output=True, text=True, timeout=120)
    try:
        report = json.loads(done.stdout)
    except ValueError:
        return {}, [f"the Node probe gave no report (exit {done.returncode}): {done.stderr.strip()[:2000]}"]
    return report["counts"], report["failures"]


def generator():
    """scripts/generate-link-page.py as a module: the previews, the markers and the picture reader it writes with."""
    spec = importlib.util.spec_from_file_location("generate_link_page", GENERATOR)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def shell_failures(name: str, page: str) -> list[str]:
    """Section 11.3 for one page: what it runs, what it loads, what it says to search engines."""
    failures: list[str] = []
    inline = [m.group(2) for m in re.finditer(r"<script\b([^>]*)>(.*?)</script>", page, re.S | re.I)
              if not re.search(r"\bsrc\s*=", m.group(1), re.I)]
    if inline != [THEME_BOOTSTRAP]:
        failures.append(f"{name}: the only inline script must be the shared theme bootstrap, "
                        f"found {len(inline)}")
    sources = re.findall(r"<script\b[^>]*\bsrc=\"([^\"?]+)(?:\?v=[0-9a-f]+)?\"([^>]*)>", page)
    if [src for src, _ in sources] != ["/assets/site.js", "/assets/link.js"] \
            or not all(re.search(r"\bdefer\b", rest) for _, rest in sources):
        failures.append(f"{name}: the scripts must be /assets/site.js then /assets/link.js, both "
                        "deferred (link.js reads the row site.js marks)")
    for pattern, what in ((r'<meta name="robots" content="noindex">', "noindex"),
                          (r'<meta name="referrer" content="no-referrer">', "no-referrer")):
        if not re.search(pattern, page):
            failures.append(f"{name}: {what} is missing")
    if "visit-stats" in page:
        failures.append(f"{name} loads visit statistics; the invitation page stays without them")
    for m in re.finditer(r"\s(?:src|href)=\"([^\"]+)\"", page):
        url = m.group(1)
        allowed = (url.startswith("/") and not url.startswith("//")) or url in (
            "https://khandaq.org/", "https://1sa.me/") or re.fullmatch(
            r"https://play\.google\.com/store/apps/details\?id=com\.khandaq\.messenger|"
            r"https://apps\.apple\.com/us/app/khandaq-secure-messenger/id6778094710|"
            r"https://github\.com/ummalife/khandaq/releases/download/v[0-9.]+/[A-Za-z0-9._-]+", url)
        if not allowed:
            failures.append(f"{name} links {url}, which is none of the addresses it may carry")
    for pattern, what in ADDRESS_TAGS.items():
        if re.search(pattern, page, re.I):
            failures.append(f"{name} carries {what}: a service could take that address for the link and lose "
                            f"the part after #")
    return failures


def metas(page: str, attribute: str, key: str) -> list[str]:
    return [html.unescape(v) for v in re.findall(rf'<meta {attribute}="{re.escape(key)}" content="([^"]*)">', page)]


def preview_failures(name: str, kind: str, page: str, link: str, data: dict, gen) -> list[str]:
    """Part 4 for web/link-<kind>.html: the preview of its kind, whole, and nothing else of its own."""
    failures: list[str] = []
    preview = data["kinds"][kind]
    title, description, alt, image = preview["title"], preview["description"], preview["imageAlt"], preview["image"]
    try:
        if page != gen.splice_preview(link, gen.preview_block(kind, data)):
            failures.append(f"{name} is not web/link.html with the preview of {kind}: run scripts/generate-link-page.py")
    except gen.GenerateError as exc:
        failures.append(f"{name}: {exc}")
    if not re.fullmatch(r"/assets/og/[a-z0-9-]+\.(?:jpg|png)", image):
        failures.append(f"{name}: the picture {image!r} is not a plain JPEG or PNG of /assets/og/ (no query, no fragment)")
    path = WEB / image.lstrip("/")
    mime, size = None, None
    if not path.is_file():
        failures.append(f"{name}: no web{image}; draw it with tools/link-preview/render-cards.mjs")
    else:
        if path.stat().st_size > PREVIEW_MAX_BYTES:
            failures.append(f"web{image} is {path.stat().st_size} B, over {PREVIEW_MAX_BYTES}")
        try:
            mime, *size = gen.image_size(path)
        except gen.GenerateError as exc:
            failures.append(str(exc))
        if size and tuple(size) != PREVIEW_SIZE:
            failures.append(f"web{image} is {size[0]} by {size[1]}, not {PREVIEW_SIZE[0]} by {PREVIEW_SIZE[1]}")
    address = data["origin"] + image
    want = {
        ("name", "description"): description,
        ("property", "og:type"): "website",
        ("property", "og:title"): title,
        ("property", "og:description"): description,
        ("property", "og:image"): address,
        ("property", "og:image:type"): mime,
        ("property", "og:image:width"): str(PREVIEW_SIZE[0]),
        ("property", "og:image:height"): str(PREVIEW_SIZE[1]),
        ("property", "og:image:alt"): alt,
        ("property", "og:site_name"): data["siteName"],
        ("name", "twitter:card"): "summary_large_image",
        ("name", "twitter:title"): title,
        ("name", "twitter:description"): description,
        ("name", "twitter:image"): address,
        ("name", "twitter:image:alt"): alt,
    }
    for (attribute, key), value in want.items():
        found = metas(page, attribute, key)
        if found != [value]:
            failures.append(f"{name}: {key} is {found}, not {value!r} once")
    if [html.unescape(t) for t in re.findall(r"<title>(.*?)</title>", page, re.S)] != [title]:
        failures.append(f"{name}: the <title> is not {title!r} once")
    if len(unicodedata.normalize("NFC", title)) > TITLE_MAX:
        failures.append(f"{name}: the title has {len(title)} characters, over {TITLE_MAX}")
    if len(unicodedata.normalize("NFC", description)) > DESCRIPTION_MAX:
        failures.append(f"{name}: the description has {len(description)} characters, over {DESCRIPTION_MAX}")
    words = " ".join([title, description, alt, preview["card"]["ru"], preview["card"]["en"]])
    for word in FORBIDDEN_WORDS:
        if word in words:
            failures.append(f"tools/link-preview/previews.json, {kind}: {word!r} in its words")
    return failures


def route_failures(kinds: list[str]) -> list[str]:
    """nginx serves web/link-<kind>.html at /<kind>, link.html at any other letter, neither at its file name,
    and the pictures of the previews cross-origin; the deploy uploads them all."""
    failures: list[str] = []
    conf = LOCATIONS.read_text(encoding="utf-8")
    pages = re.search(r"\n    location ~ \^/\(\?<link_kind>\[a-z\]\)\$ \{\n(.*?)\n    \}", conf, re.S)
    body = pages.group(1) if pages else ""
    for line in ("include /etc/nginx/snippets/khandaq-link-security-headers.conf;",
                 "try_files /link-$link_kind.html /link.html =404;", "charset utf-8;"):
        if line not in body:
            failures.append(f"{LOCATIONS.relative_to(ROOT).as_posix()}: the location of /<one letter> has no `{line}`")
    for location in ("location = /link.html {", "location ^~ /link- {"):
        block = re.search(rf"\n    {re.escape(location)}\n(.*?)\n    \}}", conf, re.S)
        if not block or "return 404;" not in block.group(1):
            failures.append(f"{LOCATIONS.relative_to(ROOT).as_posix()}: no `{location}` that answers 404")
    # The pictures: a location of their own, whose headers are the site's but Cross-Origin-Resource-Policy.
    og = re.search(r"\n    location \^~ /assets/og/ \{\n(.*?)\n    \}", conf, re.S)
    for line in ("include /etc/nginx/snippets/khandaq-og-security-headers.conf;", "root /var/www/khandaq-site;"):
        if not og or line not in og.group(1):
            failures.append(f"{LOCATIONS.relative_to(ROOT).as_posix()}: the location of /assets/og/ has no `{line}`")
    site_lines = [line for line in SITE_HEADERS.read_text(encoding="utf-8").splitlines() if line.startswith("add_header ")]
    og_lines = [line for line in OG_HEADERS.read_text(encoding="utf-8").splitlines() if line.startswith("add_header ")]
    for name, lines, want in (("khandaq-security-headers.conf", site_lines, "same-origin"),
                              ("khandaq-og-security-headers.conf", og_lines, "cross-origin")):
        if [line for line in lines if line.startswith(CORP)] != [f"{CORP}{want} always;"]:
            failures.append(f"infra/nginx/{name}: Cross-Origin-Resource-Policy is not {want}, once")
    if [line for line in og_lines if not line.startswith(CORP)] != [line for line in site_lines if not line.startswith(CORP)]:
        failures.append("infra/nginx/khandaq-og-security-headers.conf: its headers are not the site's but one; "
                        "run scripts/generate-security-headers.py")
    deploy = DEPLOY.read_text(encoding="utf-8")
    for line, what in (('scp -p "$ROOT/infra/nginx/khandaq-og-security-headers.conf" '
                        '"$REMOTE:/etc/nginx/snippets/khandaq-og-security-headers.conf"', "upload the pictures' headers"),
                       ('scp -p "${LINK_PAGES[@]}" "$REMOTE:$INCOMING/"', "upload web/link.html and its copies"),
                       ('if [[ -f "$WEB/link-$kind.html" ]]; then LINK_PAGES+=("$WEB/link-$kind.html"); '
                        'else GONE_LINK_PAGES+=" link-$kind.html"; fi', "list the copies of every letter"),
                       ("for name in $GONE_LINK_PAGES; do", "delete from the server the copy of a kind with none")):
        if line not in deploy:
            failures.append(f"scripts/deploy-site.sh does not {what}: no `{line}`")
    sys.path.insert(0, str(ROOT / "tools" / "appearance"))
    import exchange  # noqa: E402

    known = set(json.loads(VECTORS.read_text(encoding="utf-8"))["constants"]["kinds"]) | {exchange.LINK_KIND}
    for kind in kinds:
        if kind not in known:
            failures.append(f"tools/link-preview/previews.json: {kind} is no kind of link the page reads "
                            f"({', '.join(sorted(known))})")
    return failures


def page_failures(script_published: str) -> list[str]:
    failures: list[str] = []
    gen = generator()
    try:
        data = gen.previews()
    except (gen.GenerateError, OSError, KeyError, ValueError) as exc:
        return [f"tools/link-preview/previews.json: {exc}"]
    if data["origin"] != "https://khandaq.org":
        failures.append(f"tools/link-preview/previews.json: the origin is {data['origin']!r}, not https://khandaq.org")
    link = PAGE.read_text(encoding="utf-8")
    failures += shell_failures("web/link.html", link)
    for pattern, what in ((rf'<meta property="og:title" content="{SHARED_TITLE}">', "the shared preview title"),
                          (rf"<title>{SHARED_TITLE}</title>", "the shared title")):
        if not re.search(pattern, link):
            failures.append(f"web/link.html: {what} is missing")
    kinds = sorted(data["kinds"])
    for kind in kinds:
        path = WEB / f"link-{kind}.html"
        name = f"web/{path.name}"
        if not path.is_file():
            failures.append(f"{name} is missing: run scripts/generate-link-page.py")
            continue
        page = path.read_text(encoding="utf-8")
        failures += shell_failures(name, page)
        failures += preview_failures(name, kind, page, link, data, gen)
    for stray in sorted(WEB.glob("link-*.html")):
        if stray.name not in {f"link-{kind}.html" for kind in kinds}:
            failures.append(f"web/{stray.name} is the page of no kind in tools/link-preview/previews.json")
    failures += route_failures(kinds)
    for pattern, what in FORBIDDEN_IN_SCRIPT.items():
        m = re.search(pattern, script_published)
        if m:
            failures.append(f"web/assets/link.js {what}: {m.group(0)!r} in the published script")
    # KHANDAQ (task 22): the one thing the page starts by itself is a hidden frame at the khandaq://
    # form of a checked link (docs/LINKS.md section 11.6): one frame, one address set on it, and a CSP
    # that lets a frame load that scheme and nothing else.
    frames = len(re.findall(r"createElement\(\s*['\"]iframe['\"]\s*\)", script_published))
    sources = len(re.findall(r"\.src\s*=(?!=)", script_published))
    if (frames, sources) != (1, 1):
        failures.append(f"web/assets/link.js makes {frames} frame(s) and sets {sources} source(s); section "
                        f"11.6 allows one frame with one address")
    headers = (ROOT / "infra" / "nginx" / "khandaq-link-security-headers.conf").read_text(encoding="utf-8")
    frame_src = re.findall(r"frame-src ([^;\"]*)", headers)
    if frame_src != ["khandaq:"]:
        failures.append(f"the invitation page's CSP lets frames load {frame_src}; section 11.6 allows khandaq: only")
    return failures


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--js", type=Path, help="check this copy of link.js instead (vectors and helpers only)")
    args = ap.parse_args()
    node = shutil.which("node")
    if not node:
        print("FAIL: node is needed to run web/assets/link.js against the link vectors", file=sys.stderr)
        return 1
    script = args.js or SCRIPT
    try:
        published = site_minify.minify_file(script).text
    except site_minify.MinifyError as exc:
        print(f"FAIL: cannot minify {exc}", file=sys.stderr)
        return 1

    failures: list[str] = []
    summary = ""
    with tempfile.TemporaryDirectory(prefix="khandaq-link-page-") as tmp:
        work = Path(tmp)
        minified = work / "link.min.js"
        minified.write_text(published, encoding="utf-8")
        for label, path in (("source", script), ("published", minified)):
            counts, found = run_probe(node, path, work)
            failures.extend(f"{label}: {line}" for line in found)
            if label == "source":
                summary = counts
    if args.js is None:
        failures.extend(page_failures(published))

    if failures:
        print("FAIL: the invitation page does not keep the link contract:", file=sys.stderr)
        for line in failures[:60]:
            print(f"  - {line}", file=sys.stderr)
        if len(failures) > 60:
            print(f"  ... and {len(failures) - 60} more", file=sys.stderr)
        return 1
    c = summary
    total = c["parse"] + c["find"] + c["build"] + c["route"] + c["pending"]
    print(f"ok: link.js answers all {total} link vectors, as written and as published ({c['parse']} parse, "
          f"{c['find']} find, {c['build']} build ({c['build_hint_from_link']} with the hint of the expected "
          f"link), {c['route']} route, {c['pending']} pending; display_name skipped "
          f"{c['display_name_skipped']} times, the page never shows a name); {c['appearance']} links of an "
          f"appearance as exchange.link_payload reads them; {c['page']} page-helper cases"
          + ("" if args.js else "; link.html and its copies with a preview of their kind keep to sections 11.3 and 11.4"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
