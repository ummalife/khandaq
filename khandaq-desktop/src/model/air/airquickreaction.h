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

#include <QList>
#include <QString>
#include <QStringList>

namespace Air {

/**
 * KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): the double-tap reaction, which a double click
 * puts on a computer. Settings > Chats > Double-click reaction names the reaction a double click on
 * a message puts, a thumbs up at first, or Off; a second double click takes it back, as a pick of
 * it in the bar of the menu does. Here are its rules: what a double click puts (section 4.2), what
 * the setting offers (4.3), which lines take a reaction (2.2) and where on a message a double click
 * reacts (2.3); the gesture is ChatWidget's, the setting Settings::getDoubleTapReaction. Every case
 * of tools/quick-reaction/quick_reaction_vectors.json a computer has is a test
 * (test_airquickreaction). A port of Android's and iOS's QuickReaction.
 */
namespace QuickReaction {

/** What the setting keeps for Off. */
QString off();
/** The reaction of a profile that never chose one: a thumbs up. */
QString thumbsUp();
/** Among the choices: the button at the end of the quick reactions that opens the full list. */
QString every();

/**
 * The reaction a double click puts, empty for Off: what the setting keeps (kept, empty when it
 * keeps nothing) when that is one emoji the rules offer now (hideLiving: Hide emoji of living
 * beings) of at most 16 bytes in UTF-8; a thumbs up for anything else. What is kept is never
 * rewritten here: an emoji the setting hides now comes back when it is turned off.
 */
QString value(const QString& kept, bool hideLiving);
/** One emoji, a whole unit of the rules (docs/DESIGN-emoji.md 2.3), that they offer and a packet carries. */
bool isOne(const QString& emoji, bool hideLiving);
/** Whether a reaction packet carries emoji: some text of at most 16 bytes in UTF-8 (Air::maxEmojiBytes). */
bool carried(const QString& emoji);
/** The choices of the setting, in their order: the quick reactions the rules offer now, every(), off(). */
QStringList choices(bool hideLiving);
/**
 * The full list of reactions, in the menu of a message and in the setting: of each set of a smiley
 * pack the picker offers (SmileyPack::isOfferedInPicker), its emoji, not a shortcode or a smiley a
 * pack may list first, when a packet carries it (D13).
 */
QStringList everyReaction(const QList<QStringList>& sets, bool hideLiving);

/** What says whether a line takes a reaction (section 2.2). */
struct Line
{
    enum class Chat
    {
        Person,
        Group,
        Saved,
    };
    enum class Kind
    {
        /** A text or a file somebody wrote. */
        Message,
        Call,
        /** A line nobody wrote. */
        Service,
    };
    enum class Role
    {
        Member,
        Observer,
        /** Out of the group. */
        Left,
    };

    Chat chat = Chat::Person;
    Kind kind = Kind::Message;
    /**
     * It has the id its reaction is anchored by: the msgV3 hash of a person's text or its file's
     * id; in a group the id toxcore gave a text, a file's id, with the key of its author.
     */
    bool hasId = false;
    /** A private message of a group, to one member or from one. */
    bool groupPrivate = false;
    Role role = Role::Member;
    /** Messages are being chosen (Select). */
    bool choosing = false;
};

/**
 * Whether a line takes a reaction, the one rule of the bar of its menu and of a double click:
 * every note of Saved Messages; a text or a file of a person with its id, ours or theirs; a text or
 * a file of a group with its id, ours or a member's, not a private message, while we are a member
 * who may react (neither an observer nor out of the group). A call line, a line nobody wrote and
 * any line while messages are being chosen take none.
 */
bool takes(const Line& line);

/** The parts of a message, as the vectors name them (section 2.3). */
enum class Part
{
    /** Nothing of a message: the room beside its bubble, a day, a line that is no message. */
    None,
    Words,
    /** The time and the mark of ours. */
    Meta,
    LargeEmoji,
    Link,
    Mention,
    /** The name of the author. */
    Name,
    /** The quote of a reply. */
    Quote,
    /** "edited" before the time. */
    Edited,
    ReadMore,
    /** A reaction's chip. */
    Chip,
    /** A button of a file or a voice note. */
    Button,
    /** A photo or a video, an item of an album. */
    Picture,
    /** A video message. */
    Circle,
    /** The map of a location. */
    Location,
    FileRow,
};

/** The part the vectors call name; None for a name they do not use. */
Part partNamed(const QString& name);
/**
 * Whether a double click on part reacts, on a line that is active (it takes a reaction, nothing is
 * chosen and the setting is not Off): on the words, the bubble around them, the time and the
 * marks, a large emoji. What acts on a click keeps its click, and a picture, a file, a circle and
 * the map open at the first click (D3): a double click there puts nothing. On a computer nothing
 * waits for a second click.
 */
bool reacts(Part part, bool active);

} // namespace QuickReaction
} // namespace Air
