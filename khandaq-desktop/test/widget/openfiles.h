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

#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QString>

#if defined(Q_OS_WIN)
#include <windows.h>
#elif defined(Q_OS_MACOS)
#include <fcntl.h>
#include <sys/param.h>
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
    // Linux names a file removed that is still open by its path and " (deleted)".
    const QString removed = canonical + QStringLiteral(" (deleted)");
    const QDir fds(QStringLiteral("/proc/self/fd"));
    for (const QString& fd : fds.entryList(QDir::System | QDir::NoDotAndDotDot)) {
        const QString target = QFile::symLinkTarget(fds.filePath(fd));
        if (target == canonical || target == removed) {
            return true;
        }
    }
    return false;
#endif
#endif
}
