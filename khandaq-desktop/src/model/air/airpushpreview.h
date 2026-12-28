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

#include <QByteArray>
#include <QSet>
#include <QString>
#include <QVector>

#include <functional>

namespace Air {
/**
 * KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): what a wake of the desktop says of the event that caused it, sealed for the
 * phone it wakes. The phone hands its contacts a key K of their own (packet 190/01); the preview is a compact JSON of the
 * event sealed with K (ChaCha20-Poly1305), and the relay, FCM and APNs carry it without a key that opens it. The desktop
 * is never woken itself: it takes the packets of its friends' phones (190/01 the key, 190/02 their place in groups,
 * 190/03 the groups that may wake them) and sends none. No network, no clock, no store here; the cases of the contract
 * hold every byte.
 */
namespace PushPreview {

/** The lossless packet of push previews: its id, then a subtype and a version. */
constexpr unsigned char packetId = 190;
constexpr unsigned char subtypeKey = 0x01;
constexpr unsigned char subtypePresence = 0x02;
constexpr unsigned char subtypeGroupWake = 0x03;
/** KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P1): 190/04, whether this client wakes a route address, in bit 0. */
constexpr unsigned char subtypeRouteAbility = 0x04;
constexpr unsigned char wakesRoute = 0x01;
constexpr unsigned char packetVersion = 0x01;
/** K, and the length of packet 190/01: the id, the subtype, the version and K. */
constexpr int keyBytes = 32;
constexpr int keyPacketBytes = 3 + keyBytes;
/** A group presence hash, and the most a packet 190/02 or 190/03 carries. */
constexpr int hashBytes = 16;
constexpr int maxHashes = 64;
/** The plaintext of a preview at most, and the sealed preview at most (the relay's limit). */
constexpr int maxPlaintextBytes = 900;
constexpr int maxPreviewChars = 1400;
/** How much of a text, of a reacted text and of a name a preview carries, in user-perceived characters. */
constexpr int textCharacters = 140;
constexpr int reactedTextCharacters = 80;
constexpr int nameCharacters = 48;
/** The relay's event id: 32 lowercase hex characters. */
constexpr int eventIdChars = 32;

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P1, P2): packet 190/04 of this client, its id first: BE 04 01, then bit 0 set,
 * as the desktop wakes the route addresses of its friends' phones. It has nothing to do with push, which the desktop
 * has none of.
 */
QByteArray routeAbilityPacket();

/** K of a whole packet 190/01 (its id included), or an empty array for any other length, subtype or version. */
QByteArray keyFromPacket(const QByteArray& packet);

/**
 * The hashes of a whole packet 190/02 or 190/03 (subtype), 16 bytes each, each once, in their order; false for a
 * malformed packet (another subtype or version, more than 64, a length that is not the count's), with hashes untouched.
 */
bool hashesFromPacket(const QByteArray& packet, unsigned char subtype, QVector<QByteArray>* hashes);

/** What one friend's phone gave the previews of its wakes, as the profile keeps it. */
struct FriendKept
{
    /** K of their 190/01, empty for none. */
    QByteArray key;
    /** The hashes of their 190/02 and of their 190/03. */
    QVector<QByteArray> presence;
    QVector<QByteArray> groupWake;
};

/**
 * Takes a whole packet 190 into what is kept of its sender: only when the sender is a friend. From anyone else (a
 * member of one of our groups who is no friend among them) it changes nothing, as a malformed packet or one of
 * another subtype does. True when something changed.
 */
bool take(const QByteArray& packet, bool fromFriend, FriendKept* kept);

/** SHA-256("khandaq group presence v1" || chat id || peer key)[0:16], or empty unless both are 32 bytes. */
QByteArray presenceHash(const QByteArray& chatId, const QByteArray& peerKey);

/** The event keys h (docs/PUSH_PREVIEWS.md, "Event key"): hex in upper case, as on both ends. */
QString textEventKey(const QString& msgV3Hash);
QString fileEventKey(const QString& fileId);
QString reactionEventKey(const QString& anchor, const QString& emoji);
QString groupTextEventKey(quint32 messageId, const QString& peerKey);
QString groupFileEventKey(const QString& fileHash);

/** The kind of a file by its name, by the one rule of every client (Air::fileKindOf): voice, video, photo or file. */
QString fileKind(const QString& fileName);

/** The first maxCharacters user-perceived characters of text, nothing added; a null text stays null. */
QString firstCharacters(const QString& text, int maxCharacters);

/** What a preview says. A null string is a field that is absent. */
struct Payload
{
    QString kind;
    QString body;
    QString reactedKind;
    QString emoji;
    QString senderName;
    QString groupName;
    QString groupId;
    QString groupPeerKey;
    qint64 ts = 0;
    QString eventKey;
    /** m: 1 when the woken member is mentioned; -1 when absent. */
    int mention = -1;
    /**
     * KHANDAQ (GRP-16, 28.12.2026): tid, the topic where the message stands on this device, 16
     * lowercase hexadecimal digits; tt, its title as this device holds it, its first 48 characters
     * (docs/DESIGN-group-topics.md 12.10). Both null in General.
     */
    QString topicId;
    QString topicTitle;

