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

#include "airtextformat.h"

#include <QChar>
#include <QMap>

#include <algorithm>

namespace Air {
namespace TextFormat {
namespace {
/** The signs of the marks: never the punctuation that bounds a span. */
bool isMarkSign(uint scalar)
{
    return scalar == 0x2A || scalar == 0x2F || scalar == 0x5F || scalar == 0x7E || scalar == 0x60;
}

/** What starts a quote line (section 3.8). */
bool isQuoteSign(uint scalar)
{
    return scalar == 0x3E || scalar == 0xFF1E;
}

/** The words cut into Unicode scalars, each a cell, and what the reference marks on each. */
class Cells
{
public:
    Cells(const QString& text, const QVector<Range>& links, const QVector<Range>& mentions)
    {
        int unit = 0;
        while (unit < text.size()) {
            const QChar first = text.at(unit);
            uint value = first.unicode();
            int width = 1;
            if (first.isHighSurrogate() && unit + 1 < text.size() && text.at(unit + 1).isLowSurrogate()) {
                value = QChar::surrogateToUcs4(first, text.at(unit + 1));
                width = 2;
            }
            scalar.append(value);
            start.append(unit);
            unit += width;
        }
        units = unit;
        count = scalar.size();
        link.fill(-1, count);
        mention.fill(-1, count);
        styles.fill(0, count);
        span.fill(-1, count);
        opensSpan.fill(false, count);
        literal.fill(false, count);
        hidden.fill(false, count);
        quote.fill(false, count);
        cellOfUnit.fill(count, units + 1);
        for (int cell = 0; cell < count; ++cell) {
            cellOfUnit[start.at(cell)] = cell;
            if (scalar.at(cell) > 0xFFFF) {
                cellOfUnit[start.at(cell) + 1] = cell;
            }
        }
        mark(links, link);
        mark(mentions, mention);
    }

    /** Finds the spans, mark by mark in the order of the marks, and styles what they hold. */
    void format(bool hide)
    {
        int number = 0;
        for (const auto& markOf : marks()) {
            const QString& sign = markOf.first;
            const Style style = markOf.second;
            const int size = sign.size();
            const uint first = sign.at(0).unicode();
            int at = 0;
            while (at < count) {
                int end = -1;
                if (size == 3) {
                    end = matchBlock(at);
                } else if (size == 2) {
                    end = matchDouble(at, first);
                } else {
                    end = matchSingle(at, first);
                }
                if (end < 0) {
                    ++at;
                    continue;
                }
                if (!crosses(at, end, size)) {
                    for (int j = 0; j < size; ++j) {
                        span[at + j] = number;
                        opensSpan[at + j] = true;
                        span[end - 1 - j] = number;
                        opensSpan[end - 1 - j] = false;
                    }
                    for (int k = at; k < end; ++k) {
                        styles[k] = static_cast<std::uint8_t>(styles.at(k) | style);
                        if (hide && (k < at + size || k >= end - size)) {
                            hidden[k] = true;
                        }
                    }
                    if (style == Code) {
                        for (int k = at + size; k < end - size; ++k) {
                            literal[k] = true;
                        }
                    }
                    if (size == 3 && hide) {
                        bool holdsWords = false;
                        for (int k = at + size; k < end - size; ++k) {
                            holdsWords = holdsWords || scalar.at(k) != 0x0A;
                        }
                        if (holdsWords) {
                            // Section 4: the line breaks next to the fences go with them.
                            if (scalar.at(at + size) == 0x0A) {
                                hidden[at + size] = true;
                            }
                            if (scalar.at(end - size - 1) == 0x0A) {
                                hidden[end - size - 1] = true;
                            }
                        }
                    }
                    ++number;
                }
                at = end;
            }
        }
    }

    /** Section 3.8: a line whose first character is a quote sign outside code is a quote line, whole. */
    void markQuoteLines()
    {
        int lineStart = 0;
        for (int index = 0; index <= count; ++index) {
            if (index < count && scalar.at(index) != 0x0A) {
                continue;
            }
            if (lineStart < index && isQuoteSign(scalar.at(lineStart)) && !literal.at(lineStart)) {
                for (int k = lineStart; k < index; ++k) {
                    quote[k] = true;
                }
            }
            lineStart = index + 1;
        }
    }

