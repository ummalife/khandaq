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

#include "airautodeletepeople.h"

#include <QDebug>

#include <algorithm>
#include <limits>

namespace {
/** At most this many messages go in one sweep; the next sweep follows at once. */
constexpr int sweepMost = 200;
/** A sweep never waits longer than this: the clock of the system may jump. */
constexpr qint64 longestWaitMs = 60 * 60 * 1000;

QByteArray pendingKey(int kind, const QByteArray& anchor)
{
    return QByteArray(1, static_cast<char>(kind)) + anchor;
}
} // namespace

namespace Air {
namespace AutoDelete {

constexpr int People::pendingMost;

Store::~Store() = default;

People::People(Store& store_, const QString& selfKey_, Hooks hooks_, QObject* parent)
    : QObject(parent)
    , store{store_}
    , selfKey{selfKey_.toUpper()}
    , hooks{std::move(hooks_)}
{
    sweeper.setSingleShot(true);
    connect(&sweeper, &QTimer::timeout, this, [this] {
        plannedAt = 0;
        sweep();
    });
}

bool People::personChat(const QString& chat)
{
    // A person's key: 64 hexadecimal characters. Saved Messages and the system rows have none.
    if (chat.size() != 64) {
        return false;
    }
    for (const QChar c : chat) {
        if (!c.isDigit() && !(c >= QLatin1Char('A') && c <= QLatin1Char('F'))
            && !(c >= QLatin1Char('a') && c <= QLatin1Char('f'))) {
            return false;
        }
    }
    return true;
}

bool People::meKeyLower(const QString& chat) const
{
    // Byte by byte, as the hexadecimal digits in one case order the bytes.
    return selfKey < chat.toUpper();
}

void People::start()
{
    const QHash<QString, Held> keptTimers = store.timers();
    const QVector<End> keptEnds = store.ends();
    {
        QMutexLocker locked(&lock);
        timers = keptTimers;
        endsByEntry.clear();
        for (const End& end : keptEnds) {
            endsByEntry.insert(end.entry, end);
        }
    }
    sweep();
}

Held People::held(const QString& chat) const
{
    return timers.value(chat.toUpper());
}

void People::save(const QString& chat, const Held& held)
{
    {
        QMutexLocker locked(&lock);
        timers.insert(chat, held);
    }
    store.saveTimer(chat, held);
    emit heldChanged(chat);
}

Outcome People::change(const QString& chatIn, qint64 period, bool byDefault)
{
    const QString chat = chatIn.toUpper();
    Held made = held(chat);
    if (!personChat(chat) || chat == selfKey) {
        Outcome nothing;
        nothing.held = made.timer;
        return nothing;
    }
    const qint64 now = hooks.now();
    const Outcome outcome = set(made.timer, period, now, byDefault);
    if (outcome.line == Line::None) {
        return outcome;
    }
    made.timer = outcome.held;
    Change taken;
    taken.version = outcome.held.version;
    taken.period = outcome.held.period;
    taken.atMs = outcome.held.atMs;
    made.changes = keep(made.changes, taken);
    made.confirmed = false;
    made.sentAtMs = 0;
    if (outcome.sends && hooks.send(chat, timerPacket(outcome.held))) {
        made.sentAtMs = now;
    }
    save(chat, made);
    emit timerTaken(chat, outcome.line, outcome.held.period);
    rejudge(chat);
    return outcome;
}

Outcome People::takeTimer(const QString& chatIn, const QByteArray& packet)
{
    const QString chat = chatIn.toUpper();
    Held made = held(chat);
    if (!personChat(chat) || chat == selfKey) {
        Outcome nothing;
        nothing.held = made.timer;
        return nothing;
    }
    const Outcome outcome = take(made.timer, packet, meKeyLower(chat));
    if (outcome.held != made.timer) {
        made.timer = outcome.held;
        Change taken;
        taken.version = outcome.held.version;
        taken.period = outcome.held.period;
        taken.atMs = outcome.held.atMs;
        made.changes = keep(made.changes, taken);
        made.confirmed = outcome.confirmed != Confirmed::No;
        if (made.confirmed) {
            made.sentAtMs = 0;
        }
        save(chat, made);
    } else if (outcome.confirmed != Confirmed::Unsaid
               && made.confirmed != (outcome.confirmed == Confirmed::Yes)) {
        made.confirmed = outcome.confirmed == Confirmed::Yes;
        if (made.confirmed) {
            made.sentAtMs = 0;
        }
        save(chat, made);
    }
    if (outcome.line != Line::None) {
        emit timerTaken(chat, outcome.line, outcome.held.period);
        rejudge(chat);
    }
    if (outcome.sends) {
        hooks.send(chat, timerPacket(outcome.held));
    }
    return outcome;
}

void People::friendOnline(const QString& chatIn)
{
    const QString chat = chatIn.toUpper();
    if (!personChat(chat)) {
        return;
    }
    // An end waits for its message until the connection ends (section 6, rule 3).
    pending.remove(chat);
    Held made = held(chat);
    if (made.timer.version == 0) {
        return;
    }
    // Sent again on each connection (section 5.1, rule 6).
    if (hooks.send(chat, timerPacket(made.timer)) && !made.confirmed && made.sentAtMs == 0) {
        made.sentAtMs = hooks.now();
        save(chat, made);
    }
}

void People::friendOffline(const QString& chatIn)
{
    const QString chat = chatIn.toUpper();
    if (!personChat(chat)) {
        return;
    }
    Held made = held(chat);
    if (!made.confirmed && made.sentAtMs > 0 && hooks.now() - made.sentAtMs < unconfirmedAfterMs) {
        made.sentAtMs = 0;
        save(chat, made);
    }
}

Notice noticeOf(const Held& held, qint64 nowMs)
{
    if (held.confirmed || held.timer.version == 0) {
        return Notice::None;
    }
    if (held.sentAtMs > 0 && nowMs - held.sentAtMs >= unconfirmedAfterMs) {
        return Notice::Unsupported;
    }
    return Notice::Waiting;
}

void People::takeEnd(const QString& chatIn, const QByteArray& packet)
{
    const QString chat = chatIn.toUpper();
    EndPacket end;
    if (!personChat(chat) || !readEnd(packet, end)) {
        return;
    }
    Message found;
    if (hooks.find && hooks.find(chat, end.kind, end.anchor, found)) {
        // An end that names a message of ours is dropped (section 6, rule 3).
        if (found.ours) {
            return;
        }
        // The first end of its author is final (section 6, rule 1).
        const auto kept = endsByEntry.constFind(found.entry);
        if (kept != endsByEntry.cend() && kept->isFinal) {
            return;
        }
        End made;
        made.entry = found.entry;
        made.chat = chat;
        made.kind = found.kind;
        made.author = found.author;
        made.timeMs = found.timeMs;
        made.anchor = found.anchor;
        made.expiresMs = personEnd(false, found.timeMs, found.arrivedMs, &end, {});
        made.isFinal = true;
        keepEnd(made);
        return;
    }
    QList<QPair<QByteArray, EndPacket>>& waiting = pending[chat];
    const QByteArray key = pendingKey(end.kind, end.anchor);
    for (int i = waiting.size() - 1; i >= 0; --i) {
        if (waiting.at(i).first == key) {
            waiting.removeAt(i);
        }
    }
    waiting.append(qMakePair(key, end));
    while (waiting.size() > pendingMost) {
        waiting.removeFirst();
    }
}

bool People::refuses(const Message& message)
{
    // A file of theirs is kept with its transfer, as the offer expects an entry, and goes at once
    // by the sweep.
    if (message.ours || message.kind != kindText || !personChat(message.chat)) {
        return false;
    }
    const QString chat = message.chat.toUpper();
    const QByteArray key = pendingKey(message.kind, message.anchor);
    const EndPacket* end = nullptr;
    int at = -1;
    const QList<QPair<QByteArray, EndPacket>> waiting = pending.value(chat);
    for (int i = 0; i < waiting.size(); ++i) {
        if (!message.anchor.isEmpty() && waiting.at(i).first == key) {
            end = &waiting.at(i).second;
            at = i;
        }
    }
    const qint64 expires =
        personEnd(false, message.timeMs, message.arrivedMs, end, held(chat).changes);
    if (keeps(expires, hooks.now())) {
        return false;
    }
    if (at >= 0) {
        pending[chat].removeAt(at);
    }
    return true;
}

void People::stored(const Message& message)
{
    if (!personChat(message.chat) || message.entry.isEmpty()) {
        return;
    }
    const QString chat = message.chat.toUpper();
    const Held made = held(chat);
    End end;
    end.entry = message.entry;
    end.chat = chat;
    end.kind = message.kind;
    end.author = message.author.toUpper();
    end.timeMs = message.timeMs;
    end.anchor = message.anchor;
    if (message.ours) {
        // Ours are final: one kept already (a file sent again under its id) keeps its end, the one
        // that goes before each offer of it.
        if (endsByEntry.contains(message.entry)) {
            return;
        }
        // The period in force when it was written, counted from its stamp in whole seconds, as the
        // person counts it from the end that goes before it.
        const qint64 period = periodAt(made.changes, message.timeMs);
        if (period == 0) {
            return;
        }
        end.expiresMs = (message.timeMs / 1000) * 1000 + period * 1000;
        end.isFinal = true;
    } else {
        const EndPacket* packet = nullptr;
        EndPacket found;
        if (!message.anchor.isEmpty()) {
            QList<QPair<QByteArray, EndPacket>>& waiting = pending[chat];
            const QByteArray key = pendingKey(message.kind, message.anchor);
            for (int i = 0; i < waiting.size(); ++i) {
                if (waiting.at(i).first == key) {
                    found = waiting.at(i).second;
                    packet = &found;
                    waiting.removeAt(i);
                    break;
                }
            }
        }
        end.expiresMs = personEnd(false, message.timeMs, message.arrivedMs, packet, made.changes);
        end.isFinal = packet != nullptr;
        if (end.expiresMs == 0) {
            return;
        }
    }
    keepEnd(end);
}

QByteArray People::endBefore(const Message& ours) const
{
    if (!personChat(ours.chat) || ours.anchor.size() != anchorLength
        || ours.anchor.count('\0') == ours.anchor.size()) {
        return {};
    }
    qint64 sentSeconds = ours.timeMs / 1000;
    qint64 period = 0;
    {
        QMutexLocker locked(&lock);
        const auto kept = endsByEntry.constFind(ours.entry);
        if (kept != endsByEntry.cend()) {
            // Its end as kept, with the time it was kept at: the same packet at every send, also
            // before an offer of a file made again later.
            sentSeconds = kept->timeMs / 1000;
            period = (kept->expiresMs - sentSeconds * 1000) / 1000;
        } else {
            period = periodAt(timers.value(ours.chat.toUpper()).changes, ours.timeMs);
        }
    }
    if (!validPeriod(period)) {
        return {};
    }
    return endPacket(ours.kind, ours.anchor, sentSeconds, period);
}

void People::fileKept(const QString& entry, const QString& path, qint64 bytes, qint64 modifiedMs)
{
    auto kept = endsByEntry.find(entry);
    if (kept == endsByEntry.end() || path.isEmpty()) {
        // Without an end now there is nothing to keep: a file whose end comes later stays where it
        // is, as the person may have taken it since.
        return;
    }
    End made = *kept;
    made.filePath = path;
    made.fileBytes = bytes;
    made.fileModifiedMs = modifiedMs;
    {
        QMutexLocker locked(&lock);
        endsByEntry.insert(entry, made);
    }
    store.putEnd(made);
}

qint64 People::expiresOf(const QString& entry) const
{
    return endsByEntry.value(entry).expiresMs;
}

bool People::hidden(const QString& entry) const
{
    const auto kept = endsByEntry.constFind(entry);
    return kept != endsByEntry.cend() && !keeps(kept->expiresMs, hooks.now());
}

void People::keepEnd(const End& endIn)
{
    End end = endIn;
    // What was kept of its file stays with its new end.
    const auto kept = endsByEntry.constFind(end.entry);
    if (kept != endsByEntry.cend() && end.filePath.isEmpty()) {
        end.filePath = kept->filePath;
        end.fileBytes = kept->fileBytes;
        end.fileModifiedMs = kept->fileModifiedMs;
    }
    {
        QMutexLocker locked(&lock);
        endsByEntry.insert(end.entry, end);
    }
    store.putEnd(end);
    kick(end.expiresMs);
}

void People::rejudge(const QString& chat)
{
    // Every message of the chat still here without an end of its own is judged again by the kept
    // changes (section 6, rule 6).
    const Held made = held(chat);
    if (made.changes.isEmpty() || !hooks.since) {
        return;
    }
    qint64 oldest = std::numeric_limits<qint64>::max();
    for (const Change& change : made.changes) {
        oldest = std::min(oldest, change.atMs);
    }
    for (const Message& message : hooks.since(chat, oldest - maxPeriod * 1000)) {
        const auto kept = endsByEntry.constFind(message.entry);
        if (kept != endsByEntry.cend() && kept->isFinal) {
            continue;
        }
        if (message.ours) {
            // Ours carry the end of the period in force when they were written; one written before
            // we learned of a change made before it goes as the contact's copy of it goes.
            const qint64 period = periodAt(made.changes, message.timeMs);
            if (period == 0) {
                continue;
            }
        }
        const qint64 expires =
            personEnd(message.ours, message.timeMs, message.arrivedMs, nullptr, made.changes);
        if (expires == 0) {
            if (kept != endsByEntry.cend()) {
                {
                    QMutexLocker locked(&lock);
                    endsByEntry.remove(message.entry);
                }
                store.dropEnd(message.entry);
            }
            continue;
        }
        End end;
        end.entry = message.entry;
        end.chat = chat;
        end.kind = message.kind;
        end.author = message.author.toUpper();
        end.timeMs = message.timeMs;
        end.anchor = message.anchor;
        end.expiresMs = expires;
        end.isFinal = false;
        keepEnd(end);
    }
}

void People::kick(qint64 atMs)
{
    if (atMs <= 0) {
        return;
    }
    if (plannedAt != 0 && plannedAt <= atMs) {
        return;
    }
    plannedAt = atMs;
    const qint64 wait = std::max<qint64>(0, std::min(atMs - hooks.now(), longestWaitMs));
    sweeper.start(static_cast<int>(wait));
}

void People::sweep()
{
    const qint64 now = hooks.now();
    QVector<End> due;
    qint64 next = 0;
    for (const End& end : endsByEntry) {
        if (!keeps(end.expiresMs, now)) {
            due.append(end);
        } else if (next == 0 || end.expiresMs < next) {
            next = end.expiresMs;
        }
    }
    std::sort(due.begin(), due.end(),
              [](const End& a, const End& b) { return a.expiresMs < b.expiresMs; });
    const bool more = due.size() > sweepMost;
    if (more) {
        due.resize(sweepMost);
    }
    for (const End& end : due) {
        {
            QMutexLocker locked(&lock);
            endsByEntry.remove(end.entry);
        }
        store.dropEnd(end.entry);
        if (hooks.goes) {
            hooks.goes(end);
        }
    }
    plannedAt = 0;
    sweeper.stop();
    if (more) {
        kick(now);
    } else if (next != 0) {
        kick(next);
    }
}

} // namespace AutoDelete
} // namespace Air
