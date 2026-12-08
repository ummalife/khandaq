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

#include "lockcover.h"

#include "src/persistence/locksession.h"
#include "src/widget/air/airmediaparts.h"

#include <QAction>
#include <QApplication>
#include <QDialog>
#include <QEvent>
#include <QTimer>
#include <QToolTip>
#include <QWidget>

#include <utility>

namespace {
/** A dialog that holds the rest of the app until it is answered. */
bool isModal(const QWidget* widget)
{
    const auto* const dialog = qobject_cast<const QDialog*>(widget);
    return dialog && (dialog->isModal() || dialog->windowModality() != Qt::NonModal);
}

/** A window the lock leaves alone: a menu (the tray's among them) or a tooltip. */
bool isPassing(const QWidget* top)
{
    const Qt::WindowType type = top->windowType();
    return type == Qt::Popup || type == Qt::ToolTip || type == Qt::Desktop;
}

/** The events by which a person acts: they reach only what the lock lets take input. */
bool isInput(QEvent::Type type)
{
    switch (type) {
    case QEvent::KeyPress:
    case QEvent::KeyRelease:
    case QEvent::ShortcutOverride:
    case QEvent::MouseButtonPress:
    case QEvent::MouseButtonRelease:
    case QEvent::MouseButtonDblClick:
    case QEvent::MouseMove:
    case QEvent::Wheel:
    case QEvent::ContextMenu:
    case QEvent::TouchBegin:
    case QEvent::TouchUpdate:
    case QEvent::TouchEnd:
    case QEvent::TabletPress:
    case QEvent::TabletRelease:
    case QEvent::TabletMove:
    case QEvent::DragEnter:
    case QEvent::DragMove:
    case QEvent::Drop:
    case QEvent::InputMethod:
    case QEvent::ToolTip:
    case QEvent::WhatsThis:
        return true;
    default:
        return false;
    }
}
} // namespace

LockCover::LockCover(QWidget& window_, QObject* parent)
    : QObject(parent)
    , window(window_)
{}

LockCover::~LockCover()
{
    if (qApp) {
        qApp->removeEventFilter(this);
    }
    // The screen holds the session: it goes first, with the window still there.
    delete lockScreen.data();
    // Gone while locked (the app quits): nothing comes back on the screen, but no window stays unable to.
    for (const Hidden& entry : windows) {
        if (entry.widget) {
            entry.widget->setAttribute(Qt::WA_DontShowOnScreen, false);
        }
    }
}

bool LockCover::lock(std::unique_ptr<LockSession> next, AirLockScreen::PasswordCheck profilePassword)
{
    if (locked()) {
        return true;
    }
    if (!next || !next->available()) {
        return false;
    }
    session = std::move(next);
    QWidget* const focused = window.focusWidget();
    focusBefore = focused;

    closeMenusAndQuestions();
    hideWindows();

    lockScreen = new AirLockScreen(&window, *session, std::move(profilePassword));
    lockScreen->setObjectName(QStringLiteral("lockScreen"));
    connect(lockScreen.data(), &AirLockScreen::unlocked, this, &LockCover::unlock);
    connect(lockScreen.data(), &AirLockScreen::eraseDue, this, &LockCover::eraseDue);
    hideContent();

    for (Guarded& entry : guarded) {
        if (entry.action) {
            entry.enabled = entry.action->isEnabled();
            entry.action->setEnabled(false);
        }
    }

    qApp->installEventFilter(this);
    lockScreen->showCall(call.data(), callShowsName);
    lockScreen->open();
    screenFocus = window.focusWidget();
    lockFocus = screenFocus;
    return true;
}

std::shared_ptr<LockVault::Opened> LockCover::takeOpened()
{
    std::shared_ptr<LockVault::Opened> taken;
    taken.swap(openedBy);
    return taken;
}

bool LockCover::locked() const
{
    return !lockScreen.isNull() || leaving;
}

void LockCover::guard(QAction* action)
{
    if (!action) {
        return;
    }
    for (const Guarded& entry : guarded) {
        if (entry.action == action) {
            return;
        }
    }
    Guarded entry;
    entry.action = action;
    entry.enabled = action->isEnabled();
    guarded.append(entry);
    if (locked()) {
        action->setEnabled(false);
    }
    const QPointer<QAction> watched(action);
    connect(action, &QAction::changed, this, [this, watched] {
        // The app turned it on while locked: it waits for the lock to open.
        if (!locked() || !watched || !watched->isEnabled()) {
            return;
        }
        for (Guarded& kept : guarded) {
            if (kept.action == watched) {
                kept.enabled = true;
            }
        }
        watched->setEnabled(false);
    });
}

AirLockScreen* LockCover::screen() const
{
    return lockScreen.data();
}

void LockCover::setCall(AirCallBand* lead, bool showName)
{
    call = lead;
    callShowsName = showName;
    if (lockScreen) {
        lockScreen->showCall(lead, showName);
    }
}

