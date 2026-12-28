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

#include "src/chatlog/chatlinecontent.h"
#include "audio/iaudiocontrol.h"
#include "audio/iaudiosink.h"
#include "audio/iaudiosource.h"
#include "src/core/toxid.h"
#include "src/core/toxoptions.h"
#include "src/core/toxpk.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airderive.h"
#include "src/model/air/airlanguagelist.h"
#include "src/model/air/airphoto.h"
#include "src/model/air/airpreferences.h"
#include "src/model/air/airstart.h"
#include "src/model/air/airtypescale.h"
#include "src/model/profile/iprofileinfo.h"
#include "src/persistence/locksetup.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/settingsserializer.h"
#include "src/persistence/spaces.h"
#include "src/platform/capture.h"
#include "src/platform/interfacescale.h"
#include "src/video/camerasource.h"
#include "src/widget/form/settings/avform.h"
#include "src/widget/air/airchatparts.h"
#include "src/widget/air/aircolourspage.h"
#include "src/widget/air/airlocal.h"
#include "src/widget/air/airnewcontact.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtextpreview.h"
#include "src/widget/air/airthemecards.h"
#include "src/widget/air/airwallpaperpage.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"
#include "src/widget/translator.h"

#include <QAbstractButton>
#include <QApplication>
#include <QBuffer>
#include <QCheckBox>
#include <QComboBox>
#include <QGridLayout>
#include <QGroupBox>
#include <QDesktopServices>
#include <QDir>
#include <QElapsedTimer>
#include <QFontMetricsF>
#include <QGraphicsItem>
#include <QGraphicsScene>
#include <QGraphicsView>
#include <QImage>
#include <QImageWriter>
#include <QJsonDocument>
#include <QJsonObject>
#include <QLabel>
#include <QLayout>
#include <QLocale>
#include <QMenu>
#include <QPointer>
#include <QPainter>
#include <QPainterPath>
#include <QScrollArea>
#include <QSignalSpy>
#include <QSlider>
#include <QSpinBox>
#include <QStandardPaths>
#include <QSysInfo>
#include <QTemporaryDir>
#include <QTextEdit>
#include <QTimer>
#include <QTranslator>
#include <QUrl>
#include <QUrlQuery>
#include <QtGlobal>
#include <QtMath>
#include <QtTest/QtTest>
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
#include <QColorSpace>
#endif

#include <algorithm>
#include <memory>
#include <tuple>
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

/** KHANDAQ (K5, X-2): no device, no sound: what the form of the call devices asks of the audio, answered with nothing. */
class SilentAudio : public IAudioControl
{
public:
    void setOutputVolume(qreal) override {}
    qreal maxOutputVolume() const override
    {
        return 1;
    }
    qreal minOutputVolume() const override
    {
        return 0;
    }
    qreal minInputGain() const override
    {
        return 0;
    }
    qreal maxInputGain() const override
    {
        return 0;
    }
    qreal inputGain() const override
    {
        return 0;
    }
    void setInputGain(qreal) override {}
    qreal minInputThreshold() const override
    {
        return 0;
    }
    qreal maxInputThreshold() const override
    {
        return 0;
    }
    qreal getInputThreshold() const override
    {
        return 0;
    }
    void setInputThreshold(qreal) override {}
    void reinitInput(const QString&) override {}
    bool reinitOutput(const QString&) override
    {
        return true;
    }
    bool isOutputReady() const override
    {
        return false;
    }
    QStringList outDeviceNames() override
    {
        return QStringList();
    }
    QStringList inDeviceNames() override
    {
        return QStringList();
    }
    std::unique_ptr<IAudioSink> makeSink() override
    {
        return std::unique_ptr<IAudioSink>();
    }
    std::unique_ptr<IAudioSink> makeCallSink() override
    {
        return std::unique_ptr<IAudioSink>();
    }
    std::unique_ptr<IAudioSource> makeSource() override
    {
        return std::unique_ptr<IAudioSource>();
    }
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
    void hiddenInGroupsNamesEachMemberAndTheirGroup();
    void showThatImTypingIsKeptAtOnce();
    void theLockIsARowOfPrivacyThatOpensItsPage();
    void privacyIsInTheContractsOrderWithItsListsBehindRows();
    void theAppearanceIsInThePhonesOrder();
    void theInterfaceSizeIsMToXlAndAnExactSize();
    void theDownloadChoicesGoFromLeastToMost();
    void theProxyIsASwitchWithItsType();
    void aProxySwitchedOnBeforeItsAddressHoldsTheNetworkAndSaysWhy();
    void theStateOfAHeldNodeSaysWhatTheProxyLacks();
    void aboutIsInThePhonesOrder();
    void theWordsAreTheContractsInEveryLanguage();
    void notificationsAreInTheOrderOfX7();
    void theCallsSayTheirLinesUnderTheirRows();
    void fullHdStandsOffWhereTheCameraCannotGiveIt();
    void cameraQualitySaysThePhonesWordsInEveryLanguage();
    void settingsShots();
    void theSecondSpaceShowsOnlyItsOwnLockRows();
    void theLevelOfNotificationsStandsInPlaceOfShowMessageText();
    void theLanguageIsARowOfTheListAfterAppearance();
    void theLanguageIsMatchSystemThenTheFourLanguages();
    void theLanguageRowShowsItsWholeValue();
    void languageShots();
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
    void yourColoursIsARowUnderBlackAndAPageOfItsOwn();
    void aSwatchWritesBothSidesAndOtherColourOne();
    void fixKeepAndApplyWaitingOnUnreadable();
    void cancelBackLeavingAndHidingWriteNothing();
    void whileYourColoursAreTheThemeNoCardHasTheRing();
    void yourColoursShots();
    void aSwitchToYourColoursTakesWhatAModeSwitchDoes();
    void aHiddenPreviewIsMadeAgainWhenItShows();
    void chatWallpaperIsARowUnderYourColoursAndAPageOfItsOwn();
    void aTilePreviewsAndOnlyApplyWritesIt();
    void theSettingsCarryAcrossTheTiles();
    void cancelBackLeavingAndHidingWriteNoWallpaper();
    void everyNameOfATileStandsWholeInEveryLanguage();
    void wallpaperTileNameShots();
    void theFitSaysWhatMovedAndSetBackKeepsThePersonsValue();
    void wallpaperShots();
    void aChatsPageOpensOnWhatTheChatDraws();
    void applyOnAChatsPageWritesOnlyItsEntry();
    void resetForThisChatActsAtOnce();
    void aSwatchWritesBothSidesOtherColourTheSideInForce();
    void aSolidColourThatBlendsOffersFixForItsSide();
    void chatWallpaperShots();
    void yourPhotoIsTheLastTileAndOpensThePicker();
    void aPictureThatDoesNotOpenSaysSoAndChangesNothing();
    void applyWritesThePhotoCleanThenTheDocument();
    void dimMovesOneSideAndAnotherPhotoKeepsIt();
    void theFitMovesTheDimOfTheSideThatBlends();
    void aPhotoWhoseFileIsGoneOpensOnNone();
    void photoShots();

private:
    /** Your colours opened from its row in Appearance, once it stands in place. */
    AirColoursPage* openColours();
    /** Chat wallpaper opened from its row in Appearance, once it stands in place. */
    AirWallpaperPage* openWallpaper();
    /** Waits for the slide of a pane coming in to end. */
    void settle(QWidget* pane) const;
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

    // KHANDAQ (task 25): the group of the app's own windows of chats is not called "Windows", the
    // name of an operating system, which a translation keeps as it is.
    QWidget* const window = pane(QStringLiteral("window"));
    QVERIFY(window);
    QVERIFY(window->findChild<QWidget*>(QStringLiteral("settingsGroup_windows")));
    QVERIFY(wordsIn(QStringLiteral("window")).contains(QStringLiteral("Chat windows")));
    QVERIFY(!wordsIn(QStringLiteral("window")).contains(QStringLiteral("Windows")));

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
 * KHANDAQ (GRP-09, 10.12.2026, docs/DESIGN-group-mentions-hidden.md 3.2.2): Hidden in groups names
 * each member as this device knows them, with the group it knows them in, over the start of their
 * key; one it knows nothing of as the log names them, "Member #" and the start of their key.
 */
void TestAirSettingsPage::hiddenInGroupsNamesEachMemberAndTheirGroup()
{
    const QString known = QString(64, QLatin1Char('B'));
    const QString unknown = QString(64, QLatin1Char('C'));
    settings->setHiddenMembers({known, unknown});
    page->setHiddenMemberFinder([known](const QString& key) {
        AirHiddenMembers::Who who;
        if (key == known) {
            who.name = QStringLiteral("Mariam");
            who.group = QStringLiteral("Family");
        }
        return who;
    });
    QCoreApplication::sendPostedEvents(nullptr, QEvent::DeferredDelete);
    // KHANDAQ (K5, X-2): on the page Privacy > Hidden in groups opens.
    QWidget* const privacy = pane(QStringLiteral("hidden"));
    QVERIFY(privacy);
    const auto texts = [privacy](const QString& name) {
        QStringList found;
        for (const QLabel* const label : privacy->findChildren<QLabel*>(name)) {
            found << label->text();
        }
        return found;
    };
    QCOMPARE(texts(QStringLiteral("showMemberName")),
             (QStringList{QStringLiteral("Mariam"), Air::unnamedAuthorName(unknown)}));
    QCOMPARE(texts(QStringLiteral("showMemberGroup")), QStringList{QStringLiteral("Family")});
    const QStringList words = wordsIn(QStringLiteral("hidden"));
    QVERIFY(words.contains(QStringLiteral("BBBB BBBB")));
    QVERIFY(words.contains(QStringLiteral("CCCC CCCC")));
    QVERIFY(!words.contains(Air::keyLines(known)));
    settings->setHiddenMembers({});
}

/**
 * KHANDAQ (task 28): Show that I'm typing is kept in the profile's settings as soon as it is
 * switched, as Send read receipts is: a choice about privacy is not left to the save at the end,
 * which a crash or a power cut never makes.
 */
void TestAirSettingsPage::showThatImTypingIsKeptAtOnce()
{
    const QString name = QStringLiteral("khandaq-test-typing-switch");
    CameraSource camera(*settings);
    Air::OpenFailure failure;
    std::unique_ptr<Profile> profile(Profile::createProfile(name, QString(), *settings, nullptr,
                                                            camera, messages, &failure));
    QVERIFY(profile);
    const QString ini = settings->getPaths().getSettingsDirPath() + name + QStringLiteral(".ini");
    const auto stored = [&ini] {
        SettingsSerializer file(ini, nullptr);
        file.load();
        file.beginGroup(QStringLiteral("Privacy"));
        const QVariant value = file.value(QStringLiteral("typingNotification"));
        file.endGroup();
        return value;
    };
    page->refresh();
    QAbstractButton* typing = nullptr;
    QWidget* const privacy = pane(QStringLiteral("privacy"));
    QVERIFY(privacy);
    for (QAbstractButton* const button : privacy->findChildren<QAbstractButton*>()) {
        if (button->accessibleName() == QStringLiteral("Show that I'm typing")) {
            typing = button;
        }
    }
    QVERIFY(typing);
    // On for a new profile.
    QVERIFY(typing->isChecked());
    QVERIFY(settings->getTypingNotification());

    typing->click();
    QVERIFY(!settings->getTypingNotification());
    settings->sync();
    QVERIFY(stored().isValid());
    QCOMPARE(stored().toBool(), false);

    typing->click();
    QVERIFY(settings->getTypingNotification());
    settings->sync();
    QCOMPARE(stored().toBool(), true);
}

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.2): Settings > Privacy > Lock comes first in Privacy. Without a lock
 * only its switch shows; with one, its interval, its format, Change the PIN and New recovery key.
 */
/**
 * KHANDAQ (task 18, D8; docs/DESIGN-spaces.md 13.1, 13.3): the main space offers Create a second space with a lock set
 * and the switch on, the same row whether a space is there or not; the second space shows only its own rows (its PIN,
 * its interval, its recovery key, Delete this space) and no Profile transfer.
 */
void TestAirSettingsPage::theSecondSpaceShowsOnlyItsOwnLockRows()
{
    const QString folder = Paths().getSettingsDirPath();
    QVERIFY(LockSetup::make(folder, QStringLiteral("482915"), LockVault::Format::Six).written);
    const auto shownRow = [](AirSettingsPage* where, const char* name) {
        QWidget* const control = where->findChild<QWidget*>(QLatin1String(name));
        if (!control) {
            return -1;
        }
        // A button sits in its row; a row of a menu or a group of buttons is the row itself.
        QWidget* row = control;
        while (row->parentWidget() && !row->parentWidget()->objectName().startsWith(QStringLiteral("settingsGroup_"))) {
            row = row->parentWidget();
        }
        return row->isHidden() ? 0 : 1;
    };
    // The main space, without the switch: no second space.
    page->refresh();
    QCOMPARE(shownRow(page.get(), "settingsLockSpaceCreate"), 0);
    QCOMPARE(shownRow(page.get(), "settingsLockSpaceDelete"), 0);
    Spaces::setEnabledForTest(true);
    page->refresh();
    QCOMPARE(shownRow(page.get(), "settingsLockSpaceCreate"), 1);
    QCOMPARE(shownRow(page.get(), "settingsLockSpaceImport"), 1);
    QCOMPARE(shownRow(page.get(), "settingsLockSpaceDelete"), 0);
    QCOMPARE(shownRow(page.get(), "settingsLock"), 1);
    QCOMPARE(shownRow(page.get(), "settingsLockFormat"), 1);
    QCOMPARE(shownRow(page.get(), "settingsLockEraseEverything"), 1);

    // The second space's own page.
    const QByteArray id = Spaces::newId();
    QVERIFY(QDir().mkpath(Spaces::folderOf(folder, id)));
    CameraSource camera(*settings);
    Air::OpenFailure failure;
    std::unique_ptr<Profile> space(Profile::createProfile(Spaces::profileName(id), Spaces::newSecret(), *settings,
                                                          nullptr, camera, messages, &failure));
    QVERIFY(space);
    std::unique_ptr<AirSettingsPage> spacePage(
        new AirSettingsPage(*settings, space.get(), info, *local, nullptr, nullptr));
    spacePage->resize(960, 720);
    spacePage->show();
    spacePage->refresh();
    for (const char* const own : {"settingsLockAfter", "settingsLockChangePin", "settingsLockNewRecovery",
                                  "settingsLockSpaceDelete"}) {
        QVERIFY2(shownRow(spacePage.get(), own) == 1, own);
    }
    for (const char* const main : {"settingsLock", "settingsLockFormat", "settingsLockLevelTwo", "settingsLockErase",
                                   "settingsLockEraseEverything", "settingsLockSpaceCreate"}) {
        QVERIFY2(shownRow(spacePage.get(), main) == 0, main);
    }
    // A setting of the computer changed there lasts until it is locked: said under each title, there only.
    QWidget* const spaceNote = spacePage->findChild<QWidget*>(QStringLiteral("settingsSpaceNote_privacy"));
    QVERIFY(spaceNote);
    QVERIFY(spacePage->findChild<QWidget*>(QStringLiteral("settingsSpaceNote_window")));
    QVERIFY(!page->findChild<QWidget*>(QStringLiteral("settingsSpaceNote_privacy")));
    auto* const transfer = spacePage->findChild<QWidget*>(QStringLiteral("settingsSection_transfer"));
    QVERIFY(transfer);
    QVERIFY(transfer->isHidden());
    QVERIFY(!page->findChild<QWidget*>(QStringLiteral("settingsSection_transfer"))->isHidden());
    spacePage.reset();
    space.reset();
    Spaces::setEnabledForTest(false);
    QVERIFY(LockSetup::remove(folder));
}

/**
 * KHANDAQ (K5, X-2; docs/DESIGN-spaces.md 13.2): Settings > Privacy > Lock is a row with no value that opens the Lock
 * page, Back returning to Privacy; the page has the rows of 13.2 in their order and words, App lock alone without a
 * lock, Erase everything last whatever is set. Before, the rows stood first in Privacy itself.
 */
void TestAirSettingsPage::theLockIsARowOfPrivacyThatOpensItsPage()
{
    QWidget* const privacy = pane(QStringLiteral("privacy"));
    QVERIFY(privacy);
    QVERIFY(!privacy->findChild<QWidget*>(QStringLiteral("settingsLock")));
    auto* const row = privacy->findChild<QAbstractButton*>(QStringLiteral("settingsLockRow"));
    QVERIFY(row);
    QCOMPARE(row->text(), QStringLiteral("Lock"));
    QCOMPARE(row->accessibleDescription(), QString());
    QWidget* const lockPane = pane(QStringLiteral("lock"));
    QVERIFY(lockPane);
    page->showSection(AirSettingsPage::Section::Privacy);
    row->click();
    settle(lockPane);
    QCOMPARE(page->currentSection(), AirSettingsPage::Section::Privacy);
    QVERIFY(lockPane->isVisible());
    QVERIFY(!privacy->isVisible());
    const QStringList words = wordsIn(QStringLiteral("lock"));
    QCOMPARE(words.value(0), QStringLiteral("Lock"));
    const QStringList titles = {QStringLiteral("App lock"), QStringLiteral("Lock timeout"),
                                QStringLiteral("PIN or password"), QStringLiteral("Change the PIN"),
                                QStringLiteral("Change the lock password"),
                                QStringLiteral("Open the profile only with the PIN"),
                                QStringLiteral("New recovery key"), QStringLiteral("Erase after 10 wrong tries"),
                                QStringLiteral("Create a second space"), QStringLiteral("Delete this space"),
                                QStringLiteral("Erase everything")};
    int last = -1;
    for (const QString& title : titles) {
        const int at = words.indexOf(title);
        QVERIFY2(at > last, qPrintable(title + QStringLiteral(" at %1, after %2").arg(at).arg(last)));
        last = at;
    }
    for (const QString& line :
         {QStringLiteral("Khandaq asks for a PIN or a password when it opens, when you lock it and after the time below."),
          QStringLiteral("After ten wrong tries in a row, everything Khandaq keeps on this computer is erased."),
          QStringLiteral("Its own chats, contacts and Khandaq ID, opened by its own PIN on the same lock screen."),
          QStringLiteral("Its chats, contacts, files and settings are erased, and Khandaq returns to your other space, "
                         "locked.")}) {
        QVERIFY2(words.contains(line), qPrintable(line));
    }
    // Back: Privacy again, its Lock row in place.
    auto* const back = lockPane->findChild<QAbstractButton*>(QStringLiteral("settingsBack_lock"));
    QVERIFY(back);
    QCOMPARE(back->text(), QStringLiteral("Back"));
    back->click();
    settle(privacy);
    QVERIFY(privacy->isVisible());
    QVERIFY(!lockPane->isVisible());
    QCOMPARE(page->currentSection(), AirSettingsPage::Section::Privacy);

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
    // A group with no row shown is hidden whole, so it leaves no gap.
    QVERIFY(lockPane->findChild<QWidget*>(QStringLiteral("settingsGroup_lockRecovery"))->isHidden());
    QVERIFY(lockPane->findChild<QWidget*>(QStringLiteral("settingsGroup_lockSpace"))->isHidden());

    // KHANDAQ (task 18, D6): level 2 is a row of a lock that is set.
    auto* const levelTwo = page->findChild<QAbstractButton*>(QStringLiteral("settingsLockLevelTwo"));
    QVERIFY(levelTwo);
    QVERIFY(levelTwo->parentWidget()->isHidden());

    QVERIFY(LockSetup::make(folder, QStringLiteral("482915"), LockVault::Format::Six).written);
    page->refresh();
    QVERIFY(toggle->isChecked());
    QVERIFY(!after->isHidden());
    QVERIFY(!format->isHidden());
    QCOMPARE(after->findChild<QAbstractButton*>()->text(), QStringLiteral("After 1 minute"));
    // A profile without a password of its own takes no level 2: the row waits, and says where its password is set.
    QVERIFY(!levelTwo->parentWidget()->isHidden());
    QVERIFY(!levelTwo->parentWidget()->isEnabled());
    QVERIFY(!levelTwo->isChecked());
    QVERIFY(wordsIn(QStringLiteral("lock")).contains(AirStrings::text(AirStrings::Text::LockLevelTwoNoPassword)));
    QVERIFY(!wordsIn(QStringLiteral("lock")).contains(AirStrings::text(AirStrings::Text::LockLevelTwoDetail)));
    QVERIFY(!changePin->parentWidget()->isHidden());
    QVERIFY(changePassword->parentWidget()->isHidden());
    QVERIFY(!eraseAfterTen->parentWidget()->isHidden());
    QVERIFY(!lockPane->findChild<QWidget*>(QStringLiteral("settingsGroup_lockRecovery"))->isHidden());
    QVERIFY(LockSetup::remove(folder));
    page->refresh();
    QVERIFY(!toggle->isChecked());
}

/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Privacy): Send read receipts, Show that I'm
 * typing, Keep chat history, Block screenshots where the system has it, then Lock, Blocked and Hidden in groups, rows
 * that open their pages; Blocked and Hidden in groups say None or how many, with their lines under them.
 */
