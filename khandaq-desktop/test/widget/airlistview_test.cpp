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
#include "src/widget/air/airaccessible.h"
#include "src/widget/air/airlistview.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QAccessible>
#include <QApplication>
#include <QDir>
#include <QLabel>
#include <QVBoxLayout>
#include <QFontInfo>
#include <QGlyphRun>
#include <QLineEdit>
#include <QRawFont>
#include <QScrollBar>
#include <QSignalSpy>
#include <QTextCharFormat>
#include <QTextLayout>
#include <QtTest/QtTest>

#include <algorithm>

namespace {

const QString aminaKey =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855");
const QString omarKey =
    QStringLiteral("F2BBA2E9DA9B0A7A1C7CD418D0EA4A520F2F892147325B03538934617DBA4E3A");

Air::Entry contact(const QString& id, const QString& title)
{
    Air::Entry entry;
    entry.id = id;
    entry.title = title;
    entry.reach = Air::Reach::direct();
    entry.activity = 1000;
    return entry;
}

/** A newer friend request and an older invitation over one conversation. */
Air::Snapshot cardsOverAConversation()
{
    const Air::Request request =
        Air::Request::make(aminaKey, QStringLiteral("Hello, it is Amina from the Thursday circle."),
                           QStringLiteral("12:05"), 2000);
    const Air::Request invitation =
        Air::Request::invitation(QStringLiteral("ab12"), omarKey, QStringLiteral("Book club"),
                                 QStringLiteral("Omar Haddad"), false, QStringLiteral("11:52"), 1000);
    return Air::build({contact(QStringLiteral("f:") + omarKey, QStringLiteral("Omar Haddad"))},
                      {request, invitation}, {}, Air::Filter::All, QString());
}

/**
 * The ground of each card from the top, read down a column just inside the start edge of the
 * cards, where no words stand: a run of the card's colour as high as a card at least.
 */
QVector<QColor> cardGrounds(AirListView& list)
{
    const QImage image = list.viewport()->grab().toImage();
    const QColor sunken = AirStyle::instance().color(AirTokens::Color::Sunken);
    const QColor lit = AirStyle::instance().color(AirTokens::Color::Line);
    const int x = AirTokens::Space::s12 + AirTokens::Space::s4;
    const int cardHeight = AirTokens::Space::s64;
    QVector<QColor> grounds;
    QColor run;
    int length = 0;
    for (int y = 0; y <= image.height(); ++y) {
        const QColor pixel = y < image.height() ? image.pixelColor(x, y) : QColor();
        if (pixel == run) {
            ++length;
            continue;
        }
        if ((run == sunken || run == lit) && length >= cardHeight) {
            grounds.append(run);
        }
        run = pixel;
        length = 1;
    }
    return grounds;
}

/** The families whose glyphs draw text in font, each once, in the order of the runs. */
QStringList drawingFamilies(const QString& text, const QFont& font)
{
    QTextLayout layout(text, font);
    layout.beginLayout();
    QTextLine line = layout.createLine();
    line.setLineWidth(10000);
    layout.endLayout();
    QStringList families;
    for (const QGlyphRun& run : layout.glyphRuns()) {
        // The face of the run: under fontconfig (Linux) the first face of a font names its run with every family the
        // font lists ("IBM Plex Sans,IBM Plex Sans Arabic"), a face of the fallback by its own name.
        const QString family = run.rawFont().familyName().section(QLatin1Char(','), 0, 0);
        if (!families.contains(family)) {
            families.append(family);
        }
    }
    return families;
}

/** Counts the paint events one widget gets while it is installed on it. */
class PaintCount : public QObject
{
public:
    explicit PaintCount(QWidget* watched)
    {
        watched->installEventFilter(this);
    }

    bool eventFilter(QObject* watched, QEvent* event) override
    {
        if (event->type() == QEvent::Paint) {
            ++paints;
        }
        return QObject::eventFilter(watched, event);
    }

    int paints = 0;
};

} // namespace

class TestAirListView : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theCommandLineNeverPressesACard();
    void theKeyboardAnswersACardWithItsButtons();
    void leftAndRightFollowTheReadingDirection();
    void theRequestsFilterKeepsTheCardsFirst();
    void theFocusRingComesBackIntoView();
    void oneCardLightsUpAlone();
    void theKeyInACardKeepsToTheMonoFamily();
    void theTextFamiliesFallBackOnEachOther();
    void aScreenReaderFindsEveryLine();
    void aCardAnswersWithItsButtons();
    void anInvitationOffersJoinWithAPassword();
    void aRowOpensWithItsPressAction();
    void aLineGoneLeavesTheTree();
    void theViewportIsFoundWhateverItIsCalled();
    void aRefreshThatMovesNothingPaintsOnce();
    void aNewReactionIsADiscBeforeTheMentionAndTheCount();
    void languageShots();
    void theNamesAreDrawnInPlexWhateverRanBefore();
    // KHANDAQ (parity CNT-07, 10.12.2026): chats chosen in the list and deleted together.
    void aCtrlClickDoesNotOpenTheChat();
    void aCtrlClickStartsTheChoiceAndAClickGoesOn();
    void aShiftClickChoosesTheRun();
    void aContactWithNoConversationIsNotChosen();
    void escEndsTheChoice();
    void deleteGivesTheChosenInTheOrderOfTheList();
    void aChatGoneLeavesTheChoice();
    void theKeysChooseToo();
    void whileChoosingTheRowsHaveNoActions();
    void aScreenReaderHearsWhatIsChosen();
    void aPressThatChoosesKeepsTheKeysInTheList();
    void homeAndEndGoToTheFirstAndTheLastRow();
    void choiceShots();
    void aPictureLineOpensWithItsGlyph();
};

/**
 * KHANDAQ (follow-ups 09.12): the faces are added before anything is drawn, as the app adds them at its start
 * (AppManager). A face Qt 5.15 resolves on macOS before QFontDatabase::addApplicationFont has added it stays resolved to
 * the system's face after that for as long as Qt's font cache keeps it: the functions that drew the list first left
 * Plex Sans SemiBold drawn in Helvetica Bold in languageShots, which in a run of its own drew Plex.
 */
void TestAirListView::initTestCase()
{
    AirStyle::installFonts();
}

void TestAirListView::theCommandLineNeverPressesACard()
{
    QWidget window;
    window.resize(352, 760);
    auto* const command = new QLineEdit(&window);
    command->setGeometry(0, 0, 352, 40);
    auto* const view = new AirListView(&window);
    view->setGeometry(0, 60, 352, 700);
    AirListView& list = *view;
    command->setFocus();
    window.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy accepted(&list, &AirListView::requestAccepted);
    QSignalSpy declined(&list, &AirListView::requestDeclined);
    QSignalSpy opened(&list, &AirListView::entryActivated);

    // Down and Enter from the command line: the list has no keyboard, so the cursor passes over
    // the cards to the first conversation.
    QVERIFY(!list.hasFocus());
    list.moveCursor(1);
    list.activateCursor();
    QCOMPARE(accepted.count(), 0);
    QCOMPARE(declined.count(), 0);
    QCOMPARE(opened.count(), 1);
    QCOMPARE(opened.first().first().toString(), QStringLiteral("f:") + omarKey);
}

void TestAirListView::theKeyboardAnswersACardWithItsButtons()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy accepted(&list, &AirListView::requestAccepted);
    QSignalSpy declined(&list, &AirListView::requestDeclined);

    // In the list the cursor stops on the newest card, on its first button.
    QTest::keyClick(&list, Qt::Key_Down);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(accepted.count(), 1);
    QCOMPARE(accepted.first().first().toString(), aminaKey);

    // Right reaches Decline; the next card starts again on Join.
    QTest::keyClick(&list, Qt::Key_Right);
    QTest::keyClick(&list, Qt::Key_Space);
    QCOMPARE(declined.count(), 1);
    QCOMPARE(declined.first().first().toString(), aminaKey);

    QTest::keyClick(&list, Qt::Key_Down);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(accepted.count(), 2);
    QCOMPARE(accepted.last().first().toString(),
             Air::Request::invitationId(QStringLiteral("ab12")));
}

