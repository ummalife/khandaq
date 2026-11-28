/*
    Copyright © 2017-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "toxpk.h"

#include <QString>
#include <vector>

struct DhtServer
{
    /**
     * KHANDAQ (28.11.2026): the tier of the node list (docs/NETWORK.md, "Bootstrap list, tiers and
     * the fast set"), which is also the order the nodes are tried in.
     */
    enum class Tier
    {
        /** The address block is registered in Russia. */
        Ru,
        /** A network that is not large hosting; also every node of a list that names no tier. */
        Other,
        /** A large hosting network, which Russian filtering is reported to stall. */
        Hosting,
    };

    bool statusUdp;
    bool statusTcp;
    QString ipv4;
    QString ipv6;
    QString maintainer;
    ToxPk publicKey;
    quint16 udpPort;
    std::vector<uint16_t> tcpPorts;
    Tier tier = Tier::Other;
    /** The autonomous system the node is in; 0 when the list names none. */
    quint32 asn = 0;
    /** One of the fast set: the first candidates of every bootstrap pass. */
    bool fast = false;

    /** How the node list spells a tier: "ru", "other" or "hosting". */
    static QString tierName(Tier tier);
    /** The tier the node list names; Other for a name it does not know, or none. */
    static Tier tierFromName(const QString& name);

    bool operator==(const DhtServer& other) const;
    bool operator!=(const DhtServer& other) const;
};
