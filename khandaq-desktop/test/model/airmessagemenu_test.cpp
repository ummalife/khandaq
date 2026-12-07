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

// KHANDAQ (wave 1, 30.11.2026): the menu of a message as Telegram's (spec-wave1 B): which actions a
// message offers and in what order, the line under them, the pinned message of a chat, a forward
// and the deletion for everyone, which goes as the phones send theirs.

#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"

#include <QJsonDocument>
#include <QJsonObject>
#include <QTranslator>
#include <QtTest/QtTest>

#include <initializer_list>
#include <memory>

using namespace Air;
using Action = MessageAction;

namespace {
// The vectors of khandaq-android-trifa MessagePacketFormatTest.java, which builds the packets
// (friend_delete_187_is_forty_bytes_for_a_text_and_forty_one_for_a_file and
// group_delete_0x42_is_sixteen_bytes_for_a_text_and_forty_five_for_a_file).
const QByteArray anchorHash =
    QByteArray::fromHex("00112233445566778899AABBCCDDEEFF0123456789ABCDEFFEDCBA9876543210");
const QByteArray wireMessageId = QByteArray::fromHex("0A0B0C0D");
constexpr quint32 stamp = 1700000000;
const QByteArray stampBytes = QByteArray::fromHex("6553F100");
const QByteArray ngcMagic = QByteArray::fromHex("667788113435");
const QByteArray kq = QByteArray("KQ\x01", 3);

const QString maryam = QStringLiteral("11111111111111111111111111111111111111111111111111111111111111AA");
const QString bilal = QStringLiteral("22222222222222222222222222222222222222222222222222222222222222BB");

QByteArray bytes(std::initializer_list<int> values)
{
    QByteArray out;
    for (const int value : values) {
        out.append(static_cast<char>(value));
    }
    return out;
}

MessageFacts ownText()
{
    MessageFacts facts;
    facts.ours = true;
    facts.kind = MessageKind::Text;
    facts.hasWords = true;
    facts.editable = true;
    facts.canReply = true;
    return facts;
}

MessageFacts theirText()
{
    MessageFacts facts = ownText();
    facts.ours = false;
    facts.editable = false;
    return facts;
}

FooterFacts ownSentAt(qint64 timeMs)
{
    FooterFacts facts;
    facts.ours = true;
    facts.personal = true;
    facts.timeMs = timeMs;
    return facts;
}

Entry entryOf(const QString& id, EntryKind kind, const QString& title, qint64 activity)
{
    Entry entry;
    entry.id = id;
    entry.kind = kind;
    entry.title = title;
    entry.activity = activity;
    return entry;
}

QStringList idsOf(const QVector<ForwardChat>& chats)
{
    QStringList ids;
    for (const ForwardChat& chat : chats) {
        ids.append(chat.entry.id);
    }
    return ids;
}

/** A message forwarded: its row, and its file on this device (empty for a text). */
ForwardItem itemOf(const ForwardRow& row, const QString& filePath = QString())
{
    ForwardItem item;
    item.row = row;
    item.filePath = filePath;
    return item;
}

/** KHANDAQ (inbox #122): what one chat chosen takes of items (forwardPlan, forwardPieces). */
QVector<ForwardPiece> piecesFor(const QString& id, const QVector<ForwardItem>& items,
                                const ForwardWords& words)
{
    const ForwardPlan plan = forwardPlan({id}, forwardFactsOf(items, nullptr), QString());
    return plan.chats.isEmpty() ? QVector<ForwardPiece>()
                                : forwardPieces(plan.chats.first(), items, words);
}

QStringList textsOf(const QVector<ForwardPiece>& pieces)
{
    QStringList texts;
    for (const ForwardPiece& piece : pieces) {
        if (piece.kind == ForwardPiece::Kind::Text) {
            texts.append(piece.text);
        }
    }
    return texts;
}

QStringList filesOf(const QVector<ForwardPiece>& pieces)
{
    QStringList files;
    for (const ForwardPiece& piece : pieces) {
        if (piece.kind == ForwardPiece::Kind::File) {
            files += piece.paths;
        }
    }
    return files;
}
} // namespace

class TestAirMessageMenu : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void init();
    void cleanup();

    void ourTextOffersTheActionsOfTelegramInTheirOrder();
    void someoneElsesTextHasNoEdit();
    void aPictureOfOursEditsItsCaption();
    void translateIsOfferedOnlyWhereTheDeviceTranslates();
    void aGroupReportsSomeoneElsesMessageBeforeSelect();
    void aPinnedMessageOffersUnpin();
    void wordsWithALinkOfferCopyLinkUnderCopyText();
    void aPhotoWithoutWordsIsCopiedAsAPhoto();
    void aFileOnItsWayIsNeitherForwardedNorDeleted();
    void onlyOursWithTheirIdsGoForEveryone();

    void theFooterSaysReadThenDeliveredThenSending();
    void theFooterIsOnlyOnOursBetweenTwoPeople();
    void theFooterSaysTheDayAndTheTime();
    void theFooterSpeaksRussian();

    void theTimeOfReadingIsTheFirstReceiptThatCoversTheMessage();
    void messagesReadBeforeThisVersionAreReadWithoutATime();
    void theOldestReceiptsGoPastTheirLimit();
    void theTimeOfDeliveryIsKeptForEachMessage();
    void severalMessagesArePinnedInAChatAndTheLatestStaysWhereItWas();

    void aDeletionForEveryoneGoesAsThePhonesSendIt();
    void aDeletionWaitsAsAnEditDoesAndTakesItsPlace();

    void aForwardGoesToTheChosenChatWithItsHeader();
    void aForwardToSavedMessagesKeepsWhoseWordsTheyAre();
    void aForwardIsReadFromTheHeaderOfItsText();
    void theLineOfAForwardSaysItsNameInOurLanguage();
    void theNameOnTheLineOfAForwardIsPlainText();
    void anIdThatNamesNoChatTakesNoForward();
    void theChatsOfAForwardStartWithSavedMessages();

