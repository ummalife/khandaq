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

// KHANDAQ (0.2.91): the window reads and writes the files of the user off its thread, in the
// order it asks (Air::FileSteps on Air::fileReads). What the system holds, as the privacy question
// of macOS holds Downloads and a FIFO holds open() here, holds the read, never the window, and
// what comes after the read waits for it. The window's own steps (Widget::dispatchFile, the files
// of groups) need the whole application; what they run off the thread is tested here.

#include "src/core/toxfile.h"
#include "src/model/air/airfilesteps.h"
#include "src/model/air/airmedia.h"

#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QFileInfo>
#include <QStringList>
#include <QTemporaryDir>
#include <QThread>
#include <QThreadPool>
#include <QtConcurrent/QtConcurrentRun>
#include <QSemaphore>
#include <QtTest/QtTest>

#include <atomic>
#include <initializer_list>
#include <memory>
#include <tuple>

#ifdef Q_OS_UNIX
#include <cerrno>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <thread>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

namespace {
using Finish = Air::FileSteps::Finish;

bool writeBytes(const QString& path, const QByteArray& bytes)
{
    QFile out(path);
    return out.open(QIODevice::WriteOnly) && out.write(bytes) == bytes.size();
}

QByteArray bytesOf(const QString& path)
{
    QFile in(path);
    return in.open(QIODevice::ReadOnly) ? in.readAll() : QByteArray();
}

#ifdef Q_OS_UNIX
/**
 * Lets go a reader that waits in open() on the FIFO at path: a FIFO opens for writing without
 * waiting only while it has a reader, and closed at once it gives that reader its end. Tries for
 * withinMs, as the reader may not be there yet.
 * @return Whether a reader waited
 */
bool letReaderGo(const QString& path, int withinMs)
{
    const QByteArray name = QFile::encodeName(path);
    QElapsedTimer waited;
    waited.start();
    for (;;) {
        const int fd = ::open(name.constData(), O_WRONLY | O_NONBLOCK);
        if (fd >= 0) {
            ::close(fd);
            return true;
        }
        if (errno != ENXIO || waited.elapsed() >= withinMs) {
            return false;
        }
        QThread::msleep(10);
    }
}

/**
 * Should the window's thread open the FIFO at path, it would wait there for a writer for good:
 * after afterMs one comes from here, and the test fails rather than hangs.
 */
class Rescue
{
public:
    Rescue(const QString& path_, int afterMs_)
        : path{path_}
        , afterMs{afterMs_}
        , watch{[this] { run(); }}
    {
    }

    ~Rescue()
    {
        end();
    }

    Rescue(const Rescue&) = delete;
    Rescue& operator=(const Rescue&) = delete;

    /** Ends the watch. @return Whether a writer had to come */
    bool end()
    {
        {
            std::lock_guard<std::mutex> lock(mutex);
            done = true;
        }
        stop.notify_all();
        if (watch.joinable()) {
            watch.join();
        }
        return came;
    }

private:
    void run()
    {
        std::unique_lock<std::mutex> lock(mutex);
        if (stop.wait_for(lock, std::chrono::milliseconds(afterMs), [this] { return done; })) {
            return;
        }
        lock.unlock();
        came = letReaderGo(path, 1000);
    }

    const QString path;
    const int afterMs;
    std::mutex mutex;
    std::condition_variable stop;
    bool done = false;
    bool came = false;
    std::thread watch;
};

/**
 * Holds every thread of Air::fileReads in open() on a FIFO of its own, as the system holds a read
 * of a file in Downloads until its question is answered, until letGo.
 */
class HeldReads
{
public:
    explicit HeldReads(const QString& folder)
    {
        const int threads = Air::fileReads().maxThreadCount();
        for (int i = 0; i < threads; ++i) {
            const QString path = QDir(folder).filePath(QStringLiteral("held %1").arg(i));
            if (::mkfifo(QFile::encodeName(path).constData(), 0600) != 0) {
                return;
            }
            paths << path;
            reads << QtConcurrent::run(&Air::fileReads(), [path]() {
                QFile held(path);
                std::ignore = held.open(QIODevice::ReadOnly);
            });
        }
    }

    ~HeldReads()
    {
        letGo();
    }

    HeldReads(const HeldReads&) = delete;
    HeldReads& operator=(const HeldReads&) = delete;

    /** Whether each thread of the reads took one of the holds, within a few seconds. */
    bool holding() const
    {
        QElapsedTimer waited;
        waited.start();
        while (Air::fileReads().activeThreadCount() < Air::fileReads().maxThreadCount()) {
            if (paths.size() < Air::fileReads().maxThreadCount() || waited.elapsed() > 5000) {
                return false;
            }
            QThread::msleep(10);
        }
        return true;
    }

