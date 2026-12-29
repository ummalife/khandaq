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

#include "airmodel.h"

#include "src/core/toxid.h"
#include "src/model/air/airlocation.h"
#include "src/model/links/links.h"
#include "src/model/names/namerules.h"

#include <QCollator>
#include <QDateTime>
#include <QHash>
#include <QTextBoundaryFinder>

#include <algorithm>
#include <limits>

namespace Air {

namespace {
constexpr qint64 oneDaySeconds = 86400;

const QChar zeroWidthNonJoiner{0x200C};

/** The "tox:"-style prefixes a pasted ID may carry; only one comes off. */
const QStringList& addressPrefixes()
{
    static const QStringList prefixes{QStringLiteral("TOX://"),  QStringLiteral("KHANDAQ://"),
                                      QStringLiteral("TOX:"),    QStringLiteral("KHANDAQ:"),
                                      QStringLiteral("TOX-ID:"), QStringLiteral("TOXID:")};
    return prefixes;
}

bool isInvisibleOrSpace(uint codePoint)
{
    if ((codePoint >= 0x200B && codePoint <= 0x200D) || codePoint == 0xFEFF || codePoint == 0x2060
        || codePoint == 0x00AD || codePoint == 0x2028 || codePoint == 0x2029 || codePoint == 0x00A0
        || codePoint == 0x202F || codePoint == 0x3000) {
        return true;
    }
    // ISO controls, then every Unicode space: what Java's isWhitespace, isISOControl and
    // isSpaceChar cover together on Android.
    if (codePoint <= 0x1F || (codePoint >= 0x7F && codePoint <= 0x9F)) {
        return true;
    }
    return QChar::isSpace(codePoint);
}

bool isMark(uint codePoint)
{
    const QChar::Category category = QChar::category(codePoint);
    return category == QChar::Mark_NonSpacing || category == QChar::Mark_SpacingCombining
           || category == QChar::Mark_Enclosing;
}

QVector<uint> codePoints(const QString& text)
{
    return text.toUcs4();
}

QString fromCodePoint(uint codePoint)
{
    return QString::fromUcs4(&codePoint, 1);
}

/** The words of a title: runs of characters between Unicode spaces. */
QStringList splitWords(const QString& text)
{
    QStringList words;
    QString current;
    for (uint codePoint : codePoints(text)) {
        if (QChar::isSpace(codePoint)) {
            if (!current.isEmpty()) {
                words.append(current);
                current.clear();
            }
            continue;
        }
        current.append(fromCodePoint(codePoint));
    }
    if (!current.isEmpty()) {
        words.append(current);
    }
    return words;
}

QString emptyIfNull(const QString& text)
{
    return text.isNull() ? QString{""} : text;
}
} // namespace

int compareTitles(const QString& first, const QString& second)
{
    static thread_local QCollator collator = [] {
        QCollator c;
        c.setCaseSensitivity(Qt::CaseInsensitive);
        return c;
    }();
    return collator.compare(first, second);
}

// ---- filters and network ----------------------------------------------------------------------

QVector<Filter> pillFilters()
{
    return {Filter::Requests, Filter::Transit, Filter::Favorites};
}

QString filterName(Filter filter)
{
    switch (filter) {
    case Filter::Requests:
        return QStringLiteral("requests");
    case Filter::Transit:
        return QStringLiteral("transit");
    case Filter::Favorites:
        return QStringLiteral("favorites");
    case Filter::All:
        break;
    }
    return QStringLiteral("all");
}

Filter filterFromName(const QString& name)
{
    for (Filter filter : {Filter::Requests, Filter::Transit, Filter::Favorites}) {
        if (filterName(filter) == name) {
            return filter;
        }
    }
    return Filter::All;
}

NetworkState networkState(int toxConnection, bool networkReachable, bool restricted)
{
    if (toxConnection == toxConnectionUdp) {
        return NetworkState::Direct;
    }
    if (toxConnection == toxConnectionTcp) {
        return NetworkState::Relay;
    }
    if (!networkReachable) {
        return NetworkState::Offline;
    }
    return restricted ? NetworkState::Restricted : NetworkState::Connecting;
}

bool nodeOnline(NetworkState state)
{
    return state == NetworkState::Direct || state == NetworkState::Relay;
}

// ---- reach --------------------------------------------------------------------------------------

namespace {
Reach makeReach(Reach::Kind kind, qint64 secondsAgo, int online)
{
    Reach reach;
    reach.kind = kind;
    reach.secondsAgo = secondsAgo;
    reach.online = online;
    return reach;
}
} // namespace

Reach Reach::direct()
{
    return makeReach(Kind::Direct, 0, 0);
}

Reach Reach::relay()
{
    return makeReach(Kind::Relay, 0, 0);
}

Reach Reach::pending()
{
    return makeReach(Kind::Pending, 0, 0);
}

Reach Reach::connecting()
{
    return makeReach(Kind::Connecting, 0, 0);
}

Reach Reach::local()
{
    return makeReach(Kind::Local, 0, 0);
}

Reach Reach::away(qint64 secondsAgo)
{
    return makeReach(Kind::Away, std::max<qint64>(0, secondsAgo), 0);
}

Reach Reach::awayLongAgo()
{
    return makeReach(Kind::Away, std::numeric_limits<qint64>::max(), 0);
}

Reach Reach::group(int online)
{
    return makeReach(Kind::Group, 0, std::max(0, online));
}

Reach Reach::unknown()
{
    return makeReach(Kind::Unknown, 0, 0);
}

Reach Reach::friendReach(int toxConnection, qint64 lastSeenSeconds, qint64 nowSeconds,
                         bool selfLinkSettling, qint64 askedSeconds)
{
    if (toxConnection == toxConnectionUdp) {
        return direct();
    }
    if (toxConnection == toxConnectionTcp) {
        return relay();
    }
    // KHANDAQ (QA 2026-11-14, F2): toxcore has no last-online time for anyone who has not connected
    // since being added, also when they asked us and we accepted, and that read as our request
    // waiting for a reply. No request of ours waits for them: they were online when their request
    // came, which stands for the time they were last seen until toxcore has one.
    if (lastSeenSeconds <= 0) {
        if (askedSeconds <= 0) {
            return pending();
        }
        lastSeenSeconds = askedSeconds;
    }
    const qint64 secondsAgo = std::max<qint64>(0, nowSeconds - lastSeenSeconds);
    if (selfLinkSettling && secondsAgo < oneDaySeconds) {
        return connecting();
    }
    return away(secondsAgo);
}

bool Reach::isLive() const
{
    switch (kind) {
    case Kind::Direct:
    case Kind::Relay:
        return true;
    case Kind::Group:
        return online > 0;
    case Kind::Away:
    case Kind::Pending:
    case Kind::Connecting:
    case Kind::Local:
    case Kind::Unknown:
        break;
    }
    return false;
}

Reach Reach::whileOwnNode(bool nodeOnline) const
{
    if (nodeOnline || kind == Kind::Pending || kind == Kind::Local) {
        return *this;
    }
    return unknown();
}

int Reach::messagesInTransit(int undelivered) const
{
    return isLive() ? 0 : undelivered;
}

Delivery outgoingTextDelivery(bool isDelivered, bool handedOver, bool personOnline)
{
    if (isDelivered) {
        return Delivery::Delivered;
    }
    return personOnline && handedOver ? Delivery::Sent : Delivery::Transit;
}

Delivery seenDelivery(Delivery delivery, bool seen)
{
    return seen && (delivery == Delivery::Sent || delivery == Delivery::Delivered) ? Delivery::Seen
                                                                                   : delivery;
}

QString draftWords(const QString& draft)
{
    // Lines and runs of spaces become one space, as in a message's preview (QString::simplified).
    // KHANDAQ (parity 28.11.2026, Android #276): read only as far as the row goes, as the field
    // asks at each key: a long text was simplified whole at each one.
    QString words;
    words.reserve(std::min(draft.size(), draftWordsLimit));
    bool space = false;
    int at = 0;
    for (; at < draft.size() && words.size() < draftWordsLimit; ++at) {
        const QChar character = draft.at(at);
        if (character.isSpace()) {
            space = !words.isEmpty();
            continue;
        }
        if (space) {
            words.append(QLatin1Char(' '));
            space = false;
            if (words.size() == draftWordsLimit) {
                break;
            }
        }
        words.append(character);
    }
    // Words go on past the limit: a character in two code units is not cut between them.
    if (words.size() == draftWordsLimit && words.at(draftWordsLimit - 1).isHighSurrogate()) {
        const auto more = std::find_if(draft.cbegin() + at, draft.cend(),
                                       [](QChar character) { return !character.isSpace(); });
        if (more != draft.cend()) {
            words.chop(1);
        }
    }
    return words;
}

bool Reach::operator==(const Reach& other) const
{
    return kind == other.kind && secondsAgo == other.secondsAgo && online == other.online;
}

bool Reach::operator!=(const Reach& other) const
{
    return !(*this == other);
}

// ---- entries, requests, hits, items -------------------------------------------------------------

bool sectionHasHeading(SectionKind kind)
{
    return kind != SectionKind::Requests && kind != SectionKind::Pinned;
}

QString sectionName(SectionKind kind)
{
    switch (kind) {
    case SectionKind::Requests:
        return QStringLiteral("requests");
    case SectionKind::Pinned:
        return QStringLiteral("pinned");
    case SectionKind::Chats:
        return QStringLiteral("chats");
    case SectionKind::Live:
        return QStringLiteral("live");
    case SectionKind::Away:
        return QStringLiteral("away");
    case SectionKind::Saved:
        return QStringLiteral("saved");
    case SectionKind::Messages:
        return QStringLiteral("messages");
    }
    return QString{};
}

SectionKind Entry::section() const
{
    if (pinned) {
        return SectionKind::Pinned;
    }
    if (kind == EntryKind::Saved) {
        return SectionKind::Saved;
    }
    return reach.isLive() ? SectionKind::Live : SectionKind::Away;
}

SectionKind sectionOf(const Entry& entry, bool presenceKnown)
{
    const SectionKind kind = entry.section();
    if (!presenceKnown && (kind == SectionKind::Live || kind == SectionKind::Away)) {
        return SectionKind::Chats;
    }
    return kind;
}

bool Entry::showsPin() const
{
    return pinned && (kind == EntryKind::Saved || pinIndex >= 0);
}

bool Entry::operator==(const Entry& other) const
{
    return id == other.id && kind == other.kind && title == other.title && reach == other.reach
           && preview == other.preview && previewStyle == other.previewStyle
           && previewGlyph == other.previewGlyph && glyphAt == other.glyphAt
           && previewSpoken == other.previewSpoken
           && lastDelivery == other.lastDelivery && timeText == other.timeText
           && activity == other.activity && transitCount == other.transitCount
           && unreadCount == other.unreadCount && isFavorite == other.isFavorite
           && pinned == other.pinned && pinIndex == other.pinIndex && mentioned == other.mentioned
           && mentionCount == other.mentionCount && reactionCount == other.reactionCount
           && reactionEmoji == other.reactionEmoji && photoKey == other.photoKey
           && tone == other.tone;
}

bool Entry::operator!=(const Entry& other) const
{
    return !(*this == other);
}

Request Request::make(const QString& publicKey, const QString& message, const QString& timeText,
                      qint64 date)
{
    Request request;
    request.publicKey = emptyIfNull(publicKey).toUpper();
    request.id = request.publicKey;
    request.message = emptyIfNull(message).trimmed();
    request.timeText = emptyIfNull(timeText);
    request.date = date;
    return request;
}

Request Request::invitation(const QString& inviteId, const QString& inviterKey,
                            const QString& groupName, const QString& inviterName,
                            bool inviterOnline, const QString& timeText, qint64 date)
{
    Request request;
    request.kind = Kind::Group;
    request.id = invitationId(inviteId);
    request.publicKey = emptyIfNull(inviterKey).toUpper();
    request.groupName = emptyIfNull(groupName).trimmed();
    request.inviterName = emptyIfNull(inviterName).trimmed();
    request.inviterOnline = inviterOnline;
    request.timeText = emptyIfNull(timeText);
    request.date = date;
    return request;
}

Request Request::fromMember(const QString& publicKey, const QString& memberName,
                            const QString& groupName, const QString& timeText, qint64 date)
{
    Request request = make(publicKey, QString(), timeText, date);
    request.memberName = emptyIfNull(memberName).trimmed();
    request.groupName = emptyIfNull(groupName).trimmed();
    return request;
}

QString Request::invitationId(const QString& inviteId)
{
    return QStringLiteral("invite:") + inviteId;
}

bool Request::isInvitation() const
{
    return kind == Kind::Group;
}

bool Request::fromGroup() const
{
    return kind == Kind::Friend && !groupName.isEmpty();
}

bool Request::operator==(const Request& other) const
{
    return kind == other.kind && id == other.id && publicKey == other.publicKey
           && message == other.message && groupName == other.groupName
           && inviterName == other.inviterName && memberName == other.memberName
           && inviterOnline == other.inviterOnline
           && timeText == other.timeText && date == other.date;
}

bool MessageHit::operator==(const MessageHit& other) const
{
    return id == other.id && chatId == other.chatId && title == other.title
           && snippet == other.snippet && timeText == other.timeText;
}

Item Item::of(const Request& request)
{
    Item item;
    item.type = Type::Request;
    item.request = request;
    return item;
}

Item Item::of(const Entry& entry)
{
    Item item;
    item.type = Type::Entry;
    item.entry = entry;
    return item;
}

Item Item::of(const MessageHit& hit)
{
    Item item;
    item.type = Type::Message;
    item.message = hit;
    return item;
}

QString Item::id() const
{
    switch (type) {
    case Type::Request:
        return QStringLiteral("request:") + request.id;
    case Type::Entry:
        return QStringLiteral("entry:") + entry.id;
    case Type::Message:
        return QStringLiteral("message:") + message.id;
    }
    return QString{};
}

bool Item::operator==(const Item& other) const
{
    if (type != other.type) {
        return false;
    }
    switch (type) {
    case Type::Request:
        return request == other.request;
    case Type::Entry:
        return entry == other.entry;
    case Type::Message:
        return message == other.message;
    }
    return false;
}

bool Counts::operator==(const Counts& other) const
{
    return requests == other.requests && transit == other.transit;
}

QString Row::id() const
{
    if (type == Type::Header) {
        return QStringLiteral("header:") + sectionName(section);
    }
    return item.id();
}

int Snapshot::itemCount() const
{
    int total = 0;
    for (const Section& block : sections) {
        total += block.items.size();
    }
    return total;
}

const Section* Snapshot::section(SectionKind kind) const
{
    for (const Section& block : sections) {
        if (block.kind == kind) {
            return &block;
        }
    }
    return nullptr;
}

QVector<Row> Snapshot::rows() const
{
    QVector<Row> flat;
    for (const Section& block : sections) {
        if (sectionHasHeading(block.kind)) {
            Row heading;
            heading.type = Row::Type::Header;
            heading.section = block.kind;
            heading.count = block.items.size();
            flat.append(heading);
        }
        for (const Item& item : block.items) {
            Row row;
            row.section = block.kind;
            row.item = item;
            switch (item.type) {
            case Item::Type::Request:
                row.type = Row::Type::Request;
                break;
            case Item::Type::Entry:
                row.type = Row::Type::Entry;
                break;
            case Item::Type::Message:
                row.type = Row::Type::Message;
                break;
            }
            flat.append(row);
        }
    }
    return flat;
}

// ---- building ---------------------------------------------------------------------------------

bool matches(const Entry& entry, Filter filter)
{
    switch (filter) {
    case Filter::Requests:
        return entry.reach.kind == Reach::Kind::Pending;
    case Filter::Transit:
        return entry.transitCount > 0;
    case Filter::Favorites:
        return entry.isFavorite || entry.kind == EntryKind::Saved;
    case Filter::All:
        break;
    }
    return true;
}

bool rowOrder(const Entry& first, const Entry& second)
{
    if (first.activity != second.activity) {
        return first.activity > second.activity;
    }
    const int byName = compareTitles(first.title, second.title);
    if (byName != 0) {
        return byName < 0;
    }
    return first.id < second.id;
}

namespace {
/** Saved Messages first, then the person's pins, then the product's. */
int pinRank(const Entry& entry)
{
    if (entry.kind == EntryKind::Saved) {
        return 0;
    }
    return entry.pinIndex >= 0 ? 1 : 2;
}
} // namespace

bool pinnedOrder(const Entry& first, const Entry& second)
{
    const int firstRank = pinRank(first);
    const int secondRank = pinRank(second);
    if (firstRank != secondRank) {
        return firstRank < secondRank;
    }
    if (firstRank == 1 && first.pinIndex != second.pinIndex) {
        return first.pinIndex < second.pinIndex;
    }
    return rowOrder(first, second);
}

PinChange pinChat(QStringList* pins, const QString& chatId, bool pin)
{
    if (pins->contains(chatId) == pin) {
        return PinChange::Same;
    }
    if (!pin) {
        pins->removeAll(chatId);
        return PinChange::Unpinned;
    }
    if (pins->size() >= pinnedChatsLimit) {
        return PinChange::Full;
    }
    pins->prepend(chatId);
    return PinChange::Pinned;
}

QStringList presentPins(const QStringList& pins, const QSet<QString>& present)
{
    QStringList kept;
    for (const QString& chatId : pins) {
        if (present.contains(chatId) && !kept.contains(chatId)) {
            kept.append(chatId);
        }
    }
    return kept;
}

void applyPins(QVector<Entry>* entries, const QStringList& pins, bool savedUnpinned)
{
    for (Entry& entry : *entries) {
        if (entry.kind == EntryKind::Saved) {
            entry.pinned = !savedUnpinned;
            entry.pinIndex = -1;
            continue;
        }
        if (entry.pinned && entry.pinIndex < 0) {
            // Pinned by the product: no pin of the person moves it.
            continue;
        }
        entry.pinIndex = static_cast<int>(pins.indexOf(entry.id));
        entry.pinned = entry.pinIndex >= 0;
    }
}

qint64 activityAfterRemoval(qint64 activityMs, qint64 goneMs, qint64 latestMs)
{
    const qint64 latest = std::max<qint64>(0, latestMs);
    if (goneMs <= 0 || goneMs < latest || activityMs <= latest) {
        return activityMs;
    }
    return latest;
}

namespace {
EmptyState emptyStateFor(const QVector<Section>& sections, const QVector<Entry>& entries,
                         const QVector<Entry>& visible, const QVector<Request>& requests,
                         Filter filter, bool searching, bool idStart)
{
    if (searching) {
        // While the row "New contact with this ID" stands over the list, "nothing found" says
        // nothing new.
        return sections.isEmpty() && !idStart ? EmptyState::NoMatch : EmptyState::None;
    }

    switch (filter) {
    case Filter::Requests:
        return sections.isEmpty() ? EmptyState::NoRequests : EmptyState::None;
    case Filter::Transit:
        return sections.isEmpty() ? EmptyState::NoTransit : EmptyState::None;
    case Filter::Favorites:
        for (const Entry& entry : visible) {
            if (entry.kind != EntryKind::Saved) {
                return EmptyState::None;
            }
        }
        return EmptyState::NoFavorites;
    case Filter::All:
        break;
    }

    if (!requests.isEmpty()) {
        return EmptyState::None;
    }
    for (const Entry& entry : entries) {
        if (entry.kind != EntryKind::Saved) {
            return EmptyState::None;
        }
    }
    return EmptyState::NothingYet;
}
} // namespace

Snapshot build(const QVector<Entry>& entries, const QVector<Request>& requests,
               const QVector<MessageHit>& messageHits, Filter filter, const QString& query,
               bool presenceKnown)
{
    Snapshot snapshot;
    snapshot.counts.requests = requests.size();
    for (const Entry& entry : entries) {
        snapshot.counts.transit += entry.transitCount;
    }

    const QString needle = query.trimmed();
    const bool searching = !needle.isEmpty();
    const QString foldedNeedle = fold(needle);

    QVector<Entry> visible;
    for (const Entry& entry : entries) {
        if (!matches(entry, filter)) {
            continue;
        }
        if (searching && !fold(entry.title).contains(foldedNeedle)) {
            continue;
        }
        visible.append(entry);
    }

    // KHANDAQ (wave 1, 30.11.2026): the pinned rows come first of all, over the request cards:
    // Saved Messages, the person's pins, then Khandaq Community; a filter or the search that keeps
    // one shows it first.
    QVector<Entry> pinnedRows;
    for (const Entry& entry : visible) {
        if (entry.section() == SectionKind::Pinned) {
            pinnedRows.append(entry);
        }
    }
    if (!pinnedRows.isEmpty()) {
        std::stable_sort(pinnedRows.begin(), pinnedRows.end(), pinnedOrder);
        Section block;
        block.kind = SectionKind::Pinned;
        for (const Entry& entry : pinnedRows) {
            block.items.append(Item::of(entry));
        }
        snapshot.sections.append(block);
    }

    if (!searching && (filter == Filter::All || filter == Filter::Requests) && !requests.isEmpty()) {
        QVector<Request> newestFirst = requests;
        std::stable_sort(newestFirst.begin(), newestFirst.end(),
                         [](const Request& first, const Request& second) {
                             if (first.date != second.date) {
                                 return first.date > second.date;
                             }
                             return first.id < second.id;
                         });
        Section block;
        block.kind = SectionKind::Requests;
        for (const Request& request : newestFirst) {
            block.items.append(Item::of(request));
        }
        snapshot.sections.append(block);
    }

    for (SectionKind kind :
         {SectionKind::Chats, SectionKind::Live, SectionKind::Away, SectionKind::Saved}) {
        QVector<Entry> inSection;
        for (const Entry& entry : visible) {
            if (sectionOf(entry, presenceKnown) == kind) {
                inSection.append(entry);
            }
        }
        if (inSection.isEmpty()) {
            continue;
        }
        std::stable_sort(inSection.begin(), inSection.end(), rowOrder);
        Section block;
        block.kind = kind;
        for (const Entry& entry : inSection) {
            block.items.append(Item::of(entry));
        }
        snapshot.sections.append(block);
    }

    if (searching && !messageHits.isEmpty()) {
        Section block;
        block.kind = SectionKind::Messages;
        for (const MessageHit& hit : messageHits) {
            block.items.append(Item::of(hit));
        }
        snapshot.sections.append(block);
    }

    snapshot.emptyState = emptyStateFor(snapshot.sections, entries, visible, requests, filter,
                                        searching, !commandIdCandidate(needle).isEmpty());
    return snapshot;
}

// ---- diff ---------------------------------------------------------------------------------------

bool IndexPath::operator==(const IndexPath& other) const
{
    return section == other.section && row == other.row;
}

bool IndexPath::operator<(const IndexPath& other) const
{
    if (section != other.section) {
        return section < other.section;
    }
    return row < other.row;
}

bool RowMove::operator==(const RowMove& other) const
{
    return from == other.from && to == other.to;
}

int Changes::count() const
{
    return deletedSections.size() + insertedSections.size() + deletedRows.size()
           + insertedRows.size() + movedRows.size();
}

bool Changes::isEmpty() const
{
    return count() == 0;
}

QSet<int> longestIncreasingRun(const QVector<int>& values)
{
    QVector<int> tails;
    QVector<int> previous(values.size(), -1);

    for (int index = 0; index < values.size(); ++index) {
        const int value = values[index];
        int low = 0;
        int high = tails.size();
        while (low < high) {
            const int middle = (low + high) / 2;
            if (values[tails[middle]] < value) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        if (low > 0) {
            previous[index] = tails[low - 1];
        }
        if (low == tails.size()) {
            tails.append(index);
        } else {
            tails[low] = index;
        }
    }

    QSet<int> result;
    int cursor = tails.isEmpty() ? -1 : tails.last();
    while (cursor >= 0) {
        result.insert(cursor);
        cursor = previous[cursor];
    }
    return result;
}

namespace {
int sectionIndex(const Snapshot& snapshot, SectionKind kind)
{
    for (int index = 0; index < snapshot.sections.size(); ++index) {
        if (snapshot.sections[index].kind == kind) {
            return index;
        }
    }
    return -1;
}

/**
 * The count rule a list view enforces, checked before handing the update over: for every section on
 * both sides, new rows = old rows - removed - moved out + inserted + moved in.
 */
bool isConsistent(const Changes& changes, const Snapshot& oldSnapshot, const Snapshot& newSnapshot)
{
    for (int newSection = 0; newSection < newSnapshot.sections.size(); ++newSection) {
        if (changes.insertedSections.contains(newSection)) {
            continue;
        }
        const Section& block = newSnapshot.sections[newSection];
        const int oldSection = sectionIndex(oldSnapshot, block.kind);
        if (oldSection < 0) {
            return false;
        }
        int removed = 0;
        for (const IndexPath& path : changes.deletedRows) {
            removed += path.section == oldSection ? 1 : 0;
        }
        int movedOut = 0;
        int movedIn = 0;
        for (const RowMove& move : changes.movedRows) {
            movedOut += move.from.section == oldSection ? 1 : 0;
            movedIn += move.to.section == newSection ? 1 : 0;
        }
        int inserted = 0;
        for (const IndexPath& path : changes.insertedRows) {
            inserted += path.section == newSection ? 1 : 0;
        }
        if (oldSnapshot.sections[oldSection].items.size() - removed - movedOut + inserted + movedIn
            != block.items.size()) {
            return false;
        }
    }
    return true;
}
} // namespace

bool diff(const Snapshot& oldSnapshot, const Snapshot& newSnapshot, Changes& changes)
{
    changes = Changes{};

    QVector<SectionKind> oldKinds;
    for (const Section& block : oldSnapshot.sections) {
        oldKinds.append(block.kind);
    }
    QVector<SectionKind> newKinds;
    for (const Section& block : newSnapshot.sections) {
        newKinds.append(block.kind);
    }

    for (int index = 0; index < oldKinds.size(); ++index) {
        if (!newKinds.contains(oldKinds[index])) {
            changes.deletedSections.insert(index);
        }
    }
    for (int index = 0; index < newKinds.size(); ++index) {
        if (!oldKinds.contains(newKinds[index])) {
            changes.insertedSections.insert(index);
        }
    }

    QHash<QString, IndexPath> oldPaths;
    for (int section = 0; section < oldSnapshot.sections.size(); ++section) {
        const QVector<Item>& items = oldSnapshot.sections[section].items;
        for (int row = 0; row < items.size(); ++row) {
            oldPaths.insert(items[row].id(), IndexPath{section, row});
        }
    }
    QHash<QString, IndexPath> newPaths;
    for (int section = 0; section < newSnapshot.sections.size(); ++section) {
        const QVector<Item>& items = newSnapshot.sections[section].items;
        for (int row = 0; row < items.size(); ++row) {
            newPaths.insert(items[row].id(), IndexPath{section, row});
        }
    }
    // Ids must be unique on both sides, or the paths above lost a row.
    if (oldPaths.size() != oldSnapshot.itemCount() || newPaths.size() != newSnapshot.itemCount()) {
        return false;
    }

    for (auto it = oldPaths.constBegin(); it != oldPaths.constEnd(); ++it) {
        if (!newPaths.contains(it.key()) && !changes.deletedSections.contains(it.value().section)) {
            changes.deletedRows.append(it.value());
        }
    }
    for (auto it = newPaths.constBegin(); it != newPaths.constEnd(); ++it) {
        if (!oldPaths.contains(it.key()) && !changes.insertedSections.contains(it.value().section)) {
            changes.insertedRows.append(it.value());
        }
    }

    // Rows on both sides: which keep their place and which move.
    for (int newSection = 0; newSection < newSnapshot.sections.size(); ++newSection) {
        const Section& block = newSnapshot.sections[newSection];
        if (changes.insertedSections.contains(newSection)) {
            for (const Item& item : block.items) {
                const auto from = oldPaths.constFind(item.id());
                if (from != oldPaths.constEnd()
                    && !changes.deletedSections.contains(from.value().section)) {
                    changes.deletedRows.append(from.value());
                }
            }
            continue;
        }
        const int oldSection = oldKinds.indexOf(block.kind);
        if (oldSection < 0) {
            continue;
        }

        QVector<QPair<int, int>> stayed; // (new row, old row)
        for (int row = 0; row < block.items.size(); ++row) {
            const auto from = oldPaths.constFind(block.items[row].id());
            if (from == oldPaths.constEnd()) {
                continue;
            }
            const IndexPath to{newSection, row};
            if (from.value().section == oldSection) {
                stayed.append(qMakePair(row, from.value().row));
            } else if (changes.deletedSections.contains(from.value().section)) {
                changes.insertedRows.append(to);
            } else {
                changes.movedRows.append(RowMove{from.value(), to});
            }
        }

        QVector<int> oldRows;
        for (const auto& pair : stayed) {
            oldRows.append(pair.second);
        }
        const QSet<int> kept = longestIncreasingRun(oldRows);
        for (int position = 0; position < stayed.size(); ++position) {
            if (!kept.contains(position)) {
                changes.movedRows.append(RowMove{IndexPath{oldSection, stayed[position].second},
                                                 IndexPath{newSection, stayed[position].first}});
            }
        }
    }

    std::sort(changes.deletedRows.begin(), changes.deletedRows.end());
    std::sort(changes.insertedRows.begin(), changes.insertedRows.end());
    std::sort(changes.movedRows.begin(), changes.movedRows.end(),
              [](const RowMove& first, const RowMove& second) { return first.to < second.to; });

    return changes.count() <= maximumAnimatedChanges
           && isConsistent(changes, oldSnapshot, newSnapshot);
}

// ---- command line -------------------------------------------------------------------------------

namespace {
/** An upper-case hex digit: the text is upper-cased first. */
bool isHexDigit(QChar c)
{
    return (c >= QLatin1Char('0') && c <= QLatin1Char('9'))
           || (c >= QLatin1Char('A') && c <= QLatin1Char('F'));
}

/** Upper case, without spaces, line breaks and invisible characters, and without one prefix. */
QString compactAddress(const QString& raw)
{
    QString compact;
    compact.reserve(raw.size());
    for (uint codePoint : codePoints(raw.toUpper())) {
        if (!isInvisibleOrSpace(codePoint)) {
            compact.append(fromCodePoint(codePoint));
        }
    }

    for (const QString& prefix : addressPrefixes()) {
        if (compact.startsWith(prefix)) {
            compact.remove(0, prefix.size());
            break;
        }
    }
    return compact;
}

bool isAllHex(const QString& text)
{
    return std::all_of(text.cbegin(), text.cend(), isHexDigit);
}

/** The length of the longest run of hex digits in text, which is upper case; its start in start. */
int longestHexRun(const QString& text, int* start = nullptr)
{
    int bestStart = 0;
    int bestLength = 0;
    int run = 0;
    for (int i = 0; i < text.size(); ++i) {
        run = isHexDigit(text.at(i)) ? run + 1 : 0;
        if (run > bestLength) {
            bestLength = run;
            bestStart = i - run + 1;
        }
    }
    if (start) {
        *start = bestStart;
    }
    return bestLength;
}
} // namespace

QString standaloneToxAddress(const QString& raw)
{
    if (raw.isEmpty()) {
        return QString{};
    }

    const QString compact = compactAddress(raw);
    if (compact.size() != toxAddressHexLength || !isAllHex(compact)) {
        return QString{};
    }
    return compact;
}

QString cleanToxId(const QString& raw)
{
    return cleanHex(raw, toxAddressHexLength);
}

QString cleanHex(const QString& raw, int length)
{
    const QString text = compactAddress(raw);
    // A whole ID somewhere in a sentence ("my ID: ..."): that run, not the hex letters of the words.
    int bestStart = 0;
    const int bestLength = longestHexRun(text, &bestStart);
    if (bestLength >= length) {
        return text.mid(bestStart, length);
    }

    QString hex;
    hex.reserve(length);
    for (const QChar c : text) {
        if (hex.size() == length) {
            break;
        }
        if (isHexDigit(c)) {
            hex.append(c);
        }
    }
    return hex;
}

namespace {
/** Full-width letters and digits as the ordinary ones (NFKC), as both phones read a group's key. */
QString ordinaryForms(const QString& text)
{
    return text.normalized(QString::NormalizationForm_KC);
}

/** The prefixes of a group's legacy link (the QR code of its dossier): the only ones taken off. */
const QLatin1String groupLinkPrefixes[] = {QLatin1String("KHANDAQ:GROUP:"),
                                           QLatin1String("KHANDAQ://GROUP/")};

/**
 * KHANDAQ (GRP-30): the text of the key field as both phones clean it (Android
 * AirGroupKeyVerdict.clean, iOS AirGroupKey.clean): full-width letters and digits as the ordinary
 * ones, upper case, without spaces and line breaks of any kind, and without the prefix of a
 * group's legacy link. An invisible character stays, and so does any other prefix.
 */
QString keyFieldText(const QString& raw)
{
    const QString upper = ordinaryForms(raw).toUpper();
    QString text;
    text.reserve(upper.size());
    for (const QChar c : upper) {
        if (!c.isSpace()) {
            text.append(c);
        }
    }
    for (const QLatin1String prefix : groupLinkPrefixes) {
        if (text.startsWith(prefix)) {
            return text.mid(prefix.size());
        }
    }
    return text;
}
} // namespace

bool GroupKeyText::refused() const
{
    return refusal != Refusal::None;
}

GroupKeyText GroupKeyText::of(const QString& raw)
{
    // KHANDAQ (GRP-30): the branches of both phones' AirGroupKeyVerdict.of, in their order.
    GroupKeyText read;
    const QString text = keyFieldText(raw);
    if (text.isEmpty()) {
        return read;
    }
    if (!isAllHex(text)) {
        // A link of today pasted whole: a group's reads as its key, a person's says it is a
        // person's. Any other text with more than hex in it is no key, though a key or an ID
        // stands in it.
        read.hex = Links::groupKeyIn(raw);
        if (!read.hex.isEmpty()) {
            return read;
        }
        const Links::Link found = Links::findLink(raw);
        if (found.isPerson()) {
            read.refusal = Refusal::Person;
        } else {
            read.refusal = Links::isOursRefused(found.code) ? Refusal::Link : Refusal::NotKey;
        }
        return read;
    }
    // Hex alone: a person's ID at 76, no key at another length past 64, else a key or its start.
    if (text.size() == toxAddressHexLength) {
        read.refusal = Refusal::Person;
        return read;
    }
    if (text.size() > toxKeyHexLength) {
        read.refusal = Refusal::NotKey;
        return read;
    }
    read.hex = text;
    return read;
}

QString groupedHex(const QString& hex)
{
    QStringList groups;
    for (int start = 0; start < hex.size(); start += 4) {
        groups << hex.mid(start, 4);
    }
    return groups.join(QLatin1Char(' '));
}

bool toxIdCheckMatches(const QString& hex)
{
    // ToxId checks the two bytes the way toxcore does.
    return hex.size() == toxAddressHexLength && isAllHex(hex) && ToxId(hex).isValid();
}

bool toxIdKeyUsable(const QString& hex)
{
    return hex.size() == toxAddressHexLength && isAllHex(hex) && ToxId(hex).hasUsableKey();
}

QString commandIdCandidate(const QString& raw)
{
    const QString text = compactAddress(raw);
    if (text.size() < commandIdMinimum || text.size() > toxAddressHexLength || !isAllHex(text)) {
        return QString{};
    }
    // "DEADBEEFCAFE" is a word as much as a key: a digit makes it read as an ID.
    const bool hasDigit = std::any_of(text.cbegin(), text.cend(), [](QChar c) { return c.isDigit(); });
    return hasDigit ? text : QString{};
}

CommandOffer CommandOffer::of(const QString& raw, const KeyTest& isGroup, const KeyTest& isContact)
{
    CommandOffer offer;
    // KHANDAQ (GRP-30): a group's link of today, alone or in its invitation, is that group's key.
    const QString linked = Links::groupKeyIn(raw);
    if (!linked.isEmpty()) {
        offer.groupKey = linked;
        offer.groupListed = isGroup && isGroup(linked);
        return offer;
    }
    // The link of a group's QR code: compactAddress has taken "khandaq:" off already.
    const QString groupLink = QStringLiteral("GROUP:");
    const QString compact = compactAddress(raw);
    if (compact.startsWith(groupLink)) {
        const QString key = compact.mid(groupLink.size());
        if (key.size() == toxKeyHexLength && isAllHex(key)) {
            offer.groupKey = key;
            offer.groupListed = isGroup && isGroup(key);
        }
        return offer;
    }

    const QString hex = commandIdCandidate(raw);
    if (hex.size() != toxKeyHexLength) {
        offer.contactId = hex;
        return offer;
    }
    if (isGroup && isGroup(hex)) {
        offer.groupKey = hex;
        offer.groupListed = true;
        return offer;
    }
    offer.contactId = hex;
    if (!isContact || !isContact(hex)) {
        offer.groupKey = hex;
    }
    return offer;
}

QString IdVerdict::address() const
{
    return kind == Kind::Ok || kind == Kind::Blocked ? value : QString{};
}

IdVerdict::Check IdVerdict::check() const
{
    switch (kind) {
    case Kind::Empty:
    case Kind::Partial:
        return Check::Filling;
    case Kind::BadCheck:
        return Check::Bad;
    // The check part holds: it is the key that toxcore refuses.
    case Kind::BadKey:
    case Kind::Own:
    case Kind::Contact:
    case Kind::TheyAsked:
    case Kind::Blocked:
    case Kind::Ok:
        break;
    }
    return Check::Good;
}

IdVerdict IdVerdict::of(const QString& hex, const QString& ownAddress, const KeyTest& isContact,
                        const KeyTest& hasRequest, const KeyTest& isBlocked)
{
    IdVerdict verdict;
    if (hex.isEmpty()) {
        return verdict;
    }
    if (hex.size() < toxAddressHexLength) {
        verdict.kind = Kind::Partial;
        verdict.left = toxAddressHexLength - hex.size();
        return verdict;
    }
    if (!toxIdCheckMatches(hex)) {
        verdict.kind = Kind::BadCheck;
        return verdict;
    }
    if (!toxIdKeyUsable(hex)) {
        verdict.kind = Kind::BadKey;
        return verdict;
    }
    const QString key = hex.left(toxKeyHexLength);
    if (key == cleanToxId(ownAddress).left(toxKeyHexLength)) {
        verdict.kind = Kind::Own;
    } else if (isContact && isContact(key)) {
        verdict.kind = Kind::Contact;
        verdict.value = key;
    } else if (hasRequest && hasRequest(key)) {
        verdict.kind = Kind::TheyAsked;
    } else if (isBlocked && isBlocked(key)) {
        verdict.kind = Kind::Blocked;
        verdict.value = hex;
    } else {
        verdict.kind = Kind::Ok;
        verdict.value = hex;
    }
    return verdict;
}

bool IdVerdict::operator==(const IdVerdict& other) const
{
    return kind == other.kind && left == other.left && value == other.value;
}

bool IdVerdict::operator!=(const IdVerdict& other) const
{
    return !(*this == other);
}

QVector<RulerPart> RulerPart::parts(int count)
{
    const int bounds[] = {0, toxKeyHexLength, toxKeyHexLength + toxAntispamHexLength,
                          toxAddressHexLength};
    QVector<RulerPart> parts;
    for (int i = 0; i < 3; ++i) {
        RulerPart part;
        part.size = bounds[i + 1] - bounds[i];
        part.filled = qBound(0, count - bounds[i], part.size);
        parts << part;
    }
    return parts;
}

bool RulerPart::operator==(const RulerPart& other) const
{
    return filled == other.filled && size == other.size;
}

IdFieldState IdFieldState::regroup(const QString& edited, int caret, int hexLength)
{
    const QString hex = cleanHex(edited, hexLength);
    const int hexBefore =
        std::min(cleanHex(edited.left(qBound(0, caret, edited.size())), hexLength).size(), hex.size());
    IdFieldState state;
    state.text = groupedHex(hex);
    // One space before every group but the first; past the end of a group the caret goes on to
    // the start of the next one, where typing continues.
    int position = hexBefore + std::max(0, (hexBefore - 1) / 4);
    if (hexBefore > 0 && hexBefore % 4 == 0 && hexBefore < hex.size()) {
        ++position;
    }
    state.caret = std::min(position, state.text.size());
    return state;
}

IdFieldState IdFieldState::regroupKey(const QString& edited, int caret)
{
    const QString before = edited.left(qBound(0, caret, edited.size()));
    return regroup(ordinaryForms(edited), ordinaryForms(before).size(), toxKeyHexLength);
}

IdFieldState IdFieldState::erase(const QString& text, int caret, bool forwards, int hexLength)
{
    int from = qBound(0, caret, text.size());
    int to = from;
    if (forwards) {
        if (to < text.size() && text.at(to) == QLatin1Char(' ')) {
            ++to;
        }
        to = std::min(to + 1, text.size());
    } else {
        if (from > 0 && text.at(from - 1) == QLatin1Char(' ')) {
            --from;
        }
        from = std::max(from - 1, 0);
    }
    QString edited = text;
    edited.remove(from, to - from);
    return regroup(edited, from, hexLength);
}

bool IdFieldState::operator==(const IdFieldState& other) const
{
    return text == other.text && caret == other.caret;
}

Command Command::parse(const QString& raw)
{
    Command command;
    const QString address = standaloneToxAddress(raw);
    if (!address.isNull()) {
        command.type = Type::ContactAddress;
        command.value = address;
        return command;
    }
    const QString trimmed = raw.trimmed();
    if (trimmed.isEmpty()) {
        command.type = Type::Empty;
        command.value = QString{""};
    } else {
        command.type = Type::Query;
        command.value = trimmed;
    }
    return command;
}

bool Command::operator==(const Command& other) const
{
    return type == other.type && value == other.value;
}

// ---- text helpers -------------------------------------------------------------------------------

QString fold(const QString& text)
{
    if (text.isEmpty()) {
        return QString{""};
    }
    const QString decomposed = text.normalized(QString::NormalizationForm_D);
    QString stripped;
    stripped.reserve(decomposed.size());
    for (uint codePoint : codePoints(decomposed)) {
        if (!isMark(codePoint)) {
            stripped.append(fromCodePoint(codePoint));
        }
    }
    return stripped.toLower();
}

QVector<QPair<int, int>> matchRanges(const QString& text, const QString& query)
{
    QVector<QPair<int, int>> ranges;
    const QString needle = query.trimmed();
    if (text.isEmpty() || needle.isEmpty()) {
        return ranges;
    }

    // Fold character by character so positions in the folded text map back to the original.
    QString folded;
    QVector<int> origin;
    int index = 0;
    while (index < text.size()) {
        const int length = (text.at(index).isHighSurrogate() && index + 1 < text.size()
                            && text.at(index + 1).isLowSurrogate())
                               ? 2
                               : 1;
        const QString piece = fold(text.mid(index, length));
        for (const QChar c : piece) {
            folded.append(c);
            origin.append(index);
        }
        index += length;
    }
    origin.append(text.size());

    const QString foldedNeedle = fold(needle);
    if (foldedNeedle.isEmpty()) {
        return ranges;
    }
    int from = 0;
    while (from <= folded.size() - foldedNeedle.size()) {
        const int found = folded.indexOf(foldedNeedle, from);
        if (found < 0) {
            break;
        }
        const int end = found + foldedNeedle.size();
        const int start = origin[found];
        int stop = origin[end];
        // A folded end inside one original character still covers the whole character.
        if (stop <= start) {
            stop = std::min(text.size(), start + 1);
        }
        ranges.append(qMakePair(start, stop));
        from = end;
    }
    return ranges;
}

namespace {
/** The word without the bidi controls an isolated value or a mark puts round it. */
QString withoutBidiControls(const QString& word)
{
    QString kept;
    for (const QChar character : word) {
        const ushort code = character.unicode();
        const bool control = (code >= 0x2066 && code <= 0x2069)
                             || (code >= 0x202A && code <= 0x202E) || code == 0x200E
                             || code == 0x200F || code == 0x061C;
        if (!control) {
            kept.append(character);
        }
    }
    return kept;
}

/**
 * Whether the word is the mark of a key that labels and shared names end with, "#" and the last
 * hex digits of the key in capitals, as Names::fallbackLabel and Names::keySuffix write it.
 */
bool isKeyMark(const QString& word)
{
    if (word.size() != 1 + Names::fallbackKeyHexChars || word.at(0) != QLatin1Char('#')) {
        return false;
    }
    return std::all_of(word.cbegin() + 1, word.cend(), [](QChar digit) {
        return (digit >= QLatin1Char('0') && digit <= QLatin1Char('9'))
               || (digit >= QLatin1Char('A') && digit <= QLatin1Char('F'));
    });
}
} // namespace

QString initials(const QString& title)
{
    QString letters;
    int words = 0;
    for (const QString& spaced : splitWords(title)) {
        if (words == 2) {
            break;
        }
        const QString word = withoutBidiControls(spaced);
        if (word.isEmpty() || isKeyMark(word)) {
            continue;
        }
        QTextBoundaryFinder characters(QTextBoundaryFinder::Grapheme, word);
        const int end = characters.toNextBoundary();
        const QString first = word.left(end > 0 ? end : word.size());
        if (words > 0) {
            // A zero-width non-joiner keeps two Arabic letters in their separate forms.
            letters.append(zeroWidthNonJoiner);
        }
        letters.append(first.toUpper());
        ++words;
    }
    return letters;
}

int toneIndex(const QString& key)
{
    quint32 hash = 0x811C9DC5u;
    const QByteArray bytes = key.toUpper().toUtf8();
    for (const char value : bytes) {
        hash ^= static_cast<quint8>(value);
        hash *= 0x01000193u;
    }
    return static_cast<int>(hash % static_cast<quint32>(toneCount));
}

int wrapTone(int index)
{
    return ((index % toneCount) + toneCount) % toneCount;
}

QString groupedKey(const QString& publicKey)
{
    const QString head = publicKey.toUpper().left(12);
    QString grouped;
    for (int i = 0; i < head.size(); i += 4) {
        if (i > 0) {
            grouped.append(QLatin1Char(' '));
        }
        grouped.append(head.mid(i, 4));
    }
    return grouped;
}

namespace {
const QString replyHeaderPrefix = QStringLiteral("[KQ|");
const QString replyFooter = QStringLiteral("[KQ/end]");
const QString legacyQuotePrefix = QStringLiteral("----\n");
const QString legacyQuoteSuffix = QStringLiteral("\n----");
const QString mentionPrefix = QStringLiteral("[KQ|m|");
const QString mentionSuffix = QStringLiteral("][KQ/m]");
const QString legacyMentionPrefix = QStringLiteral("[KQ|m]");
const QString legacyMentionSuffix = QStringLiteral("[|KQ|m]");

/** Drops control characters except line breaks and trims, like the iOS trimLeading. */
QString cleanBody(const QString& text)
{
    QString clean;
    clean.reserve(text.size());
    for (const QChar character : text) {
        const bool lineBreak = character == QLatin1Char('\n') || character == QLatin1Char('\r');
        if (lineBreak || character.category() != QChar::Other_Control) {
            clean.append(character);
        }
    }
    return clean.trimmed();
}

bool isWholeNumber(const QString& text)
{
    bool ok = false;
    text.trimmed().toLongLong(&ok);
    return ok;
}

/** A quoted line as the quote shows it: control characters dropped, breaks as spaces, trimmed. */
QString quoteLine(const QString& text)
{
    QString line;
    line.reserve(text.size());
    for (const QChar character : text) {
        if (character == QLatin1Char('\n') || character == QLatin1Char('\r')) {
            line.append(QLatin1Char(' '));
        } else if (character.category() != QChar::Other_Control) {
            line.append(character);
        }
    }
    return line.trimmed();
}

bool isLineBreak(QChar character)
{
    return character == QLatin1Char('\n') || character == QLatin1Char('\r');
}

/**
 * Reads a reply header at the start of raw, as khandaq-ios MessageReplyHelper.parse does: true for
 * "[KQ|id|tail|time|name]" with whole numbers for the id and the time, the name keeping any further
 * bars. With the "[KQ/end]" footer the quote stands between the header and the footer; without it
 * the first line after the header is the quote and the rest the body.
 */
bool readReply(const QString& raw, MessageText* text)
{
    if (!raw.startsWith(replyHeaderPrefix)) {
        return false;
    }
    const int headerEnd = raw.indexOf(QLatin1Char(']'));
    if (headerEnd < 0) {
        return false;
    }
    const QString header = raw.mid(replyHeaderPrefix.size(), headerEnd - replyHeaderPrefix.size());
    const int idEnd = header.indexOf(QLatin1Char('|'));
    const int tailEnd = idEnd < 0 ? -1 : header.indexOf(QLatin1Char('|'), idEnd + 1);
    const int timeEnd = tailEnd < 0 ? -1 : header.indexOf(QLatin1Char('|'), tailEnd + 1);
    if (timeEnd < 0 || !isWholeNumber(header.left(idEnd))
        || !isWholeNumber(header.mid(tailEnd + 1, timeEnd - tailEnd - 1))) {
        return false;
    }

    text->reply = true;
    text->replyName = header.mid(timeEnd + 1).trimmed();
    const int quoteStart = headerEnd + 1;
    const int footer = raw.indexOf(replyFooter, quoteStart);
    if (footer >= 0) {
        text->replyPreview = quoteLine(raw.mid(quoteStart, footer - quoteStart));
        text->body = raw.mid(footer + replyFooter.size());
        return true;
    }
    int start = quoteStart;
    while (start < raw.size() && isLineBreak(raw[start])) {
        ++start;
    }
    int lineEnd = start;
    while (lineEnd < raw.size() && !isLineBreak(raw[lineEnd])) {
        ++lineEnd;
    }
    text->replyPreview = quoteLine(raw.mid(start, lineEnd - start));
    text->body = lineEnd < raw.size() ? raw.mid(lineEnd + 1) : QString();
    return true;
}

/** The older reply: "----", the quote, "----", then the body. */
bool readLegacyReply(const QString& raw, MessageText* text)
{
    if (!raw.startsWith(legacyQuotePrefix)) {
        return false;
    }
    const int end = raw.indexOf(legacyQuoteSuffix, legacyQuotePrefix.size() - 1);
    if (end < 0) {
        return false;
    }
    text->reply = true;
    text->replyName.clear();
    text->replyPreview =
        end > legacyQuotePrefix.size()
            ? quoteLine(raw.mid(legacyQuotePrefix.size(), end - legacyQuotePrefix.size()))
            : QString();
    int start = end + legacyQuoteSuffix.size();
    while (start < raw.size() && raw[start].isSpace()) {
        ++start;
    }
    text->body = raw.mid(start);
    return true;
}

bool startsWithMentions(const QString& text)
{
    return text.startsWith(mentionPrefix) || text.startsWith(legacyMentionPrefix);
}

/**
 * Markup this build cannot read (stage 3, item 10, DESIGN.md "Unknown markup"): a text that opens
 * with "[KQ|" and is neither a reply nor a mention shows what follows its markup, after the footer
 * when there is one, else after the first "]". Plain text that merely contains "[KQ" is left as it
 * is. Sets unreadable when nothing follows.
 */
QString readableBody(const QString& raw, bool* unreadable)
{
    if (!raw.startsWith(replyHeaderPrefix) || startsWithMentions(raw)) {
        return raw;
    }
    QString rest;
    const int footer = raw.indexOf(replyFooter);
    if (footer >= 0) {
        rest = raw.mid(footer + replyFooter.size());
    } else {
        const int headerEnd = raw.indexOf(QLatin1Char(']'));
        if (headerEnd >= 0) {
            rest = raw.mid(headerEnd + 1);
        }
    }
    const QString body = cleanBody(rest);
    if (body.isEmpty()) {
        *unreadable = true;
    }
    return body;
}

/** The text after a mention block, or the text itself when it carries none. */
QString afterMentions(const QString& body)
{
    if (body.startsWith(mentionPrefix)) {
        const int blockEnd = body.indexOf(mentionSuffix);
        if (blockEnd >= 0) {
            return cleanBody(body.mid(blockEnd + mentionSuffix.size()));
        }
        const int lineEnd = body.indexOf(QLatin1Char('\n'));
        if (lineEnd >= 0) {
            return cleanBody(body.mid(lineEnd + 1));
        }
    } else if (body.startsWith(legacyMentionPrefix)) {
        const int blockEnd = body.indexOf(legacyMentionSuffix);
        if (blockEnd >= 0) {
            return cleanBody(body.mid(blockEnd + legacyMentionSuffix.size()));
        }
    }
    return body;
}
} // namespace

MessageText readMessageText(const QString& raw)
{
    MessageText text;
    bool unreadable = false;
    if (readReply(raw, &text) || readLegacyReply(raw, &text)) {
        // A reply's own words may open with markup again; they are read by the same rule.
        text.body = readableBody(cleanBody(text.body), &unreadable);
    } else {
        text.body = readableBody(raw, &unreadable);
    }
    // A mention block with nothing after it is as unreadable as unknown markup.
    const bool mentions = startsWithMentions(text.body);
    text.body = cleanBody(afterMentions(text.body));
    text.unreadable = !text.reply && (unreadable || (mentions && text.body.isEmpty()));
    // The mention blocks open with the reply's own prefix.
    text.marked = text.reply || raw.startsWith(replyHeaderPrefix);
    return text;
}

QString entryWords(const QString& raw)
{
    const MessageText text = readMessageText(raw);
    Location place;
    if (!text.unreadable && readLocation(text.body, place)) {
        return locationCoordinates(place);
    }
    return text.marked ? text.body : raw;
}

QString plainMessageBody(const QString& raw)
{
    return readMessageText(raw).body;
}

int ownWordsStart(const QString& raw)
{
    // The body a reply reader gives is always the end of raw, from where the quote ends.
    MessageText text;
    if (readReply(raw, &text) || readLegacyReply(raw, &text)) {
        return raw.size() - text.body.size();
    }
    if (!raw.startsWith(replyHeaderPrefix) || startsWithMentions(raw)) {
        return 0;
    }
    const int footer = raw.indexOf(replyFooter);
    if (footer >= 0) {
        return footer + replyFooter.size();
    }
    const int headerEnd = raw.indexOf(QLatin1Char(']'));
    return headerEnd >= 0 ? headerEnd + 1 : raw.size();
}

int editableWordsStart(const QString& raw)
{
    int start = ownWordsStart(raw);
    if (start == 0 && !startsWithMentions(raw)) {
        return 0;
    }
    const auto afterBreaks = [&raw](int at) {
        while (at < raw.size() && isLineBreak(raw.at(at))) {
            ++at;
        }
        return at;
    };
    start = afterBreaks(start);
    // The block of mentions, as afterMentions reads it: to its end, or to the end of its line.
    if (raw.midRef(start).startsWith(mentionPrefix)) {
        const int blockEnd = raw.indexOf(mentionSuffix, start);
        if (blockEnd >= 0) {
            start = blockEnd + mentionSuffix.size();
        } else {
            const int lineEnd = raw.indexOf(QLatin1Char('\n'), start);
            start = lineEnd >= 0 ? lineEnd + 1 : start;
        }
    } else if (raw.midRef(start).startsWith(legacyMentionPrefix)) {
        const int blockEnd = raw.indexOf(legacyMentionSuffix, start);
        if (blockEnd >= 0) {
            start = blockEnd + legacyMentionSuffix.size();
        }
    }
    return afterBreaks(start);
}

EditOutcome editedText(const QString& before, const QString& words, int limitBytes,
                       QString* edited)
{
    const int start = editableWordsStart(before);
    *edited = before.left(start) + words;
    if (words.trimmed().isEmpty()) {
        return EditOutcome::Blank;
    }
    if (words == before.mid(start)) {
        return EditOutcome::Same;
    }
    return edited->toUtf8().size() > limitBytes ? EditOutcome::TooLong : EditOutcome::Save;
}

namespace {
/** The most characters the quote of a reply carries, the ellipsis included (truncatePreview). */
constexpr int replyQuoteLimit = 200;
/**
 * The most bytes of UTF-8 it carries, as 200 characters of the phones' own scripts take at most, so
 * that the head of a reply leaves room for words in one message: 200 characters joined of several
 * code points each (a family of emoji) would take kilobytes.
 */
constexpr int replyQuoteBytes = 600;

/**
 * Without the markers that open a header or end a quote: in a name or a quote they would end the
 * header or the quote where they stand on every reader (Android audit #18). Taken out until none is
 * left, since taking one out may join the halves of another.
 */
QString withoutReplyMarkers(QString text)
{
    for (;;) {
        const int before = text.size();
        text.remove(replyFooter);
        text.remove(replyHeaderPrefix);
        if (text.size() == before) {
            return text;
        }
    }
}
} // namespace

QString replyHead(const ReplyMeta& meta)
{
    return replyHeaderPrefix + QString::number(meta.localId) + QLatin1Char('|')
           + keyTail(meta.authorKey) + QLatin1Char('|') + QString::number(meta.timeMs)
           + QLatin1Char('|') + replyHeaderName(meta.authorName) + QLatin1Char(']') + QLatin1Char('\n')
           + replyQuote(meta.words) + QLatin1Char('\n') + replyFooter + QLatin1Char('\n');
}

QString replyQuote(const QString& words)
{
    // On one line (quoteLine): a NUL older builds left at the end of a message, or a line break,
    // would end the quote early on the phones (iOS #161).
    const QString single = withoutReplyMarkers(quoteLine(words)).trimmed();
    // One end more than the limit tells whether the words go on past it.
    const QVector<int> ends = characterEnds(single, replyQuoteLimit + 1);
    const bool longer = ends.size() > replyQuoteLimit + 1;
    if (!longer && single.toUtf8().size() <= replyQuoteBytes) {
        return single;
    }
    // 199 characters and the ellipsis; fewer when they would not fit in replyQuoteBytes.
    const int ellipsisBytes = 3;
    int kept = 0;
    int bytes = 0;
    while (kept < replyQuoteLimit - 1 && kept + 1 < ends.size()) {
        const int next = single.mid(ends.at(kept), ends.at(kept + 1) - ends.at(kept)).toUtf8().size();
        if (bytes + next > replyQuoteBytes - ellipsisBytes) {
            break;
        }
        bytes += next;
        ++kept;
    }
    return single.left(ends.at(kept)).trimmed() + QChar(0x2026);
}

QString replyHeaderName(const QString& name)
{
    QString field = withoutReplyMarkers(quoteLine(name));
    // A "]" ends the header on every reader and a "|" would read as the next field.
    field.replace(QLatin1Char(']'), QLatin1Char(' '));
    field.replace(QLatin1Char('|'), QLatin1Char(' '));
    return field.trimmed();
}

QString keyTail(const QString& key)
{
    return (key.size() < 8 ? key : key.right(8)).toUpper();
}

qint64 stableLocalId(const QString& uniqueIdentifier)
{
    quint64 hash = 5381;
    for (const char byte : uniqueIdentifier.toUtf8()) {
        hash = (hash << 5) + hash + static_cast<quint8>(byte);
    }
    return static_cast<qint64>(hash & 0x7FFFFFFFFFFFFFFFULL);
}

namespace {
/**
 * The head of a reply, read: its fields into meta (the key tail stands for the key), and into
 * length where it ends in the form replyHead writes, 0 for a head without the footer. False for any
 * other text.
 */
bool parseReplyHead(const QString& raw, ReplyMeta* meta, int* length)
{
    MessageText text;
    if (!readReply(raw, &text)) {
        return false;
    }
    // readReply took the quote up to the footer when there is one after the header. KHANDAQ
    // (29.11.2026, #146): without it, the first line after the header, as Android and iOS read it.
    const int headerEnd = raw.indexOf(QLatin1Char(']'));
    const int footer = raw.indexOf(replyFooter, headerEnd + 1);
    int end = 0;
    if (footer >= 0) {
        end = footer + replyFooter.size();
        if (end < raw.size() && raw.at(end) == QLatin1Char('\n')) {
            ++end;
        }
    }
    // readReply checked the three fields before the name.
    const QStringList fields =
        raw.mid(replyHeaderPrefix.size(), headerEnd - replyHeaderPrefix.size()).split(QLatin1Char('|'));
    meta->localId = fields.at(0).trimmed().toLongLong();
    meta->authorKey = fields.at(1).trimmed();
    // KHANDAQ (29.11.2026, review): a time before 1970 or past tomorrow is none a phone wrote, and
    // names no message (0): the searches round it (ChatWidget::replyTargetIdx) would run past the
    // range.
    const qint64 timeMs = fields.at(2).trimmed().toLongLong();
    constexpr qint64 dayMs = 24LL * 60 * 60 * 1000;
    meta->timeMs =
        timeMs > 0 && timeMs <= QDateTime::currentMSecsSinceEpoch() + dayMs ? timeMs : 0;
    meta->authorName = text.replyName;
    meta->words = text.replyPreview;
    *length = end;
    return true;
}
} // namespace

int replyHeadLength(const QString& raw)
{
    ReplyMeta meta;
    int length = 0;
    return parseReplyHead(raw, &meta, &length) ? length : 0;
}

bool readReplyHead(const QString& raw, ReplyMeta* meta)
{
    int length = 0;
    return parseReplyHead(raw, meta, &length);
}

QVector<int> characterEnds(const QString& text, int limit)
{
    QVector<int> ends{0};
    QTextBoundaryFinder characters(QTextBoundaryFinder::Grapheme, text);
    while (ends.size() <= limit) {
        const int next = characters.toNextBoundary();
        if (next < 0) {
            break;
        }
        ends.append(next);
    }
    return ends;
}

AwayWords AwayWords::of(qint64 secondsAgo)
{
    AwayWords words;
    if (secondsAgo < 60) {
        words.unit = Unit::JustNow;
    } else if (secondsAgo < 3600) {
        words.unit = Unit::Minutes;
        words.amount = std::max<qint64>(1, secondsAgo / 60);
    } else if (secondsAgo < oneDaySeconds) {
        words.unit = Unit::Hours;
        words.amount = std::max<qint64>(1, secondsAgo / 3600);
    } else if (secondsAgo < oneDaySeconds * 7) {
        words.unit = Unit::Days;
        words.amount = std::max<qint64>(1, secondsAgo / oneDaySeconds);
    } else {
        words.unit = Unit::LongAgo;
    }
    return words;
}

} // namespace Air
