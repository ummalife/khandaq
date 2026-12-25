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

#include "src/model/air/airchatpins.h"
#include "src/model/air/airgroup.h"
#include "src/model/air/airgrouphiddenlist.h"
#include "src/model/air/airgroupmoderation.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airresume.h"

#include <QByteArray>
#include <QDateTime>
#include <QHash>
#include <QMap>
#include <QSet>
#include <QString>
#include <QStringList>
#include <QVector>

namespace Air {

/**
 * What the conversation remembers that the Tox profile and its history do not: "mute" and "key
 * verified" from the dossier, the keys blocked on this device, the friend requests and group
 * invitations waiting for an answer (E12), the edits and reactions shown on entries of the
 * transcript and the ids groups gave their messages (stage 3, item 10), the files and the texts of
 * groups that came relayed and the members of groups as this device knew them. KHANDAQ (task 19A,
 * 03.12.2026): no hours a contact was seen online any more; the "hours" an earlier version kept are
 * not read, and go from the stored form at its next write.
 *
 * A port of AirLocalStore in khandaq-ios/Antidote/AirLocalStores.swift. Contacts are filed under a
 * hash of their key, so their marks never name anyone; the block list has to show its keys, and a
 * waiting request or invitation needs the key of who sent it, so these keep them whole. The stored
 * form goes into the profile's own settings, which are encrypted together with the profile when it
 * has a password, and never into the Tox profile itself, so an exported profile carries none of
 * it. Every change returns whether anything changed, so the owner knows when to save.
 */
class LocalStore
{
public:
    /**
     * A friend request waiting for Accept or Decline: toxcore hands it over once. A member of a
     * group may offer their ID over the group as well (airgroupcontact.h): that offer waits here
     * too, with the group it came from (fromGroup).
     */
    struct WaitingRequest
    {
        /** 64 hexadecimal characters in upper case. */
        QString publicKey;
        QString message;
        /** When it came, in milliseconds since 1970. */
        qint64 date = 0;
        /**
         * An offer of a member of a group: their whole Tox ID, 76 hexadecimal characters in upper
         * case, which Accept sends a request to. Empty for a Tox request.
         */
        QString address;
        /** The group the offer came in (its chat id, upper case) and its name then. */
        QString groupKey;
        QString groupName;
        /** The member's key in that group, upper case, and their name in it. */
        QString memberKey;
        QString memberName;
        /** The 8 bytes of the offer, which the accept and the request that answers it repeat. */
        QByteArray nonce;

        bool fromGroup() const;
        bool operator==(const WaitingRequest& other) const;
    };

    /**
     * An offer of ours to a member of a group to become contacts (airgroupcontact.h), waiting for
     * their accept: one per member of a group, kept for Air::contactOfferKeepMs.
     */
    struct ContactOffer
    {
        /** The group's chat id and the member's key in it, upper case. */
        QString groupKey;
        QString memberKey;
        /** Their name in the group, which the contact takes until their own name comes. */
        QString memberName;
        /** The 8 bytes of the offer. */
        QByteArray nonce;
        /** When it went, in milliseconds since 1970; while it waits, when it was made. */
        qint64 date = 0;
        /**
         * KHANDAQ (29.11.2026): the member was not online in the group, so the offer has not gone:
         * it goes the first time they are (DESIGN-contact-ids.md §3).
         */
        bool waiting = false;
        /**
         * KHANDAQ (GRP-21, docs/DESIGN-group-member-proof.md section 7): an offer from our new key
         * in the group to a member we were linked with: it says nothing when it goes or when its
         * accept comes.
         */
        bool silent = false;

        bool isNull() const;
        bool operator==(const ContactOffer& other) const;
    };
    /** The most offers kept; the oldest make room. */
    static constexpr int contactOfferLimit = 256;

    /**
     * A member of a group who became a contact through the exchange, on either side: the group
     * and the member's key in it, the contact's key and whole ID, and the member's name, which the
     * contact keeps until their own name comes. It stays when the contact is removed, as on iOS
     * and Android, without the whole ID: a reader shows it only while that key is a contact, so
     * the member is a member only until the same key is added again. Leaving the group takes it
     * along.
     *
     * KHANDAQ (SEC-08, docs/DESIGN-group-member-proof.md): it is a link only once the contact
     * confirmed, over their own friend connection, that the member's key is theirs (confirmed);
     * until then it is a claim, which no reader of a link sees (memberContact, memberOfContact,
     * membersOfContact, contactAddress) and which goes with its contact.
     */
    struct MemberContact
    {
        QString groupKey;
        QString memberKey;
        /** 64 hexadecimal characters in upper case. */
        QString contactKey;
        /** 76 hexadecimal characters in upper case; empty while only the key is known. */
        QString address;
        QString memberName;
        /** The contact confirmed the member: a link. */
        bool confirmed = false;
        /** The 8 bytes of the offer of the claim, which an accept that waits repeats. */
        QByteArray nonce;
        /** The accept of the member's offer waits for the proof, then for the member (section 4). */
        bool acceptWaits = false;
        /** The exchange made the contact: a request with our nonce, or Accept on a card. */
        bool madeByExchange = false;
        /** When the claim was made, in milliseconds since 1970; 0 for one kept before the proof. */
        qint64 since = 0;
        /** Our own key in the group when the proof came, upper case (GRP-21, section 7). */
        QString selfKey;

        bool isNull() const;
        bool operator==(const MemberContact& other) const;
    };
    /**
     * KHANDAQ (SEC-08, section 4): the contact said no about the member; no question about the
     * same member and contact for MemberProof::quietMs.
     */
    struct MemberDenial
    {
        QString groupKey;
        QString memberKey;
        QString contactKey;
        /** In milliseconds since 1970. */
        qint64 at = 0;
    };
    /** The most denials kept; the oldest make room. */
    static constexpr int memberDenialLimit = 256;
    /** The most members kept; the oldest make room. */
    static constexpr int memberContactLimit = 4096;

    /**
     * KHANDAQ (29.11.2026, inbox #70): the key a contact told us they have in one of our groups
     * (packet 162, DESIGN-group-invite-members.md §2). It says only whom the invite list takes for
     * a member (§3): any contact could name any key, so it makes no member that contact.
     */
    struct ContactGroupKey
    {
        /** 64 hexadecimal characters in upper case: the chat id, the contact, their key in it. */
        QString groupKey;
        QString contactKey;
        QString memberKey;

        bool operator==(const ContactGroupKey& other) const;
    };
    /** The most kept; the oldest make room. */
    static constexpr int contactGroupKeyLimit = 4096;

    /**
     * An invitation to a group waiting for Join or Decline. toxcore hands it over once, and Join
     * goes through the contact who sent it.
     */
    struct WaitingInvite
    {
        /** The same for the same invitation from the same person, across launches. */
        QString id;
        /** 64 hexadecimal characters in upper case. */
        QString inviterKey;
        QString groupName;
        /** toxcore's invitation, as it came. */
        QByteArray data;
        /** When it came, in milliseconds since 1970. */
        qint64 date = 0;