    /** Lets every hold go. @return Whether each waited in open(), and ended */
    bool letGo()
    {
        bool waited = true;
        for (const QString& path : paths) {
            waited = letReaderGo(path, 5000) && waited;
        }
        paths.clear();
        QElapsedTimer ending;
        ending.start();
        for (const QFuture<void>& read : reads) {
            while (!read.isFinished() && ending.elapsed() < 5000) {
                QThread::msleep(10);
            }
            waited = read.isFinished() && waited;
        }
        reads.clear();
        return waited;
    }

private:
    QStringList paths;
    QList<QFuture<void>> reads;
};
#endif
} // namespace

class TestAirFileSteps : public QObject
{
    Q_OBJECT

private slots:
    void aReadKeepsOffTheWindowAndWhatComesAfterItWaitsForIt();
    void theStepsAreIdleOnlyWithNothingToRun();
    void whatAStepAsksComesRightAfterItAsACallWould();
    void stepsThatGoWhileTheirReadIsHeldGoAtOnceAndLeaveNothingToRun();
    void aFileOfAGroupIsWrittenOnTheThreadsOfTheFilesUnderAFreeName();
    void theFilesOfAGroupStayInAFolderOfItsOwnInKhandaqGroups();
    void aFileOfAGroupNeverGoesOverAFileThere();
    void aHeldFileIsWrittenWholeAndOnlyWhereNothingIs();
    void aHeldFileMovesFromTheCacheWholeAndOnlyWhereNothingIs();
    void aCopyIntoSavedMessagesIsWholeBesideWhatIsThereAndLeavesItsSource();
    void aGroupFileByItsPathMovesOrGoes();
    void anOfferIsPlannedOnTheThreadsOfTheFiles();
    void anOfferAgainGoesOnInThePlaceThePersonChoseAsTheirs();
    void aReadThatRunsAsTheApplicationEndsIsWaitedForAndAQueuedOneDropped();
    void aReadTheSystemHoldsHoldsTheEndNoLongerThanItsWait();
};

/**
 * KHANDAQ (MED-07): idle while nothing runs or waits, so that a text of a person waits behind an offer still read and
 * comes after its entry (Widget::onFriendMessageReceived).
 */
void TestAirFileSteps::theStepsAreIdleOnlyWithNothingToRun()
{
    Air::FileSteps steps;
    QVERIFY(steps.idle());
    QStringList done;
    // A step with nothing before it runs at once and leaves them idle.
    steps.then([&done]() { done << QStringLiteral("at once"); });
    QCOMPARE(done, QStringList{QStringLiteral("at once")});
    QVERIFY(steps.idle());
    // A read keeps them busy until what it gives ran, and a step asked meanwhile waits behind it.
    QSemaphore hold;
    steps.read([&hold]() -> Finish {
        hold.acquire();
        return []() {};
    });
    QVERIFY(!steps.idle());
    steps.then([&done]() { done << QStringLiteral("after the read"); });
    QCOMPARE(done.size(), 1);
    hold.release();
    QTRY_COMPARE(done.size(), 2);
    QCOMPARE(done.last(), QStringLiteral("after the read"));
    QTRY_VERIFY(steps.idle());
}

/** A read the system holds holds neither the window nor its turn: what comes after waits. */
void TestAirFileSteps::aReadKeepsOffTheWindowAndWhatComesAfterItWaitsForIt()
{
#ifndef Q_OS_UNIX
    QSKIP("A FIFO holds open() here as the system holds it");
#else
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("IMG_0414.png"));
    QVERIFY(::mkfifo(QFile::encodeName(path).constData(), 0600) == 0);

    Air::FileSteps steps;
    QStringList done;
    QThread* readOn = nullptr;
    Rescue rescue(path, 10000);
    QElapsedTimer took;
    took.start();
    steps.read([path, &done, &readOn]() -> Finish {
        readOn = QThread::currentThread();
        QFile held(path);
        const bool opened = held.open(QIODevice::ReadOnly);
        return [opened, &done]() {
            done << (opened ? QStringLiteral("read") : QStringLiteral("not opened"));
        };
    });
    steps.then([&done]() { done << QStringLiteral("after"); });
    QVERIFY2(took.elapsed() < 1000, "The window waited for the read");
    QTest::qWait(200);
    // The read waits in open(), and the step after it waits for the read.
    QVERIFY(done.isEmpty());
    QVERIFY2(!rescue.end(), "The window's thread opened the file and waited there");
    QVERIFY2(letReaderGo(path, 5000), "No read waited in open()");
    QTRY_COMPARE(done, (QStringList{QStringLiteral("read"), QStringLiteral("after")}));
    QVERIFY(readOn != nullptr);
    QVERIFY(readOn != QThread::currentThread());
#endif
}

/**
 * The steps go as calls would: what a step or what follows a read asks runs right after it, before
 * the steps that waited, and a step asked while nothing waits runs at once.
 */