void TestAirListView::leftAndRightFollowTheReadingDirection()
{
    AirListView list;
    list.setLayoutDirection(Qt::RightToLeft);
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy accepted(&list, &AirListView::requestAccepted);
    QSignalSpy declined(&list, &AirListView::requestDeclined);

    // Right to left, Decline stands to the left of Accept.
    QTest::keyClick(&list, Qt::Key_Down);
    QTest::keyClick(&list, Qt::Key_Left);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(declined.count(), 1);
    QTest::keyClick(&list, Qt::Key_Right);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(accepted.count(), 1);
}

void TestAirListView::theRequestsFilterKeepsTheCardsFirst()
{
    AirListView list;
    list.resize(352, 300);
    list.show();
    const Air::Request request =
        Air::Request::make(aminaKey, QString(), QStringLiteral("12:05"), 2000);
    // Requests keeps your own requests that wait for a reply too, under the cards.
    QVector<Air::Entry> waiting;
    for (int i = 0; i < 30; ++i) {
        Air::Entry entry = contact(QStringLiteral("f:%1").arg(i), QStringLiteral("Contact %1").arg(i));
        entry.reach = Air::Reach::pending();
        waiting.append(entry);
    }
    list.setSnapshot(Air::build(waiting, {request}, {}, Air::Filter::Requests, QString()), QString());
    list.verticalScrollBar()->setValue(list.verticalScrollBar()->maximum());
    QVERIFY(list.verticalScrollBar()->value() > 0);

    // The filter takes the list back to the card at the top.
    list.highlightRequests();
    QCOMPARE(list.verticalScrollBar()->value(), 0);
}

/**
 * Tab brings the keyboard back to the row it left, which the list may have scrolled away from
 * since: that row comes back into view, so its focus ring is seen.
 */
void TestAirListView::theFocusRingComesBackIntoView()
{
    AirListView list;
    list.resize(352, 240);
    list.show();
    QVector<Air::Entry> many;
    for (int i = 0; i < 30; ++i) {
        many.append(contact(QStringLiteral("f:%1").arg(i), QStringLiteral("Contact %1").arg(i)));
    }
    list.setSnapshot(Air::build(many, {}, {}, Air::Filter::All, QString()), QString());

    // The cursor stands on the first conversation, then the list is scrolled to its end.
    QTest::keyClick(&list, Qt::Key_Down);
    QString cursorId;
    for (const AirListView::SpokenLine& line : list.spokenLines()) {
        if (line.cursor) {
            cursorId = line.id;
        }
    }
    QVERIFY(!cursorId.isEmpty());
    QScrollBar* const bar = list.verticalScrollBar();
    bar->setValue(bar->maximum());
    QVERIFY(bar->value() > list.viewport()->height());

    QFocusEvent tabbedIn(QEvent::FocusIn, Qt::TabFocusReason);
    QApplication::sendEvent(&list, &tabbedIn);
    QVERIFY(bar->value() < list.viewport()->height());
    AirListView::SpokenLine line;
    QVERIFY(list.spokenLine(cursorId, &line));
    QVERIFY(line.cursor);
}

/**
 * Join refused while the inviter is away lights up that invitation alone, where its words say why;
 * the Requests filter lights every card.
 */
void TestAirListView::oneCardLightsUpAlone()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    const QColor sunken = AirStyle::instance().color(AirTokens::Color::Sunken);
    const QColor lit = AirStyle::instance().color(AirTokens::Color::Line);
    // Once the rows have come in.
    QTRY_COMPARE(cardGrounds(list), (QVector<QColor>{sunken, sunken}));

    // Each light waited for, as the rows are above: a loaded run of the release image for Linux read the grounds
    // before the light was drawn.
    list.highlightRequests(Air::Request::invitationId(QStringLiteral("ab12")));
    QTRY_COMPARE(cardGrounds(list), (QVector<QColor>{sunken, lit}));

    list.highlightRequests();
    QTRY_COMPARE(cardGrounds(list), (QVector<QColor>{lit, lit}));
}

void TestAirListView::theKeyInACardKeepsToTheMonoFamily()
{
    // The application font is the body text with its Arabic fallback. The key in a card is a run of
    // a text layout, and a run takes the families of its font before the family.
    const QFont application = QApplication::font();
    QApplication::setFont(AirStyle::instance().font(AirTokens::TextRole::Body));
    QTextCharFormat key;
    key.setFont(AirStyle::instance().font(AirTokens::TextRole::Mono));
    QApplication::setFont(application);
    QCOMPARE(key.fontFamily(), QString::fromLatin1(AirTokens::monoFamily));
#if QT_VERSION >= QT_VERSION_CHECK(5, 13, 0)
    // The list exists from Qt 5.13 on; before it, the family alone decides.
    QCOMPARE(key.fontFamilies().toStringList(),
             QStringList{QString::fromLatin1(AirTokens::monoFamily)});
#endif
}

void TestAirListView::theTextFamiliesFallBackOnEachOther()
{
    // Arabic in the Latin face and Cyrillic in the Arabic face come from the other Plex family.
    const QFont application = QApplication::font();
    AirStyle::installFonts();
    const QString text = QString::fromLatin1(AirTokens::textFamily);
    const QString arabic = QString::fromLatin1(AirTokens::arabicFamily);
    const QString arabicWords = QStringLiteral("مرحبا");
    const QString cyrillicWords = QStringLiteral("Привет");

    // The fonts the client makes, in both reading directions.
    QCOMPARE(drawingFamilies(arabicWords, AirStyle::instance().font(AirTokens::TextRole::Body)),
             QStringList{arabic});
    QGuiApplication::setLayoutDirection(Qt::RightToLeft);
    QCOMPARE(drawingFamilies(cyrillicWords, AirStyle::instance().font(AirTokens::TextRole::Body)),
             QStringList{text});
    QGuiApplication::setLayoutDirection(Qt::LeftToRight);

    // The substitution table, which Qt 5.12 builds go by, gives a font that names one family the
    // same fallback.
    AirStyle::substituteTextFamilies();
    QCOMPARE(drawingFamilies(arabicWords, QFont(text)), QStringList{arabic});
    QCOMPARE(drawingFamilies(cyrillicWords, QFont(arabic)), QStringList{text});
    AirStyle::substituteTextFamilies();
    QCOMPARE(QFont::substitutes(text).size(), 1);
    QVERIFY(QFont::substitutes(text).first().compare(arabic, Qt::CaseInsensitive) == 0);
    QFont::removeSubstitutions(text);
    QFont::removeSubstitutions(arabic);
    QApplication::setFont(application);
}

namespace {
/** The interface of each painted line of the list, in order. */
QVector<QAccessibleInterface*> spokenChildren(AirListView& list)
{
    QVector<QAccessibleInterface*> children;
    QAccessibleInterface* const viewport = QAccessible::queryAccessibleInterface(list.viewport());
    const int lines = list.spokenIds().size();
    for (int i = 0; viewport && i < lines; ++i) {
        children.append(viewport->child(i));
    }
    return children;
}

/** Presses an element as a screen reader does; false when it has nothing to press. */
bool pressAsAScreenReader(QAccessibleInterface* element)
{
    QAccessibleActionInterface* const action = element ? element->actionInterface() : nullptr;
    if (!action) {
        return false;
    }
    action->doAction(QAccessibleActionInterface::pressAction());
    return true;
}

const QString aminaWords = QStringLiteral("Hello, it is Amina from the Thursday circle.");
} // namespace

/**
 * Each heading, card and row is an element of its own with what the phones say for it, in the
 * order the list shows them (iOS AirRowCell and the request card).
 */
