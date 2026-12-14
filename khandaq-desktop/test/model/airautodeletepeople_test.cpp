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

// KHANDAQ (task 31, docs/AUTO-DELETE.md): auto-delete in the chats with a person on this device, on
// a store in memory and in the tables of the history: the timer and its packets between two
// devices, the ends of ours and of theirs, a message refused after its end, the sweep at the ends.

#include "src/model/air/airautodeletepeople.h"
#include "src/persistence/autodeletebook.h"
#include "src/persistence/db/rawdatabase.h"
#include "src/persistence/db/upgrades/dbupgrader.h"

#include <QTemporaryFile>
#include <QtTest/QtTest>

#include <memory>

namespace AD = Air::AutoDelete;

namespace {
const QString keyA = QStringLiteral("1111111111111111111111111111111111111111111111111111111111111111");
const QString keyB = QStringLiteral("2222222222222222222222222222222222222222222222222222222222222222");
constexpr qint64 t0 = 1797156000000;

class MemoryStore : public AD::Store
{
public:
    QHash<QString, AD::Held> timers() override
    {
        return held;
    }
    void saveTimer(const QString& chat, const AD::Held& made) override
    {
        held.insert(chat, made);
    }
    QVector<AD::End> ends() override
    {
        return kept.values().toVector();
    }
    void putEnd(const AD::End& end) override
    {
        kept.insert(end.entry, end);
    }
    void dropEnd(const QString& entry) override
    {
        kept.remove(entry);
    }
    QHash<QString, AD::Held> held;
    QHash<QString, AD::End> kept;
};

/** One device: its engine, what it sent and what went from it. */
struct Device
{
    explicit Device(const QString& self_)
        : self{self_}
    {
        AD::People::Hooks hooks;
        hooks.send = [this](const QString& chat, const QByteArray& packet) {
            sent.append(qMakePair(chat, packet));
            return online;
        };
        hooks.find = [this](const QString& chat, int kind, const QByteArray& anchor, AD::Message& found) {
            for (const AD::Message& message : messages) {
                if (message.chat == chat && message.kind == kind && message.anchor == anchor) {
                    found = message;
                    return true;
                }
            }
            return false;
        };
        hooks.findInGroup = [this](const QString& chat, const QString& author, int kind, const QByteArray& anchor,
                                   AD::Message& found) {
            for (const AD::Message& message : messages) {
                if (message.chat == chat && message.author == author && message.kind == kind
                    && message.anchor == anchor) {
                    found = message;
                    return true;
                }
            }
            return false;
        };
        hooks.since = [this](const QString& chat, qint64 fromMs) {
            QVector<AD::Message> found;
            for (const AD::Message& message : messages) {
                if (message.chat == chat && message.timeMs >= fromMs) {
                    found.append(message);
                }
            }
            return found;
        };
        hooks.goes = [this](const AD::End& end) { gone.append(end.entry); };
        hooks.now = [this] { return now; };
        engine.reset(new AD::People(store, self, hooks));
        engine->start();
    }

    AD::Message message(const QString& chat, const QString& entry, bool ours, qint64 timeMs,
                        char anchorByte, int kind = AD::kindText)
    {
        AD::Message made;
        made.entry = entry;
        made.chat = chat;
        made.kind = kind;
        made.author = ours ? self : chat;
        made.ours = ours;
        made.timeMs = timeMs;
        made.arrivedMs = timeMs;
        made.anchor = QByteArray(32, anchorByte);
        return made;
    }

    void keep(const AD::Message& made)
    {
        messages.append(made);
        engine->stored(made);
    }

    QString self;
    MemoryStore store;
    std::unique_ptr<AD::People> engine;
    QList<QPair<QString, QByteArray>> sent;
    QVector<AD::Message> messages;
    QStringList gone;
    qint64 now = t0;
    bool online = true;
};
} // namespace

class TestAirAutoDeletePeople : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void aChangeGoesToThePersonAndIsConfirmed();
    void theSameChangeIsNoNews();
    void oursCarryTheEndOfTheirTime();
    void theirsTakeTheEndThatCame();
    void aTextAfterItsEndIsNeverKept();
    void withoutAnEndTheKeptChangesDecide();
    void theSweepTakesWhatEnded();
    void theSweepWaitsAMinuteAtMost();
    void anEndWaitsForItsMessageUntilTheConnectionEnds();
    void noTimerOutsideAChatWithAPerson();
    void aFileOfTheirsKeepsWhereItCame();
    void aFileThatCameAfterItsEndIsNeverNotified();
    void aFileOfOursCarriesOneEndAtEveryOffer();
    void theNoticeWaitsThenSaysUnsupported();
    void theBookKeepsWhatTheEngineHolds();
    void ourOwnTimerInAGroupGivesOurMessagesTheirEnds();
    void inAGroupOnlyTheAuthorsEndCounts();
    void theEndsOfAGroupGoAgainAndWithTheHistory();
    void aPrivateTextOfAGroupTakesItsEndByItsAuthorsId();
    void aRelayedEndComesOnlyFromTheMemberWhoServedItsRow();
    void relayedEndsThatWaitAreForgottenAfterAMinute();
};

void TestAirAutoDeletePeople::initTestCase()
{
    qRegisterMetaType<Air::AutoDelete::Line>();
}