private:
    void use(const QString& language);
    std::unique_ptr<QTranslator> translator;
};

void TestAirMessageMenu::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirMessageMenu::init()
{
    use(QStringLiteral("en"));
}

void TestAirMessageMenu::cleanup()
{
    if (translator) {
        QCoreApplication::removeTranslator(translator.get());
        translator.reset();
    }
}

void TestAirMessageMenu::use(const QString& language)
{
    cleanup();
    translator.reset(new QTranslator);
    QVERIFY2(translator->load(language, QStringLiteral(":translations/")), qPrintable(language));
    QCoreApplication::installTranslator(translator.get());
}

void TestAirMessageMenu::ourTextOffersTheActionsOfTelegramInTheirOrder()
{
    const QVector<Action> expected{Action::Reply,   Action::Edit,   Action::Pin, Action::CopyText,
                                   Action::Forward, Action::Delete, Action::Select};
    QCOMPARE(messageActions(ownText()), expected);
}

void TestAirMessageMenu::someoneElsesTextHasNoEdit()
{
    const QVector<Action> expected{Action::Reply,   Action::Pin,    Action::CopyText,
                                   Action::Forward, Action::Delete, Action::Select};
    QCOMPARE(messageActions(theirText()), expected);
    // Even one that says it may change: only our own words change.
    MessageFacts editable = theirText();
    editable.editable = true;
    QCOMPARE(messageActions(editable), expected);
    // A text of ours past its time (48 hours) or without its id is not edited either.
    MessageFacts old = ownText();
    old.editable = false;
    QVERIFY(!messageActions(old).contains(Action::Edit));
    // Nor is a file of ours.
    MessageFacts file = ownText();
    file.kind = MessageKind::File;
    QVERIFY(!messageActions(file).contains(Action::Edit));
    // A message nobody can reply to here offers no Reply.
    MessageFacts noReply = theirText();
    noReply.canReply = false;
    QCOMPARE(messageActions(noReply).first(), Action::Pin);
}

/**
 * KHANDAQ (task 24): the menu of a photo, a video, a file or an album of ours whose caption of ours
 * may still change offers Edit, in the place of a text's, and it changes the caption; one whose
 * caption may not, or that has none, offers none.
 */
void TestAirMessageMenu::aPictureOfOursEditsItsCaption()
{
    MessageFacts photo = ownText();
    photo.kind = MessageKind::Photo;
    photo.editable = false;
    QVERIFY(!messageActions(photo).contains(Action::Edit));
    photo.editsCaption = true;
    const QVector<Action> actions = messageActions(photo);
    QVERIFY(actions.contains(Action::Edit));
    QCOMPARE(actions.indexOf(Action::Edit), actions.indexOf(Action::Reply) + 1);
    MessageFacts file = photo;
    file.kind = MessageKind::File;
    QVERIFY(messageActions(file).contains(Action::Edit));
}

void TestAirMessageMenu::translateIsOfferedOnlyWhereTheDeviceTranslates()
{
    MessageFacts facts = theirText();
    QVERIFY(!messageActions(facts).contains(Action::Translate));
    facts.canTranslate = true;
    const QVector<Action> phone{Action::Reply,   Action::Pin,    Action::CopyText, Action::Translate,
                                Action::Forward, Action::Delete, Action::Select};
    QCOMPARE(messageActions(facts), phone);
    // Only words are translated.
    facts.kind = MessageKind::Photo;
    facts.hasWords = false;
    QVERIFY(!messageActions(facts).contains(Action::Translate));
}

void TestAirMessageMenu::aGroupReportsSomeoneElsesMessageBeforeSelect()
{
    MessageFacts theirs = theirText();
    theirs.inGroup = true;
    theirs.canReport = true;
    const QVector<Action> expected{Action::Reply,  Action::Pin,    Action::CopyText, Action::Forward,
                                   Action::Delete, Action::Report, Action::Select};
    QCOMPARE(messageActions(theirs), expected);
    // Not between two people, and never on our own.
    theirs.inGroup = false;
    QVERIFY(!messageActions(theirs).contains(Action::Report));
    MessageFacts ours = ownText();
    ours.inGroup = true;
    ours.canReport = true;
    QVERIFY(!messageActions(ours).contains(Action::Report));
    // Nor where Report has nobody to tell.
    MessageFacts quiet = theirText();
    quiet.inGroup = true;
    QVERIFY(!messageActions(quiet).contains(Action::Report));
}

void TestAirMessageMenu::aPinnedMessageOffersUnpin()
{
    MessageFacts facts = ownText();
    facts.pinned = true;
    const QVector<Action> actions = messageActions(facts);
    QVERIFY(actions.contains(Action::Unpin));
    QVERIFY(!actions.contains(Action::Pin));
    QCOMPARE(actions.indexOf(Action::Unpin), 2);
}

