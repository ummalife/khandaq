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

#include "src/model/air/airlanguagelist.h"
#include "src/model/air/airpreferences.h"
#include "src/persistence/inotificationsettings.h"
#include "src/platform/traynotify.h"

#include <QDir>
#include <QFile>
#include <QSet>
#include <QtTest/QtTest>

#include <initializer_list>

namespace {
const QString contactFolder = QStringLiteral("/files/from-maryam");
const QString globalFolder = QStringLiteral("/files/chosen");
const QString home = QStringLiteral("/home/amina");
const QString downloads = QStringLiteral("/home/amina/Downloads");
const QString downloadsName = QStringLiteral("Downloads");
constexpr qint64 megabyte = Air::bytesPerMegabyte;

/** Notifications on or off, as the switches of Settings > Notifications leave them. */
class NotificationSwitches : public INotificationSettings
{
public:
    bool notify = true;
    bool desktopNotify = true;

    bool getNotify() const override
    {
        return notify;
    }
    void setNotify(bool newValue) override
    {
        notify = newValue;
    }
    bool getShowWindow() const override
    {
        return false;
    }
    void setShowWindow(bool) override {}
    bool getDesktopNotify() const override
    {
        return desktopNotify;
    }
    void setDesktopNotify(bool enabled) override
    {
        desktopNotify = enabled;
    }
    bool getNotifySound() const override
    {
        return false;
    }
    void setNotifySound(bool) override {}
    Air::Notify::Level getNotifyLevel() const override
    {
        return Air::Notify::Level::Normal;
    }
    void setNotifyLevel(Air::Notify::Level) override {}
    bool getNotifyNameless() const override
    {
        return false;
    }
    bool getBusySound() const override
    {
        return false;
    }
    void setBusySound(bool) override {}
    bool getGroupAlwaysNotify() const override
    {
        return false;
    }
    void setGroupAlwaysNotify(bool) override {}
};
} // namespace

/**
 * The rules behind Settings (E18): the three choices of Download attachments and the folder a
 * file from a contact goes to, the list of members hidden in groups, the languages offered, and
 * when the tray icon shows a system notification (E22).
 */
class TestAirPreferences : public QObject
{
    Q_OBJECT
private slots:
    void storedSettingsMakeTheirChoice();
    void everyChoiceReadsBackAsItself();
    void smallFilesKeepsAnEarlierLimit();
    void neverKeepsTheLimitForLater();
    void filesFromAContactGoToTheirFolder();
    void filesGoToTheChosenFolderElseDownloads();
    void theSaveQuestionOpensInAFolderThatIsThere();
    void neverLeavesFilesWaiting();
    void aNewInstallationDownloadsFilesUpTo200Megabytes();
    void theUpdateTurnsDownloadsOnOnce();
    void theLimitCountsTheFileItself();
    void theDownloadsFolderGoesByItsName();
    void anotherFolderShowsItsPath();
    void hiddenKeysAreListedOnceInOrder();
    void showingAgainRemovesEveryEntryOfTheKey();
    void everyOfferedLanguageHasItsTranslation();
    void theAppCarriesOnlyTheTranslationsItOffers();
    void offersTheLanguagesOfEveryClient();
    void theLanguageInEffectFollowsTheSystemUntilOneIsChosen();
    void languagesAreNamedInThemselves();
    void noTwoLanguagesReadTheSame();
    void aNotificationNeedsBothSwitchesAndAnIcon();
    void withoutAnIconNothingIsShown();
};

void TestAirPreferences::storedSettingsMakeTheirChoice()
{
    QCOMPARE(Air::attachmentMode(true, 0), Air::AttachmentMode::Always);
    QCOMPARE(Air::attachmentMode(true, 10 * megabyte), Air::AttachmentMode::Small);
    QCOMPARE(Air::attachmentMode(false, 0), Air::AttachmentMode::Never);
    QCOMPARE(Air::attachmentMode(false, 10 * megabyte), Air::AttachmentMode::Never);
}

void TestAirPreferences::everyChoiceReadsBackAsItself()
{
    for (const Air::AttachmentMode mode :
         {Air::AttachmentMode::Always, Air::AttachmentMode::Small, Air::AttachmentMode::Never}) {
        for (const qint64 previous : {qint64{0}, 3 * megabyte}) {
            const Air::AttachmentRule rule = Air::attachmentRule(mode, previous);
            QCOMPARE(Air::attachmentMode(rule.autoSave, rule.maxSize), mode);
        }
    }
    const Air::AttachmentRule always = Air::attachmentRule(Air::AttachmentMode::Always, 3 * megabyte);
    QVERIFY(always.autoSave);
    QCOMPARE(always.maxSize, qint64{0});
}

