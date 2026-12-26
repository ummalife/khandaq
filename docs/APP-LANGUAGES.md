# App languages: every language of the site in every client (task 25, v1)

Version 2, 09.12.2026: the owner's 37, five languages added to the 32 (section 9). Version 1, 07.12.2026, written
against master `dfa2cd082`. The owner, 06.12.2026: translate khandaq.org into every
language, "and make sure every language in the app itself is translated too". The site speaks 32 languages since
task 25 ([`tools/site-i18n/languages.json`](../tools/site-i18n/languages.json)); this contract makes the same 32 the
languages of the iOS, Android and desktop apps, says what "translated" means, and names the check that tells.

| File | What |
|---|---|
| `docs/APP-LANGUAGES.md` | this document: the audit of 07.12.2026, the contract, the plan |
| `tools/app-languages/check_app_languages.py` | the checker (Python 3, standard library); `--self-test` runs its own cases |
| `tools/app-languages/glossary.json` | the words site and apps say alike, the words never translated, the brand words |
| `tools/app-languages/exceptions.json` | reviewed exceptions to the rules, per language, client and key |
| `tools/app-languages/tm.py` | the translation memory: seed, export, import into the files of every client, check (section 6) |
| `tools/app-languages/tm/<code>.json` | the translation memory of a language: unique English text to its translation |
| `tools/app-languages/offered.json` | the languages each client offers, in the order of the set (the gate, section 5) |
| `tools/app-languages/open_faults.json` | the faults of en, ru, ar and zh that may wait for their fix; it only shrinks (section 5) |
| `tools/app-languages/digits.json` | the digits of every language of the set (section 2.5) |
| `tools/app-languages/gen_language_lists.py` | writes from those two and the set the lists every client reads (batch 0); `--check` in design/check.sh |
| `tools/app-languages/system_language_vectors.json` | the cases of the system's language every client and the site test (section 2.1) |

The coordinator's decisions of 07.12.2026 are written in where they apply and listed in section 7. The words MUST and
SHOULD are used as usual. Where this document and the checker disagree, the checker wins and the
document gets fixed.

## 1. The set

The languages of the apps are the languages of the site: **`tools/site-i18n/languages.json`, one list for both**, in
the owner's order (it is the order of every picker). Its `code`, `native` name and `dir` are what the apps use. The
owner wrote 37 languages; the coordinator named the five more on 09.12.2026 (section 9). Adding one later is one entry
in that list plus its translations: the checker reads the list, and its plural tables already hold some 80 languages.
Each client names a language its own way; the checker knows the differences (`ios_code`, `android_qualifier`,
`android_tag`, `desktop_code`):

| Code | iOS | Android folder | Android locale config | Desktop |
|---|---|---|---|---|
| any | `<code>.lproj` | `values-<code>` | `<code>` | `translations/<code>.ts` |
| `zh` (Simplified) | `zh.lproj` | `values-zh-rCN` | `zh-CN` | `zh_CN.ts` |
| `id` | `id.lproj` | `values-in` (see 8.1) | `id` | `id.ts` |
| `pt` (Brazilian, as the site; decided) | `pt.lproj` | `values-pt` | `pt` | `pt.ts` |
| `pnb` (Punjabi in Shahmukhi; site `/pnb/`, hreflang `pa-Arab`) | `pa-Arab.lproj` | `values-pa-rPK` | `pa-PK` | `pa_PK.ts` |

**Languages a client carries outside the set** (decided, coordinator 07.12). No client offers one, as today: each
builds and offers exactly English, Russian, Arabic and Chinese (section 2.1). Their inherited, unbuilt files stay in
the repository, not shipped and not counted: iOS `br ca cs da el enm ko lt nb pl pt-BR sv ta zgh` (Antidote), Android
`bg el et hu hy kn lt mr nb-rNO pl pt-rBR sv ta tzm vi zh-rTW` (TRIfA), the desktop's 36 `.ts` files (qTox); some may
be among the five languages the owner has still to name. The checker lists them and checks none of them. The inherited
files of languages in the set (fr, es, it, de, tr, pt, nl, uk, fa, hi, ja, ur, bn, sq) are seeds: their strings reach
the translation memory only after a reader has read them again, never as they are (`tm.py export` shows each beside
its English as `inherited`).

## 2. The audit of 07.12.2026

### 2.1 How each client picks a language

| | The picker | The phone's or computer's language | What the system itself may show |
|---|---|---|---|
| iOS | Settings, Language: Match system, then `AppLanguage.supportedCodes` = en, ru, ar, zh by `nativeNames` (`AirSettingsScreens.swift`: the screen `AirLanguageController`, the choice `AirLanguageSheet`; `AppLanguage.swift`) | `AppLanguage.systemPreferred`: the first of the phone's languages whose base is one of the four, else English | `CFBundleLocalizations` and the Xcode variant groups hold the same four: the permission prompts (`InfoPlist.strings`) and UIKit's own words follow them. The share extension (`ShareText.supported`) and the push extension (`PushPreviewText.languages`) keep their own copy of the four |
| Android | Settings, Language: Match system, then `AppLocaleHelper.CHOICE_CODES` named by `SettingsTabFragment.LANG_NATIVE_NAMES` | `AppLocaleHelper.startupLocaleFor` over `SUPPORTED_LANG_CODES`, else English; Lingver keeps the choice | `res/xml/locales_config.xml` (the per-app language of Android 13 and later) and `resConfigs` in `app/build.gradle`, which strips every other `values-*` folder from the APK. The old TRIfA picker of the maintenance screen, `SelectLanguageActivity`, with 15 languages, 11 of them falling back to English, went with that screen (26.12.2026) |
| Desktop | Settings, Language: Match system, then `Air::interfaceLanguages()` = en, ru, ar, zh_CN (`airpreferences.cpp`, `AirSettingsPage::openLanguageMenu`) | `Air::languageInEffect`: the first system language of the four (any Chinese reads zh_CN), else English | `translations/CMakeLists.txt` builds the same four. On macOS `osx/info.plist` `CFBundleLocalizations` is still qTox's list: 22 entries without Arabic, Chinese misspelt `zh_CH`, and 19 languages the app does not offer, so macOS may write the words it adds to the menus in German on a German Mac while the app is English (not seen) |

