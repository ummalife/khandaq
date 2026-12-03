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

#include "src/model/air/airconversation.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmedia.h"
#include "src/model/air/airsounds.h"
#include "src/widget/air/airstrings.h"

#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QTimeZone>
#include <QTranslator>
#include <QtTest/QtTest>

#include <memory>

/**
 * The conversation's rules as plain values (redesign stage 2), with the vectors of
 * khandaq-ios/AntidoteTests/AirConversationModelTests.swift and the Android
 * AirConversationModelTest.java: the status of our messages, the runs of the transcript and the
 * day marks, the presence line, the hint and the length counter under the field, the key in
 * groups, the day strip and the best hours, and the store of hourly marks.
 */
class TestAirConversation : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void init();
    void cleanup();

    void statusFollowsTheMessageAndThePerson();
    void everyStatusHasItsIconAndWords();
    void seenComesOnlyToWhatLeftThisDevice();
    void aRunGoesOnForTheSameAuthorWithinFiveMinutesOfTheSameDay();
    void shortNameIsTheFirstWord();
    void hintNameIsTheWholeName();
    void aGroupNamesTheAuthorInFull();
    void anAuthorWithoutANameIsShownByTheStartOfTheirKey();
    void dayMarksSayTodayAndYesterdayThenTheDate();
    void linkFollowsTheReach();
    void presenceLineNamesTheLinkAndWhenThePersonCameOnline();
    void awayTextCountsInWordsThatAgreeWithTheNumber();
    void hintSaysWhatHappensToAMessageSentNow();
    void aContactNotLinkedIsSeenInTheFirstGroupThatShowsThem();
    void headerAndHintNameTheGroupWhileOnlyItShowsThePerson();
    void counterAppearsInTheLastTenthOfTheRoom();
    void theCounterCountsTheBytesAMessageEncodesTo();
    void trayHeadCountsTheMessages();
    void trayKeepsTheOrderTheMessagesWaited();
    void keyIsReadInGroupsOfFour();
    void dayStripCoversTheLastTwentyFourHours();
    void bestHoursNeedTwoDaysAndPickTheLongestRunSeenMostOften();
    void dayHintTriesTheBestHoursThenTheRuns();
    void localStoreFilesContactsUnderAHashAndKeepsMarksAcrossLaunches();
    void localStoreDropsHoursOlderThanAWeek();
    void localStoreTurnsTheOldMuteIntoForeverOnce();
    void localStoreKeepsAMuteForATime();
    void localStoreKeepsAChatsOwnSound();
    void blockListTakesKeysOnlyAndKeepsThemAcrossLaunches();
    void requestsFromABlockedKeyAreDroppedAndOthersStay();
    void removingAContactKeepsItsKeyBlocked();
    void waitingRequestsKeepTheirWordsAndTimeAcrossLaunches();
    void anAcceptedRequestKeepsItsTimeWithTheContactAcrossLaunches();
    void invitationsWaitUntilAnsweredAndGoWithTheirContact();
    void entryMarksKeepTheNewestAndGoWithTheirConversation();
    void groupIdsKeepTheNewestAndGoWithTheirConversation();
    void readReceiptsStayUntilTheContactGoes();
    void unreadCountsStayAcrossLaunchesUntilRead();
    void everyPluralTextAgreesWithItsNumberInEveryLanguage();
    void sizesCountInThousandsAsThePhonesDo();
    void aSizeThatRoundsUpTakesTheNextUnit();
    void sizesSpeakTheInterfaceLanguage();
    void aFileOverTheLimitSaysItsNameItsSizeAndTheLimit();
    void aFileWithoutRoomOrOverALimitSaysWhy();

private:
    void use(const QString& language);
    QDateTime date(int year, int month, int day, int hour, int minute) const;
    qint64 hourStart(int year, int month, int day, int hour) const;

    QTimeZone zone{QByteArrayLiteral("Europe/Istanbul")};
    std::unique_ptr<QTranslator> translator;
};

void TestAirConversation::initTestCase()
{
    Q_INIT_RESOURCE(translations);
    QVERIFY(zone.isValid());
}

void TestAirConversation::init()
{
    use(QStringLiteral("en"));
}

void TestAirConversation::cleanup()
{
    if (translator) {
        QCoreApplication::removeTranslator(translator.get());
        translator.reset();
    }
}

void TestAirConversation::use(const QString& language)
{
    cleanup();
    translator.reset(new QTranslator);
    QVERIFY2(translator->load(language, QStringLiteral(":translations/")), qPrintable(language));
    QCoreApplication::installTranslator(translator.get());
}

QDateTime TestAirConversation::date(int year, int month, int day, int hour, int minute) const
{
    return QDateTime(QDate(year, month, day), QTime(hour, minute), zone);
}

qint64 TestAirConversation::hourStart(int year, int month, int day, int hour) const
{
    return date(year, month, day, hour, 0).toSecsSinceEpoch();
}

void TestAirConversation::statusFollowsTheMessageAndThePerson()
{
    using Air::EntryStatus;
    QCOMPARE(Air::outgoingTextStatus(false, false, false, false), EntryStatus::Transit);
    QCOMPARE(Air::outgoingTextStatus(false, false, false, true), EntryStatus::Sending);
    QCOMPARE(Air::outgoingTextStatus(false, false, true, true), EntryStatus::Sent);
    QCOMPARE(Air::outgoingTextStatus(false, true, true, false), EntryStatus::Delivered);
    // Notes for yourself go nowhere and carry no mark.
    QCOMPARE(Air::outgoingTextStatus(true, true, false, false), EntryStatus::None);

    // A message the delivery gave up on is not sent, whether the person is online or not.
    QCOMPARE(Air::directTextStatus(false, false, true, true, true), EntryStatus::Failed);
    QCOMPARE(Air::directTextStatus(false, false, true, true, false), EntryStatus::Failed);
    QCOMPARE(Air::directTextStatus(false, true, false, true, false), EntryStatus::Delivered);
    QCOMPARE(Air::directTextStatus(false, false, false, true, false), EntryStatus::Transit);
    QCOMPARE(Air::directTextStatus(true, false, true, true, true), EntryStatus::None);

    // 0.2.56: our text in a group is in transit while it waits on this device. KHANDAQ
    // (30.11.2026): one check once it went, two once a member confirmed it, as on the phones; our
    // private message to a member keeps one check, whoever confirms what.
    QCOMPARE(Air::groupTextStatus(true, false, false, 0), EntryStatus::Transit);
    QCOMPARE(Air::groupTextStatus(false, false, false, 0), EntryStatus::Sent);
    QCOMPARE(Air::groupTextStatus(false, false, false, 1), EntryStatus::Delivered);
    QCOMPARE(Air::groupTextStatus(false, false, false, 3), EntryStatus::Delivered);
    QCOMPARE(Air::groupTextStatus(false, false, true, 0), EntryStatus::Sent);
    QCOMPARE(Air::groupTextStatus(false, false, true, 2), EntryStatus::Sent);
    QCOMPARE(Air::groupTextStatus(false, true, false, 0), EntryStatus::Failed);
    QCOMPARE(Air::groupTextStatus(true, true, false, 0), EntryStatus::Failed);
    // A receipt counts for nothing while the text waits or after it failed.
    QCOMPARE(Air::groupTextStatus(true, false, false, 1), EntryStatus::Transit);
    QCOMPARE(Air::groupTextStatus(false, true, false, 1), EntryStatus::Failed);

    // The list row says the same as the conversation.
    QCOMPARE(Air::rowDelivery(EntryStatus::Transit), Air::Delivery::Transit);
    QCOMPARE(Air::rowDelivery(EntryStatus::Sending), Air::Delivery::Transit);
    QCOMPARE(Air::rowDelivery(EntryStatus::Sent), Air::Delivery::Sent);
    QCOMPARE(Air::rowDelivery(EntryStatus::Delivered), Air::Delivery::Delivered);
    QCOMPARE(Air::rowDelivery(EntryStatus::Failed), Air::Delivery::Failed);
    QCOMPARE(Air::rowDelivery(EntryStatus::None), Air::Delivery::None);
}

void TestAirConversation::everyStatusHasItsIconAndWords()
{
    using Air::EntryStatus;
    QCOMPARE(Air::statusIconName(EntryStatus::Transit), QStringLiteral("clock"));
    QCOMPARE(Air::statusIconName(EntryStatus::Sending), QStringLiteral("clock"));
    QCOMPARE(Air::statusIconName(EntryStatus::Sent), QStringLiteral("check"));
    QCOMPARE(Air::statusIconName(EntryStatus::Delivered), QStringLiteral("check-double"));
    QCOMPARE(Air::statusIconName(EntryStatus::Failed), QStringLiteral("alert"));
    QVERIFY(Air::statusIconName(EntryStatus::None).isEmpty());
    QCOMPARE(AirStrings::statusText(EntryStatus::Failed), QStringLiteral("not sent"));
    QCOMPARE(AirStrings::statusText(EntryStatus::Transit), QStringLiteral("in transit"));
    QVERIFY(AirStrings::statusText(EntryStatus::None).isEmpty());
}

void TestAirConversation::seenComesOnlyToWhatLeftThisDevice()
{
    using Air::Delivery;
    using Air::EntryStatus;
    // KHANDAQ (0.2.57): read receipts, protocol v1. Seen implies delivered: a sent message the
    // person has seen shows seen, its receipt of delivery lost or not.
    QCOMPARE(Air::seenStatus(EntryStatus::Sent, true), EntryStatus::Seen);
    QCOMPARE(Air::seenStatus(EntryStatus::Delivered, true), EntryStatus::Seen);
    QCOMPARE(Air::seenStatus(EntryStatus::Sent, false), EntryStatus::Sent);
    QCOMPARE(Air::seenStatus(EntryStatus::Delivered, false), EntryStatus::Delivered);
    // What waits here, or broke, is never seen; neither is what has no mark (theirs, notes). A
    // group sends no read receipts: the transcript of a group asks for none (ChatWidget::statusOf).
    QCOMPARE(Air::seenStatus(EntryStatus::Transit, true), EntryStatus::Transit);
    QCOMPARE(Air::seenStatus(EntryStatus::Sending, true), EntryStatus::Sending);
    QCOMPARE(Air::seenStatus(EntryStatus::Failed, true), EntryStatus::Failed);
    QCOMPARE(Air::seenStatus(EntryStatus::None, true), EntryStatus::None);

    QCOMPARE(Air::statusIconName(EntryStatus::Seen), QStringLiteral("check-double"));
    QCOMPARE(Air::rowDelivery(EntryStatus::Seen), Delivery::Seen);
    QCOMPARE(AirStrings::statusText(EntryStatus::Seen), QStringLiteral("seen"));
    QCOMPARE(AirStrings::deliveryText(Delivery::Seen), QStringLiteral("seen"));

    // The list row by the same rule.
    QCOMPARE(Air::seenDelivery(Delivery::Sent, true), Delivery::Seen);
    QCOMPARE(Air::seenDelivery(Delivery::Delivered, true), Delivery::Seen);
    QCOMPARE(Air::seenDelivery(Delivery::Delivered, false), Delivery::Delivered);
    QCOMPARE(Air::seenDelivery(Delivery::Transit, true), Delivery::Transit);
    QCOMPARE(Air::seenDelivery(Delivery::Failed, true), Delivery::Failed);
    QCOMPARE(Air::seenDelivery(Delivery::None, true), Delivery::None);

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::statusText(EntryStatus::Seen), QStringLiteral("прочитано"));
    QCOMPARE(AirStrings::deliveryText(Delivery::Seen), QStringLiteral("прочитано"));
}

