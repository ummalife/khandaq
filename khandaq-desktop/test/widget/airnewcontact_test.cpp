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

#include "src/model/air/airfilesteps.h"
#include "src/model/names/namerules.h"
#include "src/widget/air/airband.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airnewgroup.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airqrbutton.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QBuffer>
#include <QClipboard>
#include <QFontDatabase>
#include <QFontMetricsF>
#include <QHash>
#include <QLabel>
#include <QLineEdit>
#include <QMimeData>
#include <QPaintDevice>
#include <QPaintEngine>
#include <QSemaphore>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QTextEdit>
#include <QThreadPool>
#include <QTranslator>
#include <QUrl>
#include <QtTest/QtTest>

#include <algorithm>
#include <atomic>
#include <tuple>
#include <memory>
#include <utility>

using AirStrings::Text;

namespace {

/** An ID with a correct check (test/model/airmodel_test.cpp). */
const QString goodAddress =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5");
/** The same ID with its last character changed: the check no longer matches. */
const QString badAddress =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB6");
/** An ID whose check holds but whose key toxcore refuses: its last byte is 0xD3. */
const QString refusedKeyAddress =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE518D3914537A33D4B");
/** The profile's own ID, also with a correct check. */
const QString ownAddress =
    QStringLiteral("7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A7100000000062A");

/** A window with a list column on its left, which the panel covers. */
struct Window
{
    QWidget host;
    QWidget* column = nullptr;
    std::unique_ptr<AirNewContact> panel;
    QStringList contacts;
    QStringList blocked;
    /** KHANDAQ (29.11.2026): the members of our groups by their keys, and our keys in groups. */
    QHash<QString, AirMemberMatch> members;
    QStringList ownGroupKeys;
    int memberLookups = 0;

    /** KHANDAQ (parity CNT-03): qrDecode reads the pictures; a build without one has no button. */
    explicit Window(Air::QrDecode qrDecode = Air::QrDecode())
    {
        host.resize(1000, 700);
        column = new QWidget(&host);
        column->setGeometry(0, 60, 352, 640);
        AirNewContact::Lookup lookup;
        lookup.ownAddress = [] { return ownAddress; };
        lookup.isContact = [this](const QString& key) { return contacts.contains(key); };
        lookup.hasRequest = [](const QString&) { return false; };
        lookup.isBlocked = [this](const QString& key) { return blocked.contains(key); };
        lookup.contactName = [](const QString&) { return QStringLiteral("Omar Haddad"); };
        lookup.memberOf = [this](const QString& key) {
            ++memberLookups;
            return members.value(key);
        };
        lookup.isOwnGroupKey = [this](const QString& key) { return ownGroupKeys.contains(key); };
        panel.reset(new AirNewContact(lookup, column, &host, std::move(qrDecode)));
    }

    template <typename T>
    T* part(const char* name) const
    {
        T* const found = panel->findChild<T*>(QLatin1String(name));
        if (!found) {
            qWarning() << "No part called" << name;
        }
        return found;
    }

    QString verdict() const
    {
        return part<QLabel>("newContactVerdict")->text();
    }

    bool canSend() const
    {
        return part<AirButton>("newContactSend")->isEnabled();
    }

    bool shows(const char* name) const
    {
        return part<QWidget>(name)->isVisibleTo(panel.get());
    }
};

} // namespace

class TestAirNewContact : public QObject
{
    Q_OBJECT
private slots:
    void theIdFieldKeepsGroupsOfFour();
    void aWholeIdPastedReplacesTheField();
    void theVerdictComesBeforeAnythingIsSent();
    void aContactOpensTheirChat();
    void aMessageOverTheLimitCannotGo();
    void aRequestGoesAndWaitsForThePerson();
    void aRefusedRequestIsSaidInThePanel();
    void aRefusedRequestAfterClosingIsSaidOverTheWindow();
    void aKeyToxcoreRefusesIsNamedBeforeSend();
    void toxcoresReasonIsSaidInItsWords();
    void theCommandRowSaysWhatIsMissing();
    void theCommandRowOffersTheGroupOfAKey();
    void aKeyOfSixtyFourSaysWhoseItIs();
    void aMemberOfAGroupIsAskedOverIt();
    void theCommandRowSaysWhoseKeyItIs();
    void theCommandLineHandsTheStartOfAnIdOn();
    void theCommandLineTakesTheLinkOfAGroupAsItsKey();
    void eachOpeningStartsAfresh();
    void theEmptyColumnShowsTheWholeSentence();
    void withoutADecoderNothingReadsCodes();
    void aCodeOfAPersonGoesIntoTheField();
    void aCodeOfAGroupIsNotForTheForm();
    void aPictureWithoutAnIdSaysSo();
    void thePictureLetGoOfChangesNothing();
    void aPictureThatTakesTooLongDoesNotRead();
    void theClipboardHoldsAPictureOrTheFileOfOne();
    void aPictureInTheClipboardIsMeasuredBeforeItIsDecoded();
    void theBytesOfAPictureInTheClipboardAreReadAsAFile();
    void aDecodedPictureIsTakenOnlyWithoutTheBytesOfOne();
    void joiningAGroupTakesTheCodeOfAGroup();
    void theClipboardIsReadOnlyWhenAsked();
    void aFoldedGroupFormTakesNoLateCode();
    void theNamesOfTheRulerAreWholeWhereTheyFit();
    void theHintOfTheIdIsSetInTheFaceOfWords();
};

/**
 * Typed characters land in groups of four with the caret after the last one; whatever is not hex
 * stays out, and Backspace or Delete next to the space between two groups takes a character, never
 * the space alone.
 */
void TestAirNewContact::theIdFieldKeepsGroupsOfFour()
{
    QWidget host;
    auto* const field = new AirTextField(AirTextField::Kind::Id, &host);
    host.resize(400, 200);
    field->setGeometry(0, 0, 320, 92);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    QTextEdit* const edit = field->edit();
    edit->setFocus();
    QSignalSpy changes(field, &AirTextField::changed);

    QTest::keyClicks(edit, QStringLiteral("56a1 ade4-b6"));
    QCOMPARE(field->text(), QStringLiteral("56A1 ADE4 B6"));
    QCOMPARE(edit->textCursor().position(), field->text().size());
    QVERIFY(!changes.isEmpty());

    QTest::keyClick(edit, Qt::Key_Backspace);
    QTest::keyClick(edit, Qt::Key_Backspace);
    QCOMPARE(field->text(), QStringLiteral("56A1 ADE4"));
    QCOMPARE(edit->textCursor().position(), 9);

    // Just after the space: Backspace takes the last character of the group before it.
    QTextCursor cursor = edit->textCursor();
    cursor.setPosition(5);
    edit->setTextCursor(cursor);
    QTest::keyClick(edit, Qt::Key_Backspace);
    QCOMPARE(field->text(), QStringLiteral("56AA DE4"));
    QCOMPARE(edit->textCursor().position(), 3);

    // Just before the space: Delete takes the first character of the group after it.
    cursor.setPosition(4);
    edit->setTextCursor(cursor);
    QTest::keyClick(edit, Qt::Key_Delete);
    QCOMPARE(field->text(), QStringLiteral("56AA E4"));

    // Enter submits instead of breaking the line; Shift+Enter does nothing to an ID.
    QSignalSpy submits(field, &AirTextField::submitted);
    QTest::keyClick(edit, Qt::Key_Return);
    QTest::keyClick(edit, Qt::Key_Return, Qt::ShiftModifier);
    QCOMPARE(submits.count(), 1);
    QCOMPARE(field->text(), QStringLiteral("56AA E4"));

    // The field grows with an ID of several lines and is never shorter than three lines.
    QCOMPARE(field->heightForWidth(320), AirTokens::Size::idField);
}

/** A paste that holds a whole ID, with a prefix and line breaks, takes the place of the field. */
void TestAirNewContact::aWholeIdPastedReplacesTheField()
{
    QWidget host;
    auto* const field = new AirTextField(AirTextField::Kind::Id, &host);
    field->setGeometry(0, 0, 320, 92);
    host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&host));
    QTextEdit* const edit = field->edit();
    edit->setFocus();
    QTest::keyClicks(edit, QStringLiteral("ABCD"));

    QApplication::clipboard()->setText(QStringLiteral("tox:") + goodAddress.left(40).toLower()
                                       + QStringLiteral("\n") + goodAddress.mid(40).toLower());
    edit->paste();
    QCOMPARE(field->text(), Air::groupedHex(goodAddress));
    QCOMPARE(edit->textCursor().position(), field->text().size());
}

