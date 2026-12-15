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

#include "src/net/wakeservice.h"

#include "src/net/wakerelay.h"

#include <QDebug>

#include <algorithm>
#include <limits>

using Air::Wake::Meaning;

namespace {
/** W8: one wake started a second, at most two in flight, for the whole profile. */
constexpr qint64 startGapMs = 1000;
constexpr int maxInFlight = 2;
} // namespace

WakeService::WakeService(Source source_, std::unique_ptr<WakeRelay> relay_, QObject* parent)
    : QObject(parent)
    , source(std::move(source_))
    , relay(std::move(relay_))
{
    timer.setSingleShot(true);
    connect(&timer, &QTimer::timeout, this, &WakeService::check);
}

WakeService::~WakeService()
{
    // The wakes in flight go first, while the plan they answer to is still here.
    relay.reset();
}

void WakeService::setNodeOnline(bool online)
{
    plan.setNodeOnline(online);
    poke();
}

void WakeService::addressChanged(const QString& key)
{
    plan.addressChanged(key);
    poke();
}

void WakeService::forget(const QString& key)
{
    plan.forget(key);
    once.erase(std::remove_if(once.begin(), once.end(), [&key](const Once& o) { return o.key == key; }), once.end());
}

void WakeService::wakeOnce(const QString& key, std::function<Air::Wake::Preview()> preview)
{
    once.append(Once{key, std::move(preview), false});
    poke();
}

void WakeService::wakeForCall(const QString& key, std::function<Air::Wake::Preview()> preview)
{
    once.append(Once{key, std::move(preview), true});
    poke();
}

void WakeService::poke()
{
    if (checkQueued) {
        return;
    }
    checkQueued = true;
    QTimer::singleShot(0, this, &WakeService::check);
}

qint64 WakeService::armedForMs() const
{
    return armedAtMs;
}

void WakeService::arm(qint64 atMs, qint64 nowMs)
{
    armedAtMs = atMs;
    if (atMs < 0) {
        timer.stop();
        return;
    }
    const qint64 delay = qBound<qint64>(0, atMs - nowMs, std::numeric_limits<int>::max());
    timer.start(static_cast<int>(delay));
}

void WakeService::check()
{
    checkQueued = false;
    if (!relay) {
        return;
    }
    const qint64 now = source.nowMs();
    if (relay->inFlight() >= maxInFlight) {
        // An answer checks again.
        arm(-1, now);
        return;
    }
    if (lastStartMs >= 0 && now - lastStartMs < startGapMs && now >= lastStartMs) {
        arm(lastStartMs + startGapMs, now);
        return;
    }
    const QVector<Air::Wake::Plan::Facts> facts = source.facts(now);
    if (startOnce(now, facts)) {
        arm(now + startGapMs, now);
        return;
    }
    const QString key = plan.next(now, facts);
    if (key.isEmpty()) {
        arm(plan.nextCheckMs(now, facts), now);
        return;
    }
    lastStartMs = now;
    Air::Wake::Address address;
    const bool held = source.address(key, &address);
    const Air::Wake::Preview preview = held && source.preview ? source.preview(key) : Air::Wake::Preview();
    const bool sent = held
                      && relay->send(address, source.sender(), preview,
                                     [this, key](int status, QNetworkReply::NetworkError) { answered(key, status); });
    if (!sent) {
        plan.answered(key, Meaning::None, now);
        qInfo() << (held ? "Wake: not sent, the proxy in the settings has no address or port"
                         : "Wake: not sent, the address is gone");
    }
    // The next contact due goes a second later (W8).
    arm(now + startGapMs, now);
}

bool WakeService::startOnce(qint64 nowMs, const QVector<Air::Wake::Plan::Facts>& facts)
{
    for (int i = 0; i < once.size();) {
        const QString key = once.at(i).key;
        const auto fact = std::find_if(facts.cbegin(), facts.cend(),
                                       [&key](const Air::Wake::Plan::Facts& f) { return f.key == key; });
        if (fact != facts.cend() && plan.inFlight(key)) {
            // One wake of a contact in flight at a time (W8): this one goes after its answer.
            ++i;
            continue;
        }
        const Once pending = once.takeAt(i);
        // A call's goes to someone online too (W10); the others not.
        if (fact == facts.cend() || (fact->online && !pending.evenOnline)
            || !plan.mayWakeOutsideThePlan(*fact, nowMs)) {
            continue;
        }
        Air::Wake::Address address;
        if (!source.address(key, &address)) {
            continue;
        }
        plan.beginWakeOutsideThePlan(key);
        lastStartMs = nowMs;
        const Air::Wake::Preview preview = pending.preview ? pending.preview() : Air::Wake::Preview();
        if (!relay->send(address, source.sender(), preview,
                         [this, key](int status, QNetworkReply::NetworkError) { answered(key, status); })) {
            plan.answered(key, Meaning::None, nowMs);
            qInfo() << "Wake: not sent, the proxy in the settings has no address or port";
        }
        return true;
    }
    return false;
}

void WakeService::answered(const QString& key, int status)
{
    const qint64 now = source.nowMs();
    const Meaning meaning = Air::Wake::meaningOf(status);
    plan.answered(key, meaning, now);
    // Only what came back: never the contact, the address, the signature or the secret.
    switch (meaning) {
    case Meaning::Through:
        qInfo() << "Wake: went," << status;
        emit wakeWent(key);
        break;
    case Meaning::ProfileBackoff:
        qWarning() << "Wake: the relay refused our signature," << status << "- every wake waits"
                   << (plan.profileBlockedUntil() - now) / 1000 << "s";
        break;
    case Meaning::Dead:
        qInfo() << "Wake: the relay does not know an address," << status << "- it waits for a new one";
        emit addressDead(key);
        break;
    case Meaning::AddressBackoff:
        qInfo() << "Wake: too many," << status << "- this address waits";
        break;
    case Meaning::Used:
        qInfo() << "Wake: refused," << status;
        break;
    case Meaning::None:
        qInfo() << "Wake: no answer";
        break;
    }
    poke();
}
