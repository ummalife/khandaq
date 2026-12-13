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

#pragma once

#include "src/net/updatemanifest.h"
#include "src/net/updateplatform.h"

#include <QCryptographicHash>
#include <QNetworkAccessManager>
#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QUrl>

#include <functional>
#include <memory>

class IUpdateSettings;
class QFile;
class QNetworkReply;
class QProcess;

/**
 * KHANDAQ (0.2.66): downloads the release the update check offers and puts it in place, and only
 * ever because the person pressed Update.
 *
 * The download goes beside the other caches of the app, through the proxy of the profile, and is
 * kept only if its size and SHA-256 are the ones the signed manifest gives. Then, as this copy
 * allows: the Windows installer runs again over the installed copy (Windows asks for permission);
 * a portable Windows folder or a macOS bundle is unpacked beside the copy and swapped in by a helper
 * once Khandaq has quit (UpdatePlatform); anything else keeps the verified file, shows it in the file
 * manager and says how to install it.
 *
 * KHANDAQ (task 15): the Linux package is installed with pkexec and apt-get after the person's yes,
 * then Khandaq starts again; without pkexec or a polkit agent, the command to copy as before. The
 * hand-over (the installer, the helper, pkexec) waits while the copy is busy: a call, a voice
 * recording or a file transfer is never cut by an update (docs/UPDATES.md section 9).
 *
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): a portable macOS bundle and a portable Linux folder are
 * swapped as well, the person's settings and profiles carried into the new copy. A copy that is not
 * the person's to replace is swapped by the same helper run once as root after the system's own
 * question (osascript on macOS, pkexec on Linux); a no there is Declined, as on Windows. The
 * verified file is left to the person only when neither way is there (UpdatePlatform::route).
 */
class UpdateInstaller : public QObject
{
    Q_OBJECT
public:
    enum class Stage
    {
        Idle,
        Downloading,
        Preparing,
        /** KHANDAQ (task 15): the verified update waits until the copy is no longer busy, then hands
         * over by itself (resume). */
        Waiting,
        /** KHANDAQ (task 15): the package manager installs the verified package. */
        Installing,
        /** The installer or the helper has started; Khandaq quits. */
        Restarting,
        /** The verified file is there for the person to install; the band shows it in the file
         * manager. */
        Manual,
        Failed,
    };

    enum class Failure
    {
        None,
        /** The download did not finish. */
        Download,
        /** The file was not the one the signed manifest describes; it is deleted. */
        Integrity,
        /** The file could not be unpacked. */
        Unpack,
        /** The system asked for permission to install and it was not given. */
        Declined,
        /** The installer or the helper could not be started. */
        Start,
        /** KHANDAQ (task 15): the package manager did not install the package. */
        Install,
    };

    struct Setup
    {
        /** The manifest the entry came from: downloads are named beside it. */
        QUrl manifest;
        UpdatePlatform::Layout layout;
        /** Downloads go into a folder of their version here. */
        QString downloads;
        UpdateManifest::Version running;
        /** The settings and profiles live in the folder of the program. */
        bool portable = false;
        /** How long a download may go without a byte before it is given up. */
        int stallMs = 60 * 1000;
        /** A portable Windows folder: the words before and after the folders in the note the helper
         * opens when the person's files may not all be back in place (UpdatePlatform::windowsNote),
         * in the language of the interface. */
        QString noteIntro;
        QString noteAction;
        /** KHANDAQ (task 15): a call, a voice recording or a file transfer; none never waits. */
        std::function<bool()> busy;
        /** KHANDAQ (task 15): what installs a Linux package after the person's yes, when it is
         * there: /usr/bin/pkexec on Linux, nothing elsewhere; and the program it runs. KHANDAQ
         * (13.12.2026, UPDATES.md 9.1): it also swaps a portable Linux folder that is not the
         * person's to replace. */
        QString pkexec;
        QString aptGet = QStringLiteral("/usr/bin/apt-get");
        /** KHANDAQ (13.12.2026, UPDATES.md 9.1): what asks for an administrator's permission to
         * swap a macOS bundle that is not the person's to replace: /usr/bin/osascript on macOS,
         * nothing elsewhere; and the words of its question, %1 the new version, in the language of
         * the interface. */
        QString osascript;
        QString adminPrompt;
        /** What opens the new macOS bundle once it is in place; tests give one that notes it. */
        QString opener = QStringLiteral("/usr/bin/open");
        /** The process the helper waits for before it swaps: 0 for this one; tests give another. */
        qint64 pid = 0;
    };

