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


#include "chatsearchstepper.h"

#include <QDateTime>
#include <QtConcurrent/QtConcurrentRun>

#include <utility>

constexpr int ChatSearchStepper::typingRestMs;

ChatSearchStepper::ChatSearchStepper(const IChatLog& log_, bool byTime_, QObject* parent)
    : QObject(parent)
    , log{log_}
    , byTime{byTime_}
{
    rest.setSingleShot(true);
    rest.setInterval(typingRestMs);
    connect(&rest, &QTimer::timeout, this, &ChatSearchStepper::look);
    // One look at a time: a newer one waits for an older one, which gives up as it is cancelled.
    pool.setMaxThreadCount(1);
    connect(&watcher, &QFutureWatcherBase::finished, this, &ChatSearchStepper::looked);
}

ChatSearchStepper::~ChatSearchStepper()
{
    cancelLook();
    pool.clear();
    pool.waitForDone();
}

void ChatSearchStepper::start(const QString& typed_, PeriodSearch period_, const QDate& date_)
{
    on = true;
    typedNow = typed_;
    period = period_;
    date = date_;
    rest.stop();
    cancelLook();
    haveFound = false;
    found.clear();
    current = -1;
    bringUpFirst = false;
    setShownQuery(QString());
    if (!Air::ChatSearch::queryOf(typedNow).isEmpty()) {
        bringUpFirst = true;
        rest.start();
    }
    emit stepsChanged();
}

void ChatSearchStepper::stop()
{
    on = false;
    typedNow.clear();
    rest.stop();
    cancelLook();
    haveFound = false;
    found.clear();
    current = -1;
    bringUpFirst = false;
    // The next search reads the conversation again.
    sourced = false;
    readUnheld = {};
    unheld.reset();
    corpus.reset();
    heldWords.clear();
    setShownQuery(QString());
    emit stepsChanged();
}

bool ChatSearchStepper::isOn() const
{
    return on;
}

QString ChatSearchStepper::typed() const
{
    return typedNow;
}

void ChatSearchStepper::lookNow()
{
    if (!on || Air::ChatSearch::queryOf(typedNow).isEmpty()) {
        return;
    }
    if (rest.isActive()) {
        rest.stop();
        look();
    } else if (!lookUnderWay && !haveFound) {
        look();
    }
}

void ChatSearchStepper::stepOlder()
{
    if (!on) {
        return;
    }
    if (!haveFound) {
        lookNow();
    } else if (current + 1 < found.size()) {
        // From none (messages found as they came, after none was), to the newest.
        stepTo(current + 1);
    }
    // Said again even when it stands still: the bar asked.
    emit stepsChanged();
}

void ChatSearchStepper::stepNewer()
{
    if (!on) {
        return;
    }
    if (!haveFound) {
        lookNow();
    } else if (current > 0) {
        stepTo(current - 1);
    }
    emit stepsChanged();
}

Air::ChatSearch::Steps ChatSearchStepper::steps() const
{
    Air::ChatSearch::Steps steps;
    steps.hasQuery = on && !Air::ChatSearch::queryOf(typedNow).isEmpty();
    steps.looking = steps.hasQuery && !haveFound;
    if (steps.hasQuery && haveFound) {
        steps.count = found.size();
        steps.current = current;
    }
    return steps;
}

QString ChatSearchStepper::shownQuery() const
{
    return shown;
}

bool ChatSearchStepper::standsAt(ChatLogIdx* idx) const
{
    if (!on || !haveFound || current < 0) {
        return false;
    }
    *idx = standingIdx;
    return true;
}

