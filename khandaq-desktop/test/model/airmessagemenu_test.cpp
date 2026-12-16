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

#include "src/core/toxfile.h"
#include "src/model/air/airforwardtargets.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/chatlogitem.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airstrings.h"

#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QTranslator>
#include <QtTest/QtTest>

#include <algorithm>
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

FooterFacts ownWith(EntryStatus mark)
{
    FooterFacts facts;
    facts.ours = true;
    facts.personal = true;
    facts.mark = mark;
    return facts;
}

/** KHANDAQ (parity MSG-29, MSG-30): the cases of docs/MESSAGE-MENU.md section 6 of one kind. */
QJsonArray vectorCases(const QString& kind,
                       const QString& path = QStringLiteral(KHANDAQ_MESSAGE_MENU_VECTORS))
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonArray();
    }
    return QJsonDocument::fromJson(file.readAll())
        .object()
        .value(QStringLiteral("cases"))
        .toObject()
        .value(kind)
        .toArray();
}

/**
 * KHANDAQ (docs/MESSAGE-MENU.md 6, 7): the items the vectors hold that the desktop does not offer
 * yet ("pending"), taken out of what each case expects.
 */
QStringList pendingItems(const QString& path = QStringLiteral(KHANDAQ_MESSAGE_MENU_VECTORS))
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QStringList();
    }
    const QJsonObject vectors = QJsonDocument::fromJson(file.readAll()).object();
    const QJsonObject pending = vectors.value(QStringLiteral("pending")).toObject();
    QStringList items;
    for (const QJsonValue& item : pending.value(QStringLiteral("desktop")).toArray()) {
        items.append(item.toString());
    }
    return items;
}

/** The name the vectors give an item of the menu of a message (menuItems). */
QString vectorItem(Action action)
{
    switch (action) {
    case Action::Reply:
        return QStringLiteral("reply");
    case Action::Edit:
        return QStringLiteral("edit");
    case Action::Pin:
        return QStringLiteral("pin");
    case Action::Unpin:
        return QStringLiteral("unpin");
    case Action::CopyText:
        return QStringLiteral("copyText");
    case Action::CopyCaption:
        return QStringLiteral("copyCaption");
    case Action::CopyLink:
        return QStringLiteral("copyLink");
    case Action::CopyPhoto:
        return QStringLiteral("copyPhoto");
    case Action::Translate:
        return QStringLiteral("translate");
    case Action::Forward:
        return QStringLiteral("forward");
    case Action::DownloadAll:
        return QStringLiteral("downloadAll");
    case Action::ShowAll:
        return QStringLiteral("showAll");
    case Action::SaveAll:
        return QStringLiteral("saveAll");
    case Action::SendAgain:
        return QStringLiteral("sendAgain");
    case Action::CancelSending:
        return QStringLiteral("cancelSending");
    case Action::Delete:
        return QStringLiteral("delete");
    case Action::Report:
        return QStringLiteral("report");
    case Action::Select:
        return QStringLiteral("select");
    }
    return QString();
}