void TestAirListView::aScreenReaderFindsEveryLine()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());

    QAccessibleInterface* const viewport = QAccessible::queryAccessibleInterface(list.viewport());
    QVERIFY(viewport);
    QCOMPARE(viewport->role(), QAccessible::List);
    QCOMPARE(viewport->text(QAccessible::Name), QStringLiteral("Chats"));
    QVERIFY(viewport->childCount() >= list.spokenIds().size());

    // The cards stand above the sections without a heading of their own; the conversation comes
    // under the heading of its section, its name first.
    const QStringList said = AirAccessible::spokenTree(list.viewport());
    const QStringList expected{
        QStringLiteral("list\tChats"),
        QStringLiteral("group\tIncoming request, 12:05, ") + aminaWords
            + QStringLiteral(
                ", key 56A1ADE4B65B. You will see the name once you accept the request"),
        QStringLiteral("button\tAccept"),
        QStringLiteral("button\tDecline"),
        QStringLiteral(
            "group\tGroup invitation, 11:52, \u2068Book club\u2069, \u2068Omar Haddad\u2069 invites "
            "you. You can join once \u2068Omar Haddad\u2069 is online."),
        QStringLiteral("button\tJoin"),
        QStringLiteral("button\tDecline"),
        QStringLiteral("button\tJoin with a password"),
        QStringLiteral("text\tOnline now, 1"),
        QStringLiteral("item\t\u2068Omar Haddad\u2069, online"),
    };
    QVERIFY2(said == expected, qPrintable(said.join(QLatin1Char('\n'))));

    // Every child knows its parent and its place.
    const QVector<QAccessibleInterface*> children = spokenChildren(list);
    for (int i = 0; i < children.size(); ++i) {
        QVERIFY(children[i]);
        QVERIFY(children[i]->isValid());
        QCOMPARE(children[i]->parent(), viewport);
        QCOMPARE(viewport->indexOfChild(children[i]), i);
        // Asked twice, a line is the same element: a screen reader keeps its place on it.
        QCOMPARE(viewport->child(i), children[i]);
    }
    // A line is found where it is painted.
    const QRect row = children.last()->rect();
    QVERIFY(!row.isEmpty());
    QCOMPARE(viewport->childAt(row.center().x(), row.center().y()), children.last());
}

void TestAirListView::aCardAnswersWithItsButtons()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy accepted(&list, &AirListView::requestAccepted);
    QSignalSpy declined(&list, &AirListView::requestDeclined);

    const QVector<QAccessibleInterface*> children = spokenChildren(list);
    QVector<QAccessibleInterface*> cards;
    for (QAccessibleInterface* const child : children) {
        if (child->role() == QAccessible::Grouping) {
            cards.append(child);
        }
    }
    QCOMPARE(cards.size(), 2);
    for (QAccessibleInterface* const card : cards) {
        // A card itself is not pressed: its buttons are. KHANDAQ (GRP-10): the invitation, the
        // second card, has Join with a password as well.
        QVERIFY(!card->actionInterface());
        QCOMPARE(card->childCount(), card == cards[1] ? 3 : 2);
        for (int i = 0; i < card->childCount(); ++i) {
            QAccessibleInterface* const button = card->child(i);
            QVERIFY(button);
            QCOMPARE(button->role(), QAccessible::Button);
            QCOMPARE(button->parent(), card);
            QCOMPARE(card->indexOfChild(button), i);
            QVERIFY(card->rect().contains(button->rect()));
            QCOMPARE(card->childAt(button->rect().center().x(), button->rect().center().y()), button);
            QAccessibleActionInterface* const action = button->actionInterface();
            if (!action) {
                QFAIL("A button of a card has nothing to press");
            }
            QCOMPARE(action->actionNames(), QStringList{QAccessibleActionInterface::pressAction()});
        }
    }

    QVERIFY(pressAsAScreenReader(cards[0]->child(0)));
    QCOMPARE(accepted.count(), 1);
    QCOMPARE(accepted.first().first().toString(), aminaKey);
    QVERIFY(pressAsAScreenReader(cards[1]->child(1)));
    QCOMPARE(declined.count(), 1);
    QCOMPARE(declined.first().first().toString(),
             Air::Request::invitationId(QStringLiteral("ab12")));
    QCOMPARE(accepted.count(), 1);
}

/**
 * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9.1): the card of an invitation offers
 * Join with a password under Join and Decline; a click on it, the keyboard after Decline, and a
 * screen reader press it. A request has no such button.
 */
void TestAirListView::anInvitationOffersJoinWithAPassword()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    QVERIFY(QTest::qWaitForWindowExposed(&list));
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy accepted(&list, &AirListView::requestAccepted);
    QSignalSpy declined(&list, &AirListView::requestDeclined);
    QSignalSpy withPassword(&list, &AirListView::requestJoinWithPassword);
    const QString invitationId = Air::Request::invitationId(QStringLiteral("ab12"));

    AirListView::SpokenLine request;
    AirListView::SpokenLine invitation;
    // A line of the list goes by the id of its item (Air::Item::id).
    const QString requestLine = QStringLiteral("request:") + aminaKey;
    const QString invitationLine = QStringLiteral("request:") + invitationId;
    QVERIFY(list.spokenLine(requestLine, &request));
    QVERIFY(list.spokenLine(invitationLine, &invitation));
    QVERIFY(request.passwordName.isEmpty());
    QVERIFY(request.passwordRect.isEmpty());
    QCOMPARE(invitation.passwordName, AirStrings::text(AirStrings::Text::InviteJoinPassword));
    // Under Join and Decline, inside the card, as high as they are.
    QVERIFY(invitation.rect.contains(invitation.passwordRect));
    QVERIFY(invitation.passwordRect.top() > invitation.acceptRect.bottom());
    QCOMPARE(invitation.passwordRect.height(), invitation.acceptRect.height());
    QCOMPARE(invitation.passwordRect.left(), invitation.acceptRect.left());

    QTest::mouseClick(list.viewport(), Qt::LeftButton, Qt::NoModifier,
                      invitation.passwordRect.center());
    QCOMPARE(withPassword.count(), 1);
    QCOMPARE(withPassword.last().first().toString(), invitationId);

    // The keyboard: Right past Decline, then Enter; a request card stops at Decline.
    QTest::keyClick(&list, Qt::Key_Down);
    QTest::keyClick(&list, Qt::Key_Right);
    QTest::keyClick(&list, Qt::Key_Right);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(declined.count(), 1);
    QCOMPARE(declined.last().first().toString(), aminaKey);
    QTest::keyClick(&list, Qt::Key_Down);
    QTest::keyClick(&list, Qt::Key_Right);
    QTest::keyClick(&list, Qt::Key_Right);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(withPassword.count(), 2);
    QTest::keyClick(&list, Qt::Key_Left);
    QTest::keyClick(&list, Qt::Key_Left);
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(accepted.count(), 1);
    QCOMPARE(accepted.last().first().toString(), invitationId);

    list.pressSpoken(invitationLine, AirListView::SpokenPress::Password);
    QCOMPARE(withPassword.count(), 3);
    QCOMPARE(withPassword.last().first().toString(), invitationId);
    list.pressSpoken(requestLine, AirListView::SpokenPress::Password);
    QCOMPARE(withPassword.count(), 3);
}

void TestAirListView::aRowOpensWithItsPressAction()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy opened(&list, &AirListView::entryActivated);

    QAccessibleInterface* const row = spokenChildren(list).last();
    QCOMPARE(row->role(), QAccessible::ListItem);
    QVERIFY(row->state().selectable);
    QVERIFY(!row->state().selected);
    QVERIFY(!row->state().offscreen);

    list.setOpenEntry(QStringLiteral("f:") + omarKey);
    QVERIFY(row->state().selected);

    QVERIFY(pressAsAScreenReader(row));
    QCOMPARE(opened.count(), 1);
    QCOMPARE(opened.first().first().toString(), QStringLiteral("f:") + omarKey);

    // A heading is words alone: nothing to press, nothing to select.
    QAccessibleInterface* heading = nullptr;
    for (QAccessibleInterface* const child : spokenChildren(list)) {
        if (child->role() == QAccessible::StaticText) {
            heading = child;
        }
    }
    QVERIFY(heading);
    QVERIFY(!heading->actionInterface());
    QVERIFY(!heading->state().selectable);
}

