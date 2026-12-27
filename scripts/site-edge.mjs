// What the site's checks in a headless browser share (check-site-overflow.mjs, check-site-cls.mjs): the pages of
// this checkout served on 127.0.0.1 at nginx's addresses (/changelog, /<code>/, /downloads/), every request to
// another host failed in the browser so nothing leaves the machine, and the browser itself. They run on the Windows
// machine with its Edge, as steps of the site's deploy (scripts/deploy-site.sh) and by hand; never on the Mac, whose
// only Chrome is the owner's browser. Node with WebSocket: 22, or 20 and 21 with --experimental-websocket.

import { existsSync, readFileSync, statSync } from "node:fs";
import { createServer } from "node:http";
import path from "node:path";
import { fileURLToPath } from "node:url";

export const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
export const WEB = path.join(ROOT, "web");
export const LANGS = JSON.parse(readFileSync(path.join(ROOT, "tools", "site-i18n", "languages.json"), "utf8")).languages;
export const EDGE = "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe";
const TYPES = {
  ".html": "text/html; charset=utf-8", ".css": "text/css", ".js": "application/javascript", ".json": "application/json",
  ".svg": "image/svg+xml", ".png": "image/png", ".jpg": "image/jpeg", ".webp": "image/webp", ".woff2": "font/woff2",
  ".ico": "image/x-icon", ".txt": "text/plain; charset=utf-8", ".xml": "application/xml",
};

// The file nginx answers an address with: a folder's index.html, /changelog is changelog.html.
export function fileOf(address) {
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

export function serve() {
  const server = createServer((request, response) => {
    const file = fileOf(request.url);
    response.writeHead(file ? 200 : 404, { "content-type": TYPES[path.extname(file || ".html")] || "application/octet-stream" });
    response.end(readFileSync(file || path.join(WEB, "404.html")));
  });
  return new Promise((resolve) => server.listen(0, "127.0.0.1", () => resolve(server)));
}

// The browser a check may start: Edge, or the one named, never someone's own.
export function browserOrFail(chrome, script) {
  if (!existsSync(chrome)) {
    throw new Error(`no browser at ${chrome}. This check runs on the Windows machine with Edge: ` +
                    `node --experimental-websocket scripts/${script} (never on the Mac: its Chrome is the owner's)`);
  }
}

// A tab whose requests to any other host than origin fail. A request to origin first waits for what holdUntil gives
// for its address, if anything (check-site-cls.mjs holds site.js until the page has painted).
export async function onlyFrom(page, origin, holdUntil = () => null) {
  await page.send("Fetch.enable", { patterns: [{ urlPattern: "*" }] });
  page.cdp.listen((message) => {
    if (message.sessionId === page.sessionId && message.method === "Fetch.requestPaused") {
      const local = message.params.request.url.startsWith(origin);
      const { requestId } = message.params;
      Promise.resolve(local ? holdUntil(message.params.request.url) : null).catch(() => {})
        .then(() => page.send(local ? "Fetch.continueRequest" : "Fetch.failRequest",
                              local ? { requestId } : { requestId, errorReason: "BlockedByClient" }))
        .catch(() => {});
    }
  });
}