/** The marks of the log as the vectors name them (footer facts, "mark"). */
EntryStatus vectorMark(const QString& mark)
{
    if (mark == QStringLiteral("transit")) {
        return EntryStatus::Transit;
    }
    if (mark == QStringLiteral("sending")) {
        return EntryStatus::Sending;
    }
    if (mark == QStringLiteral("sent")) {
        return EntryStatus::Sent;
    }
    if (mark == QStringLiteral("delivered")) {
        return EntryStatus::Delivered;
    }
    if (mark == QStringLiteral("seen")) {
        return EntryStatus::Seen;
    }
    if (mark == QStringLiteral("failed")) {
        return EntryStatus::Failed;
    }
    return EntryStatus::None;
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
    void aFileNotHereIsDeletedButNotForwarded();
    void anAlbumHasItsOwnItemsAfterForward();
    void aFileOnItsWayStopsAsItsEntryStopsIt();
    void theMenuFollowsTheCasesOfEveryClient();
    void theAttachMenuFollowsTheCasesOfEveryClient();
    void theRowMenuFollowsTheCasesOfEveryClient();
    void anEditGoesByTheRuleOfEveryClient();
    void onlyOursWithTheirIdsGoForEveryone();

    void theFooterSaysWhatTheMarkOfTheLogSays();
    void theFooterFollowsTheCasesOfEveryClient();
    void theClockIsTheSystemsAsTheCasesSay();
    void theTimeIsWrittenWithoutSecondsAsTheCasesSay();
    void everyShownCaseDatesAMessageOnce();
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

/**
 * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.2): Delete is offered always, of a file that is
 * not here too, which it stops; Forward and Copy Photo need the file here.
 */
void TestAirMessageMenu::aFileNotHereIsDeletedButNotForwarded()
{
    MessageFacts file = theirText();
    file.kind = MessageKind::Photo;
    file.hasWords = false;
    file.here = false;
    const QVector<Action> expected{Action::Reply, Action::Pin, Action::Delete, Action::Select};
    QCOMPARE(messageActions(file), expected);
    file.here = true;
    const QVector<Action> here{Action::Reply,   Action::Pin,    Action::CopyPhoto,
                               Action::Forward, Action::Delete, Action::Select};
    QCOMPARE(messageActions(file), here);
    // A photo with a caption not here yet still copies its words.
    MessageFacts captioned = file;
    captioned.here = false;
    captioned.hasWords = true;
    const QVector<Action> words{Action::Reply, Action::Pin, Action::CopyText, Action::Delete,
                                Action::Select};
    QCOMPARE(messageActions(captioned), words);
}

/**
 * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.1 and 2.3): an album's own items stand after
 * Forward and before Delete, in the order Download all (or Show all), Save all, Send again, Cancel
 * sending, whether or not it may be answered; its caption is copied as Copy caption.
 */
void TestAirMessageMenu::anAlbumHasItsOwnItemsAfterForward()
{
    MessageFacts album = ownText();
    album.kind = MessageKind::Album;
    album.editable = false;
    album.editsCaption = true;
    album.link = QStringLiteral("https://example.com/");
    album.album.waiting = true;
    album.album.savable = true;
    album.album.failed = true;
    album.album.going = true;
    const QVector<Action> expected{
        Action::Reply,       Action::Edit,    Action::Pin,       Action::CopyCaption,
        Action::CopyLink,    Action::Forward, Action::DownloadAll, Action::SaveAll,
        Action::SendAgain,   Action::CancelSending, Action::Delete, Action::Select};
    QCOMPARE(messageActions(album), expected);
    // Show all in the place of Download all for one held until its tap.
    album.album.showable = true;
    const QVector<Action> shown = messageActions(album);
    QVERIFY(shown.contains(Action::ShowAll));
    QVERIFY(!shown.contains(Action::DownloadAll));
    QCOMPARE(shown.indexOf(Action::ShowAll), shown.indexOf(Action::Forward) + 1);
    // Where it may not be answered, its own items stay.
    MessageFacts readOnly = album;
    readOnly.canReply = false;
    readOnly.ours = false;
    readOnly.editsCaption = false;
    readOnly.here = false;
    const QVector<Action> theirs{Action::Pin,     Action::CopyCaption, Action::CopyLink,
                                 Action::ShowAll, Action::SaveAll,     Action::SendAgain,
                                 Action::CancelSending, Action::Delete, Action::Select};
    QCOMPARE(messageActions(readOnly), theirs);
    // No album: none of them.
    QVERIFY(!messageActions(ownText()).contains(Action::SaveAll));
}

/** KHANDAQ (parity MSG-29): what Delete does first to a file: its entry's Cancel or Decline. */
void TestAirMessageMenu::aFileOnItsWayStopsAsItsEntryStopsIt()
{
    QCOMPARE(fileStopOnDelete(false, ToxFile::INITIALIZING), FileStop::CancelSending);
    QCOMPARE(fileStopOnDelete(false, ToxFile::TRANSMITTING), FileStop::CancelSending);
    QCOMPARE(fileStopOnDelete(false, ToxFile::PAUSED), FileStop::CancelSending);
    QCOMPARE(fileStopOnDelete(true, ToxFile::INITIALIZING), FileStop::Decline);
    QCOMPARE(fileStopOnDelete(true, ToxFile::TRANSMITTING), FileStop::CancelReceiving);
    QCOMPARE(fileStopOnDelete(true, ToxFile::PAUSED), FileStop::CancelReceiving);
    for (const bool incoming : {false, true}) {
        QCOMPARE(fileStopOnDelete(incoming, ToxFile::FINISHED), FileStop::None);
        QCOMPARE(fileStopOnDelete(incoming, ToxFile::BROKEN), FileStop::None);
        QCOMPARE(fileStopOnDelete(incoming, ToxFile::CANCELED), FileStop::None);
    }
}

/**
 * KHANDAQ (parity MSG-29): the `menu` cases of tools/message-menu (docs/MESSAGE-MENU.md 6), the
 * facts mapped to the desktop's: Saved Messages is a chat with every message ours, Report is
 * offered on someone else's in a group, an editable caption edits from the menu of its picture or
 * album.
 */
void TestAirMessageMenu::theMenuFollowsTheCasesOfEveryClient()
{
    const QJsonArray cases = vectorCases(QStringLiteral("menu"));
    QVERIFY2(cases.size() >= 31, "tools/message-menu/message_menu_vectors.json");
    const QStringList pending = pendingItems();
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const QString chat = given.value(QStringLiteral("chat")).toString();
        const QString kind = given.value(QStringLiteral("kind")).toString();
        MessageFacts facts;
        facts.inGroup = chat == QStringLiteral("group");
        facts.ours =
            chat == QStringLiteral("saved") || given.value(QStringLiteral("ours")).toBool();
        facts.kind = kind == QStringLiteral("photo")   ? MessageKind::Photo
                     : kind == QStringLiteral("file")  ? MessageKind::File
                     : kind == QStringLiteral("album") ? MessageKind::Album
                                                       : MessageKind::Text;
        facts.hasWords = given.value(QStringLiteral("words")).toBool();
        facts.link = given.value(QStringLiteral("link")).toBool()
                         ? QStringLiteral("https://example.com/")
                         : QString();
        const bool editable = given.value(QStringLiteral("editable")).toBool();
        facts.editable = facts.kind == MessageKind::Text && editable;
        facts.editsCaption = facts.kind != MessageKind::Text && facts.ours && editable;
        facts.canReply = given.value(QStringLiteral("canWrite")).toBool(true);
        facts.pinned = given.value(QStringLiteral("pinned")).toBool();
        facts.canTranslate = given.value(QStringLiteral("translates")).toBool();
        facts.here =
            facts.kind == MessageKind::Text || given.value(QStringLiteral("here")).toBool();
        facts.canReport = facts.inGroup && !facts.ours;
        const QJsonObject album = given.value(QStringLiteral("album")).toObject();
        facts.album.waiting = album.value(QStringLiteral("waiting")).toBool();
        facts.album.savable = album.value(QStringLiteral("savable")).toBool();
        facts.album.failed = album.value(QStringLiteral("failed")).toBool();
        facts.album.going = album.value(QStringLiteral("going")).toBool();
        QStringList items;
        for (const Action action : messageActions(facts)) {
            items.append(vectorItem(action));
        }
        QStringList expected;
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        for (const QJsonValue& item : expect.value(QStringLiteral("items")).toArray()) {
            if (!pending.contains(item.toString())) {
                expected.append(item.toString());
            }
        }
        QVERIFY2(items == expected, qPrintable(one.value(QStringLiteral("name")).toString() + ": "
                                               + items.join(QLatin1Char(' '))));
    }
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

/**
 * KHANDAQ (parity MSG-30, docs/MESSAGE-MENU.md 3.2): the line says what the mark of the log says:
 * sending under a clock, sent under one check, delivered under two, read under two in mark-seen,
 * with the time each was kept, and starts with that mark.
 */
/**
 * KHANDAQ (parity MSG-31, docs/MESSAGE-TIME-AND-EDITS.md 2.1): the `cycle` cases: the system's
 * short format says 12 hours when it holds the half of the day, as the system's switch and its
 * region make it.
 */
void TestAirMessageMenu::theClockIsTheSystemsAsTheCasesSay()
{
    const QJsonArray cases =
        vectorCases(QStringLiteral("cycle"), QStringLiteral(KHANDAQ_TIME_EDIT_VECTORS));
    QVERIFY2(cases.size() >= 4, "tools/message-time-edit/time_edit_vectors.json");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const QString setting = given.value(QStringLiteral("setting")).toString();
        const bool twelve = setting == QStringLiteral("12")
                            || (setting == QStringLiteral("auto")
                                && given.value(QStringLiteral("regionDefault")).toString()
                                       == QStringLiteral("h12"));
        // What the system's short format holds then (macOS, Windows, LC_TIME).
        const QString format = twelve ? QStringLiteral("h:mm AP") : QStringLiteral("HH:mm");
        const QString cycle = AirStrings::clockFormatTwelveHours(format) ? QStringLiteral("h12")
                                                                         : QStringLiteral("h23");
        QVERIFY2(cycle == one.value(QStringLiteral("expect")).toString(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
    QVERIFY(AirStrings::clockFormatTwelveHours(QStringLiteral("h:mm:ss ap")));
    QVERIFY(AirStrings::clockFormatTwelveHours(QStringLiteral("AP h:mm")));
    QVERIFY(!AirStrings::clockFormatTwelveHours(QStringLiteral("H:mm:ss")));
    // A letter in quotes is a word of the format, no half of the day.
    QVERIFY(!AirStrings::clockFormatTwelveHours(QStringLiteral("H 'h' mm 'at'")));
}

/**
 * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the `shown` cases: the one moment a
 * message is dated by, on a message kept as this desktop keeps it (a text of a person with the
 * time of its trailer in sentAt, ours and every other message by its timestamp alone), through the
 * function the bubble, the row of the list and the head of a reply call.
 */
void TestAirMessageMenu::everyShownCaseDatesAMessageOnce()
{
    const QJsonArray cases =
        vectorCases(QStringLiteral("shown"), QStringLiteral(KHANDAQ_TIME_EDIT_VECTORS));
    QVERIFY2(cases.size() >= 16, "tools/message-time-edit/time_edit_vectors.json: shown");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const bool ours = given.value(QStringLiteral("ours")).toBool();
        const QJsonValue sent = given.value(QStringLiteral("sentMs"));
        const QJsonValue arrived = given.value(QStringLiteral("arrivedMs"));
        const qint64 shown =
            static_cast<qint64>(one.value(QStringLiteral("expect")).toObject().value(QStringLiteral("shownMs")).toDouble());
        const qint64 sentMs = sent.isNull() ? 0 : static_cast<qint64>(sent.toDouble());
        const qint64 arrivedMs = arrived.isNull() ? 0 : static_cast<qint64>(arrived.toDouble());
        QVERIFY2(Air::shownTimeMs(ours, sentMs, arrivedMs) == shown, qPrintable(name));
        // KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): a file of a group as its entry keeps it:
        // ours at when we sent it; a member's at when it came, with when its packet says it was sent,
        // never later than it came, as the core gives it (Core::groupFileReceived).
        if (given.value(QStringLiteral("kind")).toString() == QStringLiteral("file")
            && given.value(QStringLiteral("chat")).toString() == QStringLiteral("group")) {
            ToxFile file(1, 0, QStringLiteral("voice.opus"), QString(), 6,
                         ours ? ToxFile::SENDING : ToxFile::RECEIVING);
            if (!ours && sentMs > 0) {
                file.sentTime = QDateTime::fromMSecsSinceEpoch(std::min(sentMs, arrivedMs));
            }
            const ChatLogFile entry{QDateTime::fromMSecsSinceEpoch(ours ? sentMs : arrivedMs), file,
                                    Air::EntryMarks()};
            QVERIFY2(shownTime(entry).toMSecsSinceEpoch() == shown, qPrintable(name));
            continue;
        }
        Message message;
        message.content = QStringLiteral("Salam");
        // Ours is kept by when we sent it; another's by when it came, a text of a person with
        // when its trailer says it was sent, a text of a group's history by its record.
        const bool record = given.value(QStringLiteral("chat")).toString() == QStringLiteral("group");
        message.timestamp = QDateTime::fromMSecsSinceEpoch(
            ours ? sentMs : (record && sentMs > 0 ? sentMs : arrivedMs));
        if (!ours && !record && sentMs > 0) {
            message.sentAt = QDateTime::fromMSecsSinceEpoch(sentMs);
        }
        // A record of a group's history dated after it came is not taken (Air::syncTimeAccepted
        // keeps those up to 5 minutes ahead): the desktop dates such a row by its record.
        if (record && sentMs > arrivedMs) {
            continue;
        }
        QVERIFY2(shownTime(message).toMSecsSinceEpoch() == shown, qPrintable(name));
    }
}

/**
 * KHANDAQ (parity MSG-31, docs/MESSAGE-TIME-AND-EDITS.md 2.2): the `clock` cases in English,
 * Russian, Arabic and Chinese: the hour and the minute the words write, read back whatever the
 * digits, no third number, and on 12 hours the half of the day told apart.
 */
void TestAirMessageMenu::theTimeIsWrittenWithoutSecondsAsTheCasesSay()
{
    const QJsonArray cases =
        vectorCases(QStringLiteral("clock"), QStringLiteral(KHANDAQ_TIME_EDIT_VECTORS));
    QVERIFY2(cases.size() >= 10, "tools/message-time-edit/time_edit_vectors.json");
    const auto numbersOf = [](const QString& text) {
        QVector<int> numbers;
        int current = -1;
        for (const QChar sign : text) {
            const int digit = sign.digitValue();
            if (digit >= 0) {
                current = (current < 0 ? 0 : current * 10) + digit;
            } else if (current >= 0) {
                numbers.append(current);
                current = -1;
            }
        }
        if (current >= 0) {
            numbers.append(current);
        }
        return numbers;
    };
    for (const QString& code : {QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar"),
                                QStringLiteral("zh_CN")}) {
        const QLocale locale(code);
        for (const QJsonValue& value : cases) {
            const QJsonObject one = value.toObject();
            const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
            const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
            const bool twelve =
                given.value(QStringLiteral("cycle")).toString() == QStringLiteral("h12");
            const QTime time(given.value(QStringLiteral("hour")).toInt(),
                             given.value(QStringLiteral("minute")).toInt(),
                             given.value(QStringLiteral("second")).toInt());
            const QString text = AirStrings::messageTimeText(time, locale, twelve);
            const QString said = code + QStringLiteral(" ")
                                 + one.value(QStringLiteral("name")).toString()
                                 + QStringLiteral(": ") + text;
            const QVector<int> numbers = numbersOf(text);
            QVERIFY2(numbers.size() == 2, qPrintable(said));
            QVERIFY2(numbers.at(0) == expect.value(QStringLiteral("hour")).toInt(),
                     qPrintable(said));
            QVERIFY2(numbers.at(1) == expect.value(QStringLiteral("minute")).toInt(),
                     qPrintable(said));
            if (twelve) {
                // The same numbers in the other half of the day read differently.
                const QTime other = time.addSecs(12 * 60 * 60);
                QVERIFY2(AirStrings::messageTimeText(other, locale, true) != text,
                         qPrintable(said));
            }
        }
    }
}

/**
 * KHANDAQ (parity MSG-03, X-9): the `edit` cases of tools/message-time-edit
 * (docs/MESSAGE-TIME-AND-EDITS.md 4): whether Edit is offered and how it goes, a note at any age,
 * a text that never left in place, one that reached them as the packet within 48 hours.
 */
void TestAirMessageMenu::anEditGoesByTheRuleOfEveryClient()
{
    const QJsonArray cases =
        vectorCases(QStringLiteral("edit"), QStringLiteral(KHANDAQ_TIME_EDIT_VECTORS));
    QVERIFY2(cases.size() >= 23, "tools/message-time-edit/time_edit_vectors.json");
    // KHANDAQ (inbox #154, version 3): and the cases of a forwarded text, which none is edited.
    const QJsonArray forwards =
        vectorCases(QStringLiteral("forward"), QStringLiteral(KHANDAQ_TIME_EDIT_VECTORS));
    QVERIFY2(forwards.size() >= 5, "tools/message-time-edit/time_edit_vectors.json: forward");
    QJsonArray all = cases;
    for (const QJsonValue& value : forwards) {
        all.append(value);
    }
    for (const QJsonValue& value : all) {
        const QJsonObject one = value.toObject();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        const QString chat = given.value(QStringLiteral("chat")).toString();
        const QString kind = given.value(QStringLiteral("kind")).toString();
        const QString state = given.value(QStringLiteral("state")).toString();
        EditFacts facts;
        facts.chat = chat == QStringLiteral("group")   ? EditFacts::Chat::Group
                     : chat == QStringLiteral("saved") ? EditFacts::Chat::Saved
                                                       : EditFacts::Chat::Person;
        facts.ours =
            chat == QStringLiteral("saved") || given.value(QStringLiteral("ours")).toBool();
        facts.kind = kind == QStringLiteral("location") ? EditFacts::Kind::Location
                     : kind == QStringLiteral("call")   ? EditFacts::Kind::Line
                                                        : EditFacts::Kind::Text;
        facts.state = state == QStringLiteral("queued") ? EditFacts::State::Queued
                      : state == QStringLiteral("left") ? EditFacts::State::Left
                      : state == QStringLiteral("failed") ? EditFacts::State::Failed
                                                          : EditFacts::State::Reached;
        facts.groupPrivate = given.value(QStringLiteral("groupPrivate")).toBool();
        facts.chunked = given.value(QStringLiteral("chunked")).toBool();
        facts.wordsApart = given.value(QStringLiteral("wordsApart")).toBool(true);
        facts.forwarded = given.value(QStringLiteral("forwarded")).toBool();
        facts.ageMs = static_cast<qint64>(given.value(QStringLiteral("ageMs")).toDouble());
        const EditWay way = editWay(facts);
        const QMap<EditWay, QString> hows{{EditWay::Local, QStringLiteral("local")},
                                          {EditWay::InPlace, QStringLiteral("inPlace")},
                                          {EditWay::Packet, QStringLiteral("packet")}};
        const QString name = one.value(QStringLiteral("name")).toString();
        QVERIFY2((way != EditWay::None) == expect.value(QStringLiteral("editable")).toBool(),
                 qPrintable(name));
        QVERIFY2(hows.value(way) == expect.value(QStringLiteral("how")).toString(),
                 qPrintable(name + ": " + hows.value(way)));
    }
}

void TestAirMessageMenu::theFooterSaysWhatTheMarkOfTheLogSays()
{
    FooterFacts facts = ownWith(EntryStatus::Transit);
    facts.deliveredAtMs = 1500;
    facts.readAtMs = 4000;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Sending, -1, EntryStatus::Transit}));
    facts.mark = EntryStatus::Sending;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Sending, -1, EntryStatus::Sending}));
    // One check: it left, no receipt yet.
    facts.mark = EntryStatus::Sent;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Sent, -1, EntryStatus::Sent}));
    facts.mark = EntryStatus::Delivered;
    QCOMPARE(messageFooter(facts),
             (MessageFooter{FooterState::Delivered, 1500, EntryStatus::Delivered}));
    facts.mark = EntryStatus::Seen;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Read, 4000, EntryStatus::Seen}));
    // Read before this version: read, without a time; delivered without one, the same.
    facts.readAtMs = -1;
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Read, -1, EntryStatus::Seen}));
    facts.mark = EntryStatus::Delivered;
    facts.deliveredAtMs = -1;
    QCOMPARE(messageFooter(facts),
             (MessageFooter{FooterState::Delivered, -1, EntryStatus::Delivered}));
    // The marks the line starts with are those of the log.
    QCOMPARE(statusIconName(EntryStatus::Seen), QStringLiteral("check-double"));
    QCOMPARE(statusIconName(EntryStatus::Delivered), QStringLiteral("check-double"));
    QCOMPARE(statusIconName(EntryStatus::Sent), QStringLiteral("check"));
    QCOMPARE(statusIconName(EntryStatus::Transit), QStringLiteral("clock"));
}

