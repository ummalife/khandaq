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

// KHANDAQ (task 19C, SET-06): Settings lists the sections of every client, in their order and under
// their names in the four languages (design/DESIGN.md, "Settings on the phone"), and each section
// holds its own rows.

#include "src/widget/air/airsettingspage.h"

#include "src/core/toxid.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airtypescale.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airtextpreview.h"
#include "src/widget/air/airthemecards.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/style.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QApplication>
#include <QDesktopServices>
#include <QDir>
#include <QElapsedTimer>
#include <QGraphicsView>
#include <QImage>
#include <QLabel>
#include <QLayout>
#include <QLocale>
#include <QMenu>
#include <QSpinBox>
#include <QStandardPaths>
#include <QSysInfo>
#include <QTemporaryDir>
#include <QTimer>
#include <QUrl>
#include <QUrlQuery>
#include <QtTest/QtTest>

#include <memory>
#include <utility>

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

/** IProfileInfo without a Tox: Settings asks it nothing until Export or Import is pressed. */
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

/** Where the page asked the system to open a link, in order. */
class OpenedLinks : public QObject
{
    Q_OBJECT
public:
    QList<QUrl> links;

public slots:
    void open(const QUrl& url)
    {
        links.append(url);
    }
};

const QStringList sectionNames = {
    QStringLiteral("appearance"), QStringLiteral("notifications"), QStringLiteral("sounds"),
    QStringLiteral("privacy"),    QStringLiteral("chats"),         QStringLiteral("data"),
    QStringLiteral("calls"),      QStringLiteral("transfer"),      QStringLiteral("network"),
    QStringLiteral("window"),     QStringLiteral("help"),          QStringLiteral("about")};
} // namespace

