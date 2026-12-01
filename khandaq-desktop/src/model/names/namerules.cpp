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

#include "namerules.h"

#include <QCoreApplication>
#include <QDebug>
#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QPair>
#include <QSet>
#include <QStringList>
#include <QVector>

#include <algorithm>

// The resource lives in the static library: a reference keeps it from being dropped at link time.
static void initNamesResource()
{
    Q_INIT_RESOURCE(names);
}

namespace Names {

namespace {

const char* const context = "Names";
const QString tablePath = QStringLiteral(":/names/name_char_classes.json");
const QString commonScript = QStringLiteral("Common");
const QString inheritedScript = QStringLiteral("Inherited");

using CodePoints = QVector<uint>;

struct Range
{
    uint first;
    uint last;
    CharClass charClass;
    int script; // index into Table::scripts, -1 for none
};

struct Table
{
    QVector<Range> ranges;
    QStringList scripts;
    bool loaded = false;
};

bool knownClass(const QString& name, CharClass* out)
{
    static const QString letters = QStringLiteral("_WIUDPSECLM");
    if (name.size() != 1 || !letters.contains(name.at(0))) {
        return false;
    }
    *out = static_cast<CharClass>(name.at(0).toLatin1());
    return true;
}

Table loadTable()
{
    initNamesResource();
    Table table;
    QFile file(tablePath);
    if (!file.open(QIODevice::ReadOnly)) {
        qCritical() << "Names: the class table" << tablePath << "is missing";
        return table;
    }
    const QJsonDocument document = QJsonDocument::fromJson(file.readAll());
    const QJsonArray ranges = document.object().value(QStringLiteral("ranges")).toArray();
    QHash<QString, int> scriptIndex;
    uint next = 0;
    table.ranges.reserve(ranges.size());
    for (const QJsonValue& value : ranges) {
        const QJsonArray entry = value.toArray();
        Range range;
        const double first = entry.at(0).toDouble(-1);
        const double last = entry.at(1).toDouble(-1);
        if (entry.size() != 4 || first < 0 || last < first || last > 0x10FFFF
            || static_cast<uint>(first) != next
            || !knownClass(entry.at(2).toString(), &range.charClass)) {
            qCritical() << "Names: the class table is broken at range" << table.ranges.size();
            return Table();
        }
        range.first = static_cast<uint>(first);
        range.last = static_cast<uint>(last);
        const QString script = entry.at(3).toString();
        range.script = -1;
        if (!script.isEmpty()) {
            range.script = scriptIndex.value(script, -1);
            if (range.script < 0) {
                range.script = table.scripts.size();
                scriptIndex.insert(script, range.script);
                table.scripts.append(script);
            }
        }
        table.ranges.append(range);
        next = range.last + 1;
    }
    if (next != 0x110000) {
        qCritical() << "Names: the class table does not cover every code point";
        return Table();
    }
    table.loaded = true;
    return table;
}

const Table& table()
{
    static const Table loaded = loadTable();
    return loaded;
}

const Range* rangeOf(uint codePoint)
{
    const QVector<Range>& ranges = table().ranges;
    if (ranges.isEmpty() || codePoint > 0x10FFFF) {
        return nullptr;
    }
    auto after = std::upper_bound(ranges.cbegin(), ranges.cend(), codePoint,
                                  [](uint value, const Range& range) { return value < range.first; });
    if (after == ranges.cbegin()) {
        return nullptr;
    }
    const Range& range = *(after - 1);
    return codePoint <= range.last ? &range : nullptr;
}

// ---- code points ---------------------------------------------------------------------------

/** The code points of text; a surrogate that is not half of a pair stays as itself (class U). */
CodePoints toCodePoints(const QString& text)
{
    CodePoints out;
    out.reserve(text.size());
    for (int i = 0; i < text.size(); ++i) {
        const QChar unit = text.at(i);
        if (unit.isHighSurrogate() && i + 1 < text.size() && text.at(i + 1).isLowSurrogate()) {
            out.append(QChar::surrogateToUcs4(unit, text.at(i + 1)));
            ++i;
        } else {
            out.append(unit.unicode());
        }
    }
    return out;
}

void appendCodePoint(QString* text, uint codePoint)
{
    if (QChar::requiresSurrogates(codePoint)) {
        text->append(QChar(QChar::highSurrogate(codePoint)));
        text->append(QChar(QChar::lowSurrogate(codePoint)));
    } else {
        text->append(QChar(static_cast<ushort>(codePoint)));
    }
}

QString fromCodePoints(const CodePoints& codePoints, int start = 0, int end = -1)
{
    if (end < 0) {
        end = codePoints.size();
    }
    QString text;
    text.reserve(end - start);
    for (int i = start; i < end; ++i) {
        appendCodePoint(&text, codePoints.at(i));
    }
    return text;
}

CodePoints nfc(const CodePoints& codePoints)
{
    return toCodePoints(fromCodePoints(codePoints).normalized(QString::NormalizationForm_C));
}

int utf8Length(uint codePoint)
{
    if (codePoint < 0x80) {
        return 1;
    }
    if (codePoint < 0x800) {
        return 2;
    }
    if (codePoint < 0x10000) {
        return 3;
    }
    return 4;
}

int utf8Length(const CodePoints& codePoints)
{
    int size = 0;
    for (uint codePoint : codePoints) {
        size += utf8Length(codePoint);
    }
    return size;
}

QString codePointLabel(uint codePoint)
{
    return QStringLiteral("U+%1").arg(codePoint, 4, 16, QLatin1Char('0')).toUpper();
}

// ---- scripts --------------------------------------------------------------------------------

bool isNeutral(const QString& script)
{
    return script == commonScript || script == inheritedScript;
}

/** The scripts one word may combine, in this order (UTS #39 "highly restrictive", without Latin). */
const QVector<QSet<QString>>& scriptCombos()
{
    static const QVector<QSet<QString>> combos = {
        // Japanese
        {QStringLiteral("Han"), QStringLiteral("Hiragana"), QStringLiteral("Katakana")},
        // Chinese
        {QStringLiteral("Han"), QStringLiteral("Bopomofo")},
        // Korean
        {QStringLiteral("Han"), QStringLiteral("Hangul")},
    };
    return combos;
}

bool scriptsFit(const QSet<QString>& scripts)
{
    if (scripts.size() <= 1) {
        return true;
    }
    for (const QSet<QString>& combo : scriptCombos()) {
        if (combo.contains(scripts)) {
            return true;
        }
    }
    return false;
}

/** The scripts of the code points that are not Common or Inherited. */
QSet<QString> realScripts(const CodePoints& codePoints, int start = 0, int end = -1)
{
    if (end < 0) {
        end = codePoints.size();
    }
    QSet<QString> scripts;
    for (int i = start; i < end; ++i) {
        const QString script = scriptOf(codePoints.at(i));
        if (!isNeutral(script)) {
            scripts.insert(script);
        }
    }
    return scripts;
}

/** A word as [letter + its marks, ...]; a mark with nothing before it is a cluster of its own. */
QVector<CodePoints> clusters(const CodePoints& word)
{
    QVector<CodePoints> out;
    for (uint codePoint : word) {
        if (!out.isEmpty() && classify(codePoint) == CharClass::Mark) {
            out.last().append(codePoint);
        } else {
            out.append(CodePoints{codePoint});
        }
    }
    return out;
}

// ---- own name -------------------------------------------------------------------------------

/** The characters Python's re takes for \s in a str pattern (str.isspace()). */
bool isPatternSpace(uint codePoint)
{
    return (codePoint >= 0x09 && codePoint <= 0x0D) || (codePoint >= 0x1C && codePoint <= 0x20)
           || codePoint == 0x85 || codePoint == 0xA0 || codePoint == 0x1680
           || (codePoint >= 0x2000 && codePoint <= 0x200A) || codePoint == 0x2028
           || codePoint == 0x2029 || codePoint == 0x202F || codePoint == 0x205F
           || codePoint == 0x3000;
}

bool isAsciiLetter(uint codePoint)
{
    return (codePoint >= 'A' && codePoint <= 'Z') || (codePoint >= 'a' && codePoint <= 'z');
}

bool isAsciiDigit(uint codePoint)
{
    return codePoint >= '0' && codePoint <= '9';
}

bool isAsciiHexDigit(uint codePoint)
{
    return isAsciiDigit(codePoint) || (codePoint >= 'A' && codePoint <= 'F')
           || (codePoint >= 'a' && codePoint <= 'f');
}

/** codePoint matches the ASCII letter as (?i:...) of Python's re does (with ſ, İ and ı). */
bool matchesIgnoringCase(uint codePoint, char letter)
{
    const uint lower = static_cast<uint>(letter);
    const uint upper = lower - ('a' - 'A');
    if (codePoint == lower || codePoint == upper) {
        return true;
    }
    if (letter == 's') {
        return codePoint == 0x017F;
    }
    if (letter == 'i') {
        return codePoint == 0x0130 || codePoint == 0x0131;
    }
    return false;
}

/** An entity at text[at] == '&': &name; &#123; &#x1F; */
bool entityAt(const CodePoints& text, int at)
{
    int i = at + 1;
    if (i < text.size() && isAsciiLetter(text.at(i))) {
        ++i;
        while (i < text.size() && (isAsciiLetter(text.at(i)) || isAsciiDigit(text.at(i)))) {
            ++i;
        }
        return i < text.size() && text.at(i) == ';';
    }
    if (i >= text.size() || text.at(i) != '#') {
        return false;
    }
    ++i;
    int digits = i;
    while (digits < text.size() && isAsciiDigit(text.at(digits))) {
        ++digits;
    }
    if (digits > i && digits < text.size() && text.at(digits) == ';') {
        return true;
    }
    if (i >= text.size() || (text.at(i) != 'x' && text.at(i) != 'X')) {
        return false;
    }
    ++i;
    int hex = i;
    while (hex < text.size() && isAsciiHexDigit(text.at(hex))) {
        ++hex;
    }
    return hex > i && hex < text.size() && text.at(hex) == ';';
}

/** "javascript" or "vbscript" at text[at], any case, then spaces, then a colon. */
bool schemeAt(const CodePoints& text, int at)
{
    for (const char* word : {"javascript", "vbscript"}) {
        int i = at;
        const char* letter = word;
        while (*letter != '\0' && i < text.size() && matchesIgnoringCase(text.at(i), *letter)) {
            ++letter;
            ++i;
        }
        if (*letter != '\0') {
            continue;
        }
        while (i < text.size() && isPatternSpace(text.at(i))) {
            ++i;
        }
        if (i < text.size() && text.at(i) == ':') {
            return true;
        }
    }
    return false;
}

/** MARKUP_RE of the reference: [<>] | &entity; | (?i:javascript|vbscript)\s*: anywhere. */
bool hasMarkup(const CodePoints& text)
{
    for (int i = 0; i < text.size(); ++i) {
        const uint codePoint = text.at(i);
        if (codePoint == '<' || codePoint == '>') {
            return true;
        }
        if (codePoint == '&' && entityAt(text, i)) {
            return true;
        }
        if (schemeAt(text, i)) {
            return true;
        }
    }
    return false;
}

bool isSpaceOrWhiteSpace(uint codePoint)
{
    const CharClass charClass = classify(codePoint);
    return charClass == CharClass::Space || charClass == CharClass::WhiteSpace;
}

CodePoints trimmed(const CodePoints& text)
{
    int start = 0;
    int end = text.size();
    while (start < end && isSpaceOrWhiteSpace(text.at(start))) {
        ++start;
    }
    while (end > start && isSpaceOrWhiteSpace(text.at(end - 1))) {
        --end;
    }
    return text.mid(start, end - start);
}

Verdict failure(const QString& code, const QVariantMap& params = QVariantMap())
{
    Verdict verdict;
    verdict.valid = false;
    verdict.code = code;
    verdict.params = params;
    return verdict;
}

QVariantMap param(const QString& key, const QVariant& value)
{
    QVariantMap params;
    params.insert(key, value);
    return params;
}

/** How many code points must go from the end of text so that it fits both limits. */
int overLimit(const CodePoints& text)
{
    int codePoints = text.size();
    int size = utf8Length(text);
    int remove = 0;
    while (codePoints > maxCodePoints || size > maxUtf8Bytes) {
        size -= utf8Length(text.at(codePoints - 1));
        --codePoints;
        ++remove;
    }
    return remove;
}

// ---- a name from somebody else --------------------------------------------------------------

CodePoints fold(const CodePoints& text)
{
    const bool styled = std::any_of(text.cbegin(), text.cend(), [](uint codePoint) {
        return classify(codePoint) == CharClass::Compat;
    });
    if (!styled) {
        return text;
    }
    QString folded;
    for (uint codePoint : text) {
        if (classify(codePoint) == CharClass::Compat) {
            QString single;
            appendCodePoint(&single, codePoint);
            folded.append(single.normalized(QString::NormalizationForm_KC));
        } else {
            appendCodePoint(&folded, codePoint);
        }
    }
    return toCodePoints(folded.normalized(QString::NormalizationForm_C));
}

/** Marks only after a letter, at most maxMarksPerLetter, never the same twice in a row. */
CodePoints markRules(const CodePoints& word)
{
    CodePoints out;
    out.reserve(word.size());
    bool afterLetter = false;
    int marks = 0;
    uint lastMark = 0;
    bool hasLastMark = false;
    for (uint codePoint : word) {
        if (classify(codePoint) == CharClass::Mark) {
            if (afterLetter && marks < maxMarksPerLetter
                && !(hasLastMark && codePoint == lastMark)) {
                out.append(codePoint);
                ++marks;
                lastMark = codePoint;
                hasLastMark = true;
            }
        } else {
            out.append(codePoint);
            afterLetter = true;
            marks = 0;
            hasLastMark = false;
        }
    }
    return out;
}

/** Keeps the letters of the word's dominant script (set); drops the others with their marks. */
CodePoints filterWord(const CodePoints& word)
{
    const QVector<CodePoints> parts = clusters(word);
    QStringList scripts;
    QStringList real;
    for (const CodePoints& cluster : parts) {
        const QString script = scriptOf(cluster.first());
        scripts.append(script);
        if (!isNeutral(script)) {
            real.append(script);
        }
    }
    if (real.isEmpty()) {
        return CodePoints(); // nothing but Common letters (ー, ʼ, ـ)
    }
    if (scriptsFit(realScripts(word))) {
        return word; // letters AND marks fit, as validateOwnName checks
    }

    QVector<QSet<QString>> candidates;
    QStringList seen;
    for (const QString& script : real) {
        if (!seen.contains(script)) {
            seen.append(script);
            candidates.append(QSet<QString>{script});
        }
    }
    QSet<QString> realSet;
    for (const QString& script : real) {
        realSet.insert(script);
    }
    for (const QSet<QString>& combo : scriptCombos()) {
        if (combo.intersects(realSet)) {
            candidates.append(combo);
        }
    }

    // max() of the reference: the most letters, then the set of the first letter; the first of
    // equal scores wins.
    int best = 0;
    int bestCount = -1;
    bool bestFirst = false;
    for (int i = 0; i < candidates.size(); ++i) {
        const QSet<QString>& group = candidates.at(i);
        const int count = static_cast<int>(
            std::count_if(real.cbegin(), real.cend(),
                          [&group](const QString& script) { return group.contains(script); }));
        const bool first = group.contains(real.first());
        if (count > bestCount || (count == bestCount && first && !bestFirst)) {
            best = i;
            bestCount = count;
            bestFirst = first;
        }
    }
    const QSet<QString>& kept = candidates.at(best);

    CodePoints out;
    for (int i = 0; i < parts.size(); ++i) {
        const QString& script = scripts.at(i);
        if (!isNeutral(script) && !kept.contains(script)) {
            continue;
        }
        const CodePoints& cluster = parts.at(i);
        out.append(cluster.first());
        for (int m = 1; m < cluster.size(); ++m) {
            const QString markScript = scriptOf(cluster.at(m));
            if (isNeutral(markScript) || kept.contains(markScript)) {
                out.append(cluster.at(m));
            }
        }
    }
    return realScripts(out).isEmpty() ? CodePoints() : out;
}

/**
 * Cuts before a letter (with its marks) so that both limits hold; a cut word left without a letter
 * of a real script goes as well.
 */
CodePoints truncate(const CodePoints& text)
{
    CodePoints out;
    int size = 0;
    bool cut = false;
    for (const CodePoints& cluster : clusters(text)) {
        const int clusterSize = utf8Length(cluster);
        if (out.size() + cluster.size() > maxCodePoints || size + clusterSize > maxUtf8Bytes) {
            cut = true;
            break;
        }
        out += cluster;
        size += clusterSize;
    }
    while (!out.isEmpty() && out.last() == ' ') {
        out.removeLast();
    }
    if (cut && !out.isEmpty()) {
        int space = out.size() - 1;
        while (space >= 0 && out.at(space) != ' ') {
            --space;
        }
        if (realScripts(out, space + 1).isEmpty()) {
            out.resize(std::max(space, 0));
        }
    }
    return out;
}

CodePoints sanitize(const CodePoints& raw)
{
    const CodePoints text = fold(nfc(raw));
    QVector<CodePoints> words;
    CodePoints current;
    for (uint codePoint : text) {
        switch (classify(codePoint)) {
        case CharClass::Invisible:
        case CharClass::Unsupported:
        case CharClass::Compat:
            break;
        case CharClass::Letter:
        case CharClass::Mark:
            current.append(codePoint);
            break;
        default: // space, other White_Space, digit, punctuation, symbol, emoji
            if (!current.isEmpty()) {
                words.append(current);
                current.clear();
            }
            break;
        }
    }
    if (!current.isEmpty()) {
        words.append(current);
    }

    CodePoints joined;
    for (const CodePoints& rawWord : words) {
        CodePoints word = filterWord(markRules(rawWord));
        // NFC may reorder or compose marks the filter left: settle both rules.
        for (;;) {
            const CodePoints settled = markRules(nfc(word));
            if (settled == word) {
                break;
            }
            word = settled;
        }
        if (!word.isEmpty()) {
            if (!joined.isEmpty()) {
                joined.append(' ');
            }
            joined += word;
        }
    }
    return truncate(joined);
}

// ---- display text ---------------------------------------------------------------------------

bool isBidiControl(uint codePoint)
{
    return codePoint == 0x061C || codePoint == 0x200E || codePoint == 0x200F
           || (codePoint >= 0x202A && codePoint <= 0x202E)
           || (codePoint >= 0x2066 && codePoint <= 0x2069);
}

/** Invisible characters display text keeps: emoji sequences, Persian and Indic need them. */
bool keepsInDisplayText(uint codePoint)
{
    return codePoint == 0x200C || codePoint == 0x200D // ZWNJ, ZWJ
           || (codePoint >= 0xFE00 && codePoint <= 0xFE0F) // variation selectors
           || (codePoint >= 0xE0100 && codePoint <= 0xE01EF) // variation selectors supplement
           || (codePoint >= 0xE0020 && codePoint <= 0xE007F) // tag characters
           || codePoint == 0x180B || codePoint == 0x180C || codePoint == 0x180D
           || codePoint == 0x180F; // Mongolian free variation selectors
}

// ---- messages -------------------------------------------------------------------------------

struct TextSource
{
    const char* source;
    const char* comment;
};

struct CodeMessage
{
    const char* code;
    TextSource message;
};

// clang-format off
const CodeMessage messages[] = {
    {"empty", QT_TRANSLATE_NOOP3("Names", "Enter a name.",
        "under the name field: it is empty")},
    {"too_long", QT_TRANSLATE_NOOP3("Names", "The name is too long. Shorten it by %1 character(s).",
        "under the name field; %1 is how many characters must go")},
    {"markup", QT_TRANSLATE_NOOP3("Names", "HTML and code are not allowed in a name. Use letters only.",
        "under the name field: it has <, >, an &entity; or javascript:")},
    {"digit", QT_TRANSLATE_NOOP3("Names", "Digits are not allowed in a name: “%1”. Use letters only.",
        "under the name field; %1 is the digit")},
    {"punctuation", QT_TRANSLATE_NOOP3("Names", "Punctuation is not allowed in a name: “%1”. Use letters and spaces only.",
        "under the name field; %1 is the punctuation mark")},
    {"symbol", QT_TRANSLATE_NOOP3("Names", "Symbols are not allowed in a name: “%1”. Use letters only.",
        "under the name field; %1 is the symbol")},
    {"emoji", QT_TRANSLATE_NOOP3("Names", "Emoji are not allowed in a name. Remove them.",
        "under the name field")},
    {"space", QT_TRANSLATE_NOOP3("Names", "Separate words with a regular space only — no tabs or line breaks.",
        "under the name field: a tab, a line break or another kind of space")},
    {"double_space", QT_TRANSLATE_NOOP3("Names", "Use a single space between words.",
        "under the name field")},
    {"invisible", QT_TRANSLATE_NOOP3("Names", "The name contains invisible characters. Delete them or type the name again.",
        "under the name field")},
    {"unsupported", QT_TRANSLATE_NOOP3("Names", "The name contains an unsupported character. Type the name again.",
        "under the name field")},
    {"mark_without_letter", QT_TRANSLATE_NOOP3("Names", "An accent or vowel mark must follow a letter.",
        "under the name field")},
    {"too_many_marks", QT_TRANSLATE_NOOP3("Names", "Too many marks on one letter: keep at most %1 different ones.",
        "under the name field; %1 is a number (4)")},
    {"compat_char", QT_TRANSLATE_NOOP3("Names", "Use regular letters instead of styled ones: “%1”.",
        "under the name field; %1 is a styled letter such as a full-width or bold mathematical one")},
    {"mixed_script", QT_TRANSLATE_NOOP3("Names", "The word “%1” mixes alphabets. Type each word in one alphabet.",
        "under the name field; %1 is the word")},
    {"username_space", QT_TRANSLATE_NOOP3("Names", "A username cannot contain spaces.",
        "under a username field")},
};

const TextSource memberLabel = QT_TRANSLATE_NOOP3("Names", "Member #%1",
    "a group member whose name shows nothing; %1 is the last 6 hex digits of their key");
const TextSource contactLabel = QT_TRANSLATE_NOOP3("Names", "Contact #%1",
    "a contact whose name shows nothing; %1 is the last 6 hex digits of their key");
// clang-format on

QString translated(const TextSource& message)
{
    return QCoreApplication::translate(context, message.source, message.comment);
}

} // namespace

// ---- classes --------------------------------------------------------------------------------

CharClass classify(uint codePoint)
{
    const Range* range = rangeOf(codePoint);
    return range ? range->charClass : CharClass::Unsupported;
}

QString scriptOf(uint codePoint)
{
    const Range* range = rangeOf(codePoint);
    if (!range || range->script < 0) {
        return QString();
    }
    return table().scripts.at(range->script);
}

bool tableLoaded()
{
    return table().loaded;
}

// ---- own name -------------------------------------------------------------------------------

Verdict validateOwnName(const QString& text, Kind kind)
{
    const CodePoints name = trimmed(toCodePoints(text.normalized(QString::NormalizationForm_C)));
    if (name.isEmpty()) {
        return failure(QStringLiteral("empty"));
    }
    if (hasMarkup(name)) {
        return failure(QStringLiteral("markup"));
    }

    enum class Previous
    {
        None,
        Space,
        Letter,
        Mark,
    };
    Previous previous = Previous::None;
    int marks = 0;
    uint lastMark = 0;
    bool hasLastMark = false;
    for (uint codePoint : name) {
        QString single;
        appendCodePoint(&single, codePoint);
        switch (classify(codePoint)) {
        case CharClass::Space:
            if (kind == Kind::Username) {
                return failure(QStringLiteral("username_space"));
            }
            if (previous == Previous::Space) {
                return failure(QStringLiteral("double_space"));
            }
            previous = Previous::Space;
            break;
        case CharClass::WhiteSpace:
            return failure(QStringLiteral("space"));
        case CharClass::Invisible:
            return failure(QStringLiteral("invisible"),
                           param(QStringLiteral("codepoint"), codePointLabel(codePoint)));
        case CharClass::Unsupported:
            return failure(QStringLiteral("unsupported"),
                           param(QStringLiteral("codepoint"), codePointLabel(codePoint)));
        case CharClass::Digit:
            return failure(QStringLiteral("digit"), param(QStringLiteral("char"), single));
        case CharClass::Emoji:
            return failure(QStringLiteral("emoji"));
        case CharClass::Punctuation:
            return failure(QStringLiteral("punctuation"), param(QStringLiteral("char"), single));
        case CharClass::Symbol:
            return failure(QStringLiteral("symbol"), param(QStringLiteral("char"), single));
        case CharClass::Compat:
            return failure(QStringLiteral("compat_char"), param(QStringLiteral("char"), single));
        case CharClass::Letter:
            previous = Previous::Letter;
            marks = 0;
            hasLastMark = false;
            break;
        case CharClass::Mark:
            if (previous != Previous::Letter && previous != Previous::Mark) {
                return failure(QStringLiteral("mark_without_letter"),
                               param(QStringLiteral("codepoint"), codePointLabel(codePoint)));
            }
            if (marks >= maxMarksPerLetter || (hasLastMark && codePoint == lastMark)) {
                return failure(QStringLiteral("too_many_marks"),
                               param(QStringLiteral("max"), maxMarksPerLetter));
            }
            previous = Previous::Mark;
            ++marks;
            lastMark = codePoint;
            hasLastMark = true;
            break;
        }
    }

    int start = 0;
    while (start <= name.size()) {
        int end = start;
        while (end < name.size() && name.at(end) != ' ') {
            ++end;
        }
        const QSet<QString> real = realScripts(name, start, end);
        if (real.isEmpty()) {
            QString first;
            if (start < end) {
                appendCodePoint(&first, name.at(start));
            }
            return failure(QStringLiteral("symbol"), param(QStringLiteral("char"), first));
        }
        if (!scriptsFit(real)) {
            return failure(QStringLiteral("mixed_script"),
                           param(QStringLiteral("word"), fromCodePoints(name, start, end)));
        }
        start = end + 1;
    }

    const int remove = overLimit(name);
    if (remove > 0) {
        return failure(QStringLiteral("too_long"), param(QStringLiteral("remove"), remove));
    }
    Verdict verdict;
    verdict.valid = true;
    verdict.normalized = fromCodePoints(name);
    return verdict;
}

QString errorText(const Verdict& verdict)
{
    if (verdict.valid) {
        return QString();
    }
    for (const CodeMessage& entry : messages) {
        if (verdict.code != QLatin1String(entry.code)) {
            continue;
        }
        QString text = translated(entry.message);
        if (!text.contains(QLatin1String("%1"))) {
            return text;
        }
        for (const QString& key : {QStringLiteral("char"), QStringLiteral("word")}) {
            if (verdict.params.contains(key)) {
                return text.arg(isolate(verdict.params.value(key).toString()));
            }
        }
        for (const QString& key : {QStringLiteral("remove"), QStringLiteral("max")}) {
            if (verdict.params.contains(key)) {
                return text.arg(verdict.params.value(key).toInt());
            }
        }
        return text;
    }
    return QString();
}

// ---- a name from somebody else --------------------------------------------------------------

QString decodeWire(const QByteArray& raw)
{
    // fromUtf8(QByteArray) stops at the first zero byte: "Alice\0<b>..." would show as "Alice"
    // here and as the whole name on the phones.
    return QString::fromUtf8(raw.constData(), raw.size());
}

QString sanitizeIncomingName(const QString& raw)
{
    return fromCodePoints(sanitize(toCodePoints(raw)));
}

QString sanitizeIncomingName(const QByteArray& raw)
{
    return sanitizeIncomingName(decodeWire(raw));
}

QString fallbackLabel(const QString& publicKeyHex, Role role)
{
    const QString label = translated(role == Role::Member ? memberLabel : contactLabel);
    return label.arg(publicKeyHex.right(fallbackKeyHexChars).toUpper());
}

bool isStandInName(const QString& raw)
{
    const QString trimmed = raw.trimmed();
    const QLatin1String peer("Peer ");
    if (!trimmed.startsWith(peer) || trimmed.size() == peer.size()) {
        return false;
    }
    for (int i = peer.size(); i < trimmed.size(); ++i) {
        if (trimmed.at(i) < QLatin1Char('0') || trimmed.at(i) > QLatin1Char('9')) {
            return false;
        }
    }
    return true;
}

QString cleanIncomingName(const QString& raw)
{
    return isStandInName(raw) ? QString() : sanitizeIncomingName(raw);
}

QString displayName(const QString& raw, const QString& publicKeyHex, Role role)
{
    const QString cleaned = cleanIncomingName(raw);
    return cleaned.isEmpty() ? fallbackLabel(publicKeyHex, role) : cleaned;
}

QString keySuffix(const QString& publicKeyHex)
{
    return QStringLiteral(" #") + publicKeyHex.right(fallbackKeyHexChars).toUpper();
}

bool isPlaceholderName(const QString& cleanName)
{
    return cleanName.compare(QLatin1String("Khandaq"), Qt::CaseInsensitive) == 0
           || cleanName.startsWith(QLatin1String("TRIfA"), Qt::CaseInsensitive);
}

QString shownName(const QString& raw, const QString& publicKeyHex, Role role)
{
    const QString cleaned = cleanIncomingName(raw);
    return cleaned.isEmpty() || isPlaceholderName(cleaned) ? fallbackLabel(publicKeyHex, role)
                                                           : cleaned;
}

namespace {
/** A label older versions kept or showed for a person with no name: digits of their key. */
bool isKeyLabel(const QString& trimmed, const QString& publicKeyHex)
{
    if (publicKeyHex.isEmpty()) {
        return false;
    }
    // KHANDAQ: the whole key (SessionChatLog), its first 8 (Air::unnamedAuthorName) or 12, and
    // its last 6 (the friend label, shortPublicKeyLabel).
    const QStringList labels{publicKeyHex, publicKeyHex.left(8), publicKeyHex.left(12),
                             publicKeyHex.right(fallbackKeyHexChars)};
    for (const QString& label : labels) {
        if (trimmed.compare(label, Qt::CaseInsensitive) == 0) {
            return true;
        }
    }
    return false;
}

/**
 * KHANDAQ (names, 01.12.2026): the words of the fallback labels in the languages that translate
 * them (translations/ru.ts, ar.ts, zh_CN.ts), so that a label kept in one of them shows in the
 * language of the row it stands in now. TestNameRules checks them against the translations.
 */
const QVector<QPair<Role, QString>>& translatedLabelWords()
{
    static const QVector<QPair<Role, QString>> words = {
        {Role::Member, QStringLiteral("\u0423\u0447\u0430\u0441\u0442\u043D\u0438\u043A")},
        {Role::Contact, QStringLiteral("\u041A\u043E\u043D\u0442\u0430\u043A\u0442")},
        {Role::Member, QStringLiteral("\u0639\u0636\u0648")},
        {Role::Contact, QStringLiteral("\u062C\u0647\u0629 \u0627\u062A\u0635\u0627\u0644")},
        {Role::Member, QStringLiteral("\u6210\u5458")},
        {Role::Contact, QStringLiteral("\u8054\u7CFB\u4EBA")},
    };
    return words;
}

/**
 * Whether word is the word of a fallback label ("Member" of "Member #%1"): in English, as
 * translated now, or in a language that translates it. *role is the role of its label.
 */
bool isFallbackWord(const QString& word, Role* role)
{
    const QString marker = QStringLiteral(" #%1");
    for (const Role made : {Role::Member, Role::Contact}) {
        const TextSource& label = made == Role::Member ? memberLabel : contactLabel;
        for (const QString& text : {QString::fromUtf8(label.source), translated(label)}) {
            const int at = text.indexOf(marker);
            if (at > 0 && word == text.left(at)) {
                *role = made;
                return true;
            }
        }
    }
    for (const auto& kept : translatedLabelWords()) {
        if (word == kept.second) {
            *role = kept.first;
            return true;
        }
    }
    return false;
}

/** Splits off the suffix of this key; true when kept ends with it. */
bool splitKeySuffix(const QString& kept, const QString& publicKeyHex, QString* base)
{
    if (publicKeyHex.size() < fallbackKeyHexChars) {
        *base = kept;
        return false;
    }
    const QString suffix = keySuffix(publicKeyHex);
    if (!kept.endsWith(suffix, Qt::CaseInsensitive)) {
        *base = kept;
        return false;
    }
    *base = kept.left(kept.size() - suffix.size());
    return true;
}
} // namespace

QString keptCleanName(const QString& kept, const QString& publicKeyHex)
{
    const QString trimmed = kept.trimmed();
    if (trimmed.isEmpty() || isKeyLabel(trimmed, publicKeyHex)) {
        return QString();
    }
    QString base;
    Role made = Role::Member;
    if (splitKeySuffix(kept, publicKeyHex, &base) && isFallbackWord(base.trimmed(), &made)) {
        return QString();
    }
    const QString clean = cleanIncomingName(base);
    return isPlaceholderName(clean) ? QString() : clean;
}

bool keptNameIsNone(const QString& kept, const QString& publicKeyHex)
{
    return keptCleanName(kept, publicKeyHex).isEmpty();
}

QString keptName(const QString& kept, const QString& publicKeyHex, Role role)
{
    const QString clean = keptCleanName(kept, publicKeyHex);
    QString base;
    const bool suffixed = splitKeySuffix(kept, publicKeyHex, &base);
    if (!clean.isEmpty()) {
        return suffixed ? clean + keySuffix(publicKeyHex) : clean;
    }
    // KHANDAQ (names, 01.12.2026): a fallback label shown before is made again from the key, in
    // the language of now, as on the phones; of the role it was made for ("Contact #A1B2C3" in a
    // conversation, whatever role the reader asks for). Showing a shown name again changes nothing.
    Role made = role;
    if (suffixed && isFallbackWord(base.trimmed(), &made)) {
        return fallbackLabel(publicKeyHex, made);
    }
    return publicKeyHex.isEmpty() ? QString() : fallbackLabel(publicKeyHex, role);
}

QString withoutKeySuffix(const QString& name, const QString& publicKeyHex)
{
    QString base;
    return splitKeySuffix(name, publicKeyHex, &base) ? base : name;
}

QStringList withSharedNamesMarked(const QStringList& names, const QStringList& keys)
{
    QHash<QString, int> count;
    for (const QString& name : names) {
        ++count[name.toCaseFolded()];
    }
    QStringList shown = names;
    for (int i = 0; i < shown.size() && i < keys.size(); ++i) {
        if (count.value(shown.at(i).toCaseFolded()) > 1
            && keys.at(i).size() >= fallbackKeyHexChars) {
            shown[i] += keySuffix(keys.at(i));
        }
    }
    return shown;
}

QString mentionHandle(const QString& cleanName, const QString& publicKeyHex)
{
    if (cleanName.isEmpty()) {
        return QStringLiteral("u") + publicKeyHex.left(8).toUpper();
    }
    QString handle = cleanName;
    handle.replace(QLatin1Char(' '), QLatin1Char('_'));
    return handle;
}

QString incomingHandle(const QString& handle)
{
    const QString normalized = handle.normalized(QString::NormalizationForm_C);
    const CodePoints codePoints = toCodePoints(normalized);
    if (codePoints.isEmpty() || codePoints.size() > maxCodePoints) {
        return QString();
    }
    for (uint codePoint : codePoints) {
        const CharClass charClass = classify(codePoint);
        if (codePoint != '_' && charClass != CharClass::Letter && charClass != CharClass::Mark
            && charClass != CharClass::Digit) {
            return QString();
        }
    }
    return normalized;
}

// ---- display text ---------------------------------------------------------------------------

QString sanitizeDisplayText(const QString& raw)
{
    const CodePoints text = toCodePoints(raw.normalized(QString::NormalizationForm_C));
    CodePoints out;
    out.reserve(text.size());
    for (uint codePoint : text) {
        if (isBidiControl(codePoint)) {
            continue;
        }
        const CharClass charClass = classify(codePoint);
        if (charClass == CharClass::Space || charClass == CharClass::WhiteSpace) {
            if (!out.isEmpty() && out.last() != ' ') {
                out.append(' ');
            }
        } else if (keepsInDisplayText(codePoint)) {
            out.append(codePoint);
        } else if (charClass == CharClass::Invisible || charClass == CharClass::Unsupported) {
            continue;
        } else {
            out.append(codePoint);
        }
    }
    int start = 0;
    int end = out.size();
    while (start < end && out.at(start) == ' ') {
        ++start;
    }
    while (end > start && out.at(end - 1) == ' ') {
        --end;
    }
    return fromCodePoints(out, start, end);
}

QString sanitizeDisplayText(const QByteArray& raw)
{
    return sanitizeDisplayText(decodeWire(raw));
}

QString isolate(const QString& text)
{
    return QChar(firstStrongIsolate) + text + QChar(popDirectionalIsolate);
}

QByteArray utf8Prefix(const QString& text, int maxBytes)
{
    QByteArray bytes = text.toUtf8();
    if (maxBytes <= 0) {
        return QByteArray();
    }
    if (bytes.size() <= maxBytes) {
        return bytes;
    }
    int end = maxBytes;
    // A continuation byte (10xxxxxx) at the cut means the code point started before it.
    while (end > 0 && (static_cast<uchar>(bytes.at(end)) & 0xC0) == 0x80) {
        --end;
    }
    bytes.truncate(end);
    return bytes;
}

QString clipUtf16(const QString& text, int maxUnits)
{
    if (maxUnits <= 0) {
        return QString();
    }
    if (text.size() <= maxUnits) {
        return text;
    }
    int end = maxUnits;
    if (text.at(end - 1).isHighSurrogate() && text.at(end).isLowSurrogate()) {
        --end;
    }
    return text.left(end);
}

} // namespace Names
