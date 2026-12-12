#!/usr/bin/env python3
"""Khandaq name contract v2: reference implementation and vector checker.

One rule for every client (docs/NAMES.md; vectors in name_vectors.json next to this file):

  validate_own_name(text, kind)   - the name a person types for themselves (profile name, name in a
                                    group; kind="username" for a single-word handle). Returns a
                                    verdict with a reason code and ru/en messages.
  sanitize_incoming_name(raw)     - a name that came from anybody else (Tox friend name, NGC peer
                                    name, history-sync packets, push previews, contact offers).
                                    Never fails; may return "" (then fallback_label()).
  sanitize_display_text(raw)      - group names and file names: not the rule of names, but no
                                    control, invisible or bidi characters either.

Standard library only (unicodedata, re, json). The tables between the GENERATED markers come from
the Unicode 15.1.0 UCD via gen_name_tables.py; unicodedata must be the same version (Python 3.13).

Usage:
  python3 -I name_vectors_check.py [--vectors PATH]     check every vector; exit 1 on any mismatch
  python3 -I name_vectors_check.py --show TEXT          print what each function gives for TEXT
  python3 -I name_vectors_check.py --emit-table PATH    write the per-code-point class table that
                                                        clients may embed instead of OS Unicode data
"""
import bisect
import json
import re
import sys
import unicodedata
from pathlib import Path

CONTRACT_VERSION = 2

# ---- limits -------------------------------------------------------------------------------------

MAX_CODE_POINTS = 64          # after NFC; what a person may type
MAX_UTF8_BYTES = 128          # TOX_MAX_NAME_LENGTH: tox_self_set_name / tox_group_self_set_name
MAX_MARKS_PER_LETTER = 4      # Arabic shadda+vowel, Hebrew dagesh+dot+vowel, Tibetan stacks fit
FALLBACK_KEY_HEX_CHARS = 6        # the last 6 hex, as every client's short key label already shows

# ---- character classes --------------------------------------------------------------------------

SPACE = "_"        # U+0020, the only space a name keeps
WHITESPACE = "W"   # any other White_Space: tab, line breaks, NBSP, ideographic space, ...
INVISIBLE = "I"    # Default_Ignorable_Code_Point, other Cf, Cc that is not White_Space
UNSUPPORTED = "U"  # Co, Cs, Cn (unassigned), U+FFFD
DIGIT = "D"        # \p{Nd} that is not styled: a decimal digit of any writing system
NUMBER = "N"       # \p{Nl}, \p{No}: superscripts, circled numbers, Roman numerals, fractions
PUNCTUATION = "P"  # \p{P}
SYMBOL = "S"       # \p{S}, \p{Me}
EMOJI = "E"        # Extended_Pictographic, Emoji_Modifier, Regional_Indicator (not L/M/N)
COMPAT = "C"       # letter/mark/digit with a styling compatibility decomposition: folded, never typed
LETTER = "L"       # \p{L}
MARK = "M"         # \p{Mn}, \p{Mc}

# Decomposition types whose letters and digits are styled copies of ordinary ones: full-width, math
# bold, circled, superscript, Arabic presentation forms, ... <compat> itself is NOT here: Thai SARA AM
# (U+0E33) and Lao AM are <compat> and are ordinary letters of those scripts.
FOLD_TAGS = frozenset({
    "font", "wide", "narrow", "circle", "square", "super", "sub", "small", "vertical",
    "fraction", "initial", "medial", "final", "isolated",
})
# ... plus the Latin, Armenian and Hebrew ligature/presentation block, where <compat> letters
# (U+FB01 "fi" and friends) are styling as well.
FOLD_COMPAT_BLOCK = (0xFB00, 0xFB4F)

NEUTRAL_SCRIPTS = frozenset({"Common", "Inherited"})
# Scripts that one word may combine (UTS #39 "highly restrictive", without Latin).
SCRIPT_COMBOS = (
    ("Japanese", frozenset({"Han", "Hiragana", "Katakana"})),
    ("Chinese", frozenset({"Han", "Bopomofo"})),
    ("Korean", frozenset({"Han", "Hangul"})),
)

# The only punctuation a name keeps (class P stays their class): between two letters, and always in
# the ASCII form, so that two names that look alike stay equal (docs/NAMES.md §5.5).
CONNECTORS = {
    0x002D: "-",       # HYPHEN-MINUS
    0x2010: "-",       # HYPHEN
    0x0027: "'",       # APOSTROPHE
    0x2019: "'",       # RIGHT SINGLE QUOTATION MARK, what phones type for an apostrophe
}

# Bidi formatting characters. Names never keep them; display text strips them too.
BIDI_CONTROLS = frozenset([0x061C, 0x200E, 0x200F, *range(0x202A, 0x202F), *range(0x2066, 0x206A)])
# Invisible characters display text keeps because emoji and some scripts need them.
DISPLAY_KEEP_INVISIBLE = frozenset([
    0x200C, 0x200D,                       # ZWNJ, ZWJ (emoji sequences, Persian, Indic)
    *range(0xFE00, 0xFE10),               # variation selectors (emoji presentation)
    *range(0xE0100, 0xE01F0),             # variation selectors supplement
    *range(0xE0020, 0xE0080),             # tag characters (subdivision flags)
    0x180B, 0x180C, 0x180D, 0x180F,       # Mongolian free variation selectors
])

FSI = "\u2068"
PDI = "\u2069"

MARKUP_RE = re.compile(
    r"[<>]"
    r"|&(?:[A-Za-z][A-Za-z0-9]*|#[0-9]+|#[xX][0-9A-Fa-f]+);"
    r"|(?i:javascript|vbscript)\s*:"
)

# ---- BEGIN GENERATED TABLES (gen_name_tables.py) ----
UNICODE_VERSION = '15.1.0'