/** Partial, broken, own and fine IDs each get their words, and only a fine one may be sent. */
void TestAirNewContact::theVerdictComesBeforeAnythingIsSent()
{
    Window window;
    window.panel->open();
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictEmpty));
    QVERIFY(!window.canSend());
    QVERIFY(window.shows("newContactPaste"));
    QVERIFY(!window.shows("newContactClear"));
    QCOMPARE(window.part<QLabel>("newContactWhy")->text(), AirStrings::text(Text::NcWhyWhole));

    window.panel->open(goodAddress.left(10));
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictLeft, 66));
    QVERIFY(!window.canSend());
    QVERIFY(!window.shows("newContactPaste"));
    QVERIFY(window.shows("newContactClear"));

    window.panel->open(badAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictBad));
    QVERIFY(!window.canSend());
    QCOMPARE(window.part<QLabel>("newContactWhy")->text(), AirStrings::text(Text::NcWhyFix));

    window.panel->open(ownAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictOwn));
    QVERIFY(!window.canSend());

    window.blocked << goodAddress.left(64);
    window.panel->open(goodAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictBlocked));
    QVERIFY(window.canSend());

    window.blocked.clear();
    window.panel->open(goodAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictOk));
    QVERIFY(window.canSend());
    QVERIFY(!window.shows("newContactWhy"));
    QVERIFY(!window.shows("newContactVerdictLink"));
}

/** An ID of someone already in the list says so, and its link opens the chat. */
void TestAirNewContact::aContactOpensTheirChat()
{
    Window window;
    window.contacts << goodAddress.left(64);
    window.panel->open(goodAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictContact)
                                   .arg(Names::isolate(QStringLiteral("Omar Haddad"))));
    QVERIFY(!window.canSend());
    QVERIFY(window.shows("newContactVerdictLink"));

    QSignalSpy chats(window.panel.get(), &AirNewContact::openChatRequested);
    window.part<AirButton>("newContactVerdictLink")->click();
    QCOMPARE(chats.count(), 1);
    QCOMPARE(chats.at(0).at(0).toString(), goodAddress.left(64));
    QVERIFY(!window.panel->isOpen());
}

/** A request message takes at most 1016 bytes; over that it is red and nothing can be sent. */
void TestAirNewContact::aMessageOverTheLimitCannotGo()
{
    Window window;
    window.panel->open(goodAddress);
    QTextEdit* const message = window.part<AirTextField>("newContactMessage")->edit();
    message->insertPlainText(QString(Air::friendRequestMaxBytes, QLatin1Char('a')));
    QVERIFY(window.canSend());
    QVERIFY(!window.shows("newContactWhy"));
    message->insertPlainText(QStringLiteral("a"));
    QVERIFY(!window.canSend());
    QVERIFY(window.shows("newContactWhy"));
    QCOMPARE(window.part<QLabel>("newContactWhy")->text(), AirStrings::text(Text::NcMessageTooLong));
}

/**
 * Send request hands the whole ID and the greeting to Core, then waits for its answer: on success
 * the panel says the request is on its way, and once the person comes online that they accepted.
 */
void TestAirNewContact::aRequestGoesAndWaitsForThePerson()
{
    Window window;
    window.panel->open(goodAddress);
    QSignalSpy sends(window.panel.get(), &AirNewContact::sendRequested);
    window.part<AirButton>("newContactSend")->click();
    QCOMPARE(sends.count(), 1);
    QCOMPARE(sends.at(0).at(0).toString(), goodAddress);
    QCOMPARE(sends.at(0).at(1).toString(), AirStrings::text(Text::NcGreeting));
    QCOMPARE(window.panel->awaitedKey(), goodAddress.left(64));
    // Waiting for Core: a second press sends nothing.
    QVERIFY(!window.canSend());
    window.part<AirButton>("newContactSend")->click();
    QCOMPARE(sends.count(), 1);

    // An answer about another key changes nothing.
    window.panel->requestSent(ownAddress.left(64));
    QVERIFY(window.shows("newContactSend"));

    window.panel->requestSent(goodAddress.left(64));
    QVERIFY(!window.shows("newContactSend"));
    QVERIFY(window.shows("newContactDone"));
    QCOMPARE(window.part<QLabel>("newContactSentTitle")->text(), AirStrings::text(Text::NcSentTitle));
    QCOMPARE(window.panel->awaitedKey(), goodAddress.left(64));

    window.panel->personAccepted(QStringLiteral("Omar Haddad"), Air::LinkState::Direct);
    QCOMPARE(window.part<QLabel>("newContactSentTitle")->text(),
             AirStrings::text(Text::NcAcceptedTitle));
    QVERIFY(window.part<QWidget>("newContactPath")->accessibleName().contains("Omar Haddad"));

    // Done folds it away; opened again, it starts from an empty form.
    window.part<AirButton>("newContactDone")->click();
    QVERIFY(!window.panel->isOpen());
    window.panel->open();
    QVERIFY(window.shows("newContactSend"));
    QVERIFY(window.part<AirTextField>("newContactId")->text().isEmpty());
    QVERIFY(window.panel->awaitedKey().isEmpty());
}

/** When Core cannot send the request, the panel says so under the button and lets it go again. */
void TestAirNewContact::aRefusedRequestIsSaidInThePanel()
{
    Window window;
    window.panel->open(goodAddress);
    QTextEdit* const message = window.part<AirTextField>("newContactMessage")->edit();
    message->insertPlainText(QStringLiteral("Salam, it is Amina"));
    QSignalSpy sends(window.panel.get(), &AirNewContact::sendRequested);
    window.part<AirButton>("newContactSend")->click();
    QCOMPARE(sends.at(0).at(1).toString(), QStringLiteral("Salam, it is Amina"));
    QVERIFY(!window.shows("newContactError"));

    window.panel->requestFailed(goodAddress.left(64));
    QVERIFY(window.shows("newContactError"));
    QVERIFY(window.shows("newContactSend"));
    QVERIFY(window.canSend());
    QVERIFY(window.panel->awaitedKey().isEmpty());
    // What was typed stays for the next try.
    QCOMPARE(window.part<AirTextField>("newContactMessage")->text(),
             QStringLiteral("Salam, it is Amina"));
}

/**
 * Folded away before Core answered, a refusal is said over the window, the operation as its title
 * (an error is never a toast), and the form starts afresh.
 */
void TestAirNewContact::aRefusedRequestAfterClosingIsSaidOverTheWindow()
{
    Window window;
    window.host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window.host));
    window.panel->open(goodAddress);
    window.part<AirButton>("newContactSend")->click();
    window.panel->close();
    QCOMPARE(window.panel->awaitedKey(), goodAddress.left(64));

    window.panel->requestFailed(goodAddress.left(64));
    QVERIFY(window.panel->awaitedKey().isEmpty());
    QVERIFY(window.host.findChild<AirDialog*>() != nullptr);
    QVERIFY(window.host.findChild<AirToast*>() == nullptr);
    bool titleSaysIt = false;
    bool messageSaysIt = false;
    for (QLabel* const label : window.host.findChildren<QLabel*>()) {
        titleSaysIt = titleSaysIt || label->text() == AirStrings::text(Text::ErrorAddContactTitle);
        messageSaysIt = messageSaysIt || label->text() == AirStrings::text(Text::NcSendFailed);
    }
    QVERIFY(titleSaysIt);
    QVERIFY(messageSaysIt);
    QVERIFY(window.part<AirTextField>("newContactId")->text().isEmpty());
}

/**
 * A whole ID whose check holds but whose key toxcore refuses (its last byte 0x80 or more): the line
 * says the ID is not valid and Send stays off with its reason. The panel said "The ID is fine" for
 * it, and toxcore then refused the request as a failed checksum (docs/PARITY.md CNT-13). The
 * command line keeps its one short note.
 */
