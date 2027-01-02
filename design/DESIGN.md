# Khandaq design language: direction B, Air

The working design language for every Khandaq client: iOS, Android, desktop and the site. New screens
are built only from what is written here and shown on the design system page. Research and the
design plan behind it are in `docs/research.md` and `docs/design-rules.md` (local, Russian); the
screen-by-screen plan is `design/redesign/02-plan.md` (local as well, like everything under `design/redesign/`).

## Sources of truth

| What | Where |
| --- | --- |
| Tokens (colour, type, spacing, radius, stroke, elevation, sizes, breakpoints, motion) | `design/system/tokens.json` |
| Generated client files | `design/system/build.py` writes `dist/tokens.css`, `dist/tokens.js`, iOS `default-theme.yaml`, `dark-theme.yaml`, `DesignTokens.swift`, and the tables in this file |
| Every component, live, both themes, reduced motion | `design/system/index.html` with `site/system.css` and `site/system.js` |
| Fonts (OFL) | `design/system/fonts/`; the Naskh choice for Arabic in `design/system/fonts/naskh/` |
| Themes, the font cascade, the type scale (task 16) | `tokens.json` (`themes`, `derive`, `separation`, `cascade`, `use-role`, `type-scale`); the reference and its vectors in `tools/appearance/` |
| All checks at once | `design/check.sh` (tokens up to date, contrast, themes, the cascade, the literal ratchet, scripts, forbidden glyphs) and `node design/system/smoke.mjs --out DIR` |

`build.py` fails when a colour pair drops below its contrast threshold, when the page CSS breaks at a
width that is not a breakpoint token, or when a generated file (this one included) is out of date.

## Direction

Paper and ink. The main screen is split by reachability, because Khandaq has no server in the middle:
a message stays with you until the other person comes online. Colour appears only when it reports on
delivery, and each colour has one meaning:

- green `live`: the person is reachable, the message leaves at once;
- amber `transit`: the message waits and will leave by itself (the On its way tray);
- red `danger`: broken, blocked, not sent;
- blue `focus`: the keyboard focus ring and nothing else.

One colour reports nothing: the tint of your own bubbles (`bubble-own`, 01.12.2026), thinned from the
brand teal. The teal itself, `mark-seen`, is the two checks of a message that was seen and nothing else.

Six `tone-*` colours tint author names in groups and the initials on tiles (on `sunken`). The tone is
fixed by a key, the same on every client: FNV-1a over the key in upper case, UTF-8, modulo 6; the key
is the person's public key, or the chat id for a group. The upper case is the full Unicode mapping ("ß"
is "SS"), as Swift, Java with `Locale.ROOT` and Qt make it. A tile without a photo is the initials in
their tone on `sunken` inside a `line`; your own is `on-ink` on `ink`. The reference is
`tools/appearance/derive.py` (`tone_index`), and its vectors `tone_index` and `tile` in
`tools/appearance/theme_vectors.json` are checked by every client. The older screens of Android (the
profile of a contact, the global search, the pick of one contact, the drawer of members, the older
lists) draw these colours in a circle, as their photos are circles; the square comes with their move
to Air (PARITY APP-08). Everything else is `ink` on `bg`, `surface` and `sunken`, and on the bubbles
of a conversation.

### The owner's choice

- Among directions A (Seal), B (Air) and C (Circle): «Мне B больше вариант нравится» ("I like B more").
- On 10.11.2026, after B's brand variants Tail and Moat were shown: «Я выбираю пункт B как было» ("I
  choose B as it was"), then the option «B + правила брифа» (B plus the brief rules):
  - B's palette, IBM Plex Sans, layout, delivery check marks and the amber tray stay;
  - labels in normal case, no small caps with letter-spacing;
  - times and counters in Plex Sans with equal-width digits; monospace only for IDs and keys;
  - no coloured stripes on the left edge;
  - status dots never pulse.

### Rejected directions

| Direction | What it was | Owner's words |
| --- | --- | --- |
| A, Seal | The person is a key, not a phone number; identity first | chose B instead: «Мне B больше вариант нравится» |
| C, Circle | Close people large, voice instead of the keyboard | chose B instead: «Мне B больше вариант нравится» |
| B Tail | The logo's speech-bubble tail replaces check marks and grows as the message travels; emerald palette from the app icon, Jost and Noto Kufi Arabic | «Я выбираю пункт B как было» |
| B Moat | A moat band separates people reachable now from the rest and sits over the tray | «Я выбираю пункт B как было» |

The pages stay in `design/redesign/directions/` as a record; nothing from them goes into the clients.

## Colour

Rules on top of the generated palette below:

- Surfaces separate by colour: white `surface` on grey `bg`, `sunken` blocks inside a surface. No
  frames around cards, statuses or dialogs.
- `line` is for separators that carry structure (table rows, a sticky header edge), never decoration.
- Hover, pressed and derived grounds are tokens too (`ink-hover`, `ink-pressed`, `ink-badge`,
  `live-cell`, `transit-tray`); no `color-mix` or opacity tricks in client code.
- Shadows only under overlays (`elevation-*` in `shadow`): toast, dialog, sheet, a row while it moves.
- On a `selected` row the status word is `ink-2` and only the dot stays green: `live` text is
  guaranteed on `bg`, `surface`, `raised` and `live-soft`, while on `selected` it holds just the 3:1
  a graphic needs. The dot itself is `live-dot`, a graphic at 3:1 on every ground of a row.
- **Redesign v2 (16.12.2026, the kit of that day).** Air takes the kit's palette: a mint-grey `bg` with
  white `surface` in the light theme, slate blues in the dark one, the teal own bubble. The action has a
  colour of its own: `accent` with `on-accent` on it is the primary button, the send and microphone
  buttons, the selected tab, a row's leading icon, an unread counter, links outside a bubble, progress
  and the caret; `ink` stays the text and the quiet button. `accent` was a role of `derive` equal to the
  ink until then; it is a colour now, and a theme's accent seed still replaces it. The switch track
  `switch-on` is the action colour too: `accent` in the light theme, a darker `#42769e` in the dark one,
  where the white knob keeps 4.5:1 (the kit's `#94cbf7` gave it less than 3:1). The round check of a
  choice is the same: `switch-on` under a white mark (`fixed-white`, 4.5:1 in every palette), a ring of
  `line-strong` while not chosen: a chat chosen in the list or marked in the forward picker (Android, and
  on iOS the round mark of the forward picker, of the groups a file goes to and of Invite, since
  20.12.2026; it was `accent` under `on-accent`, while iOS's Select of chats and of messages had it).
  Icons are drawn at the
  kit's line of 1.8 (`stroke.icon`, 1.7 before). A text field, the
  search field and the composer stand on `field-fill`; `sunken` keeps its darker dark side, where a
  switch is drawn (the kit's seven contrast conflicts and their resolution are in the kit's
  `design/contrast.json`). A message that was not sent may stand on `danger-soft` with `ink` and
  `ink-2`. The call screens stand on `call-ground` in both themes with `call-control`,
  `call-control-on` (its icon in `call-ground`), `call-tile` and the `call-speaking` ring; answer and
  end stay `live-fill` and `danger-fill`, which hold 4.5:1 under white. Their words are `call-ink`, the
  state under the name `call-ink-2`, the words of the connection `call-link`, and the mark in the top
  strip (`call-top`, 54) `call-mark`; the name is the type role `call-name` (28 at 600, line 1.16) and
  the state `call-state` (18), on Android and iOS alike. One's own video in its corner has the radius
  `call-self` 14. The portrait of the other side while a call rings or waits is `call-portrait` (0.48) of
  the width and never above `size.call-portrait` 190, its corner `call-portrait-corner` (0.28) of its side
  (the kit's `.km-portrait`), and the words of a call that waits stop at `call-detail` 310. The labels under
  the round buttons stand 8 under them (the kit's 9). The header of the On its way tray is `tray-title` on
  Android and iOS (14 at 600, the kit's `.tray b`), and the icons of the composer are `icon-composer` 22.
  The round Play of a voice note in its bubble is `voice-play` 48 on both phones (the kit's
  `.mm-voice .mm-mic`, the hit of the screen: 48 on Android, 44 on iOS, where the bubble takes 48 too).
  The reply plate over the composer (the kit's `.quote`) names its author in `quote-title` (14 at 600) and
  the words in `quote-text` (14), on Android and iOS. Inside a bubble the author's name over a message is
  the role `author-name` (14 at 600, the kit's `.km-author`) and the name over a quote `quote-name` (13 at
  500, the kit's `.km-quote b`), on Android and iOS; both stay uses of the message size, and their colours
  are those of before. Where the kit and a rule of this
  file disagreed, the rule won by the least step: the light `accent` is the kit's teal turned 5 degrees
  of hue (`#00675a`, the separation `accent-meaning` from `live`), `live` keeps the green of its hue at
  the kit's lightness (Emerald and Sand keep their accent apart from it), and the selected fills of the
  dark bubbles are a step closer to their bubble than `derive` would make them, so their inks keep 7:1
  and the tones 4.5:1.

## Typography

- **IBM Plex Sans** for all text. All its digits share one width by default, so times, sizes and
  counters line up without any font feature.
- **IBM Plex Sans Arabic** for Arabic: the Arabic script of the same family, not a third typeface.
- **IBM Plex Mono** only for Tox IDs and keys, grouped by four. Never for times, counters or initials.
- Chinese falls back to the system face (PingFang SC, Noto Sans CJK).
- The face of a character is chosen by its script, not by the interface language (Appearance, the font cascade).
- Weights 400, 500, 600. Normal case everywhere, no italics for emphasis.
- **Android sizes (redesign v2).** Android draws the kit's own sizes in sp: a role's `android` pair
  where it has one (a screen title 22, a name 16, body 16, a list's second line 15, a caption 13, an ID
  13), and three roles only Android has (`font.android-role`): `button` 16 at 600, `navigation` 12 at 500
  for the labels of the bottom tabs, `time` 12 for the time and the marks inside a bubble.
- **iOS sizes (redesign v2).** iOS draws the kit's own sizes in points: a role's `ios` pair (a large
  title 28, a name 17, body 17, a list's second line 15, a caption 13, an ID 13) and five roles of its
  own (`font.ios-role`): `title` 20 at 600 for a bar or a page, `button` 16 at 600, `time` 12,
  `navigation` 11 at 500 for the tabs, `message` 16 for message text and the composer. The uses of
  iOS (`use-role`, their `phone` variant) take them: a chat's title the heading, message text and the
  composer `message`, its time `time`, a screen's title `title`, a button `button`. The desktop keeps
  its `desk` pairs until its stage of the redesign.
- **The kit's other weights (redesign v2).** The label over a section of a list is the role
  `section-label`, 14 at 500, on Android and iOS (the kit's `.sec-cap`). The kit's other words are roles
  at another weight, each a use of `use-role` so that no screen picks one by hand: `day-mark` the day and
  the unread mark of a conversation (`time` at 500 on the phones), `person-name` a person's name in a
  list (`body` at 500, `.km-name`), `person-role` the role or meta at the end of that row (`caption` at
  500), `file-name` the name of a file (`label` at 600, `.mm-file-name strong`), `counter` a count of
  unread (`time` at 600 on the phones) and `reaction-count` the count on a reaction (`caption` at 600,
  `.km-heart`).
- iOS scales every role with the person's text size (`UIFontMetrics`, see `KQFont` in
  `DesignTokens.swift`); the system face stands in until the Plex files are in the app bundle. The words of
  a bar or a frame of fixed height (a header, the bars of the composer, a menu card, a picker row, the
  words over a file being loaded) keep the role's default size (`KQFont.unscaled`), as its glyphs do; a
  row, a field or a button whose words grow grows with them.
- At the accessibility text sizes on iOS nothing is cut: a button's words wrap whole and the button
  grows taller, a note takes as many lines as its words need, and a bubble takes the whole width between
  its margins (see Bubbles).
- Glyphs and the header keep their size while the text grows. At the accessibility text sizes on iOS a
  long press shows such a control large in the middle of the screen with its name (the Large Content
  Viewer, as the system does for its own bar items): the icon buttons of Air, the paperclip, the
  microphone and the arrow of the field, the buttons of a conversation's header, its title with the
  whole name the bar cuts, and the round back buttons of the older screens. A tap stays a tap.
  Lifting the finger on a control of the field acts on it (the paperclip opens its menu). Every
  button of a navigation bar is the bar's own item, with a title and an image: from iOS 26 the bar
  moves the items it has no room for into a menu behind "⋯", which shows an item by its title and
  image and cannot show a view of its own (TestFlight 143033: the header of a group read "search, ⋯",
  and the "⋯" was empty). The title of a conversation keeps its view and stands in that menu as its
  menu representation: the name and a picture, which open the dossier, dimmed where there is none.
  The name is cut, not the buttons: the glass capsules of iOS 26 are wider than the 44 point slots
  the title was reckoned with, so iOS measures the buttons on the bar once it has laid them out
  (`ChatPrivateTitleView.fitName`, `AirTitleRoom`) and cuts the name until every button stands there.
  The bar shows the viewer from the item's title and image, or from the properties of the title's
  view, and lifting the finger there does nothing; that view has no interaction of its own: with
  one, the title showed nothing. The microphone records while it is held: the viewer opens with the hold, and lifting the
  finger ends the recording only. The paperclip and the microphone of the field and its arrow grow to
  28 points in their 44 point targets at the accessibility sizes; at the other sizes they keep their
  size, so the store frames stay as they are.

## Layout

- **Phone.** Tabs at the bottom since the redesign v2 (the owner's decision of 16.12.2026; before it, no
  tab bar): Chats, Contacts, Calls and Settings, their labels always shown (see "Air on the phone",
  Tabs). Chats is Air: on top the kit's top bar (the Khandaq mark and word, Lock while a PIN lock is on,
  your photo with the dot of your node, opening My profile, and Compose, opening the create sheet; on
  Android since 17.12.2026, on iOS since 18.12.2026, where a new version marks the Settings tab with a
  dot; before it the "you" block with Settings and Create), with your name and the
  state of your node on the profile card at the top of Settings, then the command line "Find a chat or
  paste an ID", the pills
  All, Online, In transit, Requests, Favorites; In transit and Requests carry their counts (All has a
  pill of its own since 0.2.65: without one, the list a swipe led to was a folder nobody could see; Online
  is the people online now, no groups, and has no count:
  [DESIGN-chatlist-online-filter.md](../docs/DESIGN-chatlist-online-filter.md)). The list: Requests,
  Chats, Just for you, by last activity; who is online shows by the dot and the Online pill, in no section
  (PRS-03, 22.12.2026: on Android and iOS; the desktop keeps Online now and Offline until it follows,
  [DESIGN-online-badge.md](../docs/DESIGN-online-badge.md) §4); while searching, Messages. The conversation
  is bubbles on the
  ground (see Bubbles): ours at the end edge, tinted, the time and the delivery mark inside, the On its
  way tray above the composer. New
  contact is a bottom sheet with the ID field and its ruler. Touch targets are at least 44 pt; small
  marks (filter pills, inline Retry) keep their drawn size and get a 44 pt touch area around them.
- **Desktop.** The list column is `list-column` wide, the column of a conversation is the whole log at any
  width, and a bubble in it stops at `bubble-measure`. The dossier opens from the conversation header over the log; the
  list stays. The command line takes `/`.
- **On the phones (redesign v2)** a card and the On its way tray take `card-phone` 16, a bottom sheet
  `sheet-phone` 24, a button `button-android` 24 (`button-ios` 14), a field `field-android` 18
  (`field-ios` 16), the composer `composer` 20, the corner of a bubble by its author `tail` 4, a call tile
  `call-tile` 18, and a tile (an avatar) is a rounded square whose corner is `avatar-corner` (0.34) of
  its side wherever it stands, its initials 36.5 % of the side (the kit's `.portrait`), on iOS in the
  nearest role of the type scale: `body` on 48, `label` on 44 and 40, `caption` on 32. A bubble is at
  most `bubble-width` (0.94) of the column. The insets are named in `spacing`:
  the page 16, a conversation 12, a row 10 by 14, a bubble 9 by 12, 4 between the messages of one run
  and 10 between runs, 16 between sections. A row of the chat list is at least `row-phone` 77 with a
  `tile-phone` of 48 and a `presence-dot` of 12; a header's photo is `tile-header` 40. The tile of a row
  in the kit's lists is `tile-row` 44: a member of a group (`.km-person`), the group's own row at the top
  of its settings, a contact to invite (`.km-check`) and the in-app band of a message from another chat
  (`.km-banner`). The tile of the sender beside a bubble in a group is `tile-sender` 32 (the kit's 31 at
  `.km-line`, the next even step). On a page of the
  kit's screens a button is at least `page-button` 50 (the kit's `.id-act`), a field `page-field` 52
  (`.id-field`) and a row of settings `settings-row` 48 (`.id-row`), on Android and iOS alike: none is
  below the touch target of either. A card's own inset is `spacing.card` 15 (`.id-fill`); the tile with
  a glyph over a page's title is `hero-tile` 54 (`.id-lock`) and the badge of an empty or failed state
  `state-badge` 72 (`.vbadge`), both with the corner of `avatar-corner`; the PIN's dots are `pin-dot` 14
  and its keys `pin-key` 54 high (`.id-dots`, `.id-keys`); the QR card of a page of its own is
  `qr-page` 268 at most (`.id-qr-frame.big`), an action of My profile `you-action` 76 high
  (`.id-vertical .id-act`) and the profile's photo on the sign-in page `signin-portrait` 88. The pictures
  of a grid stand `media-gap` 3 apart wherever the kit draws one (`.mm-grid`): an album in a bubble, the
  gallery of a chat (its newest day the kit's mosaic, `.mm-large-grid`, on both phones: docs/CHAT-GALLERY.md
  section 5) and the photos of the attachment sheet; the album's cells of
  DESIGN-media-albums.md take it with the media stage of each client. The thumbnails of the strip under
  a picture being sent are `strip-thumb` 57 with the radius `strip-thumb` 11 (`.mm-strip .mm-tile`), and
  the glyph of a file stands on a plate `file-glyph-width` 40 by `file-glyph-height` 44 with the radius
  `file-glyph` 12 (`.mm-file-name i`). The header of a viewer (a photo, a video, a PDF) names the author in
  `fixed-white` and under it the date and time, or the page of a PDF, in `media-ink-2` (the kit's
  `.mm-owner span`, `#c9d6db`), over the picture or its black. One line of `stroke.rule` 3 in the accent
  marks what is chosen or quoted: the line under the filter shown, the rule of the reply plate, the ring of
  the thumbnail shown and the ring of the camera on a photo. Where the kit steps between the named insets
  the next step is taken: 11 becomes 10 across and 12 along (a row of people is 64 with its `tile-row`), 9
  becomes 8, 7 becomes 6 and 5 becomes 4. Android draws the kit's own switch (`.phone.android .id-switch`): a
  track `switch-android-width` 49 by `switch-android-height` 29 and a knob `switch-android-knob` 20 that stands
  `switch-android-inset` 5 in from either end; iOS draws the kit's shared one, `switch-ios-width` 41 by
  `switch-height` 24 with a knob `switch-knob` 18, and the desktop keeps `switch-width` 40.
- **Media screens (redesign v2).** The viewers of a photo, a video and a PDF, the preview of a send and
  the camera are drawn in the dark side of the theme in force whatever the app's mode, as the kit draws them
  (`.mm-theater`, in its dark palette): their accent, on-accent and every other role are those of the dark
  side, black when the black background is on, with the person's dark colours. There the accent holds 4.5:1
  on `fixed-black` and `media-shade` and `on-accent` 4.5:1 on the accent, in every dark and black palette of
  the vectors (at the least 6.53, 5.41 and 5.11:1; KqDeriveTest, KQDeriveTests); the light side's accent
  would not (2.13:1 on `media-shade` at the least, the pale round button of a send). No role of its own is
  needed, and the desktop is not part of it.
- **Radius shows the level of an element:** control 7, field 8, card 10, sheet 14, `bubble` 16 (a message
  and the plates of days and service lines, 6 inside a run), `round` for counters, badges and switches.

## Motion

- Only transform, opacity and clip-path move. Durations and curves are tokens; script-built keyframes
  read them at run time (`token()` in `design/system/site/system.js`).
- **Signature gesture, once per event: the person came online.** Their dot comes in on the tile of their row,
  where the row stands, and the tray unloads into the log one message at a time (`stagger`). Before PRS-03
  (22.12.2026 on Android and iOS; the desktop until it follows:
  [DESIGN-online-badge.md](../docs/DESIGN-online-badge.md) §4) the row moved from Offline to Online now
  (`layout`, FLIP), as `momentMove` still shows.
  In code: `momentMove` and `momentTray` in `design/system/site/system.js`; the request accepted
  moment is `momentAccept`, the dossier is `toggleDossier`.
- **Reduced motion:** nothing travels; states change with a fade of at most 120 ms. Nothing in the
  product animates without end: waiting is said in words next to a still dot.
- **Redesign v2 timings:** a press 90 ms, a delivery mark 130, cancelling a recording 140, going back and
  a theme change 160, the tray 180, going forward 210, a sheet 220 (`press`, `delivery`, `record-cancel`,
  `back`, `theme`, `tray`, `open`, `sheet`); going forward and a sheet ease with `enter`, going back and
  cancelling with `exit`. With reduced motion none of them moves; a fade stays within the 120 ms above.

## Components

All live on the design system page, in both themes:

| Component | Class | Notes |
| --- | --- | --- |
| Buttons: ink, plain, quiet, danger; busy; disabled with a reason | `kq-btn` | busy is a still dot plus words |
| Icon button with a tooltip after 600 ms | `kq-icon`, `kq-tip` | `control` on desktop, 44 pt on iOS, 48 dp on Android |
| Text field, error | `kq-input` | focus ring is the global 2 px `focus` outline |
| Command line | `kq-cmd` | filters the list; a pasted ID opens New contact |
| ID field with ruler and real checksum | `kq-id-input`, `kq-ruler` | `mono-entry`; checksum as toxcore `data_checksum` |
| Composer with delivery hint | `kq-compose`, `kq-send`, `kq-hint` | grows to five lines |
| PIN | `kq-pin` | |
| Segmented control, switch, check box, radio | `kq-seg`, `kq-switch`, `kq-check`, `kq-radio` | |
| Filter pills, list rows, section heads, tiles | `kq-pill`, `kq-row`, `kq-sec-head`, `kq-tile` | initials in Plex Sans |
| Link mark, day strip, message states | `kq-lm`, `kq-cells`, `kq-state` | |
| Bubble, run, meta, tile of its author | `kq-log`, `kq-log-group`, `kq-entry`, `kq-entry-meta` | `is-me`, `is-run`, `has-next`, `is-selected`, `is-mention` |
| Quote, reactions, day and service plates, tray | `kq-quote`, `kq-reacts`, `kq-day`, `kq-service`, `kq-queue` | a row of the tray is `kq-entry` outside `kq-log` |
| Incoming request, group invitation, read-only notice | `kq-req`, `kq-readonly` | |
| Skeleton, progress | `kq-skel`, `kq-bar` | skeletons stand still |
| Toast, dialog, sheet | `kq-toast`, `kq-dialog`, `kq-sheet` | the only elements with a shadow |

**Our words, not the system's.** A control of ours says our words in the app's language, never the words the system
would put there: on iOS, UIKit has no words of its own in 18 of the 37 languages (fa, uz, ky, tg, az, tk, bs, sq, sw,
am, so, ha, ps, ku, pnb, sd, ug, yo) and says them in English there, nor does it follow a language picked in the app.
So a screen pushed over another goes back by the chevron alone, named (for VoiceOver and the menu of a long press) by
the title of the screen under it or by our "Back"; every navigation stack of the app is `KhandaqNavigationController`,
which does this for every push. Since 19.12.2026 that chevron is not the system's back button at all: iOS 27 stands it
in a round plate of glass whatever its item asks, which took about 40 points from a conversation's title. The stack
hides the system's back button and gives the screen on top a bar item of ours wherever the system's would stand
(`StackBack`, kept by `KhandaqNavigationBar`): the kit's chevron-left at 27, centred in the bar, pointing the way the bar
runs, mirrored right to left once as it is drawn (`StackBack.glyph`; marked for its view to mirror, it pointed the way of
the language the app started in: left at the right of every bar with Arabic picked in the app on a phone in English,
right at the left with English picked on a phone in Arabic, 20.12.2026; Forward of Select and of the media viewer are drawn so too), without a
plate, named "Back" for VoiceOver, with the identifier `BackButton`, first among the leading items; the swipe back goes
with it. A conversation (a person, a group, a member's private messages) draws the way back in its title, as on
Android: the arrow, the photo and the name are one item (`DrawsStackBack`), the arrow in a target of 36 at its start, which
leaves the name about 20 points more than a separate item on iOS 27; VoiceOver hears two elements, "Back" and the name. The title of
a page's bar (`AirBarTitle`, and the two lines of Members and Attachments, `ChatGalleryTitleView`, read as one) is one
header for VoiceOver, as the system's title is, and is as tall as its lines (`BarTitleHeight`): a title view without a
height of its own stood 0 points tall in the bar of iOS 26 and 27, its words drawn outside it, and VoiceOver skipped it,
hearing the bar's buttons alone (19.12.2026). A screen without a way back for a while (busy, a first-launch step,
a page with its own close) says so with `hidesStackBack`, never with `hidesBackButton`. Items of our bars carry our words (Cancel, Done, Close) or our name on the system's
glyph (the trash), and a row slid open says our Delete. The crop of a photo to send (TOCropViewController, whose own
words follow the phone's language, not the app's, and are missing in 21 of the 37) says our Done and Cancel and
opens our sheet of ratios (Original, 1:1 as on Android). What the system draws itself keeps its words and is not worked
around: the share sheet, the edit menu of a text, the pickers of photos, files and colours, the camera, Mail, the player,
the Cancel of a search bar, the Paste button of the system, its permission alerts and the keyboard (09.12.2026).
On Android the framework has no words in 9 of the 37 (tg, tk, so, ha, ps, ku, sd, ug, yo), and for Punjabi only
Gurmukhi, which Punjabi in Shahmukhi does not take (API 29 to 36; English there on the emulator): our dialogs and the
pickers of a mute say our OK and Cancel, and a word of a library on our
screens stands in a string of ours where the library has none (`values/strings_library.xml`: the call notification up
to Android 11, play and pause of the video viewer, the crop of the avatar and of a photo to send, which is uCrop's:
its title, its tabs Crop, Rotate and Scale, its check and Original among the ratios; uCrop has them in 11 of the 37)
or is written by hand (AppCompat, Material; Portuguese takes
Material's own pt-rBR words, which resConfigs leaves out of the APK). The system's own keeps its words: the menu of a
selected text, the share sheet, the pickers of photos and files, the camera, the call notification from Android 12,
permission dialogs, the keyboard; the headings of the date and time pickers.
On the desktop the app ships no translation of Qt (no `qt_*.qm` in any package), so Qt's own words were English in
every language: the menu of a text field and OK and Cancel of a dialog's standard buttons now say ours
(`AirSystemWords`, installed with the language). What Qt draws with no word of ours keeps its English and is not worked
around: the rest of its colour dialog and its file dialog (Windows and Linux), the application menu of macOS
(Services, Hide, Quit), the menu of a scroll bar, Step up and Step down of a spin box, Insert Unicode control
character. The editor of a photo before it goes (MED-02, 10.12.2026) is the desktop's own, not a library's, so it says the
phones' words: Edit photo, Crop and rotate, Original, Rotate, Set back (the name iOS gives the reset of its crop), Cancel
and Done, and "Couldn't edit photo"; it is a media screen, on `lock-top` in both themes with its words in `fixed-white`,
as the call screens are. Its second editor, Draw and write (11.12.2026), is that screen too and says Android's words:
Draw and write, Text, Add text, Type the words, OK, Undo and the names of its six colours. Those are Android's own
(white, black, red `#E53935`, yellow `#FDD835`, green `#43A047`, blue `#1E88E5`): colours of the drawing, which goes
with the photo, and not of the interface, so no token names them.

**A dialog over a media screen, on every client** (13.12.2026). A dialog, a sheet, a menu or a field that opens over a
media screen (a viewer, the preview of what goes, Edit photo, Draw and write) is drawn in the theme the app is in, not
in the screen's dark: its surface (`raised`), its title and its items in `ink`, its words in `ink-2`, the theme's scrim
and the buttons of X-8 below, all of that one side. The dark of a media screen (`lock-top`, `fixed-white`) is for the
screen's own controls; a surface of one side under the inks of the other is never drawn. The desktop's `AirDialog` over
Draw and write (Add text) is on the app's palette, iOS's sheets over the gallery and its menu of Edit in the preview
keep the app's style, and Android builds its Add text and its menu of Edit (Crop and rotate, Draw and write) on
`AirUi.appThemed` (until 13.12.2026 they were AppCompat's dark dialog and menu of the media theme, the dialog's buttons
in the theme's capitals; put in the inks of the app the dialog drew dark on dark). On Android the theme it is drawn in
is the theme in force on the screen's side, the dark one, as the media screens are drawn ("Media screens"), with the
person's colours of that side on every role on Android 11 and later (APP-15, 28.12.2026). The call screens, dark in both
themes, are no media screen here: what iOS presents over them is in the system's dark style, surface and inks of that
one side.

**The buttons of a dialog or a sheet, on every client** (decision X-8 of 10.12.2026). The button that acts is its verb
in `ink`: `on-ink` on the ink plate (`kq-btn-ink`) where the platform draws a dialog's buttons as plates (the
desktop's `AirDialog`, the phones' own sheets), `ink` text where it draws text buttons (an Android `AlertDialog`, an
iOS alert). A destructive verb (delete, erase, remove, block, leave) is in `danger` (`kq-btn-danger`), and the focus
starts on Cancel then. Cancel is a plain button, apart from the verb; a further way on (Call without video) is a plain
button between them. Never the system's blue tint, nor the old teal of `colorAccent`: the teal is `mark-seen` and
means only a message that was seen. Where the system draws an alert itself and colours its destructive action (UIKit's
`.destructive`), that red stands for `danger`, as UIKit gives an app no other colour for one action of an alert.
Before this decision the desktop had it, iOS showed the system's blue and Android `colorAccent` (`khandaq_teal`).

**Esc closes a dialog as Back does, on Android** (accessibility A-58, 22.12.2026). Esc of a hardware keyboard closes a
dialog or a sheet as Back does, on every version of Android: one Back however long the key is held, none for a release
whose press the dialog did not see or that the system cancelled, wherever the focus is in the dialog (a button, a
field); a dialog that Back leaves up (`setCancelable(false)`) stays up on Esc as well. The app takes the system's Back
itself (`android:enableOnBackInvokedCallback`), and from Android 13 on only the Back key then goes back in a dialog: no
dialog closed on Esc there, and a keyboard's way out was a button of the dialog, where it had one. The dialogs of
`AirUi.showDialog`, the QR code full screen and the date and time of Mute take Esc by `AirUi.escapeIsBack`, the sheets
from below by `AirSheet.escapeIsBack` (task 38). No dialog sets a key listener of its own: it would take Esc's place.

**What goes by itself waits for the time asked, on Android** (accessibility A-05 and A-15, 23.12.2026). The words
under a field stay their 6 s (12 s with Details), and so do the words of a failed edit on the preview of what goes; a
band stays its 4.5 s and a video's controls Media3's 5 s. Someone who asked for longer in the system's Settings,
Accessibility, Time to take action (Android 10 and later) gets that time: the time for reading for the words, the
longer of the times for reading and for acting for Details, a band and the controls (`AirTimeout`, read as Material's
Snackbar reads it); a shorter one changes nothing. While TalkBack is on, a video's controls do not hide by themselves,
as its swipes go through them one at a time; a double tap on the video hides and shows them, as before. Before Android
10, where nothing can be asked, the words with Details stay while TalkBack is on until the field changes, as
Material's Snackbar does there.

## Screen decisions

Screens are being rebuilt in stages (`design/redesign/02-plan.md`, section 4). Stage 1, the system and
the frame, is done; screen decisions are added here as each screen lands in the clients.

| Screen | Decision | State |
| --- | --- | --- |
| Theme choice on iOS | System, light or dark in Settings; colours resolve per trait collection | in the iOS client |
| Main screen (E1, E2) | Air, one list with sections by reachability, as the Chats tab; since the redesign v2 (owner, 16.12.2026) tabs at the bottom: Chats, Contacts, Calls, Settings | Air in the iOS and Android clients; the four tabs on Android since 17.12.2026 and on iOS since 18.12.2026; the desktop keeps its columns |
| Conversation with one person (E5, E6, E7, E10, E16) | Bubbles since 01.12.2026 (a transcript before; see Bubbles), the In transit tray, the composer with its delivery hint, the dossier from the header | the transcript in every client; bubbles for 0.2.99 in all three |
| Block (contract for every client) | A local block list of public keys: Block in the dossier, the list in Settings > Privacy > Blocked | in the iOS client; next Android, then desktop |
| New contact and the command line (E11, E3) | The ID ruler with a real check, Send request above the keyboard, the start of an ID in the command line | in the iOS client; next Android, then desktop |
| Requests and group invitations (E12) | Cards above the sections until answered; Decline is taken back from a toast, not asked about | in the iOS client; next Android, then desktop |
| Groups (E13, E14, E15) | Who is online in the header, with how many are in an invite-only group (`docs/MEMBERS.md`), who gets a message now in the dossier, a read-only bar for observers, the dossier with roles, New group as one sheet | in the iOS client; next Android, then desktop |
| Files, voice and calls (E8, E9) | A file as an entry with its state in words, the voice player, files In transit, access asked before a call, the call screens with the controls in the thumb zone | in the iOS client; next Android, then desktop |
| My profile (E17, task 20) | Who you are first (photo, name, the state of your node), the status, four actions, then a compact QR card that opens full screen; name and status edited where they stand, the ID in its three parts under Details, Log out that waits for the password, Delete set apart ([docs/DESIGN-my-profile.md](../docs/DESIGN-my-profile.md)) | task 20 on every client (PRF-04) |
| Settings (E18) | Sections by task, each a screen of its own; the theme as a segment that follows the system by default; the profile file in its own section; the background mode's cost in one phrase | in the iOS client; next Android, then desktop |
| Network state (E4) | A quiet line that opens the Network screen in words: under your name on Air, and since the redesign v2 on the profile card at the top of Settings, as the top bar of Chats leaves your name to the card (your photo there carries the dot of your node and has Network among its TalkBack actions); the band at the top opens it too; the hint under the field speaks for your node while it connects; a reconnect asked for every 15 s while offline with a network; the connection pill retired | on the card of Settings with the kit's top bar of Chats on Android since 17.12.2026 (the line under your name in the iOS client before 18.12.2026); on the card of Settings on iOS too since 17.12.2026, and its Chats has the kit's top bar since 18.12.2026 (the band of no network opens Network on a tap on both) |
| In-app notifications (E22) | A band under the safe area with the chat's tile, the sender and the text; a tap opens the chat, a swipe up puts it away; what was notified while away comes without a band | in the iOS client; next Android, then desktop |

### Air on the phone

Decided while building it in the iOS client (11.11.2026); Android and desktop follow the same rules.

- **Tabs** (redesign v2, the owner's decision of 16.12.2026; until then no tabs, Air the root of one
  navigation stack). Chats (Air), Contacts, Calls and Settings at the bottom, in that order, mirrored right
  to left, each the root of its own screens; a client shows a tab once its screen is there, never an
  empty one. A screen pushed over a tab (a conversation, My profile, a section of Settings, New contact)
  has no tab bar, as the kit's subpages have none, and neither has the keyboard. Tapping the tab on
  screen takes it back to its start (the top of the list, the list of Settings); Back on another tab
  goes to Chats, and on Chats it ends a search, a choice or a filter first, then leaves as before. The
  tab on screen is kept across a theme or language change and a rebuild, by its name. On Android the
  bar is the kit's: 68 high on the field fill under a hairline, the icon of the tab on screen in a pill
  of the selected tint, icon and label in the accent; at 200 % text (175 % or more, or a label too long
  for its column) the tabs stand in two rows of two, each at least 48 high, without their icons, the
  tab on screen on the tint. On iOS the system's `UITabBar` keeps one row at the accessibility sizes and
  shows a tab in the Large Content Viewer on a long press instead of two rows. TalkBack and VoiceOver
  say each as a tab with its place and whether it is the one on screen. Before the tabs Settings opened
  from its button, the profile from the "you" block, New contact from Create, each pushed over Air; the
  profile and New contact still are. The iPad takes the same stack at its own size, in every
  orientation and in windows of any width (task 23, 06.12.2026): the split of the old iPad layout held the
  screens from before the redesign and was never shipped; a two-column iPad is a design of its own, not yet made.
  On a screen wider than `text-measure` (760) and its 16-point edges, Air, Settings, You and every screen of
  sections stand in a column of `text-measure` in the middle; a phone keeps them edge to edge. A conversation
  takes the whole width, and its bubbles keep the widest-bubble rule below (0.8 of the column, at most
  `bubble-measure`).
- **Contacts** (redesign v2, Android since 17.12.2026, iOS since 18.12.2026, the kit's `contacts`): under the bar (the title, New
  contact) the search, Requests with their count and New contact on a plate, then the people by name on
  theirs, a hairline between two rows: the persons of the chat list, with a conversation or without one,
  no group and no Saved messages. A row has the chat list's tile with its online dot, the name, and the
  reach in words under it (Online with the live dot before it in the live colour, by either link, how
  long ago, waiting for reply; nothing while our own node is not online; whether the link is direct or
  through a relay is in their profile, not on this list); a tap opens the conversation, a long press the menu
  of their row in the chat list without Select (docs/MESSAGE-MENU.md 5.4, inbox #242). The search reads the name as the chat list's
  does, and while it has words the plate gives its place to what it finds; Back empties it first.
  Requests open the chat list's Requests; nothing is read or stored for the page, it shows the chat
  list's people.
- **Calls** (redesign v2, Android since 17.12.2026, iOS since 18.12.2026, the kit's `calls`): the calls with
  people, the newest first under their day, from the entries their conversations keep; nothing is stored for
  the tab. A tap on a row opens the conversation. The bar's "+" is New call: the contacts to choose one from
  (below), then the conversation with the one chosen, which places the call as its own button does.
- **The contacts to choose one from** are one list on each phone: for New call, on iOS for Send to contact too
  (a file opened in Khandaq), on Android for an invitation to a group too; on iOS in the new look since
  21.12.2026. The kit's search field stays at the top of the page, 8 over it and under it, and the contacts
  stand on one card with a hairline between two: the tile of a row (`tile-row` 44) with the online dot, the
  name at 500 and under it the presence, "online" in `live` by either link, else in `ink-2` how long ago as
  Contacts says it (on Android "offline"); nothing of it while our own node is not online. The list opens with
  who is online first, then the rest; in each part a contact muted for good after the others, then the one seen
  last first (on iOS ties go by name). While it is open no row moves: who comes online or goes says so where
  they stand (docs/DESIGN-online-badge.md 12.6, rule 6), and a new contact comes last. The search finds any
  part of a name, as Forward's does, and the keyboard comes only when the field is touched. A tap hands the
  contact on, once; on iOS a swipe down is Cancel. On iOS the words of our search field begin at its glyph
  whichever way the interface runs; with Arabic picked in the app on a phone in English they stood at the
  other end of the field.
- **A file opened in Khandaq from another app**, on iOS: over whatever is on the screen the question names the
  file and offers to move a profile in (a `.tox`), Send to contact, Send to group, Cancel. The system hands the
  app a copy of the file, in a folder where nothing else lies (`Documents/Inbox`). The copy is moved into the
  chat that takes it, or leaves the phone as soon as the question is over: Cancel or a swipe down at any step,
  a file the chat does not take, a profile that has moved in or did not. One left there by an app closed in the
  middle of the question goes at a start a day later. Since 21.12.2026: before, a file that was not sent stayed
  on the phone for good. Send to group opens the groups on the page of the contacts to choose from (since
  22.12.2026; before, a plain table with no search): the same search field ("Search chats", as the list of a
  share on Android), the groups on one card with a hairline between two, the one with the latest activity
  first, each with its tile or its photo, its name and its topic under it in `ink-2`; no row moves while it is
  open. Nothing found says "No chat by that name", no group at all "No groups yet", with no search over it. Only
  the groups we are in: one we left is not listed, as in Forward, since nothing sent there would reach it
  (22.12.2026).
- **One list for people, groups and requests.** Sections: Requests, Chats, Just for you, the rows by their
  last activity whatever anybody's presence (PRS-03, 22.12.2026: on Android and iOS; the desktop still shows
  Online now and Offline; presence shows by the dot and the filter Online). A contact
  without a chat is listed too and opens a new chat. Ties within a
  section are broken by name, so rows do not jump while nothing changes. On Android (wave 1,
  30.11.2026) the pinned rows stand above them all, Requests included, under no heading: Saved
  Messages, then the chats the person pinned (the one pinned last first), then Khandaq Community.
  Pin and Unpin stand first in the menu of a row (a long press), before Mute notifications, as in
  Telegram; at most five chats, Saved Messages and Khandaq Community not counted; a sixth says so
  in a toast and changes nothing. Khandaq Community offers no Pin. The pins stay on this device,
  next to the stars of Favorites, and a deleted chat drops out; the Favorites filter still goes by
  the stars. Only a build of the list whose lists of chats all read takes a pin away: a chat that a
  list which did not read leaves out keeps its pin, and a profile set aside takes its pins with it
  and gets them back when it opens (level H1 of docs/KEEP-HISTORY.md, 02.01.2027). Its stars go
  and come back with it as well, Delete profile takes the pins and the stars of the profile in use,
  and while an import over the profile waits for a start to load its chats no build takes a pin
  away (level H1b, 02.01.2027). A pinned row
  shows a pin where the unread count stands when there is none, and moves in the layout time, at
  once with reduced motion. The desktop pins as well (Desktop wave 1, below).
- **Pinned chats** (iOS, wave 1, 30.11.2026) stand above all of it, Requests included, without a
  heading: Saved messages, then the chats you pinned, the one pinned last first, then Khandaq
  Community, which the app pins. Pin and Unpin stand first in the row menu, before Mute
  notifications, as in Telegram, and in the row's swipe, next to Favorites; Community has neither.
  Up to five chats, Saved messages and Community not counted; the sixth is refused with a toast. A
  pinned row shows a pin among its flags, in the secondary colour,
  and moves to its new place in the layout time (with Reduce Motion the list crossfades, nothing
  moves). The pins stay on this device, by the keys of the Favorites stars (`pinnedChatKeys`,
  `savedUnpinned`); a deleted chat drops out of them. The iPad list keeps the same order.
- **Reach in a few words**, not a status: "online", "online, relay", "connecting", "waiting for
  reply", "5 min ago", "3 h ago", "2 d ago", "a while ago"; for a group, "4 online". The words come
  from the link the app really has, not from the status the person set. Since the redesign v2 (the
  kit's chat row; Android 16.12.2026, iOS 18.12.2026) a row shows a person's presence only as the online dot
  on the tile (docs/DESIGN-online-badge.md section 3, decision O1), and the words stay in what a screen
  reader says of the row; the time stands at the end of the name's line, in the accent while the chat
  has unread messages, and the unread count is on-accent on the accent.
- **The online dot where people are listed or chosen** (PRS-01, docs/DESIGN-online-badge.md section 3;
  the phones since 21.12.2026, the desktop next): Forward, the members of a group and their search,
  Invite, New group and the list `@` opens draw the dot of the chat list on the tile (`presence-dot`, a
  quarter of the side on a smaller tile: 10 on 40, 11 on 44), its ring in the ground the row stands on.
  Where the row has words of presence under the name they stay, "online" in `live`, with no second dot
  before them; where it has none (the list of `@`) a screen reader adds "online" to the row. Never on a
  group, Saved Messages, Khandaq Community, a request or your own tile. While our own node is not online
  there is no dot and no word of presence either. A change of one person's presence draws that person's
  row again, the dot with its fade, and no other: a list to choose from keeps its order while it is open,
  and among the members of a group only that member moves, to their place by the order of the list.
- **In transit** counts our own messages that have not left yet: texts not delivered to a person
  who is offline (while they are online the same texts are leaving or sent, as in the conversation),
  files queued for a person who is offline, group messages still pending. The pill shows the count in
  amber, and the row says how many are waiting. It counts messages as the conversation shows them,
  not the rows they are kept in (inbox #163, 14.12.2026): a photo or a video with the caption drawn
  under it is one, an album with its items and its caption is one; a caption that waits alone, a
  file that draws no caption and words that stand on their own count for themselves. The tray of the
  conversation shows the same messages, one entry each (below, In transit tray; 16.12.2026).
- **Tiles** show the person's photo when they set one; otherwise initials in their tone. Your own
  tile is ink; Saved messages is a bookmark; a person who has not accepted your request yet is a
  dashed outline.
- **Command line.** Typing filters the list and, while it has focus, finds messages too. A whole Tox
  ID pasted into it opens New contact with the ID filled in; the start of one shows a New contact row
  (below, New contact and requests). On Android since the redesign v2 it is the kit's search field, the
  shared AirQueryField (`field-fill` at `query-android` 25, the search glyph in `ink-2`, the X while it holds
  words), ending in Scan QR while it holds none (AirQueryField.action); Paste ID, Cancel and the line of a
  refusal stay; it takes no suggestions and the keyboard learns nothing from it. A message it finds is the
  kit's row (C02): the chat's tile and name, its time in `ink-2` as a chat's row, a group's message after
  who wrote it and a dot, named as the chat's row names them, and the match strong in `ink` on `selected`
  (the kit's tint).
- **Select** is in the row menu, not in a header Edit button: the header stays the same on every
  visit. While selecting, the navigation bar shows the count and Delete.
- **Sideways swipe on the list** moves between the pills: All, Online, In transit, Requests, Favorites.
  The active pill pressed again returns to All. On iOS a row has its actions toward its start: a swipe
  forward that starts on such a row opens them and keeps the filter, and a swipe made while a row shows
  its actions closes them (tester 22.11.2026); every other swipe walks the pills, back across the rows
  too. A swipe on the header walks them as well, so a list full of rows with actions still has a way
  forward (iOS, 18.12.2026): off the strip of pills it always does; on the strip, the strip scrolls
  itself while it can scroll the way the finger moves, and a flick past its edge walks the pills.
  Delete is in the row menu as well (iOS, 0.2.65). Android rows have no swipe actions: there a
  sideways swipe anywhere on the list walks the pills.
- **Leaving a conversation** (iOS, 0.2.65): besides the system swipe from the edge, a flick toward
  the end edge from anywhere on the messages goes back, as in Telegram; the other way answers a
  message. Where the system goes back on a swipe from anywhere itself (iOS 26 and later, in its
  design), its transition runs and the flick does nothing.
- **At the accessibility text sizes** (stage 5; before the kit's top bar of Chats, 17.12.2026 on Android,
  18.12.2026 on iOS) your name and the line under it stood under your tile at the full width of the
  header, with Settings and Create on the tile's row; the top bar keeps the brand at its own size and its
  targets of 44 on one row; the letters of a tile
  stop growing at the largest regular size, as the tile itself does. The pills grow with their words
  instead of the words standing out of them. A card puts its time under its tag and its answers one
  above the other, and a toast puts Undo under its words. Beside the tile, the time or the action,
  a word as long as "ретранслятор" or "Приглашение" broke inside itself at AX5 (on the 375 pt phone
  already at AX3). A row of the list stacks too: the whole name, the reach under it, then the time,
  the last message on up to two lines and the flags; beside each other they left a few letters of the
  name already at AX3. A single word wider than the row (the long demo name at AX5) still breaks.

Deferred, with the screens they belong to:

| What | Why not now | Where |
| --- | --- | --- |
| Mute and mark read as swipe actions | mute exists only for groups (`groupNotificationsSilent`); a one-to-one mute needs a new stored field | stage 3, list |
| A flag for messages that mention you | the list would need a count of unread mentions per chat, which nothing keeps yet | stage 3, groups (E13) |
| "Paste ID" button for the clipboard | a programmatic clipboard read makes iOS ask for permission; pasting into the command line already works | stage 3, new contact (E11) |

### Bubbles: the conversation on every client

The owner, 01.12.2026, for 0.2.99: «да, пузыри, в 0.2.99 на всех трёх платформах» ("yes, bubbles, in 0.2.99,
on all three platforms"; #102). It takes the place of the transcript of 11.11.2026 in every conversation:
with a person, in a group, the private messages with a member of a group, Saved Messages, the preview of a
chat. One contract for iOS, Android and the desktop. A number is a point on iOS, a dp on Android, a
device-independent pixel on the desktop. Start and end are the interface's: in a right-to-left interface
everything below is mirrored, the corners too. Nothing here changes what goes over the wire, what is stored
or what a message can do.

#### Sides and width

- **Ground.** The log stands on `bg` with no wallpaper. The header, the band, the tray and the field keep
  their grounds. A bubble has no border and no shadow: it separates by its colour, as a card does.
- **Ours** stand at the end edge on `bubble-own`, **theirs** at the start edge on `bubble-other`. The side
  and the tint say whose it is, so with one person no name and no tile is drawn, and "You" is drawn nowhere;
  a screen reader still says the author of every message first. In Saved Messages everything is ours but a
  forward of a message of somebody else: it stands at the start edge on `bubble-other` under its forwarded
  line, with no name and no tile (02.12.2026, inbox #113; "A forwarded message" below).
- **Margin** from a bubble to the edge of its column: 8 on a phone, 16 on a tablet and the desktop. On the phones
  since the redesign v2 it is `spacing.chat`, 12 (17.12.2026, the kit's `.log`).
- **The column** is the width of the log inside the safe area, at any width: on a tablet, a phone on its side
  and a wide window too, ours stand at the end edge of the log and theirs at its start edge, as in Telegram
  (owner, 04.12.2026, inbox #138). Until then it stopped at `text-measure` (760) in the middle of the ground,
  and in a wide window both sides stood in the middle. The widest bubble below keeps the lines short.
- **Widest bubble:** the smaller of 0.8 of the column, rounded down, and `bubble-measure` (520 at the default
  message size, in proportion with a larger or smaller one), the tile beside it not counted. On Android and iOS
  since the redesign v2 the share is `bubble-width` (0.94) instead of 0.8, of the column between its margins (the
  kit's 94% of the log inside its padding); the desktop keeps 0.8 until its stage. At the
  accessibility text sizes (iOS from AX1, Android from font scale 1.3) the whole column between its margins.
  A bubble is as wide as its content needs up to that, never stretched to it.
- **In a group** another member's bubble starts after their tile: the margin, `tile-compact` (28; on Android
  since W1 and on iOS since 17.12.2026 the kit's `tile-sender`, 32), 8. The tile stands once in a run, at its last bubble, its bottom
  level with the bottom of the bubble (never with the reactions under it); the other bubbles of the run leave the column empty. A tap on it opens the member,
  as today. At the accessibility text sizes there is no column, as today. Ours have neither tile nor column.
- **The author's name** in a group is the first line inside the first bubble of a run: `label` at weight
  600 (on the phones `author-name`, 14 at 600) in the author's tone, with the role of the founder and the
  moderators (on Android since W1 and on iOS since 18.12.2026 the name alone, as the kit's; TalkBack and VoiceOver still hear the role), at most two
  lines, whole at the accessibility sizes; it opens the member, as today. The name is cleaned and isolated
  (`docs/NAMES.md`, 5.3 and 6.2); a group name, a topic or a file name is display-safe text (section 8
  there). "Author not confirmed" takes its place in the bubble's meta colour and begins a run of its own. When the
  history brought such a row, the same place and colour say the author it claims with a question mark and the
  member that relayed it, "Amina? (via Yusuf)" (or "Author not confirmed (via Yusuf)" when this device knows no
  name for that author), and a tap on it opens nothing (DESIGN-ngc-signed-history-sync.md section 13, 22.12.2026).

#### Shape

- **Radius** `bubble` (16), at most half of the bubble's height.
- **A run** is messages one after another with the same author, on the same day, each less than five minutes
  after the one before, with nothing between them: a day, the unread mark and a service line end it. Every
  kind of message takes part (until now a file ended a run), ours and theirs, with a person and in a group.
  A private message in the group feed, a message without a confirmed author and a large emoji each stand as a
  run of one.
- **Inside a run** the corners on the author's side that face a neighbour take `bubble-inner` (6): the top one
  when a bubble of the run stands above, the bottom one when one stands below. The other two stay 16. So a
  run reads as one shape that opens and closes round. Reactions between two bubbles change no corner.
- **Gaps:** 2 between the bubbles of a run, 8 between runs, 8 around a day, an unread mark and a service
  line; 4 from a bubble to its reactions where they stand under it.
- **Padding:** 12 at the sides, 8 above and below on a phone, 6 on the desktop. Between the parts inside: 2
  after the name (4 on Android since W1 and on iOS since 18.12.2026, the kit's `.km-author`), 4 after a quote, a note or a forwarded line.
- **Android and iOS since the redesign v2** (the kit's bubble, runs kept): the corners on the author's side
  inside a run take `tail` (4), and so does the bottom one on the author's side of the last bubble of a run and
  of a bubble alone, so a run ends pointing at its author; a service line and a large emoji stay round. The gaps
  are `spacing.related` (4) inside a run and between two service lines, `spacing.between` (10) between runs
  and around a day, an unread mark and a service line. The padding is `spacing.bubble-block` 9 by
  `spacing.bubble-inline` 12, and the meta (the time, the edited word) is the `time` role, 12/15.6 (Android's
  own role; on iOS `messageMeta`). The marks On its way and sending are the kit's `clock-3`. The desktop keeps
  the rules above until its stage.
- **No tail.** The side, the tint and the rounded end of a run already say whose a bubble is and where the run
  ends, and the tile stands exactly there in a group. The owner turned the tail down when it was the sign of
  a direction (B Tail, above); a drawn one would need its own path in three clients, in the mask of every
  picture, in the mirror and in the lifted bubble of the menu, while four corner radii are native in all
  three.

#### Colours

A bubble holds two inks, its ink and its meta; `ink-2` and `ink-3` are not used inside one, but as the meta of a
refused text (below). Lowest contrast of each pair, light / dark, rounded down (`build.py` holds every pair to
its rule in `tokens.json`):

| Fill | Light, dark | Ink, link | Meta | Lowest tone | `danger` | `transit` | `mark-seen` | Stands on |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `bubble-own` | `#d9efea`, `#163836` | 15.61 / 10.53 | 5.26 / 6.30 | none on it | 4.69 / 5.59 | 4.50 / 6.36 | 4.24 / 5.05 | `bg` 1.09 / 1.51 |
| `bubble-own-plate` | `#e9f6f3`, `#0f2a28` | 16.91 / 12.59 | 5.70 / 7.54 | 5.58 / 6.67 | 5.09 / 6.68 | 4.88 / 7.61 | none on it | `bubble-own` 1.08 / 1.19 |
| `bubble-own-selected` | `#c3e3db`, `#1d4843` | 13.68 / 8.45 | 4.61 / 5.06 | none on it | 4.12 / 4.48 | 3.95 / 5.11 | 3.71 / 4.05 | `bubble-own` 1.14 / 1.24 |
| `bubble-other` | `#ffffff`, `#1c222a` | 18.74 / 13.27 | 6.31 / 5.86 | 6.18 / 7.02 | 5.64 / 7.04 | 5.41 / 8.02 | none on it | `bg` 1.10 / 1.19 |
| `bubble-other-plate` | `#eceef2`, `#12161b` | 16.14 / 15.05 | 5.43 / 6.64 | 5.32 / 7.97 | 4.85 / 7.99 | 4.66 / 9.10 | none on it | `bubble-other` 1.16 / 1.13 |
| `bubble-other-selected` | `#dde2e9`, `#2c3541` | 14.40 / 10.28 | 4.84 / 4.54 | 4.75 / 5.44 | 4.33 / 5.46 | 4.15 / 6.22 | none on it | `bubble-other` 1.30 / 1.29 |
| `selected` | `#e8ebf0`, `#222a34` | 15.68 / 12.01 | 5.28 / 5.30 | 5.17 / 6.36 | 4.72 / 6.38 | 4.53 / 7.26 | none on it | `bg` 1.08 / 1.32 |
| `private-soft` | `#f0ecfb`, `#211b38` | 16.15 / 13.61 | 5.43 / 6.01 | 5.33 / 7.21 | 4.86 / 7.23 | 4.66 / 8.23 | none on it | `bg` 1.05 / 1.16 |
| `service-plate` | `#e3e7ec`, `#171c22` | 15.09 / 14.20 | 6.41 / 7.32 | 4.98 / 7.52 | 4.54 / 7.54 | 4.35 / 8.59 | 4.10 / 6.81 | `bg` 1.12 / 1.12 |

- **Rules:** ink 7:1; meta, links, tones and `private` (6.45 / 7.79 on `private-soft`, 5.75 / 5.88 on
  `bubble-other-selected`) 4.5:1; `danger` and `transit` 4.5:1 on a fill and a plate, 3:1 on a selected fill,
  which lasts as long as the menu or the choice (as `live` on `selected`) and where the words and the mark
  carry the meaning, and on the service plate, where they are marks; `mark-seen` 3:1, a mark. The last column is
  how far a fill stands from what lies under it, and a selected one from the same bubble at rest.
- **The tint** comes from the brand teal (`mark-seen`), thinned until every ink on it holds its rule. It is the
  one colour in the log that reports nothing: it says "ours". Green, amber and red keep their meaning.
- **The other side:** white on the grey ground in the light theme, as every card; a step lighter than the
  ground in the dark one.
- **A plate** is cut into its bubble, a step towards the ground: the quote, the file and call glyphs, Play,
  the track of a transfer. It keeps its colour while the bubble is selected. On the three fills below it is
  `bubble-other`.
- **A link** is `bubble-own-link` or `bubble-other-link`, underlined: today the same value as the ink, as the
  clients draw it. A mention is the bubble's ink at weight 600 or more, not underlined.
- **A message that mentions you** keeps the `selected` ground it has today, now as its fill, with the inks of
  the other side.
- **A private message in the group feed** has the `private-soft` fill on either side, its lock and note in
  `private` as the first line (after the name; on Android since the redesign v2 the lock the kit's small glyph,
  16, 4 before the note), and the inks of the other side. A mention of you in it changes
  nothing: it is yours anyway.
- **A refused text of ours** (the kit's refused bubble of the delivery mockup; iOS since 18.12.2026 above the
  tray, Android since 20.12.2026 in the log) stands on the failure fill `danger-soft`, its words and links in
  `ink`, its time and edited word in `ink-2`, the red mark and Retry in `danger`: `tokens.json` holds these
  three to their rules on that fill. A plate in it is `bubble-other` and its selected fill (its menu, Select,
  the light of a search) `bubble-other-selected`, where all three keep 4.5:1 in every palette, as on the other
  fills of their own: `bubble-own-selected` would take `ink-2` under 4.5:1 in 4 palettes of 18 (Air black
  4.44, Ink light 4.33, Rose light 4.22, Contrast light 4.36). iOS has no selected look to follow: its refused
  messages stand apart from the log, a press dims them and a tap opens their actions, with no Select and no
  search. One to three emoji alone stand in it too, at the size of words, as iOS draws them.
- **Marks** at the end of ours, the same in every conversation: amber clock in transit (`transit`); faint
  clock while leaving (meta at the 0.45 it has today); one check when sent and two when delivered in
  `bubble-own-meta`; two checks in `mark-seen` when it was seen, where the client marks that; red when refused
  (`danger`). `mark-seen` replaces the brand teal each client had as a literal, in the list and in the
  line under the menu too; in the light theme it is a step darker (#029b7d stands 2.9:1 on an own bubble). The
  literals: on iOS `KQColor.seen` in `AirConversationViews.swift` (`AirStatusMarkView`, `AirRowCell`,
  `ChatReactionPopup`, and the tests that pin it), on Android `AirTranscript.setMarkIcon` (which
  `AirMessagePopup` draws with) and `AirAdapter`, and `msg_status_read` behind `MessageStatusHelper`, on the
  desktop `AirStyle::seenColor` (`airlabel.cpp`, `airlistview.cpp`). `khandaq_teal` itself stays: buttons, PIN
  dots and badges use it, but never a dialog's buttons (X-8, "Components"). Saved Messages carry none.

#### Text and its meta

- **Order inside a bubble:** the name; the private note; the forwarded line; the quote; a picture; the text;
  Read more and Retry; the meta. Reactions stand under the bubble; on the phones since the redesign v2 they are
  the first piece of the meta, inside the bubble (Replies, forwards, reactions).
- **Meta** is "edited" when it was, the time (caption, tabular figures, the digits of the app's language) and
  our mark, 4 between them, in the bubble's meta colour, at the end edge of the bubble's bottom.
- **It ends the last line of the text** when that line leaves 8 and the meta free within the widest bubble: a
  bubble narrower than that grows for it. Their baselines agree. Otherwise it takes a line of its own under
  the text, at the same edge. A last paragraph that runs against the interface (a right-to-left one in a
  left-to-right interface, and the reverse) ends at the far edge, so its meta always takes the next line. The
  text system's own layout of the last line decides, not a count of characters.
- **Each paragraph** stands at the side of the bubble's text its own direction starts from (an Arabic one at
  the right in an English interface, an English one at the left in an Arabic one); a paragraph of figures
  without a letter runs left to right; one of emoji or signs runs as the interface does. The bubble itself
  stays on its author's side whatever its text.
- **Read more** and, on the clients whose log keeps refused messages, **"Not sent. Retry"** are inside, under
  the text, at the start edge; the meta shares their line when 8 is left between, else it takes the next one.
  In "Not sent. Retry" the word and the mark carry the meaning, the colour only repeats it: the mark of a
  message not sent has a shape of its own, and VoiceOver, TalkBack and the desktop's screen readers say it in
  words.
- **A large emoji:** a text of one to three emoji (grapheme clusters, each an emoji) and nothing else, with
  no quote and no forwarded line, has no bubble (a private message in the group feed keeps its bubble, with
  its lock and its note, whatever it holds): the emoji at `emoji-phone` (48) or `emoji-desk` (40), in
  proportion with the message size (on Android the sizes it has for each step), on its author's side, the
  name above it in a group. Its meta is a service plate (below) 2 under it, at the end edge of the emoji;
  marks on the plate keep their colours, the checks are `ink-2`. Android draws these larger already
  (`is_sticker_style_emoji_message`); iOS and the desktop take the same rule. There are no stickers on the
  wire; if they come, they follow this rule.
- **The history of an edit (inbox #185, 21.12.2026).** A tester found the 48 hours to edit long and asked to see
  what a message said before, as in Telegram. The 48 hours stay (MSG-03, docs/MESSAGE-TIME-AND-EDITS.md section 3);
  a tap on "edited" shows the words the message had before.
  - **What is kept:** each device keeps, for each message of its log, the words an edit replaced, each time one
    does: an edit of ours as it is made (as the packet goes; a note of Saved Messages too), and one of theirs as it
    comes, of a person, of a member and of a hidden member alike (their edits apply to what is stored,
    docs/DESIGN-group-mentions-hidden.md section 3.3, rule 4). The words are kept once the edit is stored, never
    for an edit that failed. With the words the moment they were written: the original's, the moment the bubble
    dates the message by (docs/MESSAGE-TIME-AND-EDITS.md section 2.4); an earlier edit's, the time its packet said.
    The versions are in the order they were kept, never sorted by their moments, which two clocks may disagree on.
    An edit that came before its message keeps the message's own words as the original (iOS drops such an edit, as
    it did, so the message stays as it was sent). Nothing goes over the wire: the words are those this device held,
    so an edit made twice while the other side was away reaches them once, and their history holds the original
    alone. An edit that changes nothing (its words, its time) keeps nothing; a text changed before it left has no
    mark and no history, as nobody saw the words before.
  - **Bounded:** a message keeps at most 20 versions and 32 KiB of their words (UTF-8). Past either, the oldest go
    first, but never the original nor the newest. An edit over the wire holds at most 1300 bytes, so the 20 bind
    first; the 32 KiB bind for the long texts, a first text that came in parts and the notes of Saved Messages, of
    which the original and the newest stay whole. Where versions in between went, the sheet says so in one line in
    their place, "Some versions in between were not kept."
  - **The sheet:** a tap on "edited" opens a sheet from below titled Edit history: the versions newest first, the
    words as they are now at the top, each under its moment as the line under the menu writes it ("today at
    07:00"), in `caption` and `ink-2`; the last one, the first words, says Original before its moment. The words of
    a version are those its bubble showed (no header of a reply, no block of mentions, no line of a forward; a place
    by its coordinates), whole, however long, and drawn as the reader of a long text draws them: at the message
    size, with their formatting, their emoji and their links. A long press on them copies them whole. A message
    edited before this version of the app has no versions kept: the sheet holds its words now and one line, "Earlier
    versions of this message were not kept on this device."; the same line closes a list whose first words were not
    kept. The list scrolls under the title when it is long. The sheet closes when its message goes.
  - **The mark** takes a tap where it stands, for the words of a text and of a caption, an album's too. Its target
    is grown to the platform's (`size-target-android`, 48; `size-target-ios`, 44) within the row of its message and
    moves nothing: what takes a tap of its own there keeps it, a link of the words, a reaction, a quote, a picture,
    Read more. While messages are being selected a tap picks the message, as anywhere in its row. The screen reader
    reads it as a button, "edited", with the hint Edit history. A long press on it is the message's.
  - **Every way a message goes takes its history with it.** The versions are rows of a table of the profile's
    database, beside the messages and named by the message's row, and a trigger of the database deletes them in
    the statement that deletes the row. So every way that deletes rows takes them, one message or a chat's
    thousands alike: Delete for me; Delete for everyone, ours as it goes and theirs as it comes, in a chat or a
    group; the end of the auto-delete timer; Clear history; Delete chat; Delete contact, and Block, which takes the
    chat as Delete contact does; Delete group (a group only left keeps its log until it is deleted, and the
    versions with it); Remove system messages. The ways that delete no row
    take the table: a profile imported over this one empties it with the messages; Delete profile and Erase
    everything (the PIN's too) delete the database file it is in, and nothing of it is kept anywhere else (no
    preferences, no files); a restore puts in place a database the backup builds, whose table starts empty; Delete
    this space takes that space's database. A step of the database that builds a table of messages again drops
    its trigger: each start sets the triggers again where missing, before anything is deleted, and deletes the
    versions whose message is gone. On iOS the versions stand in the message's own row of the profile's database
    (`OCTMessageAbstract.earlierVersionsJSON`), so whatever deletes the row takes them in the same write, with no
    trigger and no sweep; Delete profile, Erase everything and Delete this space delete the folder the database is
    in; a profile imported is one more profile, never put over another; and a restore builds a database of its own.
  - **A message deleted for everyone never shows its earlier words:** Android and iOS delete its row, and a reply to
    it says only that it was deleted, so its versions went with it, and an open sheet of it closes. Neither writes a
    service line over a message's words: the rows whose words change without an edit (the line of a file as it
    comes, the parts a long text is cut into before it leaves, a text changed before it left) are no edited text;
    they carry no mark and keep no versions.
  - **Not in the profile backup.** The words an edit replaced are words their author took back, and the backup
    keeps out what was taken back, as it keeps out a deleted message (docs/PROFILE-BACKUP.md section 5); they are
    this device's record of what it saw replaced, not the same on two devices, as the place a chat was left at
    is not; and the format three clients write and read stays as it is. A message restored keeps its "edited",
    and its sheet says the one line.
  - **Coming from the version before:** step 10258 of the database adds the table, empty. A message edited before
    keeps its mark; its sheet holds its words now and the one line, until its next edit, after which it holds the
    words that edit replaced over the line. On iOS schema 53 adds the property to the messages, empty on each.
  - **The open chat shows an edit at once,** for its author and for the others, of a text, of a caption and of an
    album's caption alike, the words and "edited" together, and so it shows a reaction to an item of an album.
  - **Where:** Android (`EditHistoryBook`, `AirEditHistory`) and iOS (`OCTMessageAbstract.applyEdit(withText:editedAt:)`
    in objcTox, which every edit is stored through; `AirEditHistory.swift`: `EditHistory`, what the sheet says,
    `AirEditedMark`, the mark, `AirEditHistoryController`, the sheet) since 21.12.2026; the desktop next (PARITY
    MSG-42).

#### Pictures, files, voice, calls, places

- **A photo, a video, an album, a map** fill the bubble from edge to edge and are cut by its corners (a clip or a
  mask, never a corner painted over them: "Chat backgrounds", How it is drawn), in a run as well; the gaps inside an album grid stay 2. Where a name, a quote or a forwarded line stands above, it
  keeps the padding and the picture's top corners are square; the same at the bottom over a caption. The box
  of a picture is what each client gives it today, at most as wide as the widest bubble and at least
  `bubble-min` (120): a narrower picture is centred on the plate. The bubble is as wide as the picture.
- **Android and iOS since the redesign v2** (the kit's `.photo-msg`, for dsg-media; owner's choice through main 16.12.2026;
  iOS since 18.12.2026, #1836):
  a photo, a video, an album and a map stand `space-4` (4) in from the sides of the bubble, from its top where
  nothing stands above and from its bottom where nothing stands under, with every corner round at `bubble` less 4
  (12), cut out of the picture so the bubble's fill shows around it; a name, a quote or a forwarded line above
  keeps its padding. The bubble is the picture plus 4 on each side, at least `bubble-min` (120). A caption, a
  file's state and the meta under a picture stand 10 from the bubble's edge (4 and the kit's 6). The box of a photo
  and the width of its caption follow docs/MEDIA-BOX.md. The desktop keeps the rule above until its stage.
- **Meta over a picture** with nothing under it: a plate of `media-shade` with radius `round`, 6 from the
  bottom and the end edge of the picture, 2 and 6 of padding, the words and checks in `fixed-white` (15.37 /
  17.40), `media-seen` (6.11 / 6.92), `media-transit` (7.70 / 8.72) and `media-danger` (6.76 / 7.66). An album
  has one plate, over the bottom end corner of its grid. The length of a video moves to its top start corner,
  on the same plate.
- **Play on a video** (22.12.2026, task 35b): in the middle of a video that is here, over its picture or on the
  plate of one whose picture cannot be read, the glyph of Play in `fixed-white` on a disc of `media-shade` the size
  of a control (36), as on a cell of an album; never the outline alone, which a light picture hid. The box of a
  photo or a video of theirs before its bytes has the same disc with the mark of where its bytes are
  (docs/LARGE-FILES.md 11.1). A circle at rest has it over its cover on iOS since task 47 (22.12.2026,
  docs/VIDEO-MESSAGES.md section 5), where it had the outline alone; Android draws its own dark disc there.
- **A caption** stands under the picture in the same bubble, as wide as the picture, and the meta ends the
  caption by the rule of the text. So does a caption the client pairs with its picture today from a message
  of its own; never a text whose words open with the line of a forward, which stands as a message of its own
  under its line "Forwarded from" (14.12.2026, inbox #153; docs/DESIGN-forward-multi.md section 5).
- **A file:** its glyph on the bubble's plate with radius `control`, the name in ink, the size, the state and
  what is left in meta, the actions as words (the first in ink, the rest in meta), the track of a transfer on
  the plate with ink over it. **A voice note:** Play on a round plate with an ink glyph, the played part of
  the wave in ink, the rest in meta, the length in meta, the speed on the plate. **A call:** the phone glyph
  on the plate and the words in ink. Each keeps its words and its states. Their meta stands at the end edge
  level with the bottom of the body, on a line of its own when the body leaves less than 8; a body never runs
  under it. A call stands on the side of who called. An answered call of an older history, which does not say
  who called, stands at the start edge.

#### Replies, forwards, reactions

- **The quote** stands after the name, the note and the forwarded line: a plate of the bubble with radius
  `small`, padding 4 and 8, the name (`label`, 600; on the phones `quote-name`, 13 at 500) in the tone of
  the quoted person ("You" in `tone-5`; meta when nobody is known), the words in the bubble's ink, caption, two lines at most, the picture as today. On
  Android and iOS since the redesign v2 (the kit's `.km-quote`; iOS since 18.12.2026) its radius is `field` 8 and the reply glyph, small (16),
  stands 4 before the name in the name's colour. A
  tap brings the quoted message and lights it. A reply to a photo or a video with a caption quotes the
  caption, as one to an album does, and names the picture; to one without, it quotes what it is ("Photo").
  A picture whose caption came in the fields of its BEGIN, in a group where the first sight decides for it, is
  quoted by what it is alone, and a reply to a row of that caption is one to the picture (docs/LARGE-FILES.md 11.4).
  The caption is the one the client shows under the picture: of the picture's author, or, for a picture and words
  that nobody confirmed, of the author both claim through the one member that relayed both
  (DESIGN-ngc-signed-history-sync.md section 13). A quote of the picture or of its caption leads
  to the bubble of both, which comes to the middle and is lit whole (01.12.2026, inbox #109). The cases, and
  the tests that hold each client to them: `tools/replies/reply_vectors.json`. Once the message it quotes is
  edited, the quote shows its words now, live, and a picture's label or a file's name stays; a caption saved
  empty leaves the picture's label (docs/MESSAGE-TIME-AND-EDITS.md section 6, B1 of 12.12.2026).
- **Whom a quote names** is the author as this device knows them (`docs/NAMES.md` 9), "You" only over a message
  of ours for certain: a name that looks like that word is no name. One whose author nobody confirmed says
  "Author not confirmed", and one of nobody known here the name that came with it, or "Unknown" without one,
  all three in meta. Over the field a reply says
  "In reply to yourself", "In reply to" and the name it carries, or "Reply to a message" when it carries none
  (01.12.2026, inbox #115; the cases are the "heads" of the same file). The head carries the time its message was
  sent, by which the device of its author finds it: for a message that came by the history of a group, the time of its
  record, never when it came here (14.12.2026, inbox #162).
- **The bar over the field on Android since the redesign v2** (C03 reply and edit, 17.12.2026) is the kit's quote:
  on the surface, 12 in from its sides and 8 over it; the reply glyph, or the pencil of an edit, in `accent`;
  then the quote, a stripe of `accent` 3 wide as tall as its words, the head in `accent` and the words in `ink-2`
  (`quote-title` and `quote-text`, 14); then the X, a round 48, 12 after the words. Since W1 its head is the
  author alone, as the kit's (the name isolated, "You" over ours, "Reply to a message" for none); TalkBack
  still hears "In reply to" and the name, and an edit says "Editing"; what it does stays.
  On iOS since 18.12.2026 the same plate (`ChatReplyPreviewView`): the X a 44 target, VoiceOver hearing
  "In reply to" and the name; an edit of a message still in the tray says "In transit" with the clock, and
  Cancel sending in `danger` under it calls the message off once the edit has ended unsaved; when the message
  leaves meanwhile the plate is an edit's again.
- **A forwarded message** says "Forwarded from" and the name, isolated, as a line of its own in meta, `label`,
  and "Forwarded" alone when its header names nobody. The text on the wire keeps its header line. A forwarded
  file, photo, video, voice note, circle or album says so the same way, over it, on the sender's side too: its line
  travels as a text right after it, tied to it by the id of the file (docs/DESIGN-forward-multi.md 5.1, inbox #171).
  (02.12.2026, inbox #113; the cases are `tools/forwards/forward_vectors.json`.) A forward writes one header
  over the words: the name the author of the message gave themselves, as this device knows them by their
  key, never the alias they have here nor a name that a header inside the text says, and every such header
  goes; no name for an author nobody confirmed; the label of their key for one whose own name is none, a word
  for nobody or a word for us. A message of ours goes to people under our own name, or under no name, and
  into Saved Messages with no header at all; a forward of ours goes on with its header. Into Saved Messages
  the header of a member's message names the group too, after the word for nobody for an author nobody
  confirmed ("Forwarded", the dot and the group); to people it never does. Read back, a header with
  the word for us that an older version wrote over its own message names the author of that message (the
  label of their key when they gave themselves no name or nobody confirmed them, "You" for ours), and in
  Saved Messages it is ours; a header that names somebody in words is shown as it says, whoever's message it
  is, one whose author nobody confirmed too (K-01): that row still says "Author not confirmed", and a forward
  of it names nobody. "You" over a forward is shown and never written. Android alone kept rows in Saved
  Messages whose header is the title of a group or a name that is no contact's own (the `mark` of the cases and
  "Lessons" or "Mother"): to people such a line goes as the `mark` and "Forwarded", and the words under it never
  become ours; no other client has such rows.
- **Reactions** are chips under the bubble, 4 below, starting at its start edge for theirs and ending at its
  end edge for ours, 4 apart, wrapping within the widest bubble. A chip is a pill (`round`, padding 4 and 8,
  caption, tabular count) on `bubble-other`; one that holds our own reaction is on `bubble-own`. On
  Android since the redesign v2 (the kit's `.km-heart`) a chip is padded 4 and 10 with the count at 600,
  theirs in `bubble-other-meta`, ours on `selected` (the kit's tint) in `accent`. A copy of the reaction a person
  shows (its packet sent again, after a reconnect) is no new reaction (MSG-46): it moves no chip, also once ours
  came after it, and it neither marks the chat nor notifies (docs/DESIGN-chatlist-badges.md 2.1).
- **Reactions inside the bubble (the phones, redesign v2, C03).** On the phones (Android since 17.12.2026, iOS
  since 18.12.2026) the chips are no longer under the bubble but inside it, as the kit's `.km-heart` stands in
  `.km-msg` before `.km-clock`: they are one more piece of the meta, the first one. Everything below is what a
  client needs to repeat it.
  - **Order** from the start of the meta to the end edge: the chips, "edited", the time, our mark, 4 between
    each two (between the chips 4 too). In a right-to-left interface the same order from the end edge, mirrored:
    the mark at the left edge, then the time, then "edited", then the chips.
  - **A chip inside** has the size and the words of a chip under a bubble (padding 4 and 10, `caption` at 600,
    tabular count, radius `round`; 24 high on a phone). One that holds our reaction is on `selected` in
    `accent`, as under a bubble. One that does not is on `field-fill` (the kit's `subtle`) in
    `bubble-other-meta`: `bubble-other` would vanish on their bubble.
  - **Vertically** the line of chips is centred on the line of the time (on "edited" without a time; on the
    baseline without both); the text's baseline, the time's and "edited"'s stay one. The meta is as tall as its
    tallest piece, so a chip makes the line of the meta 24 high.
  - **Where the meta goes** follows the rule of the meta above, with the chips counted in its width: it ends the
    last line of the text (or of a caption, or the line of a file's kind and size, or the line of Read more and
    Retry) when that line leaves 8 and the whole meta, chips included, free within the widest bubble; a narrower
    bubble grows for it; otherwise the meta takes a line of its own under the text, at the end edge. A bubble is
    as wide as its widest line and its meta with the chips.
  - **Too many chips** for one line with the rest of the meta: they wrap, 4 apart, in the width the widest
    bubble leaves after the rest of the meta and the 4 before it; their last line stands on the line of the time
    and the lines before it go up. Such a meta never shares a line with words (the lines over it would climb
    into the text): it always takes a line of its own, as tall as all its lines.
  - **Exceptions: under the bubble, as before** (4 below, at the author's side): a photo, a video, a round
    video message or an album without a caption (their meta is on a plate over the picture, or ends the line of
    the file's actions under it) and a large emoji (its meta is on a plate under it). With a caption the chips
    are inside, on the caption's last line or the line under it. Nothing else changes: the corners of a bubble
    still go by its place in its run, the gaps between bubbles by the run (2 inside a run, 8 between runs), the
    group tile stays level with the bottom of the bubble, and a tap on a chip still toggles that reaction.
  - **The desktop keeps the chips under the bubble** for every message: the phones come first in the redesign
    (owner, 15.12.2026), and the desktop takes this when its bubbles take the v2 kit. Until then this is a
    known difference of layout only (PARITY MSG-07), not of what the reactions are or do.
  - **Android:** `AirEntryMetaLayout.adoptReactions` (the row hands it `reactions_row` from under the bubble,
    `AirBubbleRow.findParts`), `setReactionsUnder` (`AirFileEntry.stand`, `CircleEntry`), the drawable
    `air_bg_reaction_inside`; tests `AirEntryMetaLayoutTest` (the cases above) and `AirBubbleRowTest` (corners,
    run gap and tile with the chips inside).
  - **iOS:** `AirEntryMeta.hold` (the chips are its first piece; `spansLines` when they wrap, `widest` the room
    they wrap in), `BubbleView.reactionsStandUnder` and `homeReactions` (the exceptions; the row keeps them under
    the bubble, `AirBubbleEntry`), `AirReactionChipsView.inside` (the look of a chip inside); tests
    `AirReactionsInBubbleTests` (the cases above, a tap on a chip, chips that come later). A tap on a chip toggles
    ours with its emoji since 21.12.2026, as on Android; until then it opened the bar of the quick reactions
    (`AirReactionChipsView.chip(at:)`, the delegate's `chatMovableDateCellReactionTapped`; in a group only where ours
    can go, PARITY MSG-07). A tap off every chip, or on a row being chosen, is the entry's. Tests
    `AirReactionChipTapTests`, `PersonChipTapTests` and `GroupReactionRightTests`.
- **Who reacted (groups, inbox #172, 21.12.2026).** In a group a chip says who gave its reaction, and a long press
  on it lists who reacted with what. In a chat with a person nothing of this: the chip keeps its emoji and count,
  its ground already says whether it holds ours, and a long press on it opens the menu of its message (below).
  - **Faces on a chip.** A chip given by one, two or three members shows their faces after the emoji, 4 from it, in
    place of the count. The faces are the kit's tiles, drawn as the rule of the tiles has them (yours as your own
    tile, with your photo where you set one; a member's with the photo of the contact behind them where there is one),
    16 square (`icon-small`, corners by `avatar-corner`), each one after the first 4 under the one before it. You come
    first, then the others in the order they reacted. The first face is on top: around each face a ring of
    `stroke-strong` is cut out of the one under it, so the chip's own ground shows between them, ours or theirs. A
    chip given by four members or more keeps its count and shows no faces. The faces are lower than the line of the
    words, so a chip stays 24 high and the meta keeps its height; the place of the chips does not change (inside the
    bubble before the time, under it in the exceptions above). The screen reader hears the emoji and the names in the
    order of the faces, "You" for ours.
  - **Who reacted.** A long press on any chip of a group's message, with faces or with a count, opens a sheet from
    below titled "Who reacted": one row per reaction, yours on top, then the others in the order of the chips and,
    under one emoji, in the order they reacted. A newer packet of the reaction a member shows is no new reaction
    (MSG-46), nor is that reaction on a later part of a long text when its parts become one (MSG-44): the member
    keeps their place under its emoji, and the chip its place. A row is the member's tile
    (`tile-row`, drawn as the rule of the tiles has it), the name ("You" for ours; a member as the author of their
    messages is named, else the label of the key, "Member #A1B2C3") and the emoji at the end; it is at least a touch
    target high, and the screen reader hears "name, emoji". A long list scrolls under the title. The members hidden
    here (PARITY GRP-09) are neither on the chips nor on the sheet, and neither is an emoji the rules hide. The
    screen reader names the long press of a chip "Who reacted". A tap on a chip still toggles that reaction.
  - **When each was given (MSG-46, 26.12.2026).** Under the name a second line in `caption` and `ink-3`, one line
    with an ellipsis, says when the reaction was given, as the line under the menu writes a moment
    (docs/MESSAGE-MENU.md 3.4): "today at 20:34", "yesterday at 20:34", "21 Dec at 20:34", with the year for another
    year, by the system's clock and in the digits of the language. The name keeps its one line; the row grows in
    height with large text. The screen reader hears it last: "name, emoji, today at 20:34". The time: ours when it
    was picked; a member's as its packet dates it, never later than it came here (docs/MESSAGE-TIME-AND-EDITS.md
    2.4), and when it came for a packet without a time (a build before 01.12.2026); a copy of the packet, a newer
    packet of the same reaction and an emoji the message has no room for (a 13th) leave it; of the same reaction on
    the first and a later part of a long text made one, the earlier stands (MSG-44). It is kept with the
    reactions, beside the time of each member's newest packet (the entry of the times: "s" beside "t"); a record
    kept before this has the time of the packet alone, shown never later than now. Where no time was kept (a build
    before 01.12.2026; a profile restored from a backup, whose reactions carry no time, docs/PROFILE-BACKUP.md 4.7)
    the row has no second line, never a guess.
  - **The line of reactions in the menu (MSG-46, docs/MESSAGE-MENU.md 3.6).** At the bottom of the card of the menu
    of a group's message with reactions, after the items and over the line of the time left: a row as an item, up to
    three emoji where an item has its icon, "3 reactions", and up to three faces at the end, drawn as on a chip at
    the size of an icon (`icon`, 4 over each other, the ring cut out of the row's ground). A tap closes the menu and
    opens Who reacted. One button to the screen reader: the emoji, the count and the names of the faces.
  - **A long press in a chat with a person** (21.12.2026) on a chip opens the menu of its message, the quick
    reactions over the actions, as a long press anywhere on the bubble does. It never toggles the reaction: only a
    tap does (before, Android took that long press as a tap, and our reaction went away). iOS does so already, its
    log takes the long press and fails the chip's tap; on Android the chip hands its long press to the bubble, in an
    album too.
  - **Not part of it:** the chips at the bottom left of the bubble, as an iOS tester asked, is a question for the
    owner; the approved place stays.
  - **Android:** `AirReactionFaces` (the faces and the chip that holds them), `AirReactionWho` (the list and the
    sheet), `ChatReactionsUiHelper.bind_reactions_row` with the group's id from the four group holders and
    `MediaAlbumUi` (an album's chips now leave out the reactions of hidden members too, as a message's do); the
    string `air_reaction_who_reacted`; `ChatReactionsUiHelper.holdOpensMenu` (a person's chip hands its long press
    to `layout_message_container`); tests `AirReactionFacesTest` (which chips, the faces, the ring, the long press,
    a person's chat and its long press, the wiring) and `AirReactionWhoTest` (the order, hidden emoji, a row).
    KHANDAQ (MSG-46): `AirReactionWho.when` (the time of a row), `AirReactionWho.menuLine` and `menuRow` (the line of
    the menu), `AirMessagePopup.whoReacted`; the time kept by `HelperMessageReaction` (`withGroupReactionTimes`,
    `shownAt`) and carried by `MediaAlbum.mergedReactions` and `GroupWholeBook`; the plural `air_reactions_count`;
    tests `AirReactionLineTest` (the cases of tools/message-menu, the row, the words), `GroupReactionTimesTest`, the
    receive path in `GroupPacketCopiesTest` and the time of a row in `AirReactionWhoTest`. KHANDAQ (task 60,
    01.01.2027): your face with your photo, `PeerPhotos.Kind.YOU` (your photo as Air's own tile signs it, by its
    content, looked up once in 3 s at most) and `ChatBubbleUiHelper.show_own_photo`, on a chip and in a row of the
    list; tests in `AirReactionFacesTest` and `AirReactionWhoTest`.
  - **iOS:** `AirReactionChipsView` (the faces on a chip: each face its tile on a ring of the chip's fill, which lies
    over the face under it, the first one added last so that it lies over the others; `pressed(in:at:)`, the chips
    under a long press), `AirReactionFace`, `ChatGroupController.facedChips` (the faces on the chips of a message, a
    file and an album; an album's chips left out hidden members already), `ChatReactionsFormat.whoReacted` (the order
    of the list), `AirWhoReactedController` and `AirWhoReactedRow` (the sheet). VoiceOver reads an entry as one
    element and its chips as none, so Who reacted is an action of the entry wherever it shows reactions
    (`ChatMovableDateCell.whoReactedAction`). The string `air_reaction_who_reacted`; tests `AirReactionFacesTests`
    (the order, an album, the faces and their place, right to left, a press) and `GroupWhoReactedTests` (the faces,
    the sheet on a long press, the menu beside the chips, the VoiceOver action). KHANDAQ (MSG-46):
    `AirWhoReactedController.Row.given` and `AirWhoReactedRow.givenLabel` (the time of a row), `AirReactionTimes` (the
    times a message or an album keeps, "s" else "t" never later than now), `AirReactionLine.menuLine` (the line),
    `ChatMenuReactionsLine` and the row of the card in `ChatReactionPopup.presentMenu` (the faces by
    `AirReactionChipsView.ringedFace` at `icon`), `ChatGroupController.menuReactionsLine` and `reactionTimes`; the
    time kept by objcTox (`kqGroupReactionsWithActorTimes` in `OCTGroupReactions`, "s" beside "t" as on Android),
    taken by `OCTSubmanagerGroupsImpl` as a reaction shows anew, a newer packet of it moving nobody and one a 13th
    emoji takes away taking its mark, and carried by a whole as it is bound (`kqGroupReactionsOfWhole`,
    `kqGroupReactionsOfSame`); the plural `air_reactions_count` in `Localizable.stringsdict`; tests
    `MessageMenuVectorsTests` (the cases of tools/message-menu), `ChatMessageMenuTests` (the moment of a row, the
    words in every language), `ChatMessageMenuCardTests` (the row of the card), `GroupWhoReactedTests` (the time of a
    row, the line in the menu, none without reactions or on a private message), the receive path in
    `GroupPacketCopiesTests` and a whole in `GroupWholeReactReplyTests`. KHANDAQ (task 60, 01.01.2027): your face with
    your photo, `AirMemberPhotos.ownPhoto` (decoded once while the profile's photo stays the same) in
    `ChatGroupController.reactionFace`, on a chip, in a row of the list and on the line of the menu; tests in
    `GroupWhoReactedTests`.
  - **The desktop:** next (PARITY MSG-39, MSG-46).
- **The double-tap reaction (task 52, MSG-45, docs/QUICK-REACTION.md).** A double tap on a message (a double click
  on a computer) puts the reaction Settings > Chats names, a thumbs up at first, and a second takes it back, as a pick
  in the bar does. On the phones the chip that holds ours then comes in with a scale from 0.6 and a fade in `state` on
  `out`, and a chip that goes fades in `tap`; with reduced motion a fade alone; a light haptic with it, no sound. A
  tap on a chip, a link or a button stays theirs: a double tap there is two taps.

#### Days, the unread mark, service lines

- All three are centred words on a plate, in the middle of the log: `service-plate`, radius `bubble` (at most half the height), padding
  4 and 10, caption, `ink-2`, no bubble, no tail, no side, at most as wide as the widest bubble, then they
  wrap. The day is in weight 500; the unread mark is in `ink`, weight 500; the names in a service line keep
  their tones and open the member, as today. The floating day over a scrolled log is the same plate.
- Until now the day and the unread mark stood at the margin without a plate, and a service line was centred
  without one (`ink-3` on iOS, `ink-2` on Android and the desktop).
- Service lines one after another stand 2 apart, each on its own plate.
- **Android since the redesign v2** (C03 chat, 17.12.2026): the day over a message and the unread mark are
  the kit's plain words, no plate: 12 medium (`time` at 500) in `ink-2`, 12 over them and 12 under them (the
  kit's 7 between and 5 around a day); the unread mark keeps its own words. The day that floats over a
  scrolled log keeps its plate, since bubbles pass under it, in the same 12 medium. A service line is not in
  the kit and keeps its plate. iOS since 18.12.2026 the same (`AirServicePlateView.showsPlate`), in its
  spacing of 9 around the words; the desktop keeps the rules above until its stage.
- **The floating day** (inbox #178, 21.12.2026): while the person moves the log (a drag, and the fling after it),
  the day of the topmost message shown floats at the top of the log in the words of the day marks ("Today",
  "Yesterday", a date) on the plate above, 6 under the pinned message (in a group under the Community's card). It
  fades in (`tap`), fades out (`layout`) 1.2 s after the log stops, and stays if the log moves again before; a jump
  to a message, a new message or opening the chat move the log without it. It stands in the log's own frame, so the
  header with its search, the bar of the messages picked and the field are never under it. Android has had it in a
  person's chat and a group since stage 2; since 21.12.2026 it fades as iOS's (it slid in from the top and away
  400 ms after the stop), comes with the first day of a move that began without one and goes with the last message
  of a log emptied (`ConversationDateHeader`, ConversationDateHeaderTest). iOS since 21.12.2026 in a person's chat,
  a group and a member's thread alike (`AirFloatingDay`, which `ChatPrivateController`, `ChatGroupController` and
  `GroupPeerPrivateController` install over their logs; AirFloatingDayTests, GroupFloatingDayTests,
  PersonFloatingDayTests, GroupPrivateMenuTests); it had been in a person's chat only.

#### The menu, the choice, the light on a message

- **While its menu is open** (a long press, a right click) the bubble has the fill `bubble-own-selected` or
  `bubble-other-selected`, a mention and a private message of either side the second; it takes it in the `tap`
  time and gives it back as the menu closes. Its ink, its plates and its shape stay. A bubble that is all
  picture is cut out of the menu's scrim on the phones and is not dimmed itself; on the desktop, whose menu
  dims nothing, it takes `scrim` over the picture (corrected on 01.12.2026). A large emoji takes the selected
  fill of its side under it, with radius `bubble`. Reactions, tile and the rest of the row stay as they are.
- **Under the menu only the message is clear (inbox #186, 21.12.2026).** A tester asked for the message alone to be
  seen, as in Telegram: under the dim alone the chat could still be read. On the phones what the menu's dim covers is
  blurred as well, and only that: everything under the header (the log with its wallpaper, the floating day, the
  pinned plate, the bands, the field); the header stays as it is, sharp and undimmed. The bubble the scrim leaves out
  (its shape, an album whole, the plate under a large emoji) stays sharp in that same shape; its reactions and the
  rest of its row are blurred with the log, as they are dimmed with it. The quick reactions, the card of the items
  and the full list of reactions stand sharp over it all.
  - **The blur** is a Gaussian of radius `space-16` as Android's RenderEffect takes a radius (16 dp, a standard
    deviation of about 9.5 dp; the same deviation in points on iOS), its edges clamped: the pixels at an edge
    extend, so no edge of the screen goes dark or clear under it.
  - **It comes after the dim and goes before it:** the screen is never seen blurred without its dim. On Android the
    menu is a window of its own over the screen's, and each draws in its own time (a slow phone, a long log), so
    each waits for the other. As the menu comes in, the blur comes in the `state` time on the dim's own curve, at
    once with reduced motion (animations off), but only once the menu's window is on the display, a few frames
    after the dim begins. As the menu begins to go, whichever way it goes (an item, a tap beside it, Back), the blur
    goes at once, as the light of its message does, and the dim goes only once the screen under it has drawn itself
    clear: then in the `tap` time, and at once after Back, as before. Where one window draws both (iOS), the radius
    just follows the dim's alpha, in and out: the dim comes in the `state` time there too (it stood at once until
    21.12.2026) and goes in the `tap` time. Nothing moves for it. The log under it is the live log (a message
    that comes, the keyboard going), and the shape kept sharp follows the message on every frame, as the cut-out of
    the scrim does; while the menu waits for the keyboard to go, unseen, nothing is blurred.
  - **Where:** Android 12 and later (`AirMenuBlur`: RenderEffect on the views under the dim, the bubble's shape
    kept out of it); Android 11 and earlier keep the dim alone, as before, for they have no RenderEffect. iOS on
    every version (`AirMenuBlurView`): between the screen and the dim stands a picture of that screen, one pixel a
    point, through three boxes one after another, which make the same Gaussian; it is drawn again as soon as
    something under the dim moves, and twice a second for what changes in its place (a tick, a reaction). The
    lifted copy over the dim is the bubble kept sharp, and the header is out of the menu's view. The row of
    reactions by itself (React of the system menu) leaves no message out of its dim, so it blurs nothing. The
    desktop's menu dims nothing, so it blurs nothing either (PARITY MSG-41).
- **On iOS** the menu is the app's own (`ChatReactionPopup`), because the system one has no room for the row of
  reactions: the lifted copy is the bubble in its own shape with the selected fill, with no plate under it,
  and the dim and the motion stay. If a screen shows the system menu, its preview (`UITargetedPreview`) is
  cut to the same path.
- **In Select** a chosen bubble has the selected fill (one that is all picture takes `scrim` over the picture)
  and its check mark at the start edge of the row; the row has no ground. A tap anywhere in the row chooses
  it. Outside Select the press and the right click act on the bubble, a swipe to reply on the whole row;
  plates of days and service lines do not move with it. On the phones every message's row has the round mark
  of a choice at its start edge while Select lasts, as a chat chosen in the list has it (CNT-07): a ring of
  `line-strong`, `switch-on` under a white check once picked, level with the middle of the bubble; plates of
  days and service lines have none. Its room (the mark 20 and 12 after it on Android) is kept from the moment
  Select begins to its end, picked or not, so a pick moves no bubble: theirs move aside once, in the `layout`
  time and at once with reduced motion, the mark coming in with them, and ours are never so wide that they
  run under it. TalkBack hears a row as checkable, and checked once picked. Android since 20.12.2026 (C03
  Select), as iOS's table draws it; until then a bare check stood on the picked rows alone, and the bubble of
  theirs moved 28 at each pick. A service line, which nobody wrote, is never picked: a tap on it, or TalkBack's,
  picks and counts nothing, and its menu has no Select (Android since 20.12.2026, as iOS in a person's chat;
  iOS in a group since 20.12.2026 too, where it had the mark and a tap picked it).
- **The light** of a tapped quote, a pinned message and a message found is the selected fill in the bubble's
  shape (a bubble that is all picture takes `scrim` over the picture, a large emoji its fill as in the menu),
  over the 1.2 s it has today, in and out; with reduced motion it stands still for that time. No translucent
  layer over the row.
- **What a search found** in a conversation stands in the kit's mark, as a message found in the list's search:
  each place of the query in `ink` on `selected` at 600, whatever the ink of the bubble (code in its mono's
  medium, an italic still slanted), in a caption and in the name of a file found by it too. iOS since
  20.12.2026, as Android since W9; it was the system's yellow under the bubble's ink, 3.4:1 for the light words
  of the dark theme, and the kit has no yellow.
- **The list of what a search found (inbox #181, 21.12.2026).** A search in a conversation can show the messages it
  finds as a list, as Telegram's does, besides the steps through the log; the log is where a search starts and stays
  the default.
  - **The button** stands at the start of the bar of the steps, before the counter: the kit's `list` glyph in
    `ink-2` on a touch target (48 on Android, 44 on iOS), named "Show as list", there while the search is open
    whatever it finds. While the list shows, the same button holds the kit's `message-square` glyph and is named
    "Show in chat": a tap takes the list away and leaves the log where the steps stand. The bar keeps 4 at its start
    for it, and the counter follows it 4 after.
  - **The list** stands in the place of the log, under the header with the field of the search (its words, its focus
    and the keyboard stay as they are) and over the bar, on `surface`: one row for every message the query finds,
    the newest first, as the steps count them. It follows the query as the steps do; while the query looks for
    nothing or finds nothing it is empty and the counter says why (Nothing found). It opens with the row the steps
    stand at in view.
  - **A row** is the kit's row of a message found, as the search of the list of chats draws one: the tile of who
    wrote it (yours as your own tile, theirs with the photo of the contact where there is one), the name, "You" for
    ours (a member as the author of their messages is named, else the label of the key; in Saved Messages every row
    is yours), the moment its bubble shows at the end of that line as the list of chats writes the time of a row (the
    time for today, Yesterday, the date), and one line of the words the message is found by (a text, a caption, a
    file's name, as the steps find it), each place of the query in the kit's mark. The line starts at the first
    character of the words that is no white space; when the first place of the query starts more than 24 characters
    after that (UTF-16 code units, as the places count), the line starts at the first word that begins in the 16
    before the place, at the place itself when none does, after an ellipsis, so the place is in view. A word begins
    after white space. Line breaks are spaces on that line. The row the steps stand at is on `selected`, where its
    places keep their strong ink on the same tint.
  - **A tap on a row** takes the list away, the steps stand at its message (the counter says its number), and the
    log brings it up to the middle and it glows, as a step does. The arrows stay on the bar and step as before; a
    step while the list shows takes it away too and shows its message in the log.
  - **Back** takes the list away first, and the next Back closes the search as before; the search closing takes the
    list away with it. iOS has Cancel in the field of the search rather than a Back: Cancel closes the search and the
    list together, and the screen reader's escape takes the list away first.
  - **The screen reader** hears a row as "name, words, day", the name isolated, and the button by its name. While the
    list shows, the log under it is not drawn and the screen reader does not reach it (a view only covered is still
    in its tree); the log keeps its place, so a message brought up behind the list stands there when the list goes.
  - **Android:** `ChatSearchList` (the list and its line, `air_message_row` as the list of chats),
    `ChatSearchSession` (what was found and who wrote it, the list's state, a tap on a row), the button
    `chat_search_list_toggle` in `chat_search_steps`, `ChatSearchBack` (the list goes first); the strings
    `chat_search_show_list` and `chat_search_show_chat`; tests `ChatSearchListTest` and `ChatSearchSessionTest`.
  - **iOS:** `ChatSearchStepper` (what was found, the list's state, a tap on a row), `ChatSearchList` (the list) and
    `ChatSearchLine` (its line), each row the kit's row of a message found as the search of the list of chats draws
    it (`AirMessageCell.configure(found:)`); the button `chat.search.list.toggle` on `ChatSearchStepperBar`; who wrote
    a row as each screen names them (`searchAuthor(of:)`); a tap on the pinned strip over the list takes the list away
    before it moves the log; the strings `chat_search_show_list` and `chat_search_show_chat`; tests
    `ChatSearchLineTests`, `GroupSearchListTests`, `SearchCloseRowsTests` and the pictures of `ChatSearchSnapshotTest`.
  - **The desktop:** later, the phones first (PARITY MSG-40).

#### Motion

- **Theirs** rises 8 and fades in, `state` on `out`. **Ours comes out of the field:** it starts lower by its own
  height and the gap to the field, at most 64, cut by the bottom of the log, and fades in as it rises,
  `layout` on `out`; the log moves up with it on the same curve.
- Only what arrives while the conversation is open and its end in view moves. The history, a page of it and
  the first frame never do. The tray still unloads one by one (`stagger`).
- A bubble above that joins a run changes its corner, and the tile goes to the new last bubble, in the same
  frame without motion.
- **Reduced motion:** a fade only, at most 120 ms.

#### What changes against the transcript

Shared, done with this contract: the tokens and their generated files, the component on the design system
page (`kq-log`, `kq-entry`, `kq-quote`, `kq-service`, `kq-react`). No client draws differently until its own
change. Corrected on 01.12.2026: that page padded a bubble 6 and 12 and made Retry 28 high. The error was the
page's: it has the phone's 8 and 12 and 36 (`control`) now; the desktop keeps the 6 of the text above.

| | iOS (`khandaq-ios/Antidote`) | Android (`com.zoffcc.applications.trifa`) | Desktop (`khandaq-desktop/src`) |
| --- | --- | --- | --- |
| Ground, sides, width | `ChatPrivateController`, `ChatGroupController`, `GroupPeerPrivateController`, `ChatPreviewController` (0.78 and radius 12 go); the cells read `KQColor` and the chat roles in `design/system/ios-theme-roles.json` stay as they are: `AttachmentMenuController`, `ChatReplyPreviewView` and `StaticTableController` share them | `MessageListActivity`, `GroupMessageListActivity`, `MessagelistAdapter`, `GroupMessagelistAdapter`, `air_entry_text.xml`, `message_list_*.xml`, `group_message_list_layout.xml` | `chatlog/chatwidget.cpp` (ground, column), `chatlog/chatline.cpp` (`layoutAir`) |
| Shape, runs, name, tile | `AirTranscriptCell.swift` (`AirEntryMetrics`, `AirAuthorLabel`, `AirAuthorTileView`, `AirEntryFrame`), `BubbleView.swift`; the old `ChatIncomingTextCell` and `ChatOutgoingTextCell`, which no table took any more, are gone | `AirTranscript` (`bindText`, `bindGroupText`, `AuthorTile`), `GroupMessageLayoutHelper` (`RowLayout`: whose name, whose tile), `ChatBubbleUiHelper`, `air_dimens.xml`. The `tg_bubble_*` values go only together with their other users: `chat_bubble_text_with_meta.xml`, `message_list_entry_read.xml`, `message_list_entry_read_compact.xml`, `message_list_self_entry_read_compact.xml`, `values/colors.xml`, `rounded_blue_bg.xml`, `rounded_orange_bg.xml` and the two with a border; the rest of `tg_chat_bubbles.xml` (header, field, recording, date, reply) is not part of this | `chatlog/chatmessage.cpp`, `chatwidget.cpp` (`applyEntryFlags`, `runKeyOf`); the 28 tile is new here |
| Text, meta, marks | `BubbleView.swift` (trailing meta, `alignParagraphs`), `AirEntryTextCell`, `ChatBaseTextCell.swift`, `AirStatusMarkView` in `AirConversationViews.swift`, `AirRowCell.swift` (the mark in the list) | `AirEntryMetaLayout`, `ChatBubbleMetaLayout`, `AirLongText`, `GroupMessageBubbleTextHelper`, `AirTranscript` (marks), `AirAdapter` (the mark in the list) | `chatlog/content/airlabel` (`AirMark`, `AirReadMore`, `AirEntryNotes`), `chatlog/content/text.cpp`, `airstyle.cpp` (`seenColor`), `airlistview.cpp` (the mark in the list) |
| Large emoji | new, in `AirEntryTextCell` | `ChatBubbleUiHelper.is_sticker_style_emoji_message` | new, in `chatmessage.cpp` |
| Pictures, albums, places | `ChatGenericFileCell.swift`, `ChatIncomingFileCell.swift`, `ChatOutgoingFileCell.swift`, `LoadingImageView.swift` with `ProgressCircleView.swift`, the map tile in `BubbleView.swift` (`setLocationMapImage`), the album grid from `feat/ios-media-albums` (`MediaAlbumGridView` in `ChatAlbumCell.swift`) | `MessageListHolder_file_*`, `GroupMessageListHolder_file_*`, `MediaAlbum`, `MediaAlbumUi`, `ChatMediaHelper`, `ChatFileBubbleHelper`, `ChatTransferProgressHelper`, `ChatCaptionHelper`, `chat_media_play_overlay.xml`, `chat_media_transfer_overlay.xml`; places: `HelperLocationMessage` | `chatlog/content/filetransferwidget.cpp`, `airalbumgrid.cpp`, `airlocationcard.cpp` |
| Files, voice, calls | `AirFileEntry.swift` (`AirFileRowView`, `AirProgressBar`), `ChatVoiceMessageView.swift` (the wave, the speed), `ChatIncomingCallCell.swift`, `ChatOutgoingCallCell.swift` | `AirFileEntry`, the call and voice binds of the same holders | `filetransferwidget.cpp`, `AirVoiceNote`, `AirVoiceWave` and `AirProgressBar` in `widget/air/airmediaparts` (the bar of a recording in the field keeps its look), `AirCallLine` in `airlabel` |
| Quote, forward, reactions | `ChatReplyQuoteView.swift`, `MessageReplyHelper.swift`, `AirReactionChipsView` in `BubbleView.swift` | `AirTranscript` (`styleQuote`, `styleReactionChip`), `chat_message_reply_quote.xml`, `chat_reactions_row.xml`, `air_bg_quote`, `air_bg_reaction`, `air_bg_reaction_own` | `AirQuote` in `airlabel`, the reactions of `AirEntryNotes` |
| Days, unread, service | `ChatMovableDateCell.swift` (`setupTranscriptMarks` and the reserved heights, for the day and for the unread mark `AirUnreadBand` picks), `AirSystemLineCell.swift`, the floating day `AirFloatingDay` in `AirBubbleViews.swift` (a person's chat, a group, a member's thread) | `AirSystemLine`, `AirTranscript.serviceLine`, `ChatDateSeparatorHelper` (the day in the log and the floating one, which `ConversationDateHeader` shows and fades; `air_bg_service_plate`, whose colour `kq_service_plate` `ReplySwipeCallback` takes for its badge too, `rounded_date_bg`, `tg_date_separator_*`), `AirUnreadMark`, `air_unread_mark.xml` | `AirDay`, `AirUnread`, `AirSystem` in `chatline.cpp`, `airsystemline.cpp` |
| Menu, choice, light | `ChatReactionPopup` in `BubbleView.swift`; the choice: `multipleSelectionBackgroundView` and the check mark in `ChatMovableDateCell.swift`, `ChatGroupController+MessageTools.swift`; the light: `ReplyTargetGlow` in `ChatReplyController.swift` (a quote and the way back, `ReplyReturnStack`), new after a tap on `AirPinnedStripView`, which scrolls without it | `AirMessageMenu`, `AirMessagePopup`, and the bubble under an open menu marked by `AirMenuHighlightUi` (`AirBubbleLayout.setMenuOpen`); the choice: the selected fill of the bubble (`AirBubbleLayout.setChosen`, `AirBubbleDrawable`) and the round mark of its row (`AirBubbleRow`, `AirUi.roundCheckGround`), which `AirBubbles` sets for `MessageListActivity` and `GroupMessageListActivity`; the light: `ReplyTargetJump` (`FLASH_MS`) lights the bubble (`AirBubbleLayout.light`), called by `MessageListFragment`, `GroupMessageListFragment` (the way back of `ReplyReturn` too) and `AirPinnedMessageBar` | `widget/air/airmessagepopup`; the choice: `AirSelectionGutter` in `widget/air/airpinnedbar`, `chatwidget.cpp`; the light in `chatwidget.cpp` and `chatline.cpp` |
| Private message, mention | `BubbleView.swift` (`bindPrivateNote`), `ChatGroupController.swift` (the grounds of `contentView`) | `AirTranscript` (`air_bg_entry_private`), `GroupMentionHelper` | `AirPrivateNote` in `airlabel`, the ground in `chatline.cpp`, the mention in `themes/default/chatArea/innerStyle.css` and `themes/dark/chatArea/innerStyle.css` |
| Motion | `AirEntryTextCell.animateArrival` in `ChatPrivateController`; new in a group and for the other cells | `AirTranscript` (`applyArrival`) | new here, in `chatwidget.cpp` |
| Stays | the tray and its rows (`AirTrayView`), the refused messages above it, the header with the presence line under the name (task 19A: no band), the field and its hint, the plate of a reply over the field (`ChatReplyPreviewView`); typing is a word of the presence line, the old `ChatTypingHeaderView` stays hidden | the tray (`AirChatPanel`), a refused message in the log, the header with the presence line under the name (task 19A), the field; typing is a word of the presence line; the old conference screen takes the fills and the radius only | the tray (`airtray.cpp`), the header, the field and its hint; the typing line (`createTypingNotification`, an 18 icon) and "Reformatting text" (`createBusyNotification`) stay as they are, without a bubble |

Tests that pin the old drawing change with it: on iOS `AirEntryTextCellSnapshotTest`,
`AirSystemLineCellSnapshotTest`, `ChatMovableDateCellSnapshotTest`, `ChatPreviewSnapshotTest`, the snapshot
tests of the file and call cells and the two of the menu (`ChatContextMenuLayoutTest`,
`ChatContextMenuSnapshotTest`); on Android `AirEntryMetaLayoutTest`, `AirTranscriptCompactTest` and
`BubbleTextSetOnceTest`; on the desktop `airentrylayout_test` and `airentrynotes_test`. Each client shows its
screens in both themes, left to right and right to left, at the default and the largest text.

### The conversation on the phone

Decided while building it in the iOS client (11.11.2026); Android and desktop follow the same rules.

- **Bubbles, not a transcript** (owner, 01.12.2026): how a message is drawn, its text, its meta and marks, its
  quote, its reactions, the days and the service lines, is the section above, the same for every client.
  Before that the log was a transcript: no bubbles, every entry at the 16 margin, the meta at the far edge, the
  author over a run, "You" in `tone-5`; and until 28.11.2026 the time stood in a 38 pt column at the start of
  every entry, which the owner found took too much of the row.
- **Marks:** amber clock in transit, faint clock while leaving, a check when sent, two checks when
  delivered, two in teal (`mark-seen`) when seen, red when the network refused it. Notes for yourself carry none.
- **Header:** the name opens the dossier; since the kit's header (redesign v2, 18.12.2026 on iOS, W1 on
  Android) no chevron follows it, the call and "⋯" (More) sit beside it, and "⋯" holds Search and the video
  call, made as it opens so each says what its button would (dimmed while it is disabled). While
  the person is offline a call says why it will not get through and offers to wait (see Files, voice
  and calls). Attachments moved into the dossier. The person's presence is said in one place, the
  line under the name in the title (task 19A, 03.12.2026): "online", "typing", "offline for 25
  minutes", "online in «Family»", "waiting for a reply to the request", or the state of our own node
  while it is not online. Online is one word: no time they came online, no link mark and no ", direct
  link" or ", via a relay"; how the link goes is the dossier's (Link). No band under the bar.
- **No day strip** (task 19A): no strip of the last 24 hours and no "usually" anywhere, and no device
  keeps the hours it saw a contact online any more. The hours an earlier version kept go from its
  store at its next write; the rest of the store stays. Tox shows the connection to every contact
  and group member anyway. Settings > Privacy > Who sees that I'm online asks the other Khandaq
  apps not to show it, and says under it what it cannot hide
  (docs/DESIGN-online-badge.md §5, §6). Its choices are Everyone, My contacts and Nobody, and it is
  mutual: those we do not show it to are not shown to us either. Of somebody who asked not to be shown
  the dot goes, and "online" or a time of theirs becomes "last seen recently", "within a week",
  "within a month" or "a long time ago" (PRS-02, Android and iOS since 22.12.2026; to the byte in
  section 12 there).
- **In transit tray,** between the log and the field on the `transit-tray` ground, no stripe: our
  messages that wait for a person who is offline. Since 16.12.2026 it counts them as the row and the
  pill do (above, In transit), and each message is one entry: a text as its words; a photo or a video
  as its picture (`size-tile-phone`) before its caption, or before its name and size when it has
  none; an album as "Album: 3 photos" with its caption on a second line; any other file as its name
  and size. The rows a message is kept in all leave the log while it waits there. Folded it reads
  "2 in transit"; unfolded the heading says "In transit: 2 messages" and it adds the line about the
  wake signal and the entries (at most 28% of the screen, then it scrolls); while the keyboard is up
  the wake line steps aside, the hint under the field says the same. On Android since the redesign v2
  (the kit's queue) the tray stands 12 from the edges at radius 16, and its heading is one 48 toggle in
  the colour of transit: the clock, the count, the reason after it (folded the one sentence, open with
  the wake line; under the count from 130 % text) and a chevron up to open, down to fold. An entry has
  its time in transit, its text 15 in `ink` on up to two lines and a pencil at its end when it can be
  edited, which opens the edit at once; no clock of its own, the heading says it. From 130 % text
  an entry puts its time and pencil on a line above its text, which takes the whole width, a hairline
  between entries. On iOS since 18.12.2026 the same tray at the corners of a card (16) with the clock,
  the heading and the reason on one line in the colour of transit and the chevron at its end, folded and
  open (at the accessibility sizes the reason scrolls under the entries); an entry with its time in
  transit, no clock of its own and the pencil (44) at its end when it can be edited, which edits it as
  the sheet's Edit does; an edit of a message that still waits shows its plate "In transit" with Cancel
  sending under it (the bar over the field, above). An entry can be edited (texts
  with a msgV3 hash, not replies) or cancelled while it waits. Cancel takes the whole message, never
  a part of it, because it went as one: every file of an album or of a picture, and its caption. The
  files stay in the log as "Not sent" with "Send again", as a cancelled file does; the caption is
  withdrawn, as a cancelled text is. When the person comes online the entries leave for the log one
  by one, 90 ms apart, their marks turn to a check and then two, and the tray folds; a day head
  appears if the day changed. Reduced motion: one fade. The cases:
  - a photo with "Dunes at noon", then an album of three with "Three from the walk": "In transit:
    2 messages", the picture beside "Dunes at noon", and "Album: 3 photos" over "Three from the
    walk"; the row of the person and the pill say 2 as well;
  - a photo without a caption: its picture beside "IMG_0412.jpg, 2.3 MB"; an album without one:
    "Album: 3 photos" alone; an album of photos and videos: "Album: 3 photos, 2 videos";
  - words 6 s after a photo, not sent as its caption: two entries, the picture and the words;
  - a caption whose picture has left already: an entry of its words, as a text;
  - a forwarded file with its line "Forwarded from": one entry, the file;
  - Cancel on an album of two with its caption, beside the two messages above: both files say "Not
    sent" in the log as one album, its caption is gone, the tray says "In transit: 2 messages" again,
    and only the other two messages reach the person.
- **Refused messages** stand above the tray with the red mark and "Not sent. Retry". Retry sends the
  same text through the same path as the field; a tap also offers Edit and Cancel. objcTox keeps no
  row for them, so each client keeps them itself, per chat with their text and time, until Retry
  sends them or the person cancels them: they come back after a restart, and removing or blocking
  the contact drops them. iOS keeps them in the sealed part of `air-local.json` (see Block). Since the
  redesign v2 (iOS 18.12.2026, the kit's refused bubble of the delivery mockup) each stands on the failure
  fill (`danger-soft`) in the shape of a bubble of ours, 12 from the sides, its words in `ink`, its time in
  `ink-2`, the red mark and Retry in `danger` under the words.
- **Composer:** since the redesign v2 (iOS 18.12.2026, as the kit's `.compose` and Android's above it)
  the paperclip outside the field at the start, the write field on `field-fill` with no frame and no ring
  while it has the focus and the emoji button inside at its end (the smile, the keyboard while the emoji
  panel is open; "Emoji" for VoiceOver), five lines at most, and the microphone or Send at the end; a field
  that edits starts where the paperclip stood. Since the compact composer (task 42, 22.12.2026) one line
  is a bar 48 high with no rule over it: 2, the row of 44 point targets, 2, the row 4 in from the sides.
  The field is at least `control` 36 high, 4 in from the top and the bottom of the row, at `composer` 20
  but never more than half its height, so one line is round at its ends; it grows with its lines and with
  the text size, and the buttons keep to its last line. The paperclip, the smile and the microphone are
  bare `icon-composer` 22 glyphs in `ink-2`, each in its 44 point target right against the field; Send,
  which replaces the microphone while there is text, and the locked recording's Send are `on-accent` on
  a round `control` 36 plate of `accent` in the same target. The hint
  under the row takes room only while it says something: its line (18) and 6 under it. Before task 42
  the bar was 86.5 high at rest: a rule over it, the row 10 in from the sides and the top, the field 44
  high, the glyphs 20, the microphone and Send on a round 44 plate of `accent`, 4 apart, and the empty
  hint kept its line (6, 18 and 8 under it).
  The emoji panel (C04, 22.12.2026, as the Android picker; docs/DESIGN-emoji.md 5.1) is the field's input
  view on `bg`: the emoji over the row of its tabs on `sunken` (52), the recents and the eight categories of
  the Android picker's set and the backspace at their end, each 44 high and sharing the row 10 in from the
  sides, as the system's emoji keyboard does; their glyphs are the kit's clock, hand, leaf, apple and tent,
  and the set's weight, box, heart and globe (the kit has no ball, lamp or flag), in `ink-2`, the
  tab of the page shown in `accent` on `selected` (the kit's `.mm-current`, at the iOS button radius 14).
  A tab or a swipe sideways goes to a page, which scrolls down: the emoji at the kit's 26 points in cells
  44 apart, as many across as the width takes (8 on a phone). It opens on the recents, or on the first
  category while there are none; the recents' page while there are none is the kit's empty state ("You
  have not used emoji yet.", All emoji) without its badge. No ABC: the smile of the field, the keyboard
  while the panel is open, brings the system's keyboard back. Before it, a framed field with the
  paperclip inside and the ink send button. Each button is a 44 pt target, pressed at 0.97. The hint
  under it cross-fades, and the log moves with the bar as it comes and goes, so the last message stays
  right over the composer. It says nothing of the person's presence, which the line under the name
  says (task 19A): only what our own node does to a message ("Waits in transit: the app is connecting.
  It will go on its own" or "Waits in transit:
  this computer has no network. It will go on its own", transit dot), and "The note stays only on
  this device" for yourself. Before task 19A it said "Goes right away: Amina is online" and "Waits
  in transit: Yusuf is offline". The byte
  counter appears in the last tenth of 1334 bytes, what one Tox message carries after the msgV3
  header; Send stops past it.
- **Dossier:** unfolds from the top under the bar in 440 ms while the conversation dims, the chevron
  turns; the same tap, a swipe up at its end, the dimmed area or the escape gesture close it.
  Sections: name and status with Rename; Link (direct or through a relay, drawn as a path), the one
  place of the link; Notifications with Mute notifications, the menu of the list and the bell (on the
  desktop since task 19C, CNT-14); Key verification, which points to the key below it; Key
  in groups of four with Copy key and QR code, the only place the key shows; Files; Clear history,
  which takes the messages and their files from this device only and keeps the contact (task 19C,
  CNT-12); then Block and Remove. All three ask first, the verb in the danger colour. Last day (the
  strip and "usually") went with task 19A. On Android since the redesign v2 (C08, W1) it is the kit's
  contact profile, a page over the whole conversation with its bar (the way back, "Contact profile",
  Rename as the pencil): the photo or initials, the name, their words, Online with the live dot; Open
  chat (which closes the page), Call, Video call and Files two by two; Link in words on its card (the
  path picture went; the kind of link stays in those words); Notifications, Auto-delete and Wallpaper
  as rows of a card; Key with its check, Copy and Verify, and the key's QR code; Clear history, Block
  and Remove as rows in the danger colour. It slides in from the end, and appears with reduced motion.
  It stands in the window's content, which already clears the bars and the keyboard, so it takes no
  insets of its own (W5: taken twice, they left a band over its bar).
- **Local only:** mute and the verification date stay on this device. Mute silences this device's
  alerts; the push relay still sends its wake signal, and from 0.2.64 a wake that carries a sealed
  preview shows it, since the notification extension cannot read the mute (docs/PUSH_PREVIEWS.md).
  Block is local as well, below.
- **For yourself** is pinned first at the top of the list with the bookmark tile (iOS and Android,
  wave 1, 30.11.2026) until the person picks Unpin in its row menu; then it is last again, under its
  heading, and Pin in the same menu brings it back up. No marks, no tray, no dossier, the hint says
  the note stays on this device, and the header keeps search and files.
- **At the accessibility text sizes** (stage 5) a bubble takes the whole width between its margins and
  the name in a group goes whole to the next lines (see Bubbles); a row of the tray puts its time on a
  line above its text. On iOS the presence line is the one under the name in the title
  (`ChatPrivateTitleView`), one line of at most 13 points under a name of at most 18, so both fit
  the 44 point bar (task 19A; the band under the bar that kept it, and folded away at these sizes,
  is gone). The tray's title and the words of the link picture
  in the dossier wrap instead of being cut. The log keeps room to read in: the tray folds away while
  the keyboard is up, and the refused messages and the tray take at most half of the room between
  the strips under the header and the field, their messages scrolling in that half. At AX5 a refused
  message and the band had left the log 45 points, and the open tray, or the keyboard with the tray,
  none. Open, the
  tray scrolls its explanation with the messages: at AX5 the six lines of it filled the screen and
  the title lost its end. The hint under
  the field shows all its words, and the length counter takes a line of its own under them, so a long
  name keeps the width of the line. The hint had kept only its reserved room (one line of three at
  AX5, two of three at AX3) in a conversation with a person: the hidden selection toolbar lies over
  the composer edge to edge and pressed it with the 44 points it hugs. The toolbar no longer hugs, and
  the hint's words hold their height above the default. Group chats put that toolbar above the field.
  The paperclip, the microphone and the arrow of the field grow to 28 points; they, the buttons of
  the header and its title show large with their names on a long press (see Typography). Left as the
  system draws them: a long name in the navigation bar cut at its end (a long press shows it whole),
  a word broken inside itself in a system action sheet, and the New contact form scrolling in the
  room above its bar with the keyboard up at AX5.

Deferred, with the screens they belong to:

| What | Why not now | Where |
| --- | --- | --- |
| "Copy ID" in the dossier | the 76-character ID of a contact is not stored, only its 64-character key | needs the ID kept on request |

### Android stage 2: the conversation

Built in the Android client on 11.11.2026 to the rules above, with the same string keys
(`air_delivery_*`, `air_presence_*`, `air_compose_hint_*`) in English, Russian, Arabic and Chinese. Only
what differs from iOS, or is particular to Android, is listed here.

- **Where it lives.** `MessageListActivity` keeps the old log and everything on it: replies, edits,
  reactions, forwarding, files, voice, location, calls, search. `AirChatPanel` adds the presence line
  under the name in the bar (`ml_presence_status`; the band under the bar until task 19A), the tray,
  the hint and counter under the field and the dossier; `AirTranscript` draws the entries of the log (as
  a transcript then, as bubbles since 01.12.2026); `AirConversationModel` and `AirContactMarks` are
  ports of the iOS model and marks, with the same unit cases.
- **Header** (stage 3): search and call are icons, as on iOS, and video is one too from 400 dp of
  width. Below that, at 360 dp, video stays in the overflow menu so that the name keeps ten
  characters ("Khandaq De..." at 360x640); the overflow keeps the log filters and "All messages". The
  name opens the dossier, and so does Information in the menu of a contact in the list.
- **Typing** is the word "typing" in the presence line. The three moving dots are gone: the brief
  bans endless animation.
- **Time:** an entry has no time column since 28.11.2026: its time ends it (see Bubbles). The
  rows of the In transit tray keep `size-time-column-phone` (38 dp), measured again
  for the system text size and the digits of the language so that "23:59" stays whole, at most twice
  as wide; at the accessibility text sizes on iOS a row of the tray puts its time on a line above its
  text, which then takes the whole width, so no word breaks inside a narrow column.
- **Digits** follow the app's language, as the counts of the list do: the time of an entry and the tray
  are written in the language's digits, whatever digits the strings keep (`AirConversationModel.localDigits`). The
  digits of a language are its current CLDR default numbering system, held as a fixed table, the same in the three
  clients (docs/APP-LANGUAGES.md, 2.5; coordinator 07.12.2026): Extended Arabic-Indic in Persian, Pashto and Punjabi
  in Shahmukhi, Arabic-Indic in Sindhi, 0 to 9 in Bengali, Urdu, Uyghur, Hindi and every other language; Arabic,
  against CLDR, keeps Arabic-Indic, which the apps show already.
- **Mute switch** is `kq-switch`. On the phones (redesign v2) it is the kit's: a knob in `surface` on an
  `ink-2` track, `accent` when on, in every theme and side. The rules `ink-2` on `surface` and `accent` on
  `surface` (4.5:1) hold the knob on both tracks and both tracks on the grounds of a row; over the 18
  authored palettes and a person's colours of the vectors the least is 6.74:1 off and 5.32:1 on (17.12.2026).
  The desktop keeps a white knob in both states on a `line-strong` track, `switch-on` when on: there a knob in
  the surface colour vanished on the dark theme, which on `ink-2` it does not (9.33:1).
- **Verification date** is kept by `AirContactMarks` in the encrypted globals table of the profile,
  one JSON value under a hash of the contact's key; nothing goes over the wire. Mute is the existing
  `FriendList.notification_silent`, so no schema changes. Since task 19A (MSG-22) no hours online are
  kept: the hours that older versions marked for the day strip are dropped when the value is next
  written.
- **In transit tray.** An entry is a message of ours to a person who is offline that has not been
  delivered, one entry a message as on iOS (above, 16.12.2026): a text, a photo or a video with its
  caption, an album, a file. A text that never left the phone is rewritten in place when edited, so
  the person gets the edited text as a new message; a text that left once and came back to the queue
  is corrected with the edit packet. Cancel deletes a text, and sends the delete packet when the text
  had left once; on a file, a picture or an album it calls off every file, which stays in the log as
  "Not sent", and deletes the caption as it deletes a text. A file the person has taken already, or
  one called off, stays as it is; nothing of the message is taken once its caption has reached the
  person (AirChatPanel.trayCancelOf). While the person is online the same messages stand in the log
  with their marks.
- **Refused messages** keep their place in the log with the red mark and "Not sent. Retry" inside
  the bubble, instead of a block above the tray: on Android a refused text is a stored history row (the
  delivery watchdog gave up on it), it may have reached the person already, and Retry resends it
  through the same path as the field. Since 20.12.2026 (C03 delivery) its bubble is the refused one of
  "Colours" above, a quote and a forwarded line in it too, the words unchanged (`AirBubbleFill.REFUSED`,
  `AirTranscript.fillOf`, `isLargeEmoji(Message, ParsedMessage)`, `directRunKey`; `RefusedBubbleTest`).
  A group has no refused text.
- **Composer:** the field and the plates beside it are `size-field` (40 dp) tall; each button is a
  `size-target-android` (48 dp) touch target around its plate. The send button is the ink plate and
  replaces the microphone while there is text. The voice bar no longer blinks.
  Redesign v2 (17.12.2026), as the kit's composer (`components.composer`): no rule over it; the paperclip,
  the write field on `field-fill` with the emoji button inside at its end (the smile, the keyboard while
  the emoji panel is open), no ring while it has the focus (W1; the action colour ringed it before), and
  the microphone or Send (the kit's paper plane on Android, send-horizontal, mirrored right to left; the
  locked recording's Send too). Every button is its 48 dp target and presses round, its glyph the kit's
  22 (`icon-composer`, AirChatPanel.styleComposer).
  Since the compact composer (task 42, 22.12.2026), as on iOS, one line is a bar 48 high, the row itself,
  4 in from the sides. The field is at least `control` 36 high, drawn 6 in from the top and the bottom of
  its 48 dp row, at `composer` 20 but never more than half its height, so one line is round at its ends;
  it grows with its lines and with the text size, and the buttons keep to its last line. The paperclip,
  the smile and the microphone are bare glyphs in `ink-2`, each in its target right against the field;
  Send, the microphone while it records and the locked recording's Send are `on-accent` on a round
  `control` 36 plate of `accent` in the same target. The hint row under the bar is there only while it
  says something, 24 high with 4 of them under its words; the log keeps its last message right over the
  bar as the row comes and goes. Before task 42 the bar was 60 high at rest: the row 10 in from the
  sides and the top and 2 over the hint, the field 48 high, the microphone and Send on the round 48
  plate of `accent` (`air_bg_accent_round`), 4 apart, and the hint row at least 28 when it showed.
  The recording bar (redesign v2, C04, the kit's record; Android first) is two rows. Over the composer,
  outside it, Cancel with its chevrons at the start edge (mirrored right to left) and, while the microphone
  is held, "Lock" with the chevron up and the lock at the end edge (what the slide up does); the log above
  gives up the height, so the input row and the microphone under the finger do not move. In the composer,
  at the height of the input row: the timer in `accent`, the live wave (bars 2 wide and 2 apart in
  `accent`, each as tall as the level the recorder read on the timer's tick, linear in decibels from -50
  dBFS, the newest at the end edge; it stands still while paused and is no accessibility node; the still
  dot where fewer than 8 bars fit), the pause once locked, and the round microphone.
  The attach sheet (C04, the kit's attachments) is on `surface` with the phone's sheet radius (24): the grip,
  "Attachments" with the close (x, "Cancel") at the end of its title, a group's file limit, the recent media
  where the phone already lets the app read them (nothing asks for the photos as the sheet opens: Gallery's
  own picker needs no permission) as the kit's row, three square cells across, one row in sight and the
  others under it, its corners rounded (14), then the options in their order, each a round 48 plate of
  `selected` with the kit's glyph in `accent` and its word under it. While photos are chosen, "Chosen: N of
  20" takes the title's place and "Send (N)" in `accent` stands before the close. On iOS the sheet has no recent
  media, on purpose (21.12.2026): the system's picker needs no permission, and the app never sees the photos the
  person did not pick; a row of recent ones would need the whole library read.
  The emoji panel (C04, W1) is the kit's: the emoji above, 8 across on a phone (the column by the width,
  air_emoji_grid.xml), the categories at the bottom with the backspace at their end, on `bg`, the
  categories in `ink-2` and the open one in `accent`; the emoji, their categories and the rules' filters
  are as before.
- **Dossier:** closes by the header, the dimmed area, Back or Esc, and by a swipe up only when its
  content was already at the end as the finger went down, so reading to the end does not close it.
  The Android page of the redesign v2 closes by its way back, Open chat, Back or Esc.
  Files opens the log filtered to attachments; "All messages" in the overflow menu brings the whole
  log back. Block follows the contract below (stage 3).
  Dialogs keep their buttons in normal case. A dialog with a field (Rename, editing a tray entry)
  takes its keyboard down as it closes and is not closed by a tap outside, as an alert on iOS.
- **For yourself:** no presence line, no tray, no dossier and no marks; the hint says the note stays on
  this device.
- **Menu of a message** (wave 1, 30.11.2026; which items, in which order and words, and the line under it, for every
  kind of message on every client: docs/MESSAGE-MENU.md since 10.12.2026, which wins where this differs). A long
  press opens a menu beside the message, under it
  or above it where there is no room, as in Telegram: the seven quick reactions on top, then the
  items with their icons on a `raised` card of radius `sheet` with the `lift` shadow, Delete in
  `danger`. The items that apply, in this order: Reply, Edit (our own text), Pin or Unpin, Copy Text
  (a photo's caption too; Copy Photo for a photo without words whose bytes are here, MSG-06), Translate
  (when the phone can: its translate action, else a chosen app that
  acts on text), Forward (texts, to any chat chosen from the list of Air with a search), Delete (ours:
  for me or for everyone, as before), Report (theirs, in a group), Select (the selection bar the long
  press opened before). Under a line, on our own message to one person: "today at 15:32", "yesterday
  at", or a date, when it was read; "delivered at" when it was not; "sending" before that. The time of
  reading is when the first seen that covered the message reached us, kept next to the seen
  watermark; a message read before this version says it was seen, without a time. In with a scale
  from 0.96 and a fade in the `state` time on the `out` curve, out with a fade in the `tap` time; with
  reduced motion only the fade, at most 120 ms. While it is open the bubble has its selected fill (see
  Bubbles). A tap anywhere but on the reactions and the card closes it, the room beside the card under
  the wider reactions too (inbox #135). On iOS the button at the end of the reactions opens every emoji the
  rules offer: the list takes the place of the reactions and the card, under the message, over the same dim, and a
  pick is the reaction and closes it all (B2, 12.12.2026; since 22.12.2026 the emoji panel with its tabs, without
  the backspace, five and a half rows over them, and a pick there adds nothing to the recents); Android the same since MSG-07 (12.12.2026: its picker's
  panel, without the backspace, AirReactionList); the desktop the same since MSG-07 (12.12.2026: a chevron on a
  sunken round, the list eight across and five and a half rows high, the arrows moving in it). The press gives the
  system's own haptic. Message Info
  stays for a debug build with trace logging; the selection of a group offers no Export, each file
  has its own on its row.
  On Android since the redesign v2 (C03 menu, 17.12.2026) the card is the kit's box: radius `sheet-phone` 24,
  its rows filling it with a hairline between each two, each 54 at least (`menu-row`, the kit's `.row`), 14 in
  from the sides and 10 over and under, the icon in `accent` 12 before the words (Delete all in `danger`); the
  line of delivery and of auto-delete stand 14 in too. The terms of a chat's auto-delete are the kit's sheet from
  below (W2): its title, the terms as choice rows (48, `settings-row`, 10 by 14, the check and `accent` on the
  one held) with a hairline between each two, scrolling when long, the notes under them and Cancel; Other
  period opens the longer list the same way. On iOS since 18.12.2026 (the kit's iOS `.box`) the card stands
  on the paper (`surface`) at `card-phone` 16, its rows 54, the icon (20) in `accent` before the words in `ink`,
  Delete both in `danger`, a hairline of `line` between each two rows and over the line of delivery; the full
  list of reactions takes the same card. The card is 250 wide, wider where its longest words need it, and stays 12
  from the sides of the screen, where words longer still take a second line in their row. On Android it is as wide as
  the room, 16 from its sides, up to 400, the most the full list of reactions takes as well; past that (a phone on its
  side, a tablet) it stands at the side of its message (since 21.12.2026: it ran from side to side there).
  In a room too short for all of its rows (the keyboard up, a small phone) it is lower and they scroll in it.
  iOS keeps to both since 21.12.2026: its rows were laid out twice as wide and as high as the card, so right to left
  they stood past it, Save to Saved Messages ran over its edge in most of the other languages, and the last rows
  hung under a low card, where a tap closed the menu. Android keeps to the room since 21.12.2026: its rows ran out of
  the card, so on a small phone, on a phone on its side and with large text the last of them (Delete, Select, the
  line of delivery) had no height left and no way to them. The reactions stay whole over the card, the full list of
  reactions is lower in such a room as well, and a phone turned with the menu open has it placed again by its message.
  Select (no mockup; iOS since 19.12.2026, ios-C03 and C06-group): in a chat with a person and in a group the bar of
  the messages picked takes the place of the field and its look (`surface`, no rule over it since task 42; a hairline
  of `line` before it): Forward,
  Copy and Delete with the glyphs of the menu, Forward and Copy in `ink` and Delete in `danger`, and between them the
  count of the picked in the words of the list's Select (`label` 600, `ink`), which a blank twin of Copy before Delete
  keeps in the middle; a picked bubble has its selected fill and its row the check at the start edge on `switch-on`,
  as a row of the list has it (the system's white mark, which `ink` lost in the dark theme). The buttons wait for a
  message, and taking back the last one picked ends Select, as in the list (CNT-07) and on Android. A person's bar
  has Copy since 21.12.2026: it copies the words of the messages picked, each on lines of its own, the oldest first
  whatever order they were picked in, as on Android, and a group's does too (it took them as they were picked): a
  photo and an album give their caption, a file without one what it is, a call nothing. The list's Select (ios-C02)
  keeps the navigation bar with Cancel, the count and Delete, Delete in `danger` 600 (the bar's other words stay in
  `accent`). Over the log a group's title gives way to the way back and Cancel, as a person's gives way to Delete all
  and Cancel.
  On Android since 20.12.2026 (C03 Select) the bar is the same in both chats, so Copy, which the action mode at
  the top had, stays in a person's chat too, on the composer's
  ground with no rule over it, as the kit draws the composer there (chat_select_bar, AirSelectBar). Each button is a
  48 target that says its word to TalkBack; the count is said politely as it changes and wraps rather than being cut
  (at 360 with the font at 1.3 every language stands whole, on two lines at most); the bar turns over with the
  reading direction. The action mode over the log keeps what acts on one message (Reply, Edit, Export, Report),
  with no count of its own; Back ends it first, and the field comes back with its words and the plate of a reply or
  an edit as they were, the keyboard down. Reply or Edit chosen there, or a swipe to reply, ends Select and shows
  the plate with the field. Over an open search the bar stands over its steps, which come back when Select ends.
  Select has no pill of reactions: a reaction goes through the menu of a message, or React in the action mode's.
  It still opens beside the message (under it where there is room, the log never scrolled for it), and the
  items and their order are docs/MESSAGE-MENU.md's; the dim starts under the header of the conversation,
  which stays as it is (W1), and a tap there closes the menu as a tap on the dim does.
  Forward's choice of chats (AirForwardPicker, the sheet Share and the choice of a chat use too) searches in the
  kit's search field (AirQueryField: `field-fill` at `query-android` 25, the search glyph, the X that clears it)
  and its rows are the kit's, 10 over and under with a tile of 40 (`tile-header`), a hairline between each two
  (AirRowHairline); what it lists, marks and sends is as before.
- **Pinned messages** (wave 1; several in a chat since inbox #110, 04.12.2026). On this device only, as before:
  nobody else learns of a pin.
  - Pin adds the message to the pins of its chat, after the others. The menu of a pinned message offers Unpin in
    place of Pin, which takes only that pin away. A chat keeps up to 100 pins: the 101st takes the place of the
    pin made earliest.
  - The pins are counted in the order they were made: 1 is the earliest, M the latest.
  - The plate over the log shows one pin. It shows the latest when the chat opens and the new one right after Pin.
    Its title is "Pinned Message" when the chat has one pin and "Pinned Message N of M" when it has several, the
    numbers in the digits of the app's language (CNT-10); the words under it are the start of that message, as
    before; of a photo, a video or an album with a caption, the start of its caption, as the bubble shows it
    (14.12.2026, inbox #153: the plate named the file of the photo). On Android since the redesign v2 and on iOS since 18.12.2026 the plate is
    the kit's pinned line, 48 high and 12 in: the pin glyph and the title (at 500) in `accent`, the words after the
    title on the same line in `ink-2`, the cross kept at its end; at the large text sizes the words stand under the
    title, as the kit's line wraps.
  - A tap on the plate brings its message to the middle of the log and makes it glow, as before, and the plate
    moves on to the pin before it (N - 1); after the earliest it shows the latest again. A message the log has not
    loaded says so, as before, and the plate still moves on.
  - The cross unpins the message the plate shows; the plate then shows the pin before it (the latest, when it was
    the earliest), and goes with the last pin.
  - Unpin in the menu of a message takes its pin away; the plate keeps the pin it showed, or shows the latest when
    the one it showed was unpinned.
  - A message that is deleted, here or by its author, takes its pin with it, and the count follows.
  - On Android a message the database does not read is not taken for deleted (level H1 of docs/KEEP-HISTORY.md,
    02.01.2027): its pin stays, and the plate and its count leave it out until it reads; before, such a read took
    its pin away.
  - Storage: each client keeps the list of a chat's pins in its local store, in the order they were made. An
    earlier version of the app reads one pin, so each client also keeps the latest pin where it kept the one pin
    before (Android: the `long` under the chat key in SharedPreferences `message_pins`; iOS: UserDefaults
    `khandaq_pinned_msg_<chat id>`; desktop: the `pins` entry of the local store), and removes it there when no pin
    is left. A pin found there that the list does not hold (made by an earlier version after a downgrade) joins
    the list as the latest.
  - The words of the title with a count: "Pinned Message %1$d of %2$d", "Закреплённое сообщение %1$d из %2$d",
    "رسالة مثبتة %1$d من %2$d", "置顶消息 %1$d/%2$d".
  - The cases every client's model passes, as unit tests: (1) none, Pin A: [A], plate A, the title of one pin.
    (2) [A], Pin B: [A, B], plate B, 2 of 2. (3) [A, B], a tap goes to B and shows A (1 of 2), a tap goes to A and
    shows B (2 of 2). (4) [A, B, C] showing C, the cross: [A, B] showing B. (5) [A, B, C] showing A, the cross:
    [B, C] showing C. (6) [A, B, C] showing B, Unpin C in the menu: [A, B] showing B. (7) [A, B, C] showing B,
    Unpin B in the menu: [A, C] showing C. (8) [A, B, C], C deleted: [A, B] showing B. (9) Pin A twice: [A].
    (10) 100 pins and one more: the earliest goes. (11) the old slot holds A, no list: [A]. (12) [A, B] and C in
    the old slot: [A, B, C], C in the slot. (13) after every change the old slot holds the latest pin, or nothing.
    (14) the last pin unpinned: no plate, the old slot empty.

Deferred on Android:

| What | Why not now | Where |
| --- | --- | --- |
| Files, voice and location as transcript entries | the old rows stay until their screens are redone; calls became entries in stage 3, files, voice messages and photos in 3b; a location is a message with its map over the coordinates, as in the text cell of iOS | done |
| The emoji panel of the old conference screen and of the media preview in the design's grounds | library views with their own colours; the conversation's panel moved in stage 3, the old conference screen's in stage 5 (`AirUi.emojiPanelColors`); the media preview stays the black media screen it is on iOS, with its panel dark on it | done |

### New contact and requests on the phone

Decided while building them in the iOS client (11.11.2026); Android and desktop follow the same rules.

- **The ID field** takes an ID in any usual shape: spaces, line breaks, invisible characters, a
  "tox:" prefix, lower case, a sentence around it. It shows the ID in groups of four, and Paste or
  Clear sits under it. Its hint, while it is empty, is a sentence of the interface: the body face with
  its faces for Arabic script, in the direction of the interface and at its start edge; only the ID
  typed or pasted in is mono and runs left to right. A key field (Join a group) does the same. In
  mono, which has no Arabic, a Sindhi, Urdu or Arabic hint fell back letter by letter into
  monospaced cells, its letters not joined (the 0.2.104 smoke, 09.12.2026). On Android since the
  redesign v2 (the kit's newContact) Paste or Clear stands at the end of the field's name, which takes
  the heading face; the fields are the kit's fields of a page (surface, the form radius, the accent edge
  with the focus), the verdict has the check or the alert before it in its colour, and Scan QR and QR
  from a photo stand side by side, each with its glyph. Send request is the kit's filled action with
  its glyph, and My QR code at the end of the bar (the kit's qr-code glyph) opens our own code full
  screen as My profile does; the sent state's bar has no such action.
  Scan QR on Android is the kit's scanQR (redesign v2): the bar with the way back (read as Close
  scanner) and "Scan QR", the camera in a square window of at most 320dp with rounded corners and the
  kit's four focus corners in the fixed white over it, the hint under it. It answers with every code
  of the first picture it reads codes in, which New contact reads as docs/LINKS.md section 7 says
  (parity CNT-03); the kit's card of the ID read and its Next are not taken, as the codes go
  straight back to New contact, where the verdict is.
- **The ruler** under the field has the three parts of an ID, key 64, antispam 8 and check 4, in the
  proportions 64 : 16 : 12, each with its count; they stand left to right in every language, like the
  ID itself, and one under the other at the accessibility text sizes. The proportions give way to a
  name that needs more room, as an fr column of the web never gets narrower than its content: on a
  375 or 320 point phone "проверка" and the Arabic antispam stay whole (iOS since stage 5). The check
  is computed (XOR of the even and of the odd bytes of key and antispam): the old field recomputed it
  and so hid typos.
  When it fails the check part turns red and shakes once; with reduced motion it only turns red.
- **Verdicts** in this order: empty; characters left; check failed; a key toxcore refuses (the check
  holds but the last byte of the key is 0x80 or more, which no key pair gives and `public_key_valid`
  refuses: "The ID is not valid: it has a typo or was not copied whole.", Send off); your own ID (with
  any antispam); already a contact (Open chat); they asked you already (Open Requests); blocked (sending
  the request lifts the block); good. toxcore answers a request to a failed check and to a refused key
  alike, with `TOX_ERR_FRIEND_ADD_BAD_CHECKSUM`: what a refused request says of it is those same words,
  never a checksum that New contact had found good (12.12.2026).
- **Send request** sits on a bar above the keyboard with one line that says why it is off; the field
  being typed in scrolls clear of the bar. The message may stay empty: the greeting in the field is
  sent then. After sending, "Request on its way" stands under an amber clock (the kit's requestSent,
  the transit pair), over the card of the ID it went to, with Done at the foot; it turns to "Request
  accepted" when they come online, the clock to their tile with the dot of someone online. How the
  link goes, direct or through a relay, is in their profile, not here (redesign v2, both phones; the
  path with running dashes stood here before). Until then a request they have accepted still reads as
  waiting for an answer: objcTox does not tell it from one not answered yet.
- **Command line (E3):** 12 to 76 hex characters with at least one digit, spaces and a "tox:" prefix
  aside, read as the start of an ID. A "New contact with this ID" row above the matches says how many
  characters are missing or what is wrong and opens New contact with them. Its note, short and in lower
  case, follows the verdicts: "N characters missing", "the check does not match", "the ID is not valid"
  (a key toxcore refuses: its check holds, so it is never said to fail; 13.12.2026), "this is your ID",
  "already in contacts", "the ID is fine".
- **Requests and invitations (E12)** are cards above the sections until they are answered. A request
  shows the time, the message, the start of the key and that the name comes once it is accepted. An
  invitation names the group and the contact who invites. toxcore hands an invitation over once, so
  the client keeps it until Join or Decline (iOS: in the sealed part of `air-local.json`, see Block)
  and drops it when that contact is removed. Join goes through the inviter: while they are offline
  the card says joining waits for them. An invitation from someone who is not a contact still asks
  at once.
- **Decline asks nothing.** The card leaves and a toast offers Undo for five seconds (ten with
  VoiceOver). The request or invitation is removed only when the toast goes without Undo, also when
  another toast takes its place; if the app is closed in those seconds, the card is back next time.
  A focus that stood in the card, a screen reader's or a keyboard's, goes to the row that takes its
  place in the list, and the toast comes after it; Undo taken with a screen reader's focus gives it to
  the card that comes back (Android since 23.12.2026, accessibility A-61; iOS since 23.12.2026 for
  VoiceOver's focus, accessibility I-64).
- **Accept says so.** The card leaves and "Request accepted" comes as a toast, unless the card said
  why as it went (a member of a group already a contact). A focus that stood in the card, a screen
  reader's or a keyboard's, goes to the row that takes its place in the list, and the toast is said
  after it (Android since 23.12.2026, accessibility A-19; iOS since 23.12.2026 for VoiceOver's focus,
  accessibility I-56).

### Groups on the phone

Decided while building them in the iOS client (11.11.2026); Android and desktop follow the same rules.
The protocol is NGC as it is: the client asks toxcore before acting, these rules only decide what it
shows.

- **The header** names the group and says under it who is here (inbox #105, 01.12.2026; the whole rule
  and its reasons: `docs/MEMBERS.md`, the cases: `tools/members/member_vectors.json`). A group has no
  server, so how many ever joined nobody knows and every device remembers its own: one public group
  read 128, 194 and 225 on three devices. So an invite-only group says how many are in it and how many
  are online: "128 members, 37 online", "9 members, only you online", "9 members, not connected to
  the group" (no "now" since task 19A), as the second line under the name; its members are you, those
  toxcore lists and those this device saw within 30 days. A public group, or one whose privacy is not
  known yet, says "52 online", "only you online" or "not connected to the group" and no total. Online counts the others. With none of them online the header
  says "only you", not "nobody": your own row in the member list says you are online (tester 26.11).
  Beside the name (the kit's group header, 18.12.2026): the live video and "⋯" (More) with Search and, on iOS,
  the live audio (checked while it is on); no chevron, a tap on the name opens the dossier. Android puts Search
  in the header from 380 dp (W4); iOS keeps it in "⋯" at every width, so the name and the counts stand whole
  on phones of 402 and 375 points.
- **No strip of who gets it now** (owner, 03.12.2026, task 17): no tiles of the members online under
  that line, on any client. The line counts them, and the dossier says who gets a message now.
- **The hint under the field** says only what keeps a message from going now (task 19A, 03.12.2026):
  "No connection to the group: you can send once it connects", "Only you are in the group so far",
  "Nobody else is online: you can send once someone comes online", or our own node connecting or
  without a network; Send waits for the first three. While someone gets a message it says nothing:
  who gets it now ("Online now: 4 of 8, not counting you. The others get messages when they come
  online.") is the note over the members in the group dossier. Before task 19A it also said "4 of 8
  get it now, the rest when they come online", "All 4 get it now" and "The other member is online
  and gets it now". A public group never says "Only you are in the group so far": this device may
  not have seen anybody yet.
- **The field counts down** the last tenth of 1372 bytes (TOX_GROUP_MAX_MESSAGE_LENGTH, a quoted reply
  included) and Send waits over the limit: toxcore refuses a longer group message instead of cutting
  it.
- **Who may write:** never an observer; nobody but the moderators and the founder, or the founder
  alone, when the voice state says so. In place of the field a bar says it ("Read only. You are an
  observer: a moderator can give you the right to write.") with "Write to a moderator" (or "the
  founder"): a private message to the one moderator, or a choice of them, online first; "the founder"
  writes to the founder alone. Nobody learns it on Send any more.
- **An observer has no "Write to a moderator"** (12.11.2026): toxcore refuses an observer's private
  messages too (`gc_send_private_message` returns -5 while your own role is observer), so the button
  opened a conversation where every Send failed. In its place the bar says "An observer cannot write
  here, not even privately: ask a moderator outside the group." A moderator can still write to an
  observer, and the observer reads it: in those private messages the field is off, the same line is
  under it, and Send tries nothing. A member under "only moderators" or "only the founder" keeps the
  button, since toxcore checks only your role for a private message, not the voice state. The words
  are the desktop's (`GroupChatForm`, the text `GroupObserverNoPrivate`), so the clients say one thing.
  The bar takes at most 40% of the conversation under the header and past that its text scrolls
  inside it, the scroll indicator flashing once: at AX5 the two lines of an observer had left the log
  5 points in Russian; held to that share, the log keeps a third of the screen.
- **Authors** are named in full inside the first bubble of each run, in their tone, with the role of the
  founder and the moderators ("Amina Safina, moderator"); a relayed message whose signature does not
  check out reads "Author not confirmed" instead of a name, or the author it claims with a question mark and the
  member that relayed it (DESIGN-ngc-signed-history-sync.md section 13). A message the history brought without any
  signature over it (every message of a client that does not sign, the desktop) is drawn as any other message of its
  author, with their tile, which opens them; it still never notifies. The line "Relayed from history,
  sender not verified" under such a message and its dashed tile are gone (owner, 28.11.2026: they
  only annoyed people). A message that mentions you, by your key in this group or
  by your name from an older client, has the `selected` fill and tells VoiceOver "Mentions you".
- **Our message** has the transit mark while the group is not connected, one check once it left, two
  once a member's device confirmed it. A private message to one member keeps one check: toxcore gives
  it no ID, and no client confirms one. The desktop (30.11.2026) showed no mark on a text that left
  and one check in the list; now it counts the receipt (packet 0x04) of each member once, by the key
  toxcore gives the peer it came from, and keeps who confirmed in `air-local.json` for the 1000 texts
  confirmed last, so the two checks stay after a restart. A text of before, with no such record,
  shows one check; files keep their marks.
- **The dossier** is a screen pushed from the title, not the folding panel of a person: the members
  with their search and the screens they open need the height. In order: name and counts; Your role
  in one or two sentences; the members by role, online first, then the most recently seen, each with
  role and presence (on Android since the redesign v2 the kit's row: the presence under the name, the
  role at the row's end, since W4 the kit's chevron on a member who opens something, since 21.12.2026 the
  online dot on the tile and no longer before the word; on iOS the dot was on the tile already, since 21.12.2026
  drawn as the chat list's and never on your own), with a search from 20 members (those this device has not seen for 30 days stand at
  the end under "Not seen for a long time" and are in no total; in a public group the list is headed
  "Members this device has seen: 153"); the group key in groups of four with Copy, Invite,
  QR and who can join; Notifications; History (files, service messages, clearing it from this
  device); the group settings (topic, password, member limit, who may write); Leave the group with its
  consequence. On Android since W4 the members stand on a screen of their own, as the kit's Members: the
  dossier has the row Members with how many there are; Members has the counts under its title, Invite
  and Group settings in its bar, the search from 20 (the kit's field always is kit-only), the rows, and
  who they are and who gets a message now in a note under them.
  Since inbox #184 (21.12.2026) Attachments and the group settings stand above the members on the phones, as in
  Telegram and WhatsApp, so a group of many members keeps them within reach: one plate right under Your role holds
  Attachments (the files glyph), Group settings (the settings glyph, with its line) and Members (the users glyph,
  with how many there are), in that order, before the key; History keeps the service messages and clearing it. The
  rows a founder or a moderator alone sees keep their places and their order (on iOS the photo's, under the head),
  and nothing else moves. Android since 21.12.2026 (`AirGroupDossierActivity.build`, GroupDossierOrderTest); iOS
  since 21.12.2026 (`AirGroupDossierController.build`, AirGroupModelTests and the dossier's pictures); the desktop
  later, the phones first.
- **Your role** (GRP-05, 2 December 2026): a member of a group where only the moderators and the founder write, or
  only the founder, reads there the words of the bar in place of the field ("Read only. Here only the moderators and
  the founder write."), not that they write in the group. The founder, a moderator and an observer keep their
  sentences whoever writes.
- **Roles and removing:** the founder gives any role but founder; a moderator moves members between
  member and observer and removes them; members and observers change nothing. A member row opens:
  Write privately; Open the conversation or Add to contacts; Copy ID only for a member who is a
  contact; Mute in this group; then the role and removal actions allowed to you. A member's key is
  theirs in this group only (toxcore makes a key pair per group), so it never adds a contact: Add to
  contacts asks the member over the group and they accept it as a contact request, and the line
  holding a member's key offers that request instead of "12 characters missing"
  (`DESIGN-group-contacts-private-mentions.md`). Each is
  asked once, in one sentence that starts with the name, so no language has to decline it. A change
  of role is undone from the toast for five seconds and the row moves to its new place (a crossfade
  with reduced motion). Removing has no undo: the member needs a new invitation.
- **Invite** lists your contacts, those who can be invited first: an invitation goes over the
  connection with the contact, so one who is offline gets it once they are online; members read "already
  in the group". The choice goes by public key. On Android since the redesign v2 the list is the kit's
  invite (`.km-check`): the search field over it ("Find a contact"; the forward picker's search over the
  names, "No chat by that name" when it finds none), the rows on the page's plate with a hairline between
  them, each the tile of a row (`tile-row` 44) with the online dot and the contact's photo, the name at 500
  over its presence, and a member muted with the group glyph at the end; one tap still invites one contact.
  On iOS, where several are chosen at once, the tile has the online dot since 21.12.2026 too.
- **Write privately** opens the member's private messages drawn as the conversation with one person:
  the member's tile and name in the header, under it the role and whether they are online, at the
  start a note that only the two of you see these messages, then the bubbles and the field
  without paperclip or microphone (an NGC private message carries text only, within the same 1372
  bytes). It leaves only while the member is online in the group: the line under the field says so
  before anything is typed ("Hamza is offline: write when they are back") and Send waits. A failure
  stays under the field with the text kept; a private message that did not leave is never stored, so
  there is no transit mark.
- **A private message in the group feed** is there for its sender and its recipient only, in its
  place among the messages, a bubble of `private-soft` with a lock and the note in `private`:
  "Privately to Hamza: other members don't see this", or "Privately to you: ...". No history sync
  serves it and no reply quotes it into the group.
- **Group settings** are drawn as the screens of Settings: your name in this group and the topic, each
  with what it does; Who can join (the two choices, the password, the member limit); Who can write and
  whether only the founder and the moderators change the topic. The founder changes the last two;
  everyone else reads them with "The group's founder changes this.", and a topic they may not change
  reads who changes it. Each value opens a page of its own with the field, what it does and Save; a
  refusal or a failure takes the place of that line, a failure with Details. The calls to toxcore are
  the ones the old screen made. On Android since W4 in the kit's cards and order: the group's card (its
  tile, name and counts, which opens Members) with Invite; your name in the group and its name on one card,
  each a label over its value, what both do under it; Who can join and Who can write as the kit's selects
  (the chevron down), the password and the member limit, History for new members and the topic lock as
  switches, on one card with what each means under it; Notifications as a switch (on, or muted for good; a
  mute for a time shows until when, and the dossier keeps the times and the sounds); the timer of your own
  messages; Leave the group with what it means. Every change still lands as it is made, so the kit's Save
  at the foot is kit-only.
- **New group** is one sheet instead of two steps: the name (one line, up to 48 bytes, no
  autocorrection, not changeable later), who can join (By invitation only, chosen at first, or Open
  to anyone with the group key), each with its consequence, the contacts to invite (those online first,
  with the online dot on the tile; the others get the invitation once online), and Create
  group on a bar above the keyboard with the reason it waits. A password stays in the group settings.
- **Join a group** is the same kind of sheet, opened from Create or from the command line when it
  holds 64 hexadecimal characters: the key (typed, pasted or scanned from the dossier's QR code, with
  its count while it is short), the password if the founder set one, how joining works ("The group is
  found once one of its members is online. If a contact of yours is among them, Khandaq asks them to
  send you an invitation."), and Join with the reason it waits. A person's ID is told apart from a
  group key; the key of a group already on this device opens that group.
- **Khandaq Community explains itself** (task 32, 14.12.2026; docs/COMMUNITY-HINT.md): a card at the top of
  its chat, under the pinned message and over the log, in the tokens of the card of encryption (`sunken`,
  radius `card`, the title in `label` 600 `ink`, the words in `label` 400 `ink-2`, Got it an ink button at the
  end edge): what the group is, why the person is in it, where to mute or leave it (a tap on its name at the
  top; a click on a computer). Got it takes it away for good in the profile; the same words, without the
  button, are a section of its dossier under its name, there while the person is in the group.

### Files, voice and calls on the phone

Decided while building them in the iOS client (11.11.2026); Android and desktop follow the same rules.
Transfers stay Tox file transfers, and a voice note keeps the `.file.m4a` name the clients share.
**A voice note** is a file whose name, as it came, ends with `.file.m4a` in any case after at least one other
character, or with `.file.m4a`, `_`, 30 to 43 letters and digits and `.m4a` after at least one character (one rule on
every client, 14.12.2026; the letters are the Latin ones alone). Every voice note our clients sent was named so: iOS
and the desktop `voice_` and 8 hex digits, Android the key of the contact or the group's id, the time and a hash; the
second form is the name Android keeps one under when its own is taken already, and forwards it under. Nothing else is
one: `x.file.m4a.jpg` is a photo, `song.m4a` an audio file, `.file.m4a` alone a file (Android and iOS took any name
with `.file.m4a` inside it before). The desktop and iOS judge the name a file came with, never the one they keep it
under on the disk (`name (1).file.m4a`, `name.file (1).m4a`, `name.file 2.m4a`). The cases: `tools/video-messages`
(vectors `voiceNames`).

- **A file is a message of the log:** the author as for a text, then the file glyph, the
  name, the size and one line of state in words, and its meta at the end edge, level with the bottom of
  the file (see Bubbles). Theirs waits for Accept (with Decline) when automatic
  download is off; ours says what it waits for: "Waits for Yusuf to accept it", or "Goes when Yusuf is
  online" while he is offline. While it moves, a 6 pt bar and "1.2 MB left", with Pause and Resume; a
  stopped transfer says which way it went ("The download stopped" with Download again, "Not sent"
  with Send again); a finished one of ours takes the delivered mark.
  The redesign v2 draws it as the kit's file row (C05 files; iOS first): the glyph of its kind (a
  document, an archive, a sheet or any other file, by the type its name ends in) on a plate
  `file-glyph-width` 40 by `file-glyph-height` 44 with the radius `file-glyph` 12, in the bubble's plate
  and link colours; the name at 15/600, cut in its middle; under it the type in Latin capitals and the
  size, two words with a gap and no glyph between them. A file not here yet takes the width of its
  bubble, or of the picture it is under: the bar in the bubble's link colour on its plate, under it
  what is left or what went wrong (red, after the alert glyph) with Pause or Resume and Cancel as
  square glyph buttons of 44 at the end edge, 8 apart; under the rest, Accept and Show filled in the
  action colour, Decline, Cancel, Download again and Send again tinted on the bubble's plate, 44 high
  with the corners of an iOS button. VoiceOver hears the same entry and the same actions as before.
- **A file of Khandaq Community that is here already** (it comes whole, and the client holds it
  until asked) says Show, not Accept, which told of a file still to come (#106, 0.2.99). Nothing of
  it is decoded or shown before that tap, in the log or in a notification; a screen reader hears
  "The file waits for your tap" after the name and the size, and the size stays. After the tap a
  photo or a video shows at once. An album of such files offers Show all in its menu. A file that
  still has to come keeps Accept: Android holds none of them, it lets their bytes go and a tap
  fetches them, so there it is Accept.
- **Cancel on a file of ours that goes into a group**, or waits there for a member, stops it at
  once (#106, 0.2.99): nothing more of it goes, the chunks a member asks for again included, and a
  member who asks for it later, after a restart too, gets nothing. Nothing is sent to the group to
  say so: a member who has part of it gives it up as one that stopped coming. The entry says "Not
  sent". There is no Pause in a group. On the desktop the cells of an album have no buttons, so an
  album of ours that still goes stops from its menu, Cancel sending.
- **Send again on a file of ours that did not go into a group**, cancelled or failed, sends that
  same entry with the same id: it shows as going at once, a member who has a part of it completes
  that one, and a member who asks for it later gets it. A new entry with a new id left that member
  a part of the old file next to a whole new one.
- **Sizes** count in thousands, as the Files app does, in the language chosen in the app: whole bytes
  and KB, MB with one decimal, GB with two; an amount that rounds up to 1000 takes the next unit.
- **Photos and videos** show inline in a box that takes its size before the image loads, so the row
  sizes itself once; a caption sent with the photo stands under it in the same bubble. A picture the log draws stands
  in the grid of Photos and videos of the chat's gallery however it was sent, as a file with File too; Files holds only
  what the log draws as a file (inbox #176, 21.12.2026; docs/CHAT-GALLERY.md section 3).
- **A video plays in the app** (MED-04), in the viewer a tap or a click on it opens, at once and with its sound. The
  rules of its bar are one on every client (Android `MediaSeek`, iOS `MediaSeek`, the desktop `Air::VoiceSeek` and
  `Air::VideoPlayback`): the arrows and a screen reader move it 5 s; a bar let go leaves a paused video paused there,
  and one that played plays on from there; at its end it stands there, paused, and Play goes from the start (a place
  within 0.4 s of the end counts as the end); the time says where it is of its length, "0:42 / 3:15", and "--:--"
  while the length is not known. The phones show it in the player of their toolkit (AVPlayerViewController, Media3's
  PlayerView); the desktop has a player of its own (10.12.2026), with the FFmpeg and the OpenAL it has for circles
  and calls: the picture as large as fits on black, and on a `media-shade` plate at its bottom Play or Pause, the time
  (as wide as its widest, so the bar never moves), the bar (white on `media-control`, the voice note's knob, from the
  start edge), Mute and a
  volume bar of its own (the samples scaled, never the output's volume of calls), and More with Open in another app;
  Space, Left and Right, Up and Down (a tenth of the volume), M and Esc; the controls rest after 3 s of a video that
  plays untouched. One the viewer of an album is paged to stands as its first picture with the play mark until it is
  started, and the arrows page past it as past a photo; Page Up and Page Down page always. A video the build does not
  read (another codec, H.265 on Windows) still opens in the system's player. On Android the controls of the player
  stay while TalkBack is on, and longer than Media3's 5 s for someone who asked for more time ("What goes by itself
  waits for the time asked", above).
- **A voice note** is a player: a round Play button, Pause while it plays, as in Telegram (the screen
  reader says Listen and Pause), the wave, and the length in tabular figures (the time played while it
  plays). One not fetched yet shows its size and waits for Accept like any file. The wave is the same
  on every client: a note carries no samples of its sound, so it is a fixed pseudo-wave of 44 round
  bars, 2 apart, in the middle of its height; a wave too narrow for all of them at 1.5 wide shows as
  many as fit, the first ones. On the phones a note is at most 240 wide, as wide as a photo, however
  wide its bubble may be (inbox #134: a tablet's bubble of 520 stretched it).
- **Recording a voice note on the desktop** (0.2.60, users asked for it): the microphone follows the
  emoji in the row of the field. Since task 26 (07.12.2026) it is held, as on the phones and in Telegram: held, it
  records, and let go it sends; slid up it locks; a click switches it to the camera (video messages). Locked, or
  started by Enter, Space or a screen reader, the kq-progress bar takes the place of the
  field (the microphone glyph, "Recording a voice message", the time in tabular figures and the share
  of the longest note), the cross takes the place of the paperclip and cancels it (Esc too), and Send
  sends it (Enter too). Nothing blinks. A note under a second is not sent; at five minutes, which keeps
  it under the 4 MB iOS fetches by itself, the microphone closes and the note goes. It is written as
  the phones write theirs: AAC-LC at 64 kbit/s, one channel, `voice_<8 hex>.file.m4a`. To a person
  offline no note is started: the toast says that it goes only while both are online, as a file does.
- **A video message, a circle** (task 26, 06.12.2026): recorded with the voice note's button switched to the camera,
  an MP4 sent as a file whose id is the circle tag, shown round and played in the log; the contract is
  `docs/VIDEO-MESSAGES.md`, the reference and vectors `tools/video-messages/`. The desktop records them too, with x264
  and its own MP4 writer, its FFmpeg unchanged; its button is the phones' with a mouse (that document, section 7).
- **A group says its limit before a file is chosen:** the attach sheet reads "A group takes files up
  to 200 MB", the limit its refusal already used.
- **In transit:** a file of ours that waits for a person who is offline lies in the tray with the
  texts ("trip-photos.zip, 8.4 MB") and can be cancelled there; it leaves once the person is back, when
  objcTox sends it again. A photo or a video stands there as its picture with its caption, an album as
  one entry; Cancel calls off all of it (above, In transit tray).
- **Calls in the log** are messages too: the phone glyph and "Call, 4:12" in tabular figures,
  "Missed call" for theirs that nobody answered, "No answer" for ours.
- **Calling someone offline** no longer starts a call that cannot get through. Both call buttons stay
  on; a tap says "Yusuf is offline: the call will not get through", whether a wake signal (with no
  text) goes to the phone, and offers Wait and call. The wait is a screen of its own: the name,
  "Waiting for Yusuf to come online", what the app did, and Cancel; the call starts by itself once the
  person is online. Nothing on it moves. On Android since the redesign v2 (C07) it is the kit's
  `waiting`: the call screen's ground, top bar and person tile, the name and the words in the call's
  type, and Cancel one wide pill at the bottom where End stands on a call.
- **Access is asked before a call, never assumed.** Without the microphone a call does not start: an
  alert says so with Open Settings (it used to crash the app). An incoming call answered without the
  microphone is declined and explained the same way instead of going on in silence. Without the
  camera a video call offers to go with sound alone.
- **A voice note asks for the microphone on its first hold** (stage 5). Denied, a hold says why, with
  Open Settings, as a call does; it used to show its recording bar and send nothing. The answer to the
  first question comes after the finger has left the button, so a recording starts only while its
  hold is on and the next hold records: one started on the answer went on unseen until the next hold.
- **The call screens** are dark in both themes, on the flat lock ground (`lock-top`, one colour: the
  brief bans gradients, stage 5). At the top the person in the display size, the state ("Calling",
  "Incoming call", the timer in tabular figures, "Call ended", which VoiceOver also announces) and the
  link with its mark ("Direct link", "Via a relay", "No link right now"). At the bottom, in the thumb
  zone, 64 pt circles with their words under them, in equal columns so that four fit a 320 pt screen:
  Decline, Answer with video, Answer; on a call Microphone, Speaker, Camera, End. The switches read on
  or off to VoiceOver. An incoming call comes down from the top like a shade (a fade with reduced
  motion); once answered the whole screen gives way to the call.

### My profile, on every client

The page about yourself, titled You until task 20. The contract is
[docs/DESIGN-my-profile.md](../docs/DESIGN-my-profile.md) (agreed 03.12.2026): the order, the widths, the QR sizes and
the test that decodes the code the page draws. The owner's words: "You open it and half the page is a QR code."

- **"My profile" opens from the "you" block** of the Air screen (on Android since the redesign v2 from your photo
  in the top bar of Chats and from the profile card of Settings; on iOS from the profile card of Settings too, on the
  Settings tab's own stack, so that Back comes back to Settings). On iOS your tile flies to the head of the page and
  grows into your photo as it fades (transform and opacity only; with reduced motion the page fades in). Going back
  is the usual edge swipe.
- **Who you are first:** your photo at `avatar-large` with the dot of your node, the name in `display`, and a pill
  with the state of your node in short words: Online, Connecting (the Network screen's title, for a restricted
  network too) or Offline; how the node is linked stays off the first screen, in Details. The pill opens the
  Network screen, as the line under your name on Air does. A tap on the photo offers a new one or removing it.
  On Android since the redesign v2 (the kit's profile) the photo has the kit's corners and the camera at its corner,
  the dot stands only before the words, which are on no ground and in `live` while online, and the status is a quiet
  line under them with the pencil after it.
- **Name and status are edited where they stand.** At rest they carry no frame, only the `edit` glyph; a tap puts
  the caret in them and frames them. They save when editing ends (Done or a tap elsewhere), within the bytes Tox
  carries; an emptied name takes the old one back; a name the rules refuse stays in its field with its error.
- **Four actions** as tiles: Share profile, Copy link, Copy ID, Reset link. Reset link carries the `refresh` glyph in
  `danger` on `danger-soft` and asks first: "Old links, QR codes and your old ID will stop taking new requests.
  Your contacts stay." It is the one place that changes the antispam; Change antispam is no longer a second
  button. Until the node has an ID the tiles are off and the QR card says "Loading your ID". On Android since the
  redesign v2 the tiles stand two a row, the glyph over the label without a circle, Share profile filled in `accent`;
  the QR card adds the kit's "Make bigger" under its words.
- **The QR card** "My QR code" comes after them: "Scan to add me" beside the code at `qr-compact`, black on
  `fixed-white` in every theme, whole device pixels to a module and never under `qr-module-min`. A tap shows the
  code full screen up to `qr-max`; the phones turn the screen to full brightness while it is shown and give it back
  when it closes or the app leaves the screen. On Android since the redesign v2 the full screen is the kit's page:
  a bar with the arrow and the title, and from My profile the whole ID, Copy ID, Copy link and Share profile.
- **More** (the `more` glyph) holds Edit name, Edit status, Change photo, Show QR code and Log out.
- **Details** is closed when the page opens: first Connection, the Network screen's Link row (Direct, Via a relay,
  Not yet) in the language's direction, then the ID in its three named parts (key, antispam, check) in groups of
  four, left to right in every language. Password and PIN is the row under it.
- **Log out says what it means** under the button and again when asked: "The profile stays on this
  device; you can log in again with its password." From then on every start opens the login form until
  the password is typed; it used to log straight back in from the keychain. The keychain keeps the
  password, so the logout after a PIN lockout and the one for an import behave as before; a flag that
  Log out sets and a login with the password clears decides.
- **Delete the profile from this device** stands apart at the very bottom in the danger style and is
  asked once with what it erases: "Samir: the profile, its contacts and history are erased from this
  phone. Without an exported copy they cannot be brought back." On Android since the redesign v2 Details and
  Password and PIN share a plate and Log out and Delete share the last one, as the kit's rows with their glyphs;
  what Log out means is its row's quiet line. On Android Delete starts the app again by itself, and that start
  deletes the profile's files before anything opens, then shows the first launch, as after Erase everything
  (23.12.2026; before, nothing started it, and the files stayed on the phone until Khandaq was opened again). Its
  flag goes last, so a start cut short in the middle deletes the rest at the next start.
- **Where there is room** (at least 576 for the column), the QR card stands beside your photo, name and status;
  the desktop, the iPad and Android tablets follow the same width rule.

### Settings on the phone

Decided while building them in the iOS client (11.11.2026); Android and desktop follow the same rules.

- **Sections by task.** Settings lists Appearance, Notifications, Sounds, Privacy, Chats, Data and
  storage, Calls, Profile transfer, Network, Startup, Help and About, in this order on every client (task
  19, 03.12.2026); a section a platform cannot have is left out there. Each opens a screen of its own
  with the usual slide. The Appearance row shows the theme in use. Debugging is a row only in debug
  builds, never a hidden gesture.
- **The header (redesign v2, C02 and C11, Android, 19.12.2026):** the header over Settings, its sections and My
  profile is the kit's top bar, as every page's: a band of the surface 64 high with no line under it (over the list
  of Settings, which lies on the same surface, as the top bar of Chats over its list; over a section and over My
  profile the change of ground is its edge), the status bar on the same surface and the navigation bar on it too,
  or on the tabs' field fill while they show; edge to edge (Android 16) the main screen's root paints those two
  strips, which the window no longer does. Until then it stood on the page's ground and closed with a hairline,
  a seam over the list of Settings once that lay on the surface. Its way back is the kit's arrow (arrow-left) in the
  second ink, as every bare icon button of the kit and the actions at its end, the arrow 30 from the edge, the
  title 18 from the edge without it and 59 after it, an action 6 from the other edge (`AirScreenKit.kitBar`); every
  page's bar takes the same, so a section of Settings and a page opened from it stand alike. Until then the
  platform's heavier arrow stood in the ink, the title at the platform's 72 from the edge after it.
- **The header's glyph (redesign v2, C11, Android):** a screen's header may carry one action as a glyph at its end
  (AirScreenKit.BarAction: the glyph, the words TalkBack says and a long press shows, a target of 48); none unless a
  screen asks. On Appearance it is the kit's reset (rotate-ccw), which asks first; the Restore row stays, as the
  contract's row 9 of Appearance (PARITY-settings.md) is on every client.
- **Groups and glyphs (redesign v2, C11):** under the profile card the list stands in the kit's
  groups, flat on the page with no card under their rows since the shots of W1 (a row is shaded while pressed),
  12 apart: Appearance and Language | Notifications, Sounds | Privacy, Chats, Data
  and storage, Calls | Profile transfer, Network, Startup (Android) | Help, About; Debugging alone after them. Each
  row has the kit's glyph at the leading side in the accent (palette, languages, bell, volume-2,
  lock-keyhole, message-circle, hard-drive, phone, arrow-left-right, network, power, circle-help, info;
  code-xml for Debugging), a picture only: the title says what it opens.
- **Language** is a row of the list itself, right after Appearance, with the language in use as its
  value, and stands in no section (04.12.2026, as Telegram has it): Match system first, then each
  language named in itself. A new language rebuilds the interface and comes back to the list. On Android
  (redesign v2, C11) the row opens the kit's page of its own in place of the dialog: a search field (by a
  language's own name or its code), then the check rows, each name in its own direction at the start.
- **Appearance:** the mode as a segment, Match system, Light and Dark, in this order and under these
  names on every client (Android said "As in system" until 04.12.2026; the segment was named Theme until the
  themes came, "Themes on the clients"), the system by default; then, in this order on every client
  (10.12.2026, PARITY-settings.md "One order, one set of names"): Theme (the cards, Black background in the
  dark theme, Your colours, Chat wallpaper), Message size over its preview (XS to XL, Exact size, Heavier
  text), Interface size (XS to XL, Exact size), Font per script, Line spacing with Default, Chat list
  Regular or Compact ("Font settings" below), Export appearance and Import appearance, Restore default
  appearance. A new theme rebuilds the interface under a cross-fade of the whole
  window and comes back to Appearance, not to the start of Settings.
- **Chats:** group system messages, "Who joined, left or changed their name"; Hide emoji of living
  beings; text formatting, Off, Keep the marks or Hide the marks; colored names in groups; on the
  phones Mirror video messages, off by default, on a card of its own with its line under it (task 43,
  SET-16, docs/VIDEO-MESSAGES.md section 2); then Double-tap reaction (the desktop: Double-click
  reaction), a thumbs up at first, its emoji at its end, on the phones on a card of its own with its
  line under it (task 52, MSG-45, docs/QUICK-REACTION.md section 4). On the
  desktop also smileys as pictures, their set and their size: a phone always draws colour emoji, so
  the pictures stay with the desktop (PARITY).
- **The segment** is a sunken track with the chosen option raised and outlined by a hairline. When the
  options no longer fit on one line (a long translation, the accessibility text sizes) they stand one
  under another at full width. An option the device cannot give stands greyed in `ink-3` and takes
  no tap, and a line under the segment says why (Full HD of Camera quality, task 55).
- **Notifications:** Notify about new messages, then Notification content (Off, No text, No sender
  name, Normal: the four levels of DESIGN-spaces.md 9.2, which took the place of Show message text on
  every client in task 18), then Sound and Sound while Busy, then Groups with Only when someone mentions
  you (10.12.2026: this was "Notify about new messages and Sound, then Show message text", iOS's order;
  PARITY.md NOT-05, Android and the desktop had the text before Sound, and the contract keeps Sound beside
  Sound while Busy). On iOS Notify about new messages and Sound show what the system allows and open its
  page of the settings: the system owns an app's notifications there (task 19C, NOT-05).
- **Profile transfer:** Export profile and Import profile with what the file carries: "The profile file
  holds your ID and contacts. Chat history stays on this device." Import asks first, because it logs
  out of this profile, which then waits for its password.
- **Data and storage:** Download attachments as three choices with "Files that do not download by
  themselves wait for Accept in the chat": Never, Wi-Fi only and Always on the phones, Never, Small files
  and Always on the desktop (LARGE-FILES.md section 2, 10.12.2026); on the desktop also its size limit and
  Save files to (task 19, 04.12.2026: they stood under Network).
- **Calls:** the call settings of each platform in the order of DESIGN-call-quality.md section 3, under
  Call sound and Call video where a client groups them: Audio quality, High, Medium or Low, Echo
  cancellation, Noise reduction, Automatic microphone level, Camera quality (HD or Full HD, task 55,
  DESIGN-call-quality.md section 8); on iOS
  the call audio engine, which stood under Network.
- **Network:** Connection, the state of the network, opening its screen (10.12.2026); Use UDP (the network
  restarts after a question, as before); Connect through your own proxy, at an IP address and a port (task
  19C on iOS, as on Android and the desktop), with Proxy type, SOCKS5 or HTTP, the address and the port
  under it while it is on (HTTP on every client, 10.12.2026; Android with its native library); Log for support (it was Network connections on iOS, Technical log on the desktop) and Copy
  diagnostics; Restore default network settings in the danger style. The longer background mode, still only in
  debug builds, says its cost in one phrase: "Messages get more time to go out after you leave the
  app, but the notification server learns which network this device is on."
- **Startup (Android):** Start after a restart, on by default and drawn on every version but at level 2 of the
  lock, under it "After the phone restarts and you unlock it, Khandaq is online again by itself." (SYS-03, commit 8
  of docs/DESIGN-start-without-screen.md, 22.12.2026; before, it was drawn only on Android 8 and 9, which let an
  app open itself), and Work in the background, which asks again for the battery exemption. Since the redesign v2
  (C11, 19.12.2026) the rows stand on one line each, as the kit's, and what Android allows now is the footnote under
  their card; it follows the row back from the battery settings.
- **Help:** FAQ, the questions and answers; Report a problem, a mail to support with the system and the
  versions; Copy diagnostics, which Network keeps too; on Android also Send logs by mail (task 19C).

### Network state on the phone

Decided while building it in the iOS client (11.11.2026); Android and desktop follow the same rules.

- **The line under your name** on the Air screen says whether messages leave now: "online, direct",
  "online, via a relay", "connecting" or "no network: messages wait". The dot stands still and turns
  red only at "no network"; a change cross-fades the words. The line is a target of its own, a finger
  high; the tile and the name open You.
- **The Network screen** opens from the line and says the state in words: what it means for messages,
  whether the phone has internet and how the link goes. "Connect again" stands there only while the
  app connects with internet at hand, and a toast says it is on its way. The technical log for support
  is one row further; the screen itself shows no addresses and no probe codes. It follows the node
  while it is open. The log's own screen on Android shows the end of the log and the start of the
  snapshot, 4000 characters of each, and says how many lines it leaves out; Export log has all of both.
  It reads and writes off the main thread (21.12.2026).
- **In a conversation** the hint under the field speaks for your node while it is not connected
  ("Waits in transit: the app is connecting. It will go on its own"), whatever the other side's
  state. Nothing is refused; a message sent then waits In transit.
- **Reconnect:** while the node is offline on a phone that has a network, a reconnect is asked for
  every 15 seconds, as Android does (OFFLINE_PERIODIC), unless the backoff already has one waiting.
- **The connection pill is retired.** It never showed on iOS (its window belonged to no scene), and
  the line and the hint say the same without colour flashes.
- The node count of the plan ("12 nodes") is not shown: objcTox gives no count, and this work does
  not change objcTox.

### In-app band on the phone

Decided while building it in the iOS client (11.11.2026); Android and desktop follow the same rules.

- **A message from another chat** while the app is open comes as a band under the safe area: the
  chat's tile as on the Air screen (the person's photo when they chose one), the sender, then the text
  when previews are on, otherwise "New message". A tap opens the chat; a swipe up or the VoiceOver
  escape puts it away; it leaves by itself after 4.5 seconds.
- **Its look (redesign v2, C12, Android):** the kit's banner: the raised surface with the phone's card
  radius (16) and a hairline round it, which holds on the dark grounds where the shadow does not show,
  and a visible close on the end (the x icon in a 48 target, "Put away") that does what the swipe up does;
  the chat's tile is `tile-row` 44. It stands under the screen's top bar, which stays in sight, as the
  kit's banner under the conversation's bar (main, 17.12.2026); under the safe area where no bar shows. On
  iOS too since 18.12.2026: under the lowest navigation bar of the app in the upper third of the screen.
- **A request is a kind of its own:** the dashed tile, "Incoming contact request" and its message; the
  tap opens the request.
- **An invitation to a group** names who invites, then the group ("Invites you to the group Saturday
  by the river"); the tap opens Requests, the new card first and whole. Requests rather than the card
  alone: the invitation may have been answered while the band was up.
- **No band** for the chat on screen or a muted one, nor for what was notified while away: the backlog
  the first 3 seconds after coming back and messages delivered late (sent over 45 seconds before) come
  without a band, as they come without a sound.
- The band's window takes the app's theme, is up only while a band shows (so it never decides the
  status bar) and lies under the PIN lock. It comes down in the layout time and leaves in the state
  time; reduced motion shortens both.

### Errors and questions on the phone

Decided while building it in the iOS client (12.11.2026); Android and desktop follow the same rules.

- **An error names the operation that failed** as its title ("The file wasn't sent", "Couldn't start
  the call"), then what to do. "Internal error" gives way to "Try again."; with a code there is also
  "write to support and attach the details". The code (domain and number) waits under Details with
  Copy and never enters the words. A code the build does not know gives the same words, never a crash.
- **A refusal by rule is said next to the action:** a typo in an ID under the field, a call without
  the microphone or to someone offline where the call was pressed.
- **A dangerous action asks from below,** in reach of the thumb: the consequence in one sentence, the
  verb on the button, Cancel apart. Block, a role change, removing a member, deleting or clearing a
  conversation, leaving a group, changing the antispam, logging out, deleting and importing a profile.
  On Android since the redesign v2, My profile's three (Reset link, Log out, Delete the profile from
  this device) are the kit's question card: their hero over the question, the words centred, the verb
  filled and Cancel as a link under it (docs/DESIGN-my-profile.md, item 8). Block, from a contact's
  dossier, is the same card with their tile (photo or initials) and the ban glyph on the verb (C08).
- **A toast only confirms** what is done, with one action at most (Undo), above the composer when
  there is one; it leaves by itself and VoiceOver hears it. Errors never come as toasts.

### First launch, sign-in and PIN on the phone

Decided while building them in the iOS client (12.11.2026); Android and desktop follow the same rules
where they apply.

- **First launch is three pages**, each at the full height of the phone with its main action on a bar
  above the keyboard and the reason it waits under it ("Type a name first."): What should we call you
  (one field, who sees the name, and a quieter "Move a profile from another device"), Profile
  password, Your ID is ready. Three short bars in the navigation bar show the step; the current one
  fills when its page has come in. The pages slide in the direction of travel and cross-fade with
  reduced motion. The field being typed into is scrolled into sight above the bar together with the
  note under it (a password and its repeat share one), again once the keyboard has settled and when
  an error takes more lines.
- **Profile password** says first that a password cannot be recovered because there are no servers,
  then two choices, each with its consequence before it is chosen. Set a password: the profile opens
  only with it and can be moved with it. Continue without a password: on iOS the profile is still
  encrypted, with a random key kept in this iPhone's keychain (after the first unlock, this device
  only), so it opens without typing but only on this iPhone; Export asks for a password first. The
  rule (8 characters, a letter and a digit) stands under the fields, which carry the new-password
  content type and rules for password managers. The page does not raise the keyboard by itself: the
  choices are read first.
- **Your ID is ready:** the QR code, the ID in its three parts whose groups come in one after another
  (at once with reduced motion or VoiceOver), Share, and Add the first person, which opens Air with
  the command line in focus.
- **Sign-in** is the profile's name and its password field; the name is the username half of the form,
  so a password manager pairs the two, and keeps to the page's leading edge whatever its script. Several profiles are a list under it, and a touch and hold
  deletes one after a question. A profile with the device key shows its name and Log in only. When
  the keychain of this iPhone no longer holds that key (a backup restored onto another iPhone, a reset
  keychain), the page says so instead of a password error: the profile opened with the key of the
  iPhone it was made on and does not open here, and what to do on that iPhone; Move a profile is the
  main action, with Create a new profile and Delete this profile (asked once more) under it, and the
  profile's row reads "No key on this iPhone". Before the first unlock after a restart the keychain
  does not answer, which is the no-access case below. Why it
  did not open stands under the field in red, never in an alert: a wrong password (the field shakes
  once, not with reduced motion; check the keyboard language and Caps Lock), a damaged file (move it
  in from an exported copy), no access (unlock the iPhone); a code waits under Details. A typed
  password is cleared when the page is left another way, so the system never offers to save a
  password that did not open the profile.
- **What a screen reader hears as sign-in comes** (05.12.2026) is the profile's name, then what the page says of it:
  "Enter the password first." for a profile with a password, the page's sentence that it opens without one for a
  profile without, "Opening the profile" while its files are read, after Log in or as it opens by itself. Android makes
  it the title of the window and the pane title of the page, iOS the announcement of the screen, the desktop the
  accessible name of the window; the words are the page's own, in each language. Busy words on a page's button are
  said once as they come: a page that opens the profile after trying its password does not say them again.
- **Forgot the password?** says it cannot be recovered and offers Create a new profile (the old one
  stays on the device and opens if the password comes back) or Delete this profile, asked once more.
- **A successful sign-in opens into Air:** the sign-in page lifts away (scale 1.04 and a fade in the
  reveal time), a fade alone with reduced motion.
- **Moving a profile in** starts from sign-in and first launch (Files), from Settings and from the
  share sheet; the last two ask first, because they log out of the profile in use. An encrypted file
  asks for the password it was saved with, then shows its name and ID before anything is written; a
  plain file shows them first, then asks for a password or the device key. A file that is no profile
  says so. The copy the system handed over is removed once the profile is in; the original stays.
  The app imports the type `org.khandaq.tox-profile` (conforming to public.data, extension tox,
  application/x-tox) with a document type of rank Alternate, so Files shows a `.tox` file with the
  Khandaq icon and an app that owns `.tox` keeps it. Files lists under Open With only the apps that
  open documents in place; Khandaq takes a copy, as it always has, so Open With stays empty for a
  `.tox` file (below, deferred). A file handed over before Khandaq is running waits until the app is
  up, and with a PIN set the question comes after the PIN.
- **Sharing into Khandaq** (Share, then Khandaq, in another app): the extension copies the text, link,
  photo or file into the app group `group.org.khandaq.messenger` and says to open Khandaq, since a share
  extension may not open its app. As the app comes up, after the PIN when one is set, it asks where it
  goes with the choice of Forward (Saved Messages, then the latest chats, people and groups), sends it
  through the calls of that chat's composer and empties the inbox; Cancel empties it too. Texts given
  together (a page's title and its link) go as one message, and a text longer than a message goes in
  parts ended between words.
- **Password and PIN** is drawn as the screens of Settings: PIN (Ask for a PIN, when it locks, counted
  from leaving Khandaq, and Face ID or Touch ID instead of it; since task 18 the lock is Settings >
  Privacy > Lock, with the rows and words of DESIGN-spaces.md 13.2), Profile password and Profile transfer,
  each section saying what cannot be recovered where it applies. For a profile with the device key the
  password row reads Set a password, which seals the save and the history key with the new password
  and removes the key; its Export asks for a password first, because the file would open nowhere else.
  Change password asks for the old one first, and a wrong one is said under its field.
- **The PIN screens:** the lock on the flat lock ground of the call screens (`lock-top`), white on
  their translucent controls in both themes; setting it is a sheet on the background colour with the
  PIN cells (.kq-pin) and a note that a PIN cannot be recovered and that ten wrong tries close entry
  for a while. The keys are 64 pt circles in the thumb's reach, the digits in the app's numerals, the
  order kept in right-to-left languages. A wrong PIN shakes the cells once. Face ID or Touch ID first
  and the lockout after ten wrong tries are as they were.

Deferred, with the screens they belong to:

| What | Why not now | Where |
| --- | --- | --- |
| The back chevron after a right-to-left language is picked in the app, on iOS 15 and 16 | the window takes the app's direction through `traitOverrides` (iOS 17 and later); an earlier system draws the chevron by the language the app was started in until the next launch, and no iOS 15 or 16 runtime was at hand to check it | iOS 15 and 16 devices |
| Khandaq under Open With in Files for a `.tox` file | Files offers there only an app that opens documents in place; with that switched on Khandaq is offered for every file (a text file and a picture were checked in the simulator), because it has accepted any file since Antidote to send it on, and the stage asked for other files to stay as they were. The change was built and checked (the same question comes after Open With) and waits as `design/redesign/stage5/ios/open-in-place.patch` | owner |
| The moment between sealing the profile with a new password and keeping that password in the keychain | if the app is stopped exactly then, it does not log in by itself and sign-in asks for the new password, which opens the profile | known, nothing is lost |
| An old profile without encryption whose history key is sealed with another password | it did not open before this redesign either: the history needs the password it was sealed with | known, as before |
| A file transfer that stops moving, told on its row | a transfer that moves no byte for 30 seconds is still told in a dialog and cancelled, as before the redesign. Since stage 5 only while its conversation is on screen and the transfer still runs: before, the dialog also came after the conversation was left, or for a row scrolled out of sight, while the file was still moving | the file row, iOS |

### Android stage 3: requests, groups, calls, You and settings

Built in the Android client on 11 and 12.11.2026 to the rules above, with the iOS string keys where
the words are the same, in English, Russian, Arabic and Chinese. Only what differs from iOS, or is
particular to Android, is listed here.

- **Block** follows the contract below: `AirBlockList` keeps the keys in the encrypted globals table
  of the profile database, which a profile export does not carry; the request callback drops a listed
  key before anything is stored or shown. Settings > Privacy > Blocked lists them with Unblock.
- **New contact** is a screen of its own (`AirNewContactActivity`) with the field, the ruler, the
  verdicts and the bar of iOS; the old Add contact screen is gone. "Request on its way" draws the path
  with still dashes: the brief bans endless animation, so the dashes do not run on Android. The
  command line takes 12 to 75 hex characters as the start of an ID; a whole ID opens New contact at
  once. Since 3b it also takes a group key (64 hexadecimal characters, or a `khandaq:group:` or
  `khandaq://group/` link): its row says whether you are in that group, and Join asks the contacts
  online for an invitation (packet 184) and takes the first one back, so it works for open groups
  and needs a contact online who is in the group. Paste ID reads the clipboard only when it is
  tapped; a clipboard without an ID or a group key is said under the line.
- **Invitations** are kept in the globals table (`air_group_invites`, at most 50) until Join or
  Decline and dropped with the contact. One to a group we are in is not shown: taking it would
  replace our membership, and a founder's key, with a new one. Joining from a card clears the group's
  "left" mark, so the next start keeps the group instead of leaving it again. Since stage 5 a group
  joined from a card goes by the invitation's name until toxcore has its own, as iOS passes the
  invitation's name when it accepts (`HelperGroup.name_group_from_invitation`); it stood under the
  first characters of its ID until it connected.
- **Groups:** the header line, the hint, the countdown over the last tenth of 1372 bytes
  and the read-only bar are ports of iOS (`AirGroupModel`, `AirGroupPanel`). Roles read as words and
  only the founder and the moderators see the role actions. Leave and Delete in the list ask in the
  app's language with the verb on the button ("Leave QA roles?" with Leave the group; Delete). Since
  3b the conversation is drawn as the one with a person: the time at the end of each entry (a time
  column until 28.11.2026), the sender's name in the accent, no wallpaper; bubbles since
  01.12.2026. The line under the group's name says who is here ("128 members, 37 online"; a band under
  the bar until task 19A) and the line under the field only what keeps a message from going (no
  connection, alone, nobody online), by `docs/MEMBERS.md` (GRP-14). The overflow menu has the four
  filters and Mute notifications, with Search (always, since the redesign v2) and video when the header has
  no room for it
  (`GroupChatOverflow`, APP-09); Information in a group's menu in the list opens the group dossier.
  The group dossier
  (`AirGroupDossierActivity`) is drawn as the dossier of a person: the members with presence and roles
  (your own row without the old "(you)" suffix),
  the group key with Copy, Invite and its QR code, notifications, Clear history (this device only),
  the group settings and Leave the group, asked from below. Since stage 5 the group settings
  (`GroupInfoActivity`) are drawn as on iOS: your name in this group, the topic, who can join and who
  can write, in words and never PUBLIC or PRIVATE; the name, the topic, the password and the limit
  each have a page of their own with Save, and a refusal or a failure stands under its field or its
  choices, a failure of the founder's settings with its code under Details. Who changes
  what, the toxcore calls and the database writes are the old screen's; the topic opens only where
  toxcore would take it, leaving the screen sends nothing (the old one sent the name, the topic and
  the limit on the way out), the members are listed in the dossier only, and the password, which
  toxcore does not give back, shows no value, so Remove the password is always offered. While the
  group is not connected no row says "online", yours included (yours says
  "offline", as on iOS), so the rows agree with the header and the line under the field. Since stage 5
  another member's role is shown only while the group is connected (`AirGroupModel.shownRole`): until
  the group syncs, toxcore reports the saved members it has not confirmed as members, so a founder
  read "member". The rows, the member's screen and the member menu then show no role and offer no
  change of role or removal, and "Write to a moderator" waits ("No moderator of this group is known
  yet"); your own role stays. iOS reads toxcore's role at that moment (`AirGroupMembers`), so it can
  show a moderator as a member until the sync.
- **Files and calls:** sizes count in thousands in the app's language and the attach sheet of a group
  says its 200 MB limit. Calls are messages of the log with the phone glyph: "Call, 0:47" from
  the moment toxav says the call is answered, "No answer" for ours, "Missed call" for theirs. The
  history keeps an entry in the words of the language the app had when the call ended; shown, in the
  transcript and in the list, the entry is read back from those words and said in the app's language
  now (build s3-20 on), and words of older builds stay as written. Calling someone offline offers
  Wait and call and the still waiting screen; without the microphone a call does not start and a
  dialog offers the app's settings. Since 3b files, voice messages and photos are entries of the log
  too: the file row with its name, size and state, the voice player, the photo in its frame. The
  transfers, the protocol and the database are unchanged, and declining or saving a file asks from
  below. Since stage 5 the call screens (waiting, outgoing, incoming, in call) stand on the flat lock
  ground (`lock-top`) in both themes, as on iOS: white words and light status bar icons, the switches
  translucent white circles (`media-control`) with no outline that turn white with a `lock-top` glyph
  while on, Answer in `live-fill`, Decline and End in `danger-fill`; a touch shows as a light ripple
  and the keyboard focus as a white ring (they stood on the flat ground of the theme in 3b). Since
  task 33 (15.12.2026) their video shows in any call, as on iOS: in an audio call and in a video call
  answered with Answer too, the stage turning to their picture with its first frame and back to the
  person when a state of the call says they stopped sending video, frames still on their way dropped
  until a state says they send again (`AirCallStage.showsTheirFrame`, `theySendVideo`); it used to be
  dropped, so an iPhone's camera, on in an audio call or in a video call Android answered with
  Answer, was never seen while the sound went on. Camera, the switch of our camera, stands in the
  row of every answered call between Speaker and Switch camera, as iOS's: in a call that goes with
  sound alone it asks for the camera if it may not be used yet, gives toxav a video rate of 0 and
  then the call's rate, and opens the camera into its box with Switch camera beside it; in a video
  call it gives toxav a rate of 0, lets the camera go and the call goes on with sound alone. zoff's
  toxav keeps a call's video rate apart from the capability the other side reads: a rate of 0 flips
  that capability (an XOR), and the encoder's minimum set as every call starts raises a rate of 0
  without telling them, so 0 first and then the rate turns the capability on from any start
  (`AirCallStage.cameraOnRates`), and no rate of the settings or of toxav's suggestions reaches toxav
  while our camera is off (`givesVideoRate`). A call starts once, with its first state with media:
  a later state, as when the other side turns its video on or off, no longer restarts the timer, the
  duration of the call's entry and its connected tone. An incoming call without the microphone does as on iOS:
  never asked, the system asks and the call is answered after Allow; denied, the call is declined and
  one note says how to allow the microphone, with Open settings. A call never connects without sound,
  and Answer on a video call answers with sound only: their video still shows, and Camera is there for
  ours. Since task 58 (01.01.2027) Flip, at the end of the top bar, turns to the other camera and back as
  often as it is pressed while the call goes on: one camera at a time, the one asked for, else the one
  before, so a Flip that cannot turn leaves the call with its picture and says so briefly in the words
  the chat has for it ("No camera available"); Flip stands only where the phone has a camera on each
  side; the camera chosen stays for the whole call, as the screen comes back and with Camera off and on,
  and a new call starts on the front one; each camera's frames go at its own size (`CallCameraFlipTest`).
- **You** opens from the "you" block as the profile tab, titled You as on iOS (it said Profile before
  build s3-19), without the flight of the tile into the QR card. Name and status are fields in place
  with the 128 and 1007 UTF-8 byte limits of toxcore (`AirUtf8Limit`); a line break typed or pasted
  becomes a space, and a long text wraps to four lines instead of scrolling sideways, so the
  placeholder stays whole at a large font. The photo
  comes from the document picker, cropped as before; Android has no camera path for it. Under Log
  out, a profile without a password says so: "It has no password, so anyone who opens the app on
  this phone can get back into it." On Android such a profile opens without a password. Password
  and PIN is the former Details screen (lock, its timeout, the password), drawn anew in stage 4;
  deleting the profile moved from there to the bottom of You. Done on the keyboard, Enter on a
  hardware keyboard, a tap outside the fields, another tab or leaving the app end the editing and
  save it; an emptied name takes the name back.
- **Settings** are the sections of iOS. The Connection row under Network says the state in the words
  of the Network screen and follows it while shown. Since 3b Advanced draws the preferences of
  `pref_general.xml` as rows on plates by task, as Settings sorts its own, with their keys, defaults,
  dependencies and listeners as before, and says each in plain words in all four languages. Six rows
  are not drawn: Theme, which Settings has, and five switches that change nothing in this build
  (the compact list, the speakerphone tweak and the lowest sampling rate are read and never used;
  toxcore takes UDP and LAN discovery from the Tor choice alone). The debug sections show only in a
  debug build. The
  build details on About open only in debug builds; seven taps on the version no longer open them.
  The header over Settings and You is the title alone: its spinner turned without end while
  connecting, so it went with the dot; the state is said in words on Air, on the Network screen and
  in the Connection row.
- **Profile transfer** (stage 5): the dialogs of Export profile and Import profile are sheets from
  below (`AirSheet`; `AirQuestion` is its one-verb case), with the same steps and the same files.
  Export asks which file: Make an encrypted backup, or under it Export the plain .tox file. The plain
  file says what it is with its verb in the danger style, then asks for the phone's lock; on a phone
  without one the confirmation word is typed in a field, and Export waits until it matches. The backup
  asks for its password twice, says each refusal under its field and has Choose where to save as its
  verb; while it is written a still bar fills with the work. Import asks "Replace this profile with
  one from a file?" with Choose file in the danger style; moving the profile in waits on a sheet that
  says Khandaq stops, puts the profile in place and opens again (no spinner), and a copy that did not
  go through no longer says Profile imported. What came of an export, a backup or a refused file
  stands under the plate of the two rows, a failure in the danger colour; started from another screen,
  it is said from below with OK. A backup or a restore whose error had no message used to count as
  done (a backup said Backup created, a restore went on with what it had half extracted); the failure
  itself decides now. Restore of an encrypted backup, on the maintenance screen, keeps its dialogs.
- **Text size** (stage 5): a change of the phone's font size reaches the screens at once. They are
  drawn again for it, as for a change of theme: `fontScale` left the `configChanges` of every screen
  but the two call screens, which keep their layout through a call and take the size with the next
  one. Text size in conversations, in Advanced, counts from the next message drawn
  (`MainApplication`); before, only once the main screen had come back.
- **A contact's Information** in the list menu opens the conversation with its dossier. The old
  contact screen says the notifications in words; push addresses and relays show there, and "add as
  Tox proxy" in the menu, only with developer tracing in a debug build.
- **Network state:** the quality toasts at start are gone; the line under your name opens the Network
  screen (`AirNetworkActivity`). Since 3b both say No network as soon as the phone loses its default
  network (`NetworkConnectivityMonitor`, `registerDefaultNetworkCallback`): about 2.5 s after flight
  mode is switched on, where they waited about 25 s for Tox before. When a network is back, Tox's own
  state takes the line again (4.2 s in the same test); Tox alone tells connecting, direct and through
  a node. On Android since the redesign v2 (C02) the band of no network (AirNoNetworkBand) is the kit's
  `.netstrip`: over the header of the chat list, at the top of the screen (a chat keeps it under its
  header), 10 over and under, the title strong in `ink` and what the messages do after it in `ink-2` on
  the same lines at 13; TalkBack still hears the title once. Until the database has answered, the list
  shows the kit's five still rows (`.skeleton`: a tile of 48 at 16, bars of 12 at 6 on `line`), nothing
  moving and nothing said; no words over them, as the app has none for it.
- **Language change:** a change in Settings keeps the process, so whatever was formatted once at the
  start follows the new language where it is shown: the times in the old bubbles of a group take the
  digits of the app's language (build s3-21 on; before, Chinese after Arabic still had Arabic digits).
  Since stage 5 a language chosen for Khandaq in the phone's settings (Android 13 and later) is the
  app's language: Lingver takes it at the next start and at once while the app runs
  (`AppLocaleHelper.adoptPhoneAppLanguage`), and the screens open then are drawn again in it as each
  comes back (a call keeps its screen). "System default" there follows the phone again once a language
  had been set, there or here. Before, Lingver put its stored language back, so the phone named one
  language and Khandaq showed another.
- **Air at start:** a list at its top stays at its top when rows move between sections (build s3-22
  on). Before, a contact coming online moved above the rows in view and the list kept its old first
  row in place, so "Online now" and its first row sat above the edge; a list scrolled down is left
  where it is.
- **Favorites and the saved chat** have two names, as on iOS (3b): the filter is Favorites (Избранные,
  المفضلة, 收藏) and the conversation with yourself is Saved Messages (Избранное, الرسائل المحفوظة,
  收藏夹) in every string that names it. Its title is always the string of the app's language, whatever
  name an older build stored for it.
- **The conversation header** gave the name its room first (3b, `AirHeaderFit`) until the redesign v2;
  since W1 (17.12.2026) Android's is the kit's: a person's has the call and the menu, its Search and video
  call always in the menu; a group's (W4) has the live video (the call on the whole screen; none in a group
  we left) and the menu at every width, and Search from 380 dp at a font scale below 1.3 as the kit's large
  phone (412) has it and its small one (360) has not, else in the menu; no chevron (a tap on the name opens the dossier), so
  nothing steps aside for a long name any more. Under a group's name "N members, M online" where the count
  of members is known (a private group); a public group says who is online (#105). The search of a
  conversation opens in the header as the kit's search field (AirQueryField through ChatSearchField, in
  place of the platform's SearchView): its X empties the words, and with none closes the search, as before.
  Back closes it as that X with no words does, as SearchView folded with Back (since 20.12.2026: with the
  kit's field Back left the conversation, the search open); Select over it ends first, and a Back with the
  keyboard up takes only the keyboard down.
- **Theme** in Settings is a segment whose parts keep one line each, sized to their words; when the
  three do not fit (a large font, a long translation) the same choice is three radio rows (3b).
- **New contact** sets its hint in the body face; only the typed ID is in mono (3b). **You:** the name
  field has no spell check and no suggestions, the status keeps them (3b). The filter pills of Air
  grow with their words at the phone's largest text instead of cutting them; up to font 1.3 they keep
  their 32 dp (3b).
- **In-app band (E22, 3b):** a message from another conversation, a request and an invitation come as
  the band from the top; a tap opens it, a swipe up puts it away. Requests and invitations are
  notifications of their own kind, in the new channel `khandaq_requests` (Requests and invitations);
  every existing channel keeps its ID, so nobody's channel settings are reset.
- **Errors and questions (E21, 3b):** dangerous actions ask from below with the verb on the button
  (`AirQuestion`; on iOS `AirConfirm`, whose question has no source on a phone, since from iOS 26 a
  sheet with a source is a see-through popover there without its Cancel, and points at its row or
  button only on an iPad); a refusal or a failure in a conversation stands on the line under the field
  (`AirComposerNotice`), on other screens under the row or button it belongs to (`AirUi.sayUnder`); a
  screen that closes because of it (a viewer, a picker) leaves the words to the conversation under it.
  The line under the field wraps instead of being cut, as on iOS, both for these words and for the
  conversation's own (before 3b it kept one line below font 1.3 and cut the rest).
  Toasts only confirm (`AirToast`), with Undo where there is one. Toasts are kept where no screen is
  left to stand on: the fatal exit when the profile file cannot be opened, "Khandaq is starting" when
  something is shared into Khandaq before sign-in, and the fallback when a legacy layout has no room
  for the line. What happens by itself in a group (a message or a file that cannot be read) is said in
  that group while it is on screen only; a file over the limit from a person is said in their
  conversation, or as a toast elsewhere. Since stage 5 a failure that iOS gives a code for has the
  same code on Android (`AirErrorCode`: the domain and objcTox's number for toxcore's error, as
  "me.dvor.objcTox.OCTToxErrorDomain 3"). Its words end in a quiet underlined Details, and the line
  (under the field, the row it stands in, which TalkBack reaches) opens "Code for support" with Copy
  (`AirErrorDetails`); under the field such words stay twice as long. These are a change of role, its
  Undo and removing a member, adding a member as a contact, a group message toxcore refused, and a
  profile that did not open at sign-in: a save or a history it cannot read (ProfileOpening 1 and 2,
  looked at before the profile opens) and a save toxcore would not take (OCTManagerErrorDomain 19). A wrong password, a refusal by rule,
  a message kept for later, a group not connected, a private message to a member and a toast carry
  none, as on iOS.
- **Unknown markup** follows the rule below in `MessageReplyHelper.readableBody`, where the transcript
  rows, the tray, the chat list and the notifications read a body. Since 3b a valid reply header
  without its `[KQ/end]` footer is a reply on Android too, as iOS reads it (#146): the first line after
  the header is the quoted preview and the rest is the body; a body that contains the literal
  `[KQ/end]` still reads as before (audit #18).

### Android stage 4: first launch, sign-in and PIN

Built in the Android client on 12.11.2026 to the rules above, with the iOS string keys where the
words are the same, in English, Russian, Arabic and Chinese. What a profile has on Android was written
down first and kept exactly; the brief forbids new security mechanisms.

- **What a profile has on Android:** a password becomes, through PBKDF2, the key of the database, of
  the file store and of the Tox save. Without a password the profile is encrypted all the same, with a
  random key of 32 characters wrapped by an Android Keystore key (AES-GCM) and backed up under a key
  derived from the device (ANDROID_ID): it opens without typing, and only on this phone. A session
  that was not logged out opens by itself with the key kept for it, checked against the database. The
  PIN locks the app (4 digits, hashed with a salt in the preferences; after 0, 60, 300 or 1800 s, 60
  by default) and has no lockout after wrong tries. There is no biometric unlock; the phone's own
  credential is asked only before a plain export. A profile file moves in only without a password.
- **The key of a profile without a password** comes from SecureRandom since stage 5
  (`SecureRandomString`: the same 32 characters from the same alphabet; before, `java.util.Random`);
  keys made before stay as they are, nothing is re-keyed.
- **First launch** (`AirFirstLaunchActivity`, `AirIdReadyActivity`) is the three pages above. Continue
  without a password says what Android does: "The profile is still encrypted, with a key kept on this
  phone. It opens without a password for whoever can unlock this phone, and only here." The name and
  the new password are one form for a password manager (the username and newPassword hints); since
  stage 5 the page shows "For the profile Amina" over the fields, and only password managers get the
  bare name, as the username (`AirStepKit.UsernameText`; the bare name stood there before). Your ID
  is ready stands over Air once Tox runs with the new profile, and Add the first person opens Air with
  the command line in focus. Since stage 5 the battery question comes once from below, after the
  first launch and never over it: not while Your ID is ready opens and not while Add the first person
  has put the command line in focus, so it comes the next time Air is in front (`AirBatteryQuestion`).
  Open battery settings opens the same system list as the old dialog did; a phone where Khandaq is
  already exempt is not asked, and a profile that answered the old dialog is not asked again
  (`asked_whitelist_doze`).
- **Moving a profile in** reads the file first: its name and ID are shown before anything is written,
  and a file that is no profile or carries a password is refused under the button that picked it.
  Android moves in a plain save only, as before, and such a profile opens with this phone's key.
- **Sign-in** (`CheckPasswordActivity`): the name as the title and the username, the field with the
  password hint, a wrong password, a damaged file and no access told apart under the field; a wrong
  password shakes the field once without moving the page. Android keeps one profile, so Forgot the
  password? offers Delete and create new from below, after the consequence: the profile, its contacts
  and its history are deleted from the phone, and a new profile with a new ID takes its place. That
  delete now also removes the file store, the Tox save, the salt, the key anchor and the PIN; before,
  the next profile stopped on "Wrong credentials". A profile without a password that was logged out
  waits on this page with its name and Log in (it went back to first launch before). Since stage 5 a
  profile whose database, file store or Tox save does not open with its key (what 0.2.45 left behind
  its old Forgot password) no longer stops on Wrong Credentials or closes on every start: its session
  ends, and the next start waits on this page with the reason and Delete and create new, with or
  without a password. A save or a history the app cannot read stops the start on this page too, with
  "No access to the profile file" and its code, also for a session that was never logged out and for
  the right password (`AirProfileCheck.unreadable`), as iOS checks it first; before, the database
  opened and Tox started without its save, under another ID. Nothing is written, so once the file
  reads again the next start opens by itself.
- **Password and PIN** (`ProfileDetailsActivity`), **the PIN screens** (`PinActivity`) and **Change
  password** (`ChangePasswordActivity`) are drawn as Settings and the first launch. App lock (Ask for a
  PIN), with Lock timeout shown only while it is on. Set a PIN and Repeat the PIN use the cells of
  `.kq-pin` and say that a PIN cannot be recovered: forgetting it means clearing the app's data in the phone's
  settings, which deletes the profile. Since stage 5 the lock stands on the flat lock ground of the
  call screens (`lock-top`) in both themes, as on iOS: the app's tile in its Night form at 74 dp (the
  wordmark until 18.12.2026), white words, the cells and a keypad of 64 dp circles in translucent white
  (`media-control`) with no outline, a key turning white with a `lock-top` digit while pressed, the digits in
  the app's numerals, in the same order in right-to-left languages; a wrong PIN shakes the cells once and is
  said under them in white (on the flat ground of the theme in stage 4). Setting a PIN and Change password stay
  on the theme ground. On a short screen (360 by 640, a large font) the keys shrink towards
  48 dp until the step fits. Change password asks for the old password first, keeps the rule under the
  new pair and each refusal under its field, and asks from below before Khandaq closes to encrypt the
  profile with the new password on the next start. That start shows a page with a still dot and words
  while it encrypts; a change that did not finish is rolled back and said on the same page, with
  Continue (it was a toast before).
- **Upgrade path:** two test profiles made with build s3-23, one with a password and one without, each
  with a contact, its history, a group invitation and a message in transit, kept all of it when build
  s3-24 was installed over them; both messages went when the network came back.

Deferred and left out on Android:

| What | Why not now | Where |
| --- | --- | --- |
| A lockout after wrong PINs, biometric unlock, moving in a file with a password | new mechanisms; the brief forbids them | owner |

### Android stage 5: the whole client, the release build and the store frames

Done in the Android client on 12.11.2026.

- **Store frames and measurements on Android.** A debug build fills a fresh test profile in a
  secondary Android user with the made-up world of the iOS store frames, Ibrahim Gasanov standing where
  iOS has Bilal Haddad: `am start` AirDemoWorldActivity with world store, bulk or clear and lang en or
  ru. The world lives in src/debug (AirDemoWorld, its strings, the activity, and a provider that puts
  its overlay back when the process starts) and is written to the database and the stores the screens
  read. Nothing of it reaches toxcore: the one hook in main, AirLiveOverride, is a source a release
  build never sets; while it is set, the app does not add its contacts to toxcore or join its groups,
  and reads a group's connection, your role and key, its members and counts from it. A profile with
  contacts or groups of its own is refused. The release APK holds no demo name and no seeding class:
  AirLiveOverrideTest checks src/main, the release proof greps the APK.
- **A group member, from their row and on their own screen.** The member's actions come from below
  as on iOS (GroupPeerActionsPresenter), in its order: Private group message, Open direct chat or Add
  friend, Copy ID, Mute or Unmute in this group, Remove from the group in the danger colour, the
  changes of role, Cancel apart; then, on Android only, "Key and link", the member's own screen, and
  "What is this bot?" for a test client. Only what your role allows is offered, by AirGroupModel's
  rules (AirGroupMemberChoices, AirGroupMemberChoicesTest), so nothing stands disabled; a long list
  scrolls between the name and Cancel. The private message (also "Write to a moderator"), the bot note
  and the questions are sheets too; only the choice of a moderator under a read-only group, when there
  are several, is still a list dialog (AirGroupPanel). The member's own screen (GroupPeerInfoActivity,
  opened also from an author or a mention in the conversation) is an Air
  screen: the name, then the role, presence and "muted" in one line as their row in the dossier says it
  (no role while the group is not connected); a private message with Send; the direct chat or adding
  them, Mute in this group as a switch, the changes of role, and Remove last in the danger colour, only
  those allowed; how this phone reaches them while they are online, in the contact dossier's words; and
  their key in this group in groups of four with Copy key. It follows the member every 3 s; the dossier
  looks at the group every 3 s and reads it again when that look changed, when a member's name or role or
  the title changed, or every 30 s (task 19A, PWR-02). Gone with the old screen: the smiley avatar, the
  "Nick:", "Pubkey:" and "First Join Date:"
  pairs (the date was when this device first saw them, not when they joined), "Link: direct" and a
  disabled Remove with its rule under it. A private message typed and not sent stays as a draft for as
  long as the app runs, the same one in the sheet and on the screen; only Send sends it, and a send
  that fails keeps the words and says so under the field.
- **About, drawn as the rest of Settings.** About (Aboutpage) is an Air screen in the order of
  SettingsAboutController on iOS: Version and Build, the site khandaq.org and the owner's credit 1sa.me
  on one plate, toxcore's version on the next, then "Legal & info" with the open source licences and
  the licence line under them (What is Tox? is gone since 26.12.2026, as iOS never had it: G-21). Version,
  Build and the toxcore version only say a value:
  no chevron, not a button to TalkBack, the title and the value read as one. The build string breaks
  only after its own hyphens (AirAboutText, AirAboutTextTest), so at font 2.0 it wraps between its parts
  and never inside one. After them, on Android only, Support as before: Send crash report and Send
  feedback, which hand over to a mail app, and Copy diagnostics; a refusal stands under the crash report
  row. A debug build adds Build details, the diagnostics with the commits and a row for each commit; a
  release build has none, as before. Gone with the old page (activity_about): the wordmark, the name and
  the tagline, the capital headings and the colours of the old chat theme.
- **Release build.** `assembleRelease` with R8 as the release does it (minify on, the same ProGuard
  files), the last one (rel7) with every fix of this stage, built on the Windows node with the test
  guava override and lint and the dependency witness skipped there, signed with the debug key for the
  emulator; versionCode and versionName untouched, the native libraries those of SHA256SUMS.txt. Signed
  so, the APK measures 116,094,020 bytes (110.7 MB), 1,332,897 more than 0.2.45 built the same way
  (114,761,123): compressed, the IBM Plex fonts take 0.70 MB more, the code 0.26 MB and the resource
  table with the strings of four languages 0.25 MB. No keep rule was added: the release build went
  through Air, a conversation with the demo contact (a text sent and its echo back), a call that
  connected, a group and its dossier, a member's screen, You, Network, Settings, About, first launch,
  sign-in, Delete and create new and the App Review path with no FATAL, no ClassNotFoundException or
  NoSuchMethodError in the log and an empty crash buffer. The log keeps the warnings 0.2.45 has: a
  NullPointerException caught in `clear_audio_play_buffers` after a call, and "thread detach failed"
  from the native side.
- **App Review path** on that build, in a fresh secondary Android user: a new profile without a
  password, Create > New contact, the demo contact's ID from the App Review notes, Send request. On the
  last build (rel7) the demo contact accepted in 6 s (the page "Request accepted" with Done, and a
  notification) and within the same minute sent all the notes promise: the greeting, a list of what to
  try, a photo, a voice message of 7 s, Khandaq-demo.pdf (134 KB), a location with its map and
  coordinates, the invitation to "Khandaq Demo Group" and "That's everything". Right after Done the
  battery question comes from below, once (Open battery settings, Cancel), so the reviewer meets it. The
  card in Air has Join and Decline; Join opened the group already connected (2 members, the demo contact
  as founder online, its welcome). On rel5, while Bilal, another member of the same group, ran on the
  same emulator, the request took 102 s and the group 11 minutes to connect after Join, standing under
  the first characters of its ID until then; it goes by the invitation's name now (Invitations, above).
  The cause of that delay is not proven.
- **Old Forgot password** on rel5 and again on rel7: in a fresh secondary Android user, the state the
  old Forgot password of 0.2.45 left was made again as root: the file store and the Tox save of an old
  profile, and its key anchor, next to the database of a new one. 0.2.45 stopped there on "Wrong
  credentials". With a password, the start stops on sign-in with "The profile files on this phone do not
  open with this profile's key. To use Khandaq again, delete them and create a new profile."; the right
  password gets the same words (the file store does not mount), and Forgot the password? > Delete and
  create new leads to the first launch. The new profile reaches Air with a new ID, a new file store and
  Tox save (their hashes are not the old ones) and a new anchor, and opens by itself again after the app
  is stopped. Without a password the page has Delete and create new itself, with the same end.
- **A profile file that does not read**, on rel7 in a fresh secondary user: a logged-in profile with a
  password whose Tox save lost its read permission (chmod 000 as root) stops on sign-in with "No access
  to the profile file. Restart the phone and try again." and Details, which opens
  org.khandaq.messenger.ProfileOpening 1; the right password gets the same words, and once the file
  reads again the next start opens by itself. Found by this run: on rel5 the session opened by itself
  and Tox started without its save, an empty profile online under another ID (Sign-in, above).
- **Full pass.** Every screen the walk reaches (Air and its filters, the command line, Create, New
  contact, New group, a conversation, its menu and dossier, a group, its dossier and settings, You,
  Network, Settings, Move a profile, Advanced, About) at 1080 by 2400 in light, dark, ar, zh and ru, at
  font 1.3 and 2.0, at 360 by 640 and 430 by 932, and with animations off. Found and fixed at font 2.0:
  a Settings row whose value took the room its title needed broke the title inside words ("Connectio
  n"), so a value that would leave the title narrower than its widest word now goes under the title
  (`AirSettingRow`); the name under the far end of a person's link was cut at the bottom, so that view
  grows with the caption size (`AirPathView`); the hint of the command line stopped after "paste an", so
  a hint with no room ends in the platform's ellipsis while TalkBack reads all of it (`AirUi.fitHint`).
  The last walks on the last debug build (light, dark, ar, zh, font 2.0) found two more, both fixed
  below: a mention in a group that vanished on the dark theme, and English dialogs behind a link in a
  message. Every icon button has a label: the walk's audit of clickable nodes without words found only
  the scrim of a sheet (Material's touch_outside, which closes the sheet), on every variant.
- **Tablet.** A tablet AVD made from a system image already installed, both orientations: nothing
  clipped or overlapping. The pages of `AirScreenActivity` (New contact, the group dossier and settings,
  Network) keep the text measure (`size-text-measure`, 760 dp) in the middle of a wide window and run
  the full width below it.
- **Many chats.** A debug build on the emulator (no R8, debuggable: slower than a release build), with
  305 contacts, 2 groups and 7326 messages seeded (a conversation of 5000 and a group of 2000): Air
  scrolls at 17 ms a frame at the median, 19 to 20 ms at the 90th percentile and 22 to 25 ms at the
  99th, 0.2 to 1.1% of frames janky; the conversation of 5000 opens in 224 ms (median of five, the
  system's Displayed; 577 ms cold) and scrolls with 1.0% janky frames; the group of 2000 opens in 212 ms
  and scrolls with 2.5% (44 ms at the 99th percentile).
- **Words.** The legacy strings with banned glyphs are rewritten in all four languages (90 strings): a
  spaced dash became a colon, an ellipsis went, a middle dot became a comma, A to F reads A-F. The note
  under Move a profile in Settings says what each way carries: the encrypted backup the whole profile
  with its chats and files, the plain .tox file only the Tox ID and the contacts; it said only the second
  since before the backup was offered there. Import profile takes either file (PRF-02); the note's words
  now are those of `docs/PARITY-settings.md`.
- **The emoji panel** of the old conference screen stands on the design's grounds
  (`AirUi.emojiPanelColors`), as in the conversations. The media send preview stays the black media
  screen it is on iOS (`MediaSendPreviewController`): neither client redrew it, and its panel stays dark
  on that ground.
- **Links in a message.** A tap on a link, a mail address or a Tox ID in a message asks from below in
  the app's language (`AirLinkQuestion`): "Open this link?" with the address under it and Open, "Write
  to this address?" with Write, "Send a contact request to this ID?" with Send request. The old dialogs
  asked "open URL?", "send Email?" and "add ID?" with OK, in English in every language. The steps are
  the same, except that the mail app now gets the address (the old intent lost it to its type). So in a
  conversation, in Saved Messages, in a group and in an old conference. Android asks before it opens a
  link, as it did; iOS opens it at once.
- **A mention in a group** is drawn in ink and bold, as iOS draws it (its link-text is ink): it stood in
  the old dark green, which vanished on the dark theme on the selected ground of a message that mentions
  you (`GroupMentionHelper`, `AirLinkQuestionTest`).
- **@ in a group** opens the members above the field, as Telegram does: tile, name and `@handle`,
  online first (with the online dot on the tile, since 21.12.2026 on the phones), filtered by what follows the
  `@` in any script; the choice puts `@handle ` in the text, and the mention block carries the member's
  key. Handles are made alike on every client
  (`DESIGN-group-contacts-private-mentions.md`), so `@Иса_Дагестани` is one mention everywhere.
- **Before the release.** The pages of `AirScreenActivity` close their header with a hairline
  (`air_screen_rule`, kq-line), as Air, the conversation and the opaque navigation bar of iOS do: New
  contact with the keyboard up slid its ID field under a header with no edge. The first-launch, sign-in
  and PIN lock pages keep an open header, as LoginCoordinator does on iOS (`AirHeaderRuleTest`). You and
  Settings, the two pages of the main screen under its own header, close that header with the same line
  (`main_header_rule`, until the kit's bar took its place on 19.12.2026: "Settings on the phone", The
  header), as You does on iOS; Play frame 05 (You) is taken again with it in en-US and
  ru-RU. The Russian greeting of a request reads "Мир тебе! Добавьте меня, пожалуйста, в контакты.": the
  old imperative with a question mark read as a mistake. iOS and the computer change the same string.
- **Play frame 03 (New contact)** is taken again in en-US and ru-RU on a build with that line: the ID
  field whole with its top edge, the greeting whole, the keyboard up, the heading of the field wholly
  under the header. At the keyboard's normal height the form did not fit between the header and the
  keyboard, by 18 px in English and by 60 px in Russian, whose status under the ruler takes two lines.
  Both frames are taken with the keyboard's own Short height (Gboard, Preferences, Keyboard height), set
  in the test user only; the screen itself is not edited.
- **An observer writes nothing, not even privately.** toxcore refuses every private message of an
  observer (`gc_send_private_message` gives -5 while your own role is GR_OBSERVER), so "Write to a
  moderator" under an observer's read-only bar led to a private message that failed on every Send. That
  bar has no button now: under its words stands "An observer cannot write here, not even privately: ask
  a moderator outside the group.", word for word as on the computer (`air_group_observer_no_private`,
  four languages). Where the voice state holds a member back (moderators only, the founder only) the
  button stays: their own role is a member's, and toxcore takes the message. The private message to a
  member, from the member's sheet and on their own screen, keeps its field for an observer, but off,
  with the same line under it and Send off; the role is read again on Send, so nothing tries to go
  (`AirGroupModel.writesPrivately`, `ComposeRight.asks`, `AirGroupModelTest`). A field that is off is
  sunken, as a button that may not go (`air_bg_input`). What the founder or a moderator writes privately
  to an observer still comes, and is read in the group. The demo world of the debug build seeds no
  private message, and its member screen takes the observer's role from the same reading as the bar.
  Walked with two new test profiles in their own Android users, a founder and an observer in a group by
  invitation: the bar, the member's sheet and the member's screen in light and dark, Russian and Arabic,
  at font 1.0 and 1.3; with the writing left to the moderators, the same member's bar kept "Write to a
  moderator" and the private message went.
- **A sheet with fields takes the keyboard down as it closes** (`AirSheet.withKeyboard`, its dialog's
  dismiss, which every way out ends in): after Cancel or Send on the private message of "Write to a
  moderator" the read-only bar kept a keyboard with nothing to type in. The dialogs with a field of the
  conversation already take it down themselves (`AirChatPanel.hideKeyboardFrom`). The same now holds for
  the sheets of the backup password and of the typed confirmation before a plaintext export
  (`AirSheetKeyboardTest`).
- **Release candidate.** Built again after the observer fix and the sheet keyboard fix, from this tree
  on the Windows node with what the release has, not the test override of the builds above: guava
  33.7.2-android and its dependencies from Maven Central (15 files, 3,137,695 bytes, the five jars equal
  to the pins of `app/witness.gradle`), put into the Gradle cache through a loopback mirror so that the
  dependency witness checks them as it checks any artifact, and lint 31.6.0 from Google Maven (8 jars,
  99,375,548 bytes), each fetched once with the owner's leave. Then offline: `pinChecksums` (339 pins),
  `testDebugUnitTest` (487 tests, 2 skipped), `lintVitalRelease` (no issues) and `assembleRelease` with
  R8; `app/lint.xml` and `app/witness.gradle` unchanged. Signed with the debug key: 116,093,934 bytes,
  versionCode 10440 and versionName 0.2.45, not debuggable, toxcore of arm64-v8a and armeabi-v7a equal
  to SHA256SUMS.txt, nothing of the store world. In a new Android user with Bilal stopped, the App
  Review path: the demo contact accepted in 3 s and sent all the notes promise, Join opened its group
  connected after 19 s; then Air, the demo contact's conversation and dossier, the group and its
  dossier, New contact, Saved Messages, You, Network, Settings and About, with no FATAL, no
  ClassNotFoundException or NoSuchMethodError in the log and an empty crash buffer. Built outside a git
  checkout, About reads Build "????" (the commit comes from `git rev-parse`), so the AAB is to be built
  from a checkout.

Deferred and left out on Android, stage 5:

| What | Why not now | Where |
| --- | --- | --- |
| The conversation, Air, You and Settings at the text measure on a tablet | the conversation's list, its fast scroll and the tray measure the whole window (`AirChatPanel.measureTray`); only the `AirScreenActivity` pages take the measure now | after the release |
| A failed Join from an invitation card ("Could not join group."), and Join while the inviter is offline ("You can join once Amina is online."), are toasts | the card is a row of the live Air list, rebound on every refresh, so a line under its Join would be lost on the next one; the card itself already says the second | after the release |
| A group link opened from another app (tox: with a group key, khandaq:group:) opens the old Join Public Group screen | it joins the same way as the command line (`HelperGroup.join_public_group_by_id`); the old screen is reached only from outside | after the release |
| Codes for support where iOS has them on Join from an invitation card, Leave, and the first launch (ProfileOpening 3, 6 and 7: a file to move in that cannot be read, a key the phone would not keep) | Join from the card is the toast above; Leave does not read the result of toxcore; the first launch says these failures without a code | after the release |
| The PIN is not asked in the run after Log out of a profile with a password and a PIN; the sign-in page takes the password | when the lock runs is a security mechanism; the brief forbids new ones | owner |
| A password manager is checked by `AirAutofillFormTest` only | the emulator has no autofill service | none |
| Sharing into Khandaq from another app: the list of chats (`ShareActivity`, `FriendSelectSingleActivity`) keeps its round coloured tiles and Saved Messages first (since the redesign v2 its rows and its search are those of Invite, above) | only its words were in this stage (four languages, its own line for an empty list); iOS has no list to follow, it asks with the choice of Forward (above) | after the release |
| Only a member's private message in a read-only group, sent through "Write to a moderator", picks the moderator from a list dialog when there are several (`AirGroupPanel`) | the rest of the member's actions are sheets; this choice is reached only in a read-only group with more than one moderator | after the release |
| The group "QA roles" stays on the test profile Bilal | made by the stage 3 checks; it is never in store or site frames | none |

### Desktop stage 3: decided on review

Decided by the coordinator on 12.11.2026, after the review of the desktop's stage 3.

- **Replies, edits, deletions and reactions are shown, not sent.** The desktop reads what the phones
  send (packets 186, 187 and 188, and 0x41, 0x42 and 0x43 in groups) with the fallback of "Unknown
  markup" below, but offers none of them itself in this release: editing a message needs its msgV3
  hash, and the desktop's toxcore does not advertise msgV3, so sending would change the protocol on
  its side.
- **The line under the name** says "online, via a relay" (ru «в сети, через ретранслятор»), as the
  phones do. The node count stands only in Settings > Network, as the Nodes row: the relays this
  computer is connected to and the contacts it reaches directly.
- **Reconnect:** while the node is offline, the nodes are asked again every 15 seconds, as above; qTox
  asked about every 1.2 seconds and resolved the names of four public nodes on the core thread each
  time. The start, a network change the system reports and Connect again ask at once. Measured on
  127.0.0.1 with the only node stopped for the first 35 seconds of a run: 3 requests while it was
  away instead of 29, and the link came 7.6 seconds after the node was back (7.5 with the old pace),
  because toxcore finds a node that comes back by itself. Nothing asks for a faster pace.

### Desktop stage 4: first launch and sign-in

Built in the desktop client on 12.11.2026 to the rules of "First launch, sign-in and PIN on the
phone", with the iOS words where they are the same, in English, Russian, Arabic and Chinese. What a
profile has on the desktop was written down first and kept; nothing new guards it.

- **What a profile has on the desktop:** a password encrypts the Tox save (.tox), the profile's
  settings file (.ini) and the history (SQLCipher, .db) with keys derived from it; without a
  password none of them is encrypted, and the words say so before the choice. The password is kept
  in the system credential store (the keychain on macOS, the Credential Manager on Windows; Linux
  builds have none, so there the switch shows only for a profile without a password) only while Log
  in automatically is on. After Log out every start opens sign-in until a login there, `-p`
  included. There is no PIN on the desktop.
- **One window**, 560 by 640 in the middle of the screen and at least 400 high on a short screen,
  where the page scrolls under a fixed bar with the main button and the reason it waits; it does not
  maximise. The back arrow and Esc go back a page. After the last step or a sign-in the words fade
  out in the tap time and the window grows into the main window's frame in the reveal time; with
  reduced motion the main window is there at once.
- **First launch** is the three pages with the three bars at the top. A page slides in the layout
  time from the end edge going forward (mirrored in right-to-left languages); with reduced motion it
  fades in over the old one. The rule (8 characters, a letter and a digit) stands under the
  password fields and is now the rule of the password dialog on You too, which took 6 characters.
  Log in automatically stands under the fields with its consequence, and only while Set a password
  is chosen. On Your ID is ready the groups of the ID come in one after another (the stagger, each
  in the state time; at once with reduced motion); Share is a menu (Copy ID, Copy QR code, Save QR
  code); Add the first person opens New contact in the main window, and Esc opens Air without it.
- **Sign-in** is the profile's name, its password field and the room kept under it for an error.
  Several profiles are a list (Profiles on this device; a profile without a password reads No
  password), and a right click on a row offers Delete, asked once. Why the profile did not open
  stands under the field in red: a wrong password (the field shakes once, not with reduced motion,
  and what was typed is selected), a damaged file, no access to the file, the profile open in
  another Khandaq on this computer, a proxy in the profile's network settings that did not work
  (with Log in without the proxy, asked first, which turns the proxy off for that profile), and any
  other failure with its code under Details. The qTox form said "Wrong password." in a box for every
  one of them, and passed on a profile whose core had not started.
- **Forgot the password?** says that the password cannot be recovered and offers Create a new
  profile (this one stays on the device in its file, named in the words, and opens if the password
  comes back) or Delete this profile, asked once more. Deleting removes the profile's .tox, .ini and
  .db and its stored password, and only while holding the profile's lock: a profile open in another
  Khandaq is not deleted.
- **Moving a profile in** starts from first launch and sign-in; from an open profile, Settings >
  Profile transfer > Import and a `.tox` opened with the app ask first, because they log out. The
  file is read by toxcore with no network before anything is written: a file with a password asks
  for it, then the name and the ID are shown, and Move the profile here copies it and opens it. A
  file that is no profile, a damaged one and one that cannot be read say so in place. A profile of
  the same name is not replaced: the new one takes a name of its own ("Amina 2"), where qTox replaced
  the .tox and left the old .ini and .db. A moved-in profile with a password does not log in by
  itself until asked.
- **Upgrade path:** two test profiles made with the stage 3 build, one with a password set there and
  one without, each with its contacts and groups, its history and three messages to an offline
  contact (two in transit, one Not sent), opened in the stage 4 build with all of it: the plain one by
  itself as before, the other through sign-in. The history kept schema 12 and the same row counts,
  the plain save stayed the same byte for byte, the encrypted files stayed encrypted, and the stage 3
  build opened again what the stage 4 build left. Logging in by itself with a stored password, and
  `-p` with it turned off, work as before.

Deferred and left out on the desktop:

| What | Why not now | Where |
| --- | --- | --- |
| The start window's 560, 640 and 400 come from the plan, not from tokens | tokens.json has a size group, but build.py writes it into the iOS and Android sources too, so a window size there would change files of clients that have shipped; the sizes are named constants in loginscreen.cpp (Desktop stage 5) | coordinator |
| Large text is walked as the display scale (3) | the desktop follows the system's scale and has no text size of its own | none |
| The keychain and the Credential Manager themselves | the walks' sandbox closes the keychain, so no system question comes up on the computer they run on; the code that keeps the password is the one of stage 3 | a release check on a real machine |
| Linux and Windows walks | walked on macOS only; Windows (Qt 5.12, MinGW) is built in CI at release | CI |
| The window stands still while a profile opens (about 1.3 seconds with a password in a walk on a busy machine); the main button says Opening the profile first | qTox opens a profile on the main thread, key derivation and the core start included; moving that off it changes Nexus and Profile beyond this stage | a later stage |
| Replies, edits, deletions and reactions sent from the desktop | msgV3 on the desktop changes the protocol | owner |

### Desktop stage 5: every screen, the keyboard and the release checks

Done in the desktop client on 13.11.2026, for the desktop's own release (v0.2.47).

- **The pass.** Every screen of stages 1 to 4 was walked by a script of the test build (AirWalk,
  built only with KHANDAQ_SCREENSHOT_HOOK) at 1440 by 900, 1920 by 1080 and the window's least size,
  in both themes, in English, Russian, Arabic, Chinese and German: 690 screens, on fresh copies of
  the made-up test profiles in a sandbox with the network only to 127.0.0.1. For each screen it
  writes into the log every control Tab reaches, in order, with what a screen reader says, its
  tooltip and how many pixels its focus ring changes, and every label or button cut short, widget
  squeezed under its least size, widget outside its parent and overlap. German has a translation
  file but none of the Air strings, so its Air screens are in English; the longest complete
  translation is Russian (1.09 of the English characters, Arabic 1.05).
- **Window sizes, each a named constant with its reason beside it.** The start window is 560 by
  640 and at least 400 high on a short screen (`loginscreen.cpp`). The main window is at least 775
  wide with the list and a conversation side by side, or as wide as the Air band needs for the pills
  it shows, whichever is more (with Requests and In transit: 867 in English, 849 in Russian, 841 in
  Arabic, 820 in Chinese), and at least 480 high; the list alone, or a window that holds Settings or You, at least 420 high; a
  conversation in a window of its own at least 720 by 420 (`widget.cpp`). The command line is up to
  560 wide (`airwidgets.cpp`). tokens.json has a size group, but build.py writes it into the iOS and
  Android sources as well, so a window size there would change files of clients that have shipped;
  the sizes stay in the desktop's code.
- **A narrow pane keeps its words.** A row of Settings puts its control under the words when the
  pane is too narrow for both; a menu field narrows to its chevron and a few letters; the full
  commit under About is cut at its end but copied whole and shown in the tooltip. The old form of
  the call devices keeps the width its grid of labels and lists needs, and the pane scrolls
  sideways. In a conversation the tray's messages take the room that the transcript, the rows not
  sent and the field leave them, and scroll, so none of them is squeezed; the line under the field
  keeps the height of its words (Arabic stands taller than the caption's line); the hours of the
  last day beside the strip in the header go on to a second line.
- **The keyboard.** Tab follows each screen as it reads and comes back to where it started. While
  New contact, New group or a dossier is open over the list or the conversation, what it covers is
  out of the Tab chain, and the focus goes back to where it was when the panel folds away. Scroll
  areas do not take Tab themselves; the transcript does, with a ring at its edge, and is "Messages"
  to a screen reader; the field is named as its placeholder. Rows a list makes afresh (members,
  people to invite, files of a dossier, blocked keys, hidden members, the tray's messages) take
  their place where the list stands in the order, not at the end of the window. A control that
  takes the focus inside a scrolled pane comes into view with its ring: Qt's own call scrolled a
  right-to-left pane the wrong way, so the desktop counts the bar from the right there. The list
  brings the row its cursor stands on back into view when Tab comes to it. The start of the stage
  had 28 controls whose focus did not show and 19 without a spoken name; the end has none of either.
- **Volume.** A copy of the test profile with 311 made-up contacts,
  10 337 messages and one chat of 5 000 (desktop-s5-volume.py; the source is not written) was opened
  with no network at display scale 2, three times by each of three builds in turn: this stage's, the
  stage's starting build and HEAD. The main window shows after 2.7 s, against 39.4 s for the starting
  build and 30.3 s for HEAD. At a start the old list of qTox, kept hidden under the Air list, sorted
  and laid out all its rows again after each contact's name came in (13 375 of the 16 808 samples of
  the main thread); it now sorts once for the changes of one pass of the event loop, and what reads
  its layout sorts first. Each query of the history waits on a semaphore instead of looking every
  10 ms, and the queue of a chat is read in one wait instead of four. Most of what is left of the
  start is the conversation form made for each contact. The chat of 5 000 messages opens in 56 ms to
  a settled transcript (HEAD 46 ms, with 318 items in its scene against 575; these are medians, the
  runs of both builds range from 43 to 61 ms); a step of scrolling the
  list takes 1.5 to 2 ms on this busy Mac (HEAD 1 to 1.4 ms); the memory footprint is 590 MB against
  646 MB for HEAD.
- **Motion.** The main window was walked twice in the test build, saving the window every 40 ms:
  once with full motion (KHANDAQ_SHOT_FULL_MOTION, a test build only) and once as this Mac asks,
  with Reduce motion on (the setting stays as it is). With full motion the dossier unfolds over the
  conversation in about 0.4 s and New contact drops from the band in about 0.45 s (reveal, 440 ms),
  a section of Settings slides in about 0.25 s (layout, 280 ms) and the theme cross-fades in about
  0.2 s (state, 200 ms). With reduced
  motion nothing moves: a panel is there in under 0.1 s, a section changes in under 0.15 s and the
  theme fades in at most 120 ms. A window standing still paints nothing but the blinking cursor of
  a focused field. The list refreshes its times every 30 seconds; a refresh that moves no row used
  to slide every row to where it already stood, 19 frames in 0.3 s, and now paints the list once.
  The start window moves as in stage 4.
- **Opening a .tox while a profile is open** does what iOS does: it asks once, then logs out, shows
  the file's name and ID, and moves it in. The verb is now the phones' Move (ru «Перенести»). Two
  differences stay, as the logic is not changed in this stage: the desktop reads the file before it
  asks, so a file that is no profile is said at once without logging out, and its title is "Import
  a profile?" where iOS says "Import profile".
- **Release checks.** On the final sources, Debug and Release built from scratch pass
  the 50 unit tests, and the Release binary holds none of the test build's strings. GCC 15 with the
  warning set of cmake/warnings (each an error on Windows, where STRICT_OPTIONS is on), with and
  without -O2 and with and without snore, over the changed units and over every unit, finds nothing
  this branch added, after two fixes: a QPointer read twice in the tray, and a member added in stage 4
  that shadowed a local of qTox in Profile. The Qt 5.12 audit finds only the three uses already
  guarded; clang-format leaves the changed lines as they are; lupdate leaves the four .ts files as
  they are, with nothing unfinished; design/check.sh, gen-design-tokens.py --check and the two desktop
  steps of security-checks.yml pass: the Qt forms, and cppcheck with nothing HEAD has not, after a
  guard, two initializers and inline suppressions, each with its reason, on members of local
  aggregate tables. The version is written by hand in several places. Settings > About and the report
  link show git describe of the build, so the tag v0.2.47 has to stand on the release commit before
  CMake runs; osx/info.plist says 1.17.6, windows/qtox.nsi and qtox64.nsi 0.1.0.0 with DisplayVersion
  1.17.5, res/org.khandaq.messenger.appdata.xml 0.1.0-alpha, VERSION 0.2.40 for the .deb,
  web/release-manifest.json v0.2.12, and changelog/releases ends at v0.2.45. qTox's
  tools/update-versions.sh writes only DisplayVersion in the .nsi files, info.plist and qTox's own
  appdata, and needs GNU sed. The Windows build of CI and the Linux build in Docker see no .git (the container gets
  khandaq-desktop alone, and CI checks out one commit without tags), so their About would say Nightly
  unless GIT_DESCRIBE and GIT_VERSION are passed to CMake; this is read from the build scripts, not
  from a build.
- **Release v0.2.47** (coordinator, 13.11.2026) set all of these to 0.2.47 by hand, with the
  release's date in the appdata, and gave both builds their version from git where the checkout is:
  windows-build.yaml reads git describe and the commit on the runner and passes them into the
  container, windows/cross-compile/build.sh and scripts/build-linux-docker.sh hand them to CMake, and
  an empty value removes the cached entry rather than keeping an older build's version.

Deferred and left out on the desktop, stage 5:

| What | Why not now | Where |
| --- | --- | --- |
| German, French and the other old translations have none of the Air strings | they came with qTox; the redesign was translated into the four languages of the phones | after the release |
| Conversations in windows of their own were not walked | the setting is off by default and the walks keep the defaults; the window's least size is set as above | after the release |
| The window stands still while a profile opens, as in stage 4 | qTox opens a profile on the main thread | a later stage |
| The version is written in several places by hand | done by hand for v0.2.47; one script for every place is still to come | after the release |
| About in the Windows and Linux release builds said Nightly | fixed in v0.2.47: the version comes from git on the host | done |
| A conversation form is still made for each contact at a start | making them only when a chat opens changes qTox's main window beyond this stage | a later stage |
| Only macOS was walked | the Windows build (Qt 5.12, MinGW) and the Linux build come from CI at release; here GCC with the CI warning set and the Qt 5.12 audit stand in for them | release |

### Desktop wave 1: pinned chats and the message menu

Built in the desktop client on 30.11.2026, to the shared contract of wave 1 (iOS, Android and the
desktop alike).

- **Pinned chats come first of the list**, over the request cards: Saved Messages, then the chats the
  person pinned (the one pinned last first), then Khandaq Community, pinned by the product; then the
  requests, Online now, Offline and, only for a Saved Messages the person unpinned, Just for you. The
  pinned rows keep the list without a heading of their own. Pin or Unpin opens a row's menu, as in
  Telegram, before Mute notifications and Add to favorites, for a contact and a group alike; Saved
  Messages has a menu of its own with them; Khandaq Community has neither. At most 5 chats, Saved
  Messages and Khandaq Community not counted: the sixth Pin says so in a toast. They are kept with the
  profile (`[GUI] pinnedChats`, by the entry ids of the favorites, and `savedUnpinned`), and a removed
  contact or a group left leaves them. A pinned row wears the pin at the end of its second line in
  ink-2, where an unread count takes its place; Khandaq Community wears none, as before. A row pinned
  or unpinned slides to its place in the layout time, and simply stands there with reduced motion.
- **The menu of a message** (its items, their order and words, the line under it: docs/MESSAGE-MENU.md since
  10.12.2026, which wins where this differs) opens on a right click on a message or a file; a right click elsewhere in
  the transcript keeps the menu of the chat. Its actions, in this order: Reply, Edit (a text of ours
  that may still change), Pin or Unpin, Copy Text (Copy Photo for a picture without words), Forward,
  Delete, Report (someone else's message in a group) and Select. The desktop has no translator, so
  Translate is left out. Quote Selected Text and Copy Link Address, when they apply, stand after a
  separator. The quick reactions stand over the menu, as before. The panel is a sheet (radius 14) on
  the elevation shadow, an icon at the start of each row, Delete in the danger colour. It appears
  from a scale of 0.96 with its opacity in the state time and ease out, and fades in the tap time;
  with reduced motion it only fades. While it is open the bubble has its selected fill (see Bubbles).
- **Pin** keeps one message per chat, on this device (the local store, by the chat and the message's
  time and author). A bar "Pinned Message" over the transcript shows its words; a click brings the
  message into view and lights it, the cross unpins it. A message deleted here takes its pin with it.
- **Copy Text** copies the words selected in the message, or all of them.
- **Forward** asks for the chat in a picker (Saved Messages first, then the contacts and groups by
  their latest activity) and sends each message there, a text under the line "Forwarded from" and its author
  ("A forwarded message" above), a file as a file; the chat opens. A group that takes no message now says why
  in a toast.
- **Delete** asks once. On messages all ours, each with the id the others know it by, it offers
  Delete for Everyone and Delete for Me: for everyone it sends packet 187 to a person and 0x42 to a
  group, as the phones do, and while nobody would get it the deletion waits as an edit does, across
  a restart too. On any other message it deletes on this device only.
- **Select** starts a choice of messages: a mark at the start of each message, a bar under the
  transcript in place of the composer with Forward, Delete and Copy for what every chosen message
  allows; Esc ends it, and so does taking the last one away.
- **The line under the menu**, only on our own messages between two people: two ticks and
  "today at 15:32", "yesterday at 15:32" or "12 Nov at 15:32" once read, the time being when the read
  receipt came to us; else a tick and "delivered at 15:32", else a clock and "sending". A message read before this version says "read" without a time.
  A group and Saved Messages have no line. Since 11.12.2026 the line follows docs/MESSAGE-MENU.md section 3: it
  starts with the mark of the log in its colour and says what it says (one check "sent", two checks delivered, two
  in `mark-seen` read), the time as the bubble writes it.

### Block, on every client

Decided 11.11.2026 for all clients; iOS has it, Android and the desktop follow this contract. Tox has
no block, so it is local: the protocol does not change and the other side is not told.

- **Where:** the dossier of a person, next to Remove. Block asks once; the confirmation states the
  consequence in one sentence ("The contact and the conversation are removed from this device, and
  new requests from this key will not be shown.") and its button is the verb, Block.
- **What it does,** in this order: the 64-character public key goes on this device's block list,
  then the contact is removed through the same path as Remove, local marks included (mute,
  verification date, refused messages, pin). With the key listed first, a request that lands in
  between is already dropped.
- **Requests from a blocked key are never shown:** not in the list, the badge or a notification. The
  client drops such a request as it lands, the way Decline drops one; nothing is sent back.
- **Settings > Privacy > Blocked** lists the keys in groups of four, oldest first, each with Unblock;
  the Privacy row shows how many there are, or "None". Unblock takes the key off the list and says
  "Key unblocked". The contact does not come back by itself: a new request from that key shows again.
- **The list** holds public keys only, 64 hex characters in upper case; a whole 76-character ID or a
  shorter string is not taken. It stays on this device, outside the Tox profile, so an exported
  profile does not carry it. iOS seals it together with the refused messages (AES-GCM, the key in
  this device's keychain): unlike the history, `air-local.json` is not encrypted with the profile. A
  backup restored on another phone loses both, and the store starts a new sealed part there.
- **Groups are out of scope:** NGC peer keys are per group and do not match the friend key.

### Unknown markup, on every client

Decided 12.11.2026 for all clients (stage 3, item 10); iOS has it, and Android since build s3-17.

- **Markup a build does not know** (a message that opens with `[KQ|` and is neither a reply nor a
  mention) shows as the text after the markup; with nothing after it, as the sentence "This message is
  in a form this app cannot show yet". A notification says the same. Plain text that merely contains
  `[KQ` stays as it is.
- **Edits, deletions and reactions** travel as the packets Android builds: 186, 187 and 188 between two
  people, 0x41, 0x42 and 0x43 in a group. A packet of another version, length or kind is dropped,
  never shown. The forward header keeps its mark at the start of the message text, since the other
  clients look for it there; the strings carry only the words.

### Testers' ideas, batch 1, on every client

Decided 20.11.2026 from the testers' «Идеи/Предложения» topic (the list taken is in message 8220);
in 0.2.67 on the clients named in each rule.

- **Privacy switches.** Settings > Privacy has "Send read receipts" on every client and "Show that
  I'm typing" on the phones (the desktop had it), both on by default. With receipts off no read
  receipt goes to anyone, and nothing read meanwhile is owed one later; the receipts of others still
  show. With typing off neither the start nor the end of typing goes. The delivery receipt that
  resends wait for is not a read receipt and is not switched off (Android's `pref_send_read_receipts`).
- **Nothing goes by accident.** A file, a document or a camera shot is shown before it goes, with
  Send and Cancel; Cancel, Back, Esc or a swipe send nothing. The desktop lists the files under "Send
  N files?" with a thumbnail for photos, the name and the size; iOS asks with a sheet that names the
  file and its size, for File and Audio in a chat and File in a group; Android opens the preview for
  camera shots and asks before a document. A media preview has one Send: the round check at its top
  right is gone on iOS. A web address dropped on a desktop conversation goes into the field.
- **"Unread messages."** A conversation that got messages while it was closed opens at a line over
  the first of them, in chats and in groups, on every client. iOS finds it past the first 50 rows,
  TalkBack reads it out, and on the desktop it stays while the conversation is open.
  A conversation that was open but off the screen has the line too, once it is back (01.12.2026,
  inbox #104). The cases and the tests that hold each client to them are in
  `tools/absence/absence_vectors.json`, which `tools/absence/build_absence_vectors.py` writes and
  checks; the letters below are theirs.
  - Left: the conversation in front goes off the screen. On a computer its window is minimised or
    hidden in the tray, the app is hidden or, where the system tells so, the window is on another
    desktop or covered whole; on a phone the app is in the background, the screen is off or another
    screen stands over the conversation. A window that is only inactive, or covered in part, is on
    the screen (c). Two of these at once are one absence. What the log holds, the time, and whether
    the view stands at the end of the log are noted then.
  - Back: it is on the screen again; a window shown while it is still minimised is not. The line is
    put once for an absence. A conversation left for another one is opened from the list, by its
    unread count (j).
  - What counts: the entries that came since the leaving (a), that count as unread (a text, a file
    or a call of someone else, not what we sent from another device: d), and that are dated no
    earlier than two seconds before the leaving (l, m). The date is the one the client counts unread
    by: the receipt, whatever the clock of the sender says (q), also of a private message written
    before the leaving (r2). Of a row of a group's history (r1): the line is there if the client
    shows the catch-up by the time of receipt (Android, and the desktop for a file), and is not if
    it shows it by the time of sending (iOS, and the desktop for a text). An album counts once (e).
  - The line stands over the first of them in the order the log shows them, whatever came first (l),
    and over the whole album when that is an item of one, even one begun before the leaving (e).
    With none, the line and the view stay as they were (h, k).
  - The view goes to the line when it stood at the end of the log, as in a conversation that opens
    with unread messages (a). A person who reads further up, who searched or who jumped there, stays
    where they are (b, i). A log that shows what a search found, or the files alone, takes no line.
  - Catching up: a client that was cut off at the return (it is offline, the computer woke within
    the last minute, or the phone slept at any time since the leaving; on iOS, the system suspended
    the app) gets what it missed after it.
    What comes within 30 seconds of the return is of the absence too (n, o), and a view at the line
    rests there, until the person first touches the conversation: a touch of the screen, the wheel,
    a key that scrolls, the bar, a press in the log, typing, sending, a search, a quote or a date
    followed. From then on the line moves the view no more, and what comes is seen as it comes (p),
    as it is from the start by a client that was not cut off.
  - The next absence counts from its own leaving and takes the line with it (f). A message we send
    takes the view to the end of the log and leaves the line where it is (g).
- **Voice speed.** On the phones a pill on the note that plays goes 1x, 1.5x, 2x and back to 1x,
  written with the decimal sign of the app's language ("1,5x" in Russian). The choice holds for every
  note in the app. The desktop plays at 1x for now.
- **Reaction bar on Android.** Holding a message down shows a bar of reactions over it and one tap
  reacts, as on iOS; it is drawn flat, without a shadow.
- **tox: links.** `tox:<ID>` and `tox://<ID>` (and `khandaq://add?id=<ID>` on iOS) open New contact
  with the ID filled in and checked; nothing goes until the person sends the request. A link opened
  before sign-in or behind the PIN waits until the person is in. On Android a 64-character group key
  goes to Join group, and the ID is no longer written to the log. On macOS links and `.tox` files
  arrive through the system's open event, the one the app starts with included.
- **Language on iOS** is the second row of the first screen of Settings, under Appearance, with the
  same sheet. The iOS build carries only the four languages the app speaks (en, ru, ar, zh): the old
  Antidote translations made iOS take the app for German or French and show system texts in them.
- **A photo at first launch.** The name step has an optional photo tile at the start of the name,
  with the picker and the crop of You. The photo becomes the avatar once the profile exists, so it is
  kept with the profile (on the desktop, encrypted with it); on Android a profile wiped before that
  deletes the waiting photo.
- **Edits.** (When a text may be edited, on every client: docs/MESSAGE-TIME-AND-EDITS.md section 3, since
  10.12.2026, which wins where this differs.) Your own texts can be edited from the long-press menu of a group too,
  as with one person
  (iOS; Android had it). An edit carries at most 1300 bytes of UTF-8, so that it fits one Tox custom
  packet of 1373 bytes after its header (40 bytes between two people, 16 in a group). Android counts
  what is left in the field and refuses past it; iOS brings the editor back with the words and "Too
  long to change: shorten the text, or send it as a new message." A longer edit changes nothing on
  either side. The desktop shows edits and sends none (Desktop stage 3).
- **Android: the background notification** has a row in Settings > Notifications, "Background
  notification", that opens the channel's page in the phone's settings, where it can be hidden;
  messages still arrive, and the note under the row says so.
- **Android: service texts** are in the app's four languages: the call and group video
  notifications and their buttons, the crash screen, and the group lines (created, who can join,
  roles). A group line names the group instead of "#G1"; lines stored in English before show in the
  app's words.
- **Desktop: "Draft: "** and the words stand in the list row of a conversation with words typed and
  not sent (ru «Черновик: »). Drafts stay in memory only, since there is no always-encrypted store
  for them, and an empty field takes the row back to the last message.

## Appearance: themes, chat backgrounds, bubbles, type (task 16)

The owner's task 16: a person chooses how Khandaq looks on every client, and by default it already looks finished
and reads well. Agreed by the owner on 03.12.2026 with four decisions (the last part of this section). The rules
live in `design/system/tokens.json` (`derive`, `separation`, `themes`, `use-role`, `type-scale`, `cascade`), the
reference and its vectors in `tools/appearance/`, the checks in `design/check.sh`; the generated tables "Themes",
"Type uses", "Type scale" and "Font cascade" are under Tokens below. Nothing here changes the wire, the stored
messages or what a message can do.

### Starting point (03.12.2026)

Counted on `origin/master` 7dec5db5d by the patterns of `scripts/check-appearance-literals.py`; generated token
files, tests and vendored code are not counted. The counts are written in `scripts/appearance-literals.json` and
may only fall. Since 04.12.2026 the comments of Android XML are not read, and a hex colour of a layout or a drawable
counts only in an attribute value, where Android reads one: an inbox number in a comment ("#110") read as a colour.
The table below still counts them.

| | Android | iOS | Desktop (macOS, Windows, Linux) |
| --- | --- | --- | --- |
| Tokens | `build.py` writes `kq_colors`, `kq_dimens`, `kq_type` (and `values-ar`), Plex in `res/font` | `build.py` writes `DesignTokens.swift` (`KQColor` by trait, `KQFont` with `UIFontMetrics`) and the yaml of the old roles | `gen-design-tokens.py` writes `airtokens.h` and the `palette.ini` of the old screens |
| Theme choice | System, Light, Dark (`dark_mode_pref`, the activity is recreated) | System, Light, Dark (`ThemePreference`, the session is rebuilt under a cross-fade) | System, Light, Dark (`Settings::ThemeMode`, `AirStyle::apply`, cross-fade) |
| Colour literals | 175 in code, 177 old `R.color`, 502 old `@color` and 172 hex in XML | 59 `UIColor` from numbers, 97 named colours, 215 old theme roles | 46 in code, 166 hex in the old theme files |
| Type literals | 285 text sizes in sp in XML | 76 fonts of a fixed size, which do not follow the system's text size | 1 size in code, 6 in style sheets |
| Message font | the constructor of every `EmojiTextViewLinks` asks the Google Fonts provider for Inter (a blocking call, up to 500 ms uncached); a text bubble then gets Plex back from `AirTranscript.bodyFace`, the 8 old layouts with `m_text` may keep Inter | Plex Sans | Plex Sans, or any system font picked in a dialog |
| Arabic in a message | chosen by the interface language (`values-ar`); otherwise the system's Noto Naskh Arabic UI | chosen by the interface language; otherwise SF Arabic | by script already: the family list Plex Sans, Plex Sans Arabic |
| Largest message text | 48 sp times the system scale, so up to 96 | the system's largest size | any size the dialog allows |
| After a reinstall | settings lost (`allowBackup=false`) | in a device backup only | kept |

IBM Plex Sans has Latin (with Turkish and Central European letters), Cyrillic (with Kazakh and Tatar) and Greek,
and no Arabic. IBM Plex Sans Arabic has Arabic, Persian, Urdu, every haraka and Quranic mark, U+FDFA and U+FDFD,
Arabic-Indic digits, and no Cyrillic, no Greek and no Turkish Ğ, İ, Ş. Both share the Latin metrics (x-height 516,
cap height 698 of 1000).

### One appearance document

Every client keeps a person's appearance as one versioned object; the same object is exported, imported and
backed up, so the clients cannot drift apart.

```json
{
  "format": "khandaq-appearance",
  "version": 1,
  "mode": "system",
  "theme": "air",
  "black": false,
  "custom": null,
  "background": { "kind": "pattern", "pattern": "khatam", "intensity": 0.5, "scale": 1.0, "brightness": 0.0 },
  "chats": { },
  "density": "compact",
  "type": { "message": 1.0, "interface": 1.0, "weight": "regular", "spacing": "normal",
            "families": { "latin": "plex", "arabic": "plex" } }
}
```

- `mode`: `system`, `light` or `dark`, as today. `theme`: an authored theme or `custom`. `black`: the black
  (AMOLED) form of the dark side, for any theme.
- `custom`: `{ "base": "<theme>", "accent", "bubble-own", "bubble-other", "ground" }`, each `#rrggbb` or null,
  for `light` and `dark`; one set given once applies to both sides and is derived per side.
- `background`: the wallpaper of every chat; `chats` maps a chat key (a person's public key or a group's chat
  id, upper case hex, as `docs/NAMES.md` keys them) to a wallpaper of its own ("Chat backgrounds" has every kind
  and its fields).
- `density`: the chat list, `regular` or `compact`. Regular is the row of today on the phones (`row-phone`) and the
  desktop's `row-desk`; Compact is the desktop's `row-desk-compact` and, on the phones, `row-phone-compact`: 56, the
  height of `row-desk`, with the photo at `tile-phone` (40) and the same two lines, the name (`body` at 600) and the
  last message (`label`) (04.12.2026). A row of the phones grows by what its two lines grew over their height at M, at
  the interface size, the system's text size and the line spacing, and never goes below its token, so it never clips
  them (`type-scale.rows`, `derive.TypeScale.row_px`, vectors `"type"` `row_px`): at the largest step, the largest
  interface size at the largest system scale of the vectors (3.12, where the system's own size is above the cap of
  twice the default), Compact is 140.8 and Regular 152.8 at Normal, 152.15 and 164.15 at Relaxed. A client that offers
  the choice writes `compact` into a new profile. A profile without the key reads as what its client drew before the
  choice: `regular` on the phones (Android's `compact_friendlist` was never read, so it is not carried over), the
  desktop's `compactLayout` as it is. So no installation changes its look by itself.
- Unknown keys are kept as they are, so a newer client's data survives an older one; a value out of range is
  clamped on reading, never refused.
- Stored in the profile, with the settings each client keeps for one Tox profile (Android: `TRIFADatabaseGlobalsNew`
  in the encrypted database of the profile, `get_g_opts`/`set_g_opts`; iOS: `ProfileSettings` in the profile's
  database; the desktop: the profile's own settings file, `Settings::savePersonal`), never in the shared
  SharedPreferences, UserDefaults or `khandaq.ini` (03.12.2026). A second private space (task 18) is
  another profile: it keeps an appearance of its own, and nothing of it, its photo least of all, is readable from
  another space. It survives every update. The first commit of stage 2 moves the settings of today into the
  profile: when a profile opens and holds no appearance yet, the old global keys are read once (`dark_mode_pref`,
  `ThemePreference`, `Settings::ThemeMode`, `global_font_size`, `chatMessageFont`, `compactLayout`) and written
  into it, so nothing a person sees changes. Each client tests that two profiles keep different values.
- **The desktop** (stage 2, 03.12.2026): the document is `Appearance/document` of `<profile>.ini`; beside it
  `Appearance/messageFont`, the font chosen in the system's dialog, only while it is not the app's, until stage 4
  makes it the document's `type`. `khandaq.ini` keeps the mode and the message font it held for every profile
  before (`GUI/themeMode`, `Chat/chatMessageFont`), written back as they were read and never changed again: each
  profile from before takes them when it first opens, a new one takes nothing of them. The start window and the
  choice of a profile follow the system's light or dark in the app's font, at the first start as after Log out,
  whatever the profile that was open chose. The interface size (`GUI/interfaceScale`, 100 to 200 %, M to XL or an exact size) stays a
  setting of the computer in `khandaq.ini`: the app reads it before a profile opens, before its first window, so
  that someone who needs larger type reads the sign-in too; one number for the whole app tells nothing of the
  profiles.
- **iOS** (stage 2, 04.12.2026): the document is `ProfileSettings.appearance` in the profile's database. The theme
  this phone kept for everyone (`user-info/theme-preference`, before it the dark switch) stays in UserDefaults as it
  was and is never written again: a profile from before takes it when it first opens, a profile made or imported on
  the phone starts with a document of its own and takes nothing of it. The sign-in and the first launch follow the
  system, at the start as after Log out; the profile's theme is in force before its first screen is built. A theme
  given at launch (`-user-info/theme-preference`, the store screenshots) holds for that run and is not saved. Not
  yet: the PIN screen of a running session is drawn in the profile's theme; it follows the system with the lock
  screen of task 18.
- **Android** (stage 2, 04.12.2026): the document is the row `appearance` of `TRIFADatabaseGlobalsNew`
  (`ProfileAppearance`). `dark_mode_pref` stays in the shared preferences as it was and is never written again: a
  profile from before takes it when it first opens; a profile whose database was not there before (made or moved in
  on the phone) starts as in the system. The sign-in opens the profile's database (`ProfileStore`) and reads its mode
  there, so the main screen is made once, in it; MainActivity takes the database and neither resolves the key nor
  opens it again. When the system brings the main screen back after the process died, MainActivity opens it itself,
  as before, and is made once more when the profile's mode draws it the other way, before anything starts. The
  start screen, the sign-in and the first launch keep the system's mode whatever the default of the app is, and the
  launch screen of Android 12 and later is given back to the system (SET-05). The text size (`global_font_size`)
  moved into the profile with stage 4, as `type.message` (Migration below). Not yet: the app lock's PIN screen of a
  running session is drawn in the profile's mode; it follows the system with the lock screen of task 18.
- **Before a profile is open** (the password or PIN, the launch screen of SET-05, the choice of a profile on the
  desktop, the shared lock screen of task 18) the app follows the system, light or dark, in the default palette
  (Air), whatever a profile chose: these screens never tell which space was opened last, so no appearance of a
  profile is kept outside it, not even its mode. Once the profile opens, its appearance takes over before the
  first frame of the main screen where the platform allows it (iOS, Android), with no flash. While the app lock is
  on, the launch screen of Android 12 and later is the lock's own ground instead, dark in both modes as the lock is
  (task 18, docs/DESIGN-spaces.md 3.3): the lock is a setting of the device, the same for both spaces, so this tells
  nothing of a profile, and a start or the restart of a switch of space goes from the lock to the lock without a
  light frame.
- **The launch screen and the placeholder after it** (18.12.2026, the owner's "a placeholder at the start, so the
  app opens smoothly"): the kit's `bg` of the default palette and the app's tile in the middle, Pine on light and
  Night on dark, from the brand's icon (Handoff/Store/Icon), with no words. On iOS the tile is 120 points at the
  corners of the icon, where iOS leaves the launch screen's picture, and the placeholder shows the same; a spinner
  comes under it only once a start takes more than a second. The first screen comes under a short fade of the
  placeholder (`layout` time, the tile growing a little), which takes no touch and delays nothing; with Reduce
  Motion the two only cross. On Android the tile is 120dp: in the launch screen of Android 12 and later as an icon
  without a ground (inside its circle of 192dp whole), in the launcher's window on older Android and in the main
  screen's waiting picture (`splash_bg`), which fades in the `layout` time once the main screen is set up and simply
  goes with the system's animations off. With the lock on the launch screen keeps the lock's ground, the Night tile
  on it.

### Themes on tokens

A theme is not a list of colours. It is a few seeds; everything else is derived from them and then fitted to the
contrast rules, by `tools/appearance/derive.py`. Authored themes are derived when the tokens are built
(`build.py` fails on any broken rule); a person's own colours run the same steps on the device. Every client ports
the reference and tests itself against `tools/appearance/theme_vectors.json`. Its `auto_ink` vectors fix black or
white on a fill of any colour (rule 6 below, before the fit); Android has the port (`KqContrast`), which `KqDerive`
uses since #880 for the ink of a person's own bubble fills (Your colours). The initials of a placeholder picture move
to this rule on all three clients at once.

| Seed | Set by | Drives |
| --- | --- | --- |
| side: light, dark, black | the mode and the black switch | the Air palette of that side, black grounds for black |
| neutral tint (hue, chroma) | authored themes | the greys: grounds, lines, the other bubble and its plate, the inks (weighted: grounds 1, lines 0.7 to 0.8, inks 0.25 to 0.45) |
| accent | a theme or the person | the own bubble (unless it is given), its plate and selected fill, the seen mark, links inside and outside bubbles, the switch track, the selected tab and item, progress, the caret (`accent`) |
| own and other bubble | a theme or the person | the two fills; their plates, selected fills, inks, meta and links follow |
| ground | a theme or the person | `chat-ground`, the ground of a conversation under any background |

Never seeds and never set by anybody: `live`, `transit`, `danger`, `private`, `focus`, the six tones, the media and
call colours. They keep their meaning in every theme and move only in lightness to hold their rules. Primary
buttons stay ink in every theme: the accent marks what is chosen and what is ours, not what to press.

**Derivation**, all in OKLCH (Björn Ottosson's OKLab, sRGB, D65); a colour out of the sRGB gamut loses chroma, never
hue or lightness:

1. Start from the Air palette of the side in `tokens.json`, with the roles of `derive.roles` (`accent` is the ink
   in Air, `chat-ground` is `bg`).
2. Neutral tint: each grey of `derive.neutral-weight` takes the hue and the chroma times its weight; its lightness
   stays.
3. Black: the grounds of `derive.black-lightness` take a fixed lightness (`bg` and `surface` 0, `raised` 0.14,
   `sunken` 0.18, the other bubble 0.2); the ink stays a step below white, which keeps the smear of an OLED down.
   `line-strong` takes 0.53, the least that keeps its rule, 3:1 as a graphic on every ground (`field-fill` the
   nearest); 0.31 until 20.12.2026 left the borders and rings at 1.2 to 1.6:1 there.
4. Accent: the own bubble is OKLCH(0.935, chroma times 0.24 within 0.015 and 0.045, the accent's hue) on the
   light side, (0.33, times 0.35 within 0.015 and 0.065) dark, lightness 0.27 black; the seen mark is (0.5 light,
   0.74 dark; chroma within 0.08 and 0.13); `accent` is the seed itself.
5. Plates and selected fills are steps of their bubble: a plate 0.03 lighter on a light fill or 0.055 darker on a
   dark one at 0.7 of the chroma, a selected fill 0.055 darker or 0.06 lighter at 1.25.
6. The ink of a bubble is the theme's dark or light ink, whichever stands further from the fill (automatic text
   colour), fitted to 7:1 on the fill, its plate and its selected fill.
7. Meta: the fill's hue at a little more chroma, moved in lightness until it holds 4.5:1 (aimed at 4.6) on the same
   fills, as quiet as the rule allows.
8. Links in a bubble: the accent, underlined, fitted to the ink's 7:1, since a link is message text. Without an
   accent they are the ink, as in Air.
9. Fit: every colour of `derive.fitted` moves in lightness only, the least, until each of its rules holds (three
   rounds, since one ground is another rule's ink). The switch track is the accent at the lightness nearest its
   own that stands 3:1 on the grounds and keeps the white knob at 4.5:1.
10. Check every contrast rule (`contrast` and `derive.contrast`) and every separation rule. Authored: the build
    fails. A person's own colours: warnings.

Air derived without seeds is `tokens.json` exactly; `build.py` checks that too.

**Contrast and separation.** Text keeps the WCAG 2.x ratios `build.py` has always enforced: message ink 7:1, meta,
links, names and the private note 4.5:1, marks 3:1; `accent` 4.5:1 on `bg`, `surface`, `raised`, `sunken` and
`selected`, since it is text when it is a link or a tab's name. Fills against what lies under them are measured as
the eye sees them, by the OKLab distance (a ratio is the wrong measure there: Air's own bubble stands 1.09:1 on its
ground and reads well, because the side and the text carry it):

- each bubble at least 0.03 from `chat-ground` (Air light is 0.033); ours at least 0.03 from theirs; ours at least
  0.03 from the fills that mean something in the log (`private-soft`, `transit-tray`, `danger-soft`);
- the accent and the seen mark at least 0.04 from `live`, `transit`, `danger`, `private` and `focus` in colour
  alone, lightness left out: a dark green and a light green are both green. 0.04 is where Air's own seen mark
  stands from `live`; Emerald and the dark side of Ink were turned (to hues 172 and 249) to keep it;
- on a background, the same rules against the background's darkest and lightest sample after dimming.

**A person's own colours.** The picker offers the accent (8 swatches), the two bubbles and the ground (12 swatches
per side each), and a free colour for each ("Your colours" under "Themes on the clients"). On each change the client derives the palette and shows under the preview, in words and never as a
block:

| Code | When | Words |
| --- | --- | --- |
| `unreadable` | no ink of the theme reaches 4.5:1 on a bubble | "Text on this colour can't be read", and Apply waits for Fix |
| `hard-to-read` | the best ink is below 7:1 | "Text on this colour is hard to read" |
| `blends` | a bubble stands closer than 0.03 to the ground | "Messages blend into the background" |
| `sides` | ours closer than 0.03 to theirs | "Your messages look like theirs" |
| `meaning` | ours closer than 0.03 to a private, waiting or failed message | "Looks like a private message", "Looks like a message on its way" |
| `accent-meaning` | the accent or the seen mark too near a meaning | "Looks like the colour of online", "of on its way", "of an error", "of private" |
| `marks` | a mark, a link or the switch cannot hold its rule on the colour | "Marks on this colour are hard to see" |

Each warning names the person's colour that causes it and offers Fix and Keep. Fix is the nearest colour that clears
every warning of that colour: in lightness for a fill (darker first at each step of 0.004), in hue for the accent
(a degree at a time), so the person's choice moves as little as it can. The words of every code in the four
languages are under "Your colours".

**Black (AMOLED).** A switch "Black background in the dark theme" under the theme list, for every theme. It touches
only the dark side, so "follow the system" keeps working: light by day, black at night.

**Six authored themes**, each with a light and a dark side and the black form (the owner kept all six and their
names). Hues stay clear of the meanings: violet private, amber on its way, red broken, green online. Their colours
are the table "Themes" under Tokens.

| Theme | Idea |
| --- | --- |
| Air (Воздух), the default | today's tokens, untouched: ink controls, the brand teal for ours and the seen mark |
| Sand (Песок) | warm paper, sage for ours |
| Emerald (Изумруд) | the green of the app icon, turned towards teal, away from online |
| Ink (Чернила) | blue-black ink on cool paper |
| Rose (Роза) | dusty rose, away from red and violet |
| High contrast (Контрастная) | the strongest steps, for low vision |

Taken from others: from Telegram a theme as a base and an accent with derived bubbles, a preview before applying,
per-chat backgrounds, pattern intensity, the blur and dim of a photo, a black night form; from WhatsApp a
background that dims itself in the dark theme; from Signal chat colours with automatic text and a reset per chat.
Not taken: themes that set every element by hand (they break contrast and the meanings), animated backgrounds
(battery), translucent bubbles over a background, tails (the owner turned them down, #102). No asset of theirs is
used.

**Choosing, preview, restore.** Settings, Appearance: Mode (System, Light, Dark) as today; Theme as a row of cards,
each a small live conversation drawn by the real bubble component in that theme; the black switch; "Your colours".
A tap previews the theme on the whole Appearance screen and a sample conversation; Apply puts it on with the
existing cross-fade, Cancel goes back. "Restore default appearance" at the bottom puts the whole document back to
Air, System, no background and the default type, after a question.

**Per client.**

- iOS: `KQColor` keeps its names; the generated `dynamic(light:dark:)` becomes a lookup of the active palette
  (`KQPalette.current`) inside the same trait provider, so the call sites stay as they are. The old yaml roles come
  from the palette through `ios-theme-roles.json`. A theme change already rebuilds the session
  (`AppCoordinator.reloadAppearance`), which reads `.cgColor` again.
- Android: resources cannot change at run time, so `build.py` writes theme attributes (`?attr/kqBg` and so on) and
  one `ThemeOverlay.KQ.<theme>.<side>` per authored palette; `@color/kq_*` in XML becomes `?attr/kq*`, and code
  keeps asking `AirUi.color` for a token, which resolves its attribute ("Themes on the clients" below). A person's
  own colours touch the roles drawn in code (bubble fills, inks, meta, plates, the seen mark, the accent, the
  ground), read from `KqPalette`, and on Android 11 and later every role of the resources too ("Colours of the whole
  app", Android). The old `@color` names map to tokens as the iOS roles do, screen by screen, a conversation first.
- Desktop: the two `constexpr` arrays become generated palettes plus a run-time palette in `AirStyle`; `color()`
  reads the active one and `changed()` repaints, as today; `palette.ini` follows the active palette.

### Themes on the clients (stage 2b, 05.12.2026)

What "Themes on tokens" above asks of each client, in the order it is built. Nothing here changes the wire or what a
message can do; the colours of the meanings (`live`, `transit`, `danger`, `private`, `focus`, the tones, media and
calls) stay those of the side in every theme.

**The document.** Read as every stored value: what is not known reads as the default and stays stored.

- `theme`: `air`, `sand`, `emerald`, `ink`, `rose`, `contrast` (the ids of `themes` in tokens.json) or `custom`;
  anything else, or nothing, reads as Air, what every client drew before (no migration).
- `black`: only `true` turns it on; it changes the dark side alone, so "as in the system" stays light by day.
- `custom`: `{"base": <an authored id>, "light": {seeds}, "dark": {seeds}}`, the seeds `accent`, `bubble-own`,
  `bubble-other` and `ground`, each `#rrggbb` (any case) or left out; seeds at the top of `custom` instead of per side
  hold for both sides; the black side takes the dark seeds; a base not known reads as Air. It is read only while
  `theme` is `custom`, and kept when another theme is chosen, so "Your colours" finds them again.
- **The palette in force** is that of the base theme on the side the mode and the system give (light, or dark, or
  black when dark and `black`), with the person's seeds of that side derived over it. The reference is
  `derive.resolve` in `tools/appearance/derive.py`, its vectors `"documents"` in `theme_vectors.json` (the document,
  the system light or dark, then the theme, the base, the side and the seeds); every client reads its document
  through them, and its palettes are the vectors `"authored"` (18: six themes, three sides) to the last digit.
- Before a profile opens the app is Air in the system's mode ("Before a profile is open"); a profile's theme comes in
  where its mode does, before its first screen.

**The order of the work**, a commit per client for each part, each with its tests first:

1. **Palettes at run time, Air only.** The generated tokens become tables of every colour role per theme and side,
   and the screens read the palette in force; with Air in force nothing changes on screen (each client checks every
   role against `authored` air-light, air-dark and air-black, and its snapshots stay).
2. **The six themes and black.** Settings > Appearance: the theme cards, the black switch under them, the preview with
   Apply and Cancel, Restore default appearance.
3. **Your colours** (APP-02): the picker, the derivation on the device (the port of `derive.py`: OKLCH, the gamut,
   the fit, separation, the warnings and their fixes) against the vectors `oklch`, `gamut`, `contrast`, `auto_ink`
   and `custom`, the warnings in words under the preview.

**Per client, the hooks.**

- **iOS.** `build.py` writes `KQPalette` into `DesignTokens.swift`: one table of every colour role per authored theme
  and side, and `KQPalette.current` (the base, the side's overrides, the person's derived roles). `KQColor.x` keeps
  its name and looks the role up in the palette in force inside its trait provider: the traits give light or dark,
  the document gives black, so a change of the system's appearance needs no remake. `ThemeAppearance` sets the
  palette as the profile opens and on Apply, and the session is made again under the cross-fade, as a mode is today
  (`AppCoordinator.reloadAppearance`). The old yaml roles come from the palette through `ios-theme-roles.json`.
- **Android.** `build.py` writes an attribute per colour role (`kq_attrs.xml`, `?attr/kqInk` and so on), sets the Air
  values of each side in the app's themes (`values`, `values-night`), and one `ThemeOverlay.KQ.<Theme>.<Side>` per
  authored palette and side (`kq_palettes.xml`). `KqActivity` puts the overlay of the palette in force on the
  activity's theme before its content view (the hook of the interface size), so every screen is made in it;
  `AirUi.color(context, R.color.kq_*)` resolves the role's attribute from the context's theme, so the code that asks
  for a token keeps its call; the `@color/kq_*` of layouts and drawables become `?attr/kq*` (a generated list, one
  commit, checked by `scripts/check-appearance-literals.py`). A person's colours reach the roles drawn in code
  (`KqPalette`: bubble fills, inks, meta, links, plates, the seen mark, the accent, the ground), and on Android 11 and
  later every role: `KqPalette.apply` lays them over the activity's resources and points the roles at them
  (`KqCustomColours`, "Colours of the whole app", Android). The old `@color`
  names of the screens before Air keep Air's values until those screens move (listed in PARITY APP-01). A choice
  makes the activity again under the cross-fade, as a mode does.
- **Android, the system bars (21.12.2026).** A screen that paints no bars of its own has both on the surface of the
  palette in force, by day with dark buttons: the app's theme says so. Until then it said nothing of the navigation bar,
  and the platform's was black under a light page: sharing, the search over all chats, the log for support, an old
  conference, a contact's old page. The launch screen, a call and the photo viewer keep the platform's bar, and the crop
  of a photo has it in the colour of the row of its tools, dark in both modes. A theme cannot ask Android 8.0 for dark
  buttons, so there the light side keeps the black bar. Android 15 and later draw a window behind both bars, so a screen
  keeps its words and its buttons clear of them itself. The crop of a photo to send did not, until the same day: it was
  uCrop's own screen, which knows no such bars, and its X and its check lay under the clock.
- **Desktop.** `gen-design-tokens.py` writes the 18 palettes into `airtokens.h` next to today's two; `AirStyle` holds
  the palette in force (the base, the side, the person's derived roles), `AirStyle::color()` reads it and `changed()`
  repaints, as a mode does today, and `palette.ini` of the old screens follows it. The window is not made again.

**Settings > Appearance** (every client, in this order): **Mode**, the segment of today (Match system, Light, Dark);
**Theme**, six cards, on a phone in the kit's grid of three to a row (redesign v2); under it **Black background in
the dark theme**;
**Your colours** (part 3); the text settings of stage 4; **Export appearance** and **Import appearance** (stage 5);
at the bottom **Restore default appearance**. From part 2
the segment is named Mode, since Theme names the cards (a screen reader says "Mode: Light"), and the Appearance row
of Settings on the phones shows the name of the theme in use (Air, Sand).

- **A card** is the theme on the side in force: its `chat-ground` with a bubble of theirs and one of ours with the seen
  mark, drawn by the real bubble component at a fixed small size (they follow neither the message size nor the
  interface size, so six fit), and the theme's name under it. Names come from `themes.<id>.names` in tokens.json, in
  the four languages of the app (en, ru, ar, zh), written into each client by `build.py`. The card in force has a
  mark and is said "selected"; each is a button named "Theme: <name>" for screen readers; the row keeps the 44 and
  48 point targets.
- **The card, measured** (pt, dp and px alike): the conversation is `theme-card` (104) wide and `theme-card-height`
  (80) high, its ground clipped to the `card` radius. In it, 8 from its edges, a bubble of theirs at the top, at the
  start of the reading direction, and one of ours 4 under it at the end, each holding "Aa" (a sample of type, not
  translated); ours with the seen mark and no time, beside the words. Right to left the card is the mirror of the
  card left to right: on both phones the sample runs as the interface does there (a right-to-left mark before it),
  as the Latin "Aa" alone ran against it and gave the mark a line of its own, which the card cut (iOS and Android,
  19.12.2026). Both are the real bubble at the default text settings (M, not Heavier, Normal spacing, the
  interface at M, the system's text size left out), drawn at 0.75 of their size and cut by the conversation's edge.
  The name is 4 under it, `label` in `ink-2` (in `ink` at 600 for the marked card),
  centred, on one line, cut with an ellipsis at the end. The mark is a ring of 2 (`stroke.focus`) in the screen's
  `ink`, 2 outside the conversation and round with it; during a preview it is on the card previewed. The cards
  stand in the order of tokens.json, 8 apart; on a phone they stand on the page under their heading, with no card
  under them, as many to a row as fit 8 apart (three on the kit's phone, so 3 x 2, two on a narrow one), the first at
  the side inset, the last at the other, the spare width shared between them, the rows 8 apart (Android since the
  redesign v2, 17.12.2026; they scrolled sideways in one row before); on the desktop the cards wrap to the width of
  the page, 8 apart both ways. The card and its name together are the button.
- **Preview.** A tap on another card draws the whole Appearance screen, its cards, its text preview and its controls
  in that theme, and shows a bar at the bottom: **Apply** (the primary button) and **Cancel**. Apply writes `theme`
  and remakes the app under the cross-fade; Cancel, Back, leaving the screen or the app going to the background put
  the theme in force back. Nothing is written until Apply. The mode and the black switch apply at once, as the mode
  does today, and keep a preview that is open.
- **The preview, in detail.** The bar is pinned to the bottom of the Appearance screen over the safe area, on
  `raised`, Cancel (a plain button) at the start and Apply (the primary ink button) at the end; the screen's scroll
  gets the bar's height under its last row, so the bar covers nothing. A phone may make the app again in the
  previewed palette under the cross-fade, as a mode is today, and come back to Appearance with the bar; Cancel then
  makes it again in the theme in force. The desktop repaints the window, as a mode does. A tap on the card in force
  during a preview is Cancel; a tap on a third card previews that one. Back is the screen's own back (the back
  button and the swipe on iOS, Back on Android); on the desktop leaving the Appearance page, closing the settings,
  or hiding or minimising the window is Cancel, losing focus is not. Apply writes the authored id into `theme`;
  `custom` stays as it was, so "Your colours" finds it again.
- **Black background in the dark theme** is a switch: on writes `black` true, off writes false. On the light side
  nothing on screen changes, the cards included, since they show the side in force.
- **Restore default appearance** asks first: "Restore default appearance?", "The theme, your colours, the chat
  backgrounds and the text settings go back to how Khandaq looks at first.", Restore and Cancel. It writes what a new
  profile starts with (System, Air, no black, no colours of yours, no background, no background of a chat, their
  photos deleted, the default type, the Compact chat list); keys a newer version wrote that this one does not know
  stay.
- **Restore, in detail.** The row is in the danger style, as Restore default network settings is; the question is
  the platform's own, with Restore as its destructive answer and Cancel. The document becomes the one a new profile
  of that client starts with, plus every key at its top that this version does not know, as it was: `mode`, `theme`,
  `black`, `custom`, `background`, `chats`, `density` and `type`, with whatever `type` held, are the new profile's or
  gone. On the desktop the interface size stays (a setting of the computer) and the message font chosen in the
  system's dialog (`Appearance/messageFont`) goes. An open preview is cancelled first; the app is then made again
  under the cross-fade where what it draws changed, and comes back to Appearance.

The words of part 2 (the Arabic and Chinese ones wait for proof-reading with the theme names, PARITY APP-01; "Theme",
"Cancel" and the Restore words of each client stay where a client already has them):

| | en | ru | ar | zh |
| --- | --- | --- | --- | --- |
| The segment | Mode | Режим | الوضع | 模式 |
| The cards | Theme | Тема | السمة | 主题 |
| A card, said | Theme: %1 | Тема: %1 | السمة: %1 | 主题：%1 |
| The switch | Black background in the dark theme | Чёрный фон в тёмной теме | خلفية سوداء في السمة الداكنة | 深色主题使用纯黑背景 |
| The bar | Apply | Применить | تطبيق | 应用 |
| The row | Restore default appearance | Сбросить оформление | استعادة المظهر الافتراضي | 恢复默认外观 |
| The question | Restore default appearance? | Сбросить оформление? | استعادة المظهر الافتراضي؟ | 恢复默认外观？ |
| Its text | The theme, your colours, the chat backgrounds and the text settings go back to how Khandaq looks at first. | Тема, ваши цвета, фоны чатов и настройки текста станут такими, как в самом начале. | ستعود السمة وألوانك وخلفيات المحادثات وإعدادات النص إلى مظهر Khandaq الأول. | 主题、你的颜色、聊天背景和文字设置将恢复为 Khandaq 最初的样子。 |
| Its answer | Restore | Сбросить | استعادة | 恢复 |

**Your colours** (part 3, APP-02, 05.12.2026). A row of Appearance under the black switch, "Your colours", with
"On" as its value while `theme` is `custom`; it opens a screen of its own (pushed on the phones; on the desktop a
page of Settings in place of Appearance, with Back to it). Top to bottom:

- **The preview**: the conversation of the text settings (stage 4, the real bubbles) in the palette the colours being
  chosen make, on the side being edited; under it the warnings in words.
- **Light and Dark**, a segment: the side being edited, at first the side in force (black edits the dark seeds). It
  changes what the preview and the swatches show, not the mode.
- **Accent** (8 swatches), **Your messages**, **Their messages**, **Chat background** (12 each): every group starts
  with "Theme's", the colour of the base theme (no seed of that side), then its swatches, then "Other colour". The
  swatches are `derive.swatches` (the table "Themes" under Tokens): each derives with no warning over every authored
  theme on its side, and a swatch is the pair of its light and dark colours at one hue. The accent has 8, not 12:
  the meanings leave four bands of hue, and distinct colours that never warn beat a round number. The chosen one has
  the ring of the cards. Task 56 adds two groups after Chat background, **Menu and headers** and **Screen
  background**, each as these ("Colours of the whole app").
- **Reset colours** at the bottom: every group back to "Theme's".
- The bar of part 2, **Apply** and **Cancel**, from the first change on.

The rules of the screen:

- The base is the theme in force when the screen opens: its authored theme, or the base of `custom` while `theme` is
  `custom`. What the screen starts with is `custom` as stored, when its base is that theme; otherwise nothing.
- A swatch writes both sides: its light colour into `custom.light`, its dark colour into `custom.dark` (the accent the
  same colour into both). "Other colour" writes the side being edited only: the system's picker without alpha where
  there is one (iOS `UIColorPickerViewController`, the desktop's `QColorDialog`), on Android a sheet of its own with
  hue, colour and lightness (OKLCH) and a `#rrggbb` field. "Theme's" takes the seed of that group out of both sides.
- On each change the client derives the palette of both sides on the device (the port of `derive.py`: OKLCH, the
  gamut, the fit, separation, the warnings and their fixes) and shows the warnings of both, the colour first and the
  side when only one has it: "Your messages, dark: Text on this colour is hard to read". Each has Fix (the seed of that
  side becomes `fix`) and Keep (the warning goes until that colour changes). While `unreadable` stands on either
  side, Apply is not available and says why.
- Nothing is written until Apply. Apply writes `theme` `custom` and `custom` as `{"base", "light": {...}, "dark": {...}}`
  with only the seeds chosen and both sides always present (no seeds at the top), and remakes the app under the
  cross-fade. Cancel, Back, leaving the screen and the app going to the background leave the document as it was.
- The palette in force while `theme` is `custom` is the base's palette with the derived roles laid over it; on Android
  8 to 10 they reach the roles drawn in code (`KqPalette`) and the rest of a screen stays the base's, on Android 11 and
  later they reach every role of a screen ("Colours of the whole app", Android).
- In Appearance, while `theme` is `custom`, no card has the ring; a card previews and applies its theme as in part 2,
  and `custom` stays, so the screen finds the colours again. The card of the base is no exception: it previews the
  authored theme without the person's colours, and Apply writes its id.

The rules of the screen in detail (05.12.2026, every client):

- **The sides.** The segment says the words of the Mode's Light and Dark. A warning names its side by the same word,
  in lower case where the script has case ("Your messages, dark: ...", "Ваши сообщения, тёмная: ..."). The dark side
  is derived as it will be drawn: on the black side while the document's `black` is on, else on the dark side; its
  warnings and its preview are those of that side.
- **The warnings.** A warning with the same code and seed on both sides is one line, "%1: %2"; its Fix gives each side
  its own `fix`, and its Keep holds for both. A warning whose `fix` is null has no Fix. `unreadable` has Fix only: a
  Keep would hide a warning that still holds Apply. While Apply waits, "Fix the warning first" stands in the bar before
  it and is its description for a screen reader.
- **Apply, Cancel and leaving.** Cancel puts the colours back to what the screen opened with and stays on it; the bar
  goes. Apply writes, the bar goes, and the screen stays, now in the palette in force, which changes under the
  cross-fade. Back (and on the desktop another section of Settings) goes back to Appearance and writes nothing. The
  app going to the background (on the desktop the window hidden or minimised) is Cancel, as in part 2: the changes
  go, the screen stays.
- **What Apply keeps.** The keys of `custom` and of its sides that are not seeds stay as a newer version wrote them;
  the seeds at the top of `custom` and the seeds not chosen go; `base` is always written.
- **The swatches, drawn.** A swatch is a circle of `size.chip` (32) in its colour on the side edited, with the ring of
  the cards when it is the one chosen. "Theme's" and "Other colour" are pills as high as a chip, each with a dot of
  its colour ("Other colour" a plus until it holds one). The ring stands on "Theme's" while the side edited has no
  seed of the group, on the swatch whose colour on that side is the seed, and on "Other colour" otherwise. A swatch is
  said by its `#rrggbb` on the side edited.
- **Back, on the desktop.** A plain button at the start of the page, over its title; the phones use their own
  navigation back.
- **Other colour on Android.** A sheet from below: a sample of the colour, Hue (0 to 360), Colour (the OKLCH chroma,
  0 to 0.37) and Lightness (0 to 1) as sliders, and a `#rrggbb` field in step with them; it starts at the group's
  colour on the side edited, Apply writes that side, Cancel nothing. A chroma out of the sRGB gamut is cut as
  `from_oklch` cuts it.
- **The Appearance row** of Settings on the phones shows "Your colours" (the word of the row) while `theme` is
  `custom`, never the name of the base, whose colours are not the ones in force.

The words of part 3 (the Arabic and Chinese ones wait for proof-reading, as those of part 2):

| | en | ru | ar | zh |
| --- | --- | --- | --- | --- |
| The row and the screen | Your colours | Ваши цвета | ألوانك | 你的颜色 |
| The row, on | On | Вкл. | مُفعّلة | 开 |
| Back (the desktop) | Back | Назад | رجوع | 返回 |
| The segment (the Mode's words) | Light | Светлая | فاتح | 浅色 |
| | Dark | Тёмная | داكن | 深色 |
| The side in a warning | light | светлая | فاتح | 浅色 |
| | dark | тёмная | داكن | 深色 |
| Groups | Accent | Акцент | لون التمييز | 强调色 |
| | Your messages | Ваши сообщения | رسائلك | 你的消息 |
| | Their messages | Чужие сообщения | رسائلهم | 对方的消息 |
| | Chat background | Фон чата | خلفية المحادثة | 聊天背景 |
| A choice | Theme's | Как в теме | من السمة | 主题默认 |
| | Other colour | Другой цвет | لون آخر | 其他颜色 |
| The button | Reset colours | Сбросить цвета | إعادة تعيين الألوان | 重置颜色 |
| A warning, said | %1: %2 | %1: %2 | %1: %2 | %1：%2 |
| | %1, %2: %3 | %1, %2: %3 | %1، %2: %3 | %1，%2：%3 |
| Its buttons | Fix | Исправить | إصلاح | 修正 |
| | Keep | Оставить | إبقاء | 保留 |
| Apply waits | Fix the warning first | Сначала исправьте предупреждение | أصلح التحذير أولًا | 请先修正警告 |
| `unreadable` | Text on this colour can't be read | Текст на этом цвете не прочитать | لا يمكن قراءة النص على هذا اللون | 此颜色上的文字无法阅读 |
| `hard-to-read` | Text on this colour is hard to read | Текст на этом цвете читается с трудом | يصعب قراءة النص على هذا اللون | 此颜色上的文字难以阅读 |
| `blends` | Messages blend into the background | Сообщения сливаются с фоном | تختلط الرسائل بالخلفية | 消息与背景融为一体 |
| `sides` | Your messages look like theirs | Ваши сообщения похожи на чужие | رسائلك تشبه رسائلهم | 你的消息看起来像对方的 |
| `meaning`, private | Looks like a private message | Похоже на личное сообщение | يشبه رسالة خاصة | 看起来像私密消息 |
| `meaning`, on its way | Looks like a message on its way | Похоже на сообщение в пути | يشبه رسالة في الطريق | 看起来像正在发送的消息 |
| `meaning`, failed | Looks like a message that was not sent | Похоже на неотправленное сообщение | يشبه رسالة لم تُرسل | 看起来像未发送的消息 |
| `accent-meaning`, live | Looks like the colour of online | Похоже на цвет «в сети» | يشبه لون «متصل» | 看起来像“在线”的颜色 |
| `accent-meaning`, transit | Looks like the colour of a message on its way | Похоже на цвет сообщения в пути | يشبه لون رسالة في الطريق | 看起来像发送中消息的颜色 |
| `accent-meaning`, danger | Looks like the colour of an error | Похоже на цвет ошибки | يشبه لون الخطأ | 看起来像错误的颜色 |
| `accent-meaning`, private | Looks like the colour of a private message | Похоже на цвет личного сообщения | يشبه لون رسالة خاصة | 看起来像私密消息的颜色 |
| `accent-meaning`, focus | Looks like the colour of the keyboard focus | Похоже на цвет фокуса клавиатуры | يشبه لون تركيز لوحة المفاتيح | 看起来像键盘焦点的颜色 |
| `marks` | Marks on this colour are hard to see | Отметки на этом цвете плохо видны | يصعب رؤية العلامات على هذا اللون | 此颜色上的标记难以看清 |
| Other colour on Android (its own sheet; iOS and the desktop use the system's picker) | Hue | Оттенок | التدرج | 色相 |
| | Colour | Насыщенность | التشبع | 色度 |
| | Lightness | Яркость | السطوع | 亮度 |
| | #rrggbb (the field's placeholder) | #rrggbb | #rrggbb | #rrggbb |

The words of a meaning follow the token the warning stands `against` (`private-soft` or `private`, `transit-tray` or
`transit`, `danger-soft` or `danger`, `live`, `focus`).

**Tests of part 3 per client.** The port against the vectors `oklch`, `gamut`, `contrast`, `auto_ink`, `custom` (every
colour within `tolerance`, the warnings with their code, seed, token, against and fix) and `swatches` (exactly); the
document written by Apply read back as `documents` reads it; a swatch writing both sides and "Other colour" one; Fix,
Keep and Apply waiting on `unreadable`; Cancel writing nothing; the palette in force of `custom` equal to the vector's;
snapshots or grabs of the screen in English and Arabic, light and dark, at a warning.

**Tests per client.** The palettes against `authored`; the document against `documents`; the palette in force
following the mode, the system and black; the choice written into the profile and two profiles keeping different
themes (as the mode); the preview writing nothing until Apply and Cancel putting the theme back; Restore; snapshots or
grabs of Appearance and of a conversation in each theme on each side (iOS `SettingsScreensSnapshotTest`, the desktop
offscreen grabs, Android native renders), in English and Arabic.

**Performance.** The budget of "Performance" below: a theme switch at most the time of today's mode switch plus 10 %,
measured on each client on one build, a mode switch against a theme switch (part 1 was not measured before it, and
both take the same path); the palette in force is a table look-up, never derived per draw; a person's colours are
derived once per choice and per side.

### Chat backgrounds

A conversation can stand on a wallpaper instead of its plain ground (stage 3, 05.12.2026). A wallpaper is one of:

| Kind | What | Size | Source |
| --- | --- | --- | --- |
| None | the ground of the theme, `chat-ground` (with Your colours, the person's ground): what every client draws today | 0 | the palette |
| Gradient | from the ground at the top to a stop of the ground's own lightness in the hue of our bubble, linear down the view or radial from its top middle | 0 | the palette |
| Pattern | a tile of our set repeated over the ground, in the pattern ink | 0.1 to 0.6 KB each | `tools/appearance/patterns.py` |
| Solid colour | a colour of its own, for one chat only (for all chats it is "Chat background" of Your colours) | 0 | a colour |
| Your photo | from the system picker | up to 1.5 MB, on this device only | the person |

The set is nine patterns, in this order: **Islamic geometry** khatam (eight-pointed stars, the {8/2} star point to
point on a square lattice, the crosses between them), honeycomb (the hexagonal tiling, a smaller hexagon in each
cell), zellij (the octagons and squares of the 4.8.8 tiling); **geometric** dots, lines, arcs; **soft** aurora
(three tinted shapes) and dunes (layered waves); and **Khandaq**, the link mark scattered on a tile. Names in the
four languages are `backgrounds.names` in tokens.json. No picture ships with the app, the whole set is 3.5 KB of
numbers (`tools/appearance/patterns.json`), and nothing in it shows a person or a living being; the app suggests
no photo, a person's own is theirs. The six-pointed star of the first plan is left out: many read it as the emblem
of one faith and one state, and nobody should meet it by default; the honeycomb takes its place.

**The document.** `background` is the wallpaper of every chat; `chats` maps a chat key (a person's public key or a
group's chat id, upper case hex as `docs/NAMES.md` keys them; a stored key matches in any case) to a wallpaper of its
own, which wins. An entry is `{"kind", ...}`: `none`; `gradient` with `gradient` (`linear` or `radial`) and
`brightness`; `pattern` with `pattern` (an id of the set), `intensity`, `scale` and `brightness`; `solid` with
`colour` (`{"light", "dark"}`, each `#rrggbb`, or one `#rrggbb` for both; a side without a well formed colour takes
the other's) and `brightness`; `photo` with `photo` (the file's id, 16 lower case hex digits), `dim`
(`{"light", "dark"}`, a number for both), `blur` and `samples` (below). Read as every stored value: a kind not known,
a solid without its colour, a pattern not in the set and a photo without a well formed id read as none; a number
is clamped to its range (`backgrounds.ranges`) and a missing one takes its default (`backgrounds.defaults`: intensity
0.5, aurora's own 0.4 (`pattern-intensity`), scale 1, brightness 0, dim 0 light and 0.35 dark, blur 0); a chat's entry that is not an object is passed over;
`{"kind": "none"}` for a chat is the plain ground there whatever every chat has. A photo whose file is not on this
device (a restored backup, a moved profile) also draws as none, and its entry stays. The reference is
`derive.resolve_background`, its vectors `backgrounds.documents` in `theme_vectors.json`. With no `background` and no
`chats`, which is every document before stage 3, nothing changes on screen. Apply writes an entry with the fields of
its kind only: the known fields of another kind go, and every key of the entry this version does not know stays, as
in `custom` (05.12.2026). A client that does not offer a kind yet (Solid colour and Your photo before parts 2 and 3)
still reads it by the vectors: it draws a solid as its ground and a photo as none, and marks no tile for it.

**How it is drawn**, under the log and never moving with it; the header, the band, the tray and the field keep their
grounds, and every text of the log stays on opaque bubbles and on `service-plate`, so no text pair changes:

- The ground is `chat-ground` of the palette in force, so a theme and Your colours reach every wallpaper; its
  OKLCH lightness moves by `brightness` (minus 0.2 to plus 0.2). A solid colour for a chat takes the place of
  `chat-ground` in that chat, under the same rules.
- A pattern tile is `unit` (48) points, dp or px wide per tile unit at scale 1 (0.75 to 1.5). Its strokes
  (`stroke`, 1.25 points wide at every scale, round caps and joins) and dots (which grow with the scale) are drawn
  once at full opacity into the tile, clipped to it, the neighbouring tiles' strokes that reach into it included,
  and the tile is laid over the ground in `ink-3` at an alpha of 0.04 plus 0.16 times the intensity, so where
  strokes cross nothing grows darker. The first tile's top left corner is the top left corner of the conversation's
  view, in either direction. Each client draws it once at the screen's scale with its own path API (Core Graphics,
  `Canvas` and `Path`, `QPainterPath`) and repeats it (`UIColor(patternImage:)`, a `BitmapShader` with `REPEAT`, a
  textured `QBrush`). Aurora's shapes are elliptical radial fades, linear from `bubble-own` or `mark-seen` (the
  colours with a hue in every theme) at half of that alpha (the soft share, as the waves) in their middle to nothing
  at their edge; dunes fill under each
  wave, a path through its value every `draw.wave-step` (4) points, dp or px across the view and straight down to
  the bottom corners, in `ink-3` at half of that alpha, so the waves stack. Both are drawn once per view size.
- A gradient goes from the ground to the ground's own lightness in the hue of `bubble-own` (of `accent` when our
  bubble has next to no colour) at a chroma of 0.03, less 0.005 at a time until both bubbles stand apart from it
  (`derive.gradient_stops`, vectors `backgrounds.gradients`). Linear: the ground at the top of the view, the stop at
  its bottom. Radial: the ground at `draw.radial-centre` (the top middle) to the stop at `draw.radial-radius` (0.9)
  of the view's height from it, the stop beyond. A ground of lightness 0 (the black side) has no gradient: it stays
  black.
- A photo is aspect-filled and centred, never stretched; on the desktop it is cut again from the stored file when
  the window changes size. Over it lies `chat-ground` at the alpha of `dim` of the side drawn, so a photo fades
  towards the ground of the conversation by day and by night.
- The corners of a picture in a bubble (a photo, a video, an album, a map) are masked, never
  painted (06.12.2026): the picture is clipped to the bubble's outline (iOS a mask or `cornerRadius` with
  `masksToBounds`; Android, whose `Outline` cannot clip four different radii, the corners cleared out of the
  bubble's own hardware layer, so the work is done when its content changes and not at every frame of a scroll;
  the desktop `QPainter::setClipPath`), so whatever wallpaper lies under
  the log shows through at the corner. Over a pattern, a gradient or a photo no client lays a corner in the colour of
  `chat-ground` or of any ground: there such a corner shows as an arc. Where the log stands on a flat ground (none,
  or a solid colour) a client may lay that ground's own colour, as drawn (its brightness included), at the corners
  instead of a mask, since the pixels are the same and a mask costs an offscreen pass; only while nothing else (a
  lit or selected row, a highlight) lies under the bubble's corners. Each client's tests read a corner pixel of a
  picture bubble over a photo wallpaper: it is the wallpaper's, not a ground's.

**Readable over any wallpaper.** Both bubbles must stand the separation of `blends` (0.03 in OKLab) from every
colour the wallpaper shows (`derive.background_samples`): the ground; a tile pattern's mean, its ink at the alpha
times the share of the tile it covers (`coverage` in `patterns.json`, measured once by `patterns.py`; the strokes
cover their share over the scale, the dots the same share), since a stroke is thinner than any text and no bubble
stands on one alone; aurora's colours at `draw.blob-mean` (a third, the mean of a linear fade) of its soft alpha; the
dunes where all four stack; the two stops of a gradient; a photo's two samples under the veil of its dim. The samples of a photo are the mean colours of its darkest and its lightest 5 % by OKLab lightness, taken once
from the stored picture and kept in its entry (`samples`, two `#rrggbb`; taken again when missing). When the
bubbles blend, the client moves the person's setting the least that clears it (`derive.fit_background`, vectors
`backgrounds.fit`): the brightness back towards 0 first (0.02 at a time), then a pattern's intensity down (0.05) or a
photo's dim on the side drawn up (0.05, to 0.6). The screen says what moved, "Intensity moved to 35% so messages
stand out", with Set back, which keeps the person's value and the warning "Messages blend into the background".
When nothing more can move, that warning stays; a solid colour keeps the colour the person chose and its warning
offers Fix, the fix of a `ground` seed of Your colours. These are warnings, never a block.

The fit runs on the screen only, never when a conversation draws: a conversation draws the entry as it is written,
or Set back would mean nothing. The entry holds one brightness and one intensity for both sides, so the screen fits
the light side and the night side in force (dark, or black when `black` is true) at once, `derive.fit_both`, vectors
`backgrounds.fit_both`: a shared setting moves until the bubbles stand apart on both, the brightness first; a photo's
dim moves on each side by itself. What the screen previews is what Apply writes: the moved value, or after Set back
the person's own. The line and the warnings name the side that forced them when only one did ("Intensity moved to
40% so messages stand out in the dark theme"; the black side is said as the dark theme). When the fit moved two
settings, each has its line, in the order they moved, and a single Set back on the first puts back all of them.
Opening the screen fits nothing: the entry as written is shown, with "Messages blend into the background" (by side)
when it does. A later change of the theme, of Your colours or of black fits
nothing again; the screen shows the warning when it is next opened.

**Your photo.** It comes through the system picker (no gallery permission on iOS and Android). While the screen is
open the client holds the picture: it turns it upright by its orientation, scales it so that its longer side is at
most the screen's longer side and never above 2560 px, applies the blur (0 to 24, photos only), and at Apply encodes
it as JPEG at quality 85, lower by 5 down to 60 and then 10 % smaller at a time until it is at most 1.5 MB. Nothing
of the original file is kept: no metadata (no place, no date, no camera), no original. Blur is set before Apply;
to change it later the person chooses the photo again. The file is `<id>.jpg` in a folder `wallpapers` of the
profile's private storage, never readable from another profile, excluded from system backups. A photo whose entry is
gone is deleted: when another wallpaper or "Reset for this chat" replaces it, when the chat is deleted, by Restore
default appearance, and at each opening of the profile for any file no entry names. In detail (part 3, 06.12.2026),
with the reference in `tools/appearance/derive.py` and its vectors `backgrounds.photo` in `theme_vectors.json`:

- **The picker.** iOS `PHPickerViewController` (images only, one, no Photos permission; the item's file is read at
  once, a Live Photo as its still); Android `Intent.ACTION_OPEN_DOCUMENT` with `image/*`, as the avatar already does
  (no `READ_MEDIA_IMAGES` is asked for this, no persisted grant is kept); the desktop the system's open dialog
  (`QFileDialog`) with the formats `QImageReader` reads. Cancelling the picker changes nothing. A file that does not
  decode, or decodes to nothing, says **This picture could not be opened** in the screen's line, and the screen stays
  as it was. An animated picture gives its first frame; a picture with transparency is laid on white first (a JPEG
  has none); a wide-gamut picture is converted to sRGB.
- **Orientation and size.** The picture is decoded already at about the size it is kept at, never whole at a camera's
  full size: iOS `CGImageSourceCreateThumbnailAtIndex` with `kCGImageSourceCreateThumbnailWithTransform`, Android
  `ImageDecoder` with a target size (API 28 and up) or `BitmapFactory` with `inSampleSize` and `ExifInterface` below,
  the desktop `QImageReader` with `setAutoTransform(true)` and `setScaledSize`. The kept size is
  `derive.photo_size`: upright by the EXIF orientation (5 to 8 swap the sides; any other value is 1), the longer side
  at most the screen's longer side in pixels (the screen the window is on, on the desktop) and never above
  `photo.longest-side`, never enlarged, each side rounded half up (vectors `photo.sizes`). Where the platform's
  decoder reads a format only whole (Qt's PNG reader on the desktop), the client reads the picture's size from the
  file's header first and refuses one above `photo.most-source-pixels` (64 Mi pixels, 256 MiB decoded) with "This
  picture could not be opened" (`derive.photo_too_large`, vectors `photo.sources`); a decoder that reads at a smaller
  size takes any picture. The decoding, the blur and the encoding run off the main thread; the photo's tile shows a
  progress ring meanwhile. Where the platform cannot convert a wide-gamut picture to sRGB (the desktop on Qt before
  5.14, which Windows builds with), the pixels are taken as sRGB: such a photo shows somewhat duller, nothing else
  changes (its ICC profile is dropped either way), and PARITY says so.
- **Blur.** A Gaussian whose standard deviation is `blur` thousandths of the picture's longer side
  (`derive.blur_sigma`, `photo.blur-per-mille`; vectors `photo.blurs`), so a blur looks the same on every screen and
  on the preview as on the stored picture; three box passes that approximate it are as good. The edges are clamped
  (the border pixels extend), never faded into black or transparent (iOS `clampedToExtent` before `CIGaussianBlur`).
  While the screen is open the client keeps the scaled picture and one blurred preview of it, at most two bitmaps,
  dropped when the screen goes; a conversation keeps one, as "Performance" says. The Blur slider is there only for a
  photo chosen on this screen and not yet applied; once the photo is written (the screen opened with it, or Apply
  just wrote it) the line **To change the blur, choose the photo again** stands in its place.
- **The JPEG.** Apply tries `derive.jpeg_attempts` in order and writes the first that is at most `photo.most-bytes`:
  quality 85 to 60 by 5 at the kept size, then at 60 each side times `photo.shrink` (0.9, rounded half up) while the
  longer side stays at least `photo.least-side` (640); the last is written whatever its size (vectors
  `photo.attempts`). Baseline or progressive, 4:2:0 or finer, as the platform's encoder writes.
- **Nothing but the pixels.** The written file carries only the markers of `photo.markers`: no EXIF and no XMP (APP1),
  no ICC profile (APP2; the pixels are sRGB), no IPTC (APP13), no comment, no other APPn; APP0 is JFIF
  (`derive.jpeg_markers`, `derive.jpeg_is_clean`; vectors `photo.jpegs`, a clean file and one with EXIF, ICC and a
  comment). Each client's tests run this check on the file it wrote from a picture that had EXIF with a place.
- **Its id and its way to the disk.** A new photo gets a new id, 64 random bits from the system's secure generator as
  16 lower case hex digits (iOS `SecRandomCopyBytes`, Android `SecureRandom`, the desktop
  `QRandomGenerator::system()`); a changed Dim keeps the file and its id. Apply writes `<id>.jpg.part`, renames it to
  `<id>.jpg`, writes the document, then sweeps; a crash between them leaves only what the next sweep removes. Apply
  pressed while the blur or the encoding is still running is taken: the bar stays, the tile shows its progress ring,
  and the file, the document and the sweep follow in that order when the work is done (Cancel or leaving meanwhile
  drops the work and writes nothing).
- **Where it lives.** iOS: `wallpapers` in the profile's folder (under Documents, which iTunes file sharing does not
  show), the folder marked `isExcludedFromBackup`, its files at the protection of the profile
  (`completeUntilFirstUserAuthentication`). Android: `wallpapers/<profile>` under `Context.getNoBackupFilesDir()` (`<profile>` the
  space's own id: `main` for the main space, as `main.db`; its public key exists only after Tox starts), the
  app's credential-encrypted storage, outside every cloud backup and device transfer and outside the IOCipher store
  (so the encrypted backup `.kbk`, which copies that store whole, does not carry it; `allowBackup` stays false and
  `data_extraction_rules.xml` as it is). The desktop: `wallpapers/<the profile's public key, upper case hex>` under
  `QStandardPaths::AppLocalDataLocation` (on Windows the local application data, which does not roam), the folder
  excluded from Time Machine on macOS (`CSBackupSetItemExcluded`, sticky); Windows and Linux have no system rule to
  mark. Removing a profile removes its folder. A portable copy keeps `wallpapers` beside its profiles, in its own data
  folder, never in the local application data of the computer it runs on (13.12.2026); at the opening of a profile it
  takes from there the folder an earlier version of it left, its own only (its key, and its owner file naming its
  `.tox` file), moved, or copied when an installed Khandaq has a profile of that file name.
- **The sweep.** One rule for every case: after each write of the document (Apply, Reset for this chat, a chat that
  goes, Restore default appearance) and at each opening of the profile, every name in the folder that is not
  `<id>.jpg` for an id the document names is deleted, a partial `.part`, an upper case spelling or any other file
  included (`derive.photos_to_delete`, vectors `photo.sweeps`). Two entries may name one file (a document from a
  backup); it stays while one does.
- **Dim and the samples.** Dim is one slider for the side in force; the other side keeps its value, and Apply writes
  both. A newly chosen photo starts at the dim of the photo it replaces on that screen, else at the defaults (0 light,
  0.35 dark), and at blur 0 (`derive.photo_entry`, vectors `photo.entries`). The samples come from the picture as it
  will be stored (the scaled, blurred preview), scaled by area to fit `photo.sample-side` (64), as
  `derive.photo_samples` says: by OKLab lightness, a tie in the order of the pixels, the darkest and the lightest 5 %
  (half up, at least one pixel), each the mean of its OKLab coordinates (vectors `photo.samples`, from pixels). They
  are taken again when the blur changes, and kept in the entry at Apply. An entry whose `samples` are not two well
  formed colours (`derive.stored_samples`, vectors `photo.stored`) has them taken again from its file when the screen
  opens, in memory, and written only at Apply. The fit moves a photo's dim per side (`fit_both`) with these samples.
- **A photo entry without its file** draws as none in its scope, a chat's as that chat's plain ground
  (`derive.drawn_background` with the ids of the files present, vectors `photo.drawn`); the row of Appearance and the
  dossier say None for it; the screen opens with None marked and the Your photo tile empty; the entry stays as
  written until the person applies another or resets.
- **The tile.** Before a photo is chosen, or without its file: `sunken` with the `plus` glyph (as on Other colour) in
  `ink-3` in its middle and "Your photo" under it, as the other tiles; a tap opens the picker. With a photo: the picture
  aspect-filled into the tile, blurred and dimmed as the side in force draws it, the label under it; a tap marks it,
  and **Choose another photo** under the controls opens the picker again. Android since the redesign v2 (17.12.2026):
  Your photo is the kit's row on a card of its own under the tiles, the image glyph at its start; before a photo it
  opens the picker (its chevron), with one it is an answer of the choice (its check while chosen), the ring of the
  work at its end.
- **Nothing leaves the device and nothing is logged.** In part 3 a photo never leaves the device: no upload, no share,
  no export (the `.tox` export and the encrypted backup carry neither the files nor, for the `.tox`, the document),
  no clipboard. Logs, crash reports and test output name no path, no file name, no URI, no id and no pixel or sample
  colour: at most the step that failed and a size in bytes or pixels.

**Backups and moving a profile.** The document travels wherever the appearance travels ("Sync between devices"): a
photo leaves the device only in stage 5, when the person ticks "Include my photo" for a file or a backup, never in a
QR code. Until then a backup or a moved profile carries the entries and not the files, and a photo entry without its
file draws as none and stays until the person chooses again. The per-chat map travels only in the profile backup.

**Right to left.** A wallpaper never mirrors: a pattern has no reading direction, the Khandaq mark and a photo are
never mirrored, a radial gradient starts at the top middle. Only the screen around it mirrors.

**Settings.** Appearance gets **Chat wallpaper** under Your colours, its value the wallpaper of every chat, the same
on every client: None, a pattern's name, Gradient, Radial, Solid colour (an entry a newer version wrote), Your photo
(None on a client without photos, which draws it as none). Its screen, top to bottom:

- the preview of the text settings (the real bubbles) over the wallpaper being chosen, on the side in force;
- the line of what the fit moved, with Set back, and the warnings, as under Your colours;
- the wallpapers as tiles, each drawn as it will be, in the order of the kinds above: None, Gradient, Radial, the
  nine patterns, Solid colour (a chat's screen only), Your photo (it opens the picker; with a photo chosen, its tile
  shows it and Choose another photo comes under the controls); a name stands under its tile in two lines at most,
  broken between words and never hyphenated, and a row of tiles is as tall as its tallest (follow-ups, 09.12.2026:
  in one line Somali's "Godadka shinnida" and Albanian's "Ngjyrë e njëtrajtshme" were cut; measured in every
  language of the set, no word is wider than a tile);
- between tiles the settings carry over: the brightness across the gradients, the patterns and the solid colour, the
  intensity and the scale across the patterns (a person who dimmed one pattern finds the next one dim, and every
  tile shows them);
  a tile starts at the defaults only when nothing was set before it. Tiles carry and draw the values the sliders
  show: the fitted ones, or the person's after Set back (`derive.carry_settings` and `derive.tile_entry`, vectors
  `backgrounds.carry`);
- the settings of the one chosen: a pattern Intensity, Scale and Brightness; a gradient Brightness; a photo Dim (of
  the side in force) and, before Apply, Blur; a solid colour (for a chat) the ground swatches of Your colours (a
  swatch is its light and dark colour, written for both sides), Other colour (the system's picker as under Your
  colours, written for the side in force only) and Brightness; its tile shows the chat's own solid colour, else
  the ground swatch at `backgrounds.defaults.solid-hue` (60, a sand); vectors `backgrounds.carry`. A slider moves by the steps of `backgrounds.steps`, which are those of the fit
  (intensity and dim 0.05, scale 0.05, brightness 0.02, blur 1), and shows its value at the row's end as a whole
  percent in the percent format of the app's language, as the rows of the text size already do on every client
  (English "35%", Russian "35 %", Arabic "٣٥٪"): intensity, scale and dim, and brightness signed as a percent of
  lightness ("+4%", "0%", "-20%"); dim a whole percent as intensity; blur a whole number in the app's digits with no
  unit ("12", "١٢"), since it is thousandths of the picture's longer side; the fit's line says its values the same
  way;
- the bar of part 2, Apply and Cancel, from the first change on; nothing is written until Apply, and Cancel, Back,
  leaving the screen and the app going to the background put back what the screen opened with.

A chat's menu and its dossier get **Wallpaper**: the same screen for that chat, titled with the chat's name, with
Solid colour among the tiles and **Reset for this chat** at the bottom (the chat's entry goes, it draws the
wallpaper of every chat again). Restore default appearance removes `background` and `chats` and deletes every
photo, as part 2 says.

**A wallpaper for one chat, in detail** (part 2, 06.12.2026):

- The chat's key is the person's public key or the group's chat id, upper case hex. The conversation draws
  `derive.resolve_background(document, key)`: the chat's entry, else the wallpaper of every chat. Only a person and
  a group have Wallpaper: Saved Messages (neither, with no key of a contact), the private messages with a member of
  a group and the old conferences have no Wallpaper and no entry, and draw the wallpaper of every chat. Nor has a
  group the device has left, where a client still shows it: leaving took its entry, and a new one would outlive it.
- Where Wallpaper is (06.12.2026; in the menu of a chat's row on every client, after Add to favorites, since
  docs/MESSAGE-MENU.md section 5 of 10.12.2026): on Android in the conversation's overflow menu after the log
  filters and before Mute notifications; on iOS, whose conversation has no overflow menu (its title opens the
  dossier), in the menu of
  the chat's row in the list after Pin and before Mute notifications (on the iPad too); on the desktop in the menu of
  the chat's row in the list, after Pin, Mute and Favourite; in the dossier right after Notifications: a row right under it where
  Notifications is a row (the person's dossier on Android), else a plate or a section of its own after that of
  Notifications (the group's dossier on Android, the desktop's dossier). Back from the chat's screen returns where
  it was opened from, the conversation or the dossier.
- The Solid colour's choice (06.12.2026): the ring is on a swatch when the colour of both sides equals that
  swatch's light and dark colour (as hex, case ignored), else on Other colour. Other colour opens on the colour of
  the side in force (the sand of `solid-hue` while the chat has no solid colour) and writes only that side; the other
  side keeps what it had. Apply writes `colour` always as `{"light", "dark"}`. A solid colour that blends with a
  bubble gets one warning row per side it blends on, and that row's Fix sets the colour of its side to the fix
  `derive.fit_both` gives for it (`warnings[].fix` by side); the other side stays.
- The chat's screen opens on what the chat draws: its own entry, or the wallpaper of every chat (then Reset for this
  chat is not shown); the fit and the bar work as on the screen of every chat. Apply writes the chat's entry
  (`derive.write_chat_background`): under the key in upper case, any other spelling of the same key gone, the fields
  of its kind only and the unknown keys of the entry kept (`derive.write_entry`); the screen of every chat writes
  `background` the same way (`derive.write_background`) and never touches `chats`. Vectors `backgrounds.writes`.
- Reset for this chat acts at once, without a question (choosing again is as easy): every spelling of the key leaves
  `chats` (`derive.reset_chat_background`, vectors `backgrounds.resets`), the screen stays and shows the wallpaper of
  every chat, the bar goes. It is plain, not in the danger style: nothing is lost that the screen cannot give back.
- The dossier's row **Wallpaper** says the chat's own wallpaper by the names of the row of Appearance, or **Same as
  all chats** when it has none.
- When a chat goes (a contact removed, a group deleted, a group left, as each client already does them), its entry
  goes with it; clearing a chat's history keeps its wallpaper.

**The order of the work**, a commit per client for each part, each with its tests first:

1. **Wallpapers for every chat:** the document's `background` read through the vectors (`resolve_background` ported
   whole, `chats` included, while this part draws only `background`), none, gradients and the nine patterns drawn
   from generated tables (build.py writes the geometry, the names and the constants of `backgrounds` per client),
   the fit, and the screen without photos.
2. **A wallpaper for one chat:** `chats`, Wallpaper in the chat's menu and dossier, Solid colour, Reset for this
   chat, a deleted chat taking its entry with it; aurora's own default and soft share (06.12.2026); the gradients
   against `backgrounds.gradients_by_brightness`.
3. **Your photo:** the picker, the picture's way to its file, the samples, Dim and Blur, the storage, the sweep and
   the backups as above, in the detail of 06.12.2026.

**Tests per client.** The geometry against `patterns.json` (each point within 0.0001); `backgrounds.documents`,
`gradients` and `inks` (within `tolerance`), `fit` (what is drawn, what moved, the warnings); the tile drawn once and
repeated (one bitmap per pattern, scale and screen scale, two kept at most); grabs or snapshots of a conversation on
each wallpaper in light, dark and black, in English and Arabic (the wallpaper layer the same in both); the scope (a
chat's entry wins, Reset for this chat, deleting a chat; `backgrounds.writes` and `resets` exactly; a solid colour per
side; `gradients_by_brightness` within `tolerance`); a photo's way (its longer side, its size under 1.5 MB, no
metadata left, the samples), its folder, the sweep and Restore deleting it; part 3 against `backgrounds.photo` whole
(sizes, attempts, blurs, samples, stored, drawn, sweeps, entries, jpegs), the file a client wrote from a picture with
EXIF and a place passing `jpeg_is_clean`, its folder out of backups, and no path, id or pixel in what it logs. Performance is that of "Performance"
below: no work per row, nothing at rest.

The words of stage 3 (the Arabic and Chinese ones wait for proof-reading, as those of stage 2b; the names of the
patterns are in tokens.json):

| | en | ru | ar | zh |
| --- | --- | --- | --- | --- |
| The row and its screen | Chat wallpaper | Обои чата | خلفية الدردشة | 聊天壁纸 |
| The chat's menu and dossier | Wallpaper | Обои | الخلفية | 壁纸 |
| Tiles | None | Нет | بلا | 无 |
| | Gradient | Градиент | تدرّج | 渐变 |
| | Radial | Радиальный | شعاعي | 径向 |
| | Your photo | Ваше фото | صورتك | 你的照片 |
| | Solid colour | Сплошной цвет | لون واحد | 纯色 |
| A photo chosen | Choose another photo | Выбрать другое фото | اختر صورة أخرى | 选择其他照片 |
| A picture that does not open | This picture could not be opened | Не удалось открыть это изображение | تعذّر فتح هذه الصورة | 无法打开此图片 |
| Settings | Intensity | Насыщенность | الكثافة | 强度 |
| | Scale | Масштаб | الحجم | 缩放 |
| | Brightness | Яркость | السطوع | 亮度 |
| | Dim | Затемнение | التعتيم | 调暗 |
| | Blur | Размытие | التمويه | 模糊 |
| Blur after Apply | To change the blur, choose the photo again | Чтобы изменить размытие, выберите фото снова | لتغيير التمويه، اختر الصورة مجددًا | 如需更改模糊，请重新选择照片 |
| What the fit moved | %1 moved to %2 so messages stand out | %1: %2, чтобы сообщения не сливались с фоном | تغيّر %1 إلى %2 لتبقى الرسائل واضحة | %1 已调整为 %2，使消息更清晰 |
| | %1 moved to %2 so messages stand out in the light theme | %1: %2, чтобы сообщения не сливались с фоном в светлой теме | تغيّر %1 إلى %2 لتبقى الرسائل واضحة في السمة الفاتحة | %1 已调整为 %2，使浅色主题中的消息更清晰 |
| | %1 moved to %2 so messages stand out in the dark theme | %1: %2, чтобы сообщения не сливались с фоном в тёмной теме | تغيّر %1 إلى %2 لتبقى الرسائل واضحة في السمة الداكنة | %1 已调整为 %2，使深色主题中的消息更清晰 |
| The warning by side | Messages blend into the background in the light theme | Сообщения сливаются с фоном в светлой теме | تختلط الرسائل بالخلفية في السمة الفاتحة | 浅色主题中的消息与背景融为一体 |
| | Messages blend into the background in the dark theme | Сообщения сливаются с фоном в тёмной теме | تختلط الرسائل بالخلفية في السمة الداكنة | 深色主题中的消息与背景融为一体 |
| Its button | Set back | Вернуть | إرجاع | 恢复原值 |
| A chat's own | Reset for this chat | Сбросить для этого чата | إعادة تعيين لهذه الدردشة | 重置此聊天 |
| The dossier, none of its own | Same as all chats | Как у всех чатов | مثل كل الدردشات | 与所有聊天相同 |

### Bubbles in a theme

The bubble contract of #102 ("Bubbles: the conversation on every client" above) stands: sides, width, runs,
corners, gaps, padding, the order inside, quotes, forwards, reactions, days, the menu and the light. This task adds:

- Every colour of a conversation from the active palette: fills, inks, links, meta, plates, selected fills,
  reaction chips, the seen mark, the media plates. The literals that still draw parts of a conversation go first:
  iOS `ChatReactionPopup` (the menu and the reaction bar in `BubbleView.swift`) and `MediaSendPreviewController`;
  Android `ChatBubbleUiHelper` (`tg_bubble_*`), `ChatColors` (peer colours become the six tones by the FNV rule all
  clients use) and `ChatFileBubbleHelper`; desktop `filetransferwidget.cpp` and `airlocationcard.cpp`.
- Your bubble colours with automatic text, the warnings and the separation rules above.
- Formatting: links in the bubble's link colour, underlined; a mention at weight 600 in the ink; bold at 600 (the
  bundle has no 700); code on the bubble's plate in Plex Mono. Emoji stay the system's colour emoji at the text
  size; a large emoji follows #102 and the message size.
- Time and statuses stay caption with tabular figures and scale with the message size.

### Typography

The seven roles of `tokens.json` stay the scale. A client asks for a use, not a size: `use-role` names the role,
the weight and which size setting scales it (the table "Type uses" under Tokens). Message text, the composer, names
and quotes in a bubble, its time and the large emoji follow the message size, so what you type looks like what you
send; everything else follows the interface size.

**A role's line height is a minimum.** A line with a taller face (Arabic with marks, Nastaliq, CJK) grows to that
face's natural height. At 16 px Plex Sans asks 20.8, Plex Sans Arabic 24.0 (its marks still fit 22), Noto Naskh
Arabic 27.2, SF Arabic 21.0, Noto Nastaliq Urdu 40.0. iOS sets no fixed line height, so its lines grow; Android
grows by `fallbackLineSpacing` (on from target 28); the desktop's `AirLabel` takes the larger of the role's line and
the natural line of the faces in the label. No letter spacing on any role (it breaks Arabic joining); message text
is never justified (no kashida).

**Fonts compared.** Measured from the files: coverage from `cmap`, the line from `hhea`; the samples are drawn from
each file alone (`fonts-arabic.png`, `fonts-scripts.png`, `fonts-cascade.png` in the task's record). The five fonts
marked "measured only" were downloaded with the owner's permission (03.12.2026) to be measured and are not in the
repository.

| Font | Licence | File | Latin with tr, pl, cz | Cyrillic | Arabic, harakat, Quranic marks, U+FDFA, U+FDFD | Persian, Urdu | Line at 16 px | Verdict |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| IBM Plex Sans 3.005 | OFL 1.1 | 196 KB | full | full, with kk and tt | none | none | 20.8 | in every client: Latin, Cyrillic, Greek |
| IBM Plex Sans Arabic 1.005 | OFL 1.1 | 231 KB | 34 of 63, no Ğ İ Ş | none | all | all | 24.0 | in every client: Arabic, the same design |
| Noto Naskh Arabic 2.021 | OFL 1.1 | 155 KB unhinted (241 KB hinted) | digits only | none | all | all | 27.2 | the "Naskh" choice for Arabic, iOS and desktop |
| Noto Sans Arabic 2.013 | OFL 1.1 | 139 KB unhinted | digits only | none | all | all | 33.8 | measured only: the same job as Plex Sans Arabic with a far taller line |
| Tajawal 1.700 | OFL 1.1 | 59 KB | 34 of 63 | none | letters and harakat; no Quranic marks, no U+FDFA, U+FDFD | 1 of 16 Persian letters, no Urdu | 19.2 | measured only: no Quranic marks, no Persian |
| Cairo 3.130 (variable) | OFL 1.1 | 585 KB | 61 of 63 | none | 2 of 36 Quranic marks, no U+FDFA, U+FDFD | all | 30.0 | measured only: no Quranic marks, large |
| Vazirmatn 33.003 | OFL 1.1 | 120 KB | full | none | 9 of 36 Quranic marks, no U+FDFA, U+FDFD | all | 25.0 | measured only: made for Persian |
| Amiri 1.002 | OFL 1.1 | 599 KB | 61 of 63 | none | all | all | 28.1 (Windows clip 44.2) | measured only: classical, for religious text, heavy |
| Inter 4 | OFL 1.1 | 171 KB | full | full | none | none | 19.4 | not added: no Arabic, proportional digits |
| Roboto | Apache 2.0 | 299 KB | full | full | none | none | 18.8 | Android's system face |
| SF Arabic | Apple, system only | | | | all but U+FDFB, U+FDFD | all | 21.0 | the iOS and macOS fallback |
| Noto Nastaliq Urdu | OFL 1.1 | 892 KB | none | none | 11 of 36 Quranic marks | all | 40.0 | Apple's system face for Urdu |

Plex Sans with Plex Sans Arabic stays the default: already in every client, one design across Latin, Cyrillic
and Arabic, every Quranic mark, tabular digits. For Arabic a person may choose "System" (0 bytes) or "Naskh" (Noto
Naskh Arabic, Regular and SemiBold, 309 KB, in every client; Android too since 05.12.2026: AOSP falls back to Noto
Naskh Arabic, but a maker's build has its own Arabic face, so the system's is not Naskh there). Naskh applies to
message text, where religious text is read; the interface stays Plex. CJK, Indic, Thai and other scripts stay the
system's: their fonts weigh 5 to 20 MB.

**The face of a character is chosen by its script, not by the interface language.** It is the first face of the
chain that has the character (`cascade` in `tokens.json`, the table "Font cascade" under Tokens); the interface
language only orders the first two faces, which decides the height of an empty line and the caret. An interface
in a language of the Arabic script (`cascade.arabic-first`: Arabic, Persian, Urdu, Pashto, Punjabi in Shahmukhi,
Sindhi, Uyghur) puts Plex Sans Arabic first, then Plex Sans, so Cyrillic and Turkish letters come from Plex Sans
instead of the system. A combining mark stays in the face of its letter. A person who chooses the
system's face for Latin and Cyrillic (`type.families.latin` "system") gets the chains of `cascade.latin-system`:
`ui`, the system's interface face (SF Pro, Roboto, the desktop's), first in every interface language, then the faces
of their choice for Arabic, so that no Latin comes from Plex Sans Arabic (04.12.2026). The reference counts Latin,
Greek and Cyrillic for `ui` and no Arabic, true of SF Pro and Roboto; the interface face of a desktop may draw Arabic
(Segoe UI, DejaVu Sans), so the desktop gives each run of Arabic script the faces of the choice for Arabic
(`AirStyle::arabicRuns`, `Text::setArabicFamilies`), and the vectors hold there too, whatever that face draws. The
choice of a face is for people's words, as Naskh is; our own words stay Plex. The vectors are `latin-system` in
`script_runs.json`.

**Our own words in Sindhi take Naskh** (09.12.2026, `cascade.naskh-first`). IBM Plex Sans Arabic has the Sindhi kaf
(U+06AA, the k of nearly every Sindhi word) without any joined form and the Sindhi noon (U+06BB) without its initial
and medial forms, so a Sindhi interface drawn in it breaks its words apart; Noto Naskh Arabic, which every client
carries, joins every Sindhi letter (measured with HarfBuzz on the files of `design/system/fonts`). An interface in a
language of `naskh-first` draws our own words with the choice naskh, its `arabic-first` chain: Noto Naskh Arabic,
then Plex Sans Arabic for Latin and digits. People's words keep the person's choice in every language: Sindhi in a
message drawn with Plex breaks as it did before, and the choices Naskh and System join it. The vectors are `own` in
`script_runs.json` (`script_runs_check.own_arabic`). Urdu, Punjabi in Shahmukhi and Uyghur stay in Plex Sans
Arabic, which joins every letter they write in the middle of a word (the noon ghunna U+06BA, which it does not join
before a letter, ends a word in both).

What each client draws in Naskh in a Sindhi interface:
- iOS: every face that takes no choice of the person (`KQFont.ownArabic`): our words, and with them names, quotes and
  the composer, which take the default; message text keeps the person's choice. Noto Naskh Arabic has Regular and
  SemiBold only: a weight of 500 takes Regular.
- The desktop: the chains of `AirStyle::font` for our words (`AirStyle::ownArabic`); people's words keep the person's
  choice; on Qt 5.12 (Windows) the substitution table puts Naskh first.
- Android: the times, the edited mark and the forward line, which the cascade draws (`KqType.ownFace`). The labels,
  buttons and titles keep the type styles of `values/` and so the system's Arabic face: a style holds one font, and
  the same styles draw people's names and previews, which a Naskh style turned into Roboto for Latin and made a row
  of the chat list a third taller. The system's Arabic face of Android 13 joins every Sindhi letter; the faces of
  other makers were not seen.

| Client | How |
| --- | --- |
| iOS | `UIFontDescriptor` with `.cascadeList` in `KQFont`, for every role and weight |
| Android 10 and later | `Typeface.CustomFallbackBuilder`, one typeface per weight and order, built once; a `LayoutInflater` factory and `KqType.apply` put it on views |
| Android 8 and 9 | Plex Sans, then the system; in messages, quotes and names a span puts Plex Sans Arabic on Arabic runs |
| Desktop | as today: `setFamilies` in the chain's order (the substitution table on Qt 5.12) |

`tools/appearance/script_runs.json` holds texts with the face that must draw each piece: ar with ru and en, Turkish
names in an Arabic interface, Kazakh, Persian with ZWNJ, Urdu, Quranic marks, U+FDFA, Arabic-Indic digits, a mark
after a Latin letter, Greek, Han, Hebrew, Devanagari, emoji. `script_runs_check.py` checks them against the cmaps of
the files in `design/system/fonts`; the clients assert the same pieces (iOS from the fonts of the CoreText runs, the
desktop from the `QRawFont` of each glyph run, Android from its chains and its spans). Arabic specifics: the
direction of a paragraph by its first strong letter (as now); the digits of the interface's language only in our words
(CNT-10), never in what people wrote.

### Font settings

| Setting | Choices | Default |
| --- | --- | --- |
| Message size | XS 87.5 %, S 93.75 %, M 100 %, L 112.5 %, XL 125 %; a fine slider 80 to 200 % in steps of 5 % | M |
| Interface size | the same presets; fine 85 to 150 % on the phones, 85 to 200 % on the desktop (10.12.2026, PARITY-settings.md "Interface size") | M |
| Weight | Regular or Heavier (400 to 500, 500 to 600, 600 stays) | Regular; the system's bold text turns Heavier on |
| Line spacing | Compact 1.25, Normal 1.375 (today's body), Relaxed 1.5; other roles in proportion | Normal |
| Font per script | Latin and Cyrillic: Plex or System; Arabic: Plex, Naskh or System | Plex |
| Chat list | Regular or Compact | Compact for a new profile; what it shows today for one that exists |

A live preview on the same screen: a short conversation with Arabic with marks, Russian and English, a quote, a
time and the statuses, drawn by the real bubble component. Since 19.12.2026 every line but one is in the language of
the interface, everyday words with no greeting of a faith: Amina's line alone is Arabic with its marks in every
language, the sample of that script and of its face, and nothing of another script follows it in its bubble; our
answer quoting it and our next message are the words of the site's chat scene ("Fine, thanks!", "And remind me how
much water to take"), in each of the 37 languages from the translation memory, the same on iOS and Android. Before,
a greeting with an English tail and lines that mixed English and Russian stood there in every language.
"Default" puts the section back. These rows stand in
Appearance, beside the theme and the background that share the preview; text formatting and smileys stand in
Chats (03.12.2026).

- **Sizes.** A size is a preset or a number of the fine slider; a number is kept in its range and taken to the
  nearest of the presets and the slider's 5 % steps (XS and S are not on those steps), a preset at an equal
  distance, otherwise the larger (04.12.2026). The reference is `derive.TypeScale` in `tools/appearance/derive.py`;
  every client tests against its vectors, `"type"` in `theme_vectors.json`: sizes exactly, pixels within 0.01.
- **Lines.** A role's line grows with its size and with the line spacing in the proportion of the chosen ratio to
  Normal (the body line on the phones, 22 at 16, is Normal itself); it stays a minimum, so a taller face grows it.
- **Limits.** Message text is its role at M (16 px on the phones, 14.5 on the desktop) times the message size times
  the system's text scale, and never above 48 (Android today reaches 96), unless the system's scale alone draws the
  role larger: then never above that, so the message size never makes a use smaller than the system's text size does
  (05.12.2026). Every use of the message size follows the rule (the composer, names, quotes, times). At the largest
  system scale of the vectors, 3.12, the body is 49.92 and keeps it; iOS 26 draws the body at 45 at its largest
  accessibility size (2.81 times), under the clamp, and Android (fontScale at most 2) and the desktop never reach it,
  so for them the clamp stays 48. The largest size with the largest system scale (2.0 times 3.12 on iOS, times 2.0 on
  Android) is the clamp itself: the vectors hold it, and each client keeps one snapshot of a conversation there, with
  a quote, a reply, the time and statuses and the composer, none of them cut. From an effective 1.3 the accessibility
  layout of #102 takes over (the whole column, no tile column). The interface is each role times its size times the
  system scale, at most twice its default, unless the system's scale alone draws the role larger: then never above
  that, so the interface size never cuts a role below what the system's text size gives it (the lead, 05.12.2026; iOS
  26 draws the body 2.81 times at its largest accessibility size, Android's fontScale is at most 2); controls keep
  their 44 and 48 point targets; glyphs keep their size and the Large Content Viewer of iOS stays. Times, counters and
  meta never wrap inside themselves and never get cut: they take the next line. Tested at both ends of every range,
  left to right and right to left.
- **iOS** (04.12.2026): `type` of the profile's document holds `message`, `weight` and `spacing`; message text is the
  body role at its size and weight times the system's text size, at most 48 or the system's own size of it
  (`KQTypeScale.messageFont`). The line at Normal is the face's own, as before; Compact and Relaxed multiply it by
  their ratio to Normal. The system's Bold Text turns Heavier on by itself and leaves the saved choice as it is. A
  choice makes the interface again, as a new theme does. The exact size is a stepper of 5 % steps beside the five
  presets. The app carries Noto Naskh Arabic, Regular and SemiBold, with its OFL beside them (`build.py` copies a font
  of `cascade.optional` that names iOS and registers it in `UIAppFonts`). "Font per script" sets `type.families`:
  Latin and Cyrillic Plex or System, Arabic Plex, Naskh or System, each named in full by VoiceOver; message text takes
  them (`KQFont.chain`, `latin-system` of the cascade), our own words, the quote's name and the times stay Plex. `ui`
  is the system font of the weight with the faces of the chain in its cascade list. "Chat list", Regular or Compact,
  sets `density`; a profile made or imported on the phone starts Compact, one without the key reads as Regular. The
  row is at least `KQTypeScale.rowPoints` of its token at the system's text size (68 or 56 at the usual size; 140.5 or
  128.5 at iOS 26's largest, where the body is 2.81 times and its own size is above the cap of twice the default), its
  tile `tile-phone` in both; the compact one keeps 6 points over and under its lines. The uses of the message size
  around message text follow it as the text does (05.12.2026): the composer and its placeholder, the author's name, a
  quote's name and words, the forward line and the time and statuses (`KQTypeScale.font` of a `KQTypeUse`, which
  build.py writes from `use-role`); at M a use is its role as the system scales it, as before, and follows the
  system's text size by itself; another size is exact (the system's own scaling rounds to whole points and would lose
  the 5 % steps), and a new text size of the system makes the session again (`AppCoordinator`). The interface keeps
  its roles. "Interface size" (05.12.2026), XS to XL and an exact size of 85 to 150 % in 5 % steps under the message
  size, sets `type.interface`: every role of `KQFont` (build.py writes it) is its default times the size times the
  system's scale, at most twice its default unless the system draws it larger (`KQTypeScale.rolePoints`), the rows of
  the list grow with it (`AirRowCell.minimumHeight`), and the uses of the message size keep theirs. The sign-in,
  before a profile opens, is at M; the roles of fixed bars (`KQFont.unscaled`) keep their size as their glyphs do.
- **Desktop** (04.12.2026): `type` of the profile's document holds `message`, `weight` and `spacing`
  (`AppearanceDocument::Text`, `Settings::getMessageText`); message text is the body at its size, times the
  interface scale counted in the clamp of 48 screen pixels (`AirStyle::messageFont`), one step heavier with
  Heavier, and its lines Compact or Relaxed in proportion to Normal (`Text::setLineSpacing`). Settings >
  Appearance: XS to XL, an exact size in 5 % steps, Heavier, the line spacing and Default over a preview of the
  log's own entries (`AirTextPreview`); a choice redraws the log at once. "Font per script" sets `type.families`
  (Latin and Cyrillic Plex or System, Arabic Plex, Naskh or System): message text takes the families of the cascade
  (`AirStyle::wordFamilies`), and with the system's Latin the runs of Arabic script take the faces of the choice for
  Arabic (`AirStyle::arabicRunFamilies`), whatever the interface face of the desktop draws. The words around message
  text take the message size as on the phones (08.12.2026): the author's name, a quote's name and words, the forward
  line and the time, each the role `use-role` names times the message size, never above the clamp of message text,
  its line in proportion and Normal whatever the spacing, one step heavier with Heavier, in Plex (`AirStyle::font` of
  an `AirTokens::TypeUse`, which `gen-design-tokens.py` writes from `use-role`); a new size or Heavier reaches the
  entries on screen (`AirLabel::fontChanged`, `AirQuote::fontChanged`), and the placeholder of the composer takes the
  type of what is typed (`ChatTextEdit::changeEvent`). The days and the service lines keep the interface's.
- **Android** (05.12.2026): "Chat list", Regular or Compact, under Settings > Appearance after the theme, sets
  `density` of the profile's document (`ProfileAppearance.chooseDensity`); a profile made or moved in on the phone
  starts Compact, one without the key reads as Regular. A row is at least `KqTypeScale.rowPx` of its token at the
  scale the system's text size gives the body text (68 or 56 dp at the usual size), its tile `tile-phone` in both; the
  compact one keeps 6 dp over and under its lines (`AirAdapter.showDensity`). The list draws itself again when it
  comes back after a choice. "Font per script" sets `type.families` (Latin and Cyrillic Plex or System, Arabic Plex,
  Naskh or System, each named in full by TalkBack): message text takes them (`KqType.messageFace`, `messageScripted`);
  names, quotes and our own words stay Plex. The app carries Noto Naskh Arabic, the files of iOS and the desktop
  (`build.py` copies a font of `cascade.optional` that names Android into `res/font`); "System" is the system's
  fallback, the maker's own Arabic face. With the system's Latin the view takes the system's interface face (no custom
  fallback can put it first) and the runs of Arabic script a span of the face chosen for Arabic, on every version.
  The message size, Heavier and the line spacing (05.12.2026) are `type.message`, `weight` and `spacing` of the
  profile's document, under Settings > Appearance in the order of iOS: "Message size", XS to XL said in full by
  TalkBack and an exact size on the fine slider (80 to 200 % in 5 % steps, its value said as a percentage), and
  "Heavier text"; "Font per script"; "Line spacing", Compact, Normal or Relaxed, with Default, which puts the size,
  the weight, the spacing and the faces back and leaves the chat list (`AirTextSettings`). Message text is the body at
  M as the system's text size draws it times the message size, at most 48 dp (`AirTranscript.textMetrics`), its
  line in proportion to the size and to the spacing over Normal; its emoji grow with the size; Heavier draws it one
  step heavier (`KqType.messageFace`, `KqTypeScale.heavier`). The system's Bold text (Android 12 and later) makes
  every face heavier by itself, so nothing more is asked of it; with the system's Latin, Heavier reaches only the runs
  of Arabic script, as the system's face of a weight is not ours to name. A choice reaches the next bind: the chat
  list draws itself again when it comes back. The older layouts that size message text by the index of the seven
  steps take the one nearest to the profile's size (`KqTypeScale.androidStep`). The row of the seven steps is gone
  from Settings. The words around message text take the message size as on iOS: the author's name, a quote's name
  and words, the forward line, the time and the edited word, the composer and its hint, each the role `use-role` names
  times the message size, at most the clamp of message text, its line in proportion and Normal whatever the spacing,
  one step heavier with Heavier, in Plex (`AirTranscript.useSize`, `useFace`); the composer's emoji take its line.
  "Interface size", XS to XL and an exact size of 85 to 150 % on its slider under the message size, sets
  `type.interface`: every activity of the app is made in the system's text scale times the size, at most twice its
  default unless the system draws it larger (`KqInterfaceSize.fontScale`, `KqActivity`), so every role in sp is as the
  vectors `role_px` say; glyphs and the targets of controls are in dp and keep theirs; the rows of the list grow with
  it (`AirAdapter.rowDp` reads the activity's scale, as the vectors `row_px` say). Message text and its uses stay at
  the system's scale times the message size (`KqInterfaceSize.systemPx`), and so does the layout of a conversation at
  the largest sizes (the tile column, the whole column). A choice makes the activity again under the cross-fade of a
  new theme, never during a call; a profile that opens under an activity made at M makes it again before anything
  starts (`ProfileStore.applyRecreates`); the sign-in and the first launch, before a profile opens, are at M. Default
  puts the interface size back too. Over the message size stands the preview of iOS, its words, times and quote:
  Amina's Arabic with its marks from the other side, our answer quoting it and our next message in the interface's
  language with our mark (19.12.2026; before, English and Russian mixed with the Arabic), drawn by the entries of a
  conversation themselves (`AirTextPreview`, `air_entry_text`, `AirTranscript`) and
  drawn again when a choice of the size, Heavier, the spacing or the faces comes in; TalkBack hears it as one element,
  "Preview".
- **Migration.** Android's seven steps (11, 14, 17, 21, 26, 32, 48 sp) become 80 %, XS, M, XL, 155 %, 190 % and
  200 % (`type-scale.android-steps`): a profile from before whose document holds no message size takes the step of
  `global_font_size` (the index of the size, a value that is none of the seven reads as M) as `type.message` when it
  opens, written into the document unless it is M, and the key is never written again; a profile made or moved in on
  the phone writes M as it opens, so it never takes the phone's step later. The desktop's message font dialog goes: the pixel size of a chosen font
  becomes the nearest message size (by Sizes, against 14.5 px at M), and its family is dropped by design, whatever
  it was ("Times" at 18 px becomes XL in Plex): the faces of message text are ours, chosen per script under "Font
  per script". The key it was kept in (`Appearance/messageFont` of the profile, `Chat/chatMessageFont` of
  khandaq.ini before 0.2.98) is read once and not written again by the profile. The interface scale stays as it
  is. iOS has nothing to migrate.

### Sync between devices

There are no accounts and no servers, and each device has its own Tox ID, so nothing follows a person by itself.
What works:

1. **On the device:** the document survives every update.
2. **A file:** "Export appearance" writes `<name>.khandaq-appearance` (the document, a few KB); "Import" reads it on
   any client, shows the preview and applies it on Apply.
3. **A QR code or a link:** the same document without photos and without the per-chat map, compact JSON in
   base64url in a Khandaq link of the kind `a` (`docs/LINKS.md`). One device shows it, the other scans it with the
   scanner it has for IDs (iOS `QRScannerController`, Android `QrScanActivity`; the desktop shows codes with
   `AirQrCard`, as My QR code, and takes a link pasted or a code read with Scan QR). Stage 5 in detail: "Export and
   import, in detail" below.
4. **The profile backup:** a section "appearance" in the encrypted backup once every client has one (PRF-02, one
   format for all; today Android's `.kbk` only). The per-chat map travels only there, because its keys are the
   people you talk to.
5. **One look everywhere or one per device:** each device keeps its own copy; "the same everywhere" is an import from
   the other device. Your photo never leaves the device unless you tick "Include my photo (N KB)" when exporting a
   file or a backup, and never in a QR code.

Later, not now (the owner, 03.12.2026): automatic sync between your own devices. It means marking a contact as "my
device" on both sides and sending the document to it in a custom lossless packet when it changes; it extends the
protocol of all three clients and their compatibility, and a device marked by mistake could change your look.

### Export and import, in detail

Stage 5 (06.12.2026): items 2, 3 and 5 of "Sync between devices" above; the backup section (item 4) waits until
every client has the encrypted backup of the whole profile (PRF-02), and with it the per-chat map. The reference is
`tools/appearance/exchange.py`, its vectors `tools/appearance/exchange_vectors.json` (`build_exchange_vectors.py`,
checked by `design/check.sh`), the limits `exchange` in `tokens.json`. Every client ports the reading and the
writing and passes the vectors.

**What travels: the look.** The portable keys of the document, as the device reads them (`exchange.look_of`):
`mode`, `theme`, `black`, `custom` (a person's colours as seeds: one set at the top when both sides hold the same,
else a set per side), `background` (the wallpaper of every chat), `density`, `type` (`interface` only where the
document holds it: the phones; the desktop keeps the interface size of the computer out of the document). Never:
the per-chat map (`chats`, whose keys are the people one talks to), any key this version does not know, any derived
colour. A photo wallpaper travels as `{"kind": "photo", "dim", "blur"}` with its picture only when the person ticks
"Include my photo"; else as `{"kind": "photo"}`, which tells the receiver to keep its own wallpaper.

**The file**, `appearance-YYYY-MM-DD.khandaq-appearance` (the date of the export; nothing of the person in the name):
JSON with `"format": "khandaq-appearance"`, `"version": 1` (2 when the theme is `custom` and `custom` holds only the
seeds of the whole app, "Colours of the whole app") and the look, readable, any key order (`exchange.file_bytes`).
"Include my photo (N KB)" is a switch under Export, off each time the screen opens, shown only while the wallpaper of
every chat is a photo whose file is on the device; N is the size of the stored JPEG,
which goes into the key `picture` in standard base64. The stage 3 limits hold: the stored picture is already at most
1.5 MB and clean, and the receiver treats it as a picture from the picker. A whole file is at most
`exchange.file-max-bytes` (2 MiB and 64 KiB: the largest photo in base64 and a look); without a photo it is about
half a KB.

**The link and its QR code.** The look in compact JSON (`exchange.compact_json`: no spaces, keys in the order above,
a key at its default left out but `density` and `type.interface` always written when the look has them, numbers by
`exchange.number_text`: printf "%.4f", trailing zeros and point taken off), its UTF-8 in unpadded base64url, as the
one field of version 1 of the kind `a` in the web form of `docs/LINKS.md`:
`https://khandaq.org/a#1.<payload>.<check>` (`exchange.link_of`; the vectors give the link character for
character). A link never holds a picture (a photo wallpaper as `{"kind": "photo"}`) nor the per-chat map. The QR
code is offered up to `exchange.link-qr-max-chars` (660 characters: version 20 at error correction M, byte mode);
a typical look gives 120 to 420, a person's colours set per side with every text setting about 710. Above it the
code is not offered: **This appearance is too large for a code. Export it as a file.** Copy link is offered whatever
its length.

**Import is untrusted input** (`exchange.read_file`, `exchange.read_link`), in this order, the first that fails
decides:

1. A file above `exchange.file-max-bytes` is refused (`too_large`) before anything is decoded. A link goes through
   `docs/LINKS.md` §4 first (its 2048 characters, the envelope, the check); its payload is canonical unpadded
   base64url of at most `exchange.link-payload-max-bytes` (1500), else `damaged`.
2. Nesting deeper than `exchange.depth-max` (6), counted over the bytes outside strings, is refused (`damaged`)
   before any parser runs. Then strict UTF-8 without a byte order mark, and strict JSON as Python's `json.loads`
   reads it (`damaged` if not): no NaN or Infinity, no white space but JSON's, of two equal keys the last wins, a
   number without a point or an exponent is whole and one with either is not (a `version` of 1.0 is `damaged`, a
   `blur` of 6.0 is 6), a number beyond a double is infinite (`damaged` where a value is read, passed over in a key
   passed over), a lone surrogate escaped in a string is a character no name has. Each client checks its parser
   against these vectors ("files") and reads with a small strict reader of its own where it reads otherwise:
   JSONSerialization keeps the first of two equal keys, refuses 1e999 and a lone surrogate, and tells 1 from 1.0 only
   by the type of its NSNumber (macOS 27, 09.12.2026), so iOS reads with its own. `org.json`, which refuses two equal
   keys, is not used for this.
3. A file is an object with `"format": "khandaq-appearance"` (else `not_appearance`) and a whole `version` from 1
   (else `damaged`); a version above 2 is refused as `newer` (above 1 before task 56). A link's version is that
   of the envelope (`unsupported_version` above 1).
4. Known keys only: every other key, `chats` and any colour other than the seeds of `custom` among them, is passed
   over and never stored. Each known value is of its type (`damaged` if not) and in its range of `tokens.json`
   (`backgrounds.ranges`, `type-scale`; `damaged` if not, never clamped, since no exporter writes it); a name this
   version does not have (a theme, a pattern, a kind of wallpaper, a face, a weight) is `newer`. A key left out
   reads as its default (`mode` system, `theme` air, `black` false, no colours, the wallpaper none, the text settings
   of M), but `density` and `type.interface` left out keep the device's own.
5. The picture (a file only): canonical padded standard base64 (`photo` if not) of a JPEG of at most
   `backgrounds.photo.most-bytes` whose frame header gives a size (`exchange.jpeg_size`; `photo` if not), checked by
   `derive.photo_too_large` (every client decodes a JPEG at a smaller size, so none is refused for its size alone),
   then decoded, scaled to this device (`photo_size`) and encoded again the stage 3 way (`jpeg_attempts`), which
   leaves no metadata, under a new id, its samples taken again (`photo_samples`); a picture that does not decode is
   `photo`. A picture beside a wallpaper that is not a photo is passed over.
6. Nothing derived is read: the device derives the palette from the seeds (`derive`), and a person's colours show
   the warnings of Your colours with their Fix and Keep, those of the bars and the screens among them (task 56);
   Apply waits for a blocking one as it does there, but for one of the screens: such screens are not drawn on their
   side ("Colours of the whole app", In force), so Apply writes them, that side keeps the theme's screens until a
   Fix, and the preview says so under the warning (Android level 5). The wallpaper is written as it came: the
   palette is derived the same on every device, so what the fit settled on the other device holds here.

The words of a refusal, said in the import screen's line (a file) or by the link's error screen of `docs/LINKS.md`
§4.1 (a link: `damaged` and a look's `damaged` say "The link is damaged or cut short", `unsupported_version` and a
look's `newer` say "update"; `not_appearance` from a person's or a group's link never happens there, since the
router sends those to their cards):

| Code (a file) | English | Russian | Arabic | Chinese |
|---|---|---|---|---|
| `too_large` | This file is too large to be a Khandaq appearance. | Файл слишком большой для оформления Khandaq. | هذا الملف أكبر من أن يكون مظهرًا لـ Khandaq. | 此文件太大，不是 Khandaq 外观文件。 |
| `not_appearance` | This is not a Khandaq appearance file. | Это не файл оформления Khandaq. | هذا ليس ملف مظهر Khandaq. | 这不是 Khandaq 外观文件。 |
| `damaged` | This appearance is damaged and cannot be imported. | Оформление повреждено, импортировать его нельзя. | هذا المظهر تالف ولا يمكن استيراده. | 此外观已损坏，无法导入。 |
| `newer` | This appearance was made by a newer Khandaq. Update the app to import it. | Это оформление сделано в более новой версии Khandaq. Обновите приложение, чтобы импортировать его. | صُنع هذا المظهر في إصدار أحدث من Khandaq. حدّث التطبيق لاستيراده. | 此外观由较新版本的 Khandaq 创建。请更新应用后再导入。 |
| `photo` | The photo in this file could not be opened. | Не удалось открыть фото в этом файле. | تعذّر فتح الصورة في هذا الملف. | 无法打开此文件中的照片。 |

**Applying.** Import shows the preview: the conversation of the theme screens and the chat list's density, drawn in
the imported look, the warnings of its colours, and one line: **Apply replaces your theme, colours, wallpaper and
text settings. Wallpapers of single chats stay.** When the look's photo did not travel, a second line: **The photo
is not included: your wallpaper stays as it is.** With task 56 (Android level 5) the preview draws the look as the
device will draw it once applied, as the preview of Your colours does: the header of a conversation on its bars (on
`surface` in the roles of the palette that header takes there without them) over the conversation, one element for a
screen reader, "Preview", then the two rows of the chat list on its screens (`surface`, where the list stands), the
screens only where they are drawn. Under each warning of the screens that holds Apply stands **Until it is fixed,
screens keep the theme's background.**, read with its warning as one; on Android 8 to 10, which draw no screens of a
person, a look with screens has instead the line of Your colours under the preview, **On this version of Android,
screens keep the theme's background.** Nothing is written until Apply; Cancel, Back and leaving put
nothing in place. A link of the kind `a`, scanned, pasted or opened from outside, is routed to this preview (a
link that comes before sign-in waits as every pending link, `docs/LINKS.md` §8) and never applies by itself. Apply
replaces the look as a whole (`exchange.apply_look`, vectors `applies`): `mode`, `theme`, `black`, `custom` (taken
away when the look has none), the wallpaper of every chat and the text settings take the look's values, through
the setters of the document; kept as they were: `chats`, every key this version does not know, `density` and
`type.interface` where the look leaves them out, and the wallpaper of every chat where the look's photo did not
travel. A photo that travelled is written the stage 3 way (`.part`, rename, the document, then the sweep, which
removes the photo it replaced). Restore default appearance stays the way back.

**The screens.** Settings > Appearance gets **Export appearance** and **Import appearance**, above Restore default
appearance, on every client.

- **Export appearance** opens a sheet: **Include my photo (N KB)** (as above), **Save as a file**, **Show code**,
  **Copy link**. iOS: the file goes to the share sheet (`UIActivityViewController` with a file written into the
  app's temporary folder and removed when the sheet goes), the code to `QRViewerController`. Android: the file to
  the system's "save as" (`Intent.ACTION_CREATE_DOCUMENT`, no permission), the code to `AirQrFullScreen`. The
  desktop: the system's save dialog (`QFileDialog`, filter "Khandaq appearance (*.khandaq-appearance)"), the code
  in a dialog over the window with `AirQrCard` (as My QR code; `AirQrButton` reads codes, it does not show them),
  titled Export appearance, Copy link its verb. Copy link puts the link on the clipboard and says so, as Copy link
  of the profile does.
- **Import appearance** offers **Choose a file** (iOS `UIDocumentPickerViewController` for any data, Android
  `Intent.ACTION_OPEN_DOCUMENT` with `*/*`, the desktop `QFileDialog`; any name, the content decides), **Scan a
  code** on the phones (the scanner they have for IDs, whose result goes through the router), and on the desktop
  **Paste a link**: a field and Import, read with `find_link` of `docs/LINKS.md` §6, with **Scan QR** under the field
  (`AirQrButton`, the menu of New contact's: the camera, a picture, the clipboard, the screen; `docs/LINKS.md` §7),
  whose code is read as a link pasted. Every way ends in the preview above.
- A file opened with the app from elsewhere (Files, a messenger) is not routed in this stage: the person imports it
  through Import appearance.
- The invitation page (`docs/LINKS.md` §11) does not show a look: an `a` link opened in a browser gets what a kind it
  does not know gets ("update"). Teaching the page to offer Open in Khandaq for `a` is web work after this stage.
- A file is read off the main thread; the preview shows a progress ring meanwhile.

**Privacy.** The look holds no name, no key and no contact. Nothing is sent anywhere: the file and the link go only
where the person sends them. Logs, crash reports and test output name no path, no file name, no link and no
colour of a look: at most the step that failed, the refusal's code and a size in bytes.

The words of stage 5 (the Arabic and Chinese ones wait for proof-reading):

| Where | English | Russian | Arabic | Chinese |
|---|---|---|---|---|
| The rows | Export appearance | Экспорт оформления | تصدير المظهر | 导出外观 |
| | Import appearance | Импорт оформления | استيراد المظهر | 导入外观 |
| Export | Include my photo (%1) | Добавить моё фото (%1) | تضمين صورتي (%1) | 包含我的照片（%1） |
| | Save as a file | Сохранить в файл | حفظ كملف | 保存为文件 |
| | Show code | Показать код | عرض الرمز | 显示二维码 |
| | Copy link | Скопировать ссылку | نسخ الرابط | 复制链接 |
| | This appearance is too large for a code. Export it as a file. | Это оформление не помещается в код. Сохраните его в файл. | هذا المظهر أكبر من أن يتسع في رمز. صدّره كملف. | 此外观太大，无法生成二维码。请导出为文件。 |
| Import | Choose a file | Выбрать файл | اختيار ملف | 选择文件 |
| | Scan a code | Сканировать код | مسح رمز | 扫描二维码 |
| | Paste a link | Вставить ссылку | لصق رابط | 粘贴链接 |
| | Import | Импортировать | استيراد | 导入 |
| The preview | Apply replaces your theme, colours, wallpaper and text settings. Wallpapers of single chats stay. | «Применить» заменит тему, цвета, обои и настройки текста. Обои отдельных чатов останутся. | يستبدل «تطبيق» السمة والألوان والخلفية وإعدادات النص. تبقى خلفيات الدردشات المنفردة. | “应用”将替换你的主题、颜色、壁纸和文字设置。单个聊天的壁纸保持不变。 |
| | The photo is not included: your wallpaper stays as it is. | Фото не включено: ваши обои останутся прежними. | الصورة غير مضمّنة: تبقى خلفيتك كما هي. | 未包含照片：你的壁纸保持不变。 |

### Colours of the whole app (task 56, 28.12.2026)

Your colours reached the conversation only: the accent, the two bubbles and its ground. Task 56 adds two seeds per
side, so that a person colours the rest of the app too, and a guard of contrast that keeps every text and mark on
them readable. The reference is `tools/appearance/derive.py` (`Model.APP`, `lay_bars`, `lay_screens`,
`app_warnings`, `resolve_app`); the constants are `app-colours` in `tokens.json`; the vectors are `app` in
`theme_vectors.json` and in `exchange_vectors.json`. The reference and its vectors come first (level 0); the clients
follow, each counting its own levels: Android (level 1: a person's colours through its resources, the accent on every
screen; level 2: the same in a context drawn on a side of its own; level 3: the model of bars and screens; level 4:
bars and screens drawn; level 5: your tile on a bar, then their two groups in Your colours), iOS (level 1: the
model; level 2: drawn, 2a the palettes in force and the bar of the tabs, 2b the headers and the status bar; level 3:
Your colours), the desktop (from level 1). PARITY APP-15.

| Seed | Group | The phones | The desktop |
| --- | --- | --- | --- |
| `bars` | Menu and headers | the main menu (the tabs at the bottom), the header of every screen, and the system bars beside them: the status bar over a header, the navigation bar under the tabs | the top of the left column and the header of the window |
| `screens` | Screen background | the grounds of the lists and the pages; popup menus, sheets and dialogs take a step of it (`raised`) | the same: the lists, the pages, Settings, menus and dialogs |

- **Where they are kept.** `custom.light.bars`, `custom.light.screens` and the same in `custom.dark`, or at the top of
  `custom` for both sides, beside the four seeds of the conversation and read as they are (`derive.resolve_app`,
  vectors `app.documents`): a `#rrggbb`, else left out. They hold while `theme` is `custom`, as the other seeds; an
  element without its seed draws as it did. Apply writes them as it writes the other seeds; Reset colours takes them
  out with the rest; an authored theme leaves them in `custom` for Your colours to find again.
- **The screen.** Your colours gets two groups after Chat background: **Menu and headers** and **Screen background**.
  Each starts with "Theme's", then the neutral pair (white on the light side; a dark grey on the dark side), then a
  pair at each of eleven hues, then "Other colour": the swatches of `app-colours.swatches` (vectors `app.swatches`,
  the table "Themes" under Tokens), each with no warning of its own over every authored theme on its side, or the
  build fails.
- **The preview** (29.12.2026), the same on every client: one card, top to bottom, so that every group shows what it
  changes:
  1. the header of a conversation with the preview's person, as that header is drawn: on `bar` the way back and the
     menu `bar-ink`, the tile with the dot of online `bar-live` cut into `bar`, the name `bar-ink`, online
     `bar-live`, the call `bar-ink-2`, the hairline under it `bar-line`; without a bars seed on `surface` in the
     roles of the palette that header takes there (`ink`, online `live`, the call `ink-2`, the hairline `line`,
     the dot `live-dot`);
  2. the conversation of the text settings on `chat-ground`, as before;
  3. its row in the chat list on `surface`: the tile with its dot, the name and the time, our last line of the
     conversation with its seen mark.

  It draws the side edited as that device draws it: where a client draws no screens of a person (Android 8 to 10)
  the row, and the header without bars, stand on the theme's `surface`, and the bars are those drawn there. A screen
  reader hears the card as one element, "Preview", as it heard the conversation alone, and a keyboard stops on it
  once. Android from level 5; iOS and the desktop from the level of their Your colours, and until then their preview
  is the conversation alone (PARITY APP-15).

**Screens.** `surface` is the seed. Each other ground of `app-colours.screens.steps` (`bg`, `raised`, `sunken`,
`field-fill`, `line`) keeps the difference of lightness the theme has between it and `surface` on that side, in the
seed's hue and chroma; `selected` keeps its own hue and chroma at its difference. Every colour of `derive.fitted`, and
`line-strong`, then moves in lightness to its rules on the new grounds, as in any palette. The conversation keeps its
own ground: `chat-ground` is the theme's, or the seed of Chat background, under any wallpaper.

- **Black.** The seed is stronger than black (28.12.2026): with black on, a person's screens keep their colour,
  and their steps are measured on the dark side before black. Without the seed the screens are black, as before.
- **One side.** The screens keep the inks of their side: there is no automatic ink here, since every text, mark and
  bubble of a screen would have to change with it. A screens colour from the other side (a dark one on the light side)
  breaks the rules of the inks, and the warnings say so; Fix brings it back to its side.

**Bars.** `bar` is the seed. `bar-line` (the hairline between a bar and the screen) is a step of it: on a light bar
(OKLCH lightness 0.5 or more) 0.08 darker, on a dark one 0.12 lighter. `bar-selected` (the plate of the chosen tab,
where a client draws one) starts as a step too (0.055 darker or 0.06 lighter, at 1.25 times the chroma) and moves on
in lightness until it stands 3:1 from the bar. `bar-ink` is the theme's dark or light ink (`ink` and `on-ink` of the
side), whichever stands further from `bar` (rule 6 of the derivation), fitted to 7:1 on it. `bar-ink-2`,
`bar-accent`, `bar-on-selected`, `bar-live`, `bar-danger` and `bar-focus` start from `ink-2`, `accent`, `accent`,
`live`, `danger` and `focus` of the palette in force and move in lightness to their rules (the table under Tokens), in
that order: `bar-on-selected`, what stands on the plate, on the plate alone, the others on the bar. The roles of a bar
exist only in a palette with a bars seed.

- **Rule 7: the chosen tab has a sign besides its colour** (28.12.2026), on every client:
  - Android: the plate under its icon (the active indicator) and its name in semibold (`AirTabBar`); at the largest
    text the whole cell of the chosen tab takes the plate, with no icon.
  - iOS: its name at weight 600 and its icon filled, `kq-<name>-filled` (`AirTabButton`, `AirTabsController.item`;
    level 2a, 29.12.2026). There is no plate on iOS.
  - The desktop: the filter chosen in the band is a filled pill (its ground in `ink`, its words in `on-ink`,
    `AirPill`), and a toggle that is on stands on a plate (`selected`, `AirIconButton`).

  Where a plate stands, it is 3:1 from the bar, and what stands on it takes `bar-on-selected`, fitted on the plate
  alone: the icon of the chosen tab on Android, and its name where the name stands on the plate. What stands on the
  bar takes `bar-accent`: the name under the plate on Android, the whole chosen tab on iOS. The ring of the focus
  stands on the bar, around the tab and outside its plate (on the desktop the ring is drawn inside the box of a
  control today, `AirPaint::focusRing`: its level 1 draws it outside a plate). Whatever the bar, every role of it
  reaches 4.5:1, or its 3:1 for a plate or a ring, since any colour stands at least 4.5:1 from black or from white,
  the side `fit` takes: no bar holds Apply, and the most a mid or saturated bar does is leave its titles under their
  7:1 (`hard-to-read`).

- **The system bars** beside a bar take `bar`, and their icons its side: dark icons on a light bar, light ones on a
  dark bar, whatever the mode.
- **Your tile on a bar** (29.12.2026), wherever it stands on one (Chats on the phones): without a photo it takes
  `bar-accent`, your initials `bar`, in place of the accent and `on-accent`. A bar can be the colour of the accent,
  and the tile went with it, its initials alone on the bar. `bar-accent` stands 4.5:1 on any bar, and is the accent
  itself where the accent stands so already, so there the tile stays as it was. A photo is drawn as it is. Android
  from level 5 (`AirBars.you`), the other clients from the level that draws their bars.
- **A state with no role of its own on a bar** (30.12.2026), on every client: a glyph whose colour tells a state
  takes the role of the bar for that state where the bar has one (`bar-live` for `live`: our video going to a
  group), and `bar-ink` where it has none (`transit`: a member's video coming in). On a bar such a state then stands
  apart from the same glyph at rest (`bar-ink-2`) only by the strength of its ink, since a bar has no third ink;
  while pressed it takes `bar-on-selected` on the plate, as any button of the bar. Without bars the glyph keeps the
  theme's colour of each state.
- **iOS** draws its own bar of the tabs on every version (`AirTabBar`; the system's bar stays hidden, since iOS 27
  draws it as floating glass): `bar` colours it as on Android, `bar-accent` the chosen tab. From iOS 26 the buttons of
  a header stand in the system's glass capsules, which keep their glass (28.12.2026): `bar` colours the header around
  them. A difference that stays.
- **Android.** On Android 11 and later a person's colours reach every colour of the resources, not only the roles
  drawn in code: a resources loader (`ResourcesLoader`) over a table of the app's own, built on the device, gives each
  colour role of the theme the person's colour, the accent on every screen among them. On Android 8 to 10 the bars
  are drawn in code (the tabs, the headers and the system bars beside them) and the screens stay the theme's
  (29.12.2026): there the inks of the layouts stay the base's, and on a person's grounds no guard would have
  measured them; Your colours says so on those versions (level 5), PARITY APP-15 too. The loader (level 1,
  28.12.2026): each role has a colour of its own, `kq_custom_<role>` (`kq_custom.xml`,
  written by build.py, in `values` alone), Air's in the app; `KqPalette.apply` writes the person's palettes of both
  sides into a table of those colours, the light one by day and the one of the night side by night (`KqColourTable`,
  the format of `resources.arsc`), in memory and never to storage, once per choice, lays it over the activity's
  resources (`KqCustomColours`) and then puts `ThemeOverlay.KQ.Custom` over the palette's overlay, which points every
  role at its `kq_custom_` colour and leaves the side as it is. A colour of a side in the table is a closer match
  than the app's of no side, whatever order the system gives the packages. Once laid, the resources are asked every
  colour of the table on their side; a table that cannot be written or laid, or whose colours do not come back, is
  taken off and leaves the screen in its theme with the roles drawn in code, and the log says a code, never a colour
  or a name.
  The lock (`applyDefault`) gets no table. Places that drew an accent of their own take it from the palette in force:
  the round confirm of the photo crop with its check in `on-accent` (the crop, black around the photo, is drawn on
  the dark side, as the media screens are), the progress and caret of the media screens, the colour of the
  notifications of calls, the current reaction (`selected`, said chosen), the glow past the end of a list, the words
  and links of the old conference screen in the inks of their bubble, and the chosen row of the drawer of its
  members. A context drawn on a side of its own (`KqPalette.Themed`, 28.12.2026) has resources the system makes anew for
  its side, without the table of its activity's, so it lays a table over them itself before its theme is made and puts
  `ThemeOverlay.KQ.Custom` over its overlays: a dialog, a sheet or a menu over a media screen (`AirUi.appThemed`) and
  the tile of a call the table in force, read on their dark side; the preview of Your colours and of an imported look a
  table of the palette shown, the same on both sides, one loader per screen that takes each new palette and closes the
  table before (`KqCustomColours.Preview`). Before Android 11 they keep the person's colours on the roles drawn in code.
  The model (level 3, 29.12.2026): `KqDerive` lays bars and screens and gives their warnings, each with `blocks` and
  its fix, and their swatches, as `derive.py` does (`KqDeriveTokens` holds `app-colours`; vectors `app.custom` and
  `app.swatches`); `AppearanceDocument.appSeeds` reads them as `resolve_app` does (vectors `app.documents`);
  `KqExchange` carries them and writes a file of them alone as version 2 (the `app` vectors of the exchange). Apply
  of Your colours kept them on each side as they held, those at the top of `custom` on both sides, until level 5
  showed them on the screen. Level 4 (29.12.2026): Fix on the screen of an import keeps them the same way
  (`KqExchange.withCustom`); the palettes in force take every seed of their side (`ProfileAppearance`,
  `KqDerive.drawnSeeds`), so the table carries the screens on Android 11 and later. Level 5, Your colours
  (29.12.2026): the screen opens with every seed of each side, those at the top of `custom` on both sides
  (`ProfileAppearance.openColours`), shows bars and screens as their two groups with the swatches of
  `KqDerive.appSwatches` (`AirColours.swatches`), derives from the six seeds with their warnings, of which one that
  holds Apply (`blocks`) has Fix only and holds Apply, and Apply writes the six as they stand
  (`AppearanceDocument.setCustom`). "Theme's" of both groups is the base's `surface`, the ground the theme's headers
  stand on. The preview is the card above: its context holds the bars shown (`KqPalette.Themed.bars`), its header is
  painted in code as the header of a conversation (`AirColoursActivity.paintHeader`), its row is the list's own
  (`air_row`, bound by `AirAdapter`), and it draws the palette and the bars as the device draws them
  (`AirColours.shownPalette`, `shownBars`: on Android 8 to 10 derived without the screens). The preview of an import
  still derives from the four seeds (`KqDerive.colours`) until its own level.
- **Android, the bars drawn** (level 4, 29.12.2026), on every version, in code. A screen holds the bars in force of
  its side (`KqActivity`, `ProfileAppearance.barsInForce`) as it holds the person's palette, and is made again when
  they change; a view reads them through any context it has, a header's own theme among them (`KqPalette.barsOf`).
  Each element takes the role of a bar that stands where its colour stood (`AirBars`); without bars it stays as the
  theme draws it.
  - The tabs (`AirTabBar`): the ground `bar`, the hairline over them `bar-line`, the plate `bar-selected` with the
    chosen icon in `bar-on-selected` and its name in `bar-accent`, the other icons and names in `bar-ink-2`, the dot
    of an update in `bar-on-selected` on the plate and in `bar-ink` elsewhere. At the largest text the plate of the
    chosen cell stands 6 inside its edge, its name in `bar-on-selected`. The ring of the focus (`bar-focus`) stands 2
    inside the edge of the cell, so outside the plate: the theme's tabs have only the system's highlight, which a
    dark bar hides.
  - The headers: the one over Settings and My profile with its title in `bar-ink`; the top bars of Contacts and
    Calls (the title `bar-ink`, the action `bar-ink-2`); the closed header of every page (`AirScreenActivity`: the
    title `bar-ink`, the second line `bar-ink-2`, a link `bar-accent`). A page whose header is open stands on its own
    ground and draws no bar. Chats has the bar from the top of the screen down to its top row (`AirBars.TopBand`),
    which folds with the row while a search goes on: the mark `bar-accent`, the word `bar-ink`, the lock `bar-ink-2`,
    Compose `bar-accent`, your photo on the plate of the bar with its dot in `bar-live` cut into `bar`, and without a
    photo (level 5) your tile `bar-accent` with your initials in `bar`. The search and the filters under the row
    stand on the screens. The head of a choice of chats is a bar too: Cancel and the count in `bar-ink`, Delete in
    `bar-danger`, its hairline `bar-line`.
  - A bare button of a bar (the way back, an action) has its glyph in `bar-ink-2` (Compose and a link in
    `bar-accent`), `bar-on-selected` on the plate `bar-selected` while pressed and the ring `bar-focus` under a
    keyboard (`AirBars.iconButton`, in place of `air_bg_icon_button`). The glyph of an overflow menu takes
    `bar-ink-2`; its highlight stays the system's.
  - The system bars: the status bar over a header takes `bar`, and so does the navigation bar under the tabs (under
    a page it stays on the surface), each with its icons by the side of the bar (`AirBars.light`). Edge to edge the
    frame of a page draws the strip under the status bar in `bar` (`AirBarStrips`).
  - A conversation, a person's or a group's (`AirChatPanel.barsOnHeader`): its header is a bar, and so is the ground
    of the screen behind it down to its bottom, since the head of a choice stands over it from the top and is lower.
    The name `bar-ink`; the line under it `bar-ink-2`, online `bar-live` (who is online in the counts of a group too,
    and in the line under the title of Members); the dot on the photo `bar-live` cut into `bar`; the timer of
    auto-delete `bar-ink-2` on a disc of `bar` (a bar has no third ink); the tap on the name on the plate; the calls
    and Search `bar-ink-2`; the way back and the menu `bar-ink`, where the theme draws them in ink; the hairline under
    it `bar-line`. The video glyph of a group takes the role of its state on the bar (30.12.2026,
    `HelperGroup.ngc_set_video_call_icon`, `AirBars.buttonGlyph`): `bar-ink-2` at rest, `bar-live` while our video
    goes, `bar-ink` while a member's comes in (a state with no role of its own on a bar, above), each
    `bar-on-selected` while pressed. The status bar over it takes `bar`, the navigation bar stays on the surface under
    the composer.
    The head of a choice (`ToolbarActionMode.barsOnHead`): its ground `bar`, the glyphs of its items, of their menu
    and of the arrow that ends it `bar-ink`, the arrow on the plate; the highlight of the items stays the system's.
  - The band of no network, over the top row of Chats and under the header of a conversation, is a bar too
    (`AirNoNetworkBand.barsOnBand`): its ground `bar`, the title `bar-ink`, what the messages do and the glyph of No
    network and of Connecting `bar-ink-2`, the check of Back online `bar-live`, so that it stays in sight on a green
    bar, the hairline under it `bar-line`.
  - The bar of a contact's dossier: its title `bar-ink`, the way back and Rename `bar-ink-2` on the plate. The page of
    a QR code (`AirQrFullScreen`): its bar the bar of the screen under it, the arrow and the title `bar-ink`, the
    status bar over it `bar`; the code stays black on white.
  - Not drawn: the media screens, drawn dark, hold the bars and draw none; calls, the global search, the first
    launch, the old conference and the old toolbars with colours of their own keep the theme's.
- **iOS, the model** (level 1, 29.12.2026), which nothing draws yet: `KQDerive.app` lays bars and screens and gives
  their warnings, each with `blocks` and its fix, and `KQDerive.appSwatches` their swatches, as `derive.py` does
  (`KQDeriveTokens` holds `app-colours`; vectors `app.custom` and `app.swatches`); `AppearanceDocument.appSeeds`
  reads them as `resolve_app` does (vectors `app.documents`); `KQExchange` carries them, writes a file of them alone
  as version 2 and reads every file up to version 2 (the `app` vectors of the exchange), and Fix on the screen of an
  import keeps them. Apply of Your colours keeps them on each side as they hold, those at the top of `custom` on both
  sides, as Android's level 3. The palettes in force, Your colours and the preview of an import still derive from the
  four seeds of the conversation.
- **iOS, the palettes in force and the bar of the tabs** (level 2a, 29.12.2026): the palettes in force take every
  seed of their side (`AppearanceDocument.coloursInForce`, `KQDerive.drawnSeeds`), screens with a warning that holds
  Apply on a side not drawn there (In force), and a change of bars alone makes the app again
  (`AppCoordinator.makesAgain`, `KQPalette.drawsSide`). The bar of the tabs (`AirTabBar`, `KQColor.bar`): the ground
  `bar`, the hairline over it `bar-line`, the tabs `bar-ink-2`, the chosen one `bar-accent` with its icon filled
  (rule 7, on every theme), the dot of an update `bar-ink`; without bars it stays as the theme draws it. The theme's
  pass over the chrome (`ThemeChrome.apply(to:)`) paints nothing inside the bar, which draws its own ground. Until
  level 2b, with bars set, the bar of the tabs stood in their colour and the headers in the colour of the screens;
  without bars both stood in the colour of the screens, as before.
- **iOS, the headers and the status bar** (level 2b, 30.12.2026), on every version: each element takes the role of a
  bar that stands where its colour stood (`KQColor.bar`); without bars it stays as the theme draws it. With bars on
  neither side `KQColor.bar` gives the theme's colour itself, the same object, so what draws without bars keeps the
  colours it had. A view takes its colours as it is made, and the app is made again when the side on the screen
  would draw otherwise (`AppCoordinator.makesAgain`).
  - The header of every stack (`KhandaqNavigationBar`, `ThemeChrome.navigationBarAppearance`): its ground `bar`,
    under the status bar too, the hairline under it `bar-line`, the title `bar-ink` (the system's, that of a page of
    the kit, `AirBarTitle`, and those of the files of a chat, of the topics and of the members over a second line in
    `bar-ink-2`, `ChatGalleryTitleView`), the words of its items `bar-accent`, pressed at 72 %, an item that is off
    `bar-ink-2` (a bar has no third ink), Delete of a choice of chats `bar-danger`, the glyphs and the way back
    `bar-ink-2` (`ThemeChrome.barTint`; on iOS 27 the actions drawn on the bar too, `AirHeaderActions`). Cancel and
    Close, which the theme writes in ink, take `bar-ink`; "+" of Contacts takes `bar-accent`, as it stands in the
    colour of links without bars (Android draws it in `bar-ink-2`). The system's own bars (QuickLook, the pickers,
    Mail, the share sheet) keep the theme.
  - The items of a header are the system's: pressed, they dim as the system draws them, with no plate of their own
    (in the system's glass capsules from iOS 26, above); only the kit's buttons on the top of Chats, Compose and
    Lock, take `bar-selected` with `bar-on-selected` while pressed. iOS draws no ring of the focus, so it has no use
    for `bar-focus`.
  - The status bar over a header takes the side of the bar (`ThemeChrome.statusBarStyle`): dark icons where
    `bar-ink` is darker than `bar`, light ones where it is lighter, whatever the mode; without bars the system's, by
    the mode, as before. A stack whose header is hidden hands it to its screen (Chats, a call), the tabs to the
    chosen tab, the split of an iPad to its list.
  - Chats (`AirHeaderView`, `ChatListController`) has the bar from the top of the screen down to its top row, which
    folds with the row while a search goes on: the mark and Compose `bar-accent`, the word `bar-ink`, Lock
    `bar-ink-2`, a pressed button `bar-on-selected` on `bar-selected` (`AirIconButton.standsOnBar`), your photo with
    its dot `bar-live` cut into `bar`, and without a photo your tile `bar-accent` with your initials in `bar` (Your
    tile on a bar, `AirTileView.standsOnBar`). The search, its Cancel and the filters under the row stand on the
    screens.
  - The title of a conversation, a person's or a group's (`ChatPrivateTitleView`): the name `bar-ink`; the line
    under it `bar-ink-2`, online `bar-live` (who is online in the counts of a group too); the dot on the photo
    `bar-live` cut into `bar`; the timer of auto-delete `bar-ink-2` on a disc of `bar`; a press on the name on the
    plate `bar-selected`. The calls, Search and the menu `bar-ink-2`, the live audio of a group `bar-live` while
    ours is on. The video glyph of a group in the header takes the role of its state (a state with no role of its
    own on a bar, above). The line under the title of Members is all `bar-ink-2`, as it is all `ink-2` without
    bars; Android colours who is online there apart.
  - Beside bars the field of the search of a conversation stands on a plate of the screens, as on Android
    (`ChatMessageSearch.standFieldOnAPlate`): the fill of a field, its words `ink`, its caret `accent`, its glyph
    `ink-2` and its hint `ink-3`, its Cancel `bar-accent`. The system's field, which lets the bar through, wrote
    dark words on a dark bar of the light side. With bars on neither side the field stays the system's.
    As a search opens, the system sets the words of the field in its own colour: the plate is laid again once the
    search has opened.
  - The band of no network, over the top row of Chats and under the header of a conversation
    (`AirNetworkBandView`), is a bar too: its ground `bar`, its rule `bar-line`, the title `bar-ink`, what the
    messages do and the glyph `bar-ink-2`, the check of Back online `bar-live`.
  - Not drawn on the bars, in the theme's colours: the media screens, drawn dark with bars of their own, calls, the
    lock and its PIN, the first launch (a bar of its own on `bg`), the heads of sheets (on `raised`), the preview of
    a chat in its menu, the old view of the profile in the bar of an iPad. The bar of the chosen messages at the
    bottom of a conversation (`ChatSelectBar`) and the pinned band under its header stay on the screens.

  Your colours and the preview of an import still derive from the four seeds of the conversation, until level 3.

**The guard.** A rule that holds without the person's bars and screens and breaks with them is theirs; a rule of a
bar always is. Its warning names the group, as the other warnings of Your colours name theirs ("Menu and headers,
dark: ..."). The warnings of the conversation's seeds stay as they were: what breaks without bars and screens too
stays theirs. One warning per group and code, after those of the conversation, in this order:

| Code | When | Holds Apply |
| --- | --- | --- |
| `unreadable` | text of a rule of 4.5:1 or more falls under 4.5:1 | yes |
| `hard-to-read` | text holds 4.5:1 but not its 7:1 | no |
| `meaning` | `surface` closer than 0.03 (OKLab) to `live-soft`, `transit-soft`, `danger-soft` or `private-soft` | no |
| `marks` | a mark, a line or a ring falls under its 3:1 | yes |

`marks` holds Apply in these two groups (`app-colours.blocking`, 28.12.2026): a ring or a mark that cannot be seen
is a control or a state that cannot be found. A bar gives neither of the two that hold Apply (rule 7 above). A
warning that holds Apply has Fix only, as `unreadable` everywhere. Fix is the nearest lightness that clears every
warning of that group on that side, darker first at each step, as for a fill; when there is none (`fix` null), the
person picks another colour or "Theme's". Each warning of the vectors carries `blocks`.

- **In force** (29.12.2026, Android level 4; each client from the level that draws the screens): screens with a
  warning that holds Apply on a side are not drawn on that side, whatever brought them. Your colours applies no
  such screens, but a look imported or synced may hold them. That side keeps the theme's screens and draws its
  other seeds, its bars among them; the screen of an import says why under each such warning, and its Apply does
  not wait for them (Android level 5, "Export and import, in detail").
- **Export and import.** `bars` and `screens` travel in `custom` beside the four seeds (`exchange.py` reads
  `Model.SEEDS`; vectors `app`). A client before its level passes them over, as it passes over any key it does not
  know, and keeps the rest. A file of the theme `custom` whose `custom` holds bars and screens only, and none of the
  four, is version 2 (`exchange.file_version`; every other file stays version 1): such a client refuses it as
  `newer`, whose words say to update the app, where version 1 would read as `damaged`, no seed it knows being
  there. A reader takes versions 1 and 2. A link keeps version 1 of the kind `a`: a version 2 would need the site's
  `link.js` to take it first, so an older client still refuses such a link as damaged.

The words (the Arabic and Chinese ones wait for proof-reading, as those of part 3); the other words of a warning are
those of part 3:

| | en | ru | ar | zh |
| --- | --- | --- | --- | --- |
| Groups | Menu and headers | Меню и шапки | القائمة ورؤوس الشاشات | 菜单和标题栏 |
| | Screen background | Фон экранов | خلفية الشاشات | 屏幕背景 |
| `meaning` of the screens, `live-soft` | Looks like the background of online | Похоже на фон «в сети» | يشبه خلفية «متصل» | 看起来像“在线”的背景 |
| `transit-soft` | Looks like the background of a message on its way | Похоже на фон сообщения в пути | يشبه خلفية رسالة في الطريق | 看起来像发送中消息的背景 |
| `danger-soft` | Looks like the background of an error | Похоже на фон ошибки | يشبه خلفية الخطأ | 看起来像错误的背景 |
| `private-soft` | Looks like the background of a private message | Похоже на фон личного сообщения | يشبه خلفية رسالة خاصة | 看起来像私密消息的背景 |
| Under Screen background on Android 8 to 10 | On this version of Android, screens keep the theme's background. | На этой версии Android фон экранов остаётся как в теме. | في هذا الإصدار من Android تبقى خلفية الشاشات كما في السمة. | 在此版本的 Android 上，屏幕保持主题的背景。 |
| Import, under a warning of the screens that holds Apply | Until it is fixed, screens keep the theme's background. | Пока это не исправлено, у экранов остаётся фон темы. | حتى يتم إصلاحه، تبقى خلفية الشاشات كما في السمة. | 在修复之前，屏幕保持主题的背景。 |

**Tests per client.** The port against `app.custom` (every colour within `tolerance`, each warning with its code,
seed, token, against, fix and `blocks`), `app.documents` and `app.swatches` (exactly), and the `app` vectors of the
exchange; Apply waiting on a warning that holds it; snapshots or grabs of a list, a header and the main menu in
bars and screens, light, dark and black, in English and Arabic. A person's colours are derived once per choice and
per side, as in part 3, never per draw.

### One token system

- `tokens.json` holds the seeds of the themes (`themes`), the constants of the derivation (`derive`) with the roles
  that are not colours yet (`accent`, `chat-ground`; they become colours of every palette with the themes on the
  clients), the separation rules, `use-role`, `type-scale` and `cascade` with the optional faces, and `backgrounds`: the set
  of patterns in its order with their names, the tile unit and stroke, the pattern ink, the defaults, ranges and
  steps of the wallpapers and the limits of a photo (stage 3).
- `build.py` derives every authored palette and fails on any rule; checks the optional font files against their
  sha256, version and licence; writes the tables under Tokens. With the themes on the clients it writes per client:
  iOS `KQPalette` tables, Android attributes and theme overlays, desktop palettes (through `gen-design-tokens.py`),
  CSS classes for the design system page.
- `design/check.sh` runs the theme vectors (`build_theme_vectors.py --check`), the cascade
  (`script_runs_check.py`) and the literal ratchet (`scripts/check-appearance-literals.py`): a change that adds a
  colour, type size, family or radius literal to client code fails; one that removes some writes the lower counts.
- A new theme is a seed block in `tokens.json`; a pattern a function in `patterns.py`; a font a family entry with
  its files. None of them needs client code.

### Performance

| What | Today | Budget | Measured how |
| --- | --- | --- | --- |
| Message font loading, Android | a blocking provider fetch, up to 500 ms, on the first message view | no fetch; typefaces built once, 5 ms in all at most | `Trace` sections in a debug build; a Robolectric test that no font is a provider font |
| App size | | 0 more for the default; 309 KB on iOS and the desktop for Naskh | the release artefacts compared |
| Theme switch | measured before the themes stage, per client | at most today's plus 10 %, the first frame of the new theme within 400 ms | iOS `os_signpost` around `reloadAppearance` in a UI test; desktop `QElapsedTimer` in `AirStyle::apply`; Android timestamps around the recreate |
| Memory, pattern | 0 | one tile bitmap of at most 1 MB, two kept at most (the current and the previous) | Instruments allocations, `dumpsys meminfo`, the desktop's resident set |
| Memory, photo | 0 | one decoded bitmap at screen size (at most 15 MB on the largest phone), dropped when the conversation closes; never a second copy for blur; on the wallpaper screen the scaled picture and one blurred preview, dropped when it goes | the same |
| Disk | 0 | at most 1.5 MB per photo, removed with its chat | file sizes |
| Scrolling | measured before the backgrounds stage | no regression; the 99th percentile frame within 16.7 ms; the background one layer under the list, nothing per row | iOS `XCTOSSignpostMetric.scrollDecelerationMetric`; desktop paint time per frame; Android `gfxinfo` |
| CPU, GPU, battery at rest | | no work at rest: no animated backgrounds, no timers (the desktop's system poll stays as task 10 set it) | the power harness of task 10 |

### Stages and parity

Each stage: a shared commit (contract, tokens, references, vectors), then one branch and commit per client with its
tests first; the PARITY rows change in the same commit.

1. **Fonts and the cascade; literals in a conversation.** Android: every message view takes Plex from its
   constructor on, the Google Fonts provider goes (`EmojiTextViewLinks`, the unused
   `apply_chat_input_typography`, `khandaq_chat.xml`, `khandaq_inter*.xml`, `font_certs.xml`), the cascade by script,
   message text at most 48. iOS: the cascade in `KQFont`, the 76 fonts of a fixed size on `KQFont`. Desktop:
   `AirLabel`'s line height a minimum. The vectors of `script_runs.json` in the unit tests of all three; the colour,
   size and font literals of a conversation and its menu become tokens.
2. **Themes:** first the appearance in the profile, with the move of today's theme and sizes into it (One
   appearance document above); then run-time palettes per client, black, the six authored themes, the cards with
   preview and restore, then your own colours with automatic text and warnings.
3. **Chat backgrounds:** wallpapers for every chat (none, gradients, the nine patterns, their settings and the fit
   that keeps them readable), then a wallpaper for one chat (with a solid colour), then your photo ("Chat
   backgrounds", the order of the work).
4. **Font settings:** message and interface size, weight, line spacing, the font per script (Naskh with it), the
   live preview, Default, the migrations.
5. **Export and import:** the file and the QR code; the backup section once PRF-02 exists everywhere.

The order of the work (03.12.2026): stage 1; the first part of stage 2 (the appearance in the profile, Match system
on every client, the list density as a value); stage 4 with the list density on the phones; the rows of Chats on
every client (colored names in groups; text formatting on the phones once it is known what they draw today); the
rest of stage 2; stage 3; stage 5. Stage 4 comes before the themes because it closes differences that exist today
(APP-06) and serves those who need larger text.

Parity rows APP-01 to APP-07 (`docs/PARITY.md`): themes and black, your own colours, chat backgrounds, a
background per chat, the face chosen by the script of the text, font settings, export and import of the
appearance. SET-01 and SET-02 point to them. The colours of the whole app (task 56): APP-15.

### Visual tests

- **The matrix** per client, in English and Arabic and at three text sizes (the smallest, the default, the
  largest): six themes in light, dark and black, the conversation (one to one and a group), the chat list,
  Settings, Appearance; every background kind in light and dark; your own colours at a warning; a message mixing
  Arabic with marks, Russian, English, Turkish names and emoji.
- **iOS:** snapshot tests in `AntidoteTests` (next to `AirEntryTextCellSnapshotTest`); the cascade checked from the
  CoreText runs (`CTRunGetAttributes`: the font of each run is the face of the vectors).
- **Android:** Robolectric tests for the typefaces, the palette and the runs; screens on an emulator.
- **Desktop:** offscreen grabs in ctest (`QT_QPA_PLATFORM=offscreen`) next to `airentrylayout_test`; Linux shots in a
  container; Windows and macOS by hand at release.
- **Before and after:** every stage attaches the same frames before and after, per client.
- **Never cut:** a check over the snapshots at the largest sizes: no text view whose content is wider or taller
  than its frame (iOS `intrinsicContentSize` against the bounds, Android `Layout.getEllipsisCount` and the line
  count, desktop `QFontMetrics` against the label's rectangle).

### The owner's decisions (03.12.2026)

- **The accent** is a colour of the interface, not only of ours: own bubbles, the seen mark, links, switches,
  selected items and tabs, progress and the caret take it. The meanings (`danger`, `live`, `transit`, `private`,
  `focus`) are never set by anybody; primary buttons stay ink; the contrast and separation rules hold the accent
  wherever it is drawn.
- **Six themes** with these names: Air, Sand, Emerald, Ink, Rose, High contrast.
- **Naskh** for Arabic, by choice: Noto Naskh Arabic 2.021 in every client (Android since 05.12.2026).
  Five more fonts were downloaded only to be measured (the table above).
- **Sync:** the file, the QR code and the backup section now; automatic sync between your own devices later.

## Deviations from the B prototype, with reasons

| In the prototype | Now | Why |
| --- | --- | --- |
| Initials, times and counters in Plex Mono | Plex Sans | brief: monospace only in code; owner's option «B + правила брифа» |
| Breathing dots for connecting and busy states | still dot plus words | brief bans endless pulsing; owner's option |
| Amber stripe on the left of the tray | plain `transit-tray` ground | brief bans coloured left stripes; owner's option |
| Small caps labels | normal case | brief; owner's option |
| Hairline frames around status cards, request card, dialog, boards | separation by ground colour | brief bans 1 px frames around cards |
| Rules on both sides of the day label | the day is centred words on `service-plate` (until 01.12.2026 words at the text column) | brief bans decorative separators |
| Translucent focus halo in fields | the same 2 px focus ring as everywhere | one focus style; no glow |
| Literal sizes and colour mixes in CSS | tokens only | brief: no colour, size or spacing outside tokens |
| Phone buttons and fields 40 px, pills 32 px | 44 pt targets | brief: touch targets from 44 px |
| Desktop tile 36 px, icons 18 px on the page | `tile-desk` 32, `icon` 20, `icon-small` 16 | back to the B token values |
| The lock-screen gradient (`lock-top` to `lock-bottom`) under calls and the PIN | a flat `lock-top` ground | brief bans gradients |

## Brief compliance

Checked against `~/Documents/design-prompt.md` on 10.11.2026 for stage 1 (the system page). Screens
are checked again as they land.

| Brief item | State | Evidence |
| --- | --- | --- |
| Research before pictures | done | `docs/research.md` |
| Design plan before markup | done | `docs/design-rules.md` |
| 2-3 directions as pictures, wait for the choice | done | directions A, B, C; variants Tail and Moat; owner's words above |
| Design system with tokens, local fonts, components, service page | done | this file, `design/system/` |
| No colour, size or spacing outside tokens | done for the system page | `site/system.css`: no literal colours or sizes except the `--sg-*` layout of the reference page itself and `@media` widths checked against `breakpoint` tokens |
| No more than two typefaces, monospace only in code | done | Plex Sans (with its Arabic) and Plex Mono for IDs and keys |
| Both themes, system by default, reduced motion | done | page switches, smoke test |
| Nothing from the banned list on the system page | done | frames, stripes, small caps, pulsing, identical card rows removed |
| Touch targets from 44 px on the phone | done on the page | 44 pt controls, larger touch areas on pills and Retry |
| One signature gesture | done | "the person came online" |
| Eye checks on all widths, two rounds | first round done for the system page; Air on iOS checked in both themes | smoke screenshots 390 to 1720 px, both themes; XCUITest walk shots in `design/redesign/stage1/ios/air/` |
| axe, Lighthouse, measurements | pending | stage 7 of the brief, before delivery |
| Screens in all clients | in progress: the Air frame on iOS | stage 1 item 6, then stage 2 onwards |

## Tokens

The tables below are written by `design/system/build.py` from `tokens.json`. Change the tokens, not
the tables.

<!-- generated by design/system/build.py from tokens.json: edit tokens.json, not these tables -->

### Palette

Lowest contrast is the worst pair from the contrast rules in each theme; `build.py` fails below the threshold.

| Token | Light | Dark | Use | Lowest contrast as text (light / dark) |
| --- | --- | --- | --- | --- |
| `bg` | `#edf3f1` | `#151d26` | app background | ground for text |
| `surface` | `#ffffff` | `#1c252f` | main surface: list, conversation | ground for text |
| `raised` | `#ffffff` | `#1c252f` | buttons, sheets, popovers | ground for text |
| `sunken` | `#f1f5f4` | `#1c222a` | tiles, the command line, plates inside a surface; under a switch (its dark side stays a step below field-fill, design/contrast.json) | ground for text |
| `field-fill` | `#f1f5f4` | `#283541` | ground of a text field, the search field and the composer (kit subtle) | ground for text |
| `selected` | `#dff1eb` | `#293f52` | selected row, ground of a message that mentions you, the active tab's indicator | ground for text |
| `ink` | `#142321` | `#f3f6fa` | primary text, a quiet (ink) button | 12.85:1 on `service-plate` / 10.05:1 on `selected` |
| `ink-2` | `#49605d` | `#bbcbd7` | secondary text | 5.33:1 on `service-plate` / 6.56:1 on `selected` |
| `ink-3` | `#4b605d` | `#b5c8d6` | service text: time, captions | 5.72:1 on `selected` / 6.33:1 on `selected` |
| `on-ink` | `#ffffff` | `#12161b` | text on an ink button | 7.58:1 on `ink-pressed` / 8.24:1 on `ink-pressed` |
| `accent` | `#00675a` | `#94cbf7` | the action: a primary button's fill, links outside a bubble, the selected tab and item, progress, the caret, a row's leading icon, an unread counter; a theme's accent seed replaces it | ground for text |
| `on-accent` | `#ffffff` | `#12212b` | text and icons on an accent fill: a primary button's label, an unread counter's digits | 6.80:1 on `accent` / 9.50:1 on `accent` |
| `switch-on` | `#00675a` | `#42769e` | switch track when on, under a white knob: the action colour (the kit v2), its dark side darker than accent so the white knob keeps 4.5:1 | 6.05:1 on `bg` / 3.19:1 on `surface` |
| `line` | `#dce7e4` | `#344452` | separators | not used for text |
| `line-strong` | `#738481` | `#8096aa` | the border of a field and of a quiet button (3:1 as a graphic), never a separator | 3.11:1 on `service-plate` / 3.56:1 on `selected` |
| `live` | `#18743d` | `#71e499` | reachable now, leaves at once | 4.97:1 on `selected` / 6.88:1 on `selected` |
| `live-soft` | `#e9f7ee` | `#10301f` | ground under live | ground for text |
| `live-dot` | `#0c9569` | `#65cfad` | the presence dot on a tile or before a status word, a graphic at 3:1 on every ground of a row (design/contrast.json) | 3.25:1 on `selected` / 5.75:1 on `selected` |
| `transit` | `#884100` | `#ffca80` | on its way | 5.19:1 on `bubble-own-selected` / 5.15:1 on `bubble-own-selected` |
| `transit-soft` | `#fff0d4` | `#46341f` | ground under transit | ground for text |
| `danger` | `#a62426` | `#ffadaa` | broken, blocked, not sent | 5.02:1 on `bubble-own-selected` / 4.34:1 on `bubble-own-selected` |
| `danger-soft` | `#fdebeb` | `#492b35` | ground under danger | ground for text |
| `private` | `#5a3fb4` | `#b9a6ff` | a private message in a group: its lock and the words who sees it | 5.76:1 on `bubble-other-selected` / 5.06:1 on `bubble-other-selected` |
| `private-soft` | `#f0ecfb` | `#211b38` | ground under a private message in a group | ground for text |
| `focus` | `#2456d6` | `#86a8ff` | keyboard focus ring only | 5.53:1 on `bg` / 6.69:1 on `surface` |
| `scrim` | `#0c181d88` | `#03080e99` | dimmed background under sheets | not used for text |
| `tone-1` | `#0b6e4f` | `#5ccf9e` | author name in groups, initials on a tile | 4.81:1 on `bubble-other-selected` / 5.52:1 on `bubble-other-selected` |
| `tone-2` | `#3446a8` | `#9aa7f5` | author name in groups, initials on a tile | 6.24:1 on `bubble-other-selected` / 4.68:1 on `bubble-other-selected` |
| `tone-3` | `#8b3a7f` | `#df98d3` | author name in groups, initials on a tile | 5.37:1 on `bubble-other-selected` / 4.86:1 on `bubble-other-selected` |
| `tone-4` | `#7f530e` | `#e0b36a` | author name in groups, initials on a tile | 5.13:1 on `bubble-other-selected` / 5.50:1 on `bubble-other-selected` |
| `tone-5` | `#0e6b78` | `#6dccd8` | author name in groups, initials on a tile | 4.76:1 on `bubble-other-selected` / 5.73:1 on `bubble-other-selected` |
| `tone-6` | `#9b3b2b` | `#ef9a86` | author name in groups, initials on a tile | 5.29:1 on `bubble-other-selected` / 4.89:1 on `bubble-other-selected` |
| `fixed-white` | `#ffffff` | `#ffffff` | text and icons on media and call screens | 4.98:1 on `live-fill` / 4.86:1 on `switch-on` |
| `fixed-black` | `#000000` | `#000000` | video background | ground for text |
| `live-fill` | `#11804b` | `#15784a` | filled green button with a white icon (answer a call) | ground for text |
| `danger-fill` | `#bf3329` | `#b8352b` | filled red button with a white icon (decline a call) | ground for text |
| `media-control` | `#ffffff33` | `#ffffff33` | translucent control over media and calls | not used for text |
| `media-shade` | `#0f1218eb` | `#05070aeb` | in-app banner, dark shade over media | ground for text |
| `lock-top` | `#0f1218` | `#0c0f13` | flat ground of the call screens and the PIN lock, dark in both themes | ground for text |
| `lock-bottom` | `#1c222a` | `#171c22` | ground of your own camera tile on a call, a step lighter than lock-top | ground for text |
| `call-ground` | `#101820` | `#101820` | ground of an active call, the same in both themes (kit call.surface) | 16.26:1 on `call-control-on` / 16.26:1 on `call-control-on` |
| `call-control` | `#293846` | `#293846` | a round call control at rest (microphone, camera, speaker) on call-ground | ground for text |
| `call-control-on` | `#eaf6fc` | `#eaf6fc` | a round call control that is on; its icon is call-ground | ground for text |
| `call-tile` | `#23313d` | `#23313d` | ground of a participant tile and of your own camera tile on a call (kit calls lock-bottom) | ground for text |
| `call-speaking` | `#99cdf7` | `#99cdf7` | the 2 dp ring of the person speaking on a call tile | 7.88:1 on `call-tile` / 7.88:1 on `call-tile` |
| `call-ink` | `#f6f9fd` | `#f6f9fd` | the name and the words of a call screen, on call-ground | 11.37:1 on `call-control` / 11.37:1 on `call-control` |
| `call-ink-2` | `#d6e2f1` | `#d6e2f1` | the state of a call under the name, on call-ground | 10.14:1 on `call-tile` / 10.14:1 on `call-tile` |
| `call-mark` | `#9cdbcc` | `#9cdbcc` | the Khandaq mark in the top strip of a call, on call-ground | 11.43:1 on `call-ground` / 11.43:1 on `call-ground` |
| `call-link` | `#a5ecd2` | `#a5ecd2` | the words of a call's connection (direct, through a relay), on call-ground | 9.84:1 on `call-tile` / 9.84:1 on `call-tile` |
| `ink-hover` | `#35383d` | `#c5c8cd` | primary button under the pointer | ground for text |
| `ink-pressed` | `#525459` | `#abafb4` | primary button while pressed | ground for text |
| `ink-badge` | `#44464b` | `#b8bbc0` | counter ground inside a pressed ink pill | ground for text |
| `live-cell` | `#89bca7` | `#2c7052` | hour the contact was online, in the day strip | not used for text |
| `transit-tray` | `#fff0d4` | `#46341f` | ground of the On its way tray | ground for text |
| `bubble-own` | `#d4eee5` | `#244963` | own bubble, tinted from the brand teal | ground for text |
| `bubble-own-ink` | `#142321` | `#f3f6fa` | text in an own bubble | 11.26:1 on `bubble-own-selected` / 7.12:1 on `bubble-own-selected` |
| `bubble-own-meta` | `#49605d` | `#bbcbd7` | time, edited, sending, sent and delivered marks, sizes and other secondary text in an own bubble | 4.67:1 on `bubble-own-selected` / 4.64:1 on `bubble-own-selected` |
| `bubble-own-link` | `#142321` | `#f3f6fa` | link in an own bubble, underlined | 11.26:1 on `bubble-own-selected` / 7.12:1 on `bubble-own-selected` |
| `bubble-own-plate` | `#e4f6ef` | `#223a4b` | plate inside an own bubble: reply quote, file glyph, Play, call glyph | ground for text |
| `bubble-own-selected` | `#bdded3` | `#265779` | own bubble while its menu is open, chosen in a selection, or glowing | ground for text |
| `bubble-other` | `#ffffff` | `#26333f` | bubble of another person | ground for text |
| `bubble-other-ink` | `#142321` | `#f3f6fa` | text in another person's bubble | 12.50:1 on `bubble-other-selected` / 9.83:1 on `bubble-other-selected` |
| `bubble-other-meta` | `#49605d` | `#bbcbd7` | time, edited, sizes and other secondary text in another person's bubble, and in a private one | 5.19:1 on `bubble-other-selected` / 6.41:1 on `bubble-other-selected` |
| `bubble-other-link` | `#142321` | `#f3f6fa` | link in another person's bubble, underlined | 12.50:1 on `bubble-other-selected` / 9.83:1 on `bubble-other-selected` |
| `bubble-other-plate` | `#eaf0ee` | `#1a2632` | plate inside another person's bubble: reply quote, file glyph, Play, call glyph | ground for text |
| `bubble-other-selected` | `#dde3e1` | `#2f4050` | another person's bubble while its menu is open, chosen in a selection, or glowing | ground for text |
| `service-plate` | `#e0e6e4` | `#222b34` | plate under a day, the unread mark, a service line, the time of a large emoji | ground for text |
| `mark-seen` | `#006c69` | `#79ece0` | two checks of a message that was seen | 4.35:1 on `bubble-own-selected` / 5.47:1 on `bubble-own-selected` |
| `media-seen` | `#10b98f` | `#10b98f` | two checks of a seen message over a picture, on media-shade | 6.12:1 on `media-shade` / 6.93:1 on `media-shade` |
| `media-transit` | `#f0aa40` | `#f0aa40` | clock of a waiting message over a picture, on media-shade | 7.71:1 on `media-shade` / 8.72:1 on `media-shade` |
| `media-danger` | `#ff8b7e` | `#ff8b7e` | mark of a message not sent over a picture, on media-shade | 6.77:1 on `media-shade` / 7.66:1 on `media-shade` |
| `media-ink-2` | `#c9d6db` | `#c9d6db` | the second line of a viewer's header (the date and time, the page of a PDF) over a picture or its black, under the name in fixed-white | 10.34:1 on `media-shade` / 11.70:1 on `media-shade` |
| `shadow` | `#0f121847` | `#00000099` | shadow under overlays only (toast, dialog, sheet, a row being moved), never under resting elements | not used for text |

### Type roles

| Role | Family | Weight | Desktop px | Phone px | Android sp | iOS pt | iOS style | Use |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `display` | text | 600 | 22/28 | 24/30 | 22/26.4 | 28/32.2 | title2 | screen titles |
| `heading` | text | 600 | 15/20 | 17/22 | 16/20.16 | 17/21.42 | headline | names, section heads |
| `body` | text | 400 | 14.5/21 | 16/22 | 16/21.6 | 17/22.95 | body | message text, paragraphs |
| `label` | text | 500 | 13.5/18 | 14/18 | 15/20.4 | 15/20.4 | subheadline | buttons, field labels, list secondary lines |
| `caption` | text | 400 | 12/16 | 12.5/16 | 13/17.94 | 13/17.94 | caption1 | service text: time, sizes, counters, hints |
| `mono` | mono | 500 | 12/16 | 12.5/16 | 13/19.5 | 13/19.5 | caption1 | Tox IDs and public keys only, never times or counters |
| `mono-entry` | mono | 400 | 14/20 | 16/22 | 16/22 | 16/22 | body | a Tox ID typed or pasted into a field, at reading size |

Only on Android (`font.android-role`):

| Role | Family | Weight | Android sp | Use |
| --- | --- | --- | --- | --- |
| `button` | text | 600 | 16/20.8 | the label of a button |
| `navigation` | text | 500 | 12/15.6 | the label of a bottom tab |
| `time` | text | 400 | 12/15.6 | the time and the marks inside a bubble |
| `call-name` | text | 600 | 28/32.48 | the name of the other side on a call screen |
| `call-state` | text | 400 | 18/24.3 | the state of a call under the name |
| `tray-title` | text | 600 | 14/18.9 | the header of the On its way tray over the composer |
| `quote-title` | text | 600 | 14/18.9 | the author on the reply plate over the composer |
| `quote-text` | text | 400 | 14/18.9 | the words quoted on the reply plate over the composer |
| `author-name` | text | 600 | 14/18.9 | the author's name over a message in a bubble |
| `quote-name` | text | 500 | 13/17.55 | the name over a quote inside a bubble |
| `section-label` | text | 500 | 14/18.9 | the label over a section of a list |

Only on iOS (`font.ios-role`):

| Role | Family | Weight | iOS pt | iOS style | Use |
| --- | --- | --- | --- | --- | --- |
| `title` | text | 600 | 20/24 | title3 | the title of a bar or a page |
| `button` | text | 600 | 16/20.8 | callout | the label of a button |
| `time` | text | 400 | 12/15.6 | caption1 | the time and the marks inside a bubble |
| `navigation` | text | 500 | 11/14.3 | caption2 | the label of a bottom tab |
| `message` | text | 400 | 16/21.44 | body | message text and the composer |
| `call-name` | text | 600 | 28/32.48 | title1 | the name of the other side on a call screen |
| `call-state` | text | 400 | 18/24.3 | title3 | the state of a call under the name |
| `tray-title` | text | 600 | 14/18.9 | subheadline | the header of the On its way tray over the composer |
| `quote-title` | text | 600 | 14/18.9 | subheadline | the author on the reply plate over the composer |
| `quote-text` | text | 400 | 14/18.9 | subheadline | the words quoted on the reply plate over the composer |
| `author-name` | text | 600 | 14/18.9 | subheadline | the author's name over a message in a bubble |
| `quote-name` | text | 500 | 13/17.55 | footnote | the name over a quote inside a bubble |
| `section-label` | text | 500 | 14/18.9 | subheadline | the label over a section of a list |

### Font files

Each client bundles these files from `design/system/fonts` (SIL Open Font License) and loads a face by its PostScript name, read from the file.

| File | PostScript name | Family | Weight |
| --- | --- | --- | --- |
| `IBMPlexSansArabic-Regular.ttf` | `IBMPlexSansArabic` | arabic | 400 |
| `IBMPlexSansArabic-Medium.ttf` | `IBMPlexSansArabic-Medm` | arabic | 500 |
| `IBMPlexSansArabic-SemiBold.ttf` | `IBMPlexSansArabic-SmBld` | arabic | 600 |
| `IBMPlexMono-Regular.ttf` | `IBMPlexMono` | mono | 400 |
| `IBMPlexMono-Medium.ttf` | `IBMPlexMono-Medm` | mono | 500 |
| `IBMPlexSans-Regular.ttf` | `IBMPlexSans` | text | 400 |
| `IBMPlexSans-Medium.ttf` | `IBMPlexSans-Medm` | text | 500 |
| `IBMPlexSans-SemiBold.ttf` | `IBMPlexSans-SmBld` | text | 600 |

Offered by choice (`cascade.optional`), checked against the sha256 in `tokens.json`; only the clients named carry them.

| Family | File | PostScript name | Weight | Bytes | Clients |
| --- | --- | --- | --- | --- | --- |
| naskh | `NotoNaskhArabic-Regular.ttf` | `NotoNaskhArabic-Regular` | 400 | 158580 | ios, desktop, android |
| naskh | `NotoNaskhArabic-SemiBold.ttf` | `NotoNaskhArabic-SemiBold` | 600 | 157868 | ios, desktop, android |

### Themes

Derived by `tools/appearance/derive.py` from the seeds in `tokens.json`; every palette holds every contrast and separation rule, or the build fails. Black is the dark side with the black grounds.

| Theme | Side | Ground | Own bubble | Own ink | Other bubble | Accent | Switch | Seen |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Air (Воздух) | light | `#edf3f1` | `#d4eee5` | `#142321` | `#ffffff` | `#00675a` | `#00675a` | `#006c69` |
|  | dark | `#151d26` | `#244963` | `#f3f6fa` | `#26333f` | `#94cbf7` | `#42769e` | `#79ece0` |
|  | black | `#000000` | `#244963` | `#f7fafe` | `#0b1722` | `#94cbf7` | `#42769e` | `#79ece0` |
| Sand (Песок) | light | `#f7f1e6` | `#e0e9e1` | `#211f1e` | `#ffffff` | `#4f7356` | `#5a7f61` | `#40704a` |
|  | dark | `#221b12` | `#39463b` | `#f8f5f2` | `#36312b` | `#86b48c` | `#54805b` | `#88b98f` |
|  | black | `#000000` | `#1e2a1f` | `#f8f5f2` | `#1a1510` | `#86b48c` | `#54805b` | `#88b98f` |
| Emerald (Изумруд) | light | `#ecf4f0` | `#d7ece4` | `#1f201f` | `#ffffff` | `#007961` | `#007961` | `#00755d` |
|  | dark | `#0f201a` | `#284a40` | `#f2f7f5` | `#2a3430` | `#33bd9b` | `#00866b` | `#3ec4a2` |
|  | black | `#000000` | `#0a2d24` | `#f2f7f5` | `#0f1815` | `#00a786` | `#00866b` | `#3ec4a2` |
| Ink (Чернила) | light | `#ecf2f8` | `#cfe2f3` | `#1f2021` | `#ffffff` | `#17699a` | `#17699a` | `#18699a` |
|  | dark | `#111d2d` | `#2e445b` | `#f2f6fc` | `#2b323d` | `#5dacf7` | `#287ac1` | `#65b0f9` |
|  | black | `#000000` | `#13283c` | `#f2f6fc` | `#101620` | `#4594dd` | `#287ac1` | `#65b0f9` |
| Rose (Роза) | light | `#f6eff3` | `#f1d6e5` | `#201f20` | `#ffffff` | `#a94a71` | `#b4547a` | `#9a3e64` |
|  | dark | `#23191d` | `#543943` | `#f8f5f6` | `#362f32` | `#e58bad` | `#af5b7d` | `#e58bad` |
|  | black | `#000000` | `#361e27` | `#f8f5f6` | `#1a1417` | `#d27a9c` | `#af5b7d` | `#e58bad` |
| High contrast (Контрастная) | light | `#e6e8ec` | `#cde2f2` | `#202020` | `#ffffff` | `#0b5c8a` | `#0b5c8a` | `#1f6998` |
|  | dark | `#000000` | `#123a55` | `#f6f6f6` | `#20242a` | `#6fb7e8` | `#337dab` | `#6bb3e4` |
|  | black | `#000000` | `#123a55` | `#f6f6f6` | `#20242a` | `#6fb7e8` | `#337dab` | `#6bb3e4` |

Swatches of Your colours (`derive.swatches`): each derives with no warning over every theme above on its side; a swatch is the pair of its light and dark colours at one hue, the accent the same on both.

| Seed | Side | Lightness, chroma | Swatches, by hue |
| --- | --- | --- | --- |
| `accent` | both | 0.55, 0.13 | `#ae4c67` `#817200` `#588021` `#008474` `#00818c` `#007bab` `#9256a0` `#a54f83` |
| `bubble-own` | light | 0.925, 0.04 | `#f8e2ca` `#eee7c9` `#e2ebcd` `#d6eed6` `#cdefe2` `#c9efee` `#caedf9` `#d2eaff` `#dbe6ff` `#e5e2ff` `#f1dff9` `#fadcef` |
| `bubble-own` | dark | 0.39, 0.05 | `#564026` `#4d4525` `#41492a` `#344c34` `#274e41` `#1f4d4d` `#234b58` `#2d485e` `#384560` `#44405e` `#4f3d58` `#573a4d` |
| `bubble-other` | light | 0.87, 0.025 | `#e3ced3` `#e4cfcb` `#e1d1c4` `#dad4c2` `#d2d7c5` `#c9d9cc` `#c4dad5` `#c2d9dd` `#c6d7e3` `#ced4e5` `#d6d1e3` `#decfdc` |
| `bubble-other` | dark | 0.31, 0.03 | `#3d2a30` `#3e2b27` `#3c2d21` `#36301f` `#2e3321` `#253528` `#1f3531` `#1d3539` `#22323e` `#2a3040` `#322d3d` `#392b38` |
| `ground` | light | 0.965, 0.018 | `#ffeff3` `#ffefed` `#fdf1e8` `#f8f3e6` `#f2f5e8` `#ebf7ed` `#e7f8f4` `#e6f7fa` `#e9f5ff` `#eff3ff` `#f5f1fe` `#fbeff9` |
| `ground` | dark | 0.15, 0.02 | `#12080b` `#130807` `#110904` `#0e0b03` `#0a0c04` `#060e07` `#030e0b` `#020d10` `#040c13` `#080b14` `#0c0912` `#10080f` |

Separation (OKLab distance; `colour` leaves lightness out):

| Colour | From | At least | Measure | Warning |
| --- | --- | --- | --- | --- |
| `bubble-own` | `chat-ground` | 0.03 | oklab | blends |
| `bubble-other` | `chat-ground` | 0.03 | oklab | blends |
| `bubble-own` | `bubble-other` | 0.03 | oklab | sides |
| `bubble-own` | `private-soft`, `transit-tray`, `danger-soft` | 0.03 | oklab | meaning |
| `accent` | `live`, `transit`, `danger`, `private`, `focus` | 0.04 | colour | accent-meaning |
| `mark-seen` | `live`, `transit`, `danger`, `private`, `focus` | 0.04 | colour | accent-meaning |

Swatches of the whole app (task 56, `app-colours.swatches`): the neutral pair first, then a pair at each hue; each derives with no warning of its own over every theme above on its side.

| Seed | Side | Neutral; lightness, chroma | Swatches, the neutral one, then by hue |
| --- | --- | --- | --- |
| `bars` | light | 1; 0.955, 0.035 | `#ffffff` `#ffebea` `#ffece2` `#fdeed6` `#f1f3d8` `#e4f6e0` `#daf8ec` `#d6f8f9` `#dff4ff` `#e8f1ff` `#efeeff` `#fbe9ff` |
| `bars` | dark | 0.27; 0.3, 0.045 | `#262626` `#422424` `#402719` `#3a2b11` `#2f3014` `#21331d` `#12352a` `#0a3537` `#123240` `#202e44` `#2d2a43` `#38263c` |
| `screens` | light | 1; 0.992, 0.012 | `#ffffff` `#fffbfb` `#fffcfa` `#fffcf7` `#fdfdf4` `#f8fff7` `#f6fffb` `#f5ffff` `#f9fdff` `#fbfcff` `#fcfcff` `#fefbff` |
| `screens` | dark | 0.22; 0.22, 0.02 | `#1b1b1b` `#231717` `#221812` `#201a10` `#1b1b11` `#161d14` `#111e19` `#0f1d1e` `#111c22` `#151b24` `#1a1923` `#1f1820` |

The rules of a bar (`app-colours.bars.contrast`), on a person's bars only; the screens keep the rules above, and their `surface` stands apart from the grounds of the meanings:

| Colour | On | At least |
| --- | --- | --- |
| `bar-ink` | `bar` | 7.0 |
| `bar-ink-2` | `bar` | 4.5 |
| `bar-accent` | `bar` | 4.5 |
| `bar-selected` | `bar` | 3.0 |
| `bar-on-selected` | `bar-selected` | 4.5 |
| `bar-live` | `bar` | 4.5 |
| `bar-danger` | `bar` | 4.5 |
| `bar-focus` | `bar` | 3.0 |
| `surface` | `live-soft`, `transit-soft`, `danger-soft`, `private-soft` | 0.03 (OKLab) |

### Type uses

| Use | Role, weight | Scales with |
| --- | --- | --- |
| `message-text` | `body` 400 (phone: `message` 400) | message |
| `composer` | `body` 400 (phone: `message` 400) | message |
| `author-name` | `label` 600 (phone: `author-name` 600) | message |
| `quote-name` | `label` 600 (phone: `quote-name` 500) | message |
| `quote-text` | `caption` 400 | message |
| `forward-line` | `label` 500 | message |
| `message-meta` | `caption` 400 (phone: `time` 400) | message |
| `large-emoji` | `emoji-phone`, `emoji-desk` | message |
| `service-line` | `caption` 500 | interface |
| `chat-title` | `body` 600 (phone: `heading` 600) | interface |
| `conversation-header` | `heading` 600 | interface |
| `list-secondary` | `label` 400 | interface |
| `presence` | `caption` 400 | interface |
| `screen-title` | `display` 600 (phone: `title` 600) | interface |
| `section-head` | `heading` 600 | interface |
| `button` | `label` 500 (phone: `button` 600) | interface |
| `menu-item` | `label` 500 (phone: `body` 400) | interface |
| `settings-title` | `body` 400 | interface |
| `settings-explanation` | `label` 400 | interface |
| `in-app-band` | `label` 500 | interface |
| `day-mark` | `caption` 500 (phone: `time` 500) | interface |
| `person-name` | `body` 500 | interface |
| `person-role` | `caption` 500 | interface |
| `file-name` | `label` 600 | message |
| `counter` | `caption` 600 (phone: `time` 600) | interface |
| `reaction-count` | `caption` 600 | message |

### Type scale

Presets: XS 87.5 %, S 93.75 %, M 100 %, L 112.5 %, XL 125 %; default M. Messages 80 to 200 %, the interface 85 to 150 % (100 to 200 % on the desktop), in steps of 5 %. Message text is never above 48 px, or above what the system's scale alone makes its role when that is larger; the accessibility layout of a conversation starts at 1.3. Line spacing: compact 1.25, normal 1.375, relaxed 1.5.

### Font cascade

The first face of the chain that has a character draws it. Arabic-first interfaces: `ar`, `fa`, `ur`, `ps`, `pnb`, `sd`, `ug`. Our own words take the choice naskh in the naskh-first interfaces: `sd`; plex in the others.

| Latin | Arabic | Interface | Chain |
| --- | --- | --- | --- |
| plex | plex | default | `text`, `arabic`, `system` |
| plex | plex | arabic-first | `arabic`, `text`, `system` |
| plex | naskh | default | `text`, `naskh`, `arabic`, `system` |
| plex | naskh | arabic-first | `naskh`, `arabic`, `text`, `system` |
| plex | system | default | `text`, `system` |
| plex | system | arabic-first | `text`, `system` |
| system | plex | every | `ui`, `arabic`, `system` |
| system | naskh | every | `ui`, `naskh`, `arabic`, `system` |
| system | system | every | `ui`, `system` |

`ui` is the system's interface face (SF Pro, Roboto, the desktop's UI font); the reference counts Latin, Greek and Cyrillic for it and no Arabic. An interface face that draws Arabic too (Segoe UI, DejaVu Sans) gives the same result on the desktop by runs: a run of Arabic script takes the faces of the choice for Arabic. The choice for Latin is for people's words; our own words stay Plex.

### Spacing, radius, stroke

Spacing scale, px (`--kq-space-N`, `KQSpace.xN`): 2, 4, 6, 8, 10, 12, 14, 16, 20, 24, 28, 32, 40, 48, 64.

| Spacing | px |
| --- | --- |
| `page` | 16 |
| `chat` | 12 |
| `row-block` | 10 |
| `row-inline` | 14 |
| `row-gap` | 12 |
| `bubble-block` | 9 |
| `bubble-inline` | 12 |
| `related` | 4 |
| `between` | 10 |
| `section` | 16 |
| `card` | 15 |
| `media-gap` | 3 |

| Radius | px |
| --- | --- |
| `tick` | 2 |
| `small` | 4 |
| `control` | 7 |
| `field` | 8 |
| `card` | 10 |
| `sheet` | 14 |
| `bubble` | 16 |
| `bubble-inner` | 6 |
| `round` | 999 |
| `tail` | 4 |
| `card-phone` | 16 |
| `sheet-phone` | 24 |
| `button-android` | 24 |
| `button-ios` | 14 |
| `field-android` | 18 |
| `field-ios` | 16 |
| `composer` | 20 |
| `call-tile` | 18 |
| `query-ios` | 13 |
| `query-android` | 25 |
| `tray` | 16 |
| `hero-disc` | 27 |
| `call-self` | 14 |
| `strip-thumb` | 11 |
| `file-glyph` | 12 |

| Ratio | share |
| --- | --- |
| `avatar-corner` | 0.34 |
| `bubble-width` | 0.94 |
| `call-portrait` | 0.48 |
| `call-portrait-corner` | 0.28 |

| Stroke | px |
| --- | --- |
| `hairline` | 1 |
| `strong` | 1.5 |
| `focus` | 2 |
| `icon` | 1.8 |
| `mark` | 1.4 |
| `rule` | 3 |

### Elevation

Overlays only, drawn in `shadow`; resting elements have no shadow.

| Elevation | x, y, blur (px) |
| --- | --- |
| `lift` | 0, 8, 24 |
| `toast` | 0, 10, 30 |
| `dialog` | 0, 24, 60 |
| `sheet` | 0, -10, 30 |

### Sizes and breakpoints

| Size | px |
| --- | --- |
| `target-ios` | 44 |
| `target-android` | 48 |
| `row-phone` | 77 |
| `row-phone-compact` | 56 |
| `row-desk` | 56 |
| `row-desk-compact` | 44 |
| `list-column` | 352 |
| `text-measure` | 760 |
| `bubble-measure` | 520 |
| `bubble-min` | 120 |
| `icon` | 20 |
| `tile-phone` | 48 |
| `tile-header` | 40 |
| `tile-row` | 44 |
| `tile-sender` | 32 |
| `tile-desk` | 32 |
| `tile-compact` | 28 |
| `control` | 36 |
| `control-small` | 28 |
| `field` | 40 |
| `chip` | 32 |
| `badge` | 20 |
| `mark` | 18 |
| `icon-small` | 16 |
| `dot` | 8 |
| `bar` | 6 |
| `time-column` | 44 |
| `time-column-phone` | 38 |
| `switch-width` | 40 |
| `switch-height` | 24 |
| `switch-knob` | 18 |
| `switch-ios-width` | 41 |
| `switch-android-width` | 49 |
| `switch-android-height` | 29 |
| `switch-android-knob` | 20 |
| `switch-android-inset` | 5 |
| `pin-cell` | 52 |
| `id-field` | 92 |
| `compose-max` | 132 |
| `dialog` | 420 |
| `grip-width` | 36 |
| `grip-height` | 5 |
| `link-mark` | 30 |
| `emoji-phone` | 48 |
| `emoji-desk` | 40 |
| `hours` | 168 |
| `hour-cell` | 12 |
| `hour-cell-tall` | 28 |
| `skeleton-line` | 12 |
| `avatar-large` | 96 |
| `qr-compact` | 160 |
| `qr-module-min` | 2 |
| `qr-max` | 400 |
| `theme-card` | 104 |
| `theme-card-height` | 80 |
| `presence-dot` | 12 |
| `bar-android` | 64 |
| `bar-ios` | 56 |
| `tabs-android` | 68 |
| `tabs-ios` | 52 |
| `call-button` | 60 |
| `call-button-incoming` | 64 |
| `call-top` | 54 |
| `icon-composer` | 22 |
| `voice-play` | 48 |
| `menu-row` | 54 |
| `hero-disc` | 88 |
| `icon-bar` | 22 |
| `page-button` | 50 |
| `page-field` | 52 |
| `settings-row` | 48 |
| `hero-tile` | 54 |
| `state-badge` | 72 |
| `strip-thumb` | 57 |
| `file-glyph-width` | 40 |
| `file-glyph-height` | 44 |
| `pin-dot` | 14 |
| `pin-key` | 54 |
| `call-portrait` | 190 |
| `call-detail` | 310 |
| `qr-page` | 268 |
| `you-action` | 76 |
| `signin-portrait` | 88 |

| Breakpoint | max-width px |
| --- | --- |
| `phone` | 760 |
| `tablet` | 1100 |

### Motion

| Duration | ms |
| --- | --- |
| `tap` | 120 |
| `state` | 200 |
| `layout` | 280 |
| `reveal` | 440 |
| `stagger` | 90 |
| `press` | 90 |
| `delivery` | 130 |
| `record-cancel` | 140 |
| `back` | 160 |
| `theme` | 160 |
| `tray` | 180 |
| `open` | 210 |
| `sheet` | 220 |

| Easing | cubic-bezier |
| --- | --- |
| `out` | 0.2, 0.8, 0.2, 1 |
| `standard` | 0.4, 0, 0.2, 1 |
| `enter` | 0.2, 0, 0, 1 |
| `exit` | 0.4, 0, 1, 1 |

With reduced motion every duration is capped at 120 ms and the stagger is 0.

<!-- end of generated tables -->
