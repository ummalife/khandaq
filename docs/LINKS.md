# Links: one contract for every Khandaq client and the site (v1)

Version 1, 01.12.2026, written against master `e39f37f9` after reading how the desktop, Android and
iOS clients add a contact, show "My ID", receive `tox:` / `khandaq:` links and gate them behind
onboarding and the app lock, and how khandaq.org and its nginx answer today. The data and the
reference implementation live in [`tools/links/`](../tools/links/):

| File | What |
|---|---|
| `docs/LINKS.md` | this document |
| `tools/links/link_vectors.json` | 216 vectors: 157 `parse_link`, 15 `find_link`, 14 builder, 25 router, 5 pending-link cases |
| `tools/links/link_vectors_check.py` | the reference (Python 3.13, standard library + the name contract); `python3 -I tools/links/link_vectors_check.py` checks every vector, `--show TEXT` parses one, `--build KIND ID [NAME]` prints every form of a link |
| `tools/links/qr_vectors.json` | 33 vectors of what the QR codes of one picture give (§7) |
| `tools/links/qr_vectors_check.py` | their reference, on top of `link_vectors_check.py`; `python3 -I tools/links/qr_vectors_check.py` checks every vector |
| `tools/links/build_link_vectors.py` | writes `link_vectors.json` from hand-written expectations, computing links, checks and Tox IDs with code of its own; refuses to write while the reference disagrees |
| `tools/links/build_url_end_vectors.py`, `tools/links/url_end_vectors.json` | where a web address in the words of a message ends (§16): the reference with its cases, and the vectors |

The words MUST / SHOULD are used as usual. Where this contract and the reference disagree, the
reference plus the vectors win and the contract gets fixed.

### Decisions taken for v1

- **The address travels in the fragment, and there is no registry.** `https://khandaq.org/u#<body>`:
  browsers never send the fragment, so neither nginx nor its logs learn who shared what; the server
  stores no profiles, so there is nothing to enumerate (the key space is 2^256); a link works with
  our server down. The price is a generic preview in messengers (§11.4).
- **The Tox ID is written in upper-case hex, not base32 or base64url.** Every client's New contact
  field and QR scanner already take the longest run of 76 hex digits from whatever they are given
  (desktop `Air::cleanHex` airmodel.cpp:1084, Android `AirNewContactModel.clean` :105, iOS
  `AirToxId.clean` AirNewContactModel.swift:23). The ID sits between dots in the new link, so a
  **client released before this contract that is handed the new link or its QR code still finds the
  right ID**. It also reads exactly as on "My ID", and no client needs a new codec. It costs 15
  characters against base32.
