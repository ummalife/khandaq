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

#include "updateplatform.h"

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QRegularExpression>

#include <tuple>

#if defined(Q_OS_UNIX)
#include <sys/statvfs.h>
#include <unistd.h>
#endif

namespace {
constexpr char windowsExecutable[] = "Khandaq.exe";
/** The launcher of a portable Linux folder (scripts/bundle-linux-portable.sh), beside khandaq.bin.
 */
constexpr char linuxLauncher[] = "khandaq";

#if defined(Q_OS_WIN)
/** A folder under Program Files belongs to an installer and is not ours to swap. */
bool underProgramFiles(const QString& path)
{
    const QString cleaned = QDir::cleanPath(path);
    for (const char* variable : {"ProgramFiles", "ProgramFiles(x86)", "ProgramW6432"}) {
        const QString base = QDir::cleanPath(QDir::fromNativeSeparators(qEnvironmentVariable(variable)));
        if (!base.isEmpty()
            && (cleaned.compare(base, Qt::CaseInsensitive) == 0
                || cleaned.startsWith(base + QLatin1Char('/'), Qt::CaseInsensitive))) {
            return true;
        }
    }
    return false;
}
#endif

/**
 * Waits for Khandaq to quit, moves the folder aside, moves the new one in and carries the user's
 * things (a portable copy keeps its settings and profiles in its folder) across by name. Any failure
 * puts everything back and starts the old copy. A folder that may still hold anything of the
 * person's is never removed: when something carried cannot be moved back, the new folder stays
 * beside the copy and the note Khandaq wrote (KHQ_NOTE) is opened. Delayed expansion is on and paths
 * are only ever written !NAME! inside quotes: the value of a variable is not parsed again, so a
 * folder name with &, ^, %, ! or letters of any language is only ever a name. Numbers alone use
 * %NAME%.
 */
constexpr char windowsHelper[] = R"script(@echo off
rem Khandaq update helper for a portable copy. Khandaq writes this file, sets the KHQ_ variables
rem and starts it as it quits. Every path comes from those variables. The tools are named by their
rem full path, so that another find or ping earlier on PATH is never run.
setlocal EnableExtensions EnableDelayedExpansion
set /a waited=0
set /a kept=0
:wait_for_quit
"%SystemRoot%\System32\tasklist.exe" /FI "PID eq %KHQ_PID%" /NH 2>nul | "%SystemRoot%\System32\find.exe" " %KHQ_PID% " >nul
if errorlevel 1 goto move_old
set /a waited+=1
if !waited! geq 120 goto give_up
"%SystemRoot%\System32\PING.EXE" -n 2 127.0.0.1 >nul
goto wait_for_quit

:give_up
rem Khandaq did not quit: nothing was touched.
rd /s /q "!KHQ_STAGING!" >nul 2>nul
exit /b 1

:move_old
rem A folder of that name would take the copy inside it rather than be its new name.
if exist "!KHQ_OLD!" goto keep_old
set /a tries=0
:move_old_again
move "!KHQ_ROOT!" "!KHQ_OLD!" >nul 2>nul
if not errorlevel 1 goto move_new
set /a tries+=1
if !tries! geq 30 goto keep_old
"%SystemRoot%\System32\PING.EXE" -n 2 127.0.0.1 >nul
goto move_old_again

:keep_old
rem A file in the folder is still open: the copy stays as it is.
rd /s /q "!KHQ_STAGING!" >nul 2>nul
start "" /D "!KHQ_ROOT!" "!KHQ_ROOT!\!KHQ_EXE!"
exit /b 1

:move_new
if exist "!KHQ_ROOT!" goto old_elsewhere
move "!KHQ_STAGING!" "!KHQ_ROOT!" >nul 2>nul
if errorlevel 1 goto restore_old
set /a carried=0
:carry
if !carried! geq %KHQ_CARRY_COUNT% goto done
set /a carried+=1
rem Gone since Khandaq listed it, as a lock it removes when it quits: there is nothing to carry.
if not exist "!KHQ_OLD!\!KHQ_CARRY_%carried%!" goto carry
set /a tries=0
:carry_again
move "!KHQ_OLD!\!KHQ_CARRY_%carried%!" "!KHQ_ROOT!\!KHQ_CARRY_%carried%!" >nul 2>nul
if not errorlevel 1 goto carry
rem Held for a moment, by a virus scanner or a sync client: tried again for ten seconds.
set /a tries+=1
if !tries! geq 10 goto carry_back
"%SystemRoot%\System32\PING.EXE" -n 2 127.0.0.1 >nul
goto carry_again

:carry_back
rem Rollback: what was carried goes back, then the old folder takes its place again.
set /a back=0
:carry_back_next
if !back! geq %KHQ_CARRY_COUNT% goto check_back
set /a back+=1
set /a tries=0
:carry_back_again
if not exist "!KHQ_ROOT!\!KHQ_CARRY_%back%!" goto carry_back_next
if exist "!KHQ_OLD!\!KHQ_CARRY_%back%!" goto carry_back_next
move "!KHQ_ROOT!\!KHQ_CARRY_%back%!" "!KHQ_OLD!\!KHQ_CARRY_%back%!" >nul 2>nul
if not errorlevel 1 goto carry_back_next
set /a tries+=1
if !tries! geq 10 goto carry_back_next
"%SystemRoot%\System32\PING.EXE" -n 2 127.0.0.1 >nul
goto carry_back_again

:check_back
rem Anything carried that is still in the new folder is the person's: that folder is kept.
set /a back=0
:check_back_next
if !back! geq %KHQ_CARRY_COUNT% goto remove_new
set /a back+=1
if exist "!KHQ_ROOT!\!KHQ_CARRY_%back%!" set /a kept=1
goto check_back_next

:remove_new
set /a tries=0
:remove_new_again
move "!KHQ_ROOT!" "!KHQ_STAGING!" >nul 2>nul
if not errorlevel 1 goto restore_old
set /a tries+=1
if !tries! geq 10 goto old_elsewhere
"%SystemRoot%\System32\PING.EXE" -n 2 127.0.0.1 >nul
goto remove_new_again

:restore_old
rem Rollback: the old folder takes its place again and starts. A folder still under that name would
rem take the old one inside it rather than give it the name.
if exist "!KHQ_ROOT!" goto old_elsewhere
move "!KHQ_OLD!" "!KHQ_ROOT!" >nul 2>nul
if errorlevel 1 goto old_elsewhere
if !kept! neq 0 goto keep_new
rd /s /q "!KHQ_STAGING!" >nul 2>nul
start "" /D "!KHQ_ROOT!" "!KHQ_ROOT!\!KHQ_EXE!"
exit /b 1

:keep_new
rem Something of the person's could not leave the new folder: it stays beside the copy, and the
rem note says where to look.
if defined KHQ_NOTE start "" "!KHQ_NOTE!"
start "" /D "!KHQ_ROOT!" "!KHQ_ROOT!\!KHQ_EXE!"
exit /b 1

:old_elsewhere
rem The old copy could not go back under its name; it still works where it is. Nothing is removed,
rem and the note says where everything is.
if defined KHQ_NOTE start "" "!KHQ_NOTE!"
start "" /D "!KHQ_OLD!" "!KHQ_OLD!\!KHQ_EXE!"
exit /b 1

:done
copy /y nul "!KHQ_OLD!\khandaq-update-old" >nul 2>nul
start "" /D "!KHQ_ROOT!" "!KHQ_ROOT!\!KHQ_EXE!"
exit /b 0
)script";

