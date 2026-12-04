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

#include "locktries.h"

#include <QString>

#include <functional>

/**
 * KHANDAQ (task 18, D2; docs/DESIGN-spaces.md section 6, "Where it is kept"): the wrong tries of the
 * lock kept beside the vault, in lock.state with an HMAC under a key that needs no PIN, and a copy of
 * n, the end of the wait and the running time written last in a second place. Both are read; the
 * larger n and end of the wait and the smaller running time are taken. A record that fails its HMAC
 * counts as n = 5. Tamper-evident, not tamper-proof: what holds after that is the vault's own cost per
 * guess (5.3).
 *
 * The key and the copy live in the system's credential store where there is one (macOS, Windows),
 * under names no profile can take; elsewhere the key is a file beside the record and there is no
 * copy.
 */
class LockStore
{
public:
    /** A second place: load(name, value) and save(name, value), as CredentialStore has them. */
    struct Place
    {
        std::function<bool(const QString&, QString&)> load;
        std::function<bool(const QString&, const QString&)> save;
    };

    LockStore(const QString& folder, const Place& place, bool eraseOn);

    /** The store in folder (the settings folder), with the credential store as its second place when
     * the system has one. */
    static LockStore inFolder(const QString& folder, bool eraseOn);

    /** The wrong tries as they were kept: a fresh count when nothing was, n = 5 for a record that fails. */
    LockTries::Lock load();

    /** Writes the record and its copy; false when the record could not be written. */
    bool save(const LockTries::Lock& lock);

    QString statePath() const;

private:
    QByteArray key(bool make);

    QString folder;
    Place place;
    bool eraseOn;
};
