# App languages: every language of the site in every client (task 25, v1)

Version 1, 07.12.2026, written against master `dfa2cd082`. The owner, 06.12.2026: translate khandaq.org into every
language, "and make sure every language in the app itself is translated too". The site speaks 32 languages since
task 25 ([`tools/site-i18n/languages.json`](../tools/site-i18n/languages.json)); this contract makes the same 32 the
languages of the iOS, Android and desktop apps, says what "translated" means, and names the check that tells.

| File | What |
|---|---|
| `docs/APP-LANGUAGES.md` | this document: the audit of 07.12.2026, the contract, the plan |
| `tools/app-languages/check_app_languages.py` | the checker (Python 3, standard library); `--self-test` runs its own cases |
| `tools/app-languages/glossary.json` | the words site and apps say alike, the words never translated, the brand words |
| `tools/app-languages/exceptions.json` | reviewed exceptions to the rules, per language, client and key |

The words MUST and SHOULD are used as usual. Where this document and the checker disagree, the checker wins and the
document gets fixed.

## 1. The set

The languages of the apps are the languages of the site: **`tools/site-i18n/languages.json`, one list for both**, in
the owner's order (it is the order of every picker). Its `code`, `native` name and `dir` are what the apps use. The
owner wrote 37 languages; which five more is asked and not answered. Adding one later is one entry in that list plus
its translations: the checker reads the list, and its plural tables already hold some 80 languages. Each client names
a language its own way; the checker knows the differences:

| Code | iOS | Android folder | Android locale config | Desktop |
|---|---|---|---|---|
| any | `<code>.lproj` | `values-<code>` | `<code>` | `translations/<code>.ts` |
| `zh` (Simplified) | `zh.lproj` | `values-zh-rCN` | `zh-CN` | `zh_CN.ts` |
| `id` | `id.lproj` | `values-in` (see 8.1) | `id` | `id.ts` |
| `pt` (Brazilian, as the site) | `pt.lproj` | `values-pt` | `pt` | `pt.ts` |

**Languages a client carries outside the set.** No client offers one: each builds and offers exactly English,
Russian, Arabic and Chinese today (section 2.1). The other folders are inherited and unbuilt: iOS `br ca cs da el enm
ko lt nb pl pt-BR sv ta zgh` (Antidote), Android `bg el et hu hy kn lt mr nb-rNO pl pt-rBR sv ta tzm vi zh-rTW`
(TRIfA), the desktop 36 `.ts` files (qTox). The checker lists them and checks none of them. Proposal, **a decision
for the coordinator**: a language outside the set is offered only once it is whole by this contract and the owner
adds it to `languages.json`; the unbuilt files of languages outside the set are deleted in a commit of their own
(they cost nothing at run time, but every audit has to tell them from the real ones). The inherited files of
languages in the set (de, es, fr, it, nl, pt, tr, uk, fa, hi, ja, ur, bn, sq) are a starting point, and each of their
strings is read again like a new one (section 6).

## 2. The audit of 07.12.2026

### 2.1 How each client picks a language

| | The picker | The phone's or computer's language | What the system itself may show |
|---|---|---|---|
| iOS | Settings, Language: Match system, then `AppLanguage.supportedCodes` = en, ru, ar, zh by `nativeNames` (`AirSettingsScreens.swift` `AirLanguageSheet`, `AppLanguage.swift`) | `AppLanguage.systemPreferred`: the first of the phone's languages whose base is one of the four, else English | `CFBundleLocalizations` and the Xcode variant groups hold the same four: the permission prompts (`InfoPlist.strings`) and UIKit's own words follow them. The share extension (`ShareText.supported`) and the push extension (`PushPreviewText.languages`) keep their own copy of the four |
| Android | Settings, Language: Match system, then `AppLocaleHelper.CHOICE_CODES` named by `SettingsTabFragment.LANG_NATIVE_NAMES` | `AppLocaleHelper.startupLocaleFor` over `SUPPORTED_LANG_CODES`, else English; Lingver keeps the choice | `res/xml/locales_config.xml` (the per-app language of Android 13 and later) and `resConfigs` in `app/build.gradle`, which strips every other `values-*` folder from the APK. An old TRIfA picker, `SelectLanguageActivity`, still opens from the maintenance screen with 15 languages; 11 of them fall back to English |
| Desktop | Settings, Language: Match system, then `Air::interfaceLanguages()` = en, ru, ar, zh_CN (`airpreferences.cpp`, `AirSettingsPage::openLanguageMenu`) | `Air::languageInEffect`: the first system language of the four (any Chinese reads zh_CN), else English | `translations/CMakeLists.txt` builds the same four. On macOS `osx/info.plist` `CFBundleLocalizations` is still qTox's list: 22 entries without Arabic, Chinese misspelt `zh_CH`, and 19 languages the app does not offer, so macOS may write the words it adds to the menus in German on a German Mac while the app is English (not seen) |

