# My profile (task 20)

The page about yourself, today titled "You", on Android, iOS, macOS, Windows and Linux: who you are first, then what
you do with your link, then a compact QR code that opens full screen.

Status: **contract, 3 December 2026.** The lead decided the forks F1 to F10 the same day (section 1). It rests on the
audit of the three clients on `origin/master` 9cb8ae202. Where the clients stand is row PRF-04 of
[PARITY.md](PARITY.md). The owner's words: "Can this page be changed somehow? You open it and
half the page is a QR code." Today the QR card is the first element and as wide as the column: 358 pt on a 390 pt
iPhone (at most 400 pt / 400 dp), 270 px on its plate on the desktop.

## 0. Decisions

| # | Decision | Rule |
|---|---|---|
| D1 | Order | Identity (photo, name, own state), status, four actions, the QR card. The QR card is at most 160 a side. |
| D2 | Full screen | A tap on the QR card opens the code full screen: black on white, the largest whole-module size up to 400, the screen at full brightness on the phones while it is shown, restored after. Since 19.12.2026 on both phones (inbox #182, "at night it blinds"; Android #1868, iOS after it): no brighter by itself; Brightness under the code turns full brightness on and off, restored as the page closes. |
| D3 | Scannable when small | Whole device pixels per module, at least 2 pt / dp / px a module, a quiet zone of at least 4 modules, the error correction each client uses today. A test decodes the image the page draws. |
| D4 | Nothing is lost | Every element of today's page has a place (section 3). Name and status are still edited where they stand, with today's saving rules. |
| D5 | Reset link | Keeps its name and its confirmation (F1), and is the one change of the antispam (F2). Its tile carries a danger glyph. |
| D6 | Own state | The own node's state in short words (Online, Connecting, Offline) with the dot of the "you" block; how it is linked (Direct, Via a relay, Not yet), the Link row of the Network screen, in Details as Connection. No new meaning. |
| D7 | More (three dots) | A real menu of five actions, each one also on the page (F3). |
| D8 | One structure | The same order on every client; where there is room the QR card stands beside the identity block. |
| D9 | Tokens | Sizes, colours and type from `design/system/tokens.json`; four new size tokens (section 5), three new glyphs. |

## 1. Forks, decided by the lead on 3 December 2026

Every proposal below was taken. F3: Log out is in the menu because it exists on every client with the same meaning
and its own question (iOS `logoutTapped`, Android `logOut`, the desktop's `askLogout`), which the menu item asks
too. F7: the brightness is raised only while the code is shown, and given back when it closes and when the app goes
to the background.

| # | Question | Decision | Why |
|---|---|---|---|
| F1 | The label of the fourth tile | Keep "Reset link" / "Сбросить ссылку" / "إعادة تعيين الرابط" / "重置链接", not "Новая ссылка" | It exists on all three clients in four languages and matches its question ("Reset link?") and its toast ("Link reset: share the new one"). "Reset" says the old one ends; "New link" reads like a second link next to the first, which undersells as much as "Update the QR code". The tile's glyph is drawn in `danger` on `danger-soft`, as the verb of its question already is on the phones. |
| F2 | Change antispam and Reset link are one operation (a new nospam) under two names on every client; 19A calls it a duplicate | Keep one entry, Reset link, and give its question the whole truth: "Old links, QR codes and your old ID will stop taking new requests. Your contacts stay." Details keeps showing the antispam part. | Two buttons that do the same thing with different words make a person think they differ. |
| F3 | More (three dots) | It exists, with Edit name, Edit status, Change photo, Show QR code, Log out | The owner drew it in both mock-ups; each item works and has a test. The alternative is no button at all (task 19: no dead controls). |
| F4 | The page title | "My profile" / "Мой профиль" / "ملفي الشخصي" / "我的资料"; the "you" block keeps "You" | The owner's mock-ups; "Opens your profile" is already the hint of the "you" block. |
| F5 | The state pill | A tap opens the Network screen, as the line under your name on Air does | Same target, same words, so it cannot be a dead control. |
| F6 | Error correction | As today: M on iOS and the desktop, L on Android (zxing's default, no hints) | No change to what cameras read in this task; the sizes below hold for the worst case of all three. Unifying Android on M is one line and can follow. |
| F7 | The iOS full-screen viewer (`QRViewerController`) | Reuse it and fix it: tokens, the page's renderer, the brightness actually raised | It saves and restores the brightness but never raises it. The contact and group dossiers use it too and get the same fix. |
| F8 | The desktop's question of the antispam change | `AirDialog::Verb::Danger`, as the phones | Today it is ink, which looks like a harmless change. |
| F9 | Before the ID exists | The four tiles disabled, the QR card says "Loading your ID" | Share, Copy link and Copy ID return silently on iOS and Android today (19A, "half-done"). |
| F10 | Background | The theme's `bg`; no chat background on this page | Task 16 backgrounds belong to conversations; the page follows the theme as every page does, black included once APP-01 lands. |

## 2. Layout

### 2.1 Phone (iOS, Android), and any place narrower than 576 of room

Top to bottom, in the page column (`space-16` margins, sections `space-24` apart), on `bg`:

1. **Header.** The system bar of the client: back (iOS chevron, Android up arrow), the title "My profile", More
   (three dots, glyph `more`, `target-ios` / `target-android`) at the end edge. iOS: a bar button with a `UIMenu`.
   Android: items of the toolbar's own menu, shown on this tab only.
2. **Identity**, centred. The photo or your initials on your ink tile at `avatar-large` (96), radius `sheet`, with
   the state dot (`icon-small` 16 inside a `stroke-focus` ring of `bg`) at its bottom end corner. A tap opens
   today's photo menu. Under it the name in `display`, `ink`, wrapping, centred, with the `edit` glyph (`icon-small`,
   `ink-3`) after it. Under the name the pill: `chip` high, `sunken`, radius `round`, the `dot` (8) in the colour of
   the "you" block (`live` online, `ink-3` connecting and restricted, `danger` no network) and the state in short
   words in `label`, `ink-2`: Online (direct or via a relay), Connecting (the Network screen's title, for a
   restricted network too, as NET-01 says elsewhere), Offline. Technical words stay off the first screen (task 19): how the node is linked is in
   Details. When the words wrap (the largest text in a narrow place) the dot stays beside the first line, inside
   the pill, which keeps the ends of a one-line pill.
3. **Status card.** `surface`, radius `card`, padding `space-16`: an opening quote in `display`, `ink-3`, at the
   start; the status in `body`, `ink`, wrapping; the `edit` glyph at the end. Empty: today's placeholder "A line
   your contacts see" in `ink-3`, so the card is never blank.
   Under the card, apart by `space-8`, one row on `surface` (task 19C, CNT-11): **Status**, its value Online, Away or
   Busy (the desktop's Status menu), the chevron at the end; a tap offers the three, the one chosen checked. It is
   kept on the device and told to Tox at each start. Nothing sets Away by itself on a phone.
   **Android since the redesign v2** (17.12.2026, the kit's profile), items 2 and 3: the photo in the kit's corners
   (`avatar-corner`) with the camera (`air_photo_action` 36, ringed with `bg`) a little past its bottom end corner,
   the press veil in the photo's corners; the dot of the node only before the words, which stand on no ground, a
   button of `target-android` height, the words in `live` while online and `ink-2` otherwise; the edit glyph is the
   kit's `pencil` in `ink-2`; no status card and no quote: the status is a line in `body`, `ink-2`, centred under the
   state with the pencil after it, edited where it stands as before; the Status row carries `circle-dot`.
4. **Actions.** Four tiles, `surface`, radius `card`, `space-8` apart: a `tile-phone` (40) circle with an `icon` (20)
   glyph, under it the label in `caption`, `ink`, centred, at most two lines, no word broken. Share profile (`share`,
   new), Copy link (`link`), Copy ID (`copy`), Reset link (`refresh`, new, in `danger` on `danger-soft`; the others
   `ink` on `sunken`). One row of four when every label fits its tile; else two rows of two; else one tile per row,
   glyph at the start and the label beside it (the largest text sizes).
   **Android since the redesign v2** (the kit's profile): two rows of two, else one a row; no circle, the `icon` (20)
   glyph over the label (`label`, semibold), at least 76 high; Share profile is filled in `accent` under `on-accent`
   (the Android button radius, `sunken` while it waits); the others are `surface` plates, their glyph in `accent`,
   Reset link's in `danger`. Item 5: "Make bigger" (the `maximize-2` glyph, `label`, `accent`) under "Scan to add me"
   while there is a code; the whole card stays the one button and TalkBack hears its hint as before.
5. **QR card** "My QR code". `surface`, radius `card`, padding `space-16`, one button. At the start: "My QR code"
   (`heading`) over "Scan to add me" (`caption`, `ink-2`). At the end: the code on `fixed-white`, radius `card`,
   `qr-compact` (160) a side, modules in `fixed-black`. When the words do not fit beside the code (large text), they
   stand above it and the code is centred. A tap opens the code full screen (section 4).
6. **Details**, a disclosure row closed on every opening (`chevron-down` turns): opened, first **Connection** (the
   value of the Network screen's Link row: Direct, Via a relay, Not yet; caption `ink-3`, value `body`, in the
   direction of the language), then the ID in its three named parts as today (left to right in every language).
   Sign-in, which shows an ID too, has no Connection.
7. **Password and PIN**, the row of today.
8. **Log out** with what it means, then **Delete the profile from this device** apart at the bottom, as today.
   **Android since the redesign v2** (the kit's profile), items 6 to 8: Details is a row of the kit (the `id-card`
   glyph in `accent`, the words in `body`, `chevron-down` at the end) and its parts open under it on the same plate
   as Password and PIN (`key-round`); Log out (`log-out`, what it means as the row's quiet line) and Delete the
   profile from this device (`trash-2`, the danger row) share the last plate, a hairline between them.
   Their questions, and Reset link's, are the kit's question card from below (`AirQuestion.confirm`): over the
   question in `display` stands its hero, centred (Reset link's `refresh` and Log out's `log-out` in `accent` on a
   `sunken` disc of `hero-disc`, our own photo or initials for Delete), then the same words centred, the verb filled
   (Reset and Delete, with `trash-2`, in `danger`; Log out in `accent`) and Cancel as a link under it, where the focus
   starts when the verb cannot be taken back. Same words, same verbs, same work after them; the second space keeps
   its own question. Every other question of the app is the sheet it was.

On a 390 x 844 phone items 1 to 5 fit the first screen; the code takes under a fifth of the height.

### 2.2 Desktop (macOS, Windows, Linux), iPad, Android tablets

The content column keeps `text-measure` (760), centred, as today. The page heading "My profile" in `display` with
More (an `AirIconButton` with the `more` glyph) at its end; the desktop has no back button (its sidebar stays).

- **Room of at least 576** (`list-column` 352 + `space-32` + the QR column of 160 + 2 x `space-16`): the identity
  block and the status card stand at the start, the QR card at the end, upright (the code over its two lines). The
  four tiles span the width under both.
- **Less room**: the phone order of 2.1.

Then Details (closed), and the desktop's own sections as today: Password (its state, Set or Change, Remove), the
profile file (its name, Rename, Export, Show in folder), Log out, Delete.

The same widths decide on the iPad's detail column and on an Android tablet: there is one rule, not a device list.

### 2.3 Every client

- Right to left: the order mirrors (the More button, the glyphs after the name, the words of the QR card), the code
  and the ID never do.
- Light and dark today; the black themes of APP-01 by the same tokens when they land.
- Large text: nothing is cut. Tiles go to two rows, then to one column; the QR card stacks; names and status wrap.
- A screen reader reads the identity as one element ("Samir, Online"), each tile as a button, the QR card as
  "QR code of your link, button, Opens the code full screen", Details with its expanded state.

## 3. Old to new

| Today | iOS | Android | Desktop | New place |
|---|---|---|---|---|
| QR card at the head, as wide as the column | `air.you.qr` | `SquareCard` | `youQr` | QR card at the bottom of the first screen, 160; tap: full screen |
| QR hint | a11y only | a11y only | "Scanned in New contact on a phone" | "Scan to add me" on the card; the a11y name "QR code of your link" |
| Share | `air.you.share` "Share link" | "Share profile" | `youShare` menu | Tile 1 "Share profile"; the desktop tile opens its menu: Copy invitation, Copy QR code, Save QR code |
| Copy link | `air.you.copyLink` | button | `youCopyLink` | Tile 2 |
| Copy ID | `air.you.copy` | row | `youCopyId` under Details | Tile 3 |
| Reset link | `air.you.resetLink` | row with its consequence | item of the Share menu | Tile 4, danger glyph, the same question first |
| Photo, 64 beside the name | `air.you.photo` | tile | `youPhoto` | Avatar 96 at the head; the same menu; More: Change photo |
| Name, heading and framed field | `air.you.name` | EditText | `youName` | Display line under the avatar, framed only while edited; More: Edit name |
| Name error (NAMES 3) | `nameNote` | `nameError` | `youNameError` | Under the name, as today |
| Status, heading and framed field | `air.you.status` | EditText | `youStatus` | Status card; More: Edit status |
| Status (Online, Away, Busy): the desktop's Status menu; hidden on the phones | | | Status menu | The Status row under the status card on the phones (`air.you.ownStatus`, task 19C, CNT-11); the desktop keeps its menu |
| none | | | | The state pill (Online, Connecting, Offline); tap: Network screen |
| none (the Network screen's Link row) | | | | Details: Connection, first (`air.you.connection`, `youConnection`) |
| Details: the ID in three parts | `air.you.id` | plate | `youId` | Details, closed; the same parts when opened |
| Change antispam | `air.you.antispam` | row; and a debug button `new_nospam_button` that changed it at a tap | `youAntispam` | Gone: Reset link is the one change of the antispam (F2); its question names the old ID too. The debug button is removed |
| Password and PIN | `air.you.security` | row | Password section | As today |
| Profile file | | | `youFileName`, Rename, Export, Show in folder | As today (desktop) |
| Copy QR code, Save QR code | | | Share menu | Share menu, and the full-screen dialog |
| Log out with its note | `air.you.logout` | button | `youLogout` | As today; More: Log out |
| Delete the profile | `air.you.delete` | button | `youDelete` | As today |

The identifiers of today stay on the element that does the same thing, so the tests that find them keep finding them.
New ones: `air.you.presence`, `air.you.qrCard`, `air.you.more`, `air.you.details` (iOS); `youPresence`, `youQrCard`,
`youMore`, `youDetails`, `youResetLink` (desktop); view ids of the same names on Android.

### Editing

The name and the status stay the fields they are, with today's rules: saved when editing ends (Done, a tap
elsewhere, focus out; Enter on the desktop), within the bytes Tox carries, an emptied name taking the old one back,
a name the rules refuse kept in the field with its error until it is fixed, Esc taking the edit back on the desktop,
Fix of the name band opening the field with its suggestion. What changes is how they look at rest: no frame, the
ground of their place, the `edit` glyph after them. A tap anywhere on the name or the status card puts the caret in
the field and frames it as today (`raised`, the `ink` line). iOS moves the name from a one-line `UITextField` to the
wrapping text area the status uses, so a long name at a large size wraps instead of being cut.

## 4. The code

### 4.1 Payload and level

Unchanged: your link (`docs/LINKS.md` section 5), 107 bytes without a name and at most 194 with the longest name hint
(64 UTF-8 bytes, base64url). Levels as today (F6).

| Client | Encoder | Level | Versions of the own link | Modules with a 4-module quiet zone |
|---|---|---|---|---|
| iOS | `CIQRCodeGenerator` (mixed segments) | M | 5 to 9 | 45 to 61 |
| Android | zxing `MultiFormatWriter`, byte mode | L | 6 to 9 | 49 to 61 |
| Desktop | libqrencode, 8-bit | M | 7 to 10 | 53 to 65 |

### 4.2 Sizes

| Token | Value | Use |
|---|---|---|
| `qr-compact` | 160 | The side of the code on the QR card, quiet zone included |
| `qr-module-min` | 2 | The smallest side of a module on screen |
| `qr-max` | 400 | The largest side full screen (today `air_you_qr_max` on Android and `AirQRView.maxSide` on iOS) |
| `avatar-large` | 96 | Your photo at the head of the page |

The module is a whole number of device pixels: `floor(side_px / (modules + 8))`, the rest added to the white margin.
If that is below `qr-module-min` times the scale, the code grows to `(modules + 8) * qr-module-min` instead of
shrinking. The worst case, 65 modules at 160, is 2 px a module at 1x on the desktop (0.53 mm on a 96 dpi screen);
on an iPhone at 3x 61 modules give 7 px (2.3 pt, 0.39 mm at 460 ppi); on Android at 2.625x, 6 px (2.3 dp, 0.36 mm at
420 dpi). The full-screen code
of a 390 pt phone is 342 pt: 5.6 pt a module at worst.

### 4.3 Full screen

| | iOS | Android | Desktop |
|---|---|---|---|
| What | `QRViewerController`, fixed (F7), presented over the page | A full-screen dialog over the activity | An `AirDialog` over the window |
| Content | "My QR code", the code, your name, "Scan to add me", Done | the same, Close and Back | the same; Copy QR code, Save QR code, Close |
| Size | the largest whole-module side up to `qr-max` inside `space-24` margins; our own code (with the ID and its copies) up to `qr-page`, the page `space-16` from the sides | the same (QA 20.12.2026: before, our own code came to 355 on a phone 411 wide and the copies stood under Share, out of sight) | the largest whole-module side up to `qr-max` inside the `dialog` width |
| Brightness | nothing by itself (inbox #182, 19.12.2026): Brightness under the code and its words (`settings_wallpaper_brightness`, the kit's sun glyph, as wide as its words; a switch for VoiceOver: a button, selected while on) sets `UIScreen.main.brightness = 1`, a second tap gives the earlier value back; while on, the earlier value comes back when the app resigns active and full brightness again when it comes back; the earlier value back on disappear, Brightness off for the next opening. Before, `UIScreen.main.brightness = 1` on appear | nothing by itself (inbox #182, 19.12.2026): Brightness under the code (the wallpaper's word, the sun glyph; a switch for TalkBack) sets `screenBrightness = BRIGHTNESS_OVERRIDE_FULL` on the dialog's window only, a second tap `BRIGHTNESS_OVERRIDE_NONE`; the system restores it when the window goes | n/a: none of the three desktop systems lets a program set the display's brightness without privileges |

Android since the redesign v2 (17.12.2026, the kit's "My QR code"): the dialog draws the kit's bar on the surface,
the arrow that closes it (TalkBack: Close, the words of the button it replaces) and the title; under it on `bg` the
code, the name in `display` and "Scan to add me". Our own code (`AirQrFullScreen.showOwn`: My profile, the profile
card of Settings since W1, New contact's bar) adds the whole ID on its card in groups of four, Copy ID and Copy link
side by side as the kit's pair (`caption` words and `space-8` sides, so "Скопировать ссылку" stands on one line on
a phone 411 wide), and Share profile filled in `accent` at the foot, with the same clipboard words and the same
link to another app as My profile's tiles. For an appearance's code, the code stays alone.

### 4.4 The decode test

Each client, in its unit tests, on the image the page itself draws (not on the encoder's matrix):

1. Two payloads: the link of a fixed test ID without a name and with a name hint of 64 bytes.
2. The QR card laid out at its real size and rendered at the scales: iOS 2x and 3x; Android 1.0, 2.0 and 2.625
   (Robolectric qualifiers); desktop device pixel ratio 1 and 2 (offscreen).
3. Decoded with the decoder each client already has: iOS `CIDetector` (`CIDetectorTypeQRCode`), Android zxing core's
   `QRCodeReader` on the JVM, the desktop's quirc.
4. Checked: the text equals the link; every module is the same whole number of device pixels and at least
   `qr-module-min` times the scale; at least 4 modules of white on each side; the level read back is the client's.

## 5. Shared work before the clients

- Tokens `qr-compact`, `qr-module-min`, `qr-max`, `avatar-large` in `design/system/tokens.json`, generated for the
  three clients (`build.py`); glyphs `share`, `refresh`, `more` in the sprite of `design/system/index.html`, generated
  the same way.
- `design/DESIGN.md`, "You on the phone", rewritten to this order and pointing here; the "you" tile of iOS grows
  into the avatar instead of the QR card.
- `docs/PARITY.md`: a row PRF-04 "My profile: identity first, the actions, a compact QR code that opens full
  screen", `no` on every client with this contract as the next step, then `yes` per client in its own commit.

## 6. Strings

New or changed, in the four languages. Today's strings for Copy link, Copy ID, Reset link and its question and
toast, Details, Password and PIN, Log out and Delete stay.

| Use | en | ru | ar | zh |
|---|---|---|---|---|
| Page title | My profile | Мой профиль | ملفي الشخصي | 我的资料 |
| QR card title, full-screen title | My QR code | Мой QR-код | رمز QR الخاص بي | 我的二维码 |
| QR card hint | Scan to add me | Отсканируйте, чтобы добавить меня | امسح الرمز لإضافتي | 扫码添加我 |
| QR card, screen reader hint | Opens the code full screen | Открывает код во весь экран | يفتح الرمز بملء الشاشة | 全屏显示二维码 |
| Tile 1 (iOS today "Share link") | Share profile | Поделиться профилем | مشاركة الملف الشخصي | 分享个人资料 |
| More, screen reader | More | Ещё | المزيد | 更多 |
| More: Edit name; the name's hint | Edit name | Изменить имя | تعديل الاسم | 编辑名字 |
| More: Edit status; the card's hint | Edit status | Изменить статус | تعديل الحالة | 编辑状态 |
| More: Change photo | Change photo | Изменить фото | تغيير الصورة | 更换头像 |
| More: Show QR code | Show QR code | Показать QR-код | عرض رمز QR | 显示二维码 |
| Before the ID exists (Android has it) | Loading your ID | Загружаем ваш ID | جاري تحميل معرفك | 正在加载你的 ID |
| Reset link question (F2) | Old links, QR codes and your old ID will stop taking new requests. Your contacts stay. | Старые ссылки, QR-коды и прежний ID перестанут принимать новые запросы. Контакты останутся. | ستتوقف الروابط ورموز QR ومعرّفك القديم عن استقبال الطلبات الجديدة. تبقى جهات اتصالك. | 旧的链接、二维码和旧 ID 将不再接收新的请求。联系人会保留。 |

| The pill, online (direct or via a relay) | Online | В сети | متصل | 在线 |
| The pill, connecting (a restricted network too): the Network screen's title as it is | Connecting | Подключаемся | جارٍ الاتصال | 连接中 |
| The pill, no network | Offline | Не в сети | غير متصل | 离线 |
| Details: Connection | Connection | Связь | الاتصال | 连接方式 |
| Status row (task 19C, CNT-11) | Status | Статус | الحالة | 状态 |
| Its values | Online, Away, Busy | В сети, Отошёл, Занят | متصل، بعيد، مشغول | 在线、离开、忙碌 |

The pill's words are `air_you_presence_online` and `_offline` with `air_network_title_connecting` on the phones, and
`AirStrings::presenceText` on the desktop; no ellipsis, which the design bans from interface words. The value of
Connection is the Network screen's Link row as it is: `air_network_link_*` on the phones, `networkLinkText` on the
desktop ("Direct", "Via a relay", "Not yet"). Its name is the Link row's in Russian, Arabic and Chinese; English says
Connection because "Link" on this page would read as the link of the profile.

## 7. Tests each client adds

Red on the code before, where it can be:

1. **Order and size** (red): identity above the QR card; on 390 x 844 the code is `qr-compact` and items 1 to 5 lie in
   the first screen; on the desktop with 576 of room the QR card stands beside the identity block.
2. **Element map** (red where an element moves): every identifier of section 3 is on the page and does what it did,
   the copies checked on a fake clipboard (never the real one).
3. **Decode** (section 4.4): green on the old code too; it guards the compact size.
4. **Reset link asks first** (red: the tile): the tile opens the question; the antispam is the same until the verb;
   a new one after it, the code redrawn.
5. **Before the ID** (red): the tiles are disabled and the card says "Loading your ID".
6. **More**: each item does its action; none is dead.
7. **Full screen**: opened from the card; the brightness raised by Brightness only (inbox #182) and given back
   (through a seam the test owns, never the real screen); Android: the dialog window's `screenBrightness`; iOS:
   `YouScreenSnapshotTest.testTheCodeIsAtFullBrightnessOnlyByBrightness`, and the UI test
   `testMyQrCodeIsBrightOnlyByBrightness` reads Brightness as selected and not in the tree of the simulator.
8. **Large text and right to left**: no label cut or broken in a word at the largest size and in Arabic.
9. **Pictures before and after**: iOS snapshots light, dark and right to left; desktop offscreen renders; Android
   Robolectric NATIVE renders, labelled "not a device".
10. **Short words and Connection**: the pill's words for each of the five states; Connection says the Link row's
    value for each; it stands first in Details and reads in the language's direction; the dot on the first line when
    the words wrap. Android: nothing changes the antispam at a tap.