void TestAirNewContact::aKeyToxcoreRefusesIsNamedBeforeSend()
{
    Window window;
    window.panel->open(refusedKeyAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictNotValid));
    QVERIFY(!window.canSend());
    QCOMPARE(window.part<QLabel>("newContactWhy")->text(), AirStrings::text(Text::NcWhyFix));
    window.panel->open(goodAddress);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictOk));
    QVERIFY(window.canSend());

    // The command line says the ID is not valid, not that the check fails: the check holds.
    Air::IdVerdict verdict;
    verdict.kind = Air::IdVerdict::Kind::BadKey;
    QCOMPARE(AirCommandIdRow::noteFor(verdict, Air::toxAddressHexLength),
             AirStrings::text(Text::CmdIdNotValid));
    verdict.kind = Air::IdVerdict::Kind::BadCheck;
    QCOMPARE(AirCommandIdRow::noteFor(verdict, Air::toxAddressHexLength), AirStrings::text(Text::CmdIdBad));
    QVERIFY(AirStrings::text(Text::CmdIdNotValid) != AirStrings::text(Text::CmdIdBad));
}

/**
 * Tox's reason for refusing a request, in Core's words, is what the panel says under the button,
 * also after the language changes; with none, that the request did not go. Folded away, the window
 * says the same.
 */
void TestAirNewContact::toxcoresReasonIsSaidInItsWords()
{
    const QString reason =
        QStringLiteral("The ID is not valid: it has a typo or was not copied whole.");
    {
        Window window;
        window.panel->open(goodAddress);
        window.part<AirButton>("newContactSend")->click();
        window.panel->requestFailed(goodAddress.left(64), reason);
        QVERIFY(window.shows("newContactError"));
        QCOMPARE(window.part<QLabel>("newContactError")->text(), reason);
        Translator::translate(QStringLiteral("en"));
        QCOMPARE(window.part<QLabel>("newContactError")->text(), reason);
        // The next refusal without a reason says that it did not go.
        window.part<AirButton>("newContactSend")->click();
        window.panel->requestFailed(goodAddress.left(64));
        QCOMPARE(window.part<QLabel>("newContactError")->text(),
                 AirStrings::text(Text::NcSendFailed));
    }
    Window window;
    window.host.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window.host));
    window.panel->open(goodAddress);
    window.part<AirButton>("newContactSend")->click();
    window.panel->close();
    window.panel->requestFailed(goodAddress.left(64), reason);
    bool messageSaysIt = false;
    for (QLabel* const label : window.host.findChildren<QLabel*>()) {
        messageSaysIt = messageSaysIt || label->text() == reason;
    }
    QVERIFY(messageSaysIt);
}

/** The row over the list tells what the start of an ID in the command line still needs. */
void TestAirNewContact::theCommandRowSaysWhatIsMissing()
{
    Window window;
    const auto note = [&window](const QString& hex) {
        return AirCommandIdRow::noteFor(window.panel->commandVerdict(hex), hex.size());
    };
    QCOMPARE(note(goodAddress.left(12)), AirStrings::text(Text::CmdIdLeft, 64));
    QCOMPARE(note(badAddress), AirStrings::text(Text::CmdIdBad));
    QCOMPARE(note(ownAddress), AirStrings::text(Text::CmdIdOwn));
    QCOMPARE(note(goodAddress), AirStrings::text(Text::CmdIdOk));
    window.contacts << goodAddress.left(64);
    QCOMPARE(note(goodAddress), AirStrings::text(Text::CmdIdContact));
    // A blocked key is told in the panel, not in the row.
    window.contacts.clear();
    window.blocked << goodAddress.left(64);
    QCOMPARE(note(goodAddress), AirStrings::text(Text::CmdIdOk));

    AirCommandIdRow row;
    row.setIdStart(goodAddress.left(12), window.panel->commandVerdict(goodAddress.left(12)));
    QCOMPARE(row.idStart(), goodAddress.left(12));
    QCOMPARE(row.accessibleName(), AirStrings::text(Text::CmdNewContact));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdIdLeft, 64));
}

/** For a whole group key the row offers the group: Join it, or Open it by name once listed. */
void TestAirNewContact::theCommandRowOffersTheGroupOfAKey()
{
    const QString groupKey = goodAddress.left(64);
    AirCommandIdRow row;
    row.setGroup(groupKey, false);
    QCOMPARE(row.groupKey(), groupKey);
    QVERIFY(row.idStart().isEmpty());
    QCOMPARE(row.accessibleName(), AirStrings::text(Text::CmdJoinGroup));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdJoinGroupNote));

    row.setGroup(groupKey, true, QStringLiteral("Study circle"));
    QCOMPARE(row.accessibleName(),
             AirStrings::text(Text::CmdOpenGroup)
                 .arg(Names::isolate(QStringLiteral("Study circle"))));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdGroupListed));

    // Back to New contact: the group is gone from the row.
    row.setIdStart(groupKey, Air::IdVerdict{});
    QVERIFY(row.groupKey().isNull());
    QCOMPARE(row.accessibleName(), AirStrings::text(Text::CmdNewContact));
}

/**
 * KHANDAQ (29.11.2026): 64 characters are a key, never an ID (DESIGN-contact-ids.md §3): instead
 * of "12 characters left" the line says whose key it is, and nothing can be sent.
 */
void TestAirNewContact::aKeyOfSixtyFourSaysWhoseItIs()
{
    const QString key = goodAddress.left(64);
    Window window;

    // Nobody's: what it is and what to do instead.
    window.panel->open(key);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcKeyNotId));
    QVERIFY(!window.canSend());
    QVERIFY(!window.shows("newContactVerdictLink"));
    QVERIFY(!window.shows("newContactWhy"));
    // One character more or less is the start of an ID as before.
    window.panel->open(goodAddress.left(63));
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictLeft, 13));
    window.panel->open(goodAddress.left(65));
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictLeft, 11));
    QVERIFY(window.shows("newContactWhy"));

    // The key of your own ID, and your own key in a group.
    window.panel->open(ownAddress.left(64));
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcKeyOwn));
    QVERIFY(!window.shows("newContactVerdictLink"));
    window.ownGroupKeys << key;
    window.panel->open(key);
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcKeyOwn));
    QVERIFY(!window.canSend());
    window.ownGroupKeys.clear();

    // A contact's key: their name, and their conversation.
    window.contacts << key;
    window.panel->open(key);
    QCOMPARE(window.verdict(),
             AirStrings::text(Text::NcKeyContact)
                 .arg(Names::isolate(QStringLiteral("Omar Haddad"))));
    QVERIFY(!window.canSend());
    QVERIFY(window.shows("newContactVerdictLink"));
    QCOMPARE(window.part<AirButton>("newContactVerdictLink")->text(),
             AirStrings::text(Text::GroupContactOpen));
    QSignalSpy chats(window.panel.get(), &AirNewContact::openChatRequested);
    window.part<AirButton>("newContactVerdictLink")->click();
    QCOMPARE(chats.count(), 1);
    QCOMPARE(chats.at(0).at(0).toString(), key);
    QVERIFY(!window.panel->isOpen());
    window.contacts.clear();

    // A member who became a contact stands for that contact.
    const QString contactKey = ownAddress.left(63) + QStringLiteral("9");
    AirMemberMatch member;
    member.groupKey = QString(64, QLatin1Char('6'));
    member.groupName = QStringLiteral("Study circle");
    member.memberKey = key;
    member.memberName = QStringLiteral("Maryam");
    member.contactKey = contactKey;
    window.members.insert(key, member);
    window.panel->open(key);
    QCOMPARE(window.verdict(),
             AirStrings::text(Text::NcKeyContact)
                 .arg(Names::isolate(QStringLiteral("Omar Haddad"))));
    window.part<AirButton>("newContactVerdictLink")->click();
    QCOMPARE(chats.count(), 2);
    QCOMPARE(chats.at(1).at(0).toString(), contactKey);
}

/**
 * KHANDAQ (29.11.2026): the key of a member of one of our groups offers them a request over the
 * group, and once the offer waits for them the line says so, with nothing more to press. The
 * members are looked up once for each key, not for each change of the panel.
 */
