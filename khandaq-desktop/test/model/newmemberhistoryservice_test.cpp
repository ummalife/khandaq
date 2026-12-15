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

#include "src/model/newmemberhistoryservice.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airhistorysync.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airmediaclean.h"
#include "src/model/air/airnewmemberhistory.h"

#include <QBuffer>
#include <QCryptographicHash>
#include <QDateTime>
#include <QFile>
#include <QImage>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

#ifndef KHANDAQ_MEDIA_METADATA_VECTORS
#error "KHANDAQ_MEDIA_METADATA_VECTORS names tools/media-metadata/media_metadata_vectors.json (cmake/Testing.cmake)"
#endif

// KHANDAQ (inbox #137, 04.12.2026): the history for new members on the desktop
// (docs/DESIGN-history-new-members.md) over a toxcore that is faked: what the server answers and
// sends, how a new member asks and takes a serve, and the founder's setting. The rules themselves
// run against their vectors in test_airnewmemberhistory.

namespace NMH = Air::NewMemberHistory;

namespace {
/** A key of 32 bytes of its own for each number; a lower number is a lower key. */
QByteArray key(int number)
{
    QByteArray bytes(32, '\x11');
    bytes[0] = static_cast<char>(number);
    return bytes;
}

const QByteArray chatId = QByteArray(32, '\x42');
constexpr int groupNumber = 3;

/** A toxcore that hands every packet to the test and opens what the service asks. */
class FakeNet : public ICoreNewMemberHistory
{
public:
    struct SentPacket
    {
        ToxPk to;
        QByteArray packet;
        bool toGroup = false;
    };
    struct Delivered
    {
        ToxPk author;
        QString fileName;
        QByteArray data;
        QByteArray fileId;
        bool preview = false;
    };

    QByteArray historyGroupChatId(int group) const override
    {
        return group == groupNumber ? chatId : QByteArray();
    }
    int historyGroupNumber(const QByteArray& id) const override
    {
        return id == chatId ? groupNumber : -1;
    }
    bool historyGroupPublic(int) const override
    {
        return isPublic;
    }
    bool historySelfFounder(int) const override
    {
        return founder;
    }
    bool historySelfObserver(int) const override
    {
        return false;
    }
    QVector<NMH::Peer> historyPeers(int) const override
    {
        return peers;
    }
    bool historyPeerOverRelay(int, const ToxPk&) const override
    {
        return false;
    }
    Sent sendHistoryPacket(int, const ToxPk& member, const QByteArray& packet) override
    {
        if (refuse > 0) {
            --refuse;
            return Sent::Refused;
        }
        SentPacket one;
        one.to = member;
        one.packet = packet;
        sent.append(one);
        return Sent::Ok;
    }
    Sent sendHistoryPacketToGroup(int, const QByteArray& packet) override
    {
        SentPacket one;
        one.packet = packet;
        one.toGroup = true;
        sent.append(one);
        return Sent::Ok;
    }
    void openHistorySession(int, const ToxPk& server, quint32 session, qint64 since) override
    {
        openServer = server;
        openSession = session;
        openSince = since;
    }
    void closeHistorySession(int, quint32 session) override
    {
        if (session == openSession) {
            openSession = 0;
        }
    }
    bool deliverHistoryFile(int, const ToxPk& author, const QString& fileName,
                            const QByteArray& data, const QDateTime&, const QByteArray& fileId,
                            bool preview) override
    {
        if (refuseDelivery) {
            return false;
        }
        Delivered one;
        one.author = author;
        one.fileName = fileName;
        one.data = data;
        one.fileId = fileId;
        one.preview = preview;
        delivered.append(one);
        return true;
    }

    /** The packets of one id sent so far. */
    QVector<QByteArray> packetsOf(quint8 packetId, quint8 version = NMH::version) const
    {
        QVector<QByteArray> out;
        for (const SentPacket& one : sent) {
            if (one.packet.size() >= 8 && static_cast<quint8>(one.packet.at(6)) == version
                && static_cast<quint8>(one.packet.at(7)) == packetId) {
                out.append(one.packet);
            }
        }
        return out;
    }

    bool isPublic = true;
    bool founder = false;
    QVector<NMH::Peer> peers;
    QVector<SentPacket> sent;
    int refuse = 0;
    ToxPk openServer;
    quint32 openSession = 0;
    qint64 openSince = 0;
    QVector<Delivered> delivered;
    bool refuseDelivery = false;
};

NMH::Peer peer(int number, bool online = true, bool own = false, bool observer = false)
{
    NMH::Peer one;
    one.key = ToxPk(key(number)).toString();
    one.online = online;
    one.own = own;
    one.observer = observer;
    return one;
}

NewMemberHistoryService::ServedRow text(qint64 timeMs, int author, quint32 id, const QString& words)
{
    NewMemberHistoryService::ServedRow row;
    row.timeMs = timeMs;
    row.author = key(author);
    row.authorName = QStringLiteral("Author %1").arg(author);
    row.messageId = id;
    row.text = words;
    return row;
}

NewMemberHistoryService::Timing fast()
{
    NewMemberHistoryService::Timing timing;
    timing.askLeastMs = 5;
    timing.askSpreadMs = 5;
    timing.answerWaitMs = 80;
    timing.stallMs = 150;
    timing.rowLeastMs = 1;
    timing.rowSpreadMs = 1;
    timing.recentLeastMs = 1;
    timing.recentSpreadMs = 1;
    timing.recentRepeatMs = 300;
    timing.retryMs = 2;
    return timing;
}
} // namespace

