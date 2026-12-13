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

#include "src/net/updatemanifest.h"
#include "src/net/updateplatform.h"

#include <QCryptographicHash>
#include <QDir>
#include <QFile>
#include <QProcess>
#include <QRegularExpression>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#if defined(Q_OS_UNIX)
#include <signal.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

/**
 * KHANDAQ (0.2.66): how a copy of Khandaq is found and replaced. The helper scripts are checked for
 * what makes them safe with any folder name (paths only from the environment or the arguments, and
 * only ever quoted) and for their rollback; on a Unix system the macOS helper is also run on bundles
 * in a folder whose name has spaces, quotes and letters of other languages.
 *
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): the helper of macOS and Linux in its three steps on copies
 * in such a folder: the person's entries carried and put back, the step as root checking, unpacking
 * and swapping by itself (run here as the person, who owns everything it touches), the way a copy
 * is replaced, and what the system's question answered.
 */
class TestUpdatePlatform : public QObject
{
    Q_OBJECT

private slots:
    void keysAreTheManifestPlatforms();
    void installerArgumentsEndWithAnUnquotedFolder();
    void plansEverythingBesideTheCopy();
    void windowsScriptTakesPathsOnlyFromTheEnvironment();
    void windowsScriptRollsBack();
    void windowsScriptKeepsWhatItCannotPutBack();
    void windowsEnvironmentKeepsNamesAsTheyAre();
    void windowsNoteNamesTheFolders();
    void unixScriptTakesPathsOnlyAsQuotedArguments();
    void shellLinesKeepEveryWord();
    void osascriptGetsTheLineAsAnArgument();
    void elevatedAnswersAreWhatTheSystemSaid();
    void routesTheCopyByWhoseItIs();
    void inspectsTheCopy();
    void carriesWhatTheNewFolderDoesNotHave();
    void leftoversAreOnlyWhatTheHelperIsDoneWith();
    void macHelperSwapsTheBundle();
    void macHelperWaitsInASandbox();
    void macHelperRollsBack();
    void macHelperLeavesAnOldCopyAloneWhenItsNameIsTaken();
    void macHelperCarriesAPortableBundle();
    void linuxHelperSwapsAndCarries();
    void helperPutsEverythingBackWhenACarryFails();
    void elevatedStepChecksUnpacksAndSwaps();
    void elevatedStepRefusesWhatItDidNotCheck();
    void reopenWaitsForTheSwap();

private:
    static bool write(const QString& path, const QByteArray& content);
    static QByteArray read(const QString& path);
    /** A bundle at path whose program says words. */
    static bool makeBundle(const QString& path, const QByteArray& words);
    /** A portable Linux folder at path whose launcher writes words into record when it starts. */
    static bool makeFolder(const QString& path, const QByteArray& words, const QString& record);
    /** Runs the swap step of the helper until it ends; false when it did not. opened gets what the
     * opener was given (macOS) or what the launcher that started wrote (Linux). */
    static bool runHelper(const QString& folder, UpdatePlatform::Kind kind,
                          const UpdatePlatform::Swap& swap, const QStringList& names,
                          QString& opened, bool sandboxed = false);
    /** The archive of a copy as a release has it: a zip of the bundle (macOS), a .tar.gz of the
     * folder's entries (Linux). */
    static bool archive(UpdatePlatform::Kind kind, const QString& copy, const QString& file);
    /** A program at path that writes its first argument into record. */
    static bool recorder(const QString& path, const QString& record);
};

namespace {
/** Spaces, quotes, a dollar, an ampersand and Cyrillic and Arabic letters: a folder name a script
 * could take apart if it ever read it as code. */
const QString awkwardName = QStringLiteral("My Apps 'x' $HOME & \u041f\u0440\u0438\u043b \u0628\u0631");
} // namespace

bool TestUpdatePlatform::write(const QString& path, const QByteArray& content)
{
    if (!QDir().mkpath(QFileInfo(path).absolutePath())) {
        return false;
    }
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(content) == content.size();
}

QByteArray TestUpdatePlatform::read(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::ReadOnly) ? file.readAll() : QByteArray();
}

bool TestUpdatePlatform::makeBundle(const QString& path, const QByteArray& words)
{
    return write(path + QStringLiteral("/Contents/Info.plist"), "<plist/>\n")
           && write(path + QStringLiteral("/Contents/MacOS/khandaq"), words);
}

bool TestUpdatePlatform::makeFolder(const QString& path, const QByteArray& words, const QString& record)
{
    const QByteArray launcher = "#!/bin/sh\nprintf '%s' '" + words + "' > '" + record.toUtf8() + "'\n";
    return write(path + QStringLiteral("/khandaq"), launcher)
           && QFile::setPermissions(path + QStringLiteral("/khandaq"),
                                    QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner)
           && write(path + QStringLiteral("/khandaq.bin"), "bin " + words)
           && write(path + QStringLiteral("/lib/libkhandaq.so"), "lib " + words);
}