SCRIPT_RANGES = (
    (0x0041, 0x00AA, 'Latin'),
    (0x00B5, 0x00B5, 'Common'),
    (0x00BA, 0x02B8, 'Latin'),
    (0x02B9, 0x02D1, 'Common'),
    (0x02E0, 0x02E4, 'Latin'),
    (0x02EC, 0x02EE, 'Common'),
    (0x0300, 0x036F, 'Inherited'),
    (0x0370, 0x0373, 'Greek'),
    (0x0374, 0x0374, 'Common'),
    (0x0376, 0x03E1, 'Greek'),
    (0x03E2, 0x03EF, 'Coptic'),
    (0x03F0, 0x03FF, 'Greek'),
    (0x0400, 0x0484, 'Cyrillic'),
    (0x0485, 0x0486, 'Inherited'),
    (0x0487, 0x052F, 'Cyrillic'),
    (0x0531, 0x0588, 'Armenian'),
    (0x0591, 0x05F2, 'Hebrew'),
    (0x0610, 0x063F, 'Arabic'),
    (0x0640, 0x0640, 'Common'),
    (0x0641, 0x064A, 'Arabic'),
    (0x064B, 0x0655, 'Inherited'),
    (0x0656, 0x066F, 'Arabic'),
    (0x0670, 0x0670, 'Inherited'),
    (0x0671, 0x06FF, 'Arabic'),
    (0x0710, 0x074F, 'Syriac'),
    (0x0750, 0x077F, 'Arabic'),
    (0x0780, 0x07B1, 'Thaana'),
    (0x07CA, 0x07FD, 'Nko'),
    (0x0800, 0x082D, 'Samaritan'),
    (0x0840, 0x085B, 'Mandaic'),
    (0x0860, 0x086A, 'Syriac'),
    (0x0870, 0x08FF, 'Arabic'),
    (0x0900, 0x0950, 'Devanagari'),
    (0x0951, 0x0954, 'Inherited'),
    (0x0955, 0x097F, 'Devanagari'),
    (0x0980, 0x09FE, 'Bengali'),
    (0x0A01, 0x0A75, 'Gurmukhi'),
    (0x0A81, 0x0AFF, 'Gujarati'),
    (0x0B01, 0x0B71, 'Oriya'),
    (0x0B82, 0x0BD7, 'Tamil'),
    (0x0C00, 0x0C63, 'Telugu'),
    (0x0C80, 0x0CF3, 'Kannada'),
    (0x0D00, 0x0D7F, 'Malayalam'),
    (0x0D81, 0x0DF3, 'Sinhala'),
    (0x0E01, 0x0E4E, 'Thai'),
    (0x0E81, 0x0EDF, 'Lao'),
    (0x0F00, 0x0FC6, 'Tibetan'),
    (0x1000, 0x109D, 'Myanmar'),
    (0x10A0, 0x10FF, 'Georgian'),
    (0x1100, 0x11FF, 'Hangul'),
    (0x1200, 0x138F, 'Ethiopic'),
    (0x13A0, 0x13FD, 'Cherokee'),
    (0x1401, 0x167F, 'Canadian_Aboriginal'),
    (0x1681, 0x169A, 'Ogham'),
    (0x16A0, 0x16F8, 'Runic'),
    (0x1700, 0x171F, 'Tagalog'),
    (0x1720, 0x1734, 'Hanunoo'),
    (0x1740, 0x1753, 'Buhid'),
    (0x1760, 0x1773, 'Tagbanwa'),
    (0x1780, 0x17DD, 'Khmer'),
    (0x180B, 0x18AA, 'Mongolian'),
    (0x18B0, 0x18F5, 'Canadian_Aboriginal'),
    (0x1900, 0x193B, 'Limbu'),
    (0x1950, 0x1974, 'Tai_Le'),
    (0x1980, 0x19C9, 'New_Tai_Lue'),
    (0x1A00, 0x1A1B, 'Buginese'),
    (0x1A20, 0x1AA7, 'Tai_Tham'),
    (0x1AB0, 0x1ACE, 'Inherited'),
    (0x1B00, 0x1B73, 'Balinese'),
    (0x1B80, 0x1BBF, 'Sundanese'),
    (0x1BC0, 0x1BF3, 'Batak'),
    (0x1C00, 0x1C4F, 'Lepcha'),
    (0x1C5A, 0x1C7D, 'Ol_Chiki'),
    (0x1C80, 0x1C88, 'Cyrillic'),
    (0x1C90, 0x1CBF, 'Georgian'),
    (0x1CD0, 0x1CE0, 'Inherited'),
    (0x1CE1, 0x1CE1, 'Common'),
    (0x1CE2, 0x1CE8, 'Inherited'),
    (0x1CE9, 0x1CEC, 'Common'),
    (0x1CED, 0x1CED, 'Inherited'),
    (0x1CEE, 0x1CF3, 'Common'),
    (0x1CF4, 0x1CF4, 'Inherited'),
    (0x1CF5, 0x1CF7, 'Common'),
    (0x1CF8, 0x1CF9, 'Inherited'),
    (0x1CFA, 0x1CFA, 'Common'),
    (0x1D00, 0x1D25, 'Latin'),
    (0x1D26, 0x1D2A, 'Greek'),
    (0x1D2B, 0x1D2B, 'Cyrillic'),
    (0x1D2C, 0x1D5C, 'Latin'),
    (0x1D5D, 0x1D61, 'Greek'),
    (0x1D62, 0x1D65, 'Latin'),
    (0x1D66, 0x1D6A, 'Greek'),
    (0x1D6B, 0x1D77, 'Latin'),
    (0x1D78, 0x1D78, 'Cyrillic'),
    (0x1D79, 0x1DBE, 'Latin'),
    (0x1DBF, 0x1DBF, 'Greek'),
    (0x1DC0, 0x1DFF, 'Inherited'),
    (0x1E00, 0x1EFF, 'Latin'),
    (0x1F00, 0x1FFC, 'Greek'),
    (0x2071, 0x209C, 'Latin'),
    (0x20D0, 0x20F0, 'Inherited'),
    (0x2102, 0x2124, 'Common'),
    (0x2126, 0x2126, 'Greek'),
    (0x2128, 0x2128, 'Common'),
    (0x212A, 0x212B, 'Latin'),
    (0x212C, 0x2131, 'Common'),
    (0x2132, 0x2132, 'Latin'),
    (0x2133, 0x2149, 'Common'),
    (0x214E, 0x2184, 'Latin'),
    (0x2C00, 0x2C5F, 'Glagolitic'),
    (0x2C60, 0x2C7F, 'Latin'),
    (0x2C80, 0x2CF3, 'Coptic'),
    (0x2D00, 0x2D2D, 'Georgian'),
    (0x2D30, 0x2D7F, 'Tifinagh'),
    (0x2D80, 0x2DDE, 'Ethiopic'),
    (0x2DE0, 0x2DFF, 'Cyrillic'),
    (0x2E2F, 0x2E2F, 'Common'),
    (0x3005, 0x3005, 'Han'),
    (0x3006, 0x3006, 'Common'),
    (0x302A, 0x302D, 'Inherited'),
    (0x302E, 0x302F, 'Hangul'),
    (0x3031, 0x3035, 'Common'),
    (0x303B, 0x303B, 'Han'),
    (0x303C, 0x303C, 'Common'),
    (0x3041, 0x3096, 'Hiragana'),
    (0x3099, 0x309A, 'Inherited'),
    (0x309D, 0x309F, 'Hiragana'),
    (0x30A1, 0x30FA, 'Katakana'),
    (0x30FC, 0x30FC, 'Common'),
    (0x30FD, 0x30FF, 'Katakana'),
    (0x3105, 0x312F, 'Bopomofo'),
    (0x3131, 0x318E, 'Hangul'),
    (0x31A0, 0x31BF, 'Bopomofo'),
    (0x31F0, 0x31FF, 'Katakana'),
    (0x3400, 0x9FFF, 'Han'),
    (0xA000, 0xA48C, 'Yi'),
    (0xA4D0, 0xA4FD, 'Lisu'),
    (0xA500, 0xA62B, 'Vai'),
    (0xA640, 0xA69F, 'Cyrillic'),
    (0xA6A0, 0xA6F1, 'Bamum'),
    (0xA717, 0xA71F, 'Common'),
    (0xA722, 0xA787, 'Latin'),
    (0xA788, 0xA788, 'Common'),
    (0xA78B, 0xA7FF, 'Latin'),
    (0xA800, 0xA82C, 'Syloti_Nagri'),
    (0xA840, 0xA873, 'Phags_Pa'),
    (0xA880, 0xA8C5, 'Saurashtra'),
    (0xA8E0, 0xA8FF, 'Devanagari'),
    (0xA90A, 0xA92D, 'Kayah_Li'),
    (0xA930, 0xA953, 'Rejang'),
    (0xA960, 0xA97C, 'Hangul'),
    (0xA980, 0xA9C0, 'Javanese'),
    (0xA9CF, 0xA9CF, 'Common'),
    (0xA9E0, 0xA9FE, 'Myanmar'),
    (0xAA00, 0xAA4D, 'Cham'),
    (0xAA60, 0xAA7F, 'Myanmar'),
    (0xAA80, 0xAADD, 'Tai_Viet'),
    (0xAAE0, 0xAAF6, 'Meetei_Mayek'),
    (0xAB01, 0xAB2E, 'Ethiopic'),
    (0xAB30, 0xAB64, 'Latin'),
    (0xAB65, 0xAB65, 'Greek'),
    (0xAB66, 0xAB69, 'Latin'),
    (0xAB70, 0xABBF, 'Cherokee'),
    (0xABC0, 0xABED, 'Meetei_Mayek'),
    (0xAC00, 0xD7FB, 'Hangul'),
    (0xF900, 0xFAD9, 'Han'),
    (0xFB00, 0xFB06, 'Latin'),
    (0xFB13, 0xFB17, 'Armenian'),
    (0xFB1D, 0xFB4F, 'Hebrew'),
    (0xFB50, 0xFDFB, 'Arabic'),
    (0xFE00, 0xFE2D, 'Inherited'),
    (0xFE2E, 0xFE2F, 'Cyrillic'),
    (0xFE70, 0xFEFC, 'Arabic'),
    (0xFF21, 0xFF5A, 'Latin'),
    (0xFF66, 0xFF6F, 'Katakana'),
    (0xFF70, 0xFF70, 'Common'),
    (0xFF71, 0xFF9D, 'Katakana'),
    (0xFF9E, 0xFF9F, 'Common'),
    (0xFFA0, 0xFFDC, 'Hangul'),
    (0x10000, 0x100FA, 'Linear_B'),
    (0x101FD, 0x101FD, 'Inherited'),
    (0x10280, 0x1029C, 'Lycian'),
    (0x102A0, 0x102D0, 'Carian'),
    (0x102E0, 0x102E0, 'Inherited'),
    (0x10300, 0x1032F, 'Old_Italic'),
    (0x10330, 0x10349, 'Gothic'),
    (0x10350, 0x1037A, 'Old_Permic'),
    (0x10380, 0x1039D, 'Ugaritic'),
    (0x103A0, 0x103CF, 'Old_Persian'),
    (0x10400, 0x1044F, 'Deseret'),
    (0x10450, 0x1047F, 'Shavian'),
    (0x10480, 0x1049D, 'Osmanya'),
    (0x104B0, 0x104FB, 'Osage'),
    (0x10500, 0x10527, 'Elbasan'),
    (0x10530, 0x10563, 'Caucasian_Albanian'),
    (0x10570, 0x105BC, 'Vithkuqi'),
    (0x10600, 0x10767, 'Linear_A'),
    (0x10780, 0x107BA, 'Latin'),
    (0x10800, 0x1083F, 'Cypriot'),
    (0x10840, 0x10855, 'Imperial_Aramaic'),
    (0x10860, 0x10876, 'Palmyrene'),
    (0x10880, 0x1089E, 'Nabataean'),
    (0x108E0, 0x108F5, 'Hatran'),
    (0x10900, 0x10915, 'Phoenician'),
    (0x10920, 0x10939, 'Lydian'),
    (0x10980, 0x1099F, 'Meroitic_Hieroglyphs'),
    (0x109A0, 0x109BF, 'Meroitic_Cursive'),
    (0x10A00, 0x10A3F, 'Kharoshthi'),
    (0x10A60, 0x10A7C, 'Old_South_Arabian'),
    (0x10A80, 0x10A9C, 'Old_North_Arabian'),
    (0x10AC0, 0x10AE6, 'Manichaean'),
    (0x10B00, 0x10B35, 'Avestan'),
    (0x10B40, 0x10B55, 'Inscriptional_Parthian'),
    (0x10B60, 0x10B72, 'Inscriptional_Pahlavi'),
    (0x10B80, 0x10B91, 'Psalter_Pahlavi'),
    (0x10C00, 0x10C48, 'Old_Turkic'),
    (0x10C80, 0x10CF2, 'Old_Hungarian'),
    (0x10D00, 0x10D27, 'Hanifi_Rohingya'),
    (0x10E80, 0x10EB1, 'Yezidi'),
    (0x10EFD, 0x10EFF, 'Arabic'),
    (0x10F00, 0x10F27, 'Old_Sogdian'),
    (0x10F30, 0x10F50, 'Sogdian'),
    (0x10F70, 0x10F85, 'Old_Uyghur'),
    (0x10FB0, 0x10FC4, 'Chorasmian'),
    (0x10FE0, 0x10FF6, 'Elymaic'),
    (0x11000, 0x1107F, 'Brahmi'),
    (0x11080, 0x110C2, 'Kaithi'),
    (0x110D0, 0x110E8, 'Sora_Sompeng'),
    (0x11100, 0x11147, 'Chakma'),
    (0x11150, 0x11176, 'Mahajani'),
    (0x11180, 0x111DC, 'Sharada'),
    (0x11200, 0x11241, 'Khojki'),
    (0x11280, 0x112A8, 'Multani'),
    (0x112B0, 0x112EA, 'Khudawadi'),
    (0x11300, 0x11339, 'Grantha'),
    (0x1133B, 0x1133B, 'Inherited'),
    (0x1133C, 0x11374, 'Grantha'),
    (0x11400, 0x11461, 'Newa'),
    (0x11480, 0x114C7, 'Tirhuta'),
    (0x11580, 0x115DD, 'Siddham'),
    (0x11600, 0x11644, 'Modi'),
    (0x11680, 0x116B8, 'Takri'),
    (0x11700, 0x11746, 'Ahom'),
    (0x11800, 0x1183A, 'Dogra'),
    (0x118A0, 0x118FF, 'Warang_Citi'),
    (0x11900, 0x11943, 'Dives_Akuru'),
    (0x119A0, 0x119E4, 'Nandinagari'),
    (0x11A00, 0x11A47, 'Zanabazar_Square'),
    (0x11A50, 0x11A9D, 'Soyombo'),
    (0x11AB0, 0x11ABF, 'Canadian_Aboriginal'),
    (0x11AC0, 0x11AF8, 'Pau_Cin_Hau'),
    (0x11C00, 0x11C40, 'Bhaiksuki'),
    (0x11C72, 0x11CB6, 'Marchen'),
    (0x11D00, 0x11D47, 'Masaram_Gondi'),
    (0x11D60, 0x11D98, 'Gunjala_Gondi'),
    (0x11EE0, 0x11EF6, 'Makasar'),
    (0x11F00, 0x11F42, 'Kawi'),
    (0x11FB0, 0x11FB0, 'Lisu'),
    (0x12000, 0x12543, 'Cuneiform'),
    (0x12F90, 0x12FF0, 'Cypro_Minoan'),
    (0x13000, 0x13455, 'Egyptian_Hieroglyphs'),
    (0x14400, 0x14646, 'Anatolian_Hieroglyphs'),
    (0x16800, 0x16A38, 'Bamum'),
    (0x16A40, 0x16A5E, 'Mro'),
    (0x16A70, 0x16ABE, 'Tangsa'),
    (0x16AD0, 0x16AF4, 'Bassa_Vah'),
    (0x16B00, 0x16B8F, 'Pahawh_Hmong'),
    (0x16E40, 0x16E7F, 'Medefaidrin'),
    (0x16F00, 0x16F9F, 'Miao'),
    (0x16FE0, 0x16FE0, 'Tangut'),
    (0x16FE1, 0x16FE1, 'Nushu'),
    (0x16FE3, 0x16FE3, 'Han'),
    (0x16FE4, 0x16FE4, 'Khitan_Small_Script'),
    (0x16FF0, 0x16FF1, 'Han'),
    (0x17000, 0x18AFF, 'Tangut'),
    (0x18B00, 0x18CD5, 'Khitan_Small_Script'),
    (0x18D00, 0x18D08, 'Tangut'),
    (0x1AFF0, 0x1B000, 'Katakana'),
    (0x1B001, 0x1B11F, 'Hiragana'),
    (0x1B120, 0x1B122, 'Katakana'),
    (0x1B132, 0x1B152, 'Hiragana'),
    (0x1B155, 0x1B167, 'Katakana'),
    (0x1B170, 0x1B2FB, 'Nushu'),
    (0x1BC00, 0x1BC9E, 'Duployan'),
    (0x1CF00, 0x1CF46, 'Inherited'),
    (0x1D165, 0x1D166, 'Common'),
    (0x1D167, 0x1D169, 'Inherited'),
    (0x1D16D, 0x1D172, 'Common'),
    (0x1D17B, 0x1D1AD, 'Inherited'),
    (0x1D242, 0x1D244, 'Greek'),
    (0x1D400, 0x1D7CB, 'Common'),
    (0x1DA00, 0x1DAAF, 'SignWriting'),
    (0x1DF00, 0x1DF2A, 'Latin'),
    (0x1E000, 0x1E02A, 'Glagolitic'),
    (0x1E030, 0x1E08F, 'Cyrillic'),
    (0x1E100, 0x1E14E, 'Nyiakeng_Puachue_Hmong'),
    (0x1E290, 0x1E2AE, 'Toto'),
    (0x1E2C0, 0x1E2EF, 'Wancho'),
    (0x1E4D0, 0x1E4EF, 'Nag_Mundari'),
    (0x1E7E0, 0x1E7FE, 'Ethiopic'),
    (0x1E800, 0x1E8D6, 'Mende_Kikakui'),
    (0x1E900, 0x1E94B, 'Adlam'),
    (0x1EE00, 0x1EEBB, 'Arabic'),
    (0x20000, 0x323AF, 'Han'),
    (0xE0100, 0xE01EF, 'Inherited'),
)

