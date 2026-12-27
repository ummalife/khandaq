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

// KHANDAQ (MED-29, docs/CHAT-GALLERY.md): the rules of the gallery of a chat (Air::ChatGallery)
// against the cases every client reads, where the repository keeps them
// (tools/chat-gallery/chat_gallery_vectors.json), all four parts of them; then what the cases do
// not say: a photo this computer does not draw (asked of a seam, never of the image formats of Qt
// here), and what a file of theirs or of ours never is.

#include "src/model/air/airchatgallery.h"

#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QStringList>
#include <QTimeZone>
#include <QtTest/QtTest>

#ifndef KHANDAQ_CHAT_GALLERY_VECTORS
#error "KHANDAQ_CHAT_GALLERY_VECTORS names the cases of tools/chat-gallery (cmake/Testing.cmake)"
#endif

using namespace Air::ChatGallery;

namespace {

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_CHAT_GALLERY_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

qint64 numberIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

/** The cases of a part as the rows of a test, by their names. */
void rowsOf(const QString& part)
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors().value(part).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(qPrintable(item.value(QStringLiteral("name")).toString())) << item;
    }
}

/** The cases are of a client that draws every photo it is sent (section 3). */
bool drawsEvery(const QString& extension)
{
    Q_UNUSED(extension)
    return true;
}

/** A file id that is no circle's tag. */
QByteArray plainId()
{
    return QByteArray(32, '\0');
}

QString nameOf(Tab tab)
{
    switch (tab) {
    case Tab::Media:
        return QStringLiteral("media");
    case Tab::Files:
        return QStringLiteral("files");
    case Tab::Voice:
        return QStringLiteral("voice");
    }
    return QString();
}

QString nameOf(Kind kind)
{
    switch (kind) {
    case Kind::Photo:
        return QStringLiteral("photo");
    case Kind::Video:
        return QStringLiteral("video");
    case Kind::File:
        return QStringLiteral("file");
    case Kind::Voice:
        return QStringLiteral("voice");
    case Kind::Circle:
        return QStringLiteral("circle");
    }
    return QString();
}

QString nameOf(DayMark mark)
{
    switch (mark) {
    case DayMark::Today:
        return QStringLiteral("today");
    case DayMark::Yesterday:
        return QStringLiteral("yesterday");
    case DayMark::SameYear:
        return QStringLiteral("sameYear");
    case DayMark::OtherYear:
        return QStringLiteral("otherYear");
    }
    return QString();
}

QString nameOf(Transfer transfer)
{
    switch (transfer) {
    case Transfer::Done:
        return QStringLiteral("done");
    case Transfer::Offered:
        return QStringLiteral("offered");
    case Transfer::Moving:
        return QStringLiteral("moving");
    case Transfer::WaitsConnection:
        return QStringLiteral("waitsConnection");
    case Transfer::Stopped:
        return QStringLiteral("stopped");
    case Transfer::Declined:
        return QStringLiteral("declined");
    case Transfer::Preparing:
        return QStringLiteral("preparing");
    }
    return QString();
}

QString nameOf(State state)
{
    switch (state) {
    case State::Here:
        return QStringLiteral("here");
    case State::Preparing:
        return QStringLiteral("preparing");
    case State::Waiting:
        return QStringLiteral("waiting");
    case State::Coming:
        return QStringLiteral("coming");
    case State::Stopped:
        return QStringLiteral("stopped");
    case State::Unshown:
        return QStringLiteral("unshown");
    }
    return QString();
}

QString nameOf(Tap tap)
{
    switch (tap) {
    case Tap::View:
        return QStringLiteral("view");
    case Tap::Open:
        return QStringLiteral("open");
    case Tap::Play:
        return QStringLiteral("play");
    case Tap::Message:
        return QStringLiteral("message");
    }
    return QString();
}

