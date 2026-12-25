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

#include "airlocalstore.h"

#include "src/model/air/aircommunity.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airgroupcontact.h"
#include "src/model/air/airmemberproof.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airnewmemberhistory.h"
#include "src/model/air/airsounds.h"

#include <QCryptographicHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>

#include <algorithm>
#include <cstdlib>

namespace Air {

namespace {
constexpr int storeVersion = 1;
const QString versionField = QStringLiteral("version");
const QString contactsField = QStringLiteral("contacts");
const QString mutedField = QStringLiteral("muted");
// KHANDAQ (sounds v2, 30.11.2026): muted_until of docs/SOUNDS.md, rule 11. Optional: a contact of
// version 1 has only "muted", and an older desktop skips it and reads "muted".
const QString mutedUntilField = QStringLiteral("mutedUntil");
// KHANDAQ (sounds v2, 30.11.2026): a chat's own sound of rule 10; written only when not Default.
const QString soundField = QStringLiteral("sound");
const QString verifiedField = QStringLiteral("verifiedAt");
const QString askedField = QStringLiteral("askedAt");
const QString blockedField = QStringLiteral("blocked");
const QString requestsField = QStringLiteral("requests");
// KHANDAQ (01.12.2026): LocalStore::answeredOffers. Optional: a store without it reads as before,
// and an older desktop skips it.
const QString answeredOffersField = QStringLiteral("answeredOffers");
// KHANDAQ (task 26): LocalStore::playedCircles. Optional: a store without it reads as before, and an
// older desktop skips it.
const QString playedCirclesField = QStringLiteral("playedCircles");
const QString invitesField = QStringLiteral("invites");
// KHANDAQ (0.2.60): our invitations waiting for an offline contact. Optional: a store without them
// reads as before, and a desktop of 0.2.59 skips them.
const QString outgoingInvitesField = QStringLiteral("outgoingInvites");
const QString friendField = QStringLiteral("friend");
const QString keyField = QStringLiteral("key");
const QString messageField = QStringLiteral("message");
const QString dateField = QStringLiteral("date");
const QString inviterField = QStringLiteral("inviter");
const QString groupField = QStringLiteral("group");
const QString dataField = QStringLiteral("data");
const QString privateField = QStringLiteral("private");
const QString peerField = QStringLiteral("peer");
const QString oursField = QStringLiteral("ours");
const QString textField = QStringLiteral("text");
const QString entriesField = QStringLiteral("entries");
const QString editedField = QStringLiteral("edited");
const QString reactionsField = QStringLiteral("reactions");
const QString emojiField = QStringLiteral("emoji");
const QString actorsField = QStringLiteral("actors");
// KHANDAQ (01.12.2026): the time of each member's newest reaction in a group
// (EntryMarks::reactedAt), an optional field of an entry that a build before it skips.
const QString reactedAtField = QStringLiteral("reactedAt");
const QString wiresField = QStringLiteral("wires");
const QString idField = QStringLiteral("id");
// KHANDAQ (0.2.57): read receipts. Optional fields of a contact: a store without them reads as
// before, and a desktop of 0.2.56 skips them.
const QString seenUpToField = QStringLiteral("seenUpTo");
// KHANDAQ (wave 1, 30.11.2026): readAt, deliveredAt and the pinned messages.
const QString seenStepsField = QStringLiteral("seenSteps");
const QString seenFloorField = QStringLiteral("seenFloor");
const QString deliveredField = QStringLiteral("delivered");
const QString atField = QStringLiteral("at");
const QString pinsField = QStringLiteral("pins");
// KHANDAQ (inbox #110, 04.12.2026): every pin of a chat, in the order they were made, by the hash
// of the chat id. Optional: a store without it reads its one pin per chat from pinsField, which
// keeps the latest pin of each chat for an earlier version, and an earlier version skips it.
const QString pinListsField = QStringLiteral("pinLists");
// KHANDAQ (inbox #123): the reading place of each chat left above its end, by the hash of the chat
// id: its anchor, how far its top stood below the top of the log, and its time.
const QString resumeField = QStringLiteral("resume");
const QString resumeOffsetField = QStringLiteral("offset");
const QString resumeTimeField = QStringLiteral("time");
const QString readField = QStringLiteral("read");
const QString anchorField = QStringLiteral("anchor");
const QString pendingField = QStringLiteral("pending");
constexpr int anchorText = 1;
constexpr int anchorFile = 2;
// KHANDAQ (0.2.57): Khandaq Community. Optional, like the fields of read receipts.
const QString communityField = QStringLiteral("community");
const QString autoJoinDoneField = QStringLiteral("autoJoinDone");
const QString leftField = QStringLiteral("left");
const QString soundRestoredField = QStringLiteral("soundRestored");
// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 7): Got it on the card of the Community.
const QString hintSeenField = QStringLiteral("hintSeen");
// KHANDAQ (0.2.57, review): relayed files, optional too: the hash of each group, then its entries.
const QString relayedField = QStringLiteral("relayed");
// KHANDAQ (inbox #106): the files of ours cancelled while they went into a group, as relayed.
const QString cancelledSendsField = QStringLiteral("cancelledSends");
const QString noticeBeginsField = QStringLiteral("noticeBegins");
const QString noticesSentField = QStringLiteral("noticesSent");
// KHANDAQ (26.11.2026): a member of a group to contacts and the private messages in the feed of a
// group (DESIGN-group-contacts-private-mentions.md). Optional: a store without them reads as
// before, and an older desktop skips them (and the offers of members among its requests).
const QString addressField = QStringLiteral("address");
const QString groupKeyField = QStringLiteral("groupKey");
const QString groupNameField = QStringLiteral("groupName");
const QString memberKeyField = QStringLiteral("memberKey");
const QString memberNameField = QStringLiteral("memberName");
const QString nonceField = QStringLiteral("nonce");
const QString contactField = QStringLiteral("contact");
const QString contactOffersField = QStringLiteral("contactOffers");
const QString memberContactsField = QStringLiteral("memberContacts");
// KHANDAQ (29.11.2026, inbox #70): ContactGroupKey; a desktop of before skips it.
const QString contactGroupKeysField = QStringLiteral("contactGroupKeys");
const QString privateEntriesField = QStringLiteral("privateEntries");
const QString fileRepliesField = QStringLiteral("fileReplies");
const QString headField = QStringLiteral("head");
// KHANDAQ (30.11.2026): who confirmed our texts in groups. Optional: a store without it reads as
// before, and an older desktop skips it.
const QString confirmersField = QStringLiteral("confirmers");
const QString membersField = QStringLiteral("members");
// KHANDAQ (28.11.2026): our edits waiting for an offline contact, an optional field of a contact:
// a store without it reads as before, and an older desktop skips it.
const QString editsField = QStringLiteral("edits");
const QString packetField = QStringLiteral("packet");
// KHANDAQ (parity 28.11.2026): what came unread in a conversation, optional fields of a contact or
// a group: a store without them reads as before, and an older desktop skips them.
const QString unreadField = QStringLiteral("unread");
const QString unreadSinceField = QStringLiteral("unreadSince");
// KHANDAQ (29.11.2026): the whole ID of a contact (DESIGN-contact-ids.md), an optional field of a
// contact, and the mark of an offer that waits for its member. Optional like the others: a store
// without them reads as before, and an older desktop skips them.
const QString idTailField = QStringLiteral("idTail");
const QString waitingField = QStringLiteral("waiting");
// KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): the proof of a member. A link is kept
// in memberContacts with confirmed; a claim in memberClaims, which a desktop of before skips, so
// that it never shows a claim as a link. A member kept by a desktop of before (no confirmed) is
// read as a claim kept before the proof.
const QString confirmedField = QStringLiteral("confirmed");
const QString acceptWaitsField = QStringLiteral("acceptWaits");
const QString madeByExchangeField = QStringLiteral("madeByExchange");
const QString sinceField = QStringLiteral("since");
const QString selfKeyField = QStringLiteral("selfKey");
const QString silentField = QStringLiteral("silent");
const QString memberClaimsField = QStringLiteral("memberClaims");
const QString memberDenialsField = QStringLiteral("memberDenials");
/** The antispam and the check of a whole ID: what keepContactAddress files under the key's hash. */
constexpr int idTailLength = toxAddressHexLength - toxKeyHexLength;

// KHANDAQ (28.11.2026, review): our edits no member of a group got, by the hash of the group.
// Optional too: a store without it reads as before, and an older desktop skips it.
const QString groupEditsField = QStringLiteral("groupEdits");
// KHANDAQ (inbox #50, parity with iOS 29.11): the members of groups as this device knew them, by
// the hash of the group. Optional too: a store without it reads as before, and an older desktop
// skips it.
const QString knownMembersField = QStringLiteral("knownMembers");
// KHANDAQ (GRP-19): the groups left with their history (LeftGroup).
const QString leftGroupsField = QStringLiteral("leftGroups");
const QString sharesKeyField = QStringLiteral("sharesKey");
const QString nameField = QStringLiteral("name");
const QString roleField = QStringLiteral("role");
const QString seenField = QStringLiteral("seen");
// KHANDAQ (inbox #137, 04.12.2026): History for new members, by the hash of the group, and the
// serves of the device. Optional too: a store without it reads as before, and an older desktop
// skips it.
const QString newMemberHistoryField = QStringLiteral("newMemberHistory");
const QString groupsField = QStringLiteral("groups");
const QString heldField = QStringLiteral("held");
const QString ownField = QStringLiteral("own");
const QString joinedAtField = QStringLiteral("joinedAt");
const QString attemptField = QStringLiteral("attempt");
const QString attemptOverField = QStringLiteral("attemptOver");
const QString servedField = QStringLiteral("served");
const QString previewsField = QStringLiteral("previews");
const QString servesField = QStringLiteral("serves");
// KHANDAQ (task 46, GRP-31, docs/GROUP-HIDDEN-LIST.md rule 27): the state of each group's member
// list, by the hash of the group. Optional: a store without it reads as before, and an older
// desktop skips it.
const QString hiddenListsField = QStringLiteral("hiddenLists");
const QString setAtField = QStringLiteral("setAt");
const QString hiddenField = QStringLiteral("hidden");
// KHANDAQ (task 51, GRP-33, docs/GROUP-MODERATION.md rule 73): the entries of each group's
// moderation, by the hash of the group: their 74 bytes each, one after another, in base64.
// Optional: a store without it reads as before, and an older desktop skips it.
const QString moderationField = QStringLiteral("moderation");
constexpr qint64 newMemberHourMs = 3600000;
constexpr qint64 newMemberDayMs = 24 * newMemberHourMs;
/** The bytes of a chat id, and of the id of a group file (msgId), which a preview keeps. */
constexpr int newMemberIdBytes = 32;

/** A role as the store writes it: a word, which does not hang on the order of GroupRole. */
QString roleWord(GroupRole role)
{
    switch (role) {
    case GroupRole::Founder:
        return QStringLiteral("founder");
    case GroupRole::Moderator:
        return QStringLiteral("moderator");
    case GroupRole::Member:
        break;
    case GroupRole::Observer:
        return QStringLiteral("observer");
    }
    return QStringLiteral("member");
}

/** The role of a word roleWord wrote; a member for any other. */
GroupRole roleOfWord(const QString& word)
{
    if (word == QLatin1String("founder")) {
        return GroupRole::Founder;
    }
    if (word == QLatin1String("moderator")) {
        return GroupRole::Moderator;
    }
    if (word == QLatin1String("observer")) {
        return GroupRole::Observer;
    }
    return GroupRole::Member;
}

/**
 * Whether a change waits for the contact or the group to come back: an edit, or since wave 1
 * (30.11.2026) a deletion for everyone, which takes the place of an edit of the same message.
 */
bool waits(const MessageEffect& effect)
{
    return effect.kind == MessageEffect::Kind::Edit || effect.kind == MessageEffect::Kind::Delete;
}

/** The msgV3 hash (or file id) an edit 186 or a deletion 187 names; empty for any other packet. */
QByteArray friendEditTarget(const QByteArray& packet)
{
    MessageEffect effect;
    if (!readFriendPacket(packet, &effect) || !waits(effect)) {
        return QByteArray();
    }
    return effect.anchorId;
}

/** The id (or file id) an edit 0x41 or a deletion 0x42 of a group names; empty for any other. */
QByteArray groupEditTarget(const QByteArray& packet)
{
    MessageEffect effect;
    if (!readGroupPacket(packet, &effect) || !waits(effect)) {
        return QByteArray();
    }
    return effect.anchorId;
}

/**
 * Keeps edit among edits: the newest edit of a text takes the place of one that waited, and goes
 * last; past LocalStore::pendingEditLimit the oldest goes. False when that very edit waits.
 */
bool keepEdit(QVector<LocalStore::PendingEdit>& edits, const LocalStore::PendingEdit& edit)
{
    for (int i = 0; i < edits.size(); ++i) {
        if (edits.at(i).wireId == edit.wireId) {
            if (edits.at(i).packet == edit.packet) {
                return false;
            }
            edits.remove(i);
            break;
        }
    }
    edits.append(edit);
    if (edits.size() > LocalStore::pendingEditLimit) {
        edits.remove(0, edits.size() - LocalStore::pendingEditLimit);
    }
    return true;
}

/** The edit of the text with that id leaves edits; false when none waited. */
bool dropEdit(QVector<LocalStore::PendingEdit>& edits, const QByteArray& wireId)
{
    for (int i = 0; i < edits.size(); ++i) {
        if (edits.at(i).wireId == wireId) {
            edits.remove(i);
            return true;
        }
    }
    return false;
}

/** The edits a store kept, through the same door as when they were kept (target). */
QVector<LocalStore::PendingEdit> readEdits(const QJsonArray& kept,
                                           QByteArray (*target)(const QByteArray&))
{
    QVector<LocalStore::PendingEdit> edits;
    for (const QJsonValue value : kept) {
        LocalStore::PendingEdit edit;
        edit.packet =
            QByteArray::fromHex(value.toObject().value(packetField).toString().toLatin1());
        edit.wireId = target(edit.packet);
        if (!edit.wireId.isEmpty() && edits.size() < LocalStore::pendingEditLimit) {
            edits.append(edit);
        }
    }
    return edits;
}

QJsonArray writeEdits(const QVector<LocalStore::PendingEdit>& edits)
{
    QJsonArray kept;
    for (const LocalStore::PendingEdit& edit : edits) {
        QJsonObject fields;
        fields.insert(packetField, QString::fromLatin1(edit.packet.toHex()));
        kept.append(fields);
    }
    return kept;
}

/** A whole Tox ID: 76 hexadecimal characters in upper case whose checksum holds. */
bool isAddress(const QString& address)
{
    return address.size() == toxAddressHexLength && address == address.toUpper()
           && toxIdCheckMatches(address);
}

/** KHANDAQ (29.11.2026): the antispam and check of an ID as a contact keeps them. */
bool isIdTail(const QString& tail)
{
    return tail.size() == idTailLength
           && std::all_of(tail.cbegin(), tail.cend(), [](QChar c) {
                  return (c >= QLatin1Char('0') && c <= QLatin1Char('9'))
                         || (c >= QLatin1Char('A') && c <= QLatin1Char('F'));
              });
}

/** An entry key: the hash of a conversation's key, "/", the hash of the entry. */
bool isEntryKey(const QString& key)
{
    const int hashLength = 32;
    if (key.size() != 2 * hashLength + 1 || key.at(hashLength) != QLatin1Char('/')) {
        return false;
    }
    for (int i = 0; i < key.size(); ++i) {
        const QChar character = key.at(i);
        const bool hex = (character >= QLatin1Char('0') && character <= QLatin1Char('9'))
                         || (character >= QLatin1Char('a') && character <= QLatin1Char('f'));
        if (i != hashLength && !hex) {
            return false;
        }
    }
    return true;
}

/** KHANDAQ (30.11.2026): what LocalStore::hashedKey gives: 32 lower-case hexadecimal digits. */
bool isKeyHash(const QString& text)
{
    return text.size() == 32 && std::all_of(text.cbegin(), text.cend(), [](QChar c) {
               return (c >= QLatin1Char('0') && c <= QLatin1Char('9'))
                      || (c >= QLatin1Char('a') && c <= QLatin1Char('f'));
           });
}

/** The hash of the conversation an entry key belongs to: what comes before its "/". */
QString conversationOf(const QString& entryKey)
{
    return entryKey.left(entryKey.indexOf(QLatin1Char('/')));
}

/** Drops the keys of one conversation, by the prefix entryKeyPrefix gives it. */
template <typename Value>
bool dropPrefix(QHash<QString, Value>& values, QStringList& order, const QString& prefix)
{
    const int before = order.size();
    order.erase(std::remove_if(order.begin(), order.end(),
                               [&prefix](const QString& key) { return key.startsWith(prefix); }),
                order.end());
    for (auto it = values.begin(); it != values.end();) {
        it = it.key().startsWith(prefix) ? values.erase(it) : std::next(it);
    }
    return order.size() != before;
}

/** KHANDAQ (01.12.2026): an offer of a member of a group in LocalStore::answeredOffers. */
QString answeredOfferKey(const LocalStore::WaitingRequest& offer)
{
    return offer.groupKey + QLatin1Char(':') + offer.memberKey + QLatin1Char(':')
           + QString::fromLatin1(offer.nonce.toHex().toUpper());
}

/** KHANDAQ (inbox #110): a pin as the store reads it; isPinned false for none. */
PinnedMessage readPin(const QJsonObject& fields)
{
    return PinnedMessage{static_cast<qint64>(fields.value(dateField).toDouble(-1)),
                         fields.value(keyField).toString().toUpper()};
}

/** A pin as the store keeps it, as the wave 1 kept its one pin. */
QJsonObject pinFields(const PinnedMessage& pin)
{
    QJsonObject fields;
    fields.insert(dateField, static_cast<double>(pin.timeMs));
    fields.insert(keyField, pin.authorKey);
    return fields;
}

/** KHANDAQ (inbox #137, 04.12.2026): the id of a preview as kept: 64 lower-case hex digits. */
bool isPreviewId(const QString& text)
{
    return text.size() == 2 * newMemberIdBytes
           && std::all_of(text.cbegin(), text.cend(), [](QChar c) {
                  return (c >= QLatin1Char('0') && c <= QLatin1Char('9'))
                         || (c >= QLatin1Char('a') && c <= QLatin1Char('f'));
              });
}

/** KHANDAQ (inbox #137): whether value is a setting a founder gives, Hidden or Visible. */
bool isNewMemberSetting(int value)
{
    return value == NewMemberHistory::settingHidden || value == NewMemberHistory::settingVisible;
}

/** KHANDAQ (inbox #137): a setting as a store kept it; settingUnknown for anything else. */
int newMemberSettingIn(const QJsonValue& value)
{
    const int kept = value.toInt(NewMemberHistory::settingUnknown);
    return isNewMemberSetting(kept) ? kept : NewMemberHistory::settingUnknown;
}

/**
 * KHANDAQ (inbox #137): whether a time at is within windowMs before nowMs. A time more than an
 * hour ahead of the clock counts as none, as on Android: a clock set back does not keep a serve.
 */
bool isWithin(qint64 at, qint64 nowMs, qint64 windowMs)
{
    return at > 0 && nowMs - at < windowMs && at <= nowMs + newMemberHourMs;
}
} // namespace

// The initialisers in the class declare these; C++11 also wants a definition once a reference binds
// to one, as QCOMPARE's does, or a build without inlining fails to link.
constexpr int LocalStore::privateLimit;
constexpr int LocalStore::entryLimit;
constexpr int LocalStore::wireLimit;
constexpr int LocalStore::confirmedLimit;
constexpr int LocalStore::relayedLimit;
constexpr int LocalStore::cancelledSendLimit;
constexpr qint64 LocalStore::outgoingInviteKeepMs;
constexpr int LocalStore::outgoingInviteLimit;
constexpr int LocalStore::contactOfferLimit;
constexpr int LocalStore::answeredOfferLimit;
constexpr int LocalStore::memberContactLimit;
constexpr int LocalStore::contactGroupKeyLimit;
constexpr int LocalStore::fileReplyLimit;
constexpr int LocalStore::pendingEditLimit;
constexpr int LocalStore::seenStepLimit;
constexpr int LocalStore::deliveredLimit;
constexpr int LocalStore::knownMemberLimit;
constexpr int LocalStore::knownMemberTotalLimit;
constexpr qint64 LocalStore::knownSeenStepMs;
constexpr int LocalStore::newMemberServeLimit;
constexpr int LocalStore::newMemberServedLimit;
constexpr int LocalStore::newMemberPreviewLimit;
static_assert(LocalStore::newMemberPreviewLimit == NewMemberHistory::mostRows,
              "a group keeps as many previews as a new member takes rows");

bool LocalStore::PrivateLine::operator==(const PrivateLine& other) const
{
    return groupKey == other.groupKey && peerKey == other.peerKey && ours == other.ours
           && text == other.text && date == other.date && waiting == other.waiting;
}

bool LocalStore::WaitingRequest::fromGroup() const
{
    return !address.isEmpty();
}

bool LocalStore::WaitingRequest::operator==(const WaitingRequest& other) const
{
    return publicKey == other.publicKey && message == other.message && date == other.date
           && address == other.address && groupKey == other.groupKey
           && groupName == other.groupName && memberKey == other.memberKey
           && memberName == other.memberName && nonce == other.nonce;
}

bool LocalStore::ContactOffer::isNull() const
{
    return nonce.isEmpty();
}

bool LocalStore::ContactOffer::operator==(const ContactOffer& other) const
{
    return groupKey == other.groupKey && memberKey == other.memberKey
           && memberName == other.memberName && nonce == other.nonce && date == other.date
           && waiting == other.waiting && silent == other.silent;
}

bool LocalStore::MemberContact::isNull() const
{
    return contactKey.isEmpty();
}

bool LocalStore::MemberContact::operator==(const MemberContact& other) const
{
    return groupKey == other.groupKey && memberKey == other.memberKey
           && contactKey == other.contactKey && address == other.address
           && memberName == other.memberName && confirmed == other.confirmed
           && nonce == other.nonce && acceptWaits == other.acceptWaits
           && madeByExchange == other.madeByExchange && since == other.since
           && selfKey == other.selfKey;
}

bool LocalStore::ContactGroupKey::operator==(const ContactGroupKey& other) const
{
    return groupKey == other.groupKey && contactKey == other.contactKey
           && memberKey == other.memberKey;
}

bool LocalStore::WaitingInvite::isNull() const
{
    return id.isEmpty();
}

bool LocalStore::OutgoingInvite::operator==(const OutgoingInvite& other) const
{
    return friendKey == other.friendKey && groupKey == other.groupKey && date == other.date;
}

bool LocalStore::WaitingInvite::operator==(const WaitingInvite& other) const
{
    return id == other.id && inviterKey == other.inviterKey && groupName == other.groupName
           && data == other.data && date == other.date;
}

bool LocalStore::Contact::isEmpty() const
{
    return mutedUntil <= 0 && sound.isEmpty() && verifiedAt < 0 && askedAt < 0
           && seenUpTo < 0 && readAnchor.isEmpty() && pendingEdits.isEmpty() && unread <= 0
           && idTail.isEmpty() && delivered.isEmpty();
}

QString LocalStore::hashedKey(const QString& publicKey)
{
    const QByteArray digest =
        QCryptographicHash::hash(publicKey.toUpper().toUtf8(), QCryptographicHash::Sha256);
    return QString::fromLatin1(digest.left(16).toHex());
}

void LocalStore::load(const QByteArray& data, const QDateTime& now)
{
    contacts.clear();
    blocked.clear();
    waitingRequests.clear();
    answeredOffers.clear();
    playedCircles.clear();
    playedCircleSet.clear();
    waitingInvites.clear();
    outgoingQueue.clear();
    privateMessages.clear();
    entries.clear();
    entryOrder.clear();
    wires.clear();
    wireOrder.clear();
    relayedKeys.clear();
    relayedOrder.clear();
    cancelledSendKeys.clear();
    cancelledSendOrder.clear();
    noticeBeginKeys.clear();
    noticeBeginOrder.clear();
    noticeSentKeys.clear();
    noticeSentOrder.clear();
    offers.clear();
    memberContacts.clear();
    memberDenials.clear();
    contactGroupKeys.clear();
    privateEntries.clear();
    privateEntryOrder.clear();
    fileReplies.clear();
    fileReplyOrder.clear();
    confirmed.clear();
    confirmedOrder.clear();
    groupEdits.clear();
    knownGroups.clear();
    listedGroups.clear();
    pins.clear();
    newMemberGroups.clear();
    newMemberServes.clear();
    hiddenLists.clear();
    moderations.clear();
    resumePlaces.clear();
    communityJoined = false;
    communityGone = false;
    communitySoundOn = false;
    communityHintDone = false;
    leftGroups.clear();
    if (data.isEmpty()) {
        return;
    }
    const QJsonObject root = QJsonDocument::fromJson(data).object();
    if (root.value(versionField).toInt() != storeVersion) {
        return;
    }
    const QJsonObject community = root.value(communityField).toObject();
    communityJoined = community.value(autoJoinDoneField).toBool();
    communityGone = community.value(leftField).toBool();
    communitySoundOn = community.value(soundRestoredField).toBool();
    communityHintDone = community.value(hintSeenField).toBool();
    const QJsonObject stored = root.value(contactsField).toObject();
    for (auto it = stored.constBegin(); it != stored.constEnd(); ++it) {
        const QJsonObject fields = it.value().toObject();
        // KHANDAQ (task 19A, 03.12.2026): the "hours" of an earlier version are left unread, so a
        // contact kept for them alone is not kept, and the next write leaves them out.
        Contact contact;
        // The switch of version 1 was a mute for good; once mutedUntil is written it wins.
        const QJsonValue until = fields.value(mutedUntilField);
        if (until.isDouble()) {
            contact.mutedUntil = std::max<qint64>(0, static_cast<qint64>(until.toDouble()));
        } else if (fields.value(mutedField).toBool()) {
            contact.mutedUntil = Sounds::mutedForever;
        }
        contact.sound = fields.value(soundField).toString();
        contact.verifiedAt = static_cast<qint64>(fields.value(verifiedField).toDouble(-1));
        contact.askedAt = static_cast<qint64>(fields.value(askedField).toDouble(-1));
        contact.seenUpTo = static_cast<qint64>(fields.value(seenUpToField).toDouble(-1));
        // KHANDAQ (wave 1, 30.11.2026): a store of an older version has no floor: all it read
        // stays read, without a time.
        contact.seenFloor = fields.contains(seenFloorField)
                                ? static_cast<qint64>(fields.value(seenFloorField).toDouble(-1))
                                : contact.seenUpTo;
        for (const QJsonValue value : fields.value(seenStepsField).toArray()) {
            SeenStep step;
            step.upTo = static_cast<qint64>(value.toObject().value(dateField).toDouble(-1));
            step.atMs = static_cast<qint64>(value.toObject().value(atField).toDouble(-1));
            // Through the door they came by: ever later, above the floor, up to seenUpTo.
            const qint64 last =
                contact.seenSteps.isEmpty() ? contact.seenFloor : contact.seenSteps.last().upTo;
            if (step.upTo > last && step.upTo <= contact.seenUpTo
                && contact.seenSteps.size() < seenStepLimit) {
                contact.seenSteps.append(step);
            }
        }
        for (const QJsonValue value : fields.value(deliveredField).toArray()) {
            const qint64 timeMs = static_cast<qint64>(value.toObject().value(dateField).toDouble(-1));
            const qint64 atMs = static_cast<qint64>(value.toObject().value(atField).toDouble(-1));
            if (timeMs >= 0 && atMs >= 0 && contact.delivered.size() < deliveredLimit) {
                contact.delivered.insert(timeMs, atMs);
            }
        }
        const QJsonObject read = fields.value(readField).toObject();
        const int anchor = read.value(anchorField).toInt();
        const QByteArray readId = QByteArray::fromHex(read.value(idField).toString().toLatin1());
        if ((anchor == anchorText || anchor == anchorFile) && !readId.isEmpty()) {
            contact.readAnchor.anchor =
                anchor == anchorFile ? MessageEffect::Anchor::File : MessageEffect::Anchor::Text;
            contact.readAnchor.id = readId;
            contact.readAnchor.timeMs = static_cast<qint64>(read.value(dateField).toDouble());
            contact.readPending = read.value(pendingField).toBool();
        }
        // Through the same door as when they were kept: a packet that is no edit stays out.
        contact.pendingEdits = readEdits(fields.value(editsField).toArray(), friendEditTarget);
        contact.unread = std::max(0, fields.value(unreadField).toInt());
        if (contact.unread > 0) {
            contact.unreadSince = static_cast<qint64>(fields.value(unreadSinceField).toDouble(-1));
        }
        // Through the door it came by: a tail that is not 12 hexadecimal characters stays out.
        const QString idTail = fields.value(idTailField).toString();
        if (isIdTail(idTail)) {
            contact.idTail = idTail;
        }
        if (!contact.isEmpty()) {
            contacts.insert(it.key(), contact);
        }
    }
    for (const QJsonValue key : root.value(blockedField).toArray()) {
        block(key.toString());
    }
    for (const QJsonValue value : root.value(answeredOffersField).toArray()) {
        const QString offer = value.toString();
        if (!offer.isEmpty() && !answeredOffers.contains(offer)) {
            answeredOffers.append(offer);
        }
    }
    while (answeredOffers.size() > answeredOfferLimit) {
        answeredOffers.removeFirst();
    }
    for (const QJsonValue value : root.value(playedCirclesField).toArray()) {
        markCirclePlayed(QByteArray::fromHex(value.toString().toLatin1()));
    }
    // Through the same doors as when they came: a key that is not one, or is blocked, stays out.
    for (const QJsonValue value : root.value(requestsField).toArray()) {
        const QJsonObject fields = value.toObject();
        const QDateTime at = QDateTime::fromMSecsSinceEpoch(
            static_cast<qint64>(fields.value(dateField).toDouble()));
        if (fields.contains(addressField)) {
            WaitingRequest offer;
            offer.address = fields.value(addressField).toString();
            offer.groupKey = fields.value(groupKeyField).toString();
            offer.groupName = fields.value(groupNameField).toString();
            offer.memberKey = fields.value(memberKeyField).toString();
            offer.memberName = fields.value(memberNameField).toString();
            offer.nonce = QByteArray::fromHex(fields.value(nonceField).toString().toLatin1());
            addGroupRequest(offer, at);
            continue;
        }
        addRequest(fields.value(keyField).toString(), fields.value(messageField).toString(), at);
    }
    for (const QJsonValue value : root.value(invitesField).toArray()) {
        const QJsonObject fields = value.toObject();
        addInvite(fields.value(inviterField).toString(), fields.value(groupField).toString(),
                  QByteArray::fromBase64(fields.value(dataField).toString().toLatin1()),
                  QDateTime::fromMSecsSinceEpoch(
                      static_cast<qint64>(fields.value(dateField).toDouble())));
    }
    for (const QJsonValue value : root.value(outgoingInvitesField).toArray()) {
        const QJsonObject fields = value.toObject();
        keepOutgoingInvite(fields.value(friendField).toString(), fields.value(groupField).toString(),
                           QDateTime::fromMSecsSinceEpoch(
                               static_cast<qint64>(fields.value(dateField).toDouble())),
                           now);
    }
    for (const QJsonValue value : root.value(privateField).toArray()) {
        const QJsonObject fields = value.toObject();
        PrivateLine line;
        line.groupKey = fields.value(groupField).toString();
        line.peerKey = fields.value(peerField).toString();
        line.ours = fields.value(oursField).toBool();
        line.text = fields.value(textField).toString();
        line.date = static_cast<qint64>(fields.value(dateField).toDouble());
        line.waiting = line.ours && fields.value(waitingField).toBool();
        addPrivateLine(line);
    }
    // Oldest first, through setEntryMarks: what is not a key or not marks stays out, and so does
    // anything past the limits.
    for (const QJsonValue value : root.value(entriesField).toArray()) {
        const QJsonObject fields = value.toObject();
        EntryMarks marks;
        const QJsonValue edited = fields.value(editedField);
        if (edited.isDouble()) {
            marks.edited = true;
            marks.editedAt = static_cast<quint32>(edited.toDouble());
        }
        for (const QJsonValue reaction : fields.value(reactionsField).toArray()) {
            const QJsonObject parts = reaction.toObject();
            const QString emoji = parts.value(emojiField).toString();
            for (const QJsonValue actor : parts.value(actorsField).toArray()) {
                if (!emoji.isEmpty() && !actor.toString().isEmpty()) {
                    marks.react(actor.toString(), emoji, true);
                }
            }
        }
        const QJsonObject times = fields.value(reactedAtField).toObject();
        for (auto it = times.constBegin(); it != times.constEnd(); ++it) {
            const double time = it.value().toDouble();
            if (!it.key().isEmpty() && time >= 1 && time <= 4294967295.0
                && marks.reactedAt.size() < EntryMarks::maxReactionTimes) {
                marks.reactedAt.insert(it.key(), static_cast<quint32>(time));
            }
        }
        setEntryMarks(fields.value(keyField).toString(), marks);
    }
    for (const QJsonValue value : root.value(wiresField).toArray()) {
        const QJsonObject fields = value.toObject();
        setWireId(fields.value(keyField).toString(),
                  QByteArray::fromHex(fields.value(idField).toString().toLatin1()));
    }
    const QJsonObject relayed = root.value(relayedField).toObject();
    for (auto it = relayed.constBegin(); it != relayed.constEnd(); ++it) {
        for (const QJsonValue entry : it.value().toArray()) {
            markRelayed(it.key() + QLatin1Char('/') + entry.toString());
        }
    }
    const QJsonObject cancelledSends = root.value(cancelledSendsField).toObject();
    for (auto it = cancelledSends.constBegin(); it != cancelledSends.constEnd(); ++it) {
        for (const QJsonValue entry : it.value().toArray()) {
            markSendCancelled(it.key() + QLatin1Char('/') + entry.toString());
        }
    }
    for (const QJsonValue entry : root.value(noticeBeginsField).toArray()) {
        const QString hashed = entry.toString();
        if (!hashed.isEmpty() && !noticeBeginKeys.contains(hashed)) {
            noticeBeginKeys.insert(hashed);
            noticeBeginOrder.append(hashed);
        }
    }
    while (noticeBeginOrder.size() > noticeBeginLimit) {
        noticeBeginKeys.remove(noticeBeginOrder.takeFirst());
    }
    for (const QJsonValue entry : root.value(noticesSentField).toArray()) {
        const QString hashed = entry.toString();
        if (!hashed.isEmpty() && !noticeSentKeys.contains(hashed)) {
            noticeSentKeys.insert(hashed);
            noticeSentOrder.append(hashed);
        }
    }
    while (noticeSentOrder.size() > noticeSentLimit) {
        noticeSentKeys.remove(noticeSentOrder.takeFirst());
    }
    for (const QJsonValue value : root.value(contactOffersField).toArray()) {
        const QJsonObject fields = value.toObject();
        ContactOffer offer;
        offer.groupKey = fields.value(groupKeyField).toString();
        offer.memberKey = fields.value(memberKeyField).toString();
        offer.memberName = fields.value(memberNameField).toString();
        offer.nonce = QByteArray::fromHex(fields.value(nonceField).toString().toLatin1());
        offer.date = static_cast<qint64>(fields.value(dateField).toDouble());
        offer.waiting = fields.value(waitingField).toBool();
        offer.silent = fields.value(silentField).toBool();
        keepContactOffer(offer, now);
    }
    // KHANDAQ (SEC-08): the links, and the claims; a member of a desktop of before is a claim.
    for (const QString& field : {memberContactsField, memberClaimsField}) {
        for (const QJsonValue value : root.value(field).toArray()) {
            const QJsonObject fields = value.toObject();
            MemberContact member;
            member.groupKey = fields.value(groupKeyField).toString();
            member.memberKey = fields.value(memberKeyField).toString();
            member.contactKey = fields.value(contactField).toString();
            member.address = fields.value(addressField).toString();
            member.memberName = fields.value(memberNameField).toString();
            member.confirmed =
                field == memberContactsField && fields.value(confirmedField).toBool();
            member.nonce =
                QByteArray::fromHex(fields.value(nonceField).toString().toLatin1());
            member.acceptWaits = fields.value(acceptWaitsField).toBool();
            member.madeByExchange = fields.value(madeByExchangeField).toBool();
            member.since = static_cast<qint64>(fields.value(sinceField).toDouble());
            member.selfKey = fields.value(selfKeyField).toString();
            keepMemberContact(member);
        }
    }
    for (const QJsonValue value : root.value(memberDenialsField).toArray()) {
        const QJsonObject fields = value.toObject();
        noteMemberDenial(fields.value(groupKeyField).toString(),
                         fields.value(memberKeyField).toString(),
                         fields.value(contactField).toString(),
                         static_cast<qint64>(fields.value(dateField).toDouble()));
    }
    for (const QJsonValue value : root.value(contactGroupKeysField).toArray()) {
        const QJsonObject fields = value.toObject();
        keepContactGroupKey(fields.value(groupKeyField).toString(),
                            fields.value(contactField).toString(),
                            fields.value(memberKeyField).toString());
    }
    for (const QJsonValue value : root.value(privateEntriesField).toArray()) {
        const QJsonObject fields = value.toObject();
        PrivateEntry entry;
        entry.peerKey = fields.value(peerField).toString();
        entry.peerName = fields.value(memberNameField).toString();
        entry.ours = fields.value(oursField).toBool();
        markPrivateEntry(fields.value(keyField).toString(), entry);
    }
    for (const QJsonValue value : root.value(fileRepliesField).toArray()) {
        const QJsonObject fields = value.toObject();
        setFileReply(fields.value(keyField).toString(), fields.value(headField).toString());
    }
    // Oldest first, through setConfirmers, as the marks above.
    for (const QJsonValue value : root.value(confirmersField).toArray()) {
        const QJsonObject fields = value.toObject();
        QStringList members;
        for (const QJsonValue member : fields.value(membersField).toArray()) {
            members.append(member.toString());
        }
        setConfirmers(fields.value(keyField).toString(), members);
    }
    const QJsonObject keptGroupEdits = root.value(groupEditsField).toObject();
    for (auto it = keptGroupEdits.constBegin(); it != keptGroupEdits.constEnd(); ++it) {
        const QVector<PendingEdit> edits = readEdits(it.value().toArray(), groupEditTarget);
        if (!edits.isEmpty()) {
            groupEdits.insert(it.key(), edits);
        }
    }
    const QJsonObject keptMembers = root.value(knownMembersField).toObject();
    for (auto it = keptMembers.constBegin(); it != keptMembers.constEnd(); ++it) {
        QVector<KnownMember> members;
        QSet<QString> keys;
        for (const QJsonValue value : it.value().toArray()) {
            const QJsonObject fields = value.toObject();
            KnownMember member;
            member.key = normalizedKey(fields.value(keyField).toString());
            if (!isPublicKey(member.key) || keys.contains(member.key)
                || members.size() >= knownMemberLimit) {
                continue;
            }
            keys.insert(member.key);
            member.name = fields.value(nameField).toString();
            member.role = roleOfWord(fields.value(roleField).toString());
            member.seenMs = static_cast<qint64>(fields.value(seenField).toDouble());
            members.append(member);
        }
        if (!members.isEmpty()) {
            knownGroups.insert(it.key(), members);
        }
    }
    limitKnownMembers(QString());
    for (const QJsonValue value : root.value(leftGroupsField).toArray()) {
        const QJsonObject fields = value.toObject();
        keepLeftGroup(fields.value(keyField).toString(), fields.value(nameField).toString(),
                      fields.value(sharesKeyField).toBool());
    }
    // KHANDAQ (inbox #110): the list of each chat, and the one pin kept where an earlier version
    // reads it, which joins the list when it is not there (ChatPins::joined).
    const QJsonObject keptLists = root.value(pinListsField).toObject();
    const QJsonObject keptPins = root.value(pinsField).toObject();
    QStringList pinnedChats = keptLists.keys();
    for (const QString& chat : keptPins.keys()) {
        if (!keptLists.contains(chat)) {
            pinnedChats.append(chat);
        }
    }
    for (const QString& chat : pinnedChats) {
        QVector<PinnedMessage> list;
        for (const QJsonValue value : keptLists.value(chat).toArray()) {
            list.append(readPin(value.toObject()));
        }
        list = ChatPins::joined(list, readPin(keptPins.value(chat).toObject()));
        if (!list.isEmpty()) {
            pins.insert(chat, list);
        }
    }
    // KHANDAQ (inbox #137, 04.12.2026): through the doors they came by: a value that is no
    // setting is none, a hash or an id of another shape stays out, and so does anything past the
    // limits or older than a day.
    const QJsonObject newMemberHistory = root.value(newMemberHistoryField).toObject();
    const QJsonObject keptNewMemberGroups = newMemberHistory.value(groupsField).toObject();
    for (auto it = keptNewMemberGroups.constBegin(); it != keptNewMemberGroups.constEnd(); ++it) {
        if (!isKeyHash(it.key())) {
            continue;
        }
        const QJsonObject fields = it.value().toObject();
        NewMemberGroup kept;
        kept.held = newMemberSettingIn(fields.value(heldField));
        kept.own = newMemberSettingIn(fields.value(ownField));
        kept.joinedAt =
            std::max<qint64>(0, static_cast<qint64>(fields.value(joinedAtField).toDouble()));
        kept.attemptSince =
            std::max<qint64>(0, static_cast<qint64>(fields.value(attemptField).toDouble()));
        kept.attemptOver = kept.attemptSince > 0 && fields.value(attemptOverField).toBool();
        const QJsonObject members = fields.value(servedField).toObject();
        for (auto member = members.constBegin(); member != members.constEnd(); ++member) {
            const qint64 at = static_cast<qint64>(member.value().toDouble());
            if (isKeyHash(member.key()) && at > 0
                && kept.served.size() < newMemberServedLimit) {
                kept.served.insert(member.key(), at);
            }
        }
        for (const QJsonValue value : fields.value(previewsField).toArray()) {
            const QString id = value.toString();
            if (isPreviewId(id) && !kept.previews.contains(id)
                && kept.previews.size() < newMemberPreviewLimit) {
                kept.previews.append(id);
            }
        }
        if (!kept.isEmpty()) {
            newMemberGroups.insert(it.key(), kept);
        }
    }
    for (const QJsonValue value : newMemberHistory.value(servesField).toArray()) {
        const qint64 at = static_cast<qint64>(value.toDouble());
        if (at > 0 && newMemberServes.size() < newMemberServeLimit) {
            newMemberServes.append(at);
        }
    }
    pruneNewMemberServes(now.toMSecsSinceEpoch());
    // KHANDAQ (task 46, GRP-31): a state of whole seconds from 1 on, under the hash of a group;
    // anything else stays out, and the list shows whole until a founder or a moderator tells it.
    const QJsonObject keptHiddenLists = root.value(hiddenListsField).toObject();
    for (auto it = keptHiddenLists.constBegin(); it != keptHiddenLists.constEnd(); ++it) {
        const QJsonObject fields = it.value().toObject();
        const double setAt = fields.value(setAtField).toDouble();
        if (!isKeyHash(it.key()) || !(setAt >= 1) || setAt > 9007199254740992.0
            || setAt != static_cast<double>(static_cast<quint64>(setAt))) {
            continue;
        }
        GroupHiddenList::State kept;
        kept.setAt = static_cast<quint64>(setAt);
        kept.hidden = fields.value(hiddenField).toBool();
        hiddenLists.insert(it.key(), kept);
    }
    // KHANDAQ (task 51, GRP-33): what reads of each group, under the hash of a group, offered as it
    // was taken, so the limits of rule 16 hold; an entry that does not read (rule 18), and a tail
    // shorter than an entry, are passed over.
    const QJsonObject keptModerations = root.value(moderationField).toObject();
    for (auto it = keptModerations.constBegin(); it != keptModerations.constEnd(); ++it) {
        if (!isKeyHash(it.key()) || !it.value().isString()) {
            continue;
        }
        const QByteArray bytes = QByteArray::fromBase64(it.value().toString().toLatin1());
        GroupModeration::Store kept;
        for (int at = 0; at + GroupModeration::entrySize <= bytes.size();
             at += GroupModeration::entrySize) {
            const GroupModeration::EntryRead read = GroupModeration::readEntry(bytes, at);
            if (read.ok()) {
                kept.offer(read.entry);
            }
        }
        if (kept.count() > 0) {
            moderations.insert(it.key(), kept);
        }
    }
    const QJsonObject keptPlaces = root.value(resumeField).toObject();
    for (auto it = keptPlaces.constBegin(); it != keptPlaces.constEnd(); ++it) {
        if (!isKeyHash(it.key())) {
            continue;
        }
        const QJsonObject fields = it.value().toObject();
        Resume::Place place;
        place.anchor = fields.value(anchorField).toString();
        place.offset = fields.value(resumeOffsetField).toDouble();
        place.time = static_cast<qint64>(fields.value(resumeTimeField).toDouble());
        place.atEnd = place.anchor.isEmpty();
        if (!place.atEnd) {
            resumePlaces.insert(it.key(), place);
        }
    }
}

QByteArray LocalStore::save() const
{
    QJsonObject stored;
    for (auto it = contacts.constBegin(); it != contacts.constEnd(); ++it) {
        QJsonObject fields;
        // What a desktop of version 1 reads: muted for good, or not.
        fields.insert(mutedField, it.value().mutedUntil >= Sounds::mutedForever);
        if (it.value().mutedUntil > 0) {
            fields.insert(mutedUntilField, static_cast<double>(it.value().mutedUntil));
        }
        if (!it.value().sound.isEmpty()) {
            fields.insert(soundField, it.value().sound);
        }
        if (it.value().verifiedAt >= 0) {
            fields.insert(verifiedField, static_cast<double>(it.value().verifiedAt));
        }
        if (it.value().askedAt >= 0) {
            fields.insert(askedField, static_cast<double>(it.value().askedAt));
        }
        if (it.value().seenUpTo >= 0) {
            fields.insert(seenUpToField, static_cast<double>(it.value().seenUpTo));
            // KHANDAQ (wave 1, 30.11.2026): readAt. The floor goes always, an older version's
            // store being the one without it.
            fields.insert(seenFloorField, static_cast<double>(it.value().seenFloor));
            if (!it.value().seenSteps.isEmpty()) {
                QJsonArray steps;
                for (const SeenStep& step : it.value().seenSteps) {
                    QJsonObject kept;
                    kept.insert(dateField, static_cast<double>(step.upTo));
                    kept.insert(atField, static_cast<double>(step.atMs));
                    steps.append(kept);
                }
                fields.insert(seenStepsField, steps);
            }
        }
        if (!it.value().delivered.isEmpty()) {
            QJsonArray delivered;
            for (auto at = it.value().delivered.constBegin(); at != it.value().delivered.constEnd();
                 ++at) {
                QJsonObject kept;
                kept.insert(dateField, static_cast<double>(at.key()));
                kept.insert(atField, static_cast<double>(at.value()));
                delivered.append(kept);
            }
            fields.insert(deliveredField, delivered);
        }
        const SeenAnchor& anchor = it.value().readAnchor;
        if (!anchor.isEmpty()) {
            QJsonObject read;
            read.insert(anchorField,
                        anchor.anchor == MessageEffect::Anchor::File ? anchorFile : anchorText);
            read.insert(idField, QString::fromLatin1(anchor.id.toHex()));
            read.insert(dateField, static_cast<double>(anchor.timeMs));
            read.insert(pendingField, it.value().readPending);
            fields.insert(readField, read);
        }
        if (!it.value().pendingEdits.isEmpty()) {
            fields.insert(editsField, writeEdits(it.value().pendingEdits));
        }
        if (it.value().unread > 0) {
            fields.insert(unreadField, it.value().unread);
            if (it.value().unreadSince >= 0) {
                fields.insert(unreadSinceField, static_cast<double>(it.value().unreadSince));
            }
        }
        if (!it.value().idTail.isEmpty()) {
            fields.insert(idTailField, it.value().idTail);
        }
        stored.insert(it.key(), fields);
    }
    QJsonObject root;
    root.insert(versionField, storeVersion);
    root.insert(contactsField, stored);
    if (!blocked.isEmpty()) {
        root.insert(blockedField, QJsonArray::fromStringList(blocked));
    }
    if (!waitingRequests.isEmpty()) {
        QJsonArray requests;
        for (const WaitingRequest& request : waitingRequests) {
            QJsonObject fields;
            fields.insert(keyField, request.publicKey);
            fields.insert(messageField, request.message);
            fields.insert(dateField, static_cast<double>(request.date));
            if (request.fromGroup()) {
                fields.insert(addressField, request.address);
                fields.insert(groupKeyField, request.groupKey);
                fields.insert(groupNameField, request.groupName);
                fields.insert(memberKeyField, request.memberKey);
                fields.insert(memberNameField, request.memberName);
                fields.insert(nonceField, QString::fromLatin1(request.nonce.toHex()));
            }
            requests.append(fields);
        }
        root.insert(requestsField, requests);
    }
    if (!answeredOffers.isEmpty()) {
        root.insert(answeredOffersField, QJsonArray::fromStringList(answeredOffers));
    }
    if (!playedCircles.isEmpty()) {
        root.insert(playedCirclesField, QJsonArray::fromStringList(playedCircles));
    }
    if (!waitingInvites.isEmpty()) {
        QJsonArray invites;
        for (const WaitingInvite& invite : waitingInvites) {
            QJsonObject fields;
            fields.insert(inviterField, invite.inviterKey);
            fields.insert(groupField, invite.groupName);
            fields.insert(dataField, QString::fromLatin1(invite.data.toBase64()));
            fields.insert(dateField, static_cast<double>(invite.date));
            invites.append(fields);
        }
        root.insert(invitesField, invites);
    }
    if (!outgoingQueue.isEmpty()) {
        QJsonArray outgoing;
        for (const OutgoingInvite& invite : outgoingQueue) {
            QJsonObject fields;
            fields.insert(friendField, invite.friendKey);
            fields.insert(groupField, invite.groupKey);
            fields.insert(dateField, static_cast<double>(invite.date));
            outgoing.append(fields);
        }
        root.insert(outgoingInvitesField, outgoing);
    }
    if (!privateMessages.isEmpty()) {
        QJsonArray lines;
        for (const PrivateLine& line : privateMessages) {
            QJsonObject fields;
            fields.insert(groupField, line.groupKey);
            fields.insert(peerField, line.peerKey);
            fields.insert(oursField, line.ours);
            fields.insert(textField, line.text);
            fields.insert(dateField, static_cast<double>(line.date));
            // KHANDAQ (UX-1, 03.12.2026, #110): only on one that waits; a build before it skips it.
            if (line.waiting) {
                fields.insert(waitingField, true);
            }
            lines.append(fields);
        }
        root.insert(privateField, lines);
    }
    if (!entryOrder.isEmpty()) {
        QJsonArray entryList;
        for (const QString& key : entryOrder) {
            const EntryMarks marks = entries.value(key);
            QJsonObject fields;
            fields.insert(keyField, key);
            if (marks.edited) {
                fields.insert(editedField, static_cast<double>(marks.editedAt));
            }
            if (!marks.reactions.isEmpty()) {
                QJsonArray reactions;
                for (const Reaction& reaction : marks.reactions) {
                    QJsonObject parts;
                    parts.insert(emojiField, reaction.emoji);
                    parts.insert(actorsField, QJsonArray::fromStringList(reaction.actors));
                    reactions.append(parts);
                }
                fields.insert(reactionsField, reactions);
            }
            if (!marks.reactedAt.isEmpty()) {
                QJsonObject times;
                for (auto it = marks.reactedAt.constBegin(); it != marks.reactedAt.constEnd();
                     ++it) {
                    times.insert(it.key(), static_cast<double>(it.value()));
                }
                fields.insert(reactedAtField, times);
            }
            entryList.append(fields);
        }
        root.insert(entriesField, entryList);
    }
    if (!wireOrder.isEmpty()) {
        QJsonArray wireList;
        for (const QString& key : wireOrder) {
            QJsonObject fields;
            fields.insert(keyField, key);
            fields.insert(idField, QString::fromLatin1(wires.value(key).toHex()));
            wireList.append(fields);
        }
        root.insert(wiresField, wireList);
    }
    if (!relayedOrder.isEmpty()) {
        QJsonObject relayed;
        for (auto it = relayedOrder.constBegin(); it != relayedOrder.constEnd(); ++it) {
            QJsonArray entryList;
            for (const QString& entryKey : it.value()) {
                entryList.append(entryKey.mid(it.key().size() + 1));
            }
            relayed.insert(it.key(), entryList);
        }
        root.insert(relayedField, relayed);
    }
    if (!cancelledSendOrder.isEmpty()) {
        QJsonObject cancelledSends;
        for (auto it = cancelledSendOrder.constBegin(); it != cancelledSendOrder.constEnd(); ++it) {
            QJsonArray entryList;
            for (const QString& entryKey : it.value()) {
                entryList.append(entryKey.mid(it.key().size() + 1));
            }
            cancelledSends.insert(it.key(), entryList);
        }
        root.insert(cancelledSendsField, cancelledSends);
    }
    if (!noticeBeginOrder.isEmpty()) {
        root.insert(noticeBeginsField, QJsonArray::fromStringList(noticeBeginOrder));
    }
    if (!noticeSentOrder.isEmpty()) {
        root.insert(noticesSentField, QJsonArray::fromStringList(noticeSentOrder));
    }
    if (!offers.isEmpty()) {
        QJsonArray offerList;
        for (const ContactOffer& offer : offers) {
            QJsonObject fields;
            fields.insert(groupKeyField, offer.groupKey);
            fields.insert(memberKeyField, offer.memberKey);
            fields.insert(memberNameField, offer.memberName);
            fields.insert(nonceField, QString::fromLatin1(offer.nonce.toHex()));
            fields.insert(dateField, static_cast<double>(offer.date));
            if (offer.waiting) {
                fields.insert(waitingField, true);
            }
            if (offer.silent) {
                fields.insert(silentField, true);
            }
            offerList.append(fields);
        }
        root.insert(contactOffersField, offerList);
    }
    if (!memberContacts.isEmpty()) {
        QJsonArray memberList;
        QJsonArray claimList;
        for (const MemberContact& member : memberContacts) {
            QJsonObject fields;
            fields.insert(groupKeyField, member.groupKey);
            fields.insert(memberKeyField, member.memberKey);
            fields.insert(contactField, member.contactKey);
            if (!member.address.isEmpty()) {
                fields.insert(addressField, member.address);
            }
            fields.insert(memberNameField, member.memberName);
            if (member.confirmed) {
                fields.insert(confirmedField, true);
            }
            if (!member.nonce.isEmpty()) {
                fields.insert(nonceField, QString::fromLatin1(member.nonce.toHex()));
            }
            if (member.acceptWaits) {
                fields.insert(acceptWaitsField, true);
            }
            if (member.madeByExchange) {
                fields.insert(madeByExchangeField, true);
            }
            if (member.since > 0) {
                fields.insert(sinceField, static_cast<double>(member.since));
            }
            if (!member.selfKey.isEmpty()) {
                fields.insert(selfKeyField, member.selfKey);
            }
            (member.confirmed ? memberList : claimList).append(fields);
        }
        if (!memberList.isEmpty()) {
            root.insert(memberContactsField, memberList);
        }
        if (!claimList.isEmpty()) {
            root.insert(memberClaimsField, claimList);
        }
    }
    if (!memberDenials.isEmpty()) {
        QJsonArray denialList;
        for (const MemberDenial& denial : memberDenials) {
            QJsonObject fields;
            fields.insert(groupKeyField, denial.groupKey);
            fields.insert(memberKeyField, denial.memberKey);
            fields.insert(contactField, denial.contactKey);
            fields.insert(dateField, static_cast<double>(denial.at));
            denialList.append(fields);
        }
        root.insert(memberDenialsField, denialList);
    }
    if (!contactGroupKeys.isEmpty()) {
        QJsonArray keyList;
        for (const ContactGroupKey& kept : contactGroupKeys) {
            QJsonObject fields;
            fields.insert(groupKeyField, kept.groupKey);
            fields.insert(contactField, kept.contactKey);
            fields.insert(memberKeyField, kept.memberKey);
            keyList.append(fields);
        }
        root.insert(contactGroupKeysField, keyList);
    }
    if (!privateEntryOrder.isEmpty()) {
        QJsonArray entryList;
        for (const QString& key : privateEntryOrder) {
            const PrivateEntry entry = privateEntries.value(key);
            QJsonObject fields;
            fields.insert(keyField, key);
            fields.insert(peerField, entry.peerKey);
            fields.insert(memberNameField, entry.peerName);
            fields.insert(oursField, entry.ours);
            entryList.append(fields);
        }
        root.insert(privateEntriesField, entryList);
    }
    if (!fileReplyOrder.isEmpty()) {
        QJsonArray replyList;
        for (const QString& key : fileReplyOrder) {
            QJsonObject fields;
            fields.insert(keyField, key);
            fields.insert(headField, fileReplies.value(key));
            replyList.append(fields);
        }
        root.insert(fileRepliesField, replyList);
    }
    if (!confirmedOrder.isEmpty()) {
        QJsonArray confirmedList;
        for (const QString& key : confirmedOrder) {
            QJsonObject fields;
            fields.insert(keyField, key);
            fields.insert(membersField, QJsonArray::fromStringList(confirmed.value(key)));
            confirmedList.append(fields);
        }
        root.insert(confirmersField, confirmedList);
    }
    if (!groupEdits.isEmpty()) {
        QJsonObject kept;
        for (auto it = groupEdits.constBegin(); it != groupEdits.constEnd(); ++it) {
            kept.insert(it.key(), writeEdits(it.value()));
        }
        root.insert(groupEditsField, kept);
    }
    if (!knownGroups.isEmpty()) {
        QJsonObject kept;
        for (auto it = knownGroups.constBegin(); it != knownGroups.constEnd(); ++it) {
            QJsonArray members;
            for (const KnownMember& member : it.value()) {
                QJsonObject fields;
                fields.insert(keyField, member.key);
                if (!member.name.isEmpty()) {
                    fields.insert(nameField, member.name);
                }
                fields.insert(roleField, roleWord(member.role));
                fields.insert(seenField, static_cast<double>(member.seenMs));
                members.append(fields);
            }
            kept.insert(it.key(), members);
        }
        root.insert(knownMembersField, kept);
    }
    if (!leftGroups.isEmpty()) {
        QJsonArray left;
        for (const LeftGroup& group : leftGroups) {
            QJsonObject fields;
            fields.insert(keyField, group.groupKey);
            fields.insert(nameField, group.name);
            fields.insert(sharesKeyField, group.sharesKey);
            left.append(fields);
        }
        root.insert(leftGroupsField, left);
    }
    if (!pins.isEmpty()) {
        // KHANDAQ (inbox #110): the latest pin of each chat where an earlier version reads its one.
        QJsonObject latest;
        QJsonObject lists;
        for (auto it = pins.constBegin(); it != pins.constEnd(); ++it) {
            QJsonArray list;
            for (const PinnedMessage& pin : it.value()) {
                list.append(pinFields(pin));
            }
            lists.insert(it.key(), list);
            latest.insert(it.key(), pinFields(ChatPins::oldSlotOf(it.value())));
        }
        root.insert(pinsField, latest);
        root.insert(pinListsField, lists);
    }
    // KHANDAQ (inbox #137, 04.12.2026): only what is known: an unknown setting, no join, no
    // attempt write nothing.
    if (!newMemberGroups.isEmpty() || !newMemberServes.isEmpty()) {
        QJsonObject newMemberHistory;
        QJsonObject keptGroups;
        for (auto it = newMemberGroups.constBegin(); it != newMemberGroups.constEnd(); ++it) {
            QJsonObject fields;
            if (isNewMemberSetting(it->held)) {
                fields.insert(heldField, it->held);
            }
            if (isNewMemberSetting(it->own)) {
                fields.insert(ownField, it->own);
            }
            if (it->joinedAt > 0) {
                fields.insert(joinedAtField, static_cast<double>(it->joinedAt));
            }
            if (it->attemptSince > 0) {
                fields.insert(attemptField, static_cast<double>(it->attemptSince));
                if (it->attemptOver) {
                    fields.insert(attemptOverField, true);
                }
            }
            if (!it->served.isEmpty()) {
                QJsonObject members;
                for (auto member = it->served.constBegin(); member != it->served.constEnd();
                     ++member) {
                    members.insert(member.key(), static_cast<double>(member.value()));
                }
                fields.insert(servedField, members);
            }
            if (!it->previews.isEmpty()) {
                fields.insert(previewsField, QJsonArray::fromStringList(it->previews));
            }
            keptGroups.insert(it.key(), fields);
        }
        if (!keptGroups.isEmpty()) {
            newMemberHistory.insert(groupsField, keptGroups);
        }
        if (!newMemberServes.isEmpty()) {
            QJsonArray times;
            for (const qint64 at : newMemberServes) {
                times.append(static_cast<double>(at));
            }
            newMemberHistory.insert(servesField, times);
        }
        root.insert(newMemberHistoryField, newMemberHistory);
    }
    if (!hiddenLists.isEmpty()) {
        QJsonObject states;
        for (auto it = hiddenLists.constBegin(); it != hiddenLists.constEnd(); ++it) {
            QJsonObject fields;
            fields.insert(setAtField, static_cast<double>(it->setAt));
            fields.insert(hiddenField, it->hidden);
            states.insert(it.key(), fields);
        }
        root.insert(hiddenListsField, states);
    }
    if (!moderations.isEmpty()) {
        QJsonObject groups;
        for (auto it = moderations.constBegin(); it != moderations.constEnd(); ++it) {
            QByteArray bytes;
            const QVector<GroupModeration::Entry> held = it->entries();
            bytes.reserve(GroupModeration::entrySize * held.size());
            for (const GroupModeration::Entry& entry : held) {
                bytes.append(entry.bytes());
            }
            groups.insert(it.key(), QString::fromLatin1(bytes.toBase64()));
        }
        root.insert(moderationField, groups);
    }
    if (!resumePlaces.isEmpty()) {
        QJsonObject places;
        for (auto it = resumePlaces.constBegin(); it != resumePlaces.constEnd(); ++it) {
            QJsonObject fields;
            fields.insert(anchorField, it.value().anchor);
            fields.insert(resumeOffsetField, it.value().offset);
            fields.insert(resumeTimeField, static_cast<double>(it.value().time));
            places.insert(it.key(), fields);
        }
        root.insert(resumeField, places);
    }
    if (communityJoined || communityGone || communitySoundOn || communityHintDone) {
        QJsonObject community;
        community.insert(autoJoinDoneField, communityJoined);
        community.insert(leftField, communityGone);
        if (communitySoundOn) {
            community.insert(soundRestoredField, true);
        }
        if (communityHintDone) {
            community.insert(hintSeenField, true);
        }
        root.insert(communityField, community);
    }
    return QJsonDocument(root).toJson(QJsonDocument::Compact);
}

void LocalStore::store(const QString& key, const Contact& contact)
{
    if (contact.isEmpty()) {
        contacts.remove(key);
    } else {
        contacts.insert(key, contact);
    }
}

bool LocalStore::isMuted(const QString& publicKey) const
{
    return mutedUntil(publicKey) >= Sounds::mutedForever;
}

bool LocalStore::setMuted(bool muted, const QString& publicKey)
{
    return setMutedUntil(muted ? Sounds::mutedForever : 0, publicKey);
}

qint64 LocalStore::mutedUntil(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).mutedUntil;
}