class TestNewMemberHistoryService : public QObject
{
    Q_OBJECT

private slots:
    void init();
    void aVisibleGroupIsServedOldestFirstThenItsEnd();
    void aHiddenGroupOrOneNeverHeardOfServesNothing();
    void oneServeAtATimeAndTheSameMemberOnceADay();
    void aRefusedPacketIsTriedTenTimesThenTheServeStops();
    void theLast130MinutesGoToWhoAsksOnceIn20Seconds();
    void aDebugRunWithTheQaVariableAnswersNobodysRequestOfThe130Minutes();
    void aNewMemberAsksTheLowestKeyOnlineThenTheNext();
    void aServeOpensAndItsEndDecidesWhatIsAskedNext();
    void hiddenEndsTheAttempt();
    void aPreviewAndAVoiceNoteOfTheServeAreKept();
    void aPreviewAndAVoiceNoteStoredCountAsRowsOfTheServe();
    void theSettingIsTheFoundersAloneAndTheirsIsTold();
    void aPhotoGoesToANewMemberClean();
    void onlyTheFileItsRowKeptGoesToANewMember();

private:
    std::unique_ptr<Air::LocalStore> store;
    std::unique_ptr<FakeNet> net;
    std::unique_ptr<NewMemberHistoryService> service;
    QVector<NewMemberHistoryService::ServedRow> rows;
    int saves = 0;
};

void TestNewMemberHistoryService::init()
{
    store.reset(new Air::LocalStore);
    net.reset(new FakeNet);
    rows.clear();
    saves = 0;
    service.reset(new NewMemberHistoryService(
        *net, *store, [this] { ++saves; },
        [this](const QByteArray& id, qint64 fromMs, qint64 untilMs, int) {
            QVector<NewMemberHistoryService::ServedRow> out;
            for (const NewMemberHistoryService::ServedRow& row : rows) {
                if (id == chatId && row.timeMs >= fromMs && row.timeMs < untilMs) {
                    out.append(row);
                }
            }
            return out;
        },
        [] { return QDateTime::currentSecsSinceEpoch() - 30LL * 24 * 3600; }));
    service->setTiming(fast());
}

void TestNewMemberHistoryService::aVisibleGroupIsServedOldestFirstThenItsEnd()
{
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    rows = {text(now - 3 * 3600 * 1000, 7, 101, QStringLiteral("first")),
            text(now - 2 * 3600 * 1000, 8, 102, QStringLiteral("second")),
            text(now - 3600 * 1000, 7, 103, QStringLiteral("third"))};
    store->holdNewMemberHistory(chatId, NMH::settingVisible);
    const ToxPk asker(key(9));
    const qint64 since = now / 1000 - NMH::windowSeconds;
    QSignalSpy ended(service.get(), &NewMemberHistoryService::serveEnded);
    service->onPacket(groupNumber, asker, NMH::request(77, since, 0, NMH::mostRows, 0), false);

    QTRY_COMPARE(ended.count(), 1);
    const QVector<QByteArray> answers = net->packetsOf(NMH::pktAnswer);
    QCOMPARE(answers.size(), 1);
    const NMH::Answer answer = NMH::readAnswer(answers.first());
    QVERIFY(answer.ok);
    QCOMPARE(answer.session, 77u);
    QCOMPARE(answer.verdict, NMH::verdictServing);
    QCOMPARE(answer.rows, 3);
    // The texts as 01 02, oldest first, under their authors and ids.
    const QVector<QByteArray> texts = net->packetsOf(0x02, 0x01);
    QCOMPARE(texts.size(), 3);
    Air::SyncedText read;
    QVERIFY(Air::readSyncText(texts.at(0), &read));
    QCOMPARE(read.text, QStringLiteral("first"));
    QCOMPARE(read.messageId, 101u);
    QCOMPARE(read.author, key(7));
    QVERIFY(Air::readSyncText(texts.at(2), &read));
    QCOMPARE(read.text, QStringLiteral("third"));
    // Then the end: complete, three rows, the time of the newest.
    const QVector<QByteArray> ends = net->packetsOf(NMH::pktEnd);
    QCOMPARE(ends.size(), 1);
    const NMH::End end = NMH::readEnd(ends.first());
    QCOMPARE(end.status, NMH::statusComplete);
    QCOMPARE(end.rows, 3);
    QCOMPARE(end.newest, (now - 3600 * 1000) / 1000);
    QVERIFY(net->sent.last().packet == ends.first());
    QVERIFY(!service->serving());
    QVERIFY(saves > 0);
}