void TestAirFileSteps::whatAStepAsksComesRightAfterItAsACallWould()
{
    Air::FileSteps steps;
    QStringList done;
    steps.then([&steps, &done]() {
        done << QStringLiteral("a");
        steps.read([&steps, &done]() -> Finish {
            return [&steps, &done]() {
                done << QStringLiteral("read");
                steps.then([&done]() { done << QStringLiteral("asked by the read"); });
            };
        });
        steps.then([&done]() { done << QStringLiteral("asked by a"); });
    });
    // Asked while the read goes: after what a asked.
    steps.then([&done]() { done << QStringLiteral("b"); });
    QCOMPARE(done, QStringList{QStringLiteral("a")});
    QTRY_COMPARE(done, (QStringList{QStringLiteral("a"), QStringLiteral("read"),
                                    QStringLiteral("asked by the read"),
                                    QStringLiteral("asked by a"), QStringLiteral("b")}));
    steps.then([&done]() { done << QStringLiteral("c"); });
    QCOMPARE(done.last(), QStringLiteral("c"));
}

/**
 * Steps that go, as with their window, while their read waits in open() go at once: what the read
 * gives never runs, nor the steps after it.
 */
void TestAirFileSteps::stepsThatGoWhileTheirReadIsHeldGoAtOnceAndLeaveNothingToRun()
{
#ifndef Q_OS_UNIX
    QSKIP("A FIFO holds open() here as the system holds it");
#else
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString path = dir.filePath(QStringLiteral("Khandaq Groups"));
    QVERIFY(::mkfifo(QFile::encodeName(path).constData(), 0600) == 0);

    bool finished = false;
    bool after = false;
    std::atomic<bool> readEnded{false};
    std::unique_ptr<Air::FileSteps> steps(new Air::FileSteps);
    Rescue rescue(path, 10000);
    steps->read([path, &readEnded, &finished]() -> Finish {
        QFile held(path);
        std::ignore = held.open(QIODevice::ReadOnly);
        readEnded = true;
        return [&finished]() { finished = true; };
    });
    steps->then([&after]() { after = true; });
    QVERIFY2(!rescue.end(), "The window's thread opened the file and waited there");
    QTest::qWait(100);

    QElapsedTimer took;
    took.start();
    steps.reset();
    QVERIFY2(took.elapsed() < 1000, "The steps waited for their read as they went");
    QVERIFY2(letReaderGo(path, 5000), "No read waited in open()");
    QTRY_VERIFY(readEnded);
    QTest::qWait(200);
    QVERIFY2(!finished, "What a read gave ran after its steps went");
    QVERIFY(!after);
#endif
}

/**
 * A file of a group waits for the threads of the files, held by the system here, and nothing of it
 * is on the disk until one is free, not even its folder; then it goes there, beside a file of its
 * name (Widget::onGroupFileReceived).
 */
void TestAirFileSteps::aFileOfAGroupIsWrittenOnTheThreadsOfTheFilesUnderAFreeName()
{
#ifndef Q_OS_UNIX
    QSKIP("A FIFO holds open() here as the system holds it");
#else
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString folder = dir.filePath(QStringLiteral("Khandaq Groups/Builders"));
    const QByteArray plan("The plan of the house, floor by floor.");

    HeldReads held(dir.path());
    QVERIFY(held.holding());
    Air::FileSteps steps;
    QString written;
    QThread* writtenOn = nullptr;
    QElapsedTimer took;
    took.start();
    steps.read([folder, plan, &written, &writtenOn]() -> Finish {
        writtenOn = QThread::currentThread();
        const QString path =
            Air::writeGroupFile(folder, QStringLiteral("plan.txt"), plan, QString());
        return [path, &written]() { written = path; };
    });
    QVERIFY2(took.elapsed() < 1000, "The window waited for the threads of the files");
    QTest::qWait(200);
    QVERIFY(written.isEmpty());
    QVERIFY2(!QFileInfo::exists(folder), "The folder was made before a thread of the files was free");

    QVERIFY2(held.letGo(), "The threads of the files were not held");
    QTRY_VERIFY(!written.isEmpty());
    QVERIFY(writtenOn != QThread::currentThread());
    QCOMPARE(written, QDir(folder).filePath(QStringLiteral("plan.txt")));
    QCOMPARE(bytesOf(written), plan);
    // Another of its name goes beside it, and the first stays as it is.
    const QString beside =
        Air::writeGroupFile(folder, QStringLiteral("plan.txt"), QByteArray("Another plan."),
                            QString());
    QCOMPARE(beside, QDir(folder).filePath(QStringLiteral("plan (1).txt")));
    QCOMPARE(bytesOf(beside), QByteArray("Another plan."));
    QCOMPARE(bytesOf(written), plan);
#endif
}

/**
 * KHANDAQ (15.12.2026): the files of a group go to a folder of its own in Khandaq Groups, named as
 * the group shows its name, a character a folder cannot have made "_"; a name that would be no
 * folder of its own there, the folder of its id.
 */
