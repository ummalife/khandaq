#!/usr/bin/env python3
"""Khandaq link contract v1: reference implementation and vector checker.

One link format for every client and for the site (docs/LINKS.md; vectors in link_vectors.json next
to this file):

  parse_link(text)                 - any link that reaches an app or the invitation page: the web form
                                     https://khandaq.org/<kind>#<body>, the app scheme form
                                     khandaq://<kind>/<body>, and the legacy tox: / khandaq:group: /
                                     khandaq://group/ / khandaq://add?id= links. Returns a target or a
                                     refusal with a stable reason code.
  build_link(kind, ident, name)    - the canonical link an app shares, shows as a QR code or copies.
  find_link(text)                  - the first link in pasted text ("Add me in Khandaq: https://...").
  route(text, state)               - what the app does with a link: store it until the profile is open,
                                     show a card with the actions the person may tap, or say why not.
                                     Never sends anything by itself.
  pending_decision(stored, now)    - whether a link stored before sign-in is still delivered.
  play_store_url / android_intent_url - the store and intent addresses the invitation page builds.

Standard library only (hashlib, base64, re, json). Names inside links are shown through the name
contract (tools/names/name_vectors_check.py, imported from the sibling folder).

Usage:
  python3 -I link_vectors_check.py [--vectors PATH]   check every vector; exit 1 on any mismatch
  python3 -I link_vectors_check.py --show TEXT        print what parse_link and find_link give for TEXT
  python3 -I link_vectors_check.py --build KIND ID [NAME]
                                                      print the web, scheme, store and intent forms
"""
import base64
import hashlib
import json
import re
import sys
from pathlib import Path
from urllib.parse import quote

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "names"))
import name_vectors_check as names  # noqa: E402

CONTRACT_VERSION = 1

# ---- fixed addresses ----------------------------------------------------------------------------

HOST = "khandaq.org"                       # the only https host a link may name (www only redirects)
APP_SCHEME = "khandaq"                     # registered by iOS, Android and the desktop installers
LEGACY_SCHEME = "tox"                      # the old QR codes and links, still accepted
ANDROID_PACKAGE = "com.khandaq.messenger"  # applicationId of the Play build (namespace is org.*)
IOS_APP_ID = "DQRPWB97AB.org.khandaq.messenger"
PLAY_DETAILS_URL = "https://play.google.com/store/apps/details?id=" + ANDROID_PACKAGE

# ---- limits -------------------------------------------------------------------------------------

MAX_INPUT_CHARS = 2048         # longer input is refused before it is parsed
CHECK_HEX_CHARS = 6            # the link check: first 3 bytes of SHA-256, upper-case hex
PENDING_TTL_SECONDS = 7 * 24 * 3600
TOX_ID_HEX = 76                # public key 32 B + nospam 4 B + checksum 2 B
KEY_HEX = 64                   # a public key or an NGC group chat id
LABEL_HEX = names.FALLBACK_KEY_HEX_CHARS

# Kinds are one lower-case ASCII letter, the path of the web form and the host of the scheme form.
# max_version: the highest body version this contract version understands for the kind.
# name_max_bytes: UTF-8 bytes of the optional name hint.
KINDS = {
    "u": {"what": "a person: add to contacts", "max_version": 1, "id_hex": TOX_ID_HEX,
          "name_max_bytes": 64},
    "g": {"what": "a group: join", "max_version": 1, "id_hex": KEY_HEX, "name_max_bytes": 48},
}
# Letters that are taken but have no handler yet. They parse as unsupported_kind ("update Khandaq")
# exactly like any other unknown letter; the list only keeps them from being used for something else.
RESERVED_KINDS = {"m": "a message", "c": "a call", "s": "a section of the app"}