void TestAirListView::aLineGoneLeavesTheTree()
{
    AirListView list;
    list.resize(352, 700);
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());
    QSignalSpy accepted(&list, &AirListView::requestAccepted);

    // A screen reader has gone over the whole list once: every element it met is made.
    AirAccessible::spokenTree(list.viewport());
    QAccessibleInterface* const card = spokenChildren(list).first();
    QCOMPARE(card->role(), QAccessible::Grouping);
    const QAccessible::Id cardId = QAccessible::uniqueId(card);
    QAccessibleInterface* const accept = card->child(0);
    const QAccessible::Id acceptId = QAccessible::uniqueId(accept);

    // The request is answered and the list comes again without it.
    const Air::Snapshot without =
        Air::build({contact(QStringLiteral("f:") + omarKey, QStringLiteral("Omar Haddad"))}, {}, {},
                   Air::Filter::All, QString());
    list.setSnapshot(without, QString());
    const QString cardLine = QStringLiteral("request:") + aminaKey;
    QVERIFY(!list.spokenIds().contains(cardLine));
    QVERIFY(!list.hasSpokenLine(cardLine));

    // While the card fades out it is gone for a screen reader already: its button presses nothing.
    QVERIFY(pressAsAScreenReader(accept));
    QCOMPARE(accepted.count(), 0);
    QVERIFY(!accept->isValid());

    // The next look at the list lets the interfaces of the lines that went go too, the buttons of a
    // card with it.
    const QStringList said = AirAccessible::spokenTree(list.viewport());
    QCOMPARE(said, (QStringList{QStringLiteral("list\tChats"), QStringLiteral("text\tOnline now, 1"),
                                QStringLiteral("item\t\u2068Omar Haddad\u2069, online")}));
    QVERIFY(!QAccessible::accessibleInterface(cardId));
    QVERIFY(!QAccessible::accessibleInterface(acceptId));
}

/**
 * A view may put in a viewport of its own, without the object name Qt gives the one it makes:
 * QGraphicsView does, under the transcript. The lines are found all the same.
 */
void TestAirListView::theViewportIsFoundWhateverItIsCalled()
{
    AirListView list;
    list.resize(352, 700);
    QWidget* const viewport = list.viewport();
    viewport->setObjectName(QString());
    list.show();
    list.setSnapshot(cardsOverAConversation(), QString());

    QAccessibleInterface* const found = QAccessible::queryAccessibleInterface(viewport);
    QVERIFY(found);
    QCOMPARE(found->role(), QAccessible::List);
    QCOMPARE(found->childCount() >= list.spokenIds().size(), true);
    QVERIFY(AirAccessible::spokenTree(&list).contains(QStringLiteral("item\t\u2068Omar Haddad\u2069, online")));

    // A widget that is no viewport of the list is left to Qt.
    QWidget other(&list);
    QAccessibleInterface* const plain = QAccessible::queryAccessibleInterface(&other);
    QVERIFY(plain);
    QVERIFY(plain->role() != QAccessible::List);
}

/**
 * The list refreshes every half minute to keep times like "3 h ago" true. When that moves no row,
 * nothing slides: the list paints once, where it painted a frame every 16 ms for the whole slide.
 */
void TestAirListView::aRefreshThatMovesNothingPaintsOnce()
{
    if (AirStyle::instance().reducedMotion()) {
        QSKIP("Reduce motion is on: rows never slide, so no refresh starts frames either way");
    }
    AirListView list;
    list.resize(352, 700);
    list.show();
    QVERIFY(QTest::qWaitForWindowExposed(&list));
    list.setSnapshot(cardsOverAConversation(), QString());
    // The first rows come in one after another; the reveal and the stagger are over long before.
    QTest::qWait(1500);

    PaintCount count(list.viewport());
    list.setSnapshot(cardsOverAConversation(), QString());
    QTest::qWait(AirStyle::instance().duration(AirTokens::Motion::layout) + 200);
    QVERIFY2(count.paints <= 2, qPrintable(QStringLiteral("%1 paints").arg(count.paints)));
}

/**
 * KHANDAQ (task 19 B, 03.12.2026): a chat with new reactions to our messages wears a disc in the tint
 * of our bubbles (DESIGN-chatlist-badges.md §3), before its @ and its unread count from the start
 * edge, at the end of the row in either direction; a chat without any wears none.
 */
void TestAirListView::aNewReactionIsADiscBeforeTheMentionAndTheCount()
{
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        AirListView list;
        list.setLayoutDirection(direction);
        list.resize(352, 400);
        list.show();
        QVERIFY(QTest::qWaitForWindowExposed(&list));
        Air::Entry marked = contact(QStringLiteral("f:") + aminaKey, QStringLiteral("Amina"));
        marked.preview = QStringLiteral("See you at six");
        marked.reactionCount = 2;
        marked.reactionEmoji = QStringLiteral("❤️");
        marked.mentionCount = 1;
        marked.mentioned = true;
        marked.unreadCount = 3;
        marked.activity = 2000;
        Air::Entry plain = contact(QStringLiteral("f:") + omarKey, QStringLiteral("Omar Haddad"));
        plain.preview = QStringLiteral("Fine");
        plain.unreadCount = 3;
        plain.activity = 1000;
        list.setSnapshot(Air::build({marked, plain}, {}, {}, Air::Filter::All, QString()),
                         QString());
        QTest::qWait(1500);

        const QImage image = list.viewport()->grab().toImage();
        const QColor disc = AirStyle::instance().color(AirTokens::Color::BubbleOwn);
        const QColor ink = AirStyle::instance().color(AirTokens::Color::Ink);
        int discPixels = 0;
        int left = image.width();
        int right = -1;
        int top = image.height();
        int bottom = -1;
        for (int y = 0; y < image.height(); ++y) {
            for (int x = 0; x < image.width(); ++x) {
                if (image.pixelColor(x, y) == disc) {
                    ++discPixels;
                    left = std::min(left, x);
                    right = std::max(right, x);
                    top = std::min(top, y);
                    bottom = std::max(bottom, y);
                }
            }
        }
        const QString where = direction == Qt::LeftToRight ? QStringLiteral("left to right")
                                                           : QStringLiteral("right to left");
        QVERIFY2(discPixels > 40, qPrintable(where));
        // One disc of a badge's size, in the first row only.
        QVERIFY2(right - left < AirTokens::Size::badge + 2, qPrintable(where));
        QVERIFY2(bottom - top < AirTokens::Size::badge + 2, qPrintable(where));
        // At the end of the row, with the @ and the count after it towards the end edge.
        int inkAfter = 0;
        for (int y = top; y <= bottom; ++y) {
            for (int x = 0; x < image.width(); ++x) {
                const bool after = direction == Qt::LeftToRight ? x > right : x < left;
                if (after && image.pixelColor(x, y) == ink) {
                    ++inkAfter;
                }
            }
        }
        if (direction == Qt::LeftToRight) {
            QVERIFY2(left > image.width() / 2, qPrintable(where));
        } else {
            QVERIFY2(right < image.width() / 2, qPrintable(where));
        }
        QVERIFY2(inkAfter > 40, qPrintable(where));
    }
}

/**
 * KHANDAQ (task 25, batch 0): the chat list in a language, light, its people writing in its script,
 * the times in its digits, mirrored when it is written right to left, drawn offscreen for the shots
 * of a batch of languages (docs/APP-LANGUAGES.md, 6). KHANDAQ_LANGUAGE_SHOTS names a folder, KHANDAQ_SHOT_LANGUAGES the
 * languages, separated by commas (ar, fa and hi when it names none).
 */
