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

#include "windowticker.h"

#include <QEvent>
#include <QWidget>

WindowTicker::WindowTicker(int shownMs_, int hiddenMs_, QObject* parent)
    : QObject(parent)
    , shownMs{shownMs_}
    , hiddenMs{hiddenMs_}
{
    connect(&timer, &QTimer::timeout, this, &WindowTicker::tick);
    lookLater.setSingleShot(true);
    lookLater.setInterval(0);
    connect(&lookLater, &QTimer::timeout, this, &WindowTicker::look);
}

void WindowTicker::follow(QWidget* window_)
{
    if (window) {
        window->removeEventFilter(this);
    }
    window = window_;
    if (window) {
        window->installEventFilter(this);
    }
    seen = isSeen();
    timer.start(seen ? shownMs : hiddenMs);
}

bool WindowTicker::eventFilter(QObject* watched, QEvent* event)
{
    switch (event->type()) {
    case QEvent::Show:
    case QEvent::Hide:
    case QEvent::WindowStateChange:
        lookLater.start();
        break;
    default:
        break;
    }
    return QObject::eventFilter(watched, event);
}

bool WindowTicker::isSeen() const
{
    return !window || (window->isVisible() && !window->isMinimized());
}

void WindowTicker::look()
{
    const bool now = isSeen();
    if (now == seen) {
        return;
    }
    seen = now;
    timer.start(seen ? shownMs : hiddenMs);
    if (seen) {
        emit tick();
    }
}
