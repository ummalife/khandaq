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

#include "airbubble.h"

#include <QFont>
#include <QFontInfo>
#include <QString>
#include <QVector>

#include <algorithm>
#include <cmath>
#include <iterator>

using AirTokens::Color;
namespace Radius = AirTokens::Radius;
namespace Size = AirTokens::Size;
namespace Space = AirTokens::Space;

namespace AirBubble {

Inks inksOf(Fill fill)
{
    const Inks other{Color::BubbleOther,     Color::BubbleOtherSelected, Color::BubbleOtherPlate,
                     Color::BubbleOtherInk,  Color::BubbleOtherMeta,     Color::BubbleOtherLink,
                     Color::MarkSeen,        Color::Transit,             Color::Danger};
    switch (fill) {
    case Fill::Own:
        return {Color::BubbleOwn,     Color::BubbleOwnSelected, Color::BubbleOwnPlate,
                Color::BubbleOwnInk,  Color::BubbleOwnMeta,     Color::BubbleOwnLink,
                Color::MarkSeen,      Color::Transit,           Color::Danger};
    case Fill::Mention:
    case Fill::Private: {
        Inks inks = other;
        inks.fill = fill == Fill::Mention ? Color::Selected : Color::PrivateSoft;
        inks.plate = Color::BubbleOther;
        return inks;
    }
    case Fill::Other:
        break;
    }
    return other;
}

Inks mediaInks()
{
    return {Color::MediaShade, Color::MediaShade, Color::MediaShade,
            Color::FixedWhite, Color::FixedWhite, Color::FixedWhite,
            Color::MediaSeen,  Color::MediaTransit, Color::MediaDanger};
}

Inks serviceInks()
{
    return {Color::ServicePlate, Color::ServicePlate, Color::ServicePlate,
            Color::Ink,          Color::Ink2,         Color::Ink2,
            Color::MarkSeen,     Color::Transit,      Color::Danger};
}

Corners::Corners(qreal atTopLeft, qreal atTopRight, qreal atBottomRight, qreal atBottomLeft)
    : topLeft{atTopLeft}
    , topRight{atTopRight}
    , bottomRight{atBottomRight}
    , bottomLeft{atBottomLeft}
{
}

bool Corners::operator==(const Corners& other) const
{
    return qFuzzyCompare(1.0 + topLeft, 1.0 + other.topLeft)
           && qFuzzyCompare(1.0 + topRight, 1.0 + other.topRight)
           && qFuzzyCompare(1.0 + bottomRight, 1.0 + other.bottomRight)
           && qFuzzyCompare(1.0 + bottomLeft, 1.0 + other.bottomLeft);
}

bool Corners::operator!=(const Corners& other) const
{
    return !(*this == other);
}

namespace {
/** Whether below goes on the run of above, the two right one under the other. */
bool goesOn(const RunEntry& above, const RunEntry& below)
{
    return above.stands == Stands::Bubble && below.stands == Stands::Bubble && !above.alone
           && !below.alone && above.own == below.own && !Air::startsRun(below.key, &above.key);
}
} // namespace

Place placeOf(const RunEntry& entry, const RunEntry* above, const RunEntry* below,
              bool rightToLeft)
{
    Place place;
    place.joinsAbove = above && goesOn(*above, entry);
    place.joinsBelow = below && goesOn(entry, *below);
    if (above) {
        place.gapAbove = gapBetween(above->stands, entry.stands, place.joinsAbove);
    }
    place.corners = sameCorners(Radius::bubble);
    // The author's side: the end edge for ours, the start edge for theirs. The end edge is the
    // right one in a left-to-right interface.
    const bool onTheRight = entry.own != rightToLeft;
    const qreal top = place.joinsAbove ? Radius::bubbleInner : Radius::bubble;
    const qreal bottom = place.joinsBelow ? Radius::bubbleInner : Radius::bubble;
    if (onTheRight) {
        place.corners.topRight = top;
        place.corners.bottomRight = bottom;
    } else {
        place.corners.topLeft = top;
        place.corners.bottomLeft = bottom;
    }
    return place;
}

int gapBetween(Stands above, Stands below, bool oneRun)
{
    if (above == Stands::Bubble && below == Stands::Bubble) {
        return oneRun ? Space::s2 : Space::s8;
    }
    return above == Stands::Service && below == Stands::Service ? Space::s2 : Space::s8;
}

Corners sameCorners(qreal radius)
{
    return {radius, radius, radius, radius};
}

Corners fitted(const Corners& corners, const QSizeF& size)
{
    const qreal most = qMax(0.0, qMin(size.width(), size.height()) / 2);
    return {qMin(corners.topLeft, most), qMin(corners.topRight, most),
            qMin(corners.bottomRight, most), qMin(corners.bottomLeft, most)};
}

QPainterPath pathOf(const QRectF& box, const Corners& corners)
{
    const Corners radii = fitted(corners, box.size());
    QPainterPath path;
    path.moveTo(box.left() + radii.topLeft, box.top());
    path.lineTo(box.right() - radii.topRight, box.top());
    if (radii.topRight > 0) {
        path.arcTo(QRectF(box.right() - 2 * radii.topRight, box.top(), 2 * radii.topRight,
                          2 * radii.topRight),
                   90, -90);
    }
    path.lineTo(box.right(), box.bottom() - radii.bottomRight);
    if (radii.bottomRight > 0) {
        path.arcTo(QRectF(box.right() - 2 * radii.bottomRight,
                          box.bottom() - 2 * radii.bottomRight, 2 * radii.bottomRight,
                          2 * radii.bottomRight),
                   0, -90);
    }
    path.lineTo(box.left() + radii.bottomLeft, box.bottom());
    if (radii.bottomLeft > 0) {
        path.arcTo(QRectF(box.left(), box.bottom() - 2 * radii.bottomLeft, 2 * radii.bottomLeft,
                          2 * radii.bottomLeft),
                   270, -90);
    }
    path.lineTo(box.left(), box.top() + radii.topLeft);
    if (radii.topLeft > 0) {
        path.arcTo(QRectF(box.left(), box.top(), 2 * radii.topLeft, 2 * radii.topLeft), 180, -90);
    }
    path.closeSubpath();
    return path;
}

Column columnOf(qreal logWidth)
{
    // KHANDAQ (inbox #138, owner 04.12.2026): the whole log, however wide, as in Telegram. A column
    // of at most 760 in the middle of a wide window put both sides of a conversation in the middle.
    Column column;
    column.width = qMax(0.0, logWidth);
    return column;
}

qreal scaleOf(const QFont& message, const QFont& standard)
{
    const qreal size = QFontInfo(message).pointSizeF();
    const qreal standardSize = QFontInfo(standard).pointSizeF();
    return size > 0 && standardSize > 0 ? size / standardSize : 1.0;
}

qreal widestOf(qreal column, qreal scale, qreal tile)
{
    const qreal measure = qRound(Size::bubbleMeasure * scale);
    const qreal widest = qMin(std::floor(column * 4 / 5), measure);
    return qMax(0.0, qMin(widest, column - 2 * Space::s16 - tile));
}

qreal tileRoom()
{
    return Size::tileCompact + Space::s8;
}

Fit fitText(qreal natural, qreal lastLine, bool runsWithInterface, qreal metaWidth,
            qreal innerMost)
{
    Fit fit;
    const qreal shared = metaWidth > 0 ? lastLine + Space::s8 + metaWidth : lastLine;
    fit.metaShares = runsWithInterface && shared <= innerMost;
    fit.inner = qMin(innerMost, qMax(natural, fit.metaShares ? shared : metaWidth));
    return fit;
}

Fit fitBody(qreal natural, qreal metaWidth, qreal innerMost)
{
    return fitText(natural, natural, true, metaWidth, innerMost);
}

namespace {
/** The most one of ours rises as it comes out of the field. */
constexpr qreal mostRise = 64;
} // namespace

qreal riseOf(bool own, qreal height, qreal gapToField)
{
    return own ? qBound(0.0, height + gapToField, mostRise) : Space::s8;
}

qreal logRiseOf(bool own, qreal scrolled, qreal rise)
{
    return own ? qBound(0.0, scrolled, rise) : 0.0;
}

namespace {
struct Range
{
    uint first;
    uint last;
};

/** The emoji from U+1F000 on, the skin tones and the letters of flags aside. */
constexpr Range pictographs[] = {
    {0x1F004, 0x1F004}, {0x1F0CF, 0x1F0CF}, {0x1F170, 0x1F171}, {0x1F17E, 0x1F17F},
    {0x1F18E, 0x1F18E}, {0x1F191, 0x1F19A}, {0x1F201, 0x1F202}, {0x1F21A, 0x1F21A},
    {0x1F22F, 0x1F22F}, {0x1F232, 0x1F23A}, {0x1F250, 0x1F251}, {0x1F300, 0x1F3FA},
    {0x1F400, 0x1F64F}, {0x1F680, 0x1F6FF}, {0x1F7E0, 0x1F7EB}, {0x1F7F0, 0x1F7F0},
    {0x1F90C, 0x1F9FF}, {0x1FA70, 0x1FAFF},
};

/**
 * The symbols of the BMP that are emoji. Those of the symbols and dingbats a text may carry without
 * U+FE0F, as the pack draws them as pictures then too; the rest of them are signs until it asks for
 * an emoji.
 */
constexpr Range symbols[] = {
    {0x231A, 0x231B}, {0x23E9, 0x23F3}, {0x23F8, 0x23FA}, {0x25FD, 0x25FE}, {0x2600, 0x2604},
    {0x260E, 0x260E}, {0x2611, 0x2611}, {0x2614, 0x2615}, {0x2618, 0x2618}, {0x261D, 0x261D},
    {0x2620, 0x2620}, {0x2622, 0x2623}, {0x2626, 0x2626}, {0x262A, 0x262A}, {0x262E, 0x262F},
    {0x2638, 0x263A}, {0x2640, 0x2640}, {0x2642, 0x2642}, {0x2648, 0x2653}, {0x265F, 0x2660},
    {0x2663, 0x2663}, {0x2665, 0x2666}, {0x2668, 0x2668}, {0x267B, 0x267B}, {0x267E, 0x267F},
    {0x2692, 0x2697}, {0x2699, 0x2699}, {0x269B, 0x269C}, {0x26A0, 0x26A1}, {0x26A7, 0x26A7},
    {0x26AA, 0x26AB}, {0x26B0, 0x26B1}, {0x26BD, 0x26BE}, {0x26C4, 0x26C5}, {0x26C8, 0x26C8},
    {0x26CE, 0x26CF}, {0x26D1, 0x26D1}, {0x26D3, 0x26D4}, {0x26E9, 0x26EA}, {0x26F0, 0x26F5},
    {0x26F7, 0x26FA}, {0x26FD, 0x26FD}, {0x2702, 0x2702}, {0x2705, 0x2705}, {0x2708, 0x270D},
    {0x270F, 0x270F}, {0x2712, 0x2712}, {0x2714, 0x2714}, {0x2716, 0x2716}, {0x271D, 0x271D},
    {0x2721, 0x2721}, {0x2728, 0x2728}, {0x2733, 0x2734}, {0x2744, 0x2744}, {0x2747, 0x2747},
    {0x274C, 0x274C}, {0x274E, 0x274E}, {0x2753, 0x2755}, {0x2757, 0x2757}, {0x2763, 0x2764},
    {0x2795, 0x2797}, {0x27A1, 0x27A1}, {0x27B0, 0x27B0}, {0x27BF, 0x27BF}, {0x2B1B, 0x2B1C},
    {0x2B50, 0x2B50}, {0x2B55, 0x2B55},
};

/** The signs that are emoji only with U+FE0F after them. */
constexpr Range signs[] = {
    {0x00A9, 0x00A9}, {0x00AE, 0x00AE}, {0x203C, 0x203C}, {0x2049, 0x2049}, {0x2122, 0x2122},
    {0x2139, 0x2139}, {0x2194, 0x2199}, {0x21A9, 0x21AA}, {0x2328, 0x2328}, {0x23CF, 0x23CF},
    {0x24C2, 0x24C2}, {0x25AA, 0x25AB}, {0x25B6, 0x25B6}, {0x25C0, 0x25C0}, {0x25FB, 0x25FC},
    {0x2934, 0x2935}, {0x2B05, 0x2B07}, {0x3030, 0x3030}, {0x303D, 0x303D}, {0x3297, 0x3297},
    {0x3299, 0x3299},
};

constexpr uint joiner = 0x200D;
constexpr uint asText = 0xFE0E;
constexpr uint asEmoji = 0xFE0F;
constexpr uint keycap = 0x20E3;

template <typename Ranges>
bool inRanges(const Ranges& ranges, uint codePoint)
{
    return std::any_of(std::begin(ranges), std::end(ranges), [codePoint](const Range& range) {
        return codePoint >= range.first && codePoint <= range.last;
    });
}

bool isSkinTone(uint codePoint)
{
    return codePoint >= 0x1F3FB && codePoint <= 0x1F3FF;
}

bool isFlagLetter(uint codePoint)
{
    return codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF;
}

bool isTag(uint codePoint)
{
    return codePoint >= 0xE0020 && codePoint <= 0xE007F;
}

bool isKeycapBase(uint codePoint)
{
    return (codePoint >= '0' && codePoint <= '9') || codePoint == '#' || codePoint == '*';
}

/**
 * Where the emoji element of points that starts at start ends: the emoji, and its presentation, its
 * skin tone or the tags of a subdivision flag. start when no emoji starts there.
 */
int elementEnd(const QVector<uint>& points, int start)
{
    const uint first = points.value(start);
    const uint next = points.value(start + 1);
    const bool emoji = inRanges(pictographs, first) || inRanges(symbols, first)
                       || (inRanges(signs, first) && next == asEmoji);
    if (!emoji || next == asText) {
        return start;
    }
    int end = start + 1;
    while (points.value(end) == asEmoji || isSkinTone(points.value(end))
           || isTag(points.value(end))) {
        ++end;
    }
    return end;
}

/**
 * Where the emoji of points that starts at start ends: a flag, a keycap, or an emoji with those
 * joined to it. start when no emoji starts there. Read by the code points, as the pack reads them
 * (SmileyPack): Qt 5.12 has the cluster rules of Unicode 10 and ends one at a joiner before an
 * emoji newer than those.
 */
int clusterEnd(const QVector<uint>& points, int start)
{
    const uint first = points.value(start);
    if (isFlagLetter(first)) {
        return isFlagLetter(points.value(start + 1)) ? start + 2 : start;
    }
    if (isKeycapBase(first)) {
        const int mark = points.value(start + 1) == asEmoji ? start + 2 : start + 1;
        return points.value(mark) == keycap ? mark + 1 : start;
    }
    int end = elementEnd(points, start);
    while (end > start && points.value(end) == joiner) {
        const int next = elementEnd(points, end + 1);
        if (next == end + 1) {
            // A joiner with nothing to join: not an emoji and nothing else.
            return start;
        }
        end = next;
    }
    return end;
}
} // namespace

int largeEmojiCount(const QString& words)
{
    constexpr int most = 3;
    const QString text = words.trimmed();
    // The longest emoji there are (a family of four with skin tones) are a dozen code points: a
    // text much longer than three of them is none, without looking at it.
    constexpr int longest = 96;
    if (text.isEmpty() || text.size() > longest) {
        return 0;
    }
    const QVector<uint> points = text.toUcs4();
    int count = 0;
    int at = 0;
    while (at < points.size()) {
        const int end = clusterEnd(points, at);
        if (end == at || ++count > most) {
            return 0;
        }
        at = end;
    }
    return count;
}

} // namespace AirBubble
