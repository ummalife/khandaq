#!/usr/bin/env python3
"""The shared test vectors of the emoji rules (docs/DESIGN-emoji.md): the class of every emoji a client ships or a
system keyboard can type, the units of a text, the text as drawn with Hide emoji of living beings off and on, the line
"Emoji hidden", the text as typed, what a picker may offer and the quick reactions. The answers come from
emoji_reference.py; the cases below also carry the answer written here by hand, and the file is written only when the
two agree. It also refuses rules that name a code point no emoji has, a flag no system draws, or an RGI emoji that is
not one unit; the hand-written classes keep the hands, hearts, plants and the symbols of Islam among the shown.

    python3 -I build_emoji_vectors.py [--check] [FILE]     FILE: emoji_vectors.json next to this script

The emoji classified (section "classes"): every RGI emoji of sources/rgi_emoji.txt (snapshot_rgi.py), every emoji and
skin-tone variant of the Android picker (sources/android_emoji_google_0.9.0.txt) and every emoji of the desktop's
smiley packs (khandaq-desktop/smileys/*/emoticons.xml).
"""
import hashlib
import json
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
sys.path.insert(0, str(HERE))
import emoji_reference as ref  # noqa: E402

OUT = HERE / "emoji_vectors.json"

# Code points the rules may name although no RGI emoji holds them: U+263B is a face of the text fonts.
NOT_EMOJI_ALLOWED = {0x263B}

# ---- the units of a text: (text, the units by hand) --------------------------------------------------------------

UNITS = [
    ("Salam \U0001F602!", ["\U0001F602"]),
    ("\U0001F44D\U0001F3FD\U0001F44D", ["\U0001F44D\U0001F3FD", "\U0001F44D"]),
    ("\U0001F3F3\uFE0F\u200D\U0001F308", ["\U0001F3F3\uFE0F\u200D\U0001F308"]),
    ("\U0001F1E6\U0001F1F1\U0001F1F9\U0001F1F7\U0001F1FA", ["\U0001F1E6\U0001F1F1", "\U0001F1F9\U0001F1F7", "\U0001F1FA"]),
    ("#\uFE0F\u20E31\u20E3 5", ["#\uFE0F\u20E3", "1\u20E3"]),
    ("\U0001F468\u200D\U0001F469\u200D\U0001F467\u200D\U0001F466x",
     ["\U0001F468\u200D\U0001F469\u200D\U0001F467\u200D\U0001F466"]),
    ("\U0001F468\u200D", ["\U0001F468"]),
    ("\u200D\U0001F468", ["\U0001F468"]),
    ("\U0001F468\u200Da", ["\U0001F468"]),
    ("\U0001F3F4\U000E0067\U000E0062\U000E0077\U000E006C\U000E0073\U000E007F\U0001F3F4\u200D\u2620\uFE0F",
     ["\U0001F3F4\U000E0067\U000E0062\U000E0077\U000E006C\U000E0073\U000E007F", "\U0001F3F4\u200D\u2620\uFE0F"]),
    ("\u263A\uFE0E \u271D", ["\u263A\uFE0E", "\u271D"]),
    ("\u00A9\uFE0F\u00AE", ["\u00A9\uFE0F", "\u00AE"]),
    ("\U0001F3FB", ["\U0001F3FB"]),
    ("a\U0001F3FD\U0001F44D", ["\U0001F3FD", "\U0001F44D"]),
    ("\U0001F9D1\U0001F3FB\u200D\u2764\uFE0F\u200D\U0001F48B\u200D\U0001F9D1\U0001F3FC",
     ["\U0001F9D1\U0001F3FB\u200D\u2764\uFE0F\u200D\U0001F48B\u200D\U0001F9D1\U0001F3FC"]),
    ("abc 123 #", []),
    ("\u0627\u0644\u0633\u0644\u0627\u0645 \u0639\u0644\u064A\u0643\u0645 \U0001F932\U0001F54C",
     ["\U0001F932", "\U0001F54C"]),
    ("\U0001FAC3\U0001F3FD", ["\U0001FAC3\U0001F3FD"]),
    ("\U0001F62E\u200D\U0001F4A8\u2764\uFE0F\u200D\U0001F525", ["\U0001F62E\u200D\U0001F4A8", "\u2764\uFE0F\u200D\U0001F525"]),
    ("\U0001F43B\u200D\u2744\uFE0F", ["\U0001F43B\u200D\u2744\uFE0F"]),
]

