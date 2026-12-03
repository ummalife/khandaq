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

class QMenu;
class QWidget;

/**
 * KHANDAQ (task 19A, 03.12.2026): the Edit menu of the menu bar on macOS, which stood empty. Its
 * commands act on the widget that has the focus, as its own keys do: a text field takes them
 * itself, and another widget (the transcript) runs its own action for the same keys (Copy, Select
 * All). A command that cannot act there now is disabled while the menu is open. The commands carry
 * no shortcut of their own: the keys stay with the widgets, which already take them.
 */
namespace AirEditMenu {

enum class Command
{
    Undo,
    Redo,
    Cut,
    Copy,
    Paste,
    SelectAll,
};

/** Whether command can act on target now; false for no target. */
bool canRun(Command command, QWidget* target);

/** Runs command on target; false when it cannot act there now. */
bool run(Command command, QWidget* target);

/**
 * Fills menu with Undo and Redo, Cut, Copy and Paste, and Select All, in the words of the
 * language, acting on the widget with the focus when one is chosen.
 */
void fill(QMenu& menu);

} // namespace AirEditMenu
