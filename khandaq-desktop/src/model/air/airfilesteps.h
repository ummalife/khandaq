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
#include <QFutureWatcher>
#include <QList>
#include <QObject>
#include <QString>

#include <functional>

class QThreadPool;

namespace Air {
/**
 * KHANDAQ (0.2.91): the threads the files of the user are read and written on, two at a time. A
 * file the system holds back holds its read until the system lets it go: one in a folder behind
 * the privacy question of macOS (Downloads, Desktop, Documents) until the question is answered,
 * which a new build of the app asks again, one on a network volume that does not answer, one of
 * iCloud that is not on the computer yet. So the reads keep off the main thread and off the global
 * pool, which the camera and the voice notes run on and which the application waits for as it
 * ends, and nothing waits for them long: the pool lives as long as the process, the reads still
 * queued are dropped as the application goes, and those that run are waited for no longer than
 * fileReadsEndWaitMs (endFileReads).
 */
QThreadPool& fileReads();
/** How long the end of the application waits for the reads that run (endFileReads). */
constexpr int fileReadsEndWaitMs = 2000;
/**
 * KHANDAQ (30.11.2026): what fileReads does as the application ends (QCoreApplication destroyed):
 * the reads still queued are dropped, and those that run are waited for up to waitMs. A read that
 * runs may be inside the image plugins of Qt (a preview), whose statics the process destroys next:
 * left running, it can meet a destroyed mutex ("QMutex: destroying locked mutex") and crash the
 * exit, as a test of the previews did once under load.
 * One the system holds back holds the end of the application no longer than waitMs.
 * @return Whether every read that ran ended within waitMs
 */
bool endFileReads(int waitMs);
/**
 * KHANDAQ (13.12.2026): removes the file at path on fileReads, tried again every heldFileTryMs for
 * heldFileTries times while it cannot be removed and is still there: a read a player cancelled may
 * hold it a moment yet (a loaded or emulated machine), and Windows removes no file that is open.
 * warning is said when it stays.
 */
void removeHeldFile(const QString& path, const QString& warning);
constexpr int heldFileTries = 40;
constexpr int heldFileTryMs = 50;

/**
 * KHANDAQ (0.2.91): the work of a window with the files of the user, in the order it is asked, as
 * if each step were called in its turn. A step that touches a file (read) runs on fileReads and
 * gives what follows it, which runs on the thread of the steps once the read is done; a step that
 * touches none (then) runs there, at once when nothing waits before it. What a step asks while it
 * runs comes right after it, before the steps that waited, as the calls it made would have. So what
 * comes after a read waits for it, and the window does not. Nothing waits for a read either: once
 * the steps go, what a read still running gives never runs, nor the steps after it.
 */
class FileSteps final : public QObject
{
    Q_OBJECT

public:
    /** What follows a read, on the thread of the steps. */
    using Finish = std::function<void()>;

    explicit FileSteps(QObject* parent = nullptr);

    /** Runs work on fileReads, then what it gives here, after every step asked before. */
    void read(std::function<Finish()> work);
    /** Runs step here after every step asked before: at once when none waits. */
    void then(Finish step);
    /** KHANDAQ (MED-07): no step runs or waits: what is asked now runs at once. */
    bool idle() const;

private:
    struct Step
    {
        std::function<Finish()> work;
        Finish step;
    };
    void add(const Step& step);
    void next();
    /** Runs step here: what it asks goes first. */
    void runStep(const Finish& step);
    void onRead();

    QList<Step> steps;
    QFutureWatcher<Finish> reading;
    /** A read runs, or steps run now: a step asked meanwhile waits its turn. */
    bool running = false;
    /** Where what the step that runs asks goes in steps; -1 while none runs. */
    int askedAt = -1;
};

/**
 * KHANDAQ (15.12.2026): the folder of the files of a group, a path of Qt: base, "Khandaq Groups",
 * and the name the group shows (shownName), a character a folder cannot have in its name made "_".
 * A name that is not a folder of its own there takes the folder named idPart: an empty one, one of
 * nothing but dots and spaces (Windows takes those off the end of a name), and one that does not
 * stay inside Khandaq Groups once its path is made clean.
 */
QString groupFilesFolder(const QString& base, const QString& shownName, const QString& idPart);

/**
 * KHANDAQ (0.2.91): the first path in folder for a file of a group named fileName where nothing is:
 * fileName, then "name (1).ext", "name (2).ext" ... ; once 999 are taken, "name (tag).ext", a name
 * of that file's own (the start of its msgId), or fileName itself without a tag: the callers write
 * nothing over what is there. Reads the folder: off the main thread.
 */
QString freeGroupFilePath(const QString& folder, const QString& fileName,
                          const QString& tag = QString());

/**
 * KHANDAQ (0.2.91): writes a file of a group that came whole (data) to the first free path in
 * folder (freeGroupFilePath, tag), the folder made first when it is not there.
 * KHANDAQ (15.12.2026): never over a file there, also one that came to that path meanwhile: the
 * file is a new one, and a write that fails takes away only it. KHANDAQ (task 14): all of data or
 * nothing: a write that fails, as on a full disk, leaves no file cut short that would show as come.
 * Off the main thread.
 * @return The path written; empty when nothing was.
 */
QString writeGroupFile(const QString& folder, const QString& fileName, const QByteArray& data,
                       const QString& tag);

/**
 * KHANDAQ (task 14, desktop part 2): a file of a group that came, as the window takes it: its bytes
 * in memory (a file of one packet, one relayed from the history), or the file the core put its chunks
 * together in (path), which goes where the file goes and is deleted if it goes nowhere.
 */
struct GroupFileBytes
{
    QByteArray data;
    QString path;
    qint64 size = 0;
};

/**
 * KHANDAQ (task 14, desktop part 2): bytes in folder under fileName, or the first free name beside
 * it (freeGroupFilePath, tag): written (writeGroupFile) or moved there (moveGroupFile). The path;
 * empty when nothing could be put there, the file of the core then deleted. Off the main thread.
 */
QString putGroupFile(const QString& folder, const QString& fileName, const GroupFileBytes& bytes,
                     const QString& tag);
/** KHANDAQ (task 14, desktop part 2): the file of the core of bytes goes, if any. Off the main thread. */
void dropGroupFile(const GroupFileBytes& bytes);

/**
 * KHANDAQ (task 14, desktop part 2, G6): a copy of the file at source in folder under fileName, or
 * the first free name beside it (freeGroupFilePath), as Saved Messages keeps one: whole or not at
 * all, written beside its place under a name of its own and put there once complete. The path of
 * the copy; empty when there is none, the source left as it was. Reads and writes: off the main
 * thread.
 */
QString copyIntoFolder(const QString& folder, const QString& fileName, const QString& source);
/**
 * KHANDAQ (task 14): moves the file at source, a held file of Khandaq Community in the profile's
 * cache, to the first free path in folder (freeGroupFilePath), the folder made first: renamed on
 * the same volume, copied and then removed on another. Never over a file there; all of it or
 * nothing, the source staying where it was when nothing moved. Off the main thread.
 * @return The path it went to; empty when it did not.
 */
QString moveGroupFile(const QString& folder, const QString& fileName, const QString& source,
                      const QString& tag = QString());
} // namespace Air
