/*
    Copyright © 2015-2019 by The qTox Project Contributors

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

#include "audio/iaudiocontrol.h"
#include "src/model/air/airshare.h"
#include "src/model/air/airstart.h"
#include "src/model/links/linkrouter.h"
#include "src/persistence/lockvault.h"
#include "src/persistence/spacefiles.h"

#include <QFutureWatcher>
#include <QTimer>

#include <QObject>
#include <QString>
#include <QStringList>

#include <functional>
#include <memory>

class Widget;
class Profile;
class Settings;
class LoginScreen;
class Core;
class QCommandLineParser;
class CameraSource;
class Style;
class IMessageBoxManager;
class IPC;

#ifdef Q_OS_MAC
class QMenuBar;
class QMenu;
class QAction;
class QWindow;
class QActionGroup;
#endif

class Nexus : public QObject
{
    Q_OBJECT
public:
    Nexus(Settings& settings, IMessageBoxManager& messageBoxManager,
        CameraSource& cameraSource, IPC& ipc, QObject* parent = nullptr);
    ~Nexus();
    void start();
    void showMainGUI();
    void setParser(QCommandLineParser* parser_);
    /**
     * The profile set to open at start did not: the start window says why under its password field
     * (E21). It is the window there is, and a box alone on the screen belongs to nothing.
     */
    void setLoginFailure(const QString& profileName, const Air::OpenFailure& failure);
    /** The next start window moves in the profile file at path (Settings, a file opened with the app). */
    /**
     * KHANDAQ (PRF-02): with the profile it is imported from, by its name and public key, whose
     * backup takes its place (LoginScreen::knowImportOrigin).
     */
    void setPendingImport(const QString& path, const QString& fromProfile = QString(),
                          const QString& fromKey = QString());
    Profile* getProfile();
    void registerIpcHandlers();
    bool handleToxSave(const QString& path);
    /**
     * KHANDAQ (links, task 11): a link from any entry point (docs/LINKS.md §7): the start argument,
     * another instance (the IPC event linkEventKey), macOS, the paste of first launch, the QA
     * command line. The card opens once the main window is up with nothing in front of it; until
     * then the link waits on disk (§8). Nothing is sent, joined, accepted or unblocked here.
     */
    void openLink(const QString& text);
    /**
     * KHANDAQ (beta ideas 2026-11-20): a link or a profile file macOS asked the app to open
     * (FileOpenRouter). A link is always taken (openLink). A profile file goes to the main window as
     * one given at start does, or is moved in from the start window. False while neither can take
     * it yet: it waits for openRequestsReady.
     */
    bool takeOpenRequest(bool profileFile, const QString& target);
    /**
     * KHANDAQ (parity SYS-01): files another program shared (a start's arguments, another instance,
     * macOS): once a profile is open, its window up and the lock open, the main window asks the chat
     * they go to (Widget::shareFiles). Files that come in a burst are one share.
     */
    void shareFiles(const QStringList& files, int quietMs = Air::Share::Inbox::settleMs);
    /** KHANDAQ (links, task 11): the IPC event that hands a link to the instance that runs. */
    static const QString linkEventKey;

    /**
     * KHANDAQ (task 18, D6): the lock of the computer opened at the start (AirStartLock), before a profile at level 2:
     * the main window of the profile opened next does not ask for it again, and after a recovery key or the profile's
     * password it asks for a new PIN (DESIGN-spaces.md 11).
     */
    struct StartLock
    {
        bool opened = false;
        bool withoutPin = false;
        /** What a recovery key opened, for the new PIN to keep its SK. */
        std::shared_ptr<LockVault::Opened> slot;
        /** The profile's password that opened it, for the open profile's .lockkey under the new PIN. */
        std::shared_ptr<QString> password;
    };
    void setStartLock(const StartLock& opened);
    /** What the start lock left for the main window, taken once. */
    StartLock takeStartLock();

    /**
     * KHANDAQ (task 18, D8; docs/DESIGN-spaces.md 3.3): the second space's PIN or recovery key (recovery) opened slot:
     * the main space stops (its window and profile go, which stops its core), and the second space starts and opens,
     * without the sign-in window and without a restart. Called from a turn of the event loop of its own, never from
     * inside the window that goes. When the space does not open, the main space starts again, locked.
     */
    void openSpace(std::shared_ptr<LockVault::Opened> slot, bool recovery);
    /** The second space locks (by hand, its interval, the screen, the computer asleep): it stops, and the main space
     * starts again as at a start, locked. */
    void closeSpace();
    /** Delete this space, confirmed with its PIN: it stops, its slots and its folder go, and the main space starts,
     * locked. */
    void deleteSpace();
    /** Whether the second space is the live one. */
    bool inSpace() const;
    /** How the main space starts again after the second space closed: as at a start of the app (AppManager). */
    void setMainStart(std::function<void()> start);