/** As the cases write it: nothing (null) for an item that is here. */
QString nameOf(InPlace inPlace)
{
    switch (inPlace) {
    case InPlace::None:
        return QString();
    case InPlace::Download:
        return QStringLiteral("download");
    case InPlace::Show:
        return QStringLiteral("show");
    case InPlace::Wait:
        return QStringLiteral("wait");
    }
    return QString();
}

QHash<QString, Kind> kindsByName()
{
    QHash<QString, Kind> kinds;
    for (Kind kind : {Kind::Photo, Kind::Video, Kind::File, Kind::Voice, Kind::Circle}) {
        kinds.insert(nameOf(kind), kind);
    }
    return kinds;
}

QHash<QString, Transfer> transfersByName()
{
    QHash<QString, Transfer> transfers;
    for (Transfer transfer : {Transfer::Done, Transfer::Offered, Transfer::Moving,
                              Transfer::WaitsConnection, Transfer::Stopped, Transfer::Declined,
                              Transfer::Preparing}) {
        transfers.insert(nameOf(transfer), transfer);
    }
    return transfers;
}

QVector<qint64> idsIn(const QJsonArray& ids)
{
    QVector<qint64> read;
    for (const QJsonValue& id : ids) {
        read.append(static_cast<qint64>(id.toDouble()));
    }
    return read;
}

QString listOf(const QVector<qint64>& ids)
{
    QStringList written;
    for (qint64 id : ids) {
        written << QString::number(id);
    }
    return written.join(QStringLiteral(", "));
}

/** Sections as one line: each day, its mark and its ids. */
QString textOf(const QVector<Section>& sections)
{
    QStringList written;
    for (const Section& section : sections) {
        written << section.day.toString(Qt::ISODate) + QLatin1Char(' ') + nameOf(section.mark)
                       + QStringLiteral(": ") + listOf(section.ids);
    }
    return written.join(QStringLiteral(" | "));
}

QString textOf(const QJsonArray& sections)
{
    QStringList written;
    for (const QJsonValue& value : sections) {
        const QJsonObject section = value.toObject();
        written << section.value(QStringLiteral("day")).toString() + QLatin1Char(' ')
                       + section.value(QStringLiteral("mark")).toString() + QStringLiteral(": ")
                       + listOf(idsIn(section.value(QStringLiteral("items")).toArray()));
    }
    return written.join(QStringLiteral(" | "));
}

/**
 * The places of count tiles as the mosaic test of Android writes them: B for the big one, W for a
 * wide one, t for another; its column, row and span; then the corners it rounds.
 */
QString placesWritten(int count, bool newest)
{
    QString written;
    for (const Place& place : placesOf(count, newest)) {
        written += place.big ? QStringLiteral("B") : place.wide ? QStringLiteral("W")
                                                                : QStringLiteral("t");
        written += QStringLiteral("%1,%2x%3").arg(place.column).arg(place.row).arg(place.span);
        written += place.topStart ? QStringLiteral(" ts") : QString();
        written += place.topEnd ? QStringLiteral(" te") : QString();
        written += place.bottomStart ? QStringLiteral(" bs") : QString();
        written += place.bottomEnd ? QStringLiteral(" be") : QString();
        written += QStringLiteral(" | ");
    }
    return written;
}

} // namespace

class TestAirChatGallery : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void theCasesAreVersionOneWithNothingLeftOutOnTheDesktop();
    void tab_data();
    void tab();
    void shown_data();
    void shown();
    void order_data();
    void order();
    void state_data();
    void state();
    void aPhotoThisComputerDoesNotDrawIsAFile();
    void theTabAsksDrawsOfAPhotoAlone();
    void aFileOfTheirsSaidToBePreparedIsOnItsWay();
    void oursHeldUnshownIsHere();
    void places_data();
    void places();
};

void TestAirChatGallery::initTestCase()
{
    const QJsonObject doc = vectors();
    QVERIFY2(!doc.value(QStringLiteral("tab")).toArray().isEmpty(),
             "the cases of the gallery were not read: " KHANDAQ_CHAT_GALLERY_VECTORS);
    QVERIFY(!doc.value(QStringLiteral("shown")).toArray().isEmpty());
    QVERIFY(!doc.value(QStringLiteral("order")).toArray().isEmpty());
    QVERIFY(!doc.value(QStringLiteral("state")).toArray().isEmpty());
}

