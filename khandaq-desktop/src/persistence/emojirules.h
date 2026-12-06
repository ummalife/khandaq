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
#include <QStringList>
#include <QVector>

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): which emoji Khandaq never offers or draws, and which ones Settings, Chats,
 * Hide emoji of living beings takes away. A port of tools/emoji/emoji_reference.py over the tables generated from
 * the rules (emojirulestables.h); test_emojirules checks it against every vector of tools/emoji/emoji_vectors.json.
 * Pure logic over code points; never throws.
 */
namespace EmojiRules {

enum class Kind
{
    Removed,
    Living,
    Shown
};

/** The rules the tables were generated from (the SHA-256 of tools/emoji/emoji_rules.json). */
QString rulesSha256();

/** The emoji units of the code points: the start and the end (exclusive) of each, in code points, in order. */
QVector<QPair<int, int>> units(const QVector<uint>& points);
/** The units of a text, each as its text. */
QStringList unitsOf(const QString& text);

Kind classify(const QString& unit);
/** Whether a picker, the quick reactions or a reaction of ours may offer or use the item. */
bool offered(const QString& item, bool hideLiving);

/**
 * What of a text is not drawn (joinSpaces, as drawn) or not kept (as typed): each hidden unit, and with joinSpaces
 * the spaces it takes with it, as ranges in UTF-16 units (start, end exclusive), merged, in order.
 */
QVector<QPair<int, int>> leftOutRanges(const QString& text, bool hideLiving, bool joinSpaces);
/** The text as it is drawn: the hidden units left out whole, the spaces around them joined. */
QString drawn(const QString& text, bool hideLiving);
/** Whether a message shows "Emoji hidden": it had something visible, and nothing visible is left once drawn. */
bool hiddenNote(const QString& text, bool hideLiving);
bool isBlank(const QString& text);
/** The text as the composer keeps it and as Khandaq sends, copies or forwards it: without its removed units. */
QString typed(const QString& text);

QStringList quickReactions(bool hideLiving);

} // namespace EmojiRules
