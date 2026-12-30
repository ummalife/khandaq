# Names: one contract for every Khandaq client (v2)

Version 2, 01.12.2026: digits, and a hyphen or an apostrophe between two letters (the owner's decision
of that day). Version 1, 30.11.2026, was written against master `5ecca70f` after an audit of every
place a name is typed, stored and shown on the desktop, Android, iOS and our servers. The data and the reference
implementation live in [`tools/names/`](../tools/names/):

| File | What |
|---|---|
| `docs/NAMES.md` | this document |
| `tools/names/name_vectors.json` | 316 vectors: 224 names (10 of them raw Tox bytes, 1 as UTF-16 units), 12 group/file display texts, 16 mention handles, 64 pairs of names told apart (§5.5) |
| `tools/names/name_vectors_check.py` | the reference implementation (Python 3.13, `unicodedata` + `re`, Unicode 15.1.0 tables embedded); `python3 -I tools/names/name_vectors_check.py` checks every vector, `--show TEXT` prints what each function returns |
| `tools/names/name_char_classes.json` | 2 458 ranges: class (and script) of every code point, from `--emit-table`; every client embeds it (§2) |
| `tools/names/build_name_vectors.py` | writes `name_vectors.json` from hand-written expectations; refuses to write while the reference disagrees |
| `tools/names/name_fuzz.py` | property checks over every code point and random mixes (idempotence, "cleaned passes validation", ...) |
| `tools/names/gen_name_tables.py` | regenerates the tables embedded in the reference from a Unicode Character Database release (Scripts.txt, DerivedCoreProperties.txt, PropList.txt, emoji/emoji-data.txt of the release Python's `unicodedata` uses) |

The words MUST / SHOULD are used as usual. Where this contract and the reference disagree, the
reference plus the vectors win and the contract gets fixed.

### Decisions taken for v2 (01.12.2026)

- **Digits are allowed, as the owner decided on 01.12.2026**: any decimal digits (`\p{Nd}`), in a word
  with letters or as a word of their own, while the name has at least one letter: "Ali92", "Ali 92",
  "علي٣" are names, "1234" is not. Superscripts, circled numbers, Roman numerals and fractions
  (`\p{No}`, `\p{Nl}`) stay out, as in v1.
- **One digit system per name.** "Ali 92 ٣" is an error when typed; in a name from someone else the
  digits of the system most digits belong to stay. U+0663 and U+06F3 look alike and are two systems.
- **A digit belongs to its script, as a letter does** (only the ASCII digits are neutral). "علي92" is
  one word; "G০০gle" with the Bengali zeros, which look like a Latin o, mixes scripts and is handled
  as "Gοogle" with a Greek omicron is. Otherwise digits would have opened the look-alikes the rule
  of scripts closes. A word of its own keeps its digits: "Ali ٣".
- **A hyphen or an apostrophe is allowed between two letters of one word**, as the owner decided on
  01.12.2026: U+002D, U+2010, U+0027 and U+2019, "Анна-Мария", "O'Brien", "al-Qurashi". Anywhere else
  they are what they were: an error when typed, a separator in a name from someone else. Their
  class stays `P`; all other punctuation is as before.
- **They are kept in the ASCII form**: U+2010 is stored, sent and shown as U+002D, U+2019 as U+0027.
  The two forms look alike; kept apart, "Анна‐Мария" would pass for "Анна-Мария" without the key next
  to it (§5.5). v1 showed both as "Анна Мария".
- **Styled digits fold like styled letters**: full-width, mathematical and segmented digits are class
  `C`, an error when typed and the ordinary digit in a name from someone else.
- **Names are compared by what they look like, not letter by letter** (§5.5), since digits made a new
  kind of twin: "0leg" beside "Oleg", "3ахра" beside "Захра". Only the comparison changes.

### Decisions taken for v1

- ~~Letters only~~: replaced by v2 above.
- **Zero-width joiners (ZWNJ, ZWJ) are invisible characters** and are refused in names, even where
  Persian or Sinhala spelling uses them; the letters stay, only the joiner goes.
- **The fallback label** for a name that cleans to nothing uses the last 6 hex digits of the key, as
  the clients already do (§5.2). The `#` and hex digits there are a label drawn by the app, never a
  name.
- **A legacy own name is never changed silently** (§3.5): the person gets a banner and decides.
- **64 code points** is the new length limit next to Tox's 128 bytes.
- **The demo contact stops putting member names into group messages** (§10).
- **iOS mirrors key → cleaned name into the shared keychain** for the push extension (§9), the way
  the sound settings are mirrored.

---

## 0. The threat model in one paragraph

Tox has no name server. `tox_self_set_name` / `tox_group_self_set_name` put up to 128 bytes of
anything on the wire, toxcore checks only the length, and every receiver gets those bytes. Every
client also joins the public **Khandaq Community** group on its own (`CommunityAutoJoin`,
`KhandaqCommunity.swift:67`), so a stranger's name reaches every new user without being a contact.
"Bypassing the API" therefore means "a modified client", and **the server-side check is the
receiving client**: a name from anybody else is untrusted input at every place it enters. Our own
client checks what the person types so that our users never send bad names, but nothing depends on
that check.

## 1. What a "name" is in Khandaq

| Kind | Who sets it | Wire | Limit | Rule of this contract |
|---|---|---|---|---|
| Display name (profile) | the person | `tox_self_set_name` | 128 B (`TOX_MAX_NAME_LENGTH`) | §3 own, §5 incoming |
| Name in one group | the person | `tox_group_self_set_name`, `tox_group_join` / `_new` / `_invite_accept` | 128 B | §3 own, §5 incoming |
| Local alias of a contact | the person, this device only | none | — | §3 own (kind `display`) |
| Name in a history-sync packet (0x02 text, 0x03 file, signed v2 too) | the sender, **unsigned** | 25 B at offset 48 | 25 B | §5 incoming, §9 |
| `n` in an encrypted push preview | the sender | `docs/PUSH_PREVIEWS.md` | 48 chars (24 when large) | §5 incoming, §9 |
| Name in a reply header `[KQ|id|tail|ts|name]` | the sender | message text | — | §5 incoming, §9 |
| @handle in `[KQ|m|<key>:<handle>;…][KQ/m]` | the sender | message text | — | §4 |
| Group name / topic | founder / moderator | `tox_group_new`, topic | 48 B / 512 B | rules unchanged; display only, §8 |
| File name | the sender | `tox_file_send`, NGC file packets, 0x03 | 255 B | display only, §8 |
| Desktop/iOS profile (folder) name | the person | none (local) | — | out of scope, except where it becomes the Tox name (§3.4) |

**There is no username / handle the person chooses.** The @handle is derived from the member's name
(DESIGN-group-contacts-private-mentions.md §3). `validate_own_name(text, "username")` (= the display
rule without spaces) is defined so a future username uses the same rule; today it is used by nobody.

## 2. Character classes

Every rule below works on Unicode code points after NFC, classified by `classify(cp)` in the
reference. The order of the tests is part of the contract:

| # | Test | Class | In an own name | In an incoming name |
|---|---|---|---|---|
| 1 | U+0020 | `_` space | single, between words | word separator |
| 2 | Default_Ignorable_Code_Point (ZWSP, ZWNJ, ZWJ, LRM/RLM, U+202A–202E, U+2060–206F, U+FEFF, U+00AD, U+034F, U+115F/1160, U+3164, U+FFA0, variation selectors, tags, …) | `I` invisible | error `invisible` | removed |
| 3 | White_Space (tab, LF, CR, U+0085, NBSP, U+2000–200A, U+2028/2029, U+3000, …) | `W` | trimmed at the ends, else error `space` | word separator |
| 4 | Cn (unassigned): Extended_Pictographic → `E`, else `U` | `U` / `E` | `unsupported` / `emoji` | removed / separator |
| 5 | Co, Cs, U+FFFD | `U` | error `unsupported` | removed |
| 6 | Cc, Cf | `I` | error `invisible` | removed |
| 7 | Zs, Zl, Zp | `W` | as 3 | as 3 |
| 8 | not L/M/N and Extended_Pictographic ∪ Emoji_Modifier ∪ Regional_Indicator | `E` emoji | error `emoji` | separator |
| 9 | \p{Nl}, \p{No} | `N` other number | error `digit` | separator |
| 10 | \p{P} | `P` | error `punctuation`, but a connector (below) between two letters | separator, but a connector between two letters |
| 11 | \p{S}, \p{Me} | `S` | error `symbol` | separator |
| 12 | L/M/Nd whose decomposition type is font, wide, narrow, circle, square, super, sub, small, vertical, fraction, initial, medial, final, isolated — or `<compat>` inside U+FB00–FB4F | `C` styled | error `compat_char` | replaced by its NFKC, then classified again |
| 13 | \p{L} | `L` letter (+ script) | allowed | kept |
| 14 | \p{Nd} | `D` digit (+ script) | allowed, one system in a name | kept, one system in a name |
| 15 | \p{Mn}, \p{Mc} | `M` mark (+ script) | after a letter only | kept after a letter |

Notes on choices:

- `<compat>` is NOT folded in general: Thai SARA AM (U+0E33) and Lao AM are `<compat>` and are
  ordinary letters (vector `thai-sara-am`). Whole-string NFKC is therefore never applied.
- Variation selectors and U+034F are nonspacing marks; they are caught by test 2 before "a mark
  after a letter" could let them through (vectors `variation-selector-on-letter`,
  `combining-grapheme-joiner`).
