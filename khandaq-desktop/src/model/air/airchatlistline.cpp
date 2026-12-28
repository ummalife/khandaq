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

#include "airchatlistline.h"

#include <QChar>

// KHANDAQ (task 54, docs/CHATLIST-LINE.md): the declarations the tests of task 54 read, with the
// behaviour the list had: no sets, white space as QString::simplified takes it for no word, and the
// line of a text as the row read it (flat in AirSource): its line feeds and returns spaces,
// simplified, a null string for none.

namespace Air {
namespace ChatListLine {

QVector<uint> lineBreaks()
{
    return QVector<uint>();
}

QVector<Range> noWords()
{
    return QVector<Range>();
}

QVector<Range> joining()
{
    return QVector<Range>();
}

QVector<Range> direction()
{
    return QVector<Range>();
}

bool isNoWord(uint point)
{
    return QChar::isSpace(point);
}

QString words(const QString& text)
{
    QString line = text;
    line.replace(QLatin1Char('\n'), QLatin1Char(' '));
    line.replace(QLatin1Char('\r'), QLatin1Char(' '));
    line = line.simplified();
    return line.isEmpty() ? QString() : line;
}

} // namespace ChatListLine
} // namespace Air
