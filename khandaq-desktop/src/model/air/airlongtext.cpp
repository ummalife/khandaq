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

#include "airlongtext.h"

#include <QChar>
#include <QTextBoundaryFinder>

#include <algorithm>

namespace Air {

namespace {
/** Chars after a cut that tell whether a grapheme cluster goes on past it (a ZWJ family, a flag). */
constexpr int clusterSlack = 64;
constexpr uint zeroWidthJoiner = 0x200D;
const QChar ellipsis(0x2026);

/** The code point at index i of text and the chars it takes. */
uint codePointAt(const QString& text, int i, int* length)
{
    const QChar c = text.at(i);
    if (c.isHighSurrogate() && i + 1 < text.size() && text.at(i + 1).isLowSurrogate()) {
        *length = 2;
        return QChar::surrogateToUcs4(c, text.at(i + 1));
    }
    *length = 1;
    return c.unicode();
}

bool isMark(uint codePoint)
{
    switch (QChar::category(codePoint)) {
    case QChar::Mark_NonSpacing:
    case QChar::Mark_SpacingCombining:
    case QChar::Mark_Enclosing:
        return true;
    default:
        return false;
    }
}

bool isRegionalIndicator(uint codePoint)
{
    return codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF;
}

/** A code point that belongs to the one before it: a mark, a variation selector, a skin tone, a tag. */
bool extendsCluster(uint codePoint)
{
    return isMark(codePoint) || (codePoint >= 0x1F3FB && codePoint <= 0x1F3FF)
           || (codePoint >= 0xE0020 && codePoint <= 0xE007F);
}

/**
 * Whether the code points on both sides of index i are one grapheme cluster by the rules chat text
 * needs, as the phones keep them (Android MessageSplitter.holdsTogether): CR LF, an emoji ZWJ
 * sequence, a mark, variation selector, skin tone or tag after its base, and the two regional
 * indicators of a flag.
 */
bool holdsTogether(const QString& text, int i, uint before, int regionalIndicators)
{
    if (i >= text.size()) {
        return false;
    }
    int length = 0;
    const uint after = codePointAt(text, i, &length);
    if (before == '\r' && after == '\n') {
        return true;
    }
    if (before == zeroWidthJoiner || after == zeroWidthJoiner || extendsCluster(after)) {
        return true;
    }
    return isRegionalIndicator(after) && regionalIndicators % 2 == 1;
}

/**
 * Where to cut text so that at most maxChars chars stay and every grapheme cluster stays whole
 * (Android MessageSplitter.wholeCharacterCut). When the first cluster alone is longer, the cut
 * falls between two code points, never inside a surrogate pair; text.size() when the text fits.
 */
int wholeCharacterCut(const QString& text, int maxChars)
{
    const int length = text.size();
    if (maxChars >= length) {
        return length;
    }
    if (maxChars <= 0) {
        return 0;
    }
    QTextBoundaryFinder clusters(QTextBoundaryFinder::Grapheme, text);
    int cut = -1;
    int regionalIndicators = 0;
    int i = 0;
    while (i < maxChars) {
        int size = 0;
        const uint before = codePointAt(text, i, &size);
        regionalIndicators = isRegionalIndicator(before) ? regionalIndicators + 1 : 0;
        i += size;
        if (i <= maxChars && !holdsTogether(text, i, before, regionalIndicators)) {
            clusters.setPosition(i);
            if (clusters.isAtBoundary()) {
                cut = i;
            }
        }
    }
    if (cut > 0) {
        return cut;
    }
    return text.at(maxChars - 1).isHighSurrogate() && text.at(maxChars).isLowSurrogate()
               ? maxChars - 1
               : maxChars;
}

/** White space as the phones' cut knows it (Java's Character.isWhitespace): never a no-break space. */
bool isWhitespace(QChar c)
{
    const ushort unit = c.unicode();
    if (unit == '\t' || unit == '\n' || unit == 0x0B || unit == '\f' || unit == '\r'
        || (unit >= 0x1C && unit <= 0x1F)) {
        return true;
    }
    if (unit == 0x00A0 || unit == 0x2007 || unit == 0x202F) {
        return false;
    }
    switch (c.category()) {
    case QChar::Separator_Space:
    case QChar::Separator_Line:
    case QChar::Separator_Paragraph:
        return true;
    default:
        return false;
    }
}

bool isLineBreak(QChar c)
{
    return c == QLatin1Char('\n') || c == QLatin1Char('\r');
}

/** Whether the code point after index i is a mark that belongs to the char at i. */
bool markAfter(const QString& text, int i)
{
    if (i + 1 >= text.size()) {
        return false;
    }
    int length = 0;
    return isMark(codePointAt(text, i + 1, &length));
}

/** A cut at the white space at index at: the part before it without its white space, and the rest. */
LongTextCut spaceCut(const QString& text, int from, int at)
{
    LongTextCut cut;
    cut.end = at;
    while (cut.end > from && isWhitespace(text.at(cut.end - 1))) {
        --cut.end;
    }
    cut.next = at;
    int lineStart = -1;
    while (cut.next < text.size() && isWhitespace(text.at(cut.next))) {
        if (isLineBreak(text.at(cut.next))) {
            lineStart = cut.next + 1;
        }
        ++cut.next;
    }
    // The text goes on at the indent of its line.
    if (cut.next < text.size() && lineStart >= 0) {
        cut.next = lineStart;
    }
    return cut;
}
} // namespace

bool isLongText(const QString& text)
{
    return text.size() > longTextMaxChars;
}

LongTextCut longTextCut(const QString& text, int from, int maxChars, int minChars)
{
    const int length = text.size();
    if (length - from <= maxChars) {
        LongTextCut rest;
        rest.end = length;
        while (rest.end > from && isWhitespace(text.at(rest.end - 1))) {
            --rest.end;
        }
        rest.next = length;
        return rest;
    }
    const QString window = text.mid(from, maxChars + clusterSlack);
    int hard = from + wholeCharacterCut(window, maxChars);
    if (hard <= from) {
        hard = from + maxChars;
    }
    // White space right at hard can go too: the part before it is maxChars long at most.
    const int floor = from + std::max(1, minChars);
    for (int i = hard; i >= floor; --i) {
        if (isLineBreak(text.at(i)) && !markAfter(text, i)) {
            return spaceCut(text, from, i);
        }
    }
    for (int i = hard; i >= floor; --i) {
        if (isWhitespace(text.at(i)) && !markAfter(text, i)) {
            return spaceCut(text, from, i);
        }
    }
    LongTextCut cut;
    cut.end = hard;
    cut.next = hard;
    return cut;
}

LongTextCut longTextHead(const QString& text)
{
    if (!isLongText(text)) {
        LongTextCut whole;
        whole.end = text.size();
        whole.next = text.size();
        return whole;
    }
    return longTextCut(text, 0, longTextMaxChars, longTextMinChars);
}

QString longTextShown(const QString& text)
{
    if (!isLongText(text)) {
        return text;
    }
    const LongTextCut head = longTextHead(text);
    QString shown = text.left(head.end);
    if (head.next < text.size()) {
        shown += ellipsis;
    }
    return shown;
}

} // namespace Air