void ChatSearchStepper::entryChanged(ChatLogIdx idx)
{
    if (!sourced) {
        return;
    }
    if (idx < heldFrom) {
        // An entry the search read from the history, loaded since: its change is not followed
        // here (an edit or a deletion of an old message, seldom while a search is open); the
        // next search reads it again. The history loading pages tells of each entry so.
        return;
    }
    if (idx < readEnd) {
        // A file under way tells of each move: the same name finds the same.
        QString words;
        const bool searched = log.isShown(idx) && IChatLog::searchedWords(log.at(idx), &words);
        const auto was = heldWords.constFind(static_cast<qint64>(idx.get()));
        if (searched == (was != heldWords.cend()) && (!searched || words == *was)) {
            return;
        }
    }
    ++generation;
    lookAgainLater();
}

void ChatSearchStepper::entriesChanged()
{
    if (!sourced) {
        return;
    }
    // A member hidden or shown again, a clear, a deletion: the conversation is read anew.
    sourced = false;
    readUnheld = {};
    unheld.reset();
    ++generation;
    lookAgainLater();
}

void ChatSearchStepper::look()
{
    if (!on || Air::ChatSearch::queryOf(typedNow).isEmpty()) {
        return;
    }
    cancelLook();
    const auto flag = std::make_shared<std::atomic_bool>(false);
    cancelled = flag;
    const int mine = ++ticket;
    const int lookGeneration = generation;
    const QString query = typedNow;
    const bool inTime = byTime;

    // The corpus read already, while the log has not changed since; else the entries the log
    // holds, read here, and those of the history, read there unless they were.
    std::shared_ptr<const Air::ChatSearch::Corpus> ready =
        corpus && corpusGeneration == generation ? corpus : nullptr;
    QVector<Air::ChatSearch::Entry> held;
    std::shared_ptr<const QVector<Air::ChatSearch::Entry>> before;
    std::function<QVector<Air::ChatSearch::Entry>(const std::function<bool()>&)> reader;
    if (!ready) {
        if (!sourced) {
            const IChatLog::SearchSource source = log.searchSource();
            heldFrom = source.held;
            readUnheld = source.unheld;
            unheld.reset();
            sourced = true;
        }
        readEnd = log.getNextIdx();
        held = log.searchEntries(heldFrom, readEnd);
        heldWords.clear();
        for (const Air::ChatSearch::Entry& entry : held) {
            heldWords.insert(entry.order, entry.words);
        }
        before = unheld;
        if (!before) {
            reader = readUnheld;
        }
    }

    lookUnderWay = true;
    watcher.setFuture(QtConcurrent::run(
        &pool, [flag, mine, lookGeneration, query, inTime, ready, held, before, reader]() mutable {
            Look look;
            look.ticket = mine;
            look.generation = lookGeneration;
            const std::function<bool()> isCancelled = [flag] { return flag->load(); };
            std::shared_ptr<const Air::ChatSearch::Corpus> searched = ready;
            if (!searched) {
                if (!before) {
                    QVector<Air::ChatSearch::Entry> read =
                        reader ? reader(isCancelled) : QVector<Air::ChatSearch::Entry>();
                    if (isCancelled() || !Air::ChatSearch::fold(read, isCancelled)) {
                        return look;
                    }
                    before = std::make_shared<const QVector<Air::ChatSearch::Entry>>(
                        std::move(read));
                    look.unheld = before;
                }
                if (!Air::ChatSearch::fold(held, isCancelled)) {
                    return look;
                }
                searched = std::make_shared<const Air::ChatSearch::Corpus>(
                    Air::ChatSearch::corpusOf(*before, held, inTime));
            }
            look.corpus = searched;
            look.done = Air::ChatSearch::find(*searched, query, isCancelled, &look.found);
            return look;
        }));
}

