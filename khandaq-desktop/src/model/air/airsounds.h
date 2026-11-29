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

#include <QtGlobal>

/**
 * KHANDAQ (sounds, 29.11.2026): which of the sounds of docs/SOUNDS.md plays now, if any, apart from
 * any widget. The main window tells what happened and how things stand (Facts), soundFor answers
 * by the rules of the contract, and the tests check every rule without a sound card.
 */
namespace Air {
namespace Sounds {

/** The sounds of docs/SOUNDS.md, and none. */
enum class Sound
{
    None,
    MessageIn,
    MessageOut,
    Notification,
    CallIncoming,
    CallWaiting,
    CallOutgoing,
    CallConnected,
    CallEnded,
};

/** What happened. */
enum class Event
{
    /** Something came from someone: what Kind says. */
    Arrived,
    /** The person sent from this device: one send, however many texts or files it took. */
    Sent,
    /** A call of someone else rings here. */
    CallRings,
    /** Our call rings on the other side. */
    CallDials,
    /** A call connected, ours or theirs. */
    CallConnected,
    /** A call ended: answered or not, declined, cancelled or failed (Facts::connected, outgoing). */
    CallEnded,
};

/** What came (Event::Arrived). */
enum class Kind
{
    /** A text, a file or a voice note of a chat. */
    Message,
    /** A contact request, an invitation to a group or a member's offer of a contact: no chat. */
    Request,
    /** The notice of a call that rings: its ringtone is its sound. */
    Call,
    /** A line of the chat itself: someone joined, left or took another name. */
    SystemLine,
    Edit,
    Reaction,
    Deletion,
};

/** At most one message_in or notification per this long, across all chats (rule 4). */
constexpr qint64 chatSoundGapMs = 1500;

/**
 * A text of a contact written at least this long before their connection to us came up waited in
 * their queue for us (waitedInQueue). Clocks a little apart cannot make a new text look queued.
 */
constexpr qint64 queuedBeforeMs = 60 * 1000;

/**
 * A queue goes out within this long of the connection coming up: Android sends a text again every
 * 30 s until its receipt comes. A text later than that is new, whatever its stamp says, so a clock
 * that is far behind silences no more than the first minutes of a connection.
 */
constexpr qint64 queueFlushMs = 2 * 60 * 1000;

/** How things stand when something happens. */
struct Facts
{
    Event event = Event::Arrived;
    Kind kind = Kind::Message;
    /** Ours: sent by this profile, from this device or another, back from a relay or a sync. */
    bool own = false;
    /** Fetched rather than new: a group's history sync, a relay's backlog, a contact's queue. */
    bool backlog = false;
    /** Its chat is open and visible in the active window; for a request, the window is active. */
    bool inFront = false;
    /** Its chat is muted (in a group: the group, or the member who wrote). */
    bool muted = false;
    /** It shows a notification: Only when someone mentions you may hold one of a group back. */
    bool notified = false;
    /**
     * A call goes on: one that rings, here or on the other side, or one that is connected. For
     * CallRings: another call is connected.
     */
    bool inCall = false;
    /** CallEnded: the call had connected. */
    bool connected = false;
    /** CallEnded: it was our call. */
    bool outgoing = false;
    /** Our status is Busy. */
    bool busy = false;
    /** Settings, Notifications: Notify about new messages, the switch the sound rows depend on. */
    bool notifyOn = true;
    /** Sound (notifySound): every chat sound. */
    bool notifySound = true;
    /** Sound while Busy (busySound). */
    bool busySound = false;
    /** Sounds in chat (inChatSounds): message_in and message_out. */
    bool inChatSounds = true;
    /** Since the last message_in or notification, in ms; negative before the first. */
    qint64 sinceChatSoundMs = -1;
};

/**
 * The sound that plays for facts, or Sound::None. A call sound always plays: Busy, the settings
 * and the chat sounds do not hold it back. message_in and notification never play for what is
 * ours, fetched, muted or no message, nor during a call; one of them plays at most once per
 * chatSoundGapMs. message_in plays in the chat in front, notification anywhere else, with the
 * notification. Sounds in chat governs message_in and message_out.
 */
Sound soundFor(const Facts& facts);

/**
 * Whether a text of a contact that came at arrivedAtMs waited in their queue until we were
 * connected (Facts::backlog): it was written at writtenAtMs (the stamp of its msgV3 trailer) at
 * least queuedBeforeMs before their connection to us came up at connectedAtMs, and came within
 * queueFlushMs of it. All three are ms since 1970, the stamp by their clock and the rest by ours.
 * A text with no stamp, or without a connection seen, is new (0 for either).
 */
bool waitedInQueue(qint64 writtenAtMs, qint64 connectedAtMs, qint64 arrivedAtMs);

} // namespace Sounds
} // namespace Air