void TestAirListView::languageShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_LANGUAGE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_LANGUAGE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    Q_INIT_RESOURCE(translations);
    AirStyle::installFonts();
    const QString named = qEnvironmentVariable("KHANDAQ_SHOT_LANGUAGES");
    const QStringList languages =
        (named.isEmpty() ? QStringLiteral("ar,fa,hi") : named).split(QLatin1Char(','));
    for (const QString& language : languages) {
        Translator::translate(language);
        // What people wrote, in the script of the language.
        QStringList people{QStringLiteral("Maryam Rahimi"), QStringLiteral("Omar Haddad"),
                           QStringLiteral("Quran circle"), QStringLiteral("See you at five")};
        if (language == QLatin1String("ar")) {
            people = QStringList{QStringLiteral("مريم رحيمي"), QStringLiteral("عمر حداد"),
                      QStringLiteral("حلقة القرآن"), QStringLiteral("أراك عند الخامسة")};
        } else if (language == QLatin1String("fa")) {
            people = QStringList{QStringLiteral("مریم رحیمی"), QStringLiteral("علی حدادی"),
                      QStringLiteral("کلاس قرآن"), QStringLiteral("ساعت پنج می‌بینمت")};
        } else if (language == QLatin1String("hi")) {
            people = QStringList{QStringLiteral("प्रिया शर्मा"), QStringLiteral("राहुल वर्मा"),
                      QStringLiteral("पुस्तक क्लब"), QStringLiteral("पाँच बजे मिलते हैं")};
        }
        const QLocale locale = Translator::locale();
        Air::Entry first = contact(QStringLiteral("f:") + aminaKey, people.at(0));
        first.preview = people.at(3);
        first.timeText = AirStrings::localDigits(QStringLiteral("18:05"), locale);
        first.unreadCount = 3;
        first.activity = 3000;
        // A contact with no name: its label, the mark of its key as the list shows it.
        Air::Entry second = contact(
            QStringLiteral("f:") + omarKey,
            Names::shownKeyMark(Names::fallbackLabel(omarKey, Names::Role::Contact)));
        second.preview = AirStrings::text(AirStrings::Text::NotifyPhoto);
        second.timeText = AirStrings::localDigits(QStringLiteral("12:40"), locale);
        second.activity = 2000;
        Air::Entry group = contact(QStringLiteral("g:ab12"), people.at(2));
        group.kind = Air::EntryKind::Group;
        group.reach = Air::Reach::group(12);
        group.preview = people.at(3);
        group.timeText = AirStrings::localDigits(QStringLiteral("9:15"), locale);
        group.unreadCount = 128;
        group.activity = 1000;
        AirListView list;
        list.setLayoutDirection(QGuiApplication::layoutDirection());
        list.resize(380, 420);
        list.show();
        QVERIFY(QTest::qWaitForWindowExposed(&list));
        list.setSnapshot(Air::build({first, second, group}, {}, {}, Air::Filter::All, QString()),
                         QString());
        QTest::qWait(1500);
        const QString name = QStringLiteral("chat-list-%1.png").arg(language);
        QVERIFY2(list.grab().save(QDir(folder).filePath(name)), qPrintable(name));

        // The values of a right-to-left line: the gain's tool tip of Settings, Calls, with the levels
        // as plain text and as values, and the label of a member as written and as shown.
        QWidget values;
        values.setLayoutDirection(QGuiApplication::layoutDirection());
        auto* const lines = new QVBoxLayout(&values);
        const QString gain = QCoreApplication::translate(
            "AVForm", "Use slider to set the gain of your input device ranging from %1 to %2.");
        const QString member = Names::fallbackLabel(omarKey, Names::Role::Member);
        for (const QString& line :
             {gain.arg(QStringLiteral("-30dB"), QStringLiteral("+30dB")),
              gain.arg(AirStrings::decibelText(-30), AirStrings::decibelText(30)), member,
              Names::shownKeyMark(member)}) {
            auto* const label = new QLabel(line, &values);
            label->setFont(AirStyle::instance().font(AirTokens::TextRole::Body));
            lines->addWidget(label);
        }
        values.resize(520, 160);
        values.show();
        QVERIFY(QTest::qWaitForWindowExposed(&values));
        const QString valuesName = QStringLiteral("values-%1.png").arg(language);
        QVERIFY2(values.grab().save(QDir(folder).filePath(valuesName)), qPrintable(valuesName));
    }
    Translator::translate(QStringLiteral("en"));
}

/**
 * KHANDAQ (follow-ups 09.12): the names of the list, Latin in Plex Sans SemiBold, are drawn in Plex after every other
 * function of the run has drawn the list; the pictures of languageShots draw what the app draws.
 */
void TestAirListView::theNamesAreDrawnInPlexWhateverRanBefore()
{
    QFont names = AirStyle::instance().font(AirTokens::TextRole::Body);
    names.setWeight(QFont::DemiBold);
    QCOMPARE(drawingFamilies(QStringLiteral("Quran circle"), names),
             QStringList{QString::fromLatin1(AirTokens::textFamily)});
    QCOMPARE(QFontInfo(names).family(), QString::fromLatin1(AirTokens::textFamily));
}

namespace {
const QString zaidKey =
    QStringLiteral("0D7BAA1749F74E7A0D7BAA1749F74E7A0D7BAA1749F74E7A0D7BAA1749F74E7A");
const QString amina = QStringLiteral("f:") + aminaKey;
const QString omar = QStringLiteral("f:") + omarKey;
const QString book = QStringLiteral("c:ab12");
const QString zaid = QStringLiteral("f:") + zaidKey;
const QString saved = QStringLiteral("saved");

/**
 * Saved Messages, two conversations, a group and a contact with no conversation, the newest first;
 * gone names the rows left out, as after a delete.
 */
Air::Snapshot chatsToChoose(const QStringList& gone = {})
{
    Air::Entry notes = contact(saved, QStringLiteral("Saved Messages"));
    notes.kind = Air::EntryKind::Saved;
    notes.reach = Air::Reach::local();
    notes.pinned = true;
    notes.activity = 4000;
    Air::Entry first = contact(amina, QStringLiteral("Amina Yusuf"));
    first.activity = 3000;
    first.preview = QStringLiteral("See you at five");
    Air::Entry group = contact(book, QStringLiteral("Book club"));
    group.kind = Air::EntryKind::Group;
    group.reach = Air::Reach::group(3);
    group.activity = 2000;
    group.preview = QStringLiteral("Chapter four tonight");
    Air::Entry second = contact(omar, QStringLiteral("Omar Haddad"));
    second.activity = 1000;
    second.preview = QStringLiteral("Thank you");
    Air::Entry none = contact(zaid, QStringLiteral("Zaid Karimi"));
    none.kind = Air::EntryKind::Contact;
    none.activity = 0;
    QVector<Air::Entry> entries;
    for (const Air::Entry& entry : {notes, first, group, second, none}) {
        if (!gone.contains(entry.id)) {
            entries.append(entry);
        }
    }
    return Air::build(entries, {}, {}, Air::Filter::All, QString());
}

/** A click on the row of entryId where it stands, with the keys held. */
void clickRow(AirListView& list, const QString& entryId,
              Qt::KeyboardModifiers modifiers = Qt::NoModifier)
{
    AirListView::SpokenLine line;
    QVERIFY2(list.spokenLine(QStringLiteral("entry:") + entryId, &line), qPrintable(entryId));
    QTest::mouseClick(list.viewport(), Qt::LeftButton, modifiers, line.rect.center());
}

/** The ids given, in the order the list shows their rows. */
QStringList inListOrder(const AirListView& list, const QStringList& entryIds)
{
    QStringList ordered;
    for (const QString& id : list.spokenIds()) {
        const QString entryId = id.mid(QStringLiteral("entry:").size());
        if (id.startsWith(QStringLiteral("entry:")) && entryIds.contains(entryId)) {
            ordered.append(entryId);
        }
    }
    return ordered;
}

QWidget* choiceHeadOf(AirListView& list)
{
    return list.findChild<QWidget*>(QStringLiteral("chatChoiceHead"));
}

QString choiceCountOf(AirListView& list)
{
    auto* const label = list.findChild<QLabel*>(QStringLiteral("chatChoiceCount"));
    return label ? label->text() : QString();
}
} // namespace

