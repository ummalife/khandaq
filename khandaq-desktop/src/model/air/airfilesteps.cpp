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

#include "airfilesteps.h"

#include <QCoreApplication>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QRegularExpression>
#include <QThread>
#include <QThreadPool>
#include <QtConcurrent/QtConcurrentRun>

#include <algorithm>
#include <tuple>
#include <utility>

namespace Air {

QThreadPool& fileReads()
{
    static QThreadPool* const pool = [] {
        auto* const reads = new QThreadPool;
        reads->setMaxThreadCount(2);
        if (QCoreApplication* const app = QCoreApplication::instance()) {
            QObject::connect(app, &QObject::destroyed, [reads]() {
                // What endFileReads does, on this pool.
                reads->clear();
                reads->waitForDone(fileReadsEndWaitMs);
            });
        }
        return reads;
    }();
    return *pool;
}

bool endFileReads(int waitMs)
{
    QThreadPool& reads = fileReads();
    reads.clear();
    return reads.waitForDone(waitMs);
}

void removeHeldFile(const QString& path, const QString& warning)
{
    std::ignore = QtConcurrent::run(&fileReads(), [path, warning] {
        for (int attempt = 0; attempt < heldFileTries; ++attempt) {
            if (QFile::remove(path) || !QFileInfo::exists(path)) {
                return;
            }
            QThread::msleep(heldFileTryMs);
        }
        qWarning().noquote() << warning;
    });
}

FileSteps::FileSteps(QObject* parent)
    : QObject(parent)
{
    connect(&reading, &QFutureWatcher<Finish>::finished, this, &FileSteps::onRead);
}

void FileSteps::read(std::function<Finish()> work)
{
    Step step;
    step.work = std::move(work);
    add(step);
}

bool FileSteps::idle() const
{
    return !running && steps.isEmpty();
}

void FileSteps::then(Finish step)
{
    Step waiting;
    waiting.step = std::move(step);
    add(waiting);
}

void FileSteps::add(const Step& step)
{
    if (askedAt >= 0) {
        // Asked by the step that runs: before the steps that waited, after what it asked so far.
        steps.insert(askedAt++, step);
    } else {
        steps.append(step);
    }
    if (!running) {
        next();
    }
}

void FileSteps::next()
{
    running = true;
    while (!steps.isEmpty()) {
        const Step step = steps.takeFirst();
        if (step.work) {
            const std::function<Finish()> work = step.work;
            reading.setFuture(QtConcurrent::run(&fileReads(), [work]() { return work(); }));
            // The steps after it wait for it (onRead).
            return;
        }
        if (step.step) {
            runStep(step.step);
        }
    }
    running = false;
}

void FileSteps::runStep(const Finish& step)
{
    const int outer = askedAt;
    askedAt = 0;
    step();
    askedAt = outer;
}

void FileSteps::onRead()
{
    // Only the read started last is followed, and only once it ended: the watcher may still say
    // that a read it watched before did, and the result of one that goes on is never waited for.
    const QFuture<Finish> done = reading.future();
    if (!running || !done.isFinished() || done.resultCount() < 1) {
        return;
    }
    const Finish finish = done.result();
    // The result goes with the read: nothing holds what it took after it.
    reading.setFuture(QFuture<Finish>());
    if (finish) {
        runStep(finish);
    }
    next();
}

QString groupFilesFolder(const QString& base, const QString& shownName, const QString& idPart)
{
    // A path of Qt, "/" between its parts, as the folder of downloads it starts with
    // (ngcScratchFolder).
    const QString groups = base + QStringLiteral("/Khandaq Groups");
    QString part = shownName;
    part.replace(QRegularExpression(QStringLiteral("[\\\\/:*?\"<>|]")), QStringLiteral("_"));
    const bool onlyDotsAndSpaces = std::all_of(part.cbegin(), part.cend(), [](QChar c) {
        return c == QLatin1Char('.') || c == QLatin1Char(' ');
    });
    const QString inside = QDir::cleanPath(groups) + QLatin1Char('/');
    if (part.isEmpty() || onlyDotsAndSpaces
        || !QDir::cleanPath(groups + QLatin1Char('/') + part).startsWith(inside)) {
        part = idPart;
    }
    return groups + QLatin1Char('/') + part;
}

QString freeGroupFilePath(const QString& folder, const QString& fileName, const QString& tag)
{
    const QDir dir(folder);
    QString candidate = dir.filePath(fileName);
    if (!QFile::exists(candidate)) {
        return candidate;
    }
    const QFileInfo info(fileName);
    const QString base = info.completeBaseName();
    const QString suffix = info.suffix().isEmpty() ? QString() : QLatin1String(".") + info.suffix();
    for (int i = 1; i < 1000; ++i) {
        // At once: a "%1" in the name of a file stays as it is.
        candidate = dir.filePath(QStringLiteral("%1 (%2)%3").arg(base, QString::number(i), suffix));
        if (!QFile::exists(candidate)) {
            return candidate;
        }
    }
    if (!tag.isEmpty()) {
        return dir.filePath(QStringLiteral("%1 (%2)%3").arg(base, tag, suffix));
    }
    return dir.filePath(fileName);
}

QString writeGroupFile(const QString& folder, const QString& fileName, const QByteArray& data,
                       const QString& tag)
{
    const QDir dir(folder);
    if (!dir.exists()) {
        QDir().mkpath(dir.absolutePath());
    }
    const QString path = freeGroupFilePath(folder, fileName, tag);
    QFile out(path);
    // A new file only: never over one there, whoever's it is, so that the remove below takes only
    // what this write made.
    if (!out.open(QIODevice::WriteOnly | QIODevice::NewOnly)) {
        qWarning() << "writeGroupFile: cannot write" << path << out.errorString();
        return QString();
    }
    if (out.write(data) != data.size() || !out.flush()) {
        qWarning() << "writeGroupFile: cannot write" << path << out.errorString();
        out.close();
        out.remove();
        return QString();
    }
    out.close();
    return path;
}

QString putGroupFile(const QString& folder, const QString& fileName, const GroupFileBytes& bytes,
                     const QString& tag)
{
    if (bytes.path.isEmpty()) {
        return writeGroupFile(folder, fileName, bytes.data, tag);
    }
    const QString moved = moveGroupFile(folder, fileName, bytes.path, tag);
    if (moved.isEmpty()) {
        dropGroupFile(bytes);
    }
    return moved;
}

void dropGroupFile(const GroupFileBytes& bytes)
{
    if (!bytes.path.isEmpty() && QFileInfo::exists(bytes.path) && !QFile::remove(bytes.path)) {
        qWarning() << "dropGroupFile: could not delete a file of a group that went nowhere";
    }
}

QString copyIntoFolder(const QString& folder, const QString& fileName, const QString& source)
{
    if (!QFileInfo(source).isFile()) {
        qWarning() << "copyIntoFolder: nothing at" << source;
        return QString();
    }
    const QDir dir(folder);
    if (!dir.exists() && !QDir().mkpath(dir.absolutePath())) {
        qWarning() << "copyIntoFolder: cannot make" << folder;
        return QString();
    }
    const QString path = freeGroupFilePath(folder, fileName);
    if (QFileInfo::exists(path)) {
        return QString();
    }
    // The copy is written under a name nothing else takes, and takes its own only whole: a copy cut
    // by a full disk or a quit leaves no file that looks like the one saved. KHANDAQ (15.12.2026):
    // a file there under that name stays: the part goes beside it, and only the part this copy
    // made is ever taken away.
    QString part = path + QStringLiteral(".kqcopy");
    for (int n = 1; QFileInfo::exists(part) && n < 1000; ++n) {
        part = path + QStringLiteral(".kqcopy") + QString::number(n);
    }
    // QFile::copy refuses a name where a file is, and leaves nothing of its own when it fails.
    if (!QFile::copy(source, part)) {
        qWarning() << "copyIntoFolder: cannot copy into" << folder;
        return QString();
    }
    if (QFileInfo(part).size() != QFileInfo(source).size() || !QFile::rename(part, path)) {
        qWarning() << "copyIntoFolder: cannot put the copy at" << path;
        QFile::remove(part);
        return QString();
    }
    return path;
}

QString moveGroupFile(const QString& folder, const QString& fileName, const QString& source,
                      const QString& tag)
{
    if (!QFileInfo(source).isFile()) {
        qWarning() << "moveGroupFile: nothing at" << source;
        return QString();
    }
    const QDir dir(folder);
    if (!dir.exists() && !QDir().mkpath(dir.absolutePath())) {
        qWarning() << "moveGroupFile: cannot make" << folder;
        return QString();
    }
    const QString path = freeGroupFilePath(folder, fileName, tag);
    if (QFileInfo::exists(path)) {
        return QString();
    }
    // QFile::rename refuses a path where a file is, copies across volumes itself, and leaves the
    // source as it was, with no copy, when it cannot.
    QFile file(source);
    if (!file.rename(path)) {
        qWarning() << "moveGroupFile: cannot move to" << path << file.errorString();
        return QString();
    }
    return path;
}

} // namespace Air
