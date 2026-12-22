#!/usr/bin/env python3
"""The wake request must not carry the targeting token in its URL. On either client.

KHANDAQ (re-audit 2026-08-22, K-03). The FCM registration token is a targeting secret — hold it and
you can push to that device — and it used to travel in the request URI beside the HMAC and the
timestamp. nginx redacts that query string, and redaction of our own log is not the same as the
value never being there: a URL also reaches crash reporters, intermediary proxies, client-side
diagnostics, and anything that logs before our redaction applies.

Both clients now POST a JSON body to /wake for our own relay. This gate exists because that is the
kind of change that gets quietly reverted — a merge conflict resolved the easy way, a "simplify the
push call" refactor — and the revert is invisible: notifications keep working perfectly while the
credential goes back into the URI.

What is checked, on the real sources rather than on a description of them:

  * Android emits through KhandaqPush.buildWakeRequest, and does not build a URL to POST to.
  * iOS emits through khandaqBuildWakeRequest, likewise.
  * Both put token, sender and cap in the body of a request to /wake.
  * A route address (task 18 R1) goes the same way, its route id in the body ("r") where the token
    was. On Android the builder reads the push URL with WakeAddress (NOT-03, docs/WAKE.md A7), and
    the kind of the address it reads picks the body's key; WakeAddress reads a route address of our
    relay, its id from r.
  * The signature pre-image is still id + "\\n" + from + "\\n" + ts on both, because a client that
    changes shape AND signature looks to the relay like a client with the wrong secret.
  * nginx still redacts the legacy endpoint's query string, since old clients still use it.

Comments are stripped before searching: a previous gate in this repository passed because it matched
the explanatory comment above the code it was supposed to be checking.

    python3 scripts/check-push-emission-shape.py
    python3 scripts/check-push-emission-shape.py --self-test   # every rule must catch the mutant made for it
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

ANDROID_EMIT = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/HelperFriend.java"
ANDROID_PUSH = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/java/org/khandaq/messenger/KhandaqPush.java"
ANDROID_ADDRESS = ROOT / "khandaq-android-trifa/android-refimpl-app/app/src/main/java/org/khandaq/messenger/WakeAddress.java"
IOS_EMIT = ROOT / "khandaq-ios/local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerChatsImpl.m"
NGINX_PUSH = ROOT / "infra/push/nginx-push.conf"
SOURCES = (ANDROID_EMIT, ANDROID_PUSH, ANDROID_ADDRESS, IOS_EMIT, NGINX_PUSH)


def strip_comments(text: str) -> str:
    """Remove // and /* */ comments. String literals are left alone — that is what we search."""
    out, i, n = [], 0, len(text)
    while i < n:
        if text.startswith("//", i):
            j = text.find("\n", i)
            i = n if j < 0 else j
        elif text.startswith("/*", i):
            j = text.find("*/", i + 2)
            i = n if j < 0 else j + 2
        elif text[i] in "\"'":
            q = text[i]
            j = i + 1
            while j < n and text[j] != q:
                j += 2 if text[j] == "\\" else 1
            out.append(text[i:j + 1])
            i = j + 1
        else:
            out.append(text[i])
            i += 1
    return "".join(out)


def android_route_in_body(push: str, address: str) -> bool:
    """KHANDAQ (task 18 R1; NOT-03, docs/WAKE.md A7): on the comment-stripped KhandaqPush and WakeAddress, whether
    the builder that makes the WakeRequest reads the push URL with WakeAddress, lets the kind of what it read pick
    "r" or "token" as the body's key, and whether WakeAddress reads a route address of our relay with its id from r.
    Until NOT-03 the builder tested the URL itself (isOwnRelayRouteUrl, which nothing calls now)."""
    made = push.find("new WakeRequest(")
    start = push.rfind("buildWakeRequest(", 0, made) if made >= 0 else -1
    if start < 0:
        return False
    builder = push[start:made]
    read = re.search(r"\b(\w+)\s*=\s*WakeAddress\.of\(\s*pushUrl\s*\)", builder)
    kind = read and re.search(r"\bboolean\s+(\w+)\s*=\s*" + re.escape(read.group(1)) + r"\.isRoute\(\)\s*;", builder)
    key = kind and re.search(r"\b" + re.escape(kind.group(1)) + r'\s*\?\s*"\{\\"r\\":"\s*:\s*"\{\\"token\\":"', builder)
    route_read = (re.search(r'\bROUTE_PREFIX\s*=\s*KhandaqPush\.RELAY_BASE\s*\+\s*"/wake\?"', address)
                  and re.search(r"\bif\s*\(\s*\w+\.startsWith\(\s*ROUTE_PREFIX\s*\)\s*\)\s*\{\s*kind\s*=\s*KIND_ROUTE\s*;",
                                address)
                  and re.search(r'\bpairs\.get\(\s*"r"\s*\)', address))
    return bool(key and route_read)