void TestAirConversation::aRunGoesOnForTheSameAuthorWithinFiveMinutesOfTheSameDay()
{
    const QDateTime start = date(2026, 11, 11, 12, 0);
    const Air::RunKey first{QStringLiteral("peer"), start, true};
    const Air::RunKey soon{QStringLiteral("peer"), start.addSecs(4 * 60), true};
    // KHANDAQ (01.12.2026, #102): less than five minutes after the one before.
    const Air::RunKey justInTime{QStringLiteral("peer"), start.addSecs(299), true};
    const Air::RunKey fiveMinutes{QStringLiteral("peer"), start.addSecs(300), true};
    const Air::RunKey late{QStringLiteral("peer"), start.addSecs(6 * 60), true};
    const Air::RunKey other{QString(), start.addSecs(60), true};
    const Air::RunKey file{QStringLiteral("peer"), start.addSecs(60), false};

    QVERIFY(Air::startsRun(first, nullptr));
    QVERIFY(!Air::startsRun(soon, &first));
    QVERIFY(!Air::startsRun(justInTime, &first));
    QVERIFY(Air::startsRun(fiveMinutes, &first));
    QVERIFY(Air::startsRun(late, &first));
    QVERIFY(Air::startsRun(other, &first));
    // A file, a photo and a call take part: until now they ended a run.
    QVERIFY(!Air::startsRun(soon, &file));
    QVERIFY(!Air::startsRun(file, &first));

    const Air::RunKey beforeMidnight{QStringLiteral("peer"), date(2026, 11, 10, 23, 58), true};
    const Air::RunKey afterMidnight{QStringLiteral("peer"), date(2026, 11, 11, 0, 1), true};
    QVERIFY(Air::startsRun(afterMidnight, &beforeMidnight));
}

void TestAirConversation::shortNameIsTheFirstWord()
{
    QCOMPARE(Air::shortName(QStringLiteral("  Yusuf Karimov ")), QStringLiteral("Yusuf"));
    QCOMPARE(Air::shortName(QStringLiteral("Amina")), QStringLiteral("Amina"));
    QCOMPARE(Air::shortName(QString()), QString());
}

/**
 * Inbox #80: one person as two contacts, "Isa Windows" and "Isa MacOS", told apart under the
 * field.
 */
void TestAirConversation::hintNameIsTheWholeName()
{
    QCOMPARE(Air::hintName(QStringLiteral("Isa Windows")), QStringLiteral("Isa Windows"));
    QCOMPARE(Air::hintName(QStringLiteral("  Isa MacOS \n")), QStringLiteral("Isa MacOS"));
    QCOMPARE(Air::hintName(QStringLiteral("Amina")), QStringLiteral("Amina"));
    QCOMPARE(Air::hintName(QStringLiteral("مريم عبد الله ")), QStringLiteral("مريم عبد الله"));
    QCOMPARE(Air::hintName(QStringLiteral("   ")), QString());
    QCOMPARE(Air::hintName(QString()), QString());
}

/**
 * @brief 0.2.56: in a group the author is named in full over each run, as the other apps do:
 * "QA Desk A" and "QA Desk B" were both "QA" there. A person is still named by the first word.
 */
void TestAirConversation::aGroupNamesTheAuthorInFull()
{
    QCOMPARE(Air::authorName(QStringLiteral(" QA Desk A "), false), QStringLiteral("QA Desk A"));
    QCOMPARE(Air::authorName(QStringLiteral("مريم عبد الله"), false), QStringLiteral("مريم عبد الله"));
    QCOMPARE(Air::authorName(QStringLiteral("Yusuf Karimov"), true), QStringLiteral("Yusuf"));
    QCOMPARE(Air::authorName(QString(), false), QString());
}

/**
 * @brief 0.2.63: a member relays a text of an author the group does not know yet: no name, or the
 * key as the name of a member who set none, is none, and the fallback label stands for them.
 * KHANDAQ (names, 30.11.2026): so are a name that shows nothing, a placeholder, the labels older
 * versions kept for none and the fallback label itself; "Member #A1B2C3", the end of the key,
 * replaces the start of it (NAMES.md §5.2).
 */
void TestAirConversation::anAuthorWithoutANameIsShownByTheStartOfTheirKey()
{
    const QString key = QStringLiteral(
        "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    QVERIFY(Air::authorUnnamed(QString(), key));
    QVERIFY(Air::authorUnnamed(QStringLiteral("  "), key));
    QVERIFY(Air::authorUnnamed(key, key));
    QVERIFY(Air::authorUnnamed(key.toLower(), key));
    QVERIFY(!Air::authorUnnamed(QStringLiteral("QA Droid B"), key));
    QVERIFY(Air::authorUnnamed(key.left(8), key));
    QVERIFY(Air::authorUnnamed(key.right(6), key));
    QVERIFY(Air::authorUnnamed(QStringLiteral("\u200B\u200B\u202E"), key));
    QVERIFY(Air::authorUnnamed(QStringLiteral("Khandaq"), key));
    QVERIFY(Air::authorUnnamed(QStringLiteral("Member #9E2A71"), key));
    QVERIFY(Air::authorUnnamed(QStringLiteral("Contact #9E2A71"), key));
    // The suffix of another key is no label of this one.
    QVERIFY(!Air::authorUnnamed(QStringLiteral("Member #000000"), key));
    QVERIFY(!Air::authorUnnamed(QStringLiteral("Isa #9E2A71"), key));
    QCOMPARE(Air::unnamedAuthorName(key), QStringLiteral("Member #9E2A71"));
    QCOMPARE(Air::unnamedAuthorName(key.toLower()), QStringLiteral("Member #9E2A71"));
}

void TestAirConversation::dayMarksSayTodayAndYesterdayThenTheDate()
{
    const QDate today(2026, 11, 11);
    const QLocale english(QStringLiteral("en_US"));
    QCOMPARE(AirStrings::dayMarkText(QDate(2026, 11, 11), today, english), QStringLiteral("Today"));
    QCOMPARE(AirStrings::dayMarkText(QDate(2026, 11, 10), today, english),
             QStringLiteral("Yesterday"));
    const QString older = AirStrings::dayMarkText(QDate(2026, 11, 2), today, english);
    QVERIFY2(older.contains(QLatin1Char('2')), qPrintable(older));
    QVERIFY2(!older.contains(QStringLiteral("2026")), qPrintable(older));
    QVERIFY(AirStrings::dayMarkText(QDate(2025, 3, 2), today, english).contains(QStringLiteral("2025")));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::dayMarkText(QDate(2026, 11, 11), today, QLocale(QStringLiteral("ru"))),
             QStringLiteral("Сегодня"));
    QCOMPARE(AirStrings::dayMarkText(QDate(2026, 11, 2), today, QLocale(QStringLiteral("ru"))),
             QStringLiteral("2 ноября"));

    // Arabic dates in the Arabic-Indic digits of the language (DESIGN.md, Digits).
    use(QStringLiteral("ar"));
    const QString arabic =
        AirStrings::dayMarkText(QDate(2026, 11, 2), today, QLocale(QStringLiteral("ar")));
    QVERIFY2(arabic.contains(QStringLiteral("٢")) && !arabic.contains(QLatin1Char('2')),
             qPrintable(arabic));
}

void TestAirConversation::linkFollowsTheReach()
{
    QCOMPARE(Air::linkState(Air::Reach::direct()), Air::LinkState::Direct);
    QCOMPARE(Air::linkState(Air::Reach::relay()), Air::LinkState::Relay);
    QCOMPARE(Air::linkState(Air::Reach::away(60)), Air::LinkState::None);
    QCOMPARE(Air::linkState(Air::Reach::pending()), Air::LinkState::None);
    QCOMPARE(AirStrings::linkText(Air::LinkState::Relay), QStringLiteral("link via a relay"));
}

void TestAirConversation::presenceLineNamesTheLinkAndWhenThePersonCameOnline()
{
    const QString since = QStringLiteral("9:40");
    QCOMPARE(AirStrings::presenceText(Air::Reach::direct(), since, false),
             QStringLiteral("online since 9:40, direct link"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::relay(), QString(), false),
             QStringLiteral("online, via a relay"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::direct(), since, true), QStringLiteral("typing"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::pending(), QString(), false),
             QStringLiteral("waiting for a reply to the request"));
    // Typing shows only while the person is online.
    QCOMPARE(AirStrings::presenceText(Air::Reach::away(25 * 60), QString(), true),
             QStringLiteral("offline for 25 minutes"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::direct(), since, false),
             QStringLiteral("в сети с 9:40, связь напрямую"));
}

void TestAirConversation::awayTextCountsInWordsThatAgreeWithTheNumber()
{
    QCOMPARE(AirStrings::awayText(30), QStringLiteral("offline for under a minute"));
    QCOMPARE(AirStrings::awayText(60), QStringLiteral("offline for 1 minute"));
    QCOMPARE(AirStrings::awayText(25 * 60), QStringLiteral("offline for 25 minutes"));
    QCOMPARE(AirStrings::awayText(3 * 3600), QStringLiteral("offline for 3 hours"));
    QCOMPARE(AirStrings::awayText(2 * 86400), QStringLiteral("offline for 2 days"));
    QCOMPARE(AirStrings::awayText(9 * 86400), QStringLiteral("offline for over a week"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::awayText(21 * 60), QStringLiteral("не в сети 21 минуту"));
    QCOMPARE(AirStrings::awayText(25 * 60), QStringLiteral("не в сети 25 минут"));
    QCOMPARE(AirStrings::awayText(2 * 3600), QStringLiteral("не в сети 2 часа"));
    QCOMPARE(AirStrings::awayText(5 * 86400), QStringLiteral("не в сети 5 дней"));

    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::awayText(2 * 60), QStringLiteral("غير متصل منذ 2 دقيقتين"));
}

