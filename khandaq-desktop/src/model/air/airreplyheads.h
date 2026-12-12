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

#include "src/model/air/airreplytarget.h"

#include <QString>
#include <QVector>

#include <functional>

/**
 * KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names, as it goes out and as the line
 * over the quote shows it (docs/NAMES.md §9). The cases the clients share: "heads" in
 * tools/replies/reply_vectors.json.
 */
namespace Air {

/**
 * Whether a name is one of the words that older versions wrote in place of a name ("Unknown"); such
 * a word is no name.
 */
bool isUnknownWord(const QString& name);

/**
 * Whether a name looks like the word that a client shows for whoever uses it (docs/NAMES.md §5.5):
 * over a quote it would be read as "You", which is said of ours alone.
 */
bool isSelfWord(const QString& name);

/** The name an author gave themselves, as the head of a reply carries it; empty for none. */
QString carriedName(const QString& name);

/**
 * The head of a reply that waited here, as it goes out now, ours when it answers us: a word an older
 * version wrote in place of a name names nobody, neither by the name nor by a key, but we keep ours.
 */
ReplyMeta sentHead(const ReplyMeta& kept, bool ours);

/**
 * The name of whoever has key as the line over a quote shows it: shown, the name they have here,
 * but label in place of one that looks like the word for us, unless it is the alias this device
 * gives them.
 */
QString quotedName(const QString& shown, const QString& alias, const QString& key,
                   const QString& label);

/** Whether end, a whole key or the tail of one as a head carries it (keyTail), is of key. */
bool isEndOfKey(const QString& end, const QString& key);

/** Whether words are what a client quotes a file without a caption by, in any of the languages. */
bool isFileLabel(const QString& words);
/** The same of an album. */
bool isAlbumLabel(const QString& words);

/** A message dated near the time of a head. */
struct ReplyNear
{
    ReplyRow row;
    /** We sent it. */
    bool ours = false;
    /** The key of whoever it is of; of one that is not confirmed, the key it claims. */
    QString authorKey;
    /** The name of whoever it is of, as the line over a quote shows it. */
    QString name;
    bool confirmed = true;
    /** Said to all: not a private message of a group. */
    bool toAll = true;
    /** A file, its name, and whether it is an item of an album. */
    bool file = false;
    QString fileName;
    bool ofAlbum = false;
    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6.2, 6): a photo or a video, read with the
     * caption under it: what a quote names it by when it shows no caption ("Photo", "Video", the
     * label of its album) in the words of this device; empty for any other message.
     */
    QString pictureLabel;
    /** Of an item of an album: whether the items say that the album has a caption. */
    bool albumHasCaption = false;
    /** Its time, as the messages deleted here are dated (DeletedTarget::timeMs). */
    qint64 timeMs = 0;
};

/** Whom the line over the quote of a reply names. */
struct QuotedAuthor
{
    enum class Kind
    {
        /** Nobody known. */
        Unknown,
        /** An author nobody confirmed. */
        Unconfirmed,
        /** The name that came, and nobody known here. */
        Header,
        /** The person or the member with a key, as this device shows them. */
        Person,
        /** Ours. */
        Us,
    };

    explicit QuotedAuthor(Kind kind_ = Kind::Unknown, const QString& name_ = QString(),
                          int tone_ = -1);

    Kind kind;
    /** The name of Header and Person. */
    QString name;
    /** The tone of Person, youTone for Us; -1 for anybody else. */
    int tone;

    bool operator==(const QuotedAuthor& other) const;
    bool operator!=(const QuotedAuthor& other) const;
};

/** The chat a reply stands in, as the rule asks it. */
struct ReplyChat
{
    /** Whether a key that ends so is ours here. */
    std::function<bool(const QString& tail)> isOurs;
    /** The person or the member whose key ends so; Unknown for nobody known here. */
    std::function<QuotedAuthor(const QString& tail)> personOf;
    /** The messages dated within replySameTimeMs of the head's time, without the reply itself. */
    std::function<QVector<ReplyNear>()> nearby;
};

/**
 * Whom the line over the quote names, by head, the head of a reply in chat; ourReply when we wrote
 * the reply and nothing doubts it. The head stays as it came.
 */
QuotedAuthor quotedAuthor(const ReplyMeta& head, const ReplyChat& chat, bool ourReply);

/**
 * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote of head says now, among
 * nearby (ReplyChat::nearby): the words of the message it quotes when they were edited and are not
 * those it carries; the label of a picture whose caption it quotes and that shows none now, when the
 * items of its album say that it had one or deletedWithin(from, to) says that a message dated in the
 * while of its caption was deleted here; else empty, and the quote says what it carries. A file it
 * names by a label or by its name keeps them. A quote of a message deleted here says so before.
 */
QString quotedWordsNow(const ReplyMeta& head, const QVector<ReplyNear>& nearby,
                       const std::function<bool(qint64 fromMs, qint64 toMs)>& deletedWithin);

} // namespace Air