/** KHANDAQ (parity MSG-06): as iOS testWordsWithALinkHaveCopyLinkUnderCopyText. */
void TestAirMessageMenu::wordsWithALinkOfferCopyLinkUnderCopyText()
{
    MessageFacts facts = ownText();
    facts.canTranslate = true;
    facts.link = QStringLiteral("https://t.me/+2Mq8Om-abc");
    const QVector<Action> expected{Action::Reply,    Action::Edit,    Action::Pin,
                                   Action::CopyText, Action::CopyLink, Action::Translate,
                                   Action::Forward,  Action::Delete,  Action::Select};
    QCOMPARE(messageActions(facts), expected);
    QVERIFY(!messageActions(ownText()).contains(Action::CopyLink));
    // A photo has no words to take one from.
    facts.kind = MessageKind::Photo;
    facts.hasWords = false;
    QVERIFY(!messageActions(facts).contains(Action::CopyLink));
}

void TestAirMessageMenu::aPhotoWithoutWordsIsCopiedAsAPhoto()
{
    MessageFacts photo = theirText();
    photo.kind = MessageKind::Photo;
    photo.hasWords = false;
    const QVector<Action> expected{Action::Reply,   Action::Pin,    Action::CopyPhoto,
                                   Action::Forward, Action::Delete, Action::Select};
    QCOMPARE(messageActions(photo), expected);
    // With words under it, the words are copied.
    photo.hasWords = true;
    QVERIFY(messageActions(photo).contains(Action::CopyText));
    QVERIFY(!messageActions(photo).contains(Action::CopyPhoto));
    // Another file has nothing to copy.
    MessageFacts file = theirText();
    file.kind = MessageKind::File;
    file.hasWords = false;
    QVERIFY(!messageActions(file).contains(Action::CopyText));
    QVERIFY(!messageActions(file).contains(Action::CopyPhoto));
    QVERIFY(messageActions(file).contains(Action::Forward));
}

void TestAirMessageMenu::aFileOnItsWayIsNeitherForwardedNorDeleted()
{
    MessageFacts file = ownText();
    file.kind = MessageKind::Photo;
    file.hasWords = false;
    file.ready = false;
    const QVector<Action> expected{Action::Reply, Action::Pin, Action::Select};
    QCOMPARE(messageActions(file), expected);
    // A text of ours that has not gone yet is forwarded, not deleted: it would go still.
    MessageFacts waiting = ownText();
    waiting.ready = false;
    QVERIFY(messageActions(waiting).contains(Action::Forward));
    QVERIFY(!messageActions(waiting).contains(Action::Delete));
}

void TestAirMessageMenu::onlyOursWithTheirIdsGoForEveryone()
{
    const DeleteFacts ours{true, true};
    const DeleteFacts theirs{false, true};
    const DeleteFacts unanchored{true, false};
    QCOMPARE(deleteReach({ours}), DeleteReach::ForEveryone);
    QCOMPARE(deleteReach({ours, ours}), DeleteReach::ForEveryone);
    QCOMPARE(deleteReach({ours, theirs}), DeleteReach::ForMe);
    QCOMPARE(deleteReach({theirs}), DeleteReach::ForMe);
    QCOMPARE(deleteReach({ours, unanchored}), DeleteReach::ForMe);
    QCOMPARE(deleteReach({}), DeleteReach::ForMe);
}

void TestAirMessageMenu::theFooterSaysReadThenDeliveredThenSending()
{
    FooterFacts facts = ownSentAt(1000);
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Sending, -1}));

    facts.delivered = true;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Delivered, -1}));
    facts.deliveredAtMs = 1500;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Delivered, 1500}));

    // Read up to an earlier message: still delivered.
    facts.seenUpTo = 999;
    facts.readAtMs = 4000;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Delivered, 1500}));
    // Read up to it: read, at the time the receipt came.
    facts.seenUpTo = 1000;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Read, 4000}));
    // Read before this version: read, without a time.
    facts.readAtMs = -1;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Read, -1}));
    // A receipt says it was read even when its delivery was not seen here.
    facts.delivered = false;
    QCOMPARE(messageFooter(facts).state, FooterState::Read);
}

void TestAirMessageMenu::theFooterIsOnlyOnOursBetweenTwoPeople()
{
    FooterFacts facts = ownSentAt(1000);
    facts.delivered = true;
    facts.seenUpTo = 2000;
    QCOMPARE(messageFooter(facts).state, FooterState::Read);
    FooterFacts theirs = facts;
    theirs.ours = false;
    QCOMPARE(messageFooter(theirs).state, FooterState::None);
    FooterFacts group = facts;
    group.personal = false;
    QCOMPARE(messageFooter(group).state, FooterState::None);
    FooterFacts failed = facts;
    failed.failed = true;
    QCOMPARE(messageFooter(failed).state, FooterState::None);
}

