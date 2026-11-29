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

#include "sleepwatch.h"

#include <QAbstractNativeEventFilter>
#include <QByteArray>
#include <QCoreApplication>
#include <QDebug>
#include <QWidget>

#include <windows.h>

namespace {
// KHANDAQ (29.11.2026, C11): user32 has them from Windows 8 on. Resolved when it runs, as
// interfacescale.cpp resolves shcore: Khandaq still starts on a Windows without them, and its
// window then has the broadcast that Windows sends every window when the computer wakes from S3.
using RegisterSuspendResumeFunction = HANDLE(WINAPI*)(HANDLE recipient, DWORD flags);
using UnregisterSuspendResumeFunction = BOOL(WINAPI*)(HANDLE registration);

template <typename Function>
Function resolve(HMODULE module, const char* name)
{
    if (module == nullptr) {
        return nullptr;
    }
    // Through void (*)(), which GCC's -Wcast-function-type takes for the type of any function.
    return reinterpret_cast<Function>(reinterpret_cast<void (*)()>(GetProcAddress(module, name)));
}
} // namespace

/** The messages of every window of the application, on the GUI thread. */
class SleepWatch::Source final : public QAbstractNativeEventFilter
{
public:
    explicit Source(SleepWatch& watch_)
        : watch(watch_)
    {
    }

    bool nativeEventFilter(const QByteArray& eventType, void* message, long*) override
    {
        // Windows sends it to the window procedure, where Qt names it so.
        if (eventType == "windows_generic_MSG") {
            const MSG* const msg = static_cast<const MSG*>(message);
            if (msg->message == WM_POWERBROADCAST && msg->wParam == PBT_APMRESUMEAUTOMATIC) {
                emit watch.woke();
            }
        }
        // The window answers it as it would.
        return false;
    }

    SleepWatch& watch;
    HANDLE registration = nullptr;
    UnregisterSuspendResumeFunction unregister = nullptr;
};

SleepWatch::SleepWatch(QWidget& window)
    : QObject(&window)
    , source(new Source(*this))
{
    QCoreApplication::instance()->installNativeEventFilter(source.get());
    const HMODULE user32 = GetModuleHandleW(L"user32.dll");
    const RegisterSuspendResumeFunction registerFor =
        resolve<RegisterSuspendResumeFunction>(user32, "RegisterSuspendResumeNotification");
    source->unregister =
        resolve<UnregisterSuspendResumeFunction>(user32, "UnregisterSuspendResumeNotification");
    if (registerFor == nullptr || source->unregister == nullptr) {
        qDebug() << "No RegisterSuspendResumeNotification: the wakes of S3 alone are told";
        return;
    }
    // A Modern Standby machine tells of its wake only the windows registered for it. The handle
    // stays the window's while it is hidden.
    const HWND handle = reinterpret_cast<HWND>(window.winId());
    source->registration = registerFor(handle, DEVICE_NOTIFY_WINDOW_HANDLE);
    if (source->registration == nullptr) {
        qWarning() << "RegisterSuspendResumeNotification failed with" << GetLastError();
    }
}

SleepWatch::~SleepWatch()
{
    if (source->registration != nullptr) {
        source->unregister(source->registration);
    }
    if (QCoreApplication* const application = QCoreApplication::instance()) {
        application->removeNativeEventFilter(source.get());
    }
}