void TestAirFileSteps::theFilesOfAGroupStayInAFolderOfItsOwnInKhandaqGroups()
{
    const QString base = QStringLiteral("/Users/me/Downloads");
    const QString groups = base + QStringLiteral("/Khandaq Groups/");
    const QString id = QStringLiteral("ab12cd34ef56ab78");
    QCOMPARE(Air::groupFilesFolder(base, QStringLiteral("Builders"), id),
             groups + QStringLiteral("Builders"));
    QCOMPARE(Air::groupFilesFolder(base, QStringLiteral("Plans: 2027/28 <draft>"), id),
             groups + QStringLiteral("Plans_ 2027_28 _draft_"));
    QCOMPARE(Air::groupFilesFolder(base, QStringLiteral("..notes. 2"), id),
             groups + QStringLiteral("..notes. 2"));
    QCOMPARE(Air::groupFilesFolder(base, QStringLiteral("..\\..\\Desktop"), id),
             groups + QStringLiteral(".._.._Desktop"));
    for (const QString& name :
         {QString(), QStringLiteral("."), QStringLiteral(".."), QStringLiteral("..."),
          QStringLiteral(". ."), QStringLiteral(".. ."), QStringLiteral(" .. ")}) {
        QCOMPARE(Air::groupFilesFolder(base, name, id), groups + id);
    }
    // Written there, a file of such a group stays inside Khandaq Groups.
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    QVERIFY(QDir().mkpath(dir.filePath(QStringLiteral("Khandaq Groups"))));
    const QString written =
        Air::writeGroupFile(Air::groupFilesFolder(dir.path(), QStringLiteral(".."), id),
                            QStringLiteral("plan.txt"), QByteArray("plan"), QString());
    const QString inItsFolder =
        dir.filePath(QStringLiteral("Khandaq Groups/") + id + QStringLiteral("/plan.txt"));
    QCOMPARE(QFileInfo(written).canonicalFilePath(), QFileInfo(inItsFolder).canonicalFilePath());
    QVERIFY(!QFileInfo::exists(dir.filePath(QStringLiteral("plan.txt"))));
}

/**
 * KHANDAQ (15.12.2026): a file of a group never goes over a file there. Once "name (1)" to
 * "name (999)" are taken it takes a name of its own, "name (tag).ext", the window passing the
 * start of its msgId; where that one is taken too, nothing is written or moved, the core's file of
 * it goes, and every file there stays as it was. A copy into Saved Messages leaves a file named as
 * its part.
 */
void TestAirFileSteps::aFileOfAGroupNeverGoesOverAFileThere()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString folder = dir.filePath(QStringLiteral("Khandaq Groups/Builders"));
    QVERIFY(QDir().mkpath(folder));
    const QDir there(folder);
    const QByteArray kept("kept");
    QVERIFY(writeBytes(there.filePath(QStringLiteral("plan.txt")), kept));
    for (int i = 1; i < 1000; ++i) {
        QVERIFY(writeBytes(there.filePath(QStringLiteral("plan (%1).txt").arg(i)), kept));
    }
    const QString tag = QStringLiteral("0123456789abcdef");
    const QString tagged = there.filePath(QStringLiteral("plan (0123456789abcdef).txt"));
    QCOMPARE(Air::freeGroupFilePath(folder, QStringLiteral("plan.txt"), tag), tagged);

    // With no tag the only name left is the file's own, which is taken: nothing goes over it.
    QCOMPARE(Air::writeGroupFile(folder, QStringLiteral("plan.txt"), QByteArray("new"), QString()),
             QString());
    QCOMPARE(bytesOf(there.filePath(QStringLiteral("plan.txt"))), kept);

    // With its tag, in memory: the name of its own.
    Air::GroupFileBytes inMemory;
    inMemory.data = QByteArray("new");
    inMemory.size = inMemory.data.size();
    QCOMPARE(Air::putGroupFile(folder, QStringLiteral("plan.txt"), inMemory, tag), tagged);
    QCOMPARE(bytesOf(tagged), QByteArray("new"));

    // That name taken too: nothing is written or moved there, and the file there stays.
    QCOMPARE(Air::writeGroupFile(folder, QStringLiteral("plan.txt"), QByteArray("again"), tag),
             QString());
    const QString cached = dir.filePath(QStringLiteral("ab12.whole"));
    QVERIFY(writeBytes(cached, QByteArray("moved")));
    QCOMPARE(Air::moveGroupFile(folder, QStringLiteral("plan.txt"), cached, tag), QString());
    QCOMPARE(bytesOf(cached), QByteArray("moved"));
    Air::GroupFileBytes byPath;
    byPath.path = cached;
    byPath.size = 5;
    QCOMPARE(Air::putGroupFile(folder, QStringLiteral("plan.txt"), byPath, tag), QString());
    QVERIFY(!QFileInfo::exists(cached));
    QCOMPARE(bytesOf(tagged), QByteArray("new"));

    // By its path with a tag of its own: moved to its name.
    QVERIFY(writeBytes(cached, QByteArray("moved")));
    const QString moved = Air::putGroupFile(folder, QStringLiteral("plan.txt"), byPath,
                                            QStringLiteral("fedcba9876543210"));
    QCOMPARE(moved, there.filePath(QStringLiteral("plan (fedcba9876543210).txt")));
    QCOMPARE(bytesOf(moved), QByteArray("moved"));
    QVERIFY(!QFileInfo::exists(cached));

    // Every file that was there is as it was.
    QCOMPARE(bytesOf(there.filePath(QStringLiteral("plan.txt"))), kept);
    for (int i = 1; i < 1000; ++i) {
        QCOMPARE(bytesOf(there.filePath(QStringLiteral("plan (%1).txt").arg(i))), kept);
    }
    QCOMPARE(there.entryList(QDir::Files).size(), 1002);

    // Saved Messages: a file named as the part of a copy stays as it was, beside the copy.
    const QString saved = dir.filePath(QStringLiteral("me.saved"));
    QVERIFY(QDir().mkpath(saved));
    const QString notPart = QDir(saved).filePath(QStringLiteral("notes.pdf.kqcopy"));
    QVERIFY(writeBytes(notPart, QByteArray("not a part")));
    const QString source = dir.filePath(QStringLiteral("notes.pdf"));
    const QByteArray notes(70000, 'n');
    QVERIFY(writeBytes(source, notes));
    const QString copy = Air::copyIntoFolder(saved, QStringLiteral("notes.pdf"), source);
    QCOMPARE(copy, QDir(saved).filePath(QStringLiteral("notes.pdf")));
    QCOMPARE(bytesOf(copy), notes);
    QCOMPARE(bytesOf(notPart), QByteArray("not a part"));
    QCOMPARE(QDir(saved).entryList(QDir::Files, QDir::Name),
             (QStringList{QStringLiteral("notes.pdf"), QStringLiteral("notes.pdf.kqcopy")}));
}

