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

#include "bootstraphosts.h"

#include <QHostAddress>

#include <utility>

constexpr qint64 BootstrapHosts::refreshMs;

BootstrapHosts::BootstrapHosts(StartLookup startLookup_)
    : startLookup(std::move(startLookup_))
{
}

QString BootstrapHosts::literalOf(const QString& host, bool ipv6, qint64 nowMs)
{
    if (host.isEmpty() || !QHostAddress(host).isNull()) {
        return host;
    }
    QString literal;
    bool fresh = false;
    const auto known = found.constFind(host);
    if (known != found.constEnd()) {
        literal = (ipv6 ? known->ipv6 : known->ipv4).value(0);
        fresh = nowMs - known->atMs < refreshMs;
    }
    if (!fresh && !asking.contains(host)) {
        asking.insert(host, round);
        startLookup(host, round);
    }
    return literal;
}

bool BootstrapHosts::resolved(const QString& name, int ofRound,
                              const QList<QHostAddress>& addresses, qint64 nowMs)
{
    const auto asked = asking.find(name);
    if (asked == asking.end() || asked.value() != ofRound) {
        return false;
    }
    asking.erase(asked);
    if (ofRound == round) {
        Found result;
        result.atMs = nowMs;
        for (const QHostAddress& address : addresses) {
            if (address.protocol() == QAbstractSocket::IPv4Protocol) {
                result.ipv4.append(address.toString());
            } else if (address.protocol() == QAbstractSocket::IPv6Protocol) {
                result.ipv6.append(address.toString());
            }
        }
        // Nothing found is not kept: what an earlier lookup found stays, and the next pass asks.
        if (!result.ipv4.isEmpty() || !result.ipv6.isEmpty()) {
            news = news || !found.contains(name);
            found.insert(name, result);
        }
    }
    if (!asking.isEmpty() || !news) {
        return false;
    }
    news = false;
    return true;
}

void BootstrapHosts::forget()
{
    found.clear();
    news = false;
    ++round;
}
