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
#include <QHash>
#include <QString>
#include <QVector>

#include <cstddef>
#include <cstdint>

namespace Air {
namespace MemberProof {

/**
 * KHANDAQ (SEC-08, GRP-21, docs/DESIGN-group-member-proof.md): a member of a group is shown as a
 * contact only once that contact confirms, over their own friend connection, that the member's key
 * in the group is theirs. The ID in an offer or an accept of the group exchange is only what its
 * sender says it is: it makes a claim, and the contact's yes makes the claim a link.
 *
 * The question and its answers are three more kinds of the friend's lossless packet 162, 37 bytes:
 *
 *     A2 | 4B 51 ("KQ") | 01 | why: 03 question, 04 yes, 05 no | subject (32)
 *
 * The subject is SHA-256 over "KQ member proof 1", the chat id of the group and the member's key in
 * it (32 bytes each), so a contact who is not that member learns nothing of the group.
 */
constexpr uint8_t packetId = 162;
constexpr size_t packetSize = 4 + 1 + 32;
constexpr int subjectSize = 32;
/** A claim waits this long for the answer of its contact, with an accept of it that waits. */
constexpr qint64 claimKeepMs = 30LL * 24 * 60 * 60 * 1000;
/** A claim a contact denied makes no new question about the same member for a day. */
constexpr qint64 quietMs = 24LL * 60 * 60 * 1000;
/** At most answerLimit answers to one contact in any answerWindowMs. */
constexpr qint64 answerWindowMs = 60 * 1000;
constexpr int answerLimit = 30;

enum class Why : uint8_t
{
    Question = 0x03,
    Yes = 0x04,
    No = 0x05,
};

/** The subject of a question; empty bytes for a chat id or a key not of 32 bytes. */
QByteArray subject(const QByteArray& chatId, const QByteArray& memberKey);
/** The packet of why with the subject; empty bytes for a subject not of 32 bytes. */
QByteArray packet(Why why, const QByteArray& subject);
/**
 * Reads a question or an answer. False, and nothing read, for any length but 37, another id,
 * magic or version, or why other than 03, 04 and 05: a packet 162 of why 01 or 02 is the older
 * contract's (Air::readGroupKeyPacket).
 */
bool read(const QByteArray& packet, Why* why, QByteArray* subject);

/** A group toxcore holds for us: its chat id, and our keys in it, the one we have now first. */
struct HeldGroup
{
    QByteArray chatId;
    QVector<QByteArray> ownKeys;
};

/** The answer to a question (section 5): yes when the subject is of a group held and a key of ours. */
bool answersYes(const QByteArray& subject, const QVector<HeldGroup>& groups);

/** One event of the exchange (section 3). */
enum class Event
{
    /** An offer of a member. */
    Offer,
    /** Accept on the request card of a member's offer. */
    CardAccept,
    /** An accept of a member. */
    Accept,
    /** A Tox request with the marker of an offer. */
    Request,
};

/** What an event makes the client do (section 3); all false: nothing. */
struct ClaimActions
{
    /** The request card "From the group". */
    bool card = false;
    /** An ordinary request, without the marker. */
    bool plainRequest = false;
    /** The accept to the member now. */
    bool acceptNow = false;
    /** Our request to the ID of the claim, with the marker. */
    bool request = false;
    /** The contact added without a request (tox_friend_add_norequest). */
    bool addContact = false;
    /** Our offer to the member is done. */
    bool takeOffer = false;
    /** A claim is kept. */
    bool claim = false;
    /** Its accept waits for the proof. */
    bool acceptWaits = false;
    /** The exchange made its contact. */
    bool madeByExchange = false;
    /** The question goes to the contact. */
    bool ask = false;
    /** The ID of the packet is kept as the contact's. */
    bool keepId = false;
    /** The ID of the packet fills a claim or a link of that member and contact without one. */
    bool fillId = false;
};

/**
 * contact: the key named is a contact now; linked: the member is linked to that key already;
 * offerMatches: our pending offer to that member with that nonce (an accept, a request);
 * claimWithoutId: a claim or a link of that member and that key has no ID (an accept with no
 * offer).
 */
ClaimActions onClaim(Event event, bool contact, bool linked, bool offerMatches,
                     bool claimWithoutId);

/** What the answer of a contact to the question about a claim makes the client do (section 4). */
struct AnswerActions
{
    /** The claim is a link. */
    bool link = false;
    /** The ID of the claim is kept as the contact's. */
    bool keepId = false;
    /** The accept that waited goes now. */
    bool acceptNow = false;
    /** The accept waits on, for the member to be online in the group. */
    bool acceptStillWaits = false;
    /** The claim goes. */
    bool drop = false;
    /** The contact the exchange made goes (Remove contact). */
    bool removeContact = false;
    /** A day without questions about that member and contact starts. */
    bool quiet = false;
};

AnswerActions onAnswer(bool yes, bool acceptWaits, bool memberOnline, bool madeByExchange,
                       bool otherLinks, bool idKnown);

/** Whether the question about a claim goes now: online, once a connection, while not a link. */
bool mayAsk(bool online, bool askedThisConnection, bool linked);
/** Whether a new claim is kept: not within the quiet day of a no; deniedMsAgo < 0 for none. */
bool keptOnArrival(qint64 deniedMsAgo);

/**
 * Sections 6 and 8: whether the member's own page says that the member was linked to one of our
 * contacts and that the link comes back once that contact confirms it, without the contact's name
 * or photo: a record that is a claim kept before this contract (made at 0), no link. A claim made
 * since says nothing, an impostor's included (inbox #161, the decision of 15.12.2026).
 */
bool keptLine(bool exists, bool confirmed, qint64 sinceMs);

/** Whether a link makes a silent offer once our key in its group changed (section 7). */
struct Reoffer
{
    bool goes = false;
    /** Our key in the group kept with the link afterwards, upper case; empty for none. */
    QString keptSelfKeyAfter;
};

Reoffer reoffer(bool linked, bool contact, const QString& keptSelfKey, const QString& selfKeyNow);

/** At most answerLimit answers to one contact in any answerWindowMs (section 5). */
class AnswerGate
{
public:
    /** Whether a question of contact at nowMs, a steady clock, is answered; one answered counts. */
    bool admit(const QString& contact, qint64 nowMs);

private:
    /** The most contacts remembered; their windows are long over by then. */
    static constexpr int contactLimit = 1024;

    QHash<QString, QVector<qint64>> answered;
};

} // namespace MemberProof
} // namespace Air