/**
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): the helper of macOS and Linux, one POSIX sh script with
 * three steps (unixScript). The paths come as arguments and only ever stand in double quotes;
 * nothing is evaluated.
 */
constexpr char unixHelper[] = R"script(#!/bin/sh
# Khandaq update helper for macOS and Linux. Khandaq runs it as /bin/sh -c with:
# $1 the step: swap (as the person), elevated (as root, after the system asked), reopen (as the
# person); $2 mac or linux, $3 Khandaq's process, $4 the copy, $5 the new copy, $6 where the copy
# goes aside, $7 the folder the new copy is unpacked into, $8 the program (in Contents/MacOS, or the
# launcher), $9 what opens a bundle (/usr/bin/open). Then for swap the names to carry; for elevated
# the archive, its SHA-256 and the names to carry; for reopen the process of the swap.
PATH=/usr/bin:/bin:/usr/sbin:/sbin
export PATH
umask 022
step="$1"
platform="$2"
pid="$3"
app="$4"
staged="$5"
old="$6"
staging="$7"
program="$8"
opener="$9"
shift 9
inner=""
if [ "$platform" = mac ]; then
    inner="/Contents/MacOS"
fi
work=""

# A process of the same person answers kill -0, which works everywhere, ps not in a sandbox. Root's
# swap is another's to the person: kill -0 cannot tell it from one gone, /proc or ps can.
alive() {
    if kill -0 "$1" 2> /dev/null; then
        return 0
    fi
    if [ -d /proc/self ]; then
        [ -d "/proc/$1" ]
    else
        ps -p "$1" > /dev/null 2>&1
    fi
}

