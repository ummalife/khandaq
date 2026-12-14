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

// KHANDAQ (task 26): video messages, the circles (Air::VideoMessage), against every vector of
// tools/video-messages/video_message_vectors.json, read where the repository keeps it, and the
// rules of playback the desktop adds to them (docs/VIDEO-MESSAGES.md section 5).

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/airvideomessage.h"

#include <QDateTime>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_VIDEO_MESSAGE_VECTORS
#error "KHANDAQ_VIDEO_MESSAGE_VECTORS names tools/video-messages/video_message_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::VideoMessage;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_VIDEO_MESSAGE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray cases(const QString& name)
{
    return vectors().value(name).toArray();
}

qint64 numberIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

QByteArray bytesIn(const QJsonObject& object, const QString& name)
{
    return QByteArray::fromHex(object.value(name).toString().toLatin1());
}

QString kindName(Air::FileKind kind)
{
    switch (kind) {
    case Air::FileKind::File:
        return QStringLiteral("file");
    case Air::FileKind::Voice:
        return QStringLiteral("voice");
    case Air::FileKind::Video:
        return QStringLiteral("video");
    case Air::FileKind::Photo:
        return QStringLiteral("photo");
    case Air::FileKind::Circle:
        return QStringLiteral("circle");
    }
    return QString();
}

QString afterName(AfterRecording after)
{
    switch (after) {
    case AfterRecording::Drop:
        return QStringLiteral("drop");
    case AfterRecording::Send:
        return QStringLiteral("send");
    case AfterRecording::Preview:
        return QStringLiteral("preview");
    }
    return QString();
}

/** Each section has its cases: one gone or empty is a vectors file not read. */
void checkCount(const QString& name, int at_least)
{
    QVERIFY2(cases(name).size() >= at_least, qPrintable(name));
}
} // namespace

class TestAirVideoMessage : public QObject
{
    Q_OBJECT
private slots:
    void theLimitsAreThoseOfTheVectors();
    void everySectionIsRead();
    void tagsAreWrittenExactly();
    void aTagIsNotWrittenOutsideItsLimits();
    void tagsAreRead();
    void kinds();
    void theKindOfAFileWithItsIdIsTheContractsKind();
    void aVoiceNoteIsOneByTheNameItCameWith();
    void names();
    void recordings();
    void budgets();
    void lengths();
    void oneCircleAutoplaysTheOneNearestTheEnd();
    void noneAutoplaysWithReducedMotionAPowerSaverOrAnInactiveWindow();
    void aCirclePlayedIsKeptOnThisDeviceAlone();
};

void TestAirVideoMessage::theLimitsAreThoseOfTheVectors()
{
    const QJsonObject limits = vectors().value(QStringLiteral("limits")).toObject();
    QVERIFY(!limits.isEmpty());
    QCOMPARE(numberIn(limits, QStringLiteral("min-ms")), minMs);
    QCOMPARE(numberIn(limits, QStringLiteral("max-ms")), maxMs);
    QCOMPARE(numberIn(limits, QStringLiteral("side-px")), static_cast<qint64>(sidePx));
    QCOMPARE(numberIn(limits, QStringLiteral("fps")), static_cast<qint64>(fps));
    QCOMPARE(numberIn(limits, QStringLiteral("video-kbps")), static_cast<qint64>(videoKbps));
    QCOMPARE(numberIn(limits, QStringLiteral("video-max-kbps")), static_cast<qint64>(videoMaxKbps));
    QCOMPARE(numberIn(limits, QStringLiteral("audio-kbps")), static_cast<qint64>(audioKbps));
    QCOMPARE(numberIn(limits, QStringLiteral("cap-bytes")), capBytes);
    QCOMPARE(numberIn(limits, QStringLiteral("retry-video-kbps")),
             static_cast<qint64>(retryVideoKbps));
    QCOMPARE(numberIn(limits, QStringLiteral("tag-side-min")), static_cast<qint64>(tagSideMin));
    QCOMPARE(numberIn(limits, QStringLiteral("tag-side-max")), static_cast<qint64>(tagSideMax));
    QCOMPARE(numberIn(limits, QStringLiteral("version")), static_cast<qint64>(version));
    QCOMPARE(QByteArray::fromHex(limits.value(QStringLiteral("magic")).toString().toLatin1()),
             QByteArray(magic, sizeof(magic)));
    QCOMPARE(limits.value(QStringLiteral("voice-suffix")).toString(), QStringLiteral(".file.m4a"));
    // The extensions of a video and of a photo are those every client reads (Air::fileKindOf).
    for (const QJsonValue extension : limits.value(QStringLiteral("video-extensions")).toArray()) {
        QCOMPARE(Air::fileKindOf(QStringLiteral("a.") + extension.toString()), Air::FileKind::Video);
    }
    for (const QJsonValue extension : limits.value(QStringLiteral("photo-extensions")).toArray()) {
        QCOMPARE(Air::fileKindOf(QStringLiteral("a.") + extension.toString()), Air::FileKind::Photo);
    }
}