void TestAirConversation::hintSaysWhatHappensToAMessageSentNow()
{
    using Hint = Air::ComposeHint;
    const Hint live = Hint::make(false, true, Air::Reach::direct());
    QCOMPARE(AirStrings::composeHintText(live, QStringLiteral("Amina")),
             QStringLiteral("Goes right away: \u2068Amina\u2069 is online"));
    QCOMPARE(live.dot, Hint::Dot::Live);

    const Hint waiting = Hint::make(false, true, Air::Reach::away(1500));
    QCOMPARE(AirStrings::composeHintText(waiting, QStringLiteral("Yusuf")),
             QStringLiteral("Waits in transit: \u2068Yusuf\u2069 is offline. "
                            "It will go on its own"));
    QCOMPARE(waiting.dot, Hint::Dot::Transit);

    // Inbox #80: the line names the person in full, as the header does (ChatForm::refreshHead).
    const QString isaWindows = Air::hintName(QStringLiteral(" Isa Windows "));
    const QString isaMac = Air::hintName(QStringLiteral("Isa MacOS"));
    QCOMPARE(AirStrings::composeHintText(live, isaWindows),
             QStringLiteral("Goes right away: \u2068Isa Windows\u2069 is online"));
    QCOMPARE(AirStrings::composeHintText(waiting, isaMac),
             QStringLiteral("Waits in transit: \u2068Isa MacOS\u2069 is offline. "
                            "It will go on its own"));

    const Hint saved = Hint::make(true, false, Air::Reach::local());
    QCOMPARE(AirStrings::composeHintText(saved, QString()),
             QStringLiteral("The note stays only on this device"));
    QCOMPARE(saved.dot, Hint::Dot::None);

    QVERIFY(
        AirStrings::composeHintText(Hint::make(false, false, Air::Reach::local()), QString()).isEmpty());

    // While our own node is not linked, the line speaks for it whoever the other side is; nothing
    // is refused, the message waits in transit (DESIGN.md, "Network state on the phone").
    const Hint connecting =
        Hint::make(false, true, Air::Reach::direct(), Air::NetworkState::Connecting);
    QCOMPARE(connecting.kind, Hint::Kind::SelfConnecting);
    QCOMPARE(connecting.dot, Hint::Dot::Transit);
    QCOMPARE(AirStrings::composeHintText(connecting, QStringLiteral("Amina")),
             QStringLiteral("Waits in transit: the app is connecting. It will go on its own"));
    // KHANDAQ (28.11.2026, C5): on a restricted network the app keeps connecting, more slowly.
    const Hint restricted =
        Hint::make(false, true, Air::Reach::direct(), Air::NetworkState::Restricted);
    QCOMPARE(restricted.kind, Hint::Kind::SelfConnecting);
    QCOMPARE(restricted.dot, Hint::Dot::Transit);
    const Hint noNetwork = Hint::make(false, true, Air::Reach::away(1500), Air::NetworkState::Offline);
    QCOMPARE(noNetwork.kind, Hint::Kind::SelfOffline);
    QCOMPARE(noNetwork.dot, Hint::Dot::Transit);
    QCOMPARE(AirStrings::composeHintText(noNetwork, QStringLiteral("Yusuf")),
             QStringLiteral(
                 "Waits in transit: this computer has no network. It will go on its own"));
    // Online, over a relay as well, the person's state speaks again.
    QCOMPARE(Hint::make(false, true, Air::Reach::direct(), Air::NetworkState::Relay).kind,
             Hint::Kind::Live);
    QCOMPARE(Hint::make(false, true, Air::Reach::away(1500), Air::NetworkState::Direct).kind,
             Hint::Kind::Wait);
    // Notes stay on this device and a removed contact has no line, whatever the node does.
    QCOMPARE(Hint::make(true, false, Air::Reach::local(), Air::NetworkState::Offline).kind,
             Hint::Kind::Saved);
    QVERIFY(AirStrings::composeHintText(Hint::make(false, false, Air::Reach::local(),
                                                   Air::NetworkState::Connecting),
                                        QString())
                .isEmpty());

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::composeHintText(Hint::make(false, true, Air::Reach::relay()),
                                         QStringLiteral("Амина")),
             QStringLiteral("Уйдёт сразу: \u2068Амина\u2069 в сети"));
    QCOMPARE(AirStrings::composeHintText(Hint::make(false, true, Air::Reach::pending()),
                                         QStringLiteral("Юсуф")),
             QStringLiteral("Подождёт в пути: \u2068Юсуф\u2069 не в сети. Уйдёт само"));
    QCOMPARE(AirStrings::composeHintText(saved, QString()),
             QStringLiteral("Заметка останется только на этом устройстве"));
    QCOMPARE(AirStrings::composeHintText(connecting, QStringLiteral("Амина")),
             QStringLiteral("Подождёт в пути: приложение подключается. Уйдёт само"));
    QCOMPARE(AirStrings::composeHintText(noNetwork, QStringLiteral("Юсуф")),
             QStringLiteral("Подождёт в пути: у компьютера нет сети. Уйдёт само"));
    // The translations, kept under the note that %1 is the whole name.
    QCOMPARE(AirStrings::composeHintText(live, isaWindows),
             QStringLiteral("Уйдёт сразу: \u2068Isa Windows\u2069 в сети"));
    QCOMPARE(AirStrings::composeHintText(waiting, isaMac),
             QStringLiteral("Подождёт в пути: \u2068Isa MacOS\u2069 не в сети. Уйдёт само"));
    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::composeHintText(live, isaWindows),
             QStringLiteral("ستُرسل فورًا: \u2068Isa Windows\u2069 متصل"));
    QCOMPARE(AirStrings::composeHintText(waiting, isaMac),
             QStringLiteral("ستنتظر في الطريق: \u2068Isa MacOS\u2069 غير متصل. ستُرسل تلقائيًا"));
    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::composeHintText(live, isaWindows),
             QStringLiteral("会立即发出：\u2068Isa Windows\u2069 在线"));
    QCOMPARE(AirStrings::composeHintText(waiting, isaMac),
             QStringLiteral("将在传送中等待：\u2068Isa MacOS\u2069 不在线，之后会自动发出"));
}

/**
 * Inbox #81: a contact met in a group as a member, with no link of their own yet, is seen in the
 * first group of the chat list we are connected to in which that member is online.
 */
void TestAirConversation::aContactNotLinkedIsSeenInTheFirstGroupThatShowsThem()
{
    using Sighting = Air::GroupSighting;
    const auto group = [](const char* name, bool connected, bool memberOnline) {
        Sighting sighting;
        sighting.name = QString::fromLatin1(name);
        sighting.connected = connected;
        sighting.memberOnline = memberOnline;
        return sighting;
    };
    const QVector<Sighting> groups{group("Not connected", false, true),
                                   group("Member offline", true, false),
                                   group("Family", true, true), group("Work", true, true)};

    // Not linked: away, never answered, or still connecting.
    QCOMPARE(Air::groupSeenIn(Air::Reach::away(600), groups), 2);
    QCOMPARE(Air::groupSeenIn(Air::Reach::pending(), groups), 2);
    QCOMPARE(Air::groupSeenIn(Air::Reach::connecting(), groups), 2);
    QCOMPARE(Air::groupSeenIn(Air::Reach::awayLongAgo(), groups.mid(3)), 0);
    // A link of their own, direct or through a relay: no group.
    QCOMPARE(Air::groupSeenIn(Air::Reach::direct(), groups), -1);
    QCOMPARE(Air::groupSeenIn(Air::Reach::relay(), groups), -1);
    // A group we are not connected to, or in which the member is offline, does not show them.
    QCOMPARE(Air::groupSeenIn(Air::Reach::away(600), groups.mid(0, 2)), -1);
    QCOMPARE(Air::groupSeenIn(Air::Reach::away(600), {group("Off", false, false)}), -1);
    // Met in no group.
    QCOMPARE(Air::groupSeenIn(Air::Reach::away(600), {}), -1);

    // The line under the field: the message waits for the direct link, with the dot of waiting.
    using Hint = Air::ComposeHint;
    const Hint link =
        Hint::make(false, true, Air::Reach::away(600), Air::NetworkState::Direct, true);
    QCOMPARE(link.kind, Hint::Kind::WaitLink);
    QCOMPARE(link.dot, Hint::make(false, true, Air::Reach::away(600)).dot);
    QCOMPARE(link.dot, Hint::Dot::Transit);
    QCOMPARE(Hint::make(false, true, Air::Reach::away(600)).kind, Hint::Kind::Wait);
    // A link of their own, our own node off the network, a removed contact, notes: as before.
    QCOMPARE(Hint::make(false, true, Air::Reach::direct(), Air::NetworkState::Direct, true).kind,
             Hint::Kind::Live);
    QCOMPARE(Hint::make(false, true, Air::Reach::away(600), Air::NetworkState::Offline, true).kind,
             Hint::Kind::SelfOffline);
    QCOMPARE(Hint::make(false, false, Air::Reach::away(600), Air::NetworkState::Direct, true).kind,
             Hint::Kind::Empty);
    QCOMPARE(Hint::make(true, true, Air::Reach::local(), Air::NetworkState::Direct, true).kind,
             Hint::Kind::Saved);
}

/** Inbox #81: the words of the header and of the line under the field, in every language. */
void TestAirConversation::headerAndHintNameTheGroupWhileOnlyItShowsThePerson()
{
    using Hint = Air::ComposeHint;
    const Hint link =
        Hint::make(false, true, Air::Reach::away(600), Air::NetworkState::Direct, true);
    const QString family = QStringLiteral("Family");
    const QString isa = Air::hintName(QStringLiteral("Isa Windows"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::away(600), QString(), false, family),
             QStringLiteral("online in «\u2068Family\u2069»"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::pending(), QString(), false, family),
             QStringLiteral("online in «\u2068Family\u2069»"));
    // Linked: the link and the time, typing, as before; no group, as before.
    QCOMPARE(AirStrings::presenceText(Air::Reach::direct(), QStringLiteral("9:40"), false, family),
             QStringLiteral("online since 9:40, direct link"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::relay(), QString(), true, family),
             QStringLiteral("typing"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::away(25 * 60), QString(), false, QString()),
             QStringLiteral("offline for 25 minutes"));
    QCOMPARE(AirStrings::composeHintText(link, isa),
             QStringLiteral("Waits in transit: the direct link with \u2068Isa Windows\u2069 "
                            "is not up yet. It will go on its own"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::away(600), QString(), false, family),
             QStringLiteral("в сети в группе «\u2068Family\u2069»"));
    QCOMPARE(AirStrings::composeHintText(link, isa),
             QStringLiteral("Подождёт в пути: личная связь с \u2068Isa Windows\u2069 "
                            "ещё не установлена. Уйдёт само"));
    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::away(600), QString(), false, family),
             QStringLiteral("متصل في المجموعة «\u2068Family\u2069»"));
    QCOMPARE(AirStrings::composeHintText(link, isa),
             QStringLiteral("ستنتظر في الطريق: لم يُنشأ الاتصال المباشر مع "
                            "\u2068Isa Windows\u2069 بعد. ستُرسل تلقائيًا"));
    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::presenceText(Air::Reach::away(600), QString(), false, family),
             QStringLiteral("在群组「\u2068Family\u2069」中在线"));
    QCOMPARE(AirStrings::composeHintText(link, isa),
             QStringLiteral("将在传送中等待：与 \u2068Isa Windows\u2069 的直连尚未建立，之后会自动发出"));
}