void TestAirMessageMenu::theFooterSaysTheDayAndTheTime()
{
    const QDateTime now(QDate(2026, 11, 30), QTime(18, 0));
    const QLocale english(QStringLiteral("en_US"));
    const QString hours = QStringLiteral("HH:mm");
    const auto at = [](int year, int month, int day, int hour, int minute) {
        return QDateTime(QDate(year, month, day), QTime(hour, minute)).toMSecsSinceEpoch();
    };
    const auto footer = [&](FooterState state, qint64 atMs) {
        return AirStrings::messageFooterText(MessageFooter{state, atMs}, now, english, hours);
    };
    QCOMPARE(footer(FooterState::Read, at(2026, 11, 30, 15, 32)), QStringLiteral("today at 15:32"));
    QCOMPARE(footer(FooterState::Read, at(2026, 11, 29, 9, 5)), QStringLiteral("yesterday at 09:05"));
    QCOMPARE(footer(FooterState::Read, at(2026, 11, 12, 15, 32)), QStringLiteral("Nov 12 at 15:32"));
    QCOMPARE(footer(FooterState::Read, at(2025, 3, 2, 8, 0)), QStringLiteral("Mar 2, 2025 at 08:00"));
    QCOMPARE(footer(FooterState::Read, -1), QStringLiteral("read"));
    QCOMPARE(footer(FooterState::Delivered, at(2026, 11, 30, 15, 31)),
             QStringLiteral("delivered at 15:31"));
    QCOMPARE(footer(FooterState::Delivered, at(2026, 11, 29, 23, 59)),
             QStringLiteral("delivered yesterday at 23:59"));
    QCOMPARE(footer(FooterState::Delivered, -1), QStringLiteral("delivered"));
    QCOMPARE(footer(FooterState::Sending, -1), QStringLiteral("sending"));
    QCOMPARE(footer(FooterState::None, -1), QString());
    // Two ticks for read, one for delivered, the clock while it goes.
    QCOMPARE(AirStrings::messageFooterIcon(FooterState::Read), QStringLiteral("check-double"));
    QCOMPARE(AirStrings::messageFooterIcon(FooterState::Delivered), QStringLiteral("check"));
    QCOMPARE(AirStrings::messageFooterIcon(FooterState::Sending), QStringLiteral("clock"));
}

void TestAirMessageMenu::theFooterSpeaksRussian()
{
    use(QStringLiteral("ru"));
    const QDateTime now(QDate(2026, 11, 30), QTime(18, 0));
    const QLocale russian(QStringLiteral("ru"));
    const QString hours = QStringLiteral("HH:mm");
    const auto at = [](int month, int day, int hour, int minute) {
        return QDateTime(QDate(2026, month, day), QTime(hour, minute)).toMSecsSinceEpoch();
    };
    const auto footer = [&](FooterState state, qint64 atMs) {
        return AirStrings::messageFooterText(MessageFooter{state, atMs}, now, russian, hours);
    };
    QCOMPARE(footer(FooterState::Read, at(11, 30, 15, 32)), QStringLiteral("сегодня в 15:32"));
    QCOMPARE(footer(FooterState::Read, at(11, 29, 15, 32)), QStringLiteral("вчера в 15:32"));
    QCOMPARE(footer(FooterState::Read, at(11, 12, 15, 32)), QStringLiteral("12 нояб. в 15:32"));
    QCOMPARE(footer(FooterState::Read, -1), QStringLiteral("прочитано"));
    QCOMPARE(footer(FooterState::Delivered, at(11, 30, 15, 32)), QStringLiteral("доставлено в 15:32"));
    QCOMPARE(footer(FooterState::Delivered, at(11, 12, 15, 32)),
             QStringLiteral("доставлено 12 нояб. в 15:32"));
    QCOMPARE(footer(FooterState::Sending, -1), QStringLiteral("отправляется"));
}

void TestAirMessageMenu::theTimeOfReadingIsTheFirstReceiptThatCoversTheMessage()
{
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    QCOMPARE(store.readAt(maryam, 500), -1LL);
    QVERIFY(store.raiseSeenUpTo(maryam, 1000, 5000));
    QVERIFY(store.raiseSeenUpTo(maryam, 3000, 9000));
    // Never back, and no receipt for what was read already.
    QVERIFY(!store.raiseSeenUpTo(maryam, 2000, 9500));
    QCOMPARE(store.readAt(maryam, 500), 5000LL);
    QCOMPARE(store.readAt(maryam, 1000), 5000LL);
    QCOMPARE(store.readAt(maryam, 1001), 9000LL);
    QCOMPARE(store.readAt(maryam, 3000), 9000LL);
    QCOMPARE(store.readAt(maryam, 3001), -1LL);
    QCOMPARE(store.readAt(bilal, 500), -1LL);

    // After a restart too.
    LocalStore again;
    again.load(store.save(), QDateTime::currentDateTime());
    QCOMPARE(again.seenUpTo(maryam), 3000LL);
    QCOMPARE(again.readAt(maryam, 500), 5000LL);
    QCOMPARE(again.readAt(maryam, 2000), 9000LL);
}

