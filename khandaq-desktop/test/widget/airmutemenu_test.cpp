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

#include "src/model/air/airsounds.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmutemenu.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QAction>
#include <QApplication>
#include <QDateTime>
#include <QDateTimeEdit>
#include <QDir>
#include <QLabel>
#include <QMenu>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

namespace {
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

const ToxPk chatKey(QByteArray(32, '\x5a'));

/** The words of the items of menu, separators and submenus left out. */
QStringList itemsOf(const QMenu& menu)
{
    QStringList items;
    for (const QAction* const action : menu.actions()) {
        if (!action->isSeparator() && action->menu() == nullptr) {
            items.append(action->text());
        }
    }
    return items;
}

QAction* itemOf(const QMenu& menu, const QString& words)
{
    for (QAction* const action : menu.actions()) {
        if (action->text() == words) {
            return action;
        }
    }
    return nullptr;
}

/** The dialog of Until a date and time over window, if one shows. */
QWidget* pickerOver(const QWidget& window)
{
    for (QWidget* const child : window.findChildren<QWidget*>()) {
        if (child->isVisible() && child->findChild<QDateTimeEdit*>(QStringLiteral("muteUntilField"))) {
            return child;
        }
    }
    return nullptr;
}
} // namespace

/**
 * KHANDAQ (sounds v2, 30.11.2026): Mute notifications of a chat's menus (docs/SOUNDS.md, rules 11
 * and 15), on the store AirLocal keeps: what it offers, and what each item keeps.
 */
