#!/usr/bin/env python3
"""Write link_vectors.json from the hand-written expectations below.

Every expectation is written by hand from docs/LINKS.md, and the links, checks and Tox IDs are
computed here with code of their own (hashlib, base64), not with the reference: the builder refuses
to write the file while link_vectors_check.py disagrees with any case. Two independent spellings of
the same rules agreeing is the point. Shown names are written by hand from docs/NAMES.md and checked
by the reference through the name contract.

Usage: python3 -I build_link_vectors.py [OUT_JSON]
"""
import base64
import hashlib
import json
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import link_vectors_check as ref  # noqa: E402

TTL = 7 * 24 * 3600


# ---- identities made for the vectors (nobody holds these keys) ----------------------------------

def make_tox_id(seed: str, nospam: str) -> str:
    key = hashlib.sha256(seed.encode("utf-8")).hexdigest().upper()
    raw = bytes.fromhex(key + nospam)
    even = odd = 0
    for i in range(0, 36, 2):
        even ^= raw[i]
        odd ^= raw[i + 1]
    return key + nospam + f"{even:02X}{odd:02X}"


ISA = make_tox_id("khandaq-links-vector-isa", "0BADF00D")
ISA_NEW_NOSPAM = make_tox_id("khandaq-links-vector-isa", "C0FFEE01")
SELF = make_tox_id("khandaq-links-vector-self", "1A2B3C4D")
GROUP = hashlib.sha256(b"khandaq-links-vector-group").hexdigest().upper()
ISA_BAD_SUM = ISA[:-2] + f"{int(ISA[-2:], 16) ^ 0x01:02X}"
ISA_KEY = ISA[:64]


# ---- links spelled independently of the reference -----------------------------------------------

def chk(kind: str, head: str) -> str:
    return hashlib.sha256((kind + "#" + head).encode("ascii")).hexdigest()[:6].upper()


def b64(data) -> str:
    if isinstance(data, str):
        data = data.encode("utf-8")
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def sealed(kind: str, head: str) -> str:
    """A body with a correct check, whatever its fields: what a hostile or future builder sends."""
    return head + "." + chk(kind, head)


def body(kind: str, ident: str, name=None) -> str:
    return sealed(kind, "1." + ident + ("." + b64(name) if name else ""))


def web(kind: str, ident: str, name=None) -> str:
    return f"https://khandaq.org/{kind}#{body(kind, ident, name)}"


def scheme(kind: str, ident: str, name=None) -> str:
    return f"khandaq://{kind}/{body(kind, ident, name)}"


def pct(text: str) -> str:
    keep = set("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")
    return "".join(c if c in keep else "%{:02X}".format(ord(c)) for c in text)


def play(kind: str, ident: str) -> str:
    return ("https://play.google.com/store/apps/details?id=com.khandaq.messenger&referrer="
            + pct(scheme(kind, ident)))


def intent(kind: str, ident: str, name=None) -> str:
    return (f"intent://{kind}/{body(kind, ident, name)}#Intent;scheme=khandaq;"
            f"package=com.khandaq.messenger;S.browser_fallback_url={pct(play(kind, ident))};end")


# ---- expected results ----------------------------------------------------------------------------

def ok_u(form: str, ident: str = ISA, hint=None, shown=None) -> dict:
    return {"ok": True, "kind": "u", "version": 1, "form": form,
            "target": {"tox_id": ident, "public_key": ident[:64], "nospam": ident[64:72],
                       "name_hint": hint},
            "canonical": web("u", ident, hint),
            "display_name": hint if shown is None else shown,
            "label": "#" + ident[58:64]}


def ok_g(form: str, key: str = GROUP, hint=None, shown=None) -> dict:
    return {"ok": True, "kind": "g", "version": 1, "form": form,
            "target": {"group_key": key, "name_hint": hint},
            "canonical": web("g", key, hint),
            "display_name": (hint or "") if shown is None else shown,
            "label": "#" + key[58:64]}


def err(code: str, detail=None) -> dict:
    return {"ok": False, "code": code, "detail": detail}


def ok_u_plain(form: str, ident: str = ISA) -> dict:
    case = ok_u(form, ident)
    case["display_name"] = ""
    return case


def case(cid: str, text: str, expect: dict, note: str = "") -> dict:
    return {"id": cid, "input": text, "expect": expect, "note": note}


LINK = web("u", ISA)
NAMED = web("u", ISA, "Иса Дагестани")
CYR_64 = "Абвгдежзийклмнопрстуфхцчшщыэюяа"  + "б"   # 32 letters = 64 bytes
CYR_65_BYTES = CYR_64 + "a"                          # 64 + 1 byte
GROUP_49 = "x" * 49
v2 = sealed("u", "2." + ISA)