class TestAirSettingsPage : public QObject
{
    Q_OBJECT
public:
    explicit TestAirSettingsPage(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void listsTheSectionsOfEveryClientInTheirOrder();
    void namesTheSectionsAsThePhonesDoInEveryLanguage();
    void eachSectionHoldsItsOwnRows();
    void statusChangesAreNoSettingAnyMore();
    void privacyListsReadReceiptsFirst();
    void theLockLeadsPrivacyAndShowsItsRowsOnceSet();
    void theLanguageIsARowOfTheListAfterAppearance();
    void theLanguageIsMatchSystemThenTheFourLanguages();
    void helpOpensTheQuestionsAndTheReport();
    void theLicencesAreLicensesInEveryLanguage();
    void theTextSettingsAreChosenOverTheirPreview();
    void theFacePerScriptIsChosenUnderAppearance();
    void textPreviewShots();
    void theThemesStandUnderTheMode();
    void aCardPreviewsAndOnlyApplyWritesIt();
    void leavingAppearanceCancelsAPreview();
    void theModeAndBlackKeepAPreview();
    void restoreAsksAndPutsTheDefaultsBack();
    void themeShots();
    void aThemeSwitchTakesWhatAModeSwitchDoes();

private:
    QStringList shownSections() const;
    QAbstractButton* languageRow() const;
    /** The choices of Language, the checked one marked " *"; then pick, or close for -1. */
    QStringList openLanguages(int pick);
    QStringList wordsIn(const QString& section) const;
    QWidget* pane(const QString& section) const;

    const QString home;
    QuietMessages messages;
    StillProfileInfo info;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<AirLocal> local;
    std::unique_ptr<AirSettingsPage> page;
};

void TestAirSettingsPage::initTestCase()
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

void TestAirSettingsPage::init()
{
    Translator::translate(QStringLiteral("en"));
    settings.reset(new Settings(messages));
    local.reset(new AirLocal(*settings));
    page.reset(new AirSettingsPage(*settings, nullptr, info, *local, nullptr, nullptr));
    page->resize(960, 720);
    page->show();
}

void TestAirSettingsPage::cleanup()
{
    page.reset();
    // A test that follows its settings leaves the palette as it found it: Air, light.
    AirStyle::instance().endPreview(false);
    AirStyle::instance().setPalette(AirTokens::Theme::Air, false);
    local.reset();
    settings.reset();
    Translator::translate(QStringLiteral("en"));
}

QStringList TestAirSettingsPage::shownSections() const
{
    QStringList shown;
    for (const QAbstractButton* const button : page->findChildren<QAbstractButton*>()) {
        if (button->objectName().startsWith(QStringLiteral("settingsSection_"))) {
            shown.append(button->text());
        }
    }
    return shown;
}

QWidget* TestAirSettingsPage::pane(const QString& section) const
{
    return page->findChild<QWidget*>(QStringLiteral("settingsPane_") + section);
}

QStringList TestAirSettingsPage::wordsIn(const QString& section) const
{
    QStringList words;
    QWidget* const holder = pane(section);
    if (!holder) {
        return words;
    }
    for (const QLabel* const label : holder->findChildren<QLabel*>()) {
        words.append(label->text());
    }
    for (const QAbstractButton* const button : holder->findChildren<QAbstractButton*>()) {
        words.append(button->text());
    }
    return words;
}

void TestAirSettingsPage::listsTheSectionsOfEveryClientInTheirOrder()
{
    QStringList names;
    for (const QAbstractButton* const button : page->findChildren<QAbstractButton*>()) {
        if (button->objectName().startsWith(QStringLiteral("settingsSection_"))) {
            names.append(button->objectName().mid(QStringLiteral("settingsSection_").size()));
        }
    }
    QCOMPARE(names, sectionNames);
    QCOMPARE(shownSections(),
             QStringList({QStringLiteral("Appearance"), QStringLiteral("Notifications"),
                          QStringLiteral("Sounds"), QStringLiteral("Privacy"), QStringLiteral("Chats"),
                          QStringLiteral("Data and storage"), QStringLiteral("Calls"),
                          QStringLiteral("Profile transfer"), QStringLiteral("Network"),
                          QStringLiteral("Startup"), QStringLiteral("Help"), QStringLiteral("About")}));

    // The walk opens each by its name, and the section shown is the one asked for.
    for (int index = 0; index < sectionNames.size(); ++index) {
        AirSettingsPage::Section section = AirSettingsPage::Section::About;
        QVERIFY2(AirSettingsPage::sectionNamed(sectionNames.at(index), &section),
                 qPrintable(sectionNames.at(index)));
        QCOMPARE(static_cast<int>(section), index);
        page->showSection(section);
        QCOMPARE(page->currentSection(), section);
    }
}

void TestAirSettingsPage::namesTheSectionsAsThePhonesDoInEveryLanguage()
{
    const QList<QPair<QString, QStringList>> languages = {
        {QStringLiteral("ru"),
         {QStringLiteral("Оформление"), QStringLiteral("Уведомления"), QStringLiteral("Звуки"),
          QStringLiteral("Приватность"), QStringLiteral("Чаты"), QStringLiteral("Данные и память"),
          QStringLiteral("Звонки"), QStringLiteral("Перенос профиля"), QStringLiteral("Сеть"),
          QStringLiteral("Запуск"), QStringLiteral("Помощь"), QStringLiteral("О приложении")}},
        {QStringLiteral("ar"),
         {QStringLiteral("المظهر"), QStringLiteral("الإشعارات"), QStringLiteral("الأصوات"),
          QStringLiteral("الخصوصية"), QStringLiteral("المحادثات"), QStringLiteral("البيانات والتخزين"),
          QStringLiteral("المكالمات"), QStringLiteral("نقل الملف الشخصي"), QStringLiteral("الشبكة"),
          QStringLiteral("التشغيل"), QStringLiteral("المساعدة"), QStringLiteral("حول التطبيق")}},
        {QStringLiteral("zh_CN"),
         {QStringLiteral("外观"), QStringLiteral("通知"), QStringLiteral("声音"), QStringLiteral("隐私"),
          QStringLiteral("聊天"), QStringLiteral("数据和存储"), QStringLiteral("通话"),
          QStringLiteral("迁移档案"), QStringLiteral("网络"), QStringLiteral("启动"),
          QStringLiteral("帮助"), QStringLiteral("关于")}},
    };
    for (const auto& language : languages) {
        Translator::translate(language.first);
        QCOMPARE(shownSections(), language.second);
    }
}

void TestAirSettingsPage::eachSectionHoldsItsOwnRows()
{
    // Appearance keeps the look and the sizes (task 16; the message font of the dialog went in
    // stage 4, its size is the message size); how chats show messages is in Chats, Group system
    // messages first, as on the phones (SET-08).
    const QStringList appearance = wordsIn(QStringLiteral("appearance"));
    QVERIFY(!appearance.contains(QStringLiteral("Message font")));
    QVERIFY(appearance.contains(QStringLiteral("Chat list")));
    for (const QString& moved :
         {QStringLiteral("Conversations"), QStringLiteral("Group system messages"),
          QStringLiteral("Text formatting"), QStringLiteral("Smileys as pictures")}) {
        QVERIFY2(!appearance.contains(moved), qPrintable(moved));
    }
    const QStringList chats = wordsIn(QStringLiteral("chats"));
    for (const QString& row :
         {QStringLiteral("Group system messages"), QStringLiteral("Text formatting"),
          QStringLiteral("Colored names in groups"), QStringLiteral("Smileys as pictures"),
          QStringLiteral("Smiley set"), QStringLiteral("Smiley size")}) {
        QVERIFY2(chats.contains(row), qPrintable(row));
    }
    QVERIFY(chats.indexOf(QStringLiteral("Group system messages"))
            < chats.indexOf(QStringLiteral("Text formatting")));
    // KHANDAQ (task 19C, SET-03): Hide emoji of living beings, after Group system messages, as on
    // the phones; it is off at first and its switch keeps the choice.
    const int living = chats.indexOf(QStringLiteral("Hide emoji of living beings"));
    QVERIFY(living > chats.indexOf(QStringLiteral("Group system messages")));
    QVERIFY(living < chats.indexOf(QStringLiteral("Text formatting")));
    AirSwitch* hideLiving = nullptr;
    for (AirSwitch* const toggle : pane(QStringLiteral("chats"))->findChildren<AirSwitch*>()) {
        if (toggle->accessibleName() == QStringLiteral("Hide emoji of living beings")) {
            hideLiving = toggle;
        }
    }
    QVERIFY(hideLiving);
    const bool before = settings->getHideLivingEmoji();
    settings->setHideLivingEmoji(false);
    page->refresh();
    QVERIFY(!hideLiving->isChecked());
    hideLiving->click();
    QVERIFY(settings->getHideLivingEmoji());
    settings->setHideLivingEmoji(before);

    // Download attachments, its limit and its folder in Data and storage, no longer in Network.
    QWidget* const data = pane(QStringLiteral("data"));
    QVERIFY(data);
    QVERIFY(data->findChild<QWidget*>(QStringLiteral("settingsGroup_files")));
    QVERIFY(data->findChild<QWidget*>(QStringLiteral("settingsDownloadFolder")));
    QVERIFY(wordsIn(QStringLiteral("data")).contains(QStringLiteral("Download attachments")));
    QWidget* const network = pane(QStringLiteral("network"));
    QVERIFY(network);
    QVERIFY(!network->findChild<QWidget*>(QStringLiteral("settingsGroup_files")));
    QVERIFY(network->findChild<QWidget*>(QStringLiteral("settingsGroup_links")));
    QVERIFY(network->findChild<QWidget*>(QStringLiteral("settingsRestore")));

    // Help has the questions and answers and Report a problem; About keeps the versions.
    QWidget* const help = pane(QStringLiteral("help"));
    QVERIFY(help);
    QVERIFY(help->findChild<QWidget*>(QStringLiteral("settingsFaq")));
    QVERIFY(help->findChild<QWidget*>(QStringLiteral("settingsReport")));
    QWidget* const about = pane(QStringLiteral("about"));
    QVERIFY(about);
    QVERIFY(!about->findChild<QWidget*>(QStringLiteral("settingsReport")));
    QVERIFY(about->findChild<QWidget*>(QStringLiteral("settingsVersion")));
}

void TestAirSettingsPage::statusChangesAreNoSettingAnyMore()
{
    // KHANDAQ (task 19C, SET-09): a status shows in the head of the chat and in the list, as on the
    // phones; no line goes into the chat for it, and nothing is left to switch.
    for (const QString& section : sectionNames) {
        QVERIFY2(!wordsIn(section).contains(QStringLiteral("Status changes in chats")),
                 qPrintable(section));
    }
    QCOMPARE(Settings::staticMetaObject.indexOfProperty("statusChangeNotificationEnabled"), -1);
}

void TestAirSettingsPage::privacyListsReadReceiptsFirst()
{
    // KHANDAQ (task 19C, PRV-01): Send read receipts, then Show that I'm typing, as on the phones.
    const QStringList privacy = wordsIn(QStringLiteral("privacy"));
    const int receipts = privacy.indexOf(QStringLiteral("Send read receipts"));
    const int typing = privacy.indexOf(QStringLiteral("Show that I'm typing"));
    QVERIFY(receipts >= 0);
    QVERIFY(typing >= 0);
    QVERIFY(receipts < typing);
}

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.2): Settings > Privacy > Lock comes first in Privacy. Without a lock
 * only its switch shows; with one, its interval, its format, Change the PIN and New recovery key.
 */