# ---- the text as drawn: (text, drawn with the setting off, drawn with it on) by hand -------------------------------

DRAWN = [
    ("Salam \U0001F602\U0001F44D", "Salam \U0001F602\U0001F44D", "Salam \U0001F44D"),
    ("\U0001F3F3\uFE0F\u200D\U0001F308", "", ""),
    ("\U0001F3F3\u200D\U0001F308 Pride", "Pride", "Pride"),
    ("\U0001F3F3\uFE0F\u200D\u26A7\uFE0F", "", ""),
    ("\U0001F3F3\uFE0F \U0001F308", "\U0001F3F3\uFE0F \U0001F308", "\U0001F3F3\uFE0F \U0001F308"),
    ("Cheers \U0001F37A\U0001F37B and \u2615", "Cheers and \u2615", "Cheers and \u2615"),
    ("Cheers \U0001F37A", "Cheers", "Cheers"),
    ("\U0001F37A Cheers", "Cheers", "Cheers"),
    ("Cheers\U0001F37A and", "Cheers and", "Cheers and"),
    ("hi \U0001F37A\nthere \U0001F37A \U0001F37A end", "hi\nthere end", "hi\nthere end"),
    ("\U0001F468\U0001F3FB\u200D\u2764\uFE0F\u200D\U0001F48B\u200D\U0001F468\U0001F3FC", "", ""),
    ("\U0001F468\u200D\U0001F469\u200D\U0001F467", "\U0001F468\u200D\U0001F469\u200D\U0001F467", ""),
    ("\U0001F469\u200D\U0001F469\u200D\U0001F466", "", ""),
    ("\U0001F46C\U0001F3FE \U0001F46B", "\U0001F46B", ""),
    ("\U0001F9D9\u200D\u2640\uFE0F\U0001F9DA", "\U0001F9DA", ""),
    ("\U0001F595\U0001F3FF", "", ""),
    ("\U0001F932\U0001F54C\U0001F54B\u262A\uFE0F\U0001F4FF", "\U0001F932\U0001F54C\U0001F54B\u262A\uFE0F\U0001F4FF",
     "\U0001F932\U0001F54C\U0001F54B\u262A\uFE0F\U0001F4FF"),
    ("\u2764\uFE0F\U0001F525\U0001F339\u270B\U0001F64F\U0001F64C", "\u2764\uFE0F\U0001F525\U0001F339\u270B\U0001F64F\U0001F64C",
     "\u2764\uFE0F\U0001F525\U0001F339\u270B\U0001F64F\U0001F64C"),
    ("\U0001F1E6\U0001F1F1\U0001F1F9\U0001F1F7", "\U0001F1E6\U0001F1F1\U0001F1F9\U0001F1F7", "\U0001F1F9\U0001F1F7"),
    ("\U0001F3F4\U000E0067\U000E0062\U000E0077\U000E006C\U000E0073\U000E007F "
     "\U0001F3F4\U000E0067\U000E0062\U000E0065\U000E006E\U000E0067\U000E007F",
     "\U0001F3F4\U000E0067\U000E0062\U000E0077\U000E006C\U000E0073\U000E007F "
     "\U0001F3F4\U000E0067\U000E0062\U000E0065\U000E006E\U000E0067\U000E007F",
     "\U0001F3F4\U000E0067\U000E0062\U000E0065\U000E006E\U000E0067\U000E007F"),
    ("\U0001F3F4\u200D\u2620\uFE0F", "\U0001F3F4\u200D\u2620\uFE0F", ""),
    ("\u271D\uFE0E 1990", "1990", "1990"),
    ("\u263A", "\u263A", ""),
    ("\U0001F415\u200D\U0001F9BA", "\U0001F415\u200D\U0001F9BA", ""),
    ("\U0001F441\uFE0F\u200D\U0001F5E8\uFE0F", "\U0001F441\uFE0F\u200D\U0001F5E8\uFE0F", "\U0001F441\uFE0F\u200D\U0001F5E8\uFE0F"),
    ("\U0001FAC3 \U0001FAC4", "\U0001FAC4", ""),
    ("\U0001F470\u200D\u2642\uFE0F \U0001F470\u200D\u2640\uFE0F", "\U0001F470\u200D\u2640\uFE0F", ""),
    ("\U0001F9D4\u200D\u2640\uFE0F \U0001F9D4\u200D\u2642\uFE0F", "\U0001F9D4\u200D\u2642\uFE0F", ""),
    ("\U0001F384\U0001F385\U0001F3FD\U0001F9D1\u200D\U0001F384 2027", "2027", "2027"),
    ("\U0001F47D\U0001F47E", "", ""),
    ("\U0001F918\U0001F3FD rock", "rock", "rock"),
    ("\u2648 Aries", "Aries", "Aries"),
    ("\U0001F3B2\U0001F6AC\U0001F3B8\U0001F6AD", "\U0001F3B2\U0001F3B8\U0001F6AD", "\U0001F3B2\U0001F3B8\U0001F6AD"),
    ("\U0001F459 \U0001F457\U0001F9E5", "\U0001F457\U0001F9E5", "\U0001F457\U0001F9E5"),
    ("\U0001F980 \U0001F9AA", "\U0001F980 \U0001F9AA", "\U0001F9AA"),
    ("\U0001F364\U0001F363", "\U0001F364\U0001F363", "\U0001F364\U0001F363"),
    ("\U0001F44D\U0001F3FD\u200D", "\U0001F44D\U0001F3FD\u200D", "\U0001F44D\U0001F3FD\u200D"),
    ("\u200D\U0001F37A\uFE0F ", "\u200D ", "\u200D "),
    ("\U0001F3F3\uFE0F\u200D\U0001F308\u200D\U0001F525", "", ""),
    ("\U0001F31D\U0001F319", "\U0001F31D\U0001F319", "\U0001F319"),
    ("\U0001F9F8\U0001FA86", "\U0001F9F8\U0001FA86", ""),
    ("\U0001F6B9\U0001F6BE", "\U0001F6B9\U0001F6BE", "\U0001F6BE"),
    ("\u062C\u0632\u0627\u0643 \u0627\u0644\u0644\u0647 \u062E\u064A\u0631\u0627 \U0001F932\U0001F60A",
     "\u062C\u0632\u0627\u0643 \u0627\u0644\u0644\u0647 \u062E\u064A\u0631\u0627 \U0001F932\U0001F60A",
     "\u062C\u0632\u0627\u0643 \u0627\u0644\u0644\u0647 \u062E\u064A\u0631\u0627 \U0001F932"),
    ("\U0001F60A \u0645\u0627 \u0634\u0627\u0621 \u0627\u0644\u0644\u0647",
     "\U0001F60A \u0645\u0627 \u0634\u0627\u0621 \u0627\u0644\u0644\u0647",
     "\u0645\u0627 \u0634\u0627\u0621 \u0627\u0644\u0644\u0647"),
    ("\u0421 \u043F\u0440\u0430\u0437\u0434\u043D\u0438\u043A\u043E\u043C \U0001F389\U0001F942",
     "\u0421 \u043F\u0440\u0430\u0437\u0434\u043D\u0438\u043A\u043E\u043C \U0001F389",
     "\u0421 \u043F\u0440\u0430\u0437\u0434\u043D\u0438\u043A\u043E\u043C \U0001F389"),
    ("\U0001F9A0", "\U0001F9A0", ""),
    ("\U0001F43E\U0001FAB6\U0001F41A", "\U0001F43E\U0001FAB6\U0001F41A", "\U0001F43E\U0001FAB6\U0001F41A"),
    ("\U0001F600\uFE0E", "\U0001F600\uFE0E", ""),
    ("\U0001F37A\U0001F3FD", "", ""),
    ("a\U0001F608b\U0001F47Fc", "abc", "abc"),
    ("a  \U0001F37A  b", "a   b", "a   b"),
    ("", "", ""),
]