void TestAirVideoMessage::everySectionIsRead()
{
    checkCount(QStringLiteral("tags_written"), 4);
    checkCount(QStringLiteral("tags_read"), 17);
    checkCount(QStringLiteral("kinds"), 17);
    checkCount(QStringLiteral("voiceNames"), 27);
    checkCount(QStringLiteral("names"), 3);
    checkCount(QStringLiteral("recordings"), 9);
    checkCount(QStringLiteral("budgets"), 7);
    checkCount(QStringLiteral("lengths"), 8);
}

void TestAirVideoMessage::tagsAreWrittenExactly()
{
    for (const QJsonValue value : cases(QStringLiteral("tags_written"))) {
        const QJsonObject one = value.toObject();
        const QByteArray tag = writeTag(numberIn(one, QStringLiteral("duration_ms")),
                                        static_cast<int>(numberIn(one, QStringLiteral("side"))),
                                        bytesIn(one, QStringLiteral("random")));
        QCOMPARE(tag.toHex().toUpper(), one.value(QStringLiteral("tag")).toString().toLatin1());
    }
}

void TestAirVideoMessage::aTagIsNotWrittenOutsideItsLimits()
{
    const QByteArray random(randomBytes, '\x01');
    QVERIFY(writeTag(minMs - 1, sidePx, random).isEmpty());
    QVERIFY(writeTag(maxMs + 1, sidePx, random).isEmpty());
    QVERIFY(writeTag(minMs, tagSideMin - 1, random).isEmpty());
    QVERIFY(writeTag(minMs, tagSideMax + 1, random).isEmpty());
    QVERIFY(writeTag(minMs, sidePx, random.left(19)).isEmpty());
    QCOMPARE(writeTag(minMs, sidePx, random).size(), tagBytes);
}

void TestAirVideoMessage::tagsAreRead()
{
    for (const QJsonValue value : cases(QStringLiteral("tags_read"))) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const Tag tag = readTag(bytesIn(one, QStringLiteral("id")));
        QVERIFY2(tag.circle == one.value(QStringLiteral("circle")).toBool(), qPrintable(name));
        if (tag.circle) {
            QCOMPARE(tag.durationMs, numberIn(one, QStringLiteral("duration_ms")));
            QCOMPARE(static_cast<qint64>(tag.side), numberIn(one, QStringLiteral("side")));
        }
    }
}

void TestAirVideoMessage::kinds()
{
    for (const QJsonValue value : cases(QStringLiteral("kinds"))) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("case")).toString();
        const Kind kind = kindOf(one.value(QStringLiteral("name")).toString(),
                                 numberIn(one, QStringLiteral("size")),
                                 bytesIn(one, QStringLiteral("id")));
        QVERIFY2(kindName(kind.kind) == one.value(QStringLiteral("kind")).toString(),
                 qPrintable(name + QStringLiteral(": ") + kindName(kind.kind)));
        const QJsonValue duration = one.value(QStringLiteral("duration_ms"));
        QVERIFY2(duration.isNull() ? kind.durationMs == -1
                                   : kind.durationMs == static_cast<qint64>(duration.toDouble()),
                 qPrintable(name));
    }
}

/**
 * KHANDAQ (14.12.2026, design/DESIGN.md "Files, voice and calls on the phone"): the one rule of a
 * voice note's name, as every client reads it: every name the clients sent a voice note under is
 * one, in any case, the name Android keeps one under when its own is taken already too;
 * "x.file.m4a.jpg" is a photo. Each reading of this app gives what the vectors say: the rule, the
 * kind of a file and the history a new member is sent.
 */
void TestAirVideoMessage::aVoiceNoteIsOneByTheNameItCameWith()
{
    for (const QJsonValue value : cases(QStringLiteral("voiceNames"))) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QString what = one.value(QStringLiteral("case")).toString();
        const bool voice = one.value(QStringLiteral("voice")).toBool();
        QVERIFY2(Air::isVoiceNote(name) == voice, qPrintable(what));
        QVERIFY2(Air::NewMemberHistory::isVoiceNote(name) == voice, qPrintable(what));
        QVERIFY2(kindName(Air::fileKindOf(name)) == one.value(QStringLiteral("kind")).toString(),
                 qPrintable(what + QStringLiteral(": ") + kindName(Air::fileKindOf(name))));
    }
}

/** Air::fileKindOf with the size and the id says what the vectors say, and the name alone as before. */
void TestAirVideoMessage::theKindOfAFileWithItsIdIsTheContractsKind()
{
    for (const QJsonValue value : cases(QStringLiteral("kinds"))) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const Air::FileKind kind = Air::fileKindOf(name, numberIn(one, QStringLiteral("size")),
                                                   bytesIn(one, QStringLiteral("id")));
        QCOMPARE(kindName(kind), one.value(QStringLiteral("kind")).toString());
        QVERIFY(Air::fileKindOf(name) != Air::FileKind::Circle);
    }
}

void TestAirVideoMessage::names()
{
    for (const QJsonValue value : cases(QStringLiteral("names"))) {
        const QJsonObject one = value.toObject();
        QCOMPARE(fileName(bytesIn(one, QStringLiteral("random"))),
                 one.value(QStringLiteral("name")).toString());
    }
    QVERIFY(fileName(QByteArray(3, '\x01')).isEmpty());
}