/** The tabs in the order of the screen are the ones of Tab, and the desktop does every part. */
void TestAirChatGallery::theCasesAreVersionOneWithNothingLeftOutOnTheDesktop()
{
    const QJsonObject doc = vectors();
    QCOMPARE(doc.value(QStringLiteral("contract")).toString(),
             QStringLiteral("docs/CHAT-GALLERY.md"));
    QCOMPARE(doc.value(QStringLiteral("version")).toInt(), 1);
    QStringList tabs;
    for (const QJsonValue& name : doc.value(QStringLiteral("tabs")).toArray()) {
        tabs << name.toString();
    }
    QCOMPARE(tabs, (QStringList{nameOf(Tab::Media), nameOf(Tab::Files), nameOf(Tab::Voice)}));
    QVERIFY2(!doc.value(QStringLiteral("pending")).toObject().contains(QStringLiteral("desktop")),
             "the desktop leaves a part of the cases out");
}

void TestAirChatGallery::tab_data()
{
    rowsOf(QStringLiteral("tab"));
}

void TestAirChatGallery::tab()
{
    QFETCH(QJsonObject, item);
    const QJsonObject expect = item.value(QStringLiteral("expect")).toObject();
    const QByteArray fileId =
        QByteArray::fromHex(item.value(QStringLiteral("fileId")).toString().toLatin1());
    QCOMPARE(fileId.size(), 32);

    const Placement placement = tabOf(item.value(QStringLiteral("file")).toString(),
                                      numberIn(item, QStringLiteral("size")), fileId, drawsEvery);
    QCOMPARE(nameOf(placement.tab), expect.value(QStringLiteral("tab")).toString());
    QCOMPARE(nameOf(placement.kind), expect.value(QStringLiteral("kind")).toString());
}

void TestAirChatGallery::shown_data()
{
    rowsOf(QStringLiteral("shown"));
}

void TestAirChatGallery::shown()
{
    QFETCH(QJsonObject, item);
    QVector<Row> rows;
    for (const QJsonValue& value : item.value(QStringLiteral("rows")).toArray()) {
        const QJsonObject came = value.toObject();
        const QJsonValue end = came.value(QStringLiteral("endMs"));
        Row row;
        row.id = numberIn(came, QStringLiteral("id"));
        row.hasEnd = end.isDouble();
        row.endMs = static_cast<qint64>(end.toDouble());
        row.hiddenMember = came.value(QStringLiteral("hiddenMember")).toBool();
        row.tray = came.value(QStringLiteral("tray")).toBool();
        rows.append(row);
    }
    const QJsonObject expect = item.value(QStringLiteral("expect")).toObject();
    const QJsonValue nextEnd = expect.value(QStringLiteral("nextEndMs"));

    const Shown got = shownOf(rows, numberIn(item, QStringLiteral("nowMs")));
    QCOMPARE(listOf(got.ids), listOf(idsIn(expect.value(QStringLiteral("shown")).toArray())));
    QCOMPARE(got.hasNextEnd, nextEnd.isDouble());
    if (got.hasNextEnd) {
        QCOMPARE(got.nextEndMs, static_cast<qint64>(nextEnd.toDouble()));
    }
}

void TestAirChatGallery::order_data()
{
    rowsOf(QStringLiteral("order"));
}

