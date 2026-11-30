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

#include "src/model/air/airsounds.h"

#include <QtTest/QtTest>

using Air::Sounds::Event;
using Air::Sounds::Facts;
using Air::Sounds::Kind;
using Air::Sounds::mutedForever;
using Air::Sounds::MuteFor;
using Air::Sounds::Sound;
using Air::Sounds::soundFor;

Q_DECLARE_METATYPE(Kind)
Q_DECLARE_METATYPE(MuteFor)

namespace Air {
namespace Sounds {
/** The name a failed comparison prints (QTest finds it next to the type). */
inline char* toString(const Sound& sound)
{
    switch (sound) {
    case Sound::None:
        return qstrdup("None");
    case Sound::MessageIn:
        return qstrdup("MessageIn");
    case Sound::MessageOut:
        return qstrdup("MessageOut");
    case Sound::Notification:
        return qstrdup("Notification");
    case Sound::CallIncoming:
        return qstrdup("CallIncoming");
    case Sound::CallWaiting:
        return qstrdup("CallWaiting");
    case Sound::CallOutgoing:
        return qstrdup("CallOutgoing");
    case Sound::CallConnected:
        return qstrdup("CallConnected");
    case Sound::CallEnded:
        return qstrdup("CallEnded");
    }
    return qstrdup("?");
}
} // namespace Sounds
} // namespace Air

namespace {
/** A message of someone else in the chat that is open in the active window, nothing else on. */
Facts inFront()
{
    Facts facts;
    facts.event = Event::Arrived;
    facts.kind = Kind::Message;
    facts.inFront = true;
    facts.notified = true;
    return facts;
}

/** The same message in a chat that is not in front: it shows a notification. */
Facts elsewhere()
{
    Facts facts = inFront();
    facts.inFront = false;
    return facts;
}

Facts sent()
{
    Facts facts;
    facts.event = Event::Sent;
    return facts;
}

Facts call(Event event)
{
    Facts facts;
    facts.event = event;
    return facts;
}

/** Every setting and state that holds a chat sound back, at once. */
Facts allHeldBack(Facts facts)
{
    facts.mutedUntil = mutedForever;
    facts.busy = true;
    facts.busySound = false;
    facts.notifyOn = false;
    facts.notifySound = false;
    facts.inChatSounds = false;
    facts.notified = false;
    facts.sinceChatSoundMs = 0;
    return facts;
}
} // namespace

class TestAirSounds : public QObject
{
    Q_OBJECT
private slots:
    void messageInPlaysInTheChatInFront();
    void notificationPlaysAnywhereElse();
    void neverBothForOneMessage();
    void ownMessagesAreSilent();
    void backlogIsSilent();
    void onlyMessagesAndRequestsSound_data();
    void onlyMessagesAndRequestsSound();
    void mutedChatIsSilent();
    void heldBackNotificationIsSilent();
    void requestSoundsOnlyBehind();
    void messageOutPlaysOnEverySend();
    void messageOutPlaysInAMutedChat();
    void messageOutIsNotThrottled();
    void burstsPlayOneChatSound();
    void burstGapIsAcrossAllChats();
    void noChatSoundDuringACall();
    void chatSoundsObeySound();
    void chatSoundsObeyNotify();
    void chatSoundsObeyBusy();
    void soundsInChatGovernsInAndOut();
    void soundsInChatLeavesTheNotification();
    void incomingCallRings();
    void callWaitingRingsDuringACall();
    void outgoingCallRingsBack();
    void connectedCallChimes();
    void endedCallChimesWhenConnected();
    void declinedOutgoingCallChimes();
    void missedIncomingCallIsSilent();
    void callSoundsKeepToNoSetting();
    void queuedTextWaitedBeforeTheConnection();
    void newTextIsNotQueued();
    void textWithoutStampIsNew();
    void lateTextIsNew();
    // Version 2 (30.11.2026): the sets (rules 9 and 15).
    void theSetsAreFiveInTheirOrder();
    void anUnknownOrEmptySetIsDrops();
    void eachChatSoundPlaysInTheChosenSet();
    void anUnknownSetPlaysAsDrops();
    void callSoundsHaveNoSet();
    void silenceHasNoSet();
    void onlyMessageInAndTheNotificationMoveTheBurstClock();
    // Version 2 (30.11.2026): muted_until (rules 11 and 15).
    void notMutedShows();
    void mutedForATimeHoldsEverythingBack();
    void theMuteEndsAtItsTime();
    void foreverMutesAtAnyTime_data();
    void foreverMutesAtAnyTime();
    void aMentionBreaksAMute_data();
    void aMentionBreaksAMute();
    void aMentionDoesNotBreakTheMuteOfKhandaqCommunity();
    void aMutedChatDoesNotMoveTheBurstClock();
    void showKeepsToTheSettingsAndTheChatInFront();
    void theFixedTimesAddTheirSeconds_data();
    void theFixedTimesAddTheirSeconds();
    void aPickedTimeNotLaterThanNowIsRefused();
    void aPickedTimeMoreThanAYearAheadIsForever();
    // Version 2 (30.11.2026): a chat's own sound (rule 10).
    void aChatsOwnSetGivesItsNotificationOnly();
    void defaultIsTheSetOfTheSettings();
    void aChatsUnknownSetIsDrops();
    void noSoundShowsWithoutASound_data();
    void noSoundShowsWithoutASound();
};

