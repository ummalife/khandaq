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

#include "airinvitemembers.h"

#include "src/model/air/airgroup.h"

namespace Air {

namespace {
constexpr char magic1 = 'K';
constexpr char magic2 = 'Q';
constexpr char packetVersion = 0x01;
constexpr int idSize = 32;
constexpr int whyAt = 4;
constexpr int chatIdAt = whyAt + 1;
constexpr int keyAt = chatIdAt + idSize;

/** The key of a pair: the contact's 32 bytes, then the group's. */
QByteArray pairKey(const QByteArray& contactKey, const QByteArray& chatId)
{
    return contactKey + chatId;
}
} // namespace

QByteArray groupKeyPacket(GroupKeyReason why, const QByteArray& chatId,
                          const QByteArray& memberKey)
{
    if (chatId.size() != idSize || memberKey.size() != idSize) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(static_cast<int>(groupKeyPacketSize));
    packet.append(static_cast<char>(groupKeyPacketId));
    packet.append(magic1);
    packet.append(magic2);
    packet.append(packetVersion);
    packet.append(static_cast<char>(why));
    packet.append(chatId);
    packet.append(memberKey);
    return packet;
}

bool readGroupKeyPacket(const QByteArray& packet,
                        const std::function<QByteArray(const QByteArray& chatId)>& selfKeyIn,
                        GroupKeyTold* told)
{
    if (!told || packet.size() != static_cast<int>(groupKeyPacketSize)
        || static_cast<uint8_t>(packet.at(0)) != groupKeyPacketId) {
        return false;
    }
    // A later version comes with rules of its own: one we do not know is dropped.
    if (packet.at(1) != magic1 || packet.at(2) != magic2 || packet.at(3) != packetVersion) {
        return false;
    }
    const uint8_t why = static_cast<uint8_t>(packet.at(whyAt));
    if (why != static_cast<uint8_t>(GroupKeyReason::Joined)
        && why != static_cast<uint8_t>(GroupKeyReason::AlreadyMember)) {
        return false;
    }
    const QByteArray chatId = packet.mid(chatIdAt, idSize);
    const QByteArray selfKey = selfKeyIn ? selfKeyIn(chatId) : QByteArray();
    if (selfKey.size() != idSize) {
        return false;
    }
    // Nobody is told they are us.
    const QByteArray memberKey = packet.mid(keyAt, idSize);
    if (memberKey == selfKey) {
        return false;
    }
    told->why = static_cast<GroupKeyReason>(why);
    told->chatId = chatId;
    told->memberKey = memberKey;
    return true;
}

bool isGroupKeyPacket(const uint8_t* data, size_t length)
{
    return data && length > 0 && data[0] == groupKeyPacketId;
}

ContactGroupTimes::ContactGroupTimes(qint64 windowMs)
    : window{windowMs}
{
}

void ContactGroupTimes::note(const QByteArray& contactKey, const QByteArray& chatId, qint64 nowMs)
{
    for (auto it = times.begin(); it != times.end();) {
        if (nowMs - it.value() >= window) {
            it = times.erase(it);
        } else {
            ++it;
        }
    }
    times.insert(pairKey(contactKey, chatId), nowMs);
}

bool ContactGroupTimes::within(const QByteArray& contactKey, const QByteArray& chatId,
                               qint64 nowMs) const
{
    const auto it = times.constFind(pairKey(contactKey, chatId));
    return it != times.constEnd() && nowMs - it.value() < window;
}

bool RosterMembers::hasContact(const QString& contactKey, const QString& keptKey) const
{
    return (!keptKey.isEmpty() && memberKeys.contains(keptKey))
           || (!contactKey.isEmpty() && contactKeys.contains(contactKey));
}

RosterMembers rosterMembers(const QVector<GroupMember>& members,
                            const std::function<QString(const QString& memberKey)>& contactOf)
{
    RosterMembers roster;
    for (const GroupMember& member : members) {
        if (member.isSelf || member.publicKey.isEmpty()) {
            continue;
        }
        roster.memberKeys.insert(member.publicKey);
        const QString contact = contactOf ? contactOf(member.publicKey) : QString();
        if (!contact.isEmpty()) {
            roster.contactKeys.insert(contact);
        }
    }
    return roster;
}

} // namespace Air
