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

#include "airchatlistmedia.h"

namespace AirChatListMedia {

QString Line::text() const
{
    return words.isEmpty() ? kind : words;
}

QString Line::spoken() const
{
    // The colon of a label and what it labels, written as AirStrings::groupRowWords writes the one
    // after a member's name: no string is new (docs/CHATLIST-LINE.md rule 12).
    return words.isEmpty() ? kind : kind + QStringLiteral(": ") + words;
}

bool lineOf(const IChatLog& log, ChatLogIdx first, ChatLogIdx last, bool personChat,
            bool groupChat, Line* line)
{
    Q_UNUSED(log);
    Q_UNUSED(first);
    Q_UNUSED(last);
    Q_UNUSED(personChat);
    Q_UNUSED(groupChat);
    Q_UNUSED(line);
    return false;
}

} // namespace AirChatListMedia
