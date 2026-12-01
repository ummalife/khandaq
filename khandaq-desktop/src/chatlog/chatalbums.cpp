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

#include "chatalbums.h"

#include "src/model/air/airlocation.h"
#include "src/model/air/airmodel.h"
#include "src/model/chatlogitem.h"

#include <QStringList>

#include <set>

ChatAlbums::ChatAlbums(const IChatLog& log_, bool personChat_)
    : log{log_}
    , personChat{personChat_}
{
}

bool ChatAlbums::rowOf(const IChatLog& log, ChatLogIdx idx, bool personChat, qint64 movedMs,
                       Air::Album::Row* row)
{
    if (!log.isShown(idx)
        || !rowOf(log.at(idx), !log.privateEntry(idx).isNull(), personChat, movedMs, row)) {
        return false;
    }
    row->n = static_cast<qint64>(idx.get());
    return true;
}

bool ChatAlbums::rowOf(const ChatLogItem& item, bool forOne, bool personChat, qint64 movedMs,
                       Air::Album::Row* row)
{
    const QDateTime time = item.getTimestamp();
    // KHANDAQ (01.12.2026): a text whose author is not confirmed (K-01) is nobody's caption, and a
    // file like that is in an album only with others like it, never in one of the member it names.
    const bool confirmed = !item.isAuthorUnconfirmed();
    row->author = confirmed ? item.getSender().toString()
                            : QStringLiteral("unconfirmed:") + item.getSender().toString();
    row->timeMs = time.isValid() ? time.toMSecsSinceEpoch() : 0;
    row->id.clear();
    row->plain = false;
    row->movedMs = -1;
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::fileTransfer:
        row->file = true;
        row->id = item.getContentAsFile().file.resumeFileId;
        row->movedMs = movedMs;
        return true;
    case ChatLogItem::ContentType::message: {
        const Message& message = item.getContentAsMessage().message;
        row->file = false;
        // A text of a group has no id its sender chose: only a person's caption carries a tag.
        if (personChat) {
            row->id = message.wireId;
        }
        Air::Location place;
        row->plain = confirmed && !message.isAction && !forOne
                     && !Air::messageLocation(message.content, place)
                     && !Air::plainMessageBody(message.content).trimmed().isEmpty();
        return true;
    }
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return false;
}

std::vector<ChatLogIdx> ChatAlbums::refresh(ChatLogIdx first, ChatLogIdx end, qint64 nowMs)
{
    std::vector<ChatLogIdx> entries;
    first = std::max(first, log.getFirstIdx());
    end = std::min(end, log.getNextIdx());
    for (ChatLogIdx idx = first; idx < end; ++idx) {
        entries.push_back(idx);
    }
    return refresh(entries, nowMs);
}

std::vector<ChatLogIdx> ChatAlbums::refresh(const std::vector<ChatLogIdx>& entries, qint64 nowMs)
{
    std::map<ChatLogIdx, QString> before;
    for (const auto& entry : anchorByEntry) {
        before[entry.first] = partOf(entry.first);
    }

    QVector<Air::Album::Row> rows;
    for (const ChatLogIdx idx : entries) {
        Air::Album::Row row;
        if (idx >= log.getFirstIdx() && idx < log.getNextIdx()
            && rowOf(log, idx, personChat, movedMs.value(idx.get(), -1), &row)) {
            rows.append(row);
        }
    }
    assembly = Air::Album::assemble(personChat, nowMs, rows);
    gridByAnchor.clear();
    anchorByEntry.clear();
    hidden.clear();
    for (int i = 0; i < assembly.grids.size(); ++i) {
        const Air::Album::Grid& grid = assembly.grids.at(i);
        const ChatLogIdx anchor(static_cast<size_t>(grid.anchor));
        gridByAnchor[anchor] = i;
        anchorByEntry[anchor] = anchor;
        QVector<qint64> parts = grid.items;
        parts += grid.copies;
        parts.append(grid.caption);
        for (const qint64 part : parts) {
            if (part >= 0) {
                anchorByEntry[ChatLogIdx(static_cast<size_t>(part))] = anchor;
            }
        }
    }
    for (const qint64 entry : assembly.hidden) {
        const ChatLogIdx idx(static_cast<size_t>(entry));
        hidden[idx] = true;
        // A copy of the only item left hides as well, and stands for itself.
        anchorByEntry.emplace(idx, idx);
    }

    std::set<ChatLogIdx> changed;
    for (const auto& entry : before) {
        if (partOf(entry.first) != entry.second) {
            changed.insert(entry.first);
        }
    }
    for (const auto& entry : anchorByEntry) {
        if (before.find(entry.first) == before.end() && !partOf(entry.first).isEmpty()) {
            changed.insert(entry.first);
        }
    }
    return std::vector<ChatLogIdx>(changed.cbegin(), changed.cend());
}

void ChatAlbums::moved(ChatLogIdx idx, qint64 nowMs)
{
    movedMs.insert(idx.get(), nowMs);
}

void ChatAlbums::clear()
{
    assembly = Air::Album::Assembly();
    gridByAnchor.clear();
    anchorByEntry.clear();
    hidden.clear();
    movedMs.clear();
}

const Air::Album::Grid* ChatAlbums::gridAt(ChatLogIdx idx) const
{
    const auto found = gridByAnchor.find(idx);
    return found == gridByAnchor.end() ? nullptr : &assembly.grids.at(found->second);
}

const Air::Album::Grid* ChatAlbums::gridOf(ChatLogIdx idx) const
{
    return gridAt(anchorOf(idx));
}

ChatLogIdx ChatAlbums::anchorOf(ChatLogIdx idx) const
{
    const auto found = anchorByEntry.find(idx);
    return found == anchorByEntry.end() ? idx : found->second;
}

bool ChatAlbums::hides(ChatLogIdx idx) const
{
    return hidden.find(idx) != hidden.end();
}

qint64 ChatAlbums::quietAtMs() const
{
    return assembly.quietAtMs;
}

QString ChatAlbums::partOf(ChatLogIdx idx) const
{
    if (hides(idx)) {
        return QStringLiteral("hidden");
    }
    const Air::Album::Grid* const grid = gridAt(idx);
    if (!grid) {
        return QString();
    }
    QStringList cells;
    for (const qint64 cell : grid->cells) {
        cells.append(QString::number(cell));
    }
    return QStringLiteral("grid %1 caption %2")
        .arg(cells.join(QLatin1Char(',')))
        .arg(grid->caption);
}
