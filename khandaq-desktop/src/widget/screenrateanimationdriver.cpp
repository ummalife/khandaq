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

#include "screenrateanimationdriver.h"

#include "src/platform/systemappearance.h"

#include <QEvent>
#include <QGuiApplication>
#include <QScreen>
#include <QTimerEvent>
#include <QWindow>

#include <utility>

constexpr int ScreenRateAnimationDriver::qtInterval;
constexpr int ScreenRateAnimationDriver::frameWait;
constexpr int ScreenRateAnimationDriver::recheckInterval;

ScreenRateAnimationDriver::ScreenRateAnimationDriver(QObject* parent)
    : ScreenRateAnimationDriver(
        &ScreenRateAnimationDriver::frontScreenRate,
        [] {
            return SystemAppearance::prefersLessPower() || SystemAppearance::prefersReducedMotion();
        },
        &ScreenRateAnimationDriver::frontWindow, parent)
{
}

ScreenRateAnimationDriver::ScreenRateAnimationDriver(Rate rate_, Slowed slowed_, Front front_,
                                                     QObject* parent)
    : QAnimationDriver(parent)
    , rate{std::move(rate_)}
    , slowed{std::move(slowed_)}
    , front{std::move(front_)}
{
}

bool ScreenRateAnimationDriver::followsScreen(qreal refreshRate, bool slowedDown)
{
    // A screen of 60 Hz says 60 or 59.94, and an unknown rate is 0 or not a number: Qt's step.
    return !slowedDown && refreshRate > 61.0;
}

QWindow* ScreenRateAnimationDriver::frontWindow()
{
    if (QWindow* const focus = QGuiApplication::focusWindow()) {
        return focus;
    }
    // The app is not in front: the first of its windows on screen.
    const QWindowList windows = QGuiApplication::topLevelWindows();
    for (QWindow* const each : windows) {
        if (each->isExposed()) {
            return each;
        }
    }
    return nullptr;
}

qreal ScreenRateAnimationDriver::frontScreenRate()
{
    const QWindow* const inFront = frontWindow();
    const QScreen* const screen = inFront != nullptr && inFront->screen() != nullptr
                                      ? inFront->screen()
                                      : QGuiApplication::primaryScreen();
    return screen != nullptr ? screen->refreshRate() : 0.0;
}

QWindow* ScreenRateAnimationDriver::steppingWindow() const
{
    return isRunning() ? window.data() : nullptr;
}

int ScreenRateAnimationDriver::timerInterval() const
{
    return timerStep;
}

void ScreenRateAnimationDriver::start()
{
    QAnimationDriver::start();
    frameAt = 0;
    checkedAt = 0;
    choose();
}

void ScreenRateAnimationDriver::stop()
{
    timer.stop();
    timerStep = 0;
    // A frame already asked still comes once: the window keeps the filter until it is taken, so
    // the window never repaints itself whole for it.
    if (window && !frameAsked) {
        window->removeEventFilter(this);
        window = nullptr;
    }
    QAnimationDriver::stop();
}

void ScreenRateAnimationDriver::choose()
{
    QWindow* const next = front ? front() : nullptr;
    const bool frames = next != nullptr && next->isExposed()
                        && followsScreen(rate ? rate() : 0.0, slowed && slowed());
    follow(frames ? next : nullptr);
}

void ScreenRateAnimationDriver::follow(QWindow* next)
{
    if (window != next) {
        if (window) {
            window->removeEventFilter(this);
        }
        window = next;
        frameAsked = false;
        if (window) {
            window->installEventFilter(this);
        }
    }
    // With frames, the timer only waits for one that does not come.
    const int step = window ? frameWait : qtInterval;
    if (step != timerStep || !timer.isActive()) {
        timerStep = step;
        timer.start(timerStep, window ? Qt::CoarseTimer : Qt::PreciseTimer, this);
    }
    if (window) {
        askFrame();
    }
}

void ScreenRateAnimationDriver::askFrame()
{
    if (!frameAsked) {
        frameAsked = true;
        window->requestUpdate();
    }
}

bool ScreenRateAnimationDriver::eventFilter(QObject* watched, QEvent* event)
{
    if (event->type() != QEvent::UpdateRequest || watched != window || !frameAsked) {
        return QAnimationDriver::eventFilter(watched, event);
    }
    frameAsked = false;
    if (!isRunning()) {
        window->removeEventFilter(this);
        window = nullptr;
        return true;
    }
    frameAt = elapsed();
    advance();
    if (!window || !isRunning()) {
        return true;
    }
    if (frameAt - checkedAt >= recheckInterval) {
        checkedAt = frameAt;
        choose();
    } else {
        askFrame();
    }
    // The frame was the driver's: a widget window would repaint itself whole for it.
    return true;
}

void ScreenRateAnimationDriver::timerEvent(QTimerEvent* event)
{
    if (event->timerId() != timer.timerId()) {
        QAnimationDriver::timerEvent(event);
        return;
    }
    const qint64 now = elapsed();
    if (window && now - frameAt < frameWait) {
        return;
    }
    advance();
    if (!isRunning()) {
        return;
    }
    // A frame that did not come has the window looked at again at once: hidden, covered, gone.
    if (timerStep == frameWait || now - checkedAt >= recheckInterval) {
        checkedAt = now;
        choose();
    }
}