void TestAirSounds::messageInPlaysInTheChatInFront()
{
    QCOMPARE(soundFor(inFront()).sound, Sound::MessageIn);
}

void TestAirSounds::notificationPlaysAnywhereElse()
{
    QCOMPARE(soundFor(elsewhere()).sound, Sound::Notification);
}

void TestAirSounds::neverBothForOneMessage()
{
    // In front a message never makes the notification sound, even when it would notify.
    Facts facts = inFront();
    facts.notified = true;
    QCOMPARE(soundFor(facts).sound, Sound::MessageIn);
    facts.inChatSounds = false;
    QCOMPARE(soundFor(facts).sound, Sound::None);
}

void TestAirSounds::ownMessagesAreSilent()
{
    // Ours from another device, or back from a relay or a sync.
    Facts front = inFront();
    front.own = true;
    QCOMPARE(soundFor(front).sound, Sound::None);
    Facts behind = elsewhere();
    behind.own = true;
    QCOMPARE(soundFor(behind).sound, Sound::None);
}

void TestAirSounds::backlogIsSilent()
{
    // A group's history sync, a relay's backlog, a contact's queue.
    Facts front = inFront();
    front.backlog = true;
    QCOMPARE(soundFor(front).sound, Sound::None);
    Facts behind = elsewhere();
    behind.backlog = true;
    QCOMPARE(soundFor(behind).sound, Sound::None);
}

void TestAirSounds::onlyMessagesAndRequestsSound_data()
{
    QTest::addColumn<Kind>("kind");
    QTest::newRow("system line") << Kind::SystemLine;
    QTest::newRow("edit") << Kind::Edit;
    QTest::newRow("reaction") << Kind::Reaction;
    QTest::newRow("deletion") << Kind::Deletion;
    // The notice of a ringing call: its ringtone is its sound.
    QTest::newRow("call") << Kind::Call;
}

void TestAirSounds::onlyMessagesAndRequestsSound()
{
    QFETCH(Kind, kind);
    Facts front = inFront();
    front.kind = kind;
    QCOMPARE(soundFor(front).sound, Sound::None);
    Facts behind = elsewhere();
    behind.kind = kind;
    QCOMPARE(soundFor(behind).sound, Sound::None);
}

void TestAirSounds::mutedChatIsSilent()
{
    Facts front = inFront();
    front.mutedUntil = mutedForever;
    QCOMPARE(soundFor(front).sound, Sound::None);
    // Muted counts whether or not the caller also held the notification back.
    Facts behind = elsewhere();
    behind.mutedUntil = mutedForever;
    QCOMPARE(soundFor(behind).sound, Sound::None);
}