void TestAirPreferences::smallFilesKeepsAnEarlierLimit()
{
    QCOMPARE(Air::attachmentRule(Air::AttachmentMode::Small, 3 * megabyte).maxSize, 3 * megabyte);
    QCOMPARE(Air::attachmentRule(Air::AttachmentMode::Small, 0).maxSize, Air::smallAttachmentDefault);
    QVERIFY(Air::attachmentRule(Air::AttachmentMode::Small, 0).autoSave);
}

void TestAirPreferences::neverKeepsTheLimitForLater()
{
    const Air::AttachmentRule never = Air::attachmentRule(Air::AttachmentMode::Never, 3 * megabyte);
    QVERIFY(!never.autoSave);
    QCOMPARE(never.maxSize, 3 * megabyte);
    // Small chosen again starts from that limit.
    QCOMPARE(Air::attachmentRule(Air::AttachmentMode::Small, never.maxSize).maxSize, 3 * megabyte);
}

void TestAirPreferences::filesFromAContactGoToTheirFolder()
{
    QCOMPARE(Air::autoAcceptFolder(contactFolder, true, globalFolder, downloads, 0, 50 * megabyte),
             contactFolder);
    // A folder chosen for the contact takes their files even when the rest wait for Accept.
    QCOMPARE(Air::autoAcceptFolder(contactFolder, false, globalFolder, downloads, 0, megabyte),
             contactFolder);
    QCOMPARE(Air::autoAcceptFolder(contactFolder, false, globalFolder, downloads, megabyte, 2 * megabyte),
             QString());
}

void TestAirPreferences::filesGoToTheChosenFolderElseDownloads()
{
    QCOMPARE(Air::autoAcceptFolder(QString(), true, globalFolder, downloads, 0, megabyte),
             globalFolder);
    QCOMPARE(Air::autoAcceptFolder(QString(), true, QString(), downloads, 0, megabyte), downloads);
}

void TestAirPreferences::theSaveQuestionOpensInAFolderThatIsThere()
{
    QSet<QString> folders{globalFolder, downloads, home};
    const auto isFolder = [&folders](const QString& candidate) {
        return folders.contains(candidate);
    };
    QCOMPARE(Air::saveQuestionFolder(globalFolder, downloads, home, isFolder), globalFolder);
    // Nothing chosen in the settings: downloads.
    QCOMPARE(Air::saveQuestionFolder(QString(), downloads, home, isFolder), downloads);
    // The chosen folder is gone (or came from another computer): downloads, not the folder the app
    // runs in.
    folders.remove(globalFolder);
    QCOMPARE(Air::saveQuestionFolder(globalFolder, downloads, home, isFolder), downloads);
    // No downloads folder either: home.
    folders.remove(downloads);
    QCOMPARE(Air::saveQuestionFolder(globalFolder, downloads, home, isFolder), home);
    QCOMPARE(Air::saveQuestionFolder(QString(), QString(), home, isFolder), home);
}

void TestAirPreferences::neverLeavesFilesWaiting()
{
    // The old General tab had this switch, and nothing read it: every file was saved anyway.
    QCOMPARE(Air::autoAcceptFolder(QString(), false, globalFolder, downloads, 0, 1), QString());
    QCOMPARE(Air::autoAcceptFolder(QString(), false, QString(), downloads, 0, 1), QString());
}

void TestAirPreferences::aNewInstallationDownloadsFilesUpTo200Megabytes()
{
    // Settings::loadGlobal falls back to these when nothing is stored yet (0.2.57, the owner's
    // decision of 2026-11-16): a new installation saves what a contact sends by itself up to
    // 200 MB, and its settings page shows Small files.
    QVERIFY(Air::autoSaveDefault);
    QCOMPARE(Air::smallAttachmentDefault, 200 * megabyte);
    QCOMPARE(Air::attachmentMode(Air::autoSaveDefault, Air::smallAttachmentDefault),
             Air::AttachmentMode::Small);
    QCOMPARE(Air::autoAcceptFolder(QString(), Air::autoSaveDefault, globalFolder, downloads,
                                   Air::smallAttachmentDefault, 200 * megabyte),
             globalFolder);
    // A bigger file waits for Accept.
    QCOMPARE(Air::autoAcceptFolder(QString(), Air::autoSaveDefault, globalFolder, downloads,
                                   Air::smallAttachmentDefault, 200 * megabyte + 1),
             QString());
    // The first start applies the rule of the update to the defaults too, and it changes nothing.
    const Air::AttachmentRule first =
        Air::attachmentRuleAtUpdate(Air::autoSaveDefault, Air::smallAttachmentDefault);
    QVERIFY(first.autoSave);
    QCOMPARE(first.maxSize, Air::smallAttachmentDefault);
}