        bool isNull() const;
        bool operator==(const WaitingInvite& other) const;
    };

    /**
     * KHANDAQ (0.2.60): an invitation of ours to a group for a contact who was offline. toxcore
     * sends one only over the link with the contact, so it waits here and goes once both are
     * online. It goes away once sent, with the contact or the group, or outgoingInviteKeepMs after
     * it was asked for.
     */
    struct OutgoingInvite
    {
        /** 64 hexadecimal characters in upper case: the contact, and the chat id of the group. */
        QString friendKey;
        QString groupKey;
        /** When it was asked for, in milliseconds since 1970. */
        qint64 date = 0;

        bool operator==(const OutgoingInvite& other) const;
    };
    /** Thirty days: a contact away for longer is invited again by hand. */
    static constexpr qint64 outgoingInviteKeepMs = 30LL * 24 * 60 * 60 * 1000;
    /** The most invitations kept; the oldest make room. */
    static constexpr int outgoingInviteLimit = 256;

    /**
     * A private message with a member of a group (E13): toxcore keeps none, so this device does,
     * the last privateLimit of each conversation.
     */
    struct PrivateLine
    {
        /** The group's key (its chat id), 64 hexadecimal characters in upper case. */
        QString groupKey;
        /** The member's key in that group, 64 hexadecimal characters in upper case. */
        QString peerKey;
        bool ours = false;
        QString text;
        /** When it was written or came, in milliseconds since 1970. */
        qint64 date = 0;
        /**
         * KHANDAQ (UX-1, 03.12.2026, #110): ours, and not gone yet: it waits on this device, in
         * transit, for our own node and the member (GroupChatForm::sendWaitingPrivate).
         */
        bool waiting = false;

        bool operator==(const PrivateLine& other) const;
    };
    static constexpr int privateLimit = 200;

    /** 16 bytes of SHA-256 over the upper-cased key, in hexadecimal. */
    static QString hashedKey(const QString& publicKey);

    /** Replaces the stored marks with those in data (empty data: none). */
    void load(const QByteArray& data, const QDateTime& now);
    QByteArray save() const;

    /**
     * Muted for good: muted_until at Air::Sounds::mutedForever or over, as the switch Mute of
     * version 1 kept it (Air::Community::restoreSound). A mute for a time is mutedUntil's.
     */
    bool isMuted(const QString& publicKey) const;
    /** Muted for good, or not at all (muted_until 0). */
    bool setMuted(bool muted, const QString& publicKey);
    /**
     * KHANDAQ (sounds v2, 30.11.2026): the chat's muted_until (docs/SOUNDS.md, rule 11), in seconds
     * since 1970: 0 not muted, Air::Sounds::mutedForever and over for good. Kept with the contact
     * or the group as "mute" was, under mutedUntil; "muted" is still written, true for a mute for
     * good, for a downgrade. A stored contact of version 1 has only "muted": it reads as
     * mutedForever, once, since the field is there from the next save on.
     */
    qint64 mutedUntil(const QString& publicKey) const;
    bool setMutedUntil(qint64 until, const QString& publicKey);
    /**
     * KHANDAQ (sounds v2, 30.11.2026): the chat's own sound (docs/SOUNDS.md, rule 10), under
     * "sound": "" Default, a set id, Air::Sounds::noSound or Air::Sounds::vibrateOnly. On this
     * device only; forget takes it along.
     */
    QString chatSound(const QString& publicKey) const;
    bool setChatSound(const QString& sound, const QString& publicKey);

    /**
     * KHANDAQ (parity 28.11.2026): what came unread in the conversation with a contact, or in a
     * group under the key of the group, as its row counts it (AirSource::noteUnread), and when
     * the first of it came. Kept over a restart until the conversation is read; a count of none
     * forgets both. Invalid since: not known.
     */
    int unreadCount(const QString& publicKey) const;
    QDateTime unreadSince(const QString& publicKey) const;
    bool setUnread(const QString& publicKey, int count, const QDateTime& firstAt);
    /**
     * KHANDAQ (task 31, the audit of MSG-34, 2i): one message of the conversation, at messageMs,
     * went while the row did not count it in memory (its end passed while the app was closed,
     * and the start sweeps before the rows come): the count loses it when it came after the first
     * unread one, within slackMs (as AirSource::unreadAt), and the time of the first goes with
     * the last. True when it counted.
     */
    bool dropUnreadAt(const QString& publicKey, qint64 messageMs, qint64 slackMs);

    /** Invalid when the key is not verified. */
    QDateTime verifiedAt(const QString& publicKey) const;
    bool setVerified(const QDateTime& at, const QString& publicKey);

    /**
     * KHANDAQ (29.11.2026): the whole Tox ID of a contact, 76 hexadecimal characters in upper case
     * (DESIGN-contact-ids.md): the one kept last (keepContactAddress), else the one they offered
     * or accepted with in a group (MemberContact::address); empty while only their key is known.
     */
    QString contactAddress(const QString& publicKey) const;
    /**
     * Keeps the whole ID of a contact in place of an earlier one: under the hash of its key, as the
     * other marks of a contact, only its antispam and check, so the record names nobody. False for
     * anything but 76 hexadecimal characters whose check holds, and for the ID kept already.
     */
    bool keepContactAddress(const QString& address);

    /** Forgets the marks of a contact, when the contact itself is removed, and the invitations
     * that came from them: Join goes through the inviter. A block stays: it is about the key, not
     * the contact. The members a group stood for, and our offers in a group, go too. The members
     * a removed contact was met as stay without their whole ID (MemberContact): shown only while
     * the key is a contact. */
    bool forget(const QString& publicKey);

    /** A public key as the block list keeps it: without surrounding spaces, in upper case. */
    static QString normalizedKey(const QString& publicKey);
    /** 64 hexadecimal characters in upper case; a whole ID or a shorter string is not a key. */
    static bool isPublicKey(const QString& key);

    /** The blocked keys, 64 hexadecimal characters in upper case, oldest first. Tox has no block:
     * the list stays on this device and the other side is not told. */
    QStringList blockedKeys() const;
    bool isBlocked(const QString& publicKey) const;
    /** False when the text is not a public key or the key is already on the list. A request that
     * waits from the key goes with the block. */
    bool block(const QString& publicKey);
    bool unblock(const QString& publicKey);
    /** Which of the waiting requests to drop: the positions of every listed key, in order. */
    QVector<int> blockedPositions(const QStringList& publicKeys) const;