#ifdef Q_OS_MAC
public:
    QMenuBar* globalMenuBar;
    QMenu* viewMenu;
    QMenu* windowMenu;
    QAction* minimizeAction;
    QAction* fullscreenAction;
    QAction* frontAction;
    QMenu* dockMenu;

public slots:
    void retranslateUi();
    void onWindowStateChanged(Qt::WindowStates state);
    void updateWindows();
    void updateWindowsClosed();
    void updateWindowsStates();
    void onOpenWindow(QObject* object);
    void toggleFullscreen();
    void bringAllToFront();

private:
    void updateWindowsArg(QWindow* closedWindow);

    QActionGroup* windowActions = nullptr;
#endif
signals:
    void currentProfileChanged(Profile* Profile);
    void profileLoaded();
    /** A profile made at first launch is open; id is its ID. */
    void profileCreated(const QString& id);
    void profileLoadFailed(const Air::OpenFailure& failure);
    void saveGlobal();
    /** KHANDAQ (beta ideas 2026-11-20): the start window or the main window came up. */
    void openRequestsReady();

public slots:
    void onCreateNewProfile(const QString& fileName, const QString& selfName, const QString& pass,
                            bool autoLogin, const QByteArray& photo);
    void onLoadProfile(const QString& name, const QString& pass, bool withoutProxy);
    int showLogin(const QString& profileName = QString());
    void removeProfile();
    void bootstrapWithProfile(Profile* p);

private:
    void connectLoginScreen(const LoginScreen& loginScreen);
    /** KHANDAQ (links, task 11): the main window is up and nothing is in front of it. */
    bool linksReady() const;
    /** created: the profile was made just now, at first launch. */
    void setProfile(Profile* p, const Air::OpenFailure& failure, bool created);
    void clearLoggedOut();
    /** KHANDAQ (task 18, D8): the window and the profile go, the profile's core with it. */
    void leaveProfile();
    /** KHANDAQ (task 18, D8): the main space starts again (setMainStart), or the sign-in window comes. */
    void startMain();
    /** KHANDAQ (task 18, D9): a pass of SpaceFiles::keep off the GUI thread, unless one runs. */
    void keepSpaceFiles();
    /** KHANDAQ (task 18, D9): the passes stop, and the one that runs is waited for. */
    void stopKeepingSpaceFiles();

private:
    Profile* profile;
    Settings& settings;
    Widget* widget;
    std::unique_ptr<IAudioControl> audioControl;
    QCommandLineParser* parser = nullptr;
    CameraSource& cameraSource;
    std::unique_ptr<Style> style;
    IMessageBoxManager& messageBoxManager;
    IPC& ipc;
    /** Files of a profile deleted from You that stayed on disk, for the login screen to name. */
    QStringList deletionLeftovers;
    QString loginFailureProfile;
    Air::OpenFailure loginFailure;
    QString pendingImport;
    QString pendingImportProfile;
    QString pendingImportKey;
    /** The start window is up: the main window made meanwhile waits behind it (Widget::holdForStart). */
    bool holdWindow = false;
    /** KHANDAQ (beta ideas 2026-11-20): the start window while it is up. */
    LoginScreen* startWindow = nullptr;
    /** The main window is made and its core started: it takes links and files. */
    bool windowReady = false;
    /** KHANDAQ (links, task 11): the one pending link and the one router (docs/LINKS.md §7, §8). */
    Links::PendingLinkStore pendingLinks;
    Links::Router linkRouter;
    Air::Share::Inbox shareInbox;
    StartLock startLock;
    /** KHANDAQ (task 18, D8): the second space is the live one. */
    bool space = false;
    std::function<void()> mainStart;
    /** KHANDAQ (task 18, D9): its folder, and the pass that seals its plain files while it is open. */
    QString spaceFolder;
    QTimer* spaceKeeper = nullptr;
    QFutureWatcher<int>* spaceKeeping = nullptr;
    std::shared_ptr<SpaceFiles::Seen> spaceSeen;
};
