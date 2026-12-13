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

#include "updateinstaller.h"

#include "src/net/updatecheck.h"
#include "src/persistence/iupdatesettings.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QNetworkReply>
#include <QProcess>
#include <QSaveFile>
#include <QStandardPaths>

#include <tuple>
#include <utility>

#if defined(Q_OS_WIN)
#include <windows.h>
#include <shellapi.h>
#endif

namespace {
/** The file is there with the size and SHA-256 the signed manifest gives. */
bool matches(const QString& path, const UpdateManifest::Entry& entry)
{
    QFile candidate(path);
    if (candidate.size() != entry.size || !candidate.open(QIODevice::ReadOnly)) {
        return false;
    }
    QCryptographicHash sum(QCryptographicHash::Sha256);
    return sum.addData(&candidate) && sum.result() == entry.sha256;
}

#if defined(Q_OS_WIN)
bool writeFile(const QString& path, const QByteArray& bytes)
{
    QSaveFile file(path);
    if (!file.open(QIODevice::WriteOnly)) {
        return false;
    }
    return file.write(bytes) == bytes.size() && file.commit();
}

bool writeScript(const QString& path, const QString& script)
{
    return writeFile(path, script.toLatin1());
}

/** The bytes behind an open handle are the ones the manifest describes. */
bool sameBytes(HANDLE file, const UpdateManifest::Entry& entry)
{
    LARGE_INTEGER size;
    if (!GetFileSizeEx(file, &size) || size.QuadPart != entry.size) {
        return false;
    }
    QCryptographicHash sum(QCryptographicHash::Sha256);
    QByteArray buffer(1 << 20, Qt::Uninitialized);
    for (;;) {
        DWORD read = 0;
        if (!ReadFile(file, buffer.data(), static_cast<DWORD>(buffer.size()), &read, nullptr)) {
            return false;
        }
        if (read == 0) {
            break;
        }
        sum.addData(buffer.constData(), static_cast<int>(read));
    }
    return sum.result() == entry.sha256;
}
#endif

/** Where a portable copy keeps the person's entries: the folder itself, or Contents/MacOS of a
 * bundle. */
QString ownEntries(UpdatePlatform::Kind kind, const QString& copy)
{
    return kind == UpdatePlatform::Kind::MacZip ? copy + QStringLiteral("/Contents/MacOS") : copy;
}

/** The program of the running copy, by its name in Contents/MacOS. */
QString programName()
{
    return QFileInfo(QCoreApplication::applicationFilePath()).fileName();
}
} // namespace

UpdateInstaller::UpdateInstaller(IUpdateSettings& settings_, Setup setup_, QObject* parent)
    : QObject(parent)
    , settings{settings_}
    , setup{std::move(setup_)}
{
    stall.setSingleShot(true);
    stall.setInterval(setup.stallMs);
    connect(&stall, &QTimer::timeout, this, [this] {
        // The reply is read once into a plain pointer, here and below: GCC's -Wnull-dereference,
        // an error in strict builds, cannot tell that a second read of a QPointer is not null.
        if (QNetworkReply* const running = reply.data()) {
            qWarning() << "Update: the download stalled";
            running->abort();
        }
    });
}

UpdateInstaller::~UpdateInstaller()
{
    if (QNetworkReply* const running = reply.data()) {
        running->disconnect(this);
        running->abort();
    }
    if (partial) {
        partial->remove();
    }
    if (unpacker) {
        unpacker->disconnect(this);
    }
    if (QProcess* const asking = asker.data()) {
        // Quitting while the system asks closes the question: nothing was swapped.
        asking->disconnect(this);
    }
    if (QProcess* const installing = packageManager.data()) {
        // Stopping the package manager halfway would leave dpkg with a package half installed: the
        // quit waits for it instead.
        installing->disconnect(this);
        installing->waitForFinished(5 * 60 * 1000);
    }
#if defined(Q_OS_WIN)
    if (heldInstaller) {
        CloseHandle(static_cast<HANDLE>(heldInstaller));
    }
#endif
}

