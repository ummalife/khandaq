"""Video messages, the round "circles" (task 26; docs/VIDEO-MESSAGES.md): the reference of what the clients share.

A video message is an MP4 file sent as any file is, to a person or into a group. What makes it a circle travels in
the 32-byte file id the sender chooses, as the album tag does (DESIGN-media-albums.md 2.2 and 2.4): every client keeps,
compares and sends that id back and never parses it, so a client without circles shows the file as the video it is.

    python3 -I tools/video-messages/video_messages.py --tag <64 hex>   reads one id
"""

import re
import sys

MAGIC = bytes.fromhex("4B5156")          # "KQV"
VERSION = 0x01
TAG_BYTES = 32
RANDOM_AT = 12

LIMITS = {
    # Recording.
    "min-ms": 1000,                      # a circle under a second is not sent
    "max-ms": 60000,                     # recording stops at a minute
    # The file.
    "side-px": 480,                      # written square, 480 by 480
    "fps": 30,
    "video-kbps": 1000,                  # H.264, the target the encoder is given
    "video-max-kbps": 1200,              # the peak it may reach
    "audio-kbps": 64,                    # AAC-LC, one channel
    "cap-bytes": 10485760,               # 10 MiB: larger is an ordinary video
    "retry-video-kbps": 600,             # an encode over the cap is made once more at this target
    # Reading a tag.
    "tag-side-min": 1,
    "tag-side-max": 2160,
}

# The kinds of a file by its name, as docs/PUSH_PREVIEWS.md and every client's file kind name them.
VOICE_SUFFIX = ".file.m4a"
VIDEO_EXTENSIONS = ("mp4", "mov", "m4v", "webm", "mkv", "3gp", "avi")
# AVIF (12.12.2026, docs/LARGE-FILES.md 11.1): a photo by its name; a client that cannot decode it draws it as a file.
PHOTO_EXTENSIONS = ("jpg", "jpeg", "png", "gif", "heic", "heif", "webp", "avif")
NAME = re.compile(r"circle_[0-9a-f]{8}\.mp4")
# KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"): the one rule of a voice note's name on
# every client. Android keeps a file whose name is taken already under the name, "_", the Base64 of a SHA-256 without
# its signs and the letters from the last dot of the name (HelperFiletransfer.get_incoming_filetransfer_local_filename),
# and forwards it under that name (before 0.2.102 under a copy's name that ends so too): a voice note so named is one.
# The letters are written out, ASCII alone, as every client matches them; anything at all may come before them.
ANDROID_TAKEN_VOICE = re.compile(r".+\.[Ff][Ii][Ll][Ee]\.[Mm]4[Aa]_[A-Za-z0-9]{30,43}\.[Mm]4[Aa]", re.DOTALL)


def write_tag(duration_ms, side, random20):
    """The 32-byte id of a circle: "KQV", version 1, the length in milliseconds (4 bytes, big-endian), the side in
    pixels (2 bytes, big-endian), flags 0, a byte 0, then 20 random bytes made anew for each circle."""
    if not LIMITS["min-ms"] <= duration_ms <= LIMITS["max-ms"]:
        raise ValueError("a circle is 1 s to 60 s long")
    if not LIMITS["tag-side-min"] <= side <= LIMITS["tag-side-max"]:
        raise ValueError("a circle's side is 1 to 2160 pixels")
    if len(random20) != TAG_BYTES - RANDOM_AT:
        raise ValueError("20 random bytes")
    return (MAGIC + bytes([VERSION]) + duration_ms.to_bytes(4, "big") + side.to_bytes(2, "big") + b"\x00\x00" +
            bytes(random20))


def read_tag(file_id):
    """What an id says: {"circle": True, "duration_ms", "side"} when its first four bytes are "KQV" 01, the length is
    1 s to 60 s and the side 1 to 2160; else {"circle": False}, an ordinary id. Bytes 10 and 11 are 0 when written
    and passed over when read; a later version of the tag is an ordinary id here."""
    if len(file_id) != TAG_BYTES or file_id[:4] != MAGIC + bytes([VERSION]):
        return {"circle": False}
    duration = int.from_bytes(file_id[4:8], "big")
    side = int.from_bytes(file_id[8:10], "big")
    if not LIMITS["min-ms"] <= duration <= LIMITS["max-ms"]:
        return {"circle": False}
    if not LIMITS["tag-side-min"] <= side <= LIMITS["tag-side-max"]:
        return {"circle": False}
    return {"circle": True, "duration_ms": duration, "side": side}


def is_voice_note_name(name):
    """Whether the name a file came with is a voice note's: it ends with .file.m4a, in any case, after at least one other
    character, or it is the name Android keeps a voice note under when its own is taken, and forwards it under
    (ANDROID_TAKEN_VOICE). Every voice note the clients sent was named one of these ways; nothing else is one."""
    plain = len(name) > len(VOICE_SUFFIX) and name.lower().endswith(VOICE_SUFFIX)
    return plain or ANDROID_TAKEN_VOICE.fullmatch(name) is not None