QString LocalStore::chatSound(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).sound;
}

bool LocalStore::setChatSound(const QString& sound, const QString& publicKey)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    if (contact.sound == sound) {
        return false;
    }
    contact.sound = sound;
    store(key, contact);
    return true;
}

bool LocalStore::setMutedUntil(qint64 until, const QString& publicKey)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    const qint64 kept = std::max<qint64>(0, until);
    if (contact.mutedUntil == kept) {
        return false;
    }
    contact.mutedUntil = kept;
    store(key, contact);
    return true;
}

QDateTime LocalStore::verifiedAt(const QString& publicKey) const
{
    const qint64 at = contacts.value(hashedKey(publicKey)).verifiedAt;
    return at < 0 ? QDateTime() : QDateTime::fromMSecsSinceEpoch(at);
}

int LocalStore::unreadCount(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).unread;
}

QDateTime LocalStore::unreadSince(const QString& publicKey) const
{
    const Contact contact = contacts.value(hashedKey(publicKey));
    return contact.unread > 0 && contact.unreadSince >= 0
               ? QDateTime::fromMSecsSinceEpoch(contact.unreadSince)
               : QDateTime();
}

bool LocalStore::setUnread(const QString& publicKey, int count, const QDateTime& firstAt)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    const int unread = std::max(0, count);
    const qint64 at = unread > 0 && firstAt.isValid() ? firstAt.toMSecsSinceEpoch() : -1;
    if (contact.unread == unread && contact.unreadSince == at) {
        return false;
    }
    contact.unread = unread;
    contact.unreadSince = at;
    store(key, contact);
    return true;
}