void TestAirSettingsPage::theLockLeadsPrivacyAndShowsItsRowsOnceSet()
{
    const QStringList privacy = wordsIn(QStringLiteral("privacy"));
    const int lock = privacy.indexOf(QStringLiteral("Lock"));
    QVERIFY(lock >= 0);
    QVERIFY(lock < privacy.indexOf(QStringLiteral("Send read receipts")));

    const QString folder = Paths().getSettingsDirPath();
    auto* const toggle = page->findChild<QAbstractButton*>(QStringLiteral("settingsLock"));
    QWidget* const after = page->findChild<QWidget*>(QStringLiteral("settingsLockAfter"));
    QWidget* const format = page->findChild<QWidget*>(QStringLiteral("settingsLockFormat"));
    auto* const changePin = page->findChild<QWidget*>(QStringLiteral("settingsLockChangePin"));
    auto* const changePassword = page->findChild<QWidget*>(QStringLiteral("settingsLockChangePassword"));
    auto* const eraseAfterTen = page->findChild<QWidget*>(QStringLiteral("settingsLockErase"));
    auto* const eraseAll = page->findChild<QWidget*>(QStringLiteral("settingsLockEraseEverything"));
    QVERIFY(toggle && after && format && changePin && changePassword && eraseAfterTen && eraseAll);
    page->refresh();
    QVERIFY(!toggle->isChecked());
    QVERIFY(after->isHidden());
    QVERIFY(format->isHidden());
    QVERIFY(changePin->parentWidget()->isHidden());
    // KHANDAQ (task 18, D10): erasing after ten tries belongs to a lock; Erase everything needs none.
    QVERIFY(eraseAfterTen->parentWidget()->isHidden());
    QVERIFY(!eraseAll->parentWidget()->isHidden());

    QVERIFY(LockSetup::make(folder, QStringLiteral("482915"), LockVault::Format::Six).written);
    page->refresh();
    QVERIFY(toggle->isChecked());
    QVERIFY(!after->isHidden());
    QVERIFY(!format->isHidden());
    QVERIFY(!changePin->parentWidget()->isHidden());
    QVERIFY(changePassword->parentWidget()->isHidden());
    QVERIFY(!eraseAfterTen->parentWidget()->isHidden());
    QVERIFY(LockSetup::remove(folder));
    page->refresh();
    QVERIFY(!toggle->isChecked());
}

QAbstractButton* TestAirSettingsPage::languageRow() const
{
    return page->findChild<QAbstractButton*>(QStringLiteral("settingsLanguage"));
}

void TestAirSettingsPage::theLanguageIsARowOfTheListAfterAppearance()
{
    // KHANDAQ (task 19C, SET-06): Language stands in the list of sections, right after
    // Appearance, as on the phones and in Telegram, and in no section.
    QWidget* const sections = page->findChild<QWidget*>(QStringLiteral("settingsSections"));
    QVERIFY(sections);
    QStringList order;
    for (int index = 0; index < sections->layout()->count(); ++index) {
        if (const QWidget* const widget = sections->layout()->itemAt(index)->widget()) {
            if (!widget->objectName().isEmpty()) {
                order.append(widget->objectName());
            }
        }
    }
    QCOMPARE(order.mid(0, 3), (QStringList{QStringLiteral("settingsSection_appearance"),
                                           QStringLiteral("settingsLanguage"),
                                           QStringLiteral("settingsSection_notifications")}));
    QAbstractButton* const row = languageRow();
    QVERIFY(row);
    QCOMPARE(row->text(), QStringLiteral("Language"));
    QCOMPARE(row->accessibleName(), QStringLiteral("Language"));
    // Opening its menu does not leave the section that is shown.
    page->showSection(AirSettingsPage::Section::Privacy);
    QCOMPARE(openLanguages(-1).size(), 5);
    QCOMPARE(page->currentSection(), AirSettingsPage::Section::Privacy);
    for (const QString& section : sectionNames) {
        const auto buttons = pane(section)->findChildren<QAbstractButton*>();
        for (const QAbstractButton* const button : buttons) {
            QVERIFY2(button->accessibleName() != QStringLiteral("Language"), qPrintable(section));
        }
        QVERIFY2(!wordsIn(section).contains(QStringLiteral("Language")), qPrintable(section));
    }
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(row->text(), QStringLiteral("Язык"));
}

QStringList TestAirSettingsPage::openLanguages(int pick)
{
    QStringList texts;
    QTimer::singleShot(0, [&texts, pick] {
        auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
        if (!menu) {
            return;
        }
        for (const QAction* const action : menu->actions()) {
            texts.append(action->text() + (action->isChecked() ? QStringLiteral(" *") : QString()));
        }
        if (pick < 0) {
            menu->close();
            return;
        }
        menu->setActiveAction(menu->actions().at(pick));
        QTest::keyClick(menu, Qt::Key_Return);
    });
    languageRow()->click();
    return texts;
}