    /** What the cells hold, per UTF-16 unit of the words. */
    Shown shown(const QString& text) const
    {
        Shown result;
        result.text = text;
        result.styles.fill(0, units);
        result.hidden.fill(false, units);
        result.quote.fill(false, units);
        for (int cell = 0; cell < count; ++cell) {
            const int end = cell + 1 < count ? start.at(cell + 1) : units;
            for (int unit = start.at(cell); unit < end; ++unit) {
                result.styles[unit] = styles.at(cell);
                result.hidden[unit] = hidden.at(cell);
                result.quote[unit] = quote.at(cell);
            }
        }
        return result;
    }

    int unitCount() const
    {
        return units;
    }

private:
    void mark(const QVector<Range>& ranges, QVector<int>& into) const
    {
        for (int number = 0; number < ranges.size(); ++number) {
            const Range& range = ranges.at(number);
            if (range.start < 0 || range.length <= 0 || range.start + range.length > units) {
                continue;
            }
            for (int cell = cellOfUnit.at(range.start); cell < cellOfUnit.at(range.start + range.length); ++cell) {
                into[cell] = number;
            }
        }
    }

    bool isSpace(int at) const
    {
        return span.at(at) < 0 && isWhiteSpace(scalar.at(at));
    }

    bool isMark(int at, uint sign) const
    {
        return scalar.at(at) == sign && span.at(at) < 0 && !literal.at(at) && link.at(at) < 0
               && mention.at(at) < 0;
    }

    bool boundedBefore(int at) const
    {
        if (at == 0 || isSpace(at - 1)) {
            return true;
        }
        return span.at(at - 1) < 0 && opens(scalar.at(at - 1));
    }

    bool startsEmoji(int at) const
    {
        if (isEmoji(scalar.at(at))) {
            return true;
        }
        if (scalar.at(at) > 0x7F || !keycapBases().contains(QChar(static_cast<ushort>(scalar.at(at))))) {
            return false;
        }
        int after = at + 1;
        if (after < count && scalar.at(after) == 0xFE0F) {
            ++after;
        }
        return after < count && scalar.at(after) == 0x20E3;
    }

    bool boundedAfter(int end) const
    {
        if (end == count || isSpace(end)) {
            return true;
        }
        return span.at(end) < 0 && (isPunctuation(scalar.at(end)) || startsEmoji(end));
    }

    /** A span of one mark starting at `at` (section 3.2): its end, or -1. */
    int matchSingle(int at, uint sign) const
    {
        if (!isMark(at, sign) || !boundedBefore(at)) {
            return -1;
        }
        if (at + 1 >= count || isSpace(at + 1)) {
            return -1;
        }
        for (int k = at + 1; k < count; ++k) {
            if (scalar.at(k) == 0x0A) {
                return -1;
            }
            if (isMark(k, sign)) {
                // The first mark after the opening one closes the span, or none does.
                if (k == at + 1 || isSpace(k - 1) || !boundedAfter(k + 1)) {
                    return -1;
                }
                return k + 1;
            }
        }
        return -1;
    }

    /** A span of a doubled mark starting at `at` (section 3.3): its end, or -1. */
    int matchDouble(int at, uint sign) const
    {
        if (at + 1 >= count || !isMark(at, sign) || !isMark(at + 1, sign)) {
            return -1;
        }
        if (!boundedBefore(at) || at + 2 >= count || isSpace(at + 2)) {
            return -1;
        }
        for (int k = at + 3; k < count - 1; ++k) {
            if (scalar.at(k - 1) == 0x0A) {
                return -1;
            }
            if (isMark(k, sign) && isMark(k + 1, sign) && !isSpace(k - 1) && boundedAfter(k + 2)) {
                return k + 2;
            }
        }
        return -1;
    }

