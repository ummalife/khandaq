#!/usr/bin/env python3
"""The shared test vectors of what a photo or a video sent as media may carry (docs/MEDIA-METADATA.md): the rules of
the contract as a reference implementation, the cases, and media_metadata_vectors.json, which the tests of the clients
read.

    python3 -I build_media_metadata_vectors.py [--check] [FILE]   FILE: media_metadata_vectors.json next to this script
    python3 -I build_media_metadata_vectors.py --clean IN OUT     cleans one file as a client must before it goes
    python3 -I build_media_metadata_vectors.py --report FILE      says what one file holds and whether it is clean

Every "expect" is written by hand where it is a fact a person can check (an orientation, the parts that stay) and is
what the reference says; --check also fails when the file differs from what this script writes. The pictures in the
cases are tiny and made of plain bytes: a 16 x 8 JPEG (baseline, progressive, with restart markers), a PNG, a GIF and
a WebP, all made once on a Mac without any metadata and kept here as hex, with metadata added by this script. The ISO
files (an MP4, HEIF and AVIF pictures of version 2) and the WebM, Matroska and AVI videos are boxes and elements this
script writes around stand-ins for their coded pictures: cleaning decodes nothing.
"""
import json
import struct
import sys
import zlib
from pathlib import Path


class Unreadable(Exception):
    """The structure of a file cannot be walked: the client cleans it by another way or does not send it as media
    (section 6 of the contract)."""


def u16(data, at, order="big"):
    return int.from_bytes(data[at:at + 2], order)


def u32(data, at, order="big"):
    return int.from_bytes(data[at:at + 4], order)


# ---------------------------------------------------------------------------------------------------------------------
# The orientation, the one tag that stays (section 3)
# ---------------------------------------------------------------------------------------------------------------------

TAG_ORIENTATION = 0x0112


def tiff_orientation(tiff):
    """The orientation a TIFF structure (the body of an Exif) says in its first directory: 1 to 8, and 1 for anything
    else (no tag, another type or count, a value out of range, a structure that cannot be read)."""
    if len(tiff) < 8:
        return 1
    order = {b"II": "little", b"MM": "big"}.get(bytes(tiff[:2]))
    if order is None or u16(tiff, 2, order) != 42:
        return 1
    ifd = u32(tiff, 4, order)
    if ifd < 8 or ifd + 2 > len(tiff):
        return 1
    for k in range(u16(tiff, ifd, order)):
        entry = ifd + 2 + 12 * k
        if entry + 12 > len(tiff):
            return 1
        if u16(tiff, entry, order) == TAG_ORIENTATION:
            if u16(tiff, entry + 2, order) != 3 or u32(tiff, entry + 4, order) != 1:
                return 1
            value = u16(tiff, entry + 8, order)
            return value if 1 <= value <= 8 else 1
    return 1


def orientation_tiff(orientation):
    """The TIFF structure a client writes for an orientation other than 1: big-endian, one directory, one entry."""
    return (b"MM\x00\x2a" + struct.pack(">I", 8) + struct.pack(">H", 1)
            + struct.pack(">HHIHH", TAG_ORIENTATION, 3, 1, orientation, 0) + struct.pack(">I", 0))


# ---------------------------------------------------------------------------------------------------------------------
# JPEG (section 3.1)
# ---------------------------------------------------------------------------------------------------------------------

SOI, EOI, SOS = 0xD8, 0xD9, 0xDA
SOF_MARKERS = {m for m in range(0xC0, 0xD0) if m not in (0xC4, 0xC8, 0xCC)}
JPEG_NAMES = {0xD8: "SOI", 0xD9: "EOI", 0xDA: "SOS", 0xDB: "DQT", 0xC4: "DHT", 0xDD: "DRI", 0xCC: "DAC", 0xDC: "DNL",
              0xFE: "COM", **{m: f"SOF{m - 0xC0}" for m in SOF_MARKERS}}
EXIF_ID = b"Exif\x00\x00"
JFIF_ID = b"JFIF\x00"
APP_IDS = (  # (marker, the bytes its payload starts with, its name), the first that matches
    (0xE0, JFIF_ID, "JFIF"), (0xE0, b"JFXX\x00", "JFXX"),
    (0xE1, EXIF_ID, "Exif"), (0xE1, b"http://ns.adobe.com/xap/1.0/\x00", "XMP"),
    (0xE1, b"http://ns.adobe.com/xmp/extension/\x00", "XMP-extension"),
    (0xE2, b"ICC_PROFILE\x00", "ICC"), (0xE2, b"MPF\x00", "MPF"), (0xE2, b"FPXR\x00", "FPXR"),
    (0xED, b"Photoshop 3.0\x00", "IPTC"), (0xEE, b"Adobe", "Adobe"),
)
JPEG_KEPT_APPS = ("ICC", "Adobe")  # JFIF stays too, without a thumbnail; the Exif is written anew


def jpeg_frame(data):
    """The segments of the first picture of a JPEG, SOI to EOI: [(marker, start, end)], each from the 0xFF of its marker
    (fill bytes before a marker are no part of anything) to its end; an SOS ends where its entropy-coded data does.
    Raises Unreadable when the file is not a whole JPEG with a frame and a scan."""
    n = len(data)
    if n < 4 or data[0] != 0xFF or data[1] != SOI:
        raise Unreadable("not a JPEG")
    out = [(SOI, 0, 2)]
    i = 2
    frame = scan = False
    while True:
        if i >= n or data[i] != 0xFF:
            raise Unreadable(f"no marker at {i}")
        while i + 1 < n and data[i + 1] == 0xFF:
            i += 1
        if i + 1 >= n:
            raise Unreadable("cut after a marker's 0xFF")
        marker = data[i + 1]
        if marker == EOI:
            if not (frame and scan):
                raise Unreadable("no frame or no scan before EOI")
            out.append((EOI, i, i + 2))
            return out
        if marker in (0x00, 0x01, SOI) or 0xD0 <= marker <= 0xD7:
            raise Unreadable(f"marker 0x{marker:02X} out of place at {i}")
        if i + 4 > n:
            raise Unreadable("cut in a segment's length")
        length = u16(data, i + 2)
        end = i + 2 + length
        if length < 2 or end > n:
            raise Unreadable(f"segment at {i} goes past the end")
        if marker == SOS:
            scan = True
            j = end
            while True:
                if j + 1 >= n:
                    raise Unreadable("cut in a scan")
                if data[j] == 0xFF and not (data[j + 1] == 0x00 or 0xD0 <= data[j + 1] <= 0xD7):
                    break
                j += 2 if data[j] == 0xFF else 1
            out.append((SOS, i, j))
            i = j
            continue
        if marker in SOF_MARKERS:
            frame = True
        out.append((marker, i, end))
        i = end


def jpeg_label(data, marker, start, end):
    """The name of a segment: an APPn by what its payload starts with ("Exif", "XMP", "ICC", ... or "APP<n>")."""
    payload = data[start + 4:end]
    for app, prefix, name in APP_IDS:
        if marker == app and payload.startswith(prefix):
            return name
    if 0xE0 <= marker <= 0xEF:
        return f"APP{marker - 0xE0}"
    return JPEG_NAMES.get(marker, f"0x{marker:02X}")


def is_metadata_marker(marker):
    return 0xE0 <= marker <= 0xEF or marker == 0xFE


def jfif_kept(data, start, end):
    """The JFIF APP0 as it goes: as it is without a thumbnail, its first 12 payload bytes and two zero sides with one,
    nothing when it is too short to be a JFIF."""
    payload = data[start + 4:end]
    if len(payload) < 14:
        return b""
    plain = payload[:12] + b"\x00\x00"
    if payload == plain:
        return bytes(data[start:end])
    return b"\xff\xe0" + struct.pack(">H", 2 + len(plain)) + plain


def jpeg_exif_segment(orientation):
    body = EXIF_ID + orientation_tiff(orientation)
    return b"\xff\xe1" + struct.pack(">H", 2 + len(body)) + body


def strip_jpeg(data):
    """A JPEG as it may go (section 3.1): SOI; the first JFIF APP0 without a thumbnail; an Exif APP1 with the
    orientation alone when the first Exif says one other than 1; then, in their order, every segment of the first
    picture but the APPn and COM segments, except the ICC profile (APP2 ICC_PROFILE) and Adobe (APP14), which stay as
    they are; then EOI, and nothing after it. The entropy-coded data is not touched."""
    segments = jpeg_frame(data)
    orientation = None
    jfif = None
    rest = []
    for marker, start, end in segments[1:]:
        label = jpeg_label(data, marker, start, end)
        if label == "Exif" and orientation is None:
            orientation = tiff_orientation(data[start + 4 + len(EXIF_ID):end])
        if label == "JFIF":
            if jfif is None:
                jfif = jfif_kept(data, start, end)
            continue
        if not is_metadata_marker(marker) or label in JPEG_KEPT_APPS:
            rest.append(bytes(data[start:end]))
    orientation = orientation or 1
    return (b"\xff\xd8" + (jfif or b"") + (jpeg_exif_segment(orientation) if orientation != 1 else b"")
            + b"".join(rest))


def jpeg_parts(data):
    """The names of the segments of the first picture, in order, and how many bytes follow its EOI."""
    segments = jpeg_frame(data)
    return [jpeg_label(data, m, s, e) for m, s, e in segments], len(data) - segments[-1][2]


# ---------------------------------------------------------------------------------------------------------------------
# PNG (section 3.2)
# ---------------------------------------------------------------------------------------------------------------------

PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
# What draws the picture: its pixels, its palette and transparency, its colour (the ICC profile among it), its density,
# its background and the chunks of an animated PNG. Every other chunk goes (tEXt, zTXt, iTXt, eXIf, tIME, private ones).
PNG_KEPT = ("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "cHRM", "gAMA", "iCCP", "sBIT", "sRGB", "cICP", "mDCV", "cLLI",
            "mDCv", "cLLi", "bKGD", "pHYs", "sPLT", "hIST", "acTL", "fcTL", "fdAT")


def png_chunks(data):
    """[(type, start, end)] of a PNG, IHDR first to IEND; Unreadable when it is not whole."""
    if not data.startswith(PNG_SIGNATURE):
        raise Unreadable("not a PNG")
    out, i = [], len(PNG_SIGNATURE)
    while True:
        if i + 12 > len(data):
            raise Unreadable("cut before IEND")
        length = u32(data, i)
        kind = bytes(data[i + 4:i + 8])
        end = i + 12 + length
        if end > len(data) or not kind.isalpha():
            raise Unreadable(f"chunk at {i} goes past the end or has no name")
        if not out and kind != b"IHDR":
            raise Unreadable("IHDR is not first")
        out.append((kind.decode("ascii"), i, end))
        if kind == b"IEND":
            return out
        i = end


def png_chunk(kind, body):
    return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)


def strip_png(data):
    """A PNG as it may go (section 3.2): the signature, IHDR, an eXIf with the orientation alone when the first eXIf
    says one other than 1, then the chunks of PNG_KEPT in their order, to IEND, nothing after it."""
    chunks = png_chunks(data)
    orientation = None
    kept = []
    for kind, start, end in chunks:
        if kind == "eXIf" and orientation is None:
            orientation = tiff_orientation(data[start + 8:end - 4])
        if kind in PNG_KEPT:
            kept.append(bytes(data[start:end]))
    orientation = orientation or 1
    exif = png_chunk(b"eXIf", orientation_tiff(orientation)) if orientation != 1 else b""
    return PNG_SIGNATURE + kept[0] + exif + b"".join(kept[1:])


# ---------------------------------------------------------------------------------------------------------------------
# GIF (section 3.3)
# ---------------------------------------------------------------------------------------------------------------------

GIF_KEPT_APPS = (b"NETSCAPE2.0", b"ANIMEXTS1.0", b"ICCRGBG1012")  # how often it loops, and its colour profile


def strip_gif(data):
    """A GIF as it may go (section 3.3): its header, screen and colours, its pictures, the graphic control and plain
    text extensions, the application extensions of GIF_KEPT_APPS; no comment, no other application extension (XMP
    among them), nothing after the trailer."""
    n = len(data)
    if data[:6] not in (b"GIF87a", b"GIF89a") or n < 13:
        raise Unreadable("not a GIF")

    def colours(flags):
        return 3 * 2 ** ((flags & 7) + 1) if flags & 0x80 else 0

    def blocks(j):
        while True:
            if j >= n:
                raise Unreadable("cut in data sub-blocks")
            size = data[j]
            j += 1 + size
            if size == 0:
                return j

    i = 13 + colours(data[10])
    out = bytearray(data[:i])
    while True:
        if i >= n:
            raise Unreadable("no trailer")
        block = data[i]
        if block == 0x3B:
            return bytes(out + b"\x3b")
        if block == 0x2C:
            if i + 11 > n:
                raise Unreadable("cut in an image descriptor")
            j = blocks(i + 10 + colours(data[i + 9]) + 1)
            out += data[i:j]
        elif block == 0x21:
            if i + 2 > n:
                raise Unreadable("cut in an extension")
            label = data[i + 1]
            j = blocks(i + 2)
            app = bytes(data[i + 3:i + 14]) if label == 0xFF and data[i + 2] == 11 else None
            if label in (0xF9, 0x01) or app in GIF_KEPT_APPS:
                out += data[i:j]
        else:
            raise Unreadable(f"block 0x{block:02X} at {i}")
        i = j


# ---------------------------------------------------------------------------------------------------------------------
# WebP (section 3.4)
# ---------------------------------------------------------------------------------------------------------------------

WEBP_KEPT = (b"VP8 ", b"VP8L", b"VP8X", b"ANIM", b"ANMF", b"ALPH", b"ICCP")
VP8X_EXIF_AND_XMP = 0x08 | 0x04


def strip_webp(data):
    """A WebP as it may go (section 3.4): the chunks of WEBP_KEPT in their order, the flags of EXIF and XMP cleared in
    VP8X, the size of the RIFF counted again, nothing after it."""
    if len(data) < 12 or data[:4] != b"RIFF" or data[8:12] != b"WEBP":
        raise Unreadable("not a WebP")
    end = 8 + u32(data, 4, "little")
    if end > len(data) or end < 12:
        raise Unreadable("RIFF size past the end")
    kept, i = [], 12
    while i < end:
        if i + 8 > end:
            raise Unreadable("cut in a chunk header")
        size = u32(data, i + 4, "little")
        j = i + 8 + size + (size & 1)
        if j > end:
            raise Unreadable(f"chunk at {i} goes past the RIFF")
        fourcc = bytes(data[i:i + 4])
        if fourcc in WEBP_KEPT:
            chunk = bytearray(data[i:j])
            if fourcc == b"VP8X" and size >= 1:
                chunk[8] &= ~VP8X_EXIF_AND_XMP & 0xFF
            kept.append(bytes(chunk))
        i = j
    body = b"WEBP" + b"".join(kept)
    return b"RIFF" + struct.pack("<I", len(body)) + body


