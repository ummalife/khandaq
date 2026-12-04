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

// KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md sections 4 and 5): the picker of a forward,
// as the person uses it: the rows of the list of chats, marks by click and by key, the bar, the
// most chats, and the dialog whose Send counts them.

#include "src/model/names/namerules.h"
#include "src/widget/air/airchatpicker.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"

#include <QApplication>
#include <QLabel>
#include <QSignalSpy>
#include <QTextDocument>
#include <QTextEdit>
#include <QtTest/QtTest>

using Air::ForwardChat;
using Air::ForwardTap;

namespace {
ForwardChat chatOf(const QString& id, Air::EntryKind kind, const QString& title, qint64 activity,
                   const QString& refusal = QString())
{
    ForwardChat chat;
    chat.entry.id = id;
    chat.entry.kind = kind;
    chat.entry.title = title;
    chat.entry.activity = activity;
    chat.refusal = refusal;
    return chat;
}

/** The entry id of a friend or a group as the list writes it, from a small number. */
QString keyOf(int number)
{
    return QString::number(number, 16).toUpper().rightJustified(64, QLatin1Char('0'));
}

QString friendId(int number)
{
    return QStringLiteral("f:") + keyOf(number);
}

QString groupId(int number)
{
    return QStringLiteral("c:") + keyOf(number);
}

/**
 * Thirty chats as the list has them: Saved Messages, two pinned, conversations with people and
 * groups by their latest message, contacts without one, a group read only, and a group we left.
 */
QVector<ForwardChat> thirtyChats()
{
    QVector<ForwardChat> chats;
    chats.append(chatOf(QStringLiteral("saved"), Air::EntryKind::Saved,
                        QStringLiteral("Saved Messages"), 0));
    for (int i = 0; i < 12; ++i) {
        chats.append(chatOf(friendId(i), Air::EntryKind::Direct, QStringLiteral("Person %1").arg(i),
                            1000 + 10 * i));
    }
    for (int i = 0; i < 8; ++i) {
        chats.append(chatOf(groupId(i), Air::EntryKind::Group, QStringLiteral("Group %1").arg(i),
                            1005 + 10 * i));
    }
    for (int i = 12; i < 18; ++i) {
        chats.append(
            chatOf(friendId(i), Air::EntryKind::Contact, QStringLiteral("Contact %1").arg(i), 0));
    }
    chats[3].entry.pinned = true;
    chats[3].entry.pinIndex = 1;
    chats[15].entry.pinned = true;
    chats[15].entry.pinIndex = 0;
    chats.append(chatOf(groupId(20), Air::EntryKind::Group, QStringLiteral("Lessons"), 900,
                        QStringLiteral("Read only")));
    chats.append(chatOf(groupId(21), Air::EntryKind::Group, QStringLiteral("Old circle"), 800));
    chats.last().gone = ForwardChat::Gone::Left;
    chats.append(chatOf(friendId(30), Air::EntryKind::Direct, QStringLiteral("Amélie"), 700));
    chats.append(chatOf(friendId(31), Air::EntryKind::Direct, QStringLiteral("عمر"), 600));
    return chats;
}

QStringList idsOf(const QVector<ForwardChat>& chats)
{
    QStringList ids;
    for (const ForwardChat& chat : chats) {
        ids.append(chat.entry.id);
    }
    return ids;
}

AirChatPickerRow* rowOf(const AirChatPicker& picker, const QString& id)
{
    for (AirChatPickerRow* const row : picker.findChildren<AirChatPickerRow*>()) {
        if (row->entryId() == id) {
            return row;
        }
    }
    return nullptr;
}

QLabel* labelOf(const AirChatPicker& picker, const char* name)
{
    return picker.findChild<QLabel*>(QLatin1String(name));
}

QWidget* barOf(const AirChatPicker& picker)
{
    return picker.findChild<QWidget*>(QStringLiteral("chatPickerBar"));
}

QTextEdit* searchOf(const AirChatPicker& picker)
{
    auto* const field = picker.findChild<AirTextField*>(QStringLiteral("chatPickerSearch"));
    return field ? field->edit() : nullptr;
}

/** The picker in a dialog over a window, as Widget::forwardMessages opens it. */
struct PickerWindow
{
    QWidget window;
    AirChatPicker* picker = nullptr;
    AirDialog* dialog = nullptr;
    int sent = 0;