void TestAirSettingsPage::privacyIsInTheContractsOrderWithItsListsBehindRows()
{
    QWidget* const privacy = pane(QStringLiteral("privacy"));
    QVERIFY(privacy);
    const QStringList words = wordsIn(QStringLiteral("privacy"));
    QStringList titles = {QStringLiteral("Send read receipts"), QStringLiteral("Show that I'm typing"),
                          QStringLiteral("Keep chat history")};
    if (Capture::canExclude()) {
        titles << QStringLiteral("Block screenshots");
    }
    int last = -1;
    for (const QString& title : titles) {
        const int at = words.indexOf(title);
        QVERIFY2(at > last, qPrintable(title));
        last = at;
    }
    // The rows that open pages, after the switches, in their order.
    QStringList rows;
    for (const QAbstractButton* const button : privacy->findChildren<QAbstractButton*>()) {
        if (button->objectName().endsWith(QStringLiteral("Row"))) {
            rows << button->objectName();
        }
    }
    QCOMPARE(rows, (QStringList{QStringLiteral("settingsLockRow"), QStringLiteral("settingsBlockedRow"),
                                QStringLiteral("settingsHiddenRow")}));
    QVERIFY(words.contains(QStringLiteral("Requests from blocked keys are not shown. The list is kept on this device only.")));
    QVERIFY(words.contains(QStringLiteral("Their messages are not shown in any group. The list is kept on this device only.")));
    // The lists themselves are on their pages.
    QVERIFY(!privacy->findChild<QWidget*>(QStringLiteral("blockedKeys")));
    QVERIFY(!privacy->findChild<QWidget*>(QStringLiteral("hiddenMembers")));
    QVERIFY(pane(QStringLiteral("blocked"))->findChild<QWidget*>(QStringLiteral("blockedKeys")));
    QVERIFY(pane(QStringLiteral("hidden"))->findChild<QWidget*>(QStringLiteral("hiddenMembers")));

    auto* const blocked = privacy->findChild<QAbstractButton*>(QStringLiteral("settingsBlockedRow"));
    auto* const hidden = privacy->findChild<QAbstractButton*>(QStringLiteral("settingsHiddenRow"));
    QVERIFY(blocked && hidden);
    page->refresh();
    QCOMPARE(blocked->text(), QStringLiteral("Blocked"));
    QCOMPARE(blocked->accessibleDescription(), QStringLiteral("None"));
    QCOMPARE(hidden->text(), QStringLiteral("Hidden in groups"));
    QCOMPARE(hidden->accessibleDescription(), QStringLiteral("None"));
    // A key blocked, two members hidden: the rows count them at once.
    const ToxPk key(QByteArray(32, '\x5a'));
    local->block(key);
    settings->setHiddenMembers({QString(64, QLatin1Char('B')), QString(64, QLatin1Char('C'))});
    QCOMPARE(blocked->accessibleDescription(), QStringLiteral("1"));
    QCOMPARE(hidden->accessibleDescription(), QStringLiteral("2"));
    // A row opens its page, whose list has no title of its own over it (the page's heading says it).
    page->showSection(AirSettingsPage::Section::Privacy);
    blocked->click();
    QWidget* const blockedPane = pane(QStringLiteral("blocked"));
    settle(blockedPane);
    QVERIFY(blockedPane->isVisible());
    int titled = 0;
    for (const QLabel* const label : blockedPane->findChildren<QLabel*>()) {
        titled += label->isVisibleTo(blockedPane) && label->text() == QStringLiteral("Blocked");
    }
    QCOMPARE(titled, 1);
    QVERIFY(blockedPane->findChild<QAbstractButton*>(QStringLiteral("unblockKey")));
    blockedPane->findChild<QAbstractButton*>(QStringLiteral("settingsBack_blocked"))->click();
    settle(privacy);
    QVERIFY(privacy->isVisible());
    local->unblock(key.toString());
    settings->setHiddenMembers({});
    QCOMPARE(blocked->accessibleDescription(), QStringLiteral("None"));
}

/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Appearance): Mode, Theme, Message size,
 * Interface size, Font per script, Line spacing with Default, Chat list, the exchange and Restore, as on the phones; the
 * desktop had Interface size and Chat list under the theme and Line spacing in Message size.
 */
void TestAirSettingsPage::theAppearanceIsInThePhonesOrder()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    QStringList groups;
    for (const QWidget* const holder : appearance->findChildren<QWidget*>()) {
        if (holder->objectName().startsWith(QStringLiteral("settingsGroup_"))) {
            groups << holder->objectName().mid(QStringLiteral("settingsGroup_").size());
        }
    }
    QCOMPARE(groups, (QStringList{QStringLiteral("look"), QStringLiteral("theme"), QStringLiteral("text"),
                                  QStringLiteral("sizes"), QStringLiteral("faces"), QStringLiteral("spacing"),
                                  QStringLiteral("list"), QStringLiteral("exchange"),
                                  QStringLiteral("restoreAppearance")}));
    const auto titleOf = [appearance](const QString& group) {
        QWidget* const holder = appearance->findChild<QWidget*>(QStringLiteral("settingsGroup_") + group);
        return holder ? holder->findChild<QLabel*>(QString(), Qt::FindDirectChildrenOnly)->text() : QString();
    };
    QCOMPARE(titleOf(QStringLiteral("text")), QStringLiteral("Message size"));
    QCOMPARE(titleOf(QStringLiteral("sizes")), QStringLiteral("Interface size"));
    QCOMPARE(titleOf(QStringLiteral("faces")), QStringLiteral("Font per script"));
    QCOMPARE(titleOf(QStringLiteral("spacing")), QStringLiteral("Line spacing"));
    // Line spacing and Default are in their group, no longer in Message size; Chat list stands alone.
    QWidget* const spacing = appearance->findChild<QWidget*>(QStringLiteral("settingsGroup_spacing"));
    QVERIFY(spacing->findChild<QWidget*>(QStringLiteral("settingsTextDefault")));
    QWidget* const text = appearance->findChild<QWidget*>(QStringLiteral("settingsGroup_text"));
    QVERIFY(!text->findChild<QWidget*>(QStringLiteral("settingsTextDefault")));
    int spacingTitles = 0;
    for (const QLabel* const label : appearance->findChildren<QLabel*>()) {
        spacingTitles += label->isVisibleTo(appearance) && label->text() == QStringLiteral("Line spacing");
    }
    QCOMPARE(spacingTitles, 1);
}

/**
 * KHANDAQ (K5, X-2): Interface size is drawn as Message size: the phones' presets from M (M, L, XL) and Exact size,
 * 100 to 200 % in steps of 5; the desktop's 175 and 200 % stay until the owner decides, and XS and S are left out, as
 * Qt 5 draws a window broken below 100 %. A size kept before reads as it was (125 is XL, 110 an exact size). A choice is
 * kept at once, says it takes effect after a restart, and offers the restart; the size in force again says nothing.
 */
void TestAirSettingsPage::theInterfaceSizeIsMToXlAndAnExactSize()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    QWidget* const sizes = appearance->findChild<QWidget*>(QStringLiteral("settingsGroup_sizes"));
    QVERIFY(sizes);
    auto* const segment = sizes->findChild<AirSegment*>();
    auto* const exact = sizes->findChild<QSpinBox*>(QStringLiteral("settingsInterfaceSizeExact"));
    auto* const later = sizes->findChild<QLabel*>(QStringLiteral("settingsInterfaceSizeLater"));
    QVERIFY(segment && exact && later);
    // A window that can be as small as it likes: the offscreen screen (800 x 600) has room for every size.
    page->setMinimumSize(QSize(1, 1));
    page->refresh();
    QCOMPARE(segment->accessibleName(), QStringLiteral("Interface size"));
    QStringList shown;
    QStringList spoken;
    for (int index = 0; index < 3; ++index) {
        shown << segment->choice(index)->text();
        spoken << segment->choice(index)->accessibleName();
    }
    QCOMPARE(shown, (QStringList{QStringLiteral("M"), QStringLiteral("L"), QStringLiteral("XL")}));
    QCOMPARE(spoken, (QStringList{QStringLiteral("Medium"), QStringLiteral("Large"), QStringLiteral("Extra large")}));
    QVERIFY(!segment->choice(3));
    QCOMPARE(exact->minimum(), 100);
    QCOMPARE(exact->maximum(), 200);
    QCOMPARE(exact->singleStep(), 5);
    QCOMPARE(exact->accessibleName(), QStringLiteral("Exact interface size"));

    // Kept before: 125 is XL, 110 an exact size.
    settings->setInterfaceScale(125);
    page->refresh();
    QCOMPARE(segment->current(), 2);
    QCOMPARE(exact->value(), 125);
    settings->setInterfaceScale(110);
    page->refresh();
    QCOMPARE(segment->current(), -1);
    QCOMPARE(exact->value(), 110);
    QVERIFY(!later->isHidden());

    settings->setInterfaceScale(100);
    page->refresh();
    QCOMPARE(segment->current(), 0);
    QVERIFY(later->isHidden());
    QSignalSpy restart(page.get(), &AirSettingsPage::restartRequested);
    segment->choice(1)->click();
    QCOMPARE(settings->getInterfaceScale(), 112.5);
    QCOMPARE(exact->value(), 113);
    QCOMPARE(later->text(), QStringLiteral("Takes effect after Khandaq restarts."));
    QVERIFY(!later->isHidden());
    AirDialog* const asked = openDialog(page.get());
    QVERIFY(asked);
    asked->findChild<QAbstractButton*>(QStringLiteral("dialogCancel"))->click();
    QCOMPARE(restart.count(), 0);

    // The largest exact size, the desktop's 200 %.
    exact->setValue(200);
    emit exact->editingFinished();
    QCOMPARE(settings->getInterfaceScale(), 200.0);
    QCOMPARE(segment->current(), -1);
    AirDialog* const again = openDialog(page.get());
    QVERIFY(again);
    again->accept();
    QCOMPARE(restart.count(), 1);

    // Back to the size in force: nothing to restart for.
    segment->choice(0)->click();
    QCOMPARE(settings->getInterfaceScale(), 100.0);
    QVERIFY(later->isHidden());
    QVERIFY(!openDialog(page.get()));

    // A size the screen has no room for is not offered (InterfaceScale::fits): a window no smaller than 720 x 480 on
    // the screen of 800 x 600 takes 110 % at most, so L and XL wait and Exact size stops there.
    page->setMinimumSize(QSize(720, 480));
    page->refresh();
    QVERIFY(segment->choice(0)->isEnabled());
    QVERIFY(!segment->choice(1)->isEnabled());
    QVERIFY(!segment->choice(2)->isEnabled());
    QCOMPARE(exact->maximum(), 110);
}

/**
 * KHANDAQ (K5, X-2; LARGE-FILES.md section 2): Download attachments from least to most, Never, Small files, Always,
 * as the phones order theirs; each choice keeps the same rule it kept before.
 */
void TestAirSettingsPage::theDownloadChoicesGoFromLeastToMost()
{
    QWidget* const data = pane(QStringLiteral("data"));
    QVERIFY(data);
    AirSegment* attachments = nullptr;
    for (AirSegment* const segment : data->findChildren<AirSegment*>()) {
        if (segment->accessibleName() == QStringLiteral("Download attachments")) {
            attachments = segment;
        }
    }
    QVERIFY(attachments);
    QStringList texts;
    for (int index = 0; index < 3; ++index) {
        texts << attachments->choice(index)->text();
    }
    QCOMPARE(texts, (QStringList{QStringLiteral("Never"), QStringLiteral("Small files"), QStringLiteral("Always")}));
    const qint64 limit = 50 * Air::bytesPerMegabyte;
    settings->setMaxAutoAcceptSize(static_cast<size_t>(limit));
    settings->setAutoSaveEnabled(true);
    page->refresh();
    QCOMPARE(attachments->current(), 1);
    attachments->choice(0)->click();
    QCOMPARE(Air::attachmentMode(settings->getAutoSaveEnabled(), static_cast<qint64>(settings->getMaxAutoAcceptSize())),
             Air::AttachmentMode::Never);
    attachments->choice(2)->click();
    QCOMPARE(Air::attachmentMode(settings->getAutoSaveEnabled(), static_cast<qint64>(settings->getMaxAutoAcceptSize())),
             Air::AttachmentMode::Always);
    QCOMPARE(attachments->current(), 2);
    attachments->choice(1)->click();
    QCOMPARE(attachments->current(), 1);
}

/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md, Network): Connect through your own proxy is a switch; Proxy type, SOCKS5 or
 * HTTP, SOCKS5 by default, the address and the port show while it is on, and the type picked last comes back with it.
 */
void TestAirSettingsPage::theProxyIsASwitchWithItsType()
{
    QWidget* const network = pane(QStringLiteral("network"));
    QVERIFY(network);
    settings->setProxyType(Settings::ProxyType::ptNone);
    page->refresh();
    auto* const proxy = network->findChild<AirSwitch*>(QStringLiteral("settingsProxy"));
    QWidget* const typeRow = network->findChild<QWidget*>(QStringLiteral("settingsProxyType"));
    QWidget* const address = network->findChild<QWidget*>(QStringLiteral("settingsProxyAddress"));
    QVERIFY(proxy && typeRow && address);
    QCOMPARE(proxy->accessibleName(), QStringLiteral("Connect through your own proxy"));
    auto* const types = typeRow->findChild<AirSegment*>();
    QVERIFY(types);
    QCOMPARE(types->accessibleName(), QStringLiteral("Proxy type"));
    QCOMPARE(types->choice(0)->text(), QStringLiteral("SOCKS5"));
    QCOMPARE(types->choice(1)->text(), QStringLiteral("HTTP"));
    QVERIFY(!proxy->isChecked());
    QVERIFY(typeRow->isHidden());
    QVERIFY(address->parentWidget()->isHidden());
    proxy->click();
    QVERIFY(settings->getProxyType() == Settings::ProxyType::ptSOCKS5);
    QVERIFY(!typeRow->isHidden());
    QVERIFY(!address->parentWidget()->isHidden());
    QCOMPARE(types->current(), 0);
    types->choice(1)->click();
    QVERIFY(settings->getProxyType() == Settings::ProxyType::ptHTTP);
    proxy->click();
    QVERIFY(settings->getProxyType() == Settings::ProxyType::ptNone);
    QVERIFY(typeRow->isHidden());
    proxy->click();
    QVERIFY(settings->getProxyType() == Settings::ProxyType::ptHTTP);
    settings->setProxyType(Settings::ProxyType::ptNone);
    // The group of the log: Log for support.
    QVERIFY(wordsIn(QStringLiteral("network")).contains(QStringLiteral("Log for support")));
    QVERIFY(!wordsIn(QStringLiteral("network")).contains(QStringLiteral("Technical log")));
}

/**
 * KHANDAQ (NET-02, docs/NETWORK.md rules 47, 48 and 50): the switch stores the type of the proxy at once, before an
 * address is typed: the next login then holds the network (it went direct), and the fields say why, as the page opens
 * and as they are typed, in the phones' words.
 */
void TestAirSettingsPage::aProxySwitchedOnBeforeItsAddressHoldsTheNetworkAndSaysWhy()
{
    QWidget* const network = pane(QStringLiteral("network"));
    QVERIFY(network);
    settings->setProxyType(Settings::ProxyType::ptNone);
    settings->setProxyAddr(QString());
    settings->setProxyPort(1080);
    page->refresh();
    auto* const proxy = network->findChild<AirSwitch*>(QStringLiteral("settingsProxy"));
    auto* const refusal = network->findChild<QLabel*>(QStringLiteral("settingsProxyRefusal"));
    auto* const address = network->findChild<AirTextField*>(QStringLiteral("settingsProxyAddress"));
    auto* const port = network->findChild<QSpinBox*>(QStringLiteral("settingsProxyPort"));
    QVERIFY(proxy && refusal && address && port);
    QTextEdit* const field = address->edit();
    QVERIFY(field);
    QVERIFY(refusal->isHidden());

    proxy->click();
    QVERIFY(settings->getProxyType() == Settings::ProxyType::ptSOCKS5);
    QCOMPARE(settings->getProxyAddr(), QString());
    QVERIFY(!refusal->isHidden());
    QCOMPARE(refusal->text(),
             QStringLiteral("Enter the address of the proxy first: an IP address, such as 127.0.0.1."));
    // What the next login makes of these settings: no proxy, no UDP, no local network, and the core holds.
    {
        const std::unique_ptr<ToxOptions> options = ToxOptions::makeToxOptions(QByteArray(), *settings);
        QVERIFY(options);
        QCOMPARE(options->heldFor(), ToxOptions::ProxyFault::Address);
        QCOMPARE(tox_options_get_proxy_type(*options), TOX_PROXY_TYPE_NONE);
        QVERIFY(!tox_options_get_udp_enabled(*options));
        QVERIFY(!tox_options_get_local_discovery_enabled(*options));
    }

    field->setFocus();
    QTest::keyClicks(field, QStringLiteral("127.0.0.1"));
    QCOMPARE(settings->getProxyAddr(), QStringLiteral("127.0.0.1"));
    QVERIFY(refusal->isHidden());
    {
        const std::unique_ptr<ToxOptions> options = ToxOptions::makeToxOptions(QByteArray(), *settings);
        QVERIFY(options);
        QCOMPARE(options->heldFor(), ToxOptions::ProxyFault::None);
        QCOMPARE(tox_options_get_proxy_type(*options), TOX_PROXY_TYPE_SOCKS5);
    }

    port->setValue(0);
    emit port->editingFinished();
    QCOMPARE(settings->getProxyPort(), static_cast<quint16>(0));
    QVERIFY(!refusal->isHidden());
    QCOMPARE(refusal->text(), QStringLiteral("Enter a port from 1 to 65535."));

    // As the page opens with them stored.
    page->refresh();
    QVERIFY(!refusal->isHidden());
    QCOMPARE(refusal->text(), QStringLiteral("Enter a port from 1 to 65535."));
    // Off, nothing to say.
    proxy->click();
    QVERIFY(settings->getProxyType() == Settings::ProxyType::ptNone);
    QVERIFY(refusal->isHidden());
    settings->setProxyAddr(QString());
    settings->setProxyPort(0);
    page->refresh();
}

/**
 * KHANDAQ (NET-02, docs/NETWORK.md rule 50): held, the state of the node says what the proxy's fields lack, in the
 * same words, and that the next login takes them once they are right; else what the state means.
 */
void TestAirSettingsPage::theStateOfAHeldNodeSaysWhatTheProxyLacks()
{
    const QString lacks = QStringLiteral("Enter a port from 1 to 65535.");
    QCOMPARE(AirSettingsPage::nodeLine(Air::NetworkState::Connecting, true, lacks), lacks);
    QCOMPARE(AirSettingsPage::nodeLine(Air::NetworkState::Offline, true, lacks), lacks);
    QCOMPARE(AirSettingsPage::nodeLine(Air::NetworkState::Connecting, true, QString()),
             QStringLiteral("Network settings take effect the next time you log in."));
    QCOMPARE(AirSettingsPage::nodeLine(Air::NetworkState::Connecting, false, lacks),
             AirStrings::networkMeaning(Air::NetworkState::Connecting));
}

/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md, About): Version, Build, Website, the owner, Check for updates and Check for
 * updates automatically, Toxcore version, Qt version, then the licences with qTox and its contributors.
 */
void TestAirSettingsPage::aboutIsInThePhonesOrder()
{
    QWidget* const about = pane(QStringLiteral("about"));
    QVERIFY(about);
    QStringList order;
    for (const QWidget* const widget : about->findChildren<QWidget*>()) {
        const QString name = widget->objectName();
        if (QStringList{QStringLiteral("settingsVersion"), QStringLiteral("settingsCommit"),
                        QStringLiteral("settingsWebsite"), QStringLiteral("settingsOwnerSite"),
                        QStringLiteral("settingsCheckNow"), QStringLiteral("settingsToxcore"),
                        QStringLiteral("settingsQt"), QStringLiteral("settingsContributors"),
                        QStringLiteral("settingsLicense")}
                .contains(name)) {
            order << name;
        }
    }
    QStringList expected{QStringLiteral("settingsVersion"), QStringLiteral("settingsCommit"),
                         QStringLiteral("settingsWebsite"), QStringLiteral("settingsOwnerSite")};
    if (about->findChild<QWidget*>(QStringLiteral("settingsCheckNow"))) {
        expected << QStringLiteral("settingsCheckNow");
    }
    expected << QStringLiteral("settingsToxcore") << QStringLiteral("settingsQt")
             << QStringLiteral("settingsContributors") << QStringLiteral("settingsLicense");
    QCOMPARE(order, expected);
    auto* const website = about->findChild<QAbstractButton*>(QStringLiteral("settingsWebsite"));
    QCOMPARE(website->text(), QStringLiteral("khandaq.org"));
    const QStringList words = wordsIn(QStringLiteral("about"));
    QVERIFY(words.indexOf(QStringLiteral("Website")) < words.indexOf(QStringLiteral("Owner and developer: Isa Dagestani")));
    if (auto* const check = about->findChild<QAbstractButton*>(QStringLiteral("settingsCheckNow"))) {
        QCOMPARE(check->text(), QStringLiteral("Check for updates"));
        QVERIFY(words.contains(QStringLiteral("Check for updates automatically")));
    }
}

/**
 * KHANDAQ (K5, X-2): the words the contract chose, in English and as the phones say them in Russian, Arabic and
 * Chinese (tools/settings/check_settings_words.py checks every key of the English table).
 */
