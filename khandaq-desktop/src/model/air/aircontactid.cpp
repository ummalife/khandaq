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

#include "aircontactid.h"

#include "src/model/air/airmodel.h"

#include <QString>

namespace Air {

namespace {
constexpr char magic1 = 'K';
constexpr char magic2 = 'Q';
constexpr char packetVersion = 0x01;
constexpr int keySize = 32;

/** 38 bytes whose last two are the check toxcore puts there. */
bool addressHolds(const QByteArray& address)
{
    return address.size() == static_cast<int>(contactIdAddressSize)
           && toxIdCheckMatches(QString::fromLatin1(address.toHex().toUpper()));
}
} // namespace

QByteArray contactIdPacket(const QByteArray& address)
{
    if (!addressHolds(address)) {
        return QByteArray();
    }
    QByteArray packet;
    packet.reserve(static_cast<int>(contactIdPacketSize));
    packet.append(static_cast<char>(contactIdPacketId));
    packet.append(magic1);
    packet.append(magic2);
    packet.append(packetVersion);
    packet.append(address);
    return packet;
}

bool readContactIdPacket(const QByteArray& packet, const QByteArray& contactKey,
                         QByteArray* address)
{
    if (!address || packet.size() != static_cast<int>(contactIdPacketSize)
        || static_cast<uint8_t>(packet.at(0)) != contactIdPacketId || packet.at(1) != magic1
        || packet.at(2) != magic2 || packet.at(3) != packetVersion) {
        return false;
    }
    const QByteArray sent = packet.mid(4);
    // The key in it is the sender's own: a contact cannot hand us someone else's ID as theirs.
    if (!addressHolds(sent) || contactKey.size() != keySize || sent.left(keySize) != contactKey) {
        return false;
    }
    *address = sent;
    return true;
}

bool isContactIdPacket(const uint8_t* data, size_t length)
{
    return data && length > 0 && data[0] == contactIdPacketId;
}

bool ConnectionStarts::changed(const QByteArray& contactKey, bool online)
{
    if (!online) {
        connected.remove(contactKey);
        return false;
    }
    if (contactKey.isEmpty() || connected.contains(contactKey)) {
        return false;
    }
    connected.insert(contactKey);
    return true;
}

void ConnectionStarts::forget(const QByteArray& contactKey)
{
    connected.remove(contactKey);
}

} // namespace Air