The checker reads these 15 lists, and `tokens.json` `cascade.arabic-first`, and names the languages of the set each
leaves out (section 5).

**The language of the system** (decided, coordinator 09.12.2026). Until then each client took the first of the
system's languages whose first subtag is the code of an offered language. Two of the five break that: `pa`, `pa-IN`
and `pa-Guru` are Punjabi in Gurmukhi (an interface language of Android and Windows), which readers of Shahmukhi do
not read, and Windows names Central Kurdish (Sorani, in Arabic script) `ku-Arab-IQ`, which is not the Kurmanji of
the set. The rule now, the same in the three clients and on the site: a tag of the system names a language of the set
when it is the language's code or one of its `tags` (`languages.json`), whole or followed by more subtags, and none of
its `not_tags`; case and `_` or `-` do not matter. The app shows the first offered language a tag names, the tags in
the system's order, else English. `pnb` has the tags `pa-Arab`, `pa-Aran` (Apple's Nastaliq) and `pa-PK`; `ku` the
not_tag `ku-Arab`; `sd` the not_tag `sd-Deva`. The other 32 have neither and answer as before: any Chinese is the
set's (the site keeps Traditional Chinese out), `pt-PT` is `pt`, `uz-Cyrl` is `uz`. The reference is
`gen_language_lists.system_language`, which writes the tags into every client's list; the cases are
`tools/app-languages/system_language_vectors.json`, which every client's test and the site's read.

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
- Words that travel in messages: the head of a reply and the line of a forward carry the sender's words ("Photo",
  "Forwarded from"), and every client recognises them in the four languages (`tools/replies`, `tools/forwards`,
  Android `ReplyHeads`, `AirForward`) and shows its own words for them. **Decided (coordinator 07.12)**: compatibility
  with the clients already out comes first. No word goes on the wire that today's lists do not know: a client in any
  language other than en, ru, ar and zh writes the English form, and every receiver shows the words of its own
  language. A receiver may recognise more languages; no sender relies on it. The format stays: forwards and file
  labels are recognised by their words already, so only what a sender writes changes (batch 0). The keys are those
  `tm.py` marks `wire` in an export: iOS `chat_forwarded_from_format`, `chat_forwarded_noname`, `media_label_photo`,
  `media_label_video`, `media_label_audio`, `voice_message_label`, `chat_reply_self_name`; Android the same and
  `forward_source_you`, `chat_ft_generic_file`, `album_photos`, `album_videos`, `album_photos_videos`, `album_words`;
  the desktop's `Air` messages "Forwarded from %1", "Forwarded", "Photo", "Video", "Voice message", "%n photo(s)",
  "%n video(s)", "%1, %2" and "Album: %1". They are translated like every other key, for the screen.
- The desktop's day marks (`AirStrings::dayMarkText`) choose a date pattern for Chinese, English and the rest:
  Japanese needs the Chinese pattern (`yyyy年M月d日`). iOS and Android ask the locale for theirs.
- The release notes of the update window come in en, ru, ar, zh-Hans from the update manifest (`UpdatePolicy`
  `languages` on iOS and Android): the other languages read English there until the changelog has them.

### 2.3 Scripts and fonts

The clients bundle IBM Plex Sans (Latin, Cyrillic, Greek), IBM Plex Sans Arabic, Noto Naskh Arabic and Plex Mono; the
desktop also DejaVu Sans. Measured with `fc-query` against the bundled files:

