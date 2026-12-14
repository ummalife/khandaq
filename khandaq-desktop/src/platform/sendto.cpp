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

#include "sendto.h"

#include <QDebug>
#include <QDir>
#include <QFile>
#include <QFileInfo>

#ifdef Q_OS_WIN
#include <string>

#include <objbase.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <windows.h>
#endif

namespace SendTo {

namespace {
const QString shortcutName = QStringLiteral("Khandaq.lnk");

#ifdef Q_OS_WIN
/** COM on this thread while it lives; the thread of the window has it already. */
class Com
{
public:
    Com()
        : result{CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED)}
    {
    }
    ~Com()
    {
        if (SUCCEEDED(result)) {
            CoUninitialize();
        }
    }
    bool usable() const
    {
        return SUCCEEDED(result) || result == RPC_E_CHANGED_MODE;
    }

private:
    HRESULT result;
};

/** The program a shortcut starts; empty when it does not read. */
QString targetOf(const QString& path)
{
    Com com;
    if (!com.usable()) {
        return QString();
    }
    IShellLinkW* link = nullptr;
    if (FAILED(CoCreateInstance(CLSID_ShellLink, nullptr, CLSCTX_INPROC_SERVER, IID_IShellLinkW,
                                reinterpret_cast<void**>(&link)))) {
        return QString();
    }
    QString target;
    IPersistFile* file = nullptr;
    if (SUCCEEDED(link->QueryInterface(IID_IPersistFile, reinterpret_cast<void**>(&file)))) {
        const std::wstring native = QDir::toNativeSeparators(path).toStdWString();
        if (SUCCEEDED(file->Load(native.c_str(), STGM_READ))) {
            wchar_t found[MAX_PATH] = {0};
            if (SUCCEEDED(link->GetPath(found, MAX_PATH, nullptr, SLGP_RAWPATH))) {
                target = QString::fromWCharArray(found);
            }
        }
        file->Release();
    }
    link->Release();
    return target;
}

bool writeShortcut(const QString& path, const QString& program)
{
    Com com;
    if (!com.usable()) {
        return false;
    }
    IShellLinkW* link = nullptr;
    if (FAILED(CoCreateInstance(CLSID_ShellLink, nullptr, CLSCTX_INPROC_SERVER, IID_IShellLinkW,
                                reinterpret_cast<void**>(&link)))) {
        return false;
    }
    const std::wstring target = QDir::toNativeSeparators(program).toStdWString();
    const std::wstring folder =
        QDir::toNativeSeparators(QFileInfo(program).absolutePath()).toStdWString();
    bool saved = SUCCEEDED(link->SetPath(target.c_str()))
                 && SUCCEEDED(link->SetWorkingDirectory(folder.c_str()))
                 && SUCCEEDED(link->SetIconLocation(target.c_str(), 0))
                 && SUCCEEDED(link->SetDescription(L"Khandaq"));
    IPersistFile* file = nullptr;
    if (saved
        && SUCCEEDED(link->QueryInterface(IID_IPersistFile, reinterpret_cast<void**>(&file)))) {
        const std::wstring native = QDir::toNativeSeparators(path).toStdWString();
        saved = SUCCEEDED(file->Save(native.c_str(), TRUE));
        file->Release();
    } else {
        saved = false;
    }
    link->Release();
    return saved;
}
#endif
} // namespace

bool isSupported()
{
#ifdef Q_OS_WIN
    return true;
#else
    return false;
#endif
}

QString folder()
{
#ifdef KHANDAQ_SCREENSHOT_HOOK
    const QString walk = qEnvironmentVariable("KHANDAQ_SHOT_SENDTO");
    if (!walk.isEmpty()) {
        return walk;
    }
#endif
#ifdef Q_OS_WIN
    // SHGetKnownFolderPath is Vista's, and MinGW declares it only for a _WIN32_WINNT of 0x0600 or
    // more, which the project leaves to the toolchain: the CSIDL of the same folder.
    wchar_t path[MAX_PATH] = {};
    if (FAILED(SHGetFolderPathW(nullptr, CSIDL_SENDTO, nullptr, SHGFP_TYPE_CURRENT, path))) {
        return QString();
    }
    return QDir::fromNativeSeparators(QString::fromWCharArray(path));
#else
    return QString();
#endif
}

QString shortcutPath(const QString& folder_)
{
    return folder_.isEmpty() ? QString() : QDir(folder_).filePath(shortcutName);
}

bool isOn(const QString& folder_, const QString& program)
{
#ifdef Q_OS_WIN
    const QString path = shortcutPath(folder_);
    if (path.isEmpty() || !QFileInfo::exists(path)) {
        return false;
    }
    const QString target = QDir::cleanPath(QDir::fromNativeSeparators(targetOf(path)));
    const QString wanted = QDir::cleanPath(QDir::fromNativeSeparators(program));
    return !target.isEmpty() && target.compare(wanted, Qt::CaseInsensitive) == 0;
#else
    Q_UNUSED(folder_)
    Q_UNUSED(program)
    return false;
#endif
}

bool setOn(const QString& folder_, const QString& program, bool on)
{
#ifdef Q_OS_WIN
    const QString path = shortcutPath(folder_);
    if (path.isEmpty() || program.isEmpty()) {
        return false;
    }
    if (!on) {
        // Only Khandaq's own name: nothing else of the menu is touched.
        if (QFileInfo::exists(path) && !QFile::remove(path)) {
            qWarning() << "Send to: the shortcut could not be removed";
            return false;
        }
        return true;
    }
    if (!QDir().mkpath(folder_) || !writeShortcut(path, program)) {
        qWarning() << "Send to: the shortcut could not be written";
        return false;
    }
    return true;
#else
    Q_UNUSED(folder_)
    Q_UNUSED(program)
    Q_UNUSED(on)
    return false;
#endif
}

} // namespace SendTo