- U+3164 HANGUL FILLER is a letter (Lo) that draws nothing — the classic "blank name". Test 2
  catches it.
- **Script** = the Unicode Script property (Scripts.txt), not Script_Extensions. `Common` and
  `Inherited` are neutral. One word may use one script, or one of three sets:
  Japanese {Han, Hiragana, Katakana}, Chinese {Han, Bopomofo}, Korean {Han, Hangul}. Letters, marks
  and digits count. The script of the ASCII digits is Common; every other system has a script of
  its own (U+0660–0669 and U+06F0–06F9 are Arabic).
- A name must contain at least one letter. Every part (next note) that has letters must contain at
  least one of a non-neutral script: a word of only `ー`, `ʼ`, `ـ` is a `symbol` error / is
  dropped, and a mark's script does not stand in for it. A word of digits alone is fine.
- **Connectors**: U+002D, U+2010 (both → U+002D), U+0027, U+2019 (both → U+0027). A connector is kept
  only between two letters: the one before it may carry marks, the next code point is class `L`. It
  joins two *parts* of one word. A digit, a space, the edge of the name or another connector beside
  it makes it ordinary punctuation.
- **Digit system** = the ten consecutive code points 0–9 a digit belongs to. Every class-`D` range of
  the table is exactly one system, zero first: the first code point of the range names the system.
  Digits whose decomposition is styled are class `C`, not `D`.
- A mark on a digit is not kept (own name: `mark_without_letter`), so a keycap sequence is never left.

**How a client gets the classes.** Platforms disagree on Unicode versions (Qt 5.15: 13.0; Android
API 26: ICU 58 = Unicode 9; iOS 15: 13/14) and iOS has no public Script API. Every client MUST
embed `name_char_classes.json` (generated code or an asset; regenerate with
`python3 -I tools/names/name_vectors_check.py --emit-table PATH`) and classify by table lookup, not by
`Character.getType` / `QChar::category` / `Unicode.Scalar.Properties`. Then all three clients
classify identically, whatever OS they run on. Only NFC and the NFKC of a single class-`C` code
point come from the platform (`QString::normalized`, `java.text.Normalizer`,
`precomposedStringWithCanonicalMapping` / `precomposedStringWithCompatibilityMapping`); both are
stable for the code points the vectors use. Iterate by code points (Java `codePoints()`, Qt
`toUcs4()`, Swift `unicodeScalars`), never by UTF-16 units.

## 3. Own name (what the person types)

### 3.1 Algorithm — `validate_own_name(text, kind)`

1. NFC. Remove leading and trailing characters of class `_` or `W` (silently: a pasted trailing
   newline or NBSP is not an error).
2. Empty → `empty`.
3. Markup: `<`, `>`, `&name;`, `&#123;`, `&#x1F;`, or `javascript:` / `vbscript:` (any case,
   spaces before the colon) anywhere → `markup`.