# Waits until process $1 has ended, at most $2 half seconds.
wait_for() {
    waited=0
    while alive "$1"; do
        waited=$((waited + 1))
        if [ "$waited" -ge "$2" ]; then
            return 1
        fi
        sleep 0.5
    done
    return 0
}

# An entry of that name, a link that leads nowhere included.
there() {
    [ -e "$1" ] || [ -L "$1" ]
}

holds_program() {
    if [ "$platform" = mac ]; then
        [ -f "$1/Contents/Info.plist" ]
    else
        [ -f "$1/$program" ]
    fi
}

# Starts the copy in $1 and ends: a bundle in its place as the person opens it, an old bundle under
# its hidden name by its program, a Linux folder by its launcher.
start() {
    if [ "$platform" = mac ]; then
        if [ "$1" = "$app" ]; then
            exec "$opener" "$app"
        fi
        exec "$1/Contents/MacOS/$program"
    fi
    exec "$1/$program"
}

digest() {
    if [ -x /usr/bin/sha256sum ]; then
        /usr/bin/sha256sum < "$1"
    elif [ -x /sbin/sha256sum ]; then
        /sbin/sha256sum < "$1"
    else
        /usr/bin/shasum -a 256 < "$1"
    fi
}

# Rollback once a name could not be carried: what was carried goes back, the new copy goes back
# where it was unpacked and the old copy takes its place again. The new copy is marked first:
# anything of the person's that cannot leave it keeps it, and no cleaning removes it.
carry_back() {
    if [ "$platform" = mac ]; then
        : > "$staging/khandaq-update-kept"
    else
        : > "$app/khandaq-update-kept"
    fi
    kept=0
    for name in "$@"; do
        if ! there "$app$inner/$name" || there "$old$inner/$name"; then
            continue
        fi
        mv "$app$inner/$name" "$old$inner/$name" || kept=1
    done
    if ! mv "$app" "$staged"; then
        copy="$old"
        return
    fi
    if ! mv "$old" "$app"; then
        copy="$old"
        return
    fi
    if [ "$kept" -eq 0 ]; then
        rm -rf "$staging"
    fi
}

# Puts the new copy in place and carries the names given. Sets copy to the copy to start; 0 when the
# new one is in place.
swap() {
    copy="$app"
    if [ "$platform" = mac ]; then
        xattr -dr com.apple.quarantine "$staged" > /dev/null 2>&1
    fi
    # mv into a folder that is there would put the copy inside it rather than rename it.
    if there "$old" || ! mv "$app" "$old"; then
        rm -rf "$staging"
        return 1
    fi
    if there "$app" || ! mv "$staged" "$app"; then
        # Rollback: the old copy takes its place again.
        if ! there "$app" && mv "$old" "$app"; then
            rm -rf "$staging"
            return 1
        fi
        copy="$old"
        return 1
    fi
    for name in "$@"; do
        # Gone since Khandaq listed it (a lock it removed as it quit), or the new copy has one too.
        if ! there "$old$inner/$name" || there "$app$inner/$name"; then
            continue
        fi
        if ! mv "$old$inner/$name" "$app$inner/$name"; then
            carry_back "$@"
            return 1
        fi
    done
    rm -rf "$staging"
    return 0
}