    /** The friend requests waiting for an answer, oldest first, one per key. */
    QVector<WaitingRequest> requests() const;
    bool hasRequest(const QString& publicKey) const;
    /**
     * KHANDAQ (QA 2026-11-14, F2): the key became a contact while its request waited, so the
     * request is answered: it stops waiting, and the contact keeps the time it came (askedAt).
     * False when no request from the key waits.
     */
    bool acceptRequest(const QString& publicKey);
    /**
     * When the request of a contact made by accepting it came: they were online then, and no
     * request of ours waits for them. Invalid for a contact made by our own request. Kept until the
     * contact is removed. Desktop only so far; the iOS store has no such mark.
     */
    QDateTime askedAt(const QString& publicKey) const;
    /**
     * Keeps a request until it is answered. False, and nothing kept, for a text that is not a
     * public key, a blocked key, or the same words from a key that waits already; other words from
     * that key take the place of the old ones, with the new time.
     */
    bool addRequest(const QString& publicKey, const QString& message, const QDateTime& at);
    /**
     * Keeps the offer of a member of a group as a request (WaitingRequest::fromGroup) until it is
     * answered: under the key of its address, in place of any request from that key. False, and
     * nothing kept, for an address that is not 76 hexadecimal characters, keys that are not keys,
     * a nonce not of 8 bytes, a blocked key, or the same offer again.
     */
    bool addGroupRequest(const WaitingRequest& offer, const QDateTime& at);
    /** The request waiting from the key; one with an empty key when none waits. */
    WaitingRequest request(const QString& publicKey) const;
    bool removeRequest(const QString& publicKey);
    /**
     * KHANDAQ (01.12.2026): Decline of the request from the key: it stops waiting, and the offer
     * of a member of a group stays answered, as one accepted does (acceptRequest): the same offer
     * again, by its nonce from that member in that group, waits for no answer again
     * (addGroupRequest), after a restart too. False when no request from the key waits.
     */
    bool declineRequest(const QString& publicKey);
    /** KHANDAQ (01.12.2026): the most offers of members kept as answered; the oldest go. */
    static constexpr int answeredOfferLimit = 256;

    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): whether the circle of fileId (its 32-byte
     * file id), one of theirs, was played with sound to its end on this device. Its unread dot goes
     * then; the mark is of this device only and nothing of it is sent.
     */
    bool isCirclePlayed(const QByteArray& fileId) const;
    /** Marks the circle played; false for an id not of 32 bytes, or one marked already. */
    bool markCirclePlayed(const QByteArray& fileId);
    /** The most circles kept as played; the oldest go. */
    static constexpr int playedCircleLimit = 2000;

    /** Our offers to members of groups that wait for their accept, oldest first. */
    QVector<ContactOffer> contactOffers() const;
    /** The offer with this nonce; a null one when none waits. */
    ContactOffer contactOffer(const QByteArray& nonce) const;
    /**
     * Keeps an offer, in place of an earlier one to the same member of the same group. False for
     * keys that are not keys, a nonce not of 8 bytes, or an offer older than the keep at now.
     */
    bool keepContactOffer(const ContactOffer& offer, const QDateTime& now);
    /**
     * Takes the offer with this nonce: returns it and drops it in one step, so that of the two
     * answers that may come to one offer (the accept over the group, the Tox request with its
     * marker) only the first one adds the contact, and the other finds nothing. With groupKey and
     * memberKey, only an offer that went to that member of that group is taken; any other stays.
     * A null offer when none is taken.
     */
    ContactOffer takeContactOffer(const QByteArray& nonce, const QString& groupKey = QString(),
                                  const QString& memberKey = QString());
    /** Drops the offers older than Air::contactOfferKeepMs at now. */
    bool pruneContactOffers(const QDateTime& now);
    /**
     * KHANDAQ (29.11.2026): the offer that waits for that member of that group to be online there
     * (ContactOffer::waiting); a null one when none waits.
     */
    ContactOffer waitingOffer(const QString& groupKey, const QString& memberKey) const;

    /** The contact a member of a group is (a link); a null one when they are none. */
    MemberContact memberContact(const QString& groupKey, const QString& memberKey) const;
    /** The member behind a contact (a link), the newest kept; a null one for a contact made otherwise. */
    MemberContact memberOfContact(const QString& contactKey) const;
    /**
     * KHANDAQ (inbox #81): every member behind a contact (links), one for each group they were met
     * in, the newest kept first; none for a contact made otherwise.
     */
    QVector<MemberContact> membersOfContact(const QString& contactKey) const;
    /**
     * Keeps who a member is, in place of what was kept of the member; an address that comes later
     * fills one kept without it, and a claim of the contact a member is linked to already leaves
     * the link as it is. False for keys that are not keys, an address that is not 76 hexadecimal
     * characters of the contact's key, or nothing new.
     */
    bool keepMemberContact(const MemberContact& member);
    /** KHANDAQ (SEC-08): the claim or the link of a member of a group; a null one for none. */
    MemberContact memberRecord(const QString& groupKey, const QString& memberKey) const;
    /** KHANDAQ (SEC-08): the claims of a contact that are no links yet, the oldest first. */
    QVector<MemberContact> claimsOfContact(const QString& contactKey) const;
    /** KHANDAQ (GRP-21): the links of a group, the oldest first. */
    QVector<MemberContact> linksOfGroup(const QString& groupKey) const;
    /**
     * KHANDAQ (SEC-08, section 4): the contact said yes, so the claim of that member of that
     * contact is a link, with our own key in the group now. False when there is no such claim.
     */
    bool confirmClaim(const QString& groupKey, const QString& memberKey, const QString& contactKey,
                      const QString& selfKey);
    /** KHANDAQ (SEC-08): drops the claim of that member, never a link. False for none. */
    bool dropClaim(const QString& groupKey, const QString& memberKey);
    /** KHANDAQ (SEC-08): whether the accept of that claim or link still waits to go. */
    bool setAcceptWaits(const QString& groupKey, const QString& memberKey, bool waits);
    /** KHANDAQ (GRP-21): our own key in the group kept with a link. */
    bool setLinkSelfKey(const QString& groupKey, const QString& memberKey, const QString& selfKey);
    /**
     * KHANDAQ (SEC-08, section 3): drops the claims made MemberProof::claimKeepMs or more before
     * nowMs (those kept before the proof wait for their answer), and stops the accepts that waited
     * as long.
     */
    bool pruneClaims(qint64 nowMs);
    /**
     * The member behind a contact the exchange made, from the newest claim or link of that
     * contact; a null one for none. A new contact goes by their name in the group until their own
     * name comes.
     */
    MemberContact memberRecordOfContact(const QString& contactKey) const;
    /** KHANDAQ (SEC-08, section 4): the contact said no about the member at nowMs. */
    bool noteMemberDenial(const QString& groupKey, const QString& memberKey,
                          const QString& contactKey, qint64 nowMs);
    /** How long before nowMs the contact said no about the member; -1 for never. */
    qint64 memberDeniedMsAgo(const QString& groupKey, const QString& memberKey,
                             const QString& contactKey, qint64 nowMs) const;

