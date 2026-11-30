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
#include <QVariantMap>

/**
 * The name contract of docs/NAMES.md (v1), ported from the reference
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
    Digit = 'D',
    Punctuation = 'P',
    Symbol = 'S',
    Emoji = 'E',
    Compat = 'C',
    Letter = 'L',
    Mark = 'M',
};

CharClass classify(uint codePoint);
/** The Unicode Script of a letter, mark or styled letter; empty for any other class. */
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

enum class Role
{
    /** A member of a group: "Member #A1B2C3". */
    Member,
    /** A contact: "Contact #A1B2C3". */
    Contact,
};

/** NAMES.md §5.2: shown, never stored or sent, for a name that cleans to nothing. */
QString fallbackLabel(const QString& publicKeyHex, Role role);
/** sanitizeIncomingName(raw), or the fallback label when that is empty. */
QString displayName(const QString& raw, const QString& publicKeyHex, Role role);
/** The " #A1B2C3" a name gets beside another member or contact of the same name (§5.5). */
QString keySuffix(const QString& publicKeyHex);

/**
 * The name the desktop shows for somebody else: cleaned, and the fallback label for a name that
 * cleans to nothing or to a placeholder of a client that was never given a name ("Khandaq",
 * "TRIfA..."), as the short key label stood for those before (NAMES.md §5.2).
 */
QString shownName(const QString& raw, const QString& publicKeyHex, Role role);
/** A cleaned name some client puts in until the person names themselves. */
bool isPlaceholderName(const QString& cleanName);

/** NAMES.md §4: the @handle of a cleaned name, or "u" and the first 8 hex digits of the key. */
QString mentionHandle(const QString& cleanName, const QString& publicKeyHex);
/** NAMES.md §4: a handle from a received mention block, NFC; a null string when it is refused. */
QString incomingHandle(const QString& handle);

/** NAMES.md §8: a group name, topic or file name as plain one-line text without bidi controls. */
QString sanitizeDisplayText(const QString& raw);
QString sanitizeDisplayText(const QByteArray& raw);

/** NAMES.md §6.2: a value put into a sentence, between FSI and PDI. */
QString isolate(const QString& text);

/** At most maxBytes of UTF-8 of text, cut before a code point, never inside one or a pair. */
QByteArray utf8Prefix(const QString& text, int maxBytes);
/** At most maxUnits UTF-16 units of text, never between the two halves of a surrogate pair. */
QString clipUtf16(const QString& text, int maxUnits);

} // namespace Names