void TestAirConversation::counterAppearsInTheLastTenthOfTheRoom()
{
    QCOMPARE(Air::composeLimitBytes, 1334);
    QVERIFY(!Air::composeRoom(0).shown);
    QVERIFY(!Air::composeRoom(1200).shown);
    QCOMPARE(Air::composeRoom(1201).left, 133);
    QVERIFY(Air::composeRoom(1201).shown);
    QCOMPARE(Air::composeRoom(1334).left, 0);
    QVERIFY(Air::composeRoom(1334).shown);
    QCOMPARE(Air::composeRoom(1340).left, -6);
    // The desktop counts against its own core limit, by the same rule.
    QVERIFY(!Air::composeRoom(1189, 1322).shown);
    QCOMPARE(Air::composeRoom(1190, 1322).left, 132);
    QVERIFY(Air::composeRoom(1190, 1322).shown);

    QCOMPARE(AirStrings::composeCounterText(1), QStringLiteral("1 byte left"));
    QCOMPARE(AirStrings::composeCounterText(120), QStringLiteral("120 bytes left"));
    QCOMPARE(AirStrings::composeCounterText(-6),
             QStringLiteral("6 bytes over one message: it goes in parts"));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::composeCounterText(1), QStringLiteral("остался 1 байт"));
    QCOMPARE(AirStrings::composeCounterText(3), QStringLiteral("осталось 3 байта"));
    QCOMPARE(AirStrings::composeCounterText(120), QStringLiteral("осталось 120 байт"));
    QCOMPARE(AirStrings::composeCounterText(-6),
             QStringLiteral("на 6 байт больше одного сообщения: уйдёт частями"));
}

/**
 * @brief KHANDAQ (parity 28.11.2026): the counter under the field counts the bytes of the text in
 * UTF-8 without encoding it at each key, to the byte that the message takes, half pairs of code
 * units included.
 */
void TestAirConversation::theCounterCountsTheBytesAMessageEncodesTo()
{
    const QChar high(0xD83D);
    const QChar low(0xDE00);
    const QString texts[] = {QString(),
                             QStringLiteral("Salam, see you at five"),
                             QStringLiteral("Ассаляму алейкум, до встречи"),
                             QStringLiteral("词 한 كلمة \u00A0\u2028"),
                             QString::fromUtf8("\xF0\x9F\x98\x80 \xF0\x9F\x91\xA8\xE2\x80\x8D\xF0\x9F\x91\xA9"),
                             QString(high),
                             QString(low),
                             QStringLiteral("a") + high + QStringLiteral("b"),
                             QString(low) + high + low + high,
                             QString(QChar(0x7F)) + QChar(0x80) + QChar(0x7FF) + QChar(0x800)
                                 + QChar(0xFFFF)};
    for (const QString& text : texts) {
        QCOMPARE(Air::utf8Length(text), text.toUtf8().size());
    }
    QString long30k;
    for (int i = 0; i < 1000; ++i) {
        long30k += QStringLiteral("Line %1 по-русски \U0001F600 ").arg(i);
    }
    QCOMPARE(Air::utf8Length(long30k), long30k.toUtf8().size());
}

void TestAirConversation::trayHeadCountsTheMessages()
{
    QCOMPARE(AirStrings::trayHeadText(1), QStringLiteral("In transit: 1 message"));
    QCOMPARE(AirStrings::trayHeadText(3), QStringLiteral("In transit: 3 messages"));
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::trayHeadText(3), QStringLiteral("В пути: 3 сообщения"));
    QCOMPARE(AirStrings::trayHeadText(5), QStringLiteral("В пути: 5 сообщений"));
    QCOMPARE(AirStrings::text(AirStrings::Text::TransitFlag).arg(3), QStringLiteral("3 в пути"));
    use(QStringLiteral("ar"));
    QCOMPARE(AirStrings::trayHeadText(2), QStringLiteral("في الطريق: 2 رسالتان"));
    QCOMPARE(AirStrings::trayHeadText(3), QStringLiteral("في الطريق: 3 رسائل"));
}

void TestAirConversation::trayKeepsTheOrderTheMessagesWaited()
{
    QCOMPARE(Air::leftTray({4, 7, 9}, {7}), (QVector<qint64>{4, 9}));
    QCOMPARE(Air::leftTray({4, 7}, {}), (QVector<qint64>{4, 7}));
    QVERIFY(Air::leftTray({}, {1}).isEmpty());
    QCOMPARE(Air::trayDetail(true, true), Air::TrayDetail::Live);
    QCOMPARE(Air::trayDetail(false, true), Air::TrayDetail::Push);
    QCOMPARE(Air::trayDetail(false, false), Air::TrayDetail::Plain);
}

void TestAirConversation::keyIsReadInGroupsOfFour()
{
    const QString key =
        QStringLiteral("7f3a91c05d2e8b4416a9c3e07d5f2b8164e0a3c9d7b25f1e8a4c6d0b3f9e2a71");
    const QStringList groups = Air::keyGroups(key);
    QCOMPARE(groups.size(), 16);
    QCOMPARE(groups.first(), QStringLiteral("7F3A"));
    QCOMPARE(groups.last(), QStringLiteral("2A71"));
    const QStringList lines = Air::keyLines(key).split(QLatin1Char('\n'));
    QCOMPARE(lines.size(), 4);
    QCOMPARE(lines.at(0), QStringLiteral("7F3A 91C0 5D2E 8B44"));
    QVERIFY(Air::keyGroups(QString()).isEmpty());
}

void TestAirConversation::dayStripCoversTheLastTwentyFourHours()
{
    const QDateTime now = date(2026, 11, 11, 10, 30);
    // Yesterday 22:00 is still within the last day; yesterday 8:00 is not (today's 8:00 took its
    // cell).
    const QSet<qint64> hours{hourStart(2026, 11, 11, 9), hourStart(2026, 11, 11, 10),
                             hourStart(2026, 11, 10, 22), hourStart(2026, 11, 10, 8)};
    const Air::DayStrip strip = Air::DayStrip::make(hours, now);
    QCOMPARE(strip.nowHour, 10);
    QCOMPARE(strip.online.size(), 24);
    QVERIFY(strip.online.at(9));
    QVERIFY(strip.online.at(10));
    QVERIFY(strip.online.at(22));
    QVERIFY(!strip.online.at(8));
    QVERIFY(strip.hasMarks());
    QCOMPARE(strip.ranges(), (QVector<QPair<int, int>>{{9, 11}, {22, 23}}));

    const Air::DayStrip empty = Air::DayStrip::make({}, now);
    QVERIFY(!empty.hasMarks());
    const QLocale english(QStringLiteral("en_US"));
    QCOMPARE(AirStrings::dayStripSpokenText(empty, english, false), QStringLiteral("no marks"));
    QCOMPARE(AirStrings::dayStripSpokenText(strip, english, true),
             QStringLiteral("online 9:00 to 11:00 and 22:00 to 23:00. Online now"));

    QCOMPARE(Air::hourStart(date(2026, 11, 11, 10, 30)), hourStart(2026, 11, 11, 10));
}

void TestAirConversation::bestHoursNeedTwoDaysAndPickTheLongestRunSeenMostOften()
{
    const QDateTime now = date(2026, 11, 11, 12, 0);
    int from = -1;
    int to = -1;
    QVERIFY(!Air::bestHours({hourStart(2026, 11, 11, 9)}, now, &from, &to));

    QSet<qint64> hours;
    for (int day = 6; day <= 10; ++day) {
        for (int hour = 19; hour <= 21; ++hour) {
            hours.insert(hourStart(2026, 11, day, hour));
        }
    }
    hours.insert(hourStart(2026, 11, 10, 7));
    QVERIFY(Air::bestHours(hours, now, &from, &to));
    QCOMPARE(from, 19);
    QCOMPARE(to, 22);

    // Marks older than a week do not count.
    QVERIFY(!Air::bestHours({hourStart(2026, 10, 1, 19), hourStart(2026, 10, 2, 19)}, now, &from, &to));

    // Online around the clock: no "best time".
    QSet<qint64> allDay;
    for (int day = 9; day <= 10; ++day) {
        for (int hour = 0; hour < 24; ++hour) {
            allDay.insert(hourStart(2026, 11, day, hour));
        }
    }
    QVERIFY(!Air::bestHours(allDay, now, &from, &to));
}

void TestAirConversation::dayHintTriesTheBestHoursThenTheRuns()
{
    const QDateTime now = date(2026, 11, 11, 10, 30);
    const Air::DayStrip strip =
        Air::DayStrip::make({hourStart(2026, 11, 11, 7), hourStart(2026, 11, 11, 8),
                             hourStart(2026, 11, 10, 21)},
                            now);
    QCOMPARE(Air::dayHint(true, strip), Air::DayHint::Best);
    QCOMPARE(Air::dayHint(false, strip), Air::DayHint::Ranges);
    QCOMPARE(Air::dayHint(false, Air::DayStrip::make({}, now)), Air::DayHint::Empty);

    QCOMPARE(AirStrings::dayHintText(strip, true, 19, 22),
             QStringLiteral("usually online 19:00 to 22:00"));
    QCOMPARE(AirStrings::dayHintText(strip, false, 0, 0),
             QStringLiteral("online in the past day: 7:00 to 9:00, 21:00 to 22:00"));
    QCOMPARE(AirStrings::dayHintText(Air::DayStrip::make({}, now), false, 0, 0),
             QStringLiteral("no marks yet"));
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::dayHintText(strip, true, 19, 22), QStringLiteral("обычно в сети с 19 до 22"));
    // The Russian hint read only "past day: from 14 to 15" and left a tester asking what the hours
    // were (0.2.65).
    QCOMPARE(AirStrings::dayHintText(strip, false, 0, 0),
             QStringLiteral("в сети за сутки: с 7 до 9, с 21 до 22"));
}