void TestAirMessageMenu::messagesReadBeforeThisVersionAreReadWithoutATime()
{
    // A store of the version before: seenUpTo alone, as raiseSeenUpTo kept it without a time.
    LocalStore before;
    before.load(QByteArray(), QDateTime::currentDateTime());
    QVERIFY(before.raiseSeenUpTo(maryam, 1000));
    QJsonObject root = QJsonDocument::fromJson(before.save()).object();
    QJsonObject contacts = root.value(QStringLiteral("contacts")).toObject();
    QCOMPARE(contacts.size(), 1);
    QJsonObject fields = contacts.begin().value().toObject();
    fields.remove(QStringLiteral("seenSteps"));
    fields.remove(QStringLiteral("seenFloor"));
    contacts.insert(contacts.begin().key(), fields);
    root.insert(QStringLiteral("contacts"), contacts);

    LocalStore store;
    store.load(QJsonDocument(root).toJson(), QDateTime::currentDateTime());
    QCOMPARE(store.seenUpTo(maryam), 1000LL);
    QVERIFY(store.raiseSeenUpTo(maryam, 2000, 7000));
    QCOMPARE(store.readAt(maryam, 900), -1LL);
    QCOMPARE(store.readAt(maryam, 1000), -1LL);
    QCOMPARE(store.readAt(maryam, 1500), 7000LL);
    // Its line says read, without a time.
    FooterFacts facts = ownSentAt(900);
    facts.seenUpTo = store.seenUpTo(maryam);
    facts.readAtMs = store.readAt(maryam, 900);
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Read, -1}));
}

void TestAirMessageMenu::theOldestReceiptsGoPastTheirLimit()
{
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    const int receipts = LocalStore::seenStepLimit + 6;
    for (int i = 1; i <= receipts; ++i) {
        QVERIFY(store.raiseSeenUpTo(maryam, i * 100, 100000 + i));
    }
    // The six oldest went: what they covered is read without a time.
    QCOMPARE(store.readAt(maryam, 100), -1LL);
    QCOMPARE(store.readAt(maryam, 600), -1LL);
    QCOMPARE(store.readAt(maryam, 601), 100007LL);
    QCOMPARE(store.readAt(maryam, receipts * 100), static_cast<qint64>(100000 + receipts));
}

void TestAirMessageMenu::theTimeOfDeliveryIsKeptForEachMessage()
{
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    QCOMPARE(store.deliveredAt(maryam, 1000), -1LL);
    QVERIFY(store.noteDelivered(maryam, 1000, 4000));
    QVERIFY(store.noteDelivered(maryam, 2000, 4500));
    // The first delivery stays.
    QVERIFY(!store.noteDelivered(maryam, 1000, 8000));
    QCOMPARE(store.deliveredAt(maryam, 1000), 4000LL);
    QCOMPARE(store.deliveredAt(maryam, 2000), 4500LL);
    QCOMPARE(store.deliveredAt(maryam, 1500), -1LL);
    QCOMPARE(store.deliveredAt(bilal, 1000), -1LL);
    LocalStore again;
    again.load(store.save(), QDateTime::currentDateTime());
    QCOMPARE(again.deliveredAt(maryam, 2000), 4500LL);
    // Past the limit the oldest message goes.
    for (int i = 0; i < LocalStore::deliveredLimit; ++i) {
        again.noteDelivered(maryam, 10000 + i, 20000 + i);
    }
    QCOMPARE(again.deliveredAt(maryam, 1000), -1LL);
    QCOMPARE(again.deliveredAt(maryam, 10000), 20000LL);
    // A contact forgotten takes them along.
    QVERIFY(again.forget(maryam));
    QCOMPARE(again.deliveredAt(maryam, 10000), -1LL);
}

/**
 * KHANDAQ (inbox #110, 04.12.2026): a second pin joins the first instead of taking its place, and
 * the latest stays where an earlier version reads the one pin of a chat (test/model/
 * airchatpins_test.cpp has the cases of the plate and of the store).
 */
void TestAirMessageMenu::severalMessagesArePinnedInAChatAndTheLatestStaysWhereItWas()
{
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    const QString chat = QStringLiteral("f:") + maryam;
    const QString group = QStringLiteral("c:ABCDEF");
    QVERIFY(!store.pinnedMessage(chat).isPinned());
    QVERIFY(store.pinMessage(chat, PinnedMessage{1000, maryam}));
    QVERIFY(!store.pinMessage(chat, PinnedMessage{1000, maryam}));
    QVERIFY(store.pinMessage(chat, PinnedMessage{2000, bilal}));
    // The first is pinned still: pinning it again changes nothing.
    QVERIFY(!store.pinMessage(chat, PinnedMessage{1000, maryam}));
    QCOMPARE(store.pinnedMessage(chat), (PinnedMessage{2000, bilal}));
    QVERIFY(store.pinMessage(group, PinnedMessage{3000, maryam}));
    QCOMPARE(store.pinnedMessage(chat), (PinnedMessage{2000, bilal}));

    LocalStore again;
    again.load(store.save(), QDateTime::currentDateTime());
    QCOMPARE(again.pinnedMessage(chat), (PinnedMessage{2000, bilal}));
    QCOMPARE(again.pinnedMessage(group), (PinnedMessage{3000, maryam}));
    QVERIFY(!again.pinMessage(chat, PinnedMessage{1000, maryam.toLower()}));
    QVERIFY(!again.pinMessage(chat, PinnedMessage{2000, bilal}));
    // No time names no message.
    QVERIFY(!again.pinMessage(chat, PinnedMessage{}));
}

