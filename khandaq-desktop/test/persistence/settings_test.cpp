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

#include "src/core/toxpk.h"
#include "src/friendlist.h"
#include "src/model/friend.h"
#include "src/model/air/airtypescale.h"
#include "src/persistence/appearancedocument.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/settingsserializer.h"
#include "src/widget/air/airstyle.h"
#include "src/widget/air/airtokens.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QCommandLineParser>
#include <QDir>
#include <QFile>
#include <QFont>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QSettings>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

#ifndef KHANDAQ_THEME_VECTORS
#error "KHANDAQ_THEME_VECTORS names tools/appearance/theme_vectors.json (cmake/Testing.cmake)"
#endif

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
} // namespace

class TestSettings : public QObject
{
    Q_OBJECT
public:
    explicit TestSettings(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void aNewSettingOpensNoWindowOnAMessage();
    void aSettingFromBeforeOpensNoWindowOnAMessage();
    void openingTheWindowOnAMessageIsKeptOnceChosen();
    void soundsInChatStartOn();
    void soundsInChatOffIsKept();
    void echoCancellationIsOnUntilTurnedOff();
    void theCallOnTopIsOnAndItsPlacesAreKeptPerScreen();
    void noiseReductionAndTheLevelAreOnUntilTurnedOff();
    void theAudioQualityIsHighMediumOrLow();
    void theCameraQualityIsHdUntilFullHdIsChosen();
    void theSoundSetIsDropsUntilChosen();
    void anUnknownSoundSetIsKept();
    void pinnedChatsAreKeptWithTheProfile();
    void theSpeedOfNotesIsKeptAndAnUnknownOneIsTheNormal();
    void eachProfileKeepsAnAppearanceOfItsOwn();
    void theAppearanceOfBeforeMovesIntoEveryProfile();
    void beforeAProfileOpensTheSystemDecides();
    void whatANewerVersionWroteIsKept();
    void aFontOfBeforeBecomesItsSizeAndItsFamilyGoes();
    void theFacesPerScriptBelongToTheProfile();
    void theInterfaceSizeStaysWithTheComputer();
    void anInterfaceSizeKeptBeforeReadsAsItWasAndAPresetIsKept();
    void blockScreenshotsIsOffAndKeptWithEachProfile();
    void eachProfileKeepsAThemeOfItsOwn();
    void restoreDefaultAppearanceIsWhatANewProfileHas();
    void theOldScreensTakeThePaletteInForce();
    void theLockIntervalIsAMinuteAndKeptWithEachProfile();
    void erasingAfterTenWrongTriesIsForTheComputer();
    void aProfileWithoutALevelTakesTheOneOfHideMessageText();
    void aPersonsColoursAreInForceWhileTheyAreTheTheme();
    void onlyWhenSomeoneMentionsYouIsEachProfiles();
    void theMembersHiddenBeforeStayHidden();
    void theAddressOfAPhoneIsKeptWithTheContactAndGoesWithIt();
    void theKeyOfAPhonesPreviewsAndItsGroupsAreKeptWithTheContactAndGoWithIt();
    void aPhonesPacketIsTakenForAFriendOnlyNeverForAMemberOrOneRemoved();
    void aProxyOnTheCommandLineThatCannotBeUsedIsRefused();

private:
    QString iniPath() const;
    void writeIni(const QString& group, const QString& key, const QVariant& value) const;
    static QString personalPath(const QString& profile);
    static void writePersonal(const QString& profile, const QString& group, const QString& key,
                              const QVariant& value);
    static QJsonObject storedAppearance(const QString& profile);
    static bool openProfile(Settings& settings, const QString& profile, bool isNew);
    static bool saveProfile(Settings& settings, const QString& profile);
    static QFont chosenFont();
    static AppearanceDocument::Text chosenText();
    static double sizeOfChosenFont();
    static QVariant storedPersonal(const QString& profile, const QString& group,
                                   const QString& key);

    const QString home;
    QuietMessages messages;
};

void TestSettings::initTestCase()
{
    // A Settings reads and writes the settings file of the Khandaq of this computer: the test runs
    // only when that file lies in the home of the test.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    QVERIFY(QDir().mkpath(folder));
}

void TestSettings::init()
{
    // khandaq.ini and the files of the profiles of the tests before, all in the home of the test.
    QDir folder(Paths().getSettingsDirPath());
    for (const QString& file : folder.entryList({QStringLiteral("*.ini")}, QDir::Files)) {
        QVERIFY(folder.remove(file));
    }
}

QString TestSettings::iniPath() const
{
    // Settings::globalSettingsFile, which is private.
    return QDir(Paths().getSettingsDirPath()).filePath(QStringLiteral("khandaq.ini"));
}

void TestSettings::writeIni(const QString& group, const QString& key, const QVariant& value) const
{
    QSettings ini(iniPath(), QSettings::IniFormat);
    ini.setValue(QStringLiteral("Version/settingsVersion"), 1);
    ini.setValue(group + QLatin1Char('/') + key, value);
    ini.sync();
    QCOMPARE(ini.status(), QSettings::NoError);
}

QString TestSettings::personalPath(const QString& profile)
{
    return QDir(Paths().getSettingsDirPath()).filePath(profile + QStringLiteral(".ini"));
}

/** Into the file of a profile without a password, as an older or a newer version left it. */
void TestSettings::writePersonal(const QString& profile, const QString& group, const QString& key,
                                 const QVariant& value)
{
    SettingsSerializer ini(personalPath(profile));
    ini.load();
    ini.beginGroup(QStringLiteral("Version"));
    ini.setValue(QStringLiteral("settingsVersion"), 1);
    ini.endGroup();
    ini.beginGroup(group);
    ini.setValue(key, value);
    ini.endGroup();
    ini.save();
}

QJsonObject TestSettings::storedAppearance(const QString& profile)
{
    SettingsSerializer ini(personalPath(profile));
    ini.load();
    ini.beginGroup(QStringLiteral("Appearance"));
    const QByteArray json = ini.value(QStringLiteral("document")).toString().toUtf8();
    ini.endGroup();
    return QJsonDocument::fromJson(json).object();
}

/** Settings::loadPersonal as a profile without a password opens: Profile calls it so. */
bool TestSettings::openProfile(Settings& settings, const QString& profile, bool isNew)
{
    return QMetaObject::invokeMethod(&settings, "loadPersonal", Qt::DirectConnection,
                                     Q_ARG(QString, profile), Q_ARG(const ToxEncrypt*, nullptr),
                                     Q_ARG(bool, isNew));
}

bool TestSettings::saveProfile(Settings& settings, const QString& profile)
{
    return QMetaObject::invokeMethod(&settings, "savePersonal", Qt::DirectConnection,
                                     Q_ARG(QString, profile), Q_ARG(const ToxEncrypt*, nullptr));
}

/** A message font someone chose in the dialog: not the app's. */
QFont TestSettings::chosenFont()
{
    QFont font = Style::getFont(Style::Font::Big);
    font.setPixelSize(font.pixelSize() + 5);
    font.setItalic(true);
    return font;
}

/** KHANDAQ (task 16, stage 4): text settings other than the defaults. */
AppearanceDocument::Text TestSettings::chosenText()
{
    AppearanceDocument::Text text;
    text.messageSize = 1.25;
    text.heavier = true;
    text.spacing = Air::TypeScale::Spacing::Relaxed;
    return text;
}

/** The message size the font of the dialog of before becomes: the nearest to its pixels. */
double TestSettings::sizeOfChosenFont()
{
    return Air::TypeScale::fromPixelSize(chosenFont().pixelSize(), 14.5);
}

QVariant TestSettings::storedPersonal(const QString& profile, const QString& group,
                                      const QString& key)
{
    SettingsSerializer ini(personalPath(profile));
    ini.load();
    ini.beginGroup(group);
    const QVariant value = ini.value(key);
    ini.endGroup();
    return value;
}

void TestSettings::aNewSettingOpensNoWindowOnAMessage()
{
    Settings settings(messages);
    QVERIFY(!settings.getShowWindow());
}

void TestSettings::aSettingFromBeforeOpensNoWindowOnAMessage()
{
    // As 0.2.78 and older wrote it for everyone who had not turned it off: the window hidden in
    // the tray came up and in front at every message (inbox #30).
    writeIni(QStringLiteral("GUI"), QStringLiteral("showWindow"), true);
    Settings settings(messages);
    QVERIFY(!settings.getShowWindow());
}

void TestSettings::openingTheWindowOnAMessageIsKeptOnceChosen()
{
    writeIni(QStringLiteral("GUI"), QStringLiteral("showWindow"), false);
    {
        Settings settings(messages);
        settings.setShowWindow(true);
        settings.saveGlobal();
    } // The Settings saves before it goes.

    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("GUI/openWindowOnMessage")).toBool(), true);
        QVERIFY(!ini.contains(QStringLiteral("GUI/showWindow")));
    }
    Settings again(messages);
    QVERIFY(again.getShowWindow());
}

