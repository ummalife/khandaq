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

#include "src/widget/air/aireditmenu.h"

#include "src/widget/translator.h"

#include <QAction>
#include <QApplication>
#include <QLineEdit>
#include <QMenu>
#include <QSignalSpy>
#include <QTextEdit>
#include <QtTest/QtTest>

using AirEditMenu::Command;

/**
 * KHANDAQ (task 19A, 03.12.2026): the Edit menu of macOS acts on the widget with the focus: a field
 * by itself, the transcript by its own actions for the same keys; what cannot act there now is
 * disabled. Cut, Copy and Paste are asked about, never run: the clipboard of the computer stays
 * as it was.
 */
class TestAirEditMenu : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void cleanup();
    void aFieldUndoesRedoesAndSelectsAll();
    void aReadOnlyOrHiddenFieldKeepsItsText();
    void aTextAreaSelectsAll();
    void anotherWidgetRunsItsOwnActionForTheKeys();
    void theMenuHasTheSixCommandsInTheLanguageAndNoKeys();
    void theMenuActsOnTheWidgetWithTheFocus();
};

void TestAirEditMenu::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirEditMenu::cleanup()
{
    Translator::translate(QStringLiteral("en"));
}

void TestAirEditMenu::aFieldUndoesRedoesAndSelectsAll()
{
    QVERIFY(!AirEditMenu::canRun(Command::SelectAll, nullptr));
    QVERIFY(!AirEditMenu::run(Command::SelectAll, nullptr));

    QLineEdit field;
    QVERIFY(!AirEditMenu::canRun(Command::Undo, &field));
    QVERIFY(!AirEditMenu::canRun(Command::SelectAll, &field));
    QVERIFY(!AirEditMenu::canRun(Command::Copy, &field));
    QVERIFY(!AirEditMenu::canRun(Command::Cut, &field));
    QVERIFY(AirEditMenu::canRun(Command::Paste, &field));

    QTest::keyClicks(&field, QStringLiteral("salam"));
    QCOMPARE(field.text(), QStringLiteral("salam"));
    QVERIFY(AirEditMenu::canRun(Command::Undo, &field));
    QVERIFY(!AirEditMenu::canRun(Command::Redo, &field));
    QVERIFY(AirEditMenu::run(Command::Undo, &field));
    QCOMPARE(field.text(), QString());
    QVERIFY(AirEditMenu::canRun(Command::Redo, &field));
    QVERIFY(AirEditMenu::run(Command::Redo, &field));
    QCOMPARE(field.text(), QStringLiteral("salam"));

    QVERIFY(!AirEditMenu::canRun(Command::Copy, &field));
    QVERIFY(AirEditMenu::run(Command::SelectAll, &field));
    QCOMPARE(field.selectedText(), QStringLiteral("salam"));
    QVERIFY(AirEditMenu::canRun(Command::Copy, &field));
    QVERIFY(AirEditMenu::canRun(Command::Cut, &field));
}

void TestAirEditMenu::aReadOnlyOrHiddenFieldKeepsItsText()
{
    QLineEdit field;
    field.setText(QStringLiteral("salam"));
    field.selectAll();
    field.setReadOnly(true);
    QVERIFY(AirEditMenu::canRun(Command::Copy, &field));
    QVERIFY(!AirEditMenu::canRun(Command::Cut, &field));
    QVERIFY(!AirEditMenu::canRun(Command::Paste, &field));
    QVERIFY(!AirEditMenu::run(Command::Paste, &field));
    QCOMPARE(field.text(), QStringLiteral("salam"));

    // A password is never cut or copied out of its field.
    field.setReadOnly(false);
    field.setEchoMode(QLineEdit::Password);
    field.selectAll();
    QVERIFY(!AirEditMenu::canRun(Command::Copy, &field));
    QVERIFY(!AirEditMenu::canRun(Command::Cut, &field));
    QVERIFY(AirEditMenu::canRun(Command::Paste, &field));
}