void TestAirPreferences::theUpdateTurnsDownloadsOnOnce()
{
    // Everything off before 0.2.57 (Never, as a new installation of 2026-11-13 had it): on, up to
    // 200 MB.
    Air::AttachmentRule rule = Air::attachmentRuleAtUpdate(false, 0);
    QVERIFY(rule.autoSave);
    QCOMPARE(rule.maxSize, 200 * megabyte);
    QCOMPARE(Air::attachmentMode(rule.autoSave, rule.maxSize), Air::AttachmentMode::Small);
    // Never with a limit kept for later, and Small with a smaller limit: up to 200 MB at least.
    rule = Air::attachmentRuleAtUpdate(false, 3 * megabyte);
    QVERIFY(rule.autoSave);
    QCOMPARE(rule.maxSize, 200 * megabyte);
    rule = Air::attachmentRuleAtUpdate(true, 10 * megabyte);
    QCOMPARE(rule.maxSize, 200 * megabyte);
    // More than the rule stays as it was: Always, and a larger limit.
    rule = Air::attachmentRuleAtUpdate(true, 0);
    QCOMPARE(Air::attachmentMode(rule.autoSave, rule.maxSize), Air::AttachmentMode::Always);
    rule = Air::attachmentRuleAtUpdate(true, 1000 * megabyte);
    QCOMPARE(rule.maxSize, 1000 * megabyte);
    // Settings applies it only while its mark is missing: Never chosen after the update reads back
    // as Never, so it stays off after a restart.
    const Air::AttachmentRule chosen =
        Air::attachmentRule(Air::AttachmentMode::Never, rule.maxSize);
    QCOMPARE(Air::attachmentMode(chosen.autoSave, chosen.maxSize), Air::AttachmentMode::Never);
}

void TestAirPreferences::theLimitCountsTheFileItself()
{
    const qint64 limit = 10 * megabyte;
    QCOMPARE(Air::autoAcceptFolder(QString(), true, QString(), downloads, limit, limit), downloads);
    QCOMPARE(Air::autoAcceptFolder(QString(), true, QString(), downloads, limit, limit + 1), QString());
    // No limit at all takes any size.
    QCOMPARE(Air::autoAcceptFolder(QString(), true, QString(), downloads, 0, 4000 * megabyte),
             downloads);
}

void TestAirPreferences::theDownloadsFolderGoesByItsName()
{
    QCOMPARE(Air::folderLabel(downloads, downloads, downloadsName, home, true), downloadsName);
    QCOMPARE(Air::folderLabel(downloads + QStringLiteral("/"), downloads, downloadsName, home, true),
             downloadsName);
    // No folder chosen: files go to the downloads folder.
    QCOMPARE(Air::folderLabel(QString(), downloads, downloadsName, home, true), downloadsName);
}

void TestAirPreferences::anotherFolderShowsItsPath()
{
    const QString documents = QStringLiteral("/home/amina/Documents/Khandaq");
    QCOMPARE(Air::folderLabel(documents, downloads, downloadsName, home, true),
             QDir::toNativeSeparators(QStringLiteral("~/Documents/Khandaq")));
    QCOMPARE(Air::folderLabel(documents, downloads, downloadsName, home, false),
             QDir::toNativeSeparators(documents));
    QCOMPARE(Air::folderLabel(home, downloads, downloadsName, home, true), QStringLiteral("~"));
    // A folder whose name only starts like the home folder is not in it.
    QCOMPARE(Air::folderLabel(QStringLiteral("/home/aminat/files"), downloads, downloadsName, home, true),
             QDir::toNativeSeparators(QStringLiteral("/home/aminat/files")));
    QCOMPARE(Air::folderLabel(QStringLiteral("/media/usb/inbox"), downloads, downloadsName, home, true),
             QDir::toNativeSeparators(QStringLiteral("/media/usb/inbox")));
}

void TestAirPreferences::hiddenKeysAreListedOnceInOrder()
{
    const QString first = QString(64, QLatin1Char('A'));
    const QString second = QString(64, QLatin1Char('B'));
    // The old free-text field left blank lines and spaces; an empty list read back as one blank.
    QCOMPARE(Air::hiddenKeys({QString()}), QStringList());
    QCOMPARE(Air::hiddenKeys({second, QStringLiteral("  ") + first, QString(), second,
                              first + QStringLiteral("\t")}),
             (QStringList{second, first}));
}

