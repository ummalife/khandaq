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
#include <QFile>
#include <QRegularExpression>
#include <QtTest/QtTest>

/**
 * KHANDAQ (task 19C, G-08): the menu of a row of the list says Remove contact and Leave the group,
 * the words of the phones in the four languages, no longer qTox's Remove friend and Quit group. The
 * menus are built by FriendWidget and GroupWidget with a whole chat behind them, so their code is
 * read; the words are read from the translations and from the iOS catalogues.
 */
class TestListMenu : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void cleanupTestCase();
    void theMenusTakeTheWordsOfThePhones();
    void theWordsAreThoseOfIosInEveryLanguage();

private:
    static QString read(const QString& path);
    /** The words of key in the iOS catalogue of language (en, ru, ar, zh). */
    static QString onIos(const QString& language, const QString& key);
};

QString TestListMenu::read(const QString& path)
{
    QFile file(QStringLiteral(KHANDAQ_REPOSITORY) + QLatin1Char('/') + path);
    if (!file.open(QIODevice::ReadOnly)) {
        return QString();
    }
    return QString::fromUtf8(file.readAll());
}

QString TestListMenu::onIos(const QString& language, const QString& key)
{
    const QString catalogue =
        read(QStringLiteral("khandaq-ios/Antidote/%1.lproj/Localizable.strings").arg(language));
    const QRegularExpression line(QStringLiteral("^\"%1\" = \"(.*)\";$")
                                      .arg(QRegularExpression::escape(key)),
                                  QRegularExpression::MultilineOption);
    return line.match(catalogue).captured(1);
}

void TestListMenu::initTestCase()
{
    Q_INIT_RESOURCE(translations);
}

void TestListMenu::cleanupTestCase()
{
    Translator::translate(QStringLiteral("en"));
}

void TestListMenu::theMenusTakeTheWordsOfThePhones()
{
    const QString friendMenu = read(QStringLiteral("khandaq-desktop/src/widget/friendwidget.cpp"));
    const QString groupMenu = read(QStringLiteral("khandaq-desktop/src/widget/groupwidget.cpp"));
    QVERIFY(!friendMenu.isEmpty());
    QVERIFY(!groupMenu.isEmpty());
    QVERIFY(friendMenu.contains(
        QStringLiteral("menu.addAction(AirStrings::text(AirStrings::Text::ContactRemove))")));
    QVERIFY(groupMenu.contains(
        QStringLiteral("menu.addAction(AirStrings::text(AirStrings::Text::GroupLeave))")));
    QVERIFY(!friendMenu.contains(QStringLiteral("\"Remove friend\"")));
    QVERIFY(!groupMenu.contains(QStringLiteral("\"Quit group\"")));
}

void TestListMenu::theWordsAreThoseOfIosInEveryLanguage()
{
    // The language of the desktop, and the folder of the same language on iOS.
    const QList<QPair<QString, QString>> languages = {
        {QStringLiteral("en"), QStringLiteral("en")},
        {QStringLiteral("ru"), QStringLiteral("ru")},
        {QStringLiteral("ar"), QStringLiteral("ar")},
        {QStringLiteral("zh_CN"), QStringLiteral("zh")}};
    for (const auto& language : languages) {
        Translator::translate(language.first);
        const QString remove = onIos(language.second, QStringLiteral("air_menu_remove_contact"));
        const QString leave = onIos(language.second, QStringLiteral("air_group_leave"));
        QVERIFY2(!remove.isEmpty() && !leave.isEmpty(), qPrintable(language.first));
        QCOMPARE(AirStrings::text(AirStrings::Text::ContactRemove), remove);
        QCOMPARE(AirStrings::text(AirStrings::Text::GroupLeave), leave);
    }
}

int main(int argc, char* argv[])
{
    // The translator sets the direction of the application: a platform, not a screen.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestListMenu test;
    return QTest::qExec(&test, argc, argv);
}
#include "listmenu_test.moc"
