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

#include <QDateTime>
#include <QElapsedTimer>
#include <QGraphicsView>
#include <QHash>
#include <QMargins>
#include <QPixmap>
#include <QPointer>
#include <QVector>

#include <functional>
#include <map>
#include <memory>
#include <set>
#include <unordered_map>
#include <utility>
#include <vector>

#include "chatline.h"
#include "chatmessage.h"
#include "displayorder.h"
#include "src/model/air/airabsence.h"
#include "src/model/air/airchatbadges.h"
#include "src/model/air/airplaynext.h"
#include "src/model/air/airquickreaction.h"
#include "src/model/air/airreplyheads.h"
#include "src/model/air/airresume.h"
#include "src/model/ichatlog.h"
#include "src/widget/air/airwallpaperlayer.h"

class AirAlbumGrid;
class ChatBadgeBook;
class FileTransferWidget;
class AirMessagePopup;
class ChatAlbums;
class ChatFileLines;
class ChatSearchStepper;
namespace Air {
namespace Album {
struct Grid;
} // namespace Album
} // namespace Air

class QAbstractButton;
class QGraphicsScene;
class QGraphicsRectItem;
class QLabel;
class QMouseEvent;
class QTimer;
class QVariantAnimation;
class QWindow;
class ChatLineContent;
struct ToxFile;
class SmileyPack;
class Settings;
class Style;
class ChatLineStorage;
class IMessageBoxManager;

static const size_t DEF_NUM_MSG_TO_LOAD = 100;
class ChatWidget : public QGraphicsView
{
    Q_OBJECT
public:
    /** What the log is a conversation with. */
    enum class Kind
    {
        /**
         * A group: authors in their tones. A group confirms nothing, so our texts carry a mark
         * only while they wait on this device and once they failed.
         */
        Group,
        /**
         * One person: our messages carry state marks, and while the person is offline the
         * messages waiting for them leave the log for the tray under it.
         */
        Person,
        /** Notes to yourself: no authors and no marks. */
        Notes,
    };

    ChatWidget(IChatLog& chatLog_, const Core& core_, DocumentCache& documentCache,
               SmileyPack& smileyPack, Settings& settings, Style& style,
               IMessageBoxManager& messageBoxManager, QWidget* parent = nullptr,
               Kind kind = Kind::Group);
    virtual ~ChatWidget();

    void insertChatlines(std::map<ChatLogIdx, ChatLine::Ptr> chatLines);
    void clearSelection();
    void clear();
    void copySelectedText(bool toSelectionBuffer = false) const;
    void setTypingNotificationVisible(bool visible);
    void scrollToLine(ChatLine::Ptr line);
    void selectAll();
    void fontChanged(const QFont& font);

    QString getSelectedText() const;