/**
 * Accept on a held file of Khandaq Community (as the window wrote one until X-5): the file goes
 * whole where nothing is, or nothing goes, and the hold keeps it for Accept again.
 */
void TestAirFileSteps::aHeldFileIsWrittenWholeAndOnlyWhereNothingIs()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QByteArray photo("a photo of the mosque at dawn");
    // A folder that cannot be made, under a file: nothing is written, and no folder is left.
    const QString blocker = dir.filePath(QStringLiteral("blocker"));
    QVERIFY(writeBytes(blocker, QByteArray("x")));
    const QString underFile = QDir(blocker).filePath(QStringLiteral("Khandaq Community"));
    QCOMPARE(Air::writeGroupFile(underFile, QStringLiteral("dawn.jpg"), photo, QString()),
             QString());
    QVERIFY(!QFileInfo::exists(underFile));

    const QString folder = dir.filePath(QStringLiteral("Khandaq Groups/Khandaq Community"));
    const QString first = Air::writeGroupFile(folder, QStringLiteral("dawn.jpg"), photo, QString());
    QCOMPARE(first, QDir(folder).filePath(QStringLiteral("dawn.jpg")));
    QCOMPARE(bytesOf(first), photo);
    // Never over a file there: beside it.
    const QString second =
        Air::writeGroupFile(folder, QStringLiteral("dawn.jpg"), QByteArray("dusk"), QString());
    QCOMPARE(second, QDir(folder).filePath(QStringLiteral("dawn (1).jpg")));
    QCOMPARE(bytesOf(first), photo);
    QCOMPARE(bytesOf(second), QByteArray("dusk"));
}

/**
 * KHANDAQ (task 14): Show on a held file of Khandaq Community moves it from the profile's cache to
 * the folder of its group: whole, beside a file of its name, never over it; one that is not there, or
 * a folder that cannot be made, moves nothing and leaves the cache as it was.
 */
