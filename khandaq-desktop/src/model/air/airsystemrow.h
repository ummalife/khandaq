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

#include "src/model/names/namerules.h"
#include "src/model/systemmessage.h"

#include <QString>
#include <QVector>

class ToxPk;

/**
 * KHANDAQ (30.11.2026, owner task 9): the words of a system row of a transcript ("Amina has joined
 * the group") as parts, so that the name of a member in them stands apart and opens the member's
 * menu, as their name over a message does.
 *
 * The row is the pattern of its language with its arguments put in where its placeholders stand:
 * where a name is comes from the pattern, never from looking for the name in the words, so two
 * members of one name, a name that is a word of the pattern and an Arabic pattern that puts the
 * name elsewhere all hold. Every name goes in through systemRowName, as plain text between the
 * marks of a first strong isolate (U+2068 ... U+2069), and nothing of a name is read as markup
 * (docs/NAMES.md §6.1 to §6.3). The arguments are put in at once, never one after another, so a
 * "%2" in a name stays in it.
 *
 * The member a name is of is known by their key, which a new row keeps in its last argument
 * (memberKeyArg); a row of before has none, and its name is plain words: it is never guessed from
 * the name.
 */
namespace Air {

/** One piece of a system row, in the order of its language. */
struct SystemRowPart
{
    enum class Kind
    {
        /** Words of the pattern. */
        Words,
        /** The name of a member, from systemRowName. */
        Name,
        /** Other words a person chose (the title of a group, a status), isolated as a name is. */
        Value,
    };

    Kind kind = Kind::Words;
    /** What the part shows: a name and a value with the marks of their isolation around them. */
    QString text;
    /**
     * A name: the member's key, 64 hexadecimal digits in upper case (a key in the group for a group,
     * the contact's for a person); empty for a row that keeps none.
     */
    QString key;
    /**
     * A name and a value: the words shown, without the marks of their isolation (systemRowNameText
     * for a name).
     */
    QString plain;
};

/** A name of a system row: where it stands in SystemRow::text(), its marks included. */
struct SystemRowName
{
    int part = -1;
    int start = 0;
    int length = 0;
    QString key;
    QString name;
};

struct SystemRow
{
    QVector<SystemRowPart> parts;

    /** The words the row shows: its parts in their order, the marks of isolation in them. */
    QString text() const;
    /** The same words without the marks: what a copy takes and a screen reader says. */
    QString plainText() const;
    /** The names in the row, in the order of the words. */
    QVector<SystemRowName> names() const;
};

/** What a placeholder of a pattern is filled with. */
struct SystemRowArg
{
    SystemRowPart::Kind kind = SystemRowPart::Kind::Words;
    QString text;
    /** A name: the member's key, as SystemRowPart::key; empty when it is not known. */
    QString key;
    /** A name: whose key it is, a member's or a contact's, for the fallback label of the key. */
    Names::Role role = Names::Role::Member;
};

/** The first strong isolate (U+2068) and the pop directional isolate (U+2069) around a name. */
constexpr ushort isolateOpen = 0x2068;
constexpr ushort isolateClose = 0x2069;

/**
 * Words between the marks of a first strong isolate: they take their own direction and keep it.
 * KHANDAQ (names, 01.12.2026): Names::isolate, the one isolation of every name and value put into
 * words (docs/NAMES.md §6.2).
 */
QString isolated(const QString& words);

/**
 * Words someone chose (a title, a file name) as a system row shows them. KHANDAQ (names,
 * 01.12.2026): Names::sanitizeDisplayText (docs/NAMES.md §8): on one line, without the controls of
 * direction, the other control characters and the invisible ones.
 */
QString systemRowWords(const QString& words);

/**
 * The one point a name of a member passes before a system row shows it: the words of the name,
 * without the marks of its isolation. KHANDAQ (names, 01.12.2026): as this device shows a name it
 * keeps (Names::keptName, docs/NAMES.md §5): cleaned (Names::cleanIncomingName), the fallback
 * label of key in the language of the row ("Member #A1B2C3", or "Contact #A1B2C3" for role
 * Contact) for a name that cleans to nothing or is a stand-in ("Peer 7"), and with the end of key a
 * name was kept with beside another member of its name. A row of before keeps no key: its name
 * cleaned, and no label of a key it does not have.
 */
QString systemRowNameText(const QString& name, const QString& key = QString(),
                          Names::Role role = Names::Role::Member);

/** The one way a name of a member goes into a system row: systemRowNameText, isolated. */
QString systemRowName(const QString& name, const QString& key = QString(),
                      Names::Role role = Names::Role::Member);

/**
 * The pattern with %1 to %9 replaced by args, each where its placeholder stands and as many times as
 * it stands there; a placeholder without an argument stays as it is. The arguments are put in once,
 * so a "%2" in a name stays in it.
 */
SystemRow fillSystemRow(const QString& pattern, const QVector<SystemRowArg>& args);

/** The argument of a system row that keeps the key of the member it names. */
constexpr int memberKeyArg = 3;

/** Whether a row of this type names a member, and keeps their key in memberKeyArg. */
bool namesMember(SystemMessageType type);

/**
 * The key a row keeps of the member it names, upper case; empty for a row of before, a row that
 * names nobody and anything that is not a key.
 */
QString systemRowKey(const SystemMessage& message);

/** The arguments of a row with the key of the member it names put in memberKeyArg. */
SystemMessage::Args withMemberKey(SystemMessage::Args args, const ToxPk& key);

/** A system row in the current language: its pattern, filled with its arguments as parts. */
SystemRow systemRow(const SystemMessage& message);

} // namespace Air
