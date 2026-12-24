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

#include "src/widget/air/airsettingspage.h"
#include "src/core/toxid.h"
#include "src/model/air/airmessagemarks.h"
#include "src/model/air/airstart.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/settingsserializer.h"
#include "src/video/camerasource.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airmessagepopup.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QIcon>
#include <QLabel>
#include <QPointer>
#include <QStandardPaths>
#include <QTemporaryDir>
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

/** A profile that changes nothing: the page reads its name and key and is told of no change. */
class StillProfileInfo : public QObject, public IProfileInfo
{
    Q_OBJECT
public:
    bool setPassword(const QString&) override
    {
        return false;
    }
    bool deletePassword() override
    {
        return false;
    }
    bool isEncrypted() const override
    {
        return false;
    }
    void copyId() const override {}
    ToxId getSelfId() const override
    {
        return ToxId();
    }
    void changeNospam() override {}
    QString getUsername() const override
    {
        return QString();
    }
    QString getStatusMessage() const override
    {
        return QString();
    }
    void setUsername(const QString&) override {}
    void setStatusMessage(const QString&) override {}
    QString getProfileName() const override
    {
        return QStringLiteral("test");
    }
    QString getProfileFolder() const override
    {
        return QString();
    }
    RenameResult renameProfile(const QString&) override
    {
        return RenameResult::Error;
    }
    SaveResult exportProfile(const QString&) const override
    {
        return SaveResult::Error;
    }
    void removeProfile() override {}
    void logout() override {}
    void logoutToImport(const QString&) override {}
    void copyQr(const QImage&) const override {}
    SaveResult saveQr(const QImage&, const QString&) const override
    {
        return SaveResult::Error;
    }
    SetAvatarResult setAvatar(const QString&) override
    {
        return SetAvatarResult::EmptyPath;
    }
    void removeAvatar() override {}

    SIGNAL_IMPL(StillProfileInfo, idChanged, const ToxId& id)
    SIGNAL_IMPL(StillProfileInfo, usernameChanged, const QString& name)
    SIGNAL_IMPL(StillProfileInfo, statusMessageChanged, const QString& message)
};

/**
 * Gives page the full list of reactions the window gives it, where the page takes one; false where
 * it takes none (the page before the row).
 */
template <typename Page>
auto giveEveryReaction(Page& page, const QStringList& every, int)
    -> decltype(page.setReactionChoices(std::function<QStringList()>(),
                                        std::function<QIcon(const QString&)>()),
                bool())
{
    page.setReactionChoices([every] { return every; }, std::function<QIcon(const QString&)>());
    return true;
}

template <typename Page>
bool giveEveryReaction(Page&, const QStringList&, long)
{
    return false;
}

const QString thumbsUp = QStringLiteral("\U0001F44D");
const QString heart = QStringLiteral("\u2764\uFE0F");
const QString laughing = QStringLiteral("\U0001F602");
} // namespace

/**
 * KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md sections 4 and 8; PARITY-settings.md, Chats,
 * row 6): Settings > Chats > Double-click reaction, after Colored names in groups: its words in
 * English, Russian, Arabic and Chinese; at its end what a double click puts, a thumbs up at first,
 * or Off; its menu is the bar of the menu of a message, the quick reactions the rules offer now
 * (Hide emoji of living beings on and off), the full list the window gives behind its last button
 * and Off under it; a pick is kept at once in the file of the profile, and each profile keeps its
 * own.
 */
class TestQuickReactionSetting : public QObject
{
    Q_OBJECT
public:
    explicit TestQuickReactionSetting(const QString& home_)
        : home{QDir::cleanPath(home_)}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();

    void theRowStandsInChatsAfterColoredNamesInGroups();
    void itsWordsInRussianArabicAndChinese();
    void itsMenuOffersTheQuickReactionsTheRulesOfferAndOff();
    void theFullListIsTheOneTheWindowGivesIt();
    void theRowSaysWhatADoubleClickPutsNow();
    void aPickIsKeptAtOnceAndEachProfileKeepsItsOwn();

private:
    QWidget* pane(const QString& section) const;
    QWidget* row() const;
    /** The button at the end of the row, whose words are what a double click puts. */
    QAbstractButton* rowButton() const;
    QStringList labelsOf(const QWidget* widget) const;
    /** The menu of the row, once it shows; null for none. */
    AirMessagePopup* openMenu();
    /** The emoji of the bar of menu, in their order. */
    QStringList barOf(const AirMessagePopup& menu) const;
    /** Clicks the button of menu with these words, a reaction or a row; whether there was one. */
    bool pick(AirMessagePopup& menu, const QString& words) const;
    QString kept() const;

