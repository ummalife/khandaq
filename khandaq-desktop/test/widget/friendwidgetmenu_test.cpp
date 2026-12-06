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

#include "src/widget/friendwidget.h"

#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/grouplist.h"
#include "src/model/chatroom/friendchatroom.h"
#include "src/model/chatroom/groupchatroom.h"
#include "src/model/dialogs/idialogsmanager.h"
#include "src/model/friend.h"
#include "src/model/group.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/groupwidget.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include "mock/mockcoreidhandler.h"
#include "mock/mockgroupquery.h"

#include <QAction>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QMenu>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QTimer>
#include <QtTest/QtTest>

#include <functional>
#include <memory>

namespace {
/** Shows no dialog: a Settings needs someone to report to, and the test has nobody to ask. */
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** No separate windows: every chat is in the main one. */
class NoDialogs : public IDialogsManager
{
public:
    IDialogs* getFriendDialogs(const ToxPk&) const override
    {
        return nullptr;
    }
    IDialogs* getGroupDialogs(const GroupId&) const override
    {
        return nullptr;
    }
};

/**
 * The menu act opens: its items as their texts ("-" for a separator), the menus under them after
 * a ">" and the item to trigger, picked by its text, triggered as the menu shows and closes it.
 */
QStringList menuOpenedBy(const std::function<void()>& act, const QString& trigger = QString(),
                         int waitMs = 3000)
{
    QStringList texts;
    bool seen = false;
    QTimer poll;
    poll.setInterval(10);
    QObject::connect(&poll, &QTimer::timeout, [&texts, &seen, &trigger] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu || seen) {
            return;
        }
        seen = true;
        QAction* picked = nullptr;
        for (QAction* const action : menu->actions()) {
            texts.append(action->isSeparator() ? QStringLiteral("-") : action->text());
            if (action->menu()) {
                for (const QAction* const inner : action->menu()->actions()) {
                    texts.append(QStringLiteral(">") + inner->text());
                }
            }
            if (!trigger.isEmpty() && action->text() == trigger) {
                picked = action;
            }
        }
        menu->close();
        if (picked) {
            picked->trigger();
        }
    });
    poll.start();
    act();
    QElapsedTimer waited;
    waited.start();
    while (!seen && waited.elapsed() < waitMs) {
        QTest::qWait(10);
    }
    poll.stop();
    return texts;
}
} // namespace

/**
 * KHANDAQ (task 19A, 03.12.2026): the menu of a person's row in the chat list offers what the app
 * does: no circles, which the list shows nowhere, and "Show details" opens the dossier of the chat.
 */
class TestFriendWidgetMenu : public QObject
{
    Q_OBJECT
public:
    explicit TestFriendWidgetMenu(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void theMenuOffersNoCircles();
    void showDetailsAsksForTheDossier();
    void wallpaperFollowsPinMuteAndFavourite();
    void aGroupsMenuOffersWallpaperToo();
    void menuShots();

private:
    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    Style style;
    NoDialogs dialogs;
    GroupList groupList;
};

void TestFriendWidgetMenu::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: it is made
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    settings.reset(new Settings(messages));
    // The translations are a static library of their own: its resources come in by hand.
    Q_INIT_RESOURCE(translations);
}

void TestFriendWidgetMenu::cleanupTestCase()
{
    settings.reset();
}

void TestFriendWidgetMenu::theMenuOffersNoCircles()
{
    Friend amina(0, ToxPk(QByteArray(ToxPk::size, '\x42')), QString(), QStringLiteral("Amina"));
    const auto chatroom = std::make_shared<FriendChatroom>(&amina, &dialogs, *settings, groupList);
    FriendWidget row(chatroom, false, *settings, style);
    row.resize(320, 64);
    row.show();
    QVERIFY(QTest::qWaitForWindowExposed(&row));

    const QStringList items = menuOpenedBy([&row] { row.showContextMenu(QPoint(10, 10)); });
    QVERIFY2(!items.isEmpty(), "no menu opened");
    QVERIFY2(items.contains(QStringLiteral("Show details")), qPrintable(items.join(QLatin1Char('|'))));
    for (const QString& item : items) {
        QVERIFY2(!item.contains(QStringLiteral("circle"), Qt::CaseInsensitive),
                 qPrintable(items.join(QLatin1Char('|'))));
    }
}

/** "Show details" asks for the dossier of the chat (Widget opens it), not a window of its own. */
void TestFriendWidgetMenu::showDetailsAsksForTheDossier()
{
    Friend amina(0, ToxPk(QByteArray(ToxPk::size, '\x43')), QString(), QStringLiteral("Amina"));
    const auto chatroom = std::make_shared<FriendChatroom>(&amina, &dialogs, *settings, groupList);
    FriendWidget row(chatroom, false, *settings, style);
    row.resize(320, 64);
    row.show();
    QVERIFY(QTest::qWaitForWindowExposed(&row));
    QSignalSpy asked(&row, &FriendWidget::detailsRequested);

    const QStringList items = menuOpenedBy([&row] { row.showContextMenu(QPoint(10, 10)); },
                                           QStringLiteral("Show details"));
    QVERIFY2(items.contains(QStringLiteral("Show details")), qPrintable(items.join(QLatin1Char('|'))));
    QTRY_COMPARE(asked.count(), 1);
    QCOMPARE(asked.first().first().value<FriendWidget*>(), &row);
}