DIGIT_SYSTEMS = (
    (0x0030, 'Common'),
    (0x0660, 'Arabic'),
    (0x06F0, 'Arabic'),
    (0x07C0, 'Nko'),
    (0x0966, 'Devanagari'),
    (0x09E6, 'Bengali'),
    (0x0A66, 'Gurmukhi'),
    (0x0AE6, 'Gujarati'),
    (0x0B66, 'Oriya'),
    (0x0BE6, 'Tamil'),
    (0x0C66, 'Telugu'),
    (0x0CE6, 'Kannada'),
    (0x0D66, 'Malayalam'),
    (0x0DE6, 'Sinhala'),
    (0x0E50, 'Thai'),
    (0x0ED0, 'Lao'),
    (0x0F20, 'Tibetan'),
    (0x1040, 'Myanmar'),
    (0x1090, 'Myanmar'),
    (0x17E0, 'Khmer'),
    (0x1810, 'Mongolian'),
    (0x1946, 'Limbu'),
    (0x19D0, 'New_Tai_Lue'),
    (0x1A80, 'Tai_Tham'),
    (0x1A90, 'Tai_Tham'),
    (0x1B50, 'Balinese'),
    (0x1BB0, 'Sundanese'),
    (0x1C40, 'Lepcha'),
    (0x1C50, 'Ol_Chiki'),
    (0xA620, 'Vai'),
    (0xA8D0, 'Saurashtra'),
    (0xA900, 'Kayah_Li'),
    (0xA9D0, 'Javanese'),
    (0xA9F0, 'Myanmar'),
    (0xAA50, 'Cham'),
    (0xABF0, 'Meetei_Mayek'),
    (0x104A0, 'Osmanya'),
    (0x10D30, 'Hanifi_Rohingya'),
    (0x11066, 'Brahmi'),
    (0x110F0, 'Sora_Sompeng'),
    (0x11136, 'Chakma'),
    (0x111D0, 'Sharada'),
    (0x112F0, 'Khudawadi'),
    (0x11450, 'Newa'),
    (0x114D0, 'Tirhuta'),
    (0x11650, 'Modi'),
    (0x116C0, 'Takri'),
    (0x11730, 'Ahom'),
    (0x118E0, 'Warang_Citi'),
    (0x11950, 'Dives_Akuru'),
    (0x11C50, 'Bhaiksuki'),
    (0x11D50, 'Masaram_Gondi'),
    (0x11DA0, 'Gunjala_Gondi'),
    (0x11F50, 'Kawi'),
    (0x16A60, 'Mro'),
    (0x16AC0, 'Tangsa'),
    (0x16B50, 'Pahawh_Hmong'),
    (0x1E140, 'Nyiakeng_Puachue_Hmong'),
    (0x1E2F0, 'Wancho'),
    (0x1E4F0, 'Nag_Mundari'),
    (0x1E950, 'Adlam'),
)

