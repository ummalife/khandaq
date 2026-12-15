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

#include <QPair>
#include <QString>
#include <QVector>

#include <functional>

/**
 * KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 2): what a query of the search of a conversation finds, the same on
 * every client: the query without Unicode's white space at its ends, and its places in the words of a message once
 * both are folded by Unicode's simple case folding (Air::ChatSearchFolding, generated); tools/chat-search holds the
 * vectors. The desktop's options (the case, whole words, a regular expression) are its own and not here.
 */
namespace Air {
namespace ChatSearch {

/** Section 2, rule 1: a code point of Unicode's White_Space. */
bool isWhiteSpace(char32_t point);

/** Section 2, rule 1: what was typed without the white space at its ends; empty when nothing is left of it. */
QString queryOf(const QString& typed);

/**
 * Sections 2 and 5: the places of the query in the words, each its start and its length in UTF-16 code units of the
 * words, found from the start, each after the end of the one before; empty for none, and for a query that looks for
 * nothing (queryOf empty).
 */
QVector<QPair<int, int>> places(const QString& typed, const QString& words);

/** Section 4: a message or a file of a conversation as its search looks through it. */
struct Entry
{
    /** The time it stands by, in ms since 1970 (IChatLog::timeMsOf): a group's transcript stands its entries by it. */
    qint64 timeMs = 0;
    /** Its index in the log when the log holds it (held); else its row in the history. */
    qint64 order = 0;
    /** Whether the log holds it: every entry it does not hold stands before every one it holds. */
    bool held = true;
    /** The words it is found by: a text's as its entry shows them, a file's name; folded in a corpus. */
    QString words;
};

/**
 * Section 4: every message and file of a conversation a search looks through, the oldest first as its transcript stands
 * them, the words of each folded once (Air::ChatSearchFolding) for every query of the search.
 */
using Corpus = QVector<Entry>;

/** The words of each entry folded (Air::ChatSearchFolding); false, the rest left as it is, when cancelled says so. */
bool fold(QVector<Entry>& entries, const std::function<bool()>& cancelled);

/**
 * Whether one stands before other in a transcript: an entry the log does not hold before one it holds, else by index (a
 * row of the history by its row); in a group (byTime), first by their time (DisplayOrder).
 */
bool standsBefore(const Entry& one, const Entry& other, bool byTime);

/**
 * The corpus of entries folded already: unheld, the ones the log does not hold, by their rows, then held, by index;
 * in a group (byTime) by their time first, as the transcript stands them (standsBefore).
 */
Corpus corpusOf(const QVector<Entry>& unheld, const QVector<Entry>& held, bool byTime);

/**
 * Sections 2 and 4: the places in corpus, the newest first, of the messages the query typed finds, each as places()
 * finds it; none for a query that looks for nothing. False, found left empty, when cancelled says so on the way.
 */
bool find(const Corpus& corpus, const QString& typed, const std::function<bool()>& cancelled, QVector<int>* found);

/**
 * Section 4: where the steps through the messages a query finds stand, and what the search says of them: "%1 of %2"
 * (current + 1 of count) once it stands at one, Nothing found for none, nothing while there is no query or while it is
 * looked for.
 */
struct Steps
{
    /** A query that looks for something was typed (queryOf not empty). */
    bool hasQuery = false;
    /** The conversation is looked through for it: nothing is said yet. */
    bool looking = false;
    /** The messages it finds, the history not held among them. */
    int count = 0;
    /** The place among them of the one the steps stand at, counted from the newest (0); -1 for none. */
    int current = -1;

    bool saysNothingFound() const
    {
        return hasQuery && !looking && count == 0;
    }
    /** Up goes to an older one (from none, to the newest); it stands still at the oldest. */
    bool canGoOlder() const
    {
        return current + 1 < count;
    }
    /** Down goes to a newer one; it stands still at the newest. */
    bool canGoNewer() const
    {
        return current > 0;
    }
    bool operator==(const Steps& other) const
    {
        return hasQuery == other.hasQuery && looking == other.looking && count == other.count
               && current == other.current;
    }
    bool operator!=(const Steps& other) const
    {
        return !(*this == other);
    }
};

} // namespace ChatSearch
} // namespace Air