PARSE = [
    # ---- the web form, valid --------------------------------------------------------------------
    case("web-u", LINK, ok_u_plain("web"), "the canonical link without a name"),
    case("web-u-name-cyrillic", NAMED, ok_u("web", hint="Иса Дагестани")),
    case("web-u-name-latin", web("u", ISA, "John Smith"), ok_u("web", hint="John Smith")),
    case("web-u-name-arabic", web("u", ISA, "محمد علي"), ok_u("web", hint="محمد علي")),
    case("web-u-name-chinese", web("u", ISA, "王小明"), ok_u("web", hint="王小明")),
    case("web-u-name-64-bytes", web("u", ISA, CYR_64), ok_u("web", hint=CYR_64),
         "the longest hint a person link may carry"),
    case("web-u-host-upper-case", LINK.replace("https://khandaq.org", "HTTPS://KHANDAQ.ORG"),
         ok_u_plain("web"), "scheme and host compare without case; the canonical link is lower case"),
    case("web-u-utm-query", LINK.replace("/u#", "/u?utm_source=telegram&utm_medium=share#"),
         ok_u_plain("web"), "a query is ignored whatever it holds"),
    case("web-u-fbclid-query", LINK.replace("/u#", "/u?fbclid=IwAR0Zx-1_y#"), ok_u_plain("web"),
         "Facebook adds fbclid to every outgoing link"),
    case("web-u-query-with-link", LINK.replace("/u#", "/u?next=https%3A%2F%2Fevil.example#"),
         ok_u_plain("web"), "nothing from the query is ever used, so it cannot redirect"),
    case("web-u-trimmed", "  \n" + LINK + "\t \r\n", ok_u_plain("web"),
         "ASCII white space at both ends is trimmed"),
    case("web-g", web("g", GROUP), ok_g("web")),
    case("web-g-name-emoji", web("g", GROUP, "Семья 👨‍👩‍👧"),
         ok_g("web", hint="Семья 👨‍👩‍👧"), "group names keep emoji (NAMES §8)"),
    # ---- names in links are hints, shown through docs/NAMES.md ----------------------------------
    case("web-u-name-html", web("u", ISA, "<b>Isa</b>"), ok_u("web", hint="<b>Isa</b>", shown="b Isa b"),
         "markup is never parsed; the shown name is the cleaned one"),
    case("web-u-name-rlo", web("u", ISA, "Isa‮gpj.exe"),
         ok_u("web", hint="Isa‮gpj.exe", shown="Isagpj exe"), "bidi override removed"),
    case("web-u-name-invisible-only", web("u", ISA, "​​"),
         ok_u("web", hint="​​", shown=""), "nothing left: the card uses the key label"),
    case("web-u-name-digits-only", web("u", ISA, "12345"), ok_u("web", hint="12345", shown="")),
    case("web-u-name-impersonation", web("u", ISA, "Khandaq Support"),
         ok_u("web", hint="Khandaq Support"), "valid as a name: the card marks it as given by the link"),
    case("web-u-name-fullwidth", web("u", ISA, "Ｉｓａ"), ok_u("web", hint="Ｉｓａ", shown="Isa")),
    case("web-u-name-mixed-script", web("u", ISA, "Pаypal"), ok_u("web", hint="Pаypal", shown="Pypal"),
         "a Cyrillic а inside a Latin word is dropped"),
    case("web-u-name-newline", web("u", ISA, "Isa\nAdmin"),
         ok_u("web", hint="Isa\nAdmin", shown="Isa Admin")),
    case("web-u-name-url", web("u", ISA, "www.evil.com"),
         ok_u("web", hint="www.evil.com", shown="www evil com"), "never a link on the card"),
    # ---- the scheme form ------------------------------------------------------------------------
    case("scheme-u", scheme("u", ISA), ok_u_plain("scheme")),
    case("scheme-u-name", scheme("u", ISA, "Иса Дагестани"), ok_u("scheme", hint="Иса Дагестани")),
    case("scheme-u-upper-case-host", scheme("u", ISA).replace("khandaq://u/", "KHANDAQ://U/"),
         ok_u_plain("scheme"), "a host compares without case"),
    case("scheme-g", scheme("g", GROUP), ok_g("scheme")),
    # ---- legacy links, still accepted -----------------------------------------------------------
    case("tox", "tox:" + ISA, ok_u_plain("tox"), "the QR code of today's apps"),
    case("tox-lower-case", "tox:" + ISA.lower(), ok_u_plain("tox")),
    case("tox-upper-case-scheme", "TOX:" + ISA, ok_u_plain("tox")),
    case("tox-slashes", "tox://" + ISA, ok_u_plain("tox")),
    case("tox-trailing-slash", "tox://" + ISA + "/", ok_u_plain("tox")),
    case("tox-message-query", "tox:" + ISA + "?message=Hello%20there", ok_u_plain("tox"),
         "the old Tox URI message is ignored"),
    case("tox-group-key", "tox:" + GROUP, ok_g("tox"), "Android reads tox:<64 hex> as a group"),
    case("khandaq-group-opaque", "khandaq:group:" + GROUP, ok_g("khandaq_group"),
         "the QR code of a group dossier"),
    case("khandaq-group-opaque-case", "KHANDAQ:GROUP:" + GROUP.lower(), ok_g("khandaq_group")),
    case("khandaq-group-url", "khandaq://group/" + GROUP, ok_g("khandaq_group")),
    case("khandaq-group-url-slash", "khandaq://group/" + GROUP + "/", ok_g("khandaq_group")),
    case("khandaq-add", "khandaq://add?id=" + ISA, ok_u_plain("khandaq_add"), "iOS since ideas 1"),
    case("khandaq-add-case", "khandaq://ADD?ID=" + ISA.lower(), ok_u_plain("khandaq_add")),
    case("khandaq-add-extra-param", "khandaq://add?from=qr&id=" + ISA, ok_u_plain("khandaq_add")),
    case("tox-bad-checksum", "tox:" + ISA_BAD_SUM, err("damaged", "tox_checksum")),
    case("tox-78-hex", "tox:" + ISA + "00", err("damaged", "id")),
    case("tox-75-hex", "tox:" + ISA[:75], err("damaged", "id"), "cut short"),
    case("tox-empty", "tox:", err("damaged", "id")),
    case("tox-not-hex", "tox:hello", err("damaged", "id")),
    case("tox-percent", "tox:%41" + ISA[1:], err("damaged", "id"), "never percent-decoded"),
    case("khandaq-group-63", "khandaq:group:" + GROUP[:63], err("damaged", "id")),
    case("khandaq-group-url-63", "khandaq://group/" + GROUP[:63], err("damaged", "id")),
    case("khandaq-add-without-id", "khandaq://add", err("damaged", "id")),
    case("khandaq-add-empty-id", "khandaq://add?id=", err("damaged", "id")),
    case("khandaq-share", "khandaq://share", err("not_a_link"),
         "iOS's share-extension hand-over is dispatched before the link router"),
    case("khandaq-qa", "khandaq://qa/net_notice", err("not_a_link"), "DEBUG builds only, before the router"),
    # ---- cut short or edited --------------------------------------------------------------------
    case("cut-fragment-lost", "https://khandaq.org/u", err("damaged", "body"),
         "a messenger dropped everything after #"),
    case("cut-empty-fragment", "https://khandaq.org/u#", err("damaged", "body")),
    case("cut-inside-id", LINK[:60], err("damaged", "body")),
    case("cut-check-missing", LINK[:-7], err("damaged", "body")),
    case("cut-inside-check", LINK[:-3], err("damaged", "body")),
    case("cut-last-check-digit", LINK[:-1], err("damaged", "body"), "a 5-digit check is malformed, not wrong"),
    case("check-seven-digits", LINK + "0", err("damaged", "body")),
    case("cut-after-dot", LINK[:-6], err("damaged", "body")),
    case("cut-inside-name", NAMED[:NAMED.rindex(".") - 4], err("damaged", "body")),
    case("cut-name-and-check", NAMED[:NAMED.rindex(".")], err("damaged", "body"),
         "the name is not a check: the last segment must be 6 upper-case hex"),
    case("edited-id-digit", LINK.replace(ISA, ISA[:10] + ("0" if ISA[10] != "0" else "1") + ISA[11:]),
         err("damaged", "check")),
    case("edited-check", LINK[:-1] + ("0" if LINK[-1] != "0" else "1"), err("damaged", "check")),
    case("edited-name", NAMED.replace(b64("Иса Дагестани"), b64("Иса Дагестанu")),
         err("damaged", "check")),
    case("lower-case-id-in-body", LINK.replace(ISA, ISA.lower()), err("damaged", "check"),
         "the check covers the body as written"),
    case("sealed-bad-tox-checksum", "https://khandaq.org/u#" + sealed("u", "1." + ISA_BAD_SUM),
         err("damaged", "tox_checksum"), "a correct link check does not excuse a wrong Tox ID"),
    case("sealed-lower-case-id", "https://khandaq.org/u#" + sealed("u", "1." + ISA.lower()),
         err("damaged", "id"), "the new form spells the ID in upper case"),
    case("sealed-75-hex-id", "https://khandaq.org/u#" + sealed("u", "1." + ISA[:75]), err("damaged", "id")),
    case("sealed-key-instead-of-id", "https://khandaq.org/u#" + sealed("u", "1." + ISA_KEY),
         err("damaged", "id"), "a person link needs the whole ID, not just the key"),
    case("sealed-extra-field", "https://khandaq.org/u#" + sealed("u", "1." + ISA + ".SXNh.QQ"),
         err("damaged", "segments")),
    case("sealed-name-65-bytes", "https://khandaq.org/u#" + sealed("u", "1." + ISA + "." + b64(CYR_65_BYTES)),
         err("damaged", "name")),
    case("sealed-name-nul", "https://khandaq.org/u#" + sealed("u", "1." + ISA + "." + b64("Isa\x00")),
         err("damaged", "name")),
    case("sealed-name-overlong-utf8", "https://khandaq.org/u#" + sealed("u", "1." + ISA + "." + b64(b"\xc0\xaf")),
         err("damaged", "name")),
    case("sealed-name-cesu-surrogate", "https://khandaq.org/u#" + sealed("u", "1." + ISA + "." + b64(b"\xed\xa0\x80")),
         err("damaged", "name")),
    case("sealed-name-not-canonical-b64", "https://khandaq.org/u#" + sealed("u", "1." + ISA + ".SXN"),
         err("damaged", "name"), "SXM is the only spelling of 'Is'"),
    case("sealed-name-b64-length", "https://khandaq.org/u#" + sealed("u", "1." + ISA + ".SXNhQ"),
         err("damaged", "name")),
    case("sealed-g-name-49-bytes", "https://khandaq.org/g#" + sealed("g", "1." + GROUP + "." + b64(GROUP_49)),
         err("damaged", "name")),
    case("sealed-g-lower-case-key", "https://khandaq.org/g#" + sealed("g", "1." + GROUP.lower()),
         err("damaged", "id")),
    case("sealed-g-tox-id", "https://khandaq.org/g#" + sealed("g", "1." + ISA), err("damaged", "id"),
         "a group link holds a 64-hex key"),
    case("kind-swapped", "https://khandaq.org/g#" + body("u", ISA), err("damaged", "check"),
         "the check covers the kind too"),
    # ---- kinds and versions this client does not know --------------------------------------------
    case("kind-m-reserved", "https://khandaq.org/m#" + sealed("m", "1." + GROUP + ".AQID"),
         err("unsupported_kind"), "reserved for messages: update Khandaq"),
    case("kind-x-unknown", "https://khandaq.org/x#" + sealed("x", "1.ABC"), err("unsupported_kind")),
    case("kind-x-bad-check", "https://khandaq.org/x#1.ABC.000000", err("damaged", "check"),
         "the check rule is the same for every kind, so old clients still tell damaged from new"),
    case("scheme-kind-unknown", "khandaq://x/" + sealed("x", "1.ABC"), err("unsupported_kind")),
    case("version-2", "https://khandaq.org/u#" + v2, err("unsupported_version")),
    case("version-2-new-fields", "https://khandaq.org/u#" + sealed("u", "2." + ISA + ".AAAA.BBBB"),
         err("unsupported_version")),
    case("version-999", "https://khandaq.org/g#" + sealed("g", "999." + GROUP), err("unsupported_version")),
    case("version-0", "https://khandaq.org/u#" + sealed("u", "0." + ISA), err("damaged", "body")),
    case("version-leading-zero", "https://khandaq.org/u#" + sealed("u", "01." + ISA), err("damaged", "body")),
    case("version-4-digits", "https://khandaq.org/u#" + sealed("u", "1000." + ISA), err("damaged", "body")),
    case("version-letter", "https://khandaq.org/u#" + sealed("u", "v1." + ISA), err("damaged", "body")),
    case("check-lower-case", LINK[:-6] + LINK[-6:].lower(), err("damaged", "body"),
         "the check is upper-case hex (this one has letters: AE7226)"),
    # ---- paths of the site and reserved forms ----------------------------------------------------
    case("alias-form", "https://khandaq.org/u/isa", err("unsupported_form"),
         "/<kind>/<alias> is reserved for a registry that does not exist (§12)"),
    case("alias-form-trailing-slash", "https://khandaq.org/u/#" + body("u", ISA), err("unsupported_form")),
    case("path-upper-case-kind", "https://khandaq.org/U#" + body("u", ISA), err("not_a_link")),
    case("path-two-letters", "https://khandaq.org/ru#" + body("u", ISA), err("not_a_link")),
    case("site-root", "https://khandaq.org/", err("not_a_link")),
    case("site-root-no-slash", "https://khandaq.org", err("not_a_link")),
    case("site-page", "https://khandaq.org/changelog", err("not_a_link")),
    case("path-double-slash", "https://khandaq.org//u#" + body("u", ISA), err("not_a_link")),
    case("path-dot-segment", "https://khandaq.org/./u#" + body("u", ISA), err("not_a_link")),
    case("path-percent-kind", "https://khandaq.org/%75#" + body("u", ISA), err("not_a_link")),
    case("encoded-hash", "https://khandaq.org/u%23" + body("u", ISA), err("not_a_link")),
    case("double-encoded-hash", "https://khandaq.org/u%2523" + body("u", ISA), err("not_a_link")),
    case("fragment-percent-00", "https://khandaq.org/u#1.%00" + ISA, err("damaged", "body")),
    case("fragment-percent-dot", LINK.replace(".", "%2E", 3).replace("khandaq%2Eorg", "khandaq.org"),
         err("damaged", "body"), "the body is never percent-decoded"),
    case("fragment-extra-param", LINK + "&utm_source=x", err("damaged", "body")),
    case("fragment-second-hash", LINK + "#x", err("damaged", "body")),
    case("fragment-redirect-attempt", LINK + "&next=https://evil.example", err("damaged", "body")),
    case("scheme-form-query", scheme("u", ISA) + "?x=1", err("damaged", "body")),
    case("scheme-form-fragment", scheme("u", ISA) + "#x", err("damaged", "body")),
    case("scheme-form-no-body", "khandaq://u", err("damaged", "body")),
    case("scheme-form-empty-body", "khandaq://u/", err("damaged", "body")),
    case("scheme-form-extra-path", "khandaq://u/" + body("u", ISA) + "/x", err("damaged", "body")),
    case("scheme-opaque", "khandaq:u/" + body("u", ISA), err("not_a_link")),
    case("scheme-unknown-host", "khandaq://settings", err("not_a_link")),
    # ---- hosts ----------------------------------------------------------------------------------
    case("host-foreign", LINK.replace("khandaq.org", "evil.example"), err("foreign_host")),
    case("host-suffix", LINK.replace("khandaq.org", "khandaq.org.evil.example"), err("foreign_host")),
    case("host-prefix", LINK.replace("khandaq.org", "evilkhandaq.org"), err("foreign_host")),
    case("host-www", LINK.replace("khandaq.org", "www.khandaq.org"), err("foreign_host"),
         "www only redirects to the apex (Cloudflare 301); links never name it"),
    case("host-userinfo-ours", LINK.replace("khandaq.org", "khandaq.org@evil.example"), err("foreign_host")),
    case("host-userinfo-theirs", LINK.replace("khandaq.org", "evil.example@khandaq.org"), err("foreign_host")),
    case("host-port", LINK.replace("khandaq.org", "khandaq.org:443"), err("foreign_host")),
    case("host-trailing-dot", LINK.replace("khandaq.org", "khandaq.org."), err("foreign_host")),
    case("host-ip", LINK.replace("khandaq.org", "178.104.218.106"), err("foreign_host")),
    case("host-backslash", LINK.replace("khandaq.org", "evil.example\\@khandaq.org"), err("foreign_host"),
         "browsers read \\ as /: this goes to evil.example"),
    case("host-punycode", LINK.replace("khandaq.org", "xn--khandaq-9ya.org"), err("foreign_host")),
    case("host-empty", LINK.replace("khandaq.org", ""), err("foreign_host")),
    case("host-cyrillic-o", LINK.replace("khandaq.org", "khandaq.оrg"), err("bad_chars"),
         "an IDN look-alike never gets as far as the host test"),
    case("https-without-slashes", LINK.replace("https://", "https:"), err("not_a_link")),
    # ---- other schemes --------------------------------------------------------------------------
    case("scheme-http", LINK.replace("https://", "http://"), err("foreign_scheme")),
    case("javascript", "javascript:alert(document.cookie)", err("foreign_scheme")),
    case("javascript-mixed-case", "JaVaScRiPt:alert(1)", err("foreign_scheme")),
    case("javascript-leading-space", "   javascript:alert(1)", err("foreign_scheme")),
    case("javascript-tab-inside", "java\tscript:alert(1)", err("bad_chars")),
    case("javascript-comment-trick", "javascript://khandaq.org/u%0Aalert(1)", err("foreign_scheme")),
    case("data-html", "data:text/html,<script>alert(1)</script>", err("foreign_scheme")),
    case("data-base64", "data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==", err("foreign_scheme")),
    case("vbscript", "vbscript:msgbox(1)", err("foreign_scheme")),
    case("file", "file:///etc/passwd", err("foreign_scheme")),
    case("intent", "intent://u/" + body("u", ISA) + "#Intent;scheme=khandaq;end", err("foreign_scheme"),
         "an app never takes an intent: address as a link"),
    case("no-scheme", "khandaq.org/u#" + body("u", ISA), err("not_a_link")),
    case("scheme-relative", "//khandaq.org/u#" + body("u", ISA), err("not_a_link")),
    case("bare-tox-id", ISA, err("not_a_link"), "a bare ID belongs to the New contact field, not here"),
    # ---- characters and length ------------------------------------------------------------------
    case("empty", "", err("empty")),
    case("white-space-only", " \n\t", err("empty")),
    case("nul-at-end", LINK + "\x00", err("bad_chars")),
    case("nul-inside", LINK.replace("/u#", "/u\x00#"), err("bad_chars")),
    case("del-inside", LINK.replace("/u#", "/u\x7f#"), err("bad_chars")),
    case("unicode-in-body", "https://khandaq.org/u#1.Иса", err("bad_chars"), "names travel as base64url"),
    case("nbsp-at-end", LINK + " ", err("bad_chars"), "find_link treats NBSP as a separator"),
    case("zwsp-inside", LINK.replace("/u#", "/u#​"), err("bad_chars")),
    case("space-inside", LINK.replace("/u#", "/u# "), err("bad_chars")),
    case("too-long", LINK.replace("/u#", "/u?" + "a" * 2100 + "#"), err("too_long")),
]

