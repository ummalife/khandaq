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

#include "avloop.h"

#include <QMetaObject>

#include <utility>

AvLoop::AvLoop(std::function<bool()> inCall_, std::function<unsigned()> iterate_, QObject* parent)
    : QObject(parent)
    , inCall{std::move(inCall_)}
    , iterate{std::move(iterate_)}
    , timer{this}
{
    timer.setSingleShot(true);
    connect(&timer, &QTimer::timeout, this, &AvLoop::tick);
}

void AvLoop::wake()
{
    QMetaObject::invokeMethod(this, &AvLoop::tick, Qt::QueuedConnection);
}

void AvLoop::stop()
{
    timer.stop();
}

bool AvLoop::isRunning() const
{
    return timer.isActive();
}

void AvLoop::tick()
{
    const unsigned nextMs = iterate();
    if (inCall()) {
        timer.start(static_cast<int>(nextMs));
    } else {
        timer.stop();
    }
}