bool TestUpdatePlatform::recorder(const QString& path, const QString& record)
{
    const QByteArray text = "#!/bin/sh\nprintf '%s' \"$1\" > '" + record.toUtf8() + "'\n";
    return write(path, text)
           && QFile::setPermissions(path, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
}

bool TestUpdatePlatform::archive(UpdatePlatform::Kind kind, const QString& copy, const QString& file)
{
    if (kind == UpdatePlatform::Kind::MacZip) {
        return QProcess::execute(QStringLiteral("/usr/bin/ditto"),
                                 {QStringLiteral("-c"), QStringLiteral("-k"), QStringLiteral("--keepParent"),
                                  copy, file})
               == 0;
    }
    return QProcess::execute(QStringLiteral("tar"),
                             {QStringLiteral("-czf"), file, QStringLiteral("-C"), copy,
                              QStringLiteral("khandaq"), QStringLiteral("khandaq.bin"), QStringLiteral("lib")})
           == 0;
}

bool TestUpdatePlatform::runHelper(const QString& folder, UpdatePlatform::Kind kind,
                                   const UpdatePlatform::Swap& swap, const QStringList& names,
                                   QString& opened, bool sandboxed)
{
    const QString opener = QDir(folder).filePath(QStringLiteral("opener.sh"));
    const QString record = QDir(folder).filePath(QStringLiteral("opened.txt"));
    // In place of /usr/bin/open, which would start what it is given.
    if (!recorder(opener, record)) {
        return false;
    }
    // A process of our own stands for Khandaq: the helper waits until it has ended.
    QProcess khandaq;
    khandaq.start(QStringLiteral("/bin/sleep"), {QStringLiteral("1")});
    if (!khandaq.waitForStarted()) {
        return false;
    }
    QProcess helper;
    const QStringList arguments = UpdatePlatform::unixArguments(
        UpdatePlatform::Step::Swap, kind, swap, khandaq.processId(), opener, names);
    if (sandboxed) {
        // A sandbox of macOS, in which ps cannot be run.
        helper.start(QStringLiteral("/usr/bin/sandbox-exec"),
                     QStringList{QStringLiteral("-p"), QStringLiteral("(version 1)(allow default)"),
                                 QStringLiteral("/bin/sh")}
                         + arguments);
    } else {
        helper.start(QStringLiteral("/bin/sh"), arguments);
    }
    if (!helper.waitForStarted()) {
        return false;
    }
    QTest::qWait(300);
    if (helper.state() != QProcess::Running) {
        // It went on while Khandaq was still running.
        return false;
    }
    // Ended and reaped, so it is gone for the helper.
    if (!khandaq.waitForFinished(10000) || !helper.waitForFinished(20000)) {
        return false;
    }
    opened = QString::fromUtf8(read(record));
    return helper.exitStatus() == QProcess::NormalExit;
}

void TestUpdatePlatform::keysAreTheManifestPlatforms()
{
    using UpdatePlatform::Kind;
    QStringList keys;
    for (const Kind kind : {Kind::WindowsInstaller, Kind::WindowsZip, Kind::MacZip, Kind::LinuxDeb,
                            Kind::LinuxPortable}) {
        keys.append(UpdatePlatform::key(kind));
    }
    QVERIFY(UpdatePlatform::key(Kind::None).isEmpty());
    keys.sort();
    QCOMPARE(keys, UpdateManifest::platformKeys());
}

void TestUpdatePlatform::installerArgumentsEndWithAnUnquotedFolder()
{
    const QString folder = QStringLiteral("C:/Program Files/Khandaq \u041a");
    const QString arguments = UpdatePlatform::installerArguments(4242, folder);
    QCOMPARE(arguments, QStringLiteral("/S /UPDATE /WAITPID=4242 /D=")
                            + QDir::toNativeSeparators(folder));
    // NSIS takes the rest of the line as the folder, spaces and all, and no quotes.
    QVERIFY(!arguments.contains(QLatin1Char('"')));
    QVERIFY(arguments.lastIndexOf(QStringLiteral(" /")) < arguments.indexOf(QStringLiteral("/D=")));
    // A folder with a trailing separator is the same folder.
    QCOMPARE(UpdatePlatform::installerArguments(1, folder + QLatin1Char('/')),
             UpdatePlatform::installerArguments(1, folder));
}

void TestUpdatePlatform::plansEverythingBesideTheCopy()
{
    using UpdatePlatform::Kind;
    // The root of this system: "/" on Linux and macOS, the drive's on Windows, where a path from "/" takes it.
    const QString parent = QDir::rootPath() + QStringLiteral("data/") + awkwardName;
    const UpdatePlatform::Swap windows =
        UpdatePlatform::plan(Kind::WindowsZip, parent + QStringLiteral("/Khandaq/"), 42);
    QCOMPARE(windows.root, parent + QStringLiteral("/Khandaq"));
    QCOMPARE(windows.staging, parent + QStringLiteral("/Khandaq.update-42"));
    QCOMPARE(windows.staged, windows.staging);
    QCOMPARE(windows.old, parent + QStringLiteral("/Khandaq.old-42"));
    QCOMPARE(windows.executable, QStringLiteral("Khandaq.exe"));

    const UpdatePlatform::Swap mac =
        UpdatePlatform::plan(Kind::MacZip, parent + QStringLiteral("/khandaq.app"), 7);
    QCOMPARE(mac.root, parent + QStringLiteral("/khandaq.app"));
    QCOMPARE(mac.staging, parent + QStringLiteral("/.khandaq.app.update-7"));
    QCOMPARE(mac.staged, mac.staging + QStringLiteral("/khandaq.app"));
    QCOMPARE(mac.old, parent + QStringLiteral("/.khandaq.app.old-7"));

    // KHANDAQ (13.12.2026, UPDATES.md 9.1): a portable Linux folder as a Windows one, started by
    // its launcher.
    const UpdatePlatform::Swap folderCopy =
        UpdatePlatform::plan(Kind::LinuxPortable, parent + QStringLiteral("/khandaq"), 8);
    QCOMPARE(folderCopy.staging, parent + QStringLiteral("/khandaq.update-8"));
    QCOMPARE(folderCopy.staged, folderCopy.staging);
    QCOMPARE(folderCopy.old, parent + QStringLiteral("/khandaq.old-8"));
    QCOMPARE(folderCopy.executable, QStringLiteral("khandaq"));
}

void TestUpdatePlatform::windowsScriptTakesPathsOnlyFromTheEnvironment()
{
    const QString script = UpdatePlatform::windowsScript();
    QVERIFY(script.startsWith(QStringLiteral("@echo off\r\n")));
    // ASCII with CRLF line ends throughout, as cmd.exe reads a file in the console code page.
    for (const QChar c : script) {
        QVERIFY(c.unicode() < 0x80);
    }
    QVERIFY(!script.contains(QRegularExpression(QStringLiteral("[^\\r]\\n"))));
    QVERIFY(script.contains(QStringLiteral("setlocal EnableExtensions EnableDelayedExpansion")));
    // A path is read only with delayed expansion, whose value is never parsed again, and only
    // inside quotes; %NAME% is left to numbers.
    for (const char* name : {"KHQ_ROOT", "KHQ_STAGING", "KHQ_OLD", "KHQ_EXE", "KHQ_NOTE"}) {
        QVERIFY2(!script.contains(QStringLiteral("%%1%").arg(QLatin1String(name))), name);
        QVERIFY2(script.contains(QStringLiteral("!%1!").arg(QLatin1String(name))), name);
    }
    QVERIFY(!script.contains(QRegularExpression(QStringLiteral("%KHQ_CARRY_(?!COUNT%)"))));
    const QRegularExpression unquoted(QStringLiteral("(^|[^\"\\\\])!KHQ_(ROOT|STAGING|OLD|NOTE)!"),
                                      QRegularExpression::MultilineOption);
    QVERIFY(!unquoted.match(script).hasMatch());
    // The tools by their full path.
    QVERIFY(script.contains(QStringLiteral("\"%SystemRoot%\\System32\\tasklist.exe\"")));
    QVERIFY(!script.contains(QRegularExpression(QStringLiteral("(^|\\| )(tasklist|find|ping) "),
                                                QRegularExpression::MultilineOption)));
}

void TestUpdatePlatform::windowsScriptRollsBack()
{
    const QString script = UpdatePlatform::windowsScript();
    for (const char* label : {":give_up", ":keep_old", ":carry_again", ":carry_back",
                              ":carry_back_again", ":check_back", ":remove_new",
                              ":remove_new_again", ":restore_old", ":keep_new", ":old_elsewhere",
                              ":done"}) {
        QVERIFY2(script.contains(QLatin1String(label) + QStringLiteral("\r\n")), label);
        // Each one is gone to.
        QVERIFY2(script.contains(QStringLiteral("goto ") + QLatin1String(label).mid(1)
                                 + QStringLiteral("\r\n")),
                 label);
    }
    // A failed move of what is carried puts it back and the old folder in place, which starts.
    const int carryBack = script.indexOf(QStringLiteral(":carry_back\r\n"));
    const int restore = script.indexOf(QStringLiteral(":restore_old\r\n"));
    QVERIFY(carryBack > 0 && restore > carryBack);
    QVERIFY(script.indexOf(QStringLiteral("move \"!KHQ_OLD!\" \"!KHQ_ROOT!\""), restore) > restore);
    // Only the end that put the new copy in place marks the old one for removal.
    QCOMPARE(script.count(QStringLiteral("khandaq-update-old")), 1);
    QVERIFY(script.indexOf(QStringLiteral("khandaq-update-old"))
            > script.indexOf(QStringLiteral(":done\r\n")));
    QCOMPARE(QString::fromLatin1(UpdatePlatform::oldMarker), QStringLiteral("khandaq-update-old"));
}

/** The paragraph of the script that starts at label, up to the next label. */
static QString paragraph(const QString& script, const char* label)
{
    const QString start = QLatin1String(label) + QStringLiteral("\r\n");
    const int from = script.indexOf(start);
    if (from < 0) {
        return {};
    }
    const int to = script.indexOf(QStringLiteral("\r\n:"), from + start.size());
    return script.mid(from, to < 0 ? -1 : to - from);
}

void TestUpdatePlatform::windowsScriptKeepsWhatItCannotPutBack()
{
    const QString script = UpdatePlatform::windowsScript();
    // What is gone since Khandaq listed it (the lock it removes as it quits) is passed over, not
    // taken for a failure that rolls the update back.
    const QString carry = paragraph(script, ":carry");
    QVERIFY(carry.contains(
        QStringLiteral("if not exist \"!KHQ_OLD!\\!KHQ_CARRY_%carried%!\" goto carry\r\n")));
    QVERIFY(paragraph(script, ":carry_again")
                .contains(QStringLiteral("move \"!KHQ_OLD!\\!KHQ_CARRY_%carried%!\" ")));
    // A move held for a moment is tried again, both ways.
    QVERIFY(paragraph(script, ":carry_again").contains(QStringLiteral("goto carry_again\r\n")));
    QVERIFY(paragraph(script, ":carry_back_again").contains(QStringLiteral("goto carry_back_again\r\n")));
    QVERIFY(paragraph(script, ":remove_new_again").contains(QStringLiteral("goto remove_new_again\r\n")));

    // Whatever carried is still in the new folder keeps that folder.
    const int initial = script.indexOf(QStringLiteral("set /a kept=0\r\n"));
    QVERIFY(initial > 0 && initial < script.indexOf(QStringLiteral(":wait_for_quit\r\n")));
    QVERIFY(paragraph(script, ":check_back_next")
                .contains(QStringLiteral("if exist \"!KHQ_ROOT!\\!KHQ_CARRY_%back%!\" set /a kept=1\r\n")));
    const QString restore = paragraph(script, ":restore_old");
    // A folder still under the name of the copy would take the old one inside it.
    const int guard = restore.indexOf(QStringLiteral("if exist \"!KHQ_ROOT!\" goto old_elsewhere\r\n"));
    QVERIFY(guard > 0 && guard < restore.indexOf(QStringLiteral("move \"!KHQ_OLD!\" \"!KHQ_ROOT!\"")));
    const int keep = restore.indexOf(QStringLiteral("if !kept! neq 0 goto keep_new\r\n"));
    QVERIFY(keep > 0 && keep < restore.indexOf(QStringLiteral("rd /s /q")));
    // The unpacked folder is removed only where it holds nothing but the download: before anything
    // is carried, and once everything carried is back.
    QCOMPARE(script.count(QStringLiteral("rd /s /q \"!KHQ_STAGING!\"")), 3);
    QCOMPARE(script.count(QStringLiteral("rd ")), 3);
    for (const char* label : {":give_up", ":keep_old", ":restore_old"}) {
        QVERIFY2(paragraph(script, label).contains(QStringLiteral("rd /s /q \"!KHQ_STAGING!\"")), label);
    }
    // Where the person's files may be elsewhere, the note says where, and nothing is removed.
    for (const char* label : {":keep_new", ":old_elsewhere"}) {
        const QString end = paragraph(script, label);
        QVERIFY2(end.contains(QStringLiteral("if defined KHQ_NOTE start \"\" \"!KHQ_NOTE!\"\r\n")), label);
        QVERIFY2(!end.contains(QStringLiteral("rd ")) && !end.contains(QStringLiteral("del ")), label);
        QVERIFY2(end.contains(QStringLiteral("exit /b 1")), label);
    }
    QCOMPARE(script.count(QStringLiteral("!KHQ_NOTE!")), 2);
}

void TestUpdatePlatform::windowsEnvironmentKeepsNamesAsTheyAre()
{
    UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::WindowsZip,
                                                     QStringLiteral("C:/") + awkwardName + QStringLiteral("/Khandaq"),
                                                     9);
    swap.carried = QStringList{QStringLiteral("khandaq.ini"), QStringLiteral("100% & !done! ^x")};
    const QStringList variables = UpdatePlatform::windowsEnvironment(swap, 4242);
    QVERIFY(variables.contains(QStringLiteral("KHQ_PID=4242")));
    QVERIFY(variables.contains(QStringLiteral("KHQ_ROOT=") + QDir::toNativeSeparators(swap.root)));
    QVERIFY(variables.contains(QStringLiteral("KHQ_STAGING=") + QDir::toNativeSeparators(swap.staging)));
    QVERIFY(variables.contains(QStringLiteral("KHQ_OLD=") + QDir::toNativeSeparators(swap.old)));
    QVERIFY(variables.contains(QStringLiteral("KHQ_EXE=Khandaq.exe")));
    QVERIFY(variables.contains(QStringLiteral("KHQ_CARRY_COUNT=2")));
    QVERIFY(variables.contains(QStringLiteral("KHQ_CARRY_1=khandaq.ini")));
    QVERIFY(variables.contains(QStringLiteral("KHQ_CARRY_2=100% & !done! ^x")));
    QVERIFY(!variables.join(QLatin1Char('\n')).contains(QStringLiteral("KHQ_NOTE")));
    const QString note = QStringLiteral("C:/Temp/") + awkwardName + QStringLiteral("/khandaq-update-note.txt");
    QVERIFY(UpdatePlatform::windowsEnvironment(swap, 4242, note)
                .contains(QStringLiteral("KHQ_NOTE=") + QDir::toNativeSeparators(note)));
}