void TestAirMessageMenu::theFooterIsOnlyOnOursBetweenTwoPeople()
{
    const FooterFacts facts = ownWith(EntryStatus::Seen);
    QCOMPARE(messageFooter(facts).state, FooterState::Read);
    FooterFacts theirs = facts;
    theirs.ours = false;
    QCOMPARE(messageFooter(theirs), MessageFooter());
    FooterFacts group = facts;
    group.personal = false;
    QCOMPARE(messageFooter(group), MessageFooter());
    // One that failed has Retry in its row instead.
    QCOMPARE(messageFooter(ownWith(EntryStatus::Failed)), MessageFooter());
    QCOMPARE(messageFooter(ownWith(EntryStatus::None)), MessageFooter());
}

/**
 * KHANDAQ (parity MSG-30): the `footer` cases of tools/message-menu (docs/MESSAGE-MENU.md 6): the
 * state, the mark and the words of the line, on a clock of the zone each case gives.
 */
void TestAirMessageMenu::theFooterFollowsTheCasesOfEveryClient()
{
    const QJsonArray cases = vectorCases(QStringLiteral("footer"));
    QVERIFY2(cases.size() >= 23, "tools/message-menu/message_menu_vectors.json");
    const QLocale english(QStringLiteral("en_US"));
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        FooterFacts facts;
        facts.ours = given.value(QStringLiteral("ours")).toBool();
        facts.personal = given.value(QStringLiteral("chat")).toString() == QStringLiteral("person");
        facts.mark = vectorMark(given.value(QStringLiteral("mark")).toString());
        // 0: not kept.
        facts.readAtMs = static_cast<qint64>(given.value(QStringLiteral("readAtMs")).toDouble(0));
        facts.deliveredAtMs =
            static_cast<qint64>(given.value(QStringLiteral("deliveredAtMs")).toDouble(0));
        const MessageFooter footer = messageFooter(facts);
        const QString state = expect.value(QStringLiteral("state")).toString();
        const QMap<FooterState, QString> stateNames{
            {FooterState::None, QStringLiteral("none")},
            {FooterState::Sending, QStringLiteral("sending")},
            {FooterState::Sent, QStringLiteral("sent")},
            {FooterState::Delivered, QStringLiteral("delivered")},
            {FooterState::Read, QStringLiteral("read")}};
        const QString shownState = stateNames.value(footer.state);
        QVERIFY2(shownState == state, qPrintable(name + ": " + shownState));
        const QString mark = expect.value(QStringLiteral("mark")).toString();
        QVERIFY2(footer.mark == vectorMark(mark), qPrintable(name + ": mark"));
        const int zoneSeconds = given.value(QStringLiteral("zone")).toInt() * 60;
        const QDateTime now = QDateTime::fromMSecsSinceEpoch(
            static_cast<qint64>(given.value(QStringLiteral("nowMs")).toDouble()), Qt::OffsetFromUTC,
            zoneSeconds);
        const QString words = AirStrings::messageFooterText(footer, now, english, false);
        const QString key = expect.value(QStringLiteral("words")).toString();
        if (key.isEmpty()) {
            QVERIFY2(words.isEmpty(), qPrintable(name + ": " + words));
            continue;
        }
        // The day and the time the words write, in the zone of the case.
        QString time;
        QString day;
        const QString local = expect.value(QStringLiteral("local")).toString();
        if (!local.isEmpty()) {
            const QDateTime at = QDateTime::fromString(local, QStringLiteral("yyyy-MM-dd HH:mm"));
            time = AirStrings::messageTimeText(at.time(), english, false);
            const bool otherYear = expect.value(QStringLiteral("day")).toString()
                                   == QStringLiteral("otherYear");
            day = english.toString(at.date(), otherYear ? QStringLiteral("MMM d, yyyy")
                                                        : QStringLiteral("MMM d"));
        }
        using Text = AirStrings::Text;
        const QMap<QString, QString> expected{
            {QStringLiteral("sending"), AirStrings::text(Text::FooterSending)},
            {QStringLiteral("sent"), AirStrings::text(Text::FooterSent)},
            {QStringLiteral("deliveredToday"),
             AirStrings::text(Text::FooterDeliveredToday).arg(time)},
            {QStringLiteral("deliveredYesterday"),
             AirStrings::text(Text::FooterDeliveredYesterday).arg(time)},
            {QStringLiteral("deliveredOn"),
             AirStrings::text(Text::FooterDeliveredOn).arg(day, time)},
            {QStringLiteral("delivered"), AirStrings::text(Text::FooterDelivered)},
            {QStringLiteral("readToday"), AirStrings::text(Text::FooterReadToday).arg(time)},
            {QStringLiteral("readYesterday"),
             AirStrings::text(Text::FooterReadYesterday).arg(time)},
            {QStringLiteral("readOn"), AirStrings::text(Text::FooterReadOn).arg(day, time)},
            {QStringLiteral("read"), AirStrings::text(Text::FooterRead)},
        };
        QVERIFY2(expected.contains(key), qPrintable(name + ": " + key));
        QVERIFY2(words == expected.value(key), qPrintable(name + ": " + words));
        // Never "seen" in the words: a message is read.
        QVERIFY2(!words.contains(QStringLiteral("seen")), qPrintable(name));
    }
}