void TestSettings::soundsInChatStartOn()
{
    // KHANDAQ (sounds, 29.11.2026): on for a new profile and for one from before the switch.
    {
        Settings settings(messages);
        QVERIFY(settings.getInChatSounds());
    }
    QFile::remove(iniPath());
    writeIni(QStringLiteral("General"), QStringLiteral("notifySound"), true);
    Settings before(messages);
    QVERIFY(before.getInChatSounds());
}

void TestSettings::soundsInChatOffIsKept()
{
    {
        Settings settings(messages);
        QSignalSpy changed(&settings, &Settings::inChatSoundsChanged);
        settings.setInChatSounds(false);
        QCOMPARE(changed.count(), 1);
        QCOMPARE(changed.at(0).at(0).toBool(), false);
        // The same value again changes nothing.
        settings.setInChatSounds(false);
        QCOMPARE(changed.count(), 1);
        settings.saveGlobal();
    }
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("General/inChatSounds")).toBool(), false);
    }
    Settings again(messages);
    QVERIFY(!again.getInChatSounds());
}

void TestSettings::theCallOnTopIsOnAndItsPlacesAreKeptPerScreen()
{
    // KHANDAQ (CALL-04, 13.12.2026; docs/CALL-ON-TOP.md sections 1.2 and 3): on for the computer until
    // turned off, and where the small window of a call was let go on each screen, the last one too.
    const QString wide = QStringLiteral("DELL U2720Q 2560x1440");
    const QString builtIn = QStringLiteral("Built-in Retina Display 1512x982");
    {
        Settings settings(messages);
        QVERIFY(settings.getCallOnTop());
        QVERIFY(settings.getCallWindowPlaces().isEmpty());
        QVERIFY(settings.getCallWindowScreen().isEmpty());
        QSignalSpy changed(&settings, &Settings::callOnTopChanged);
        settings.setCallOnTop(false);
        QCOMPARE(changed.count(), 1);
        QCOMPARE(changed.at(0).at(0).toBool(), false);
        settings.setCallOnTop(false);
        QCOMPARE(changed.count(), 1);
        settings.setCallWindowPlace(wide, QPoint(1900, 40));
        settings.setCallWindowPlace(builtIn, QPoint(16, 41));
        settings.setCallWindowPlace(wide, QPoint(1800, -60));
        settings.setCallWindowPlace(QString(), QPoint(1, 1));
        QCOMPARE(settings.getCallWindowScreen(), wide);
        settings.saveGlobal();
    }
    Settings again(messages);
    QVERIFY(!again.getCallOnTop());
    const QHash<QString, QPoint> places = again.getCallWindowPlaces();
    QCOMPARE(places.size(), 2);
    QCOMPARE(places.value(wide), QPoint(1800, -60));
    QCOMPARE(places.value(builtIn), QPoint(16, 41));
    QCOMPARE(again.getCallWindowScreen(), wide);
}

void TestSettings::echoCancellationIsOnUntilTurnedOff()
{
    // KHANDAQ (parity 28.11.2026, calls #240): the echo canceller of calls.
    {
        Settings settings(messages);
        QVERIFY(settings.getEchoCancellation());
        QSignalSpy changed(&settings, &Settings::echoCancellationChanged);
        settings.setEchoCancellation(false);
        settings.setEchoCancellation(false);
        QCOMPARE(changed.count(), 1);
        QCOMPARE(changed.at(0).at(0).toBool(), false);
        settings.saveGlobal();
    }
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("Audio/echoCancellation")).toBool(), false);
    }
    Settings again(messages);
    QVERIFY(!again.getEchoCancellation());
}

void TestSettings::noiseReductionAndTheLevelAreOnUntilTurnedOff()
{
    // KHANDAQ (calls, CALL-05): rows of their own, which went with the echo canceller before.
    {
        Settings settings(messages);
        QVERIFY(settings.getNoiseReduction());
        QVERIFY(settings.getAutoMicLevel());
        QSignalSpy noise(&settings, &Settings::noiseReductionChanged);
        QSignalSpy level(&settings, &Settings::autoMicLevelChanged);
        settings.setNoiseReduction(false);
        settings.setNoiseReduction(false);
        settings.setAutoMicLevel(false);
        QCOMPARE(noise.count(), 1);
        QCOMPARE(level.count(), 1);
        // The echo canceller is a row of its own: it stays on.
        QVERIFY(settings.getEchoCancellation());
        settings.saveGlobal();
    }
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("Audio/noiseReduction")).toBool(), false);
        QCOMPARE(ini.value(QStringLiteral("Audio/autoMicLevel")).toBool(), false);
    }
    Settings again(messages);
    QVERIFY(!again.getNoiseReduction());
    QVERIFY(!again.getAutoMicLevel());
}

void TestSettings::theAudioQualityIsHighMediumOrLow()
{
    // KHANDAQ (calls, CALL-05): High 64, Medium 32, Low 16 kbit/s, High by default, as on the phones;
    // Very low (8) went, and a rate saved at it is Low.
    {
        Settings settings(messages);
        QCOMPARE(settings.getAudioBitrate(), 64);
        settings.setAudioBitrate(32);
        QCOMPARE(settings.getAudioBitrate(), 32);
        settings.setAudioBitrate(8);
        QCOMPARE(settings.getAudioBitrate(), 16);
        settings.saveGlobal();
    }
    {
        QSettings ini(iniPath(), QSettings::IniFormat);
        ini.setValue(QStringLiteral("Audio/audioBitrate"), 8);
    }
    Settings again(messages);
    QCOMPARE(again.getAudioBitrate(), 16);
    QCOMPARE(Settings::audioQualityOf(20), 16);
    QCOMPARE(Settings::audioQualityOf(48), 64);
}

void TestSettings::theCameraQualityIsHdUntilFullHdIsChosen()
{
    // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Video/cameraQuality, "hd" or
    // "fullhd" as the iOS client keeps it; HD until Full HD is chosen, and HD for what this version
    // does not know.
    {
        Settings settings(messages);
        QCOMPARE(Air::CameraQuality::key(settings.getCameraQuality()), QStringLiteral("hd"));
        settings.setCameraQuality(Air::CameraQuality::Choice::FullHd);
        QCOMPARE(Air::CameraQuality::key(settings.getCameraQuality()), QStringLiteral("fullhd"));
        settings.saveGlobal();
    }
    {
        QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("Video/cameraQuality")).toString(),
                 QStringLiteral("fullhd"));
    }
    {
        Settings again(messages);
        QCOMPARE(Air::CameraQuality::key(again.getCameraQuality()), QStringLiteral("fullhd"));
    }
    {
        QSettings ini(iniPath(), QSettings::IniFormat);
        ini.setValue(QStringLiteral("Video/cameraQuality"), QStringLiteral("standard"));
    }
    Settings unknown(messages);
    QCOMPARE(Air::CameraQuality::key(unknown.getCameraQuality()), QStringLiteral("hd"));
}

void TestSettings::theSoundSetIsDropsUntilChosen()
{
    // KHANDAQ (sounds v2, 30.11.2026): per device, under General/soundSet (docs/SOUNDS.md, rule 9).
    {
        Settings settings(messages);
        QCOMPARE(settings.getSoundSet(), QStringLiteral("drops"));
        QSignalSpy changed(&settings, &Settings::soundSetChanged);
        settings.setSoundSet(QStringLiteral("wood"));
        settings.setSoundSet(QStringLiteral("wood"));
        QCOMPARE(changed.count(), 1);
        QCOMPARE(changed.at(0).at(0).toString(), QStringLiteral("wood"));
        settings.saveGlobal();
    }
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("General/soundSet")).toString(), QStringLiteral("wood"));
    }
    Settings again(messages);
    QCOMPARE(again.getSoundSet(), QStringLiteral("wood"));
    // The test sound of Settings, Calls reads it through the audio settings.
    const IAudioSettings& audio = again;
    QCOMPARE(audio.getSoundSet(), QStringLiteral("wood"));
}

void TestSettings::anUnknownSoundSetIsKept()
{
    // A set a newer version added stays as stored, so a downgrade and back keeps it; it plays as
    // Drops here (Air::Sounds::knownSet).
    writeIni(QStringLiteral("General"), QStringLiteral("soundSet"), QStringLiteral("glass"));
    Settings settings(messages);
    QCOMPARE(settings.getSoundSet(), QStringLiteral("glass"));
}

