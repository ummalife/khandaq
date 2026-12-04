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

#include "src/model/air/airchatbadges.h"

#include <QHash>
#include <QObject>
#include <QString>
#include <QStringList>

class ChatLogItem;
class History;

/**
 * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions of us
 * of every chat on this device (docs/DESIGN-chatlist-badges.md), in memory with their summaries,
 * which the rows of the list read without a query (§8), and in the history database, read once as
 * it opens and written with each change (§6). With no history (it is off, or blocked) they live in
 * memory only. Per device: nothing here goes to another one.
 */
class ChatBadgeBook : public QObject
{
    Q_OBJECT
public:
    explicit ChatBadgeBook(History* history, QObject* parent = nullptr);

    /**
     * The key the marks of an entry of the chat are kept under: of a text by its author and time,
     * of a file by its id (Air::textEntryKey, Air::fileEntryKey); empty for a line of the system.
     */
    static QString entryKeyOf(const QString& chatKey, const ChatLogItem& item);

    /** What the row of the chat and its jump buttons show; empty for a chat with no mark. */
    const Air::BadgeSummary& summary(const QString& chatKey) const;
    /** Whether a mark stands on the message of the chat at entryKey: a set lookup. */
    bool holds(const QString& chatKey, const QString& entryKey) const;
    bool holdsMention(const QString& chatKey, const QString& entryKey) const;
    QVector<Air::BadgeMark> marks(const QString& chatKey) const;

    /** Air::ChatBadges::setReaction for the chat. */
    void setReaction(const QString& chatKey, const QString& entryKey, qint64 messageMs,
                     const QString& actor, const QString& emoji);
    void addMention(const QString& chatKey, const QString& entryKey, qint64 messageMs,
                    const QString& author);
    void dropMention(const QString& chatKey, const QString& entryKey);
    /** The messages were seen in the open conversation: one write for all of them. */
    void seen(const QString& chatKey, const QStringList& entryKeys);
    /** The message went: its marks go. */
    void drop(const QString& chatKey, const QString& entryKey);
    /** A key blocked or hidden: what it brought goes, in every chat. */
    void dropActor(const QString& actor);
    /** Mark all as read of a jump button of the chat. */
    void clear(const QString& chatKey, Air::BadgeKind kind);
    /** The history of the chat cleared, the chat or the group gone. */
    void clear(const QString& chatKey);

signals:
    /** The marks of the chat changed: its row and its jump buttons follow. */
    void changed(const QString& chatKey);

private:
    /** Runs change on the marks of the chat, then writes what it changed and tells. */
    void change(const QString& chatKey, const std::function<bool(Air::ChatBadges&)>& apply);

    History* history = nullptr;
    QHash<QString, Air::ChatBadges> chats;
};