void TestAirMessageMenu::aDeletionForEveryoneGoesAsThePhonesSendIt()
{
    using Anchor = MessageEffect::Anchor;
    // HelperMessageDelete.buildFriendDeletePacket and buildFriendDeleteFilePacket.
    QCOMPARE(friendDeletePacket(Anchor::Text, anchorHash, stamp),
             bytes({187}) + kq + anchorHash + stampBytes);
    QCOMPARE(friendDeletePacket(Anchor::File, anchorHash, stamp),
             bytes({187}) + kq + bytes({2}) + anchorHash + stampBytes);
    QVERIFY(friendDeletePacket(Anchor::Text, anchorHash.mid(1), stamp).isEmpty());
    QVERIFY(friendDeletePacket(Anchor::File, anchorHash + bytes({0}), stamp).isEmpty());
    // HelperMessageDelete.buildGroupDeletePacket and buildGroupDeleteFilePacket.
    QCOMPARE(groupDeletePacket(Anchor::Text, wireMessageId, stamp),
             ngcMagic + bytes({1, 0x42}) + wireMessageId + stampBytes);
    QCOMPARE(groupDeletePacket(Anchor::File, anchorHash, stamp),
             ngcMagic + bytes({1, 0x42, 2}) + anchorHash + stampBytes);
    QVERIFY(groupDeletePacket(Anchor::Text, anchorHash, stamp).isEmpty());
    QVERIFY(groupDeletePacket(Anchor::File, wireMessageId, stamp).isEmpty());
    // A text still on its way has no id: nothing names it.
    QVERIFY(groupDeletePacket(Anchor::Text, QByteArray(4, '\0'), stamp).isEmpty());

    // And every client reads them back as the deletion of that message.
    MessageEffect effect;
    QVERIFY(readFriendPacket(friendDeletePacket(Anchor::File, anchorHash, stamp), &effect));
    QCOMPARE(effect.kind, MessageEffect::Kind::Delete);
    QCOMPARE(effect.anchor, Anchor::File);
    QCOMPARE(effect.anchorId, anchorHash);
    QCOMPARE(effect.time, stamp);
    QVERIFY(readGroupPacket(groupDeletePacket(Anchor::Text, wireMessageId, stamp), &effect));
    QCOMPARE(effect.kind, MessageEffect::Kind::Delete);
    QCOMPARE(effect.anchor, Anchor::Text);
    QCOMPARE(effect.anchorId, wireMessageId);
}

void TestAirMessageMenu::aDeletionWaitsAsAnEditDoesAndTakesItsPlace()
{
    using Anchor = MessageEffect::Anchor;
    LocalStore store;
    store.load(QByteArray(), QDateTime::currentDateTime());
    const QByteArray edit = friendEditPacket(anchorHash, stamp, QStringLiteral("Changed"));
    const QByteArray deletion = friendDeletePacket(Anchor::Text, anchorHash, stamp + 1);
    QVERIFY(store.keepPendingEdit(maryam, edit));
    QVERIFY(store.keepPendingEdit(maryam, deletion));
    QCOMPARE(store.pendingEdits(maryam).size(), 1);
    QCOMPARE(store.pendingEdits(maryam).first().packet, deletion);
    QCOMPARE(store.pendingEdits(maryam).first().wireId, anchorHash);
    LocalStore again;
    again.load(store.save(), QDateTime::currentDateTime());
    QCOMPARE(again.pendingEdits(maryam).size(), 1);
    QCOMPARE(again.pendingEdits(maryam).first().packet, deletion);

    const QString groupKey = QStringLiteral("ABCDEF");
    const QByteArray groupDeletion = groupDeletePacket(Anchor::File, anchorHash, stamp);
    QVERIFY(store.keepPendingGroupEdit(groupKey, groupDeletion));
    QCOMPARE(store.pendingGroupEdits(groupKey).first().wireId, anchorHash);
    // A reaction still does not wait there.
    QVERIFY(!store.keepPendingEdit(maryam, friendReactionPacket(Anchor::Text, anchorHash, stamp,
                                                                QStringLiteral("👍"), true)));
}

void TestAirMessageMenu::aForwardGoesToTheChosenChatWithItsHeader()
{
    const QString mark = QString(QChar(0x21AA)) + QLatin1Char(' ');
    // KHANDAQ (02.12.2026, inbox #113): a message Bilal forwarded, and a file of ours.
    ForwardRow bilals;
    bilals.ownName = QStringLiteral("Bilal");
    bilals.authorLabel = Names::fallbackLabel(bilal, Names::Role::Contact);
    bilals.text = mark + QStringLiteral("Forwarded from Maryam\nSee you at five");
    ForwardRow ours;
    ours.ours = true;
    ours.ownName = QStringLiteral("Yusuf");
    const QVector<ForwardItem> items{itemOf(bilals), itemOf(ours, QStringLiteral("/tmp/plan.pdf"))};
    QVector<ForwardPiece> pieces =
        piecesFor(QStringLiteral("f:") + maryam, items, englishForwardWords());
    QCOMPARE(pieces.size(), 2);
    // One header, of whom the message came from: the one of an earlier forward goes.
    const QString fromBilal =
        QStringLiteral("Forwarded from ") + Names::isolate(QStringLiteral("Bilal"));
    QCOMPARE(textsOf(pieces), QStringList{mark + fromBilal + QStringLiteral("\nSee you at five")});
    // KHANDAQ (inbox #122): in the order of the log, each a message of its own.
    QCOMPARE(pieces.first().kind, ForwardPiece::Kind::Text);
    QCOMPARE(filesOf(pieces), QStringList{QStringLiteral("/tmp/plan.pdf")});

    pieces = piecesFor(QStringLiteral("c:ABCDEF"), items, englishForwardWords());
    QCOMPARE(textsOf(pieces), QStringList{mark + fromBilal + QStringLiteral("\nSee you at five")});
    QCOMPARE(filesOf(pieces), QStringList{QStringLiteral("/tmp/plan.pdf")});

    // In the words of this desktop, which every client reads.
    use(QStringLiteral("ru"));
    ForwardWords russian;
    russian.from = AirStrings::text(AirStrings::Text::ForwardedFrom);
    russian.nobody = AirStrings::text(AirStrings::Text::ForwardedNobody);
    QCOMPARE(readableForwardWords(russian, QStringLiteral("ru")).from, russian.from);
    pieces = piecesFor(QStringLiteral("f:") + maryam, items,
                       readableForwardWords(russian, QStringLiteral("ru")));
    QCOMPARE(textsOf(pieces).first(), mark + QStringLiteral("Переслано от ")
                                          + Names::isolate(QStringLiteral("Bilal"))
                                          + QStringLiteral("\nSee you at five"));
}