void TestSettings::pinnedChatsAreKeptWithTheProfile()
{
    // KHANDAQ (wave 1, 30.11.2026): none pinned and Saved Messages pinned, for a new profile.
    Settings settings(messages);
    QVERIFY(settings.getPinnedChats().isEmpty());
    QVERIFY(!settings.getSavedUnpinned());

    QSignalSpy changed(&settings, &Settings::pinnedChatsChanged);
    const QStringList pins{QStringLiteral("c:0A1B"), QStringLiteral("f:2C3D")};
    settings.setPinnedChats(pins);
    settings.setPinnedChats(pins);
    QCOMPARE(changed.count(), 1);
    QCOMPARE(settings.getPinnedChats(), pins);
    settings.setSavedUnpinned(true);
    settings.setSavedUnpinned(true);
    QCOMPARE(changed.count(), 2);
    QVERIFY(settings.getSavedUnpinned());

    // Into the profile's own file, beside the favorites, as savePersonal writes it for a profile
    // without a password: the next start reads them from there.
    const QString name = QStringLiteral("pins");
    QVERIFY(QMetaObject::invokeMethod(&settings, "savePersonal", Qt::DirectConnection,
                                      Q_ARG(QString, name),
                                      Q_ARG(const ToxEncrypt*, nullptr)));
    SettingsSerializer ini(QDir(Paths().getSettingsDirPath()).filePath(name + QStringLiteral(".ini")));
    ini.load();
    ini.beginGroup(QStringLiteral("GUI"));
    QCOMPARE(ini.value(QStringLiteral("pinnedChats")).toString(), QStringLiteral("c:0A1B\nf:2C3D"));
    QCOMPARE(ini.value(QStringLiteral("savedUnpinned")).toBool(), true);
    ini.endGroup();
}

/** KHANDAQ (media speed, 30.11.2026): the speed of voice notes and audio files, for the app. */
void TestSettings::theSpeedOfNotesIsKeptAndAnUnknownOneIsTheNormal()
{
    {
        Settings settings(messages);
        QCOMPARE(settings.getVoiceSpeed(), 100);
        settings.setVoiceSpeed(125);
        QCOMPARE(settings.getVoiceSpeed(), 125);
        settings.saveGlobal();
    }
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("GUI/voiceSpeed")).toInt(), 125);
    }
    {
        Settings again(messages);
        QCOMPARE(again.getVoiceSpeed(), 125);
        // A speed that is no step of the button is the normal one.
        again.setVoiceSpeed(175);
        QCOMPARE(again.getVoiceSpeed(), 100);
    }
    QFile::remove(iniPath());
    writeIni(QStringLiteral("GUI"), QStringLiteral("voiceSpeed"), 30);
    Settings stored(messages);
    QCOMPARE(stored.getVoiceSpeed(), 100);
}

/**
 * KHANDAQ (task 16): the mode, the text settings and the density of the chat list belong to the
 * profile (design/DESIGN.md, "One appearance document"): two profiles on one computer keep two.
 */