QString UpdateInstaller::downloadsFolder(bool portable)
{
    const QString folder = QStringLiteral("updates");
#if defined(Q_OS_WIN)
    const QFileInfo program(QCoreApplication::applicationDirPath());
    if (portable && program.isWritable()) {
        return QDir(program.absoluteFilePath()).filePath(folder);
    }
#else
    // Elsewhere the cache of the app: a macOS bundle is never written into.
    std::ignore = portable;
#endif
    return QDir(QStandardPaths::writableLocation(QStandardPaths::CacheLocation)).filePath(folder);
}

UpdateInstaller::Stage UpdateInstaller::stage() const
{
    return current;
}

UpdateInstaller::Failure UpdateInstaller::failure() const
{
    return failed;
}

int UpdateInstaller::percent() const
{
    return shownPercent;
}

QString UpdateInstaller::file() const
{
    return path;
}

QString UpdateInstaller::command() const
{
    const bool byHand =
        current == Stage::Manual || (current == Stage::Failed && failed == Failure::Install);
    if (!byHand || setup.layout.kind != UpdatePlatform::Kind::LinuxDeb) {
        return {};
    }
    return QStringLiteral("sudo apt install ") + UpdatePlatform::shellQuoted(path);
}

void UpdateInstaller::setStage(Stage next)
{
    current = next;
    emit changed();
}

void UpdateInstaller::failWith(Failure kind, const QString& why)
{
    qWarning() << "Update failed:" << why;
    if (partial) {
        partial->remove();
        partial.reset();
    }
    failed = kind;
    setStage(Stage::Failed);
}

void UpdateInstaller::install(const UpdateManifest::Entry& entry)
{
    if (current == Stage::Downloading || current == Stage::Preparing || current == Stage::Waiting
        || current == Stage::Installing || current == Stage::Restarting) {
        return;
    }
    target = entry;
    failed = Failure::None;
    const QString folder = QDir(setup.downloads).filePath(UpdateManifest::toString(entry.version));
    if (!QDir().mkpath(folder)) {
        failWith(Failure::Download, QStringLiteral("cannot make ") + folder);
        return;
    }
    path = QDir(folder).filePath(entry.file);
    if (matches(path, entry)) {
        qInfo() << "Update: the verified download is already here";
        apply();
        return;
    }
    QFile::remove(path);

    QNetworkProxy proxy;
    if (!UpdateNetwork::route(settings.getProxy(), proxy)) {
        failWith(Failure::Download, QStringLiteral("the proxy in the settings has no address or port"));
        return;
    }
    partial.reset(new QFile(path + QStringLiteral(".part")));
    if (!partial->open(QIODevice::WriteOnly | QIODevice::Truncate)) {
        failWith(Failure::Download, QStringLiteral("cannot write ") + partial->fileName());
        return;
    }
    manager.setProxy(proxy);
    hash.reset();
    overrun = false;
    received = 0;
    shownPercent = 0;
    const QUrl url = UpdateEndpoint::artifactUrl(setup.manifest, entry.file);
    qInfo() << "Update: downloading" << url.toString();
    reply = manager.get(UpdateNetwork::request(url));
    // A file announced as larger than the manifest says is not downloaded at all.
    connect(reply.data(), &QNetworkReply::metaDataChanged, this, [this] {
        QNetworkReply* const running = reply.data();
        if (!running) {
            return;
        }
        const QVariant length = running->header(QNetworkRequest::ContentLengthHeader);
        if (length.isValid() && length.toLongLong() > target.size) {
            qWarning() << "Update: the download is announced as larger than the signed manifest says";
            overrun = true;
            running->abort();
        }
    });
    connect(reply.data(), &QNetworkReply::readyRead, this, &UpdateInstaller::receive);
    connect(reply.data(), &QNetworkReply::finished, this, &UpdateInstaller::downloaded);
    stall.start();
    setStage(Stage::Downloading);
}