bool LocalStore::dropUnreadAt(const QString& publicKey, qint64 messageMs, qint64 slackMs)
{
    const int count = unreadCount(publicKey);
    if (count <= 0) {
        return false;
    }
    // One that came before the first unread one was read already.
    const QDateTime since = unreadSince(publicKey);
    if (since.isValid() && messageMs < since.toMSecsSinceEpoch() - slackMs) {
        return false;
    }
    return setUnread(publicKey, count - 1, since);
}

bool LocalStore::setVerified(const QDateTime& at, const QString& publicKey)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    const qint64 value = at.isValid() ? at.toMSecsSinceEpoch() : -1;
    if (contact.verifiedAt == value) {
        return false;
    }
    contact.verifiedAt = value;
    store(key, contact);
    return true;
}

QString LocalStore::contactAddress(const QString& publicKey) const
{
    const QString key = normalizedKey(publicKey);
    if (!isPublicKey(key)) {
        return QString();
    }
    const QString tail = contacts.value(hashedKey(key)).idTail;
    if (!tail.isEmpty() && isAddress(key + tail)) {
        return key + tail;
    }
    // A contact made through a group before the IDs were kept: the ID of their offer or accept,
    // once the contact confirmed the member (SEC-08): the ID of a claim is only what it says.
    for (auto it = memberContacts.crbegin(); it != memberContacts.crend(); ++it) {
        if (it->confirmed && it->contactKey == key && !it->address.isEmpty()) {
            return it->address;
        }
    }
    return QString();
}

