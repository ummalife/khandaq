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

#include <QByteArray>
#include <QObject>
#include <QString>
#include <QStringList>
#include <QTimer>
#include <QVector>

#include <cstdint>
#include <functional>

class IPC;

/**
 * KHANDAQ (parity SYS-01, wave 3; docs/DESIGN-forward-multi.md section 7): files another program
 * hands to the desktop app to send: Open with and the Dock on macOS, Send to on Windows, Open with
 * on Linux. They come as arguments of a start (Windows, Linux), over IPC from a second start to
 * the instance that runs, or as open events (macOS). What is shared is only listed: nothing is
 * sent before the person chooses a chat and presses Send in its usual dialog.
 */
namespace Air {
namespace Share {

/** What the arguments of a start ask (AppManager::run). */
struct Start
{
    enum class Kind
    {
        /** No argument, or nothing the app takes: the app starts as it does without one. */
        None,
        /** One link of ours (docs/LINKS.md): the router, as before. */
        Link,
        /** One profile file or backup: Import profile, as before. */
        ProfileFile,
        /** Files to share. */
        Files,
    };
    Kind kind = Kind::None;
    /** The link or the profile file (Link, ProfileFile). */
    QString argument;
    /** The files, in their order, each once (Files). */
    QStringList files;
};

/**
 * One argument that is a link of ours or a profile file keeps its way; otherwise every argument
 * that names a file here (a path, or a file: URL as the launchers of Linux give with %U) is shared,
 * and the rest is left out.
 */
Start startOf(const QStringList& arguments);

/**
 * The files of arguments: each a path or a file: URL of a regular file that exists here, made
 * absolute, in their order, each once; a folder, a link to nothing, a URL of another scheme and a
 * name that names nothing are left out.
 */
QStringList filesOf(const QStringList& arguments);

/** The IPC event that hands shared files to the instance that runs (AppManager, Nexus). */
extern const QString eventKey;

/** At most so many events hand one share over (the IPC holds 32 at a time). */
constexpr int maxEventParts = 16;

/**
 * The data of the events that hand files over, each fewer than capacity bytes: a first line
 * "<part>/<parts>", then the files' UTF-8 paths one to a line, as many to an event as fit. A path
 * that alone does not fit is left out, and so are the files past maxEventParts events.
 */
QVector<QByteArray> eventDataOf(const QStringList& files, int capacity);

/** What one event's data holds (another program may write it). */
struct EventPart
{
    int part = 0;
    int parts = 0;
    /** As filesOf reads them. */
    QStringList files;
    /** Whether more parts of the same share follow. */
    bool more() const;
};
/** The part an event's data is; none (parts 0) for data that is not one. */
EventPart eventPartOf(const QByteArray& data);

/**
 * A second start hands its files to the instance that runs (AppManager::run): every part, each
 * waited for; true once the last was taken. False when none runs, or one stopped taking them: this
 * start shares them itself then.
 */
bool handOver(IPC& ipc, const QStringList& files, uint32_t dest, int waitSeconds = 2);

/**
 * Files shared in a burst become one share: macOS gives each file of Open with its own event, and
 * a second start hands many files over in several events. Each batch waits for settleMs of quiet,
 * then for the app to be ready (a profile open, its window up, the lock open), and goes to the
 * taker then. Files that come while one waits join it.
 */
class Inbox : public QObject
{
    Q_OBJECT
public:
    /** The quiet a batch waits for before it goes. */
    static constexpr int settleMs = 300;
    /** The quiet a part of a share handed over in several events waits for: the rest comes. */
    static constexpr int partSettleMs = 2500;

    explicit Inbox(QObject* parent = nullptr);

    void setReady(std::function<bool()> ready);
    void setTaker(std::function<void(const QStringList& files)> taker);
    /** Files shared now, going after quietMs of quiet; one already waiting is left out. */
    void add(const QStringList& files, int quietMs = settleMs);
    /** The app may be ready now (a window up, the lock opened): what settled goes. */
    void deliver();
    QStringList waiting() const;
    /**
     * The handler of the IPC event eventKey (IPC::registerEventHandler) for an Inbox as userData:
     * the files of the part, the rest of the share awaited (partSettleMs) when more parts follow.
     * Taken whatever it holds: data that is no part of a share is dropped.
     */
    static bool takeEvent(const QByteArray& data, void* userData);

private:
    QStringList files;
    bool settled = false;
    QTimer settle;
    std::function<bool()> ready;
    std::function<void(const QStringList&)> taker;
};

} // namespace Share
} // namespace Air