DEFAULT_IGNORABLE_RANGES = (
    (0x00AD, 0x00AD),
    (0x034F, 0x034F),
    (0x061C, 0x061C),
    (0x115F, 0x1160),
    (0x17B4, 0x17B5),
    (0x180B, 0x180F),
    (0x200B, 0x200F),
    (0x202A, 0x202E),
    (0x2060, 0x206F),
    (0x3164, 0x3164),
    (0xFE00, 0xFE0F),
    (0xFEFF, 0xFEFF),
    (0xFFA0, 0xFFA0),
    (0xFFF0, 0xFFF8),
    (0x1BCA0, 0x1BCA3),
    (0x1D173, 0x1D17A),
    (0xE0000, 0xE0FFF),
)

WHITE_SPACE_RANGES = (
    (0x0009, 0x000D),
    (0x0020, 0x0020),
    (0x0085, 0x0085),
    (0x00A0, 0x00A0),
    (0x1680, 0x1680),
    (0x2000, 0x200A),
    (0x2028, 0x2029),
    (0x202F, 0x202F),
    (0x205F, 0x205F),
    (0x3000, 0x3000),
)

EMOJI_RANGES = (
    (0x00A9, 0x00A9),
    (0x00AE, 0x00AE),
    (0x203C, 0x203C),
    (0x2049, 0x2049),
    (0x2122, 0x2122),
    (0x2139, 0x2139),
    (0x2194, 0x2199),
    (0x21A9, 0x21AA),
    (0x231A, 0x231B),
    (0x2328, 0x2328),
    (0x2388, 0x2388),
    (0x23CF, 0x23CF),
    (0x23E9, 0x23F3),
    (0x23F8, 0x23FA),
    (0x24C2, 0x24C2),
    (0x25AA, 0x25AB),
    (0x25B6, 0x25B6),
    (0x25C0, 0x25C0),
    (0x25FB, 0x25FE),
    (0x2600, 0x2605),
    (0x2607, 0x2612),
    (0x2614, 0x2685),
    (0x2690, 0x2705),
    (0x2708, 0x2712),
    (0x2714, 0x2714),
    (0x2716, 0x2716),
    (0x271D, 0x271D),
    (0x2721, 0x2721),
    (0x2728, 0x2728),
    (0x2733, 0x2734),
    (0x2744, 0x2744),
    (0x2747, 0x2747),
    (0x274C, 0x274C),
    (0x274E, 0x274E),
    (0x2753, 0x2755),
    (0x2757, 0x2757),
    (0x2763, 0x2767),
    (0x2795, 0x2797),
    (0x27A1, 0x27A1),
    (0x27B0, 0x27B0),
    (0x27BF, 0x27BF),
    (0x2934, 0x2935),
    (0x2B05, 0x2B07),
    (0x2B1B, 0x2B1C),
    (0x2B50, 0x2B50),
    (0x2B55, 0x2B55),
    (0x3030, 0x3030),
    (0x303D, 0x303D),
    (0x3297, 0x3297),
    (0x3299, 0x3299),
    (0x1F000, 0x1F0FF),
    (0x1F10D, 0x1F10F),
    (0x1F12F, 0x1F12F),
    (0x1F16C, 0x1F171),
    (0x1F17E, 0x1F17F),
    (0x1F18E, 0x1F18E),
    (0x1F191, 0x1F19A),
    (0x1F1AD, 0x1F1FF),
    (0x1F201, 0x1F20F),
    (0x1F21A, 0x1F21A),
    (0x1F22F, 0x1F22F),
    (0x1F232, 0x1F23A),
    (0x1F23C, 0x1F23F),
    (0x1F249, 0x1F53D),
    (0x1F546, 0x1F64F),
    (0x1F680, 0x1F6FF),
    (0x1F774, 0x1F77F),
    (0x1F7D5, 0x1F7FF),
    (0x1F80C, 0x1F80F),
    (0x1F848, 0x1F84F),
    (0x1F85A, 0x1F85F),
    (0x1F888, 0x1F88F),
    (0x1F8AE, 0x1F8FF),
    (0x1F90C, 0x1F93A),
    (0x1F93C, 0x1F945),
    (0x1F947, 0x1FAFF),
    (0x1FC00, 0x1FFFD),
)

# ---- END GENERATED TABLES ----

_SCRIPT_STARTS = [r[0] for r in SCRIPT_RANGES]


