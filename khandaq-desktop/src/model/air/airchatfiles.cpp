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

#include "airchatfiles.h"

#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"

#include <QDebug>
#include <QFile>
#include <QFileInfo>

namespace Air {
namespace ChatFiles {
bool goesWithChat(const History::ChatFile& file, const QString& mediaRoot)
{
    if (file.filePath.isEmpty()) {
        return false;
    }
    if (file.direction == ToxFile::SENDING) {
        return MediaClean::isAppCopy(file.filePath, mediaRoot);
    }
    // What came of a file of a person that did not come whole: the part its transfer wrote is the
    // app's, wherever it is, while it is as the transfer left it.
    if (isPartPath(file.filePath)) {
        return isOwnPart(file.stamp, fileStampAt(file.filePath));
    }
    return !file.placeChosen
           && fileUntouchedAt(file.filePath, file.stamp.bytes, file.stamp.modifiedMs);
}

QStringList removeGone(History& history, const ChatId& chatId,
                       const QVector<History::ChatFile>& files, const QString& mediaRoot,
                       const std::function<void(const QString&)>& letGo)
{
    QStringList removed;
    if (files.isEmpty() || !history.isValid() || history.historyExists(chatId)) {
        return removed;
    }
    for (const History::ChatFile& file : files) {
        if (removed.contains(file.filePath) || !goesWithChat(file, mediaRoot)
            || history.keepsFileElsewhere(file.filePath, chatId, file.fileId)) {
            continue;
        }
        if (letGo) {
            letGo(file.filePath);
        }
        if (QFile::remove(file.filePath) || !QFileInfo::exists(file.filePath)) {
            removed.append(file.filePath);
        } else {
            qWarning() << "A file of a chat that went could not be removed";
        }
    }
    return removed;
}
} // namespace ChatFiles
} // namespace Air