void TestAirSettingsPage::theWordsAreTheContractsInEveryLanguage()
{
    struct Said
    {
        QString section;
        QStringList en;
        QStringList ru;
        QStringList ar;
        QStringList zh;
    };
    const QList<Said> all = {
        {QStringLiteral("notifications"),
         {QStringLiteral("While your status is Busy (My profile, Status) messages come without a sound, unless this is on.")},
         {QStringLiteral("Пока у вас статус «Занят» (Мой профиль, Статус), сообщения приходят без звука, если это выключено.")},
         {QStringLiteral("عندما تكون حالتك «مشغول» (ملفي الشخصي، الحالة) تصل الرسائل بلا صوت، ما لم يكن هذا مفعّلًا.")},
         {QStringLiteral("当你的状态为“忙碌”（我的资料，状态）时，消息到达时不发出声音，除非开启此项。")}},
        {QStringLiteral("privacy"),
         {QStringLiteral("Turned off, others don't see that you have read their messages."), QStringLiteral("Lock")},
         {QStringLiteral("Если выключить, собеседники не увидят, что вы прочитали их сообщения."), QStringLiteral("Блокировка")},
         {QStringLiteral("عند الإيقاف لن يرى الآخرون أنك قرأت رسائلهم."), QStringLiteral("القفل")},
         {QStringLiteral("关闭后，对方看不到你已读过他们的消息。"), QStringLiteral("锁定")}},
        {QStringLiteral("lock"),
         {QStringLiteral("App lock"), QStringLiteral("Lock timeout"), QStringLiteral("Create a second space")},
         {QStringLiteral("Блокировка приложения"), QStringLiteral("Тайм-аут блокировки"),
          QStringLiteral("Создать второе пространство")},
         {QStringLiteral("قفل التطبيق"), QStringLiteral("مهلة القفل"), QStringLiteral("إنشاء مساحة ثانية")},
         {QStringLiteral("应用锁"), QStringLiteral("自动锁定时间"), QStringLiteral("创建第二个空间")}},
        {QStringLiteral("transfer"),
         {QStringLiteral("Export profile"), QStringLiteral("Import profile")},
         {QStringLiteral("Экспорт профиля"), QStringLiteral("Импорт профиля")},
         {QStringLiteral("تصدير الملف الشخصي"), QStringLiteral("استيراد ملف شخصي")},
         {QStringLiteral("导出档案"), QStringLiteral("导入档案")}},
        {QStringLiteral("network"),
         {QStringLiteral("Connect through your own proxy"), QStringLiteral("Log for support")},
         {QStringLiteral("Подключение через свой прокси"), QStringLiteral("Журнал для поддержки")},
         {QStringLiteral("الاتصال عبر وكيلك الخاص"), QStringLiteral("سجل للدعم الفني")},
         {QStringLiteral("通过你自己的代理连接"), QStringLiteral("供客服查看的日志")}},
    };
    const QStringList languages{QStringLiteral("en"), QStringLiteral("ru"), QStringLiteral("ar"),
                                QStringLiteral("zh_CN")};
    for (int language = 0; language < languages.size(); ++language) {
        Translator::translate(languages.at(language));
        for (const Said& said : all) {
            const QStringList& wanted = language == 0   ? said.en
                                        : language == 1 ? said.ru
                                        : language == 2 ? said.ar
                                                        : said.zh;
            const QStringList words = wordsIn(said.section);
            for (const QString& one : wanted) {
                QVERIFY2(words.contains(one), qPrintable(languages.at(language) + QStringLiteral(" ")
                                                         + said.section + QStringLiteral(": ") + one));
            }
        }
    }
    Translator::translate(QStringLiteral("en"));
}

/**
 * KHANDAQ (K5, X-2, decision X-7; docs/PARITY-settings.md, Notifications): Notify about new messages, Notification
 * content, System notifications and Open the window, Sound, Sound while Busy with its line, then Groups.
 */
void TestAirSettingsPage::notificationsAreInTheOrderOfX7()
{
    const QStringList words = wordsIn(QStringLiteral("notifications"));
    int last = -1;
    for (const QString& row :
         {QStringLiteral("Notify about new messages"), QStringLiteral("Notification content"),
          QStringLiteral("System notifications"), QStringLiteral("Open the window on a new message"),
          QStringLiteral("Sound"), QStringLiteral("Sound while Busy"),
          QStringLiteral("While your status is Busy (My profile, Status) messages come without a sound, unless this "
                         "is on."),
          QStringLiteral("Groups"), QStringLiteral("Only when someone mentions you")}) {
        const int at = words.indexOf(row);
        QVERIFY2(at > last, qPrintable(row));
        last = at;
    }
}

/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md, Calls; DESIGN-call-quality.md section 3): Call sound with Audio quality
 * first (High, Medium, Low, its line under it saying when it applies), then Echo cancellation, Noise reduction and
 * Automatic microphone level, each with its line under it, not in a tooltip; Call video with Camera
 * quality, HD or Full HD, and its line under it (task 55, DESIGN-call-quality.md section 8).
 */
void TestAirSettingsPage::theCallsSayTheirLinesUnderTheirRows()
{
    SilentAudio audio;
    CameraSource camera(*settings);
    Style style;
    auto* const form = new AVForm(audio, nullptr, camera, settings.get(), settings.get(), style);
    page.reset(new AirSettingsPage(*settings, nullptr, info, *local, form, nullptr));
    page->resize(960, 720);
    page->show();
    auto* const sound = form->findChild<QGroupBox*>(QStringLiteral("audioGroup"));
    auto* const video = form->findChild<QGroupBox*>(QStringLiteral("videoGroup"));
    QVERIFY(sound && video);
    QCOMPARE(sound->title(), QStringLiteral("Call sound"));
    QCOMPARE(video->title(), QStringLiteral("Call video"));
    auto* const quality = form->findChild<QComboBox*>(QStringLiteral("audioQualityComboBox"));
    QVERIFY(quality);
    QStringList items;
    for (int index = 0; index < quality->count(); ++index) {
        items << quality->itemText(index);
    }
    QCOMPARE(items, (QStringList{QStringLiteral("High"), QStringLiteral("Medium"), QStringLiteral("Low")}));
    QCOMPARE(quality->toolTip(), QString());
    // They follow the language of the interface, as the phones' do; they kept the one the form was made in.
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(quality->itemText(0), QStringLiteral("Высокое"));
    QCOMPARE(quality->itemText(2), QStringLiteral("Низкое"));
    QCOMPARE(sound->title(), QStringLiteral("Звук в звонках"));
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(quality->itemText(1), QStringLiteral("Medium"));
    QCOMPARE(quality->currentData().toInt(), 64);
    auto* const grid = qobject_cast<QGridLayout*>(sound->layout());
    QVERIFY(grid);
    const auto rowOf = [grid](QWidget* widget) {
        int row = -1;
        int column = 0;
        int rowSpan = 0;
        int columnSpan = 0;
        grid->getItemPosition(grid->indexOf(widget), &row, &column, &rowSpan, &columnSpan);
        return row;
    };
    QCOMPARE(rowOf(quality), 0);
    const struct
    {
        const char* row;
        const char* line;
        QString words;
    } lines[] = {
        {"audioQualityComboBox", "audioQualityNote",
         QStringLiteral("Higher quality sounds clearer and uses more data. Applies from the next call.")},
        {"cbEchoCancellation", "echoCancellationNote",
         QStringLiteral("In a call, takes the sound of your speakers out of your microphone, so the other side does not "
                        "hear themselves.")},
        {"cbNoiseReduction", "noiseReductionNote",
         QStringLiteral("In a call, takes a steady background noise, such as a fan or traffic, out of your voice.")},
        {"cbAutoMicLevel", "autoMicLevelNote",
         QStringLiteral("In a call, raises a quiet voice and lowers a loud one, so the other side hears you at one level.")},
    };
    int last = -1;
    for (const auto& line : lines) {
        auto* const control = form->findChild<QWidget*>(QLatin1String(line.row));
        auto* const label = form->findChild<QLabel*>(QLatin1String(line.line));
        QVERIFY2(control && label, line.line);
        QCOMPARE(label->text(), line.words);
        QCOMPARE(control->toolTip(), QString());
        QCOMPARE(rowOf(label), rowOf(control) + 1);
        QVERIFY(rowOf(control) > last);
        last = rowOf(label);
    }
    // The devices and their levels after the switches.
    QVERIFY(rowOf(form->findChild<QWidget*>(QStringLiteral("outDevCombobox"))) > last);
    // Camera quality under the device of the camera, with its line under it; the list of the
    // screens between them, for a screen alone.
    auto* const cameraGrid = video->findChild<QGridLayout*>(QStringLiteral("gridLayout_2"));
    auto* const cameraLabel = form->findChild<QLabel*>(QStringLiteral("cameraQualityLabel"));
    auto* const choices = form->findChild<AirSegment*>(QStringLiteral("cameraQualitySegment"));
    auto* const cameraLine = form->findChild<QLabel*>(QStringLiteral("cameraQualityNote"));
    auto* const device = form->findChild<QWidget*>(QStringLiteral("videoDevCombobox"));
    auto* const screens = form->findChild<QWidget*>(QStringLiteral("videoModescomboBox"));
    QVERIFY(cameraGrid && cameraLabel && choices && cameraLine && device && screens);
    QCOMPARE(cameraLabel->text(), QStringLiteral("Camera quality"));
    QCOMPARE(cameraLabel->toolTip(), QString());
    QVERIFY(choices->choice(0) && choices->choice(1) && !choices->choice(2));
    QCOMPARE(choices->choice(0)->text(), QStringLiteral("HD"));
    QCOMPARE(choices->choice(1)->text(), QStringLiteral("Full HD"));
    QCOMPARE(cameraLine->text(),
             QStringLiteral("For calls and for videos you record in Khandaq. Full HD is sharper "
                            "and takes more data; a call still sends what the network carries. "
                            "Applies from the next call."));
    QVERIFY(cameraLine->property("airNote").toBool());
    const auto cameraRowOf = [cameraGrid](QWidget* widget) {
        int row = -1;
        int column = 0;
        int rowSpan = 0;
        int columnSpan = 0;
        cameraGrid->getItemPosition(cameraGrid->indexOf(widget), &row, &column, &rowSpan,
                                    &columnSpan);
        return row;
    };
    QCOMPARE(cameraRowOf(device), 0);
    QCOMPARE(cameraRowOf(screens), 1);
    QCOMPARE(cameraRowOf(cameraLabel), 2);
    QCOMPARE(cameraRowOf(choices), 2);
    QCOMPARE(cameraRowOf(cameraLine), 3);
    QVERIFY(!screens->isVisibleTo(form));
    page.reset();
}

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): where the camera cannot give Full HD
 * (here no camera at all), Full HD stands off and the line under the row says so; a Full HD kept
 * there shows as HD, as it acts, and stays kept until HD is taken.
 */
void TestAirSettingsPage::fullHdStandsOffWhereTheCameraCannotGiveIt()
{
    settings->setCameraQuality(Air::CameraQuality::Choice::FullHd);
    SilentAudio audio;
    CameraSource camera(*settings);
    Style style;
    auto* const form = new AVForm(audio, nullptr, camera, settings.get(), settings.get(), style);
    page.reset(new AirSettingsPage(*settings, nullptr, info, *local, form, nullptr));
    page->resize(960, 720);
    page->show();
    auto* const quality = form->findChild<AirSegment*>(QStringLiteral("cameraQualitySegment"));
    auto* const off = form->findChild<QLabel*>(QStringLiteral("cameraQualityOffNote"));
    QVERIFY(quality && off);
    QCOMPARE(quality->current(), 0);
    QVERIFY(quality->choice(0)->isEnabled());
    QVERIFY(!quality->choice(1)->isEnabled());
    QVERIFY(off->isVisibleTo(form));
    QCOMPARE(off->text(), QStringLiteral("Full HD is not available on this device."));
    QVERIFY(off->property("airNote").toBool());
    QCOMPARE(Air::CameraQuality::key(settings->getCameraQuality()), QStringLiteral("fullhd"));
    // Neither an arrow nor a click takes it.
    quality->choice(0)->setFocus();
    QTest::keyClick(quality->choice(0), Qt::Key_Right);
    QCOMPARE(quality->current(), 0);
    QTest::mouseClick(quality->choice(1), Qt::LeftButton);
    QCOMPARE(quality->current(), 0);
    QCOMPARE(Air::CameraQuality::key(settings->getCameraQuality()), QStringLiteral("fullhd"));
    // HD taken is kept.
    QTest::mouseClick(quality->choice(0), Qt::LeftButton);
    QCOMPARE(quality->current(), 0);
    QCOMPARE(Air::CameraQuality::key(settings->getCameraQuality()), QStringLiteral("hd"));
    page.reset();
}

/**
 * KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality says the phones' words
 * in Russian, Arabic and Chinese, and follows the language of the interface.
 */
void TestAirSettingsPage::cameraQualitySaysThePhonesWordsInEveryLanguage()
{
    SilentAudio audio;
    CameraSource camera(*settings);
    Style style;
    auto* const form = new AVForm(audio, nullptr, camera, settings.get(), settings.get(), style);
    page.reset(new AirSettingsPage(*settings, nullptr, info, *local, form, nullptr));
    auto* const title = form->findChild<QLabel*>(QStringLiteral("cameraQualityLabel"));
    auto* const choices = form->findChild<AirSegment*>(QStringLiteral("cameraQualitySegment"));
    auto* const line = form->findChild<QLabel*>(QStringLiteral("cameraQualityNote"));
    auto* const off = form->findChild<QLabel*>(QStringLiteral("cameraQualityOffNote"));
    QVERIFY(title && choices && line && off);
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(title->text(), QStringLiteral("Качество камеры"));
    QCOMPARE(line->text(),
             QStringLiteral("Для звонков и для видео, которые вы снимаете в "
                            "Khandaq. Full HD чётче и тратит больше трафика; звонок "
                            "всё равно передаёт столько, сколько "
                            "выдерживает сеть. Действует со следующего "
                            "звонка."));
    QCOMPARE(off->text(), QStringLiteral("Full HD недоступно на этом устройстве."));
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(title->text(), QStringLiteral("جودة الكاميرا"));
    QCOMPARE(choices->choice(1)->text(), QStringLiteral("دقة كاملة (Full HD)"));
    Translator::translate(QStringLiteral("zh_CN"));
    QCOMPARE(choices->choice(0)->text(), QStringLiteral("HD"));
    QCOMPARE(choices->choice(1)->text(), QStringLiteral("全高清"));
    QCOMPARE(off->text(), QStringLiteral("此设备不支持全高清。"));
    Translator::translate(QStringLiteral("en"));
    QCOMPARE(title->text(), QStringLiteral("Camera quality"));
    QCOMPARE(choices->choice(1)->text(), QStringLiteral("Full HD"));
    page.reset();
}

/**
 * Settings as a person sees them, each section whole, into the folder KHANDAQ_SETTINGS_SHOTS names: Appearance, Privacy
 * and its Lock page with a lock set, Data and storage, Network with a proxy on, and About.
 */
void TestAirSettingsPage::settingsShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_SETTINGS_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_SETTINGS_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    const QString lockFolder = Paths().getSettingsDirPath();
    const bool locked = LockSetup::make(lockFolder, QStringLiteral("482915"), LockVault::Format::Six).written;
    settings->setProxyType(Settings::ProxyType::ptSOCKS5);
    page->resize(1100, 760);
    page->refresh();
    const auto shoot = [this, &folder](const QString& name) {
        QWidget* const holder = pane(name);
        if (!holder) {
            return false;
        }
        // The section on screen, so that its pane has the width the page gives it.
        AirSettingsPage::Section section = AirSettingsPage::Section::Privacy;
        if (AirSettingsPage::sectionNamed(name, &section)) {
            page->showSection(section);
        } else if (name == QStringLiteral("lock")) {
            page->showSection(AirSettingsPage::Section::Privacy);
            if (auto* const row = page->findChild<QAbstractButton*>(QStringLiteral("settingsLockRow"))) {
                row->click();
            }
        }
        settle(holder);
        auto* const scroller = qobject_cast<QScrollArea*>(holder);
        QWidget* const content = scroller ? scroller->widget() : holder;
        // The whole section at the width of the pane, however tall it is.
        const int width = scroller ? scroller->viewport()->width() : holder->width();
        QLayout* const layout = content->layout();
        const int height = layout && layout->hasHeightForWidth() ? layout->totalHeightForWidth(width)
                                                                 : content->sizeHint().height();
        content->resize(width, std::max(height, content->sizeHint().height()));
        QCoreApplication::processEvents();
        return content->grab().save(QDir(folder).filePath(QStringLiteral("settings-%1.png").arg(name)));
    };
    for (const QString& name : {QStringLiteral("appearance"), QStringLiteral("notifications"), QStringLiteral("privacy"),
                                QStringLiteral("lock"), QStringLiteral("data"), QStringLiteral("transfer"),
                                QStringLiteral("network"), QStringLiteral("about")}) {
        if (pane(name)) {
            QVERIFY2(shoot(name), qPrintable(name));
        }
    }
    settings->setProxyType(Settings::ProxyType::ptNone);
    if (locked) {
        QVERIFY(LockSetup::remove(lockFolder));
    }
}

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 9.2, 13.2): Notification content, the four levels of the profile, in
 * place of Show message text; it names the level in force and waits for Notify about new messages, as the switch did.
 */
void TestAirSettingsPage::theLevelOfNotificationsStandsInPlaceOfShowMessageText()
{
    const QStringList notifications = wordsIn(QStringLiteral("notifications"));
    QVERIFY(notifications.contains(QStringLiteral("Notification content")));
    QVERIFY(!notifications.contains(QStringLiteral("Show message text")));
    QWidget* const level = page->findChild<QWidget*>(QStringLiteral("settingsNotifyLevel"));
    QVERIFY(level);
    QAbstractButton* const menu = level->findChild<QAbstractButton*>();
    QVERIFY(menu);

    page->refresh();
    QCOMPARE(menu->text(), QStringLiteral("Normal"));
    QVERIFY(level->isEnabled());
    settings->setNotifyLevel(Air::Notify::Level::NoSender);
    page->refresh();
    QCOMPARE(menu->text(), QStringLiteral("No sender name"));
    settings->setNotifyLevel(Air::Notify::Level::Off);
    page->refresh();
    QCOMPARE(menu->text(), QStringLiteral("Off"));

    settings->setNotify(false);
    page->refresh();
    QVERIFY(!level->isEnabled());
    settings->setNotify(true);
    settings->setNotifyLevel(Air::Notify::Level::Normal);
    page->refresh();
    QVERIFY(level->isEnabled());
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
    // Match system and the languages offered.json lists, whichever they are.
    QCOMPARE(openLanguages(-1).size(),
             1 + int(sizeof(AirLanguageList::OFFERED) / sizeof(AirLanguageList::OFFERED[0])));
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
    // KHANDAQ (task 25, batch 0): then the languages offered.json offers, in the order of the set,
    // by the names the site gives them.
    QStringList listed{QStringLiteral("Match system *")};
    for (const char* const code : AirLanguageList::OFFERED) {
        listed.append(QString::fromUtf16(Air::listedLanguage(QLatin1String(code))->native));
    }
    QCOMPARE(openLanguages(-1), listed);
    QCOMPARE(listed.mid(1, 3), (QStringList{QStringLiteral("Русский"), QStringLiteral("English"),
                                            QStringLiteral("العربية")}));
    QVERIFY(listed.contains(QStringLiteral("简体中文")));

    // Russian is kept and named; Match system again forgets it.
    const int russian = listed.indexOf(QStringLiteral("Русский"));
    openLanguages(russian);
    QCOMPARE(settings->getTranslationChoice(), QStringLiteral("ru"));
    QCOMPARE(settings->getTranslation(), QStringLiteral("ru"));
    QCOMPARE(row->accessibleDescription(), QStringLiteral("Русский"));
    QCOMPARE(openLanguages(0).at(russian), QStringLiteral("Русский *"));
    QVERIFY(settings->getTranslationChoice().isEmpty());
    QCOMPARE(settings->getTranslation(), systemLanguage);

    // A language the list does not offer (one outside the set) reads as Match system.
    Translator::translate(QStringLiteral("en"));
    settings->setTranslation(QStringLiteral("he"));
    page->refresh();
    QCOMPARE(settings->getTranslation(), systemLanguage);
    QCOMPARE(row->accessibleDescription(), QStringLiteral("Match system"));
    QCOMPARE(openLanguages(-1).first(), QStringLiteral("Match system *"));
}

/**
 * KHANDAQ (task 25, batch 0): Settings with the Language menu open, in a language, light, mirrored
 * when it is written right to left, the menu drawn where it opens. KHANDAQ_LANGUAGE_SHOTS names a folder, KHANDAQ_SHOT_LANGUAGES the
 * languages, separated by commas (ar, fa and hi when it names none).
 */
void TestAirSettingsPage::languageShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_LANGUAGE_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_LANGUAGE_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    AirStyle::installFonts();
    settings->setThemeMode(Settings::ThemeMode::Light);
    const QString named = qEnvironmentVariable("KHANDAQ_SHOT_LANGUAGES");
    const QStringList languages =
        (named.isEmpty() ? QStringLiteral("ar,fa,hi") : named).split(QLatin1Char(','));
    page->resize(900, 640);
    for (const QString& language : languages) {
        Translator::translate(language);
        page->setLayoutDirection(QGuiApplication::layoutDirection());
        page->refresh();
        QCoreApplication::processEvents();
        QPixmap shot;
        QTimer::singleShot(200, [this, &shot] {
            auto* const menu = qobject_cast<QMenu*>(QApplication::activePopupWidget());
            if (!menu) {
                return;
            }
            shot = page->grab();
            QPainter painter(&shot);
            painter.drawPixmap(page->mapFromGlobal(menu->pos()), menu->grab());
            painter.end();
            menu->close();
        });
        languageRow()->click();
        QVERIFY2(!shot.isNull(), qPrintable(language));
        const QString name = QStringLiteral("settings-language-%1.png").arg(language);
        QVERIFY2(shot.save(QDir(folder).filePath(name)), qPrintable(name));
    }
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
}

namespace {
/** The words of a language whose translation this build does not carry, for one row. */
class RowWords : public QTranslator
{
public:
    RowWords(QString title_, QString value_)
        : title{std::move(title_)}
        , value{std::move(value_)}
    {
    }

    QString translate(const char* context, const char* sourceText, const char* disambiguation,
                      int n) const override
    {
        std::ignore = context;
        std::ignore = disambiguation;
        std::ignore = n;
        if (QLatin1String(sourceText) == QLatin1String("Language")) {
            return title;
        }
        return QLatin1String(sourceText) == QLatin1String("Match system") ? value : QString();
    }

    bool isEmpty() const override
    {
        return false;
    }

private:
    QString title;
    QString value;
};

/**
 * How wide the run of ink at the end of a row is, from its end edge in, up to the first gap as wide
 * as the one between the words and the value (Space::s12): the value of the row, drawn.
 */
int endInkWidth(const QImage& image, bool rightToLeft)
{
    const QColor ground = image.pixelColor(rightToLeft ? image.width() - 1 : 0, 0);
    const auto inked = [&image, &ground](int x) {
        for (int y = 0; y < image.height(); ++y) {
            const QColor pixel = image.pixelColor(x, y);
            if (std::abs(pixel.red() - ground.red()) + std::abs(pixel.green() - ground.green())
                    + std::abs(pixel.blue() - ground.blue())
                > 60) {
                return true;
            }
        }
        return false;
    };
    int first = -1;
    int last = -1;
    int gap = 0;
    for (int step = 0; step < image.width(); ++step) {
        const int x = rightToLeft ? step : image.width() - 1 - step;
        if (inked(x)) {
            first = first < 0 ? step : first;
            last = step;
            gap = 0;
        } else if (first >= 0 && ++gap >= AirTokens::Space::s12) {
            break;
        }
    }
    return first < 0 ? 0 : last - first + 1;
}
} // namespace

