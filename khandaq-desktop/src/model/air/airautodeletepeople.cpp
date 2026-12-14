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
/** A sweep never waits longer than this: the clock of the system may jump, and a timer does not
 * run while the computer sleeps (section 6, rule 8: a message past its end is never shown). */
constexpr qint64 longestWaitMs = 60 * 1000;

QByteArray pendingKey(int kind, const QByteArray& anchor)
{
    return QByteArray(1, static_cast<char>(kind)) + anchor;
}
} // namespace

namespace Air {
namespace AutoDelete {

constexpr int People::pendingMost;
constexpr int People::groupPendingMost;
constexpr qint64 People::groupPendingMs;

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
    taken.changer = outcome.held.changer;
    taken.byDefault = outcome.held.byDefault;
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
        taken.changer = outcome.held.changer;
        taken.byDefault = outcome.held.byDefault;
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
    if (isGroupChat(message.chat)) {
        // A message of a group goes only by the end its author gave it (section 6, rule 5).
        if (message.ours || message.kind != kindText) {
            return false;
        }
        const QString chat = message.chat.toUpper();
        const QByteArray key = message.author.toUpper().toLatin1() + pendingKey(message.kind, message.anchor);
        QList<GroupWaiting>& waiting = groupPending[chat];
        for (int i = 0; i < waiting.size(); ++i) {
            if (waiting.at(i).key != key) {
                continue;
            }
            if (keeps(groupEnd(false, message.arrivedMs, &waiting.at(i).end), hooks.now())) {
                return false;
            }
            // A relayed end refuses only the row its sender's serve brings now (version 2.1).
            const GroupWaiting& one = waiting.at(i);
            if (!one.firstHand
                && (hooks.now() - one.cameMs > waitsMs(one)
                    || !relayedTaken(chat, key, one.senderKey, message.author, one.cameMs))) {
                return false;
            }
            waiting.removeAt(i);
            return true;
        }
        return false;
    }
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

bool People::fileCameAfterItsEnd(const Message& message) const
{
    if (message.ours || message.kind != kindFile || !personChat(message.chat)
        || message.anchor.isEmpty()) {
        return false;
    }
    const QString chat = message.chat.toUpper();
    const QByteArray key = pendingKey(message.kind, message.anchor);
    const QList<QPair<QByteArray, EndPacket>> waiting = pending.value(chat);
    const EndPacket* end = nullptr;
    for (const QPair<QByteArray, EndPacket>& one : waiting) {
        if (one.first == key) {
            end = &one.second;
            break;
        }
    }
    return !keeps(personEnd(false, message.timeMs, message.arrivedMs, end, held(chat).changes),
                  hooks.now());
}

void People::stored(const Message& message)
{
    if (isGroupChat(message.chat) && !message.entry.isEmpty()) {
        storedInGroup(message);
        return;
    }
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

QString People::groupChat(const QString& groupId)
{
    return QStringLiteral("G:") + groupId.toUpper();
}

qint64 People::nextSweepInMs() const
{
    return sweeper.isActive() ? sweeper.remainingTime() : -1;
}

bool People::isGroupChat(const QString& chat)
{
    return chat.size() == 66 && chat.startsWith(QStringLiteral("G:"), Qt::CaseInsensitive)
           && personChat(chat.mid(2));
}

qint64 People::ownPeriod(const QString& groupId) const
{
    return held(groupChat(groupId)).ownPeriod;
}

Line People::setOwn(const QString& groupId, qint64 period, bool byDefault)
{
    const QString chat = groupChat(groupId);
    if (!isGroupChat(chat) || (period != 0 && !validPeriod(period))) {
        return Line::None;
    }
    Held made = held(chat);
    const Line line = ownLine(made.ownPeriod, period, byDefault);
    if (line == Line::None) {
        return line;
    }
    made.ownPeriod = period;
    save(chat, made);
    emit timerTaken(chat, line, period);
    return line;
}

bool People::takeGroupWaiting(const Message& message, GroupWaiting* found)
{
    const QString chat = message.chat.toUpper();
    const auto list = groupPending.find(chat);
    if (list == groupPending.end()) {
        return false;
    }
    const qint64 now = hooks.now();
    const QByteArray key = message.author.toUpper().toLatin1() + pendingKey(message.kind, message.anchor);
    bool taken = false;
    for (int i = list->size() - 1; i >= 0; --i) {
        const GroupWaiting& waiting = list->at(i);
        // An end waits 10 minutes for its message (section 6, rule 3); a relayed one a minute, and
        // only for the row its sender's serve stores (version 2.1).
        if (now - waiting.cameMs > waitsMs(waiting)) {
            list->removeAt(i);
        } else if (!taken && waiting.key == key) {
            const bool fits = waiting.firstHand
                              || relayedTaken(chat, key, waiting.senderKey, message.author,
                                              waiting.cameMs);
            if (fits) {
                *found = waiting;
            }
            list->removeAt(i);
            taken = fits;
        }
    }
    return taken;
}

qint64 People::waitsMs(const GroupWaiting& waiting)
{
    return waiting.firstHand ? groupPendingMs : relayWindowMs;
}

int People::waitingInGroup(const QString& groupId) const
{
    return groupPending.value(groupChat(groupId).toUpper()).size();
}

void People::noteServedRow(const QString& groupId, const QString& authorKey, int kind,
                           const QByteArray& anchor, const QString& serverKey)
{
    const QString chat = groupChat(groupId).toUpper();
    if (!isGroupChat(chat) || authorKey.isEmpty() || serverKey.isEmpty()
        || anchor.size() != anchorLength) {
        return;
    }
    const qint64 now = hooks.now();
    Served row;
    row.key = authorKey.toUpper().toLatin1() + pendingKey(kind, anchor);
    row.serverKey = serverKey.toUpper();
    row.storedMs = now;
    QList<Served>& rows = servedRows[chat];
    for (int i = rows.size() - 1; i >= 0; --i) {
        if (rows.at(i).key == row.key || now - rows.at(i).storedMs > relayWindowMs) {
            rows.removeAt(i);
        }
    }
    rows.append(row);
    while (rows.size() > groupPendingMost) {
        rows.removeFirst();
    }
}

bool People::relayedTaken(const QString& chat, const QByteArray& key, const QString& senderKey,
                          const QString& author, qint64 arrivedMs) const
{
    QString server;
    qint64 storedMs = 0;
    for (const Served& row : servedRows.value(chat.toUpper())) {
        if (row.key == key) {
            server = row.serverKey;
            storedMs = row.storedMs;
        }
    }
    if (takesGroupEnd(senderKey, author, true, arrivedMs, server, storedMs)) {
        return true;
    }
    qDebug() << "auto-delete: a relayed end of a group from a member whose serve did not store its"
                " row, ignored";
    return false;
}

void People::storedInGroup(const Message& message)
{
    const QString chat = message.chat.toUpper();
    End end;
    end.entry = message.entry;
    end.chat = chat;
    end.kind = message.kind;
    end.author = message.author.toUpper();
    end.timeMs = message.timeMs;
    end.anchor = message.anchor;
    if (message.ours) {
        // Ours: our own period in force when it went, from its sending to the second; final.
        if (endsByEntry.contains(message.entry)) {
            return;
        }
        const qint64 period = held(chat).ownPeriod;
        if (period == 0) {
            return;
        }
        end.sentSeconds = message.timeMs / 1000;
        end.period = period;
        end.expiresMs = end.sentSeconds * 1000 + period * 1000;
        end.isFinal = true;
        keepEnd(end);
        return;
    }
    // Theirs: only the end that came for it; without one it never goes (section 6, rule 5).
    GroupWaiting waiting;
    if (!takeGroupWaiting(message, &waiting)) {
        return;
    }
    end.expiresMs = groupEnd(false, message.arrivedMs, &waiting.end);
    if (end.expiresMs == 0) {
        return;
    }
    end.isFinal = waiting.firstHand;
    end.sentSeconds = waiting.end.sentSeconds;
    end.period = waiting.end.period;
    keepEnd(end);
}

void People::takeGroupEnd(const QString& groupId, const QString& senderKey, const QByteArray& packet,
                          bool privately, const QString& ourGroupKey)
{
    const QString chat = groupChat(groupId);
    EndPacket end;
    if (!isGroupChat(chat) || !readGroupEnd(packet, end)) {
        return;
    }
    const QString author = QString::fromLatin1(end.author.toHex().toUpper());
    const bool firstHand = author == senderKey.toUpper();
    // A relayed end comes privately from the member whose serve stored that row (section 8, rule 1;
    // version 2.1); one that names a message of ours is dropped (section 6, rule 3).
    if (author == ourGroupKey.toUpper()) {
        return;
    }
    if (!firstHand && !privately) {
        qDebug() << "auto-delete: a relayed end of a group sent to the group, ignored";
        return;
    }
    // The end of a private text names only a private text, and nothing else names one (rule 3a).
    if (end.kind == kindPrivate) {
        takePrivateEnd(chat, author, end, privately, firstHand);
        return;
    }
    Message found;
    if (hooks.findInGroup && hooks.findInGroup(chat, author, end.kind, end.anchor, found)) {
        // An end that names a message of ours is dropped (section 6, rule 3).
        if (found.ours) {
            return;
        }
        // A row already here takes a relayed end only from the member whose serve stored it, within
        // the window (version 2.1).
        if (!firstHand
            && !relayedTaken(chat, author.toLatin1() + pendingKey(end.kind, end.anchor), senderKey,
                             author, hooks.now())) {
            return;
        }
        HeldEnd incoming;
        incoming.firstHand = firstHand;
        incoming.expiresMs = groupEnd(false, found.arrivedMs, &end);
        const auto kept = endsByEntry.constFind(found.entry);
        HeldEnd heldEnd;
        const HeldEnd* holds = nullptr;
        if (kept != endsByEntry.cend()) {
            heldEnd.firstHand = kept->isFinal;
            heldEnd.expiresMs = kept->expiresMs;
            holds = &heldEnd;
        }
        const HeldEnd taken = AutoDelete::takeEnd(holds, incoming);
        if (holds && taken.firstHand == heldEnd.firstHand && taken.expiresMs == heldEnd.expiresMs) {
            return;
        }
        End made;
        made.entry = found.entry;
        made.chat = chat;
        made.kind = found.kind;
        made.author = author;
        made.timeMs = found.timeMs;
        made.anchor = found.anchor;
        made.expiresMs = taken.expiresMs;
        made.isFinal = taken.firstHand;
        made.sentSeconds = end.sentSeconds;
        made.period = end.period;
        keepEnd(made);
        return;
    }
    QList<GroupWaiting>& waiting = groupPending[chat];
    GroupWaiting made;
    made.key = author.toLatin1() + pendingKey(end.kind, end.anchor);
    made.end = end;
    made.firstHand = firstHand;
    made.cameMs = hooks.now();
    made.senderKey = senderKey.toUpper();
    for (int i = waiting.size() - 1; i >= 0; --i) {
        // The author's own stays over a relayed one; a later one of the same hand replaces it.
        if (waiting.at(i).key == made.key) {
            if (waiting.at(i).firstHand && !firstHand) {
                return;
            }
            waiting.removeAt(i);
        } else if (made.cameMs - waiting.at(i).cameMs > waitsMs(waiting.at(i))) {
            // Past its wait: a relayed one after a minute, so a flood of them holds no place long.
            waiting.removeAt(i);
        }
    }
    waiting.append(made);
    while (waiting.size() > groupPendingMost) {
        waiting.removeFirst();
    }
}

QByteArray People::groupEndAfter(const Message& ours, const QString& ourGroupKey) const
{
    if (!isGroupChat(ours.chat) || ours.anchor.size() != anchorLength
        || ours.anchor.count('\0') == ours.anchor.size()) {
        return {};
    }
    qint64 sentSeconds = ours.timeMs / 1000;
    qint64 period = 0;
    {
        QMutexLocker locked(&lock);
        const auto kept = endsByEntry.constFind(ours.entry);
        if (kept != endsByEntry.cend() && kept->period > 0) {
            // As it was kept, after each BEGIN of a file too.
            sentSeconds = kept->sentSeconds;
            period = kept->period;
        } else {
            period = timers.value(ours.chat.toUpper()).ownPeriod;
        }
    }
    if (!validPeriod(period)) {
        return {};
    }
    return groupEndPacket(ours.kind, ours.anchor, QByteArray::fromHex(ourGroupKey.toLatin1()), sentSeconds,
                          period);
}

QByteArray People::ownGroupTextWent(const Message& ours, const QString& ourGroupKey)
{
    const auto kept = endsByEntry.constFind(ours.entry);
    if (kept != endsByEntry.cend() && kept->anchor.isEmpty() && ours.anchor.size() == anchorLength) {
        End named = *kept;
        named.anchor = ours.anchor;
        {
            QMutexLocker locked(&lock);
            endsByEntry.insert(named.entry, named);
        }
        store.putEnd(named);
    }
    return groupEndAfter(ours, ourGroupKey);
}

QByteArray People::ownPrivateTextWent(const Message& ours, const QString& ourGroupKey)
{
    const QString chat = ours.chat.toUpper();
    if (!isGroupChat(chat) || ours.entry.isEmpty() || endsByEntry.contains(ours.entry)) {
        return {};
    }
    // A message sent while the timer is off carries no end and no packet (section 6, rule 2).
    const qint64 period = held(chat).ownPeriod;
    if (!validPeriod(period)) {
        return {};
    }
    End end;
    end.entry = ours.entry;
    end.chat = chat;
    end.kind = kindPrivate;
    end.author = ours.author.toUpper();
    end.timeMs = ours.timeMs;
    end.anchor = privateAnchor();
    end.sentSeconds = ours.timeMs / 1000;
    end.period = period;
    end.expiresMs = end.sentSeconds * 1000 + period * 1000;
    end.isFinal = true;
    keepEnd(end);
    return groupEndPacket(kindPrivate, end.anchor, QByteArray::fromHex(ourGroupKey.toLatin1()), end.sentSeconds,
                          period);
}

void People::privateTextCame(const Message& text)
{
    const QString chat = text.chat.toUpper();
    if (!isGroupChat(chat) || text.ours || text.entry.isEmpty()) {
        return;
    }
    QList<Message>& came = privateArrivals[chat];
    const qint64 now = hooks.now();
    // One older than the window takes no end any more.
    for (int i = came.size() - 1; i >= 0; --i) {
        if (now - came.at(i).arrivedMs > privateBindMs) {
            came.removeAt(i);
        }
    }
    Message kept = text;
    kept.chat = chat;
    kept.kind = kindPrivate;
    kept.author = text.author.toUpper();
    came.append(kept);
    while (came.size() > privateArrivalsMost) {
        came.removeFirst();
    }
}

void People::takePrivateEnd(const QString& chat, const QString& author, const EndPacket& end, bool privately,
                            bool firstHand)
{
    // The author's private texts here: those that took an anchor (their ends), then those that came
    // without one, in the order they came.
    QVector<PrivateText> texts;
    QVector<const Message*> came;
    for (const End& kept : endsByEntry) {
        if (kept.chat == chat && kept.author == author && kept.kind == kindPrivate) {
            PrivateText text;
            text.arrivedMs = kept.timeMs;
            text.anchor = kept.anchor;
            texts.append(text);
            came.append(nullptr);
        }
    }
    const QList<Message>& arrivals = privateArrivals[chat];
    for (const Message& text : arrivals) {
        if (text.author == author && !endsByEntry.contains(text.entry)) {
            PrivateText made;
            made.arrivedMs = text.arrivedMs;
            texts.append(made);
            came.append(&text);
        }
    }
    const PrivateBind bind = bindPrivate(texts, end.anchor, hooks.now(), privately, firstHand);
    // None: dropped, it never waits. One that has its anchor has its end already: the author's first
    // is final.
    if (bind.binds < 0 || !bind.takesAnchor || !came.at(bind.binds)) {
        return;
    }
    const Message text = *came.at(bind.binds);
    End made;
    made.entry = text.entry;
    made.chat = chat;
    made.kind = kindPrivate;
    made.author = author;
    made.timeMs = text.timeMs;
    made.anchor = end.anchor;
    made.expiresMs = groupEnd(false, text.arrivedMs, &end);
    made.isFinal = true;
    made.sentSeconds = end.sentSeconds;
    made.period = end.period;
    QList<Message>& left = privateArrivals[chat];
    for (int i = left.size() - 1; i >= 0; --i) {
        if (left.at(i).entry == text.entry) {
            left.removeAt(i);
        }
    }
    keepEnd(made);
}

QVector<QByteArray> People::resendTo(const QString& groupId, const QString& ourGroupKey) const
{
    const QString chat = groupChat(groupId);
    // Ours are kept under the key of the profile (storedInGroup).
    const QString author = selfKey;
    QVector<Own> own;
    for (const End& end : endsByEntry) {
        if (end.chat == chat && end.author == author && end.isFinal && end.period > 0) {
            Own made;
            made.id = end.entry;
            made.sentSeconds = end.sentSeconds;
            made.expiresMs = end.expiresMs;
            made.isPrivate = end.kind == kindPrivate;
            own.append(made);
        }
    }
    QVector<QByteArray> packets;
    for (const Own& chosen : resend(own, hooks.now())) {
        const End end = endsByEntry.value(chosen.id);
        packets.append(groupEndPacket(end.kind, end.anchor, QByteArray::fromHex(ourGroupKey.toLatin1()),
                                      end.sentSeconds, end.period));
    }
    return packets;
}

bool People::serves(const QString& entry, const QString& ourGroupKey, QByteArray* before) const
{
    if (before) {
        before->clear();
    }
    const auto kept = endsByEntry.constFind(entry);
    if (kept == endsByEntry.cend()) {
        return true;
    }
    if (!AutoDelete::serves(kept->expiresMs, hooks.now())) {
        return false;
    }
    if (before && kept->sentSeconds > 0 && validPeriod(kept->period)) {
        const QString author = kept->author == selfKey ? ourGroupKey : kept->author;
        *before = groupEndPacket(kept->kind, kept->anchor, QByteArray::fromHex(author.toLatin1()),
                                 kept->sentSeconds, kept->period);
    }
    return true;
}

} // namespace AutoDelete
} // namespace Air