fail() {
    if [ -n "$work" ]; then
        rm -rf "$work"
    fi
    rm -rf "$staging"
    exit "$1"
}

if [ "$step" = swap ]; then
    if ! wait_for "$pid" 240; then
        # Khandaq did not quit: nothing was touched.
        rm -rf "$staging"
        exit 1
    fi
    if swap "$@"; then
        : > "$old/khandaq-update-old"
    fi
    start "$copy"
    exit 1
fi

if [ "$step" = elevated ]; then
    archive="$1"
    sum="$2"
    shift 2
    # Made now, by root: mkdir fails when the name is taken, so nothing put there before is used.
    mkdir "$staging" || exit 5
    work="$(mktemp -d)" || fail 5
    # The archive Khandaq checked is copied where only root writes and checked again there: what is
    # unpacked is what the signed manifest names, whatever happens to the download meanwhile.
    cp "$archive" "$work/archive" || fail 5
    digest "$work/archive" > "$work/sum" || fail 5
    read -r got rest < "$work/sum"
    if [ "$got" != "$sum" ]; then
        fail 3
    fi
    if [ "$platform" = mac ]; then
        ditto -x -k "$work/archive" "$staging" || fail 4
        count=0
        for entry in "$staging"/*.app; do
            if [ -d "$entry" ]; then
                staged="$entry"
                count=$((count + 1))
            fi
        done
        if [ "$count" -ne 1 ]; then
            fail 4
        fi
    else
        tar -xzf "$work/archive" -C "$staging" --no-same-owner || fail 4
        staged="$staging"
    fi
    holds_program "$staged" || fail 4
    # The new copy belongs to whoever the copy belongs to.
    ls -ldn "$app" > "$work/owner" || fail 5
    read -r mode links uid gid rest < "$work/owner"
    chown -R "$uid:$gid" "$staging" || fail 5
    rm -rf "$work"
    work=""
    (
        trap '' HUP
        # The quit may wait for a call, a voice recording or a file transfer, and the person for the
        # question: two hours.
        if ! wait_for "$pid" 14400; then
            rm -rf "$staging"
            exit 1
        fi
        # Nothing of the old copy is left for the person to clean: they may not be able to.
        if swap "$@"; then
            rm -rf "$old"
        fi
    ) < /dev/null > /dev/null 2>&1 &
    echo "$!"
    exit 0
fi

if [ "$step" = reopen ]; then
    swapper="$1"
    if ! wait_for "$pid" 14400; then
        exit 1
    fi
    wait_for "$swapper" 1200
    # Root removes the folder it unpacked into once the swap is done or given up: a second sign, for
    # when ps cannot be run.
    waited=0
    while [ -e "$staging" ] && [ "$waited" -lt 120 ]; do
        waited=$((waited + 1))
        sleep 0.5
    done
    if holds_program "$app"; then
        start "$app"
    fi
    if holds_program "$old"; then
        start "$old"
    fi
    exit 1
fi
exit 2
)script";

bool isProgram(const QFileInfo& entry)
{
    const QString suffix = entry.suffix();
    return entry.isFile()
           && (suffix.compare(QLatin1String("exe"), Qt::CaseInsensitive) == 0
               || suffix.compare(QLatin1String("dll"), Qt::CaseInsensitive) == 0);
}

/** The lock of a profile (ProfileLocker): there while Khandaq runs, removed as it quits, and of no
 * use to anyone once it has. */
bool isLock(const QFileInfo& entry)
{
    return entry.isFile() && entry.suffix().compare(QLatin1String("lock"), Qt::CaseInsensitive) == 0;
}

QFileInfoList everything(const QString& dir)
{
    return QDir(dir).entryInfoList(QDir::AllEntries | QDir::Hidden | QDir::System
                                       | QDir::NoDotAndDotDot,
                                   QDir::Name);
}

bool present(const QString& dir, const QString& name)
{
    const QFileInfo entry(QDir(dir).filePath(name));
    return entry.exists() || entry.isSymLink();
}

