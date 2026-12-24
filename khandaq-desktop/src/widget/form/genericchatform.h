/*
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include "src/chatlog/chatmessage.h"
#include "src/core/toxpk.h"
#include "src/model/air/airchatpins.h"
#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airquickreaction.h"
#include "src/model/ichatlog.h"
#include "src/widget/searchtypes.h"

#include <QHash>
#include <QMenu>
#include <QPixmap>
#include <QPointer>
#include <QStringList>
#include <QWidget>

#include <functional>
#include <memory>

/**
 * Spacing in px inserted when the author of the last message changes
 * @note Why the hell is this a thing? surely the different font is enough?
 *        - Even a different font is not enough – TODO #1307 ~~zetok
 */

class AirCircleRecording;
class AirComposer;
class ChatBadgeBook;
class ChatFormHeader;
class ChatWidget;
class ChatQuotePreview;
class ChatTextEdit;
class Chat;
class ContentLayout;
class CroppingLabel;
class FlyoutOverlayWidget;
class GenericNetCamView;
class ImagePreviewButton;
class MaskablePixmapWidget;
class SearchForm;
class Widget;
class AirDayPlate;
// KHANDAQ (wave 1, 30.11.2026): the menu of a message, the pinned message and the choice of
// messages (genericchatformmenu.cpp).
class AirCoveredFocus;
class AirLocal;
class AirMessagePopup;
class AirPinnedBar;
class AirWallpaperPage;
class AirSelectionBar;
class AirSelectionGutter;
class ChatSelection;
class QShortcut;

class QPushButton;
class QSplitter;
class QToolButton;
class QVBoxLayout;

class IMessageDispatcher;
struct Message;
class DocumentCache;
class SmileyPack;
class Settings;
class Style;
class IMessageBoxManager;
class FriendList;

namespace Ui {
class MainWindow;
}

#ifdef SPELL_CHECKING
namespace Sonnet {
class SpellCheckDecorator;
}
#endif

class GenericChatForm : public QWidget
{
    Q_OBJECT
public:
    GenericChatForm(const Core& core_, const Chat* chat, IChatLog& chatLog_,
                    IMessageDispatcher& messageDispatcher_, DocumentCache& documentCache,
                    SmileyPack& smileyPack, Settings& settings, Style& style,
                    IMessageBoxManager& messageBoxmanager, FriendList& friendList,
                    GroupList& groupList, QWidget* parent_ = nullptr);
    ~GenericChatForm() override;

    void setName(const QString& newName);
    virtual void show(ContentLayout* contentLayout_);

    void addSystemInfoMessage(const QDateTime& datetime, SystemMessageType messageType,
                              SystemMessage::Args messageArgs);
    QString resolveToxPk(const ToxPk& pk);
    QDateTime getLatestTime() const;
    /**
     * KHANDAQ (beta ideas 2026-11-20): the conversation came to the front with count entries that
     * came while it was not there, the first at since: the transcript opens on the first of them
     * (ChatWidget::markUnread).
     */
    void markUnread(int count, const QDateTime& since);
    /**
     * KHANDAQ (task 19 B, 03.12.2026): the new reactions and unread mentions of this chat, kept
     * under chatKey (ChatWidget::setBadges).
     */
    void setBadges(ChatBadgeBook* book, const QString& chatKey);
    /**
     * KHANDAQ (task 19 B, 03.12.2026): opened from its row with nothing unread, the transcript goes
     * to the first unread mention, or else to the first message with new reactions
     * (ChatWidget::showFirstBadge, DESIGN-chatlist-badges.md §4).
     */
    bool showFirstBadge();
    /**
     * KHANDAQ (inbox #123): the chat opens at its kept reading place (ChatWidget); false when none
     * is kept.
     */
    bool restoreReadingPlace();
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the entry at idx went at its end (Widget, after
     * ChatHistory::autoDeleteEntry, never for a delete of the other side). An edit of it ends, and the field keeps the
     * words being written after the draft it held, as an edit that can no longer be saved keeps them; a reply being
     * written to it loses its bar, and the words stay.
     */
    void autoDeleteGone(ChatLogIdx idx);
    /**
     * KHANDAQ (beta feedback 2026-11-22; every chat since 28.11.2026): puts the entry at idx into
     * the field to be edited (editableWords), under "Editing" and one line of its words as they
     * were; another one being edited gives way to it. Send reads "Save": Enter or Save hands the
     * field to saveEdit. The cross of the bar, Esc, or a quote or a reply taking the bar cancel.
     * Either way the field takes back what it held before, and the quote or the reply that waited
     * over it. KHANDAQ (28.11.2026, review): a pasted picture that waited over the field waits
     * behind the edit, out of sight, and is back with them.
     */
    void startEdit(ChatLogIdx idx);
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /**
     * Test builds only: a copy of the MP4 at source goes as a circle of ours of durationMs, under
     * a circle's name and tag, the way a recording sends it (sendCircle), for the walks of a
     * computer with no camera.
     */
    void sendCircleForShots(const QString& source, qint64 durationMs);
    /**
     * KHANDAQ (MED-19, 13.12.2026), test builds only: a copy of the MP4 at source shows as a
     * circle of ours in its preview, as a recording stopped there, with Send and the cross; what
     * Send does then is the form's (sendCirclePreview, canSendRecordingNow).
     */
    void showCirclePreviewForShots(const QString& source, qint64 durationMs);
#endif
    /**
     * KHANDAQ (task 24): as startEdit, of the caption at captionIdx, from the menu of the photo, the
     * video, the file or the album it stands under. Saved empty, the caption goes as Delete takes a
     * text of ours (deleteEntries, for everyone): an edit carries words, and the other clients drop
     * an empty one (the owner's decision D3, 06.12.2026).
     */
    void startCaptionEdit(ChatLogIdx captionIdx);