void TestSettings::eachProfileKeepsAnAppearanceOfItsOwn()
{
    const AppearanceDocument::Text defaults;
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("first"), true));
        // A new profile: the system's mode, the default text settings and the compact list.
        QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
        QVERIFY(settings.getMessageText() == defaults);
        QVERIFY(settings.getCompactLayout());
        settings.setThemeMode(Settings::ThemeMode::Dark);
        QSignalSpy text(&settings, &Settings::messageTextChanged);
        settings.setMessageText(chosenText());
        QCOMPARE(text.count(), 1);
        settings.setCompactLayout(false);
        QVERIFY(saveProfile(settings, QStringLiteral("first")));

        QVERIFY(openProfile(settings, QStringLiteral("second"), true));
        QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
        QVERIFY(settings.getMessageText() == defaults);
        QVERIFY(settings.getCompactLayout());
        settings.setThemeMode(Settings::ThemeMode::Light);
        QVERIFY(saveProfile(settings, QStringLiteral("second")));
        settings.saveGlobal();
    }
    {
        // Nothing of either went into the file of the computer.
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QVERIFY(!ini.contains(QStringLiteral("GUI/themeMode")));
        QVERIFY(!ini.contains(QStringLiteral("Chat/chatMessageFont")));
    }
    QCOMPARE(storedAppearance(QStringLiteral("first")).value(QStringLiteral("format")).toString(),
             QStringLiteral("khandaq-appearance"));
    QCOMPARE(storedAppearance(QStringLiteral("first")).value(QStringLiteral("mode")).toString(),
             QStringLiteral("dark"));
    QCOMPARE(storedAppearance(QStringLiteral("first")).value(QStringLiteral("density")).toString(),
             QStringLiteral("regular"));
    const QJsonObject type =
        storedAppearance(QStringLiteral("first")).value(QStringLiteral("type")).toObject();
    QCOMPARE(type.value(QStringLiteral("message")).toDouble(), 1.25);
    QCOMPARE(type.value(QStringLiteral("weight")).toString(), QStringLiteral("heavier"));
    QCOMPARE(type.value(QStringLiteral("spacing")).toString(), QStringLiteral("relaxed"));

    // The next start.
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("first"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Dark);
    QVERIFY(settings.getMessageText() == chosenText());
    QVERIFY(!settings.getCompactLayout());
    QVERIFY(openProfile(settings, QStringLiteral("second"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Light);
    QVERIFY(settings.getMessageText() == defaults);
    QVERIFY(settings.getCompactLayout());
}

/**
 * KHANDAQ (task 16): khandaq.ini held the mode and the message font for every profile until
 * 0.2.98. Each profile takes them when it first opens, with the density of its own list, so nothing
 * it showed changes (the font as the message size nearest to its pixels, stage 4); khandaq.ini
 * keeps them for the profiles still to open, and a new profile takes nothing of them.
 */
void TestSettings::theAppearanceOfBeforeMovesIntoEveryProfile()
{
    writeIni(QStringLiteral("GUI"), QStringLiteral("themeMode"),
             static_cast<int>(Settings::ThemeMode::Dark));
    writeIni(QStringLiteral("Chat"), QStringLiteral("chatMessageFont"), chosenFont());
    writePersonal(QStringLiteral("old"), QStringLiteral("GUI"), QStringLiteral("compactLayout"),
                  false);
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("old"), false));
        QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Dark);
        QCOMPARE(settings.getMessageText().messageSize, sizeOfChosenFont());
        QVERIFY(!settings.getCompactLayout());
        settings.setThemeMode(Settings::ThemeMode::Light);
        QVERIFY(saveProfile(settings, QStringLiteral("old")));
        settings.saveGlobal();
    }
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("GUI/themeMode")).toInt(),
                 static_cast<int>(Settings::ThemeMode::Dark));
        QCOMPARE(ini.value(QStringLiteral("Chat/chatMessageFont")).value<QFont>(), chosenFont());
    }
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("other"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Dark);
    QCOMPARE(settings.getMessageText().messageSize, sizeOfChosenFont());
    QVERIFY(openProfile(settings, QStringLiteral("old"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Light);
    QCOMPARE(settings.getMessageText().messageSize, sizeOfChosenFont());
    QVERIFY(!settings.getCompactLayout());
    QVERIFY(openProfile(settings, QStringLiteral("new"), true));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
    QVERIFY(settings.getMessageText() == AppearanceDocument::Text());
    QVERIFY(settings.getCompactLayout());

    // A profile whose appearance cannot be read takes what it showed before, as one from before.
    const QString document = QStringLiteral("document");
    writePersonal(QStringLiteral("broken"), QStringLiteral("Appearance"), document,
                  QStringLiteral("[\"dark\"]"));
    QVERIFY(openProfile(settings, QStringLiteral("broken"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Dark);
}

/**
 * KHANDAQ (task 16): the sign-in and the choice of a profile follow the system in the app's font,
 * whatever a profile chose, and tell nothing of the profile that was open (design/DESIGN.md,
 * "Before a profile is open").
 */
void TestSettings::beforeAProfileOpensTheSystemDecides()
{
    writeIni(QStringLiteral("GUI"), QStringLiteral("themeMode"),
             static_cast<int>(Settings::ThemeMode::Dark));
    writeIni(QStringLiteral("Chat"), QStringLiteral("chatMessageFont"), chosenFont());
    Settings settings(messages);
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
    QVERIFY(settings.getMessageText() == AppearanceDocument::Text());

    QVERIFY(openProfile(settings, QStringLiteral("first"), true));
    settings.setThemeMode(Settings::ThemeMode::Light);
    settings.setMessageText(chosenText());
    QSignalSpy mode(&settings, &Settings::themeModeChanged);
    QSignalSpy text(&settings, &Settings::messageTextChanged);
    QVERIFY(QMetaObject::invokeMethod(&settings, "leaveProfileAppearance", Qt::DirectConnection));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
    QVERIFY(settings.getMessageText() == AppearanceDocument::Text());
    QCOMPARE(mode.count(), 1);
    QCOMPARE(text.count(), 1);
}

/**
 * KHANDAQ (task 16): a later version writes more into the appearance of a profile, or a value this
 * one does not know. It reads as the default here and stays as it is until the person chooses.
 */
void TestSettings::whatANewerVersionWroteIsKept()
{
    writePersonal(QStringLiteral("newer"), QStringLiteral("Appearance"), QStringLiteral("document"),
                  QStringLiteral("{\"format\": \"khandaq-appearance\", \"version\": 3, "
                                 "\"mode\": \"dusk\", \"density\": \"cozy\", "
                                 "\"theme\": \"sand\", "
                                 "\"type\": {\"message\": 1.12, \"weight\": \"black\", "
                                 "\"spacing\": \"airy\", \"interface\": 1.1, "
                                 "\"families\": {\"latin\": \"system\"}}, "
                                 "\"chats\": {\"0A1B\": {\"kind\": \"solid\"}}}"));
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("newer"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
    QVERIFY(settings.getCompactLayout());
    // A size is taken as the fine slider takes a number; a weight or a spacing not known reads as
    // the default (task 16, stage 4).
    QCOMPARE(settings.getMessageText().messageSize, 1.125);
    QVERIFY(!settings.getMessageText().heavier);
    QVERIFY(settings.getMessageText().spacing == Air::TypeScale::Spacing::Normal);
    QVERIFY(saveProfile(settings, QStringLiteral("newer")));
    QJsonObject stored = storedAppearance(QStringLiteral("newer"));
    QCOMPARE(stored.value(QStringLiteral("version")).toInt(), 3);
    QCOMPARE(stored.value(QStringLiteral("mode")).toString(), QStringLiteral("dusk"));
    QCOMPARE(stored.value(QStringLiteral("density")).toString(), QStringLiteral("cozy"));
    QCOMPARE(stored.value(QStringLiteral("theme")).toString(), QStringLiteral("sand"));
    const QJsonObject chat =
        stored.value(QStringLiteral("chats")).toObject().value(QStringLiteral("0A1B")).toObject();
    QCOMPARE(chat.value(QStringLiteral("kind")).toString(), QStringLiteral("solid"));

    settings.setThemeMode(Settings::ThemeMode::Dark);
    settings.setCompactLayout(false);
    AppearanceDocument::Text heavier = settings.getMessageText();
    heavier.heavier = true;
    settings.setMessageText(heavier);
    QVERIFY(saveProfile(settings, QStringLiteral("newer")));
    stored = storedAppearance(QStringLiteral("newer"));
    QCOMPARE(stored.value(QStringLiteral("mode")).toString(), QStringLiteral("dark"));
    QCOMPARE(stored.value(QStringLiteral("density")).toString(), QStringLiteral("regular"));
    QCOMPARE(stored.value(QStringLiteral("theme")).toString(), QStringLiteral("sand"));
    // Only what was chosen again is written; the rest of `type` stays as the newer version wrote.
    const QJsonObject type = stored.value(QStringLiteral("type")).toObject();
    QCOMPARE(type.value(QStringLiteral("weight")).toString(), QStringLiteral("heavier"));
    QCOMPARE(type.value(QStringLiteral("spacing")).toString(), QStringLiteral("airy"));
    QCOMPARE(type.value(QStringLiteral("message")).toDouble(), 1.12);
    QCOMPARE(type.value(QStringLiteral("interface")).toDouble(), 1.1);
    const QJsonObject families = type.value(QStringLiteral("families")).toObject();
    QCOMPARE(families.value(QStringLiteral("latin")).toString(), QStringLiteral("system"));
}

/**
 * KHANDAQ (task 16, stage 4): a message font chosen in the dialog of before, of a family the
 * settings of now do not carry, becomes the message size nearest to its pixels; the family is
 * dropped (design/DESIGN.md, "Migration"), and so is the key it was kept in.
 */
void TestSettings::aFontOfBeforeBecomesItsSizeAndItsFamilyGoes()
{
    QFont times(QStringLiteral("Times"));
    times.setPixelSize(18);
    writePersonal(QStringLiteral("times"), QStringLiteral("Appearance"), QStringLiteral("document"),
                  QStringLiteral("{\"format\": \"khandaq-appearance\", \"version\": 1, "
                                 "\"mode\": \"light\"}"));
    writePersonal(QStringLiteral("times"), QStringLiteral("Appearance"),
                  QStringLiteral("messageFont"), times);
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("times"), false));
        const AppearanceDocument::Text text = settings.getMessageText();
        QCOMPARE(text.messageSize, Air::TypeScale::fromPixelSize(18, 14.5));
        QCOMPARE(text.messageSize, 1.25);
        QVERIFY(!text.heavier);
        QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Light);
        QVERIFY(saveProfile(settings, QStringLiteral("times")));
    }
    QVERIFY(!storedPersonal(QStringLiteral("times"), QStringLiteral("Appearance"),
                            QStringLiteral("messageFont"))
                 .isValid());
    QCOMPARE(storedAppearance(QStringLiteral("times"))
                 .value(QStringLiteral("type"))
                 .toObject()
                 .value(QStringLiteral("message"))
                 .toDouble(),
             1.25);
    // Again: the size stays, and nothing of the family comes back.
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("times"), false));
    QCOMPARE(settings.getMessageText().messageSize, 1.25);
}

/**
 * KHANDAQ (task 16, stage 4): `type.families` holds the face of Latin and Cyrillic and that of
 * Arabic; a face not known here reads as Plex and stays stored, and the families of a newer
 * version stay.
 */
void TestSettings::theFacesPerScriptBelongToTheProfile()
{
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("faces"), true));
        QCOMPARE(settings.getMessageText().latin, QStringLiteral("plex"));
        QCOMPARE(settings.getMessageText().arabic, QStringLiteral("plex"));
        AppearanceDocument::Text text = settings.getMessageText();
        text.latin = QStringLiteral("system");
        text.arabic = QStringLiteral("naskh");
        settings.setMessageText(text);
        QVERIFY(saveProfile(settings, QStringLiteral("faces")));
    }
    const QJsonObject families = storedAppearance(QStringLiteral("faces"))
                                     .value(QStringLiteral("type"))
                                     .toObject()
                                     .value(QStringLiteral("families"))
                                     .toObject();
    QCOMPARE(families.value(QStringLiteral("latin")).toString(), QStringLiteral("system"));
    QCOMPARE(families.value(QStringLiteral("arabic")).toString(), QStringLiteral("naskh"));
    {
        // The next start reads them back.
        Settings again(messages);
        QVERIFY(openProfile(again, QStringLiteral("faces"), false));
        QCOMPARE(again.getMessageText().latin, QStringLiteral("system"));
        QCOMPARE(again.getMessageText().arabic, QStringLiteral("naskh"));
    }

    writePersonal(QStringLiteral("newer-faces"), QStringLiteral("Appearance"),
                  QStringLiteral("document"),
                  QStringLiteral("{\"format\": \"khandaq-appearance\", \"version\": 3, "
                                 "\"type\": {\"families\": {\"latin\": \"serif\", "
                                 "\"arabic\": \"naskh\", \"cjk\": \"noto\"}}}"));
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("newer-faces"), false));
    QCOMPARE(settings.getMessageText().latin, QStringLiteral("plex"));
    QCOMPARE(settings.getMessageText().arabic, QStringLiteral("naskh"));
    AppearanceDocument::Text text = settings.getMessageText();
    text.arabic = QStringLiteral("system");
    settings.setMessageText(text);
    QVERIFY(saveProfile(settings, QStringLiteral("newer-faces")));
    const QJsonObject kept = storedAppearance(QStringLiteral("newer-faces"))
                                 .value(QStringLiteral("type"))
                                 .toObject()
                                 .value(QStringLiteral("families"))
                                 .toObject();
    QCOMPARE(kept.value(QStringLiteral("arabic")).toString(), QStringLiteral("system"));
    QCOMPARE(kept.value(QStringLiteral("latin")).toString(), QStringLiteral("serif"));
    QCOMPARE(kept.value(QStringLiteral("cjk")).toString(), QStringLiteral("noto"));
}

/**
 * KHANDAQ (task 16): the interface size is read before a profile opens, even before the app
 * starts (InterfaceScale), so that someone who needs it larger reads the sign-in too. It stays in
 * khandaq.ini, for the computer.
 */