void TestAirSettingsPage::theLanguageIsMatchSystemThenTheFourLanguages()
{
    // KHANDAQ (task 19C, SET-07): a new install follows the system's language, as the phones do.
    const QString systemLanguage =
        Air::languageInEffect(QString(), QLocale::system().uiLanguages());
    QVERIFY(settings->getTranslationChoice().isEmpty());
    QCOMPARE(settings->getTranslation(), systemLanguage);
    QAbstractButton* const row = languageRow();
    QVERIFY(row);
    QCOMPARE(row->accessibleDescription(), QStringLiteral("Match system"));
    const QString chinese = Air::languageName(QStringLiteral("zh_CN"));
    QCOMPARE(openLanguages(-1),
             (QStringList{QStringLiteral("Match system *"), QStringLiteral("English"),
                          QStringLiteral("Русский"), QStringLiteral("العربية"), chinese}));

    // Russian is kept and named; Match system again forgets it.
    openLanguages(2);
    QCOMPARE(settings->getTranslationChoice(), QStringLiteral("ru"));
    QCOMPARE(settings->getTranslation(), QStringLiteral("ru"));
    QCOMPARE(row->accessibleDescription(), QStringLiteral("Русский"));
    QCOMPARE(openLanguages(0).at(2), QStringLiteral("Русский *"));
    QVERIFY(settings->getTranslationChoice().isEmpty());
    QCOMPARE(settings->getTranslation(), systemLanguage);

    // A language the list no longer offers reads as Match system.
    Translator::translate(QStringLiteral("en"));
    settings->setTranslation(QStringLiteral("de"));
    page->refresh();
    QCOMPARE(settings->getTranslation(), systemLanguage);
    QCOMPARE(row->accessibleDescription(), QStringLiteral("Match system"));
    QCOMPARE(openLanguages(-1).first(), QStringLiteral("Match system *"));
}

void TestAirSettingsPage::helpOpensTheQuestionsAndTheReport()
{
    OpenedLinks opened;
    QDesktopServices::setUrlHandler(QStringLiteral("https"), &opened, "open");
    QWidget* const help = pane(QStringLiteral("help"));
    QVERIFY(help);
    auto* const faq = help->findChild<QAbstractButton*>(QStringLiteral("settingsFaq"));
    auto* const report = help->findChild<QAbstractButton*>(QStringLiteral("settingsReport"));
    QVERIFY(faq && report);
    QCOMPARE(faq->text(), QStringLiteral("FAQ"));
    QCOMPARE(report->text(), QStringLiteral("Report a problem"));
    // KHANDAQ (task 19C, SET-13): Copy diagnostics in Help, under Report a problem, in the words
    // of the one in Network, as on the phones.
    auto* const diagnostics =
        help->findChild<QAbstractButton*>(QStringLiteral("settingsHelpCopyDiagnostics"));
    QVERIFY(diagnostics);
    QWidget* const networkPane = pane(QStringLiteral("network"));
    QVERIFY(networkPane);
    auto* const network =
        networkPane->findChild<QAbstractButton*>(QStringLiteral("settingsCopyDiagnostics"));
    QVERIFY(network);
    QCOMPARE(diagnostics->text(), network->text());
    QCOMPARE(diagnostics->text(), QStringLiteral("Copy diagnostics"));
    faq->click();
    QDesktopServices::unsetUrlHandler(QStringLiteral("https"));
    QCOMPARE(opened.links, QList<QUrl>{QUrl(QStringLiteral("https://khandaq.org/#questions"))});

    // KHANDAQ (task 19C, G-20): Report a problem is a mail to support with the system and the
    // versions (Air::SupportMail); here a mail app takes it.
    QList<QUrl> mails;
    QStringList copied;
    page->openMail = [&mails](const QUrl& url) {
        mails.append(url);
        return true;
    };
    page->copyText = [&copied](const QString& text) { copied.append(text); };
    report->click();
    QCOMPARE(mails.size(), 1);
    QCOMPARE(mails.at(0).scheme(), QStringLiteral("mailto"));
    QCOMPARE(mails.at(0).path(), QStringLiteral("support@khandaq.org"));
    const QUrlQuery query(mails.at(0));
    QVERIFY(query.queryItemValue(QStringLiteral("subject"), QUrl::FullyDecoded)
                .startsWith(QStringLiteral("Khandaq ")));
    QVERIFY(query.queryItemValue(QStringLiteral("body"), QUrl::FullyDecoded)
                .startsWith(QStringLiteral("OS: ") + QSysInfo::prettyProductName()
                            + QStringLiteral("\r\nKhandaq version: ")));
    QVERIFY(copied.isEmpty());

    // No mail app takes it: the address and the lines of the mail go to the clipboard.
    page->openMail = [&mails](const QUrl& url) {
        mails.append(url);
        return false;
    };
    report->click();
    QCOMPARE(mails.size(), 2);
    QCOMPARE(copied.size(), 1);
    QVERIFY(copied.at(0).startsWith(QStringLiteral("support@khandaq.org\n\nOS: ")));
    QVERIFY(copied.at(0).contains(QStringLiteral("\ntoxcore: ")));
}

void TestAirSettingsPage::theLicencesAreLicensesInEveryLanguage()
{
    // KHANDAQ (task 19C, SET-14): the licences are Licenses on every client, in the words of the
    // four languages; the desktop said License, Android Open source licenses, iOS Acknowledgements.
    QWidget* const licences =
        pane(QStringLiteral("about"))->findChild<QWidget*>(QStringLiteral("settingsGroup_licence"));
    QVERIFY(licences);
    const QList<QPair<QString, QString>> names = {
        {QStringLiteral("en"), QStringLiteral("Licenses")},
        {QStringLiteral("ru"), QStringLiteral("Лицензии")},
        {QStringLiteral("ar"), QStringLiteral("التراخيص")},
        {QStringLiteral("zh_CN"), QStringLiteral("许可证")}};
    for (const auto& name : names) {
        Translator::translate(name.first);
        QStringList words;
        for (const QLabel* const label : licences->findChildren<QLabel*>()) {
            words.append(label->text());
        }
        QVERIFY2(words.contains(name.second), qPrintable(name.first));
    }
}