void TestAirPreferences::showingAgainRemovesEveryEntryOfTheKey()
{
    const QString first = QString(64, QLatin1Char('A'));
    const QString second = QString(64, QLatin1Char('B'));
    const QStringList stored{first, second, QStringLiteral(" ") + first};
    QCOMPARE(Air::withoutHiddenKey(stored, first), (QStringList{second}));
    QCOMPARE(Air::withoutHiddenKey(stored, QStringLiteral(" ") + second + QStringLiteral(" ")),
             (QStringList{first, QStringLiteral(" ") + first}));
    QCOMPARE(Air::withoutHiddenKey(stored, QString(64, QLatin1Char('C'))), stored);
}

void TestAirPreferences::everyOfferedLanguageHasItsTranslation()
{
    Q_INIT_RESOURCE(translations);
    const QStringList languages = Air::interfaceLanguages();
    QVERIFY(languages.contains(QStringLiteral("en")));
    QVERIFY(languages.contains(QStringLiteral("ru")));
    QVERIFY(languages.contains(QStringLiteral("ar")));
    QVERIFY(languages.contains(QStringLiteral("zh_CN")));
    QSet<QString> once;
    for (const QString& language : languages) {
        once.insert(language);
    }
    QCOMPARE(once.size(), languages.size());
    for (const QString& language : languages) {
        QVERIFY2(QFile::exists(QStringLiteral(":translations/") + language + QStringLiteral(".qm")),
                 qPrintable(language));
    }
}

void TestAirPreferences::theAppCarriesOnlyTheTranslationsItOffers()
{
    // KHANDAQ (task 19C, SET-07): the 50 other translations of qTox are not built into the app.
    Q_INIT_RESOURCE(translations);
    QStringList carried = QDir(QStringLiteral(":translations")).entryList(QDir::Files, QDir::Name);
    QStringList offered;
    for (const QString& language : Air::interfaceLanguages()) {
        offered.append(language + QStringLiteral(".qm"));
    }
    offered.sort();
    QCOMPARE(carried, offered);
}

void TestAirPreferences::offersTheLanguagesOfEveryClient()
{
    // KHANDAQ (task 25, batch 0): the languages tools/app-languages/offered.json lists for the
    // desktop, as gen_language_lists.py writes them, in the order of the set, after Match system.
    QStringList offered;
    for (const char* const code : AirLanguageList::OFFERED) {
        offered.append(QLatin1String(code));
    }
    QCOMPARE(Air::interfaceLanguages(), offered);
    QVERIFY(offered.contains(QStringLiteral("en")));
    QStringList set;
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        set.append(QLatin1String(language.code));
    }
    int before = -1;
    for (const QString& code : offered) {
        const int at = set.indexOf(code);
        QVERIFY2(at > before, qPrintable(code));
        before = at;
    }
    // Match system, a language of the set not offered and one outside it follow the system.
    QVERIFY(Air::followsSystemLanguage(QString()));
    QVERIFY(Air::followsSystemLanguage(QStringLiteral("he")));
    for (const QString& code : set) {
        QCOMPARE(Air::followsSystemLanguage(code), !offered.contains(code));
    }
}

