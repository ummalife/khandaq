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

#include "src/core/groupid.h"
#include "src/core/icoregroupquery.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/air/airgroup.h"
#include "src/model/group.h"
#include "src/widget/air/airgroupdossier.h"
#include "src/widget/air/airgroupviews.h"

#include "mock/mockcoreidhandler.h"

#include <QApplication>
#include <QElapsedTimer>
#include <QHash>
#include <QPointer>
#include <QSignalSpy>
#include <QtTest/QtTest>

#include <algorithm>
#include <cstdio>

/**
 * KHANDAQ (task 19A, 03.12.2026): what one presence event of a group costs on the desktop, counted
 * in a group of 128 and of 1000 members, offscreen, and held within bounds. The core is the
 * stand-in CountingGroupQuery, which counts every call the model makes into it (each one takes the
 * core's lock in the app). Times are of the machine and its load; the counts are the measure, and
 * the bounds are on them. Each step prints a line "T19A desktop AFTER ..." (KHANDAQ_T19A_TAG names
 * another run).
 */
namespace {

QString keyOf(int number)
{
    return QStringLiteral("%1").arg(number + 0x1000, 64, 16, QLatin1Char('0')).toUpper();
}

class CountingGroupQuery : public ICoreGroupQuery
{
public:
    mutable qint64 calls = 0;
    int peers = 1;

    GroupId getGroupPersistentId(uint32_t) const override
    {
        ++calls;
        return GroupId(0);
    }
    uint32_t getGroupNumberPeers(int) const override
    {
        ++calls;
        return static_cast<uint32_t>(peers);
    }
    QVector<uint32_t> getGroupPeerList(int) const override
    {
        ++calls;
        QVector<uint32_t> list;
        for (int peer = 0; peer < peers; ++peer) {
            list.append(static_cast<uint32_t>(peer));
        }
        return list;
    }
    QString getGroupPeerName(int, int peerId) const override
    {
        ++calls;
        return peerId == 0 ? QStringLiteral("Me") : QStringLiteral("Member %1").arg(peerId);
    }
    ToxPk getGroupPeerPk(int, int peerId) const override
    {
        ++calls;
        return ToxPk(QByteArray::fromHex(keyOf(peerId).toLatin1()));
    }
    QStringList getGroupPeerNames(int) const override
    {
        ++calls;
        QStringList names;
        for (int peer = 0; peer < peers; ++peer) {
            names.append(getGroupPeerName(0, peer));
        }
        return names;
    }
    bool getGroupAvEnabled(int) const override
    {
        ++calls;
        return false;
    }
};

QVector<Air::GroupMember> crowd(int count, int online)
{
    QVector<Air::GroupMember> members;
    for (int i = 1; i <= count; ++i) {
        Air::GroupMember one;
        one.peerId = static_cast<quint32>(i);
        one.name = i == 1 ? QStringLiteral("Me") : QStringLiteral("Member %1").arg(i);
        one.role = Air::GroupRole::Member;
        one.online = i <= online;
        one.isSelf = i == 1;
        one.publicKey = keyOf(i);
        members.append(one);
    }
    return Air::sortedRoster(members);
}

void report(int members, const char* step, double ms, const QString& extra)
{
    const QString tag = qEnvironmentVariable("KHANDAQ_T19A_TAG", QStringLiteral("AFTER"));
    std::printf("T19A desktop %s members=%d step=%s ms=%.2f %s\n", qPrintable(tag), members, step,
                ms, qPrintable(extra));
    std::fflush(stdout);
}

/** The keys of the member rows of dossier, from the top of the list down. */
QStringList rowsInPlace(const AirGroupDossier& dossier)
{
    // The layouts take a moved row in from the list up, one request after another.
    for (int pass = 0; pass < 4; ++pass) {
        QCoreApplication::sendPostedEvents(nullptr, QEvent::LayoutRequest);
    }
    QList<AirMemberRow*> rows = dossier.findChildren<AirMemberRow*>();
    std::sort(rows.begin(), rows.end(),
              [](const AirMemberRow* one, const AirMemberRow* other) { return one->y() < other->y(); });
    QStringList keys;
    for (const AirMemberRow* const row : rows) {
        keys.append(row->member().publicKey);
    }
    return keys;
}

QStringList keysOf(const QVector<Air::GroupMember>& members)
{
    QStringList keys;
    for (const Air::GroupMember& member : members) {
        keys.append(member.publicKey);
    }
    return keys;
}

/** The rows of a dossier before a refresh, followed through it. */
struct RowsBefore
{
    QList<QPointer<AirMemberRow>> rows;
    QHash<const AirMemberRow*, Air::GroupMember> shown;

