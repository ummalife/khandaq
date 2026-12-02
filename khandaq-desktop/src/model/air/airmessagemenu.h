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
 * KHANDAQ (wave 1, 30.11.2026): the menu of a message as Telegram has it, the same on the three
 * clients (spec-wave1 B): which actions a message offers and in what order, the line under them
 * that says when the person read it, and what a forward carries and where it goes.
 */

#pragma once

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmodel.h"
#include "src/model/ichatlog.h"

#include <QString>
#include <QVector>

#include <functional>

namespace Air {

/** An action of the menu of a message, in the order the menu shows them. */
enum class MessageAction
{
    Reply,
    Edit,
    Pin,
    Unpin,
    CopyText,
    CopyLink,
    CopyPhoto,
    Translate,
    Forward,
    Delete,
    Report,
    Select,
};

/** What an entry of a conversation is, for its menu. */
enum class MessageKind
{
    Text,
    /** A picture: Copy Photo copies it when it has no words. */
    Photo,
    /** Any other file, a voice note or a video among them. */
    File,
};

/** What the menu of a message knows of it. */
struct MessageFacts
{
    /** We wrote it, on this device or another of ours. */
    bool ours = false;
    /** It is in a group, not between two people or in Saved Messages. */
    bool inGroup = false;
    MessageKind kind = MessageKind::Text;
    /** It has words to copy: a text, or a picture with words under it. */
    bool hasWords = false;
    /** KHANDAQ (parity MSG-06): the link of its words Copy Link takes (linkToCopy), or empty. */
    QString link;
    /** Its words may still change (the rules of an edit: a text of ours, its id, 48 hours). */
    bool editable = false;
    /** A reply to it can be written, here or in a private message. */
    bool canReply = false;
    /** It is the message pinned in its conversation. */
    bool pinned = false;
    /** The device has a translator of its own: never on the desktop. */
    bool canTranslate = false;
    /**
     * It is no longer on its way: a text that went (or came), a file whole here. A file goes on, is
     * copied and is deleted only then; a text is deleted only then, as the dispatcher would send it
     * still.
     */
    bool ready = true;
    /** Report on it goes to support (a message of someone else in a group). */
    bool canReport = false;
};

/**
 * The actions the menu of a message offers, in their order: Reply, Edit, Pin or Unpin, Copy Text
 * and Copy Link of words with one (or Copy Photo for a picture without words), Translate, Forward,
 * Delete, Report, Select. One the
 * message or the device does not have is left out: Edit only on a text of ours that may change,
 * Translate only where the device translates, Report only on someone else's in a group, Forward
 * of a file only once it is whole here, Delete only of what is no longer on its way.
 */
QVector<MessageAction> messageActions(const MessageFacts& facts);

/** Whether a deletion of these messages can go to everyone, or stays on this device. */
enum class DeleteReach
{
    /** "Delete for Me" only: one of them is someone else's, or has no id the others know. */
    ForMe,
    /** "Delete for Me" or "Delete for Everyone": all are ours, each with its id. */
    ForEveryone,
};

/** What a deletion knows of one message. */
struct DeleteFacts
{
    DeleteFacts() = default;
    DeleteFacts(bool ours_, bool anchored_);

    bool ours = false;
    /** The id the others know it by: a msgV3 hash, a group's message id or a file id. */
    bool anchored = false;
};

/** ForEveryone when every message is ours and anchored; ForMe for none, or any other. */
DeleteReach deleteReach(const QVector<DeleteFacts>& messages);

/** The state the line under the menu of a message of ours says. */
enum class FooterState
{
    /** No line: someone else's message, a group, Saved Messages or one that failed. */
    None,
    /** It has not reached the person yet. */
    Sending,
    /** It reached them: a tick and "delivered at 15:32", or "delivered" when the time is not known. */
    Delivered,
    /** They read it: two ticks and "today at 15:32", or "read" when the time is not known. */
    Read,
};

/** The line under the menu of a message: its state, and since when, if known. */
struct MessageFooter
{
    MessageFooter() = default;
    MessageFooter(FooterState state_, qint64 atMs_);

    FooterState state = FooterState::None;
    /** When it was read or delivered, in milliseconds since 1970; -1 when not known. */
    qint64 atMs = -1;