bool LocalStore::keepContactAddress(const QString& address)
{
    const QString kept = normalizedKey(address);
    if (!isAddress(kept)) {
        return false;
    }
    const QString key = hashedKey(kept.left(toxKeyHexLength));
    Contact contact = contacts.value(key);
    const QString tail = kept.mid(toxKeyHexLength);
    if (contact.idTail == tail) {
        return false;
    }
    contact.idTail = tail;
    store(key, contact);
    return true;
}

bool LocalStore::forget(const QString& publicKey)
{
    return forgetKey(publicKey, false);
}

bool LocalStore::forgetKey(const QString& publicKey, bool keepLinks)
{
    const QString key = hashedKey(publicKey);
    bool changed = contacts.remove(key) > 0;
    const QString inviter = normalizedKey(publicKey);
    const int before = waitingInvites.size();
    waitingInvites.erase(std::remove_if(waitingInvites.begin(), waitingInvites.end(),
                                        [&inviter](const WaitingInvite& invite) {
                                            return invite.inviterKey == inviter;
                                        }),
                         waitingInvites.end());
    changed = changed || waitingInvites.size() != before;
    // Our invitations for the contact, or to the group, go too (forgetGroup comes here).
    const int outgoingBefore = outgoingQueue.size();
    outgoingQueue.erase(std::remove_if(outgoingQueue.begin(), outgoingQueue.end(),
                                       [&inviter](const OutgoingInvite& invite) {
                                           return invite.friendKey == inviter
                                                  || invite.groupKey == inviter;
                                       }),
                        outgoingQueue.end());
    changed = changed || outgoingQueue.size() != outgoingBefore;
    // Our offers in a group left, and the members a left group stood for. The members a removed
    // contact was met as stay, as on iOS and Android: every screen shows one only while the key is
    // a contact, so the member is a member only until the same key is a contact again. Their whole
    // ID goes with the contact (contactAddress); the next exchange or request brings it again.
    const int offersBefore = offers.size();
    offers.erase(std::remove_if(offers.begin(), offers.end(),
                                [&inviter](const ContactOffer& offer) {
                                    return offer.groupKey == inviter;
                                }),
                 offers.end());
    changed = changed || offers.size() != offersBefore;
    // KHANDAQ (SEC-08, section 3): the claims of a removed contact go with them; a link stays.
    // KHANDAQ (GRP-21, section 7): so do the links of a group left with its history (keepLinks).
    const int membersBefore = memberContacts.size();
    memberContacts.erase(std::remove_if(memberContacts.begin(), memberContacts.end(),
                                        [&inviter, keepLinks](const MemberContact& member) {
                                            return (member.groupKey == inviter
                                                    && !(keepLinks && member.confirmed))
                                                   || (!member.confirmed
                                                       && member.contactKey == inviter);
                                        }),
                         memberContacts.end());
    changed = changed || memberContacts.size() != membersBefore;
    const int denialsBefore = memberDenials.size();
    memberDenials.erase(std::remove_if(memberDenials.begin(), memberDenials.end(),
                                       [&inviter](const MemberDenial& denial) {
                                           return denial.groupKey == inviter
                                                  || denial.contactKey == inviter;
                                       }),
                        memberDenials.end());
    changed = changed || memberDenials.size() != denialsBefore;
    for (MemberContact& member : memberContacts) {
        if (member.contactKey == inviter && !member.address.isEmpty()) {
            member.address.clear();
            changed = true;
        }
    }
    // KHANDAQ (29.11.2026, inbox #70): and the keys a removed contact or the members of a group
    // left told us.
    const int keysBefore = contactGroupKeys.size();
    contactGroupKeys.erase(std::remove_if(contactGroupKeys.begin(), contactGroupKeys.end(),
                                          [&inviter](const ContactGroupKey& kept) {
                                              return kept.groupKey == inviter
                                                     || kept.contactKey == inviter;
                                          }),
                           contactGroupKeys.end());
    changed = changed || contactGroupKeys.size() != keysBefore;
    // The marks of the conversation go with it; dropPrefix runs for every list in any case.
    const QString conversation = entryKeyPrefix(publicKey);
    changed = dropPrefix(entries, entryOrder, conversation) || changed;
    changed = dropPrefix(wires, wireOrder, conversation) || changed;
    // KHANDAQ (29.11.2026, P0): not the marks of private entries, which go with the history of the
    // group (forgetPrivateEntries): a group left keeps its history unless asked to remove it, and an
    // entry of it without its mark was shown as a message of the group after a join again.
    changed = dropPrefix(fileReplies, fileReplyOrder, conversation) || changed;
    changed = dropPrefix(confirmed, confirmedOrder, conversation) || changed;
    changed = groupEdits.remove(key) > 0 || changed;
    // KHANDAQ (wave 1, 30.11.2026): the pins of its chat, a contact's or a group's.
    changed = pins.remove(hashedKey(QStringLiteral("f:") + publicKey)) > 0 || changed;
    changed = pins.remove(hashedKey(QStringLiteral("c:") + publicKey)) > 0 || changed;
    // KHANDAQ (inbox #123): and the reading place of its chat.
    changed = resumePlaces.remove(hashedKey(QStringLiteral("f:") + publicKey)) > 0 || changed;
    changed = resumePlaces.remove(hashedKey(QStringLiteral("c:") + publicKey)) > 0 || changed;
    for (const QString& entryKey : relayedOrder.take(key)) {
        changed = relayedKeys.remove(entryKey) || changed;
    }
    return removeRequest(publicKey) || changed;
}

