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

#include "airnotifylevel.h"

namespace Air {
namespace Notify {
namespace {
bool isGroup(Event event)
{
    return event == Event::GroupMessage || event == Event::GroupReaction || event == Event::GroupFile;
}

/** What says only that something came, by what it is. */
Body noTextBody(Event event)
{
    switch (event) {
    case Event::Reaction:
    case Event::GroupReaction:
        return Body::NewReaction;
    case Event::Call:
        return Body::IncomingCall;
    case Event::File:
    case Event::GroupFile:
        return Body::NewFile;
    case Event::Message:
    case Event::GroupMessage:
        break;
    }
    return Body::NewMessage;
}

/** What it says. */
Body contentBody(Event event)
{
    switch (event) {
    case Event::Reaction:
    case Event::GroupReaction:
        return Body::Reaction;
    case Event::Call:
        return Body::IncomingCall;
    case Event::File:
    case Event::GroupFile:
        return Body::FileKind;
    case Event::Message:
    case Event::GroupMessage:
        break;
    }
    return Body::Text;
}
} // namespace

Shown shown(Level level, Event event, bool secondSpace)
{
    Shown made;
    if (level == Level::Off) {
        return made;
    }
    made.shown = true;
    const bool group = isGroup(event);
    switch (level) {
    case Level::NoText:
        made.title = group ? Title::Group : Title::Sender;
        made.body = noTextBody(event);
        made.avatar = true;
        break;
    case Level::NoSender:
        made.title = Title::Khandaq;
        made.body = contentBody(event);
        break;
    case Level::Normal:
    case Level::Off:
        // As today: a group's message, reaction or file is led by the name of who wrote, reacted or sent it.
        made.title = group ? Title::Group : Title::Sender;
        made.body = contentBody(event);
        made.author = group;
        made.avatar = true;
        break;
    }
    made.publicVersion = secondSpace;
    return made;
}

Level levelOf(int stored)
{
    switch (stored) {
    case static_cast<int>(Level::Off):
        return Level::Off;
    case static_cast<int>(Level::NoText):
        return Level::NoText;
    case static_cast<int>(Level::NoSender):
        return Level::NoSender;
    default:
        break;
    }
    return Level::Normal;
}

Level levelOfHide(bool hide)
{
    return hide ? Level::NoText : Level::Normal;
}
} // namespace Notify
} // namespace Air