    UpdateInstaller(IUpdateSettings& settings, Setup setup, QObject* parent = nullptr);
    ~UpdateInstaller() override;

    /** Where downloads go: the cache of the app, or the folder of a portable Windows copy, which
     * keeps what it writes inside itself when it can. */
    static QString downloadsFolder(bool portable);

    /** Downloads entry, checks it and puts it in place as this copy allows. */
    void install(const UpdateManifest::Entry& entry);
    /** Stops a download that is running, or an update that waits. */
    void cancel();
    /** KHANDAQ (task 15): the copy is no longer busy; an update that waits hands over now. */
    void resume();
    Stage stage() const;
    Failure failure() const;
    /** How much of the download has come, 0 to 100. */
    int percent() const;
    /** The verified download, once there is one. */
    QString file() const;
    /** The command that installs the verified .deb by hand, while it waits for the person or after
     * the package manager failed; empty otherwise. */
    QString command() const;
    /** Removes what earlier updates left: downloads of versions up to the running one, unfinished
     * downloads, and old and unpacked copies beside this one that the helper is done with. Does
     * nothing while an update of this run is downloading, unpacking or handing over. */
    void cleanUp();

signals:
    void changed();
    /** The installer or the helper is waiting for Khandaq to quit. */
    void quitRequested();
    /** KHANDAQ (task 15): the package is installed; Khandaq starts again, as the new version. */
    void restartRequested();

private:
    void setStage(Stage next);
    void failWith(Failure kind, const QString& why);
    void receive();
    void downloaded();
    void apply();
    void manual();
    void runInstaller();
    /** KHANDAQ (13.12.2026, UPDATES.md 9.1): the system can ask for permission to swap this copy as
     * root. */
    bool canElevate() const;
    qint64 helperPid() const;
    /** Plans the swap of the copy beside it, under names no earlier swap left. */
    void planSwap();
    void unpack();
    void unpacked(int exitCode, bool crashed);
    void startHelper();
    void dropStaging();
    /** Runs step now, or once the copy is no longer busy. */
    void handOver(void (UpdateInstaller::*step)());
    void runPackageManager();
    void installed(int exitCode, bool crashed);
    /** KHANDAQ (13.12.2026, UPDATES.md 9.1): the swap as root, after the system's question. */
    void runElevated();
    void elevated(int exitCode, bool crashed, const QByteArray& output, const QByteArray& errors);

    IUpdateSettings& settings;
    const Setup setup;
    QNetworkAccessManager manager;
    QPointer<QNetworkReply> reply;
    std::unique_ptr<QFile> partial;
    QCryptographicHash hash{QCryptographicHash::Sha256};
    QTimer stall;
    QPointer<QProcess> unpacker;
    UpdateManifest::Entry target;
    QString path;
    UpdatePlatform::Swap swap;
    Stage current = Stage::Idle;
    Failure failed = Failure::None;
    qint64 received = 0;
    /** More came than the manifest says the file is. */
    bool overrun = false;
    int shownPercent = 0;
    /** Windows: the installer, open so that nothing can change it between its check and its start. */
    void* heldInstaller = nullptr;
    /** What a waiting update does once the copy is no longer busy. */
    void (UpdateInstaller::*waiting)() = nullptr;
    QPointer<QProcess> packageManager;
    /** osascript or pkexec, while the system asks. */
    QPointer<QProcess> asker;
};
