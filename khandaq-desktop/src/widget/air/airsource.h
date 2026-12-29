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

#include "src/model/air/airnetwork.h"

#include <QDateTime>
#include <QElapsedTimer>
#include <QHash>
#include <QObject>
#include <QPixmap>
#include <QPointer>
#include <QSet>

#include <functional>
#include <memory>

class AirLocal;
class Chat;
class ChatBadgeBook;
class ChatLogItem;
class Core;
class Friend;
class FriendList;
class Group;
class GroupId;
class GroupList;
class IChatLog;
class Profile;
class Settings;
class ToxPk;

/**
 * What the Air list shows, read from the running client: friends and groups with their
 * conversations, links, last-seen times, unread counts and photos, turned into Air::Entry values.
 * It decides nothing about order, sections or filters, which are the model's, and emits changed()
 * whenever anything it reads may have moved.
 *
 * Only the part of each conversation that ChatHistory already holds in memory (its last 100
 * messages) is read, so building the list never touches the database.
 */
class AirSource : public QObject
{
    Q_OBJECT
public:
    AirSource(Core& core, Profile& profile, Settings& settings, FriendList& friendList,
              GroupList& groupList, QObject* parent = nullptr);

    static QString friendEntryId(const ToxPk& publicKey);
    static QString groupEntryId(const GroupId& groupId);
    /** Saved Messages: the notes to yourself. */
    static QString savedEntryId();
    /**
     * KHANDAQ (parity 28.11.2026): the words of the last entry as its row reads them; in a group,
     * someone else's after the name they wrote it under (AirStrings::groupRowWords). Ours stand
     * alone: the mark before them tells whose they are. KHANDAQ (K-01, 29.11.2026, inbox #72): one
     * whose author nothing proved after "Author not confirmed", as the transcript names it. Public
     * for the tests.
     */
    static QString rowWords(const ChatLogItem& item, bool named, const QString& words);
    /**
     * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md sections 1 and 5): what the line of a row says of
     * an entry: its words, the glyph of a picture, a voice message or an album before them and
     * where in the words it stands, and what a screen reader hears when it is not the words.
     */
    struct RowLine
    {
        QString preview;
        QString glyph;
        int glyphAt = 0;
        /** Empty when a screen reader hears preview. */
        QString spoken;
        /** The entry whose words the line shows as a caption, a ChatLogIdx; -1 for none. */
        qint64 caption = -1;
    };
    /**
     * The line of the entry at index (a ChatLogIdx) of log, the newest one its row shows, from
     * first on: named, after the name of its author (rowWords); personChat, of a chat with a
     * person, whose captions join as its transcript joins them; group, of a group. Public for the
     * tests.
     */
    static RowLine rowLine(const IChatLog& log, size_t first, size_t index, bool named,
                           bool personChat, bool group);
    /**
     * The mark of the row for our text at index (a ChatLogIdx) of log. KHANDAQ (30.11.2026): in a
     * group the one the transcript shows (ChatWidget::statusOf): one check once it went, two once
     * a member confirmed it, one for a private message to a member. Public for the tests.
     */
    static Air::Delivery ownTextDelivery(const IChatLog& log, size_t index, bool group);

    /** A conversation joined the list; changes in it update its row until it is destroyed. */
    void watchFriend(Friend& frnd, std::shared_ptr<IChatLog> chatLog);
    void watchGroup(Group& group, std::shared_ptr<IChatLog> chatLog);
    /** The notes to yourself, whose newest one the Saved Messages row shows. */
    void watchNotes(const IChatLog& notesLog);

    /** How far one friend is right now, as their row and their conversation say it. */
    Air::Reach reachOf(const Friend& frnd) const;

