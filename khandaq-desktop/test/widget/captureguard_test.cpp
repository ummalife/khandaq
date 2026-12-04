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

#include "src/persistence/settings.h"
#include "src/widget/captureguard.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QHash>
#include <QMenu>
#include <QPointer>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QWindow>
#include <QtTest/QtTest>

#include <memory>

/**
 * KHANDAQ (task 18, D11; docs/DESIGN-spaces.md 9.7): Block screenshots marks every window of the
 * app while the profile is open, a window that shows later as well, and lets them back in when it is
 * turned off or the profile closes. The marks are recorded here instead of asking the system.
 */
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
    bool askQuestion(const QString&, const QString&, const QString&, const QString&, bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

/** The last mark each window got. */
class Marks
{
public:
    CaptureGuard::Mark recorder()
    {
        return [this](QWindow* window, bool excluded) {
            last[window] = excluded;
            ++count;
        };
    }
    /** The window's last mark: 1 out of captures, 0 let back in, -1 never marked. */
    int of(QWidget& widget) const
    {
        QWindow* const handle = widget.windowHandle();
        return handle && last.contains(handle) ? (last.value(handle) ? 1 : 0) : -1;
    }
    int count = 0;

private:
    QHash<QWindow*, bool> last;
};
} // namespace

class TestCaptureGuard : public QObject
{
    Q_OBJECT
private slots:
    void withTheSettingOffNoWindowIsMarked();
    void turnedOnEveryWindowIsMarkedAndOneThatShowsLater();
    void turnedOffTheWindowsAreLetBackIn();
    void whenTheProfileClosesTheWindowsAreLetBackIn();

private:
    QuietMessages messages;
};

void TestCaptureGuard::withTheSettingOffNoWindowIsMarked()
{
    Settings settings(messages);
    Marks marks;
    QWidget window;
    window.show();
    CaptureGuard guard(settings, nullptr, marks.recorder());
    QWidget later;
    later.show();
    QCOMPARE(marks.count, 0);
}

void TestCaptureGuard::turnedOnEveryWindowIsMarkedAndOneThatShowsLater()
{
    Settings settings(messages);
    Marks marks;
    QWidget window;
    QWidget* const child = new QWidget(&window);
    window.show();
    CaptureGuard guard(settings, nullptr, marks.recorder());
    settings.setBlockScreenshots(true);
    QCOMPARE(marks.of(window), 1);
    QCOMPARE(marks.of(*child), -1);

    // A window that shows later, and in it a widget with a native window of its own, which is no window
    // of the app: only the window is marked.
    QWidget later;
    QWidget* const inner = new QWidget(&later);
    inner->setAttribute(Qt::WA_NativeWindow);
    later.show();
    QCOMPARE(marks.of(later), 1);
    QVERIFY(inner->windowHandle());
    QCOMPARE(marks.of(*inner), -1);
    QMenu menu;
    menu.addAction(QStringLiteral("Copy"));
    menu.popup(QPoint(10, 10));
    QCOMPARE(marks.of(menu), 1);
    menu.close();
}

void TestCaptureGuard::turnedOffTheWindowsAreLetBackIn()
{
    Settings settings(messages);
    settings.setBlockScreenshots(true);
    Marks marks;
    QWidget window;
    window.show();
    CaptureGuard guard(settings, nullptr, marks.recorder());
    QCOMPARE(marks.of(window), 1);
    settings.setBlockScreenshots(false);
    QCOMPARE(marks.of(window), 0);
    QWidget later;
    later.show();
    QCOMPARE(marks.of(later), -1);
}

void TestCaptureGuard::whenTheProfileClosesTheWindowsAreLetBackIn()
{
    Settings settings(messages);
    settings.setBlockScreenshots(true);
    Marks marks;
    QWidget window;
    window.show();
    {
        CaptureGuard guard(settings, nullptr, marks.recorder());
        QCOMPARE(marks.of(window), 1);
    }
    QCOMPARE(marks.of(window), 0);
    // The start window after it shows as before.
    QWidget start;
    start.show();
    QCOMPARE(marks.of(start), -1);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: the tests run without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The settings go to a home of the test's own.
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestCaptureGuard test;
    return QTest::qExec(&test, argc, argv);
}

#include "captureguard_test.moc"