/** On master a Ctrl-click (a Cmd-click on a Mac) and a Shift-click opened the chat, as a plain click does. */
void TestAirListView::aCtrlClickDoesNotOpenTheChat()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    QSignalSpy opened(&list, &AirListView::entryActivated);
    // A plain click opens.
    clickRow(list, omar);
    QCOMPARE(opened.count(), 1);
    QCOMPARE(opened.first().first().toString(), omar);
    // With Ctrl or Shift held it chooses.
    clickRow(list, amina, Qt::ControlModifier);
    clickRow(list, book, Qt::ShiftModifier);
    QCOMPARE(opened.count(), 1);
}

void TestAirListView::aCtrlClickStartsTheChoiceAndAClickGoesOn()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    QSignalSpy opened(&list, &AirListView::entryActivated);
    QSignalSpy changed(&list, &AirListView::choiceChanged);
    QVERIFY(!list.isChoosing());
    QVERIFY(!choiceHeadOf(list)->isVisible());

    clickRow(list, omar, Qt::ControlModifier);
    QVERIFY(list.isChoosing());
    QCOMPARE(list.chosenEntries(), QStringList{omar});
    QVERIFY(choiceHeadOf(list)->isVisible());
    QCOMPARE(choiceCountOf(list), QStringLiteral("Selected: 1"));
    // The rows stand under the head, not behind it.
    QCOMPARE(list.viewport()->geometry().top(), choiceHeadOf(list)->geometry().bottom() + 1);

    // While choosing, a plain click chooses too, and the chosen come in the order of the list.
    clickRow(list, amina);
    QCOMPARE(list.chosenEntries(), inListOrder(list, {amina, omar}));
    QCOMPARE(choiceCountOf(list), QStringLiteral("Selected: 2"));
    // Ctrl-click and a click take one away again.
    clickRow(list, omar, Qt::ControlModifier);
    QCOMPARE(list.chosenEntries(), QStringList{amina});
    // The last one taken away ends the choice, as with messages.
    clickRow(list, amina);
    QVERIFY(!list.isChoosing());
    QVERIFY(!choiceHeadOf(list)->isVisible());
    QCOMPARE(list.viewport()->geometry().top(), 0);
    QCOMPARE(opened.count(), 0);
    QCOMPARE(changed.count(), 4);
}

void TestAirListView::aShiftClickChoosesTheRun()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    const QStringList order = inListOrder(list, {amina, book, omar});
    QCOMPARE(order.size(), 3);
    // Saved Messages stands first, pinned, and the contact with no conversation last.
    QCOMPARE(inListOrder(list, {saved, amina, zaid}), (QStringList{saved, amina, zaid}));

    // With nothing chosen, Shift-click takes its own row.
    clickRow(list, order.first(), Qt::ShiftModifier);
    QCOMPARE(list.chosenEntries(), QStringList{order.first()});
    // Then the run to the row clicked, every chat between them included.
    clickRow(list, order.last(), Qt::ShiftModifier);
    QCOMPARE(list.chosenEntries(), order);
}

/**
 * Saved Messages, a person's conversation and a group are chosen (MESSAGE-MENU.md 5.1: their menu has
 * Select); a contact with no conversation is not.
 */
void TestAirListView::aContactWithNoConversationIsNotChosen()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    QSignalSpy opened(&list, &AirListView::entryActivated);
    QVERIFY(list.canChoose(amina));
    QVERIFY(list.canChoose(book));
    QVERIFY(list.canChoose(saved));
    QVERIFY(!list.canChoose(zaid));
    QVERIFY(!list.canChoose(QStringLiteral("f:gone")));

    // Select on the contact starts nothing; a Ctrl-click opens it as a click does.
    list.startChoice(zaid);
    QVERIFY(!list.isChoosing());
    clickRow(list, zaid, Qt::ControlModifier);
    QVERIFY(!list.isChoosing());
    QCOMPARE(opened.count(), 1);

    // While choosing, a click on it does nothing at all; Saved Messages is taken in.
    list.startChoice(book);
    QVERIFY(list.isChoosing());
    clickRow(list, zaid);
    clickRow(list, zaid, Qt::ControlModifier);
    clickRow(list, zaid, Qt::ShiftModifier);
    QCOMPARE(list.chosenEntries(), QStringList{book});
    clickRow(list, saved);
    QCOMPARE(list.chosenEntries(), inListOrder(list, {saved, book}));
    QCOMPARE(opened.count(), 1);
}

void TestAirListView::escEndsTheChoice()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    QVERIFY(QTest::qWaitForWindowExposed(&list));
    list.setSnapshot(chatsToChoose(), QString());
    list.startChoice(book);
    QVERIFY(list.isChoosing());
    // Select takes the keys to the list, wherever they were.
    QTRY_VERIFY(list.hasFocus());
    QTest::keyClick(&list, Qt::Key_Escape);
    QVERIFY(!list.isChoosing());
    QVERIFY(!choiceHeadOf(list)->isVisible());
    // Esc with nothing chosen is the list's as before.
    QTest::keyClick(&list, Qt::Key_Escape);
    QVERIFY(!list.isChoosing());
}

void TestAirListView::deleteGivesTheChosenInTheOrderOfTheList()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    QSignalSpy asked(&list, &AirListView::deleteChosenRequested);
    list.startChoice(omar);
    clickRow(list, book, Qt::ControlModifier);
    clickRow(list, amina, Qt::ControlModifier);
    const QStringList expected = inListOrder(list, {amina, book, omar});

    auto* const deleteButton = list.findChild<QAbstractButton*>(QStringLiteral("chatChoiceDelete"));
    QVERIFY(deleteButton);
    QCOMPARE(deleteButton->text(), QStringLiteral("Delete"));
    deleteButton->click();
    QCOMPARE(asked.count(), 1);
    QCOMPARE(asked.last().first().toStringList(), expected);
    // The question is the receiver's: the choice stays until it says so.
    QVERIFY(list.isChoosing());

    // The Delete key asks the same.
    list.setFocus();
    QTest::keyClick(&list, Qt::Key_Delete);
    QCOMPARE(asked.count(), 2);
    QCOMPARE(asked.last().first().toStringList(), expected);

    auto* const cancel = list.findChild<QAbstractButton*>(QStringLiteral("chatChoiceCancel"));
    QVERIFY(cancel);
    QCOMPARE(cancel->text(), QStringLiteral("Cancel"));
    cancel->click();
    QVERIFY(!list.isChoosing());
    QCOMPARE(asked.count(), 2);
}

void TestAirListView::aChatGoneLeavesTheChoice()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    list.startChoice(amina);
    clickRow(list, omar);
    QCOMPARE(list.chosenEntries().size(), 2);

    // Omar's chat went (deleted, or out of a filter): the count says one.
    list.setSnapshot(chatsToChoose({omar}), QString());
    QCOMPARE(list.chosenEntries(), QStringList{amina});
    QCOMPARE(choiceCountOf(list), QStringLiteral("Selected: 1"));
    // Amina's became a contact with no conversation: nothing is left to choose.
    Air::Snapshot cleared = chatsToChoose({omar});
    for (Air::Section& section : cleared.sections) {
        for (Air::Item& item : section.items) {
            if (item.type == Air::Item::Type::Entry && item.entry.id == amina) {
                item.entry.kind = Air::EntryKind::Contact;
            }
        }
    }
    list.setSnapshot(cleared, QString());
    QVERIFY(!list.isChoosing());
    QVERIFY(!choiceHeadOf(list)->isVisible());
}

