# What a photo or a video carries when it is sent

A photo a phone takes holds more than its picture: where it was taken (GPS), the make, the model and the serial number
of the phone and its lens, the name of its owner, the date and the time to the second, the software that edited it,
comments, a small copy of the picture (a thumbnail, which may show what a crop cut away), and other pictures after its
end. A video holds the place, the device and the date too. None of it is needed to see the picture, and all of it
would leave with a photo sent byte for byte.

This contract says what a photo or a video sent as media keeps (its picture, which way up it is, its colours) and what
it loses (everything else); that a file sent as a file goes as it is; how each kind of file is cleaned, the same way
on Android, iOS and the desktop; and what the privacy policy says about it. The reference and the vectors are
[tools/media-metadata/](../tools/media-metadata/):

    python3 -I tools/media-metadata/build_media_metadata_vectors.py --check
    python3 -I tools/media-metadata/build_media_metadata_vectors.py --report FILE   # what it holds, is it clean
    python3 -I tools/media-metadata/build_media_metadata_vectors.py --clean IN OUT  # cleaned as a client must

Decided on 10 December 2026 (photo-metadata audit of wave 10.12). **Version 2**, decided on 12 December 2026 after the
privacy policy named the exceptions of version 1 (#1254), takes them away: a HEIF or an AVIF keeps only the picture it
shows (section 3.5.1), a WebM, Matroska or AVI video is not media (section 6), and a file chosen with File goes byte
for byte on every client (section 1). Section 10 is what each client does and what it changes (version 2 at its end);
section 11 lists what this contract leaves open. Until all three clients ship version 2 they do what version 1 says,
and so does the privacy policy (section 9). The cases of version 2 are vector groups of their own, `heif` and
`otherVideos`, so that the tests of a client still on version 1 stay green; its port of version 2 runs them.

## 1. Media and files

A send is **media** when the person sends a photo or a video as one: picked from the gallery or the photo picker,
taken with the camera, in an album, after a crop, a turn or a drawing, shared into Khandaq from another app as a photo
or a video, a picture pasted or a picture of the screen on a computer, a circle (docs/VIDEO-MESSAGES.md), and a photo
or a video forwarded from a chat where it came as one. Media is cleaned (sections 2 to 6) as the last step before its
copy for sending is offered, whatever made it.

A send is a **file** when the person chose a document: the File entry of the attach menu (MED-23), the Files app or a
document picker, "Open in" Khandaq from another app, a file forwarded as a file. A file goes byte for byte, with
whatever it holds: the person chose the document, and a photographer who sends an original wants its data. It goes
so on every client, to a person and to a group alike, up to the limit of the chat (docs/LARGE-FILES.md); one over
that limit is refused with it, never made smaller (version 2: iOS made a large video chosen with File for a group
smaller, section 11). A file whose name says a picture is still drawn as one by the receiver (docs/LARGE-FILES.md
section 11.1); that does not make it media at the sender.

Forwarding keeps what the message was: a photo that came as media is cleaned again when it is forwarded (cleaning a
clean file changes nothing, section 5), so metadata that an older client left in it is not passed on to a third
person; a file stays a file.

## 2. Kinds, by their bytes

The cleaning is chosen by the first bytes of the file, never by its name (vectors `kinds`):

| Kind | First bytes | Cleaned by |
|---|---|---|
| `jpeg` | `FF D8 FF` | section 3.1 |
| `png` | `89 50 4E 47 0D 0A 1A 0A` | section 3.2 |
| `gif` | `GIF87a` or `GIF89a` | section 3.3 |
| `webp` | `RIFF`, 4 bytes, `WEBP` | section 3.4 |
| `bmff` | a box type `ftyp`, `moov`, `mdat`, `wide`, `free` or `skip` at bytes 4 to 7: MP4, QuickTime, 3GP, HEIF, HEIC, AVIF | section 3.5 |
| `other` | anything else: BMP, TIFF, a camera's raw file, WebM, Matroska, AVI, ... | section 6 |

## 3. What stays and what goes

Three decisions hold for every kind:

- **Which way up.** The orientation stays, as the one tag left where the format keeps it as a tag (the Exif of a JPEG,
  the eXIf of a PNG), and as it is where the format keeps it in its structure (the `irot` and `imir` of a HEIF, the
  matrix of a video's track header). The pixels are not turned for it: turning means decoding and encoding again,
  which costs quality, time and memory for nothing the tag does not do. An edit (section 4) turns the pixels and
  leaves no orientation. **Every receiver honours the orientation tag** wherever
  it draws a photo: in the chat, in an album, in the viewer, in a poster.
- **No date.** The date and the time a photo or a video was taken go, with every other date in it (the Exif's
  DateTime, DateTimeOriginal, DateTimeDigitized, their offsets and fractions, the GPS date, XMP dates, a PNG's tIME,
  a video's ©day and creation date keys), and the creation and modification times of a video's movie, tracks and media
  become 0. The time a photo was taken tells, with the photo, where its sender was at that time, and over a few photos
  when they were where; it is metadata of the person, not of the picture. The message has a time of its own, which
  the chat shows. A receiver that saves the photo dates it by the save.
- **The colours stay.** The ICC profile stays as it is (a JPEG's APP2 ICC_PROFILE, a PNG's iCCP, sRGB, gAMA, cHRM and
  cICP, a WebP's ICCP, a GIF's ICCRGBG1012, a HEIF's `colr`, a video's colour boxes). A phone's camera writes in Display
  P3 more and more; without its profile a receiver draws it as sRGB, and its colours go dull. A profile describes a
  colour space, not a person, a place or a time. What it may name: the maker of the profile (Apple's Display P3 says
  `appl`), and a profile calibrated for one device may name that device; such a profile stays too (section 11).

### 3.1 JPEG

Cleaned without decoding: the entropy-coded data, the tables and the frame go byte for byte; only segments are
dropped, rewritten or written (`strip_jpeg`, vectors `jpeg`). The walk reads the first picture of the file, from SOI to
its EOI: fill bytes before a marker are dropped, an SOS segment runs to the end of its entropy-coded data (its `FF 00`
and its restart markers inside), and a file without a frame or a scan, or one cut short, cannot be walked (section 6).

What goes out, in this order:

1. SOI.
2. The first APP0 that starts `JFIF\0`, without its thumbnail: when it holds one (its thumbnail sides are not 0, or it
   is longer than its 14 bytes), its first 12 payload bytes and two zero sides. A JFIF shorter than 14 bytes is
   dropped.
3. When the first APP1 that starts `Exif\0\0` says an orientation of 2 to 8 in its first directory (tag 0x0112, type
   SHORT, count 1; vectors `orientation`), an APP1 written anew: `Exif\0\0` and the TIFF of that orientation alone,
   big-endian, one directory of one entry and no next directory (`rules.orientationTiffHex`). An orientation of 1,
   none, another type or count, a value out of range or an Exif that cannot be read writes nothing.
4. In their order, every other segment of the picture except APP0 to APP15 and COM, but the ICC profile (APP2
   `ICC_PROFILE\0`, every piece of it) and Adobe (APP14 `Adobe`, whose transform says how to read the colours of a
   CMYK or YCCK file) stay among them as they are: DQT, DHT, DAC, DRI, SOFn, SOS with its data, DNL.
5. EOI, and nothing after it.

So these go: the Exif (place, device, owner, serial numbers, lens, dates, maker notes, comments, the thumbnail of IFD1),
XMP and extended XMP, IPTC (APP13), JFXX thumbnails, MPF (APP2) and the pictures after EOI it points to (an HDR gain
map, a depth map, a second picture), a motion photo's video and a phone's trailer after EOI, comments, and every other
APPn.

### 3.2 PNG

`strip_png`, vectors `png`: the signature; IHDR; an eXIf written anew with the TIFF of the orientation alone when the
first eXIf says one of 2 to 8; then in their order the chunks that draw the picture, `rules.pngKept`: PLTE, IDAT, IEND,
tRNS, cHRM, gAMA, iCCP, sBIT, sRGB, cICP, mDCV, cLLI, bKGD, pHYs, sPLT, hIST, and acTL, fcTL, fdAT of an animated PNG.
Nothing after IEND. So tEXt, zTXt and iTXt (XMP among them, a screenshot's "Software"), eXIf, tIME and every private
chunk (Apple's iDOT) go. CRCs are not checked; the eXIf written has its own.

### 3.3 GIF

`strip_gif`, vectors `gif`: the header, the screen descriptor and its colour table, every picture with its colour
table and data, the graphic control and plain text extensions, and the application extensions NETSCAPE2.0 and
ANIMEXTS1.0 (how often it loops) and ICCRGBG1012 (its profile); nothing after the trailer. Comments and every other
application extension (an XMP's `XMP DataXMP`) go.

### 3.4 WebP

`strip_webp`, vectors `webp`: in their order the chunks VP8, VP8L, VP8X, ANIM, ANMF, ALPH and ICCP; EXIF, XMP and every
other chunk go; the EXIF (0x08) and XMP (0x04) flags of VP8X are cleared and the size of the RIFF is counted again;
nothing after the RIFF. The orientation of a WebP's EXIF goes with it: the decoders of the clients do not read it.

### 3.5 MP4, QuickTime, 3GP, HEIF and AVIF

Cleaned in place (`strip_bmff`, vectors `bmff`): the file keeps its length and every byte where it was, so no chunk
offset and no item location has to be counted again, and a video of 2 GB is cleaned by writing a few kilobytes. To
**blank** a box is to give it the type `free` and set every byte after its size to 0; a player passes over it.

- **In the movie** (`moov`), each track, each fragment (`moof`, `traf`) and the boxes that hold them: `udta` (QuickTime
  user data: ©xyz, loci, ©mak, ©mod, ©day, a phone's own boxes), `meta` (QuickTime keys:
  `com.apple.quicktime.location.ISO6709`, `.make`, `.model`, `.software`, `.creationdate`; iTunes-style items) and
  `uuid` (XMP, a camera's own data) are blanked.
- The creation and modification times of `mvhd`, `tkhd` and `mdhd` become 0 (version 0: 4 bytes each; version 1: 8).
- **A track that is not a picture or a sound** (its `mdia/hdlr` says another handler than `vide`, `pict` or `soun`,
  `rules.bmffKeptHandlers`): a track of timed metadata (an iPhone's `mebx`, a GoPro's GPS, a drone's places), a
  timecode (a time of day), text, chapters. Its `trak` is blanked and the bytes of its samples, as its sample table
  names them (`stsz` or `stz2`, `stsc`, `stco` or `co64`), become 0. A sample outside the media data (`mdat`), or a
  fragmented file with such a track, cannot be cleaned in place (section 6). `pict` is the track of an image
  sequence, the frames of an animated AVIF (version 2): version 1 dropped it, and an animated AVIF made by libheif
  then kept one frame in ffmpeg and showed another picture than its own in ImageIO (checked on 12 December 2026).
- **At the top**: `udta`, `uuid`, `prft` (a wall-clock time) and `mpvd` are blanked. `mpvd` holds the video of a
  motion photo in a HEIF or an AVIF (Google's Motion Photo format: an MP4 with a place, a device and a date of its own),
  as the video after a JPEG's EOI does (section 3.1); version 2. A `meta` is blanked too, unless its handler is `pict`:
  that is the picture of a HEIF or an AVIF, cleaned by section 3.5.1.
- Everything else stays as it is: the samples of the picture and the sound, the sample descriptions with their colour
  boxes, the edit lists, the track header's matrix (the turn of a video).

### 3.5.1 A HEIF or an AVIF picture

The picture a viewer shows is the primary item (`pitm`) and what it is made of. Every other item is metadata or
another picture, and goes (version 2; version 1 emptied the metadata items alone). The reference reads the meta
(`heif_layout`): the items and their types (`iinf`), their places (`iloc`), the primary item, the references between
items (`iref`), the properties (`ipco`) and the items each belongs to (`ipma`), the entity groups (`grpl`) and the
item data (`idat`). Its items then fall in three sets (`heif_parts`, vectors `heif`, `expectKept` and
`expectDropped`):

- **Kept**: the primary item; every item a kept item takes as an input (a reference `dimg`, `rules.heifInputs`: the
  tiles of a grid, the inputs of an overlay or of a tone map); every auxiliary picture of a kept item (a reference
  `auxl` from it to a kept item, `rules.heifAuxiliary`) whose `auxC` says it is the transparency
  (`rules.heifKeptAuxiliaryTypes`); until the set grows no more. A file whose primary item is missing, or is a
  metadata item, cannot be cleaned.
- **Metadata**: every item of type `Exif`, `mime` (XMP) or `uri ` (`rules.heifEmptiedItems`), as in version 1.
- **Dropped**: every other item: a thumbnail (`thmb`), an auxiliary picture that is not the transparency (a depth or
  disparity map, Apple's HDR gain map, a portrait or a segmentation matte), a tone map (`tmap`) and its gain map, the
  other eye of a stereo pair, the other pictures of a burst or a collection.

What is written, in place and in this order (`clean_heif`):

1. The bytes of every metadata and every dropped item, where `iloc` places them (in the file or in `idat`), become
   zeros; an Exif item begins with `rules.emptyExifItemHex` (a TIFF header offset of 0 and a TIFF with an empty
   directory).
2. The `infe` of every dropped item says it is hidden (bit 0 of its flags, `rules.heifHiddenFlag`), as the tiles of a
   grid already are: no viewer lists it as a picture of its own (vectors `expectHidden`).
3. Every reference from a dropped item takes the type `free` (`rules.heifDroppedReference`), its items and its length
   as they were: no viewer takes the zeros for a thumbnail, a depth map or a gain map. A reference from a metadata
   item (`cdsc`) stays (vectors `expectReferences`, `type from>to`).
4. Every entity group that names a dropped item (the `altr` of a tone map and its picture, a `ster` pair, a burst) is
   blanked.
5. Every user description property (`udes`, `rules.heifDescriptions`: a language, a title, a description and tags)
   keeps its version and its flags, and every other byte of it becomes 0: its four texts are empty, its length is the
   same. It is not blanked to free space: an association marked essential to a property a reader does not know makes
   it refuse the item.

So these go besides the Exif and the XMP: the thumbnail (which may show what a crop cut away, as a JPEG's does), the
depth map and the mattes (the shape of the people in it), the HDR gain map (the photo is drawn in standard range, as a
JPEG is after section 3.1), the other pictures, a title and a description. The picture, its tiles, its transparency,
its turn (`irot`, `imir`), its colour (`colr`: an ICC profile or `nclx`) and every other property stay. A primary
item that is a tone map keeps its gain map, as an input of the picture shown; no phone is known to write one so.

What stays of a dropped item: its entry in `iinf` and `iloc` (removing one would move every byte after it), its
properties in `ipco` and its associations in `ipma`. They say its size, its codec's configuration and what kind of
auxiliary picture it was, not what it showed; and an image item stripped of its properties breaks the rule that every
image item has its size (`ispe`), which a reader may check for every item, shown or not.

Not cleaned in place (section 6): a file with an item placed in another file, built from another item's bytes
(construction method 2) or of an extent of no length (to the end) or past its place; a byte to empty that is a byte of
a kept item; an association that names a property past `ipco`; a box of the meta cut short.

Checked on 12 December 2026 on a Mac: a HEIC that ImageIO wrote with a thumbnail, a disparity map, Apple's HDR gain
map, an orientation of 6, GPS, a make and a date, and HEIC and AVIF files that libheif 1.23 (`heif-enc`) wrote with
transparency, a thumbnail with its own transparency, a description, and a grid of 8 tiles, cleaned by the reference.
ImageIO and libheif draw the same pixels as before, the same way up, with the transparency; neither finds a thumbnail,
a depth map or a gain map any more (version 1 left all three); libheif reads an empty description; exiftool finds no
Exif, XMP or GPS, only the ICC profile and the boxes.

## 4. Pictures made anew

A client that encodes a picture anew (a crop, a turn, a drawing, a picture scaled down for a group, a pasted picture,
a picture of the screen, a HEIC turned into a JPEG) cleans what its encoder wrote, as any media (section 1). An
encoder may add what this contract takes away: uCrop copies the place, the device and the dates of the original into
a crop (`ImageHeaderParser.copyExif`), UIKit writes an Exif of its own (the orientation, the resolution, the colour
space, the sides) and an empty IPTC, Qt writes the text of a QImage as comments and PNG text. An edit draws the
picture upright, so it leaves with no orientation; an encoder that wrote the turn as a tag instead (UIKit for a photo
it did not draw) leaves that tag alone after the cleaning.

## 5. Clean means that cleaning changes nothing

A file is clean when cleaning it gives the same bytes (`is_clean`, vectors `clean`): every output of the reference is
clean, so a client may check before it offers a copy, and a test may check any file a client made. A JPEG with an
Exif of orientation 1 alone is not clean (the Exif goes), nor one whose Exif holds the orientation and the resolution
(as an encoder writes it).

## 6. What cannot be cleaned

When the walk of section 3 cannot read a file (`expectUnreadable` in the vectors), or its kind is `other`:

- **A picture** the system can decode is encoded anew from its pixels, upright, as a JPEG (a PNG when it has
  transparency), and that is cleaned (section 4). BMP, TIFF and a camera's raw file go this way.
- **A video** of kind `bmff` that cannot be cleaned in place is written again by the system's muxer with its picture
  and its sound only (iOS `AVAssetExportSession` with a passthrough preset, Android `MediaExtractor` and `MediaMuxer`,
  no new dependency), and that is cleaned.
- **A video of kind `other`** (WebM, Matroska, AVI, an MPEG transport stream, ...) is not media (version 2): no
  client cleans one in place, and none can write it again without a new library. It is offered as a file, as below
  (vectors `otherVideos`). Version 1 sent a WebM, Matroska or AVI video as it was, under a media name.
- What cannot be decoded or written again is **not sent as media**: the client says that the photo or the video could
  not be prepared, and offers to send it as a file. Sent so, it goes byte for byte under its own name; the receiver
  draws it by that name (docs/LARGE-FILES.md section 11.1), so a WebM, a Matroska or an AVI video is still drawn as a
  video, as before.

Why WebM, Matroska and AVI are offered as files and not cleaned in place: no phone camera writes one, and AVFoundation
reads neither WebM nor Matroska (checked on macOS on 12 December 2026), so an iPhone cannot even play one; they come
from other apps: a browser's recording, OBS, a muxer that turned a phone's video into one (ffmpeg writes the phone's
place into Tags and its date into DateUTC), an old camera. What they hold lies in places a rule of a few lines does not
reach: Matroska's Tags, Attachments, Chapters, Info (a date, a title, the software, file names) and the names of its
tracks, in elements whose size may be unknown (a browser's live recording), under a CRC-32 that a change breaks, with
the blocks of a subtitle track among the frames; an AVI's LIST INFO and IDIT, a camera's Exif in `strd`, a maker's
own LIST, a text stream in `movi`. The receiver sees the same video either way; the person sees one question before it
goes, as for any video that cannot be prepared. Section 11 keeps the outline of an in-place rule for when such videos
prove common.

## 7. Names

A media item leaves with a name the client makes, not the name of its source: a phone names a photo by the moment it
was taken (`IMG_20261201_091530.jpg`, `PXL_20261201_061530123.jpg`), which section 3 takes out of the file. The name is
`photo_`, or `video_`, eight random hex digits and the extension of its kind as section 2 found it (`jpg`, `png`,
`gif`, `webp`, `heic`, `mp4`, `mov`, ...), so that the receiver's kind by name (docs/LARGE-FILES.md section 11.1)
agrees with its bytes. iOS already names a photo to a group so. A file keeps its name.

The stem and the extension are read from the bytes of the item as it goes, after its cleaning (`media_name`, vectors
`names`):

| The bytes | Name |
|---|---|
| `jpeg`, `png`, `gif`, `webp` | `photo_`, extension `jpg`, `png`, `gif`, `webp` |
| `bmff` with a top-level `meta` (a full box) whose handler is `pict`: a HEIF or an AVIF photo | `photo_`, extension `avif` when the major brand is `avif` or `avis`, else `heic` |
| `bmff` without one, and with a track of its movie whose handler is `vide` | `video_`, extension `mov` when the major brand is `qt  ` or the file has no `ftyp` (an older QuickTime file), `3gp` when it starts with `3g` (3GPP, 3GPP2), else `mp4` |
| `bmff` with neither (sound alone: a voice note, a song) | no photo or video: it is not media, and keeps its name |
| `other` (section 6) | a picture encoded anew is `photo_` with `jpg` (`png` with transparency); a video is not media and, sent as a file, keeps its name (version 1 named a WebM, Matroska or AVI video `video_` with the extension of its source) |

The major brand is the first four bytes of the first `ftyp` at the top of the file. A circle keeps the name of its own
contract (docs/VIDEO-MESSAGES.md section 2).

## 8. The poster and the circle

The poster in the tail of a BEGIN (docs/LARGE-FILES.md section 11.3) and the wallpaper photo (design/DESIGN.md "Your
photo") keep their stricter rule: no APPn but JFIF, no ICC profile. A circle's file (docs/VIDEO-MESSAGES.md section 2)
is media and is cleaned too; the clients already write one with no place, no device and no date beyond the container's
own, and cleaning it zeroes that date as well.

## 9. The privacy policy

web/privacy.html (and every translation of it) says, in a section of its own after "Data stored on your device"
(`id="media"`, published on 12 December 2026, once every client did what this contract says):

> **Photos and videos you send.** A photo or a video you send as a photo or a video (from your gallery or camera, in
> an album, after cropping or drawing on it, shared into Khandaq from another app, or forwarded) leaves your device
> without the information cameras and phones write into the file: no location, no make, model or serial number of the
> phone, camera or lens, no owner's name, no date or time it was taken, no editing software, no comments or other
> embedded data such as XMP, and no thumbnail or other pictures stored inside a JPEG. Only what is needed to show it
> stays: which way up it is and its colour profile. A HEIC or AVIF photo also keeps the smaller copies and other
> pictures stored with it (such as its depth or HDR map) and a title or description written into it, and a video in
> WebM, Matroska or AVI goes as it is. A file you send as a file (with File on a phone, with Send as files on a
> computer) is not cleaned and may carry whatever it contains. From Android 0.2.108, iOS 1.4.39 and the desktop app
> 0.2.108.

It says what version 1 of this contract leaves as well as what it takes: a HEIF or an AVIF keeps its thumbnails, its
other pictures (a gain map, a depth map) and its `udes`, a WebM, Matroska or AVI video goes as it is, and a file is
not cleaned but may not go byte for byte (iOS makes a large video chosen with File smaller for a group). Version 2
takes all three away (sections 3.5.1, 6 and 1). The paragraph and the policy keep these words, which say what the
clients that shipped do, until the last of the three clients ships version 2; the pull request of that release
changes them, in every language, to the text below, whose last sentence names the versions of that release:

> **Photos and videos you send.** A photo or a video you send as a photo or a video (from your gallery or camera, in
> an album, after cropping or drawing on it, shared into Khandaq from another app, or forwarded) leaves your device
> without the information cameras and phones write into the file: no location, no make, model or serial number of the
> phone, camera or lens, no owner's name, no date or time it was taken, no editing software, no title, description,
> comments or other embedded data such as XMP, and no thumbnail or other pictures stored inside it, such as a depth or
> HDR map. Only what is needed to show it stays: which way up it is and its colour profile. A file you send as a file
> (with File on a phone, with Send as files on a computer, or when Khandaq cannot clean a photo or a video and you
> choose to send it as a file) is not cleaned and may carry whatever it contains.

Any other change of this contract that takes something more away, or leaves something more, changes this paragraph,
in every language, in the same pull request.

## 10. The clients on 10 December 2026, and what changes

Read from the code, and run where a harness on a Mac could (the audit's report says which). "Kept" means the original
bytes leave, with the place, the device and the dates.

| Way | Android | iOS | Desktop |
|---|---|---|---|
| Gallery, picker | kept (copy of the file) | re-encoded by UIKit: no Exif of the original | kept (the file dialog is its only way) |
| Camera | kept (the camera app's file, with the place when it records one) | re-encoded by UIKit | n/a (MED-07) |
| Album | kept | re-encoded | kept |
| Crop, turn | **uCrop copies the place, the make, the model and the dates into the crop** | re-encoded (TOCropViewController) | clean since MED-02 on the desktop: a new JPEG of the pixels with the photo's RGB colour profile alone, upright (`Air::PhotoEdit`) |
| Drawing | clean (Bitmap.compress, read) | re-encoded | clean since MED-02 on the desktop (11.12.2026): a new JPEG of the pixels drawn on with the photo's RGB colour profile alone, upright (`Air::PhotoMarkup`, written as `Air::PhotoEdit` writes a crop) |
| Share into Khandaq | kept | re-encoded to one chat; **kept to several chats** | n/a |
| As a file | kept (and a picture picked with File goes through the photo preview) | kept | kept |
| Forward | kept (the bytes as they came) | kept | kept |
| Paste, screenshot | n/a | n/a | PNG by Qt: **text of the pasted picture (XMP with a place) written again** |
| Video from the gallery | kept | **kept** (copied, or exported with its place and date) | kept |
| Circle | no place, no device (read) | no metadata items | no udta, times 0 |
| Group poster | clean (section 8) | clean | clean |

Each client gets one cleaner, ported from the reference and tested by the vectors, run on the copy for sending of
every media item (section 1), and its receivers honour the orientation:

- **Android**: the cleaner runs where the copy for sending is made (`copy_prepared_outgoing_file`,
  `GroupOutgoingCopy`), told by the send whether it is media; the gallery, the camera, an album, the preview's crop
  and drawing, a share (`ShareActivity`, `AirForwardSend.sharedFiles`) and a forward of media are media; a picture
  picked with File is a file (section 11). Media is named by section 7. `KqPhoto.clean` stays the wallpaper's.
- **iOS**: the cleaner runs on what `ChatInputViewManager.sendImageData`, `ChatGroupInputViewManager.sendImageData`,
  `sendAlbum`, `ActiveSessionCoordinator.sendSharePayload` (a share to several chats), the forward of media
  (`ChatMovableDateCell`, `MediaAlbumActions`) and `VideoSendPreprocessor` (a video staged as it is or exported) hand
  to objcTox; a file from the Files app stays a file.
- **Desktop**: the cleaner runs on the photos and videos the send dialog shows as pictures (`sendFilesAsChosen`,
  `sendFilesToGroup`, `queueGroupAlbumItem`), on the PNG of a paste and of a screenshot, on the forward of media, and
  on the preview of the history for new members; the viewer (`ImageViewerWidget`) reads a picture with
  `setAutoTransform(true)`, as the bubble does: it draws a photo with an orientation tag on its side today.

### What version 2 changes in each client

Lines are those of origin/master `b2083338f` (12 December 2026). Each port adds the tests of the vector groups `heif`
(22 cases) and `otherVideos` (3); its tests of version 1 stay as they are, every count included. Seven cases of
`heif` came after the first port (12 December 2026), each a shape its mutants showed no case held: a description whose
flags are not 0, associations of two bytes with a transparency to find, the transparency of a thumbnail, an XMP item on
a byte of an infe (step 1 before step 2), an entity group cut short, no primary item beside an item of ID 0, a primary
item that is metadata. Every change is used
by hand on the platform before its mark in docs/PARITY.md (MED-26) becomes `yes`; MED-25, the rule of version 1,
stays `yes`.

- **Android**
  - `MediaMetadata.java:836` `BLANKED_TOP` takes `mpvd`; `:840` `KEPT_HANDLERS` takes `pict`; next to `:842` the
    constants of section 3.5.1 (`dimg`, `auxl`, the two transparency types, `udes`, the hidden flag, `free`).
  - `MediaMetadata.java:1195-1352` (`Place`, `cleanHeif`): read `pitm`, `iref`, `iprp` (`ipco`, every `ipma`) and
    `grpl` besides `iinf`, `iloc` and `idat`; the kept, metadata and dropped sets; the place of every item checked;
    the patches of section 3.5.1 in their order. `:1354-1360`, the comment of `bmffPatches`, says `mpvd`.
  - `OutgoingMedia.java:278-289`: a video of kind other is `Finished.refused()`, so the send asks to send it as a file
    (`offerAsFile`); `isWebmMatroskaOrAvi` (`:623-647`) and `extensionOf` (`:649`) go; the class comment `:52-53`.
  - Tests: `MediaMetadataVectorsTest.java` runs `heif` and `otherVideos`; `OutgoingMediaTest.java:349-360` expects a
    WebM to be refused.
- **iOS**
  - `MediaMetadata.swift:671` `blankedTop` takes `mpvd`; `:675` `keptHandlers` takes `pict`; next to `:677` the
    constants of section 3.5.1.
  - `MediaMetadata.swift:944-1043` (`heifItems`, `cleanHEIF`) as Android's `cleanHeif`; the edits in their order.
  - `OutgoingMedia.swift:155-170`: a video of kind other is `.refused` (it tried `.rewrite` for one that is not EBML
    or AVI; Android and the desktop write no video of kind other again, so neither does iOS); `:198-199`:
    `cleanInPlace` gives `.refused` for kind other; `goesAsItIs` (`:307-317`) and `sourceExtension` (`:62-67`) go;
    the comment `:112`.
  - File in a group (section 1, main's decision in section 11): `ChatGroupInputViewManager.swift:376-394` sends a
    video chosen with File as any file, by `sendFileAtPath`, refused over `AirFileLimits.groupCapBytes` (no more
    `VideoSendPreprocessor.maxInputBytes`), without the preparation; `VideoSendPreprocessor.swift:130-136` and
    `:196-202`: `asMedia` has no caller left with false and goes.
  - Tests: `MediaMetadataVectorTests.swift` runs `heif` and `otherVideos`; `OutgoingMediaTests.swift:262-267`
    expects a WebM to be refused; `:121-127` (a video chosen with File in a group) checks the file is not prepared.
- **Desktop**
  - `airmediaclean.cpp:1003`: a track of the handler `pict` stays; `:1200`: `mpvd` is blanked at the top.
  - `airmediaclean.cpp:1045-1186` (`emptyExifItem`, `heifItems`, `cleanHeif`) as Android's `cleanHeif`.
  - `airmediaclean.h:109-113` `Outcome::AsItIs` goes, with its words in the comment of `prepare` (`:127-135`);
    `airmediaclean.cpp:1444-1454` (`asItIsExtension`) and `:1829-1835` go: a video of kind other ends `Refused`,
    which `genericchatform.cpp:150` and `widget.cpp:8237` already offer as a file.
  - Tests: `airmediaclean_test.cpp` runs `heif` and `otherVideos`; `aWebmGoesAsItIs` (`:131`, `:432-449`) expects
    `Refused`.
- **Then**: section 9 and web/privacy.html (37 languages) take the short text, in the pull request of the release
  that is the last of the three to ship version 2.

## 11. Open

- **The desktop's File.** A computer's attach menu has File and Screenshot (MED-23), so on the desktop every photo is
  picked with File. The send dialog that shows photos and videos as pictures sends them as media (section 1) and needs
  a way to send them as files instead (a switch in it); its words are to be decided with the design.
- **A picture picked with File on Android** goes through the photo preview for its caption since #171; by section 1 it
  is a file and goes as it is.
- **The names of section 7** change what a receiver sees in the list of files of a chat.
- **WebM, Matroska and AVI** are offered as files (section 6). Should they prove common (a desktop's screen
  recordings in OBS's Matroska), cleaning them in place is a version of its own, outlined so: in Matroska, the
  Segment's Tags, Attachments and Chapters, Info's DateUTC, Title and file names, and a track's Name become Void
  elements of the same size (an ID `EC` and a size of the right length), MuxingApp and WritingApp an empty text of
  zeros (they must be there), a CRC-32 of an element so changed a Void too, and a Seek that points at a Void a Void;
  a Cluster of unknown size is walked to its end; a track that is not video or audio makes the file not cleanable.
  In an AVI (each RIFF, `AVI ` and `AVIX`), only `hdrl` (`avih`, `strl` with `strh`, `strf`, `indx`, `vprp`, `odml`),
  `movi` and `idx1` stay, every other chunk and LIST becoming JUNK of the same size; a stream that is not `vids` or
  `auds` makes the file not cleanable.
- **HDR.** The gain map of an HDR JPEG goes with MPF and what follows EOI, and in version 2 a HEIF's and an AVIF's go
  too (section 3.5.1): every photo is drawn in standard range at the receiver. HDR would need a rule of its own: a
  gain map made anew from the picture as it goes, not one written with the original.
- **A calibrated ICC profile** that names its device stays (section 3).
- **Newer HEIF properties.** Later editions of HEIF add properties that may hold a time or where a camera stood; they
  stay. No phone is known to write one; a file seen with one gets a vector and a rule.
- **Auxiliary video tracks** (`auxv`, the transparency of an animated AVIF, a depth track) go with their samples as any
  track that is not a picture or a sound: an animated AVIF with transparency arrives opaque. Keeping its transparency
  means reading the type of the track's `auxi`, as section 3.5.1 reads an item's `auxC`.
- **File in a group on iOS** (main's decision; section 1 and section 10 say byte for byte). A video chosen with File for
  a group is made smaller today when it is over 8 MiB, over 1280 pixels on its longer side or over 2 minutes, and
  refused over 500 MiB or 10 minutes (`VideoSendPreprocessor.swift:105-111`, `:319`); Android and the desktop send it
  byte for byte up to the group's limit (200 MiB while groups take v1 files, docs/LARGE-FILES.md), and iOS already does
  so for a person. Byte for byte: one rule for a file everywhere, the original's quality, no export to wait for, and the
  short policy text holds (an export copies the asset's metadata, its place and its date included, unless it is
  cleaned). Against it: a video between 200 MiB and 500 MiB chosen with File is refused for a group instead of being
  shrunk (sent from the gallery it is still made smaller and cleaned), and every member downloads the original's size
  (the question of a long send, docs/LARGE-FILES.md section 3, already asks first when it would take over 15 minutes).
- The cleaned HEIF and AVIF files of section 3.5.1 were decoded on macOS by ImageIO and libheif; Android's decoder
  was not run on them, nor were iOS's and the desktop's own builds: their tests with the vectors and a file by hand on
  each platform check them.