# The longest accepted input: exactly MAX_INPUT_CHARS characters, padded in the ignored query.
_PAD = 2048 - len(LINK) - len("?p=")
PARSE.append(case("max-length", LINK.replace("/u#", "/u?p=" + "a" * _PAD + "#"), ok_u_plain("web"),
                  "2048 characters is still accepted"))
PARSE.append(case("max-length-plus-one", LINK.replace("/u#", "/u?p=" + "a" * (_PAD + 1) + "#"),
                  err("too_long")))

FIND = [
    {"id": "find-sentence", "text": "Добавьте меня в Khandaq: " + LINK, "expect": ok_u_plain("web")},
    {"id": "find-newline", "text": "Isa\n" + NAMED + "\n", "expect": ok_u("web", hint="Иса Дагестани")},
    {"id": "find-parentheses", "text": "(" + LINK + ")", "expect": ok_u_plain("web")},
    {"id": "find-trailing-period", "text": "My link: " + LINK + ".", "expect": ok_u_plain("web")},
    {"id": "find-guillemets", "text": "«" + LINK + "»", "expect": ok_u_plain("web")},
    {"id": "find-nbsp", "text": "Ссылка: " + LINK + " спасибо", "expect": ok_u_plain("web")},
    {"id": "find-damaged-then-valid", "text": LINK[:60] + " " + LINK, "expect": ok_u_plain("web")},
    {"id": "find-two-valid", "text": web("g", GROUP) + " " + LINK, "expect": ok_g("web")},
    {"id": "find-only-damaged", "text": "see " + LINK[:60], "expect": err("damaged", "body")},
    {"id": "find-only-newer", "text": "new: https://khandaq.org/u#" + v2, "expect": err("unsupported_version")},
    {"id": "find-foreign-only", "text": LINK.replace("khandaq.org", "evil.example"), "expect": err("no_link")},
    {"id": "find-empty", "text": "", "expect": err("no_link")},
    {"id": "find-legacy-tox", "text": "my id tox:" + ISA + " thanks", "expect": ok_u_plain("tox")},
    {"id": "find-glued-word", "text": "ссылка:" + LINK, "expect": err("no_link"),
     "note": "a link glued to a word is not dug out"},
    {"id": "find-inside-foreign-url", "text": "https://evil.example/?next=" + LINK, "expect": err("no_link"),
     "note": "a link inside another address is not dug out"},
]

