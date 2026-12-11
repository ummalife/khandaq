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

#include "locktries.h"

#include "lockvault.h"

#include <QDataStream>
#include <QIODevice>

#include <sodium.h>

#include <algorithm>

namespace LockTries {

namespace {
const QByteArray recordMagic = QByteArrayLiteral("KHQTRIES");
const QByteArray copyMagic = QByteArrayLiteral("KHQTRYCP");
constexpr quint8 recordVersion = 1;
constexpr int macSize = 32;
constexpr int failedN = 5;

/** Ten waits of a step, by n: n 5 to 9; from 10 on, an hour each. */
qint64 waitOfStep(int n)
{
    switch (n) {
    case 5:
        return 30;
    case 6:
        return 60;
    case 7:
        return 300;
    case 8:
        return 900;
    case 9:
        return 1800;
    default:
        return longWait;
    }
}
} // namespace

qint64 stepWait(int n)
{
    return n < 5 ? 0 : waitOfStep(n);
}

Tries::Tries(bool eraseOn_)
    : eraseOn(eraseOn_)
{}

Attempt Tries::attempt(qint64 at, bool right)
{
    Attempt result;
    if (at < until) {
        // Refused before the PIN is even read: it counts for nothing.
        result.accepted = false;
        result.n = n;
        result.wait = until - at;
        return result;
    }
    result.accepted = true;
    if (right) {
        n = 0;
        until = 0;
        return result;
    }
    ++n;
    wrongTimes.append(at);
    while (wrongTimes.size() > keptWrongTimes) {
        wrongTimes.removeFirst();
    }
    int inWindow = 0;
    for (const qint64 when : wrongTimes) {
        if (at - when < budgetWindow) {
            ++inWindow;
        }
    }
    qint64 wait = stepWait(n);
    if (inWindow >= budgetTries) {
        wait = std::max(wait, longWait);
    }
    const bool erase = eraseOn && n >= eraseAfter;
    result.n = n;
    result.wait = wait;
    result.erase = erase;
    result.remaining = remaining();
    if (erase) {
        // Every space, the vault and the keys go; the counter starts again with the lock made next.
        n = 0;
        wrongTimes.clear();
        until = 0;
    } else {
        until = at + wait;
    }
    return result;
}

int Tries::remaining() const
{
    return (eraseOn && n >= remainingFrom && n < eraseAfter) ? eraseAfter - n : -1;
}

qint64 RunningClock::now(const QByteArray& bootId, qint64 mono)
{
    if (!hasBoot || bootId != boot || mono < monoBase) {
        hasBoot = true;
        boot = bootId;
        monoBase = mono;
        base = written;
    }
    return std::max(written, base + mono - monoBase);
}

qint64 RunningClock::write(const QByteArray& bootId, qint64 mono)
{
    written = now(bootId, mono);
    return written;
}

Lock::Lock(bool eraseOn)
    : tries(eraseOn)
{}

Attempt Lock::attempt(const QByteArray& boot, qint64 mono, qint64 wall, bool right)
{
    Q_UNUSED(wall)
    const qint64 at = clock.write(boot, mono);
    Attempt result = tries.attempt(at, right);
    result.running = at;
    return result;
}

qint64 Lock::show(const QByteArray& boot, qint64 mono, qint64 wall, qint64* running)
{
    Q_UNUSED(wall)
    const qint64 at = clock.write(boot, mono);
    if (running) {
        *running = at;
    }
    return std::max<qint64>(0, tries.until - at);
}

const QVector<int>& autolockIntervals()
{
    static const QVector<int> intervals{0, 60, 300, 900, 1800, 3600};
    return intervals;
}

bool autolockDue(int interval, qint64 leftWall, bool leftMonoKnown, qint64 leftMono, qint64 nowWall,
                 bool nowMonoKnown, qint64 nowMono, bool screenOff, bool lockAtScreenOff)
{
    if (!autolockIntervals().contains(interval) || !leftMonoKnown || !nowMonoKnown) {
        return true;
    }
    if (screenOff && lockAtScreenOff) {
        return true;
    }
    return nowMono - leftMono >= interval || nowWall - leftWall >= interval;
}

QByteArray serialize(const Lock& lock, const QByteArray& key)
{
    QByteArray body;
    {
        QDataStream out(&body, QIODevice::WriteOnly);
        out.setVersion(QDataStream::Qt_5_0);
        out.writeRawData(recordMagic.constData(), recordMagic.size());
        out << recordVersion << static_cast<qint32>(lock.tries.n) << lock.tries.until
            << static_cast<qint32>(lock.tries.wrongTimes.size());
        for (const qint64 when : lock.tries.wrongTimes) {
            out << when;
        }
        out << lock.clock.hasBoot << lock.clock.boot << lock.clock.monoBase << lock.clock.base << lock.clock.written;
    }
    const LockVault::SecretKey mac = LockVault::hmacSha256(key, reinterpret_cast<const unsigned char*>(body.constData()),
                                                           static_cast<std::size_t>(body.size()));
    return body + mac.toByteArray();
}

bool deserialize(const QByteArray& bytes, const QByteArray& key, Lock& lock)
{
    if (bytes.size() <= recordMagic.size() + macSize || !bytes.startsWith(recordMagic)) {
        return false;
    }
    const QByteArray body = bytes.left(bytes.size() - macSize);
    const QByteArray stored = bytes.right(macSize);
    const QByteArray mac = LockVault::hmacSha256(key, reinterpret_cast<const unsigned char*>(body.constData()),
                                                 static_cast<std::size_t>(body.size()))
                               .toByteArray();
    if (sodium_memcmp(mac.constData(), stored.constData(), macSize) != 0) {
        return false;
    }
    QDataStream in(body.mid(recordMagic.size()));
    in.setVersion(QDataStream::Qt_5_0);
    quint8 version = 0;
    qint32 n = 0;
    qint64 until = 0;
    qint32 count = 0;
    in >> version >> n >> until >> count;
    if (version != recordVersion || n < 0 || count < 0 || count > keptWrongTimes) {
        return false;
    }
    QVector<qint64> wrongTimes;
    for (qint32 i = 0; i < count; ++i) {
        qint64 when = 0;
        in >> when;
        wrongTimes.append(when);
    }
    RunningClock clock;
    in >> clock.hasBoot >> clock.boot >> clock.monoBase >> clock.base >> clock.written;
    if (in.status() != QDataStream::Ok || !in.atEnd()) {
        return false;
    }
    lock.tries.n = n;
    lock.tries.until = until;
    lock.tries.wrongTimes = wrongTimes;
    lock.clock = clock;
    return true;
}

Lock failedRecord(bool eraseOn)
{
    Lock lock(eraseOn);
    lock.tries.n = failedN;
    return lock;
}

QByteArray copyBytes(const Lock& lock)
{
    QByteArray bytes;
    QDataStream out(&bytes, QIODevice::WriteOnly);
    out.setVersion(QDataStream::Qt_5_0);
    out.writeRawData(copyMagic.constData(), copyMagic.size());
    out << static_cast<qint32>(lock.tries.n) << lock.tries.until << lock.clock.written;
    return bytes;
}

bool takeCopy(const QByteArray& copy, Lock& lock, bool recordRead)
{
    if (!copy.startsWith(copyMagic)) {
        return false;
    }
    QDataStream in(copy.mid(copyMagic.size()));
    in.setVersion(QDataStream::Qt_5_0);
    qint32 n = 0;
    qint64 until = 0;
    qint64 written = 0;
    in >> n >> until >> written;
    if (in.status() != QDataStream::Ok || !in.atEnd() || n < 0) {
        return false;
    }
    lock.tries.n = std::max(lock.tries.n, static_cast<int>(n));
    lock.tries.until = std::max(lock.tries.until, until);
    lock.clock.written = recordRead ? std::min(lock.clock.written, written) : written;
    return true;
}

} // namespace LockTries
