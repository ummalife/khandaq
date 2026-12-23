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

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "src/core/core.h"

#include <QCoreApplication>
#include <QDir>
#include <QDirIterator>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QMap>
#include <QMetaMethod>
#include <QStandardPaths>
#include <QtTest/QtTest>

#include <tox/tox.h>

#include <tuple>

namespace {
// What was said in the log while the packets were handed over.
QStringList logged;

void keepMessage(QtMsgType type, const QMessageLogContext& context, const QString& message)
{
    std::ignore = type;
    std::ignore = context;
    logged << message;
}

// The ids of the three packets of a group's photo (docs/GROUP-PHOTO.md section 4): its state, an
// ask for its JPEG, and the JPEG.
constexpr char stateId = '\x6A';
constexpr char askId = '\x6B';
constexpr char photoId = '\x6C';
} // namespace

/**
 * KHANDAQ (GRP-25): every signal of an object, by its signature, as it is emitted.
 */
class EveryEmission : public QObject
{
    Q_OBJECT
public:
    explicit EveryEmission(QObject* watched)
    {
        const QMetaObject* meta = watched->metaObject();
        const int heard = metaObject()->indexOfSlot("heard()");
        for (int i = 0; i < meta->methodCount(); ++i) {
            if (meta->method(i).methodType() == QMetaMethod::Signal) {
                QMetaObject::connect(watched, i, this, heard, Qt::DirectConnection);
            }
        }
    }

    QStringList signatures;

public slots:
    void heard()
    {
        signatures << QString::fromLatin1(
            sender()->metaObject()->method(senderSignalIndex()).methodSignature());
    }
};

/**
 * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 41 and 43, section 12): the desktop shows no group's
 * photo yet, and drops its three packets without a word: every packet of the contract's vectors,
 * those the phones read and those they drop, is handed to both paths toxcore gives a group's custom
 * packets to (Core::onGroupCustomPacket, to the whole group, and Core::onGroupCustomPrivatePacket,
 * to us alone), from a member that is not there, on a core that is never started. Nothing changes:
 * no signal of the core, no line in the log, no file of the app.
 */
class TestCoreGroupPhoto : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theVectorsHoldEachOfTheThreePackets();
    void everyPacketOfTheVectorsIsDroppedOnBothPaths();

private:
    ToxCorePtr makeCore();
    /** Every packet of the vectors: each case of theirs that holds the bytes of one. */
    static QList<QByteArray> vectorPackets();
    /** The files under the app's data, with their sizes. */
    static QStringList filesOfTheApp();

    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

void TestCoreGroupPhoto::initTestCase()
{
    // The app's data of the tests, apart from a profile's.
    QStandardPaths::setTestModeEnabled(true);
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
}

ToxCorePtr TestCoreGroupPhoto::makeCore()
{
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    return Core::makeToxCore(QByteArray(), settings, nodes, &error);
}

QList<QByteArray> TestCoreGroupPhoto::vectorPackets()
{
    QFile file(QStringLiteral(KHANDAQ_GROUP_PHOTO_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    const QJsonObject vectors = QJsonDocument::fromJson(file.readAll()).object();
    QList<QByteArray> packets;
    for (const QString& part : vectors.keys()) {
        for (const QJsonValue& one : vectors.value(part).toArray()) {
            const QString hex = one.toObject().value(QStringLiteral("hex")).toString();
            if (!hex.isEmpty()) {
                packets << QByteArray::fromHex(hex.toLatin1());
            }
        }
    }
    return packets;
}

QStringList TestCoreGroupPhoto::filesOfTheApp()
{
    const QString data = QStandardPaths::writableLocation(QStandardPaths::AppDataLocation);
    QStringList files;
    QDirIterator each(data, QDir::Files | QDir::Hidden | QDir::System,
                      QDirIterator::Subdirectories);
    while (each.hasNext()) {
        each.next();
        files << each.filePath() + QLatin1Char(' ') + QString::number(each.fileInfo().size());
    }
    files.sort();
    return files;
}

void TestCoreGroupPhoto::theVectorsHoldEachOfTheThreePackets()
{
    // The packets of the contract, magic and version 2, and the ones that only look like them.
    const QList<QByteArray> packets = vectorPackets();
    QVERIFY2(packets.size() >= 40, KHANDAQ_GROUP_PHOTO_VECTORS);
    const QByteArray head = QByteArray::fromHex("66778811343502");
    QMap<char, int> ids;
    for (const QByteArray& packet : packets) {
        if (packet.startsWith(head) && packet.size() > head.size()) {
            ++ids[packet.at(head.size())];
        }
    }
    QVERIFY(ids.value(stateId) > 0);
    QVERIFY(ids.value(askId) > 0);
    QVERIFY(ids.value(photoId) > 0);
}

void TestCoreGroupPhoto::everyPacketOfTheVectorsIsDroppedOnBothPaths()
{
    ToxCorePtr core = makeCore();
    QVERIFY(core);
    const int group = core->createGroup(QStringLiteral("Photo"), TOX_GROUP_PRIVACY_STATE_PUBLIC);
    QVERIFY(group >= 0);
    QVERIFY(!core->ignoresGroup(static_cast<uint32_t>(group)));
    const QList<QByteArray> packets = vectorPackets();
    QVERIFY(!packets.isEmpty());
    // What the group's creation left to the loop is done before anything is watched.
    QCoreApplication::processEvents();
    const QStringList filesBefore = filesOfTheApp();

    EveryEmission emitted(core.get());
    logged.clear();
    const QtMessageHandler before = qInstallMessageHandler(keepMessage);
    const uint32_t groupNumber = static_cast<uint32_t>(group);
    // A peer number toxcore gave nobody in this group.
    const uint32_t peer = 7;
    for (const QByteArray& packet : packets) {
        const auto* data = reinterpret_cast<const uint8_t*>(packet.constData());
        const size_t length = static_cast<size_t>(packet.size());
        Core::onGroupCustomPacket(core->getTox(), groupNumber, peer, data, length, core.get());
        Core::onGroupCustomPrivatePacket(core->getTox(), groupNumber, peer, data, length,
                                         core.get());
    }
    QCoreApplication::processEvents();
    qInstallMessageHandler(before);

    QVERIFY2(emitted.signatures.isEmpty(),
             qPrintable(emitted.signatures.join(QStringLiteral(", "))));
    QVERIFY2(logged.isEmpty(), qPrintable(logged.join(QLatin1Char('\n'))));
    QCOMPARE(filesOfTheApp(), filesBefore);
}

QTEST_GUILESS_MAIN(TestCoreGroupPhoto)
#include "coregroupphoto_test.moc"
