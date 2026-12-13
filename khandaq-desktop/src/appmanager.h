/*
    Copyright © 2022 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#pragma once

#include <QObject>
#include <QString>
#include <QtGlobal>

#include <memory>

class MessageBoxManager;
class Settings;
class IPC;
class QApplication;
class Nexus;
class CameraSource;
class FileOpenRouter;
class NativeFrameGuard;
class ScreenRateAnimationDriver;
class Profile;
class QCommandLineParser;

class AppManager : public QObject
{
    Q_OBJECT

public:
    AppManager(int& argc, char** argv);
    ~AppManager();
    int run();
    /** KHANDAQ (task 18, D7): the handler of the app's log, for a test that reads what it writes. */
    static QtMessageHandler messageHandler();

private slots:
    void cleanup();
private:
    /** KHANDAQ (task 18, D6): what the start lock of a profile at level 2 led to. */
    enum class StartLockAnswer
    {
        /** The profile's password came: password holds it. */
        Opened,
        /** The sign-in window comes, as without level 2. */
        SignIn,
        /** Erase everything has begun: the app starts again. */
        Erase,
        /** KHANDAQ (task 18, D8): the second space's PIN opened its slot: the second space opened instead. */
        Space,
    };
    /** The start lock of profileName (AirStartLock), before anything of the profile is read. */
    StartLockAnswer askStartLock(const QString& profileName, QString& password);
    /**
     * KHANDAQ (task 18, D8): the profile that opens by itself at a start (autoLogin and a stored password, or the start
     * lock of level 2), or null, with answer saying why: the sign-in window, an erase, or the second space opened. The
     * start of the app and the main space's start after the second space closed (DESIGN-spaces.md 3.3) both take it.
     */
    Profile* openByItself(const QString& profileName, bool autoLogin, const QCommandLineParser* parser,
                          StartLockAnswer& answer);
    /** KHANDAQ (task 18, D8): the main space starts again as at a start, after the second space closed. */
    void startMainAgain();
    void preConstructionInitialization(const char* argv0);
    std::unique_ptr<QApplication> qapp;
    std::unique_ptr<MessageBoxManager> messageBoxManager;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<IPC> ipc;
    std::unique_ptr<CameraSource> cameraSource;
    std::unique_ptr<Nexus> nexus;
    /** KHANDAQ (beta ideas 2026-11-20): on macOS, the links and files the system asks to open. */
    std::unique_ptr<FileOpenRouter> openRouter;
    /** KHANDAQ (SET-05): on Windows, the ground and the title bar of every window in the theme. */
    std::unique_ptr<NativeFrameGuard> nativeFrame;
    /** KHANDAQ (APP-10): on macOS, every animation of the app once a frame of the screen. */
    std::unique_ptr<ScreenRateAnimationDriver> animationDriver;
};
