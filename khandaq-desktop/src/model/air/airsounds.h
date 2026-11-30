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

#include <QString>
#include <QStringList>
#include <QtGlobal>

/**
 * KHANDAQ (sounds, 29.11.2026): which of the sounds of docs/SOUNDS.md plays now, if any, apart from
 * any widget. The main window tells what happened and how things stand (Facts), soundFor answers
 * by the rules of the contract, and the tests check every rule without a sound card.
 *
 * KHANDAQ (sounds v2, 30.11.2026): and in which set (rules 9 and 15), and whether what came shows
 * at all: a chat is muted for a time or for good (rule 11); and a chat's own sound (rule 10).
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

/**
 * muted_until of a chat muted for good (FOREVER, the largest 32-bit value): this and anything above
 * it mutes at any time (docs/SOUNDS.md, rule 11). 0 is not muted.
 */
constexpr qint64 mutedForever = 2147483647;

/** A time picked in Until a date and time further ahead than this, in seconds, is Forever. */
constexpr qint64 pickedTimeLimit = 365 * 86400;

/** The fixed choices of Mute notifications (rule 11). */
enum class MuteFor
{
    Hour,
    EightHours,
    TwelveHours,
    Day,
    ThreeDays,
    Forever,
};

/**
 * Whether a chat whose muted_until is mutedUntil is muted at now, both in seconds since 1970: while
 * now is before it, and at any now from mutedForever up. Nothing runs when a time runs out: the
 * chat is heard again because every decision reads the field with the clock of the moment.
 */
bool mutedAt(qint64 mutedUntil, qint64 now);

/** muted_until for a choice of the menu made at now: now and its hours or days, or mutedForever. */
qint64 mutedUntilFor(MuteFor choice, qint64 now);

/**
 * muted_until for a time picked at now in Until a date and time: 0 when it is not later than now
 * (refused: "Pick a time later than now"), mutedForever when it is more than pickedTimeLimit ahead,
 * else the time itself.
 */
qint64 mutedUntilPicked(qint64 picked, qint64 now);

/** The set of chat sounds a device starts with, and the one an id it does not know plays as. */
constexpr char defaultSet[] = "drops";

/**
 * The sets of chat sounds, in the order Settings, Sounds lists them (docs/SOUNDS.md, "Sound
 * sets"): drops, clicks, wood, paper, bubbles. A set gives message_in, message_out and the
 * notification; the call sounds are the same in every set.
 */
QStringList sets();

/** id when it names a set of sets(), else defaultSet: a set of a newer version plays as Drops. */
QString knownSet(const QString& id);

/** A chat's own sound that is no set: No sound, the same as Turn off sound (rule 10). */
constexpr char noSound[] = "none";
/** Vibrate only, which Android keeps (rule 12): the desktop does not vibrate, so it is No sound. */
constexpr char vibrateOnly[] = "vibrate";

/** A chat's own sound plays nothing: No sound, or Vibrate only. */
bool silentChat(const QString& chatSound);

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
    /**
     * KHANDAQ (sounds v2, 30.11.2026): the muted_until of its chat, in seconds since 1970 (rule
     * 11): 0 not muted, mutedForever and over for good. In a group, the later of the group's and
     * that of the member who wrote.
     */
    qint64 mutedUntil = 0;
    /** The clock of the moment, in seconds since 1970, that mutedUntil is read with. */
    qint64 now = 0;
    /** It mentions us: that breaks the mute of a group, for a time or for good. */
    bool mentioned = false;
    /** Its chat is Khandaq Community, whose mute a mention does not break. */
    bool community = false;
    /**
     * The settings let it show a notification: Only when someone mentions you may hold one of a
     * group back. A mute holds it back on its own (Decision::show).
     */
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
    /** Sounds, Sound set (soundSet): the set id as stored, known or not (rule 9). */
    QString soundSet;
    /**
     * KHANDAQ (sounds v2, 30.11.2026): its chat's own sound (rule 10), as stored: "" Default, a set
     * id (the notification only, known or not), noSound or vibrateOnly. A group's own, not that
     * of the member who wrote.
     */
    QString chatSound;
};

/** What soundFor decides. */
struct Decision
{
    /**
     * Event::Arrived: it shows, as the popup notification or the band, with the taskbar's alert:
     * the settings let it (Facts::notified), its chat is not the one in front and it is not muted
     * (rules 11 and 15). A muted chat's message still counts as unread; that is the caller's.
     */
    bool show = false;
    /** The sound that plays, or Sound::None. */
    Sound sound = Sound::None;
    /**
     * The set whose file plays it, a set of sets() (IAudioSink::getSound): for message_in,
     * message_out and the notification; empty for a call sound and for none. The notification's is
     * the chat's own set when it has one.
     */
    QString set;

    /** It counts for the burst clock of rule 4: message_in or the notification plays. */
    bool movesBurstClock() const;
};

/**
 * The sound that plays for facts, or Sound::None, and its set, and whether what came shows. A call
 * sound always plays: Busy, the settings and the chat sounds do not hold it back. message_in and
 * notification never play for what is ours, fetched, muted or no message, nor during a call; one
 * of them plays at most once per chatSoundGapMs. message_in plays in the chat in front,
 * notification anywhere else, with the notification. Sounds in chat governs message_in and
 * message_out. A chat sound plays in the set of Sound set (knownSet). A chat is muted at
 * Facts::now by its Facts::mutedUntil (mutedAt), unless the message mentions us outside Khandaq
 * Community; a muted chat shows nothing and sounds nothing, so it does not move the burst clock.
 * A chat's own set gives its notification; No sound shows it without one and plays no message_in.
 */
Decision soundFor(const Facts& facts);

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