qint64 LocalStore::seenUpTo(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).seenUpTo;
}

bool LocalStore::raiseSeenUpTo(const QString& publicKey, qint64 timeMs, qint64 atMs)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    if (timeMs < 0 || timeMs <= contact.seenUpTo) {
        return false;
    }
    contact.seenUpTo = timeMs;
    SeenStep step;
    step.upTo = timeMs;
    step.atMs = atMs < 0 ? -1 : atMs;
    contact.seenSteps.append(step);
    if (contact.seenSteps.size() > seenStepLimit) {
        // What the oldest receipts covered stays read, without its time.
        const int gone = contact.seenSteps.size() - seenStepLimit;
        contact.seenFloor = contact.seenSteps.at(gone - 1).upTo;
        contact.seenSteps.remove(0, gone);
    }
    // A message read says so: its delivery is not needed any more.
    while (!contact.delivered.isEmpty() && contact.delivered.firstKey() <= timeMs) {
        contact.delivered.erase(contact.delivered.begin());
    }
    store(key, contact);
    return true;
}

qint64 LocalStore::readAt(const QString& publicKey, qint64 timeMs) const
{
    const auto found = contacts.constFind(hashedKey(publicKey));
    if (found == contacts.constEnd() || timeMs > found->seenUpTo || timeMs <= found->seenFloor) {
        return -1;
    }
    for (const SeenStep& step : found->seenSteps) {
        if (timeMs <= step.upTo) {
            return step.atMs;
        }
    }
    return -1;
}

bool LocalStore::noteDelivered(const QString& publicKey, qint64 timeMs, qint64 atMs)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    if (timeMs < 0 || atMs < 0 || contact.delivered.contains(timeMs)) {
        return false;
    }
    contact.delivered.insert(timeMs, atMs);
    while (contact.delivered.size() > deliveredLimit) {
        contact.delivered.erase(contact.delivered.begin());
    }
    store(key, contact);
    return true;
}

qint64 LocalStore::deliveredAt(const QString& publicKey, qint64 timeMs) const
{
    return contacts.value(hashedKey(publicKey)).delivered.value(timeMs, -1);
}

bool LocalStore::pinMessage(const QString& chatId, const PinnedMessage& pin)
{
    ChatPins chat;
    chat.take(pinnedMessages(chatId));
    return !chatId.isEmpty() && chat.pin(pin) && setPinnedMessages(chatId, chat.list());
}

QVector<PinnedMessage> LocalStore::pinnedMessages(const QString& chatId) const
{
    return chatId.isEmpty() ? QVector<PinnedMessage>() : pins.value(hashedKey(chatId));
}

PinnedMessage LocalStore::pinnedMessage(const QString& chatId) const
{
    return ChatPins::oldSlotOf(pinnedMessages(chatId));
}

bool LocalStore::setPinnedMessages(const QString& chatId, const QVector<PinnedMessage>& list)
{
    if (chatId.isEmpty()) {
        return false;
    }
    const QString key = hashedKey(chatId);
    const QVector<PinnedMessage> kept = ChatPins::joined(list, PinnedMessage());
    if (pins.value(key) == kept) {
        return false;
    }
    if (kept.isEmpty()) {
        pins.remove(key);
    } else {
        pins.insert(key, kept);
    }
    return true;
}

Resume::Place LocalStore::resumePlace(const QString& chatId) const
{
    return chatId.isEmpty() ? Resume::Place() : resumePlaces.value(hashedKey(chatId));
}

bool LocalStore::setResumePlace(const QString& chatId, const Resume::Place& place)
{
    if (chatId.isEmpty()) {
        return false;
    }
    const QString key = hashedKey(chatId);
    if (place.atEnd || place.anchor.isEmpty()) {
        return resumePlaces.remove(key) > 0;
    }
    const auto found = resumePlaces.constFind(key);
    if (found != resumePlaces.constEnd() && found->anchor == place.anchor && found->offset == place.offset
        && found->time == place.time) {
        return false;
    }
    resumePlaces.insert(key, place);
    return true;
}

bool LocalStore::unpinMessage(const QString& chatId, const PinnedMessage& pin)
{
    ChatPins chat;
    chat.take(pinnedMessages(chatId));
    return chat.unpin(pin) && setPinnedMessages(chatId, chat.list());
}

SeenAnchor LocalStore::readAnchor(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).readAnchor;
}

bool LocalStore::isReadPending(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).readPending;
}

bool LocalStore::noteRead(const QString& publicKey, const SeenAnchor& anchor)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    const SeenAnchor& last = contact.readAnchor;
    // Newer: another message, at a later time or at the same millisecond.
    const bool newer = !anchor.isEmpty()
                       && (last.isEmpty() || (anchor.id != last.id && anchor.timeMs >= last.timeMs));
    if (!newer) {
        return false;
    }
    contact.readAnchor = anchor;
    contact.readPending = true;
    store(key, contact);
    return true;
}

bool LocalStore::noteReadSent(const QString& publicKey, const SeenAnchor& anchor)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    if (!contact.readPending || contact.readAnchor.id != anchor.id
        || contact.readAnchor.anchor != anchor.anchor) {
        return false;
    }
    contact.readPending = false;
    store(key, contact);
    return true;
}

QVector<LocalStore::PendingEdit> LocalStore::pendingEdits(const QString& publicKey) const
{
    return contacts.value(hashedKey(publicKey)).pendingEdits;
}

bool LocalStore::keepPendingEdit(const QString& publicKey, const QByteArray& packet)
{
    PendingEdit edit;
    edit.wireId = friendEditTarget(packet);
    edit.packet = packet;
    if (edit.wireId.isEmpty()) {
        return false;
    }
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    if (!keepEdit(contact.pendingEdits, edit)) {
        return false;
    }
    store(key, contact);
    return true;
}

bool LocalStore::dropPendingEdit(const QString& publicKey, const QByteArray& wireId)
{
    const QString key = hashedKey(publicKey);
    Contact contact = contacts.value(key);
    if (!dropEdit(contact.pendingEdits, wireId)) {
        return false;
    }
    store(key, contact);
    return true;
}

QVector<LocalStore::PendingEdit> LocalStore::pendingGroupEdits(const QString& groupKey) const
{
    return groupEdits.value(hashedKey(groupKey));
}

bool LocalStore::keepPendingGroupEdit(const QString& groupKey, const QByteArray& packet)
{
    PendingEdit edit;
    edit.wireId = groupEditTarget(packet);
    edit.packet = packet;
    return !edit.wireId.isEmpty() && keepEdit(groupEdits[hashedKey(groupKey)], edit);
}

bool LocalStore::dropPendingGroupEdit(const QString& groupKey, const QByteArray& wireId)
{
    const QString key = hashedKey(groupKey);
    auto it = groupEdits.find(key);
    if (it == groupEdits.end() || !dropEdit(it.value(), wireId)) {
        return false;
    }
    if (it.value().isEmpty()) {
        groupEdits.erase(it);
    }
    return true;
}

QVector<KnownMember> LocalStore::knownMembers(const QString& groupKey) const
{
    const QString group = hashedKey(groupKey);
    QVector<KnownMember> members = knownGroups.value(group);
    const QHash<QString, qint64> seen = listedGroups.value(group).seen;
    for (KnownMember& member : members) {
        member.seenMs = seen.value(member.key, member.seenMs);
    }
    return members;
}

QString LocalStore::knownMemberName(const QString& groupKey, const QString& memberKey) const
{
    const auto group = knownGroups.constFind(hashedKey(groupKey));
    if (group == knownGroups.constEnd()) {
        return QString();
    }
    const QString key = normalizedKey(memberKey);
    for (const KnownMember& member : group.value()) {
        if (member.key == key) {
            return member.name;
        }
    }
    return QString();
}

bool LocalStore::rememberMembers(const QString& groupKey, const QVector<KnownMember>& listed,
                                 const QString& selfKey, qint64 nowMs)
{
    return rememberMembers(groupKey, listed, QStringList{selfKey}, nowMs);
}

bool LocalStore::rememberMembers(const QString& groupKey, const QVector<KnownMember>& listed,
                                 const QStringList& ownKeys, qint64 nowMs)
{
    const QString group = hashedKey(groupKey);
    QSet<QString> own;
    for (const QString& ownKey : ownKeys) {
        own.insert(normalizedKey(ownKey));
    }
    const QVector<KnownMember> before = knownGroups.value(group);
    QVector<KnownMember> kept;
    for (const KnownMember& member : before) {
        if (!own.contains(member.key)) {
            kept.append(member);
        }
    }
    QHash<QString, int> at;
    for (int i = 0; i < kept.size(); ++i) {
        at.insert(kept.at(i).key, i);
    }
    // Who stays first over the limit: 0 kept before and listed now, 1 listed now and new here, 2
    // not listed now.
    constexpr int listedBefore = 0;
    constexpr int listedNew = 1;
    constexpr int unlisted = 2;
    QVector<int> rank(kept.size(), unlisted);
    QSet<QString> listedNow;
    for (const KnownMember& one : listed) {
        const QString key = normalizedKey(one.key);
        if (!isPublicKey(key) || own.contains(key)) {
            continue;
        }
        listedNow.insert(key);
        const auto found = at.constFind(key);
        if (found == at.constEnd()) {
            KnownMember added;
            added.key = key;
            added.name = one.name.trimmed().isEmpty() ? QString() : one.name;
            added.role = one.role;
            added.seenMs = nowMs;
            at.insert(key, kept.size());
            kept.append(added);
            rank.append(listedNew);
            continue;
        }
        const int index = found.value();
        if (rank.at(index) != unlisted) {
            // Listed twice: the first stands.
            continue;
        }
        rank[index] = listedBefore;
        KnownMember& known = kept[index];
        if (!one.name.trimmed().isEmpty()) {
            known.name = one.name;
        }
        known.role = one.role;
    }
    // KHANDAQ (inbox #105): those listed at the last call were in the group until now.
    Listed& last = listedGroups[group];
    const QSet<QString> here = listedNow + last.keys;
    last.keys = listedNow;
    for (KnownMember& known : kept) {
        if (!here.contains(known.key)) {
            continue;
        }
        last.seen.insert(known.key, nowMs);
        if (nowMs - known.seenMs >= knownSeenStepMs || nowMs < known.seenMs) {
            known.seenMs = nowMs;
        }
    }
    if (kept.size() > knownMemberLimit) {
        QVector<int> order;
        for (int i = 0; i < kept.size(); ++i) {
            order.append(i);
        }
        std::stable_sort(order.begin(), order.end(), [&kept, &rank](int left, int right) {
            if (rank.at(left) != rank.at(right)) {
                return rank.at(left) < rank.at(right);
            }
            return kept.at(left).seenMs > kept.at(right).seenMs;
        });
        QVector<bool> stays(kept.size(), false);
        for (int i = 0; i < knownMemberLimit; ++i) {
            stays[order.at(i)] = true;
        }
        QVector<KnownMember> limited;
        for (int i = 0; i < kept.size(); ++i) {
            if (stays.at(i)) {
                limited.append(kept.at(i));
            }
        }
        kept = limited;
    }
    if (kept == before) {
        return false;
    }
    if (kept.isEmpty()) {
        knownGroups.remove(group);
    } else {
        knownGroups.insert(group, kept);
    }
    limitKnownMembers(group);
    return true;
}

bool LocalStore::forgetMember(const QString& groupKey, const QString& memberKey)
{
    const QString key = normalizedKey(memberKey);
    const auto it = knownGroups.find(hashedKey(groupKey));
    if (key.isEmpty() || it == knownGroups.end()) {
        return false;
    }
    QVector<KnownMember>& members = it.value();
    const int before = members.size();
    members.erase(std::remove_if(members.begin(), members.end(),
                                 [&key](const KnownMember& member) { return member.key == key; }),
                  members.end());
    if (members.size() == before) {
        return false;
    }
    if (members.isEmpty()) {
        knownGroups.erase(it);
    }
    return true;
}