void TestAirSounds::heldBackNotificationIsSilent()
{
    // Only when someone mentions you: another message of a group is counted without a sound.
    Facts behind = elsewhere();
    behind.notified = false;
    QCOMPARE(soundFor(behind).sound, Sound::None);
    // In the open chat it is read where it lands.
    Facts front = inFront();
    front.notified = false;
    QCOMPARE(soundFor(front).sound, Sound::MessageIn);
}

void TestAirSounds::requestSoundsOnlyBehind()
{
    // A contact request, an invitation, a member's offer of a contact: no chat to be in front.
    Facts front = inFront();
    front.kind = Kind::Request;
    QCOMPARE(soundFor(front).sound, Sound::None);
    Facts behind = elsewhere();
    behind.kind = Kind::Request;
    QCOMPARE(soundFor(behind).sound, Sound::Notification);
}

void TestAirSounds::messageOutPlaysOnEverySend()
{
    QCOMPARE(soundFor(sent()).sound, Sound::MessageOut);
}

void TestAirSounds::messageOutPlaysInAMutedChat()
{
    // Mute is about what comes in.
    Facts facts = sent();
    facts.mutedUntil = mutedForever;
    QCOMPARE(soundFor(facts).sound, Sound::MessageOut);
}

void TestAirSounds::messageOutIsNotThrottled()
{
    // A chat sound a moment ago does not hold a send back.
    Facts facts = sent();
    facts.sinceChatSoundMs = 0;
    QCOMPARE(soundFor(facts).sound, Sound::MessageOut);
}

void TestAirSounds::burstsPlayOneChatSound()
{
    for (const Facts& base : {inFront(), elsewhere()}) {
        Facts facts = base;
        facts.sinceChatSoundMs = 0;
        QCOMPARE(soundFor(facts).sound, Sound::None);
        facts.sinceChatSoundMs = Air::Sounds::chatSoundGapMs - 1;
        QCOMPARE(soundFor(facts).sound, Sound::None);
        facts.sinceChatSoundMs = Air::Sounds::chatSoundGapMs;
        QVERIFY(soundFor(facts).sound != Sound::None);
        // Before the first chat sound.
        facts.sinceChatSoundMs = -1;
        QVERIFY(soundFor(facts).sound != Sound::None);
    }
    QCOMPARE(Air::Sounds::chatSoundGapMs, static_cast<qint64>(1500));
}

void TestAirSounds::burstGapIsAcrossAllChats()
{
    // The time is that of the last message_in or notification, whichever chat it was: a
    // notification a moment ago holds a message_in back, and the other way round.
    Facts front = inFront();
    front.sinceChatSoundMs = 200;
    QCOMPARE(soundFor(front).sound, Sound::None);
    Facts behind = elsewhere();
    behind.sinceChatSoundMs = 200;
    QCOMPARE(soundFor(behind).sound, Sound::None);
}

void TestAirSounds::noChatSoundDuringACall()
{
    for (Facts facts : {inFront(), elsewhere(), sent()}) {
        facts.inCall = true;
        QCOMPARE(soundFor(facts).sound, Sound::None);
    }
}

void TestAirSounds::chatSoundsObeySound()
{
    for (Facts facts : {inFront(), elsewhere(), sent()}) {
        facts.notifySound = false;
        QCOMPARE(soundFor(facts).sound, Sound::None);
    }
}

void TestAirSounds::chatSoundsObeyNotify()
{
    // Sound is a row under Notify about new messages, off with it.
    for (Facts facts : {inFront(), elsewhere(), sent()}) {
        facts.notifyOn = false;
        QCOMPARE(soundFor(facts).sound, Sound::None);
    }
}

void TestAirSounds::chatSoundsObeyBusy()
{
    for (const Facts& base : {inFront(), elsewhere(), sent()}) {
        Facts facts = base;
        facts.busy = true;
        facts.busySound = false;
        QCOMPARE(soundFor(facts).sound, Sound::None);
        facts.busySound = true;
        QCOMPARE(soundFor(facts).sound, soundFor(base).sound);
        // Sound while Busy plays nothing while we are not Busy.
        facts.busy = false;
        QCOMPARE(soundFor(facts).sound, soundFor(base).sound);
    }
}

