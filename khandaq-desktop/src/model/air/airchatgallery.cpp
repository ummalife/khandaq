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

#include "airchatgallery.h"

#include <QTimeZone>

namespace Air {
namespace ChatGallery {

Placement tabOf(const QString& name, qint64 size, const QByteArray& fileId,
                const std::function<bool(const QString&)>& draws)
{
    Q_UNUSED(name)
    Q_UNUSED(size)
    Q_UNUSED(fileId)
    Q_UNUSED(draws)
    return Placement();
}

Shown shownOf(const QVector<Row>& rows, qint64 nowMs)
{
    Q_UNUSED(rows)
    Q_UNUSED(nowMs)
    return Shown();
}

QVector<Section> sectionsOf(const QVector<Item>& items, qint64 nowMs, const QTimeZone& zone)
{
    Q_UNUSED(items)
    Q_UNUSED(nowMs)
    Q_UNUSED(zone)
    return QVector<Section>();
}

Standing standingOf(Kind kind, bool ours, Transfer transfer, bool unshown)
{
    Q_UNUSED(kind)
    Q_UNUSED(ours)
    Q_UNUSED(transfer)
    Q_UNUSED(unshown)
    return Standing();
}

} // namespace ChatGallery
} // namespace Air