void TestAirFileSteps::aHeldFileMovesFromTheCacheWholeAndOnlyWhereNothingIs()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString cache = dir.filePath(QStringLiteral("cache/held-files/me"));
    const QByteArray photo("a photo of the mosque at dawn");
    const QString cached =
        Air::writeGroupFile(cache, QStringLiteral("ab12.held"), photo, QString());
    QCOMPARE(cached, QDir(cache).filePath(QStringLiteral("ab12.held")));

    // Under a file nothing can be made: the cache keeps it.
    const QString blocker = dir.filePath(QStringLiteral("blocker"));
    QVERIFY(writeBytes(blocker, QByteArray("x")));
    QCOMPARE(Air::moveGroupFile(QDir(blocker).filePath(QStringLiteral("Khandaq Community")),
                                QStringLiteral("dawn.jpg"), cached),
             QString());
    QCOMPARE(bytesOf(cached), photo);

    const QString folder = dir.filePath(QStringLiteral("Khandaq Groups/Khandaq Community"));
    QVERIFY(QDir().mkpath(folder));
    QVERIFY(writeBytes(QDir(folder).filePath(QStringLiteral("dawn.jpg")), QByteArray("dusk")));
    const QString moved = Air::moveGroupFile(folder, QStringLiteral("dawn.jpg"), cached);
    QCOMPARE(moved, QDir(folder).filePath(QStringLiteral("dawn (1).jpg")));
    QCOMPARE(bytesOf(moved), photo);
    QCOMPARE(bytesOf(QDir(folder).filePath(QStringLiteral("dawn.jpg"))), QByteArray("dusk"));
    QVERIFY(!QFileInfo::exists(cached));
    // Gone from the cache already: nothing moves again.
    QCOMPARE(Air::moveGroupFile(folder, QStringLiteral("dawn.jpg"), cached), QString());
}

/**
 * KHANDAQ (task 14, desktop part 2, G6): a file kept in Saved Messages is a copy in the folder of
 * saved files: whole, made with the folder, beside a file of its name and never over it, and the
 * file chosen stays as it was; one that is not there, or a folder that cannot be made, gives no
 * copy and leaves nothing behind.
 */
void TestAirFileSteps::aCopyIntoSavedMessagesIsWholeBesideWhatIsThereAndLeavesItsSource()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString source = dir.filePath(QStringLiteral("Desktop/plan.pdf"));
    QVERIFY(QDir().mkpath(QFileInfo(source).absolutePath()));
    const QByteArray plan(70000, 'q');
    QVERIFY(writeBytes(source, plan));
    const QString folder = dir.filePath(QStringLiteral("me.saved"));

    const QString first = Air::copyIntoFolder(folder, QStringLiteral("plan.pdf"), source);
    QCOMPARE(first, QDir(folder).filePath(QStringLiteral("plan.pdf")));
    QCOMPARE(bytesOf(first), plan);
    QCOMPARE(bytesOf(source), plan);
    const QString second = Air::copyIntoFolder(folder, QStringLiteral("plan.pdf"), source);
    QCOMPARE(second, QDir(folder).filePath(QStringLiteral("plan (1).pdf")));
    QCOMPARE(bytesOf(second), plan);
    QCOMPARE(bytesOf(first), plan);

    // Nothing to copy, or nowhere to put it: no copy, and no part of one.
    const QString gone = dir.filePath(QStringLiteral("gone.pdf"));
    QCOMPARE(Air::copyIntoFolder(folder, QStringLiteral("gone.pdf"), gone), QString());
    const QString blocker = dir.filePath(QStringLiteral("blocker"));
    QVERIFY(writeBytes(blocker, QByteArray("x")));
    QCOMPARE(Air::copyIntoFolder(QDir(blocker).filePath(QStringLiteral("saved")),
                                 QStringLiteral("plan.pdf"), source),
             QString());
    QCOMPARE(QDir(folder).entryList(QDir::Files, QDir::Name),
             (QStringList{QStringLiteral("plan (1).pdf"), QStringLiteral("plan.pdf")}));
}

/**
 * KHANDAQ (task 14, desktop part 2): a file of a group the core handed over by its path moves where
 * the file goes, beside a file of its name; one that can go nowhere is deleted, and so is one dropped.
 * One in memory is written as before.
 */
void TestAirFileSteps::aGroupFileByItsPathMovesOrGoes()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString folder = dir.filePath(QStringLiteral("Khandaq Groups/Study circle"));
    QVERIFY(QDir().mkpath(folder));
    QVERIFY(writeBytes(QDir(folder).filePath(QStringLiteral("lecture.mp4")), QByteArray("old")));
    const QByteArray lecture(80000, 'l');
    Air::GroupFileBytes bytes;
    bytes.path = dir.filePath(QStringLiteral("ab12.whole"));
    bytes.size = lecture.size();
    QVERIFY(writeBytes(bytes.path, lecture));

    const QString moved =
        Air::putGroupFile(folder, QStringLiteral("lecture.mp4"), bytes, QString());
    QCOMPARE(moved, QDir(folder).filePath(QStringLiteral("lecture (1).mp4")));
    QCOMPARE(bytesOf(moved), lecture);
    QVERIFY(!QFileInfo::exists(bytes.path));

    // Nowhere to go: the file of the core goes.
    QVERIFY(writeBytes(bytes.path, lecture));
    const QString blocker = dir.filePath(QStringLiteral("blocker"));
    QVERIFY(writeBytes(blocker, QByteArray("x")));
    QCOMPARE(Air::putGroupFile(QDir(blocker).filePath(QStringLiteral("group")),
                               QStringLiteral("lecture.mp4"), bytes, QString()),
             QString());
    QVERIFY(!QFileInfo::exists(bytes.path));
    // Dropped: the same.
    QVERIFY(writeBytes(bytes.path, lecture));
    Air::dropGroupFile(bytes);
    QVERIFY(!QFileInfo::exists(bytes.path));

    // In memory: written.
    Air::GroupFileBytes inMemory;
    inMemory.data = QByteArray("a voice note");
    inMemory.size = inMemory.data.size();
    const QString written =
        Air::putGroupFile(folder, QStringLiteral("note.opus"), inMemory, QString());
    QCOMPARE(bytesOf(written), inMemory.data);
}