    PickerWindow()
    {
        window.resize(1200, 900);
        window.show();
        picker = new AirChatPicker();
        dialog = AirDialog::confirm(&window, AirStrings::text(AirStrings::Text::ForwardTitle),
                                    QString(), AirStrings::text(AirStrings::Text::ForwardSend),
                                    AirDialog::Verb::Ink, [this] { ++sent; });
        dialog->setContent(picker);
        QObject::connect(picker, &AirChatPicker::choiceChanged, dialog, [this] {
            const int count = picker->chosenIds().size();
            dialog->setVerb(count > 0 ? AirStrings::forwardSendText(count)
                                      : AirStrings::text(AirStrings::Text::ForwardSend),
                            AirStrings::forwardSendSpoken(count));
            dialog->setVerbEnabled(count > 0);
        });
        QObject::connect(picker, &AirChatPicker::sendAsked, dialog, [this] { dialog->accept(); });
        dialog->setVerbEnabled(false);
        QApplication::setActiveWindow(&window);
        // A widget put into a layout that shows is shown from the loop.
        QCoreApplication::processEvents();
    }
};
} // namespace

class TestAirChatPicker : public QObject
{
    Q_OBJECT
private slots:
    void theChatsOfTheListBecomeTheRowsOfThePicker();
    void theRowsKeepTheirPlaceWhileThePickerIsOpen();
    void aClickMarksARowAndTheBarCountsThem();
    void aPickerOfOneChatMovesItsMarkAndHasNoComment();
    void theKeysMoveMarkAndSend();
    void aDoubleClickChoosesAndSends();
    void aDimmedRowTakesNoMark();
    void theTwentyFirstChatIsRefused();
    void aSearchHidesNoMark();
    void aHeldToastStaysUntilItIsClosed();
    void aNameWithMarkupStaysTextInTheTooltip();
};

/**
 * The rows are the chats of the list in the order of the rule (Air::forwardRows), a group left and
 * the group of a private message never among them; the one read only dimmed, with its words.
 */
void TestAirChatPicker::theChatsOfTheListBecomeTheRowsOfThePicker()
{
    const QVector<ForwardChat> chats = thirtyChats();
    QCOMPARE(chats.size(), 31);
    AirChatPicker picker;
    picker.setChats(chats, groupId(7));
    const QStringList shown = picker.shownIds();
    QCOMPARE(shown, idsOf(Air::forwardRows(chats, groupId(7), QString())));
    QCOMPARE(shown.size(), 29);
    QCOMPARE(shown.first(), QStringLiteral("saved"));
    // Pinned: the one pinned last first.
    QCOMPARE(shown.at(1), chats.at(15).entry.id);
    QCOMPARE(shown.at(2), chats.at(3).entry.id);
    QVERIFY(!shown.contains(groupId(21)));
    QVERIFY(!shown.contains(groupId(7)));
    // The contacts without a conversation last, by name.
    QCOMPARE(shown.last(), friendId(17));
    AirChatPickerRow* const lessons = rowOf(picker, groupId(20));
    QVERIFY(lessons);
    QVERIFY(lessons->isDimmed());
    QCOMPARE(lessons->accessibleDescription(), QStringLiteral("Read only"));
    QVERIFY(!rowOf(picker, friendId(0))->isDimmed());
    // Nothing chosen: no bar.
    QVERIFY(barOf(picker)->isHidden());
}

/**
 * The order is taken as the picker opens: a message that comes moves no row, a chat that goes
 * takes its row and its mark, and one whose Send turns off dims where it stands.
 */
