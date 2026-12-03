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

#include "src/net/updatepolicy.h"

#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QVector>

#include <functional>

class AirButton;
class AirDialog;
class QLabel;
class QWidget;
class UpdateCheck;
class UpdateInstaller;

/**
 * KHANDAQ (task 15): the window of a new version (docs/UPDATES.md sections 7 to 9). It asks the check
 * what to do (UpdateCheck::decide) after a check, when the window comes forward, every hour and when
 * a call, a voice recording or a file transfer ends, and shows the version as decide says:
 *
 *  - prompt: an AirDialog with the title of its kind, this version and the new one, What's new in
 *    the language of the interface, More on khandaq.org, Update and Later (Later, Esc and a click
 *    beside it hide that version for the interval of its kind);
 *  - required: the same, held over the window with the reason and no Later; Update stays up and
 *    says how the update goes, and once it failed offers Continue for now until the next start.
 *
 * Never over another dialog, a menu or a window of the app, never while the window is not in front,
 * and never during a call, a voice recording or a file transfer: then the band says a version is
 * out, and the window comes once they end. While the copy is busy, Update in a window that is up is
 * off and a line says why; a required window goes away for a call and comes back after it.
 */
class AirUpdateFlow : public QObject
{
    Q_OBJECT
public:
    /** busy: a call, a voice recording or a file transfer; window: the main window. */
    AirUpdateFlow(UpdateCheck& check, UpdateInstaller& installer, std::function<bool()> busy,
                  QWidget* window);
    ~AirUpdateFlow() override;

    /** Looks again, soon: what decide says may have changed (the window came forward). */
    void evaluate();
    /** Check now in About: what the check finds shows in the window, whatever the rollout. */
    void checkRequested();
    /** Update in the band or in About. */
    void install();
    /** Later in the band: the version on offer, for the interval of its kind. */
    void later();
    /** Runs action now, or as soon as the copy is no longer busy (quitting for an update). */
    void whenIdle(std::function<void()> action);
    bool busy() const;
    /** What the band shows: decide without the person's asking. */
    UpdatePolicy::Decision decision() const;
    /** The band shows: something is offered and not put off by Later, or an update is under way. */
    bool bandWanted() const;
    /** An update window is up. */
    bool windowOpen() const;

    /** What the installer is doing, as the band and the window say it; empty when idle. */
    static QString statusWords(const UpdateInstaller& installer);

signals:
    /** What the band shows may have changed. */
    void changed();

private:
    void run();
    bool canShow() const;
    void show(const UpdatePolicy::Decision& decision);
    void close();
    void refresh();
    void restyle();
    void poll();

    UpdateCheck& check;
    UpdateInstaller& installer;
    std::function<bool()> isBusy;
    QPointer<QWidget> window;
    QTimer soon;
    /**
     * Every two seconds, only while something waits for the copy to be no longer busy, a window is
     * up, or a dialog of the app is in the way of the window in front.
     */
    QTimer busyPoll;
    bool wasBusy = false;
    bool manualPending = false;
    /** Continue for now was pressed on the required window: not again in this run. */
    bool continued = false;
    QVector<std::function<void()>> idleActions;
    QString lastWhy;

    QPointer<AirDialog> dialog;
    bool required = false;
    bool continueOffered = false;
    /** The app closes the window itself: that is no Later. */
    bool closing = false;
    QString shownKind;
    QLabel* versionsLabel = nullptr;
    QLabel* reasonLabel = nullptr;
    QLabel* detailLabel = nullptr;
    QLabel* notesTitle = nullptr;
    QLabel* notesLabel = nullptr;
    AirButton* moreButton = nullptr;
    QLabel* busyLabel = nullptr;
    QLabel* statusLabel = nullptr;
};