/**
 * KHANDAQ (task 25, batch 0): the Language row draws the whole of its value, "Match system" in the
 * language, when its title leaves room for it: Arabic, Persian and Hindi cut it at half the row
 * before ("حسب الن…"). Persian and Hindi words come from their translation memory here (this build
 * offers neither); the row is drawn and its value measured on the picture.
 */
void TestAirSettingsPage::theLanguageRowShowsItsWholeValue()
{
    struct Case
    {
        const char* code;
        QString title;
        QString value;
    };
    const Case cases[] = {
        {"ar", QString(), QString()},
        {"fa", QStringLiteral("زبان"), QStringLiteral("مطابق سیستم")},
        {"hi", QStringLiteral("भाषा"), QStringLiteral("सिस्टम के अनुसार")},
    };
    AirStyle::installFonts();
    settings->setThemeMode(Settings::ThemeMode::Light);
    page->resize(900, 640);
    page->show();
    QVERIFY(QTest::qWaitForWindowExposed(page.get()));
    for (const Case& one : cases) {
        // The words of the language first: the title is written again as the language changes.
        RowWords words(one.title, one.value);
        if (!one.value.isEmpty()) {
            QCoreApplication::installTranslator(&words);
        }
        Translator::translate(QLatin1String(one.code));
        page->setLayoutDirection(QGuiApplication::layoutDirection());
        page->refresh();
        QCoreApplication::processEvents();
        QAbstractButton* const row = languageRow();
        QVERIFY(row);
        const QString value = row->accessibleDescription();
        const QImage drawn = row->grab().toImage();
        const bool rightToLeft = row->layoutDirection() == Qt::RightToLeft;
        if (!one.value.isEmpty()) {
            QCoreApplication::removeTranslator(&words);
        }
        QCOMPARE(value, one.value.isEmpty()
                            ? AirStrings::text(AirStrings::Text::SettingsLanguageSystem)
                            : one.value);
        const QFontMetricsF metrics(AirStyle::instance().font(AirTokens::TextRole::Label));
        const int whole = qCeil(metrics.horizontalAdvance(value));
        const int width = endInkWidth(drawn, rightToLeft);
        QVERIFY2(width >= whole - 6, qPrintable(QStringLiteral("%1: %2 of %3 px of \"%4\"")
                                                   .arg(QLatin1String(one.code))
                                                   .arg(width)
                                                   .arg(whole)
                                                   .arg(value)));
    }
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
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
    // KHANDAQ (task 16, stage 3): and a wallpaper of every chat.
    Air::Wallpaper::Entry dots;
    dots.kind = Air::Wallpaper::Kind::Pattern;
    dots.pattern = Air::Wallpaper::Pattern::Dots;
    settings->setChatWallpaper(dots);
    QVERIFY(settings->getAppearanceDocument().contains("background"));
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
    QCOMPARE(settings->getChatWallpaper().kind, Air::Wallpaper::Kind::None);
    QVERIFY(!settings->getAppearanceDocument().contains("background"));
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

// ---- Your colours (task 16, stage 2b, part 3) ----

namespace {
using Air::Derive::Seed;

AirColourGroup* groupOf(QWidget* holder, const char* seed)
{
    return holder->findChild<AirColourGroup*>(QStringLiteral("coloursGroup_") + QLatin1String(seed));
}

QRgb seedOf(const Air::Derive::Colours& colours, Seed seed)
{
    return colours[static_cast<size_t>(seed)];
}

QAbstractButton* barButton(QWidget* holder, const char* name)
{
    return holder->findChild<QAbstractButton*>(QLatin1String(name));
}

/** The Fix or Keep of the warning shown at index, or null. */
QAbstractButton* warningButton(QWidget* holder, int index, const char* name)
{
    QWidget* const row = holder->findChild<QWidget*>(QStringLiteral("coloursWarning%1").arg(index));
    return row ? row->findChild<QAbstractButton*>(QLatin1String(name)) : nullptr;
}

bool nearColour(QRgb a, QRgb b)
{
    return std::abs(qRed(a) - qRed(b)) <= 1 && std::abs(qGreen(a) - qGreen(b)) <= 1
           && std::abs(qBlue(a) - qBlue(b)) <= 1;
}
} // namespace

AirColoursPage* TestAirSettingsPage::openColours()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    auto* const row =
        appearance ? appearance->findChild<QAbstractButton*>(QStringLiteral("settingsYourColours"))
                   : nullptr;
    if (!row) {
        return nullptr;
    }
    row->click();
    QCoreApplication::processEvents();
    settle(page->yourColours());
    return page->yourColours();
}

void TestAirSettingsPage::settle(QWidget* pane) const
{
    // The page slides in under a fade; a grab waits for it to stand.
    QElapsedTimer clock;
    clock.start();
    while (pane && pane->graphicsEffect() && clock.elapsed() < 3000) {
        QTest::qWait(20);
    }
}

/**
 * Your colours is a row of Appearance under the black switch, On while they are the theme; it opens a page in
 * place of Appearance, with Back to it, the preview, the side, the four groups, Reset colours.
 */
void TestAirSettingsPage::yourColoursIsARowUnderBlackAndAPageOfItsOwn()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    auto* const row =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsYourColours"));
    QVERIFY(row);
    QCOMPARE(row->text(), QStringLiteral("Your colours"));
    QVERIFY(row->accessibleDescription().isEmpty());
    AirSwitch* black = nullptr;
    for (AirSwitch* const toggle : appearance->findChildren<AirSwitch*>()) {
        if (toggle->accessibleName() == QStringLiteral("Black background in the dark theme")) {
            black = toggle;
        }
    }
    QVERIFY(black);
    auto* const preview = appearance->findChild<QWidget*>(QStringLiteral("settingsTextPreview"));
    QVERIFY(preview);
    const int rowAt = row->mapTo(appearance, QPoint()).y();
    QVERIFY(rowAt > black->mapTo(appearance, QPoint()).y());
    QVERIFY(rowAt < preview->mapTo(appearance, QPoint()).y());

    AirColoursPage* const colours = openColours();
    QVERIFY(colours);
    QVERIFY(colours->isVisible());
    QVERIFY(!appearance->isVisible());
    QCOMPARE(page->currentSection(), AirSettingsPage::Section::Appearance);
    QCOMPARE(colours->base(), AirTokens::Theme::Air);
    // The side in force first, whatever the computer's.
    QCOMPARE(colours->editsDark(), air.isDark());
    QStringList shown;
    for (const QLabel* const label : colours->findChildren<QLabel*>()) {
        if (label->isVisibleTo(colours)) {
            shown.append(label->text());
        }
    }
    for (const QAbstractButton* const button : colours->findChildren<QAbstractButton*>()) {
        shown.append(button->text());
    }
    for (const QString& words :
         {QStringLiteral("Back"), QStringLiteral("Your colours"), QStringLiteral("Accent"),
          QStringLiteral("Your messages"), QStringLiteral("Their messages"),
          QStringLiteral("Chat background"), QStringLiteral("Theme's"), QStringLiteral("Other colour"),
          QStringLiteral("Reset colours"), QStringLiteral("Light"), QStringLiteral("Dark")}) {
        QVERIFY2(shown.contains(words), qPrintable(words));
    }
    const std::pair<const char*, int> counts[] = {{"accent", 8},
                                                  {"bubble-own", 12},
                                                  {"bubble-other", 12},
                                                  {"ground", 12}};
    for (const auto& count : counts) {
        AirColourGroup* const group = groupOf(colours, count.first);
        QVERIFY2(group, count.first);
        QCOMPARE(group->swatchCount(), count.second);
        // Nothing chosen: Theme's has the ring, and shows the base's colour.
        QVERIFY(group->themesChip()->isMarked());
        QVERIFY(!group->otherChip()->isMarked());
    }
    QCOMPARE(groupOf(colours, "bubble-own")->themesChip()->colour(),
             air.color(AirTokens::Color::BubbleOwn).rgba());
    // The groups stand in their order, the preview over them.
    QVERIFY(groupOf(colours, "accent")->mapTo(colours, QPoint()).y()
            < groupOf(colours, "ground")->mapTo(colours, QPoint()).y());
    QVERIFY(colours->findChild<QWidget*>(QStringLiteral("coloursPreview"))->mapTo(colours, QPoint()).y()
            < groupOf(colours, "accent")->mapTo(colours, QPoint()).y());
    QVERIFY(!colours->findChild<QWidget*>(QStringLiteral("coloursBar"))->isVisible());

    barButton(colours, "coloursBack")->click();
    QVERIFY(appearance->isVisible());
    QVERIFY(!colours->isVisible());
    // Arabic.
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(row->text(), QStringLiteral("ألوانك"));
    QCOMPARE(groupOf(colours, "accent")->themesChip()->text(), QStringLiteral("من السمة"));
}

/** A swatch writes both sides, Other colour the side edited, Theme's takes the seed out of both; Apply writes. */
void TestAirSettingsPage::aSwatchWritesBothSidesAndOtherColourOne()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirColoursPage* const colours = openColours();
    QVERIFY(colours);
    QVERIFY(!colours->editsDark());
    QWidget* const bar = colours->findChild<QWidget*>(QStringLiteral("coloursBar"));
    QVERIFY(bar);
    QSignalSpy written(settings.get(), &Settings::appearancePaletteChanged);
    AirColourGroup* const own = groupOf(colours, "bubble-own");
    QVERIFY(own);
    const AirTokens::Derive::Swatch swatch = Air::Derive::swatchesOf(Seed::BubbleOwn).at(3);

    own->swatchChip(3)->click();
    QCOMPARE(seedOf(colours->chosen(false), Seed::BubbleOwn), swatch.light);
    QCOMPARE(seedOf(colours->chosen(true), Seed::BubbleOwn), swatch.dark);
    QVERIFY(own->swatchChip(3)->isMarked());
    QVERIFY(!own->themesChip()->isMarked());
    QCOMPARE(own->swatchChip(3)->accessibleName(),
             QStringLiteral("#%1").arg(swatch.light & 0xffffffu, 6, 16, QLatin1Char('0')));
    QCOMPARE(colours->previewPalette()[static_cast<size_t>(AirTokens::Color::BubbleOwn)], swatch.light);
    QVERIFY(bar->isVisible());
    QCOMPARE(written.count(), 0);
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
    // The dark side: the segment changes what is shown, not the mode.
    colours->findChild<AirSegment*>(QStringLiteral("coloursSides"))->choice(1)->click();
    QVERIFY(colours->editsDark());
    QVERIFY(!air.isDark());
    QCOMPARE(colours->previewPalette()[static_cast<size_t>(AirTokens::Color::BubbleOwn)], swatch.dark);
    QCOMPARE(own->swatchChip(3)->colour(), swatch.dark);
    QVERIFY(own->swatchChip(3)->isMarked());

    // Other colour: the side edited only, without alpha; a picker closed chooses nothing.
    QColor asked;
    colours->pickColour = [&asked](const QColor& initial, QWidget*) {
        asked = initial;
        return QColor(0x3a, 0x2f, 0x4b, 100);
    };
    own->otherChip()->click();
    QCOMPARE(asked.rgb(), swatch.dark);
    QCOMPARE(seedOf(colours->chosen(true), Seed::BubbleOwn), qRgb(0x3a, 0x2f, 0x4b));
    QCOMPARE(seedOf(colours->chosen(false), Seed::BubbleOwn), swatch.light);
    QVERIFY(own->otherChip()->isMarked());
    QCOMPARE(own->otherChip()->colour(), qRgb(0x3a, 0x2f, 0x4b));
    QVERIFY(!own->swatchChip(3)->isMarked());
    colours->pickColour = [](const QColor&, QWidget*) { return QColor(); };
    own->otherChip()->click();
    QCOMPARE(seedOf(colours->chosen(true), Seed::BubbleOwn), qRgb(0x3a, 0x2f, 0x4b));

    // Theme's: the seed out of both sides; nothing chosen is no change, and the bar goes.
    own->themesChip()->click();
    QCOMPARE(seedOf(colours->chosen(false), Seed::BubbleOwn), 0u);
    QCOMPARE(seedOf(colours->chosen(true), Seed::BubbleOwn), 0u);
    QVERIFY(!bar->isVisible());

    // Apply writes theme custom with both sides; the palette in force follows, and the row says On.
    const AirTokens::Derive::Swatch accent = Air::Derive::swatchesOf(Seed::Accent).at(5);
    groupOf(colours, "accent")->swatchChip(5)->click();
    own->swatchChip(3)->click();
    barButton(colours, "coloursApply")->click();
    QCOMPARE(written.count(), 1);
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("custom"));
    const AppearanceDocument::Colours stored = settings->getAppearanceColours();
    QCOMPARE(stored.base, QStringLiteral("air"));
    const QString accentHex =
        QStringLiteral("#%1").arg(accent.light & 0xffffffu, 6, 16, QLatin1Char('0'));
    QCOMPARE(stored.light.value(QStringLiteral("accent")), accentHex);
    QCOMPARE(stored.dark.value(QStringLiteral("accent")), accentHex);
    QCOMPARE(stored.light.value(QStringLiteral("bubble-own")),
             QStringLiteral("#%1").arg(swatch.light & 0xffffffu, 6, 16, QLatin1Char('0')));
    QCOMPARE(stored.dark.value(QStringLiteral("bubble-own")),
             QStringLiteral("#%1").arg(swatch.dark & 0xffffffu, 6, 16, QLatin1Char('0')));
    QCOMPARE(stored.light.size(), 2);
    QVERIFY(air.paletteCustom());
    // The palette in force is the colours derived on the light side: ours is the swatch, the accent
    // fitted to its rules.
    Air::Derive::Colours light = Air::Derive::Colours();
    light[static_cast<size_t>(Seed::Accent)] = accent.light;
    light[static_cast<size_t>(Seed::BubbleOwn)] = swatch.light;
    const Air::Derive::Palette inForce =
        Air::Derive::customColours(AirTokens::Theme::Air, light, AirTokens::Side::Light);
    for (int index = 0; index < AirTokens::colorCount; ++index) {
        QCOMPARE(air.color(static_cast<AirTokens::Color>(index)).rgba(),
                 inForce[static_cast<size_t>(index)]);
    }
    QCOMPARE(air.color(AirTokens::Color::BubbleOwn).rgba(), swatch.light);
    QVERIFY(!bar->isVisible());
    QVERIFY(colours->isVisible());
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    auto* const row =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsYourColours"));
    page->refresh();
    QCOMPARE(row->accessibleDescription(), QStringLiteral("On"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * The warnings of both sides under the preview, the colour first and the side when only one has it; Fix puts the
 * fix of the vectors, Keep hides it until the colour changes; Apply waits while text is unreadable, and says why.
 */
void TestAirSettingsPage::fixKeepAndApplyWaitingOnUnreadable()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirColoursPage* const colours = openColours();
    QVERIFY(colours);
    colours->editDark(false);
    QSignalSpy written(settings.get(), &Settings::appearancePaletteChanged);
    QColor next;
    colours->pickColour = [&next](const QColor&, QWidget*) { return next; };
    auto* const apply = barButton(colours, "coloursApply");
    auto* const waits = colours->findChild<QLabel*>(QStringLiteral("coloursWaits"));
    QVERIFY(apply && waits);

    // Unreadable on the light side: Fix only, and Apply waits.
    next = QColor(0x77, 0x77, 0x77);
    groupOf(colours, "bubble-own")->otherChip()->click();
    QCOMPARE(colours->warningLines(),
             QStringList{
                 QStringLiteral("Your messages, light: Text on this colour can't be read")});
    QVERIFY(colours->applyWaits());
    QVERIFY(!apply->isEnabled());
    QVERIFY(waits->isVisible());
    QCOMPARE(waits->text(), QStringLiteral("Fix the warning first"));
    QCOMPARE(apply->accessibleDescription(), QStringLiteral("Fix the warning first"));
    QVERIFY(warningButton(colours, 0, "coloursFix"));
    QVERIFY(!warningButton(colours, 0, "coloursKeep"));
    apply->click();
    colours->apply();
    QCOMPARE(written.count(), 0);
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));
    QAbstractButton* fixButton = warningButton(colours, 0, "coloursFix");
    QVERIFY(fixButton);
    fixButton->click();
    QCoreApplication::processEvents();
    QVERIFY(nearColour(seedOf(colours->chosen(false), Seed::BubbleOwn), qRgb(0xab, 0xab, 0xab)));
    QVERIFY(colours->warningLines().isEmpty());
    QVERIFY(!colours->applyWaits());
    QVERIFY(apply->isEnabled());
    QVERIFY(!waits->isVisible());

    // A warning of one side with Keep: it goes until that colour changes. Ours back to the theme's
    // first, so the accent stands alone as in the vectors.
    groupOf(colours, "bubble-own")->themesChip()->click();
    next = QColor(0x2a, 0x6f, 0xdb);
    groupOf(colours, "accent")->otherChip()->click();
    QCOMPARE(colours->warningLines(),
             QStringList{
                 QStringLiteral("Accent, light: Looks like the colour of the keyboard focus")});
    QAbstractButton* const keepButton = warningButton(colours, 0, "coloursKeep");
    QVERIFY(keepButton);
    keepButton->click();
    QCoreApplication::processEvents();
    QVERIFY(colours->warningLines().isEmpty());
    QCOMPARE(seedOf(colours->chosen(false), Seed::Accent), qRgb(0x2a, 0x6f, 0xdb));
    groupOf(colours, "accent")->otherChip()->click();
    QVERIFY(colours->warningLines().isEmpty());

    // The same warning of both sides is one line; its Fix gives each side its own fix.
    next = QColor(0xc0, 0x39, 0x2b);
    groupOf(colours, "accent")->otherChip()->click();
    colours->editDark(true);
    groupOf(colours, "accent")->otherChip()->click();
    QCOMPARE(colours->warningLines(),
             QStringList{QStringLiteral("Accent: Looks like the colour of an error")});
    fixButton = warningButton(colours, 0, "coloursFix");
    QVERIFY(fixButton);
    fixButton->click();
    QCoreApplication::processEvents();
    QVERIFY(nearColour(seedOf(colours->chosen(false), Seed::Accent), qRgb(0xbe, 0x35, 0x55)));
    QVERIFY(nearColour(seedOf(colours->chosen(true), Seed::Accent), qRgb(0xc0, 0x3b, 0x1e)));
    QVERIFY(colours->warningLines().isEmpty());

    // Russian: the side by the word of the segment, in lower case.
    barButton(colours, "coloursReset")->click();
    next = QColor(0x77, 0x77, 0x77);
    colours->editDark(false);
    groupOf(colours, "bubble-other")->otherChip()->click();
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(colours->warningLines(),
             QStringList{
                 QStringLiteral("Чужие сообщения, светлая: Текст на этом цвете не прочитать")});
    QCOMPARE(written.count(), 0);
    settings->setThemeMode(Settings::ThemeMode::System);
}

/** Cancel, Back, another section and the window hidden write nothing; the page opens on what is stored. */
void TestAirSettingsPage::cancelBackLeavingAndHidingWriteNothing()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QSignalSpy written(settings.get(), &Settings::appearancePaletteChanged);
    AirColoursPage* colours = openColours();
    QVERIFY(colours);
    const Air::Derive::Colours none = Air::Derive::Colours();
    const auto pick = [&colours] { groupOf(colours, "ground")->swatchChip(2)->click(); };

    pick();
    QVERIFY(colours->hasChanges());
    barButton(colours, "coloursCancel")->click();
    QVERIFY(!colours->hasChanges());
    QVERIFY(colours->chosen(false) == none && colours->chosen(true) == none);
    QVERIFY(colours->isVisible());

    pick();
    page->hide();
    QVERIFY(!colours->hasChanges());
    page->show();
    QVERIFY(colours->isVisible());

    pick();
    barButton(colours, "coloursBack")->click();
    QVERIFY(pane(QStringLiteral("appearance"))->isVisible());
    colours = openColours();
    QVERIFY(!colours->hasChanges());
    QVERIFY(colours->chosen(false) == none);

    pick();
    page->showSection(AirSettingsPage::Section::Notifications);
    QVERIFY(!colours->isVisible());
    page->showSection(AirSettingsPage::Section::Appearance);
    QVERIFY(pane(QStringLiteral("appearance"))->isVisible());
    colours = openColours();
    QVERIFY(!colours->hasChanges());
    QCOMPARE(written.count(), 0);
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("air"));

    // What is stored is where the page starts, when its base is the theme in force; else nothing.
    AppearanceDocument::Colours stored;
    stored.base = QStringLiteral("sand");
    stored.light.insert(QStringLiteral("ground"), QStringLiteral("#fff7f0"));
    stored.dark.insert(QStringLiteral("ground"), QStringLiteral("#1a1410"));
    settings->applyAppearanceColours(stored);
    colours = openColours();
    QCOMPARE(colours->base(), AirTokens::Theme::Sand);
    QCOMPARE(seedOf(colours->chosen(false), Seed::Ground), qRgb(0xff, 0xf7, 0xf0));
    QCOMPARE(seedOf(colours->chosen(true), Seed::Ground), qRgb(0x1a, 0x14, 0x10));
    QVERIFY(!colours->hasChanges());
    settings->setAppearanceTheme(QStringLiteral("rose"));
    colours = openColours();
    QCOMPARE(colours->base(), AirTokens::Theme::Rose);
    QVERIFY(colours->chosen(false) == none && colours->chosen(true) == none);
    settings->setAppearanceTheme(QStringLiteral("sand"));
    colours = openColours();
    QCOMPARE(seedOf(colours->chosen(false), Seed::Ground), qRgb(0xff, 0xf7, 0xf0));
}

