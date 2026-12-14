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

// KHANDAQ (parity SYS-01, docs/DESIGN-forward-multi.md section 7): the question of files another
// program shared, as the person answers it: one chat, no comment, a chat that takes no file dimmed,
// Next on once a chat is chosen, Enter and a double click as Next, Cancel giving nothing.

#include "src/widget/air/airchatpicker.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airsharedialog.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"

#include <QApplication>
#include <QtTest/QtTest>

using Air::ForwardChat;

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

QString idOf(const char* kind, int number)
{
    return QLatin1String(kind) + QString::number(number, 16).toUpper().rightJustified(64, QLatin1Char('0'));
}

QVector<ForwardChat> chats()
{
    return {chatOf(QStringLiteral("saved"), Air::EntryKind::Saved, QStringLiteral("Saved Messages"), 0),
            chatOf(idOf("f:", 1), Air::EntryKind::Direct, QStringLiteral("Amina"), 300),
            chatOf(idOf("f:", 2), Air::EntryKind::Direct, QStringLiteral("عمر"), 200),
            chatOf(idOf("c:", 3), Air::EntryKind::Group, QStringLiteral("Lessons"), 100,
                   QStringLiteral("Read only"))};
}

AirChatPickerRow* rowOf(AirChatPicker* picker, const QString& id)
{
    for (AirChatPickerRow* const row : picker->findChildren<AirChatPickerRow*>()) {
        if (row->entryId() == id) {
            return row;
        }
    }
    return nullptr;
}

AirButton* buttonOf(AirDialog* dialog, const char* name)
{
    return dialog->findChild<AirButton*>(QLatin1String(name));
}
} // namespace

class TestAirShareDialog : public QObject
{
    Q_OBJECT
private slots:
    void init();
    void cleanup();
    void oneChatIsChosenAndNextGivesIt();
    void aChatThatTakesNoFileIsNotChosen();
    void enterAndADoubleClickAreNext();
    void cancelGivesNothing();

private:
    std::unique_ptr<QWidget> window;
};

void TestAirShareDialog::init()
{
    window.reset(new QWidget());
    window->resize(1100, 850);
    window->show();
    QApplication::setActiveWindow(window.get());
}

void TestAirShareDialog::cleanup()
{
    window.reset();
}

void TestAirShareDialog::oneChatIsChosenAndNextGivesIt()
{
    QStringList given;
    AirDialog* const dialog =
        AirShareDialog::ask(window.get(), chats(), [&given](const QString& id) { given.append(id); });
    QVERIFY(dialog);
    QCoreApplication::processEvents();
    AirChatPicker* const picker = AirShareDialog::pickerOf(dialog);
    QVERIFY(picker);
    QCOMPARE(dialog->accessibleName(), QStringLiteral("Send to"));
    AirButton* const next = buttonOf(dialog, "dialogConfirm");
    QVERIFY(next);
    QCOMPARE(next->text(), QStringLiteral("Next"));
    QVERIFY(!next->isEnabled());
    // No comment: the words go with the files, in the chat's own dialog.
    QWidget* const comment = picker->findChild<QWidget*>(QStringLiteral("chatPickerComment"));
    QVERIFY(!comment || !comment->isVisibleTo(picker));

    // One chat at a time: a second click moves the mark.
    QTest::mouseClick(rowOf(picker, idOf("f:", 1)), Qt::LeftButton);
    QTest::mouseClick(rowOf(picker, idOf("f:", 2)), Qt::LeftButton);
    QCOMPARE(picker->chosenIds(), QStringList{idOf("f:", 2)});
    QVERIFY(next->isEnabled());
    QCOMPARE(next->text(), QStringLiteral("Next"));
    next->click();
    QCOMPARE(given, QStringList{idOf("f:", 2)});
}

void TestAirShareDialog::aChatThatTakesNoFileIsNotChosen()
{
    QStringList given;
    AirDialog* const dialog =
        AirShareDialog::ask(window.get(), chats(), [&given](const QString& id) { given.append(id); });
    QVERIFY(dialog);
    QCoreApplication::processEvents();
    AirChatPicker* const picker = AirShareDialog::pickerOf(dialog);
    AirChatPickerRow* const lessons = rowOf(picker, idOf("c:", 3));
    QVERIFY(lessons);
    QVERIFY(lessons->isDimmed());
    QTest::mouseClick(lessons, Qt::LeftButton);
    QVERIFY(picker->chosenIds().isEmpty());
    QVERIFY(!buttonOf(dialog, "dialogConfirm")->isEnabled());
    dialog->cancel();
    QVERIFY(given.isEmpty());
}

void TestAirShareDialog::enterAndADoubleClickAreNext()
{
    QStringList given;
    AirDialog* dialog =
        AirShareDialog::ask(window.get(), chats(), [&given](const QString& id) { given.append(id); });
    QVERIFY(dialog);
    QCoreApplication::processEvents();
    AirChatPicker* picker = AirShareDialog::pickerOf(dialog);
    QTest::mouseDClick(rowOf(picker, QStringLiteral("saved")), Qt::LeftButton);
    QTRY_COMPARE(given, QStringList{QStringLiteral("saved")});

    dialog = AirShareDialog::ask(window.get(), chats(), [&given](const QString& id) { given.append(id); });
    QVERIFY(dialog);
    QCoreApplication::processEvents();
    picker = AirShareDialog::pickerOf(dialog);
    QTest::mouseClick(rowOf(picker, idOf("f:", 1)), Qt::LeftButton);
    // Enter where the focus is, the search the question opened with.
    QVERIFY(QTest::qWaitForWindowActive(window.get()));
    picker->focusSearch();
    QTest::keyClick(QApplication::focusWidget(), Qt::Key_Return);
    QTRY_COMPARE(given, (QStringList{QStringLiteral("saved"), idOf("f:", 1)}));
}

void TestAirShareDialog::cancelGivesNothing()
{
    QStringList given;
    AirDialog* const dialog =
        AirShareDialog::ask(window.get(), chats(), [&given](const QString& id) { given.append(id); });
    QVERIFY(dialog);
    QCoreApplication::processEvents();
    AirChatPicker* const picker = AirShareDialog::pickerOf(dialog);
    QTest::mouseClick(rowOf(picker, idOf("f:", 1)), Qt::LeftButton);
    buttonOf(dialog, "dialogCancel")->click();
    QVERIFY(given.isEmpty());
    // Without a window there is no question.
    QVERIFY(!AirShareDialog::ask(nullptr, chats(), [&given](const QString& id) { given.append(id); }));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirShareDialog test;
    return QTest::qExec(&test, argc, argv);
}

#include "airsharedialog_test.moc"
