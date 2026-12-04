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

/*
 * KHANDAQ (inbox #123): where a chat opens again (docs/DESIGN-resume-position.md): the reading
 * place a chat keeps when it is left, where it opens next time, and the button down to the latest
 * messages. The cases the clients share are tools/resume-position/resume_vectors.json.
 */

#pragma once

#include <QString>
#include <QVector>

namespace Air {
namespace Resume {

/** The most the count of the button down writes before "99+" (as the badges of the chat list). */
constexpr int countCap = 99;

/** A row of the log as it stands, in the log's own units, growing downwards. */
struct Row
{
    enum class Kind
    {
        Message,
        Day,
        Service,
        Unread,
    };
    Kind kind = Kind::Message;
    /** The message's id on this device (history.id); empty for any other row. */
    QString id;
    double top = 0;
    double bottom = 0;
};

/** The reading place of a chat: the end, or an anchor and how far its top stands below the top of the log. */
struct Place
{
    bool atEnd = true;
    QString anchor;
    double offset = 0;
    /** When the anchor was written, in the order of the log (milliseconds); for an anchor that went. */
    qint64 time = 0;

    bool operator==(const Place& other) const;
};

/** Whether a row counts as seen: at least half of it, or of the log when the row is taller, inside the view. */
bool isSeen(double rowTop, double rowBottom, double viewTop, double viewBottom);

/** The place of the log as it stands (section 2): the end while its newest message is seen, an empty log too. */
Place place(const QVector<Row>& rows, double viewTop, double viewBottom);

/** What the row of a chat in the list says, as the badges of task 19 B have it. */
struct RowFacts
{
    int unread = 0;
    QString mentionTarget;
    QString reactionTarget;
};

/** A message the chat holds now: its id and its time in the order of the log. */
struct Held
{
    QString id;
    qint64 time = 0;
};

/** Where a chat opens (section 4, section 5). */
struct OpenAt
{
    enum class At
    {
        Unread,
        Mention,
        Reaction,
        Place,
        End,
    };
    At at = At::End;
    QString message;
    double offset = 0;
    /** The kept place goes (the history was cleared). */
    bool forget = false;
};

/**
 * Where a chat opened from its row stands: the unread line, the first unread mention, the first
 * message with a new reaction, the kept place, or the end. `kept` is null for none. An anchor that
 * went gives its place to the newest message whose time is not later than its own, at the same
 * offset; with none, the end.
 */
OpenAt openAt(const RowFacts& row, const Place* kept, const QVector<Held>& messages, bool cleared);

/** A message of the log for the button down. */
struct Shown
{
    QString id;
    bool ours = false;
    /** It was seen before. */
    bool seen = false;
    double top = 0;
    double bottom = 0;
};

/** The button down (section 6). */
struct Button
{
    bool shown = false;
    int count = 0;
    QString text;
};

/**
 * The button down: shown while the newest message is not seen and the log shows the chat (`hidden`
 * for Select, a search that filters the log, the files alone); its count is the messages of others
 * below the visible part that are not seen yet.
 */
Button button(const QVector<Shown>& messages, double viewTop, double viewBottom, bool hidden);

/** The count as the badge writes it, before the digits of the app's language: "" for none, "99+" past 99. */
QString countText(int count);

} // namespace Resume
} // namespace Air