void TestAirAutoDeletePeople::aChangeGoesToThePersonAndIsConfirmed()
{
    Device a(keyA);
    Device b(keyB);
    QSignalSpy taken(b.engine.get(), &AD::People::timerTaken);
    const AD::Outcome made = a.engine->change(keyB, AD::week, false);
    QCOMPARE(made.line, AD::Line::OurSet);
    QCOMPARE(a.sent.size(), 1);
    QCOMPARE(a.sent.first().first, keyB);
    QVERIFY(!a.engine->held(keyB).confirmed);
    // Toxcore took it: the time it went is kept, for "unsupported" (section 11, rule 3).
    QCOMPARE(a.engine->held(keyB).sentAtMs, t0);
    QCOMPARE(a.store.held.value(keyB).timer.period, AD::week);

    b.now = t0 + 50;
    b.engine->takeTimer(keyA, a.sent.takeFirst().second);
    QCOMPARE(b.engine->held(keyA).timer.period, AD::week);
    QCOMPARE(b.engine->held(keyA).timer.changer, AD::Changer::Them);
    QCOMPARE(taken.size(), 1);
    QCOMPARE(taken.first().at(1).value<AD::Line>(), AD::Line::TheirSet);
    // The answer: the change taken, made by the receiver.
    QCOMPARE(b.sent.size(), 1);
    a.engine->takeTimer(keyB, b.sent.takeFirst().second);
    QVERIFY(a.engine->held(keyB).confirmed);
    QCOMPARE(a.engine->held(keyB).sentAtMs, qint64{0});
    // The same change is no answer: the two settled.
    QVERIFY(a.sent.isEmpty());
}

void TestAirAutoDeletePeople::theSameChangeIsNoNews()
{
    Device a(keyA);
    a.engine->change(keyB, AD::day, false);
    a.sent.clear();
    const AD::Outcome again = a.engine->change(keyB, AD::day, false);
    QCOMPARE(again.line, AD::Line::None);
    QVERIFY(a.sent.isEmpty());
    QCOMPARE(a.engine->held(keyB).timer.version, qint64{1});
}

void TestAirAutoDeletePeople::oursCarryTheEndOfTheirTime()
{
    Device a(keyA);
    const AD::Message before = a.message(keyB, QStringLiteral("before"), true, t0 - 1000, 'b');
    a.keep(before);
    a.engine->change(keyB, AD::day, false);
    a.now = t0 + 5000;
    const AD::Message under = a.message(keyB, QStringLiteral("under"), true, t0 + 5432, 'u');
    a.keep(under);
    // Counted from its stamp in whole seconds, as the person counts it from the end that goes.
    QCOMPARE(a.engine->expiresOf(QStringLiteral("under")), t0 + 5000 + AD::day * 1000);
    // Written before the timer: it stays.
    QCOMPARE(a.engine->expiresOf(QStringLiteral("before")), qint64{0});
    // Its end goes before it, the same at every send, also once the timer is off.
    const QByteArray packet = a.engine->endBefore(under);
    AD::EndPacket read;
    QVERIFY(AD::readEnd(packet, read));
    QCOMPARE(read.sentSeconds, (t0 + 5432) / 1000);
    QCOMPARE(read.period, AD::day);
    QCOMPARE(read.anchor, QByteArray(32, 'u'));
    a.engine->change(keyB, 0, false);
    QCOMPARE(a.engine->endBefore(under), packet);
    QVERIFY(a.engine->endBefore(before).isEmpty());
}

void TestAirAutoDeletePeople::theirsTakeTheEndThatCame()
{
    Device b(keyB);
    // The end comes first, then its text.
    const QByteArray first = AD::endPacket(AD::kindText, QByteArray(32, 'x'), t0 / 1000, AD::hour);
    b.engine->takeEnd(keyA, first);
    b.now = t0 + 2000;
    AD::Message text = b.message(keyA, QStringLiteral("text"), false, t0, 'x');
    text.arrivedMs = t0 + 2000;
    QVERIFY(!b.engine->refuses(text));
    b.keep(text);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("text")), t0 + AD::hour * 1000);
    // The author's first end is final.
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 'x'), t0 / 1000, AD::week));
    QCOMPARE(b.engine->expiresOf(QStringLiteral("text")), t0 + AD::hour * 1000);

    // A file whose end comes after it: kept for it.
    AD::Message file = b.message(keyA, QStringLiteral("file"), false, t0 + 3000, 'f', AD::kindFile);
    b.keep(file);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("file")), qint64{0});
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindFile, QByteArray(32, 'f'), (t0 + 3000) / 1000, AD::day));
    QCOMPARE(b.engine->expiresOf(QStringLiteral("file")), t0 + 3000 + AD::day * 1000);

    // An end that names a message of ours is dropped.
    const AD::Message ours = b.message(keyA, QStringLiteral("ours"), true, t0 + 4000, 'o');
    b.keep(ours);
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 'o'), (t0 + 4000) / 1000, AD::hour));
    QCOMPARE(b.engine->expiresOf(QStringLiteral("ours")), qint64{0});

    // A sender's clock ahead: never longer here than the period from its arrival.
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 'z'), (t0 + 3600000) / 1000, AD::day));
    AD::Message ahead = b.message(keyA, QStringLiteral("ahead"), false, t0 + 3600000, 'z');
    ahead.arrivedMs = t0 + 5000;
    b.keep(ahead);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("ahead")), t0 + 5000 + AD::day * 1000);
}

void TestAirAutoDeletePeople::aTextAfterItsEndIsNeverKept()
{
    Device b(keyB);
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 'l'), t0 / 1000, AD::hour));
    b.now = t0 + 2 * AD::hour * 1000;
    AD::Message late = b.message(keyA, QStringLiteral("late"), false, t0, 'l');
    late.arrivedMs = b.now;
    QVERIFY(b.engine->refuses(late));
    // A file is kept with its transfer and goes at the sweep.
    AD::Message file = b.message(keyA, QStringLiteral("late file"), false, t0, 'm', AD::kindFile);
    QVERIFY(!b.engine->refuses(file));
    // Without an end of its own and under no timer: kept.
    AD::Message plain = b.message(keyA, QStringLiteral("plain"), false, t0, 'p');
    QVERIFY(!b.engine->refuses(plain));
}