| Script | Languages | Drawn by the bundled fonts | Otherwise |
|---|---|---|---|
| Latin | en, tr, id, ms, uz, az, tk, bs, sq, fr, de, es, pt, it, nl, sw, so | Plex Sans, every letter | uz writes its turned comma `ʻ` U+02BB as `‘` U+2018 (19.12.2026, rule 6): Plex Sans has U+02BB at the width of Plex Mono, 600 of 1000 with the mark in its middle, so `Koʻrinish` read `Ko ʻ rinish`; U+2018 has 273 |
| Latin with hooked letters | ha (`ɓ ɗ ƙ ƴ`) | not Plex; DejaVu on the desktop | the system's face on the phones: one word may mix two faces |
| Cyrillic | ru, uk, kk, ky, tg | Plex Sans (`ә ғ қ ң ө ұ ү һ ӯ ҷ`) | |
| Arabic script, right to left | ar, fa, ur, ps | Plex Sans Arabic and Noto Naskh (Pashto `ښ ۍ`, Urdu `ے ٹ`) | Urdu is drawn in a Naskh face, not Nastaliq |
| Ethiopic, Bengali, Devanagari, Han, Kana | am, bn, hi, zh, ja | none | the system's fallback, the last face of every cascade (`tools/appearance/script_runs.json`) |
| Latin (09.12) | ku (`ç ê î ş û`) | Plex Sans, every letter | |
| Latin with dots below and tones (09.12) | yo (`ẹ ọ ṣ`, acute, grave) | Plex Sans but `ṣ Ṣ ǹ ḿ` | as ha: the system's face on the phones, DejaVu on the desktop, for those letters; tones on `ẹ ọ` as combining marks, which Plex Sans has |
| Arabic script, right to left (09.12) | pnb, ug | Plex Sans Arabic and Noto Naskh join every letter (HarfBuzz; `ں` U+06BA unjoined before a letter in Plex, but it ends a word) | Punjabi in Naskh, as Urdu |
| Arabic script, right to left (09.12) | sd | Noto Naskh joins every letter; Plex Sans Arabic has `ڪ` U+06AA without joined forms and `ڻ` U+06BB without initial and medial | our words in Sindhi take Naskh (`cascade.naskh-first`; on Android the times, the edited mark and the forward line, its labels the system's Arabic face: design/DESIGN.md); people's words keep the person's choice |

iOS and Android ship system fonts for all of them (to see in the shots of section 6). The desktop takes them from the
computer: by their documentation, not checked here, macOS and Windows 10 and 11 have them (Kefa or Ebrima, Bangla and
Devanagari faces or Nirmala UI, PingFang or Microsoft YaHei, Hiragino or Yu Gothic); Linux has them only when the
distribution installed them, and the `.deb` depends on no font. **Decided (coordinator 07.12)**: the `.deb` recommends
(not depends on) `fonts-noto-core` and `fonts-noto-cjk`; the desktop bundles no Noto. Urdu stays in the Naskh of the
brand fonts on the desktop for now; the phones draw it with their system fonts. `tokens.json` `cascade.arabic-first`
holds ar, fa and ur and MUST also hold ps (the checker says so); it does since batch 0, and Android's
`KqFontCascade.ARABIC_FIRST` with it.

### 2.4 Plurals

| Client | How | Count keys today |
|---|---|---|
| iOS | `Localizable.stringsdict` per language (en 16 keys, ru 15, ar 22; zh none, it has one form); a key in the `.stringsdict` wins over the same key in `.strings` | 24: every key some language gives plural forms |
| Android | `<plurals>` with `quantity` per category | 21 |
| Desktop | Qt `%n` messages (`numerus="yes"`), the forms of Qt's own table, not CLDR's | 32 |

The categories each language needs are CLDR's (the checker's `PLURAL_CATEGORIES`, measured with the ICU of macOS 27):
one form for id, ms, tg, zh, ja, yo; `one`/`other` for most (ku, sd, ug among them; pnb by the rule of CLDR's
`pa_Arab`, whose `one` is 0 and 1, as fa's: its one form keeps the count); `one`/`few`/`other` for bs; `one`/`few`/`many`/`other` for
ru and uk; `one`/`many`/`other` for fr, es, pt, it (`many` is a million); six for ar. Qt counts forms its own way
(`QT_NUMERUS_FORMS`, measured with lupdate 5.15.19): one for tr and fa, three for bs, ru and uk, two for fr; for the
five, two for ku, sd, ug and pnb (as `pa_PK`, the name of its file), one for yo.

### 2.5 Right to left and digits

The right-to-left languages of the set are ar, ur, fa, ps and, since 09.12.2026, pnb, sd and ug.

- **iOS** mirrors Arabic only: `AppLanguage.isRightToLeft` and `apply` test `code == "ar"`. Digits are Arabic-Indic
  in Arabic only (`AppDigits.zero(forLanguage:)`). Both MUST follow `dir` of the set and the language's digits.
- **Android** mirrors by the locale (`android:supportsRtl="true"`), which covers all four; seen in Arabic only.
  Digits are the locale's (`DecimalFormatSymbols.getZeroDigit`).
- **The desktop** mirrors when the translation of the `QApplication` message `LTR` reads `RTL`
  (`Translator::translate`); the checker requires it of every right-to-left language. Digits are the locale's
  (`QLocale::zeroDigit`), as on Android.

**Decided (coordinator 07.12)**: the digits of our words follow the current CLDR default numbering system of the
language, as the ICU of macOS 27 (ICU 78) gives it, the same in the three clients; Arabic alone keeps Arabic-Indic,
which the apps already show and their readers are used to, though CLDR now gives Arabic without a region 0 to 9. Each
client holds the table as a fixed zero per language, as iOS holds Arabic now (`AppDigits`), rather than asking its own
CLDR data (Android and Qt carry versions of their own); design/DESIGN.md (Digits) says so. A language added to the set
takes its CLDR default into the table.

| Digits | Zero | Languages of the set |
|---|---|---|
| `arab`, Arabic-Indic | `٠` U+0660 | ar, sd |
| `arabext`, Extended Arabic-Indic | `۰` U+06F0 | fa, ps, pnb |
| `latn`, 0 to 9 | `0` U+0030 | ru, en, tr, id, ms, ur, hi, bn, uz, kk, ky, tg, az, tk, uk, bs, sq, fr, de, es, pt, it, nl, sw, am, so, ha, zh, ja, ku, ug, yo |

The five of 09.12.2026 take CLDR's default as ICU 78 gives it: sd `arab`, ug `latn`, ku and yo `latn`; pnb, which
ICU does not know by that code, that of its locale `pa_Arab`, `arabext`.

### 2.6 Faults found in the shipped languages

Beyond missing keys, the checker finds these in English, Russian, Arabic and Chinese on master (fixes are not part of
this commit):

- Android ru, ar, zh (and the inherited de, es, fa, fr, hi, it, tr): the stored values of Advanced settings,
  `pref_higher_audio_quality_values` (reversed: "low" stores what English stores for "high") and
  `pref_min_audio_samplingrate_out_values` ("Авто" where the code compares with "Auto"), were translated.
  Fixed in batch 0: the 11 value arrays (7 once the unused went) are `translatable="false"` in `values/` and in no
  `values-*` folder, and `StoredValueMigration` puts back once what was stored under them. A stored "0" of Audio
  quality was the pick of High in every language from 0.2.46 to 0.2.99 (English too stored "0" for High until 0.2.100)
  and in ru, ar and zh in 0.2.100, and is never a default (Settings writes the defaults when it first inflates its
  preferences): it becomes "2", High, in any language.
- iOS ar `import_to_khandaq` reads "Move to Antidote".
- Android ar and zh `pref_description_use_push_service` still describe the old push service; `group_file_too_large`
  drops the size limit; 15 strings of the maintenance and import screens are English in both. Batch 0: the first two,
  the Arabic and Chinese "Khandaq Community", INFO and own ID went with the strings no code reads; the maintenance,
  import and About strings, the theme choices and the warning before the passwords are translated, and Android's
  Russian, English, Arabic and Chinese are whole.
- iOS ru `group_chat_list_private_unread_format` has one form ("1 личных непрочит."); iOS ar `air_compose_bytes_left`
  and `air_compose_bytes_over` have one form.
- The English of the name rule about spaces ("Separate words with a regular space only", then an em dash and "no
  tabs or line breaks") breaks the house rule in every client and in `tools/names`; Russian has two more em dashes,
  and the desktop's Russian writes "A to F" with an en dash.
- Desktop ar and zh lack "%1, %2" (Arabic writes its own comma); `en.ts` lacks the forms of "%n min" and "%n h";
  `ru.ts` keeps 16 messages the source no longer has (lupdate drops them).
- Kept in English in ru, ar and zh: the default status "Khandaq is Tox"; in ar and zh "Khandaq Community".
  Decided (coordinator 07.12): the default status stays English in every language; `glossary.json` `keep` holds it.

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
   the like), or the text is rightly the same in the language ("Status" in German, "online" in Indonesian): listed
   once for the text in the language's TM (`tm/<code>.json` `same_as_english`), or for one key in `exceptions.json`.
5. **Brand words kept.** "Khandaq" and "ID" are the only brand words (decided, coordinator 07.12), written as they
   are, in Latin letters, as the site writes them. Arabic mostly writes ID as "معرّف", in the site and the apps
   alike, and `glossary.json` `brand` lets it. A translation may leave a brand word out where the sentence says the
   same without it, listed in `brand_free`. "Air" is the name of the default theme and is translated like the other
   theme names (Воздух, هواء, 空气).
6. **The house rule.** No em dash U+2014, no en dash U+2013 and no one-character ellipsis U+2026, in a translation and
   in the English. A language may write a letter with another code point of the same shape where the bundled faces
   draw the first out of proportion (`LANGUAGE_LETTERS` of `check_app_languages.py`): Uzbek writes the turned comma of
   `o‘` and `g‘` as U+2018, not U+02BB (section 2.3). `tm.py` saves the language's TM so and writes the clients from it,
   `gen_language_lists.py` writes the language's name so (`O‘zbekcha`), the design system's theme and pattern names
   come from the TM, and the checker finds the other as a glyph fault. The site keeps its own words. Words people type
   with U+02BB still take Plex Sans' advance.
7. **Direction.** In a right-to-left language the desktop's `LTR` message reads `RTL`; in the others it does not.
   `tm.py import` writes it from `dir`. No translation holds a direction control: where our words start with a Latin
   word in a right-to-left language, the clients put the right-to-left mark in front themselves (the desktop's
   `AirStrings::inAppDirection`; on Android `tools/app-languages/android_our_words_direction.py` writes the overlay
   `src/ourwords/res` from the translation files, `--check` in design/check.sh), never on a word that goes on the
   wire or to the clipboard.
8. **Values are not words.** An Android array of stored values (an `entryValues` of a preference screen, or a name
   ending in `_values`) is never translated: a language that has it holds the English items. `tm.py` leaves them out.
9. **Offered.** Every list of section 2.1 holds the language, and `tokens.json` `cascade.arabic-first` holds each
   right-to-left language.

Every key of the English is user-visible by this contract. Strings no code reads are removed from the English, not
left untranslated: some 280 Android keys and 180 iOS keys have no reference in the code (a first count, by name;
section 6, batch 0). Android, batch 0: 285 keys went from the English and every translation, each unused by Android
lint (`UnusedResources`) and named nowhere else; `password_toggle_content_description` stays (it overrides Material's
string of the password toggle), and so does `forward_source_you` (tools/forwards reads it as a word older clients
wrote). The 29 keys only the 5 layouts no code inflated named (`activity_groupinfo`, `activity_check_password`,
`activity_change_password`, `activity_profile_details`, `settings_backup_footer`) went with those layouts; the 3 ids
of them that old instrumentation tests and `GroupMemberActions` still name are declared in `ids.xml`.

### Exceptions

`tools/app-languages/exceptions.json` lists, per language, client and key, the reviewed exceptions to rules 3, 4 and
5; a text rightly the same as the English in a language is listed once in its TM instead (`same_as_english`; the
site's own such words are there already, as "online" in Indonesian). An entry is added by the native reader of the
language (section 6) in the batch that needs it, never to make the checker quiet. The seeds of 07.12.2026: Russian
"Escape" (a key on the keyboard), the English and Russian count keys whose text is an abbreviation, and seven Russian
texts that say the same without "Khandaq".

### The words of the libraries (Android)

AppCompat, the library of Android's toolbars, menus and search fields, says some words of its own: a screen reader's
"Navigate up" on the back arrow of a toolbar and "More options" on its overflow, "Done" on the close of a selection,
the buttons of a search field. Material Components says some through the app's widgets: "Error" on the icon of a field
with an error, the actions of a bottom sheet, "Tab" on an item of the bottom bar and the count of its badge.
AppCompat 1.6.1 carries its words in 27 languages of the set, Material 1.13.0 in the same 27 (Brazilian Portuguese as
`pt-rBR`, which Android takes for `pt`, both written in Latin). For the ten others (ku, sd, ug, yo, ha, so, ps, tg, tk
and pnb: the libraries' `values-pa` is Punjabi in Gurmukhi, no words for a reader of Shahmukhi) the app holds all 28
words of AppCompat in `values-<language>/strings_appcompat.xml` and the 8 of Material's on our screens in
`values-<language>/strings_material.xml` (its pickers of dates and times, slider, chips and search view are not on our
screens; "Show password" is the app's own word everywhere). They override the libraries' words without forking them
(follow-ups, 09.12.2026). They are not the app's English: `tm.py` leaves them alone, the checker does not count them
as extra, and `AppCompatWordsTest` and `MaterialWordsTest` hold that every language of the set says them in its own
words and that each such file holds all of them. A language added to the set that a library lacks gets the files in
its batch, read by its reader like its other words. Where a library on our screens has no words at all in many
languages (AndroidX Core's call notification, Media3's play and pause, uCrop's crop), `values/strings_library.xml`
makes its words references to strings of ours, translated in every language like the others, and
`values-pa-rPK/strings_library.xml` holds the same references by hand; `tm.py` writes neither (`FrameworkWordsTest`).

## 4. The glossary

`tools/app-languages/glossary.json` holds:

- `keep`: words never translated (rule 4); `keep_notes` says what such a word is and is not, and `tm.py export` shows
  the note with every text that has the word ("Windows" is the operating system, not the desktop's settings of its
  own windows).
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
python3 tools/app-languages/check_app_languages.py --root /tmp/tree        another tree, as one tm.py import --root wrote
python3 tools/app-languages/check_app_languages.py --self-test             its cases, each rule on a made-up tree
```

It reads the translation files of the three clients and `tokens.json` (section 2.2), applies rules 1 to 8 to every
language of the set, reads the 16 lists of rule 9, and lists the translation files of languages outside the set. It
exits 1 on any gap, 0 when every language of the set is whole; `--warn` exits 0 unless the gate fails.

**The gate** (decided, coordinator 07.12). `tools/app-languages/offered.json` lists the languages each client
offers, and `tools/app-languages/gen_language_lists.py` writes from it every list of section 2.1 a client reads. A
language offered by a client MUST be whole there (rules 1 to 8, no key missing), and its token names whole; the
checker fails otherwise, even with `--warn`, so a half-translated language never reaches a picker. English, Russian,
Arabic and Chinese were offered before the gate with faults of their own (section 2.6): those faults, and only
those, are listed in `tools/app-languages/open_faults.json` as the checker prints them (`<kind> <key>`), and may wait
for the commit that fixes them. The list only shrinks: a new fault fails the gate, and so does a listed fault that is
gone, until its entry is taken out. No other language ever has an entry. The gate also fails when `offered.json` names
a language outside the set, or when `tools/app-languages/digits.json` lacks the digits of a language of the set, or
when the Android bundle is split by language (`app/build.gradle`): the language is chosen in the app, and out of a
split bundle Google Play gives a phone only the languages of its own settings (21.12.2026: an English phone on
Android 8 to 12 kept its English words when Russian was chosen). Rule 9 stays a warning.

**Wiring.** `design/check.sh` runs it with `--warn --summary`, and its `--self-test`, and `tm.py check` and
`tm.py --self-test` (section 6); the security checks of CI (job
`design-system`, next to the feature matrix) print the whole table with `--warn` and run the self-test. It is a
warning, not a failure, until the translations land: master misses some 141,500 keys today. When the last batch is in,
`--warn` comes off in both places and a gap fails the build. The self-test fails the build already.

On master `dfa2cd082` it reports: iOS 1 of 32 languages whole (English), 42,438 keys missing, 154 wrong; Android none
whole, 55,308 missing, 439 wrong; the desktop none whole, 43,337 missing, 292 wrong; the tokens 4 of 32 whole, 420
missing; 14 lists leave the 28 other languages out, macOS's leaves 22 out, and `cascade.arabic-first` lacks ps. With
the translation memory in, the words the site's readers kept in English stop counting as English left over in the
inherited files: 150 wrong on iOS, 285 on the desktop.

## 6. The plan

Decided (coordinator 07.12): batch 0, the code, comes first; the translation memory decouples the languages from it,
so the language batches run alongside it.

### Batch 0: the code

One change per client, each with its own red and green, MUST land before the first language is offered:

- The language lists of section 2.1 come from the set: generated from `languages.json` (the way `design/system/
  build.py` writes the tokens), so a language added there is offered everywhere; the picker shows `native`.
- iOS: direction from `dir` and digits as decided (section 2.5); the push extension reads its words from
  `Localizable.strings` like the share extension; `KhandaqNames` takes its messages from `Localizable.strings` too.
  Android and the desktop: the digits as decided.
- `design/system/build.py` writes theme and background names for every language of the set, the languages beyond the
  four from `tm/<code>.json` (the texts "Air", "Sand" and the rest); `cascade.arabic-first` gains ps. Done: build.py
  and the desktop's `tools/gen-design-tokens.py` write the names of every language a client offers, English first,
  each language only when all its names are known; `check_app_languages.py` (`load_tokens`) reads them the same way,
  from `tokens.json` for the four and from the language's TM (the key `tokens:<path>`, the text, or the text kept in
  English) for the others, so the gate keeps a language without them unoffered.
- The words that travel in messages: written in English by a client in a language other than en, ru, ar and zh
  (section 2.2). The vectors hold the rule: `wireLanguages` and the writes with a `language` and the language of
  their words (`wordsIn`) in `tools/forwards/forward_vectors.json`, `heads.wireLanguages` and
  `heads.labelsOnTheWire` in `tools/replies/reply_vectors.json`; each client's test takes them (glue `language`).
- The faults of section 2.6 fixed, the value arrays of Android removed from every translation.
- The strings no code reads removed from the English (decided): unused is proven beyond the name, by looking for keys
  built at run time (a prefix and a variable, `String(format:)`, `getIdentifier`, `tr()` of a variable, string
  arrays) as well as the build (Android lint `UnusedResources`); one commit a client, its build and tests green.
- Desktop: `tools/update-translation-files.sh` run for the `.ts` of every language of the set (it creates the missing
  files and drops the 16 stale messages); `osx/info.plist` takes the set; the `.deb` recommends the Noto fonts.

### The translation memory

A translation is made once per unique English text, with the names of its keys and their context, and a generator
writes the files of each client from it (decided). The clients share much of their English: 5,323 units (a key, or an
item of an Android array) hold 3,065 different texts, 17,941 words.

`tools/app-languages/tm/<code>.json` (one a language, written and read by `tm.py`):

- `texts`: the English text, each placeholder written `{1}`, `{2}` (a Qt plural's count `{n}`, `%L1` `{L1}`), to its
  translation with the same placeholders, in any order: a text, or plural forms by CLDR category
  (`{"one": "{1} Datei", "other": "{1} Dateien"}`).
- `keys`: the translation of one key whose meaning differs from the others with the same text, by client and key
  (`ios:Localizable:settings_theme_light`, `android:pref_dark_mode_titles[1]`, `desktop:Air|Light|theme choice`).
- `same_as_english`: texts rightly the same as the English in the language (rule 4).
- `from`: where a translation came from when not from a translator (`site`).
- `source` and `generated`: `clients` for ru, ar and zh, whose files stay the truth (the TM is seeded from them and
  serves as a reference); `tm` for the other 28, whose files are written from the TM once `generated` is true.

`tm.py`:

- `seed`: tm/ru, tm/ar and tm/zh from the files of the clients (each text's most common translation, the others by
  key; seeding them again gives back every translation of the files, which the self-test checks on the real tree),
  and into each of the other 28 the site's translation of every app text whose English is a site string, except
  words with another meaning there ("OK" is a made-up person's initials on the site, "Low" and "Medium" severities of
  the changelog, "Desktop", "Windows" and "Downloads" platforms and a page). These are the only sources taken
  without a reader: 35 texts a language today.
- `export --lang de [--out FILE] [--all]`: the texts de lacks, each with its keys (client, key, file, comment,
  nearby keys, the English as the client writes it), its placeholders in each client's syntax, `plural` with the
  CLDR categories de needs (and Qt's forms for the desktop), length notes from the comments ("short, as 5 min"),
  the glossary terms it holds with de's word where there is one, the Russian, Arabic and Chinese translations, the
  inherited de text to read again, and `wire` for words that travel in messages. It lists too a count the TM holds
  without every plural form de needs (CLDR's on iOS and Android, on the desktop those of Qt's forms the language
  tells apart), as when the English of a text already translated becomes a count: `lacks` names the forms,
  `translation` what the TM holds. A count of `plural_free` (rule 3) is whole with one text.
- `import --lang de`: writes de's `de.lproj/Localizable.strings`, `.stringsdict` and `InfoPlist.strings`, the files of
  `values-de/` that mirror the English ones, and `translations/de.ts` with no unfinished mark on a translated message
  (an untranslated one stays unfinished and empty, as lupdate writes it). Each placeholder is written as the English
  spells it, numbered where the translation changes the order. A plural on iOS is one variable whose forms are whole
  texts (Foundation formats them, reordered arguments too; tried on macOS), and its form for "other" also goes into
  `Localizable.strings`, as the files of English, Russian and Arabic hold a count; on Android the items of
  `<plurals>`; on the desktop Qt's forms in Qt's order. A translation that drops or invents a placeholder, or breaks the house rule,
  is left out and named. `--check` compares instead of writing.
- `check`: every language written from its TM still matches it and holds every plural form its counts need
  (design/check.sh); it warns, without failing, about the texts and keys of a TM that no client uses any more, and
  about counts without their forms in a language not written yet. `status`: how much of each language the TM holds.
- `prune --lang de [--out FILE]` (or `--all`): removes from tm/de.json the texts (with their `from`), keys and
  `same_as_english` entries that no client uses any more, such as those a string removed from the English leaves
  behind, prints each, and keeps a copy of them in FILE.

**A batch of languages.** For each language: its glossary row first (the 53 app terms), read by its reader; then
`tm.py export`, translated text by text into `tm/<code>.json` (an inherited text read again and taken, or written
anew); the plural forms; the exceptions; then `tm.py import`; the language in `offered.json` for the three clients
and `gen_language_lists.py`; `design/system/build.py` and `khandaq-desktop/tools/gen-design-tokens.py`, which write
its theme and background names only once it is offered; and, for a right-to-left language,
`android_our_words_direction.py` AFTER build.py, as its overlay covers the names build.py writes into `values-<code>`
too (the brand pattern "Khandaq" starts with a Latin word). The language is done when
`check_app_languages.py --lang <code>` prints no gap and `tm.py check` passes. The language is offered once batch 0
has wired the lists.

| Batch | Languages | Why together |
|---|---|---|
| 1 | tr, id, ms, ur, fa | the owner's order after English, Russian and Arabic; two right-to-left languages shake out the mirroring of batch 0 |
| 2 | hi, bn, uz, kk, ky, tg | Devanagari and Bengali; Cyrillic and Latin Turkic |
| 3 | az, tk, uk, bs, sq, fr | Ukrainian and Bosnian bring the plural forms of few and many |
| 4 | de, es, pt, it, nl, sw | the languages with the most inherited strings to read again |
| 5 | am, so, ha, ps, ja | Ethiopic and Japanese, the last right-to-left language |

### How a batch is verified

1. The checker, with no gap for the batch's languages, and `--since origin/master` with nothing stale.
2. A native-reader pass by a second agent per batch, which has not translated it: every string of the language in
   its context (key, comment, the English next to it), against the glossary; it reports what reads wrong, too long
   for its place, too familiar or too formal, and approves the exceptions.
3. Shots of three key screens per client (the chat list, a conversation with a reply and a file, Settings) in a
   right-to-left language of the batch and in one of a script other than Latin (batch 4 has neither: German and
   Swahili, for the longest words), each looked at: nothing cut, nothing left in English, mirrored where it should
   be, digits as decided. The desktop's offscreen shots add the app's faces before a test draws anything, as the app
   does at its start: in Qt 5.15 on macOS a face resolved before `QFontDatabase::addApplicationFont` stays a system
   face for a while after it (test_airlistview drew Latin names in Helvetica when other functions ran first;
   follow-ups, 09.12.2026).

### How many strings

28 languages are to be translated (the set less English, Russian, Arabic and Chinese). By key it is **141,487 keys**,
some 725,000 English words (iOS 42,438, Android 55,296, desktop 43,333, tokens 420). Through the translation memory
it is **84,840 texts** (3,030 a language: 3,065 less the 35 the site gives), some 500,000 words; the strings no code
reads, once removed, take some more off. Besides that, 6,913 inherited strings in 14 of the 28 languages are read
again, and 87 faults and missing keys of Russian, Arabic, Chinese and English are fixed (section 2.6).

## 7. Decisions (coordinator 07.12)

1. Languages outside the set are not offered, as today; their files stay in the repository, not shipped and not
   counted, for the five languages the owner has still to name. The files of languages in the set are seeds: their
   strings reach the TM only after a reader has read them again (section 1).
2. Portuguese is Brazilian, as on the site, in the plain `pt` folders and files of every client.
3. "Air" stays translatable, a theme name; the brand words are Khandaq and ID, with Arabic's "معرّف" (rule 5).
4. Digits: the current CLDR default numbering system of each language, the same in the three clients, Arabic
   excepted: ar `arab`; fa and ps `arabext`; bn, ur, hi and the rest `latn` (section 2.5, design/DESIGN.md).
5. Words on the wire: no word today's clients do not recognise; a client in any other language writes the English
   form, and every receiver shows its own words (section 2.2).
6. Fonts: the `.deb` recommends `fonts-noto-core` and `fonts-noto-cjk`; no Noto bundled; Urdu stays Naskh on the
   desktop for now (section 2.3).
7. Strings no code reads are removed before translating, proven beyond the name, one commit a client (batch 0).
8. The batches as proposed, batch 0 first, the languages alongside it through the translation memory (section 6).
9. The gate: a language offered by a client is whole there; the faults the four languages had when the gate came wait
   in `open_faults.json`, which only shrinks (section 5).
10. The default status "Khandaq is Tox" stays English in every language (section 2.6).

## 8. Open points

1. Android folds Indonesian into `in`, the code `java.util.Locale` keeps; the checker looks for `values-in`. That
   `values-in` is chosen on every supported Android version is to be seen on the emulator in batch 1.
2. The fonts of the phones for Amharic, Bengali, Hindi and Japanese are assumed from the systems, not yet seen.
3. The old TRIfA picker of the maintenance screen (`SelectLanguageActivity`) listed 15 languages; it went with that
   screen (26.12.2026).
4. Digits of Bengali, decided (coordinator 07.12): the ICU of macOS 27 (ICU 78) gives Bengali 0 to 9 by default, not
   `beng`, so bn is `latn`: the data wins over the first guess. Arabic stays `arab` although CLDR now gives Arabic
   without a region 0 to 9, as the apps already show Arabic-Indic digits (section 2.5).
5. The names of the design tokens are in the TM (client `tokens`); `tm.py import` does not write
   `design/system/tokens.json`, which keeps the four: `build.py` takes the names of the other languages from the TM
   (batch 0), rerun after each language commit (coordinator 07.12).

## 9. The five languages of 09.12.2026

The owner wrote 37 languages on 06.12.2026 and, asked which five more, left the choice to the coordinator on
09.12.2026 ("да давай делай все"). They are Kurdish in Kurmanji, Punjabi in Shahmukhi, Sindhi, Uyghur and Yoruba,
after Japanese in the set, in that order. Everything above holds for them; this section names what is their own.

| Code | Language | Native | Dir | Digits | Plural (CLDR) | Qt forms | Flag | iOS | Android | Desktop | Site |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `ku` | Kurmanji Kurdish, Latin | Kurmancî | ltr | latn | one, other | 2 | none | `ku.lproj` | `values-ku` | `ku.ts` | `/ku/` |
| `pnb` | Shahmukhi Punjabi, Arabic | پنجابی | rtl | arabext | one (0, 1), other | 2 | pk | `pa-Arab.lproj` | `values-pa-rPK` | `pa_PK.ts` | `/pnb/`, hreflang `pa-Arab` |
| `sd` | Sindhi, Arabic | سنڌي | rtl | arab | one, other | 2 | pk | `sd.lproj` | `values-sd` | `sd.ts` | `/sd/` |
| `ug` | Uyghur, Arabic | ئۇيغۇرچە | rtl | latn | one, other | 2 | none | `ug.lproj` | `values-ug` | `ug.ts` | `/ug/` |
| `yo` | Yoruba, Latin | Yorùbá | ltr | latn | other | 1 | ng | `yo.lproj` | `values-yo` | `yo.ts` | `/yo/` |

**Punjabi's codes** (decided, coordinator 09.12.2026). No locale of the platforms is named `pnb`, as measured: the ICU
of macOS 27 (ICU 78) falls back to the default locale, Foundation reads it as Lahnda (`lah`) without data, so dates
came in the language of the process, and Qt 5.15 makes `QLocale("pnb")` the C locale. CLDR's locale of the language is
`pa_Arab` (`pa_Arab_PK`): months in Shahmukhi, Extended Arabic-Indic digits, `one` for 0 and 1. iOS names it
`pa-Arab` (the identifier `pa-Arab_<region>` formats as it should). Android names it by its region, `pa-PK`: Lingver
1.3.0 stores a locale's language, country and variant, not its script, so `pa-Arab` would come back after a restart as
`pa`, which is Gurmukhi and has no resources here. The desktop names it `pa_PK`, which Qt reads as Punjabi in Arabic
script, right to left. The set, the translation memory, `offered.json` and the site's path keep `pnb`; the site's
hreflang and `lang` are `pa-Arab`, the tag search engines and browsers know. Those clients' lists are generated with
their names (`gen_language_lists.py`, `build.py`, `gen-design-tokens.py`).

**The system's language.** The rule of section 2.1: `pnb` answers `pa-Arab`, `pa-Aran` and `pa-PK` and never
Gurmukhi; `ku` never answers `ku-Arab`, Windows' Central Kurdish; `sd` never `sd-Deva`.

**Fonts** (section 2.3). Kurmanji and Uyghur are drawn whole by the brand faces, Punjabi too, in Naskh like Urdu.
Yoruba's `ṣ Ṣ ǹ ḿ` come from another face, as Hausa's hooked letters do. Sindhi is the one that needs a change: IBM
Plex Sans Arabic does not join its kaf and its noon, so our own words in a Sindhi interface take Noto Naskh Arabic,
which every client carries (`cascade.naskh-first`, design/DESIGN.md, decided by the coordinator 09.12.2026: A1; on
Android the times, the edited mark and the forward line, as its type styles draw people's names too);
people's words keep the person's choice in every language.

**Flags** (decided, coordinator 09.12.2026). Only the site's picker shows flags (the apps' pickers show the names).
A language with one home has its country's: `pk` for Punjabi in Shahmukhi and for Sindhi, which are written in
Arabic script in Pakistan, as Urdu; `ng` for Yoruba, as Hausa. Kurdish has none: it is spoken in Turkey, Iraq, Iran
and Syria, and any one of their flags would be a state's claim on it. Uyghur has none: the flag of the one state it
lives in would speak for its speakers, many of whom would not choose it. A language without a flag (`"flag": null`)
shows a neutral mark in its place, a globe in a flag's box (`scripts/build-site-languages.py` `NO_FLAG`).

**The system's own words.** No Apple system and no Android has an interface in these five; Windows has interface
packs for Punjabi (Arabic), Sindhi, Uyghur and Yoruba. A text naming a system screen keeps the English path in one
pair of quotes, as for the languages before (the translators' brief).

**The plan**, as for the 28 (section 6), the five at once:

1. this contract and its tools: the set, the digits, the codes, the rule of the system's language and its vectors,
   `naskh-first`;
2. the clients: the rule of the system's language, Punjabi's names in their tables, Sindhi's own words in Naskh, each
   with a red run and a green one;
3. one translator a language: the site's catalog first (390 strings), then the translation memory (2,660 texts a
   language), which the site's words seed; then a second reader a language, who has not translated it;
4. the site in the five languages, one commit;
5. the apps, one commit a language (section 6, "A batch of languages"), with the right-to-left overlay of Android for
   pnb, sd and ug;
6. the suites of the three clients, and shots of each client in each of the five.

None of the five is a language the agents read with the confidence of a native speaker: each needs a native reader
before the owner relies on it, as Kurmanji, Shahmukhi, Sindhi, Uyghur and Yoruba readers know their words for the
app's terms best.
