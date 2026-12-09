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

#include "src/widget/air/airstrings.h"
#include "src/widget/translator.h"

#include <QApplication>
#include <QDialogButtonBox>
#include <QInputDialog>
#include <QLineEdit>
#include <QMenu>
#include <QPlainTextEdit>
#include <QPushButton>
#include <QTextEdit>
#include <QtTest/QtTest>

#include <memory>

using AirStrings::Text;

namespace {
/** The object names Qt gives the actions of a text's menu, with the word of ours each says. */
const QList<QPair<QString, Text>>& namedWords()
{
    static const QList<QPair<QString, Text>> words{
        {QStringLiteral("edit-undo"), Text::EditUndo},
        {QStringLiteral("edit-redo"), Text::EditRedo},
        {QStringLiteral("edit-cut"), Text::EditCut},
        {QStringLiteral("edit-copy"), Text::EditCopy},
        {QStringLiteral("edit-paste"), Text::EditPaste},
        {QStringLiteral("edit-delete"), Text::Delete},
        {QStringLiteral("select-all"), Text::EditSelectAll},
        {QStringLiteral("link-copy"), Text::MessageCopyLink},
    };
    return words;
}

/**
 * The words of a menu's actions in its order, polished as it is before it shows: the shortcut after
 * a tab, separators and submenus (Insert Unicode control character, on Windows and Linux) left out.
 */
QStringList wordsOf(QMenu& menu)
{
    menu.ensurePolished();
    QStringList words;
    for (QAction* const action : menu.actions()) {
        if (!action->isSeparator() && !action->menu()) {
            words.append(action->text().section(QLatin1Char('\t'), 0, 0));
        }
    }
    return words;
}
} // namespace

/**
 * KHANDAQ (09.12.2026; design/DESIGN.md, "Our words, not the system's"): the app ships no
 * translation of Qt, and Qt has none for most of its languages, so Qt's own words on our screens
 * were English in every language: the menu of a text field and the OK and Cancel of a dialog. They
 * say ours once a language is set (Translator::translate), in Sindhi, Punjabi in Shahmukhi and
 * English.
 */
class TestAirSystemWords : public QObject
{
    Q_OBJECT
private slots:
    void initTestCase();
    void theMenuOfATextFieldSaysOurWords();
    void everyNamedActionSaysOurWordAndKeepsItsShortcut();
    void okAndCancelOfADialogSayOurs();
    void aButtonItsCallerNamedKeepsItsWord();
    void cleanupTestCase();
};

void TestAirSystemWords::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestAirSystemWords::theMenuOfATextFieldSaysOurWords()
{
    for (const char* const language : {"sd", "pa_PK", "en"}) {
        Translator::translate(QLatin1String(language));
        QVERIFY2(QLatin1String(language) == QLatin1String("en")
                     || AirStrings::text(Text::EditPaste) != QStringLiteral("Paste"),
                 language);
        const QStringList ours{AirStrings::text(Text::EditUndo),
                               AirStrings::text(Text::EditRedo),
                               AirStrings::text(Text::EditCut),
                               AirStrings::text(Text::EditCopy),
                               AirStrings::text(Text::EditPaste),
                               AirStrings::text(Text::Delete),
                               AirStrings::text(Text::EditSelectAll)};
        QLineEdit line(QStringLiteral("Salam"));
        QTextEdit text(QStringLiteral("Salam"));
        QPlainTextEdit plain(QStringLiteral("Salam"));
        const std::unique_ptr<QMenu> menus[] =
            {std::unique_ptr<QMenu>(line.createStandardContextMenu()),
             std::unique_ptr<QMenu>(text.createStandardContextMenu()),
             std::unique_ptr<QMenu>(plain.createStandardContextMenu())};
        for (const std::unique_ptr<QMenu>& menu : menus) {
            const QStringList words = wordsOf(*menu);
            if (QLatin1String(language) == QLatin1String("en")) {
                // Where Qt already says our word, its mnemonic stays (Alt and the underlined
                // letter).
                QStringList bare = words;
                bare.replaceInStrings(QStringLiteral("&"), QString());
                QCOMPARE(bare, ours);
                QCOMPARE(words.mid(0, 5),
                         (QStringList{QStringLiteral("&Undo"), QStringLiteral("&Redo"),
                                      QStringLiteral("Cu&t"), QStringLiteral("&Copy"),
                                      QStringLiteral("&Paste")}));
            } else {
                QCOMPARE(words, ours);
            }
        }
    }
}

/**
 * Each action Qt names, in any menu: our word, and the shortcut Qt writes after a tab where it
 * writes one.
 */
void TestAirSystemWords::everyNamedActionSaysOurWordAndKeepsItsShortcut()
{
    Translator::translate(QStringLiteral("sd"));
    QMenu menu;
    for (const auto& word : namedWords()) {
        QAction* const action = menu.addAction(QStringLiteral("&English\tCtrl+Shift+Z"));
        action->setObjectName(word.first);
    }
    QAction* const other = menu.addAction(QStringLiteral("&Other words"));
    menu.ensurePolished();
    const QList<QAction*> actions = menu.actions();
    for (int i = 0; i < namedWords().size(); ++i) {
        QCOMPARE(actions.at(i)->text(),
                 AirStrings::text(namedWords().at(i).second) + QStringLiteral("\tCtrl+Shift+Z"));
    }
    QCOMPARE(other->text(), QStringLiteral("&Other words"));
}

void TestAirSystemWords::okAndCancelOfADialogSayOurs()
{
    for (const char* const language : {"sd", "pa_PK", "en"}) {
        Translator::translate(QLatin1String(language));
        QDialogButtonBox box(QDialogButtonBox::Ok | QDialogButtonBox::Cancel);
        box.ensurePolished();
        QCOMPARE(box.button(QDialogButtonBox::Ok)->text(), AirStrings::text(Text::Ok));
        QCOMPARE(box.button(QDialogButtonBox::Cancel)->text(), AirStrings::text(Text::Cancel));

        QInputDialog dialog;
        dialog.setLabelText(QStringLiteral("Name"));
        dialog.show();
        QCoreApplication::processEvents();
        QCOMPARE(dialog.okButtonText(), AirStrings::text(Text::Ok));
        QCOMPARE(dialog.cancelButtonText(), AirStrings::text(Text::Cancel));
        dialog.hide();
    }
}

void TestAirSystemWords::aButtonItsCallerNamedKeepsItsWord()
{
    Translator::translate(QStringLiteral("sd"));
    QDialogButtonBox box(QDialogButtonBox::Ok | QDialogButtonBox::Cancel);
    box.button(QDialogButtonBox::Ok)->setText(QStringLiteral("Leave the group"));
    box.ensurePolished();
    QCOMPARE(box.button(QDialogButtonBox::Ok)->text(), QStringLiteral("Leave the group"));
    QCOMPARE(box.button(QDialogButtonBox::Cancel)->text(), AirStrings::text(Text::Cancel));
}

void TestAirSystemWords::cleanupTestCase()
{
    Translator::translate(QStringLiteral("en"));
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirSystemWords test;
    return QTest::qExec(&test, argc, argv);
}

#include "airsystemwords_test.moc"