The checker reads these 15 lists, and `tokens.json` `cascade.arabic-first`, and names the languages of the set each
leaves out (section 5).

### 2.2 Strings per client

What the English source holds, and what each language has of it (present of total; "wrong" counts the broken rules of
section 3, missing keys not included). The full table is `check_app_languages.py` without arguments.

| Client | English source | Keys | Words |
|---|---|---|---|
| iOS | `en.lproj/Localizable.strings` (1559), `.stringsdict` (16), `InfoPlist.strings` (6) | 1565 | 7726 |
| Android | `res/values/*.xml`: `<string>`, `<plurals>` (21), `<string-array>`, without `translatable="false"` and the 11 arrays of stored values | 2079 | 11081 |
| Desktop | the messages of `translations/ru.ts` (lupdate keeps it whole; 32 with plural forms) | 1641 | 8042 |
| Design tokens | `design/system/tokens.json`: 6 theme names, 9 chat background names | 15 | 16 |

Left out on purpose: iOS `AppStoreLocalizable.strings` (the made-up demo world of the store screenshots) and
Android's debug `air_demo_world.xml`.

| Code | Language | Dir | iOS | Android | Desktop | Tokens |
|---|---|---|---|---|---|---|
| ru | Russian | ltr | 1565/1565 (2 wrong) | 2078/2079 (5 wrong) | 1641/1641 (3 wrong) | 15/15 |
| en | English | ltr | 1565/1565 | 2079/2079 (1 wrong) | 1639/1641 (1 wrong) | 15/15 |
| ar | Arabic | rtl | 1565/1565 (5 wrong) | 2073/2079 (24 wrong) | 1640/1641 (3 wrong) | 15/15 |
| tr | Turkish | ltr | 50/1565 | 354/2079 (40 wrong) | 292/1641 (3 wrong) | 0/15 |
| id | Indonesian | ltr | none | none | none | 0/15 |
| ms | Malay | ltr | none | none | none | 0/15 |
| ur | Urdu | rtl | none | none | 23/1641 | 0/15 |
| fa | Persian | rtl | none | 211/2079 (43 wrong) | 234/1641 (32 wrong) | 0/15 |
| hi | Hindi | ltr | none | 327/2079 (38 wrong) | none | 0/15 |
| bn | Bengali | ltr | none | none | 4/1641 | 0/15 |
| uz | Uzbek | ltr | none | none | none | 0/15 |
| kk | Kazakh | ltr | none | none | none | 0/15 |
| ky | Kyrgyz | ltr | none | none | none | 0/15 |
| tg | Tajik | ltr | none | none | none | 0/15 |
| az | Azerbaijani | ltr | none | none | none | 0/15 |
| tk | Turkmen | ltr | none | none | none | 0/15 |
| uk | Ukrainian | ltr | 26/1565 | 142/2079 (24 wrong) | 195/1641 (66 wrong) | 0/15 |
| bs | Bosnian | ltr | none | none | none | 0/15 |
| sq | Albanian | ltr | none | none | 6/1641 (1 wrong) | 0/15 |
| fr | French | ltr | 218/1565 (20 wrong) | 361/2079 (38 wrong) | 292/1641 (12 wrong) | 0/15 |
| de | German | ltr | 216/1565 (14 wrong) | 354/2079 (45 wrong) | 277/1641 (17 wrong) | 0/15 |
| es | Spanish | ltr | 218/1565 (13 wrong) | 361/2079 (40 wrong) | 292/1641 (7 wrong) | 0/15 |
| pt | Portuguese | ltr | 218/1565 (27 wrong) | 334/2079 (35 wrong) | 272/1641 (25 wrong) | 0/15 |
| it | Italian | ltr | 218/1565 (14 wrong) | 361/2079 (36 wrong) | 292/1641 (20 wrong) | 0/15 |
| nl | Dutch | ltr | 218/1565 (58 wrong) | 65/2079 (24 wrong) | 234/1641 (60 wrong) | 0/15 |
| sw | Swahili | ltr | none | none | 0/1641 | 0/15 |
| am | Amharic | ltr | none | none | none | 0/15 |
| so | Somali | ltr | none | none | none | 0/15 |
| ha | Hausa | ltr | none | none | none | 0/15 |
| ps | Pashto | rtl | none | none | none | 0/15 |
| zh | Chinese | ltr | 1565/1565 (1 wrong) | 2074/2079 (24 wrong) | 1640/1641 (2 wrong) | 15/15 |
| ja | Japanese | ltr | none | 46/2079 (22 wrong) | 202/1641 (40 wrong) | 0/15 |