void TestNewMemberHistoryService::aHiddenGroupOrOneNeverHeardOfServesNothing()
{
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    rows = {text(now - 3600 * 1000, 7, 101, QStringLiteral("words"))};
    const qint64 since = now / 1000 - NMH::windowSeconds;
    // Never heard of the founder: unknown.
    service->onPacket(groupNumber, ToxPk(key(9)), NMH::request(5, since, 0, 500, 0), false);
    store->holdNewMemberHistory(chatId, NMH::settingHidden);
    service->onPacket(groupNumber, ToxPk(key(9)), NMH::request(6, since, 0, 500, 0), false);
    const QVector<QByteArray> answers = net->packetsOf(NMH::pktAnswer);
    QCOMPARE(answers.size(), 2);
    QCOMPARE(NMH::readAnswer(answers.at(0)).verdict, NMH::verdictUnknown);
    QCOMPARE(NMH::readAnswer(answers.at(1)).verdict, NMH::verdictHidden);
    QTest::qWait(30);
    QVERIFY(net->packetsOf(0x02, 0x01).isEmpty());
    QVERIFY(net->packetsOf(NMH::pktEnd).isEmpty());
}

void TestNewMemberHistoryService::oneServeAtATimeAndTheSameMemberOnceADay()
{
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    for (int i = 0; i < 20; ++i) {
        rows.append(text(now - (100 - i) * 60 * 1000, 7, 200 + i, QStringLiteral("row %1").arg(i)));
    }
    store->holdNewMemberHistory(chatId, NMH::settingVisible);
    const qint64 since = now / 1000 - NMH::windowSeconds;
    QSignalSpy ended(service.get(), &NewMemberHistoryService::serveEnded);
    service->onPacket(groupNumber, ToxPk(key(9)), NMH::request(1, since, 0, 500, 0), false);
    QVERIFY(service->serving());
    // Another member while the first is served: busy.
    service->onPacket(groupNumber, ToxPk(key(10)), NMH::request(2, since, 0, 500, 0), false);
    QTRY_COMPARE(ended.count(), 1);
    // The first again, the same day: busy too.
    service->onPacket(groupNumber, ToxPk(key(9)), NMH::request(3, since, 0, 500, 0), false);
    const QVector<QByteArray> answers = net->packetsOf(NMH::pktAnswer);
    QCOMPARE(answers.size(), 3);
    QCOMPARE(NMH::readAnswer(answers.at(0)).verdict, NMH::verdictServing);
    QCOMPARE(NMH::readAnswer(answers.at(1)).verdict, NMH::verdictBusy);
    QCOMPARE(NMH::readAnswer(answers.at(2)).verdict, NMH::verdictBusy);
}

void TestNewMemberHistoryService::aRefusedPacketIsTriedTenTimesThenTheServeStops()
{
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    rows = {text(now - 3600 * 1000, 7, 101, QStringLiteral("one")),
            text(now - 1800 * 1000, 7, 102, QStringLiteral("two"))};
    store->holdNewMemberHistory(chatId, NMH::settingVisible);
    QSignalSpy ended(service.get(), &NewMemberHistoryService::serveEnded);
    service->onPacket(groupNumber, ToxPk(key(9)),
                      NMH::request(4, now / 1000 - NMH::windowSeconds, 0, 500, 0), false);
    QCOMPARE(net->packetsOf(NMH::pktAnswer).size(), 1);
    // toxcore refuses the first text nine times: the tenth try of it goes.
    net->refuse = 9;
    QTRY_COMPARE(ended.count(), 1);
    QCOMPARE(net->packetsOf(0x02, 0x01).size(), 2);
    QCOMPARE(NMH::readEnd(net->packetsOf(NMH::pktEnd).first()).status, NMH::statusComplete);

    // Eleven refusals: ten tries again, and the serve stops with status 1.
    init();
    rows = {text(now - 3600 * 1000, 7, 101, QStringLiteral("one"))};
    store->holdNewMemberHistory(chatId, NMH::settingVisible);
    QSignalSpy stopped(service.get(), &NewMemberHistoryService::serveEnded);
    service->onPacket(groupNumber, ToxPk(key(9)),
                      NMH::request(5, now / 1000 - NMH::windowSeconds, 0, 500, 0), false);
    net->refuse = 11;
    QTRY_COMPARE(stopped.count(), 1);
    QVERIFY(net->packetsOf(0x02, 0x01).isEmpty());
    const QVector<QByteArray> ends = net->packetsOf(NMH::pktEnd);
    QCOMPARE(ends.size(), 1);
    QCOMPARE(NMH::readEnd(ends.first()).status, NMH::statusStopped);
    QCOMPARE(NMH::readEnd(ends.first()).rows, 0);
}

