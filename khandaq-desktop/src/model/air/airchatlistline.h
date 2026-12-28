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

#include <QPair>
#include <QString>
#include <QVector>

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 5): the words of a text as the line under a
 * chat's name shows them, as every client shows them: its line breaks spaces, without what is no
 * word before its first word and after its last one, but the joining points right after the last
 * word, which are part of it (the selector of an emoji, the tags of a flag), and the marks of
 * direction at the ends, which set the direction of the line and stay in their order. Between two
 * words everything stays; the row cuts the line to its width as before. The sets are those of
 * tools/chatlist-line/line_vectors.json (Unicode 15.1), which test_airchatlistline reads with every
 * case of the line.
 */
namespace Air {
namespace ChatListLine {

/** Code points from first to second, both of them in it. */
using Range = QPair<uint, uint>;

/** Rule 1: the line breaks, each of them a space; CR LF is one. */
QVector<uint> lineBreaks();
/**
 * Rule 2: what is no word: White_Space, Default_Ignorable_Code_Point and U+2800. The blank of the
 * emoji rules (EmojiRules::isBlank) is among them and stays as it is.
 */
QVector<Range> noWords();
/**
 * Rule 4: those of them that join the code point before them, as a grapheme cluster takes them:
 * the combining grapheme joiner, the inherent vowels of Khmer, the free variation selectors of
 * Mongolian, the zero width non-joiner and joiner, the variation selectors and the tags.
 */
QVector<Range> joining();
/**
 * Rule 4: those of them that stay at the ends, in their order, as they set the direction of the
 * line: the Arabic letter mark, the left-to-right and right-to-left marks, the embeddings and
 * overrides, and the isolates.
 */
QVector<Range> direction();

/** Whether point is no word (rule 2). */
bool isNoWord(uint point);

/**
 * The words of text as the line shows them (rules 1 to 4); a null string when it has none (rule
 * 3): an empty text, one of spaces, of fillers, of blanks of Braille or of marks of direction
 * alone.
 */
QString words(const QString& text);

} // namespace ChatListLine
} // namespace Air