void TestAirNewContact::aMemberOfAGroupIsAskedOverIt()
{
    const QString key = goodAddress.left(64);
    const QString groupKey = QString(64, QLatin1Char('6'));
    Window window;
    AirMemberMatch member;
    member.groupKey = groupKey;
    member.groupName = QStringLiteral("Study circle");
    member.memberKey = key;
    member.memberName = QStringLiteral("Maryam");
    window.members.insert(key, member);

    window.panel->open(key);
    QCOMPARE(window.verdict(), AirStrings::text(Text::CmdMemberTitle)
                                   .arg(Names::isolate(QStringLiteral("Maryam")),
                                        Names::isolate(QStringLiteral("Study circle"))));
    QCOMPARE(window.part<AirButton>("newContactVerdictLink")->text(),
             AirStrings::text(Text::CmdMemberNote));
    QVERIFY(!window.canSend());
    QVERIFY(!window.shows("newContactWhy"));
    const int lookups = window.memberLookups;
    QCOMPARE(lookups, 1);
    QTextEdit* const message = window.part<AirTextField>("newContactMessage")->edit();
    message->insertPlainText(QStringLiteral("Salam"));
    QCOMPARE(window.memberLookups, lookups);

    // Not online in the group: the window keeps the offer waiting, and the line says it is.
    QSignalSpy offers(window.panel.get(), &AirNewContact::memberOfferRequested);
    QObject::connect(window.panel.get(), &AirNewContact::memberOfferRequested, window.panel.get(),
                     [&window, &key] { window.members[key].waiting = true; });
    window.part<AirButton>("newContactVerdictLink")->click();
    QCOMPARE(offers.count(), 1);
    QCOMPARE(offers.at(0).at(0).toString(), groupKey);
    QCOMPARE(offers.at(0).at(1).toString(), key);
    QVERIFY(window.panel->isOpen());
    QCOMPARE(window.verdict(), AirStrings::text(Text::GroupContactWaiting)
                                   .arg(Names::isolate(QStringLiteral("Maryam")),
                                        Names::isolate(QStringLiteral("Study circle"))));
    QVERIFY(!window.shows("newContactVerdictLink"));
    QVERIFY(!window.canSend());
}

/** KHANDAQ (29.11.2026): the row over the list says in its note whose key the line holds. */
void TestAirNewContact::theCommandRowSaysWhoseKeyItIs()
{
    const QString key = goodAddress.left(64);
    Window window;
    AirCommandIdRow row;
    const auto hold = [&window, &row](const QString& hex) {
        row.setIdStart(hex, window.panel->commandVerdict(hex));
        row.setKey(window.panel->keyMatch(hex));
    };

    hold(key);
    QCOMPARE(row.accessibleName(), AirStrings::text(Text::CmdNewContact));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdKeyNotId));
    QVERIFY(row.member().isNull());
    hold(ownAddress.left(64));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdKeyOwn));
    window.contacts << key;
    hold(key);
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdIdContact));
    QVERIFY(row.member().isNull());
    window.contacts.clear();

    AirMemberMatch member;
    member.groupKey = QString(64, QLatin1Char('6'));
    member.groupName = QStringLiteral("Study circle");
    member.memberKey = key;
    member.memberName = QStringLiteral("Maryam");
    window.members.insert(key, member);
    hold(key);
    QCOMPARE(row.accessibleName(), AirStrings::text(Text::CmdMemberTitle)
                                       .arg(Names::isolate(QStringLiteral("Maryam")),
                                        Names::isolate(QStringLiteral("Study circle"))));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdMemberNote));
    QCOMPARE(row.member().memberKey, key);
    window.members[key].waiting = true;
    hold(key);
    QCOMPARE(row.accessibleDescription(),
             AirStrings::text(Text::GroupContactWaiting)
                 .arg(Names::isolate(QStringLiteral("Maryam")),
                                        Names::isolate(QStringLiteral("Study circle"))));

    // Any other length is the start of an ID, as before.
    hold(goodAddress.left(12));
    QCOMPARE(row.accessibleName(), AirStrings::text(Text::CmdNewContact));
    QCOMPARE(row.accessibleDescription(), AirStrings::text(Text::CmdIdLeft, 64));
    QVERIFY(row.member().isNull());
}

/**
 * The start of an ID in the command line is announced for the row over the list, and Enter takes it
 * to New contact; a whole ID goes there at once. The link of a group goes to the group. Words stay
 * a search.
 */
void TestAirNewContact::theCommandLineHandsTheStartOfAnIdOn()
{
    AirBand band;
    QLineEdit* const line = band.commandLine();
    QSignalSpy starts(&band, &AirBand::idStartChanged);
    QSignalSpy addresses(&band, &AirBand::contactAddressEntered);
    QSignalSpy activations(&band, &AirBand::activateRequested);

    line->setText(QStringLiteral("56a1 ade4 b65b"));
    QCOMPARE(starts.last().at(0).toString(), QStringLiteral("56A1ADE4B65B"));
    QTest::keyClick(line, Qt::Key_Return);
    QCOMPARE(addresses.count(), 1);
    QCOMPARE(addresses.at(0).at(0).toString(), QStringLiteral("56A1ADE4B65B"));
    QVERIFY(line->text().isEmpty());
    QVERIFY(starts.last().at(0).toString().isEmpty());
    QCOMPARE(activations.count(), 0);

    line->setText(QStringLiteral("Omar"));
    QVERIFY(starts.last().at(0).toString().isEmpty());
    QTest::keyClick(line, Qt::Key_Return);
    QCOMPARE(activations.count(), 1);
    QCOMPARE(addresses.count(), 1);

    line->setText(QStringLiteral("tox:") + badAddress);
    QCOMPARE(addresses.count(), 2);
    QCOMPARE(addresses.at(1).at(0).toString(), badAddress);
    QVERIFY(line->text().isEmpty());

    // A group's link is no start of an ID: Enter takes its key to the group.
    QSignalSpy groups(&band, &AirBand::groupKeyEntered);
    const QString groupKey = goodAddress.left(64);
    line->setText(QStringLiteral("khandaq:group:") + groupKey.toLower());
    QVERIFY(starts.last().at(0).toString().isEmpty());
    QTest::keyClick(line, Qt::Key_Return);
    QCOMPARE(groups.count(), 1);
    QCOMPARE(groups.at(0).at(0).toString(), groupKey);
    QVERIFY(line->text().isEmpty());
    QCOMPARE(addresses.count(), 2);
    QCOMPARE(activations.count(), 1);

    // A bare key of 64 characters is the start of an ID as before: the rows offer the group.
    line->setText(groupKey);
    QCOMPARE(starts.last().at(0).toString(), groupKey);
    QTest::keyClick(line, Qt::Key_Return);
    QCOMPARE(addresses.count(), 3);
    QCOMPARE(addresses.at(2).at(0).toString(), groupKey);
    QCOMPARE(groups.count(), 1);
}

/**
 * KHANDAQ (GRP-30, docs/LINKS.md section 7): the link of a group of today, its web or its app form,
 * alone or in the invitation that carries it, is that group's key in the command line: Enter takes
 * it to the group, as it takes the link of a group's QR code. A person's link is no group's.
 */
void TestAirNewContact::theCommandLineTakesTheLinkOfAGroupAsItsKey()
{
    AirBand band;
    QLineEdit* const line = band.commandLine();
    QSignalSpy groups(&band, &AirBand::groupKeyEntered);
    QSignalSpy addresses(&band, &AirBand::contactAddressEntered);
    QSignalSpy activations(&band, &AirBand::activateRequested);
    // The links tools/links/link_vectors_check.py builds: with "Study circle", and with no name.
    const QString groupKey = goodAddress.left(64);
    const QString web = QStringLiteral("https://khandaq.org/g#1.") + groupKey
                        + QStringLiteral(".U3R1ZHkgY2lyY2xl.C5AD32");
    const QString app = QStringLiteral("khandaq://g/1.") + groupKey + QStringLiteral(".7A70A2");
    const QStringList links{web, app, QStringLiteral("Join «Study circle» on Khandaq: ") + web};
    for (const QString& link : links) {
        line->setText(link);
        QTest::keyClick(line, Qt::Key_Return);
        QVERIFY2(line->text().isEmpty(), qPrintable(link));
    }
    QCOMPARE(groups.count(), links.size());
    for (const QList<QVariant>& entered : groups) {
        QCOMPARE(entered.at(0).toString(), groupKey);
    }
    QCOMPARE(addresses.count(), 0);
    QCOMPARE(activations.count(), 0);

    // A person's link: Enter is the list's, as for any other words.
    line->setText(QStringLiteral("https://khandaq.org/u#1.") + goodAddress
                  + QStringLiteral(".6F5E43"));
    QTest::keyClick(line, Qt::Key_Return);
    QCOMPARE(groups.count(), links.size());
    QCOMPARE(addresses.count(), 0);
    QCOMPARE(activations.count(), 1);
}

/**
 * Every opening starts from an empty form, an ID from the command line included; an ID handed to
 * the open form replaces only the ID, so the message written so far stays.
 */
