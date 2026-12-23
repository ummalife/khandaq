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

#include "grouphiddenlistservice.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airlocalstore.h"

#include <QDateTime>
#include <QDebug>
#include <QRandomGenerator>
#include <QTimer>

#include <algorithm>
#include <utility>

namespace Hidden = Air::GroupHiddenList;

struct GroupHiddenListService::Pace
{
    Hidden::ChangePace pace;
    QTimer timer;
};

GroupHiddenListService::GroupHiddenListService(ICoreGroupHiddenList& net_, Air::LocalStore& store_,
                                               StoreChanged storeChanged_, QObject* parent)
    : QObject(parent)
    , net(net_)
    , store(store_)
    , storeChanged(std::move(storeChanged_))
{
    monotonic.start();
}

GroupHiddenListService::~GroupHiddenListService() = default;

void GroupHiddenListService::setTiming(const Timing& timing_)
{
    timing = timing_;
}

void GroupHiddenListService::setClocks(Clock wallSeconds, Clock monotonicMs)
{
    wallClock = std::move(wallSeconds);
    monotonicClock = std::move(monotonicMs);
}

GroupHiddenListService::Change GroupHiddenListService::change(const QByteArray& chatId, bool hidden)
{
    const int group = net.hiddenListGroupNumber(chatId);
    // Rules 1 and 3: the founder and the moderators alone, as toxcore gives our role now, never in
    // Khandaq Community.
    if (group < 0 || Air::Community::isCommunity(chatId) || !net.hiddenListSelfManages(group)) {
        return Change::NotAllowed;
    }
    // Rule 2: only while the group is connected here; nothing is kept to go later.
    if (!net.hiddenListConnected(group)) {
        return Change::NotConnected;
    }
    const Hidden::State before = store.groupHiddenListHeld(chatId);
    const bool wasHidden = !before.isEmpty() && before.hidden;
    if (wasHidden == hidden) {
        return Change::Same;
    }
    // Rule 7: newer than what this device holds, even on a clock that is behind.
    Hidden::State next;
    next.setAt = Hidden::setAtFor(before, nowSeconds());
    next.hidden = hidden;
    if (store.holdGroupHiddenList(chatId, next)) {
        saved();
    }
    qDebug() << "Group" << group << "member list" << (hidden ? "hidden" : "shown") << "here";
    emit lineTaken(chatId, ToxPk(), hidden);
    emit changed(chatId);
    // Rule 15: at most one change in 30 s; the last of those made sooner goes when they end.
    std::shared_ptr<Pace>& pace = paces[chatId];
    if (!pace) {
        pace = std::make_shared<Pace>();
        pace->timer.setSingleShot(true);
        connect(&pace->timer, &QTimer::timeout, this, [this, chatId] { sendDue(chatId); });
    }
    if (pace->pace.change(nowMs(), next)) {
        pace->timer.stop();
        sendChange(group, next);
    } else {
        scheduleDue(chatId);
    }
    return Change::Done;
}

void GroupHiddenListService::onPacket(int group, const ToxPk& member, const QByteArray& packet,
                                      bool fromManager)
{
    const QByteArray chatId = net.hiddenListGroupChatId(group);
    if (chatId.isEmpty() || member.isEmpty()) {
        return;
    }
    const Hidden::State before = store.groupHiddenListHeld(chatId);
    const Hidden::Taken taken = Hidden::take(before, packet, fromManager,
                                             Air::Community::isCommunity(chatId), nowSeconds());
    if (taken.outcome == Hidden::Outcome::Dropped) {
        qDebug() << "Group" << group << "member list state dropped:"
                 << Hidden::reasonName(taken.reason);
        return;
    }
    if (taken.outcome != Hidden::Outcome::Newer) {
        return;
    }
    if (store.holdGroupHiddenList(chatId, taken.held)) {
        saved();
    }
    qDebug() << "Group" << group << "member list" << (taken.held.hidden ? "hidden" : "shown");
    // A change of ours that waits is older than this one now: it goes nowhere (rule 6).
    const std::shared_ptr<Pace> pace = paces.value(chatId);
    if (pace) {
        pace->pace.drop();
        pace->timer.stop();
    }
    if (taken.line != Hidden::Line::None) {
        emit lineTaken(chatId, member, taken.line == Hidden::Line::Hid);
    }
    emit changed(chatId);
}