void TestSettings::theInterfaceSizeStaysWithTheComputer()
{
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("first"), true));
        settings.setInterfaceScale(150);
        QVERIFY(saveProfile(settings, QStringLiteral("first")));
        settings.saveGlobal();
    }
    Settings settings(messages);
    QCOMPARE(settings.getInterfaceScale(), 150);
    QVERIFY(openProfile(settings, QStringLiteral("second"), true));
    QCOMPARE(settings.getInterfaceScale(), 150);
}


/**
 * KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Appearance): the interface size of 0.2.108
 * and before, a whole number of the six it offered, reads as it was (100 is M, 125 is XL, the rest exact sizes); L, a
 * decimal, and an exact size are kept and read back.
 */
void TestSettings::anInterfaceSizeKeptBeforeReadsAsItWasAndAPresetIsKept()
{
    for (const int kept : {100, 110, 125, 150, 175, 200}) {
        writeIni(QStringLiteral("GUI"), QStringLiteral("interfaceScale"), kept);
        Settings settings(messages);
        QCOMPARE(settings.getInterfaceScale(), double(kept));
    }
    for (const double chosen : {112.5, 135.0, 185.0}) {
        {
            Settings settings(messages);
            settings.setInterfaceScale(chosen);
            QCOMPARE(settings.getInterfaceScale(), chosen);
            settings.saveGlobal();
        }
        Settings settings(messages);
        QCOMPARE(settings.getInterfaceScale(), chosen);
    }
    // Out of the range, below M among it, or no number: the usual size.
    writeIni(QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 87.5);
    QCOMPARE(Settings(messages).getInterfaceScale(), 100.0);
    writeIni(QStringLiteral("GUI"), QStringLiteral("interfaceScale"), QStringLiteral("large"));
    QCOMPARE(Settings(messages).getInterfaceScale(), 100.0);
    writeIni(QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 260);
    QCOMPARE(Settings(messages).getInterfaceScale(), 100.0);
}

/** KHANDAQ (task 18, D11; docs/DESIGN-spaces.md F17): Block screenshots is off until turned on, and each profile
 * keeps its own. */
/**
 * KHANDAQ (task 16, stage 2b, part 2): the theme and black belong to the profile, as the mode
 * (design/DESIGN.md, "Themes on the clients"); a choice that reads as before tells nobody.
 */
void TestSettings::eachProfileKeepsAThemeOfItsOwn()
{
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("first"), true));
        QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("air"));
        QVERIFY(!settings.getBlackBackground());
        QSignalSpy palette(&settings, &Settings::appearancePaletteChanged);
        settings.setAppearanceTheme(QStringLiteral("sand"));
        QCOMPARE(palette.count(), 1);
        settings.setAppearanceTheme(QStringLiteral("sand"));
        QCOMPARE(palette.count(), 1);
        settings.setBlackBackground(true);
        QCOMPARE(palette.count(), 2);
        QCOMPARE(settings.getAppearanceBase(), QStringLiteral("sand"));
        QVERIFY(saveProfile(settings, QStringLiteral("first")));

        QVERIFY(openProfile(settings, QStringLiteral("second"), true));
        QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("air"));
        QVERIFY(!settings.getBlackBackground());
        settings.setAppearanceTheme(QStringLiteral("ink"));
        QVERIFY(saveProfile(settings, QStringLiteral("second")));
    }
    const QJsonObject first = storedAppearance(QStringLiteral("first"));
    QCOMPARE(first.value(QStringLiteral("theme")).toString(), QStringLiteral("sand"));
    QCOMPARE(first.value(QStringLiteral("black")), QJsonValue(true));
    const QJsonObject second = storedAppearance(QStringLiteral("second"));
    QCOMPARE(second.value(QStringLiteral("theme")).toString(), QStringLiteral("ink"));
    QVERIFY(!second.contains(QStringLiteral("black")));

    // The next start.
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("first"), false));
    QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("sand"));
    QVERIFY(settings.getBlackBackground());
    QVERIFY(openProfile(settings, QStringLiteral("second"), false));
    QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("ink"));
    QVERIFY(!settings.getBlackBackground());
}

/**
 * Restore default appearance: the document of a new profile, the keys a newer version wrote kept;
 * each part of the window that changed is told once.
 */
void TestSettings::restoreDefaultAppearanceIsWhatANewProfileHas()
{
    writePersonal(QStringLiteral("kept"), QStringLiteral("Appearance"), QStringLiteral("document"),
                  QStringLiteral("{\"format\": \"khandaq-appearance\", \"version\": 1, "
                                 "\"mode\": \"dark\", \"theme\": \"rose\", \"black\": true, "
                                 "\"custom\": {\"base\": \"ink\"}, \"density\": \"regular\", "
                                 "\"type\": {\"message\": 1.5, \"weight\": \"heavier\"}, "
                                 "\"chats\": {\"0A1B\": {\"kind\": \"solid\"}}, "
                                 "\"sound\": {\"set\": \"drops\"}}"));
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("kept"), false));
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::Dark);
    QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("rose"));
    QVERIFY(settings.getBlackBackground());
    QVERIFY(!settings.getCompactLayout());
    QCOMPARE(settings.getMessageText().messageSize, 1.5);
    QSignalSpy palette(&settings, &Settings::appearancePaletteChanged);
    QSignalSpy mode(&settings, &Settings::themeModeChanged);
    QSignalSpy text(&settings, &Settings::messageTextChanged);
    QSignalSpy list(&settings, &Settings::compactLayoutChanged);
    settings.restoreDefaultAppearance();
    QCOMPARE(palette.count(), 1);
    QCOMPARE(mode.count(), 1);
    QCOMPARE(text.count(), 1);
    QCOMPARE(list.count(), 1);
    QCOMPARE(settings.getThemeMode(), Settings::ThemeMode::System);
    QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("air"));
    QVERIFY(!settings.getBlackBackground());
    QVERIFY(settings.getCompactLayout());
    QVERIFY(settings.getMessageText() == AppearanceDocument::Text());
    // Again: nothing changes, nobody is told.
    settings.restoreDefaultAppearance();
    QCOMPARE(palette.count() + mode.count() + text.count() + list.count(), 4);
    QVERIFY(saveProfile(settings, QStringLiteral("kept")));
    const QJsonObject stored = storedAppearance(QStringLiteral("kept"));
    for (const char* const gone : {"theme", "black", "custom", "type", "chats", "background"}) {
        QVERIFY2(!stored.contains(QLatin1String(gone)), gone);
    }
    QCOMPARE(stored.value(QStringLiteral("mode")).toString(), QStringLiteral("system"));
    QCOMPARE(stored.value(QStringLiteral("density")).toString(), QStringLiteral("compact"));
    const QJsonObject sound = stored.value(QStringLiteral("sound")).toObject();
    QCOMPARE(sound.value(QStringLiteral("set")).toString(), QStringLiteral("drops"));

    // A profile made now holds the same, the key of a newer version aside.
    QVERIFY(openProfile(settings, QStringLiteral("new"), true));
    QVERIFY(saveProfile(settings, QStringLiteral("new")));
    QJsonObject made = storedAppearance(QStringLiteral("new"));
    made.insert(QStringLiteral("sound"), stored.value(QStringLiteral("sound")));
    QCOMPARE(stored, made);
}

/**
 * The screens before Air (Style, palette.ini) take their colours from the palette in force, so a
 * theme reaches them too.
 */
void TestSettings::theOldScreensTakeThePaletteInForce()
{
    using Palette = Style::ColorPalette;
    using AirTokens::Color;
    Settings settings(messages);
    AirStyle& air = AirStyle::instance();
    const std::pair<Palette, Color> pairs[] = {
        {Palette::TransferGood, Color::Live},     {Palette::MainText, Color::Ink},
        {Palette::GroundBase, Color::Surface},    {Palette::GroundExtra, Color::Ink3},
        {Palette::ThemeLight, Color::Selected},   {Palette::ThemeMedium, Color::Sunken},
        {Palette::SelectText, Color::Selected},   {Palette::TransferMiddle, Color::LineStrong}};
    for (const AirTokens::Theme theme : {AirTokens::Theme::Rose, AirTokens::Theme::Air}) {
        air.setPalette(theme, false);
        Style style;
        style.setThemeColor(settings, 0);
        for (const auto& pair : pairs) {
            QCOMPARE(style.getColor(pair.first).name(), air.color(pair.second).name());
        }
    }
    // Rose is not Air there: the text and the selection of the old screens moved with it.
    for (const Color role : {Color::Ink, Color::Selected, Color::Sunken}) {
        QVERIFY(AirStyle::paletteColor(AirTokens::Theme::Rose, false, false, role)
                != AirStyle::paletteColor(AirTokens::Theme::Air, false, false, role));
    }
}