- **Every body ends in a 6-hex link check** (SHA-256 of `<kind>#<body before it>`, first 3 bytes).
  The Tox checksum covers only the ID: a link cut inside the name, or a group key with a typo (it has
  no checksum at all), would otherwise pass. The rule is the same for every kind and version, so an
  old client still tells "damaged" from "too new for me". Hex, so a link never ends in `_` or `-`,
  which linkifiers (GitHub's among them) drop from the end of a URL.
- **The kind is the path: one lower-case letter.** iOS matches every kind with one AASA pattern
  (`/?`) and Android with one `pathPattern` (`/.`), so a kind added later reaches old apps, which say
  "update Khandaq" instead of leaving the person in a browser.
- **The app scheme carries the body in the path**: `khandaq://u/<body>`. An Android `intent://`
  address uses its own `#Intent;…;end` fragment, and the Windows and Linux protocol handlers are
  the least predictable with `#`; a path has no such trouble.
- **Only the apex host.** `www.khandaq.org` is a Cloudflare 301 to the apex and serves no
  `.well-known` files, so a link never names it and an app refuses it.
- **The query is ignored, never used.** A social network appends `fbclid`, others `utm_*`; refusing them
  would break shared links, and reading them would invite injection.
- **The name in a link is a hint**, at most 64 UTF-8 bytes of whole words (48 bytes for a group). It
  is shown only through docs/NAMES.md, labelled as given by the link, next to the key label. The
  invitation page never shows it (§11.3).
- **The Play install referrer carries the link without the name**, so Google Play learns the key it
  must deliver and nothing more (§9.1).
- **iOS comes back from the page through the `khandaq://` scheme**, not a second domain (§9.2).
- **The desktop uses the scheme only.** Universal Links on macOS need a Developer ID certificate and
  a provisioning profile; the desktop app is signed ad hoc (scripts/build-macos.sh:271-272).
- **"Reset link" is the existing "Change antispam"** of all three clients (§10).
- **`tox:<64 hex>` is a group**, as Android has always read it (ToxLink.java:74-101); iOS and the
  desktop never produce it.
- **A blocked person's card offers Unblock, not Add.** Today New contact sends and unblocks in one
  tap; from a link the two become two explicit taps.

---

## 1. Threat model

A link is attacker-controlled text that can reach an app from any web page, message or QR code, and
an app can be made to open it without the person reading it. So:

- parsing is total and strict: every input gets a result, nothing is percent-decoded, nothing from a
  query is used, and only one host and two schemes are ours;
- a link never *does* anything: the router shows a card, and only a tap sends a contact request,
  joins a group or unblocks (§7);
- names in links are untrusted input and go through docs/NAMES.md like any other name;
- the invitation page puts nothing from the fragment into the DOM except validated hex, builds every
  address it offers from fixed parts, and never redirects;
- nothing about a link reaches our server: the fragment is not sent, the page loads no third-party
  script, and the store referrer is minimised.

What a link holds is public by design: the Tox ID is the person's address. It holds no internal id,
phone number or e-mail; Khandaq has none of those.

## 2. Forms

| Form | Shape | Produced by | Accepted from |
|---|---|---|---|
| web | `https://khandaq.org/<kind>#<body>` | share, copy, QR | everywhere |
| scheme | `khandaq://<kind>/<body>` | the invitation page ("Open in Khandaq"), the Play referrer | everywhere |
| legacy `tox` | `tox:<ID>`, `tox://<ID>[/]`, `tox:<64 hex>` (group); `?…` and `#…` ignored | today's QR codes | everywhere |
| legacy group | `khandaq:group:<64 hex>`, `khandaq://group/<64 hex>[/]` | today's group dossier QR | everywhere |
| legacy add | `khandaq://add?id=<ID>` (other parameters ignored) | iOS tests and UI tests | everywhere |

`<kind>` is one letter `a`–`z`. `<body>` is the envelope every kind and version keeps forever:

```
body     = version 1*( "." field ) "." check
version  = %x31-39 *2DIGIT            ; 1..999, no leading zero
field    = 1*( ALPHA / DIGIT / "-" / "_" )
check    = 6( DIGIT / %x41-46 )       ; upper-case hex
check    = HEX(SHA-256(ASCII(kind "#" body-before-the-last-dot))[0..3])
```

Version 1 of `u` and `g`:

| Kind | Fields | ID | Name hint |
|---|---|---|---|
| `u` person | `<ID>` or `<ID>.<name>` | 76 upper-case hex, valid Tox checksum | base64url (RFC 4648 §5, unpadded, canonical), 1–64 UTF-8 bytes |
| `g` group | `<key>` or `<key>.<name>` | 64 upper-case hex (NGC chat id) | same, 1–48 bytes |

Example (the vector identity "Isa", name «Иса»):

```
https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A.0JjRgdCw.03F8C1
```

107 characters without a name, at most 194 with one.

### 2.1 Kinds

| Letter | Meaning | Status |
|---|---|---|
| `u` | a person: add to contacts | v1 |
| `g` | a group: join | v1 |
| `a` | an appearance: the import preview (task 16, stage 5) | v1 |
| `m` | a message | reserved |
| `c` | a call | reserved |
| `s` | a section of the app (settings, …) | reserved |

Reserved letters parse exactly like unknown ones (`unsupported_kind`); the list only keeps them from
being given to something else.

**Version 1 of `a`** (06.12.2026, design/DESIGN.md "Export and import, in detail"): one field, the look in compact
JSON as unpadded canonical base64url (RFC 4648 §5), at most 1500 bytes decoded; never a name, a key or a picture.
Example (Sand, dark, black, Khatam, every text setting):
`https://khandaq.org/a#1.eyJtb2RlIjoiZGFyayIs....B6162A` (417 characters; the whole link is in the vectors). Its
reference is `tools/appearance/exchange.py` (`link_of`, `read_link`), its vectors
`tools/appearance/exchange_vectors.json` ("exports", "links"); this document's reference and `link_vectors.json`
keep `a` out of their kinds and stop at `unsupported_kind`, where `read_link` goes on, so the clients' link vectors
do not change. A client that knows `a` gives its body to the same reading; the refusals of the look are `damaged`
(said as `damaged`) and `newer` (said as `update`). The invitation page (§11.2) reads a link of `a` as far as
`exchange.link_payload` (10.12.2026): the envelope, its check, the version and the form of the one field, never the
look, which only the app reads. Paths `/<kind>/<anything>` are reserved for short aliases (§12) and
parse as `unsupported_form`.

## 3. Hosts, schemes and what the operating systems are told

- **https:** host `khandaq.org` only, compared without case; no userinfo, no port, no trailing dot.
  Measured on 01.12: the apex is served by nginx directly (A 178.104.218.106, no Cloudflare);
  `www` is proxied by Cloudflare and answers 301 to `https://khandaq.org/<same path and query>`;
  `http://` answers 301 to https. Nothing needs to change for Universal Links or App Links: the
  apex has no redirect in front of `/.well-known/`.
- **iOS** `applinks:khandaq.org` in Associated Domains; AASA:

  ```json
  {"applinks": {"details": [{"appIDs": ["DQRPWB97AB.org.khandaq.messenger"],
    "components": [{"/": "/?", "comment": "Khandaq links: /<kind>#<body>, docs/LINKS.md"}]}]}}
  ```
- **Android** one verified filter (`android:autoVerify="true"`, VIEW, DEFAULT, BROWSABLE,
  `scheme="https" host="khandaq.org" pathPattern="/."`); `assetlinks.json` names
  `com.khandaq.messenger` (the applicationId: Play and every APK install under it; `org.khandaq.messenger`
  is only the code namespace, app/build.gradle:288, :368) with the SHA-256 of two certificates, in
  this order: (1) the **Play App Signing** key, which Google signs every install from Play with, and,
  since 0.2.111, the APK on khandaq.org/downloads, which is Google Play's own (UPDATES.md section 12.6);
  (2) the **upload key**, which signs the release builds installed without Play (the release
  session's emulator): without it their `https://khandaq.org` filter stays unverified and those links
  open the browser instead of the app. Both are written by `scripts/generate-app-links.py`; its
  `--check` (CI, `deploy-site.sh`) accepts exactly these two values in this order, each 32 bytes of
  upper-case hex joined by colons, and the package of `web/release-manifest.json`. The APK of the site
  needs no third certificate; testers' APKs (`build-tester-apk.sh`) are signed with another key and
  fall back to the `khandaq://` filter, which needs no verification.
- **Schemes** `khandaq` and `tox`, registered by: iOS `Antidote-Info.plist:59-77` (both);
  Android `AndroidManifest.xml` (both, on `ShareActivity`); desktop: Linux `khandaq.desktop`
  (`x-scheme-handler/khandaq`, `x-scheme-handler/tox`), macOS `osx/info.plist` `CFBundleURLTypes` (both),
  Windows: both NSIS installers write `HKCR\khandaq` and `HKCR\tox` (`URL Protocol`, `shell\open\command`
  with `"%1"` quoted) and their uninstallers delete both keys (`windows/qtox64.nsi`, `windows/qtox.nsi`,
  since #469, 01.12.2026, so every installer from 0.2.9x on). The portable Windows zip and the Linux
  portable archive register nothing: a link reaches them only through Paste.

## 4. Parsing: `parse_link(text)`

The order of the tests is part of the contract; the first that fails decides.

1. Trim ASCII white space (space, TAB, LF, VT, FF, CR) at both ends. Nothing left → `empty`.
2. Any character outside U+0021–U+007E → `bad_chars` (NUL, DEL, NBSP, ZWSP, any non-ASCII letter: an
   IDN look-alike host never gets further).
3. More than 2048 characters → `too_long`.
4. The scheme is the text before the first `:`, `[A-Za-z][A-Za-z0-9+.-]*`, compared without case.
   None → `not_a_link`. Not `https`, `khandaq` or `tox` → `foreign_scheme` (`http`, `javascript`,
   `data`, `vbscript`, `file`, `intent`, …).
5. **`https`**: `//` must follow (else `not_a_link`); the authority runs to the first `/`, `?` or
   `#` and must equal `khandaq.org` (else `foreign_host`). The path runs to `?` or `#`; the query is
   dropped unread; the fragment is everything after the first `#`.
   - path `/<letter a–z>` → the kind; `/<letter>/…` → `unsupported_form`; anything else (`/`, `/U`,
     `/ru`, `//u`, `/%75`, `/changelog`) → `not_a_link`;
   - no fragment or an empty one → `damaged` / `body`; else the body (step 8).
6. **`khandaq`**:
   - `khandaq:group:` (any case) + the rest → legacy group: exactly 64 hex, any case, else
     `damaged` / `id`;
   - `//` must follow, else `not_a_link`; the host runs to `/`, `?` or `#`, compared lower-case:
     - one letter → the kind; the rest must be `/<body>` with no `/`, `?` or `#` in the body, else
       `damaged` / `body`; then step 8;
     - `group` → legacy group from the path `/<64 hex>[/]` (query and fragment ignored);
     - `add` → path empty or `/`; the first query parameter named `id` (any case) → legacy person;
       none → `damaged` / `id`;
     - anything else (`share`, `qa`, `settings`) → `not_a_link`.
7. **`tox`**: drop `//` after the colon, cut at the first `?` or `#`, drop trailing `/`. 76
   characters → legacy person, 64 → legacy group, else `damaged` / `id`. A legacy person needs 76
   hex digits (any case) and a valid Tox checksum (`damaged` / `tox_checksum`).
8. **The body**, for every kind and version:
   1. only `A–Z a–z 0–9 - _ .` → else `damaged` / `body` (so `%00`, `%2E`, `&x=1`, a second `#`);
   2. split on `.`: at least 3 segments, none empty; the first matches `version`; the last is 6
      upper-case hex digits → else `damaged` / `body`;
   3. the check matches → else `damaged` / `check`;
   4. kind unknown to this client → `unsupported_kind`; version above what it knows for the kind →
      `unsupported_version`;
   5. version 1: one or two fields → else `damaged` / `segments`; the ID as in §2 → else `damaged` /
      `id` (a lower-case ID that passed the check came from a broken builder); a person's Tox
      checksum → else `damaged` / `tox_checksum`; the name: canonical unpadded base64url (decoding
      and encoding again gives the same text), 1..max bytes, no NUL, strict UTF-8 (no overlong
      forms, no CESU surrogates) → else `damaged` / `name`.

The result of a link that parses:

| Field | Value |
|---|---|
| `kind`, `version`, `form` | `u`/`g`; 1; `web`, `scheme`, `tox`, `khandaq_group`, `khandaq_add` |
| `target` (u) | `tox_id` (76, upper), `public_key` (64), `nospam` (8), `name_hint` (string or null) |
| `target` (g) | `group_key` (64, upper), `name_hint` |
| `canonical` | the web form of the same target and hint: what is stored as pending and copied |
| `display_name` | `sanitize_incoming_name(hint)` (u) / `sanitize_display_text(hint)` (g) from docs/NAMES.md; `""` without a hint |
| `label` | `#` + the last 6 hex of the key (NAMES §5.2) |

Platform notes: never use a URL class's decoded accessors for the body (`URLComponents.fragment`,
`Uri.getFragment()`, `QUrl::fragment()` default) — take the raw text (`URL.absoluteString`,
`Uri.toString()` / `getEncodedFragment()`, `QUrl::fragment(QUrl::FullyEncoded)`) or, simpler, give
the raw string to the parser before any URL class touches it. Strict UTF-8 in Java needs a
`CharsetDecoder` with `CodingErrorAction.REPORT` (`new String(bytes, UTF_8)` replaces); in Qt,
`QTextCodec::toUnicode` with a `ConverterState` and `invalidChars == 0`; in Swift,
`String(validatingUTF8:)` / `String(bytes:encoding:)` (returns nil).

### 4.1 Error codes and what the app says

| Codes | Message key | ru | en |
|---|---|---|---|
| `empty` | — | ignored | ignored |
| `damaged` (any detail), `bad_chars`, `too_long` | `damaged` | Ссылка повреждена или обрезана. Попросите прислать её ещё раз. | The link is damaged or cut short. Ask for it to be sent again. |
| `unsupported_kind`, `unsupported_version`, `unsupported_form` | `update` | Эта ссылка для более новой версии Khandaq. Обновите приложение. | This link needs a newer version of Khandaq. Update the app. |
| `not_a_link`, `foreign_scheme`, `foreign_host`, `no_link` | `not_khandaq` | Это не ссылка Khandaq. | This is not a Khandaq link. |

The detail of `damaged` (`body`, `check`, `segments`, `id`, `tox_checksum`, `name`) goes to logs
and QA, never to the screen. An error screen never crashes and offers one way on: "Enter an ID
yourself" (opens an empty New contact) for `damaged`, the store page for `update`.

## 5. Building: `build_link(kind, id, name)`

- `u`: the hint is `sanitize_incoming_name(own name)` — what other clients show, so a legacy own name
  (NAMES §3.5) never goes out raw — then whole words while they fit in 64 UTF-8 bytes; a first word
  over 64 bytes means no hint. `g`: `sanitize_display_text(group name)`, cut at a code point to 48
  bytes, spaces trimmed. An empty hint means no name field.
- The ID is upper-cased; a bad length or Tox checksum is refused (never "repaired" — iOS's legacy
  `normalizeAddressString` recomputes checksums, HelperFunctions.swift:160-166; it MUST NOT be used
  for links).
- The profile's share actions, the QR code and Copy use the **web form**. The QR code changes from
  `tox:<ID>` (desktop airyou.cpp:690-694, Android AirYouScreen.java:249, AirIdReadyActivity.java:206)
  and from the bare ID (iOS ProfileMainController.swift:137, AirFirstLaunch.swift:952) to the link.
  "Copy ID" stays as it is, next to "Copy link".
- Share text: «Добавьте меня в Khandaq: <link>» / “Add me on Khandaq: <link>”. Group (task 46): «Вступайте
  в «G» в Khandaq: <link>» / “Join «G» on Khandaq: <link>”, G the group's name as the app shows it, isolated
  (NAMES §6.2); for a group with no name to show «Вступайте в группу в Khandaq: <link>» / “Join the group on
  Khandaq: <link>”. The link stands in the words as it is, never between isolates, in every language: the apps
  the words go to, as `find_link` (§6), take a link from `https://` to the next space, so one between isolates
  would be read with them or not at all. Words that start with a Latin word keep the right-to-left mark of a
  language written right to left (Android's src/ourwords, iOS's AppLanguage.format).
- A group's link (task 46): only an **open** group has one to give, the group its key lets in (GROUP-SETTINGS
  §6); a group by invitation only shows no key and no link. Any member gives it, from the group's dossier,
  wherever its key is shown (a group left with its history included): Copy link and Share link under Copy key
  and Invite, and the QR code of the dossier is the link. Its name is the group's own, never the word that stands
  in for none: its title as Android gives it (`get_effective_group_title`), the topic as it is shown (display
  text, without the emoji the setting of living beings hides, spaces trimmed), else the name shown the same way,
  else the name the device kept, Khandaq Community's its own; when none is left (a topic of hidden emoji or of
  invisible characters alone gives way to the name), the link has no name and the words are those for a group
  with no name. On a computer, which has no share sheet, Share link is a menu of three, as Share profile's:
  Copy invitation (the words), Copy QR code and Save QR code. A password is never in the link (GROUP-SETTINGS
  §2, rule 5): while the group has one, «Пароля в
  ссылке нет: отправьте его отдельно.» / “The password is not in the link: send it separately.” stands under Share
  link; a group we left says nothing of a password, as nothing here knows it any more.
