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

#include "src/core/toxpk.h"

#include <QByteArray>
#include <QObject>

class Core;
class History;
class Settings;

namespace Air {
class EntryMarksStore;
}

/**
 * KHANDAQ (inbox #74): keeps with the profile the keys toxcore gives us in the groups (spec D1),
 * which Core holds while it runs (Air::OwnGroupKeys), and fills the ledger of the texts we sent
 * (D2) once for each group from what the history keeps of ours: what was sent before this build
 * kept a ledger. The ledger itself is written as the texts go (ChatHistory::onTextWent).
 *
 * Made before Core starts (Widget::onCoreChanged): Core takes the keys kept
 * (Core::restoreOwnGroupKeys), and those it noted before, at the joins of the groups the profile
 * keeps to join again, are kept now; the others as Core notes them (Core::ownGroupKeyNoted), on
 * this thread, never under the lock of Core. While no history is kept
 * (Settings::getEnableLogging), nothing is.
 */
class OwnGroupLedger : public QObject
{
    Q_OBJECT
public:
    OwnGroupLedger(Core& core, History* history, const Settings& settings,
                   Air::EntryMarksStore* entryStore, QObject* parent = nullptr);

private:
    /**
     * Keeps a key of ours in the group; the first of a group fills the ledger of the group from
     * the history first (fill), once: the history keeps no key of a group it did not fill.
     */
    void keep(const QByteArray& chatId, const ToxPk& key, bool firstOfGroup);
    /**
     * Our texts the history keeps in the group, with the ids the entry store keeps
     * (LocalStore::wireLimit), into the ledger, under key: the one the group gave us, which
     * the history does not keep with our texts. Private messages, which never went to the group,
     * are left out. key is kept last, as the sign it was done.
     */
    void fill(const QByteArray& chatId, const ToxPk& key);
    bool keepsHistory() const;

    History* const history;
    const Settings& settings;
    Air::EntryMarksStore* const entryStore;
    const ToxPk self;
};