**Stale.** iOS and Android keys carry no record of the English they were translated from. `--since REF` finds the
texts that stayed as they were while their English changed: since the first public commit `4e3efb4f5` that is 8 iOS
keys in Russian, 6 in Arabic, 6 in Chinese, and 4, 9 and 12 on Android: 45 to read, as an English edit need not
change the meaning. The inherited strings of the other languages are older than that commit and are counted as present
above; in a sample of 24 German ones they say what the English of today says. On the desktop the English is the key: a
changed text comes back from lupdate marked unfinished, which the checker counts (the 32 of fa, the 59 of uk).

**Words in the code, not in the translation files.** These hold four languages and MUST move to the translation
files or take every language of the set:

- iOS `pushextension/PushPreviewContent.swift` `PushPreviewText`: the 16 texts of a notification and the words of an
  album, written in Swift for en, ru, ar, zh. The share extension already reads the app's `Localizable.strings`;
  the push extension can do the same.
- iOS `KhandaqNames.swift`: the 20 messages of the name rules (docs/NAMES.md) for en, ru, ar, zh. Android
  (`strings_names.xml`) and the desktop (context `Names`) keep them in their translation files.
- `design/system/tokens.json`: theme and background names; `design/system/build.py` writes them for the four
  languages only (`languages = ["en", "ru", "ar", "zh"]`, `ANDROID_NAME_FOLDERS`).
- Words that travel in messages: the head of a reply and the header of a forward carry the sender's words ("Photo",
  "Forwarded from"), and every client recognises them in the four languages (`tools/replies`, `tools/forwards`,
  Android `ReplyHeads`, `AirForward`). A fifth language's words would not be recognised by any client already out.
  **A decision for the coordinator**: grow those lists with every language (old clients keep showing the words as
  text), or make what travels independent of the language.
- The desktop's day marks (`AirStrings::dayMarkText`) choose a date pattern for Chinese, English and the rest:
  Japanese needs the Chinese pattern (`yyyy年M月d日`). iOS and Android ask the locale for theirs.
- The release notes of the update window come in en, ru, ar, zh-Hans from the update manifest (`UpdatePolicy`
  `languages` on iOS and Android): the other languages read English there until the changelog has them.

### 2.3 Scripts and fonts

The clients bundle IBM Plex Sans (Latin, Cyrillic, Greek), IBM Plex Sans Arabic, Noto Naskh Arabic and Plex Mono; the
desktop also DejaVu Sans. Measured with `fc-query` against the bundled files:

| Script | Languages | Drawn by the bundled fonts | Otherwise |
|---|---|---|---|
| Latin | en, tr, id, ms, uz, az, tk, bs, sq, fr, de, es, pt, it, nl, sw, so | Plex Sans, every letter (uz `ʻ` U+02BB too) | |
| Latin with hooked letters | ha (`ɓ ɗ ƙ ƴ`) | not Plex; DejaVu on the desktop | the system's face on the phones: one word may mix two faces |
| Cyrillic | ru, uk, kk, ky, tg | Plex Sans (`ә ғ қ ң ө ұ ү һ ӯ ҷ`) | |
| Arabic script, right to left | ar, fa, ur, ps | Plex Sans Arabic and Noto Naskh (Pashto `ښ ۍ`, Urdu `ے ٹ`) | Urdu is drawn in a Naskh face, not Nastaliq |
| Ethiopic, Bengali, Devanagari, Han, Kana | am, bn, hi, zh, ja | none | the system's fallback, the last face of every cascade (`tools/appearance/script_runs.json`) |

iOS and Android ship system fonts for all of them (to see in the shots of section 6). The desktop takes them from the
computer: by their documentation, not checked here, macOS and Windows 10 and 11 have them (Kefa or Ebrima, Bangla and
Devanagari faces or Nirmala UI, PingFang or Microsoft YaHei, Hiragino or Yu Gothic); Linux has them only when the
distribution installed them, and the `.deb` depends on no font. **Decisions for the coordinator**: the `.deb`
recommends `fonts-noto-core` and `fonts-noto-cjk` (or the desktop bundles Noto subsets of these four scripts); Urdu
stays in the Naskh of the brand fonts or takes Nastaliq. `tokens.json` `cascade.arabic-first` holds ar, fa and ur and
MUST also hold ps (the checker says so).

### 2.4 Plurals

| Client | How | Count keys today |
|---|---|---|
| iOS | `Localizable.stringsdict` per language (en 16 keys, ru 15, ar 22; zh none, it has one form); a key in the `.stringsdict` wins over the same key in `.strings` | 24: every key some language gives plural forms |
| Android | `<plurals>` with `quantity` per category | 21 |
| Desktop | Qt `%n` messages (`numerus="yes"`), the forms of Qt's own table, not CLDR's | 32 |

The categories each language needs are CLDR's (the checker's `PLURAL_CATEGORIES`, measured with the ICU of macOS 27):
one form for id, ms, tg, zh, ja; `one`/`other` for most; `one`/`few`/`other` for bs; `one`/`few`/`many`/`other` for
ru and uk; `one`/`many`/`other` for fr, es, pt, it (`many` is a million); six for ar. Qt counts forms its own way
(`QT_NUMERUS_FORMS`, measured with lupdate 5.15.19): one for tr and fa, three for bs, ru and uk, two for fr.

### 2.5 Right to left and digits

The right-to-left languages of the set are ar, ur, fa and ps.

- **iOS** mirrors Arabic only: `AppLanguage.isRightToLeft` and `apply` test `code == "ar"`. Digits are Arabic-Indic
  in Arabic only (`AppDigits.zero(forLanguage:)`). Both MUST follow `dir` of the set and the language's digits.
- **Android** mirrors by the locale (`android:supportsRtl="true"`), which covers all four; seen in Arabic only.
  Digits are the locale's (`DecimalFormatSymbols.getZeroDigit`).
- **The desktop** mirrors when the translation of the `QApplication` message `LTR` reads `RTL`
  (`Translator::translate`); the checker requires it of every right-to-left language. Digits are the locale's
  (`QLocale::zeroDigit`), as on Android.

CLDR's default digits, as the ICU of macOS 27 writes them: Extended Arabic-Indic `۰` for fa and ps, 0 to 9 for ur,
bn, hi and for Arabic without a region, Arabic-Indic for Arabic in Saudi Arabia or Egypt. Android and Qt carry CLDR
versions of their own, so the two may differ from it and from each other; not yet seen. **A decision for the
coordinator**: the digits of fa, ps, ur and bn. Proposal: `۰` in fa and ps, 0 to 9 in ur and bn, held the same in the
three clients as Arabic is now (AppDigits on iOS, a fixed zero per language on Android and the desktop); the rule of
design/DESIGN.md ("Arabic-Indic in Arabic, 0 to 9 in the others") is then written for the set.