# ---- the text as typed: (text, typed) by hand. Only the removed units go; the spaces stay. ---------------------------

TYPED = [
    ("Cheers \U0001F37A", "Cheers "),
    ("\U0001F37A Cheers", " Cheers"),
    ("Haha \U0001F602 \U0001F3F3\uFE0F\u200D\U0001F308 ok", "Haha \U0001F602  ok"),
    ("\U0001F595\U0001F3FD", ""),
    ("\U0001F468\u200D\U0001F469\u200D\U0001F467 \U0001F469\u200D\U0001F469\u200D\U0001F467", "\U0001F468\u200D\U0001F469\u200D\U0001F467 "),
    ("\u062C\u0632\u0627\u0643 \u0627\u0644\u0644\u0647 \U0001F932\U0001F377", "\u062C\u0632\u0627\u0643 \u0627\u0644\u0644\u0647 \U0001F932"),
]

# ---- the line "Emoji hidden": (text, with the setting off, with it on) by hand -----------------------------------------

NOTE = [
    ("\U0001F37A", True, True),
    ("\U0001F602", False, True),
    ("\U0001F602 \U0001F44D", False, False),
    ("Salam \U0001F602", False, False),
    ("\u200D\U0001F37A\uFE0F ", True, True),
    ("   ", False, False),
    ("", False, False),
    ("\U0001F3F3\uFE0F\u200D\U0001F308\U0001F3F3\uFE0F\u200D\u26A7\uFE0F", True, True),
    ("\U0001F468\u200D\U0001F469\u200D\U0001F467\n\U0001F37A", False, True),
]

