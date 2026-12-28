/*
    Copyright © 2019 by The qTox Project Contributors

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

#include "message.h"
#include "src/core/core.h"
#include "src/core/toxfile.h"
#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/air/airattachments.h"
#include "src/model/air/airchatsearch.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmodel.h"
#include "src/model/air/airreplytarget.h"
#include "src/model/chatlogitem.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/model/systemmessage.h"
#include "src/widget/searchtypes.h"
#include "util/strongtype.h"

#include <algorithm>
#include <cassert>
#include <cstdint>
#include <functional>
#include <limits>
#include <tuple>
#include <vector>

using ChatLogIdx =
    NamedType<size_t, struct ChatLogIdxTag, Orderable, UnderlyingAddable, UnitlessDifferencable, Incrementable>;
Q_DECLARE_METATYPE(ChatLogIdx)

struct SearchPos
{
    // Index to the chat log item we want
    ChatLogIdx logIdx;
    // Number of matches we've had. This is always number of matches from the
    // start even if we're searching backwards.
    size_t numMatches;

    bool operator==(const SearchPos& other) const
    {
        return tie() == other.tie();
    }

    bool operator!=(const SearchPos& other) const
    {
        return tie() != other.tie();
    }

    bool operator<(const SearchPos& other) const
    {
        return tie() < other.tie();
    }

    std::tuple<ChatLogIdx, size_t> tie() const
    {
        return std::tie(logIdx, numMatches);
    }
};

struct SearchResult
{
    bool found;
    SearchPos pos;
    size_t start;
    size_t len;

    // This is unfortunately needed to shoehorn our API into the highlighting
    // API of above classes. They expect to re-search the same thing we did
    // for some reason
    QRegularExpression exp;
};

class IChatLog : public QObject
{
    Q_OBJECT
public:
    virtual ~IChatLog() = default;

    /**
     * @brief Returns reference to item at idx
     * @param[in] idx
     * @return Variant type referencing either a ToxFile or Message
     * @pre idx must be between currentFirstIdx() and currentLastIdx()
     */
    virtual const ChatLogItem& at(ChatLogIdx idx) const = 0;

    /**
     * @brief searches forwards through the chat log until phrase is found according to parameter
     * @param[in] startIdx inclusive start idx
     * @param[in] phrase phrase to find (may be modified by parameter)
     * @param[in] parameter search parameters
     */
    virtual SearchResult searchForward(SearchPos startIdx, const QString& phrase,
                                       const ParameterSearch& parameter) const = 0;

    /**
     * @brief searches backwards through the chat log until phrase is found according to parameter
     * @param[in] startIdx inclusive start idx
     * @param[in] phrase phrase to find (may be modified by parameter)
     * @param[in] parameter search parameters
     */
    virtual SearchResult searchBackward(SearchPos startIdx, const QString& phrase,
                                        const ParameterSearch& parameter) const = 0;

    /**
     * @brief The underlying chat log instance may not want to start at 0
     * @return Current first valid index to call at() with
     */
    virtual ChatLogIdx getFirstIdx() const = 0;

    /**
     * @return current last valid index to call at() with
     */
    virtual ChatLogIdx getNextIdx() const = 0;

    struct DateChatLogIdxPair
    {
        QDate date;
        ChatLogIdx idx;
    };

    /**
     * @brief Gets indexes for each new date starting at startDate
     * @param[in] startDate date to start searching from
     * @param[in] maxDates maximum number of dates to be returned
     */
    virtual std::vector<DateChatLogIdxPair> getDateIdxs(const QDate& startDate,
                                                        size_t maxDates) const = 0;

    /**
     * @brief Inserts a system message at the end of the chat
     * @param[in] message systemMessage to insert
     */
    virtual void addSystemMessage(const SystemMessage& message) = 0;

    /**
     * @brief Whether the log shows the item where it stands: a message the user cancelled is not
     * shown, nor one the delivery gave up on, which waits for "Retry" below the log instead
     * @param[in] idx index of an item of this log
     */
    virtual bool isShown(ChatLogIdx idx) const
    {
        std::ignore = idx;
        return true;
    }

    /**
     * @brief Whether the item is a message the user cancelled: it keeps its index until the next
     * start, but is gone for everyone
     * @param[in] idx index of an item of this log
     */
    virtual bool isCancelled(ChatLogIdx idx) const
    {
        std::ignore = idx;
        return false;
    }

    /**
     * @brief KHANDAQ (0.2.63): our own reaction to the message or the file at idx, one per entry,
     * as on the phones: the same emoji again takes it back, another takes its place. It is kept
     * under Air::ownReactionActor, and the entry shows it (itemUpdated).
     * @param[in] idx index of an item of this log
     * @param[in] emoji the emoji chosen
     * @param[out] ownAfter takes our reaction after the change: its emoji, or empty when there is
     * none; may be null
     * @return Whether the reactions of the entry changed; false for a log that keeps none
     */
    virtual bool toggleOwnReaction(ChatLogIdx idx, const QString& emoji, QString* ownAfter)
    {
        std::ignore = idx;
        std::ignore = emoji;
        std::ignore = ownAfter;
        return false;
    }

    /**
     * @brief KHANDAQ (26.11.2026): the private message with a member of a group that the item at
     * idx is: the feed of the group draws it apart, and a reply to it goes privately
     * @param[in] idx index of an item of this log
     * @return The member and the side; a null one for any other item, and in a log that keeps no
     * marks
     */
    virtual Air::PrivateEntry privateEntry(ChatLogIdx idx) const
    {
        std::ignore = idx;
        return Air::PrivateEntry();
    }

    /**
     * @brief KHANDAQ (28.11.2026): our own text at idx takes raw, edited at time (seconds since
     * 1970): the words of an edit after the markup it had (Air::editableWordsStart). It shows
     * "edited" (itemUpdated), and a log that keeps its entries keeps that too
     * @param[in] idx index of an item of this log
     * @return False, and nothing changes, for an item that is no text of ours shown, the same
     * words, or a log that edits nothing
     */
    virtual bool editOwnText(ChatLogIdx idx, const QString& raw, quint32 time)
    {
        std::ignore = idx;
        std::ignore = raw;
        std::ignore = time;
        return false;
    }

    /**
     * @brief KHANDAQ (28.11.2026, inbox #10): the messages of others deleted in this conversation,
     * by their author and time, which the head of a reply names a message by: a reply to one of
     * them says the message was deleted (Air::replyTargetDeleted). A log that keeps its entries
     * keeps them after a restart too
     * @return The oldest first; none in a log that deletes nothing
     */
    virtual QVector<Air::DeletedTarget> deletedTargets() const
    {
        return {};
    }

    /**
     * @brief KHANDAQ (wave 1, 30.11.2026): the message or the file at idx, ours or someone else's,
     * is deleted on this device (spec-wave1 B, item 7): it is shown no more (itemUpdated), a reply
     * to it says it was deleted (targetDeleted), and a log that keeps its entries erases it as a
     * deletion by its author does
     * @param[in] idx index of an item of this log
     * @return False, and nothing changes, for an item that is no message or file shown, or a log
     * that deletes nothing
     */
    virtual bool deleteEntry(ChatLogIdx idx)
    {
        std::ignore = idx;
        return false;
    }

    /**
     * @brief KHANDAQ (parity GRP-06): every entry of the conversation goes from this device, but
     * the files under way (cleared)
     * @return False, and nothing changes, when it could not, or in a log that clears nothing
     */
    virtual bool clearHistory()
    {
        return false;
    }
    /**
     * @brief KHANDAQ (parity GRP-06): the system messages of the conversation, shown or not loaded
     */
    virtual int systemMessageCount() const
    {
        return 0;
    }
    /**
     * @brief KHANDAQ (parity GRP-06): the system messages of the conversation go from this device
     * (itemUpdated for each shown); the ones that come later are shown
     */
    virtual void removeSystemMessages() {}

    /**
     * @brief KHANDAQ (GRP-09, 10.12.2026): the marks of an entry as the log shows them: the
     * reactions of a member hidden here are kept and not shown
     * (docs/DESIGN-group-mentions-hidden.md 3.3 rule 4)
     * @param[in] marks the marks the entry keeps
     */
    virtual Air::EntryMarks shownMarks(const Air::EntryMarks& marks) const
    {
        return marks;
    }

    /**
     * @brief KHANDAQ (parity MSG-14): the files of the conversation before place, count at most,
     * the newest first as its transcript stands them (Air::standsBefore); nothing loads for it.
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 3): failed, when given, is set when the store
     * could not be read, and the gallery says so
     */
    virtual QVector<Air::Attachment> attachments(const Air::AttachmentPlace& place, int count,
                                                 bool byTime, bool* failed = nullptr) const
    {
        std::ignore = place;
        std::ignore = count;
        std::ignore = byTime;
        std::ignore = failed;
        return {};
    }

    /** Which of the entries dated in its while entriesDated gives. */
    using EntryFilter = std::function<bool(const ChatLogItem& item)>;
    /**
     * KHANDAQ (29.11.2026, review): where entriesDated found an entry. A log backed by a history
     * gives one it does not hold by its row there: the index of a row costs a count of the
     * history (ChatHistory), so idxOf finds it, for the entry a search settles on alone.
     */
    struct DatedPlace
    {
        explicit DatedPlace(ChatLogIdx idx_, int64_t row_ = -1, bool forOne_ = false)
            : idx{idx_}
            , row{row_}
            , forOne{forOne_}
        {
        }
        /** The entry's index; for a row not held, that of the first entry held, after it. */
        ChatLogIdx idx;
        /** The entry's row in the history when the log does not hold it; -1 when it does. */
        int64_t row;
        /**
         * KHANDAQ (02.12.2026, inbox #115): the log does not hold it, and it is for one member
         * of the group; of one it holds, privateEntry says so.
         */
        bool forOne;
    };
    /** What entriesDated gives an entry to, with where it stands. */
    using EntryTaker = std::function<void(const DatedPlace& place, const ChatLogItem& item)>;

    /**
     * @brief KHANDAQ (29.11.2026, owner item 2): gives take the messages and files shown that are
     * dated from fromMs to toMs (ms since 1970, both included) and that keep takes, in the order
     * of the log, wherever they stand in it: a group relays old messages after new ones. What the
     * quote of a reply names is looked for so, and nothing loads for it: a log backed by a history
     * reads the entries it does not hold from it by their time, and does not take them in
     * (ChatHistory)
     */
    virtual void entriesDated(qint64 fromMs, qint64 toMs, const EntryFilter& keep,
                              const EntryTaker& take) const
    {
        entriesDatedIn(getFirstIdx(), getNextIdx(), fromMs, toMs, keep, take);
    }
    /** KHANDAQ (29.11.2026, review): the index of the entry entriesDated gave at place. */
    virtual ChatLogIdx idxOf(const DatedPlace& place) const
    {
        return place.idx;
    }

    /** KHANDAQ (30.11.2026, inbox #72): the time an entry stands by, in ms; 0 for none. */
    static qint64 timeMsOf(const QDateTime& time)
    {
        return time.isValid() ? time.toMSecsSinceEpoch() : 0;
    }

    /**
     * @brief KHANDAQ (30.11.2026, inbox #72, K-01 rule f): the newest time (timeMsOf) of the
     * entries from first up to end, std::numeric_limits<qint64>::min() for none. The transcript of
     * a group stands its entries by their time (DisplayOrder), and learns so where the entries it
     * has not read yet stand; a log backed by a history reads that there, and loads nothing
     * (ChatHistory)
     */
    virtual qint64 newestTimeIn(ChatLogIdx first, ChatLogIdx end) const
    {
        qint64 newest = std::numeric_limits<qint64>::min();
        for (ChatLogIdx i = first; i < end; ++i) {
            newest = std::max(newest, timeMsOf(at(i).getTimestamp()));
        }
        return newest;
    }

    /**
     * @brief KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 2, rule 2): the words the search of a
     * conversation finds an item by: a text by those its entry shows (Air::entryWords: a reply
     * without its quote, a mention without its markup), a file of any kind by its name
     * @return False for a line of the service, which is never found
     */
    static bool searchedWords(const ChatLogItem& item, QString* words)
    {
        switch (item.getContentType()) {
        case ChatLogItem::ContentType::message:
            *words = Air::entryWords(item.getContentAsMessage().message.content);
            return true;
        case ChatLogItem::ContentType::fileTransfer:
            *words = item.getContentAsFile().file.fileName;
            return true;
        case ChatLogItem::ContentType::systemMessage:
            break;
        }
        return false;
    }

    /**
     * @brief KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): the messages and files from first
     * up to end that the log shows, as the search of the conversation looks through them, in the
     * order of the log; read here, on the thread of the log
     */
    QVector<Air::ChatSearch::Entry> searchEntries(ChatLogIdx first, ChatLogIdx end) const
    {
        QVector<Air::ChatSearch::Entry> entries;
        for (ChatLogIdx i = first; i < end; ++i) {
            Air::ChatSearch::Entry entry;
            const ChatLogItem& item = at(i);
            if (!isShown(i) || !searchedWords(item, &entry.words)) {
                continue;
            }
            entry.timeMs = timeMsOf(item.getTimestamp());
            entry.order = static_cast<qint64>(i.get());
            entry.held = true;
            entries.append(entry);
        }
        return entries;
    }

    /** KHANDAQ (inbox #114): where the search of a whole conversation reads its entries. */
    struct SearchSource
    {
        /**
         * The first entry the log holds: it gives those from it on (searchEntries); the ones
         * before it, from getFirstIdx() on, are read by unheld.
         */
        ChatLogIdx held;
        /**
         * Reads the messages and files before held that the conversation shows, by their rows in a
         * history (Air::ChatSearch::Entry, not held), in the order of the log, on any thread: what
         * it reads is copied, nothing of the log is. It gives up, with what it has, when cancelled
         * says so. Null when the log holds every entry.
         */
        std::function<QVector<Air::ChatSearch::Entry>(const std::function<bool()>& cancelled)>
            unheld;
    };

    /**
     * @brief KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): where the search of the whole
     * conversation reads its entries: a log that holds them all gives them here; one backed by a
     * history (ChatHistory) reads the rest there, off the thread of the log, and loads nothing
     */
    virtual SearchSource searchSource() const
    {
        return SearchSource{getFirstIdx(), {}};
    }