void TestAirPreferences::theLanguageInEffectFollowsTheSystemUntilOneIsChosen()
{
    const auto system = [](std::initializer_list<const char*> tags) {
        QStringList list;
        for (const char* tag : tags) {
            list.append(QLatin1String(tag));
        }
        return list;
    };
    // Match system: the first of the system's languages the app speaks, English for none.
    QCOMPARE(Air::languageInEffect(QString(), system({"ru-RU", "en-US"})), QStringLiteral("ru"));
    // A language outside the set (Hebrew, Korean) is passed over, whichever languages offered.json lists.
    QCOMPARE(Air::languageInEffect(QString(), system({"he-IL", "ar-SA", "ru-RU"})),
             QStringLiteral("ar"));
    QCOMPARE(Air::languageInEffect(QString(), system({"zh-Hans-CN"})), QStringLiteral("zh_CN"));
    QCOMPARE(Air::languageInEffect(QString(), system({"zh_TW"})), QStringLiteral("zh_CN"));
    QCOMPARE(Air::languageInEffect(QString(), system({"EN-gb"})), QStringLiteral("en"));
    QCOMPARE(Air::languageInEffect(QString(), system({"he-IL", "ko-KR"})), QStringLiteral("en"));
    QCOMPARE(Air::languageInEffect(QString(), QStringList()), QStringLiteral("en"));
    // A chosen language stays whatever the system says; one no longer offered follows the system.
    QCOMPARE(Air::languageInEffect(QStringLiteral("ar"), system({"ru-RU"})), QStringLiteral("ar"));
    QCOMPARE(Air::languageInEffect(QStringLiteral("en"), system({"ru-RU"})), QStringLiteral("en"));
    QCOMPARE(Air::languageInEffect(QStringLiteral("he"), system({"ru-RU"})), QStringLiteral("ru"));
    QCOMPARE(Air::languageInEffect(QStringLiteral("zh_TW"), system({"ko-KR"})), QStringLiteral("en"));

    // KHANDAQ (task 25, batch 0): every language of the set is itself while offered.json offers it,
    // and English before that, whatever region the system names; Portuguese of Portugal and of
    // Brazil read the one Portuguese of the set, any Chinese its Chinese. A language outside the set
    // is English.
    const QStringList offered = Air::interfaceLanguages();
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        const QString code = QLatin1String(language.code);
        const QString base = code.section(QLatin1Char('_'), 0, 0);
        const QString expected = offered.contains(code) ? code : QStringLiteral("en");
        for (const QString& tag : {base, base + QStringLiteral("-ZZ"), base + QStringLiteral("_ZZ"),
                                   base.toUpper() + QStringLiteral("-Latn-ZZ")}) {
            QCOMPARE(Air::languageInEffect(QString(), {tag}), expected);
        }
    }
    QCOMPARE(Air::languageInEffect(QString(), system({"pt-PT"})),
             Air::languageInEffect(QString(), system({"pt"})));
    QCOMPARE(Air::languageInEffect(QString(), system({"pt_BR"})),
             Air::languageInEffect(QString(), system({"pt"})));
    QCOMPARE(Air::languageInEffect(QString(), system({"zh-Hant-TW"})), QStringLiteral("zh_CN"));
    QCOMPARE(Air::languageInEffect(QString(), system({"he-IL", "ko-KR"})), QStringLiteral("en"));
}

void TestAirPreferences::languagesAreNamedInThemselves()
{
    // KHANDAQ (task 25, batch 0): as the site names them (languages.json "native"), whatever Qt
    // says ("American English", "español de España", "o‘zbek").
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        QCOMPARE(Air::languageName(QLatin1String(language.code)), QString::fromUtf16(language.native));
    }
    QCOMPARE(Air::languageName(QStringLiteral("ru")), QStringLiteral("Русский"));
    QCOMPARE(Air::languageName(QStringLiteral("en")), QStringLiteral("English"));
    QCOMPARE(Air::languageName(QStringLiteral("ar")), QStringLiteral("العربية"));
    QCOMPARE(Air::languageName(QStringLiteral("zh_CN")), QStringLiteral("简体中文"));
    QCOMPARE(Air::languageName(QStringLiteral("pt")), QStringLiteral("Portugu\u00EAs"));
    QCOMPARE(Air::languageName(QStringLiteral("es")), QStringLiteral("Espa\u00F1ol"));
    // A language outside the set, which is never offered, as Qt names it, with a capital.
    QCOMPARE(Air::languageName(QStringLiteral("sv")), QStringLiteral("Svenska"));
}

void TestAirPreferences::noTwoLanguagesReadTheSame()
{
    QSet<QString> names;
    for (const AirLanguageList::Language& language : AirLanguageList::LANGUAGES) {
        const QString name = Air::languageName(QLatin1String(language.code));
        QVERIFY2(!names.contains(name), language.code);
        names.insert(name);
        QVERIFY2(name != QLatin1String(language.code), language.code);
    }
}

void TestAirPreferences::aNotificationNeedsBothSwitchesAndAnIcon()
{
    QVERIFY(TrayNotify::wanted(true, true, true));
    QVERIFY(!TrayNotify::wanted(false, true, true));
    QVERIFY(!TrayNotify::wanted(true, false, true));
    QVERIFY(!TrayNotify::wanted(true, true, false));
}

void TestAirPreferences::withoutAnIconNothingIsShown()
{
    NotificationSwitches switches;
    TrayNotify notifier(switches);
    QVERIFY(!notifier.canShow());
    notifier.setTrayIcon(nullptr);
    QVERIFY(!notifier.canShow());
    NotificationData data;
    data.title = QStringLiteral("Maryam Hasanova");
    data.message = QStringLiteral("See you at the library");
    // No icon to carry it: nothing is shown, and nothing breaks.
    notifier.notifyMessage(data);
}

QTEST_GUILESS_MAIN(TestAirPreferences)
#include "airpreferences_test.moc"
