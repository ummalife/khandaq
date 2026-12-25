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

#include "src/model/air/airmodel.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airtokens.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QRegularExpression>
#include <QTranslator>
#include <QtTest/QtTest>

#include <functional>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air;

namespace {

// The vectors every client reads (task 16), where the repository keeps them; empty when the file is not there.
QJsonObject themeVectors()
{
    QFile file(QString::fromUtf8(KHANDAQ_THEME_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

// A colour of the token tables as the vectors write it, #rrggbb.
QString tileHex(const QRgb* table, AirTokens::Color color)
{
    const QRgb value = table[static_cast<int>(color)];
    return QStringLiteral("#%1%2%3")
        .arg(qRed(value), 2, 16, QLatin1Char('0'))
        .arg(qGreen(value), 2, 16, QLatin1Char('0'))
        .arg(qBlue(value), 2, 16, QLatin1Char('0'));
}

Entry entry(const QString& id, Reach reach = Reach::away(3600), qint64 activity = 0, int transit = 0)
{
    Entry value;
    value.id = id;
    value.kind = EntryKind::Direct;
    value.title = id;
    value.reach = reach;
    value.activity = activity;
    value.transitCount = transit;
    value.tone = toneIndex(id);
    return value;
}

Entry titled(const QString& id, const QString& title, EntryKind kind,
             Reach reach = Reach::away(3600), qint64 activity = 0)
{
    Entry value = entry(id, reach, activity);
    value.title = title;
    value.kind = kind;
    return value;
}

Entry favorite(const QString& id, Reach reach = Reach::direct())
{
    Entry value = entry(id, reach);
    value.isFavorite = true;
    return value;
}

/** KHANDAQ (wave 1, 30.11.2026): Saved Messages as AirSource gives it by default: pinned. */
Entry saved()
{
    Entry value =
        titled(QStringLiteral("saved"), QStringLiteral("Saved"), EntryKind::Saved, Reach::local(), 1);
    value.pinned = true;
    return value;
}

/** KHANDAQ (wave 1, 30.11.2026): Saved Messages the person unpinned: last, as it stood before. */
Entry unpinnedSaved()
{
    Entry value = saved();
    value.pinned = false;
    return value;
}

/** KHANDAQ (wave 1, 30.11.2026): a chat the person pinned, at index among their pins. */
Entry pinnedBy(const QString& id, int index, Reach reach = Reach::away(3600), qint64 activity = 0)
{
    Entry value = entry(id, reach, activity);
    value.pinned = true;
    value.pinIndex = index;
    return value;
}

/** KHANDAQ (0.2.57): the row of Khandaq Community, pinned as AirSource marks it. */
Entry community(Reach reach = Reach::group(0), qint64 activity = 1, int transit = 0)
{
    Entry value = titled(QStringLiteral("community"), QStringLiteral("Khandaq Community"),
                         EntryKind::Group, reach, activity);
    value.transitCount = transit;
    value.pinned = true;
    return value;
}

Request request(const QString& id, qint64 date)
{
    Request value = Request::make(QString(64, QLatin1Char('A')), QString{}, QString{}, date);
    value.id = id;
    return value;
}

QVector<SectionKind> kinds(const Snapshot& snapshot)
{
    QVector<SectionKind> result;
    for (const Section& block : snapshot.sections) {
        result.append(block.kind);
    }
    return result;
}

QStringList ids(const Snapshot& snapshot, SectionKind kind)
{
    QStringList result;
    const Section* block = snapshot.section(kind);
    if (!block) {
        return result;
    }
    for (const Item& item : block->items) {
        switch (item.type) {
        case Item::Type::Request:
            result.append(item.request.id);
            break;
        case Item::Type::Entry:
            result.append(item.entry.id);
            break;
        case Item::Type::Message:
            result.append(item.message.id);
            break;
        }
    }
    return result;
}

Snapshot buildAll(const QVector<Entry>& entries, const QVector<Request>& requests = {},
                  Filter filter = Filter::All, const QString& query = QString{})
{
    return build(entries, requests, {}, filter, query);
}

/** SplitMix64: the same random lists on every run. */
class SeededGenerator
{
public:
    explicit SeededGenerator(quint64 seed)
        : state{seed}
    {
    }

    quint64 next()
    {
        state += 0x9E3779B97F4A7C15ull;
        quint64 value = state;
        value = (value ^ (value >> 30)) * 0xBF58476D1CE4E5B9ull;
        value = (value ^ (value >> 27)) * 0x94D049BB133111EBull;
        return value ^ (value >> 31);
    }

    int below(int bound)
    {
        return static_cast<int>(next() % static_cast<quint64>(bound));
    }

private:
    quint64 state;
};

Reach randomReach(SeededGenerator& generator)
{
    switch (generator.below(5)) {
    case 0:
        return Reach::direct();
    case 1:
        return Reach::relay();
    case 2:
        return Reach::pending();
    case 3:
        return Reach::connecting();
    default:
        return Reach::away(generator.below(100000));
    }
}

qint64 randomActivity(SeededGenerator& generator)
{
    // Few distinct values, so equal activity (and the tie-break by name) comes up often.
    return generator.below(6);
}

/**
 * The new list as a list view builds it from the old one and the update: removed sections and rows
 * go, rows moved or inserted take their new places, and every row the update does not mention keeps
 * its order and fills the places left, section by section.
 */
bool replay(const Changes& changes, const Snapshot& oldSnapshot, const Snapshot& newSnapshot,
            QVector<QStringList>& result)
{
    QHash<int, QStringList> survivors; // by section kind
    for (int index = 0; index < oldSnapshot.sections.size(); ++index) {
        if (changes.deletedSections.contains(index)) {
            continue;
        }
        QSet<int> gone;
        for (const IndexPath& path : changes.deletedRows) {
            if (path.section == index) {
                gone.insert(path.row);
            }
        }
        for (const RowMove& move : changes.movedRows) {
            if (move.from.section == index) {
                gone.insert(move.from.row);
            }
        }
        QStringList kept;
        const QVector<Item>& items = oldSnapshot.sections[index].items;
        for (int row = 0; row < items.size(); ++row) {
            if (!gone.contains(row)) {
                kept.append(items[row].id());
            }
        }
        survivors.insert(static_cast<int>(oldSnapshot.sections[index].kind), kept);
    }

    result.clear();
    for (int index = 0; index < newSnapshot.sections.size(); ++index) {
        const Section& block = newSnapshot.sections[index];
        QStringList all;
        for (const Item& item : block.items) {
            all.append(item.id());
        }
        if (changes.insertedSections.contains(index)) {
            result.append(all);
            continue;
        }
        QVector<QString> places(block.items.size());
        for (const IndexPath& path : changes.insertedRows) {
            if (path.section == index) {
                places[path.row] = block.items[path.row].id();
            }
        }
        for (const RowMove& move : changes.movedRows) {
            if (move.to.section == index) {
                places[move.to.row] =
                    oldSnapshot.sections[move.from.section].items[move.from.row].id();
            }
        }
        const int kind = static_cast<int>(block.kind);
        if (!survivors.contains(kind)) {
            return false;
        }
        QStringList rest = survivors.value(kind);
        for (QString& place : places) {
            if (place.isNull()) {
                if (rest.isEmpty()) {
                    return false;
                }
                place = rest.takeFirst();
            }
        }
        if (!rest.isEmpty()) {
            return false;
        }
        result.append(QStringList::fromVector(places));
    }
    return true;
}

QVector<QStringList> sectionIds(const Snapshot& snapshot)
{
    QVector<QStringList> result;
    for (const Section& block : snapshot.sections) {
        QStringList list;
        for (const Item& item : block.items) {
            list.append(item.id());
        }
        result.append(list);
    }
    return result;
}

QStringList formatArguments(const QString& text)
{
    QStringList found;
    QRegularExpressionMatchIterator it = QRegularExpression(QStringLiteral("%\\d")).globalMatch(text);
    while (it.hasNext()) {
        found.append(it.next().captured(0));
    }
    found.sort();
    return found;
}

/** The glyphs the redesign keeps out of every text (scripts/check-forbidden-glyphs.py). */
bool hasForbiddenGlyph(const QString& text)
{
    static const QSet<uint> single{0x2012, 0x2013, 0x2014, 0x2015, 0x2026, 0x00D7, 0x00B7, 0x2022,
                                   0x2219, 0x22C5, 0x30FB, 0x2610, 0x2611, 0x2612, 0x2705, 0x2713,
                                   0x2714, 0x2715, 0x2716, 0x2717, 0x2718, 0x274C, 0x274E};
    for (uint codePoint : text.toUcs4()) {
        if (single.contains(codePoint) || (codePoint >= 0x2190 && codePoint <= 0x21FF)
            || (codePoint >= 0x27F0 && codePoint <= 0x27FF)
            || (codePoint >= 0x2900 && codePoint <= 0x297F)
            || (codePoint >= 0x2794 && codePoint <= 0x27BF)
            || (codePoint >= 0x2B00 && codePoint <= 0x2B4F)
            || (codePoint >= 0x2500 && codePoint <= 0x25FF)) {
            return true;
        }
    }
    return false;
}

} // namespace

/**
 * The Air screen's rules as plain values: which section a row stands in and in what order, what
 * each filter and the command line keep, every count and empty state, the update between two lists,
 * and the small helpers the rows use. The vectors are the iOS (AirListModelTests.swift) and Android
 * (AirModelTest.java) ones, so the three clients agree.
 */
class TestAirModel : public QObject
{
    Q_OBJECT
private slots:
    void sectionsStandInTheirOrderAndRowsSortByActivity();
    void contactsWithoutAConversationComeLastByName();
    void theNewestEntryGoneTakesItsActivityAlong();
    void missingSectionsAreNull();
    void requestsFilterKeepsCardsAndUnansweredContacts();
    void invitationsAreCardsAmongTheRequests();
    void transitFilterKeepsRowsWithWaitingMessages();
    void undeliveredMessagesWaitInTransitOnlyWhileThePersonIsAway();
    void rowMarkOfALastTextFollowsTheConversation();
    void favoritesFilterKeepsStarredRowsAndSavedMessages();
    void favoritesFilterDoesNotMatchEveryRow();
    void filterNamesRoundTrip();
    void queryMatchesTitlesIgnoringCaseAndMarksAndHidesRequests();
    void thePinnedRowStandsFirstWhateverItsReachOrActivity();
    void thePinnedRowIsFirstInEveryFilterAndSearchThatKeepsIt();
    void thePinnedRowStaysPutWhileTheListMoves();
    void savedMessagesStandsFirstUntilUnpinned();
    void theChatsThePersonPinnedStandBetweenSavedAndCommunity();
    void aPinGoesFirstAndNoMoreThanFiveChatsArePinned();
    void thePinsMarkTheRowsTheyName();
    void aChatThatIsGoneLeavesThePins();
    void onlyThePersonsPinsWearThePin();
    void messageHitsAreIgnoredWithoutAQuery();
    void highlightsCoverEveryMatchInTheOriginalText();
    void countsIgnoreTheFilterAndTheQuery();
    void onlySavedMessagesMeansNothingYet();
    void aRequestAloneIsNotNothing();
    void emptyStateForEachFilterAndForTheQuery();
    void flatRowsCarryHeadingsWithCounts();
    void aPersonComingOnlineIsTheOneRowThatMoves();
    void unchangedListsNeedNoUpdate();
    void aRowCannotMoveIntoASectionThatAppears();
    void tooManyChangesFallBackToAReload();
    void longestIncreasingRun();
    void randomUpdatesReplayIntoTheNewList();
    void commandLineTellsASearchFromAnId();
    void theIdFieldTakesAnIdInAnyUsualShape();
    void theCheckIsReallyChecked();
    void theVerdictsComeInTheirOrder();
    void aKeyToxcoreRefusesIsNamedBeforeTheRequestGoes();
    void theRulerCountsEachPart();
    void theIdFieldKeepsItsGroupsAndTheCaret();
    void theCommandLineReadsTheStartOfAnId();
    void theCommandLineOffersTheGroupOfAWholeKey();
    void theCommandLineOffersTheGroupOfALinkOfToday();
    void requestKeyShowsTheFirstTwelveDigitsInFours();
    void oneCardPerPersonWhateverCaseTheKeyArrivesIn();
    void previewsShowTheBodyWithoutReplyAndMentionMarkup();
    void aGroupRowNamesWhoWroteItsLastEntry();
    void markupThisBuildCannotReadIsShownInWords();
    void anEntryShowsAPlainMessageAsItCame();
    void ownWordsBeginAfterTheQuote();
    void friendReach();
    void friendSeenTodayIsStillLinkingRightAfterWeComeOnline();
    void aContactWhoseRequestWeAcceptedIsNotWaitingForAReply();
    void onlyAWorkingLinkCountsAsLive();
    void networkStateFromTheToxLinkAndTheDevice();
    void ourNodeIsOnlineOnlyDirectlyOrThroughARelay();
    void presenceIsUnknownWhileOurNodeIsNotOnline();
    void theSectionsByPresenceGiveWayToChatsWhileOurNodeIsNotOnline();
    void awayWordsChangeUnitAtTheSameSecondsAsOnIos();
    void toneIsTheSameOnEveryLaunchAndEveryClient();
    void tonesSpreadOverAllSix();
    void aTileWithoutAPhotoHasTheColoursOfTheVectors();
    void initialsTakeTheFirstLettersOfTwoWords();
    void everyAirStringExistsInEveryLanguageWithTheSameArguments();
    void aScreenReaderHearsWhatARowShows();
    void aDraftShowsOnOneLine();
    void aDraftReadsTheFieldOnlyAsFarAsTheRowGoes();
    void aScreenReaderHearsACardAMessageAndAnEntry();
};

void TestAirModel::sectionsStandInTheirOrderAndRowsSortByActivity()
{
    const QVector<Entry> entries{
        entry("away-old", Reach::away(7200), 10),
        entry("live-new", Reach::direct(), 300),
        entry("relay", Reach::relay(), 200),
        titled("group-live", "group-live", EntryKind::Group, Reach::group(2), 100),
        titled("group-empty", "group-empty", EntryKind::Group, Reach::group(0), 50),
        entry("linking", Reach::connecting(), 20),
        entry("pending", Reach::pending()),
        saved(),
    };
    const QVector<Request> requests{request("older", 1), request("newer", 2)};

    const Snapshot snapshot = buildAll(entries, requests);

    // KHANDAQ (wave 1, 30.11.2026): Saved Messages, pinned, first of all, over the requests.
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Requests,
                                                    SectionKind::Live, SectionKind::Away}));
    QCOMPARE(ids(snapshot, SectionKind::Pinned), (QStringList{"saved"}));
    QCOMPARE(ids(snapshot, SectionKind::Requests), (QStringList{"newer", "older"}));
    QCOMPARE(ids(snapshot, SectionKind::Live), (QStringList{"live-new", "relay", "group-live"}));
    QCOMPARE(ids(snapshot, SectionKind::Away),
             (QStringList{"group-empty", "linking", "away-old", "pending"}));
    QVERIFY(snapshot.section(SectionKind::Saved) == nullptr);
    QCOMPARE(snapshot.emptyState, EmptyState::None);
    QCOMPARE(snapshot.itemCount(), 10);
}