void UpdateInstaller::cancel()
{
    if (current == Stage::Waiting) {
        qInfo() << "Update: the update that waited was stopped";
        waiting = nullptr;
        dropStaging();
        setStage(Stage::Idle);
        return;
    }
    QNetworkReply* const running = reply.data();
    if (current != Stage::Downloading || !running) {
        return;
    }
    qInfo() << "Update: the download was stopped";
    setStage(Stage::Idle);
    running->abort();
}

void UpdateInstaller::receive()
{
    QNetworkReply* const running = reply.data();
    if (!running || !partial) {
        return;
    }
    const QByteArray chunk = running->readAll();
    received += chunk.size();
    // Never more than the manifest says the file is.
    if (received > target.size) {
        qWarning() << "Update: the download is larger than the signed manifest says";
        overrun = true;
        running->abort();
        return;
    }
    hash.addData(chunk);
    if (partial->write(chunk) != chunk.size()) {
        qWarning() << "Update: cannot write the download";
        running->abort();
        return;
    }
    stall.start();
    const int now = static_cast<int>(received * 100 / target.size);
    if (now != shownPercent) {
        shownPercent = now;
        emit changed();
    }
}

void UpdateInstaller::downloaded()
{
    stall.stop();
    if (!reply) {
        return;
    }
    QNetworkReply* const done = reply.data();
    reply.clear();
    done->deleteLater();
    if (current != Stage::Downloading) {
        // Stopped by the person.
        if (partial) {
            partial->remove();
            partial.reset();
        }
        return;
    }
    if (overrun) {
        failWith(Failure::Integrity,
                 QStringLiteral("the download is larger than the signed manifest says"));
        return;
    }
    const int status = done->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    if (done->error() != QNetworkReply::NoError || status != 200 || !partial) {
        failWith(Failure::Download, QStringLiteral("%1 answered %2 (%3)")
                                        .arg(done->url().toString(), QString::number(status),
                                             done->errorString()));
        return;
    }
    if (received != target.size || hash.result() != target.sha256) {
        failWith(Failure::Integrity,
                 QStringLiteral("the download is not the file the signed manifest describes"));
        return;
    }
    partial->close();
    QFile::remove(path);
    if (!partial->rename(path)) {
        failWith(Failure::Download, QStringLiteral("cannot keep the download as ") + path);
        return;
    }
    partial.reset();
    apply();
}

void UpdateInstaller::apply()
{
    qInfo() << "Update: the download matches the signed manifest";
    switch (setup.layout.kind) {
    case UpdatePlatform::Kind::WindowsInstaller:
        handOver(&UpdateInstaller::runInstaller);
        return;
    case UpdatePlatform::Kind::WindowsZip:
    case UpdatePlatform::Kind::MacZip:
    case UpdatePlatform::Kind::LinuxPortable: {
        // KHANDAQ (13.12.2026, UPDATES.md 9.1): by the person's own rights when the copy is theirs,
        // else as root after the system's question; the file is left to the person only when
        // neither can be.
        const UpdatePlatform::Place place = UpdatePlatform::inspect(setup.layout.root);
        const bool elevation = canElevate();
        const UpdatePlatform::Route route =
            UpdatePlatform::route(setup.layout.kind, place, elevation);
        qInfo() << "Update: the copy" << setup.layout.root << "found" << place.found
                << "parent writable" << place.parentWritable << "owned" << place.owned << "writable"
                << place.writable << "read-only" << place.readOnly << "reserved" << place.reserved
                << "portable" << setup.portable << "can ask" << elevation << "route"
                << static_cast<int>(route);
        switch (route) {
        case UpdatePlatform::Route::Own:
            unpack();
            return;
        case UpdatePlatform::Route::Elevated:
            handOver(&UpdateInstaller::runElevated);
            return;
        case UpdatePlatform::Route::Manual:
            break;
        }
        break;
    }
    case UpdatePlatform::Kind::LinuxDeb:
        // KHANDAQ (task 15): the package manager, where the system has a way to ask for it.
        if (!setup.pkexec.isEmpty() && QFileInfo(setup.pkexec).isExecutable()) {
            handOver(&UpdateInstaller::runPackageManager);
            return;
        }
        break;
    case UpdatePlatform::Kind::None:
        break;
    }
    manual();
}