/**
 * KHANDAQ (task 16, stage 4): Appearance holds the message size (XS to XL and an exact size in
 * steps of 5 %), Heavier, the line spacing and Default over a preview of the log's own entries,
 * which grows with the size; each choice is the profile's at once.
 */
void TestAirSettingsPage::theTextSettingsAreChosenOverTheirPreview()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    const QStringList shown = wordsIn(QStringLiteral("appearance"));
    for (const QString& title : {QStringLiteral("Message size"), QStringLiteral("Exact size"),
                                 QStringLiteral("Heavier text"), QStringLiteral("Line spacing"),
                                 QStringLiteral("Default")}) {
        QVERIFY2(shown.contains(title), qPrintable(title));
    }
    const auto segmentNamed = [appearance](const QString& name) -> AirSegment* {
        for (AirSegment* const segment : appearance->findChildren<AirSegment*>()) {
            if (segment->accessibleName() == name) {
                return segment;
            }
        }
        return nullptr;
    };
    auto* const preview =
        appearance->findChild<QGraphicsView*>(QStringLiteral("settingsTextPreview"));
    QVERIFY(preview);
    const int usual = preview->height();
    QVERIFY(usual > 0);

    AirSegment* const size = segmentNamed(QStringLiteral("Message size"));
    QVERIFY(size);
    // Said once on screen, by the title of the group over the preview, as on the phones.
    int titled = 0;
    for (const QLabel* const label : appearance->findChildren<QLabel*>()) {
        titled += label->isVisibleTo(appearance) && label->text() == QStringLiteral("Message size");
    }
    QCOMPARE(titled, 1);
    QCOMPARE(size->current(), 2);
    // XS to XL are said in full.
    QStringList spoken;
    for (int index = 0; index < 5; ++index) {
        spoken.append(size->choice(index)->accessibleName());
    }
    QCOMPARE(spoken, (QStringList{QStringLiteral("Extra small"), QStringLiteral("Small"),
                                  QStringLiteral("Medium"), QStringLiteral("Large"),
                                  QStringLiteral("Extra large")}));
    size->choice(4)->click();
    QCOMPARE(settings->getMessageText().messageSize, 1.25);
    QVERIFY2(preview->height() > usual, qPrintable(QString::number(preview->height())));

    auto* const exact =
        appearance->findChild<QSpinBox*>(QStringLiteral("settingsMessageSizeExact"));
    QVERIFY(exact);
    QCOMPARE(exact->value(), 125);
    QCOMPARE(exact->singleStep(), 5);
    QCOMPARE(exact->minimum(), 80);
    QCOMPARE(exact->maximum(), 200);
    exact->setValue(135);
    emit exact->editingFinished();
    QCOMPARE(settings->getMessageText().messageSize, 1.35);

    AirSegment* const spacing = segmentNamed(QStringLiteral("Line spacing"));
    QVERIFY(spacing);
    QCOMPARE(spacing->current(), 1);
    spacing->choice(2)->click();
    QVERIFY(settings->getMessageText().spacing == Air::TypeScale::Spacing::Relaxed);

    AirSwitch* heavier = nullptr;
    for (AirSwitch* const toggle : appearance->findChildren<AirSwitch*>()) {
        if (toggle->accessibleName() == QStringLiteral("Heavier text")) {
            heavier = toggle;
        }
    }
    QVERIFY(heavier);
    heavier->click();
    QVERIFY(settings->getMessageText().heavier);

    auto* const reset =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsTextDefault"));
    QVERIFY(reset);
    QVERIFY(reset->isEnabled());
    reset->click();
    QVERIFY(settings->getMessageText() == AppearanceDocument::Text());
    QCOMPARE(size->current(), 2);
    QCOMPARE(exact->value(), 100);
    QCOMPARE(preview->height(), usual);
}

/**
 * KHANDAQ (task 16, stage 4): Font per script holds Latin and Cyrillic (Plex or System) and Arabic
 * (Plex, Naskh or System); each choice is the profile's at once, and Default puts them back.
 */
void TestAirSettingsPage::theFacePerScriptIsChosenUnderAppearance()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    const QStringList shown = wordsIn(QStringLiteral("appearance"));
    for (const QString& title : {QStringLiteral("Font per script"),
                                 QStringLiteral("Latin and Cyrillic"), QStringLiteral("Arabic")}) {
        QVERIFY2(shown.contains(title), qPrintable(title));
    }
    AirSegment* latin = nullptr;
    AirSegment* arabic = nullptr;
    for (AirSegment* const segment : appearance->findChildren<AirSegment*>()) {
        if (segment->accessibleName() == QStringLiteral("Latin and Cyrillic")) {
            latin = segment;
        } else if (segment->accessibleName() == QStringLiteral("Arabic")) {
            arabic = segment;
        }
    }
    QVERIFY(latin && arabic);
    QCOMPARE(latin->current(), 0);
    QCOMPARE(arabic->current(), 0);
    latin->choice(1)->click();
    arabic->choice(1)->click();
    QCOMPARE(settings->getMessageText().latin, QStringLiteral("system"));
    QCOMPARE(settings->getMessageText().arabic, QStringLiteral("naskh"));
    arabic->choice(2)->click();
    QCOMPARE(settings->getMessageText().arabic, QStringLiteral("system"));
    page->findChild<QAbstractButton*>(QStringLiteral("settingsTextDefault"))->click();
    QCOMPARE(settings->getMessageText().latin, QStringLiteral("plex"));
    QCOMPARE(settings->getMessageText().arabic, QStringLiteral("plex"));
    QCOMPARE(latin->current(), 0);
    QCOMPARE(arabic->current(), 0);
}

/**
 * KHANDAQ (task 16, stage 4): the preview at M and at the largest size, Heavier and Relaxed, light
 * and dark, drawn offscreen into the folder KHANDAQ_TEXT_SHOTS names.
 */
