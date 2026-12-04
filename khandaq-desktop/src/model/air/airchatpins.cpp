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

#include "airchatpins.h"

namespace Air {

namespace {
/** The pin with its author key in upper case, as every pin is kept. */
PinnedMessage normalized(const PinnedMessage& pin)
{
    return PinnedMessage{pin.timeMs, pin.authorKey.toUpper()};
}
} // namespace

PinnedMessage::PinnedMessage(qint64 timeMs_, const QString& authorKey_)
    : timeMs{timeMs_}
    , authorKey{authorKey_}
{
}

bool PinnedMessage::isPinned() const
{
    return timeMs >= 0;
}

bool PinnedMessage::operator==(const PinnedMessage& other) const
{
    return timeMs == other.timeMs && authorKey == other.authorKey;
}

QVector<PinnedMessage> ChatPins::list() const
{
    return pins;
}

int ChatPins::count() const
{
    return pins.size();
}

bool ChatPins::isEmpty() const
{
    return pins.isEmpty();
}

bool ChatPins::contains(const PinnedMessage& pinned) const
{
    return pins.contains(normalized(pinned));
}

PinnedMessage ChatPins::shown() const
{
    return shownAt < 0 ? PinnedMessage() : pins.at(shownAt);
}

int ChatPins::shownNumber() const
{
    return shownAt + 1;
}

void ChatPins::take(const QVector<PinnedMessage>& kept)
{
    const PinnedMessage before = shown();
    pins = joined(kept, PinnedMessage());
    shownAt = before.isPinned() ? pins.indexOf(before) : -1;
    if (shownAt < 0) {
        showLatest();
    }
}

void ChatPins::showLatest()
{
    shownAt = pins.size() - 1;
}

bool ChatPins::pin(const PinnedMessage& added)
{
    const PinnedMessage kept = normalized(added);
    if (!kept.isPinned() || pins.contains(kept)) {
        return false;
    }
    pins.append(kept);
    if (pins.size() > pinnedMessageLimit) {
        pins.remove(0, pins.size() - pinnedMessageLimit);
    }
    showLatest();
    return true;
}

PinnedMessage ChatPins::tap()
{
    const PinnedMessage tapped = shown();
    if (tapped.isPinned()) {
        shownAt = shownAt > 0 ? shownAt - 1 : pins.size() - 1;
    }
    return tapped;
}

bool ChatPins::unpinShown()
{
    if (shownAt < 0) {
        return false;
    }
    const int at = shownAt;
    pins.remove(at);
    shownAt = at > 0 ? at - 1 : pins.size() - 1;
    return true;
}

bool ChatPins::unpin(const PinnedMessage& gone)
{
    const int at = pins.indexOf(normalized(gone));
    if (at < 0) {
        return false;
    }
    pins.remove(at);
    if (at == shownAt) {
        showLatest();
    } else if (at < shownAt) {
        --shownAt;
    }
    return true;
}

QVector<PinnedMessage> ChatPins::joined(const QVector<PinnedMessage>& list,
                                        const PinnedMessage& oldSlot)
{
    QVector<PinnedMessage> kept;
    QVector<PinnedMessage> candidates = list;
    candidates.append(oldSlot);
    for (const PinnedMessage& candidate : candidates) {
        const PinnedMessage one = normalized(candidate);
        if (one.isPinned() && !kept.contains(one)) {
            kept.append(one);
        }
    }
    if (kept.size() > pinnedMessageLimit) {
        kept.remove(0, kept.size() - pinnedMessageLimit);
    }
    return kept;
}

PinnedMessage ChatPins::oldSlotOf(const QVector<PinnedMessage>& list)
{
    return list.isEmpty() ? PinnedMessage() : list.last();
}

} // namespace Air