/**
 * While the theme is "custom" no card has the ring; a card, the base's too, previews its authored
 * theme and Apply writes its id; the colours stay for Your colours.
 */
void TestAirSettingsPage::whileYourColoursAreTheThemeNoCardHasTheRing()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    AppearanceDocument::Colours stored;
    stored.base = QStringLiteral("ink");
    stored.light.insert(QStringLiteral("accent"), QStringLiteral("#9256a0"));
    stored.dark.insert(QStringLiteral("accent"), QStringLiteral("#9256a0"));
    settings->applyAppearanceColours(stored);
    QCoreApplication::processEvents();
    QVERIFY(air.paletteCustom());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Ink);
    // Nothing names the base as the theme in force: no card is ringed, nor said selected; the row says On.
    for (int index = 0; index < AirTokens::themeCount; ++index) {
        QVERIFY(!cardOf(appearance, static_cast<AirTokens::Theme>(index))->isMarked());
        QVERIFY(!cardOf(appearance, static_cast<AirTokens::Theme>(index))->isChecked());
    }
    page->refresh();
    QCOMPARE(appearance->findChild<QAbstractButton*>(QStringLiteral("settingsYourColours"))
                 ->accessibleDescription(),
             QStringLiteral("On"));
    Air::Derive::Colours chosen = Air::Derive::Colours();
    chosen[static_cast<size_t>(Seed::Accent)] = qRgb(0x92, 0x56, 0xa0);
    const AirTokens::Side side = air.isDark() ? AirTokens::Side::Dark : AirTokens::Side::Light;
    QCOMPARE(air.color(AirTokens::Color::Accent).rgba(),
             Air::Derive::customColours(AirTokens::Theme::Ink, chosen,
                                        side)[static_cast<size_t>(AirTokens::Color::Accent)]);

    cardOf(appearance, AirTokens::Theme::Ink)->click();
    QVERIFY(air.isPreviewing());
    QVERIFY(!air.paletteCustom());
    QCOMPARE(air.paletteTheme(), AirTokens::Theme::Ink);
    QCOMPARE(air.color(AirTokens::Color::Accent),
             AirStyle::paletteColor(AirTokens::Theme::Ink, air.isDark(), false,
                                    AirTokens::Color::Accent));
    QVERIFY(cardOf(appearance, AirTokens::Theme::Ink)->isMarked());
    // Cancel: the colours again, no ring.
    appearance->findChild<QAbstractButton*>(QStringLiteral("settingsThemeCancel"))->click();
    QVERIFY(air.paletteCustom());
    QVERIFY(!cardOf(appearance, AirTokens::Theme::Ink)->isMarked());
    cardOf(appearance, AirTokens::Theme::Ink)->click();
    appearance->findChild<QAbstractButton*>(QStringLiteral("settingsThemeApply"))->click();
    QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("ink"));
    QVERIFY(!air.paletteCustom());
    QVERIFY(cardOf(appearance, AirTokens::Theme::Ink)->isMarked());
    QVERIFY(settings->getAppearanceColours() == stored);
}

/**
 * Your colours drawn offscreen into the folder KHANDAQ_THEME_SHOTS names: English and Arabic, the
 * light and the dark side, with an unreadable colour (Fix only, Apply waiting) and a warning of one
 * side that may be kept; then Appearance with the row On and no card ringed.
 */
