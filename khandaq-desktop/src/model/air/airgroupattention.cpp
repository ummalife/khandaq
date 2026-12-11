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

#include "airgroupattention.h"

#include "airhistorysync.h"

namespace Air {
namespace GroupAttention {

Attention attentionOf(const Arrival& arrival)
{
    Attention attention;
    // Section 3.3 rules 2 and 3: what a hidden member sends is kept read and tells nobody.
    if (arrival.hidden) {
        return attention;
    }
    switch (arrival.kind) {
    case Kind::Text:
        attention.counts = true;
        attention.notifies =
            groupEntryNotifies(arrival.relayed, arrival.mentionsUs, !arrival.mentionsOnly);
        break;
    case Kind::File:
        // A file mentions nobody (rule 2.3); a relayed one counts nothing at all.
        attention.counts = !arrival.relayed;
        attention.notifies = attention.counts && !arrival.mentionsOnly;
        break;
    case Kind::Private:
    case Kind::ReactionToOurs:
        // Rule 2.4: meant for us, as a mention is.
        attention.counts = true;
        attention.notifies = true;
        break;
    }
    return attention;
}

} // namespace GroupAttention
} // namespace Air
