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

#include "src/persistence/lockvault.h"
#include "src/widget/air/airlockscreen.h"

#include <QObject>
#include <QPointer>
#include <QPair>
#include <QVector>

#include <functional>

#include <memory>

class AirCallBand;
class LockSession;
class QAction;
class QEvent;
class QWidget;

/**
 * KHANDAQ (task 18, D2; docs/DESIGN-spaces.md 7 and 9.7): the lock over the app while a profile is open. The lock
 * screen covers the main window, and what was in the window is hidden under it, so that the window draws, and a
 * screen reader reads, only the lock. The app's other windows are hidden and come back as they were when it opens;
 * a window that shows while locked stays off the screen until then. A menu open at the lock closes, and a modal
 * question open at it is answered as Cancel, as it would block the lock screen.
 *
 * While locked, keys, the mouse and shortcuts reach only the lock screen and the dialogs it opens: nothing of the
 * window under it, of a window kept off the screen, or a shortcut of the app. A menu of the system tray still takes
 * them, for its Show and Quit; its other actions, and those of the menu bar, are guarded (guard) and do nothing
 * until it opens.
 */
class LockCover final : public QObject
{
    Q_OBJECT
public:
    explicit LockCover(QWidget& window, QObject* parent = nullptr);
    ~LockCover() override;

    /**
     * Locks now with session and, for "Forgot PIN?", the profile's password (empty without one): false, and nothing
     * done, when the session has no vault to open. Locking a locked cover changes nothing.
     */
    bool lock(std::unique_ptr<LockSession> session, AirLockScreen::PasswordCheck profilePassword);
    bool locked() const;
    /** Off while locked, and as the app last set it once open again. */
    void guard(QAction* action);
    /** The lock screen while locked, else null. */
    AirLockScreen* screen() const;
    /**
     * KHANDAQ (task 18, D4; docs/DESIGN-spaces.md 9.2, 9.5): runs action at once when the lock is open; while it is
     * locked, once it opens, after unlocked(), in the order they came. One that comes under the name of one waiting
     * takes its place: only the newest notification opens. The cover going while locked drops them.
     */
    void whenOpen(const QString& name, std::function<void()> action);
    /**
     * KHANDAQ (task 18, D4b; docs/DESIGN-spaces.md 9.4): the call to carry on the lock screen, the band of its chat,
     * or null; showName at the level of the profile. Kept while open, for the next lock.
     */
    void setCall(AirCallBand* lead, bool showName);
    /**
     * KHANDAQ (task 18, D6): what the last opening took from a recovery key (its slot and SK), taken once, for the new
     * PIN to keep that SK (DESIGN-spaces.md 11); null after a PIN or the profile's password. KHANDAQ (task 18, D8): and
     * the second space's slot, whatever opened it.
     */
    std::shared_ptr<LockVault::Opened> takeOpened();

signals:
    /**
     * The lock opened: the slot (0 the main space), and whether a recovery key or the profile's password did it.
     * KHANDAQ (task 18, D8): slot 1, the second space's: the window and the app's other windows stay covered and what
     * waited is dropped, as the main space stops; takeOpened gives its slot.
     */
    void unlocked(int slot, bool withoutPin);
    /** The tenth wrong try in a row with erasing on (section 6). */
    void eraseDue();

protected:
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    struct Hidden
    {
        QPointer<QWidget> widget;
        /** Shown at the lock: shown again at the end. */
        bool shown = false;
        /** Closed while locked: not shown again. */
        bool closed = false;
    };
    struct Guarded
    {
        QPointer<QAction> action;
        /** What the app last set: given back at the end. */
        bool enabled = true;
    };

    void unlock(int slot, bool withoutPin);
    void closeMenusAndQuestions();
    void hideWindows();
    void keepOffScreen(QWidget* top, bool shown);
    void hideContent();
    void appeared(QWidget* widget, bool shown);
    void settle();
    void restack();
    void restoreFocus();
    void restoreWindows();
    void restoreContent();
    bool takesInput(const QObject* receiver) const;
    bool keptOffScreen(const QWidget* top) const;
    static Hidden* find(QVector<Hidden>& list, const QWidget* widget);

    QWidget& window;
    std::unique_ptr<LockSession> session;
    QPointer<AirLockScreen> lockScreen;
    QVector<Hidden> windows;
    QVector<Hidden> content;
    QVector<Guarded> guarded;
    /** Where the focus was in the window before the lock, and where the lock had it last. */
    QPointer<QWidget> focusBefore;
    QPointer<QWidget> lockFocus;
    QPointer<QWidget> screenFocus;
    bool settling = false;
    bool restacking = false;
    /** What waits for the lock to open, by name. */
    QVector<QPair<QString, std::function<void()>>> waiting;
    QPointer<AirCallBand> call;
    bool callShowsName = true;
    std::shared_ptr<LockVault::Opened> openedBy;
    /** KHANDAQ (task 18, D8): the second space's slot opened: covered until the window goes. */
    bool leaving = false;
};