### 2.6 Faults found in the shipped languages

Beyond missing keys, the checker finds these in English, Russian, Arabic and Chinese on master (fixes are not part of
this commit):

- Android ru, ar, zh (and the inherited de, es, fa, fr, hi, it, tr): the stored values of Advanced settings,
  `pref_higher_audio_quality_values` (reversed: "low" stores what English stores for "high") and
  `pref_min_audio_samplingrate_out_values` ("Авто" where the code compares with "Auto"), were translated.
- iOS ar `import_to_khandaq` reads "Move to Antidote".
- Android ar and zh `pref_description_use_push_service` still describe the old push service; `group_file_too_large`
  drops the size limit; 15 strings of the maintenance and import screens are English in both.
- iOS ru `group_chat_list_private_unread_format` has one form ("1 личных непрочит."); iOS ar `air_compose_bytes_left`
  and `air_compose_bytes_over` have one form.
- The English of the name rule about spaces ("Separate words with a regular space only", then an em dash and "no
  tabs or line breaks") breaks the house rule in every client and in `tools/names`; Russian has two more em dashes,
  and the desktop's Russian writes "A to F" with an en dash.
- Desktop ar and zh lack "%1, %2" (Arabic writes its own comma); `en.ts` lacks the forms of "%n min" and "%n h";
  `ru.ts` keeps 16 messages the source no longer has (lupdate drops them).
- Kept in English in ru, ar and zh: the default status "Khandaq is Tox"; in ar and zh "Khandaq Community".

## 3. What "translated" means

A language is whole in a client when, for every key of that client's English source:

1. **Present.** The language has the key, so nothing falls back to English. On the desktop the message is there, not
   empty and not marked unfinished by lupdate (an unfinished text is an old translation of a changed English one).
2. **Placeholders identical.** The same arguments of the same kinds: `%@ %d %ld %llu`, `%1$@`, Android `%1$s %1$d`,
   Qt `%1 %L1`, named `{name}`. Numbered ones may change order; unnumbered and numbered are not mixed; `%%` is a
   percent sign. A plural form for zero, one or two may say its count in words ("one file") and leave that
   placeholder out, as long as what is left is numbered; a Qt plural form may leave `%n` out or put it in.
3. **Plural forms per CLDR.** A count key has every category the language needs (section 2.4) on iOS and Android, and
   the number of forms Qt wants on the desktop. A count key may be one text only where the language has one form, or
   where the text does not change with the number (an abbreviation, "мин."): then it is listed in `plural_free`.
4. **No English left.** A translation is not the English text, unless what the English says is only placeholders,
   markup and words of `glossary.json` `keep` (Khandaq, Tox, ID, QR, PIN, OK, Wi-Fi, HD, KB, IBM Plex, Android and
   the like), or the key is listed in `same_as_english` for the language (a word that is the same: "Status" in
   German).
5. **Brand words kept.** "Khandaq" and "ID" are written as they are, in Latin letters, as the site writes them. Arabic
   mostly writes ID as "معرّف", in the site and the apps alike, and `glossary.json` `brand` lets it. A translation may
   leave a brand word out where the sentence says the same without it, listed in `brand_free`. **A decision for the
   coordinator**: the brief names "Air" as a brand word too; in the apps Air is the name of the default theme, and
   Russian, Arabic and Chinese translate it (Воздух, هواء, 空气). Proposal: it stays a translated theme name. 6. **The
   house rule.** No em dash U+2014, no en dash U+2013 and no one-character ellipsis U+2026, in a translation and in
   the English. 7. **Direction.** In a right-to-left language the desktop's `LTR` message reads `RTL`; in the others
   it does not. 8. **Values are not words.** An Android array of stored values (an `entryValues` of a preference
   screen, or a name ending in `_values`) is never translated: a language that has it holds the English items. 9.
   **Offered.** Every list of section 2.1 holds the language, and `tokens.json` `cascade.arabic-first` holds each
   right-to-left language.

Every key of the English is user-visible by this contract. Strings no code reads are removed from the English, not
left untranslated: some 280 Android keys and 180 iOS keys have no reference in the code (a first count, by name;
section 6, batch 0).

### Exceptions

`tools/app-languages/exceptions.json` lists, per language, client and key, the reviewed exceptions to rules 3, 4 and 5.
An entry is added by the native reader of the language (section 6) in the batch that needs it, never to make the
checker quiet. The seeds of 07.12.2026: Russian "Escape" (a key on the keyboard), the English and Russian count keys
whose text is an abbreviation, and seven Russian texts that say the same without "Khandaq".

## 4. The glossary

`tools/app-languages/glossary.json` holds:

- `keep`: words never translated (rule 4).
- `brand`: brand words and the renderings a language uses instead (rule 5).
- `terms`: 86 terms. 33 come from the site, where an English string of the site is a string of the apps too
  ("Message", "Send", "online, direct", "Match system", "Contact", "Copy link"): their translation is the site's, in
  all 30 translated languages, so site and apps say the same words; Russian is taken from the apps, whose Russian is
  the reference. Where Arabic or Chinese of the apps says it otherwise today, `app_today` holds the app's words (5
  terms, as "عبر مُرحِّل" and the site's "عبر خادم وسيط" for "Via a relay"). The other 53 are terms of the apps alone
  ("Saved Messages", "Forward", "Profile transfer") with Russian, Arabic and Chinese from the apps; each language
  batch writes them first.

A translator uses the glossary's word for a term in every string that has the term, and its tone: the site's
translations chose the polite form of "you" where a language has one (Sie, vous), and the apps follow it.

## 5. The checker

```
python3 tools/app-languages/check_app_languages.py            the table: every client and language
python3 tools/app-languages/check_app_languages.py --summary  one line a client
python3 tools/app-languages/check_app_languages.py --lang de --client ios --list
                                                              what de lacks or has wrong on iOS, one a line
python3 tools/app-languages/check_app_languages.py --json report.json      the whole report, for the batches
python3 tools/app-languages/check_app_languages.py --since origin/master   also: texts left stale by an English change
python3 tools/app-languages/check_app_languages.py --self-test             its cases, each rule on a made-up tree
```

It reads the translation files of the three clients and `tokens.json` (section 2.2), applies rules 1 to 8 to every
language of the set, reads the 16 lists of rule 9, and lists the translation files of languages outside the set. It
exits 1 on any gap, 0 when every language of the set is whole; `--warn` always exits 0.

**Wiring.** `design/check.sh` runs it with `--warn --summary`, and its `--self-test`; the security checks of CI (job
`design-system`, next to the feature matrix) print the whole table with `--warn` and run the self-test. It is a
warning, not a failure, until the translations land: master misses some 141,500 keys today. When the last batch is in,
`--warn` comes off in both places and a gap fails the build. The self-test fails the build already.

On master `dfa2cd082` it reports: iOS 1 of 32 languages whole (English), 42,438 keys missing, 154 wrong; Android none
whole, 55,308 missing, 439 wrong; the desktop none whole, 43,337 missing, 292 wrong; the tokens 4 of 32 whole, 420
missing; 14 lists leave the 28 other languages out, macOS's leaves 22 out, and `cascade.arabic-first` lacks ps.

## 6. The plan

### Batch 0: the code, before any translation

One change per client, each with its own red and green, MUST land before the first language is offered:

- The language lists of section 2.1 come from the set: generated from `languages.json` (the way `design/system/
  build.py` writes the tokens), so a language added there is offered everywhere; the picker shows `native`.
- iOS: direction and digits from the set (section 2.5); the push extension reads its words from
  `Localizable.strings` like the share extension; `KhandaqNames` takes its messages from `Localizable.strings` too.
- `design/system/build.py` writes theme and background names for every language of the set; `cascade.arabic-first`
  gains ps.
- The words that travel in messages (section 2.2), as the coordinator decides.
- The faults of section 2.6 fixed, the value arrays of Android removed from every translation.
- Strings no code reads removed from the English of iOS and Android, after a check of each by its name and by the
  build (Android lint `UnusedResources`).
- Desktop: `tools/update-translation-files.sh` run for the `.ts` of every language of the set (it creates the missing
  files and drops the 16 stale messages); `osx/info.plist` takes the set; the `.deb` font decision.

### Batches of languages

The unit of work is one language in all three clients, the tokens and the glossary. The three clients share much of
their English: 5,285 keys hold 3,005 different texts (17,891 words). A language is translated once by English text
and applied to every key with that text, then each key is read in its client's context (the iOS comment, the
desktop's `<comment>`).

| Batch | Languages | Why together |
|---|---|---|
| 1 | tr, id, ms, ur, fa | the owner's order after English, Russian and Arabic; two right-to-left languages shake out the mirroring of batch 0 |
| 2 | hi, bn, uz, kk, ky, tg | Devanagari and Bengali; Cyrillic and Latin Turkic |
| 3 | az, tk, uk, bs, sq, fr | Ukrainian and Bosnian bring the plural forms of few and many |
| 4 | de, es, pt, it, nl, sw | the languages with the most inherited strings to read again |
| 5 | am, so, ha, ps, ja | Ethiopic and Japanese, the last right-to-left language |

For each language: its glossary row first (the 53 app terms), read by its reader; then the missing keys of
`--list`, client by client; then every inherited string read again; the plural forms; the exceptions, each with its
reason in the review notes. The language is done when `check_app_languages.py --lang <code>` prints no gap.

### How a batch is verified

1. The checker, with no gap for the batch's languages, and `--since origin/master` with nothing stale.
2. A native-reader pass by a second agent per batch, which has not translated it: every string of the language in
   its context (key, comment, the English next to it), against the glossary; it reports what reads wrong, too long
   for its place, too familiar or too formal, and approves the exceptions.
3. Shots of three key screens per client (the chat list, a conversation with a reply and a file, Settings) in a
   right-to-left language of the batch and in one of a script other than Latin (batch 4 has neither: German and
   Swahili, for the longest words), each looked at: nothing cut, nothing left in English, mirrored where it should
   be, digits as decided.

### How many strings

28 languages are to be translated (the set less English, Russian, Arabic and Chinese): **141,487 keys**, some 725,000
English words (iOS 42,438, Android 55,296, desktop 43,333, tokens 420). By English text it is **84,140 translations**
(3,005 a language), some 500,000 words; the strings no code reads, once removed, take up to some 13,000 keys off.
Besides that, 6,913 inherited strings in 14 of the 28 languages are read again, and 87 faults and missing keys of
Russian, Arabic, Chinese and English are fixed (section 2.6).

## 7. Decisions for the coordinator

1. The languages outside the set: offered only when whole and added to the list; their unbuilt files deleted
   (section 1).
2. Portuguese is Brazilian, as on the site, and lives in the generic folders (`pt.lproj`, `values-pt`, `pt.ts`, whose
   desktop text is European Portuguese today).
3. "Air" is a translated theme name, not a brand word (rule 5).
4. The digits of fa, ps, ur and bn (section 2.5).
5. The words that travel in replies and forwards (section 2.2).
6. Fonts: the `.deb` and the Ethiopic, Bengali, Devanagari and CJK faces on Linux; Naskh or Nastaliq for Urdu
   (section 2.3).
7. The strings no code reads are removed before translation (batch 0).
8. The batches and their order (section 6).

## 8. Open points

1. Android folds Indonesian into `in`, the code `java.util.Locale` keeps; the checker looks for `values-in`. That
   `values-in` is chosen on every supported Android version is to be seen on the emulator in batch 1.
2. The fonts of the phones for Amharic, Bengali, Hindi and Japanese are assumed from the systems, not yet seen.
3. The old TRIfA picker of the maintenance screen (`SelectLanguageActivity`) lists 15 languages; it should list the
   set or go.
