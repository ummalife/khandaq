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

// KHANDAQ (task 18, X4): deleting a profile from the sign-in screen. One with a password goes with its password; one
// whose password is forgotten is erased through Forgot the password only once Delete is held down.

#include "src/core/toxencrypt.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airgroupviews.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airstartparts.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/loginscreen.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QLabel>
#include <QLineEdit>
#include <QMenu>
#include <QPointer>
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

const QString password = QStringLiteral("the password 1");
/** As LoginScreen holds Delete for the erase. */
constexpr int eraseHoldMs = 3000;
} // namespace

class TestProfileDelete : public QObject
{
    Q_OBJECT
public:
    explicit TestProfileDelete(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void cleanup();
    void theMenuDeletesAProfileWithAPasswordOnlyWithIt();
    void theMenuDeletesAProfileWithoutAPasswordAsBefore();
    void forgottenAProfileIsErasedOnlyOnceDeleteIsHeld();
    void aScreenReaderIsAskedOnceMore();

private:
    QString toxPath(const QString& name) const;
    void writeProfile(const QString& name, bool withPassword);
    /** The newest dialog up over the screen, or null. */
    static AirDialog* topDialog(QWidget* screen);
    static AirButton* verbOf(AirDialog* dialog);
    /** Clicks the verb of dialog; false when there is none. */
    static bool clickVerb(AirDialog* dialog);
    /** Whether the dialog watched is still up. */
    static bool shownStill(const QPointer<AirDialog>& dialog);
    void openMenuDelete(LoginScreen& screen, const QString& name);
    /** Opens the erase of Forgot the password; null unless its words name the profile. */
    AirDialog* openErase(LoginScreen& screen, const QString& name);

    const QString home;
    QuietMessages messages;
    QStringList made;
};

void TestProfileDelete::initTestCase()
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
}

void TestProfileDelete::cleanup()
{
    for (const QString& name : made) {
        QFile::remove(toxPath(name));
    }
    made.clear();
}

QString TestProfileDelete::toxPath(const QString& name) const
{
    return QDir::cleanPath(Paths().getSettingsDirPath()) + QLatin1Char('/') + name + QStringLiteral(".tox");
}

void TestProfileDelete::writeProfile(const QString& name, bool withPassword)
{
    // The sign-in screen reads no more of a profile than its file: its name, and whether it has a password.
    const QByteArray save("a saved profile of the test");
    const QByteArray bytes = withPassword ? ToxEncrypt::encryptPass(password, save) : save;
    QVERIFY(!bytes.isEmpty());
    QFile file(toxPath(name));
    QVERIFY(file.open(QIODevice::WriteOnly));
    QCOMPARE(file.write(bytes), static_cast<qint64>(bytes.size()));
    file.close();
    made.append(name);
    Paths paths;
    QCOMPARE(Profile::isEncrypted(name, paths), withPassword);
}

AirDialog* TestProfileDelete::topDialog(QWidget* screen)
{
    AirDialog* top = nullptr;
    for (AirDialog* const dialog : screen->findChildren<AirDialog*>()) {
        // An answered dialog hides at once and goes later.
        if (dialog->isVisible()) {
            top = dialog;
        }
    }
    return top;
}

AirButton* TestProfileDelete::verbOf(AirDialog* dialog)
{
    return dialog ? dialog->findChild<AirButton*>(QStringLiteral("dialogConfirm")) : nullptr;
}

// The pointers are checked before they are used, as GCC's -Wnull-dereference of the strict builds wants.
bool TestProfileDelete::clickVerb(AirDialog* dialog)
{
    AirButton* const verb = verbOf(dialog);
    if (!verb) {
        return false;
    }
    verb->click();
    return true;
}

bool TestProfileDelete::shownStill(const QPointer<AirDialog>& dialog)
{
    AirDialog* const shown = dialog.data();
    return shown && shown->isVisible();
}

void TestProfileDelete::openMenuDelete(LoginScreen& screen, const QString& name)
{
    AirRadioRow* row = nullptr;
    for (AirRadioRow* const candidate : screen.findChildren<AirRadioRow*>(QStringLiteral("signInProfile"))) {
        if (candidate->text() == name) {
            row = candidate;
        }
    }
    QVERIFY2(row, qPrintable(name));
    emit row->customContextMenuRequested(row->rect().center());
    auto* const menu = screen.findChild<QMenu*>(QStringLiteral("signInProfileMenu"));
    QVERIFY(menu);
    QVERIFY(!menu->actions().isEmpty());
    menu->actions().first()->trigger();
    menu->close();
    QVERIFY(topDialog(&screen));
}

AirDialog* TestProfileDelete::openErase(LoginScreen& screen, const QString& name)
{
    auto* const forgot = screen.findChild<AirButton*>(QStringLiteral("signInForgot"));
    if (!forgot) {
        return nullptr;
    }
    forgot->click();
    AirDialog* const asked = topDialog(&screen);
    auto* const choice = asked ? asked->findChild<AirButton*>(QStringLiteral("dialogChoice0")) : nullptr;
    if (!choice) {
        return nullptr;
    }
    choice->click();
    AirDialog* const erase = topDialog(&screen);
    if (!erase || erase == asked) {
        return nullptr;
    }
    // The confirmation names the profile it erases.
    for (const QLabel* const label : erase->findChildren<QLabel*>()) {
        if (label->text().contains(name)) {
            return erase;
        }
    }
    return nullptr;
}

