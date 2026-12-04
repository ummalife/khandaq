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

#include "chatbadgebook.h"

#include "src/model/air/airmessagemarks.h"
#include "src/model/chatlogitem.h"
#include "src/persistence/history.h"

#include <QDebug>
#include <QHash>

namespace {

/** A mark as the table knows it: one row per message, kind and key. */
QString rowOf(const Air::BadgeMark& mark)
{
    return QString::number(static_cast<int>(mark.kind)) + QLatin1Char('|') + mark.entryKey
           + QLatin1Char('|') + mark.actor;
}

} // namespace

ChatBadgeBook::ChatBadgeBook(History* history_, QObject* parent)
    : QObject(parent)
    , history(history_)
{
    if (!history) {
        return;
    }
    QHash<QString, QVector<Air::BadgeMark>> kept;
    const QVector<History::KeptBadge> rows = history->badgeMarks();
    for (const History::KeptBadge& row : rows) {
        kept[row.chatKey].append(row.mark);
    }
    for (auto it = kept.cbegin(); it != kept.cend(); ++it) {
        chats.insert(it.key(), Air::ChatBadges(it.value()));
    }
    qDebug() << "The chat list takes" << rows.size() << "kept marks of" << kept.size() << "chats";
}

QString ChatBadgeBook::entryKeyOf(const QString& chatKey, const ChatLogItem& item)
{
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::message:
        return Air::textEntryKey(chatKey, item.getSender().toString(),
                                 item.getTimestamp().toMSecsSinceEpoch());
    case ChatLogItem::ContentType::fileTransfer:
        return Air::fileEntryKey(chatKey, item.getContentAsFile().file.resumeFileId);
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return QString();
}

const Air::BadgeSummary& ChatBadgeBook::summary(const QString& chatKey) const
{
    static const Air::BadgeSummary none;
    const auto it = chats.constFind(chatKey);
    return it == chats.cend() ? none : it->summary();
}

bool ChatBadgeBook::holds(const QString& chatKey, const QString& entryKey) const
{
    const auto it = chats.constFind(chatKey);
    return it != chats.cend() && it->holds(entryKey);
}

bool ChatBadgeBook::holdsMention(const QString& chatKey, const QString& entryKey) const
{
    const auto it = chats.constFind(chatKey);
    return it != chats.cend() && it->holdsMention(entryKey);
}

QVector<Air::BadgeMark> ChatBadgeBook::marks(const QString& chatKey) const
{
    const auto it = chats.constFind(chatKey);
    return it == chats.cend() ? QVector<Air::BadgeMark>() : it->marks();
}

void ChatBadgeBook::setReaction(const QString& chatKey, const QString& entryKey, qint64 messageMs,
                                const QString& actor, const QString& emoji)
{
    change(chatKey, [&](Air::ChatBadges& badges) {
        return badges.setReaction(entryKey, messageMs, actor, emoji);
    });
}

void ChatBadgeBook::addMention(const QString& chatKey, const QString& entryKey, qint64 messageMs,
                               const QString& author)
{
    change(chatKey, [&](Air::ChatBadges& badges) {
        return badges.addMention(entryKey, messageMs, author);
    });
}

void ChatBadgeBook::dropMention(const QString& chatKey, const QString& entryKey)
{
    change(chatKey, [&](Air::ChatBadges& badges) { return badges.dropMention(entryKey); });
}

void ChatBadgeBook::seen(const QString& chatKey, const QStringList& entryKeys)
{
    change(chatKey, [&](Air::ChatBadges& badges) {
        bool any = false;
        for (const QString& entryKey : entryKeys) {
            any = badges.seen(entryKey) || any;
        }
        return any;
    });
}

void ChatBadgeBook::drop(const QString& chatKey, const QString& entryKey)
{
    change(chatKey, [&](Air::ChatBadges& badges) { return badges.drop(entryKey); });
}

void ChatBadgeBook::dropActor(const QString& actor)
{
    const QStringList keys = chats.keys();
    for (const QString& chatKey : keys) {
        change(chatKey, [&](Air::ChatBadges& badges) { return badges.dropActor(actor); });
    }
}

void ChatBadgeBook::clear(const QString& chatKey, Air::BadgeKind kind)
{
    change(chatKey, [kind](Air::ChatBadges& badges) { return badges.clear(kind); });
}

void ChatBadgeBook::clear(const QString& chatKey)
{
    change(chatKey, [](Air::ChatBadges& badges) { return badges.clear(); });
}

void ChatBadgeBook::change(const QString& chatKey,
                           const std::function<bool(Air::ChatBadges&)>& apply)
{
    if (chatKey.isEmpty()) {
        return;
    }
    Air::ChatBadges& badges = chats[chatKey];
    const QVector<Air::BadgeMark> before = badges.marks();
    if (!apply(badges)) {
        if (badges.marks().isEmpty()) {
            chats.remove(chatKey);
        }
        return;
    }
    if (history) {
        // What the change took and what it put, by the row each mark is: a reaction changed to
        // another emoji is put again, as the newest.
        QHash<QString, Air::BadgeMark> after;
        for (const Air::BadgeMark& mark : badges.marks()) {
            after.insert(rowOf(mark), mark);
        }
        QHash<QString, Air::BadgeMark> was;
        QVector<Air::BadgeMark> gone;
        for (const Air::BadgeMark& mark : before) {
            was.insert(rowOf(mark), mark);
            if (!after.contains(rowOf(mark))) {
                gone.append(mark);
            }
        }
        QVector<Air::BadgeMark> added;
        for (const Air::BadgeMark& mark : badges.marks()) {
            const auto old = was.constFind(rowOf(mark));
            if (old == was.cend() || *old != mark) {
                added.append(mark);
            }
        }
        history->writeBadgeMarks(chatKey, gone, added);
    }
    if (badges.marks().isEmpty()) {
        chats.remove(chatKey);
    }
    emit changed(chatKey);
}