void LocalStore::limitKnownMembers(const QString& keptGroup)
{
    int total = 0;
    for (const QVector<KnownMember>& members : knownGroups) {
        total += members.size();
    }
    if (total <= knownMemberTotalLimit) {
        return;
    }
    struct Seen
    {
        qint64 ms;
        QString group;
        QString key;
    };
    QVector<Seen> others;
    for (auto it = knownGroups.constBegin(); it != knownGroups.constEnd(); ++it) {
        if (it.key() == keptGroup) {
            continue;
        }
        for (const KnownMember& member : it.value()) {
            others.append(Seen{member.seenMs, it.key(), member.key});
        }
    }
    std::stable_sort(others.begin(), others.end(),
                     [](const Seen& left, const Seen& right) { return left.ms < right.ms; });
    QHash<QString, QSet<QString>> going;
    const int excess = std::min(total - knownMemberTotalLimit, others.size());
    for (int i = 0; i < excess; ++i) {
        going[others.at(i).group].insert(others.at(i).key);
    }
    for (auto it = going.constBegin(); it != going.constEnd(); ++it) {
        const QSet<QString>& keys = it.value();
        QVector<KnownMember>& members = knownGroups[it.key()];
        members.erase(std::remove_if(members.begin(), members.end(),
                                     [&keys](const KnownMember& member) {
                                         return keys.contains(member.key);
                                     }),
                      members.end());
        if (members.isEmpty()) {
            knownGroups.remove(it.key());
        }
    }
}

QString LocalStore::normalizedKey(const QString& publicKey)
{
    return publicKey.trimmed().toUpper();
}

bool LocalStore::isPublicKey(const QString& key)
{
    if (key.size() != 64) {
        return false;
    }
    for (const QChar c : key) {
        if (!((c >= QLatin1Char('0') && c <= QLatin1Char('9'))
              || (c >= QLatin1Char('A') && c <= QLatin1Char('F')))) {
            return false;
        }
    }
    return true;
}

QStringList LocalStore::blockedKeys() const
{
    return blocked;
}

bool LocalStore::isBlocked(const QString& publicKey) const
{
    return blocked.contains(normalizedKey(publicKey));
}

bool LocalStore::block(const QString& publicKey)
{
    const QString key = normalizedKey(publicKey);
    if (!isPublicKey(key) || blocked.contains(key)) {
        return false;
    }
    blocked.append(key);
    removeRequest(key);
    return true;
}

bool LocalStore::unblock(const QString& publicKey)
{
    return blocked.removeOne(normalizedKey(publicKey));
}

QVector<int> LocalStore::blockedPositions(const QStringList& publicKeys) const
{
    QVector<int> positions;
    for (int i = 0; i < publicKeys.size(); ++i) {
        if (isBlocked(publicKeys.at(i))) {
            positions.append(i);
        }
    }
    return positions;
}

QVector<LocalStore::WaitingRequest> LocalStore::requests() const
{
    return waitingRequests;
}

bool LocalStore::hasRequest(const QString& publicKey) const
{
    const QString key = normalizedKey(publicKey);
    return std::any_of(waitingRequests.cbegin(), waitingRequests.cend(),
                       [&key](const WaitingRequest& request) { return request.publicKey == key; });
}

bool LocalStore::acceptRequest(const QString& publicKey)
{
    const QString key = normalizedKey(publicKey);
    const auto waiting =
        std::find_if(waitingRequests.cbegin(), waitingRequests.cend(),
                     [&key](const WaitingRequest& request) { return request.publicKey == key; });
    if (waiting == waitingRequests.cend()) {
        return false;
    }
    const QString hashed = hashedKey(key);
    Contact contact = contacts.value(hashed);
    contact.askedAt = waiting->date;
    store(hashed, contact);
    // KHANDAQ (01.12.2026): a copy of an offer accepted shows no request again, also once the
    // contact is removed.
    if (waiting->fromGroup()) {
        keepAnsweredOffer(*waiting);
    }
    return removeRequest(key);
}

QDateTime LocalStore::askedAt(const QString& publicKey) const
{
    const qint64 at = contacts.value(hashedKey(publicKey)).askedAt;
    return at < 0 ? QDateTime() : QDateTime::fromMSecsSinceEpoch(at);
}

bool LocalStore::addRequest(const QString& publicKey, const QString& message, const QDateTime& at)
{
    const QString key = normalizedKey(publicKey);
    if (!isPublicKey(key) || blocked.contains(key)) {
        return false;
    }
    const auto same =
        std::find_if(waitingRequests.begin(), waitingRequests.end(),
                     [&key](const WaitingRequest& request) { return request.publicKey == key; });
    if (same != waitingRequests.end()) {
        if (same->message == message) {
            return false;
        }
        waitingRequests.erase(same);
    }
    WaitingRequest request;
    request.publicKey = key;
    request.message = message;
    request.date = at.toMSecsSinceEpoch();
    waitingRequests.append(request);
    return true;
}

bool LocalStore::addGroupRequest(const WaitingRequest& offer, const QDateTime& at)
{
    WaitingRequest request;
    request.address = normalizedKey(offer.address);
    request.publicKey = request.address.left(64);
    request.groupKey = normalizedKey(offer.groupKey);
    request.groupName = offer.groupName;
    request.memberKey = normalizedKey(offer.memberKey);
    request.memberName = offer.memberName;
    request.nonce = offer.nonce;
    request.date = at.toMSecsSinceEpoch();
    if (!isAddress(request.address) || !isPublicKey(request.groupKey)
        || !isPublicKey(request.memberKey)
        || request.nonce.size() != static_cast<int>(groupContactNonceSize)
        || blocked.contains(request.publicKey)) {
        return false;
    }
    // KHANDAQ (01.12.2026): an offer answered here, declined or accepted, waits for no answer
    // again: toxcore may hand a copy of it over later, after a restart too.
    if (answeredOffers.contains(answeredOfferKey(request))) {
        return false;
    }
    const auto same = std::find_if(waitingRequests.begin(), waitingRequests.end(),
                                   [&request](const WaitingRequest& waiting) {
                                       return waiting.publicKey == request.publicKey;
                                   });
    if (same != waitingRequests.end()) {
        if (same->fromGroup() && same->nonce == request.nonce
            && same->groupKey == request.groupKey && same->memberKey == request.memberKey) {
            return false;
        }
        waitingRequests.erase(same);
    }
    waitingRequests.append(request);
    return true;
}

LocalStore::WaitingRequest LocalStore::request(const QString& publicKey) const
{
    const QString key = normalizedKey(publicKey);
    for (const WaitingRequest& waiting : waitingRequests) {
        if (waiting.publicKey == key) {
            return waiting;
        }
    }
    return WaitingRequest();
}

QVector<LocalStore::ContactOffer> LocalStore::contactOffers() const
{
    return offers;
}

LocalStore::ContactOffer LocalStore::contactOffer(const QByteArray& nonce) const
{
    if (nonce.isEmpty()) {
        return ContactOffer();
    }
    for (const ContactOffer& offer : offers) {
        if (offer.nonce == nonce) {
            return offer;
        }
    }
    return ContactOffer();
}

bool LocalStore::keepContactOffer(const ContactOffer& offer, const QDateTime& now)
{
    ContactOffer kept = offer;
    kept.groupKey = normalizedKey(offer.groupKey);
    kept.memberKey = normalizedKey(offer.memberKey);
    if (!isPublicKey(kept.groupKey) || !isPublicKey(kept.memberKey)
        || kept.nonce.size() != static_cast<int>(groupContactNonceSize)
        || now.toMSecsSinceEpoch() - kept.date > contactOfferKeepMs) {
        return false;
    }
    offers.erase(std::remove_if(offers.begin(), offers.end(),
                                [&kept](const ContactOffer& earlier) {
                                    return (earlier.groupKey == kept.groupKey
                                            && earlier.memberKey == kept.memberKey)
                                           || earlier.nonce == kept.nonce;
                                }),
                 offers.end());
    offers.append(kept);
    while (offers.size() > contactOfferLimit) {
        offers.removeFirst();
    }
    return true;
}

LocalStore::ContactOffer LocalStore::takeContactOffer(const QByteArray& nonce,
                                                     const QString& groupKey,
                                                     const QString& memberKey)
{
    if (nonce.size() != static_cast<int>(groupContactNonceSize)) {
        return ContactOffer();
    }
    for (int i = 0; i < offers.size(); ++i) {
        const ContactOffer& offer = offers.at(i);
        if (offer.nonce != nonce) {
            continue;
        }
        // No two offers share a nonce (keepContactOffer): this one went to someone else. One that
        // waits has not gone at all, so nothing answers it.
        if ((!groupKey.isEmpty() && offer.groupKey != normalizedKey(groupKey))
            || (!memberKey.isEmpty() && offer.memberKey != normalizedKey(memberKey))
            || offer.waiting) {
            return ContactOffer();
        }
        return offers.takeAt(i);
    }
    return ContactOffer();
}

bool LocalStore::pruneContactOffers(const QDateTime& now)
{
    const qint64 oldest = now.toMSecsSinceEpoch() - contactOfferKeepMs;
    const int before = offers.size();
    offers.erase(std::remove_if(offers.begin(), offers.end(),
                                [oldest](const ContactOffer& offer) { return offer.date < oldest; }),
                 offers.end());
    return offers.size() != before;
}

LocalStore::ContactOffer LocalStore::waitingOffer(const QString& groupKey,
                                                 const QString& memberKey) const
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    for (const ContactOffer& offer : offers) {
        if (offer.waiting && offer.groupKey == group && offer.memberKey == member) {
            return offer;
        }
    }
    return ContactOffer();
}

LocalStore::MemberContact LocalStore::memberContact(const QString& groupKey,
                                                    const QString& memberKey) const
{
    const MemberContact kept = memberRecord(groupKey, memberKey);
    return kept.confirmed ? kept : MemberContact();
}

LocalStore::MemberContact LocalStore::memberOfContact(const QString& contactKey) const
{
    const QString key = normalizedKey(contactKey);
    for (auto it = memberContacts.crbegin(); it != memberContacts.crend(); ++it) {
        if (it->confirmed && it->contactKey == key) {
            return *it;
        }
    }
    return MemberContact();
}

QVector<LocalStore::MemberContact> LocalStore::membersOfContact(const QString& contactKey) const
{
    const QString key = normalizedKey(contactKey);
    QVector<MemberContact> members;
    for (auto it = memberContacts.crbegin(); it != memberContacts.crend(); ++it) {
        if (it->confirmed && it->contactKey == key) {
            members.append(*it);
        }
    }
    return members;
}

LocalStore::MemberContact LocalStore::memberRecord(const QString& groupKey,
                                                   const QString& memberKey) const
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    for (const MemberContact& kept : memberContacts) {
        if (kept.groupKey == group && kept.memberKey == member) {
            return kept;
        }
    }
    return MemberContact();
}

QVector<LocalStore::MemberContact> LocalStore::claimsOfContact(const QString& contactKey) const
{
    const QString key = normalizedKey(contactKey);
    QVector<MemberContact> claims;
    for (const MemberContact& kept : memberContacts) {
        if (!kept.confirmed && kept.contactKey == key) {
            claims.append(kept);
        }
    }
    return claims;
}

QVector<LocalStore::MemberContact> LocalStore::linksOfGroup(const QString& groupKey) const
{
    const QString group = normalizedKey(groupKey);
    QVector<MemberContact> links;
    for (const MemberContact& kept : memberContacts) {
        if (kept.confirmed && kept.groupKey == group) {
            links.append(kept);
        }
    }
    return links;
}

bool LocalStore::confirmClaim(const QString& groupKey, const QString& memberKey,
                              const QString& contactKey, const QString& selfKey)
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    const QString contact = normalizedKey(contactKey);
    for (MemberContact& kept : memberContacts) {
        if (kept.groupKey == group && kept.memberKey == member && kept.contactKey == contact
            && !kept.confirmed) {
            kept.confirmed = true;
            kept.selfKey = normalizedKey(selfKey);
            kept.madeByExchange = false;
            return true;
        }
    }
    return false;
}

bool LocalStore::dropClaim(const QString& groupKey, const QString& memberKey)
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    const int before = memberContacts.size();
    memberContacts.erase(std::remove_if(memberContacts.begin(), memberContacts.end(),
                                        [&group, &member](const MemberContact& kept) {
                                            return !kept.confirmed && kept.groupKey == group
                                                   && kept.memberKey == member;
                                        }),
                         memberContacts.end());
    return memberContacts.size() != before;
}

bool LocalStore::setAcceptWaits(const QString& groupKey, const QString& memberKey, bool waits)
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    for (MemberContact& kept : memberContacts) {
        if (kept.groupKey == group && kept.memberKey == member) {
            if (kept.acceptWaits == waits) {
                return false;
            }
            kept.acceptWaits = waits;
            return true;
        }
    }
    return false;
}

bool LocalStore::setLinkSelfKey(const QString& groupKey, const QString& memberKey,
                                const QString& selfKey)
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    const QString key = normalizedKey(selfKey);
    for (MemberContact& kept : memberContacts) {
        if (kept.confirmed && kept.groupKey == group && kept.memberKey == member) {
            if (kept.selfKey == key) {
                return false;
            }
            kept.selfKey = key;
            return true;
        }
    }
    return false;
}

bool LocalStore::pruneClaims(qint64 nowMs)
{
    bool changed = false;
    const int before = memberContacts.size();
    memberContacts.erase(std::remove_if(memberContacts.begin(), memberContacts.end(),
                                        [nowMs](const MemberContact& kept) {
                                            return !kept.confirmed && kept.since > 0
                                                   && nowMs - kept.since
                                                          >= MemberProof::claimKeepMs;
                                        }),
                         memberContacts.end());
    changed = memberContacts.size() != before;
    for (MemberContact& kept : memberContacts) {
        if (kept.acceptWaits && kept.since > 0 && nowMs - kept.since >= MemberProof::claimKeepMs) {
            kept.acceptWaits = false;
            changed = true;
        }
    }
    return changed;
}

LocalStore::MemberContact LocalStore::memberRecordOfContact(const QString& contactKey) const
{
    const QString key = normalizedKey(contactKey);
    for (auto it = memberContacts.crbegin(); it != memberContacts.crend(); ++it) {
        if (it->contactKey == key) {
            return *it;
        }
    }
    return MemberContact();
}

bool LocalStore::noteMemberDenial(const QString& groupKey, const QString& memberKey,
                                  const QString& contactKey, qint64 nowMs)
{
    MemberDenial denial;
    denial.groupKey = normalizedKey(groupKey);
    denial.memberKey = normalizedKey(memberKey);
    denial.contactKey = normalizedKey(contactKey);
    denial.at = nowMs;
    if (!isPublicKey(denial.groupKey) || !isPublicKey(denial.memberKey)
        || !isPublicKey(denial.contactKey) || nowMs <= 0) {
        return false;
    }
    memberDenials.erase(std::remove_if(memberDenials.begin(), memberDenials.end(),
                                       [&denial](const MemberDenial& earlier) {
                                           return earlier.groupKey == denial.groupKey
                                                  && earlier.memberKey == denial.memberKey
                                                  && earlier.contactKey == denial.contactKey;
                                       }),
                        memberDenials.end());
    memberDenials.append(denial);
    while (memberDenials.size() > memberDenialLimit) {
        memberDenials.removeFirst();
    }
    return true;
}

qint64 LocalStore::memberDeniedMsAgo(const QString& groupKey, const QString& memberKey,
                                     const QString& contactKey, qint64 nowMs) const
{
    const QString group = normalizedKey(groupKey);
    const QString member = normalizedKey(memberKey);
    const QString contact = normalizedKey(contactKey);
    for (const MemberDenial& denial : memberDenials) {
        if (denial.groupKey == group && denial.memberKey == member && denial.contactKey == contact) {
            return std::max<qint64>(0, nowMs - denial.at);
        }
    }
    return -1;
}

bool LocalStore::keepMemberContact(const MemberContact& member)
{
    MemberContact kept = member;
    kept.groupKey = normalizedKey(member.groupKey);
    kept.memberKey = normalizedKey(member.memberKey);
    kept.contactKey = normalizedKey(member.contactKey);
    kept.address = normalizedKey(member.address);
    if (!isPublicKey(kept.groupKey) || !isPublicKey(kept.memberKey)
        || !isPublicKey(kept.contactKey)
        || (!kept.address.isEmpty()
            && (!isAddress(kept.address) || !kept.address.startsWith(kept.contactKey)))) {
        return false;
    }
    const auto same = std::find_if(memberContacts.begin(), memberContacts.end(),
                                   [&kept](const MemberContact& earlier) {
                                       return earlier.groupKey == kept.groupKey
                                              && earlier.memberKey == kept.memberKey;
                                   });
    if (same != memberContacts.end()) {
        if (kept.address.isEmpty() && same->contactKey == kept.contactKey) {
            kept.address = same->address;
        }
        if (kept.memberName.isEmpty()) {
            kept.memberName = same->memberName;
        }
        // KHANDAQ (SEC-08): a claim of the contact the member is linked to already leaves the
        // link a link.
        if (same->confirmed && !kept.confirmed && same->contactKey == kept.contactKey) {
            kept.confirmed = true;
            kept.selfKey = same->selfKey;
            kept.madeByExchange = false;
            if (kept.nonce.isEmpty()) {
                kept.nonce = same->nonce;
            }
            if (kept.since == 0) {
                kept.since = same->since;
            }
        }
        if (*same == kept) {
            return false;
        }
        memberContacts.erase(same);
    }
    memberContacts.append(kept);
    while (memberContacts.size() > memberContactLimit) {
        memberContacts.removeFirst();
    }
    return true;
}