/**
 * KHANDAQ (task 16, stage 2b, part 3): while the theme is "custom", the palette in force is the
 * person's colours derived over their base on the side in force, the vectors "custom" within their
 * tolerance; Apply in Your colours writes the document of the contract, kept with the profile;
 * another theme draws its own and keeps the colours.
 */
void TestSettings::aPersonsColoursAreInForceWhileTheyAreTheTheme()
{
    QFile file(QString::fromUtf8(KHANDAQ_THEME_VECTORS));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QJsonObject vectors = QJsonDocument::fromJson(file.readAll()).object();
    const QJsonArray cases = vectors.value(QStringLiteral("custom")).toArray();
    const int tolerance = vectors.value(QStringLiteral("tolerance")).toInt(-1);
    QCOMPARE(tolerance, 1);
    QVERIFY(cases.size() >= 12);
    AppearanceDocument::Colours kept;
    {
        // One Settings at a time: they share the thread of the settings.
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("colours"), true));
        Style style;
        AirStyle& air = AirStyle::instance();
        air.follow(settings, style, nullptr);
        QSignalSpy palette(&settings, &Settings::appearancePaletteChanged);
        int before = 0;
        for (const QJsonValue& value : cases) {
            const QJsonObject item = value.toObject();
            const QString variant = item.value(QStringLiteral("variant")).toString();
            settings.setThemeMode(variant == QStringLiteral("light") ? Settings::ThemeMode::Light
                                                                     : Settings::ThemeMode::Dark);
            settings.setBlackBackground(variant == QStringLiteral("black"));
            before = palette.count();
            AppearanceDocument::Colours colours;
            colours.base = item.value(QStringLiteral("base")).toString();
            const QJsonObject seeds = item.value(QStringLiteral("custom")).toObject();
            for (auto seed = seeds.constBegin(); seed != seeds.constEnd(); ++seed) {
                colours.light.insert(seed.key(), seed.value().toString());
                colours.dark.insert(seed.key(), seed.value().toString());
            }
            settings.applyAppearanceColours(colours);
            settings.applyAppearanceColours(colours);
            const QByteArray what =
                QJsonDocument(item.value(QStringLiteral("custom")).toObject()).toJson(QJsonDocument::Compact)
                + ' ' + colours.base.toUtf8() + ' ' + variant.toUtf8();
            // Told once: the same colours again change nothing.
            QVERIFY2(palette.count() == before + 1, what.constData());
            QCOMPARE(settings.getAppearanceTheme(), QStringLiteral("custom"));
            QVERIFY2(settings.getAppearanceColours() == colours, what.constData());
            QVERIFY2(air.paletteCustom(), what.constData());
            QCOMPARE(air.paletteTheme(), AirStyle::themeOf(colours.base));
            const QJsonObject expected = item.value(QStringLiteral("palette")).toObject();
            QCOMPARE(expected.size(), AirTokens::colorCount);
            for (int index = 0; index < AirTokens::colorCount; ++index) {
                const QString name = QLatin1String(AirTokens::colorNames[index]);
                const QColor want(expected.value(name).toString().left(7));
                const QColor got = air.color(static_cast<AirTokens::Color>(index));
                const bool near = std::abs(got.red() - want.red()) <= tolerance
                                  && std::abs(got.green() - want.green()) <= tolerance
                                  && std::abs(got.blue() - want.blue()) <= tolerance;
                QVERIFY2(near, qPrintable(QString::fromUtf8(what) + QLatin1Char(' ') + name
                                          + QLatin1Char(' ') + got.name() + QStringLiteral(" not ")
                                          + want.name()));
            }
        }
        // The document of the contract: both sides, no seed at the top, the base.
        QVERIFY(saveProfile(settings, QStringLiteral("colours")));
        const QJsonObject stored = storedAppearance(QStringLiteral("colours"));
        QCOMPARE(stored.value(QStringLiteral("theme")).toString(), QStringLiteral("custom"));
        const QJsonObject custom = stored.value(QStringLiteral("custom")).toObject();
        QCOMPARE(custom.value(QStringLiteral("base")).toString(), QStringLiteral("emerald"));
        QCOMPARE(custom.value(QStringLiteral("light")).toObject().value(QStringLiteral("accent")).toString(),
                 QStringLiteral("#6a4c93"));
        QCOMPARE(custom.value(QStringLiteral("dark")).toObject().value(QStringLiteral("bubble-own")).toString(),
                 QStringLiteral("#e8def8"));
        QVERIFY(!custom.contains(QStringLiteral("accent")));

        // Another theme draws its own palette; the colours stay for Your colours.
        kept = settings.getAppearanceColours();
        settings.setThemeMode(Settings::ThemeMode::Light);
        settings.setBlackBackground(false);
        settings.setAppearanceTheme(QStringLiteral("sand"));
        QVERIFY(!air.paletteCustom());
        QCOMPARE(air.paletteTheme(), AirTokens::Theme::Sand);
        QCOMPARE(air.color(AirTokens::Color::BubbleOwn),
                 AirStyle::paletteColor(AirTokens::Theme::Sand, false, false,
                                        AirTokens::Color::BubbleOwn));
        QVERIFY(settings.getAppearanceColours() == kept);
        QVERIFY(saveProfile(settings, QStringLiteral("colours")));
        settings.setThemeMode(Settings::ThemeMode::System);
    }
    AirStyle::instance().setPalette(AirTokens::Theme::Air, false);
    // The next start finds them.
    Settings again(messages);
    QVERIFY(openProfile(again, QStringLiteral("colours"), false));
    QVERIFY(again.getAppearanceColours() == kept);
    QCOMPARE(again.getAppearanceTheme(), QStringLiteral("sand"));
}

void TestSettings::blockScreenshotsIsOffAndKeptWithEachProfile()
{
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("screens"), true));
    QVERIFY(!settings.getBlockScreenshots());
    QSignalSpy changed(&settings, &Settings::blockScreenshotsChanged);
    settings.setBlockScreenshots(true);
    settings.setBlockScreenshots(true);
    QCOMPARE(changed.count(), 1);
    QVERIFY(saveProfile(settings, QStringLiteral("screens")));

    QVERIFY(openProfile(settings, QStringLiteral("other"), true));
    QVERIFY(!settings.getBlockScreenshots());
    QVERIFY(openProfile(settings, QStringLiteral("screens"), false));
    QVERIFY(settings.getBlockScreenshots());
}

/**
 * KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 13.1): the auto-lock interval is 1 minute until the person picks
 * another of the list, and each profile keeps its own; a value off the list is not taken.
 */
void TestSettings::theLockIntervalIsAMinuteAndKeptWithEachProfile()
{
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("interval"), true));
    QCOMPARE(settings.getLockInterval(), 60);
    QSignalSpy changed(&settings, &Settings::lockIntervalChanged);
    settings.setLockInterval(45);
    QCOMPARE(settings.getLockInterval(), 60);
    settings.setLockInterval(900);
    settings.setLockInterval(900);
    QCOMPARE(changed.count(), 1);
    QCOMPARE(settings.getLockInterval(), 900);
    settings.setLockInterval(0);
    QCOMPARE(settings.getLockInterval(), 0);
    QVERIFY(saveProfile(settings, QStringLiteral("interval")));

    QVERIFY(openProfile(settings, QStringLiteral("another"), true));
    QCOMPARE(settings.getLockInterval(), 60);
    QVERIFY(openProfile(settings, QStringLiteral("interval"), false));
    QCOMPARE(settings.getLockInterval(), 0);
}

/** KHANDAQ (task 18, D3; docs/DESIGN-spaces.md 6): erasing after ten wrong tries is off, and one for the computer. */
void TestSettings::erasingAfterTenWrongTriesIsForTheComputer()
{
    {
        Settings settings(messages);
        QVERIFY(!settings.getLockErase());
        QSignalSpy changed(&settings, &Settings::lockEraseChanged);
        settings.setLockErase(true);
        settings.setLockErase(true);
        QCOMPARE(changed.count(), 1);
        QVERIFY(openProfile(settings, QStringLiteral("erasing"), true));
        settings.saveGlobal();
    }
    Settings settings(messages);
    QVERIFY(settings.getLockErase());
    QVERIFY(openProfile(settings, QStringLiteral("not-erasing"), true));
    QVERIFY(settings.getLockErase());
    settings.setLockErase(false);
    settings.saveGlobal();
}

