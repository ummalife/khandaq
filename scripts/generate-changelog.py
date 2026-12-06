#!/usr/bin/env python3
"""Generate web/changelog.json and its translations from git history and changelog/releases/*.json.

Every release file carries its English text and, beside it, a "ru" object with the same fields in
Russian (changelog/README.md). The generator refuses to write anything while any release or change
lacks its Russian text, so a release cannot reach the site in English only:

    python3 scripts/generate-changelog.py           # writes web/changelog.json and web/ru/changelog.json
    python3 scripts/generate-changelog.py --check   # the same refusal, and nothing is written
"""

from __future__ import annotations

import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RELEASES_DIR = ROOT / "changelog" / "releases"
OUT = ROOT / "web" / "changelog.json"

# KHANDAQ (task 21, 06.12.2026): the languages the release notes are written in besides English, and
# where each one's changelog goes. The page of a language fetches its own file: English visitors
# keep the English-only web/changelog.json, which is not made any larger by the translations.
TRANSLATED = {"ru": ROOT / "web" / "ru" / "changelog.json"}
# The text fields of a release and of a change. A field that is null in English has nothing to
# translate; every other one MUST have its translation in each language of TRANSLATED.
RELEASE_TEXT = ("title", "summary")
CHANGE_TEXT = ("title", "description")

REPO = "ummalife/khandaq"
GITHUB_BASE = f"https://github.com/{REPO}/commit"

SEVERITIES = ("critical", "important", "medium", "low")
SUBJECT_RE = re.compile(
    r"^\[(critical|important|medium|low)\]\s*(.+)$",
    re.IGNORECASE,
)
BODY_SEVERITY_RE = re.compile(
    r"^severity:\s*(critical|important|medium|low)\s*$",
    re.IGNORECASE | re.MULTILINE,
)


def run_git(*args: str) -> str:
    return subprocess.check_output(
        ["git", "-C", str(ROOT), *args],
        text=True,
        stderr=subprocess.DEVNULL,
    )


def parse_commit_entry(sha: str, date_iso: str, subject: str, body: str) -> dict | None:
    severity = None
    title = subject.strip()

    m = SUBJECT_RE.match(subject.strip())
    if m:
        severity = m.group(1).lower()
        title = m.group(2).strip()
    else:
        bm = BODY_SEVERITY_RE.search(body or "")
        if bm:
            severity = bm.group(1).lower()

    if not severity:
        return None

    date = date_iso[:10]
    return {
        "severity": severity,
        "title": title,
        "description": (body or "").strip() or None,
        "date": date,
        "commits": [
            {
                "hash": sha[:7],
                "full": sha,
                "url": f"{GITHUB_BASE}/{sha}",
            }
        ],
    }


def load_git_commits(limit: int = 500) -> list[dict]:
    raw = run_git(
        "log",
        f"-{limit}",
        "--format=%H%x1f%aI%x1f%s%x1f%b%x1e",
    )
    entries: list[dict] = []
    for record in raw.split("\x1e"):
        record = record.strip()
        if not record:
            continue
        parts = record.split("\x1f", 3)
        if len(parts) < 3:
            continue
        sha, date_iso, subject = parts[0], parts[1], parts[2]
        body = parts[3] if len(parts) > 3 else ""
        item = parse_commit_entry(sha, date_iso, subject, body)
        if item:
            entries.append(item)
    return entries


def group_by_date(commits: list[dict]) -> list[dict]:
    by_date: dict[str, list[dict]] = {}
    for c in commits:
        by_date.setdefault(c["date"], []).append(c)

    days = []
    for date in sorted(by_date.keys(), reverse=True):
        changes = sorted(
            by_date[date],
            key=lambda x: SEVERITIES.index(x["severity"]),
        )
        for ch in changes:
            ch.pop("date", None)
        days.append({"date": date, "changes": changes})
    return days


def load_releases() -> list[dict]:
    releases = []
    if not RELEASES_DIR.is_dir():
        return releases

    for path in sorted(RELEASES_DIR.glob("*.json"), reverse=True):
        data = json.loads(path.read_text(encoding="utf-8"))
        commits = []
        for h in data.get("commits", []):
            full = h if len(h) == 40 else h
            try:
                short = run_git("rev-parse", "--short", full).strip()
                full_sha = run_git("rev-parse", full).strip()
            except subprocess.CalledProcessError:
                short = h[:7]
                full_sha = h
            commits.append(
                {
                    "hash": short,
                    "full": full_sha,
                    "url": f"{GITHUB_BASE}/{full_sha}",
                }
            )

        changes = []
        for ch in data.get("changes", []):
            sev = ch.get("severity", "medium").lower()
            if sev not in SEVERITIES:
                sev = "medium"
            change = {
                "severity": sev,
                "title": ch["title"],
                "description": ch.get("description"),
                "platforms": ch.get("platforms", []),
            }
            change.update(translations_of(ch, CHANGE_TEXT))
            changes.append(change)
        changes.sort(key=lambda x: SEVERITIES.index(x["severity"]))

        release = {
            "version": data.get("version"),
            "date": data.get("date"),
            "title": data.get("title", ""),
            "summary": data.get("summary"),
            "commits": commits,
            "changes": changes,
        }
        release.update(translations_of(data, RELEASE_TEXT))
        releases.append(release)

    releases.sort(key=lambda r: r.get("date", ""), reverse=True)
    return releases


def translations_of(item: dict, fields: tuple[str, ...]) -> dict:
    """The translated fields of a release or a change, as {language: {field: text}}."""
    found = {}
    for lang in TRANSLATED:
        given = item.get(lang)
        if isinstance(given, dict):
            found[lang] = {field: given[field] for field in fields
                           if isinstance(given.get(field), str) and given[field].strip()}
    return found


