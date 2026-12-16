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

#include "chatline.h"
#include "src/core/toxfile.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airmention.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airreplyheads.h"
#include "src/persistence/history.h"

#include <QDateTime>

class CoreFile;
class QGraphicsScene;
class DocumentCache;
class Text;
class SmileyPack;
class Settings;
class Style;
class IMessageBoxManager;
namespace Air {
struct SystemRow;
}

class ChatMessage : public ChatLine
{
public:
    using Ptr = std::shared_ptr<ChatMessage>;

    enum SystemMessageType
    {
        INFO,
        ERROR,
        TYPING,
    };

    enum MessageType
    {
        NORMAL,
        ACTION,
        ALERT,
    };

    ChatMessage(DocumentCache& documentCache, Settings& settings, Style& style);
    ~ChatMessage();
    ChatMessage(const ChatMessage&) = default;
    ChatMessage(ChatMessage&&) = default;

    /** Who wrote an entry of the transcript, and the state of our own messages. */
    struct AirLook
    {
        /**
         * "You" for our own messages; the author's name otherwise, its first word in a chat with a
         * person and all of it in a group (Air::authorName).
         */
        QString who;
        /** The author's tone, Air::youTone for our own messages; -1 signs the entry in ink-2. */
        int tone = -1;
        /**
         * KHANDAQ (01.12.2026, #102): the role of a founder or a moderator of the group in words,
         * after their name over their run (AirAuthorName); empty for anyone else.
         */
        QString role;
        /**
         * KHANDAQ (01.12.2026, #102): ours, under any of our keys; in the notes everything is. Its
         * bubble stands at the end edge (ChatLine::setBubble).
         */
        bool own = false;
        /** Our own messages to a person and our texts in a group carry a state mark. */
        bool hasMark = false;
        Air::EntryStatus status = Air::EntryStatus::None;
        /** Who wrote it, as a screen reader says it: "You" or the whole name; empty in notes. */
        QString spokenWho;
        /**
         * KHANDAQ (26.11.2026): a private message of a group, what its first line says of who gets
         * it ("Privately to Maryam: other members don't see this"); empty for any other entry.
         */
        QString privateNote;
        /** KHANDAQ (26.11.2026): its mention block names the key the group knows us by. */
        bool mentionsYou = false;
        /**
         * KHANDAQ (28.11.2026, inbox #10): it is a reply to a message deleted here: its quote says
         * so and leads nowhere (AirQuote::setDeleted).
         */
        bool quoteDeleted = false;
        /**
         * KHANDAQ (29.11.2026, review): its quote names the message by its time, so it may lead
         * to it (AirQuote::setNamed).
         */
        bool quoteNamed = false;
        /**
         * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): its quote is of a video message,
         * quoted round, with the file of that circle once it is here (AirQuote::setCircle).
         */
        bool quoteCircle = false;
        QString quoteCirclePath;
        /**
         * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what its quote says in place of
         * the words its head carries: the words now of the message it quotes, edited since, or the
         * label of a picture whose caption was saved empty (Air::quotedWordsNow); empty for those
         * it carries.
         */
        QString quoteWords;
        /**
         * KHANDAQ (names, 30.11.2026, NAMES.md §4): the mentions of its block that name a member by
         * the handle this client gives them (Air::knownMentions); only these stand out as
         * mentions. None outside a group.
         */
        QVector<Air::Mention> mentions;
        /**
         * KHANDAQ (names, 30.11.2026, NAMES.md §9, audit X-3): whom its quote names, and in which
         * tone (Air::quotedAuthor).
         */
        Air::QuotedAuthor quoted;
        /**
         * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): an entry of a group while Colored names
         * in groups is off: the author over its run and the name of its quote in the bubble's ink,
         * not in their tones; nobody known stays in the meta ink, the tiles keep their tones.
         */
        bool namesInInk = false;
        /**
         * KHANDAQ (02.12.2026, inbox #113): the line over the words of a forward, as the chat reads
         * its header (Air::showForward), the label of a key filled in; none for any other entry.
         */
        Air::ForwardLine forward;
    };

