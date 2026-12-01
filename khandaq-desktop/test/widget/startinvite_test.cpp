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

// KHANDAQ (links, task 11): the last step of first launch (docs/LINKS.md §9.2): "Have an invitation
// link?" with Paste, which reads the clipboard on its tap and nowhere else, and the code of the new
// ID that holds its link.

#include "src/model/air/airyou.h"
#include "src/model/links/links.h"
#include "src/persistence/paths.h"
#include "src/persistence/settings.h"
#include "src/widget/air/airstrings.h"
#include "src/widget/air/airwidgets.h"
#include "src/widget/air/airyou.h"
#include "src/widget/loginscreen.h"
#include "src/widget/style.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QClipboard>
#include <QDir>
#include <QLabel>
#include <QSignalSpy>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

using AirStrings::Text;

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

const QString isaId = QStringLiteral(
    "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A");
const QString newId = QStringLiteral(
    "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B21A2B3C4DC9B4");
} // namespace

class TestStartInvite : public QObject
{
    Q_OBJECT
public:
    explicit TestStartInvite(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void theClipboardIsReadOnlyOnTheTap();
    void aClipboardWithoutALinkSaysSo();

private:
    const QString home;
    QuietMessages messages;
};

void TestStartInvite::initTestCase()
{
    // A Settings reads and writes the settings of the home folder, and the clipboard is the
    // computer's unless the platform is the test's own.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        QSKIP("The settings would not stay in the test's home");
    }
    if (QGuiApplication::platformName() != QLatin1String("offscreen")) {
        QSKIP("The clipboard here would be the computer's");
    }
}

void TestStartInvite::theClipboardIsReadOnlyOnTheTap()
{
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style);
    QSignalSpy pasted(&screen, &LoginScreen::invitationPasted);
    QSignalSpy ready(&screen, &LoginScreen::readyToOpen);
    const QString link = Links::buildLink(QStringLiteral("u"), isaId, QStringLiteral("Isa"));
    // What the download page copies, in a sentence a messenger may have put around it.
    QApplication::clipboard()->setText(QStringLiteral("Добавьте меня в Khandaq: ") + link);
    screen.show();
    screen.onProfileCreated(newId);
    QCoreApplication::processEvents();
    QCOMPARE(pasted.count(), 0);
    QCOMPARE(ready.count(), 0);
    // The code of the new ID holds its link.
    const auto* const qr = screen.findChild<AirQrCard*>(QStringLiteral("startQr"));
    QVERIFY(qr);
    QVERIFY(qr->code().dark
            == Air::qrModules(Links::buildLink(QStringLiteral("u"), newId, QString())).dark);

    QCOMPARE(screen.findChild<QLabel*>(QStringLiteral("startInviteQuestion"))->text(),
             AirStrings::text(Text::StartInviteQuestion));
    screen.findChild<AirButton*>(QStringLiteral("startPasteInvite"))->click();
    QCOMPARE(pasted.count(), 1);
    QCOMPARE(pasted.at(0).at(0).toString(), link);
    // The main window opens with the card, not New contact over it.
    QCOMPARE(ready.count(), 1);
    QCOMPARE(ready.at(0).at(0).toBool(), false);
}

void TestStartInvite::aClipboardWithoutALinkSaysSo()
{
    Settings settings(messages);
    Style style;
    LoginScreen screen(settings, style);
    QSignalSpy pasted(&screen, &LoginScreen::invitationPasted);
    QSignalSpy ready(&screen, &LoginScreen::readyToOpen);
    screen.show();
    screen.onProfileCreated(newId);
    auto* const paste = screen.findChild<AirButton*>(QStringLiteral("startPasteInvite"));
    auto* const error = screen.findChild<QLabel*>(QStringLiteral("startInviteError"));
    QVERIFY(paste && error);
    QVERIFY(!error->isVisibleTo(&screen));

    const QString good = Links::buildLink(QStringLiteral("u"), isaId, QString());
    const struct
    {
        // cppcheck-suppress uninitMemberVarNoCtor
        QString clipboard;
        Text says;
    } cases[] = {
        {QStringLiteral("see you tomorrow"), Text::LinkNotKhandaq},
        {QString(), Text::LinkNotKhandaq},
        {good.left(good.size() - 2), Text::LinkDamaged},
        // A kind this version does not know, with its check right (vector scheme-kind-unknown).
        {QStringLiteral("khandaq://x/1.ABC.1E297A"), Text::LinkUpdate},
    };
    for (const auto& c : cases) {
        QApplication::clipboard()->setText(c.clipboard);
        paste->click();
        QVERIFY2(error->isVisibleTo(&screen), qPrintable(c.clipboard));
        QCOMPARE(error->text(), AirStrings::text(c.says));
    }
    QCOMPARE(pasted.count(), 0);
    QCOMPARE(ready.count(), 0);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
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
    TestStartInvite test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "startinvite_test.moc"
