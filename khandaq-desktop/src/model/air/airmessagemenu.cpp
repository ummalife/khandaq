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

#include "src/model/air/airmessagemarks.h"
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
    const bool album = facts.kind == MessageKind::Album;
    QVector<MessageAction> actions;
    if (facts.canReply) {
        actions.append(MessageAction::Reply);
    }
    if ((facts.ours && facts.editable && text) || facts.editsCaption) {
        actions.append(MessageAction::Edit);
    }
    actions.append(facts.pinned ? MessageAction::Unpin : MessageAction::Pin);
    // KHANDAQ (parity MSG-29): a photo with a caption copies its words, wherever its menu opened;
    // Copy Photo is for a photo without words that is here.
    if (facts.hasWords) {
        actions.append(album ? MessageAction::CopyCaption : MessageAction::CopyText);
        if (!facts.link.isEmpty()) {
            actions.append(MessageAction::CopyLink);
        }
    } else if (facts.kind == MessageKind::Photo && facts.here) {
        actions.append(MessageAction::CopyPhoto);
    }
    if (facts.hasWords && facts.canTranslate) {
        actions.append(MessageAction::Translate);
    }
    if (text ? facts.hasWords : facts.here) {
        actions.append(MessageAction::Forward);
    }
    // KHANDAQ (parity MSG-29, MESSAGE-MENU.md 2.3): an album's own items after Forward, whether
    // or not it may be answered.
    if (album) {
        if (facts.album.showable) {
            actions.append(MessageAction::ShowAll);
        } else if (facts.album.waiting) {
            actions.append(MessageAction::DownloadAll);
        }
        if (facts.album.savable) {
            actions.append(MessageAction::SaveAll);
        }
        if (facts.album.failed) {
            actions.append(MessageAction::SendAgain);
        }
        if (facts.album.going) {
            actions.append(MessageAction::CancelSending);
        }
    }
    // KHANDAQ (parity MSG-29): in transit and of a file not here too: it stops what still goes.
    actions.append(MessageAction::Delete);
    if (facts.inGroup && !facts.ours && facts.canReport) {
        actions.append(MessageAction::Report);
    }
    actions.append(MessageAction::Select);
    return actions;
}

FileStop fileStopOnDelete(bool incoming, ToxFile::FileStatus status)
{
    switch (status) {
    case ToxFile::FINISHED:
    case ToxFile::BROKEN:
    case ToxFile::CANCELED:
        return FileStop::None;
    case ToxFile::INITIALIZING:
        return incoming ? FileStop::Decline : FileStop::CancelSending;
    case ToxFile::TRANSMITTING:
    case ToxFile::PAUSED:
        break;
    }
    return incoming ? FileStop::CancelReceiving : FileStop::CancelSending;
}

EditWay editWay(const EditFacts& facts)
{
    // KHANDAQ (inbox #154, MESSAGE-TIME-AND-EDITS.md 3.1, 1): a forwarded text never, ours and a
    // note's too: its words are those of whom its line names.
    if (facts.kind != EditFacts::Kind::Text || !facts.wordsApart || facts.forwarded) {
        return EditWay::None;
    }
    if (facts.chat == EditFacts::Chat::Saved) {
        return EditWay::Local;
    }
    if (!facts.ours || facts.groupPrivate) {
        return EditWay::None;
    }
    switch (facts.state) {
    case EditFacts::State::Queued:
        return EditWay::InPlace;
    case EditFacts::State::Reached:
        // KHANDAQ (task 50, MESSAGE-TIME-AND-EDITS.md version 9): a text that went whole in chunks
        // is one message with one hash, edited as any other.
        return facts.ageMs < editWindowMs ? EditWay::Packet : EditWay::None;
    case EditFacts::State::Left:
    case EditFacts::State::Failed:
        break;
    }
    return EditWay::None;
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

MessageFooter::MessageFooter(FooterState state_, qint64 atMs_, EntryStatus mark_)
    : state{state_}
    , atMs{atMs_}
    , mark{mark_}
{
}

bool MessageFooter::operator==(const MessageFooter& other) const
{
    return state == other.state && atMs == other.atMs && mark == other.mark;
}

MessageFooter messageFooter(const FooterFacts& facts)
{
    MessageFooter footer;
    if (!facts.ours || !facts.personal) {
        return footer;
    }
    // KHANDAQ (parity MSG-30, MESSAGE-MENU.md 3.2): the words of the mark the log shows.
    switch (facts.mark) {
    case EntryStatus::Transit:
    case EntryStatus::Sending:
        footer.state = FooterState::Sending;
        break;
    case EntryStatus::Sent:
        footer.state = FooterState::Sent;
        break;
    case EntryStatus::Delivered:
        footer.state = FooterState::Delivered;
        footer.atMs = facts.deliveredAtMs > 0 ? facts.deliveredAtMs : -1;
        break;
    case EntryStatus::Seen:
        footer.state = FooterState::Read;
        footer.atMs = facts.readAtMs > 0 ? facts.readAtMs : -1;
        break;
    case EntryStatus::Failed:
    case EntryStatus::None:
        return footer;
    }
    footer.mark = facts.mark;
    return footer;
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

AttachMenu attachItems(const AttachFacts& facts)
{
    AttachMenu menu;
    if (facts.phone) {
        menu.items.append(AttachItem::Gallery);
    }
    if (facts.camera) {
        menu.items.append(AttachItem::Camera);
        if (facts.cameraOneKind) {
            menu.items.append(AttachItem::Video);
        }
    }
    menu.items.append(AttachItem::File);
    if (facts.location) {
        menu.items.append(AttachItem::Location);
    }
    if (!facts.phone) {
        menu.items.append(AttachItem::Screenshot);
    }
    menu.groupLimit = facts.group;
    return menu;
}

QVector<RowItem> rowItems(const RowFacts& facts)
{
    if (facts.kind == RowKind::Contact) {
        return {RowItem::InviteToGroup, RowItem::Rename, RowItem::RemoveContact};
    }
    QVector<RowItem> items;
    // Khandaq Community is pinned by the product: no Pin, no Unpin.
    if (facts.kind != RowKind::Community) {
        items.append(facts.pinned ? RowItem::Unpin : RowItem::Pin);
    }
    if (facts.kind == RowKind::Saved) {
        return items + QVector<RowItem>{RowItem::Select, RowItem::Delete};
    }
    const bool person = facts.kind == RowKind::Person;
    const bool group = facts.kind == RowKind::Group || facts.kind == RowKind::Community;
    const bool present = person || facts.joined;
    if (present) {
        items.append(RowItem::Mute);
    }
    items.append(facts.favorite ? RowItem::Unfavorite : RowItem::Favorite);
    if (present) {
        items.append(RowItem::Wallpaper);
    }
    items.append(RowItem::Info);
    items.append(RowItem::Select);
    if (person) {
        items.append(RowItem::InviteToGroup);
    }
    if (group && present && facts.sharesKey) {
        items.append(RowItem::CopyGroupId);
    }
    if (person || (facts.kind == RowKind::Group && present && facts.renames)) {
        items.append(RowItem::Rename);
    }
    if (group && present) {
        items.append(RowItem::LeaveGroup);
    }
    items.append(RowItem::Delete);
    if (person) {
        items.append(RowItem::RemoveContact);
    }
    return items;
}

bool rowItemIsLast(RowItem item)
{
    return item == RowItem::LeaveGroup || item == RowItem::Delete || item == RowItem::RemoveContact;
}

} // namespace Air
