# Emoji: what Khandaq never offers, and Hide emoji of living beings (task 27)

Which emoji no Khandaq client offers or draws, whatever the settings, and which ones Settings > Hide emoji of living
beings takes away, on Android, iOS, macOS, Windows and Linux.

Status: **contract, 6 December 2026.** Written for the owner's task 27 of that day: "есть функция скрыть эмодзи с
изображениями, в настройках, жаловались на то что он не все скрывает с изображениями, так же надо удалить все эмодзи
где есть гейские флаги, с рогами красные как бесы, и все что противоречит религии Ислам изучи подумай." The
coordinator reviewed the categories and decided the open questions the same day (section 9); the owner may overrule
any of them, and each is then one edit of `apply` in the rules. The rows are SET-03 and SET-15 of
[PARITY.md](PARITY.md).

## 0. Decisions in one screen

| # | Decision | Rule |
|---|---|---|
| E1 | One rule, three ports | `tools/emoji/emoji_rules.json` holds every code point and sequence; `emoji_reference.py` is the reference; `emoji_vectors.json` holds 4018 emoji with their class and the hand-written cases. Each client embeds tables generated from the rules and tests against every vector (8). |
| E2 | How a text is cut | Into units: a flag, a keycap, or an emoji with its selectors, skin tones and tags, joined by U+200D to the next (2). |
| E3 | Three classes | `removed` before `living` before `shown`, read on the unit without U+FE0E, U+FE0F and the skin tones, so that every spelling and every skin tone of an emoji is one (2). |
| E4 | Removed, for everyone | LGBT imagery, devils and demons, the aliens of 17.08, intoxicants and pork, idols, amulets and fortune-telling, sorcery, the obscene, gambling, smoking, swimwear, and the symbols and festivals of other religions. Regardless of the setting (3). |
| E5 | Living beings, by the setting | Faces, people, animals, things shaped as a being or carrying a face, signs drawn with a person, flags that carry a being. Not hands, body parts without a head, hearts, plants or food (4). |
| E6 | Where | The pickers, the quick reactions, the reaction pickers of iOS, Android and the desktop, recents, and every text and reaction Khandaq draws. No client has emoji search or emoji suggestions; the desktop's shortcodes follow the picker (5). |
| E7 | Received messages | A hidden unit is not drawn; the spaces around it are joined. When nothing visible is left, the message says "Emoji hidden" in the language of the app. The history keeps the message as it came (6). |
| E8 | What we write | The composer never keeps a removed emoji, so nothing Khandaq sends, copies or forwards carries one. The living beings are a matter of what one sees, and are sent as typed (6.3). |
| E9 | Reactions | Ours never use a hidden emoji. A received reaction with a hidden emoji is not drawn, nor counted on a chip (6.4). |
| E10 | The setting covers messages | With Hide emoji of living beings on, the living beings in messages and reactions are not drawn either. This is the complaint: today the setting only thins the pickers (1, 9). |

## 1. What the clients do today

Read on master `59aaee99`: each client's picker (its library, its pack or its list, with its filters as written in
its code) classified by `emoji_reference.py`.