4. Left to right, the first code point that breaks a rule decides:
   - `_`: kind `username` → `username_space`; the previous code point also `_` → `double_space`;
   - `W` → `space`; `I` → `invisible`; `U` → `unsupported`; `N` → `digit`; `E` → `emoji`;
     `S` → `symbol`; `C` → `compat_char`;
   - `P` → `punctuation`, unless it is a connector with a letter (or its mark) before it and a letter
     (class `L`) right after it;
   - `M` not after a letter or mark → `mark_without_letter`; a 5th mark after one letter, or the
     same mark twice in a row → `too_many_marks`.

   Then every connector takes its ASCII form.
5. The whole name: no class-`L` code point at all → `no_letter` (so "1234" is told that a letter is
   missing, whatever else its digits are); two digit systems → `mixed_digits` (param: the first
   digit that is not of the first digit's system).
6. Each word (split on U+0020), in order: a part (split on connectors) that has letters, none of a
   non-neutral script → `symbol` (param: its first letter); scripts of the word's letters, marks and
   digits outside one allowed set → `mixed_script` (param: the word).
7. More than **64 code points** or more than **128 UTF-8 bytes** → `too_long`, param `remove` =
   how many code points must go from the end to fit both.

Valid → `normalized` is exactly what goes to `tox_self_set_name` / `tox_group_self_set_name` and
into storage.

Limits: 128 bytes is Tox's and what every client already enforces (desktop `Air::nameLimitBytes`,
iOS `kOCTToxMaxNameLength`, Android `AirUtf8Limit` / `truncateUtf8(128)`); 64 code points is new and
caps Latin/Cyrillic at a sane length (Cyrillic hits both at 64; Devanagari and Han hit 128 bytes at
42 letters). Minimum: one letter.

### 3.2 Error texts

Shown as plain text. Inserted values (`{char}`, `{word}`) are wrapped in FSI U+2068 … PDI U+2069.
`{remove}` and `{max}` are numbers. Params `codepoint` (e.g. `U+202E`) are for logs/QA, not shown.

| code | ru | en |
|---|---|---|
| `empty` | Введите имя. | Enter a name. |
| `too_long` | Имя слишком длинное. Сократите его на {remove} зн. | The name is too long. Shorten it by {remove} character(s). |
| `markup` | HTML и код в имени запрещены. Оставьте только буквы и цифры. | HTML and code are not allowed in a name. Use letters and digits only. |
| `digit` | Этот числовой знак в имени запрещён: «{char}». Используйте обычные буквы и цифры. | This number sign is not allowed in a name: “{char}”. Use regular letters and digits. |
| `punctuation` | Дефис и апостроф можно ставить только между буквами, другие знаки препинания запрещены: «{char}». | A hyphen or an apostrophe can only stand between two letters; other punctuation is not allowed: “{char}”. |
| `symbol` | Символы в имени запрещены: «{char}». Оставьте только буквы и цифры. | Symbols are not allowed in a name: “{char}”. Use letters and digits only. |
| `emoji` | Эмодзи в имени запрещены. Уберите их. | Emoji are not allowed in a name. Remove them. |
| `space` | Между словами можно ставить только обычный пробел, без табуляции и переносов строки. | Separate words with a regular space only, not with tabs or line breaks. |
| `double_space` | Между словами можно ставить только один пробел. | Use a single space between words. |
| `invisible` | В имени есть невидимые символы. Удалите их или наберите имя заново. | The name contains invisible characters. Delete them or type the name again. |
| `unsupported` | В имени есть неподдерживаемый символ. Наберите имя заново. | The name contains an unsupported character. Type the name again. |
| `mark_without_letter` | Знак ударения или огласовки должен стоять после буквы. | An accent or vowel mark must follow a letter. |
| `too_many_marks` | Над одной буквой слишком много знаков: оставьте не больше {max} разных. | Too many marks on one letter: keep at most {max} different ones. |
| `compat_char` | Используйте обычные буквы и цифры вместо стилизованных: «{char}». | Use regular letters and digits instead of styled ones: “{char}”. |
| `mixed_script` | В слове «{word}» смешаны алфавиты. Наберите каждое слово одним алфавитом. | The word “{word}” mixes alphabets. Type each word in one alphabet. |
| `no_letter` | В имени должна быть хотя бы одна буква. | A name needs at least one letter. |
| `mixed_digits` | В имени смешаны цифры разных письменностей: «{char}». Наберите все цифры одинаково. | The name mixes digits of different writing systems: “{char}”. Type all digits the same way. |
| `username_space` | В имени пользователя не должно быть пробелов. | A username cannot contain spaces. |

`ar` and `zh` strings follow the same meaning; the vectors pin ru and en verbatim.

### 3.3 Where it MUST run

Every path that sets an own name, in the UI **and** in the core/wrapper that calls toxcore (the core
refuses an invalid name; the UI never sends one):

- desktop: `AirYouPage::commit` (airyou.cpp:743), `LoginScreen` new profile (loginscreen.cpp:839 →
  profile.cpp:328), `commitSelfName` (airgroupdossier.cpp:776), alias (chatform.cpp:319), legacy
  groupwidget.cpp:228; core: `Core::setUsername` (core.cpp:2408), `Core::setGroupSelfName` (:3083),
  `applyGroupSelfName` / `groupSelfNameFor` (:2326, :2216), `Core::createGroup` (:5686, the self
  name part).
- Android: `AirFirstLaunchActivity.cleanName` (309, 837, 1013), `CreateProfileActivity.java:46`
  (today: no byte limit at all), `ProfileContentFragment.commitName` (736) / `saveProfileChanges`
  (1682), GroupInfoActivity.java:1146-1153, `HelperGroup.sync_self_display_name_to_all_groups`,
  `apply_group_self_display_name` (2746), `get_group_peer_join_name` (2833, 9325),
  TrifaToxService.java:1286-1294.
