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

/*
 * KHANDAQ (parity CNT-07, 10.12.2026): several chats of the list chosen at once and deleted with one
 * question, as iOS has it (ChatListController, Select in the menu of a row): the head of the list
 * counts them, Delete asks "Delete selected chats (N)?", and the conversations with people go from
 * this device while the groups chosen are left. On a computer the mouse and the keys choose too:
 * Ctrl-click (Cmd-click on a Mac) takes a chat in or out, Shift-click takes in the run from the last
 * one, Esc ends.
 */

#pragma once

#include "src/model/air/airmodel.h"

#include <QSet>
#include <QString>
#include <QStringList>

namespace Air {

/**
 * Whether a row can be chosen: a conversation with a person, a group (Khandaq Community too) and
 * Saved Messages, the rows whose menu has Select (docs/MESSAGE-MENU.md 5.1, the `row` cases of
 * tools/message-menu); not a contact with no conversation, which has nothing to delete (iOS
 * chooses only rows with a chat).
 */
bool isChoosable(const Entry& entry);

/**
 * The chats chosen, by the ids of their rows. It knows nothing of the list's order: the calls that
 * need it take the ids of the rows that can be chosen, in the order the list shows them.
 */
class ChatChoice
{
public:
    bool isActive() const;
    int count() const;
    bool contains(const QString& entryId) const;
    /** The chats chosen in the order given (the list's order); ids not in it are left out. */
    QStringList inOrder(const QStringList& order) const;
    /** Where a Shift-click starts from: the chat chosen or taken away last. */
    QString anchor() const;

    /** Starts the choice with entryId chosen; a choice going on takes it in. */
    void start(const QString& entryId);
    /**
     * Chooses entryId or takes it away (a click while choosing, a Ctrl-click, Space); a choice not
     * going on starts with it. The last one taken away ends the choice, as with messages.
     */
    void toggle(const QString& entryId);
    /**
     * Shift-click: takes in every chat of choosable, the rows that can be chosen in the list's
     * order, from the anchor to entryId, both included; the anchor stays where it was. With no
     * choice going on, or the anchor no more in the list, entryId alone is taken in and becomes the
     * anchor. An entryId not in choosable changes nothing.
     */
    void extend(const QString& entryId, const QStringList& choosable);
    /**
     * The rows the list can still choose from: a chat chosen that is not among them any more
     * (deleted, left, out of the filter or the search, a contact with no conversation now) leaves
     * the choice, and none left ends it.
     */
    void keep(const QStringList& choosable);
    void end();

private:
    QSet<QString> chosen;
    QString last;
    bool active = false;
};

} // namespace Air