void TestAirChatGallery::order()
{
    QFETCH(QJsonObject, item);
    QVector<Item> items;
    for (const QJsonValue& value : item.value(QStringLiteral("items")).toArray()) {
        const QJsonObject came = value.toObject();
        const QJsonObject album = came.value(QStringLiteral("album")).toObject();
        Item one;
        one.id = numberIn(came, QStringLiteral("id"));
        one.timeMs = numberIn(came, QStringLiteral("timeMs"));
        one.album = album.value(QStringLiteral("key")).toString().toUtf8();
        one.albumIndex = album.value(QStringLiteral("index")).toInt();
        items.append(one);
    }
    const QTimeZone zone(static_cast<int>(numberIn(item, QStringLiteral("zone"))) * 60);
    QVERIFY(zone.isValid());

    const QVector<Section> got = sectionsOf(items, numberIn(item, QStringLiteral("nowMs")), zone);
    QCOMPARE(textOf(got), textOf(item.value(QStringLiteral("expect"))
                                     .toObject()
                                     .value(QStringLiteral("sections"))
                                     .toArray()));
}

void TestAirChatGallery::state_data()
{
    rowsOf(QStringLiteral("state"));
}

void TestAirChatGallery::state()
{
    QFETCH(QJsonObject, item);
    const QHash<QString, Kind> kinds = kindsByName();
    const QHash<QString, Transfer> transfers = transfersByName();
    const QString kind = item.value(QStringLiteral("kind")).toString();
    const QString transfer = item.value(QStringLiteral("transfer")).toString();
    QVERIFY2(kinds.contains(kind), qPrintable(kind));
    QVERIFY2(transfers.contains(transfer), qPrintable(transfer));
    const QJsonObject expect = item.value(QStringLiteral("expect")).toObject();

    const Standing got = standingOf(kinds.value(kind), item.value(QStringLiteral("ours")).toBool(),
                                    transfers.value(transfer),
                                    item.value(QStringLiteral("unshown")).toBool());
    QCOMPARE(nameOf(got.state), expect.value(QStringLiteral("state")).toString());
    QCOMPARE(got.marked ? nameOf(got.state) : QString(),
             expect.value(QStringLiteral("mark")).toString());
    QCOMPARE(nameOf(got.tap), expect.value(QStringLiteral("tap")).toString());
    QCOMPARE(nameOf(got.inPlace), expect.value(QStringLiteral("inPlace")).toString());
}

/** Section 3 on a computer: a photo of an extension it does not draw goes with the files. */
void TestAirChatGallery::aPhotoThisComputerDoesNotDrawIsAFile()
{
    const auto drawsNone = [](const QString&) { return false; };
    const auto drawsHeic = [](const QString& extension) {
        return extension == QStringLiteral("heic");
    };
    const Placement notDrawn = tabOf(QStringLiteral("IMG_0001.HEIC"), 1024, plainId(), drawsNone);
    QCOMPARE(nameOf(notDrawn.tab), QStringLiteral("files"));
    QCOMPARE(nameOf(notDrawn.kind), QStringLiteral("file"));
    const Placement drawn = tabOf(QStringLiteral("IMG_0001.HEIC"), 1024, plainId(), drawsHeic);
    QCOMPARE(nameOf(drawn.tab), QStringLiteral("media"));
    QCOMPARE(nameOf(drawn.kind), QStringLiteral("photo"));
    // A video is one whatever this computer draws.
    QCOMPARE(nameOf(tabOf(QStringLiteral("clip.mov"), 1024, plainId(), drawsNone).kind),
             QStringLiteral("video"));
}

/**
 * What this computer draws comes from draws alone, never from the image formats of Qt here: it is
 * asked of the extension of every photo, in small letters, and of nothing else.
 */
