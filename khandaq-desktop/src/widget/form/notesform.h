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
class QTimer;
namespace Air {
class FileSteps;
}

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
    /**
     * KHANDAQ (parity CNT-07, 10.12.2026): every note goes, without a question of its own: Delete
     * of Saved Messages chosen in the chat list asked once for all (MESSAGE-MENU.md 5.1).
     */
    void deleteAllNotes();
    /** KHANDAQ (G6): how long a copy runs before "Saving to Saved Messages" is said. */
    static constexpr int savingSaidAfterMs = 1000;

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
    /**
     * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.4): the reactions stand over the menu of a
     * note too; ours stays on this device, kept in the store of setPinStore under the note
     * (reactionKey), after a restart too, and goes with the note.
     */
    bool canReactTo(ChatLogIdx idx) const override;
    void reactTo(ChatLogIdx idx, const QString& emoji) override;
    void localStoreSet() override;
    QString deleteNotice() const override;
    /** KHANDAQ (inbox #113): every note is ours, and a forward of one goes as Saved Messages' does. */
    Air::ForwardWhere forwardsFrom() const override;
    /**
     * KHANDAQ (inbox #122): a forward is taken whole. KHANDAQ (task 14, desktop part 2, G6 of
     * DESIGN-forward-multi.md): with its files and albums too, kept as copies (sendPreparedFiles).
     */
    QString forwardRefusal(bool withFiles) const override;
    /**
     * KHANDAQ (task 14, desktop part 2, G6; docs/LARGE-FILES.md section 4): files chosen, pasted,
     * dropped, recorded (a voice note) or forwarded are kept as copies in the folder of saved
     * files: one at a time off the window's thread, each a note once its copy is whole. A file over
     * the cap, empty, unreadable or without room is refused at once, as one to a person; a copy
     * still running after savingSaidAfterMs says "Saving to Saved Messages", and those that failed
     * are counted once all of them ended.
     */
    void sendPreparedFiles(const QStringList& paths) override;
    /** KHANDAQ (G6): as sendPreparedFiles, an album as one (new ids), its caption after it. */
    void sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum) override;
    /**
     * KHANDAQ (15.12.2026, inbox #171): a forwarded file kept with its line as a note after it, the
     * file under the forward tag of a new forward id, an album under tags that say so.
     */
    void sendForwardedWithLine(const QStringList& paths, const QString& line,
                               bool asAlbum) override;
    /**
     * KHANDAQ (MED-07): the words come after the copy of the file they caption, as the caption of a chosen file
     * does (saveFiles), so they stand after its entry and are its caption (Air::isCaption).
     */
    void sendWordsAfterFile(bool isAction, const QString& words, const QString& path) override;
    /**
     * KHANDAQ (task 30, docs/VIDEO-MESSAGES.md sections 1 and 4): a circle recorded here is kept as a
     * saved file is (a copy in the folder of saved files, off the window's thread), its tag the id
     * the note keeps, so the log shows it round as one of ours; nothing is sent. The recording, in
     * the app's own folder, goes once its copy has ended.
     */
    void sendCircle(const QString& path, const QByteArray& tag) override;
    /** KHANDAQ (task 30): the button switches to the camera here too. */
    bool offersCircles() const override;

protected slots:
    void onPasteFiles(const QStringList& paths) override;

private slots:
    void onAttachClicked() override;
    void onScreenshotClicked() override;

private:
    void retranslateUi();
    /**
     * KHANDAQ (G6): the files of paths that may be saved, each refusal said; and the album.
     * KHANDAQ (task 30): circleTag, when given, is the id of the one file, a circle of ours, whose
     * recording goes once its copy has ended or it was refused.
     */
    void saveFiles(const QStringList& paths, const QString& caption, bool asAlbum,
                   const QByteArray& circleTag = QByteArray(), bool forwardLine = false);
    /** KHANDAQ (G6): a copy ended: the note, or one more failed; the end of all said. */
    void copyEnded(bool kept);
    /**
     * KHANDAQ (parity MSG-29): where our reaction to the note at idx is kept: a text by its time, a
     * file by its id, as the history of a chat keeps the marks of its entries.
     */
    QString reactionKey(ChatLogIdx idx) const;
    /** KHANDAQ (parity MSG-29): keeps own as our reaction to the note at idx; empty forgets it. */
    void keepReaction(ChatLogIdx idx, const QString& own);

    /** KHANDAQ (G6): the copies, one after another, and the caption after them. */
    Air::FileSteps* savedCopies = nullptr;
    QTimer* savingSaid = nullptr;
    /** KHANDAQ (G6): the copies asked for since none ran, those running and those that failed. */
    int copiesAsked = 0;
    int copiesRunning = 0;
    int copiesFailed = 0;

    NotesChat& chat;
    NotesDispatcher& dispatcher;
    QAction* editAction = nullptr;
    QAction* deleteAction = nullptr;
    /** The note under the menu while it is open. */
    ChatLogIdx menuNote{0};
};