# Every code parse_link can return, and the one message each maps to in the apps.
ERROR_MESSAGES = {
    "empty": None,                    # nothing to say: ignore
    "bad_chars": "damaged",
    "too_long": "damaged",
    "not_a_link": "not_khandaq",
    "foreign_scheme": "not_khandaq",
    "foreign_host": "not_khandaq",
    "damaged": "damaged",
    "unsupported_kind": "update",
    "unsupported_version": "update",
    "unsupported_form": "update",
    "no_link": "not_khandaq",         # find_link only: pasted text holds none of our links
}
DAMAGED_DETAILS = ("body", "check", "segments", "id", "tox_checksum", "name")

MESSAGES = {
    "damaged": {
        "ru": "Ссылка повреждена или обрезана. Попросите прислать её ещё раз.",
        "en": "The link is damaged or cut short. Ask for it to be sent again.",
    },
    "update": {
        "ru": "Эта ссылка для более новой версии Khandaq. Обновите приложение.",
        "en": "This link needs a newer version of Khandaq. Update the app.",
    },
    "not_khandaq": {
        "ru": "Это не ссылка Khandaq.",
        "en": "This is not a Khandaq link.",
    },
}

# ---- character sets -----------------------------------------------------------------------------

ASCII_WHITESPACE = " \t\n\r\f\v"           # trimmed from both ends of a link, nothing else is
# Unicode White_Space (PropList.txt): what separates words when a link is looked for in pasted text.
WHITE_SPACE = frozenset([*range(0x09, 0x0E), 0x20, 0x85, 0xA0, 0x1680, *range(0x2000, 0x200B),
                         0x2028, 0x2029, 0x202F, 0x205F, 0x3000])
# Wrappers around a link in a sentence, removed before it is parsed.
LEADING_WRAPPERS = "<([{\"'«“‘„"
TRAILING_WRAPPERS = ">)]}\"'».,;:!?“”’"

SCHEME_RE = re.compile(r"[A-Za-z][A-Za-z0-9+.\-]*")
BODY_RE = re.compile(r"[A-Za-z0-9_\-.]+")
SEGMENT_RE = re.compile(r"[A-Za-z0-9_\-]+")
VERSION_RE = re.compile(r"[1-9][0-9]{0,2}")
UPPER_HEX_RE = re.compile(r"[0-9A-F]+")
ANY_HEX_RE = re.compile(r"[0-9A-Fa-f]+")
KIND_RE = re.compile(r"[a-z]")


# ---- small pieces -------------------------------------------------------------------------------

def tox_checksum_ok(tox_id_hex: str) -> bool:
    """The 2-byte checksum of a Tox ID: XOR of the even and of the odd bytes of key + nospam."""
    data = bytes.fromhex(tox_id_hex)
    check = [0, 0]
    for i, byte in enumerate(data[:36]):
        check[i % 2] ^= byte
    return bytes(check) == data[36:38]


