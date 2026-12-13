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

#include <QByteArray>
#include <QString>
#include <QStringList>

/**
 * KHANDAQ (0.2.66): how this copy of Khandaq was installed, and how a new one takes its place.
 *
 * The Windows installer is run again, silently and elevated, over the installed copy. A portable
 * Windows folder and a macOS bundle are swapped by a small script that waits for Khandaq to quit,
 * moves the old copy aside, moves the new one in, keeps the old one if anything fails and starts
 * whichever copy is in place. Linux is left to the package manager or to the person: the verified
 * file is kept and shown. Nothing here downloads or decides; it only names and writes.
 *
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): a portable macOS bundle and the portable Linux folder are
 * swapped too, the person's entries carried across by name as a portable Windows folder's are; a
 * copy that is not the person's to replace (a bundle of another owner, a folder they cannot write
 * in) is swapped by the same script run once as root, after the system's own question (osascript on
 * macOS, pkexec on Linux). The paths reach the script only as quoted arguments.
 */
namespace UpdatePlatform {

enum class Kind
{
    None,
    WindowsInstaller,
    WindowsZip,
    MacZip,
    LinuxDeb,
    LinuxPortable,
};

struct Layout
{
    Kind kind = Kind::None;
    /** The copy that is replaced: the install folder (over bin), the portable folder or the .app
     * bundle; the folder the program is in on Linux. */
    QString root;
};

/** The manifest's platform key for a kind; empty for None. */
QString key(Kind kind);
/** KHANDAQ (task 15): the platform and the channel of a kind in khandaq-update.json
 * ("linux", "deb"); empty for None. */
QString platformOf(Kind kind);
QString channelOf(Kind kind);

/**
 * The layout of the copy whose executable lies in applicationDir. Only the kinds a release is
 * published for count: x86-64 Windows and Linux, and arm64 macOS, which is what khandaq-macos.zip
 * holds. Flatpak, Snap and AppImage copies are updated by what installed them.
 */
Layout detect(const QString& applicationDir);

/**
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): what decides how a copy can be replaced, read from the file
 * system.
 */
struct Place
{
    /** The copy and the folder it is in are folders. */
    bool found = false;
    /** Khandaq can make, rename and remove entries in the folder the copy is in. */
    bool parentWritable = false;
    /** The copy belongs to the person Khandaq runs as (always so on Windows). */
    bool owned = false;
    /** Khandaq can write in the copy itself. */
    bool writable = false;
    /** The copy is on a volume nothing can write: a disk image, or a macOS copy that runs
     * translocated from a read-only image of its download. */
    bool readOnly = false;
    /** Windows: under Program Files, which belongs to an installer. */
    bool reserved = false;
};

/** KHANDAQ (13.12.2026, UPDATES.md 9.1): how a copy is replaced. */
enum class Route
{
    /** Swapped by the person's own rights, with no question. */
    Own,
    /** Swapped by the script run once as root, after the system asked the person (osascript on
     * macOS, pkexec on Linux). */
    Elevated,
    /** The verified file is left to the person. */
    Manual,
};

Place inspect(const QString& root);
/**
 * The route of a copy of kind in place. A Windows zip is swapped only by the person's own rights,
 * and never under Program Files; a macOS bundle or a portable Linux folder by the person's rights
 * when the folder it is in and the copy itself are theirs, else, when the system can ask
 * (canElevate), as root. A copy on a read-only volume, or of any other kind, is Manual (the Windows
 * installer and the Linux package have their own ways).
 */
Route route(Kind kind, const Place& place, bool canElevate);

/** The silent installer's arguments: /D comes last and unquoted, as NSIS requires. */
QString installerArguments(qint64 pid, const QString& installDir);

/** The paths of one swap of a folder or bundle, all next to it, so that every move is a rename. */
struct Swap
{
    /** The copy that is replaced. */
    QString root;
    /** Where the new copy is unpacked. */
    QString staging;
    /** The new copy inside staging: staging itself on Windows and Linux, the bundle in it on
     * macOS. */
    QString staged;
    /** Where the current copy goes. */
    QString old;
    /** The program the helper starts: Khandaq.exe on Windows, the launcher khandaq on Linux, the
     * program in Contents/MacOS on macOS (for an old bundle that runs under its hidden name). */
    QString executable;
    /** What a portable copy holds that the new copy does not (the settings, the profiles), moved
     * into the new one by name: in the folder on Windows and Linux, in Contents/MacOS on macOS. */
    QStringList carried;
};

/** The paths for replacing root, told apart from earlier swaps by stamp. */
Swap plan(Kind kind, const QString& root, qint64 stamp);

/**
 * The names in root that a swap carries into the new copy: everything the new copy (staged) has no
 * entry of the same name for, hidden entries included, except programs and libraries (.exe and
 * .dll), which belong to the old copy, and the locks of profiles (.lock), which Khandaq removes as
 * it quits. With no staged (the copy is unpacked later, as root), every such name: the helper
 * leaves out the ones the new copy has.
 */
QStringList carriedNames(const QString& root, const QString& staged);

/** The file the helper leaves in the old copy once the new one is in place. */
constexpr char oldMarker[] = "khandaq-update-old";
/**
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): the file the macOS and Linux helper leaves in the folder it
 * unpacked into when something of the person's could not leave the new copy in a rollback: that
 * folder is never removed.
 */
constexpr char keptMarker[] = "khandaq-update-kept";

/** The Windows helper (cmd.exe). Pure ASCII with CRLF line ends; the paths reach it only through
 * the environment (windowsEnvironment). */
QString windowsScript();
/** "NAME=value" for each variable the Windows helper reads; note is the text file it opens when the
 * person's files may not all be back in place (windowsNote), none when empty. */
QStringList windowsEnvironment(const Swap& swap, qint64 pid, const QString& note = QString());
/**
 * The text file the Windows helper opens when a rollback could not put everything of the person's
 * back, or the old copy had to stay under another name: intro, the three folders of the swap, one
 * a line, and action. UTF-8 with a byte order mark and CRLF line ends, which every Notepad reads.
 */
QByteArray windowsNote(const Swap& swap, const QString& intro, const QString& action);
/**
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): the macOS and Linux helper, POSIX sh, run as /bin/sh -c
 * with the steps "swap" (as the person: waits for Khandaq to quit, swaps, carries, starts the copy
 * in place), "elevated" (as root: checks the archive again where only root writes, unpacks it
 * beside the copy, gives it the copy's owner, starts the swap in the background, prints that
 * process and ends) and "reopen" (as the person: waits for Khandaq and that process, then starts
 * the copy in place). The paths reach it only as arguments (unixArguments).
 */
QString unixScript();

enum class Step
{
    Swap,
    Elevated,
    Reopen,
};

/**
 * The arguments of /bin/sh for a step: -c, the script, the name it runs under, then what it reads.
 * opener opens a bundle on macOS (/usr/bin/open but in tests); rest is, for Swap, the names to
 * carry; for Elevated, the archive, its SHA-256 in hex and the names to carry; for Reopen, the
 * process of the swap.
 */
QStringList unixArguments(Step step, Kind kind, const Swap& swap, qint64 pid, const QString& opener,
                          const QStringList& rest);

/** A word as the shell reads it back unchanged: as it is when it has only letters, digits and
 * _./+-, else in single quotes. */
QString shellQuoted(const QString& word);
/** The command line that runs program with arguments, every word quoted for the shell. */
QString shellLine(const QString& program, const QStringList& arguments);
/** osascript's arguments that run line as root with the system's question, whose words are prompt.
 */
QStringList osascriptArguments(const QString& line, const QString& prompt);

/** KHANDAQ (13.12.2026, UPDATES.md 9.1): what the system's question and the elevated step came to.
 */
enum class Answer
{
    /** The person said yes and the swap waits for Khandaq to quit. */
    Started,
    /** The person said no. */
    Declined,
    /** The system cannot ask here (pkexec without a polkit agent, or not allowed). */
    NoAgent,
    /** The archive was not the one the signed manifest names when root checked it. */
    Integrity,
    /** The archive did not unpack into a copy of Khandaq. */
    Unpack,
    Failed,
};

/**
 * The answer of osascript (macOS) or pkexec (Linux) for the elevated step, from its exit code and
 * what it wrote to stderr: osascript ends with 1 and names the error number in brackets last
 * (-128: cancelled); pkexec passes the step's exit code on, 126 when the person said no and 127
 * when there was no way to ask.
 */
Answer elevatedAnswer(Kind kind, int exitCode, const QByteArray& errorOutput);
/** The process of the swap that the elevated step printed; 0 when there is none. */
qint64 swapProcess(const QByteArray& output);

/**
 * What earlier swaps of root left next to it and can go: old copies the helper marked once the new
 * one was in place, and unpacked copies a helper never used. An old Windows folder that still holds
 * anything but programs, libraries, locks and names the current folder has too is kept, and so is
 * an unpacked Windows folder that holds anything but programs, libraries and locks: a rollback that
 * could not put the person's files back leaves them there.
 *
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): the same for a portable Linux folder as for a macOS bundle;
 * an unpacked copy the helper marked as kept stays.
 */
QStringList leftovers(Kind kind, const QString& root);

} // namespace UpdatePlatform
