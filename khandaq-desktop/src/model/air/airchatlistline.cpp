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

#include "airchatlistline.h"

#include <QChar>

#include <cstddef>

namespace Air {
namespace ChatListLine {

namespace {

/** A range of the tables below, from first to last. */
struct Span
{
    uint first;
    uint last;
};

const uint lineBreakPoints[] = {0x000A, 0x000D, 0x0085, 0x2028, 0x2029};

// clang-format off
const Span noWordSpans[] = {
    {0x0009, 0x000D}, {0x0020, 0x0020}, {0x0085, 0x0085}, {0x00A0, 0x00A0}, {0x00AD, 0x00AD},
    {0x034F, 0x034F}, {0x061C, 0x061C}, {0x115F, 0x1160}, {0x1680, 0x1680}, {0x17B4, 0x17B5},
    {0x180B, 0x180F}, {0x2000, 0x200F}, {0x2028, 0x202F}, {0x205F, 0x206F}, {0x2800, 0x2800},
    {0x3000, 0x3000}, {0x3164, 0x3164}, {0xFE00, 0xFE0F}, {0xFEFF, 0xFEFF}, {0xFFA0, 0xFFA0},
    {0xFFF0, 0xFFF8}, {0x1BCA0, 0x1BCA3}, {0x1D173, 0x1D17A}, {0xE0000, 0xE0FFF},
};

const Span joiningSpans[] = {
    {0x034F, 0x034F}, {0x17B4, 0x17B5}, {0x180B, 0x180D}, {0x180F, 0x180F}, {0x200C, 0x200D},
    {0xFE00, 0xFE0F}, {0xE0020, 0xE007F}, {0xE0100, 0xE01EF},
};

const Span directionSpans[] = {
    {0x061C, 0x061C}, {0x200E, 0x200F}, {0x202A, 0x202E}, {0x2066, 0x2069},
};
// clang-format on

template <std::size_t count>
bool in(const Span (&spans)[count], uint point)
{
    for (const Span& span : spans) {
        if (point >= span.first && point <= span.last) {
            return true;
        }
    }
    return false;
}

template <std::size_t count>
QVector<Range> rangesOf(const Span (&spans)[count])
{
    QVector<Range> ranges;
    ranges.reserve(static_cast<int>(count));
    for (const Span& span : spans) {
        ranges.append(Range(span.first, span.last));
    }
    return ranges;
}

bool isLineBreak(ushort unit)
{
    for (const uint point : lineBreakPoints) {
        if (unit == point) {
            return true;
        }
    }
    return false;
}

/** The code units of the code point that starts at at: two for a pair of surrogates, else one. */
int unitsAt(const QString& text, int at)
{
    const bool pair =
        text.at(at).isHighSurrogate() && at + 1 < text.size() && text.at(at + 1).isLowSurrogate();
    return pair ? 2 : 1;
}

/** The code point that starts at at; a lone surrogate as it is. */
uint pointAt(const QString& text, int at)
{
    return unitsAt(text, at) == 2 ? QChar::surrogateToUcs4(text.at(at), text.at(at + 1))
                                  : text.at(at).unicode();
}

} // namespace

QVector<uint> lineBreaks()
{
    QVector<uint> points;
    for (const uint point : lineBreakPoints) {
        points.append(point);
    }
    return points;
}

QVector<Range> noWords()
{
    return rangesOf(noWordSpans);
}

QVector<Range> joining()
{
    return rangesOf(joiningSpans);
}

QVector<Range> direction()
{
    return rangesOf(directionSpans);
}

bool isNoWord(uint point)
{
    // The printable ASCII, most of what a text holds, at once.
    if (point > 0x0020 && point < 0x007F) {
        return false;
    }
    return in(noWordSpans, point);
}

QString words(const QString& text)
{
    // Rule 1: each line break is a space, CR LF one; all of them are single code units.
    QString line;
    line.reserve(text.size());
    for (int at = 0; at < text.size(); ++at) {
        const ushort unit = text.at(at).unicode();
        if (unit == 0x000D && at + 1 < text.size() && text.at(at + 1).unicode() == 0x000A) {
            // The line feed after it is the space of the two.
            continue;
        }
        line.append(isLineBreak(unit) ? QChar(QLatin1Char(' ')) : text.at(at));
    }
    // The first word and the end of the last one, in code units.
    int start = -1;
    int end = -1;
    for (int at = 0; at < line.size();) {
        const int units = unitsAt(line, at);
        if (!isNoWord(pointAt(line, at))) {
            if (start < 0) {
                start = at;
            }
            end = at + units;
        }
        at += units;
    }
    if (start < 0) {
        return QString();
    }
    // Rule 4: the joining points right after the last word are part of it.
    while (end < line.size() && in(joiningSpans, pointAt(line, end))) {
        end += unitsAt(line, end);
    }
    // And the marks of direction at the ends stay in their order, each of them one code unit.
    QString shown;
    shown.reserve(line.size());
    for (int at = 0; at < start; ++at) {
        if (in(directionSpans, line.at(at).unicode())) {
            shown.append(line.at(at));
        }
    }
    shown.append(line.mid(start, end - start));
    for (int at = end; at < line.size(); ++at) {
        if (in(directionSpans, line.at(at).unicode())) {
            shown.append(line.at(at));
        }
    }
    return shown;
}

} // namespace ChatListLine
} // namespace Air
