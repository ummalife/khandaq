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

#include "airshare.h"

#include "src/ipc.h"
#include "src/model/links/linkrouter.h"

#include <QDebug>
#include <QDir>
#include <QFileInfo>
#include <QSet>
#include <QUrl>

#include <utility>

namespace Air {
namespace Share {

const QString eventKey = QStringLiteral("share");

namespace {
/** A file: URL as the path it names; any other argument as it is. */
QString pathOf(const QString& argument)
{
    if (argument.startsWith(QLatin1String("file:"), Qt::CaseInsensitive)) {
        const QUrl url(argument);
        return url.isValid() && url.isLocalFile() ? url.toLocalFile() : QString();
    }
    return argument;
}
} // namespace

QStringList filesOf(const QStringList& arguments)
{
    QStringList files;
    QSet<QString> seen;
    for (const QString& argument : arguments) {
        const QString path = pathOf(argument.trimmed());
        if (path.isEmpty()) {
            continue;
        }
        const QFileInfo info(path);
        // isFile follows a link to a file; a link to nothing does not exist.
        if (!info.exists() || !info.isFile()) {
            continue;
        }
        const QString absolute = QDir::cleanPath(info.absoluteFilePath());
        if (seen.contains(absolute)) {
            continue;
        }
        seen.insert(absolute);
        files.append(absolute);
    }
    return files;
}

Start startOf(const QStringList& arguments)
{
    Start start;
    if (arguments.isEmpty()) {
        return start;
    }
    if (arguments.size() == 1) {
        const QString only = arguments.constFirst();
        // A profile opened with the app from a launcher of Linux comes as a file: URL.
        const QString path = only.startsWith(QLatin1String("file:"), Qt::CaseInsensitive)
                                 ? pathOf(only)
                                 : only;
        switch (Links::startArgumentOf(path.isEmpty() ? only : path)) {
        case Links::StartArgument::Link:
            start.kind = Start::Kind::Link;
            start.argument = only;
            return start;
        case Links::StartArgument::ProfileFile:
            start.kind = Start::Kind::ProfileFile;
            start.argument = path;
            return start;
        case Links::StartArgument::Other:
            break;
        }
    }
    start.files = filesOf(arguments);
    start.kind = start.files.isEmpty() ? Start::Kind::None : Start::Kind::Files;
    return start;
}

QVector<QByteArray> eventDataOf(const QStringList& files, int capacity)
{
    // The header is written last, once the parts are counted: room is kept for the longest.
    const int header = QByteArray::number(maxEventParts).size() * 2 + 2;
    QVector<QByteArray> bodies;
    QByteArray body;
    for (const QString& file : files) {
        const QByteArray line = file.toUtf8() + '\n';
        // One byte stays for the NUL the IPC reads up to.
        if (header + line.size() >= capacity) {
            qWarning() << "A shared file whose path is too long to hand over was left out";
            continue;
        }
        if (header + body.size() + line.size() >= capacity) {
            bodies.append(body);
            body.clear();
        }
        body.append(line);
    }
    if (!body.isEmpty()) {
        bodies.append(body);
    }
    if (bodies.size() > maxEventParts) {
        qWarning() << "Only the first" << maxEventParts << "parts of a share are handed over";
        bodies.resize(maxEventParts);
    }
    QVector<QByteArray> data;
    for (int i = 0; i < bodies.size(); ++i) {
        data.append(QByteArray::number(i + 1) + '/' + QByteArray::number(bodies.size()) + '\n'
                    + bodies.at(i));
    }
    return data;
}

bool EventPart::more() const
{
    return part < parts;
}

EventPart eventPartOf(const QByteArray& data)
{
    EventPart part;
    const QString text = QString::fromUtf8(data);
    QStringList lines = text.split(QLatin1Char('\n'));
    if (lines.isEmpty()) {
        return part;
    }
    const QString header = lines.takeFirst();
    const int slash = header.indexOf(QLatin1Char('/'));
    bool partOk = false;
    bool partsOk = false;
    const int index = header.left(slash).toInt(&partOk);
    const int count = header.mid(slash + 1).toInt(&partsOk);
    if (slash <= 0 || !partOk || !partsOk || count < 1 || count > maxEventParts || index < 1
        || index > count) {
        return part;
    }
    part.part = index;
    part.parts = count;
    part.files = filesOf(lines);
    return part;
}

bool handOver(IPC& ipc, const QStringList& files, uint32_t dest, int waitSeconds)
{
    const QVector<QByteArray> parts = eventDataOf(files, IPC::EVENT_DATA_SIZE);
    if (parts.isEmpty()) {
        return false;
    }
    for (const QByteArray& part : parts) {
        const time_t event = ipc.postEvent(eventKey, part, dest);
        if (event == 0 || !ipc.waitUntilAccepted(event, waitSeconds)) {
            return false;
        }
    }
    return true;
}

Inbox::Inbox(QObject* parent)
    : QObject(parent)
{
    settle.setSingleShot(true);
    connect(&settle, &QTimer::timeout, this, [this] {
        settled = true;
        deliver();
    });
}

void Inbox::setReady(std::function<bool()> ready_)
{
    ready = std::move(ready_);
}

void Inbox::setTaker(std::function<void(const QStringList&)> taker_)
{
    taker = std::move(taker_);
}

void Inbox::add(const QStringList& shared, int quietMs)
{
    for (const QString& file : shared) {
        if (!files.contains(file)) {
            files.append(file);
        }
    }
    if (files.isEmpty()) {
        return;
    }
    settled = false;
    settle.start(quietMs);
}

void Inbox::deliver()
{
    if (!settled || files.isEmpty() || !taker || (ready && !ready())) {
        return;
    }
    QStringList batch;
    batch.swap(files);
    settled = false;
    taker(batch);
}

QStringList Inbox::waiting() const
{
    return files;
}

bool Inbox::takeEvent(const QByteArray& data, void* userData)
{
    const EventPart part = eventPartOf(data);
    if (part.parts > 0 && userData) {
        static_cast<Inbox*>(userData)->add(part.files, part.more() ? partSettleMs : settleMs);
    }
    return true;
}

} // namespace Share
} // namespace Air