void TestUpdatePlatform::windowsNoteNamesTheFolders()
{
    const UpdatePlatform::Swap swap = UpdatePlatform::plan(
        UpdatePlatform::Kind::WindowsZip, QStringLiteral("C:/") + awkwardName + QStringLiteral("/Khandaq"), 5);
    const QString intro = QStringLiteral("\u041d\u0435 \u0432\u0441\u0451 \u043d\u0430 \u043c\u0435\u0441\u0442\u0435:");
    const QString action = QStringLiteral("\u0417\u0430\u043a\u0440\u043e\u0439\u0442\u0435 Khandaq.");
    const QByteArray note = UpdatePlatform::windowsNote(swap, intro, action);
    // A byte order mark, so that Notepad reads UTF-8 on every Windows.
    QVERIFY(note.startsWith("\xEF\xBB\xBF"));
    const QString text = QString::fromUtf8(note.mid(3));
    QVERIFY(!text.contains(QRegularExpression(QStringLiteral("[^\\r]\\n"))));
    QCOMPARE(text.split(QStringLiteral("\r\n")),
             (QStringList{intro, QString(), QDir::toNativeSeparators(swap.root),
                          QDir::toNativeSeparators(swap.old), QDir::toNativeSeparators(swap.staging),
                          QString(), action, QString()}));
}

void TestUpdatePlatform::unixScriptTakesPathsOnlyAsQuotedArguments()
{
    const QString script = UpdatePlatform::unixScript();
    QVERIFY(script.startsWith(QStringLiteral("#!/bin/sh\n")));
    for (const QChar c : script) {
        QVERIFY(c.unicode() < 0x80);
    }
    // Every expansion stands in double quotes, and nothing is evaluated: outside quotes a $ only
    // opens arithmetic.
    QVERIFY(!script.contains(QStringLiteral("eval")));
    for (const QString& line : script.split(QLatin1Char('\n'))) {
        if (line.trimmed().startsWith(QLatin1Char('#'))) {
            continue;
        }
        bool quoted = false;
        for (int at = 0; at < line.size(); ++at) {
            if (line.at(at) == QLatin1Char('"')) {
                quoted = !quoted;
            } else if (line.at(at) == QLatin1Char('$') && !quoted) {
                QVERIFY2(line.mid(at, 3) == QStringLiteral("$(("), qPrintable(line));
            }
        }
        QVERIFY2(!quoted, qPrintable(line));
    }
    QVERIFY(script.contains(QStringLiteral("PATH=/usr/bin:/bin:/usr/sbin:/sbin")));
    // The rollback.
    QVERIFY(script.contains(QStringLiteral("mv \"$old\" \"$app\"")));
    // Root checks its own copy of the archive, in a folder of its own, before it unpacks it.
    const int copied = script.indexOf(QStringLiteral("cp \"$archive\" \"$work/archive\""));
    const int checked = script.indexOf(QStringLiteral("if [ \"$got\" != \"$sum\" ]; then"));
    QVERIFY(copied > 0 && checked > copied);
    QVERIFY(script.indexOf(QStringLiteral("ditto -x -k \"$work/archive\"")) > checked);
    QVERIFY(script.indexOf(QStringLiteral("tar -xzf \"$work/archive\"")) > checked);
    // The folder root unpacks into is made by root, never taken as found.
    QVERIFY(script.contains(QStringLiteral("mkdir \"$staging\" || exit 5\n")));
    QVERIFY(!script.contains(QStringLiteral("mkdir -p")));

    // The folder from the root of this system, which a plan keeps as it is (on Windows with its drive).
    const QString folder = QDir::rootPath() + QStringLiteral("A b");
    UpdatePlatform::Swap swap =
        UpdatePlatform::plan(UpdatePlatform::Kind::MacZip, folder + QStringLiteral("/khandaq.app"), 3);
    swap.executable = QStringLiteral("khandaq");
    const QStringList arguments =
        UpdatePlatform::unixArguments(UpdatePlatform::Step::Swap, UpdatePlatform::Kind::MacZip, swap,
                                      77, QStringLiteral("/usr/bin/open"), {QStringLiteral("a 'b'")});
    QCOMPARE(arguments,
             (QStringList{QStringLiteral("-c"), script, QStringLiteral("khandaq-update"),
                          QStringLiteral("swap"), QStringLiteral("mac"), QStringLiteral("77"),
                          folder + QStringLiteral("/khandaq.app"),
                          folder + QStringLiteral("/.khandaq.app.update-3/khandaq.app"),
                          folder + QStringLiteral("/.khandaq.app.old-3"),
                          folder + QStringLiteral("/.khandaq.app.update-3"), QStringLiteral("khandaq"),
                          QStringLiteral("/usr/bin/open"), QStringLiteral("a 'b'")}));
    const UpdatePlatform::Swap folderCopy =
        UpdatePlatform::plan(UpdatePlatform::Kind::LinuxPortable, folder + QStringLiteral("/kq"), 4);
    const QStringList reopen = UpdatePlatform::unixArguments(
        UpdatePlatform::Step::Reopen, UpdatePlatform::Kind::LinuxPortable, folderCopy, 5, QString(),
        {QStringLiteral("6")});
    QCOMPARE(reopen.mid(3), (QStringList{QStringLiteral("reopen"), QStringLiteral("linux"),
                                         QStringLiteral("5"), folderCopy.root, folderCopy.staged, folderCopy.old,
                                         folderCopy.staging, QStringLiteral("khandaq"), QString(),
                                         QStringLiteral("6")}));
    QCOMPARE(UpdatePlatform::unixArguments(UpdatePlatform::Step::Elevated,
                                           UpdatePlatform::Kind::LinuxPortable, folderCopy, 5, QString(), {})
                 .at(3),
             QStringLiteral("elevated"));
}

