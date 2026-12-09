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

#include <functional>

class QColor;
class QEvent;
class QWidget;
class QWindow;

/**
 * KHANDAQ (SET-05): every window of the app has the theme's ground and title bar from its first
 * frame (NativeFrame::prepare): the start window before a profile is open, the main window, a chat
 * in a window of its own, a dialog, a menu. A window is prepared when it shows, after its native
 * window is made and before the system shows it, and again when its native window is made anew;
 * prepareAll() prepares every window again when the theme changes.
 */
class NativeFrameGuard final : public QObject
{
    Q_OBJECT
public:
    /** Whether the theme in force is dark. */
    using Dark = std::function<bool()>;
    /** The ground of the theme in force, on the side dark gives. */
    using Ground = std::function<QColor(bool dark)>;
    /** What prepares a window; NativeFrame::prepare, or what a test puts in its place. */
    using Prepare = std::function<void(QWindow*, bool dark, const QColor& ground)>;

    NativeFrameGuard(Dark dark, Ground ground, QObject* parent, Prepare prepare);
    NativeFrameGuard(Dark dark, Ground ground, QObject* parent);
    ~NativeFrameGuard() override;

    void prepareAll();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void prepareWindow(QWidget* window, bool dark, const QColor& ground);

    Dark dark;
    Ground ground;
    Prepare prepare;
};
