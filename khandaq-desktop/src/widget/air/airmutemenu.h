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

#include <QLocale>
#include <QPointer>
#include <QString>

#include <functional>

class AirLocal;
class ChatFormHeader;
class QMenu;
class QWidget;

/**
 * KHANDAQ (sounds v2, 30.11.2026): Mute notifications of docs/SOUNDS.md, rule 11, as the desktop
 * shows it in a chat's menus (rule 15): the context menu of its row in the list and the bell in its
 * header. Unmute comes first while the chat is muted, then Choose sound and Turn off sound (rule
 * 10), For 1 hour, 8 hours, 12 hours, 1 day and 3 days, Until a date and time, and Forever. A
 * choice is kept on this device at once (AirLocal::setMutedUntil, AirLocal::setChatSound); nothing
 * is sent to anyone.
 */
namespace AirMuteMenu {

/** The chat a menu is for. */
struct Chat
{
    QPointer<AirLocal> local;
    /** A contact's key, or a group's chat id, as AirLocal keeps a mute under. */
    ToxPk key;
};

/** What the menus need of the app, which the main window gives them (Widget::init). */
struct Sounds
{
    /** Sound set of the settings, which Default plays and names. */
    std::function<QString()> globalSet;
    /** Plays the notification of a set once, as Sound set does (Widget::previewSoundSet). */
    std::function<void(const QString& set)> play;
    /** Stops what play started. */
    std::function<void()> stop;
};

/** Gives the menus what they need of the app; empty ones (the window is gone) play nothing. */
void setSounds(const Sounds& sounds);

/**
 * Choose sound (rule 10): Default (with the set of the settings), each set, No sound, the chat's
 * own checked. Picking one keeps it and plays it, as Sound set does; No sound stops a preview.
 */
void fillSounds(QMenu& menu, const Chat& chat);

/** Fills menu for chat; Until a date and time asks over the window of anchor. */
void fill(QMenu& menu, const Chat& chat, QWidget* anchor);

/**
 * Until a date and time: asks for them over the window of anchor and mutes chat until then. A time
 * not later than now is refused with "Pick a time later than now", and one more than a year ahead
 * mutes it for good (Air::Sounds::mutedUntilPicked).
 */
void askUntil(const Chat& chat, QWidget* anchor);

/**
 * Shows the bell of header, whose click opens the menu for chat under it; the bell is struck
 * through while chat is muted (task 19A).
 */
void attach(ChatFormHeader& header, const Chat& chat);

/**
 * KHANDAQ (10.12.2026, docs/SOUNDS.md rule 11): what Notifications says in a chat's dossier, read
 * with the clock of now (seconds since 1970) as every mute is: "Muted until <time>" while it is
 * muted for a time, "Muted" while it is muted for good, otherwise "Sound off" while the chat has no
 * sound of its own (rule 10) and "On". The time is the clock time for a mute that ends today and
 * the date with the time for a later one, as locale writes them (rule 16).
 */
QString stateText(qint64 mutedUntil, const QString& chatSound, qint64 now, const QLocale& locale);
/**
 * When stateText of a chat muted until mutedUntil next says something else by itself, in seconds
 * since 1970: the end of a mute for a time still ahead of now; 0 for none.
 */
qint64 stateChangesAt(qint64 mutedUntil, qint64 now);

} // namespace AirMuteMenu