/**
 * KHANDAQ (02.12.2026, inbox #113): Saved Messages keep text: ours as the words alone, and a
 * message of somebody else under their name, with the group of a member's, so that it stands as
 * theirs there.
 */
void TestAirMessageMenu::aForwardToSavedMessagesKeepsWhoseWordsTheyAre()
{
    ForwardRow ours;
    ours.ours = true;
    ours.ownName = QStringLiteral("Yusuf");
    ours.text = QStringLiteral("See you at five");
    ForwardRow bilals;
    bilals.from = ForwardWhere::Group;
    bilals.ownName = QStringLiteral("Bilal");
    bilals.groupTitle = QStringLiteral("Family");
    bilals.text = QStringLiteral("Bring the tent");
    const QVector<ForwardItem> items{itemOf(ours), itemOf(bilals),
                                     itemOf(bilals, QStringLiteral("/tmp/plan.pdf"))};
    const QVector<ForwardPiece> pieces =
        piecesFor(QStringLiteral("saved"), items, englishForwardWords());
    QCOMPARE(textsOf(pieces), (QStringList{QStringLiteral("See you at five"),
                                           forwardMark() + QStringLiteral("Forwarded from ")
                                               + Names::isolate(QStringLiteral("Bilal")) + forwardDot()
                                               + Names::isolate(QStringLiteral("Family"))
                                               + QStringLiteral("\nBring the tent")}));
    // KHANDAQ (inbox #122): the file is handed on as to any chat; the notes of this computer,
    // which keep text, refuse it there (NotesForm::forwardRefusal).
    QCOMPARE(filesOf(pieces), QStringList{QStringLiteral("/tmp/plan.pdf")});
}

/** KHANDAQ (01.12.2026, #102): what a transcript shows on a line of its own over the words. */
void TestAirMessageMenu::aForwardIsReadFromTheHeaderOfItsText()
{
    const QString mark = forwardMark();
    const QString words = QStringLiteral("See you at five\nBring the tent");
    const QString text = mark + QStringLiteral("Forwarded from Amina\n") + words;
    const ForwardHeaders forward = forwardHeaders(text);
    QCOMPARE(forward.said.size(), 1);
    QCOMPARE(forward.said.first().name, QStringLiteral("Amina"));
    QCOMPARE(text.mid(forward.bodyStart), words);

    // KHANDAQ (02.12.2026, inbox #113): the outer header says whose it is; blanks around one count
    // not.
    const QString twice = QStringLiteral("  ") + mark + QStringLiteral(" Forwarded from Bilal \n")
                          + text;
    QCOMPARE(forwardHeaders(twice).said.size(), 2);
    QCOMPARE(forwardHeaders(twice).said.first().name, QStringLiteral("Bilal"));
    QCOMPARE(twice.mid(forwardHeaders(twice).bodyStart), words);

    // Words without a header, one further down, one without a word under it, and the arrow alone.
    const QStringList none = {words,
                              words + QLatin1Char('\n') + text,
                              mark + QStringLiteral("Forwarded from Amina"),
                              mark + QStringLiteral("Forwarded from Amina\n \n"),
                              QString(),
                              QString(QChar(0x21AA)) + QStringLiteral("\nSee you at five")};
    for (const QString& plain : none) {
        QCOMPARE(forwardHeaders(plain).bodyStart, 0);
        QVERIFY2(forwardHeaders(plain).said.isEmpty(), qPrintable(plain));
    }
}

