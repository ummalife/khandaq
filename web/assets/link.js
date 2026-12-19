/* khandaq.org invitation page: the page every https://khandaq.org/<kind>#<body> link opens when the
   app does not (docs/LINKS.md section 11).

   Two halves:

   - The link contract in JavaScript: parse_link, find_link, build_link, play_store_url,
     android_intent_url, route and pending_decision of tools/links/link_vectors_check.py, line for
     line, held to every vector of tools/links/link_vectors.json under Node by
     scripts/check-link-page.py. The SHA-256 of the link check comes from crypto.subtle, so every
     parse answers with a promise. A link of an appearance (kind a, which the contract parses as
     unsupported_kind) is read further by readAppearanceLink, link_payload of
     tools/appearance/exchange.py: the envelope and the form of its one field, not the look. The name hint is decoded and checked, never shown: showing it
     needs docs/NAMES.md, and the app shows it a moment later anyway.
   - The page: what the parsed link offers. Nothing from the fragment reaches the DOM but the key
     label, six upper-case hex digits, through textContent. Every address a button carries is built
     from fixed strings and the parsed, checked target, never from the fragment as written; the
     download addresses are the home page's, copied into link.html by scripts/generate-link-page.py.
     Nothing navigates, downloads or touches the clipboard until a button is pressed, with one
     exception (section 11.6): on a computer, in a Chromium browser or Firefox, the page hands the
     link once to an installed app, through a hidden frame at its khandaq:// form, and shows the
     invitation if nothing takes over within OPEN_WAIT_MS.

   site.js runs first (both are deferred, in this order): it keeps the theme and moves the
   visitor's platform to the top of the download list, marked .is-yours, which this file reads. */
