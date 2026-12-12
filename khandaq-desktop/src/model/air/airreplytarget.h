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

#include "src/model/air/airmodel.h"

#include <QString>
#include <QVector>

/**
 * KHANDAQ (28.11.2026, owner item 2 and inbox #46): the message of a chat that the head of a reply
 * names (replyHead), found as Android's ReplyTargetMatcher finds it (abfe15f3), so the clients find
 * the same message for the same quote. A head names the message by the id of the device that wrote
 * the reply, the key tail of its author, its time and its words, and only that device knows the
 * id: everywhere else the rest finds it. The words outrank the author, the author outranks someone
 * else at the same time, and among equals the nearest time wins.
 *
 * KHANDAQ (28.11.2026, inbox #10, as 7bcb9fda on the phones): it also tells a quote of a message
 * deleted here, which then says so and leads nowhere.
 */
namespace Air {

/** How far apart two devices may date one message. */
constexpr qint64 replySameTimeMs = 5000;
/** How far from the quoted time a message that says the quoted words may be dated. */
constexpr qint64 replySameWordsMs = 14LL * 24 * 60 * 60 * 1000;
/**
 * The clients cut a quote at 199 characters and add an ellipsis (replyQuote: fewer when 600 bytes
 * come first, never under about 150). A shorter quote that ends with one is the message's own.
 */
constexpr int replyShortestCutQuote = 100;

/** One message of a chat as the head of a reply can name it. */
struct ReplyRow
{
    /** The id a head written on this device names it by (ReplyMeta::localId); 0 for none. */
    qint64 localId = 0;
    /** When it was sent and when it came here, in milliseconds since 1970; 0 when unknown. */
    qint64 sentMs = 0;
    qint64 receivedMs = 0;
    /** The tail of its author's key (keyTail), as a head names them; empty when unknown. */
    QString authorTail;
    /**
     * The words a quote of it carries, without the head of a reply and the mentions: of a photo,
     * a video or an album those of its caption (inbox #109). None for any other file, which a
     * quote names by a label.
     */
    QString words;
    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): those words were edited since they came:
     * a text's own, a picture's those of its caption.
     */
    bool wordsEdited = false;

    /** How far it is dated from timeMs: by its sending or its arrival, the nearer. */
    qint64 distanceTo(qint64 timeMs) const;
};

/**
 * The words on one line as every client quotes them: the markers of a reply out, control
 * characters out, each run of white space one space, none at the ends.
 */
QString replyOneLine(const QString& text);
/**
 * Whether a message with these words says what quoted quotes: the same words on one line, or for
 * a quote cut short (longer than replyShortestCutQuote, with an ellipsis at the end) words that
 * start with it. No words say nothing.
 */
bool quoteSays(const QString& quoted, const QString& words);
/** The index in rows of the message the head names; -1 when none of them is it. */
int findReplyTarget(const QVector<ReplyRow>& rows, const ReplyMeta& head);
/**
 * KHANDAQ (29.11.2026, review): whether row, what findReplyTarget found among the messages dated
 * within replySameTimeMs of the head, is what it finds among all of them: it bears the head's id,
 * or says the quoted words and is the author's (anyone's, for a head that names nobody). Nothing
 * further away outranks it, and its equals there are further away.
 */
bool replyTargetSettled(const ReplyRow& row, const ReplyMeta& head);

/**
 * As many messages deleted here as a chat keeps for the replies to them: the newest, as on the
 * phones.
 */
constexpr int replyDeletedLimit = 500;

/** A message deleted here: the tail of its author's key and its time, in ms since 1970. */
struct DeletedTarget
{
    QString authorTail;
    qint64 timeMs = 0;
};

/**
 * Whether the message the head names was deleted here: a deletion of its author lies within
 * replySameTimeMs of its time, nearer than every message still here of that author (all of them,
 * for a head that names nobody), and none of those bears the head's id or says the quoted words.
 * near holds the messages still here dated within replySameTimeMs of the head, the reply aside.
 */
bool replyTargetDeleted(const ReplyMeta& head, const QVector<DeletedTarget>& deleted,
                        const QVector<ReplyRow>& near);

} // namespace Air