    /**
     * KHANDAQ (wave 1, 30.11.2026): where the pinned messages of this chat are kept (AirLocal), and
     * the id of its row in the list ("f:<key>", "c:<group id>", "saved"); the bar over the
     * transcript shows them from then on, the latest first (inbox #110).
     */
    void setPinStore(AirLocal* store, const QString& chatEntryId);
    /**
     * KHANDAQ (14.12.2026, inbox #168, docs/DESIGN-forward-multi.md 9): the forward asked of this
     * conversation went (Send in the picker): the choice of Select it was asked from ends. Cancel
     * and Esc leave it as it was.
     */
    void forwardSent();
    /** KHANDAQ (inbox #122): what a forward into this chat came to (takeForward). */
    struct ForwardTaken
    {
        /** Something went, or waits in transit. */
        bool went = false;
        /** Why something did not go, in the words of this chat; empty when everything went. */
        QString refusal;
    };
    /**
     * KHANDAQ (inbox #122): a forward into this chat (Air::forwardEach), in its own way: a text as
     * a message of the person, a file as a file, an album as one album. Nothing when the chat takes
     * no forward now (forwardRefusal). No dialog, no sound and no reply that waits over the field
     * goes with it; every refusal of a file is gathered instead, for the window to say once.
     */
    ForwardTaken takeForward(const QVector<Air::ForwardPiece>& pieces);
    /**
     * Why the chat takes no forward now, in the words of its hint ("Read only"); empty when it
     * takes one. withFiles: a file or an album is among what goes.
     */
    virtual QString forwardRefusal(bool withFiles) const;
    /**
     * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): files another chat sends
     * here instead (Send in a personal chat, on the question before a long send to a group): as
     * Send over their list sends them, with its checks, its words and its sound, an album as one
     * and the caption after them (sendPreparedAlbum).
     */
    void sendFilesFrom(const QStringList& paths, const QString& caption, bool asAlbum);
    /**
     * KHANDAQ (parity SYS-01): files another program shared, listed here as dropped files are
     * (offerFiles): nothing goes before Send.
     */
    void offerSharedFiles(const QStringList& paths);
    /**
     * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 6): says over anchor that the photos and videos at refused could
     * not be cleaned of their location, device and dates, and offers to send them as files, as they are: asFiles.
     * Nothing for none.
     */
    static void offerAsFiles(QWidget* anchor, const QStringList& refused, std::function<void()> asFiles);
    /**
     * KHANDAQ (inbox #122): whether a message of this chat a forward took is still there, read at
     * Send: not deleted since, and its files still on this device.
     */
    bool stillForwardable(const Air::ForwardItem& item) const;
    /**
     * KHANDAQ (task 16, stage 3, part 2): the chat's Wallpaper (design/DESIGN.md, "A wallpaper for
     * one chat, in detail"), a page over the conversation titled with the chat's name. Back closes
     * it and then runs back, which returns where it was opened from (the dossier); without one it
     * returns to the conversation. Nothing for a chat without Wallpaper (Saved Messages).
     */
    void openWallpaper(std::function<void()> back = std::function<void()>());
    /** The chat's Wallpaper page; null until it was first opened. */
    AirWallpaperPage* wallpaperPage() const;
    /** The chat's key its wallpaper is kept under: the person's public key or the group's chat id; empty for none. */
    QString wallpaperKey() const;

signals:
    void messageInserted();
    /**
     * KHANDAQ (wave 1, 30.11.2026): Forward on a message or on the chosen ones: the chats they go
     * to are chosen in the window (Widget). withFiles: a file or an album is among them.
     * KHANDAQ (inbox #122): privateOf, the id of this group when a private message of its feed is
     * among them: it does not go back to the group, where every member would read it.
     */
    void forwardRequested(const QVector<Air::ForwardItem>& items, bool withFiles,
                          const QString& privateOf);
    /**
     * KHANDAQ (sounds, 29.11.2026): the person sent from this conversation: words, files or a voice
     * note, once for what one send took, a picture and its words too (personSent; message_out of
     * docs/SOUNDS.md). Never for an edit, a retry or a resend.
     */
    void sentByPerson();

public slots:
    void focusInput();
    /**
     * KHANDAQ (parity MED-07, docs/MESSAGE-MENU.md section 4.3): Camera of the attach menu: a photo
     * or a video of the camera waits over the field as a pasted picture does, the words of the field
     * its caption.
     */
    void openCamera();
    void onMessageTextChanged();
    void setColorizedNames(bool enable);
    virtual void reloadTheme();

protected slots:
    void onChatContextMenuRequested(QPoint pos);
    virtual void onScreenshotClicked() = 0;
    /** Enter or Send: the field goes. KHANDAQ (beta feedback 2026-11-22): a form may take it. */
    virtual void onSendTriggered();
    /**
     * KHANDAQ (inbox #44): Enter and Send alike: the picture that waits over the field goes
     * first, then the words of the field (onSendTriggered), which are its caption, as the phones
     * send a photo with words. Enter sent the words first. An edit takes both keys alone.
     */
    void sendComposed();
    virtual void onAttachClicked() = 0;
    virtual void onPasteFiles(const QStringList& paths);
    /**
     * KHANDAQ (0.2.60): a picture pasted, or a screenshot, waits over the field until Enter or Send
     * sends it as a file of the chat, or Esc or its cross puts it away; in a group as with a person.
     */
    void previewImage(const QPixmap& pixmap);
    /** KHANDAQ (parity MED-07): a photo or a video of the camera, written already, waits so too. */
    void previewShot(const QString& path, const QImage& picture);
    void cancelImagePreview();
    void sendImageFromPreview();
    void onEmoteButtonClicked();
    /** KHANDAQ (0.2.60): the emoji of the set, opened above anchor (a global point). */
    void showEmoticons(const QPoint& anchor);
    void onEmoteInsertRequested(QString str);
    void onCopyLogClicked();
    void clearChatArea();
    void clearChatArea(bool confirm, bool inform);
    void onSelectAllClicked();
    void showFileMenu();
    void hideFileMenu();
    void quoteSelectedText();
    /** KHANDAQ (0.2.58): Reply in the menu of the transcript, on the entry it was opened on. */
    void replyToMenuEntry();
    void copyLink();
    void onLoadHistory();
    void onExportChat();
    void searchFormShow();
    void updateShowDateInfo(const ChatLine::Ptr& prevLine, const ChatLine::Ptr& topLine);
    void goToCurrentDate();

private:
    void retranslateUi();
    void addSystemDateMessage(const QDate& date);
    QDateTime getTime(const ChatLine::Ptr& chatLine) const;

protected:
    /**
     * Called before the menu of the transcript shows at globalPos, so a form can add what fits
     * the entry there.
     */
    virtual void prepareChatMenu(QPoint globalPos);
    /**
     * KHANDAQ (wave 1, 30.11.2026): what the menu of a message offers in this chat (spec-wave1 B):
     * Edit (canEdit by default), Report, whether a deletion may go to everyone and how it goes,
     * the notice of its confirmation, and the line under the menu of a message of ours.
     */
    virtual bool editsFromMenu(ChatLogIdx idx) const;
    virtual bool canReportEntry(ChatLogIdx idx);
    virtual void reportEntry(ChatLogIdx idx);
    virtual Air::DeleteFacts deleteFacts(ChatLogIdx idx) const;
    /**
     * Deletes the entries here (IChatLog::deleteEntry); everyone: the others delete them too.
     * KHANDAQ (parity MSG-29): what of them is still on its way stops first (stopInTransit).
     */
    virtual void deleteEntries(const std::vector<ChatLogIdx>& entries, bool everyone);
    /**
     * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.2): Delete stops the entry at idx where it is
     * still on its way: a text of ours that waits is taken back and never goes, a file of ours is
     * cancelled, one of theirs not here is declined or stopped. True when the entry went with it,
     * so that nothing is left to delete; false when it is deleted as any other. Nothing by default.
     */
    virtual bool stopInTransit(ChatLogIdx idx);
    virtual QString deleteNotice() const;
    /**
     * The line under the menu (Air::messageFooter): none by default. KHANDAQ (parity MSG-30): the
     * mark of the log and the times it was delivered and read.
     */
    virtual Air::MessageFooter menuFooter(ChatLogIdx idx) const;
    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 4): the end of the message at idx, in ms
     * since 1970, for the line "Deletes in" under its menu; 0, none, by default.
     */
    virtual qint64 menuExpires(ChatLogIdx idx) const;
    /**
     * KHANDAQ (parity MSG-29): setPinStore gave the form the store of this device; a form that
     * keeps something there reads it now. Nothing by default.
     */
    virtual void localStoreSet();
    /** KHANDAQ (parity MSG-29): the store setPinStore gave, and the id of this chat's row there. */
    AirLocal* localStore() const;
    QString localChatId() const;
    /**
     * What Send would hand over now: the quote or the reply's header and the field, without the
     * action prefix.
     */
    QString outgoingText() const;
    /**
     * KHANDAQ (parity 28.11.2026, Android #276): the text of the field as far as its draft goes:
     * the row shows Air::draftWordsLimit characters of a draft at most, so a long text is read
     * only that far at each key (Air::draftWords gives the same words for it).
     */
    QString draftText() const;
    /**
     * KHANDAQ (26.11.2026): the block of mentions (Air::mentionBlock) that goes with words, the
     * text of the field; a form of a group makes it, none by default.
     */
    virtual QString mentionBlockFor(const QString& words) const;
    /**
     * KHANDAQ (26.11.2026): whether Reply on the entry at idx answers it away from this
     * conversation, because a reply here would quote it to people it was not meant for (a private
     * message of a group). Then the entry is never quoted here. None by default.
     */
    virtual bool repliesElsewhere(ChatLogIdx idx) const;
    /** Answers the entry at idx where repliesElsewhere says; nothing by default. */
    virtual void replyElsewhere(ChatLogIdx idx);
    /**
     * KHANDAQ (0.2.58): who wrote an entry, as a reply to it names them on the wire. The name is
     * the one the others know them by (ours too, never "You") and the key the one this
     * conversation knows them by.
     */
    struct ReplyAuthor
    {
        QString name;
        ToxPk key;
        /** The entry is ours: the bar over the field says "You". */
        bool self = false;
    };
    /** The base reads the log: our own key and name, else the entry's sender and the name it shows. */
    virtual ReplyAuthor replyAuthorOf(const ChatLogItem& item) const;
    /**
     * KHANDAQ (02.12.2026, inbox #113): the chat a forward of an entry of this conversation comes
     * from (Air::writeForward): a person's, as the base is.
     */
    virtual Air::ForwardWhere forwardsFrom() const;
    /** The title of the group a forward comes from, which goes into Saved Messages; empty for none. */
    virtual QString forwardGroupTitle() const;
    /**
     * KHANDAQ (wave 1, 30.11.2026): Forward on the entries, as the menu of a message and the bar of
     * the chosen ones start it: an album as its items, then its caption; what a forward needs to
     * know of each goes in forwardRequested (KHANDAQ, inbox #113: Air::ForwardRow).
     */
    void forwardEntries(const std::vector<ChatLogIdx>& entries);
    /**
     * Whether the entry at idx may be answered now: a message or a file with words to quote, in a
     * conversation that takes replies, while you may write.
     */
    bool canReplyTo(ChatLogIdx idx) const;
    /**
     * Puts a reply to the entry at idx above the field, quoting words, or the words the entry
     * shows when words is empty. False, and nothing changes, when it may not be answered.
     * KHANDAQ (task 25, batch 0, decision 5): wireWords, when given, are what the reply carries in
     * place of words (a label in words every client reads, AirStrings::wireText); the bar shows
     * words.
     */
    bool startReply(ChatLogIdx idx, const QString& words = QString(),
                    const QString& wireWords = QString());
    /**
     * KHANDAQ (0.2.63): whether React shows on the entry at idx: a form that sends reactions
     * says so. Nowhere by default.
     */
    virtual bool canReactTo(ChatLogIdx idx) const;
    /**
     * KHANDAQ (0.2.63): our reaction with emoji to the entry at idx, as React chose it: the same
     * emoji again takes it back. Nothing by default.
     */
    virtual void reactTo(ChatLogIdx idx, const QString& emoji);
    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.2): what every form knows of whether the
     * entry at idx takes a reaction in a chat of kind chat: a message or a line nobody wrote, and
     * whether messages are being chosen (Select). A form adds what it knows and asks
     * Air::QuickReaction::takes, the one rule of the bar of the menu and of a double click.
     */
    Air::QuickReaction::Line reactionLineOf(ChatLogIdx idx, Air::QuickReaction::Line::Chat chat) const;
    /**
     * KHANDAQ (0.2.63): what a reaction to the entry at idx points at: a text by the id it went
     * or came with (Message::wireId), a file by its Tox file id. False for anything else, an
     * entry not shown, or an id that is empty or zeros.
     */
    bool reactionAnchorOf(ChatLogIdx idx, Air::MessageEffect::Anchor* anchor, QByteArray* id) const;
    /** Whether Send may hand the text over now; a form that limits it says why under the field. */
    virtual bool canSendNow() const;
    /**
     * KHANDAQ (MED-19, 13.12.2026): whether a recording goes now, a circle held and let go or by
     * Send of its preview, and since 14.12.2026 a voice note too: as a text by default
     * (canSendNow). A group's queue takes one while nobody in it would get it yet (GroupChatForm).
     */
    virtual bool canSendRecordingNow() const;
    /**
     * KHANDAQ (MED-19, 14.12.2026): what may go shows or went: a recording in the field's row (a
     * voice note recorded, a circle in its preview; the composer's stage changed), or the question
     * of files or an album to send opened or closed. Send and the line under the field may say
     * otherwise than for a text (GroupChatForm). Nothing by default.
     */
    virtual void toSendShownChanged();
    /**
     * KHANDAQ (MED-19, 14.12.2026): a recording of this chat shows with its Send: a circle in its
     * preview, written or being written, or a voice note being recorded.
     */
    bool showsRecordingToSend() const;
    /** KHANDAQ (MED-19, 14.12.2026): the question of files or an album to send here is open. */
    bool showsFilesToSend() const;
    /**
     * KHANDAQ (28.11.2026): whether Edit shows in the menu on the entry at idx; a form that sends
     * edits says so (editWayOf). Nowhere by default.
     */
    virtual bool canEdit(ChatLogIdx idx) const;
    /**
     * KHANDAQ (parity MSG-03, X-9): how an edit of the entry at idx goes, by the rule of
     * docs/MESSAGE-TIME-AND-EDITS.md section 3.1. By default the packet wherever canEdit says so.
     */
    virtual Air::EditWay editWayOf(ChatLogIdx idx) const;
    /**
     * KHANDAQ (parity MSG-03): our text at idx, which never left, changes in place to raw (no
     * packet, no mark "edited"); false when it could not, as one that left meanwhile. Nothing by
     * default.
     */
    virtual bool changeInPlace(ChatLogIdx idx, const QString& raw);
    /**
     * KHANDAQ (parity MSG-03): what the rule of an edit knows of the text at idx whatever the
     * chat (Air::EditFacts): ours, a place or words, its words apart from its markup, a private
     * message of a group, its age. The chat and the state are the form's.
     */
    Air::EditFacts editFactsOf(ChatLogIdx idx) const;
    /**
     * KHANDAQ (28.11.2026): what the field takes to edit the entry at idx: the words of a text,
     * without the markup before them that an edit keeps (Air::editableWordsStart); empty for an
     * entry that is no text shown.
     */
    virtual QString editableWords(ChatLogIdx idx) const;
    /**
     * KHANDAQ (28.11.2026): Enter or Save while the entry at idx is being edited, words the field.
     * By default the text at idx with these words (checkEdit) goes to sendEdit; the same words
     * end the edit with nothing saved, and words of none but spaces or too many keep the editor,
     * the latter saying why. KHANDAQ (28.11.2026, review): an entry no longer ours to edit
     * (canEdit, asked again) ends the edit with nothing sent, saying so. KHANDAQ (parity MSG-03,
     * X-9 3.2): the rule is asked again (editWayOf) and the way it gives now is taken: sendEdit
     * for the packet, changeInPlace for a text that never left; with none, the field keeps the
     * words to send as a new message.
     * @return Whether the edit ends
     */
    virtual bool saveEdit(ChatLogIdx idx, const QString& words);
    /**
     * KHANDAQ (28.11.2026): the text at idx becomes raw, its markup kept (checkEdit), here and
     * for the others; nothing by default.
     */
    virtual void sendEdit(ChatLogIdx idx, const QString& raw);
    /** The edit ends: the bar goes, Send says "Send", and the field takes back its draft. */
    void endEdit();
    /** The edit ends unsaved, and the field keeps words after its draft, to send as a new message. */
    void endEditKeeping(const QString& words);
    /** KHANDAQ (parity GRP-06): the history of the chat was cleared (IChatLog::cleared). */
    void historyCleared();
    bool isEditing() const;
    ChatLogIdx editedEntry() const;
    /**
     * KHANDAQ (parity MSG-03): the way of an edit of our text at idx in a chat of chat, in state,
     * by the rule (Air::editWay); the packet only for a text the others know by its id, idBytes
     * long and not zeros. None for an entry not shown or no text of ours.
     */
    Air::EditWay editWayOfText(ChatLogIdx idx, Air::EditFacts::Chat chat,
                               Air::EditFacts::State state, int idBytes) const;
    /**
     * KHANDAQ (28.11.2026): the text at idx with words in place of its own (Air::editedText), into
     * raw, against the Air::editTextLimitBytes one edit carries; Same for an entry that is no text.
     */
    Air::EditOutcome checkEdit(ChatLogIdx idx, const QString& words, QString* raw) const;
    /**
     * KHANDAQ (28.11.2026): the head of the reply that waits over the field (Air::replyHead),
     * which the first file of a send takes along (SPEC 28.11, item 2); empty when none waits.
     */
    QString fileReplyHeader() const;
    /** KHANDAQ (28.11.2026): a file took the reply along: the bar closes, as after a text reply. */
    void fileReplySent();
    /**
     * KHANDAQ (inbox #122): files that were not sent, each with why: in one dialog, or, while a
     * forward goes (takeForward), gathered for the window to say once.
     */
    void sayFilesNotSent(QStringList refusals);
    /**
     * KHANDAQ (sounds, 29.11.2026): what the person sent from here went: says sentByPerson, once
     * for a Send, which takes the picture over the field and then its words (sendComposed).
     */
    void personSent();
    ChatMessage::Ptr createMessage(const ToxPk& author, const QString& message,
                                   const QDateTime& datetime, bool isAction, bool isSent, bool colorizeName = false);
    void adjustFileMenuPosition();
    void hideEvent(QHideEvent* event) override;
    void showEvent(QShowEvent* event) override;
    bool event(QEvent* event) final;
    void resizeEvent(QResizeEvent* event) final;
    bool eventFilter(QObject* object, QEvent* event) final;
    bool searchInText(const QString& phrase, const ParameterSearch& parameter, SearchDirection direction);
    std::pair<int, int> indexForSearchInLine(const QString& txt, const QString& phrase, const ParameterSearch& parameter, SearchDirection direction);

