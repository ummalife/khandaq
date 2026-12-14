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

// KHANDAQ (parity SYS-01): what a start's arguments ask, the files of them, the parts of the IPC
// event that hands files over, and the inbox that makes one share of a burst.

#include "src/ipc.h"
#include "src/model/air/airshare.h"

#include <QDir>
#include <QFile>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QUrl>
#include <QtTest/QtTest>

using Air::Share::Start;

namespace {
bool write(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write("x") == 1;
}
} // namespace

class TestAirShare : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void aLinkOrAProfileKeepsItsWay();
    void filesAreSharedAndTheRestLeftOut();
    void aFileUrlNamesItsFile();
    void nothingThereIsNoShare();
    void manyFilesGoInParts();
    void anEventThatIsNoPartIsDropped();
    void aBurstIsOneShareThatWaitsForTheApp();
    void thePartsOfOneShareComeTogether();

private:
    std::unique_ptr<QTemporaryDir> dir;
    QString photo;
    QString paper;
};

void TestAirShare::init()
{
    dir.reset(new QTemporaryDir());
    QVERIFY(dir->isValid());
    photo = QDir::cleanPath(dir->filePath(QStringLiteral("Dates in Madinah.jpg")));
    paper = QDir::cleanPath(dir->filePath(QStringLiteral("Lessons — Arabic.pdf")));
    QVERIFY(write(photo));
    QVERIFY(write(paper));
}

void TestAirShare::aLinkOrAProfileKeepsItsWay()
{
    const QString link = QStringLiteral(
        "tox:112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A");
    Start start = Air::Share::startOf({link});
    QVERIFY(start.kind == Start::Kind::Link);
    QCOMPARE(start.argument, link);
    // A profile, as before, even one not here (it says so where it is taken).
    start = Air::Share::startOf({QStringLiteral("C:\\Users\\Jane Doe\\Maryam.tox")});
    QVERIFY(start.kind == Start::Kind::ProfileFile);
    QCOMPARE(start.argument, QStringLiteral("C:\\Users\\Jane Doe\\Maryam.tox"));
    // From a launcher of Linux: a file: URL, given as its path.
    const QString profile = dir->filePath(QStringLiteral("Maryam.tox"));
    QVERIFY(write(profile));
    start = Air::Share::startOf({QUrl::fromLocalFile(profile).toString()});
    QVERIFY(start.kind == Start::Kind::ProfileFile);
    QCOMPARE(start.argument, profile);
    start = Air::Share::startOf({QStringLiteral("/home/isa/khandaq-backup.KBK")});
    QVERIFY(start.kind == Start::Kind::ProfileFile);
}

void TestAirShare::filesAreSharedAndTheRestLeftOut()
{
    const QString folder = dir->filePath(QStringLiteral("album"));
    QVERIFY(QDir().mkpath(folder));
    const Start start = Air::Share::startOf(
        {photo, folder, QStringLiteral("https://example.com/a.jpg"),
         dir->filePath(QStringLiteral("gone.txt")), paper, photo,
         QStringLiteral("tox:112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A")});
    QVERIFY(start.kind == Start::Kind::Files);
    // In their order, each once, no folder, no link, nothing that is not here.
    QCOMPARE(start.files, (QStringList{photo, paper}));
    // One file alone is shared too, a .tox among others as a file.
    QCOMPARE(Air::Share::startOf({paper}).files, QStringList{paper});
    const QString profile = dir->filePath(QStringLiteral("Maryam.tox"));
    QVERIFY(write(profile));
    QCOMPARE(Air::Share::startOf({photo, profile}).files, (QStringList{photo, QDir::cleanPath(profile)}));
}

void TestAirShare::aFileUrlNamesItsFile()
{
    QCOMPARE(Air::Share::filesOf({QUrl::fromLocalFile(paper).toString(QUrl::FullyEncoded)}),
             QStringList{paper});
    // The same file twice, once as a path and once as a URL: once.
    QCOMPARE(Air::Share::filesOf({photo, QUrl::fromLocalFile(photo).toString()}), QStringList{photo});
    QVERIFY(Air::Share::filesOf({QStringLiteral("file://other-host/share/a.jpg")}).isEmpty());
}

void TestAirShare::nothingThereIsNoShare()
{
    QVERIFY(Air::Share::startOf({}).kind == Start::Kind::None);
    QVERIFY(Air::Share::startOf({QStringLiteral("--hello")}).kind == Start::Kind::None);
    QVERIFY(Air::Share::startOf({dir->path()}).kind == Start::Kind::None);
    QVERIFY(Air::Share::startOf({dir->filePath(QStringLiteral("a")), dir->filePath(QStringLiteral("b"))})
                .kind
            == Start::Kind::None);
}

