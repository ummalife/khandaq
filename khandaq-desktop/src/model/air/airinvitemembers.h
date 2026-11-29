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
#include <QSet>
#include <QString>
#include <QVector>

#include <cstddef>
#include <cstdint>
#include <functional>

namespace Air {

struct GroupMember;

/**
 * KHANDAQ (29.11.2026, inbox #70): a member of a group tells the contact who invited them their own
 * key in it (DESIGN-group-invite-members.md §2). toxcore makes a new key pair for every group, so
 * nothing else tells a client which member a contact is: the friend's lossless packet 162, 'K',
 * 'Q', the version 1, why, the chat id of the group (32 bytes) and the sender's key in it (32
 * bytes), 69 bytes exactly.
 */
constexpr uint8_t groupKeyPacketId = 162;
constexpr size_t groupKeyPacketSize = 4 + 1 + 32 + 32;
/** At most one packet to a contact about a group in this time; one toxcore refused is not noted. */
constexpr qint64 groupKeyRepeatMs = 60 * 1000;
/** Why 02 this soon after our invitation of that contact to that group says they are in it. */
constexpr qint64 groupKeyNoticeMs = 2 * 60 * 1000;

enum class GroupKeyReason : uint8_t
{
    /** We joined by the contact's invitation. */
    Joined = 0x01,
    /** We were in the group already when the contact's invitation came, and dropped it. */
    AlreadyMember = 0x02,
};

/** What a packet says, once read. */
struct GroupKeyTold
{
    GroupKeyReason why = GroupKeyReason::Joined;
    /** 32 bytes each: the chat id of the group, and the sender's key in it. */
    QByteArray chatId;
    QByteArray memberKey;
};

/** The packet; empty for a chat id or a key not of 32 bytes. */
QByteArray groupKeyPacket(GroupKeyReason why, const QByteArray& chatId,
                          const QByteArray& memberKey);
/**
 * Reads a packet that came from a contact into told. The first check of §2 that fails drops it, in
 * their order: the length, the magic and the version, why, a group we are in, and a key that is not
 * our own there; selfKeyIn gives our own key in the group of a chat id, nothing when we are not in
 * it, and is asked only once the first three checks held. False, and nothing read, for a packet
 * dropped.
 */
bool readGroupKeyPacket(const QByteArray& packet,
                        const std::function<QByteArray(const QByteArray& chatId)>& selfKeyIn,
                        GroupKeyTold* told);
/** Whether a friend's lossless packet has the id of the packet, whatever its shape. */
bool isGroupKeyPacket(const uint8_t* data, size_t length);

/**
 * When something last happened between a contact and a group, by the contact's key and the chat id,
 * which toxcore never gives to anyone else, unlike friend and group numbers: our key in the group
 * sent to them, or our invitation of them to it. Read on a monotonic clock, for windowMs.
 */
class ContactGroupTimes
{
public:
    explicit ContactGroupTimes(qint64 windowMs);
    /** Notes the pair at nowMs, and forgets what was noted windowMs or more before it. */
    void note(const QByteArray& contactKey, const QByteArray& chatId, qint64 nowMs);
    /** Whether the pair was noted less than windowMs before nowMs. */
    bool within(const QByteArray& contactKey, const QByteArray& chatId, qint64 nowMs) const;

private:
    qint64 window;
    QHash<QByteArray, qint64> times;
};

/**
 * The members a client lists in a group now (§3), online or offline: the dossier's roster, which
 * holds those toxcore lists and those this device knew (GroupMember::listed or not, inbox #50). By
 * their keys in the group, and the contacts the group exchange found among them
 * (LocalStore::MemberContact); 64 hexadecimal characters in upper case.
 */
struct RosterMembers
{
    QSet<QString> memberKeys;
    QSet<QString> contactKeys;

    /**
     * Whether the contact is in the group already, so that nobody invites them to it: the key they
     * told us they have in it (keptKey, packet 162) is a member's on the roster, or the exchange
     * found them among those on it. A kept key the roster has no more (they left, or were removed)
     * counts for nothing: the contact can be invited again.
     */
    bool hasContact(const QString& contactKey, const QString& keptKey) const;
};

/**
 * The roster of the members the dossier shows (with those this device knew, withKnownMembers), but
 * for us; contactOf names the contact the group exchange found a member to be, else nothing.
 */
RosterMembers rosterMembers(const QVector<GroupMember>& members,
                            const std::function<QString(const QString& memberKey)>& contactOf);

} // namespace Air