    /** KHANDAQ (29.11.2026, inbox #70): the key the contact told us they have in the group. */
    QString contactGroupKey(const QString& groupKey, const QString& contactKey) const;
    /**
     * Keeps the key a contact told us they have in a group, in place of an earlier one of that
     * group and contact; false for keys that are not keys, and for the key kept already. Forgetting
     * the group or the contact forgets it.
     */
    bool keepContactGroupKey(const QString& groupKey, const QString& contactKey,
                             const QString& memberKey);

    /** The group invitations waiting for an answer, oldest first. */
    QVector<WaitingInvite> invites() const;
    /** A null invitation when none has the id. */
    WaitingInvite invite(const QString& id) const;
    /**
     * Keeps an invitation until it is answered and returns its id; an empty id, and nothing kept,
     * when the inviter's key is not a key or the invitation is empty. A second invitation from the
     * same person to a group of the same name takes the place of the first.
     */
    QString addInvite(const QString& inviterKey, const QString& groupName, const QByteArray& data,
                      const QDateTime& at);
    bool removeInvite(const QString& id);

    /** Our invitations waiting for their contacts, oldest first. */
    QVector<OutgoingInvite> outgoingInvites() const;
    /**
     * Keeps an invitation of ours until it can go; false for keys that are not keys, an invitation
     * kept already (it keeps its date) or one older than outgoingInviteKeepMs at now.
     */
    bool keepOutgoingInvite(const QString& friendKey, const QString& groupKey, const QDateTime& at,
                            const QDateTime& now);
    bool dropOutgoingInvite(const QString& friendKey, const QString& groupKey);
    /** Drops the invitations asked for more than outgoingInviteKeepMs before now. */
    bool pruneOutgoingInvites(const QDateTime& now);