void TestAirSounds::soundsInChatGovernsInAndOut()
{
    Facts front = inFront();
    front.inChatSounds = false;
    QCOMPARE(soundFor(front).sound, Sound::None);
    Facts out = sent();
    out.inChatSounds = false;
    QCOMPARE(soundFor(out).sound, Sound::None);
}

void TestAirSounds::soundsInChatLeavesTheNotification()
{
    Facts behind = elsewhere();
    behind.inChatSounds = false;
    QCOMPARE(soundFor(behind).sound, Sound::Notification);
}

void TestAirSounds::incomingCallRings()
{
    QCOMPARE(soundFor(call(Event::CallRings)).sound, Sound::CallIncoming);
}

void TestAirSounds::callWaitingRingsDuringACall()
{
    Facts facts = call(Event::CallRings);
    facts.inCall = true;
    QCOMPARE(soundFor(facts).sound, Sound::CallWaiting);
}

void TestAirSounds::outgoingCallRingsBack()
{
    QCOMPARE(soundFor(call(Event::CallDials)).sound, Sound::CallOutgoing);
    // Another call that goes on does not change the ringback.
    Facts facts = call(Event::CallDials);
    facts.inCall = true;
    QCOMPARE(soundFor(facts).sound, Sound::CallOutgoing);
}

void TestAirSounds::connectedCallChimes()
{
    QCOMPARE(soundFor(call(Event::CallConnected)).sound, Sound::CallConnected);
}

void TestAirSounds::endedCallChimesWhenConnected()
{
    // Either side hangs up, whoever called.
    Facts facts = call(Event::CallEnded);
    facts.connected = true;
    facts.outgoing = false;
    QCOMPARE(soundFor(facts).sound, Sound::CallEnded);
    facts.outgoing = true;
    QCOMPARE(soundFor(facts).sound, Sound::CallEnded);
}

void TestAirSounds::declinedOutgoingCallChimes()
{
    // Our call declined, cancelled or failed before it connected.
    Facts facts = call(Event::CallEnded);
    facts.connected = false;
    facts.outgoing = true;
    QCOMPARE(soundFor(facts).sound, Sound::CallEnded);
}

void TestAirSounds::missedIncomingCallIsSilent()
{
    // Their call that we missed or declined.
    Facts facts = call(Event::CallEnded);
    facts.connected = false;
    facts.outgoing = false;
    QCOMPARE(soundFor(facts).sound, Sound::None);
}

void TestAirSounds::callSoundsKeepToNoSetting()
{
    QCOMPARE(soundFor(allHeldBack(call(Event::CallRings))).sound, Sound::CallIncoming);
    QCOMPARE(soundFor(allHeldBack(call(Event::CallDials))).sound, Sound::CallOutgoing);
    QCOMPARE(soundFor(allHeldBack(call(Event::CallConnected))).sound, Sound::CallConnected);
    Facts ended = allHeldBack(call(Event::CallEnded));
    ended.connected = true;
    QCOMPARE(soundFor(ended).sound, Sound::CallEnded);
    // What holds a call sound back holds every chat sound back.
    QCOMPARE(soundFor(allHeldBack(inFront())).sound, Sound::None);
    QCOMPARE(soundFor(allHeldBack(elsewhere())).sound, Sound::None);
    QCOMPARE(soundFor(allHeldBack(sent())).sound, Sound::None);
}

void TestAirSounds::queuedTextWaitedBeforeTheConnection()
{
    const qint64 connectedAt = 1700000000000;
    const qint64 arrived = connectedAt + 5000;
    QVERIFY(Air::Sounds::waitedInQueue(connectedAt - Air::Sounds::queuedBeforeMs, connectedAt,
                                       arrived));
    QVERIFY(Air::Sounds::waitedInQueue(connectedAt - 3600 * 1000, connectedAt, arrived));
    // Android sends it again every 30 s until the receipt comes.
    QVERIFY(Air::Sounds::waitedInQueue(connectedAt - 3600 * 1000, connectedAt,
                                       connectedAt + Air::Sounds::queueFlushMs));
}