    bool isEmpty() const;
    bool hasTextToBeCopied() const;
    ChatLineContent* getContentFromGlobalPos(QPoint pos) const;
    /**
     * Finds the log entry shown at pos (global); false when none of the log stands there. KHANDAQ
     * (01.12.2026, #102): its bubble and what stands out of it (ChatLine::showsAt); while messages
     * are chosen (showChoice), and for the menu key, which points at none, its whole row.
     */
    bool entryAtGlobalPos(QPoint pos, ChatLogIdx& idx) const;
    /**
     * KHANDAQ (0.2.58): the entry whose text holds the selection, when the selection lies in the
     * words of one entry; false for none or for a selection over several.
     */
    bool selectedEntry(ChatLogIdx& idx) const;
    /**
     * KHANDAQ (26.11.2026): the first and the last entry a selection across entries takes; false
     * without one. KHANDAQ (30.11.2026, inbox #72): first and last as the transcript shows them.
     */
    bool selectedRange(ChatLogIdx& first, ChatLogIdx& last) const;
    /**
     * KHANDAQ (30.11.2026, inbox #72): every entry a selection across entries takes, in the order
     * the transcript shows them (a row a member of a group relays stands at its time); false
     * without one, as selectedRange.
     */
    bool selectedEntries(std::vector<ChatLogIdx>* entries) const;
    /**
     * KHANDAQ (0.2.58): the key a group knows us by besides the key of our profile; our entries
     * carry either, and the name over them opens no menu.
     */
    void setGroupSelfKey(const ToxPk& key);
    /**
     * KHANDAQ (inbox #74): the keys we had in the group before the one it knows us by now
     * (Core::getGroupPreviousSelfKeys): ours, never a member, so the name over an entry that
     * carries one opens no menu either.
     */
    void setGroupPreviousKeys(const QVector<ToxPk>& keys);
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §4): the members of the group, us included, whose
     * handles a mention block must name them by to stand out (Air::knownMentions). The entries
     * shown are drawn again when a key, a name, a handle or a role changes: KHANDAQ (01.12.2026,
     * #102) the role of a founder or a moderator stands after their name.
     */
    void setMentionMembers(const QVector<Air::GroupMember>& members);
    /**
     * KHANDAQ (01.12.2026, #102): the photos of the members that are contacts, by their key in the
     * group (upper case), for the tiles beside their runs.
     */
    void setMemberPhotos(const QHash<QString, QPixmap>& photos);
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §9, audit X-3): who the quote of a reply names, from the
     * end of the key its head carries (Air::keyTail, upper case), or KHANDAQ (02.12.2026, inbox
     * #115) from a whole key: the Person this device knows them as, Unknown for nobody here.
     * KHANDAQ (01.12.2026, #102): and in the tone they have here (Air::toneIndex).
     */
    void setReplyAuthors(std::function<Air::QuotedAuthor(const QString& keyEnd)> authorOf);
    /**
     * KHANDAQ (02.12.2026, inbox #113): the name the author of an entry gave themselves, as this
     * device knows them by their key (GenericChatForm::replyAuthorOf), never an alias: the line
     * over a forward an older version wrote with its word for its author says it.
     */
    void setOwnNames(std::function<QString(const ChatLogItem& item)> nameOf);
    /**
     * KHANDAQ (inbox #137, 04.12.2026): which pictures of the group are kept as previews of the
     * history for new members, by the id of the file (AirLocal::isNewMemberHistoryPreview): their
     * entries say so to a screen reader and in the viewer (rule 31).
     */
    void setPreviewFiles(std::function<bool(const QByteArray& fileId)> isPreview);
    /**
     * KHANDAQ (task 24, docs/LARGE-FILES.md section 11.2): in a group, whether a member is online
     * now, by their key: a file of theirs that stopped says why by its sender. refreshSenders asks
     * again.
     */
    void setMemberOnline(std::function<bool(const ToxPk& member)> isOnline);
    /**
     * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 2.7): a double click of the main button on a
     * part of a message that reacts (Air::QuickReaction::reacts) asks react with its entry: true
     * when the entry took the double-tap reaction, and the double click chooses no word, nor does a
     * third click a paragraph; false, and it chooses one as before. Without it every double click
     * chooses.
     */
    void setQuickReaction(std::function<bool(ChatLogIdx idx)> react);
    /**
     * KHANDAQ (MSG-45, section 2.3): the part of a message at scenePos, as the vectors name it, and
     * the entry it is of in idx; None for anything that is no part of a message (a day, a line
     * nobody wrote, the room beside a bubble).
     */
    Air::QuickReaction::Part quickReactionPartAt(QPointF scenePos, ChatLogIdx* idx) const;
    void refreshSenders();
    /** Draws the entries shown again: the names in their quotes and mentions changed. */
    void refreshNamedParts();
    const uint repNameAfter = 5 * 60;

    void setColorizedNames(bool enable);
    void jumpToDate(QDate date);
    void jumpToIdx(ChatLogIdx idx);
    /**
     * KHANDAQ (28.11.2026, owner item 2): brings the entry at idx to the middle of the view, drawn
     * first when it is not (as jumpToIdx draws it), and lights it for lightMs, as the phones do;
     * with less motion the light stands still for the same while.
     */
    void showEntry(ChatLogIdx idx);
    /**
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7): brings the entry of the file with
     * fileId, ours or theirs, dated timeMs, up as showEntry does: Show in chat of the gallery.
     * False when the log no longer holds it (it went meanwhile).
     */
    bool showFileEntry(const QByteArray& fileId, bool ours, qint64 timeMs);
    /**
     * KHANDAQ (MED-29, section 6 item 1): the caption of the album the file with fileId dated
     * timeMs is an item of, as the viewer of the album says it, found by the rule a quote of the
     * item reads by (Album::assemble), whether or not the log drew the album; empty for none.
     */
    QString albumCaptionOf(const QByteArray& fileId, qint64 timeMs) const;
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): where the search of the conversation
     * stands, what its bar says (searchStepsChanged), while it searches by the contract: with one
     * of the desktop's own options on it says none.
     */
    Air::ChatSearch::Steps searchSteps() const;
    /** KHANDAQ (inbox #114): the message the search stands at; false for none. */
    bool searchStandsAt(ChatLogIdx* idx) const;
    /** How long the light on an entry lasts, in and out (Android ReplyTargetJump.FLASH_MS). */
    static constexpr int lightMs = 1200;
    /**
     * KHANDAQ (01.12.2026, #102): how far the selected fill has come elapsedMs after the light
     * started, 0 to 1: it comes up over the first third of lightMs, stays and goes over the last
     * third, each way eased as the motion of the interface is; still, it stays the whole while. 0
     * outside it.
     */
    static qreal lightLevelAt(int elapsedMs, bool still);
    /**
     * KHANDAQ (28.11.2026, owner item 2): goes to the message the quote of the reply at idx names
     * (replyTargetIdx), or says that the chat does not hold it: what a click on the quote does.
     */
    void followQuote(ChatLogIdx idx);
    /** Whether the quote over the entry line shows leads to the message it quotes. */
    bool quoteLeads(const ChatLine& line) const;
    /** followQuote for the entry line shows, when its quote leads somewhere; false when not. */
    bool followQuoteOf(const ChatLine::Ptr& line);
    /**
     * KHANDAQ (29.11.2026, owner): what the round button over the foot of the view does, as in
     * Telegram: goes back to the latest reply a click on a quote left (replyTrail), brought to the
     * middle and lit as followQuote shows a message; with none left, to the end of the chat.
     */
    void goBack();
    /**
     * KHANDAQ (29.11.2026, owner): the replies clicks on quotes left (followQuote), the latest
     * last, which goBack takes in turn. The person's own scroll to the end of the chat, a message
     * sent from here and another chat opening forget them.
     */
    const std::vector<ChatLogIdx>& replyTrail() const;
    /**
     * KHANDAQ (28.11.2026, owner item 2): the id the head of a reply written here names the entry
     * by (GenericChatForm::startReply): of its sender, its time and, for a file, its name. KHANDAQ
     * (B1): never the words of a text, which an edit changes. 0 for a line nobody wrote.
     */
    static qint64 replyLocalId(const ChatLogItem& item);
    /** The head of the reply the entry is, a text's or a file's (ToxFile::replyHeader). */
    static bool replyHeadOf(const ChatLogItem& item, Air::ReplyMeta* head);
    /**
     * KHANDAQ (01.12.2026, inbox #109): the words a reply to the photo or the video at idx quotes:
     * those of the caption the transcript shows under it, or under its album; empty for none, and
     * while the picture is not here.
     */
    QString captionWords(ChatLogIdx idx) const;
    /**
     * KHANDAQ (task 24): the entry of the caption the transcript shows under the photo or the video at
     * idx, or under its album, into caption; false for none, and while the picture is not here (its
     * caption then stands for itself).
     */
    bool captionOf(ChatLogIdx idx, ChatLogIdx* caption) const;
    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the entry of the line the
     * file at idx was forwarded with, into line; false for none (an album's line is its caption).
     */
    bool fileLineOf(ChatLogIdx idx, ChatLogIdx* line) const;
    /**
     * KHANDAQ (inbox #153): the words of the caption of the photo or the video at idx, or of its
     * album, by the rule of the transcript (isCaptionOf) whether its line is drawn or not, as the
     * pinned bar names a picture; empty for none.
     */
    QString captionWordsByRule(ChatLogIdx idx) const;
    /**
     * KHANDAQ (parity MSG-29): the photo, the video or the file under which the transcript shows
     * the caption at idx (captionOf gives idx for it), into file; false for any other entry.
     */
    bool captionedFileOf(ChatLogIdx idx, ChatLogIdx* file) const;
    /**
     * KHANDAQ (28.11.2026, owner item 2 and inbox #46): the entry as the head of a reply names it
     * (Air::ReplyRow): its id (replyLocalId), its time, the words a quote of it carries (none for
     * a file, which the phones quote by a label) and its author as a reply here names them: whoever
     * sent it, and for an entry of ours, which carries self or groupSelf, the key a reply names us
     * by, groupSelf when there is one. A line nobody wrote gives an empty row.
     */
    static Air::ReplyRow replyRowOf(const ChatLogItem& item, const ToxPk& self,
                                    const ToxPk& groupSelf);
    /**
     * KHANDAQ (28.11.2026, owner item 2 and inbox #46): the entry of log that head, the head of the
     * reply at reply, names (Air::findReplyTarget), as the phones find it: among the entries the
     * log shows dated within Air::replySameWordsMs of the time the head names, entries not loaded
     * yet included, the reply aside. Our own entries carry self or, in a group, groupSelf, and
     * stand for the key a reply here names us by: groupSelf in a group, self with a person.
     * KHANDAQ (29.11.2026, review): read by their time (IChatLog::entriesDated), which loads none
     * of them: those within Air::replySameTimeMs first, then, unless one of them settles it
     * (Air::replyTargetSettled), those of the days round it that say the quoted words. A head
     * without a time names nothing. KHANDAQ (01.12.2026, inbox #109): among the first of these a
     * photo or a video, and each item of an album, says the words of its caption, as the
     * transcript of kind shows it.
     * @return Whether the log holds it, then at found
     */
    static bool replyTargetIdx(const IChatLog& log, Kind kind, ChatLogIdx reply,
                               const Air::ReplyMeta& head, const ToxPk& self,
                               const ToxPk& groupSelf, ChatLogIdx* found);
    /**
     * KHANDAQ (28.11.2026, inbox #10): whether the message head names was deleted here
     * (Air::replyTargetDeleted, IChatLog::deletedTargets): a deletion of its author lies within
     * Air::replySameTimeMs of the time it names, nearer than every entry still shown then, the
     * reply at reply aside. No entry is read while no deletion lies near it; KHANDAQ (29.11.2026,
     * review) those dated then are read by their time (IChatLog::entriesDated), which loads none.
     */
    static bool replyTargetDeleted(const IChatLog& log, ChatLogIdx reply,
                                   const Air::ReplyMeta& head, const ToxPk& self,
                                   const ToxPk& groupSelf);
    /**
     * KHANDAQ (beta ideas 2026-11-20): the conversation comes to the front with count entries that
     * came while it was not there, the first of them at since (AirSource::takeUnread): "Unread
     * messages" stands over the first of them and the view starts at that line rather than at the
     * bottom, until something moves it. The line stays while the conversation is open; another one
     * opening takes it away (hideEvent), as does a count of none.
     */
    void markUnread(int count, const QDateTime& since);
    /**
     * KHANDAQ (01.12.2026, inbox #104): the person is at work in the chat (Air::Absence): what is
     * still missed as its window is back takes no line from here on, nor the view to one.
     */
    void noteTouch();
    /**
     * KHANDAQ (01.12.2026, inbox #104): whether the window system tells the window of the chat that
     * it is seen no more, or again (QExposeEvent). macOS does, and tells in no other way of an app
     * it hides, of another Space and of a window all covered; elsewhere a window that goes off the
     * screen hides what is in it.
     */
    void followExposure(bool told);
    /** The window of the chat is seen again, or no more: an absence ends, or starts. */
    void noteExposure(bool seen);
    /**
     * KHANDAQ (beta ideas 2026-11-20): the entry "Unread messages" stands over: the count-th one
     * back from the newest of the entries the log shows that count as unread, a text or a file of
     * someone else or a call of theirs, and that are not older than since (by unreadSlackSecs; an
     * invalid since leaves none out); the oldest of them when the log holds fewer. A row a member
     * of a group relays from its history keeps the time it was sent, so it is left out, wherever it
     * stands. Our entries carry self or, in a group, groupSelf: one of ours older than since ends
     * the search, as does the start of the log or unreadLookBack entries read. KHANDAQ (30.11.2026,
     * inbox #72): byTime, for a transcript that shows its entries by their time (a group,
     * DisplayOrder), the one of those counted that stands first there. KHANDAQ (30.11.2026):
     * oneEntryOf, when given, the entry an entry counts as: the entries of an album count once,
     * as their alert did, and the line stands over the album (DESIGN-media-albums.md 5.5).
     * @return Whether there is one; false for a count of none
     */
    static bool firstUnreadIdx(const IChatLog& log, const ToxPk& self, const ToxPk& groupSelf,
                               int count, const QDateTime& since, ChatLogIdx* idx,
                               bool byTime = false,
                               const std::function<ChatLogIdx(ChatLogIdx)>& oneEntryOf = nullptr);
    static constexpr size_t unreadLookBack = 1000;
    /** An entry is written a moment before the alert that counts it notes the time. */
    static constexpr int unreadSlackSecs = 2;
    /**
     * KHANDAQ (beta feedback 2026-11-22): whether the entry at idx, of which the log just told, is
     * one we sent from here: a text, a file, a voice note or a note, by self, and new to the log
     * (at or past knownEnd, the end the transcript had heard of). The transcript then shows its
     * foot, wherever it was. One of ours that a group relays from its history carries our key in
     * the group, not self, a file that goes on from before (ToxFile::continued) was not sent now,
     * and a change to an entry already there is no new one: they leave it be.
     */
    static bool sentFromHere(const IChatLog& log, ChatLogIdx idx, ChatLogIdx knownEnd,
                             const ToxPk& self);

    /**
     * KHANDAQ (task 19 B, 03.12.2026): the new reactions to our messages and the unread mentions
     * of us in this chat (docs/DESIGN-chatlist-badges.md): an entry seen here leaves them (§1), and
     * a round button for each kind over the foot of the view goes to the first of its kind (§5).
     * Null: none. Defined in chatbadgejump.cpp.
     */
    void setBadges(ChatBadgeBook* book, const QString& chatKey);
    /**
     * The chat opened from its row with nothing unread (§4): to its first unread mention, or else
     * to its first message with new reactions, in the middle and lit. False when it has neither.
     */
    bool showFirstBadge();
    /** What the button of kind does: the first of its kind in the log, in the middle and lit. */
    bool showNextBadge(Air::BadgeKind kind);
    /** Mark all as read of the menu of the button of kind: that kind leaves the chat. */
    void markBadgesRead(Air::BadgeKind kind);
    /** The round button of kind; null before setBadges. */
    QAbstractButton* badgeButton(Air::BadgeKind kind) const;
    /** How long the entries on the screen wait before they count as seen, at most (§8). */
    static constexpr int badgeSeenDelayMs = 250;

    /** Whether the person of a conversation with one person is online now. */
    void setPersonOnline(bool online);
    /**
     * KHANDAQ (UX-1, 03.12.2026): our own node, as the file entries say what waits for it
     * (Air::FileFacts::network).
     */
    void setNetwork(Air::NetworkState state);
    /** The short name of that person, as the file entries say it ("Waits for Yusuf to accept it"). */
    void setPersonName(const QString& name);
    /**
     * KHANDAQ (0.2.57): how far that person has seen our messages, by their read receipts
     * (AirLocal::seenUpTo): the time of the newest one seen, in milliseconds since 1970, or -1. Our
     * messages and files up to it show seen.
     */
    void setSeenUpTo(qint64 timeMs);

    /** The lines a screen reader goes through (AirAccessible): those the log shows, in order. */
    std::vector<ChatLine::Ptr> spokenLines() const;
    /** Where a line stands, in the coordinates of the viewport. */
    QRect viewportRectOf(const ChatLine& line) const;
    /**
     * KHANDAQ (wave 1, 30.11.2026): the entries the viewport shows now, in the order they stand
     * (standsBefore), each with where it stands in the viewport (viewportRectOf): the marks of
     * chosen messages go beside them (AirSelectionGutter).
     */
    std::vector<std::pair<ChatLogIdx, QRect>> shownEntries() const;
    /**
     * KHANDAQ (inbox #123): the reading place of the log as it stands (DESIGN-resume-position.md
     * section 2, Air::Resume::place): the end, or the first message seen from the top and how far
     * its top stands below the top of the view. The anchor is the entry's index, its time the
     * entry's: the entries of the log carry no row of the history, and its index is found again by
     * that time (restoreReadingPlace).
     */
    Air::Resume::Place readingPlace() const;
    /**
     * KHANDAQ (inbox #123): where this chat keeps its reading place, read when it opens and written
     * when it is left (hideEvent). Without one, nothing is kept.
     */
    void setPlaceKeeper(std::function<Air::Resume::Place()> kept,
                        std::function<void(const Air::Resume::Place&)> keep);
    /**
     * KHANDAQ (inbox #123): the log stands at the kept place, placed there, not scrolled: the
     * anchor's top at its offset. An anchor that went gives its place to the newest message not
     * later than it; with none the place is forgotten. False when nothing was kept (the end).
     */
    bool restoreReadingPlace();
    /** KHANDAQ (inbox #123): the messages of others below the view that are not seen yet. */
    int newBelowCount() const;
    /**
     * KHANDAQ (30.11.2026, inbox #72, K-01 rule f): whether the entry at idx stands before the one
     * at other in the transcript: by time in a group (DisplayOrder), by index in any other chat.
     */
    bool standsBefore(ChatLogIdx idx, ChatLogIdx other) const;
    /**
     * KHANDAQ (30.11.2026): the album the entry at idx is part of (DESIGN-media-albums.md): its
     * anchor, an item, a copy or its caption; null for an entry of no album the transcript draws.
     */
    const Air::Album::Grid* albumOf(ChatLogIdx idx) const;
    /** KHANDAQ (30.11.2026): the grid drawn for the album at its anchor idx; null for none. */
    AirAlbumGrid* albumGridAt(ChatLogIdx idx) const;
    /**
     * KHANDAQ (01.12.2026, inbox #102): while menu, the menu of the message at idx, is open, the
     * message stands in the selected tint (ChatLine::setMenuTint), the whole album for a part of
     * one. The tint goes as the menu closes, whatever closes it, and another menu moves it; a menu
     * whose message goes, or whose chat is left, closes.
     */
    void tintForMenu(ChatLogIdx idx, AirMessagePopup* menu);
    /**
     * KHANDAQ (01.12.2026, #102): whether messages are being chosen (ChatSelection), and which are:
     * their bubbles stand in the selected fill.
     */
    void showChoice(bool active, const std::vector<ChatLogIdx>& entries);
    /** KHANDAQ (30.11.2026, owner task 9): a name in a system row that opens its member's menu. */
    struct SystemName
    {
        /** Its index among the names of the row (AirSystemLine::names). */
        int index = -1;
        QString name;
        /** Where it stands, in the coordinates of the viewport. */
        QRect rect;
    };
    /** The names of line, a system row, that open their member's menu now, in their order. */
    std::vector<SystemName> systemNames(const ChatLine& line) const;
    /**
     * Opens the menu of the member of the name at index of line, as a click on it does
     * (memberNameClicked); false when that name opens none.
     */
    bool openSystemName(const ChatLine::Ptr& line, int index);
    /**
     * KHANDAQ (task 16, stage 3): the plate of the day that stands over the log shares its wallpaper: one area from
     * the plate's top to the log's foot, so nothing moves when the plate shows or goes.
     */
    void setWallpaperPlate(QWidget* plate);
    /** Paints the part rect of widget (the viewport, or the plate of the day) of the wallpaper under the log. */
    void paintWallpaper(QPainter& painter, const QWidget* widget, const QRect& rect) const;
    /**
     * KHANDAQ (task 16, stage 3, part 2): the chat whose wallpaper the log draws, the person's public key or the
     * group's chat id (derive.resolve_background); none (Saved Messages) draws the wallpaper of every chat.
     */
    void setWallpaperChat(const QString& chatKey);
    /** What the log stands on: the chat's own wallpaper, else that of every chat, over the palette in force. */
    const AirWallpaper::Look& wallpaper() const;
    /**
     * KHANDAQ (task 16, stage 3, part 3): the picture of a photo the log stands on, cut from its stored file to the
     * size of the wallpaper's area in device pixels (aspect-filled and centred), the one bitmap a conversation keeps;
     * none while it is hidden or stands on no photo.
     */
    QImage wallpaperCut() const;

signals:
    void selectionChanged();
    void firstVisibleLineChanged(const ChatLine::Ptr& prevLine, const ChatLine::Ptr& firstLine);

    void messageNotFoundShow(SearchDirection direction);
    /** KHANDAQ (inbox #114): searchSteps changed. */
    void searchStepsChanged();
    void renderFinished();
    /** KHANDAQ (0.2.57): Accept on a group file that is held for a tap (FileTransferWidget). */
    void heldFileAccepted(const ToxFile& file);
    /** KHANDAQ (inbox #106): Cancel on a file of ours that goes into the group (FileTransferWidget). */
    void groupFileSendCancelled(const ToxFile& file);
    /** KHANDAQ (task 14): Send again on a group file of ours that failed (FileTransferWidget). */
    void groupFileSentAgain(const ToxFile& file);
    /** KHANDAQ (inbox #106, task 14): a file of a member wanted or stopped (FileTransferWidget). */
    void groupFileWanted(const ToxFile& file, bool wanted);
    /**
     * KHANDAQ (0.2.58): a click, not a drag, on the name over someone else's message or file in a
     * group. globalPos is under the name, at its start edge: where the member's menu opens.
     */
    void authorClicked(ChatLogIdx idx, QPoint globalPos);
    /**
     * KHANDAQ (26.11.2026): a click on a mention in the words of a group: the member's key in the
     * group, and where the pointer was.
     */
    void mentionClicked(const QString& memberKey, QPoint globalPos);
    /**
     * KHANDAQ (30.11.2026, owner task 9): a click on the name of a member in a system row of a
     * group ("Amina has joined the group"): their key in the group, the name the row shows, and
     * globalPos under the name, at its start edge, as for authorClicked.
     */
    void memberNameClicked(const QString& memberKey, const QString& name, QPoint globalPos);
public slots:
    void forceRelayout();
    void reloadTheme();

    void startSearch(const QString& phrase, const ParameterSearch& parameter);
    void onSearchUp(const QString& phrase, const ParameterSearch& parameter);
    void onSearchDown(const QString& phrase, const ParameterSearch& parameter);
    void handleSearchResult(SearchResult result, SearchDirection direction);
    void removeSearchPhrase();

private slots:
    void onSelectionTimerTimeout();
    void onWorkerTimeout();
    void onMultiClickTimeout();

    void onMessageUpdated(ChatLogIdx idx);
    void renderMessage(ChatLogIdx idx);
    /** KHANDAQ (30.11.2026, inbox #72): the entries at the places [begin, end) (DisplayOrder). */
    void renderMessages(DisplayPos begin, DisplayPos end);

    void setRenderedWindowStart(DisplayPos begin);
    void setRenderedWindowEnd(DisplayPos end);

    void onRenderFinished();
    void onScrollValueChanged(int value);
protected:
    QRectF calculateSceneRect() const;
    QRect getVisibleRect() const;
    ChatLineContent* getContentFromPos(QPointF scenePos) const;

    void layout(int start, int end, qreal width);
    /** Lays out again from the first of resizedLines on. */
    void layoutResizedLines();
    /**
     * KHANDAQ (parity 28.11.2026, Android #247): the whole words of the entry line shows the start
     * of, as its Read more asks, and the entries after it laid out again; the view stays where it
     * is, so the words go on under the start just read. False when line shows them whole.
     */
    bool showWholeText(const ChatLine::Ptr& line);
    /** Gives every file entry the conversation it stands in. */
    void refreshFileEntries();
    bool isOverSelection(QPointF scenePos) const;
    bool stickToBottom() const;

    qreal useableWidth() const;

    void updateSceneRect();
    void checkVisibility();
    void scrollToBottom();
    void startResizeWorker();

    bool event(QEvent* ev) final;
    void mouseDoubleClickEvent(QMouseEvent* ev) final;
    void mousePressEvent(QMouseEvent* ev) final;
    void mouseReleaseEvent(QMouseEvent* ev) final;
    void mouseMoveEvent(QMouseEvent* ev) final;
    void scrollContentsBy(int dx, int dy) final;
    void resizeEvent(QResizeEvent* ev) final;
    void showEvent(QShowEvent* event) final;
    void hideEvent(QHideEvent* event) final;
    bool eventFilter(QObject* watched, QEvent* event) final;
    void focusInEvent(QFocusEvent* ev) final;
    void focusOutEvent(QFocusEvent* ev) final;
    void wheelEvent(QWheelEvent *event) final;
    /** The focus ring round the messages while Tab has brought the focus here. */
    void drawForeground(QPainter* painter, const QRectF& rect) final;
    /** KHANDAQ (task 16, stage 3): the wallpaper, in the coordinates of the viewport, never of the lines. */
    void drawBackground(QPainter* painter, const QRectF& rect) final;

    void updateMultiSelectionRect();
    void updateTypingNotification();
    void updateBusyNotification();

    ChatLine::Ptr findLineByPosY(qreal yPos) const;

    /**
     * The lines of the entries at the places [begin, end). KHANDAQ (30.11.2026, inbox #72): entry
     * by entry; a day mark goes with the last entry of its day (ChatLineStorage::erase).
     */
    void removeLines(DisplayPos begin, DisplayPos end);

private:
    void retranslateUi();
    bool isActiveFileTransfer(ChatLine::Ptr l);
    void handleMultiClickEvent();
    void moveSelectionRectUpIfSelected(int offset);
    void moveSelectionRectDownIfSelected(int offset);
    void movePreciseSelectionDown(int offset);
    void movePreciseSelectionUp(int offset);
    void moveMultiSelectionUp(int offset);
    void moveMultiSelectionDown(int offset);
    void setTypingNotification();

    /**
     * KHANDAQ (30.11.2026, inbox #72): draws the entries, given in the order the transcript shows
     * them. keepView, for an entry the log just told of: one that stands among the lines drawn (a
     * row a member of a group relays) leaves what the view shows where it is (insertChatlines).
     */
    void renderEntries(const std::vector<ChatLogIdx>& entries, bool keepView);
    void insertChatlines(std::map<ChatLogIdx, ChatLine::Ptr> chatLines, bool keepView);
    void renderItem(ChatLogIdx idx, const ChatLogItem& item, bool colorizeNames_,
                    ChatLine::Ptr& chatMessage);
    /** KHANDAQ (task 24): the member who sent the file a line draws (setMemberOnline). */
    void tellSender(const ChatLogItem& item, const QString& name, const ChatLine::Ptr& line);
    void renderFile(const ChatMessage::AirLook& look, ToxFile file, QDateTime timestamp,
                    const Air::EntryMarks& marks, ChatLine::Ptr& chatMessage);
    /**
     * KHANDAQ (30.11.2026): draws the album whose anchor is idx in its line; false for an entry
     * that anchors none, whose line is its file's again if it drew an album before.
     */
    bool renderAlbum(ChatLogIdx idx, const ChatMessage::AirLook& look, const ChatLogItem& item,
                     ChatLine::Ptr& chatMessage);
    /**
     * KHANDAQ (30.11.2026): joins the albums of the lines drawn, of entries, and of a few places
     * around them in the order shown (ChatAlbums), and draws again the lines outside entries whose
     * part changed, and the anchor of an entry among them that is part of an album.
     */
    void refreshAlbums(const std::vector<ChatLogIdx>& entries);
    /** The run rule of the redesign looks at the author and the time of an entry. */
    Air::RunKey runKeyOf(const ChatLogItem& item) const;
    /**
     * KHANDAQ (01.12.2026, #102): whether the entry is ours: everything in the notes, but a text
     * kept there with a header that names somebody else (KHANDAQ, inbox #113, forwardOf); a text
     * or a file under any key we have or had; a call we made.
     */
    bool isOurs(const ChatLogItem& item) const;
    /** isOurs by the key of the entry and the kind of the chat alone, whatever its words say. */
    bool isOursByKey(const ChatLogItem& item) const;
    /**
     * KHANDAQ (02.12.2026, inbox #113): how the chat shows the text of item (Air::showForward): the
     * side, the line over its words, where they start. No header for an action, which is one line
     * of its author, nor for anything but a text.
     */
    Air::ForwardShown forwardOf(const ChatLogItem& item, bool action) const;
    /** KHANDAQ (#102): what AirBubble::placeOf needs to know of the entry that line draws. */
    AirBubble::RunEntry runEntryOf(const ChatLine& line, const ChatLogItem& item) const;
    /**
     * KHANDAQ (inbox #44): whether the entry at idx is the caption of the file at fileIdx, the entry
     * shown right before it (Air::isCaption): it stands in the run of the photo, its author not
     * named again. An action, and a private message in the feed of a group, are no caption.
     */
    bool isCaptionOf(ChatLogIdx fileIdx, ChatLogIdx idx) const;
    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): how the chat shows the
     * line of the file of fileItem, the text of lineItem: the side of the file, the line over it
     * and where the words of its caption start.
     */
    Air::ForwardShown fileLineShown(const ChatLogItem& fileItem, const ChatLogItem& lineItem) const;
    /**
     * KHANDAQ (inbox #171): the line of the file or the album at idx, as fileLineShown says it; an
     * empty one (no line) for any other entry.
     */
    Air::ForwardShown lineOverFile(ChatLogIdx idx) const;
    /**
     * KHANDAQ (inbox #171): whether the entry at idx is the line of a forwarded photo or video with
     * words, which stand under it as its caption, without the header its file shows.
     */
    bool isPictureLine(ChatLogIdx idx) const;
    /** KHANDAQ (inbox #171): whether the entry at idx is the line of a file that draws nothing. */
    bool isBareFileLine(ChatLogIdx idx) const;
    ChatMessage::AirLook lookOf(ChatLogIdx idx, const ChatLogItem& item) const;
    /** Who wrote item, as lookOf says it: the name, the tone, the role, what is spoken. */
    void signLook(ChatMessage::AirLook& look, const ChatLogItem& item) const;
    /**
     * KHANDAQ (#102): the role of the member of key in words, when it is the founder's or a
     * moderator's; empty for anyone else.
     */
    QString roleWordOf(const ToxPk& key) const;
    /**
     * KHANDAQ (#102): shows the tile of the author of item beside line, which draws it, or takes it
     * away. Returns whether it came or went.
     */
    bool showTile(ChatLine& line, const ChatLogItem& item, bool shown) const;
    /** The entry whose head the quote over the entry at idx shows: of an album, its first item. */
    ChatLogIdx quotingIdx(ChatLogIdx idx) const;
    /**
     * KHANDAQ (names, 30.11.2026): AirLook::quoted of the reply at idx, whose head is head. KHANDAQ
     * (02.12.2026, inbox #115): as it was found the last time for the same head, when the messages
     * round its time were read for it.
     */
    Air::QuotedAuthor quotedAuthorAt(ChatLogIdx idx, const Air::ReplyMeta& head) const;
    /**
     * KHANDAQ (02.12.2026, inbox #115): the messages dated within Air::replySameTimeMs of timeMs,
     * the reply at reply aside, as Air::quotedAuthor weighs them.
     */
    QVector<Air::ReplyNear> nearbyOf(ChatLogIdx reply, qint64 timeMs) const;
    /** Who has the key keyEnd, or one that ends so (setReplyAuthors). */
    Air::QuotedAuthor replyAuthorOf(const QString& keyEnd) const;
    /** Whether a key of ours ends so (Air::keyTail). */
    bool isOurKeyTail(const QString& tail) const;
    /** Whether an entry with this key is ours, or claims to be. */
    bool isOurKey(const ToxPk& key) const;
    /**
     * The mark of our own entry. KHANDAQ (30.11.2026): privateEntry: a private message to a member
     * of the group (Air::PrivateEntry), which keeps one check whoever confirms what.
     */
    Air::EntryStatus statusOf(const ChatLogItem& item, bool privateEntry) const;
    bool isCollapsedAt(ChatLogIdx idx) const;

public:
    /**
     * KHANDAQ (parity MSG-30): the mark our message or file at idx wears in the log of a person
     * (statusOf), for the line under its menu; None for an entry of someone else, of a group or of
     * Saved Messages, and for one not shown.
     */
    Air::EntryStatus markAt(ChatLogIdx idx) const;

private:
    /**
     * Brings every rendered line in line with the log: which lines the log leaves out, where each
     * stands in its run (AirBubble::placeOf) and whether it names its author, the state marks.
     * Returns the position of the first line whose height or place changed, or the number of lines
     * when none did.
     */
    size_t applyEntryFlags();
    /** applyEntryFlags(), then lays out again what moved. */
    void refreshEntries();
    bool shouldRenderMessage(ChatLogIdx idx) const;
    /**
     * KHANDAQ (inbox #67): whether the entry at idx, not drawn, stands after the lines drawn while
     * they reach the end of the chat (drawnToEnd): it is drawn whatever came before it, and the
     * entries between the last line drawn and it that the view missed go to missed, when given.
     */
    bool comesAfterTheLines(ChatLogIdx idx, std::vector<ChatLogIdx>* missed) const;
    /**
     * KHANDAQ (29.11.2026, inbox #66): the first entry the view draws by itself: the first of the
     * log, or the first after the clear that cleared the view (clearedEnd).
     */
    ChatLogIdx windowFloor() const;
    /**
     * KHANDAQ (30.11.2026, inbox #72): the first place the lines drawn take in the order of the
     * transcript (DisplayOrder), and one past the last; valid while an entry is drawn.
     */
    DisplayPos windowBegin() const;
    DisplayPos windowEnd() const;
    /**
     * KHANDAQ (30.11.2026, inbox #72): the next match from searchPos, up or down the transcript of
     * a group as it shows its entries (DisplayOrder), the entries it was cleared of among them, as
     * IChatLog::searchBackward and searchForward find them in the order of the log.
     */
    SearchResult searchInOrder(const QString& phrase, const ParameterSearch& parameter,
                               bool forward);
    /** The order of the whole log, whatever the view was cleared of. */
    const DisplayOrder& wholeOrder();
    void disableSearchText();
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): up (older) or down a message found by
     * the contract (ChatSearchStepper); phrase looked for at once when the search does not look
     * for it yet (Enter before the typing rested, or after the search was closed and opened).
     */
    void stepSearch(const QString& phrase, bool older);
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): brings the message found at idx to the
     * middle of the conversation, loading its history down to it, lit as one a quote leads to
     * (showEntry); all of a long text whose start does not hold a place of the query, and a place
     * deep in a long one in view.
     */
    void bringUpFound(ChatLogIdx idx);
    /**
     * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 3): the places of the search in the words
     * line draws for the entry at idx stand out (Text::setSearchPlaces): every place the query of
     * the contract finds in a message drawn (ChatSearchStepper::shownQuery), or, with one of the
     * desktop's own options, the match the search stands at (regexpPlace); none for any other.
     */
    void markSearchPlaces(ChatLogIdx idx, const ChatLine::Ptr& line);
    /** The same for every line drawn: the query changed. */
    void markSearchPlacesOfAll();
    /** showEntry, then then on the line of idx once it is in the middle and lit. */
    void showEntryThen(ChatLogIdx idx, const std::function<void(const ChatLine::Ptr&)>& then);
    /** The index of the entry a rendered line shows; false for a line of no entry (a day mark). */
    bool idxOfLine(const ChatLine::Ptr& line, ChatLogIdx& idx) const;
    /** Whether the name over an entry opens the author's menu: someone else's, in a group, with a key. */
    bool opensAuthorMenu(const ChatLogItem& item) const;
    /**
     * KHANDAQ (30.11.2026, owner task 9): whether a name of the member of key opens their menu: in
     * a group, someone else's (opensAuthorMenu asks it of an author).
     */
    bool opensMemberMenu(const ToxPk& key) const;
    /**
     * Which names of line, a system row of item, open their member's menu (opensMemberMenu).
     * Returns whether any changed.
     */
    bool openSystemNames(ChatLine& line, const ChatLogItem& item);
    /** The name of a system row under scenePos that opens a menu: its line and its index. */
    bool systemNameAt(QPointF scenePos, ChatLine::Ptr* line, int* index) const;
    /**
     * The entry whose author's name or tile, one that opens a menu, stands at scenePos; name is
     * where.
     */
    bool authorNameAt(QPointF scenePos, ChatLogIdx& idx, QRectF* name = nullptr) const;
    /** KHANDAQ (26.11.2026): the key of the member a mention at scenePos names; empty for none. */
    QString mentionAt(QPointF scenePos) const;
    /** KHANDAQ (parity 28.11.2026): the entry whose Read more is at scenePos; null for none. */
    ChatLine::Ptr readMoreAt(QPointF scenePos) const;
    /** The names that open a menu, set again: after our key in the group changed. */
    void refreshAuthorNames();
    /**
     * KHANDAQ (28.11.2026, owner item 2): the entry whose quote, one that leads to the message it
     * quotes, stands at scenePos.
     */
    bool quoteAt(QPointF scenePos, ChatLogIdx& idx) const;
    /**
     * Runs then on the line of the entry at idx: at once when it is drawn, else once the window of
     * lines drawn has moved round it (jumpToIdx).
     */
    void reachIdx(ChatLogIdx idx, const std::function<void(const ChatLine::Ptr&)>& then);
    /** Runs then on the line of the entry at idx once the lines are drawn again, if it is drawn. */
    void afterRender(ChatLogIdx idx, const std::function<void(const ChatLine::Ptr&)>& then);
    /**
     * The value of the bar that puts lines in the middle of the view; for lines taller together
     * than the view, their top at the top of it.
     */
    qreal middleOf(const std::vector<ChatLine::Ptr>& lines) const;
    /** Scrolls lines to the middle of the view (middleOf). */
    void centreOn(const std::vector<ChatLine::Ptr>& lines);
    /** Lights lines (showEntry), taking the light of others away. */
    void lightUp(const std::vector<ChatLine::Ptr>& lines);
    void setLight(qreal level);
    void endLight();
    /**
     * KHANDAQ (01.12.2026, inbox #102): puts the tint of the open menu (tintForMenu) on the line
     * that draws its message now; a menu whose message went closes.
     */
    void refreshMenuTint();
    void endMenuTint();
    /** Ends the tint and closes its menu. */
    void dropMenu();
    /**
     * KHANDAQ (01.12.2026, #102): the line that draws the entry at idx, that of its anchor for a
     * part of an album; null while none is drawn.
     */
    ChatLine::Ptr lineDrawing(ChatLogIdx idx) const;
    /**
     * KHANDAQ (01.12.2026, inbox #109): the lines of the bubble that shows the entry at idx, top
     * down: lineDrawing, its own while the anchor of its album is not drawn, and the photo whose
     * caption it says or the caption that goes on in its bubble. None while it is not drawn.
     */
    std::vector<ChatLine::Ptr> linesShowing(ChatLogIdx idx) const;
    /**
     * KHANDAQ (01.12.2026, #102): whether a message that comes now moves to its place: while the
     * conversation is open, its end in view and nothing selected that would move with the log.
     */
    bool showsArrivals() const;
    /**
     * KHANDAQ (01.12.2026, #102): the entry at idx, which came last, moves to its place
     * (design/DESIGN.md, "Bubbles", motion): theirs rises a little and fades in; ours comes out of
     * the field, and the log, which scrolled for it, moves up with it. With less motion it fades.
     */
    void arrive(ChatLogIdx idx, int scrolled);
    /** What is on its way is in its place at once. */
    void endArrivals();
    /** KHANDAQ (29.11.2026, owner): a click on the quote of the reply at idx leaves it. */
    void leaveReply(ChatLogIdx idx);
    /** Forgets the way back (replyTrail), and the round button goes. */
    void closeTrail();
    /**
     * KHANDAQ (29.11.2026, review): whether the way back goes to the reply at idx, which the log
     * still shows (goBack).
     */
    bool goesBackTo(ChatLogIdx idx) const;
    /**
     * Shows the round button while the way back is open, named for where it goes: at the end of
     * the chat with no reply to go back to, the way back is done.
     */
    void updateTrailButton();
    /** Puts the round button, which stands in the viewport, at its bottom end corner. */
    void placeTrailButton();
    /**
     * KHANDAQ (task 19 B, 03.12.2026): whether the conversation is on the screen (§1): shown, its
     * window in front and not minimized, nor away (noteAbsence).
     */
    bool badgesOnScreen() const;
    /** Looks for the entries seen within badgeSeenDelayMs, once. */
    void scheduleBadgeCheck();
    /**
     * Tells the book of the entries with a mark whose line stands seen in the view now (§1), in
     * one batch; leaving, as the view goes off the screen, after it was on it.
     */
    void checkBadgesSeen(bool leaving = false);
    /** The look itself: the lines with a mark seen in the view go to the book. */
    void lookForSeenBadges();
    /**
     * Shows the round buttons of the kinds the chat has, with their counts, and hides the rest;
     * with holdNew, one hidden stays so until the look due (checkBadgesSeen).
     */
    void updateBadgeButtons(bool holdNew = false);
    /** Puts them over the round button back from a quote, or at its place. */
    void placeBadgeButtons();
    /** How much lower the transcript ends while they show (calculateSceneRect). */
    int badgeButtonsRoom() const;
    /** The menu of the button of kind: Mark all as read. */
    void showBadgeMenu(Air::BadgeKind kind, const QPoint& globalPos);
    /** Whether the bar at position shows the end of the chat: its foot, the newest entry drawn. */
    bool atTheEnd(int position) const;
    /** Goes to the end of the chat, its newest entries drawn first when they are not. */
    void toTheEnd();
    /** KHANDAQ (28.11.2026, inbox #10): the quotes drawn of a message deleted now say so. */
    void onTargetDeleted();
    /**
     * KHANDAQ (29.11.2026, review): replyTargetDeleted for the reply at idx, as it was found the
     * last time for the same head: the look reads the history, and the transcript draws a line
     * again whenever the entry changes or comes back into the window.
     */
    bool quoteDeletedAt(ChatLogIdx idx, const Air::ReplyMeta& head) const;
    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote of the reply at idx
     * says now (Air::quotedWordsNow), as it was found the last time for the same head; empty for
     * the words its head carries.
     */
    QString quoteWordsAt(ChatLogIdx idx, const Air::ReplyMeta& head) const;
    /**
     * Forgets what was found for the quotes the entry at idx may answer, and gives those of them
     * that are drawn and may name somebody else, or say other words (B1), now.
     */
    std::vector<ChatLogIdx> forgetQuotesNear(ChatLogIdx idx);
    /**
     * KHANDAQ (beta ideas 2026-11-20): the line of the entry under "Unread messages", while it is
     * drawn.
     */
    ChatLine* unreadEntryLine() const;
    /** Puts "Unread messages" at the top of the view, as far as the log goes down. */
    void restOnUnread();
    /** Takes "Unread messages" away; the lines after it close up. */
    void dropUnreadMark();
    /** Lays out again from the entry at idx on, as its line "Unread messages" comes or goes. */
    void relayoutFromEntry(ChatLogIdx idx);
    /** Puts "Unread messages" over the entry at idx; the view goes there only if it moves. */
    void placeUnreadMark(ChatLogIdx idx, bool moves);
    /**
     * KHANDAQ (01.12.2026, inbox #104): notes how the log stands as its window goes off the screen
     * (minimized, hidden in the tray) with the chat in it; one left for another chat is no absence.
     */
    void noteAbsence();
    /** KHANDAQ (01.12.2026, inbox #104): its window is back on the screen. */
    void endAbsence();
    /** The window whose expose events count (followExposure); null for none. */
    void watchWindow(QWindow* handle);
    /**
     * An entry came once the window is back: one of the absence still (Air::absenceGoesOn) takes
     * the line, or leaves the view at it; inPlace says whether the view was there as it came.
     */
    void catchUp(bool inPlace);
    /**
     * "Unread messages" goes over the first entry of the absence (Air::absenceLineOf), once for
     * each absence.
     */
    void markAbsence(qint64 nowMs);