- iOS: `AirFirstNameController.keep` (AirFirstLaunch.swift:722), `ProfileMainController.commitName`
  (174-183, 783), `GroupInfoController.save(.selfName)` (557-560, 681-688), `GroupJoinHelper.peerName`
  (45-53), `KhandaqCommunity.swift:187`; objcTox `setUserName` / `setGroupSelfPeerName`
  (OCTSubmanagerGroupsImpl.m:1923-1945); local alias (TextEditController →
  OCTSubmanagerObjectsImpl.m:60-74, today no trim and no limit).

The field shows the error under it while typing (debounced) and disables Save while invalid; it
never rewrites what the person typed, except that `normalized` (edges trimmed, NFC, connectors in the
ASCII form) is what is saved.

### 3.4 Implicit own names

- iOS uses the profile folder name as the Tox name when the name is empty (LoginCoordinator.swift:331,
  AppCoordinator.swift:430). Use `sanitize_incoming_name(folder)`; set it only when non-empty.
- Default group peer names ("Khandaq") are valid as they are.
- Android JNI: `tox_group_join`, `tox_group_new`, `tox_group_invite_accept` (jni-c-toxcore.c
  7431-7445, 8976-8984, 9071-9085, Android branch) pass the name through `GetStringUTFChars`, i.e.
  **modified UTF-8**: anything outside the BMP goes out as 6-byte CESU and the 128-byte check is
  done on the wrong bytes. MUST use `jni_get_java_utf8_bytes` as `tox_self_set_name` already does.
  (With the new rule an own name has no emoji, but group names still can, and legacy names exist.)
- Since 0.2.111 the rest of a group's text goes the same way: the password (set, join, invitation taken)
  and every message and private message of a group reach toxcore as the UTF-8 bytes Java makes
  (`GroupTextBytes`, `jni_get_java_bytes`), no longer through `GetStringUTFChars`, which the JNI contract
  makes modified UTF-8. Android 13's runtime gave the 4 bytes of an emoji there all the same (an emulator,
  13.12.2026: the Mac peer got `f09f9880 f09f958c` for 😀🕌 before and after the change); other versions
  were not checked. What comes in was never touched: the callbacks hand Java the bytes (`safe_string`).

### 3.5 A legacy own name that breaks the rule

At start-up and when the profile screen opens, each client checks the profile name and each
per-group self name with `validate_own_name`. On a failure:

- a non-blocking banner on the main screen: «Ваше имя содержит недопустимые символы» / “Your name
  contains characters that are not allowed”, with **Исправить / Fix**;
- Fix opens the name editor pre-filled with `sanitize_incoming_name(old)` — what updated clients
  already show to others — and the error of the old name under it; nothing is saved until the person
  taps **Сохранить / Save** (an empty suggestion = an empty field and the `empty` error);
- the banner comes back on every start until the name passes; it can be closed for the session.

The test is the verdict, not a comparison with `normalized`: a stored "O’Brien" passes as it is. A
name v1 refused only for its digits, hyphen or apostrophe passes v2, so its banner goes by itself.

**Nothing changes silently, and what goes out stays as it is until the person saves.** toxcore
keeps announcing the stored self name to every friend on every connection; the client does not
replace it, and new groups, push previews and history packets keep using it as today (with today's
truncation). Reasons:

1. Every updated receiver already cleans whatever it gets (§5), so sending a cleaned name would
   protect only old clients — and those are exposed to every attacker's raw name anyway; a legacy
   name of our own user is not the threat.
2. A silent rename desynchronises what the person sees from what others see and breaks the rule
   "without losing data / without silent changes": the cleaning can drop letters (mixed scripts),
   and only the person can say what the name should be.
3. One code path: the outgoing name is always the stored self name; it changes only by the
   person's action.

Locally the client shows its own legacy name through the same display path as every other name
(§5), i.e. cleaned, so the person sees what updated contacts see.

## 4. Mentions (@handle)

- A client derives handles from **cleaned** names: `mention_handle(clean, key)` = the name with every
  space and every connector as `_` ("Анна-Мария" → `Анна_Мария`, "O'Brien" → `O_Brien`, the handles v1
  made of these names); empty → `u` + first 8 hex of the member key; a handle two members share
  keeps §3's `_` + 4 hex suffix, and takes `_` + 8 hex when the first 4 hex of their keys are
  alike too (every client since #221, 26.11.2026, so released clients send it). (Nothing else of a
  cleaned name falls under §3's other rules.)
- A received `[KQ|m|<key>:<handle>]` entry is used only if `<key>` is 64 hex AND
  `incoming_handle(handle)` returns a value (NFC; 1–64 code points; only classes `L`, `M`, `D` and
  `_`) AND it equals the handle this client derives for that key's member. Otherwise the entry is
  ignored and `@…` stays plain text. Whether a message mentions us takes a little more
  (docs/DESIGN-group-mentions-hidden.md section 1): as a handle of ours, with our key in the block
  and as a token in its words, the handle of our name alone or with `_` and the first 4 or 8 hex of
  our own key, as a device that lists other members than this one derives another of them. Today
  the desktop takes those three with every key (`Air::knownMentions`), and iOS asks no handle of an
  entry with our key when it tells whether a message mentions us (`AirGroupTranscript.mentionsMe`).

## 5. A name from somebody else

### 5.1 Algorithm — `sanitize_incoming_name(raw)` (never fails)

1. Bytes → UTF-8 with U+FFFD for every invalid sequence (a cut at 25 bytes, overlong `C0 BC`, CESU
   surrogates, …). Never stop at NUL (desktop `QString::fromUtf8(QByteArray)` does, toxstring.cpp:86:
   "Alice\0<b>…" shows as "Alice" there and as the whole string elsewhere).
2. NFC; each class-`C` code point → its NFKC; NFC again. What comes out is classified anew: a styled
   digit is a digit.
3. Parts = runs of `L`/`M`/`D`. `_`, `W`, `N`, `P`, `S`, `E` end a part (two of them in a row have an
   empty part between them); `I`, `U` and what is still `C` are removed without ending it. Remember
   whether it was a connector that ended it.
4. Per part: marks only after a letter, ≤ 4, never the same twice in a row; keep the letters (with
   their marks) of the dominant script set — most letters wins, a tie goes to the set of the first
   letter, then single scripts in order of appearance before the Japanese/Chinese/Korean sets —
   and drop the others, and the digits of other scripts with them (digits do not vote); a part
   without a letter of a non-neutral script keeps only its digits; then NFC and the mark rule again
   until neither changes anything. Then, over the whole name: if digits of more than one system are
   left, only those of the system with the most digits stay (of equals, the one that comes first);
   NFC and the mark rule again.
5. Put the non-empty parts together: with the connector (ASCII form) when the part right before is
   not empty, exactly that connector stood between the two, it stands between a letter (with its
   marks) and a letter, and the scripts of the whole word so far and of this part still fit one
   allowed set; with a single space otherwise. No class-`L` code point left → `""`.
6. Over 64 code points / 128 bytes: cut before the first letter (with its marks), digit, connector or
   space that does not fit, and do steps 3–5 again on what is left.

A connector that mixes scripts therefore separates, as in v1 ("Анна-Maria" → "Анна Maria"), and no part
is lost for the sake of the hyphen.

Guarantees (checked by the vectors and `name_fuzz.py` over every code point and 100 000 random
strings): the result is either `""` or passes `validate_own_name` unchanged; cleaning twice equals
cleaning once; a valid own name comes through unchanged.

### 5.2 Fallback label

`""` → **«Участник #A1B2C3» / “Member #A1B2C3”** for group members, **«Контакт #A1B2C3» /
“Contact #A1B2C3”** for contacts: the last 6 hex digits, upper case, of the member's group key or
the contact's key — the short label every client already uses (desktop friend.cpp
`shortPublicKeyLabel`, Android `HelperFriend.peer_pubkey_short_id`, iOS `OCTShortPublicKeyLabel`).
`#` cannot occur in a valid name, so nobody can name themselves to look like someone else's
fallback (a bare `A1B2C3` could). Shown only; never stored as the name, never sent as a name. The
header line of a forward may say it for an author who has no name of their own (`tools/forwards`):
it is words of that line, and no client takes it for a name, into a profile or anywhere else.

