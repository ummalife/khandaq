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

#include "audio/iaudiosink.h"
#include "src/model/air/airsounds.h"

#include <QFile>
#include <QtTest/QtTest>

Q_DECLARE_METATYPE(IAudioSink::Sound)

/**
 * KHANDAQ (sounds, 29.11.2026): every sound the client plays is in the resources, in the format the
 * backend plays (audio/resources/format.md: 48 kHz mono 16-bit, no header), as long as
 * docs/SOUNDS.md says. A missing file would play nothing, without an error.
 */
class TestAudioSounds : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void everySoundIsThere_data();
    void everySoundIsThere();
    // KHANDAQ (sounds v2, 30.11.2026): the sets of docs/SOUNDS.md, "Sound sets" and rule 15.
    void everySetHasItsChatSounds_data();
    void everySetHasItsChatSounds();
    void dropsKeepsTheNamesOfVersionOne();
    void anUnknownSetPlaysDrops();
    void callSoundsAreTheSameInEverySet();
};

namespace {
/** Whole 16-bit samples at 48 kHz, length seconds within 10 ms. */
void checkLength(const QString& path, double seconds)
{
    QFile file(path);
    QVERIFY2(file.open(QIODevice::ReadOnly), qPrintable(path));
    const qint64 bytes = file.size();
    QCOMPARE(bytes % 2, static_cast<qint64>(0));
    const double length = static_cast<double>(bytes / 2) / 48000.0;
    QVERIFY2(qAbs(length - seconds) < 0.01,
             qPrintable(path + QLatin1Char(' ') + QString::number(length)));
}
} // namespace

void TestAudioSounds::initTestCase()
{
    // As Audio::makeAudio does: the resources are in a static library.
    Q_INIT_RESOURCE(audio_res);
}

void TestAudioSounds::everySoundIsThere_data()
{
    QTest::addColumn<IAudioSink::Sound>("sound");
    QTest::addColumn<QString>("name");
    QTest::addColumn<double>("seconds");
    QTest::newRow("notification") << IAudioSink::Sound::NewMessage
                                  << QStringLiteral("notification") << 0.60;
    QTest::newRow("test") << IAudioSink::Sound::Test << QStringLiteral("notification") << 0.60;
    QTest::newRow("call_incoming") << IAudioSink::Sound::IncomingCall
                                   << QStringLiteral("call_incoming") << 3.0;
    QTest::newRow("call_outgoing") << IAudioSink::Sound::OutgoingCall
                                   << QStringLiteral("call_outgoing") << 4.0;
    QTest::newRow("call_ended") << IAudioSink::Sound::CallEnd << QStringLiteral("call_ended")
                                << 0.40;
    QTest::newRow("message_in") << IAudioSink::Sound::MessageIn << QStringLiteral("message_in")
                                << 0.19;
    QTest::newRow("message_out") << IAudioSink::Sound::MessageOut
                                 << QStringLiteral("message_out") << 0.29;
    QTest::newRow("call_waiting") << IAudioSink::Sound::CallWaiting
                                  << QStringLiteral("call_waiting") << 4.0;
    QTest::newRow("call_connected") << IAudioSink::Sound::CallConnected
                                    << QStringLiteral("call_connected") << 0.40;
}

void TestAudioSounds::everySoundIsThere()
{
    QFETCH(IAudioSink::Sound, sound);
    QFETCH(QString, name);
    QFETCH(double, seconds);
    const QString path = IAudioSink::getSound(sound, QString());
    QCOMPARE(path, QStringLiteral(":/audio/khandaq_%1.s16le.pcm").arg(name));
    QFile file(path);
    QVERIFY(file.open(QIODevice::ReadOnly));
    const qint64 bytes = file.size();
    // Whole 16-bit samples, at 48 kHz: the length of the table, within 10 ms (whole cycles for the
    // loops).
    QCOMPARE(bytes % 2, static_cast<qint64>(0));
    const double length = static_cast<double>(bytes / 2) / 48000.0;
    QVERIFY2(qAbs(length - seconds) < 0.01, qPrintable(QString::number(length)));
}