    explicit RowsBefore(const AirGroupDossier& dossier)
    {
        for (AirMemberRow* const row : dossier.findChildren<AirMemberRow*>()) {
            rows.append(row);
            shown.insert(row, row->member());
        }
    }
    /** The rows of before that are still there. */
    int kept() const
    {
        return static_cast<int>(
            std::count_if(rows.cbegin(), rows.cend(),
                          [](const QPointer<AirMemberRow>& row) { return !row.isNull(); }));
    }
    /** The rows of before that show another member, or the member otherwise. */
    QList<const AirMemberRow*> changed() const
    {
        QList<const AirMemberRow*> found;
        for (const QPointer<AirMemberRow>& row : rows) {
            if (row && !(row->member() == shown.value(row.data()))) {
                found.append(row.data());
            }
        }
        return found;
    }
};
} // namespace

class TestGroupPresenceCost : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void peerListRefresh_data();
    void peerListRefresh();
    void dossierRefresh_data();
    void dossierRefresh();
    void oneMemberWhoComesOrGoes_data();
    void oneMemberWhoComesOrGoes();

private:
    FriendList friendList;
    MockCoreIdHandler idHandler;
};

void TestGroupPresenceCost::initTestCase()
{
    qRegisterMetaType<ToxPk>("ToxPk");
}

void TestGroupPresenceCost::peerListRefresh_data()
{
    QTest::addColumn<int>("members");
    QTest::newRow("128") << 128;
    QTest::newRow("1000") << 1000;
}

/**
 * Widget::onGroupPeerlistChanged asks for Group::regeneratePeerList at every join, exit and name
 * change, and Core every 30 s for each group. A read that finds the list as it was says nothing
 * changed; a group coming online, whose members join one by one, is read a few times, not once
 * for each of them.
 */
void TestGroupPresenceCost::peerListRefresh()
{
    QFETCH(int, members);
    CountingGroupQuery query;
    query.peers = members;
    Group group(0, GroupId(QByteArray(32, '\x5C')), QStringLiteral("Synthetic"), false,
                QStringLiteral("Me"), query, idHandler, friendList);
    group.regeneratePeerList();

    QSignalSpy numPeers(&group, &Group::numPeersChanged);
    QSignalSpy refreshed(&group, &Group::peerListRefreshed);
    QSignalSpy read(&group, &Group::peerListRead);
    QSignalSpy joined(&group, &Group::userJoined);

    // One read with nothing changed, the 30 s look of Core.
    query.calls = 0;
    QElapsedTimer timer;
    timer.start();
    group.regeneratePeerList();
    report(members, "regeneratePeerList, nothing changed", timer.nsecsElapsed() / 1e6,
           QStringLiteral("core_calls=%1 numPeersChanged=%2 peerListRefreshed=%3 peerListRead=%4")
               .arg(query.calls)
               .arg(numPeers.count())
               .arg(refreshed.count())
               .arg(read.count()));
    QCOMPARE(numPeers.count(), 0);
    QCOMPARE(refreshed.count(), 0);
    // What waits for toxcore to take it again still tries at every read (GroupMessageDispatcher).
    QCOMPARE(read.count(), 1);

    // One join.
    numPeers.clear();
    refreshed.clear();
    read.clear();
    query.calls = 0;
    query.peers = members + 1;
    timer.restart();
    group.regeneratePeerList();
    report(members, "regeneratePeerList, one join", timer.nsecsElapsed() / 1e6,
           QStringLiteral("core_calls=%1 numPeersChanged=%2 peerListRefreshed=%3 userJoined=%4")
               .arg(query.calls)
               .arg(numPeers.count())
               .arg(refreshed.count())
               .arg(joined.count()));
    QCOMPARE(numPeers.count(), 1);
    QCOMPARE(refreshed.count(), 1);
    QCOMPARE(read.count(), 1);
    QCOMPARE(joined.count(), 1);

    // A storm: the group comes online and its members join one by one, a join a millisecond, each
    // asking for a read as Widget::onGroupPeerlistChanged does.
    Group fresh(1, GroupId(QByteArray(32, '\x5D')), QStringLiteral("Storm"), false,
                QStringLiteral("Me"), query, idHandler, friendList);
    query.peers = 1;
    fresh.regeneratePeerList();
    QSignalSpy stormPeers(&fresh, &Group::numPeersChanged);
    QSignalSpy stormRefreshed(&fresh, &Group::peerListRefreshed);
    QSignalSpy stormRead(&fresh, &Group::peerListRead);
    QSignalSpy stormJoined(&fresh, &Group::userJoined);
    query.calls = 0;
    timer.restart();
    for (int peers = 2; peers <= members; ++peers) {
        query.peers = peers;
        fresh.regeneratePeerListSoon();
        QTest::qWait(1);
    }
    QTRY_COMPARE_WITH_TIMEOUT(fresh.getPeersCount(), members, 10000);
    const qint64 stormMs = timer.elapsed();
    report(members, "storm of joins (a read asked per join)", timer.nsecsElapsed() / 1e6,
           QStringLiteral("joins=%1 reads=%2 core_calls=%3 numPeersChanged=%4 "
                          "peerListRefreshed=%5")
               .arg(members - 1)
               .arg(stormRead.count())
               .arg(query.calls)
               .arg(stormPeers.count())
               .arg(stormRefreshed.count()));
    // Every member who came is told of once, whatever the reads.
    QCOMPARE(stormJoined.count(), members - 1);
    // A read gathers the asks of peerListSettleMs: however slow the machine, no more reads than
    // that allows in the time the storm took.
    const qint64 readsAllowed = stormMs / Group::peerListSettleMs + 2;
    QVERIFY2(stormRead.count() <= readsAllowed,
             qPrintable(QStringLiteral("%1 reads for %2 joins in %3 ms, at most %4")
                            .arg(stormRead.count())
                            .arg(members - 1)
                            .arg(stormMs)
                            .arg(readsAllowed)));
    QVERIFY(stormRead.count() < members - 1);
    QVERIFY(stormRefreshed.count() <= stormRead.count());
    QVERIFY(stormPeers.count() <= stormRead.count());
}