void TestAirConversation::localStoreFilesContactsUnderAHashAndKeepsMarksAcrossLaunches()
{
    const QString key =
        QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QString hashed = Air::LocalStore::hashedKey(key);
    QCOMPARE(hashed.size(), 32);
    QCOMPARE(hashed, Air::LocalStore::hashedKey(key.toLower()));
    QVERIFY(!hashed.toUpper().contains(key.left(16)));

    const QDateTime now = QDateTime::currentDateTime();
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.markOnline(key, now));
    QVERIFY(!store.markOnline(key, now.addSecs(1)) || now.time().minute() == 59);
    QVERIFY(store.setMuted(true, key));
    QVERIFY(!store.setMuted(true, key));
    QVERIFY(store.setVerified(now, key));
    QVERIFY(store.noteConnected(key, now));
    QVERIFY(!store.noteConnected(key, now.addSecs(60)));
    QCOMPARE(store.onlineSince(key), now);
    QVERIFY(!store.hours(key).isEmpty());

    const QByteArray saved = store.save();
    QVERIFY2(!saved.contains(key.toUtf8()), "the stored form never names a contact");
    QVERIFY(!saved.contains(key.toLower().toUtf8()));

    Air::LocalStore again;
    again.load(saved, now);
    QCOMPARE(again.hours(key), store.hours(key));
    QVERIFY(again.isMuted(key));
    QCOMPARE(again.verifiedAt(key).toMSecsSinceEpoch(), now.toMSecsSinceEpoch());
    // When someone came online is memory only.
    QVERIFY(!again.onlineSince(key).isValid());

    QVERIFY(again.forget(key));
    QVERIFY(again.hours(key).isEmpty());
    QVERIFY(!again.isMuted(key));
    QVERIFY(!again.verifiedAt(key).isValid());

    QVERIFY(store.noteDisconnected(key));
    QVERIFY(!store.onlineSince(key).isValid());
    QVERIFY(store.setVerified(QDateTime(), key));
    QVERIFY(!store.verifiedAt(key).isValid());

    // A stored form this version does not know is ignored, not misread.
    Air::LocalStore unknown;
    unknown.load(QByteArrayLiteral("{\"version\":7,\"contacts\":{}}"), now);
    QVERIFY(unknown.hours(key).isEmpty());
    unknown.load(QByteArrayLiteral("not json"), now);
    QVERIFY(!unknown.isMuted(key));
}

void TestAirConversation::localStoreTurnsTheOldMuteIntoForeverOnce()
{
    // KHANDAQ (sounds v2, 30.11.2026): the switch Mute of version 1 (docs/SOUNDS.md, rule 11).
    const QString key =
        QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QString other =
        QStringLiteral("2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A717F3A91C05D2E8B4416A9C3E07D5F");
    const QDateTime now = QDateTime::currentDateTime();
    const QByteArray version1 =
        QStringLiteral("{\"version\":1,\"contacts\":{\"%1\":{\"muted\":true},"
                       "\"%2\":{\"muted\":false,\"hours\":[]}}}")
            .arg(Air::LocalStore::hashedKey(key), Air::LocalStore::hashedKey(other))
            .toUtf8();
    Air::LocalStore store;
    store.load(version1, now);
    QCOMPARE(store.mutedUntil(key), Air::Sounds::mutedForever);
    QVERIFY(store.isMuted(key));
    QCOMPARE(store.mutedUntil(other), qint64{0});

    // The old field is still written, for a downgrade: true for a mute for good.
    const QJsonObject saved = QJsonDocument::fromJson(store.save())
                                  .object()
                                  .value(QStringLiteral("contacts"))
                                  .toObject()
                                  .value(Air::LocalStore::hashedKey(key))
                                  .toObject();
    QCOMPARE(saved.value(QStringLiteral("muted")).toBool(), true);
    QCOMPARE(static_cast<qint64>(saved.value(QStringLiteral("mutedUntil")).toDouble()),
             Air::Sounds::mutedForever);

    // Once: unmuted afterwards, the next start does not turn it on again.
    QVERIFY(store.setMutedUntil(0, key));
    QVERIFY(!store.setMutedUntil(0, key));
    Air::LocalStore next;
    next.load(store.save(), now);
    QCOMPARE(next.mutedUntil(key), qint64{0});
    QVERIFY(!next.isMuted(key));
    // The dossier's switch is a mute for good, or none.
    QVERIFY(next.setMuted(true, key));
    QCOMPARE(next.mutedUntil(key), Air::Sounds::mutedForever);
    QVERIFY(next.setMuted(false, key));
    QCOMPARE(next.mutedUntil(key), qint64{0});
}

void TestAirConversation::localStoreKeepsAMuteForATime()
{
    const QString key =
        QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QDateTime now = QDateTime::currentDateTime();
    const qint64 until = now.toSecsSinceEpoch() + 3600;
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.setMutedUntil(until, key));
    QVERIFY(!store.setMutedUntil(until, key));
    // Not for good: the paths that only know the switch do not see it.
    QVERIFY(!store.isMuted(key));
    const QByteArray saved = store.save();
    QVERIFY2(!saved.contains(key.toUtf8()), "the stored form never names a contact");
    const QJsonObject fields = QJsonDocument::fromJson(saved)
                                   .object()
                                   .value(QStringLiteral("contacts"))
                                   .toObject()
                                   .value(Air::LocalStore::hashedKey(key))
                                   .toObject();
    QCOMPARE(fields.value(QStringLiteral("muted")).toBool(true), false);
    Air::LocalStore again;
    again.load(saved, now);
    QCOMPARE(again.mutedUntil(key), until);
    // A time that ran out stays as it is: the clock of the moment reads it (Sounds::mutedAt).
    Air::LocalStore later;
    later.load(saved, now.addSecs(7200));
    QCOMPARE(later.mutedUntil(key), until);
    // A contact with nothing but its mute is kept; unmuted, it goes.
    QVERIFY(again.setMutedUntil(-5, key));
    QCOMPARE(again.mutedUntil(key), qint64{0});
    QVERIFY(!again.save().contains(Air::LocalStore::hashedKey(key).toUtf8()));
    // A time before 1970 is no mute, also for a contact kept for other marks.
    Air::LocalStore marked;
    marked.load(QByteArray(), now);
    QVERIFY(marked.setVerified(now, key));
    QVERIFY(!marked.setMutedUntil(-5, key));
    QCOMPARE(marked.mutedUntil(key), qint64{0});
    // Removing the contact takes its mute along.
    QVERIFY(store.forget(key));
    QCOMPARE(store.mutedUntil(key), qint64{0});
}

void TestAirConversation::localStoreKeepsAChatsOwnSound()
{
    // KHANDAQ (sounds v2, 30.11.2026): rule 10, kept with the chat on this device only.
    const QString key =
        QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QDateTime now = QDateTime::currentDateTime();
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.chatSound(key).isEmpty());
    QVERIFY(store.setChatSound(QStringLiteral("paper"), key));
    QVERIFY(!store.setChatSound(QStringLiteral("paper"), key));
    Air::LocalStore again;
    again.load(store.save(), now);
    QCOMPARE(again.chatSound(key), QStringLiteral("paper"));
    // No sound, and Default, which is not written.
    QVERIFY(again.setChatSound(QString::fromLatin1(Air::Sounds::noSound), key));
    Air::LocalStore next;
    next.load(again.save(), now);
    QCOMPARE(next.chatSound(key), QStringLiteral("none"));
    QVERIFY(next.setChatSound(QString(), key));
    QVERIFY(!next.save().contains(Air::LocalStore::hashedKey(key).toUtf8()));
    // It does not touch the mute, nor the mute it.
    QVERIFY(store.setMutedUntil(Air::Sounds::mutedForever, key));
    QCOMPARE(store.chatSound(key), QStringLiteral("paper"));
    QVERIFY(store.setMutedUntil(0, key));
    QCOMPARE(store.chatSound(key), QStringLiteral("paper"));
    // Deleting the chat deletes it.
    QVERIFY(store.forget(key));
    QVERIFY(store.chatSound(key).isEmpty());
}

void TestAirConversation::localStoreDropsHoursOlderThanAWeek()
{
    const QString key = QStringLiteral("AB12");
    const QDateTime now = date(2026, 11, 11, 12, 0);
    Air::LocalStore store;
    QVERIFY(store.markOnline(key, now.addDays(-8)));
    QVERIFY(store.markOnline(key, now.addDays(-2)));
    // A new mark drops the hours that fell out of the week.
    QVERIFY(store.markOnline(key, now));
    QCOMPARE(store.hours(key).size(), 2);

    Air::LocalStore old;
    QVERIFY(old.markOnline(key, now.addDays(-9)));
    QVERIFY(old.markOnline(key, now.addDays(-3)));
    QVERIFY(old.pruneHours(now));
    QCOMPARE(old.hours(key).size(), 1);
    QVERIFY(!old.pruneHours(now));

    // A contact left with nothing to remember is dropped from the stored form.
    Air::LocalStore lonely;
    QVERIFY(lonely.markOnline(key, now.addDays(-9)));
    lonely.load(lonely.save(), now);
    QVERIFY(lonely.hours(key).isEmpty());
    QVERIFY(!lonely.save().contains(Air::LocalStore::hashedKey(key).toLatin1()));
}

namespace {
const QString aminaKey =
    QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
const QString yusufKey =
    QStringLiteral("0B1C2D3E4F5061728394A5B6C7D8E9F00112233445566778899AABBCCDDEEFF0");
} // namespace

void TestAirConversation::blockListTakesKeysOnlyAndKeepsThemAcrossLaunches()
{
    const QDateTime now = QDateTime::currentDateTime();
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.block(QStringLiteral("  ") + aminaKey.toLower() + QStringLiteral("\n")));
    QVERIFY(!store.block(aminaKey));
    // A whole ID (76 characters) or a short string is not a key.
    QVERIFY(!store.block(aminaKey + QStringLiteral("01234567ABCD")));
    QVERIFY(!store.block(QStringLiteral("ABCD")));
    QVERIFY(!store.block(QStringLiteral("G") + aminaKey.mid(1)));
    QVERIFY(store.block(yusufKey));
    QCOMPARE(store.blockedKeys(), QStringList({aminaKey, yusufKey}));
    QVERIFY(store.isBlocked(aminaKey.toLower()));

    QVERIFY(store.unblock(aminaKey.toLower()));
    QVERIFY(!store.unblock(aminaKey));
    Air::LocalStore again;
    again.load(store.save(), now);
    QCOMPARE(again.blockedKeys(), QStringList({yusufKey}));
    QVERIFY(!again.isBlocked(aminaKey));

    // The oldest stays first, and a stored list that was tampered with keeps only real keys.
    again.load(QByteArrayLiteral("{\"version\":1,\"contacts\":{},\"blocked\":[\"") + yusufKey.toLatin1()
                   + QByteArrayLiteral("\",\"ABCD\",\"") + aminaKey.toLower().toLatin1()
                   + QByteArrayLiteral("\",\"") + yusufKey.toLatin1() + QByteArrayLiteral("\"]}"),
               now);
    QCOMPARE(again.blockedKeys(), QStringList({yusufKey, aminaKey}));
}