LONG_NAME = "Мухаммад Абдурахман Ибн Халид Аль Валид Дагестани"
LONG_NAME_HINT = "Мухаммад Абдурахман Ибн Халид Аль"          # 62 bytes: the next word does not fit
LONG_WORD = "Абвгдежзийклмнопрстуфхцчшщыэюяабв"            # 33 letters = 66 bytes


def built(cid: str, kind: str, ident: str, name, hint, note: str = "") -> dict:
    key = ident.upper()
    return {"id": cid, "kind": kind, "ident": ident, "name": name, "note": note, "expect": {
        "web": web(kind, key, hint), "scheme": scheme(kind, key, hint),
        "play_store": play(kind, key), "android_intent": intent(kind, key, hint)}}


BUILD = [
    built("build-u", "u", ISA, None, None),
    built("build-u-name", "u", ISA, "Иса Дагестани", "Иса Дагестани"),
    built("build-u-long-name", "u", ISA, LONG_NAME, LONG_NAME_HINT, "whole words up to 64 bytes"),
    built("build-u-long-word", "u", ISA, LONG_WORD, None, "a first word over 64 bytes: no hint at all"),
    built("build-u-legacy-name", "u", ISA, "Иса_🌙", "Иса", "the name as others see it (NAMES §5)"),
    built("build-u-name-digits", "u", ISA, "Иса 123", "Иса 123", "digits are part of a name (NAMES v2)"),
    built("build-u-name-hyphen", "u", ISA, "Анна\u2010Мария", "Анна-Мария"),
    built("build-u-name-cleans-to-nothing", "u", ISA, "12345", None),
    built("build-u-lower-case-id", "u", ISA.lower(), None, None),
    built("build-g", "g", GROUP, None, None),
    built("build-g-name", "g", GROUP, "Семья", "Семья"),
    built("build-g-long-name", "g", GROUP, "abcdefghij" * 6, "abcdefghij" * 4 + "abcdefgh",
          "group names are cut at 48 bytes"),
    {"id": "build-u-bad-checksum", "kind": "u", "ident": ISA_BAD_SUM, "name": None, "note": "",
     "expect": {"error": "bad Tox ID checksum"}},
    {"id": "build-u-group-key", "kind": "u", "ident": GROUP, "name": None, "note": "",
     "expect": {"error": "bad id"}},
]


