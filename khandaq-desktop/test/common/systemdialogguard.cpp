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

#include <QByteArray>
#include <QCoreApplication>
#include <QEvent>
#include <QObject>
#include <QString>
#include <QTest>

#include <cstdio>
#include <cstdlib>

/**
 * KHANDAQ (28.12.2026): every test of ctest is built with this file (auto_test in
 * cmake/Testing.cmake): a test that shows the system's file or colour dialog stops there, before
 * the dialog closes. Qt keeps the state of these dialogs in the settings of the computer, not of
 * the test (QSettings of QtProject, on macOS the preferences of the person): QFileDialog writes its
 * folders and history whenever it closes, answered or not, and QColorDialog its own colours.
 * Neither follows HOME, the test mode of QStandardPaths or a format set for QSettings, so the code
 * under test asks through a stand-in instead (askPath, pickFile, pickPhoto, pickColour). The app is
 * never built with it.
 */
namespace {
class SystemDialogGuard : public QObject
{
public:
    explicit SystemDialogGuard(QObject* parent);
    bool eventFilter(QObject* watched, QEvent* event) override;
};

SystemDialogGuard::SystemDialogGuard(QObject* parent)
    : QObject(parent)
{
}

bool SystemDialogGuard::eventFilter(QObject* watched, QEvent* event)
{
    if (event->type() != QEvent::Show
        || !(watched->inherits("QFileDialog") || watched->inherits("QColorDialog"))) {
        return false;
    }
    const char* const function = QTest::currentTestFunction();
    const QByteArray line =
        QStringLiteral("%1: %2 showed the system's %3 \"%4\", which writes into the settings "
                       "of the computer when it closes: give the code a stand-in. The test stops "
                       "here.\n")
            .arg(QCoreApplication::applicationName(),
                 function ? QString::fromLatin1(function) + QStringLiteral("()")
                          : QStringLiteral("a test"),
                 QString::fromLatin1(watched->metaObject()->className()),
                 watched->property("windowTitle").toString())
            .toUtf8();
    // _Exit runs no destructor, so the dialog never closes and writes nothing; it flushes no stream
    // either, so what the test wrote goes out first and this line right after it.
    std::fflush(stdout);
    std::fputs(line.constData(), stderr);
    std::fflush(stderr);
    std::_Exit(EXIT_FAILURE);
}

void guardSystemDialogs()
{
    QCoreApplication* const app = QCoreApplication::instance();
    app->installEventFilter(new SystemDialogGuard(app));
}
} // namespace

Q_COREAPP_STARTUP_FUNCTION(guardSystemDialogs)
