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

#include "captureguard.h"

#include "src/persistence/settings.h"
#include "src/platform/capture.h"

#include <QApplication>
#include <QEvent>
#include <QWidget>
#include <QWindow>

#include <utility>

CaptureGuard::CaptureGuard(Settings& settings_, QObject* parent, Mark mark_)
    : QObject(parent)
    , settings(settings_)
    , mark(std::move(mark_))
    , excluded(settings_.getBlockScreenshots())
{
    qApp->installEventFilter(this);
    connect(&settings, &Settings::blockScreenshotsChanged, this, [this](bool enabled) {
        excluded = enabled;
        markAll(excluded);
    });
    if (excluded) {
        markAll(true);
    }
}

CaptureGuard::CaptureGuard(Settings& settings_, QObject* parent)
    : CaptureGuard(settings_, parent, &Capture::setExcluded)
{}

CaptureGuard::~CaptureGuard()
{
    if (qApp) {
        qApp->removeEventFilter(this);
    }
    if (excluded) {
        markAll(false);
    }
}

bool CaptureGuard::eventFilter(QObject* watched, QEvent* event)
{
    // Every event of the app passes here: the type is read first, which costs next to nothing.
    const QEvent::Type type = event->type();
    if ((type == QEvent::Show || type == QEvent::WinIdChange) && excluded && watched->isWidgetType()) {
        QWidget* const widget = static_cast<QWidget*>(watched);
        if (widget->isWindow()) {
            markWindow(widget, true);
        }
    }
    return QObject::eventFilter(watched, event);
}

void CaptureGuard::markAll(bool exclude)
{
    for (QWidget* const window : QApplication::topLevelWidgets()) {
        markWindow(window, exclude);
    }
}

void CaptureGuard::markWindow(QWidget* window, bool exclude)
{
    // A window that was never shown has no native window yet: it is marked when it shows.
    if (QWindow* const handle = window->windowHandle()) {
        mark(handle, exclude);
    }
}