void TestAirAutoDeletePeople::withoutAnEndTheKeptChangesDecide()
{
    Device b(keyB);
    // An older client's text, before any change: it stays.
    AD::Message old = b.message(keyA, QStringLiteral("old"), false, t0 + 1000, 'q');
    b.keep(old);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("old")), qint64{0});
    // A change of theirs made before it comes later: the text is judged again.
    b.engine->takeTimer(keyA, AD::timerPacket(AD::day, 1, t0, false, false));
    QCOMPARE(b.engine->expiresOf(QStringLiteral("old")), t0 + 1000 + AD::day * 1000);
    // And again when the timer is turned off by a change made before it: none.
    b.engine->takeTimer(keyA, AD::timerPacket(0, 2, t0 + 500, false, false));
    QCOMPARE(b.engine->expiresOf(QStringLiteral("old")), qint64{0});
    // One with an end of its own keeps it.
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 'e'), (t0 + 2000) / 1000, AD::hour));
    AD::Message tagged = b.message(keyA, QStringLiteral("tagged"), false, t0 + 2000, 'e');
    b.keep(tagged);
    b.engine->takeTimer(keyA, AD::timerPacket(AD::week, 3, t0 + 600, false, false));
    QCOMPARE(b.engine->expiresOf(QStringLiteral("tagged")), t0 + 2000 + AD::hour * 1000);
}

void TestAirAutoDeletePeople::theSweepTakesWhatEnded()
{
    Device a(keyA);
    a.engine->change(keyB, AD::hour, false);
    const AD::Message ours = a.message(keyB, QStringLiteral("ours"), true, t0, 'a');
    a.keep(ours);
    a.now = t0 + AD::hour * 1000 - 1;
    QVERIFY(!a.engine->hidden(QStringLiteral("ours")));
    a.engine->sweep();
    QVERIFY(a.gone.isEmpty());
    a.now = t0 + AD::hour * 1000;
    // Past its end it is shown nowhere, even before the sweep took it.
    QVERIFY(a.engine->hidden(QStringLiteral("ours")));
    a.engine->sweep();
    QCOMPARE(a.gone, QStringList{QStringLiteral("ours")});
    QVERIFY(!a.store.kept.contains(QStringLiteral("ours")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("ours")), qint64{0});

    // By the clock of the system: an end a moment ahead goes by itself.
    Device b(keyB);
    b.now = QDateTime::currentMSecsSinceEpoch();
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 's'), b.now / 1000, AD::minute));
    AD::Message soon = b.message(keyA, QStringLiteral("soon"), false, b.now, 's');
    b.keep(soon);
    b.now += AD::minute * 1000;
    // The planned sweep waits the minute; the clock moved, so the next one takes it.
    b.engine->sweep();
    QCOMPARE(b.gone, QStringList{QStringLiteral("soon")});
}

void TestAirAutoDeletePeople::anEndWaitsForItsMessageUntilTheConnectionEnds()
{
    Device b(keyB);
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 'w'), t0 / 1000, AD::hour));
    // The person went and came back: the end is forgotten; the timer held goes to them.
    b.engine->takeTimer(keyA, AD::timerPacket(AD::week, 1, t0 - 1000, false, false));
    b.sent.clear();
    b.engine->friendOnline(keyA);
    QCOMPARE(b.sent.size(), 1);
    AD::TimerPacket read;
    QVERIFY(AD::readTimer(b.sent.first().second, read));
    QVERIFY(read.byReceiver);
    AD::Message text = b.message(keyA, QStringLiteral("text"), false, t0, 'w');
    b.keep(text);
    // No end of its own: the kept change judges it.
    QCOMPARE(b.engine->expiresOf(QStringLiteral("text")), t0 + AD::week * 1000);
    // At most 64 wait for a contact: the oldest go.
    for (int i = 0; i < AD::People::pendingMost + 1; ++i) {
        b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(31, 'n') + static_cast<char>(i + 1),
                                              t0 / 1000, AD::hour));
    }
    AD::Message first = b.message(keyA, QStringLiteral("first"), false, t0, 'n');
    first.anchor = QByteArray(31, 'n') + static_cast<char>(1);
    b.keep(first);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("first")), t0 + AD::week * 1000);
    AD::Message last = b.message(keyA, QStringLiteral("last"), false, t0, 'n');
    last.anchor = QByteArray(31, 'n') + static_cast<char>(AD::People::pendingMost + 1);
    b.keep(last);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("last")), t0 + AD::hour * 1000);
}

void TestAirAutoDeletePeople::noTimerOutsideAChatWithAPerson()
{
    Device a(keyA);
    for (const QString& chat : {QStringLiteral("saved"), QString(), keyA}) {
        const AD::Outcome made = a.engine->change(chat, AD::week, false);
        QCOMPARE(made.line, AD::Line::None);
    }
    QVERIFY(a.sent.isEmpty());
    a.engine->takeTimer(keyA, AD::timerPacket(AD::week, 1, t0, false, false));
    QCOMPARE(a.engine->held(keyA).timer.version, qint64{0});
}

/**
 * @brief KHANDAQ (task 31, section 6, rule 4; main 14.12.2026, 3c): a file of a person whose end
 * passed before its offer came is told, so that it is not notified or counted; asking takes nothing,
 * and the file kept with its transfer takes that end and goes at the sweep. A file whose end is
 * ahead, one without an end under no timer, a text and ours are not told.
 */
void TestAirAutoDeletePeople::aFileThatCameAfterItsEndIsNeverNotified()
{
    Device b(keyB);
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindFile, QByteArray(32, 'f'), t0 / 1000, AD::hour));
    b.now = t0 + 2 * AD::hour * 1000;
    const AD::Message late = b.message(keyA, QStringLiteral("late file"), false, b.now, 'f', AD::kindFile);
    QVERIFY(b.engine->fileCameAfterItsEnd(late));
    QVERIFY(b.engine->fileCameAfterItsEnd(late));
    b.keep(late);
    b.engine->sweep();
    QCOMPARE(b.gone, QStringList{QStringLiteral("late file")});

    b.engine->takeEnd(keyA, AD::endPacket(AD::kindFile, QByteArray(32, 'g'), b.now / 1000, AD::hour));
    QVERIFY(!b.engine->fileCameAfterItsEnd(
        b.message(keyA, QStringLiteral("fresh"), false, b.now, 'g', AD::kindFile)));
    QVERIFY(!b.engine->fileCameAfterItsEnd(
        b.message(keyA, QStringLiteral("plain"), false, b.now, 'p', AD::kindFile)));
    b.engine->takeEnd(keyA, AD::endPacket(AD::kindText, QByteArray(32, 't'), t0 / 1000, AD::hour));
    QVERIFY(!b.engine->fileCameAfterItsEnd(b.message(keyA, QStringLiteral("text"), false, b.now, 't')));
    QVERIFY(!b.engine->fileCameAfterItsEnd(
        b.message(keyA, QStringLiteral("ours"), true, b.now, 'f', AD::kindFile)));
}