void TestAirMessageMenu::theFooterSaysTheDayAndTheTime()
{
    const QDateTime now(QDate(2026, 11, 30), QTime(18, 0));
    const QLocale english(QStringLiteral("en_US"));
    const auto at = [](int year, int month, int day, int hour, int minute) {
        return QDateTime(QDate(year, month, day), QTime(hour, minute)).toMSecsSinceEpoch();
    };
    const auto footer = [&](FooterState state, qint64 atMs) {
        return AirStrings::messageFooterText(MessageFooter{state, atMs}, now, english, false);
    };
    // KHANDAQ (parity MSG-30): the time as the bubble writes it, never with its seconds, here on
    // a clock of 24 hours.
    QCOMPARE(footer(FooterState::Read, at(2026, 11, 30, 15, 32)), QStringLiteral("today at 15:32"));
    QCOMPARE(footer(FooterState::Read, at(2026, 11, 29, 9, 5)),
             QStringLiteral("yesterday at 9:05"));
    QCOMPARE(footer(FooterState::Read, at(2026, 11, 12, 15, 32)), QStringLiteral("Nov 12 at 15:32"));
    QCOMPARE(footer(FooterState::Read, at(2025, 3, 2, 8, 0)),
             QStringLiteral("Mar 2, 2025 at 8:00"));
    QCOMPARE(footer(FooterState::Read, -1), QStringLiteral("read"));
    QCOMPARE(footer(FooterState::Delivered, at(2026, 11, 30, 15, 31)),
             QStringLiteral("delivered at 15:31"));
    QCOMPARE(footer(FooterState::Delivered, at(2026, 11, 29, 23, 59)),
             QStringLiteral("delivered yesterday at 23:59"));
    QCOMPARE(footer(FooterState::Delivered, -1), QStringLiteral("delivered"));
    QCOMPARE(footer(FooterState::Sent, -1), QStringLiteral("sent"));
    QCOMPARE(footer(FooterState::Sending, -1), QStringLiteral("sending"));
    QCOMPARE(footer(FooterState::None, -1), QString());
    QVERIFY(!footer(FooterState::Read, at(2026, 11, 30, 15, 32)).contains(QStringLiteral(":00")));
    // KHANDAQ (parity MSG-31): on a system of 12 hours, as the bubble.
    const MessageFooter read{FooterState::Read, at(2026, 11, 30, 15, 32)};
    QCOMPARE(AirStrings::messageFooterText(read, now, english, true),
             QStringLiteral("today at 3:32 PM"));
}