void TestAirShare::manyFilesGoInParts()
{
    // Names long enough that the files of one share need several events, and short enough for
    // every file system a person shares from: Linux takes a name of 255 bytes at most, and each of
    // these letters is 2 bytes in UTF-8 (150 of them made 306 bytes, which macOS took and Linux
    // refused, so the test failed there).
    QStringList files;
    for (int i = 0; i < 40; ++i) {
        const QString path =
            QDir::cleanPath(dir->filePath(QString::number(i) + QStringLiteral(" ") + QString(120, QChar(0x0639))
                                          + QStringLiteral(".txt")));
        QVERIFY(write(path));
        files.append(path);
    }
    const QVector<QByteArray> parts = Air::Share::eventDataOf(files, IPC::EVENT_DATA_SIZE);
    QVERIFY(parts.size() > 1);
    QStringList back;
    for (int i = 0; i < parts.size(); ++i) {
        // Each fits the event with its NUL.
        QVERIFY(parts.at(i).size() < IPC::EVENT_DATA_SIZE);
        const Air::Share::EventPart part = Air::Share::eventPartOf(parts.at(i));
        QCOMPARE(part.part, i + 1);
        QCOMPARE(part.parts, parts.size());
        QCOMPARE(part.more(), i + 1 < parts.size());
        back += part.files;
    }
    QCOMPARE(back, files);
    // The header counts: three lines of 32 bytes fill 96 of 100, and with "1/1\n" the event would
    // be 100, one too many for its NUL. So two parts.
    const QStringList exact{QString(31, QLatin1Char('a')), QString(31, QLatin1Char('b')),
                            QString(31, QLatin1Char('c'))};
    const QVector<QByteArray> tight = Air::Share::eventDataOf(exact, 100);
    QCOMPARE(tight.size(), 2);
    for (const QByteArray& part : tight) {
        QVERIFY(part.size() < 100);
    }
    QCOMPARE(tight.first(), QByteArray("1/2\n") + exact.at(0).toUtf8() + '\n' + exact.at(1).toUtf8() + '\n');
    // A path that alone does not fit is left out; the others go.
    const QString tooLong = QString(IPC::EVENT_DATA_SIZE, QLatin1Char('a'));
    const QVector<QByteArray> withIt = Air::Share::eventDataOf({tooLong, photo}, IPC::EVENT_DATA_SIZE);
    QCOMPARE(withIt.size(), 1);
    QCOMPARE(Air::Share::eventPartOf(withIt.first()).files, QStringList{photo});
    // No more than maxEventParts events for one share.
    QStringList many;
    for (int i = 0; i < 40 * Air::Share::maxEventParts; ++i) {
        many.append(files.at(i % files.size()));
    }
    QCOMPARE(Air::Share::eventDataOf(many, IPC::EVENT_DATA_SIZE).size(), Air::Share::maxEventParts);
    QVERIFY(Air::Share::eventDataOf({}, IPC::EVENT_DATA_SIZE).isEmpty());
}

void TestAirShare::anEventThatIsNoPartIsDropped()
{
    for (const QByteArray& data :
         {QByteArray(), QByteArray("hello"), QByteArray("0/1\n") + photo.toUtf8(),
          QByteArray("2/1\n") + photo.toUtf8(), QByteArray("1/99\n") + photo.toUtf8(),
          QByteArray("x/y\n") + photo.toUtf8()}) {
        QCOMPARE(Air::Share::eventPartOf(data).parts, 0);
    }
    // A part may name what is not a file here: it is left out, the rest stays.
    const Air::Share::EventPart part =
        Air::Share::eventPartOf(QByteArray("1/1\n/no/such/file\n") + paper.toUtf8() + '\n');
    QCOMPARE(part.files, QStringList{paper});
    Air::Share::Inbox inbox;
    QVERIFY(Air::Share::Inbox::takeEvent(QByteArray("hello"), &inbox));
    QVERIFY(inbox.waiting().isEmpty());
}

void TestAirShare::aBurstIsOneShareThatWaitsForTheApp()
{
    Air::Share::Inbox inbox;
    bool ready = false;
    QVector<QStringList> taken;
    inbox.setReady([&ready] { return ready; });
    inbox.setTaker([&taken](const QStringList& files) { taken.append(files); });
    // macOS: Open with on two files gives two events, a moment apart.
    inbox.add({photo});
    QTest::qWait(50);
    inbox.add({paper, photo});
    QTest::qWait(Air::Share::Inbox::settleMs * 2);
    // No profile open yet: it waits, whole.
    QVERIFY(taken.isEmpty());
    QCOMPARE(inbox.waiting(), (QStringList{photo, paper}));
    ready = true;
    inbox.deliver();
    QCOMPARE(taken.size(), 1);
    QCOMPARE(taken.first(), (QStringList{photo, paper}));
    QVERIFY(inbox.waiting().isEmpty());
    // Ready already: the next goes once it has settled, and not before.
    inbox.add({paper});
    inbox.deliver();
    QCOMPARE(taken.size(), 1);
    QTRY_COMPARE_WITH_TIMEOUT(taken.size(), 2, Air::Share::Inbox::settleMs * 4);
    QCOMPARE(taken.last(), QStringList{paper});
}

void TestAirShare::thePartsOfOneShareComeTogether()
{
    Air::Share::Inbox inbox;
    QVector<QStringList> taken;
    inbox.setTaker([&taken](const QStringList& files) { taken.append(files); });
    QVERIFY(Air::Share::Inbox::takeEvent(QByteArray("1/2\n") + photo.toUtf8() + '\n', &inbox));
    // Longer than a lone file waits: the second part comes at the next look of the IPC.
    QTest::qWait(Air::Share::Inbox::settleMs * 2);
    QVERIFY(taken.isEmpty());
    QVERIFY(Air::Share::Inbox::takeEvent(QByteArray("2/2\n") + paper.toUtf8() + '\n', &inbox));
    QTRY_COMPARE_WITH_TIMEOUT(taken.size(), 1, Air::Share::Inbox::settleMs * 4);
    QCOMPARE(taken.first(), (QStringList{photo, paper}));
}

QTEST_GUILESS_MAIN(TestAirShare)
#include "airshare_test.moc"