    const QString home;
    QuietMessages messages;
    StillProfileInfo info;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<AirLocal> local;
    std::unique_ptr<AirSettingsPage> page;
};

void TestQuickReactionSetting::initTestCase()
{
    // The page reads and writes the settings of the Khandaq of this computer: the test runs only when
    // they lie in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
    // The translations are a static library of their own: its resources come in by hand.
    Q_INIT_RESOURCE(translations);
}

void TestQuickReactionSetting::init()
{
    Translator::translate(QStringLiteral("en"));
    settings.reset(new Settings(messages));
    settings->setHideLivingEmoji(false);
    local.reset(new AirLocal(*settings));
    page.reset(new AirSettingsPage(*settings, nullptr, info, *local, nullptr, nullptr));
    page->resize(960, 720);
    page->show();
}

void TestQuickReactionSetting::cleanup()
{
    page.reset();
    AirStyle::instance().endPreview(false);
    AirStyle::instance().setPalette(AirTokens::Theme::Air, false);
    local.reset();
    settings.reset();
    Translator::translate(QStringLiteral("en"));
}

QWidget* TestQuickReactionSetting::pane(const QString& section) const
{
    return page->findChild<QWidget*>(QStringLiteral("settingsPane_") + section);
}

QWidget* TestQuickReactionSetting::row() const
{
    QWidget* const chats = pane(QStringLiteral("chats"));
    return chats ? chats->findChild<QWidget*>(QStringLiteral("settingsDoubleClickReaction")) : nullptr;
}

QAbstractButton* TestQuickReactionSetting::rowButton() const
{
    QWidget* const line = row();
    return line ? line->findChild<QAbstractButton*>() : nullptr;
}

QStringList TestQuickReactionSetting::labelsOf(const QWidget* widget) const
{
    QStringList words;
    if (!widget) {
        return words;
    }
    for (const QLabel* const label : widget->findChildren<QLabel*>()) {
        words.append(label->text());
    }
    return words;
}

AirMessagePopup* TestQuickReactionSetting::openMenu()
{
    QAbstractButton* const button = rowButton();
    if (!button) {
        return nullptr;
    }
    button->click();
    QPointer<AirMessagePopup> menu;
    QElapsedTimer waited;
    waited.start();
    while (!(menu = page->findChild<AirMessagePopup*>()) && waited.elapsed() < 3000) {
        QTest::qWait(20);
    }
    return menu;
}

QStringList TestQuickReactionSetting::barOf(const AirMessagePopup& menu) const
{
    QStringList emoji;
    for (const QAbstractButton* const button : menu.findChildren<QAbstractButton*>()) {
        if (qobject_cast<const AirMessageMenuRow*>(button) || button->objectName() == QLatin1String("reactionMore")
            || button->text().isEmpty()) {
            continue;
        }
        emoji.append(button->text());
    }
    return emoji;
}

bool TestQuickReactionSetting::pick(AirMessagePopup& menu, const QString& words) const
{
    for (QAbstractButton* const button : menu.findChildren<QAbstractButton*>()) {
        if (button->text() == words && button->isVisible()) {
            button->click();
            return true;
        }
    }
    return false;
}

QString TestQuickReactionSetting::kept() const
{
    return settings->property("doubleTapReaction").toString();
}

void TestQuickReactionSetting::theRowStandsInChatsAfterColoredNamesInGroups()
{
    QWidget* const line = row();
    QVERIFY2(line, "Settings > Chats has no row Double-click reaction");
    QStringList chats = labelsOf(pane(QStringLiteral("chats")));
    const int title = chats.indexOf(QStringLiteral("Double-click reaction"));
    QVERIFY(title >= 0);
    QVERIFY(title > chats.indexOf(QStringLiteral("Colored names in groups")));
    QVERIFY(title < chats.indexOf(QStringLiteral("Smileys as pictures")));
    QVERIFY(labelsOf(line).contains(
        QStringLiteral("Double-click a message to put this reaction on it, and again to remove it.")));
    QAbstractButton* const button = rowButton();
    QVERIFY(button);
    QCOMPARE(button->accessibleName(), QStringLiteral("Double-click reaction"));
    // A thumbs up for a profile that never chose one.
    QVERIFY(kept().isEmpty());
    QCOMPARE(button->text(), thumbsUp);
}