/** Nothing of the person's is left in an old Windows folder: only programs, libraries, locks, the
 * marker and names the current folder has as well. */
bool onlyProgramsLeft(const QString& old, const QString& root)
{
    for (const QFileInfo& entry : everything(old)) {
        const QString name = entry.fileName();
        if (name == QLatin1String(UpdatePlatform::oldMarker) || isProgram(entry) || isLock(entry)
            || present(root, name)) {
            continue;
        }
        return false;
    }
    return true;
}

/**
 * An unpacked Windows folder holds what came out of the release zip and nothing else: programs and
 * libraries, in folders of their own. A rollback that could not move something of the person's back
 * leaves it in there, so the names of the current folder say nothing here: the person may have made
 * a new profile of the same name since. A link of any kind is not followed and keeps the folder.
 */
bool onlyProgramFiles(const QString& dir, int depth)
{
    constexpr int deepest = 8;
    if (depth > deepest) {
        return false;
    }
    for (const QFileInfo& entry : everything(dir)) {
        if (entry.isSymLink()) {
            return false;
        }
        if (entry.isDir()) {
            if (!onlyProgramFiles(entry.absoluteFilePath(), depth + 1)) {
                return false;
            }
            continue;
        }
        if (!isProgram(entry) && !isLock(entry)) {
            return false;
        }
    }
    return true;
}
} // namespace