void TestAirModel::contactsWithoutAConversationComeLastByName()
{
    const QVector<Entry> entries{
        titled("k2", "zed", EntryKind::Contact),
        titled("k1", "Anna", EntryKind::Contact),
        titled("chat", "Bob", EntryKind::Direct, Reach::away(3600), 5),
        titled("k3", "anna", EntryKind::Contact),
    };

    const Snapshot snapshot = buildAll(entries);

    QCOMPARE(ids(snapshot, SectionKind::Away), (QStringList{"chat", "k1", "k3", "k2"}));
}

/**
 * KHANDAQ (inbox #61): the person deleted their newest message, or we took ours back before it
 * went: the conversation's activity goes back to the newest entry left, or to none, and the row
 * sorts by that one again. An older entry that goes changes nothing, and neither does an entry
 * when the activity is that of what is left already.
 */
void TestAirModel::theNewestEntryGoneTakesItsActivityAlong()
{
    const qint64 left = 1795867200000;
    const qint64 gone = left + 60 * 1000;
    // Theirs raised the activity as it came; ours as it went, a second behind its time at most
    // (MsgV3::sentMsAfter).
    QCOMPARE(Air::activityAfterRemoval(gone + 3, gone, left), left);
    QCOMPARE(Air::activityAfterRemoval(gone - 900, gone, left), left);
    // A call after the newest entry is among the entries left (GenericChatForm::getLatestTime).
    QCOMPARE(Air::activityAfterRemoval(gone + 3, gone, gone + 3), gone + 3);
    QCOMPARE(Air::activityAfterRemoval(gone + 3, gone, 0), qint64{0});
    QCOMPARE(Air::activityAfterRemoval(gone + 3, gone, -1), qint64{0});

    const qint64 older = left - 60 * 1000;
    QCOMPARE(Air::activityAfterRemoval(left + 3, older, left), left + 3);
    QCOMPARE(Air::activityAfterRemoval(left, gone, left), left);
    QCOMPARE(Air::activityAfterRemoval(older, gone, left), older);
    // An entry without a time is no entry the activity could have come from.
    QCOMPARE(Air::activityAfterRemoval(gone + 3, 0, left), gone + 3);
}

void TestAirModel::missingSectionsAreNull()
{
    const Snapshot snapshot = buildAll({entry("a")});

    QVERIFY(snapshot.section(SectionKind::Away) != nullptr);
    QVERIFY(snapshot.section(SectionKind::Live) == nullptr);
    QCOMPARE(snapshot.section(SectionKind::Away)->items.first().entry.id, QStringLiteral("a"));
}

void TestAirModel::requestsFilterKeepsCardsAndUnansweredContacts()
{
    const QVector<Entry> entries{entry("pending", Reach::pending()),
                                 entry("friend", Reach::direct()), saved()};

    const Snapshot snapshot = buildAll(entries, {request("r", 1)}, Filter::Requests);

    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Requests, SectionKind::Away}));
    QCOMPARE(ids(snapshot, SectionKind::Away), (QStringList{"pending"}));
    QCOMPARE(snapshot.emptyState, EmptyState::None);
}

/** A group invitation is a card in Requests like a friend request, newest first, and counted. */
void TestAirModel::invitationsAreCardsAmongTheRequests()
{
    const Request invitation =
        Request::invitation(QStringLiteral("ab12"), QString(64, QLatin1Char('b')),
                            QStringLiteral(" Family "), QStringLiteral("Yusuf"), false, QString(), 3);
    QCOMPARE(invitation.id, QStringLiteral("invite:ab12"));
    QCOMPARE(invitation.publicKey, QString(64, QLatin1Char('B')));
    QCOMPARE(invitation.groupName, QStringLiteral("Family"));
    QVERIFY(invitation.isInvitation());
    QVERIFY(!request("r", 1).isInvitation());

    const Snapshot snapshot =
        buildAll({entry("friend", Reach::direct())}, {request("r", 1), invitation}, Filter::Requests);
    QCOMPARE(ids(snapshot, SectionKind::Requests),
             (QStringList{QStringLiteral("invite:ab12"), QStringLiteral("r")}));
    QCOMPARE(snapshot.counts.requests, 2);
}

void TestAirModel::transitFilterKeepsRowsWithWaitingMessages()
{
    const QVector<Entry> entries{entry("waiting", Reach::away(3600), 0, 2), entry("clear"), saved()};

    const Snapshot snapshot = buildAll(entries, {request("r", 1)}, Filter::Transit);

    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Away}));
    QCOMPARE(ids(snapshot, SectionKind::Away), (QStringList{"waiting"}));
    QCOMPARE(snapshot.emptyState, EmptyState::None);
}

void TestAirModel::undeliveredMessagesWaitInTransitOnlyWhileThePersonIsAway()
{
    QCOMPARE(Reach::away(60).messagesInTransit(3), 3);
    QCOMPARE(Reach::connecting().messagesInTransit(2), 2);
    QCOMPARE(Reach::pending().messagesInTransit(1), 1);
    QCOMPARE(Reach::awayLongAgo().messagesInTransit(4), 4);
    QCOMPARE(Reach::direct().messagesInTransit(3), 0);
    QCOMPARE(Reach::relay().messagesInTransit(3), 0);
}

void TestAirModel::rowMarkOfALastTextFollowsTheConversation()
{
    // isDelivered, handedOver (toxcore took it), personOnline.
    QCOMPARE(outgoingTextDelivery(false, true, false), Delivery::Transit);
    QCOMPARE(outgoingTextDelivery(false, false, true), Delivery::Transit);
    QCOMPARE(outgoingTextDelivery(false, true, true), Delivery::Sent);
    QCOMPARE(outgoingTextDelivery(true, true, false), Delivery::Delivered);
    QCOMPARE(outgoingTextDelivery(true, true, true), Delivery::Delivered);
}

void TestAirModel::favoritesFilterKeepsStarredRowsAndSavedMessages()
{
    const QVector<Entry> entries{favorite("star"), entry("plain", Reach::direct()), saved()};

    const Snapshot snapshot = buildAll(entries, {}, Filter::Favorites);

    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Live}));
    QCOMPARE(ids(snapshot, SectionKind::Pinned), (QStringList{"saved"}));
    QCOMPARE(ids(snapshot, SectionKind::Live), (QStringList{"star"}));
    // Unpinned, it stands last there as well.
    QCOMPARE(kinds(buildAll({favorite("star"), unpinnedSaved()}, {}, Filter::Favorites)),
             (QVector<SectionKind>{SectionKind::Live, SectionKind::Saved}));
    QCOMPARE(snapshot.emptyState, EmptyState::None);
}

void TestAirModel::favoritesFilterDoesNotMatchEveryRow()
{
    const QVector<Entry> entries{entry("a", Reach::direct(), 1), entry("b", Reach::away(9), 2),
                                 saved()};

    const Snapshot snapshot = buildAll(entries, {}, Filter::Favorites);

    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned}));
    QCOMPARE(snapshot.emptyState, EmptyState::NoFavorites);
}

void TestAirModel::filterNamesRoundTrip()
{
    QCOMPARE(pillFilters(), (QVector<Filter>{Filter::Requests, Filter::Transit, Filter::Favorites}));
    QCOMPARE(filterFromName(QStringLiteral("transit")), Filter::Transit);
    QCOMPARE(filterFromName(QStringLiteral("nonsense")), Filter::All);
    for (Filter filter : {Filter::All, Filter::Requests, Filter::Transit, Filter::Favorites}) {
        QCOMPARE(filterFromName(filterName(filter)), filter);
    }
}

void TestAirModel::queryMatchesTitlesIgnoringCaseAndMarksAndHidesRequests()
{
    const QVector<Entry> entries{titled("a", QStringLiteral("Zoë Adams"), EntryKind::Direct,
                                        Reach::direct()),
                                 titled("b", "Bob", EntryKind::Direct), saved()};
    MessageHit hit;
    hit.id = QStringLiteral("m1");
    hit.chatId = QStringLiteral("b");
    hit.title = QStringLiteral("Bob");
    hit.snippet = QStringLiteral("zoe said hi");

    const Snapshot snapshot =
        build(entries, {request("r", 1)}, {hit}, Filter::All, QStringLiteral("  zoe "));

    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Live, SectionKind::Messages}));
    QCOMPARE(ids(snapshot, SectionKind::Live), (QStringList{"a"}));
    QCOMPARE(ids(snapshot, SectionKind::Messages), (QStringList{"m1"}));
    QCOMPARE(snapshot.emptyState, EmptyState::None);
}

void TestAirModel::thePinnedRowStandsFirstWhateverItsReachOrActivity()
{
    // Nobody online in it and its last message the oldest: it still comes first of the
    // conversations. KHANDAQ (wave 1, 30.11.2026): the pinned rows stand over the request cards,
    // Saved Messages first and Khandaq Community last of them.
    const QVector<Entry> entries{entry("live-new", Reach::direct(), 300),
                                 entry("away-old", Reach::away(7200), 10), community(), saved()};

    const Snapshot snapshot = buildAll(entries, {request("r", 1)});

    QCOMPARE(kinds(snapshot),
             (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Requests, SectionKind::Live,
                                   SectionKind::Away}));
    QCOMPARE(ids(snapshot, SectionKind::Pinned), (QStringList{"saved", "community"}));
    QCOMPARE(ids(snapshot, SectionKind::Away), (QStringList{"away-old"}));
    QCOMPARE(snapshot.emptyState, EmptyState::None);

    // Drawn: the pinned rows with no heading of their own, the card, then the sections, whose
    // counts leave them out.
    const QVector<Row> rows = snapshot.rows();
    QCOMPARE(rows.size(), 7);
    QCOMPARE(rows.at(0).type, Row::Type::Entry);
    QCOMPARE(rows.at(0).item.entry.id, QStringLiteral("saved"));
    QCOMPARE(rows.at(1).type, Row::Type::Entry);
    QCOMPARE(rows.at(1).item.entry.id, QStringLiteral("community"));
    QCOMPARE(rows.at(2).type, Row::Type::Request);
    QCOMPARE(rows.at(3).type, Row::Type::Header);
    QCOMPARE(rows.at(3).section, SectionKind::Live);
    QCOMPARE(rows.at(3).count, 1);
    QVERIFY(!sectionHasHeading(SectionKind::Pinned));

    // Online and with the newest message, it is first after Saved Messages all the same; with
    // Saved Messages unpinned, first of all.
    const Snapshot busy = buildAll(
        {entry("live-new", Reach::direct(), 300), community(Reach::group(3), 500), saved()});
    QCOMPARE(kinds(busy), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Live}));
    QCOMPARE(ids(busy, SectionKind::Pinned), (QStringList{"saved", "community"}));
    const Snapshot unpinned = buildAll({entry("live-new", Reach::direct(), 300),
                                        community(Reach::group(3), 500), unpinnedSaved()});
    QCOMPARE(kinds(unpinned),
             (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Live, SectionKind::Saved}));
    QCOMPARE(unpinned.rows().first().item.entry.id, QStringLiteral("community"));

    // Any other group, and the same one unpinned, sorts as before.
    Entry plain = community();
    plain.pinned = false;
    QCOMPARE(ids(buildAll({entry("away-old", Reach::away(7200), 10), plain}), SectionKind::Away),
             (QStringList{"away-old", "community"}));
}