void TestAirSettingsPage::yourColoursShots()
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
    page->resize(1100, 1700);
    const QDir into(folder);
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        page->setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            settings->setAppearanceTheme(QStringLiteral("air"));
            page->showSection(AirSettingsPage::Section::Appearance);
            AirColoursPage* const colours = openColours();
            QVERIFY(colours);
            QCOMPARE(colours->editsDark(), dark);
            // A swatch for theirs, an unreadable fill of ours, an accent near the keyboard focus.
            groupOf(colours, "bubble-other")->swatchChip(7)->click();
            QColor next(0x77, 0x77, 0x77);
            colours->pickColour = [&next](const QColor&, QWidget*) { return next; };
            groupOf(colours, "bubble-own")->otherChip()->click();
            next = QColor(0x2a, 0x6f, 0xdb);
            groupOf(colours, "accent")->otherChip()->click();
            QCoreApplication::processEvents();
            const QString name =
                QStringLiteral("%1-%2").arg(QLatin1String(language),
                                            dark ? QStringLiteral("dark") : QStringLiteral("light"));
            QVERIFY(!colours->warningLines().isEmpty());
            QVERIFY(page->grab().save(into.filePath(QStringLiteral("colours-%1.png").arg(name))));
            // Fixed: Apply, then Appearance with the row On.
            for (int round = 0; round < 3 && colours->applyWaits(); ++round) {
                QAbstractButton* const fixButton = warningButton(colours, 0, "coloursFix");
                QVERIFY(fixButton);
                fixButton->click();
                QCoreApplication::processEvents();
            }
            QVERIFY(!colours->applyWaits());
            QVERIFY(page->grab().save(into.filePath(QStringLiteral("colours-fixed-%1.png").arg(name))));
            barButton(colours, "coloursApply")->click();
            QCOMPARE(settings->getAppearanceTheme(), QStringLiteral("custom"));
            barButton(colours, "coloursBack")->click();
            settle(pane(QStringLiteral("appearance")));
            QVERIFY(page->grab().save(
                into.filePath(QStringLiteral("appearance-custom-%1.png").arg(name))));
        }
    }
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
    settings->setAppearanceTheme(QStringLiteral("air"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * design/DESIGN.md, "Performance": a switch to a person's colours takes at most what a mode switch
 * does plus 10 %, on one build; the colours differ each round, so each is derived (once per choice
 * and side). Logged; the bound asserted is loose, as for a theme switch.
 */
void TestAirSettingsPage::aSwitchToYourColoursTakesWhatAModeSwitchDoes()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, page.get());
    QVERIFY(QTest::qWaitForWindowExposed(page.get()));
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setAppearanceTheme(QStringLiteral("air"));
    QCoreApplication::processEvents();
    constexpr int rounds = 10;
    const QVector<AirTokens::Derive::Swatch> swatches = Air::Derive::swatchesOf(Seed::BubbleOwn);
    QElapsedTimer clock;
    qint64 mode = 0;
    qint64 theme = 0;
    for (int round = 0; round < rounds; ++round) {
        clock.start();
        settings->setThemeMode(round % 2 ? Settings::ThemeMode::Light : Settings::ThemeMode::Dark);
        QCoreApplication::processEvents();
        mode += clock.nsecsElapsed();
        AppearanceDocument::Colours colours;
        colours.base = QStringLiteral("air");
        const AirTokens::Derive::Swatch& swatch = swatches.at(round % swatches.size());
        colours.light.insert(QStringLiteral("bubble-own"),
                             QStringLiteral("#%1").arg(swatch.light & 0xffffffu, 6, 16,
                                                       QLatin1Char('0')));
        colours.dark.insert(QStringLiteral("bubble-own"),
                            QStringLiteral("#%1").arg(swatch.dark & 0xffffffu, 6, 16, QLatin1Char('0')));
        clock.start();
        if (round % 2) {
            settings->setAppearanceTheme(QStringLiteral("air"));
        } else {
            settings->applyAppearanceColours(colours);
        }
        QCoreApplication::processEvents();
        theme += clock.nsecsElapsed();
    }
    const double modeMs = mode / 1e6 / rounds;
    const double coloursMs = theme / 1e6 / rounds;
    qInfo().noquote() << QStringLiteral("switch: mode %1 ms, your colours %2 ms (mean of %3)")
                             .arg(modeMs, 0, 'f', 2)
                             .arg(coloursMs, 0, 'f', 2)
                             .arg(rounds);
    QVERIFY2(coloursMs <= 2 * modeMs + 20, qPrintable(QString::number(coloursMs)));
    settings->setAppearanceTheme(QStringLiteral("air"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * The preview of Your colours, hidden behind Appearance, is not made again on every switch of the mode or the theme:
 * it is made when it shows, in what changed.
 */
void TestAirSettingsPage::aHiddenPreviewIsMadeAgainWhenItShows()
{
    Style style;
    AirStyle& air = AirStyle::instance();
    air.follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirColoursPage* const colours = openColours();
    QVERIFY(colours);
    auto* const preview = colours->findChild<QGraphicsView*>(QStringLiteral("coloursPreview"));
    QVERIFY(preview && preview->scene());
    barButton(colours, "coloursBack")->click();
    QVERIFY(!preview->isVisible());
    // The entries of the log, followed until they go.
    QList<QPointer<QObject>> made;
    for (QGraphicsItem* const item : preview->scene()->items()) {
        if (item->type() == ChatLineContent::ChatLineContentType) {
            made.append(static_cast<ChatLineContent*>(item));
        }
    }
    QVERIFY(!made.isEmpty());
    settings->setThemeMode(Settings::ThemeMode::Dark);
    settings->setAppearanceTheme(QStringLiteral("sand"));
    QCoreApplication::processEvents();
    for (const QPointer<QObject>& entry : made) {
        QVERIFY(entry);
    }
    // Shown, it is made again: on the dark side now, the side in force.
    openColours();
    QVERIFY(preview->isVisible());
    for (const QPointer<QObject>& entry : made) {
        QVERIFY(!entry);
    }
    QVERIFY(colours->editsDark());
    QCOMPARE(preview->backgroundBrush().color().rgba(),
             colours->previewPalette()[static_cast<size_t>(AirTokens::Color::ChatGround)]);
    settings->setAppearanceTheme(QStringLiteral("air"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

// ---- Chat wallpaper (task 16, stage 3) ----

namespace {
namespace Wallpaper = Air::Wallpaper;

QSlider* sliderOf(QWidget* holder, const char* name)
{
    return holder->findChild<QSlider*>(QLatin1String(name));
}

QString valueOf(QWidget* holder, const char* name)
{
    const QLabel* const label =
        holder->findChild<QLabel*>(QLatin1String(name) + QStringLiteral("Value"));
    return label ? label->text() : QString();
}

/** `background` of the document as stored. */
QJsonObject storedBackground(const Settings& settings)
{
    return QJsonDocument::fromJson(settings.getAppearanceDocument())
        .object()
        .value(QStringLiteral("background"))
        .toObject();
}

Wallpaper::Entry patternOf(Wallpaper::Pattern pattern, double intensity)
{
    Wallpaper::Entry entry;
    entry.kind = Wallpaper::Kind::Pattern;
    entry.pattern = pattern;
    entry.intensity = intensity;
    return entry;
}

const AirWallpaper::Look* previewedOf(QWidget* holder)
{
    const auto* const preview =
        holder->findChild<AirTextPreview*>(QStringLiteral("wallpaperPreview"));
    return preview ? preview->wallpaper() : nullptr;
}
} // namespace

AirWallpaperPage* TestAirSettingsPage::openWallpaper()
{
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    auto* const row =
        appearance
            ? appearance->findChild<QAbstractButton*>(QStringLiteral("settingsChatWallpaper"))
            : nullptr;
    if (!row) {
        return nullptr;
    }
    row->click();
    QCoreApplication::processEvents();
    settle(page->chatWallpaper());
    return page->chatWallpaper();
}

/**
 * Chat wallpaper is a row of Appearance under Your colours, its value the wallpaper of every chat; it opens a page
 * in place of Appearance: Back, the preview, the tiles in their order, None chosen, no bar.
 */
void TestAirSettingsPage::chatWallpaperIsARowUnderYourColoursAndAPageOfItsOwn()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    QWidget* const appearance = pane(QStringLiteral("appearance"));
    QVERIFY(appearance);
    auto* const row =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsChatWallpaper"));
    QVERIFY(row);
    QCOMPARE(row->text(), QStringLiteral("Chat wallpaper"));
    QCOMPARE(row->accessibleDescription(), QStringLiteral("None"));
    const auto* const colours =
        appearance->findChild<QAbstractButton*>(QStringLiteral("settingsYourColours"));
    const auto* const preview =
        appearance->findChild<QWidget*>(QStringLiteral("settingsTextPreview"));
    QVERIFY(colours && preview);
    const int rowAt = row->mapTo(appearance, QPoint()).y();
    QVERIFY(rowAt > colours->mapTo(appearance, QPoint()).y());
    QVERIFY(rowAt < preview->mapTo(appearance, QPoint()).y());

    // Its value: the wallpaper of every chat; a solid colour a newer version wrote, and a photo drawn as none.
    const std::pair<Wallpaper::Entry, QString> values[] = {
        {patternOf(Wallpaper::Pattern::Khatam, 0.5), QStringLiteral("Khatam")},
        {patternOf(Wallpaper::Pattern::Brand, 0.5), QStringLiteral("Khandaq")},
        {Wallpaper::read(QJsonDocument::fromJson(R"({"kind":"gradient"})").object()),
         QStringLiteral("Gradient")},
        {Wallpaper::read(QJsonDocument::fromJson(R"({"kind":"gradient","gradient":"radial"})").object()),
         QStringLiteral("Radial")},
        {Wallpaper::read(QJsonDocument::fromJson(R"({"kind":"solid","colour":"#2a6fdb"})").object()),
         QStringLiteral("Solid colour")},
        {Wallpaper::read(
             QJsonDocument::fromJson(R"({"kind":"photo","photo":"0123456789abcdef"})").object()),
         QStringLiteral("None")},
    };
    for (const auto& value : values) {
        settings->setChatWallpaper(value.first);
        page->refresh();
        QCOMPARE(row->accessibleDescription(), value.second);
    }
    settings->setChatWallpaper(Wallpaper::Entry());

    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    QVERIFY(wallpaper->isVisible());
    QVERIFY(!appearance->isVisible());
    QCOMPARE(page->currentSection(), AirSettingsPage::Section::Appearance);
    const QStringList ids = {QStringLiteral("none"),      QStringLiteral("gradient"),
                             QStringLiteral("radial"),    QStringLiteral("khatam"),
                             QStringLiteral("honeycomb"), QStringLiteral("zellij"),
                             QStringLiteral("dots"),      QStringLiteral("lines"),
                             QStringLiteral("arcs"),      QStringLiteral("aurora"),
                             QStringLiteral("dunes"),     QStringLiteral("brand")};
    const QStringList names = {QStringLiteral("None"),      QStringLiteral("Gradient"),
                               QStringLiteral("Radial"),    QStringLiteral("Khatam"),
                               QStringLiteral("Honeycomb"), QStringLiteral("Zellij"),
                               QStringLiteral("Dots"),      QStringLiteral("Lines"),
                               QStringLiteral("Arcs"),      QStringLiteral("Aurora"),
                               QStringLiteral("Dunes"),     QStringLiteral("Khandaq")};
    QPoint before(-1, -1);
    for (int index = 0; index < ids.size(); ++index) {
        AirWallpaperTile* const tile = wallpaper->tile(ids.at(index));
        QVERIFY2(tile, qPrintable(ids.at(index)));
        QCOMPARE(tile->text(), names.at(index));
        QCOMPARE(tile->isMarked(), index == 0);
        // In the reading order: along a row, then the next row.
        const QPoint at = tile->mapTo(wallpaper, QPoint());
        QVERIFY(at.y() > before.y() || (at.y() == before.y() && at.x() > before.x()));
        before = at;
    }
    QVERIFY(wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperPreview"))
                ->mapTo(wallpaper, QPoint())
                .y()
            < wallpaper->tile(QStringLiteral("none"))->mapTo(wallpaper, QPoint()).y());
    QVERIFY(!wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(!wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperSettings"))->isVisible());
    QVERIFY(wallpaper->noticeLines().isEmpty());

    barButton(wallpaper, "wallpaperBack")->click();
    QVERIFY(appearance->isVisible());
    QVERIFY(!wallpaper->isVisible());
    // Arabic.
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(row->text(), QStringLiteral("خلفية الدردشة"));
    QCOMPARE(wallpaper->tile(QStringLiteral("none"))->text(), QStringLiteral("بلا"));
    QCOMPARE(wallpaper->tile(QStringLiteral("khatam"))->text(), QStringLiteral("خاتم"));
    QCOMPARE(row->accessibleDescription(), QStringLiteral("بلا"));
}

/** A tile previews the wallpaper and writes nothing; Apply writes `background` with the fields of its kind only. */
void TestAirSettingsPage::aTilePreviewsAndOnlyApplyWritesIt()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    QSignalSpy written(settings.get(), &Settings::chatWallpaperChanged);
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    wallpaper->tile(QStringLiteral("khatam"))->click();
    QCOMPARE(wallpaper->shown().kind, Wallpaper::Kind::Pattern);
    QVERIFY(wallpaper->tile(QStringLiteral("khatam"))->isMarked());
    QVERIFY(!wallpaper->tile(QStringLiteral("none"))->isMarked());
    const AirWallpaper::Look* const previewed = previewedOf(wallpaper);
    QVERIFY(previewed);
    QVERIFY(previewed->entry == wallpaper->shown());
    QCOMPARE(settings->getChatWallpaper().kind, Wallpaper::Kind::None);
    QVERIFY(storedBackground(*settings).isEmpty());
    QCOMPARE(written.count(), 0);
    QVERIFY(wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    // The settings of a pattern at the defaults, as whole percents.
    QVERIFY(wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperSettings"))->isVisible());
    QCOMPARE(valueOf(wallpaper, "wallpaperIntensity"), QStringLiteral("50%"));
    QCOMPARE(valueOf(wallpaper, "wallpaperScale"), QStringLiteral("100%"));
    QCOMPARE(valueOf(wallpaper, "wallpaperBrightness"), QStringLiteral("0%"));

    barButton(wallpaper, "wallpaperApply")->click();
    QCOMPARE(written.count(), 1);
    QCOMPARE(QString::fromUtf8(QJsonDocument(storedBackground(*settings)).toJson(QJsonDocument::Compact)),
             QStringLiteral(
                 R"({"brightness":0,"intensity":0.5,"kind":"pattern","pattern":"khatam","scale":1})"));
    QVERIFY(!wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(wallpaper->isVisible());

    // Radial: the pattern's fields go.
    wallpaper->tile(QStringLiteral("radial"))->click();
    QVERIFY(wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperSettings"))->isVisible());
    QVERIFY(!sliderOf(wallpaper, "wallpaperIntensity")->isVisible());
    QVERIFY(sliderOf(wallpaper, "wallpaperBrightness")->isVisible());
    barButton(wallpaper, "wallpaperApply")->click();
    QCOMPARE(QString::fromUtf8(QJsonDocument(storedBackground(*settings)).toJson(QJsonDocument::Compact)),
             QStringLiteral(R"({"brightness":0,"gradient":"radial","kind":"gradient"})"));
    barButton(wallpaper, "wallpaperBack")->click();
    QCOMPARE(pane(QStringLiteral("appearance"))
                 ->findChild<QAbstractButton*>(QStringLiteral("settingsChatWallpaper"))
                 ->accessibleDescription(),
             QStringLiteral("Radial"));
    settings->setChatWallpaper(Wallpaper::Entry());
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * Between tiles the settings carry over: the brightness across the gradients and the patterns, the
 * intensity and the scale across the patterns; every tile shows them.
 */
void TestAirSettingsPage::theSettingsCarryAcrossTheTiles()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    wallpaper->tile(QStringLiteral("zellij"))->click();
    sliderOf(wallpaper, "wallpaperIntensity")->setValue(6);
    sliderOf(wallpaper, "wallpaperScale")->setValue(25);
    sliderOf(wallpaper, "wallpaperBrightness")->setValue(-3);
    Wallpaper::Entry set = wallpaper->shown();
    QCOMPARE(set.intensity, 0.3);
    QCOMPARE(set.scale, 1.25);
    QCOMPARE(set.brightness, -0.06);
    QCOMPARE(valueOf(wallpaper, "wallpaperIntensity"), QStringLiteral("30%"));
    QCOMPARE(valueOf(wallpaper, "wallpaperScale"), QStringLiteral("125%"));
    QCOMPARE(valueOf(wallpaper, "wallpaperBrightness"), QStringLiteral("-6%"));
    // Every tile shows them.
    QCOMPARE(wallpaper->tile(QStringLiteral("honeycomb"))->look().entry.intensity, 0.3);
    QCOMPARE(wallpaper->tile(QStringLiteral("gradient"))->look().entry.brightness, -0.06);

    wallpaper->tile(QStringLiteral("honeycomb"))->click();
    QCOMPARE(wallpaper->shown().pattern, Wallpaper::Pattern::Honeycomb);
    QCOMPARE(wallpaper->shown().intensity, 0.3);
    QCOMPARE(wallpaper->shown().scale, 1.25);
    QCOMPARE(wallpaper->shown().brightness, -0.06);
    wallpaper->tile(QStringLiteral("gradient"))->click();
    QCOMPARE(wallpaper->shown().kind, Wallpaper::Kind::Gradient);
    QCOMPARE(wallpaper->shown().brightness, -0.06);
    sliderOf(wallpaper, "wallpaperBrightness")->setValue(-5);
    wallpaper->tile(QStringLiteral("none"))->click();
    wallpaper->tile(QStringLiteral("dots"))->click();
    QCOMPARE(wallpaper->shown().intensity, 0.3);
    QCOMPARE(wallpaper->shown().scale, 1.25);
    QCOMPARE(wallpaper->shown().brightness, -0.1);
    // What the page opens with is where it starts.
    Wallpaper::Entry stored = patternOf(Wallpaper::Pattern::Arcs, 0.8);
    stored.scale = 0.75;
    settings->setChatWallpaper(stored);
    barButton(wallpaper, "wallpaperBack")->click();
    AirWallpaperPage* const again = openWallpaper();
    QVERIFY(again->shown() == stored);
    again->tile(QStringLiteral("khatam"))->click();
    QCOMPARE(again->shown().intensity, 0.8);
    QCOMPARE(again->shown().scale, 0.75);
    settings->setChatWallpaper(Wallpaper::Entry());
    settings->setThemeMode(Settings::ThemeMode::System);
}

/** Cancel, Back, another section and the window hidden write nothing; the page starts from what is stored. */
void TestAirSettingsPage::cancelBackLeavingAndHidingWriteNoWallpaper()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    QSignalSpy written(settings.get(), &Settings::chatWallpaperChanged);
    AirWallpaperPage* wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    const auto pick = [&wallpaper] { wallpaper->tile(QStringLiteral("dots"))->click(); };

    pick();
    QVERIFY(wallpaper->hasChanges());
    barButton(wallpaper, "wallpaperCancel")->click();
    QVERIFY(!wallpaper->hasChanges());
    QCOMPARE(wallpaper->shown().kind, Wallpaper::Kind::None);
    QVERIFY(wallpaper->tile(QStringLiteral("none"))->isMarked());
    QVERIFY(!wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(wallpaper->isVisible());

    pick();
    page->hide();
    QVERIFY(!wallpaper->hasChanges());
    page->show();
    QVERIFY(wallpaper->isVisible());

    pick();
    barButton(wallpaper, "wallpaperBack")->click();
    QVERIFY(pane(QStringLiteral("appearance"))->isVisible());
    wallpaper = openWallpaper();
    QVERIFY(!wallpaper->hasChanges());

    pick();
    page->showSection(AirSettingsPage::Section::Notifications);
    QVERIFY(!wallpaper->isVisible());
    page->showSection(AirSettingsPage::Section::Appearance);
    QVERIFY(pane(QStringLiteral("appearance"))->isVisible());
    wallpaper = openWallpaper();
    QVERIFY(!wallpaper->hasChanges());
    QCOMPARE(written.count(), 0);
    QVERIFY(storedBackground(*settings).isEmpty());
}

/**
 * Contrast, light: Honeycomb at intensity 1 and brightness +20% blends; the fit moves the
 * brightness to +4% on both sides at once and says so on the light side, with Set back; Set back
 * keeps the person's value with the warning, and Apply writes what is shown. Opening fits nothing.
 * Set back stands at the end of its line, Apply at the end of the bar, in either direction.
 */
void TestAirSettingsPage::theFitSaysWhatMovedAndSetBackKeepsThePersonsValue()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setAppearanceTheme(QStringLiteral("contrast"));
    AirWallpaperPage* wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    wallpaper->tile(QStringLiteral("honeycomb"))->click();
    sliderOf(wallpaper, "wallpaperIntensity")->setValue(20);
    QVERIFY(wallpaper->noticeLines().isEmpty());
    sliderOf(wallpaper, "wallpaperBrightness")->setValue(10);
    QCOMPARE(wallpaper->chosen().brightness, 0.2);
    QCOMPARE(wallpaper->shown().brightness, 0.04);
    QCOMPARE(wallpaper->shown().intensity, 1.0);
    QCOMPARE(sliderOf(wallpaper, "wallpaperBrightness")->value(), 2);
    QCOMPARE(valueOf(wallpaper, "wallpaperBrightness"), QStringLiteral("+4%"));
    QCOMPARE(wallpaper->noticeLines(),
             QStringList{QStringLiteral(
                 "Brightness moved to +4% so messages stand out in the light theme")});
    QVERIFY(previewedOf(wallpaper)->entry == wallpaper->shown());
    QWidget* const line = wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperNotice0"));
    QVERIFY(line);
    QAbstractButton* const setBack =
        line->findChild<QAbstractButton*>(QStringLiteral("wallpaperSetBack"));
    QVERIFY(setBack);
    QCOMPARE(setBack->text(), QStringLiteral("Set back"));
    // Set back at the end of its line, Cancel at the start of the bar and Apply at its end, in both directions.
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        page->setLayoutDirection(direction);
        QCoreApplication::processEvents();
        const bool rtl = direction == Qt::RightToLeft;
        const QLabel* const words = line->findChild<QLabel*>();
        QVERIFY(words);
        QCOMPARE(setBack->geometry().center().x() > words->geometry().center().x(), !rtl);
        const QWidget* const cancel = barButton(wallpaper, "wallpaperCancel");
        const QWidget* const apply = barButton(wallpaper, "wallpaperApply");
        QCOMPARE(apply->geometry().center().x() > cancel->geometry().center().x(), !rtl);
    }
    page->setLayoutDirection(Qt::LeftToRight);

    setBack->click();
    QCoreApplication::processEvents();
    QCOMPARE(wallpaper->shown().brightness, 0.2);
    QCOMPARE(valueOf(wallpaper, "wallpaperBrightness"), QStringLiteral("+20%"));
    QCOMPARE(wallpaper->noticeLines(),
             QStringList{QStringLiteral("Messages blend into the background in the light theme")});
    QVERIFY(!wallpaper->findChild<QAbstractButton*>(QStringLiteral("wallpaperSetBack")));
    // A warning, never a block.
    QVERIFY(barButton(wallpaper, "wallpaperApply")->isEnabled());
    barButton(wallpaper, "wallpaperApply")->click();
    QCOMPARE(storedBackground(*settings).value(QStringLiteral("brightness")).toDouble(), 0.2);
    QCOMPARE(storedBackground(*settings).value(QStringLiteral("intensity")).toDouble(), 1.0);

    // Opening fits nothing: the entry as written, its warning by side.
    barButton(wallpaper, "wallpaperBack")->click();
    wallpaper = openWallpaper();
    QCOMPARE(wallpaper->shown().brightness, 0.2);
    QVERIFY(!wallpaper->hasChanges());
    QCOMPARE(wallpaper->noticeLines(),
             QStringList{QStringLiteral("Messages blend into the background in the light theme")});
    // Moved, then applied: the moved value is written.
    sliderOf(wallpaper, "wallpaperBrightness")->setValue(9);
    QCOMPARE(wallpaper->shown().brightness, 0.04);
    barButton(wallpaper, "wallpaperApply")->click();
    QCOMPARE(storedBackground(*settings).value(QStringLiteral("brightness")).toDouble(), 0.04);
    QVERIFY(wallpaper->noticeLines().isEmpty());
    // Russian and Arabic say the percent their way.
    Translator::translate(QStringLiteral("ru"));
    QCOMPARE(valueOf(wallpaper, "wallpaperBrightness"),
             QStringLiteral("+4") + QChar(0x00a0) + QStringLiteral("%"));
    Translator::translate(QStringLiteral("ar"));
    QVERIFY(valueOf(wallpaper, "wallpaperIntensity").contains(QStringLiteral("١٠٠")));
    QCOMPARE(valueOf(wallpaper, "wallpaperIntensity").right(1), QString(QChar(0x066a)));
    // KHANDAQ (task 25, batch 0): the digits of the table (docs/APP-LANGUAGES.md, section 2.5), not
    // Qt's: Bengali writes 0 to 9, Persian its Extended Arabic-Indic digits.
    Translator::translate(QStringLiteral("bn"));
    QCOMPARE(valueOf(wallpaper, "wallpaperIntensity"), QStringLiteral("100%"));
    Translator::translate(QStringLiteral("fa"));
    QVERIFY2(valueOf(wallpaper, "wallpaperIntensity").contains(QStringLiteral("۱۰۰")),
             qPrintable(valueOf(wallpaper, "wallpaperIntensity")));
    Translator::translate(QStringLiteral("en"));
    settings->setChatWallpaper(Wallpaper::Entry());
    settings->setAppearanceTheme(QStringLiteral("air"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * Chat wallpaper drawn offscreen into the folder KHANDAQ_THEME_SHOTS names: English and Arabic,
 * light and dark, with the line of the fit (Contrast, Honeycomb, intensity 1, brightness +20% moved
 * to +4%) and the bar up, then after Set back; and Appearance with its new row.
 */
void TestAirSettingsPage::wallpaperShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    settings->setUseEmoticons(false);
    AirStyle::installFonts();
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    page->resize(1100, 1500);
    const QDir into(folder);
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        page->setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                : Qt::LeftToRight);
        for (const bool dark : {false, true}) {
            const QString name =
                QStringLiteral("%1-%2").arg(QLatin1String(language),
                                            dark ? QStringLiteral("dark") : QStringLiteral("light"));
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            settings->setAppearanceTheme(QStringLiteral("air"));
            page->showSection(AirSettingsPage::Section::Appearance);
            settle(pane(QStringLiteral("appearance")));
            page->refresh();
            QCoreApplication::processEvents();
            QVERIFY(page->grab().save(
                into.filePath(QStringLiteral("appearance-after-%1.png").arg(name))));
            settings->setAppearanceTheme(QStringLiteral("contrast"));
            AirWallpaperPage* const wallpaper = openWallpaper();
            QVERIFY(wallpaper);
            wallpaper->tile(QStringLiteral("honeycomb"))->click();
            sliderOf(wallpaper, "wallpaperIntensity")->setValue(20);
            sliderOf(wallpaper, "wallpaperBrightness")->setValue(10);
            QCoreApplication::processEvents();
            QCOMPARE(wallpaper->shown().brightness, 0.04);
            QVERIFY(page->grab().save(into.filePath(QStringLiteral("wallpaper-fit-%1.png").arg(name))));
            wallpaper->findChild<QAbstractButton*>(QStringLiteral("wallpaperSetBack"))->click();
            QCoreApplication::processEvents();
            QVERIFY(page->grab().save(
                into.filePath(QStringLiteral("wallpaper-setback-%1.png").arg(name))));
            // The other tiles over Air: each drawn as it will be.
            barButton(wallpaper, "wallpaperCancel")->click();
            settings->setAppearanceTheme(QStringLiteral("air"));
            wallpaper->tile(QStringLiteral("aurora"))->click();
            QCoreApplication::processEvents();
            QVERIFY(page->grab().save(
                into.filePath(QStringLiteral("wallpaper-aurora-%1.png").arg(name))));
            barButton(wallpaper, "wallpaperBack")->click();
            settle(pane(QStringLiteral("appearance")));
        }
    }
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
    settings->setAppearanceTheme(QStringLiteral("air"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

// ---- A wallpaper for one chat (task 16, stage 3, part 2) ----

namespace {
/** Amina's key, as a conversation and its dossier give it. */
const QString aminaKey = QStringLiteral("A1B2C3D4").repeated(8);

/** The entry of a chat in `chats` as stored, under the key in upper case. */
QJsonObject storedChat(const Settings& settings, const QString& key)
{
    return QJsonDocument::fromJson(settings.getAppearanceDocument())
        .object()
        .value(QStringLiteral("chats"))
        .toObject()
        .value(key.toUpper())
        .toObject();
}

/** A swatch of the ground (a chat's Solid colour), in the order of Your colours. */
QAbstractButton* groundSwatch(QWidget* holder, int index)
{
    return holder->findChild<QAbstractButton*>(QStringLiteral("coloursSwatch_ground_%1").arg(index));
}

QAbstractButton* otherColour(QWidget* holder)
{
    return holder->findChild<QAbstractButton*>(QStringLiteral("coloursOther_ground"));
}

/** The index among the ground swatches of the one at hue. */
int groundSwatchAt(int hue)
{
    const QVector<AirTokens::Derive::Swatch> swatches = Air::Derive::swatchesOf(Seed::Ground);
    for (int index = 0; index < swatches.size(); ++index) {
        if (swatches.at(index).hue == hue) {
            return index;
        }
    }
    return -1;
}

/** Amina's page of Wallpaper, as her chat form makes it, standing alone in a window. */
std::unique_ptr<AirWallpaperPage> chatPageOf(Settings& settings)
{
    std::unique_ptr<AirWallpaperPage> made(new AirWallpaperPage(settings));
    made->setMargins(QMargins(AirTokens::Space::s32, AirTokens::Space::s24, AirTokens::Space::s32,
                              AirTokens::Space::s48));
    made->setChat(aminaKey, QStringLiteral("Amina"));
    made->resize(760, 1180);
    made->show();
    QCoreApplication::processEvents();
    return made;
}
} // namespace

/**
 * KHANDAQ (follow-ups 09.12; design/DESIGN.md "Chat backgrounds"): the name of every tile, in every language offered,
 * stands whole under it in the weight of the tile chosen: two lines at most, broken between words, no word wider than
 * the tile. Somali's "Godadka shinnida" and Albanian's "Ngjyrë e njëtrajtshme" were cut at one line. A tile whose name
 * takes two lines is a line taller, and so is its row.
 */
void TestAirSettingsPage::everyNameOfATileStandsWholeInEveryLanguage()
{
    AirStyle::installFonts();
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    const QList<AirWallpaperTile*> tiles = chat->findChildren<AirWallpaperTile*>();
    QVERIFY(tiles.size() >= 14);
    QStringList cut;
    int twoLines = 0;
    for (const char* const code : AirLanguageList::OFFERED) {
        Translator::translate(QString::fromLatin1(code));
        QCoreApplication::processEvents();
        QFont font = AirStyle::instance().font(AirTokens::TextRole::Label);
        font.setWeight(QFont::DemiBold);
        for (AirWallpaperTile* const tile : tiles) {
            const AirWallpaperTile::NameLines shown =
                AirWallpaperTile::nameLines(tile->text(), font, AirTokens::Size::themeCard);
            if (!shown.whole) {
                cut << QString::fromLatin1(code) + QLatin1Char(' ') + tile->text();
            }
            if (shown.lines.size() > 1) {
                ++twoLines;
                // Its row is as tall as the tile, its name's second line inside it.
                QVERIFY2(tile->height() >= tile->sizeHint().height(), qPrintable(tile->text()));
            }
        }
    }
    Translator::translate(QStringLiteral("en"));
    QVERIFY2(cut.isEmpty(), qPrintable(cut.join(QStringLiteral(", "))));
    QVERIFY2(twoLines > 0, "no name takes two lines: the case is not measured");
    AirWallpaperTile probe(QStringLiteral("dots"));
    probe.setText(QStringLiteral("Dots"));
    const int one = probe.sizeHint().height();
    probe.setText(QStringLiteral("Godadka shinnida"));
    QCOMPARE(probe.sizeHint().height(), one + AirStyle::instance().lineHeight(AirTokens::TextRole::Label));
}

/**
 * Pictures for the eyes, only with KHANDAQ_THEME_SHOTS: the tiles of a chat's page of Wallpaper in a few languages
 * whose names are long, and in Arabic, each as tiles-<language>.png.
 */
void TestAirSettingsPage::wallpaperTileNameShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    AirStyle::installFonts();
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    for (const char* const language : {"so", "sq", "ky", "uz", "ar", "en"}) {
        Translator::translate(QLatin1String(language));
        std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
        chat->setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                : Qt::LeftToRight);
        QCoreApplication::processEvents();
        QWidget* const flow = chat->findChild<QWidget*>(QStringLiteral("wallpaperTiles"));
        QVERIFY(flow);
        const QString name = QStringLiteral("tiles-%1.png").arg(QLatin1String(language));
        QVERIFY(flow->grab().save(QDir(folder).filePath(name)));
    }
    Translator::translate(QStringLiteral("en"));
}

/**
 * A chat's page (design/DESIGN.md, "A wallpaper for one chat, in detail"): titled with the chat's
 * name, it opens on what the chat draws: the wallpaper of every chat, without Reset for this chat,
 * while it has none of its own; its own entry, with Reset, when it has. Solid colour stands after
 * the nine patterns, on a chat's page only.
 */
void TestAirSettingsPage::aChatsPageOpensOnWhatTheChatDraws()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    const Wallpaper::Entry dots = patternOf(Wallpaper::Pattern::Dots, 0.5);
    settings->setChatWallpaper(dots);
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    QCOMPARE(chat->chat(), aminaKey);
    QVERIFY(chat->shown() == dots);
    QVERIFY(chat->tile(QStringLiteral("dots"))->isMarked());
    QVERIFY(!chat->hasChanges());
    const QLabel* title = nullptr;
    for (const QLabel* const label : chat->findChildren<QLabel*>()) {
        if (label->isVisible() && label->text().contains(QStringLiteral("Amina"))) {
            title = label;
        }
    }
    QVERIFY(title);
    // The name at the start edge of the interface, whatever its script.
    QVERIFY(title->alignment() & Qt::AlignLeft);
    chat->setLayoutDirection(Qt::RightToLeft);
    QVERIFY(title->alignment() & Qt::AlignRight);
    chat->setLayoutDirection(Qt::LeftToRight);
    QVERIFY(!barButton(chat.get(), "wallpaperReset")->isVisible());
    // Solid colour after the nine patterns, a chat's own: the page of every chat has no such tile.
    AirWallpaperTile* const solid = chat->tile(QStringLiteral("solid"));
    QVERIFY(solid && solid->isVisible());
    QCOMPARE(solid->text(), QStringLiteral("Solid colour"));
    const QPoint last = chat->tile(QStringLiteral("brand"))->mapTo(chat.get(), QPoint());
    const QPoint after = solid->mapTo(chat.get(), QPoint());
    QVERIFY(after.y() > last.y() || (after.y() == last.y() && after.x() > last.x()));
    QVERIFY(page->chatWallpaper()->tile(QStringLiteral("solid"))->isHidden());
    // Its tile, with no solid colour of its own: the sand of solid-hue.
    QCOMPARE(solid->look().entry.colour.light, qRgb(0xfd, 0xf1, 0xe8));
    QCOMPARE(solid->look().ground, qRgb(0xfd, 0xf1, 0xe8));

    // Its own entry: shown as written, with Reset for this chat at the bottom.
    const Wallpaper::Entry zellij = patternOf(Wallpaper::Pattern::Zellij, 0.8);
    settings->setChatWallpaperOf(aminaKey, zellij);
    chat->open();
    QVERIFY(chat->shown() == zellij);
    QVERIFY(chat->tile(QStringLiteral("zellij"))->isMarked());
    QAbstractButton* const reset = barButton(chat.get(), "wallpaperReset");
    QVERIFY(reset->isVisible());
    QCOMPARE(reset->text(), QStringLiteral("Reset for this chat"));
    QVERIFY(reset->mapTo(chat.get(), QPoint()).y()
            > chat->findChild<QWidget*>(QStringLiteral("wallpaperSettings"))->mapTo(chat.get(), QPoint()).y());
    // A solid colour of its own: its tile shows it.
    const Wallpaper::Entry own = Wallpaper::read(QJsonDocument::fromJson(
        R"({"kind":"solid","colour":{"light":"#f4e9dc","dark":"#1e2622"}})").object());
    settings->setChatWallpaperOf(aminaKey, own);
    chat->open();
    QVERIFY(chat->tile(QStringLiteral("solid"))->isMarked());
    chat->tile(QStringLiteral("dots"))->click();
    QVERIFY(chat->tile(QStringLiteral("solid"))->look().entry.colour == own.colour);
    // Arabic: the name of the tile.
    Translator::translate(QStringLiteral("ar"));
    QCOMPARE(solid->text(), QStringLiteral("لون واحد"));
    QCOMPARE(reset->text(), QStringLiteral("إعادة تعيين لهذه الدردشة"));
    Translator::translate(QStringLiteral("en"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * Apply on a chat's page writes the chat's entry alone (derive.write_chat_background): under the key
 * in upper case, the fields of its kind, the unknown keys of the entry kept; `background` and the
 * other chats stay as they were.
 */
void TestAirSettingsPage::applyOnAChatsPageWritesOnlyItsEntry()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setChatWallpaper(patternOf(Wallpaper::Pattern::Dots, 0.5));
    const QString other = QStringLiteral("B").repeated(64);
    settings->setChatWallpaperOf(other, Wallpaper::Entry());
    const QJsonObject before = QJsonDocument::fromJson(settings->getAppearanceDocument()).object();
    QSignalSpy written(settings.get(), &Settings::chatWallpaperChanged);
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    chat->tile(QStringLiteral("khatam"))->click();
    QCOMPARE(written.count(), 0);
    QVERIFY(chat->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    barButton(chat.get(), "wallpaperApply")->click();
    QCOMPARE(written.count(), 1);
    QCOMPARE(QString::fromUtf8(QJsonDocument(storedChat(*settings, aminaKey)).toJson(QJsonDocument::Compact)),
             QStringLiteral(R"({"brightness":0,"intensity":0.5,"kind":"pattern","pattern":"khatam","scale":1})"));
    const QJsonObject after = QJsonDocument::fromJson(settings->getAppearanceDocument()).object();
    QCOMPARE(after.value(QStringLiteral("background")), before.value(QStringLiteral("background")));
    QCOMPARE(after.value(QStringLiteral("chats")).toObject().value(other),
             before.value(QStringLiteral("chats")).toObject().value(other));
    QCOMPARE(after.value(QStringLiteral("chats")).toObject().keys(), (QStringList{aminaKey, other}));
    QVERIFY(!chat->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(barButton(chat.get(), "wallpaperReset")->isVisible());
    // Applied from a key in lower case, the entry stands under the upper case one.
    chat->setChat(aminaKey.toLower(), QStringLiteral("Amina"));
    chat->tile(QStringLiteral("radial"))->click();
    barButton(chat.get(), "wallpaperApply")->click();
    QCOMPARE(QJsonDocument::fromJson(settings->getAppearanceDocument())
                 .object()
                 .value(QStringLiteral("chats"))
                 .toObject()
                 .keys(),
             (QStringList{aminaKey, other}));
    QCOMPARE(storedChat(*settings, aminaKey).value(QStringLiteral("gradient")).toString(),
             QStringLiteral("radial"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * Reset for this chat acts at once, without a question: the chat's entry goes, the page stays and
 * shows the wallpaper of every chat, the bar and Reset go; what was chosen and not applied goes too.
 */
void TestAirSettingsPage::resetForThisChatActsAtOnce()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    const Wallpaper::Entry dots = patternOf(Wallpaper::Pattern::Dots, 0.5);
    settings->setChatWallpaper(dots);
    settings->setChatWallpaperOf(aminaKey, patternOf(Wallpaper::Pattern::Zellij, 0.8));
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    chat->tile(QStringLiteral("arcs"))->click();
    QVERIFY(chat->hasChanges());
    barButton(chat.get(), "wallpaperReset")->click();
    QVERIFY(!settings->getChatWallpaperOf(aminaKey).chat);
    QVERIFY(storedChat(*settings, aminaKey).isEmpty());
    QVERIFY(chat->isVisible());
    QVERIFY(chat->shown() == dots);
    QVERIFY(chat->tile(QStringLiteral("dots"))->isMarked());
    QVERIFY(!chat->hasChanges());
    QVERIFY(!chat->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(!barButton(chat.get(), "wallpaperReset")->isVisible());
    QVERIFY(previewedOf(chat.get())->entry == dots);
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * The Solid colour of a chat: its ground swatches of Your colours and Other colour, then Brightness;
 * a swatch writes both sides, the ring only on the swatch whose two colours both are the chat's;
 * Other colour opens on the colour of the side in force and writes that side alone.
 */
void TestAirSettingsPage::aSwatchWritesBothSidesOtherColourTheSideInForce()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    QColor asked;
    QColor given;
    chat->pickColour = [&asked, &given](const QColor& initial, QWidget*) {
        asked = initial;
        return given;
    };
    chat->tile(QStringLiteral("solid"))->click();
    Wallpaper::Entry shown = chat->shown();
    QCOMPARE(shown.kind, Wallpaper::Kind::Solid);
    QCOMPARE(shown.colour.light, qRgb(0xfd, 0xf1, 0xe8));
    QCOMPARE(shown.colour.dark, qRgb(0x11, 0x09, 0x04));
    QVERIFY(chat->findChild<QWidget*>(QStringLiteral("wallpaperSolidColours"))->isVisible());
    QVERIFY(sliderOf(chat.get(), "wallpaperBrightness")->isVisible());
    QVERIFY(!sliderOf(chat.get(), "wallpaperIntensity")->isVisible());
    QVERIFY(!chat->findChild<QAbstractButton*>(QStringLiteral("coloursThemes_ground"))->isVisible());
    const int sand = groundSwatchAt(AirTokens::Backgrounds::defaultSolidHue);
    QVERIFY(sand >= 0);
    QVERIFY(qobject_cast<AirColourChip*>(groundSwatch(chat.get(), sand))->isMarked());
    QVERIFY(!qobject_cast<AirColourChip*>(otherColour(chat.get()))->isMarked());

    // A swatch: both sides.
    const int mint = groundSwatchAt(150);
    groundSwatch(chat.get(), mint)->click();
    const AirTokens::Derive::Swatch swatch = Air::Derive::swatchesOf(Seed::Ground).at(mint);
    QCOMPARE(chat->shown().colour.light, swatch.light);
    QCOMPARE(chat->shown().colour.dark, swatch.dark);
    QVERIFY(qobject_cast<AirColourChip*>(groundSwatch(chat.get(), mint))->isMarked());
    QVERIFY(chat->tile(QStringLiteral("solid"))->isMarked());
    QVERIFY(previewedOf(chat.get())->ground == (swatch.light | 0xff000000u));

    // Other colour on the dark side: it opens on the dark colour and writes it alone.
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QCoreApplication::processEvents();
    given = QColor(QStringLiteral("#102030"));
    otherColour(chat.get())->click();
    QCOMPARE(asked.rgb(), swatch.dark | 0xff000000u);
    QCOMPARE(chat->shown().colour.light, swatch.light);
    QCOMPARE(chat->shown().colour.dark, qRgb(0x10, 0x20, 0x30));
    // One side off the swatch, the light one still its: the ring is Other colour's, which shows the colour of the
    // side in force.
    QVERIFY(!qobject_cast<AirColourChip*>(groundSwatch(chat.get(), mint))->isMarked());
    QVERIFY(qobject_cast<AirColourChip*>(otherColour(chat.get()))->isMarked());
    QCOMPARE(qobject_cast<AirColourChip*>(otherColour(chat.get()))->colour(), qRgb(0x10, 0x20, 0x30));
    // On the light side it opens on the light colour and writes that one.
    settings->setThemeMode(Settings::ThemeMode::Light);
    QCoreApplication::processEvents();
    given = QColor(QStringLiteral("#2a6fdb"));
    otherColour(chat.get())->click();
    QCOMPARE(asked.rgb(), swatch.light | 0xff000000u);
    QCOMPARE(chat->shown().colour.light, qRgb(0x2a, 0x6f, 0xdb));
    QCOMPARE(chat->shown().colour.dark, qRgb(0x10, 0x20, 0x30));
    QCOMPARE(qobject_cast<AirColourChip*>(otherColour(chat.get()))->colour(), qRgb(0x2a, 0x6f, 0xdb));
    // No colour chosen: nothing changes.
    given = QColor();
    otherColour(chat.get())->click();
    QCOMPARE(chat->shown().colour.light, qRgb(0x2a, 0x6f, 0xdb));
    // The brightness carries to the solid colour and back.
    sliderOf(chat.get(), "wallpaperBrightness")->setValue(-2);
    QCOMPARE(chat->shown().brightness, -0.04);
    barButton(chat.get(), "wallpaperApply")->click();
    const QJsonObject stored = storedChat(*settings, aminaKey);
    QCOMPARE(QString::fromUtf8(QJsonDocument(stored).toJson(QJsonDocument::Compact)),
             QStringLiteral(R"({"brightness":-0.04,"colour":{"dark":"#102030","light":"#2a6fdb"},"kind":"solid"})"));
    // The other tiles show it (a tap fits it again on both sides).
    QCOMPARE(chat->tile(QStringLiteral("gradient"))->look().entry.brightness, -0.04);
    QCOMPARE(chat->tile(QStringLiteral("khatam"))->look().entry.brightness, -0.04);
    // Opened again, the tile shows the chat's own solid colour.
    chat->open();
    QCOMPARE(chat->tile(QStringLiteral("solid"))->look().entry.colour.light, qRgb(0x2a, 0x6f, 0xdb));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * A solid colour that blends with a bubble: one warning row per side it blends on, each with Fix at
 * its end, which sets that side to the fix of fit_both over the theme's seeds (Sand, the kit v2: white
 * by day to #f4f4f4, #2c392e by night to #2d3a2f); the other side stays. In either direction Fix stands
 * at the end of its row, Cancel at the start of the bar and Apply at its end.
 */
void TestAirSettingsPage::aSolidColourThatBlendsOffersFixForItsSide()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setAppearanceTheme(QStringLiteral("sand"));
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    QColor given;
    chat->pickColour = [&given](const QColor&, QWidget*) { return given; };
    chat->tile(QStringLiteral("solid"))->click();
    given = QColor(QStringLiteral("#ffffff"));
    otherColour(chat.get())->click();
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QCoreApplication::processEvents();
    given = QColor(QStringLiteral("#2c392e"));
    otherColour(chat.get())->click();
    QCOMPARE(chat->noticeLines(),
             (QStringList{QStringLiteral("Messages blend into the background in the light theme"),
                          QStringLiteral("Messages blend into the background in the dark theme")}));
    QAbstractButton* const fixLight = barButton(chat.get(), "wallpaperFixLight");
    QAbstractButton* const fixDark = barButton(chat.get(), "wallpaperFixDark");
    QVERIFY(fixLight && fixDark);
    QCOMPARE(fixLight->text(), QStringLiteral("Fix"));
    QVERIFY(fixLight->parentWidget() != fixDark->parentWidget());
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        chat->setLayoutDirection(direction);
        QCoreApplication::processEvents();
        const bool rtl = direction == Qt::RightToLeft;
        for (QAbstractButton* const fix : {fixLight, fixDark}) {
            const QLabel* const words = fix->parentWidget()->findChild<QLabel*>();
            QVERIFY(words);
            QCOMPARE(fix->geometry().center().x() > words->geometry().center().x(), !rtl);
        }
        const QWidget* const cancel = barButton(chat.get(), "wallpaperCancel");
        const QWidget* const apply = barButton(chat.get(), "wallpaperApply");
        QCOMPARE(apply->geometry().center().x() > cancel->geometry().center().x(), !rtl);
    }
    chat->setLayoutDirection(Qt::LeftToRight);
    QCoreApplication::processEvents();

    fixLight->click();
    QCoreApplication::processEvents();
    QVERIFY2(nearColour(chat->shown().colour.light, qRgb(0xf4, 0xf4, 0xf4)),
             qPrintable(QColor(chat->shown().colour.light).name()));
    QCOMPARE(chat->shown().colour.dark, qRgb(0x2c, 0x39, 0x2e));
    QCOMPARE(chat->noticeLines(),
             QStringList{QStringLiteral("Messages blend into the background in the dark theme")});
    QVERIFY(!barButton(chat.get(), "wallpaperFixLight"));
    barButton(chat.get(), "wallpaperFixDark")->click();
    QCoreApplication::processEvents();
    QVERIFY2(nearColour(chat->shown().colour.dark, qRgb(0x2d, 0x3a, 0x2f)),
             qPrintable(QColor(chat->shown().colour.dark).name()));
    QVERIFY(nearColour(chat->shown().colour.light, qRgb(0xf4, 0xf4, 0xf4)));
    QVERIFY(chat->noticeLines().isEmpty());
    settings->setAppearanceTheme(QStringLiteral("air"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * A chat's page drawn offscreen into the folder KHANDAQ_THEME_SHOTS names: English and Arabic,
 * light and dark, Solid colour chosen with its swatches, Other colour and Brightness, Reset for
 * this chat, the bar up; and a solid colour that blends on both sides with its two rows of Fix.
 */
void TestAirSettingsPage::chatWallpaperShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    settings->setUseEmoticons(false);
    AirStyle::installFonts();
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setChatWallpaper(patternOf(Wallpaper::Pattern::Dots, 0.5));
    settings->setChatWallpaperOf(aminaKey, patternOf(Wallpaper::Pattern::Zellij, 0.5));
    const QDir into(folder);
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        for (const bool dark : {false, true}) {
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
            chat->setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                    : Qt::LeftToRight);
            chat->tile(QStringLiteral("solid"))->click();
            groundSwatch(chat.get(), groundSwatchAt(180))->click();
            sliderOf(chat.get(), "wallpaperBrightness")->setValue(-2);
            QCoreApplication::processEvents();
            auto* const scroller = chat->findChild<QScrollArea*>(QStringLiteral("wallpaperScroller"));
            scroller->ensureWidgetVisible(barButton(chat.get(), "wallpaperReset"));
            QCoreApplication::processEvents();
            const QString name = QStringLiteral("chat-solid-%1-%2.png")
                                     .arg(QLatin1String(language), dark ? QStringLiteral("dark")
                                                                        : QStringLiteral("light"));
            QVERIFY(chat->grab().save(into.filePath(name)));
        }
    }
    // Two rows of Fix, English and Arabic, Sand light.
    settings->setAppearanceTheme(QStringLiteral("sand"));
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        settings->setThemeMode(Settings::ThemeMode::Light);
        std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
        chat->setLayoutDirection(QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft
                                                                                : Qt::LeftToRight);
        QColor given;
        chat->pickColour = [&given](const QColor&, QWidget*) { return given; };
        chat->tile(QStringLiteral("solid"))->click();
        given = QColor(QStringLiteral("#ffffff"));
        otherColour(chat.get())->click();
        settings->setThemeMode(Settings::ThemeMode::Dark);
        QCoreApplication::processEvents();
        given = QColor(QStringLiteral("#2c392e"));
        otherColour(chat.get())->click();
        settings->setThemeMode(Settings::ThemeMode::Light);
        QCoreApplication::processEvents();
        QVERIFY(chat->grab().save(
            into.filePath(QStringLiteral("chat-fix-%1-light.png").arg(QLatin1String(language)))));
    }
    settings->setAppearanceTheme(QStringLiteral("air"));
    Translator::translate(QStringLiteral("en"));
    settings->setThemeMode(Settings::ThemeMode::System);
}

// ---- Your photo (task 16, stage 3, part 3) ----

namespace {
namespace Photo = Air::Photo;
namespace Spec = AirTokens::Backgrounds;

/** A picture the test paints: a gradient between two colours, top left to bottom right. */
QImage gradientPicture(const QSize& size, const QColor& from, const QColor& to)
{
    QImage picture(size, QImage::Format_RGB32);
    QPainter painter(&picture);
    QLinearGradient fill(0, 0, size.width(), size.height());
    fill.setColorAt(0.0, from);
    fill.setColorAt(1.0, to);
    painter.fillRect(picture.rect(), fill);
    return picture;
}

/** A pale photo the test paints: sand over cream, the darker half near our bubble on the light side. */
QImage palePicture()
{
    QImage picture(1200, 800, QImage::Format_RGB32);
    picture.fill(QColor(0xfb, 0xf6, 0xec));
    QPainter painter(&picture);
    painter.fillRect(QRect(0, 0, 1200, 400), QColor(0xe8, 0xdc, 0xc8));
    painter.end();
    return picture;
}

/** A dusk the test paints: a sky from teal to sand, the sun low on the left, hills on the right. */
QImage duskPicture()
{
    QImage picture(1600, 1000, QImage::Format_RGB32);
    QPainter painter(&picture);
    painter.setRenderHint(QPainter::Antialiasing);
    QLinearGradient sky(0, 0, 0, 1000);
    sky.setColorAt(0.0, QColor(28, 92, 110));
    sky.setColorAt(0.6, QColor(214, 160, 110));
    sky.setColorAt(1.0, QColor(240, 214, 170));
    painter.fillRect(picture.rect(), sky);
    painter.setPen(Qt::NoPen);
    painter.setBrush(QColor(250, 226, 120));
    painter.drawEllipse(QPointF(380, 560), 130, 130);
    QPainterPath hills(QPointF(600, 1000));
    hills.cubicTo(QPointF(900, 620), QPointF(1200, 700), QPointF(1600, 560));
    hills.lineTo(1600, 1000);
    hills.closeSubpath();
    painter.setBrush(QColor(52, 70, 60));
    painter.drawPath(hills);
    painter.end();
    return picture;
}

QByteArray segmentOf(uchar marker, const QByteArray& body)
{
    QByteArray segment;
    segment.append(static_cast<char>(0xFF));
    segment.append(static_cast<char>(marker));
    segment.append(static_cast<char>(((body.size() + 2) >> 8) & 0xFF));
    segment.append(static_cast<char>((body.size() + 2) & 0xFF));
    return segment + body;
}

/** EXIF written by the test, big endian: a camera and a GPS place, 21 degrees north. */
QByteArray exifWithPlace()
{
    QByteArray tiff("MM\x00\x2a\x00\x00\x00\x08", 8);
    const auto add16 = [&tiff](quint16 value) {
        tiff.append(static_cast<char>(value >> 8));
        tiff.append(static_cast<char>(value & 0xff));
    };
    const auto add32 = [&tiff](quint32 value) {
        for (int shift = 24; shift >= 0; shift -= 8) {
            tiff.append(static_cast<char>((value >> shift) & 0xff));
        }
    };
    // IFD0 at 8: Make, then the GPS IFD.
    const quint32 make = 8 + 2 + 2 * 12 + 4;
    const quint32 gps = make + 8;
    add16(2);
    add16(0x010F); add16(2); add32(8); add32(make);
    add16(0x8825); add16(4); add32(1); add32(gps);
    add32(0);
    tiff.append(QByteArray("TestCam\0", 8));
    const quint32 latitude = gps + 2 + 2 * 12 + 4;
    add16(2);
    add16(0x0001); add16(2); add32(2); add32(0x4e000000u);
    add16(0x0002); add16(5); add32(3); add32(latitude);
    add32(0);
    for (const quint32 part : {21u, 1u, 25u, 1u, 0u, 1u}) {
        add32(part);
    }
    return segmentOf(0xE1, QByteArray("Exif\0\0", 6) + tiff);
}

/** A JPEG of picture carrying EXIF with a place, a Display P3 profile and a comment. */
QByteArray jpegWithPlace(const QImage& picture)
{
    QByteArray plain;
    QBuffer buffer(&plain);
    buffer.open(QIODevice::WriteOnly);
    QImageWriter writer(&buffer, QByteArrayLiteral("jpg"));
    writer.setQuality(92);
    writer.write(picture);
    const int app0 = 4 + ((static_cast<uchar>(plain.at(4)) << 8) | static_cast<uchar>(plain.at(5)));
    QByteArray extra = exifWithPlace();
#if QT_VERSION >= QT_VERSION_CHECK(5, 14, 0)
    const QByteArray icc = QColorSpace(QColorSpace::DisplayP3).iccProfile();
    if (!icc.isEmpty()) {
        extra += segmentOf(0xE2, QByteArray("ICC_PROFILE\0\x01\x01", 14) + icc);
    }
#endif
    extra += segmentOf(0xFE, QByteArrayLiteral("written by the camera"));
    return plain.left(app0) + extra + plain.mid(app0);
}

QString saveFile(const QDir& folder, const QString& name, const QByteArray& bytes)
{
    QFile file(folder.filePath(name));
    if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size()) {
        return QString();
    }
    return file.fileName();
}

QString savePicture(const QDir& folder, const QString& name, const QImage& picture)
{
    const QString path = folder.filePath(name);
    return picture.save(path) ? path : QString();
}

/** The names in the photos' folder. */
QStringList photoNames(const QString& folder)
{
    return QDir(folder).entryList(QDir::Files | QDir::Hidden, QDir::Name);
}

/** Waits for the photo's work of a page to end. */
bool settled(AirWallpaperPage* page)
{
    QElapsedTimer clock;
    clock.start();
    while (page->photoBusy() && clock.elapsed() < 15000) {
        QTest::qWait(20);
    }
    QCoreApplication::processEvents();
    return !page->photoBusy();
}

} // namespace

/**
 * Your photo is the last tile (after Solid colour on a chat's page): empty, sunken with the plus, until a photo; a tap
 * opens the picker, cancelling it changes nothing; a picture is decoded off the main thread with the ring on the tile,
 * then shown at blur 0 with its Dim, Blur and Choose another photo, nothing written; Cancel puts back what was.
 */
void TestAirSettingsPage::yourPhotoIsTheLastTileAndOpensThePicker()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    settings->openWallpaperPhotos(folder, QStringLiteral("test.tox"));
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    AirWallpaperTile* const photoTile = wallpaper->tile(QStringLiteral("photo"));
    QVERIFY(photoTile);
    QCOMPARE(photoTile->text(), QStringLiteral("Your photo"));
    const QPoint brand = wallpaper->tile(QStringLiteral("brand"))->mapTo(wallpaper, QPoint());
    const QPoint at = photoTile->mapTo(wallpaper, QPoint());
    QVERIFY(at.y() > brand.y() || (at.y() == brand.y() && at.x() > brand.x()));
    QCOMPARE(photoTile->look().entry.kind, Wallpaper::Kind::None);
    QVERIFY(!photoTile->isMarked());

    int asked = 0;
    QString given;
    wallpaper->pickPhoto = [&asked, &given](QWidget*) {
        ++asked;
        return given;
    };
    photoTile->click();
    QCOMPARE(asked, 1);
    QCOMPARE(wallpaper->shown().kind, Wallpaper::Kind::None);
    QVERIFY(!wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(wallpaper->noticeLines().isEmpty());

    given = savePicture(QDir(photos.path()), QStringLiteral("chosen.png"),
                        gradientPicture(QSize(1600, 1000), QColor(0xc4, 0x8a, 0x5a), QColor(0x8f, 0xb3, 0xd9)));
    QVERIFY(!given.isEmpty());
    photoTile->click();
    QVERIFY(photoTile->isBusy());
    QVERIFY(settled(wallpaper));
    QVERIFY(!photoTile->isBusy());
    const Wallpaper::Entry shown = wallpaper->shown();
    QCOMPARE(shown.kind, Wallpaper::Kind::Photo);
    QVERIFY(Photo::isId(shown.photo));
    QCOMPARE(shown.dimLight, Spec::defaultDimLight);
    QCOMPARE(shown.dimDark, Spec::defaultDimDark);
    QCOMPARE(shown.blur, 0);
    QCOMPARE(shown.samples.size(), 2);
    QVERIFY(photoTile->isMarked());
    QVERIFY(!photoTile->look().picture.isNull());
    // Decoded at the kept size: the screen the window is on, in pixels.
    QCOMPARE(previewedOf(wallpaper)->picture.size(),
             Photo::keptSize(QSize(1600, 1000), 1, wallpaper->screenLongest()));
    // At blur 0 the scaled picture is its preview: one picture held.
    QCOMPARE(wallpaper->heldPictures(), 1);
    QVERIFY(sliderOf(wallpaper, "wallpaperDim")->isVisible());
    QVERIFY(sliderOf(wallpaper, "wallpaperBlur")->isVisible());
    QCOMPARE(valueOf(wallpaper, "wallpaperDim"), QStringLiteral("0%"));
    QCOMPARE(valueOf(wallpaper, "wallpaperBlur"), QStringLiteral("0"));
    QVERIFY(!wallpaper->findChild<QLabel*>(QStringLiteral("wallpaperBlurAgain"))->isVisible());
    QVERIFY(barButton(wallpaper, "wallpaperChooseAnother")->isVisible());
    QVERIFY(wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    // Nothing is written before Apply.
    QVERIFY(storedBackground(*settings).isEmpty());
    QVERIFY(photoNames(folder).isEmpty());

    // Cancel: none again, the tile empty, the pictures gone.
    barButton(wallpaper, "wallpaperCancel")->click();
    QCOMPARE(wallpaper->shown().kind, Wallpaper::Kind::None);
    QCOMPARE(wallpaper->heldPictures(), 0);
    QCOMPARE(photoTile->look().entry.kind, Wallpaper::Kind::None);
    QVERIFY(photoNames(folder).isEmpty());
    barButton(wallpaper, "wallpaperBack")->click();

    // On a chat's page it comes after Solid colour.
    std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
    const QPoint solidAt = chat->tile(QStringLiteral("solid"))->mapTo(chat.get(), QPoint());
    const QPoint photoAt = chat->tile(QStringLiteral("photo"))->mapTo(chat.get(), QPoint());
    QVERIFY(photoAt.y() > solidAt.y() || (photoAt.y() == solidAt.y() && photoAt.x() > solidAt.x()));
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * A file that does not decode says "This picture could not be opened" in the page's line, in the app's language, and
 * the page stays as it was; nothing logged names the file.
 */
void TestAirSettingsPage::aPictureThatDoesNotOpenSaysSoAndChangesNothing()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    settings->openWallpaperPhotos(photos.filePath(QStringLiteral("wallpapers/") + aminaKey),
                                  QStringLiteral("test.tox"));
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    wallpaper->tile(QStringLiteral("dots"))->click();
    const Wallpaper::Entry before = wallpaper->shown();
    const QString broken =
        saveFile(QDir(photos.path()), QStringLiteral("holiday-in-mecca.heic"), QByteArrayLiteral("not a picture"));
    wallpaper->pickPhoto = [&broken](QWidget*) { return broken; };
    static QStringList heard;
    heard.clear();
    const QtMessageHandler previous = qInstallMessageHandler(
        [](QtMsgType, const QMessageLogContext&, const QString& message) { heard.append(message); });
    wallpaper->tile(QStringLiteral("photo"))->click();
    const bool done = settled(wallpaper);
    qInstallMessageHandler(previous);
    QVERIFY(done);
    QCOMPARE(wallpaper->noticeLines(), QStringList{QStringLiteral("This picture could not be opened")});
    QVERIFY(wallpaper->shown() == before);
    QCOMPARE(wallpaper->tile(QStringLiteral("photo"))->look().entry.kind, Wallpaper::Kind::None);
    QVERIFY(!heard.isEmpty());
    for (const QString& message : heard) {
        QVERIFY2(!message.contains(QStringLiteral("holiday")) && !message.contains(photos.path()),
                 qPrintable(message.left(30)));
    }
    const std::pair<const char*, const char*> words[] = {
        {"ru", "Не удалось открыть это изображение"},
        {"ar", "تعذّر فتح هذه الصورة"},
        {"zh_CN", "无法打开此图片"}};
    for (const auto& word : words) {
        Translator::translate(QLatin1String(word.first));
        QCOMPARE(wallpaper->noticeLines(), QStringList{QString::fromUtf8(word.second)});
    }
    Translator::translate(QStringLiteral("en"));
    // The next choice takes the line away.
    wallpaper->tile(QStringLiteral("none"))->click();
    QVERIFY(wallpaper->noticeLines().isEmpty());
}

/**
 * Apply of a photo chosen from a picture with EXIF and a place, an ICC profile and a comment, blurred: the bar stays
 * while the file is made; the file is nothing but its pixels, under 1.5 MB, at the kept size; then the document names
 * it with its samples; Blur gives way to its line, and the row says Your photo.
 */
void TestAirSettingsPage::applyWritesThePhotoCleanThenTheDocument()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    settings->openWallpaperPhotos(folder, QStringLiteral("test.tox"));
    AirWallpaperPage* wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    const QImage picture = gradientPicture(QSize(1600, 1200), QColor(0xc4, 0x8a, 0x5a), QColor(0x8f, 0xb3, 0xd9));
    const QString given = saveFile(QDir(photos.path()), QStringLiteral("camera.jpg"), jpegWithPlace(picture));
    wallpaper->pickPhoto = [&given](QWidget*) { return given; };
    wallpaper->tile(QStringLiteral("photo"))->click();
    QVERIFY(settled(wallpaper));
    const QString id = wallpaper->shown().photo;
    const QVector<QRgb> sharp = wallpaper->shown().samples;
    // Blur, let go: blurred again off the main thread, its samples taken again.
    QSlider* const blur = sliderOf(wallpaper, "wallpaperBlur");
    blur->setValue(12);
    QVERIFY(settled(wallpaper));
    QCOMPARE(wallpaper->shown().blur, 12);
    QCOMPARE(valueOf(wallpaper, "wallpaperBlur"), QStringLiteral("12"));
    QCOMPARE(wallpaper->shown().photo, id);
    QVERIFY(wallpaper->shown().samples != sharp);
    QCOMPARE(wallpaper->heldPictures(), 2);

    barButton(wallpaper, "wallpaperApply")->click();
    // The bar stays, Apply waiting, the ring on the tile, until the file is written.
    QVERIFY(wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());
    QVERIFY(!barButton(wallpaper, "wallpaperApply")->isEnabled());
    QVERIFY(wallpaper->tile(QStringLiteral("photo"))->isBusy());
    QVERIFY(settled(wallpaper));
    QTRY_VERIFY(!wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperBar"))->isVisible());

    const QJsonObject stored = storedBackground(*settings);
    QCOMPARE(stored.value(QStringLiteral("kind")).toString(), QStringLiteral("photo"));
    QCOMPARE(stored.value(QStringLiteral("photo")).toString(), id);
    QCOMPARE(stored.value(QStringLiteral("blur")).toInt(), 12);
    QCOMPARE(stored.value(QStringLiteral("samples")).toArray().size(), 2);
    QCOMPARE(Wallpaper::storedSamples(stored), wallpaper->shown().samples);
    QTRY_COMPARE(photoNames(folder), QStringList{Photo::fileName(id)});
    QFile file(QDir(folder).filePath(Photo::fileName(id)));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QByteArray bytes = file.readAll();
    QVERIFY(bytes.size() <= Spec::photoMostBytes);
    QVERIFY2(Photo::jpegIsClean(bytes), qPrintable(Photo::jpegMarkers(bytes).join(QLatin1Char(' '))));
    QVERIFY(!bytes.contains("Exif"));
    QVERIFY(!bytes.contains("TestCam"));
    QVERIFY(!bytes.contains("ICC_PROFILE"));
    QVERIFY(!bytes.contains("written by the camera"));
    QImage back;
    QVERIFY(back.loadFromData(bytes));
    QCOMPARE(back.size(), Photo::keptSize(QSize(1600, 1200), 1, wallpaper->screenLongest()));
    // Written: Blur gives way to its line; the preview stays as the stored photo's, the scaled picture goes.
    QVERIFY(!sliderOf(wallpaper, "wallpaperBlur")->isVisible());
    QLabel* const again = wallpaper->findChild<QLabel*>(QStringLiteral("wallpaperBlurAgain"));
    QVERIFY(again->isVisible());
    QCOMPARE(again->text(), QStringLiteral("To change the blur, choose the photo again"));
    QCOMPARE(wallpaper->heldPictures(), 1);
    QVERIFY(!wallpaper->hasChanges());
    // The row of Appearance says Your photo; the page opens on it, its picture read from the file.
    barButton(wallpaper, "wallpaperBack")->click();
    QCOMPARE(pane(QStringLiteral("appearance"))
                 ->findChild<QAbstractButton*>(QStringLiteral("settingsChatWallpaper"))
                 ->accessibleDescription(),
             QStringLiteral("Your photo"));
    wallpaper = openWallpaper();
    QVERIFY(settled(wallpaper));
    QCOMPARE(wallpaper->shown().photo, id);
    QVERIFY(wallpaper->tile(QStringLiteral("photo"))->isMarked());
    QVERIFY(!wallpaper->tile(QStringLiteral("photo"))->look().picture.isNull());
    QVERIFY(again->isVisible());
    QVERIFY(!sliderOf(wallpaper, "wallpaperBlur")->isVisible());
    // Leaving drops its picture, and the work that would have read it again.
    barButton(wallpaper, "wallpaperBack")->click();
    QTest::qWait(400);
    QVERIFY(!wallpaper->photoBusy());
    QCOMPARE(wallpaper->heldPictures(), 0);
    settings->setChatWallpaper(Wallpaper::Entry());
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * Dim is one slider for the side in force: by day it moves the light side, by night the dark one, and Apply writes
 * both, the file and its id kept. Choose another photo starts the new one at the dim of the one it replaces, blur 0,
 * with a new id; once it is applied the file it replaced goes.
 */
void TestAirSettingsPage::dimMovesOneSideAndAnotherPhotoKeepsIt()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Light);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    const QString folder = photos.filePath(QStringLiteral("wallpapers/") + aminaKey);
    settings->openWallpaperPhotos(folder, QStringLiteral("test.tox"));
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    QString given = savePicture(QDir(photos.path()), QStringLiteral("first.png"),
                                gradientPicture(QSize(1200, 900), QColor(0xc4, 0x8a, 0x5a),
                                                QColor(0x8f, 0xb3, 0xd9)));
    wallpaper->pickPhoto = [&given](QWidget*) { return given; };
    wallpaper->tile(QStringLiteral("photo"))->click();
    QVERIFY(settled(wallpaper));
    barButton(wallpaper, "wallpaperApply")->click();
    QVERIFY(settled(wallpaper));
    const QString first = wallpaper->shown().photo;
    QTRY_COMPARE(photoNames(folder), QStringList{Photo::fileName(first)});

    sliderOf(wallpaper, "wallpaperDim")->setValue(4);
    QCOMPARE(wallpaper->shown().dimLight, 0.2);
    QCOMPARE(wallpaper->shown().dimDark, Spec::defaultDimDark);
    QCOMPARE(valueOf(wallpaper, "wallpaperDim"), QStringLiteral("20%"));
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QCoreApplication::processEvents();
    QCOMPARE(valueOf(wallpaper, "wallpaperDim"), QStringLiteral("35%"));
    sliderOf(wallpaper, "wallpaperDim")->setValue(10);
    QCOMPARE(wallpaper->shown().dimDark, 0.5);
    QCOMPARE(wallpaper->shown().dimLight, 0.2);
    barButton(wallpaper, "wallpaperApply")->click();
    QTRY_VERIFY(!wallpaper->hasChanges());
    const QJsonObject dim = storedBackground(*settings).value(QStringLiteral("dim")).toObject();
    QCOMPARE(dim.value(QStringLiteral("light")).toDouble(), 0.2);
    QCOMPARE(dim.value(QStringLiteral("dark")).toDouble(), 0.5);
    QCOMPARE(storedBackground(*settings).value(QStringLiteral("photo")).toString(), first);
    QTRY_COMPARE(photoNames(folder), QStringList{Photo::fileName(first)});

    // Choose another photo: a new id, the dim of the one it replaces, blur 0.
    given = savePicture(QDir(photos.path()), QStringLiteral("second.png"),
                        gradientPicture(QSize(900, 1200), QColor(0x8f, 0xb3, 0xd9), QColor(0xc4, 0x8a, 0x5a)));
    barButton(wallpaper, "wallpaperChooseAnother")->click();
    QVERIFY(settled(wallpaper));
    const QString second = wallpaper->shown().photo;
    QVERIFY(second != first);
    QCOMPARE(wallpaper->shown().dimLight, 0.2);
    QCOMPARE(wallpaper->shown().dimDark, 0.5);
    QCOMPARE(wallpaper->shown().blur, 0);
    QCOMPARE(photoNames(folder), QStringList{Photo::fileName(first)});
    barButton(wallpaper, "wallpaperApply")->click();
    QVERIFY(settled(wallpaper));
    QTRY_COMPARE(photoNames(folder), QStringList{Photo::fileName(second)});
    // Another kind applied over it: its file goes too.
    wallpaper->tile(QStringLiteral("dots"))->click();
    barButton(wallpaper, "wallpaperApply")->click();
    QTRY_VERIFY(photoNames(folder).isEmpty());
    QCOMPARE(wallpaper->tile(QStringLiteral("photo"))->look().entry.kind, Wallpaper::Kind::None);
    settings->setChatWallpaper(Wallpaper::Entry());
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * The fit moves a photo's dim on each side by itself, with its samples: a light photo seen in the dark theme moves the
 * light side's, and the line names that side; Set back keeps the person's value and its warning.
 */
void TestAirSettingsPage::theFitMovesTheDimOfTheSideThatBlends()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    settings->setThemeMode(Settings::ThemeMode::Dark);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    settings->openWallpaperPhotos(photos.filePath(QStringLiteral("wallpapers/") + aminaKey),
                                  QStringLiteral("test.tox"));
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    const QString given = savePicture(QDir(photos.path()), QStringLiteral("pale.png"), palePicture());
    wallpaper->pickPhoto = [&given](QWidget*) { return given; };
    wallpaper->tile(QStringLiteral("photo"))->click();
    QVERIFY(settled(wallpaper));
    QCOMPARE(wallpaper->chosen().dimLight, 0.0);
    QVERIFY(wallpaper->shown().dimLight > 0.0);
    QCOMPARE(wallpaper->shown().dimDark, Spec::defaultDimDark);
    const QStringList lines = wallpaper->noticeLines();
    QVERIFY(!lines.isEmpty());
    QCOMPARE(lines.first(), QStringLiteral("Dim moved to %1% so messages stand out in the light theme")
                                .arg(qRound(wallpaper->shown().dimLight * 100)));
    // Dim shows the side in force, the dark one, untouched.
    QCOMPARE(valueOf(wallpaper, "wallpaperDim"), QStringLiteral("35%"));
    QAbstractButton* const setBack = wallpaper->findChild<QAbstractButton*>(QStringLiteral("wallpaperSetBack"));
    QVERIFY(setBack);
    setBack->click();
    QCoreApplication::processEvents();
    QCOMPARE(wallpaper->shown().dimLight, 0.0);
    QCOMPARE(wallpaper->noticeLines(),
             QStringList{QStringLiteral("Messages blend into the background in the light theme")});
    // Set back at the end of its line, Cancel at the start of the bar and Apply at its end, in both directions.
    wallpaper->tile(QStringLiteral("photo"))->click();
    QWidget* const line = wallpaper->findChild<QWidget*>(QStringLiteral("wallpaperNotice0"));
    QVERIFY(line);
    QAbstractButton* const again = line->findChild<QAbstractButton*>(QStringLiteral("wallpaperSetBack"));
    QVERIFY(again);
    for (const Qt::LayoutDirection direction : {Qt::LeftToRight, Qt::RightToLeft}) {
        page->setLayoutDirection(direction);
        QCoreApplication::processEvents();
        const bool rtl = direction == Qt::RightToLeft;
        const QLabel* const words = line->findChild<QLabel*>();
        QVERIFY(words);
        QCOMPARE(again->geometry().center().x() > words->geometry().center().x(), !rtl);
        QCOMPARE(barButton(wallpaper, "wallpaperApply")->geometry().center().x()
                     > barButton(wallpaper, "wallpaperCancel")->geometry().center().x(),
                 !rtl);
    }
    page->setLayoutDirection(Qt::LeftToRight);
    barButton(wallpaper, "wallpaperCancel")->click();
    settings->setThemeMode(Settings::ThemeMode::System);
}

/**
 * A photo entry whose file is not on this device: the row says None, the page opens with None marked and the tile
 * empty, and the entry stays as written until another is applied.
 */
void TestAirSettingsPage::aPhotoWhoseFileIsGoneOpensOnNone()
{
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    settings->openWallpaperPhotos(photos.filePath(QStringLiteral("wallpapers/") + aminaKey),
                                  QStringLiteral("test.tox"));
    settings->setChatWallpaper(Wallpaper::read(QJsonDocument::fromJson(
        R"({"kind":"photo","photo":"00000000000000aa","dim":{"light":0.1,"dark":0.4},"blur":3})").object()));
    page->refresh();
    QCOMPARE(pane(QStringLiteral("appearance"))
                 ->findChild<QAbstractButton*>(QStringLiteral("settingsChatWallpaper"))
                 ->accessibleDescription(),
             QStringLiteral("None"));
    AirWallpaperPage* const wallpaper = openWallpaper();
    QVERIFY(wallpaper);
    QVERIFY(wallpaper->tile(QStringLiteral("none"))->isMarked());
    QCOMPARE(wallpaper->tile(QStringLiteral("photo"))->look().entry.kind, Wallpaper::Kind::None);
    QVERIFY(!wallpaper->hasChanges());
    QCOMPARE(storedBackground(*settings).value(QStringLiteral("photo")).toString(),
             QStringLiteral("00000000000000aa"));
    // The chat's dossier says it the same way.
    settings->setChatWallpaperOf(aminaKey, settings->getChatWallpaper());
    QCOMPARE(AirWallpaperPage::chatValueOf(settings->getDrawnChatWallpaperOf(aminaKey)), QStringLiteral("None"));
    settings->resetChatWallpaperOf(aminaKey);
    settings->setChatWallpaper(Wallpaper::Entry());
}

/**
 * Your photo drawn offscreen into the folder KHANDAQ_THEME_SHOTS names, English and Arabic, light and dark: the page
 * of every chat and a chat's page with the empty tile, then with a photo chosen at blur 0 and at blur 12 with the bar,
 * Dim, Choose another photo; the fit's line on a light photo in the dark theme with Set back; the page once Apply
 * wrote it; "This picture could not be opened"; and Appearance whose photo's file is gone, its row None.
 */
void TestAirSettingsPage::photoShots()
{
    const QString folder = qEnvironmentVariable("KHANDAQ_THEME_SHOTS");
    if (folder.isEmpty()) {
        QSKIP("KHANDAQ_THEME_SHOTS names no folder for the pictures");
    }
    QVERIFY(QDir().mkpath(folder));
    settings->setUseEmoticons(false);
    AirStyle::installFonts();
    Style style;
    AirStyle::instance().follow(*settings, style, nullptr);
    QTemporaryDir photos;
    QVERIFY(photos.isValid());
    settings->openWallpaperPhotos(photos.filePath(QStringLiteral("wallpapers/") + aminaKey),
                                  QStringLiteral("test.tox"));
    const QString dusk = savePicture(QDir(photos.path()), QStringLiteral("dusk.png"), duskPicture());
    const QString pale = savePicture(QDir(photos.path()), QStringLiteral("pale.png"), palePicture());
    const QString broken = saveFile(QDir(photos.path()), QStringLiteral("broken.jpg"), QByteArrayLiteral("no"));
    page->resize(1100, 1500);
    const QDir into(folder);
    const auto save = [&into](QWidget* widget, const QString& name) {
        QCoreApplication::processEvents();
        return widget->grab().save(into.filePath(name));
    };
    for (const char* const language : {"en", "ar"}) {
        Translator::translate(QLatin1String(language));
        const Qt::LayoutDirection direction =
            QLatin1String(language) == QLatin1String("ar") ? Qt::RightToLeft : Qt::LeftToRight;
        page->setLayoutDirection(direction);
        for (const bool dark : {false, true}) {
            const QString name = QStringLiteral("%1-%2").arg(QLatin1String(language),
                                                             dark ? QStringLiteral("dark") : QStringLiteral("light"));
            settings->setThemeMode(dark ? Settings::ThemeMode::Dark : Settings::ThemeMode::Light);
            page->showSection(AirSettingsPage::Section::Appearance);
            settle(pane(QStringLiteral("appearance")));
            AirWallpaperPage* const wallpaper = openWallpaper();
            QVERIFY(wallpaper);
            QString given = dusk;
            wallpaper->pickPhoto = [&given](QWidget*) { return given; };
            QVERIFY(save(page.get(), QStringLiteral("photo-empty-%1.png").arg(name)));
            wallpaper->tile(QStringLiteral("photo"))->click();
            QVERIFY(settled(wallpaper));
            QVERIFY(save(page.get(), QStringLiteral("photo-blur0-%1.png").arg(name)));
            sliderOf(wallpaper, "wallpaperBlur")->setValue(12);
            QVERIFY(settled(wallpaper));
            sliderOf(wallpaper, "wallpaperDim")->setValue(dark ? 9 : 2);
            QVERIFY(save(page.get(), QStringLiteral("photo-blur12-%1.png").arg(name)));
            barButton(wallpaper, "wallpaperApply")->click();
            QVERIFY(settled(wallpaper));
            QTRY_VERIFY(!wallpaper->hasChanges());
            QVERIFY(save(page.get(), QStringLiteral("photo-applied-%1.png").arg(name)));
            if (dark) {
                // A light photo seen in the dark theme: the light side's dim moved, the line says so, Set back.
                given = pale;
                barButton(wallpaper, "wallpaperChooseAnother")->click();
                QVERIFY(settled(wallpaper));
                QVERIFY(save(page.get(), QStringLiteral("photo-fit-%1.png").arg(name)));
                barButton(wallpaper, "wallpaperCancel")->click();
            } else {
                given = broken;
                barButton(wallpaper, "wallpaperChooseAnother")->click();
                QVERIFY(settled(wallpaper));
                QVERIFY(save(page.get(), QStringLiteral("photo-unreadable-%1.png").arg(name)));
            }
            barButton(wallpaper, "wallpaperBack")->click();
            settle(pane(QStringLiteral("appearance")));
            // A chat's page: the empty tile after Solid colour, then a photo of its own.
            settings->setChatWallpaper(Wallpaper::Entry());
            std::unique_ptr<AirWallpaperPage> chat = chatPageOf(*settings);
            chat->setLayoutDirection(direction);
            given = dusk;
            chat->pickPhoto = [&given](QWidget*) { return given; };
            QVERIFY(save(chat.get(), QStringLiteral("chat-photo-empty-%1.png").arg(name)));
            chat->tile(QStringLiteral("photo"))->click();
            QVERIFY(settled(chat.get()));
            auto* const scroller = chat->findChild<QScrollArea*>(QStringLiteral("wallpaperScroller"));
            scroller->ensureWidgetVisible(barButton(chat.get(), "wallpaperChooseAnother"));
            QVERIFY(save(chat.get(), QStringLiteral("chat-photo-%1.png").arg(name)));
        }
    }
    // Appearance with a photo whose file is gone: the row says None.
    Translator::translate(QStringLiteral("en"));
    page->setLayoutDirection(Qt::LeftToRight);
    settings->setThemeMode(Settings::ThemeMode::Light);
    settings->setChatWallpaper(Wallpaper::read(QJsonDocument::fromJson(
        R"({"kind":"photo","photo":"00000000000000aa","dim":0.2})").object()));
    page->showSection(AirSettingsPage::Section::Appearance);
    settle(pane(QStringLiteral("appearance")));
    page->refresh();
    QVERIFY(save(page.get(), QStringLiteral("photo-gone-appearance-en-light.png")));
    settings->setChatWallpaper(Wallpaper::Entry());
    settings->setThemeMode(Settings::ThemeMode::System);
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
    TestAirSettingsPage test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "airsettingspage_test.moc"