void TestAirSettingsPage::textPreviewShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_TEXT_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_TEXT_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    // The test has no smiley pack of its own: the words are drawn with the font, as with smileys off;
    // in the faces of the app.
    settings->setUseEmoticons(false);
    AirStyle::installFonts();
    AppearanceDocument::Text largest;
    largest.messageSize = 2.0;
    largest.heavier = true;
    largest.spacing = Air::TypeScale::Spacing::Relaxed;
    AppearanceDocument::Text faces;
    faces.latin = QStringLiteral("system");
    faces.arabic = QStringLiteral("naskh");
    const std::pair<QString, AppearanceDocument::Text> shots[] = {
        {QStringLiteral("m"), AppearanceDocument::Text()},
        {QStringLiteral("largest"), largest},
        {QStringLiteral("system-naskh"), faces}};
    for (const auto& shot : shots) {
        settings->setMessageText(shot.second);
        AirTextPreview preview(*settings);
        preview.resize(520, preview.sizeHint().height());
        preview.show();
        QCoreApplication::processEvents();
        const QString& name = shot.first;
        const QString path = QDir(folder).filePath(QStringLiteral("text-%1.png").arg(name));
        QVERIFY2(preview.grab().save(path), qPrintable(path));
    }
    settings->setMessageText(AppearanceDocument::Text());
}

namespace {
AirThemeCard* cardOf(QWidget* holder, AirTokens::Theme theme)
{
    const QLatin1String id(AirTokens::themeIds[static_cast<int>(theme)]);
    return holder->findChild<AirThemeCard*>(QStringLiteral("settingsThemeCard_") + id);
}

/** The question open over widget's window, if any. */
AirDialog* openDialog(QWidget* widget)
{
    for (AirDialog* const dialog : widget->window()->findChildren<AirDialog*>()) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}
} // namespace

/**
 * KHANDAQ (task 16, stage 2b, part 2): Appearance is the Mode, then Theme, six cards in the order
 * of tokens.json with their names, Black background in the dark theme under them, and Restore
 * default appearance at the bottom (design/DESIGN.md, "Themes on the clients").
 */
void TestAirSettingsPage::theThemesStandUnderTheMode()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    // Wide enough for the six on one line.
    page->resize(1280, 720);
    QVERIFY(QTest::qWaitForWindowExposed(page.get()));
    QCoreApplication::processEvents();
    const QStringList shown = wordsIn(QStringLiteral("appearance"));
    for (const QString& title :
         {QStringLiteral("Mode"), QStringLiteral("Theme"),
          QStringLiteral("Black background in the dark theme"),
          QStringLiteral("Restore default appearance"), QStringLiteral("Air"),
          QStringLiteral("Sand"), QStringLiteral("Emerald"), QStringLiteral("Ink"),
          QStringLiteral("Rose"), QStringLiteral("High contrast")}) {
        QVERIFY2(shown.contains(title), qPrintable(title));
    }
    bool mode = false;
    for (const AirSegment* const segment : appearance->findChildren<AirSegment*>()) {
        mode = mode || segment->accessibleName() == QStringLiteral("Mode");
        QVERIFY(segment->accessibleName() != QStringLiteral("Theme"));
    }
    QVERIFY(mode);
    auto* const cards = appearance->findChild<AirThemeCards*>(QStringLiteral("settingsThemeCards"));
    QVERIFY(cards);
    const QList<AirThemeCard*> all = cards->findChildren<AirThemeCard*>();
    QCOMPARE(all.size(), AirTokens::themeCount);
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        const auto theme = static_cast<AirTokens::Theme>(index);
        AirThemeCard* const card = cardOf(appearance, theme);
        QVERIFY(card);
        const QString name = AirStrings::themeName(theme, QLocale(QStringLiteral("en")));
        QCOMPARE(card->accessibleName(), QStringLiteral("Theme: ") + name);
        // The card in force is marked, and a screen reader hears it checked.
        QCOMPARE(card->isMarked(), theme == AirTokens::Theme::Air);
        QCOMPARE(card->isChecked(), theme == AirTokens::Theme::Air);
        QVERIFY(card->width() >= AirTokens::Size::themeCard);
        QVERIFY(card->height() >= AirTokens::Size::themeCardHeight);
    }
    // In their order on one line, the page being wide enough.
    for (int index = 1; index < AirTokens::themeCount; ++index) {
        const auto theme = static_cast<AirTokens::Theme>(index);
        const QRect before =
            cardOf(appearance, static_cast<AirTokens::Theme>(index - 1))->geometry();
        const QRect after = cardOf(appearance, theme)->geometry();
        QCOMPARE(after.top(), before.top());
        QCOMPARE(after.left(), before.right() + 1);
    }
    // Narrower, they wrap in even rows: three and three, then two by two.
    const int card = cards->sizeHint().width() / AirTokens::themeCount;
    cards->resize(5 * card + card / 2, cards->heightForWidth(5 * card + card / 2));
    QCOMPARE(cardOf(appearance, AirTokens::Theme::Ink)->geometry().top(),
             cardOf(appearance, AirTokens::Theme::Contrast)->geometry().top());
    QVERIFY(cardOf(appearance, AirTokens::Theme::Ink)->geometry().top()
            > cardOf(appearance, AirTokens::Theme::Emerald)->geometry().top());
    QCOMPARE(cards->heightForWidth(5 * card), 2 * cardOf(appearance, AirTokens::Theme::Air)->height()
                                                  + AirTokens::Space::s8);
    QCOMPARE(cards->heightForWidth(2 * card), 3 * cardOf(appearance, AirTokens::Theme::Air)->height()
                                                  + 2 * AirTokens::Space::s8);
    cards->resize(cards->sizeHint());
    // Arabic: the names in Arabic, the first card at the right.
    Translator::translate(QStringLiteral("ar"));
    QCoreApplication::processEvents();
    QCOMPARE(cardOf(appearance, AirTokens::Theme::Sand)->text(),
             AirStrings::themeName(AirTokens::Theme::Sand, QLocale(QStringLiteral("ar"))));
    QVERIFY(cardOf(appearance, AirTokens::Theme::Air)->geometry().left()
            > cardOf(appearance, AirTokens::Theme::Sand)->geometry().left());
    // Restore stands last, after the text settings.
    auto* const restore =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsRestoreAppearance"));
    auto* const preview = appearance->findChild<QWidget*>(QStringLiteral("settingsTextPreview"));
    QVERIFY(restore && preview);
    QVERIFY(restore->mapTo(appearance, QPoint()).y() > preview->mapTo(appearance, QPoint()).y());
}