def st(app: str, relation: str = "none", self_key: str = SELF[:64]) -> dict:
    return {"app": app, "self_public_key": self_key, "relation": relation}


def card(kind: str, state: str, actions: list, name_from: str) -> dict:
    return {"do": "show_card", "card": kind, "state": state, "actions": actions, "name_from": name_from}


ROUTE = [
    {"id": "route-new-person", "link": NAMED, "state": st("ready"),
     "expect": card("contact", "not_contact", ["add_contact"], "link")},
    {"id": "route-friend", "link": LINK, "state": st("ready", "friend"),
     "expect": card("contact", "contact", ["open_chat"], "local")},
    {"id": "route-request-sent", "link": LINK, "state": st("ready", "request_sent"),
     "expect": card("contact", "request_sent", ["open_chat"], "local")},
    {"id": "route-request-received", "link": LINK, "state": st("ready", "request_received"),
     "expect": card("contact", "request_received", ["accept_request"], "link")},
    {"id": "route-blocked", "link": LINK, "state": st("ready", "blocked"),
     "expect": card("contact", "blocked", ["unblock"], "link")},
    {"id": "route-self", "link": LINK, "state": st("ready", self_key=ISA_KEY),
     "expect": card("contact", "self", [], "own")},
    {"id": "route-self-old-nospam", "link": web("u", ISA_NEW_NOSPAM), "state": st("ready", self_key=ISA_KEY),
     "expect": card("contact", "self", [], "own"), "note": "own key with any nospam is own"},
    {"id": "route-self-lower-case-key", "link": LINK, "state": st("ready", self_key=ISA_KEY.lower()),
     "expect": card("contact", "self", [], "own")},
    {"id": "route-self-over-relation", "link": LINK, "state": st("ready", "friend", ISA_KEY),
     "expect": card("contact", "self", [], "own")},
    {"id": "route-legacy-tox", "link": "tox:" + ISA, "state": st("ready"),
     "expect": card("contact", "not_contact", ["add_contact"], "link")},
    {"id": "route-group-new", "link": web("g", GROUP, "Семья"), "state": st("ready"),
     "expect": card("group", "not_member", ["join_group"], "link")},
    {"id": "route-group-member", "link": web("g", GROUP), "state": st("ready", "member"),
     "expect": card("group", "member", ["open_group"], "local")},
    {"id": "route-group-legacy", "link": "khandaq:group:" + GROUP, "state": st("ready"),
     "expect": card("group", "not_member", ["join_group"], "link")},
    {"id": "route-no-profile", "link": NAMED, "state": st("no_profile"),
     "expect": {"do": "store_pending", "pending": NAMED}},
    {"id": "route-locked", "link": scheme("u", ISA, "Иса Дагестани"), "state": st("locked"),
     "expect": {"do": "store_pending", "pending": NAMED}, "note": "stored in the canonical web form"},
    {"id": "route-locked-legacy", "link": "tox:" + ISA.lower(), "state": st("locked"),
     "expect": {"do": "store_pending", "pending": LINK}},
    {"id": "route-locked-damaged", "link": " " + LINK[:60] + " ", "state": st("locked"),
     "expect": {"do": "store_pending", "pending": LINK[:60]}, "note": "said once the profile is open"},
    {"id": "route-locked-newer", "link": "https://khandaq.org/u#" + v2, "state": st("no_profile"),
     "expect": {"do": "store_pending", "pending": "https://khandaq.org/u#" + v2}},
    {"id": "route-locked-foreign", "link": LINK.replace("khandaq.org", "evil.example"), "state": st("locked"),
     "expect": {"do": "ignore"}},
    {"id": "route-locked-javascript", "link": "javascript:alert(1)", "state": st("locked"),
     "expect": {"do": "ignore"}},
    {"id": "route-damaged", "link": LINK[:60], "state": st("ready"),
     "expect": {"do": "show_error", "message": "damaged", "code": "damaged"}},
    {"id": "route-newer", "link": "https://khandaq.org/u#" + v2, "state": st("ready"),
     "expect": {"do": "show_error", "message": "update", "code": "unsupported_version"}},
    {"id": "route-alias", "link": "https://khandaq.org/u/isa", "state": st("ready"),
     "expect": {"do": "show_error", "message": "update", "code": "unsupported_form"}},
    {"id": "route-foreign", "link": LINK.replace("khandaq.org", "evil.example"), "state": st("ready"),
     "expect": {"do": "show_error", "message": "not_khandaq", "code": "foreign_host"}},
    {"id": "route-empty", "link": "  ", "state": st("ready"), "expect": {"do": "ignore"}},
]

