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

#include "src/persistence/history.h"

#include <QString>
#include <QStringList>
#include <QVector>

#include <functional>

class ChatId;

namespace Air {
namespace ChatFiles {
/**
 * KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): whether a file of a chat that goes
 * from this device goes from the disk with it, by the rule of the files of a message that ends
 * (docs/AUTO-DELETE.md section 7, rule 2). One that came: while it is still where the app left it,
 * as the app left it (Air::fileUntouchedAt), and its place was not the person's choice. One of
 * ours: when it is a copy the app made to send it (Air::MediaClean::isAppCopy), never the person's
 * own original. What came of a file of a person that did not come whole (Air::isPartPath): while it
 * is the part its transfer left (Air::isOwnPart). The same for a contact removed with its history.
 */
bool goesWithChat(const History::ChatFile& file, const QString& mediaRoot);

/**
 * KHANDAQ (16.12.2026, docs/GROUP-SETTINGS.md section 8, rule 5): takes from the disk the files of
 * chatId that go with it (goesWithChat), as History::chatFiles read them before
 * History::removeChatHistory took its rows. Nothing while the history still holds the chat (its
 * removal failed). A file the history of another chat still goes to stays for that chat
 * (History::keepsFileElsewhere: a forward of it, one copy made for several chats) and goes with
 * the last of them. letGo, for a file right before it goes: what shows or plays it lets go of it
 * (docs/AUTO-DELETE.md section 7, rule 6).
 * @return The paths taken from the disk.
 */
QStringList removeGone(History& history, const ChatId& chatId,
                       const QVector<History::ChatFile>& files, const QString& mediaRoot,
                       const std::function<void(const QString&)>& letGo = {});
} // namespace ChatFiles
} // namespace Air