void LockCover::whenOpen(const QString& name, std::function<void()> action)
{
    if (!action) {
        return;
    }
    if (!locked()) {
        action();
        return;
    }
    for (QPair<QString, std::function<void()>>& entry : waiting) {
        if (entry.first == name) {
            entry.second = std::move(action);
            return;
        }
    }
    waiting.append(qMakePair(name, std::move(action)));
}

bool LockCover::eventFilter(QObject* watched, QEvent* event)
{
    // Every event of the app passes here while locked: the type is read first, which costs next to nothing.
    const QEvent::Type type = event->type();
    if (!lockScreen) {
        return QObject::eventFilter(watched, event);
    }
    if (type == QEvent::Shortcut) {
        // A QShortcut or a QAction: only one of the lock acts.
        return !lockScreen->holds(watched);
    }
    if (isInput(type)) {
        return watched->isWidgetType() && !takesInput(watched);
    }
    if (!watched->isWidgetType()) {
        return QObject::eventFilter(watched, event);
    }
    QWidget* const widget = static_cast<QWidget*>(watched);
    switch (type) {
    case QEvent::Show:
        appeared(widget, true);
        break;
    case QEvent::ZOrderChange:
        appeared(widget, false);
        break;
    case QEvent::Close:
        if (Hidden* const entry = find(windows, widget)) {
            entry->closed = true;
        }
        if (Hidden* const entry = find(content, widget)) {
            entry->closed = true;
        }
        break;
    case QEvent::FocusIn:
        if (lockScreen->holds(widget)) {
            lockFocus = widget;
        }
        break;
    default:
        break;
    }
    return QObject::eventFilter(watched, event);
}

void LockCover::unlock(int slot, bool withoutPin)
{
    if (!lockScreen) {
        return;
    }
    qApp->removeEventFilter(this);
    AirLockScreen* const done = lockScreen.data();
    lockScreen.clear();
    for (QWidget* const dialog : done->openDialogs()) {
        dialog->close();
    }
    // KHANDAQ (task 18, D6): a recovery key's slot is kept for the new PIN, which keeps its SK.
    openedBy.reset();
    if (slot == 1) {
        // KHANDAQ (task 18, D8; DESIGN-spaces.md 3.3): the second space's PIN opened its slot: the main space stops
        // and nothing of it shows again, nor does what waited for it. The slot goes to the switch (takeOpened).
        const std::shared_ptr<LockVault::Opened> taken = std::make_shared<LockVault::Opened>();
        if (session->takeOpened(*taken)) {
            openedBy = taken;
        }
        done->hide();
        done->deleteLater();
        session.release()->deleteLater();
        waiting.clear();
        // Still locked for the window, whose space goes: no link or file is handed to it meanwhile.
        leaving = true;
        emit unlocked(slot, withoutPin);
        return;
    }
    if (withoutPin) {
        const std::shared_ptr<LockVault::Opened> taken = std::make_shared<LockVault::Opened>();
        if (session->takeOpened(*taken)) {
            openedBy = taken;
        }
    }
    // Both are inside the signal that opened the lock: they go once it returns.
    done->hide();
    done->deleteLater();
    session.release()->deleteLater();

    for (const Guarded& entry : guarded) {
        if (entry.action) {
            entry.action->setEnabled(entry.enabled);
        }
    }
    restoreContent();
    restoreWindows();
    if (focusBefore && focusBefore->isVisible()) {
        focusBefore->setFocus(Qt::OtherFocusReason);
    }
    focusBefore.clear();
    lockFocus.clear();
    screenFocus.clear();
    emit unlocked(slot, withoutPin);
    // What waited for the lock, now that the window shows what it held.
    const QVector<QPair<QString, std::function<void()>>> due = waiting;
    waiting.clear();
    for (const QPair<QString, std::function<void()>>& entry : due) {
        entry.second();
    }
}

void LockCover::closeMenusAndQuestions()
{
    // Menus stack; each close takes the top one. The bound keeps a menu that refuses to close from looping.
    for (int i = 0; i < 16; ++i) {
        QWidget* const popup = QApplication::activePopupWidget();
        if (!popup) {
            break;
        }
        popup->close();
        if (QApplication::activePopupWidget() == popup) {
            popup->hide();
        }
    }
    QToolTip::hideText();

    // A modal question would hold the lock screen too: it is answered as Cancel. Hidden, it could not be shown
    // again, as hiding ends its exec() all the same.
    QVector<QPointer<QDialog>> questions;
    for (QWidget* const top : QApplication::topLevelWidgets()) {
        if (top->isVisible() && isModal(top)) {
            questions.append(static_cast<QDialog*>(top));
        }
    }
    for (const QPointer<QDialog>& question : questions) {
        if (QDialog* const asked = question.data()) {
            asked->reject();
        }
    }
}

void LockCover::hideWindows()
{
    for (QWidget* const top : QApplication::topLevelWidgets()) {
        if (top != &window && top->isVisible() && !isPassing(top)) {
            keepOffScreen(top, true);
        }
    }
}