void TestAirSounds::newTextIsNotQueued()
{
    const qint64 connectedAt = 1700000000000;
    const qint64 arrived = connectedAt + 5000;
    // Written after the connection came up, or a moment before it, by a clock a little behind.
    QVERIFY(!Air::Sounds::waitedInQueue(arrived, connectedAt, arrived));
    QVERIFY(!Air::Sounds::waitedInQueue(connectedAt + 1000, connectedAt, arrived));
    QVERIFY(!Air::Sounds::waitedInQueue(connectedAt - Air::Sounds::queuedBeforeMs + 1, connectedAt,
                                        arrived));
}

void TestAirSounds::textWithoutStampIsNew()
{
    const qint64 connectedAt = 1700000000000;
    // No msgV3 trailer (an old client), or no connection seen.
    QVERIFY(!Air::Sounds::waitedInQueue(0, connectedAt, connectedAt + 5000));
    QVERIFY(!Air::Sounds::waitedInQueue(connectedAt - 3600 * 1000, 0, connectedAt + 5000));
}

void TestAirSounds::lateTextIsNew()
{
    // Long after the queue went out: a clock far behind silences no more than the first minutes.
    const qint64 connectedAt = 1700000000000;
    QVERIFY(!Air::Sounds::waitedInQueue(connectedAt - 3600 * 1000, connectedAt,
                                        connectedAt + Air::Sounds::queueFlushMs + 1));
}

void TestAirSounds::theSetsAreFiveInTheirOrder()
{
    // docs/SOUNDS.md, "Sound sets": the order Settings, Sounds lists them in.
    QCOMPARE(Air::Sounds::sets(),
             QStringList({QStringLiteral("drops"), QStringLiteral("clicks"), QStringLiteral("wood"),
                          QStringLiteral("paper"), QStringLiteral("bubbles")}));
    QCOMPARE(QString::fromLatin1(Air::Sounds::defaultSet), QStringLiteral("drops"));
}

void TestAirSounds::anUnknownOrEmptySetIsDrops()
{
    for (const QString& set : Air::Sounds::sets()) {
        QCOMPARE(Air::Sounds::knownSet(set), set);
    }
    // A set of a newer version, a stored id that is not one, and none stored.
    QCOMPARE(Air::Sounds::knownSet(QStringLiteral("glass")), QStringLiteral("drops"));
    QCOMPARE(Air::Sounds::knownSet(QStringLiteral("Wood")), QStringLiteral("drops"));
    QCOMPARE(Air::Sounds::knownSet(QString()), QStringLiteral("drops"));
}

void TestAirSounds::eachChatSoundPlaysInTheChosenSet()
{
    for (const QString& set : Air::Sounds::sets()) {
        for (Facts facts : {inFront(), elsewhere(), sent()}) {
            facts.soundSet = set;
            const Air::Sounds::Decision decision = soundFor(facts);
            QVERIFY(decision.sound != Sound::None);
            QCOMPARE(decision.set, set);
        }
    }
}

void TestAirSounds::anUnknownSetPlaysAsDrops()
{
    for (const QString& stored : {QStringLiteral("glass"), QString()}) {
        for (Facts facts : {inFront(), elsewhere(), sent()}) {
            facts.soundSet = stored;
            QCOMPARE(soundFor(facts).set, QStringLiteral("drops"));
        }
    }
}

void TestAirSounds::callSoundsHaveNoSet()
{
    // The call sounds are the same in every set.
    for (const Event event : {Event::CallRings, Event::CallDials, Event::CallConnected}) {
        Facts facts = call(event);
        facts.soundSet = QStringLiteral("wood");
        QVERIFY(soundFor(facts).sound != Sound::None);
        QVERIFY(soundFor(facts).set.isEmpty());
    }
}

void TestAirSounds::silenceHasNoSet()
{
    Facts facts = allHeldBack(elsewhere());
    facts.soundSet = QStringLiteral("paper");
    QCOMPARE(soundFor(facts).sound, Sound::None);
    QVERIFY(soundFor(facts).set.isEmpty());
}