def link_check(kind: str, body_without_check: str) -> str:
    """The last segment of every body: SHA-256 of "<kind>#<body before the check>", first 3 bytes,
    upper-case hex. The same rule for every kind and version, so any client can tell a damaged link
    from one it is too old for."""
    digest = hashlib.sha256(f"{kind}#{body_without_check}".encode("ascii")).digest()
    return digest[: CHECK_HEX_CHARS // 2].hex().upper()


def b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def b64url_decode_strict(text: str):
    """Bytes, or None unless `text` is the one canonical unpadded base64url spelling of them."""
    if not text or len(text) % 4 == 1 or not SEGMENT_RE.fullmatch(text):
        return None
    padded = text.translate(str.maketrans("-_", "+/")) + "=" * (-len(text) % 4)
    try:
        data = base64.b64decode(padded, validate=True)
    except ValueError:
        return None
    return data if b64url_encode(data) == text else None


def decode_name_hint(segment: str, max_bytes: int):
    """The name hint of a body: strict base64url, 1..max_bytes bytes, strict UTF-8, no NUL."""
    data = b64url_decode_strict(segment)
    if data is None or not 1 <= len(data) <= max_bytes or b"\x00" in data:
        return None
    try:
        return data.decode("utf-8", "strict")
    except UnicodeDecodeError:
        return None


def key_label(key_hex: str) -> str:
    """'#A1B2C3': the last six hex digits of the key, the short label of docs/NAMES.md §5.2. It helps
    to recognise a key; it is not a security check (anyone can grind a key with a chosen suffix)."""
    return "#" + key_hex[-LABEL_HEX:].upper()


def _fail(code: str, detail=None) -> dict:
    return {"ok": False, "code": code, "detail": detail}


def _first_of(text: str, chars: str) -> int:
    hits = [i for i in (text.find(c) for c in chars) if i != -1]
    return min(hits) if hits else len(text)


# ---- parse --------------------------------------------------------------------------------------

def parse_link(text: str) -> dict:
    """Parse one link. The order of the tests is part of the contract (docs/LINKS.md §4)."""
    s = text.strip(ASCII_WHITESPACE)
    if not s:
        return _fail("empty")
    if any(not 0x21 <= ord(c) <= 0x7E for c in s):
        return _fail("bad_chars")
    if len(s) > MAX_INPUT_CHARS:
        return _fail("too_long")
    colon = s.find(":")
    if colon <= 0 or not SCHEME_RE.fullmatch(s[:colon]):
        return _fail("not_a_link")
    scheme = s[:colon].lower()
    rest = s[colon + 1:]
    if scheme == "https":
        return _parse_web(rest)
    if scheme == APP_SCHEME:
        return _parse_app(rest)
    if scheme == LEGACY_SCHEME:
        return _parse_tox(rest)
    return _fail("foreign_scheme")


def _parse_web(rest: str) -> dict:
    if not rest.startswith("//"):
        return _fail("not_a_link")
    rest = rest[2:]
    end = _first_of(rest, "/?#")
    authority, rest = rest[:end], rest[end:]
    # No userinfo, no port, no trailing dot, no other host: compared as a whole, case-insensitively.
    if authority.lower() != HOST:
        return _fail("foreign_host")
    hash_at = rest.find("#")
    fragment = rest[hash_at + 1:] if hash_at != -1 else None
    before_fragment = rest if hash_at == -1 else rest[:hash_at]
    path = before_fragment.split("?", 1)[0]      # the query is ignored, whatever it holds
    if len(path) == 2 and path[0] == "/" and KIND_RE.fullmatch(path[1]):
        kind = path[1]
    elif len(path) >= 3 and path[0] == "/" and KIND_RE.fullmatch(path[1]) and path[2] == "/":
        return _fail("unsupported_form")         # /<kind>/<alias>: reserved for a future registry
    else:
        return _fail("not_a_link")
    if not fragment:
        return _fail("damaged", "body")
    return _parse_body(kind, fragment, "web")


def _parse_app(rest: str) -> dict:
    if rest[:6].lower() == "group:":
        return _legacy_group(rest[6:], "khandaq_group")
    if not rest.startswith("//"):
        return _fail("not_a_link")
    rest = rest[2:]
    end = _first_of(rest, "/?#")
    host, tail = rest[:end].lower(), rest[end:]
    if KIND_RE.fullmatch(host):
        if not tail.startswith("/"):
            return _fail("damaged", "body")
        body = tail[1:]
        if not body or any(c in body for c in "/?#"):
            return _fail("damaged", "body")
        return _parse_body(host, body, "scheme")
    if host == "group":
        path = tail[:_first_of(tail, "?#")]
        if not path.startswith("/"):
            return _fail("damaged", "id")
        key = path[1:-1] if path.endswith("/") and len(path) > 1 else path[1:]
        return _legacy_group(key, "khandaq_group")
    if host == "add":
        path = tail[:_first_of(tail, "?#")]
        if path not in ("", "/"):
            return _fail("damaged", "id")
        query_at = tail.find("?")
        query = tail[query_at + 1:].split("#", 1)[0] if query_at != -1 else ""
        value = None
        for pair in query.split("&"):
            name, _, val = pair.partition("=")
            if name.lower() == "id":
                value = val
                break
        if value is None:
            return _fail("damaged", "id")
        return _legacy_contact(value, "khandaq_add")
    return _fail("not_a_link")


def _parse_tox(rest: str) -> dict:
    payload = rest[2:] if rest.startswith("//") else rest
    payload = payload[:_first_of(payload, "?#")].rstrip("/")
    if len(payload) == TOX_ID_HEX:
        return _legacy_contact(payload, "tox")
    if len(payload) == KEY_HEX:
        # Android has always read tox:<64 hex> as a public group (ToxLink.java); kept.
        return _legacy_group(payload, "tox")
    return _fail("damaged", "id")


def _legacy_contact(hex_text: str, form: str) -> dict:
    if len(hex_text) != TOX_ID_HEX or not ANY_HEX_RE.fullmatch(hex_text):
        return _fail("damaged", "id")
    tox_id = hex_text.upper()
    if not tox_checksum_ok(tox_id):
        return _fail("damaged", "tox_checksum")
    return _accept("u", 1, form, tox_id, None)


def _legacy_group(hex_text: str, form: str) -> dict:
    if len(hex_text) != KEY_HEX or not ANY_HEX_RE.fullmatch(hex_text):
        return _fail("damaged", "id")
    return _accept("g", 1, form, hex_text.upper(), None)


def _parse_body(kind: str, body: str, form: str) -> dict:
    # 1. The envelope every kind and version keeps: <version>.<field>[.<field>...].<check>
    if not BODY_RE.fullmatch(body):
        return _fail("damaged", "body")
    segments = body.split(".")
    if len(segments) < 3 or any(not seg for seg in segments):
        return _fail("damaged", "body")
    if not VERSION_RE.fullmatch(segments[0]):
        return _fail("damaged", "body")
    check = segments[-1]
    if len(check) != CHECK_HEX_CHARS or not UPPER_HEX_RE.fullmatch(check):
        return _fail("damaged", "body")
    # 2. The check covers the whole body, so a cut or an edit anywhere is caught here.
    if check != link_check(kind, body[: -(CHECK_HEX_CHARS + 1)]):
        return _fail("damaged", "check")
    # 3. Only now: does this client know the kind and the version?
    spec = KINDS.get(kind)
    if spec is None:
        return _fail("unsupported_kind")
    version = int(segments[0])
    if version > spec["max_version"]:
        return _fail("unsupported_version")
    # 4. Fields of version 1: <id>[.<name hint>]
    fields = segments[1:-1]
    if len(fields) not in (1, 2):
        return _fail("damaged", "segments")
    ident = fields[0]
    if len(ident) != spec["id_hex"] or not UPPER_HEX_RE.fullmatch(ident):
        return _fail("damaged", "id")
    if kind == "u" and not tox_checksum_ok(ident):
        return _fail("damaged", "tox_checksum")
    hint = None
    if len(fields) == 2:
        hint = decode_name_hint(fields[1], spec["name_max_bytes"])
        if hint is None:
            return _fail("damaged", "name")
    return _accept(kind, version, form, ident, hint)


def _accept(kind: str, version: int, form: str, ident: str, hint) -> dict:
    if kind == "u":
        target = {"tox_id": ident, "public_key": ident[:KEY_HEX], "nospam": ident[KEY_HEX:72],
                  "name_hint": hint}
        shown = names.sanitize_incoming_name(hint) if hint is not None else ""
    else:
        target = {"group_key": ident, "name_hint": hint}
        shown = names.sanitize_display_text(hint) if hint is not None else ""
    return {"ok": True, "kind": kind, "version": version, "form": form, "target": target,
            "canonical": _web(kind, _body(kind, ident, hint)),
            "display_name": shown, "label": key_label(ident[:KEY_HEX])}


# ---- build --------------------------------------------------------------------------------------

def name_hint(kind: str, name) -> str:
    """What goes into a link for `name` ("" = no hint segment).

    u: the name as other clients show it (sanitize_incoming_name, so a legacy own name never leaks
       raw), then whole words while they fit in 64 UTF-8 bytes.
    g: the group name as shown (sanitize_display_text), cut at a code point boundary to 48 bytes.
    """
    if not name:
        return ""
    if kind == "u":
        kept = []
        for word in names.sanitize_incoming_name(name).split(" "):
            if not word or names.utf8_len(" ".join(kept + [word])) > KINDS["u"]["name_max_bytes"]:
                break
            kept.append(word)
        return " ".join(kept)
    text = names.sanitize_display_text(name)
    while names.utf8_len(text) > KINDS["g"]["name_max_bytes"]:
        text = text[:-1]
    return text.strip(" ")


def _body(kind: str, ident: str, hint) -> str:
    parts = ["1", ident]
    if hint:
        parts.append(b64url_encode(hint.encode("utf-8")))
    head = ".".join(parts)
    return head + "." + link_check(kind, head)


def _web(kind: str, body: str) -> str:
    return f"https://{HOST}/{kind}#{body}"


def _scheme(kind: str, body: str) -> str:
    return f"{APP_SCHEME}://{kind}/{body}"


def _checked_ident(kind: str, ident: str) -> str:
    spec = KINDS.get(kind)
    if spec is None:
        raise ValueError(f"unknown kind {kind!r}")
    ident = ident.upper()
    if len(ident) != spec["id_hex"] or not UPPER_HEX_RE.fullmatch(ident):
        raise ValueError("bad id")
    if kind == "u" and not tox_checksum_ok(ident):
        raise ValueError("bad Tox ID checksum")
    return ident


def build_link(kind: str, ident: str, name=None, form: str = "web") -> str:
    """The canonical link: form "web" (shared, QR, copy) or "scheme" ("Open in Khandaq")."""
    ident = _checked_ident(kind, ident)
    body = _body(kind, ident, name_hint(kind, name))
    return _web(kind, body) if form == "web" else _scheme(kind, body)


def play_store_url(kind: str, ident: str) -> str:
    """The Play listing with an install referrer: the scheme link WITHOUT the name hint, so Google
    Play learns the key it needs to deliver and nothing more (docs/LINKS.md §9.1)."""
    link = _scheme(kind, _body(kind, _checked_ident(kind, ident), None))
    return PLAY_DETAILS_URL + "&referrer=" + quote(link, safe="")


def android_intent_url(kind: str, ident: str, name=None) -> str:
    """'Open in Khandaq' on Android: the installed app by package; Play (with referrer) otherwise."""
    ident = _checked_ident(kind, ident)
    body = _body(kind, ident, name_hint(kind, name))
    fallback = quote(play_store_url(kind, ident), safe="")
    return (f"intent://{kind}/{body}#Intent;scheme={APP_SCHEME};package={ANDROID_PACKAGE};"
            f"S.browser_fallback_url={fallback};end")


# ---- find in pasted text ------------------------------------------------------------------------

def _words(text: str):
    word = []
    for ch in text:
        if ord(ch) in WHITE_SPACE:
            if word:
                yield "".join(word)
                word = []
        else:
            word.append(ch)
    if word:
        yield "".join(word)


def find_link(text: str) -> dict:
    """The first link in `text` that parses; else the first of our links that does not (so the app
    can say "damaged" or "update"); else no_link. A word counts only if it starts with one of our
    schemes once the wrappers around it are gone."""
    refused = None
    for word in _words(text):
        candidate = word.lstrip(LEADING_WRAPPERS).rstrip(TRAILING_WRAPPERS)
        low = candidate.lower()
        if not (low.startswith("https://") or low.startswith(APP_SCHEME + ":")
                or low.startswith(LEGACY_SCHEME + ":")):
            continue
        result = parse_link(candidate)
        if result["ok"]:
            return result
        if refused is None and ERROR_MESSAGES.get(result["code"]) in ("damaged", "update") \
                and result["code"] not in ("bad_chars", "too_long"):
            refused = result
    return refused or _fail("no_link")


# ---- route --------------------------------------------------------------------------------------

CONTACT_STATES = {
    # relation: (card state, actions the person may tap, where the shown name comes from)
    "self": ("self", [], "own"),
    "blocked": ("blocked", ["unblock"], "link"),
    "friend": ("contact", ["open_chat"], "local"),
    "request_sent": ("request_sent", ["open_chat"], "local"),
    "request_received": ("request_received", ["accept_request"], "link"),
    "none": ("not_contact", ["add_contact"], "link"),
}
GROUP_STATES = {
    "member": ("member", ["open_group"], "local"),
    "none": ("not_member", ["join_group"], "link"),
}


def route(text: str, state: dict) -> dict:
    """What an app does with a link that reached it.

    state["app"]: "no_profile" (first launch, profile not created yet), "locked" (sign-in, password,
    PIN or biometric lock on screen) or "ready". state["self_public_key"]: own key. state["relation"]:
    what the app knows about the target: for a person "blocked" > "friend" > "request_sent" >
    "request_received" > "none" (the first that holds); for a group "member" or "none".
    """
    result = parse_link(text)
    ready = state["app"] == "ready"
    if not result["ok"]:
        message = ERROR_MESSAGES[result["code"]]
        if message is None:
            return {"do": "ignore"}
        if not ready:
            # Ours but refused: kept, so the person sees why once the profile is open. Anything else
            # is not ours and has nothing to say later.
            if result["code"] in ("damaged", "unsupported_kind", "unsupported_version",
                                  "unsupported_form"):
                return {"do": "store_pending", "pending": text.strip(ASCII_WHITESPACE)}
            return {"do": "ignore"}
        return {"do": "show_error", "message": message, "code": result["code"]}
    if not ready:
        return {"do": "store_pending", "pending": result["canonical"]}
    target = result["target"]
    if result["kind"] == "u":
        relation = "self" if target["public_key"] == state["self_public_key"].upper() \
            else state.get("relation", "none")
        card_state, actions, name_from = CONTACT_STATES[relation]
        card = "contact"
    else:
        relation = state.get("relation", "none")
        card_state, actions, name_from = GROUP_STATES.get(relation, GROUP_STATES["none"])
        card = "group"
    return {"do": "show_card", "card": card, "state": card_state, "actions": list(actions),
            "name_from": name_from}


def pending_decision(stored_at: int, now: int) -> str:
    """A pending link is delivered once, if it is younger than the TTL by the wall clock. A time in
    the future (the clock went back) is not trusted: the link is dropped."""
    age = now - stored_at
    return "deliver" if 0 <= age < PENDING_TTL_SECONDS else "expire"


# ---- vector checking ---------------------------------------------------------------------------

def _compare(cid: str, what: str, got, want, failures: list) -> None:
    if got != want:
        failures.append(f"{cid}: {what} = {got!r}, want {want!r}")


def _check_result(cid: str, got: dict, want: dict, failures: list) -> None:
    for field, value in want.items():
        _compare(cid, field, got.get(field), value, failures)
    if got["ok"]:
        # Properties every client relies on: the canonical link parses to the same target, and
        # pasting it alone finds it.
        again = parse_link(got["canonical"])
        if not again["ok"] or (again["kind"], again["target"], again["canonical"]) != \
                (got["kind"], got["target"], got["canonical"]):
            failures.append(f"{cid}: canonical link does not parse back to the same target")
        elif find_link(got["canonical"]) != again:
            failures.append(f"{cid}: find_link(canonical) differs from parse_link(canonical)")
    elif got["code"] not in ERROR_MESSAGES:
        failures.append(f"{cid}: unknown code {got['code']!r}")
    elif got["code"] == "damaged" and got["detail"] not in DAMAGED_DETAILS:
        failures.append(f"{cid}: unknown damaged detail {got['detail']!r}")


def check(vectors_path: Path) -> int:
    doc = json.loads(vectors_path.read_text(encoding="utf-8"))
    failures = []
    if doc.get("contract_version") != CONTRACT_VERSION:
        failures.append(f"contract_version {doc.get('contract_version')} != {CONTRACT_VERSION}")
    consts = doc.get("constants", {})
    expected_consts = {
        "host": HOST, "app_scheme": APP_SCHEME, "legacy_scheme": LEGACY_SCHEME,
        "android_package": ANDROID_PACKAGE, "ios_app_id": IOS_APP_ID,
        "max_input_chars": MAX_INPUT_CHARS, "check_hex_chars": CHECK_HEX_CHARS,
        "pending_ttl_seconds": PENDING_TTL_SECONDS,
        "kinds": {k: {"max_version": v["max_version"], "id_hex": v["id_hex"],
                      "name_max_bytes": v["name_max_bytes"]} for k, v in KINDS.items()},
        "reserved_kinds": sorted(RESERVED_KINDS),
    }
    for key, value in expected_consts.items():
        _compare("constants", key, consts.get(key), value, failures)

    for case in doc["parse_cases"]:
        _check_result(case["id"], parse_link(case["input"]), case["expect"], failures)
    for case in doc["find_cases"]:
        _check_result(case["id"], find_link(case["text"]), case["expect"], failures)
    for case in doc["build_cases"]:
        cid, want = case["id"], case["expect"]
        try:
            got = {
                "web": build_link(case["kind"], case["ident"], case.get("name")),
                "scheme": build_link(case["kind"], case["ident"], case.get("name"), "scheme"),
                "play_store": play_store_url(case["kind"], case["ident"]),
                "android_intent": android_intent_url(case["kind"], case["ident"], case.get("name")),
            }
        except ValueError as exc:
            got = {"error": str(exc)}
        for field, value in want.items():
            _compare(cid, field, got.get(field), value, failures)
        if "web" in got:
            parsed = parse_link(got["web"])
            if not parsed["ok"] or parsed["canonical"] != got["web"]:
                failures.append(f"{cid}: built link is not canonical")
            scheme = parse_link(got["scheme"])
            if not scheme["ok"] or scheme["target"] != parsed["target"]:
                failures.append(f"{cid}: scheme form differs from the web form")
    for case in doc["route_cases"]:
        _compare(case["id"], "route", route(case["link"], case["state"]), case["expect"], failures)
    for case in doc["pending_cases"]:
        _compare(case["id"], "pending", pending_decision(case["stored_at"], case["now"]),
                 case["expect"], failures)
    for code, texts in doc.get("messages", {}).items():
        _compare("messages", code, texts, MESSAGES.get(code), failures)

    total = sum(len(doc[k]) for k in ("parse_cases", "find_cases", "build_cases", "route_cases",
                                      "pending_cases"))
    for line in failures:
        print("FAIL", line)
    print(f"{total} vectors, {len(failures)} failures (link contract v{CONTRACT_VERSION})")
    return 1 if failures else 0


def main(argv) -> int:
    here = Path(__file__).resolve().parent
    if len(argv) >= 2 and argv[0] == "--show":
        print(json.dumps({"parse_link": parse_link(argv[1]), "find_link": find_link(argv[1])},
                         ensure_ascii=False, indent=2))
        return 0
    if len(argv) >= 3 and argv[0] == "--build":
        kind, ident = argv[1], argv[2]
        name = argv[3] if len(argv) >= 4 else None
        print(json.dumps({
            "web": build_link(kind, ident, name),
            "scheme": build_link(kind, ident, name, "scheme"),
            "play_store": play_store_url(kind, ident),
            "android_intent": android_intent_url(kind, ident, name),
        }, ensure_ascii=False, indent=2))
        return 0
    vectors = Path(argv[1]) if len(argv) >= 2 and argv[0] == "--vectors" else here / "link_vectors.json"
    return check(vectors)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
