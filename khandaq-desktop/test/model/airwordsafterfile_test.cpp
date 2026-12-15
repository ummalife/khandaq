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

#include "src/model/air/airwordsafterfile.h"

#include <QtTest/QtTest>

/**
 * KHANDAQ (MED-07): the words of a Send to a person wait for the offer of the file they caption, and go when it
 * went, when it failed, or when they waited long enough; those of a file not offered go at once.
 */
class TestAirWordsAfterFile : public QObject
{
    Q_OBJECT

private slots:
    void theWordsWaitForTheirFilesOffer();
    void aFileNotOfferedLetsTheWordsGo();
    void aFailedOfferLetsTheWordsGo();
    void wordsThatWaitedLongEnoughGo();
    void aNewSendForgetsTheFilesOfTheLast();
    void theLineOfAForwardedFileWaitsWithItsIds();
};

namespace {
QStringList texts(const QVector<Air::WordsAfterFile::Words>& words)
{
    QStringList made;
    for (const Air::WordsAfterFile::Words& one : words) {
        made.append(one.text);
    }
    return made;
}
} // namespace

void TestAirWordsAfterFile::theWordsWaitForTheirFilesOffer()
{
    Air::WordsAfterFile words;
    words.newSend();
    words.offered(QStringLiteral("/m/images/photo_0a1b2c3d.jpg"));
    QVERIFY(!words.waiting());
    QVERIFY(words.hold(QStringLiteral("/m/images/photo_0a1b2c3d.jpg"), false, QStringLiteral("Our trip")));
    QVERIFY(words.hold(QStringLiteral("/m/images/photo_0a1b2c3d.jpg"), true, QStringLiteral("waves")));
    QVERIFY(words.waiting());
    // Another file's offer lets nothing go.
    QVERIFY(words.started(QStringLiteral("/m/images/photo_ffffffff.jpg")).isEmpty());
    QVERIFY(words.waiting());
    const QVector<Air::WordsAfterFile::Words> going = words.started(QStringLiteral("/m/images/photo_0a1b2c3d.jpg"));
    QCOMPARE(texts(going), (QStringList{QStringLiteral("Our trip"), QStringLiteral("waves")}));
    QVERIFY(!going.at(0).isAction);
    QVERIFY(going.at(1).isAction);
    QVERIFY(!words.waiting());
    // Once offered, the file holds nothing more back.
    QVERIFY(!words.hold(QStringLiteral("/m/images/photo_0a1b2c3d.jpg"), false, QStringLiteral("Late")));
}

void TestAirWordsAfterFile::aFileNotOfferedLetsTheWordsGo()
{
    Air::WordsAfterFile words;
    words.newSend();
    // Refused before it went (offline, over the limit): nothing to wait for.
    QVERIFY(!words.hold(QStringLiteral("/m/videos/video_01020304.mp4"), false, QStringLiteral("Sea")));
    QVERIFY(!words.hold(QString(), false, QStringLiteral("Sea")));
    QVERIFY(!words.waiting());
}

void TestAirWordsAfterFile::aFailedOfferLetsTheWordsGo()
{
    Air::WordsAfterFile words;
    words.newSend();
    words.offered(QStringLiteral("/m/images/photo_11111111.jpg"));
    words.offered(QStringLiteral("/m/videos/video_22222222.mp4"));
    QVERIFY(words.hold(QStringLiteral("/m/images/photo_11111111.jpg"), false, QStringLiteral("First")));
    QVERIFY(words.hold(QStringLiteral("/m/videos/video_22222222.mp4"), false, QStringLiteral("Second")));
    // The core names a file that failed by its name alone.
    QVERIFY(words.failed(QStringLiteral("other.jpg")).isEmpty());
    QCOMPARE(texts(words.failed(QStringLiteral("video_22222222.mp4"))), QStringList{QStringLiteral("Second")});
    QVERIFY(words.waiting());
    QCOMPARE(texts(words.started(QStringLiteral("/m/images/photo_11111111.jpg"))), QStringList{QStringLiteral("First")});
    QVERIFY(!words.waiting());
}

void TestAirWordsAfterFile::wordsThatWaitedLongEnoughGo()
{
    Air::WordsAfterFile words;
    words.newSend();
    words.offered(QStringLiteral("/m/a.jpg"));
    words.offered(QStringLiteral("/m/b.jpg"));
    QVERIFY(words.hold(QStringLiteral("/m/a.jpg"), false, QStringLiteral("A")));
    QVERIFY(words.hold(QStringLiteral("/m/b.jpg"), false, QStringLiteral("B")));
    QCOMPARE(texts(words.all()), (QStringList{QStringLiteral("A"), QStringLiteral("B")}));
    QVERIFY(!words.waiting());
    QVERIFY(!words.hold(QStringLiteral("/m/a.jpg"), false, QStringLiteral("A")));
}

void TestAirWordsAfterFile::aNewSendForgetsTheFilesOfTheLast()
{
    Air::WordsAfterFile words;
    words.newSend();
    words.offered(QStringLiteral("/m/a.jpg"));
    QVERIFY(words.hold(QStringLiteral("/m/a.jpg"), false, QStringLiteral("A")));
    words.newSend();
    // A file of the Send before holds no new words back, and its own still wait for it.
    QVERIFY(!words.hold(QStringLiteral("/m/a.jpg"), false, QStringLiteral("Later")));
    QVERIFY(words.waiting());
    QCOMPARE(texts(words.started(QStringLiteral("/m/a.jpg"))), QStringList{QStringLiteral("A")});
}

/**
 * KHANDAQ (inbox #171): the line of a forwarded file waits for its file's offer as words do, and goes with the tag of
 * the line and the id of its file it was held with.
 */
void TestAirWordsAfterFile::theLineOfAForwardedFileWaitsWithItsIds()
{
    Air::WordsAfterFile words;
    words.newSend();
    words.offered(QStringLiteral("/m/sea.jpg"));
    Air::WordsAfterFile::Words line;
    line.text = QStringLiteral("The sea at dawn");
    line.wireId = QByteArray(32, '\x0f');
    line.fileId = QByteArray(32, '\x0a');
    QVERIFY(words.hold(QStringLiteral("/m/sea.jpg"), line));
    QVERIFY(words.waiting());
    const QVector<Air::WordsAfterFile::Words> going = words.started(QStringLiteral("/m/sea.jpg"));
    QCOMPARE(going.size(), 1);
    QCOMPARE(going.first().text, line.text);
    QCOMPARE(going.first().wireId, line.wireId);
    QCOMPARE(going.first().fileId, line.fileId);
    QVERIFY(!going.first().isAction);
    // Words of a Send carry none.
    words.offered(QStringLiteral("/m/b.jpg"));
    QVERIFY(words.hold(QStringLiteral("/m/b.jpg"), false, QStringLiteral("B")));
    QVERIFY(words.all().first().wireId.isEmpty());
}

QTEST_GUILESS_MAIN(TestAirWordsAfterFile)
#include "airwordsafterfile_test.moc"