void TestAirSounds::onlyMessageInAndTheNotificationMoveTheBurstClock()
{
    const auto moves = [](Sound sound) {
        Air::Sounds::Decision decision;
        decision.sound = sound;
        return decision.movesBurstClock();
    };
    QVERIFY(moves(Sound::MessageIn));
    QVERIFY(moves(Sound::Notification));
    // A send is not throttled and counts for nothing; nor does silence or a call.
    QVERIFY(!moves(Sound::MessageOut));
    QVERIFY(!moves(Sound::None));
    QVERIFY(!moves(Sound::CallIncoming));
    QVERIFY(!moves(Sound::CallEnded));
}

namespace {
/** 30.11.2026, 18:00 in Moscow, in seconds since 1970. */
constexpr qint64 now = 1796050800;

Facts mutedUntil(Facts facts, qint64 until, qint64 at)
{
    facts.mutedUntil = until;
    facts.now = at;
    return facts;
}
} // namespace

void TestAirSounds::notMutedShows()
{
    const Air::Sounds::Decision behind = soundFor(mutedUntil(elsewhere(), 0, now));
    QVERIFY(behind.show);
    QCOMPARE(behind.sound, Sound::Notification);
    QCOMPARE(soundFor(mutedUntil(inFront(), 0, now)).sound, Sound::MessageIn);
}

void TestAirSounds::mutedForATimeHoldsEverythingBack()
{
    // No notification, no band, no taskbar alert, no notification sound and no message_in.
    const Air::Sounds::Decision behind = soundFor(mutedUntil(elsewhere(), now + 3600, now));
    QVERIFY(!behind.show);
    QCOMPARE(behind.sound, Sound::None);
    const Air::Sounds::Decision front = soundFor(mutedUntil(inFront(), now + 1, now));
    QVERIFY(!front.show);
    QCOMPARE(front.sound, Sound::None);
    // A request or a call is no chat's: nothing mutes it.
    Facts request = mutedUntil(elsewhere(), 0, now);
    request.kind = Kind::Request;
    QCOMPARE(soundFor(request).sound, Sound::Notification);
    // What we send plays in a muted chat as before (rule 2).
    Facts send = mutedUntil(sent(), now + 3600, now);
    QCOMPARE(soundFor(send).sound, Sound::MessageOut);
}

void TestAirSounds::theMuteEndsAtItsTime()
{
    // Nothing runs when the time runs out: the clock of the moment reads the same field.
    const qint64 until = now + 28800;
    QVERIFY(!soundFor(mutedUntil(elsewhere(), until, until - 1)).show);
    for (const qint64 at : {until, until + 1, until + 86400}) {
        const Air::Sounds::Decision decision = soundFor(mutedUntil(elsewhere(), until, at));
        QVERIFY(decision.show);
        QCOMPARE(decision.sound, Sound::Notification);
        QCOMPARE(soundFor(mutedUntil(inFront(), until, at)).sound, Sound::MessageIn);
    }
    QVERIFY(Air::Sounds::mutedAt(until, until - 1));
    QVERIFY(!Air::Sounds::mutedAt(until, until));
    QVERIFY(!Air::Sounds::mutedAt(0, now));
}

void TestAirSounds::foreverMutesAtAnyTime_data()
{
    QTest::addColumn<qint64>("until");
    QTest::addColumn<qint64>("at");
    QTest::newRow("forever, now") << mutedForever << now;
    QTest::newRow("forever, at its own value") << mutedForever << mutedForever;
    QTest::newRow("forever, after 2038") << mutedForever << mutedForever + 86400;
    QTest::newRow("above forever, after 2038") << mutedForever + 1000 << mutedForever + 5000;
}

void TestAirSounds::foreverMutesAtAnyTime()
{
    QFETCH(qint64, until);
    QFETCH(qint64, at);
    QVERIFY(Air::Sounds::mutedAt(until, at));
    const Air::Sounds::Decision decision = soundFor(mutedUntil(elsewhere(), until, at));
    QVERIFY(!decision.show);
    QCOMPARE(decision.sound, Sound::None);
}