def _in_ranges(cp: int, ranges) -> bool:
    i = bisect.bisect_right(ranges, (cp, 0x10FFFF)) - 1
    return i >= 0 and ranges[i][0] <= cp <= ranges[i][1]


_DIGIT_ZEROS = [r[0] for r in DIGIT_SYSTEMS]


def digit_system(cp: int):
    """The zero of the ten digits cp belongs to (what tells digit systems apart); None for the rest."""
    i = bisect.bisect_right(_DIGIT_ZEROS, cp) - 1
    if i >= 0 and cp <= DIGIT_SYSTEMS[i][0] + 9:
        return DIGIT_SYSTEMS[i][0]
    return None


def script_of(cp: int) -> str:
    """Unicode Script property of a letter, mark or digit (Scripts.txt); "Unknown" otherwise.
    Only the ASCII digits are Common: a digit of any other system belongs to that script."""
    i = bisect.bisect_right(_DIGIT_ZEROS, cp) - 1
    if i >= 0 and cp <= DIGIT_SYSTEMS[i][0] + 9:
        return DIGIT_SYSTEMS[i][1]
    i = bisect.bisect_right(_SCRIPT_STARTS, cp) - 1
    if i >= 0 and SCRIPT_RANGES[i][0] <= cp <= SCRIPT_RANGES[i][1]:
        return SCRIPT_RANGES[i][2]
    return "Unknown"


def _is_styled(cp: int) -> bool:
    decomposition = unicodedata.decomposition(chr(cp))
    if not decomposition.startswith("<"):
        return False
    tag = decomposition[1:decomposition.index(">")]
    return tag in FOLD_TAGS or (tag == "compat" and FOLD_COMPAT_BLOCK[0] <= cp <= FOLD_COMPAT_BLOCK[1])


def classify(cp: int) -> str:
    """The class of one code point. The order of the tests is part of the contract."""
    if cp == 0x20:
        return SPACE
    if _in_ranges(cp, DEFAULT_IGNORABLE_RANGES):
        return INVISIBLE
    if _in_ranges(cp, WHITE_SPACE_RANGES):
        return WHITESPACE
    category = unicodedata.category(chr(cp))
    if category == "Cn":
        return EMOJI if _in_ranges(cp, EMOJI_RANGES) else UNSUPPORTED
    if category in ("Co", "Cs") or cp == 0xFFFD:
        return UNSUPPORTED
    if category in ("Cc", "Cf"):
        return INVISIBLE
    if category[0] == "Z":
        return WHITESPACE
    if category[0] not in "LMN" and _in_ranges(cp, EMOJI_RANGES):
        return EMOJI
    if category in ("Nl", "No"):
        return NUMBER
    if category[0] == "P":
        return PUNCTUATION
    if category[0] == "S" or category == "Me":
        return SYMBOL
    if _is_styled(cp):
        return COMPAT
    if category[0] == "L":
        return LETTER
    if category == "Nd":
        return DIGIT
    return MARK  # Mn, Mc


def nfc(text: str) -> str:
    return unicodedata.normalize("NFC", text)


def utf8_len(text: str) -> int:
    return len(text.encode("utf-8", "surrogatepass"))


def _scripts_fit(scripts: set) -> bool:
    return len(scripts) <= 1 or any(scripts <= combo for _, combo in SCRIPT_COMBOS)


def _real_scripts(text: str) -> set:
    """The scripts of the letters, marks and digits of text, without Common and Inherited."""
    return {script_of(ord(ch)) for ch in text
            if classify(ord(ch)) in (LETTER, MARK, DIGIT)} - NEUTRAL_SCRIPTS


def _is_real_letter(ch: str) -> bool:
    return classify(ord(ch)) == LETTER and script_of(ord(ch)) not in NEUTRAL_SCRIPTS


def _clusters(word: str) -> list:
    """A word as [letter + its marks, ...]; a digit, a connector and a space are clusters too."""
    out = []
    for ch in word:
        if out and classify(ord(ch)) == MARK:
            out[-1] += ch
        else:
            out.append(ch)
    return out


# ---- messages -----------------------------------------------------------------------------------

MESSAGES = {
    "empty": {
        "ru": "Введите имя.",
        "en": "Enter a name.",
    },
    "too_long": {
        "ru": "Имя слишком длинное. Сократите его на {remove} зн.",
        "en": "The name is too long. Shorten it by {remove} character(s).",
    },
    "markup": {
        "ru": "HTML и код в имени запрещены. Оставьте только буквы и цифры.",
        "en": "HTML and code are not allowed in a name. Use letters and digits only.",
    },
    "digit": {
        "ru": "Этот числовой знак в имени запрещён: «{char}». Используйте обычные буквы и цифры.",
        "en": "This number sign is not allowed in a name: “{char}”. Use regular letters and digits.",
    },
    "punctuation": {
        "ru": "Дефис и апостроф можно ставить только между буквами, другие знаки препинания запрещены: «{char}».",
        "en": "A hyphen or an apostrophe can only stand between two letters; other punctuation is not allowed: “{char}”.",
    },
    "symbol": {
        "ru": "Символы в имени запрещены: «{char}». Оставьте только буквы и цифры.",
        "en": "Symbols are not allowed in a name: “{char}”. Use letters and digits only.",
    },
    "emoji": {
        "ru": "Эмодзи в имени запрещены. Уберите их.",
        "en": "Emoji are not allowed in a name. Remove them.",
    },
    "space": {
        "ru": "Между словами можно ставить только обычный пробел, без табуляции и переносов строки.",
        "en": "Separate words with a regular space only, not with tabs or line breaks.",
    },
    "double_space": {
        "ru": "Между словами можно ставить только один пробел.",
        "en": "Use a single space between words.",
    },
    "invisible": {
        "ru": "В имени есть невидимые символы. Удалите их или наберите имя заново.",
        "en": "The name contains invisible characters. Delete them or type the name again.",
    },
    "unsupported": {
        "ru": "В имени есть неподдерживаемый символ. Наберите имя заново.",
        "en": "The name contains an unsupported character. Type the name again.",
    },
    "mark_without_letter": {
        "ru": "Знак ударения или огласовки должен стоять после буквы.",
        "en": "An accent or vowel mark must follow a letter.",
    },
    "too_many_marks": {
        "ru": "Над одной буквой слишком много знаков: оставьте не больше {max} разных.",
        "en": "Too many marks on one letter: keep at most {max} different ones.",
    },
    "compat_char": {
        "ru": "Используйте обычные буквы и цифры вместо стилизованных: «{char}».",
        "en": "Use regular letters and digits instead of styled ones: “{char}”.",
    },
    "mixed_script": {
        "ru": "В слове «{word}» смешаны алфавиты. Наберите каждое слово одним алфавитом.",
        "en": "The word “{word}” mixes alphabets. Type each word in one alphabet.",
    },
    "no_letter": {
        "ru": "В имени должна быть хотя бы одна буква.",
        "en": "A name needs at least one letter.",
    },
    "mixed_digits": {
        "ru": "В имени смешаны цифры разных письменностей: «{char}». Наберите все цифры одинаково.",
        "en": "The name mixes digits of different writing systems: “{char}”. Type all digits the same way.",
    },
    "username_space": {
        "ru": "В имени пользователя не должно быть пробелов.",
        "en": "A username cannot contain spaces.",
    },
}


def message(code: str, params: dict, lang: str) -> str:
    """The text a client shows; every inserted value is bidi-isolated (FSI ... PDI)."""
    values = {k: (FSI + v + PDI if isinstance(v, str) else v) for k, v in params.items()}
    return MESSAGES[code][lang].format(**values)


def _verdict(code=None, normalized=None, **params) -> dict:
    if code is None:
        return {"valid": True, "code": None, "params": {}, "normalized": normalized}
    return {
        "valid": False,
        "code": code,
        "params": params,
        "message_ru": message(code, params, "ru"),
        "message_en": message(code, params, "en"),
    }