void LockCover::keepOffScreen(QWidget* top, bool shown)
{
    Hidden* const entry = find(windows, top);
    if (shown) {
        top->hide();
    }
    // Shown while locked, it stays off the screen: Qt counts it as shown and draws it nowhere until the end.
    top->setAttribute(Qt::WA_DontShowOnScreen, true);
    if (entry) {
        entry->shown = entry->shown || shown;
        entry->closed = false;
        return;
    }
    Hidden added;
    added.widget = top;
    added.shown = shown;
    windows.append(added);
}

void LockCover::hideContent()
{
    // What the window holds goes from sight and from a screen reader: a covered widget would still be read out.
    for (QObject* const child : window.children()) {
        if (!child->isWidgetType()) {
            continue;
        }
        QWidget* const widget = static_cast<QWidget*>(child);
        if (widget->isWindow() || widget->isHidden() || lockScreen->holds(widget)) {
            continue;
        }
        widget->hide();
        if (Hidden* const entry = find(content, widget)) {
            entry->closed = false;
            continue;
        }
        Hidden added;
        added.widget = widget;
        added.shown = true;
        content.append(added);
    }
}

void LockCover::appeared(QWidget* widget, bool shown)
{
    if (lockScreen->holds(widget)) {
        return;
    }
    if (widget->isWindow()) {
        if (!shown || widget == &window || isPassing(widget)) {
            return;
        }
        // Before Qt maps it: the attribute keeps it off the screen.
        keepOffScreen(widget, false);
        if (isModal(widget)) {
            const QPointer<QDialog> question(static_cast<QDialog*>(widget));
            QTimer::singleShot(0, this, [question] {
                if (QDialog* const asked = question.data()) {
                    asked->reject();
                }
            });
        }
        return;
    }
    if (widget->parentWidget() != &window) {
        return;
    }
    // Something of the window came up over the lock (a toast, a dialog, a banner): the lock goes back on top now,
    // and the newcomer goes from sight once its own showing is over.
    restack();
    if (!settling) {
        settling = true;
        QTimer::singleShot(0, this, &LockCover::settle);
    }
}

void LockCover::settle()
{
    settling = false;
    if (!lockScreen) {
        return;
    }
    hideContent();
    restack();
    restoreFocus();
}

void LockCover::restack()
{
    // Each raise sends the raised widget a ZOrderChange, which comes back here for one the lock does not hold.
    if (restacking) {
        return;
    }
    restacking = true;
    lockScreen->raise();
    for (QWidget* const dialog : lockScreen->openDialogs()) {
        dialog->raise();
    }
    restacking = false;
}

void LockCover::restoreFocus()
{
    QWidget* const focused = window.focusWidget();
    if (focused && lockScreen->holds(focused) && focused->isVisible()) {
        return;
    }
    if (lockFocus && lockFocus->isVisible()) {
        lockFocus->setFocus(Qt::OtherFocusReason);
    } else if (screenFocus && screenFocus->isVisible()) {
        screenFocus->setFocus(Qt::OtherFocusReason);
    } else {
        lockScreen->setFocus(Qt::OtherFocusReason);
    }
}

void LockCover::restoreWindows()
{
    const bool active = QApplication::activeWindow() == &window;
    const QVector<Hidden> kept = windows;
    windows.clear();
    for (const Hidden& entry : kept) {
        QWidget* const top = entry.widget.data();
        if (!top) {
            continue;
        }
        top->setAttribute(Qt::WA_DontShowOnScreen, false);
        if (top->isVisible()) {
            // Shown while locked: Qt counts it as shown, so it is shown again to reach the screen.
            top->setVisible(false);
            top->setVisible(true);
        } else if (entry.shown && !entry.closed) {
            top->setVisible(true);
        }
    }
    if (active) {
        // The person typed in the main window: a window that comes back does not take the keyboard from it.
        window.raise();
        window.activateWindow();
    }
}

void LockCover::restoreContent()
{
    const QVector<Hidden> kept = content;
    content.clear();
    for (const Hidden& entry : kept) {
        if (entry.widget && entry.shown && !entry.closed) {
            entry.widget->show();
        }
    }
}

bool LockCover::takesInput(const QObject* receiver) const
{
    if (lockScreen->holds(receiver)) {
        return true;
    }
    const QWidget* const top = static_cast<const QWidget*>(receiver)->window();
    // The window under the lock and the windows kept off the screen take nothing; a menu of the tray still does.
    return top != &window && !keptOffScreen(top);
}

bool LockCover::keptOffScreen(const QWidget* top) const
{
    for (const Hidden& entry : windows) {
        if (entry.widget.data() == top) {
            return true;
        }
    }
    return false;
}

LockCover::Hidden* LockCover::find(QVector<Hidden>& list, const QWidget* widget)
{
    for (Hidden& entry : list) {
        if (entry.widget.data() == widget) {
            return &entry;
        }
    }
    return nullptr;
}