# ---- what a picker may offer: (item, offered with the setting off, offered with it on) by hand -----------------

OFFERED = [
    (":)", True, True),
    ("\U0001F44D\U0001F3FD", True, True),
    ("\U0001F602", True, False),
    ("\U0001F37A", False, False),
    ("\U0001F468\u200D\U0001F469\u200D\U0001F467", True, False),
    ("\U0001F468\U0001F3FC\u200D\U0001F91D\u200D\U0001F468\U0001F3FB", False, False),
    ("\U0001F469\U0001F3FB\u200D\U0001F91D\u200D\U0001F468\U0001F3FC", True, False),
    ("\U0001F1F8\U0001F1E6", True, True),
    ("\U0001F1F2\U0001F1FD", True, False),
    ("\U0001F54C", True, True),
    ("\u2721\uFE0F", False, False),
    ("\U0001F9FF", False, False),
    ("\U0001F381\U0001F382", True, True),
]

# ---- the class of single emoji, by hand: one or more of every group ------------------------------------------------

CLASSES = {
    "removed": [
        "\U0001F3F3\uFE0F\u200D\U0001F308", "\U0001F3F3\uFE0F\u200D\u26A7\uFE0F", "\u26A7\uFE0F", "\U0001F46C", "\U0001F46D",
        "\U0001F468\u200D\u2764\uFE0F\u200D\U0001F468", "\U0001F469\u200D\u2764\uFE0F\u200D\U0001F48B\u200D\U0001F469",
        "\U0001F468\u200D\U0001F468\u200D\U0001F467", "\U0001F469\u200D\U0001F469\u200D\U0001F467\u200D\U0001F466",
        "\U0001F470\U0001F3FB\u200D\u2642\uFE0F", "\U0001F9D4\U0001F3FF\u200D\u2640\uFE0F", "\U0001FAC3\U0001F3FC",
        "\U0001F608", "\U0001F47F", "\U0001F479", "\U0001F47A", "\U0001F47B", "\U0001F918", "\U0001F47D", "\U0001F47E",
        "\U0001F377", "\U0001F37A", "\U0001F37B", "\U0001F942", "\U0001F943", "\U0001F378", "\U0001F379", "\U0001F37E",
        "\U0001F376", "\U0001F953", "\U0001F5FF", "\U0001F9FF", "\U0001FAAC", "\U0001F52E", "\u2648", "\u2653\uFE0F",
        "\u26CE", "\U0001F9D9", "\U0001F9DB\u200D\u2642\uFE0F", "\U0001F9DF\u200D\u2640\uFE0F", "\U0001FA84",
        "\U0001F595\U0001F3FD", "\U0001F3E9", "\U0001F3B0", "\u271D\uFE0F", "\u2626\uFE0F", "\u2721\uFE0F",
        "\U0001F52F", "\U0001F54E", "\U0001F549\uFE0F", "\u2638\uFE0F", "\u262F\uFE0F", "\u26EA",
        "\U0001F54D", "\U0001F6D5", "\u26E9\uFE0F", "\U0001FAAF", "\U0001F6AC", "\U0001F459", "\U0001FA71",
        "\U0001FA72", "\U0001F384", "\U0001F385\U0001F3FE",
        "\U0001F936", "\U0001F9D1\u200D\U0001F384", "\U0001F383", "\U0001F38B", "\U0001F38D", "\U0001FA94",
    ],
    "living": [
        "\U0001F600", "\U0001F602", "\U0001F62E", "\U0001F622", "\U0001F60A", "\U0001F607", "\U0001F916", "\U0001F921",
        "\U0001F4A9", "\U0001F480", "\u2620\uFE0F", "\u263A\uFE0F", "\U0001F63A", "\U0001F648", "\U0001FAE0",
        "\U0001FAE9", "\U0001F926\u200D\u2642\uFE0F", "\U0001F64B\U0001F3FD", "\U0001F64E", "\U0001F466", "\U0001F469",
        "\U0001F9D5", "\U0001F473\u200D\u2640\uFE0F", "\U0001F468\u200D\U0001F680", "\U0001F9D1\U0001F3FD\u200D\U0001F393",
        "\U0001F46B", "\U0001F48F", "\U0001F491", "\U0001F46A", "\U0001F468\u200D\U0001F469\u200D\U0001F466",
        "\U0001F9D1\u200D\U0001F91D\u200D\U0001F9D1", "\U0001F3C3", "\u26F9\uFE0F\u200D\u2640\uFE0F", "\U0001F6B4",
        "\U0001F6C0", "\U0001F6CC", "\U0001F977", "\U0001F9B8", "\U0001F9DA", "\U0001F9DC", "\U0001F9DD", "\U0001F9DE",
        "\U0001F9CC", "\U0001FAC8", "\U0001FAC2", "\U0001FAC4", "\U0001F5E3\uFE0F", "\U0001F464", "\U0001F574\uFE0F",
        "\U0001F42A", "\U0001F40E", "\U0001F40F", "\U0001F981", "\U0001F985", "\U0001F426\u200D\U0001F525",
        "\U0001F408\u200D\u2B1B", "\U0001F41F", "\U0001F41D", "\U0001F577\uFE0F", "\U0001F54A\uFE0F", "\U0001F980",
        "\U0001F990", "\U0001F9A0", "\U0001FAB1", "\U0001FABC", "\U0001FACF", "\U0001F3A3", "\u2603\uFE0F", "\u26C4",
        "\U0001F31D", "\U0001F31E", "\U0001F32C\uFE0F", "\U0001F38E", "\U0001F38F", "\U0001F3A0", "\U0001F3AD",
        "\U0001F0CF", "\U0001F5FD", "\U0001F9F8", "\U0001FA85", "\U0001FA86", "\u267F", "\U0001F6D0", "\U0001F6B9", "\U0001F6BB",
        "\U0001F6BC", "\U0001F6B8", "\U0001F6C2", "\U0001F3F4\u200D\u2620\uFE0F", "\U0001F1E6\U0001F1F7",
        "\U0001F1EA\U0001F1EC", "\U0001F1F2\U0001F1FD", "\U0001F1E7\U0001F1F9",
        "\U0001F3F4\U000E0067\U000E0062\U000E0077\U000E006C\U000E0073\U000E007F",
    ],
    "shown": [
        "\U0001F54C", "\U0001F54B", "\u262A\uFE0F", "\U0001F4FF", "\U0001F932", "\U0001F64F", "\U0001F64C",
        "\U0001F44D", "\U0001F44E", "\U0001F44D\U0001F3FF", "\u270B", "\U0001F91D", "\U0001FAF6", "\U0001F4AA",
        "\U0001F440", "\U0001F441\uFE0F", "\U0001F442", "\U0001F444", "\U0001F9B6", "\U0001F9E0", "\U0001F9B4",
        "\U0001F463", "\U0001F43E", "\U0001F43D", "\U0001FAB6", "\U0001FABD", "\U0001F41A", "\U0001FAB8",
        "\u2764\uFE0F", "\U0001F494", "\u2764\uFE0F\u200D\U0001F525", "\U0001F525", "\U0001F339", "\U0001F333",
        "\U0001F335", "\U0001F344", "\U0001F340", "\U0001FAB7", "\U0001F319", "\u2B50", "\u2600\uFE0F", "\U0001F30D",
        "\U0001F308", "\U0001F3F3\uFE0F", "\U0001F364", "\U0001F363", "\U0001F9AA", "\U0001F95A", "\U0001F357",
        "\u2615", "\U0001F375", "\U0001F9C9", "\U0001F95B", "\U0001F964", "\U0001F37C", "\U0001F382", "\U0001F381",
        "\U0001F389", "\U0001F56F\uFE0F", "\U0001F3B2", "\U0001F3B8", "\U0001F514", "\U0001F6AD", "\U0001F457",
        "\U0001F004", "\U0001F3B4", "\u2660\uFE0F", "\U0001F9E7", "\U0001F3EE", "\U0001F391", "\U0001F492",
        "\u262E\uFE0F", "\u269B\uFE0F", "\U0001F531", "\U0001F1F9\U0001F1F7", "\U0001F1F8\U0001F1E6",
        "\U0001F1F5\U0001F1F8", "\U0001F1EE\U0001F1E9", "\U0001F1F5\U0001F1F0", "\U0001F1F2\U0001F1FE",
        "\U0001F1EE\U0001F1F1", "\U0001F1FB\U0001F1E6", "\U0001F3F4\U000E0067\U000E0062\U000E0065\U000E006E\U000E0067\U000E007F",
        "\U0001F3F4\U000E0067\U000E0062\U000E0073\U000E0063\U000E0074\U000E007F", "#\uFE0F\u20E3", "\U0001F51F",
        "\u00A9\uFE0F", "\U0001F3FB", "\U0001F9B0", "\U0001F3C1", "\U0001F6A9", "\U0001F38C", "\U0001F6BE", "\U0001F6D7",
        "\U0001F9BE", "\U0001F933", "\U0001F485", "\u270D\uFE0F", "\U0001F48B", "\U0001FAE6",
    ],
}