This replaces today's mix: "Peer %u"/"peer"/"Peer \(id)" (iOS), "User"/"Peer %d"/"Unknown"/
"friend #N"/first-8-hex (Android), last-6/first-8/full key/first-12 (desktop). The existing
placeholder rules ("Khandaq", "TRIfA…" → short key) stay, applied to the cleaned name.

### 5.3 Where it MUST run

At every entry, before anything is shown, notified, compared or used as a handle:

- Tox callbacks and getters of friend name, group peer name, peer name at exit, name in a group
  invite (see the per-platform lists in §11);
- names read from the database / Realm / settings / AirLocalStore (rows written before this change
  included — this is why no migration is needed);
- history-sync 0x02/0x03 names, push preview `n`, reply-header names (§9);
- contact offers take the name from the local member list (already so on all three) — that name is
  cleaned like any other.

### 5.4 Store raw, show clean

The database keeps the name **as it arrived** (bytes decoded losslessly, no trimming, no
replacement with placeholders); the model exposes the cleaned name to everything that displays,
notifies, matches or derives (`displayName`), and the raw one only to storage, reports and
diagnostics (`rawNameForStorage` — a name that says it is not for UI). Why this is the safe way
"without losing data":

1. The cleaning is lossy by design (mixed scripts, emoji go). Applied at the reader it loses nothing;
   applied before storage it would lose the original forever, and a better rule later (as v2 did for
   digits and hyphens: names received under v1 show them now) could not bring it back.
