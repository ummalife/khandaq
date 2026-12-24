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

#include "src/core/toxfile.h"
#include "src/model/air/airconversation.h"
#include "src/model/air/airforward.h"
#include "src/model/air/airlocalstore.h"
#include "src/model/air/airmodel.h"
#include "src/model/ichatlog.h"

#include <QString>
#include <QStringList>
#include <QVector>

namespace Air {

/**
 * An action of the menu of a message, in the order the menu shows them. KHANDAQ (parity MSG-29,
 * X-1): the items of docs/MESSAGE-MENU.md 2.1, an album's own among them.
 */
enum class MessageAction
{
    Reply,
    Edit,
    Pin,
    Unpin,
    CopyText,
    /** Copy caption: the words of an album. */
    CopyCaption,
    CopyLink,
    CopyPhoto,
    Translate,
    Forward,
    /** An album with an item offered and not taken, or one whose download stopped. */
    DownloadAll,
    /**
     * An album of Khandaq Community held until its tap: in the place of Download all
     * (MESSAGE-MENU.md 2.2, until decision X-5 is in every client).
     */
    ShowAll,
    SaveAll,
    SendAgain,
    CancelSending,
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
    /** KHANDAQ (parity MSG-29): photos and videos sent together, with one menu. */
    Album,
};

/** KHANDAQ (parity MSG-29): what the menu of an album knows of its items (MESSAGE-MENU.md 2.1). */
struct AlbumFacts
{
    /** An item is offered and not taken, or its download stopped: Download all. */
    bool waiting = false;
    /**
     * Its items of Khandaq Community are held until their tap: Show all, in the place of Download
     * all.
     */
    bool showable = false;
    /** An item is here, ours too: Save all. */
    bool savable = false;
    /** An item of ours failed: Send again. */
    bool failed = false;
    /** An item of ours still goes or waits to go: Cancel sending. */
    bool going = false;
};

/** What the menu of a message knows of it. */
struct MessageFacts
{
    /** We wrote it, on this device or another of ours. */
    bool ours = false;
    /** It is in a group, not between two people or in Saved Messages. */
    bool inGroup = false;
    MessageKind kind = MessageKind::Text;
    /** It has words to copy: a text, or a picture, a file or an album with words under it. */
    bool hasWords = false;
    /** KHANDAQ (parity MSG-06): the link of its words Copy Link takes (linkToCopy), or empty. */
    QString link;
    /** Its words may still change (the rules of an edit: a text of ours, its id, 48 hours). */
    bool editable = false;
    /**
     * KHANDAQ (task 24): it is a photo, a video, a file or an album of ours whose caption may still
     * change by the rules of an edit: Edit changes the caption.
     */
    bool editsCaption = false;
    /** A reply to it can be written, here or in a private message. */
    bool canReply = false;
    /** It is the message pinned in its conversation. */
    bool pinned = false;
    /** The device has a translator of its own: never on the desktop. */
    bool canTranslate = false;
    /**
     * KHANDAQ (parity MSG-29): all its bytes are on this device (MESSAGE-MENU.md 1, "Here"): a text
     * always; a file of ours unless deleted from the disk, one of theirs once it came whole; an
     * album when every item is. Forward and Copy Photo need it; Delete does not.
     */
    bool here = true;
    /** Report on it goes to support (a message of someone else in a group). */
    bool canReport = false;
    /** The items of an album; nothing for any other kind. */
    AlbumFacts album;
};

/**
 * The actions the menu of a message offers, in their order (docs/MESSAGE-MENU.md 2.1): Reply,
 * Edit, Pin or Unpin, Copy Text (Copy caption of an album) and Copy Link of words with one (or
 * Copy Photo for a picture without words that is here), Translate, Forward, an album's own
 * Download all (or Show all), Save all, Send again and Cancel sending, Delete, Report, Select. One
 * the message or the device does not have is left out: Edit only on a text of ours that may
 * change, or on a picture whose caption of ours may (task 24), Translate only where the device
 * translates, Report only on someone else's in a group, Forward of a file or an album only once
 * it is here. KHANDAQ (parity MSG-29): Delete always, in transit too: it stops what still goes.
 */
QVector<MessageAction> messageActions(const MessageFacts& facts);

/**
 * KHANDAQ (parity MSG-29, docs/MESSAGE-MENU.md 2.2): what Delete does first to a file that is
 * still on its way, as the Cancel or the Decline of its entry does.
 */
enum class FileStop
{
    /** Nothing of it goes any more: it ended, failed or was cancelled. */
    None,
    /** Ours, offered or going: cancelled. */
    CancelSending,
    /** Theirs, offered and not taken: declined. */
    Decline,
    /** Theirs, coming or paused: stopped. */
    CancelReceiving,
};

/** The stop of a file that comes (incoming) or goes, in status, before Delete takes it away. */
FileStop fileStopOnDelete(bool incoming, ToxFile::FileStatus status);

/**
 * KHANDAQ (parity MSG-03, X-9): how an edit of a text of ours goes, by the one rule of
 * docs/MESSAGE-TIME-AND-EDITS.md section 3.1; None: no Edit.
 */
enum class EditWay
{
    None,
    /** A note of Saved Messages: it changes on this device only. */
    Local,
    /** It never left: its words change where it waits, no "edited" mark, no packet. */
    InPlace,
    /** It reached them: the edit packet, within the 48 hours. */
    Packet,
};

/** What the rule of an edit knows of a message (the facts of the `edit` vectors). */
struct EditFacts
{
    enum class Chat
    {
        Person,
        Group,
        Saved,
    };
    enum class Kind
    {
        /** A text, or the caption of a photo, a video, a file or an album (MSG-27). */
        Text,
        Location,
        /** A call line or a service line: nobody wrote words to change. */
        Line,
    };
    enum class State
    {
        /** It waits where it was written and was never handed to the network. */
        Queued,
        /** To a person: it left, and no receipt came yet. */
        Left,
        /** To a person: its receipt came (delivered or read). In a group: it has its id. */
        Reached,
        /** The network refused it. */
        Failed,
    };
    Chat chat = Chat::Person;
    bool ours = false;
    Kind kind = Kind::Text;
    State state = State::Reached;
    bool groupPrivate = false;
    /**
     * A long text that went whole in chunks; since version 9 of the rule (task 50) it is edited
     * as any other.
     */
    bool chunked = false;
    /** Its words can be told from the markup before them. */
    bool wordsApart = true;
    /**
     * KHANDAQ (14.12.2026, inbox #154): its words open with the header lines of a forward
     * (Air::forwardHeaders): they came from someone, and are never edited, a note neither.
     */
    bool forwarded = false;
    /** Since it was sent, by this device's clock. */
    qint64 ageMs = 0;
};

/** The way of an edit by the rule of docs/MESSAGE-TIME-AND-EDITS.md section 3.1. */
EditWay editWay(const EditFacts& facts);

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

/**
 * The state the line under the menu of a message of ours says. KHANDAQ (parity MSG-30, X-1): the
 * words of the mark the message wears in the log (docs/MESSAGE-MENU.md 3.2).
 */
enum class FooterState
{
    /** No line: someone else's message, a group, Saved Messages or one that failed. */
    None,
    /** A clock in the log, amber while it waits for the person, faint as it leaves: "sending". */
    Sending,
    /** One check: it left this device and no receipt came yet: "sent". */
    Sent,
    /** Two checks: "delivered at 15:32", or "delivered" when the time is not known. */
    Delivered,
    /** Two checks in mark-seen: "today at 15:32", or "read" when the time is not known. */
    Read,
};

/** The line under the menu of a message: its state, the mark it starts with, and since when. */
struct MessageFooter
{
    MessageFooter() = default;
    MessageFooter(FooterState state_, qint64 atMs_, EntryStatus mark_ = EntryStatus::None);