void TestAirConversation::requestsFromABlockedKeyAreDroppedAndOthersStay()
{
    Air::LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    const QStringList waiting = {aminaKey, yusufKey.toLower(), aminaKey, yusufKey};
    QVERIFY(store.blockedPositions(waiting).isEmpty());

    QVERIFY(store.block(yusufKey));
    QCOMPARE(store.blockedPositions(waiting), QVector<int>({1, 3}));

    QVERIFY(store.unblock(yusufKey));
    QVERIFY(store.blockedPositions(waiting).isEmpty());
}

/** What Block does to the store: the key goes on the list, then the contact is removed the way
 * Remove removes it, which forgets the marks but not the block. */
/**
 * KHANDAQ (parity 28.11.2026): what came unread in a conversation stays across launches, with when
 * the first of it came, until it is read; it goes with the contact removed or the group left, and
 * the stored form never names either.
 */
void TestAirConversation::unreadCountsStayAcrossLaunchesUntilRead()
{
    const QDateTime now = QDateTime::currentDateTime();
    const QDateTime since = now.addSecs(-90);
    // A group is kept under its key, as its mute is (AirSource).
    const QString groupKey =
        QStringLiteral("5A6B7C8D9E0F1A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F70819203");
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QCOMPARE(store.unreadCount(aminaKey), 0);
    QVERIFY(!store.unreadSince(aminaKey).isValid());
    QVERIFY(store.setUnread(aminaKey, 3, since));
    QVERIFY(!store.setUnread(aminaKey.toLower(), 3, since));
    QVERIFY(store.setUnread(groupKey, 1, now));
    QVERIFY(store.setMuted(true, yusufKey));

    const QByteArray saved = store.save();
    QVERIFY2(!saved.contains(aminaKey.toUtf8()), "the stored form never names a contact");
    QVERIFY(!saved.contains(groupKey.toUtf8()));
    Air::LocalStore again;
    again.load(saved, now);
    QCOMPARE(again.unreadCount(aminaKey), 3);
    QCOMPARE(again.unreadSince(aminaKey).toMSecsSinceEpoch(), since.toMSecsSinceEpoch());
    QCOMPARE(again.unreadCount(groupKey), 1);
    QCOMPARE(again.unreadCount(yusufKey), 0);

    // Read: the count and its time go, and the contact with nothing else kept goes from the form.
    QVERIFY(again.setUnread(aminaKey, 0, QDateTime()));
    QCOMPARE(again.unreadCount(aminaKey), 0);
    QVERIFY(!again.unreadSince(aminaKey).isValid());
    QVERIFY(!again.save().contains(Air::LocalStore::hashedKey(aminaKey).toLatin1()));
    QVERIFY(!again.setUnread(aminaKey, -2, now));
    // A count whose start is not known keeps none.
    QVERIFY(again.setUnread(aminaKey, 2, QDateTime()));
    QVERIFY(!again.unreadSince(aminaKey).isValid());

    // The contact removed and the group left take theirs along; the mute of another stays.
    QVERIFY(again.forget(aminaKey));
    QCOMPARE(again.unreadCount(aminaKey), 0);
    QVERIFY(again.forgetGroup(groupKey.toLower()));
    QCOMPARE(again.unreadCount(groupKey), 0);
    QVERIFY(again.isMuted(yusufKey));

    // A stored count that is no count reads as none, and the rest of the contact as it was.
    Air::LocalStore odd;
    odd.load(QByteArrayLiteral("{\"version\":1,\"contacts\":{\"")
                 + Air::LocalStore::hashedKey(aminaKey).toLatin1()
                 + QByteArrayLiteral("\":{\"muted\":true,\"unread\":-4,\"unreadSince\":5}}}"),
             now);
    QCOMPARE(odd.unreadCount(aminaKey), 0);
    QVERIFY(!odd.unreadSince(aminaKey).isValid());
    QVERIFY(odd.isMuted(aminaKey));
}

void TestAirConversation::removingAContactKeepsItsKeyBlocked()
{
    const QDateTime now = QDateTime::currentDateTime();
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.setMuted(true, yusufKey));
    QVERIFY(store.block(yusufKey));
    QVERIFY(store.forget(yusufKey));

    Air::LocalStore again;
    again.load(store.save(), now);
    QVERIFY(!again.isMuted(yusufKey));
    QVERIFY(again.isBlocked(yusufKey));
}

/** A request waits as it came until it is answered, one card per key; a blocked key stays out. */
void TestAirConversation::waitingRequestsKeepTheirWordsAndTimeAcrossLaunches()
{
    const QDateTime now = date(2026, 11, 11, 12, 0);
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.addRequest(aminaKey.toLower(), QStringLiteral("Salam, it is Amina"), now));
    // The same words again change nothing; other words take the place of the old ones.
    QVERIFY(!store.addRequest(aminaKey, QStringLiteral("Salam, it is Amina"), now.addSecs(60)));
    QCOMPARE(store.requests().size(), 1);
    QCOMPARE(store.requests().first().date, now.toMSecsSinceEpoch());
    QVERIFY(store.addRequest(yusufKey, QString(), now.addSecs(30)));
    QVERIFY(store.addRequest(aminaKey, QStringLiteral("Salam again"), now.addSecs(90)));
    QCOMPARE(store.requests().size(), 2);
    QCOMPARE(store.requests().at(0).publicKey, yusufKey);
    QCOMPARE(store.requests().at(1).publicKey, aminaKey);
    QCOMPARE(store.requests().at(1).message, QStringLiteral("Salam again"));
    QCOMPARE(store.requests().at(1).date, now.addSecs(90).toMSecsSinceEpoch());
    QVERIFY(store.hasRequest(aminaKey.toLower()));
    QVERIFY(!store.addRequest(QStringLiteral("ABCD"), QString(), now));

    Air::LocalStore again;
    again.load(store.save(), now);
    QCOMPARE(again.requests(), store.requests());

    // Answered, the request goes. A blocked key takes its request along and cannot come back.
    QVERIFY(again.removeRequest(yusufKey.toLower()));
    QVERIFY(!again.removeRequest(yusufKey));
    QVERIFY(again.block(aminaKey));
    QVERIFY(again.requests().isEmpty());
    QVERIFY(!again.addRequest(aminaKey, QStringLiteral("Salam"), now));
}

/**
 * KHANDAQ (QA 2026-11-14, F2): accepting a request answers it, and the contact keeps the time it
 * came, across launches and the weekly pruning, until the contact is removed. A contact made by
 * our own request has no such time.
 */
void TestAirConversation::anAcceptedRequestKeepsItsTimeWithTheContactAcrossLaunches()
{
    const QDateTime now = date(2026, 11, 11, 12, 0);
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.addRequest(aminaKey, QStringLiteral("Salam, it is Amina"), now));
    QVERIFY(store.addRequest(yusufKey, QString(), now.addSecs(30)));

    QVERIFY(store.acceptRequest(aminaKey.toLower()));
    QVERIFY(!store.hasRequest(aminaKey));
    QCOMPARE(store.requests().size(), 1);
    QCOMPARE(store.askedAt(aminaKey).toMSecsSinceEpoch(), now.toMSecsSinceEpoch());
    QCOMPARE(store.askedAt(aminaKey.toLower()), store.askedAt(aminaKey));
    // Nothing waits from the key any more: the time stays as it was.
    QVERIFY(!store.acceptRequest(aminaKey));
    QCOMPARE(store.askedAt(aminaKey).toMSecsSinceEpoch(), now.toMSecsSinceEpoch());
    const QString ownKey = QString(64, QLatin1Char('C'));
    QVERIFY(!store.acceptRequest(ownKey));
    QVERIFY(!store.askedAt(ownKey).isValid());
    QVERIFY(!store.askedAt(yusufKey).isValid());

    const QByteArray saved = store.save();
    QVERIFY2(!saved.contains(aminaKey.toUtf8()), "the stored form never names a contact");
    Air::LocalStore again;
    again.load(saved, now.addDays(30));
    QCOMPARE(again.askedAt(aminaKey).toMSecsSinceEpoch(), now.toMSecsSinceEpoch());
    QCOMPARE(again.requests(), store.requests());
    QVERIFY(!again.pruneHours(now.addDays(30)));
    QCOMPARE(again.askedAt(aminaKey).toMSecsSinceEpoch(), now.toMSecsSinceEpoch());

    QVERIFY(again.forget(aminaKey));
    QVERIFY(!again.askedAt(aminaKey).isValid());
    again.load(again.save(), now);
    QVERIFY(!again.askedAt(aminaKey).isValid());
}

/**
 * An invitation waits until Join or Decline, with the same id across launches; a second one from
 * the same person to a group of the same name replaces the first, and removing the person takes
 * their invitations along.
 */
void TestAirConversation::invitationsWaitUntilAnsweredAndGoWithTheirContact()
{
    const QDateTime now = date(2026, 11, 11, 12, 0);
    const QByteArray data = QByteArray::fromHex("0102") + QByteArrayLiteral("invitation");
    Air::LocalStore store;
    store.load(QByteArray(), now);
    const QString first = store.addInvite(yusufKey.toLower(), QStringLiteral("Family"), data, now);
    QVERIFY(!first.isEmpty());
    QCOMPARE(store.addInvite(yusufKey, QStringLiteral("Family"), data, now), first);
    const QString second =
        store.addInvite(yusufKey, QStringLiteral("Family"), QByteArrayLiteral("newer"), now);
    QVERIFY(second != first);
    QCOMPARE(store.invites().size(), 1);
    const QString other =
        store.addInvite(aminaKey, QStringLiteral("Study circle"), data, now.addSecs(120));
    QCOMPARE(store.invites().size(), 2);
    QVERIFY(store.addInvite(QStringLiteral("ABCD"), QStringLiteral("Family"), data, now).isEmpty());
    QVERIFY(store.addInvite(aminaKey, QStringLiteral("Family"), QByteArray(), now).isEmpty());

    Air::LocalStore again;
    again.load(store.save(), now);
    QCOMPARE(again.invites(), store.invites());
    QCOMPARE(again.invite(second).inviterKey, yusufKey);
    QCOMPARE(again.invite(second).data, QByteArrayLiteral("newer"));
    QVERIFY(again.invite(QStringLiteral("unknown")).isNull());

    QVERIFY(again.removeInvite(other));
    QVERIFY(!again.removeInvite(other));
    QVERIFY(again.forget(yusufKey));
    QVERIFY(again.invites().isEmpty());
}

