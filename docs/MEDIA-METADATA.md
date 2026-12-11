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

Decided on 10 December 2026 (photo-metadata audit of wave 10.12). Section 10 is what each client does today and what
it changes; section 11 lists what this contract leaves open.

## 1. Media and files

A send is **media** when the person sends a photo or a video as one: picked from the gallery or the photo picker,
taken with the camera, in an album, after a crop, a turn or a drawing, shared into Khandaq from another app as a photo
or a video, a picture pasted or a picture of the screen on a computer, a circle (docs/VIDEO-MESSAGES.md), and a photo
or a video forwarded from a chat where it came as one. Media is cleaned (sections 2 to 6) as the last step before its
copy for sending is offered, whatever made it.

A send is a **file** when the person chose a document: the File entry of the attach menu (MED-23), the Files app or a
document picker, "Open in" Khandaq from another app, a file forwarded as a file. A file goes byte for byte, with
whatever it holds: the person chose the document, and a photographer who sends an original wants its data. A file
whose name says a picture is still drawn as one by the receiver (docs/LARGE-FILES.md section 11.1); that does not
make it media at the sender.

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
- **A track that is not a picture or a sound** (its `mdia/hdlr` says another handler than `vide` or `soun`): a track of
  timed metadata (an iPhone's `mebx`, a GoPro's GPS, a drone's places), a timecode (a time of day), text, chapters. Its
  `trak` is blanked and the bytes of its samples, as its sample table names them (`stsz` or `stz2`, `stsc`, `stco` or
  `co64`), become 0. A sample outside the media data (`mdat`), or a fragmented file with such a track, cannot be
  cleaned in place (section 6).
- **At the top**: `udta`, `uuid` and `prft` (a wall-clock time) are blanked; a `meta` too, unless its handler is `pict`:
  that is the picture of a HEIF or an AVIF, whose items are cleaned instead:
- **A HEIF or AVIF picture**: every item of type `Exif`, `mime` (XMP) or `uri ` is emptied where its `iloc` places it
  (in the file or in `idat`): an Exif item takes `rules.emptyExifItemHex` (a TIFF header offset of 0 and a TIFF with an
  empty directory) followed by zeros, any other zeros. The picture, its thumbnails, its turn (`irot`, `imir`), its
  colour (`colr`) and every other property stay. An item in another file, of an extent of no length or past its place
  cannot be cleaned (section 6).
- Everything else stays as it is: the samples of the picture and the sound, the sample descriptions with their colour
  boxes, the edit lists, the track header's matrix (the turn of a video).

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
- **A video in WebM, Matroska or AVI** goes as it is in this version: no phone camera writes one, and no client can
  write them again without a new library (section 11).
- What cannot be decoded or written again is **not sent as media**: the client says that the photo or the video could
  not be prepared, and offers to send it as a file.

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
| `other` (section 6) | a picture encoded anew is `photo_` with `jpg` (`png` with transparency); a WebM, Matroska or AVI video is `video_` with the extension of its source |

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

It says what this contract leaves as well as what it takes: a HEIF or an AVIF keeps its thumbnails, its other
pictures (a gain map, a depth map) and its `udes` (sections 3.5 and 11), a WebM, Matroska or AVI video goes as it is
(section 6), and a file is not cleaned but may not go byte for byte (iOS makes a large video chosen with File smaller
for a group). A change of this contract that takes any of them away changes this paragraph, in every language, in
the same pull request.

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

## 11. Open

- **The desktop's File.** A computer's attach menu has File and Screenshot (MED-23), so on the desktop every photo is
  picked with File. The send dialog that shows photos and videos as pictures sends them as media (section 1) and needs
  a way to send them as files instead (a switch in it); its words are to be decided with the design.
- **A picture picked with File on Android** goes through the photo preview for its caption since #171; by section 1 it
  is a file and goes as it is.
- **The names of section 7** change what a receiver sees in the list of files of a chat.
- **WebM, Matroska and AVI** are not cleaned (section 6).
- **HDR.** The gain map of an HDR JPEG goes with MPF and what follows EOI, so the receiver draws the photo in standard
  range; a HEIF keeps its gain map (an item of the picture, not metadata).
- **A calibrated ICC profile** that names its device stays (section 3).
- **A HEIF's `udes`** (a property of a title and a description) stays: blanking a property would shift the indices
  of its associations.
- The cleaned HEIF was decoded on macOS (ImageIO) to the same pixels; Android's and iOS's decoders are checked by
  their own tests with the vectors.