void TestAirMessageMenu::theFooterSpeaksRussian()
{
    use(QStringLiteral("ru"));
    const QDateTime now(QDate(2026, 11, 30), QTime(18, 0));
    const QLocale russian(QStringLiteral("ru"));
    const auto at = [](int month, int day, int hour, int minute) {
        return QDateTime(QDate(2026, month, day), QTime(hour, minute)).toMSecsSinceEpoch();
    };
    const auto footer = [&](FooterState state, qint64 atMs) {
        return AirStrings::messageFooterText(MessageFooter{state, atMs}, now, russian, false);
    };
    QCOMPARE(footer(FooterState::Read, at(11, 30, 15, 32)), QStringLiteral("сегодня в 15:32"));
    QCOMPARE(footer(FooterState::Read, at(11, 29, 15, 32)), QStringLiteral("вчера в 15:32"));
    QCOMPARE(footer(FooterState::Read, at(11, 12, 15, 32)), QStringLiteral("12 нояб. в 15:32"));
    QCOMPARE(footer(FooterState::Read, -1), QStringLiteral("прочитано"));
    QCOMPARE(footer(FooterState::Delivered, at(11, 30, 15, 32)), QStringLiteral("доставлено в 15:32"));
    QCOMPARE(footer(FooterState::Delivered, at(11, 12, 15, 32)),
             QStringLiteral("доставлено 12 нояб. в 15:32"));
    QCOMPARE(footer(FooterState::Sending, -1), QStringLiteral("отправляется"));
    QCOMPARE(footer(FooterState::Sent, -1), QStringLiteral("отправлено"));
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
    FooterFacts facts = ownWith(EntryStatus::Seen);
    facts.readAtMs = store.readAt(maryam, 900);
    QCOMPARE(messageFooter(facts), (MessageFooter{FooterState::Read, -1, EntryStatus::Seen}));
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

/**
 * KHANDAQ (parity MED-23, X-1): the `attach` cases of tools/message-menu (docs/MESSAGE-MENU.md
 * 4.1): the items of a phone and of a computer, with a camera and a location or without, in their
 * one order, and the group's limit over them.
 */
void TestAirMessageMenu::theAttachMenuFollowsTheCasesOfEveryClient()
{
    const QJsonArray cases = vectorCases(QStringLiteral("attach"));
    QVERIFY2(cases.size() >= 9, "tools/message-menu/message_menu_vectors.json");
    const QHash<QString, AttachItem> byName{
        {QStringLiteral("gallery"), AttachItem::Gallery},
        {QStringLiteral("camera"), AttachItem::Camera},
        {QStringLiteral("video"), AttachItem::Video},
        {QStringLiteral("file"), AttachItem::File},
        {QStringLiteral("location"), AttachItem::Location},
        {QStringLiteral("screenshot"), AttachItem::Screenshot},
    };
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        AttachFacts facts;
        facts.phone = given.value(QStringLiteral("device")).toString() == QStringLiteral("phone");
        facts.group = given.value(QStringLiteral("chat")).toString() == QStringLiteral("group");
        facts.camera = given.value(QStringLiteral("camera")).toBool();
        facts.cameraOneKind = given.value(QStringLiteral("cameraOneKind")).toBool();
        facts.location = given.value(QStringLiteral("location")).toBool();
        QVector<AttachItem> expected;
        for (const QJsonValue& item : expect.value(QStringLiteral("items")).toArray()) {
            QVERIFY2(byName.contains(item.toString()), qPrintable(item.toString()));
            expected.append(byName.value(item.toString()));
        }
        const AttachMenu menu = attachItems(facts);
        const QByteArray name = one.value(QStringLiteral("name")).toString().toUtf8();
        QVERIFY2(menu.items == expected, name.constData());
        QVERIFY2(menu.groupLimit == expect.value(QStringLiteral("groupLimit")).toBool(),
                 name.constData());
    }
}

