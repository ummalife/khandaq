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

#include "notes.h"

#include "src/core/icoreidhandler.h"
#include "src/model/sessionchatlog.h"
#include "src/model/air/airfilesteps.h"
#include "src/persistence/outbox.h"
#include "src/widget/air/aircircleplayer.h"
#include "src/widget/air/airmediaparts.h"
#include "src/widget/form/chatform.h"

#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QThread>
#include <QtConcurrent/QtConcurrentRun>

void NotesChat::setName(const QString& name_)
{
    if (name == name_) {
        return;
    }
    name = name_;
    emit displayedNameChanged(name);
}

QString NotesChat::getDisplayedName() const
{
    return name;
}

QString NotesChat::getDisplayedName(const ToxPk& contact) const
{
    std::ignore = contact;
    return name;
}

uint32_t NotesChat::getId() const
{
    return 0;
}

const ChatId& NotesChat::getPersistentId() const
{
    return id;
}

void NotesChat::setEventFlag(bool flag)
{
    std::ignore = flag;
}

bool NotesChat::getEventFlag() const
{
    return false;
}

NotesDispatcher::NotesDispatcher(SavedNotes* notes_)
    : notes{notes_}
{
}

QString NotesDispatcher::storedText(bool isAction, const QString& content)
{
    return isAction ? ChatForm::ACTION_PREFIX + content : content;
}

std::pair<DispatchedMessageId, DispatchedMessageId> NotesDispatcher::sendMessage(bool isAction,
                                                                                 const QString& content)
{
    Message message;
    message.isAction = isAction;
    message.content = content;
    message.timestamp = QDateTime::currentDateTime();
    const qint64 noteId = notes ? notes->add(message.timestamp, storedText(isAction, content)) : -1;

    const DispatchedMessageId id = nextId++;
    if (log) {
        // The log puts the note at its next index as it takes messageSent below.
        noteIds[log->getNextIdx()] = noteId;
    }
    // Nothing travels: the note is written as soon as it is stored.
    emit messageSent(id, message);
    emit messageComplete(id);
    return {id, id};
}

ToxFile NotesDispatcher::savedFile(const QString& fileName, const QString& path, qint64 size,
                                   const QByteArray& fileId)
{
    ToxFile file(0, 0, fileName, path, static_cast<uint64_t>(qMax<qint64>(0, size)),
                 ToxFile::SENDING);
    file.status = ToxFile::FINISHED;
    file.resumeFileId = fileId;
    return file;
}

void NotesDispatcher::setSavedFolder(const QString& folder_)
{
    folder = folder_;
}

QString NotesDispatcher::savedFolder() const
{
    return folder;
}

void NotesDispatcher::moveSavedFolder(const QString& folder_)
{
    const QString from = folder;
    folder = folder_;
    if (from.isEmpty() || from == folder || !log) {
        return;
    }
    for (auto& file : filePaths) {
        file.second = QDir(folder).filePath(QFileInfo(file.second).fileName());
    }
    log->retargetFiles(QDir(from).absolutePath(), QDir(folder).absolutePath());
}

void NotesDispatcher::addFile(const QString& fileName, const QString& path, qint64 size,
                              const QByteArray& fileId)
{
    const QDateTime now = QDateTime::currentDateTime();
    // The database keeps the name of the copy in the folder: it moves with the folder.
    const qint64 noteId =
        notes ? notes->addFile(now, fileName, QFileInfo(path).fileName(), size, fileId) : -1;
    if (!log) {
        return;
    }
    ChatLogFile entry{now, savedFile(fileName, path, size, fileId), {}};
    const ChatLogIdx idx = log->appendFile(self, entry);
    noteIds[idx] = noteId;
    filePaths[idx] = path;
}

bool NotesDispatcher::isFileNote(ChatLogIdx idx) const
{
    return filePaths.find(idx) != filePaths.end();
}

bool NotesDispatcher::hasNote(ChatLogIdx idx) const
{
    return noteIds.find(idx) != noteIds.end();
}

bool NotesDispatcher::removeNote(ChatLogIdx idx)
{
    const auto found = noteIds.find(idx);
    if (found == noteIds.end() || !log) {
        return false;
    }
    if (notes && found->second >= 0) {
        notes->remove(found->second);
    }
    noteIds.erase(found);
    log->hideItem(idx);
    // KHANDAQ (task 14, desktop part 2, G6): the copy of a note's file goes with it, off the
    // window's thread.
    const auto file = filePaths.find(idx);
    if (file != filePaths.end()) {
        const QString path = file->second;
        filePaths.erase(file);
        // KHANDAQ (13.12.2026): a note or a circle just heard lets go of its file first: Windows
        // removes no file that is open, and the copy of a note heard stayed.
        AirVoicePlayer::instance().release(path);
        AirCirclePlayer::instance().release(path);
        std::ignore = QtConcurrent::run(&Air::fileReads(), [path] {
            // KHANDAQ (13.12.2026): a read the players cancelled may still hold it a moment (an
            // emulated or loaded machine), and Windows removes no file that is open: it is tried
            // again for two seconds, off the window's thread.
            for (int attempt = 0; attempt < 40; ++attempt) {
                if (QFile::remove(path) || !QFileInfo::exists(path)) {
                    return;
                }
                QThread::msleep(50);
            }
            qWarning() << "removeNote: could not delete the copy of a saved file";
        });
    }
    return true;
}