void TestNewMemberHistoryService::theLast130MinutesGoToWhoAsksOnceIn20Seconds()
{
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    rows = {text(now - 140 * 60 * 1000, 7, 101, QStringLiteral("too old")),
            text(now - 100 * 60 * 1000, 7, 102, QStringLiteral("recent")),
            text(now - 10 * 60 * 1000, 8, 103, QStringLiteral("newest"))};
    // Whatever the setting: the 130 minutes of a public group (rule 5).
    QSignalSpy ended(service.get(), &NewMemberHistoryService::serveEnded);
    service->onHistoryAsked(groupNumber, ToxPk(key(9)));
    QTRY_COMPARE(ended.count(), 1);
    const QVector<QByteArray> texts = net->packetsOf(0x02, 0x01);
    QCOMPARE(texts.size(), 2);
    Air::SyncedText read;
    QVERIFY(Air::readSyncText(texts.at(0), &read));
    QCOMPARE(read.text, QStringLiteral("recent"));
    // No session: no answer and no end.
    QVERIFY(net->packetsOf(NMH::pktAnswer).isEmpty());
    QVERIFY(net->packetsOf(NMH::pktEnd).isEmpty());
    // Again within the repeat: nothing; after it, served again.
    service->onHistoryAsked(groupNumber, ToxPk(key(9)));
    QTest::qWait(40);
    QCOMPARE(net->packetsOf(0x02, 0x01).size(), 2);
    QTest::qWait(300);
    service->onHistoryAsked(groupNumber, ToxPk(key(9)));
    QTRY_COMPARE(net->packetsOf(0x02, 0x01).size(), 4);
    // A private group is never served so.
    net->isPublic = false;
    service->onHistoryAsked(groupNumber, ToxPk(key(10)));
    QTest::qWait(40);
    QCOMPARE(net->packetsOf(0x02, 0x01).size(), 4);
    // KHANDAQ (11.12.2026, rule 38): one made private while its rows go gets no more of them.
    QTest::qWait(300);
    net->isPublic = true;
    QSignalSpy stopped(service.get(), &NewMemberHistoryService::serveEnded);
    service->onHistoryAsked(groupNumber, ToxPk(key(11)));
    net->isPublic = false;
    QTRY_COMPARE(stopped.count(), 1);
    QCOMPARE(net->packetsOf(0x02, 0x01).size(), 4);
    QCOMPARE(stopped.at(0).at(2).toInt(), static_cast<int>(NMH::statusStopped));
}

/**
 * KHANDAQ (05.12.2026, QA): a Debug build run with KHANDAQ_QA_NO_RECENT_SYNC answers no 01 01, so
 * a new member it serves in a live check gets the rows of the serve alone; without it, or in a
 * Release build, the 130 minutes go as ever. This test is built the way its build is (NDEBUG), as
 * the app is.
 */
void TestNewMemberHistoryService::aDebugRunWithTheQaVariableAnswersNobodysRequestOfThe130Minutes()
{
#ifdef NDEBUG
    constexpr bool debugBuild = false;
#else
    constexpr bool debugBuild = true;
#endif
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    rows = {text(now - 10 * 60 * 1000, 8, 103, QStringLiteral("newest"))};
    const QByteArray kept = qgetenv(NMH::qaNoRecentSyncVariable);
    qputenv(NMH::qaNoRecentSyncVariable, QByteArrayLiteral("1"));
    service->onHistoryAsked(groupNumber, ToxPk(key(9)));
    QTest::qWait(40);
    QCOMPARE(net->packetsOf(0x02, 0x01).size(), debugBuild ? 0 : 1);

    // Without it, the member who asks is answered.
    qunsetenv(NMH::qaNoRecentSyncVariable);
    service->onHistoryAsked(groupNumber, ToxPk(key(10)));
    QTRY_COMPARE(net->packetsOf(0x02, 0x01).size(), debugBuild ? 1 : 2);
    if (!kept.isNull()) {
        qputenv(NMH::qaNoRecentSyncVariable, kept);
    }
}

void TestNewMemberHistoryService::aNewMemberAsksTheLowestKeyOnlineThenTheNext()
{
    // Ours, an observer and one offline are never asked; the lowest of the others first.
    net->peers = {peer(5), peer(2, true, true), peer(3, true, false, true), peer(4),
                  peer(1, false)};
    service->onJoinedAsNewMember(groupNumber, chatId);
    QVERIFY(store->newMemberHistoryJoinedAt(chatId) > 0);
    QVERIFY(store->newMemberHistoryAttemptSince(chatId) > 0);
    service->onPeerCameOnline(groupNumber, ToxPk(key(4)));
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 1);
    QCOMPARE(net->sent.last().to, ToxPk(key(4)));
    const NMH::Request request = NMH::readRequest(net->packetsOf(NMH::pktRequest).first());
    QVERIFY(request.ok);
    QVERIFY(request.session != 0);
    QCOMPARE(request.until, qint64(0));
    QCOMPARE(request.most, NMH::mostRows);
    QVERIFY(qAbs(request.since - (QDateTime::currentSecsSinceEpoch() - NMH::windowSeconds)) < 5);
    // No answer in time: the next key, with the same request.
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 2);
    QCOMPARE(net->sent.last().to, ToxPk(key(5)));
    QCOMPARE(NMH::readRequest(net->packetsOf(NMH::pktRequest).last()).session, request.session);
    // A join the next start makes again is the same join.
    const qint64 joined = store->newMemberHistoryJoinedAt(chatId);
    QTest::qWait(5);
    service->onJoinedAsNewMember(groupNumber, chatId);
    QCOMPARE(store->newMemberHistoryJoinedAt(chatId), joined);
}

