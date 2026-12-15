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

#include "src/model/air/airwake.h"

#include <QObject>
#include <QString>
#include <QTimer>
#include <QVector>

#include <functional>
#include <memory>

class WakeRelay;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 3): wakes the phones of the contacts of one profile who are offline while
 * something of ours waits for them. It asks what waits, who is online and their addresses at each check
 * (Source), checks when something changes (poke) and when the schedule says, starts at most one wake a second with
 * at most two in flight (W8), and runs no timer while nothing is due. Its log says only what came back.
 */
class WakeService : public QObject
{
    Q_OBJECT

public:
    struct Source
    {
        /** The facts of every contact with an address, now. */
        std::function<QVector<Air::Wake::Plan::Facts>(qint64 nowMs)> facts;
        /** The address of a contact, read again from where it is kept; false when it has none. */
        std::function<bool(const QString& key, Air::Wake::Address* out)> address;
        /** Our own public key, as the phones send it. */
        std::function<QString()> sender;
        /** Milliseconds since 1970. */
        std::function<qint64()> nowMs;
        /**
         * The preview a wake of the plan to the contact carries (docs/PUSH_PREVIEWS.md), made when it goes: of the
         * newest text that waits for them, none for Wait and call. Unset or empty: none.
         */
        std::function<Air::Wake::Preview(const QString& key)> preview;
    };

    WakeService(Source source, std::unique_ptr<WakeRelay> relay, QObject* parent = nullptr);
    ~WakeService() override;

    void setNodeOnline(bool online);
    /** A new address of the contact came. */
    void addressChanged(const QString& key);
    /** The contact is gone. */
    void forget(const QString& key);
    /** Something a wake depends on changed: one check soon for any number of these. */
    void poke();
    /**
     * One wake outside the plan (a reaction, a group's message, a file that waits), preview made when it goes. It goes
     * as W8 lets it, after the wake of the contact in flight if there is one; it is dropped when it cannot go then (our
     * node offline, no usable address, a backoff or a wait after no answer: W2, W3, W7) or the contact is online.
     */
    void wakeOnce(const QString& key, std::function<Air::Wake::Preview()> preview);
    /**
     * KHANDAQ (NOT-03, docs/WAKE.md W10): the one wake of a call that starts to the contact while they are online:
     * as wakeOnce, but their being online does not drop it, since their phone may sleep while its link lasts.
     */
    void wakeForCall(const QString& key, std::function<Air::Wake::Preview()> preview);

    /** When the next check is armed (ms since 1970), -1 for none: for the tests. */
    qint64 armedForMs() const;

signals:
    /** The relay does not know the contact's address any more (404, 410, 400): it is dead until a new one. */
    void addressDead(const QString& key);
    /** A wake to the contact got through. */
    void wakeWent(const QString& key);

private:
    struct Once
    {
        QString key;
        std::function<Air::Wake::Preview()> preview;
        /** A call's (W10): goes to someone online too. Set by each constructor (an aggregate, as C++11 wants). */
        bool evenOnline;
    };

    void check();
    bool startOnce(qint64 nowMs, const QVector<Air::Wake::Plan::Facts>& facts);
    void arm(qint64 atMs, qint64 nowMs);
    void answered(const QString& key, int status);

    Source source;
    std::unique_ptr<WakeRelay> relay;
    Air::Wake::Plan plan;
    QTimer timer;
    qint64 armedAtMs = -1;
    qint64 lastStartMs = -1;
    bool checkQueued = false;
    QVector<Once> once;
};
