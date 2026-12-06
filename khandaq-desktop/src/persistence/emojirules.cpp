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

#include "emojirules.h"
#include "emojirulestables.h"

#include <algorithm>

namespace {

constexpr uint VS15 = 0xFE0E;
constexpr uint VS16 = 0xFE0F;
constexpr uint ZWJ = 0x200D;
constexpr uint KEYCAP = 0x20E3;

bool isSkinTone(uint point)
{
    return point >= 0x1F3FB && point <= 0x1F3FF;
}

bool isTag(uint point)
{
    return point >= 0xE0020 && point <= 0xE007F;
}

bool isRegionalIndicator(uint point)
{
    return point >= 0x1F1E6 && point <= 0x1F1FF;
}

bool isExtender(uint point)
{
    return point == VS15 || point == VS16 || point == KEYCAP || isSkinTone(point) || isTag(point);
}

/**
 * @brief U+00A9, U+00AE, U+203C to U+3299 without U+20D0 to U+20FF, and U+1F000 to U+1FAFF without the skin tones
 * and the regional indicators
 */
bool isMember(uint point)
{
    if (point == 0x00A9 || point == 0x00AE) {
        return true;
    }
    if (point >= 0x203C && point <= 0x3299) {
        return !(point >= 0x20D0 && point <= 0x20FF);
    }
    if (point >= 0x1F000 && point <= 0x1FAFF) {
        return !isSkinTone(point) && !isRegionalIndicator(point);
    }
    return false;
}

bool isKeycapBase(uint point)
{
    return (point >= '0' && point <= '9') || point == '#' || point == '*';
}

int skipExtenders(const QVector<uint>& points, int position)
{
    while (position < points.size() && isExtender(points.at(position))) {
        ++position;
    }
    return position;
}

template <size_t N>
bool inRanges(uint point, const uint32_t (&ranges)[N])
{
    int low = 0;
    int high = static_cast<int>(N / 2) - 1;
    while (low <= high) {
        const int middle = (low + high) / 2;
        if (point < ranges[2 * middle]) {
            high = middle - 1;
        } else if (point > ranges[2 * middle + 1]) {
            low = middle + 1;
        } else {
            return true;
        }
    }
    return false;
}

/** @brief Whether the bare unit contains one of the sequences of the table, each ended by a 0 */
template <size_t N>
bool containsAny(const QVector<uint>& plain, const uint32_t (&sequences)[N])
{
    size_t first = 0;
    while (first < N) {
        size_t last = first;
        while (last < N && sequences[last] != 0) {
            ++last;
        }
        const auto length = static_cast<int>(last - first);
        for (int start = 0; length > 0 && start + length <= plain.size(); ++start) {
            if (std::equal(sequences + first, sequences + last, plain.cbegin() + start)) {
                return true;
            }
        }
        first = last + 1;
    }
    return false;
}

QVector<uint> bare(const QVector<uint>& points, int start, int end)
{
    QVector<uint> out;
    out.reserve(end - start);
    for (int k = start; k < end; ++k) {
        const uint point = points.at(k);
        if (point != VS15 && point != VS16 && !isSkinTone(point)) {
            out.append(point);
        }
    }
    return out;
}

EmojiRules::Kind classifyPoints(const QVector<uint>& points, int start, int end)
{
    const QVector<uint> plain = bare(points, start, end);
    const auto removed = [](uint point) { return inRanges(point, EmojiRulesTables::REMOVED_RANGES); };
    const auto living = [](uint point) { return inRanges(point, EmojiRulesTables::LIVING_RANGES); };
    if (std::any_of(plain.cbegin(), plain.cend(), removed)
        || containsAny(plain, EmojiRulesTables::REMOVED_SEQUENCES)) {
        return EmojiRules::Kind::Removed;
    }
    if (std::any_of(plain.cbegin(), plain.cend(), living)
        || containsAny(plain, EmojiRulesTables::LIVING_SEQUENCES)) {
        return EmojiRules::Kind::Living;
    }
    return EmojiRules::Kind::Shown;
}

bool hidden(const QVector<uint>& points, const QPair<int, int>& unit, bool hideLiving)
{
    const EmojiRules::Kind kind = classifyPoints(points, unit.first, unit.second);
    return kind == EmojiRules::Kind::Removed || (hideLiving && kind == EmojiRules::Kind::Living);
}

QVector<uint> pointsOf(const QString& text)
{
    // QVector<uint> on Qt 5, QList<uint> (the same type) on Qt 6.
    return text.toUcs4();
}

QString textOf(const QVector<uint>& points, int start, int end)
{
    return QString::fromUcs4(points.constData() + start, end - start);
}

/** @brief Whether no code point of the text can start or be an emoji: nothing below U+00A9 is one, but a keycap */
bool plain(const QString& text)
{
    return std::all_of(text.cbegin(), text.cend(), [](QChar unit) { return unit.unicode() < 0xA9; });
}

bool isBlankPoint(uint point)
{
    switch (point) {
    case 0x0009:
    case 0x000A:
    case 0x000B:
    case 0x000C:
    case 0x000D:
    case 0x0020:
    case 0x0085:
    case 0x00A0:
    case 0x1680:
    case 0x2028:
    case 0x2029:
    case 0x202F:
    case 0x205F:
    case 0x2060:
    case 0x3000:
    case VS15:
    case VS16:
    case 0xFEFF:
        return true;
    default:
        return point >= 0x2000 && point <= 0x200D;
    }
}

QString without(const QString& text, const QVector<QPair<int, int>>& ranges)
{
    if (ranges.isEmpty()) {
        return text;
    }
    QString out;
    out.reserve(text.size());
    int position = 0;
    for (const auto& range : ranges) {
        out += text.mid(position, range.first - position);
        position = range.second;
    }
    out += text.mid(position);
    return out;
}

} // namespace