void TestUpdatePlatform::shellLinesKeepEveryWord()
{
    QCOMPARE(UpdatePlatform::shellQuoted(QStringLiteral("/bin/sh")), QStringLiteral("/bin/sh"));
    QCOMPARE(UpdatePlatform::shellQuoted(QStringLiteral("a'b")), QStringLiteral("'a'\\''b'"));
    QCOMPARE(UpdatePlatform::shellQuoted(QString()), QStringLiteral("''"));
#if defined(Q_OS_UNIX)
    // Read back by the shell, each word is what it was: quotes, $, `, ;, a line break, -n, nothing.
    const QStringList words{QStringLiteral("%s|\n"), awkwardName, QStringLiteral("x'y\"z"),
                            QStringLiteral("$(touch /tmp/no) `id`; exit 9"), QStringLiteral("a\nb"),
                            QStringLiteral("-n"), QString()};
    QProcess shell;
    shell.start(QStringLiteral("/bin/sh"),
                {QStringLiteral("-c"), UpdatePlatform::shellLine(QStringLiteral("printf"), words)});
    QVERIFY(shell.waitForFinished(10000));
    QCOMPARE(shell.exitCode(), 0);
    QString expected;
    for (const QString& word : words.mid(1)) {
        expected += word + QStringLiteral("|\n");
    }
    QCOMPARE(QString::fromUtf8(shell.readAllStandardOutput()), expected);
#endif
}

void TestUpdatePlatform::osascriptGetsTheLineAsAnArgument()
{
    const QString line = QStringLiteral("/bin/sh -c 'echo \"x\"'");
    const QString prompt = QStringLiteral("Khandaq \"wants\" \\ to update");
    const QStringList arguments = UpdatePlatform::osascriptArguments(line, prompt);
    // The line and the words are the script's arguments, after the end of osascript's options: no
    // part of them is ever read as AppleScript.
    QCOMPARE(arguments.mid(arguments.size() - 3), (QStringList{QStringLiteral("--"), line, prompt}));
    QCOMPARE(arguments.at(3), QStringLiteral("do shell script (item 1 of argv) with prompt (item 2 of "
                                             "argv) with administrator privileges"));
#if defined(Q_OS_MACOS)
    // The same script but for the administrator's question, which no test answers: the line reaches
    // the shell as it is, an awkward folder name and all.
    QStringList asked = arguments;
    asked[3].remove(QStringLiteral(" with administrator privileges"));
    asked[asked.size() - 2] =
        UpdatePlatform::shellLine(QStringLiteral("printf"), {QStringLiteral("%s"), awkwardName});
    QProcess osascript;
    osascript.start(QStringLiteral("/usr/bin/osascript"), asked);
    QVERIFY(osascript.waitForFinished(20000));
    QCOMPARE(osascript.exitCode(), 0);
    QCOMPARE(QString::fromUtf8(osascript.readAllStandardOutput()).trimmed(), awkwardName);
#endif
}

void TestUpdatePlatform::elevatedAnswersAreWhatTheSystemSaid()
{
    using UpdatePlatform::Answer;
    using UpdatePlatform::Kind;
    const struct
    {
        Kind kind;
        int code;
        const char* errors;
        Answer answer;
    } cases[] = {
        {Kind::MacZip, 0, "", Answer::Started},
        {Kind::MacZip, 1, "0:120: execution error: User canceled. (-128)\n", Answer::Declined},
        {Kind::MacZip, 1, "0:120: execution error: \xd0\x9e\xd1\x82\xd0\xbc\xd0\xb5\xd0\xbd\xd0\xb5\xd0\xbd\xd0\xbe. (-128)\n", Answer::Declined},
        {Kind::MacZip, 1, "execution error: The administrator user name or password was incorrect. (-60005)", Answer::Declined},
        {Kind::MacZip, 1, "execution error: (-60006)", Answer::Declined},
        {Kind::MacZip, 1, "execution error: no user interaction (-60007)", Answer::NoAgent},
        {Kind::MacZip, 1, "execution error:  (3)\n", Answer::Integrity},
        {Kind::MacZip, 1, "execution error: ditto: bad zip (4)", Answer::Unpack},
        {Kind::MacZip, 1, "execution error: mkdir: File exists (5)", Answer::Failed},
        {Kind::MacZip, 1, "(-128) and then some", Answer::Failed},
        {Kind::MacZip, 1, "", Answer::Failed},
        {Kind::LinuxPortable, 0, "", Answer::Started},
        {Kind::LinuxPortable, 126, "", Answer::Declined},
        {Kind::LinuxPortable, 127, "", Answer::NoAgent},
        {Kind::LinuxPortable, 3, "", Answer::Integrity},
        {Kind::LinuxPortable, 4, "", Answer::Unpack},
        {Kind::LinuxPortable, 5, "", Answer::Failed},
        {Kind::LinuxPortable, 1, "(-128)", Answer::Failed},
    };
    for (const auto& one : cases) {
        QCOMPARE(UpdatePlatform::elevatedAnswer(one.kind, one.code, QByteArray(one.errors)), one.answer);
    }
    QCOMPARE(UpdatePlatform::swapProcess("4242\n"), qint64(4242));
    QCOMPARE(UpdatePlatform::swapProcess(" 77 "), qint64(77));
    for (const char* none : {"", "\n", "x", "12 13", "-5", "0", "1"}) {
        QCOMPARE(UpdatePlatform::swapProcess(none), qint64(0));
    }
}

void TestUpdatePlatform::routesTheCopyByWhoseItIs()
{
    using UpdatePlatform::Kind;
    using UpdatePlatform::Route;
    UpdatePlatform::Place own;
    own.found = own.parentWritable = own.owned = own.writable = true;
    for (const Kind kind : {Kind::MacZip, Kind::LinuxPortable}) {
        QCOMPARE(UpdatePlatform::route(kind, own, false), Route::Own);
        QCOMPARE(UpdatePlatform::route(kind, own, true), Route::Own);
        // Any one of them not the person's: the system asks, or the file is theirs to put in place.
        for (int lacking = 0; lacking < 3; ++lacking) {
            UpdatePlatform::Place other = own;
            (lacking == 0 ? other.parentWritable : lacking == 1 ? other.owned : other.writable) = false;
            QCOMPARE(UpdatePlatform::route(kind, other, true), Route::Elevated);
            QCOMPARE(UpdatePlatform::route(kind, other, false), Route::Manual);
        }
        UpdatePlatform::Place image = own;
        image.readOnly = true;
        QCOMPARE(UpdatePlatform::route(kind, image, true), Route::Manual);
        UpdatePlatform::Place gone = own;
        gone.found = false;
        QCOMPARE(UpdatePlatform::route(kind, gone, true), Route::Manual);
    }
    // A Windows folder never by elevation, and never under Program Files.
    UpdatePlatform::Place windows = own;
    QCOMPARE(UpdatePlatform::route(Kind::WindowsZip, windows, true), Route::Own);
    windows.owned = windows.writable = false;
    QCOMPARE(UpdatePlatform::route(Kind::WindowsZip, windows, true), Route::Own);
    windows.reserved = true;
    QCOMPARE(UpdatePlatform::route(Kind::WindowsZip, windows, true), Route::Manual);
    windows.reserved = false;
    windows.parentWritable = false;
    QCOMPARE(UpdatePlatform::route(Kind::WindowsZip, windows, true), Route::Manual);
    // The installer and the package have their own ways.
    for (const Kind kind : {Kind::WindowsInstaller, Kind::LinuxDeb, Kind::None}) {
        QCOMPARE(UpdatePlatform::route(kind, own, true), Route::Manual);
    }
}