    /** A code block starting at `at` (section 3.5): its end, or -1. */
    int matchBlock(int at) const
    {
        if (at + 3 >= count || !isMark(at, 0x60) || !isMark(at + 1, 0x60) || !isMark(at + 2, 0x60)
            || !boundedBefore(at)) {
            return -1;
        }
        if (scalar.at(at + 3) == 0x60) {
            return -1;
        }
        int held = 0;
        for (int k = at + 4; k < count - 2; ++k) {
            held += scalar.at(k - 1) > 0xFFFF ? 2 : 1;
            if (held > blockMax) {
                return -1;
            }
            if (isMark(k, 0x60) && isMark(k + 1, 0x60) && isMark(k + 2, 0x60) && scalar.at(k - 1) != 0x60
                && boundedAfter(k + 3)) {
                return k + 3;
            }
        }
        return -1;
    }

    /** The span would hold one mark of a span found before and not the other (section 3.4). */
    bool crosses(int at, int end, int size) const
    {
        QMap<int, int> sides;
        for (int k = at + size; k < end - size; ++k) {
            if (span.at(k) >= 0) {
                sides[span.at(k)] |= opensSpan.at(k) ? 1 : 2;
            }
        }
        return std::any_of(sides.cbegin(), sides.cend(), [](int side) { return side != 3; });
    }

