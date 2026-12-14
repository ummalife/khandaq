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

// KHANDAQ (beta ideas 2026-11-20): what macOS asks the app to open, routed as a start argument is.

#include "src/platform/fileopenrouter.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QFileOpenEvent>
#include <QStringList>
#include <QTemporaryDir>
#include <QUrl>
#include <QtTest/QtTest>

namespace {
const QString toxId = QStringLiteral(
    "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39218F515C39A6");

QCoreApplication* app()
{
    return QCoreApplication::instance();
}

/** Sends an open event to the application, as the system does; true when a filter took it. */
bool sendOpen(QFileOpenEvent& event)
{
    return QCoreApplication::sendEvent(app(), &event);
}
} // namespace

class TestFileOpenRouter : public QObject
{
    Q_OBJECT

private slots:
    void aLinkAndAProfileFileAreRequests();
    void anythingElseIsNoRequest();
    void aFileThereIsIsOneToShare();
    void whatComesBeforeAWindowWaitsInOrder();
    void whatATakerCannotTakeYetWaitsOn();
    void otherEventsPassThrough();
};

/** @brief A tox: link as it was clicked, and a .tox file by its path or its file: URL. */
void TestFileOpenRouter::aLinkAndAProfileFileAreRequests()
{
    FileOpenRouter::Request request;
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QUrl(QStringLiteral("tox:") + toxId)),
                                      &request));
    QVERIFY(!request.profileFile);
    QCOMPARE(request.target, QStringLiteral("tox:") + toxId);

    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QUrl(QStringLiteral("TOX:") + toxId)),
                                      &request));
    QVERIFY(!request.profileFile);
    QVERIFY(request.target.endsWith(toxId));

    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QStringLiteral("/Users/isa/Maryam.tox")),
                                      &request));
    QVERIFY(request.profileFile);
    QCOMPARE(request.target, QStringLiteral("/Users/isa/Maryam.tox"));
    // KHANDAQ (PRF-02): a backup goes the same way.
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QStringLiteral("/Users/isa/khandaq-backup-2026-12-12.kbk")),
                                      &request));
    QVERIFY(request.profileFile);
    QCOMPARE(request.target, QStringLiteral("/Users/isa/khandaq-backup-2026-12-12.kbk"));
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QStringLiteral("/Users/isa/Backup.KBK")), &request));
    QVERIFY(request.profileFile);

    // KHANDAQ (links, task 11): every link of ours, as it came; one whose check does not match
    // too, so the card says it is damaged.
    for (const QString& link :
         {QStringLiteral("khandaq://u/1.") + toxId + QStringLiteral(".0E40EA"),
          QStringLiteral("https://khandaq.org/u#1.") + toxId + QStringLiteral(".0E40EA"),
          QStringLiteral(
              "khandaq:group:C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"),
          QStringLiteral("khandaq://add?id=") + toxId,
          QStringLiteral("khandaq://u/2.AAAA.123456")}) {
        QVERIFY2(FileOpenRouter::requestOf(QFileOpenEvent(QUrl(link)), &request), qPrintable(link));
        QVERIFY(!request.profileFile);
        QCOMPARE(request.target, link);
    }

    QVERIFY(FileOpenRouter::requestOf(
        QFileOpenEvent(QUrl::fromLocalFile(QStringLiteral("/Users/isa/Old profile.TOX"))),
        &request));
    QVERIFY(request.profileFile);
    QCOMPARE(request.target, QStringLiteral("/Users/isa/Old profile.TOX"));
}

/** @brief A web link, another file or nothing at all is not the app's to open. */
void TestFileOpenRouter::anythingElseIsNoRequest()
{
    FileOpenRouter::Request request;
    QVERIFY(!FileOpenRouter::requestOf(QFileOpenEvent(QUrl(QStringLiteral("https://khandaq.org"))),
                                       &request));
    QVERIFY(!FileOpenRouter::requestOf(QFileOpenEvent(QStringLiteral("/Users/isa/photo.png")),
                                       &request));
    QVERIFY(!FileOpenRouter::requestOf(QFileOpenEvent(QStringLiteral("/Users/isa/tox")),
                                       &request));
    QVERIFY(!FileOpenRouter::requestOf(QFileOpenEvent(QUrl()), &request));
    // KHANDAQ (links, task 11): our path on another host, or another scheme, is not ours.
    QVERIFY(!FileOpenRouter::requestOf(
        QFileOpenEvent(QUrl(QStringLiteral("https://khandaq.org.evil.example/u#1.") + toxId
                            + QStringLiteral(".0E40EA"))),
        &request));
    QVERIFY(!FileOpenRouter::requestOf(QFileOpenEvent(QUrl(QStringLiteral("mailto:isa@example.com"))),
                                       &request));
}

/**
 * @brief KHANDAQ (parity SYS-01): Open with Khandaq, or a file dropped on its Dock icon: a file
 * there is, by its path or its file: URL, is one to share; a folder or a file not here is not.
 */