    bool operator==(const MessageFooter& other) const;
};

/** What the line under the menu knows of a message. */
struct FooterFacts
{
    bool ours = false;
    /** Between two people: a group or Saved Messages has no line. */
    bool personal = false;
    /** It could not be sent. */
    bool failed = false;
    /** It reached the person (its receipt came, or its file ended). */
    bool delivered = false;
    /** When it was sent, in milliseconds since 1970. */
    qint64 timeMs = 0;
    /** Up to which time of ours the person read (LocalStore::seenUpTo); -1 for nothing. */
    qint64 seenUpTo = -1;
    /** When the receipt that read it came (LocalStore::readAt); -1 when not known. */
    qint64 readAtMs = -1;
    /** When it was delivered (LocalStore::deliveredAt); -1 when not known. */
    qint64 deliveredAtMs = -1;
};

/**
 * The line under the menu of a message of ours between two people: read (with the time the
 * receipt came, when known), else delivered (with its time, when known), else sending. None for
 * someone else's message, a group, Saved Messages, and a message that failed.
 */
MessageFooter messageFooter(const FooterFacts& facts);

/** The mark that opens the header of a forward in its text; every client looks for it. */
QString forwardMark();

/**
 * The text without the headers of earlier forwards: every line at its start that opens with the
 * mark goes, so that a forward of a forward carries one header (iOS
 * MessageReplyHelper.stripForwardedHeader).
 */
QString stripForwardHeaders(const QString& text);

/** KHANDAQ (01.12.2026, #102): a forward as its text carries it (readForward). */
struct ForwardedText
{
    /** What its first line says after the mark, "Forwarded from Amina"; empty for no forward. */
    QString source;
    /** Where the words forwarded start in the text; 0 for no forward. */
    int bodyStart = 0;
};

/**
 * KHANDAQ (01.12.2026, #102): the header of a forward at the start of a text: the lines that open
 * with the mark (stripForwardHeaders), with words under them. One with nothing under it is words.
 */
ForwardedText readForward(const QString& text);

/** One message a forward carries. */
struct ForwardItem
{
    /** "Forwarded from Bilal", without the mark. */
    QString header;
    /** The words, as a quote of it carries them; empty for a file. */
    QString body;
    /** The file on this device; empty for a text. */
    QString filePath;
};

/** Where a forward goes, by the id of its row in the list. */
struct ForwardRoute
{
    enum class Kind
    {
        None,
        Saved,
        Friend,
        Group,
    };
    Kind kind = Kind::None;
    /** The key of the contact or the id of the group, as the row id carries it. */
    QString key;
};

/** "saved", "f:<public key>" or "c:<group id>" (AirSource); None for any other id. */
ForwardRoute forwardRoute(const QString& entryId);

/** What sends a forward on: a text or a file to a contact, a group, or Saved Messages. */
struct ForwardSinks
{
    std::function<void(const ForwardRoute& route, const QString& text)> text;
    std::function<void(const ForwardRoute& route, const QString& filePath)> file;
};

/**
 * Sends items on to the chat of the row entryId, in their order. A text goes with its header, the
 * mark first, on the line over its words; to Saved Messages without it, as iOS keeps it there. A
 * file goes as a file, but not to Saved Messages, which keeps text. False, and nothing sent, for
 * an id that names no chat.
 */
bool forwardTo(const QString& entryId, const QVector<ForwardItem>& items,
               const ForwardSinks& sinks);

/**
 * The rows a forward can go to, as the chat picker offers them: Saved Messages first (not for a
 * forward with a file in it), then the contacts and the groups, the latest activity first. A
 * contact without a conversation is offered too: the forward starts one.
 */
QVector<Entry> forwardTargets(const QVector<Entry>& entries, bool withFiles);

/** How far from the time of a pin the entry it names may be dated; the nearest one is taken. */
constexpr qint64 pinnedNearMs = 1000;

/** Where findPinned found the pinned message, and what the pinned bar says of it. */
struct PinnedFound
{
    /** Where it stands: IChatLog::idxOf gives its index, at once for an entry the log holds. */
    IChatLog::DatedPlace place{ChatLogIdx(0)};
    /** It is a file. */
    bool file = false;
    /** The words of the message as they came, or the name of the file. */
    QString content;
};

/**
 * The entry pin names in log: of the messages and files of its author dated within pinnedNearMs of
 * its time, the nearest. False when the log shows none, as for a message deleted since: its pin
 * goes then. Nothing loads for it (IChatLog::entriesDated).
 */
bool findPinned(const IChatLog& log, const PinnedMessage& pin, PinnedFound* found);

} // namespace Air