/**
 * A tap on a card draws the window in its theme and shows the bar; nothing is written until Apply.
 * Cancel and a tap on the card in force put the theme of the profile back.
 */
void TestAirSettingsPage::aCardPreviewsAndOnlyApplyWritesIt()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    auto* const bar = appearance->findChild<QWidget*>(QStringLiteral("settingsThemePreviewBar"));
    auto* const cancel =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsThemeCancel"));
    auto* const apply =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsThemeApply"));
    QVERIFY(bar && cancel && apply);
    QVERIFY(!bar->isVisible());
    QCOMPARE(cancel->text(), QStringLiteral("Cancel"));
    QCOMPARE(apply->text(), QStringLiteral("Apply"));
    QSignalSpy written(settings.get(), &Settings::appearancePaletteChanged);

    cardOf(appearance, AirTokens::Theme::Sand)->click();
    QVERIFY(air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Sand);
    // On the side of the system: the computer may be dark.
    QCOMPARE(air.color(AirTokens::Color::Bg),
             AirStyle::paletteColor(AirTokens::Theme::Sand, air.isDark(), false,
                                    AirTokens::Color::Bg));
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
    QCOMPARE(written.count(), 0);
    QVERIFY(bar->isVisible());
    QVERIFY(cardOf(appearance, AirTokens::Theme::Sand)->isMarked());
    QVERIFY(!cardOf(appearance, AirTokens::Theme::Air)->isMarked());
    // The bar covers nothing: Appearance has its height under the last row.
    auto* const room = appearance->findChild<QWidget*>(QStringLiteral("settingsThemePreviewRoom"));
    QVERIFY(room && room->isVisible());
    QCOMPARE(room->height(), bar->height());
    QCOMPARE(bar->geometry().bottom(), appearance->rect().bottom());

    // A third card previews that one.
    cardOf(appearance, AirTokens::Theme::Ink)->click();
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Ink);
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
    cancel->click();
    QVERIFY(!air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);
    QVERIFY(!bar->isVisible());
    QVERIFY(!room->isVisible());
    QVERIFY(cardOf(appearance, AirTokens::Theme::Air)->isMarked());
    QCOMPARE(written.count(), 0);

    // The card in force during a preview is Cancel.
    cardOf(appearance, AirTokens::Theme::Rose)->click();
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Rose);
    cardOf(appearance, AirTokens::Theme::Air)->click();
    QVERIFY(!air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);
    QCOMPARE(written.count(), 0);

    // Apply writes the theme previewed.
    cardOf(appearance, AirTokens::Theme::Emerald)->click();
    apply->click();
    QVERIFY(!air.isPreviewing());
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("emerald"));
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Emerald);
    QCOMPARE(written.count(), 1);
    QVERIFY(!bar->isVisible());
    QVERIFY(cardOf(appearance, AirTokens::Theme::Emerald)->isMarked());
    // Its card is the one in force now: a tap on it does nothing.
    cardOf(appearance, AirTokens::Theme::Emerald)->click();
    QVERIFY(!air.isPreviewing());
    settings->setAppearanceTheme(QStringLiteral("air"));
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);
}

/** Leaving Appearance, closing the settings or hiding the window cancels a preview. */
void TestAirSettingsPage::leavingAppearanceCancelsAPreview()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    page->showSection(AirSettingsPage::Section::Appearance);

    cardOf(appearance, AirTokens::Theme::Sand)->click();
    QVERIFY(air.isPreviewing());
    page->showSection(AirSettingsPage::Section::Notifications);
    QVERIFY(!air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);

    page->showSection(AirSettingsPage::Section::Appearance);
    cardOf(appearance, AirTokens::Theme::Sand)->click();
    QVERIFY(air.isPreviewing());
    page->hide();
    QVERIFY(!air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);
    page->show();

    // The page going away takes the preview with it.
    cardOf(appearance, AirTokens::Theme::Rose)->click();
    QVERIFY(air.isPreviewing());
    page.reset();
    QVERIFY(!air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
}

/** The mode and the black switch apply at once and keep a preview that is open. */
void TestAirSettingsPage::theModeAndBlackKeepAPreview()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    AirSwitch* black = nullptr;
    for (AirSwitch* const toggle : appearance->findChildren<AirSwitch*>()) {
        if (toggle->accessibleName() == QStringLiteral("Black background in the dark theme")) {
            black = toggle;
        }
    }
    QVERIFY(black);
    QVERIFY(!black->isChecked());

    cardOf(appearance, AirTokens::Theme::Ink)->click();
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QVERIFY(air.isDark());
    QVERIFY(air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Ink);
    QVERIFY(!air.paletteBlack());
    black->click();
    QVERIFY(settings->getBlackBackground());
    QVERIFY(air.paletteBlack());
    QVERIFY(air.isPreviewing());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Ink);
    QCOMPARE(air.color(AirTokens::Color::Bg),
             AirStyle::paletteColor(AirTokens::Theme::Ink, true, true, AirTokens::Color::Bg));
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
    // Light by day: black changes nothing on the light side.
    settings->setThemeMode(Settings::ThemeMode::Light);
    QVERIFY(!air.isDark());
    QCOMPARE(air.color(AirTokens::Color::Bg),
             AirStyle::paletteColor(AirTokens::Theme::Ink, false, false, AirTokens::Color::Bg));
    black->click();
    QVERIFY(!settings->getBlackBackground());
    QVERIFY(air.isPreviewing());
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * Restore default appearance asks first; Cancel keeps everything, Restore puts back what a new
 * profile has and cancels a preview.
 */