void TestNewMemberHistoryService::aServeOpensAndItsEndDecidesWhatIsAskedNext()
{
    net->peers = {peer(4), peer(5)};
    service->onJoinedAsNewMember(groupNumber, chatId);
    service->onPeerCameOnline(groupNumber, ToxPk(key(4)));
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 1);
    const NMH::Request request = NMH::readRequest(net->packetsOf(NMH::pktRequest).first());
    const ToxPk server(key(4));
    // Serving: the session opens in toxcore's side with the window asked.
    const qint64 coverFrom = request.since + 3600;
    service->onPacket(groupNumber, server, NMH::answer(request.session, NMH::verdictServing,
                                                       coverFrom, 2, 100),
                      false);
    QCOMPARE(net->openServer, server);
    QCOMPARE(net->openSession, request.session);
    QCOMPARE(net->openSince, request.since);
    // Two rows kept, then the end: complete, but the server joined after since and sent fewer
    // than asked: the part before coverFrom is asked of the next member (rule 19).
    const qint64 newest = QDateTime::currentSecsSinceEpoch() - 60;
    service->onSessionRowTaken(groupNumber, request.session, newest - 60, 40);
    service->onSessionRowTaken(groupNumber, request.session, newest, 60);
    service->onPacket(groupNumber, server, NMH::end(request.session, NMH::statusComplete, 2, newest),
                      false);
    QCOMPARE(net->openSession, 0u);
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 2);
    QCOMPARE(net->sent.last().to, ToxPk(key(5)));
    const NMH::Request next = NMH::readRequest(net->packetsOf(NMH::pktRequest).last());
    QCOMPARE(next.until, coverFrom);
    QCOMPARE(next.most, NMH::mostRows - 2);
    // A stall of the next serve cuts it; with nobody left to ask the attempt waits.
    service->onPacket(groupNumber, ToxPk(key(5)),
                      NMH::answer(next.session, NMH::verdictServing, next.since, 1, 10), false);
    QCOMPARE(net->openSession, next.session);
    QTRY_COMPARE(net->openSession, 0u);
}

void TestNewMemberHistoryService::hiddenEndsTheAttempt()
{
    net->peers = {peer(4), peer(5)};
    service->onJoinedAsNewMember(groupNumber, chatId);
    service->onPeerCameOnline(groupNumber, ToxPk(key(4)));
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 1);
    const NMH::Request request = NMH::readRequest(net->packetsOf(NMH::pktRequest).first());
    QSignalSpy over(service.get(), &NewMemberHistoryService::attemptOver);
    // An answer from a member not asked, or of another session, is dropped (rule 26).
    service->onPacket(groupNumber, ToxPk(key(5)),
                      NMH::answer(request.session, NMH::verdictHidden, 0, 0, 0), false);
    service->onPacket(groupNumber, ToxPk(key(4)),
                      NMH::answer(request.session + 1, NMH::verdictHidden, 0, 0, 0), false);
    QCOMPARE(over.count(), 0);
    service->onPacket(groupNumber, ToxPk(key(4)),
                      NMH::answer(request.session, NMH::verdictHidden, 0, 0, 0), false);
    QCOMPARE(over.count(), 1);
    QCOMPARE(store->newMemberHistoryAttemptSince(chatId), qint64(0));
    // An attempt over is never made again for that join (rule 20).
    service->onPeerCameOnline(groupNumber, ToxPk(key(5)));
    QTest::qWait(60);
    QCOMPARE(net->packetsOf(NMH::pktRequest).size(), 1);
}

void TestNewMemberHistoryService::aPreviewAndAVoiceNoteOfTheServeAreKept()
{
    net->peers = {peer(4)};
    service->onJoinedAsNewMember(groupNumber, chatId);
    service->onPeerCameOnline(groupNumber, ToxPk(key(4)));
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 1);
    const NMH::Request request = NMH::readRequest(net->packetsOf(NMH::pktRequest).first());
    const ToxPk server(key(4));
    service->onPacket(groupNumber, server,
                      NMH::answer(request.session, NMH::verdictServing, request.since, 2, 5000),
                      false);
    const qint64 ts = QDateTime::currentSecsSinceEpoch() - 3 * 24 * 3600;

    NMH::Preview preview;
    preview.session = request.session;
    preview.msgId = QByteArray(32, '\x55');
    preview.author = key(7);
    preview.ts = ts;
    preview.name = QStringLiteral("Author");
    preview.filename = QStringLiteral("photo.jpg");
    preview.size = 400000;
    preview.width = 320;
    preview.height = 240;
    preview.jpeg = QByteArray("\xFF\xD8\xFF\xE0", 4) + QByteArray(100, '\x01');
    // From another member than the server: dropped.
    service->onPacket(groupNumber, ToxPk(key(5)), NMH::preview(preview), false);
    QVERIFY(net->delivered.isEmpty());
    // KHANDAQ (task 31, version 2.1): the server of the row is named before it is stored.
    QStringList served;
    connect(service.get(), &NewMemberHistoryService::servedRow, this,
            [this, &served](int group, const QByteArray& author, const QByteArray& fileId,
                            const QString& serverHex) {
                served.append(QStringLiteral("%1 %2 %3 %4 %5")
                                  .arg(group)
                                  .arg(QString::fromLatin1(author.toHex().left(4)))
                                  .arg(QString::fromLatin1(fileId.toHex().left(4)))
                                  .arg(serverHex.left(4))
                                  .arg(net->delivered.size()));
            });
    service->onPacket(groupNumber, server, NMH::preview(preview), false);
    QCOMPARE(net->delivered.size(), 1);
    QVERIFY(net->delivered.first().preview);
    QCOMPARE(net->delivered.first().fileId, preview.msgId);
    QCOMPARE(net->delivered.first().author, ToxPk(key(7)));
    QVERIFY(store->isNewMemberHistoryPreview(chatId, preview.msgId));

    // A voice note in two parts, whole once its SHA-256 matches.
    const QByteArray bytes(NMH::chunkPayload + 1000, '\x33');
    NMH::Voice voice;
    voice.session = request.session;
    voice.msgId = QByteArray(32, '\x66');
    voice.author = key(8);
    voice.ts = ts;
    voice.name = QStringLiteral("Speaker");
    voice.filename = QStringLiteral("note.file.m4a");
    voice.size = bytes.size();
    voice.chunks = NMH::chunksOf(bytes.size());
    voice.sha256 = QCryptographicHash::hash(bytes, QCryptographicHash::Sha256);
    service->onPacket(groupNumber, server, NMH::voice(voice), false);
    service->onPacket(groupNumber, server,
                      NMH::part(request.session, voice.msgId, 0, bytes, 0, NMH::chunkPayload),
                      false);
    QCOMPARE(net->delivered.size(), 1);
    service->onPacket(groupNumber, server,
                      NMH::part(request.session, voice.msgId, 1, bytes, NMH::chunkPayload, 1000),
                      false);
    QCOMPARE(net->delivered.size(), 2);
    // Each named before it was stored (the last number: how many were stored then).
    const QString serverHex = QString::fromLatin1(key(4).toHex().toUpper().left(4));
    QCOMPARE(served,
             (QStringList{QStringLiteral("%1 0711 5555 %2 0").arg(groupNumber).arg(serverHex),
                          QStringLiteral("%1 0811 6666 %2 1").arg(groupNumber).arg(serverHex)}));
    QVERIFY(!net->delivered.last().preview);
    QCOMPARE(net->delivered.last().data, bytes);
    QCOMPARE(net->delivered.last().fileName, QStringLiteral("note.file.m4a"));

    // Parts out of order drop the note.
    voice.msgId = QByteArray(32, '\x67');
    service->onPacket(groupNumber, server, NMH::voice(voice), false);
    service->onPacket(groupNumber, server,
                      NMH::part(request.session, voice.msgId, 1, bytes, NMH::chunkPayload, 1000),
                      false);
    service->onPacket(groupNumber, server,
                      NMH::part(request.session, voice.msgId, 0, bytes, 0, NMH::chunkPayload),
                      false);
    QCOMPARE(net->delivered.size(), 2);
}