QString LocalStore::contactGroupKey(const QString& groupKey, const QString& contactKey) const
{
    const QString group = normalizedKey(groupKey);
    const QString contact = normalizedKey(contactKey);
    for (const ContactGroupKey& kept : contactGroupKeys) {
        if (kept.groupKey == group && kept.contactKey == contact) {
            return kept.memberKey;
        }
    }
    return QString();
}

bool LocalStore::keepContactGroupKey(const QString& groupKey, const QString& contactKey,
                                     const QString& memberKey)
{
    ContactGroupKey kept;
    kept.groupKey = normalizedKey(groupKey);
    kept.contactKey = normalizedKey(contactKey);
    kept.memberKey = normalizedKey(memberKey);
    if (!isPublicKey(kept.groupKey) || !isPublicKey(kept.contactKey)
        || !isPublicKey(kept.memberKey)) {
        return false;
    }
    const auto same = std::find_if(contactGroupKeys.begin(), contactGroupKeys.end(),
                                   [&kept](const ContactGroupKey& earlier) {
                                       return earlier.groupKey == kept.groupKey
                                              && earlier.contactKey == kept.contactKey;
                                   });
    if (same != contactGroupKeys.end()) {
        if (*same == kept) {
            return false;
        }
        contactGroupKeys.erase(same);
    }
    contactGroupKeys.append(kept);
    while (contactGroupKeys.size() > contactGroupKeyLimit) {
        contactGroupKeys.removeFirst();
    }
    return true;
}

bool LocalStore::declineRequest(const QString& publicKey)
{
    const WaitingRequest waiting = request(publicKey);
    if (waiting.fromGroup()) {
        keepAnsweredOffer(waiting);
    }
    return removeRequest(publicKey);
}

void LocalStore::keepAnsweredOffer(const WaitingRequest& offer)
{
    const QString key = answeredOfferKey(offer);
    answeredOffers.removeAll(key);
    answeredOffers.append(key);
    while (answeredOffers.size() > answeredOfferLimit) {
        answeredOffers.removeFirst();
    }
}

bool LocalStore::removeRequest(const QString& publicKey)
{
    const QString key = normalizedKey(publicKey);
    const int before = waitingRequests.size();
    waitingRequests.erase(std::remove_if(waitingRequests.begin(), waitingRequests.end(),
                                         [&key](const WaitingRequest& request) {
                                             return request.publicKey == key;
                                         }),
                          waitingRequests.end());
    return waitingRequests.size() != before;
}

QVector<LocalStore::WaitingInvite> LocalStore::invites() const
{
    return waitingInvites;
}

LocalStore::WaitingInvite LocalStore::invite(const QString& id) const
{
    for (const WaitingInvite& invite : waitingInvites) {
        if (invite.id == id) {
            return invite;
        }
    }
    return WaitingInvite();
}

QString LocalStore::inviteId(const QString& inviterKey, const QByteArray& data)
{
    QCryptographicHash hash(QCryptographicHash::Sha256);
    hash.addData(inviterKey.toLatin1());
    hash.addData(data);
    return QString::fromLatin1(hash.result().left(16).toHex());
}

QString LocalStore::addInvite(const QString& inviterKey, const QString& groupName,
                              const QByteArray& data, const QDateTime& at)
{
    const QString key = normalizedKey(inviterKey);
    if (!isPublicKey(key) || data.isEmpty()) {
        return QString();
    }
    waitingInvites.erase(std::remove_if(waitingInvites.begin(), waitingInvites.end(),
                                        [&key, &groupName](const WaitingInvite& invite) {
                                            return invite.inviterKey == key
                                                   && invite.groupName == groupName;
                                        }),
                         waitingInvites.end());
    WaitingInvite invite;
    invite.id = inviteId(key, data);
    invite.inviterKey = key;
    invite.groupName = groupName;
    invite.data = data;
    invite.date = at.toMSecsSinceEpoch();
    // The same invitation again replaces itself too.
    removeInvite(invite.id);
    waitingInvites.append(invite);
    return invite.id;
}

bool LocalStore::removeInvite(const QString& id)
{
    const int before = waitingInvites.size();
    waitingInvites.erase(std::remove_if(waitingInvites.begin(), waitingInvites.end(),
                                        [&id](const WaitingInvite& invite) {
                                            return invite.id == id;
                                        }),
                         waitingInvites.end());
    return waitingInvites.size() != before;
}

QVector<LocalStore::OutgoingInvite> LocalStore::outgoingInvites() const
{
    return outgoingQueue;
}

bool LocalStore::keepOutgoingInvite(const QString& friendKey, const QString& groupKey,
                                    const QDateTime& at, const QDateTime& now)
{
    OutgoingInvite invite;
    invite.friendKey = normalizedKey(friendKey);
    invite.groupKey = normalizedKey(groupKey);
    invite.date = at.toMSecsSinceEpoch();
    if (!isPublicKey(invite.friendKey) || !isPublicKey(invite.groupKey) || !at.isValid()
        || now.toMSecsSinceEpoch() - invite.date > outgoingInviteKeepMs) {
        return false;
    }
    for (const OutgoingInvite& kept : outgoingQueue) {
        if (kept.friendKey == invite.friendKey && kept.groupKey == invite.groupKey) {
            return false;
        }
    }
    outgoingQueue.append(invite);
    while (outgoingQueue.size() > outgoingInviteLimit) {
        outgoingQueue.removeFirst();
    }
    return true;
}

bool LocalStore::dropOutgoingInvite(const QString& friendKey, const QString& groupKey)
{
    const QString contact = normalizedKey(friendKey);
    const QString group = normalizedKey(groupKey);
    const int before = outgoingQueue.size();
    outgoingQueue.erase(std::remove_if(outgoingQueue.begin(), outgoingQueue.end(),
                                       [&contact, &group](const OutgoingInvite& invite) {
                                           return invite.friendKey == contact
                                                  && invite.groupKey == group;
                                       }),
                        outgoingQueue.end());
    return outgoingQueue.size() != before;
}

bool LocalStore::pruneOutgoingInvites(const QDateTime& now)
{
    const qint64 oldest = now.toMSecsSinceEpoch() - outgoingInviteKeepMs;
    const int before = outgoingQueue.size();
    outgoingQueue.erase(std::remove_if(outgoingQueue.begin(), outgoingQueue.end(),
                                       [oldest](const OutgoingInvite& invite) {
                                           return invite.date < oldest;
                                       }),
                        outgoingQueue.end());
    return outgoingQueue.size() != before;
}

QVector<LocalStore::PrivateLine> LocalStore::privateLines(const QString& groupKey,
                                                          const QString& peerKey) const
{
    const QString group = normalizedKey(groupKey);
    const QString peer = normalizedKey(peerKey);
    QVector<PrivateLine> lines;
    for (const PrivateLine& line : privateMessages) {
        if (line.groupKey == group && line.peerKey == peer) {
            lines.append(line);
        }
    }
    return lines;
}

QVector<LocalStore::PrivateLine> LocalStore::privateLinesSince(qint64 sinceMs) const
{
    QVector<PrivateLine> lines;
    for (const PrivateLine& line : privateMessages) {
        if (line.date >= sinceMs) {
            lines.append(line);
        }
    }
    return lines;
}

bool LocalStore::addPrivateLine(const PrivateLine& line)
{
    PrivateLine kept = line;
    kept.groupKey = normalizedKey(line.groupKey);
    kept.peerKey = normalizedKey(line.peerKey);
    kept.waiting = line.ours && line.waiting;
    if (!isPublicKey(kept.groupKey) || !isPublicKey(kept.peerKey) || kept.text.isEmpty()) {
        return false;
    }
    privateMessages.append(kept);
    // The oldest of this conversation go once it holds more than the limit.
    int count = 0;
    for (const PrivateLine& existing : privateMessages) {
        count += existing.groupKey == kept.groupKey && existing.peerKey == kept.peerKey;
    }
    for (auto it = privateMessages.begin(); count > privateLimit && it != privateMessages.end();) {
        if (it->groupKey == kept.groupKey && it->peerKey == kept.peerKey) {
            it = privateMessages.erase(it);
            --count;
        } else {
            ++it;
        }
    }
    return true;
}

QVector<LocalStore::PrivateLine> LocalStore::waitingPrivateLines(const QString& groupKey) const
{
    const QString group = normalizedKey(groupKey);
    QVector<PrivateLine> lines;
    for (const PrivateLine& line : privateMessages) {
        if (line.waiting && line.groupKey == group) {
            lines.append(line);
        }
    }
    return lines;
}

bool LocalStore::privateLineWent(const PrivateLine& line)
{
    PrivateLine wanted = line;
    wanted.groupKey = normalizedKey(line.groupKey);
    wanted.peerKey = normalizedKey(line.peerKey);
    wanted.waiting = true;
    for (PrivateLine& kept : privateMessages) {
        if (kept == wanted) {
            kept.waiting = false;
            return true;
        }
    }
    return false;
}

bool LocalStore::removePrivateLine(const QString& groupKey, const QString& peerKey, bool ours,
                                   const QString& text, qint64 nearMs)
{
    const QString group = normalizedKey(groupKey);
    const QString peer = normalizedKey(peerKey);
    constexpr qint64 nearWithoutText = 5000;
    int found = -1;
    qint64 nearest = 0;
    for (int i = 0; i < privateMessages.size(); ++i) {
        const PrivateLine& line = privateMessages.at(i);
        if (line.groupKey != group || line.peerKey != peer || line.ours != ours) {
            continue;
        }
        const qint64 off = std::abs(line.date - nearMs);
        if (text.isEmpty() ? off > nearWithoutText : line.text != text) {
            continue;
        }
        if (found < 0 || off < nearest) {
            found = i;
            nearest = off;
        }
    }
    if (found < 0) {
        return false;
    }
    privateMessages.removeAt(found);
    return true;
}

bool LocalStore::LeftGroup::operator==(const LeftGroup& other) const
{
    return groupKey == other.groupKey && name == other.name && sharesKey == other.sharesKey;
}

bool LocalStore::keepLeftGroup(const QString& groupKey, const QString& name, bool sharesKey)
{
    LeftGroup kept;
    kept.groupKey = normalizedKey(groupKey);
    if (!isPublicKey(kept.groupKey)) {
        return false;
    }
    kept.name = name;
    kept.sharesKey = sharesKey;
    for (LeftGroup& group : leftGroups) {
        if (group.groupKey == kept.groupKey) {
            if (group == kept) {
                return false;
            }
            group = kept;
            return true;
        }
    }
    leftGroups.append(kept);
    return true;
}

bool LocalStore::forgetLeftGroup(const QString& groupKey)
{
    const QString key = normalizedKey(groupKey);
    const int before = leftGroups.size();
    leftGroups.erase(std::remove_if(leftGroups.begin(), leftGroups.end(),
                                    [&key](const LeftGroup& group) { return group.groupKey == key; }),
                     leftGroups.end());
    return leftGroups.size() != before;
}

bool LocalStore::isLeftGroup(const QString& groupKey) const
{
    const QString key = normalizedKey(groupKey);
    return std::any_of(leftGroups.cbegin(), leftGroups.cend(),
                       [&key](const LeftGroup& group) { return group.groupKey == key; });
}

QVector<LocalStore::LeftGroup> LocalStore::leftGroupList() const
{
    return leftGroups;
}

bool LocalStore::forgetGroup(const QString& groupKey, bool keepMembers)
{
    const QString group = normalizedKey(groupKey);
    const int before = privateMessages.size();
    privateMessages.erase(std::remove_if(privateMessages.begin(), privateMessages.end(),
                                         [&group](const PrivateLine& line) {
                                             return line.groupKey == group;
                                         }),
                          privateMessages.end());
    const bool changed = privateMessages.size() != before;
    // KHANDAQ (inbox #50): and the members known in it, unless its history stays (GRP-19).
    const bool membersGone = !keepMembers && knownGroups.remove(hashedKey(group)) > 0;
    listedGroups.remove(hashedKey(group));
    // KHANDAQ (inbox #137, 04.12.2026): and what History for new members kept of it: the setting
    // heard, the choice, the join and its attempt, the members served, the previews. A join again
    // is new again (rule 8).
    const bool newMemberGone =
        forgetNewMemberHistory(QByteArray::fromHex(group.toLatin1()));
    return forgetKey(group, keepMembers) || changed || membersGone || newMemberGone;
}

EntryMarks LocalStore::entryMarks(const QString& entryKey) const
{
    return entries.value(entryKey);
}

bool LocalStore::setEntryMarks(const QString& entryKey, const EntryMarks& marks)
{
    if (!isEntryKey(entryKey)) {
        return false;
    }
    if (marks.isEmpty()) {
        entryOrder.removeOne(entryKey);
        return entries.remove(entryKey) > 0;
    }
    if (entries.contains(entryKey) && entries.value(entryKey) == marks
        && entryOrder.last() == entryKey) {
        return false;
    }
    entryOrder.removeOne(entryKey);
    entryOrder.append(entryKey);
    entries.insert(entryKey, marks);
    while (entryOrder.size() > entryLimit) {
        entries.remove(entryOrder.takeFirst());
    }
    return true;
}

QByteArray LocalStore::wireId(const QString& entryKey) const
{
    return wires.value(entryKey);
}

bool LocalStore::setWireId(const QString& entryKey, const QByteArray& wireId)
{
    if (!isEntryKey(entryKey)) {
        return false;
    }
    if (wireId.isEmpty()) {
        wireOrder.removeOne(entryKey);
        return wires.remove(entryKey) > 0;
    }
    if (wireId.size() != 4 || wires.value(entryKey) == wireId) {
        return false;
    }
    wireOrder.removeOne(entryKey);
    wireOrder.append(entryKey);
    wires.insert(entryKey, wireId);
    while (wireOrder.size() > wireLimit) {
        wires.remove(wireOrder.takeFirst());
    }
    return true;
}

bool LocalStore::isRelayed(const QString& entryKey) const
{
    return relayedKeys.contains(entryKey);
}

bool LocalStore::markRelayed(const QString& entryKey)
{
    if (!isEntryKey(entryKey) || relayedKeys.contains(entryKey)) {
        return false;
    }
    QStringList& order = relayedOrder[conversationOf(entryKey)];
    order.append(entryKey);
    relayedKeys.insert(entryKey);
    while (order.size() > relayedLimit) {
        relayedKeys.remove(order.takeFirst());
    }
    return true;
}

bool LocalStore::isSendCancelled(const QString& entryKey) const
{
    return cancelledSendKeys.contains(entryKey);
}

bool LocalStore::markSendCancelled(const QString& entryKey)
{
    if (!isEntryKey(entryKey) || cancelledSendKeys.contains(entryKey)) {
        return false;
    }
    QStringList& order = cancelledSendOrder[conversationOf(entryKey)];
    order.append(entryKey);
    cancelledSendKeys.insert(entryKey);
    while (order.size() > cancelledSendLimit) {
        cancelledSendKeys.remove(order.takeFirst());
    }
    return true;
}

bool LocalStore::hasNoticeBegin(const QString& noticeKey) const
{
    return noticeBeginKeys.contains(hashedKey(noticeKey));
}

bool LocalStore::markNoticeBegin(const QString& noticeKey)
{
    const QString hashed = hashedKey(noticeKey);
    if (noticeBeginKeys.contains(hashed)) {
        return false;
    }
    noticeBeginKeys.insert(hashed);
    noticeBeginOrder.append(hashed);
    while (noticeBeginOrder.size() > noticeBeginLimit) {
        noticeBeginKeys.remove(noticeBeginOrder.takeFirst());
    }
    return true;
}

bool LocalStore::hasNoticeSent(const QString& fileKey) const
{
    return noticeSentKeys.contains(hashedKey(fileKey));
}

bool LocalStore::markNoticeSent(const QString& fileKey)
{
    const QString hashed = hashedKey(fileKey);
    if (noticeSentKeys.contains(hashed)) {
        return false;
    }
    noticeSentKeys.insert(hashed);
    noticeSentOrder.append(hashed);
    while (noticeSentOrder.size() > noticeSentLimit) {
        noticeSentKeys.remove(noticeSentOrder.takeFirst());
    }
    return true;
}