protected:
    const Core& core;
    bool audioInputFlag;
    bool audioOutputFlag;
    int curRow;

    QAction* clearAction;
    QAction* replyAction;
    /** KHANDAQ (0.2.63): the emoji of Air::quickReactions, ours checked. */
    QMenu* reactMenu;
    QAction* quoteAction;
    QAction* copyLinkAction;
    QAction* searchAction;
    QAction* goToCurrentDateAction;
    QAction* loadHistoryAction;
    QAction* exportChatAction;

    QMenu menu;

    /**
     * The forms that send files take pasted pictures: the field offers them (ChatTextEdit sees the
     * connection) and the preview sends them through sendPreparedFiles.
     */
    void takePastedImages();
    /** Sends files of this computer into the chat, saying every refusal; nothing by default. */
    virtual void sendPreparedFiles(const QStringList& paths);
    /**
     * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): the name the file at path goes out
     * under: the one it came with when a forward hands it here (takeForward, Air::forwardFileName),
     * else the name of the path.
     */
    QString sendNameOf(const QString& path) const;
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 3): sends the circle at path as any file
     * goes from here, with tag, the circle's tag, as its file id; says why when it cannot go.
     * Nothing by default.
     */
    virtual void sendCircle(const QString& path, const QByteArray& tag);
    /**
     * KHANDAQ (task 26): whether the button of the field switches to the camera here: a person or
     * a group take a file whose id is a circle's tag. Not by default.
     */
    virtual bool offersCircles() const;
    /**
     * KHANDAQ (30.11.2026): photos and videos from the dialog of an album (OutgoingAlbum), in its
     * order: as one album when asAlbum (DESIGN-media-albums.md 2.5), else each a file of its own;
     * caption, when not empty, as the album's caption, or as words after the last file. By default
     * as sendPreparedFiles and a message.
     */
    virtual void sendPreparedAlbum(const QStringList& paths, const QString& caption, bool asAlbum);
    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file, or the
     * files of an album when asAlbum, with its line, tied to it by its id (Air::FileLine): a single
     * file under the forward tag of a new forward id and its line after it with the tag of the
     * line, an album under the tags of a new album that say so, its caption its line. By default
     * as sendPreparedAlbum, the line as its caption.
     */
    virtual void sendForwardedWithLine(const QStringList& paths, const QString& line, bool asAlbum);
    /**
     * KHANDAQ (inbox #44, #47): the last file sendPreparedFiles sent whose offer goes later, from
     * the loop of the node (a group's file of more than one packet); empty when the last one went
     * at once. The words of the same Send are its caption and wait for that offer
     * (IMessageDispatcher::sendCaption). Read and cleared within one Send (sendComposed).
     */
    QByteArray captionFile;
    /**
     * KHANDAQ (MED-07, design/DESIGN.md "A caption"): the file a picture waiting over the field went as in this Send
     * (sendImageFromPreview); the words of the Send are its caption and go after its entry (sendWordsAfterFile).
     * Read and cleared within one Send (sendComposed).
     */
    QString captionPath;
    /**
     * The words of a Send that went after the file at path, which they caption: a phone and the desktop take the text
     * of its author that comes 0 to 5 s after a photo or a video for its caption (Air::isCaption), so they go after
     * its entry. By default at once.
     */
    virtual void sendWordsAfterFile(bool isAction, const QString& words, const QString& path);
    /**
     * KHANDAQ (beta ideas 2026-11-20): files chosen with the paperclip, pasted or dropped go only
     * once Send is pressed in a dialog that lists them (Enter; Cancel and Esc keep them back); then
     * sendPreparedFiles takes them, with its checks. A picture pasted waits over the field instead.
     */
    void offerFiles(const QStringList& paths);
    /**
     * KHANDAQ (30.11.2026): offerFiles for two or more photos and videos: the dialog shows them as
     * an album that goes as one (OutgoingAlbum), with its switch and its caption; Send goes
     * through sendPreparedAlbum.
     */
    void offerAlbum(const QStringList& paths);
    /**
     * KHANDAQ (MED-19, 14.12.2026): the question of files or an album to send, open until dialog
     * goes, counts for showsFilesToSend; toSendShownChanged both ways.
     */
    void countFilesOffer(QWidget* dialog);
    /**
     * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): Send of that dialog. Each photo and video among paths
     * (Air::MediaClean::isMediaName) goes as its clean copy (Air::MediaClean::prepare, off the main thread), every
     * other file as it is, in their order, through sendPreparedFiles; what cannot be cleaned is offered as a file
     * (offerAsFiles). Without a photo or a video, at once.
     */
    void sendAsMedia(const QStringList& paths);
    /** KHANDAQ (MED-25): the same for the dialog of an album, through sendPreparedAlbum. */
    void sendAlbumAsMedia(const QStringList& paths, const QString& caption, bool asAlbum);
    /** KHANDAQ (MED-25): where the clean copies go, in the media folder of the space. */
    QString sentMediaFolder() const;
    /**
     * KHANDAQ (parity MED-02, 10.12.2026): where the photos edited before they go are written, each in a folder of its
     * own: the pictures of the profile's media, beside those pasted.
     */
    QString photoEditsFolder() const;
    /**
     * KHANDAQ (beta feedback 2026-11-22): Add more of that dialog: the system dialog again, in the
     * folder of the last file listed; the files chosen there join those listed, and they are asked
     * about again as files pasted or dropped are (onPasteFiles). None chosen asks about the same.
     */
    void addMoreFiles(const QStringList& listed);
    /**
     * KHANDAQ (beta ideas 2026-11-20): web addresses dropped on the conversation go into the field
     * at its cursor, to be sent with Enter like anything typed there.
     */
    void putAddressesInField(const QStringList& addresses);
    /**
     * KHANDAQ (0.2.60): why a voice note cannot go from here now (the person is offline), said at
     * the microphone and again at Send; empty when it can.
     */
    virtual QString voiceRefusal() const;

    QVBoxLayout* contentLayout;
    /**
     * KHANDAQ (task 32): the column of the transcript, the pinned bar over it (setUpMessageMenu); a
     * form puts what stands over the messages and does not scroll with them under the pinned bar.
     */
    QVBoxLayout* transcriptColumn = nullptr;
    /** The field with the paperclip and "Send", and the line about the next message. */
    AirComposer* composer;
    QPixmap imagePreviewSource;
    /** KHANDAQ (parity MED-07): the file of the camera that waits; empty for a pasted picture. */
    QString imagePreviewFile;
    ImagePreviewButton* imagePreview;
    /** A group's file limit, said by the paperclip and the attach menu before a file is chosen. */
    void setAttachLimit(const QString& words);
    QString attachLimit;
    // The buttons of the old footer stay as the actions the composer triggers.
    QPushButton* emoteButton;
    QPushButton* fileButton;
    QPushButton* screenshotButton;
    QPushButton* sendButton;

    QSplitter* bodySplitter;

    ChatFormHeader* headWidget;

    SearchForm *searchForm;
    AirDayPlate* dateInfo;
    ChatWidget* chatWidget;
    ChatQuotePreview* quotePreview;
    ChatTextEdit* msgEdit;