void TestAirEditMenu::aTextAreaSelectsAll()
{
    QTextEdit area;
    area.setPlainText(QStringLiteral("Assalamu alaikum"));
    area.setReadOnly(true);
    QVERIFY(AirEditMenu::canRun(Command::SelectAll, &area));
    QVERIFY(!AirEditMenu::canRun(Command::Undo, &area));
    QVERIFY(!AirEditMenu::canRun(Command::Paste, &area));
    QVERIFY(!AirEditMenu::canRun(Command::Copy, &area));
    QVERIFY(AirEditMenu::run(Command::SelectAll, &area));
    QCOMPARE(area.textCursor().selectedText(), QStringLiteral("Assalamu alaikum"));
    QVERIFY(AirEditMenu::canRun(Command::Copy, &area));
    QVERIFY(!AirEditMenu::canRun(Command::Cut, &area));
}

void TestAirEditMenu::anotherWidgetRunsItsOwnActionForTheKeys()
{
    // As the transcript: its own Select All, on the widget around the one with the focus.
    QWidget window;
    auto* const inner = new QWidget(&window);
    auto* const selectAll = new QAction(&window);
    selectAll->setShortcut(QKeySequence::SelectAll);
    window.addAction(selectAll);
    QSignalSpy ran(selectAll, &QAction::triggered);

    QVERIFY(AirEditMenu::canRun(Command::SelectAll, inner));
    QVERIFY(!AirEditMenu::canRun(Command::Copy, inner));
    QVERIFY(!AirEditMenu::canRun(Command::Undo, inner));
    QVERIFY(AirEditMenu::run(Command::SelectAll, inner));
    QCOMPARE(ran.count(), 1);

    selectAll->setEnabled(false);
    QVERIFY(!AirEditMenu::canRun(Command::SelectAll, inner));
    QVERIFY(!AirEditMenu::run(Command::SelectAll, inner));
    QCOMPARE(ran.count(), 1);

    // A widget with no such action around it: nothing to run.
    QWidget lone;
    QVERIFY(!AirEditMenu::canRun(Command::SelectAll, &lone));
}

void TestAirEditMenu::theMenuHasTheSixCommandsInTheLanguageAndNoKeys()
{
    QMenu menu;
    AirEditMenu::fill(menu);
    QStringList items;
    for (const QAction* const action : menu.actions()) {
        items.append(action->isSeparator() ? QStringLiteral("-") : action->text());
        QVERIFY2(action->shortcuts().isEmpty(), qPrintable(action->text()));
    }
    QCOMPARE(items, (QStringList{QStringLiteral("Undo"), QStringLiteral("Redo"),
                                 QStringLiteral("-"), QStringLiteral("Cut"),
                                 QStringLiteral("Copy"), QStringLiteral("Paste"),
                                 QStringLiteral("-"), QStringLiteral("Select All")}));

    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(menu.actions().first()->text(),
             QStringLiteral("Отменить"));
    QCOMPARE(menu.actions().last()->text(),
             QStringLiteral("Выделить "
                            "всё"));
}

void TestAirEditMenu::theMenuActsOnTheWidgetWithTheFocus()
{
    QMenu menu;
    AirEditMenu::fill(menu);
    const auto item = [&menu](const QString& text) -> QAction* {
        for (QAction* const action : menu.actions()) {
            if (action->text() == text) {
                return action;
            }
        }
        return nullptr;
    };
    QAction* const undo = item(QStringLiteral("Undo"));
    QAction* const selectAll = item(QStringLiteral("Select All"));
    QVERIFY(undo);
    QVERIFY(selectAll);

    QLineEdit field;
    field.show();
    QApplication::setActiveWindow(&field);
    QVERIFY(QTest::qWaitForWindowActive(&field));
    field.setFocus();
    QTRY_COMPARE(QApplication::focusWidget(), &field);
    emit menu.aboutToShow();
    QVERIFY(!undo->isEnabled());
    QVERIFY(!selectAll->isEnabled());

    QTest::keyClicks(&field, QStringLiteral("salam"));
    emit menu.aboutToShow();
    QVERIFY(undo->isEnabled());
    QVERIFY(selectAll->isEnabled());
    selectAll->trigger();
    QCOMPARE(field.selectedText(), QStringLiteral("salam"));
    undo->trigger();
    QCOMPARE(field.text(), QString());
}

int main(int argc, char* argv[])
{
    // The fields need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirEditMenu test;
    return QTest::qExec(&test, argc, argv);
}

#include "aireditmenu_test.moc"
