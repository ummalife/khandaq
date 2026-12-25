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

#include "groupmoderationservice.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airlocalstore.h"

#include <QDateTime>
#include <QDebug>
#include <QRandomGenerator>
#include <QTimer>

#include <algorithm>
#include <utility>

namespace GM = Air::GroupModeration;

namespace {
/** A deletion or a purge takes rows; a ban and an unban take none (rule 32). */
bool takesRows(const GM::Entry& entry)
{
    return entry.kind() == GM::kindDeletion || entry.kind() == GM::kindPurge;
}

/** A state as the asks compare it (rule 25): its count and its digest. */
QString stateOf(int count, const QByteArray& digest)
{
    return QString::number(count) + QLatin1Char(':') + QString::fromLatin1(digest.toHex());
}

GM::Role roleOfKept(Air::GroupRole role)
{
    switch (role) {
    case Air::GroupRole::Founder:
        return GM::Role::Founder;
    case Air::GroupRole::Moderator:
        return GM::Role::Moderator;
    case Air::GroupRole::Member:
        return GM::Role::Member;
    case Air::GroupRole::Observer:
        return GM::Role::Observer;
    }
    return GM::Role::Member;
}
} // namespace

struct GroupModerationService::Exchange
{
    GM::Asks asks;
    /** The 10 s of the ask that waits (rule 25). */
    QTimer askWait;
    /** Made at the first ask answered here, with our role then (rule 27). */
    std::unique_ptr<GM::AnswerPace> pace;
};

