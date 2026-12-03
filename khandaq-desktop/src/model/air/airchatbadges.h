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
#include <QString>
#include <QStringList>
#include <QVector>
#include <QtGlobal>

#include <functional>

/**
 * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions of us
 * that a chat holds, and what its row of the list and its jump buttons make of them, as
 * docs/DESIGN-chatlist-badges.md says and tools/chatlist-badges/badge_vectors.json holds every
 * client to. Pure: ChatBadgeBook keeps them, the history database keeps them across starts.
 */
namespace Air {

enum class BadgeKind
{
    Reaction = 1,
    Mention = 2,
};

/** One mark a chat keeps: a new reaction to a message of ours, or an unread mention of us. */
struct BadgeMark
{
    BadgeKind kind = BadgeKind::Reaction;
    /** The message, by the key its marks are kept under (textEntryKey, fileEntryKey). */
    QString entryKey;
    /** When the message was written, in ms since 1970: where the log shows it. */
    qint64 messageMs = 0;
    /**
     * Who: the hashed key (LocalStore::hashedKey) of who reacted, or of who wrote the mention,
     * so that a block takes what that key brought.
     */
    QString actor;
    /** The emoji of a reaction; empty for a mention. */
    QString emoji;

    bool operator==(const BadgeMark& other) const;
    bool operator!=(const BadgeMark& other) const;
};

/** What the row of a chat and its jump buttons show (state() of the reference). */
struct BadgeSummary
{
    /** New reactions, one per person and message, and the messages they stand on. */
    int reactions = 0;
    int reactedMessages = 0;
    /** The emoji of the newest new reaction; empty for none. */
    QString emoji;
    /** The message with new reactions that stands first in the log, and its time. */
    QString reactionTarget;
    qint64 reactionTargetMs = 0;
    int mentions = 0;
    /** The unread mention that stands first in the log, and its time. */
    QString mentionTarget;
    qint64 mentionTargetMs = 0;

    bool isEmpty() const;
    bool operator==(const BadgeSummary& other) const;
    bool operator!=(const BadgeSummary& other) const;
};

/**
 * The marks of one chat in the order they came, the newest last, with their summary. Each change
 * says whether anything changed, so that the store writes and the row repaints only then.
 */
class ChatBadges
{
public:
    ChatBadges() = default;
    /** The marks as they were kept, the oldest first; a mark kept twice counts once. */
    explicit ChatBadges(const QVector<BadgeMark>& stored);

    /**
     * The reaction of actor to the message of ours at entryKey now shows emoji, or none for an
     * empty emoji: an emoji new from them is one new reaction, the newest (rule 2.1.3), one taken
     * back takes theirs away. The caller says only what changed on a message of ours, from a key
     * that counts (reactionCounts).
     */
    bool setReaction(const QString& entryKey, qint64 messageMs, const QString& actor,
                     const QString& emoji);
    /** An unread mention of us by author in the message at entryKey; once a message. */
    bool addMention(const QString& entryKey, qint64 messageMs, const QString& author);
    bool dropMention(const QString& entryKey);
    /** The message was seen: its marks go. */
    bool seen(const QString& entryKey);
    /** The message went (deleted, for us or for everyone): its marks go. */
    bool drop(const QString& entryKey);
    /** A key blocked or hidden here: its reactions and its mentions go. */
    bool dropActor(const QString& actor);
    /** Mark all as read of a jump button: the marks of that kind go. */
    bool clear(BadgeKind kind);
    /** The history cleared, the chat or the group gone: every mark goes. */
    bool clear();

    /** Whether a mark stands on the message: a set lookup, for each row of the open log. */
    bool holds(const QString& entryKey) const;
    bool holdsMention(const QString& entryKey) const;
    const QVector<BadgeMark>& marks() const;
    const BadgeSummary& summary() const;

private:
    bool removeWhere(const std::function<bool(const BadgeMark&)>& goes);
    void add(const BadgeMark& mark);
    void sum();

    QVector<BadgeMark> kept;
    /** How many marks stand on each message. */
    QHash<QString, int> perEntry;
    BadgeSummary summed;
};

/**
 * Whether a reaction of actor counts for the marks (rule 2.1.2, 2.1.5): on a message of ours, from
 * someone else whose key this device neither blocks nor hides.
 */
bool reactionCounts(bool ours, bool fromUs, bool blocked);

/** What a message of a group says of us, for mentionsUs. */
struct MentionFacts
{
    bool group = false;
    /** Ours, under any key we have had in the group. */
    bool ours = false;
    /** A private message of the group (it is ours anyway). */
    bool isPrivate = false;
    /** Its author is blocked or hidden here. */
    bool authorBlocked = false;
    /** Its mention block lists our key (keyListed), or its reply head names us (repliesToUs). */
    bool keyListed = false;
    bool repliesToUs = false;
};

/** Whether the message is an unread mention of us when it comes (rule 2.2). */
bool mentionsUs(const MentionFacts& facts);
/**
 * Whether words list one of our keys in their mention block (readMentions), by the key alone:
 * an @word, our name or our handle without our key is none (rule 2.2.1). Keys in any case.
 */
bool keyListed(const QString& words, const QStringList& ourKeys);
/**
 * Whether the reply head of words names the author of the quoted message by the tail of one of
 * our keys (rule 2.2.2, decision D2): a reply to a message of ours, by key, never by its words.
 */
bool repliesToUs(const QString& words, const QStringList& ourKeys);

enum class MentionEdit
{
    None,
    Add,
    Drop,
};
/**
 * What an edit does to the mention of a message (rule 2.2.5): listed, whether it was one; unseen,
 * whether the message was not seen yet; mentionsUsNow, mentionsUs of the words after the edit.
 */
MentionEdit mentionAfterEdit(bool listed, bool unseen, bool mentionsUsNow);

/**
 * Whether a row of the log between rowTop and rowBottom counts as seen in the visible part of the
 * log between viewTop and viewBottom (rule 1, is_seen of the reference): half of the row inside,
 * or half of the log for a row taller than it, while the conversation is on the screen.
 */
bool rowSeen(qint64 rowTop, qint64 rowBottom, qint64 viewTop, qint64 viewBottom, bool onScreen);

/** A flag of a row of the list, from the start edge to the end edge (§3). */
enum class RowFlag
{
    Transit,
    Reaction,
    Mention,
    Unread,
    Pin,
};
/** The flags of a row, in their order; the pin only where none of the three marks stands. */
QVector<RowFlag> rowFlags(int transit, int reactions, int mentions, int unread, bool pinned);

/** Where a chat opened from its row stands (§4, decision D1). */
enum class OpenAt
{
    Unread,
    Mention,
    Reaction,
    End,
};
OpenAt openAt(int unread, bool hasMention, bool hasReaction);

} // namespace Air