#ifdef SPELL_CHECKING
    Sonnet::SpellCheckDecorator* decorator{nullptr};
#endif
    FlyoutOverlayWidget* fileFlyout;
    Widget* parent;

    IChatLog& chatLog;
    IMessageDispatcher& messageDispatcher;
    SmileyPack& smileyPack;
    Settings& settings;
    Style& style;
    FriendList& friendList;
    GroupList& groupList;

private:
    /**
     * KHANDAQ (0.2.60): the voice note of this form (AirVoiceRecorder): the microphone asked for
     * on macOS, the note written off the main thread into the voice folder, then sent as a file.
     */
    void startVoiceNote(bool locked);
    void sendVoiceNote(bool atLimit);
    void cancelVoiceNote();
    void explainVoiceMicrophone();
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1; genericchatformrecord.cpp): the button
     * of the field records what it shows, a voice note or a circle: held (sent when let go), or
     * locked at once by a key or a screen reader; slid up it locks, Stop of a locked circle shows
     * it before it goes (Send, Delete).
     */
    void setUpRecording();
    void startRecording(bool locked);
    void lockRecording();
    void releaseRecording();
    void cancelRecording();
    void switchRecordKind();
    /** The kind the button shows, as this computer keeps it, where circles go. */
    void showRecordKind();
    void startCircle(bool locked);
    /** Ends the circle being recorded: sent at once, or shown first (toPreview). */
    void finishCircle(bool toPreview);
    void sendCirclePreview();
    /** The circle shown before it goes, or being written for that, is dropped. */
    void dropCirclePreview();
    void closeCircleRecording();
    void explainCircleAccess();
    /** KHANDAQ (0.2.63): the emoji we reacted with to a message or a file; empty for none. */
    static QString ownReactionOn(const ChatLogItem& item);
    /**
     * KHANDAQ (parity MSG-07, DESIGN-emoji.md 5): every emoji a reaction of ours may be, as the
     * picker of the field offers them (SmileyPack::isOfferedInPicker): nothing removed, and no
     * living being while Hide emoji of living beings is on.
     */
    QStringList everyReaction() const;
    /**
     * KHANDAQ (parity MSG-07): the pictures of the pack for the reactions over the menu and the
     * list of every one, as the chips under messages have them (while Settings takes the pack's
     * pictures, getUseEmoticons); none else, and the emoji stand in the font.
     */
    std::function<QIcon(const QString&)> reactionPictures() const;

    /** KHANDAQ (wave 1, 30.11.2026): genericchatformmenu.cpp. */
    void setUpMessageMenu();
    /** A message or a file shown: its own menu opens on it, and it may be chosen. */
    bool opensMessageMenu(ChatLogIdx idx) const;
    /**
     * KHANDAQ (parity MSG-29): what the menu of the entry at idx knows of it (docs/MESSAGE-MENU.md
     * 1): the words of a picture are those of its caption, an album is one message with its items.
     */
    Air::MessageFacts messageFacts(ChatLogIdx idx) const;
    /**
     * KHANDAQ (parity MSG-29): the entry whose words Copy Text takes: the text itself, or the
     * caption the transcript shows under the picture at idx; false for none.
     */
    bool wordsEntryOf(ChatLogIdx idx, ChatLogIdx* words) const;
    void showMessageMenu(ChatLogIdx idx, const QPoint& globalPos, const QString& link);
    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md): a double click on the entry at idx
     * (ChatWidget::setQuickReaction) puts the double-tap reaction of the settings on the entry its
     * menu reacts on (reactionEntryOf), as a pick of it in the bar does, or takes it back; false,
     * and nothing changes, while it is Off or for an entry that takes none (canReactTo).
     */
    bool quickReact(ChatLogIdx idx);
    /**
     * KHANDAQ (MSG-45): the entry the reactions of the menu of the entry at idx go on: of an album
     * its item 0, of the words under a picture the picture, else idx.
     */
    ChatLogIdx reactionEntryOf(ChatLogIdx idx) const;
    /** KHANDAQ (parity MSG-29): the line under the menu, its mark in the colour of the log's. */
    void showMenuFooter(AirMessagePopup& popup, ChatLogIdx idx) const;
    void copyEntryText(ChatLogIdx idx);
    void copyEntryPhoto(ChatLogIdx idx);
    void togglePin(ChatLogIdx idx);
    /**
     * KHANDAQ (inbox #110, 04.12.2026): several pinned messages (design/DESIGN.md, "Pinned
     * messages", Air::ChatPins). A click on the bar shows the message of its pin and moves the
     * bar on to the pin before it; its cross unpins the pin it shows.
     */
    void showPinnedEntry();
    void unpinShownMessage();
    /** The pins as the store keeps them, after a change of the model of the bar. */
    void savePins();
    /** Looks for the message of every pin: a message gone takes its pin along. Then showPinned. */
    void refreshPinnedBar();
    /** KHANDAQ (inbox #153): puts into found the caption of the picture it is, if any. */
    void noteCaption(Air::PinnedFound& found) const;
    /** The bar shows the pin of its model; refreshPinnedBar when its message is gone. */
    void showPinned();
    /** The pin that names the entry at idx; isPinned false for none. */
    Air::PinnedMessage pinOfEntry(ChatLogIdx idx) const;
    bool isPinnedEntry(ChatLogIdx idx) const;
    void askToDeleteEntries(const std::vector<ChatLogIdx>& entries);
    /**
     * KHANDAQ (30.11.2026): the entries of the album the entry at idx is part of
     * (DESIGN-media-albums.md 5.3): its items by index, then its copies (withCopies) and its
     * caption; idx alone for an entry of no album.
     */
    std::vector<ChatLogIdx> albumEntries(ChatLogIdx idx, bool withCopies) const;
    /**
     * KHANDAQ (30.11.2026): the menu of an album (DESIGN-media-albums.md 1.4): Reply on item 0
     * quoting its caption or what it holds, Download all, Save all, Copy caption, and Forward and
     * Delete of all of it; the reactions go on item 0. KHANDAQ (parity MSG-29): in the order of
     * docs/MESSAGE-MENU.md 2.1 and 2.3, its own items after Forward whether or not it may be
     * answered, and Copy Link of its caption (link: the one pressed).
     */
    void showAlbumMenu(ChatLogIdx idx, const QPoint& globalPos, const QString& link);
    /** KHANDAQ (30.11.2026): copies the files of an album that are here into a folder asked for. */
    void saveAlbum(const QStringList& paths);
    void refreshSelection();
    void placeSelectionMarks();

    /** KHANDAQ (task 26): the circle being recorded or shown before it goes, over the log. */
    QPointer<AirCircleRecording> circleRecording;
    /** The recording of the button is held: let go, it is sent. */
    bool recordingHeld = false;
    /** A circle stopped: being written for its preview, or shown with Send and Delete. */
    bool circleInPreview = false;
    /** KHANDAQ (MED-19, 14.12.2026): questions of files or an album to send open. */
    int filesOffered = 0;
    /**
     * KHANDAQ (MED-19, 14.12.2026): the context of what calls toSendShownChanged (the composer's
     * stage, a question of files that goes). It goes with the members, so that nothing calls it
     * once the form is no longer one: a question that is a child of the form goes after them, in
     * ~QWidget.
     */
    QObject toSendWatch;
    QString circlePreviewPath;
    QByteArray circlePreviewTag;
    /** Which circle a write that ends belongs to: a later one makes it stale. */
    quint64 circleWrites = 0;

    ChatSelection* selection = nullptr;
    AirPinnedBar* pinnedBar = nullptr;
    AirSelectionGutter* selectionGutter = nullptr;
    AirSelectionBar* selectionBar = nullptr;
    QShortcut* selectionEscape = nullptr;
    QObject* selectionClicks = nullptr;
    /** The store of the pinned messages and the id of the row of this chat (setPinStore). */
    AirLocal* pinStore = nullptr;
    QString pinChatId;
    /** KHANDAQ (inbox #110): the pins of this chat and the one the bar shows. */
    Air::ChatPins pins;
    /** Where refreshPinnedBar found the message of each pin, in the order of the pins
     * (Air::findPinned); whole, as a QVector of Qt 5.12 grows only with a type that has a default
     * constructor. */
    QVector<Air::PinnedFound> pinsFound;

    /** The entry the menu of the transcript was opened on, as Reply answers it. */
    ChatLogIdx menuEntry{0};
    /** KHANDAQ (28.11.2026): Edit, on an entry canEdit allows. */
    QAction* editEntryAction = nullptr;
    bool editing = false;
    /** The entry being edited, while editing. */
    ChatLogIdx editedIdx{0};
    /** KHANDAQ (task 24): the entry being edited is a caption (startCaptionEdit). */
    bool editingCaption = false;
    /** What the field held when the edit began, and the quote or the reply that waited over it. */
    QString fieldBeforeEdit;
    QString quoteBeforeEdit;
    bool replyBeforeEdit = false;
    Air::ReplyMeta replyMetaBeforeEdit;
    /** The words the bar showed for it, which may differ from those it carries. */
    QString replyShownBeforeEdit;
    QString replyNameBeforeEdit;
    bool replySelfBeforeEdit = false;
    /** KHANDAQ (28.11.2026, review): a pasted picture waits behind the edit (startEdit). */
    bool pictureBehindEdit = false;
    /**
     * KHANDAQ (sounds, 29.11.2026): a Send goes (sendComposed), and it said sentByPerson already
     * (personSent).
     */
    bool sending = false;
    bool sendSaid = false;
    /**
     * KHANDAQ (inbox #122): a forward goes into this chat (takeForward): what went, and why what
     * did not, instead of a sound and a dialog.
     */
    bool forwarding = false;
    bool forwardWent = false;
    QStringList forwardRefusals;
    /**
     * KHANDAQ (15.12.2026): the names the files forwarded here came with, by their path on this
     * device (sendNameOf); kept after the forward, for a send of this chat that asks first.
     */
    QHash<QString, QString> forwardNames;
    /** KHANDAQ (task 16, stage 3, part 2): Back of the Wallpaper page: the page goes, then wallpaperBack. */
    void closeWallpaper();
    /** The person or the group shown, whose name titles its Wallpaper page; null for Saved Messages. */
    const Chat* wallpaperChat = nullptr;
    QString wallpaperChatKey;
    AirWallpaperPage* wallpaper = nullptr;
    std::function<void()> wallpaperBack;
    /** The conversation under the page, out of the Tab chain while it is open. */
    std::unique_ptr<AirCoveredFocus> wallpaperCovered;
};
