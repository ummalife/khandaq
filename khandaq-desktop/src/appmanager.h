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
    };
    /** The start lock of profileName (AirStartLock), before anything of the profile is read. */
    StartLockAnswer askStartLock(const QString& profileName, QString& password);
    void preConstructionInitialization(const char* argv0);
    std::unique_ptr<QApplication> qapp;
    std::unique_ptr<MessageBoxManager> messageBoxManager;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<IPC> ipc;
    std::unique_ptr<CameraSource> cameraSource;
    std::unique_ptr<Nexus> nexus;
    /** KHANDAQ (beta ideas 2026-11-20): on macOS, the links and files the system asks to open. */
    std::unique_ptr<FileOpenRouter> openRouter;
};
