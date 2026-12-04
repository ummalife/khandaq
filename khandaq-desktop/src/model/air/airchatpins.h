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

/*
 * KHANDAQ (inbox #110, 04.12.2026): several pinned messages in a chat, as Telegram has them, the
 * same on the three clients (design/DESIGN.md, "Pinned messages"): the pins of a chat in the order
 * they were made, the one the plate over the log shows, and the one pin an earlier version reads.
 */

#pragma once

#include <QString>
#include <QVector>

namespace Air {

/**
 * KHANDAQ (wave 1, 30.11.2026): a message pinned in a conversation (spec-wave1 B, item 6), on
 * this device only: the time its history keeps for it and the key of its author, which find it in
 * the transcript again (findPinned).
 */
struct PinnedMessage
{
    PinnedMessage() = default;
    PinnedMessage(qint64 timeMs_, const QString& authorKey_);

    /** In milliseconds since 1970; -1 for none. */
    qint64 timeMs = -1;
    /** The public key of its author, in upper case. */
    QString authorKey;

    bool isPinned() const;
    bool operator==(const PinnedMessage& other) const;
};

/** The most pins a chat keeps: one more takes the place of the pin made earliest. */
constexpr int pinnedMessageLimit = 100;

/**
 * The pins of one chat, numbered in the order they were made (1 the earliest, count() the latest),
 * and the one the plate over the log shows. No pin is there twice, none lacks a time, and the
 * author keys are in upper case.
 */
class ChatPins
{
public:
    /** The pins, the earliest first. */
    QVector<PinnedMessage> list() const;
    int count() const;
    bool isEmpty() const;
    bool contains(const PinnedMessage& pinned) const;
    /** The pin the plate shows; isPinned false when there is none. */
    PinnedMessage shown() const;
    /** The number of the pin the plate shows, from 1; 0 when there is none. */
    int shownNumber() const;

    /**
     * Takes the pins kept for the chat (the store), in their order. The plate keeps its pin when
     * it is among them, and shows the latest when it is not.
     */
    void take(const QVector<PinnedMessage>& kept);
    /** The plate shows the latest pin, as when the chat opens. */
    void showLatest();

    /**
     * Pin: the message joins the pins after the others, and the plate shows it. Past
     * pinnedMessageLimit the pin made earliest goes. False, and nothing changed, for a pin
     * without a time or one already there.
     */
    bool pin(const PinnedMessage& added);
    /**
     * A tap on the plate: the pin it showed, whose message the log shows then; the plate moves on
     * to the pin before it, and after the earliest to the latest. None when there is no pin.
     */
    PinnedMessage tap();
    /**
     * The cross of the plate: the pin it shows goes, and the plate shows the pin before it (the
     * latest, when it was the earliest). False when there is no pin.
     */
    bool unpinShown();
    /**
     * Unpin in the menu of a message, or its message deleted: its pin goes. The plate keeps the
     * pin it showed, or shows the latest when it showed that one. False when it was not pinned.
     */
    bool unpin(const PinnedMessage& gone);

    /**
     * The pins of a chat as the store keeps them: the list in the order they were made, and the
     * one pin an earlier version of the app reads (the old slot). A pin there that the list does
     * not hold, made by an earlier version after a downgrade, joins the list as the latest. Pins
     * without a time and pins there twice are dropped, and past pinnedMessageLimit the earliest.
     */
    static QVector<PinnedMessage> joined(const QVector<PinnedMessage>& list,
                                         const PinnedMessage& oldSlot);
    /** What the old slot keeps for list: its latest pin; none for an empty list. */
    static PinnedMessage oldSlotOf(const QVector<PinnedMessage>& list);

private:
    QVector<PinnedMessage> pins;
    /** The index of the pin the plate shows; -1 when there is none. */
    int shownAt = -1;
};

} // namespace Air