    /** A text to a contact: b its first 140 characters, h "t:" + its msgV3 hash when it has one. */
    static Payload text(const QString& text, const QString& msgV3Hash, const QString& senderName, qint64 ts);
    /** A file to a contact: b the name for kind file, nothing for voice, video and photo; h "f:" + its Tox file id. */
    static Payload file(const QString& fileName, const QString& fileId, const QString& senderName, qint64 ts);
    /** A reaction to a contact's message: rk, e, b the reacted text's first 80 characters for a text. */
    static Payload reaction(const QString& emoji, const QString& reactedKind, const QString& reactedText,
                            const QString& anchor, const QString& senderName, qint64 ts);
    /** A reaction to a message of a group: as reaction, with g and gid. */
    static Payload groupReaction(const QString& emoji, const QString& reactedKind, const QString& reactedText,
                                 const QString& anchor, const QString& groupName, const QString& groupId,
                                 const QString& senderName, qint64 ts);
    /** A group text that went: h "gt:" + its message id and the sender's key in the group. */
    static Payload groupText(const QString& text, quint32 messageId, const QString& senderPeerKey,
                             const QString& groupName, const QString& groupId, const QString& senderName, qint64 ts);
    /** A group text that waits on this computer: no h, gp the sender's key in the group. */
    static Payload waitingGroupText(const QString& text, const QString& senderPeerKey, const QString& groupName,
                                    const QString& groupId, const QString& senderName, qint64 ts);
    /** A group file: h "gf:" + its 32-byte hash. */
    static Payload groupFile(const QString& fileName, const QString& fileHash, const QString& groupName,
                             const QString& groupId, const QString& senderName, qint64 ts);
    /** KHANDAQ (NOT-03, WAKE.md W10): a call, who calls and when: no b, no h, no group fields. */
    static Payload call(const QString& senderName, qint64 ts);
    /**
     * KHANDAQ (GRP-16, rule 37): a message of the group that stands in topic, whose title this
     * device holds as title (null for none): tid and tt for the id of a topic, neither for General
     * or anything that is no such id (Air::GroupTopics::isTopicId).
     */
    void inTopic(const QString& topic, const QString& title);

    /** The compact JSON exactly as the contract writes it (the fields in its order, no spaces). */
    QByteArray serialize() const;
    /**
     * The JSON at most 900 bytes: tt goes whole first (KHANDAQ GRP-16, rule 39), then the body is
     * shortened, then the group's name, a whole character at a time, and a field with nothing left
     * goes; the sender's name is never cut (KHANDAQ NOT-03). Empty when it still does not fit.
     */
    QByteArray toJson();
};

/** What the wake of a contact for whom something waits shows: the newest thing (docs/PUSH_PREVIEWS.md). */
enum class Shows
{
    Nothing,
    Text,
    Call
};

/**
 * KHANDAQ (NOT-03, WAKE.md W1 and W10): the newest of our text that waits (ms, 0 for none) and Wait and call (ms since
 * it began, 0 for none): a text, or the call when it began after the text.
 */
Shows newestShows(qint64 textMs, qint64 callMs);

/** What one contact's phone told us of its groups: its 190/02 or its 190/03 hashes. */
struct Claims
{
    QString contact;
    QVector<QByteArray> hashes;
};

/** The one contact whose hashes hold hash; none when no contact or two claim it (one replayed the other's). */
QString onlyClaimant(const QVector<Claims>& claims, const QByteArray& hash);

/** A contact to wake for a message to a group, and their member there (32 bytes). */
struct GroupWakeTarget
{
    QString contact;
    QByteArray member;
};

/**
 * Who a message of ours to the group of chatId wakes (docs/PUSH_PREVIEWS.md, "Who is woken"): for each member key
 * known there, the contact who alone claims its presence hash in their 190/03 set, when the member is not connected
 * in the group and the contact can be woken (away, with a key and an address); each contact once, by key order of
 * the members.
 */
QVector<GroupWakeTarget> groupWakeTargets(const QByteArray& chatId, const QSet<QByteArray>& members,
                                          const QVector<Claims>& wakeSets,
                                          const std::function<bool(const QByteArray& member)>& memberConnected,
                                          const std::function<bool(const QString& contact)>& contactCanBeWoken);

/** base64url(0x01 || nonce || ciphertext || tag) with a fresh random nonce; empty when it cannot be made. */
QString seal(const QByteArray& key, const QByteArray& plaintext);
/** As seal with the nonce given (12 bytes), which only the cases of the contract do. */
QString seal(const QByteArray& key, const QByteArray& plaintext, const QByteArray& nonce);
/** The plaintext of a preview sealed with key, or an empty array for anything that does not open. */
QByteArray open(const QByteArray& key, const QString& preview);
/** pid = lowercase hex of HMAC-SHA256(K, "khandaq push event v1" || h), its first 32 characters; empty without both. */
QString eventId(const QByteArray& key, const QString& eventKey);
/** 32 random lowercase hex characters, the pid of an event without h. */
QString randomEventId();

} // namespace PushPreview
} // namespace Air
