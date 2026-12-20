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

#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/model/chat.h"
#include "src/model/ichatlog.h"
#include "src/model/imessagedispatcher.h"

#include <functional>
#include <map>
#include <memory>
#include <vector>

class FriendList;
class GroupList;
class ICoreIdHandler;
class SavedNotes;
class SessionChatLog;

/**
 * Saved Messages (screen 16): notes to yourself. They are written into the profile database
 * (SavedNotes) and never leave this device: there is nobody on the other side.
 */

/** The conversation of the notes: a chat with no one, named by the interface. */
class NotesChat : public Chat
{
    Q_OBJECT
public:
    NotesChat() = default;

    void setName(const QString& name) override;
    QString getDisplayedName() const override;
    QString getDisplayedName(const ToxPk& contact) const override;
    uint32_t getId() const override;
    const ChatId& getPersistentId() const override;
    void setEventFlag(bool flag) override;
    bool getEventFlag() const override;

private:
    QString name;
    /** Notes belong to no Tox chat: the id stays empty. */
    ToxPk id;
};

/**
 * "Sends" a note: stores it and puts it into the log as written at once. A note has no length
 * limit and no delivery, so it is never split or queued.
 */
class NotesDispatcher : public IMessageDispatcher
{
    Q_OBJECT
public:
    /** Without a database (notes is null) the notes live until the app quits. */
    explicit NotesDispatcher(SavedNotes* notes);

    std::pair<DispatchedMessageId, DispatchedMessageId> sendMessage(bool isAction,
                                                                    const QString& content) override;
    std::pair<DispatchedMessageId, DispatchedMessageId>
    sendExtendedMessage(const QString& content, ExtensionSet extensions) override;

    /** The text a note keeps for an action: the same prefix as the history uses. */
    static QString storedText(bool isAction, const QString& content);

    /** Whether the log of the notes shows a note at idx that can be deleted. */
    bool hasNote(ChatLogIdx idx) const;
    /**
     * Deletes the note the log shows at idx: the database forgets it at once, the log hides it.
     * Returns false when there is no such note, also when it is deleted already.
     */
    bool removeNote(ChatLogIdx idx);
    /**
     * KHANDAQ (parity CNT-07, 10.12.2026): where the log shows every note, in its order: Delete of
     * Saved Messages chosen in the chat list takes them all (MESSAGE-MENU.md 5.1).
     */
    std::vector<ChatLogIdx> noteIndexes() const;
    /**
     * KHANDAQ (beta feedback 2026-11-22): the text the field takes to edit the note the log shows
     * at idx, as it would be typed: its words, after the action prefix for an action. Empty when
     * there is no such note.
     */
    QString editableText(ChatLogIdx idx) const;
    /**
     * KHANDAQ (beta feedback 2026-11-22): the note the log shows at idx takes the words Send
     * would give for the field (an action with isAction): the database keeps them and when they
     * changed, and the log shows them marked "edited", after a restart as well. Returns false, and
     * nothing changes, when there is no such note, or no words, or the same ones.
     */
    bool editNote(ChatLogIdx idx, bool isAction, const QString& content);

    /**
     * KHANDAQ (task 14, desktop part 2, G6): the folder of the profile where the copies of the
     * files of the notes are (Profile::savedFilesFolder). The database keeps their names in it, so
     * they move with it; set before makeNotesLog. Empty: no file is kept.
     */
    void setSavedFolder(const QString& folder);
    QString savedFolder() const;
    /**
     * KHANDAQ (G6): the folder moved, as the profile was renamed: the notes of files show their
     * copies at their new place at once.
     */
    void moveSavedFolder(const QString& folder);
    /**
     * KHANDAQ (task 14, desktop part 2, G6): a note that keeps a file: the copy Saved Messages took
     * of it, at path in the folder of saved files, of size bytes, under fileName, with fileId (32
     * bytes, the tag of an item of an album, or a random one). The log shows it as a file that is
     * here, written now.
     */
    void addFile(const QString& fileName, const QString& path, qint64 size,
                 const QByteArray& fileId);
    /** KHANDAQ (G6): whether the note the log shows at idx keeps a file. */
    bool isFileNote(ChatLogIdx idx) const;
    /** KHANDAQ (G6): the file a note of Saved Messages keeps, as the log shows it. */
    static ToxFile savedFile(const QString& fileName, const QString& path, qint64 size,
                             const QByteArray& fileId);
    /**
     * KHANDAQ (20.12.2026): the clock the new notes are dated by, for the tests; an empty one is
     * the system's. Two notes written within one millisecond are dated apart (Air::EntryStamps).
     */
    void setClock(std::function<qint64()> now);

private:
    friend std::unique_ptr<SessionChatLog> makeNotesLog(SavedNotes* notes, NotesDispatcher& dispatcher,
                                                        const ICoreIdHandler& selfIds,
                                                        FriendList& friendList, GroupList& groupList);

    SavedNotes* notes;
    DispatchedMessageId nextId{0};
    /** KHANDAQ (20.12.2026): the dates of the new notes, of words and of files alike. */
    Air::EntryStamps stamps;
    /** The log the notes go to, set by makeNotesLog. */
    SessionChatLog* log = nullptr;
    /** The stored id of every note in the log by its index; -1 for a note without a database. */
    std::map<ChatLogIdx, qint64> noteIds;
    /** KHANDAQ (G6): the copy each note of a file keeps, by its index: it goes with the note. */
    std::map<ChatLogIdx, QString> filePaths;
    /** KHANDAQ (G6): our key, the author of every note (makeNotesLog). */
    ToxPk self;
    QString folder;
};

/**
 * The log of the notes, filled with every stored note and following dispatcher from then on.
 * The notes are ours, so they are written by selfIds' key.
 */
std::unique_ptr<SessionChatLog> makeNotesLog(SavedNotes* notes, NotesDispatcher& dispatcher,
                                             const ICoreIdHandler& selfIds, FriendList& friendList,
                                             GroupList& groupList);
