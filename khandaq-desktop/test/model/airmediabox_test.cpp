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


// KHANDAQ (inbox #170 and #177): the box of a photo or a video alone in its bubble
// (docs/MEDIA-BOX.md, Air::MediaBox) against every case of tools/media-box/media_box_vectors.json,
// read where the repository keeps it, as Android's MediaBoxTest and iOS's MediaBoxTests read it:
// its size, its size in a narrower bubble, the part of the picture it shows, and the caption under
// it, as wide as the box between the paddings ChatLine::layoutEntry gives it.
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmediabox.h"
#include "src/widget/air/airtokens.h"
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSet>
#include <QtTest/QtTest>
#ifndef KHANDAQ_MEDIA_BOX_VECTORS
#error "KHANDAQ_MEDIA_BOX_VECTORS names tools/media-box/media_box_vectors.json (Testing.cmake)"
#endif

namespace {
QJsonObject vectors()
{
    QFile file(qEnvironmentVariable("KHANDAQ_MEDIA_BOX_VECTORS",
                                    QStringLiteral(KHANDAQ_MEDIA_BOX_VECTORS)));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QSize sizeOf(const QJsonValue& pair)
{
    const QJsonArray two = pair.toArray();
    return QSize(two.at(0).toInt(), two.at(1).toInt());
}

/** The paddings of a bubble at each side of the words under a picture (ChatLine::layoutEntry). */
constexpr int padding = AirTokens::Space::s12;
} // namespace

class TestAirMediaBox : public QObject
{
    Q_OBJECT
private slots:
    void numbersAreTheContracts();
    void everyCaseHasItsBoxItsCutAndItsCaption();
};

void TestAirMediaBox::numbersAreTheContracts()
{
    const QJsonObject v = vectors();
    QVERIFY2(!v.isEmpty(), "media_box_vectors.json is read");
    QCOMPARE(v.value(QStringLiteral("widest")).toInt(), Air::MediaBox::widest);
    QCOMPARE(v.value(QStringLiteral("highest")).toInt(), Air::MediaBox::highest);
    QCOMPARE(v.value(QStringLiteral("padding")).toInt(), padding);
    // The shapes it is held between: a box of each is 300 wide, and a picture beyond them takes it.
    const QSize narrowest = sizeOf(v.value(QStringLiteral("narrowestShape")));
    const QSize widestShape = sizeOf(v.value(QStringLiteral("widestShape")));
    QCOMPARE(Air::MediaBox::box(narrowest), QSize(300, 400));
    QCOMPARE(Air::MediaBox::box(narrowest - QSize(1, 0)), Air::MediaBox::box(narrowest));
    QCOMPARE(Air::MediaBox::box(widestShape), QSize(300, 169));
    QCOMPARE(Air::MediaBox::box(widestShape + QSize(1, 0)), Air::MediaBox::box(widestShape));
    // A picture of no known shape yet takes the shape of its kind (docs/LARGE-FILES.md 11.1).
    const QJsonObject unknown = v.value(QStringLiteral("unknownShape")).toObject();
    QCOMPARE(sizeOf(unknown.value(QStringLiteral("photo"))),
             Air::LargeFiles::boxBeforeShape(Air::LargeFiles::TheirKind::Photo));
    QCOMPARE(sizeOf(unknown.value(QStringLiteral("video"))),
             Air::LargeFiles::boxBeforeShape(Air::LargeFiles::TheirKind::Video));
    QVERIFY(!Air::MediaBox::box(QSize()).isValid());
    QVERIFY(Air::MediaBox::cut(QSize(0, 0)).isNull());
}

void TestAirMediaBox::everyCaseHasItsBoxItsCutAndItsCaption()
{
    const QJsonObject v = vectors();
    const QJsonArray cases = v.value(QStringLiteral("cases")).toArray();
    QVERIFY(cases.size() >= 17);
    // The fields the desktop does not draw yet (version 2, the insets of docs/MEDIA-BOX.md section 4): left out until
    // its stage of the redesign takes "desktop" out of "pending".
    QSet<QString> pending;
    const QJsonArray pendingFields =
        v.value(QStringLiteral("pending")).toObject().value(QStringLiteral("desktop")).toArray();
    for (const QJsonValue& field : pendingFields) {
        pending.insert(field.toString());
    }
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QByteArray what = name.toUtf8();
        const QSize picture = sizeOf(one.value(QStringLiteral("picture")));
        const bool video = one.value(QStringLiteral("kind")).toString() == QStringLiteral("video");
        const Air::LargeFiles::TheirKind kind =
            video ? Air::LargeFiles::TheirKind::Video : Air::LargeFiles::TheirKind::Photo;
        const QSize shape = picture.isEmpty() ? Air::LargeFiles::boxBeforeShape(kind) : picture;
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        const QSize box = Air::MediaBox::within(Air::MediaBox::box(shape),
                                                one.value(QStringLiteral("widest")).toInt());
        QVERIFY2(box == sizeOf(expect.value(QStringLiteral("box"))), what.constData());
        const QJsonValue cut = expect.value(QStringLiteral("cut"));
        if (cut.isNull()) {
            QVERIFY2(Air::MediaBox::cut(picture).isNull(), what.constData());
        } else {
            const QJsonArray four = cut.toArray();
            const QRect expected(four.at(0).toInt(), four.at(1).toInt(), four.at(2).toInt(),
                                 four.at(3).toInt());
            QVERIFY2(Air::MediaBox::cut(picture) == expected, what.constData());
        }
        if (!pending.contains(QStringLiteral("caption"))) {
            QVERIFY2(box.width() - 2 * padding == expect.value(QStringLiteral("caption")).toInt(),
                     what.constData());
        }
    }
}

QTEST_GUILESS_MAIN(TestAirMediaBox)
#include "airmediabox_test.moc"
