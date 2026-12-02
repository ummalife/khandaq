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

#include <QObject>
#include <QPointer>
#include <QTimer>

class QWidget;

/**
 * KHANDAQ (power, 01.12.2026): ticks at one pace while a window is on the screen and at a slower
 * one while it is hidden or minimized, for what is looked up only to be seen there. A window that
 * comes back ticks at once, so that nobody waits for the slow pace.
 */
class WindowTicker : public QObject
{
    Q_OBJECT
public:
    WindowTicker(int shownMs, int hiddenMs, QObject* parent = nullptr);

    /** Ticks for window from now on; without one, at the pace of a window that shows. */
    void follow(QWidget* window);

signals:
    void tick();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    bool isSeen() const;
    void look();

    const int shownMs;
    const int hiddenMs;
    QPointer<QWidget> window;
    bool seen = true;
    QTimer timer;
    /** Once the event that shows or hides the window is done. */
    QTimer lookLater;
};