namespace {
/**
 * The first items of the menu of a chat's row in the list (Widget::showAirEntryMenu): Pin, Mute, Favourite, in the
 * words of the language of the moment.
 */
struct Leading
{
    QAction pin{AirStrings::text(AirStrings::Text::ChatPin)};
    QAction mute{AirStrings::text(AirStrings::Text::MuteNotifications)};
    QAction favourite{AirStrings::text(AirStrings::Text::AddFavorite)};
    QList<QAction*> all()
    {
        return {&pin, &mute, &favourite};
    }
    /** Pin, Mute, Favourite, then Wallpaper and the separator after it. */
    QStringList withWallpaper() const
    {
        return {pin.text(), mute.text(), favourite.text(),
                AirStrings::text(AirStrings::Text::WallpaperMenu), QStringLiteral("-")};
    }
};
} // namespace

/**
 * KHANDAQ (task 16, stage 3, part 2): Wallpaper stands in a person's menu right after Pin, Mute and
 * Favourite (design/DESIGN.md, "A wallpaper for one chat, in detail") and asks Widget to open the
 * chat with its Wallpaper page.
 */
void TestFriendWidgetMenu::wallpaperFollowsPinMuteAndFavourite()
{
    Friend amina(0, ToxPk(QByteArray(ToxPk::size, '\x44')), QString(), QStringLiteral("Amina"));
    const auto chatroom = std::make_shared<FriendChatroom>(&amina, &dialogs, *settings, groupList);
    FriendWidget row(chatroom, false, *settings, style);
    row.resize(320, 64);
    row.show();
    QVERIFY(QTest::qWaitForWindowExposed(&row));
    QSignalSpy asked(&row, &FriendWidget::wallpaperRequested);
    Leading leading;
    const QStringList items =
        menuOpenedBy([&row, &leading] { row.showContextMenu(QPoint(10, 10), leading.all()); },
                     QStringLiteral("Wallpaper"));
    QCOMPARE(items.mid(0, 5), leading.withWallpaper());
    QCOMPARE(items.count(QStringLiteral("Wallpaper")), 1);
    QTRY_COMPARE(asked.count(), 1);
    QCOMPARE(asked.first().first().value<FriendWidget*>(), &row);
}

/** A group's menu: Wallpaper after Pin, Mute and Favourite as well, asking for the group's page. */
void TestFriendWidgetMenu::aGroupsMenuOffersWallpaperToo()
{
    MockGroupQuery groupQuery;
    MockCoreIdHandler idHandler;
    FriendList friendList;
    Group group(0, GroupId(QByteArray(GroupId::size, '\x45')), QStringLiteral("Study circle"), false,
                QStringLiteral("selfName"), groupQuery, idHandler, friendList);
    const auto chatroom = std::make_shared<GroupChatroom>(&group, &dialogs, friendList);
    GroupWidget row(chatroom, false, *settings, style);
    row.resize(320, 64);
    row.show();
    QVERIFY(QTest::qWaitForWindowExposed(&row));
    QSignalSpy asked(&row, &GroupWidget::wallpaperRequested);
    Leading leading;
    const QStringList items =
        menuOpenedBy([&row, &leading] { row.showContextMenu(QPoint(10, 10), leading.all()); },
                     QStringLiteral("Wallpaper"));
    QCOMPARE(items.mid(0, 5), leading.withWallpaper());
    QTRY_COMPARE(asked.count(), 1);
    QCOMPARE(asked.first().first().value<GroupWidget*>(), &row);
}

/** The menu of a person's row with Wallpaper, English and Arabic, into KHANDAQ_THEME_SHOTS. */
void TestFriendWidgetMenu::menuShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        Friend amina(0, ToxPk(QByteArray(ToxPk::size, '\x46')), QString(), QStringLiteral("Amina"));
        const auto chatroom = std::make_shared<FriendChatroom>(&amina, &dialogs, *settings, groupList);
        FriendWidget row(chatroom, false, *settings, style);
        row.setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                               : Qt::LeftToRight);
        row.resize(320, 64);
        row.show();
        QVERIFY(QTest::qWaitForWindowExposed(&row));
        Leading leading;
        QImage shot;
        QTimer poll;
        poll.setInterval(20);
        QObject::connect(&poll, &QTimer::timeout, [&shot] {
            auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
            if (!menu || !shot.isNull()) {
                return;
            }
            shot = menu->grab().toImage();
            menu->close();
        });
        poll.start();
        row.showContextMenu(QPoint(10, 10), leading.all());
        poll.stop();
        QVERIFY(!shot.isNull());
        QVERIFY(shot.save(QDir(folder).filePath(
            QStringLiteral("menu-friend-%1.png").arg(QLatin1String(language)))));
    }
    Translator::translate(QStringLiteral("en"));
}

int main(int argc, char* argv[])
{
    // The row needs a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // A Settings reads and writes the settings of the home folder: the test gets a home of its own,
    // which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestFriendWidgetMenu test(home.isValid() ? home.path() : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "friendwidgetmenu_test.moc"
