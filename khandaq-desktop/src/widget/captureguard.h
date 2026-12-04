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

class QEvent;
class QWidget;
class QWindow;
class Settings;

/**
 * KHANDAQ (task 18, D11; docs/DESIGN-spaces.md 9.7): Block screenshots on every window of the app
 * while a profile is open: the main window, a chat in a window of its own, a dialog, a menu. Each
 * window is marked when it shows, and every window again when the setting changes. The guard lives
 * as long as the main window of the profile; when it goes, the windows it marked are let back in, so
 * the start window follows nothing of the profile that closed.
 */
class CaptureGuard final : public QObject
{
    Q_OBJECT
public:
    /** What marks a window; Capture::setExcluded, or what a test puts in its place. */
    using Mark = std::function<void(QWindow*, bool)>;

    CaptureGuard(Settings& settings, QObject* parent, Mark mark);
    CaptureGuard(Settings& settings, QObject* parent);
    ~CaptureGuard() override;

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void markAll(bool excluded);
    void markWindow(QWidget* window, bool excluded);

    Settings& settings;
    Mark mark;
    bool excluded = false;
};