void TestAirChatPicker::theRowsKeepTheirPlaceWhileThePickerIsOpen()
{
    QVector<ForwardChat> chats = thirtyChats();
    AirChatPicker picker;
    picker.setChats(chats);
    const QStringList before = picker.shownIds();
    QCOMPARE(picker.tap(friendId(2)), ForwardTap::Marked);
    QCOMPARE(picker.tap(friendId(5)), ForwardTap::Marked);
    QSignalSpy changed(&picker, &AirChatPicker::choiceChanged);

    // Person 0 writes: newest now, yet its row stays.
    chats[1].entry.activity = 99999;
    picker.updateChats(chats);
    QCOMPARE(picker.shownIds(), before);
    QCOMPARE(changed.count(), 0);

    // Person 2 is removed, Group 1 turns read only.
    chats.removeAt(3);
    for (ForwardChat& chat : chats) {
        if (chat.entry.id == groupId(1)) {
            chat.refusal = QStringLiteral("Read only");
        }
    }
    picker.updateChats(chats);
    QStringList without = before;
    without.removeAll(friendId(2));
    QCOMPARE(picker.shownIds(), without);
    QCOMPARE(picker.chosenIds(), QStringList{friendId(5)});
    QCOMPARE(changed.count(), 1);
    QVERIFY(rowOf(picker, groupId(1))->isDimmed());

    // A group left goes too, and its mark with it.
    QCOMPARE(picker.tap(groupId(3)), ForwardTap::Marked);
    for (ForwardChat& chat : chats) {
        if (chat.entry.id == groupId(3)) {
            chat.gone = ForwardChat::Gone::Left;
        }
    }
    picker.updateChats(chats);
    QVERIFY(!picker.shownIds().contains(groupId(3)));
    QCOMPARE(picker.chosenIds(), QStringList{friendId(5)});
}

/** A click marks, another takes the mark away; the bar names the chosen, Send counts them. */
void TestAirChatPicker::aClickMarksARowAndTheBarCountsThem()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setChats(thirtyChats());
    QCoreApplication::processEvents();
    auto* const verb = shown.dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm"));
    QVERIFY(verb);
    QVERIFY(!verb->isEnabled());

    QTest::mouseClick(rowOf(picker, friendId(4)), Qt::LeftButton);
    QTest::mouseClick(rowOf(picker, QStringLiteral("saved")), Qt::LeftButton);
    QCOMPARE(picker.chosenIds(), (QStringList{friendId(4), QStringLiteral("saved")}));
    QVERIFY(rowOf(picker, friendId(4))->isChecked());
    QVERIFY(barOf(picker)->isVisible());
    QCOMPARE(labelOf(picker, "chatPickerNames")->toolTip(),
             Qt::convertFromPlainText(
                 QLocale().createSeparatedList({Names::isolate(QStringLiteral("Person 4")),
                                                Names::isolate(QStringLiteral("Saved Messages"))}),
                 Qt::WhiteSpaceNormal));
    QVERIFY(verb->isEnabled());
    QCOMPARE(verb->text(), QStringLiteral("Send (2)"));
    QCOMPARE(verb->accessibleName(), QStringLiteral("Send to chats: 2"));

    QTest::mouseClick(rowOf(picker, friendId(4)), Qt::LeftButton);
    QCOMPARE(picker.chosenIds(), QStringList{QStringLiteral("saved")});
    QVERIFY(!rowOf(picker, friendId(4))->isChecked());
    QCOMPARE(verb->text(), QStringLiteral("Send (1)"));
    QTest::mouseClick(rowOf(picker, QStringLiteral("saved")), Qt::LeftButton);
    QVERIFY(picker.chosenIds().isEmpty());
    QVERIFY(barOf(picker)->isHidden());
    QVERIFY(!verb->isEnabled());
    QCOMPARE(verb->text(), AirStrings::text(AirStrings::Text::ForwardSend));
    QCOMPARE(shown.sent, 0);
}

/**
 * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): Send in a personal chat chooses
 * one chat: a click moves the mark, and no bar of a comment comes.
 */