def missing_translations(releases_dir: Path | None = None) -> list[str]:
    """Every text field of every release file that has English and lacks a language of TRANSLATED."""
    releases_dir = RELEASES_DIR if releases_dir is None else releases_dir
    problems: list[str] = []
    if not releases_dir.is_dir():
        return problems
    for path in sorted(releases_dir.glob("*.json")):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except ValueError as exc:
            problems.append(f"{path.name}: not valid JSON ({exc})")
            continue
        items = [("release", data, RELEASE_TEXT)]
        items += [(f"change {i + 1}", ch, CHANGE_TEXT) for i, ch in enumerate(data.get("changes") or [])]
        for where, item, fields in items:
            for lang in TRANSLATED:
                given = item.get(lang) if isinstance(item.get(lang), dict) else {}
                for field in fields:
                    english = item.get(field)
                    if not isinstance(english, str) or not english.strip():
                        continue
                    text = given.get(field)
                    if not isinstance(text, str) or not text.strip():
                        problems.append(f"{path.name}: {where}: no \"{lang}\".\"{field}\"")
    return problems


def localized(payload: dict, lang: str) -> dict:
    """The changelog in one language: each text field in that language where the release notes have
    it, in English where they do not, and those English fields named in "untranslated" so that the
    page marks them lang="en". The commit-tagged days are written in English only."""

    def one(item: dict, fields: tuple[str, ...]) -> dict:
        out = {k: v for k, v in item.items() if k not in TRANSLATED}
        given = item.get(lang) or {}
        english = []
        for field in fields:
            if field in given:
                out[field] = given[field]
            elif isinstance(item.get(field), str) and item[field].strip():
                english.append(field)
        if english:
            out["untranslated"] = english
        return out

    releases = []
    for release in payload["releases"]:
        item = one(release, RELEASE_TEXT)
        item["changes"] = [one(ch, CHANGE_TEXT) for ch in release["changes"]]
        releases.append(item)
    days = []
    for day in payload["days"]:
        days.append({**day, "changes": [one(ch, CHANGE_TEXT) for ch in day["changes"]]})
    return {**{k: v for k, v in payload.items() if k not in ("releases", "days")},
            "lang": lang, "releases": releases, "days": days}


def english_only(payload: dict) -> dict:
    """web/changelog.json as it always was: the English text and nothing else."""

    def strip(item: dict) -> dict:
        return {k: v for k, v in item.items() if k not in TRANSLATED}

    releases = [{**strip(r), "changes": [strip(ch) for ch in r["changes"]]} for r in payload["releases"]]
    return {**payload, "releases": releases}


def write_keeping_stamp(out: Path, payload: dict) -> None:
    """Write the payload, keeping the old generated_at when nothing else moved.

    KHANDAQ (re-audit 2026-08-22): deploy-site.sh runs this on every deploy, and a fresh generated_at
    made the file differ every single time, so the working tree was dirty after every deploy, the
    stamped manifest reported gitTreeClean=false, and "the published bytes are not in any commit"
    stopped meaning anything because it was always true. A timestamp that only moves when the content
    moves restores the signal."""
    previous = None
    if out.is_file():
        try:
            previous = json.loads(out.read_text(encoding="utf-8"))
        except ValueError:
            previous = None
    if previous is not None:
        old_stamp = previous.pop("generated_at", None)
        if previous == {k: v for k, v in payload.items() if k != "generated_at"} and old_stamp:
            payload = {**payload, "generated_at": old_stamp}
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main(argv: list[str] | None = None) -> int:
    check = "--check" in (sys.argv[1:] if argv is None else argv)

    # KHANDAQ (task 21, 06.12.2026): a release whose Russian text is missing stops here, before
    # anything is written, in the deploy (deploy-site.sh runs this first), in CI and in design/check.sh.
    problems = missing_translations()
    if problems:
        print(f"ERROR: {len(problems)} text field(s) of changelog/releases have no translation. Add a "
              f"\"ru\" object with the same fields in Russian beside the English (changelog/README.md):",
              file=sys.stderr)
        for line in problems:
            print(f"  {line}", file=sys.stderr)
        return 1
    if check:
        print("changelog/releases: every release and change has its Russian text")
        return 0

    try:
        run_git("rev-parse", "HEAD")
    except subprocess.CalledProcessError:
        print("Not a git repository", file=sys.stderr)
        return 1

    releases = load_releases()
    tagged = load_git_commits()
    days = group_by_date(tagged)

    payload = {
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "repo": REPO,
        "github_url": f"https://github.com/{REPO}",
        "severities": [
            {
                "id": "critical",
                "label": "Critical",
                "description": "Vulnerability, crash, data leak, RCE",
            },
            {
                "id": "important",
                "label": "Important",
                "description": "Serious bug or weakness without immediate exploitation",
            },
            {
                "id": "medium",
                "label": "Medium",
                "description": "Stability, UX, hardening",
            },
            {
                "id": "low",
                "label": "Low",
                "description": "Minor fixes, documentation, cosmetic changes",
            },
        ],
        "releases": releases,
        "days": days,
    }

    write_keeping_stamp(OUT, english_only(payload))
    for lang, out in TRANSLATED.items():
        write_keeping_stamp(out, localized(payload, lang))
    print(f"Wrote {OUT} and {', '.join(str(p) for p in TRANSLATED.values())} "
          f"({len(releases)} releases, {len(tagged)} tagged commits, {len(days)} days)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