void TestQuickReactionSetting::itsWordsInRussianArabicAndChinese()
{
    QVERIFY2(row(), "Settings > Chats has no row Double-click reaction");
    settings->setProperty("doubleTapReaction", QStringLiteral("off"));
    page->refresh();
    const struct
    {
        const char* language;
        QString title;
        QString line;
        QString off;
    } languages[] = {
        {"en", QStringLiteral("Double-click reaction"),
         QStringLiteral("Double-click a message to put this reaction on it, and again to remove it."),
         QStringLiteral("Off")},
        {"ru", QStringLiteral("Реакция двойным нажатием"),
         QStringLiteral("Дважды нажмите на сообщение, чтобы поставить эту реакцию, и ещё раз, чтобы убрать её."),
         QStringLiteral("Выкл.")},
        {"ar", QStringLiteral("التفاعل بالنقر مرتين"),
         QStringLiteral("انقر مرتين على رسالة لوضع هذا التفاعل عليها، وكرّر ذلك لإزالته."),
         QStringLiteral("متوقفة")},
        {"zh_CN", QStringLiteral("双击回应"), QStringLiteral("双击消息即可添加此回应，再次双击即可取消。"),
         QStringLiteral("关闭")},
    };
    for (const auto& language : languages) {
        Translator::translate(QString::fromLatin1(language.language));
        QCoreApplication::processEvents();
        const QStringList words = labelsOf(row());
        QVERIFY2(words.contains(language.title), language.language);
        QVERIFY2(words.contains(language.line), language.language);
        QVERIFY2(rowButton() && rowButton()->text() == language.off, language.language);
        QVERIFY2(rowButton()->accessibleName() == language.title, language.language);
    }
}