void TestAirAutoDeletePeople::aFileOfTheirsKeepsWhereItCame()
{
    Device b(keyB);
    b.engine->takeTimer(keyA, AD::timerPacket(AD::day, 1, t0 - 1000, false, false));
    AD::Message file = b.message(keyA, QStringLiteral("file"), false, t0, 'f', AD::kindFile);
    b.keep(file);
    QCOMPARE(b.engine->expiresOf(QStringLiteral("file")), t0 + AD::day * 1000);
    b.engine->fileKept(QStringLiteral("file"), QStringLiteral("/downloads/photo.jpg"), 4000, t0 + 900);
    QCOMPARE(b.store.kept.value(QStringLiteral("file")).filePath, QStringLiteral("/downloads/photo.jpg"));
    // A later change judges its end again; where the file came stays with it.
    b.engine->takeTimer(keyA, AD::timerPacket(AD::hour, 2, t0 - 500, false, false));
    const AD::End end = b.store.kept.value(QStringLiteral("file"));
    QCOMPARE(end.expiresMs, t0 + AD::hour * 1000);
    QCOMPARE(end.filePath, QStringLiteral("/downloads/photo.jpg"));
    QCOMPARE(end.fileBytes, qint64{4000});
    QCOMPARE(end.fileModifiedMs, t0 + 900);
    // A file without an end now keeps nothing of where it came.
    b.engine->fileKept(QStringLiteral("none"), QStringLiteral("/downloads/other.jpg"), 1, 1);
    QVERIFY(!b.store.kept.contains(QStringLiteral("none")));
    // At the end it goes with what was kept of it.
    b.now = t0 + AD::hour * 1000;
    b.engine->sweep();
    QCOMPARE(b.gone, QStringList{QStringLiteral("file")});
}

void TestAirAutoDeletePeople::aFileOfOursCarriesOneEndAtEveryOffer()
{
    Device a(keyA);
    a.engine->change(keyB, AD::hour, false);
    // Its first offer: the end goes before it, then its entry keeps the same end.
    const AD::Message offered = a.message(keyB, QStringLiteral("file"), true, t0 + 7250, 'f', AD::kindFile);
    const QByteArray first = a.engine->endBefore(offered);
    a.keep(offered);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("file")), t0 + 7000 + AD::hour * 1000);
    // Offered again ten minutes later, as the person comes back, and kept again (Send again): the
    // same packet, the same end.
    const AD::Message again = a.message(keyB, QStringLiteral("file"), true, t0 + 607250, 'f', AD::kindFile);
    QCOMPARE(a.engine->endBefore(again), first);
    a.keep(again);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("file")), t0 + 7000 + AD::hour * 1000);
    AD::EndPacket read;
    QVERIFY(AD::readEnd(first, read));
    QCOMPARE(read.kind, AD::kindFile);
    QCOMPARE(read.sentSeconds, (t0 + 7250) / 1000);
    QCOMPARE(read.period, AD::hour);
}

/**
 * Section 11, rule 3: while our change is not confirmed, the person is told `waiting` until they
 * were online for a minute after toxcore took it, then `unsupported`; an answer takes it away, and
 * each change of what a chat holds is said (the row and the head follow it).
 */
void TestAirAutoDeletePeople::theNoticeWaitsThenSaysUnsupported()
{
    Device a(keyA);
    QSignalSpy changed(a.engine.get(), &AD::People::heldChanged);
    a.online = false;
    a.engine->change(keyB, AD::day, false);
    QCOMPARE(changed.size(), 1);
    QCOMPARE(changed.first().at(0).toString(), keyB);
    // Offline: toxcore took nothing, and nothing turns it.
    QCOMPARE(AD::noticeOf(a.engine->held(keyB), t0 + 3600 * 1000), AD::Notice::Waiting);
    // Online: it went; a minute later with no answer, their app does not support it.
    a.online = true;
    a.now = t0 + 1000;
    a.engine->friendOnline(keyB);
    QCOMPARE(a.engine->held(keyB).sentAtMs, t0 + 1000);
    QCOMPARE(AD::noticeOf(a.engine->held(keyB), t0 + 60999), AD::Notice::Waiting);
    // Gone again before the minute: it waits for their next connection.
    a.now = t0 + 30000;
    a.engine->friendOffline(keyB);
    QCOMPARE(a.engine->held(keyB).sentAtMs, qint64{0});
    QCOMPARE(AD::noticeOf(a.engine->held(keyB), t0 + 3600 * 1000), AD::Notice::Waiting);
    a.now = t0 + 40000;
    a.engine->friendOnline(keyB);
    QCOMPARE(AD::noticeOf(a.engine->held(keyB), t0 + 100000), AD::Notice::Unsupported);
    // Offline after the minute: it stays unsupported.
    a.now = t0 + 200000;
    a.engine->friendOffline(keyB);
    QCOMPARE(AD::noticeOf(a.engine->held(keyB), t0 + 200000), AD::Notice::Unsupported);
    // Their answer confirms it, and the words go.
    Device b(keyB);
    b.engine->takeTimer(keyA, a.sent.last().second);
    a.engine->takeTimer(keyB, b.sent.takeFirst().second);
    QCOMPARE(AD::noticeOf(a.engine->held(keyB), t0 + 200000), AD::Notice::None);
    QVERIFY(changed.size() >= 4);
    // A chat without a change of ours says nothing.
    QCOMPARE(AD::noticeOf(b.engine->held(keyA), t0 + 200000), AD::Notice::None);
}

