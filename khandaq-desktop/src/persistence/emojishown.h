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

#include <QString>

/**
 * KHANDAQ (task 27, docs/DESIGN-emoji.md): the emoji rules (EmojiRules) with this profile's Settings,
 * Chats, Hide emoji of living beings, for whatever draws, offers, copies or forwards and has no
 * Settings of its own (the chips of reactions, the marks of the chat list). Settings keeps it in step
 * when it loads the switch and when the switch changes.
 */
namespace EmojiShown {

bool hidesLivingBeings();
void setHidesLivingBeings(bool hide);
/** The text as it is drawn here: without the emoji the rules hide. */
QString drawn(const QString& text);
/** Whether the text is drawn as the line "Emoji hidden": it had something, nothing visible is left. */
bool showsHiddenNote(const QString& text);
/** Whether a picker, the quick reactions or a reaction of ours may offer or use the emoji here. */
bool offered(const QString& emoji);

} // namespace EmojiShown
