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

#include "src/model/air/airresume.h"

#include <algorithm>

namespace Air {
namespace Resume {

bool Place::operator==(const Place& other) const
{
    if (atEnd || other.atEnd) {
        return atEnd == other.atEnd;
    }
    return anchor == other.anchor && offset == other.offset;
}

bool isSeen(double rowTop, double rowBottom, double viewTop, double viewBottom)
{
    if (rowBottom <= rowTop || viewBottom <= viewTop) {
        return false;
    }
    const double inside = std::min(rowBottom, viewBottom) - std::max(rowTop, viewTop);
    return inside * 2 >= std::min(rowBottom - rowTop, viewBottom - viewTop);
}

Place place(const QVector<Row>& rows, double viewTop, double viewBottom)
{
    QVector<Row> messages;
    for (const Row& row : rows) {
        if (row.kind == Row::Kind::Message) {
            messages.append(row);
        }
    }
    Place kept;
    if (messages.isEmpty()) {
        return kept;
    }
    const Row& newest = messages.constLast();
    if (isSeen(newest.top, newest.bottom, viewTop, viewBottom)) {
        return kept;
    }
    kept.atEnd = false;
    for (const Row& row : messages) {
        if (isSeen(row.top, row.bottom, viewTop, viewBottom)) {
            kept.anchor = row.id;
            kept.offset = row.top - viewTop;
            return kept;
        }
    }
    // Nothing seen (the log between two rows): the first message below the top of the visible part.
    const Row* target = &newest;
    for (const Row& row : messages) {
        if (row.top >= viewTop) {
            target = &row;
            break;
        }
    }
    kept.anchor = target->id;
    kept.offset = target->top - viewTop;
    return kept;
}

OpenAt openAt(const RowFacts& row, const Place* kept, const QVector<Held>& messages, bool cleared)
{
    OpenAt open;
    if (cleared) {
        open.forget = true;
        return open;
    }
    if (row.unread > 0) {
        open.at = OpenAt::At::Unread;
        return open;
    }
    if (!row.mentionTarget.isEmpty()) {
        open.at = OpenAt::At::Mention;
        open.message = row.mentionTarget;
        return open;
    }
    if (!row.reactionTarget.isEmpty()) {
        open.at = OpenAt::At::Reaction;
        open.message = row.reactionTarget;
        return open;
    }
    if (kept == nullptr || kept->atEnd || messages.isEmpty()) {
        return open;
    }
    for (const Held& held : messages) {
        if (held.id == kept->anchor) {
            open.at = OpenAt::At::Place;
            open.message = held.id;
            open.offset = kept->offset;
            return open;
        }
    }
    // The anchor went: the newest message not later than it, the later one of two of the same time.
    const Held* older = nullptr;
    for (const Held& held : messages) {
        if (held.time <= kept->time && (older == nullptr || held.time >= older->time)) {
            older = &held;
        }
    }
    if (older == nullptr) {
        return open;
    }
    open.at = OpenAt::At::Place;
    open.message = older->id;
    open.offset = kept->offset;
    return open;
}

QString countText(int count)
{
    if (count <= 0) {
        return QString();
    }
    return count > countCap ? QStringLiteral("%1+").arg(countCap) : QString::number(count);
}

Button button(const QVector<Shown>& messages, double viewTop, double viewBottom, bool hidden)
{
    QVector<Row> rows;
    rows.reserve(messages.size());
    for (const Shown& shown : messages) {
        Row row;
        row.id = shown.id;
        row.top = shown.top;
        row.bottom = shown.bottom;
        rows.append(row);
    }
    Button result;
    result.shown = !hidden && !place(rows, viewTop, viewBottom).atEnd;
    if (!result.shown) {
        return result;
    }
    for (const Shown& shown : messages) {
        if (!shown.ours && !shown.seen && shown.top >= viewTop
            && !isSeen(shown.top, shown.bottom, viewTop, viewBottom)) {
            ++result.count;
        }
    }
    result.text = countText(result.count);
    return result;
}

} // namespace Resume
} // namespace Air