namespace UpdatePlatform {

QString key(Kind kind)
{
    switch (kind) {
    case Kind::None:
        break;
    case Kind::WindowsInstaller:
        return QStringLiteral("windows-x86_64-installer");
    case Kind::WindowsZip:
        return QStringLiteral("windows-x86_64-zip");
    case Kind::MacZip:
        return QStringLiteral("macos-zip");
    case Kind::LinuxDeb:
        return QStringLiteral("linux-deb-amd64");
    case Kind::LinuxPortable:
        return QStringLiteral("linux-portable-x86_64");
    }
    return {};
}

QString platformOf(Kind kind)
{
    switch (kind) {
    case Kind::None:
        break;
    case Kind::WindowsInstaller:
    case Kind::WindowsZip:
        return QStringLiteral("windows");
    case Kind::MacZip:
        return QStringLiteral("macos");
    case Kind::LinuxDeb:
    case Kind::LinuxPortable:
        return QStringLiteral("linux");
    }
    return {};
}

QString channelOf(Kind kind)
{
    switch (kind) {
    case Kind::None:
        break;
    case Kind::WindowsInstaller:
        return QStringLiteral("installer");
    case Kind::WindowsZip:
    case Kind::MacZip:
        return QStringLiteral("zip");
    case Kind::LinuxDeb:
        return QStringLiteral("deb");
    case Kind::LinuxPortable:
        return QStringLiteral("portable");
    }
    return {};
}

Layout detect(const QString& applicationDir)
{
    Layout layout;
#if defined(Q_OS_WIN) && defined(Q_PROCESSOR_X86_64)
    // The installer puts the program in bin, with uninstall.exe beside bin.
    const QDir program(applicationDir);
    if (program.dirName().compare(QLatin1String("bin"), Qt::CaseInsensitive) == 0
        && QFileInfo::exists(program.absoluteFilePath(QStringLiteral("../uninstall.exe")))) {
        layout.kind = Kind::WindowsInstaller;
        layout.root = QDir::cleanPath(program.absoluteFilePath(QStringLiteral("..")));
    } else {
        layout.kind = Kind::WindowsZip;
        layout.root = QDir::cleanPath(program.absolutePath());
    }
#elif defined(Q_OS_MACOS) && defined(Q_PROCESSOR_ARM_64)
    // .../Khandaq.app/Contents/MacOS
    QDir bundle(applicationDir);
    if (bundle.dirName() == QLatin1String("MacOS") && bundle.cdUp()
        && bundle.dirName() == QLatin1String("Contents") && bundle.cdUp()
        && bundle.dirName().endsWith(QLatin1String(".app"), Qt::CaseInsensitive)) {
        layout.kind = Kind::MacZip;
        layout.root = QDir::cleanPath(bundle.absolutePath());
    }
#elif defined(Q_OS_LINUX) && defined(Q_PROCESSOR_X86_64)
    if (qEnvironmentVariableIsSet("APPIMAGE") || qEnvironmentVariableIsSet("SNAP")
        || QFileInfo::exists(QStringLiteral("/.flatpak-info"))) {
        return layout;
    }
    // scripts/build-linux-deb.sh installs into /opt/khandaq; the portable folder runs khandaq.bin
    // through its khandaq launcher.
    const QDir program(applicationDir);
    const QString canonical = QFileInfo(applicationDir).canonicalFilePath();
    if (canonical == QLatin1String("/opt/khandaq")
        && QFileInfo::exists(QStringLiteral("/var/lib/dpkg/info/khandaq-messenger.list"))) {
        layout.kind = Kind::LinuxDeb;
        layout.root = canonical;
    } else if (QFileInfo::exists(program.filePath(QStringLiteral("khandaq.bin")))
               && QFileInfo::exists(program.filePath(QStringLiteral("khandaq")))) {
        layout.kind = Kind::LinuxPortable;
        layout.root = QDir::cleanPath(program.absolutePath());
    }
#else
    std::ignore = applicationDir;
#endif
    return layout;
}

QString installerArguments(qint64 pid, const QString& installDir)
{
    return QStringLiteral("/S /UPDATE /WAITPID=%1 /D=%2")
        .arg(QString::number(pid), QDir::toNativeSeparators(QDir::cleanPath(installDir)));
}

Swap plan(Kind kind, const QString& root, qint64 stamp)
{
    Swap swap;
    const QFileInfo copy(QDir::cleanPath(root));
    const QString parent = copy.absolutePath();
    const QString name = copy.fileName();
    const QString number = QString::number(stamp);
    swap.root = copy.absoluteFilePath();
    if (kind == Kind::MacZip) {
        // Hidden beside the bundle, and not bundles themselves, so Finder and Launch Services
        // leave them alone.
        swap.staging = parent + QStringLiteral("/.") + name + QStringLiteral(".update-") + number;
        swap.staged = swap.staging + QLatin1Char('/') + name;
        swap.old = parent + QStringLiteral("/.") + name + QStringLiteral(".old-") + number;
    } else {
        swap.staging = parent + QLatin1Char('/') + name + QStringLiteral(".update-") + number;
        swap.staged = swap.staging;
        swap.old = parent + QLatin1Char('/') + name + QStringLiteral(".old-") + number;
        swap.executable =
            QLatin1String(kind == Kind::LinuxPortable ? linuxLauncher : windowsExecutable);
    }
    return swap;
}

QStringList carriedNames(const QString& root, const QString& staged)
{
    QStringList names;
    for (const QFileInfo& entry : everything(root)) {
        const QString name = entry.fileName();
        // A lock listed now, while Khandaq runs, is gone by the time the helper would move it.
        if ((!staged.isEmpty() && present(staged, name)) || isProgram(entry) || isLock(entry)) {
            continue;
        }
        names.append(name);
    }
    return names;
}

QString windowsScript()
{
    QString script = QString::fromLatin1(windowsHelper);
    script.replace(QLatin1Char('\n'), QStringLiteral("\r\n"));
    return script;
}

QStringList windowsEnvironment(const Swap& swap, qint64 pid, const QString& note)
{
    QStringList variables{
        QStringLiteral("KHQ_PID=") + QString::number(pid),
        QStringLiteral("KHQ_ROOT=") + QDir::toNativeSeparators(swap.root),
        QStringLiteral("KHQ_STAGING=") + QDir::toNativeSeparators(swap.staging),
        QStringLiteral("KHQ_OLD=") + QDir::toNativeSeparators(swap.old),
        QStringLiteral("KHQ_EXE=") + swap.executable,
        QStringLiteral("KHQ_CARRY_COUNT=") + QString::number(swap.carried.size()),
    };
    for (int i = 0; i < swap.carried.size(); ++i) {
        variables.append(QStringLiteral("KHQ_CARRY_%1=").arg(i + 1) + swap.carried.at(i));
    }
    if (!note.isEmpty()) {
        variables.append(QStringLiteral("KHQ_NOTE=") + QDir::toNativeSeparators(note));
    }
    return variables;
}

QByteArray windowsNote(const Swap& swap, const QString& intro, const QString& action)
{
    const QString lineEnd = QStringLiteral("\r\n");
    const QString text = intro + lineEnd + lineEnd + QDir::toNativeSeparators(swap.root) + lineEnd
                         + QDir::toNativeSeparators(swap.old) + lineEnd
                         + QDir::toNativeSeparators(swap.staging) + lineEnd + lineEnd + action
                         + lineEnd;
    return QByteArray("\xEF\xBB\xBF") + text.toUtf8();
}

QString unixScript()
{
    return QString::fromLatin1(unixHelper);
}

QStringList unixArguments(Step step, Kind kind, const Swap& swap, qint64 pid, const QString& opener,
                          const QStringList& rest)
{
    QString name;
    switch (step) {
    case Step::Swap:
        name = QStringLiteral("swap");
        break;
    case Step::Elevated:
        name = QStringLiteral("elevated");
        break;
    case Step::Reopen:
        name = QStringLiteral("reopen");
        break;
    }
    return QStringList{QStringLiteral("-c"),
                       unixScript(),
                       QStringLiteral("khandaq-update"),
                       name,
                       kind == Kind::MacZip ? QStringLiteral("mac") : QStringLiteral("linux"),
                       QString::number(pid),
                       swap.root,
                       swap.staged,
                       swap.old,
                       swap.staging,
                       swap.executable,
                       opener}
           + rest;
}

QString shellQuoted(const QString& word)
{
    static const QRegularExpression plain(QStringLiteral("\\A[A-Za-z0-9_./+-]+\\z"));
    if (plain.match(word).hasMatch()) {
        return word;
    }
    QString quoted = word;
    quoted.replace(QLatin1Char('\''), QStringLiteral("'\\''"));
    return QLatin1Char('\'') + quoted + QLatin1Char('\'');
}

QString shellLine(const QString& program, const QStringList& arguments)
{
    QStringList words{shellQuoted(program)};
    for (const QString& argument : arguments) {
        words.append(shellQuoted(argument));
    }
    return words.join(QLatin1Char(' '));
}

QStringList osascriptArguments(const QString& line, const QString& prompt)
{
    // The line and the words reach the script as its arguments, never as AppleScript source.
    return {QStringLiteral("-e"), QStringLiteral("on run argv"), QStringLiteral("-e"),
            QStringLiteral("do shell script (item 1 of argv) with prompt (item 2 of argv) with "
                           "administrator privileges"),
            QStringLiteral("-e"), QStringLiteral("end run"), QStringLiteral("--"), line, prompt};
}

Answer elevatedAnswer(Kind kind, int exitCode, const QByteArray& errorOutput)
{
    if (exitCode == 0) {
        return Answer::Started;
    }
    int code = exitCode;
    if (kind == Kind::MacZip) {
        // "execution error: <words> (<number>)": the number is the exit code of the step, or the
        // error of the question.
        static const QRegularExpression number(QStringLiteral("\\((-?[0-9]+)\\)\\s*\\z"));
        const QRegularExpressionMatch match = number.match(QString::fromUtf8(errorOutput));
        if (!match.hasMatch()) {
            return Answer::Failed;
        }
        code = match.captured(1).toInt();
        switch (code) {
        case -128:   // the person cancelled
        case -60005: // errAuthorizationDenied: not an administrator's name and password
        case -60006: // errAuthorizationCanceled
            return Answer::Declined;
        case -60007: // errAuthorizationInteractionNotAllowed: no way to ask
            return Answer::NoAgent;
        default:
            break;
        }
    } else {
        if (code == 126) {
            return Answer::Declined;
        }
        if (code == 127) {
            return Answer::NoAgent;
        }
    }
    if (code == 3) {
        return Answer::Integrity;
    }
    if (code == 4) {
        return Answer::Unpack;
    }
    return Answer::Failed;
}

qint64 swapProcess(const QByteArray& output)
{
    bool number = false;
    const qint64 process = QString::fromLatin1(output).trimmed().toLongLong(&number);
    return number && process > 1 ? process : 0;
}

Place inspect(const QString& root)
{
    Place place;
    const QFileInfo copy(QDir::cleanPath(root));
    const QFileInfo parent(copy.absolutePath());
    place.found = copy.isDir() && parent.isDir();
    if (!place.found) {
        return place;
    }
    place.parentWritable = parent.isWritable();
    place.writable = copy.isWritable();
#if defined(Q_OS_UNIX)
    place.owned = copy.ownerId() == static_cast<uint>(::geteuid());
#else
    place.owned = true;
#endif
#if defined(Q_OS_WIN)
    place.reserved = underProgramFiles(copy.absoluteFilePath());
#endif
    // A translocated copy runs from a read-only image of its download. The volume is asked
    // directly: QStorageInfo of Qt 5 calls a folder of the Data volume of macOS read-only, as it
    // takes the sealed system volume for its root.
    place.readOnly = copy.absoluteFilePath().contains(QLatin1String("/AppTranslocation/"));
#if defined(Q_OS_UNIX)
    struct statvfs volume;
    if (::statvfs(QFile::encodeName(copy.absoluteFilePath()).constData(), &volume) == 0
        && (volume.f_flag & ST_RDONLY)) {
        place.readOnly = true;
    }
#endif
    return place;
}

Route route(Kind kind, const Place& place, bool canElevate)
{
    if (!place.found || place.readOnly) {
        return Route::Manual;
    }
    switch (kind) {
    case Kind::WindowsZip:
        return place.parentWritable && !place.reserved ? Route::Own : Route::Manual;
    case Kind::MacZip:
    case Kind::LinuxPortable:
        if (place.parentWritable && place.owned && place.writable) {
            return Route::Own;
        }
        return canElevate ? Route::Elevated : Route::Manual;
    case Kind::None:
    case Kind::WindowsInstaller:
    case Kind::LinuxDeb:
        break;
    }
    return Route::Manual;
}

QStringList leftovers(Kind kind, const QString& root)
{
    QStringList found;
    if (kind != Kind::WindowsZip && kind != Kind::MacZip && kind != Kind::LinuxPortable) {
        return found;
    }
    const QFileInfo copy(QDir::cleanPath(root));
    const QString prefix =
        (kind == Kind::MacZip ? QStringLiteral(".") : QString()) + copy.fileName();
    const QRegularExpression ours(
        QStringLiteral("\\A%1\\.(old|update)-[0-9]+\\z").arg(QRegularExpression::escape(prefix)),
        kind == Kind::WindowsZip ? QRegularExpression::CaseInsensitiveOption
                                 : QRegularExpression::NoPatternOption);
    const QFileInfoList siblings = QDir(copy.absolutePath())
                                       .entryInfoList(QDir::Dirs | QDir::Hidden | QDir::NoSymLinks
                                                      | QDir::NoDotAndDotDot);
    for (const QFileInfo& sibling : siblings) {
        const QRegularExpressionMatch match = ours.match(sibling.fileName());
        if (!match.hasMatch()) {
            continue;
        }
        const QString path = sibling.absoluteFilePath();
        // KHANDAQ (13.12.2026, UPDATES.md 9.1): the macOS and Linux helper carries all of the
        // person's or marks what it could not put back.
        // ("unix" and "linux" are macros of GCC on Linux.)
        const bool byMarkers = kind != Kind::WindowsZip;
        if (match.captured(1) == QLatin1String("update")) {
            // An unpacked copy is kept when a rollback left something of the person's in it.
            if (byMarkers ? !present(path, QLatin1String(keptMarker)) : onlyProgramFiles(path, 0)) {
                found.append(path);
            }
        } else if (present(path, QLatin1String(oldMarker))
                   && (byMarkers || onlyProgramsLeft(path, copy.absoluteFilePath()))) {
            found.append(path);
        }
    }
    return found;
}

} // namespace UpdatePlatform