/**
 * What an offer of a file of the person goes on with, and where the downloads rule takes it, is
 * read off the window (Widget::dispatchFile): held by the system, nothing of it is read or made.
 */
void TestAirFileSteps::anOfferIsPlannedOnTheThreadsOfTheFiles()
{
#ifndef Q_OS_UNIX
    QSKIP("A FIFO holds open() here as the system holds it");
#else
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QDir downloads(dir.filePath(QStringLiteral("Downloads")));
    QVERIFY(QDir().mkpath(downloads.path()));

    // A film that stopped after 1000 of its 5000 bytes, accepted: its part is in Downloads.
    const QString part = Air::partFilePath(downloads.filePath(QStringLiteral("film.mkv")));
    QVERIFY(writeBytes(part, QByteArray(1000, 'f')));
    Air::OfferFacts again;
    again.id = QByteArray(32, 'f');
    again.size = 5000;
    again.fileName = QStringLiteral("film.mkv");
    again.known = true;
    again.here.id = again.id;
    again.here.size = again.size;
    again.here.status = ToxFile::BROKEN;
    again.here.accepted = true;
    again.shownPath = part;
    again.shownStamp = Air::fileStampAt(part);
    // The same, but a file that came later goes to that path too: from the start beside it.
    Air::OfferFacts beside = again;
    beside.laterGoesThere = true;
    // A new file the downloads rule takes, where a file of its name is already.
    QVERIFY(writeBytes(downloads.filePath(QStringLiteral("notes.txt")), QByteArray("kept")));
    Air::OfferFacts fresh;
    fresh.id = QByteArray(32, 'n');
    fresh.size = 10;
    fresh.fileName = QStringLiteral("notes.txt");
    fresh.acceptFolder = downloads.path();
    // A voice note: into the folder of the app, made for it.
    Air::OfferFacts voice;
    voice.id = QByteArray(32, 'v');
    voice.size = 2048;
    voice.fileName = QStringLiteral("voice_3F9A.file.m4a");
    voice.acceptFolder = dir.filePath(QStringLiteral("app/voice"));
    voice.makeFolder = true;
    // One the person declined, waiting for its sender: never by itself, whatever the rule says.
    Air::OfferFacts declined = fresh;
    declined.id = QByteArray(32, 'd');
    declined.fileName = QStringLiteral("declined.txt");
    declined.continued = true;
    declined.refused = true;

    HeldReads held(dir.path());
    QVERIFY(held.holding());
    Air::FileSteps steps;
    QList<Air::OfferPlan> plans;
    QThread* plannedOn = nullptr;
    for (const Air::OfferFacts& facts : {again, beside, fresh, voice, declined}) {
        steps.read([facts, &plans, &plannedOn]() -> Finish {
            plannedOn = QThread::currentThread();
            const Air::OfferPlan plan = Air::offerPlan(facts);
            return [plan, &plans]() { plans << plan; };
        });
    }
    QTest::qWait(200);
    QVERIFY(plans.isEmpty());
    QVERIFY2(!QFileInfo::exists(voice.acceptFolder),
             "The folder was made before a thread of the files was free");

    QVERIFY2(held.letGo(), "The threads of the files were not held");
    QTRY_COMPARE(plans.size(), 5);
    QVERIFY(plannedOn != QThread::currentThread());

    // It goes on in its part from what came.
    QCOMPARE(plans.at(0).resume.step, Air::FileResume::Step::GoOn);
    QCOMPARE(plans.at(0).resume.offset, qint64(1000));
    QCOMPARE(plans.at(0).goOnPath, part);
    QVERIFY(plans.at(0).acceptPath.isEmpty());
    // From the start in a free part beside it, and the part of before stays as it is.
    QCOMPARE(plans.at(1).resume.step, Air::FileResume::Step::GoOn);
    QVERIFY(plans.at(1).resume.newPath);
    QCOMPARE(plans.at(1).resume.offset, qint64(0));
    QCOMPARE(plans.at(1).goOnPath,
             Air::partFilePath(downloads.filePath(QStringLiteral("film (1).mkv"))));
    QCOMPARE(QFileInfo(part).size(), qint64(1000));
    // The new one beside the file of its name, where it can be written; the probe leaves nothing.
    QCOMPARE(plans.at(2).resume.step, Air::FileResume::Step::NewEntry);
    QCOMPARE(plans.at(2).acceptPath, downloads.filePath(QStringLiteral("notes (1).txt")));
    QVERIFY(!QFileInfo::exists(Air::partFilePath(plans.at(2).acceptPath)));
    QCOMPARE(bytesOf(downloads.filePath(QStringLiteral("notes.txt"))), QByteArray("kept"));
    // The voice note in its folder, made for it.
    QCOMPARE(plans.at(3).acceptPath,
             QDir(voice.acceptFolder).filePath(QStringLiteral("voice_3F9A.file.m4a")));
    QVERIFY(QFileInfo(voice.acceptFolder).isDir());
    // The declined one waits for the person's tap.
    QCOMPARE(plans.at(4).resume.step, Air::FileResume::Step::AskAgain);
    QVERIFY(plans.at(4).acceptPath.isEmpty());
#endif
}

