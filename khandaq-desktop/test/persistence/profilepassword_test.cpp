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

#include "src/core/core.h"
#include "src/core/toxencrypt.h"
#include "src/model/air/airstart.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/persistence/settingsserializer.h"
#include "src/video/camerasource.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QBuffer>
#include <QDir>
#include <QFile>
#include <QImage>
#include <QSemaphore>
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

const QString firstPassword = QStringLiteral("first password 1");
const QString secondPassword = QStringLiteral("second password 2");
const QStringList pins{QStringLiteral("c:0A1B"), QStringLiteral("f:2C3D")};
} // namespace

/**
 * KHANDAQ (task 18, X3): a profile's password removed or changed while it is open. Its personal settings, saved by
 * the settings thread maybe after the change, open at the next start with what that start asks for, and its avatars
 * stay. The profile is made in the home folder of the test, which goes with it.
 */
class TestProfilePassword : public QObject
{
    Q_OBJECT
public:
    explicit TestProfilePassword(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void init();
    void cleanup();
    void removingThePasswordLeavesSettingsThatOpenWithout();
    void aSaveQueuedBeforeAChangeOpensWithTheNewPassword();
    void avatarsOutliveAChangeAndARemoval();

private:
    QString iniPath(const QString& name) const;
    QByteArray readIni(const QString& name) const;
    QStringList pinsIn(const QString& name, const ToxEncrypt* key) const;
    Profile* makeProfile(const QString& name, const QString& password);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<CameraSource> camera;
    Profile* profile = nullptr;
};

void TestProfilePassword::initTestCase()
{
    // A profile is made where the settings of the Khandaq of this computer are: the test runs only when that folder
    // lies in the home of the test, so that no real profile is ever touched.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        // KHANDAQ (13.12.2026): on Windows the settings are in the AppData of the user who runs the test (Paths: its
        // home location), which no home of a test can hold: skipped there, with its reason, rather than failed.
#ifdef Q_OS_WIN
        QSKIP("On Windows the settings are in the user's own AppData, which a home of the test cannot hold");
#endif
        QFAIL(qPrintable(QStringLiteral("The settings would not stay in the test's home: ") + folder));
    }
    QVERIFY(QDir().mkpath(folder));
}

void TestProfilePassword::init()
{
    settings.reset(new Settings(messages));
    camera.reset(new CameraSource(*settings));
}

void TestProfilePassword::cleanup()
{
    delete profile;
    profile = nullptr;
    camera.reset();
    settings.reset();
}

QString TestProfilePassword::iniPath(const QString& name) const
{
    return settings->getPaths().getSettingsDirPath() + name + QStringLiteral(".ini");
}

QByteArray TestProfilePassword::readIni(const QString& name) const
{
    QFile file(iniPath(name));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return file.readAll();
}

QStringList TestProfilePassword::pinsIn(const QString& name, const ToxEncrypt* key) const
{
    SettingsSerializer ini(iniPath(name), key);
    ini.load();
    ini.beginGroup(QStringLiteral("GUI"));
    QStringList found = ini.value(QStringLiteral("pinnedChats")).toString().split(QLatin1Char('\n'));
    ini.endGroup();
    found.removeAll(QString());
    return found;
}

Profile* TestProfilePassword::makeProfile(const QString& name, const QString& password)
{
    Air::OpenFailure failure;
    Profile* made = Profile::createProfile(name, password, *settings, nullptr, *camera, messages, &failure);
    return made;
}

void TestProfilePassword::removingThePasswordLeavesSettingsThatOpenWithout()
{
    const QString name = QStringLiteral("khandaq-test-password-removed");
    profile = makeProfile(name, firstPassword);
    QVERIFY(profile);
    QVERIFY(profile->isEncrypted());
    settings->setPinnedChats(pins);
    settings->savePersonal();
    settings->sync();
    QVERIFY(ToxEncrypt::isEncrypted(readIni(name)));

    QVERIFY(profile->setPassword(QString()).isEmpty());
    QVERIFY(!profile->isEncrypted());
    QVERIFY(profile->getPasskey() == nullptr);
    settings->sync();

    // The next start, without a password, reads them.
    const QByteArray ini = readIni(name);
    QVERIFY(!ini.isEmpty());
    QVERIFY2(!ToxEncrypt::isEncrypted(ini), "the settings stay encrypted with the password that was removed");
    QCOMPARE(pinsIn(name, nullptr), pins);

    // And whatever is saved after it.
    settings->setPinnedChats({pins.first()});
    settings->savePersonal();
    settings->sync();
    QVERIFY(!ToxEncrypt::isEncrypted(readIni(name)));
    QCOMPARE(pinsIn(name, nullptr), QStringList{pins.first()});
}

void TestProfilePassword::aSaveQueuedBeforeAChangeOpensWithTheNewPassword()
{
    const QString name = QStringLiteral("khandaq-test-password-changed");
    profile = makeProfile(name, firstPassword);
    QVERIFY(profile);

    // The settings thread is held, so the save below waits there while the password changes.
    QSemaphore held;
    QSemaphore release;
    QMetaObject::invokeMethod(settings.get(), [&held, &release] {
        held.release();
        release.tryAcquire(1, 30000);
    });
    QVERIFY(held.tryAcquire(1, 30000));
    settings->setPinnedChats(pins);
    settings->savePersonal();
    QVERIFY(profile->setPassword(secondPassword).isEmpty());
    release.release();
    settings->sync();

    const QByteArray ini = readIni(name);
    QVERIFY(ToxEncrypt::isEncrypted(ini));
    const std::unique_ptr<ToxEncrypt> second = ToxEncrypt::makeToxEncrypt(secondPassword, ini);
    QVERIFY(second);
    QVERIFY2(!second->decrypt(ini).isEmpty(), "the settings do not open with the new password");
    QCOMPARE(pinsIn(name, second.get()), pins);
}

void TestProfilePassword::avatarsOutliveAChangeAndARemoval()
{
    const QString name = QStringLiteral("khandaq-test-password-avatar");
    profile = makeProfile(name, firstPassword);
    QVERIFY(profile);

    QImage image(8, 8, QImage::Format_RGB32);
    image.fill(Qt::darkGreen);
    QByteArray png;
    QBuffer buffer(&png);
    QVERIFY(buffer.open(QIODevice::WriteOnly));
    QVERIFY(image.save(&buffer, "PNG"));
    const ToxPk self = profile->getCore().getSelfPublicKey();
    profile->setAvatar(png);
    QCOMPARE(profile->loadAvatarData(self), png);

    QVERIFY(profile->setPassword(secondPassword).isEmpty());
    QCOMPARE(profile->loadAvatarData(self), png);

    const QString avatars = settings->getPaths().getSettingsDirPath() + QStringLiteral("avatars/");
    const QStringList encryptedCopies = QDir(avatars).entryList({QStringLiteral("*.png")}, QDir::Files);
    QVERIFY(profile->setPassword(QString()).isEmpty());
    QCOMPARE(profile->loadAvatarData(self), png);
    // Nothing is left under the name of the encrypted copy.
    for (const QString& file : encryptedCopies) {
        QVERIFY2(file == self.toString() + QStringLiteral(".png") || !QFile::exists(avatars + file),
                 qPrintable(file));
    }

    QVERIFY(profile->setPassword(firstPassword).isEmpty());
    QCOMPARE(profile->loadAvatarData(self), png);
    QVERIFY(!QFile::exists(avatars + self.toString() + QStringLiteral(".png")));
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The profile and its settings go to a home of the test's own (CFFIXED_USER_HOME for the folders macOS gives).
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestProfilePassword test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "profilepassword_test.moc"
