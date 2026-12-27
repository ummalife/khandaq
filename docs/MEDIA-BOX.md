# The box of a photo or a video alone in its bubble

Version 2, 16.12.2026 (redesign v2: the picture inset in its bubble, section 4); version 1, 15.12.2026 (inbox #170 and
#177); how it opens, by every way in, since 22.12.2026 (section 7). A photo or a video that is not part of an album
stands in its bubble in one
box, the same on Android, iOS and the desktop. Before, iOS and the desktop drew it at most 240 by 300 in its own shape,
so a picture of a phone's screen stood 138 wide with its caption wrapped every two or three words, while Android drew it
300 by 400 in a shape held between 3:4 and 16:9 (the owner's decision of 15.12.2026: Android's box, about four fifths of
a phone's screen, as another messenger draws one).

| File | What it is |
|---|---|
| `tools/media-box/build_media_box_vectors.py` | the reference of sections 2 to 4 and its cases |
| `tools/media-box/media_box_vectors.json` | the vectors every client's tests read; `--check` keeps them as made |

## 1. What it covers

A photo or a video alone in its bubble, ours and theirs, before its bytes too (the box of its kind, docs/LARGE-FILES.md
section 11.1, PARITY MED-20) and after them. Not an album (DESIGN-media-albums.md), not a circle (MED-19), not a file
shown by its name.

## 2. The box

Its units are the client's: dp on Android, points on iOS, pixels at the scale of the interface on the desktop.

1. The shape of the picture is its width over its height as it shows, upright (a turn the file asks for applied; a
   video as it plays). It is held between **3:4** and **16:9**: a taller picture takes 3:4, a wider one 16:9. A picture
   whose shape is not known yet takes the shape of its kind, 4:3 for a photo and 16:9 for a video (docs/LARGE-FILES.md
   section 11.1, vectors `fileKind`).
2. The box is **300** wide and as high as that shape makes it, rounded half up: from 169 (16:9) to 400 (3:4). It is
   never higher than **400**, which the shapes of rule 1 never reach. A half goes up from the picture's own width and
   height, never from a shape rounded first: 2560 by 1600 stands 300 by 188 (187.5), and 1200 by 894 stands 300 by
   224 (223.5).
3. A picture smaller than the box takes the box all the same: the box is by the shape, never by the pixels.
4. A bubble that may not be 300 wide and its two insets (section 4) takes the box down in proportion: as wide as the
   bubble may be less its insets, as high as the shape makes that width, rounded half up from the box's own numbers:
   a box of 300 by 225 where the bubble leaves 158 stands 158 by 119 (118.5).

## 3. The picture in it

The picture fills its box, never stretched or squashed: a picture whose shape rule 1 kept shows whole; a taller one
shows its middle at 3:4 (its top and its bottom go), a wider one its middle at 16:9 (its sides go). The `cut` of the
vectors is that part in the picture's pixels, by the shape and not by the box rounded to whole units, so a picture of
16:9 shows whole in its box of 300 by 169.

The **viewer** (MED-03) shows the whole picture, uncut, at its own shape: what the box leaves out is there.

## 4. The bubble around it and the caption under it

Version 2 (redesign v2, 16.12.2026, the kit's photo message): the picture stands **4** in from each edge of its bubble,
its corners rounded **12**, so a picture's bubble is its box and 8: 308 around a box of 300. A caption in the same
bubble stands **10** in from each edge of the bubble, 6 in from the edges of the picture: 288 under a box of 300, the
box less 12. A text's bubble keeps its padding of **12** at the sides of its words.

Version 1 (15.12.2026): the picture filled its bubble from edge to edge, square at the bubble's corners, and a caption
stood between the bubble's paddings of 12: 276 under a box of 300.

## 5. The vectors

`media_box_vectors.json` (`version` 2): `widest`, `highest`, `narrowestShape`, `widestShape`, `unknownShape`,
`padding` (a text's), `inset`, `radius` and `captionInset` are the numbers of sections 2 and 4; each case gives the kind
(`kind`: photo or video), the picture (`picture`: width and height in pixels, upright; `[0, 0]` while its shape is not
known) and how wide its box may be (`widest`: the widest its bubble may be less the two insets), and expects the box
(`box`), the part of the picture it shows (`cut`; null for a picture of no known shape), the width of its bubble
(`bubble`) and the width of a caption (`caption`). A client reads all of them in its tests: its box, its cut where it
cuts the picture itself, the width of its bubble and the width its caption wraps at.

`pending`, by client, names the fields of `expect` a client does not draw yet: its test leaves them out of every case,
and nothing else. Version 2 is pending on the desktop (`bubble`, `caption`) until its stage of the redesign; a client
takes its name out of `pending` in the commit that brings the insets (iOS: 18.12.2026).

## 6. The clients

| Client | The box | Before 15.12.2026 |
|---|---|---|
| Android | `MediaBox.box` in dp from the picture's width and height, set by `AirFileEntry.size`; `AirEntryMetaLayout` takes it down in a narrower bubble; the picture `CENTER_CROP`; a caption with the margins of `AirFileEntry.captionMargins`. Tests: `MediaBoxTest`. | The same box, but a video stood at 16:9 whatever its shape, an upright one cut to a strip of its middle: its shape is read from its header now (`VideoPreview.uprightSize`). |
| iOS | `MediaBox.box` in points (`LoadingImageView.previewBox`), `MediaBox.within` in `BubbleView` within the room between the insets (`AirBubbleLayout.pictureRoom`); the picture aspect-filled, 4 in from the bubble's edges (`AirBubbleMetrics.pictureInset`), its corners of 12 painted in the bubble's fill (`BubbleView.pictureCorners`) under the bubble's own corners, which a picture's square corners pass a little (painted in the log's ground, cut over a wallpaper that is not flat, as before); a caption and a transfer under it 10 in (`AirBubbleMetrics.sideUnderPicture`, `AirBubbleLayout.inner`), what stands over it 12 (`innerOver`). Tests: `MediaBoxTests` (every field), `AirBubbleTests.testAPictureStandsInItsBubble`. | At most 240 by 300 in the picture's own shape, so a picture of a phone's screen stood 138 wide and its caption 114; a narrower bubble cut the picture's sides. |
| Desktop | `Air::MediaBox` in pixels at the interface's scale; `FileTransferWidget` reads the part of the picture its box shows and takes it down in a narrower bubble (`previewBox`); a caption within `ChatLine::layoutEntry`. Tests: `test_airmediabox`. | At most 240 by 300 in the picture's own shape, never larger than the picture; before its bytes as wide as a bubble's measure (520). |

Version 2: Android draws the insets, the corners and the caption of section 4 (`AirFileEntry`, `AirEntryMetaLayout`;
redesign v2), and iOS (`AirBubbleLayout`, `BubbleView`; redesign v2, 18.12.2026); the desktop draws version 1 until its
stage of the redesign (`pending`).

Since 27.12.2026 Android takes a half up from the numbers themselves (section 2, rules 2 and 4): `MediaBox.box` from
the picture's width and height, and `AirEntryMetaLayout` in a narrower bubble, both in whole numbers
(`MediaBox.halfUp`), as the desktop does; it rounded the shape and the ratio as floats, which missed the half of some
(1200 by 894 stood 300 by 223). iOS rounds in doubles from whole numbers, one division, which keeps the half.

An album keeps its own rule (DESIGN-media-albums.md section 4.1): on the phones the box's 300 (points on iOS since
26.12.2026, MED-28; dp on Android), laid out at the room of a narrower bubble; on the desktop the width of the
conversation.

## 7. Opening it

Since 22.12.2026 (accessibility, A-02 of the audit of 21.12.2026). A tap opens what the box shows, and every way a
person reaches the box does what a tap and a long press do:

1. A tap opens it: a photo in the viewer (MED-03), a video in the player (MED-04). While messages are being chosen, a
   tap chooses its message or lets it go, as a tap on the rest of its row does, and opens nothing. On a phone, where
   its message takes the double-tap reaction, a finger's tap opens it once a second tap can no longer come, and a
   double tap puts the reaction and opens nothing (docs/QUICK-REACTION.md section 2.4); the desktop opens at the
   first click.
2. A long press does what a long press on the rest of its row does: its message's menu opens, Select in it.
3. A screen reader reaches the box as a button with a name: the box itself, or the entry of its message where the
   client makes that entry one element. Its double tap is the tap of rule 1 and its double tap and hold the long press
   of rule 2. Switch Access and a keyboard do the same: Enter, Space or the middle of a D-pad is the tap, and held, the
   long press.
4. A box before its bytes (docs/LARGE-FILES.md section 11.1) keeps its first action on a tap, by every way in, and has
   a name too.
5. Where the focus of a keyboard, of Switch Access or of a D-pad stands on the box, a ring shows it: the focus colour
   and the focus stroke of the kit, in the box's own corners; nothing at rest or under a finger. A screen reader draws
   its own.

| Client | Opening it |
|---|---|
| Android | The box is a button of its own after the entry's sentence (`AirFileEntry`), named by its kind, "Photo" or "Video" (`media_label_photo`, `media_label_video`), the box before its bytes too (`AirFileEntry.showBefore`). `MediaTap`, set on the picture by `MediaTap.set` in each row of a photo or a video: a finger's tap and long press read by its gestures, as before, and every other way in through the picture's own click and long click. Where its message takes the double-tap reaction, the row of the message holds a finger's tap and clicks the picture once the window of a double tap has passed (`AirQuickReaction`, docs/QUICK-REACTION.md section 2.4; test `QuickReactionGestureTest`). Its focus ring (`MediaTap.ring`) is its foreground: `kq_stroke_focus` in `kq_focus` in the corners of the picture (`AirBubbleLayout.PICTURE_RADIUS_DP`), drawn while it is focused. Tests: `MediaTapTest`; on a device `MediaOpenDeviceTest`. Before 22.12.2026 the picture took a finger's touch alone: TalkBack's double tap, Switch Access and a keyboard's Enter did nothing, TalkBack read it as a button with no name, and a keyboard's focus on it did not show. |
| iOS | The entry of a photo or a video is one element of VoiceOver, said by its sender, its time and its file's name, and a button once its file is here; its double tap opens it (`ChatGenericFileCell.accessibilityActivate`). Where its message takes the double-tap reaction, a finger's tap on the picture (`AirWaitingTapButton`) waits for the double tap of the log to fail and opens then; its own tracking still shows the press and its action is dropped, while VoiceOver's activation, Switch Control and a keyboard open it at once (`QuickReactionTaps`, docs/QUICK-REACTION.md section 2.4; tests `QuickReactionWaitingTapTests`). Not checked against rules 2, 4 and 5 yet. |
| Desktop | Not checked against this section yet. |