protected:
    /** entriesDated among the entries from first up to end, as at() gives them. */
    void entriesDatedIn(ChatLogIdx first, ChatLogIdx end, qint64 fromMs, qint64 toMs,
                        const EntryFilter& keep, const EntryTaker& take) const
    {
        for (ChatLogIdx i = first; i < end; ++i) {
            const ChatLogItem& item = at(i);
            // KHANDAQ (GRP-24): a file of a member by when it says it was sent (datedTime).
            const QDateTime time = datedTime(item);
            if (item.getContentType() == ChatLogItem::ContentType::systemMessage
                || !time.isValid() || time.toMSecsSinceEpoch() < fromMs
                || time.toMSecsSinceEpoch() > toMs || !isShown(i) || !keep(item)) {
                continue;
            }
            take(DatedPlace(i), item);
        }
    }

signals:
    /**
     * KHANDAQ (parity GRP-06): every entry of the conversation went (ChatHistory::clearHistory),
     * but the files under way: what shows it begins again.
     */
    void cleared();
    void itemUpdated(ChatLogIdx idx);
    /**
     * KHANDAQ (GRP-09, 10.12.2026): which entries and reactions the log shows changed at once (a
     * member hidden or shown again): isShown, isCancelled and shownMarks say it now.
     */
    void shownChanged();
    /** KHANDAQ (28.11.2026, inbox #10): deletedTargets took a message deleted now. */
    void targetDeleted();
};