# What Hide emoji of living beings leaves among the quick reactions: the heart, the hands and the fire (the lead,
# 04.12.2026); the faces go.
QUICK = {
    "off": ["\u2764\uFE0F", "\U0001F44D", "\U0001F44E", "\U0001F602", "\U0001F62E", "\U0001F622", "\U0001F525"],
    "on": ["\u2764\uFE0F", "\U0001F44D", "\U0001F44E", "\U0001F525"],
}


def read_rgi() -> list:
    lines = (HERE / "sources" / "rgi_emoji.txt").read_text(encoding="utf-8").splitlines()
    return ["".join(chr(int(token, 16)) for token in line.split()) for line in lines if line and not line.startswith("#")]


def read_android() -> list:
    out = []
    for line in (HERE / "sources" / "android_emoji_google_0.9.0.txt").read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        _category, _kind, codes = line.split("\t")
        out.append("".join(chr(int(token, 16)) for token in codes.split()))
    return out


def read_desktop() -> list:
    out = []
    for pack in sorted((ROOT / "khandaq-desktop" / "smileys").glob("*/emoticons.xml")):
        for emoticon in ElementTree.parse(pack).getroot():
            for string in emoticon.findall("string"):
                # The packs also spell some emoticons in letters (\u0CA0_\u0CA0, \u795D): only the emoji count.
                if string.text and ref.units(string.text) == [(0, len(string.text))]:
                    out.append(string.text)
    return out