/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 9.2): a profile without a notification level takes the one Hide
 * message text maps to, and with it on keeps the system notification nameless until a level is picked; each profile
 * keeps its own level, and a number of no level is Normal.
 */
void TestSettings::aProfileWithoutALevelTakesTheOneOfHideMessageText()
{
    using Air::Notify::Level;
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("shown"), true));
        QCOMPARE(settings.getNotifyLevel(), Level::Normal);
        QVERIFY(!settings.getNotifyNameless());
    }
    writeIni(QStringLiteral("General"), QStringLiteral("notifyHide"), true);
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("hidden"), true));
    QCOMPARE(settings.getNotifyLevel(), Level::NoText);
    QVERIFY(settings.getNotifyNameless());
    QVERIFY(saveProfile(settings, QStringLiteral("hidden")));
    QVERIFY(openProfile(settings, QStringLiteral("hidden"), false));
    QVERIFY(settings.getNotifyNameless());

    // Picking a level, the same one too, ends the nameless notification, once.
    QSignalSpy changed(&settings, &Settings::notifyLevelChanged);
    settings.setNotifyLevel(Level::NoText);
    settings.setNotifyLevel(Level::NoText);
    QCOMPARE(changed.count(), 1);
    QVERIFY(!settings.getNotifyNameless());
    settings.setNotifyLevel(Level::NoSender);
    QCOMPARE(changed.count(), 2);
    QVERIFY(saveProfile(settings, QStringLiteral("hidden")));

    QVERIFY(openProfile(settings, QStringLiteral("another"), true));
    QCOMPARE(settings.getNotifyLevel(), Level::NoText);
    QVERIFY(settings.getNotifyNameless());
    QVERIFY(openProfile(settings, QStringLiteral("hidden"), false));
    QCOMPARE(settings.getNotifyLevel(), Level::NoSender);
    QVERIFY(!settings.getNotifyNameless());

    // An older build still reads Hide message text from the computer's file. The file is written on the thread of
    // Settings, which sync waits for.
    settings.saveGlobal();
    settings.sync();
    QCOMPARE(QSettings(iniPath(), QSettings::IniFormat).value(QStringLiteral("General/notifyHide")).toBool(), true);

    writePersonal(QStringLiteral("broken"), QStringLiteral("Notifications"), QStringLiteral("notifyLevel"), 9);
    QVERIFY(openProfile(settings, QStringLiteral("broken"), false));
    QCOMPARE(settings.getNotifyLevel(), Level::Normal);
    QVERIFY(!settings.getNotifyNameless());
}

/**
 * KHANDAQ (GRP-08, 10.12.2026): Only when someone mentions you is kept with each profile, as on
 * the phones. A profile that has none yet takes what khandaq.ini held for every profile before,
 * which stays there as it was for the others; a new profile starts with it off.
 */
void TestSettings::onlyWhenSomeoneMentionsYouIsEachProfiles()
{
    writeIni(QStringLiteral("GUI"), QStringLiteral("groupAlwaysNotify"), false);
    {
        Settings settings(messages);
        QVERIFY(openProfile(settings, QStringLiteral("old"), false));
        QVERIFY(!settings.getGroupAlwaysNotify());
        settings.setGroupAlwaysNotify(true);
        QVERIFY(saveProfile(settings, QStringLiteral("old")));
        settings.saveGlobal();
    }
    QCOMPARE(storedPersonal(QStringLiteral("old"), QStringLiteral("Notifications"),
                            QStringLiteral("groupMentionsOnly"))
                 .toBool(),
             false);
    {
        const QSettings ini(iniPath(), QSettings::IniFormat);
        QCOMPARE(ini.value(QStringLiteral("GUI/groupAlwaysNotify")).toBool(), false);
    }
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("other"), false));
    QVERIFY(!settings.getGroupAlwaysNotify());
    QVERIFY(openProfile(settings, QStringLiteral("old"), false));
    QVERIFY(settings.getGroupAlwaysNotify());
    QVERIFY(openProfile(settings, QStringLiteral("new"), true));
    QVERIFY(settings.getGroupAlwaysNotify());
    settings.setGroupAlwaysNotify(false);
    QVERIFY(saveProfile(settings, QStringLiteral("new")));
    QVERIFY(openProfile(settings, QStringLiteral("old"), false));
    QVERIFY(settings.getGroupAlwaysNotify());
    QVERIFY(openProfile(settings, QStringLiteral("new"), false));
    QVERIFY(!settings.getGroupAlwaysNotify());
}

/**
 * KHANDAQ (GRP-09, 10.12.2026): the members a profile hid before (Privacy/blackList, which
 * dropped what they sent) stay hidden in its own list, cleaned; the old list is not written again.
 */
void TestSettings::theMembersHiddenBeforeStayHidden()
{
    const QString first = QString(64, QLatin1Char('a'));
    const QString second = QString(64, QLatin1Char('B'));
    writePersonal(QStringLiteral("old"), QStringLiteral("Privacy"), QStringLiteral("blackList"),
                  QStringLiteral(" ") + first + QStringLiteral("\n\n") + second);
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("old"), false));
    QCOMPARE(settings.getHiddenMembers(), (QStringList{first.toUpper(), second}));
    QSignalSpy changed(&settings, &Settings::hiddenMembersChanged);
    settings.setHiddenMembers({second, second.toLower()});
    QCOMPARE(changed.count(), 1);
    QCOMPARE(settings.getHiddenMembers(), QStringList{second});
    QVERIFY(saveProfile(settings, QStringLiteral("old")));
    QVERIFY(!storedPersonal(QStringLiteral("old"), QStringLiteral("Privacy"),
                            QStringLiteral("blackList"))
                 .isValid());
    QVERIFY(openProfile(settings, QStringLiteral("other"), true));
    QVERIFY(settings.getHiddenMembers().isEmpty());
    QVERIFY(openProfile(settings, QStringLiteral("old"), false));
    QCOMPARE(settings.getHiddenMembers(), QStringList{second});
    // Shown again, none: the old list does not come back.
    settings.setHiddenMembers({});
    QVERIFY(saveProfile(settings, QStringLiteral("old")));
    QVERIFY(openProfile(settings, QStringLiteral("old"), false));
    QVERIFY(settings.getHiddenMembers().isEmpty());
}

/** KHANDAQ (NOT-03, docs/WAKE.md section 2): the address of a contact's phone. */
/**
 * KHANDAQ (NET-02, docs/NETWORK.md rule 47): -P with a port out of range was said and taken anyway, and a port 0
 * kept that way sent Tox past the proxy. Now Khandaq refuses to start with it, as with an address no proxy can be at.
 */
void TestSettings::aProxyOnTheCommandLineThatCannotBeUsedIsRefused()
{
    const auto verified = [](const QString& proxy) {
        QCommandLineParser parser;
        parser.addOption(QCommandLineOption(QStringList() << QStringLiteral("I") << QStringLiteral("IPv6"),
                                            QString(), QStringLiteral("on/off")));
        parser.addOption(QCommandLineOption(QStringList() << QStringLiteral("U") << QStringLiteral("UDP"),
                                            QString(), QStringLiteral("on/off")));
        parser.addOption(QCommandLineOption(QStringList() << QStringLiteral("L") << QStringLiteral("LAN"),
                                            QString(), QStringLiteral("on/off")));
        parser.addOption(QCommandLineOption(QStringList() << QStringLiteral("P") << QStringLiteral("proxy"),
                                            QString(), QStringLiteral("proxy")));
        if (!parser.parse({QStringLiteral("khandaq"), QStringLiteral("-P"), proxy})) {
            return false;
        }
        return Settings::verifyProxySettings(parser);
    };
    QVERIFY(verified(QStringLiteral("socks5:127.0.0.1:9050")));
    QVERIFY(verified(QStringLiteral("http:proxy.example:3128")));
    QVERIFY(verified(QStringLiteral("none")));
    QVERIFY(!verified(QStringLiteral("socks5:127.0.0.1:0")));
    QVERIFY(!verified(QStringLiteral("socks5:127.0.0.1:65536")));
    // Out of range by more than one turn of 16 bits: as a port, 70000 would wrap to 4464.
    QVERIFY(!verified(QStringLiteral("socks5:127.0.0.1:70000")));
    QVERIFY(!verified(QStringLiteral("http:proxy.example:port")));
    QVERIFY(!verified(QStringLiteral("socks5::9050")));
    QVERIFY(!verified(QStringLiteral("socks5:0.0.0.0:9050")));
    QVERIFY(!verified(QStringLiteral("socks5:224.0.0.1:9050")));
}

