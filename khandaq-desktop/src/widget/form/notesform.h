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

#include "genericchatform.h"

class NotesChat;
class NotesDispatcher;

/**
 * Saved Messages (screen 16): the conversation with yourself. The same transcript and field as a
 * chat, without authors, marks, calls or attachments; the line under the field says that a note
 * stays only on this device. A note is deleted from the menu of the transcript, after one
 * confirmation.
 *
 * KHANDAQ (beta feedback 2026-11-22): and edited from it. Its words go into the field under
 * "Editing", and Send reads "Save": Enter or Save changes the note, which shows "edited" then. The
 * cross of the bar or Esc cancels; either way the field takes back what it held before, and the
 * quote that waited over it.
 */
class NotesForm : public GenericChatForm
{
    Q_OBJECT
public:
    NotesForm(const Core& core, NotesChat& chat, IChatLog& chatLog, NotesDispatcher& dispatcher,
              DocumentCache& documentCache, SmileyPack& smileyPack, Settings& settings, Style& style,
              IMessageBoxManager& messageBoxManager, FriendList& friendList, GroupList& groupList);
    ~NotesForm() override;

    /** Asks once whether to delete the note the log shows at idx, then deletes it. */
    void askToDelete(ChatLogIdx idx);

protected:
    void prepareChatMenu(QPoint globalPos) override;
    /** The note as it was written, an action with its prefix (NotesDispatcher::editableText). */
    QString editableWords(ChatLogIdx idx) const override;
    /**
     * As Send reads the field: the action prefix makes an action; words of none but spaces leave
     * the editor open, and the same words leave the note as it was, without "edited".
     */
    bool saveEdit(ChatLogIdx idx, const QString& words) override;
    /**
     * KHANDAQ (wave 1, 30.11.2026): the menu of a message in Saved Messages: Edit on any note,
     * Delete on this device only (NotesDispatcher::removeNote), with the notice that it cannot be
     * brought back.
     */
    bool editsFromMenu(ChatLogIdx idx) const override;
    void deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone) override;
    QString deleteNotice() const override;
    /** KHANDAQ (inbox #113): every note is ours, and a forward of one goes as Saved Messages' does. */
    Air::ForwardWhere forwardsFrom() const override;
    /**
     * KHANDAQ (inbox #122): the notes of this computer keep text: a forward with a file or an album
     * in it is not taken (G6 of DESIGN-forward-multi.md). Task 14 (desktop, part 2) gives Saved
     * Messages files; whichever lands second lifts this refusal and turns MSG-24 of docs/PARITY.md.
     */
    QString forwardRefusal(bool withFiles) const override;

private slots:
    void onAttachClicked() override;
    void onScreenshotClicked() override;

private:
    void retranslateUi();

    NotesChat& chat;
    NotesDispatcher& dispatcher;
    QAction* editAction = nullptr;
    QAction* deleteAction = nullptr;
    /** The note under the menu while it is open. */
    ChatLogIdx menuNote{0};
};
