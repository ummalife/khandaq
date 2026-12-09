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

#include "airsystemwords.h"

#include "src/widget/air/airstrings.h"

#include <QAction>
#include <QCoreApplication>
#include <QDialogButtonBox>
#include <QEvent>
#include <QMenu>
#include <QPushButton>

using AirStrings::Text;

namespace {
/**
 * Our word for an action of the menu Qt makes for a text (QLineEdit, QTextEdit, QPlainTextEdit,
 * QTextBrowser), by the object name Qt gives that action; false for any other action.
 */
bool wordOfAction(const QString& name, Text* text)
{
    static const struct
    {
        const char* name;
        Text text;
    } words[] = {
        {"edit-undo", Text::EditUndo},       {"edit-redo", Text::EditRedo},
        {"edit-cut", Text::EditCut},         {"edit-copy", Text::EditCopy},
        {"edit-paste", Text::EditPaste},     {"edit-delete", Text::Delete},
        {"select-all", Text::EditSelectAll}, {"link-copy", Text::MessageCopyLink},
    };
    for (const auto& word : words) {
        if (name == QLatin1String(word.name)) {
            *text = word.text;
            return true;
        }
    }
    return false;
}

/**
 * Our word for an action of a QLineEdit's menu, by Qt's own text of it (its English, or Qt's
 * translation of it): Qt names that menu but not its actions. False for any other text.
 */
bool wordOfLineEditText(const QString& said, Text* text)
{
    static const struct
    {
        const char* english;
        Text text;
    } words[] = {
        {"&Undo", Text::EditUndo},           {"&Redo", Text::EditRedo},   {"Cu&t", Text::EditCut},
        {"&Copy", Text::EditCopy},           {"&Paste", Text::EditPaste}, {"Delete", Text::Delete},
        {"Select All", Text::EditSelectAll},
    };
    for (const auto& word : words) {
        if (said == QLatin1String(word.english)
            || said == QCoreApplication::translate("QLineEdit", word.english)) {
            *text = word.text;
            return true;
        }
    }
    return false;
}

/** The actions of a text's menu in our words; the shortcut Qt writes after a tab stays. */
void sayOurWords(QMenu& menu)
{
    // The menu of a QLineEdit (and of a spin box, which takes its line edit's) is the one Qt names
    // so.
    const bool lineEdit = menu.objectName() == QLatin1String("qt_edit_menu");
    for (QAction* const action : menu.actions()) {
        const QString said = action->text();
        const int tab = said.indexOf(QLatin1Char('\t'));
        Text text = Text::EditUndo;
        const bool named =
            !action->objectName().isEmpty() && wordOfAction(action->objectName(), &text);
        const QString word = said.left(tab < 0 ? said.size() : tab);
        if (!named && !(lineEdit && wordOfLineEditText(word, &text))) {
            continue;
        }
        QString ours = AirStrings::text(text);
        // Where Qt already says our word (English, or a language whose Qt word is ours), its text
        // stays as it is, with its mnemonic: Alt and the underlined letter reach the action on
        // Windows and Linux.
        QString bare = word;
        bare.remove(QLatin1Char('&'));
        if (bare == ours) {
            continue;
        }
        // A menu takes "&" as the mark of a mnemonic: ours have none, and a real one stays a
        // character.
        ours.replace(QLatin1Char('&'), QLatin1String("&&"));
        if (tab >= 0) {
            ours += said.mid(tab);
        }
        if (said != ours) {
            action->setText(ours);
        }
    }
}

/**
 * Whether a button says Qt's own word for a standard button (its theme's, with or without a
 * mnemonic).
 */
bool saysQtsWord(const QString& text, const char* english)
{
    QString bare = text;
    bare.remove(QLatin1Char('&'));
    QString qts = QCoreApplication::translate("QPlatformTheme", english);
    qts.remove(QLatin1Char('&'));
    return bare == qts || bare == QLatin1String(english);
}

/** OK and Cancel of a button box in our words, where they still say Qt's. */
void sayOurWords(QDialogButtonBox& box)
{
    static const struct
    {
        QDialogButtonBox::StandardButton button;
        const char* english;
        Text text;
    } words[] = {
        {QDialogButtonBox::Ok, "OK", Text::Ok},
        {QDialogButtonBox::Cancel, "Cancel", Text::Cancel},
    };
    for (const auto& word : words) {
        QPushButton* const button = box.button(word.button);
        if (button && saysQtsWord(button->text(), word.english)) {
            button->setText(AirStrings::text(word.text));
        }
    }
}

/**
 * Gives a menu or a button box our words as it is polished (before its first layout) and as it is
 * shown again.
 */
class SystemWordsFilter : public QObject
{
public:
    using QObject::QObject;

protected:
    bool eventFilter(QObject* watched, QEvent* event) override
    {
        if (event->type() == QEvent::Polish || event->type() == QEvent::Show) {
            if (auto* const menu = qobject_cast<QMenu*>(watched)) {
                sayOurWords(*menu);
            } else if (auto* const box = qobject_cast<QDialogButtonBox*>(watched)) {
                sayOurWords(*box);
            }
        }
        return QObject::eventFilter(watched, event);
    }
};
} // namespace

void AirSystemWords::install()
{
    QCoreApplication* const application = QCoreApplication::instance();
    const QString name = QStringLiteral("airSystemWords");
    if (!application || application->findChild<QObject*>(name, Qt::FindDirectChildrenOnly)) {
        return;
    }
    auto* const filter = new SystemWordsFilter(application);
    filter->setObjectName(name);
    application->installEventFilter(filter);
}
