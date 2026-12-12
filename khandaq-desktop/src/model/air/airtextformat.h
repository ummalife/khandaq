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
#include <QVector>

#include <cstdint>

namespace Air {
/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md, MSG-32): the marks of text formatting, *bold*, /italic/,
 * _underline_, ~strike~, `code` and the ``` block, their doubled forms, and the quote lines, found
 * as the contract finds them: a port of the reference of tools/text-formatting/build_format_vectors.py,
 * as iOS (TextFormat.swift) and Android (TextFormat.java) port it, run over format_vectors.json by
 * test_airtextformat. No HTML here: TextFormatter::wordsHtml draws what this finds.
 *
 * The words are read one Unicode scalar at a time, as the reference reads them; what comes out is
 * given per UTF-16 unit of the words, as QString counts.
 */
namespace TextFormat {
/** The choices of Settings > Chats > Text formatting (section 1), the values of Settings::StyleType. */
enum class Mode
{
    Off = 0,
    Keep = 1,
    Hide = 2,
};

/** The styles of a unit, added up. */
enum Style : std::uint8_t
{
    Bold = 1,
    Italic = 1 << 1,
    Underline = 1 << 2,
    Strike = 1 << 3,
    Code = 1 << 4,
};

/** What a code block holds at most, and how long the words may be to be formatted at all (UTF-16). */
constexpr int blockMax = 8000;
constexpr int wordsMax = 16000;

/** A part of the words, in UTF-16 units: a link or a mention, never a mark. */
struct Range
{
    Range() = default;
    Range(int start_, int length_)
        : start{start_}
        , length{length_}
    {
    }

    int start = 0;
    int length = 0;
};

/** What a choice draws of words, per UTF-16 unit of them. */
struct Shown
{
    QString text;
    /** The styles of each unit (Style, added up). */
    QVector<std::uint8_t> styles;
    /** A unit not drawn: a mark under Hide the marks, or a line break next to a fence (section 4). */
    QVector<bool> hidden;
    /** A unit of a quote line (section 3.8). */
    QVector<bool> quote;

    /** Whether anything is styled, hidden or a quote line. */
    bool any() const;
    /** The words as the choice draws them, the hidden units left out. */
    QString drawn() const;
};

/**
 * What `mode` draws of `text`, whose links (docs/LINKS.md section 16) and mentions are given: a
 * character of either is never a mark. Off draws the quote lines alone, and so do words longer than
 * wordsMax.
 */
Shown shown(const QString& text, const QVector<Range>& links, const QVector<Range>& mentions, Mode mode);

/** The inks of a member's name (section 7). */
enum class NameInk
{
    Tone,
    Ink,
    Meta,
};

/**
 * The ink of a member's name over a run or over a quote (section 7): somebody nobody here knows in
 * the meta colour; in a group with Colored names in groups off, the bubble's ink; else the tone of
 * the key ("You" in tone-5).
 */
NameInk nameInk(bool inGroup, bool coloredNames, bool nobody);

/** The tables of section 3.1, as format_vectors.json lists them: for the tests. */
const QVector<uint>& whiteSpace();
const QVector<QPair<uint, uint>>& emojiRanges();
QString keycapBases();
/** The marks in the order their spans are found (section 3.4), and the style of each. */
const QVector<QPair<QString, Style>>& marks();

bool isWhiteSpace(uint scalar);
/** May stand right before an opening mark: Unicode's Ps and Pi, and the keyboard's two quotation marks. */
bool opens(uint scalar);
/** May stand right after a closing mark: punctuation (Unicode's P categories), but the signs of the marks. */
bool isPunctuation(uint scalar);
bool isEmoji(uint scalar);
} // namespace TextFormat
} // namespace Air