namespace {
const QString groupId = QStringLiteral("abababababababababababababababababababababababababababababababab");
const QString memberC = QStringLiteral("3333333333333333333333333333333333333333333333333333333333333333");

/** A message of a group: its author's key in the group, a text named by its message id. */
AD::Message groupMessage(const QString& author, bool ours, quint32 id, qint64 timeMs, const QString& entry)
{
    AD::Message made;
    made.entry = entry;
    made.chat = AD::People::groupChat(groupId);
    made.kind = AD::kindText;
    made.author = author;
    made.ours = ours;
    made.timeMs = timeMs;
    made.arrivedMs = timeMs;
    made.anchor = AD::textAnchor(id);
    return made;
}
} // namespace

/**
 * Section 5.2: our own timer in a group, on this device only, with its line; our messages sent
 * under it end so, and their 02 68 goes right after them; Khandaq's messages without a timer none.
 */
void TestAirAutoDeletePeople::ourOwnTimerInAGroupGivesOurMessagesTheirEnds()
{
    Device a(keyA);
    QSignalSpy taken(a.engine.get(), &AD::People::timerTaken);
    const AD::Message before = groupMessage(keyA, true, 7, t0 - 1000, QStringLiteral("before"));
    a.keep(before);
    QCOMPARE(a.engine->setOwn(groupId, AD::day, false), AD::Line::OwnSet);
    QCOMPARE(a.engine->setOwn(groupId, AD::day, false), AD::Line::None);
    QCOMPARE(taken.size(), 1);
    QCOMPARE(taken.first().at(0).toString(), AD::People::groupChat(groupId));
    // Nothing goes to anyone: the timer has no packet.
    QVERIFY(a.sent.isEmpty());
    QCOMPARE(a.engine->ownPeriod(groupId), AD::day);
    const AD::Message under = groupMessage(keyA, true, 8, t0 + 2500, QStringLiteral("under"));
    const QByteArray after = a.engine->groupEndAfter(under, keyA);
    a.keep(under);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("under")), t0 + 2000 + AD::day * 1000);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("before")), qint64{0});
    AD::EndPacket read;
    QVERIFY(AD::readGroupEnd(after, read));
    QCOMPARE(read.anchor, AD::textAnchor(8));
    QCOMPARE(read.author, QByteArray::fromHex(keyA.toLatin1()));
    QCOMPARE(read.sentSeconds, (t0 + 2500) / 1000);
    QCOMPARE(read.period, AD::day);
    // Turned off: a message after it carries nothing, the one before keeps its end, and its packet.
    QCOMPARE(a.engine->setOwn(groupId, 0, false), AD::Line::OwnOff);
    const AD::Message later = groupMessage(keyA, true, 9, t0 + 5000, QStringLiteral("later"));
    QVERIFY(a.engine->groupEndAfter(later, keyA).isEmpty());
    a.keep(later);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("later")), qint64{0});
    QCOMPARE(a.engine->groupEndAfter(under, keyA), after);
    // The default of a group that begins.
    QCOMPARE(a.engine->setOwn(QStringLiteral("cdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcd"), AD::week, true),
             AD::Line::OwnDefault);
}

/**
 * Section 6, rule 8: a timer does not run while the computer sleeps, so the sweep looks again at
 * least every minute while an end is held, an end an hour or a week away too; none without one.
 */
void TestAirAutoDeletePeople::theSweepWaitsAMinuteAtMost()
{
    Device a(keyA);
    QCOMPARE(a.engine->nextSweepInMs(), qint64{-1});
    a.engine->setOwn(groupId, AD::week, false);
    a.keep(groupMessage(keyA, true, 1, t0, QStringLiteral("a1")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("a1")), t0 + AD::week * 1000);
    QVERIFY(a.engine->nextSweepInMs() >= 0);
    // A coarse timer (Qt's default) may be moved by up to 5 %.
    QVERIFY2(a.engine->nextSweepInMs() <= 63 * 1000,
             qPrintable(QString::number(a.engine->nextSweepInMs())));
}

/**
 * Section 6, rules 3 and 5: a member's message goes only by the end its author sent, first hand,
 * which waits 10 minutes for its message; a relayed one counts only privately, until the author's
 * own comes; one naming a message of ours, or of another author, names nothing; without one it
 * never goes, and a text that comes after its end is never kept.
 */