void TestAirModel::thePinnedRowIsFirstInEveryFilterAndSearchThatKeepsIt()
{
    // In transit for a message of its own, it heads the rows that wait, even with fewer waiting.
    Snapshot snapshot = buildAll({entry("busy", Reach::direct(), 400, 5),
                                  community(Reach::group(2), 1, 1)},
                                 {}, Filter::Transit);
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Live}));
    QCOMPARE(snapshot.rows().first().item.entry.id, QStringLiteral("community"));

    // Starred, it heads the favorites; not starred, it is none of them.
    Entry starred = community();
    starred.isFavorite = true;
    snapshot = buildAll({favorite("star"), starred, unpinnedSaved()}, {}, Filter::Favorites);
    QCOMPARE(kinds(snapshot),
             (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Live, SectionKind::Saved}));
    QCOMPARE(ids(snapshot, SectionKind::Pinned), (QStringList{"community"}));
    snapshot = buildAll({favorite("star"), community(), unpinnedSaved()}, {}, Filter::Favorites);
    QVERIFY(snapshot.section(SectionKind::Pinned) == nullptr);

    // The Requests filter keeps cards and contacts who did not answer: never a group.
    snapshot = buildAll({entry("pending", Reach::pending()), community()}, {request("r", 1)},
                        Filter::Requests);
    QVERIFY(snapshot.section(SectionKind::Pinned) == nullptr);

    // The search finds it by its name and shows it before the other matches; a search that does
    // not match its name leaves it out.
    const QVector<Entry> people{
        titled("fan", "Community fan", EntryKind::Direct, Reach::direct(), 900), community()};
    snapshot = buildAll(people, {}, Filter::All, QStringLiteral("community"));
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Live}));
    QCOMPARE(snapshot.rows().first().item.entry.id, QStringLiteral("community"));
    QCOMPARE(ids(snapshot, SectionKind::Live), (QStringList{"fan"}));
    snapshot = buildAll(people, {}, Filter::All, QStringLiteral("fan"));
    QVERIFY(snapshot.section(SectionKind::Pinned) == nullptr);
    QCOMPARE(ids(snapshot, SectionKind::Live), (QStringList{"fan"}));
}

void TestAirModel::thePinnedRowStaysPutWhileTheListMoves()
{
    // Saved Messages unpinned, so that Khandaq Community is the pinned section alone.
    const QVector<Entry> before{entry("a", Reach::direct(), 10), entry("b", Reach::away(60), 20),
                                community(), unpinnedSaved()};
    QVector<Entry> after = before;
    after[0].activity = 30;
    after[1].reach = Reach::direct();
    // Its members come online and a message comes: it stays where it is.
    after[2].reach = Reach::group(4);
    after[2].activity = 40;

    const Snapshot oldSnapshot = buildAll(before);
    const Snapshot newSnapshot = buildAll(after);
    QCOMPARE(oldSnapshot.sections.first().kind, SectionKind::Pinned);
    QCOMPARE(newSnapshot.sections.first().kind, SectionKind::Pinned);

    Changes changes;
    QVERIFY(diff(oldSnapshot, newSnapshot, changes));
    for (const IndexPath& path : changes.deletedRows + changes.insertedRows) {
        QVERIFY(path.section != 0);
    }
    for (const RowMove& move : changes.movedRows) {
        QVERIFY(move.from.section != 0 && move.to.section != 0);
    }
    QVector<QStringList> replayed;
    QVERIFY(replay(changes, oldSnapshot, newSnapshot, replayed));
    QCOMPARE(replayed, sectionIds(newSnapshot));

    // Joined, it comes in on top; left, it goes, and the rest stays as it was.
    const Snapshot without = buildAll({before[0], before[1], before[3]});
    QVERIFY(diff(without, oldSnapshot, changes));
    QVERIFY(changes.insertedSections.contains(0));
    QVERIFY(replay(changes, without, oldSnapshot, replayed));
    QCOMPARE(replayed, sectionIds(oldSnapshot));
    QVERIFY(diff(oldSnapshot, without, changes));
    QVERIFY(changes.deletedSections.contains(0));
    QVERIFY(replay(changes, oldSnapshot, without, replayed));
    QCOMPARE(replayed, sectionIds(without));
}

void TestAirModel::savedMessagesStandsFirstUntilUnpinned()
{
    const QVector<Entry> entries{entry("live", Reach::direct(), 300),
                                 entry("away", Reach::away(60), 900), saved()};

    // Pinned (as it is by default): first, before the requests and the busiest chat.
    Snapshot snapshot = buildAll(entries, {request("r", 1)});
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Requests,
                                                    SectionKind::Live, SectionKind::Away}));
    QCOMPARE(snapshot.rows().first().item.entry.id, QStringLiteral("saved"));

    // Unpinned: back at its old place, the last section.
    QVector<Entry> unpinned = entries;
    unpinned[2] = unpinnedSaved();
    snapshot = buildAll(unpinned, {request("r", 1)});
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Requests, SectionKind::Live,
                                                    SectionKind::Away, SectionKind::Saved}));
    QCOMPARE(snapshot.rows().last().item.entry.id, QStringLiteral("saved"));

    // Pinned again: first again, and the list moves the row rather than drawing it anew.
    const Snapshot before = buildAll(unpinned);
    const Snapshot after = buildAll(entries);
    QCOMPARE(after.rows().first().item.entry.id, QStringLiteral("saved"));
    Changes changes;
    QVERIFY(diff(before, after, changes));
    QVector<QStringList> replayed;
    QVERIFY(replay(changes, before, after, replayed));
    QCOMPARE(replayed, sectionIds(after));
}

void TestAirModel::theChatsThePersonPinnedStandBetweenSavedAndCommunity()
{
    // The one pinned last stands first of the person's pins, whatever its reach or activity.
    const QVector<Entry> entries{entry("busy", Reach::direct(), 900),
                                 pinnedBy("older-pin", 1, Reach::direct(), 800),
                                 pinnedBy("newest-pin", 0, Reach::away(7200), 1),
                                 community(Reach::group(4), 999), saved()};

    const Snapshot snapshot = buildAll(entries, {request("r", 1)});
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Requests,
                                                    SectionKind::Live}));
    QCOMPARE(ids(snapshot, SectionKind::Pinned),
             (QStringList{"saved", "newest-pin", "older-pin", "community"}));
    QCOMPARE(ids(snapshot, SectionKind::Live), (QStringList{"busy"}));

    // A filter keeps the pins it matches, in the same order.
    QVector<Entry> starred = entries;
    starred[1].isFavorite = true;
    QCOMPARE(ids(buildAll(starred, {}, Filter::Favorites), SectionKind::Pinned),
             (QStringList{"saved", "older-pin"}));

    // Unpinned, the chat goes back among the others by its reach and activity.
    QVector<Entry> after = entries;
    after[2].pinned = false;
    after[2].pinIndex = -1;
    const Snapshot moved = buildAll(after);
    QCOMPARE(ids(moved, SectionKind::Pinned), (QStringList{"saved", "older-pin", "community"}));
    QCOMPARE(ids(moved, SectionKind::Away), (QStringList{"newest-pin"}));
    Changes changes;
    QVERIFY(diff(buildAll(entries), moved, changes));
    QVector<QStringList> replayed;
    QVERIFY(replay(changes, buildAll(entries), moved, replayed));
    QCOMPARE(replayed, sectionIds(moved));
}

void TestAirModel::aPinGoesFirstAndNoMoreThanFiveChatsArePinned()
{
    QCOMPARE(pinnedChatsLimit, 5);
    QStringList pins;
    for (int index = 1; index <= pinnedChatsLimit; ++index) {
        QCOMPARE(pinChat(&pins, QStringLiteral("c%1").arg(index), true), PinChange::Pinned);
    }
    QCOMPARE(pins, (QStringList{"c5", "c4", "c3", "c2", "c1"}));

    // The sixth is refused and nothing moves; one pinned already is the same.
    QCOMPARE(pinChat(&pins, QStringLiteral("c6"), true), PinChange::Full);
    QCOMPARE(pinChat(&pins, QStringLiteral("c3"), true), PinChange::Same);
    QCOMPARE(pins, (QStringList{"c5", "c4", "c3", "c2", "c1"}));

    // Unpinned, it leaves its place, and there is room for one more, which goes first.
    QCOMPARE(pinChat(&pins, QStringLiteral("c3"), false), PinChange::Unpinned);
    QCOMPARE(pinChat(&pins, QStringLiteral("c3"), false), PinChange::Same);
    QCOMPARE(pins, (QStringList{"c5", "c4", "c2", "c1"}));
    QCOMPARE(pinChat(&pins, QStringLiteral("c6"), true), PinChange::Pinned);
    QCOMPARE(pins, (QStringList{"c6", "c5", "c4", "c2", "c1"}));
}

void TestAirModel::thePinsMarkTheRowsTheyName()
{
    QVector<Entry> entries{entry("f:A"), entry("f:B"), entry("c:G"), community(), saved()};
    // Khandaq Community named among the pins by hand stays where the product put it.
    applyPins(&entries, {QStringLiteral("c:G"), QStringLiteral("community"), QStringLiteral("f:A")},
              false);
    QCOMPARE(entries[0].pinIndex, 2);
    QVERIFY(entries[0].pinned);
    QCOMPARE(entries[1].pinIndex, -1);
    QVERIFY(!entries[1].pinned);
    QCOMPARE(entries[2].pinIndex, 0);
    QVERIFY(entries[2].pinned);
    QCOMPARE(entries[3].pinIndex, -1);
    QVERIFY(entries[3].pinned);
    QVERIFY(entries[4].pinned);
    QCOMPARE(ids(buildAll(entries), SectionKind::Pinned),
             (QStringList{"saved", "c:G", "f:A", "community"}));

    // Saved Messages unpinned, as Settings keeps the flag; a chat no more among the pins is none.
    applyPins(&entries, {QStringLiteral("f:A")}, true);
    QVERIFY(!entries[4].pinned);
    QVERIFY(!entries[2].pinned);
    QCOMPARE(entries[0].pinIndex, 0);
    QCOMPARE(ids(buildAll(entries), SectionKind::Pinned), (QStringList{"f:A", "community"}));
    QCOMPARE(ids(buildAll(entries), SectionKind::Saved), (QStringList{"saved"}));
}

void TestAirModel::aChatThatIsGoneLeavesThePins()
{
    const QStringList pins{"f:A", "c:Gone", "f:B", "f:A"};
    QCOMPARE(presentPins(pins, {QStringLiteral("f:A"), QStringLiteral("f:B")}),
             (QStringList{"f:A", "f:B"}));
    QCOMPARE(presentPins(pins, {}), QStringList());

    // A pin of a chat that is gone counts no more against the limit.
    QStringList full{"f:1", "f:2", "f:3", "f:4", "c:Gone"};
    QCOMPARE(pinChat(&full, QStringLiteral("f:6"), true), PinChange::Full);
    QStringList kept =
        presentPins(full, {QStringLiteral("f:1"), QStringLiteral("f:2"), QStringLiteral("f:3"),
                           QStringLiteral("f:4"), QStringLiteral("f:6")});
    QCOMPARE(pinChat(&kept, QStringLiteral("f:6"), true), PinChange::Pinned);
    QCOMPARE(kept, (QStringList{"f:6", "f:1", "f:2", "f:3", "f:4"}));
}

void TestAirModel::onlyThePersonsPinsWearThePin()
{
    QVERIFY(saved().showsPin());
    QVERIFY(!unpinnedSaved().showsPin());
    QVERIFY(pinnedBy("f:A", 0).showsPin());
    // Pinned by the product: the row stands first without the mark.
    QVERIFY(!community().showsPin());
    QVERIFY(!entry("f:B").showsPin());
}

void TestAirModel::messageHitsAreIgnoredWithoutAQuery()
{
    MessageHit hit;
    hit.id = QStringLiteral("m1");
    hit.chatId = QStringLiteral("b");
    hit.title = QStringLiteral("Bob");

    const Snapshot snapshot =
        build({titled("b", "Bob", EntryKind::Direct)}, {}, {hit}, Filter::All, QStringLiteral(" "));

    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Away}));
}

void TestAirModel::highlightsCoverEveryMatchInTheOriginalText()
{
    using Ranges = QVector<QPair<int, int>>;
    QCOMPARE(matchRanges(QStringLiteral("Zoë and ZOE"), QStringLiteral("zoe")),
             (Ranges{qMakePair(0, 3), qMakePair(8, 11)}));
    // A decomposed letter keeps its mark inside the highlight.
    QCOMPARE(matchRanges(QStringLiteral("Zoë!"), QStringLiteral("zoe")), (Ranges{qMakePair(0, 4)}));
    QCOMPARE(matchRanges(QStringLiteral("Привет мир"), QStringLiteral("МИР")),
             (Ranges{qMakePair(7, 10)}));
    QVERIFY(matchRanges(QStringLiteral("abc"), QStringLiteral("  ")).isEmpty());
    QVERIFY(matchRanges(QString{}, QStringLiteral("a")).isEmpty());
    QVERIFY(matchRanges(QStringLiteral("abc"), QStringLiteral("x")).isEmpty());
}

void TestAirModel::countsIgnoreTheFilterAndTheQuery()
{
    const QVector<Entry> entries{entry("a", Reach::away(3600), 0, 2),
                                 entry("b", Reach::away(3600), 0, 1), saved()};
    const QVector<Request> requests{request("r1", 1), request("r2", 2)};

    for (Filter filter : {Filter::All, Filter::Requests, Filter::Transit, Filter::Favorites}) {
        for (const QString& query : {QString{}, QStringLiteral("nothing like it")}) {
            const Snapshot snapshot = buildAll(entries, requests, filter, query);
            QCOMPARE(snapshot.counts.requests, 2);
            QCOMPARE(snapshot.counts.transit, 3);
        }
    }
}

void TestAirModel::onlySavedMessagesMeansNothingYet()
{
    const Snapshot snapshot = buildAll({saved()});

    QCOMPARE(snapshot.emptyState, EmptyState::NothingYet);
    QCOMPARE(kinds(snapshot), (QVector<SectionKind>{SectionKind::Pinned}));
    QCOMPARE(buildAll({unpinnedSaved()}).emptyState, EmptyState::NothingYet);
    QCOMPARE(buildAll({}).emptyState, EmptyState::NothingYet);
}

void TestAirModel::aRequestAloneIsNotNothing()
{
    QCOMPARE(buildAll({saved()}, {request("r", 1)}).emptyState, EmptyState::None);
}