def _trim(text: str) -> str:
    start, end = 0, len(text)
    while start < end and classify(ord(text[start])) in (SPACE, WHITESPACE):
        start += 1
    while end > start and classify(ord(text[end - 1])) in (SPACE, WHITESPACE):
        end -= 1
    return text[start:end]


# ---- 1. own name ---------------------------------------------------------------------------------

def validate_own_name(text: str, kind: str = "display") -> dict:
    """Check a name the person typed for themselves. kind: "display" or "username".

    Steps, in this order (the first failure is the verdict):
      1. NFC; trim White_Space at both ends (silently);
      2. empty -> empty;
      3. markup pattern (<, >, &entity;, javascript:) -> markup;
      4. left to right, the first offending code point decides (see classify());
         U+0020: username -> username_space; two in a row -> double_space;
         a connector (CONNECTORS) not between two letters, any other punctuation -> punctuation;
         a mark not after a letter or mark -> mark_without_letter;
         a 5th mark, or the same mark twice in a row -> too_many_marks;
         then every connector takes its ASCII form;
      5. the whole name: no letter at all -> no_letter; digits of two systems -> mixed_digits;
      6. each word (split on U+0020): a part between connectors that has letters, but none of a
         real script -> symbol; scripts of its letters, marks and digits outside one allowed set
         -> mixed_script;
      7. more than MAX_CODE_POINTS code points or MAX_UTF8_BYTES bytes -> too_long.
    On success "normalized" is exactly what goes to tox_self_set_name / tox_group_self_set_name.
    """
    s = _trim(nfc(text))
    if not s:
        return _verdict("empty")
    if MARKUP_RE.search(s):
        return _verdict("markup")

    prev = None
    marks = 0
    last_mark = None
    for i, ch in enumerate(s):
        cls = classify(ord(ch))
        if cls == SPACE:
            if kind == "username":
                return _verdict("username_space")
            if prev == SPACE:
                return _verdict("double_space")
            prev = SPACE
        elif cls == WHITESPACE:
            return _verdict("space")
        elif cls == INVISIBLE:
            return _verdict("invisible", codepoint=f"U+{ord(ch):04X}")
        elif cls == UNSUPPORTED:
            return _verdict("unsupported", codepoint=f"U+{ord(ch):04X}")
        elif cls == NUMBER:
            return _verdict("digit", char=ch)
        elif cls == EMOJI:
            return _verdict("emoji")
        elif cls == PUNCTUATION:
            if not (ord(ch) in CONNECTORS and prev in (LETTER, MARK)
                    and i + 1 < len(s) and classify(ord(s[i + 1])) == LETTER):
                return _verdict("punctuation", char=ch)
            prev = PUNCTUATION
        elif cls == SYMBOL:
            return _verdict("symbol", char=ch)
        elif cls == COMPAT:
            return _verdict("compat_char", char=ch)
        elif cls == LETTER:
            prev, marks, last_mark = LETTER, 0, None
        elif cls == DIGIT:
            prev = DIGIT
        else:  # MARK
            if prev not in (LETTER, MARK):
                return _verdict("mark_without_letter", codepoint=f"U+{ord(ch):04X}")
            if marks >= MAX_MARKS_PER_LETTER or ch == last_mark:
                return _verdict("too_many_marks", max=MAX_MARKS_PER_LETTER)
            prev, marks, last_mark = MARK, marks + 1, ch

    s = "".join(CONNECTORS.get(ord(ch), ch) for ch in s)

    if not any(classify(ord(ch)) == LETTER for ch in s):
        return _verdict("no_letter")
    digits = [ch for ch in s if classify(ord(ch)) == DIGIT]
    for ch in digits:
        if digit_system(ord(ch)) != digit_system(ord(digits[0])):
            return _verdict("mixed_digits", char=ch)
    for word in s.split(" "):
        for part in re.split("[-']", word):
            letters = [ch for ch in part if classify(ord(ch)) == LETTER]
            if letters and not any(_is_real_letter(ch) for ch in letters):
                return _verdict("symbol", char=letters[0])
        if not _scripts_fit(_real_scripts(word)):
            return _verdict("mixed_script", word=word)

    remove = _over_limit(s)
    if remove:
        return _verdict("too_long", remove=remove)
    return _verdict(normalized=s)


def _over_limit(s: str) -> int:
    """How many code points must go from the end so that s fits both limits (0 when it fits)."""
    cps, size, remove = len(s), utf8_len(s), 0
    while cps > MAX_CODE_POINTS or size > MAX_UTF8_BYTES:
        size -= utf8_len(s[cps - 1])
        cps -= 1
        remove += 1
    return remove


# ---- 2. a name from somebody else --------------------------------------------------------------

def decode_wire(raw: bytes) -> str:
    """Tox name bytes -> text. Invalid or cut UTF-8 becomes U+FFFD, which the cleaning drops."""
    return raw.decode("utf-8", "replace")


def _fold(s: str) -> str:
    if not any(classify(ord(ch)) == COMPAT for ch in s):
        return s
    return nfc("".join(unicodedata.normalize("NFKC", ch) if classify(ord(ch)) == COMPAT else ch
                       for ch in s))


def _filter_part(part: str) -> str:
    """Keep the letters of the part's dominant script (set); drop the others with their marks, and
    the digits of other scripts. A part without a letter of a real script keeps only its digits."""
    clusters = _clusters(part)
    real = [script_of(ord(c[0])) for c in clusters if _is_real_letter(c[0])]
    if not real:                                   # digits, or nothing but Common letters (ー, ʼ, ـ)
        return "".join(c[0] for c in clusters if classify(ord(c[0])) == DIGIT)
    if _scripts_fit(_real_scripts(part)):
        return part                                # letters, marks AND digits fit, as validate_own_name checks
    candidates = []
    for sc in dict.fromkeys(real):                 # single scripts, in order of appearance
        candidates.append(frozenset({sc}))
    for _, combo in SCRIPT_COMBOS:
        if combo & set(real):
            candidates.append(combo)

    def score(group):
        return (sum(1 for sc in real if sc in group), real[0] in group)

    best = max(candidates, key=score)              # max() keeps the first of equal scores
    kept = []
    for cluster in clusters:
        if script_of(ord(cluster[0])) in NEUTRAL_SCRIPTS | best:
            kept.append(cluster[0] + "".join(m for m in cluster[1:]
                                             if script_of(ord(m)) in NEUTRAL_SCRIPTS | best))
    return "".join(kept)


def _mark_rules(part: str) -> str:
    """Marks only after a letter, at most MAX_MARKS_PER_LETTER, never the same twice in a row."""
    out = []
    after_letter = False
    marks = 0
    last_mark = None
    for ch in part:
        if classify(ord(ch)) == MARK:
            if after_letter and marks < MAX_MARKS_PER_LETTER and ch != last_mark:
                out.append(ch)
                marks, last_mark = marks + 1, ch
        else:
            out.append(ch)
            after_letter, marks, last_mark = classify(ord(ch)) == LETTER, 0, None
    return "".join(out)


def _settle(part: str) -> str:
    """NFC may reorder or compose marks the filter left: NFC and the mark rule until neither
    changes the part."""
    while True:
        settled = _mark_rules(nfc(part))
        if settled == part:
            return part
        part = settled


def _parts(s: str) -> list:
    """[(what stands before the part, part), ...]: a part is a run of letters, marks and digits; what
    stands before it is the one connector between it and the part before, or " " for anything else."""
    out = []
    joiner, part = " ", []
    for ch in s:
        cls = classify(ord(ch))
        if cls in (INVISIBLE, UNSUPPORTED, COMPAT):
            continue
        if cls in (LETTER, MARK, DIGIT):
            part.append(ch)
        else:  # SPACE, WHITESPACE, NUMBER, PUNCTUATION, SYMBOL, EMOJI
            out.append((joiner, "".join(part)))
            joiner, part = CONNECTORS.get(ord(ch), " "), []
    out.append((joiner, "".join(part)))
    return out                                     # two separators in a row: an empty part between them