void TestProfileDelete::theMenuDeletesAProfileWithAPasswordOnlyWithIt()
{
    const QString name = QStringLiteral("khandaq-test-delete-locked");
    writeProfile(name, true);
    writeProfile(QStringLiteral("khandaq-test-delete-other"), false);
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style, QStringLiteral("khandaq-test-delete-other"));
    screen.show();

    openMenuDelete(screen, name);
    AirDialog* dialog = topDialog(&screen);
    auto* field = dialog ? dialog->findChild<AirSecretField*>(QStringLiteral("deletePasswordField")) : nullptr;
    QVERIFY2(field, "Delete asks for no password");
    AirButton* verb = verbOf(dialog);
    QVERIFY(verb);
    // Without a password Delete does nothing.
    QVERIFY(!verb->isEnabled());
    verb->click();
    QVERIFY(QFile::exists(toxPath(name)));

    // A wrong one says so and keeps the profile.
    QTest::keyClicks(field->edit(), QStringLiteral("not the password"));
    QVERIFY(verb->isEnabled());
    verb->click();
    QVERIFY(QFile::exists(toxPath(name)));
    AirDialog* const notice = topDialog(&screen);
    QVERIFY(notice && notice != dialog);
    QVERIFY(clickVerb(notice));

    // The password deletes it, Enter in the field as well as the button.
    openMenuDelete(screen, name);
    dialog = topDialog(&screen);
    QVERIFY(dialog);
    field = dialog->findChild<AirSecretField*>(QStringLiteral("deletePasswordField"));
    QVERIFY(field);
    QTest::keyClicks(field->edit(), password);
    QTest::keyClick(field->edit(), Qt::Key_Return);
    QVERIFY(!QFile::exists(toxPath(name)));
}

void TestProfileDelete::theMenuDeletesAProfileWithoutAPasswordAsBefore()
{
    const QString name = QStringLiteral("khandaq-test-delete-open");
    writeProfile(name, false);
    writeProfile(QStringLiteral("khandaq-test-delete-other"), false);
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style, QStringLiteral("khandaq-test-delete-other"));
    screen.show();

    openMenuDelete(screen, name);
    AirDialog* const dialog = topDialog(&screen);
    QVERIFY(dialog);
    QVERIFY(!dialog->findChild<AirSecretField*>(QStringLiteral("deletePasswordField")));
    QVERIFY(clickVerb(dialog));
    QVERIFY(!QFile::exists(toxPath(name)));
}

void TestProfileDelete::forgottenAProfileIsErasedOnlyOnceDeleteIsHeld()
{
    const QString name = QStringLiteral("khandaq-test-delete-forgotten");
    writeProfile(name, true);
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style, name);
    screen.show();

    // QTest::qWait deletes what was closed: the dialog is watched, not held.
    const QPointer<AirDialog> erase = openErase(screen, name);
    AirDialog* const dialog = erase.data();
    QVERIFY2(dialog, "Forgot the password offers no erase");
    QVERIFY(dialog->findChild<QWidget*>(QStringLiteral("dialogHoldBar")));
    AirButton* const verb = verbOf(dialog);
    QVERIFY(verb);

    // A click, a press let go after a second, Space let go after one: nothing.
    QTest::mouseClick(verb, Qt::LeftButton);
    QTest::mousePress(verb, Qt::LeftButton);
    QTest::qWait(1000);
    QTest::mouseRelease(verb, Qt::LeftButton);
    verb->setFocus(Qt::OtherFocusReason);
    QTest::keyPress(verb, Qt::Key_Space);
    QTest::qWait(1000);
    QTest::keyRelease(verb, Qt::Key_Space);
    QTest::keyClick(verb, Qt::Key_Return);
    QTest::qWait(eraseHoldMs);
    QVERIFY2(QFile::exists(toxPath(name)), "erased without the hold");
    QVERIFY(shownStill(erase));

    // Held to the end, it erases.
    QTest::mousePress(verb, Qt::LeftButton);
    QTRY_VERIFY_WITH_TIMEOUT(!QFile::exists(toxPath(name)), eraseHoldMs + 5000);
    QVERIFY(!shownStill(erase));
}

void TestProfileDelete::aScreenReaderIsAskedOnceMore()
{
    const QString name = QStringLiteral("khandaq-test-delete-reader");
    writeProfile(name, true);
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style, name);
    screen.show();

    const QPointer<AirDialog> erase = openErase(screen, name);
    AirDialog* const dialog = erase.data();
    QVERIFY(dialog);
    // The press of a screen reader comes without a hold: one more question, and No keeps the profile.
    QVERIFY(clickVerb(dialog));
    AirDialog* again = topDialog(&screen);
    QVERIFY(again && again != dialog);
    QCOMPARE(again->objectName(), QStringLiteral("dialogAgain"));
    AirButton* const no = again->findChild<AirButton*>(QStringLiteral("dialogCancel"));
    QVERIFY(no);
    no->click();
    QVERIFY(QFile::exists(toxPath(name)));
    QVERIFY(shownStill(erase));

    // The dialog's accept() (Enter in a field, a double click in a list) is a press without a hold as well.
    dialog->accept();
    again = topDialog(&screen);
    QVERIFY(again && again != dialog);
    QCOMPARE(again->objectName(), QStringLiteral("dialogAgain"));
    AirButton* const noAgain = again->findChild<AirButton*>(QStringLiteral("dialogCancel"));
    QVERIFY(noAgain);
    noAgain->click();
    QVERIFY(QFile::exists(toxPath(name)));
    QVERIFY(shownStill(erase));

    // Yes erases it.
    QVERIFY(clickVerb(dialog));
    again = topDialog(&screen);
    QVERIFY(again && again != dialog);
    QVERIFY(clickVerb(again));
    QVERIFY(!QFile::exists(toxPath(name)));
    QVERIFY(!shownStill(erase));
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
    TestProfileDelete test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "profiledelete_test.moc"
