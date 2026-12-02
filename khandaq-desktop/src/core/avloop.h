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
#include <QTimer>

#include <functional>

/**
 * KHANDAQ (power, 01.12.2026): the loop of toxav, on the thread it lives on: it iterates while
 * there is a call and rests without one. toxav_iterate does nothing without a call (toxav.c returns
 * at once), and everything that starts one comes from elsewhere: a person's call from tox_iterate,
 * on the Core thread (handle_msi_packet, callback_invite, CoreAV::callCallback), ours from
 * CoreAV::startCall. The audio of a group is decoded in tox_iterate too, so it needs no loop.
 *
 * Whoever adds a call adds it first and calls wake after: a loop that found no call just before has
 * the wake still to come, and one that looks after finds the call.
 */
class AvLoop : public QObject
{
    Q_OBJECT
public:
    /**
     * @param inCall_ whether there is a call, asked on the thread of the loop
     * @param iterate_ iterates once and returns in how many ms it wants to again
     */
    AvLoop(std::function<bool()> inCall_, std::function<unsigned()> iterate_,
           QObject* parent = nullptr);

    /** A call was added: the loop goes on. From any thread. */
    void wake();
    /** On the thread of the loop. */
    void stop();
    /** Whether it will iterate again by itself. On the thread of the loop. */
    bool isRunning() const;

private:
    void tick();

    const std::function<bool()> inCall;
    const std::function<unsigned()> iterate;
    QTimer timer;
};
