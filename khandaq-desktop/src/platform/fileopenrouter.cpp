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

#include "fileopenrouter.h"

#include "src/model/air/airshare.h"
#include "src/model/links/links.h"

#include <QDebug>
#include <QFileOpenEvent>
#include <QUrl>

#include <utility>

FileOpenRouter::FileOpenRouter(QObject* parent)
    : QObject(parent)
{
}

bool FileOpenRouter::requestOf(const QFileOpenEvent& event, Request* request)
{
    const QUrl url = event.url();
    // KHANDAQ (links, task 11): every link parse_link calls ours, khandaq: and tox: (the schemes
    // the app registers) and the web form, in its encoded form, never the decoded one (§4).
    const QString text = url.toString(QUrl::FullyEncoded);
    if (!url.isEmpty() && !url.isLocalFile() && Links::isOurs(text)) {
        request->profileFile = false;
        request->shared = false;
        request->target = text;
        return true;
    }
    // A file comes with its path, and with a file: URL as well. KHANDAQ (PRF-02): a backup (.kbk) goes to
    // Import profile as a profile file does; its first bytes decide what it is (docs/PROFILE-BACKUP.md 2.1).
    const QString file = event.file();
    if (!file.isEmpty()
        && (file.endsWith(QLatin1String(".tox"), Qt::CaseInsensitive)
            || file.endsWith(QLatin1String(".kbk"), Qt::CaseInsensitive))) {
        request->profileFile = true;
        request->shared = false;
        request->target = file;
        return true;
    }
    // KHANDAQ (parity SYS-01): Open with Khandaq, or a file dropped on its Dock icon: one to share,
    // when it is a file there is.
    const QStringList shared = Air::Share::filesOf({file});
    if (!shared.isEmpty()) {
        request->profileFile = false;
        request->shared = true;
        request->target = shared.constFirst();
        return true;
    }
    return false;
}

void FileOpenRouter::setTaker(Taker taker_)
{
    taker = std::move(taker_);
}

void FileOpenRouter::deliver()
{
    if (!taker) {
        return;
    }
    // Taken from the list first: a taker may run a loop of its own (a question), in which another
    // request comes and is delivered.
    QVector<Request> pending;
    pending.swap(waiting);
    for (int i = 0; i < pending.size(); ++i) {
        if (!taker(pending[i])) {
            waiting.append(pending[i]);
        }
    }
}

int FileOpenRouter::waitingCount() const
{
    return waiting.size();
}

bool FileOpenRouter::eventFilter(QObject* watched, QEvent* event)
{
    if (event->type() != QEvent::FileOpen) {
        return QObject::eventFilter(watched, event);
    }
    Request request;
    if (!requestOf(*static_cast<QFileOpenEvent*>(event), &request)) {
        qDebug() << "The system asked to open something that is neither a link, a profile nor a file";
        return QObject::eventFilter(watched, event);
    }
    qDebug() << "The system asked to open"
             << (request.shared ? "a file to share"
                                : request.profileFile ? "a profile file" : "a link");
    waiting.append(request);
    deliver();
    return true;
}