    FooterState state = FooterState::None;
    /** When it was read or delivered, in milliseconds since 1970; -1 when not known. */
    qint64 atMs = -1;
    /** The mark of the log the line starts with, in its colour; None for no line. */
    EntryStatus mark = EntryStatus::None;

    bool operator==(const MessageFooter& other) const;
};

/** What the line under the menu knows of a message. */
struct FooterFacts
{
    bool ours = false;
    /** Between two people: a group or Saved Messages has no line. */
    bool personal = false;
    /**
     * KHANDAQ (parity MSG-30): the mark the log shows on it (ChatWidget::statusOf), the read
     * receipt counted: the line says what the mark says.
     */
    EntryStatus mark = EntryStatus::None;
    /** When the receipt that read it came (LocalStore::readAt); -1 when not known. */
    qint64 readAtMs = -1;
    /**
     * When it was delivered (LocalStore::deliveredAt): its receipt came, or its file ended; -1
     * when not known.
     */
    qint64 deliveredAtMs = -1;
};

/**
 * The line under the menu of a message of ours between two people, by the mark of the log: read
 * (with the time the receipt came, when known), delivered (with its time, when known), sent, or
 * sending. None for someone else's message, a group, Saved Messages, and a message that failed.
 */
MessageFooter messageFooter(const FooterFacts& facts);

/**
 * KHANDAQ (parity MED-23, X-1): an item of the attach menu, in the order of docs/MESSAGE-MENU.md
 * 4.1, the same in a chat with a person, in a group and in Saved Messages.
 */
enum class AttachItem
{
    Gallery,
    Camera,
    /** Android's system camera takes one kind at a time: Video stands right after Camera. */
    Video,
    File,
    Location,
    /** A computer's: a picture of the screen (MED-10). */
    Screenshot,
};

/** What a client knows as it opens the attach menu (the facts of the `attach` cases). */
struct AttachFacts
{
    /** A phone offers Gallery; a computer offers Screenshot. */
    bool phone = false;
    /** A group's limit stands over the items. */
    bool group = false;
    /** A camera the app can use (on a computer once MED-07 takes pictures). */
    bool camera = false;
    /** The system camera asked for one kind at a time (Android): Video after Camera. */
    bool cameraOneKind = false;
    /** The client sends a location (on a computer once MED-08 does). */
    bool location = false;
};

/** The attach menu: its items top to bottom, and whether a group's limit stands over them. */
struct AttachMenu
{
    QVector<AttachItem> items;
    bool groupLimit = false;
};

/** The attach menu of docs/MESSAGE-MENU.md 4.1 for what the client has. */
AttachMenu attachItems(const AttachFacts& facts);

/**
 * KHANDAQ (parity CNT-12, X-1): an item of the menu of a chat's row, in the order of
 * docs/MESSAGE-MENU.md 5.1. The desktop's own items (5.3) stand between Rename and the items
 * that cannot be taken back, which come last after a separator (rowItemIsLast).
 */
enum class RowItem
{
    Pin,
    Unpin,
    /** Mute notifications, a submenu (docs/SOUNDS.md rule 11). */
    Mute,
    Favorite,
    Unfavorite,
    Wallpaper,
    /** The chat opens with its dossier. */
    Info,
    /** Starts choosing chats (CNT-07). */
    Select,
    InviteToGroup,
    CopyGroupId,
    Rename,
    LeaveGroup,
    Delete,
    RemoveContact,
};

/** The kind of a row of the chat list, as the `row` cases name it. */
enum class RowKind
{
    /** A person with a conversation. */
    Person,
    /** A contact with no conversation yet. */
    Contact,
    Group,
    /** Khandaq Community, pinned by the product. */
    Community,
    Saved,
};

/** What the menu of a row knows of its chat (the facts of the `row` cases). */
struct RowFacts
{
    RowKind kind = RowKind::Person;
    bool pinned = false;
    bool favorite = false;
    /** A group or the community we are a member of. */
    bool joined = true;
    /** Our role in the group may change its name. */
    bool renames = false;
    /** The group shares its key: it is not by invitation only. */
    bool sharesKey = false;
};

/** The items of the menu of a row, top to bottom, the desktop's own items of 5.3 left out. */
QVector<RowItem> rowItems(const RowFacts& facts);

/** Leave the group, Delete and Remove contact: last, after a separator, in the danger colour. */
bool rowItemIsLast(RowItem item);

/** One message a forward carries. */
struct ForwardItem
{
    /**
     * KHANDAQ (02.12.2026, inbox #113): what the forward needs to know of a text: whose it is and
     * its words, as a quote of it carries them (writeForward); for a file its text is the caption
     * the transcript shows under it (inbox #153), empty for none.
     */
    ForwardRow row;
    /** The file on this device; empty for a text. */
    QString filePath;
    /**
     * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): the name the file came with or went
     * out under (ToxFile::fileName), which the forward sends it under (forwardFileName); never the
     * name this device keeps it under, as a group's file whose name was taken is kept as
     * "voice_1A2B3C4D.file (1).m4a". Empty for a text, an album, and when not known; a photo or a
     * video goes on as the copy cleaned for it, under the name of that copy (MediaClean).
     */
    QString fileName;
    /**
     * KHANDAQ (inbox #122): the files of an album on this device, in the order of its items, which
     * goes on as one album with a new id (DESIGN-media-albums.md); its caption is row.text. Empty
     * for any other message.
     */
    QStringList albumPaths;
    /** KHANDAQ (inbox #122): the entries of the log it is, read again at Send (still there?). */
    QVector<qint64> entries;
    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line a file or an
     * album came with here, its text as the chat keeps it; empty for none. A forward of it writes
     * the header of its row from it (writeForwardLine).
     */
    QString line;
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
    /**
     * KHANDAQ (inbox #153): the caption the transcript shows under a photo or a video, or under
     * its album, which the bar says in place of what kind of file it is; empty for none.
     */
    QString caption;
};

/**
 * The entry pin names in log: of the messages and files of its author dated within pinnedNearMs of
 * its time, the nearest. False when the log shows none, as for a message deleted since: its pin
 * goes then. Nothing loads for it (IChatLog::entriesDated).
 */
bool findPinned(const IChatLog& log, const PinnedMessage& pin, PinnedFound* found);

} // namespace Air