void TestAirMessageMenu::theLineOfAForwardSaysItsNameInOurLanguage()
{
    const QString amina = Names::isolate(QStringLiteral("Amina"));
    const QString english = QStringLiteral("Forwarded from ") + amina;
    // As the clients write it: in English, Russian, Arabic (the desktop and iOS) and Chinese (iOS
    // without a space), and the name alone (Android).
    const QString russian = QStringLiteral("Переслано от ");
    const QStringList sources = {
        QStringLiteral("Forwarded from Amina"),
        russian + QStringLiteral("Amina"),
        QStringLiteral("أُعيد "
                       "توجيهها من Amina"),
        QStringLiteral("معاد "
                       "توجيهها من Amina"),
        QStringLiteral("转发自 Amina"),
        QStringLiteral("转发自Amina"),
        QStringLiteral("Amina"),
    };
    // KHANDAQ (02.12.2026, inbox #113): the line says whom the header names (Air::showForward).
    const auto lineOf = [](const QString& said) {
        return AirStrings::forwardLine(showForward(ForwardWhere::Person, false, true,
                                                   forwardMark() + said + QStringLiteral("\nSalam"),
                                                   nullptr)
                                           .line);
    };
    for (const QString& source : sources) {
        QCOMPARE(lineOf(source), english);
    }
    // Android names the group too, each isolated.
    QCOMPARE(lineOf(QStringLiteral("Amina · Family")),
             english + forwardDot() + Names::isolate(QStringLiteral("Family")));

    use(QStringLiteral("ru"));
    for (const QString& source : sources) {
        QCOMPARE(lineOf(source), russian + amina);
    }
    // What this desktop writes is what it reads.
    QCOMPARE(lineOf(AirStrings::text(AirStrings::Text::ForwardedFrom).arg(QStringLiteral("Amina"))),
             russian + amina);
    QCOMPARE(lineOf(AirStrings::text(AirStrings::Text::ForwardedNobody)),
             AirStrings::text(AirStrings::Text::ForwardedNobody));
}

void TestAirMessageMenu::theNameOnTheLineOfAForwardIsPlainText()
{
    const auto lineOf = [](const QString& said) {
        return AirStrings::forwardLine(showForward(ForwardWhere::Person, false, true,
                                                   forwardMark() + said + QStringLiteral("\nSalam"),
                                                   nullptr)
                                           .line);
    };
    // KHANDAQ (02.12.2026, inbox #113): a header that names nobody says so, with no name.
    const QString nobody = QStringLiteral("Forwarded");
    QCOMPARE(lineOf(QStringLiteral("Forwarded from (null)")), nobody);
    QCOMPARE(lineOf(QStringLiteral("Forwarded from NULL")), nobody);
    QCOMPARE(lineOf(QStringLiteral("Forwarded from")), nobody);
    QCOMPARE(lineOf(QStringLiteral("Unknown")), nobody);
    QCOMPARE(lineOf(QStringLiteral("Forwarded · Family")),
             nobody + forwardDot() + Names::isolate(QStringLiteral("Family")));
    // Nothing turns the line around.
    const QString turned = QStringLiteral("Am‮ina⁦");
    const QString amina =
        QStringLiteral("Forwarded from ") + Names::isolate(QStringLiteral("Amina"));
    QCOMPARE(lineOf(QStringLiteral("Forwarded from ") + turned), amina);
    QCOMPARE(lineOf(turned), amina);
    // A name that holds a place marker stays itself.
    const QString marker = lineOf(QStringLiteral("Amina · %1"));
    QVERIFY2(marker.contains(QLatin1String("%1")), qPrintable(marker));
    // None for no line.
    QVERIFY(AirStrings::forwardLine(ForwardLine()).isEmpty());
}

void TestAirMessageMenu::anIdThatNamesNoChatTakesNoForward()
{
    ForwardRow bilals;
    bilals.ownName = QStringLiteral("Bilal");
    bilals.text = QStringLiteral("Hi");
    const QVector<ForwardItem> items{itemOf(bilals)};
    const ForwardPlan plan = forwardPlan({QStringLiteral("x:1"), QStringLiteral("f:"), QString()},
                                         forwardFactsOf(items, nullptr), QStringLiteral("Look"));
    QVERIFY(plan.chats.isEmpty());
    QCOMPARE(forwardRoute(QStringLiteral("saved")).kind, ForwardRoute::Kind::Saved);
    QCOMPARE(forwardRoute(QStringLiteral("f:") + bilal).key, bilal);
    QCOMPARE(forwardRoute(QStringLiteral("c:ABCDEF")).kind, ForwardRoute::Kind::Group);
}

void TestAirMessageMenu::theChatsOfAForwardStartWithSavedMessages()
{
    QVector<ForwardChat> chats;
    for (const Entry& entry :
         {entryOf(QStringLiteral("f:") + maryam, EntryKind::Direct, QStringLiteral("Maryam"), 100),
          entryOf(QStringLiteral("c:ABCDEF"), EntryKind::Group, QStringLiteral("Family"), 300),
          entryOf(QStringLiteral("saved"), EntryKind::Saved, QStringLiteral("Saved Messages"), 0),
          entryOf(QStringLiteral("f:") + bilal, EntryKind::Contact, QStringLiteral("Bilal"), 0)}) {
        ForwardChat chat;
        chat.entry = entry;
        chats.append(chat);
    }
    QCOMPARE(idsOf(forwardRows(chats, QString(), QString())),
             (QStringList{QStringLiteral("saved"), QStringLiteral("c:ABCDEF"),
                          QStringLiteral("f:") + maryam, QStringLiteral("f:") + bilal}));
    // KHANDAQ (inbox #122): a chat that takes no forward now stays in its place, dimmed.
    chats[2].refusal = AirStrings::text(AirStrings::Text::ForwardReadOnly);
    const QVector<ForwardChat> rows = forwardRows(chats, QString(), QString());
    QCOMPARE(rows.first().entry.id, QStringLiteral("saved"));
    QVERIFY(!rows.first().refusal.isEmpty());
}

QTEST_GUILESS_MAIN(TestAirMessageMenu)
#include "airmessagemenu_test.moc"