class TestAirMuteMenu : public QObject
{
    Q_OBJECT
public:
    explicit TestAirMuteMenu(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void aChatHeardOffersTheTimesAndForever();
    void eachTimeMutesFromTheMomentItIsPicked_data();
    void eachTimeMutesFromTheMomentItIsPicked();
    void foreverMutesForGood();
    void aMutedChatOffersUnmuteFirst();
    void aTimeThatRanOutOffersNoUnmute();
    void aPickedTimeMutesUntilThen();
    void aPickedTimeNotLaterThanNowIsRefused();
    // Rule 10: a chat's own sound.
    void chooseSoundListsDefaultTheSetsAndNoSound();
    void aPickedSoundIsKeptAndPlayed();
    void defaultPlaysTheSetOfTheSettings();
    void noSoundStopsThePreview();
    void turnOffSoundIsNoSoundAndBack();
    void theDossierSaysUntilWhenItIsMuted();

private:
    QMenu& menuFor();
    QMenu* chooseSound();

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<AirLocal> local;
    std::unique_ptr<QMenu> menu;
    std::unique_ptr<QWidget> window;
    /** What the menus asked Widget to play (a set), "stop", in order. */
    QStringList played;
};

void TestAirMuteMenu::initTestCase()
{
    // AirLocal keeps its store through the settings of the Khandaq of this computer: the test runs
    // only when they lie in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
}

void TestAirMuteMenu::init()
{
    settings.reset(new Settings(messages));
    local.reset(new AirLocal(*settings));
    window.reset(new QWidget());
    window->resize(480, 640);
    window->show();
    played.clear();
    AirMuteMenu::setSounds({[] { return QStringLiteral("wood"); },
                            [this](const QString& set) { played.append(set); },
                            [this] { played.append(QStringLiteral("stop")); }});
}

void TestAirMuteMenu::cleanup()
{
    AirMuteMenu::setSounds({});
    menu.reset();
    window.reset();
    local.reset();
    settings.reset();
}

QMenu& TestAirMuteMenu::menuFor()
{
    menu.reset(new QMenu());
    AirMuteMenu::fill(*menu, AirMuteMenu::Chat{local.get(), chatKey}, window.get());
    return *menu;
}

QMenu* TestAirMuteMenu::chooseSound()
{
    for (const QAction* const action : menuFor().actions()) {
        if (action->menu() != nullptr && action->text() == QStringLiteral("Choose sound")) {
            return action->menu();
        }
    }
    return nullptr;
}

void TestAirMuteMenu::aChatHeardOffersTheTimesAndForever()
{
    QCOMPARE(itemsOf(menuFor()),
             QStringList({QStringLiteral("Turn off sound"), QStringLiteral("For 1 hour"),
                          QStringLiteral("For 8 hours"), QStringLiteral("For 12 hours"),
                          QStringLiteral("For 1 day"), QStringLiteral("For 3 days"),
                          QStringLiteral("Until a date and time"), QStringLiteral("Forever")}));
    // Nothing is muted until an item is picked.
    QCOMPARE(local->mutedUntil(chatKey), qint64{0});
}

void TestAirMuteMenu::eachTimeMutesFromTheMomentItIsPicked_data()
{
    QTest::addColumn<QString>("item");
    QTest::addColumn<qint64>("seconds");
    QTest::newRow("1 hour") << QStringLiteral("For 1 hour") << qint64{3600};
    QTest::newRow("8 hours") << QStringLiteral("For 8 hours") << qint64{28800};
    QTest::newRow("12 hours") << QStringLiteral("For 12 hours") << qint64{43200};
    QTest::newRow("1 day") << QStringLiteral("For 1 day") << qint64{86400};
    QTest::newRow("3 days") << QStringLiteral("For 3 days") << qint64{259200};
}

void TestAirMuteMenu::eachTimeMutesFromTheMomentItIsPicked()
{
    QFETCH(QString, item);
    QFETCH(qint64, seconds);
    QAction* const action = itemOf(menuFor(), item);
    QVERIFY(action != nullptr);
    const qint64 before = QDateTime::currentSecsSinceEpoch();
    action->trigger();
    const qint64 after = QDateTime::currentSecsSinceEpoch();
    const qint64 until = local->mutedUntil(chatKey);
    QVERIFY2(until >= before + seconds && until <= after + seconds, qPrintable(QString::number(until)));
    QVERIFY(local->isMuted(chatKey));
}

void TestAirMuteMenu::foreverMutesForGood()
{
    QAction* const action = itemOf(menuFor(), QStringLiteral("Forever"));
    QVERIFY(action != nullptr);
    action->trigger();
    QCOMPARE(local->mutedUntil(chatKey), Air::Sounds::mutedForever);
    QVERIFY(local->isMuted(chatKey));
}

void TestAirMuteMenu::aMutedChatOffersUnmuteFirst()
{
    local->setMutedUntil(chatKey, QDateTime::currentSecsSinceEpoch() + 3600);
    const QStringList items = itemsOf(menuFor());
    QCOMPARE(items.value(0), QStringLiteral("Unmute"));
    QCOMPARE(items.mid(1).size(), 8);
    itemOf(*menu, QStringLiteral("Unmute"))->trigger();
    QCOMPARE(local->mutedUntil(chatKey), qint64{0});
    QVERIFY(!local->isMuted(chatKey));
    // Muted for good, as the dossier's switch does.
    local->setMuted(chatKey, true);
    QCOMPARE(itemsOf(menuFor()).value(0), QStringLiteral("Unmute"));
}

void TestAirMuteMenu::aTimeThatRanOutOffersNoUnmute()
{
    // Nothing ran when it ran out: the menu reads it with the clock of the moment.
    local->setMutedUntil(chatKey, QDateTime::currentSecsSinceEpoch() - 60);
    QVERIFY(!local->isMuted(chatKey));
    QVERIFY(!itemsOf(menuFor()).contains(QStringLiteral("Unmute")));
}

void TestAirMuteMenu::aPickedTimeMutesUntilThen()
{
    itemOf(menuFor(), QStringLiteral("Until a date and time"))->trigger();
    QWidget* const picker = pickerOver(*window);
    QVERIFY(picker != nullptr);
    auto* const field = picker->findChild<QDateTimeEdit*>(QStringLiteral("muteUntilField"));
    // An hour from now, on the minute, to start with.
    QVERIFY(field->dateTime() > QDateTime::currentDateTime());
    const QDateTime picked = QDateTime::currentDateTime().addDays(2);
    field->setDateTime(picked);
    picker->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QCOMPARE(local->mutedUntil(chatKey), field->dateTime().toSecsSinceEpoch());
    QVERIFY(local->mutedUntil(chatKey) > QDateTime::currentSecsSinceEpoch() + 86400);
}

void TestAirMuteMenu::aPickedTimeNotLaterThanNowIsRefused()
{
    // The field takes no time before the moment it opened; that moment is past when the verb comes.
    itemOf(menuFor(), QStringLiteral("Until a date and time"))->trigger();
    QWidget* const picker = pickerOver(*window);
    QVERIFY(picker != nullptr);
    auto* const field = picker->findChild<QDateTimeEdit*>(QStringLiteral("muteUntilField"));
    field->setDateTime(field->minimumDateTime());
    QTest::qWait(1100);
    picker->findChild<AirButton*>(QStringLiteral("dialogConfirm"))->click();
    QCOMPARE(local->mutedUntil(chatKey), qint64{0});
    bool said = false;
    for (const QLabel* const label : window->findChildren<QLabel*>()) {
        said = said || label->text() == QStringLiteral("Pick a time later than now");
    }
    QVERIFY(said);
}

void TestAirMuteMenu::chooseSoundListsDefaultTheSetsAndNoSound()
{
    // Choose sound comes before the times, after Unmute.
    QCOMPARE(menuFor().actions().value(0)->text(), QStringLiteral("Choose sound"));
    QMenu* const sounds = chooseSound();
    QVERIFY(sounds != nullptr);
    QCOMPARE(itemsOf(*sounds),
             QStringList({QStringLiteral("Default (Wood)"), QStringLiteral("Drops"),
                          QStringLiteral("Clicks"), QStringLiteral("Wood"), QStringLiteral("Paper"),
                          QStringLiteral("Bubbles"), QStringLiteral("No sound")}));
    QStringList checked;
    for (const QAction* const action : sounds->actions()) {
        if (action->isChecked()) {
            checked.append(action->text());
        }
    }
    QCOMPARE(checked, QStringList({QStringLiteral("Default (Wood)")}));
    // A set of a newer version kept with the chat plays as Drops, which is checked.
    local->setChatSound(chatKey, QStringLiteral("glass"));
    QVERIFY(itemOf(*chooseSound(), QStringLiteral("Drops"))->isChecked());
    local->setChatSound(chatKey, QStringLiteral("none"));
    QVERIFY(itemOf(*chooseSound(), QStringLiteral("No sound"))->isChecked());
}

void TestAirMuteMenu::aPickedSoundIsKeptAndPlayed()
{
    itemOf(*chooseSound(), QStringLiteral("Paper"))->trigger();
    QCOMPARE(local->chatSound(chatKey), QStringLiteral("paper"));
    QCOMPARE(played, QStringList({QStringLiteral("paper")}));
    // The one chosen plays again.
    QVERIFY(itemOf(*chooseSound(), QStringLiteral("Paper"))->isChecked());
    itemOf(*chooseSound(), QStringLiteral("Paper"))->trigger();
    QCOMPARE(played.size(), 2);
    // It changes nothing of the mute.
    QCOMPARE(local->mutedUntil(chatKey), qint64{0});
}

void TestAirMuteMenu::defaultPlaysTheSetOfTheSettings()
{
    local->setChatSound(chatKey, QStringLiteral("clicks"));
    itemOf(*chooseSound(), QStringLiteral("Default (Wood)"))->trigger();
    QVERIFY(local->chatSound(chatKey).isEmpty());
    QCOMPARE(played, QStringList({QStringLiteral("wood")}));
}

void TestAirMuteMenu::noSoundStopsThePreview()
{
    itemOf(*chooseSound(), QStringLiteral("No sound"))->trigger();
    QCOMPARE(local->chatSound(chatKey), QStringLiteral("none"));
    QCOMPARE(played, QStringList({QStringLiteral("stop")}));
}

void TestAirMuteMenu::turnOffSoundIsNoSoundAndBack()
{
    local->setChatSound(chatKey, QStringLiteral("bubbles"));
    itemOf(menuFor(), QStringLiteral("Turn off sound"))->trigger();
    QCOMPARE(local->chatSound(chatKey), QStringLiteral("none"));
    QVERIFY(!itemsOf(menuFor()).contains(QStringLiteral("Turn off sound")));
    itemOf(*menu, QStringLiteral("Turn on sound"))->trigger();
    QVERIFY(local->chatSound(chatKey).isEmpty());
    // Neither plays anything, nor mutes.
    QVERIFY(played.isEmpty());
    QVERIFY(!local->isMuted(chatKey));
}

/**
 * KHANDAQ (10.12.2026, docs/SOUNDS.md rules 11 and 16): the line under Mute notifications in a
 * dossier: On, Sound off, Muted until the clock time of a mute that ends today or the date and time
 * of a later one, Muted for good; a mute that ended is none. It changes by itself at the end of a
 * mute for a time, and at no other moment.
 */
void TestAirMuteMenu::theDossierSaysUntilWhenItIsMuted()
{
    using AirStrings::Text;
    const QLocale locale(QLocale::English, QLocale::UnitedKingdom);
    const QDateTime noon(QDate(2026, 12, 10), QTime(12, 0));
    const qint64 now = noon.toSecsSinceEpoch();
    const QString none = QString::fromLatin1(Air::Sounds::noSound);
    QCOMPARE(AirMuteMenu::stateText(0, QString(), now, locale), AirStrings::text(Text::NotificationsOn));
    QCOMPARE(AirMuteMenu::stateText(0, QStringLiteral("wood"), now, locale),
             AirStrings::text(Text::NotificationsOn));
    QCOMPARE(AirMuteMenu::stateText(0, none, now, locale), AirStrings::text(Text::NotificationsSoundOff));
    const QDateTime evening(noon.date(), QTime(18, 30));
    QCOMPARE(AirMuteMenu::stateText(evening.toSecsSinceEpoch(), QString(), now, locale),
             AirStrings::text(Text::NotificationsMutedUntil)
                 .arg(locale.toString(QTime(18, 30), QLocale::ShortFormat)));
    const QDateTime later = noon.addDays(3);
    QCOMPARE(AirMuteMenu::stateText(later.toSecsSinceEpoch(), none, now, locale),
             AirStrings::text(Text::NotificationsMutedUntil)
                 .arg(locale.toString(later, QLocale::ShortFormat)));
    QCOMPARE(AirMuteMenu::stateText(Air::Sounds::mutedForever, QString(), now, locale),
             AirStrings::text(Text::NotificationsMuted));
    QCOMPARE(AirMuteMenu::stateText(now - 1, none, now, locale),
             AirStrings::text(Text::NotificationsSoundOff));
    QCOMPARE(AirMuteMenu::stateChangesAt(evening.toSecsSinceEpoch(), now), evening.toSecsSinceEpoch());
    QCOMPARE(AirMuteMenu::stateChangesAt(Air::Sounds::mutedForever, now), qint64{0});
    QCOMPARE(AirMuteMenu::stateChangesAt(now, now), qint64{0});
    QCOMPARE(AirMuteMenu::stateChangesAt(0, now), qint64{0});
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // AirLocal keeps its store through the settings of the home folder: the test gets a home of
    // its own, which goes with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestAirMuteMenu test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airmutemenu_test.moc"
