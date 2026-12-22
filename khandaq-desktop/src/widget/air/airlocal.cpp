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

#include "airlocal.h"

#include "src/core/toxpk.h"
#include "src/model/air/aircommunity.h"
#include "src/model/air/airgroupcontact.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/airsounds.h"
#include "src/persistence/settings.h"

#include <QDebug>
#include <QSet>

namespace {
constexpr int saveDelayMs = 2000;

/**
 * KHANDAQ (29.11.2026): an offer past its keep goes at the next keep (keepContactOffer prunes):
 * until then it neither goes nor waits.
 */
bool waitsStill(const Air::LocalStore::ContactOffer& offer)
{
    return offer.waiting
           && offer.date >= QDateTime::currentMSecsSinceEpoch() - Air::contactOfferKeepMs;
}
} // namespace

AirLocal::AirLocal(Settings& settings_, QObject* parent)
    : QObject(parent)
    , settings{settings_}
{
    store.load(settings.getAirLocalStore(), QDateTime::currentDateTime());
    // KHANDAQ (0.2.60): once per profile, Khandaq Community is heard again where an earlier auto-join
    // muted it; the mark is kept at once, so it is done once.
    const bool soundMarkNew = !store.communitySoundRestored();
    if (Air::Community::restoreSound(store)) {
        qInfo() << "Community: its sound is on again; the join of an earlier version had muted it";
    }
    if (soundMarkNew) {
        save();
    }

    saveLater.setSingleShot(true);
    saveLater.setInterval(saveDelayMs);
    connect(&saveLater, &QTimer::timeout, this, &AirLocal::save);
}

AirLocal::~AirLocal()
{
    // The settings are written on quit; whatever waited for the timer goes with them.
    if (saveLater.isActive()) {
        saveLater.stop();
        settings.setAirLocalStore(store.save());
    }
}

void AirLocal::forget(const ToxPk& publicKey)
{
    const QString key = publicKey.toString();
    const int waiting = store.requests().size() + store.invites().size();
    const bool forgotten = store.forget(key);
    // KHANDAQ (01.12.2026): the members they were met as in groups stay (LocalStore::forget), and a
    // group screen showing one of them as this contact hears of it all the same.
    if (!forgotten && store.membersOfContact(key).isEmpty()) {
        return;
    }
    if (store.requests().size() + store.invites().size() != waiting) {
        // The invitations of a removed contact go at once: Join would go through them.
        saveRequests();
    }
    noteChange(publicKey);
}

bool AirLocal::isMuted(const ToxPk& publicKey) const
{
    return Air::Sounds::mutedAt(mutedUntil(publicKey), QDateTime::currentSecsSinceEpoch());
}

void AirLocal::setMuted(const ToxPk& publicKey, bool muted)
{
    if (store.setMuted(muted, publicKey.toString())) {
        noteChange(publicKey);
    }
}

qint64 AirLocal::mutedUntil(const ToxPk& publicKey) const
{
    return store.mutedUntil(publicKey.toString());
}

void AirLocal::setMutedUntil(const ToxPk& publicKey, qint64 until)
{
    if (store.setMutedUntil(until, publicKey.toString())) {
        noteChange(publicKey);
    }
}

QString AirLocal::chatSound(const ToxPk& publicKey) const
{
    return store.chatSound(publicKey.toString());
}

void AirLocal::setChatSound(const ToxPk& publicKey, const QString& sound)
{
    if (store.setChatSound(sound, publicKey.toString())) {
        noteChange(publicKey);
    }
}

int AirLocal::unreadCount(const QString& key) const
{
    return store.unreadCount(key);
}

QDateTime AirLocal::unreadSince(const QString& key) const
{
    return store.unreadSince(key);
}

void AirLocal::setUnread(const QString& key, int count, const QDateTime& firstAt)
{
    // Written with the other marks, a moment after the last change; nobody else reads it.
    if (store.setUnread(key, count, firstAt)) {
        saveLater.start();
    }
}

