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

#include "airchatgallery.h"

#include "src/model/air/airconversation.h"
#include "src/model/air/airlargefiles.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airvideomessage.h"

#include <QDateTime>
#include <QHash>
#include <QTimeZone>

#include <algorithm>

namespace Air {
namespace ChatGallery {

namespace {

Placement placed(Tab tab, Kind kind)
{
    Placement placement;
    placement.tab = tab;
    placement.kind = kind;
    return placement;
}

/** Items that stand together: one alone, or an album at the place of its earliest row. */
struct Unit
{
    qint64 timeMs = 0;
    QVector<Item> items;
};

QDate dayOf(qint64 timeMs, const QTimeZone& zone)
{
    return QDateTime::fromMSecsSinceEpoch(timeMs, zone).date();
}

DayMark dayMarkOf(const QDate& day, const QDate& today)
{
    switch (dayMarkKind(day, today)) {
    case DayMarkKind::Today:
        return DayMark::Today;
    case DayMarkKind::Yesterday:
        return DayMark::Yesterday;
    case DayMarkKind::Date:
        break;
    }
    return day.year() == today.year() ? DayMark::SameYear : DayMark::OtherYear;
}

State stateOf(bool ours, Transfer transfer, bool unshown)
{
    if (ours) {
        return transfer == Transfer::Preparing ? State::Preparing : State::Here;
    }
    switch (transfer) {
    case Transfer::Done:
        return unshown ? State::Unshown : State::Here;
    case Transfer::Offered:
        return State::Waiting;
    case Transfer::Moving:
    case Transfer::WaitsConnection:
    case Transfer::Preparing:
        return State::Coming;
    case Transfer::Stopped:
    case Transfer::Declined:
        return State::Stopped;
    }
    return State::Stopped;
}

Tap tapOf(Kind kind)
{
    switch (kind) {
    case Kind::Photo:
    case Kind::Video:
        return Tap::View;
    case Kind::File:
        return Tap::Open;
    case Kind::Voice:
        return Tap::Play;
    case Kind::Circle:
        return Tap::Message;
    }
    return Tap::Message;
}

InPlace inPlaceOf(State state)
{
    switch (state) {
    case State::Here:
        return InPlace::None;
    case State::Waiting:
    case State::Stopped:
        return InPlace::Download;
    case State::Unshown:
        return InPlace::Show;
    case State::Preparing:
    case State::Coming:
        return InPlace::Wait;
    }
    return InPlace::None;
}

} // namespace

Placement tabOf(const QString& name, qint64 size, const QByteArray& fileId,
                const std::function<bool(const QString&)>& draws)
{
    if (VideoMessage::kindOf(name, size, fileId).isCircle()) {
        return placed(Tab::Voice, Kind::Circle);
    }
    if (isVoiceNote(name)) {
        return placed(Tab::Voice, Kind::Voice);
    }
    switch (LargeFiles::kindBeforeBytes(name, draws)) {
    case LargeFiles::TheirKind::Photo:
        return placed(Tab::Media, Kind::Photo);
    case LargeFiles::TheirKind::Video:
        return placed(Tab::Media, Kind::Video);
    case LargeFiles::TheirKind::File:
        break;
    }
    return placed(Tab::Files, Kind::File);
}

Shown shownOf(const QVector<Row>& rows, qint64 nowMs)
{
    Shown shown;
    for (const Row& row : rows) {
        if (row.hiddenMember || row.tray || (row.hasEnd && row.endMs <= nowMs)) {
            continue;
        }
        shown.ids.append(row.id);
        if (row.hasEnd && (!shown.hasNextEnd || row.endMs < shown.nextEndMs)) {
            shown.hasNextEnd = true;
            shown.nextEndMs = row.endMs;
        }
    }
    return shown;
}

QVector<Section> sectionsOf(const QVector<Item>& items, qint64 nowMs, const QTimeZone& zone)
{
    QVector<Unit> units;
    QHash<QByteArray, int> albums;
    for (const Item& item : items) {
        if (!item.album.isEmpty()) {
            const auto found = albums.constFind(item.album);
            if (found != albums.constEnd()) {
                units[found.value()].items.append(item);
                continue;
            }
            albums.insert(item.album, units.size());
        }
        Unit unit;
        unit.timeMs = item.timeMs;
        unit.items.append(item);
        units.append(unit);
    }

    const QDate today = dayOf(nowMs, zone);
    QVector<Section> sections;
    QHash<QDate, int> sectionOfDay;
    for (int u = units.size() - 1; u >= 0; --u) {
        QVector<Item> unitItems = units.at(u).items;
        // An album's items in their order; one alone is a unit of one.
        std::stable_sort(unitItems.begin(), unitItems.end(), [](const Item& a, const Item& b) {
            return a.albumIndex < b.albumIndex;
        });
        const QDate day = dayOf(units.at(u).timeMs, zone);
        int index = sectionOfDay.value(day, -1);
        if (index < 0) {
            Section section;
            section.day = day;
            section.mark = dayMarkOf(day, today);
            index = sections.size();
            sectionOfDay.insert(day, index);
            sections.append(section);
        }
        for (const Item& item : unitItems) {
            sections[index].ids.append(item.id);
        }
    }
    std::sort(sections.begin(), sections.end(),
              [](const Section& a, const Section& b) { return a.day > b.day; });
    return sections;
}

Standing standingOf(Kind kind, bool ours, Transfer transfer, bool unshown)
{
    Standing standing;
    standing.state = stateOf(ours, transfer, unshown);
    standing.marked = standing.state != State::Here;
    standing.tap = standing.marked ? Tap::Message : tapOf(kind);
    standing.inPlace = inPlaceOf(standing.state);
    return standing;
}

QVector<Place> placesOf(int count, bool newest)
{
    QVector<Place> places;
    if (count <= 0) {
        return places;
    }
    places.reserve(count);
    if (!newest || count < mosaicLeast) {
        const int lastRowStart = ((count - 1) / tileColumns) * tileColumns;
        for (int i = 0; i < count; ++i) {
            Place place;
            place.column = i % tileColumns;
            place.row = i / tileColumns;
            place.topStart = i == 0;
            place.topEnd = i == tileColumns - 1;
            place.bottomStart = i == lastRowStart;
            place.bottomEnd = i == count - 1 && count % tileColumns == 0;
            places.append(place);
        }
        return places;
    }
    Place big;
    big.big = true;
    big.span = 2;
    big.topStart = true;
    Place upper;
    upper.column = 2;
    upper.topEnd = true;
    Place lower;
    lower.column = 2;
    lower.row = 1;
    const int rest = count - mosaicLeast;
    if (rest == 0) {
        big.bottomStart = true;
        lower.bottomEnd = true;
    }
    places.append(big);
    places.append(upper);
    places.append(lower);
    // Under them three to a row; a last one that would leave a cell of its row empty takes two.
    const bool widen = rest % tileColumns == 2;
    const int lastRowStart = rest > 0 ? ((rest - 1) / tileColumns) * tileColumns : 0;
    for (int j = 0; j < rest; ++j) {
        const bool last = j == rest - 1;
        Place place;
        place.wide = widen && last;
        place.span = place.wide ? 2 : 1;
        place.column = j % tileColumns;
        place.row = 2 + j / tileColumns;
        place.bottomStart = j == lastRowStart;
        place.bottomEnd = last && (place.wide || rest % tileColumns == 0);
        places.append(place);
    }
    return places;
}

} // namespace ChatGallery
} // namespace Air