void UpdateInstaller::handOver(void (UpdateInstaller::*step)())
{
    // The person pressed Update; what ends the run of this copy (an installer, a helper, the package
    // manager) never cuts a call, a voice recording or a file transfer.
    if (setup.busy && setup.busy()) {
        qInfo() << "Update: waits until the call, the voice recording or the file transfer ends";
        waiting = step;
        setStage(Stage::Waiting);
        return;
    }
    (this->*step)();
}

void UpdateInstaller::resume()
{
    if (current != Stage::Waiting || !waiting || (setup.busy && setup.busy())) {
        return;
    }
    const auto step = waiting;
    waiting = nullptr;
    qInfo() << "Update: nothing is busy any more, the update goes on";
    (this->*step)();
}

void UpdateInstaller::runPackageManager()
{
    // Checked again: apt-get opens the package by its path once more, as the Windows installer is;
    // a process of the same person could swap it in between (SECURITY.md has the limit).
    if (!matches(path, target)) {
        QFile::remove(path);
        failWith(Failure::Integrity, QStringLiteral("the package changed after it was checked"));
        return;
    }
    auto* const process = new QProcess(this);
    packageManager = process;
    connect(process, QOverload<int, QProcess::ExitStatus>::of(&QProcess::finished), this,
            [this, process](int exitCode, QProcess::ExitStatus status) {
                process->deleteLater();
                installed(exitCode, status == QProcess::CrashExit);
            });
    connect(process, &QProcess::errorOccurred, this, [this, process](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart) {
            return;
        }
        process->deleteLater();
        qWarning() << "Update: cannot run" << process->program();
        manual();
    });
    qInfo() << "Update: installing the package with" << setup.pkexec;
    setStage(Stage::Installing);
    process->start(setup.pkexec, {setup.aptGet, QStringLiteral("install"), QStringLiteral("-y"), path});
}

void UpdateInstaller::installed(int exitCode, bool crashed)
{
    if (crashed) {
        failWith(Failure::Install, QStringLiteral("the package manager crashed"));
        return;
    }
    switch (exitCode) {
    case 0:
        qInfo() << "Update: the package is installed, Khandaq starts again";
        setStage(Stage::Restarting);
        emit restartRequested();
        return;
    case 126:
        // pkexec: the person closed the question.
        failWith(Failure::Declined, QStringLiteral("permission to install was not given"));
        return;
    case 127:
        // pkexec: no agent of polkit to ask with, or not allowed at all. The command, as before.
        qInfo() << "Update: pkexec could not ask for permission";
        manual();
        return;
    default:
        failWith(Failure::Install, QStringLiteral("the package manager ended with %1").arg(exitCode));
        return;
    }
}

void UpdateInstaller::manual()
{
    qInfo() << "Update: the verified file is left to install by hand:" << path;
    setStage(Stage::Manual);
}

