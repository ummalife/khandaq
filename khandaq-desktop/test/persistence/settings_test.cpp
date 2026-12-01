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

#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/persistence/settingsserializer.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QSettings>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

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
    void theSoundSetIsDropsUntilChosen();
    void anUnknownSoundSetIsKept();
    void pinnedChatsAreKeptWithTheProfile();
    void theSpeedOfNotesIsKeptAndAnUnknownOneIsTheNormal();

private:
    QString iniPath() const;
    void writeIni(const QString& group, const QString& key, const QVariant& value) const;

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
    QFile::remove(iniPath());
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
