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

#pragma once

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airseenreceipts.h"

#include <QDateTime>
#include <QHash>
#include <QObject>
#include <QPointer>
#include <QSet>
#include <QTimer>

#include <functional>

class Friend;
class Settings;
class ToxPk;

/**
 * The running side of Air::LocalStore: it keeps "mute", "key verified" and the block list from the
 * dossier, and the friend requests and group invitations waiting for an answer (E12). KHANDAQ (task
 * 19A, 03.12.2026): it no longer marks the hours a friend is online, nor when they came online.
 * The store lives in the profile's settings and is written a moment after it changes; a block, a
 * request or an invitation is written at once, since toxcore hands a request over only once.
 * It also keeps, for the conversations, the edits and reactions shown on entries and the ids
 * groups gave their messages (stage 3, item 10).
 */
class AirLocal : public QObject, public Air::EntryMarksStore, public Air::ReadMarkStore
{
    Q_OBJECT
public:
    explicit AirLocal(Settings& settings, QObject* parent = nullptr);
    ~AirLocal() override;

    /** The friend was removed: nothing about them stays on this device. */
    void forget(const ToxPk& publicKey);

    /**
     * KHANDAQ (sounds v2, 30.11.2026): muted at this moment, for good or for a time that has not
     * run out (Air::Sounds::mutedAt with the clock of now).
     */
    bool isMuted(const ToxPk& publicKey) const;
    /** The dossier's switch: muted for good, or not at all. */
    void setMuted(const ToxPk& publicKey, bool muted);
    /** muted_until, in seconds since 1970 (Air::LocalStore::mutedUntil). */
    qint64 mutedUntil(const ToxPk& publicKey) const;
    void setMutedUntil(const ToxPk& publicKey, qint64 until);
    /** The chat's own sound (Air::LocalStore::chatSound). */
    QString chatSound(const ToxPk& publicKey) const;
    void setChatSound(const ToxPk& publicKey, const QString& sound);

    /**
     * KHANDAQ (parity 28.11.2026): what came unread in a conversation and when the first of it
     * came (Air::LocalStore::unreadCount), under the key of the contact or of the group, kept with
     * the mute so that the rows count it again after a restart (AirSource).
     */
    int unreadCount(const QString& key) const;
    QDateTime unreadSince(const QString& key) const;
    void setUnread(const QString& key, int count, const QDateTime& firstAt);
    /** KHANDAQ (task 31, the audit of MSG-34, 2i): Air::LocalStore::dropUnreadAt. */
    bool dropUnreadAt(const QString& key, qint64 messageMs, qint64 slackMs);

    /** Invalid when the key is not verified. */
    QDateTime verifiedAt(const ToxPk& publicKey) const;
    void setVerified(const ToxPk& publicKey, bool verified);

    /**
     * KHANDAQ (29.11.2026): the whole ID of a contact, 76 hexadecimal characters in upper case, or
     * empty while only their key is known (Air::LocalStore::contactAddress).
     */
    QString contactAddress(const ToxPk& publicKey) const;
    /**
     * Keeps the whole ID of a contact; changed tells the contact's conversation, and
     * memberContactsChanged the groups, where a member may be that contact.
     */
    void keepContactAddress(const QString& address);

    /** The keys blocked on this device, oldest first: 64 hexadecimal characters in upper case. */
    QStringList blockedKeys() const;
    bool isBlocked(const ToxPk& publicKey) const;
    /** Puts the key on the block list and writes the list at once, before anything else happens
     * to the contact. */
    void block(const ToxPk& publicKey);
    void unblock(const QString& publicKey);

    /** The friend requests waiting for Accept or Decline, oldest first, one per key. */
    QVector<Air::LocalStore::WaitingRequest> requests() const;
    bool hasRequest(const ToxPk& publicKey) const;
    /**
     * Keeps a request until it is answered; false when nothing new is kept: a blocked key, or the
     * same words again from a key that waits already.
     */
    bool addRequest(const ToxPk& publicKey, const QString& message);
    /**
     * Keeps the offer of a member of a group as a request (Air::LocalStore::addGroupRequest);
     * false when nothing new is kept.
     */
    bool addGroupRequest(const Air::LocalStore::WaitingRequest& offer);
    /** The request waiting from the key; one with an empty key when none waits. */
    Air::LocalStore::WaitingRequest request(const ToxPk& publicKey) const;
    void removeRequest(const ToxPk& publicKey);
    /**
     * KHANDAQ (01.12.2026): Decline (Air::LocalStore::declineRequest): an offer of a member of a
     * group stays declined, after a restart too. Written at once, like the requests.
     */
    void declineRequest(const ToxPk& publicKey);
    /**
     * They became a contact while their request waited: it is answered, and the contact keeps the
     * time it came. Written at once, like the requests.
     */
    void acceptRequest(const ToxPk& publicKey);
    /** When the request of a contact made by accepting it came; invalid for anyone else. */
    QDateTime askedAt(const ToxPk& publicKey) const;

