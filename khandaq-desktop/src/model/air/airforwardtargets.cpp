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

#include "airforwardtargets.h"

#include <QFileInfo>
#include <QSet>

#include <algorithm>
#include <limits>
#include <tuple>

namespace Air {

namespace {
/** The block of a chat in the order of the picker, and its place in that block. */
std::tuple<int, qint64> blockOf(const Entry& entry)
{
    if (entry.kind == EntryKind::Saved) {
        return std::make_tuple(0, qint64{0});
    }
    if (entry.pinned) {
        // The chats the person pinned, the one pinned last first, then those the product pins.
        return std::make_tuple(
            1, qint64{entry.pinIndex >= 0 ? entry.pinIndex : std::numeric_limits<int>::max()});
    }
    if (entry.activity > 0) {
        return std::make_tuple(2, -entry.activity);
    }
    return std::make_tuple(3, qint64{0});
}

bool rowBefore(const ForwardChat& first, const ForwardChat& second)
{
    const auto firstBlock = blockOf(first.entry);
    const auto secondBlock = blockOf(second.entry);
    if (firstBlock != secondBlock) {
        return firstBlock < secondBlock;
    }
    // QString compares UTF-16 code units, as the other clients are told to.
    const QString firstFolded = fold(first.entry.title);
    const QString secondFolded = fold(second.entry.title);
    if (firstFolded != secondFolded) {
        return firstFolded < secondFolded;
    }
    if (first.entry.title != second.entry.title) {
        return first.entry.title < second.entry.title;
    }
    return first.entry.id < second.entry.id;
}

bool isListed(const ForwardChat& chat, const QString& privateOf)
{
    return chat.gone == ForwardChat::Gone::None && (privateOf.isEmpty() || chat.entry.id != privateOf);
}

ForwardFacts::Kind kindOf(const ForwardItem& item)
{
    if (!item.albumPaths.isEmpty()) {
        return ForwardFacts::Kind::Album;
    }
    if (!item.filePath.isEmpty()) {
        return ForwardFacts::Kind::File;
    }
    return ForwardFacts::Kind::Text;
}
} // namespace

bool forwardTitleMatches(const QString& title, const QString& query)
{
    const QString needle = fold(query.trimmed());
    return needle.isEmpty() || fold(title).contains(needle);
}

QVector<ForwardChat> forwardRows(const QVector<ForwardChat>& chats, const QString& privateOf,
                                 const QString& query)
{
    QVector<ForwardChat> rows;
    for (const ForwardChat& chat : chats) {
        if (isListed(chat, privateOf) && forwardTitleMatches(chat.entry.title, query)) {
            rows.append(chat);
        }
    }
    std::stable_sort(rows.begin(), rows.end(), rowBefore);
    return rows;
}

QStringList forwardMarked(const QStringList& chosen, const QVector<ForwardChat>& chats,
                          const QString& privateOf)
{
    QSet<QString> listed;
    for (const ForwardChat& chat : chats) {
        if (isListed(chat, privateOf)) {
            listed.insert(chat.entry.id);
        }
    }
    QStringList marked;
    for (const QString& id : chosen) {
        if (listed.contains(id)) {
            marked.append(id);
        }
    }
    return marked;
}

ForwardTap oneChatTap(QStringList* chosen, const ForwardChat& chat)
{
    if (!chosen->contains(chat.entry.id) && chat.refusal.isEmpty()) {
        chosen->clear();
    }
    return forwardTap(chosen, chat);
}

bool takesPersonalSend(bool friendNow, bool blocked)
{
    return friendNow && !blocked;
}

ForwardTap forwardTap(QStringList* chosen, const ForwardChat& chat)
{
    if (chosen->removeAll(chat.entry.id) > 0) {
        return ForwardTap::Unmarked;
    }
    if (!chat.refusal.isEmpty()) {
        return ForwardTap::Dimmed;
    }
    if (chosen->size() >= forwardMaxChats) {
        return ForwardTap::Full;
    }
    chosen->append(chat.entry.id);
    return ForwardTap::Marked;
}

bool ForwardSend::operator==(const ForwardSend& other) const
{
    return kind == other.kind && message == other.message && toSaved == other.toSaved
           && words == other.words;
}

ForwardPlan forwardPlan(const QStringList& chosen, const QVector<ForwardFacts>& messages,
                        const QString& comment)
{
    ForwardPlan plan;
    const QString words = comment.trimmed();
    for (const ForwardFacts& message : messages) {
        if (message.gone) {
            ++plan.deleted;
        }
    }
    for (const QString& id : chosen) {
        const ForwardRoute::Kind route = forwardRoute(id).kind;
        if (route == ForwardRoute::Kind::None) {
            // An id that names no chat takes nothing.
            continue;
        }
        ForwardChatPlan chat;
        chat.id = id;
        const bool toSaved = route == ForwardRoute::Kind::Saved;
        if (!words.isEmpty()) {
            ForwardSend send;
            send.kind = ForwardSend::Kind::Comment;
            send.words = words;
            chat.sends.append(send);
        }
        for (int i = 0; i < messages.size(); ++i) {
            const ForwardFacts& message = messages.at(i);
            if (message.gone) {
                continue;
            }
            ForwardSend send;
            send.message = i;
            switch (message.kind) {
            case ForwardFacts::Kind::Text:
            case ForwardFacts::Kind::Location:
                send.kind = ForwardSend::Kind::Text;
                send.toSaved = toSaved;
                break;
            case ForwardFacts::Kind::File:
                send.kind = ForwardSend::Kind::File;
                break;
            case ForwardFacts::Kind::Album:
                send.kind = ForwardSend::Kind::Album;
                break;
            }
            chat.sends.append(send);
        }
        if (!chat.sends.isEmpty()) {
            plan.chats.append(chat);
        }
    }
    return plan;
}

QVector<ForwardFacts> forwardFactsOf(const QVector<ForwardItem>& items,
                                     const std::function<bool(const ForwardItem&)>& stillThere)
{
    QVector<ForwardFacts> facts;
    for (const ForwardItem& item : items) {
        ForwardFacts one;
        one.kind = kindOf(item);
        one.gone = stillThere && !stillThere(item);
        facts.append(one);
    }
    return facts;
}

bool ForwardPiece::operator==(const ForwardPiece& other) const
{
    return kind == other.kind && text == other.text && paths == other.paths && names == other.names
           && line == other.line;
}

QString forwardFileName(const QString& name, const QString& path)
{
    if (name.isEmpty() || name == QStringLiteral(".") || name.contains(QLatin1Char('/'))
        || name.contains(QLatin1Char('\\')) || name.contains(QStringLiteral(".."))) {
        return QFileInfo(path).fileName();
    }
    return name;
}

namespace {
/**
 * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line a file or an album
 * of item goes with, the header its row writes from the line it came with and the words of its
 * caption; empty for none: one that came from no chat, and one of ours into Saved Messages.
 */
QString lineOf(const ForwardItem& item, bool toSaved, const ForwardWords& words)
{
    if (item.entries.isEmpty()) {
        return QString();
    }
    const QString line = writeForwardLine(item.row, item.line, item.row.text, toSaved, words);
    return forwardLineHeaders(line).said.isEmpty() ? QString() : line;
}
} // namespace

QVector<ForwardPiece> forwardPieces(const ForwardChatPlan& chat, const QVector<ForwardItem>& items,
                                    const ForwardWords& words)
{
    // KHANDAQ (inbox #171): Saved Messages keep the line a file has there.
    const bool toSaved = forwardRoute(chat.id).kind == ForwardRoute::Kind::Saved;
    QVector<ForwardPiece> pieces;
    for (const ForwardSend& send : chat.sends) {
        ForwardPiece piece;
        if (send.kind == ForwardSend::Kind::Comment) {
            piece.text = send.words;
            pieces.append(piece);
            continue;
        }
        if (send.message < 0 || send.message >= items.size()) {
            continue;
        }
        const ForwardItem& item = items.at(send.message);
        switch (send.kind) {
        case ForwardSend::Kind::Comment:
            break;
        case ForwardSend::Kind::Text:
            piece.text = writeForward(item.row, send.toSaved, words);
            if (piece.text.isEmpty()) {
                continue;
            }
            break;
        case ForwardSend::Kind::File:
            piece.kind = ForwardPiece::Kind::File;
            piece.paths = QStringList{item.filePath};
            if (!item.fileName.isEmpty()) {
                piece.names = QStringList{item.fileName};
            }
            // KHANDAQ (inbox #153): the caption of a photo or a video, which goes right after it.
            piece.text = item.row.text;
            piece.line = lineOf(item, toSaved, words);
            break;
        case ForwardSend::Kind::Album:
            // DESIGN-media-albums.md: one album with a new id and its caption; KHANDAQ (inbox
            // #171) its caption its line, which says whom it came from.
            piece.kind = ForwardPiece::Kind::Album;
            piece.text = item.row.text;
            piece.paths = item.albumPaths;
            piece.line = lineOf(item, toSaved, words);
            break;
        }
        pieces.append(piece);
    }
    return pieces;
}

QVector<ForwardOutcome> forwardEach(
    const ForwardPlan& plan, const QVector<ForwardItem>& items, const ForwardWords& words,
    const std::function<ForwardOutcome(const QString& id, const QVector<ForwardPiece>& pieces)>& take)
{
    QVector<ForwardOutcome> outcomes;
    for (const ForwardChatPlan& chat : plan.chats) {
        ForwardOutcome outcome = take(chat.id, forwardPieces(chat, items, words));
        outcome.id = chat.id;
        outcomes.append(outcome);
    }
    return outcomes;
}

bool ForwardToastLine::operator==(const ForwardToastLine& other) const
{
    return kind == other.kind && count == other.count && title == other.title
           && refusal == other.refusal;
}

ForwardResult forwardResult(const QVector<ForwardOutcome>& outcomes, int deleted)
{
    ForwardResult result;
    const int went =
        static_cast<int>(std::count_if(outcomes.begin(), outcomes.end(),
                                       [](const ForwardOutcome& outcome) { return outcome.went; }));
    const bool one = outcomes.size() == 1;
    if (one && went > 0) {
        result.open = outcomes.first().id;
    }
    if (!one && went > 0) {
        ForwardToastLine line;
        line.kind = ForwardToastLine::Kind::Forwarded;
        line.count = went;
        result.lines.append(line);
    }
    for (const ForwardOutcome& outcome : outcomes) {
        if (outcome.went && outcome.refusal.isEmpty()) {
            continue;
        }
        ForwardToastLine line;
        line.kind = ForwardToastLine::Kind::NotSent;
        line.title = outcome.title;
        line.refusal = outcome.refusal;
        result.lines.append(line);
        result.held = true;
    }
    if (deleted > 0) {
        ForwardToastLine line;
        line.kind = ForwardToastLine::Kind::Deleted;
        result.lines.append(line);
    }
    result.sound = went > 0;
    return result;
}

} // namespace Air