void TestSettings::theAddressOfAPhoneIsKeptWithTheContactAndGoesWithIt()
{
    const ToxPk bilal(QString(64, QLatin1Char('B')));
    const ToxPk yusuf(QString(64, QLatin1Char('C')));
    const QString route = QStringLiteral("https://push.khandaq.org/wake?r=0123456789abcdef0123456789abcdef");
    const qint64 day = 24LL * 60 * 60 * 1000;
    const qint64 now = 1765700000000;
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("wakes"), true));
    QVERIFY(settings.getFriendWakeAddress(bilal).url.isEmpty());
    QVERIFY(settings.setFriendWakeAddress(bilal, route, now));
    // The same address again the same day writes nothing; a day later its time is written.
    QVERIFY(!settings.setFriendWakeAddress(bilal, route, now + 1000));
    QCOMPARE(settings.getFriendWakeAddress(bilal).receivedMs, now);
    QVERIFY(settings.setFriendWakeAddress(bilal, route, now + day));
    QCOMPARE(settings.getFriendWakeAddress(bilal).receivedMs, now + day);
    // Dead once; a new packet of the same address brings it back.
    QVERIFY(settings.setFriendWakeAddressDead(bilal));
    QVERIFY(!settings.setFriendWakeAddressDead(bilal));
    QVERIFY(!settings.setFriendWakeAddressDead(yusuf));
    QVERIFY(settings.getFriendWakeAddress(bilal).dead);
    QVERIFY(saveProfile(settings, QStringLiteral("wakes")));
    QVERIFY(openProfile(settings, QStringLiteral("other"), true));
    QVERIFY(settings.getFriendWakeAddress(bilal).url.isEmpty());
    QVERIFY(openProfile(settings, QStringLiteral("wakes"), false));
    Settings::WakeAddress kept = settings.getFriendWakeAddress(bilal);
    QCOMPARE(kept.url, route);
    QCOMPARE(kept.receivedMs, now + day);
    QVERIFY(kept.dead);
    QVERIFY(settings.setFriendWakeAddress(bilal, route, now + day + 1000));
    QVERIFY(!settings.getFriendWakeAddress(bilal).dead);
    // Dropped, it is gone; the contact gone, it goes with them.
    settings.setFriendWakeAddress(yusuf, route, now);
    QVERIFY(settings.dropFriendWakeAddress(yusuf));
    QVERIFY(!settings.dropFriendWakeAddress(yusuf));
    QVERIFY(settings.getFriendWakeAddress(yusuf).url.isEmpty());
    settings.removeFriendSettings(bilal);
    QVERIFY(settings.getFriendWakeAddress(bilal).url.isEmpty());
    QVERIFY(saveProfile(settings, QStringLiteral("wakes")));
    QVERIFY(openProfile(settings, QStringLiteral("wakes"), false));
    QVERIFY(settings.getFriendWakeAddress(bilal).url.isEmpty());
}

void TestSettings::theKeyOfAPhonesPreviewsAndItsGroupsAreKeptWithTheContactAndGoWithIt()
{
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): what the contact's phone gave the previews of its wakes (190/01, 02, 03).
    const ToxPk bilal(QString(64, QLatin1Char('B')));
    const QByteArray key = QByteArray::fromHex("76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75");
    const QByteArray other = QByteArray::fromHex("9f033743ff83e9574563245fe61fac74");
    const QVector<QByteArray> hashes{other, QByteArray(16, '\x01')};
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("previews"), true));
    QVERIFY(settings.getFriendPushPreviewKey(bilal).isEmpty());
    QVERIFY(!settings.setFriendPushPreviewKey(bilal, key.left(31)));
    QVERIFY(settings.setFriendPushPreviewKey(bilal, key));
    // The same key again, as their phone sends it each time it comes online, writes nothing.
    QVERIFY(!settings.setFriendPushPreviewKey(bilal, key));
    QVERIFY(settings.setFriendGroupPresence(bilal, hashes));
    QVERIFY(!settings.setFriendGroupPresence(bilal, hashes));
    QVERIFY(settings.setFriendGroupWake(bilal, {other}));
    QVERIFY(saveProfile(settings, QStringLiteral("previews")));
    QVERIFY(openProfile(settings, QStringLiteral("other"), true));
    QVERIFY(settings.getFriendPushPreviewKey(bilal).isEmpty());
    QVERIFY(openProfile(settings, QStringLiteral("previews"), false));
    QCOMPARE(settings.getFriendPushPreviewKey(bilal), key);
    QCOMPARE(settings.getFriendGroupPresence(bilal), hashes);
    QCOMPARE(settings.getFriendGroupWake(bilal), QVector<QByteArray>{other});
    // An empty set replaces the one kept.
    QVERIFY(settings.setFriendGroupWake(bilal, {}));
    QVERIFY(settings.getFriendGroupWake(bilal).isEmpty());
    // The contact gone, all of it goes with them.
    settings.removeFriendSettings(bilal);
    QVERIFY(settings.getFriendPushPreviewKey(bilal).isEmpty());
    QVERIFY(settings.getFriendGroupPresence(bilal).isEmpty());
    QVERIFY(saveProfile(settings, QStringLiteral("previews")));
    QVERIFY(openProfile(settings, QStringLiteral("previews"), false));
    QVERIFY(settings.getFriendPushPreviewKey(bilal).isEmpty());
    QVERIFY(settings.getFriendGroupPresence(bilal).isEmpty());
}

void TestSettings::aPhonesPacketIsTakenForAFriendOnlyNeverForAMemberOrOneRemoved()
{
    // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md): a packet 190 writes into the profile for a friend of the friend list
    // only. A member of one of our groups who is no friend keeps nothing and changes nothing of a friend's entry; a
    // packet of a friend that comes after they were removed brings back nothing of what went with them.
    const ToxPk bilal(QString(64, QLatin1Char('B')));
    const ToxPk member(QString(64, QLatin1Char('C')));
    const QByteArray key = QByteArray::fromHex("76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75");
    const QByteArray hash = QByteArray::fromHex("9f033743ff83e9574563245fe61fac74");
    const QByteArray keyPacket = QByteArray::fromHex("BE0101") + key;
    const QByteArray wakePacket = QByteArray::fromHex("BE030101") + hash;
    Settings settings(messages);
    QVERIFY(openProfile(settings, QStringLiteral("friends only"), true));
    FriendList friends;
    Friend* const added = friends.addFriend(7, bilal, settings);
    QVERIFY(friends.takePushPreviewPacket(bilal, keyPacket, settings));
    QVERIFY(friends.takePushPreviewPacket(bilal, wakePacket, settings));
    // The same packet again writes nothing.
    QVERIFY(!friends.takePushPreviewPacket(bilal, keyPacket, settings));

    // The member: no packet of theirs is taken, a key of their own, their groups, or Bilal's key.
    const QVector<QByteArray> ofTheMember{QByteArray::fromHex("BE0101") + QByteArray(32, '\x42'),
                                          QByteArray::fromHex("BE020101") + hash, wakePacket, keyPacket};
    for (const QByteArray& packet : ofTheMember) {
        QVERIFY(!friends.takePushPreviewPacket(member, packet, settings));
    }
    QVERIFY(settings.getFriendPushPreviewKey(member).isEmpty());
    QVERIFY(settings.getFriendGroupPresence(member).isEmpty());
    QVERIFY(settings.getFriendGroupWake(member).isEmpty());
    QCOMPARE(settings.getFriendPushPreviewKey(bilal), key);
    QVERIFY(settings.getFriendGroupPresence(bilal).isEmpty());
    QCOMPARE(settings.getFriendGroupWake(bilal), QVector<QByteArray>{hash});
    QVERIFY(saveProfile(settings, QStringLiteral("friends only")));
    QVERIFY(openProfile(settings, QStringLiteral("friends only"), false));
    QVERIFY(settings.getFriendPushPreviewKey(member).isEmpty());
    QVERIFY(settings.getFriendGroupWake(member).isEmpty());
    QCOMPARE(settings.getFriendPushPreviewKey(bilal), key);
    QCOMPARE(settings.getFriendGroupWake(bilal), QVector<QByteArray>{hash});

    // Bilal removed: his packets that come after write nothing back.
    friends.removeFriend(bilal, settings);
    delete added;
    QVERIFY(!friends.takePushPreviewPacket(bilal, keyPacket, settings));
    QVERIFY(!friends.takePushPreviewPacket(bilal, wakePacket, settings));
    QVERIFY(settings.getFriendPushPreviewKey(bilal).isEmpty());
    QVERIFY(settings.getFriendGroupWake(bilal).isEmpty());
}

int main(int argc, char* argv[])
{
    // Fonts need a platform, not a screen: the tests run without a display.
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
    TestSettings test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "settings_test.moc"