    /** Where the requests and invitations waiting for an answer are kept (E12). */
    void setLocal(AirLocal* local);
    /**
     * KHANDAQ (CNT-11, inbox #141): the name a member of a group (its key, upper case) is known by
     * there now, without asking the database (ChatHistory::memberNameNow): a request a member sent
     * before their name was known takes it from there (Air::requesterName). Empty for none.
     */
    using MemberNames = std::function<QString(const QString& groupKey, const QString& memberKey)>;
    void setMemberNames(MemberNames names);
    /**
     * KHANDAQ (task 19 B, 03.12.2026): where the new reactions and the unread mentions of the chats
     * are kept: the rows show them from its summaries, which cost no query (ChatBadgeBook).
     */
    void setBadges(ChatBadgeBook* book);
    /**
     * KHANDAQ (task 19 B, 03.12.2026): whether a message of the chat of entryId written at
     * messageMs still counts as unread there: the chat has unread messages since it came.
     */
    bool unreadAt(const QString& entryId, qint64 messageMs) const;
    QVector<Air::Entry> entries();
    /**
     * KHANDAQ (inbox #81): the rows of these groups, in the order the list stands them (Air::build:
     * the pinned row, the live ones, the others, each by its last activity); a group not in the
     * list is left out. The conversation with a person names the first of them that shows them.
     */
    QVector<Air::Entry> groupsInListOrder(const QVector<GroupId>& groups);
    /**
     * The friend requests and group invitations waiting for an answer, as their cards: everything
     * the local store keeps but the ones being answered right now.
     */
    QVector<Air::Request> requests() const;
    /**
     * Takes a card out of the list while its answer is on the way, a Decline that can still be
     * undone or an Accept that Core has not confirmed, and puts it back.
     */
    void setRequestHidden(const QString& requestId, bool hidden);
    /** Messages matching the query, newest first, at most 50. */
    QVector<Air::MessageHit> search(const QString& query) const;
    Air::NetworkState networkState() const;
    /**
     * KHANDAQ (NET-02, docs/NETWORK.md rule 48): the proxy switched on could not be used when the core was made, so
     * the node holds its network until the profile opens again (Core::networkHeldFor).
     */
    bool networkHeld() const;
    /**
     * KHANDAQ (0.2.57): whether this computer has a network, asked of the system now rather than
     * within 5 s: the band of no network goes by it. A change found is told as networkChanged, so
     * the line under the name follows at the same moment.
     */
    bool computerHasNetwork();
    /** The relays our node holds a connection to and the contacts it reaches directly. */
    Air::Nodes nodes() const;
    /** The network part of the log for support (NetworkDiagnostics::supportReport). */
    QString networkReport() const;
    /**
     * KHANDAQ (28.11.2026, C10): the text of "Copy diagnostics" in Settings, Network
     * (NetworkDiagnostics::diagnosticsReport), as the node and this computer say it now.
     */
    QString networkDiagnostics() const;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    /**
     * The walk runs where the computer always has a network: this makes the node read it as gone,
     * so the line and Settings show No network, and the band comes; present gives it back.
     */
    void setNetworkForWalk(bool present);
#endif
    /** Our node came online less than a minute ago: friends seen today may still be linking. */
    bool selfLinkSettling() const;
    /** How long our link still counts as settling, in milliseconds; 0 when it does not. */
    int settlingLeft() const;
    QPixmap avatar(const QString& photoKey) const;
    QPixmap selfAvatar() const;

    /** A message or a file arrived in a conversation that is not in front of the user. */
    void noteUnread(const QString& entryId);
    /** KHANDAQ (GRP-09): how many arrived in the conversation as its row counts them; 0 for none. */
    int unreadCount(const QString& entryId) const;
    /** KHANDAQ (task 31): whether any conversation has unread messages: the tray's mark stands for them. */
    bool anyUnread() const;
    /**
     * KHANDAQ (GRP-09, 10.12.2026): count of those it counts are read now (the messages of a
     * member hidden here, docs/DESIGN-group-mentions-hidden.md 3.3 rule 2); with none left, the row
     * has no unread messages any more.
     */
    void dropUnread(const QString& entryId, int count);
    /**
     * KHANDAQ (task 31, the audit of MSG-34, 2i): a message of theirs at messageMs went from the
     * history alone, its conversation's log had not loaded it. A row that counts it loses it as
     * one loaded does (unreadAt, dropUnread); a row not here yet (the start sweeps before the rows
     * come) loses it from the count the profile keeps, which the row takes when it comes
     * (restoreUnread). True when it counted.
     */
    bool dropKeptUnread(const QString& entryId, qint64 messageMs);
    /**
     * KHANDAQ (beta ideas 2026-11-20): what arrived while a conversation was not in front, as its
     * row counts it, taken as it opens (Widget::openDialog): the count starts again from none.
     * hasEvent is its event flag, which opening it clears: none while it is down. since, when
     * given, takes when the first of them came.
     */
    int takeUnread(const QString& entryId, bool hasEvent, QDateTime* since = nullptr);
    /**
     * KHANDAQ (parity 28.11.2026): the counts are kept in the local store as they change, and a
     * conversation that comes to the list with one kept counts it again, its flag up. Before the
     * profile closes, the counts of the conversations whose flag went down since the list was
     * last built go, as that build would drop them (unreadFor).
     */
    void settleUnread();
    void setTyping(const ToxPk& publicKey, bool typing);
    /**
     * KHANDAQ (beta ideas 2026-11-20): the words in the message field of a conversation, typed and
     * not sent. Its row shows them as a draft while there are any; they are kept in memory only,
     * as long as the profile is open, as the field keeps them.
     */
    void setDraft(const QString& entryId, const QString& text);

signals:
    void changed();
    /** KHANDAQ (beta ideas 2026-11-20): the draft a row shows changed; only the list reads it. */
    void draftChanged(const QString& entryId);
    /** The state of the node, the computer's network or the count of nodes moved. */
    void networkChanged();
    void avatarChanged(const QString& photoKey);
    void selfAvatarChanged();

private:
    struct Watched
    {
        QPointer<Chat> chat;
        std::shared_ptr<IChatLog> log;
        bool group = false;
        uint32_t friendNumber = 0;
    };