void TestAirModel::emptyStateForEachFilterAndForTheQuery()
{
    const QVector<Entry> entries{entry("a"), saved()};

    QCOMPARE(buildAll(entries, {}, Filter::Requests).emptyState, EmptyState::NoRequests);
    QCOMPARE(buildAll(entries, {}, Filter::Transit).emptyState, EmptyState::NoTransit);
    QCOMPARE(buildAll(entries, {}, Filter::Favorites).emptyState, EmptyState::NoFavorites);
    QCOMPARE(buildAll(entries, {}, Filter::All, QStringLiteral("qqq")).emptyState, EmptyState::NoMatch);
    QCOMPARE(buildAll(entries, {}, Filter::All).emptyState, EmptyState::None);
    // The start of an ID gets the row "New contact with this ID" instead of "nothing found".
    QCOMPARE(buildAll(entries, {}, Filter::All, QStringLiteral("56a1 ade4 b65b")).emptyState,
             EmptyState::None);
}

void TestAirModel::flatRowsCarryHeadingsWithCounts()
{
    const Snapshot snapshot =
        buildAll({entry("a", Reach::direct(), 2), entry("b", Reach::direct(), 1), entry("c")},
                 {request("r", 1)});
    const QVector<Row> rows = snapshot.rows();

    QStringList rowIds;
    for (const Row& row : rows) {
        rowIds.append(row.id());
    }
    QCOMPARE(rowIds, (QStringList{"request:r", "header:live", "entry:a", "entry:b", "header:away",
                                  "entry:c"}));
    QCOMPARE(rows[1].count, 2);
    QCOMPARE(rows[4].count, 1);
}

void TestAirModel::aPersonComingOnlineIsTheOneRowThatMoves()
{
    const QVector<Entry> before{entry("a", Reach::direct(), 30), entry("b", Reach::away(3600), 20),
                                entry("c", Reach::away(3600), 10)};
    const QVector<Entry> after{entry("a", Reach::direct(), 30), entry("b", Reach::away(3600), 20),
                               entry("c", Reach::direct(), 10)};

    Changes changes;
    QVERIFY(diff(buildAll(before), buildAll(after), changes));

    QCOMPARE(changes.movedRows, (QVector<RowMove>{RowMove{IndexPath{1, 1}, IndexPath{0, 1}}}));
    QVERIFY(changes.deletedRows.isEmpty());
    QVERIFY(changes.insertedRows.isEmpty());
    QVERIFY(changes.deletedSections.isEmpty());
    QVERIFY(changes.insertedSections.isEmpty());
}

void TestAirModel::unchangedListsNeedNoUpdate()
{
    const Snapshot snapshot =
        buildAll({entry("a", Reach::direct(), 3), entry("b", Reach::away(3600), 2), saved()},
                 {request("r", 1)});

    Changes changes;
    QVERIFY(diff(snapshot, snapshot, changes));
    QVERIFY(changes.isEmpty());
}

void TestAirModel::aRowCannotMoveIntoASectionThatAppears()
{
    const QVector<Entry> before{entry("a", Reach::away(3600), 2), entry("b", Reach::away(3600), 1)};
    const QVector<Entry> after{entry("a", Reach::direct(), 2), entry("b", Reach::away(3600), 1)};

    Changes changes;
    QVERIFY(diff(buildAll(before), buildAll(after), changes));

    QCOMPARE(changes.insertedSections, (QSet<int>{0}));
    QCOMPARE(changes.deletedRows, (QVector<IndexPath>{IndexPath{0, 0}}));
    QVERIFY(changes.insertedRows.isEmpty());
    QVERIFY(changes.movedRows.isEmpty());
}

void TestAirModel::tooManyChangesFallBackToAReload()
{
    QVector<Entry> before;
    QVector<Entry> after;
    for (int index = 0; index < 50; ++index) {
        before.append(entry(QStringLiteral("p%1").arg(index), Reach::away(3600), index));
        after.append(entry(QStringLiteral("p%1").arg(index + 50), Reach::away(3600), index + 50));
    }

    Changes changes;
    QVERIFY(!diff(buildAll(before), buildAll(after), changes));
}

void TestAirModel::longestIncreasingRun()
{
    QCOMPARE(Air::longestIncreasingRun({}), QSet<int>{});
    QCOMPARE(Air::longestIncreasingRun({0, 1, 2}), (QSet<int>{0, 1, 2}));
    QCOMPARE(Air::longestIncreasingRun({2, 1, 0}).size(), 1);
    QCOMPARE(Air::longestIncreasingRun({0, 3, 1, 2, 4}), (QSet<int>{0, 2, 3, 4}));
}

void TestAirModel::randomUpdatesReplayIntoTheNewList()
{
    SeededGenerator generator(20261111);
    int animated = 0;
    const int rounds = 300;

    for (int round = 0; round < rounds; ++round) {
        QVector<Entry> before;
        const int count = generator.below(14);
        for (int index = 0; index < count; ++index) {
            before.append(entry(QStringLiteral("p%1").arg(index), randomReach(generator),
                                randomActivity(generator)));
        }
        QVector<Entry> after;
        for (const Entry& old : before) {
            switch (generator.below(6)) {
            case 0:
                continue;
            case 1:
                after.append(entry(old.id, randomReach(generator), old.activity));
                break;
            case 2:
                after.append(entry(old.id, old.reach, randomActivity(generator)));
                break;
            default:
                after.append(old);
                break;
            }
        }
        const int added = generator.below(3);
        for (int index = 0; index < added; ++index) {
            after.append(entry(QStringLiteral("n%1").arg(index), randomReach(generator),
                               randomActivity(generator)));
        }
        QVector<Request> oldRequests;
        const int requestCount = generator.below(3);
        for (int index = 0; index < requestCount; ++index) {
            oldRequests.append(request(QStringLiteral("r%1").arg(index), index));
        }
        QVector<Request> newRequests = oldRequests;
        if (generator.below(2) == 0 && !newRequests.isEmpty()) {
            newRequests.removeFirst();
        }
        if (generator.below(2) == 0) {
            before.append(saved());
            after.append(saved());
        }

        const Snapshot oldSnapshot = buildAll(before, oldRequests);
        const Snapshot newSnapshot = buildAll(after, newRequests);

        Changes changes;
        if (!diff(oldSnapshot, newSnapshot, changes)) {
            continue;
        }
        ++animated;
        QVector<QStringList> replayed;
        QVERIFY(replay(changes, oldSnapshot, newSnapshot, replayed));
        QCOMPARE(replayed, sectionIds(newSnapshot));
    }

    // Lists this small stay far below the animation limit, so almost every round must animate.
    QVERIFY(animated > rounds * 9 / 10);
}

void TestAirModel::commandLineTellsASearchFromAnId()
{
    const QString address = QStringLiteral(
        "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5");
    const QString publicKey = address.left(64);

    auto check = [](const QString& raw, Command::Type type, const QString& value) {
        const Command command = Command::parse(raw);
        return command.type == type && command.value == value;
    };

    QVERIFY(check(QString{}, Command::Type::Empty, QString{}));
    QVERIFY(check(QStringLiteral("  \n "), Command::Type::Empty, QString{}));
    QVERIFY(check(QStringLiteral("  Alice  "), Command::Type::Query, QStringLiteral("Alice")));
    // Hex letters in ordinary words are still a search.
    QVERIFY(check(QStringLiteral("cafe bead"), Command::Type::Query, QStringLiteral("cafe bead")));
    // A bare key has the length of a group ID: never taken for a person's ID.
    QVERIFY(check(publicKey, Command::Type::Query, publicKey));
    QVERIFY(check(address + "0", Command::Type::Query, address + "0"));

    const QString pasted = address.left(30).toLower() + " \n" + address.mid(30);
    QVERIFY(check(pasted, Command::Type::ContactAddress, address));
    QVERIFY(check(QStringLiteral("tox://") + address, Command::Type::ContactAddress, address));
    QVERIFY(check(QStringLiteral("Tox:") + address, Command::Type::ContactAddress, address));
    QVERIFY(check(QStringLiteral("​") + address + QStringLiteral("﻿"),
                  Command::Type::ContactAddress, address));
    QVERIFY(check(address, Command::Type::ContactAddress, address));
    // Only one prefix comes off.
    QVERIFY(check(QStringLiteral("tox:tox:") + address, Command::Type::Query,
                  QStringLiteral("tox:tox:") + address));
    QCOMPARE(standaloneToxAddress(address).size(), toxAddressHexLength);
}

namespace {
/** A whole ID with a correct check (the one of the iOS and Android tests). */
const QString goodAddress =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5");
/** The profile's own ID, also with a correct check, since toxcore makes it. */
const QString ownAddress =
    QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A7100000000062A");

/** The check toxcore puts at the end of an ID, for building one in a test. */
QString checkFor(const QString& keyAndAntispam)
{
    const QByteArray bytes = QByteArray::fromHex(keyAndAntispam.toLatin1());
    unsigned char check[2] = {0, 0};
    for (int i = 0; i < bytes.size(); ++i) {
        check[i % 2] ^= static_cast<unsigned char>(bytes.at(i));
    }
    return QString::fromLatin1(QByteArray(reinterpret_cast<const char*>(check), 2).toHex().toUpper());
}

/**
 * The verdict on hex with these contacts, open requests and blocked keys. A function, since a
 * lambda takes no default arguments in C++11.
 */
IdVerdict verdict(const QString& hex, const QSet<QString>& contacts = {},
                  const QSet<QString>& requests = {}, const QSet<QString>& blocked = {})
{
    return IdVerdict::of(
        hex, ownAddress, [&contacts](const QString& k) { return contacts.contains(k); },
        [&requests](const QString& k) { return requests.contains(k); },
        [&blocked](const QString& k) { return blocked.contains(k); });
}
} // namespace

void TestAirModel::theIdFieldTakesAnIdInAnyUsualShape()
{
    const QString address = goodAddress;
    QCOMPARE(cleanToxId(address.toLower()), address);
    QCOMPARE(cleanToxId(QStringLiteral("tox:") + address), address);
    QCOMPARE(cleanToxId(QStringLiteral("TOX://") + address.left(40) + QStringLiteral("\n  ")
                        + address.mid(40)),
             address);
    QCOMPARE(cleanToxId(QStringLiteral("\u200B") + groupedHex(address) + QStringLiteral("\uFEFF")),
             address);
    // A sentence around a whole ID: the ID, not the hex letters of the words.
    QCOMPARE(cleanToxId(QStringLiteral("My ID is ") + address + QStringLiteral(", add me")), address);
    // Anything longer is cut at 76 characters.
    QCOMPARE(cleanToxId(address + QStringLiteral("ABCD")).size(), toxAddressHexLength);
    QCOMPARE(cleanToxId(QStringLiteral("12 34 ab")), QStringLiteral("1234AB"));
    QCOMPARE(cleanToxId(QString{}), QString{""});
    QCOMPARE(groupedHex(QStringLiteral("1234567890")), QStringLiteral("1234 5678 90"));
    QCOMPARE(groupedHex(QString{}), QString{""});
}

void TestAirModel::theCheckIsReallyChecked()
{
    const QString address = goodAddress;
    QVERIFY(toxIdCheckMatches(address));
    QString lastWrong = address;
    lastWrong[75] = address.endsWith(QLatin1Char('5')) ? QLatin1Char('6') : QLatin1Char('5');
    QVERIFY(!toxIdCheckMatches(lastWrong));
    // A typo in the key is caught too: the old field recomputed the check and hid it.
    QString keyTypo = address;
    keyTypo[10] = keyTypo.at(10) == QLatin1Char('A') ? QLatin1Char('B') : QLatin1Char('A');
    QVERIFY(!toxIdCheckMatches(keyTypo));
    QVERIFY(!toxIdCheckMatches(address.left(64)));
    QVERIFY(!toxIdCheckMatches(address.left(75) + QLatin1Char('G')));
    QCOMPARE(checkFor(address.left(72)), address.right(4));
}

void TestAirModel::theVerdictsComeInTheirOrder()
{
    const QString address = goodAddress;
    const QString key = address.left(64);

    QCOMPARE(verdict(QString{}).kind, IdVerdict::Kind::Empty);
    const IdVerdict partial = verdict(key);
    QCOMPARE(partial.kind, IdVerdict::Kind::Partial);
    QCOMPARE(partial.left, 12);
    QCOMPARE(verdict(address.left(75) + QLatin1Char('0')).kind, IdVerdict::Kind::BadCheck);
    const IdVerdict ok = verdict(address);
    QCOMPARE(ok.kind, IdVerdict::Kind::Ok);
    QCOMPARE(ok.address(), address);

    const IdVerdict contact = verdict(address, {key});
    QCOMPARE(contact.kind, IdVerdict::Kind::Contact);
    QCOMPARE(contact.value, key);
    QVERIFY(contact.address().isNull());
    // A contact wins over a request and a block, a request over a block.
    QCOMPARE(verdict(address, {key}, {key}, {key}).kind, IdVerdict::Kind::Contact);
    QCOMPARE(verdict(address, {}, {key}, {key}).kind, IdVerdict::Kind::TheyAsked);
    QVERIFY(verdict(address, {}, {key}).address().isNull());

    const IdVerdict blocked = verdict(address, {}, {}, {key});
    QCOMPARE(blocked.kind, IdVerdict::Kind::Blocked);
    // A blocked key may be asked again: that lifts the block.
    QCOMPARE(blocked.address(), address);

    // Your own ID with another antispam is still yours, and a bad check comes before it.
    const QString ownOtherAntispam = ownAddress.left(64) + QStringLiteral("12345678");
    QCOMPARE(verdict(ownOtherAntispam + checkFor(ownOtherAntispam)).kind, IdVerdict::Kind::Own);
    QCOMPARE(verdict(ownOtherAntispam + QStringLiteral("0000")).kind, IdVerdict::Kind::BadCheck);
    QCOMPARE(verdict(ownAddress).kind, IdVerdict::Kind::Own);
}