void TestAirChatGallery::theTabAsksDrawsOfAPhotoAlone()
{
    QStringList asked;
    const auto drawsWebp = [&asked](const QString& extension) {
        asked << extension;
        return extension == QStringLiteral("webp");
    };
    const auto kindOf = [&drawsWebp](const QString& name) {
        return nameOf(tabOf(name, 1024, plainId(), drawsWebp).kind);
    };
    QCOMPARE(kindOf(QStringLiteral("a.WEBP")), QStringLiteral("photo"));
    QCOMPARE(kindOf(QStringLiteral("IMG_2041.jpg")), QStringLiteral("file"));
    QCOMPARE(kindOf(QStringLiteral("photo_1.avif")), QStringLiteral("file"));
    QCOMPARE(kindOf(QStringLiteral("clip.mov")), QStringLiteral("video"));
    QCOMPARE(kindOf(QStringLiteral("contract.pdf")), QStringLiteral("file"));
    QCOMPARE(kindOf(QStringLiteral("voice_1a2b3c4d.file.m4a")), QStringLiteral("voice"));
    const QStringList photosAsked{QStringLiteral("webp"), QStringLiteral("jpg"),
                                  QStringLiteral("avif")};
    QCOMPARE(asked, photosAsked);
}

/** A copy for sending is made of ours alone: a file of theirs said to be prepared is on its way. */
void TestAirChatGallery::aFileOfTheirsSaidToBePreparedIsOnItsWay()
{
    const Standing got = standingOf(Kind::Photo, false, Transfer::Preparing, false);
    QCOMPARE(nameOf(got.state), QStringLiteral("coming"));
    QVERIFY(got.marked);
    QCOMPARE(nameOf(got.tap), QStringLiteral("message"));
    QCOMPARE(nameOf(got.inPlace), QStringLiteral("wait"));
}

/** A file held unshown is one that came: one of ours is here whatever is said of it. */
void TestAirChatGallery::oursHeldUnshownIsHere()
{
    const Standing got = standingOf(Kind::Photo, true, Transfer::Done, true);
    QCOMPARE(nameOf(got.state), QStringLiteral("here"));
    QVERIFY(!got.marked);
    QCOMPARE(nameOf(got.tap), QStringLiteral("view"));
    QCOMPARE(nameOf(got.inPlace), QString());
}

void TestAirChatGallery::places_data()
{
    QTest::addColumn<int>("count");
    QTest::addColumn<bool>("newest");
    QTest::addColumn<QString>("expected");
    // As ChatGalleryMosaicTest of Android, case for case.
    QTest::newRow("the five of today: the big one, two beside it, one and a wide one under")
        << 5 << true
        << QStringLiteral("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 bs | W1,2x2 be | ");
    QTest::newRow("three fill the head and round its corners")
        << 3 << true << QStringLiteral("B0,0x2 ts bs | t2,0x1 te | t2,1x1 be | ");
    QTest::newRow("under the head three to a row")
        << 6 << true
        << QStringLiteral("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 bs | t1,2x1 | t2,2x1 be | ");
    QTest::newRow("a lone last one under the head stays a cell")
        << 4 << true << QStringLiteral("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 bs | ");
    QTest::newRow("eight: the last of the second row under the head is wide")
        << 8 << true
        << QStringLiteral("B0,0x2 ts | t2,0x1 te | t2,1x1 | t0,2x1 | t1,2x1 | t2,2x1 | "
                          "t0,3x1 bs | W1,3x2 be | ");
    QTest::newRow("fewer than three are the plain grid")
        << 2 << true << QStringLiteral("t0,0x1 ts bs | t1,0x1 | ");
    QTest::newRow("another day is the plain grid")
        << 5 << false
        << QStringLiteral("t0,0x1 ts | t1,0x1 | t2,0x1 te | t0,1x1 bs | t1,1x1 | ");
    QTest::newRow("a full row of another day rounds its last corner")
        << 3 << false << QStringLiteral("t0,0x1 ts bs | t1,0x1 | t2,0x1 te be | ");
    QTest::newRow("no tiles have no places") << 0 << true << QString();
}

/** KHANDAQ (MED-29, section 5): the tiles of a day, the newest day in the mosaic of the phones. */
void TestAirChatGallery::places()
{
    QFETCH(int, count);
    QFETCH(bool, newest);
    QFETCH(QString, expected);
    QCOMPARE(placesWritten(count, newest), expected);
}

QTEST_GUILESS_MAIN(TestAirChatGallery)
#include "airchatgallery_test.moc"
