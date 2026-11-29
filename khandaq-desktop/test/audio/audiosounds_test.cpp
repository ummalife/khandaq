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
};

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
    const QString path = IAudioSink::getSound(sound);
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

QTEST_GUILESS_MAIN(TestAudioSounds)
#include "audiosounds_test.moc"
