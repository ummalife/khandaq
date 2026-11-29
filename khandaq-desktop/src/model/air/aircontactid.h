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

#include <cstddef>
#include <cstdint>

namespace Air {

/**
 * KHANDAQ (29.11.2026): our whole Tox ID to a contact (DESIGN-contact-ids.md §1), so that they
 * know it and Copy on us puts all of it: the friend's lossless packet 161, 'K', 'Q', the version
 * 1, then the 38 bytes of tox_self_get_address (the key 32, the antispam 4, the check 2), 42 bytes
 * exactly. toxcore keeps no antispam of a contact, so nothing else tells a client a contact's ID.
 */
constexpr uint8_t contactIdPacketId = 161;
constexpr size_t contactIdAddressSize = 38;
constexpr size_t contactIdPacketSize = 4 + contactIdAddressSize;

/** The packet of address, 38 bytes whose check holds; empty for anything else. */
QByteArray contactIdPacket(const QByteArray& address);
/**
 * Reads a packet that came from the contact whose key is contactKey (32 bytes) into address.
 * False, and nothing read, for any other length, id, magic or version, an address whose check
 * fails, and one whose first 32 bytes are not contactKey.
 */
bool readContactIdPacket(const QByteArray& packet, const QByteArray& contactKey,
                         QByteArray* address);
/** Whether a friend's lossless packet has the id of the packet, whatever its shape. */
bool isContactIdPacket(const uint8_t* data, size_t length);

/**
 * When our ID goes to a contact on their connection: once per connection, at the change from none
 * to TCP or UDP. A change between TCP and UDP is the same connection. Contacts are told apart by
 * their keys, which, unlike friend numbers, toxcore never gives to someone else.
 */
class ConnectionStarts
{
public:
    /** The contact's connection changed to online or none: true when a connection starts. */
    bool changed(const QByteArray& contactKey, bool online);
    /** The contact was removed while connected: their next connection is a new one. */
    void forget(const QByteArray& contactKey);

private:
    QSet<QByteArray> connected;
};

} // namespace Air
