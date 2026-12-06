# Khandaq Changelog

Change history for https://khandaq.org/changelog — generated from git and release notes.

## Tagging commits

In the commit **subject** (first line):

```
[critical] Fix unlock crash after password on Android
[important] Add strict push URL whitelist
[medium] Limit desktop markdown parsing to 16k
[low] Update deploy script comments
```

Alternative in the commit **body**:

```
severity: critical
```

Allowed levels: `critical`, `important`, `medium`, `low`.

Commits **without a tag** are excluded from the daily log (see full history on GitHub).

## Release notes (major changes)

For security audits, version releases — file `changelog/releases/YYYY-MM-DD-vX.Y.Z.json`:

```json
{
  "version": "0.2.5",
  "date": "2026-06-10",
  "title": "Security audit remediation",
  "summary": "Short overview of the release.",
  "ru": {
    "title": "Исправления по итогам аудита безопасности",
    "summary": "Коротко о выпуске."
  },
  "commits": ["48cf534", "d3b7c7d"],
  "changes": [
    {
      "severity": "critical",
      "title": "Short title",
      "description": "What was wrong and what was fixed.",
      "ru": {
        "title": "Короткий заголовок",
        "description": "Что было не так и что исправлено."
      },
      "platforms": ["android", "ios"]
    }
  ]
}
```

### The Russian text is required

Every release and every change carries a `ru` object with the same text fields in Russian: `title`
and `summary` for the release, `title` and `description` for a change. A field that is `null` in
English has nothing to translate and is left out of `ru`. Write it as a Russian product team would,
not word for word: keep version and build numbers, issue references (#625), product and platform
names, code identifiers and file names as they are; use «ёлочки», the app's own Russian labels when
quoting the interface (values-ru, ru.ts, ru.lproj), a decimal comma and КБ/МБ/ГБ; no long dashes, no
one-character ellipsis.

`scripts/generate-changelog.py` refuses to write anything while a field lacks its Russian text and
lists each missing one; `--check` does the same without writing (design/check.sh, CI). It writes
`web/changelog.json` (English only, as before) and `web/ru/changelog.json` (the Russian text, which
the Russian pages read). Should a field ever be left in English there, it is named in that item's
`untranslated` list and the page marks it `lang="en"`.

## Generate

```bash
python3 scripts/generate-changelog.py
# → web/changelog.json and web/ru/changelog.json
python3 scripts/test_generate_changelog.py
```

Runs automatically in `scripts/deploy-site.sh` before upload.

## Workflow

1. Fix → commit with `[severity]` in subject
2. Major release → add/update `changelog/releases/*.json`, English and `ru`
3. `python3 scripts/generate-changelog.py`
4. `bash scripts/deploy-site.sh` (or push to master — CI keeps JSON in sync)
