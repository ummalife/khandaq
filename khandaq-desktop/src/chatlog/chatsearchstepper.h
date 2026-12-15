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

#include "src/model/air/airchatsearch.h"
#include "src/model/ichatlog.h"
#include "src/widget/searchtypes.h"

#include <QDate>
#include <QFutureWatcher>
#include <QHash>
#include <QObject>
#include <QString>
#include <QThreadPool>
#include <QTimer>
#include <QVector>

#include <atomic>
#include <functional>
#include <memory>

/**
 * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): the steps of the search of a conversation
 * through every message it finds, whether the log holds it or a history does, as iOS's
 * ChatSearchStepper takes them. The conversation is looked through off the main thread once the
 * typing rests (typingRestMs), a newer query cancelling an older one under way: the words of each
 * message are read once (IChatLog::searchSource) and folded once for every query of the search.
 * The first message found is brought up (the newest, unless the desktop's period says otherwise);
 * up goes to an older one and down to a newer one, a message a step, standing still at either end;
 * the counter counts every one found. The desktop's own options (the case, whole words, a regular
 * expression) are not here: with one on, ChatWidget finds by its own rule (section 5).
 */
class ChatSearchStepper : public QObject
{
    Q_OBJECT
public:
    /** How long the typing of a query rests before it is looked for, in ms, as on iOS. */
    static constexpr int typingRestMs = 250;

    /** byTime: the transcript stands its entries by their time, as a group's (DisplayOrder). */
    ChatSearchStepper(const IChatLog& log, bool byTime, QObject* parent = nullptr);
    /** A look under way is cancelled and waited for: it may be reading a history. */
    ~ChatSearchStepper() override;

    /**
     * A query was typed: nothing is said or highlighted until it is looked for, typingRestMs after
     * the last change of it; then the first message found is brought up: the newest; with the
     * desktop's period, the oldest (from the first), the oldest on or after date, or the newest
     * before it.
     */
    void start(const QString& typed, PeriodSearch period = PeriodSearch::None,
               const QDate& date = QDate());
    /** The search closed: nothing is looked for, said or highlighted, nothing is kept. */
    void stop();
    /** Whether a search of this kind is open (start, until stop). */
    bool isOn() const;
    /** What was typed (start). */
    QString typed() const;
    /** Looks for the query at once, without the rest of the typing (Enter pressed before it). */
    void lookNow();
    /** Up: to the next older message found; it stands still at the oldest. */
    void stepOlder();
    /** Down: to the next newer message found; it stands still at the newest. */
    void stepNewer();
    /** Where the steps stand, what the search says (stepsChanged). */
    Air::ChatSearch::Steps steps() const;
    /**
     * The query whose places the transcript highlights in every message it finds (section 3):
     * the one looked for, once it was; empty before, and while nothing is looked for.
     */
    QString shownQuery() const;
    /** The message the steps stand at; false for none. */
    bool standsAt(ChatLogIdx* idx) const;

public slots:
    /** An entry of the log came, changed or went (IChatLog::itemUpdated). */
    void entryChanged(ChatLogIdx idx);
    /** What the log shows changed at once: a member hidden, a clear, a deletion. */
    void entriesChanged();

signals:
    void stepsChanged();
    /** The steps stand at the message found at idx now: it is brought up (ChatWidget). */
    void bringUp(ChatLogIdx idx);
    void shownQueryChanged();

private:
    /** What a look gives back to the main thread. */
    struct Look
    {
        int ticket = 0;
        /** The log as it was read for it (generation). */
        int generation = 0;
        /** False when it was cancelled on the way. */
        bool done = false;
        std::shared_ptr<const Air::ChatSearch::Corpus> corpus;
        /** The entries read from the history, folded, when it read them. */
        std::shared_ptr<const QVector<Air::ChatSearch::Entry>> unheld;
        /** The places in corpus of the messages found, the newest first. */
        QVector<int> found;
    };

    void look();
    void looked();
    /** Looks again once the log has rested: messages came or went while the search is open. */
    void lookAgainLater();
    void cancelLook();
    void setShownQuery(const QString& query);
    /** Stands at the message found at place (among found) and brings it up. */
    void stepTo(int place);
    /** Where the first step of a query goes (start): the place among found; -1 for none. */
    int firstPlace() const;
    /** The place among found of the message the steps stood at, or of the next older one. */
    int placeOfKept() const;
    ChatLogIdx idxOf(const Air::ChatSearch::Entry& entry) const;

    const IChatLog& log;
    const bool byTime;
    bool on = false;
    QString typedNow;
    PeriodSearch period = PeriodSearch::None;
    QDate date;

    QTimer rest;
    QThreadPool pool;
    QFutureWatcher<Look> watcher;
    int ticket = 0;
    std::shared_ptr<std::atomic_bool> cancelled;
    bool lookUnderWay = false;

    /**
     * The conversation as the first look of the search read it: the entries before heldFrom from
     * the history (unheld, read once), those from it on from the log, again when it changed.
     */
    bool sourced = false;
    ChatLogIdx heldFrom{0};
    std::function<QVector<Air::ChatSearch::Entry>(const std::function<bool()>&)> readUnheld;
    std::shared_ptr<const QVector<Air::ChatSearch::Entry>> unheld;
    std::shared_ptr<const Air::ChatSearch::Corpus> corpus;
    /** Counts the changes of the log; corpusGeneration is the one corpus was read at. */
    int generation = 0;
    int corpusGeneration = -1;
    /** The end of the log as the held entries were read, and the words each was found by. */
    ChatLogIdx readEnd{0};
    QHash<qint64, QString> heldWords;

    /** The messages found for typedNow, the newest first (places in corpus), once looked for. */
    bool haveFound = false;
    QVector<int> found;
    /** The place among found the steps stand at; -1 for none. */
    int current = -1;
    /** The entry the steps stand at, kept across looks, and its index in the log. */
    Air::ChatSearch::Entry standing;
    ChatLogIdx standingIdx{0};
    /** The first message found is still to be brought up (a new query). */
    bool bringUpFirst = false;
    QString shown;
};