/**
 * KHANDAQ (05.12.2026): got is every row the new member stored from the serve (rule 19): a preview
 * and a voice note the node took count as its texts and files do, with their bytes and their time,
 * so a serve cut after them asks the next member for what is left after the newest; one the node
 * did not take (it had that file already) counts for nothing.
 */
void TestNewMemberHistoryService::aPreviewAndAVoiceNoteStoredCountAsRowsOfTheServe()
{
    net->peers = {peer(4), peer(5)};
    service->onJoinedAsNewMember(groupNumber, chatId);
    service->onPeerCameOnline(groupNumber, ToxPk(key(4)));
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 1);
    const NMH::Request request = NMH::readRequest(net->packetsOf(NMH::pktRequest).first());
    const ToxPk server(key(4));
    service->onPacket(groupNumber, server,
                      NMH::answer(request.session, NMH::verdictServing, request.since, 4, 90000),
                      false);
    QCOMPARE(net->openSession, request.session);
    const qint64 now = QDateTime::currentSecsSinceEpoch();

    // A text the node kept, four days old.
    service->onSessionRowTaken(groupNumber, request.session, now - 4 * 86400, 40);
    // A preview, three days old.
    NMH::Preview preview;
    preview.session = request.session;
    preview.msgId = QByteArray(32, '\x55');
    preview.author = key(7);
    preview.ts = now - 3 * 86400;
    preview.name = QStringLiteral("Author");
    preview.filename = QStringLiteral("photo.jpg");
    preview.size = 400000;
    preview.width = 320;
    preview.height = 240;
    preview.jpeg = QByteArray("\xFF\xD8\xFF\xE0", 4) + QByteArray(100, '\x01');
    service->onPacket(groupNumber, server, NMH::preview(preview), false);
    // A voice note, two days old: the newest row stored.
    const QByteArray bytes(1000, '\x33');
    NMH::Voice voice;
    voice.session = request.session;
    voice.msgId = QByteArray(32, '\x66');
    voice.author = key(8);
    voice.ts = now - 2 * 86400;
    voice.name = QStringLiteral("Speaker");
    voice.filename = QStringLiteral("note.file.m4a");
    voice.size = bytes.size();
    voice.chunks = NMH::chunksOf(bytes.size());
    voice.sha256 = QCryptographicHash::hash(bytes, QCryptographicHash::Sha256);
    service->onPacket(groupNumber, server, NMH::voice(voice), false);
    service->onPacket(groupNumber, server,
                      NMH::part(request.session, voice.msgId, 0, bytes, 0, bytes.size()), false);
    QCOMPARE(net->delivered.size(), 2);
    // A preview the node did not take, a day old: not a row stored.
    net->refuseDelivery = true;
    preview.msgId = QByteArray(32, '\x56');
    preview.ts = now - 86400;
    service->onPacket(groupNumber, server, NMH::preview(preview), false);
    QVERIFY(!store->isNewMemberHistoryPreview(chatId, preview.msgId));

    // Cut after them: the next member is asked for the rest after the newest row stored.
    service->onPacket(groupNumber, server,
                      NMH::end(request.session, NMH::statusStopped, 4, now - 86400), false);
    QTRY_COMPARE(net->packetsOf(NMH::pktRequest).size(), 2);
    QCOMPARE(net->sent.last().to, ToxPk(key(5)));
    const NMH::Request next = NMH::readRequest(net->packetsOf(NMH::pktRequest).last());
    QCOMPARE(next.most, NMH::mostRows - 3);
    QCOMPARE(next.since, now - 2 * 86400);
}