def _keep_one_digit_system(parts: list) -> list:
    """Drop the digits of every system but the one most digits of the name belong to; of equals, the
    one that comes first."""
    count = {}
    for _, part in parts:
        for ch in part:
            if classify(ord(ch)) == DIGIT:
                system = digit_system(ord(ch))
                count[system] = count.get(system, 0) + 1
    if len(count) < 2:
        return parts
    best = max(count, key=count.get)               # max() keeps the first of equal counts
    return [(joiner, _settle("".join(ch for ch in part if classify(ord(ch)) != DIGIT
                                     or digit_system(ord(ch)) == best)))
            for joiner, part in parts]


def _clean(s: str) -> str:
    """Steps 3-5 of sanitize_incoming_name()."""
    parts = [(joiner, _settle(_filter_part(_mark_rules(part)))) for joiner, part in _parts(s)]
    parts = _keep_one_digit_system(parts)
    out = ""
    before = ""                                    # the part right before this one
    scripts = set()                                # of the word so far
    for joiner, part in parts:
        if part:
            together = scripts | _real_scripts(part)
            if joiner != " " and before and classify(ord(before[-1])) in (LETTER, MARK) \
                    and classify(ord(part[0])) == LETTER and _scripts_fit(together):
                out += joiner + part
                scripts = together
            else:
                out += (" " if out else "") + part
                scripts = _real_scripts(part)
        before = part
    return out if any(classify(ord(ch)) == LETTER for ch in out) else ""


def _cut(s: str) -> str:
    """Cut before a letter (with its marks), a digit, a connector or a space so both limits hold."""
    cps, size, end = 0, 0, 0
    for cluster in _clusters(s):
        cps += len(cluster)
        size += utf8_len(cluster)
        if cps > MAX_CODE_POINTS or size > MAX_UTF8_BYTES:
            break
        end = cps
    return s[:end]


def sanitize_incoming_name(raw) -> str:
    """What a client shows for a name it did not type itself. Never raises; "" -> fallback_label().

      1. bytes -> UTF-8 with U+FFFD for anything invalid (a cut at 25 bytes included);
      2. NFC; styled letters and digits (classify() == COMPAT) -> NFKC of that one; NFC again;
      3. parts: runs of letters, marks and digits. Spaces, other White_Space, other numbers,
         punctuation (connectors included), symbols and emoji end a part; invisible, control,
         unassigned, private use, surrogates and U+FFFD are removed without ending it;
      4. per part: marks only after a letter, at most 4, never the same twice in a row; letters and
         digits of scripts outside the part's dominant script (set) go with their marks; a part
         without a letter of a real script keeps only its digits; then NFC and the mark rule again
         until neither changes the part. Then, over the whole name, the digits of every system but
         the dominant one go;
      5. parts joined: by the connector, in its ASCII form, when exactly one connector stood between
         them, it is between two letters and the word stays in one allowed script set; else by a
         single space. Nothing but digits left -> "";
      6. cut to MAX_CODE_POINTS / MAX_UTF8_BYTES (never between a letter and its marks), then 3-5
         again on what the cut left.
    The result always passes validate_own_name() unless it is empty, and cleaning it again gives
    the same string.
    """
    s = decode_wire(raw) if isinstance(raw, (bytes, bytearray)) else str(raw)
    s = _clean(_fold(nfc(s)))
    while _cut(s) != s:
        s = _clean(_cut(s))
    return s


FALLBACK_LABELS = {
    "member": {"ru": "Участник", "en": "Member"},
    "contact": {"ru": "Контакт", "en": "Contact"},
}


def fallback_label(public_key_hex: str, role: str, lang: str) -> str:
    """Shown, never stored or sent, when sanitize_incoming_name() gives "".

    The key part is the last 6 hex digits, upper case: the short label desktop (friend.cpp
    shortPublicKeyLabel), Android (HelperFriend.peer_pubkey_short_id) and iOS
    (OCTShortPublicKeyLabel) already show. "#" cannot occur in a valid name, so nobody can name
    themselves to look like somebody else's fallback (a bare "ABCDEF" could).
    """
    return f"{FALLBACK_LABELS[role][lang]} #{public_key_hex[-FALLBACK_KEY_HEX_CHARS:].upper()}"


def display_name(raw, public_key_hex: str, role: str, lang: str) -> str:
    cleaned = sanitize_incoming_name(raw)
    return cleaned if cleaned else fallback_label(public_key_hex, role, lang)


def mention_handle(clean_name: str, public_key_hex: str) -> str:
    """@handle of DESIGN-group-contacts-private-mentions.md §3, from a CLEANED name.

    A cleaned name has only letters, marks, digits, single spaces and connectors between letters, so
    the §3 rules reduce to this: a space and a connector become "_", as contract v1 made them.
    (The "_" + 4 hex suffix for a handle two members share stays as §3 says.)
    """
    return re.sub("[ '-]", "_", clean_name) if clean_name else "u" + public_key_hex[:8].upper()


# §5.5: letters that look like a digit, whatever their script, after case folding. Letter to digit, never letter
# to letter: "Oleg" in Latin and in Cyrillic letters stay two names.
LOOK_ALIKES = {cp: digit for digit, letters in {
    "0": (0x006F, 0x043E),                          # o, Cyrillic o
    "1": (0x0069, 0x006C, 0x0456, 0x04CF,           # i, l, Cyrillic Byelorussian-Ukrainian i, palochka
          0x0627, 0x0623, 0x0625, 0x0622, 0x0671),  # alef: bare, hamza above, hamza below, madda, wasla
    "3": (0x0437,),                                 # Cyrillic ze
    "5": (0x0647,),                                 # Arabic heh
    "6": (0x0431,),                                 # Cyrillic be
}.items() for cp in letters}
# The Arabic and the Persian digits, which are drawn alike, as the ASCII digit of their value.
LOOK_ALIKES.update({zero + value: str(value) for zero in (0x0660, 0x06F0) for value in range(10)})


def fold_case(cp: int) -> int:
    """Simple case folding of one code point (CaseFolding.txt, status C or S), no locale.

    U+0130 and U+0131 are their own forms (they only have a full and a Turkic folding), U+1E9E is U+00DF, and
    U+00DF is not "ss".
    """
    full = chr(cp).casefold()
    if len(full) == 1:
        return ord(full)
    lower = chr(cp).lower()
    return ord(lower) if len(lower) == 1 and lower.casefold() == full else cp


def shared_name_key(clean_name: str) -> str:
    """What two shown names are compared by (§5.5): equal keys mean each is shown with the end of its key.

    Only compared, never shown, stored or sent.
    """
    s = nfc("".join(chr(fold_case(ord(ch))) for ch in clean_name))
    return "".join(" " if ord(ch) in CONNECTORS else LOOK_ALIKES.get(ord(ch), ch) for ch in s)


HANDLE_RE_TEXT = r"^[\p{L}\p{M}\p{Nd}_]{1,64}$"   # for clients with \p{}; Python checks below


def incoming_handle(handle: str):
    """A handle from a received [KQ|m|<key>:<handle>] block, NFC, or None.

    None: the entry is ignored and the @text stays plain text. A handle that passes is drawn as a
    mention only when it equals the handle this client itself derives for that key's member.
    """
    h = nfc(handle)
    if not 1 <= len(h) <= MAX_CODE_POINTS:
        return None
    if all(ch == "_" or classify(ord(ch)) in (LETTER, MARK, DIGIT) for ch in h):
        return h
    return None


# ---- 3. group names, file names ---------------------------------------------------------------

