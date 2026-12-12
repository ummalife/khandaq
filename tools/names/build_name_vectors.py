#!/usr/bin/env python3
"""Write name_vectors.json from the hand-written expectations below.

Every expectation here is written by hand from the contract, not copied from the reference: the
builder refuses to write the file while name_vectors_check.py disagrees with any of them. The only
thing taken from the reference is the rendered ru/en message of a failing verdict (the templates are
in docs/NAMES.md and in MESSAGES).

Usage: python3 -I build_name_vectors.py [OUT_JSON]
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import name_vectors_check as ref  # noqa: E402

KEY = "ABCDEF0123456789" * 4
OK = "ok"


def case(cid, text, own, incoming, note="", username=None, handle=None):
    """own: OK, OK + normalized (tuple), or (code, params). incoming: str ("" = fallback)."""
    return {"id": cid, "input": text, "own": own, "incoming": incoming, "note": note,
            "username": username, "handle": handle}


def wire(cid, hexbytes, incoming, note=""):
    return {"id": cid, "input_hex": hexbytes, "incoming": incoming, "note": note}


AR_HARAKAT = "م\u064fح\u064eم\u0651\u064eد"          # shadda typed before fatha
AR_HARAKAT_NFC = "م\u064fح\u064eم\u064e\u0651د"      # NFC puts fatha (ccc 30) first
HE_DAVID = "דָּוִד"                        # dagesh typed before qamats
HE_DAVID_NFC = "דָּוִד"
TIBETAN = "བསྒྲུབས"                   # three subjoined marks
SINHALA_SRI = "ශ්\u200dරී"

CASES = [
    # ---- valid names, all scripts ---------------------------------------------------------------
    case("latin-one-word", "John", OK, "John", username=OK, handle="John"),
    case("latin-two-words", "John Smith", OK, "John Smith",
         username=("username_space", {}), handle="John_Smith"),
    case("cyrillic", "Иса Дагестани", OK, "Иса Дагестани", handle="Иса_Дагестани"),
    case("cyrillic-yo", "Алёна", OK, "Алёна"),
    case("cyrillic-nfd-yo", "Але\u0308на", (OK, "Алёна"), "Алёна", "NFD input is stored as NFC"),
    case("arabic", "محمد علي", OK, "محمد علي", handle="محمد_علي"),
    case("arabic-harakat", AR_HARAKAT, (OK, AR_HARAKAT_NFC), AR_HARAKAT_NFC,
         "vowel marks after letters are allowed; NFC reorders shadda/fatha"),
    case("persian", "زهرا", OK, "زهرا"),
    case("hindi", "अमित शर्मा", OK, "अमित शर्मा", "virama and vowel signs are marks after letters"),
    case("tamil", "முருகன்", OK, "முருகன்"),
    case("chinese", "王小明", OK, "王小明", username=OK),
    case("japanese-two-words", "佐々木 さくら", OK, "佐々木 さくら", "々 is Han"),
    case("japanese-one-word-han-hiragana", "田中さくら", OK, "田中さくら", "Han+Hiragana is one allowed set"),
    case("katakana-long-vowel", "ジョージ", OK, "ジョージ", "ー is Common, allowed inside a word"),
    case("korean", "김민준", OK, "김민준"),
    case("thai", "สมชาย ใจดี", OK, "สมชาย ใจดี"),
    case("thai-sara-am", "น้ำผึ้ง", OK, "น้ำผึ้ง", "U+0E33 is <compat> but an ordinary Thai letter: not folded"),
    case("turkish-dotted-capital-i", "İsmail Şahin", OK, "İsmail Şahin"),
    case("turkish-dotless-i", "Işık", OK, "Işık"),
    case("turkish-decomposed-i", "I\u0307smail", (OK, "İsmail"), "İsmail", "I + U+0307 composes to U+0130"),
    case("greek", "Νίκος", OK, "Νίκος"),
    case("hebrew-niqqud", HE_DAVID, (OK, HE_DAVID_NFC), HE_DAVID_NFC),
    case("georgian", "გიორგი", OK, "გიორგი"),
    case("armenian", "Արամ", OK, "Արամ"),
    case("vietnamese", "Nguyễn Văn An", OK, "Nguyễn Văn An"),
    case("german", "Jürgen Groß", OK, "Jürgen Groß"),
    case("tibetan-stack", TIBETAN, OK, TIBETAN, "three marks on one letter fit the limit of four"),
    case("kelvin-sign-nfc", "Kate", (OK, "Kate"), "Kate", "U+212A is a canonical singleton: NFC gives K"),
    case("two-scripts-two-words", "Иса Smith", OK, "Иса Smith", "each word has its own script"),
    case("korean-han-hangul-word", "金민준", OK, "金민준", "Han+Hangul is one allowed set"),
    case("whole-script-confusable", "асе", OK, "асе",
         "all Cyrillic, looks like Latin 'ace': passes; only a confusables table would catch it"),
    case("modifier-letter-apostrophe", "Oʼbrien", OK, "Oʼbrien",
         "U+02BC is a letter (Lm, Common): passes and works as an apostrophe"),
    # ---- trimming and length ---------------------------------------------------------------------
    case("trim-spaces", "  Иса  ", (OK, "Иса"), "Иса"),
    case("trim-other-whitespace", "\t\u00a0Иса\u3000\n", (OK, "Иса"), "Иса", "edges are trimmed silently"),
    case("single-letter", "A", OK, "A"),
    case("latin-64", "A" * 64, OK, "A" * 64, "exactly MAX_CODE_POINTS"),
    case("latin-65", "A" * 65, ("too_long", {"remove": 1}), "A" * 64),
    case("cyrillic-64-is-128-bytes", "Я" * 64, OK, "Я" * 64, "64 code points = 128 bytes"),
    case("devanagari-43-is-129-bytes", "क" * 43, ("too_long", {"remove": 1}), "क" * 42,
         "the byte limit binds before the code point limit"),
    case("han-42", "王" * 42, OK, "王" * 42),
    case("han-43", "王" * 43, ("too_long", {"remove": 1}), "王" * 42),
    case("cut-leaves-no-common-only-word", "a" * 62 + " ーカ", ("too_long", {"remove": 1}), "a" * 62,
         "the cut would leave the word 'ー', which has no letter of a real script"),
    case("cut-keeps-mark-with-letter", "a" + "q\u0301" * 40, ("too_long", {"remove": 17}),
         "a" + "q\u0301" * 31, "a cut never leaves a letter without its mark"),
    # ---- empty -----------------------------------------------------------------------------------
    case("empty", "", ("empty", {}), "", username=("empty", {}), handle="uABCDEF01"),
    case("only-spaces", "   ", ("empty", {}), ""),
    # ---- digits (contract v2) ---------------------------------------------------------------------
    case("digits-suffix", "Иса2000", OK, "Иса2000", username=OK, handle="Иса2000"),
    case("digits-latin", "Ali92", OK, "Ali92", username=OK, handle="Ali92"),
    case("digits-own-word", "Ali 92", OK, "Ali 92", "a word of digits alone is fine while the name has a letter",
         username=("username_space", {}), handle="Ali_92"),
    case("digits-cyrillic-own-word", "Анна 2", OK, "Анна 2"),
    case("digits-first", "92 Али", OK, "92 Али"),
    case("digits-inside", "R2D2", OK, "R2D2", handle="R2D2"),
    case("digits-hex-like", "A1B2C3", OK, "A1B2C3", "never a fallback label: that one has '#'"),
    case("digits-only", "12345", ("no_letter", {}), "", username=("no_letter", {}), handle="uABCDEF01"),
    case("digits-only-typed", "1234", ("no_letter", {}), "", "not digit: the digits are not what is wrong"),
    case("digits-only-words", "12 34", ("no_letter", {}), ""),
    case("digits-63-and-a-letter", "1" * 63 + "a", OK, "1" * 63 + "a"),
    case("digits-64-and-a-letter", "1" * 64 + "a", ("too_long", {"remove": 1}), "",
         "the cut leaves no letter: the fallback label is shown"),
    case("arabic-indic-digit", "علي٣", OK, "علي٣"),
    case("arabic-letters-ascii-digits", "علي92", OK, "علي92", "ASCII digits are Common: they go with every script"),
    case("persian-digits", "علی۹۲", OK, "علی۹۲"),
    case("devanagari-digits", "अमित २", OK, "अमित २"),
    case("thai-digit", "สมชาย๒", OK, "สมชาย๒"),
    case("native-digits-own-word", "Ali ٣", OK, "Ali ٣", "each word has its own script, digits as letters"),
    case("native-digit-in-foreign-word", "Ali٣", ("mixed_script", {"word": "Ali٣"}), "Ali",
         "a digit belongs to its script: in a word of another one it is dropped like a letter"),
    case("bengali-zero-as-o", "G০০gle", ("mixed_script", {"word": "G০০gle"}), "Ggle",
         "U+09E6 looks like a Latin o: the homoglyph rule covers digits"),
    case("native-digit-between-jamo", "ᄀ٣ᅡ", ("mixed_script", {"word": "ᄀ٣ᅡ"}), "가",
         "what the dropped digit kept apart composes"),
    case("mixed-digits-two-words", "Ali 92 ٣", ("mixed_digits", {"char": "٣"}), "Ali 92",
         "the system most digits belong to stays"),
    case("mixed-digits-second-system-wins", "Ali 9 ٣٤", ("mixed_digits", {"char": "٣"}), "Ali ٣٤"),
    case("mixed-digits-one-word", "علي92٣", ("mixed_digits", {"char": "٣"}), "علي92"),
    case("mixed-digits-tie-first-wins", "علي٣ 5", ("mixed_digits", {"char": "5"}), "علي٣"),
    case("mixed-digits-arabic-and-persian", "علي ٣۳", ("mixed_digits", {"char": "۳"}), "علي ٣",
         "U+0663 and U+06F3 look alike and are two systems"),
    case("mixed-digits-no-letter", "1٣", ("no_letter", {}), "", "the plainer reason comes first"),
    case("digit-after-digit-mark", "Ali2\u0301", ("mark_without_letter", {"codepoint": "U+0301"}), "Ali2",
         "a mark never goes on a digit"),
    case("digit-zero-width-inside", "Ali1\u200b2", ("invisible", {"codepoint": "U+200B"}), "Ali12"),
    case("superscript-digit", "Иса²", ("digit", {"char": "²"}), "Иса", "\\p{No}: a separator, as before"),
    case("circled-digit", "Иса①", ("digit", {"char": "①"}), "Иса"),
    case("vulgar-fraction", "Ali½", ("digit", {"char": "½"}), "Ali"),
    case("roman-numeral", "Ⅸ", ("digit", {"char": "Ⅸ"}), "", "\\p{Nl}: a separator, as before"),
    case("number-between-words", "Ali①2", ("digit", {"char": "①"}), "Ali 2"),
    case("fullwidth-digit", "Иса１", ("compat_char", {"char": "１"}), "Иса1",
         "a styled digit folds to the ordinary one, as a styled letter does"),
    case("math-bold-digits", "Иса𝟐𝟎", ("compat_char", {"char": "𝟐"}), "Иса20"),
    case("fullwidth-digits-only", "１２", ("compat_char", {"char": "１"}), ""),
    case("keycap", "Ali 1\ufe0f\u20e3", ("invisible", {"codepoint": "U+FE0F"}), "Ali 1"),
    case("keycap-without-selector", "Ali 1\u20e3", ("symbol", {"char": "\u20e3"}), "Ali 1"),
    case("common-letter-and-digit", "ー5", ("symbol", {"char": "ー"}), "",
         "a word of Common letters and digits has no letter of a real script"),
    case("common-letter-and-digit-word", "カ ー5", ("symbol", {"char": "ー"}), "カ 5"),
    case("digit-word-then-common-word", "12 ーー", ("symbol", {"char": "ー"}), ""),
    case("mark-of-real-script-on-common-letter", "カ ー\u093e", ("symbol", {"char": "ー"}), "カ",
         "the script of a mark does not stand in for a letter"),
    case("phone-number", "+7 928 000-11-22", ("symbol", {"char": "+"}), ""),
    case("time", "Иса 12:30", ("punctuation", {"char": ":"}), "Иса 12 30"),
    case("web-address", "www.evil1.example", ("punctuation", {"char": "."}), "www evil1 example"),
    # ---- emoji -----------------------------------------------------------------------------------
    case("emoji-after-word", "Иса 🌙", ("emoji", {}), "Иса"),
    case("emoji-zwj-family", "👨\u200d👩\u200d👧", ("emoji", {}), ""),
    case("emoji-heart-vs16", "Иса❤\ufe0f", ("emoji", {}), "Иса"),
    case("emoji-flag", "🇷🇺 Иван", ("emoji", {}), "Иван"),
    case("emoji-skin-tone", "Иса👍🏽", ("emoji", {}), "Иса"),
    # ---- markup and injection ---------------------------------------------------------------------
    case("script-tag", "<script>alert(1)</script>", ("markup", {}), "script alert 1 script",
         handle="script_alert_1_script"),
    case("img-onerror", "<img src=x onerror=alert(1)>", ("markup", {}), "img src x onerror alert 1"),
    case("bold-tag", "<b>Иса</b>", ("markup", {}), "b Иса b"),
    case("named-entity", "&lt;b&gt;Иса", ("markup", {}), "lt b gt Иса"),
    case("numeric-entity", "&#60;script&#62;", ("markup", {}), "60 script 62"),
    case("javascript-url", "javascript:alert(1)", ("markup", {}), "javascript alert 1"),
    case("javascript-mixed-case-space", "JaVaScRiPt :alert", ("markup", {}), "JaVaScRiPt alert"),
    case("attribute-breakout", "Иса\" onmouseover=\"x", ("punctuation", {"char": "\""}), "Иса onmouseover x"),
    case("quote-injection-sql", "a' OR '1'='1", ("punctuation", {"char": "'"}), "a OR 1 1"),
    case("quote-injection-script", "x'-alert-'x", ("punctuation", {"char": "'"}), "x alert x"),
    case("attribute-breakout-apostrophe", "Иса' onmouseover='x", ("punctuation", {"char": "'"}), "Иса onmouseover x"),
    case("ampersand", "Tom & Jerry", ("punctuation", {"char": "&"}), "Tom Jerry"),
    # ---- bidi, invisible, control -------------------------------------------------------------------
    case("bidi-rlo", "Иса\u202eлиа", ("invisible", {"codepoint": "U+202E"}), "Исалиа"),
    case("bidi-rlo-reversed-name", "Admin\u202enimda", ("invisible", {"codepoint": "U+202E"}), "Adminnimda",
         "shown as 'Adminadmin' without cleaning"),
    case("bidi-isolate-around", "\u2066Иса\u2069", ("invisible", {"codepoint": "U+2066"}), "Иса"),
    case("bidi-lrm", "Иса\u200e", ("invisible", {"codepoint": "U+200E"}), "Иса"),
    case("zero-width-space", "И\u200bса", ("invisible", {"codepoint": "U+200B"}), "Иса",
         "two names that look alike become equal instead of different"),
    case("zero-width-joiner", "Иса\u200dАли", ("invisible", {"codepoint": "U+200D"}), "ИсаАли"),
    case("zwnj-persian", "علی\u200cرضا", ("invisible", {"codepoint": "U+200C"}), "علیرضا",
         "cost of the rule: Persian names written with ZWNJ must be typed without it"),
    case("zwj-sinhala-sri", SINHALA_SRI, ("invisible", {"codepoint": "U+200D"}), "ශ්රී",
         "cost of the rule: Sinhala 'Sri' loses its ZWJ (still readable)"),
    case("bom-first", "\ufeffИса", ("invisible", {"codepoint": "U+FEFF"}), "Иса", "U+FEFF is not White_Space: not trimmed"),
    case("soft-hyphen", "Иса\u00adДагестани", ("invisible", {"codepoint": "U+00AD"}), "ИсаДагестани"),
    case("word-joiner", "Иса\u2060", ("invisible", {"codepoint": "U+2060"}), "Иса"),
    case("mongolian-vowel-separator", "Иса\u180e", ("invisible", {"codepoint": "U+180E"}), "Иса"),
    case("hangul-filler-only", "\u3164", ("invisible", {"codepoint": "U+3164"}), "",
         "the classic 'blank name' (a Lo letter that draws nothing)"),
    case("hangul-filler-tail", "Иса\u3164\u3164", ("invisible", {"codepoint": "U+3164"}), "Иса"),
    case("halfwidth-hangul-filler", "\uffa0", ("invisible", {"codepoint": "U+FFA0"}), ""),
    case("braille-blank", "\u2800", ("symbol", {"char": "\u2800"}), ""),
    case("tag-characters", "Иса\U000e0041\U000e0042", ("invisible", {"codepoint": "U+E0041"}), "Иса"),
    case("variation-selector-on-letter", "A\ufe0f", ("invisible", {"codepoint": "U+FE0F"}), "A",
         "U+FE0F is a nonspacing mark; it must not pass as 'a mark after a letter'"),
    case("combining-grapheme-joiner", "q\u034f\u0301", ("invisible", {"codepoint": "U+034F"}), "q\u0301"),
    case("nbsp-between-words", "Иса\u00a0Дагестани", ("space", {}), "Иса Дагестани"),
    case("tab-between-words", "Иса\tДагестани", ("space", {}), "Иса Дагестани"),
    case("newline-between-words", "Иса\nДагестани", ("space", {}), "Иса Дагестани",
         "a line break would draw a second, fake line under the name"),
    case("crlf-fake-line", "Иса\r\nAdmin: hi", ("space", {}), "Иса Admin hi"),
    case("next-line-c1", "Иса\u0085Али", ("space", {}), "Иса Али", "U+0085 is a C1 control and White_Space"),
    case("line-separator", "Иса\u2028Али", ("space", {}), "Иса Али"),
    case("ideographic-space", "王\u3000小明", ("space", {}), "王 小明"),
    case("double-space", "Иса  Дагестани", ("double_space", {}), "Иса Дагестани"),
    case("nul-at-end", "Иса\u0000", ("invisible", {"codepoint": "U+0000"}), "Иса"),
    case("nul-then-tag", "Иса\u0000<script>", ("markup", {}), "Иса script",
         "a C-string reader would stop at NUL and show 'Иса'; another reader shows the tag"),
    case("c1-control", "Иса\u0080", ("invisible", {"codepoint": "U+0080"}), "Иса"),
    case("ansi-escape", "Иса\u001b[31m", ("invisible", {"codepoint": "U+001B"}), "Иса 31m"),
    case("private-use", "Иса\ue000", ("unsupported", {"codepoint": "U+E000"}), "Иса"),
    case("unassigned", "Иса\u0378", ("unsupported", {"codepoint": "U+0378"}), "Иса"),
    case("lone-surrogate", "Иса\ud800", ("unsupported", {"codepoint": "U+D800"}), "Иса",
         "possible in Java and Qt strings"),
    case("replacement-character", "Иса\ufffd", ("unsupported", {"codepoint": "U+FFFD"}), "Иса"),
    # ---- combining marks -------------------------------------------------------------------------
    case("mark-first", "\u0301Иса", ("mark_without_letter", {"codepoint": "U+0301"}), "Иса"),
    case("mark-after-space", "Иса \u0301Али", ("mark_without_letter", {"codepoint": "U+0301"}), "Иса Али"),
    case("zalgo-five-marks", "q\u0301\u0302\u0303\u0304\u0305uiz", ("too_many_marks", {"max": 4}),
         "q\u0301\u0302\u0303\u0304uiz", "the fifth mark is dropped"),
    case("same-mark-twice", "q\u0301\u0301", ("too_many_marks", {"max": 4}), "q\u0301"),
    # ---- styled letters (NFKC look-alikes) --------------------------------------------------------
    case("fullwidth-letters", "Ｉｓａ", ("compat_char", {"char": "Ｉ"}), "Isa"),
    case("math-bold-letters", "𝐈𝐬𝐚", ("compat_char", {"char": "𝐈"}), "Isa"),
    case("superscript-letters", "ᴵˢᵃ", ("compat_char", {"char": "ᴵ"}), "Isa"),
    case("circled-letters", "Ⓘⓢⓐ", ("symbol", {"char": "Ⓘ"}), "", "circled letters are symbols (So)"),
    case("arabic-presentation-forms", "ﻣﺤﻤﺪ", ("compat_char", {"char": "ﻣ"}), "محمد"),
    case("latin-ligature-fi", "ﬁona", ("compat_char", {"char": "ﬁ"}), "fiona"),
    # ---- mixed scripts (homoglyphs) ---------------------------------------------------------------
    case("latin-with-cyrillic-a", "Pаvel", ("mixed_script", {"word": "Pаvel"}), "Pvel",
         "the minority-script letter is dropped, so the spoof no longer looks like 'Pavel'"),
    case("cyrillic-with-latin-a", "Исa", ("mixed_script", {"word": "Исa"}), "Ис"),
    case("latin-with-greek-omicron", "Gοogle", ("mixed_script", {"word": "Gοogle"}), "Gogle"),
    case("cyrillic-capital-a-admin", "Аdmin", ("mixed_script", {"word": "Аdmin"}), "dmin"),
    case("mixed-tie-first-letter-wins", "Аa", ("mixed_script", {"word": "Аa"}), "А"),
    case("latin-with-han", "Li王", ("mixed_script", {"word": "Li王"}), "Li"),
    case("japanese-with-hangul", "田中さくら김", ("mixed_script", {"word": "田中さくら김"}), "田中さくら"),
    case("tatweel-only", "ـــ", ("symbol", {"char": "ـ"}), "", "a word of Common letters only"),
    case("long-vowel-mark-only", "ーー", ("symbol", {"char": "ー"}), ""),
    # ---- hyphen and apostrophe (contract v2) ---------------------------------------------------------
    case("hyphen", "Анна-Мария", OK, "Анна-Мария", username=OK, handle="Анна_Мария"),
    case("hyphen-latin", "al-Qurashi", OK, "al-Qurashi", handle="al_Qurashi"),
    case("hyphen-three-parts", "Жан-Поль-Иса", OK, "Жан-Поль-Иса"),
    case("hyphen-u2010", "Анна\u2010Мария", (OK, "Анна-Мария"), "Анна-Мария",
         "kept in the ASCII form, so that look-alikes are one name", username=(OK, "Анна-Мария")),
    case("apostrophe", "O'Brien", OK, "O'Brien", handle="O_Brien"),
    case("apostrophe-u2019", "O’Brien", (OK, "O'Brien"), "O'Brien", "what a phone keyboard types",
         handle="O_Brien"),
    case("apostrophe-cyrillic", "Дем'ян", OK, "Дем'ян"),
    case("hyphen-and-apostrophe", "Jean-Luc d'Arc", OK, "Jean-Luc d'Arc", handle="Jean_Luc_d_Arc"),
    case("hyphen-han-kana", "田中-さくら", OK, "田中-さくら"),
    case("hyphen-after-mark", "q\u0301-a", OK, "q\u0301-a", "the marks belong to the letter before"),
    case("hyphen-word-with-digits", "A2B-C3D", OK, "A2B-C3D"),
    case("hyphen-first", "-Анна", ("punctuation", {"char": "-"}), "Анна"),
    case("hyphen-last", "Анна-", ("punctuation", {"char": "-"}), "Анна"),
    case("hyphen-only", "-", ("punctuation", {"char": "-"}), ""),
    case("apostrophe-first", "'Анна", ("punctuation", {"char": "'"}), "Анна"),
    case("apostrophe-last", "Анна’", ("punctuation", {"char": "’"}), "Анна"),
    case("hyphen-twice", "Анна--Мария", ("punctuation", {"char": "-"}), "Анна Мария"),
    case("hyphen-then-apostrophe", "Анна-'Мария", ("punctuation", {"char": "-"}), "Анна Мария"),
    case("hyphen-before-space", "Анна- Мария", ("punctuation", {"char": "-"}), "Анна Мария"),
    case("hyphen-after-space", "Анна -Мария", ("punctuation", {"char": "-"}), "Анна Мария"),
    case("hyphen-before-digit", "Анна-2", ("punctuation", {"char": "-"}), "Анна 2"),
    case("hyphen-after-digit", "2-Анна", ("punctuation", {"char": "-"}), "2 Анна"),
    case("hyphen-between-digits", "Ali 1-2", ("punctuation", {"char": "-"}), "Ali 1 2"),
    case("apostrophe-after-digit", "R2'Анна", ("punctuation", {"char": "'"}), "R2 Анна"),
    case("hyphen-before-mark", "a-\u0301b", ("punctuation", {"char": "-"}), "a-b"),
    case("hyphen-before-invisible", "Анна-\u200bМария", ("punctuation", {"char": "-"}), "Анна-Мария",
         "the invisible character goes first"),
    case("hyphen-before-styled-letter", "a-ｂ", ("punctuation", {"char": "-"}), "a-b"),
    case("hyphen-two-scripts", "Анна-Maria", ("mixed_script", {"word": "Анна-Maria"}), "Анна Maria",
         "one word may not mix scripts: the parts become two words, none is lost"),
    case("hyphen-homoglyph-part", "Аdmin-Иван", ("mixed_script", {"word": "Аdmin-Иван"}), "dmin Иван"),
    case("hyphen-third-part-other-script", "田中-さくら-김", ("mixed_script", {"word": "田中-さくら-김"}),
         "田中-さくら 김"),
    case("hyphen-u2010-two-scripts", "Анна\u2010Maria", ("mixed_script", {"word": "Анна-Maria"}), "Анна Maria"),
    case("hyphen-dropped-digit-beside", "a٣-b", ("punctuation", {"char": "-"}), "a-b",
         "what stands beside the connector is what is left after the other rules"),
    case("hyphen-common-letter-part", "カ-ー", ("symbol", {"char": "ー"}), "カ"),
    case("hyphen-at-the-limit", "a" * 62 + "-b", OK, "a" * 62 + "-b"),
    case("hyphen-over-the-limit", "a" * 63 + "-b", ("too_long", {"remove": 1}), "a" * 63,
         "a cut never leaves a connector at the end"),
    case("hyphen-cut-leaves-common-only-part", "カ" * 41 + "-ーカ", ("too_long", {"remove": 1}), "カ" * 41),
    case("apostrophe-u2019-bytes", "Я" * 31 + "’" + "Я" * 32, (OK, "Я" * 31 + "'" + "Я" * 32),
         "Я" * 31 + "'" + "Я" * 32, "127 bytes as sent; the typed form would be 129"),
    case("non-breaking-hyphen", "Анна\u2011Мария", ("punctuation", {"char": "\u2011"}), "Анна Мария",
         "only U+002D, U+2010, U+0027 and U+2019"),
    case("en-dash", "Анна–Мария", ("punctuation", {"char": "–"}), "Анна Мария"),
    case("minus-sign", "Анна−Мария", ("symbol", {"char": "−"}), "Анна Мария"),
    case("fullwidth-hyphen", "Анна－Мария", ("punctuation", {"char": "－"}), "Анна Мария"),
    case("left-single-quote", "O‘Brien", ("punctuation", {"char": "‘"}), "O Brien"),
    case("grave-accent", "O`Brien", ("symbol", {"char": "`"}), "O Brien"),
    case("hebrew-maqaf", "בן־דוד", ("punctuation", {"char": "־"}), "בן דוד"),
    # ---- other punctuation and symbols ---------------------------------------------------------------
    case("initial-dot", "J. Smith", ("punctuation", {"char": "."}), "J Smith"),
    case("underscore", "Иса_Дагестани", ("punctuation", {"char": "_"}), "Иса Дагестани"),
    case("at-sign", "@isa", ("punctuation", {"char": "@"}), "isa"),
    case("dollar", "Иса$", ("symbol", {"char": "$"}), "Иса"),
    case("plus", "a+b", ("symbol", {"char": "+"}), "a b"),
    # ---- username (single word) ------------------------------------------------------------------
    case("username-one-word", "Иса", OK, "Иса", username=OK),
    case("username-digits", "isa2000", OK, "isa2000", username=OK),
    case("username-mixed-digits", "isa2٣", ("mixed_digits", {"char": "٣"}), "isa2",
         username=("mixed_digits", {"char": "٣"})),
]

WIRE = [
    wire("wire-cut-at-25-bytes", "Ali Абдурахманов Ибрагим".encode().hex()[:50], "Ali Абдурахман",
         "history packet name field: 25 bytes end inside a Cyrillic letter"),
    wire("wire-invalid-byte-inside", ("Иса".encode() + b"\xff\xfe" + "Али".encode()).hex(), "ИсаАли"),
    wire("wire-overlong-angle-brackets", (b"\xc0\xbc" + b"script" + b"\xc0\xbe").hex(), "script",
         "overlong '<' '>' must not decode as brackets anywhere"),
    wire("wire-encoded-surrogate", (b"\xed\xa0\x80" + "Иса".encode()).hex(), "Иса"),
    wire("wire-nul-inside", ("Иса".encode() + b"\x00" + b"<b>").hex(), "Иса b"),
    wire("wire-digits-and-hyphen", "Al-Akbar 92".encode().hex(), "Al-Akbar 92"),
    wire("wire-digits-only", b"1234".hex(), ""),
    wire("wire-typographic-apostrophe", "O’Brien".encode().hex(), "O'Brien"),
    wire("wire-cut-inside-apostrophe", (b"O\xe2\x80").hex(), "O", "the cut U+2019 is U+FFFD, removed"),
    wire("wire-125-bytes-of-tags", (b"<img src=x>" * 11 + b"<b>Q").hex(),
         "img src x img src x img src x img src x img src x img src x img",
         "cleaned to words, then cut to 64 code points; no trailing space"),
]

DISPLAY_TEXT = [
    ("file-rlo-extension", "invoice\u202efdp.exe", "invoicefdp.exe"),
    ("file-rli-extension", "photo\u2067gpj.exe", "photogpj.exe"),
    ("group-newline", "Khandaq\nCommunity", "Khandaq Community"),
    ("group-family-emoji", "👨\u200d👩\u200d👧 Семья", "👨\u200d👩\u200d👧 Семья"),
    ("group-subdivision-flag", "🏴\U000e0067\U000e0062\U000e0065\U000e006e\U000e0067\U000e007f",
     "🏴\U000e0067\U000e0062\U000e0065\U000e006e\U000e0067\U000e007f"),
    ("group-zero-width-tail", "Чат\u200b", "Чат"),
    ("group-markup-shown-as-text", "<b>Group</b>", "<b>Group</b>"),
    ("group-hangul-filler", "\u3164", ""),
    ("group-tabs-and-edges", "  a\t\tb  ", "a b"),
    ("file-nul", "Иса\u0000.pdf", "Иса.pdf"),
    ("group-persian-zwnj-kept", "کتاب\u200cخانه", "کتاب\u200cخانه"),
]
DISPLAY_TEXT_WIRE = [
    ("file-invalid-utf8", b"foo\xff.txt".hex(), "foo.txt"),
]

# §8: the name a file's entry shows and its screen reader says; "" for none, where the client's "File" word stands.
FILE_NAMES = [
    ("file-name-plain", "report.pdf", "report.pdf"),
    ("file-name-no-extension", "README", "README"),
    ("file-name-two-extensions", ".tar.gz", ".tar.gz"),
    ("file-name-trailing-dot", "a.", "a."),
    ("file-name-rlo", "invoice\u202efdp.exe", "invoicefdp.exe"),
    ("file-name-empty", "", ""),
    ("file-name-spaces", "   ", ""),
    ("file-name-newline", "\n", ""),
    ("file-name-extension-only", ".pdf", ""),
    ("file-name-dot-file", ".gitignore", ""),
    ("file-name-dot", ".", ""),
    ("file-name-dots", "...", ""),
    ("file-name-dot-space-extension", ". .pdf", ""),
    ("file-name-bidi-before-extension", "\u202e.pdf", ""),
]
FILE_NAMES_WIRE = [
    ("file-name-invalid-utf8-before-extension", b"\xff.txt".hex(), ""),
]

HANDLES = [
    ("handle-cyrillic", "Иса_Дагестани", "Иса_Дагестани"),
    ("handle-fallback", "uABCDEF01", "uABCDEF01"),
    ("handle-collision-suffix", "Иса_1A2B", "Иса_1A2B"),
    ("handle-digits", "Ali92", "Ali92"),
    ("handle-arabic-digits", "علي_٣", "علي_٣"),
    ("handle-hyphen", "Анна-Мария", None),
    ("handle-apostrophe", "O'Brien", None),
    ("handle-superscript-digit", "Иса²", None),
    ("handle-fullwidth-digit", "Иса１", None),
    ("handle-nfd-normalized", "Але\u0308на", "Алёна"),
    ("handle-rlo", "Founder\u202e", None),
    ("handle-newline", "a\nb", None),
    ("handle-tag", "<b>", None),
    ("handle-emoji", "Иса🌙", None),
    ("handle-empty", "", None),
    ("handle-too-long", "a" * 65, None),
]


def expect_verdict(spec, text, kind):
    if spec == OK:
        return {"valid": True, "code": None, "params": {}, "normalized": text}
    if isinstance(spec, tuple) and spec[0] == OK:
        return {"valid": True, "code": None, "params": {}, "normalized": spec[1]}
    code, params = spec
    return {
        "valid": False, "code": code, "params": params,
        "message_ru": ref.message(code, params, "ru"),
        "message_en": ref.message(code, params, "en"),
    }


# §5.5: two cleaned names of one list, and whether each is shown with the end of its key.
SHARED_NAMES = [
    ("shared-equal", "Иса", "Иса", True),
    ("shared-different", "Иса", "Муса", False),
    ("shared-letter-case", "Isa Musa", "isa MUSA", True),
    ("shared-letter-case-cyrillic", "ИСА", "иса", True),
    ("shared-zero-for-o", "0leg", "Oleg", True),
    ("shared-zero-for-cyrillic-o", "0лег", "Олег", True),
    ("shared-zero-inside", "Anton", "Ant0n", True),
    ("shared-one-for-l", "A1i", "Ali", True),
    ("shared-capital-i-for-l", "AIi", "Ali", True),
    ("shared-one-for-i", "B1lal", "Bilal", True),
    ("shared-one-for-cyrillic-i", "1лля", "Ілля", True),
    ("shared-one-for-palochka", "Г1алиб", "Гӏалиб", True),
    ("shared-capital-palochka", "ГӀалиб", "Гӏалиб", True),
    ("shared-three-for-ze", "3ахра", "Захра", True),
    ("shared-three-for-ze-inside", "Ми3рох", "Мизрох", True),
    ("shared-six-for-be", "А6дулла", "Абдулла", True),
    ("shared-arabic-one-for-alef", "\u0661حمد", "احمد", True),
    ("shared-arabic-one-for-alef-hamza", "\u0661حمد", "أحمد", True),
    ("shared-persian-one-for-alef", "\u06f1حمد", "احمد", True),
    ("shared-alef-forms", "إسلام", "اسلام", True),
    ("shared-alef-madda-and-wasla", "آدم", "ٱدم", True),
    ("shared-arabic-five-for-heh", "ن\u0665ى", "نهى", True),
    ("shared-persian-five-for-heh", "ن\u06f5ى", "نهى", True),
    ("shared-arabic-and-persian-digits", "علي\u0662", "علي\u06f2", True),
    ("shared-arabic-and-ascii-digits", "علي\u0662", "علي2", True),
    ("shared-every-arabic-digit", "علي\u0660\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669", "علي0123456789", True),
    ("shared-every-persian-digit", "علي\u06f0\u06f1\u06f2\u06f3\u06f4\u06f5\u06f6\u06f7\u06f8\u06f9", "علي0123456789", True),
    ("shared-hyphen-as-space", "Анна-Мария", "Анна Мария", True),
    ("shared-apostrophe-as-space", "O'Brien", "o brien", True),
    ("shared-hyphen-and-apostrophe", "Abd-Allah", "Abd'Allah", True),
    ("shared-apostrophe-after-first-letter", "d'Artagnan", "D Artagnan", True),
    ("shared-hyphens-in-the-middle", "Abd-ur-Rahman", "abd ur rahman", True),
    ("shared-hyphen-in-capitals", "JEAN-LUC", "jean luc", True),
    ("shared-apostrophe-before-last-letter", "Sa'd", "sa d", True),
    ("shared-hyphen-in-a-word-with-digit", "Ali-Bek2", "Ali Bek2", True),
    ("shared-apostrophe-in-cyrillic", "Мар'яна", "Мар яна", True),
    ("shared-several-at-once", "Al1 01eg", "aii OLEG", True),
    ("shared-digits-of-a-year", "Ali 2026", "Ali 2027", False),
    ("shared-other-digits", "Ali 2", "Ali 7", False),
    ("shared-latin-and-cyrillic", "Oleg", "Олег", False),
    ("shared-two-for-z", "2ara", "Zara", False),
    ("shared-four-for-che", "4ингиз", "Чингиз", False),
    ("shared-arabic-and-persian-five-not-six", "علي\u0665", "علي\u06f6", False),
    ("shared-teh-marbuta-is-not-heh", "فاطمة", "فاطمه", False),
    ("shared-space-is-a-letter-apart", "Анна Мария", "Аннамария", False),
    ("shared-hyphen-is-not-nothing", "Анна-Мария", "Аннамария", False),
    ("shared-mark-differs", "Алена", "Алёна", False),
    ("shared-short-i-is-not-i", "Айша", "Аиша", False),
    ("shared-dotted-capital-i", "İsa", "isa", False),
    ("shared-dotless-i", "ısa", "isa", False),
    ("shared-dotted-and-dotless", "İsa", "ısa", False),
    ("shared-dotless-i-first", "ılgaz", "Ilgaz", False),
    ("shared-dotless-i-inside", "Yıldız", "Yildiz", False),
    ("shared-dotless-i-last", "Tokatlı", "Tokatli", False),
    ("shared-dotless-i-before-digit", "Alı2", "Ali2", False),
    ("shared-dotless-i-before-hyphen", "Aslı-Nur", "Asli-Nur", False),
    ("shared-turkish-capitals-and-small", "IŞIK", "ışık", False),
    ("shared-dotted-capital-i-last", "ALİ", "ali", False),
    ("shared-dotted-capital-i-after-hyphen", "Ayşe-İnci", "Ayşe-inci", False),
    ("shared-dotted-capital-i-in-both-cases", "İlkay", "İLKAY", True),
    ("shared-capital-sharp-s", "STRAẞE", "straße", True),
    ("shared-sharp-s-is-not-ss", "straße", "STRASSE", False),
    ("shared-final-sigma", "Θωμάς", "ΘΩΜΆΣ", True),
    ("shared-caron-composes-in-one-case", "J\u030can", "ǰan", True),
]


def build():
    errors = []
    out_cases = []
    for c in CASES:
        text = c["input"]
        own = expect_verdict(c["own"], text, "display")
        got = ref.validate_own_name(text)
        if got != own:
            errors.append(f"{c['id']}: own {got} != expected {own}")
        if any(0xD800 <= ord(ch) <= 0xDFFF for ch in text):
            # A lone surrogate cannot be a JSON string some parsers accept (Foundation refuses
            # the whole file); give the UTF-16 code units instead.
            units = text.encode("utf-16-le", "surrogatepass")
            entry = {"id": c["id"], "input_utf16": [int.from_bytes(units[i:i + 2], "little")
                                                    for i in range(0, len(units), 2)], "own": own}
        else:
            entry = {"id": c["id"], "input": text, "own": own}
        if c["username"] is not None:
            user = expect_verdict(c["username"], text, "username")
            gotu = ref.validate_own_name(text, "username")
            if gotu != user:
                errors.append(f"{c['id']}: username {gotu} != expected {user}")
            entry["username"] = user
        inc = {"name": c["incoming"], "fallback": c["incoming"] == ""}
        if inc["fallback"]:
            inc["display_en"] = ref.fallback_label(KEY, "member", "en")
            inc["display_ru"] = ref.fallback_label(KEY, "member", "ru")
        if c["handle"] is not None:
            inc["handle"] = c["handle"]
        got_inc = ref.sanitize_incoming_name(text)
        if got_inc != c["incoming"]:
            errors.append(f"{c['id']}: incoming {got_inc!r} != expected {c['incoming']!r}")
        entry["incoming"] = inc
        if c["note"]:
            entry["note"] = c["note"]
        out_cases.append(entry)
    for w in WIRE:
        got_inc = ref.sanitize_incoming_name(bytes.fromhex(w["input_hex"]))
        if got_inc != w["incoming"]:
            errors.append(f"{w['id']}: incoming {got_inc!r} != expected {w['incoming']!r}")
        entry = {"id": w["id"], "input_hex": w["input_hex"],
                 "incoming": {"name": w["incoming"], "fallback": w["incoming"] == ""}}
        if w["note"]:
            entry["note"] = w["note"]
        out_cases.append(entry)
    display = []
    for cid, text, want in DISPLAY_TEXT:
        if ref.sanitize_display_text(text) != want:
            errors.append(f"{cid}: display {ref.sanitize_display_text(text)!r} != {want!r}")
        display.append({"id": cid, "input": text, "display": want})
    for cid, hexbytes, want in DISPLAY_TEXT_WIRE:
        if ref.sanitize_display_text(bytes.fromhex(hexbytes)) != want:
            errors.append(f"{cid}: display wire mismatch")
        display.append({"id": cid, "input_hex": hexbytes, "display": want})
    files = []
    for cid, text, want in FILE_NAMES:
        if ref.shown_file_name(text) != want:
            errors.append(f"{cid}: file name {ref.shown_file_name(text)!r} != {want!r}")
        files.append({"id": cid, "input": text, "shows": want})
    for cid, hexbytes, want in FILE_NAMES_WIRE:
        if ref.shown_file_name(bytes.fromhex(hexbytes)) != want:
            errors.append(f"{cid}: file name wire mismatch")
        files.append({"id": cid, "input_hex": hexbytes, "shows": want})
    handles = []
    for cid, text, want in HANDLES:
        if ref.incoming_handle(text) != want:
            errors.append(f"{cid}: handle {ref.incoming_handle(text)!r} != {want!r}")
        handles.append({"id": cid, "handle": text, "result": want})
    shared = []
    for cid, one, other, same in SHARED_NAMES:
        for name in (one, other):
            if ref.sanitize_incoming_name(name) != name:
                errors.append(f"{cid}: {name!r} is not a cleaned name")
        if (ref.shared_name_key(one) == ref.shared_name_key(other)) != same:
            errors.append(f"{cid}: {ref.shared_name_key(one)!r} and {ref.shared_name_key(other)!r}, expected "
                          f"{'one key' if same else 'two keys'}")
        shared.append({"id": cid, "names": [one, other], "same": same})
    return errors, {
        "contract_version": ref.CONTRACT_VERSION,
        "unicode_version": ref.UNICODE_VERSION,
        "limits": {"max_code_points": ref.MAX_CODE_POINTS, "max_utf8_bytes": ref.MAX_UTF8_BYTES,
                   "max_marks_per_letter": ref.MAX_MARKS_PER_LETTER},
        "fallback_public_key": KEY,
        "fallback_role_in_cases": "member",
        "how_to_read": {
            "input / input_hex / input_utf16": "a string; raw Tox bytes (only 'incoming' applies); or UTF-16 code "
                                               "units of a string JSON cannot carry (a lone surrogate)",
            "own": "validate_own_name(input, 'display'); 'normalized' is what is sent to Tox",
            "username": "validate_own_name(input, 'username') where given",
            "incoming.name": "sanitize_incoming_name(input); '' means the fallback label is shown",
            "incoming.handle": "mention_handle(incoming.name, fallback_public_key)",
            "shared_name_cases": "two cleaned names of one list: 'same' is whether their shared_name_key is one (§5.5)",
            "file_name_cases": "shown_file_name(input): the name a file's entry shows and its screen reader says; '' "
                               "means the file has none and the client's word File stands in its place (§8)",
            "messages": "inserted values are wrapped in U+2068 ... U+2069 (bidi isolation)",
        },
        "cases": out_cases,
        "display_text_cases": display,
        "file_name_cases": files,
        "handle_cases": handles,
        "shared_name_cases": shared,
    }


def dumps_readable(doc) -> str:
    """JSON with letters as they are, but every invisible/space/control code point escaped."""
    text = json.dumps(doc, ensure_ascii=False, indent=1)
    out = []
    for ch in text:
        cp = ord(ch)
        if ch in "\n " or cp < 0x20:
            out.append(ch)
            continue
        cls = ref.classify(cp)
        if cls in (ref.INVISIBLE, ref.UNSUPPORTED, ref.WHITESPACE) or cp in ref.BIDI_CONTROLS \
                or 0xD800 <= cp <= 0xDFFF:
            if cp > 0xFFFF:
                v = cp - 0x10000
                out.append(f"\\u{0xD800 + (v >> 10):04x}\\u{0xDC00 + (v & 0x3FF):04x}")
            else:
                out.append(f"\\u{cp:04x}")
        else:
            out.append(ch)
    return "".join(out) + "\n"


def main():
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parent / "name_vectors.json"
    errors, doc = build()
    for e in errors:
        print("MISMATCH", e)
    if errors:
        print(f"{len(errors)} mismatches; {target} not written")
        return 1
    text = dumps_readable(doc)
    if json.loads(text) != doc:
        print("escaping changed the document")
        return 1
    target.write_text(text, encoding="utf-8", errors="surrogatepass")
    counts = {kind: len(doc[kind]) for kind in ("cases", "display_text_cases", "file_name_cases", "handle_cases",
                                                "shared_name_cases")}
    print(", ".join(f"{count} {kind}" for kind, count in counts.items()) + f" ({sum(counts.values())} total) -> {target}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