def problems_in(sources: dict[Path, str | None]) -> list[str]:
    """Every rule over the raw texts of SOURCES (None for a file that is not there)."""
    problems: list[str] = []

    def require(cond: bool, msg: str) -> None:
        if not cond:
            problems.append(msg)

    def raw(path: Path) -> str:
        text = sources.get(path)
        if text is None:
            problems.append(f"{path.relative_to(ROOT)} отсутствует — гейт не может ничего проверить")
            return ""
        return text

    raw_emit, raw_push, raw_address, raw_ios, raw_nginx = (raw(path) for path in SOURCES)
    android_emit = strip_comments(raw_emit)
    android_push = strip_comments(raw_push)
    android_address = strip_comments(raw_address)
    ios_emit = strip_comments(raw_ios)
    nginx = strip_comments(raw_nginx)

    # --- Android -----------------------------------------------------------------
    require("KhandaqPush.buildWakeRequest(" in android_emit,
            "Android: HelperFriend больше не вызывает KhandaqPush.buildWakeRequest — эмиссия "
            "вернулась к URL с токеном")
    # The old shape built a URL from the push token and posted to it. The new one targets
    # wake.url, which is the bare /wake endpoint. Matched without a leading dot on purpose: OkHttp
    # builder chains put the dot at the end of the PREVIOUS line, so requiring ".url(" here would
    # fail on correct code — the kind of false negative that gets a gate deleted rather than fixed.
    require(re.search(r"\burl\(\s*wake\.url\s*\)", android_emit) is not None,
            "Android: запрос строится не по wake.url — вероятно, вернулся прямой POST по push-URL")
    require('"/wake"' in android_push,
            "Android: KhandaqPush больше не знает про POST /wake")
    # Checked on the RAW text: the Java source escapes its quotes, and strip_comments preserves
    # string literals but the escaping makes the stripped form awkward to match against.
    for field in ("token", "sender", "cap"):
        require(f'\\"{field}\\"' in raw_push,
                f"Android: в теле запроса нет поля {field}")
    # KHANDAQ (task 18 R1): a route address goes the same way, its route id in the body where the token was.
    require('\\"r\\"' in raw_push and android_route_in_body(android_push, android_address),
            "Android: a route address is not woken with the route id in the body")
    # On the stripped text: the raw one also has this pre-image in two comments of KhandaqPush, which held the rule
    # whatever the code signed.
    require('id + "\\n" + from + "\\n" + ts' in android_push
            or 'id + "\\n" + from + "\\n" + ts' in android_push.replace("\\\\n", "\\n"),
            "Android: прообраз HMAC изменился — реле сочтёт клиента носителем чужого секрета")

    # --- iOS ---------------------------------------------------------------------
    require("khandaqBuildWakeRequest(" in ios_emit,
            "iOS: эмиссия больше не идёт через khandaqBuildWakeRequest")
    # One occurrence only, and it must be inside the builder's legacy branch — that is the path for
    # relays we do not own, which still speak the old shape. A second one means the emission loop has
    # gone back to building its own request from the push URL.
    require(ios_emit.count("[[NSMutableURLRequest alloc] initWithURL:") <= 2,
            "iOS: запрос снова строится напрямую по push-URL в точке отправки")
    require("khandaqBuildWakeRequest(strong_pushToken)" in ios_emit,
            "iOS: цикл отправки больше не берёт запрос у khandaqBuildWakeRequest")
    require('@"https://push.khandaq.org/wake"' in raw_ios,
            "iOS: эндпоинт /wake пропал")
    for field in ("token", "sender", "cap"):
        require(f'body[@"{field}"]' in raw_ios, f"iOS: в теле запроса нет поля {field}")
    # KHANDAQ (task 18 R1): a route address goes the same way, its route id in the body where the token was, and the
    # send loop takes it.
    require('body[@"r"]' in raw_ios and "routeIdInPushURL:pushToken" in ios_emit
            and "isRouteAddress" in ios_emit,
            "iOS: a route address is not woken with the route id in the body")
    require('@"%@\\n%@\\n%@"' in raw_ios,
            "iOS: прообраз HMAC изменился — он должен остаться id\\nfrom\\nts")
    require("X-Khandaq-Ts" in raw_ios and "Authorization" in raw_ios,
            "iOS: аутентификация больше не передаётся заголовками")

    # --- the legacy endpoint is still protected ----------------------------------
    # Old clients keep using it until PUSH_LEGACY_GET retires it, so the redaction has to stay.
    require(re.search(r"toxfcm", nginx) is not None,
            "nginx: блок для legacy-эндпоинта пропал")
    require("$loggable_uri" in nginx or "set $loggable" in nginx or "access_log off" in nginx
            or re.search(r"log_format\s+push_redacted", nginx) is not None,
            "nginx: редакция query-строки на legacy-эндпоинте пропала, а клиенты в поле им ещё пользуются")
    return problems