void TestAirChatPicker::aPickerOfOneChatMovesItsMarkAndHasNoComment()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setOneChat(true);
    picker.setChats(thirtyChats());
    QCoreApplication::processEvents();

    QTest::mouseClick(rowOf(picker, friendId(4)), Qt::LeftButton);
    QCOMPARE(picker.chosenIds(), QStringList{friendId(4)});
    QTest::mouseClick(rowOf(picker, friendId(7)), Qt::LeftButton);
    QCOMPARE(picker.chosenIds(), QStringList{friendId(7)});
    QVERIFY(!rowOf(picker, friendId(4))->isChecked());
    QVERIFY(rowOf(picker, friendId(7))->isChecked());
    QVERIFY(barOf(picker)->isHidden());
    QTest::mouseClick(rowOf(picker, friendId(7)), Qt::LeftButton);
    QVERIFY(picker.chosenIds().isEmpty());
    QCOMPARE(shown.sent, 0);
}

/** Down from the search goes to the rows, Space marks, Up goes back; Enter sends once one is chosen. */
void TestAirChatPicker::theKeysMoveMarkAndSend()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setChats(thirtyChats());
    picker.focusSearch();
    QVERIFY(QTest::qWaitForWindowActive(&shown.window));
    QTextEdit* const search = searchOf(picker);
    QVERIFY(search);
    QTRY_COMPARE(QApplication::focusWidget(), static_cast<QWidget*>(search));
    const QStringList ids = picker.shownIds();

    // Enter with nothing chosen sends nothing.
    QTest::keyClick(search, Qt::Key_Return);
    QCOMPARE(shown.sent, 0);

    QTest::keyClick(search, Qt::Key_Down);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(rowOf(picker, ids.at(0))));
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Down);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(rowOf(picker, ids.at(1))));
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Space);
    QCOMPARE(picker.chosenIds(), QStringList{ids.at(1)});
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Up);
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Up);
    QCOMPARE(QApplication::focusWidget(), static_cast<QWidget*>(search));
    QTest::keyClick(search, Qt::Key_Down);
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Return);
    QCOMPARE(shown.sent, 1);
}

/** A double click chooses the row and sends at once: the quick way to one chat. */
void TestAirChatPicker::aDoubleClickChoosesAndSends()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setChats(thirtyChats());
    QCoreApplication::processEvents();
    QTest::mouseDClick(rowOf(picker, groupId(2)), Qt::LeftButton);
    QCOMPARE(picker.chosenIds(), QStringList{groupId(2)});
    QCOMPARE(shown.sent, 1);
}

void TestAirChatPicker::aDimmedRowTakesNoMark()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setChats(thirtyChats());
    QCoreApplication::processEvents();
    AirChatPickerRow* const lessons = rowOf(picker, groupId(20));
    QSignalSpy changed(&picker, &AirChatPicker::choiceChanged);
    QTest::mouseClick(lessons, Qt::LeftButton);
    QVERIFY(picker.chosenIds().isEmpty());
    QVERIFY(!lessons->isChecked());
    QCOMPARE(changed.count(), 0);
    QCOMPARE(picker.tap(groupId(20)), ForwardTap::Dimmed);
    // A double click sends nothing either.
    QTest::mouseDClick(lessons, Qt::LeftButton);
    QCOMPARE(shown.sent, 0);
}

/** Twenty chats are marked; the next changes nothing and says so. */
void TestAirChatPicker::theTwentyFirstChatIsRefused()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setChats(thirtyChats());
    QCoreApplication::processEvents();
    const QStringList ids = picker.shownIds();
    int marked = 0;
    for (const QString& id : ids) {
        if (rowOf(picker, id)->isDimmed()) {
            continue;
        }
        if (marked == Air::forwardMaxChats) {
            QCOMPARE(picker.tap(id), ForwardTap::Full);
            QVERIFY(!rowOf(picker, id)->isChecked());
            break;
        }
        QCOMPARE(picker.tap(id), ForwardTap::Marked);
        ++marked;
    }
    QCOMPARE(picker.chosenIds().size(), Air::forwardMaxChats);
    auto* const toast = shown.window.findChild<AirToast*>();
    QVERIFY(toast);
    QCOMPARE(toast->text(), QStringLiteral("You can choose up to 20 chats"));
    QCOMPARE(shown.dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->text(),
             QStringLiteral("Send (20)"));
}

