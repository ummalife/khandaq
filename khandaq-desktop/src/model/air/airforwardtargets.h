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
 * KHANDAQ (inbox #122): a forward to several chats at once (docs/DESIGN-forward-multi.md): the
 * chats the picker lists and in what order, what a click on one does, what goes to each chat
 * chosen, and what the person is told after Send. The cases the clients share are
 * tools/forward-targets/forward_target_vectors.json.
 */

#pragma once

#include "src/model/air/airforward.h"
#include "src/model/air/airmessagemenu.h"
#include "src/model/air/airmodel.h"

#include <QString>
#include <QStringList>
#include <QVector>

#include <functional>

namespace Air {

/**
 * How many chats one forward goes to at most (decision F2). The words that say it write the
 * number (AirStrings::Text::ForwardFull), so a change of it changes them too.
 */
constexpr int forwardMaxChats = 20;

/** A chat the picker of a forward may show. */
struct ForwardChat
{
    /** Why the picker never lists a chat. */
    enum class Gone
    {
        None,
        /** A group we left. */
        Left,
        /** A key we blocked. */
        Blocked,
        /** A request we have not accepted. */
        Request,
        /** An old conference. */
        Conference,
        /** A friend that only relays (Android). */
        Relay,
    };

    /** Its row of the list: id, kind, title, pins, latest message (activity), tile. */
    Entry entry;
    /**
     * Why it takes no forward now, in the words of its own hint ("Read only"): its row is dimmed
     * and takes no mark. Empty when it takes one; a person offline does, their texts wait.
     */
    QString refusal;
    Gone gone = Gone::None;
};

/** Whether a search finds title: query, trimmed, in any part of it, case and marks folded (fold). */
bool forwardTitleMatches(const QString& title, const QString& query);

/**
 * The rows of the picker (section 4): Saved Messages, the chats pinned (the one pinned last
 * first, then those the product pins), the conversations by their latest message, the newest
 * first, then the contacts without one; ties by the folded title (fold), the title, then the id,
 * in UTF-16 code units. Never a chat that is gone, nor privateOf, the group of a private message
 * forwarded. Those whose title holds query, folded and trimmed; every one for an empty query.
 */
QVector<ForwardChat> forwardRows(const QVector<ForwardChat>& chats, const QString& privateOf,
                                 const QString& query);

/**
 * The chats of chosen still marked, in the order they were marked: those the picker lists (a
 * search hides no mark), so a chat that went takes its mark with it.
 */
QStringList forwardMarked(const QStringList& chosen, const QVector<ForwardChat>& chats,
                          const QString& privateOf);

/** What a click on a row of the picker did. */
enum class ForwardTap
{
    Marked,
    Unmarked,
    /** forwardMaxChats are marked already: nothing changed, and the picker says so. */
    Full,
    /** The row takes no forward now: nothing changed. */
    Dimmed,
};

/** A click on the row of chat: its mark taken away, or given when it may have one (section 5). */
ForwardTap forwardTap(QStringList* chosen, const ForwardChat& chat);
/**
 * KHANDAQ (task 14, desktop part 2, docs/LARGE-FILES.md section 3): a click on a row of a picker
 * of one chat (Send in a personal chat): the mark moves to it from any other row.
 */
ForwardTap oneChatTap(QStringList* chosen, const ForwardChat& chat);

/**
 * KHANDAQ (task 14, desktop part 2, section 3): whether the files of Send in a personal chat go to
 * the person chosen: a friend of ours now, not blocked on this device. One that is not gets
 * nothing, and the window says "%1 is blocked on this device: the files were not sent."
 */
bool takesPersonalSend(bool friendNow, bool blocked);

/** What the plan knows of a message forwarded. */
struct ForwardFacts
{
    enum class Kind
    {
        Text,
        File,
        Album,
        Location,
    };
    Kind kind = Kind::Text;
    /** It was deleted since the picker opened (or its file is no longer on this device). */
    bool gone = false;
};

/** One thing Send hands a chat. */
struct ForwardSend
{
    enum class Kind
    {
        Comment,
        Text,
        File,
        Album,
    };
    Kind kind = Kind::Text;
    /** The message it is, by its place among the messages forwarded; -1 for the comment. */
    int message = -1;
    /** A text written for Saved Messages, not for people (writeForward). */
    bool toSaved = false;
    /** The words of the comment, trimmed. */
    QString words;

    bool operator==(const ForwardSend& other) const;
};

/** What Send hands one chat, in its order. */
struct ForwardChatPlan
{
    QString id;
    QVector<ForwardSend> sends;
};

struct ForwardPlan
{
    /** The chats that get something, in the order they were marked. */
    QVector<ForwardChatPlan> chats;
    /** The messages deleted since the picker opened, which are left out. */
    int deleted = 0;
};

/**
 * What Send sends (section 5): to each chat of chosen, in the order they were marked, comment
 * first when it has words (trimmed), then every message still there, in the order given, each as
 * a message of its own: a text (a location is one) under one header for Saved Messages or for
 * people, a file, an album. A chat that would get nothing is left out.
 */
ForwardPlan forwardPlan(const QStringList& chosen, const QVector<ForwardFacts>& messages,
                        const QString& comment);

/** The facts of the items of a forward, as forwardPlan takes them; gone for those deleted since. */
QVector<ForwardFacts> forwardFactsOf(const QVector<ForwardItem>& items,
                                     const std::function<bool(const ForwardItem&)>& stillThere);

/** One message as a chat takes it: a text, a file, or the files of an album and its caption. */
struct ForwardPiece
{
    enum class Kind
    {
        Text,
        File,
        Album,
    };
    Kind kind = Kind::Text;
    /** The text to send; the caption of an album, or of a photo or a video (inbox #153). */
    QString text;
    /** The file, or the files of an album in their order. */
    QStringList paths;
    /**
     * KHANDAQ (15.12.2026): the names the files came with, in the order of paths, which they go out
     * under (forwardFileName); empty when not known.
     */
    QStringList names;
    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line a file or an
     * album goes with in this chat, its header and the words of its caption, tied to it by its id
     * (Air::FileLine); empty for none, when its caption, text, goes as before: a file shared from
     * another program, or one of ours into Saved Messages.
     */
    QString line;

    bool operator==(const ForwardPiece& other) const;
};

/**
 * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): the name a forwarded file goes out
 * under: name, the one it came with or went out under, never the one this device keeps it under at
 * path (a group's file whose name was taken is kept as "voice_1A2B3C4D.file (1).m4a", no voice
 * note's name any more; iOS ChatMovableDateCell.forwardFileName). A name that is empty, "." or
 * could step out of a folder ("/", "\\" or "..") gives the name of the path.
 */
QString forwardFileName(const QString& name, const QString& path);

/**
 * The sends of one chat as it takes them: the comment as it is, a text as writeForward writes it
 * for that chat in words (none when it has no words), a file and an album as they are.
 */
QVector<ForwardPiece> forwardPieces(const ForwardChatPlan& chat, const QVector<ForwardItem>& items,
                                    const ForwardWords& words);

/** What one chat came to. */
struct ForwardOutcome
{
    QString id;
    /** Its title, as the toast names it. */
    QString title;
    /** Something went there, or waits in transit. */
    bool went = false;
    /** Why something did not, in the words of that chat; empty when everything went. */
    QString refusal;
};

/**
 * Hands each chat of plan its pieces through take, which sends them in that chat's own way and
 * says what it came to; the outcomes in the order sent, each under the id of its chat.
 */
QVector<ForwardOutcome> forwardEach(
    const ForwardPlan& plan, const QVector<ForwardItem>& items, const ForwardWords& words,
    const std::function<ForwardOutcome(const QString& id, const QVector<ForwardPiece>& pieces)>& take);

/** A line of the toast after Send. */
struct ForwardToastLine
{
    enum class Kind
    {
        /** "Forwarded to chats: 3". */
        Forwarded,
        /** "Not sent to «Lessons»: Read only." */
        NotSent,
        /** "A deleted message was not forwarded". */
        Deleted,
    };
    Kind kind = Kind::Forwarded;
    int count = 0;
    QString title;
    QString refusal;

    bool operator==(const ForwardToastLine& other) const;
};

/** What the person is told after Send (section 6). */
struct ForwardResult
{
    /** The chat that opens: the one chosen, when it was one and took something; empty to stay. */
    QString open;
    QVector<ForwardToastLine> lines;
    /** The toast stays until it is closed: it names a chat. */
    bool held = false;
    /** The sent sound plays, once: something went. */
    bool sound = false;
};

/**
 * One chat chosen that took something opens; else the person stays. The toast counts the chats
 * something went to, when more than one was chosen; names each chat that did not take all of
 * it, with why; and says when a message deleted meanwhile was left out.
 */
ForwardResult forwardResult(const QVector<ForwardOutcome>& outcomes, int deleted);

} // namespace Air
