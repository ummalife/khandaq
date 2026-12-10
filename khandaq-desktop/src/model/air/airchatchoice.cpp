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

#include "airchatchoice.h"

#include <algorithm>

namespace Air {

bool isChoosable(const Entry& entry)
{
    return entry.kind == EntryKind::Direct || entry.kind == EntryKind::Group
           || entry.kind == EntryKind::Saved;
}

bool ChatChoice::isActive() const
{
    return active;
}

int ChatChoice::count() const
{
    return chosen.size();
}

bool ChatChoice::contains(const QString& entryId) const
{
    return chosen.contains(entryId);
}

QStringList ChatChoice::inOrder(const QStringList& order) const
{
    QStringList ordered;
    for (const QString& id : order) {
        if (chosen.contains(id) && !ordered.contains(id)) {
            ordered.append(id);
        }
    }
    return ordered;
}

QString ChatChoice::anchor() const
{
    return last;
}

void ChatChoice::start(const QString& entryId)
{
    if (entryId.isEmpty()) {
        return;
    }
    active = true;
    chosen.insert(entryId);
    last = entryId;
}

void ChatChoice::toggle(const QString& entryId)
{
    if (entryId.isEmpty()) {
        return;
    }
    if (!active || !chosen.contains(entryId)) {
        start(entryId);
        return;
    }
    chosen.remove(entryId);
    last = entryId;
    if (chosen.isEmpty()) {
        end();
    }
}

void ChatChoice::extend(const QString& entryId, const QStringList& choosable)
{
    const int to = choosable.indexOf(entryId);
    const int from = active ? choosable.indexOf(last) : -1;
    if (to < 0) {
        return;
    }
    if (from < 0) {
        start(entryId);
        return;
    }
    for (int i = std::min(from, to); i <= std::max(from, to); ++i) {
        chosen.insert(choosable[i]);
    }
}

void ChatChoice::keep(const QStringList& choosable)
{
    if (!active) {
        return;
    }
    QSet<QString> present;
    for (const QString& id : choosable) {
        present.insert(id);
    }
    chosen.intersect(present);
    if (chosen.isEmpty()) {
        end();
    }
}

void ChatChoice::end()
{
    active = false;
    chosen.clear();
    last.clear();
}

} // namespace Air