def read_sources() -> dict[Path, str | None]:
    return {path: path.read_text(encoding="utf-8", errors="replace") if path.is_file() else None for path in SOURCES}


# (what the mutant is, the file, a text of the file, what it becomes). Each must make the gate fail.
MUTANTS = (
    ("Android: a route's id goes in the body as a token", ANDROID_PUSH,
     'route ? "{\\"r\\":" : "{\\"token\\":"', '"{\\"token\\":"'),
    ("Android: the two kinds' keys swapped", ANDROID_PUSH,
     'route ? "{\\"r\\":" : "{\\"token\\":"', 'route ? "{\\"token\\":" : "{\\"r\\":"'),
    ("Android: the address's kind no longer picks the key", ANDROID_PUSH,
     "final boolean route = address.isRoute();", "final boolean route = false;"),
    ("Android: the kind picked in a comment only", ANDROID_PUSH,
     "final boolean route = address.isRoute();", "final boolean route = false; // address.isRoute();"),
    ("Android: a route address refused as a relay of others", ANDROID_ADDRESS,
     "        else if (text.startsWith(ROUTE_PREFIX))\n        {\n            kind = KIND_ROUTE;\n        }\n", ""),
    ("Android: the route branch never taken", ANDROID_ADDRESS,
     "else if (text.startsWith(ROUTE_PREFIX))", "else if (text.startsWith(ROUTE_PREFIX) && false)"),
    ("Android: the route id read from another name", ANDROID_ADDRESS, 'id = pairs.get("r");', 'id = pairs.get("route");'),
    ("Android: a route address on another path", ANDROID_ADDRESS,
     'ROUTE_PREFIX = KhandaqPush.RELAY_BASE + "/wake?"', 'ROUTE_PREFIX = KhandaqPush.RELAY_BASE + "/toxfcm/wake?"'),
    ("Android: the capability left out of the body", ANDROID_PUSH, 'body.append(",\\"cap\\":")',
     'body.append(",\\"capability\\":")'),
    ("Android: the pre-image signed in another order", ANDROID_PUSH,
     'hmacSha256Hex(secret, id + "\\n" + from + "\\n" + ts)', 'hmacSha256Hex(secret, from + "\\n" + id + "\\n" + ts)'),
    ("Android: the wake posted to the push URL", ANDROID_EMIT, "url(wake.url)", "url(pushurl_for_friend)"),
    ("iOS: a route's id goes in the body as a token", IOS_EMIT, 'body[@"r"] = routeId;', 'body[@"token"] = routeId;'),
)


def self_test() -> int:
    sources = read_sources()
    as_they_are = problems_in(sources)
    if as_they_are:
        print("FAIL: check-push-emission-shape.py self-test: the sources as they are do not pass:", file=sys.stderr)
        for problem in as_they_are:
            print(f"  - {problem}", file=sys.stderr)
        return 1
    survived = []
    for name, path, old, new in MUTANTS:
        text = sources.get(path)
        if text is None or old not in text:
            survived.append(f"{name}: `{old}` is not in {path.relative_to(ROOT)} (the self-test has drifted)")
            continue
        mutated = dict(sources)
        mutated[path] = text.replace(old, new, 1)
        if not problems_in(mutated):
            survived.append(f"{name}: not caught")
    if survived:
        print("FAIL: check-push-emission-shape.py self-test:", file=sys.stderr)
        for line in survived:
            print(f"  - {line}", file=sys.stderr)
        return 1
    print(f"ok: check-push-emission-shape.py self-test, {len(MUTANTS)} mutants caught")
    return 0


def main() -> int:
    if sys.argv[1:] == ["--self-test"]:
        return self_test()
    if sys.argv[1:]:
        print("usage: check-push-emission-shape.py [--self-test]", file=sys.stderr)
        return 2
    problems = problems_in(read_sources())
    if problems:
        for p in problems:
            print(f"::error::{p}", file=sys.stderr)
        return 1
    print("ок: обе реализации шлют wake телом запроса, прообраз подписи не изменился, "
          "legacy-эндпоинт по-прежнему редактируется в логах")
    return 0


if __name__ == "__main__":
    sys.exit(main())