/**
 * A key toxcore refuses, its last byte 0x80 or more (crypto_core.c, public_key_valid), with a
 * check that holds: toxcore answers a request to it as a failed checksum, and the field said "The
 * ID is fine". The verdict names it now, Send stays off, and the check part of the ruler holds
 * (docs/PARITY.md CNT-13).
 */
void TestAirModel::aKeyToxcoreRefusesIsNamedBeforeTheRequestGoes()
{
    const QString refused = goodAddress.left(62) + QStringLiteral("D3914537A3");
    const QString id = refused + checkFor(refused);
    QVERIFY(toxIdCheckMatches(id));
    QVERIFY(!toxIdKeyUsable(id));
    QVERIFY(toxIdKeyUsable(goodAddress));
    QVERIFY(!toxIdKeyUsable(goodAddress.left(64)));
    const IdVerdict bad = verdict(id);
    QCOMPARE(bad.kind, IdVerdict::Kind::BadKey);
    QVERIFY(bad.address().isNull());
    QCOMPARE(bad.check(), IdVerdict::Check::Good);
    // The bit at its edge: 0x80 is refused, 0x7F is a key.
    const QString edge = goodAddress.left(62) + QStringLiteral("80914537A3");
    QCOMPARE(verdict(edge + checkFor(edge)).kind, IdVerdict::Kind::BadKey);
    const QString under = goodAddress.left(62) + QStringLiteral("7F914537A3");
    QCOMPARE(verdict(under + checkFor(under)).kind, IdVerdict::Kind::Ok);
    // A failed check still says so first.
    QCOMPARE(verdict(refused + QStringLiteral("0000")).kind, IdVerdict::Kind::BadCheck);
}

void TestAirModel::theRulerCountsEachPart()
{
    const auto filled = [](int count) {
        QVector<int> result;
        for (const RulerPart& part : RulerPart::parts(count)) {
            result << part.filled;
        }
        return result;
    };
    QCOMPARE(filled(0), QVector<int>({0, 0, 0}));
    QCOMPARE(filled(30), QVector<int>({30, 0, 0}));
    QCOMPARE(filled(70), QVector<int>({64, 6, 0}));
    QCOMPARE(filled(76), QVector<int>({64, 8, 4}));
    QCOMPARE(filled(90), QVector<int>({64, 8, 4}));
    QVector<int> sizes;
    for (const RulerPart& part : RulerPart::parts(76)) {
        sizes << part.size;
    }
    QCOMPARE(sizes, QVector<int>({64, 8, 4}));

    IdVerdict partial;
    partial.kind = IdVerdict::Kind::Partial;
    partial.left = 3;
    QCOMPARE(partial.check(), IdVerdict::Check::Filling);
    IdVerdict bad;
    bad.kind = IdVerdict::Kind::BadCheck;
    QCOMPARE(bad.check(), IdVerdict::Check::Bad);
    IdVerdict own;
    own.kind = IdVerdict::Kind::Own;
    QCOMPARE(own.check(), IdVerdict::Check::Good);
}

void TestAirModel::theIdFieldKeepsItsGroupsAndTheCaret()
{
    using State = IdFieldState;
    const auto state = [](const QString& text, int caret) {
        State result;
        result.text = text;
        result.caret = caret;
        return result;
    };
    // Typing at the end: a closed group keeps the caret at its end until the next character.
    QCOMPARE(State::regroup(QStringLiteral("abcd"), 4), state(QStringLiteral("ABCD"), 4));
    QCOMPARE(State::regroup(QStringLiteral("ABCDE"), 5), state(QStringLiteral("ABCD E"), 6));
    // Typing inside: the caret stays after the character typed, past the space of a full group.
    QCOMPARE(State::regroup(QStringLiteral("ABC9D EF"), 4), state(QStringLiteral("ABC9 DEF"), 5));
    QCOMPARE(State::regroup(QStringLiteral("A9BCD EF"), 2), state(QStringLiteral("A9BC DEF"), 2));
    // Letters that are not hex and spaces typed by hand do not stay.
    QCOMPARE(State::regroup(QStringLiteral("ABCD Ex"), 7), state(QStringLiteral("ABCD E"), 6));
    QCOMPARE(State::regroup(QStringLiteral("ABCD  "), 6), state(QStringLiteral("ABCD"), 4));
    // A paste lands whole, cleaned, with the caret at its end.
    const QString pasted = QStringLiteral("tox:") + goodAddress.toLower();
    const State whole = State::regroup(pasted, pasted.size());
    QCOMPARE(whole.text, groupedHex(goodAddress));
    QCOMPARE(whole.caret, whole.text.size());
    QCOMPARE(State::regroup(QString{}, 0), state(QString{""}, 0));

    // Backspace after a group space takes the character before it, not only the space.
    QCOMPARE(State::erase(QStringLiteral("ABCD EF"), 5, false), state(QStringLiteral("ABCE F"), 3));
    QCOMPARE(State::erase(QStringLiteral("ABCD EF"), 7, false), state(QStringLiteral("ABCD E"), 6));
    QCOMPARE(State::erase(QStringLiteral("ABCD E"), 6, false), state(QStringLiteral("ABCD"), 4));
    QCOMPARE(State::erase(QStringLiteral("ABCD"), 0, false), state(QStringLiteral("ABCD"), 0));
    // Delete before a group space takes the character after it.
    QCOMPARE(State::erase(QStringLiteral("ABCD EF01"), 4, true), state(QStringLiteral("ABCD F01"), 5));
    QCOMPARE(State::erase(QStringLiteral("ABCD EF01"), 9, true), state(QStringLiteral("ABCD EF01"), 9));
}

void TestAirModel::theCommandLineReadsTheStartOfAnId()
{
    const QString address = goodAddress;
    QCOMPARE(commandIdCandidate(address.left(12)), address.left(12));
    QVERIFY(commandIdCandidate(address.left(11)).isNull());
    QVERIFY(commandIdCandidate(QStringLiteral("Amina Safina")).isNull());
    QCOMPARE(commandIdCandidate(QStringLiteral("tox:") + address.toLower()), address);
    QCOMPARE(commandIdCandidate(QStringLiteral(" 56A1 ADE4\nB65B ")),
             QStringLiteral("56A1ADE4B65B"));
    QVERIFY(commandIdCandidate(address + QLatin1Char('0')).isNull());
    // Twelve hex letters without a digit are a word, not the start of an ID.
    QVERIFY(commandIdCandidate(QStringLiteral("DEADBEEFCAFE")).isNull());
    QVERIFY(commandIdCandidate(QStringLiteral("56A1 ADE4 B65G")).isNull());
}

/**
 * A whole key of 64 characters is a group key and the start of a Tox ID alike: both are offered,
 * New contact first. The key of a group in the list opens that group alone, a contact's key is
 * never a group to join, and the link of a group's QR code is its key alone.
 */
void TestAirModel::theCommandLineOffersTheGroupOfAWholeKey()
{
    const QString groupKey =
        QStringLiteral("8F2A41C07D3B9E6152A4F0C8B7D3E9A1C2F4B6D8E0A1C3E5F7B9D1F3A5C7E9B1");
    const QString contactKey = goodAddress.left(toxKeyHexLength);
    QStringList groups;
    QStringList contacts;
    const auto offer = [&groups, &contacts](const QString& raw) {
        return CommandOffer::of(
            raw, [&groups](const QString& key) { return groups.contains(key); },
            [&contacts](const QString& key) { return contacts.contains(key); });
    };

    // Unknown: both, in any shape the start of an ID takes.
    CommandOffer both = offer(groupKey);
    QCOMPARE(both.contactId, groupKey);
    QCOMPARE(both.groupKey, groupKey);
    QVERIFY(!both.groupListed);
    both = offer(QStringLiteral(" tox:") + groupedHex(groupKey.toLower()) + QLatin1Char('\n'));
    QCOMPARE(both.contactId, groupKey);
    QCOMPARE(both.groupKey, groupKey);

    // In the list: the group alone, to open.
    groups << groupKey;
    const CommandOffer listed = offer(groupKey);
    QVERIFY(listed.contactId.isNull());
    QCOMPARE(listed.groupKey, groupKey);
    QVERIFY(listed.groupListed);

    // A contact's key is not read as a group.
    contacts << contactKey;
    const CommandOffer contact = offer(contactKey);
    QCOMPARE(contact.contactId, contactKey);
    QVERIFY(contact.groupKey.isNull());

    // The link of a group's QR code: the group alone, listed or not.
    const CommandOffer link = offer(QStringLiteral("khandaq:group:") + groupKey.toLower());
    QVERIFY(link.contactId.isNull());
    QCOMPARE(link.groupKey, groupKey);
    QVERIFY(link.groupListed);
    groups.clear();
    QVERIFY(!offer(QStringLiteral("KHANDAQ:GROUP:") + groupKey).groupListed);
    QVERIFY(offer(QStringLiteral("khandaq:group:") + groupKey.left(63)).groupKey.isNull());
    QVERIFY(offer(QStringLiteral("khandaq:group:") + groupKey.left(63)).contactId.isNull());

    // Any other length is the start of a Tox ID, a whole one included, and words stay a search.
    for (const QString& start : {goodAddress.left(12), goodAddress.left(63),
                                 goodAddress.left(65), goodAddress}) {
        const CommandOffer id = offer(start);
        QCOMPARE(id.contactId, start);
        QVERIFY(id.groupKey.isNull());
    }
    const CommandOffer words = offer(QStringLiteral("Book club"));
    QVERIFY(words.contactId.isNull());
    QVERIFY(words.groupKey.isNull());
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): the link of a group of today, its web or its app
 * form, alone or in the invitation that carries it, offers that group alone, listed or not, as the
 * link of a group's QR code does; a person's link and one that does not open offer no group, nor
 * New contact.
 */
void TestAirModel::theCommandLineOffersTheGroupOfALinkOfToday()
{
    // The links tools/links/link_vectors_check.py builds: with "Study circle", with no name, and
    // the second with its check broken.
    const QString groupKey =
        QStringLiteral("8F2A41C07D3B9E6152A4F0C8B7D3E9A1C2F4B6D8E0A1C3E5F7B9D1F3A5C7E9B1");
    const QString web = QStringLiteral("https://khandaq.org/g#1.") + groupKey
                        + QStringLiteral(".U3R1ZHkgY2lyY2xl.65C8CF");
    const QString app = QStringLiteral("khandaq://g/1.") + groupKey + QStringLiteral(".AF2188");
    const QString damaged =
        QStringLiteral("https://khandaq.org/g#1.") + groupKey + QStringLiteral(".AF2180");
    const QString person =
        QStringLiteral("https://khandaq.org/u#1.") + goodAddress + QStringLiteral(".6F5E43");
    QStringList groups;
    const auto offer = [&groups](const QString& raw) {
        return CommandOffer::of(
            raw, [&groups](const QString& key) { return groups.contains(key); }, {});
    };

    const QStringList links{web, app, QStringLiteral("Join «Study circle» on Khandaq: ") + web};
    for (const QString& link : links) {
        const CommandOffer found = offer(link);
        QVERIFY2(found.contactId.isNull(), qPrintable(link));
        QCOMPARE(found.groupKey, groupKey);
        QVERIFY(!found.groupListed);
    }
    groups << groupKey;
    QVERIFY(offer(web).groupListed);
    QVERIFY(offer(app).groupListed);

    for (const QString& none : {person, damaged}) {
        const CommandOffer nothing = offer(none);
        QVERIFY2(nothing.contactId.isNull(), qPrintable(none));
        QVERIFY2(nothing.groupKey.isNull(), qPrintable(none));
    }
}

void TestAirModel::requestKeyShowsTheFirstTwelveDigitsInFours()
{
    QCOMPARE(groupedKey(QStringLiteral("56a1ade4b65b86bcd51cc73e")),
             QStringLiteral("56A1 ADE4 B65B"));
    QCOMPARE(groupedKey(QStringLiteral("56A1AD")), QStringLiteral("56A1 AD"));
    QCOMPARE(groupedKey(QString{}), QString{""});
}

void TestAirModel::oneCardPerPersonWhateverCaseTheKeyArrivesIn()
{
    const Request lower =
        Request::make(QStringLiteral("abcd"), QStringLiteral("  hello  "), QString{}, 1);
    QCOMPARE(lower.id, QStringLiteral("ABCD"));
    QCOMPARE(lower.publicKey, QStringLiteral("ABCD"));
    QCOMPARE(lower.message, QStringLiteral("hello"));
}