# ---------------------------------------------------------------------------------------------------------------------
# MP4, QuickTime, 3GP, HEIF and AVIF: ISO base media files, cleaned in place (sections 3.5 and 4)
# ---------------------------------------------------------------------------------------------------------------------

BMFF_FIRST = (b"ftyp", b"moov", b"mdat", b"wide", b"free", b"skip")
MOVIE_CONTAINERS = (b"trak", b"mdia", b"minf", b"stbl", b"edts", b"dinf", b"mvex", b"moof", b"traf")
BLANKED = (b"udta", b"meta", b"uuid")          # in the movie, a track, a fragment
# At the top; a top-level meta is blanked unless it is a picture's. mpvd: the video of a motion photo in a HEIF or an
# AVIF (Google's Motion Photo format), which goes as the video after a JPEG's EOI goes.
BLANKED_TOP = (b"udta", b"uuid", b"prft", b"mpvd")
TIMED = (b"mvhd", b"tkhd", b"mdhd")            # their creation and modification times become 0
# The tracks that stay: a picture (vide; pict, the pictures of an image sequence such as an animated AVIF) and a sound;
# every other track goes with its samples.
KEPT_HANDLERS = (b"vide", b"soun", b"pict")
HEIF_HANDLER = b"pict"
HEIF_BLANKED_ITEMS = (b"Exif", b"mime", b"uri ")
EMPTY_EXIF_ITEM = b"\x00\x00\x00\x00" + b"MM\x00\x2a" + struct.pack(">I", 8) + b"\x00\x00" + b"\x00\x00\x00\x00"
HEIF_INPUTS = b"dimg"          # what a derived picture (a grid of tiles, an overlay, a tone map) is made of
HEIF_AUXILIARY = b"auxl"       # an auxiliary picture of an item: its transparency, a depth map, a gain map, a matte
# The auxiliary pictures that stay (by the type of their auxC): the transparency of the picture.
HEIF_ALPHA = (b"urn:mpeg:mpegB:cicp:systems:auxiliary:alpha", b"urn:mpeg:hevc:2015:auxid:1")
HEIF_DESCRIPTIONS = (b"udes",)  # properties of words a person wrote (a title, a description, tags): their text goes
HEIF_HIDDEN = 1                # the flag of an infe that says its item is not to be shown
DROPPED_REFERENCE = b"free"    # the type a reference from a dropped item takes: no reader follows it


def bmff_boxes(data, start, end):
    """[(type, start, header, basic, end)] of the boxes from start to end: header counts a uuid's 16 bytes, basic does
    not. Unreadable when a box goes past end or is shorter than its header."""
    out, i = [], start
    while i < end:
        if i + 8 > end:
            raise Unreadable(f"cut in a box header at {i}")
        size, kind = u32(data, i), bytes(data[i + 4:i + 8])
        basic = 8
        if size == 1:
            if i + 16 > end:
                raise Unreadable("cut in a large size")
            size, basic = int.from_bytes(data[i + 8:i + 16], "big"), 16
        elif size == 0:
            size = end - i
        header = basic + (16 if kind == b"uuid" else 0)
        if size < header or i + size > end:
            raise Unreadable(f"box {kind!r} at {i} goes past its parent")
        out.append((kind, i, header, basic, i + size))
        i += size
    return out


def child(data, box, kind):
    for found in bmff_boxes(data, box[1] + box[2], box[4]):
        if found[0] == kind:
            return found
    return None


def blank(out, box):
    """A box becomes free space of the same length: its type "free", everything after its size zero."""
    _, start, _, basic, end = box
    out[start + 4:start + 8] = b"free"
    out[start + basic:end] = bytes(end - start - basic)


def zero_times(out, box):
    at = box[1] + box[2]
    span = 16 if out[at] == 1 else 8
    if at + 4 + span > box[4]:
        raise Unreadable(f"{box[0]!r} too short for its times")
    out[at + 4:at + 4 + span] = bytes(span)