| Client | Picker | Setting on, still offered | Setting off, removed by this contract but offered | Messages |
|---|---|---|---|---|
| Android | com.vanniktech:emoji-google 0.9.0 (Emoji 13.0), 1715 emoji. The setting drops the categories Smileys and People and Animals and Nature; `KhandaqEmojiFilter` always drops 36 symbols, devils and pairs and 10 same-sex sequences | 96: the crab, lobster, shrimp and squid (Food), the fish on a line, the dolls, the teddy bear, the joker, the masks, the Statue of Liberty, the moai, the carousel horse, the moons and the sun with a face, the wind's face, both snowmen, eleven signs with a person, the pirate flag, 45 flags with a being, and every emoji of section 3 that lives outside those two categories | 33 and 50 of their skin tones: the middle finger, the sign of the horns, the mage, vampire and zombie, alcohol, bacon, the moai, the nazar, the crystal ball, the slot machine, the love hotel, the festivals | Drawn as they came; a blocked joined sequence is drawn as its members side by side |
| Desktop | The emojione smiley pack, 832 emoji. The setting drops what starts with a code point of those two Android categories; `BLOCKED_SINGLES` and `BLOCKED_SEQUENCES` as on Android | 39, as on Android, and the flag of Spain | 16: alcohol, the festivals, the slot machine, the love hotel, the middle finger, the crystal ball, the moai | As on Android |
| iOS | `EmojiKeyboardView`, 239 emoji of its own, which no button opens (the composer's button opens attachments; the system keyboard types emoji). **No filter at all.** The reaction bar's expand button opens the system emoji keyboard and takes the first emoji typed | All 107 faces, devils and creatures of its panel; the whole system keyboard for a reaction | 16 in its own panel: 😈 👿 👹 👺 👻, the sign of the horns, ✝️ 🕉️ ☸️ ✡️ 🔯 🕎, 🍺 🍻 🥂 🍷; 312 RGI emoji for a reaction | Drawn as they came |
| All | Quick reactions | The faces go (the lead, 04.12.2026); the heart, the hands and the fire stay | None | |

The other way round: with the setting on, Android hides 108 and the desktop 73 emoji that are not living beings (hands,
hearts, plants, body parts without a head, the speech balloons), because they share a category with faces. With this
contract they come back (E5, 4.2).

## 2. Units and classes

### 2.1 Units

`units(text)` cuts a text into emoji units, in code points, in order, never overlapping:

1. Two regional indicators (a flag), or one alone, with the extenders after them.
2. A keycap: `0` to `9`, `#` or `*`, then U+FE0E or U+FE0F if there is one, then U+20E3.
3. A member, or a skin tone that no emoji took, with its extenders; then, as many times as they come, U+200D and a
   member with its extenders. A joiner that no member follows ends the unit before it.

A **member** is U+00A9, U+00AE, U+203C to U+3299 without U+20D0 to U+20FF, and U+1F000 to U+1FAFF without the skin
tones and the regional indicators (the ranges of `KhandaqJoinedEmoji` and `smileypack.cpp`, with the two signs
added). An **extender** is U+FE0E, U+FE0F, U+20E3, a skin tone U+1F3FB to U+1F3FF, or a tag U+E0020 to U+E007F.
Every one of the 3953 RGI emoji of Unicode 17.0 is exactly one unit; the builder refuses the rules otherwise.

The units are cut by code points and not by the grapheme rules of each system: Qt 5.12 (the Windows build) ends a
character at a joiner before an emoji newer than Unicode 10, and the three systems ship three Unicode versions.

### 2.2 Classes

`bare(unit)` is the unit without U+FE0E, U+FE0F and the skin tones. `classify(unit)` is

- `removed` when a code point of the bare unit is removed or the bare unit contains a removed sequence;
- else `living` when a code point is living or the bare unit contains a living sequence;
- else `shown`.

A joined sequence follows its members: 👩‍🚀 is living by 👩, 🧑‍🎄 is removed by 🎄, 🧛‍♀️ by 🧛. Sequences are matched by
containment of the bare form: 👨‍👨 takes every family with two fathers, whatever children follow.

### 2.3 Functions

| Function | Meaning |
|---|---|
| `offered(item, hide)` | A picker, the quick reactions or a reaction of ours may offer or use the item: none of its units is removed, nor living while `hide` is on. A text item with no unit (":)") is offered. |
| `drawn(text, hide)` | The text as drawn: each removed unit, and each living one while `hide` is on, left out whole. The spaces around it are joined: when a U+0020 follows it and a U+0020 or a line break comes before it (or it starts the text), the following space goes; when it ends the text or a line and a U+0020 comes before it, that space goes. Nothing else changes. |
| `hidden_note(text, hide)` | The message shows "Emoji hidden": the text had something visible and `drawn` leaves only white space (Unicode White_Space), U+200B to U+200D, U+2060, U+FE0E, U+FE0F, U+FEFF. |
| `typed(text)` | The text as the composer keeps it and as it is sent, copied or forwarded: the removed units left out, nothing else, the spaces neither. |
| `quick_reactions(hide)` | The quick reactions ❤️ 👍 👎 😂 😮 😢 🔥 that are offered: with the setting on, ❤️ 👍 👎 🔥. |

## 3. Removed for everyone

Each category is a group of `removed` in the rules, with `apply` and who decides. The reasoning in short; the full
list of code points and sequences is in the rules (`python3 -I tools/emoji/emoji_reference.py --table`).

| Category | Emoji | Why | Decision |
|---|---|---|---|
| LGBT | 🏳️‍🌈 🏳️‍⚧️ ⚧️, 👬 👭 and 👨‍🤝‍👨 👩‍🤝‍👩 in every skin tone, 👨‍❤️‍👨 👩‍❤️‍👩 👨‍❤️‍💋‍👨 👩‍❤️‍💋‍👩 in every skin tone, every family with two fathers or two mothers, 👰‍♂️ (man in a bridal veil), 🧔‍♀️ (woman with a beard), 🫃 (pregnant man) | Imagery of same-sex relations and of changing one's sex. The last three were added (Emoji 13.0 to 14.0) for that reason; imitating the other sex is cursed (al-Bukhari 5885). The mixed and gender-neutral couples and families stay, as living beings | The owner's words |
| Devils and demons | 😈 👿 👹 👺 👻 🤘 | The horned faces; the oni and the tengu, demons of Japanese folklore; the ghost, the dead walking the earth, against the belief in the barzakh; the sign of the horns, the devil's horns with the hand | The owner's words; 🤘 is an addition of this contract |
| Aliens | 👽 👾 | No religious ground: removed with the devils since a user's request of 17.08.2026 and kept so that nothing returns unasked | The owner may move them to the living beings |
| Intoxicants and pork | 🍶 🍷 🍸 🍹 🍺 🍻 🍾 🥂 🥃 🥓 | Wine and every intoxicant (al-Ma'ida 5:90) and the toasts and celebrations built on them; pork (al-Baqara 2:173). Tea, coffee, milk, mate and soft drinks stay | This contract |
| Idols, amulets, fortune-telling | 🗿 🧿 🪬 🔮 ♈ to ♓ ⛎ | The moai statue; the nazar and the hamsa, amulets against the evil eye (tamima); the crystal ball and the zodiac, asking a soothsayer | This contract; the zodiac since 17.08 |
| Sorcery and the undead | 🧙 🪄 🧛 🧟 | Sihr; the undead. Genies, fairies, elves, merpeople, trolls, superheroes are fantasy and stay as living beings | This contract |
| Obscene | 🖕 🏩 | An obscene insult; a room rented for zina | This contract |
| Gambling | 🎰 | Maysir (al-Ma'ida 5:90); the slot machine has no other use | This contract |
| Smoking | 🚬 | Most contemporary fatwas forbid it for the harm it does (al-Baqara 2:195). The no-smoking sign 🚭 stays | The coordinator, 06.12.2026 |
| Swimwear | 👙 🩱 🩲 | Swimwear that does not cover the awra; other clothes stay | The coordinator, 06.12.2026 |
| Worship of other religions | ✝️ ☦️ ✡️ 🔯 🕎 🕉️ ☸️ ☯️ 🪯 ⛪ 🕍 🛕 ⛩️ | Symbols and houses of the worship of other religions, as removed on Android and the desktop since 17.08.2026; 🪯 (the khanda) added. 🛐 (place of worship) stays: it is generic and Muslims use it for prayer | The coordinator, 06.12.2026 (9.1) |
| Festivals of other religions | 🎄 🎅 🤶 (and 🧑‍🎄) 🎃 🎋 🎍 🪔 | Christmas, Halloween, the Shinto tanabata tree and kadomatsu, the Diwali lamp. **🎄 and 🎅 are removed although Russian speakers use them for the New Year** | The coordinator, 06.12.2026 (9.1) |

What stays, and why, because someone will ask: 🕌 🕋 ☪️ 📿 🤲 🙏 🛐 (ours; 🛐 is drawn with a person and goes with
the setting); 🌈 alone (the rainbow is a sign of creation); 💒 (a wedding); 👼 😇 (living beings: they go with the
setting); 🔥 (the lead kept it among the quick reactions); 🫦 💋 (a body part, not a person); 🥠 (a biscuit); ☮️ ⚛️ 🔱
(not worship); national flags with a cross, a star of David or another religion's emblem (9.2); musical instruments,
the notes and the bell, and dice, mahjong and hanafuda (9.3, `apply: false` in the rules).

## 4. Living beings (the setting)

### 4.1 What the setting takes away

The rule follows the narration of Ibn Abbas, "the image is the head; when the head is cut off it is no image"
(al-Bayhaqi, as-Sunan al-Kubra), and the label of the setting in Arabic, "ذوات الأرواح" (beings with a soul): what has
a head or a face goes.

| Group | Emoji | Note |
|---|---|---|
| Faces | every smiley 😀 to 🫪, the cat faces, the monkeys, 💀 ☠️ ☺️ ☹️, 💩 🤖 🤡, the creatures | A face is a head, drawn or stylised |
| People | every person, role, profession, sport, couple and family, 👤 👥 🗣️, the fantasy people, 🫂 🫃 🫄 🫅 🫈 | Every skin tone and gender sign and every joined sequence that starts with them |
| Animals | every mammal, bird, fish, reptile, amphibian and insect, the microbe, the crustaceans of the Food group, the fish on a line 🎣 | |
| Figures | 🧸 🪆 🎎 🎏 🪅 🃏 🎭 🗽 🗿 🎠 ⛄ ☃️ 🌚 🌛 🌜 🌝 🌞 🌬️ 🎃 | Shaped as a being or carrying a face |
| Signs | ♿ 🚮 🚯 🚷 🚸 🚹 🚺 🚻 🚼 🛂 🛃 🛐 | Drawn with a person |
| Flags | 🇦🇨 🇦🇩 🇦🇮 🇦🇱 🇦🇷 🇦🇸 🇧🇲 🇧🇹 🇧🇿 🇨🇶 🇨🇽 🇩🇲 🇪🇦 🇪🇨 🇪🇬 🇪🇸 🇫🇯 🇫🇰 🇬🇸 🇬🇹 🇭🇷 🇯🇪 🇰🇮 🇰🇾 🇰🇿 🇱🇰 🇲🇩 🇲🇪 🇲🇸 🇲🇹 🇲🇽 🇵🇫 🇵🇬 🇷🇸 🇸🇭 🇸🇽 🇹🇦 🇹🇨 🇺🇬 🇺🇾 🇻🇬 🇻🇮 🇿🇲 🇿🇼, Wales, and the pirate flag by its skull | The design carries a person, an animal or a face, however small. Bolivia, Venezuela, Mayotte and Saint Pierre and Miquelon are drawn with or without their arms depending on the vendor and stay |

### 4.2 What the setting keeps

Hands and gestures (👍 👎 🤲 🙏 🙌 ✋ 🤝 🫶 💪 ✍️ 🤳 💅), body parts without a head (👀 👁️ 👂 👃 👄 👅 🦵 🦶 🦷 🦴 🧠 🫀
🫁 👣), animal parts (🐾 🪶 🪽 🐚 🐽), hair components, hearts, plants and flowers, food (🍤 🍣 🍗 🦪), the speech
balloons. The lead decided on 04.12.2026 that the hands, the heart and the fire stay among the quick reactions; this
contract gives the pickers the same rule. Today the pickers of Android and the desktop hide them with the faces,
because they share a category; the coordinator confirmed the change (9.5).

## 5. Where the rules apply

| Surface | Removed | Living, while the setting is on |
|---|---|---|
| Android picker (vanniktech): categories and the skin-tone popup | Never offered: each emoji is filtered, never a whole category; the variants of an emoji the rules offer are offered too (the library's variants share their emoji's class, KhandaqEmojiSurfacesTest) | Never offered; a category left empty is dropped, as today |
| Android recents | Never shown: the library finds a recent in the set it was installed with (`EmojiManager.findEmoji`), which holds only what the rules offer with the setting; an open chat's picker keeps its recents until it is made again | Same |
| Desktop picker (smiley packs) | Never offered | Never offered |
| Desktop shortcodes (`:tearsofjoy:`) and ASCII smileys (`:)` drawn as ☺) | Not turned into a picture | Not turned into a picture: the text stays |
| iOS emoji panel (`EmojiKeyboardView`; since 22.12.2026 the categories of the Android picker's set in its order, without the skin tones, `EmojiSetTables` written from `sources/android_emoji_google_0.9.0.txt`) | Never offered: each emoji is filtered, never a whole category; the rules leave no category empty (`EmojiPanelTests`) | Never offered |
| iOS recents (22.12.2026, 5.1) | Never shown: the panel shows the recents it finds among what its categories offer with the setting, read again each time it comes up | Same |
| iOS system keyboard | Cannot be filtered by an app; what it types goes through the composer (6.3) | Typed as the person chose |
| Quick reactions | Never offered | The faces go |
| iOS reaction picker (the expand button) | Opens the iOS emoji panel, filtered, in the place of the quick reactions and the card of the menu, under the message (B2, 12.12.2026; it was the keyboard of a hidden field, which came up under the menu that stayed); no keyboard, so nothing is typed there | Same |
| Android reaction picker (the button at the end of the quick reactions, MSG-07, 12.12.2026) | Opens the Android picker's panel (vanniktech's `EmojiView` over the categories the rules filter, its recents as the picker's), without its backspace, in the place of the quick reactions and the card of the menu, under the message, as on iOS | Same |
| Desktop reaction list (the button at the end of the quick reactions) | Every emoji the picker of the field offers, in the place of the quick reactions and the menu (MSG-07, 12.12.2026) | Never offered |
| iOS push previews (the notification extension) | Not drawn: the extension carries the rules and reads the setting from the Keychain (`living`, mirrored by the app at each start and switch) | Same |
| Messages: bubbles, reply quotes, the pinned bar, the chat list preview, notifications, group names and topics, status lines | Not drawn (`drawn`) | Not drawn |
| Reactions on a message | Not drawn, not counted | Not drawn, not counted |
| Search of emoji, emoji suggestions | None on any client | None |

### 5.1 The recents of the iOS panel

Since 22.12.2026 (main: the iOS panel as the Android picker) the iOS panel has the tabs of the Android picker: the
recents, then the eight categories of its set, the backspace at their end. It opens on the recents, or on the first
category while there are none, as vanniktech's `EmojiView` does. The recents follow its `RecentEmojiManager`: the newest
first, each once, at most 40. A pick from the list of a reaction adds nothing (Android's AirReactionList has a listener of
its own, and the library adds a recent only in its popup's). The recents shown do not move while their page is shown;
the page takes the new order when it is opened again.

They are kept on the phone alone, in the profile's own settings (`ProfileSettings.emojiRecents`, in the profile's
encrypted database), so each space has its own, they go when the profile is deleted, and nothing of them is in
UserDefaults or in the second space's settings file. Export profile's backup does not carry them: it takes the look of
`ProfileSettings` alone, and a restore writes `ProfileSettings` anew. Android keeps its recents in the preferences of
the space (`Spaces.preferences`), which its backup leaves out as well.

## 6. Received messages and what we write

### 6.1 What is drawn

A received message, from an older Khandaq or another Tox client, is drawn as `drawn(text, hide)`: the hidden units
are left out, the spaces around them joined. When nothing visible is left (`hidden_note`), the bubble, the preview and
the notification say **"Emoji hidden"** in the meta ink, in the language of the app: en "Emoji hidden", ru "Эмодзи
скрыто", ar "رمز تعبيري مخفي", zh "表情已隐藏" (the Arabic and Chinese wait for proof-reading, as every string). The
same holds for our own older messages.

Why not something else:

- **A placeholder glyph** (◌, □, the replacement character): the redesign bans geometric shapes and other
  pseudo-graphics from the interface (`scripts/check-forbidden-glyphs.py`), and a box reads as a broken font.
- **The emoji's name**: it spells out the very thing removed ("rainbow flag"), and it needs the CLDR names in four
  languages on every client.
- **An icon of our own inline**: no system notification can draw one, and it costs an image span on every client.
- **Leaving it out** draws nothing of it anywhere, needs no glyph and no table of names, and is what the names
  contract already does with emoji ([NAMES.md](NAMES.md)). The line "Emoji hidden" keeps a message of nothing but
  hidden emoji from looking empty or lost.

### 6.2 The history

Messages are kept as they came: a group's history is signed and synchronised between members
([DESIGN-ngc-signed-history-sync.md](../DESIGN-ngc-signed-history-sync.md)), and the setting can be turned off. Only
what is drawn changes, at every drawing.

### 6.3 The composer, sending, copying and forwarding

The composer keeps `typed(text)`: a removed emoji typed with the system keyboard or pasted does not enter the field
(the caret stays where the person typed), so Khandaq never sends one. Copy and Forward carry `typed(text)` of the
message too, so Khandaq never hands one on. A text that is empty after `typed` is not forwarded. The living beings are
the reader's choice: they are typed, sent, copied and forwarded as they are.

An edit opens with `typed` of the words it edits, so its field shows no removed emoji either. Words saved as they came
into the field are no edit, even when the message held removed emoji: nothing is sent. A caption saved empty is
deleted for everyone (task 24); one that came in empty because its words were removed emoji alone is unchanged, never
deleted.

### 6.4 Reactions

Our own reaction is always `offered`. A received reaction whose emoji is hidden is not drawn and not counted on any
chip; nobody can join it. An own reaction of before this change with a removed emoji is not drawn; choosing another
reaction replaces it as today.

## 7. The words of the setting

The detail line under Hide emoji of living beings says what it does now, on every client:

| | Text |
|---|---|
| en | Hides faces, people, animals and figures in emoji panels, reactions and messages. Hands, hearts and plants stay. Alcohol, idols, sorcery, devils, LGBT symbols and symbols of other religions are always hidden. |
| ru | Скрывает лица, людей, животных и фигуры в наборах эмодзи, реакциях и сообщениях. Руки, сердца и растения остаются. Алкоголь, идолы, колдовство, черти, ЛГБТ-символика и символы других религий скрыты всегда. |
| ar, zh | Written with the client work and marked for proof-reading, as every Arabic and Chinese string. |

iOS adds: "The system emoji keyboard cannot be filtered." The words follow the owner's answers on section 9.

## 8. One rule, three ports

- `tools/emoji/emoji_rules.json`: the data. A code point or a range FIRST..LAST per entry, a sequence as its code
  points; a glyph after them for the reader. `apply` turns a removed category on or off.
- `tools/emoji/emoji_reference.py`: the functions of section 2.
- `tools/emoji/build_emoji_vectors.py`: writes `emoji_vectors.json` only when the reference agrees with every case
  written there by hand (20 unit cases, 52 drawn, 6 typed, 9 notes, 13 offered, 263 single emoji by hand), and refuses
  rules that name a code point no RGI emoji holds (U+263B ☻ allowed), a flag no system has, or an RGI emoji that is not
  one unit. `--check` runs in `design/check.sh`.
- `tools/emoji/emoji_vectors.json`: 315 removed, 2173 living and 1530 shown emoji: every RGI emoji of Unicode 17.0
  (`sources/rgi_emoji.txt`, `snapshot_rgi.py` from the ICU of macOS), every emoji and variant of the Android picker
  (`sources/android_emoji_google_0.9.0.txt`) and of the desktop's packs; the cases; the quick reactions; the SHA-256 of
  the rules they were built from.
- `tools/emoji/gen_emoji_tables.py` writes the tables every client embeds from the rules: the code points as merged
  ranges, the sequences, the quick reactions and the SHA-256 of the rules (`KhandaqEmojiTables.java` on Android,
  `EmojiRulesTables.swift` on iOS, `emojirulestables.h` on the desktop); `--check` runs in `design/check.sh`. Each
  client ports the functions and tests every vector: the classes of all 4018 emoji, both settings for every case,
  the SHA-256 of its tables against the vectors', and its picker against `offered`.
- A new Unicode version: refresh `rgi_emoji.txt` on a Mac with the new system, rebuild; the builder names a new person
  or animal only through the classes, so a reviewer reads the `shown` list for new beings.

## 9. Decisions of 6 December 2026

The coordinator decided the questions this contract left open; the owner may overrule any of them, and each is one
edit of `apply` in `emoji_rules.json` and a rebuild of the vectors.

1. **Other religions: removed.** The symbols of worship (✝️ ☦️ ✡️ 🔯 🕎 🕉️ ☸️ ☯️ ⛪ 🕍 🛕 ⛩️ 🪯), as on Android and the
   desktop since 17.08, and the festivals (🎄 🎅 🤶 🎃 🎋 🎍 🪔). **🎄 and 🎅 are removed although Russian speakers use
   them for the New Year.** They are hidden in messages from non-Muslim contacts too. 🛐 stays (generic; Muslims use it).
2. **National flags** with a cross, the star of David (🇮🇱) or the papal keys (🇻🇦): kept. They are national symbols,
   not worship.
3. **Kept, `apply: false`:** musical instruments, the notes and the bell (🎵 🎶 🎷 🎸 🎹 🎺 🎻 🎼 🥁 🔔 🪇 🪈 🪉 🪊 🪕 🪗
   🪘): the scholars differ on instruments, the duff is allowed at a wedding, and a picture is neither playing nor
   listening; the notes also stand for a nasheed. Dice, mahjong and hanafuda (🎲 🀄 🎴): played with and without
   stakes, unlike the slot machine. **Removed:** the cigarette 🚬 and swimwear 👙 🩱 🩲.
4. **The 45 flags with a being** go with the setting: it is chosen by the person and strict by design.
5. **Hands, hearts and plants** come back to the pickers with the setting on (4.2), and **the setting covers
   messages and reactions** (E10).
6. The aliens 👽 👾 and the sign of the horns 🤘 are removed (3).

## 10. The order of the work

1. This contract and the vectors (one commit).
2. Then one commit per client: the generated tables and the functions, a test red on the old code (the emoji each
   picker offers that the rules hide) and green after, the pickers, quick reactions, reactions, the composer, the
   drawing of messages, the setting's words; screenshots of the picker and the reactions with the setting on and off.
   PARITY SET-03 and SET-15 in each.