void UpdateInstaller::runInstaller()
{
#if defined(Q_OS_WIN)
    // Opened without write or delete sharing and checked again through that handle: while it is
    // open, nothing can write, replace or rename this file. ShellExecuteEx opens the installer by
    // its path once more, though, so a process of the same person that controls a folder on that
    // path (a junction it put there before the download, say) can point the path at another file
    // between this check and the start, and have Windows run that one elevated. Before elevation
    // no folder is out of that person's reach to copy the file into; SECURITY.md has the limit.
    const std::wstring file = QDir::toNativeSeparators(path).toStdWString();
    HANDLE held = CreateFileW(file.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING,
                              FILE_ATTRIBUTE_NORMAL, nullptr);
    if (held == INVALID_HANDLE_VALUE) {
        failWith(Failure::Start, QStringLiteral("cannot open the installer"));
        return;
    }
    if (!sameBytes(held, target)) {
        CloseHandle(held);
        QFile::remove(path);
        failWith(Failure::Integrity, QStringLiteral("the installer changed after it was checked"));
        return;
    }
    const std::wstring arguments =
        UpdatePlatform::installerArguments(QCoreApplication::applicationPid(), setup.layout.root)
            .toStdWString();
    SHELLEXECUTEINFOW info;
    ZeroMemory(&info, sizeof(info));
    info.cbSize = sizeof(info);
    info.fMask = SEE_MASK_NOCLOSEPROCESS;
    info.lpVerb = L"runas";
    info.lpFile = file.c_str();
    info.lpParameters = arguments.c_str();
    info.nShow = SW_SHOWNORMAL;
    if (!ShellExecuteExW(&info)) {
        const DWORD error = GetLastError();
        CloseHandle(held);
        if (error == ERROR_CANCELLED) {
            failWith(Failure::Declined, QStringLiteral("permission to install was not given"));
        } else {
            failWith(Failure::Start, QStringLiteral("the installer did not start (%1)").arg(error));
        }
        return;
    }
    if (info.hProcess) {
        CloseHandle(info.hProcess);
    }
    heldInstaller = held;
    qInfo() << "Update: the installer waits for Khandaq to quit";
    setStage(Stage::Restarting);
    emit quitRequested();
#else
    manual();
#endif
}

bool UpdateInstaller::canElevate() const
{
    const QString asks =
        setup.layout.kind == UpdatePlatform::Kind::MacZip ? setup.osascript : setup.pkexec;
    return !asks.isEmpty() && QFileInfo(asks).isExecutable();
}

qint64 UpdateInstaller::helperPid() const
{
    return setup.pid ? setup.pid : QCoreApplication::applicationPid();
}

void UpdateInstaller::planSwap()
{
    qint64 stamp = QDateTime::currentSecsSinceEpoch();
    swap = UpdatePlatform::plan(setup.layout.kind, setup.layout.root, stamp);
    while (QFileInfo::exists(swap.staging) || QFileInfo::exists(swap.old)) {
        swap = UpdatePlatform::plan(setup.layout.kind, setup.layout.root, ++stamp);
    }
    if (setup.layout.kind == UpdatePlatform::Kind::MacZip) {
        swap.executable = programName();
    }
}

void UpdateInstaller::unpack()
{
    planSwap();
    // Creating it is the test that counts: a folder Khandaq cannot write beside is left to the person.
    if (!QDir().mkdir(swap.staging)) {
        qInfo() << "Update: cannot unpack beside" << setup.layout.root;
        swap = UpdatePlatform::Swap{};
        manual();
        return;
    }
    setStage(Stage::Preparing);

#if defined(Q_OS_WIN)
    // bsdtar, part of Windows since 10 version 1803, unpacks zip.
    const QString program = QDir::toNativeSeparators(
        QDir(qEnvironmentVariable("SystemRoot")).filePath(QStringLiteral("System32/tar.exe")));
    const QStringList arguments{QStringLiteral("-xf"), QDir::toNativeSeparators(path),
                                QStringLiteral("-C"), QDir::toNativeSeparators(swap.staging)};
#else
    QString program = QStringLiteral("/usr/bin/ditto");
    QStringList arguments{QStringLiteral("-x"), QStringLiteral("-k"), path, swap.staging};
    if (setup.layout.kind == UpdatePlatform::Kind::LinuxPortable) {
        // KHANDAQ (13.12.2026, UPDATES.md 9.1): the portable Linux folder is a .tar.gz of the
        // folder's entries.
        program = QStringLiteral("/usr/bin/tar");
        if (!QFileInfo(program).isExecutable()) {
            program = QStringLiteral("/bin/tar");
        }
        arguments = QStringList{QStringLiteral("-xzf"), path, QStringLiteral("-C"), swap.staging,
                                QStringLiteral("--no-same-owner")};
    }
#endif
    auto* const process = new QProcess(this);
    unpacker = process;
    connect(process, QOverload<int, QProcess::ExitStatus>::of(&QProcess::finished), this,
            [this, process](int exitCode, QProcess::ExitStatus status) {
                process->deleteLater();
                unpacked(exitCode, status == QProcess::CrashExit);
            });
    connect(process, &QProcess::errorOccurred, this, [this, process](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart) {
            return;
        }
        process->deleteLater();
        qWarning() << "Update: cannot run" << process->program();
        dropStaging();
        manual();
    });
    process->start(program, arguments);
}