void TestAirAutoDeletePeople::inAGroupOnlyTheAuthorsEndCounts()
{
    Device a(keyA);
    const QByteArray authorB = QByteArray::fromHex(keyB.toLatin1());
    // B's end comes before B's text, from B: first hand.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindText, AD::textAnchor(21), authorB, t0 / 1000, AD::hour), false, keyA);
    // C relays one for B's next text to the whole group: dropped; privately, it stands.
    a.engine->takeGroupEnd(groupId, memberC, AD::groupEndPacket(AD::kindText, AD::textAnchor(22), authorB, t0 / 1000, AD::day), false, keyA);
    a.engine->takeGroupEnd(groupId, memberC, AD::groupEndPacket(AD::kindText, AD::textAnchor(23), authorB, t0 / 1000, AD::day), true, keyA);
    a.now = t0 + 1000;
    // C's serve brings 23 (version 2.1: only the member who served a row relays its end).
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(23), memberC);
    a.keep(groupMessage(keyB, false, 21, t0 + 1000, QStringLiteral("b21")));
    a.keep(groupMessage(keyB, false, 22, t0 + 1000, QStringLiteral("b22")));
    a.keep(groupMessage(keyB, false, 23, t0 + 1000, QStringLiteral("b23")));
    // From min(sent, arrived).
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b21")), t0 + AD::hour * 1000);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b22")), qint64{0});
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b23")), t0 + AD::day * 1000);
    // B's own end for 23 replaces the relayed one; then a relayed one changes nothing.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindText, AD::textAnchor(23), authorB, t0 / 1000, AD::week), false, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b23")), t0 + AD::week * 1000);
    a.engine->takeGroupEnd(groupId, memberC, AD::groupEndPacket(AD::kindText, AD::textAnchor(23), authorB, t0 / 1000, AD::hour), true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b23")), t0 + AD::week * 1000);
    // B's own end that waits for its text stays over one C relays for it before the text comes.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindText, AD::textAnchor(24), authorB, t0 / 1000, AD::hour), false, keyA);
    a.engine->takeGroupEnd(groupId, memberC, AD::groupEndPacket(AD::kindText, AD::textAnchor(24), authorB, t0 / 1000, AD::week), true, keyA);
    a.keep(groupMessage(keyB, false, 24, t0 + 1000, QStringLiteral("b24")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b24")), t0 + AD::hour * 1000);
    // C's text of the same id is C's own: B's end names nothing of it.
    a.keep(groupMessage(memberC, false, 21, t0 + 1000, QStringLiteral("c21")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("c21")), qint64{0});
    // An end naming a message of ours is dropped.
    a.keep(groupMessage(keyA, true, 30, t0 + 1000, QStringLiteral("a30")));
    a.engine->takeGroupEnd(groupId, keyA, AD::groupEndPacket(AD::kindText, AD::textAnchor(30), QByteArray::fromHex(keyA.toLatin1()), t0 / 1000, AD::hour), false, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("a30")), qint64{0});
    // An end waits 10 minutes, no longer.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindText, AD::textAnchor(40), authorB, t0 / 1000, AD::hour), false, keyA);
    a.now = t0 + AD::People::groupPendingMs + 2000;
    a.keep(groupMessage(keyB, false, 40, a.now, QStringLiteral("b40")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b40")), qint64{0});
    // A text past its end is refused.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindText, AD::textAnchor(41), authorB, (t0 - AD::hour * 1000) / 1000, AD::minute), false, keyA);
    QVERIFY(a.engine->refuses(groupMessage(keyB, false, 41, a.now, QStringLiteral("b41"))));
    QVERIFY(!a.engine->refuses(groupMessage(keyB, false, 42, a.now, QStringLiteral("b42"))));
    // At its end it goes, by the sweep.
    a.now = t0 + AD::hour * 1000;
    a.engine->sweep();
    QVERIFY(a.gone.contains(QStringLiteral("b21")));
    QVERIFY(!a.gone.contains(QStringLiteral("b23")));
    QVERIFY(a.sent.isEmpty());
}

/**
 * Section 8, rule 1 (version 2.1): a relayed end names only a row the serve of its sender stored
 * here, within a minute of it; waits a minute for such a row; refuses no other row.
 */
void TestAirAutoDeletePeople::aRelayedEndComesOnlyFromTheMemberWhoServedItsRow()
{
    Device a(keyA);
    const QString memberD =
        QStringLiteral("4444444444444444444444444444444444444444444444444444444444444444");
    const QByteArray authorB = QByteArray::fromHex(keyB.toLatin1());
    const auto end = [&](quint32 id, qint64 sentMs, qint64 period) {
        return AD::groupEndPacket(AD::kindText, AD::textAnchor(id), authorB, sentMs / 1000, period);
    };
    // A row C's serve stored: D's end names nothing of it, C's does.
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(50), memberC);
    a.keep(groupMessage(keyB, false, 50, t0, QStringLiteral("b50")));
    a.engine->takeGroupEnd(groupId, memberD, end(50, t0, AD::hour), true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b50")), qint64{0});
    a.engine->takeGroupEnd(groupId, memberC, end(50, t0, AD::hour), true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b50")), t0 + AD::hour * 1000);
    // A row that came live: no relayed end names it.
    a.keep(groupMessage(keyB, false, 51, t0, QStringLiteral("b51")));
    a.engine->takeGroupEnd(groupId, memberC, end(51, t0, AD::hour), true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b51")), qint64{0});
    // Out of the window: 61 s after the serve stored it.
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(52), memberC);
    a.keep(groupMessage(keyB, false, 52, t0, QStringLiteral("b52")));
    a.now = t0 + AD::relayWindowMs + 1000;
    a.engine->takeGroupEnd(groupId, memberC, end(52, t0, AD::hour), true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b52")), qint64{0});
    // An end that waits goes only to the row its sender's serve stores, within a minute.
    const qint64 t1 = a.now;
    a.engine->takeGroupEnd(groupId, memberC, end(53, t1, AD::day), true, keyA);
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(53), memberD);
    a.keep(groupMessage(keyB, false, 53, t1, QStringLiteral("b53")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b53")), qint64{0});
    a.engine->takeGroupEnd(groupId, memberC, end(54, t1, AD::day), true, keyA);
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(54), memberC);
    a.keep(groupMessage(keyB, false, 54, t1, QStringLiteral("b54")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b54")), t1 + AD::day * 1000);
    a.engine->takeGroupEnd(groupId, memberC, end(55, t1, AD::day), true, keyA);
    a.now = t1 + AD::relayWindowMs + 1000;
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(55), memberC);
    a.keep(groupMessage(keyB, false, 55, a.now, QStringLiteral("b55")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b55")), qint64{0});
    // A relayed end that says the row ended refuses only the row its sender serves.
    const qint64 t2 = a.now;
    a.engine->takeGroupEnd(groupId, memberD, end(56, t2 - AD::day * 1000, AD::hour), true, keyA);
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(56), memberC);
    QVERIFY(!a.engine->refuses(groupMessage(keyB, false, 56, t2, QStringLiteral("b56"))));
    a.engine->noteServedRow(groupId, keyB, AD::kindText, AD::textAnchor(56), memberD);
    QVERIFY(a.engine->refuses(groupMessage(keyB, false, 56, t2, QStringLiteral("b56"))));
}

/** Version 2.1: a relayed end that waits holds its place a minute, the author's 10 minutes. */
void TestAirAutoDeletePeople::relayedEndsThatWaitAreForgottenAfterAMinute()
{
    Device a(keyA);
    const QByteArray authorB = QByteArray::fromHex(keyB.toLatin1());
    for (quint32 id = 60; id < 65; ++id) {
        a.engine->takeGroupEnd(groupId, memberC,
                               AD::groupEndPacket(AD::kindText, AD::textAnchor(id), authorB,
                                                  t0 / 1000, AD::day),
                               true, keyA);
    }
    a.engine->takeGroupEnd(groupId, keyB,
                           AD::groupEndPacket(AD::kindText, AD::textAnchor(70), authorB, t0 / 1000,
                                              AD::day),
                           false, keyA);
    QCOMPARE(a.engine->waitingInGroup(groupId), 6);
    a.now = t0 + AD::relayWindowMs + 1;
    a.engine->takeGroupEnd(groupId, keyB,
                           AD::groupEndPacket(AD::kindText, AD::textAnchor(71), authorB, t0 / 1000,
                                              AD::day),
                           false, keyA);
    QCOMPARE(a.engine->waitingInGroup(groupId), 2);
}

/**
 * Section 6, rule 2 and section 8, rule 1: the ends of our own messages go again to a member who
 * joins, those of the last 7 days with more than 60 s left; a member serves no row with 60 s or
 * less left, and relays the end of each other row right before it, as it came.
 */
void TestAirAutoDeletePeople::theEndsOfAGroupGoAgainAndWithTheHistory()
{
    Device a(keyA);
    a.engine->setOwn(groupId, AD::hour, false);
    a.keep(groupMessage(keyA, true, 1, t0, QStringLiteral("a1")));
    a.keep(groupMessage(keyA, true, 2, t0 + 3000, QStringLiteral("a2")));
    const QByteArray authorB = QByteArray::fromHex(keyB.toLatin1());
    const QByteArray endB = AD::groupEndPacket(AD::kindText, AD::textAnchor(5), authorB, t0 / 1000, AD::day);
    a.engine->takeGroupEnd(groupId, keyB, endB, false, keyA);
    a.keep(groupMessage(keyB, false, 5, t0 + 500, QStringLiteral("b5")));
    a.keep(groupMessage(keyB, false, 6, t0 + 500, QStringLiteral("b6")));
    a.now = t0 + 10000;
    const QVector<QByteArray> again = a.engine->resendTo(groupId, keyA);
    QCOMPARE(again.size(), 2);
    AD::EndPacket first;
    QVERIFY(AD::readGroupEnd(again.first(), first));
    QCOMPARE(first.anchor, AD::textAnchor(1));
    QCOMPARE(first.period, AD::hour);
    // Ours go named by our key in the group.
    AD::EndPacket named;
    QVERIFY(AD::readGroupEnd(a.engine->resendTo(groupId, memberC).first(), named));
    QCOMPARE(named.author, QByteArray::fromHex(memberC.toLatin1()));
    // B's row is served with B's end before it, as it came; a row without an end, as it is.
    QByteArray before;
    QVERIFY(a.engine->serves(QStringLiteral("b5"), keyA, &before));
    QCOMPARE(before, endB);
    QVERIFY(a.engine->serves(QStringLiteral("b6"), keyA, &before));
    QVERIFY(before.isEmpty());
    // 60 s or less left: not served, not sent again.
    a.now = t0 + AD::hour * 1000 - 60000;
    QVERIFY(!a.engine->serves(QStringLiteral("a1"), keyA, &before));
    QVERIFY(a.engine->serves(QStringLiteral("a2"), keyA, &before));
    QCOMPARE(a.engine->resendTo(groupId, keyA).size(), 1);
}

/**
 * Section 6, rules 2 and 3a: a private text of a group. Ours under our own timer takes an id of its
 * own and its end, whose 02 68 of kind 3 goes after it and never again at a join; one of a member
 * takes the end of kind 3 its author sends it alone right after it, the newest without an anchor
 * within 60 s; nothing else binds one, and its end binds nothing of the group.
 */
void TestAirAutoDeletePeople::aPrivateTextOfAGroupTakesItsEndByItsAuthorsId()
{
    Device a(keyA);
    const QString chat = AD::People::groupChat(groupId);
    const auto privateText = [&chat](const QString& author, bool ours, qint64 timeMs, const QString& entry) {
        AD::Message made;
        made.entry = entry;
        made.chat = chat;
        made.kind = AD::kindPrivate;
        made.author = author;
        made.ours = ours;
        made.timeMs = timeMs;
        made.arrivedMs = timeMs;
        return made;
    };
    // Ours, while our own timer is off: no id, no end, no packet.
    QVERIFY(a.engine->ownPrivateTextWent(privateText(keyA, true, t0, QStringLiteral("p0")), memberC).isEmpty());
    QCOMPARE(a.engine->expiresOf(QStringLiteral("p0")), qint64{0});
    a.engine->setOwn(groupId, AD::hour, false);
    const QByteArray went = a.engine->ownPrivateTextWent(privateText(keyA, true, t0 + 1500, QStringLiteral("p1")),
                                                         memberC);
    AD::EndPacket ours;
    QVERIFY(AD::readGroupEnd(went, ours));
    QCOMPARE(ours.kind, AD::kindPrivate);
    QCOMPARE(ours.author, QByteArray::fromHex(memberC.toLatin1()));
    QVERIFY(ours.anchor.left(4) != QByteArray(4, '\0'));
    QCOMPARE(ours.sentSeconds, (t0 + 1500) / 1000);
    QCOMPARE(ours.period, AD::hour);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("p1")), (t0 + 1000) + AD::hour * 1000);
    // Once only; and its end never goes again to a member who joins.
    QVERIFY(a.engine->ownPrivateTextWent(privateText(keyA, true, t0 + 1500, QStringLiteral("p1")), memberC).isEmpty());
    QVERIFY(a.engine->resendTo(groupId, keyA).isEmpty());

    const QByteArray authorB = QByteArray::fromHex(keyB.toLatin1());
    const QByteArray id = AD::textAnchor(0x5EC2E7A1);
    const QByteArray endB = AD::groupEndPacket(AD::kindPrivate, id, authorB, t0 / 1000, AD::day);
    // Two of B's private texts came; the end binds the newer, from B, to us alone.
    a.now = t0;
    a.engine->privateTextCame(privateText(keyB, false, t0, QStringLiteral("b1")));
    a.now = t0 + 2000;
    a.engine->privateTextCame(privateText(keyB, false, t0 + 2000, QStringLiteral("b2")));
    a.now = t0 + 3000;
    // Not to us alone, or relayed by C: dropped.
    a.engine->takeGroupEnd(groupId, keyB, endB, false, keyA);
    a.engine->takeGroupEnd(groupId, memberC, endB, true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b2")), qint64{0});
    a.engine->takeGroupEnd(groupId, keyB, endB, true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b2")), t0 + AD::day * 1000);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b1")), qint64{0});
    // A second end of the same id changes nothing: the author's first is final.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindPrivate, id, authorB, t0 / 1000, AD::hour), true,
                           keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b2")), t0 + AD::day * 1000);
    // Another id binds the one left without an anchor, while it came 60 s before or less.
    a.now = t0 + 60000;
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindPrivate, AD::textAnchor(7), authorB,
                                                             t0 / 1000, AD::week),
                           true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b1")), t0 + AD::week * 1000);
    // A text that came 61 s before takes none, and the end does not wait for a later one.
    a.now = t0 + 100000;
    a.engine->privateTextCame(privateText(keyB, false, t0 + 100000, QStringLiteral("b3")));
    a.now = t0 + 161000;
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindPrivate, AD::textAnchor(8), authorB,
                                                             t0 / 1000, AD::week),
                           true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b3")), qint64{0});
    a.engine->privateTextCame(privateText(keyB, false, t0 + 161000, QStringLiteral("b4")));
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b4")), qint64{0});
    // An end of kind 1 never binds a private text, nor kind 3 a text of the group.
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindText, AD::textAnchor(9), authorB, t0 / 1000,
                                                             AD::week),
                           true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b4")), qint64{0});
    a.keep(groupMessage(keyB, false, 10, t0 + 161000, QStringLiteral("g10")));
    a.engine->takeGroupEnd(groupId, keyB, AD::groupEndPacket(AD::kindPrivate, AD::textAnchor(10), authorB,
                                                             t0 / 1000, AD::week),
                           true, keyA);
    QCOMPARE(a.engine->expiresOf(QStringLiteral("g10")), qint64{0});
    // The end of kind 3 bound b4 instead, the newest without an anchor.
    QCOMPARE(a.engine->expiresOf(QStringLiteral("b4")), t0 + AD::week * 1000);
}

void TestAirAutoDeletePeople::theBookKeepsWhatTheEngineHolds()
{
    QTemporaryFile file;
    QVERIFY(file.open());
    file.close();
    auto db = std::shared_ptr<RawDatabase>{new RawDatabase{file.fileName(), {}, {}}};
    QVERIFY(DbUpgrader::createCurrentSchema(*db));
    {
        AutoDeleteBook book(db);
        AD::People::Hooks hooks;
        hooks.send = [](const QString&, const QByteArray&) { return true; };
        hooks.now = [] { return t0; };
        AD::People engine(book, keyA, hooks);
        engine.start();
        engine.change(keyB, AD::week, false);
        AD::Message ours;
        ours.entry = QStringLiteral("entry 'one'");
        ours.chat = keyB;
        ours.author = keyA;
        ours.ours = true;
        ours.timeMs = t0 + 1000;
        ours.arrivedMs = t0 + 1000;
        ours.anchor = QByteArray(32, '\x01');
        engine.stored(ours);
    }
    // Written through, read at the next start.
    AutoDeleteBook book(db);
    const QHash<QString, AD::Held> timers = book.timers();
    QCOMPARE(timers.size(), 1);
    const AD::Held held = timers.value(keyB);
    QCOMPARE(held.timer.period, AD::week);
    QCOMPARE(held.timer.version, qint64{1});
    QCOMPARE(held.timer.changer, AD::Changer::Me);
    QCOMPARE(held.timer.atMs, t0);
    QVERIFY(!held.confirmed);
    QCOMPARE(held.changes.size(), 1);
    QCOMPARE(held.changes.first().version, qint64{1});
    QCOMPARE(held.changes.first().period, AD::week);
    QCOMPARE(held.changes.first().atMs, t0);
    const QVector<AD::End> ends = book.ends();
    QCOMPARE(ends.size(), 1);
    QCOMPARE(ends.first().entry, QStringLiteral("entry 'one'"));
    QCOMPARE(ends.first().chat, keyB);
    QCOMPARE(ends.first().author, keyA);
    QCOMPARE(ends.first().anchor, QByteArray(32, '\x01'));
    QCOMPARE(ends.first().expiresMs, t0 + 1000 + AD::week * 1000);
    QVERIFY(ends.first().isFinal);
    // A file's place and stamp are kept with its end.
    AD::End fileEnd = ends.first();
    fileEnd.entry = QStringLiteral("file");
    fileEnd.kind = AD::kindFile;
    fileEnd.filePath = QStringLiteral("/Downloads/фото 'x'.jpg");
    fileEnd.fileBytes = 4000;
    fileEnd.fileModifiedMs = t0 + 900;
    book.putEnd(fileEnd);
    bool seen = false;
    for (const AD::End& end : book.ends()) {
        if (end.entry == QStringLiteral("file")) {
            seen = true;
            QCOMPARE(end.filePath, fileEnd.filePath);
            QCOMPARE(end.fileBytes, qint64{4000});
            QCOMPARE(end.fileModifiedMs, t0 + 900);
        }
    }
    QVERIFY(seen);
    book.dropEnd(QStringLiteral("file"));
    book.dropEnd(QStringLiteral("entry 'one'"));
    QVERIFY(book.ends().isEmpty());
    QCOMPARE(AutoDeleteBook::changesOf(QStringLiteral("1:60:5 bad 2:120:7")).size(), 2);
}

QTEST_GUILESS_MAIN(TestAirAutoDeletePeople)
#include "airautodeletepeople_test.moc"