    /** The private messages with one member of a group, oldest first. */
    QVector<PrivateLine> privateLines(const QString& groupKey, const QString& peerKey) const;
    /**
     * KHANDAQ (29.11.2026, P0): the private messages of every group written or come at sinceMs
     * or later, oldest first.
     */
    QVector<PrivateLine> privateLinesSince(qint64 sinceMs) const;
    /** Keeps a private message; false for keys that are not keys or an empty text. */
    bool addPrivateLine(const PrivateLine& line);
    /**
     * KHANDAQ (UX-1, 03.12.2026, #110): our private messages in the group that wait to go
     * (PrivateLine::waiting), to every member, oldest first.
     */
    QVector<PrivateLine> waitingPrivateLines(const QString& groupKey) const;
    /**
     * KHANDAQ (UX-1, 03.12.2026, #110): the waiting line went and waits no more; false for none
     * such.
     */
    bool privateLineWent(const PrivateLine& line);
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7): a private message that went at its end goes
     * from its conversation too: the line of that member, ours or theirs, with that text, written
     * nearest to nearMs; with no text given, only one written within 5 s of it.
     */
    bool removePrivateLine(const QString& groupKey, const QString& peerKey, bool ours, const QString& text,
                           qint64 nearMs);
    /**
     * The group was left: its private messages go with it, and the members known in it. The marks
     * of its private entries stay (forgetPrivateEntries): its history may stay on this device, and
     * an entry of it without its mark is shown as a message of the group. KHANDAQ (GRP-19): with
     * keepMembers, left with its history (docs/GROUP-SETTINGS.md section 8, rule 2), whose dossier shows
     * the members this device saw last: those stay until it is deleted. So do its links
     * (GRP-21, docs/DESIGN-group-member-proof.md section 7): each keeps our key in the group at
     * its proof, and once we join again, our new key is offered to every member we were linked
     * with.
     */
    bool forgetGroup(const QString& groupKey, bool keepMembers = false);

    /**
     * KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group we left and kept the history
     * of, which stays in the chat list, read only, across a start: its chat id (64 hexadecimal
     * characters in upper case), the name it had, and whether it shared its key then, which its dossier
     * shows. Delete or a join again takes it (forgetLeftGroup). Kept in the order they were left.
     */
    struct LeftGroup
    {
        QString groupKey;
        QString name;
        bool sharesKey = false;

        bool operator==(const LeftGroup& other) const;
    };
    /** Keeps the group as one we left; a new name or key sharing replaces the kept one. */
    bool keepLeftGroup(const QString& groupKey, const QString& name, bool sharesKey);
    bool forgetLeftGroup(const QString& groupKey);
    bool isLeftGroup(const QString& groupKey) const;
    QVector<LeftGroup> leftGroupList() const;

    /**
     * KHANDAQ (inbox #50, parity with iOS 29.11): the members this device knew in a group
     * (Air::KnownMember), filed under the hash of the group, their keys whole: the roster shows
     * them by those. At most knownMemberLimit for one group and knownMemberTotalLimit in all, a
     * few hundred kilobytes. toxcore's limit of peers (MAX_GC_PEERS_DEFAULT, 100) is of the
     * members connected at once, not of all a group has had: a big group stays whole, as on iOS,
     * which keeps them all. A member listed again counts as seen anew a knownSeenStepMs later, so a
     * big group is not written every few seconds. KHANDAQ (inbox #105): that is what is written;
     * while the app runs, knownMembers has when they were in the group last.
     */
    static constexpr int knownMemberLimit = 1000;
    static constexpr int knownMemberTotalLimit = 4096;
    static constexpr qint64 knownSeenStepMs = 24LL * 60 * 60 * 1000;
    /** The members known in the group, in the order they came to this device. */
    QVector<KnownMember> knownMembers(const QString& groupKey) const;
    /**
     * KHANDAQ (inbox #76, 29.11.2026): the name of the member of memberKey known in the group, as
     * they gave it when it listed them last; empty for one not known there, or who gave none.
     */
    QString knownMemberName(const QString& groupKey, const QString& memberKey) const;
    /**
     * Keeps the members toxcore lists in the group now: one new to this device is added, seen at
     * nowMs; a name that is not empty, and the role, are taken as they are now. selfKey, your key
     * in the group, is never kept, and goes if it was. Keys that are not keys are skipped. Over
     * knownMemberLimit the members listed now stay, those kept before first, and the others go,
     * the ones seen longest ago first. True when anything to write changed. KHANDAQ (inbox #105):
     * those listed at the last call and no more were in the group until nowMs.
     */
    bool rememberMembers(const QString& groupKey, const QVector<KnownMember>& listed,
                         const QString& selfKey, qint64 nowMs);
    /**
     * KHANDAQ (inbox #74): the same with every key of ours in the group, the one it knows us by
     * now and those we had in it before: none of them is kept, and each goes if it was.
     */
    bool rememberMembers(const QString& groupKey, const QVector<KnownMember>& listed,
                         const QStringList& ownKeys, qint64 nowMs);
    /** The member left the group, said so or was removed: not one of its members any more. */
    bool forgetMember(const QString& groupKey, const QString& memberKey);

    /**
     * The marks of an entry of a conversation (stage 3, item 10): an edit by its author and the
     * reactions on it, under textEntryKey or fileEntryKey. The entryLimit entries changed last are
     * kept; a contact removed or a group left takes the marks of its conversation along (forget).
     */
    static constexpr int entryLimit = 500;
    EntryMarks entryMarks(const QString& entryKey) const;
    /** Keeps the marks of an entry as its newest change; empty marks forget the entry. */
    bool setEntryMarks(const QString& entryKey, const EntryMarks& marks);
    /**
     * The id a group gave one of its messages (groupWireId), which the edits, deletions and
     * reactions of its members point at; the history has no place for it. The ids of the
     * wireLimit group messages kept last are kept.
     */
    static constexpr int wireLimit = 1000;
    QByteArray wireId(const QString& entryKey) const;
    /** Keeps a 4-byte id under an entry key; an empty id forgets it. */
    bool setWireId(const QString& entryKey, const QByteArray& wireId);
    /**
     * KHANDAQ (0.2.57, review): the files of groups a member relayed from the history (0x03), by
     * fileEntryKey, and (0.2.63) the texts (0x02), by textEntryKey. Who sent one is only whom that
     * member names, so a Report on it names nobody, in a later launch too. The relayedLimit
     * marked last in each group are kept; a group left takes its own along (forget), an erased
     * history all of them (forgetEntries).
     */
    static constexpr int relayedLimit = 4096;
    bool isRelayed(const QString& entryKey) const;
    /** Keeps the mark of a relayed entry; false for a text that is no entry key, or a key kept. */
    bool markRelayed(const QString& entryKey);
    /**
     * KHANDAQ (inbox #106, PARITY MED-12): the files of ours the person cancelled while they went
     * into a group, by fileEntryKey: a member who asks for one later, in a later launch too, gets
     * nothing of it (Widget::onSentGroupFileWanted). The cancelledSendLimit marked last in each
     * group are kept, as long as its history: they go with it (forgetGroupHistory, forgetEntries),
     * not with the group left, since its members ask for what they miss once it is joined again.
     */
    static constexpr int cancelledSendLimit = 1024;
    bool isSendCancelled(const QString& entryKey) const;
    /** Keeps the mark of a send cancelled; false for a text that is no entry key, or a key kept. */
    bool markSendCancelled(const QString& entryKey);
    /** KHANDAQ (inbox #106, task 14): ours sent again after its cancel loses its mark. */
    bool clearSendCancelled(const QString& entryKey);
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): the v2 BEGINs that named a
     * notice for old members, by Air::LargeFiles::noticeKey, kept hashed, the newest
     * noticeBeginLimit: a notice that history sync brings after a restart is hidden too.
     */
    static constexpr int noticeBeginLimit = 512;
    bool hasNoticeBegin(const QString& noticeKey) const;
    /** False when it was kept already. */
    bool markNoticeBegin(const QString& noticeKey);
    /**
     * KHANDAQ (task 14, desktop part 2, section 3): the group files of ours (their msg ids, hex)
     * whose notice for old members went, kept hashed, the newest noticeSentLimit: Send again
     * after a restart sends no second notice (Android LargeFileOffer.noticeSent).
     */
    static constexpr int noticeSentLimit = 512;
    bool hasNoticeSent(const QString& fileKey) const;
    /** False when it was kept already. */
    bool markNoticeSent(const QString& fileKey);
    /**
     * The private messages of groups that their feeds show (Air::PrivateEntry), by textEntryKey.
     * KHANDAQ (29.11.2026, P0): a mark stays as long as the history may keep its entry, which
     * without it is shown as a message of the group, and whose Reply and Quote then went to every
     * member: none is dropped for a limit, nor when the group is left. They go with the history
     * of their group (forgetPrivateEntries) or with the whole history (forgetEntries).
     */
    PrivateEntry privateEntry(const QString& entryKey) const;
    /** False for a text that is no entry key, a member key that is not a key, or nothing new. */
    bool markPrivateEntry(const QString& entryKey, const PrivateEntry& entry);
    /** The history of the group was removed: the marks of its private entries go with it. */
    bool forgetPrivateEntries(const QString& groupKey);
    /**
     * KHANDAQ (parity GRP-06): the history of the group was cleared here, and the group stays: the
     * private messages with its members go, the marks, ids and replies of its entries, its pins and
     * the edits that wait. Its mute and its members stay known.
     */
    bool forgetGroupHistory(const QString& groupKey);
    /**
     * KHANDAQ (28.11.2026): the head of the reply a file was sent as (Air::FileReply), by
     * fileEntryKey. The fileReplyLimit kept last are kept; a contact removed or a group left takes
     * its own along (forget), an erased history all of them (forgetEntries).
     */
    static constexpr int fileReplyLimit = 4096;
    QString fileReply(const QString& entryKey) const;
    /**
     * Keeps the head of a reply under an entry key; an empty head forgets it. False for a text that
     * is no entry key, a head that is no head of a reply alone (isFileReplyHead), or nothing new.
     */
    bool setFileReply(const QString& entryKey, const QString& head);
    /**
     * KHANDAQ (30.11.2026): the members who confirmed a text of ours in a group (delivery
     * receipts, Air::countConfirmer), as hashedKey of their keys, by textEntryKey: what gives it
     * its two checks after a restart. The confirmedLimit texts confirmed last are kept; a group
     * left takes its own along (forget), an erased history all of them (forgetEntries).
     */
    static constexpr int confirmedLimit = 1000;
    QStringList confirmers(const QString& entryKey) const;
    /**
     * Keeps who confirmed a text under an entry key, each once and at most
     * groupConfirmersKept, skipping what is no hash of a key; none forgets it. False for a text
     * that is no entry key, or nothing new.
     */
    bool setConfirmers(const QString& entryKey, const QStringList& members);
    /** The history was erased: no entry is left for marks or ids to belong to. */
    bool forgetEntries();

    /**
     * KHANDAQ (0.2.57): read receipts between two people (protocol v1), kept per contact until the
     * contact is removed (forget).
     *
     * The time, by our clock, of the newest of our messages the contact has seen (their read
     * receipts), in milliseconds since 1970; -1 before the first receipt. Every message of ours
     * up to that time counts as seen.
     */
    qint64 seenUpTo(const QString& publicKey) const;
    /**
     * Moves seenUpTo to timeMs; false, and nothing changed, for a time not after it: never back.
     * KHANDAQ (wave 1, 30.11.2026): atMs is when the receipt came (-1 when not known): readAt says
     * it for every message of ours it covered first.
     */
    bool raiseSeenUpTo(const QString& publicKey, qint64 timeMs, qint64 atMs = -1);
    /** At most so many receipts keep their time for one contact; past them the oldest goes. */
    static constexpr int seenStepLimit = 64;
    /**
     * KHANDAQ (wave 1, 30.11.2026): when the person read our message sent at timeMs: the time the
     * first receipt that covered it came, in milliseconds since 1970. -1 when it is not read, or
     * was read before the time was kept: by an older version, or by a receipt past seenStepLimit.
     */
    qint64 readAt(const QString& publicKey, qint64 timeMs) const;
    /** At most so many messages keep the time they were delivered for one contact. */
    static constexpr int deliveredLimit = 64;
    /**
     * KHANDAQ (wave 1, 30.11.2026): our message sent at timeMs reached the contact at atMs (its
     * receipt came while the app ran); the first time stays. Past deliveredLimit the oldest
     * message goes, and a message read leaves (raiseSeenUpTo): it says read then. False, and
     * nothing kept, for a negative time or a message kept already.
     */
    bool noteDelivered(const QString& publicKey, qint64 timeMs, qint64 atMs);
    /** When our message sent at timeMs reached the contact (noteDelivered); -1 when not known. */
    qint64 deliveredAt(const QString& publicKey, qint64 timeMs) const;
    /**
     * The newest of the contact's messages we have seen and told them about, or still owe them
     * telling (isReadPending); empty before the first.
     */
    SeenAnchor readAnchor(const QString& publicKey) const;
    /** Whether the receipt for readAnchor has yet to go: the contact was offline, say. */
    bool isReadPending(const QString& publicKey) const;
    /**
     * Takes anchor as the newest message seen, its receipt still to go; false, and nothing changed,
     * for an empty anchor or one not newer than readAnchor.
     */
    bool noteRead(const QString& publicKey, const SeenAnchor& anchor);
    /** The receipt for anchor went; false when that is not the pending readAnchor. */
    bool noteReadSent(const QString& publicKey, const SeenAnchor& anchor);

    /**
     * KHANDAQ (28.11.2026): an edit of a text of ours that has yet to reach the contact, who was
     * offline when it was saved (Android edit_pending): its packet 186 and the msgV3 hash of the
     * text it changes. It waits across a restart, and goes with the contact (forget).
     */
    struct PendingEdit
    {
        /** The msgV3 hash of the text; in a group the id toxcore gave it (pendingGroupEdits). */
        QByteArray wireId;
        QByteArray packet;
    };
    /** At most so many edits wait for one contact; past them the oldest goes. */
    static constexpr int pendingEditLimit = 64;
    /** The edits that wait for the contact, oldest first. */
    QVector<PendingEdit> pendingEdits(const QString& publicKey) const;
    /**
     * Keeps packet, an edit 186 (readFriendPacket), until it goes; the newest edit of a text takes
     * the place of one that waited. False, and nothing kept, for any other packet or one that
     * waits already.
     */
    bool keepPendingEdit(const QString& publicKey, const QByteArray& packet);
    /** The edit of the text with that hash went; false when none waited. */
    bool dropPendingEdit(const QString& publicKey, const QByteArray& wireId);
    /**
     * KHANDAQ (28.11.2026, review): the same in a group (Android GroupMessage.edit_pending): an
     * edit 0x41 of a text of ours that no member got, the group not connected when it was saved,
     * by the 4-byte id toxcore gave the text (wireId). The same rules: the newest edit of a text,
     * across a restart, at most pendingEditLimit; the group left takes them along (forgetGroup).
     */
    QVector<PendingEdit> pendingGroupEdits(const QString& groupKey) const;
    /** Keeps packet, an edit 0x41 (readGroupPacket), until it goes, as keepPendingEdit. */
    bool keepPendingGroupEdit(const QString& groupKey, const QByteArray& packet);
    /** The edit of the group's text with that id went; false when none waited. */
    bool dropPendingGroupEdit(const QString& groupKey, const QByteArray& wireId);

    /**
     * KHANDAQ (0.2.57): Khandaq Community (Air::Community). Whether this profile joined it by
     * itself once, and whether the person left it; after either it is never joined by itself
     * again. Both only ever become true, and leaving the group (forgetGroup) keeps them. Each
     * setter is false when the mark was there already.
     */
    bool communityAutoJoinDone() const;
    bool setCommunityAutoJoinDone();
    bool communityLeft() const;
    bool setCommunityLeft();
    /** KHANDAQ (0.2.60): the mute of an earlier auto-join is lifted (Air::Community::restoreSound). */
    bool communitySoundRestored() const;
    bool setCommunitySoundRestored();
    /**
     * KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 7): Got it on the card at the top of the chat of
     * the Community; the card never shows again in this profile. Only ever becomes true.
     */
    bool communityHintSeen() const;
    bool setCommunityHintSeen();

    /**
     * KHANDAQ (inbox #137, 04.12.2026): History for new members
     * (docs/DESIGN-history-new-members.md), kept as Android's NewMemberHistoryStore keeps it. For
     * each group, by its chat id (32 bytes) and filed under its hash: the setting this device
     * holds (section 1), the founder's own choice made here (rule 6), when this device joined it
     * and the attempt of a new member (rules 8, 20, 21), the members served in it (rule 22) and
     * the pictures kept as previews (rule 31); for the device, the times of its serves (rule 22).
     * A group left takes its own along (forgetGroup); a cleared history its previews. Times are in
     * milliseconds since 1970. Values are NewMemberHistory::settingUnknown, settingHidden and
     * settingVisible. Kept at most: newMemberServeLimit serves of the device and
     * newMemberServedLimit members served in a group, none older than a day, and
     * newMemberPreviewLimit previews in a group (as many rows as a new member takes), the oldest
     * going first. A chat id not of 32 bytes holds nothing.
     */
    static constexpr int newMemberServeLimit = 64;
    static constexpr int newMemberServedLimit = 64;
    static constexpr int newMemberPreviewLimit = 500;
    /**
     * The setting held for the group: Visible for Khandaq Community, else the value the founder
     * gave last, or settingUnknown when this device never heard it (rule 3).
     */
    int newMemberHistoryHeld(const QByteArray& chatId) const;
    /**
     * Keeps the value taken from the founder (NewMemberHistory::settingAfter). False, and nothing
     * kept, for Khandaq Community, a value that is no setting, or the value held already.
     */
    bool holdNewMemberHistory(const QByteArray& chatId, int value);
    /** The founder's own choice on this device; settingUnknown when it never chose (rule 6). */
    int newMemberHistoryOwn(const QByteArray& chatId) const;
    /**
     * The founder chose: kept as its own choice and as the value held. False for Khandaq
     * Community, or the same choice again.
     */
    bool chooseNewMemberHistory(const QByteArray& chatId, bool visible);
    /**
     * This device joined the group at nowMs, a group it did not hold (rule 8): its first-hand
     * record starts then (rule 21). newMember: joined by its ID, an invitation or the Community's
     * own join, not created here; an attempt waits from now, in place of any earlier one.
     */
    bool newMemberHistoryJoined(const QByteArray& chatId, qint64 nowMs, bool newMember = true);
    /** When this device joined the group; 0 when it does not know. */
    qint64 newMemberHistoryJoinedAt(const QByteArray& chatId) const;
    /** When the attempt that waits began; 0 when none waits: there was none, or it is over. */
    qint64 newMemberHistoryAttemptSince(const QByteArray& chatId) const;
    /** Whether the attempt of the join is over: it is never made again for it (rule 20). */
    bool isNewMemberHistoryAttemptOver(const QByteArray& chatId) const;
    /** The attempt is over; false when none waited. */
    bool newMemberHistoryAttemptOver(const QByteArray& chatId);
    /**
     * A serve to the member of memberKey (their key in the group, hexadecimal) began at nowMs
     * (rule 22): it counts for the device, and the member was served in that group then. What is
     * older than a day goes. False for a key that is not a key.
     */
    bool newMemberHistoryServed(const QByteArray& chatId, const QString& memberKey, qint64 nowMs);
    /** The serves of the device that began within windowMs before nowMs (a day at most). */
    int newMemberHistoryServesWithin(qint64 nowMs, qint64 windowMs) const;
    /** Whether the member was served in that group within the last day before nowMs. */
    bool newMemberHistoryServedToday(const QByteArray& chatId, const QString& memberKey,
                                     qint64 nowMs) const;
    /** Whether the picture of msgId (its 32-byte group file id) is kept as a preview (rule 31). */
    bool isNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& msgId) const;
    /** Marks the picture of msgId as a preview; false for an id not of 32 bytes, or a mark kept. */
    bool markNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& msgId);
    /** Its full picture came, or the preview was not kept: the mark goes; false for none. */
    bool unmarkNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& msgId);
    /** The group was left: everything above of it goes; false for nothing kept. */
    bool forgetNewMemberHistory(const QByteArray& chatId);

    /**
     * KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 27): a group's member list hidden
     * from its ordinary members, kept as History for new members is: per group, by its chat id (32
     * bytes) and filed under its hash, the state this device holds (when it was set, in seconds
     * since 1970, and whether it says hidden), nothing else. Khandaq Community holds none (rule 3),
     * nor does a chat id not of 32 bytes. Not in a backup (rule 29): a backup reads its own parts
     * of the store (ProfileBackupExport), and this is none of them.
     *
     * The state held; empty (setAt 0) for none.
     */
    GroupHiddenList::State groupHiddenListHeld(const QByteArray& chatId) const;
    /**
     * Keeps state as the one held (the caller took it by the rules, GroupHiddenList::take). False,
     * and nothing kept, for Khandaq Community, a chat id not of 32 bytes, an empty state or the one
     * held already.
     */
    bool holdGroupHiddenList(const QByteArray& chatId, const GroupHiddenList::State& state);
    /**
     * Rule 28: the group was deleted, or left with its history deleted: its state goes. Leave and
     * keep the history keeps it (rule 4). False for none kept.
     */
    bool forgetGroupHiddenList(const QByteArray& chatId);

    /**
     * KHANDAQ (task 51, GRP-33, docs/GROUP-MODERATION.md rules 73 to 75): the entries of a group's
     * moderation that this device holds, per group, by its chat id (32 bytes) and filed under its
     * hash: their 74 bytes each, nothing more (not who sent them). Every group holds them, Khandaq
     * Community too (rule 4); a chat id not of 32 bytes none. Read back, an entry that does not
     * read (rule 18) is passed over, and the limits of rule 16 hold. Not in a backup (rule 75): a
     * backup reads its own parts of the store (ProfileBackupExport), and this is none of them.
     *
     * The entries held; an empty store for none.
     */
    GroupModeration::Store groupModerationHeld(const QByteArray& chatId) const;
    /**
     * Keeps held as the entries of the group (the caller took them by the rules,
     * GroupModeration::take); an empty one forgets them. False, and nothing kept, for a chat id
     * not of 32 bytes.
     */
    bool holdGroupModeration(const QByteArray& chatId, const GroupModeration::Store& held);
    /**
     * Rule 74: the group was deleted, or left with its history deleted: its entries go. Leave and
     * keep the history keeps them. False for none kept.
     */
    bool forgetGroupModeration(const QByteArray& chatId);

    /**
     * KHANDAQ (wave 1, 30.11.2026): the messages pinned in the chat of the list row chatId
     * ("f:<key>", "c:<group id>", "saved"), filed under a hash of chatId. KHANDAQ (inbox #110,
     * 04.12.2026): several, in the order they were made (Air::ChatPins), at most
     * pinnedMessageLimit; the store keeps the latest where it kept the one pin before, which an
     * earlier version reads, and a pin found only there joins the list as the latest. A contact
     * forgotten or a group left takes the pins of its chat along (forget).
     *
     * Pin adds pin after the others; false for an empty chat id, a pin without a time, or a pin
     * already there.
     */
    bool pinMessage(const QString& chatId, const PinnedMessage& pin);
    /** The pins of the chat, the earliest first; empty for none. */
    QVector<PinnedMessage> pinnedMessages(const QString& chatId) const;
    /** The latest pin of the chat, which an earlier version reads; isPinned false for none. */
    PinnedMessage pinnedMessage(const QString& chatId) const;
    /**
     * The pins of the chat are pins from now on (Air::ChatPins::joined); none forgets them. False
     * for an empty chat id, or nothing new.
     */
    bool setPinnedMessages(const QString& chatId, const QVector<PinnedMessage>& list);
    /** That pin of the chat goes; false when the chat had no such pin. */
    bool unpinMessage(const QString& chatId, const PinnedMessage& pin);

    /**
     * KHANDAQ (inbox #123): the reading place kept for the chat of a row of the list
     * (docs/DESIGN-resume-position.md section 7), filed under a hash of chatId; the end for none.
     * A contact forgotten, a group left or its history removed takes it along (forget).
     */
    Resume::Place resumePlace(const QString& chatId) const;
    /** The reading place of the chat from now on; the end forgets it. False when nothing changed. */
    bool setResumePlace(const QString& chatId, const Resume::Place& place);