void UpdateInstaller::unpacked(int exitCode, bool crashed)
{
    if (crashed || exitCode != 0) {
        dropStaging();
        failWith(Failure::Unpack, QStringLiteral("unpacking ended with %1").arg(exitCode));
        return;
    }
    if (setup.layout.kind == UpdatePlatform::Kind::WindowsZip
        || setup.layout.kind == UpdatePlatform::Kind::LinuxPortable) {
        if (!QFileInfo(QDir(swap.staging).filePath(swap.executable)).isFile()) {
            dropStaging();
            failWith(Failure::Unpack, QStringLiteral("the archive has no ") + swap.executable);
            return;
        }
        swap.carried = UpdatePlatform::carriedNames(swap.root, swap.staged);
        qInfo() << "Update: the folder's own entries carried into the new one:" << swap.carried.size();
    } else {
        const QFileInfoList bundles = QDir(swap.staging).entryInfoList(
            {QStringLiteral("*.app")}, QDir::Dirs | QDir::NoDotAndDotDot);
        if (bundles.size() != 1
            || !QFileInfo(bundles.first().absoluteFilePath() + QStringLiteral("/Contents/Info.plist"))
                    .isFile()) {
            dropStaging();
            failWith(Failure::Unpack, QStringLiteral("the zip does not hold one app bundle"));
            return;
        }
        swap.staged = bundles.first().absoluteFilePath();
        // KHANDAQ (13.12.2026, UPDATES.md 9.1): a portable bundle keeps the person's settings and
        // profiles beside its program; they go into the new bundle by name.
        if (setup.portable) {
            swap.carried =
                UpdatePlatform::carriedNames(ownEntries(setup.layout.kind, swap.root),
                                             ownEntries(setup.layout.kind, swap.staged));
            qInfo() << "Update: the bundle's own entries carried into the new one:"
                    << swap.carried.size();
        }
    }
    handOver(&UpdateInstaller::startHelper);
}