def fail(problems: list) -> None:
    for problem in problems:
        print("build_emoji_vectors: " + problem, file=sys.stderr)
    sys.exit(1)


def check_rules(rgi: list) -> list:
    problems = []
    in_rgi = {ord(char) for item in rgi for char in item}
    for section in ("living", "removed"):
        for group in ref.RULES[section]:
            for point in ref.code_points_of(group["code_points"]):
                if point not in in_rgi and point not in NOT_EMOJI_ALLOWED:
                    problems.append("%s %s names U+%04X, which no RGI emoji holds" % (section, group["id"], point))
            for entry in group["sequences"]:
                sequence = ref.sequence_of(entry)
                if sequence not in rgi and not any(sequence in ref.bare(item) for item in rgi):
                    problems.append("%s %s names %r, which no RGI emoji is or holds" % (section, group["id"], entry))
    for item in rgi:
        if ref.units(item) != [(0, len(item))]:
            problems.append("RGI emoji %s is not one unit: %r" % (item, ref.units(item)))
    return problems


def check_by_hand() -> list:
    problems = []
    for text, expected in UNITS:
        got = [text[start:end] for start, end in ref.units(text)]
        if got != expected:
            problems.append("units(%r): reference %r, by hand %r" % (text, got, expected))
    for text, off, on in DRAWN:
        for hide, expected in ((False, off), (True, on)):
            got = ref.drawn(text, hide)
            if got != expected:
                problems.append("drawn(%r, %s): reference %r, by hand %r" % (text, hide, got, expected))
    for text, expected in TYPED:
        if ref.typed(text) != expected:
            problems.append("typed(%r): reference %r, by hand %r" % (text, ref.typed(text), expected))
    for text, off, on in NOTE:
        for hide, expected in ((False, off), (True, on)):
            if ref.hidden_note(text, hide) != expected:
                problems.append("hidden_note(%r, %s): reference %s, by hand %s" % (text, hide, not expected, expected))
    for item, off, on in OFFERED:
        for hide, expected in ((False, off), (True, on)):
            if ref.offered(item, hide) != expected:
                problems.append("offered(%r, %s): reference %s, by hand %s" % (item, hide, not expected, expected))
    for kind, items in CLASSES.items():
        for item in items:
            got = ref.classify(item)
            if got != kind:
                problems.append("classify(%r) %s: reference %s, by hand %s" % (
                    item, " ".join("%04X" % ord(char) for char in item), got, kind))
    for key, hide in (("off", False), ("on", True)):
        if ref.quick_reactions(hide) != QUICK[key]:
            problems.append("quick_reactions(%s): reference %r, by hand %r" % (hide, ref.quick_reactions(hide), QUICK[key]))
    return problems


