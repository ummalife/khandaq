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
 * KHANDAQ (GRP-08, GRP-09, 10.12.2026): what a message, a file, a private message or a reaction
 * that comes to a group asks of the person on this device, by the rules of
 * docs/DESIGN-group-mentions-hidden.md (Only when someone mentions you, Hide their messages). The
 * mutes, the level of the profile and the chat on the screen are the sounds' (Air::Sounds), which
 * take what this says.
 */
namespace GroupAttention {

/** What comes to a group, as the cases of tools/groups/attention_vectors.json name it. */
enum class Kind
{
    Text,
    File,
    /** A message a member sent us alone in the group. */
    Private,
    /** A member's reaction to a message of ours. */
    ReactionToOurs,
};

struct Arrival
{
    Kind kind = Kind::Text;
    /**
     * A text that names us: our key in its mention block, or our handle or name in its words
     * (GroupMessageDispatcher::markMentionOfUs). A reply to a message of ours is none here.
     */
    bool mentionsUs = false;
    /** Brought by the history of the group (history sync), not live. */
    bool relayed = false;
    /** Only when someone mentions you, of the open profile. */
    bool mentionsOnly = false;
    /** Its author is a member this profile hides (Hide their messages). */
    bool hidden = false;
};

struct Attention
{
    /**
     * It asks for anything at all: it counts unread unless it is read where it lands (a reaction
     * never does), it marks the row, and it may sound. A hidden member's asks for nothing, nor
     * does a relayed file (Widget::groupFileWritten).
     */
    bool counts = false;
    /**
     * It may make the notification and its sound (Air::Sounds::Facts::notified, before the level of
     * the profile): with Only when someone mentions you on, a text or a file of a group that does
     * not mention us is counted without them; a relayed text never makes them (K-01).
     */
    bool notifies = false;
};

Attention attentionOf(const Arrival& arrival);

} // namespace GroupAttention
} // namespace Air