void TestNewMemberHistoryService::theSettingIsTheFoundersAloneAndTheirsIsTold()
{
    // From a member who is not the founder: nothing; from the founder: taken.
    service->onPacket(groupNumber, ToxPk(key(4)), NMH::setting(true), false);
    QCOMPARE(store->newMemberHistoryHeld(chatId), NMH::settingUnknown);
    service->onPacket(groupNumber, ToxPk(key(4)), NMH::setting(true), true);
    QCOMPARE(store->newMemberHistoryHeld(chatId), NMH::settingVisible);
    service->onPacket(groupNumber, ToxPk(key(4)), NMH::setting(false), true);
    QCOMPARE(store->newMemberHistoryHeld(chatId), NMH::settingHidden);

    // A member who is not the founder cannot choose.
    service->onSettingChosen(chatId, true);
    QVERIFY(net->packetsOf(NMH::pktSetting).isEmpty());
    // The founder's choice is kept and told to the whole group...
    net->founder = true;
    service->onSettingChosen(chatId, true);
    QCOMPARE(store->newMemberHistoryOwn(chatId), NMH::settingVisible);
    QCOMPARE(net->packetsOf(NMH::pktSetting).size(), 1);
    QVERIFY(net->sent.last().toGroup);
    QCOMPARE(NMH::readSetting(net->sent.last().packet), NMH::settingVisible);
    // ...and to each member who joins, a moment later, privately.
    service->onPeerCameOnline(groupNumber, ToxPk(key(6)));
    QTRY_COMPARE(net->packetsOf(NMH::pktSetting).size(), 2);
    QVERIFY(!net->sent.last().toGroup);
    QCOMPARE(net->sent.last().to, ToxPk(key(6)));
}