namespace EmojiRules {

QString rulesSha256()
{
    return QString::fromLatin1(EmojiRulesTables::RULES_SHA256);
}

QVector<QPair<int, int>> units(const QVector<uint>& points)
{
    QVector<QPair<int, int>> out;
    int position = 0;
    while (position < points.size()) {
        const uint point = points.at(position);
        if (isRegionalIndicator(point)) {
            int end = position + 1;
            if (end < points.size() && isRegionalIndicator(points.at(end))) {
                ++end;
            }
            end = skipExtenders(points, end);
            out.append({position, end});
            position = end;
            continue;
        }
        if (isKeycapBase(point)) {
            int end = position + 1;
            if (end < points.size() && (points.at(end) == VS15 || points.at(end) == VS16)) {
                ++end;
            }
            if (end < points.size() && points.at(end) == KEYCAP) {
                out.append({position, end + 1});
                position = end + 1;
                continue;
            }
            ++position;
            continue;
        }
        if (isMember(point) || isSkinTone(point)) {
            int end = skipExtenders(points, position + 1);
            while (end + 1 < points.size() && points.at(end) == ZWJ && isMember(points.at(end + 1))) {
                end = skipExtenders(points, end + 2);
            }
            out.append({position, end});
            position = end;
            continue;
        }
        ++position;
    }
    return out;
}

QStringList unitsOf(const QString& text)
{
    const QVector<uint> points = pointsOf(text);
    QStringList out;
    for (const auto& unit : units(points)) {
        out.append(textOf(points, unit.first, unit.second));
    }
    return out;
}

Kind classify(const QString& unit)
{
    const QVector<uint> points = pointsOf(unit);
    return classifyPoints(points, 0, points.size());
}

bool offered(const QString& item, bool hideLiving)
{
    const QVector<uint> points = pointsOf(item);
    const auto list = units(points);
    return std::none_of(list.cbegin(), list.cend(),
                        [&](const QPair<int, int>& unit) { return hidden(points, unit, hideLiving); });
}

QVector<QPair<int, int>> leftOutRanges(const QString& text, bool hideLiving, bool joinSpaces)
{
    QVector<QPair<int, int>> out;
    if (plain(text)) {
        return out;
    }
    const QVector<uint> points = pointsOf(text);
    QVector<QPair<int, int>> left; // in code points
    int position = 0;
    for (const auto& unit : units(points)) {
        if (!hidden(points, unit, hideLiving)) {
            continue;
        }
        if (!left.isEmpty() && left.last().second == unit.first) {
            left.last().second = unit.second;
        } else {
            left.append(unit);
        }
        position = unit.second;
        if (!joinSpaces) {
            continue;
        }
        // Everything from the run's start on is left out, so the code point kept last is the one before it.
        QPair<int, int>& run = left.last();
        const int lastKept = run.first - 1;
        const bool nothingKept = lastKept < 0;
        if ((nothingKept || points.at(lastKept) == ' ' || points.at(lastKept) == '\n')
            && position < points.size() && points.at(position) == ' ') {
            run.second = position + 1;
            ++position;
        } else if ((position == points.size() || points.at(position) == '\n') && !nothingKept
                   && points.at(lastKept) == ' ') {
            run.first = lastKept;
            if (left.size() > 1 && left.at(left.size() - 2).second == run.first) {
                left[left.size() - 2].second = run.second;
                left.removeLast();
            }
        }
    }
    QVector<int> chars(points.size() + 1, 0);
    for (int k = 0; k < points.size(); ++k) {
        chars[k + 1] = chars.at(k) + (points.at(k) > 0xFFFF ? 2 : 1);
    }
    for (const auto& run : left) {
        out.append({chars.at(run.first), chars.at(run.second)});
    }
    return out;
}

QString drawn(const QString& text, bool hideLiving)
{
    return without(text, leftOutRanges(text, hideLiving, true));
}

bool isBlank(const QString& text)
{
    const QVector<uint> points = pointsOf(text);
    return std::all_of(points.cbegin(), points.cend(), isBlankPoint);
}

bool hiddenNote(const QString& text, bool hideLiving)
{
    return !isBlank(text) && isBlank(drawn(text, hideLiving));
}

QString typed(const QString& text)
{
    return without(text, leftOutRanges(text, false, false));
}

QStringList quickReactions(bool hideLiving)
{
    QStringList out;
    const auto& table = EmojiRulesTables::QUICK_REACTIONS;
    size_t first = 0;
    const size_t count = sizeof(table) / sizeof(table[0]);
    while (first < count) {
        size_t last = first;
        while (last < count && table[last] != 0) {
            ++last;
        }
        QVector<uint> points;
        for (size_t k = first; k < last; ++k) {
            points.append(table[k]);
        }
        const QString emoji = textOf(points, 0, points.size());
        if (offered(emoji, hideLiving)) {
            out.append(emoji);
        }
        first = last + 1;
    }
    return out;
}

} // namespace EmojiRules