/**
 * KHANDAQ (parity CNT-12, X-1): the `row` cases of tools/message-menu (docs/MESSAGE-MENU.md 5.1):
 * a person, a contact with no conversation, groups shared or by invitation, one left, Khandaq
 * Community and Saved Messages, the items in their one order.
 */
void TestAirMessageMenu::theRowMenuFollowsTheCasesOfEveryClient()
{
    const QJsonArray cases = vectorCases(QStringLiteral("row"));
    QVERIFY2(cases.size() >= 11, "tools/message-menu/message_menu_vectors.json");
    const QHash<QString, RowItem> byName{
        {QStringLiteral("pin"), RowItem::Pin},
        {QStringLiteral("unpin"), RowItem::Unpin},
        {QStringLiteral("mute"), RowItem::Mute},
        {QStringLiteral("favorite"), RowItem::Favorite},
        {QStringLiteral("unfavorite"), RowItem::Unfavorite},
        {QStringLiteral("wallpaper"), RowItem::Wallpaper},
        {QStringLiteral("info"), RowItem::Info},
        {QStringLiteral("select"), RowItem::Select},
        {QStringLiteral("inviteToGroup"), RowItem::InviteToGroup},
        {QStringLiteral("copyGroupId"), RowItem::CopyGroupId},
        {QStringLiteral("rename"), RowItem::Rename},
        {QStringLiteral("leaveGroup"), RowItem::LeaveGroup},
        {QStringLiteral("delete"), RowItem::Delete},
        {QStringLiteral("removeContact"), RowItem::RemoveContact},
    };
    const QHash<QString, RowKind> kinds{
        {QStringLiteral("person"), RowKind::Person},
        {QStringLiteral("contact"), RowKind::Contact},
        {QStringLiteral("group"), RowKind::Group},
        {QStringLiteral("community"), RowKind::Community},
        {QStringLiteral("saved"), RowKind::Saved},
    };
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject given = one.value(QStringLiteral("facts")).toObject();
        const QString kind = given.value(QStringLiteral("kind")).toString();
        QVERIFY2(kinds.contains(kind), qPrintable(kind));
        RowFacts facts;
        facts.kind = kinds.value(kind);
        facts.pinned = given.value(QStringLiteral("pinned")).toBool();
        facts.favorite = given.value(QStringLiteral("favorite")).toBool();
        // A fact left out is false, but a group is joined unless it says otherwise.
        facts.joined = given.value(QStringLiteral("joined")).toBool(true);
        facts.renames = given.value(QStringLiteral("renames")).toBool();
        facts.sharesKey = given.value(QStringLiteral("sharesKey")).toBool();
        QVector<RowItem> expected;
        for (const QJsonValue& item : one.value(QStringLiteral("expect")).toArray()) {
            QVERIFY2(byName.contains(item.toString()), qPrintable(item.toString()));
            expected.append(byName.value(item.toString()));
        }
        const QByteArray name = one.value(QStringLiteral("name")).toString().toUtf8();
        QVERIFY2(rowItems(facts) == expected, name.constData());
        // What cannot be taken back stands last, together.
        const QVector<RowItem> items = rowItems(facts);
        bool last = false;
        for (const RowItem item : items) {
            QVERIFY2(!last || rowItemIsLast(item), name.constData());
            last = last || rowItemIsLast(item);
        }
    }
}

QTEST_GUILESS_MAIN(TestAirMessageMenu)
#include "airmessagemenu_test.moc"
