/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <QByteArray>
#include <QString>
#include <QStringList>
#include <QVariantMap>

/**
 * The name contract of docs/NAMES.md (v2), ported from the reference
 * tools/names/name_vectors_check.py. Every function here gives what the reference gives for every
 * vector of tools/names/name_vectors.json (test/model/namerules_test.cpp).
 *
 * Code points are classified by the table every client embeds (res/names/name_char_classes.json, a
 * byte-for-byte copy of tools/names/name_char_classes.json), never by QChar::category: Qt 5.12 on
 * Windows and Qt 5.15 on macOS know different Unicode versions, the table is Unicode 15.1 for all.
 * Only NFC, and the NFKC of a single styled letter, come from Qt.
 */
namespace Names {

/** The limits of a name (after NFC): what a person may type and what Tox carries. */
constexpr int maxCodePoints = 64;
constexpr int maxUtf8Bytes = 128;
constexpr int maxMarksPerLetter = 4;
/** The fallback label shows this many hex digits of the key: the last ones, upper case. */
constexpr int fallbackKeyHexChars = 6;

/** U+2068 FIRST STRONG ISOLATE and U+2069 POP DIRECTIONAL ISOLATE (isolate()). */
constexpr ushort firstStrongIsolate = 0x2068;
constexpr ushort popDirectionalIsolate = 0x2069;

/** The class of a code point (NAMES.md §2); the letters are the ones of the table. */
enum class CharClass : char
{
    Space = '_',
    WhiteSpace = 'W',
    Invisible = 'I',
    Unsupported = 'U',
    /** A decimal digit of any writing system, not a styled one. */
    Digit = 'D',
    /** Any other number: superscripts, circled numbers, Roman numerals, fractions. */
    Number = 'N',
    Punctuation = 'P',
    Symbol = 'S',
    Emoji = 'E',
    Compat = 'C',
    Letter = 'L',
    Mark = 'M',
};

CharClass classify(uint codePoint);
/** The Unicode Script of a letter, mark, digit or styled one of them; empty for any other class. */
QString scriptOf(uint codePoint);
/** The table loaded: false only when the resource is missing or broken (then nothing is a letter). */
bool tableLoaded();

enum class Kind
{
    Display,
    /** The display rule without spaces; nobody uses it today (NAMES.md §1). */
    Username,
};

/** What validateOwnName says of a name. */
struct Verdict
{
    bool valid = false;
    /** The reason when not valid: "empty", "too_long", "markup", "digit", ... (NAMES.md §3.2). */
    QString code;
    /** When valid, exactly what goes to toxcore and into storage. */
    QString normalized;
    /** "char", "word" (text), "codepoint" (for logs, "U+202E"), "remove", "max" (numbers). */
    QVariantMap params;
};

/** NAMES.md §3.1: the name a person types for themselves. */
Verdict validateOwnName(const QString& text, Kind kind = Kind::Display);
/**
 * The error of a verdict in the language of the interface (context "Names"), plain text, every
 * inserted value isolated (FSI ... PDI). Empty for a valid verdict.
 */
QString errorText(const Verdict& verdict);

/** Tox bytes to text: every byte decoded (a zero byte too), invalid UTF-8 as U+FFFD. */
QString decodeWire(const QByteArray& raw);

/** NAMES.md §5.1: a name from somebody else. Never fails; "" means the fallback label is shown. */
QString sanitizeIncomingName(const QString& raw);
QString sanitizeIncomingName(const QByteArray& raw);
/**
 * KHANDAQ (names, 01.12.2026): whether raw is the stand-in objcTox (iOS) puts in for a member it has
 * no name for, "Peer 7": no name, as on the phones; the number is not theirs. TRIfA's "-1"
 * (Android) needs nothing of its own: the rules leave nothing of it.
 */
bool isStandInName(const QString& raw);
/** sanitizeIncomingName(raw), or "" for a stand-in (isStandInName). */
QString cleanIncomingName(const QString& raw);

enum class Role
{
    /** A member of a group: "Member #A1B2C3". */
    Member,
    /** A contact: "Contact #A1B2C3". */
    Contact,
};

/** NAMES.md §5.2: shown, never stored or sent, for a name that cleans to nothing. */
QString fallbackLabel(const QString& publicKeyHex, Role role);
/** cleanIncomingName(raw), or the fallback label when that is empty. */
QString displayName(const QString& raw, const QString& publicKeyHex, Role role);
/** The " #A1B2C3" a name gets beside another member or contact of the same name (§5.5). */
QString keySuffix(const QString& publicKeyHex);

/**
 * The name the desktop shows for somebody else: cleaned, and the fallback label for a stand-in
 * (isStandInName) and a name that cleans to nothing or to a placeholder of a client that was never
 * given a name ("Khandaq", "TRIfA..."), as the short key label stood for those before (§5.2).
 */
QString shownName(const QString& raw, const QString& publicKeyHex, Role role);
/** A cleaned name some client puts in until the person names themselves. */
bool isPlaceholderName(const QString& cleanName);

/**
 * A name kept on this device by this or an older version (the history, the local store, a
 * settings file): the cleaned name it shows, "" when it stands for no name. No name is: an empty
 * one, a stand-in (isStandInName), one that cleans to nothing or to a placeholder
 * (isPlaceholderName), the key or a label older versions kept made of its digits (the first 8 or
 * 12, the last 6), and a fallback label of this key in any language that translates it. A name
 * kept with this key's suffix (keySuffix, §5.5) is cleaned without it.
 */
QString keptCleanName(const QString& kept, const QString& publicKeyHex);
/** Whether a kept name stands for no name (keptCleanName gives ""). */
bool keptNameIsNone(const QString& kept, const QString& publicKeyHex);
/**
 * What a kept name shows: the fallback label when it stands for no name, else the cleaned name,
 * with the key suffix it was kept with. A fallback label kept in any language shows in the
 * language of now, of the role it was made for. Showing a shown name again changes nothing.
 */
QString keptName(const QString& kept, const QString& publicKeyHex, Role role);
/** name without the suffix of this key, if it ends with it. */
QString withoutKeySuffix(const QString& name, const QString& publicKeyHex);
/**
 * NAMES.md §5.5: what two shown names are compared by: case folded, and what looks like a digit as
 * that digit ("0leg" and "Oleg" have one key). Only compared; never shown, kept or sent.
 */
QString sharedNameKey(const QString& name);
/**
 * NAMES.md §5.5: the names of one list (the members of a group, the contacts) as they are shown
 * together. names[i] is the shown name of the person with keys[i]; each of two or more with the
 * same sharedNameKey gets keySuffix of their key. Nobody is told apart by name.
 */
QStringList withSharedNamesMarked(const QStringList& names, const QStringList& keys);

/**
 * NAMES.md §4: the @handle of a cleaned name (a space, a hyphen and an apostrophe as "_"), or "u"
 * and the first 8 hex digits of the key.
 */
QString mentionHandle(const QString& cleanName, const QString& publicKeyHex);
/** NAMES.md §4: a handle from a received mention block, NFC; a null string when it is refused. */
QString incomingHandle(const QString& handle);

/** NAMES.md §8: a group name, topic or file name as plain one-line text without bidi controls. */
QString sanitizeDisplayText(const QString& raw);
QString sanitizeDisplayText(const QByteArray& raw);

/**
 * NAMES.md §8 (12.12.2026): a file's name as its entry shows it and a screen reader says it, the
 * display-safe name, or an empty string when the file has none and the word File stands in its
 * place: an empty name, or one with nothing before its last dot but dots and spaces (".pdf", ".",
 * "..."). ".tar.gz" and "a." are names. Vectors: file_name_cases; the reference is
 * shown_file_name.
 */
QString shownFileName(const QString& raw);
QString shownFileName(const QByteArray& raw);

/** NAMES.md §6.2: a value put into a sentence, between FSI and PDI. */
QString isolate(const QString& text);
/**
 * KHANDAQ (task 25, batch 0): a name or a label shown with the mark of a key at its end ("عضو
 * #A1B2C3", "أمينة #A1B2C3"), the mark "#A1B2C3" between FSI and PDI when the text holds a letter
 * written right to left, so that the line does not turn it into "A1B2C3#". For the screen only:
 * what goes on the wire and the vectors keep the label as fallbackLabel and keySuffix write it. Any
 * other text is given back as it is, and so is one isolated already.
 */
QString shownKeyMark(const QString& text);

/** At most maxBytes of UTF-8 of text, cut before a code point, never inside one or a pair. */
QByteArray utf8Prefix(const QString& text, int maxBytes);
/** At most maxUnits UTF-16 units of text, never between the two halves of a surrogate pair. */
QString clipUtf16(const QString& text, int maxUnits);

} // namespace Names