def sample_ranges(data, stbl):
    """[(start, end)] of every sample a track's sample table names in the file."""
    sizes_box = child(data, stbl, b"stsz") or child(data, stbl, b"stz2")
    if sizes_box is None:
        raise Unreadable("a track to drop has no sample sizes")
    at = sizes_box[1] + sizes_box[2]
    if sizes_box[0] == b"stsz":
        fixed, count = u32(data, at + 4), u32(data, at + 8)
        sizes = [fixed] * count if fixed else [u32(data, at + 12 + 4 * k) for k in range(count)]
    else:
        bits, count = data[at + 7], u32(data, at + 8)
        if bits == 16:
            sizes = [u16(data, at + 12 + 2 * k) for k in range(count)]
        elif bits == 8:
            sizes = [data[at + 12 + k] for k in range(count)]
        elif bits == 4:
            sizes = [(data[at + 12 + k // 2] >> (4 if k % 2 == 0 else 0)) & 15 for k in range(count)]
        else:
            raise Unreadable("stz2 field size")
    if not sizes:
        return []
    offsets_box = child(data, stbl, b"stco") or child(data, stbl, b"co64")
    runs_box = child(data, stbl, b"stsc")
    if offsets_box is None or runs_box is None:
        raise Unreadable("a track to drop has no chunk offsets or no sample-to-chunk")
    at = offsets_box[1] + offsets_box[2]
    wide = offsets_box[0] == b"co64"
    offsets = [int.from_bytes(data[at + 8 + (8 if wide else 4) * k:at + 8 + (8 if wide else 4) * (k + 1)], "big")
               for k in range(u32(data, at + 4))]
    at = runs_box[1] + runs_box[2]
    runs = [(u32(data, at + 8 + 12 * k), u32(data, at + 12 + 12 * k)) for k in range(u32(data, at + 4))]
    ranges, sample = [], 0
    for index, offset in enumerate(offsets, 1):
        per_chunk = 0
        for first, count in runs:
            if first <= index:
                per_chunk = count
        for _ in range(per_chunk):
            if sample >= len(sizes):
                break
            ranges.append((offset, offset + sizes[sample]))
            offset += sizes[sample]
            sample += 1
    if sample != len(sizes):
        raise Unreadable("the sample table names fewer samples than it sizes")
    return ranges


def handler_of(data, box):
    """The handler type of a track (its mdia's hdlr) or of a meta (its own hdlr)."""
    holder = child(data, box, b"mdia") if box[0] == b"trak" else box
    if holder is None:
        return None
    start = holder[1] + holder[2] + (4 if holder[0] == b"meta" and is_full_meta(data, holder) else 0)
    for found in bmff_boxes(data, start, holder[4]):
        if found[0] == b"hdlr":
            return bytes(data[found[1] + found[2] + 8:found[1] + found[2] + 12])
    return None


def is_full_meta(data, box):
    """An ISO meta is a full box (version and flags before its children); a QuickTime one is not: its first child's type
    stands where an ISO meta has the type of its hdlr."""
    at = box[1] + box[2]
    return at + 8 <= box[4] and bytes(data[at + 4:at + 8]) != b"hdlr"


def clean_movie_box(data, out, box, dropped):
    """Within the movie (or a fragment): metadata boxes blanked, times zeroed, a track of another kind than picture and
    sound dropped (its box blanked, its samples kept in `dropped` to be zeroed)."""
    for found in bmff_boxes(data, box[1] + box[2], box[4]):
        kind = found[0]
        if kind in BLANKED:
            blank(out, found)
        elif kind in TIMED:
            zero_times(out, found)
        elif kind == b"trak" and handler_of(data, found) not in KEPT_HANDLERS:
            stbl = None
            mdia = child(data, found, b"mdia")
            minf = child(data, mdia, b"minf") if mdia else None
            stbl = child(data, minf, b"stbl") if minf else None
            dropped.extend(sample_ranges(data, stbl) if stbl else [])
            blank(out, found)
        elif kind in MOVIE_CONTAINERS:
            clean_movie_box(data, out, found, dropped)


def need(box, upto):
    """Unreadable when a field that ends at upto lies past the end of its box."""
    if upto > box[4]:
        raise Unreadable(f"{box[0]!r} at {box[1]} too short")


def uint(data, at, size):
    return int.from_bytes(data[at:at + size], "big")


class HeifLayout:
    """What clean_heif reads in a picture's meta (section 3.5): the type and the infe of each item (iinf), its place
    (iloc), the primary item (pitm), the references between items (iref), the properties (ipco) and which an item has
    (ipma), the entity groups (grpl) and the item data box (idat)."""

    def __init__(self):
        self.types = {}          # item: type
        self.infes = {}          # item: where its infe's body (version, flags) starts
        self.places = {}         # item: (method, reference, base, [(offset, length)])
        self.primary = None
        self.references = []     # (box, type, from, [to])
        self.ipco = None
        self.properties = []     # the boxes of ipco, in order: property index k is properties[k - 1]; 0 is none
        self.associations = {}   # item: [property index]
        self.groups = []         # (box, [entity])
        self.idat = None


def heif_layout(data, meta):
    """The HeifLayout of a picture's meta (a full box); Unreadable when one of its boxes cannot be walked."""
    layout = HeifLayout()
    types, places = layout.types, layout.places
    start = meta[1] + meta[2] + 4
    for box in bmff_boxes(data, start, meta[4]):
        at = box[1] + box[2]
        if box[0] in (b"pitm", b"iref", b"iinf"):
            need(box, at + 4)  # a full box: its version and flags
        if box[0] == b"pitm" and layout.primary is None:
            size = 2 if data[at] == 0 else 4
            need(box, at + 4 + size)
            layout.primary = uint(data, at + 4, size)
        elif box[0] == b"idat" and layout.idat is None:
            layout.idat = box
        elif box[0] == b"iref":
            size = 2 if data[at] == 0 else 4
            for reference in bmff_boxes(data, at + 4, box[4]):
                p = reference[1] + reference[2]
                need(reference, p + size + 2)
                count = u16(data, p + size)
                need(reference, p + size + 2 + count * size)
                layout.references.append((reference, reference[0], uint(data, p, size),
                                          [uint(data, p + size + 2 + k * size, size) for k in range(count)]))
        elif box[0] == b"iprp":
            for inner in bmff_boxes(data, at, box[4]):
                body = inner[1] + inner[2]
                if inner[0] == b"ipco" and layout.ipco is None:
                    layout.ipco = inner
                    layout.properties = bmff_boxes(data, body, inner[4])
                elif inner[0] == b"ipma":
                    need(inner, body + 8)
                    version, wide = data[body], data[body + 3] & 1
                    p = body + 8
                    for _ in range(u32(data, body + 4)):
                        size = 2 if version < 1 else 4
                        need(inner, p + size + 1)
                        item, count = uint(data, p, size), data[p + size]
                        p += size + 1
                        need(inner, p + count * (2 if wide else 1))
                        for _ in range(count):
                            layout.associations.setdefault(item, []).append(
                                u16(data, p) & 0x7FFF if wide else data[p] & 0x7F)
                            p += 2 if wide else 1
        elif box[0] == b"grpl":
            for group in bmff_boxes(data, at, box[4]):
                if group[0] in (b"free", b"skip"):
                    continue
                p = group[1] + group[2]
                need(group, p + 12)
                count = u32(data, p + 8)
                need(group, p + 12 + 4 * count)
                layout.groups.append((group, [u32(data, p + 12 + 4 * k) for k in range(count)]))
        elif box[0] == b"iinf":
            version = data[at]
            first = at + 4 + (2 if version == 0 else 4)
            for infe in bmff_boxes(data, first, box[4]):
                p = infe[1] + infe[2]
                need(infe, p + 6)
                v = data[p]
                if v >= 2:
                    item = u16(data, p + 4) if v == 2 else u32(data, p + 4)
                    need(infe, (p + 12) if v == 2 else (p + 14))
                    kind = bytes(data[p + 8:p + 12] if v == 2 else data[p + 10:p + 14])
                else:
                    item, kind = u16(data, p + 4), b"mime"
                types[item] = kind
                layout.infes[item] = p
        elif box[0] == b"iloc":
            version = data[at]
            offset_size, length_size = data[at + 4] >> 4, data[at + 4] & 15
            base_size, index_size = data[at + 5] >> 4, (data[at + 5] & 15) if version in (1, 2) else 0
            if any(size not in (0, 4, 8) for size in (offset_size, length_size, base_size, index_size)):
                raise Unreadable("iloc field size")
            p = at + 6

            def take(size):
                nonlocal p
                value = int.from_bytes(data[p:p + size], "big") if size else 0
                p += size
                return value

            for _ in range(take(2 if version < 2 else 4)):
                item = take(2 if version < 2 else 4)
                method = take(2) & 15 if version in (1, 2) else 0
                reference = take(2)
                base = take(base_size)
                extents = []
                for _ in range(take(2)):
                    take(index_size)
                    extents.append((take(offset_size), take(length_size)))
                places[item] = (method, reference, base, extents)
            if p > box[4]:
                raise Unreadable("iloc goes past its box")
    if any(k > len(layout.properties) for indices in layout.associations.values() for k in indices):
        raise Unreadable("an association names a property past ipco")
    return layout


def heif_type_of_auxiliary(data, layout, item):
    """The type of the auxC property of an item (its URN up to its NUL), or None when it has none."""
    for index in layout.associations.get(item, []):
        if index == 0:
            continue
        prop = layout.properties[index - 1]
        if prop[0] == b"auxC":
            body = prop[1] + prop[2] + 4
            return bytes(data[body:prop[4]]).split(b"\x00", 1)[0] if body <= prop[4] else b""
    return None


def heif_kept(data, layout):
    """The items of the picture shown (section 3.5): the primary item, every item an item of the set takes as an input
    (dimg: the tiles of a grid, the inputs of an overlay or a tone map), and every auxiliary picture of an item of the
    set (auxl) that is its transparency (HEIF_ALPHA), until the set grows no more."""
    if layout.primary is None or layout.types.get(layout.primary, HEIF_BLANKED_ITEMS[0]) in HEIF_BLANKED_ITEMS:
        raise Unreadable("a picture without a primary item that is a picture")
    kept, grown = {layout.primary}, True
    while grown:
        grown = False
        for _, kind, source, targets in layout.references:
            if kind == HEIF_INPUTS and source in kept:
                more = set(targets) - kept
            elif (kind == HEIF_AUXILIARY and source not in kept and kept & set(targets)
                  and heif_type_of_auxiliary(data, layout, source) in HEIF_ALPHA):
                more = {source}
            else:
                continue
            if more:
                kept |= more
                grown = True
    return kept


def heif_ranges(data, layout, item):
    """[(start, end)] of the bytes of an item in the file; Unreadable when they are not all in it: in another file,
    built from another item (construction method 2), or of an extent of no length (to the end) or past its place."""
    method, reference, base, extents = layout.places[item]
    idat = layout.idat
    if reference != 0 or method not in (0, 1) or (method == 1 and idat is None):
        raise Unreadable(f"item {item} is not in this file")
    lo, hi = (0, len(data)) if method == 0 else (idat[1] + idat[2], idat[4])
    ranges = []
    for offset, length in extents:
        begin = lo + base + offset
        if length == 0 or begin + length > hi:
            raise Unreadable(f"item {item} has an extent of no length or past its place")
        ranges.append((begin, begin + length))
    return ranges


def heif_parts(data, meta):
    """(layout, kept, metadata, dropped) of a picture's meta: its HeifLayout, the items of the picture shown, the
    metadata items (Exif, XMP, any mime or uri item) and every other item: a thumbnail, an auxiliary picture other than
    the transparency (a depth map, a gain map, a matte), a tone map, another picture."""
    layout = heif_layout(data, meta)
    kept = heif_kept(data, layout)
    metadata = {item for item, kind in layout.types.items() if kind in HEIF_BLANKED_ITEMS}
    dropped = set(layout.types) - kept - metadata
    return layout, kept - metadata, metadata, dropped


def clean_heif(data, out, meta):
    """A HEIF or AVIF picture cleaned in place (section 3.5), in this order:
    1. the bytes of every metadata item and every dropped item (heif_parts) emptied where iloc places them: an Exif
       item takes EMPTY_EXIF_ITEM and zeros, any other zeros; every item with a place must be in this file, and no byte
       emptied may be a byte of a kept item;
    2. every dropped item hidden (HEIF_HIDDEN in the flags of its infe);
    3. every reference from a dropped item (iref) takes the type DROPPED_REFERENCE;
    4. every entity group (grpl) that names a dropped item becomes free space;
    5. the text of every description property (udes) becomes zeros: every byte after its version and flags.
    The picture, its tiles, its transparency, its turn (irot, imir), its colour (colr) and every other property stay."""
    layout, kept, metadata, dropped = heif_parts(data, meta)
    places = {item: heif_ranges(data, layout, item) for item in sorted(layout.places)}
    kept_ranges = [r for item in sorted(kept) for r in places.get(item, [])]
    for item in sorted(metadata | dropped):
        if item not in places:
            raise Unreadable(f"item {item} has no place")
        ranges = places[item]
        if any(a < kb and ka < b for a, b in ranges for ka, kb in kept_ranges):
            raise Unreadable(f"item {item} shares bytes with the picture")
        total = sum(b - a for a, b in ranges)
        fill = (EMPTY_EXIF_ITEM if layout.types[item] == b"Exif" and total >= len(EMPTY_EXIF_ITEM) else b"")
        fill += bytes(total - len(fill))
        k = 0
        for a, b in ranges:
            out[a:b] = fill[k:k + b - a]
            k += b - a
    for item in sorted(dropped):
        out[layout.infes[item] + 3] |= HEIF_HIDDEN
    for reference, _, source, _ in layout.references:
        if source in dropped:
            out[reference[1] + 4:reference[1] + 8] = DROPPED_REFERENCE
    for group, entities in layout.groups:
        if dropped & set(entities):
            blank(out, group)
    for prop in layout.properties:
        if prop[0] in HEIF_DESCRIPTIONS:
            body = prop[1] + prop[2] + 4
            out[body:prop[4]] = bytes(max(0, prop[4] - body))


def strip_bmff(data):
    """An ISO base media file as it may go (section 3.5): the same length, every offset where it was. In the movie, each
    track and each fragment, udta, meta and uuid become free space; the times of mvhd, tkhd and mdhd become 0; a track
    that is not a picture or a sound becomes free space and its samples zeros. At the top, udta, uuid, prft and mpvd
    become free space, and a meta too unless it is a picture's (HEIF, AVIF), which is cleaned by clean_heif."""
    out = bytearray(data)
    top = bmff_boxes(data, 0, len(data))
    dropped = []
    for box in top:
        kind = box[0]
        if kind == b"moov" or kind == b"moof":
            clean_movie_box(data, out, box, dropped)
        elif kind in BLANKED_TOP:
            blank(out, box)
        elif kind == b"meta":
            if handler_of(data, box) == HEIF_HANDLER and is_full_meta(data, box):
                clean_heif(data, out, box)
            else:
                blank(out, box)
    if dropped and any(box[0] == b"moof" for box in top):
        raise Unreadable("a fragmented file with a track to drop")
    payloads = [(box[1] + box[2], box[4]) for box in top if box[0] == b"mdat"]
    for a, b in dropped:
        if not any(lo <= a <= b <= hi for lo, hi in payloads):
            raise Unreadable("a sample of a track to drop lies outside the media data")
        out[a:b] = bytes(b - a)
    return bytes(out)


def bmff_parts(data, start=0, end=None, path=""):
    """The boxes of a file as paths ("moov/trak/tkhd"), descending into the movie, its tracks and a picture's meta."""
    names = []
    for box in bmff_boxes(data, start, len(data) if end is None else end):
        name = path + box[0].decode("latin-1")
        names.append(name)
        if box[0] in (b"moov",) + MOVIE_CONTAINERS:
            names += bmff_parts(data, box[1] + box[2], box[4], name + "/")
        elif box[0] == b"meta" and is_full_meta(data, box):
            names += bmff_parts(data, box[1] + box[2] + 4, box[4], name + "/")
    return names


# ---------------------------------------------------------------------------------------------------------------------
# One entry for every kind (section 2)
# ---------------------------------------------------------------------------------------------------------------------

def kind_of(data):
    """What a file is by its first bytes, never by its name: jpeg, png, gif, webp, bmff or other."""
    if data[:3] == b"\xff\xd8\xff":
        return "jpeg"
    if data.startswith(PNG_SIGNATURE):
        return "png"
    if data[:6] in (b"GIF87a", b"GIF89a"):
        return "gif"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "webp"
    if len(data) >= 8 and data[4:8] in BMFF_FIRST:
        return "bmff"
    return "other"


STRIPS = {"jpeg": strip_jpeg, "png": strip_png, "gif": strip_gif, "webp": strip_webp, "bmff": strip_bmff}


def strip(data):
    """The file as it may go as media; Unreadable for a file this contract cannot clean (section 6)."""
    kind = kind_of(data)
    if kind not in STRIPS:
        raise Unreadable(f"no cleaning for {kind}")
    return STRIPS[kind](data)


def holds(data):
    """What a file of kind bmff shows (section 7): "picture" when a top-level meta, a full box, has the handler pict (a
    HEIF or an AVIF photo), else "video" when a track of its movie has the handler vide, else None (sound alone, or
    nothing to show). Unreadable when its boxes cannot be walked."""
    top = bmff_boxes(data, 0, len(data))
    if any(box[0] == b"meta" and is_full_meta(data, box) and handler_of(data, box) == HEIF_HANDLER for box in top):
        return "picture"
    for box in top:
        if box[0] == b"moov" and any(t[0] == b"trak" and handler_of(data, t) == b"vide"
                                     for t in bmff_boxes(data, box[1] + box[2], box[4])):
            return "video"
    return None


def major_brand(data):
    """The major brand of the first ftyp at the top of a file of kind bmff (four bytes), or None when it has none."""
    for box in bmff_boxes(data, 0, len(data)):
        if box[0] == b"ftyp":
            at = box[1] + box[2]
            return bytes(data[at:at + 4])
    return None


def media_name(data):
    """(stem, extension) of the name a media item goes with (section 7), by its bytes; None for a file that is no photo
    or video by them: sound alone, or a kind of section 6, whose name the way it is sent decides."""
    kind = kind_of(data)
    if kind in ("jpeg", "png", "gif", "webp"):
        return "photo", "jpg" if kind == "jpeg" else kind
    if kind != "bmff":
        return None
    shown, brand = holds(data), major_brand(data)
    if shown == "picture":
        return "photo", "avif" if brand in (b"avif", b"avis") else "heic"
    if shown == "video":
        if brand is None or brand == b"qt  ":
            return "video", "mov"
        return "video", "3gp" if brand.startswith(b"3g") else "mp4"
    return None


def is_clean(data):
    """Clean means cleaning changes nothing (section 5)."""
    try:
        return strip(data) == data
    except Unreadable:
        return False


def parts(data):
    kind = kind_of(data)
    if kind == "jpeg":
        names, after = jpeg_parts(data)
        return names + ([f"+{after} after EOI"] if after else [])
    if kind == "png":
        return [k for k, _, _ in png_chunks(data)]
    if kind == "webp":
        names, i = [], 12
        while i + 8 <= len(data):
            size = u32(data, i + 4, "little")
            names.append(data[i:i + 4].decode("latin-1"))
            i += 8 + size + (size & 1)
        return names
    if kind == "bmff":
        return bmff_parts(data)
    return [kind]


# ---------------------------------------------------------------------------------------------------------------------
# The pictures of the cases, and the metadata a camera writes
# ---------------------------------------------------------------------------------------------------------------------

BASE_JPEG = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb004300080606070605080707070909080a0c140d0c0b0b0c1912130f141d1a1f1e1d"
    "1a1c1c20242e2720222c231c1c2837292c30313434341f27393d38323c2e333432ffdb0043010909090c0b0c180d0d1832211c2132323232"
    "32323232323232323232323232323232323232323232323232323232323232323232323232323232323232323232ffc00011080008001003"
    "012200021101031101ffc400160001010100000000000000000000000000000506ffc4001f10000102060300000000000000000000000001"
    "030204131453549293d1ffc40014010100000000000000000000000000000005ffc4001e1100010207010000000000000000000000010203"
    "0004061213313262ffda000c03010002110311003f00cd577b2c7c94817f39b6ff0062fa00bd1f2ed399af483cec0f50ed532ac23158803a"
    "d01e63ffd9")
PROGRESSIVE_JPEG = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb004300080606070605080707070909080a0c140d0c0b0b0c1912130f141d1a1f1e1d"
    "1a1c1c20242e2720222c231c1c2837292c30313434341f27393d38323c2e333432ffdb0043010909090c0b0c180d0d1832211c2132323232"
    "32323232323232323232323232323232323232323232323232323232323232323232323232323232323232323232ffc20011080008001003"
    "012200021101031101ffc400160001010100000000000000000000000000000405ffc40014010100000000000000000000000000000004ff"
    "da000c03010002100310000001cc805bbfffc4001810000203000000000000000000000000000001021112ffda0008010100010502b66e67"
    "ffc4001c11000103050000000000000000000000000100020305111251c1ffda0008010301013f01aa44c18d86f8bfffc4001c1100010305"
    "0000000000000000000000000200010305111251c1ffda0008010201013f01a3c6259ddb5d5fffc400181000020300000000000000000000"
    "0000000001313291ffda0008010100063f0292cf4fffc400161000030000000000000000000000000000106191ffda0008010100013f217a"
    "8b7fffda000c030100020003000000108fffc40017110100030000000000000000000000000001002161ffda0008010301013f10abe6023f"
    "ffc40017110100030000000000000000000000000001002161ffda0008010201013f10a24e823fffc4001610010101000000000000000000"
    "0000000000f1d1ffda0008010100013f10b65b6bffd9")
RESTART_JPEG = bytes.fromhex(
    "ffd8ffe000104a46494600010100000100010000ffdb004300080606070605080707070909080a0c140d0c0b0b0c1912130f141d1a1f1e1d"
    "1a1c1c20242e2720222c231c1c2837292c30313434341f27393d38323c2e333432ffdb0043010909090c0b0c180d0d1832211c2132323232"
    "32323232323232323232323232323232323232323232323232323232323232323232323232323232323232323232ffc00011080008001003"
    "012200021101031101ffc400160001010100000000000000000000000000000506ffc4001f10000102060300000000000000000000000001"
    "030204131453549293d1ffc40014010100000000000000000000000000000005ffc4001e1100010207010000000000000000000000010203"
    "0004061213313262ffdd00040001ffda000c03010002110311003f00cd577b2c7c94817f39b6ff0062fa00bd1f2ed399af483cec0f50ed53"
    "2ac23158803ad01e63ffd9")
BASE_PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d49484452000000100000000802030000008d18970400000009504c544500c800dc1e1e1e1edc6d564f030000"
    "00114944415408d763600081d0d055abf01300ef8d0df3527e193f0000000049454e44ae426082")
BASE_GIF = bytes.fromhex(
    "47494638396110000800f10000dc1e1e00c8001e1edc00000021f90400000000002c00000000100008000002168c8f19c0cd0223744e4ada"
    "6cc44f0b0e781f27826201003b")
BASE_WEBP = bytes.fromhex(
    "524946463c000000574542505650384c2f0000002f0fc0010017201048a29c7944814012c9fe14b3090492d8f6471866fe63d61c1064db54"
    "7292273d4244ff03b6fa0100")

ASCII, SHORT, LONG, RATIONAL, UNDEFINED = 2, 3, 4, 5, 7
TYPE_SIZES = {ASCII: 1, SHORT: 2, LONG: 4, RATIONAL: 8, UNDEFINED: 1}