void UpdateInstaller::startHelper()
{
    const qint64 pid = helperPid();
    const QString temp = QDir::tempPath();
    bool started = false;
#if defined(Q_OS_WIN)
    const QString script = QDir(temp).filePath(QStringLiteral("khandaq-update.cmd"));
    // Written now, in the language of the interface, for the helper to open if a rollback cannot
    // put everything back; without it the helper keeps the folders all the same, and says nothing.
    QString note = QDir(temp).filePath(QStringLiteral("khandaq-update-note.txt"));
    if (!writeFile(note, UpdatePlatform::windowsNote(swap, setup.noteIntro, setup.noteAction))) {
        qWarning() << "Update: cannot write the note of the helper";
        note.clear();
    }
    if (writeScript(script, UpdatePlatform::windowsScript())) {
        QString shell = qEnvironmentVariable("ComSpec");
        if (shell.isEmpty()) {
            shell = QDir(qEnvironmentVariable("SystemRoot")).filePath(QStringLiteral("System32/cmd.exe"));
        }
        QProcess helper;
        helper.setProgram(QDir::toNativeSeparators(shell));
        // With /s the line after /c runs as it stands, so the quoted path of the script is never
        // split; the path itself comes from the environment.
        helper.setNativeArguments(QStringLiteral("/d /s /c \"\"%KHQ_SCRIPT%\"\""));
        QProcessEnvironment environment = QProcessEnvironment::systemEnvironment();
        for (const QString& variable : UpdatePlatform::windowsEnvironment(swap, pid, note)) {
            const int equals = variable.indexOf(QLatin1Char('='));
            environment.insert(variable.left(equals), variable.mid(equals + 1));
        }
        environment.insert(QStringLiteral("KHQ_SCRIPT"), QDir::toNativeSeparators(script));
        helper.setProcessEnvironment(environment);
        // Not the folder that is about to be moved.
        helper.setWorkingDirectory(temp);
        helper.setCreateProcessArgumentsModifier([](QProcess::CreateProcessArguments* arguments) {
            arguments->flags &= ~static_cast<DWORD>(CREATE_NEW_CONSOLE);
            arguments->flags |= CREATE_NO_WINDOW;
        });
        started = helper.startDetached();
    }
#else
    // KHANDAQ (13.12.2026, UPDATES.md 9.1): the script itself is an argument of /bin/sh -c: no file
    // of it to change.
    started = QProcess::startDetached(
        QStringLiteral("/bin/sh"),
        UpdatePlatform::unixArguments(UpdatePlatform::Step::Swap, setup.layout.kind, swap, pid,
                                      setup.opener, swap.carried),
        temp);
#endif
    if (!started) {
        dropStaging();
        failWith(Failure::Start, QStringLiteral("the update helper did not start"));
        return;
    }
    qInfo() << "Update: the helper waits for Khandaq to quit";
    setStage(Stage::Restarting);
    emit quitRequested();
}

void UpdateInstaller::runElevated()
{
    // Checked again here, and root copies the file where only it writes and checks that copy once
    // more before it unpacks: what root puts in place is the file the signed manifest names.
    if (!matches(path, target)) {
        QFile::remove(path);
        failWith(Failure::Integrity, QStringLiteral("the archive changed after it was checked"));
        return;
    }
    planSwap();
    // Unpacked later, as root: the helper leaves out the names the new copy has.
    if (setup.layout.kind == UpdatePlatform::Kind::LinuxPortable || setup.portable) {
        swap.carried =
            UpdatePlatform::carriedNames(ownEntries(setup.layout.kind, swap.root), QString());
    }
    const QStringList arguments = UpdatePlatform::unixArguments(
        UpdatePlatform::Step::Elevated, setup.layout.kind, swap, helperPid(), setup.opener,
        QStringList{path, QString::fromLatin1(target.sha256.toHex())} + swap.carried);

    auto* const process = new QProcess(this);
    asker = process;
    connect(process, QOverload<int, QProcess::ExitStatus>::of(&QProcess::finished), this,
            [this, process](int exitCode, QProcess::ExitStatus status) {
                process->deleteLater();
                elevated(exitCode, status == QProcess::CrashExit, process->readAllStandardOutput(),
                         process->readAllStandardError());
            });
    connect(process, &QProcess::errorOccurred, this, [this, process](QProcess::ProcessError error) {
        if (error != QProcess::FailedToStart) {
            return;
        }
        process->deleteLater();
        qWarning() << "Update: cannot run" << process->program();
        swap = UpdatePlatform::Swap{};
        manual();
    });
    setStage(Stage::Installing);
    if (setup.layout.kind == UpdatePlatform::Kind::MacZip) {
        qInfo() << "Update: the bundle is not the person's to replace; macOS asks for permission";
        const QString prompt = setup.adminPrompt.contains(QLatin1String("%1"))
                                   ? setup.adminPrompt.arg(UpdateManifest::toString(target.version))
                                   : setup.adminPrompt;
        const QString line = UpdatePlatform::shellLine(QStringLiteral("/bin/sh"), arguments);
        process->start(setup.osascript, UpdatePlatform::osascriptArguments(line, prompt));
    } else {
        qInfo() << "Update: the folder is not the person's to replace; pkexec asks for permission";
        process->start(setup.pkexec, QStringList{QStringLiteral("/bin/sh")} + arguments);
    }
}

