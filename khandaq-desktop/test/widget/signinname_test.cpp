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

// KHANDAQ (05.12.2026): what a screen reader hears as sign-in comes is the profile's name, then what the page says of
// it, as on Android and iOS (design/DESIGN.md, First launch, sign-in and PIN): the accessible name of the window, the
// name between FSI and PDI (CNT-09). It heard the window's title, the name of the app, whichever profile was shown.

#include "src/core/toxencrypt.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/loginscreen.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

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

const QString locked = QStringLiteral("khandaq-test-signin-locked");
const QString plain = QStringLiteral("khandaq-test-signin-plain");
} // namespace

class TestSignInName : public QObject
{
    Q_OBJECT
public:
    explicit TestSignInName(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void cleanupTestCase();
    void thePageOfAProfileWithAPasswordSaysItsNameAndToEnterIt();
    void thePageOfAProfileWithoutAPasswordSaysThatItOpensWithoutOne();

private:
    QString toxPath(const QString& name) const;
    void writeProfile(const QString& name, bool withPassword);

    const QString home;
    QuietMessages messages;
};

void TestSignInName::initTestCase()
{
    // The profiles are made where the settings of the Khandaq of this computer are: the test runs only when that
    // folder lies in the home of the test, so that no real profile is ever touched.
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
    writeProfile(locked, true);
    writeProfile(plain, false);
}

void TestSignInName::cleanupTestCase()
{
    QFile::remove(toxPath(locked));
    QFile::remove(toxPath(plain));
}

QString TestSignInName::toxPath(const QString& name) const
{
    return QDir::cleanPath(Paths().getSettingsDirPath()) + QLatin1Char('/') + name + QStringLiteral(".tox");
}

void TestSignInName::writeProfile(const QString& name, bool withPassword)
{
    // The sign-in screen reads no more of a profile than its file: its name, and whether it has a password.
    const QByteArray save("a saved profile of the test");
    const QByteArray bytes =
        withPassword ? ToxEncrypt::encryptPass(QStringLiteral("the password 1"), save) : save;
    QVERIFY(!bytes.isEmpty());
    QFile file(toxPath(name));
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write(bytes), static_cast<qint64>(bytes.size()));
    file.close();
    Paths paths;
    QCOMPARE(Profile::isEncrypted(name, paths), withPassword);
}

void TestSignInName::thePageOfAProfileWithAPasswordSaysItsNameAndToEnterIt()
{
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style, locked);
    screen.show();
    QCOMPARE(screen.accessibleName(),
             QChar(0x2068) + locked + QChar(0x2069) + QStringLiteral(". Enter the password first."));
    // The title bar keeps the name of the app.
    QCOMPARE(screen.windowTitle(), QApplication::applicationName());
}

void TestSignInName::thePageOfAProfileWithoutAPasswordSaysThatItOpensWithoutOne()
{
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style, locked);
    screen.show();
    AirRadioRow* row = nullptr;
    for (AirRadioRow* const one : screen.findChildren<AirRadioRow*>(QStringLiteral("signInProfile"))) {
        if (one->text() == plain) {
            row = one;
        }
    }
    QVERIFY2(row, "the profile without a password is not in the list");
    row->setChecked(true);
    QCOMPARE(screen.accessibleName(),
             QChar(0x2068) + plain + QChar(0x2069) + QStringLiteral(". ")
                 + AirStrings::text(AirStrings::Text::SignInNoPassword));
    QVERIFY(screen.accessibleName().endsWith(QStringLiteral("its files on this device are not encrypted.")));
    QCOMPARE(screen.windowTitle(), QApplication::applicationName());
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The profiles go to a home of the test's own (CFFIXED_USER_HOME for the folders macOS gives).
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestSignInName test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "signinname_test.moc"
