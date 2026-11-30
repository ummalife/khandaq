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

#include <QPointer>

class AirLocal;
class ChatFormHeader;
class QMenu;
class QWidget;

/**
 * KHANDAQ (sounds v2, 30.11.2026): Mute notifications of docs/SOUNDS.md, rule 11, as the desktop
 * shows it in a chat's menus (rule 15): the context menu of its row in the list and the bell in its
 * header. Unmute comes first while the chat is muted, then For 1 hour, 8 hours, 12 hours, 1 day and
 * 3 days, Until a date and time, and Forever. A choice is kept on this device at once
 * (AirLocal::setMutedUntil); nothing is sent to anyone.
 */
namespace AirMuteMenu {

/** The chat a menu is for. */
struct Chat
{
    QPointer<AirLocal> local;
    /** A contact's key, or a group's chat id, as AirLocal keeps a mute under. */
    ToxPk key;
};

/** Fills menu for chat; Until a date and time asks over the window of anchor. */
void fill(QMenu& menu, const Chat& chat, QWidget* anchor);

/**
 * Until a date and time: asks for them over the window of anchor and mutes chat until then. A time
 * not later than now is refused with "Pick a time later than now", and one more than a year ahead
 * mutes it for good (Air::Sounds::mutedUntilPicked).
 */
void askUntil(const Chat& chat, QWidget* anchor);

/** Shows the bell of header, whose click opens the menu for chat under it. */
void attach(ChatFormHeader& header, const Chat& chat);

} // namespace AirMuteMenu