    /** The newest part of one conversation, as far as the row needs it. */
    struct Conversation
    {
        bool hasItem = false;
        /** When the last item came, which places the row among the others. */
        QDateTime lastTime;
        /**
         * KHANDAQ (inbox #198, docs/MESSAGE-TIME-AND-EDITS.md 2.4): the moment its bubble shows
         * (shownTime), which the row says: a text of a person that came late, when it was sent.
         */
        QDateTime shownTime;
        /** The line of the last item (rowLine). */
        RowLine line;
        Air::Delivery delivery = Air::Delivery::None;
        /** The last item is our own message still waiting for its receipt. */
        bool lastPending = false;
        /**
         * KHANDAQ (0.2.57): the last item is a file of ours still on its way, which the
         * conversation shows with a clock: never seen.
         */
        bool lastFileMoving = false;
        /** Our own messages still waiting for their receipt. */
        int undelivered = 0;
    };

    void forget(const QString& entryId);
    /** When the request of a contact made by accepting it came, in seconds since 1970; else 0. */
    qint64 askedSeconds(const ToxPk& publicKey) const;
    /** personChat: of a chat with a person (rowLine); groups and Saved Messages are not. */
    Conversation read(const IChatLog& log, bool group, bool personChat) const;
    /** nodeOnline: whether our own node is online (Air::nodeOnline); if not, no presence shows. */
    Air::Entry friendEntry(Friend& frnd, const IChatLog* log, qint64 nowSeconds, bool settling,
                           bool nodeOnline, const QSet<QString>& favorites);
    Air::Entry groupEntry(Group& group, const IChatLog* log, const QSet<QString>& favorites);
    Air::Entry savedEntry(const QSet<QString>& favorites) const;
    /** A draft comes before what was said last; the person typing to us comes before it. */
    void showDraft(Air::Entry& entry) const;
    /** KHANDAQ (task 19 B, 03.12.2026): the marks of the chat of chatKey on its row. */
    void showBadges(Air::Entry& entry, const QString& chatKey) const;
    int unreadFor(const QString& entryId, bool hasEvent);
    /** KHANDAQ (parity 28.11.2026): the count of the conversation, as kept in the local store. */
    void restoreUnread(const QString& entryId);
    void keepUnread(const QString& entryId);
    QString timeText(const QDateTime& when) const;
    bool networkReachable() const;
    void reloadAvatar(const ToxPk& publicKey);
    void reloadSelfAvatar();
    void onFriendLink(uint32_t friendNumber, int toxConnection);
    void onFriendLastSeen(uint32_t friendNumber, const QDateTime& when);
    void onSelfLink(int toxConnection);
    void onRelays(int count);
    /** KHANDAQ (28.11.2026, C5): the restricted-network mode came or went (Core). */
    void onRestricted(bool restricted);
    /** While the node is not linked, looks again whether the computer has a network. */
    void watchReachability();

    Core& core;
    Profile& profile;
    Settings& settings;
    FriendList& friendList;
    GroupList& groupList;
    QPointer<AirLocal> local;
    MemberNames memberNames;
    QPointer<ChatBadgeBook> badges;
    /** The cards being answered: request ids. */
    QSet<QString> hiddenRequests;

    QHash<QString, Watched> watched;
    QPointer<const IChatLog> notes;
    QHash<uint32_t, int> friendLinks;
    QHash<uint32_t, qint64> lastSeen;
    QHash<QString, int> unread;
    /** KHANDAQ (beta ideas 2026-11-20): when the first of what unread counts came. */
    QHash<QString, QDateTime> unreadSince;
    QSet<QString> typing;
    /** KHANDAQ (beta ideas 2026-11-20): the words of each draft, as its row shows them. */
    QHash<QString, QString> drafts;
    QHash<QString, QPixmap> avatars;
    QPixmap ownAvatar;

    int selfLink = 0;
    int relays = 0;
    /** KHANDAQ (28.11.2026, C5): the network at hand let nothing through for 3 minutes. */
    bool restrictedNetwork = false;
    QElapsedTimer linkedFor;

    mutable QElapsedTimer reachabilityAge;
    mutable bool reachable = true;
#ifdef KHANDAQ_SCREENSHOT_HOOK
    bool walkWithoutNetwork = false;
#endif
};