private:
    /** The chat's wallpaper over the palette in force, found again as either changes. */
    void followWallpaper();
    /** The area the wallpaper stands on, in global coordinates: the log, and over it the plate while it shows. */
    QRect wallpaperArea() const;
    /**
     * KHANDAQ (task 16, stage 3, part 3): a photo's picture is cut again from its file when the area changes size
     * (now, when there is none yet; else once the size settles), off the main thread, one cut at a time.
     */
    void wantWallpaperCut();
    void cutWallpaper();
    /** The cut goes (the conversation hidden, another wallpaper): nothing of the photo is kept. */
    void dropWallpaperCut();

    enum class SelectionMode
    {
        None,
        Precise,
        Multi,
    };

    enum class AutoScrollDirection
    {
        NoDirection,
        Up,
        Down,
    };

    AirWallpaper::Look wallpaperLook;
    QPointer<QWidget> wallpaperPlate;
    QString wallpaperChat;
    /** KHANDAQ (task 16, stage 3, part 3): the stored file of the photo drawn, its cut, and the cut under way. */
    QString wallpaperFile;
    QImage wallpaperPicture;
    QTimer* wallpaperCutTimer = nullptr;
    bool wallpaperCutting = false;
    quint64 wallpaperCutRound = 0;
    QAction* copyAction = nullptr;
    QAction* selectAllAction = nullptr;
    QGraphicsScene* scene = nullptr;
    QGraphicsScene* busyScene = nullptr;
    QList<ChatLine::Ptr> visibleLines;
    ChatLine::Ptr typingNotification;
    ChatLine::Ptr busyNotification;
    /** The interface direction the lines are laid out for. */
    Qt::LayoutDirection lineDirection = Qt::LeftToRight;

    // selection

    // For the time being we store these selection indexes as ChatLine::Ptrs. In
    // order to do multi-selection we do an O(n) search in the chatline storage
    // to determine the index. This is inefficient but correct with the moving
    // window of storage. If this proves to cause performance issues we can move
    // this responsibility into ChatlineStorage and have it coordinate the
    // shifting of indexes
    ChatLine::Ptr selClickedRow; // These 4 are only valid while selectionMode != None
    int selClickedCol = -1;
    ChatLine::Ptr selFirstRow;
    ChatLine::Ptr selLastRow;
    QColor selectionRectColor;
    SelectionMode selectionMode = SelectionMode::None;
    QPointF clickPos;
    QGraphicsRectItem* selGraphItem = nullptr;
    QTimer* selectionTimer = nullptr;
    QTimer* workerTimer = nullptr;
    QTimer* multiClickTimer = nullptr;
    AutoScrollDirection selectionScrollDir = AutoScrollDirection::NoDirection;
    /** Where a selection past an edge scrolls; the timer of it runs only meanwhile. */
    void setSelectionScroll(AutoScrollDirection direction);
    int clickCount = 0;
    QPoint lastClickPos;
    Qt::MouseButton lastClickButton;

    // worker vars
    size_t workerLastIndex = 0;
    bool workerStb = false;
    ChatLine::Ptr workerAnchorLine;

    // layout: kq-log, 12 px above and below the lines, and 2 px over "typing". KHANDAQ (#102): the
    // lines say the gaps between them (ChatLine::gapUnder) and keep their own margins at the sides.
    QMargins margins = QMargins(0, 12, 0, 12);
    qreal lineSpacing = 2.0;
    bool personChat = false;
    bool groupChat = false;
    bool notesChat = false;
    ToxPk groupSelfKey;
    /** KHANDAQ (inbox #74): setGroupPreviousKeys. */
    QVector<ToxPk> groupPreviousKeys;
    /** KHANDAQ (names, 30.11.2026): setMentionMembers, and what they are named by. */
    QVector<Air::GroupMember> mentionMembers;
    QStringList mentionNames;
    /** KHANDAQ (#102): setMemberPhotos. */
    QHash<QString, QPixmap> memberPhotos;
    /** KHANDAQ (names, 30.11.2026): setReplyAuthors. */
    std::function<Air::QuotedAuthor(const QString& keyEnd)> replyAuthors;
    /** KHANDAQ (02.12.2026, inbox #113): setOwnNames. */
    std::function<QString(const ChatLogItem& item)> ownNames;
    /** KHANDAQ (inbox #137): setPreviewFiles. */
    std::function<bool(const QByteArray& fileId)> previewFiles;
    std::function<bool(const ToxPk& member)> memberOnline;
    /** KHANDAQ (MSG-45): setQuickReaction. */
    std::function<bool(ChatLogIdx idx)> quickReaction;
    /** The end of the log as the transcript heard of it: an entry told of past it is new. */
    ChatLogIdx seenEnd{0};
    /**
     * KHANDAQ (29.11.2026, inbox #66): the end of the log when the view was last cleared (clear());
     * 0 while it was not, or once a jump went back before it (reachIdx).
     */
    ChatLogIdx clearedEnd{0};
    /**
     * KHANDAQ (inbox #67): the lines drawn reach the end of the chat, as the window last set asked
     * (setRenderedWindowStart) or the view was cleared: an entry that comes after them is drawn.
     */
    bool drawnToEnd = true;
    /** A left press landed on a name that opens a menu: a release on it, without a drag, opens it. */
    bool authorPressed = false;
    ChatLogIdx pressedAuthor{0};
    /** KHANDAQ (26.11.2026): the member whose mention a left press landed on; empty for none. */
    QString pressedMention;
    /** KHANDAQ (28.11.2026): a left press landed on the quote of the entry at pressedQuote. */
    bool quotePressed = false;
    ChatLogIdx pressedQuote{0};
    /**
     * KHANDAQ (voice knob, 29.11.2026): the last left press landed on the knob of a voice note,
     * which the pointer drags from there: the drag selects nothing and scrolls nothing
     * (FileTransferWidget::holdsPointer).
     */
    bool knobPressed = false;
    /** KHANDAQ (28.11.2026): the lines that are lit (showEntry), and the light's animation. */
    std::vector<std::weak_ptr<ChatLine>> litLines;
    QPointer<QVariantAnimation> lightFade;
    /** KHANDAQ (#109): the captions by the photos they stand under (applyEntryFlags). */
    std::map<ChatLogIdx, ChatLogIdx> captions;
    /** KHANDAQ (01.12.2026, inbox #102): tintForMenu: the menu, its message and the line tinted. */
    QPointer<AirMessagePopup> tintMenu;
    ChatLogIdx tintIdx{0};
    std::weak_ptr<ChatLine> tintLine;
    /**
     * KHANDAQ (01.12.2026, #102): showChoice. KHANDAQ (MSG-09): the lines tinted, the words under
     * a picture with it.
     */
    bool choosing = false;
    std::set<ChatLogIdx> chosen;
    /** KHANDAQ (01.12.2026, #102): the menu key asks for the menu now (event). */
    bool askedByKey = false;
    /**
     * KHANDAQ (01.12.2026, #102): the messages on their way (arrive), and how far over the top of
     * the view the lines stand that are drawn in it as they move up with them.
     */
    QVector<QVariantAnimation*> arrivals;
    qreal arrivalReach = 0.0;
    /** KHANDAQ (29.11.2026, owner): the way back (replyTrail), and the round button for it. */
    std::vector<ChatLogIdx> trail;
    /** From a click on a quote until the way back is done or forgotten. */
    bool trailOpen = false;
    QAbstractButton* trailButton = nullptr;
    /** KHANDAQ (inbox #123): setPlaceKeeper. */
    std::function<Air::Resume::Place()> placeKept;
    std::function<void(const Air::Resume::Place&)> placeKeep;
    /** The messages of others that came while the end was not in view and are not seen yet. */
    std::set<ChatLogIdx> unseenBelow;
    /** KHANDAQ (task 19 B, 03.12.2026): setBadges, and the two round buttons. */
    QPointer<ChatBadgeBook> badgeBook;
    QString badgeChatKey;
    QTimer* badgeTimer = nullptr;
    QAbstractButton* mentionButton = nullptr;
    QAbstractButton* reactionButton = nullptr;
    /**
     * KHANDAQ (29.11.2026, review): what quoteDeletedAt found for the head of a reply, KHANDAQ
     * (02.12.2026, inbox #115) and quotedAuthorAt; by the index of the reply.
     */
    struct QuoteFound
    {
        Air::ReplyMeta head;
        bool deletedKnown = false;
        bool deleted = false;
        bool authorKnown = false;
        Air::QuotedAuthor author;
        /** KHANDAQ (task 26): whether it quotes a video message, and that circle's file. */
        bool circleKnown = false;
        bool circle = false;
        QString circlePath;
        /** KHANDAQ (B1): what it says now (quoteWordsAt). */
        bool wordsKnown = false;
        QString words;
    };
    mutable std::unordered_map<size_t, QuoteFound> quotesFound;
    QuoteFound& quoteFoundAt(ChatLogIdx idx, const Air::ReplyMeta& head) const;
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): whether the head of the reply at idx
     * names a video message, among the entries dated near the time it names; path takes the file
     * of that circle once it is here.
     */
    bool quotedCircleAt(ChatLogIdx idx, const Air::ReplyMeta& head, QString* path) const;
    /** KHANDAQ (parity 28.11.2026): the entry whose Read more a left press landed on. */
    std::weak_ptr<ChatLine> pressedMore;
    /** KHANDAQ (30.11.2026, owner task 9): the system row and its name a left press landed on. */
    std::weak_ptr<ChatLine> pressedSystemLine;
    int pressedSystemName = -1;
    bool personOnline = true;
    Air::NetworkState network = Air::NetworkState::Direct;
    qint64 seenUpToMs = -1;
    QString personName;
    bool typingShown = false;
    /**
     * KHANDAQ (beta ideas 2026-11-20): "Unread messages" over the entry at unreadIdx (markUnread);
     * null when there is none. It is no line of chatLineStorage: layout() sets it over its entry
     * whenever that one is drawn.
     */
    ChatLine::Ptr unreadMark;
    ChatLogIdx unreadIdx{0};
    /** The view starts at unreadMark until something else moves it; a layout goes back there. */
    bool restsOnUnread = false;
    /**
     * KHANDAQ (01.12.2026, inbox #104): its window is off the screen; the last absence, and
     * whether it has its line.
     */
    bool away = false;
    Air::Absence absence;
    bool absenceMarked = false;
    /** KHANDAQ (01.12.2026, inbox #104): followExposure, and the window it watches. */
    bool exposureTold = false;
    QPointer<QWindow> watchedWindow;
    /** Lines whose file entry changed its height: laid out again on the next turn of the loop. */
    std::vector<std::weak_ptr<ChatLine>> resizedLines;
    QTimer* resizedLater = nullptr;
    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): which circle autoplays, chosen again on
     * the next turn of the loop after the view moves, the window comes or goes to the front, a circle
     * comes, or one stops playing with sound.
     */
    QTimer* circleChoice = nullptr;
    /**
     * Of the circles that are here on screen, the one nearest the end of the log that is at least
     * half on screen autoplays, muted and looping (Air::VideoMessage::autoplayChoice); none with
     * reduced motion, a power saver, a window that is not active, or a view not shown.
     */
    void chooseCircleAutoplay();
    /** KHANDAQ (task 26): the chat is left: a circle of it that plays or autoplays stops. */
    void stopOwnCircles();

    /**
     * KHANDAQ (task 29, docs/PLAY-NEXT.md): this conversation owns the chain of a voice note or a
     * circle of it that the person started or resumed, or that the chain started: when it plays to
     * the end of its file by itself, the conversation open all the while, the next voice note or
     * circle below starts as a tap would start it. The players tell of starts, stops and ends;
     * anything that takes the person away (leaving, a call, a recording, a search, Select) cuts it.
     */
    struct PlayChain
    {
        /** The voice note or circle that plays now, as the players last told; empty for none. */
        QString playing;
        /** The last one that started; its entry in this log, when it is one (ours). */
        QString last;
        ChatLogIdx idx{0};
        bool ours = false;
        /** Something took the person away since it started: its end starts nothing. */
        bool cut = false;
        /** Each start and each cut: what a render brings later for an older one is dropped. */
        int generation = 0;
        /** The next one whose bytes are coming (section 4). */
        bool waiting = false;
        ChatLogIdx waitIdx{0};
        /** Of the one that ended: seen as it ended, and the keyboard focus on it. */
        bool endedSeen = false;
        bool endedFocused = false;
    };
    PlayChain chain;
    QTimer* chainWait = nullptr;
    /** The last turn of the wheel or the touchpad over the log; the person may still scroll it. */
    QElapsedTimer lastWheel;
    /** The move of the log to the next one (section 6), stopped by a hand on the log. */
    QPointer<QVariantAnimation> chainScroll;
    /** What a screen reader hears as the next one starts; nothing is shown (section 7). */
    QLabel* chainWords = nullptr;

    /** A player told of path: playsNow, it plays (with sound, for a circle). */
    void followPlayer(const QString& path, bool playsNow);
    /** Anything that takes the person away: the end of what plays starts nothing, a wait ends. */
    void cutChain();
    void endChainWait();
    /** A player told that path played to the end of its file by itself. */
    void playedToEnd(const QString& path, qint64 seekLeftMs);
    /** The entry of a voice note or circle at path among the lines drawn; false for none. */
    bool chainEntryOf(const QString& path, ChatLogIdx* idx) const;
    /** The message at idx as the chain sees it. */
    Air::PlayNext::Row chainRowOf(ChatLogIdx idx) const;
    /** The conversation is open: shown in a window that is neither minimised nor hidden. */
    bool openForChain() const;
    /** The person is scrolling the log: the bar held, a drag selecting, the wheel just turned. */
    bool scrolledByHand() const;
    void checkChainWait();
    /** Draws the entry at idx if it is not, then plays it (playChained). */
    void startChained(ChatLogIdx idx);
    void playChained(const ChatLine::Ptr& line, int generation);
    void scrollChainTo(qreal top, bool animate);
    void sayNext(bool circle);

    IChatLog& chatLog;
    /** KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): Colored names in groups, on by default. */
    bool colorizeNames = true;
    SearchPos searchPos;
    /** KHANDAQ (inbox #114): the search by the contract (docs/CHAT-SEARCH.md). */
    ChatSearchStepper* searchStepper = nullptr;
    /**
     * KHANDAQ (inbox #114): with one of the desktop's own options on, the match the search stands
     * at, in the words of its entry (Air::entryWords), which stands out (markSearchPlaces).
     */
    struct RegexpPlace
    {
        bool found = false;
        ChatLogIdx idx{0};
        int start = 0;
        int length = 0;
    };
    RegexpPlace regexpPlace;
    const Core& core;
    bool scrollMonitoringEnabled = true;

    std::unique_ptr<ChatLineStorage> chatLineStorage;
    /** KHANDAQ (30.11.2026, inbox #72): the places of the entries, by time in a group. */
    std::unique_ptr<DisplayOrder> displayOrder;
    /** The order of the whole log for a search after a clear (wholeOrder); made on demand. */
    std::unique_ptr<DisplayOrder> searchOrder;
    /** KHANDAQ (30.11.2026): the albums of the log, and when the next one moving turns quiet. */
    std::unique_ptr<ChatAlbums> albums;
    /** KHANDAQ (15.12.2026, inbox #171): the lines of the forwarded files drawn (ChatFileLines). */
    std::unique_ptr<ChatFileLines> fileLines;
    /**
     * KHANDAQ (inbox #171): in Saved Messages, how a file kept with its line stands, by the id of
     * the file (isOurs and runKeyOf read it, which know no place of the log).
     */
    std::map<QByteArray, Air::ForwardShown> keptLines;
    QTimer* albumsQuiet = nullptr;

    std::vector<std::function<void(void)>> renderCompletionFns;
    DocumentCache& documentCache;
    SmileyPack& smileyPack;
    Settings& settings;
    Style& style;
    IMessageBoxManager& messageBoxManager;
};