void TestAirSettingsPage::restoreAsksAndPutsTheDefaultsBack()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    settings->setAppearanceTheme(QStringLiteral("rose"));
    settings->setBlackBackground(true);
    settings->setThemeMode(Settings::ThemeMode::Dark);
    settings->setCompactLayout(false);
    AppearanceDocument::Text heavier;
    heavier.heavier = true;
    settings->setMessageText(heavier);
    cardOf(appearance, AirTokens::Theme::Sand)->click();
    QVERIFY(air.isPreviewing());

    auto* const restore =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsRestoreAppearance"));
    QVERIFY(restore);
    restore->click();
    AirDialog* dialog = openDialog(page.get());
    QVERIFY(dialog);
    bool says = false;
    for (const QLabel* const label : dialog->findChildren<QLabel*>()) {
        says = says || label->text() == QStringLiteral("Restore default appearance?");
    }
    QVERIFY(says);
    dialog->findChild<QAbstractButton*>(QStringLiteral("dialogCancel"))->click();
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("rose"));
    QVERIFY(settings->getBlackBackground());

    restore->click();
    dialog = openDialog(page.get());
    QVERIFY(dialog);
    auto* const confirm = dialog->findChild<QAbstractButton*>(QStringLiteral("dialogConfirm"));
    QVERIFY(confirm);
    QCOMPARE(confirm->text(), QStringLiteral("Restore"));
    confirm->click();
    QVERIFY(!air.isPreviewing());
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
    QVERIFY(!settings->getBlackBackground());
    QCOMPARE(settings->getThemeMode(), Settings::ThemeMode::System);
    QVERIFY(settings->getCompactLayout());
    QVERIFY(settings->getMessageText() == AppearanceDocument::Text());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Air);
    QVERIFY(!air.paletteBlack());
    QVERIFY(cardOf(appearance, AirTokens::Theme::Air)->isMarked());
}

/**
 * Appearance in each theme on each side, in English and in Arabic, and the cards and the
 * conversation of the preview alone, drawn offscreen into the folder KHANDAQ_THEME_SHOTS names.
 */
void TestAirSettingsPage::themeShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    settings->setUseEmoticons(false);
    AirStyle::installFonts();
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    page->resize(1100, 1500);
    page->showSection(AirSettingsPage::Section::Appearance);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    const std::pair<const char*, std::pair<Settings::ThemeMode, bool>> sides[] = {
        {"light", {Settings::ThemeMode::Light, false}},
        {"dark", {Settings::ThemeMode::Dark, false}},
        {"black", {Settings::ThemeMode::Dark, true}}};
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        page->setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                 : Qt::LeftToRight);
        for (const auto& side : sides) {
            settings->setThemeMode(side.second.first);
            settings->setBlackBackground(side.second.second);
            for (int index = 0; index < AirTokens::themeCount; ++index) {
                const QString theme = QLatin1String(AirTokens::themeIds[index]);
                settings->setAppearanceTheme(theme);
                QCoreApplication::processEvents();
                const QString name =
                    QStringLiteral("%1-%2-%3").arg(QLatin1String(language), theme,
                                                    QLatin1String(side.first));
                const QDir into(folder);
                QVERIFY(page->grab().save(
                    into.filePath(QStringLiteral("appearance-%1.png").arg(name))));
                auto* const preview =
                    appearance->findChild<QWidget*>(QStringLiteral("settingsTextPreview"));
                QVERIFY(preview);
                QVERIFY(preview->grab().save(
                    QDir(folder).filePath(QStringLiteral("conversation-%1.png").arg(name))));
            }
        }
    }
    // A preview: the bar over the bottom.
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setBlackBackground(false);
    settings->setAppearanceTheme(QStringLiteral("air"));
    cardOf(appearance, AirTokens::Theme::Rose)->click();
    QCoreApplication::processEvents();
    QVERIFY(page->grab().save(
        QDir(folder).filePath(QStringLiteral("appearance-preview-rose.png"))));
    page->findChild<QAbstractButton*>(QStringLiteral("settingsThemeCancel"))->click();
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * design/DESIGN.md, "Performance": a theme switch at most a mode switch plus 10 %; both take one
 * path (AirStyle::apply, the window grabbed for the cross-fade). Measured here on one build, the
 * page on screen; the bound asserted is loose (twice, and 20 ms), the numbers are logged.
 */
void TestAirSettingsPage::aThemeSwitchTakesWhatAModeSwitchDoes()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, page.get());
    QVERIFY(QTest::qWaitForWindowExposed(page.get()));
    // From Light and Air, so that every switch below changes what the window draws.
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setAppearanceTheme(QStringLiteral("air"));
    QCoreApplication::processEvents();
    constexpr int rounds = 10;
    QElapsedTimer clock;
    qint64 mode = 0;
    qint64 theme = 0;
    for (int round = 0; round < rounds; ++round) {
        clock.start();
        settings->setThemeMode(round % 2 ? Settings::ThemeMode::Light : Settings::ThemeMode::Dark);
        QCoreApplication::processEvents();
        mode += clock.nsecsElapsed();
        clock.start();
        settings->setAppearanceTheme(round % 2 ? QStringLiteral("air") : QStringLiteral("sand"));
        QCoreApplication::processEvents();
        theme += clock.nsecsElapsed();
    }
    const double modeMs = mode / 1e6 / rounds;
    const double themeMs = theme / 1e6 / rounds;
    qInfo().noquote() << QStringLiteral("switch: mode %1 ms, theme %2 ms (mean of %3)")
                             .arg(modeMs, 0, 'f', 2)
                             .arg(themeMs, 0, 'f', 2)
                             .arg(rounds);
    QVERIFY2(themeMs <= 2 * modeMs + 20, qPrintable(QString::number(themeMs)));
    settings->setThemeMode(Settings::ThemeMode::System);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The page keeps its settings in the home folder: the test gets a home of its own, which goes
    // with it.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestAirSettingsPage test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airsettingspage_test.moc"