void TestAirModel::previewsShowTheBodyWithoutReplyAndMentionMarkup()
{
    // The wire forms are the ones khandaq-ios MessageReplyHelper.encode and GroupMentionHelper write.
    QCOMPARE(plainMessageBody(QStringLiteral("  plain text \n")), QStringLiteral("plain text"));
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|42|56A1ADE4|1762800000000|Amina]\nwhat time?\n"
                                             "[KQ/end]\nat five")),
             QStringLiteral("at five"));
    // A name with a bar in it stays part of the header.
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|42|56A1|1762800000000|A|B]\nq\n[KQ/end]\nbody")),
             QStringLiteral("body"));
    // Without the footer the first line after the header is the quote.
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|7|AB|1|Yusuf]\n\nquoted line\nthe answer")),
             QStringLiteral("the answer"));
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|7|AB|1|Yusuf]\nquoted only")), QString());
    // Not a number where the id and the time go: no reply, but markup this build cannot read,
    // which shows the words after it (DESIGN.md "Unknown markup").
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|x|AB|1|Yusuf] hi")), QStringLiteral("hi"));
    QCOMPARE(plainMessageBody(QStringLiteral("----\nold quote\n----\n  the reply")),
             QStringLiteral("the reply"));
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|m|56A1ADE4:amina][KQ/m] @amina look")),
             QStringLiteral("@amina look"));
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|m]56A1ADE4,amina[|KQ|m]@amina look")),
             QStringLiteral("@amina look"));
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|1|AB|2|N]\nq\n[KQ/end]\n[KQ|m|AB:n][KQ/m]both")),
             QStringLiteral("both"));
    // Control characters other than line breaks go (a trailing NUL from older builds).
    QCOMPARE(plainMessageBody(QStringLiteral("[KQ|1|AB|2|N]\nq\n[KQ/end]\nok") + QChar(0)),
             QStringLiteral("ok"));
}

void TestAirModel::markupThisBuildCannotReadIsShownInWords()
{
    // The vectors of khandaq-ios AirPacketTests: a newer reply keeps its words, without a quote.
    const MessageText newerReply =
        readMessageText(QStringLiteral("[KQ|r2|ABCDEF12|Amina]\nquote\n[KQ/end]\nСалам"));
    QVERIFY(!newerReply.reply);
    QVERIFY(newerReply.marked);
    QVERIFY(!newerReply.unreadable);
    QCOMPARE(newerReply.body, QStringLiteral("Салам"));

    // Nothing after the markup: the message is said in words, in the transcript and elsewhere.
    const QString poll = QStringLiteral("[KQ|poll|1|2|3]");
    QVERIFY(readMessageText(poll).unreadable);
    QCOMPARE(readMessageText(poll).body, QString());
    QCOMPARE(AirStrings::messageWords(poll),
             QStringLiteral("This message is in a form this app cannot show yet"));
    QCOMPARE(AirStrings::messageWords(QStringLiteral("[KQ|m|ABCDEF12:amina][KQ/m]")),
             QStringLiteral("This message is in a form this app cannot show yet"));

    // A reply in the current form: its quote, then its words.
    const MessageText reply = readMessageText(
        QStringLiteral("[KQ|42|ABCDEF12|1700000000000|Amina]\nquote\n[KQ/end]\nСалам"));
    QVERIFY(reply.reply);
    QVERIFY(reply.marked);
    QCOMPARE(reply.replyName, QStringLiteral("Amina"));
    QCOMPARE(reply.replyPreview, QStringLiteral("quote"));
    QCOMPARE(reply.body, QStringLiteral("Салам"));
    QCOMPARE(AirStrings::messageWords(reply.body), QStringLiteral("Салам"));
    // A reply that quotes words but says nothing more is still a reply, not an unreadable form.
    const MessageText quoteOnly = readMessageText(QStringLiteral("[KQ|7|AB|1|Yusuf]\nquoted only"));
    QVERIFY(quoteOnly.reply);
    QVERIFY(!quoteOnly.unreadable);
    // The older quote names nobody: the quote says Unknown.
    QCOMPARE(readMessageText(QStringLiteral("----\nold quote\n----\nthe reply")).replyName, QString());
    QCOMPARE(AirStrings::replyName(QString()), QStringLiteral("Unknown"));
    QCOMPARE(AirStrings::replyName(QStringLiteral(" Amina ")), QStringLiteral("Amina"));

    // A mention keeps its words.
    QCOMPARE(AirStrings::messageWords(QStringLiteral("[KQ|m|ABCDEF12:amina][KQ/m]Салам")),
             QStringLiteral("Салам"));

    // A file by its name; a voice note as one, not by the name of its file (0.2.60).
    // KHANDAQ (names, 30.11.2026): the name isolated in the words (NAMES.md §6.2).
    QCOMPARE(AirStrings::fileWords(QStringLiteral("plan.pdf")),
             QStringLiteral("File: ") + Names::isolate(QStringLiteral("plan.pdf")));
    QCOMPARE(AirStrings::fileWords(QStringLiteral("voice_F5CD3544.file.m4a")),
             QStringLiteral("Voice message"));
    QCOMPARE(AirStrings::fileWords(QStringLiteral("notes.m4a")),
             QStringLiteral("File: ") + Names::isolate(QStringLiteral("notes.m4a")));
    // KHANDAQ (parity 28.11.2026): a photo and a video by their kind, as the phones' lists read
    // them.
    QCOMPARE(AirStrings::fileWords(QStringLiteral("IMG_20261128_141503.jpg")),
             QStringLiteral("Photo"));
    QCOMPARE(AirStrings::fileWords(QStringLiteral("Screenshot.PNG")), QStringLiteral("Photo"));
    QCOMPARE(AirStrings::fileWords(QStringLiteral("VID_20261128.mp4")), QStringLiteral("Video"));
    QCOMPARE(AirStrings::fileWords(QStringLiteral("trip.mov")), QStringLiteral("Video"));
    QCOMPARE(AirStrings::fileWords(QStringLiteral("jpg")),
             QStringLiteral("File: ") + Names::isolate(QStringLiteral("jpg")));
}

/**
 * KHANDAQ (parity 28.11.2026): the row of a group says who wrote its last entry, before its words,
 * as the phones' lists do (Android ChatListUiHelper.air_group_preview): the name the transcript
 * shows over the entry, the fallback label for an author the group did not know yet.
 */
void TestAirModel::aGroupRowNamesWhoWroteItsLastEntry()
{
    const QString bilalKey =
        QStringLiteral("f2bba2e9da9b0a7a1c7cd418d0ea4a520f2f892147325b03538934617dba4e3a");
    QCOMPARE(AirStrings::groupRowWords(AirStrings::fileWords(QStringLiteral("IMG_0412.jpg")),
                                       QStringLiteral(" Bilal Rahman "), bilalKey),
             Names::isolate(QStringLiteral("Bilal Rahman")) + QStringLiteral(": Photo"));
    const QString mention = QStringLiteral("[KQ|m|ABCDEF12:amina][KQ/m]Салам");
    QCOMPARE(AirStrings::groupRowWords(AirStrings::messageWords(mention), QStringLiteral("Bilal"),
                                       bilalKey),
             Names::isolate(QStringLiteral("Bilal")) + QStringLiteral(": Салам"));
    // No name, or the key kept as the name: the fallback label (NAMES.md §5.2), as over the
    // entry.
    QCOMPARE(AirStrings::groupRowWords(QStringLiteral("See you at five"), QString(), bilalKey),
             Names::isolate(QStringLiteral("Member #BA4E3A")) + QStringLiteral(": See you at five"));
    QCOMPARE(AirStrings::groupRowWords(QStringLiteral("See you at five"), bilalKey.toUpper(),
                                       bilalKey),
             Names::isolate(QStringLiteral("Member #BA4E3A")) + QStringLiteral(": See you at five"));
    // Nothing to name them by: the words alone.
    QCOMPARE(AirStrings::groupRowWords(QStringLiteral("See you at five"), QString(), QString()),
             QStringLiteral("See you at five"));
}

void TestAirModel::anEntryShowsAPlainMessageAsItCame()
{
    // Plain text that merely contains [KQ stays as it is, spaces and lines included.
    for (const QString& plain :
         {QStringLiteral("[KQ is a word here]"), QStringLiteral("see [KQ|x] inside"),
          QStringLiteral("  indented\n  code"), QStringLiteral(" [KQ|x] after a space")}) {
        const MessageText text = readMessageText(plain);
        QVERIFY(!text.marked);
        QVERIFY(!text.unreadable);
        QCOMPARE(entryWords(plain), plain);
        QCOMPARE(AirStrings::messageWords(plain), plain);
    }
    // A message with markup shows its body only.
    QCOMPARE(entryWords(QStringLiteral("[KQ|1|AB|2|N]\nq\n[KQ/end]\n  ok  ")),
             QStringLiteral("ok"));
}

void TestAirModel::ownWordsBeginAfterTheQuote()
{
    // A plain message and a mention block are the author's words from the first character.
    QCOMPARE(ownWordsStart(QStringLiteral("Салам")), 0);
    QCOMPARE(ownWordsStart(QStringLiteral("[KQ|m|ABCDEF12:amina][KQ/m]@amina, салам")), 0);
    QCOMPARE(ownWordsStart(QString()), 0);

    // A reply: after the footer, or after the quote line when there is none.
    const QString reply =
        QStringLiteral("[KQ|42|ABCDEF12|1700000000000|Amina]\nquote\n[KQ/end]\nok");
    QCOMPARE(reply.mid(ownWordsStart(reply)), QStringLiteral("\nok"));
    const QString shortReply = QStringLiteral("[KQ|7|AB|1|Yusuf]\nquoted line\nmy words");
    QCOMPARE(shortReply.mid(ownWordsStart(shortReply)), QStringLiteral("my words"));
    const QString quoteOnly = QStringLiteral("[KQ|7|AB|1|Yusuf]\nquoted only");
    QCOMPARE(ownWordsStart(quoteOnly), quoteOnly.size());
    const QString legacy = QStringLiteral("----\nold quote\n----\n the reply");
    QCOMPARE(legacy.mid(ownWordsStart(legacy)), QStringLiteral("the reply"));

    // Markup this build cannot read: after it, and nothing when nothing follows.
    const QString place = QStringLiteral("[KQ|loc|55.79|49.10]\nу входа");
    QCOMPARE(place.mid(ownWordsStart(place)), QStringLiteral("\nу входа"));
    const QString poll = QStringLiteral("[KQ|poll|1|Amina?|2]");
    QCOMPARE(ownWordsStart(poll), poll.size());
}

void TestAirModel::friendReach()
{
    const qint64 now = 1000000;

    QCOMPARE(Reach::friendReach(toxConnectionUdp, 0, now, false), Reach::direct());
    QCOMPARE(Reach::friendReach(toxConnectionTcp, 0, now, false), Reach::relay());
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, false), Reach::pending());
    QCOMPARE(Reach::friendReach(toxConnectionNone, now - 90, now, false), Reach::away(90));
    // A clock that runs behind never gives a negative age.
    QCOMPARE(Reach::friendReach(toxConnectionNone, now + 30, now, false), Reach::away(0));
}

void TestAirModel::friendSeenTodayIsStillLinkingRightAfterWeComeOnline()
{
    const qint64 now = 1000000;

    QCOMPARE(Reach::friendReach(toxConnectionNone, now - 90, now, true), Reach::connecting());
    QCOMPARE(Reach::friendReach(toxConnectionNone, now - 86400, now, true), Reach::away(86400));
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, true), Reach::pending());
    QCOMPARE(Reach::friendReach(toxConnectionUdp, now - 90, now, true), Reach::direct());
}

/**
 * KHANDAQ (QA 2026-11-14, F2): toxcore has no last-online time for a contact made by accepting
 * their request until they first connect. They were online when the request came, and that time
 * stands for it: the row is not "waiting for reply", the tile is not dashed and the contact is not
 * among the requests. Our own request, unanswered, still is.
 */
void TestAirModel::aContactWhoseRequestWeAcceptedIsNotWaitingForAReply()
{
    const qint64 now = 1000000;
    const qint64 day = 86400;

    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, false, now - 30), Reach::away(30));
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, false, now - 3 * day), Reach::away(3 * day));
    // Right after our own node comes online they are linking, as anyone seen within the day.
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, true, now - 90), Reach::connecting());
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, true, now - day), Reach::away(day));
    // Once toxcore has a time of its own, that time counts.
    QCOMPARE(Reach::friendReach(toxConnectionNone, now - 60, now, false, now - 2 * 3600),
             Reach::away(60));
    QCOMPARE(Reach::friendReach(toxConnectionUdp, 0, now, false, now - 30), Reach::direct());
    QCOMPARE(Reach::friendReach(toxConnectionTcp, 0, now, false, now - 30), Reach::relay());
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, false, 0), Reach::pending());
    QCOMPARE(Reach::friendReach(toxConnectionNone, 0, now, true, 0), Reach::pending());

    const Entry accepted =
        entry("accepted", Reach::friendReach(toxConnectionNone, 0, now, false, now - 30));
    const Entry ours = entry("ours", Reach::friendReach(toxConnectionNone, 0, now, false, 0));
    QVERIFY(!matches(accepted, Filter::Requests));
    QVERIFY(matches(ours, Filter::Requests));
    QCOMPARE(buildAll({accepted, saved()}, {}, Filter::Requests).emptyState, EmptyState::NoRequests);
    QCOMPARE(ids(buildAll({accepted, ours, saved()}, {}, Filter::Requests), SectionKind::Away),
             (QStringList{"ours"}));
}

void TestAirModel::onlyAWorkingLinkCountsAsLive()
{
    QVERIFY(Reach::direct().isLive());
    QVERIFY(Reach::relay().isLive());
    QVERIFY(Reach::group(1).isLive());
    QVERIFY(!Reach::group(0).isLive());
    QVERIFY(!Reach::away(1).isLive());
    QVERIFY(!Reach::pending().isLive());
    QVERIFY(!Reach::connecting().isLive());
    QVERIFY(!Reach::local().isLive());
    QVERIFY(!Reach::awayLongAgo().isLive());
}