void TestUpdatePlatform::inspectsTheCopy()
{
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString app = parent + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(app, "here"));
    UpdatePlatform::Place place = UpdatePlatform::inspect(app);
    QVERIFY(place.found);
    QVERIFY(place.parentWritable);
    QVERIFY(place.owned);
    QVERIFY(place.writable);
    QVERIFY(!place.readOnly);
    QVERIFY(!place.reserved);
    QVERIFY(!UpdatePlatform::inspect(parent + QStringLiteral("/none.app")).found);
    // A file is no copy.
    QVERIFY(!UpdatePlatform::inspect(app + QStringLiteral("/Contents/Info.plist")).found);
    // macOS runs a quarantined download from a read-only image under this name.
    const QString translocated =
        temp.filePath(QStringLiteral("AppTranslocation/1F2E/d/khandaq.app"));
    QVERIFY(makeBundle(translocated, "here"));
    QVERIFY(UpdatePlatform::inspect(translocated).readOnly);
#if defined(Q_OS_UNIX)
    if (::geteuid() != 0) {
        // Root may write anywhere: the folder of the copy and the copy as other people see them.
        QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::ExeOwner));
        place = UpdatePlatform::inspect(app);
        QVERIFY(QFile::setPermissions(parent, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
        QVERIFY(place.found && !place.parentWritable && place.owned && place.writable);
        QVERIFY(QFile::setPermissions(app, QFile::ReadOwner | QFile::ExeOwner));
        place = UpdatePlatform::inspect(app);
        QVERIFY(QFile::setPermissions(app, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
        QVERIFY(place.found && place.parentWritable && !place.writable);
    }
#endif
}

void TestUpdatePlatform::carriesWhatTheNewFolderDoesNotHave()
{
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString root = temp.filePath(awkwardName + QStringLiteral("/Khandaq"));
    const QString staged = temp.filePath(awkwardName + QStringLiteral("/Khandaq.update-1"));
    // me.lock: the lock of the profile in use, which Khandaq removes as it quits, so that the helper
    // would find nothing to move.
    for (const char* name : {"Khandaq.exe", "Qt5Core.dll", "old-plugin.dll", "khandaq.ini",
                             ".hidden", "notes.txt", "profiles/me.tox", "platforms/qwindows.dll",
                             "updates/0.2.65/khandaq-windows-x86_64.zip", "me.lock", "me.tox"}) {
        QVERIFY(write(root + QLatin1Char('/') + QLatin1String(name), "old"));
    }
    for (const char* name : {"Khandaq.exe", "Qt5Core.dll", "platforms/qwindows.dll"}) {
        QVERIFY(write(staged + QLatin1Char('/') + QLatin1String(name), "new"));
    }
    QStringList carried = UpdatePlatform::carriedNames(root, staged);
    carried.sort();
    QCOMPARE(carried, (QStringList{QStringLiteral(".hidden"), QStringLiteral("khandaq.ini"),
                                   QStringLiteral("me.tox"), QStringLiteral("notes.txt"),
                                   QStringLiteral("profiles"), QStringLiteral("updates")}));
    // KHANDAQ (13.12.2026, UPDATES.md 9.1): no new copy yet (root unpacks it later): every name but
    // programs and locks, whatever this process's folder holds.
    const QString current = QDir::currentPath();
    QVERIFY(QDir::setCurrent(staged));
    carried = UpdatePlatform::carriedNames(root, QString());
    QVERIFY(QDir::setCurrent(current));
    carried.sort();
    QCOMPARE(carried, (QStringList{QStringLiteral(".hidden"), QStringLiteral("khandaq.ini"),
                                   QStringLiteral("me.tox"), QStringLiteral("notes.txt"),
                                   QStringLiteral("platforms"), QStringLiteral("profiles"),
                                   QStringLiteral("updates")}));
}

void TestUpdatePlatform::leftoversAreOnlyWhatTheHelperIsDoneWith()
{
    using UpdatePlatform::Kind;
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString root = parent + QStringLiteral("/Khandaq");
    QVERIFY(write(root + QStringLiteral("/Khandaq.exe"), "new"));
    QVERIFY(write(root + QStringLiteral("/khandaq.ini"), "settings"));
    // Done with: marked, and only programs and what the copy has as well are left.
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-1/Khandaq.exe"), "old"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-1/khandaq.ini"), "older settings"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-1/khandaq-update-old"), ""));
    // Marked, but something of the person's did not go across: kept.
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-2/Khandaq.exe"), "old"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-2/profiles/me.tox"), "profile"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-2/khandaq-update-old"), ""));
    // Not marked: the helper never finished with it.
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-3/Khandaq.exe"), "old"));
    // An unpacked copy no helper took: programs and libraries, in folders of their own.
    QVERIFY(write(parent + QStringLiteral("/Khandaq.update-4/Khandaq.exe"), "new"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.update-4/platforms/qwindows.dll"), "new"));
    // Not ours.
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-x/khandaq-update-old"), ""));
    QVERIFY(write(parent + QStringLiteral("/Other.old-5/khandaq-update-old"), ""));
    // Unpacked copies a rollback could not empty of the person's files: kept, even where the copy
    // has a file of that name by now (a new profile of the same name).
    QVERIFY(write(parent + QStringLiteral("/Khandaq.update-6/Khandaq.exe"), "new"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.update-6/me.tox"), "the only key to an account"));
    QVERIFY(write(root + QStringLiteral("/me.tox"), "a profile made since"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.update-7/avatars/friend.png"), "photo"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.update-8/khandaq.ini"), "settings"));
    // Marked, with a lock a crash left behind: nothing of the person's.
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-9/Khandaq.exe"), "old"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-9/other profile.lock"), "4242"));
    QVERIFY(write(parent + QStringLiteral("/Khandaq.old-9/khandaq-update-old"), ""));
    QStringList found = UpdatePlatform::leftovers(Kind::WindowsZip, root);
    found.sort();
    QCOMPARE(found, (QStringList{parent + QStringLiteral("/Khandaq.old-1"),
                                 parent + QStringLiteral("/Khandaq.old-9"),
                                 parent + QStringLiteral("/Khandaq.update-4")}));
#if defined(Q_OS_UNIX)
    // A link is never followed into: the folder stays.
    QVERIFY(QDir().mkpath(parent + QStringLiteral("/Khandaq.update-10")));
    QVERIFY(QFile::link(parent + QStringLiteral("/Khandaq.old-2"),
                        parent + QStringLiteral("/Khandaq.update-10/linked")));
    QVERIFY(!UpdatePlatform::leftovers(Kind::WindowsZip, root)
                 .contains(parent + QStringLiteral("/Khandaq.update-10")));
#endif
    QVERIFY(UpdatePlatform::leftovers(Kind::WindowsInstaller, root).isEmpty());
    QVERIFY(UpdatePlatform::leftovers(Kind::LinuxDeb, root).isEmpty());

    const QString bundle = parent + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(bundle, "new"));
    QVERIFY(makeBundle(parent + QStringLiteral("/.khandaq.app.old-6"), "old"));
    QVERIFY(write(parent + QStringLiteral("/.khandaq.app.old-6/khandaq-update-old"), ""));
    QVERIFY(makeBundle(parent + QStringLiteral("/.khandaq.app.old-7"), "old"));
    QVERIFY(makeBundle(parent + QStringLiteral("/.khandaq.app.update-8/khandaq.app"), "new"));
    // KHANDAQ (13.12.2026, UPDATES.md 9.1): a rollback left something of the person's in the bundle
    // it unpacked.
    QVERIFY(makeBundle(parent + QStringLiteral("/.khandaq.app.update-9/khandaq.app"), "new"));
    QVERIFY(write(parent + QStringLiteral("/.khandaq.app.update-9/khandaq.app/Contents/MacOS/me.tox"), "key"));
    QVERIFY(write(parent + QStringLiteral("/.khandaq.app.update-9/khandaq-update-kept"), ""));
    found = UpdatePlatform::leftovers(Kind::MacZip, bundle);
    found.sort();
    QCOMPARE(found, (QStringList{parent + QStringLiteral("/.khandaq.app.old-6"),
                                 parent + QStringLiteral("/.khandaq.app.update-8")}));

    // KHANDAQ (13.12.2026, UPDATES.md 9.1): a portable Linux folder, as a bundle.
    const QString folderCopy = parent + QStringLiteral("/kq");
    QVERIFY(write(folderCopy + QStringLiteral("/khandaq.bin"), "new"));
    QVERIFY(write(parent + QStringLiteral("/kq.old-1/khandaq.bin"), "old"));
    QVERIFY(write(parent + QStringLiteral("/kq.old-1/khandaq-update-old"), ""));
    QVERIFY(write(parent + QStringLiteral("/kq.old-2/khandaq.bin"), "old"));
    QVERIFY(write(parent + QStringLiteral("/kq.update-3/khandaq.bin"), "new"));
    QVERIFY(write(parent + QStringLiteral("/kq.update-4/khandaq.ini"), "settings"));
    QVERIFY(write(parent + QStringLiteral("/kq.update-4/khandaq-update-kept"), ""));
    QVERIFY(write(parent + QStringLiteral("/Kq.update-5/khandaq.bin"), "not ours: another name"));
    found = UpdatePlatform::leftovers(Kind::LinuxPortable, folderCopy);
    found.sort();
    QCOMPARE(found, (QStringList{parent + QStringLiteral("/kq.old-1"),
                                 parent + QStringLiteral("/kq.update-3")}));
}