void TestAirListView::theKeysChooseToo()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    QVERIFY(QTest::qWaitForWindowExposed(&list));
    list.setSnapshot(chatsToChoose(), QString());
    QSignalSpy opened(&list, &AirListView::entryActivated);
    const QStringList order = inListOrder(list, {amina, book, omar});
    list.setFocus(Qt::TabFocusReason);
    // The cursor on the first chat that can be chosen.
    const auto cursorOn = [&list](const QString& entryId) {
        AirListView::SpokenLine line;
        return list.spokenLine(QStringLiteral("entry:") + entryId, &line) && line.cursor;
    };
    for (int step = 0; step < 6 && !cursorOn(order.first()); ++step) {
        QTest::keyClick(&list, Qt::Key_Down);
    }
    QVERIFY(cursorOn(order.first()));
    // Shift with Down takes in the row it leaves and the one it comes to.
    QTest::keyClick(&list, Qt::Key_Down, Qt::ShiftModifier);
    QCOMPARE(list.chosenEntries(), order.mid(0, 2));
    QTest::keyClick(&list, Qt::Key_Down, Qt::ShiftModifier);
    QCOMPARE(list.chosenEntries(), order);
    // Space takes the row under the cursor away, Enter back in; neither opens it.
    QTest::keyClick(&list, Qt::Key_Space);
    QCOMPARE(list.chosenEntries(), order.mid(0, 2));
    QTest::keyClick(&list, Qt::Key_Return);
    QCOMPARE(list.chosenEntries(), order);
    QCOMPARE(opened.count(), 0);
}

void TestAirListView::whileChoosingTheRowsHaveNoActions()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    QSignalSpy menus(&list, &AirListView::entryMenuRequested);
    QSignalSpy stars(&list, &AirListView::favoriteToggled);
    list.startChoice(amina);

    // Where the star and the menu of a row stand at rest, a click chooses the row.
    AirListView::SpokenLine line;
    QVERIFY(list.spokenLine(QStringLiteral("entry:") + omar, &line));
    const QPoint menuSpot(line.rect.right() - AirTokens::Space::s12 - AirTokens::Size::controlSmall / 2,
                          line.rect.center().y());
    QTest::mouseMove(list.viewport(), menuSpot);
    QTest::mouseClick(list.viewport(), Qt::LeftButton, Qt::NoModifier, menuSpot);
    QCOMPARE(list.chosenEntries(), inListOrder(list, {amina, omar}));
    QCOMPARE(menus.count(), 0);
    QCOMPARE(stars.count(), 0);
    // Nor a menu by the right button.
    QContextMenuEvent menu(QContextMenuEvent::Mouse, line.rect.center(),
                           list.viewport()->mapToGlobal(line.rect.center()));
    QApplication::sendEvent(list.viewport(), &menu);
    QCOMPARE(menus.count(), 0);
}

void TestAirListView::aScreenReaderHearsWhatIsChosen()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    list.setSnapshot(chatsToChoose(), QString());
    const QStringList ids = list.spokenIds();
    const QVector<QAccessibleInterface*> children = spokenChildren(list);
    QAccessibleInterface* const bookRow = children.at(ids.indexOf(QStringLiteral("entry:") + book));
    QAccessibleInterface* const savedRow = children.at(ids.indexOf(QStringLiteral("entry:") + saved));
    QAccessibleInterface* const zaidRow = children.at(ids.indexOf(QStringLiteral("entry:") + zaid));
    QVERIFY(!bookRow->state().checkable);

    list.startChoice(amina);
    QVERIFY(bookRow->state().checkable);
    QVERIFY(!bookRow->state().checked);
    QVERIFY(savedRow->state().checkable);
    QVERIFY(!zaidRow->state().checkable);
    // Pressed as a screen reader presses, a row is chosen, not opened.
    QSignalSpy opened(&list, &AirListView::entryActivated);
    QVERIFY(pressAsAScreenReader(bookRow));
    QVERIFY(bookRow->state().checked);
    QCOMPARE(opened.count(), 0);
}

namespace {
/** Counts the presses of the mouse that reach a widget, as the window counts those it takes. */
class PressCount : public QWidget
{
public:
    int presses = 0;

protected:
    void mousePressEvent(QMouseEvent* event) override
    {
        ++presses;
        QWidget::mousePressEvent(event);
    }
};
} // namespace

/**
 * A press that is not taken goes on to the window, which gives the keys to the message field
 * (Widget::event): a press that chooses is taken, so Esc, Delete and Space reach the list; a press
 * that opens a chat still goes on, as before.
 */
void TestAirListView::aPressThatChoosesKeepsTheKeysInTheList()
{
    PressCount window;
    auto* const lines = new QVBoxLayout(&window);
    auto* const field = new QLineEdit(&window);
    auto* const list = new AirListView(&window);
    lines->addWidget(field);
    lines->addWidget(list, 1);
    window.resize(352, 640);
    window.show();
    QVERIFY(QTest::qWaitForWindowExposed(&window));
    list->setSnapshot(chatsToChoose(), QString());

    clickRow(*list, omar);
    QCOMPARE(window.presses, 1);
    clickRow(*list, amina, Qt::ControlModifier);
    clickRow(*list, book, Qt::ShiftModifier);
    clickRow(*list, omar);
    QCOMPARE(window.presses, 1);
    QCOMPARE(list->chosenEntries().size(), 3);

    // Select from the menu of a row, the keys being in another field: they come to the list.
    list->endChoice();
    field->setFocus();
    QTRY_VERIFY(field->hasFocus());
    list->startChoice(book);
    QTRY_VERIFY(list->hasFocus());
    QTest::keyClick(list, Qt::Key_Escape);
    QVERIFY(!list->isChoosing());
}

/** Home and End take the cursor to the first and the last row, whatever conversation is open. */
void TestAirListView::homeAndEndGoToTheFirstAndTheLastRow()
{
    AirListView list;
    list.resize(352, 600);
    list.show();
    QVERIFY(QTest::qWaitForWindowExposed(&list));
    list.setSnapshot(chatsToChoose(), QString());
    list.setOpenEntry(book);
    list.setFocus(Qt::TabFocusReason);
    const auto cursorOn = [&list](const QString& entryId) {
        AirListView::SpokenLine line;
        return list.spokenLine(QStringLiteral("entry:") + entryId, &line) && line.cursor;
    };
    const QStringList rows = inListOrder(list, {saved, amina, book, omar, zaid});
    QCOMPARE(rows.size(), 5);
    QTest::keyClick(&list, Qt::Key_Home);
    QVERIFY(cursorOn(rows.first()));
    QTest::keyClick(&list, Qt::Key_End);
    QVERIFY(cursorOn(rows.last()));
    QTest::keyClick(&list, Qt::Key_Home);
    QVERIFY(cursorOn(rows.first()));
    // From there the arrows go on from the cursor.
    QTest::keyClick(&list, Qt::Key_Down);
    QVERIFY(cursorOn(rows.at(1)));
}

/**
 * The list while chats are chosen, for the shots of CNT-07: English and Arabic, light.
 * KHANDAQ_CHOICE_SHOTS names a folder; skipped without it.
 */
void TestAirListView::choiceShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_CHOICE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_CHOICE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    Q_INIT_RESOURCE(translations);
    for (const QString& language : {QStringLiteral("en"), QStringLiteral("ar")}) {
        Translator::translate(language);
        AirListView list;
        list.setLayoutDirection(QGuiApplication::layoutDirection());
        list.resize(380, 480);
        list.show();
        QVERIFY(QTest::qWaitForWindowExposed(&list));
        list.setSnapshot(chatsToChoose(), QString());
        list.setOpenEntry(omar);
        QTest::qWait(900);
        QVERIFY(list.grab().save(QDir(folder).filePath(QStringLiteral("list-%1-rest.png").arg(language))));
        clickRow(list, amina, Qt::ControlModifier);
        clickRow(list, book, Qt::ControlModifier);
        QTest::qWait(600);
        QVERIFY(list.grab().save(QDir(folder).filePath(QStringLiteral("list-%1-chosen.png").arg(language))));
    }
    Translator::translate(QStringLiteral("en"));
}