2. Rows written before this change, by any older version, are covered the moment the reader cleans —
   no schema change, no migration. Migrations have destroyed profiles in this project before
   (#244; DESIGN-ngc-signed-history-sync.md avoids a Realm migration for the same reason).
3. One choke point (`displayName`) is easier to keep complete than every writer, and a gate (§12)
   can forbid raw reads in UI code; a writer-side filter silently misses the next new writer.
4. The raw value stays available as evidence (reports of impersonation, QA).

Cost: the cleaning runs on every read; it is linear in ≤ 128 bytes — cache per (key, raw) if a list
redraws often.

Existing writers that already change the name (Android `sanitize_group_peer_name`: trim, CR/LF,
"User"; desktop widget.cpp:2227 partial flatten; iOS `OCTShortPublicKeyLabel` stored into
`nickname`) SHOULD stop doing so; what they wrote earlier stays harmless because it is cleaned on
read.

### 5.5 Same name, different person

Cleaning makes look-alikes **equal** (`И\u200Bса` → "Иса"), not different, and anyone may simply
call themselves "Иса". A client MUST therefore never identify a person by name:

- desktop `Group::regeneratePeerList` (group.cpp:127-137) drops a member whose name equals another's
  (`trimmed().toLower()`): the real member vanishes and the impostor takes the name (reproduced).
  Members MUST be keyed by public key only.
- When two members of one group (or two contacts) have the same `shared_name_key`, each MUST be shown
  with ` #A1B2C3` (the fallback key suffix) next to the name.

`shared_name_key(clean_name)` is only compared. It is never shown, stored or sent, and the name, its
handle and its check do not depend on it. A match too many only adds the end of a key to a name.

The end of a key is no part of the name. A line that a member changed their name is written only when
the name they go by shows otherwise than the one the group kept for them, cleaned and without the end of
a key (inbox #138, 04.12.2026). The end of a key that comes or goes as another member of the same name
joins, leaves or renames writes nothing, nor does the same name sent again: toxcore tells of a member's
name each time the member sends it (`handle_gc_nick`), and a client sends it at each join of a group.
The desktop wrote "Islam #9CFE4F changed the name to Islam" and back each time the other Islam went
offline and came back; Android wrote a line for every name sent again.

1. Fold the case of each code point on its own: **simple** case folding (CaseFolding.txt, status C or
   S), without a locale, so the length stays. U+0130 (İ) and U+0131 (ı) are their own forms, ẞ is ß,
   ß is not "ss", a final sigma is a sigma. Platform calls that fold a whole string, or go through
   upper case, differ: Java's `toLowerCase(toUpperCase(cp))` and Swift's mappings take İ and ı to i.
2. NFC.
3. Letters that look like a digit become the digit, whatever their script; a digit becomes the ASCII
   digit it is or looks like. Never a letter to a letter: "Oleg" in Latin and in Cyrillic letters are
   two names, as before.

   | Becomes | From |
   |---|---|
   | `0` | o, Cyrillic о |
   | `1` | i, l, Cyrillic і (U+0456) and ӏ (U+04CF), Arabic ا (U+0627), أ (U+0623), إ (U+0625), آ (U+0622), ٱ (U+0671) |
   | `3` | Cyrillic з |
   | `5` | Arabic ه (U+0647) |
   | `6` | Cyrillic б |
   | the ASCII digit of its value | U+0660–U+0669, U+06F0–U+06F9 (the two are drawn alike) |

4. A connector (§2) becomes a space: "Анна-Мария" and "Анна Мария" are one key.

Pairs of a digit and a letter the Unicode confusables list too, left out on purpose (rare as a name,
or only alike in some fonts): Greek Ο `0` and Ι `1`; Armenian Օ `0` and Յ `3`; Hebrew ו and ן `1`;
Arabic ہ, ە and ھ `5`; Tamil ௧ க, ௨ உ, ௪ ச, ௭ எ, ௮ அ; Malayalam ൪ ർ, ൯ ൻ; Sinhala ෪ ජ, ෫ ද; Gujarati
૨ ર, ૫ પ; Myanmar ၀ ဝ, ၁ ၥ; Balinese, Cham, New Tai Lue and Osmanya pairs; the rare Latin Ƨ `2`,
Ʒ and Ȝ `3`, Ƽ `5`, ȣ `8`; the zeros of other scripts that look like o. Dotless ı and the letters
of other pairs (rn and m) are not digits and are left out as well.

A name that a person gave themselves and that has the key of a word a client shows for whoever uses it
("You", «Вы», «أنت», «你») is the same as the name of the reader: it MUST always be shown with the end of
the key, as if somebody else in the list had it. From 0.3.0; in the line over a quote such a name is no name
(§9).

Where the suffix shows: the list of contacts and the members of a group, in every client. The desktop
shows it wherever a contact or a member is named; over a message in a group Android and iOS show the
name alone for now.

## 6. Showing a name

### 6.1 Plain text only

No name (own or incoming), group name, file name or text containing them is ever parsed as HTML,
Markdown, a link or Khandaq message markup (`[KQ|…]`, mentions, quotes, `khandaq-location:`),
whatever validation said.

| Platform | Use | Never with a name |
|---|---|---|
| Qt | `QLabel::setTextFormat(Qt::PlainText)` on every label that can show user text (CroppingLabel by default); tooltips `Qt::convertFromPlainText(s, Qt::WhiteSpaceNormal)` or `s.toHtmlEscaped()`; `QMessageBox::setTextFormat(Qt::PlainText)`; HTML templates only with `toHtmlEscaped()` per value; `QTextCursor::insertText`; painter `drawText` with `Qt::TextSingleLine`; Linux tray / D-Bus notification body `toHtmlEscaped()`; menu text with `&` doubled; `.arg(a, b)` (multi-arg), never chained `.arg(a).arg(b)` | default `Qt::AutoText` (`Qt::mightBeRichText`), `setHtml`, `QTextDocument::setHtml`, raw `setToolTip(name)` |
| Android | `TextView.setText(String)`; `NotificationCompat` title/text as `String`; `SpannableStringBuilder.append(name)` + `setSpan` by index | `Html.fromHtml`, `WebView`, `Linkify` / `android:autoLink` / `setCustomRegex` / `LinkMovementMethod` on a view that shows a name, the group-message parsers (`GroupMentionHelper.parse`, reply/location parsing, `displayTextForMessage`) on a system line |
| iOS | `UILabel.text`, `NSAttributedString(string:attributes:)`, `UNMutableNotificationContent` title/body, SwiftUI `Text(verbatim:)`; CallKit `CXCallUpdate.localizedCallerName` | `NSAttributedString` with `.html`, `AttributedString(markdown:)`, `Text("\(name)")` (a literal with interpolation is a `LocalizedStringKey` = Markdown), `WKWebView`, `dataDetectorTypes` on a view that shows a name |

### 6.2 Bidi isolation and one line

- Every name, group name and file name put into a sentence or next to other text ("X joined",
  "X: message", "Reply to X", "Remove X?", "File: X", "X, founder") MUST be wrapped as
  `U+2068 FSI` + value + `U+2069 PDI` (`isolate()` in the reference). Android may use
  `BidiFormatter.unicodeWrap`, which isolates too. Verified on Qt 5.15 offscreen: with FSI/PDI the
  text after an RTL/RLO name keeps its order.
- Names are drawn on one line (`Qt::TextSingleLine`, `maxLines=1`, `numberOfLines = 1` for a name
  label); cleaned names have no line breaks anyway, legacy rows and group names may.

### 6.3 System lines

A system line ("X joined / left / is now Y", "X changed the topic") MUST be stored as structure — a
template id plus the member key (and the raw name at that moment, for history) — and composed at
display from the cleaned, isolated name. Never store the composed sentence as message text and never
run message parsing on it. Desktop already stores `system_messages.arg1..4` separately; Android
(HelperGroup.java:6019-6025, `m.text = system_message`) and iOS (OCTSubmanagerGroupsImpl.m:8914-8948,
text in Realm) do not. Legacy rows that already hold a composed sentence: render as display-safe
text (§8), plain, without any parser.

### 6.4 A row nobody confirmed

A row of a group that came through the history and whose author nobody proved names nobody. Since 22.12.2026 its line
says the author it claims and the member that relayed it: «Author? (через Member)» / "Author? (via Member)"
(DESIGN-ngc-signed-history-sync.md section 13).
- The claimed name is the one this device knows for that key: the alias, else the member's own name as this device
  knows it. It is never the 25 bytes the row came with (§9).
- A word for nobody, a word for whoever uses the device (§9), no name, or this device's own key in the group give
  «Автор не подтверждён (через Member)» / "Author not confirmed (via Member)".
- The relayer is named the same way, else by the fallback label of its key (§5.2).
- Each name is isolated on its own (§6.2).
- The claimed name never leaves the bubble: not into the list of chats, a notification, the head of a reply or a
  forward.

Cases: `tools/relayed-rows/relayed_row_vectors.json`.

## 7. Own name shown locally

Through the same display path (cleaned). Profile header, "You" in groups, the name in own
messages: all plain, isolated.

## 8. Group names, topics, file names: display-safe text

The rule of names does not apply (owner: group name rules stay). They are shown through
`sanitize_display_text(raw)`:

- bytes → UTF-8 with U+FFFD dropped; NFC;
- remove bidi controls (U+061C, U+200E, U+200F, U+202A–202E, U+2066–2069), other `I`/`U` code
  points, except ZWJ, ZWNJ, variation selectors, tag characters and Mongolian FVS (emoji sequences,
  Persian, flags need them);
- White_Space runs → one space; trim;
- then plain text + FSI/PDI as §6. An empty result → the client's existing "Group" / "File" label.

File names additionally: the type, icon, "dangerous extension" warning and the name used on disk
come from the display-safe name, so `invoice\u202Efdp.exe` is shown and treated as
`invoicefdp.exe` (today it is drawn as `invoiceexe.pdf` on all three, also inside the desktop's
executable-file warning). Desktop corefile.cpp:542 strips path characters only on Windows; the
control/bidi removal MUST run on every OS.

**A file with no name** (12.12.2026): a file whose display-safe name is empty, or has nothing
before its last dot but dots and spaces (`.pdf`, `.`, `...`; so a dot file such as `.gitignore`
too), shows the client's word **File** in place of its name, then its size, on its entry, ours or
theirs, in a person's chat, a group and Saved Messages, and its screen reader says the same
("File, 41 KB"): never the size alone, an empty name or its type alone. `.tar.gz` and `a.` are
names. Where a client shows a word of the kind in place of any name (Photo, Video, Voice
message), that word stays. The word is the one each client has (iOS `media_label_file`, Android
`chat_ft_generic_file`, the desktop's from the translation memory). Reference
`shown_file_name` (`tools/names/name_vectors_check.py`), vectors `file_name_cases`.

## 9. Names inside Khandaq packets

- **History sync 0x02/0x03 (and signed v2):** the 25-byte name is attacker-chosen and not covered
  by the signature. Receivers MUST take the author's name from the local member list by
  `author_pub` when they know it (desktop already ignores the field; Android prefers the local name
  in `resolve_synced_peer_name`; **iOS shows the packet name for text rows**,
  OCTSubmanagerGroupsImpl.m:7235-7262 → OCTRealmManager.m:2063 — must change). Only when the key is
  unknown: `sanitize_incoming_name(field)` (decode the whole 25 bytes, stop at the first NUL —
  that is padding —, drop the cut tail). Senders MUST cut on a code point boundary
  (`truncate_utf8_to_max_bytes` on Android, `OCTToxFileNameBytes`-style on iOS) instead of the raw
  byte cut of HelperGroup.java:12671/12829 and OCTNgcGroupHistSync.m:1135. Android's decoder drops the
  last byte of a full field (HelperGeneric.java:2822 `end_index = max-1`): fix.
- **Push previews:** the notification title of a direct event MUST be the local display name of
  the contact whose key sent it (the app mirrors key → cleaned display name to where the iOS
  extension / Android service can read it, as `PushPreviewStore.mirror` does for settings); `n`
  only when the contact is unknown, cleaned. Same for `g`: the local group name by `gid` first.
  Today both phones prefer `n`/`g` (PushPreviewText.java:92/95, PushPreviewContent.swift:554), so a
  contact can appear as «Мама» or “Khandaq Security”. Group body `sender + ": "` → isolated.
- **Reply headers `[KQ|id|tail|ts|name]`:** `tail` is of the author's key and `name` is the one they gave
  themselves, cleaned (§5.2): never an alias, a label of the key or a word of ours. Both are empty when
  the author of the message is not confirmed. The quote shows the local name of the author of the tail,
  and, when the tail is of nobody known here, the header's name, cleaned. "You" it shows only over a
  message of ours for certain, which the tail of our key is not enough for: ours and confirmed in the
  log, within five seconds of the header's time, and named by more than that time, by its row here in a
  reply of ours, by its words, or, for a file, by its name or a label that a client writes for a file,
  or edited since (its words, a picture's those of its caption: only its author edits it, so the words
  that no longer name it changed by the edit; docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 10);
  else the header's name, cleaned, and "Unknown" without one. A header without either shows the author
  of the message it quotes when the log holds that message, its author is confirmed and nobody else said
  the same words to all then; else "Author not confirmed". A private message is not quoted to the group,
  so it names nobody and proves nothing, and it is no second author of the words. Versions up to 0.2.98
  wrote "Unknown", «Неизвестно», «غير معروف» or «未知» for no name: such a word is no name, and the quote
  under it names nobody. A name that looks like the word a client shows for whoever uses it ("You", «Вы»,
  «أنت», «你»; compared by `shared_name_key`, §5.5) is no name either: it is not written, a header with it
  shows as one without a name, and an author who gave it to themselves shows as one without a name, by the
  label of the key. The alias a contact has here may be any word. Cases, words and labels: "heads" in
  `tools/replies/reply_vectors.json` (inbox #115).
- **Contact offers (0x61/0x62, group contact exchange):** no name on the wire; the local member name
  is used — keep it so.

## 10. Server components

| Component | Names? | Verdict / what to do |
|---|---|---|
| Push relay `infra/push/relay/app.py` | no: `sender` is checked as 64 hex (:1753), `preview` as base64url 24–1400 (:397), `pid` 32 hex; alerts are env constants; never logged | nothing to change; keep a test that no other field reaches FCM/APNs |
| Demo contact `infra/demo-contact/khandaq_demo.c` | **yes**: friend name (:474) and group peer name (:1126) go into messages it sends — the greeting to the person, and "Welcome to the group, %s!" / "%s, got your message" to **every member of the public Demo Group** (:2326-2335). The filter keeps every byte ≥ 0x20 except 0x7F: RLO, ZWJ, NEL (C2 85), U+2028, invalid UTF-8, `<tags>`, URLs, `[KQ|…]` pass (reproduced in the audit) | SHOULD stop putting peer names into group messages ("Welcome to the group! 👋"); in the 1:1 greeting either drop the name or use a C port of §5 with the embedded table. Its logs use key tags only (fine). |
| Khandaq Community founder ("Community bot") | not in this repository | open question: if it echoes names, same as the demo contact |
| Site `web/` | no user names; `site.js` uses `textContent` and `getElementById(hash)` | nothing |
| Report mail (mailto to support@khandaq.org) | group name (simplified, percent-encoded) and author key prefix, no member name | fine; SHOULD apply §8 to the group name in the subject (bidi) |
| Bootstrap nodes, monitoring | no names | nothing |

"Server-side validation" in this architecture = §5 at every receiver. Patching our toxcore forks to
filter names in C would not help: foreign and old clients use other toxcores, and our own clients
receive through the same callbacks §5 already covers.

## 11. Per-platform entry points (where §5 goes)

- **Desktop:** core.cpp:1115 `onFriendNameChange`, :1566 `onGroupPeerNameChange`, :1210 invite name,
  `getFriendUsername` :5759, `getPeerName` :5792, `getGroupPeerName` :2794 (all through
  `ToxString::getQString` — fix the NUL stop there); replace the partial flatten at widget.cpp:2227;
  `friend.cpp:33-61` / `friendlist.cpp:114` placeholder checks on the cleaned name; history.cpp
  reads (738, 768, 783, 841, 1054, 1757, 1791) for aliases and system-message args; airlocalstore.cpp:698
  (knownMembers) and memberName/groupName fields; settings.cpp:590 (alias); airmention.cpp:164 (§4);
  reply name airmodel.cpp:1519 (§9).
- **Android:** names come through `TrifaToxService.safe_string` (shared with message text — do not
  clean there); clean at `HelperFriend.apply_friend_name_if_valid` (2047), `get_tox_friend_name_live`
  (1878), TrifaToxService.java:586-594, `GroupContactExchange.nameContact` (1238),
  `HelperGroup.sanitize_group_peer_name` (3504, used by `pick_non_hex_group_peer_name` and the wrapper
  687), `resolveGroupPeerLabel` (5921), readers `display_name_from_friendlist` (2183),
  `get_friend_name_from_pubkey` (2204), ChatListUiHelper.java:600-612; history 12931-12943;
  `MessageReplyHelper.parseHeader` (297); `GroupMentionHelper.parseMentionPayload` (585);
  `PushPreviewPayload.parse` (453-454) + `PushPreviewText.select`; conferences MainActivity.java:9151.
- **iOS:** objcTox `OCTToxUTF8StringFromBytes` (OCTTox.m:4783, today "__" for invalid UTF-8) and the
  getters OCTTox.m:1095/1119/1737/2075/2175 (nil on invalid UTF-8); `OCTApplyFriendName`
  (OCTSubmanagerFriendsImpl.m:121-145), `upsertGroupPeerForChat`, group invite, peer exit;
  history `peerNameFromBytes` (OCTNgcGroupHistSync.m:1149); `MessageReplyHelper.parseHeader` (461);
  `GroupMentionHelper.parseMentionPayload` (368); push `PushPreviewCrypto.decode` (76-80) and
  `content` (550-575); CallKit `ProviderDelegate.swift:66` / `CallCoordinator.swift:214`
  (`localizedCallerName` = cleaned local name, `CXHandle` = opaque key).

## 12. Tests every implementation MUST add

1. A vector test that loads `name_vectors.json` (copied into the platform's test resources) and checks
   every case: `own`, `username`, `incoming.name`/`fallback`/`display_*`/`handle`, display-text and
   handle cases. `lone-surrogate` comes as `input_utf16` (code units), because Foundation's JSON parser
   rejects a lone `\ud800` escape; Java and Qt build the string from the units and run it, Swift (whose
   strings cannot hold a lone surrogate) skips it.
2. "Bypass" tests that feed raw bytes straight into the receive path (the Tox callback / JNI entry /
   objcTox callback) — every `input_hex` case plus the markup cases as bytes — and assert what the UI
   model exposes, not what a helper returns.
3. Regression tests for this audit's findings on that platform (list in the stage-1 report), e.g.
   desktop: a member tooltip with `<img src=file:…>` stays plain (offscreen, `textFormat()` /
   `sizeHint`; its strip went in task 17, the gate below holds every tooltip), two members with one
   name both listed; Android: a peer named `www.evil.example` /
   `[KQ|1|AAAA|0|Admin]x` / `khandaq-location:1,2` yields a system line without links, quote or map;
   iOS: history 0x02 with a forged name shows the local name.
4. A gate script in `scripts/` (like `check-incoming-filename-sanitizer.py`) that fails when UI code
   reads a raw name field, calls `setToolTip`/`QLabel::setText` on a name without plain format,
   `Html.fromHtml` with a non-constant, or `AttributedString(markdown:)`.

## 13. Compatibility

- Old clients keep sending anything; updated receivers clean. Nothing on the wire changes; no packet
  version bump.
- A v1 client shows a v2 name as v1 did: "Ali92" as "Ali", "Анна-Мария" as "Анна Мария". A handle made of
  a name with digits differs between v1 and v2 ("Ali92": `Ali` and `Ali92`), so a mention of it across
  the two stays plain text: the block is taken off, the @text is readable, the message is stored, shown
  and notified as any message of the group. What is lost is what only a mention does: it stands out,
  and it breaks the mute of a group (Android and the desktop ask for the derived handle here; iOS
  breaks the mute by the key alone). A handle of a name with a hyphen or an apostrophe is the same on
  both. No alternative handle of v1 is accepted: that would let a sender mention someone by a name
  they do not have.
- An updated client never sends an invalid new name, but keeps a legacy one until the person fixes it
  (§3.5).
- Names stored by older versions are cleaned on read (§5.4); no database migration.
- Handles: a sender with an old client derives handles from raw names; a receiver ignores entries whose
  handle does not match its own derivation for that key (§4) — the @text stays readable, only the link
  is lost.
- Unicode upgrades: regenerate `name_char_classes.json` and the reference tables together, bump
  `contract_version`, rerun all three vector suites.
