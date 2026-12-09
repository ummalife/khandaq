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

#include "nativeframeguard.h"

#include "src/platform/nativeframe.h"

#include <QApplication>
#include <QColor>
#include <QEvent>
#include <QWidget>
#include <QWindow>

#include <utility>

NativeFrameGuard::NativeFrameGuard(Dark dark_, Ground ground_, QObject* parent, Prepare prepare_)
    : QObject(parent)
    , dark(std::move(dark_))
    , ground(std::move(ground_))
    , prepare(std::move(prepare_))
{
    qApp->installEventFilter(this);
}

NativeFrameGuard::NativeFrameGuard(Dark dark_, Ground ground_, QObject* parent)
    : NativeFrameGuard(std::move(dark_), std::move(ground_), parent,
                       [](QWindow* window, bool isDark, const QColor& colour) {
                           NativeFrame::prepare(window, isDark, colour);
                       })
{}

NativeFrameGuard::~NativeFrameGuard()
{
    if (qApp) {
        qApp->removeEventFilter(this);
    }
}

bool NativeFrameGuard::eventFilter(QObject* watched, QEvent* event)
{
    // Every event of the app passes here: the type is read first, which costs next to nothing.
    const QEvent::Type type = event->type();
    if ((type == QEvent::Show || type == QEvent::WinIdChange) && watched->isWidgetType()) {
        QWidget* const widget = static_cast<QWidget*>(watched);
        if (widget->isWindow()) {
            const bool isDark = dark();
            prepareWindow(widget, isDark, ground(isDark));
        }
    }
    return QObject::eventFilter(watched, event);
}

void NativeFrameGuard::prepareAll()
{
    const bool isDark = dark();
    const QColor colour = ground(isDark);
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        prepareWindow(window, isDark, colour);
    }
}

void NativeFrameGuard::prepareWindow(QWidget* window, bool isDark, const QColor& colour)
{
    // Only a window that has its native window: making one here would show nothing sooner.
    if (window->testAttribute(Qt::WA_WState_Created) && window->windowHandle() != nullptr) {
        prepare(window->windowHandle(), isDark, colour);
    }
}