namespace {
/** The vectors' camera photo and the same cleaned (tools/media-metadata). */
QPair<QByteArray, QByteArray> cameraPhoto()
{
    QFile file(QStringLiteral(KHANDAQ_MEDIA_METADATA_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    const QJsonObject vectors = QJsonDocument::fromJson(file.readAll()).object();
    const QJsonObject kase = vectors.value(QStringLiteral("jpeg")).toArray().first().toObject();
    return qMakePair(QByteArray::fromHex(kase.value(QStringLiteral("inHex")).toString().toLatin1()),
                     QByteArray::fromHex(kase.value(QStringLiteral("expectHex")).toString().toLatin1()));
}
} // namespace

/**
 * KHANDAQ (MED-25, docs/MEDIA-METADATA.md sections 1 and 4): a photo goes to a new member clean: a small one whole as
 * the vectors clean it, a larger one as a preview without the comment and the Exif of its source.
 */
void TestNewMemberHistoryService::aPhotoGoesToANewMemberClean()
{
    const QPair<QByteArray, QByteArray> camera = cameraPhoto();
    QVERIFY(camera.first.contains("41") && camera.first.contains("KQ-7 Pro"));
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString small = dir.filePath(QStringLiteral("IMG_1.jpg"));
    {
        QFile out(small);
        QVERIFY(out.open(QIODevice::WriteOnly) && out.write(camera.first) == camera.first.size());
    }
    // A photo too large to go whole: noise, so its JPEG stays large, with a comment and the camera's Exif.
    QImage noise(700, 500, QImage::Format_RGB32);
    quint32 seed = 7;
    for (int y = 0; y < noise.height(); ++y) {
        for (int x = 0; x < noise.width(); ++x) {
            seed = seed * 1664525u + 1013904223u;
            noise.setPixel(x, y, qRgb(static_cast<int>(seed >> 24), static_cast<int>((seed >> 16) & 0xFF),
                                      static_cast<int>((seed >> 8) & 0xFF)));
        }
    }
    QByteArray encoded;
    QBuffer buffer(&encoded);
    QVERIFY(buffer.open(QIODevice::WriteOnly));
    QVERIFY(noise.save(&buffer, "JPEG", 95));
    const QByteArray comment = QByteArray("\xFF\xFE\x00\x1Ataken at the old harbour", 28);
    const int exifStart = camera.first.indexOf(QByteArray("\xFF\xE1", 2));
    const int exifLength = (static_cast<uchar>(camera.first.at(exifStart + 2)) << 8)
                           + static_cast<uchar>(camera.first.at(exifStart + 3)) + 2;
    const QByteArray large =
        encoded.left(2) + camera.first.mid(exifStart, exifLength) + comment + encoded.mid(2);
    QVERIFY(large.size() > NMH::wholeFileMax);
    const QString big = dir.filePath(QStringLiteral("IMG_2.jpg"));
    {
        QFile out(big);
        QVERIFY(out.open(QIODevice::WriteOnly) && out.write(large) == large.size());
    }

    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    NewMemberHistoryService::ServedRow first;
    first.timeMs = now - 2 * 3600 * 1000;
    first.author = key(7);
    first.authorName = QStringLiteral("Author 7");
    first.isFile = true;
    first.fileId = QByteArray(32, '\x21');
    first.fileName = QStringLiteral("IMG_1.jpg");
    first.filePath = small;
    first.fileSize = camera.first.size();
    NewMemberHistoryService::ServedRow second = first;
    second.timeMs = now - 3600 * 1000;
    second.fileId = QByteArray(32, '\x22');
    second.fileName = QStringLiteral("IMG_2.jpg");
    second.filePath = big;
    second.fileSize = large.size();
    rows = {first, second};
    store->holdNewMemberHistory(chatId, NMH::settingVisible);
    QSignalSpy ended(service.get(), &NewMemberHistoryService::serveEnded);
    service->onPacket(groupNumber, ToxPk(key(9)),
                      NMH::request(78, now / 1000 - NMH::windowSeconds, 0, NMH::mostRows, 0), false);
    QTRY_COMPARE(ended.count(), 1);

    const QVector<QByteArray> whole = net->packetsOf(0x03, 0x01);
    QCOMPARE(whole.size(), 1);
    QVERIFY(whole.first().endsWith(camera.second));
    QVERIFY(!whole.first().contains("KQ-7 Pro"));
    QVERIFY(!whole.first().contains("harbour"));
    const QVector<QByteArray> previews = net->packetsOf(NMH::pktPreview);
    QCOMPARE(previews.size(), 1);
    const NMH::Preview preview = NMH::readPreview(previews.first());
    QVERIFY(preview.ok);
    QVERIFY(Air::MediaClean::isClean(preview.jpeg));
    QVERIFY(!preview.jpeg.contains("harbour"));
    QVERIFY(!preview.jpeg.contains("KQ-7 Pro"));
    QVERIFY(!preview.jpeg.contains("Exif"));
}

/**
 * KHANDAQ (15.12.2026): a file of a serve goes only while it is the file its row kept: one changed
 * since it came or went (its stamp) does not go, nor, for a row kept before stamps, one that is no
 * longer as long as the row says; the others go as before.
 */
void TestNewMemberHistoryService::onlyTheFileItsRowKeptGoesToANewMember()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const auto put = [&dir](const QString& name, const QByteArray& bytes) {
        const QString path = dir.filePath(name);
        QFile out(path);
        return out.open(QIODevice::WriteOnly) && out.write(bytes) == bytes.size() ? path
                                                                                 : QString();
    };
    const QString same = put(QStringLiteral("same.txt"), "the plan of the house");
    const QString changed = put(QStringLiteral("changed.txt"), "the plan of the house");
    const QString unstamped = put(QStringLiteral("unstamped.txt"), "the plan of the yard");
    const QString shorter = put(QStringLiteral("shorter.txt"), "the plan of the roof");
    QVERIFY(!same.isEmpty() && !changed.isEmpty() && !unstamped.isEmpty() && !shorter.isEmpty());
    const qint64 now = QDateTime::currentMSecsSinceEpoch();
    const auto fileRow = [now](char id, const QString& path, qint64 size) {
        NewMemberHistoryService::ServedRow row;
        row.timeMs = now - 3600 * 1000 + id;
        row.author = key(7);
        row.authorName = QStringLiteral("Author 7");
        row.isFile = true;
        row.fileId = QByteArray(32, id);
        row.fileName = QStringLiteral("plan.txt");
        row.filePath = path;
        row.fileSize = size;
        return row;
    };
    NewMemberHistoryService::ServedRow sameRow = fileRow('a', same, 21);
    sameRow.fileStamp = Air::fileStampAt(same);
    NewMemberHistoryService::ServedRow changedRow = fileRow('b', changed, 21);
    changedRow.fileStamp = Air::fileStampAt(changed);
    {
        // Other words of the same length, written a minute later.
        QFile out(changed);
        QVERIFY(out.open(QIODevice::WriteOnly));
        QCOMPARE(out.write("the plan of the barns"), qint64{21});
        // Written out first: a write the close flushed would make the time of its change now.
        QVERIFY(out.flush());
        QVERIFY(out.setFileTime(QDateTime::fromMSecsSinceEpoch(changedRow.fileStamp.modifiedMs)
                                    .addSecs(60),
                                QFileDevice::FileModificationTime));
    }
    QVERIFY(!(changedRow.fileStamp == Air::fileStampAt(changed)));
    rows = {sameRow, changedRow, fileRow('c', unstamped, 20), fileRow('d', shorter, 99)};
    store->holdNewMemberHistory(chatId, NMH::settingVisible);
    QSignalSpy ended(service.get(), &NewMemberHistoryService::serveEnded);
    service->onPacket(groupNumber, ToxPk(key(9)),
                      NMH::request(79, now / 1000 - NMH::windowSeconds, 0, NMH::mostRows, 0),
                      false);
    QTRY_COMPARE(ended.count(), 1);

    QStringList served;
    for (const QByteArray& packet : net->packetsOf(0x03, 0x01)) {
        served.append(QString::fromLatin1(packet.mid(8, 1)));
    }
    QCOMPARE(served, (QStringList{QStringLiteral("a"), QStringLiteral("c")}));
}

QTEST_GUILESS_MAIN(TestNewMemberHistoryService)
#include "newmemberhistoryservice_test.moc"
