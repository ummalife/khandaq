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

#include "airsounds.h"

namespace Air {
namespace Sounds {

namespace {

/**
 * Rule 6: every chat sound keeps to Notify about new messages and Sound, and while Busy to Sound
 * while Busy, as the notification sound did before.
 */
bool chatSoundsAllowed(const Facts& facts)
{
    return facts.notifyOn && facts.notifySound && (!facts.busy || facts.busySound);
}

/** Less than gapMs since; sinceMs is negative before the first. */
bool within(qint64 sinceMs, qint64 gapMs)
{
    return sinceMs >= 0 && sinceMs < gapMs;
}

/**
 * Rule 11: muted at the moment of facts. A mention of us breaks the mute of a group, for a time or
 * for good, as it does on the phones; not in Khandaq Community, where strangers write
 * (KhandaqCommunity.mentionBreaksMute).
 */
bool mutedNow(const Facts& facts)
{
    return mutedAt(facts.mutedUntil, facts.now) && !(facts.mentioned && !facts.community);
}

Sound arrivedSound(const Facts& facts, bool muted)
{
    // Rule 1: nothing of ours, nothing fetched, and of what is no message only a request sounds;
    // the notice of a call has its ringtone.
    if (facts.own || facts.backlog || muted
        || (facts.kind != Kind::Message && facts.kind != Kind::Request)) {
        return Sound::None;
    }
    // Rule 6: silence during a call, and the settings.
    if (facts.inCall || !chatSoundsAllowed(facts)) {
        return Sound::None;
    }
    // Rule 4: one per burst, across all chats.
    if (within(facts.sinceChatSoundMs, chatSoundGapMs)) {
        return Sound::None;
    }
    // Rule 10: No sound, the notification without one and no message_in. It does not count for
    // the burst either, as nothing plays.
    if (silentChat(facts.chatSound)) {
        return Sound::None;
    }
    if (facts.inFront) {
        // A request has no chat to read it in, and the window in front says it (rule 1).
        if (facts.kind == Kind::Request || !facts.inChatSounds) {
            return Sound::None;
        }
        return Sound::MessageIn;
    }
    // Rule 3: with the notification, so never for one held back.
    return facts.notified ? Sound::Notification : Sound::None;
}

Sound sentSound(const Facts& facts)
{
    // Rules 2, 6 and 7, and no throttle (rule 4): every send is meant. A Send of a picture and its
    // words is one send already (GenericChatForm::personSent).
    if (facts.inCall || !chatSoundsAllowed(facts) || !facts.inChatSounds) {
        return Sound::None;
    }
    return Sound::MessageOut;
}

Sound callSound(const Facts& facts)
{
    switch (facts.event) {
    case Event::Arrived:
    case Event::Sent:
        break;
    // Rule 5: the call sounds keep to no setting.
    case Event::CallRings:
        return facts.inCall ? Sound::CallWaiting : Sound::CallIncoming;
    case Event::CallDials:
        return Sound::CallOutgoing;
    case Event::CallConnected:
        return Sound::CallConnected;
    case Event::CallEnded:
        // Not for a call of theirs that we missed or declined.
        return facts.connected || facts.outgoing ? Sound::CallEnded : Sound::None;
    }
    return Sound::None;
}

} // namespace

bool mutedAt(qint64 mutedUntil, qint64 now)
{
    return mutedUntil >= mutedForever || now < mutedUntil;
}

qint64 mutedUntilFor(MuteFor choice, qint64 now)
{
    switch (choice) {
    case MuteFor::Hour:
        return now + 3600;
    case MuteFor::EightHours:
        return now + 28800;
    case MuteFor::TwelveHours:
        return now + 43200;
    case MuteFor::Day:
        return now + 86400;
    case MuteFor::ThreeDays:
        return now + 259200;
    case MuteFor::Forever:
        break;
    }
    return mutedForever;
}

qint64 mutedUntilPicked(qint64 picked, qint64 now)
{
    if (picked <= now) {
        return 0;
    }
    return picked - now > pickedTimeLimit ? mutedForever : picked;
}

QStringList sets()
{
    return {QString::fromLatin1(defaultSet), QStringLiteral("clicks"), QStringLiteral("wood"),
            QStringLiteral("paper"), QStringLiteral("bubbles")};
}

QString knownSet(const QString& id)
{
    return sets().contains(id) ? id : QString::fromLatin1(defaultSet);
}

bool silentChat(const QString& chatSound)
{
    return chatSound == QLatin1String(noSound) || chatSound == QLatin1String(vibrateOnly);
}

bool Decision::movesBurstClock() const
{
    return sound == Sound::MessageIn || sound == Sound::Notification;
}

Decision soundFor(const Facts& facts)
{
    Decision decision;
    switch (facts.event) {
    case Event::Arrived: {
        const bool muted = mutedNow(facts);
        decision.show = facts.notified && !facts.inFront && !muted;
        decision.sound = arrivedSound(facts, muted);
        break;
    }
    case Event::Sent:
        decision.sound = sentSound(facts);
        break;
    case Event::CallRings:
    case Event::CallDials:
    case Event::CallConnected:
    case Event::CallEnded:
        decision.sound = callSound(facts);
        return decision;
    }
    // Rule 9: the rules above say when a chat sound plays, the set which file. Rule 10: a chat's
    // own set gives its notification only; message_in and message_out keep the global one.
    if (decision.sound == Sound::Notification && !facts.chatSound.isEmpty()) {
        decision.set = knownSet(facts.chatSound);
    } else if (decision.sound != Sound::None) {
        decision.set = knownSet(facts.soundSet);
    }
    return decision;
}

bool waitedInQueue(qint64 writtenAtMs, qint64 connectedAtMs, qint64 arrivedAtMs)
{
    if (writtenAtMs <= 0 || connectedAtMs <= 0 || arrivedAtMs - connectedAtMs > queueFlushMs) {
        return false;
    }
    return connectedAtMs - writtenAtMs >= queuedBeforeMs;
}

} // namespace Sounds
} // namespace Air