GroupModerationService::Action& GroupModerationService::Action::deleteText(const ToxPk& author,
                                                                           quint32 textId)
{
    Wanted one;
    one.kind = GM::kindDeletion;
    one.key = author;
    one.anchorKind = GM::anchorText;
    one.anchor = GM::textAnchor(textId);
    wanted.append(one);
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::deleteFile(const ToxPk& author,
                                                                           const QByteArray& fileId)
{
    Wanted one;
    one.kind = GM::kindDeletion;
    one.key = author;
    one.anchorKind = GM::anchorFile;
    one.anchor = fileId;
    wanted.append(one);
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::purge(const ToxPk& author)
{
    Wanted one;
    one.kind = GM::kindPurge;
    one.key = author;
    one.anchor = QByteArray(GM::keySize, '\0');
    wanted.append(one);
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::ban(const ToxPk& author)
{
    Wanted one;
    one.kind = GM::kindBan;
    one.key = author;
    one.anchor = QByteArray(GM::keySize, '\0');
    wanted.append(one);
    return *this;
}

GroupModerationService::Action& GroupModerationService::Action::unban(const ToxPk& author)
{
    Wanted one;
    one.kind = GM::kindUnban;
    one.key = author;
    one.anchor = QByteArray(GM::keySize, '\0');
    wanted.append(one);
    return *this;
}

bool GroupModerationService::Action::isEmpty() const
{
    return wanted.isEmpty();
}

GroupModerationService::GroupModerationService(ICoreGroupModeration& net_, Air::LocalStore& store_,
                                               StoreChanged storeChanged_, QObject* parent)
    : QObject(parent)
    , net(net_)
    , store(store_)
    , storeChanged(std::move(storeChanged_))
{
    monotonic.start();
}

GroupModerationService::~GroupModerationService() = default;

void GroupModerationService::setTiming(const Timing& timing_)
{
    timing = timing_;
}

void GroupModerationService::setClocks(Clock wallSeconds, Clock monotonicMs)
{
    wallClock = std::move(wallSeconds);
    monotonicClock = std::move(monotonicMs);
}

void GroupModerationService::setDraw(Draw draw_)
{
    drawn = std::move(draw_);
}

GroupModerationService::Result GroupModerationService::act(const QByteArray& chatId,
                                                           const Action& action)
{
    if (action.isEmpty()) {
        return Result::NotAllowed;
    }
    const int group = net.moderationGroupNumber(chatId);
    if (group < 0) {
        return Result::NotAllowed;
    }
    // Rules 1 and 3: the founder and the moderators alone, as toxcore gives our role now, and only
    // while the group is connected here.
    const GM::Role ourRole = net.moderationSelfRole(group);
    if (!GM::isManager(ourRole)) {
        return Result::NotAllowed;
    }
    if (!net.moderationConnected(group)) {
        return Result::NotConnected;
    }
    const ToxPk self = net.moderationSelfKey(group);
    for (const Action::Wanted& one : action.wanted) {
        if (one.key.isEmpty() || one.key == self
            || !GM::mayModerate(ourRole, roleOf(group, chatId, one.key))) {
            return Result::NotAllowed;
        }
    }
    GM::Store working = store.groupModerationHeld(chatId);
    const quint64 now = nowSeconds();
    QVector<GM::Entry> made;
    for (const Action::Wanted& one : action.wanted) {
        const QString keyHex = one.key.toString();
        quint64 heldAt = 0;
        if (one.kind == GM::kindBan || one.kind == GM::kindUnban) {
            heldAt = working.registerFor(keyHex).at();
        } else if (one.kind == GM::kindPurge) {
            heldAt = working.purgeFor(keyHex).at();
        }
        // Rule 18: a file by its 32-byte id; the other checks are those of a receiver (rule 20).
        if (one.anchorKind == GM::anchorFile && one.anchor.size() != GM::keySize) {
            return Result::Failed;
        }
        const GM::Entry entry = GM::Entry::of(one.kind, one.key.getByteArray(),
                                              GM::writeAt(one.kind, heldAt, now), one.anchorKind,
                                              one.anchor);
        if (!GM::readEntry(entry.bytes(), 0).ok()) {
            return Result::Failed;
        }
        if (working.offer(entry).taken()) {
            made.append(entry);
        }
    }
    if (made.isEmpty()) {
        return Result::Done;
    }
    hold(chatId, working);
    // Rule 23: to the group with bit 0, 18 to a packet, at once.
    int sent = 0;
    int packets = 0;
    for (int from = 0; from < made.size(); from += GM::entriesPerPacket) {
        ++packets;
        const QVector<GM::Entry> part = made.mid(from, GM::entriesPerPacket);
        if (net.sendModerationPacketToGroup(group, GM::entriesPacket(GM::flagChange, part))) {
            ++sent;
        }
    }
    qDebug() << "Group" << group << "moderation:" << made.size() << "entries made," << sent << "of"
             << packets << "packets sent";
    emit changed(chatId);
    // Sections 6 and 7: what its deletions and its purge take from the rows here.
    for (const GM::Entry& entry : made) {
        if (takesRows(entry)) {
            emit rowsTaken(chatId, entry, true);
        }
    }
    return Result::Done;
}

void GroupModerationService::removeTheBanned(const QByteArray& chatId, const Action& action)
{
    const int group = net.moderationGroupNumber(chatId);
    if (group < 0) {
        return;
    }
    const GM::Store held = store.groupModerationHeld(chatId);
    for (const Action::Wanted& one : action.wanted) {
        if (one.kind != GM::kindBan || one.key.isEmpty() || !held.banned(one.key.toString())
            || !net.moderationListed(group, one.key)) {
            continue;
        }
        const bool removed = net.removeModeratedMember(group, one.key);
        qDebug() << "Group" << group << "banned member" << (removed ? "removed" : "not removed");
    }
}

bool GroupModerationService::banned(const QByteArray& chatId, const ToxPk& key) const
{
    return !key.isEmpty() && store.groupModerationHeld(chatId).banned(key.toString());
}

QVector<GM::Entry> GroupModerationService::bans(const QByteArray& chatId) const
{
    return store.groupModerationHeld(chatId).bans();
}

int GroupModerationService::heldCount(const QByteArray& chatId) const
{
    return store.groupModerationHeld(chatId).count();
}

bool GroupModerationService::admitsLive(const QByteArray& chatId, const ToxPk& author,
                                        GM::What what, quint8 anchorKind,
                                        const QByteArray& anchor) const
{
    const GM::Store held = store.groupModerationHeld(chatId);
    if (held.count() == 0 || author.isEmpty()) {
        return true;
    }
    const quint64 now = nowSeconds();
    return GM::admits(held, author.toString(), anchorKind, anchor, GM::Way::Live, what, now, now)
        .admitted;
}

void GroupModerationService::onPacket(int group, const ToxPk& sender, GM::Role senderRole,
                                      const QByteArray& packet)
{
    if (!GM::isOurs(packet) || sender.isEmpty()) {
        return;
    }
    const QByteArray chatId = net.moderationGroupChatId(group);
    if (chatId.isEmpty()) {
        return;
    }
    if (static_cast<quint8>(packet.at(GM::magicSize + 1)) == GM::pktEntries) {
        takeEntries(group, chatId, sender, senderRole, packet);
    } else {
        takeState(group, chatId, sender, senderRole, packet);
    }
}

void GroupModerationService::onPeerJoined(int group, const ToxPk& member)
{
    joined(group, member, true);
}

void GroupModerationService::onMadeMember(int group, const ToxPk& member)
{
    joined(group, member, false);
}

void GroupModerationService::onSelfJoined(int group)
{
    const QByteArray chatId = net.moderationGroupChatId(group);
    if (chatId.isEmpty()) {
        return;
    }
    const std::shared_ptr<Exchange> exchange = exchangeOf(chatId);
    exchange->askWait.stop();
    exchange->asks.joined();
}

void GroupModerationService::onRemoved(int group)
{
    const QByteArray chatId = net.moderationGroupChatId(group);
    if (chatId.isEmpty()) {
        return;
    }
    const GM::SelfOutcome out =
        GM::selfOutcome(true, true, GM::Role::None, net.moderationSelfRole(group), false);
    if (!out.leave) {
        return;
    }
    qDebug() << "Group" << group << "removed us:" << GM::lineName(out.line);
    emit leaving(chatId, out.line);
}

void GroupModerationService::onDeleted(const QByteArray& chatId)
{
    exchanges.remove(chatId);
    if (store.forgetGroupModeration(chatId)) {
        saved();
        emit changed(chatId);
    }
}

std::shared_ptr<GroupModerationService::Exchange>
GroupModerationService::exchangeOf(const QByteArray& chatId)
{
    std::shared_ptr<Exchange>& exchange = exchanges[chatId];
    if (!exchange) {
        exchange = std::make_shared<Exchange>();
        exchange->askWait.setSingleShot(true);
        connect(&exchange->askWait, &QTimer::timeout, this,
                [this, chatId] { askWaitEnded(chatId); });
    }
    return exchange;
}

GM::Role GroupModerationService::roleOf(int group, const QByteArray& chatId, const ToxPk& key) const
{
    if (key == net.moderationSelfKey(group)) {
        return net.moderationSelfRole(group);
    }
    if (net.moderationListed(group, key)) {
        const GM::Role role = net.moderationPeerRole(group, key);
        if (role != GM::Role::None) {
            return role;
        }
    }
    const QString memberKey = key.toString();
    const QString groupKey = QString::fromLatin1(chatId.toHex()).toUpper();
    for (const Air::KnownMember& known : store.knownMembers(groupKey)) {
        if (known.key == memberKey) {
            return roleOfKept(known.role);
        }
    }
    return GM::Role::Member;
}

void GroupModerationService::takeEntries(int group, const QByteArray& chatId, const ToxPk& sender,
                                         GM::Role senderRole, const QByteArray& packet)
{
    const GM::EntriesRead read = GM::readEntries(packet);
    if (read.dropped()) {
        qDebug() << "Group" << group
                 << "moderation entries dropped:" << GM::reasonName(read.reason);
        return;
    }
    GM::Store working = store.groupModerationHeld(chatId);
    const QString senderKey = sender.toString();
    const QString selfKey = net.moderationSelfKey(group).toString();
    const quint64 now = nowSeconds();
    // The role of an entry's key, once a packet (rules 1 and 14).
    QHash<QString, GM::Role> roles;
    QVector<GM::Entry> taken;
    for (int i = 0; i < read.entries.size(); ++i) {
        const GM::EntryRead& one = read.entries.at(i);
        GM::Role target = GM::Role::None;
        if (one.ok()) {
            const QString keyHex = one.entry.keyHex();
            const auto known = roles.constFind(keyHex);
            if (known != roles.constEnd()) {
                target = known.value();
            } else {
                target = roleOf(group, chatId, ToxPk(one.entry.key()));
                roles.insert(keyHex, target);
            }
        }
        const GM::Taken took =
            GM::take(senderRole, senderKey, target, packet,
                     GM::entriesHeadSize + GM::entrySize * i, now, &working);
        if (took.taken()) {
            taken.append(took.entry);
        }
    }
    if (!taken.isEmpty()) {
        hold(chatId, working);
        qDebug() << "Group" << group << "moderation:" << taken.size() << "of" << read.entries.size()
                 << "entries taken," << working.count() << "held";
        bool bannedUs = false;
        for (const GM::Entry& entry : taken) {
            if (takesRows(entry)) {
                emit rowsTaken(chatId, entry, read.change);
            } else if (entry.kind() == GM::kindBan && !selfKey.isEmpty()
                       && entry.keyHex() == selfKey) {
                bannedUs = true;
            }
        }
        emit changed(chatId);
        if (bannedUs) {
            const GM::SelfOutcome out =
                GM::selfOutcome(true, false, senderRole, net.moderationSelfRole(group), false);
            if (out.leave) {
                qDebug() << "Group" << group << "banned us:" << GM::lineName(out.line);
                emit leaving(chatId, out.line);
                return;
            }
        }
    }
    // Rule 25: the last packet of the answer that our ask waits for.
    if (read.last) {
        answerEnded(group, chatId, senderKey);
    }
}

void GroupModerationService::takeState(int group, const QByteArray& chatId, const ToxPk& sender,
                                       GM::Role senderRole, const QByteArray& packet)
{
    const GM::StateRead read = GM::readState(packet);
    if (read.dropped()) {
        qDebug() << "Group" << group << "moderation state dropped:" << GM::reasonName(read.reason);
        return;
    }
    const QString senderKey = sender.toString();
    if (read.kind == GM::stateKindState) {
        // Rule 21: the state is a manager's; any other is dropped. Rule 25: it is compared with
        // what is held when its turn comes.
        if (!GM::isManager(senderRole)) {
            return;
        }
        exchangeOf(chatId)->asks.stateCame(senderKey, senderRole, stateOf(read.count, read.digest));
        askNext(group, chatId);
        return;
    }
    // Rule 27: an ask, answered by a manager within its pace, unless it holds what we hold.
    const GM::Store held = store.groupModerationHeld(chatId);
    const bool same = read.count == held.count() && read.digest == held.digest();
    const GM::Role ourRole = net.moderationSelfRole(group);
    const std::shared_ptr<Exchange> exchange = exchangeOf(chatId);
    if (!exchange->pace) {
        exchange->pace.reset(new GM::AnswerPace(Air::Community::isCommunity(chatId)
                                                && ourRole == GM::Role::Founder));
    }
    if (!exchange->pace->answer(ourRole, senderKey, nowMs(), same)) {
        return;
    }
    const QVector<QByteArray> answer = GM::answerPackets(held.entries());
    int sent = 0;
    for (const QByteArray& one : answer) {
        if (net.sendModerationPacket(group, sender, one)) {
            ++sent;
        }
    }
    qDebug() << "Group" << group << "moderation answer:" << held.count() << "entries," << sent
             << "of" << answer.size() << "packets sent";
}

void GroupModerationService::askNext(int group, const QByteArray& chatId)
{
    const std::shared_ptr<Exchange> exchange = exchanges.value(chatId);
    if (!exchange || net.moderationGroupChatId(group) != chatId) {
        return;
    }
    // Rule 26: what an observer sends, toxcore drops: it never asks.
    if (net.moderationSelfRole(group) == GM::Role::Observer) {
        return;
    }
    const GM::Store held = store.groupModerationHeld(chatId);
    const QString asked = exchange->asks.next(stateOf(held.count(), held.digest()));
    if (asked.isEmpty()) {
        return;
    }
    const ToxPk peer(QByteArray::fromHex(asked.toLatin1()));
    const bool sent =
        net.moderationListed(group, peer)
        && net.sendModerationPacket(group, peer, GM::statePacket(GM::stateKindAsk, held.count(),
                                                                 held.digest()));
    qDebug() << "Group" << group << "moderation ask" << (sent ? "sent" : "not sent");
    if (!sent) {
        // Gone, or not sent: nothing will answer it, and the next one is asked now.
        exchange->asks.ended(asked);
        askNext(group, chatId);
        return;
    }
    exchange->askWait.start(scaled(GM::askWaitSeconds * 1000));
}

void GroupModerationService::askWaitEnded(const QByteArray& chatId)
{
    const std::shared_ptr<Exchange> exchange = exchanges.value(chatId);
    if (!exchange) {
        return;
    }
    exchange->asks.ended(exchange->asks.waiting());
    const int group = net.moderationGroupNumber(chatId);
    if (group >= 0) {
        askNext(group, chatId);
    }
}

void GroupModerationService::answerEnded(int group, const QByteArray& chatId,
                                         const QString& senderKey)
{
    const std::shared_ptr<Exchange> exchange = exchanges.value(chatId);
    if (!exchange || exchange->asks.waiting().isEmpty() || exchange->asks.waiting() != senderKey) {
        return;
    }
    exchange->askWait.stop();
    exchange->asks.ended(senderKey);
    askNext(group, chatId);
}

void GroupModerationService::joined(int group, const ToxPk& member, bool join)
{
    const QByteArray chatId = net.moderationGroupChatId(group);
    if (chatId.isEmpty() || member.isEmpty()) {
        return;
    }
    // With no entry held there is no ban to keep and no state to send (rules 24 and 28).
    const GM::Store held = store.groupModerationHeld(chatId);
    if (held.count() == 0) {
        return;
    }
    // Our role and theirs as toxcore gives them at the join; one made a member is a member by the
    // change itself.
    const GM::Role ourRole = net.moderationSelfRole(group);
    const GM::Role peerRole = join ? net.moderationPeerRole(group, member) : GM::Role::Member;
    if (join) {
        const GM::BanJoin ban = GM::banJoin(ourRole, held.banned(member.toString()), peerRole);
        if (ban.acts) {
            // At once, and again right before the removal: the first can come before its toxcore
            // knows our role.
            sendBan(group, chatId, member);
            const qint64 delayMs = ban.removeDelayMs(draw(ban.jitterSeconds * 1000));
            QTimer::singleShot(scaled(delayMs), this,
                               [this, chatId, member] { removeBanned(chatId, member); });
        }
    }
    if (GM::sendsState(ourRole, held.count(), peerRole)) {
        const qint64 delayMs = GM::stateDelayMs(draw(GM::joinJitterSeconds * 1000));
        QTimer::singleShot(scaled(delayMs), this,
                           [this, chatId, member] { sendState(chatId, member); });
    }
}

void GroupModerationService::sendBan(int group, const QByteArray& chatId, const ToxPk& member)
{
    const GM::Entry ban = store.groupModerationHeld(chatId).registerFor(member.toString());
    if (ban.kind() != GM::kindBan || !net.moderationListed(group, member)) {
        return;
    }
    const bool sent =
        net.sendModerationPacket(group, member, GM::entriesPacket(0, QVector<GM::Entry>{ban}));
    qDebug() << "Group" << group << "ban sent to a banned member who joined:" << sent;
}

void GroupModerationService::removeBanned(const QByteArray& chatId, const ToxPk& member)
{
    const int group = net.moderationGroupNumber(chatId);
    if (group < 0 || !net.moderationListed(group, member)) {
        return;
    }
    // Still a manager, still banned here, still a member or an observer.
    const GM::Store held = store.groupModerationHeld(chatId);
    if (!GM::banJoin(net.moderationSelfRole(group), held.banned(member.toString()),
                     net.moderationPeerRole(group, member))
             .acts) {
        return;
    }
    sendBan(group, chatId, member);
    const bool removed = net.removeModeratedMember(group, member);
    qDebug() << "Group" << group << "banned member who joined"
             << (removed ? "removed" : "not removed");
}

void GroupModerationService::sendState(const QByteArray& chatId, const ToxPk& member)
{
    const int group = net.moderationGroupNumber(chatId);
    if (group < 0 || !net.moderationListed(group, member)) {
        return;
    }
    const GM::Store held = store.groupModerationHeld(chatId);
    if (!GM::sendsState(net.moderationSelfRole(group), held.count(),
                        net.moderationPeerRole(group, member))) {
        return;
    }
    const bool sent = net.sendModerationPacket(
        group, member, GM::statePacket(GM::stateKindState, held.count(), held.digest()));
    qDebug() << "Group" << group << "moderation state:" << held.count() << "entries, sent:" << sent;
}

void GroupModerationService::hold(const QByteArray& chatId, const GM::Store& held)
{
    if (store.holdGroupModeration(chatId, held)) {
        saved();
    }
}

void GroupModerationService::saved()
{
    if (storeChanged) {
        storeChanged();
    }
}

quint64 GroupModerationService::nowSeconds() const
{
    const qint64 now = wallClock ? wallClock() : QDateTime::currentSecsSinceEpoch();
    return now > 0 ? static_cast<quint64>(now) : 0;
}

qint64 GroupModerationService::nowMs() const
{
    return monotonicClock ? monotonicClock() : monotonic.elapsed();
}

int GroupModerationService::scaled(qint64 contractMs) const
{
    const qint64 ms = std::max<qint64>(0, contractMs) * std::max(0, timing.secondMs) / 1000;
    return static_cast<int>(std::min<qint64>(ms, 24LL * 60 * 60 * 1000));
}

qint64 GroupModerationService::draw(qint64 bound) const
{
    if (bound <= 0) {
        return 0;
    }
    if (drawn) {
        return std::min(bound, std::max<qint64>(0, drawn(bound)));
    }
    const int highest = static_cast<int>(std::min<qint64>(bound, 1 << 30));
    return QRandomGenerator::global()->bounded(highest + 1);
}