private:
    /** KHANDAQ (wave 1, 30.11.2026): a receipt: our messages up to upTo were read at atMs. */
    struct SeenStep
    {
        qint64 upTo = -1;
        qint64 atMs = -1;
    };

    struct Contact
    {
        /** KHANDAQ (sounds v2, 30.11.2026): mutedUntil, in seconds since 1970; 0 not muted. */
        qint64 mutedUntil = 0;
        /** KHANDAQ (sounds v2, 30.11.2026): chatSound; empty for Default. */
        QString sound;
        /** Milliseconds since 1970, or -1 when not verified. */
        qint64 verifiedAt = -1;
        /** When their request came, in milliseconds since 1970, or -1 (askedAt). */
        qint64 askedAt = -1;
        /** KHANDAQ (0.2.57): seenUpTo, readAnchor and isReadPending. */
        qint64 seenUpTo = -1;
        /**
         * KHANDAQ (wave 1, 30.11.2026): readAt. The receipts with their times, oldest first, and the
         * time up to which messages were read without one known: before this version, or by the
         * receipts past seenStepLimit.
         */
        QVector<SeenStep> seenSteps;
        qint64 seenFloor = -1;
        /** KHANDAQ (wave 1, 30.11.2026): deliveredAt, by the time of the message. */
        QMap<qint64, qint64> delivered;
        SeenAnchor readAnchor;
        bool readPending = false;
        /** KHANDAQ (28.11.2026): pendingEdits. */
        QVector<PendingEdit> pendingEdits;
        /** KHANDAQ (parity 28.11.2026): unreadCount, and unreadSince in milliseconds or -1. */
        int unread = 0;
        qint64 unreadSince = -1;
        /**
         * KHANDAQ (29.11.2026): the last 12 hexadecimal characters of their whole ID (antispam and
         * check, upper case), or empty (contactAddress).
         */
        QString idTail;

        bool isEmpty() const;
    };

    void store(const QString& key, const Contact& contact);
    /**
     * forget, and with keepLinks the links of the group publicKey stay (forgetGroup with
     * keepMembers): the members its contacts confirmed, each with our key in the group at its
     * proof.
     */
    bool forgetKey(const QString& publicKey, bool keepLinks);
    /**
     * Keeps knownMemberTotalLimit: the members seen longest ago go, of every group but keptGroup
     * (the hash of a group just kept within knownMemberLimit; empty for none).
     */
    void limitKnownMembers(const QString& keptGroup);
    /** The id of an invitation: a hash of who sent it and what they sent. */
    static QString inviteId(const QString& inviterKey, const QByteArray& data);
    /** KHANDAQ (01.12.2026): keeps an offer of a member of a group as answered (answeredOffers). */
    void keepAnsweredOffer(const WaitingRequest& offer);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): the hash newMemberGroups files the group under, the
     * hashedKey of its key; empty for a chat id not of 32 bytes.
     */
    static QString newMemberGroupKey(const QByteArray& chatId);
    /** Drops the serves and the members served that are older than a day before nowMs. */
    void pruneNewMemberServes(qint64 nowMs);

    QHash<QString, Contact> contacts;
    QStringList blocked;
    QVector<WaitingRequest> waitingRequests;
    /**
     * KHANDAQ (01.12.2026): the offers of members of groups declined or accepted here, by group,
     * member and nonce (answeredOfferKey), the oldest first; at most answeredOfferLimit.
     */
    QStringList answeredOffers;
    /**
     * KHANDAQ (task 26): the ids of the circles played (isCirclePlayed), 64 lower-case hexadecimal
     * digits each, the oldest first, and the same as a set.
     */
    QStringList playedCircles;
    QSet<QString> playedCircleSet;
    QVector<WaitingInvite> waitingInvites;
    QVector<OutgoingInvite> outgoingQueue;
    QVector<PrivateLine> privateMessages;
    /** Marks by entry key, and the keys from the oldest change to the newest. */
    QHash<QString, EntryMarks> entries;
    QStringList entryOrder;
    /** Group message ids by entry key, and the keys from the oldest to the newest. */
    QHash<QString, QByteArray> wires;
    QStringList wireOrder;
    /** The relayed entry keys, and by the hash of their group those keys, oldest first. */
    QSet<QString> relayedKeys;
    QHash<QString, QStringList> relayedOrder;
    /** KHANDAQ (inbox #106): the sends cancelled by entry key, and by group those keys, oldest first. */
    QSet<QString> cancelledSendKeys;
    /** KHANDAQ (task 14, desktop part 2): the notice keys kept (hashed), oldest first. */
    QStringList noticeBeginOrder;
    QSet<QString> noticeBeginKeys;
    /** KHANDAQ (task 14, desktop part 2): the files of ours whose notice went (hashed). */
    QStringList noticeSentOrder;
    QSet<QString> noticeSentKeys;
    QHash<QString, QStringList> cancelledSendOrder;
    QVector<ContactOffer> offers;
    QVector<MemberContact> memberContacts;
    QVector<MemberDenial> memberDenials;
    QVector<ContactGroupKey> contactGroupKeys;
    /** The private entries of groups by entry key, and the keys from the oldest to the newest. */
    QHash<QString, PrivateEntry> privateEntries;
    QStringList privateEntryOrder;
    /** The heads of the replies files were sent as by entry key, and the keys oldest first. */
    QHash<QString, QString> fileReplies;
    QStringList fileReplyOrder;
    /** KHANDAQ (30.11.2026): who confirmed our texts by entry key, and the keys oldest first. */
    QHash<QString, QStringList> confirmed;
    QStringList confirmedOrder;
    /** KHANDAQ (28.11.2026, review): pendingGroupEdits, by the hash of their group. */
    QHash<QString, QVector<PendingEdit>> groupEdits;
    /** KHANDAQ (inbox #50): knownMembers, by the hash of their group. */
    QHash<QString, QVector<KnownMember>> knownGroups;
    /** KHANDAQ (GRP-19): the groups left with their history, the earliest left first. */
    QVector<LeftGroup> leftGroups;
    /**
     * KHANDAQ (inbox #105): whom rememberMembers was last told of, and when each one it was told of
     * since the start was in the group last, by the hash of the group. Not saved.
     */
    struct Listed
    {
        QSet<QString> keys;
        QHash<QString, qint64> seen;
    };
    QHash<QString, Listed> listedGroups;
    /**
     * KHANDAQ (wave 1, 30.11.2026): the pinned messages, by the hash of the chat id; KHANDAQ (inbox
     * #110): each chat's in the order they were made, never empty.
     */
    QHash<QString, QVector<PinnedMessage>> pins;
    /** KHANDAQ (inbox #137, 04.12.2026): what History for new members keeps of one group. */
    struct NewMemberGroup
    {
        /** NewMemberHistory::settingUnknown (-1) until a value is held or chosen. */
        int held = -1;
        int own = -1;
        /** Milliseconds; 0 when not known. */
        qint64 joinedAt = 0;
        /** Milliseconds; 0 for no attempt. */
        qint64 attemptSince = 0;
        bool attemptOver = false;
        /** When each member was served, by the hash of their key (hashedKey). */
        QHash<QString, qint64> served;
        /** The ids of the previews, 64 lower-case hexadecimal digits each, oldest first. */
        QStringList previews;

        bool isEmpty() const;
    };
    /** By the hash of the group (hashedKey). */
    QHash<QString, NewMemberGroup> newMemberGroups;
    /**
     * KHANDAQ (task 46, GRP-31): the state of each group's member list, by the hash of the group
     * (hashedKey); none empty.
     */
    QHash<QString, GroupHiddenList::State> hiddenLists;
    /**
     * KHANDAQ (task 51, GRP-33): the entries of each group's moderation, by the hash of the group
     * (hashedKey); none empty.
     */
    QHash<QString, GroupModeration::Store> moderations;
    /** When the serves of the device began, oldest first. */
    QVector<qint64> newMemberServes;
    QHash<QString, Resume::Place> resumePlaces;
    bool communityJoined = false;
    bool communityGone = false;
    bool communitySoundOn = false;
    bool communityHintDone = false;
};

} // namespace Air