bool AirLocal::dropUnreadAt(const QString& key, qint64 messageMs, qint64 slackMs)
{
    if (!store.dropUnreadAt(key, messageMs, slackMs)) {
        return false;
    }
    saveLater.start();
    return true;
}

QDateTime AirLocal::verifiedAt(const ToxPk& publicKey) const
{
    return store.verifiedAt(publicKey.toString());
}

void AirLocal::setVerified(const ToxPk& publicKey, bool verified)
{
    const QDateTime at = verified ? QDateTime::currentDateTime() : QDateTime();
    if (store.setVerified(at, publicKey.toString())) {
        noteChange(publicKey);
    }
}

QString AirLocal::contactAddress(const ToxPk& publicKey) const
{
    return store.contactAddress(publicKey.toString());
}

void AirLocal::keepContactAddress(const QString& address)
{
    if (store.keepContactAddress(address)) {
        noteChange(ToxPk(address.left(Air::toxKeyHexLength)));
        emit memberContactsChanged();
    }
}

QStringList AirLocal::blockedKeys() const
{
    return store.blockedKeys();
}

bool AirLocal::isBlocked(const ToxPk& publicKey) const
{
    return store.isBlocked(publicKey.toString());
}

void AirLocal::block(const ToxPk& publicKey)
{
    const bool waited = store.hasRequest(publicKey.toString());
    if (store.block(publicKey.toString())) {
        saveLater.stop();
        save();
        emit blockListChanged();
        if (waited) {
            emit requestsChanged();
        }
    }
}

void AirLocal::unblock(const QString& publicKey)
{
    if (store.unblock(publicKey)) {
        saveLater.stop();
        save();
        emit blockListChanged();
    }
}

QVector<Air::LocalStore::WaitingRequest> AirLocal::requests() const
{
    return store.requests();
}

bool AirLocal::hasRequest(const ToxPk& publicKey) const
{
    return store.hasRequest(publicKey.toString());
}

bool AirLocal::addRequest(const ToxPk& publicKey, const QString& message)
{
    if (!store.addRequest(publicKey.toString(), message, QDateTime::currentDateTime())) {
        return false;
    }
    saveRequests();
    return true;
}

bool AirLocal::addGroupRequest(const Air::LocalStore::WaitingRequest& offer)
{
    if (!store.addGroupRequest(offer, QDateTime::currentDateTime())) {
        return false;
    }
    saveRequests();
    return true;
}

Air::LocalStore::WaitingRequest AirLocal::request(const ToxPk& publicKey) const
{
    return store.request(publicKey.toString());
}

void AirLocal::removeRequest(const ToxPk& publicKey)
{
    if (store.removeRequest(publicKey.toString())) {
        saveRequests();
    }
}

void AirLocal::declineRequest(const ToxPk& publicKey)
{
    if (store.declineRequest(publicKey.toString())) {
        saveRequests();
    }
}

void AirLocal::acceptRequest(const ToxPk& publicKey)
{
    if (store.acceptRequest(publicKey.toString())) {
        saveRequests();
    }
}

QDateTime AirLocal::askedAt(const ToxPk& publicKey) const
{
    return store.askedAt(publicKey.toString());
}

QVector<Air::LocalStore::WaitingInvite> AirLocal::invites() const
{
    return store.invites();
}

Air::LocalStore::WaitingInvite AirLocal::invite(const QString& id) const
{
    return store.invite(id);
}

QString AirLocal::addInvite(const ToxPk& inviter, const QString& groupName, const QByteArray& data)
{
    const QString id =
        store.addInvite(inviter.toString(), groupName, data, QDateTime::currentDateTime());
    if (!id.isEmpty()) {
        saveRequests();
    }
    return id;
}

void AirLocal::removeInvite(const QString& id)
{
    if (store.removeInvite(id)) {
        saveRequests();
    }
}