void TestAirConversation::entryMarksKeepTheNewestAndGoWithTheirConversation()
{
    const QDateTime now = date(2026, 11, 12, 12, 0);
    const QString text = Air::textEntryKey(yusufKey, yusufKey, 1762938000123);
    const QString file = Air::fileEntryKey(yusufKey, QByteArray(32, '\x07'));
    Air::EntryMarks marks;
    marks.edited = true;
    marks.editedAt = 1762938060;
    marks.react(Air::LocalStore::hashedKey(aminaKey), QStringLiteral("❤️"), true);
    marks.react(Air::LocalStore::hashedKey(yusufKey), QStringLiteral("❤️"), true);

    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.setEntryMarks(text, marks));
    QVERIFY(!store.setEntryMarks(text, marks));
    Air::EntryMarks fileMarks;
    fileMarks.react(Air::LocalStore::hashedKey(aminaKey), QStringLiteral("👍"), true);
    QVERIFY(store.setEntryMarks(file, fileMarks));
    // Only an entry key is a key: never a contact's key or a stray text.
    QVERIFY(!store.setEntryMarks(yusufKey, marks));
    QVERIFY(!store.setEntryMarks(QStringLiteral("x/y"), marks));

    const QByteArray saved = store.save();
    QVERIFY2(!saved.contains(yusufKey.toUtf8()) && !saved.contains(aminaKey.toUtf8()),
             "the stored marks never name a person");
    Air::LocalStore again;
    again.load(saved, now);
    QCOMPARE(again.entryMarks(text), marks);
    QCOMPARE(again.entryMarks(file), fileMarks);
    QCOMPARE(again.entryMarks(text).reactionsText(), QStringLiteral("❤️ 2"));

    // Empty marks forget the entry.
    QVERIFY(again.setEntryMarks(file, Air::EntryMarks()));
    QVERIFY(again.entryMarks(file).isEmpty());

    // The entries changed last are kept.
    Air::LocalStore many;
    many.load(QByteArray(), now);
    for (int i = 0; i < Air::LocalStore::entryLimit + 2; ++i) {
        QVERIFY(many.setEntryMarks(Air::textEntryKey(aminaKey, aminaKey, i), marks));
    }
    QVERIFY(many.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 0)).isEmpty());
    QVERIFY(many.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 1)).isEmpty());
    QCOMPARE(many.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 2)), marks);
    // Changing an old entry makes it the newest.
    QVERIFY(many.setEntryMarks(Air::textEntryKey(aminaKey, aminaKey, 2), fileMarks));
    QVERIFY(many.setEntryMarks(Air::textEntryKey(aminaKey, aminaKey, 1000), marks));
    QCOMPARE(many.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 2)), fileMarks);
    QVERIFY(many.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 3)).isEmpty());

    // A removed contact takes the marks of its conversation along, and only those.
    QVERIFY(again.setEntryMarks(Air::textEntryKey(aminaKey, aminaKey, 5), marks));
    QVERIFY(again.forget(yusufKey));
    QVERIFY(again.entryMarks(text).isEmpty());
    QCOMPARE(again.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 5)), marks);
    // An erased history leaves no entry to mark.
    QVERIFY(again.forgetEntries());
    QVERIFY(again.entryMarks(Air::textEntryKey(aminaKey, aminaKey, 5)).isEmpty());
    QVERIFY(!again.forgetEntries());
}

void TestAirConversation::groupIdsKeepTheNewestAndGoWithTheirConversation()
{
    const QDateTime now = date(2026, 11, 12, 12, 0);
    const QString group = aminaKey;
    const QString first = Air::textEntryKey(group, yusufKey, 1762938000123);
    Air::LocalStore store;
    store.load(QByteArray(), now);
    QVERIFY(store.setWireId(first, Air::groupWireId(0x0A0B0C0D)));
    QVERIFY(!store.setWireId(first, Air::groupWireId(0x0A0B0C0D)));
    // Four bytes, or nothing.
    QVERIFY(!store.setWireId(first, QByteArray(3, '\x01')));
    QVERIFY(!store.setWireId(QStringLiteral("not a key"), Air::groupWireId(1)));

    Air::LocalStore again;
    again.load(store.save(), now);
    QCOMPARE(again.wireId(first), QByteArray::fromHex("0A0B0C0D"));
    QVERIFY(again.setWireId(first, QByteArray()));
    QVERIFY(again.wireId(first).isEmpty());

    Air::LocalStore many;
    many.load(QByteArray(), now);
    for (int i = 0; i < Air::LocalStore::wireLimit + 1; ++i) {
        QVERIFY(many.setWireId(Air::textEntryKey(group, yusufKey, i), Air::groupWireId(i + 1)));
    }
    QVERIFY(many.wireId(Air::textEntryKey(group, yusufKey, 0)).isEmpty());
    QCOMPARE(many.wireId(Air::textEntryKey(group, yusufKey, 1)), Air::groupWireId(2));
    // A group left takes its ids along.
    QVERIFY(many.forgetGroup(group));
    QVERIFY(many.wireId(Air::textEntryKey(group, yusufKey, 1)).isEmpty());
}

void TestAirConversation::readReceiptsStayUntilTheContactGoes()
{
    const QString key =
        QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71");
    const QDateTime now = QDateTime::currentDateTime();
    Air::LocalStore store;
    store.load(QByteArray(), now);

    // The watermark of what the person has seen of ours only moves forward.
    QCOMPARE(store.seenUpTo(key), qint64{-1});
    QVERIFY(store.raiseSeenUpTo(key, 1700000001000));
    QVERIFY(!store.raiseSeenUpTo(key, 1700000000500));
    QVERIFY(!store.raiseSeenUpTo(key, 1700000001000));
    QVERIFY(!store.raiseSeenUpTo(key, -1));
    QVERIFY(store.raiseSeenUpTo(key, 1700000002000));
    QCOMPARE(store.seenUpTo(key), qint64{1700000002000});

    // What we have seen of theirs, and whether the receipt has yet to go.
    Air::SeenAnchor first;
    first.anchor = Air::MessageEffect::Anchor::Text;
    first.id = QByteArray(32, '\x11');
    first.timeMs = 1700000005000;
    Air::SeenAnchor older = first;
    older.id = QByteArray(32, '\x10');
    older.timeMs = 1700000004000;
    Air::SeenAnchor file = first;
    file.anchor = Air::MessageEffect::Anchor::File;
    file.id = QByteArray(32, '\x22');

    QVERIFY(store.readAnchor(key).isEmpty());
    QVERIFY(!store.isReadPending(key));
    QVERIFY(!store.noteRead(key, Air::SeenAnchor()));
    QVERIFY(store.noteRead(key, first));
    QVERIFY(store.isReadPending(key));
    QVERIFY(!store.noteRead(key, first));
    QVERIFY(!store.noteRead(key, older));
    QVERIFY(!store.noteReadSent(key, older));
    QVERIFY(store.isReadPending(key));
    QVERIFY(store.noteReadSent(key, first));
    QVERIFY(!store.isReadPending(key));
    QVERIFY(!store.noteReadSent(key, first));
    // A file that came in the same millisecond is newer news.
    QVERIFY(store.noteRead(key, file));
    QVERIFY(store.isReadPending(key));

    const QByteArray saved = store.save();
    QVERIFY2(!saved.contains(key.toUtf8()), "the stored form never names a contact");
    Air::LocalStore again;
    again.load(saved, now);
    QCOMPARE(again.seenUpTo(key), qint64{1700000002000});
    QVERIFY(again.isReadPending(key));
    QCOMPARE(again.readAnchor(key).anchor, Air::MessageEffect::Anchor::File);
    QCOMPARE(again.readAnchor(key).id, QByteArray(32, '\x22'));
    QCOMPARE(again.readAnchor(key).timeMs, qint64{1700000005000});

    // A contact stored by 0.2.56 has none of it, and keeps what it had.
    const QByteArray stored056 =
        QStringLiteral("{\"version\":1,\"contacts\":{\"%1\":{\"muted\":true}}}")
            .arg(Air::LocalStore::hashedKey(key))
            .toUtf8();
    Air::LocalStore old;
    old.load(stored056, now);
    QVERIFY(old.isMuted(key));
    QCOMPARE(old.seenUpTo(key), qint64{-1});
    QVERIFY(old.readAnchor(key).isEmpty());
    QVERIFY(!old.isReadPending(key));

    // Removing the contact takes it all along.
    QVERIFY(again.forget(key));
    QCOMPARE(again.seenUpTo(key), qint64{-1});
    QVERIFY(again.readAnchor(key).isEmpty());
    QVERIFY(!again.isReadPending(key));
}