void TestAirSounds::aMentionBreaksAMute_data()
{
    QTest::addColumn<qint64>("until");
    QTest::newRow("for a time") << now + 43200;
    QTest::newRow("for good") << mutedForever;
}

void TestAirSounds::aMentionBreaksAMute()
{
    QFETCH(qint64, until);
    Facts behind = mutedUntil(elsewhere(), until, now);
    behind.mentioned = true;
    QVERIFY(soundFor(behind).show);
    QCOMPARE(soundFor(behind).sound, Sound::Notification);
    Facts front = mutedUntil(inFront(), until, now);
    front.mentioned = true;
    QCOMPARE(soundFor(front).sound, Sound::MessageIn);
}

void TestAirSounds::aMentionDoesNotBreakTheMuteOfKhandaqCommunity()
{
    for (const qint64 until : {now + 3600, mutedForever}) {
        Facts facts = mutedUntil(elsewhere(), until, now);
        facts.mentioned = true;
        facts.community = true;
        QVERIFY(!soundFor(facts).show);
        QCOMPARE(soundFor(facts).sound, Sound::None);
    }
    // Not muted, a mention there notifies as anything else does.
    Facts open = mutedUntil(elsewhere(), 0, now);
    open.mentioned = true;
    open.community = true;
    QVERIFY(soundFor(open).show);
}

void TestAirSounds::aMutedChatDoesNotMoveTheBurstClock()
{
    // Widget::playChatSound starts the burst clock only on movesBurstClock (rule 4).
    QVERIFY(!soundFor(mutedUntil(elsewhere(), now + 3600, now)).movesBurstClock());
    QVERIFY(!soundFor(mutedUntil(inFront(), mutedForever, now)).movesBurstClock());
    QVERIFY(soundFor(mutedUntil(elsewhere(), 0, now)).movesBurstClock());
}

void TestAirSounds::showKeepsToTheSettingsAndTheChatInFront()
{
    // Only when someone mentions you held it back: it counts and shows nothing.
    Facts quiet = mutedUntil(elsewhere(), 0, now);
    quiet.notified = false;
    QVERIFY(!soundFor(quiet).show);
    // In the chat in front it is read where it lands.
    QVERIFY(!soundFor(mutedUntil(inFront(), 0, now)).show);
    // A queued text or a burst shows without its sound, as before.
    Facts backlog = mutedUntil(elsewhere(), 0, now);
    backlog.backlog = true;
    QVERIFY(soundFor(backlog).show);
    QCOMPARE(soundFor(backlog).sound, Sound::None);
    Facts burst = mutedUntil(elsewhere(), 0, now);
    burst.sinceChatSoundMs = 10;
    QVERIFY(soundFor(burst).show);
    QCOMPARE(soundFor(burst).sound, Sound::None);
    // Only what arrives shows.
    QVERIFY(!soundFor(sent()).show);
    QVERIFY(!soundFor(call(Event::CallRings)).show);
}

void TestAirSounds::theFixedTimesAddTheirSeconds_data()
{
    QTest::addColumn<MuteFor>("choice");
    QTest::addColumn<qint64>("until");
    QTest::newRow("1 hour") << MuteFor::Hour << now + 3600;
    QTest::newRow("8 hours") << MuteFor::EightHours << now + 28800;
    QTest::newRow("12 hours") << MuteFor::TwelveHours << now + 43200;
    QTest::newRow("1 day") << MuteFor::Day << now + 86400;
    QTest::newRow("3 days") << MuteFor::ThreeDays << now + 259200;
    QTest::newRow("forever") << MuteFor::Forever << mutedForever;
}

void TestAirSounds::theFixedTimesAddTheirSeconds()
{
    QFETCH(MuteFor, choice);
    QFETCH(qint64, until);
    QCOMPARE(Air::Sounds::mutedUntilFor(choice, now), until);
    QCOMPARE(mutedForever, qint64{2147483647});
}