def tiff_bytes(order, directories, thumbnail=b""):
    """A TIFF structure: directories is [(name, [(tag, type, value)])] in the order written, IFD0 first; a value that
    names another directory (0x8769 Exif, 0x8825 GPS) is its name; "IFD1" follows IFD0 as the next directory and holds
    the thumbnail, whose offset and length (0x0201, 0x0202) are filled in."""
    e = "<" if order == "II" else ">"

    def encode(kind, value):
        if kind == ASCII:
            return value + b"\x00"
        if kind == UNDEFINED:
            return value
        if kind == RATIONAL:
            return b"".join(struct.pack(e + "II", *pair) for pair in value)
        return b"".join(struct.pack(e + ("H" if kind == SHORT else "I"), v) for v in value)

    def size(entries):
        extra = sum((len(encode(k, v if not isinstance(v, str) else [0])) + 1) & ~1
                    for _, k, v in entries if len(encode(k, v if not isinstance(v, str) else [0])) > 4)
        return 2 + 12 * len(entries) + 4 + extra

    places, at = {}, 8
    for name, entries in directories:
        places[name] = at
        at += size(entries)
    places["thumbnail"] = at
    out = bytearray(order.encode() + struct.pack(e + "HI", 42, 8))
    for index, (name, entries) in enumerate(directories):
        start = places[name]
        assert len(out) == start
        data_at = start + 2 + 12 * len(entries) + 4
        head, tail = bytearray(struct.pack(e + "H", len(entries))), bytearray()
        for tag, kind, value in sorted(entries, key=lambda entry: entry[0]):
            if isinstance(value, str):
                value = [places[value] if value != "length" else len(thumbnail)]
            raw = encode(kind, value)
            count = len(raw) // TYPE_SIZES[kind]
            if len(raw) <= 4:
                field = raw + bytes(4 - len(raw))
            else:
                field = struct.pack(e + "I", data_at + len(tail))
                tail += raw + (b"\x00" if len(raw) & 1 else b"")
            head += struct.pack(e + "HHI", tag, kind, count) + field
        following = "IFD1" if name == "IFD0" and any(n == "IFD1" for n, _ in directories) else None
        head += struct.pack(e + "I", places[following] if following else 0)
        out += head + tail
    return bytes(out + thumbnail)


def camera_tiff(order="MM", orientation=6, thumbnail=BASE_JPEG):
    """The Exif of a phone's camera: who made it, when and where, with a thumbnail of the photo."""
    ifd0 = [(0x010F, ASCII, b"Khandaq Phone Co"), (0x0110, ASCII, b"KQ-7 Pro"), (0x0131, ASCII, b"Camera 17.2"),
            (0x0132, ASCII, b"2026:12:01 09:15:30"), (0x013B, ASCII, b"Amina"), (0x8298, ASCII, b"Amina 2026"),
            (0x011A, RATIONAL, [(72, 1)]), (0x011B, RATIONAL, [(72, 1)]), (0x0128, SHORT, [2]),
            (0x8769, LONG, "Exif"), (0x8825, LONG, "GPS")]
    if orientation is not None:
        ifd0.append((TAG_ORIENTATION, SHORT, [orientation]))
    exif = [(0x9003, ASCII, b"2026:12:01 09:15:30"), (0x9004, ASCII, b"2026:12:01 09:15:30"),
            (0x9011, ASCII, b"+03:00"), (0x927C, UNDEFINED, b"KQ maker note: serial 0042 face 2"),
            (0x9286, UNDEFINED, b"ASCII\x00\x00\x00at the old harbour"), (0xA430, ASCII, b"Amina"),
            (0xA431, ASCII, b"SN-20261201-0042"), (0xA434, ASCII, b"KQ-7 back camera 4.2mm f/1.6"),
            (0xA420, ASCII, b"0123456789ABCDEF0123456789ABCDEF"), (0xA001, SHORT, [1])]
    gps = [(0x0001, ASCII, b"N"), (0x0002, RATIONAL, [(41, 1), (0, 1), (2952, 100)]), (0x0003, ASCII, b"E"),
           (0x0004, RATIONAL, [(28, 1), (58, 1), (4224, 100)]), (0x0006, RATIONAL, [(39, 1)]),
           (0x001D, ASCII, b"2026:12:01")]
    directories = [("IFD0", ifd0), ("Exif", exif), ("GPS", gps)]
    if thumbnail:
        directories.append(("IFD1", [(0x0103, SHORT, [6]), (0x0201, LONG, "thumbnail"), (0x0202, LONG, "length")]))
    return tiff_bytes(order, directories, thumbnail)


def segment(marker, payload):
    return bytes([0xFF, marker]) + struct.pack(">H", 2 + len(payload)) + payload


XMP = (b'<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">'
       b'<rdf:Description xmlns:exif="http://ns.adobe.com/exif/1.0/" exif:GPSLatitude="41,0.492N" '
       b'exif:GPSLongitude="28,58.704E" exif:DateTimeOriginal="2026-12-01T09:15:30+03:00"/></rdf:RDF></x:xmpmeta>')


def icc_profile(description=b"Display P3"):
    """The bytes of a small ICC profile: a header that names its size and the colour space, and no tags."""
    body = bytearray(132)
    body[4:8] = b"appl"
    body[8:12] = bytes([4, 0x40, 0, 0])
    body[12:16], body[16:20], body[20:24] = b"mntr", b"RGB ", b"XYZ "
    body[36:40] = b"acsp"
    body += description + bytes(-len(description) % 4)
    struct.pack_into(">I", body, 0, len(body))
    return bytes(body)