    /** The group invitations waiting for Join or Decline, oldest first. */
    QVector<Air::LocalStore::WaitingInvite> invites() const;
    /** A null invitation when none has the id. */
    Air::LocalStore::WaitingInvite invite(const QString& id) const;
    /** Keeps an invitation until it is answered; its id, or empty when it is not kept. */
    QString addInvite(const ToxPk& inviter, const QString& groupName, const QByteArray& data);
    void removeInvite(const QString& id);

    /** The private messages with a member of a group, oldest first (E13). */
    QVector<Air::LocalStore::PrivateLine> privateLines(const QString& groupKey,
                                                       const QString& peerKey) const;
    /** KHANDAQ (29.11.2026): those of every group written or come at sinceMs or later. */
    QVector<Air::LocalStore::PrivateLine> privateLinesSince(qint64 sinceMs) const;
    /**
     * Keeps a private message, written by us or come from the member, and writes it at once.
     * KHANDAQ (UX-1, 03.12.2026, #110): waiting, one of ours that has not gone yet.
     */
    void addPrivateLine(const QString& groupKey, const QString& peerKey, bool ours,
                        const QString& text, bool waiting = false);
    /** KHANDAQ (UX-1, 03.12.2026, #110): ours in the group that wait to go, oldest first. */
    QVector<Air::LocalStore::PrivateLine> waitingPrivateLines(const QString& groupKey) const;
    /** KHANDAQ (UX-1, 03.12.2026, #110): one of those went; written at once. */
    void privateLineWent(const Air::LocalStore::PrivateLine& line);
    /** KHANDAQ (task 31): a private message gone at its end, from its conversation (LocalStore). */
    void removePrivateLine(const QString& groupKey, const QString& peerKey, bool ours, const QString& text,
                           qint64 nearMs);
    /**
     * The group was left: its mute, its private messages, the members known in it and our
     * invitations to it go. KHANDAQ (GRP-19): with keepMembers, left with its history, the members
     * known in it stay for its dossier (Air::LocalStore::forgetGroup).
     */
    void forgetGroup(const QString& groupKey, bool keepMembers = false);
    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): the groups left with their history,
     * which stay in the chat list across a start (Air::LocalStore::LeftGroup); written at once.
     */
    void keepLeftGroup(const QString& groupKey, const QString& name, bool sharesKey);
    void forgetLeftGroup(const QString& groupKey);
    QVector<Air::LocalStore::LeftGroup> leftGroups() const;

    /**
     * KHANDAQ (inbox #50, parity with iOS 29.11): the members this device knew in a group, as
     * Air::LocalStore keeps them, across a restart too.
     */
    QVector<Air::KnownMember> knownMembers(const QString& groupKey) const;
    /** Keeps the members toxcore lists in the group now (Air::LocalStore::rememberMembers). */
    void rememberMembers(const QString& groupKey, const QVector<Air::KnownMember>& listed,
                         const QString& selfKey);
    /**
     * KHANDAQ (inbox #74): the same with every key of ours in the group
     * (Air::LocalStore::rememberMembers).
     */
    void rememberMembers(const QString& groupKey, const QVector<Air::KnownMember>& listed,
                         const QStringList& ownKeys);
    /** The member left the group, said so or was removed: not one of its members any more. */
    void forgetMember(const QString& groupKey, const QString& memberKey);

    /**
     * KHANDAQ (26.11.2026): a member of a group to contacts (airgroupcontact.h). Our offers that
     * wait for an accept, written at once: a member's accept may come in a later launch.
     */
    Air::LocalStore::ContactOffer contactOffer(const QByteArray& nonce) const;
    void keepContactOffer(const Air::LocalStore::ContactOffer& offer);
    /** KHANDAQ (29.11.2026): our offers, those that went and those that wait. */
    QVector<Air::LocalStore::ContactOffer> contactOffers() const;
    /**
     * The offers that wait for their members to be online in groups, younger than
     * Air::contactOfferKeepMs.
     */
    QVector<Air::LocalStore::ContactOffer> waitingOffers() const;
    /** The one of them for that member of that group; a null one when none waits. */
    Air::LocalStore::ContactOffer waitingOffer(const QString& groupKey,
                                               const QString& memberKey) const;
    /**
     * Takes the offer with this nonce in one step (Air::LocalStore::takeContactOffer) and writes
     * the rest at once; a null offer when none is taken. Both answers to an offer come to the
     * thread of the window, so the first one to arrive takes it and the second one finds nothing.
     */
    Air::LocalStore::ContactOffer takeContactOffer(const QByteArray& nonce,
                                                   const QString& groupKey = QString(),
                                                   const QString& memberKey = QString());
    /** Who a member of a group is among the contacts, both sides of the exchange; written at once. */
    Air::LocalStore::MemberContact memberContact(const QString& groupKey,
                                                 const QString& memberKey) const;
    Air::LocalStore::MemberContact memberOfContact(const ToxPk& contactKey) const;
    /** KHANDAQ (inbox #81): every member behind a contact, the newest first. */
    QVector<Air::LocalStore::MemberContact> membersOfContact(const ToxPk& contactKey) const;
    void keepMemberContact(const Air::LocalStore::MemberContact& member);
    /**
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): the claims of the exchange and their
     * proof (Air::LocalStore): what changes a link is written at once and told by
     * memberContactsChanged.
     */
    Air::LocalStore::MemberContact memberRecord(const QString& groupKey,
                                                const QString& memberKey) const;
    QVector<Air::LocalStore::MemberContact> claimsOfContact(const ToxPk& contactKey) const;
    QVector<Air::LocalStore::MemberContact> linksOfGroup(const QString& groupKey) const;
    bool confirmClaim(const QString& groupKey, const QString& memberKey, const ToxPk& contactKey,
                      const QString& selfKey);
    void dropClaim(const QString& groupKey, const QString& memberKey);
    void setAcceptWaits(const QString& groupKey, const QString& memberKey, bool waits);
    void setLinkSelfKey(const QString& groupKey, const QString& memberKey, const QString& selfKey);
    void pruneClaims();
    Air::LocalStore::MemberContact memberRecordOfContact(const ToxPk& contactKey) const;
    void noteMemberDenial(const QString& groupKey, const QString& memberKey,
                          const ToxPk& contactKey);
    qint64 memberDeniedMsAgo(const QString& groupKey, const QString& memberKey,
                             const ToxPk& contactKey) const;
    /**
     * KHANDAQ (29.11.2026, inbox #70): the key a contact told us they have in a group (packet 162),
     * written at once; a new one tells memberContactsChanged, so that an invite list open shows it.
     */
    QString contactGroupKey(const QString& groupKey, const QString& contactKey) const;
    void keepContactGroupKey(const QString& groupKey, const QString& contactKey,
                             const QString& memberKey);

    /**
     * KHANDAQ (0.2.60): our invitations to groups for contacts who were offline, written at once:
     * they wait on this device until the contact is online (Widget::sendOutgoingInvites).
     */
    QVector<Air::LocalStore::OutgoingInvite> outgoingInvites() const;
    void keepOutgoingInvite(const QString& friendKey, const QString& groupKey);
    void dropOutgoingInvite(const QString& friendKey, const QString& groupKey);
    /** Drops the invitations too old to go (LocalStore::outgoingInviteKeepMs). */
    void pruneOutgoingInvites();

    /**
     * KHANDAQ (0.2.57): joins Khandaq Community through join when Air::Community::shouldAutoJoin
     * says so (Air::Community::autoJoin), and then writes the store at once; since 0.2.60 the group
     * keeps its sound. True when it joined.
     */
    bool autoJoinCommunity(bool connected, bool alreadyInGroup, const std::function<bool()>& join);
    /** A group was left: when it is Khandaq Community it is never joined by itself again. */
    void noteGroupLeft(const QByteArray& groupChatId);
    /**
     * A group is here, however it came: when it is Khandaq Community it is never joined by itself
     * again (Air::Community::noteGroupHere). True, and the store written, when that changed it.
     */
    bool noteGroupHere(const QByteArray& groupChatId);
    /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 7): Got it was pressed on the card of the Community. */
    bool communityHintSeen() const;
    /** Got it: the card never shows again in this profile; the store is written at once. */
    void dismissCommunityHint();

    Air::EntryMarks entryMarks(const QString& key) const override;
    void setEntryMarks(const QString& key, const Air::EntryMarks& marks) override;
    QByteArray wireId(const QString& key) const override;
    void setWireId(const QString& key, const QByteArray& wireId) override;
    /**
     * KHANDAQ (0.2.57, review): a file of a group came relayed from its history, under its
     * fileEntryKey (0.2.63: or a text, under its textEntryKey): a Report on it names nobody, in a
     * later launch too (Air::LocalStore).
     */
    bool isRelayed(const QString& key) const override;
    void markRelayed(const QString& key) override;

    /**
     * KHANDAQ (inbox #137, 04.12.2026): the history for new members (NewMemberHistoryService)
     * keeps its part of the store itself; newMemberHistoryChanged writes it a moment later.
     */
    Air::LocalStore& newMemberHistoryStore();
    void newMemberHistoryChanged();
    /**
     * The setting this device holds for the group, the founder's own choice on it first
     * (Air::LocalStore::newMemberHistoryOwn, newMemberHistoryHeld).
     */
    int newMemberHistorySetting(const QByteArray& chatId) const;
    /** Whether a picture of the group is kept as a preview (rule 31). */
    bool isNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& fileId) const;
    /** The full picture of a preview came: it is a preview no longer. */
    void unmarkNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& fileId);

    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 27): a group's member list hidden
     * from its ordinary members. GroupHiddenListService keeps its part of the store itself, and
     * groupHiddenListChanged writes it a moment later; the screens read the state held for a group
     * (Air::LocalStore::groupHiddenListHeld).
     */
    Air::LocalStore& groupHiddenListStore();
    void groupHiddenListChanged();
    Air::GroupHiddenList::State groupHiddenListHeld(const QByteArray& chatId) const;

    /**
     * KHANDAQ (task 26): a circle of theirs played with sound to its end on this device
     * (Air::LocalStore::isCirclePlayed); its unread dot goes.
     */
    bool isCirclePlayed(const QByteArray& fileId) const;
    void markCirclePlayed(const QByteArray& fileId);
    /**
     * KHANDAQ (inbox #106): a file of ours the person cancelled while it went into a group, under
     * its fileEntryKey: nothing of it goes to a member who asks later (Air::LocalStore). Between
     * two people too: an ask for it again is not answered (docs/LARGE-FILES.md section 10), until
     * it is sent again (clearSendCancelled).
     */
    bool isSendCancelled(const QString& key) const;
    void markSendCancelled(const QString& key);
    void clearSendCancelled(const QString& key);
    /** KHANDAQ (task 14, desktop part 2): the v2 BEGINs that named a notice (Air::LocalStore). */
    bool hasNoticeBegin(const QString& noticeKey) const;
    void markNoticeBegin(const QString& noticeKey);
    /** KHANDAQ (task 14, desktop part 2): our group files whose notice went (Air::LocalStore). */
    bool hasNoticeSent(const QString& fileKey) const;
    void markNoticeSent(const QString& fileKey);
    /**
     * KHANDAQ (26.11.2026): a private message of a group that its feed shows, under its
     * textEntryKey; written at once, as the entry it marks is.
     */
    Air::PrivateEntry privateEntry(const QString& key) const override;
    void markPrivateEntry(const QString& key, const Air::PrivateEntry& entry) override;
    /**
     * KHANDAQ (29.11.2026, P0): the history of the group was removed: the marks of its private
     * entries go with it. A group left keeps them while its history stays (forgetGroup).
     */
    void forgetPrivateEntries(const QString& groupKey);
    /** KHANDAQ (parity GRP-06): the history of the group was cleared here, and the group stays. */
    void forgetGroupHistory(const QString& groupKey);
    /** KHANDAQ (28.11.2026): the reply a file was sent as, under its fileEntryKey. */
    QString fileReply(const QString& key) const override;
    void setFileReply(const QString& key, const QString& head) override;
    /** KHANDAQ (inbox #76, 29.11.2026): Air::LocalStore::knownMemberName. */
    QString knownMemberName(const QString& groupKey, const QString& memberKey) const override;
    /** KHANDAQ (30.11.2026): who confirmed a text of ours in a group, under its textEntryKey. */
    QStringList confirmers(const QString& key) const override;
    void setConfirmers(const QString& key, const QStringList& members) override;
    /** The history was erased: the marks and the ids of its entries go too. */
    void forgetEntries();

    /**
     * KHANDAQ (0.2.57): read receipts between two people, as Air::LocalStore keeps them: how far
     * the person has seen our messages, and the newest of theirs we have seen.
     */
    qint64 seenUpTo(const ToxPk& publicKey) const;
    /**
     * Moves seenUpTo forward and says so (seenChanged); a time not after it changes nothing.
     * KHANDAQ (wave 1, 30.11.2026): the receipt came at atMs, which readAt keeps.
     */
    void raiseSeenUpTo(const ToxPk& publicKey, qint64 timeMs, qint64 atMs = -1);
    /**
     * KHANDAQ (wave 1, 30.11.2026): the line under the menu of a message of ours (spec-wave1 B,
     * item 9): when the receipt that read it came, and when it was delivered
     * (Air::LocalStore::readAt, deliveredAt); -1 when not known.
     */
    qint64 readAt(const ToxPk& publicKey, qint64 timeMs) const;
    qint64 deliveredAt(const ToxPk& publicKey, qint64 timeMs) const;
    void noteDelivered(const ToxPk& publicKey, qint64 timeMs, qint64 atMs);
    /**
     * KHANDAQ (wave 1, 30.11.2026): the messages pinned in the chat of a row of the list, on this
     * device; a contact removed or a group left takes them along. KHANDAQ (inbox #110): several,
     * in the order they were made (Air::LocalStore::pinnedMessages, setPinnedMessages).
     */
    QVector<Air::PinnedMessage> pinnedMessages(const QString& chatId) const;
    void setPinnedMessages(const QString& chatId, const QVector<Air::PinnedMessage>& pins);
    /**
     * KHANDAQ (inbox #123): the reading place of the chat of a row of the list, on this device, the
     * end for none (Air::LocalStore::resumePlace, setResumePlace).
     */
    Air::Resume::Place resumePlace(const QString& chatId) const;
    void setResumePlace(const QString& chatId, const Air::Resume::Place& place);
    Air::SeenAnchor readAnchor(const ToxPk& publicKey) const override;
    bool isReadPending(const ToxPk& publicKey) const override;
    /** False when anchor is not newer than readAnchor (Air::LocalStore::noteRead). */
    bool noteRead(const ToxPk& publicKey, const Air::SeenAnchor& anchor) override;
    void noteReadSent(const ToxPk& publicKey, const Air::SeenAnchor& anchor) override;
    /**
     * KHANDAQ (28.11.2026): our edits that wait for this person to come online, as
     * Air::LocalStore keeps them: across a restart too.
     */
    QVector<Air::LocalStore::PendingEdit> pendingEdits(const ToxPk& publicKey) const;
    void keepPendingEdit(const ToxPk& publicKey, const QByteArray& packet);
    void dropPendingEdit(const ToxPk& publicKey, const QByteArray& wireId);
    /** KHANDAQ (28.11.2026, review): and those no member of a group got, by its key. */
    QVector<Air::LocalStore::PendingEdit> pendingGroupEdits(const QString& groupKey) const;
    void keepPendingGroupEdit(const QString& groupKey, const QByteArray& packet);
    void dropPendingGroupEdit(const QString& groupKey, const QByteArray& wireId);

signals:
    /** The mute, the verification or another mark of this person changed. */
    void changed(const ToxPk& publicKey);
    /** A key was blocked or unblocked. */
    void blockListChanged();
    /** A request or an invitation came, was answered or went with its contact. */
    void requestsChanged();
    /** A private message was kept in the conversation with that member of that group. */
    void privateLinesChanged(const QString& groupKey, const QString& peerKey);
    /**
     * A member of a group became a contact, or an offer to one was made, went or was answered, or
     * the whole ID of a contact changed, or a contact told us their key in a group.
     */
    void memberContactsChanged();
    /** KHANDAQ (0.2.57): the person has seen more of our messages: seenUpTo moved. */
    void seenChanged(const ToxPk& publicKey);

private:
    void noteChange(const ToxPk& publicKey);
    /** Writes the store at once and says that the requests changed. */
    void saveRequests();
    void save();

    Settings& settings;
    Air::LocalStore store;
    /** Changes are written together, a moment after the last one. */
    QTimer saveLater;
};
