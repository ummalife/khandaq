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

#include "aireditmenu.h"

#include "src/widget/air/airstrings.h"
#include "src/widget/translator.h"

#include <QAbstractSpinBox>
#include <QAction>
#include <QApplication>
#include <QComboBox>
#include <QKeySequence>
#include <QLineEdit>
#include <QMenu>
#include <QPair>
#include <QPlainTextEdit>
#include <QTextDocument>
#include <QTextEdit>
#include <QVector>

namespace AirEditMenu {

namespace {

QKeySequence::StandardKey keyOf(Command command)
{
    switch (command) {
    case Command::Undo:
        return QKeySequence::Undo;
    case Command::Redo:
        return QKeySequence::Redo;
    case Command::Cut:
        return QKeySequence::Cut;
    case Command::Copy:
        return QKeySequence::Copy;
    case Command::Paste:
        return QKeySequence::Paste;
    case Command::SelectAll:
        break;
    }
    return QKeySequence::SelectAll;
}

AirStrings::Text wordsOf(Command command)
{
    switch (command) {
    case Command::Undo:
        return AirStrings::Text::EditUndo;
    case Command::Redo:
        return AirStrings::Text::EditRedo;
    case Command::Cut:
        return AirStrings::Text::EditCut;
    case Command::Copy:
        return AirStrings::Text::EditCopy;
    case Command::Paste:
        return AirStrings::Text::EditPaste;
    case Command::SelectAll:
        break;
    }
    return AirStrings::Text::EditSelectAll;
}

/** The line of a field, of an editable combo box or of a spin box (a date and time too). */
QLineEdit* lineOf(QWidget* target)
{
    if (auto* const line = qobject_cast<QLineEdit*>(target)) {
        return line;
    }
    if (auto* const combo = qobject_cast<QComboBox*>(target)) {
        return combo->lineEdit();
    }
    if (qobject_cast<QAbstractSpinBox*>(target)) {
        return target->findChild<QLineEdit*>(QString(), Qt::FindDirectChildrenOnly);
    }
    return nullptr;
}

/**
 * The action the widget's own keys for command run, of target or of a widget around it in its
 * window: the transcript copies and selects this way.
 */
QAction* actionOf(Command command, QWidget* target)
{
    const QList<QKeySequence> keys = QKeySequence::keyBindings(keyOf(command));
    for (QWidget* widget = target; widget; widget = widget->parentWidget()) {
        for (QAction* const action : widget->actions()) {
            if (action->isSeparator() || action->menu()) {
                continue;
            }
            for (const QKeySequence& key : keys) {
                if (action->shortcuts().contains(key)) {
                    return action;
                }
            }
        }
        if (widget->isWindow()) {
            break;
        }
    }
    return nullptr;
}

bool lineCan(Command command, const QLineEdit& line)
{
    // A password is never cut or copied out of its field, as the field itself refuses it.
    const bool shown = line.echoMode() == QLineEdit::Normal;
    switch (command) {
    case Command::Undo:
        return line.isUndoAvailable();
    case Command::Redo:
        return line.isRedoAvailable();
    case Command::Cut:
        return shown && !line.isReadOnly() && line.hasSelectedText();
    case Command::Copy:
        return shown && line.hasSelectedText();
    case Command::Paste:
        return !line.isReadOnly();
    case Command::SelectAll:
        break;
    }
    return !line.text().isEmpty();
}

void lineRun(Command command, QLineEdit& line)
{
    switch (command) {
    case Command::Undo:
        line.undo();
        return;
    case Command::Redo:
        line.redo();
        return;
    case Command::Cut:
        line.cut();
        return;
    case Command::Copy:
        line.copy();
        return;
    case Command::Paste:
        line.paste();
        return;
    case Command::SelectAll:
        break;
    }
    line.selectAll();
}

/** What a QTextEdit and a QPlainTextEdit share, for the commands. */
template <typename Edit>
bool textCan(Command command, const Edit& edit)
{
    const QTextDocument* const document = edit.document();
    const bool writable = !edit.isReadOnly();
    switch (command) {
    case Command::Undo:
        return writable && edit.isUndoRedoEnabled() && document->isUndoAvailable();
    case Command::Redo:
        return writable && edit.isUndoRedoEnabled() && document->isRedoAvailable();
    case Command::Cut:
        return writable && edit.textCursor().hasSelection();
    case Command::Copy:
        return edit.textCursor().hasSelection();
    case Command::Paste:
        return writable;
    case Command::SelectAll:
        break;
    }
    return !document->isEmpty();
}

template <typename Edit>
void textRun(Command command, Edit& edit)
{
    switch (command) {
    case Command::Undo:
        edit.undo();
        return;
    case Command::Redo:
        edit.redo();
        return;
    case Command::Cut:
        edit.cut();
        return;
    case Command::Copy:
        edit.copy();
        return;
    case Command::Paste:
        edit.paste();
        return;
    case Command::SelectAll:
        break;
    }
    edit.selectAll();
}
} // namespace

bool canRun(Command command, QWidget* target)
{
    if (!target) {
        return false;
    }
    if (QLineEdit* const line = lineOf(target)) {
        return lineCan(command, *line);
    }
    if (const auto* const text = qobject_cast<QTextEdit*>(target)) {
        return textCan(command, *text);
    }
    if (const auto* const plain = qobject_cast<QPlainTextEdit*>(target)) {
        return textCan(command, *plain);
    }
    const QAction* const action = actionOf(command, target);
    return action && action->isEnabled();
}

bool run(Command command, QWidget* target)
{
    if (!canRun(command, target)) {
        return false;
    }
    if (QLineEdit* const line = lineOf(target)) {
        lineRun(command, *line);
        return true;
    }
    if (auto* const text = qobject_cast<QTextEdit*>(target)) {
        textRun(command, *text);
        return true;
    }
    if (auto* const plain = qobject_cast<QPlainTextEdit*>(target)) {
        textRun(command, *plain);
        return true;
    }
    actionOf(command, target)->trigger();
    return true;
}

void fill(QMenu& menu)
{
    const Command commands[] = {Command::Undo, Command::Redo,  Command::Cut,
                                Command::Copy, Command::Paste, Command::SelectAll};
    QVector<QPair<QAction*, Command>> items;
    for (const Command command : commands) {
        // Undo and Redo, then Cut, Copy and Paste, then Select All, as every Mac app has them.
        if (command == Command::Cut || command == Command::SelectAll) {
            menu.addSeparator();
        }
        QAction* const action = menu.addAction(QString());
        QObject::connect(action, &QAction::triggered, action,
                         [command] { run(command, QApplication::focusWidget()); });
        items.append(qMakePair(action, command));
    }
    const auto retranslate = [items] {
        for (const QPair<QAction*, Command>& item : items) {
            item.first->setText(AirStrings::text(wordsOf(item.second)));
        }
    };
    retranslate();
    QMenu* const owner = &menu;
    Translator::registerHandler(retranslate, owner);
    QObject::connect(owner, &QObject::destroyed, [owner] { Translator::unregister(owner); });
    // What can act on the widget with the focus now; the menu opens over it without taking it.
    QObject::connect(&menu, &QMenu::aboutToShow, &menu, [items] {
        QWidget* const target = QApplication::focusWidget();
        for (const QPair<QAction*, Command>& item : items) {
            item.first->setEnabled(canRun(item.second, target));
        }
    });
}

} // namespace AirEditMenu