void TestAudioSounds::everySetHasItsChatSounds_data()
{
    QTest::addColumn<QString>("set");
    QTest::addColumn<double>("messageIn");
    QTest::addColumn<double>("messageOut");
    QTest::addColumn<double>("notification");
    // The lengths of the table of docs/SOUNDS.md, "Sound sets".
    QTest::newRow("drops") << QStringLiteral("drops") << 0.193 << 0.288 << 0.600;
    QTest::newRow("clicks") << QStringLiteral("clicks") << 0.120 << 0.140 << 0.450;
    QTest::newRow("wood") << QStringLiteral("wood") << 0.180 << 0.200 << 0.550;
    QTest::newRow("paper") << QStringLiteral("paper") << 0.200 << 0.320 << 0.500;
    QTest::newRow("bubbles") << QStringLiteral("bubbles") << 0.140 << 0.200 << 0.450;
}

void TestAudioSounds::everySetHasItsChatSounds()
{
    QFETCH(QString, set);
    QFETCH(double, messageIn);
    QFETCH(double, messageOut);
    QFETCH(double, notification);
    // Every set the settings offer has its files, under its own name but for Drops.
    QVERIFY(Air::Sounds::sets().contains(set));
    const QString stem =
        set == QLatin1String("drops")
            ? QStringLiteral(":/audio/khandaq_%1.s16le.pcm")
            : QStringLiteral(":/audio/khandaq_") + set + QStringLiteral("_%1.s16le.pcm");
    const struct
    {
        IAudioSink::Sound sound;
        const char* name;
        double seconds;
    } sounds[] = {
        {IAudioSink::Sound::MessageIn, "message_in", messageIn},
        {IAudioSink::Sound::MessageOut, "message_out", messageOut},
        {IAudioSink::Sound::NewMessage, "notification", notification},
        // The test sound of Settings, Calls is the notification of the chosen set.
        {IAudioSink::Sound::Test, "notification", notification},
    };
    for (const auto& one : sounds) {
        const QString path = IAudioSink::getSound(one.sound, set);
        QCOMPARE(path, stem.arg(QLatin1String(one.name)));
        checkLength(path, one.seconds);
    }
}

void TestAudioSounds::dropsKeepsTheNamesOfVersionOne()
{
    // Older clients and Android's channels find Drops by the names version 1 shipped.
    for (const QString& set : {QStringLiteral("drops"), QString()}) {
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::NewMessage, set),
                 QStringLiteral(":/audio/khandaq_notification.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::MessageIn, set),
                 QStringLiteral(":/audio/khandaq_message_in.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::MessageOut, set),
                 QStringLiteral(":/audio/khandaq_message_out.s16le.pcm"));
    }
}

void TestAudioSounds::anUnknownSetPlaysDrops()
{
    // A set of a newer version, and what is no set id at all: no file of theirs is looked for.
    for (const QString& set : {QStringLiteral("glass"), QStringLiteral("Wood"),
                               QStringLiteral("../wood"), QStringLiteral("wood_x")}) {
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::NewMessage, set),
                 QStringLiteral(":/audio/khandaq_notification.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::MessageIn, set),
                 QStringLiteral(":/audio/khandaq_message_in.s16le.pcm"));
    }
}

void TestAudioSounds::callSoundsAreTheSameInEverySet()
{
    for (const QString& set : Air::Sounds::sets()) {
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::IncomingCall, set),
                 QStringLiteral(":/audio/khandaq_call_incoming.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::OutgoingCall, set),
                 QStringLiteral(":/audio/khandaq_call_outgoing.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::CallWaiting, set),
                 QStringLiteral(":/audio/khandaq_call_waiting.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::CallConnected, set),
                 QStringLiteral(":/audio/khandaq_call_connected.s16le.pcm"));
        QCOMPARE(IAudioSink::getSound(IAudioSink::Sound::CallEnd, set),
                 QStringLiteral(":/audio/khandaq_call_ended.s16le.pcm"));
    }
}

QTEST_GUILESS_MAIN(TestAudioSounds)
#include "audiosounds_test.moc"