/**
 * KHANDAQ (30.11.2026): as the application ends (Air::endFileReads), a read that runs is waited for,
 * as a preview inside the image plugins of Qt has to be before the process destroys their statics,
 * and one still queued is dropped.
 */
void TestAirFileSteps::aReadThatRunsAsTheApplicationEndsIsWaitedForAndAQueuedOneDropped()
{
    QThreadPool& reads = Air::fileReads();
    QVERIFY(reads.waitForDone(5000));
    const int threads = reads.maxThreadCount();
    std::atomic<int> started{0};
    std::atomic<int> ended{0};
    std::atomic<bool> queuedRan{false};
    for (int i = 0; i < threads; ++i) {
        std::ignore = QtConcurrent::run(&reads, [&started, &ended]() {
            ++started;
            QThread::msleep(300);
            ++ended;
        });
    }
    // Every thread is taken: this one waits in the queue. A cleared one never ends, so nothing
    // here waits for its future.
    std::ignore = QtConcurrent::run(&reads, [&queuedRan]() { queuedRan = true; });
    QElapsedTimer waited;
    waited.start();
    while (started < threads && waited.elapsed() < 5000) {
        QThread::msleep(5);
    }
    QCOMPARE(started.load(), threads);

    QVERIFY(Air::endFileReads(Air::fileReadsEndWaitMs));
    QCOMPARE(ended.load(), threads);
    // Dropped: nothing runs it later either.
    QVERIFY(reads.waitForDone(1000));
    QThread::msleep(50);
    QVERIFY(!queuedRan);
}

/** A read the system holds back holds the end of the application no longer than its wait. */
void TestAirFileSteps::aReadTheSystemHoldsHoldsTheEndNoLongerThanItsWait()
{
#ifndef Q_OS_UNIX
    QSKIP("A FIFO holds open() here as the system holds it");
#else
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    HeldReads held(dir.path());
    QVERIFY(held.holding());

    QElapsedTimer ending;
    ending.start();
    QVERIFY(!Air::endFileReads(200));
    const qint64 took = ending.elapsed();
    QVERIFY2(took >= 150 && took < 2000, qPrintable(QString::number(took)));
    QVERIFY(held.letGo());
#endif
}

/**
 * KHANDAQ (15.12.2026): an offer again of a file the person put where they chose (Save as) goes on
 * there as theirs, and only such a one; one that waits for Accept again goes on nowhere.
 */
void TestAirFileSteps::anOfferAgainGoesOnInThePlaceThePersonChoseAsTheirs()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString part = Air::partFilePath(dir.filePath(QStringLiteral("film.mkv")));
    QVERIFY(writeBytes(part, QByteArray(1000, 'f')));
    Air::OfferFacts facts;
    facts.id = QByteArray(32, 'f');
    facts.size = 5000;
    facts.fileName = QStringLiteral("film.mkv");
    facts.known = true;
    facts.here.id = facts.id;
    facts.here.size = facts.size;
    facts.here.status = ToxFile::BROKEN;
    facts.here.accepted = true;
    facts.shownPath = part;
    facts.shownStamp = Air::fileStampAt(part);

    Air::OfferPlan plan = Air::offerPlan(facts);
    QVERIFY(plan.resume.step == Air::FileResume::Step::GoOn);
    QCOMPARE(plan.goOnPath, part);
    QVERIFY(!plan.goOnPlaceChosen);
    facts.placeChosen = true;
    plan = Air::offerPlan(facts);
    QVERIFY(plan.resume.step == Air::FileResume::Step::GoOn);
    QCOMPARE(plan.goOnPath, part);
    QVERIFY(plan.goOnPlaceChosen);
    facts.continued = true;
    facts.refused = true;
    plan = Air::offerPlan(facts);
    QVERIFY(plan.resume.step != Air::FileResume::Step::GoOn);
    QVERIFY(!plan.goOnPlaceChosen);
}

QTEST_GUILESS_MAIN(TestAirFileSteps)
#include "airfilesteps_test.moc"