bool LocalStore::clearSendCancelled(const QString& entryKey)
{
    if (!cancelledSendKeys.remove(entryKey)) {
        return false;
    }
    const auto order = cancelledSendOrder.find(conversationOf(entryKey));
    if (order != cancelledSendOrder.end()) {
        order->removeAll(entryKey);
        if (order->isEmpty()) {
            cancelledSendOrder.erase(order);
        }
    }
    return true;
}

PrivateEntry LocalStore::privateEntry(const QString& entryKey) const
{
    return privateEntries.value(entryKey);
}

bool LocalStore::markPrivateEntry(const QString& entryKey, const PrivateEntry& entry)
{
    PrivateEntry kept = entry;
    kept.peerKey = normalizedKey(entry.peerKey);
    if (!isEntryKey(entryKey) || !isPublicKey(kept.peerKey)) {
        return false;
    }
    if (privateEntries.contains(entryKey) && privateEntries.value(entryKey) == kept) {
        return false;
    }
    privateEntryOrder.removeOne(entryKey);
    privateEntryOrder.append(entryKey);
    privateEntries.insert(entryKey, kept);
    // KHANDAQ (29.11.2026, P0): no limit drops a mark: the oldest went past 4096, and their entries
    // were shown as messages of the group.
    return true;
}

bool LocalStore::forgetPrivateEntries(const QString& groupKey)
{
    const QString group = normalizedKey(groupKey);
    if (!isPublicKey(group)) {
        return false;
    }
    return dropPrefix(privateEntries, privateEntryOrder, entryKeyPrefix(group));
}

bool LocalStore::forgetGroupHistory(const QString& groupKey)
{
    const QString group = normalizedKey(groupKey);
    if (!isPublicKey(group)) {
        return false;
    }
    const int linesBefore = privateMessages.size();
    privateMessages.erase(std::remove_if(privateMessages.begin(), privateMessages.end(),
                                         [&group](const PrivateLine& line) {
                                             return line.groupKey == group;
                                         }),
                          privateMessages.end());
    bool changed = privateMessages.size() != linesBefore;
    const QString conversation = entryKeyPrefix(group);
    changed = dropPrefix(entries, entryOrder, conversation) || changed;
    changed = dropPrefix(wires, wireOrder, conversation) || changed;
    changed = dropPrefix(privateEntries, privateEntryOrder, conversation) || changed;
    changed = dropPrefix(fileReplies, fileReplyOrder, conversation) || changed;
    changed = dropPrefix(confirmed, confirmedOrder, conversation) || changed;
    const QString key = hashedKey(group);
    changed = groupEdits.remove(key) > 0 || changed;
    changed = pins.remove(hashedKey(QStringLiteral("c:") + group)) > 0 || changed;
    changed = resumePlaces.remove(hashedKey(QStringLiteral("c:") + group)) > 0 || changed;
    for (const QString& entryKey : relayedOrder.take(key)) {
        changed = relayedKeys.remove(entryKey) || changed;
    }
    for (const QString& entryKey : cancelledSendOrder.take(key)) {
        changed = cancelledSendKeys.remove(entryKey) || changed;
    }
    // KHANDAQ (inbox #137, 04.12.2026): the marks of its previews go with the rows they marked.
    const auto newMember = newMemberGroups.find(key);
    if (newMember != newMemberGroups.end() && !newMember->previews.isEmpty()) {
        newMember->previews.clear();
        changed = true;
        if (newMember->isEmpty()) {
            newMemberGroups.erase(newMember);
        }
    }
    return changed;
}

QString LocalStore::fileReply(const QString& entryKey) const
{
    return fileReplies.value(entryKey);
}

bool LocalStore::setFileReply(const QString& entryKey, const QString& head)
{
    if (!isEntryKey(entryKey)) {
        return false;
    }
    if (head.isEmpty()) {
        fileReplyOrder.removeOne(entryKey);
        return fileReplies.remove(entryKey) > 0;
    }
    if (!isFileReplyHead(head) || fileReplies.value(entryKey) == head) {
        return false;
    }
    fileReplyOrder.removeOne(entryKey);
    fileReplyOrder.append(entryKey);
    fileReplies.insert(entryKey, head);
    while (fileReplyOrder.size() > fileReplyLimit) {
        fileReplies.remove(fileReplyOrder.takeFirst());
    }
    return true;
}

QStringList LocalStore::confirmers(const QString& entryKey) const
{
    return confirmed.value(entryKey);
}

bool LocalStore::setConfirmers(const QString& entryKey, const QStringList& members)
{
    if (!isEntryKey(entryKey)) {
        return false;
    }
    QStringList kept;
    for (const QString& member : members) {
        if (isKeyHash(member)) {
            countConfirmer(&kept, member);
        }
    }
    if (kept.isEmpty()) {
        confirmedOrder.removeOne(entryKey);
        return confirmed.remove(entryKey) > 0;
    }
    if (confirmed.value(entryKey) == kept) {
        return false;
    }
    confirmedOrder.removeOne(entryKey);
    confirmedOrder.append(entryKey);
    confirmed.insert(entryKey, kept);
    while (confirmedOrder.size() > confirmedLimit) {
        confirmed.remove(confirmedOrder.takeFirst());
    }
    return true;
}

bool LocalStore::forgetEntries()
{
    const bool changed = !entryOrder.isEmpty() || !wireOrder.isEmpty() || !relayedKeys.isEmpty()
                         || !cancelledSendKeys.isEmpty()
                         || !privateEntryOrder.isEmpty() || !fileReplyOrder.isEmpty()
                         || !confirmedOrder.isEmpty();
    entries.clear();
    entryOrder.clear();
    wires.clear();
    wireOrder.clear();
    relayedKeys.clear();
    relayedOrder.clear();
    cancelledSendKeys.clear();
    cancelledSendOrder.clear();
    privateEntries.clear();
    privateEntryOrder.clear();
    fileReplies.clear();
    fileReplyOrder.clear();
    confirmed.clear();
    confirmedOrder.clear();
    // KHANDAQ (inbox #137, 04.12.2026): and the marks of the previews.
    bool previewsGone = false;
    for (auto it = newMemberGroups.begin(); it != newMemberGroups.end();) {
        previewsGone = previewsGone || !it->previews.isEmpty();
        it->previews.clear();
        it = it->isEmpty() ? newMemberGroups.erase(it) : std::next(it);
    }
    return changed || previewsGone;
}

bool LocalStore::communityAutoJoinDone() const
{
    return communityJoined;
}

bool LocalStore::setCommunityAutoJoinDone()
{
    const bool changed = !communityJoined;
    communityJoined = true;
    return changed;
}

bool LocalStore::communityLeft() const
{
    return communityGone;
}

bool LocalStore::setCommunityLeft()
{
    const bool changed = !communityGone;
    communityGone = true;
    return changed;
}

bool LocalStore::communitySoundRestored() const
{
    return communitySoundOn;
}

bool LocalStore::setCommunitySoundRestored()
{
    const bool changed = !communitySoundOn;
    communitySoundOn = true;
    return changed;
}

bool LocalStore::communityHintSeen() const
{
    return communityHintDone;
}

bool LocalStore::setCommunityHintSeen()
{
    const bool changed = !communityHintDone;
    communityHintDone = true;
    return changed;
}

bool LocalStore::NewMemberGroup::isEmpty() const
{
    return held == NewMemberHistory::settingUnknown && own == NewMemberHistory::settingUnknown
           && joinedAt <= 0 && attemptSince <= 0 && served.isEmpty() && previews.isEmpty();
}

QString LocalStore::newMemberGroupKey(const QByteArray& chatId)
{
    return chatId.size() == newMemberIdBytes ? hashedKey(QString::fromLatin1(chatId.toHex()))
                                           : QString();
}

int LocalStore::newMemberHistoryHeld(const QByteArray& chatId) const
{
    if (Community::isCommunity(chatId)) {
        return NewMemberHistory::settingVisible;
    }
    const auto found = newMemberGroups.constFind(newMemberGroupKey(chatId));
    return found == newMemberGroups.constEnd() ? NewMemberHistory::settingUnknown : found->held;
}

bool LocalStore::holdNewMemberHistory(const QByteArray& chatId, int value)
{
    const QString key = newMemberGroupKey(chatId);
    if (key.isEmpty() || Community::isCommunity(chatId) || !isNewMemberSetting(value)
        || newMemberGroups.value(key).held == value) {
        return false;
    }
    newMemberGroups[key].held = value;
    return true;
}

int LocalStore::newMemberHistoryOwn(const QByteArray& chatId) const
{
    const auto found = newMemberGroups.constFind(newMemberGroupKey(chatId));
    return found == newMemberGroups.constEnd() ? NewMemberHistory::settingUnknown : found->own;
}

bool LocalStore::chooseNewMemberHistory(const QByteArray& chatId, bool visible)
{
    const QString key = newMemberGroupKey(chatId);
    if (key.isEmpty() || Community::isCommunity(chatId)) {
        return false;
    }
    const int value = visible ? NewMemberHistory::settingVisible : NewMemberHistory::settingHidden;
    NewMemberGroup& kept = newMemberGroups[key];
    const bool changed = kept.own != value || kept.held != value;
    kept.own = value;
    kept.held = value;
    return changed;
}

bool LocalStore::newMemberHistoryJoined(const QByteArray& chatId, qint64 nowMs, bool newMember)
{
    const QString key = newMemberGroupKey(chatId);
    if (key.isEmpty() || nowMs <= 0) {
        return false;
    }
    NewMemberGroup& kept = newMemberGroups[key];
    const qint64 attemptSince = newMember ? nowMs : 0;
    const bool changed =
        kept.joinedAt != nowMs || kept.attemptSince != attemptSince || kept.attemptOver;
    kept.joinedAt = nowMs;
    kept.attemptSince = attemptSince;
    kept.attemptOver = false;
    return changed;
}

qint64 LocalStore::newMemberHistoryJoinedAt(const QByteArray& chatId) const
{
    return newMemberGroups.value(newMemberGroupKey(chatId)).joinedAt;
}

qint64 LocalStore::newMemberHistoryAttemptSince(const QByteArray& chatId) const
{
    const NewMemberGroup kept = newMemberGroups.value(newMemberGroupKey(chatId));
    return kept.attemptOver ? 0 : kept.attemptSince;
}

bool LocalStore::isNewMemberHistoryAttemptOver(const QByteArray& chatId) const
{
    return newMemberGroups.value(newMemberGroupKey(chatId)).attemptOver;
}

bool LocalStore::newMemberHistoryAttemptOver(const QByteArray& chatId)
{
    const auto found = newMemberGroups.find(newMemberGroupKey(chatId));
    if (found == newMemberGroups.end() || found->attemptSince <= 0 || found->attemptOver) {
        return false;
    }
    found->attemptOver = true;
    return true;
}

bool LocalStore::newMemberHistoryServed(const QByteArray& chatId, const QString& memberKey,
                                        qint64 nowMs)
{
    const QString key = newMemberGroupKey(chatId);
    const QString member = normalizedKey(memberKey);
    if (key.isEmpty() || !isPublicKey(member) || nowMs <= 0) {
        return false;
    }
    pruneNewMemberServes(nowMs);
    newMemberServes.append(nowMs);
    if (newMemberServes.size() > newMemberServeLimit) {
        newMemberServes.remove(0, newMemberServes.size() - newMemberServeLimit);
    }
    QHash<QString, qint64>& served = newMemberGroups[key].served;
    served.insert(hashedKey(member), nowMs);
    while (served.size() > newMemberServedLimit) {
        auto oldest = served.begin();
        for (auto it = served.begin(); it != served.end(); ++it) {
            if (it.value() < oldest.value()) {
                oldest = it;
            }
        }
        served.erase(oldest);
    }
    return true;
}

int LocalStore::newMemberHistoryServesWithin(qint64 nowMs, qint64 windowMs) const
{
    return static_cast<int>(std::count_if(
        newMemberServes.cbegin(), newMemberServes.cend(),
        [nowMs, windowMs](qint64 at) { return isWithin(at, nowMs, windowMs); }));
}

bool LocalStore::newMemberHistoryServedToday(const QByteArray& chatId, const QString& memberKey,
                                             qint64 nowMs) const
{
    const QString member = normalizedKey(memberKey);
    if (!isPublicKey(member)) {
        return false;
    }
    const qint64 at =
        newMemberGroups.value(newMemberGroupKey(chatId)).served.value(hashedKey(member));
    return isWithin(at, nowMs, newMemberDayMs);
}

void LocalStore::pruneNewMemberServes(qint64 nowMs)
{
    newMemberServes.erase(std::remove_if(newMemberServes.begin(), newMemberServes.end(),
                                         [nowMs](qint64 at) {
                                             return !isWithin(at, nowMs, newMemberDayMs);
                                         }),
                          newMemberServes.end());
    for (auto it = newMemberGroups.begin(); it != newMemberGroups.end();) {
        for (auto member = it->served.begin(); member != it->served.end();) {
            member = isWithin(member.value(), nowMs, newMemberDayMs) ? std::next(member)
                                                                      : it->served.erase(member);
        }
        it = it->isEmpty() ? newMemberGroups.erase(it) : std::next(it);
    }
}

bool LocalStore::isNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& msgId) const
{
    if (msgId.size() != newMemberIdBytes) {
        return false;
    }
    const auto found = newMemberGroups.constFind(newMemberGroupKey(chatId));
    return found != newMemberGroups.constEnd()
           && found->previews.contains(QString::fromLatin1(msgId.toHex()));
}

bool LocalStore::markNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& msgId)
{
    const QString key = newMemberGroupKey(chatId);
    if (key.isEmpty() || msgId.size() != newMemberIdBytes) {
        return false;
    }
    const QString id = QString::fromLatin1(msgId.toHex());
    QStringList& previews = newMemberGroups[key].previews;
    if (previews.contains(id)) {
        return false;
    }
    previews.append(id);
    while (previews.size() > newMemberPreviewLimit) {
        previews.removeFirst();
    }
    return true;
}

bool LocalStore::unmarkNewMemberHistoryPreview(const QByteArray& chatId, const QByteArray& msgId)
{
    const auto found = newMemberGroups.find(newMemberGroupKey(chatId));
    if (msgId.size() != newMemberIdBytes || found == newMemberGroups.end()
        || !found->previews.removeOne(QString::fromLatin1(msgId.toHex()))) {
        return false;
    }
    if (found->isEmpty()) {
        newMemberGroups.erase(found);
    }
    return true;
}

bool LocalStore::forgetNewMemberHistory(const QByteArray& chatId)
{
    const QString key = newMemberGroupKey(chatId);
    return !key.isEmpty() && newMemberGroups.remove(key) > 0;
}

GroupHiddenList::State LocalStore::groupHiddenListHeld(const QByteArray& chatId) const
{
    if (Community::isCommunity(chatId)) {
        return GroupHiddenList::State();
    }
    return hiddenLists.value(newMemberGroupKey(chatId));
}

bool LocalStore::holdGroupHiddenList(const QByteArray& chatId, const GroupHiddenList::State& state)
{
    const QString key = newMemberGroupKey(chatId);
    if (key.isEmpty() || Community::isCommunity(chatId) || state.isEmpty()
        || hiddenLists.value(key) == state) {
        return false;
    }
    hiddenLists.insert(key, state);
    return true;
}

bool LocalStore::forgetGroupHiddenList(const QByteArray& chatId)
{
    const QString key = newMemberGroupKey(chatId);
    return !key.isEmpty() && hiddenLists.remove(key) > 0;
}

GroupModeration::Store LocalStore::groupModerationHeld(const QByteArray& chatId) const
{
    return moderations.value(newMemberGroupKey(chatId));
}

bool LocalStore::holdGroupModeration(const QByteArray& chatId, const GroupModeration::Store& held)
{
    const QString key = newMemberGroupKey(chatId);
    if (key.isEmpty()) {
        return false;
    }
    if (held.count() == 0) {
        moderations.remove(key);
    } else {
        moderations.insert(key, held);
    }
    return true;
}

bool LocalStore::forgetGroupModeration(const QByteArray& chatId)
{
    const QString key = newMemberGroupKey(chatId);
    return !key.isEmpty() && moderations.remove(key) > 0;
}

bool LocalStore::isCirclePlayed(const QByteArray& fileId) const
{
    return fileId.size() == 32 && playedCircleSet.contains(QString::fromLatin1(fileId.toHex()));
}

bool LocalStore::markCirclePlayed(const QByteArray& fileId)
{
    if (fileId.size() != 32) {
        return false;
    }
    const QString id = QString::fromLatin1(fileId.toHex());
    if (playedCircleSet.contains(id)) {
        return false;
    }
    playedCircles.append(id);
    playedCircleSet.insert(id);
    while (playedCircles.size() > playedCircleLimit) {
        playedCircleSet.remove(playedCircles.takeFirst());
    }
    return true;
}

} // namespace Air
