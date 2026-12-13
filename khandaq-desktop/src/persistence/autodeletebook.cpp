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

#include "autodeletebook.h"

#include "src/persistence/db/rawdatabase.h"

#include <QStringList>

namespace AD = Air::AutoDelete;

namespace {
int changerNumber(AD::Changer changer)
{
    switch (changer) {
    case AD::Changer::Nobody:
        break;
    case AD::Changer::Me:
        return 1;
    case AD::Changer::Them:
        return 2;
    }
    return 0;
}

AD::Changer changerOf(int number)
{
    return number == 1 ? AD::Changer::Me : (number == 2 ? AD::Changer::Them : AD::Changer::Nobody);
}
} // namespace

AutoDeleteBook::AutoDeleteBook(std::shared_ptr<RawDatabase> db_)
    : db{std::move(db_)}
{
}

QString AutoDeleteBook::changesText(const QVector<AD::Change>& changes)
{
    QStringList parts;
    for (const AD::Change& change : changes) {
        // version:period:at:changer:default; changer 1 this device, 2 the person, 0 not known.
        const int changer = change.changer == AD::Changer::Me ? 1 : change.changer == AD::Changer::Them ? 2 : 0;
        parts.append(QStringLiteral("%1:%2:%3:%4:%5")
                         .arg(change.version)
                         .arg(change.period)
                         .arg(change.atMs)
                         .arg(changer)
                         .arg(change.byDefault ? 1 : 0));
    }
    return parts.join(QLatin1Char(' '));
}

QVector<AD::Change> AutoDeleteBook::changesOf(const QString& text)
{
    QVector<AD::Change> changes;
    // split() and a check rather than Qt::SkipEmptyParts, which Qt 5.12 lacks.
    for (const QString& part : text.split(QLatin1Char(' '))) {
        if (part.isEmpty()) {
            continue;
        }
        const QStringList fields = part.split(QLatin1Char(':'));
        if (fields.size() != 3 && fields.size() != 5) {
            continue;
        }
        bool okVersion = false;
        bool okPeriod = false;
        bool okAt = false;
        AD::Change change;
        change.version = fields.at(0).toLongLong(&okVersion);
        change.period = fields.at(1).toLongLong(&okPeriod);
        change.atMs = fields.at(2).toLongLong(&okAt);
        if (fields.size() == 5) {
            const int changer = fields.at(3).toInt();
            change.changer = changer == 1 ? AD::Changer::Me : changer == 2 ? AD::Changer::Them : AD::Changer::Nobody;
            change.byDefault = fields.at(4) == QLatin1String("1");
        }
        if (okVersion && okPeriod && okAt) {
            changes.append(change);
        }
    }
    return changes;
}

QHash<QString, AD::Held> AutoDeleteBook::timers()
{
    QHash<QString, AD::Held> held;
    if (!db) {
        return held;
    }
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT chat, period, version, changer, at, by_default, confirmed, sent_at, "
                       "changes, own_period FROM auto_delete_timer;"),
        [&held](const QVector<QVariant>& row) {
            AD::Held made;
            made.timer.period = row[1].toLongLong();
            made.timer.version = row[2].toLongLong();
            made.timer.changer = changerOf(row[3].toInt());
            made.timer.atMs = row[4].toLongLong();
            made.timer.byDefault = row[5].toInt() != 0;
            made.confirmed = row[6].toInt() != 0;
            made.sentAtMs = row[7].toLongLong();
            made.changes = changesOf(row[8].toString());
            made.ownPeriod = row[9].toLongLong();
            held.insert(row[0].toString(), made);
        }));
    return held;
}

void AutoDeleteBook::saveTimer(const QString& chat, const AD::Held& held)
{
    if (!db) {
        return;
    }
    db->execLater(RawDatabase::Query(
        QStringLiteral("INSERT OR REPLACE INTO auto_delete_timer (chat, period, version, changer, at, "
                       "by_default, confirmed, sent_at, changes, own_period) "
                       "VALUES (?, %1, %2, %3, %4, %5, %6, %7, ?, %8);")
            .arg(held.timer.period)
            .arg(held.timer.version)
            .arg(changerNumber(held.timer.changer))
            .arg(held.timer.atMs)
            .arg(held.timer.byDefault ? 1 : 0)
            .arg(held.confirmed ? 1 : 0)
            .arg(held.sentAtMs)
            .arg(held.ownPeriod),
        {chat.toUtf8(), changesText(held.changes).toUtf8()}));
}

QVector<AD::End> AutoDeleteBook::ends()
{
    QVector<AD::End> ends;
    if (!db) {
        return ends;
    }
    db->execNow(RawDatabase::Query(
        QStringLiteral("SELECT entry, chat, kind, author, time, anchor, expires, final, path, "
                       "bytes, modified, sent, period FROM auto_delete_end ORDER BY expires;"),
        [&ends](const QVector<QVariant>& row) {
            AD::End end;
            end.entry = row[0].toString();
            end.chat = row[1].toString();
            end.kind = row[2].toInt();
            end.author = row[3].toString();
            end.timeMs = row[4].toLongLong();
            end.anchor = row[5].toByteArray();
            end.expiresMs = row[6].toLongLong();
            end.isFinal = row[7].toInt() != 0;
            end.filePath = QString::fromUtf8(row[8].toByteArray());
            end.fileBytes = row[9].toLongLong();
            end.fileModifiedMs = row[10].toLongLong();
            end.sentSeconds = row[11].toLongLong();
            end.period = row[12].toLongLong();
            ends.append(end);
        }));
    return ends;
}

void AutoDeleteBook::putEnd(const AD::End& end)
{
    if (!db) {
        return;
    }
    db->execLater(RawDatabase::Query(
        QStringLiteral("INSERT OR REPLACE INTO auto_delete_end (entry, chat, kind, author, time, "
                       "anchor, expires, final, path, bytes, modified, sent, period) "
                       "VALUES (?, ?, %1, ?, %2, ?, %3, %4, ?, %5, %6, %7, %8);")
            .arg(end.kind)
            .arg(end.timeMs)
            .arg(end.expiresMs)
            .arg(end.isFinal ? 1 : 0)
            .arg(end.fileBytes)
            .arg(end.fileModifiedMs)
            .arg(end.sentSeconds)
            .arg(end.period),
        {end.entry.toUtf8(), end.chat.toUtf8(), end.author.toUtf8(), end.anchor,
         end.filePath.toUtf8()}));
}

void AutoDeleteBook::dropEnd(const QString& entry)
{
    if (!db) {
        return;
    }
    db->execLater(RawDatabase::Query(QStringLiteral("DELETE FROM auto_delete_end WHERE entry = ?;"),
                                     {entry.toUtf8()}));
}
