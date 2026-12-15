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


#include "airchatsearch.h"

#include "airchatsearchfolding.h"

#include <algorithm>
#include <iterator>

namespace Air {
namespace ChatSearch {
namespace {
constexpr char32_t whiteSpace[] = {0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680,
                                   0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008,
                                   0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000};
} // namespace

bool isWhiteSpace(char32_t point)
{
    return std::binary_search(std::begin(whiteSpace), std::end(whiteSpace), point);
}

QString queryOf(const QString& typed)
{
    // Every code point of White_Space is in the Basic Multilingual Plane: one UTF-16 code unit each.
    int start = 0;
    int end = typed.size();
    while (start < end && isWhiteSpace(typed.at(start).unicode())) {
        ++start;
    }
    while (end > start && isWhiteSpace(typed.at(end - 1).unicode())) {
        --end;
    }
    return typed.mid(start, end - start);
}

QVector<QPair<int, int>> places(const QString& typed, const QString& words)
{
    QVector<QPair<int, int>> found;
    const QString query = queryOf(typed);
    if (query.isEmpty()) {
        return found;
    }
    // Folding keeps every length in UTF-16 (case_folding.json): a place in the folded words is the same in the words.
    const QString needle = ChatSearchFolding::fold(query);
    const QString haystack = ChatSearchFolding::fold(words);
    int at = 0;
    while (at <= haystack.size() - needle.size()) {
        const int index = haystack.indexOf(needle, at, Qt::CaseSensitive);
        if (index < 0) {
            break;
        }
        found.append(qMakePair(index, needle.size()));
        at = index + needle.size();
    }
    return found;
}

namespace {
/** How many entries go by between two looks at whether the work is cancelled, as on iOS. */
constexpr int cancelEvery = 256;
} // namespace

bool fold(QVector<Entry>& entries, const std::function<bool()>& cancelled)
{
    for (int at = 0; at < entries.size(); ++at) {
        if (at % cancelEvery == 0 && cancelled && cancelled()) {
            return false;
        }
        entries[at].words = ChatSearchFolding::fold(entries.at(at).words);
    }
    return true;
}

bool standsBefore(const Entry& one, const Entry& other, bool byTime)
{
    if (byTime && one.timeMs != other.timeMs) {
        return one.timeMs < other.timeMs;
    }
    if (one.held != other.held) {
        return other.held;
    }
    return one.order < other.order;
}

Corpus corpusOf(const QVector<Entry>& unheld, const QVector<Entry>& held, bool byTime)
{
    // Each part is in the order of the log already, and the unheld ones all stand before the held ones in it.
    Corpus corpus;
    corpus.reserve(unheld.size() + held.size());
    corpus += unheld;
    corpus += held;
    if (byTime) {
        // A group relays old rows after new ones: by their time, the order of the log kept among those of one time.
        std::stable_sort(corpus.begin(), corpus.end(),
                         [](const Entry& one, const Entry& other) { return one.timeMs < other.timeMs; });
    }
    return corpus;
}

bool find(const Corpus& corpus, const QString& typed, const std::function<bool()>& cancelled, QVector<int>* found)
{
    found->clear();
    const QString query = queryOf(typed);
    if (query.isEmpty()) {
        return true;
    }
    // As places() finds them: the folded query, code unit for code unit, in the folded words.
    const QString needle = ChatSearchFolding::fold(query);
    int looked = 0;
    for (int at = corpus.size() - 1; at >= 0; --at, ++looked) {
        if (looked % cancelEvery == 0 && cancelled && cancelled()) {
            found->clear();
            return false;
        }
        if (corpus.at(at).words.indexOf(needle, 0, Qt::CaseSensitive) >= 0) {
            found->append(at);
        }
    }
    return true;
}

} // namespace ChatSearch
} // namespace Air