PENDING = [
    {"id": "pending-now", "stored_at": 1_764_547_200, "now": 1_764_547_200, "expect": "deliver"},
    {"id": "pending-one-day", "stored_at": 1_764_547_200, "now": 1_764_547_200 + 86_400, "expect": "deliver"},
    {"id": "pending-last-second", "stored_at": 1_764_547_200, "now": 1_764_547_200 + TTL - 1, "expect": "deliver"},
    {"id": "pending-ttl", "stored_at": 1_764_547_200, "now": 1_764_547_200 + TTL, "expect": "expire"},
    {"id": "pending-clock-went-back", "stored_at": 1_764_547_200, "now": 1_764_547_199, "expect": "expire"},
]


def document() -> dict:
    return {
        "contract_version": 1,
        "constants": {
            "host": "khandaq.org", "app_scheme": "khandaq", "legacy_scheme": "tox",
            "android_package": "com.khandaq.messenger", "ios_app_id": "DQRPWB97AB.org.khandaq.messenger",
            "max_input_chars": 2048, "check_hex_chars": 6, "pending_ttl_seconds": TTL,
            "kinds": {"u": {"max_version": 1, "id_hex": 76, "name_max_bytes": 64},
                      "g": {"max_version": 1, "id_hex": 64, "name_max_bytes": 48}},
            "reserved_kinds": ["c", "m", "s"],
        },
        "identities": {"isa_tox_id": ISA, "isa_tox_id_other_nospam": ISA_NEW_NOSPAM, "self_tox_id": SELF,
                       "group_key": GROUP, "isa_tox_id_bad_checksum": ISA_BAD_SUM},
        "how_to_read": {
            "parse_cases": "parse_link(input) must equal expect field by field",
            "find_cases": "find_link(text) must equal expect",
            "build_cases": "build_link(kind, ident, name) for web and scheme, play_store_url(kind, ident), "
                           "android_intent_url(kind, ident, name); expect.error = the builder refuses",
            "route_cases": "route(link, state) must equal expect exactly",
            "pending_cases": "pending_decision(stored_at, now)",
            "display_name": "sanitize_incoming_name(name_hint) for u, sanitize_display_text(name_hint) "
                            "for g (docs/NAMES.md); '' = show the key label",
            "messages": "the text each error message key shows, ru and en",
        },
        "messages": {
            "damaged": {"ru": "Ссылка повреждена или обрезана. Попросите прислать её ещё раз.",
                        "en": "The link is damaged or cut short. Ask for it to be sent again."},
            "update": {"ru": "Эта ссылка для более новой версии Khandaq. Обновите приложение.",
                       "en": "This link needs a newer version of Khandaq. Update the app."},
            "not_khandaq": {"ru": "Это не ссылка Khandaq.", "en": "This is not a Khandaq link."},
        },
        "parse_cases": PARSE,
        "find_cases": FIND,
        "build_cases": BUILD,
        "route_cases": ROUTE,
        "pending_cases": PENDING,
    }


def main(argv) -> int:
    out = Path(argv[0]) if argv else Path(__file__).resolve().parent / "link_vectors.json"
    doc = document()
    ids = [c["id"] for k in ("parse_cases", "find_cases", "build_cases", "route_cases", "pending_cases")
           for c in doc[k]]
    if len(ids) != len(set(ids)):
        print("duplicate case ids", file=sys.stderr)
        return 1
    text = json.dumps(doc, ensure_ascii=False, indent=1) + "\n"
    with tempfile.TemporaryDirectory() as tmp:
        probe = Path(tmp) / "link_vectors.json"
        probe.write_text(text, encoding="utf-8")
        if ref.check(probe) != 0:
            print("the reference disagrees: not written", file=sys.stderr)
            return 1
    out.write_text(text, encoding="utf-8")
    print(f"{len(ids)} vectors -> {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