void TestGroupPresenceCost::oneMemberWhoComesOrGoes_data()
{
    QTest::addColumn<int>("online");
    QTest::newRow("10") << 10;
    QTest::newRow("100") << 100;
    QTest::newRow("500") << 500;
}

/**
 * KHANDAQ (task 19A, PWR-02, 05.12.2026): a member who comes or goes, as Widget hands Core's join
 * and exit on (Group::peerJoined, Group::peerExited), costs the same with 10, 100 and 500 online:
 * the name of the one who came, and nothing for the one who went. Each read the whole list
 * (regeneratePeerList: about 2 questions a member online, 1001 with 500). The members and what is
 * told of them are what a read of the whole list gives.
 */
void TestGroupPresenceCost::oneMemberWhoComesOrGoes()
{
    QFETCH(int, online);
    CountingGroupQuery query;
    query.peers = online;
    Group group(0, GroupId(QByteArray(32, '\x5E')), QStringLiteral("Synthetic"), false,
                QStringLiteral("Me"), query, idHandler, friendList);
    group.regeneratePeerList();
    QSignalSpy joined(&group, &Group::userJoined);
    QSignalSpy left(&group, &Group::userLeft);
    QSignalSpy numPeers(&group, &Group::numPeersChanged);
    QSignalSpy read(&group, &Group::peerListRead);

    // Five members come, one after another, then go again, the last first.
    constexpr int comers = 5;
    qint64 joinCalls = 0;
    QElapsedTimer timer;
    timer.start();
    for (int one = 0; one < comers; ++one) {
        const int peerId = online + one;
        query.peers = peerId + 1;
        const ToxPk key = query.getGroupPeerPk(0, peerId);
        query.calls = 0;
        group.peerJoined(static_cast<uint32_t>(peerId), key);
        joinCalls = std::max(joinCalls, query.calls);
    }
    const double joinMs = timer.nsecsElapsed() / 1e6 / comers;
    QCOMPARE(group.getPeersCount(), online + comers);
    QCOMPARE(joined.count(), comers);
    QCOMPARE(numPeers.count(), comers);
    QCOMPARE(read.count(), comers);
    const QMap<ToxPk, QString> afterJoins = group.getPeerList();

    qint64 exitCalls = 0;
    timer.restart();
    for (int one = comers - 1; one >= 0; --one) {
        query.peers = online + one;
        query.calls = 0;
        group.peerExited(static_cast<uint32_t>(online + one));
        exitCalls = std::max(exitCalls, query.calls);
    }
    const double exitMs = timer.nsecsElapsed() / 1e6 / comers;
    report(online, "one member who comes (Group::peerJoined)", joinMs,
           QStringLiteral("core_calls=%1").arg(joinCalls));
    report(online, "one member who goes (Group::peerExited)", exitMs,
           QStringLiteral("core_calls=%1").arg(exitCalls));
    QCOMPARE(group.getPeersCount(), online);
    QCOMPARE(left.count(), comers);

    // The name of the one who came; nothing for the one who went, which toxcore dropped already.
    QVERIFY2(joinCalls <= 1, qPrintable(QStringLiteral("a join asked %1 questions").arg(joinCalls)));
    QVERIFY2(exitCalls == 0, qPrintable(QStringLiteral("an exit asked %1 questions").arg(exitCalls)));

    // As a read of the whole list has them, after the joins and after the exits.
    Group again(1, GroupId(QByteArray(32, '\x5F')), QStringLiteral("Read"), false,
                QStringLiteral("Me"), query, idHandler, friendList);
    QCOMPARE(group.getPeerList(), again.getPeerList());
    query.peers = online + comers;
    again.regeneratePeerList();
    QCOMPARE(afterJoins, again.getPeerList());
}