void TestAirNewContact::eachOpeningStartsAfresh()
{
    Window window;
    window.panel->open(goodAddress.left(8));
    QTextEdit* const message = window.part<AirTextField>("newContactMessage")->edit();
    message->insertPlainText(QStringLiteral("Salam, it is Amina"));

    window.panel->open(goodAddress);
    QCOMPARE(window.part<AirTextField>("newContactId")->text(), Air::groupedHex(goodAddress));
    QCOMPARE(window.part<AirTextField>("newContactMessage")->text(),
             QStringLiteral("Salam, it is Amina"));

    window.panel->close();
    window.panel->open(goodAddress);
    QVERIFY(window.part<AirTextField>("newContactMessage")->text().isEmpty());
    QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictOk));
}

/** The sentence of the empty column gets the height of all its lines, centred in narrow and wide. */
void TestAirNewContact::theEmptyColumnShowsTheWholeSentence()
{
    for (const QSize& size : {QSize(420, 500), QSize(1200, 800)}) {
        AirNoChat view;
        view.resize(size);
        view.show();
        QVERIFY(QTest::qWaitForWindowExposed(&view));
        auto* const sentence = view.findChild<QLabel*>(QStringLiteral("noChatSentence"));
        QVERIFY(sentence);
        QVERIFY(sentence->width() > 0);
        QVERIFY2(sentence->height() >= sentence->heightForWidth(sentence->width()),
                 qPrintable(QStringLiteral("%1 px for %2 px of text")
                                .arg(sentence->height())
                                .arg(sentence->heightForWidth(sentence->width()))));
        QVERIFY(qAbs(sentence->geometry().center().x() - view.width() / 2) <= 1);
    }
}

namespace {
const QString groupKey = QString(64, QLatin1Char('C'));

QImage somePicture()
{
    QImage image(64, 64, QImage::Format_RGB32);
    image.fill(Qt::white);
    return image;
}

/** A decoder that finds a code with these words in every picture, and counts the pictures. */
Air::QrDecode finds(const QString& words, std::atomic<int>* asked = nullptr)
{
    return [words, asked](const QImage&) {
        if (asked) {
            ++*asked;
        }
        return words.isNull() ? QVector<QByteArray>() : QVector<QByteArray>{words.toUtf8()};
    };
}
} // namespace

void TestAirNewContact::withoutADecoderNothingReadsCodes()
{
    Window window;
    window.panel->open();
    QVERIFY(!window.shows("newContactQr"));
    QVERIFY(window.shows("newContactPaste"));
    window.panel->open(goodAddress);
    QVERIFY(!window.shows("newContactQr"));
}

/** KHANDAQ (parity CNT-03): as if pasted, and nothing is sent. */
void TestAirNewContact::aCodeOfAPersonGoesIntoTheField()
{
    std::atomic<int> asked{0};
    const QString link = Links::buildLink(QStringLiteral("u"), goodAddress, QStringLiteral("Omar"));
    QVERIFY(!link.isEmpty());
    for (const QString& words : {link, goodAddress}) {
        Window window(finds(words, &asked));
        QSignalSpy sent(window.panel.get(), &AirNewContact::sendRequested);
        asked = 0;
        window.panel->open();
        QVERIFY(window.shows("newContactQr"));
        QTest::qWait(20);
        // No picture is read until one is chosen.
        QCOMPARE(int(asked), 0);
        auto* const button = window.part<AirQrButton>("newContactQr");
        button->readPicture(somePicture());
        QVERIFY(button->isReading());
        QCOMPARE(window.part<QLabel>("newContactQrNote")->text(),
                 AirStrings::text(Text::QrReading));
        QVERIFY(window.shows("newContactQrNote"));
        QTRY_COMPARE(window.part<AirTextField>("newContactId")->text(),
                     Air::groupedHex(goodAddress));
        QCOMPARE(window.verdict(), AirStrings::text(Text::NcVerdictOk));
        QVERIFY(!window.shows("newContactQrNote"));
        QVERIFY(!window.shows("newContactQr"));
        QVERIFY(!button->isReading());
        QCOMPARE(sent.count(), 0);
    }
    // A bare key is told whose it is, as one typed.
    Window window(finds(groupKey));
    window.contacts << groupKey;
    window.panel->open();
    window.part<AirQrButton>("newContactQr")->readPicture(somePicture());
    QTRY_VERIFY(window.verdict().contains(QStringLiteral("Omar Haddad")));
}

void TestAirNewContact::aCodeOfAGroupIsNotForTheForm()
{
    const QString link = Links::buildLink(QStringLiteral("g"), groupKey, QStringLiteral("Family"));
    QVERIFY(!link.isEmpty());
    Window window(finds(link));
    QStringList groups;
    QObject::connect(window.panel.get(), &AirNewContact::groupCodeFound, window.panel.get(),
                     [&groups](const Links::Link& found) { groups.append(found.groupKey); });
    window.panel->open();
    window.part<AirQrButton>("newContactQr")->readPicture(somePicture());
    QTRY_COMPARE(groups, QStringList{groupKey});
    QVERIFY(window.part<AirTextField>("newContactId")->text().isEmpty());
    QVERIFY(!window.shows("newContactQrNote"));
}

void TestAirNewContact::aPictureWithoutAnIdSaysSo()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const struct
    {
        QString words;
        Text said;
    } cases[] = {
        {QString(), Text::QrNone},
        {QStringLiteral("https://shop.example/"), Text::QrNoId},
        {QStringLiteral("https://khandaq.org/u#1.ABC"), Text::LinkDamaged},
    };
    for (const auto& one : cases) {
        Window window(finds(one.words));
        window.panel->open();
        window.part<AirQrButton>("newContactQr")->readPicture(somePicture());
        QTRY_COMPARE(window.part<QLabel>("newContactQrNote")->text(), AirStrings::text(one.said));
        QVERIFY(window.shows("newContactQrNote"));
        QVERIFY(window.part<AirTextField>("newContactId")->text().isEmpty());
        // Until the field changes.
        QTest::keyClicks(window.part<AirTextField>("newContactId")->edit(), QStringLiteral("5"));
        QVERIFY(!window.shows("newContactQrNote"));
    }
    Window window(finds(goodAddress));
    window.panel->open();
    window.part<AirQrButton>("newContactQr")->readFile(folder.filePath(QStringLiteral("none.png")));
    QTRY_COMPARE(window.part<QLabel>("newContactQrNote")->text(),
                 AirStrings::text(Text::QrUnreadable));
}

/** A panel folded, an ID typed or another picture: what was being read is told to nobody. */
void TestAirNewContact::thePictureLetGoOfChangesNothing()
{
    const auto begun = std::make_shared<QSemaphore>();
    const auto released = std::make_shared<QSemaphore>();
    const auto ended = std::make_shared<QSemaphore>();
    const Air::QrDecode slow = [begun, released, ended](const QImage&) {
        begun->release();
        released->acquire();
        ended->release();
        return QVector<QByteArray>{goodAddress.toLatin1()};
    };
    Window window(slow);
    auto* const field = window.part<AirTextField>("newContactId");
    auto* const button = window.part<AirQrButton>("newContactQr");
    QSignalSpy done(button, &AirQrButton::done);

    window.panel->open();
    button->readPicture(somePicture());
    QVERIFY(begun->tryAcquire(1, 5000));
    window.panel->close();
    QVERIFY(!button->isReading());
    released->release();
    QVERIFY(ended->tryAcquire(1, 5000));
    QTest::qWait(50);
    QCOMPARE(done.count(), 0);
    window.panel->open();
    QVERIFY(field->text().isEmpty());
    QVERIFY(!window.shows("newContactQrNote"));

    button->readPicture(somePicture());
    QVERIFY(begun->tryAcquire(1, 5000));
    QTest::keyClicks(field->edit(), QStringLiteral("56"));
    released->release();
    QVERIFY(ended->tryAcquire(1, 5000));
    QTest::qWait(50);
    QCOMPARE(done.count(), 0);
    QCOMPARE(field->text(), QStringLiteral("56"));

    // Two pictures: the second alone is told of.
    window.panel->open(QString());
    field->setText(QString());
    button->readPicture(somePicture());
    QVERIFY(begun->tryAcquire(1, 5000));
    button->readPicture(somePicture());
    released->release(2);
    QVERIFY(ended->tryAcquire(2, 5000));
    QVERIFY(begun->tryAcquire(1, 5000));
    QTRY_COMPARE(done.count(), 1);
    QTest::qWait(50);
    QCOMPARE(done.count(), 1);

    // The window goes while a picture is read.
    auto* const gone = new AirQrButton(nullptr, slow);
    gone->readPicture(somePicture());
    QVERIFY(begun->tryAcquire(1, 5000));
    delete gone;
    released->release();
    QVERIFY(ended->tryAcquire(1, 5000));
}

