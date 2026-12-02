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

#include "airmessagemenu.h"

#include "src/model/chatlogitem.h"

#include <QStringList>

#include <algorithm>

namespace Air {

namespace {
const QString savedId = QStringLiteral("saved");
const QString friendPrefix = QStringLiteral("f:");
const QString groupPrefix = QStringLiteral("c:");
} // namespace

QVector<MessageAction> messageActions(const MessageFacts& facts)
{
    const bool text = facts.kind == MessageKind::Text;
    QVector<MessageAction> actions;
    if (facts.canReply) {
        actions.append(MessageAction::Reply);
    }
    if (facts.ours && facts.editable && text) {
        actions.append(MessageAction::Edit);
    }
    actions.append(facts.pinned ? MessageAction::Unpin : MessageAction::Pin);
    if (facts.hasWords) {
        actions.append(MessageAction::CopyText);
        if (!facts.link.isEmpty()) {
            actions.append(MessageAction::CopyLink);
        }
    } else if (facts.kind == MessageKind::Photo && facts.ready) {
        actions.append(MessageAction::CopyPhoto);
    }
    if (facts.hasWords && facts.canTranslate) {
        actions.append(MessageAction::Translate);
    }
    if (text ? facts.hasWords : facts.ready) {
        actions.append(MessageAction::Forward);
    }
    if (facts.ready) {
        actions.append(MessageAction::Delete);
    }
    if (facts.inGroup && !facts.ours && facts.canReport) {
        actions.append(MessageAction::Report);
    }
    actions.append(MessageAction::Select);
    return actions;
}

DeleteFacts::DeleteFacts(bool ours_, bool anchored_)
    : ours{ours_}
    , anchored{anchored_}
{
}

DeleteReach deleteReach(const QVector<DeleteFacts>& messages)
{
    if (messages.isEmpty()) {
        return DeleteReach::ForMe;
    }
    const bool everyone = std::all_of(messages.begin(), messages.end(), [](const DeleteFacts& one) {
        return one.ours && one.anchored;
    });
    return everyone ? DeleteReach::ForEveryone : DeleteReach::ForMe;
}

MessageFooter::MessageFooter(FooterState state_, qint64 atMs_)
    : state{state_}
    , atMs{atMs_}
{
}

bool MessageFooter::operator==(const MessageFooter& other) const
{
    return state == other.state && atMs == other.atMs;
}

MessageFooter messageFooter(const FooterFacts& facts)
{
    MessageFooter footer;
    if (!facts.ours || !facts.personal || facts.failed) {
        return footer;
    }
    if (facts.seenUpTo >= 0 && facts.timeMs <= facts.seenUpTo) {
        footer.state = FooterState::Read;
        footer.atMs = facts.readAtMs > 0 ? facts.readAtMs : -1;
        return footer;
    }
    if (facts.delivered) {
        footer.state = FooterState::Delivered;
        footer.atMs = facts.deliveredAtMs > 0 ? facts.deliveredAtMs : -1;
        return footer;
    }
    footer.state = FooterState::Sending;
    return footer;
}

QString forwardMark()
{
    // U+21AA and a space: iOS MessageReplyHelper.forwardMark; it travels and the other clients look for it.
    return QString(QChar(0x21AA)) + QLatin1Char(' ');
}

QString stripForwardHeaders(const QString& text)
{
    QStringList lines = text.split(QLatin1Char('\n'));
    const QString mark = forwardMark();
    while (!lines.isEmpty() && lines.first().trimmed().startsWith(mark)) {
        lines.removeFirst();
    }
    return lines.join(QLatin1Char('\n'));
}

ForwardedText readForward(const QString& text)
{
    ForwardedText forward;
    const QString mark = forwardMark();
    int start = 0;
    for (int end = text.indexOf(QLatin1Char('\n')); end >= 0;
         end = text.indexOf(QLatin1Char('\n'), start)) {
        const QStringRef line = text.midRef(start, end - start).trimmed();
        if (!line.startsWith(mark)) {
            break;
        }
        if (start == 0) {
            forward.source = line.mid(mark.size()).trimmed().toString();
        }
        start = end + 1;
    }
    if (text.midRef(start).trimmed().isEmpty()) {
        return ForwardedText();
    }
    forward.bodyStart = start;
    return forward;
}

ForwardRoute forwardRoute(const QString& entryId)
{
    ForwardRoute route;
    if (entryId == savedId) {
        route.kind = ForwardRoute::Kind::Saved;
    } else if (entryId.startsWith(friendPrefix) && entryId.size() > friendPrefix.size()) {
        route.kind = ForwardRoute::Kind::Friend;
        route.key = entryId.mid(friendPrefix.size());
    } else if (entryId.startsWith(groupPrefix) && entryId.size() > groupPrefix.size()) {
        route.kind = ForwardRoute::Kind::Group;
        route.key = entryId.mid(groupPrefix.size());
    }
    return route;
}

bool forwardTo(const QString& entryId, const QVector<ForwardItem>& items, const ForwardSinks& sinks)
{
    const ForwardRoute route = forwardRoute(entryId);
    if (route.kind == ForwardRoute::Kind::None) {
        return false;
    }
    const bool saved = route.kind == ForwardRoute::Kind::Saved;
    for (const ForwardItem& item : items) {
        if (!item.filePath.isEmpty()) {
            if (!saved && sinks.file) {
                sinks.file(route, item.filePath);
            }
            continue;
        }
        const QString body = stripForwardHeaders(item.body);
        if (body.trimmed().isEmpty() || !sinks.text) {
            continue;
        }
        sinks.text(route, saved ? body : forwardMark() + item.header + QLatin1Char('\n') + body);
    }
    return true;
}

QVector<Entry> forwardTargets(const QVector<Entry>& entries, bool withFiles)
{
    QVector<Entry> chats;
    Entry saved;
    bool hasSaved = false;
    for (const Entry& entry : entries) {
        if (entry.kind == EntryKind::Saved) {
            saved = entry;
            hasSaved = true;
        } else if (forwardRoute(entry.id).kind != ForwardRoute::Kind::None) {
            chats.append(entry);
        }
    }
    std::stable_sort(chats.begin(), chats.end(), [](const Entry& first, const Entry& second) {
        if (first.activity != second.activity) {
            return first.activity > second.activity;
        }
        return first.title.localeAwareCompare(second.title) < 0;
    });
    if (hasSaved && !withFiles) {
        chats.prepend(saved);
    }
    return chats;
}

bool findPinned(const IChatLog& log, const PinnedMessage& pin, PinnedFound* found)
{
    if (!pin.isPinned()) {
        return false;
    }
    const QString author = pin.authorKey.toUpper();
    bool any = false;
    qint64 nearest = pinnedNearMs + 1;
    PinnedFound best;
    log.entriesDated(
        pin.timeMs - pinnedNearMs, pin.timeMs + pinnedNearMs,
        [&author](const ChatLogItem& item) {
            return item.getContentType() != ChatLogItem::ContentType::systemMessage
                   && item.getSender().toString().toUpper() == author;
        },
        [&](const IChatLog::DatedPlace& at, const ChatLogItem& item) {
            const qint64 apart = qAbs(item.getTimestamp().toMSecsSinceEpoch() - pin.timeMs);
            if (apart >= nearest) {
                return;
            }
            nearest = apart;
            any = true;
            best.place = at;
            best.file = item.getContentType() == ChatLogItem::ContentType::fileTransfer;
            best.content = best.file ? item.getContentAsFile().file.fileName
                                     : item.getContentAsMessage().message.content;
        });
    if (any && found) {
        *found = best;
    }
    return any;
}

} // namespace Air
