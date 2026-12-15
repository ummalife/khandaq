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


#include "airmediabox.h"

#include <QtGlobal>

namespace Air {
namespace MediaBox {
namespace {
/** numerator / denominator rounded half up; the numerator not negative, the denominator over 0. */
int halfUp(qint64 numerator, qint64 denominator)
{
    return static_cast<int>((2 * numerator + denominator) / (2 * denominator));
}
} // namespace

QSize box(const QSize& shape)
{
    if (!shape.isValid() || shape.isEmpty()) {
        return QSize();
    }
    qint64 width = shape.width();
    qint64 height = shape.height();
    // Held between 3:4 and 16:9.
    if (width * 4 < height * 3) {
        width = 3;
        height = 4;
    } else if (width * 9 > height * 16) {
        width = 16;
        height = 9;
    }
    const int high = halfUp(widest * height, width);
    if (high > highest) {
        // Not reached with the shapes held between 3:4 and 16:9 (300 by 3:4 is 400): kept as the
        // rule says it.
        return QSize(halfUp(highest * width, height), highest);
    }
    return QSize(widest, high);
}

QSize within(const QSize& box, int room)
{
    if (box.isEmpty() || room >= box.width()) {
        return box;
    }
    const int wide = qMax(0, room);
    return QSize(wide, halfUp(qint64(box.height()) * wide, box.width()));
}

QRect cut(const QSize& picture)
{
    if (!picture.isValid() || picture.isEmpty()) {
        return QRect();
    }
    const qint64 width = picture.width();
    const qint64 height = picture.height();
    if (width * 9 > height * 16) {
        // Wider than 16:9: its sides go.
        const int shown = halfUp(height * 16, 9);
        return QRect(static_cast<int>((width - shown) / 2), 0, shown, picture.height());
    }
    if (width * 4 < height * 3) {
        // Taller than 3:4: its top and its bottom go.
        const int shown = halfUp(width * 4, 3);
        return QRect(0, static_cast<int>((height - shown) / 2), picture.width(), shown);
    }
    return QRect(QPoint(0, 0), picture);
}

} // namespace MediaBox
} // namespace Air
