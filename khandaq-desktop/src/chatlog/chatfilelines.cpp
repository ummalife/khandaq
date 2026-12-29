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

#include "chatfilelines.h"

#include "src/model/air/airlocation.h"
#include "src/model/air/airmedia.h"
#include "src/widget/air/airstrings.h"

#include <algorithm>
#include <set>

ChatFileLines::ChatFileLines(const IChatLog& log_, bool personChat_)
    : log(log_)
    , personChat(personChat_)
{
}

bool ChatFileLines::rowOf(const ChatLogItem& item, bool forOne, bool personChat,
                          Air::FileLine::Row* row)
{
    const QDateTime time = item.getTimestamp();
    // An author nobody confirmed (K-01) has a line only with a file like that, as with an album.
    row->author = item.isAuthorUnconfirmed()
                      ? QStringLiteral("unconfirmed:") + item.getSender().toString()
                      : item.getSender().toString();
    row->ms = time.isValid() ? time.toMSecsSinceEpoch() : 0;
    row->id.clear();
    row->text.clear();
    row->aside = false;
    switch (item.getContentType()) {
    case ChatLogItem::ContentType::fileTransfer:
        row->file = true;
        row->id = item.getContentAsFile().file.resumeFileId;
        // A row whose time is not known ties nothing.
        row->aside = row->ms <= 0;
        return true;
    case ChatLogItem::ContentType::message: {
        const Message& message = item.getContentAsMessage().message;
        row->file = false;
        // A text of a group has no id its sender chose: only a person's line carries a tag.
        if (personChat) {
            row->id = message.wireId;
        }
        row->text = AirStrings::transcriptWords(message.content);
        Air::Location place;
        row->aside = message.isAction || forOne || row->ms <= 0
                     || Air::messageLocation(message.content, place);
        return true;
    }
    case ChatLogItem::ContentType::systemMessage:
        break;
    }
    return false;
}

std::vector<ChatLogIdx> ChatFileLines::refresh(const std::vector<ChatLogIdx>& entries)
{
    std::map<ChatLogIdx, QString> before;
    for (const auto& entry : lineByFile) {
        before[entry.first] = partOf(entry.first);
        before[entry.second] = partOf(entry.second);
    }

    struct Read
    {
        ChatLogIdx idx;
        Air::FileLine::Row row;
    };
    std::vector<Read> read;
    for (const ChatLogIdx idx : entries) {
        if (idx < log.getFirstIdx() || idx >= log.getNextIdx() || !log.isShown(idx)) {
            continue;
        }
        Read one{idx, Air::FileLine::Row()};
        if (rowOf(log.at(idx), !log.privateEntry(idx).isNull(), personChat, &one.row)) {
            read.push_back(one);
        }
    }
    if (!personChat) {
        // In the order a group shows them: by their time, then by their place in the log.
        std::stable_sort(read.begin(), read.end(), [](const Read& a, const Read& b) {
            return std::make_pair(a.row.ms, a.idx) < std::make_pair(b.row.ms, b.idx);
        });
    }
    QVector<Air::FileLine::Row> rows;
    rows.reserve(static_cast<int>(read.size()));
    for (const Read& one : read) {
        rows.append(one.row);
    }
    const QVector<int> lines = Air::FileLine::linesOf(rows, !personChat);

    lineByFile.clear();
    fileByLine.clear();
    words.clear();
    for (int i = 0; i < lines.size(); ++i) {
        // An album draws its line itself: its caption (ChatAlbums).
        if (lines.at(i) < 0
            || Air::FileLine::readTag(rows.at(i).id).kind == Air::FileLine::Tag::Kind::Album) {
            continue;
        }
        const ChatLogIdx file = read.at(static_cast<size_t>(i)).idx;
        const ChatLogIdx line = read.at(static_cast<size_t>(lines.at(i))).idx;
        lineByFile[file] = line;
        fileByLine[line] = file;
        words[file] = rows.at(lines.at(i)).text;
    }

    std::set<ChatLogIdx> changed;
    for (const auto& entry : before) {
        if (partOf(entry.first) != entry.second) {
            changed.insert(entry.first);
        }
    }
    for (const auto& entry : lineByFile) {
        for (const ChatLogIdx part : {entry.first, entry.second}) {
            if (before.find(part) == before.end()) {
                changed.insert(part);
            }
        }
    }
    return std::vector<ChatLogIdx>(changed.cbegin(), changed.cend());
}