void TestUpdatePlatform::macHelperSwapsTheBundle()
{
#if defined(Q_OS_UNIX)
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString app = parent + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(app, "old"));
    const UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::MacZip, app, 1);
    QVERIFY(makeBundle(swap.staged, "new"));
    QString opened;
    QVERIFY(runHelper(temp.path(), UpdatePlatform::Kind::MacZip, swap, {}, opened));
    QCOMPARE(opened, app);
    QCOMPARE(read(app + QStringLiteral("/Contents/MacOS/khandaq")), QByteArray("new"));
    QCOMPARE(read(swap.old + QStringLiteral("/Contents/MacOS/khandaq")), QByteArray("old"));
    QVERIFY(QFileInfo::exists(swap.old + QStringLiteral("/khandaq-update-old")));
    QVERIFY(!QFileInfo::exists(swap.staging));
    // On the next start the old bundle goes.
    QCOMPARE(UpdatePlatform::leftovers(UpdatePlatform::Kind::MacZip, app), QStringList{swap.old});
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::macHelperWaitsInASandbox()
{
#if defined(Q_OS_MACOS)
    // Seen by hand (13.12.2026): a copy run in a sandbox, where ps cannot be run, was swapped while it
    // still saved its profile. The helper waits for Khandaq by kill -0.
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString app = parent + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(app, "old"));
    const UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::MacZip, app, 5);
    QVERIFY(makeBundle(swap.staged, "new"));
    QString opened;
    QVERIFY(runHelper(temp.path(), UpdatePlatform::Kind::MacZip, swap, {}, opened, true));
    QCOMPARE(opened, app);
    QCOMPARE(read(app + QStringLiteral("/Contents/MacOS/khandaq")), QByteArray("new"));
#else
    QSKIP("A sandbox of macOS");
#endif
}

void TestUpdatePlatform::macHelperRollsBack()
{
#if defined(Q_OS_UNIX)
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString app = parent + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(app, "old"));
    UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::MacZip, app, 2);
    // The new bundle cannot be moved in: it is not where it should be.
    QVERIFY(QDir().mkpath(swap.staging));
    QString opened;
    QVERIFY(runHelper(temp.path(), UpdatePlatform::Kind::MacZip, swap, {}, opened));
    QCOMPARE(opened, app);
    QCOMPARE(read(app + QStringLiteral("/Contents/MacOS/khandaq")), QByteArray("old"));
    QVERIFY(!QFileInfo::exists(swap.old));
    QVERIFY(!QFileInfo::exists(swap.staging));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::macHelperLeavesAnOldCopyAloneWhenItsNameIsTaken()
{
#if defined(Q_OS_UNIX)
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString app = parent + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(app, "old"));
    const UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::MacZip, app, 3);
    QVERIFY(makeBundle(swap.staged, "new"));
    // mv would put the bundle inside a folder of that name rather than rename it.
    QVERIFY(QDir().mkpath(swap.old));
    QString opened;
    QVERIFY(runHelper(temp.path(), UpdatePlatform::Kind::MacZip, swap, {}, opened));
    QCOMPARE(opened, app);
    QCOMPARE(read(app + QStringLiteral("/Contents/MacOS/khandaq")), QByteArray("old"));
    QVERIFY(QDir(swap.old).isEmpty());
    QVERIFY(!QFileInfo::exists(swap.staging));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::macHelperCarriesAPortableBundle()
{
#if defined(Q_OS_UNIX)
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString parent = temp.filePath(awkwardName);
    const QString app = parent + QStringLiteral("/Khandaq Desktop.app");
    const QString own = app + QStringLiteral("/Contents/MacOS/");
    QVERIFY(makeBundle(app, "old"));
    // A portable copy as one is: settings and a profile beside the program.
    const QString profile = QStringLiteral("My profile 2");
    for (const QString& name : {QStringLiteral("khandaq.ini"), profile + QStringLiteral(".tox"),
                                profile + QStringLiteral(".db"), QStringLiteral("avatars/a.png"),
                                QStringLiteral(".hidden"), awkwardName}) {
        QVERIFY(write(own + name, "mine " + name.toUtf8()));
    }
    // The lock Khandaq removes as it quits: listed while it runs, gone by the time of the swap.
    QVERIFY(write(own + profile + QStringLiteral(".lock"), "4242"));
    UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::MacZip, app, 1);
    swap.staged = swap.staging + QStringLiteral("/khandaq.app");
    QVERIFY(makeBundle(swap.staged, "new"));
    QVERIFY(write(swap.staged + QStringLiteral("/Contents/MacOS/bootstrapNodes.example.json"), "new"));
    const QStringList names = UpdatePlatform::carriedNames(
        own, swap.staged + QStringLiteral("/Contents/MacOS"));
    QVERIFY(!names.contains(QStringLiteral("khandaq")));
    QVERIFY(QFile::remove(own + profile + QStringLiteral(".lock")));
#if defined(Q_OS_MACOS)
    QCOMPARE(QProcess::execute(QStringLiteral("/usr/bin/xattr"),
                               {QStringLiteral("-w"), QStringLiteral("com.apple.quarantine"),
                                QStringLiteral("0081;00000000;Test;"), swap.staged}),
             0);
#endif
    QString opened;
    QVERIFY(runHelper(temp.path(), UpdatePlatform::Kind::MacZip, swap, names, opened));
    QCOMPARE(opened, app);
    QCOMPARE(read(own + QStringLiteral("khandaq")), QByteArray("new"));
    for (const QString& name : {QStringLiteral("khandaq.ini"), profile + QStringLiteral(".tox"),
                                profile + QStringLiteral(".db"), QStringLiteral("avatars/a.png"),
                                QStringLiteral(".hidden"), awkwardName}) {
        QCOMPARE(read(own + name), "mine " + name.toUtf8());
        QVERIFY2(!QFileInfo::exists(swap.old + QStringLiteral("/Contents/MacOS/") + name), qPrintable(name));
    }
    QCOMPARE(read(swap.old + QStringLiteral("/Contents/MacOS/khandaq")), QByteArray("old"));
    QVERIFY(QFileInfo::exists(swap.old + QStringLiteral("/khandaq-update-old")));
    QVERIFY(!QFileInfo::exists(swap.staging));