- The preview of the share sheet (task 46): what the phone shows over the apps of its sheet when Share profile or
  Share link sends one of our links, made on the phone and never fetched (the page the link opens is not read):
  the name as its title, one's own as other clients show it, the group's as above, and as its picture the tile
  the screens draw: one's own, the group's initials on its tone, Khandaq Community's logo. Never a photo: a
  group's is for its members (GROUP-PHOTO rules 39 and 40), and one's own stays out of it too. Without a name,
  the words alone. iOS: the shared item is an `UIActivityItemSource` that gives the words and an `LPLinkMetadata`
  (the title, the link as `url` and `originalURL`, the tile as `iconProvider`); no `LPMetadataProvider` runs.
  Android: the `ACTION_SEND` of `text/plain` carries `EXTRA_TITLE` and a PNG of the tile in its `ClipData` with a
  read grant (the app's FileProvider, under tmpdir); from Android 15 the chooser says «Группа в Khandaq» / “Group
  on Khandaq” under a group's (`EXTRA_METADATA_TEXT`). What a messenger shows once the link is sent is the page's
  preview (§11.4).

## 6. Pasted text: `find_link(text)`

For "Paste an invitation link" (§9) and the New contact field. Words are split on Unicode
White_Space (TAB–CR, space, U+0085, U+00A0, U+1680, U+2000–200A, U+2028, U+2029, U+202F, U+205F,
U+3000). From each word, leading `<([{"'«“‘„` and trailing `>)]}"'».,;:!?“”’` are removed; the word
counts only if it then starts with `https://`, `khandaq:` or `tox:` (any case). The first word that
parses wins; else the first of our links that was refused as `damaged` / `unsupported_*` (so the app
can say why); else `no_link`. A link glued to a word or inside another address
(`https://evil.example/?next=https://khandaq.org/u#…`) is not dug out.

The New contact field keeps its own lenient reading of a bare ID (spaces, line breaks, `TOX-ID:`
prefixes); it SHOULD call `find_link` first and use a link when there is one.

## 7. The router

Each client has **one** parser (this contract), **one** router and **one** pending-link store. Kinds
are handlers registered with the router (`u` → contact card, `g` → group card); a new kind is one
handler plus vectors. Every entry point hands the raw string to the router: iOS `scene(_:openURLContexts:)`,
`scene(_:continue:)` and `connectionOptions.urlContexts` / `.userActivities` on a cold start; Android
the VIEW intent's `getDataString()`; desktop argv, IPC and `QFileOpenEvent`; the Play referrer; the
paste button; the QR scanner. `route(text, state)` (reference) decides:

| Parse result | App state | Decision |
|---|---|---|
| ok | profile not created or locked (sign-in, password, PIN, biometrics) | store `canonical` as pending |
| `damaged`, `unsupported_*` | not ready | store the trimmed text as pending (said after sign-in) |
| any other refusal | not ready | ignore |
| `empty` | any | ignore |
| refusal | ready | error screen (§4.1) |
| ok, `u` | ready | contact card, by the relation below |
| ok, `g` | ready | group card |
| ok, `a` | ready | the import preview of Appearance (design/DESIGN.md "Export and import, in detail"); never applied by itself |

A picture may hold several codes. `tools/links/qr_vectors.json` says what one gives: the first code
that says something, which is a link (`find_link`), or a text of nothing but a whole Tox ID whose
checksum holds, or of nothing but a 64-hex key; else why the first link of ours was refused; else that
no code is Khandaq's, or that there is none. An ID inside other words, another site's address or a
link that was refused is not taken out of it. A bare ID or key goes into the field of the open form,
as if pasted, and is not routed. Android reads them so too (CNT-03, 27.12.2026): every code of a
picture file, or of the first picture the camera reads codes in, in the order ML Kit gives them, which
it does not define; a picture file of more than 40 million pixels is refused before it is decoded, and
a longer side is brought down to 2560. A link goes where a pasted one goes: to the router from the
command line and from Import appearance; into the field of New contact as a person's ID (a group's
link holds none) and of Join a group as a group's key or a person's ID, which the field says is a
person's. iOS reads them so too (CNT-03, 27.12.2026): every code of a picture file, or of each picture
its camera reads codes in, in the order the system gives them, which it does not define, by the same
limits; the command line, Import appearance, New contact and Join a group take them as Android's do.
Its camera closes on what the form takes and on a link of ours refused, which the form then says; on a
picture of nothing else it says so in an alert, and reads on once the alert is closed.