    /**
     * A message: the words it shows (Air::readMessageText, or the sentence for a form this version
     * cannot read), the quote of a reply above them, and its marks (an edit by its author, the
     * reactions on it) under them.
     */
    static ChatMessage::Ptr createChatMessage(const AirLook& look, const QString& sender,
                                              const QString& rawMessage, MessageType type,
                                              const QDateTime& date, const Air::EntryMarks& marks,
                                              DocumentCache& documentCache, SmileyPack& smileyPack,
                                              Settings& settings, Style& style);
    /**
     * A line nobody wrote (a system message). KHANDAQ (30.11.2026, owner task 9): its words as
     * Air::systemRow lays them out, plain text with the names of members apart (AirSystemLine).
     */
    static ChatMessage::Ptr createChatInfoMessage(const Air::SystemRow& row, SystemMessageType type,
                                                  const QDateTime& date, DocumentCache& documentCache, Settings& settings,
                                                  Style& style);
    /**
     * A file: its card, and its reactions under it. KHANDAQ (28.11.2026): a file sent as a reply
     * (ToxFile::replyHeader) has the quote over its card that a text reply has.
     */
    static ChatMessage::Ptr createFileTransferMessage(
        const AirLook& look, CoreFile& coreFile, ToxFile file, const QDateTime& date,
        const Air::EntryMarks& marks, DocumentCache& documentCache, SmileyPack& smileyPack,
        Settings& settings, Style& style, IMessageBoxManager& messageBoxManager);
    /**
     * KHANDAQ (30.11.2026): an album of photos and videos (AirAlbumGrid) as one entry: the line of
     * a file entry with the grid in the place of the file, the quote of the reply its first item
     * was sent as (replyHeader), and the reactions of all its items (DESIGN-media-albums.md 5).
     */
    static ChatMessage::Ptr createAlbumMessage(const AirLook& look, QWidget* grid,
                                               const QDateTime& date, const Air::EntryMarks& marks,
                                               const QString& replyHeader,
                                               DocumentCache& documentCache,
                                               SmileyPack& smileyPack, Settings& settings,
                                               Style& style);
    /**
     * A call: the phone glyph and its words ("Call, 4:12", "Missed call"), without an author.
     * KHANDAQ (#102): own: we called, so its bubble stands at the end edge.
     */
    static ChatMessage::Ptr createCallEntry(const QString& words, bool own, const QDateTime& date,
                                            DocumentCache& documentCache, Settings& settings,
                                            Style& style);
    /** "Today", "Yesterday" or the date, above the first entry of a day. */
    static ChatMessage::Ptr createDayMark(const QString& text, DocumentCache& documentCache,
                                          Settings& settings, Style& style);
    /**
     * KHANDAQ (beta ideas 2026-11-20): "Unread messages", above the first entry that came while the
     * conversation was not in front (ChatWidget::markUnread).
     */
    static ChatMessage::Ptr createUnreadMark(const QString& text, DocumentCache& documentCache,
                                             Settings& settings, Style& style);
    /** The text font of the transcript: the design's body text, unless the user chose a font. */
    static QFont bodyFont(Settings& settings);
    static ChatMessage::Ptr createTypingNotification(DocumentCache& documentCache, Settings& settings, Style& style);
    static ChatMessage::Ptr createBusyNotification(DocumentCache& documentCache, Settings& settings, Style& style);

    /**
     * Changes the state mark of one of our messages. KHANDAQ (owner, 28.11.2026): returns whether
     * the mark came or went (AirMark::isShown), so the time at the end of the entry moves.
     */
    bool setStatus(Air::EntryStatus status);
    /**
     * KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): the time at the end of a
     * message entry, which its author's packet 02 69 moves to when it was written after the entry
     * was drawn. Returns whether it changed, so the entry is laid out again: the time may be wider.
     */
    bool setTime(const QDateTime& date);
    /**
     * Shows what changed on a message since it was drawn (stage 3, item 10): the new words of an
     * edit, its type (KHANDAQ, beta feedback 2026-11-22: a saved message edited into an action or
     * out of one), and the marks. Returns whether the entry may have changed its height.
     */
    bool updateMessage(const QString& rawMessage, MessageType type, const Air::EntryMarks& marks,
                       SmileyPack& smileyPack,
                       const QVector<Air::Mention>& mentions = QVector<Air::Mention>());
    /** Shows the marks of an entry anew; returns whether it may have changed its height. */
    bool updateMarks(const Air::EntryMarks& marks);
    /**
     * KHANDAQ (parity 28.11.2026, Android #247): whether the entry shows only the start of its
     * words, which are longer than Air::longTextMaxChars, with Read more under it.
     */
    bool showsTextStart() const;
    /**
     * Where the start the entry shows ends in its words, as Air::entryWords has them; -1 while it
     * shows them whole.
     */
    int textStartEnd() const;
    /**
     * KHANDAQ (01.12.2026, #102): where the words its text shows start in its words, as
     * Air::entryWords has them: after the header of a forward, which stands on a line of its own
     * (AirForwardLine); 0 for any other entry.
     */
    int textStart() const;
    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 4): where a position of the words its text shows
     * (after textStart) stands in the text drawn, once Hide the marks took the marks out before it.
     */
    int drawnPosition(int typed) const;
    /**
     * Shows the whole of the words of an entry that shows their start, as Read more asks; an edit
     * keeps them whole then. Returns whether it did: the entry is taller then.
     */
    bool showWholeText(SmileyPack& smileyPack);
    /**
     * KHANDAQ (28.11.2026): the quote over a file entry as the reply it was sent as reads
     * (ToxFile::replyHeader): one that came after the file shows. Returns whether the entry may
     * have changed its height.
     */
    bool updateFileReply(const QString& replyHeader);
    /**
     * KHANDAQ (28.11.2026, inbox #10): the quote over the entry says that the message it quotes
     * was deleted here, or quotes it again. Returns whether the entry may have changed its height.
     */
    bool setQuoteDeleted(bool deleted);
    /** KHANDAQ (task 26): its quote is of a video message (AirQuote::setCircle). */
    bool setQuoteCircle(bool circle, const QString& path);
    /** KHANDAQ (29.11.2026, review): the quote over the entry names its message by its time. */
    void setQuoteNamed(bool named);
    /** KHANDAQ (X-6): the name of its quote in the bubble's ink (AirLook::namesInInk). */
    void setQuoteNameInInk(bool inInk);
    /**
     * KHANDAQ (B1): what its quote says now (AirLook::quoteWords), empty for the words its head
     * carries. Returns whether the entry may have changed its height.
     */
    bool setQuoteWords(const QString& words);
    /**
     * KHANDAQ (names, 30.11.2026): the name of the author its quote answers as this device has it
     * now (AirLook::quoted). Returns whether the entry may have changed its height.
     */
    bool setQuoted(const Air::QuotedAuthor& author);
    /**
     * KHANDAQ (0.2.63): the author over the entry as look has them now: a member a group relayed an
     * entry of before it knew them takes their name once it does (ChatHistory::nameUnnamedAuthors),
     * and one who was given a role or lost it takes the word for it (AirLook::role).
     * @return Whether it changed, and the line may with it
     */
    bool updateAuthor(const AirLook& look);
    /**
     * An entry as iOS says it: who wrote it and when, its words, that it mentions you, the state
     * of a message of ours; a day mark says its day.
     */
    QString spokenText() const override;
    QString toString() const;
    bool isAction() const;
    void setAsAction();
    void hideSender();
    void hideDate();