#if defined(Q_OS_MACOS)
    QProcess xattr;
    xattr.start(QStringLiteral("/usr/bin/xattr"), {app});
    QVERIFY(xattr.waitForFinished(10000));
    QVERIFY(!xattr.readAllStandardOutput().contains("com.apple.quarantine"));
#endif
    // On the next start the old bundle goes: nothing of the person's is left in it.
    QCOMPARE(UpdatePlatform::leftovers(UpdatePlatform::Kind::MacZip, app), QStringList{swap.old});
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::linuxHelperSwapsAndCarries()
{
#if defined(Q_OS_UNIX)
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    // Where runHelper reads what started.
    const QString record = temp.filePath(QStringLiteral("opened.txt"));
    const QString parent = temp.filePath(awkwardName);
    const QString root = parent + QStringLiteral("/khandaq");
    QVERIFY(makeFolder(root, "old", record));
    QVERIFY(write(root + QStringLiteral("/khandaq.ini"), "settings"));
    QVERIFY(write(root + QStringLiteral("/me.tox"), "key"));
    QVERIFY(write(root + QStringLiteral("/profiles/other.tox"), "other key"));
    const UpdatePlatform::Swap swap = UpdatePlatform::plan(UpdatePlatform::Kind::LinuxPortable, root, 2);
    QVERIFY(makeFolder(swap.staged, "new", record));
    const QStringList names = UpdatePlatform::carriedNames(root, swap.staged);
    QString started;
    QVERIFY(runHelper(temp.path(), UpdatePlatform::Kind::LinuxPortable, swap, names, started));
    // The new launcher started, in the folder of the copy.
    QCOMPARE(started, QStringLiteral("new"));
    QCOMPARE(read(root + QStringLiteral("/khandaq.bin")), QByteArray("bin new"));
    QCOMPARE(read(root + QStringLiteral("/lib/libkhandaq.so")), QByteArray("lib new"));
    QCOMPARE(read(root + QStringLiteral("/khandaq.ini")), QByteArray("settings"));
    QCOMPARE(read(root + QStringLiteral("/me.tox")), QByteArray("key"));
    QCOMPARE(read(root + QStringLiteral("/profiles/other.tox")), QByteArray("other key"));
    QCOMPARE(read(swap.old + QStringLiteral("/khandaq.bin")), QByteArray("bin old"));
    QVERIFY(QFileInfo::exists(swap.old + QStringLiteral("/khandaq-update-old")));
    QVERIFY(!QFileInfo::exists(swap.staging));
    QCOMPARE(UpdatePlatform::leftovers(UpdatePlatform::Kind::LinuxPortable, root), QStringList{swap.old});
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::helperPutsEverythingBackWhenACarryFails()
{
#if defined(Q_OS_UNIX)
    using UpdatePlatform::Kind;
    for (const Kind kind : {Kind::MacZip, Kind::LinuxPortable}) {
        QTemporaryDir temp;
        QVERIFY(temp.isValid());
        // Where runHelper reads what started.
        const QString record = temp.filePath(QStringLiteral("opened.txt"));
        const QString parent = temp.filePath(awkwardName);
        const bool mac = kind == Kind::MacZip;
        const QString root = parent + (mac ? QStringLiteral("/khandaq.app") : QStringLiteral("/khandaq"));
        const QString inner = mac ? QStringLiteral("/Contents/MacOS") : QString();
        QVERIFY(mac ? makeBundle(root, "old") : makeFolder(root, "old", record));
        QVERIFY(write(root + inner + QStringLiteral("/khandaq.ini"), "settings"));
        QVERIFY(write(root + inner + QStringLiteral("/profiles/me.tox"), "key"));
        const UpdatePlatform::Swap swap = UpdatePlatform::plan(kind, root, 3);
        QVERIFY(mac ? makeBundle(swap.staged, "new") : makeFolder(swap.staged, "new", record));
        // khandaq.ini goes across; then a name whose folder the new copy lacks cannot.
        QString opened;
        QVERIFY(runHelper(temp.path(), kind, swap,
                          {QStringLiteral("khandaq.ini"), QStringLiteral("profiles/me.tox")}, opened));
        QCOMPARE(opened, mac ? root : QStringLiteral("old"));
        QCOMPARE(read(root + inner + QStringLiteral("/khandaq.ini")), QByteArray("settings"));
        QCOMPARE(read(root + inner + QStringLiteral("/profiles/me.tox")), QByteArray("key"));
        QCOMPARE(read(root + (mac ? QStringLiteral("/Contents/MacOS/khandaq") : QStringLiteral("/khandaq.bin"))),
                 mac ? QByteArray("old") : QByteArray("bin old"));
        // Everything of the person's back: the unpacked copy goes, and the old copy is not marked.
        QVERIFY(!QFileInfo::exists(swap.staging));
        QVERIFY(!QFileInfo::exists(swap.old));
        QVERIFY(!QFileInfo::exists(root + QStringLiteral("/khandaq-update-old")));
    }
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::elevatedStepChecksUnpacksAndSwaps()
{
#if defined(Q_OS_UNIX)
    using UpdatePlatform::Kind;
    QList<Kind> kinds{Kind::LinuxPortable};
#if defined(Q_OS_MACOS)
    kinds.append(Kind::MacZip);
#endif
    for (const Kind kind : kinds) {
        const bool mac = kind == Kind::MacZip;
        QTemporaryDir temp;
        QVERIFY(temp.isValid());
        const QString record = temp.filePath(QStringLiteral("started.txt"));
        const QString parent = temp.filePath(awkwardName);
        // The bundle under the owner's name; the release's zip holds khandaq.app.
        const QString root = parent + (mac ? QStringLiteral("/Khandaq Desktop.app") : QStringLiteral("/khandaq"));
        const QString inner = mac ? QStringLiteral("/Contents/MacOS") : QString();
        QVERIFY(mac ? makeBundle(root, "old") : makeFolder(root, "old", record));
        QVERIFY(write(root + inner + QStringLiteral("/khandaq.ini"), "settings"));
        QVERIFY(write(root + inner + QStringLiteral("/me.tox"), "key"));
        const QString release = temp.filePath(QStringLiteral("release"));
        const QString made = release + (mac ? QStringLiteral("/khandaq.app") : QStringLiteral("/khandaq"));
        QVERIFY(mac ? makeBundle(made, "new") : makeFolder(made, "new", record));
        const QString file = temp.filePath(QStringLiteral("My 'downloads'/khandaq archive"));
        QVERIFY(QDir().mkpath(QFileInfo(file).absolutePath()));
        QVERIFY(archive(kind, made, file));
        QFile bytes(file);
        QVERIFY(bytes.open(QIODevice::ReadOnly));
        const QString sum = QString::fromLatin1(
            QCryptographicHash::hash(bytes.readAll(), QCryptographicHash::Sha256).toHex());
        bytes.close();

        // Run as root (in a container), the step gives the new copy the owner of the old one.
        const bool asRoot = ::geteuid() == 0;
        if (asRoot) {
            QVERIFY(::chown(QFile::encodeName(root).constData(), 4242, 4343) == 0);
        }
        UpdatePlatform::Swap swap = UpdatePlatform::plan(kind, root, 4);
        swap.executable = mac ? QStringLiteral("khandaq") : swap.executable;
        const QStringList names = UpdatePlatform::carriedNames(root + inner, QString());
        const QString opener = temp.filePath(QStringLiteral("opener.sh"));
        QVERIFY(recorder(opener, record));
        QProcess khandaq;
        khandaq.start(QStringLiteral("/bin/sleep"), {QStringLiteral("30")});
        QVERIFY(khandaq.waitForStarted());
        QProcess elevated;
        elevated.start(QStringLiteral("/bin/sh"),
                       UpdatePlatform::unixArguments(UpdatePlatform::Step::Elevated, kind, swap,
                                                     khandaq.processId(), opener,
                                                     QStringList{file, sum} + names));
        QVERIFY(elevated.waitForFinished(30000));
        QCOMPARE(elevated.exitCode(), 0);
        const qint64 swapper = UpdatePlatform::swapProcess(elevated.readAllStandardOutput());
        QVERIFY(swapper > 0);
        // Unpacked and waiting; nothing moved while Khandaq runs.
        const QString staged = mac ? swap.staging + QStringLiteral("/khandaq.app") : swap.staging;
        QCOMPARE(read(staged + (mac ? QStringLiteral("/Contents/MacOS/khandaq") : QStringLiteral("/khandaq.bin"))),
                 mac ? QByteArray("new") : QByteArray("bin new"));
        QCOMPARE(read(root + inner + QStringLiteral("/khandaq.ini")), QByteArray("settings"));
        QVERIFY(::kill(static_cast<pid_t>(swapper), 0) == 0);
        QProcess reopen;
        reopen.start(QStringLiteral("/bin/sh"),
                     UpdatePlatform::unixArguments(UpdatePlatform::Step::Reopen, kind, swap,
                                                   khandaq.processId(), opener,
                                                   {QString::number(swapper)}));
        QVERIFY(reopen.waitForStarted());
        QTest::qWait(500);
        QCOMPARE(reopen.state(), QProcess::Running);
        khandaq.kill();
        QVERIFY(khandaq.waitForFinished(10000));
        QVERIFY(reopen.waitForFinished(30000));
        QVERIFY(QTest::qWaitFor([swapper] { return ::kill(static_cast<pid_t>(swapper), 0) != 0; }, 10000));
        QCOMPARE(QString::fromUtf8(read(record)), mac ? root : QStringLiteral("new"));
        QCOMPARE(read(root + (mac ? QStringLiteral("/Contents/MacOS/khandaq") : QStringLiteral("/khandaq.bin"))),
                 mac ? QByteArray("new") : QByteArray("bin new"));
        QCOMPARE(read(root + inner + QStringLiteral("/khandaq.ini")), QByteArray("settings"));
        QCOMPARE(read(root + inner + QStringLiteral("/me.tox")), QByteArray("key"));
        // The owner of the copy; root removed the old copy and its own folder.
        const QString program = root + (mac ? QStringLiteral("/Contents/MacOS/khandaq") : QStringLiteral("/khandaq.bin"));
        QCOMPARE(QFileInfo(root).ownerId(), asRoot ? 4242u : QFileInfo(parent).ownerId());
        QCOMPARE(QFileInfo(program).ownerId(), asRoot ? 4242u : QFileInfo(parent).ownerId());
        QCOMPARE(QFileInfo(program).groupId(), asRoot ? 4343u : QFileInfo(parent).groupId());
        QVERIFY(!QFileInfo::exists(swap.old));
        QVERIFY(!QFileInfo::exists(swap.staging));
        QCOMPARE(QDir(parent).entryList(QDir::AllEntries | QDir::Hidden | QDir::NoDotAndDotDot).size(), 1);
    }
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::elevatedStepRefusesWhatItDidNotCheck()
{
#if defined(Q_OS_UNIX)
    using UpdatePlatform::Kind;
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString record = temp.filePath(QStringLiteral("started.txt"));
    const QString parent = temp.filePath(awkwardName);
    const QString root = parent + QStringLiteral("/khandaq");
    QVERIFY(makeFolder(root, "old", record));
    QVERIFY(makeFolder(temp.filePath(QStringLiteral("release")), "new", record));
    const QString file = temp.filePath(QStringLiteral("archive.tar.gz"));
    QVERIFY(archive(Kind::LinuxPortable, temp.filePath(QStringLiteral("release")), file));
    QFile bytes(file);
    QVERIFY(bytes.open(QIODevice::ReadOnly));
    const QString sum =
        QString::fromLatin1(QCryptographicHash::hash(bytes.readAll(), QCryptographicHash::Sha256).toHex());
    bytes.close();
    // Not a copy of Khandaq: no launcher in it.
    QVERIFY(write(temp.filePath(QStringLiteral("empty/readme")), "nothing"));
    const QString empty = temp.filePath(QStringLiteral("empty.tar.gz"));
    QCOMPARE(QProcess::execute(QStringLiteral("tar"), {QStringLiteral("-czf"), empty, QStringLiteral("-C"),
                                                       temp.filePath(QStringLiteral("empty")),
                                                       QStringLiteral("readme")}),
             0);
    QFile emptyBytes(empty);
    QVERIFY(emptyBytes.open(QIODevice::ReadOnly));
    const QString emptySum = QString::fromLatin1(
        QCryptographicHash::hash(emptyBytes.readAll(), QCryptographicHash::Sha256).toHex());

    const UpdatePlatform::Swap swap = UpdatePlatform::plan(Kind::LinuxPortable, root, 5);
    const auto run = [&](const QString& what, const QString& itsSum) {
        QProcess elevated;
        elevated.start(QStringLiteral("/bin/sh"),
                       UpdatePlatform::unixArguments(UpdatePlatform::Step::Elevated, Kind::LinuxPortable,
                                                     swap, 999999, QString(), {what, itsSum}));
        return elevated.waitForFinished(30000) ? elevated.exitCode() : -1;
    };
    // Another archive than the one checked: 3, as if it had changed after Khandaq checked it.
    QCOMPARE(run(file, QString(sum).replace(0, 1, sum.at(0) == QLatin1Char('0') ? QStringLiteral("1") : QStringLiteral("0"))), 3);
    QVERIFY(!QFileInfo::exists(swap.staging));
    // An archive with no copy of Khandaq in it: 4.
    QCOMPARE(run(empty, emptySum), 4);
    QVERIFY(!QFileInfo::exists(swap.staging));
    // The name of the folder taken: 5, and what is there stays as it is.
    QVERIFY(write(swap.staging + QStringLiteral("/someone's"), "theirs"));
    QCOMPARE(run(file, sum), 5);
    QCOMPARE(read(swap.staging + QStringLiteral("/someone's")), QByteArray("theirs"));
    // The copy was never touched.
    QCOMPARE(read(root + QStringLiteral("/khandaq.bin")), QByteArray("bin old"));
    QVERIFY(!QFileInfo::exists(swap.old));
    QVERIFY(!QFileInfo::exists(record));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

void TestUpdatePlatform::reopenWaitsForTheSwap()
{
#if defined(Q_OS_UNIX)
    using UpdatePlatform::Kind;
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString record = temp.filePath(QStringLiteral("started.txt"));
    const QString root = temp.filePath(awkwardName + QStringLiteral("/khandaq"));
    QVERIFY(makeFolder(root, "a copy", record));
    const UpdatePlatform::Swap swap = UpdatePlatform::plan(Kind::LinuxPortable, root, 6);
    // Khandaq has quit.
    QProcess quit;
    quit.start(QStringLiteral("/bin/sh"), {QStringLiteral("-c"), QStringLiteral("exit 0")});
    QVERIFY(quit.waitForStarted());
    const qint64 gone = quit.processId();
    QVERIFY(quit.waitForFinished(10000));
    const auto reopen = [&](qint64 swapper, QProcess& step) {
        step.start(QStringLiteral("/bin/sh"),
                   UpdatePlatform::unixArguments(UpdatePlatform::Step::Reopen, Kind::LinuxPortable, swap,
                                                 gone, QString(), {QString::number(swapper)}));
        return step.waitForStarted();
    };
    // The swap still runs, its folder already gone: the copy is not started until the swap ends.
    QProcess swapper;
    swapper.start(QStringLiteral("/bin/sleep"), {QStringLiteral("30")});
    QVERIFY(swapper.waitForStarted());
    QProcess first;
    QVERIFY(reopen(swapper.processId(), first));
    QTest::qWait(1500);
    QVERIFY(!QFileInfo::exists(record));
    swapper.kill();
    QVERIFY(swapper.waitForFinished(10000));
    QVERIFY(first.waitForFinished(10000));
    QCOMPARE(read(record), QByteArray("a copy"));
    // The swap's process not to be seen (ps cannot run in a sandbox), the folder it unpacked into still
    // there: the copy is not started until root removes it.
    QVERIFY(QFile::remove(record));
    QVERIFY(QDir().mkpath(swap.staging));
    QProcess second;
    QVERIFY(reopen(gone, second));
    QTest::qWait(1500);
    QVERIFY(!QFileInfo::exists(record));
    QVERIFY(QDir(swap.staging).removeRecursively());
    QVERIFY(second.waitForFinished(10000));
    QCOMPARE(read(record), QByteArray("a copy"));
#else
    QSKIP("The helper runs on Unix systems only");
#endif
}

QTEST_GUILESS_MAIN(TestUpdatePlatform)
#include "updateplatform_test.moc"