A camera gives pictures, and each is such a picture. The desktop's camera (Camera, first in the QR menu of New
contact and of joining a group, before a picture file, the clipboard and the screen; parity CNT-03, wave 3) is the
camera of calls, the device of Settings, opened only while its dialog is up ("Scan a code"); its picture is shown
mirrored, as a person sees themself, with the square a code goes in drawn over it, and read as the camera gives it,
never mirrored. The pictures are read with the app's own quirc off the main thread, one at a time and at most four a
second, the latest that came, each for at most a second. The first that gives what a form takes (a link, an ID, a key,
or a link of ours refused: damaged, or of a newer version) closes the camera and goes to the form as a picture's code
does; one whose codes are none of ours is said under the picture ("There is no ID in this QR code.") and the reading
goes on, as it does with no code. A computer with no camera but a screen says "No camera is available on this
device." when Camera is chosen; a system that refuses the camera, its words with Open Settings, as for a circle, and
one that has not asked yet asks first. A camera that does not open, or gives no picture for 8 seconds, says
"Couldn't turn on the camera". The tests put the codes of `qr_vectors.json`, drawn by the app, in the pictures of a
camera of their own (an ID, a person's and a group's link, a damaged link, a code not ours, noise, none, turned and
small), never the computer's.

Import appearance on the desktop (APP-07) has the same menu, Scan QR under Paste a link. The link of ours a code holds
(a look's, at which `parse_link` stops as `unsupported_kind`, a person's, a group's, or one refused) goes into the field
and is imported as one pasted: a look's opens the preview, the others go to the router. An ID, a key or a code not ours
is "This is not a Khandaq link."; what a code not ours says (a Wi-Fi password) is never put in the field or kept.

Contact card (the relation the client knows, first that holds: own key — compared on the 64-hex
public key, so any nospam — then blocked, friend, request sent, request received, none):

| State | Shown name | Status line ru / en | Actions (only by tap) |
|---|---|---|---|
| `self` | own | Это ваша ссылка. / This is your own link. | none |
| `blocked` | hint | Вы заблокировали этого человека. / You blocked this person. | Разблокировать / Unblock |
| `contact` | local contact name | — | Написать сообщение / Send a message |
| `request_sent` | local | Запрос отправлен, ждём ответа. / Request sent, waiting for a reply. | Открыть чат / Open chat |
| `request_received` | hint | Этот человек уже прислал вам запрос. / This person has already sent you a request. | Принять запрос / Accept request |
| `not_contact` | hint | — | Добавить в контакты / Add to contacts |

Group card: `member` → Открыть группу / Open the group; `not_member` → Вступить в группу / Join the
group (the existing join-by-key flow: desktop `Widget::openGroupByKey` widget.cpp:6147, Android
`HelperGroup.join_public_group_by_id`, iOS `ChatsTabCoordinator.joinGroupFromExternal` :288). On the
phones the join goes through Join a group with the key in it, so that a password the founder set is
asked before anything is sent (GROUP-SETTINGS.md section 4): iOS's card is that sheet; Android's Join
the group opens it (task 46, 22.12.2026; it joined at once before, and asked the password after the
refusal); so does the desktop's, which closes the card for it (25.12.2026; it joined at once before).

A group's link (`g`, web or scheme form) is also read wherever a group's key is typed or pasted
(task 46): the key field of Join a group (pasted whole, by Paste and by the scanner) reads it as its
key, and a person's link there says it is a person's; the command line takes it as a group's key,
which it offers alone (Android puts its web form on the line, iOS opens Join a group with it). The
legacy forms are read there as before. The desktop does the same since 25.12.2026 (`Air::GroupKeyText`),
by the branches of both phones' `AirGroupKeyVerdict.of` in their order: its key field keeps a person's ID
or link as it came, with Android's line under Join, and any other text that gives no key, with the line of
what a group key is: a link of ours that does not open, hex past a key's 64 characters that is not a
person's 76 (it took the first 64 before), and any text with more than hex in it that holds no link of a
group of today and none of a person. Before, a key within a sentence ("the key: <key>, join us"), before a
full stop, around an invisible character (U+200D, U+FEFF), after a prefix that is not a group's (`tox:`,
`khandaq:`, `tox-id:`) or in another site's address gave the key, a person's ID there said it was a
person's, and words gave their hex letters ("Hiking club" the start of a key, CB); now `NOT_KEY`, as on
the phones. Full-width letters and digits gave nothing; now they are the ordinary ones, typed or pasted,
as on the phones. Its command line offers the group of a link, the group's row when it is in the list,
else Join a group with its key.