void TestAirModel::networkStateFromTheToxLinkAndTheDevice()
{
    QCOMPARE(networkState(toxConnectionUdp, false), NetworkState::Direct);
    QCOMPARE(networkState(toxConnectionTcp, true), NetworkState::Relay);
    QCOMPARE(networkState(toxConnectionNone, true), NetworkState::Connecting);
    QCOMPARE(networkState(toxConnectionNone, false), NetworkState::Offline);
    // KHANDAQ (28.11.2026, C5): a network that let nothing through for 3 minutes. Online, or
    // without a network, the node says so whatever the mode.
    QCOMPARE(networkState(toxConnectionNone, true, true), NetworkState::Restricted);
    QCOMPARE(networkState(toxConnectionNone, true, false), NetworkState::Connecting);
    QCOMPARE(networkState(toxConnectionNone, false, true), NetworkState::Offline);
    QCOMPARE(networkState(toxConnectionTcp, true, true), NetworkState::Relay);
    QCOMPARE(networkState(toxConnectionUdp, true, true), NetworkState::Direct);
}

void TestAirModel::ourNodeIsOnlineOnlyDirectlyOrThroughARelay()
{
    // KHANDAQ (UX-1, 02.12.2026, head-and-field, "Our own node is off or connecting"): offline,
    // connecting or on a restricted network, the header says the state of our node in place of
    // presence, in the words of the Network screen.
    QVERIFY(nodeOnline(NetworkState::Direct));
    QVERIFY(nodeOnline(NetworkState::Relay));
    QVERIFY(!nodeOnline(NetworkState::Connecting));
    QVERIFY(!nodeOnline(NetworkState::Restricted));
    QVERIFY(!nodeOnline(NetworkState::Offline));
    QCOMPARE(AirStrings::networkTitle(NetworkState::Offline), QStringLiteral("No network"));
    QCOMPARE(AirStrings::networkTitle(NetworkState::Connecting), QStringLiteral("Connecting"));
    QCOMPARE(AirStrings::networkTitle(NetworkState::Restricted),
             QStringLiteral("No connection through this internet"));
}

/**
 * KHANDAQ (UX-1, 03.12.2026, head-and-field, "Our own node is off or connecting"): toxcore counts a
 * contact and a group online for a while after the network goes. While our node is not online a
 * row says nothing of anyone's presence: no "online", no count, no link, no time away; what is not
 * delivered waits in transit. A request not answered and Saved Messages stay what they are.
 */
void TestAirModel::presenceIsUnknownWhileOurNodeIsNotOnline()
{
    const QVector<Reach> known{Reach::direct(),     Reach::relay(),    Reach::away(120),
                               Reach::awayLongAgo(), Reach::connecting(), Reach::group(6),
                               Reach::group(0)};
    for (const Reach& reach : known) {
        QCOMPARE(reach.whileOwnNode(true), reach);
        const Reach unknown = reach.whileOwnNode(false);
        QCOMPARE(unknown, Reach::unknown());
        QCOMPARE(unknown.kind, Reach::Kind::Unknown);
        QVERIFY(!unknown.isLive());
        QCOMPARE(unknown.messagesInTransit(3), 3);
        QCOMPARE(AirStrings::reachText(unknown), QString());
        QCOMPARE(AirStrings::presenceText(unknown, true, QString()), QString());
        QCOMPARE(linkState(unknown), LinkState::None);
    }
    QCOMPARE(Reach::pending().whileOwnNode(false), Reach::pending());
    QCOMPARE(Reach::local().whileOwnNode(false), Reach::local());
    // What a screen reader hears of the row: no "online" either.
    Entry row = entry(QStringLiteral("Amina"), Reach::direct().whileOwnNode(false), 5);
    row.preview = QStringLiteral("Salam");
    QVERIFY(!AirStrings::spokenRow(row).contains(AirStrings::reachText(Reach::direct())));
    QVERIFY(!AirStrings::spokenRow(row).contains(
        AirStrings::text(AirStrings::Text::PresenceRelay)));
}

/**
 * KHANDAQ (UX-1, 03.12.2026): with nobody known online or offline, the sections by presence give
 * way to one, Chats, in the usual order of the rows; the pinned rows, the requests and Saved
 * Messages stay as they are. Its title is the word the list of chats has already.
 */
void TestAirModel::theSectionsByPresenceGiveWayToChatsWhileOurNodeIsNotOnline()
{
    QVector<Entry> entries{
        pinnedBy("pinned", 0, Reach::direct(), 5),
        entry("away-old", Reach::away(7200), 10),
        entry("live-new", Reach::direct(), 300),
        entry("relay", Reach::relay(), 200),
        titled("group-live", "group-live", EntryKind::Group, Reach::group(2), 100),
        titled("group-empty", "group-empty", EntryKind::Group, Reach::group(0), 50),
        entry("linking", Reach::connecting(), 20),
        entry("pending", Reach::pending()),
        unpinnedSaved(),
    };
    const QVector<Request> requests{request("older", 1), request("newer", 2)};

    const Snapshot known = build(entries, requests, {}, Filter::All, QString(), true);
    QCOMPARE(kinds(known),
             (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Requests, SectionKind::Live,
                                   SectionKind::Away, SectionKind::Saved}));
    QCOMPARE(kinds(known), kinds(buildAll(entries, requests)));

    // As AirSource gives the rows then.
    for (Entry& row : entries) {
        row.reach = row.reach.whileOwnNode(false);
    }
    const Snapshot unknown = build(entries, requests, {}, Filter::All, QString(), false);
    QCOMPARE(kinds(unknown), (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Requests,
                                                   SectionKind::Chats, SectionKind::Saved}));
    QCOMPARE(ids(unknown, SectionKind::Pinned), (QStringList{"pinned"}));
    QCOMPARE(ids(unknown, SectionKind::Requests), (QStringList{"newer", "older"}));
    QCOMPARE(ids(unknown, SectionKind::Chats),
             (QStringList{"live-new", "relay", "group-live", "group-empty", "linking", "away-old",
                          "pending"}));
    QCOMPARE(ids(unknown, SectionKind::Saved), (QStringList{"saved"}));
    QCOMPARE(unknown.itemCount(), known.itemCount());
    // A filter and the search keep it so.
    QCOMPARE(kinds(build(entries, requests, {}, Filter::All, QStringLiteral("e"), false)),
             (QVector<SectionKind>{SectionKind::Pinned, SectionKind::Chats, SectionKind::Saved}));

    QCOMPARE(sectionOf(entry("live", Reach::direct()), false), SectionKind::Chats);
    QCOMPARE(sectionOf(entry("away", Reach::away(1)), false), SectionKind::Chats);
    QCOMPARE(sectionOf(entry("live", Reach::direct()), true), SectionKind::Live);
    QCOMPARE(sectionOf(pinnedBy("pinned", 0), false), SectionKind::Pinned);
    QCOMPARE(sectionOf(unpinnedSaved(), false), SectionKind::Saved);
    QCOMPARE(sectionName(SectionKind::Chats), QStringLiteral("chats"));
    QCOMPARE(AirStrings::sectionTitle(SectionKind::Chats),
             AirStrings::text(AirStrings::Text::ChatList));
    QCOMPARE(AirStrings::sectionTitle(SectionKind::Chats), QStringLiteral("Chats"));
}

void TestAirModel::awayWordsChangeUnitAtTheSameSecondsAsOnIos()
{
    using Unit = AwayWords::Unit;
    const QVector<QPair<qint64, QPair<Unit, qint64>>> vectors{
        {59, {Unit::JustNow, 0}},        {60, {Unit::Minutes, 1}},
        {3599, {Unit::Minutes, 59}},     {3600, {Unit::Hours, 1}},
        {86399, {Unit::Hours, 23}},      {86400, {Unit::Days, 1}},
        {86400 * 7, {Unit::LongAgo, 0}}, {std::numeric_limits<qint64>::max(), {Unit::LongAgo, 0}},
    };
    for (const auto& vector : vectors) {
        const AwayWords words = AwayWords::of(vector.first);
        QCOMPARE(words.unit, vector.second.first);
        QCOMPARE(words.amount, vector.second.second);
    }
}

void TestAirModel::toneIsTheSameOnEveryLaunchAndEveryClient()
{
    // FNV-1a over the upper-cased UTF-8 bytes, then mod 6: the "tone_index" vectors every client reads
    // (tools/appearance/theme_vectors.json, from derive.py), names whose upper case is longer among them.
    const QJsonArray cases = themeVectors().value(QStringLiteral("tone_index")).toArray();
    QVERIFY2(cases.size() >= 27, "tools/appearance/theme_vectors.json was not read: " KHANDAQ_THEME_VECTORS);
    for (const QJsonValue& value : cases) {
        const QJsonObject item = value.toObject();
        const QString key = item.value(QStringLiteral("key")).toString();
        QCOMPARE(key.toUpper(), item.value(QStringLiteral("upper")).toString());
        QCOMPARE(toneIndex(key), item.value(QStringLiteral("index")).toInt(-1));
    }
}

void TestAirModel::tonesSpreadOverAllSix()
{
    QSet<int> seen;
    for (int index = 0; index < 120; ++index) {
        seen.insert(toneIndex(QStringLiteral("key-%1").arg(index)));
    }
    QCOMPARE(seen, (QSet<int>{0, 1, 2, 3, 4, 5}));
    QCOMPARE(wrapTone(-1), 5);
    QCOMPARE(wrapTone(6), 0);
}

void TestAirModel::aTileWithoutAPhotoHasTheColoursOfTheVectors()
{
    // The "tile" vectors: the initials in their tone on sunken inside a line, yours on-ink on ink (AirTileItem).
    using AirTokens::Color;
    const QJsonArray sides = themeVectors().value(QStringLiteral("tile")).toArray();
    QCOMPARE(sides.size(), 2);
    for (const QJsonValue& value : sides) {
        const QJsonObject side = value.toObject();
        const bool dark = side.value(QStringLiteral("scheme")).toString() == QStringLiteral("dark");
        const QRgb* table = dark ? AirTokens::darkColors : AirTokens::lightColors;
        QCOMPARE(tileHex(table, Color::Sunken), side.value(QStringLiteral("ground")).toString());
        QCOMPARE(tileHex(table, Color::Line), side.value(QStringLiteral("outline")).toString());
        const QJsonArray tones = side.value(QStringLiteral("tones")).toArray();
        QCOMPARE(tones.size(), AirTokens::toneCount);
        for (int index = 0; index < AirTokens::toneCount; ++index) {
            QCOMPARE(tileHex(table, AirTokens::tones[index]),
                     tones.at(index).toObject().value(QStringLiteral("ink")).toString());
        }
        const QJsonObject own = side.value(QStringLiteral("own")).toObject();
        QCOMPARE(tileHex(table, Color::Ink), own.value(QStringLiteral("ground")).toString());
        QCOMPARE(tileHex(table, Color::OnInk), own.value(QStringLiteral("ink")).toString());
    }
}

void TestAirModel::initialsTakeTheFirstLettersOfTwoWords()
{
    QCOMPARE(initials(QStringLiteral("anna maria lopez")), QStringLiteral("A‌M"));
    QCOMPARE(initials(QStringLiteral("  Bob ")), QStringLiteral("B"));
    QCOMPARE(initials(QString{}), QString{});
    QCOMPARE(initials(QStringLiteral("علي محمد")), QStringLiteral("ع‌م"));
    // A letter with its combining mark stays one letter.
    QCOMPARE(initials(QStringLiteral("émile")), QStringLiteral("É"));
    QCOMPARE(initials(QStringLiteral("émile")), QStringLiteral("É"));
    // KHANDAQ (task 25, batch 0): the mark of a key is no word of the name, as the list shows it
    // too (between FSI and PDI), and a mark alone gives no letter.
    const QString fsi(QChar(0x2068));
    const QString pdi(QChar(0x2069));
    QCOMPARE(initials(QStringLiteral("Contact #BA4E3A")), QStringLiteral("C"));
    QCOMPARE(initials(QStringLiteral("عضو #BA4E3A")), QStringLiteral("ع"));
    QCOMPARE(initials(QStringLiteral("عضو ") + fsi + QStringLiteral("#BA4E3A") + pdi),
             QStringLiteral("ع"));
    QCOMPARE(initials(QStringLiteral("Amina Rahimi #BA4E3A")),
             QStringLiteral("A") + QChar(0x200C) + QStringLiteral("R"));
    QCOMPARE(initials(QStringLiteral("جهة اتصال #BA4E3A")),
             QStringLiteral("ج") + QChar(0x200C) + QStringLiteral("ا"));
    QCOMPARE(initials(fsi + QStringLiteral("Amina") + pdi), QStringLiteral("A"));
    QCOMPARE(initials(QStringLiteral("#BA4E3A")), QString());
    // A word that only looks like one is a word.
    QCOMPARE(initials(QStringLiteral("#Lessons")), QStringLiteral("#"));
    QCOMPARE(initials(QStringLiteral("Room #ABBA")),
             QStringLiteral("R") + QChar(0x200C) + QStringLiteral("#"));
}