    int count = 0;
    int units = 0;
    QVector<uint> scalar;
    /** The UTF-16 offset of each cell. */
    QVector<int> start;
    QVector<int> cellOfUnit;
    QVector<int> link;
    QVector<int> mention;
    QVector<std::uint8_t> styles;
    /** The span a cell is a mark of, or -1; and whether it opens it. */
    QVector<int> span;
    QVector<bool> opensSpan;
    QVector<bool> literal;
    QVector<bool> hidden;
    QVector<bool> quote;
};

bool isPunctuationCategory(QChar::Category category)
{
    switch (category) {
    case QChar::Punctuation_Connector:
    case QChar::Punctuation_Dash:
    case QChar::Punctuation_Open:
    case QChar::Punctuation_Close:
    case QChar::Punctuation_InitialQuote:
    case QChar::Punctuation_FinalQuote:
    case QChar::Punctuation_Other:
        return true;
    default:
        return false;
    }
}
} // namespace

bool Shown::any() const
{
    return std::any_of(styles.cbegin(), styles.cend(), [](std::uint8_t style) { return style != 0; })
           || hidden.contains(true) || quote.contains(true);
}

QString Shown::drawn() const
{
    QString kept;
    kept.reserve(text.size());
    for (int unit = 0; unit < text.size(); ++unit) {
        if (!hidden.at(unit)) {
            kept.append(text.at(unit));
        }
    }
    return kept;
}

Shown shown(const QString& text, const QVector<Range>& links, const QVector<Range>& mentions, Mode mode)
{
    Cells cells(text, links, mentions);
    if (mode != Mode::Off && cells.unitCount() <= wordsMax) {
        cells.format(mode == Mode::Hide);
    }
    cells.markQuoteLines();
    return cells.shown(text);
}

NameInk nameInk(bool inGroup, bool coloredNames, bool nobody)
{
    if (nobody) {
        return NameInk::Meta;
    }
    return inGroup && !coloredNames ? NameInk::Ink : NameInk::Tone;
}

const QVector<uint>& whiteSpace()
{
    // Unicode's White_Space property.
    static const QVector<uint> table{0x09,   0x0A,   0x0B,   0x0C,   0x0D,   0x20,   0x85,   0xA0,   0x1680,
                                     0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008,
                                     0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000};
    return table;
}

const QVector<QPair<uint, uint>>& emojiRanges()
{
    // The emoji that may stand right after a closing mark (section 3.1): docs/NAMES.md's tables.
    static const QVector<QPair<uint, uint>> table{
        {0x00A9, 0x00A9},   {0x00AE, 0x00AE},   {0x203C, 0x203C},   {0x2049, 0x2049},   {0x2122, 0x2122},
        {0x2139, 0x2139},   {0x2194, 0x2199},   {0x21A9, 0x21AA},   {0x231A, 0x231B},   {0x2328, 0x2328},
        {0x2388, 0x2388},   {0x23CF, 0x23CF},   {0x23E9, 0x23F3},   {0x23F8, 0x23FA},   {0x24C2, 0x24C2},
        {0x25AA, 0x25AB},   {0x25B6, 0x25B6},   {0x25C0, 0x25C0},   {0x25FB, 0x25FE},   {0x2600, 0x2605},
        {0x2607, 0x2612},   {0x2614, 0x2685},   {0x2690, 0x2705},   {0x2708, 0x2712},   {0x2714, 0x2714},
        {0x2716, 0x2716},   {0x271D, 0x271D},   {0x2721, 0x2721},   {0x2728, 0x2728},   {0x2733, 0x2734},
        {0x2744, 0x2744},   {0x2747, 0x2747},   {0x274C, 0x274C},   {0x274E, 0x274E},   {0x2753, 0x2755},
        {0x2757, 0x2757},   {0x2763, 0x2767},   {0x2795, 0x2797},   {0x27A1, 0x27A1},   {0x27B0, 0x27B0},
        {0x27BF, 0x27BF},   {0x2934, 0x2935},   {0x2B05, 0x2B07},   {0x2B1B, 0x2B1C},   {0x2B50, 0x2B50},
        {0x2B55, 0x2B55},   {0x3030, 0x3030},   {0x303D, 0x303D},   {0x3297, 0x3297},   {0x3299, 0x3299},
        {0x1F000, 0x1F0FF}, {0x1F10D, 0x1F10F}, {0x1F12F, 0x1F12F}, {0x1F16C, 0x1F171}, {0x1F17E, 0x1F17F},
        {0x1F18E, 0x1F18E}, {0x1F191, 0x1F19A}, {0x1F1AD, 0x1F1FF}, {0x1F201, 0x1F20F}, {0x1F21A, 0x1F21A},
        {0x1F22F, 0x1F22F}, {0x1F232, 0x1F23A}, {0x1F23C, 0x1F23F}, {0x1F249, 0x1F53D}, {0x1F546, 0x1F64F},
        {0x1F680, 0x1F6FF}, {0x1F774, 0x1F77F}, {0x1F7D5, 0x1F7FF}, {0x1F80C, 0x1F80F}, {0x1F848, 0x1F84F},
        {0x1F85A, 0x1F85F}, {0x1F888, 0x1F88F}, {0x1F8AE, 0x1F8FF}, {0x1F90C, 0x1F93A}, {0x1F93C, 0x1F945},
        {0x1F947, 0x1FAFF}, {0x1FC00, 0x1FFFD},
    };
    return table;
}

QString keycapBases()
{
    // A keycap: one of these, then U+FE0F or not, then U+20E3.
    return QStringLiteral("#*0123456789");
}

const QVector<QPair<QString, Style>>& marks()
{
    static const QVector<QPair<QString, Style>> table{
        {QStringLiteral("```"), Code},     {QStringLiteral("`"), Code},       {QStringLiteral("/"), Italic},
        {QStringLiteral("*"), Bold},       {QStringLiteral("_"), Underline},  {QStringLiteral("~"), Strike},
        {QStringLiteral("**"), Bold},      {QStringLiteral("//"), Italic},    {QStringLiteral("__"), Underline},
        {QStringLiteral("~~"), Strike},
    };
    return table;
}

bool isWhiteSpace(uint scalar)
{
    return whiteSpace().contains(scalar);
}

bool opens(uint scalar)
{
    if (scalar == 0x22 || scalar == 0x27) {
        return true;
    }
    const QChar::Category category = QChar::category(scalar);
    return category == QChar::Punctuation_Open || category == QChar::Punctuation_InitialQuote;
}

bool isPunctuation(uint scalar)
{
    if (isMarkSign(scalar)) {
        return false;
    }
    return isPunctuationCategory(QChar::category(scalar));
}

bool isEmoji(uint scalar)
{
    const auto& table = emojiRanges();
    return std::any_of(table.cbegin(), table.cend(), [scalar](const QPair<uint, uint>& range) {
        return scalar >= range.first && scalar <= range.second;
    });
}
} // namespace TextFormat
} // namespace Air