protected:
    static QString wrapDiv(const QString& str, const QString& div);
    /** KHANDAQ (#102): the bubble of the entry (setBubble) from what it is now. */
    bool updateBubble(bool ours);
    /**
     * KHANDAQ (#102): whether the entry stands without a bubble (setLargeEmoji): a message of one
     * to three emoji and nothing else, which answers none. A private one keeps the bubble that
     * says so.
     */
    void updateLargeEmoji();

private:
    /**
     * The text of a message entry, content 1: the words rawMessage shows (AirStrings::messageWords),
     * sender signs an action. KHANDAQ (26.11.2026): each @handle its mention block names stands out
     * as a link to the member (Air::mentionLink). KHANDAQ (28.11.2026): a place a phone shared is
     * its card, its map and its coordinates (AirLocationCard). KHANDAQ (parity 28.11.2026, Android
     * #247): of words longer than Air::longTextMaxChars only their start (Air::longTextHead) and
     * Read more under it, unless whole; startEnd is where that start ends, -1 for whole words.
     * KHANDAQ (01.12.2026, #102): it shows the words from bodyStart on (textStart).
     */
    static ChatLineContent* createBody(const QString& rawMessage, const QString& sender,
                                       MessageType type, bool whole, int bodyStart, int& startEnd,
                                       QVector<int>& hiddenUnits,
                                       const QVector<Air::Mention>& mentions,
                                       DocumentCache& documentCache, SmileyPack& smileyPack,
                                       Settings& settings, Style& style);
    /** Shows the quote of quoteRaw under the author it names; as AirQuote::setQuote. */
    bool showQuote();
    /**
     * KHANDAQ (#102, inbox #113): where the words of the entry start after the header of a forward
     * (Air::forwardHeaders).
     */
    void readForward();
    /** Says on its line whom what the entry carries on came from; returns whether it changed. */
    bool showForward();


    bool action = false;
    QString spokenWho;
    bool mentionsYou = false;
    /** What a message entry was drawn from, to draw its words again after an edit. */
    QString rawText;
    QString senderName;
    MessageType messageType = NORMAL;
    /**
     * A message, whose author may change it, or an album, whose caption may change (task 24): its
     * time says "edited" then. A file is not.
     */
    bool editable = false;
    /** KHANDAQ (parity 28.11.2026): where the start of the words shown ends; -1 for all of them. */
    int startEnd = -1;
    /** Read more asked for the whole words: the entry shows them so from then on. */
    bool wholeText = false;
    /** KHANDAQ (#102): textStart(), and the line over the words of a forward (AirLook::forward). */
    int bodyStart = 0;
    /**
     * KHANDAQ (15.12.2026, inbox #171): the entry is a file's or an album's, whose line over it
     * says whom a forwarded one came from (AirLook::forward, from its line), whatever words it has.
     */
    bool forwardOfFile = false;
    /** KHANDAQ (X-6): the units of the words shown that Hide the marks took out, in order. */
    QVector<int> hiddenUnits;
    /** KHANDAQ (X-6): the choice of Text formatting the words were drawn in (Settings::StyleType). */
    int drawnStyle = -1;
    Air::ForwardLine forwardLine;
    /** KHANDAQ (names, 30.11.2026): AirLook::mentions, as the words were drawn with them. */
    QVector<Air::Mention> mentions;
    /** KHANDAQ (names, 30.11.2026): AirLook::quoted. */
    Air::QuotedAuthor quoted;
    /** What the quote is read from: the message, or the reply a file was sent as. */
    QString quoteRaw;
    /** KHANDAQ (B1): AirLook::quoteWords, what the quote says in place of the words of its head. */
    QString quoteNow;
    DocumentCache& documentCache;
    Settings& settings;
    Style& style;
};