def kind_of_name(name):
    """The kind of a file by its name alone, as every client reads it: voice, video, photo or file."""
    if is_voice_note_name(name):
        return "voice"
    dot = name.rfind(".")
    if dot <= 0:
        return "file"
    extension = name[dot + 1:].lower()
    if extension in VIDEO_EXTENSIONS:
        return "video"
    return "photo" if extension in PHOTO_EXTENSIONS else "file"


def kind_of(name, size, file_id):
    """What a client shows for a file: a circle when its id reads as one, its name is a video's by kind_of_name with
    the extension "mp4" (any case) and its size is 1 byte to the cap; else what its name says. {"kind",
    "duration_ms" (a circle's, from its tag)}."""
    tag = read_tag(file_id)
    is_mp4 = kind_of_name(name) == "video" and name[name.rfind(".") + 1:].lower() == "mp4"
    if tag["circle"] and is_mp4 and 0 < size <= LIMITS["cap-bytes"]:
        return {"kind": "circle", "duration_ms": tag["duration_ms"]}
    return {"kind": kind_of_name(name), "duration_ms": None}


def file_name(random4):
    """The name a circle is sent under: "circle_" and 8 lower-case hex digits of 4 random bytes, ".mp4"; a client
    without circles shows this name on its video."""
    if len(random4) != 4:
        raise ValueError("4 random bytes")
    return f"circle_{bytes(random4).hex()}.mp4"


def after_recording(elapsed_ms, locked):
    """What happens when a recording ends (the finger lifted, Stop on a locked one, or the minute reached): under a
    second it is dropped; a held one is sent; a locked one goes to its preview."""
    if elapsed_ms < LIMITS["min-ms"]:
        return "drop"
    return "preview" if locked else "send"


def stops_at(elapsed_ms):
    """Whether a recording stops by itself: at the minute."""
    return elapsed_ms >= LIMITS["max-ms"]


def budget_bytes(duration_ms, video_kbps=None, audio_kbps=None):
    """The bytes of a circle at a bit rate (the target by default): (video + audio) kbit/s times the length, rounded
    up; a minute at the target is 7,980,000 bytes, at the peak 9,480,000, both under the cap."""
    video = LIMITS["video-kbps"] if video_kbps is None else video_kbps
    audio = LIMITS["audio-kbps"] if audio_kbps is None else audio_kbps
    return -(-(video + audio) * 1000 * duration_ms // 8000)


def length_text(duration_ms):
    """A length as it is shown and said: minutes and seconds, m:ss, the seconds rounded down but at least 0:01."""
    seconds = max(1, duration_ms // 1000)
    return f"{seconds // 60}:{seconds % 60:02d}"


# Section 5 (task 47): where the cover of a circle is taken, at most this far in.
COVER_AT_MS = 1000


def cover_ms(duration_ms, blank=False):
    """Section 5 (task 47): the time of a circle's cover, its picture wherever it stands still (the conversation, a
    reply's quote, the gallery, the poster of a BEGIN): a second in, or its middle when it is shorter than two seconds,
    as a camera that has only just started has its first frames dark. Its first frame (0) when the frame there is
    blank, as docs/LARGE-FILES.md section 11.1 tells a blank frame, or cannot be read (`blank`), and when its length
    is not known."""
    if blank or duration_ms is None or duration_ms <= 0:
        return 0
    return min(COVER_AT_MS, duration_ms // 2)


CORNERS = ("top_left", "top_right", "bottom_left", "bottom_right")


def turned(corners, turn):
    """The four corners of a picture (top left, top right, bottom left, bottom right, as its pixels are stored: left is
    column 0, whatever the language of the interface) once it is turned clockwise by `turn` degrees, 0, 90, 180 or 270."""
    if turn % 90:
        raise ValueError("a quarter turn")
    top_left, top_right, bottom_left, bottom_right = corners
    for _ in range((turn // 90) % 4):
        top_left, top_right, bottom_left, bottom_right = bottom_left, top_left, bottom_right, top_right
    return (top_left, top_right, bottom_left, bottom_right)


def mirrored(corners):
    """The corners of a picture mirrored left to right, as a mirror shows it."""
    top_left, top_right, bottom_left, bottom_right = corners
    return (top_right, top_left, bottom_right, bottom_left)


def upright(sensor, turn):
    """Section 2: the file's picture from the picture as the camera's sensor gives it (never turned, never mirrored) and
    the clockwise turn the platform gives for a picture level with the horizon as the phone is held: the sensor's
    picture turned by it, never mirrored, whichever camera it is."""
    return turned(sensor, turn)


def preview(sensor, turn, front):
    """Section 1: what the live circle shows: the file's picture, mirrored for the front camera, as a mirror is."""
    file = upright(sensor, turn)
    return mirrored(file) if front else file


def sent(sensor, turn, front, mirror):
    """Section 2, Mirror video messages (the phones, task 43): the file's picture with the setting on (`mirror`) or
    off. On, the front camera's file is the live circle's picture, mirrored after the turn; the back camera's is never
    mirrored. Off, it is upright()."""
    file = upright(sensor, turn)
    return mirrored(file) if front and mirror else file


def _main(argv):
    if len(argv) == 3 and argv[1] == "--tag":
        print(read_tag(bytes.fromhex(argv[2])))
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(_main(sys.argv))