/** One made to be slow holds no form; what it gives in the end is told to nobody. */
void TestAirNewContact::aPictureThatTakesTooLongDoesNotRead()
{
    const auto released = std::make_shared<QSemaphore>();
    AirQrButton button(
        nullptr,
        [released](const QImage&) {
            released->acquire();
            return QVector<QByteArray>{goodAddress.toLatin1()};
        },
        200);
    QVector<Air::QrOutcome::Kind> kinds;
    QObject::connect(&button, &AirQrButton::done, &button, [&kinds](const Air::QrOutcome& outcome) {
        kinds.append(outcome.kind);
    });
    button.readPicture(somePicture());
    QTRY_COMPARE(kinds.size(), 1);
    QVERIFY(kinds.first() == Air::QrOutcome::Kind::Unreadable);
    QVERIFY(!button.isReading());
    released->release();
    QVERIFY(Air::fileReads().waitForDone(5000));
    QTest::qWait(60);
    QCOMPARE(kinds.size(), 1);

    // The time of one picture is not that of the next: the first is told of, and its limit passes.
    AirQrButton quick(nullptr, finds(goodAddress), 200);
    QSignalSpy done(&quick, &AirQrButton::done);
    quick.readPicture(somePicture());
    QTRY_COMPARE(done.count(), 1);
    QTest::qWait(300);
    QCOMPARE(done.count(), 1);
}

void TestAirNewContact::theClipboardHoldsAPictureOrTheFileOfOne()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString path = folder.filePath(QStringLiteral("code.png"));
    QVERIFY(somePicture().save(path));
    std::atomic<int> asked{0};
    AirQrButton button(nullptr, finds(goodAddress, &asked));
    QVector<Air::QrOutcome::Kind> kinds;
    QObject::connect(&button, &AirQrButton::done, &button, [&kinds](const Air::QrOutcome& outcome) {
        kinds.append(outcome.kind);
    });

    QMimeData image;
    image.setImageData(somePicture());
    button.readData(&image);
    QTRY_COMPARE(kinds.size(), 1);
    QVERIFY(kinds.last() == Air::QrOutcome::Kind::Id);

    // As a file manager copies a file: with its icon as the picture.
    QMimeData file;
    file.setUrls({QUrl::fromLocalFile(path)});
    file.setImageData(QImage());
    button.readData(&file);
    QTRY_COMPARE(kinds.size(), 2);
    QVERIFY(kinds.last() == Air::QrOutcome::Kind::Id);

    // Words are for Paste; an address on the network is not fetched.
    asked = 0;
    QMimeData words;
    words.setText(goodAddress);
    button.readData(&words);
    QMimeData remote;
    remote.setUrls({QUrl(QStringLiteral("https://example.org/code.png"))});
    button.readData(&remote);
    QMimeData none;
    button.readData(&none);
    button.readData(nullptr);
    QCOMPARE(kinds.size(), 6);
    for (int i = 2; i < kinds.size(); ++i) {
        QVERIFY(kinds.at(i) == Air::QrOutcome::Kind::NoPicture);
    }
    QCOMPARE(int(asked), 0);
}

namespace {
/** Mime data that counts how often the picture the system decodes for it is asked for. */
class CountingMime : public QMimeData
{
public:
    int picturesAsked() const
    {
        return asked;
    }

protected:
    QVariant retrieveData(const QString& type, QVariant::Type preferred) const override
    {
        if (type == QLatin1String("application/x-qt-image")) {
            ++asked;
        }
        return QMimeData::retrieveData(type, preferred);
    }

private:
    mutable int asked = 0;
};

/** The bytes of picture as a PNG file holds them. */
QByteArray pngOf(const QImage& picture)
{
    QBuffer file;
    if (!file.open(QIODevice::WriteOnly) || !picture.save(&file, "PNG")) {
        return QByteArray();
    }
    return file.data();
}

/**
 * The start of a PNG file of width by height, cut where its pixels begin: its header says its size,
 * and a picture decoded from it does not read.
 */
QByteArray pngCutWhereItsPixelsBegin(int width, int height)
{
    QImage blank(width, height, QImage::Format_Mono);
    blank.fill(0);
    const QByteArray whole = pngOf(blank);
    // The length and the name of the chunk of pixels stay: the header is read up to them.
    const int pixels = whole.indexOf("IDAT");
    return pixels < 0 ? QByteArray() : whole.left(pixels + 4);
}

/** The last of what the button gave, for a message. */
QByteArray lastOf(const QVector<Air::QrOutcome::Kind>& kinds)
{
    return kinds.isEmpty() ? QByteArray("nothing") : QByteArray::number(int(kinds.last()));
}
} // namespace

/**
 * KHANDAQ (parity CNT-03): the bytes of a picture in the clipboard are read as a picture file is,
 * their size read from the header before anything decodes them, and the picture the system would
 * decode from them is not asked for. The bytes end where the pixels of 8000 by 6000 begin: a
 * picture decoded before its size is read does not read at all. Bytes of more than a picture file
 * may hold are not read.
 */
void TestAirNewContact::aPictureInTheClipboardIsMeasuredBeforeItIsDecoded()
{
    const QByteArray start = pngCutWhereItsPixelsBegin(8000, 6000);
    QVERIFY(!start.isEmpty());
    std::atomic<int> asked{0};
    AirQrButton button(nullptr, finds(goodAddress, &asked));
    QVector<Air::QrOutcome::Kind> kinds;
    QObject::connect(&button, &AirQrButton::done, &button, [&kinds](const Air::QrOutcome& outcome) {
        kinds.append(outcome.kind);
    });

    CountingMime large;
    large.setData(QStringLiteral("image/png"), start);
    large.setImageData(somePicture());
    button.readData(&large);
    QTRY_COMPARE(kinds.size(), 1);
    QVERIFY2(kinds.last() == Air::QrOutcome::Kind::TooLarge, lastOf(kinds).constData());
    QCOMPARE(large.picturesAsked(), 0);

    CountingMime heavy;
    heavy.setData(QStringLiteral("image/png"), QByteArray(int(Air::qrMaxFileBytes) + 1, '\0'));
    button.readData(&heavy);
    QTRY_COMPARE(kinds.size(), 2);
    QVERIFY2(kinds.last() == Air::QrOutcome::Kind::TooLarge, lastOf(kinds).constData());
    QCOMPARE(asked.load(), 0);
}

/** The bytes of a picture with a code give the code, and no picture is decoded by the system. */
void TestAirNewContact::theBytesOfAPictureInTheClipboardAreReadAsAFile()
{
    std::atomic<int> asked{0};
    AirQrButton button(nullptr, finds(goodAddress, &asked));
    QVector<Air::QrOutcome::Kind> kinds;
    QObject::connect(&button, &AirQrButton::done, &button, [&kinds](const Air::QrOutcome& outcome) {
        kinds.append(outcome.kind);
    });

    CountingMime mime;
    mime.setData(QStringLiteral("image/png"), pngOf(somePicture()));
    button.readData(&mime);
    QTRY_COMPARE(kinds.size(), 1);
    QVERIFY2(kinds.last() == Air::QrOutcome::Kind::Id, lastOf(kinds).constData());
    QCOMPARE(mime.picturesAsked(), 0);
    QCOMPARE(asked.load(), 1);
}

/** Without the bytes of a picture, the picture the system decodes is read, asked for once. */
void TestAirNewContact::aDecodedPictureIsTakenOnlyWithoutTheBytesOfOne()
{
    std::atomic<int> asked{0};
    AirQrButton button(nullptr, finds(goodAddress, &asked));
    QVector<Air::QrOutcome::Kind> kinds;
    QObject::connect(&button, &AirQrButton::done, &button, [&kinds](const Air::QrOutcome& outcome) {
        kinds.append(outcome.kind);
    });

    CountingMime mime;
    mime.setImageData(somePicture());
    button.readData(&mime);
    QTRY_COMPARE(kinds.size(), 1);
    QVERIFY2(kinds.last() == Air::QrOutcome::Kind::Id, lastOf(kinds).constData());
    QCOMPARE(mime.picturesAsked(), 1);
    QCOMPARE(asked.load(), 1);
}