void TestAirModel::everyAirStringExistsInEveryLanguageWithTheSameArguments()
{
    Q_INIT_RESOURCE(translations);
    const QVector<AirStrings::Text> texts = AirStrings::all();
    QVERIFY(texts.size() > 40);

    for (AirStrings::Text text : texts) {
        const QString english = QString::fromUtf8(AirStrings::source(text));
        QVERIFY2(!hasForbiddenGlyph(english), qPrintable(english));
    }

    for (const QString& language :
         {QStringLiteral("ru"), QStringLiteral("ar"), QStringLiteral("zh_CN")}) {
        QTranslator translator;
        QVERIFY2(translator.load(language, QStringLiteral(":translations/")), qPrintable(language));
        QCoreApplication::installTranslator(&translator);
        for (AirStrings::Text text : texts) {
            const QString english = QString::fromUtf8(AirStrings::source(text));
            // A text in plural forms says its number: %n is not an argument of its own.
            const bool numerus = AirStrings::isNumerus(text);
            const QString translated = numerus ? AirStrings::text(text, 5) : AirStrings::text(text);
            const QString where = language + QStringLiteral(": ") + english;
            QVERIFY2(!translated.trimmed().isEmpty(), qPrintable(where));
            QVERIFY2(!numerus || translated.contains(QLatin1Char('5')), qPrintable(where));
            QVERIFY2(!translated.contains(QStringLiteral("%n")), qPrintable(where));
            // Chinese writes the units of size the Latin way, as the phones do; Russian joins
            // two parts of a line with the same comma as English (KHANDAQ, 30.11.2026: what an
            // album holds and its size too; 02.12.2026, #102: the name over a member's message and
            // their role).
            const bool sameByConvention =
                (language == QStringLiteral("zh_CN")
                 && (text == AirStrings::Text::SizeKilobytes || text == AirStrings::Text::SizeMegabytes
                     || text == AirStrings::Text::SizeGigabytes))
                // KHANDAQ (task 14, docs/LARGE-FILES.md section 7): hours, then minutes, as English
                // puts them.
                || (language != QStringLiteral("ar") && text == AirStrings::Text::FileEtaHoursMinutes)
                || (language == QStringLiteral("ru")
                    && (text == AirStrings::Text::GroupMemberStatus || text == AirStrings::Text::GroupAuthorRole
                        || text == AirStrings::Text::FileNameAndSize
                        || text == AirStrings::Text::AlbumPhotosVideos
                        || text == AirStrings::Text::AlbumAndSize))
                // KHANDAQ (task 16, stage 4): the name of a typeface stays as it is, Plex in every
                // language and Naskh in Chinese, as iOS names them.
                || text == AirStrings::Text::SettingsFontPlex
                || (language == QStringLiteral("zh_CN") && text == AirStrings::Text::SettingsFontNaskh)
                // KHANDAQ (05.12.2026): Russian and Arabic join the profile's name and the words of
                // the sign-in page with the full stop of English; Chinese with its own.
                || (language != QStringLiteral("zh_CN") && text == AirStrings::Text::SignInWindowName)
                // KHANDAQ (task 16, stage 2b, part 3): a warning of Your colours is joined by the
                // colon of English in Russian and Arabic, and the two parts of a side by the comma
                // of English in Russian (design/DESIGN.md, the words of part 3).
                || (language != QStringLiteral("zh_CN") && text == AirStrings::Text::ColoursWarning)
                || (language == QStringLiteral("ru") && text == AirStrings::Text::ColoursWarningSide);
            QVERIFY2(sameByConvention || translated != english, qPrintable(where));
            QCOMPARE(formatArguments(translated), formatArguments(english));
            QVERIFY2(!hasForbiddenGlyph(translated), qPrintable(where));
        }
        QCoreApplication::removeTranslator(&translator);
    }
}

/** In the order of iOS AirRowCell: the name, the reach, the mark and words of the last message, the
 * flags, the time; what the row does not show is not said. */
void TestAirModel::aScreenReaderHearsWhatARowShows()
{
    Entry entry;
    entry.id = QStringLiteral("f:1");
    entry.title = QStringLiteral("Марьям Хасанова");
    entry.reach = Reach::direct();
    entry.preview = QStringLiteral("  Напиши,\n когда освободишься ");
    entry.previewStyle = PreviewStyle::Message;
    entry.lastDelivery = Delivery::Delivered;
    entry.timeText = QStringLiteral("12:05");
    entry.transitCount = 1;
    entry.unreadCount = 2;
    entry.mentioned = true;
    // KHANDAQ (task 19 B, 03.12.2026): the marks after the unread part, with how many of each.
    entry.mentionCount = 3;
    entry.reactionCount = 1;
    entry.reactionEmoji = QStringLiteral("❤️");
    QCOMPARE(AirStrings::spokenRow(entry),
             QStringLiteral("\u2068Марьям Хасанова\u2069, online, delivered, Напиши, когда "
                            "освободишься, 1 in transit, unread: 2, new reactions: 1, mentions of "
                            "you: 3, 12:05"));

    // A draft has no mark in front of it.
    entry.previewStyle = PreviewStyle::Draft;
    entry.transitCount = 0;
    entry.unreadCount = 0;
    entry.mentioned = false;
    entry.mentionCount = 0;
    entry.reactionCount = 0;
    entry.timeText.clear();
    QCOMPARE(AirStrings::spokenRow(entry),
             QStringLiteral("\u2068Марьям Хасанова\u2069, online, Напиши, когда освободишься"));
}

/**
 * @brief KHANDAQ (beta ideas 2026-11-20): what a row shows of a draft: its words on one line, none
 * for a field of spaces, and no more than the row can take, never half a character.
 */
void TestAirModel::aDraftShowsOnOneLine()
{
    QCOMPARE(Air::draftWords(QString()), QString());
    QCOMPARE(Air::draftWords(QStringLiteral(" \n\t \r\n ")), QString());
    QCOMPARE(Air::draftWords(QStringLiteral("  Напиши,\n когда\r\n\n освободишься ")),
             QStringLiteral("Напиши, когда освободишься"));

    const QString longDraft(Air::draftWordsLimit + 50, QLatin1Char('a'));
    QCOMPARE(Air::draftWords(longDraft), QString(Air::draftWordsLimit, QLatin1Char('a')));

    // A face beyond the plane of most characters takes two code units; it is not cut between them.
    const QString face = QString::fromUtf8("\xF0\x9F\x98\x80");
    QCOMPARE(face.size(), 2);
    const QString before(Air::draftWordsLimit - 1, QLatin1Char('a'));
    const QString shown = Air::draftWords(before + face + QStringLiteral(" and more"));
    QCOMPARE(shown, before);
    QCOMPARE(Air::draftWords(before.left(Air::draftWordsLimit - 2) + face),
             before.left(Air::draftWordsLimit - 2) + face);
}

/**
 * @brief KHANDAQ (parity 28.11.2026, Android #276): the words of a draft are read in one pass that
 * stops where the row does; they are the words the whole field simplified and cut gave before.
 */
void TestAirModel::aDraftReadsTheFieldOnlyAsFarAsTheRowGoes()
{
    // As the row took them before: all of the field simplified, then cut, never half a pair.
    const auto simplifiedAndCut = [](const QString& draft) {
        QString words = draft.simplified();
        if (words.size() > Air::draftWordsLimit) {
            int end = Air::draftWordsLimit;
            if (words.at(end - 1).isHighSurrogate()) {
                --end;
            }
            words.truncate(end);
        }
        return words;
    };
    const QString parts[] = {QStringLiteral("a"),         QStringLiteral("word"),
                             QStringLiteral(" "),         QStringLiteral("  "),
                             QStringLiteral("\t"),        QStringLiteral("\n"),
                             QStringLiteral("\r\n"),      QStringLiteral("\u00A0"),
                             QStringLiteral("\u2028"),    QStringLiteral("\u3000"),
                             QStringLiteral("слово"),     QStringLiteral("\U0001F600"),
                             QStringLiteral("\U0001F44D\U0001F3FD"), QString(QChar(0xD83D)),
                             QString(QChar(0xDE00))};
    const int count = static_cast<int>(sizeof(parts) / sizeof(parts[0]));
    quint32 seed = 2811;
    // A small generator of its own, the same on every machine.
    const auto nextPart = [&seed]() {
        seed = seed * 1103515245u + 12345u;
        return static_cast<int>((seed >> 16) % static_cast<quint32>(count));
    };
    for (int round = 0; round < 3000; ++round) {
        QString draft;
        const int length = round % 7 == 0 ? 2000 : 1 + round % 400;
        while (draft.size() < length) {
            draft += parts[nextPart()];
        }
        QCOMPARE(Air::draftWords(draft), simplifiedAndCut(draft));
    }
    // Words that end at the limit with the first half of a pair: cut before it only when more
    // follows, as before.
    const QString face = QStringLiteral("\U0001F600");
    const QString before(Air::draftWordsLimit - 1, QLatin1Char('a'));
    QCOMPARE(Air::draftWords(before + face + QStringLiteral("   ")),
             simplifiedAndCut(before + face + QStringLiteral("   ")));
    QCOMPARE(Air::draftWords(before + QChar(0xD83D) + QStringLiteral("   ")),
             before + QChar(0xD83D));
}

void TestAirModel::aScreenReaderHearsACardAMessageAndAnEntry()
{
    const QString key =
        QStringLiteral("56a1ade4b65b86bcd51cc73e2cd4e542179f47959fe3e0e21b4b0acdade51855");
    // The start of the key in one run, as iOS says it.
    QCOMPARE(AirStrings::spokenRequest(
                 Request::make(key, QStringLiteral(" Мир тебе! "), QStringLiteral("12:05"), 2000)),
             QStringLiteral(
                 "Incoming request, 12:05, Мир тебе!, key 56A1ADE4B65B. You will see the "
                 "name once you accept the request"));
    // A request without words says none.
    QCOMPARE(AirStrings::spokenRequest(Request::make(key, QString(), QStringLiteral("12:05"), 2000)),
             QStringLiteral(
                 "Incoming request, 12:05, key 56A1ADE4B65B. You will see the name once you "
                 "accept the request"));
    QCOMPARE(AirStrings::spokenRequest(Request::invitation(QStringLiteral("ab12"), key,
                                                           QStringLiteral("Книжный клуб"),
                                                           QStringLiteral("Марьям Хасанова"), true,
                                                           QStringLiteral("11:52"), 1000)),
             QStringLiteral("Group invitation, 11:52, \u2068Книжный клуб\u2069, \u2068Марьям "
                            "Хасанова\u2069 invites you."));
    // KHANDAQ (26.11.2026): a member of a group who offers to become contacts: a card of a person,
    // under their name in the group, which says the group.
    const Request offer = Request::fromMember(key, QStringLiteral(" Maryam "),
                                              QStringLiteral("Study circle"),
                                              QStringLiteral("12:06"), 3000);
    QVERIFY(offer.fromGroup());
    QVERIFY(!offer.isInvitation());
    QCOMPARE(offer.id, key.toUpper());
    QCOMPARE(offer.memberName, QStringLiteral("Maryam"));
    QVERIFY(!Request::make(key, QString(), QStringLiteral("12:05"), 2000).fromGroup());
    QVERIFY(!(offer == Request::make(key, QString(), QStringLiteral("12:06"), 3000)));
    QCOMPARE(AirStrings::spokenRequest(offer),
             QStringLiteral("Incoming request, 12:06, \u2068Maryam\u2069, From the group "
                            "\u00ab\u2068Study circle\u2069\u00bb"));

    MessageHit hit;
    hit.title = QStringLiteral("Учебный кружок");
    hit.snippet = QStringLiteral("материалы к четвергу в закрепе");
    hit.timeText = QStringLiteral("вчера");
    QCOMPARE(AirStrings::spokenMessageHit(hit),
             QStringLiteral("\u2068Учебный кружок\u2069, материалы к четвергу в закрепе, вчера"));
    QCOMPARE(AirStrings::spokenSection(SectionKind::Away, 3), QStringLiteral("Offline, 3"));

    // An entry of a transcript: who, when, the words, then what is shown beside them.
    QCOMPARE(AirStrings::spokenEntry(QStringLiteral("Ибрагим Алиев"), QStringLiteral("12:07"),
                                     QStringLiteral("@Амина, материалы в закрепе"),
                                     EntryStatus::None, true),
             QStringLiteral(
                 "\u2068Ибрагим Алиев\u2069, 12:07, @Амина, материалы в закрепе, Mentions you"));
    QCOMPARE(AirStrings::spokenEntry(QStringLiteral("You"), QStringLiteral("12:08"),
                                     QStringLiteral("Спасибо"), EntryStatus::Transit, false),
             QStringLiteral("\u2068You\u2069, 12:08, Спасибо, in transit"));
    // A note in Favorites has no author.
    QCOMPARE(AirStrings::spokenEntry(QString(), QStringLiteral("12:09"),
                                     QStringLiteral("Купить хлеб"), EntryStatus::None, false),
             QStringLiteral("12:09, Купить хлеб"));
    // A reply says what it answers before its words; its notes come after them.
    QCOMPARE(AirStrings::spokenEntry(QStringLiteral("Марьям Хасанова"), QStringLiteral("12:10"),
                                     QStringLiteral("В пятницу"), EntryStatus::None, false,
                                     AirStrings::spokenQuote(
                                         QuotedAuthor(QuotedAuthor::Kind::Header,
                                                      QStringLiteral("Ибрагим Алиев")),
                                         QStringLiteral("Когда встреча?")),
                                     AirStrings::spokenNotes(true, QStringLiteral("👍 2"))),
             QStringLiteral("\u2068Марьям Хасанова\u2069, 12:10, In reply to \u2068Ибрагим Алиев\u2069, "
                            "Когда встреча?, "
                            "В пятницу, edited, 👍 2"));
    // Of ours it says so; one that names nobody says what stands in place of the name.
    QCOMPARE(AirStrings::spokenQuote(QuotedAuthor(QuotedAuthor::Kind::Us),
                                     QStringLiteral("our quote")),
             QStringLiteral("In reply to yourself, our quote"));
    QCOMPARE(AirStrings::spokenQuote(QuotedAuthor(), QStringLiteral("old quote")),
             QStringLiteral("Reply to a message, Unknown, old quote"));
    QCOMPARE(AirStrings::spokenQuote(QuotedAuthor(QuotedAuthor::Kind::Unconfirmed),
                                     QStringLiteral("a quote")),
             QStringLiteral("Reply to a message, Author not confirmed, a quote"));
    QCOMPARE(AirStrings::spokenNotes(false, QString()), QString());
}

QTEST_GUILESS_MAIN(TestAirModel)
#include "airmodel_test.moc"