def build() -> dict:
    rgi = read_rgi()
    problems = check_rules(rgi) + check_by_hand()
    if problems:
        fail(problems)
    every = sorted(set(rgi) | set(read_android()) | set(read_desktop()), key=lambda item: [ord(char) for char in item])
    classes = {"removed": [], "living": [], "shown": []}
    for item in every:
        if len(ref.units(item)) != 1:
            fail(["%r of a client's set is not one unit" % item])
        classes[ref.classify(item)].append(item)
    rules_bytes = (HERE / "emoji_rules.json").read_bytes()
    return {
        "about": "Vectors of the emoji rules (docs/DESIGN-emoji.md), written by build_emoji_vectors.py from "
                 "emoji_reference.py and emoji_rules.json; every client tests its port against all of them.",
        "rules_sha256": hashlib.sha256(rules_bytes).hexdigest(),
        "unicode": ref.RULES["unicode"],
        "counts": {kind: len(items) for kind, items in classes.items()},
        "units": [{"text": text, "units": [text[start:end] for start, end in ref.units(text)]} for text, _ in UNITS],
        "drawn": [{"text": text, "off": off, "on": on} for text, off, on in DRAWN],
        "typed": [{"text": text, "typed": expected} for text, expected in TYPED],
        "hidden_note": [{"text": text, "off": off, "on": on} for text, off, on in NOTE],
        "offered": [{"item": item, "off": off, "on": on} for item, off, on in OFFERED],
        "quick_reactions": QUICK,
        "classes": classes,
    }


def render(vectors: dict) -> str:
    return json.dumps(vectors, ensure_ascii=False, indent=1) + "\n"


def main(argv: list) -> int:
    check = "--check" in argv
    paths = [arg for arg in argv if not arg.startswith("--")]
    out = Path(paths[0]) if paths else OUT
    text = render(build())
    if check:
        if not out.exists() or out.read_text(encoding="utf-8") != text:
            print("%s is not what build_emoji_vectors.py writes: run it" % out, file=sys.stderr)
            return 1
        print("emoji vectors: ok (%s)" % ", ".join("%d %s" % (n, kind) for kind, n in json.loads(text)["counts"].items()))
        return 0
    out.write_text(text, encoding="utf-8")
    print("wrote %s" % out)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
