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
#include <QDir>
#include <QFileInfo>
#include <QString>

#if defined(Q_OS_WIN)
#include <windows.h>
#elif defined(Q_OS_MACOS)
#include <fcntl.h>
#include <sys/param.h>
#include <unistd.h>
#else
#include <dirent.h>
#include <limits.h>
#include <unistd.h>
#endif

/**
 * KHANDAQ (13.12.2026): this process holds the file at path open, even once it is removed where a
 * file open can be. On Windows, the file cannot be opened to be removed: a handle without delete
 * sharing holds it, as Qt's and FFmpeg's do. Windows removes no file that is open, so a player that
 * keeps one keeps it on the disk there.
 */
inline bool openHere(const QString& path)
{
#if defined(Q_OS_WIN)
    const QString native = QDir::toNativeSeparators(path);
    const HANDLE handle =
        CreateFileW(reinterpret_cast<LPCWSTR>(native.utf16()), DELETE,
                    FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING,
                    FILE_ATTRIBUTE_NORMAL, nullptr);
    if (handle == INVALID_HANDLE_VALUE) {
        return GetLastError() == ERROR_SHARING_VIOLATION;
    }
    CloseHandle(handle);
    return false;
#else
    // The folder's own path, which a file removed still names.
    const QFileInfo info(path);
    const QString canonical =
        QDir(info.absolutePath()).canonicalPath() + QLatin1Char('/') + info.fileName();
#if defined(Q_OS_MACOS)
    const QByteArray wanted = canonical.toUtf8();
    for (int fd = 0; fd < getdtablesize(); ++fd) {
        char held[MAXPATHLEN];
        if (fcntl(fd, F_GETPATH, held) != -1 && wanted == held) {
            return true;
        }
    }
    return false;
#else
    // KHANDAQ (13.12.2026): every descriptor is a link in /proc/self/fd to what it holds, read
    // as it is. QDir listed them with QDir::System only, which takes a link to a file that is
    // there for a file and leaves it out: a file held open was never found. A file removed that
    // is still open is named by its path and " (deleted)".
    const QByteArray wanted = canonical.toUtf8();
    const QByteArray removed = wanted + QByteArrayLiteral(" (deleted)");
    DIR* const fds = opendir("/proc/self/fd");
    if (fds == nullptr) {
        return false;
    }
    bool held = false;
    while (const dirent* const entry = readdir(fds)) {
        if (entry->d_name[0] == '.') {
            continue;
        }
        const QByteArray link = QByteArrayLiteral("/proc/self/fd/") + entry->d_name;
        char target[PATH_MAX];
        const ssize_t size = readlink(link.constData(), target, sizeof(target));
        if (size > 0) {
            const QByteArray seen(target, static_cast<int>(size));
            if (seen == wanted || seen == removed) {
                held = true;
                break;
            }
        }
    }
    closedir(fds);
    return held;
#endif
#endif
}