def sanitize_display_text(raw) -> str:
    """Text that keeps its own rules (group name, file name) but may only be shown as plain text:
    no bidi controls, no control or invisible characters (emoji joiners stay), one line.
    """
    s = nfc(decode_wire(raw) if isinstance(raw, (bytes, bytearray)) else str(raw))
    out = []
    for ch in s:
        cp = ord(ch)
        if cp in BIDI_CONTROLS:
            continue
        cls = classify(cp)
        if cls in (SPACE, WHITESPACE):
            if out and out[-1] != " ":
                out.append(" ")
        elif cp in DISPLAY_KEEP_INVISIBLE:
            out.append(ch)
        elif cls in (INVISIBLE, UNSUPPORTED):
            continue
        else:
            out.append(ch)
    return "".join(out).strip(" ")


def shown_file_name(raw) -> str:
    """A file's name as its entry shows it and a screen reader says it (§8): the display-safe name, or "" when the
    file has none, and the client's "File" word stands in its place before the size. None is an empty name, or one with
    nothing before its last dot but dots and spaces (".pdf", ".", "..."), which would show its type alone or nothing;
    ".tar.gz" and "a." are names.
    """
    name = sanitize_display_text(raw)
    dot = name.rfind(".")
    stem = name if dot < 0 else name[:dot]
    return name if stem.strip(" .") else ""


def isolate(text: str) -> str:
    """Bidi isolation for a name or file name put into a sentence."""
    return FSI + text + PDI


# ---- the table clients may embed ---------------------------------------------------------------

def emit_table(path: Path) -> None:
    """Ranges of equal (class, script) over all code points; script only for L, M, C, D. A range of
    class D is exactly one digit system, zero first, so its start tells the systems apart."""
    ranges = []
    for cp in range(0x110000):
        cls = classify(cp)
        sc = script_of(cp) if cls in (LETTER, MARK, COMPAT, DIGIT) else ""
        if ranges and ranges[-1][2] == cls and ranges[-1][3] == sc and ranges[-1][1] == cp - 1 \
                and (cls != DIGIT or digit_system(cp) == ranges[-1][0]):
            ranges[-1][1] = cp
        else:
            ranges.append([cp, cp, cls, sc])
    for first, last, cls, _ in ranges:
        if cls == DIGIT and (digit_system(first) != first or last != first + 9):
            raise SystemExit(f"digits at U+{first:04X} are not one system of ten")
    doc = {
        "contract_version": CONTRACT_VERSION,
        "unicode_version": UNICODE_VERSION,
        "classes": {
            SPACE: "U+0020", WHITESPACE: "other White_Space", INVISIBLE: "invisible/control",
            UNSUPPORTED: "unassigned/private/surrogate/U+FFFD", DIGIT: "decimal digit (one range = one system)",
            NUMBER: "other number", PUNCTUATION: "punctuation",
            SYMBOL: "symbol", EMOJI: "emoji", COMPAT: "styled letter or digit (fold with NFKC)",
            LETTER: "letter", MARK: "combining mark",
        },
        "ranges": ranges,
    }
    path.write_text(json.dumps(doc, ensure_ascii=True, separators=(",", ":")), encoding="utf-8")
    print(f"{len(ranges)} ranges -> {path} ({path.stat().st_size} bytes)")


# ---- vector checking ---------------------------------------------------------------------------

def _case_input(case: dict):
    if "input_hex" in case:
        return bytes.fromhex(case["input_hex"])
    if "input_utf16" in case:
        units = b"".join(u.to_bytes(2, "little") for u in case["input_utf16"])
        return units.decode("utf-16-le", "surrogatepass")
    return case["input"]


def check(vectors_path: Path) -> int:
    if unicodedata.unidata_version != UNICODE_VERSION:
        print(f"unicodedata {unicodedata.unidata_version} != tables {UNICODE_VERSION}")
        return 1
    doc = json.loads(vectors_path.read_text(encoding="utf-8"))
    failures = []
    key = doc["fallback_public_key"]
    for case in doc["cases"]:
        cid = case["id"]
        raw = _case_input(case)
        if "own" in case:
            got = validate_own_name(raw, "display")
            want = case["own"]
            for field in want:
                if got.get(field) != want[field]:
                    failures.append(f"{cid}: own.{field} = {got.get(field)!r}, want {want[field]!r}")
        if "username" in case:
            got = validate_own_name(raw, "username")
            for field, value in case["username"].items():
                if got.get(field) != value:
                    failures.append(f"{cid}: username.{field} = {got.get(field)!r}, want {value!r}")
        inc = case["incoming"]
        cleaned = sanitize_incoming_name(raw)
        if cleaned != inc["name"]:
            failures.append(f"{cid}: incoming = {cleaned!r}, want {inc['name']!r}")
        if inc.get("fallback") != (cleaned == ""):
            failures.append(f"{cid}: incoming.fallback wrong")
        if "display_en" in inc and display_name(raw, key, "member", "en") != inc["display_en"]:
            failures.append(f"{cid}: display_en = {display_name(raw, key, 'member', 'en')!r}")
        if "display_ru" in inc and display_name(raw, key, "member", "ru") != inc["display_ru"]:
            failures.append(f"{cid}: display_ru = {display_name(raw, key, 'member', 'ru')!r}")
        if "handle" in inc and mention_handle(cleaned, key) != inc["handle"]:
            failures.append(f"{cid}: handle = {mention_handle(cleaned, key)!r}, want {inc['handle']!r}")
        # Properties every client relies on.
        if sanitize_incoming_name(cleaned) != cleaned:
            failures.append(f"{cid}: sanitize_incoming_name is not idempotent")
        if cleaned and not validate_own_name(cleaned)["valid"]:
            failures.append(f"{cid}: cleaned name {cleaned!r} fails validate_own_name "
                            f"({validate_own_name(cleaned)['code']})")
        own = validate_own_name(raw) if isinstance(raw, str) else None
        if own and own["valid"] and cleaned != own["normalized"]:
            failures.append(f"{cid}: a valid name changes when received: {cleaned!r}")
    for case in doc.get("display_text_cases", []):
        got = sanitize_display_text(_case_input(case))
        if got != case["display"]:
            failures.append(f"{case['id']}: display text = {got!r}, want {case['display']!r}")
    for case in doc.get("file_name_cases", []):
        got = shown_file_name(_case_input(case))
        if got != case["shows"]:
            failures.append(f"{case['id']}: shown file name = {got!r}, want {case['shows']!r}")
    for case in doc.get("handle_cases", []):
        got = incoming_handle(case["handle"])
        if got != case["result"]:
            failures.append(f"{case['id']}: incoming_handle = {got!r}, want {case['result']!r}")
    for case in doc.get("shared_name_cases", []):
        one, other = case["names"]
        if (shared_name_key(one) == shared_name_key(other)) != case["same"]:
            failures.append(f"{case['id']}: {one!r} and {other!r}: keys {shared_name_key(one)!r} and "
                            f"{shared_name_key(other)!r}, want {'one key' if case['same'] else 'two keys'}")
        for name in case["names"]:
            if sanitize_incoming_name(name) != name:
                failures.append(f"{case['id']}: {name!r} is not a cleaned name")
    total = sum(len(doc.get(kind, ())) for kind in
                ("cases", "display_text_cases", "file_name_cases", "handle_cases", "shared_name_cases"))
    for line in failures:
        print("FAIL", line)
    print(f"{total} vectors, {len(failures)} failures (Unicode {UNICODE_VERSION}, contract v{CONTRACT_VERSION})")
    return 1 if failures else 0


def show(text: str) -> None:
    print(json.dumps({
        "input": text,
        "own": validate_own_name(text),
        "username": validate_own_name(text, "username"),
        "incoming": sanitize_incoming_name(text),
        "display_text": sanitize_display_text(text),
        "file_name": shown_file_name(text),
    }, ensure_ascii=False, indent=2))


def main(argv) -> int:
    here = Path(__file__).resolve().parent
    if len(argv) >= 2 and argv[0] == "--show":
        show(argv[1])
        return 0
    if len(argv) >= 2 and argv[0] == "--emit-table":
        emit_table(Path(argv[1]))
        return 0
    vectors = Path(argv[1]) if len(argv) >= 2 and argv[0] == "--vectors" else here / "name_vectors.json"
    return check(vectors)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
