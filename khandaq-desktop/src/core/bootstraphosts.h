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

#include <QHash>
#include <QList>
#include <QString>
#include <QStringList>

#include <functional>

class QHostAddress;

/**
 * KHANDAQ (28.11.2026, rule 8, review of desktop wave 1): the names of a user's node list, looked
 * up off the tox thread, so toxcore never asks DNS there. A pass takes the addresses found so far
 * and asks for the rest, which a later pass takes: it never waits.
 *
 * - What a lookup found stands for its name for refreshMs, and after it until the next lookup
 *   finds something.
 * - A lookup that found nothing is not kept: the next pass asks again.
 * - A change of network forgets every result: there a name may stand for other addresses, or
 *   resolve where it did not. A lookup still on its way is not asked again for it, however often
 *   the network changes, and what it finds is dropped, as it was asked of the network before.
 */
class BootstrapHosts
{
public:
    /** A name is looked up again after this long. */
    static constexpr qint64 refreshMs = 10 * 60 * 1000;

    /** Starts a lookup of the name, of the given round; its end comes to resolved(). */
    using StartLookup = std::function<void(const QString& name, int round)>;

    explicit BootstrapHosts(StartLookup startLookup);

    /**
     * The IP literal of the family a host of the node list stands for, at nowMs of a monotonic
     * clock: the host itself when it is one; for a name, what a lookup found, and nothing until
     * one did. A name not found yet, or due again, is looked up unless a lookup is on its way.
     */
    QString literalOf(const QString& host, bool ipv6, qint64 nowMs);
    /**
     * A lookup of the round ended with these addresses, none when it failed. True when it was the
     * last one on its way and a name found addresses it had none for: a pass then takes them.
     */
    bool resolved(const QString& name, int round, const QList<QHostAddress>& addresses,
                  qint64 nowMs);
    /** A change of network: every result goes. */
    void forget();

private:
    struct Found
    {
        QStringList ipv4;
        QStringList ipv6;
        qint64 atMs = 0;
    };

    StartLookup startLookup;
    QHash<QString, Found> found;
    /** The lookups on their way, by name, with the round each was asked in. */
    QHash<QString, int> asking;
    /** Counts the changes of network. */
    int round = 0;
    /** A name found addresses since a pass last took them. */
    bool news = false;
};