void TestGroupPresenceCost::dossierRefresh_data()
{
    QTest::addColumn<int>("members");
    QTest::newRow("128") << 128;
    QTest::newRow("1000") << 1000;
}

/**
 * The open group dossier as GroupChatForm::refreshMembers hands it the members: one member who
 * comes online changes their own row, which moves to the members online; one who goes takes only
 * their row. No row is made again.
 */
void TestGroupPresenceCost::dossierRefresh()
{
    QFETCH(int, members);
    const int online = members * 29 / 100;
    QWidget host;
    host.resize(1100, 640);
    auto* const dossier = new AirGroupDossier(&host);
    host.show();
    AirGroupInfo info;
    info.name = QStringLiteral("Synthetic");
    info.groupKey = keyOf(0);
    info.privacy = Air::GroupPrivacy::InviteOnly;
    info.members = crowd(members, online);
    info.reach = Air::GroupReach::make(members, members, online - 1, true);
    QElapsedTimer timer;
    timer.start();
    dossier->setInfo(info);
    dossier->open();
    QCoreApplication::processEvents();
    report(members, "dossier first fill", timer.nsecsElapsed() / 1e6,
           QStringLiteral("rows=%1").arg(dossier->findChildren<AirMemberRow*>().size()));
    QCOMPARE(dossier->findChildren<AirMemberRow*>().size(), members);
    QCOMPARE(rowsInPlace(*dossier), keysOf(info.members));

    // One member comes online.
    const RowsBefore beforeOnline(*dossier);
    QString cameKey;
    for (Air::GroupMember& one : info.members) {
        if (!one.online) {
            one.online = true;
            cameKey = one.publicKey;
            break;
        }
    }
    info.members = Air::sortedRoster(info.members);
    info.reach = Air::GroupReach::make(members, members, online, true);
    timer.restart();
    dossier->setInfo(info);
    QCoreApplication::processEvents();
    double ms = timer.nsecsElapsed() / 1e6;
    int rows = dossier->findChildren<AirMemberRow*>().size();
    QList<const AirMemberRow*> changed = beforeOnline.changed();
    report(members, "dossier refresh, one member online", ms,
           QStringLiteral("rows=%1 rows_made_anew=%2 rows_changed=%3")
               .arg(rows)
               .arg(rows - beforeOnline.kept())
               .arg(changed.size()));
    QCOMPARE(rows - beforeOnline.kept(), 0);
    QCOMPARE(changed.size(), 1);
    QCOMPARE(changed.first()->member().publicKey, cameKey);
    QVERIFY(changed.first()->member().online);
    QCOMPARE(rowsInPlace(*dossier), keysOf(info.members));

    // One member goes.
    const RowsBefore beforeGone(*dossier);
    const QString goneKey = info.members.last().publicKey;
    info.members.removeLast();
    info.reach = Air::GroupReach::make(members - 1, members - 1, online, true);
    timer.restart();
    dossier->setInfo(info);
    QCoreApplication::processEvents();
    ms = timer.nsecsElapsed() / 1e6;
    rows = dossier->findChildren<AirMemberRow*>().size();
    changed = beforeGone.changed();
    report(members, "dossier refresh, one member gone", ms,
           QStringLiteral("rows=%1 rows_made_anew=%2 rows_changed=%3 rows_gone=%4")
               .arg(rows)
               .arg(rows - beforeGone.kept())
               .arg(changed.size())
               .arg(beforeGone.rows.size() - beforeGone.kept()));
    QCOMPARE(rows, members - 1);
    QCOMPARE(beforeGone.kept(), members - 1);
    QVERIFY(changed.isEmpty());
    QVERIFY(!rowsInPlace(*dossier).contains(goneKey));
    QCOMPARE(rowsInPlace(*dossier), keysOf(info.members));
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestGroupPresenceCost test;
    return QTest::qExec(&test, argc, argv);
}

#include "grouppresencecost_test.moc"