std::vector<ChatLogIdx> NotesDispatcher::noteIndexes() const
{
    std::vector<ChatLogIdx> indexes;
    indexes.reserve(noteIds.size());
    for (const auto& note : noteIds) {
        indexes.push_back(note.first);
    }
    return indexes;
}

QString NotesDispatcher::editableText(ChatLogIdx idx) const
{
    if (!hasNote(idx) || !log || !log->isShown(idx)) {
        return QString();
    }
    const ChatLogItem& item = log->at(idx);
    if (item.getContentType() != ChatLogItem::ContentType::message) {
        return QString();
    }
    const Message& message = item.getContentAsMessage().message;
    return storedText(message.isAction, message.content);
}

bool NotesDispatcher::editNote(ChatLogIdx idx, bool isAction, const QString& content)
{
    const auto found = noteIds.find(idx);
    if (found == noteIds.end() || !log || content.trimmed().isEmpty()) {
        return false;
    }
    const QDateTime now = QDateTime::currentDateTime();
    if (!log->editOwnMessage(idx, isAction, content,
                             static_cast<quint32>(now.toMSecsSinceEpoch() / 1000))) {
        return false;
    }
    if (notes && found->second >= 0) {
        notes->edit(found->second, storedText(isAction, content), now);
    }
    return true;
}

std::pair<DispatchedMessageId, DispatchedMessageId>
NotesDispatcher::sendExtendedMessage(const QString& content, ExtensionSet extensions)
{
    std::ignore = extensions;
    return sendMessage(false, content);
}

std::unique_ptr<SessionChatLog> makeNotesLog(SavedNotes* notes, NotesDispatcher& dispatcher,
                                             const ICoreIdHandler& selfIds, FriendList& friendList,
                                             GroupList& groupList)
{
    const QVector<SavedNotes::Note> stored = notes ? notes->all() : QVector<SavedNotes::Note>{};
    std::unique_ptr<SessionChatLog> log(
        new SessionChatLog(ChatLogIdx(static_cast<size_t>(stored.size())), selfIds, friendList,
                           groupList));
    const ToxPk self = selfIds.getSelfPublicKey();
    const QString selfName = selfIds.getUsername();
    for (int i = 0; i < stored.size(); ++i) {
        const ChatLogIdx at(static_cast<size_t>(i));
        // KHANDAQ (task 14, desktop part 2, G6): a note that keeps a file shows it as here.
        if (stored[i].isFile()) {
            const QString path = QDir(dispatcher.folder).filePath(stored[i].filePath);
            ChatLogFile entry{stored[i].timestamp,
                              NotesDispatcher::savedFile(stored[i].fileName, path,
                                                         stored[i].fileSize, stored[i].fileId),
                              {}};
            log->insertFileAtIdx(at, self, selfName, entry);
            dispatcher.noteIds[at] = stored[i].id;
            dispatcher.filePaths[at] = path;
            continue;
        }
        QString text = stored[i].text;
        const bool isAction = text.startsWith(ChatForm::ACTION_PREFIX, Qt::CaseInsensitive);
        if (isAction) {
            text.remove(0, ChatForm::ACTION_PREFIX.size());
        }
        ChatLogMessage note;
        note.state = MessageState::complete;
        note.message.isAction = isAction;
        note.message.content = text;
        note.message.timestamp = stored[i].timestamp;
        // KHANDAQ (beta feedback 2026-11-22): an edited note says so after a restart too.
        if (stored[i].editedAt.isValid()) {
            note.marks.edited = true;
            note.marks.editedAt =
                static_cast<quint32>(stored[i].editedAt.toMSecsSinceEpoch() / 1000);
        }
        const ChatLogIdx idx(static_cast<size_t>(i));
        log->insertCompleteMessageAtIdx(idx, self, selfName, note);
        dispatcher.noteIds[idx] = stored[i].id;
    }

    SessionChatLog* const raw = log.get();
    dispatcher.log = raw;
    dispatcher.self = self;
    QObject::connect(&dispatcher, &IMessageDispatcher::messageSent, raw,
                     &SessionChatLog::onMessageSent);
    QObject::connect(&dispatcher, &IMessageDispatcher::messageComplete, raw,
                     &SessionChatLog::onMessageComplete);
    return log;
}