QVector<Air::LocalStore::PrivateLine> AirLocal::privateLines(const QString& groupKey,
                                                             const QString& peerKey) const
{
    return store.privateLines(groupKey, peerKey);
}

QVector<Air::LocalStore::PrivateLine> AirLocal::privateLinesSince(qint64 sinceMs) const
{
    return store.privateLinesSince(sinceMs);
}

void AirLocal::addPrivateLine(const QString& groupKey, const QString& peerKey, bool ours,
                              const QString& text, bool waiting)
{
    Air::LocalStore::PrivateLine line;
    line.groupKey = groupKey;
    line.peerKey = peerKey;
    line.ours = ours;
    line.text = text;
    line.date = QDateTime::currentMSecsSinceEpoch();
    line.waiting = waiting;
    if (!store.addPrivateLine(line)) {
        return;
    }
    // Toxcore keeps no copy: the message is written at once, like a request.
    saveLater.stop();
    save();
    emit privateLinesChanged(Air::LocalStore::normalizedKey(groupKey),
                             Air::LocalStore::normalizedKey(peerKey));
}

QVector<Air::LocalStore::PrivateLine> AirLocal::waitingPrivateLines(const QString& groupKey) const
{
    return store.waitingPrivateLines(groupKey);
}

void AirLocal::privateLineWent(const Air::LocalStore::PrivateLine& line)
{
    if (!store.privateLineWent(line)) {
        return;
    }
    saveLater.stop();
    save();
    emit privateLinesChanged(Air::LocalStore::normalizedKey(line.groupKey),
                             Air::LocalStore::normalizedKey(line.peerKey));
}

void AirLocal::removePrivateLine(const QString& groupKey, const QString& peerKey, bool ours, const QString& text,
                                 qint64 nearMs)
{
    if (!store.removePrivateLine(groupKey, peerKey, ours, text, nearMs)) {
        return;
    }
    saveLater.stop();
    save();
    emit privateLinesChanged(Air::LocalStore::normalizedKey(groupKey), Air::LocalStore::normalizedKey(peerKey));
}