void TestQuickReactionSetting::itsMenuOffersTheQuickReactionsTheRulesOfferAndOff()
{
    QVERIFY2(row(), "Settings > Chats has no row Double-click reaction");
    for (const bool hideLiving : {false, true}) {
        settings->setHideLivingEmoji(hideLiving);
        QPointer<AirMessagePopup> menu = openMenu();
        QVERIFY(menu);
        QCOMPARE(barOf(*menu), Air::quickReactions(hideLiving));
        // Without a full list from the window, no button opens one.
        QVERIFY(!menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore")));
        QStringList rows;
        for (const AirMessageMenuRow* const action : menu->actionRows()) {
            rows.append(action->text());
        }
        QCOMPARE(rows, QStringList{QStringLiteral("Off")});
        menu->close();
        QTRY_VERIFY(!menu);
    }
    settings->setHideLivingEmoji(false);

    // A pick is what the row says at once; Off too.
    QPointer<AirMessagePopup> menu = openMenu();
    QVERIFY(menu);
    QVERIFY(pick(*menu, heart));
    QTRY_COMPARE(kept(), heart);
    QTRY_VERIFY(!menu);
    QCOMPARE(rowButton()->text(), heart);
    menu = openMenu();
    QVERIFY(menu);
    QVERIFY(pick(*menu, QStringLiteral("Off")));
    QTRY_COMPARE(kept(), QStringLiteral("off"));
    QTRY_VERIFY(!menu);
    QCOMPARE(rowButton()->text(), QStringLiteral("Off"));
    // A pick of the quick reaction marked as the one chosen keeps it.
    settings->setProperty("doubleTapReaction", thumbsUp);
    page->refresh();
    menu = openMenu();
    QVERIFY(menu);
    QVERIFY(pick(*menu, thumbsUp));
    QTRY_VERIFY(!menu);
    QCOMPARE(kept(), thumbsUp);
}

void TestQuickReactionSetting::theFullListIsTheOneTheWindowGivesIt()
{
    const QString mosque = QStringLiteral("\U0001F54C");
    const QString dates = QStringLiteral("\U0001F334");
    QVERIFY2(giveEveryReaction(*page, QStringList{mosque, dates}, 0),
             "the page takes no full list of reactions from the window");
    QVERIFY2(row(), "Settings > Chats has no row Double-click reaction");
    QPointer<AirMessagePopup> menu = openMenu();
    QVERIFY(menu);
    auto* const more = menu->findChild<QAbstractButton*>(QStringLiteral("reactionMore"));
    QVERIFY(more);
    more->click();
    QWidget* const list = menu->findChild<QWidget*>(QStringLiteral("reactionList"));
    QVERIFY(list);
    // The list goes into the layout of the menu, which shows it once the events turn.
    QTRY_VERIFY(list->isVisible());
    QStringList shown;
    for (const QAbstractButton* const button : list->findChildren<QAbstractButton*>()) {
        shown.append(button->text());
    }
    QVERIFY2(shown.contains(mosque) && shown.contains(dates), qPrintable(shown.join(QLatin1Char(' '))));
    QVERIFY(pick(*menu, mosque));
    QTRY_COMPARE(kept(), mosque);
    QTRY_VERIFY(!menu);
    QCOMPARE(rowButton()->text(), mosque);
}

/**
 * The row says what a double click puts now: an emoji Hide emoji of living beings hides gives a
 * thumbs up while it is on, and comes back once it is off; the profile keeps its pick all along.
 */
void TestQuickReactionSetting::theRowSaysWhatADoubleClickPutsNow()
{
    QVERIFY2(row(), "Settings > Chats has no row Double-click reaction");
    settings->setProperty("doubleTapReaction", laughing);
    page->refresh();
    QCOMPARE(rowButton()->text(), laughing);
    settings->setHideLivingEmoji(true);
    QTRY_COMPARE(rowButton()->text(), thumbsUp);
    QCOMPARE(kept(), laughing);
    settings->setHideLivingEmoji(false);
    QTRY_COMPARE(rowButton()->text(), laughing);
}

/**
 * A pick goes into the file of the profile at once, [GUI] doubleTapReaction, not at the save of the
 * end; another profile (a space has a profile of its own) keeps its own, and the first one finds
 * its pick again.
 */
void TestQuickReactionSetting::aPickIsKeptAtOnceAndEachProfileKeepsItsOwn()
{
    QVERIFY2(row(), "Settings > Chats has no row Double-click reaction");
    const QString fire = QStringLiteral("\U0001F525");
    const QString first = QStringLiteral("khandaq-test-double-click-a");
    const QString second = QStringLiteral("khandaq-test-double-click-b");
    const auto stored = [this](const QString& name) {
        SettingsSerializer file(settings->getPaths().getSettingsDirPath() + name + QStringLiteral(".ini"), nullptr);
        file.load();
        file.beginGroup(QStringLiteral("GUI"));
        const QVariant value = file.value(QStringLiteral("doubleTapReaction"));
        file.endGroup();
        return value;
    };
    // The cores of these profiles never start; over TCP alone and without LAN discovery they open
    // no socket either.
    settings->setEnableLanDiscovery(false);
    settings->setForceTCP(true);
    CameraSource camera(*settings);
    Air::OpenFailure failure;
    // One profile is open at a time, as in the app: each closes before the next one opens.
    std::unique_ptr<Profile> profile(
        Profile::createProfile(first, QString(), *settings, nullptr, camera, messages, &failure));
    QVERIFY(profile);
    page->refresh();
    QCOMPARE(rowButton()->text(), thumbsUp);
    QPointer<AirMessagePopup> menu = openMenu();
    QVERIFY(menu);
    QVERIFY(pick(*menu, fire));
    QTRY_COMPARE(kept(), fire);
    QTRY_VERIFY(!menu);
    settings->sync();
    QCOMPARE(stored(first).toString(), fire);
    profile.reset();

    profile.reset(
        Profile::createProfile(second, QString(), *settings, nullptr, camera, messages, &failure));
    QVERIFY(profile);
    page->refresh();
    QVERIFY(kept().isEmpty());
    QCOMPARE(rowButton()->text(), thumbsUp);
    menu = openMenu();
    QVERIFY(menu);
    QVERIFY(pick(*menu, heart));
    QTRY_COMPARE(kept(), heart);
    QTRY_VERIFY(!menu);
    settings->sync();
    QCOMPARE(stored(second).toString(), heart);
    QCOMPARE(stored(first).toString(), fire);
    profile.reset();

    profile.reset(
        Profile::loadProfile(first, QString(), *settings, nullptr, camera, messages, &failure));
    QVERIFY(profile);
    page->refresh();
    QCOMPARE(kept(), fire);
    QCOMPARE(rowButton()->text(), fire);
    profile.reset();
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The page keeps its settings in the home folder: the test gets a home of its own, which goes
    // with it (CFFIXED_USER_HOME for the folders macOS gives: a test makes a profile there).
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestQuickReactionSetting test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "quickreactionsetting_test.moc"