void TestFileOpenRouter::aFileThereIsIsOneToShare()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString photo = QDir::cleanPath(dir.filePath(QStringLiteral("Dates in Madinah.jpg")));
    QFile file(photo);
    QVERIFY(file.open(QIODevice::WriteOnly));
    file.write("x");
    file.close();
    FileOpenRouter::Request request;
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(photo), &request));
    QVERIFY(request.shared);
    QVERIFY(!request.profileFile);
    QCOMPARE(request.target, photo);
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QUrl::fromLocalFile(photo)), &request));
    QVERIFY(request.shared);
    QCOMPARE(request.target, photo);
    QVERIFY(!FileOpenRouter::requestOf(QFileOpenEvent(dir.path()), &request));
    // A profile file stays one, a link stays one.
    const QString profile = dir.filePath(QStringLiteral("Maryam.tox"));
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(profile), &request));
    QVERIFY(request.profileFile);
    QVERIFY(!request.shared);
    QVERIFY(FileOpenRouter::requestOf(QFileOpenEvent(QUrl(QStringLiteral("tox:") + toxId)), &request));
    QVERIFY(!request.shared);

    // One the router keeps until the taker takes it, as any other.
    FileOpenRouter router;
    QStringList taken;
    router.setTaker([&taken](const FileOpenRouter::Request& asked) {
        if (asked.shared) {
            taken.append(asked.target);
        }
        return asked.shared;
    });
    app()->installEventFilter(&router);
    QFileOpenEvent open(photo);
    QVERIFY(sendOpen(open));
    app()->removeEventFilter(&router);
    QCOMPARE(taken, QStringList{photo});
}

/**
 * @brief The launch a link or a file started: the event comes before there is a window to take it,
 * and goes to it, in order, once there is.
 */
void TestFileOpenRouter::whatComesBeforeAWindowWaitsInOrder()
{
    FileOpenRouter router;
    app()->installEventFilter(&router);

    QFileOpenEvent link(QUrl(QStringLiteral("tox:") + toxId));
    QVERIFY(sendOpen(link));
    QFileOpenEvent file(QStringLiteral("/Users/isa/Maryam.tox"));
    QVERIFY(sendOpen(file));
    QCOMPARE(router.waitingCount(), 2);

    QStringList taken;
    router.setTaker([&taken](const FileOpenRouter::Request& request) {
        taken << (request.profileFile ? QStringLiteral("file ") : QStringLiteral("link "))
                     + request.target;
        return true;
    });
    // Nothing goes until the app says a window is there.
    QCOMPARE(taken.size(), 0);
    router.deliver();
    QCOMPARE(taken, QStringList() << QStringLiteral("link tox:") + toxId
                                  << QStringLiteral("file /Users/isa/Maryam.tox"));
    QCOMPARE(router.waitingCount(), 0);

    // From then on one goes as it comes.
    QFileOpenEvent again(QStringLiteral("/Users/isa/Yusuf.tox"));
    QVERIFY(sendOpen(again));
    QCOMPARE(taken.size(), 3);
    QCOMPARE(taken.last(), QStringLiteral("file /Users/isa/Yusuf.tox"));
    QCOMPARE(router.waitingCount(), 0);

    app()->removeEventFilter(&router);
}

/**
 * @brief The start window takes a profile file and leaves a link for the main window; the link
 * goes once the main window is there.
 */
void TestFileOpenRouter::whatATakerCannotTakeYetWaitsOn()
{
    FileOpenRouter router;
    app()->installEventFilter(&router);
    bool mainWindow = false;
    QStringList taken;
    router.setTaker([&](const FileOpenRouter::Request& request) {
        if (!request.profileFile && !mainWindow) {
            return false;
        }
        taken << request.target;
        return true;
    });

    QFileOpenEvent link(QUrl(QStringLiteral("tox:") + toxId));
    QVERIFY(sendOpen(link));
    QFileOpenEvent file(QStringLiteral("/Users/isa/Maryam.tox"));
    QVERIFY(sendOpen(file));
    QCOMPARE(taken, QStringList() << QStringLiteral("/Users/isa/Maryam.tox"));
    QCOMPARE(router.waitingCount(), 1);

    router.deliver();
    QCOMPARE(router.waitingCount(), 1);

    mainWindow = true;
    router.deliver();
    QCOMPARE(taken, QStringList() << QStringLiteral("/Users/isa/Maryam.tox")
                                  << QStringLiteral("tox:") + toxId);
    QCOMPARE(router.waitingCount(), 0);

    app()->removeEventFilter(&router);
}

/** @brief Other events, and an open event of something else, go on as without the router. */
void TestFileOpenRouter::otherEventsPassThrough()
{
    FileOpenRouter router;
    app()->installEventFilter(&router);
    int calls = 0;
    router.setTaker([&calls](const FileOpenRouter::Request&) {
        ++calls;
        return true;
    });

    QFileOpenEvent web(QUrl(QStringLiteral("https://khandaq.org")));
    QVERIFY(!sendOpen(web));
    QEvent other(QEvent::User);
    QCoreApplication::sendEvent(app(), &other);
    QCOMPARE(calls, 0);
    QCOMPARE(router.waitingCount(), 0);

    app()->removeEventFilter(&router);
}

QTEST_GUILESS_MAIN(TestFileOpenRouter)
#include "fileopenrouter_test.moc"