void TestAirConversation::everyPluralTextAgreesWithItsNumberInEveryLanguage()
{
    QVector<AirStrings::Text> plurals;
    for (AirStrings::Text text : AirStrings::all()) {
        if (AirStrings::isNumerus(text)) {
            plurals.append(text);
        }
    }
    QCOMPARE(plurals.size(), 25);

    using Pairs = QVector<QPair<int, int>>;
    struct Language
    {
        QString code;
        /** Numbers that take the same form of the words. */
        Pairs same;
        /** Numbers that take different forms. */
        Pairs different;
    };
    const QVector<Language> languages{
        {QStringLiteral("en"), {{2, 5}}, {{1, 2}}},
        {QStringLiteral("ru"), {{1, 21}, {5, 11}, {2, 22}}, {{2, 5}}},
        {QStringLiteral("ar"), {{3, 10}, {11, 99}}, {{2, 3}, {3, 11}}},
        {QStringLiteral("zh_CN"), {{1, 2}}, {}},
    };
    // After "не хватает" the number takes the genitive, where two and five share one form ("не
    // хватает 2 знаков", "не хватает 5 знаков"), as on the phones; one still differs ("1 знака").
    // Where the number governs no word ("Invite 5", "Пригласить 5", "دعوة 5"), every form reads
    // the same; a Russian verb agrees only between one and more ("получит 1", "получат 2 из 5"),
    // and "All 2" stands in the Arabic dual ("الاثنان").
    const auto differentFor = [](const Language& language, AirStrings::Text text) {
        using AirStrings::Text;
        // KHANDAQ (wave 1, 30.11.2026): nor does the count of chosen messages ("5 selected").
        const bool noWordAgrees = text == Text::InviteSendCount || text == Text::NewGroupCreateInvite
                                  || text == Text::SelectionCount;
        if (noWordAgrees || (text == Text::GroupHintAll && language.code != QStringLiteral("ar"))) {
            return Pairs{};
        }
        // KHANDAQ (inbox #105): and the hint that says no "of N".
        if (language.code == QStringLiteral("ru")
            && (text == Text::CmdIdLeft || text == Text::GroupHintSome
                || text == Text::GroupHintOpen)) {
            return Pairs{{1, 2}};
        }
        // KHANDAQ (30.11.2026): the Russian words for photo and video do not change with their
        // number, as on the phones.
        if (language.code == QStringLiteral("ru")
            && (text == Text::AlbumPhotos || text == Text::AlbumVideos)) {
            return Pairs{};
        }
        if (language.code == QStringLiteral("ar")) {
            if (text == Text::GroupHintSome || text == Text::GroupHintOpen) {
                return Pairs{};
            }
            if (text == Text::GroupHintAll) {
                return Pairs{{2, 3}};
            }
        }
        return language.different;
    };
    for (const Language& language : languages) {
        use(language.code);
        for (AirStrings::Text text : plurals) {
            const QString english = QString::fromUtf8(AirStrings::source(text));
            const auto words = [&](int number) -> QString {
                const QString said = AirStrings::text(text, number);
                const QString where =
                    QStringLiteral("%1 %2: %3 -> %4").arg(language.code).arg(number).arg(english, said);
                // The Arabic singular and dual name the count by themselves ("رمزان", two
                // characters), as does the English "Invitation sent" (and "Invitation will go
                // once the contact is online"), as on the phones; every other form shows the number.
                const bool countInWords = (language.code == QStringLiteral("ar") && number <= 2)
                                          || (language.code == QStringLiteral("en") && number == 1
                                              && (text == AirStrings::Text::InviteSent
                                                  || text == AirStrings::Text::InviteLater));
                [&] {
                    QVERIFY2(countInWords || said.contains(QString::number(number)), qPrintable(where));
                    QVERIFY2(!said.contains(QStringLiteral("%n")), qPrintable(where));
                    QVERIFY2(!said.contains(QStringLiteral("(s)")), qPrintable(where));
                }();
                QString word = said;
                word.remove(QRegularExpression(QStringLiteral("\\d+")));
                return word;
            };
            for (const QPair<int, int>& pair : language.same) {
                QVERIFY2(words(pair.first) == words(pair.second), qPrintable(language.code + english));
            }
            for (const QPair<int, int>& pair : differentFor(language, text)) {
                QVERIFY2(words(pair.first) != words(pair.second), qPrintable(language.code + english));
            }
        }
    }
}

void TestAirConversation::sizesCountInThousandsAsThePhonesDo()
{
    const QLocale english(QLocale::English, QLocale::UnitedStates);
    QCOMPARE(AirStrings::byteSizeText(0, english), QStringLiteral("0 B"));
    QCOMPARE(AirStrings::byteSizeText(-5, english), QStringLiteral("0 B"));
    QCOMPARE(AirStrings::byteSizeText(999, english), QStringLiteral("999 B"));
    QCOMPARE(AirStrings::byteSizeText(1000, english), QStringLiteral("1 KB"));
    QCOMPARE(AirStrings::byteSizeText(154300, english), QStringLiteral("154 KB"));
    QCOMPARE(AirStrings::byteSizeText(12600000, english), QStringLiteral("12.6 MB"));
    QCOMPARE(AirStrings::byteSizeText(3000000, english), QStringLiteral("3 MB"));
    QCOMPARE(AirStrings::byteSizeText(1250000000, english), QStringLiteral("1.25 GB"));
    QCOMPARE(AirStrings::byteSizeText(Q_INT64_C(2000000000000), english),
             QStringLiteral("2,000 GB"));
    QCOMPARE(AirStrings::speedText(1200000, english), QStringLiteral("1.2 MB/s"));
}

void TestAirConversation::aSizeThatRoundsUpTakesTheNextUnit()
{
    const QLocale english(QLocale::English, QLocale::UnitedStates);
    QCOMPARE(AirStrings::byteSizeText(999600, english), QStringLiteral("1 MB"));
    QCOMPARE(AirStrings::byteSizeText(999960000, english), QStringLiteral("1 GB"));
    QCOMPARE(AirStrings::byteSizeText(999400, english), QStringLiteral("999 KB"));
}

void TestAirConversation::sizesSpeakTheInterfaceLanguage()
{
    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::byteSizeText(12600000, QLocale(QStringLiteral("ru"))),
             QStringLiteral("12,6 МБ"));
    QCOMPARE(AirStrings::byteSizeText(512, QLocale(QStringLiteral("ru"))), QStringLiteral("512 Б"));
    QCOMPARE(AirStrings::speedText(1200000, QLocale(QStringLiteral("ru"))),
             QStringLiteral("1,2 МБ/с"));

    use(QStringLiteral("ar"));
    // The digits and the decimal mark of the language, as Android writes a size.
    const QString arabic = AirStrings::byteSizeText(12600000, QLocale(QStringLiteral("ar")));
    QVERIFY2(arabic.contains(QStringLiteral("١٢٫٦")), qPrintable(arabic));
    QVERIFY2(!arabic.contains(QStringLiteral("MB")), qPrintable(arabic));

    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::byteSizeText(12600000, QLocale(QStringLiteral("zh_CN"))),
             QStringLiteral("12.6 MB"));
    QCOMPARE(AirStrings::byteSizeText(512, QLocale(QStringLiteral("zh_CN"))),
             QStringLiteral("512 字节"));
}

/**
 * KHANDAQ (task 14): a file over the limit is refused with its name, its size and the limit, as the
 * phones say it, in each language. A name with "%2" in it stays a name.
 */
void TestAirConversation::aFileOverTheLimitSaysItsNameItsSizeAndTheLimit()
{
    const QLocale english(QLocale::English, QLocale::UnitedStates);
    // A group takes 200 MB while v2 sending is off; a person 2 GB.
    const qint64 group = Air::groupFileLimitShownBytes;
    QCOMPARE(AirStrings::fileTooLargeText(QStringLiteral("video.mp4"), 412300000, group, english),
             QStringLiteral("\u2068video.mp4\u2069 (412.3 MB) is too large: a file can be up to 200 MB."));
    QCOMPARE(AirStrings::fileTooLargeText(QStringLiteral("100%2 done.mov"), 1000000000, group,
                                          english),
             QStringLiteral(
                 "\u2068100%2 done.mov\u2069 (1 GB) is too large: a file can be up to 200 MB."));
    QCOMPARE(AirStrings::fileTooLargeText(QStringLiteral("disk.iso"), 2500000000,
                                          Air::fileLimitShownBytes, english),
             QStringLiteral("\u2068disk.iso\u2069 (2.5 GB) is too large: a file can be up to 2 GB."));

    use(QStringLiteral("ru"));
    QCOMPARE(AirStrings::fileTooLargeText(QStringLiteral("video.mp4"), 412300000, group,
                                          QLocale(QStringLiteral("ru"))),
             QStringLiteral("\u2068video.mp4\u2069 (412,3 МБ) слишком большой: можно отправить файл "
                            "до 200 МБ."));

    use(QStringLiteral("ar"));
    const QLocale arabicLocale(QStringLiteral("ar"));
    QCOMPARE(AirStrings::fileTooLargeText(QStringLiteral("video.mp4"), 412300000, group,
                                          arabicLocale),
             QStringLiteral("\u2068video.mp4\u2069 (") + AirStrings::byteSizeText(412300000, arabicLocale)
                 + QStringLiteral(") كبير جدًا: يمكن إرسال ملف حتى ")
                 + AirStrings::byteSizeText(200000000, arabicLocale) + QStringLiteral("."));

    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::fileTooLargeText(QStringLiteral("video.mp4"), 412300000, group,
                                          QLocale(QStringLiteral("zh_CN"))),
             QStringLiteral("\u2068video.mp4\u2069（412.3 MB）太大：可发送的文件最大为 200 MB。"));
}

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 7): no room, an earlier Khandaq of the person and a
 * file of theirs over the cap, in each language, the name isolated.
 */
void TestAirConversation::aFileWithoutRoomOrOverALimitSaysWhy()
{
    const QLocale english(QLocale::English, QLocale::UnitedStates);
    QCOMPARE(AirStrings::fileNoSpaceText(QStringLiteral("100%2.mp4"), 2254857830, 1100000000, english),
             QStringLiteral("Not enough space: \u2068100%2.mp4\u2069 needs 2.25 GB, 1.1 GB free."));
    QCOMPARE(AirStrings::fileTheirLimitText(english),
             QStringLiteral("Their Khandaq takes files up to 200 MB."));
    QCOMPARE(AirStrings::fileIncomingOverLimitText(2500000000, english),
             QStringLiteral("A file of 2.5 GB did not come in: the limit is 2 GB"));

    use(QStringLiteral("ru"));
    const QLocale russian(QStringLiteral("ru"));
    QCOMPARE(AirStrings::fileNoSpaceText(QStringLiteral("video.mp4"), 2254857830, 1100000000, russian),
             QStringLiteral("Не хватает места: \u2068video.mp4\u2069 нужно 2,25 ГБ, свободно 1,1 ГБ."));
    QCOMPARE(AirStrings::fileTheirLimitText(russian),
             QStringLiteral("Их Khandaq принимает файлы до 200 МБ."));
    QCOMPARE(AirStrings::fileIncomingOverLimitText(2500000000, russian),
             QStringLiteral("Файл размером 2,5 ГБ не принят: предел 2 ГБ"));

    use(QStringLiteral("zh_CN"));
    QCOMPARE(AirStrings::fileTheirLimitText(QLocale(QStringLiteral("zh_CN"))),
             QStringLiteral("对方的 Khandaq 只接收最大 200 MB 的文件。"));

    use(QStringLiteral("ar"));
    const QLocale arabic(QStringLiteral("ar"));
    QCOMPARE(AirStrings::fileTheirLimitText(arabic),
             QStringLiteral("يقبل Khandaq لديهم ملفات حتى ")
                 + AirStrings::byteSizeText(200000000, arabic) + QStringLiteral("."));
}

QTEST_GUILESS_MAIN(TestAirConversation)
#include "airconversation_test.moc"
