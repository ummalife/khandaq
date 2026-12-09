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

#include <chrono>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <mutex>
#include <string>
#include <thread>

/**
 * KHANDAQ (09.12.2026): a watch over a call that may never return on the main thread, as
 * Translator::translate did when a handler registered another one. A call that locks a mutex its
 * own thread holds blocks for good, so no check after it can fail: the watch, on a thread of its
 * own, ends the test with a failure that says what hung once the time is up. Made before the call,
 * gone after it.
 */
class DeadlockWatch
{
public:
    DeadlockWatch(std::string what_, std::chrono::milliseconds limit_)
        : what{std::move(what_)}
        , limit{limit_}
        , watcher{[this] { watch(); }}
    {
    }

    ~DeadlockWatch()
    {
        {
            const std::lock_guard<std::mutex> guard(mutex);
            done = true;
        }
        returned.notify_all();
        watcher.join();
    }

    DeadlockWatch(const DeadlockWatch&) = delete;
    DeadlockWatch& operator=(const DeadlockWatch&) = delete;

private:
    void watch()
    {
        std::unique_lock<std::mutex> guard(mutex);
        if (returned.wait_for(guard, limit, [this] { return done; })) {
            return;
        }
        const std::string said =
            what + " did not return within " + std::to_string(limit.count()) + " ms: a deadlock";
        std::fprintf(stderr, "FAIL!  : %s\n", said.c_str());
        std::fflush(stderr);
        std::fflush(stdout);
        // The hung thread holds the mutex for good: nothing else could end the test.
        std::_Exit(EXIT_FAILURE);
    }

    const std::string what;
    const std::chrono::milliseconds limit;
    std::mutex mutex;
    std::condition_variable returned;
    bool done = false;
    // Last: it starts once the members it reads are made.
    std::thread watcher;
};