void ChatFileLines::clear()
{
    lineByFile.clear();
    fileByLine.clear();
    words.clear();
}

bool ChatFileLines::lineOf(ChatLogIdx idx, ChatLogIdx* line) const
{
    const auto found = lineByFile.find(idx);
    if (found == lineByFile.end()) {
        return false;
    }
    *line = found->second;
    return true;
}

bool ChatFileLines::fileOf(ChatLogIdx idx, ChatLogIdx* file) const
{
    const auto found = fileByLine.find(idx);
    if (found == fileByLine.end()) {
        return false;
    }
    *file = found->second;
    return true;
}

const std::map<ChatLogIdx, ChatLogIdx>& ChatFileLines::files() const
{
    return lineByFile;
}

bool ChatFileLines::isPictureLine(ChatLogIdx idx) const
{
    ChatLogIdx file{0};
    if (!fileOf(idx, &file)) {
        return false;
    }
    const Air::FileKind kind = Air::fileKindOf(log.at(file).getContentAsFile().file.fileName);
    const QString& raw = log.at(idx).getContentAsMessage().message.content;
    const QString said = Air::FileLine::lineWords(AirStrings::transcriptWords(raw));
    const bool picture = kind == Air::FileKind::Photo || kind == Air::FileKind::Video;
    return picture && !said.trimmed().isEmpty();
}

bool ChatFileLines::isCaptionOf(const IChatLog& log, const ChatFileLines* lines, bool personChat,
                                bool groupChat, ChatLogIdx fileIdx, ChatLogIdx idx,
                                const std::function<Air::RunKey(const ChatLogItem&)>& keyOf)
{
    const ChatLogItem& fileItem = log.at(fileIdx);
    const ChatLogItem& item = log.at(idx);
    if (fileItem.getContentType() != ChatLogItem::ContentType::fileTransfer
        || item.getContentType() != ChatLogItem::ContentType::message) {
        return false;
    }
    const Message& message = item.getContentAsMessage().message;
    if (message.isAction || (groupChat && !log.privateEntry(idx).isNull())) {
        return false;
    }
    // KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded picture's
    // caption is the words of its line; it takes no other, and a line is no other picture's.
    ChatLogIdx line{0};
    if (lines && lines->lineOf(fileIdx, &line)) {
        return line == idx && lines->isPictureLine(idx);
    }
    ChatLogIdx file{0};
    if ((lines && lines->fileOf(idx, &file))
        || Air::FileLine::saysALineFollows(fileItem.getContentAsFile().file.resumeFileId)
        || (personChat && Air::FileLine::isLineTag(message.wireId))) {
        return false;
    }
    // KHANDAQ (01.12.2026): nobody knows whose words an author who is not confirmed said (K-01).
    if (fileItem.isAuthorUnconfirmed() || item.isAuthorUnconfirmed()) {
        return false;
    }
    return Air::isCaption(keyOf(fileItem), fileItem.getContentAsFile().file.fileName, keyOf(item),
                          message.content);
}

QString ChatFileLines::partOf(ChatLogIdx idx) const
{
    const auto line = lineByFile.find(idx);
    if (line != lineByFile.end()) {
        const auto said = words.find(idx);
        return QStringLiteral("file %1 ").arg(line->second.get())
               + (said == words.end() ? QString() : said->second);
    }
    const auto file = fileByLine.find(idx);
    return file == fileByLine.end() ? QString()
                                    : QStringLiteral("line %1").arg(file->second.get());
}