namespace {
/**
 * KHANDAQ (inbox #256): the columns in which row is drawn otherwise than other, a row of the same
 * size, by their distance from the edge the interface starts at, in order.
 */
QVector<int> columnsApart(const QImage& image, const QRect& row, const QRect& other,
                          Qt::LayoutDirection direction)
{
    QVector<int> columns;
    for (int dx = 0; dx < row.width(); ++dx) {
        for (int dy = 0; dy < row.height(); ++dy) {
            if (image.pixel(row.left() + dx, row.top() + dy)
                != image.pixel(other.left() + dx, other.top() + dy)) {
                columns.append(direction == Qt::LeftToRight ? dx : row.width() - 1 - dx);
                break;
            }
        }
    }
    std::sort(columns.begin(), columns.end());
    return columns;
}

/** How many of columns stand from from on, before to. */
int columnsIn(const QVector<int>& columns, int from, int to)
{
    return static_cast<int>(std::count_if(columns.cbegin(), columns.cend(),
                                          [from, to](int column) {
                                              return column >= from && column < to;
                                          }));
}
} // namespace

/**
 * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): the line of a picture opens with its glyph
 * and a space, as its words read: before them, in a group after the member's name and its colon;
 * words too long for the row are cut at their end, never the glyph. In both directions of the
 * interface, and with words that read the other way round.
 */
void TestAirListView::aPictureLineOpensWithItsGlyph()
{
    const QString key =
        QStringLiteral("6A1F0B33E1D3C4B5A69788796A5B4C3D2E1F00112233445566778899AABBCCDD");
    struct Pass
    {
        Qt::LayoutDirection direction;
        /** The words read the way the interface does. */
        bool sameWay;
        QString words;
        QString member;
    };
    // "Fine" and "Hello", and a member named "Guest", in Latin letters and in Arabic.
    const QVector<Pass> passes{
        {Qt::LeftToRight, true, QStringLiteral("Fine"), QStringLiteral("Guest")},
        {Qt::RightToLeft, true, QStringLiteral("\u0645\u0631\u062d\u0628\u0627"),
         QStringLiteral("\u0636\u064a\u0641")},
        {Qt::RightToLeft, false, QStringLiteral("Fine"), QStringLiteral("Guest")},
    };
    const int side = AirTokens::Size::iconSmall;
    for (const Pass& pass : passes) {
        // The member's name and its colon alone, held in the direction of the words by a mark
        // of direction, which draws nothing, as the line with the words draws them.
        const QString name = AirStrings::groupRowWords(QString(), pass.member, key)
                             + (pass.words.isRightToLeft() ? QStringLiteral("\u200f")
                                                           : QStringLiteral("\u200e"));
        const QString named = AirStrings::groupRowWords(pass.words, pass.member, key);
        const QString longWords = (pass.words + QLatin1Char(' ')).repeated(60);
        struct Line
        {
            QString preview;
            bool withGlyph;
            int glyphAt;
        };
        // Nothing; the words; the glyph and the words; a member's name alone, with the words,
        // with the glyph and the words; long words with the glyph and without.
        const QVector<Line> drawn{
            {QString(), false, 0},
            {pass.words, false, 0},
            {pass.words, true, 0},
            {name, false, 0},
            {named, false, 0},
            {named, true, named.size() - pass.words.size()},
            {longWords, true, 0},
            {longWords, false, 0},
        };
        AirListView list;
        list.setLayoutDirection(pass.direction);
        list.resize(352, 760);
        list.show();
        QVERIFY(QTest::qWaitForWindowExposed(&list));
        QVector<Air::Entry> entries;
        for (int at = 0; at < drawn.size(); ++at) {
            Air::Entry entry = contact(QStringLiteral("f:%1").arg(at), QStringLiteral("Guest"));
            entry.preview = drawn.at(at).preview;
            entry.previewGlyph = drawn.at(at).withGlyph ? QStringLiteral("image") : QString();
            entry.glyphAt = drawn.at(at).glyphAt;
            entry.activity = 1000 * (drawn.size() - at);
            entries.append(entry);
        }
        list.setSnapshot(Air::build(entries, {}, {}, Air::Filter::All, QString()), QString());
        QTest::qWait(1500);

        const QImage image = list.viewport()->grab().toImage();
        QVector<QRect> rows;
        for (int at = 0; at < drawn.size(); ++at) {
            const QString lineId = QStringLiteral("entry:f:%1").arg(at);
            AirListView::SpokenLine line;
            QVERIFY2(list.spokenLine(lineId, &line), qPrintable(lineId));
            QVERIFY(image.rect().contains(line.rect));
            QCOMPARE(line.rect.size(), rows.isEmpty() ? line.rect.size() : rows.first().size());
            rows.append(line.rect);
        }
        const auto apart = [&](int at, int other) {
            return columnsApart(image, rows.at(at), rows.at(other), pass.direction);
        };
        const QString where = QStringLiteral("%1, the words %2 the interface")
                                  .arg(pass.direction == Qt::LeftToRight
                                           ? QStringLiteral("left to right")
                                           : QStringLiteral("right to left"),
                                       pass.sameWay ? QStringLiteral("reading as")
                                                    : QStringLiteral("reading against"));
        const QVector<int> wordsInk = apart(1, 0);
        const QVector<int> glyphInk = apart(2, 0);
        QVERIFY2(!wordsInk.isEmpty() && !glyphInk.isEmpty(), qPrintable(where));
        if (!pass.sameWay) {
            // The words stay at the start of the line; the glyph stands before them as they read,
            // past their far end, a space between.
            QVERIFY2(qAbs(glyphInk.first() - wordsInk.first()) <= 1, qPrintable(where));
            const int beyond = glyphInk.last() - wordsInk.last();
            QVERIFY2(beyond > 2 && beyond <= side + 12, qPrintable(where));
            QVERIFY2(columnsIn(apart(2, 1), 0, wordsInk.last() + 3) == 0, qPrintable(where));
            continue;
        }
        // The words moved towards the end by the glyph and a space; the glyph stands where they
        // began, nothing between it and them.
        const int moved = glyphInk.last() - wordsInk.last();
        QVERIFY2(moved > side && moved <= side + 12, qPrintable(where));
        QVERIFY2(columnsIn(glyphInk, wordsInk.first() - 2, wordsInk.first() + side - 2) >= 6,
                 qPrintable(where));
        QVERIFY2(columnsIn(glyphInk, wordsInk.first() + side, wordsInk.first() + moved - 1) == 0,
                 qPrintable(where));
        // In a group after the name and its colon, a space between them.
        const int nameEnd = apart(3, 0).isEmpty() ? -1 : apart(3, 0).last();
        const QVector<int> withName = apart(5, 0);
        QVERIFY2(nameEnd > 0 && !withName.isEmpty(), qPrintable(where));
        QVERIFY2(qAbs(withName.last() - apart(4, 0).last() - moved) <= 1, qPrintable(where));
        QVERIFY2(columnsIn(withName, nameEnd + 2, nameEnd + 4) == 0, qPrintable(where));
        QVERIFY2(columnsIn(withName, nameEnd + 3, nameEnd + 3 + side) >= 6, qPrintable(where));
        // Words too long for the row are cut at their end: the glyph and the first words are
        // drawn as with few words, and the line ends where it ends without the glyph.
        const QVector<int> longApart = apart(6, 2);
        QVERIFY2(!longApart.isEmpty() && longApart.first() > glyphInk.last(), qPrintable(where));
        QVERIFY2(apart(6, 0).last() <= apart(7, 0).last() + 24, qPrintable(where));
    }
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirListView test;
    return QTest::qExec(&test, argc, argv);
}

#include "airlistview_test.moc"