void TestAirNewContact::joiningAGroupTakesTheCodeOfAGroup()
{
    QWidget host;
    host.resize(1000, 700);
    auto* const column = new QWidget(&host);
    column->setGeometry(0, 60, 352, 640);
    const QString link = Links::buildLink(QStringLiteral("g"), groupKey, QStringLiteral("Family"));
    const auto field = [](const AirNewGroup& panel) {
        return panel.findChild<AirTextField*>(QStringLiteral("joinGroupKey"));
    };
    for (const QString& words : {link, groupKey.toLower()}) {
        AirNewGroup panel(AirNewGroup::Lookup(), column, &host, finds(words));
        QSignalSpy joins(&panel, &AirNewGroup::joinRequested);
        panel.openJoin();
        panel.findChild<AirQrButton*>(QStringLiteral("joinGroupQr"))->readPicture(somePicture());
        QTRY_COMPARE(Air::cleanHex(field(panel)->text(), 64), groupKey);
        QVERIFY(panel.findChild<AirButton*>(QStringLiteral("joinGroupJoin"))->isEnabled());
        QCOMPARE(joins.count(), 0);
    }
    // A person is not for this form.
    for (const QString& words :
         {Links::buildLink(QStringLiteral("u"), goodAddress, QString()), goodAddress}) {
        AirNewGroup panel(AirNewGroup::Lookup(), column, &host, finds(words));
        int people = 0;
        QObject::connect(&panel, &AirNewGroup::personCodeFound, &panel,
                         [&people](const Air::QrOutcome& outcome) {
                             people += outcome.value == goodAddress
                                               || outcome.link.toxId == goodAddress
                                           ? 1
                                           : 0;
                         });
        panel.openJoin();
        panel.findChild<AirQrButton*>(QStringLiteral("joinGroupQr"))->readPicture(somePicture());
        QTRY_COMPARE(people, 1);
        QVERIFY(field(panel)->text().isEmpty());
    }
}

/** A picture in the clipboard is read only when the person asks for it. */
void TestAirNewContact::theClipboardIsReadOnlyWhenAsked()
{
    // The clipboard of the offscreen platform (main): the one of this process alone.
    auto* const data = new QMimeData;
    data->setImageData(somePicture());
    QApplication::clipboard()->setMimeData(data);
    std::atomic<int> asked{0};
    {
        Window window(finds(goodAddress, &asked));
        window.panel->open();
        QVERIFY(Air::fileReads().waitForDone(5000));
        QCoreApplication::processEvents();
        QCOMPARE(asked.load(), 0);
        QVERIFY(!window.part<AirQrButton>("newContactQr")->isReading());
        QVERIFY(window.part<AirTextField>("newContactId")->text().isEmpty());
    }
    QApplication::clipboard()->clear();
}

/** The form of a group folded while a picture is read: what the picture gives is told to nobody. */
void TestAirNewContact::aFoldedGroupFormTakesNoLateCode()
{
    QWidget host;
    host.resize(1000, 700);
    auto* const column = new QWidget(&host);
    column->setGeometry(0, 60, 352, 640);
    const auto begun = std::make_shared<QSemaphore>();
    const auto released = std::make_shared<QSemaphore>();
    const Air::QrDecode slow = [begun, released](const QImage&) {
        begun->release();
        released->acquire();
        return QVector<QByteArray>{groupKey.toLatin1()};
    };
    AirNewGroup panel(AirNewGroup::Lookup(), column, &host, slow);
    auto* const button = panel.findChild<AirQrButton*>(QStringLiteral("joinGroupQr"));
    panel.openJoin();
    button->readPicture(somePicture());
    QVERIFY(begun->tryAcquire(1, 5000));
    panel.close();
    QVERIFY(!button->isReading());
    released->release();
    QVERIFY(Air::fileReads().waitForDone(5000));
    QTest::qWait(50);
    panel.openJoin();
    QVERIFY(panel.findChild<AirTextField*>(QStringLiteral("joinGroupKey"))->text().isEmpty());
}

namespace {
/** The words of a language with names of the ruler too long to fit at any size: they are cut at the smallest. */
class LongRulerNames : public QTranslator
{
public:
    QString translate(const char* context, const char* sourceText, const char* disambiguation,
                      int n) const override
    {
        std::ignore = disambiguation;
        std::ignore = n;
        if (QLatin1String(context) != QLatin1String("Air")) {
            return QString();
        }
        if (QLatin1String(sourceText) == QLatin1String("antispam")) {
            return QStringLiteral("protection against unwanted requests");
        }
        return QLatin1String(sourceText) == QLatin1String("check") ? QStringLiteral("verification of the checksum")
                                                                   : QString();
    }

    bool isEmpty() const override
    {
        return false;
    }
};
} // namespace

/**
 * KHANDAQ (09.12.2026): the names of the ruler's parts are drawn whole when their size can be brought
 * down to fit, in every language. Sizes and the widths of letters are rounded, so the scale meant to
 * make them fit left the antispam and check of Punjabi, Sindhi and Urdu a hair too wide, and both
 * came out cut; they now go down a step more. Arabic and English keep the caption's size, as before,
 * and names too long even at three quarters of it are still cut at that size.
 */
void TestAirNewContact::theNamesOfTheRulerAreWholeWhereTheyFit()
{
    Q_INIT_RESOURCE(translations);
    AirStyle::installFonts();
    const auto layoutIn = [](const QString& language) {
        Translator::translate(language);
        Window window;
        window.host.setLayoutDirection(QGuiApplication::layoutDirection());
        window.host.show();
        window.panel->open(goodAddress);
        QCoreApplication::processEvents();
        auto* const ruler = window.panel->findChild<AirIdRuler*>();
        return ruler ? ruler->nameLayout() : AirIdRuler::NameLayout();
    };
    const qreal caption = AirStyle::instance().font(AirTokens::TextRole::Caption).pointSizeF();
    int cut = 0;
    for (const char* const language : {"pa_PK", "sd", "ur", "ar", "en"}) {
        const AirIdRuler::NameLayout names = layoutIn(QLatin1String(language));
        const QString words[] = {AirStrings::text(Text::NcRulerKey), AirStrings::text(Text::NcRulerAntispam),
                                 AirStrings::text(Text::NcRulerCheck)};
        QVERIFY2(QLatin1String(language) == QLatin1String("en") || words[1] != QStringLiteral("antispam"),
                 language);
        for (int i = 0; i < 3; ++i) {
            if (names.shown[i] != words[i]) {
                ++cut;
                qWarning().noquote() << language << words[i] << "is drawn as" << names.shown[i];
            }
        }
        if (QLatin1String(language) == QLatin1String("ar") || QLatin1String(language) == QLatin1String("en")) {
            // The caption's size where the names fit their rooms at it, as the key's room and the stretch antispam
            // and check share are with the faces of the Mac. The ruler is narrower where the window's other words
            // take a wider face (DejaVu Sans, a Linux without others): there the size comes down, the names whole.
            QFont atCaption = names.font;
            atCaption.setPointSizeF(caption);
            const QFontMetricsF metrics(atCaption);
            const bool fit = metrics.horizontalAdvance(words[0]) <= names.rooms[0]
                             && metrics.horizontalAdvance(words[1]) + metrics.horizontalAdvance(words[2])
                                    <= names.rooms[1] + names.rooms[2];
            if (fit) {
                QCOMPARE(names.font.pointSizeF(), caption);
            } else {
                QVERIFY2(names.font.pointSizeF() < caption, language);
            }
        }
        QVERIFY2(names.font.pointSizeF() >= caption * 0.75 - 0.001, language);
    }
    QVERIFY2(cut == 0, qPrintable(QStringLiteral("%1 names of 15 cut").arg(cut)));

    LongRulerNames longNames;
    QCoreApplication::installTranslator(&longNames);
    const AirIdRuler::NameLayout longest = layoutIn(QStringLiteral("en"));
    QCoreApplication::removeTranslator(&longNames);
    QCOMPARE(longest.font.pointSizeF(), caption * 0.75);
    QVERIFY2(longest.shown[1].endsWith(QChar(0x2026)) && longest.shown[2].endsWith(QChar(0x2026)),
             qPrintable(longest.shown[1] + QStringLiteral(" | ") + longest.shown[2]));
    QCOMPARE(longest.shown[0], AirStrings::text(Text::NcRulerKey));
    Translator::translate(QStringLiteral("en"));
}