def icc_segments(profile, pieces=1):
    step = -(-len(profile) // pieces)
    return b"".join(segment(0xE2, b"ICC_PROFILE\x00" + bytes([k + 1, pieces]) + profile[k * step:(k + 1) * step])
                    for k in range(pieces))


def jpeg_with(base, before=b"", after_jfif=b"", trailer=b"", jfif=True):
    """A JPEG from `base` (SOI, JFIF APP0, the rest): segments put before its JFIF (then dropped when jfif is False) and
    after it, and bytes after its EOI."""
    assert base[:2] == b"\xff\xd8" and base[2:4] == b"\xff\xe0"
    jfif_end = 4 + u16(base, 4)
    return b"\xff\xd8" + before + (base[2:jfif_end] if jfif else b"") + after_jfif + base[jfif_end:] + trailer


EXIF_CAMERA = segment(0xE1, EXIF_ID + camera_tiff())
XMP_SEGMENT = segment(0xE1, b"http://ns.adobe.com/xap/1.0/\x00" + XMP)
ICC_SEGMENT = icc_segments(icc_profile())
IPTC_SEGMENT = segment(0xED, b"Photoshop 3.0\x008BIM\x04\x04\x00\x00\x00\x00\x00\x0c\x1c\x02\x5a\x00\x08Istanbul")
ADOBE_SEGMENT = segment(0xEE, b"Adobe\x00\x64\x00\x00\x00\x00\x01")
COMMENT = segment(0xFE, b"taken at the old harbour")
GAIN_MAP = jpeg_with(BASE_JPEG, after_jfif=segment(0xE1, EXIF_ID + camera_tiff(orientation=None, thumbnail=b"")))
MPF_SEGMENT = segment(0xE2, b"MPF\x00MM\x00\x2a\x00\x00\x00\x08\x00\x00\x00\x00\x00\x00")
CAMERA_JPEG = jpeg_with(BASE_JPEG, after_jfif=EXIF_CAMERA + XMP_SEGMENT + ICC_SEGMENT + MPF_SEGMENT,
                        trailer=GAIN_MAP)


def jfif_with_thumbnail(base):
    jfif_end = 4 + u16(base, 4)
    payload = bytearray(base[6:jfif_end])
    payload[12:14] = b"\x02\x01"
    return b"\xff\xd8" + segment(0xE0, bytes(payload) + bytes(6)) + base[jfif_end:]


def bad_exif(tiff):
    return segment(0xE1, EXIF_ID + tiff)


def with_restart_markers(base):
    """`base` with two restart markers (and bytes around them) at the start of its entropy-coded data: the walk keeps
    them as part of the scan. The bytes are no longer a picture a decoder draws right; the walk reads no picture."""
    sos = base.index(b"\xff\xda")
    data_at = sos + 2 + u16(base, sos + 2)
    return base[:data_at] + b"\x12\xff\xd0\x34\xff\xd7\x56" + base[data_at:]


# ---------------------------------------------------------------------------------------------------------------------
# ISO base media files of the cases: the boxes of an MP4 from a phone, without the codecs (cleaning reads no picture)
# ---------------------------------------------------------------------------------------------------------------------

def box(kind, payload=b""):
    return struct.pack(">I", 8 + len(payload)) + kind + payload


def full(kind, version, payload, flags=0):
    return box(kind, bytes([version]) + flags.to_bytes(3, "big") + payload)


TIME = 3_847_000_000  # 2025-11-26 in seconds since 1904, as a camera writes it
TIME64 = 3_847_000_000 + 2 ** 32


def mvhd(version=0):
    times = struct.pack(">QQ", TIME64, TIME64 + 1) if version else struct.pack(">II", TIME, TIME + 1)
    rest = struct.pack(">I", 600) + (struct.pack(">Q", 6000) if version else struct.pack(">I", 6000))
    return full(b"mvhd", version, times + rest + bytes(80))


ROTATE_90 = struct.pack(">9i", 0, 0x10000, 0, -0x10000, 0, 0, 0, 0, 0x40000000)


def tkhd(track_id, version=0):
    times = struct.pack(">QQ", TIME64, TIME64) if version else struct.pack(">II", TIME, TIME)
    return full(b"tkhd", version, times + struct.pack(">II", track_id, 0) + bytes(4 if not version else 8)
                + bytes(16) + ROTATE_90 + struct.pack(">II", 1920 << 16, 1080 << 16), flags=3)


def mdhd(version=0):
    times = struct.pack(">QQ", TIME64, TIME64) if version else struct.pack(">II", TIME, TIME)
    return full(b"mdhd", version, times + struct.pack(">I", 600) + bytes(8 if version else 4) + bytes(4))


def hdlr(kind):
    return full(b"hdlr", 0, bytes(4) + kind + bytes(12) + b"\x00")


def stbl(sizes, offsets, per_chunk, wide=False, entry=b"avc1"):
    stsd = full(b"stsd", 0, struct.pack(">I", 1) + box(entry, bytes(8)))
    stsz = full(b"stsz", 0, struct.pack(">II", 0, len(sizes)) + b"".join(struct.pack(">I", s) for s in sizes))
    stsc = full(b"stsc", 0, struct.pack(">I", 1) + struct.pack(">III", 1, per_chunk, 1))
    chunks = (full(b"co64", 0, struct.pack(">I", len(offsets)) + b"".join(struct.pack(">Q", o) for o in offsets))
              if wide else
              full(b"stco", 0, struct.pack(">I", len(offsets)) + b"".join(struct.pack(">I", o) for o in offsets)))
    return box(b"stbl", stsd + full(b"stts", 0, bytes(4)) + stsc + stsz + chunks)


def trak(track_id, handler, sizes, offsets, per_chunk, version=0, wide=False, extra=b""):
    entry = {b"vide": b"avc1", b"soun": b"mp4a", b"meta": b"mebx", b"tmcd": b"tmcd", b"pict": b"av01"}.get(handler,
                                                                                                         b"text")
    minf = box(b"minf", box(b"dinf", full(b"dref", 0, struct.pack(">I", 0)))
               + stbl(sizes, offsets, per_chunk, wide, entry))
    return box(b"trak", tkhd(track_id, version) + box(b"mdia", mdhd(version) + hdlr(handler) + minf) + extra)


def udta_camera():
    def item(kind, text):
        return box(kind, struct.pack(">HH", len(text), 0x15C7) + text)
    return box(b"udta", item(b"\xa9xyz", b"+41.0082+028.9784/") + item(b"\xa9mak", b"Khandaq Phone Co")
               + item(b"\xa9mod", b"KQ-7 Pro") + item(b"\xa9day", b"2026-12-01T09:15:30+0300"))


def meta_camera():
    keys = [b"com.apple.quicktime.location.ISO6709", b"com.apple.quicktime.make", b"com.apple.quicktime.model",
            b"com.apple.quicktime.software", b"com.apple.quicktime.creationdate"]
    values = [b"+41.0082+028.9784+039.000/", b"Khandaq Phone Co", b"KQ-7 Pro", b"17.2", b"2026-12-01T09:15:30+0300"]
    keys_box = full(b"keys", 0, struct.pack(">I", len(keys)) + b"".join(struct.pack(">I", 8 + len(k)) + b"mdta" + k
                                                                       for k in keys))
    ilst = box(b"ilst", b"".join(box(struct.pack(">I", i + 1), box(b"data", struct.pack(">II", 1, 0) + v))
                                 for i, v in enumerate(values)))
    return box(b"meta", hdlr(b"mdta") + keys_box + ilst)


XMP_UUID = bytes.fromhex("be7acfcb97a942e89c71999491e3afac")
VIDEO_SAMPLES = [b"\x00\x00\x00\x0c\x65\x88\x84\x00picture1", b"\x00\x00\x00\x0c\x41\x9a\x24\x6cpicture2"]
SOUND_SAMPLES = [b"\x21\x10\x05sound-1", b"\x21\x10\x05sound-2"]
GPS_SAMPLES = [b"+41.0082+028.9784+039.000/ 09:15:30", b"+41.0083+028.9785+039.000/ 09:15:31"]


def phone_mp4(version=0, wide=False, large_mdat=False, moov_first=True, extra_tracks=True, xmp=True):
    """An MP4 as a phone writes one: a picture, a sound, a track of places (timed metadata) and a timecode, the place,
    the device and the date in udta and in a QuickTime meta, an XMP uuid, and the media data. The offsets of the sample
    tables point into mdat, wherever it lies."""
    samples = [VIDEO_SAMPLES, SOUND_SAMPLES] + ([GPS_SAMPLES, [b"\x00\x0e\x10\x00"]] if extra_tracks else [])
    payload = b"".join(b"".join(group) for group in samples)

    def build(mdat_at):
        header = 16 if large_mdat else 8
        offsets, at = [], mdat_at + header
        for group in samples:
            offsets.append(at)
            at += sum(len(s) for s in group)
        traks = (trak(1, b"vide", [len(s) for s in VIDEO_SAMPLES], [offsets[0]], 2, version, wide)
                 + trak(2, b"soun", [len(s) for s in SOUND_SAMPLES], [offsets[1]], 2, version, wide,
                        extra=box(b"udta", box(b"name", b"Sound of KQ-7"))))
        if extra_tracks:
            traks += (trak(3, b"meta", [len(s) for s in GPS_SAMPLES], [offsets[2]], 2, version, wide)
                      + trak(4, b"tmcd", [4], [offsets[3]], 1, version, wide))
        return box(b"moov", mvhd(version) + traks + udta_camera() + meta_camera())

    ftyp = box(b"ftyp", b"qt  \x00\x00\x00\x00qt  isom")
    uuid = box(b"uuid", XMP_UUID + XMP) if xmp else b""
    mdat = (struct.pack(">I", 1) + b"mdat" + struct.pack(">Q", 16 + len(payload)) + payload if large_mdat
            else box(b"mdat", payload))
    if moov_first:
        moov_len = len(build(0))
        return ftyp + build(len(ftyp) + moov_len + len(uuid)) + uuid + mdat
    return ftyp + mdat + build(len(ftyp)) + uuid


def sample_moved_out(mp4):
    """`mp4` with the chunk of its track of places (its third stco) moved to byte 4, into its ftyp."""
    at = [i for i in range(len(mp4) - 3) if mp4[i:i + 4] == b"stco"][2]
    return mp4[:at + 12] + struct.pack(">I", 4) + mp4[at + 16:]


def phone_heic(exif_in_idat=False, xmp=True):
    """A HEIF photo as a phone writes one: a coded picture, its Exif and its XMP as items, its turn as an irot property.
    The coded picture is a stand-in (cleaning decodes nothing)."""
    picture = b"\x00\x00\x00\x10hevc picture 001"
    exif = struct.pack(">I", 6) + EXIF_ID + camera_tiff(orientation=1, thumbnail=b"")
    items = [(1, b"hvc1", picture), (2, b"Exif", exif)] + ([(3, b"mime", XMP)] if xmp else [])

    def infe(item, kind):
        name = b"\x00" + (b"application/rdf+xml\x00" if kind == b"mime" else b"")
        return full(b"infe", 2, struct.pack(">HH", item, 0) + kind + name)

    iinf = full(b"iinf", 0, struct.pack(">H", len(items)) + b"".join(infe(i, k) for i, k, _ in items))
    ipco = box(b"ipco", box(b"irot", b"\x01") + box(b"ispe", bytes(4) + struct.pack(">II", 16, 8)))
    ipma = full(b"ipma", 0, struct.pack(">IHB", 1, 1, 2) + b"\x81\x02")
    idat_items = [it for it in items if it[1] == b"Exif" and exif_in_idat]
    file_items = [it for it in items if it not in idat_items]

    def build(mdat_at):
        entries, at, inner = [], mdat_at + 8, 0
        for item, _, body in items:
            if (item, _, body) in idat_items:
                entries.append(struct.pack(">HHH", item, 1, 0) + struct.pack(">IHII", 0, 1, inner, len(body)))
                inner += len(body)
            else:
                entries.append(struct.pack(">HHH", item, 0, 0) + struct.pack(">IHII", 0, 1, at, len(body)))
                at += len(body)
        iloc = full(b"iloc", 1, bytes([0x44, 0x40]) + struct.pack(">H", len(items)) + b"".join(entries))
        idat = box(b"idat", b"".join(body for _, _, body in idat_items)) if idat_items else b""
        return full(b"meta", 0, hdlr(HEIF_HANDLER) + full(b"pitm", 0, struct.pack(">H", 1)) + iinf + iloc
                    + box(b"iprp", ipco + ipma) + idat)

    ftyp = box(b"ftyp", b"heic\x00\x00\x00\x00mif1heic")
    meta = build(0)
    mdat = box(b"mdat", b"".join(body for _, _, body in file_items))
    return ftyp + build(len(ftyp) + len(meta)) + mdat


def ispe(width, height):
    return full(b"ispe", 0, struct.pack(">II", width, height))


def aux_type(urn):
    return full(b"auxC", 0, urn + b"\x00")


def user_description(lang, name, description, tags, flags=0):
    return full(b"udes", 0, b"\x00".join((lang, name, description, tags)) + b"\x00", flags=flags)


HVCC = box(b"hvcC", b"\x01" + bytes(22))          # stand-ins for a decoder's configuration
AV1C = box(b"av1C", b"\x81\x00\x0c\x00")
COLR = box(b"colr", b"prof" + icc_profile())
IROT = box(b"irot", b"\x01")
HEVC_DEPTH = b"urn:mpeg:hevc:2015:auxid:2"
AVIF_ALPHA = HEIF_ALPHA[0]
AVIF_DEPTH = b"urn:mpeg:mpegB:cicp:systems:auxiliary:depth"
APPLE_GAIN_MAP = b"urn:com:apple:photo:2020:aux:hdrgainmap"
HEIF_EXIF = struct.pack(">I", 6) + EXIF_ID + camera_tiff(orientation=1, thumbnail=b"")
GRID_1X2 = b"\x00\x00\x00\x01" + struct.pack(">HH", 32, 16)  # one row of two tiles, 32 x 16


def heif_photo(items, properties, associations, references=(), groups=(), primary=1, brand=b"heic", in_idat=(),
               hidden=(), wide=False, methods=None, same_place=None, movie=None, infe_flags=None):
    """A HEIF or AVIF photo as a phone or an encoder writes one. items: [(item, type, body)]; properties: the boxes of
    ipco (index 1 first); associations: {item: [index, negative for an essential one]}; references: [(type, from,
    [to])]; groups: [(type, group, [entity])]; the bodies of the items in in_idat lie in idat, the others in mdat in
    their order; hidden: items whose infe says so; wide: 32-bit item IDs (pitm, infe and iref of version 1 or 3, ipma
    of version 1 with two-byte associations, iloc of version 2); methods: {item: construction method} written in
    iloc; same_place: {item: another item whose place it is given}; primary None: no pitm; movie: a function of where
    the samples start that gives a moov, put after the meta, and the samples, put in mdat after the items;
    infe_flags: {item: the flags of its infe}, for flags other than the hidden one. The coded pictures are stand-ins
    (cleaning decodes nothing)."""
    methods, same_place, infe_flags = methods or {}, same_place or {}, infe_flags or {}
    idw = 4 if wide else 2

    def ident(value):
        return value.to_bytes(idw, "big")

    def infe(item, kind):
        name = b"\x00" + (b"application/rdf+xml\x00" if kind == b"mime" else b"")
        return full(b"infe", 3 if wide else 2, ident(item) + b"\x00\x00" + kind + name,
                    flags=infe_flags.get(item, HEIF_HIDDEN if item in hidden else 0))

    def build(mdat_at):
        places, at, inner = {}, mdat_at + 8, 0
        for item, _, body in items:
            if item in in_idat:
                places[item] = (1, inner, len(body))
                inner += len(body)
            else:
                places[item] = (0, at, len(body))
                at += len(body)
        for item, other in same_place.items():
            places[item] = places[other]
        entries = b"".join(ident(item) + struct.pack(">HH", methods.get(item, places[item][0]), 0)
                           + struct.pack(">IHII", 0, 1, places[item][1], places[item][2]) for item, _, _ in items)
        iloc = full(b"iloc", 2 if wide else 1, bytes([0x44, 0x40]) + len(items).to_bytes(idw, "big") + entries)
        iinf = full(b"iinf", 1 if wide else 0, len(items).to_bytes(4 if wide else 2, "big")
                    + b"".join(infe(item, kind) for item, kind, _ in items))
        iref = (full(b"iref", 1 if wide else 0, b"".join(box(kind, ident(source) + struct.pack(">H", len(targets))
                                                             + b"".join(ident(t) for t in targets))
                                                         for kind, source, targets in references))
                if references else b"")
        def association(k):
            if wide:
                return struct.pack(">H", abs(k) | (0x8000 if k < 0 else 0))
            return bytes([abs(k) | (0x80 if k < 0 else 0)])

        ipma = full(b"ipma", 1 if wide else 0, struct.pack(">I", len(associations)) + b"".join(
            ident(item) + bytes([len(indices)]) + b"".join(association(k) for k in indices)
            for item, indices in sorted(associations.items())), flags=1 if wide else 0)
        grpl = (box(b"grpl", b"".join(full(kind, 0, struct.pack(">II", group, len(entities))
                                           + b"".join(struct.pack(">I", e) for e in entities))
                                      for kind, group, entities in groups)) if groups else b"")
        idat = box(b"idat", b"".join(body for item, _, body in items if item in in_idat)) if in_idat else b""
        pitm = full(b"pitm", 1 if wide else 0, ident(primary)) if primary is not None else b""
        return full(b"meta", 0, hdlr(HEIF_HANDLER) + pitm + iinf + iref + iloc
                    + box(b"iprp", box(b"ipco", b"".join(properties)) + ipma) + grpl + idat)

    ftyp = box(b"ftyp", brand + b"\x00\x00\x00\x00mif1" + brand)
    bodies = b"".join(body for item, _, body in items if item not in in_idat)
    moov_length = len(movie(0)[0]) if movie else 0
    mdat_at = len(ftyp) + len(build(0)) + moov_length
    moov, samples = movie(mdat_at + 8 + len(bodies)) if movie else (b"", b"")
    return ftyp + build(mdat_at) + moov + box(b"mdat", bodies + samples)


def iphone_heic(thumbnail_in_idat=False):
    """A HEIF photo as an iPhone writes one: the picture, a thumbnail (of the picture before an edit cropped it, as an
    editor may leave it), the Exif and the XMP, a depth map and an HDR gain map with an XMP of its own."""
    items = [(1, b"hvc1", b"\x00\x00\x00\x10hevc primary picture"),
             (2, b"hvc1", b"\x00\x00\x00\x10hevc thumbnail with the cropped-out face"),
             (3, b"Exif", HEIF_EXIF), (4, b"mime", XMP),
             (5, b"hvc1", b"\x00\x00\x00\x10hevc depth map of the scene"),
             (6, b"hvc1", b"\x00\x00\x00\x10hevc HDR gain map"),
             (7, b"mime", b'<x:xmpmeta xmlns:x="adobe:ns:meta/"><HDRGainMapVersion>65536</HDRGainMapVersion>'
                          b'</x:xmpmeta>')]
    properties = [HVCC, ispe(16, 8), COLR, IROT, ispe(8, 4), aux_type(HEVC_DEPTH), aux_type(APPLE_GAIN_MAP)]
    associations = {1: [-1, 2, 3, -4], 2: [-1, 5], 5: [-1, 5, 6], 6: [-1, 5, 7]}
    references = [(b"thmb", 2, [1]), (b"cdsc", 3, [1]), (b"cdsc", 4, [1]), (b"auxl", 5, [1]), (b"auxl", 6, [1]),
                  (b"cdsc", 7, [6])]
    return heif_photo(items, properties, associations, references, in_idat={2} if thumbnail_in_idat else ())


def grid_heic():
    """A HEIF photo whose picture is a grid of two tiles (hidden, as a phone writes them), with a thumbnail."""
    items = [(1, b"grid", GRID_1X2), (2, b"hvc1", b"hevc tile 1 of 2"), (3, b"hvc1", b"hevc tile 2 of 2"),
             (4, b"hvc1", b"hevc thumbnail"), (5, b"Exif", HEIF_EXIF)]
    properties = [HVCC, ispe(16, 8), ispe(32, 16), COLR, IROT, ispe(8, 4)]
    associations = {1: [3, 4, -5], 2: [-1, 2], 3: [-1, 2], 4: [-1, 6]}
    references = [(b"dimg", 1, [2, 3]), (b"thmb", 4, [1]), (b"cdsc", 5, [1])]
    return heif_photo(items, properties, associations, references, in_idat={1}, hidden={2, 3})


def alpha_avif():
    """An AVIF photo with transparency (an auxiliary picture of the type alpha, premultiplied) and a depth map."""
    items = [(1, b"av01", b"av1 colour picture"), (2, b"av01", b"av1 alpha plane"), (3, b"av01", b"av1 depth map")]
    properties = [AV1C, ispe(16, 8), COLR, aux_type(AVIF_ALPHA), aux_type(AVIF_DEPTH)]
    associations = {1: [-1, 2, 3], 2: [-1, 2, 4], 3: [-1, 2, 5]}
    references = [(b"auxl", 2, [1]), (b"auxl", 3, [1]), (b"prem", 1, [2])]
    return heif_photo(items, properties, associations, references, brand=b"avif")


def described_heic(flags=0):
    """A HEIF photo with a title, a description and tags a person wrote (udes), its flags `flags`."""
    items = [(1, b"hvc1", b"\x00\x00\x00\x10hevc primary picture")]
    properties = [HVCC, ispe(16, 8), user_description(b"en", b"Our street",
                                                      b"Behind the old harbour, at my aunt's house", b"family,home",
                                                      flags=flags)]
    return heif_photo(items, properties, {1: [-1, 2, 3]})


def gain_map_avif(tone_map_in_idat=False):
    """An AVIF photo with an HDR gain map as ISO 21496-1 puts it: a tone map item (tmap) made of the picture and the
    gain map (dimg), in an alternative group (altr) with the picture, which is the primary item; the tone map's
    metadata in idat, after the groups, with `tone_map_in_idat`."""
    items = [(1, b"av01", b"av1 standard range picture"), (2, b"av01", b"av1 gain map"),
             (3, b"tmap", b"\x00tone map metadata of ISO 21496-1")]
    properties = [AV1C, ispe(16, 8), ispe(8, 4), COLR]
    associations = {1: [-1, 2, 4], 2: [-1, 3], 3: [2, 4]}
    return heif_photo(items, properties, associations, [(b"dimg", 3, [1, 2])], groups=[(b"altr", 100, [3, 1])],
                      brand=b"avif", hidden={2}, in_idat={3} if tone_map_in_idat else ())


def wide_heic():
    """iphone_heic's thumbnail and Exif with item IDs of 32 bits: infe 3, pitm, iref and ipma of version 1, ipma with
    two-byte associations, iloc of version 2."""
    items = [(70001, b"hvc1", b"\x00\x00\x00\x10hevc primary picture"),
             (70002, b"hvc1", b"\x00\x00\x00\x10hevc thumbnail with the cropped-out face"),
             (70003, b"Exif", HEIF_EXIF)]
    properties = [HVCC, ispe(16, 8), COLR, IROT, ispe(8, 4)]
    associations = {70001: [-1, 2, 3, -4], 70002: [-1, 5]}
    return heif_photo(items, properties, associations, [(b"thmb", 70002, [70001]), (b"cdsc", 70003, [70001])],
                      primary=70001, wide=True)


def motion_heic():
    """A motion photo in HEIF (Google's Motion Photo format): a photo and, in a top-level mpvd box after it, the video
    of the moments around it, an MP4 with the place, the device and the date of its own."""
    return phone_heic() + box(b"mpvd", phone_mp4(extra_tracks=False))


def animated_avif():
    """An animated AVIF (major brand avis): a still as its primary item and the frames in a track of the handler pict,
    with the place, the device and the date in the movie's udta."""
    frames = [b"av1 frame 1 of 2", b"av1 frame 2 of 2"]

    def movie(at):
        return (box(b"moov", mvhd() + trak(1, b"pict", [len(f) for f in frames], [at], 2) + udta_camera()),
                b"".join(frames))

    return heif_photo([(1, b"av01", b"av1 still picture")], [AV1C, ispe(16, 8)], {1: [-1, 2]}, brand=b"avis",
                      movie=movie)


def wide_alpha_avif():
    """alpha_avif with item IDs of 32 bits: its ipma (version 1, flags 1) has associations of two bytes each, so its
    transparency is found only when they are read so."""
    items = [(70001, b"av01", b"av1 colour picture"), (70002, b"av01", b"av1 alpha plane"),
             (70003, b"av01", b"av1 depth map")]
    properties = [AV1C, ispe(16, 8), COLR, aux_type(AVIF_ALPHA), aux_type(AVIF_DEPTH)]
    associations = {70001: [-1, 2, 3], 70002: [-1, 2, 4], 70003: [-1, 2, 5]}
    references = [(b"auxl", 70002, [70001]), (b"auxl", 70003, [70001]), (b"prem", 70001, [70002])]
    return heif_photo(items, properties, associations, references, brand=b"avif", wide=True, primary=70001)


def thumbnail_with_alpha_avif():
    """An AVIF photo with transparency whose thumbnail has a transparency of its own, as libheif writes one: the
    transparency of the thumbnail is the transparency, but of an item that goes."""
    items = [(1, b"av01", b"av1 colour picture"), (2, b"av01", b"av1 alpha plane"),
             (3, b"av01", b"av1 thumbnail"), (4, b"av01", b"av1 alpha plane of the thumbnail")]
    properties = [AV1C, ispe(16, 8), aux_type(AVIF_ALPHA), ispe(8, 4)]
    associations = {1: [-1, 2], 2: [-1, 2, 3], 3: [-1, 4], 4: [-1, 4, 3]}
    references = [(b"auxl", 2, [1]), (b"thmb", 3, [1]), (b"auxl", 4, [3])]
    return heif_photo(items, properties, associations, references, brand=b"avif")


def metadata_on_an_infe():
    """A HEIF photo whose XMP item lies on one byte of the meta: the last byte of the flags of the thumbnail's infe,
    which says 2 (a flag other than hidden). Cleaning empties that byte (step 1), then hides the thumbnail (step 2):
    its flags become 1."""
    items = [(1, b"hvc1", b"\x00\x00\x00\x10hevc primary picture"),
             (2, b"hvc1", b"\x00\x00\x00\x10hevc thumbnail with the cropped-out face"), (3, b"mime", b"")]
    properties = [HVCC, ispe(16, 8), ispe(8, 4)]
    data = heif_photo(items, properties, {1: [-1, 2], 2: [-1, 3]}, [(b"thmb", 2, [1]), (b"cdsc", 3, [1])],
                      infe_flags={2: 2})
    flags = data.index(full(b"infe", 2, b"\x00\x02\x00\x00hvc1\x00", flags=2)) + 11
    entry = b"\x00\x03" + struct.pack(">HHIH", 0, 0, 0, 1)
    at = data.index(entry) + len(entry)
    assert u32(data, at + 4) == 0, "the XMP item has a length already"
    return data[:at] + struct.pack(">II", flags, 1) + data[at + 8:]


def group_cut_short(data):
    """`data` with the count of the entities of its first altr group made one more than its box holds."""
    at = data.index(b"altr") + 4 + 4 + 4
    return data[:at] + struct.pack(">I", u32(data, at) + 1) + data[at + 4:]


def reference_cut_short(data):
    """`data` with the count of its first thmb reference made 3, past its box."""
    at = data.index(b"thmb") + 4 + 2
    return data[:at] + struct.pack(">H", 3) + data[at + 2:]


# ---------------------------------------------------------------------------------------------------------------------
# PNG, GIF and WebP of the cases
# ---------------------------------------------------------------------------------------------------------------------

def png_with(base, after_ihdr=b"", before_iend=b"", trailer=b""):
    ihdr_end = 8 + 12 + u32(base, 8)
    iend = base.rindex(b"IEND") - 4
    return base[:ihdr_end] + after_ihdr + base[ihdr_end:iend] + before_iend + base[iend:] + trailer


def zlib_stored(data):
    """A zlib stream of stored blocks: the same bytes on every machine, whatever its zlib compresses to."""
    out = bytearray(b"\x78\x01")
    for at in range(0, len(data), 65535):
        piece = data[at:at + 65535]
        out += bytes([1 if at + 65535 >= len(data) else 0]) + struct.pack("<HH", len(piece), len(piece) ^ 0xFFFF)
        out += piece
    return bytes(out + struct.pack(">I", zlib.adler32(data) & 0xFFFFFFFF))


def itxt(keyword, text):
    return png_chunk(b"iTXt", keyword + b"\x00\x00\x00\x00\x00" + text)


SCREENSHOT_PNG = png_with(
    BASE_PNG,
    after_ihdr=(png_chunk(b"sRGB", b"\x00") + png_chunk(b"iCCP", b"Display P3\x00\x00" + zlib_stored(icc_profile()))
                + png_chunk(b"pHYs", struct.pack(">IIB", 5669, 5669, 1))
                + png_chunk(b"eXIf", camera_tiff(orientation=1, thumbnail=b""))
                + itxt(b"XML:com.adobe.xmp", XMP) + png_chunk(b"tEXt", b"Software\x00Screenshot 2.1")
                + png_chunk(b"tIME", struct.pack(">HBBBBB", 2026, 12, 1, 9, 15, 30))
                + png_chunk(b"iDOT", bytes(28))),
    trailer=b"after the end")


def gif_extension(label, payload_blocks):
    return b"\x21" + bytes([label]) + b"".join(bytes([len(p)]) + p for p in payload_blocks) + b"\x00"


def gif_with(base, before_image=b"", trailer=b""):
    flags = base[10]
    image_at = 13 + (3 * 2 ** ((flags & 7) + 1) if flags & 0x80 else 0)
    while base[image_at] == 0x21:
        j = image_at + 2
        while base[j]:
            j += 1 + base[j]
        image_at = j + 1
    return base[:image_at] + before_image + base[image_at:] + trailer


GIF_LOOP = gif_extension(0xFF, [b"NETSCAPE2.0", b"\x01\x00\x00"])
GIF_XMP = gif_extension(0xFF, [b"XMP DataXMP", XMP[:200], XMP[200:]])
GIF_COMMENT = gif_extension(0xFE, [b"taken at the old harbour"])
GIF_ICC = gif_extension(0xFF, [b"ICCRGBG1012", icc_profile()[:200]])


def webp_chunk(fourcc, body):
    return fourcc + struct.pack("<I", len(body)) + body + (b"\x00" if len(body) & 1 else b"")


def webp_extended(base, with_exif=True, with_xmp=True, with_icc=True, unknown=False):
    """The WebP of `base` (a simple lossless one) in the extended format with an ICC profile, an EXIF and an XMP."""
    image = base[12:]
    flags = (0x20 if with_icc else 0) | (0x08 if with_exif else 0) | (0x04 if with_xmp else 0)
    vp8x = webp_chunk(b"VP8X", bytes([flags, 0, 0, 0]) + (15).to_bytes(3, "little") + (7).to_bytes(3, "little"))
    body = (b"WEBP" + vp8x + (webp_chunk(b"ICCP", icc_profile()) if with_icc else b"") + image
            + (webp_chunk(b"EXIF", camera_tiff(order="II", thumbnail=b"")) if with_exif else b"")
            + (webp_chunk(b"XMP ", XMP) if with_xmp else b"") + (webp_chunk(b"KQxx", b"odd") if unknown else b""))
    return b"RIFF" + struct.pack("<I", len(body)) + body


# ---------------------------------------------------------------------------------------------------------------------
# The cases
# ---------------------------------------------------------------------------------------------------------------------

def strip_case(what, data, expect_unreadable=False, expect_orientation=None, expect_parts=None, note=None):
    case = {"what": what, "kind": kind_of(data), "inHex": data.hex()}
    try:
        made = strip(data)
    except Unreadable:
        made = None
    if expect_unreadable:
        assert made is None, what
        case.update({"expectUnreadable": True, "expectHex": None})
    else:
        assert made is not None, what
        assert strip(made) == made, f"{what}: not a fixed point"
        case.update({"expectUnreadable": False, "expectHex": made.hex()})
        if expect_parts is not None:
            assert parts(made) == expect_parts, (what, parts(made))
            case["expectParts"] = expect_parts
        if expect_orientation is not None:
            got = orientation_of(made)
            assert got == expect_orientation, (what, got)
            case["expectOrientation"] = expect_orientation
        if case["kind"] == "bmff":
            assert len(made) == len(data), what
    if note:
        case["note"] = note
    return case


def orientation_of(data):
    kind = kind_of(data)
    if kind == "jpeg":
        for marker, start, end in jpeg_frame(data):
            if jpeg_label(data, marker, start, end) == "Exif":
                return tiff_orientation(data[start + 10:end])
        return 1
    if kind == "png":
        for name, start, end in png_chunks(data):
            if name == "eXIf":
                return tiff_orientation(data[start + 8:end - 4])
        return 1
    return 1


JPEG_FRAME = ["DQT", "DQT", "SOF0", "DHT", "DHT", "DHT", "DHT", "SOS", "EOI"]


def jpeg_cases():
    little = segment(0xE1, EXIF_ID + camera_tiff(order="II", orientation=8))
    return [
        strip_case("a phone's camera photo: Exif with the place, the device, the dates, the owner and a thumbnail, "
                   "XMP with the place, an ICC profile, MPF and a second picture after EOI",
                   CAMERA_JPEG, expect_orientation=6, expect_parts=["SOI", "JFIF", "Exif", "ICC"] + JPEG_FRAME),
        strip_case("Exif first and no JFIF, as many phones write it; orientation 1 leaves no Exif",
                   jpeg_with(BASE_JPEG, before=segment(0xE1, EXIF_ID + camera_tiff(orientation=1)), jfif=False),
                   expect_orientation=1, expect_parts=["SOI"] + JPEG_FRAME),
        strip_case("a little-endian Exif with orientation 8",
                   jpeg_with(BASE_JPEG, after_jfif=little), expect_orientation=8,
                   expect_parts=["SOI", "JFIF", "Exif"] + JPEG_FRAME),
        strip_case("an Exif without an orientation", jpeg_with(BASE_JPEG, after_jfif=segment(
            0xE1, EXIF_ID + camera_tiff(orientation=None))), expect_orientation=1,
                   expect_parts=["SOI", "JFIF"] + JPEG_FRAME),
        strip_case("orientation 9 is out of range: as 1", jpeg_with(BASE_JPEG, after_jfif=segment(
            0xE1, EXIF_ID + camera_tiff(orientation=9))), expect_orientation=1),
        strip_case("orientation 0 is out of range: as 1", jpeg_with(BASE_JPEG, after_jfif=segment(
            0xE1, EXIF_ID + camera_tiff(orientation=0))), expect_orientation=1),
        strip_case("an Exif whose first directory lies past its end: orientation 1",
                   jpeg_with(BASE_JPEG, after_jfif=bad_exif(b"MM\x00\x2a\x00\x00\x40\x00" + bytes(8))),
                   expect_orientation=1, expect_parts=["SOI", "JFIF"] + JPEG_FRAME),
        strip_case("an orientation of type LONG is not read: orientation 1",
                   jpeg_with(BASE_JPEG, after_jfif=bad_exif(b"MM\x00\x2a\x00\x00\x00\x08\x00\x01"
                                                            + struct.pack(">HHII", 0x0112, 4, 1, 6) + bytes(4))),
                   expect_orientation=1),
        strip_case("two Exif segments: the first says the orientation (3), the second (6) is not read",
                   jpeg_with(BASE_JPEG, after_jfif=segment(0xE1, EXIF_ID + camera_tiff(orientation=3))
                             + segment(0xE1, EXIF_ID + camera_tiff(orientation=6))), expect_orientation=3),
        strip_case("a JFIF APP0 with a thumbnail of 2 x 1 pixels: the thumbnail goes, the JFIF stays",
                   jfif_with_thumbnail(BASE_JPEG), expect_parts=["SOI", "JFIF"] + JPEG_FRAME),
        strip_case("a JFXX thumbnail extension, IPTC, a comment, APP3 to APP12 and APP15 go; Adobe APP14 stays",
                   jpeg_with(BASE_JPEG, after_jfif=segment(0xE0, b"JFXX\x00\x10" + BASE_JPEG) + IPTC_SEGMENT
                             + COMMENT + b"".join(segment(m, b"maker data") for m in range(0xE3, 0xED))
                             + segment(0xEF, b"maker data") + ADOBE_SEGMENT + segment(0xEE, b"Other data")),
                   expect_parts=["SOI", "JFIF", "Adobe"] + JPEG_FRAME),
        strip_case("an ICC profile in three APP2 segments stays, in its order",
                   jpeg_with(BASE_JPEG, after_jfif=icc_segments(icc_profile(b"Display P3 " * 40), 3)),
                   expect_parts=["SOI", "JFIF", "ICC", "ICC", "ICC"] + JPEG_FRAME),
        strip_case("XMP and an extended XMP alone (a place, no Exif)",
                   jpeg_with(BASE_JPEG, after_jfif=XMP_SEGMENT + segment(
                       0xE1, b"http://ns.adobe.com/xmp/extension/\x00" + bytes(40) + XMP)),
                   expect_parts=["SOI", "JFIF"] + JPEG_FRAME),
        strip_case("metadata between the tables and after the frame header goes too",
                   BASE_JPEG[:BASE_JPEG.index(b"\xff\xc0")] + EXIF_CAMERA + COMMENT + BASE_JPEG[
                       BASE_JPEG.index(b"\xff\xc0"):BASE_JPEG.index(b"\xff\xda")] + XMP_SEGMENT + BASE_JPEG[
                       BASE_JPEG.index(b"\xff\xda"):], expect_orientation=6),
        strip_case("fill bytes before markers are dropped",
                   BASE_JPEG.replace(b"\xff\xdb", b"\xff\xff\xff\xdb").replace(b"\xff\xd9", b"\xff\xff\xd9"),
                   expect_parts=["SOI", "JFIF"] + JPEG_FRAME),
        strip_case("a progressive JPEG: every scan and its tables stay",
                   jpeg_with(PROGRESSIVE_JPEG, after_jfif=EXIF_CAMERA), expect_orientation=6),
        strip_case("restart markers in the entropy-coded data are no segments",
                   jpeg_with(RESTART_JPEG, after_jfif=EXIF_CAMERA + COMMENT), expect_orientation=6,
                   expect_parts=["SOI", "JFIF", "Exif", "DQT", "DQT", "SOF0", "DHT", "DHT", "DHT", "DHT", "DRI",
                                 "SOS", "EOI"]),
        strip_case("RST0 and RST7 inside the entropy-coded data stay in the scan; they end nothing",
                   jpeg_with(with_restart_markers(RESTART_JPEG), after_jfif=EXIF_CAMERA), expect_orientation=6,
                   expect_parts=["SOI", "JFIF", "Exif", "DQT", "DQT", "SOF0", "DHT", "DHT", "DHT", "DHT", "DRI",
                                 "SOS", "EOI"]),
        strip_case("a phone's trailer after EOI (a second picture, a motion photo's video) goes",
                   BASE_JPEG + b"\x00\x00\x00\x18ftypmp42" + bytes(16) + b"SEFHtrailer"),
        strip_case("a clean photo is left as it is", BASE_JPEG, expect_parts=["SOI", "JFIF"] + JPEG_FRAME),
        strip_case("cut before EOI: cannot be cleaned", CAMERA_JPEG[:-len(GAIN_MAP) - 40], expect_unreadable=True),
        strip_case("a segment longer than the file: cannot be cleaned",
                   BASE_JPEG[:2] + b"\xff\xe1\xff\xf0Exif\x00\x00" + BASE_JPEG[2:], expect_unreadable=True),
        strip_case("no scan before EOI: cannot be cleaned", BASE_JPEG[:BASE_JPEG.index(b"\xff\xda")] + b"\xff\xd9",
                   expect_unreadable=True),
    ]


def png_cases():
    return [
        strip_case("a screenshot: eXIf with the place and the device, XMP, text, time and Apple's iDOT go; sRGB, the "
                   "ICC profile and the density stay", SCREENSHOT_PNG, expect_orientation=1,
                   expect_parts=["IHDR", "sRGB", "iCCP", "pHYs", "PLTE", "IDAT", "IEND"]),
        strip_case("an eXIf with orientation 6 leaves one with the orientation alone, after IHDR",
                   png_with(BASE_PNG, after_ihdr=png_chunk(b"eXIf", camera_tiff(orientation=6, thumbnail=b""))),
                   expect_orientation=6, expect_parts=["IHDR", "eXIf", "PLTE", "IDAT", "IEND"]),
        strip_case("the chunks of an animated PNG stay",
                   png_with(BASE_PNG, after_ihdr=png_chunk(b"acTL", struct.pack(">II", 1, 0)) + png_chunk(
                       b"fcTL", struct.pack(">IIIIIHHBB", 0, 16, 8, 0, 0, 1, 10, 0, 0))
                       + png_chunk(b"tEXt", b"Comment\x00made at home")),
                   expect_parts=["IHDR", "acTL", "fcTL", "PLTE", "IDAT", "IEND"]),
        strip_case("a clean PNG is left as it is", BASE_PNG, expect_parts=["IHDR", "PLTE", "IDAT", "IEND"]),
        strip_case("no IEND: cannot be cleaned", BASE_PNG[:-12], expect_unreadable=True),
    ]


def gif_cases():
    return [
        strip_case("a comment and an XMP go; the loop and the colour profile stay",
                   gif_with(BASE_GIF, before_image=GIF_LOOP + GIF_ICC + GIF_COMMENT + GIF_XMP, trailer=b"junk")),
        strip_case("a clean GIF is left as it is", BASE_GIF),
        strip_case("no trailer: cannot be cleaned", BASE_GIF[:-1], expect_unreadable=True),
    ]


def webp_cases():
    return [
        strip_case("EXIF and XMP go and their flags are cleared; the ICC profile stays",
                   webp_extended(BASE_WEBP), expect_parts=["VP8X", "ICCP", "VP8L"]),
        strip_case("an unknown chunk of odd size goes and the RIFF size is counted again",
                   webp_extended(BASE_WEBP, with_icc=False, with_xmp=False, unknown=True),
                   expect_parts=["VP8X", "VP8L"]),
        strip_case("a clean WebP is left as it is", BASE_WEBP, expect_parts=["VP8L"]),
        strip_case("a RIFF size past the end: cannot be cleaned",
                   BASE_WEBP[:4] + struct.pack("<I", len(BASE_WEBP)) + BASE_WEBP[8:], expect_unreadable=True),
    ]


def bmff_cases():
    after_heic = ["ftyp", "meta", "meta/hdlr", "meta/pitm", "meta/iinf", "meta/iloc", "meta/iprp", "mdat"]
    return [
        strip_case("an MP4 from a phone, index first: udta, meta and the XMP uuid become free space, the times 0, the "
                   "track of places and the timecode go with their samples; the picture, the sound and the turn stay",
                   phone_mp4()),
        strip_case("the same with the index after the media data", phone_mp4(moov_first=False)),
        strip_case("version 1 times (64 bits), chunk offsets of 64 bits and an mdat of a large size",
                   phone_mp4(version=1, wide=True, large_mdat=True)),
        strip_case("a phone's video with a picture and a sound only, no XMP", phone_mp4(extra_tracks=False, xmp=False)),
        strip_case("a cleaned MP4 is left as it is", strip_bmff(phone_mp4())),
        strip_case("a HEIF photo: its Exif and XMP items are emptied, the picture and its turn stay",
                   phone_heic(), expect_parts=after_heic),
        strip_case("a HEIF photo whose Exif lies in idat", phone_heic(exif_in_idat=True, xmp=False),
                   expect_parts=after_heic[:-2] + ["meta/iprp", "meta/idat", "mdat"]),
        strip_case("a box longer than the file: cannot be cleaned",
                   phone_mp4()[:-10], expect_unreadable=True),
        strip_case("a udta at the top of the file (the place, the device, the date) becomes free space",
                   box(b"ftyp", b"isom\x00\x00\x00\x00isom") + udta_camera() + box(b"mdat", VIDEO_SAMPLES[0]),
                   expect_parts=["ftyp", "free", "mdat"]),
        strip_case("a fragmented file with a track to drop: cannot be cleaned in place",
                   phone_mp4() + box(b"moof", full(b"mfhd", 0, struct.pack(">I", 1))), expect_unreadable=True),
        strip_case("a sample of a track to drop outside the media data: cannot be cleaned",
                   sample_moved_out(phone_mp4()), expect_unreadable=True),
    ]


def picture_meta(data):
    return next(found for found in bmff_boxes(data, 0, len(data)) if found[0] == b"meta")


def heif_facts(data):
    """What a person checks in a cleaned picture: the items whose infe says hidden, and the references as
    "type from>to,to", in their order."""
    layout = heif_layout(data, picture_meta(data))
    hidden = sorted(item for item, at in layout.infes.items() if data[at + 3] & HEIF_HIDDEN)
    references = [f"{kind.decode('latin-1')} {source}>{','.join(str(t) for t in targets)}"
                  for _, kind, source, targets in layout.references]
    return hidden, references


def heif_case(what, data, kept, dropped, hidden=None, references=None, **more):
    """A case of section 3.5 for a picture: the items kept and dropped (heif_parts) and, after cleaning, the items
    hidden and the references, each written by hand."""
    _, got_kept, _, got_dropped = heif_parts(data, picture_meta(data))
    assert (sorted(got_kept), sorted(got_dropped)) == (kept, dropped), (what, got_kept, got_dropped)
    case = strip_case(what, data, **more)
    case.update({"expectKept": kept, "expectDropped": dropped})
    made = bytes.fromhex(case["expectHex"])
    got_hidden, got_references = heif_facts(made)
    if hidden is not None:
        assert got_hidden == hidden, (what, got_hidden)
        case["expectHidden"] = hidden
    if references is not None:
        assert got_references == references, (what, got_references)
        case["expectReferences"] = references
    return case


def heif_cases():
    """Version 2 of section 3.5 for a HEIF or an AVIF picture: what it is made of stays, every other picture goes."""
    meta_parts = ["ftyp", "meta", "meta/hdlr", "meta/pitm", "meta/iinf", "meta/iref", "meta/iloc", "meta/iprp"]
    cleaned_iphone = strip_bmff(iphone_heic())
    return [
        heif_case("a HEIF photo from a phone: its thumbnail, its depth map and its HDR gain map become zeros and "
                  "hidden, their references free; the Exif and the XMPs are emptied; the picture, its colour and its "
                  "turn stay",
                  iphone_heic(), kept=[1], dropped=[2, 5, 6], hidden=[2, 5, 6],
                  references=["free 2>1", "cdsc 3>1", "cdsc 4>1", "free 5>1", "free 6>1", "cdsc 7>6"],
                  expect_parts=meta_parts + ["mdat"]),
        heif_case("the same with the thumbnail in idat", iphone_heic(thumbnail_in_idat=True), kept=[1],
                  dropped=[2, 5, 6], hidden=[2, 5, 6]),
        heif_case("a cleaned HEIF photo is left as it is", cleaned_iphone, kept=[1], dropped=[2, 5, 6],
                  hidden=[2, 5, 6]),
        heif_case("a picture that is a grid: its tiles stay (hidden, as they were), its thumbnail goes",
                  grid_heic(), kept=[1, 2, 3], dropped=[4], hidden=[2, 3, 4],
                  references=["dimg 1>2,3", "free 4>1", "cdsc 5>1"]),
        heif_case("an AVIF with transparency and a depth map: the transparency stays, the depth map goes",
                  alpha_avif(), kept=[1, 2], dropped=[3], hidden=[3],
                  references=["auxl 2>1", "free 3>1", "prem 1>2"]),
        heif_case("a title, a description and tags (udes) become empty text of the same length", described_heic(),
                  kept=[1], dropped=[], hidden=[], references=[]),
        heif_case("an AVIF with an ISO 21496-1 gain map: the tone map and the gain map go, their alternative group "
                  "becomes free space; the photo is drawn in standard range", gain_map_avif(), kept=[1],
                  dropped=[2, 3], hidden=[2, 3], references=["free 3>1,2"],
                  expect_parts=["ftyp", "meta", "meta/hdlr", "meta/pitm", "meta/iinf", "meta/iref", "meta/iloc",
                                "meta/iprp", "meta/grpl", "mdat"]),
        heif_case("item IDs of 32 bits", wide_heic(), kept=[70001], dropped=[70002], hidden=[70002],
                  references=["free 70002>70001", "cdsc 70003>70001"]),
        heif_case("a motion photo: the video in mpvd becomes free space", motion_heic(), kept=[1], dropped=[],
                  expect_parts=["ftyp", "meta", "meta/hdlr", "meta/pitm", "meta/iinf", "meta/iloc", "meta/iprp",
                                "mdat", "free"]),
        heif_case("an animated AVIF: its track of pictures (pict) stays with its frames; the udta of its movie becomes "
                  "free space and the times 0", animated_avif(), kept=[1], dropped=[],
                  expect_parts=["ftyp", "meta", "meta/hdlr", "meta/pitm", "meta/iinf", "meta/iloc", "meta/iprp",
                                "moov", "moov/mvhd", "moov/trak", "moov/trak/tkhd", "moov/trak/mdia",
                                "moov/trak/mdia/mdhd", "moov/trak/mdia/hdlr", "moov/trak/mdia/minf",
                                "moov/trak/mdia/minf/dinf", "moov/trak/mdia/minf/dinf/dref",
                                "moov/trak/mdia/minf/stbl", "moov/trak/mdia/minf/stbl/stsd",
                                "moov/trak/mdia/minf/stbl/stts", "moov/trak/mdia/minf/stbl/stsc",
                                "moov/trak/mdia/minf/stbl/stsz", "moov/trak/mdia/minf/stbl/stco", "moov/free", "mdat"]),
        strip_case("a picture without a primary item: cannot be cleaned",
                   heif_photo([(1, b"hvc1", b"hevc picture")], [HVCC, ispe(16, 8)], {1: [-1, 2]}, primary=None),
                   expect_unreadable=True),
        strip_case("a thumbnail whose bytes are the picture's: cannot be cleaned",
                   heif_photo([(1, b"hvc1", b"hevc picture"), (2, b"hvc1", b"hevc thumbnail")], [HVCC, ispe(16, 8)],
                              {1: [-1, 2], 2: [-1, 2]}, [(b"thmb", 2, [1])], same_place={2: 1}),
                   expect_unreadable=True),
        strip_case("an association with a property past ipco: cannot be cleaned",
                   heif_photo([(1, b"hvc1", b"hevc picture")], [HVCC, ispe(16, 8)], {1: [-1, 2, 9]}),
                   expect_unreadable=True),
        strip_case("a picture built from another item's bytes (construction method 2): cannot be cleaned",
                   heif_photo([(1, b"hvc1", b"hevc picture"), (2, b"hvc1", b"hevc thumbnail")], [HVCC, ispe(16, 8)],
                              {1: [-1, 2], 2: [-1, 2]}, [(b"thmb", 2, [1])], methods={1: 2}),
                   expect_unreadable=True),
        strip_case("a reference that names more items than its box holds: cannot be cleaned",
                   reference_cut_short(iphone_heic()), expect_unreadable=True),
        heif_case("a description whose flags are not 0: its version and its flags stay, every other byte becomes 0",
                  described_heic(flags=1), kept=[1], dropped=[], hidden=[], references=[]),
        heif_case("item IDs of 32 bits and associations of two bytes: the transparency is found, the depth map goes",
                  wide_alpha_avif(), kept=[70001, 70002], dropped=[70003], hidden=[70003],
                  references=["auxl 70002>70001", "free 70003>70001", "prem 70001>70002"]),
        heif_case("a thumbnail with a transparency of its own: the thumbnail and its transparency go",
                  thumbnail_with_alpha_avif(), kept=[1, 2], dropped=[3, 4], hidden=[3, 4],
                  references=["auxl 2>1", "free 3>1", "free 4>3"]),
        heif_case("an XMP item on the flags of the thumbnail's infe: the byte is emptied first, then the thumbnail hidden",
                  metadata_on_an_infe(), kept=[1], dropped=[2], hidden=[2], references=["free 2>1", "cdsc 3>1"]),
        strip_case("an entity group that names more entities than its box holds: cannot be cleaned",
                   group_cut_short(gain_map_avif(tone_map_in_idat=True)), expect_unreadable=True),
        strip_case("no primary item, and an item whose ID is 0: cannot be cleaned",
                   heif_photo([(0, b"hvc1", b"hevc picture")], [HVCC, ispe(16, 8)], {0: [-1, 2]}, primary=None),
                   expect_unreadable=True),
        strip_case("a primary item that is the Exif: cannot be cleaned",
                   heif_photo([(1, b"Exif", HEIF_EXIF), (2, b"hvc1", b"hevc picture")], [HVCC, ispe(16, 8)],
                              {2: [-1, 2]}, [(b"cdsc", 1, [2])]), expect_unreadable=True),
    ]


def ebml(ident, payload):
    """An EBML element (WebM, Matroska): its ID, its size as a variable-length integer, its payload."""
    for length in range(1, 9):
        if len(payload) < (1 << (7 * length)) - 1:
            return ident + (len(payload) | (1 << (7 * length))).to_bytes(length, "big") + payload
    raise ValueError("too long")


def riff_chunk(fourcc, payload):
    return fourcc + struct.pack("<I", len(payload)) + payload + b"\x00" * (len(payload) & 1)


def matroska(doc_type=b"matroska", codec=b"V_MPEG4/ISO/AVC"):
    """A WebM or Matroska video as a muxer writes one after a phone's video: the date (DateUTC), the title, the
    software, and the place in Tags."""
    date = (1_796_105_730 - 978_307_200) * 1_000_000_000  # 2026-12-01 06:15:30 UTC in nanoseconds since 2001
    header = ebml(b"\x1a\x45\xdf\xa3", ebml(b"\x42\x86", b"\x01") + ebml(b"\x42\xf7", b"\x01")
                  + ebml(b"\x42\xf2", b"\x04") + ebml(b"\x42\xf3", b"\x08") + ebml(b"\x42\x82", doc_type)
                  + ebml(b"\x42\x87", b"\x04") + ebml(b"\x42\x85", b"\x02"))
    info = ebml(b"\x15\x49\xa9\x66", ebml(b"\x2a\xd7\xb1", b"\x0f\x42\x40") + ebml(b"\x4d\x80", b"Lavf61.7.100")
                + ebml(b"\x57\x41", b"KQ-7 Pro Camera 17.2") + ebml(b"\x44\x61", date.to_bytes(8, "big"))
                + ebml(b"\x7b\xa9", b"At the old harbour"))
    tracks = ebml(b"\x16\x54\xae\x6b", ebml(b"\xae", ebml(b"\xd7", b"\x01") + ebml(b"\x83", b"\x01")
                                                 + ebml(b"\x86", codec)))
    cluster = ebml(b"\x1f\x43\xb6\x75", ebml(b"\xe7", b"\x00") + ebml(b"\xa3", b"\x81\x00\x00\x80picture1"))
    tags = ebml(b"\x12\x54\xc3\x67", ebml(b"\x73\x73", ebml(b"\x67\xc8", ebml(b"\x45\xa3", b"LOCATION")
                                                                  + ebml(b"\x44\x87", b"+41.0082+028.9784/"))))
    return header + ebml(b"\x18\x53\x80\x67", info + tracks + cluster + tags)


def camera_avi():
    """An AVI as a camera writes one: the date of the recording (IDIT), and the date and the device in LIST INFO."""
    strl = riff_chunk(b"LIST", b"strl" + riff_chunk(b"strh", b"vidsMJPG" + bytes(48)) + riff_chunk(b"strf", bytes(40)))
    hdrl = riff_chunk(b"LIST", b"hdrl" + riff_chunk(b"avih", bytes(56)) + strl
                      + riff_chunk(b"IDIT", b"TUE DEC 01 09:15:30 2026\n\x00"))
    info = riff_chunk(b"LIST", b"INFO" + riff_chunk(b"ICRD", b"2026-12-01\x00") + riff_chunk(b"ISFT", b"KQ-7 Pro\x00"))
    movi = riff_chunk(b"LIST", b"movi" + riff_chunk(b"00dc", b"\xff\xd8mjpeg frame\xff\xd9"))
    body = b"AVI " + hdrl + info + movi + riff_chunk(b"idx1", b"00dc" + struct.pack("<III", 0x10, 4, 16))
    return b"RIFF" + struct.pack("<I", len(body)) + body


def other_video_cases():
    """Section 6: a video whose bytes are of kind other (WebM, Matroska, AVI) is not cleaned and is no media: offered
    as a file, it goes byte for byte under its own name."""
    files = [("a WebM video (EBML, DocType webm)", matroska(b"webm", b"V_VP9")),
             ("a Matroska video (EBML, DocType matroska)", matroska()), ("an AVI video from a camera", camera_avi())]
    out = []
    for what, data in files:
        assert kind_of(data) == "other" and media_name(data) is None, what
        out.append({"what": what, "hex": data.hex(), "expectKind": "other", "expectStem": None,
                    "expectExtension": None})
    return out


def kinds():
    files = [("JPEG", BASE_JPEG), ("PNG", BASE_PNG), ("GIF", BASE_GIF), ("WebP", BASE_WEBP), ("MP4", phone_mp4()),
             ("HEIF", phone_heic()), ("a QuickTime file that starts with wide", box(b"wide") + box(b"mdat")),
             ("a BMP", b"BM" + bytes(40)), ("a TIFF (a camera's raw file)", b"MM\x00\x2a" + bytes(12)),
             ("a JPEG named .png", BASE_JPEG), ("text", b"not a picture")]
    return [{"what": what, "headHex": data[:16].hex(), "expectKind": kind_of(data)} for what, data in files]


def orientation_cases():
    cases = []
    for what, tiff in [("big-endian, 6", camera_tiff("MM", 6, b"")), ("little-endian, 8", camera_tiff("II", 8, b"")),
                       ("none", camera_tiff("MM", None, b"")), ("9", camera_tiff("MM", 9, b"")),
                       ("the TIFF a client writes for 5", orientation_tiff(5)),
                       ("little-endian, of type LONG (its first two bytes say 6): not read",
                        b"II\x2a\x00" + struct.pack("<IH", 8, 1) + struct.pack("<HHII", TAG_ORIENTATION, LONG, 1, 6)
                        + bytes(4)),
                       ("not a TIFF", b"XX\x00\x2a\x00\x00\x00\x08"), ("too short", b"MM\x00\x2a"),
                       ("a directory past the end", b"MM\x00\x2a\x00\x00\x01\x00")]:
        cases.append({"what": what, "tiffHex": tiff.hex(), "expect": tiff_orientation(tiff)})
    return cases


def clean_cases():
    files = [("a camera photo", CAMERA_JPEG, False), ("that photo cleaned", strip_jpeg(CAMERA_JPEG), True),
             ("a clean JPEG", BASE_JPEG, True), ("a JPEG with a comment", jpeg_with(BASE_JPEG, after_jfif=COMMENT),
                                                  False),
             ("a JPEG with an Exif of orientation 6 alone, as a client writes it",
              jpeg_with(BASE_JPEG, after_jfif=jpeg_exif_segment(6)), True),
             ("a JPEG with an Exif of orientation 6 and the resolution, as an encoder writes it",
              jpeg_with(BASE_JPEG, after_jfif=segment(0xE1, EXIF_ID + tiff_bytes(
                  "MM", [("IFD0", [(0x0112, SHORT, [6]), (0x011A, RATIONAL, [(72, 1)])])]))), False),
             ("a JPEG with an Exif of orientation 1 alone", jpeg_with(BASE_JPEG, after_jfif=jpeg_exif_segment(1)),
              False),
             ("a screenshot PNG", SCREENSHOT_PNG, False), ("that PNG cleaned", strip_png(SCREENSHOT_PNG), True),
             ("an MP4 from a phone", phone_mp4(), False), ("that MP4 cleaned", strip_bmff(phone_mp4()), True),
             ("a HEIF photo", phone_heic(), False), ("that photo cleaned", strip_bmff(phone_heic()), True),
             ("a BMP", b"BM" + bytes(40), False)]
    out = []
    for what, data, expect in files:
        assert is_clean(data) == expect, what
        out.append({"what": what, "hex": data.hex(), "expectClean": expect})
    return out


def with_brand(data, brand):
    """`data`, whose first box is an ftyp, with the major brand `brand` (four bytes); every offset stays."""
    assert data[4:8] == b"ftyp" and len(brand) == 4
    return data[:8] + brand + data[12:]


def name_cases():
    sound = (box(b"ftyp", b"M4A \x00\x00\x00\x00M4A isom")
             + box(b"moov", mvhd() + trak(1, b"soun", [len(s) for s in SOUND_SAMPLES], [0], 2))
             + box(b"mdat", b"".join(SOUND_SAMPLES)))
    files = [("a JPEG", BASE_JPEG), ("a PNG", BASE_PNG), ("a GIF", BASE_GIF), ("a WebP", BASE_WEBP),
             ("a QuickTime video (major brand qt)", phone_mp4()),
             ("an MP4 video (major brand isom)", with_brand(phone_mp4(), b"isom")),
             ("an MP4 video (major brand mp42)", with_brand(phone_mp4(), b"mp42")),
             ("a 3GPP video (major brand 3gp4)", with_brand(phone_mp4(), b"3gp4")),
             ("a 3GPP2 video (major brand 3g2a)", with_brand(phone_mp4(), b"3g2a")),
             ("an older QuickTime video without ftyp", box(b"wide") + box(b"moov", mvhd() + trak(
                 1, b"vide", [len(s) for s in VIDEO_SAMPLES], [16], 2)) + box(b"mdat", b"".join(VIDEO_SAMPLES))),
             ("a HEIF photo (major brand heic)", phone_heic()),
             ("a HEIF photo (major brand mif1)", with_brand(phone_heic(), b"mif1")),
             ("an AVIF photo (major brand avif)", with_brand(phone_heic(), b"avif")),
             ("an AVIF sequence's still (major brand avis)", with_brand(phone_heic(), b"avis")),
             ("an MP4 video with a top-level meta of iTunes tags (handler mdir): a video, not a photo",
              with_brand(phone_mp4(), b"isom") + full(b"meta", 0, hdlr(b"mdir") + box(b"ilst"))),
             ("sound alone (a voice note): no photo or video", sound),
             ("a BMP: section 6 names it", b"BM" + bytes(40))]
    out = []
    for what, data in files:
        made = media_name(data)
        out.append({"what": what, "hex": data.hex(), "expectStem": made[0] if made else None,
                    "expectExtension": made[1] if made else None})
    return out


def vectors():
    return {
        "contract": "docs/MEDIA-METADATA.md",
        "rules": {
            "jpegKeptApps": ["JFIF without a thumbnail", "ICC", "Adobe"],
            "jpegExifWritten": "Exif\\0\\0 + the TIFF of orientationTiffHex, only for an orientation other than 1",
            "orientationTiffHex": {str(o): orientation_tiff(o).hex() for o in range(2, 9)},
            "pngKept": list(PNG_KEPT), "gifKeptApplications": [a.decode() for a in GIF_KEPT_APPS],
            "webpKept": [c.decode() for c in WEBP_KEPT], "webpClearedFlags": VP8X_EXIF_AND_XMP,
            "bmffBlankedInMovie": [b.decode() for b in BLANKED], "bmffBlankedAtTop": [b.decode() for b in BLANKED_TOP],
            "bmffZeroedTimes": [b.decode() for b in TIMED], "bmffKeptHandlers": [b.decode() for b in KEPT_HANDLERS],
            "heifHandler": HEIF_HANDLER.decode(), "heifEmptiedItems": [b.decode() for b in HEIF_BLANKED_ITEMS],
            "emptyExifItemHex": EMPTY_EXIF_ITEM.hex(),
            "heifInputs": HEIF_INPUTS.decode(), "heifAuxiliary": HEIF_AUXILIARY.decode(),
            "heifKeptAuxiliaryTypes": [t.decode() for t in HEIF_ALPHA],
            "heifDescriptions": [d.decode() for d in HEIF_DESCRIPTIONS], "heifHiddenFlag": HEIF_HIDDEN,
            "heifDroppedReference": DROPPED_REFERENCE.decode(),
        },
        "kinds": kinds(),
        "orientation": orientation_cases(),
        "jpeg": jpeg_cases(),
        "png": png_cases(),
        "gif": gif_cases(),
        "webp": webp_cases(),
        "bmff": bmff_cases(),
        "clean": clean_cases(),
        "names": name_cases(),
        "heif": heif_cases(),
        "otherVideos": other_video_cases(),
    }


def report(data):
    kind = kind_of(data)
    try:
        made = strip(data)
        name = media_name(made)
        out = {"kind": kind, "bytes": len(data), "parts": parts(data), "orientation": orientation_of(data),
               "clean": made == data, "partsAfterCleaning": parts(made),
               "mediaName": f"{name[0]}_XXXXXXXX.{name[1]}" if name else None}
        if kind == "bmff" and holds(data) == "picture":
            layout, kept, metadata, dropped = heif_parts(data, picture_meta(data))
            out["pictureItems"] = {"primary": layout.primary, "kept": sorted(kept), "metadata": sorted(metadata),
                                   "dropped": sorted(dropped)}
        return out
    except Unreadable as error:
        return {"kind": kind, "bytes": len(data), "clean": False, "unreadable": str(error)}


def main(argv):
    if len(argv) >= 2 and argv[1] == "--clean":
        source, target = Path(argv[2]), Path(argv[3])
        target.write_bytes(strip(source.read_bytes()))
        return 0
    if len(argv) >= 2 and argv[1] == "--report":
        print(json.dumps(report(Path(argv[2]).read_bytes()), indent=1))
        return 0
    check = "--check" in argv[1:]
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else Path(__file__).with_name("media_metadata_vectors.json")
    text = json.dumps(vectors(), indent=1, ensure_ascii=True) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            print(f"{path} differs from what {Path(__file__).name} writes", file=sys.stderr)
            return 1
        print(f"{path.name}: the reference agrees with every case")
        return 0
    path.write_text(text, encoding="utf-8")
    print(f"wrote {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