(function (factory) {
  'use strict';
  var api = factory();
  if (typeof module === 'object' && module && module.exports) {
    module.exports = api;
  } else if (typeof window !== 'undefined' && typeof document !== 'undefined') {
    api.start(window, document);
  }
})(function () {
  'use strict';

  /* ---- the contract: fixed addresses and limits (link_vectors.json "constants") ---------------- */

  var HOST = 'khandaq.org';
  var APP_SCHEME = 'khandaq';
  var LEGACY_SCHEME = 'tox';
  var ANDROID_PACKAGE = 'com.khandaq.messenger';
  var PLAY_DETAILS_URL = 'https://play.google.com/store/apps/details?id=' + ANDROID_PACKAGE;

  var MAX_INPUT_CHARS = 2048;
  var CHECK_HEX_CHARS = 6;
  var PENDING_TTL_SECONDS = 7 * 24 * 3600;
  var TOX_ID_HEX = 76;
  var KEY_HEX = 64;
  var LABEL_HEX = 6;

  var KINDS = {
    u: { maxVersion: 1, idHex: TOX_ID_HEX, nameMaxBytes: 64 },
    g: { maxVersion: 1, idHex: KEY_HEX, nameMaxBytes: 48 }
  };
  /* A link of an appearance (docs/LINKS.md 2.1, design/DESIGN.md "Export and import, in detail"): one
     field, the look as canonical unpadded base64url of at most exchange.link-payload-max-bytes of
     design/tokens.json. The page checks its form; the app reads the look. */
  var APPEARANCE = { kind: 'a', maxVersion: 1, payloadMaxBytes: 1500 };

  /* Every code parseLink can return, and the message key each maps to in the apps. */
  var ERROR_MESSAGES = {
    empty: null,
    bad_chars: 'damaged',
    too_long: 'damaged',
    not_a_link: 'not_khandaq',
    foreign_scheme: 'not_khandaq',
    foreign_host: 'not_khandaq',
    damaged: 'damaged',
    unsupported_kind: 'update',
    unsupported_version: 'update',
    unsupported_form: 'update',
    no_link: 'not_khandaq'
  };

  var ASCII_WHITESPACE = ' \t\n\r\f\v';
  /* Unicode White_Space: what separates words when a link is looked for in pasted text. */
  var WHITE_SPACE = [0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0x85, 0xA0, 0x1680, 0x2000, 0x2001, 0x2002,
    0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F,
    0x3000];
  var LEADING_WRAPPERS = '<([{"\'«“‘„';
  var TRAILING_WRAPPERS = '>)]}"\'».,;:!?“”’';

  var SCHEME_RE = /^[A-Za-z][A-Za-z0-9+.\-]*$/;
  var BODY_RE = /^[A-Za-z0-9_\-.]+$/;
  var SEGMENT_RE = /^[A-Za-z0-9_\-]+$/;
  var VERSION_RE = /^[1-9][0-9]{0,2}$/;
  var UPPER_HEX_RE = /^[0-9A-F]+$/;
  var ANY_HEX_RE = /^[0-9A-Fa-f]+$/;
  var KIND_RE = /^[a-z]$/;

  var CONTACT_STATES = {
    self: ['self', [], 'own'],
    blocked: ['blocked', ['unblock'], 'link'],
    friend: ['contact', ['open_chat'], 'local'],
    request_sent: ['request_sent', ['open_chat'], 'local'],
    request_received: ['request_received', ['accept_request'], 'link'],
    none: ['not_contact', ['add_contact'], 'link']
  };
  var GROUP_STATES = {
    member: ['member', ['open_group'], 'local'],
    none: ['not_member', ['join_group'], 'link']
  };

  /* ---- small pieces ----------------------------------------------------------------------------- */

  function has(object, key) {
    return Object.prototype.hasOwnProperty.call(object, key);
  }

  function fail(code, detail) {
    return { ok: false, code: code, detail: detail === undefined ? null : detail };
  }

  /* Python's str.strip(ASCII_WHITESPACE): only these six, so a no-break space stays and is refused. */
  function trimAscii(text) {
    var start = 0;
    var end = text.length;
    while (start < end && ASCII_WHITESPACE.indexOf(text.charAt(start)) !== -1) {
      start += 1;
    }
    while (end > start && ASCII_WHITESPACE.indexOf(text.charAt(end - 1)) !== -1) {
      end -= 1;
    }
    return text.slice(start, end);
  }

  function firstOf(text, chars) {
    for (var i = 0; i < text.length; i++) {
      if (chars.indexOf(text.charAt(i)) !== -1) {
        return i;
      }
    }
    return text.length;
  }

  function hexByte(value) {
    return (value < 16 ? '0' : '') + value.toString(16).toUpperCase();
  }

  function hexToBytes(hex) {
    var bytes = [];
    for (var i = 0; i + 1 < hex.length; i += 2) {
      bytes.push(parseInt(hex.slice(i, i + 2), 16));
    }
    return bytes;
  }

  /* The 2-byte checksum of a Tox ID: XOR of the even and of the odd bytes of key and nospam. */
  function toxChecksumOk(toxIdHex) {
    var data = hexToBytes(toxIdHex);
    var check = [0, 0];
    for (var i = 0; i < 36; i++) {
      check[i % 2] ^= data[i];
    }
    return check[0] === data[36] && check[1] === data[37];
  }

  function utf8(text) {
    return new TextEncoder().encode(text);
  }

  function subtleCrypto() {
    var source = typeof crypto !== 'undefined' ? crypto : null;
    if (!source || !source.subtle) {
      throw new Error('crypto.subtle is not available');
    }
    return source.subtle;
  }

  /* The last segment of every body: SHA-256 of "<kind>#<body before the check>", first 3 bytes,
     upper-case hex. The same rule for every kind and version. */
  function linkCheck(kind, bodyWithoutCheck) {
    return subtleCrypto().digest('SHA-256', utf8(kind + '#' + bodyWithoutCheck)).then(function (buffer) {
      var digest = new Uint8Array(buffer);
      var out = '';
      for (var i = 0; i < CHECK_HEX_CHARS / 2; i++) {
        out += hexByte(digest[i]);
      }
      return out;
    });
  }

  function b64urlEncode(bytes) {
    var binary = '';
    for (var i = 0; i < bytes.length; i++) {
      binary += String.fromCharCode(bytes[i]);
    }
    return btoa(binary).split('+').join('-').split('/').join('_').split('=').join('');
  }

  /* Bytes, or null unless the text is the one canonical unpadded base64url spelling of them. */
  function b64urlDecodeStrict(text) {
    if (!text || text.length % 4 === 1 || !SEGMENT_RE.test(text)) {
      return null;
    }
    var padded = text.split('-').join('+').split('_').join('/') + '==='.slice(0, (4 - text.length % 4) % 4);
    var binary;
    try {
      binary = atob(padded);
    } catch (e) {
      return null;
    }
    var bytes = new Uint8Array(binary.length);
    for (var i = 0; i < binary.length; i++) {
      bytes[i] = binary.charCodeAt(i);
    }
    return b64urlEncode(bytes) === text ? bytes : null;
  }

  /* The name hint of a body: strict base64url, 1..max bytes, strict UTF-8 (no overlong forms, no
     surrogates; a byte order mark is kept as a character, as Python keeps it), no NUL. */
  function decodeNameHint(segment, maxBytes) {
    var data = b64urlDecodeStrict(segment);
    if (data === null || data.length < 1 || data.length > maxBytes || Array.prototype.indexOf.call(data, 0) !== -1) {
      return null;
    }
    try {
      return new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(data);
    } catch (e) {
      return null;
    }
  }

  /* '#A1B2C3': the last six hex digits of the key (docs/NAMES.md section 5.2). It helps to recognise
     a key; it is not a security check. */
  function keyLabel(keyHex) {
    return '#' + keyHex.slice(-LABEL_HEX).toUpperCase();
  }

  /* encodeURIComponent leaves !'()* as they are; Python's quote(text, safe="") does not. */
  function quoteAll(text) {
    return encodeURIComponent(text).replace(/[!'()*]/g, function (c) {
      return '%' + hexByte(c.charCodeAt(0));
    });
  }

  /* ---- build ------------------------------------------------------------------------------------ */

  function makeBody(kind, ident, hint) {
    var parts = ['1', ident];
    if (hint) {
      parts.push(b64urlEncode(utf8(hint)));
    }
    var head = parts.join('.');
    return linkCheck(kind, head).then(function (check) {
      return head + '.' + check;
    });
  }

  function webForm(kind, body) {
    return 'https://' + HOST + '/' + kind + '#' + body;
  }

  function schemeForm(kind, body) {
    return APP_SCHEME + '://' + kind + '/' + body;
  }

  function checkedIdent(kind, ident) {
    if (!has(KINDS, kind)) {
      throw new Error('unknown kind ' + kind);
    }
    var spec = KINDS[kind];
    var upper = String(ident).toUpperCase();
    if (upper.length !== spec.idHex || !UPPER_HEX_RE.test(upper)) {
      throw new Error('bad id');
    }
    if (kind === 'u' && !toxChecksumOk(upper)) {
      throw new Error('bad Tox ID checksum');
    }
    return upper;
  }

  function attempt(fn) {
    try {
      return Promise.resolve(fn());
    } catch (e) {
      return Promise.reject(e);
    }
  }

  /* The canonical link for a target and an already made name hint (the page never makes a hint from
     a raw name: that step is the apps', through docs/NAMES.md). form: 'web' or 'scheme'. */
  function buildLink(kind, ident, hint, form) {
    return attempt(function () {
      var checked = checkedIdent(kind, ident);
      return makeBody(kind, checked, hint || '').then(function (body) {
        return form === 'scheme' ? schemeForm(kind, body) : webForm(kind, body);
      });
    });
  }

  /* The Play listing with an install referrer: the scheme link WITHOUT the name hint (section 9.1). */
  function playStoreUrl(kind, ident) {
    return attempt(function () {
      var checked = checkedIdent(kind, ident);
      return makeBody(kind, checked, '').then(function (body) {
        return PLAY_DETAILS_URL + '&referrer=' + quoteAll(schemeForm(kind, body));
      });
    });
  }

  /* "Open in Khandaq" on Android: the installed app by package; Play, with the referrer, otherwise. */
  function androidIntentUrl(kind, ident, hint) {
    return attempt(function () {
      var checked = checkedIdent(kind, ident);
      return Promise.all([makeBody(kind, checked, hint || ''), playStoreUrl(kind, checked)]).then(function (parts) {
        return 'intent://' + kind + '/' + parts[0] + '#Intent;scheme=' + APP_SCHEME + ';package=' +
          ANDROID_PACKAGE + ';S.browser_fallback_url=' + quoteAll(parts[1]) + ';end';
      });
    });
  }

  /* ---- parse ------------------------------------------------------------------------------------ */

  function accept(kind, version, form, ident, hint) {
    return makeBody(kind, ident, hint).then(function (body) {
      var target = kind === 'u'
        ? { tox_id: ident, public_key: ident.slice(0, KEY_HEX), nospam: ident.slice(KEY_HEX, 72), name_hint: hint }
        : { group_key: ident, name_hint: hint };
      return {
        ok: true, kind: kind, version: version, form: form, target: target,
        canonical: webForm(kind, body), label: keyLabel(ident.slice(0, KEY_HEX))
      };
    });
  }

  function legacyContact(hexText, form) {
    if (hexText.length !== TOX_ID_HEX || !ANY_HEX_RE.test(hexText)) {
      return fail('damaged', 'id');
    }
    var toxId = hexText.toUpperCase();
    if (!toxChecksumOk(toxId)) {
      return fail('damaged', 'tox_checksum');
    }
    return accept('u', 1, form, toxId, null);
  }

  function legacyGroup(hexText, form) {
    if (hexText.length !== KEY_HEX || !ANY_HEX_RE.test(hexText)) {
      return fail('damaged', 'id');
    }
    return accept('g', 1, form, hexText.toUpperCase(), null);
  }

  function parseBody(kind, body, form) {
    /* 1. The envelope every kind and version keeps: <version>.<field>[.<field>...].<check> */
    if (!BODY_RE.test(body)) {
      return fail('damaged', 'body');
    }
    var segments = body.split('.');
    for (var i = 0; i < segments.length; i++) {
      if (!segments[i]) {
        return fail('damaged', 'body');
      }
    }
    if (segments.length < 3 || !VERSION_RE.test(segments[0])) {
      return fail('damaged', 'body');
    }
    var check = segments[segments.length - 1];
    if (check.length !== CHECK_HEX_CHARS || !UPPER_HEX_RE.test(check)) {
      return fail('damaged', 'body');
    }
    /* 2. The check covers the whole body, so a cut or an edit anywhere is caught here. */
    return linkCheck(kind, body.slice(0, -(CHECK_HEX_CHARS + 1))).then(function (want) {
      if (check !== want) {
        return fail('damaged', 'check');
      }
      /* 3. Only now: does this page know the kind and the version? */
      if (!has(KINDS, kind)) {
        return fail('unsupported_kind');
      }
      var spec = KINDS[kind];
      var version = parseInt(segments[0], 10);
      if (version > spec.maxVersion) {
        return fail('unsupported_version');
      }
      /* 4. Fields of version 1: <id>[.<name hint>] */
      var fields = segments.slice(1, -1);
      if (fields.length !== 1 && fields.length !== 2) {
        return fail('damaged', 'segments');
      }
      var ident = fields[0];
      if (ident.length !== spec.idHex || !UPPER_HEX_RE.test(ident)) {
        return fail('damaged', 'id');
      }
      if (kind === 'u' && !toxChecksumOk(ident)) {
        return fail('damaged', 'tox_checksum');
      }
      var hint = null;
      if (fields.length === 2) {
        hint = decodeNameHint(fields[1], spec.nameMaxBytes);
        if (hint === null) {
          return fail('damaged', 'name');
        }
      }
      return accept(kind, version, form, ident, hint);
    });
  }

  function parseWeb(rest) {
    if (rest.slice(0, 2) !== '//') {
      return fail('not_a_link');
    }
    rest = rest.slice(2);
    var end = firstOf(rest, '/?#');
    var authority = rest.slice(0, end);
    rest = rest.slice(end);
    /* No userinfo, no port, no trailing dot, no other host: compared as a whole, without case. */
    if (authority.toLowerCase() !== HOST) {
      return fail('foreign_host');
    }
    var hashAt = rest.indexOf('#');
    var fragment = hashAt !== -1 ? rest.slice(hashAt + 1) : null;
    var beforeFragment = hashAt === -1 ? rest : rest.slice(0, hashAt);
    /* The query is dropped unread, whatever it holds. */
    var path = beforeFragment.split('?')[0];
    var kind;
    if (path.length === 2 && path.charAt(0) === '/' && KIND_RE.test(path.charAt(1))) {
      kind = path.charAt(1);
    } else if (path.length >= 3 && path.charAt(0) === '/' && KIND_RE.test(path.charAt(1)) && path.charAt(2) === '/') {
      /* /<kind>/<alias>: reserved for a registry that does not exist (section 12). */
      return fail('unsupported_form');
    } else {
      return fail('not_a_link');
    }
    if (!fragment) {
      return fail('damaged', 'body');
    }
    return parseBody(kind, fragment, 'web');
  }

  function parseApp(rest) {
    if (rest.slice(0, 6).toLowerCase() === 'group:') {
      return legacyGroup(rest.slice(6), 'khandaq_group');
    }
    if (rest.slice(0, 2) !== '//') {
      return fail('not_a_link');
    }
    rest = rest.slice(2);
    var end = firstOf(rest, '/?#');
    var host = rest.slice(0, end).toLowerCase();
    var tail = rest.slice(end);
    if (KIND_RE.test(host)) {
      if (tail.charAt(0) !== '/') {
        return fail('damaged', 'body');
      }
      var body = tail.slice(1);
      if (!body || firstOf(body, '/?#') !== body.length) {
        return fail('damaged', 'body');
      }
      return parseBody(host, body, 'scheme');
    }
    if (host === 'group') {
      var groupPath = tail.slice(0, firstOf(tail, '?#'));
      if (groupPath.charAt(0) !== '/') {
        return fail('damaged', 'id');
      }
      var key = groupPath.length > 1 && groupPath.charAt(groupPath.length - 1) === '/'
        ? groupPath.slice(1, -1) : groupPath.slice(1);
      return legacyGroup(key, 'khandaq_group');
    }
    if (host === 'add') {
      var addPath = tail.slice(0, firstOf(tail, '?#'));
      if (addPath !== '' && addPath !== '/') {
        return fail('damaged', 'id');
      }
      var queryAt = tail.indexOf('?');
      var query = queryAt !== -1 ? tail.slice(queryAt + 1).split('#')[0] : '';
      var pairs = query.split('&');
      var value = null;
      for (var i = 0; i < pairs.length; i++) {
        var eq = pairs[i].indexOf('=');
        var name = eq === -1 ? pairs[i] : pairs[i].slice(0, eq);
        if (name.toLowerCase() === 'id') {
          value = eq === -1 ? '' : pairs[i].slice(eq + 1);
          break;
        }
      }
      if (value === null) {
        return fail('damaged', 'id');
      }
      return legacyContact(value, 'khandaq_add');
    }
    return fail('not_a_link');
  }

  function parseTox(rest) {
    var payload = rest.slice(0, 2) === '//' ? rest.slice(2) : rest;
    payload = payload.slice(0, firstOf(payload, '?#'));
    while (payload.charAt(payload.length - 1) === '/') {
      payload = payload.slice(0, -1);
    }
    if (payload.length === TOX_ID_HEX) {
      return legacyContact(payload, 'tox');
    }
    if (payload.length === KEY_HEX) {
      /* Android has always read tox:<64 hex> as a public group; kept. */
      return legacyGroup(payload, 'tox');
    }
    return fail('damaged', 'id');
  }

  function parseNow(text) {
    var s = trimAscii(String(text));
    if (!s) {
      return fail('empty');
    }
    for (var i = 0; i < s.length; i++) {
      var code = s.charCodeAt(i);
      if (code < 0x21 || code > 0x7E) {
        return fail('bad_chars');
      }
    }
    if (s.length > MAX_INPUT_CHARS) {
      return fail('too_long');
    }
    var colon = s.indexOf(':');
    if (colon <= 0 || !SCHEME_RE.test(s.slice(0, colon))) {
      return fail('not_a_link');
    }
    var scheme = s.slice(0, colon).toLowerCase();
    var rest = s.slice(colon + 1);
    if (scheme === 'https') {
      return parseWeb(rest);
    }
    if (scheme === APP_SCHEME) {
      return parseApp(rest);
    }
    if (scheme === LEGACY_SCHEME) {
      return parseTox(rest);
    }
    return fail('foreign_scheme');
  }

  /* One link. The order of the tests is part of the contract (docs/LINKS.md section 4). */
  function parseLink(text) {
    return attempt(function () {
      return parseNow(text);
    });
  }

  /* The kind letter and the body of a link parseLink took apart up to its check (the web or the
     scheme form): _kind_and_body of tools/appearance/exchange.py. */
  function kindAndBody(text) {
    var s = trimAscii(String(text));
    var colon = s.indexOf(':');
    var rest = s.slice(colon + 3);
    var end = firstOf(rest, '/?#');
    if (s.slice(0, colon).toLowerCase() === 'https') {
      var pathAndMore = rest.slice(end);
      return { form: 'web', kind: pathAndMore.charAt(1), body: pathAndMore.slice(pathAndMore.indexOf('#') + 1) };
    }
    return { form: 'scheme', kind: rest.slice(0, end).toLowerCase(), body: rest.slice(end + 1) };
  }

  /* The addresses of a read link of an appearance (its body made again from the checked field): the app
     scheme, the Android intent whose fallback is the Play listing as it is, and that listing. An
     appearance is not an invitation: nothing of it goes to Google Play as an install referrer. */
  function appearanceAddresses(body) {
    return {
      scheme: schemeForm(APPEARANCE.kind, body),
      intent: 'intent://' + APPEARANCE.kind + '/' + body + '#Intent;scheme=' + APP_SCHEME + ';package=' +
        ANDROID_PACKAGE + ';S.browser_fallback_url=' + quoteAll(PLAY_DETAILS_URL) + ';end',
      play: PLAY_DETAILS_URL
    };
  }

  /* A link of an appearance as far as the page reads it: link_payload of tools/appearance/exchange.py,
     the envelope and its check, kind a, version 1, one field of canonical base64url within its limit.
     The look inside is not read: the app reads it as untrusted input and says damaged or update in
     its own words. Answers with the canonical link and the body made again from the checked field. */
  function readAppearanceLink(text) {
    return parseLink(text).then(function (parsed) {
      if (parsed.ok) {
        return fail('not_appearance', parsed.kind);
      }
      if (parsed.code !== 'unsupported_kind') {
        return parsed;
      }
      var link = kindAndBody(text);
      if (link.kind !== APPEARANCE.kind) {
        return fail('unsupported_kind');
      }
      var segments = link.body.split('.');
      if (parseInt(segments[0], 10) > APPEARANCE.maxVersion) {
        return fail('unsupported_version');
      }
      var fields = segments.slice(1, -1);
      var data = fields.length === 1 ? b64urlDecodeStrict(fields[0]) : null;
      if (data === null || data.length > APPEARANCE.payloadMaxBytes) {
        return fail('damaged', 'payload');
      }
      var payload = fields[0];
      return makeBody(APPEARANCE.kind, payload, '').then(function (body) {
        return {
          ok: true, kind: APPEARANCE.kind, version: 1, form: link.form, payload: payload, body: body,
          canonical: webForm(APPEARANCE.kind, body)
        };
      });
    });
  }

  /* ---- find in pasted text ---------------------------------------------------------------------- */

  function words(text) {
    var out = [];
    var word = '';
    for (var i = 0; i < text.length; i++) {
      var ch = text.charAt(i);
      if (WHITE_SPACE.indexOf(text.charCodeAt(i)) !== -1) {
        if (word) {
          out.push(word);
          word = '';
        }
      } else {
        word += ch;
      }
    }
    if (word) {
      out.push(word);
    }
    return out;
  }

  function stripWrappers(word) {
    var start = 0;
    var end = word.length;
    while (start < end && LEADING_WRAPPERS.indexOf(word.charAt(start)) !== -1) {
      start += 1;
    }
    while (end > start && TRAILING_WRAPPERS.indexOf(word.charAt(end - 1)) !== -1) {
      end -= 1;
    }
    return word.slice(start, end);
  }

  /* The first link in the text that parses; else the first of our links that does not (so the app
     can say "damaged" or "update"); else no_link. */
  function findLink(text) {
    var list = words(String(text));
    var refused = null;
    function next(index) {
      if (index >= list.length) {
        return Promise.resolve(refused || fail('no_link'));
      }
      var candidate = stripWrappers(list[index]);
      var low = candidate.toLowerCase();
      if (low.indexOf('https://') !== 0 && low.indexOf(APP_SCHEME + ':') !== 0 && low.indexOf(LEGACY_SCHEME + ':') !== 0) {
        return next(index + 1);
      }
      return parseLink(candidate).then(function (result) {
        if (result.ok) {
          return result;
        }
        var message = ERROR_MESSAGES[result.code];
        if (refused === null && (message === 'damaged' || message === 'update') &&
            result.code !== 'bad_chars' && result.code !== 'too_long') {
          refused = result;
        }
        return next(index + 1);
      });
    }
    return next(0);
  }

  /* ---- route and the pending link (the apps' half, kept so this port answers every vector) ------ */

  function route(text, state) {
    return parseLink(text).then(function (result) {
      var ready = state.app === 'ready';
      if (!result.ok) {
        var message = ERROR_MESSAGES[result.code];
        if (message === null) {
          return { 'do': 'ignore' };
        }
        if (!ready) {
          if (result.code === 'damaged' || result.code === 'unsupported_kind' ||
              result.code === 'unsupported_version' || result.code === 'unsupported_form') {
            return { 'do': 'store_pending', pending: trimAscii(String(text)) };
          }
          return { 'do': 'ignore' };
        }
        return { 'do': 'show_error', message: message, code: result.code };
      }
      if (!ready) {
        return { 'do': 'store_pending', pending: result.canonical };
      }
      var relation = has(state, 'relation') ? state.relation : 'none';
      var row;
      var card;
      if (result.kind === 'u') {
        if (result.target.public_key === String(state.self_public_key).toUpperCase()) {
          relation = 'self';
        }
        row = CONTACT_STATES[relation];
        card = 'contact';
      } else {
        row = has(GROUP_STATES, relation) ? GROUP_STATES[relation] : GROUP_STATES.none;
        card = 'group';
      }
      return { 'do': 'show_card', card: card, state: row[0], actions: row[1].slice(), name_from: row[2] };
    });
  }

  function pendingDecision(storedAt, now) {
    var age = now - storedAt;
    return age >= 0 && age < PENDING_TTL_SECONDS ? 'deliver' : 'expire';
  }

  /* ---- the visitor's browser -------------------------------------------------------------------- */

  /* Browsers inside other apps, where Universal Links and App Links often do not fire (section 11.5).
     By user agent, as the contract lists them. */
  function inAppBrowser(agent) {
    var ua = String(agent || '');
    if (ua.indexOf('Instagram') !== -1) {
      return 'instagram';
    }
    if (/FBAN|FBAV|FB_IAB|FBIOS/.test(ua)) {
      return 'facebook';
    }
    if (/musical_ly|BytedanceWebview|TikTok/.test(ua)) {
      return 'tiktok';
    }
    if (ua.indexOf('Telegram-Android') !== -1) {
      return 'telegram';
    }
    if (ua.indexOf('; wv)') !== -1) {
      return 'webview';
    }
    return null;
  }

  /* The iOS major version an iPhone, iPad or iPod reports, or 0. */
  function iosMajor(agent) {
    var m = /(?:iPhone|iPad|iPod)[^)]*? OS (\d+)_/.exec(String(agent || ''));
    return m ? parseInt(m[1], 10) : 0;
  }

  /* The site's languages (tools/site-i18n/languages.json; scripts/build-site-languages.py checks the
     copy), those written right to left, the language tags that are not the bare code, and the tags of
     a browser's languages that name a language besides its code ("tags") or never name it ("not_tags"),
     lowercase (docs/APP-LANGUAGES.md, 2.1). */
  var LANGUAGES = ['ru', 'en', 'ar', 'tr', 'id', 'ms', 'ur', 'fa', 'hi', 'bn', 'uz', 'kk', 'ky', 'tg', 'az',
    'tk', 'uk', 'bs', 'sq', 'fr', 'de', 'es', 'pt', 'it', 'nl', 'sw', 'am', 'so', 'ha', 'ps', 'zh', 'ja', 'ku',
    'pnb', 'sd', 'ug', 'yo'];
  var RIGHT_TO_LEFT = ['ar', 'ur', 'fa', 'ps', 'pnb', 'sd', 'ug'];
  var LANGUAGE_TAGS = { zh: 'zh-Hans', pnb: 'pa-Arab' };
  var SYSTEM_TAGS = { pnb: ['pa-arab', 'pa-aran', 'pa-pk'] };
  var NOT_SYSTEM_TAGS = { ku: ['ku-arab'], sd: ['sd-deva'] };

  /* Whether tag is prefix, or prefix and more subtags: pa-arab-pk begins with pa-arab. */
  function begins(tag, prefix) {
    return tag === prefix || tag.indexOf(prefix + '-') === 0;
  }

  /* Whether a browser's language tag (lowercase, with "-") names a language of the site: its code or
     one of its tags begins the tag, and none of its not_tags (Gurmukhi Punjabi is not the Shahmukhi of
     the site, Central Kurdish not its Kurmanji). */
  function namesLanguage(tag, code) {
    var never = has(NOT_SYSTEM_TAGS, code) ? NOT_SYSTEM_TAGS[code] : [];
    for (var i = 0; i < never.length; i++) {
      if (begins(tag, never[i])) {
        return false;
      }
    }
    var tags = [code].concat(has(SYSTEM_TAGS, code) ? SYSTEM_TAGS[code] : []);
    for (var j = 0; j < tags.length; j++) {
      if (begins(tag, tags[j])) {
        return true;
      }
    }
    return false;
  }

  /* The language of the page: the one the visitor chose on this site (saved), else the first of the
     browser's languages the site has, else English. Traditional Chinese is not the site's Chinese. */
  function pickLanguage(nav, saved) {
    if (saved && LANGUAGES.indexOf(saved) !== -1) {
      return saved;
    }
    var list = nav && nav.languages && nav.languages.length ? nav.languages : [(nav && nav.language) || ''];
    for (var i = 0; i < list.length; i++) {
      var tag = String(list[i]).toLowerCase().replace(/_/g, '-');
      if (begins(tag, 'zh') && /-(tw|hk|mo|hant)\b/.test(tag)) {
        continue;
      }
      for (var j = 0; j < LANGUAGES.length; j++) {
        if (namesLanguage(tag, LANGUAGES[j])) {
          return LANGUAGES[j];
        }
      }
    }
    return 'en';
  }

  /* ---- opening the installed app by itself (section 11.6) --------------------------------------- */

  /* How long the page waits, after handing the link to the app, for a sign that something took over
     (the browser's own "Open Khandaq?" prompt or the app takes the focus) before it shows the
     invitation as though nothing had happened. */
  var OPEN_WAIT_MS = 1800;
  var DESKTOP_PLATFORMS = ['windows', 'macos', 'linux'];

  /* Whether the page hands the link to an installed app as soon as it opens, and how: 'frame' (a
     hidden frame at the khandaq:// form) or null (the "Open in Khandaq" button only). Computers only,
     and there Chromium browsers and Firefox, where a scheme no app has registered fails silently
     inside a frame. Safari may answer it with an alert that the address is invalid; on a phone the
     app opens before the page does (Universal Links, App Links), Chrome on Android starts no app
     without a tap, and Safari on iOS alerts on an unknown scheme; a browser inside another app often
     cannot start an app at all. */
  function autoOpenWay(platform, agent) {
    var ua = String(agent || '');
    if (DESKTOP_PLATFORMS.indexOf(platform) === -1 || inAppBrowser(ua) || /\bElectron\//.test(ua)) {
      return null;
    }
    return /\b(?:Chrome|Chromium|Firefox)\/\d/.test(ua) ? 'frame' : null;
  }

  /* After the hand-over, for ms: 'left' as soon as the page loses the focus or is hidden (the prompt
     or the app came up), 'stayed' when neither happened. Answers once and lets go of its listeners. */
  function watchHandoff(win, doc, ms, done) {
    var answered = false;
    var timer = null;
    function onLeave() {
      finish('left');
    }
    function onVisibility() {
      if (doc.visibilityState === 'hidden') {
        finish('left');
      }
    }
    function finish(outcome) {
      if (answered) {
        return;
      }
      answered = true;
      win.clearTimeout(timer);
      win.removeEventListener('blur', onLeave);
      win.removeEventListener('pagehide', onLeave);
      doc.removeEventListener('visibilitychange', onVisibility);
      done(outcome);
    }
    win.addEventListener('blur', onLeave);
    win.addEventListener('pagehide', onLeave);
    doc.addEventListener('visibilitychange', onVisibility);
    timer = win.setTimeout(function () {
      finish('stayed');
    }, ms);
  }

  /* Calls fn once the visitor is back on the page, shown and focused: at once if they never left. */
  function whenBack(win, doc, fn) {
    function back() {
      return doc.visibilityState !== 'hidden' && (typeof doc.hasFocus !== 'function' || doc.hasFocus());
    }
    function check() {
      if (back()) {
        win.removeEventListener('focus', check);
        doc.removeEventListener('visibilitychange', check);
        fn();
      }
    }
    if (back()) {
      fn();
      return;
    }
    win.addEventListener('focus', check);
    doc.addEventListener('visibilitychange', check);
  }

  /* ---- the page --------------------------------------------------------------------------------- */

  var TEXT = {
    ru: {
      titleUser: 'Вас пригласили в Khandaq',
      titleGroup: 'Вас пригласили в группу в Khandaq',
      titleUpdate: 'Обновите Khandaq, чтобы открыть эту ссылку',
      titleDamaged: 'Эта ссылка повреждена',
      titleChecking: 'Вас пригласили в Khandaq',
      titleOpening: 'Открываем Khandaq',
      labelUser: 'Контакт ',
      labelGroup: 'Группа ',
      leadUser: 'Установите Khandaq и создайте профиль: приложение откроет карточку контакта. ' +
        'Запрос в контакты уйдёт, только когда вы сами нажмёте «Добавить в контакты».',
      leadGroup: 'Установите Khandaq и создайте профиль: приложение откроет карточку группы. ' +
        'Вы вступите в неё, только когда сами нажмёте «Вступить в группу».',
      leadUpdate: 'Эта ссылка для более новой версии Khandaq. Обновите приложение.',
      leadDamaged: 'Ссылка повреждена или обрезана. Попросите прислать её ещё раз.',
      leadChecking: 'Установите Khandaq, чтобы открыть приглашение.',
      leadOpening: 'Если браузер спросит, разрешите открыть Khandaq. Если приложения нет, через пару секунд ' +
        'здесь появится, как его установить.',
      leadUnchecked: 'Этот браузер не может проверить ссылку. Установите Khandaq и откройте ссылку в приложении.',
      stepsPhone: [
        'Установите Khandaq.',
        'Создайте профиль.',
        'Khandaq сам покажет приглашение. Если нет, вернитесь сюда и нажмите «Открыть в Khandaq».'
      ],
      stepsCopy: [
        'Установите Khandaq: ссылка скопируется, когда вы нажмёте кнопку установки.',
        'Создайте профиль.',
        'Вставьте ссылку на экране «Есть ссылка-приглашение?» или вернитесь сюда и нажмите «Открыть в Khandaq».'
      ],
      titleAppearance: 'Оформление для Khandaq',
      leadAppearance: 'В этой ссылке тема, цвета, обои и настройки текста для Khandaq. Приложение покажет ' +
        'оформление, прежде чем вы его примените.',
      stepsAppearancePhone: [
        'Если Khandaq есть на этом телефоне, нажмите «Открыть в Khandaq»: приложение покажет оформление, ' +
          'а «Применить» установит его.',
        'Khandaq здесь ещё нет? Установите его и снова откройте эту ссылку.'
      ],
      stepsAppearanceCopy: [
        'Нажмите «Скопировать ссылку».',
        'В Khandaq откройте «Настройки › Оформление › Импорт оформления».',
        'Вставьте ссылку в поле «Вставить ссылку» и нажмите «Импортировать»: приложение покажет оформление, ' +
          'а «Применить» установит его.'
      ],
      openApp: 'Открыть в Khandaq',
      openInstalled: 'Уже установили? Открыть в Khandaq',
      copied: 'Ссылка скопирована.',
      copiedInstall: 'Ссылка-приглашение скопирована. После установки вставьте её в Khandaq.',
      copyFailed: 'Скопировать автоматически не получилось. Выделите ссылку и скопируйте её.',
      inApp: 'Ссылка открыта внутри {app}, а там Khandaq может не открыться сам. Откройте её в браузере: ' +
        'через меню приложения (кнопка с тремя точками) или кнопкой ниже.',
      inAppNoButton: 'Ссылка открыта внутри {app}, а там Khandaq может не открыться сам. Откройте её в браузере ' +
        'через меню приложения (кнопка с тремя точками): «Открыть в браузере».',
      someApp: 'другого приложения',
      pickLabel: 'Язык'
    },
    en: {
      titleUser: 'You’re invited to Khandaq',
      titleGroup: 'You’re invited to a group on Khandaq',
      titleUpdate: 'Update Khandaq to open this link',
      titleDamaged: 'This link is damaged',
      titleChecking: 'You’re invited to Khandaq',
      titleOpening: 'Opening Khandaq',
      labelUser: 'Contact ',
      labelGroup: 'Group ',
      leadUser: 'Install Khandaq and create a profile: the app opens the contact’s card. ' +
        'No contact request goes out until you tap “Add to contacts” yourself.',
      leadGroup: 'Install Khandaq and create a profile: the app opens the group’s card. ' +
        'You join only when you tap “Join the group” yourself.',
      leadUpdate: 'This link needs a newer version of Khandaq. Update the app.',
      leadDamaged: 'The link is damaged or cut short. Ask for it to be sent again.',
      leadChecking: 'Install Khandaq to open the invitation.',
      leadOpening: 'If your browser asks, let it open Khandaq. If the app is not installed, how to get it ' +
        'appears here in a moment.',
      leadUnchecked: 'This browser cannot check the link. Install Khandaq and open the link in the app.',
      stepsPhone: [
        'Install Khandaq.',
        'Create a profile.',
        'Khandaq shows the invitation by itself. If it does not, come back here and tap “Open in Khandaq”.'
      ],
      stepsCopy: [
        'Install Khandaq: the link is copied when you press the install button.',
        'Create a profile.',
        'Paste the link on the “Have an invitation link?” screen, or come back here and press “Open in Khandaq”.'
      ],
      titleAppearance: 'An appearance for Khandaq',
      leadAppearance: 'This link carries a theme, colours, a wallpaper and text settings for Khandaq. The app shows ' +
        'the look before you apply it.',
      stepsAppearancePhone: [
        'With Khandaq on this phone, press “Open in Khandaq”: the app shows the look, and “Apply” puts it in place.',
        'No Khandaq here yet? Install it, then open this link again.'
      ],
      stepsAppearanceCopy: [
        'Press “Copy link”.',
        'In Khandaq, open Settings › Appearance › Import appearance.',
        'Paste the link into “Paste a link” and press “Import”: the app shows the look, and “Apply” puts it in place.'
      ],
      openApp: 'Open in Khandaq',
      openInstalled: 'Installed already? Open in Khandaq',
      copied: 'Link copied.',
      copiedInstall: 'The invitation link is copied. Paste it into Khandaq once it is installed.',
      copyFailed: 'It could not be copied automatically. Select the link and copy it.',
      inApp: 'This link is open inside {app}, where Khandaq may not open by itself. Open it in your browser: ' +
        'from the app’s menu (the three dots) or with the button below.',
      inAppNoButton: 'This link is open inside {app}, where Khandaq may not open by itself. Open it in your ' +
        'browser from the app’s menu (the three dots): “Open in browser”.',
      someApp: 'another app',
      pickLabel: 'Language'
    }
  };

  var APP_NAMES = { instagram: 'Instagram', facebook: 'Facebook', tiktok: 'TikTok', telegram: 'Telegram' };
  var COPY_PLATFORMS = ['ios', 'windows', 'macos', 'linux'];

  function start(win, doc) {
    var root = doc.documentElement;
    var nav = win.navigator || {};
    var agent = nav.userAgent || '';
    var saved = null;
    try {
      saved = win.localStorage.getItem('kq-lang');
    } catch (e) {
      saved = null;
    }
    /* The language shown: English while the words of another one are on their way. */
    var wanted = pickLanguage(nav, saved);
    var lang = has(TEXT, wanted) ? wanted : 'en';
    /* The page's own words of a generated language, by their English (web/<code>/link.json). */
    var pageWords = {};
    /* What the current address says. 'checking' until the first parse answers; 'unchecked' when the
       browser cannot check a link at all. */
    var current = { state: 'checking', result: null, addresses: {} };
    var generation = 0;
    /* True while the page waits to see whether an installed app took the link (section 11.6). */
    var opening = false;
    /* The links already handed to the app on this visit: each goes once. */
    var handed = {};

    function one(selector) {
      return doc.querySelector(selector);
    }

    function all(selector) {
      return Array.prototype.slice.call(doc.querySelectorAll(selector));
    }

    var el = {
      caption: one('[data-inv-caption]'),
      title: one('[data-inv-title]'),
      label: one('[data-inv-label]'),
      lead: one('[data-inv-lead]'),
      steps: one('[data-inv-steps]'),
      main: one('[data-inv-main]'),
      choose: one('[data-inv-choose]'),
      open: one('[data-inv-open]'),
      copy: one('[data-inv-copy]'),
      status: one('[data-inv-status]'),
      field: one('[data-inv-field]'),
      fieldInput: one('[data-inv-field-input]'),
      fieldCopy: one('[data-inv-field-copy]'),
      inApp: one('[data-inv-inapp]'),
      inAppText: one('[data-inv-inapp-text]'),
      browser: one('[data-inv-browser]'),
      more: one('[data-inv-more]'),
      list: one('[data-dl-list]'),
      picker: one('[data-lang-pick]')
    };
    if (!el.title || !el.list) {
      return;
    }

    function text() {
      return TEXT[lang];
    }

    /* The visitor's platform: site.js has already put its row first and marked it. */
    function yourRow() {
      return el.list.querySelector('.dl-row.is-yours');
    }

    function platformOf(row) {
      return row ? row.getAttribute('data-platform') : null;
    }

    function show(node, visible) {
      if (node) {
        node.hidden = !visible;
      }
    }

    function say(message) {
      if (el.status) {
        el.status.textContent = message || '';
      }
    }

    /* ---- copying, only ever from a press ---- */

    /* Synchronous: done before the press's own navigation or download starts. */
    function copyWithSelection(value) {
      var area = doc.createElement('textarea');
      area.value = value;
      area.setAttribute('readonly', '');
      area.setAttribute('aria-hidden', 'true');
      area.className = 'inv-offscreen';
      doc.body.appendChild(area);
      var active = doc.activeElement;
      var done = false;
      try {
        area.select();
        area.setSelectionRange(0, value.length);
        done = doc.execCommand('copy') === true;
      } catch (e) {
        done = false;
      }
      doc.body.removeChild(area);
      if (active && active.focus) {
        active.focus();
      }
      return done;
    }

    function copyWithClipboard(value) {
      if (!nav.clipboard || !nav.clipboard.writeText) {
        return Promise.reject(new Error('no clipboard API'));
      }
      try {
        return Promise.resolve(nav.clipboard.writeText(value));
      } catch (e) {
        return Promise.reject(e);
      }
    }

    function offerField(value) {
      if (!el.field || !el.fieldInput) {
        return;
      }
      el.fieldInput.value = value;
      show(el.field, true);
      el.fieldInput.focus();
      el.fieldInput.select();
      say(text().copyFailed);
    }

    /* "Copy link": the clipboard API first, the selection next, and the link itself on screen last. */
    function onCopy() {
      if (!current.result || !current.result.ok) {
        return;
      }
      var value = current.result.canonical;
      copyWithClipboard(value).then(function () {
        say(text().copied);
      }, function () {
        if (copyWithSelection(value)) {
          say(text().copied);
        } else {
          offerField(value);
        }
      });
    }

    function onFieldCopy() {
      if (!el.fieldInput) {
        return;
      }
      el.fieldInput.focus();
      el.fieldInput.select();
      var done = false;
      try {
        done = doc.execCommand('copy') === true;
      } catch (e) {
        done = false;
      }
      if (done) {
        say(text().copied);
      } else {
        copyWithClipboard(el.fieldInput.value).then(function () {
          say(text().copied);
        }, function () {
          say(text().copyFailed);
        });
      }
    }

    /* An install or download press on iOS or a computer copies the link for the app's "Paste" after
       the install (section 9.2), then the press goes where its button goes. The selection copy runs
       first because it finishes inside this handler, before the store or the download takes over. */
    function onInstallPress(event) {
      var anchor = event.currentTarget;
      if (!current.result || !current.result.ok || current.result.kind === APPEARANCE.kind || !anchor ||
          !anchor.hasAttribute('data-install')) {
        return;
      }
      var value = current.result.canonical;
      if (copyWithSelection(value)) {
        say(text().copiedInstall);
        return;
      }
      copyWithClipboard(value).then(function () {
        say(text().copiedInstall);
      }, function () {
        /* The press goes on; the "Copy link" button stays for a second try. */
      });
    }

    function onChoose() {
      var row = yourRow();
      if (el.more) {
        el.more.open = true;
      }
      if (row) {
        row.scrollIntoView({ block: 'center' });
        var first = row.querySelector('a');
        if (first) {
          first.focus();
        }
      }
    }

    /* ---- language ---- */

    /* The page's own words in the language shown: Russian as written, English from data-en, any other
       from its link.json by the English, English where that has none. */
    function inLanguage(english, russian) {
      if (lang === 'ru') {
        return russian;
      }
      if (lang === 'en') {
        return english;
      }
      var words = pageWords[lang] || {};
      return has(words, english) ? words[english] : english;
    }

    function applyLanguage() {
      root.lang = has(LANGUAGE_TAGS, lang) ? LANGUAGE_TAGS[lang] : lang;
      root.dir = RIGHT_TO_LEFT.indexOf(lang) !== -1 ? 'rtl' : 'ltr';
      all('[data-en]').forEach(function (node) {
        if (!node.hasAttribute('data-ru')) {
          node.setAttribute('data-ru', node.textContent);
        }
        node.textContent = inLanguage(node.getAttribute('data-en'), node.getAttribute('data-ru'));
      });
      all('[data-en-href]').forEach(function (node) {
        if (!node.hasAttribute('data-ru-href')) {
          node.setAttribute('data-ru-href', node.getAttribute('href') || '');
        }
        var english = node.getAttribute('data-en-href');
        node.setAttribute('href', lang === 'ru' ? node.getAttribute('data-ru-href')
          : lang === 'en' ? english : '/' + lang + english);
      });
      all('[data-en-label]').forEach(function (node) {
        if (!node.hasAttribute('data-ru-label')) {
          node.setAttribute('data-ru-label', node.getAttribute('aria-label') || '');
        }
        node.setAttribute('aria-label', inLanguage(node.getAttribute('data-en-label'), node.getAttribute('data-ru-label')));
      });
      paintPicker();
    }

    /* The picker in the header: the language shown, named as it names itself. */
    function paintPicker() {
      if (!el.picker) {
        return;
      }
      var current = null;
      Array.prototype.forEach.call(el.picker.querySelectorAll('[data-lang]'), function (item) {
        if (item.getAttribute('data-lang') === lang) {
          item.setAttribute('aria-current', 'true');
          current = item;
        } else {
          item.removeAttribute('aria-current');
        }
      });
      var shown = el.picker.querySelector('[data-lang-current]');
      var name = current && (current.querySelector('bdi') || current.querySelector('.lang-name span'));
      var code = el.picker.querySelector('[data-lang-code]');
      if (code) {
        code.textContent = String(lang).toUpperCase();
      }
      if (shown && name) {
        shown.textContent = name.textContent;
        shown.lang = root.lang;
        var summary = el.picker.querySelector('summary');
        if (summary) {
          summary.setAttribute('aria-label', text().pickLabel + ': ' + name.textContent);
        }
      }
    }

    /* Fetches the words of a generated language once (scripts/build-site-languages.py writes them). */
    function loadLanguage(code) {
      if (has(TEXT, code)) {
        return Promise.resolve(true);
      }
      if (LANGUAGES.indexOf(code) === -1 || !win.fetch) {
        return Promise.resolve(false);
      }
      return win.fetch('/' + code + '/link.json').then(function (response) {
        if (!response.ok) {
          throw new Error('HTTP ' + response.status);
        }
        return response.json();
      }).then(function (data) {
        var words = {};
        Object.keys(TEXT.en).forEach(function (key) {
          words[key] = has(data.text || {}, key) ? data.text[key] : TEXT.en[key];
        });
        TEXT[code] = words;
        pageWords[code] = data.page || {};
        return true;
      }).catch(function () {
        return false;
      });
    }

    function useLanguage(code) {
      return loadLanguage(code).then(function (ready) {
        if (ready) {
          lang = code;
          applyLanguage();
          paint();
        }
      });
    }

    /* ---- what the address says ---- */

    function stateOf(result) {
      if (result.ok) {
        return result.kind === APPEARANCE.kind ? 'appearance' : result.kind === 'g' ? 'group' : 'user';
      }
      return ERROR_MESSAGES[result.code] === 'update' ? 'update' : 'damaged';
    }

    /* The addresses the buttons carry, from fixed strings and the checked target only. */
    function addressesOf(result) {
      if (!result.ok) {
        return Promise.resolve({});
      }
      if (result.kind === APPEARANCE.kind) {
        return Promise.resolve(appearanceAddresses(result.body));
      }
      var target = result.target;
      var ident = result.kind === 'u' ? target.tox_id : target.group_key;
      return Promise.all([
        buildLink(result.kind, ident, target.name_hint, 'scheme'),
        androidIntentUrl(result.kind, ident, target.name_hint),
        playStoreUrl(result.kind, ident)
      ]).then(function (made) {
        return { scheme: made[0], intent: made[1], play: made[2] };
      });
    }

    function steps(list) {
      if (!el.steps) {
        return;
      }
      el.steps.textContent = '';
      list.forEach(function (line) {
        var item = doc.createElement('li');
        item.textContent = line;
        el.steps.appendChild(item);
      });
    }

    /* "Contact #A1B2C3": on a right-to-left page the label is isolated left to right, or its # would
       land on the far side of the digits. */
    function keyLabelLine(result, t) {
      var label = RIGHT_TO_LEFT.indexOf(lang) !== -1 ? '\u2066' + result.label + '\u2069' : result.label;
      return (result.kind === 'g' ? t.labelGroup : t.labelUser) + label;
    }

    function paint() {
      var t = text();
      var state = current.state;
      var result = current.result;
      var addresses = current.addresses;
      var ok = !!(result && result.ok);
      /* A look, not an invitation: no key label, no "invitation" caption, no copy for a paste after the
         install; its own steps (docs/LINKS.md 11.2). */
      var appearance = ok && result.kind === APPEARANCE.kind;
      var row = yourRow();
      var platform = platformOf(row);
      show(el.caption, !appearance);

      /* For a moment after the hand-over: what is happening, the key label, no buttons yet. */
      if (opening && ok) {
        el.title.textContent = t.titleOpening;
        doc.title = t.titleOpening + ': Khandaq';
        el.lead.textContent = t.leadOpening;
        show(el.label, !appearance);
        if (el.label && !appearance) {
          el.label.textContent = keyLabelLine(result, t);
        }
        [el.steps, el.main, el.choose, el.open, el.copy, el.field, el.inApp].forEach(function (node) {
          show(node, false);
        });
        return;
      }

      var title = {
        user: t.titleUser, group: t.titleGroup, appearance: t.titleAppearance, update: t.titleUpdate,
        damaged: t.titleDamaged, checking: t.titleChecking, unchecked: t.titleChecking
      }[state];
      el.title.textContent = title;
      doc.title = title + ': Khandaq';
      el.lead.textContent = {
        user: t.leadUser, group: t.leadGroup, appearance: t.leadAppearance, update: t.leadUpdate,
        damaged: t.leadDamaged, checking: t.leadChecking, unchecked: t.leadUnchecked
      }[state];

      show(el.label, ok && !appearance);
      if (ok && !appearance && el.label) {
        el.label.textContent = keyLabelLine(result, t);
      }

      show(el.steps, ok);
      if (appearance) {
        /* A phone opens the link itself; a computer's Import appearance takes it pasted. */
        steps(platform === 'android' || platform === 'ios' ? t.stepsAppearancePhone : t.stepsAppearanceCopy);
      } else if (ok) {
        steps(platform === 'android' ? t.stepsPhone : t.stepsCopy);
      }

      /* The main button: the visitor's own platform, as on the home page. */
      var choose = !!(row && row.hasAttribute('data-choose'));
      var primary = row ? row.querySelector('[data-primary]') : null;
      var label = row ? inLanguage(row.getAttribute('data-cta-en'), row.getAttribute('data-cta')) : '';
      show(el.main, !!(row && primary && !choose));
      show(el.choose, choose);
      if (row && primary && !choose && el.main) {
        el.main.textContent = label;
        el.main.href = platform === 'android' && ok ? addresses.play : primary.getAttribute('href');
        if (COPY_PLATFORMS.indexOf(platform) !== -1 && !appearance) {
          el.main.setAttribute('data-install', '');
        } else {
          el.main.removeAttribute('data-install');
        }
      }
      if (choose && el.choose) {
        el.choose.textContent = label;
      }

      /* The Play buttons in the list carry the referrer too. */
      all('[data-dl-list] [data-store="play"]').forEach(function (anchor) {
        if (!anchor.hasAttribute('data-plain-href')) {
          anchor.setAttribute('data-plain-href', anchor.getAttribute('href'));
        }
        anchor.href = ok ? addresses.play : anchor.getAttribute('data-plain-href');
      });

      show(el.open, ok);
      if (ok && el.open) {
        /* On Android the intent falls back to Play by itself; elsewhere the scheme does nothing, or
           shows an error, until the app is installed, so the button says so. */
        el.open.href = platform === 'android' ? addresses.intent : addresses.scheme;
        el.open.textContent = platform === 'android' ? t.openApp : t.openInstalled;
      }
      show(el.copy, ok);
      if (!ok) {
        show(el.field, false);
      }

      /* Without a platform of its own the visitor chooses from the whole list. */
      if (el.more && !row) {
        el.more.open = true;
      }

      paintInApp(ok, platform, addresses);
    }

    function paintInApp(ok, platform, addresses) {
      var app = inAppBrowser(agent);
      show(el.inApp, !!app);
      if (!app) {
        return;
      }
      var t = text();
      var name = has(APP_NAMES, app) ? APP_NAMES[app] : t.someApp;
      var href = '';
      if (ok && addresses.scheme) {
        var web = current.result.canonical;
        if (platform === 'ios' && iosMajor(agent) >= 17) {
          /* Reported to open Safari from iOS 17 on; not in Apple's documentation (section 11.5). */
          href = 'x-safari-' + web;
        } else if (platform === 'android') {
          /* The default browser, or the app itself once its App Links are verified. */
          href = 'intent://' + HOST + web.slice(('https://' + HOST).length) + '#Intent;scheme=https;end';
        }
      }
      if (el.inAppText) {
        el.inAppText.textContent = (href ? t.inApp : t.inAppNoButton).split('{app}').join(name);
      }
      show(el.browser, !!href);
      if (href && el.browser) {
        el.browser.href = href;
      }
    }

    /* Hands a checked link to the app once, through a hidden frame at its khandaq:// form. The frame
       carries nothing but that address, built from fixed strings and the checked target. */
    function launch(address) {
      var frame = doc.createElement('iframe');
      frame.hidden = true;
      frame.tabIndex = -1;
      frame.setAttribute('aria-hidden', 'true');
      doc.body.appendChild(frame);
      frame.src = address;
    }

    /* On a computer the app, when installed, takes the link at once (section 11.6). True when the page
       is now waiting to see whether it did. */
    function handOver(next) {
      var way = autoOpenWay(platformOf(yourRow()), agent);
      var result = next.result;
      if (!way || !result || !result.ok || !next.addresses.scheme || has(handed, result.canonical)) {
        return false;
      }
      handed[result.canonical] = true;
      opening = true;
      paint();
      var mine = generation;
      watchHandoff(win, doc, OPEN_WAIT_MS, function (outcome) {
        function invitation() {
          if (mine === generation && opening) {
            opening = false;
            paint();
          }
        }
        if (outcome === 'left') {
          whenBack(win, doc, invitation);
        } else {
          invitation();
        }
      });
      launch(next.addresses.scheme);
      return true;
    }

    function render() {
      generation += 1;
      opening = false;
      var mine = generation;
      say('');
      var href = win.location.href;
      parseLink(href).then(function (result) {
        /* A kind the contract does not know may be an appearance: its own reading decides (an appearance
           it refuses is damaged or of a newer version; any other kind stays unsupported_kind). */
        return result.ok || result.code !== 'unsupported_kind' ? result : readAppearanceLink(href);
      }).then(function (result) {
        return addressesOf(result).then(function (addresses) {
          return { state: stateOf(result), result: result, addresses: addresses };
        });
      }).then(function (next) {
        if (mine === generation) {
          current = next;
          if (!handOver(next)) {
            paint();
          }
        }
      }, function () {
        /* No crypto.subtle (an old browser or an insecure context): the link cannot be checked, so
           the page offers the downloads and nothing built from it. */
        if (mine === generation) {
          current = { state: 'unchecked', result: null, addresses: {} };
          paint();
        }
      });
    }

    /* ---- wiring ---- */

    if (el.copy) {
      el.copy.addEventListener('click', onCopy);
    }
    if (el.fieldCopy) {
      el.fieldCopy.addEventListener('click', onFieldCopy);
    }
    if (el.choose) {
      el.choose.addEventListener('click', onChoose);
    }
    if (el.main) {
      el.main.addEventListener('click', onInstallPress);
    }
    all('[data-dl-list] [data-install]').forEach(function (anchor) {
      anchor.addEventListener('click', onInstallPress);
    });
    if (el.picker) {
      el.picker.hidden = false;
      Array.prototype.forEach.call(el.picker.querySelectorAll('[data-lang]'), function (item) {
        item.addEventListener('click', function () {
          var code = item.getAttribute('data-lang');
          try {
            win.localStorage.setItem('kq-lang', code);
          } catch (e) {
            /* Storage is off: the choice holds on this page. */
          }
          el.picker.open = false;
          useLanguage(code);
        });
      });
    }
    win.addEventListener('hashchange', render);

    applyLanguage();
    paint();
    render();
    if (wanted !== lang) {
      useLanguage(wanted);
    }
  }

  return {
    constants: {
      host: HOST, app_scheme: APP_SCHEME, legacy_scheme: LEGACY_SCHEME, android_package: ANDROID_PACKAGE,
      max_input_chars: MAX_INPUT_CHARS, check_hex_chars: CHECK_HEX_CHARS, pending_ttl_seconds: PENDING_TTL_SECONDS,
      open_wait_ms: OPEN_WAIT_MS,
      kinds: {
        u: { max_version: KINDS.u.maxVersion, id_hex: KINDS.u.idHex, name_max_bytes: KINDS.u.nameMaxBytes },
        g: { max_version: KINDS.g.maxVersion, id_hex: KINDS.g.idHex, name_max_bytes: KINDS.g.nameMaxBytes }
      },
      appearance: {
        kind: APPEARANCE.kind, max_version: APPEARANCE.maxVersion, payload_max_bytes: APPEARANCE.payloadMaxBytes
      }
    },
    messages: ERROR_MESSAGES,
    text: TEXT,
    parseLink: parseLink,
    findLink: findLink,
    buildLink: buildLink,
    playStoreUrl: playStoreUrl,
    androidIntentUrl: androidIntentUrl,
    route: route,
    readAppearanceLink: readAppearanceLink,
    appearanceAddresses: appearanceAddresses,
    pendingDecision: pendingDecision,
    keyLabel: keyLabel,
    inAppBrowser: inAppBrowser,
    iosMajor: iosMajor,
    autoOpenWay: autoOpenWay,
    watchHandoff: watchHandoff,
    whenBack: whenBack,
    pickLanguage: pickLanguage,
    languages: LANGUAGES,
    rightToLeft: RIGHT_TO_LEFT,
    languageTags: LANGUAGE_TAGS,
    systemTags: SYSTEM_TAGS,
    notSystemTags: NOT_SYSTEM_TAGS,
    start: start
  };
});