/**
 * A search finds a chat by any part of its title, case and marks folded, in any script; the chats
 * it hides stay chosen and the bar still names them; no match says so.
 */
void TestAirChatPicker::aSearchHidesNoMark()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    picker.setChats(thirtyChats());
    QCoreApplication::processEvents();
    picker.focusSearch();
    QCOMPARE(picker.tap(friendId(1)), ForwardTap::Marked);
    QTextEdit* const search = searchOf(picker);
    search->setPlainText(QStringLiteral("AMEL"));
    QCOMPARE(picker.shownIds(), QStringList{friendId(30)});
    QCOMPARE(picker.chosenIds(), QStringList{friendId(1)});
    QVERIFY(barOf(picker)->isVisible());
    search->setPlainText(QStringLiteral("عم"));
    QCOMPARE(picker.shownIds(), QStringList{friendId(31)});
    search->setPlainText(QStringLiteral("nobody here"));
    QVERIFY(picker.shownIds().isEmpty());
    QLabel* const none = labelOf(picker, "chatPickerNone");
    QVERIFY(none->isVisible());
    QCOMPARE(none->text(), QStringLiteral("No chat by that name"));
    search->clear();
    QCOMPARE(picker.shownIds().size(), 30);
    QVERIFY(none->isHidden());
    QVERIFY(rowOf(picker, friendId(1))->isChecked());
}

/** The toast that names a chat a forward did not reach stays until its button closes it. */
void TestAirChatPicker::aHeldToastStaysUntilItIsClosed()
{
    QWidget window;
    window.resize(1200, 900);
    window.show();
    AirToast* const toast =
        AirToast::postHeld(&window, QStringLiteral("Not sent to Lessons: Read only"),
                           AirStrings::text(AirStrings::Text::Close));
    QVERIFY(toast);
    const QPointer<AirToast> alive(toast);
    // Longer than any toast with an action stays, the pointer in and out.
    QEvent enter(QEvent::Enter);
    QCoreApplication::sendEvent(toast, &enter);
    QEvent leave(QEvent::Leave);
    QCoreApplication::sendEvent(toast, &leave);
    QTest::qWait(11000);
    QVERIFY(alive);
    QVERIFY(alive->isVisible());
    auto* const close = toast->findChild<AirButton*>(QStringLiteral("toastAction"));
    QVERIFY(close);
    QTest::mouseClick(close, Qt::LeftButton);
    QTRY_VERIFY(!alive);
}

/**
 * A chat's name is the people's words: the names of the chats chosen show in the bar's tooltip
 * as text, never as markup (NAMES.md 6.1).
 */
void TestAirChatPicker::aNameWithMarkupStaysTextInTheTooltip()
{
    PickerWindow shown;
    AirChatPicker& picker = *shown.picker;
    QVector<ForwardChat> chats = thirtyChats();
    chats.append(chatOf(friendId(40), Air::EntryKind::Direct, QStringLiteral("<b>x</b>"), 500));
    picker.setChats(chats);
    QCoreApplication::processEvents();
    QTest::mouseClick(rowOf(picker, friendId(40)), Qt::LeftButton);
    const QString tip = labelOf(picker, "chatPickerNames")->toolTip();
    QCOMPARE(tip, Qt::convertFromPlainText(Names::isolate(QStringLiteral("<b>x</b>")),
                                           Qt::WhiteSpaceNormal));
    QVERIFY2(tip.contains(QStringLiteral("&lt;b&gt;x&lt;/b&gt;")), qPrintable(tip));
    QVERIFY2(!tip.contains(QStringLiteral("<b>x</b>")), qPrintable(tip));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirChatPicker test;
    return QTest::qExec(&test, argc, argv);
}

#include "airchatpicker_test.moc"