void TestAirSounds::aPickedTimeNotLaterThanNowIsRefused()
{
    QCOMPARE(Air::Sounds::mutedUntilPicked(now, now), qint64{0});
    QCOMPARE(Air::Sounds::mutedUntilPicked(now - 60, now), qint64{0});
    QCOMPARE(Air::Sounds::mutedUntilPicked(now + 1, now), now + 1);
    QCOMPARE(Air::Sounds::mutedUntilPicked(now + 7 * 86400, now), now + 7 * 86400);
}

void TestAirSounds::aPickedTimeMoreThanAYearAheadIsForever()
{
    const qint64 year = 365 * 86400;
    QCOMPARE(Air::Sounds::mutedUntilPicked(now + year, now), now + year);
    QCOMPARE(Air::Sounds::mutedUntilPicked(now + year + 1, now), mutedForever);
    QCOMPARE(Air::Sounds::mutedUntilPicked(now + 10 * year, now), mutedForever);
}

void TestAirSounds::aChatsOwnSetGivesItsNotificationOnly()
{
    Facts behind = elsewhere();
    behind.soundSet = QStringLiteral("wood");
    behind.chatSound = QStringLiteral("paper");
    QCOMPARE(soundFor(behind).sound, Sound::Notification);
    QCOMPARE(soundFor(behind).set, QStringLiteral("paper"));
    // message_in and message_out keep the global set.
    Facts front = inFront();
    front.soundSet = QStringLiteral("wood");
    front.chatSound = QStringLiteral("paper");
    QCOMPARE(soundFor(front).sound, Sound::MessageIn);
    QCOMPARE(soundFor(front).set, QStringLiteral("wood"));
    Facts send = sent();
    send.soundSet = QStringLiteral("wood");
    send.chatSound = QStringLiteral("paper");
    QCOMPARE(soundFor(send).sound, Sound::MessageOut);
    QCOMPARE(soundFor(send).set, QStringLiteral("wood"));
}

void TestAirSounds::defaultIsTheSetOfTheSettings()
{
    Facts behind = elsewhere();
    behind.soundSet = QStringLiteral("bubbles");
    behind.chatSound = QString();
    QCOMPARE(soundFor(behind).set, QStringLiteral("bubbles"));
}

void TestAirSounds::aChatsUnknownSetIsDrops()
{
    // A set a newer version added, kept with the chat, plays as Drops (rule 9).
    Facts behind = elsewhere();
    behind.soundSet = QStringLiteral("wood");
    behind.chatSound = QStringLiteral("glass");
    QCOMPARE(soundFor(behind).sound, Sound::Notification);
    QCOMPARE(soundFor(behind).set, QStringLiteral("drops"));
}

void TestAirSounds::noSoundShowsWithoutASound_data()
{
    QTest::addColumn<QString>("chatSound");
    QTest::newRow("No sound") << QStringLiteral("none");
    // Android's Vibrate only: the desktop has no vibration, so it is No sound here.
    QTest::newRow("Vibrate only") << QStringLiteral("vibrate");
}

void TestAirSounds::noSoundShowsWithoutASound()
{
    QFETCH(QString, chatSound);
    QVERIFY(Air::Sounds::silentChat(chatSound));
    Facts behind = elsewhere();
    behind.chatSound = chatSound;
    const Air::Sounds::Decision decision = soundFor(behind);
    QVERIFY(decision.show);
    QCOMPARE(decision.sound, Sound::None);
    QVERIFY(!decision.movesBurstClock());
    Facts front = inFront();
    front.chatSound = chatSound;
    QCOMPARE(soundFor(front).sound, Sound::None);
    // What we send there plays, from the global set.
    Facts send = sent();
    send.chatSound = chatSound;
    QCOMPARE(soundFor(send).sound, Sound::MessageOut);
    // A set id or Default is no silence.
    QVERIFY(!Air::Sounds::silentChat(QString()));
    QVERIFY(!Air::Sounds::silentChat(QStringLiteral("wood")));
}

QTEST_GUILESS_MAIN(TestAirSounds)
#include "airsounds_test.moc"
