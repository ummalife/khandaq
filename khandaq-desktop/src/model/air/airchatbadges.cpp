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

#include "airchatbadges.h"

#include "src/model/air/airmention.h"
#include "src/model/air/airmodel.h"

#include <QSet>

#include <algorithm>

namespace Air {

bool BadgeMark::operator==(const BadgeMark& other) const
{
    return kind == other.kind && entryKey == other.entryKey && messageMs == other.messageMs
           && actor == other.actor && emoji == other.emoji;
}

bool BadgeMark::operator!=(const BadgeMark& other) const
{
    return !(*this == other);
}

bool BadgeSummary::isEmpty() const
{
    return reactions == 0 && mentions == 0;
}

bool BadgeSummary::operator==(const BadgeSummary& other) const
{
    return reactions == other.reactions && reactedMessages == other.reactedMessages
           && emoji == other.emoji && reactionTarget == other.reactionTarget
           && reactionTargetMs == other.reactionTargetMs && mentions == other.mentions
           && mentionTarget == other.mentionTarget && mentionTargetMs == other.mentionTargetMs;
}

bool BadgeSummary::operator!=(const BadgeSummary& other) const
{
    return !(*this == other);
}

ChatBadges::ChatBadges(const QVector<BadgeMark>& stored)
{
    for (const BadgeMark& mark : stored) {
        if (mark.entryKey.isEmpty()) {
            continue;
        }
        if (mark.kind == BadgeKind::Reaction) {
            // The newest of a person on a message wins, as setReaction keeps it.
            removeWhere([&mark](const BadgeMark& other) {
                return other.kind == BadgeKind::Reaction && other.entryKey == mark.entryKey
                       && other.actor == mark.actor;
            });
            if (!mark.emoji.isEmpty()) {
                add(mark);
            }
        } else if (!holdsMention(mark.entryKey)) {
            add(mark);
        }
    }
    sum();
}

bool ChatBadges::setReaction(const QString& entryKey, qint64 messageMs, const QString& actor,
                             const QString& emoji)
{
    if (entryKey.isEmpty()) {
        return false;
    }
    const auto same = [&](const BadgeMark& mark) {
        return mark.kind == BadgeKind::Reaction && mark.entryKey == entryKey && mark.actor == actor;
    };
    const auto it = std::find_if(kept.cbegin(), kept.cend(), same);
    if (it != kept.cend() && it->emoji == emoji) {
        return false;
    }
    const bool removed = removeWhere(same);
    if (emoji.isEmpty()) {
        if (removed) {
            sum();
        }
        return removed;
    }
    BadgeMark mark;
    mark.kind = BadgeKind::Reaction;
    mark.entryKey = entryKey;
    mark.messageMs = messageMs;
    mark.actor = actor;
    mark.emoji = emoji;
    add(mark);
    sum();
    return true;
}

bool ChatBadges::addMention(const QString& entryKey, qint64 messageMs, const QString& author)
{
    if (entryKey.isEmpty() || holdsMention(entryKey)) {
        return false;
    }
    BadgeMark mark;
    mark.kind = BadgeKind::Mention;
    mark.entryKey = entryKey;
    mark.messageMs = messageMs;
    mark.actor = author;
    add(mark);
    sum();
    return true;
}

bool ChatBadges::dropMention(const QString& entryKey)
{
    const bool removed = removeWhere([&entryKey](const BadgeMark& mark) {
        return mark.kind == BadgeKind::Mention && mark.entryKey == entryKey;
    });
    if (removed) {
        sum();
    }
    return removed;
}

bool ChatBadges::seen(const QString& entryKey)
{
    return drop(entryKey);
}

bool ChatBadges::drop(const QString& entryKey)
{
    if (!holds(entryKey)) {
        return false;
    }
    removeWhere([&entryKey](const BadgeMark& mark) { return mark.entryKey == entryKey; });
    sum();
    return true;
}

bool ChatBadges::dropActor(const QString& actor)
{
    if (actor.isEmpty()) {
        return false;
    }
    const bool removed =
        removeWhere([&actor](const BadgeMark& mark) { return mark.actor == actor; });
    if (removed) {
        sum();
    }
    return removed;
}

bool ChatBadges::clear(BadgeKind kind)
{
    const bool removed = removeWhere([kind](const BadgeMark& mark) { return mark.kind == kind; });
    if (removed) {
        sum();
    }
    return removed;
}

bool ChatBadges::clear()
{
    if (kept.isEmpty()) {
        return false;
    }
    kept.clear();
    perEntry.clear();
    sum();
    return true;
}

bool ChatBadges::holds(const QString& entryKey) const
{
    return perEntry.contains(entryKey);
}

bool ChatBadges::holdsMention(const QString& entryKey) const
{
    if (!holds(entryKey)) {
        return false;
    }
    return std::any_of(kept.cbegin(), kept.cend(), [&entryKey](const BadgeMark& mark) {
        return mark.kind == BadgeKind::Mention && mark.entryKey == entryKey;
    });
}

const QVector<BadgeMark>& ChatBadges::marks() const
{
    return kept;
}

const BadgeSummary& ChatBadges::summary() const
{
    return summed;
}

bool ChatBadges::removeWhere(const std::function<bool(const BadgeMark&)>& goes)
{
    bool removed = false;
    for (auto it = kept.begin(); it != kept.end();) {
        if (!goes(*it)) {
            ++it;
            continue;
        }
        const auto count = perEntry.find(it->entryKey);
        if (count != perEntry.end() && --count.value() <= 0) {
            perEntry.erase(count);
        }
        it = kept.erase(it);
        removed = true;
    }
    return removed;
}

void ChatBadges::add(const BadgeMark& mark)
{
    kept.append(mark);
    ++perEntry[mark.entryKey];
}

void ChatBadges::sum()
{
    // "First in the log": by the time of the message, then by the order the marks came, which is
    // the order of the log for messages of one time.
    BadgeSummary next;
    QSet<QString> reacted;
    for (const BadgeMark& mark : kept) {
        if (mark.kind == BadgeKind::Reaction) {
            ++next.reactions;
            next.emoji = mark.emoji;
            reacted.insert(mark.entryKey);
            if (next.reactionTarget.isEmpty() || mark.messageMs < next.reactionTargetMs) {
                next.reactionTarget = mark.entryKey;
                next.reactionTargetMs = mark.messageMs;
            }
        } else {
            ++next.mentions;
            if (next.mentionTarget.isEmpty() || mark.messageMs < next.mentionTargetMs) {
                next.mentionTarget = mark.entryKey;
                next.mentionTargetMs = mark.messageMs;
            }
        }
    }
    next.reactedMessages = reacted.size();
    summed = next;
}

bool reactionCounts(bool ours, bool fromUs, bool blocked)
{
    return ours && !fromUs && !blocked;
}

bool mentionsUs(const MentionFacts& facts)
{
    if (!facts.group || facts.ours || facts.isPrivate || facts.authorBlocked) {
        return false;
    }
    return facts.keyListed || facts.repliesToUs;
}

bool keyListed(const QString& words, const QStringList& ourKeys)
{
    return std::any_of(ourKeys.cbegin(), ourKeys.cend(),
                       [&words](const QString& key) { return mentionsKey(words, key); });
}

bool repliesToUs(const QString& words, const QStringList& ourKeys)
{
    ReplyMeta head;
    if (!readReplyHead(words, &head)) {
        return false;
    }
    const QString tail = keyTail(head.authorKey);
    if (tail.size() < 8) {
        return false;
    }
    return std::any_of(ourKeys.cbegin(), ourKeys.cend(), [&tail](const QString& key) {
        return key.size() >= 8 && keyTail(key) == tail;
    });
}

MentionEdit mentionAfterEdit(bool listed, bool unseen, bool mentionsUsNow)
{
    if (listed && !mentionsUsNow) {
        return MentionEdit::Drop;
    }
    if (!listed && unseen && mentionsUsNow) {
        return MentionEdit::Add;
    }
    return MentionEdit::None;
}

bool rowSeen(qint64 rowTop, qint64 rowBottom, qint64 viewTop, qint64 viewBottom, bool onScreen)
{
    if (!onScreen || rowBottom <= rowTop || viewBottom <= viewTop) {
        return false;
    }
    const qint64 inside = std::min(rowBottom, viewBottom) - std::max(rowTop, viewTop);
    return inside * 2 >= std::min(rowBottom - rowTop, viewBottom - viewTop);
}

QVector<RowFlag> rowFlags(int transit, int reactions, int mentions, int unread, bool pinned)
{
    QVector<RowFlag> flags;
    if (transit > 0) {
        flags.append(RowFlag::Transit);
    }
    if (reactions > 0) {
        flags.append(RowFlag::Reaction);
    }
    if (mentions > 0) {
        flags.append(RowFlag::Mention);
    }
    if (unread > 0) {
        flags.append(RowFlag::Unread);
    }
    if (pinned && reactions <= 0 && mentions <= 0 && unread <= 0) {
        flags.append(RowFlag::Pin);
    }
    return flags;
}

OpenAt openAt(int unread, bool hasMention, bool hasReaction)
{
    if (unread > 0) {
        return OpenAt::Unread;
    }
    if (hasMention) {
        return OpenAt::Mention;
    }
    return hasReaction ? OpenAt::Reaction : OpenAt::End;
}

} // namespace Air