Every card shows the key label (`#A1B2C3`, NAMES §5.2) and "Show the whole ID". A hint is shown as
`display_name` with «Имя указано в ссылке» / “Name given in the link” under it; an empty
`display_name` shows «Контакт #A1B2C3» / “Contact #A1B2C3”. The label is for recognition only:
anyone can grind a key with a chosen 24-bit suffix, so it is never presented as a security check.

Invariants every client MUST keep (and test):

- **Nothing is sent without a tap.** No route, pending delivery, referrer or paste calls
  `tox_friend_add`, joins, accepts or unblocks by itself.
- Add uses the same path as New contact (desktop `Core::requestFriendship` core.cpp:1719, Android
  `HelperFriend.send_friend_request` :1623, iOS `AirNewContactScreen.sendTapped` :811 →
  `sendFriendRequest`), never objcTox's `resendFriendRequestToAddress` (which deletes and re-adds a
  friend, OCTSubmanagerFriendsImpl.m:235-287). The button is disabled from the tap until the result;
  after success the card turns into `request_sent`, so a second tap cannot send again. toxcore's own
  limits stay.
- A card for the target already on screen is reused, not stacked.
- Unblock does not add: after it the card shows `not_contact`.
- Names are plain text, isolated (NAMES §6).

## 8. Pending link

- One slot: `{link, stored_at}`; a new link replaces the old one (last wins).
- Delivered once, when the main UI is up and nothing locks it, if `pending_decision(stored_at, now)`
  says so: `0 <= now - stored_at < 7 days` (a time in the future means the clock went back: dropped).
  Delivery clears the slot before the card opens; no action is taken.
- Stored where the app keeps other local state (iOS: the app's own `UserDefaults` or a file under
  Application Support, never the shared app group; Android: private `SharedPreferences`; desktop:
  `pending-link.json` next to the settings, readable by the owner only — a link that arrives at the
  login screen waits there and survives a restart until sign-in).
- Where it is consumed: iOS `AppCoordinator.deliverPendingContactLink` (AppCoordinator.swift:212-226,
  run on `activeCoordinator` change and on `.khandaqLockScreenDidHide`, :9-14, :83-98) — extended to
  all kinds; Android after `orma` exists **and** `!AppLockHelper.isGateUp` (AppLockHelper.java:233),
  from both `MainActivity.onCreateContinue` (:900) and `onResume` (:3865-3889); desktop
  `Nexus::showLogin` accepted (nexus.cpp:233-236) and `showMainGUI` (:338-342).
- Erase everything empties the slot (Android, level H1c of docs/KEEP-HISTORY.md, 02.01.2027): the
  link came for the profile it erases. The mark that Install Referrer was asked (9.1) stays, so the
  link of the install does not come a second time. Delete profile does not empty it.

## 9. Deferred links: after installing

| Platform | Automatic | Fallback, always offered |
|---|---|---|
| Android (Play) | Install Referrer | Paste button on the first screen after the profile |
| iOS (the App Store since 07.12.2026) | none exists without fingerprinting (forbidden) | the page copies the link on the install tap; Paste on the first screen; "Open in Khandaq" on the page |
| Desktop | none | the page copies the link on the download tap; Paste on the first screen; "Open in Khandaq" (scheme) on the page |

### 9.1 Android: Install Referrer

- The page's Play button is `play_store_url(kind, id)`: the Play listing plus
  `referrer=<percent-encoded scheme link without the name>`.
- On the first start after the profile is created, the app asks `InstallReferrerClient` once
  (`com.android.installreferrer:installreferrer`, Google, from `google()`: a new dependency, pinned in
  `app/witness.gradle` like every other, gradle_witness_ng.gradle:354-376), marks it asked whatever
  the answer, runs `parse_link` on the referrer and stores it as pending with
  `stored_at = getInstallBeginTimestampSeconds()` — so the 7-day rule counts from the install tap.
- Anyone can make a Play link with any referrer: it is exactly as trusted as a link (a card, no
  action).