void GroupHiddenListService::onPeerCameOnline(int group, const ToxPk& member)
{
    const QByteArray chatId = net.hiddenListGroupChatId(group);
    if (chatId.isEmpty() || member.isEmpty()) {
        return;
    }
    const bool community = Air::Community::isCommunity(chatId);
    const Hidden::State held = store.groupHiddenListHeld(chatId);
    if (!Hidden::sendsAtJoin(community, net.hiddenListSelfManages(group), held)) {
        return;
    }
    // Rule 14: at once, then again later for a member whose toxcore did not know our role yet;
    // the state held then, while we still manage the group and the member is still in it.
    net.sendHiddenListPacket(group, member, Hidden::packet(held, false));
    QTimer::singleShot(joinDelayMs(), this, [this, group, chatId, member, community] {
        if (net.hiddenListGroupChatId(group) != chatId) {
            return;
        }
        const Hidden::State now = store.groupHiddenListHeld(chatId);
        if (Hidden::sendsAtJoin(community, net.hiddenListSelfManages(group), now)) {
            net.sendHiddenListPacket(group, member, Hidden::packet(now, false));
        }
    });
}

void GroupHiddenListService::onDeleted(const QByteArray& chatId)
{
    paces.remove(chatId);
    if (store.forgetGroupHiddenList(chatId)) {
        saved();
        emit changed(chatId);
    }
}

void GroupHiddenListService::sendChange(int group, const Hidden::State& state)
{
    if (!net.sendHiddenListPacketToGroup(group, Hidden::packet(state, true))) {
        // Rule 16: a member who missed it gets the state at their next join.
        qDebug() << "Group" << group << "member list change not sent";
    }
}

void GroupHiddenListService::sendDue(const QByteArray& chatId)
{
    const std::shared_ptr<Pace> pace = paces.value(chatId);
    if (!pace) {
        return;
    }
    Hidden::State due;
    if (!pace->pace.takeDue(nowMs(), &due)) {
        scheduleDue(chatId);
        return;
    }
    const int group = net.hiddenListGroupNumber(chatId);
    // Still ours to send, and still the state held: a newer one taken meanwhile stands.
    if (group < 0 || !net.hiddenListSelfManages(group)
        || store.groupHiddenListHeld(chatId) != due) {
        return;
    }
    sendChange(group, due);
}

void GroupHiddenListService::scheduleDue(const QByteArray& chatId)
{
    const std::shared_ptr<Pace> pace = paces.value(chatId);
    if (!pace || !pace->pace.waits()) {
        return;
    }
    qint64 wait = std::min<qint64>(std::max<qint64>(1, pace->pace.dueAtMs() - nowMs()),
                                   Hidden::changeMs);
    if (timing.paceCheckMs > 0) {
        wait = std::min<qint64>(wait, timing.paceCheckMs);
    }
    pace->timer.start(static_cast<int>(wait));
}

void GroupHiddenListService::saved()
{
    if (storeChanged) {
        storeChanged();
    }
}

quint64 GroupHiddenListService::nowSeconds() const
{
    const qint64 now = wallClock ? wallClock() : QDateTime::currentSecsSinceEpoch();
    return now > 0 ? static_cast<quint64>(now) : 0;
}

qint64 GroupHiddenListService::nowMs() const
{
    return monotonicClock ? monotonicClock() : monotonic.elapsed();
}

int GroupHiddenListService::joinDelayMs() const
{
    const int spread = std::max(0, timing.joinSpreadMs);
    return std::max(0, timing.joinLeastMs)
           + static_cast<int>(QRandomGenerator::global()->bounded(spread + 1));
}