void AirLocal::forgetGroup(const QString& groupKey, bool keepMembers)
{
    if (store.forgetGroup(groupKey, keepMembers)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::keepLeftGroup(const QString& groupKey, const QString& name, bool sharesKey)
{
    if (store.keepLeftGroup(groupKey, name, sharesKey)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::forgetLeftGroup(const QString& groupKey)
{
    if (store.forgetLeftGroup(groupKey)) {
        saveLater.stop();
        save();
    }
}

QVector<Air::LocalStore::LeftGroup> AirLocal::leftGroups() const
{
    return store.leftGroupList();
}

QVector<Air::KnownMember> AirLocal::knownMembers(const QString& groupKey) const
{
    return store.knownMembers(groupKey);
}

QString AirLocal::knownMemberName(const QString& groupKey, const QString& memberKey) const
{
    return store.knownMemberName(groupKey, memberKey);
}

void AirLocal::rememberMembers(const QString& groupKey, const QVector<Air::KnownMember>& listed,
                               const QString& selfKey)
{
    rememberMembers(groupKey, listed, QStringList{selfKey});
}

void AirLocal::rememberMembers(const QString& groupKey, const QVector<Air::KnownMember>& listed,
                               const QStringList& ownKeys)
{
    if (store.rememberMembers(groupKey, listed, ownKeys, QDateTime::currentMSecsSinceEpoch())) {
        saveLater.start();
    }
}

void AirLocal::forgetMember(const QString& groupKey, const QString& memberKey)
{
    if (store.forgetMember(groupKey, memberKey)) {
        saveLater.start();
    }
}

Air::LocalStore::ContactOffer AirLocal::contactOffer(const QByteArray& nonce) const
{
    return store.contactOffer(nonce);
}

void AirLocal::keepContactOffer(const Air::LocalStore::ContactOffer& offer)
{
    const QDateTime now = QDateTime::currentDateTime();
    const bool pruned = store.pruneContactOffers(now);
    if (store.keepContactOffer(offer, now) || pruned) {
        saveLater.stop();
        save();
        emit memberContactsChanged();
    }
}

QVector<Air::LocalStore::ContactOffer> AirLocal::contactOffers() const
{
    return store.contactOffers();
}

QVector<Air::LocalStore::ContactOffer> AirLocal::waitingOffers() const
{
    QVector<Air::LocalStore::ContactOffer> waiting;
    for (const Air::LocalStore::ContactOffer& offer : store.contactOffers()) {
        if (waitsStill(offer)) {
            waiting.append(offer);
        }
    }
    return waiting;
}

Air::LocalStore::ContactOffer AirLocal::waitingOffer(const QString& groupKey,
                                                     const QString& memberKey) const
{
    const Air::LocalStore::ContactOffer offer = store.waitingOffer(groupKey, memberKey);
    return waitsStill(offer) ? offer : Air::LocalStore::ContactOffer();
}

Air::LocalStore::ContactOffer AirLocal::takeContactOffer(const QByteArray& nonce,
                                                         const QString& groupKey,
                                                         const QString& memberKey)
{
    const Air::LocalStore::ContactOffer taken = store.takeContactOffer(nonce, groupKey, memberKey);
    if (!taken.isNull()) {
        saveLater.stop();
        save();
        emit memberContactsChanged();
    }
    return taken;
}

Air::LocalStore::MemberContact AirLocal::memberContact(const QString& groupKey,
                                                       const QString& memberKey) const
{
    return store.memberContact(groupKey, memberKey);
}

Air::LocalStore::MemberContact AirLocal::memberOfContact(const ToxPk& contactKey) const
{
    return store.memberOfContact(contactKey.toString());
}

QVector<Air::LocalStore::MemberContact> AirLocal::membersOfContact(const ToxPk& contactKey) const
{
    return store.membersOfContact(contactKey.toString());
}

void AirLocal::keepMemberContact(const Air::LocalStore::MemberContact& member)
{
    if (store.keepMemberContact(member)) {
        saveLater.stop();
        save();
        emit memberContactsChanged();
    }
}

Air::LocalStore::MemberContact AirLocal::memberRecord(const QString& groupKey,
                                                      const QString& memberKey) const
{
    return store.memberRecord(groupKey, memberKey);
}

QVector<Air::LocalStore::MemberContact> AirLocal::claimsOfContact(const ToxPk& contactKey) const
{
    return store.claimsOfContact(contactKey.toString());
}

QVector<Air::LocalStore::MemberContact> AirLocal::linksOfGroup(const QString& groupKey) const
{
    return store.linksOfGroup(groupKey);
}

bool AirLocal::confirmClaim(const QString& groupKey, const QString& memberKey,
                            const ToxPk& contactKey, const QString& selfKey)
{
    if (!store.confirmClaim(groupKey, memberKey, contactKey.toString(), selfKey)) {
        return false;
    }
    saveLater.stop();
    save();
    emit memberContactsChanged();
    return true;
}

void AirLocal::dropClaim(const QString& groupKey, const QString& memberKey)
{
    if (store.dropClaim(groupKey, memberKey)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::setAcceptWaits(const QString& groupKey, const QString& memberKey, bool waits)
{
    if (store.setAcceptWaits(groupKey, memberKey, waits)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::setLinkSelfKey(const QString& groupKey, const QString& memberKey,
                              const QString& selfKey)
{
    if (store.setLinkSelfKey(groupKey, memberKey, selfKey)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::pruneClaims()
{
    if (store.pruneClaims(QDateTime::currentMSecsSinceEpoch())) {
        saveLater.stop();
        save();
    }
}

Air::LocalStore::MemberContact AirLocal::memberRecordOfContact(const ToxPk& contactKey) const
{
    return store.memberRecordOfContact(contactKey.toString());
}

void AirLocal::noteMemberDenial(const QString& groupKey, const QString& memberKey,
                                const ToxPk& contactKey)
{
    if (store.noteMemberDenial(groupKey, memberKey, contactKey.toString(),
                               QDateTime::currentMSecsSinceEpoch())) {
        saveLater.stop();
        save();
    }
}

qint64 AirLocal::memberDeniedMsAgo(const QString& groupKey, const QString& memberKey,
                                   const ToxPk& contactKey) const
{
    return store.memberDeniedMsAgo(groupKey, memberKey, contactKey.toString(),
                                   QDateTime::currentMSecsSinceEpoch());
}

QString AirLocal::contactGroupKey(const QString& groupKey, const QString& contactKey) const
{
    return store.contactGroupKey(groupKey, contactKey);
}

void AirLocal::keepContactGroupKey(const QString& groupKey, const QString& contactKey,
                                   const QString& memberKey)
{
    if (store.keepContactGroupKey(groupKey, contactKey, memberKey)) {
        saveLater.stop();
        save();
        emit memberContactsChanged();
    }
}

QVector<Air::LocalStore::OutgoingInvite> AirLocal::outgoingInvites() const
{
    return store.outgoingInvites();
}

void AirLocal::keepOutgoingInvite(const QString& friendKey, const QString& groupKey)
{
    const QDateTime now = QDateTime::currentDateTime();
    if (store.keepOutgoingInvite(friendKey, groupKey, now, now)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::dropOutgoingInvite(const QString& friendKey, const QString& groupKey)
{
    if (store.dropOutgoingInvite(friendKey, groupKey)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::pruneOutgoingInvites()
{
    if (store.pruneOutgoingInvites(QDateTime::currentDateTime())) {
        saveLater.stop();
        save();
    }
}

bool AirLocal::autoJoinCommunity(bool connected, bool alreadyInGroup,
                                 const std::function<bool()>& join)
{
    if (!Air::Community::autoJoin(store, connected, alreadyInGroup, join)) {
        return false;
    }
    // At once: a profile that closes now has joined, and must not join again at the next start.
    saveLater.stop();
    save();
    emit changed(ToxPk(Air::Community::chatId()));
    return true;
}

void AirLocal::noteGroupLeft(const QByteArray& groupChatId)
{
    if (Air::Community::noteGroupLeft(store, groupChatId)) {
        saveLater.stop();
        save();
    }
}

bool AirLocal::noteGroupHere(const QByteArray& groupChatId)
{
    if (!Air::Community::noteGroupHere(store, groupChatId)) {
        return false;
    }
    saveLater.stop();
    save();
    return true;
}

bool AirLocal::communityHintSeen() const
{
    return store.communityHintSeen();
}

void AirLocal::dismissCommunityHint()
{
    if (!store.setCommunityHintSeen()) {
        return;
    }
    // At once: the card must not come back after an end of the app right after Got it.
    saveLater.stop();
    save();
}

Air::EntryMarks AirLocal::entryMarks(const QString& key) const
{
    return store.entryMarks(key);
}

void AirLocal::setEntryMarks(const QString& key, const Air::EntryMarks& marks)
{
    if (store.setEntryMarks(key, marks)) {
        saveLater.start();
    }
}

QByteArray AirLocal::wireId(const QString& key) const
{
    return store.wireId(key);
}

void AirLocal::setWireId(const QString& key, const QByteArray& wireId)
{
    if (store.setWireId(key, wireId)) {
        saveLater.start();
    }
}

bool AirLocal::isRelayed(const QString& key) const
{
    return store.isRelayed(key);
}

void AirLocal::markRelayed(const QString& key)
{
    if (store.markRelayed(key)) {
        saveLater.start();
    }
}

Air::LocalStore& AirLocal::newMemberHistoryStore()
{
    return store;
}

void AirLocal::newMemberHistoryChanged()
{
    saveLater.start();
}

Air::LocalStore& AirLocal::groupHiddenListStore()
{
    return store;
}

void AirLocal::groupHiddenListChanged()
{
    saveLater.start();
}

Air::GroupHiddenList::State AirLocal::groupHiddenListHeld(const QByteArray& chatId) const
{
    return store.groupHiddenListHeld(chatId);
}

int AirLocal::newMemberHistorySetting(const QByteArray& chatId) const
{
    const int own = store.newMemberHistoryOwn(chatId);
    return own != Air::NewMemberHistory::settingUnknown ? own : store.newMemberHistoryHeld(chatId);
}

bool AirLocal::isNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& fileId) const
{
    return store.isNewMemberHistoryPreview(chatId, fileId);
}

void AirLocal::unmarkNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& fileId)
{
    if (store.unmarkNewMemberHistoryPreview(chatId, fileId)) {
        saveLater.start();
    }
}

bool AirLocal::isCirclePlayed(const QByteArray& fileId) const
{
    return store.isCirclePlayed(fileId);
}

void AirLocal::markCirclePlayed(const QByteArray& fileId)
{
    if (store.markCirclePlayed(fileId)) {
        saveLater.start();
    }
}

bool AirLocal::isSendCancelled(const QString& key) const
{
    return store.isSendCancelled(key);
}

void AirLocal::markSendCancelled(const QString& key)
{
    if (store.markSendCancelled(key)) {
        saveLater.start();
    }
}

bool AirLocal::hasNoticeBegin(const QString& noticeKey) const
{
    return store.hasNoticeBegin(noticeKey);
}

void AirLocal::markNoticeBegin(const QString& noticeKey)
{
    if (store.markNoticeBegin(noticeKey)) {
        saveLater.start();
    }
}

bool AirLocal::hasNoticeSent(const QString& fileKey) const
{
    return store.hasNoticeSent(fileKey);
}

void AirLocal::markNoticeSent(const QString& fileKey)
{
    if (store.markNoticeSent(fileKey)) {
        saveLater.start();
    }
}

void AirLocal::clearSendCancelled(const QString& key)
{
    if (store.clearSendCancelled(key)) {
        saveLater.start();
    }
}

Air::PrivateEntry AirLocal::privateEntry(const QString& key) const
{
    return store.privateEntry(key);
}

QString AirLocal::fileReply(const QString& key) const
{
    return store.fileReply(key);
}

void AirLocal::setFileReply(const QString& key, const QString& head)
{
    if (store.setFileReply(key, head)) {
        saveLater.start();
    }
}

QStringList AirLocal::confirmers(const QString& key) const
{
    return store.confirmers(key);
}

void AirLocal::setConfirmers(const QString& key, const QStringList& members)
{
    if (store.setConfirmers(key, members)) {
        saveLater.start();
    }
}

void AirLocal::markPrivateEntry(const QString& key, const Air::PrivateEntry& entry)
{
    if (store.markPrivateEntry(key, entry)) {
        // Before the entry shows: a feed drawn from a store without the mark would show the words
        // as a message to the group.
        saveLater.stop();
        save();
    }
}

void AirLocal::forgetPrivateEntries(const QString& groupKey)
{
    if (store.forgetPrivateEntries(groupKey)) {
        saveLater.stop();
        save();
    }
}

void AirLocal::forgetGroupHistory(const QString& groupKey)
{
    const QString group = Air::LocalStore::normalizedKey(groupKey);
    QSet<QString> peers;
    for (const Air::LocalStore::PrivateLine& line : store.privateLinesSince(0)) {
        if (line.groupKey == group) {
            peers.insert(line.peerKey);
        }
    }
    if (!store.forgetGroupHistory(group)) {
        return;
    }
    saveLater.stop();
    save();
    for (const QString& peerKey : peers) {
        emit privateLinesChanged(group, peerKey);
    }
}

void AirLocal::forgetEntries()
{
    if (store.forgetEntries()) {
        saveLater.stop();
        save();
    }
}

qint64 AirLocal::seenUpTo(const ToxPk& publicKey) const
{
    return store.seenUpTo(publicKey.toString());
}

void AirLocal::raiseSeenUpTo(const ToxPk& publicKey, qint64 timeMs, qint64 atMs)
{
    if (store.raiseSeenUpTo(publicKey.toString(), timeMs, atMs)) {
        saveLater.start();
        emit seenChanged(publicKey);
    }
}

qint64 AirLocal::readAt(const ToxPk& publicKey, qint64 timeMs) const
{
    return store.readAt(publicKey.toString(), timeMs);
}

qint64 AirLocal::deliveredAt(const ToxPk& publicKey, qint64 timeMs) const
{
    return store.deliveredAt(publicKey.toString(), timeMs);
}

void AirLocal::noteDelivered(const ToxPk& publicKey, qint64 timeMs, qint64 atMs)
{
    if (store.noteDelivered(publicKey.toString(), timeMs, atMs)) {
        saveLater.start();
    }
}

QVector<Air::PinnedMessage> AirLocal::pinnedMessages(const QString& chatId) const
{
    return store.pinnedMessages(chatId);
}

void AirLocal::setPinnedMessages(const QString& chatId, const QVector<Air::PinnedMessage>& pins)
{
    if (store.setPinnedMessages(chatId, pins)) {
        saveLater.start();
    }
}

Air::Resume::Place AirLocal::resumePlace(const QString& chatId) const
{
    return store.resumePlace(chatId);
}

void AirLocal::setResumePlace(const QString& chatId, const Air::Resume::Place& place)
{
    if (store.setResumePlace(chatId, place)) {
        saveLater.start();
    }
}

Air::SeenAnchor AirLocal::readAnchor(const ToxPk& publicKey) const
{
    return store.readAnchor(publicKey.toString());
}

bool AirLocal::isReadPending(const ToxPk& publicKey) const
{
    return store.isReadPending(publicKey.toString());
}

bool AirLocal::noteRead(const ToxPk& publicKey, const Air::SeenAnchor& anchor)
{
    if (!store.noteRead(publicKey.toString(), anchor)) {
        return false;
    }
    saveLater.start();
    return true;
}

void AirLocal::noteReadSent(const ToxPk& publicKey, const Air::SeenAnchor& anchor)
{
    if (store.noteReadSent(publicKey.toString(), anchor)) {
        saveLater.start();
    }
}

QVector<Air::LocalStore::PendingEdit> AirLocal::pendingEdits(const ToxPk& publicKey) const
{
    return store.pendingEdits(publicKey.toString());
}

void AirLocal::keepPendingEdit(const ToxPk& publicKey, const QByteArray& packet)
{
    if (store.keepPendingEdit(publicKey.toString(), packet)) {
        saveLater.start();
    }
}

void AirLocal::dropPendingEdit(const ToxPk& publicKey, const QByteArray& wireId)
{
    if (store.dropPendingEdit(publicKey.toString(), wireId)) {
        saveLater.start();
    }
}

QVector<Air::LocalStore::PendingEdit> AirLocal::pendingGroupEdits(const QString& groupKey) const
{
    return store.pendingGroupEdits(groupKey);
}

void AirLocal::keepPendingGroupEdit(const QString& groupKey, const QByteArray& packet)
{
    if (store.keepPendingGroupEdit(groupKey, packet)) {
        saveLater.start();
    }
}

void AirLocal::dropPendingGroupEdit(const QString& groupKey, const QByteArray& wireId)
{
    if (store.dropPendingGroupEdit(groupKey, wireId)) {
        saveLater.start();
    }
}

void AirLocal::noteChange(const ToxPk& publicKey)
{
    saveLater.start();
    emit changed(publicKey);
}

void AirLocal::saveRequests()
{
    saveLater.stop();
    save();
    emit requestsChanged();
}

void AirLocal::save()
{
    settings.setAirLocalStore(store.save());
    settings.savePersonal();
}