void UpdateInstaller::elevated(int exitCode, bool crashed, const QByteArray& output,
                               const QByteArray& errors)
{
    // Root's step removed the folder it made when anything failed: nothing here is the person's to
    // remove.
    const UpdatePlatform::Swap planned = swap;
    swap = UpdatePlatform::Swap{};
    if (crashed) {
        failWith(Failure::Start, QStringLiteral("the question for permission crashed"));
        return;
    }
    switch (UpdatePlatform::elevatedAnswer(setup.layout.kind, exitCode, errors)) {
    case UpdatePlatform::Answer::Started: {
        const qint64 swapper = UpdatePlatform::swapProcess(output);
        // The swap gives up by itself and removes what it unpacked when Khandaq does not quit.
        if (!swapper) {
            failWith(Failure::Start, QStringLiteral("the swap did not say its process"));
            return;
        }
        const bool started = QProcess::startDetached(
            QStringLiteral("/bin/sh"),
            UpdatePlatform::unixArguments(UpdatePlatform::Step::Reopen, setup.layout.kind, planned,
                                          helperPid(), setup.opener, {QString::number(swapper)}),
            QDir::tempPath());
        if (!started) {
            failWith(Failure::Start, QStringLiteral("the helper to reopen Khandaq did not start"));
            return;
        }
        qInfo() << "Update: the swap as root waits for Khandaq to quit";
        setStage(Stage::Restarting);
        emit quitRequested();
        return;
    }
    case UpdatePlatform::Answer::Declined:
        failWith(Failure::Declined, QStringLiteral("permission to update was not given"));
        return;
    case UpdatePlatform::Answer::NoAgent:
        qInfo() << "Update: the system could not ask for permission";
        manual();
        return;
    case UpdatePlatform::Answer::Integrity:
        QFile::remove(path);
        failWith(Failure::Integrity, QStringLiteral("the archive changed before root checked it"));
        return;
    case UpdatePlatform::Answer::Unpack:
        failWith(Failure::Unpack, QStringLiteral("the archive holds no copy of Khandaq"));
        return;
    case UpdatePlatform::Answer::Failed:
        break;
    }
    failWith(Failure::Start, QStringLiteral("the swap as root ended with %1: %2")
                                 .arg(exitCode)
                                 .arg(QString::fromUtf8(errors).trimmed()));
}

void UpdateInstaller::dropStaging()
{
    if (!swap.staging.isEmpty()) {
        QDir(swap.staging).removeRecursively();
    }
    swap = UpdatePlatform::Swap{};
}

void UpdateInstaller::cleanUp()
{
    // A download or an unpacking of this run is among what this removes: its .part file, its
    // unpacked copy. What is left now goes at the next start.
    if (current == Stage::Downloading || current == Stage::Preparing || current == Stage::Waiting
        || current == Stage::Installing || current == Stage::Restarting) {
        qInfo() << "Update: earlier leftovers stay until the next start, an update is under way";
        return;
    }
    const QDir downloads(setup.downloads);
    if (downloads.exists()) {
        for (const QFileInfo& folder : downloads.entryInfoList(QDir::Dirs | QDir::NoDotAndDotDot)) {
            UpdateManifest::Version version;
            if (UpdateManifest::parseVersion(folder.fileName(), version)
                && UpdateManifest::compare(version, setup.running) <= 0) {
                QDir(folder.absoluteFilePath()).removeRecursively();
                continue;
            }
            for (const QFileInfo& part : QDir(folder.absoluteFilePath())
                                             .entryInfoList({QStringLiteral("*.part")}, QDir::Files)) {
                QFile::remove(part.absoluteFilePath());
            }
        }
    }
    for (const QString& leftover : UpdatePlatform::leftovers(setup.layout.kind, setup.layout.root)) {
        qInfo() << "Update: removing what an earlier update left beside this copy:" << leftover;
        QDir(leftover).removeRecursively();
    }
}
