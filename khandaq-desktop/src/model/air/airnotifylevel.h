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

namespace Air {
/**
 * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 9.2, F9): what a notification of a space shows, the four levels of the
 * owner exactly, the same on every client and held to tools/spaces/spaces_vectors.json ("notify"):
 *
 * | Level          | Title            | Body                                         | Avatar   |
 * | Off            | none             | none                                         | none     |
 * | No text        | sender or group  | New message, New reaction, Incoming call...  | sender's |
 * | No sender name | Khandaq          | the text, the reaction, the file's kind      | none     |
 * | Normal         | sender or group  | the text, a group's led by who wrote it      | sender's |
 */
namespace Notify {
enum class Level
{
    Off = 0,
    NoText = 1,
    NoSender = 2,
    Normal = 3,
};

enum class Event
{
    Message,
    GroupMessage,
    Reaction,
    GroupReaction,
    Call,
    File,
    GroupFile,
};

enum class Title
{
    Sender,
    Group,
    Khandaq,
};

enum class Body
{
    Text,
    Reaction,
    FileKind,
    NewMessage,
    NewReaction,
    IncomingCall,
    NewFile,
};

struct Shown
{
    /** False at Off: nothing shows, the rest says nothing. */
    bool shown = false;
    Title title = Title::Khandaq;
    Body body = Body::NewMessage;
    /** A group's line is led by the name of who wrote, reacted or sent. */
    bool author = false;
    bool avatar = false;
    /** The public version on the device's lock screen: "Khandaq", "New message" (the second space's). */
    bool publicVersion = false;
};

/** The title at No sender name: the app's name, the same in every language. */
constexpr const char* appTitle = "Khandaq";

/** What event shows at level, in a space that is the second (secondSpace) or the main. */
Shown shown(Level level, Event event, bool secondSpace);

/** A level from its stored number; another number is Normal, as today's setting is. */
Level levelOf(int stored);

/** The level today's "Hide message text" (notifyHide) maps to: on, no text; off, normal (9.2). */
Level levelOfHide(bool hide);
} // namespace Notify
} // namespace Air