void TestAirVideoMessage::recordings()
{
    for (const QJsonValue value : cases(QStringLiteral("recordings"))) {
        const QJsonObject one = value.toObject();
        const qint64 elapsed = numberIn(one, QStringLiteral("elapsed_ms"));
        const bool locked = one.value(QStringLiteral("locked")).toBool();
        QCOMPARE(afterName(afterRecording(elapsed, locked)),
                 one.value(QStringLiteral("after")).toString());
        QCOMPARE(stopsAt(elapsed), one.value(QStringLiteral("stops")).toBool());
    }
}

void TestAirVideoMessage::budgets()
{
    for (const QJsonValue value : cases(QStringLiteral("budgets"))) {
        const QJsonObject one = value.toObject();
        const qint64 duration = numberIn(one, QStringLiteral("duration_ms"));
        const QJsonValue video = one.value(QStringLiteral("video_kbps"));
        const QJsonValue audio = one.value(QStringLiteral("audio_kbps"));
        const qint64 bytes =
            budgetBytes(duration, video.isNull() ? videoKbps : video.toInt(),
                        audio.isNull() ? audioKbps : audio.toInt());
        QCOMPARE(bytes, numberIn(one, QStringLiteral("bytes")));
    }
    // A minute at the peak is under the cap (section 2).
    QVERIFY(budgetBytes(maxMs, videoMaxKbps, audioKbps) < capBytes);
}

void TestAirVideoMessage::lengths()
{
    for (const QJsonValue value : cases(QStringLiteral("lengths"))) {
        const QJsonObject one = value.toObject();
        QCOMPARE(lengthText(numberIn(one, QStringLiteral("duration_ms"))),
                 one.value(QStringLiteral("text")).toString());
    }
}

/**
 * Of the circles in the order of the log, the one nearest its end that is at least half on screen
 * autoplays, and only it.
 */
void TestAirVideoMessage::oneCircleAutoplaysTheOneNearestTheEnd()
{
    const AutoplayConditions now;
    QCOMPARE(autoplayChoice({}, now), -1);
    QCOMPARE(autoplayChoice({1.0}, now), 0);
    QCOMPARE(autoplayChoice({1.0, 1.0, 1.0}, now), 2);
    QCOMPARE(autoplayChoice({1.0, 0.8, 0.49}, now), 1);
    QCOMPARE(autoplayChoice({0.5, 0.2}, now), 0);
    QCOMPARE(autoplayChoice({0.49, 0.0}, now), -1);
    QCOMPARE(autoplayShownShare, 0.5);
}

void TestAirVideoMessage::noneAutoplaysWithReducedMotionAPowerSaverOrAnInactiveWindow()
{
    const QVector<double> shown{1.0, 1.0};
    AutoplayConditions reduced;
    reduced.reducedMotion = true;
    QCOMPARE(autoplayChoice(shown, reduced), -1);
    AutoplayConditions saver;
    saver.powerSaver = true;
    QCOMPARE(autoplayChoice(shown, saver), -1);
    AutoplayConditions inactive;
    inactive.windowActive = false;
    QCOMPARE(autoplayChoice(shown, inactive), -1);
    QCOMPARE(autoplayChoice(shown, AutoplayConditions()), 1);
}

/**
 * The mark of a circle of theirs heard to its end is kept with the local store of the profile, by
 * its id, through a save and a load; the oldest go past the limit; an id that is no file id is not
 * kept.
 */
void TestAirVideoMessage::aCirclePlayedIsKeptOnThisDeviceAlone()
{
    const QDateTime now = QDateTime::currentDateTime();
    Air::LocalStore store;
    const QByteArray first = writeTag(12500, sidePx, QByteArray(randomBytes, '\x01'));
    const QByteArray second = writeTag(8000, sidePx, QByteArray(randomBytes, '\x02'));
    QVERIFY(!store.isCirclePlayed(first));
    QVERIFY(store.markCirclePlayed(first));
    QVERIFY(!store.markCirclePlayed(first));
    QVERIFY(store.isCirclePlayed(first));
    QVERIFY(!store.isCirclePlayed(second));
    QVERIFY(!store.markCirclePlayed(first.left(31)));

    Air::LocalStore loaded;
    loaded.load(store.save(), now);
    QVERIFY(loaded.isCirclePlayed(first));
    QVERIFY(!loaded.isCirclePlayed(second));

    // The oldest go past the limit.
    for (int i = 0; i < Air::LocalStore::playedCircleLimit; ++i) {
        QByteArray id(tagBytes, '\0');
        id[0] = static_cast<char>(i & 0xFF);
        id[1] = static_cast<char>((i >> 8) & 0xFF);
        id[2] = '\x7F';
        QVERIFY(loaded.markCirclePlayed(id));
    }
    QVERIFY(!loaded.isCirclePlayed(first));
    Air::LocalStore again;
    again.load(loaded.save(), now);
    QVERIFY(!again.isCirclePlayed(first));
}

QTEST_GUILESS_MAIN(TestAirVideoMessage)
#include "airvideomessage_test.moc"