void ChatSearchStepper::looked()
{
    // The end of an older look told late: the newer one is not done yet, and result() would wait.
    if (!watcher.isFinished()) {
        return;
    }
    const Look look = watcher.result();
    if (look.ticket != ticket) {
        // A newer look was asked for: it follows.
        return;
    }
    lookUnderWay = false;
    if (!look.done || !on) {
        return;
    }
    if (look.unheld) {
        unheld = look.unheld;
    }
    corpus = look.corpus;
    corpusGeneration = look.generation;
    found = look.found;
    const bool kept = haveFound && current >= 0;
    haveFound = true;
    // The places stand out first, so that the message brought up shows them as it comes.
    setShownQuery(typedNow);
    if (bringUpFirst) {
        bringUpFirst = false;
        current = -1;
        const int first = firstPlace();
        if (first >= 0) {
            stepTo(first);
        }
    } else {
        // Looked again as the log changed: the steps stay at the message they stood at, or at the
        // next older one found, and nothing moves.
        current = kept ? placeOfKept() : -1;
        if (current >= 0) {
            standing = corpus->at(found.at(current));
            standingIdx = idxOf(standing);
        }
    }
    emit stepsChanged();
    if (corpusGeneration != generation) {
        lookAgainLater();
    }
}

void ChatSearchStepper::lookAgainLater()
{
    // A look under way looks again as it ends (looked); messages that keep coming do not put off
    // the next look past one rest.
    if (!on || Air::ChatSearch::queryOf(typedNow).isEmpty() || lookUnderWay || rest.isActive()) {
        return;
    }
    rest.start();
}

void ChatSearchStepper::cancelLook()
{
    if (cancelled) {
        cancelled->store(true);
        cancelled.reset();
    }
    // Whatever an older look gives now is not taken (looked).
    ++ticket;
    lookUnderWay = false;
}

void ChatSearchStepper::setShownQuery(const QString& query)
{
    if (shown == query) {
        return;
    }
    shown = query;
    emit shownQueryChanged();
}

void ChatSearchStepper::stepTo(int place)
{
    current = place;
    standing = corpus->at(found.at(place));
    standingIdx = idxOf(standing);
    emit bringUp(standingIdx);
}

int ChatSearchStepper::firstPlace() const
{
    if (found.isEmpty()) {
        return -1;
    }
    const auto dayOf = [this](int place) {
        return QDateTime::fromMSecsSinceEpoch(corpus->at(found.at(place)).timeMs).date();
    };
    switch (period) {
    case PeriodSearch::WithTheFirst:
        return found.size() - 1;
    case PeriodSearch::AfterDate: {
        // The oldest found on the date or after it; the newest when none is.
        int first = 0;
        for (int place = 0; place < found.size(); ++place) {
            if (dayOf(place) >= date) {
                first = place;
            }
        }
        return first;
    }
    case PeriodSearch::BeforeDate:
        // The newest found before the date; the oldest when none is.
        for (int place = 0; place < found.size(); ++place) {
            if (dayOf(place) < date) {
                return place;
            }
        }
        return found.size() - 1;
    case PeriodSearch::None:
    case PeriodSearch::WithTheEnd:
        break;
    }
    return 0;
}

int ChatSearchStepper::placeOfKept() const
{
    for (int place = 0; place < found.size(); ++place) {
        const Air::ChatSearch::Entry& entry = corpus->at(found.at(place));
        // By its index once the log holds it, as a search read anew finds it (entriesChanged).
        if ((entry.held == standing.held && entry.order == standing.order)
            || (entry.held && entry.order == static_cast<qint64>(standingIdx.get()))) {
            return place;
        }
    }
    for (int place = 0; place < found.size(); ++place) {
        const Air::ChatSearch::Entry& entry = corpus->at(found.at(place));
        // The newest first: the first that does not stand after it is it, or the next older one.
        if (!Air::ChatSearch::standsBefore(standing, entry, byTime)) {
            return place;
        }
    }
    return found.isEmpty() ? -1 : found.size() - 1;
}

ChatLogIdx ChatSearchStepper::idxOf(const Air::ChatSearch::Entry& entry) const
{
    if (entry.held) {
        return ChatLogIdx(static_cast<size_t>(entry.order));
    }
    // A row of the history: its index costs a count there (ChatHistory::idxOf).
    return log.idxOf(IChatLog::DatedPlace(heldFrom, entry.order));
}