namespace {
/**
 * Keeps the runs of text a widget draws, each with the font it is set in; shapes and pictures
 * pass unseen.
 */
class TextRecorder final : public QPaintEngine
{
public:
    struct Run
    {
        QString text;
        QFont font;
    };

    TextRecorder()
        : QPaintEngine(QPaintEngine::AllFeatures)
    {
    }

    bool begin(QPaintDevice*) override
    {
        return true;
    }
    bool end() override
    {
        return true;
    }
    void updateState(const QPaintEngineState&) override {}
    Type type() const override
    {
        return QPaintEngine::User;
    }
    void drawTextItem(const QPointF&, const QTextItem& item) override
    {
        runs.append({item.text(), item.font()});
    }
    void drawRects(const QRect*, int) override {}
    void drawRects(const QRectF*, int) override {}
    void drawLines(const QLine*, int) override {}
    void drawLines(const QLineF*, int) override {}
    void drawEllipse(const QRectF&) override {}
    void drawEllipse(const QRect&) override {}
    void drawPath(const QPainterPath&) override {}
    void drawPoints(const QPointF*, int) override {}
    void drawPoints(const QPoint*, int) override {}
    void drawPolygon(const QPointF*, int, PolygonDrawMode) override {}
    void drawPolygon(const QPoint*, int, PolygonDrawMode) override {}
    void drawPixmap(const QRectF&, const QPixmap&, const QRectF&) override {}
    void drawTiledPixmap(const QRectF&, const QPixmap&, const QPointF&) override {}
    void drawImage(const QRectF&, const QImage&, const QRectF&, Qt::ImageConversionFlags) override
    {
    }

    QVector<Run> runs;
};

/** A paint device of a widget's size and resolution whose engine is the recorder. */
class TextDevice final : public QPaintDevice
{
public:
    explicit TextDevice(const QWidget& widget_)
        : widget{widget_}
    {
    }

    QPaintEngine* paintEngine() const override
    {
        return &recorder;
    }

    mutable TextRecorder recorder;

protected:
    int metric(PaintDeviceMetric metric) const override
    {
        switch (metric) {
        case PdmWidth:
            return widget.width();
        case PdmHeight:
            return widget.height();
        case PdmWidthMM:
            return widget.widthMM();
        case PdmHeightMM:
            return widget.heightMM();
        case PdmDpiX:
            return widget.logicalDpiX();
        case PdmDpiY:
            return widget.logicalDpiY();
        case PdmPhysicalDpiX:
            return widget.physicalDpiX();
        case PdmPhysicalDpiY:
            return widget.physicalDpiY();
        case PdmDevicePixelRatio:
            return 1;
        case PdmDevicePixelRatioScaled:
            return qRound(devicePixelRatioFScale());
        default:
            return QPaintDevice::metric(metric);
        }
    }

private:
    const QWidget& widget;
};

/** The runs of text the field draws now. */
QVector<TextRecorder::Run> drawnRuns(AirTextField& field)
{
    TextDevice device(field);
    field.render(&device);
    QVector<TextRecorder::Run> runs;
    for (const TextRecorder::Run& run : device.recorder.runs) {
        if (!run.text.trimmed().isEmpty()) {
            runs.append(run);
        }
    }
    return runs;
}

/** The letters, digits and signs of a text in the order of their code points. */
QString drawnCharacters(const QString& text)
{
    QString kept;
    for (const QChar c : text) {
        if (!c.isSpace() && c.category() != QChar::Other_Format) {
            kept.append(c);
        }
    }
    std::sort(kept.begin(), kept.end());
    return kept;
}
} // namespace

/**
 * KHANDAQ (09.12.2026, the 0.2.104 smoke): the hint of the empty ID field is words of the
 * interface, set in their face, as Android has done since 3b (design/DESIGN.md); only an ID typed
 * or pasted in is mono. The field drew its hint in the mono face of the ID, which has no Arabic: a
 * Sindhi, Urdu or Arabic hint fell back letter by letter into monospaced cells, its letters not
 * joined. The field is as tall as the hint wants in the face it is drawn in. Every language of the
 * app written in Arabic script, Kurdish in Latin, English and Japanese.
 */
void TestAirNewContact::theHintOfTheIdIsSetInTheFaceOfWords()
{
    Q_INIT_RESOURCE(translations);
    AirStyle::installFonts();
    const QString mono = QString::fromLatin1(AirTokens::monoFamily);
    const QFont plain;
    const QString englishHint =
        QStringLiteral("Paste the ID: 76 characters, digits and letters A to F");
    // Japanese last: a system without a face for it (the Linux builder image has none) skips it, and nothing after it.
    const char* const languages[] = {"ar", "fa", "ur", "ps", "ug", "pa_PK", "sd", "ku", "en", "ja"};
    for (const char* const language : languages) {
        if (QLatin1String(language) == QLatin1String("ja")
            && QFontDatabase().families(QFontDatabase::Japanese).isEmpty()) {
            QSKIP("ja: no face of this system draws Japanese, so the height of its hint says nothing");
        }
        Translator::translate(QLatin1String(language));
        const QString hint = AirStrings::text(Text::NcIdPlaceholder);
        const bool english = QLatin1String(language) == QLatin1String("en");
        QVERIFY2(english || !hint.contains(englishHint), language);
        const QFont words = AirStyle::instance().font(AirTokens::TextRole::Body);
        Window window;
        window.host.setLayoutDirection(QGuiApplication::layoutDirection());
        window.host.show();
        window.panel->open();
        QCoreApplication::processEvents();
        AirTextField* const field = window.part<AirTextField>("newContactId");
        QVERIFY(field);
        QVERIFY(field->text().isEmpty());

        const QVector<TextRecorder::Run> shown = drawnRuns(*field);
        QVERIFY2(!shown.isEmpty(), language);
        QString drawn;
        for (const TextRecorder::Run& run : shown) {
            drawn += run.text;
            const QString where = QStringLiteral("%1: \"%2\" in %3")
                                      .arg(QLatin1String(language), run.text, run.font.toString());
            QVERIFY2(run.font.family() != mono, qPrintable(where));
            QCOMPARE(run.font.family(), words.family());
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
            QVERIFY2(!run.font.families().contains(mono), qPrintable(where));
            QCOMPARE(run.font.families(), words.families());
#endif
            QVERIFY2(run.font.styleHint() != QFont::Monospace, qPrintable(where));
            QCOMPARE(run.font.pointSizeF(), words.pointSizeF());
            QCOMPARE(run.font.letterSpacingType(), plain.letterSpacingType());
            QCOMPARE(run.font.letterSpacing(), plain.letterSpacing());
        }
        QCOMPARE(drawnCharacters(drawn), drawnCharacters(hint));

        // At a narrow width the hint takes several lines: the field holds them all, no line more.
        constexpr int narrow = 100;
        const QFontMetrics metrics(shown.first().font, field);
        const int needed =
            metrics
                .boundingRect(QRect(0, 0, narrow - 2 * AirTokens::Space::s12, QWIDGETSIZE_MAX),
                              Qt::TextWordWrap, hint)
                .height();
        const int box = field->heightForWidth(narrow) - 2 * AirTokens::Space::s10;
        const int smallest = AirTokens::Size::idField - 2 * AirTokens::Space::s10;
        QVERIFY2(needed > smallest,
                 qPrintable(QStringLiteral("%1: %2 px").arg(QLatin1String(language)).arg(needed)));
        QVERIFY2(box >= needed && box - needed < metrics.lineSpacing(),
                 qPrintable(QStringLiteral("%1: %2 px for %3 px of hint")
                                .arg(QLatin1String(language))
                                .arg(box)
                                .arg(needed)));

        // The ID itself stays in mono.
        field->setText(goodAddress);
        QCoreApplication::processEvents();
        const QVector<TextRecorder::Run> typed = drawnRuns(*field);
        QVERIFY2(!typed.isEmpty(), language);
        QString typedText;
        for (const TextRecorder::Run& run : typed) {
            typedText += run.text;
            QVERIFY2(run.font.family() == mono, qPrintable(run.font.toString()));
        }
        QCOMPARE(drawnCharacters(typedText), drawnCharacters(goodAddress));
    }
    Translator::translate(QStringLiteral("en"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirNewContact test;
    return QTest::qExec(&test, argc, argv);
}

#include "airnewcontact_test.moc"