- Why without the name: the referrer is stored by Google Play against the installing account.
  The key is needed; the name is not, and it is the part that makes the key identifiable. The card
  then shows the label until the request is accepted and Tox delivers the name. (If the owner prefers
  the name on the card over this, the page's `play_store_url` is the only line to change.)

### 9.2 iOS and desktop: clipboard on the person's tap

- The page copies the **web** link (with the name) inside the click handler of the install or
  download button, then follows the button's own link. Never on load, never on a timer. On this
  press the hidden `<textarea>` + `execCommand('copy')` goes first, because it finishes before the
  browser leaves for the store or the download; `navigator.clipboard.writeText` is the fallback. The
  page's own "Copy link" button tries `writeText` first, then the textarea, then shows the link in a
  field to copy by hand.
- First screen after the profile (the desktop: the login screen's "ID ready" page,
  loginscreen.cpp:971): «Есть ссылка-приглашение?» / “Have an invitation link?” with Paste.
  Android since the redesign v2 (W3, the kit's start) and iOS since 17.12.2026 (C01,
  `AirFirstNameController` with `AirInvitePasteView` collapsed) offer it on the first page instead,
  a link under "Move a profile from another device": the link waits as pending until the profile is
  made (Android `AirIdReadyActivity.keepInvitation`, iOS `KhandaqLinkRouter`), and the ID page no
  longer offers it. On both the link's tap reads nothing: it brings Paste and, under it, «Вставьте
  присланную ссылку: она откроется, как только вы войдёте.» / “Paste the link you were sent: it
  opens as soon as you are in.”; only Paste's tap reads the clipboard, and what is wrong with a
  pasted text is said on that line (Android since 26.12.2026; before, the link's own tap read the
  clipboard and said an error under it). With nothing to paste (no text, or spaces only) both say
  the line again, aloud, with no error, and a link found says it too as it waits (iOS since
  26.12.2026; before, iOS 15 refused an empty clipboard as no link, and a link found put the line
  back without a word); iOS 16+ keeps its Paste off while the clipboard holds nothing. Android puts
  the line back to those words when the page leaves the screen, and a page made anew shows the link
  alone. iOS 16+: `UIPasteControl` (no system prompt); iOS 15 (the deployment target,
  project.pbxproj:2784): a plain button reading `UIPasteboard.general.string` in its action. The
  text goes through `find_link`.
- **Names the page uses.** The invitation page tells people where to go by name, so every client
  MUST use these words verbatim: the screen above is «Есть ссылка-приглашение?» / “Have an
  invitation link?”, and the page's button is «Открыть в Khandaq» / “Open in Khandaq”. The page's
  steps quote both: iOS and desktop «Вставьте ссылку на экране «Есть ссылка-приглашение?» или
  вернитесь сюда и нажмите «Открыть в Khandaq».» / “Paste the link on the “Have an invitation
  link?” screen, or come back here and press “Open in Khandaq”.”; Android «Khandaq сам покажет
  приглашение. Если нет, вернитесь сюда и нажмите «Открыть в Khandaq».» / “Khandaq shows the
  invitation by itself. If it does not, come back here and tap “Open in Khandaq”.” The button reads
  exactly «Открыть в Khandaq» / “Open in Khandaq” on Android (the intent falls back to Play by
  itself) and «Уже установили? Открыть в Khandaq» / “Installed already? Open in Khandaq” on iOS and
  desktop (below).
- **The clipboard is never read without a tap.** Checking only `hasStrings` / `hasURLs` (iOS) or
  `getPrimaryClipDescription` (Android, as AirFragment.java:585 does) to decide whether to show the
  row is allowed: it does not read the content.
- "Open in Khandaq" on the page: iOS uses `khandaq://<kind>/<body>`. A Universal Link would not do:
  Safari does not hand a link to the app when the page and the link are on the same domain, and a
  second domain (e.g. `open.khandaq.org`) would need DNS, a certificate, an AASA and a second
  Associated Domains entry for the same result. Safari asks "Open in Khandaq?" and, without the app,
  shows an error alert, so the button is labelled «Уже установили? Открыть в Khandaq» / “Installed
  already? Open in Khandaq”.

## 10. Revoking a link

A link holds the nospam. All three clients already change it with a confirmation (desktop
`AirYouPage::askAntispam` airyou.cpp:1011 → `Core::setNospam` core.cpp:5823; Android
`ProfileContentFragment.changeAntispam` :771; iOS `ProfileMainController.antispamTapped` :214) and
send the new ID to online contacts. The share menu gets the same action as «Сбросить ссылку» /
“Reset link”: «Старые ссылки и QR-коды перестанут работать. Контакты останутся.» / “Old links and QR
codes will stop working. Your contacts stay.” Since task 20 ([DESIGN-my-profile.md](DESIGN-my-profile.md), F2) Reset
link is the only button that changes it, and its question names the old ID too: «Старые ссылки, QR-коды и прежний ID
перестанут принимать новые запросы. Контакты останутся.» / “Old links, QR codes and your old ID will stop taking new
requests. Your contacts stay.”

Limit: Tox drops a request with a wrong nospam silently, so whoever opens an old link sees
"request sent" for ever. Nothing in a P2P network can tell them otherwise.

A name change needs nothing: the name in a link is only a hint.

## 11. The invitation page

### 11.1 Address and files

- nginx serves every `^/[a-z]$` (exactly one letter) with one page, `web/link.html`, so a kind added
  later already has a page. `/U` and `/u/x` stay 404; `/ru` keeps its 301 to `/ru/` (the Russian
  site's folder) and never reaches the invitation page; `/link.html` itself answers 404.
- Task 46 (22.12.2026): a kind with a link preview of its own (`tools/link-preview/previews.json`, today
  `u`, `g` and `a`) has its copy of the page, `web/link-<kind>.html`, which `scripts/generate-link-page.py`
  writes: `web/link.html` but for the preview between the `KHANDAQ-LINK-PREVIEW` markers (§11.4). nginx
  serves `/<kind>` with it (`try_files /link-$link_kind.html /link.html`) and every other letter with
  `web/link.html`; `/link-<kind>.html` itself answers 404 too.
- The page is in the site's 37 languages (task 25, `tools/site-i18n/languages.json`): the one the
  visitor chose on khandaq.org (`localStorage` `kq-lang`), else the first of the site's languages one of the
  browser's names (the rule of docs/APP-LANGUAGES.md, 2.1: Gurmukhi Punjabi is not the Shahmukhi of the site),
  else English; Russian and English are in the page and the script, every other language's
  words are fetched from `/<code>/link.json` (`scripts/build-site-languages.py` writes them; `connect-src
  'self'`). The picker in the header changes it without leaving the page, so the fragment stays put.
- The page parses `location.href` with a JavaScript port of `parse_link` (`web/assets/link.js`,
  `crypto.subtle.digest('SHA-256')` for the check) that MUST pass `link_vectors.json` under Node in
  the site checks. It reacts to `hashchange`.

### 11.2 What it shows

| Parse result | Page |
|---|---|
| ok `u` | «Вас пригласили в Khandaq» / “You're invited to Khandaq”, the key label, the buttons below |
| ok `g` | «Вас пригласили в группу в Khandaq» / “You're invited to a group on Khandaq”, the same |
| `unsupported_kind` that `exchange.link_payload` reads (kind `a`, 10.12.2026) | «Оформление для Khandaq» / “An appearance for Khandaq”, a line on what the link carries, no key label and no “invitation” caption; steps: on Android and iPhone or iPad the app opens the link (“Open in Khandaq”), on a computer Copy link and Settings › Appearance › Import appearance › Paste a link › Import (the phones' Import appearance has no paste); the buttons below, but the Google Play addresses carry no referrer and the install press copies nothing |
| `update` codes (an `a` that `link_payload` refuses as `unsupported_version` too) | "Update Khandaq to open this link" + the buttons |
| any other refusal | "This link is damaged" + the download section without "Open" |

A link of an appearance is not read further on the page: a look the app refuses (`damaged`, `newer`) is said in
the app, in its words. An app older than kind `a` (Android before 0.2.106, the desktop before 0.2.107, iOS before
1.4.38) answers the link with "update" by itself, so the page never asks to update for it.

On a computer the page first tries the installed app (§11.6): "Opening Khandaq" for about two
seconds, then the table above.

Buttons: **main** = the install/download row of the detected platform (the `#download` rows and
`detectPlatform` of site.js:98-122, same links, same release stamping); **Open in Khandaq** (Android:
`android_intent_url`; iOS and desktop: the scheme form; for `a`, `appearanceAddresses` of `web/assets/link.js`: the
intent falls back to the Play listing without a referrer); **Other platforms** (the full download list);
**Copy link**. Every address is built from fixed strings and the parsed, validated target — never
from the raw fragment. A download or a store opens only when a button is pressed.

### 11.3 Safety

- Nothing from the fragment enters the DOM but the label (`[0-9A-F]{6}`), through `textContent`.
  The name hint is not shown: doing it right needs NAMES in JavaScript with its 58 KB class table,
  and the app shows it a moment later anyway.
- No redirects, no `location = …` from link data, no `window.open` of anything but the fixed
  addresses. The one thing the page starts by itself is §11.6: a hidden frame at the scheme form of a
  checked link, once. `scripts/check-link-page.py` allows one frame and one address set on it in the
  published script, and the page's CSP lets a frame load `khandaq:` and nothing else (`frame-src
  khandaq:`).
- No visit statistics on this page (Yandex Metrica reports `location.href`, fragment included). Its
  nginx location sends a stricter CSP than the site's — `script-src 'self'` plus the shared
  theme-bootstrap hash, `connect-src 'self'`, no third-party hosts — and `Referrer-Policy: no-referrer`
  and `X-Robots-Tag: noindex`.

### 11.4 Previews in messengers

A crawler never sees the fragment and runs no script: the preview is the same for every link of a kind.
Since task 46 (22.12.2026) each kind of `tools/link-preview/previews.json` has its own (`web/link-<kind>.html`,
§11.1): what the link is, in Russian and English together (`<title>`, `og:title` and `twitter:title` are one
text of at most 70 characters, the description at most 200, so that a card shows them whole), and a large
picture (`summary_large_image`): a JPEG of 1200 by 630 under `/assets/og/`, at most 300 KB, with the
Khandaq mark of the app icon, the same words in Russian and English and chat bubbles at the sides.
Everything that matters is inside the middle 630 by 630, which some apps cut the picture down to; the
bubbles may go. `tools/link-preview/render-cards.mjs` draws it (headless Edge, then ImageMagick), and a
picture that changes gets a new name (`-v2`), since a crawler keeps a picture by its address. The pictures
go out with the site's headers but one, `Cross-Origin-Resource-Policy: cross-origin`
(`infra/nginx/khandaq-og-security-headers.conf`), as other sites and apps show them; the rest of
`/assets/` keeps `same-origin`. Any other
letter keeps the shared preview of `web/link.html`: the title «Вас пригласили в Khandaq», the app icon,
one line of description in Russian and English.

No invitation page carries a tag that gives it an address of its own (`og:url`, `rel=canonical`,
`twitter:url`, `al:*`, `<base>`, a refresh): a service could show or open that address in place of the
link, and the key after `#` would be lost. `scripts/check-link-page.py` checks all of this. On the
page itself «Приглашение в Khandaq» / “Khandaq invitation” is the caption above the heading. That is the
price of a server that knows nothing: the preview tells the kind of a link, never whose it is.

### 11.5 Browsers inside other apps

Social and messaging apps often open links in their own web view, where Universal Links and App Links
do not fire. The page detects them by user agent (the web views of social and messaging apps, matched
by their user agent tokens in `web/assets/link.js`; any Android web view: `; wv)`), and shows "Open in
Khandaq" first plus «Открыть в браузере» / “Open in your browser” with the menu hint for that app
and Copy link. On iOS 17+ the browser button MAY use `x-safari-https://` (reported to work, not in
Apple's documentation). **None of this is verified on devices in stage 1**: it is from the platforms'
documentation and public reports; stage 3 checks each row (§14).

### 11.6 Opening the installed app by itself (task 22, 06.12.2026)

A link shared to someone who has Khandaq should open the contact's or the group's card in the app, not
the invitation. Where the app is installed and the system routes the link to it, the page never
loads; where the page does load, it does what each platform allows:

| Where the page is open | What happens | Why |
|---|---|---|
| A computer (Windows, macOS, Linux) in a Chromium browser (Chrome, Edge, Yandex, Opera) or Firefox, not inside another app | On load, once per link, the page puts a hidden frame at the scheme form (`khandaq://u/<body>`, `build_link` of the checked target; `khandaq://a/<body>` for an appearance, whose import preview the desktop opens from it) and says "Opening Khandaq" with the key label and no buttons. The browser asks "Open Khandaq?" (an installed app registered the scheme, §3) or, with no app, does nothing. If within `OPEN_WAIT_MS` (1800 ms) the page neither loses the focus nor is hidden, it shows the invitation of §11.2. If it does (the prompt or the app came up), it waits until the visitor is back on it, then shows the invitation, whose "Installed already? Open in Khandaq" tries again. | The desktop has no Universal Links (§Decisions), so the scheme is its only door. A frame, not the page itself: an unregistered scheme then fails silently inside the frame in Chromium and Firefox (measured in headless Chrome: "does not have a registered handler", the page stays), and the page is never navigated away. Chromium launches an app scheme without a gesture only once until the next gesture, so "once per link" is also all it would allow. |
| Safari on a Mac | Nothing by itself: the invitation and its button. | Safari may answer an unknown scheme with an alert that the address is invalid. |
| Android, Chrome or another browser | Nothing by itself. With the app installed and its App Links verified (§3), a tap on `https://khandaq.org/<kind>#<body>` in another app opens the app and the page never loads. The page loads when the app is missing, or the link was typed or opened from within the browser, or the build's certificate is not in `assetlinks.json` (testers' APKs); there "Open in Khandaq" is the `intent:` address with `S.browser_fallback_url` to Play. | Chrome starts no app from an `intent:` address without a user gesture, so firing it on load does nothing in the case that matters; verified App Links do the job before the page exists. |
| iPhone and iPad | Nothing by itself. Universal Links open the app when a link is tapped in another app: the AASA pattern `"/": "/?"` matches every one-letter path, `/u`, `/g` and `/a` alike, and leaves the fragment and query free (§3). | Safari alerts "the address is invalid" for an unknown scheme, so the page never fires `khandaq://` unasked. A link typed in Safari or opened from a page of khandaq.org itself stays in Safari by Apple's rule; the button is there for it. |
| A browser inside another app (§11.5) | Nothing by itself: the note, "Open in your browser" and "Open in Khandaq". | Their web views often refuse app schemes and Universal Links. One messaging app hands an https link to the system first on iOS, which opens the app when it is installed; on Android it opens its own web view, where the page shows the browser button (assumption from that app's behaviour, not checked on a device in this task). Its desktop version opens the system browser, which is the computer row. |

The link never travels in a query: the frame's address is the app scheme, which no server sees, and the
page itself keeps the body in the fragment. Without JavaScript nothing of this runs and the page is the
static invitation with the download list.

## 12. Short aliases (`/u/<alias>`): reserved, not built

An alias needs a registry on our server: names to keys. That brings a database and its backups,
name squatting and impersonation ("Khandaq", "Support", a famous name) and therefore moderation and
an appeals process, signed records (the server must not be able to swap the key behind a name
unnoticed: each record signed by the key it points to, clients verifying the signature), a lookup
on every open (the server learns who opens whose link, the very thing the fragment avoids), and an
outage mode. That is the owner's decision, not a step of this wave. The form is reserved so that
clients released now already say "update" for it.

## 13. Per-platform entry points (where the contract goes)

- **iOS:** parser and router replace `AirContactLink` (AirNewContactModel.swift:116-168) and the
  link half of `GroupJoinHelper.normalizedGroupChatIdHex` (GroupJoinHelper.swift:11-40); entry from
  `SceneDelegate` (AppDelegate.swift:574-599: add `scene(_:continue:)` and
  `connectionOptions.userActivities`, which nothing reads today) and `AppCoordinator.handleInboxURL`
  (AppCoordinator.swift:197-208). Group links today skip the gate: dropped on the sign-in pages
  (LoginCoordinator.swift:88-94) and shown under the PIN lock — both fixed by the one router.
  `khandaq://share` and `khandaq://qa/…` stay platform routes dispatched before the router.
  Entitlements: add `com.apple.developer.associated-domains` = `applinks:khandaq.org` to
  `Antidote/Antidote.entitlements` only (not the extensions).
- **Android:** a new exported `LinkActivity` (no UI, `noHistory`) takes the three VIEW filters
  (https verified, khandaq, tox) instead of `ShareActivity`, whose `onNewIntent` is empty
  (ShareActivity.java:231-235: a link to a running app is dropped) and which refuses VIEW links when
  sharing to the app is off (:81-86). The pending store replaces `ToxLink`'s 5-minute in-memory
  slot (ToxLink.java:51-56) and its cold-start race (`onResume` can run before `orma`,
  MainActivity.java:824, 830-893).
- **Desktop:** `AppManager` argv accepts what `parse_link` calls ours, not only `tox:` (today
  anything else exits with "Invalid argument", appmanager.cpp:351-366); `FileOpenRouter` takes
  `khandaq` too (fileopenrouter.cpp:33-49); the IPC "uri" handler moves from `Widget`
  (widget.cpp:5609-5614, unregistered at the login screen, events dropped after 5 s, ipc.cpp:262-266)
  to `Nexus`, which holds the pending link until sign-in. The IPC event grows from 128 to 4096 bytes
  (IPC protocol 3), so an older running build and a newer one do not hand links to each other.

## 14. Tests every implementation MUST add

1. A vector test over `tools/links/link_vectors.json`, all five sections, read from the repository
   path (desktop: `${CMAKE_SOURCE_DIR}/../tools/links/link_vectors.json` like the design tokens test,
   cmake/Testing.cmake:148-152; Android: `../../../tools/links/link_vectors.json` from `app/`, like
   FileResumeTest.java:282; iOS: the file added to `AntidoteTests` as a resource; site: Node).
   `display_name` needs the platform's NAMES implementation; until it exists the test compares
   `name_hint` and skips `display_name`.
2. Cold and warm start: a link arriving before the profile exists, at the sign-in screen, under the
   PIN lock, and with the app open, for each kind — the card opens exactly once, after unlock.
3. "Nothing without a tap": open every route vector's link and assert no friend request, join,
   accept or unblock happened; then tap Add twice fast and assert one request.
4. Pending TTL, last-wins, delivery clears the slot.
5. Stage 3, on the real domain, a manual matrix: installed / not installed × profile / no profile ×
   Safari, Chrome, Firefox, Samsung Internet, the web views of social and messaging apps, the
   camera's QR reader; desktop Chrome, Firefox, Edge, Safari with the app installed by the installer,
   the portable zip and the `.deb`.

## 15. Compatibility and extension

- Old clients: an iOS or Android build without App Links leaves an https link to the browser. The
  page's "Open in Khandaq" reaches the old build through the `khandaq` scheme it already registers,
  and the old build ignores the unknown address (iOS logs it, ActiveSessionCoordinator.swift:683;
  Android leaves its share placeholder open, ShareActivity.java:189-196). Pasted into New contact or
  scanned as a QR code, the link still gives the right ID (§0; checked on all 51 person links of the
  vectors). Old desktop builds exit on a `khandaq:` argument. So the page always offers the store /
  download as well, and the apps' release notes say "update to open links".
- Legacy links keep working through the same router.
- **A new kind** (`m`, `c`, …): its fields after the version, its handler, vectors, one row in §2.1.
  No AASA, manifest or nginx change.
- **A new version of a kind**: bump `max_version` in the clients first, keep building the old
  version until most clients understand the new one, then switch the builders. The envelope (§2)
  and the check never change.
- Contract changes bump `contract_version` in `link_vectors.json` and the reference together.

## 16. A web address in the words of a message: where it ends

Any web address, not only a Khandaq link. A bubble shows it as a link, a tap opens it and Copy Link copies it, so every
client MUST end it at the same character. The reference and the vectors: `tools/links/build_url_end_vectors.py`
(`--check`, `--show TEXT`) and `tools/links/url_end_vectors.json`.

1. An address starts with `http://`, `https://`, `www.` or `pic.`, at the start of the text or after anything but a
   letter, a mark, a digit or a connector (`_`): white space, a quotation mark (`" ' « » “ ” ‘ ’`), a bracket
   (`( [ { „ 「 《 （ )`), a sign (`, ! * / = . : ; ?`), an emoji. The sign before it is not part of it. A word glued to the
   scheme is: `lookhttps://`, `2https://` and `_https://` start no address, `1)https://` and `see,https://` do. An
   address that holds another (`https://web.archive.org/web/2020/https://example.com`) is one address.
2. It runs on over letters, marks and digits of any script, connectors (`_`), the two joiners (U+200C, U+200D) and
   `- ; / ? : @ & = + $ | . ! ~ * ' ( ) [ ] % # ,` and U+263A. Anything else ends it: white space, a quotation mark
   (`"`, U+00AB, U+00BB), an ellipsis (U+2026), a dash, an emoji, an Arabic or a Chinese comma.
3. From its end the signs of the sentence are taken off, one by one: `. , : ; ! ? ' * |` and U+263A (`ending` in the
   vectors).
4. A closing `)` or `]` at its end stays when the address opened it (`Halal_(food)`), else it is taken off. An opening
   one at its end is taken off. So `"https://x"`, `«https://x»`, `[https://x]` and `'https://x'` are all `https://x`:
   a closing quotation mark ends the address (rule 2), but `'`, which rule 3 takes off.
5. Every other sign stays at its end: `=`, `&`, `-`, `_`, `/`, `#`, `%`, `+`, `~`, `$`, `@`. `?` and `!` inside it stay.
6. At least two characters are left after the scheme, or after `www.`; else it is no address.

The signs are the desktop's (`stripSurroundingChars`: `? . ! : ,` and the wrapping `( ) [ ] " '`) with `;`, `*`, `|` and
U+263A added. The desktop takes a wrapping sign off only when the word starts with its pair, and runs an address on to
the next white space. The starts of rule 1 were Android's (`. : ; ? - ] < (`); since 9 December 2026 any sign starts
one, so that an address in quotes, in brackets or in a numbered list stays a link where iOS and the desktop showed one.

Android (`WebAddress`), iOS (`WebAddress`, `ChatMessageLinks`) and the desktop (`TextFormatter::highlightURI`, on the
words as the bubble escapes them) do this. iOS keeps its data detector for what this section does not look for, an
e-mail address and an address of another scheme the words write (`ftp://`), and cuts the end of the latter by rules 3
and 4; the desktop keeps its patterns for the other schemes (`ftp://`, `mailto:`, `tox:`). No client links a domain
without a scheme (`example.com`), a telephone, a date, a time or a place (decision X-4, 10.12.2026), nor a `#hashtag`
or an `@word`, which Android linked to twitter.com until 12.12.2026 (a group's `@handle` of a member is a mention, which
opens the member: DESIGN-group-contacts-private-mentions.md, "Showing"). iOS linked them
through the system's data detectors; its bubble now turns them off and draws the links of this section itself. A caption
on Android is linked as a text is (`ChatCaptionHelper.show_caption`), since 9 December 2026; the system linked it before
(`Linkify`), by rules of its own, a domain without a scheme too.
