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

#include <QString>

/**
 * KHANDAQ (parity 28.11.2026, Android AirLongText, #247): an entry of the transcript shows at most
 * longTextMaxChars of its words, and Read more under it (AirReadMore) brings the whole text. All
 * that the transcript does to the words of an entry costs as much as they are long: the emoji, the
 * links, the markup, the line breaking. A note of 30,000 chars took 50 ms to lay out, and a conversation
 * with several of them opened that much slower each time.
 *
 * The cut is the phones' to the char: at the last line break at least longTextMinChars on, else at
 * the last space there, else after the last whole character, so that an emoji sequence, a flag or
 * a letter with its marks stays whole. Pure Qt Core.
 */
namespace Air {

/** The most chars of a text that an entry shows: about a screen and a half on a phone. */
constexpr int longTextMaxChars = 3000;
/** A cut of an entry's text at a line break or a space keeps at least this much of it. */
constexpr int longTextMinChars = longTextMaxChars * 3 / 4;

/** Where a part of a text ends, and where the text goes on after it. */
struct LongTextCut
{
    /** The end of the part, without the white space it ends in. */
    int end = 0;
    /** Where the text goes on: past the white space at the cut, at the indent of its line. */
    int next = 0;
};

/** Whether an entry shows only a part of text and offers the whole of it. */
bool isLongText(const QString& text);

/**
 * Where the part of text that starts at from ends: at most maxChars on, at the last line break at
 * least minChars on, else at the last space there, else after the last whole character. The white
 * space at a cut belongs to neither part. When the rest fits it is the part, without the white
 * space it ends in. next is always past from while from is inside the text.
 */
LongTextCut longTextCut(const QString& text, int from, int maxChars, int minChars);

/** The part of text an entry shows: all of it when it fits, else where its start ends. */
LongTextCut longTextHead(const QString& text);

/**
 * What an entry shows of text: all of it when it fits, else its start with an ellipsis after it
 * when more follows.
 */
QString longTextShown(const QString& text);

} // namespace Air
