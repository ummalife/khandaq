package com.zoffcc.applications.trifa;

import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * KHANDAQ (redesign, design/redesign/02-plan.md, screens 1 and 2): the Air screen as plain values.
 * <p>
 * A port of khandaq-ios/Antidote/AirListModel.swift with the same rules and the same test vectors.
 * Nothing here touches the database, Android or a view, so the plain JUnit tests in AirModelTest cover
 * it. AirRepository turns friends, groups, saved messages and requests into these values, and
 * {@link ListBuilder} decides the sections, their order, filtering, empty states and every count on the
 * screen, so no two numbers come from different places.
 */
final class AirModel
{
    private AirModel()
    {
    }

    /** The filter pills. ALL is the resting state: tapping the active pill again returns to it. */
    enum Filter
    {
        ALL("all"),
        /** KHANDAQ (CNT-14, docs/DESIGN-chatlist-online-filter.md): the people online now, no groups. */
        ONLINE("online"),
        REQUESTS("requests"),
        TRANSIT("transit"),
        FAVORITES("favorites");

        /**
         * The pills, in the order they stand on screen. KHANDAQ (0.2.65, tester feedback): everything has a pill of
         * its own, first; without it the list a swipe or a second tap led to was a folder nobody could see. KHANDAQ
         * (CNT-14, redesign v2): All, Online, In transit, Requests, Favorites, as the kit and every client.
         */
        static final List<Filter> PILLS = Collections.unmodifiableList(
                java.util.Arrays.asList(ALL, ONLINE, TRANSIT, REQUESTS, FAVORITES));

        /** Order for the sideways swipe on the list: the pills from left to right. */
        static final List<Filter> SWIPE_ORDER = PILLS;

        /** Stable name for test tags and content descriptions the UI tests look for. */
        final String accessibilityName;

        Filter(final String accessibilityName)
        {
            this.accessibilityName = accessibilityName;
        }

        static Filter fromName(final String name)
        {
            for (final Filter filter : values())
            {
                if (filter.accessibilityName.equals(name))
                {
                    return filter;
                }
            }
            return ALL;
        }
    }

    /** Our own node, for the quiet line under the name in the "you" block. */
    enum NetworkState
    {
        /** Online, UDP: peers are reached directly. */
        DIRECT,
        /** Online through a TCP relay. */
        RELAY,
        /** The device has a network, Tox is not connected yet. */
        CONNECTING,
        /**
         * KHANDAQ (RU 2026-11, C5): the device has a network, and for 3 minutes nothing got through it
         * (RestrictedNetworkMode): a whitelist or a shutdown of mobile internet, usually. Tox keeps trying, slowly.
         */
        RESTRICTED,
        /** No network at all: whatever is sent waits on this device. */
        OFFLINE;

        /** {@code toxConnection} is TOX_CONNECTION: 0 none, 1 TCP, 2 UDP. */
        static NetworkState from(final int toxConnection, final boolean networkReachable)
        {
            return from(toxConnection, networkReachable, false);
        }

        /**
         * As above, with the default network gone (the system reported it lost and no other network took
         * its place): then nothing leaves this device, whatever Tox still believes until its own timeouts
         * run out. With a network, Tox's state decides between connecting, direct and relay.
         */
        static NetworkState from(final int toxConnection, final boolean networkReachable,
                                 final boolean defaultNetworkLost)
        {
            if (defaultNetworkLost)
            {
                return OFFLINE;
            }
            if (toxConnection == TOX_CONNECTION_UDP)
            {
                return DIRECT;
            }
            if (toxConnection == TOX_CONNECTION_TCP)
            {
                return RELAY;
            }
            return networkReachable ? CONNECTING : OFFLINE;
        }

        /** As above; connecting on a network that let nothing through for 3 minutes is RESTRICTED. */
        static NetworkState from(final int toxConnection, final boolean networkReachable,
                                 final boolean defaultNetworkLost, final boolean restricted)
        {
            final NetworkState state = from(toxConnection, networkReachable, defaultNetworkLost);
            return (state == CONNECTING && restricted) ? RESTRICTED : state;
        }

        /**
         * KHANDAQ (UX-1, NET-01): our own node is online, directly or through a relay. Off, connecting and a restricted
         * network are not: nothing leaves this device then, and nothing of the others' presence is known (head-and-field,
         * "Our own node is off or connecting"). The isOnline of iOS (AirNetworkState).
         */
        boolean isOnline()
        {
            return this == DIRECT || this == RELAY;
        }
    }

    static final int TOX_CONNECTION_NONE = 0;
    static final int TOX_CONNECTION_TCP = 1;
    static final int TOX_CONNECTION_UDP = 2;

    private static final long ONE_DAY_SECONDS = 86400L;

    /** How the person or group behind a row can be reached right now. */
    static final class Reach
    {
        enum Kind
        {
            /** Online, the link goes straight to their device. */
            DIRECT,
            /** Online through a TCP relay. */
            RELAY,
            /** Not online; {@link #secondsAgo} since they were last seen. */
            AWAY,
            /** Added, but never online since: our request has not been answered yet. */
            PENDING,
            /**
             * Not linked yet, but active within the last day while our own node has only just come
             * online: their link is most likely still being set up, so the row says so instead of a
             * stale "last seen".
             */
            CONNECTING,
            /** A group and how many of its members are online; zero when nobody is or it is offline. */
            GROUP,
            /** Saved messages: never sent anywhere. */
            LOCAL,
            /**
             * KHANDAQ (UX-1, NET-01): our own node is not online (head-and-field, "Our own node is off or connecting"):
             * nothing of the person's or the group's presence is known until it is back. A row of the list says nothing
             * of presence; the header says the state of our node in the words of the Network screen.
             */
            OWN_NODE
        }

        static final Reach DIRECT = new Reach(Kind.DIRECT, 0L, 0);
        static final Reach RELAY = new Reach(Kind.RELAY, 0L, 0);
        static final Reach PENDING = new Reach(Kind.PENDING, 0L, 0);
        static final Reach CONNECTING = new Reach(Kind.CONNECTING, 0L, 0);
        static final Reach LOCAL = new Reach(Kind.LOCAL, 0L, 0);
        static final Reach OWN_NODE = new Reach(Kind.OWN_NODE, 0L, 0);
        /** Away for as long as anyone can tell: a removed contact, or one never seen with a date. */
        static final Reach AWAY_LONG_AGO = new Reach(Kind.AWAY, Long.MAX_VALUE, 0);

        final Kind kind;
        final long secondsAgo;
        final int online;
        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 12.6): what shows of the person's presence is
         * approximate (AirPresence.ofContact): they asked for it, or we ask the same of them. The kind is the
         * connection
         * still: sending, the tray and the marks go by {@link #isLive}, what is shown by {@link #showsOnline} and
         * {@link #word}.
         */
        final boolean approximate;

        private Reach(final Kind kind, final long secondsAgo, final int online)
        {
            this(kind, secondsAgo, online, false);
        }

        private Reach(final Kind kind, final long secondsAgo, final int online, final boolean approximate)
        {
            this.kind = kind;
            this.secondsAgo = secondsAgo;
            this.online = online;
            this.approximate = approximate;
        }

        static Reach away(final long secondsAgo)
        {
            return new Reach(Kind.AWAY, Math.max(0L, secondsAgo), 0);
        }

        static Reach group(final int online)
        {
            return new Reach(Kind.GROUP, 0L, Math.max(0, online));
        }

        /**
         * KHANDAQ (PRS-02): the same reach, {@code approximately} or exactly shown. A request not answered yet keeps
         * its
         * words, and a group and Saved Messages have no presence of a person: they stay as they are.
         */
        Reach shownAs(final boolean approximately)
        {
            final boolean person = kind != Kind.PENDING && kind != Kind.GROUP && kind != Kind.LOCAL;
            return person && approximately != approximate ? new Reach(kind, secondsAgo, online, approximately) : this;
        }

        /** KHANDAQ (PRS-02): shown as online: {@link #isLive}, and nothing asks to show it approximately. */
        boolean showsOnline()
        {
            return isLive() && !approximate;
        }

        /** Whether a tile that stands for {@code tile} has the online dot (AirPresence). */
        boolean dot(final AirPresence.Tile tile)
        {
            return AirPresence.dot(tile, kind == Kind.DIRECT || kind == Kind.RELAY, kind != Kind.OWN_NODE, approximate);
        }

        /**
         * KHANDAQ (PRS-02): the words in place of the person's presence while it shows approximately; null while it is
         * exact, and while our own node is not online, when nothing is said of it. Somebody still connecting was here
         * within the day.
         */
        AirPresence.Word word()
        {
            if (!approximate || kind == Kind.OWN_NODE)
            {
                return null;
            }
            final boolean dated = kind == Kind.AWAY && secondsAgo != Long.MAX_VALUE;
            return AirPresence.word(kind != Kind.AWAY, dated ? secondsAgo * 1000L : null);
        }

        /** A message sent now would arrive now. */
        boolean isLive()
        {
            switch (kind)
            {
                case DIRECT:
                case RELAY:
                    return true;
                case GROUP:
                    return online > 0;
                default:
                    return false;
            }
        }

        /**
         * KHANDAQ (UX-1, NET-01): the reach as this device knows it while our own node is {@code ownNode}: itself while
         * our node is online (or its state is not known); otherwise presence is not known ({@link #OWN_NODE}), whatever
         * toxcore still counts. toxcore keeps a link, and the members of a group, for a while after the network goes.
         * Saved Messages and a request not answered yet are not presence and stay. The known(ownNode:) of iOS.
         */
        Reach known(final NetworkState ownNode)
        {
            if (ownNode == null || ownNode.isOnline() || kind == Kind.LOCAL || kind == Kind.PENDING)
            {
                return this;
            }
            return OWN_NODE.shownAs(approximate);
        }

        /**
         * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): {@code other} reads the same: the same dot and the
         * same words. The seconds since a person was last seen move at every read; the words only by the minute, the
         * hour or the day ({@link AwayWords}). KHANDAQ (PRS-02): of somebody approximate only the words are there:
         * their
         * link coming up or going moves nothing.
         */
        boolean reads(final Reach other)
        {
            if (other != null && approximate && other.approximate)
            {
                return word() == other.word();
            }
            if (other == null || approximate != other.approximate || kind != other.kind || online != other.online)
            {
                return false;
            }
            return secondsAgo == other.secondsAgo
                   || AwayWords.of(secondsAgo).same(AwayWords.of(other.secondsAgo));
        }

        /**
         * How many of a person's undelivered messages wait in transit: all of them while the person is
         * away, none while they are online, when the conversation shows the same messages as leaving or
         * sent ({@link AirConversationModel.EntryStatus#ofOutgoingText}).
         */
        int messagesInTransit(final int undelivered)
        {
            return isLive() ? 0 : undelivered;
        }

        /**
         * {@code lastSeenSeconds} is 0 or less when the friend was never online since being added.
         * {@code selfLinkSettling}: our own node came online less than a minute ago.
         */
        static Reach friend(final int toxConnection, final long lastSeenSeconds, final long nowSeconds,
                            final boolean selfLinkSettling)
        {
            if (toxConnection == TOX_CONNECTION_UDP)
            {
                return DIRECT;
            }
            if (toxConnection == TOX_CONNECTION_TCP)
            {
                return RELAY;
            }
            if (lastSeenSeconds <= 0L)
            {
                return PENDING;
            }
            final long secondsAgo = Math.max(0L, nowSeconds - lastSeenSeconds);
            if (selfLinkSettling && secondsAgo < ONE_DAY_SECONDS)
            {
                return CONNECTING;
            }
            return away(secondsAgo);
        }

        /**
         * KHANDAQ (QA live, F2): a contact we added by accepting their request and have not seen online
         * since. toxcore cannot tell it from our own request still waiting for an answer, so it read as
         * {@link #PENDING}. They were online when their request reached us: that is when they were last
         * seen; {@code requestReceivedSeconds} 0 or less when that time is not known.
         */
        static Reach acceptedRequest(final long requestReceivedSeconds, final long nowSeconds,
                                     final boolean selfLinkSettling)
        {
            if (requestReceivedSeconds <= 0L)
            {
                return AWAY_LONG_AGO;
            }
            return friend(TOX_CONNECTION_NONE, requestReceivedSeconds, nowSeconds, selfLinkSettling);
        }

        /**
         * KHANDAQ (QA live F2; PRS-02, docs/DESIGN-online-badge.md 12.6 rule 7 and 12.9 rule 3): a contact not linked
         * now, as this device can tell. {@code neverLinked}: added, and no sign of them since (no capabilities, no
         * date, nothing received). {@code acceptedMs}: when the request of theirs we accepted reached us;
         * {@code savedMs}: when the profile file of a restore or an import last saw them, until their first link here;
         * each 0 when that time is not known, below 0 when there is none. {@code lastSeenMs}: this device's own time, 0
         * or less when it has none. toxcore cannot tell our own request that waits from a contact added either way:
         * only our request waits for a reply. The file's time shows approximately, this device's own exactly.
         */
        static Reach unlinked(final boolean neverLinked, final long acceptedMs, final long savedMs,
                              final long lastSeenMs, final long nowSeconds, final boolean selfLinkSettling)
        {
            if (neverLinked)
            {
                if (acceptedMs >= 0L)
                {
                    return acceptedRequest(acceptedMs / 1000L, nowSeconds, selfLinkSettling);
                }
                return savedMs >= 0L ? saved(savedMs / 1000L, nowSeconds, selfLinkSettling) : PENDING;
            }
            if (lastSeenMs > 0L)
            {
                return friend(TOX_CONNECTION_NONE, lastSeenMs / 1000L, nowSeconds, selfLinkSettling);
            }
            return savedMs >= 0L ? saved(savedMs / 1000L, nowSeconds, selfLinkSettling) : AWAY_LONG_AGO;
        }

        /**
         * Last seen when a profile file kept it, shown approximately: what they asked since nobody here knows (12.9,
         * rule 3). Without a time, away for as long as anyone can tell.
         */
        private static Reach saved(final long savedSeconds, final long nowSeconds, final boolean selfLinkSettling)
        {
            if (savedSeconds <= 0L)
            {
                return AWAY_LONG_AGO;
            }
            return friend(TOX_CONNECTION_NONE, savedSeconds, nowSeconds, selfLinkSettling).shownAs(true);
        }

        /** The row of a person with no message yet says "request sent", not "no messages yet": only ours waits. */
        boolean requestSent()
        {
            return kind == Kind.PENDING;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Reach))
            {
                return false;
            }
            final Reach that = (Reach) other;
            return kind == that.kind && secondsAgo == that.secondsAgo && online == that.online
                   && approximate == that.approximate;
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(kind, secondsAgo, online, approximate);
        }

        @Override
        public String toString()
        {
            final String asked = approximate ? "~" : "";
            switch (kind)
            {
                case AWAY:
                    return asked + "away(" + secondsAgo + ")";
                case GROUP:
                    return "group(" + online + ")";
                default:
                    return asked + kind.name().toLowerCase(Locale.ROOT);
            }
        }
    }

    /** The state of our own last message in a row, drawn in front of the preview. */
    enum Delivery
    {
        TRANSIT,
        SENT,
        DELIVERED,
        /** KHANDAQ (0.2.57): the person had the conversation open with it; 1:1 only (HelperMessageSeen). */
        SEEN;

        /**
         * KHANDAQ (0.2.57): the state once the person's seen watermark covers the message, by the
         * conversation's rule ({@link AirConversationModel.EntryStatus#seenIf}): sent or delivered turn seen,
         * one in transit stays in transit.
         */
        Delivery seenIf(final boolean covered)
        {
            return covered && (this == SENT || this == DELIVERED) ? SEEN : this;
        }

        /**
         * Our own last text to one person, by the conversation's rule
         * ({@link AirConversationModel.EntryStatus#ofOutgoingText}): in transit while the person is away,
         * a clock while it is leaving, then sent and delivered.
         */
        static Delivery ofOutgoingText(final boolean isDelivered, final long messageId, final boolean personOnline)
        {
            return of(AirConversationModel.EntryStatus.ofOutgoingText(false, isDelivered, messageId, personOnline));
        }

        /**
         * The same for a text row of the Android history, which also knows that the delivery watchdog
         * gave up on it: the row keeps a clock for that, the conversation says "not sent".
         */
        static Delivery ofDirectText(final boolean isDelivered, final boolean gaveUp, final long messageId,
                                     final boolean personOnline)
        {
            return of(AirConversationModel.EntryStatus.ofDirectText(false, isDelivered, gaveUp, messageId,
                                                                    personOnline));
        }

        /**
         * KHANDAQ (0.2.56): one of our group files, by its send ({@link ChatTransferProgressHelper#outgoingGroupPhase}):
         * in transit while it waits for a member or goes, sent once it went, and no mark when it did not go
         * (cancelled, or "Not sent" for a reason of this device) and will not on its own, as a cancelled 1:1 file.
         */
        static Delivery ofGroupFile(final ChatTransferProgressHelper.Phase phase)
        {
            if (phase == null)
            {
                return SENT;
            }
            switch (phase)
            {
                case PENDING:
                case TRANSFERRING:
                    return TRANSIT;
                case FAILED:
                    return null;
                default:
                    return SENT;
            }
        }

        private static Delivery of(final AirConversationModel.EntryStatus status)
        {
            switch (status)
            {
                case SEEN:
                    return SEEN;
                case DELIVERED:
                    return DELIVERED;
                case SENT:
                    return SENT;
                default:
                    return TRANSIT;
            }
        }
    }

    enum EntryKind
    {
        DIRECT,
        GROUP,
        SAVED,
        /** A contact without a conversation: opening the row starts one. */
        CONTACT
    }

    enum PreviewStyle
    {
        MESSAGE,
        DRAFT,
        TYPING,
        /** A quiet explanation instead of a message (a request waiting for an answer, saved messages). */
        HINT
    }

    /**
     * KHANDAQ (redesign v2, C02): what a preview names when it names a photo, a video or a voice note by its kind
     * (docs/PARITY.md MSG-26); the row draws the kind's glyph before the words, as the kit's list does.
     */
    enum PreviewMedia
    {
        NONE,
        PHOTO,
        VIDEO,
        VOICE,
        /** KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): an album, whatever it holds. */
        ALBUM
    }

    /** One row of the list: a conversation, or a contact who has no conversation yet. */
    static final class Entry
    {
        /** Unique across kinds: "f:" + public key, "g:" + group id, "c:" + conference id, or "saved". */
        final String id;
        final EntryKind kind;
        final String title;
        final Reach reach;
        final String preview;
        final PreviewStyle previewStyle;
        /**
         * KHANDAQ (redesign v2, C02): who wrote the message a group's row shows, "" for our own and for any other row;
         * {@link #preview} is then the message alone, and the row draws the name strong before it.
         */
        final String previewAuthor;
        /** KHANDAQ (redesign v2, C02): the kind {@link #preview} names, drawn as its glyph. */
        final PreviewMedia previewMedia;
        /**
         * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 12): what a screen reader hears before {@link #preview}
         * when it is the caption of a picture or of an album, its kind ("Photo", "Album: 5 photos"); "" for none.
         */
        final String previewKind;
        /** Null when the last message is not ours. */
        final Delivery lastDelivery;
        final String timeText;
        /** When the conversation last moved, in milliseconds; zero for a contact without one. */
        final long activity;
        final int transitCount;
        final int unreadCount;
        final boolean isFavorite;
        /** Whose photo the tile shows (a friend's public key), or null for none. */
        final String photoKey;
        /** {@link Tone} index for the initials, from the friend's public key or the group's id. */
        final int tone;
        /**
         * KHANDAQ (0.2.57): the row stands at the top of the chats under no heading, whatever its reach
         * (KhandaqCommunity.pinned: Khandaq Community while the person is in it). KHANDAQ (wave 1, 30.11.2026): also
         * Saved Messages until the person unpins it, and the chats the person pinned (ChatPins).
         */
        final boolean pinned;
        /**
         * KHANDAQ (wave 1): where a pinned row stands among the pinned, lower first: Saved Messages
         * ({@link #PIN_SAVED}), the chats the person pinned (1 for the one pinned last), Khandaq Community
         * ({@link #PIN_PRODUCT}); {@link #PIN_NONE} for a row that is not pinned.
         */
        final int pinRank;

        static final int PIN_NONE = -1;
        static final int PIN_SAVED = 0;
        static final int PIN_PRODUCT = Integer.MAX_VALUE;

        /**
         * KHANDAQ (task 19 B, 03.12.2026): the marks of the row (docs/DESIGN-chatlist-badges.md §3), from the summary
         * of its chat in memory (ChatBadgeBook): how many new reactions to our messages, the emoji of the newest ("" for
         * none), and how many unread mentions of us.
         */
        final int reactionCount;
        final String reactionEmoji;
        final int mentionCount;
        /**
         * KHANDAQ (redesign v2, C02): the chat is muted now (ChatMute, its muted_until): the row shows the kit's bell
         * off after its preview; its marks stay as they are (docs/DESIGN-chatlist-badges.md §3, f8).
         */
        final boolean muted;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): what the row draws of its own beside a chat's row (the
         * tile and the lock of a row of the list of topics, ForumTopicScreens.Tile), "" for any other: a change of it
         * draws the row again, as one of its title does.
         */
        final String decor;

        Entry(final String id, final EntryKind kind, final String title, final Reach reach, final String preview,
              final PreviewStyle previewStyle, final Delivery lastDelivery, final String timeText,
              final long activity, final int transitCount, final int unreadCount, final boolean isFavorite,
              final String photoKey, final int tone)
        {
            this(id, kind, title, reach, preview, previewStyle, lastDelivery, timeText, activity, transitCount,
                 unreadCount, isFavorite, photoKey, tone, false);
        }

        /** {@code pinned}: pinned by the product (Khandaq Community), standing last among the pinned. */
        Entry(final String id, final EntryKind kind, final String title, final Reach reach, final String preview,
              final PreviewStyle previewStyle, final Delivery lastDelivery, final String timeText,
              final long activity, final int transitCount, final int unreadCount, final boolean isFavorite,
              final String photoKey, final int tone, final boolean pinned)
        {
            this(id, kind, title, reach, preview, "", PreviewMedia.NONE, "", previewStyle, lastDelivery, timeText,
                 activity, transitCount, unreadCount, isFavorite, photoKey, tone, pinned ? PIN_PRODUCT : PIN_NONE, 0,
                 "", 0, false, "");
        }

        private Entry(final String id, final EntryKind kind, final String title, final Reach reach,
                      final String preview, final String previewAuthor, final PreviewMedia previewMedia,
                      final String previewKind, final PreviewStyle previewStyle, final Delivery lastDelivery,
                      final String timeText, final long activity, final int transitCount, final int unreadCount,
                      final boolean isFavorite, final String photoKey, final int tone, final int pinRank,
                      final int reactionCount, final String reactionEmoji, final int mentionCount,
                      final boolean muted, final String decor)
        {
            this.id = id;
            this.kind = kind;
            this.title = title == null ? "" : title;
            this.reach = reach;
            this.preview = preview == null ? "" : preview;
            this.previewAuthor = previewAuthor == null ? "" : previewAuthor;
            this.previewMedia = previewMedia == null ? PreviewMedia.NONE : previewMedia;
            this.previewKind = previewKind == null ? "" : previewKind;
            this.previewStyle = previewStyle;
            this.lastDelivery = lastDelivery;
            this.timeText = timeText == null ? "" : timeText;
            this.activity = activity;
            this.transitCount = Math.max(0, transitCount);
            this.unreadCount = Math.max(0, unreadCount);
            this.isFavorite = isFavorite;
            this.photoKey = photoKey;
            this.tone = tone;
            this.pinRank = pinRank < 0 ? PIN_NONE : pinRank;
            this.pinned = this.pinRank != PIN_NONE;
            this.reactionCount = Math.max(0, reactionCount);
            this.reactionEmoji = (this.reactionCount > 0 && reactionEmoji != null) ? reactionEmoji : "";
            this.mentionCount = Math.max(0, mentionCount);
            this.muted = muted;
            this.decor = decor == null ? "" : decor;
        }

        /**
         * The same row at {@code rank} among the pinned ({@link #PIN_NONE} unpins it). A row pinned by the product
         * keeps its place: the person neither pins nor unpins Khandaq Community.
         */
        Entry withPin(final int rank)
        {
            if (pinRank == PIN_PRODUCT || rank == pinRank)
            {
                return this;
            }
            return new Entry(id, kind, title, reach, preview, previewAuthor, previewMedia, previewKind, previewStyle,
                             lastDelivery, timeText, activity, transitCount, unreadCount, isFavorite, photoKey, tone,
                             rank, reactionCount, reactionEmoji, mentionCount, muted, decor);
        }

        /**
         * KHANDAQ (redesign v2, C02): the same row with the parts of its preview drawn apart: {@code author}, who wrote
         * the group's message {@link #preview} holds alone ("" for none), and the kind of media it names.
         */
        Entry withPreview(final String author, final PreviewMedia media)
        {
            return withPreview(author, media, "");
        }

        /**
         * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 12): the same, with {@code spokenKind}, what a screen
         * reader hears before the caption {@link #preview} holds ("" for none).
         */
        Entry withPreview(final String author, final PreviewMedia media, final String spokenKind)
        {
            final String shownAuthor = author == null ? "" : author;
            final PreviewMedia shownMedia = media == null ? PreviewMedia.NONE : media;
            final String heard = spokenKind == null ? "" : spokenKind;
            if (shownAuthor.equals(previewAuthor) && shownMedia == previewMedia && heard.equals(previewKind))
            {
                return this;
            }
            return new Entry(id, kind, title, reach, preview, shownAuthor, shownMedia, heard, previewStyle,
                             lastDelivery, timeText, activity, transitCount, unreadCount, isFavorite, photoKey, tone,
                             pinRank, reactionCount, reactionEmoji, mentionCount, muted, decor);
        }

        /** KHANDAQ (task 19 B): the same row with the marks of its chat (ChatBadgeBook.summaryOf). */
        Entry withBadges(final ChatBadges.Summary badges)
        {
            final int reactions = badges == null ? 0 : badges.reactions;
            final String emoji = badges == null ? "" : badges.emoji;
            final int mentions = badges == null ? 0 : badges.mentions;
            if (reactions == reactionCount && mentions == mentionCount && emoji.equals(reactionEmoji))
            {
                return this;
            }
            return new Entry(id, kind, title, reach, preview, previewAuthor, previewMedia, previewKind, previewStyle,
                             lastDelivery, timeText, activity, transitCount, unreadCount, isFavorite, photoKey, tone,
                             pinRank, reactions, emoji, mentions, muted, decor);
        }

        /** KHANDAQ (redesign v2, C02): the same row, muted now or not (ChatMute.isMuted of its muted_until). */
        Entry withMuted(final boolean mutedNow)
        {
            if (mutedNow == muted)
            {
                return this;
            }
            return new Entry(id, kind, title, reach, preview, previewAuthor, previewMedia, previewKind, previewStyle,
                             lastDelivery, timeText, activity, transitCount, unreadCount, isFavorite, photoKey, tone,
                             pinRank, reactionCount, reactionEmoji, mentionCount, mutedNow, decor);
        }

        /** KHANDAQ (GRP-16): the same row with what it draws of its own ({@link #decor}). */
        Entry withDecor(final String own)
        {
            final String shown = own == null ? "" : own;
            if (shown.equals(decor))
            {
                return this;
            }
            return new Entry(id, kind, title, reach, preview, previewAuthor, previewMedia, previewKind, previewStyle,
                             lastDelivery, timeText, activity, transitCount, unreadCount, isFavorite, photoKey, tone,
                             pinRank, reactionCount, reactionEmoji, mentionCount, muted, shown);
        }

        /**
         * KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark of our last message the row shows and TalkBack
         * says: before the words of a message only. A line that shows a draft or typing has none, as on the desktop:
         * nothing of a draft went anywhere, and typing is theirs; a hint has no message. Null: no mark.
         */
        Delivery shownDelivery()
        {
            return previewStyle == PreviewStyle.MESSAGE ? lastDelivery : null;
        }

        /** KHANDAQ (task 19 B): the flags at the end of the row, in their order (ChatBadges.rowFlags). */
        java.util.List<ChatBadges.RowFlag> flags()
        {
            return ChatBadges.rowFlags(transitCount, reactionCount, mentionCount, unreadCount, showsPin());
        }

        /**
         * KHANDAQ (wave 1): the row shows a pin: pinned by the person, Saved Messages included; Khandaq Community,
         * pinned by the product, keeps its row as it was.
         */
        boolean showsPin()
        {
            return pinned && pinRank != PIN_PRODUCT;
        }

        /**
         * The pin drawn in the row: as in Telegram, the unread count takes its place. KHANDAQ (task 19 B): a new
         * reaction and an unread mention too (docs/DESIGN-chatlist-badges.md §3).
         */
        boolean pinMarkShows()
        {
            return showsPin() && unreadCount == 0 && reactionCount == 0 && mentionCount == 0;
        }

        /**
         * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3, redesign v2): the online dot on the row's tile: a
         * person (a conversation, or a contact without one) whose link is up, straight or through a relay. The reach
         * of a row is already as known with our own node ({@link #known}), so none shows while our node is not online;
         * never on a group, Khandaq Community, Saved Messages or a request not answered yet, and on nobody approximate.
         */
        boolean presenceDot()
        {
            return reach.dot(tile());
        }

        /** Whom or what the row's tile stands for (AirPresence). */
        AirPresence.Tile tile()
        {
            switch (kind)
            {
                case SAVED:
                    return AirPresence.Tile.SAVED;
                case GROUP:
                    return pinRank == PIN_PRODUCT ? AirPresence.Tile.COMMUNITY : AirPresence.Tile.GROUP;
                case DIRECT:
                case CONTACT:
                default:
                    return reach.kind == Reach.Kind.PENDING ? AirPresence.Tile.REQUEST : AirPresence.Tile.PERSON;
            }
        }

        /**
         * KHANDAQ (PRS-03, O5, the owner's task 36; docs/DESIGN-online-badge.md section 4): every row not pinned stands
         * in Chats whatever anybody's presence and our own node, so a change of presence moves no row; the pinned and
         * Saved Messages keep their places. {@code underOnline}: the filter Online, whose rows stand under Online now.
         * Before 22.12.2026 All went by presence too, Online now and Offline, and its rows jumped as a phone connected.
         */
        SectionKind section(final boolean underOnline)
        {
            if (pinned)
            {
                return SectionKind.PINNED;
            }
            if (kind == EntryKind.SAVED)
            {
                return SectionKind.SAVED;
            }
            return underOnline ? SectionKind.LIVE : SectionKind.CHATS;
        }

        /**
         * KHANDAQ (UX-1, NET-01): the row as this device shows it while our own node is {@code ownNode}: its reach as
         * known then ({@link Reach#known}). What it counts in transit and the mark of the last message stay as the
         * conversation shows them.
         */
        Entry known(final NetworkState ownNode)
        {
            return withReach(reach.known(ownNode));
        }

        /** KHANDAQ (PRS-01): the same row with the presence read since (AirContactReach). */
        Entry withReach(final Reach now)
        {
            if (now == null || now.equals(reach))
            {
                return this;
            }
            return new Entry(id, kind, title, now, preview, previewAuthor, previewMedia, previewKind, previewStyle,
                             lastDelivery, timeText, activity, transitCount, unreadCount, isFavorite, photoKey, tone,
                             pinRank, reactionCount, reactionEmoji, mentionCount, muted, decor);
        }

        @Override
        public boolean equals(final Object other)
        {
            return this == other || (other instanceof Entry && reach.equals(((Entry) other).reach)
                                     && sameBesideReach((Entry) other));
        }

        /**
         * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): the row draws and says the same as {@code other}
         * ({@link Reach#reads}), so it is not drawn again when somebody else's presence changed.
         */
        boolean sameRow(final Entry other)
        {
            return this == other || (other != null && reach.reads(other.reach) && sameBesideReach(other));
        }

        private boolean sameBesideReach(final Entry that)
        {
            return activity == that.activity && transitCount == that.transitCount
                   && unreadCount == that.unreadCount && isFavorite == that.isFavorite && tone == that.tone
                   && pinRank == that.pinRank && id.equals(that.id) && kind == that.kind && title.equals(that.title)
                   && preview.equals(that.preview)
                   && previewAuthor.equals(that.previewAuthor) && previewMedia == that.previewMedia
                   && previewKind.equals(that.previewKind)
                   && previewStyle == that.previewStyle && lastDelivery == that.lastDelivery
                   && timeText.equals(that.timeText) && Objects.equals(photoKey, that.photoKey)
                   && reactionCount == that.reactionCount && mentionCount == that.mentionCount
                   && reactionEmoji.equals(that.reactionEmoji) && muted == that.muted && decor.equals(that.decor);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(id, kind, title, reach, preview, previewAuthor, previewMedia, previewKind,
                                previewStyle, lastDelivery, timeText, activity, transitCount, unreadCount,
                                isFavorite, photoKey, tone, pinRank, reactionCount, reactionEmoji, mentionCount,
                                muted, decor);
        }

        @Override
        public String toString()
        {
            return "Entry{" + id + ", " + kind + ", " + title + ", " + reach + "}";
        }
    }

    /** An incoming friend request or an invitation to a group, drawn as a card above the sections (E12). */
    static final class Request
    {
        enum Kind
        {
            CONTACT,
            /** An invitation to a group: it names the group and the contact who invites. */
            GROUP_INVITE,
            /**
             * KHANDAQ (26.11.2026): a member of a group asks to become a contact (GroupContactExchange): it
             * names the member and the group; Accept sends our request to their ID.
             */
            GROUP_CONTACT
        }

        /** A request: the public key, upper case, one card per person however often they ask. An invitation: its ID. */
        final String id;
        final Kind kind;
        /** The person who asks, or the contact who invites. */
        final String publicKey;
        final String message;
        final String timeText;
        /** When it arrived, in milliseconds. */
        final long date;
        /**
         * For an invitation: the group's name (may be empty), who invites and whether they are online now. For
         * an offer from a member of a group: the group's name and the member's name there.
         */
        final String groupName;
        final String inviterName;
        final boolean inviterOnline;
        /** KHANDAQ (PRS-02): what shows of the inviter's presence is approximate ({@link Reach#approximate}). */
        final boolean inviterApproximate;

        Request(final String publicKey, final String message, final String timeText, final long date)
        {
            this(Kind.CONTACT, null, publicKey, message, timeText, date, "", "", false, false);
        }

        private Request(final Kind kind, final String id, final String publicKey, final String message,
                        final String timeText, final long date, final String groupName, final String inviterName,
                        final boolean inviterOnline, final boolean inviterApproximate)
        {
            this.kind = kind;
            this.publicKey = publicKey == null ? "" : publicKey.toUpperCase(Locale.ROOT);
            this.id = id == null ? this.publicKey : id;
            this.message = message == null ? "" : message.trim();
            this.timeText = timeText == null ? "" : timeText;
            this.date = date;
            // KHANDAQ (docs/NAMES.md §8): a card shows the group's name display-safe, whoever stored it.
            this.groupName = NameRules.sanitizeDisplayText(groupName);
            this.inviterName = inviterName == null ? "" : inviterName.trim();
            this.inviterOnline = inviterOnline;
            this.inviterApproximate = inviterApproximate;
        }

        /** An offer from a member of a group: one card per person, as a request is. */
        static Request groupContact(final String publicKey, final String memberName, final String groupName,
                                    final String timeText, final long date)
        {
            return new Request(Kind.GROUP_CONTACT, null, publicKey, "", timeText, date, groupName, memberName, false,
                               false);
        }

        static Request invite(final String id, final String inviterKey, final String groupName, final String inviterName,
                              final boolean inviterOnline, final boolean inviterApproximate, final String timeText,
                              final long date)
        {
            return new Request(Kind.GROUP_INVITE, id, inviterKey, "", timeText, date, groupName, inviterName,
                               inviterOnline, inviterApproximate);
        }

        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): whether the card says that joining waits for the
         * inviter. Of somebody approximate it says nothing: Join does, once it is tapped.
         */
        boolean saysInviterAway()
        {
            return !AirPresence.offeredAsOnline(inviterOnline, inviterApproximate);
        }

        @Override
        public boolean equals(final Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Request))
            {
                return false;
            }
            final Request that = (Request) other;
            return date == that.date && kind == that.kind && inviterOnline == that.inviterOnline && id.equals(that.id)
                   && inviterApproximate == that.inviterApproximate
                   && message.equals(that.message) && timeText.equals(that.timeText)
                   && groupName.equals(that.groupName) && inviterName.equals(that.inviterName);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(id, kind, message, timeText, date, groupName, inviterName, inviterOnline,
                                inviterApproximate);
        }
    }

    /** A message that matched the command line, listed under the rows while searching. */
    static final class MessageHit
    {
        final String id;
        /** The entry id of the conversation it belongs to. */
        final String chatId;
        final String title;
        final String snippet;
        final String timeText;
        /** KHANDAQ (redesign v2, C02): who wrote a group's message, "" for our own and a person's (the kit's row). */
        final String author;
        /**
         * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the topic a group's message stands in, which a tap
         * opens; null for General and for a person's message.
         */
        final String topic;

        MessageHit(final String id, final String chatId, final String title, final String snippet,
                   final String timeText)
        {
            this(id, chatId, title, snippet, timeText, "", null);
        }

        private MessageHit(final String id, final String chatId, final String title, final String snippet,
                           final String timeText, final String author, final String topic)
        {
            this.id = id;
            this.chatId = chatId;
            this.title = title == null ? "" : title;
            this.snippet = snippet == null ? "" : snippet;
            this.timeText = timeText == null ? "" : timeText;
            this.author = author == null ? "" : author;
            this.topic = topic;
        }

        /** The same hit written by {@code who} ("" for none). */
        MessageHit by(final String who)
        {
            return new MessageHit(id, chatId, title, snippet, timeText, who, topic);
        }

        /** KHANDAQ (GRP-16): the same hit of a message that stands in {@code topicId} (null for General). */
        MessageHit inTopic(final String topicId)
        {
            return new MessageHit(id, chatId, title, snippet, timeText, author, topicId);
        }

        @Override
        public boolean equals(final Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof MessageHit))
            {
                return false;
            }
            final MessageHit that = (MessageHit) other;
            return id.equals(that.id) && chatId.equals(that.chatId) && title.equals(that.title)
                   && snippet.equals(that.snippet) && timeText.equals(that.timeText) && author.equals(that.author)
                   && Objects.equals(topic, that.topic);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(id, chatId, title, snippet, timeText, author, topic);
        }
    }

    enum SectionKind
    {
        /**
         * KHANDAQ (0.2.57): the pinned rows (Entry.pinned), above every other chat. KHANDAQ (wave 1, 30.11.2026): first
         * in the list, above the request cards too, as in Telegram: Saved Messages, the chats the person pinned (the
         * one pinned last first), then Khandaq Community.
         */
        PINNED("pinned"),
        REQUESTS("requests"),
        /** KHANDAQ (PRS-03): the rows of the filter Online, Online now, and no other list's. */
        LIVE("live"),
        /**
         * KHANDAQ (UX-1, NET-01): every conversation not pinned while our own node is not online. KHANDAQ (PRS-03, O5):
         * whatever our node and anybody's presence since 22.12.2026, where Online now and Offline stood before.
         */
        CHATS("chats"),
        /** Saved Messages once the person unpinned it. */
        SAVED("saved"),
        MESSAGES("messages");

        /** The order sections stand in, top to bottom; ListBuilder.build follows it. */
        static final List<SectionKind> ORDER = Collections.unmodifiableList(
                java.util.Arrays.asList(PINNED, REQUESTS, LIVE, CHATS, SAVED, MESSAGES));

        final String accessibilityName;

        SectionKind(final String accessibilityName)
        {
            this.accessibilityName = accessibilityName;
        }

        /**
         * Request cards carry their own label and the pinned row stands alone; every other section has a heading
         * with its count.
         */
        boolean hasHeading()
        {
            return this != REQUESTS && this != PINNED;
        }
    }

    /** One item of a section. Exactly one of the payloads is set. */
    static final class Item
    {
        final Request request;
        final Entry entry;
        final MessageHit message;

        private Item(final Request request, final Entry entry, final MessageHit message)
        {
            this.request = request;
            this.entry = entry;
            this.message = message;
        }

        static Item of(final Request request)
        {
            return new Item(request, null, null);
        }

        static Item of(final Entry entry)
        {
            return new Item(null, entry, null);
        }

        static Item of(final MessageHit hit)
        {
            return new Item(null, null, hit);
        }

        /** Identity for animated updates: a person keeps the same id when their row changes section. */
        String id()
        {
            if (request != null)
            {
                return "request:" + request.id;
            }
            if (entry != null)
            {
                return "entry:" + entry.id;
            }
            return "message:" + message.id;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Item))
            {
                return false;
            }
            final Item that = (Item) other;
            return Objects.equals(request, that.request) && Objects.equals(entry, that.entry)
                   && Objects.equals(message, that.message);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(request, entry, message);
        }
    }

    /** What the list says when it has nothing to show for the current filter or query. */
    enum EmptyState
    {
        /** No contacts and no requests yet: only saved messages. */
        NOTHING_YET,
        /** The command line matched nothing. */
        NO_MATCH,
        NO_REQUESTS,
        NO_TRANSIT,
        /** Nothing starred: only saved messages. */
        NO_FAVORITES,
        /** KHANDAQ (CNT-14): our node is online and no person is. */
        NO_ONLINE,
        /**
         * KHANDAQ (CNT-14): under Online while our node is not online: nobody's presence is known, so the list says
         * the state of our node, never "Nobody online".
         */
        PRESENCE_UNKNOWN,
        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.8): under Online while we ask not to be shown online to
         * anybody: it is mutual, so nobody's presence shows here; never "Nobody online". Whatever our node does:
         * waiting for it would not help.
         */
        PRESENCE_HIDDEN
    }

    /** The numbers on the pills, counted over everything whatever the filter or the query. */
    static final class Counts
    {
        final int requests;
        final int transit;

        Counts(final int requests, final int transit)
        {
            this.requests = requests;
            this.transit = transit;
        }

        @Override
        public boolean equals(final Object other)
        {
            return other instanceof Counts && ((Counts) other).requests == requests
                   && ((Counts) other).transit == transit;
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(requests, transit);
        }
    }

    static final class Section
    {
        final SectionKind kind;
        final List<Item> items;

        Section(final SectionKind kind, final List<Item> items)
        {
            this.kind = kind;
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
        }
    }

    /**
     * One line of the RecyclerView: a section heading or an item. The heading of a section keeps its id
     * when its count changes, so DiffUtil rolls the number instead of replacing the line.
     */
    static final class Row
    {
        enum Type
        {
            HEADER,
            REQUEST,
            ENTRY,
            MESSAGE
        }

        final Type type;
        final SectionKind section;
        /** For a heading: how many items the section holds. */
        final int count;
        /** Null for a heading. */
        final Item item;

        private Row(final Type type, final SectionKind section, final int count, final Item item)
        {
            this.type = type;
            this.section = section;
            this.count = count;
            this.item = item;
        }

        String id()
        {
            return type == Type.HEADER ? "header:" + section.accessibilityName : item.id();
        }

        boolean sameContent(final Row other)
        {
            if (other == null || type != other.type || section != other.section || count != other.count)
            {
                return false;
            }
            // KHANDAQ (PRS-01): a chat's row by what it draws and says, not by the seconds since the person was seen.
            return item != null && other.item != null && item.entry != null
                   ? item.entry.sameRow(other.item.entry) : Objects.equals(item, other.item);
        }
    }

    static final class Snapshot
    {
        static final Snapshot EMPTY = new Snapshot(Collections.<Section>emptyList(), new Counts(0, 0), null);

        final List<Section> sections;
        final Counts counts;
        /** Null when there is something to show. */
        final EmptyState emptyState;
        final List<Row> rows;

        Snapshot(final List<Section> sections, final Counts counts, final EmptyState emptyState)
        {
            this.sections = Collections.unmodifiableList(new ArrayList<>(sections));
            this.counts = counts;
            this.emptyState = emptyState;
            final List<Row> flat = new ArrayList<>();
            for (final Section section : this.sections)
            {
                if (section.kind.hasHeading())
                {
                    flat.add(new Row(Row.Type.HEADER, section.kind, section.items.size(), null));
                }
                for (final Item item : section.items)
                {
                    final Row.Type type = item.request != null ? Row.Type.REQUEST
                                          : item.entry != null ? Row.Type.ENTRY : Row.Type.MESSAGE;
                    flat.add(new Row(type, section.kind, 0, item));
                }
            }
            this.rows = Collections.unmodifiableList(flat);
        }

        int itemCount()
        {
            int total = 0;
            for (final Section section : sections)
            {
                total += section.items.size();
            }
            return total;
        }

        Section section(final SectionKind kind)
        {
            for (final Section section : sections)
            {
                if (section.kind == kind)
                {
                    return section;
                }
            }
            return null;
        }
    }

    static final class ListBuilder
    {
        private ListBuilder()
        {
        }

        static Snapshot build(final List<Entry> entries, final List<Request> requests,
                              final List<MessageHit> messageHits, final Filter filter, final String query)
        {
            return build(entries, requests, messageHits, filter, query, NetworkState.DIRECT);
        }

        static Snapshot build(final List<Entry> entries, final List<Request> requests,
                              final List<MessageHit> messageHits, final Filter filter, final String query,
                              final NetworkState ownNode)
        {
            return build(entries, requests, messageHits, filter, query, ownNode, OnlineSeenBy.EVERYONE);
        }

        /**
         * KHANDAQ (UX-1, NET-01): {@code ownNode}, our own node; while it is not online the filter Online shows nobody,
         * whatever the rows' reach still reads: the list asks our node, not the rows. KHANDAQ (PRS-02,
         * docs/DESIGN-online-badge.md 12.8): {@code ours}, who sees that we are online; under Nobody the same, for then
         * nobody's presence shows. KHANDAQ (PRS-03, O5, section 4): neither moves a row of any other filter: their rows
         * stand in Chats whatever anybody's presence (Entry.section).
         */
        static Snapshot build(final List<Entry> entries, final List<Request> requests,
                              final List<MessageHit> messageHits, final Filter filter, final String query,
                              final NetworkState ownNode, final OnlineSeenBy ours)
        {
            final boolean byPresence = (ownNode == null || ownNode.isOnline()) && !ours.asksContacts();
            final boolean underOnline = filter == Filter.ONLINE;
            int transit = 0;
            for (final Entry entry : entries)
            {
                transit += entry.transitCount;
            }
            final Counts counts = new Counts(requests.size(), transit);

            final String needle = query == null ? "" : query.trim();
            final boolean searching = !needle.isEmpty();
            final String foldedNeedle = fold(needle);

            final List<Entry> visible = new ArrayList<>();
            for (final Entry entry : entries)
            {
                if (!matches(entry, filter, byPresence))
                {
                    continue;
                }
                if (searching && !fold(entry.title).contains(foldedNeedle))
                {
                    continue;
                }
                visible.add(entry);
            }

            final List<Section> sections = new ArrayList<>();
            final Comparator<Entry> order = rowOrder();
            final Comparator<Entry> pinOrder = pinOrder(order);
            for (final SectionKind kind : SectionKind.ORDER)
            {
                final List<Item> items = new ArrayList<>();
                switch (kind)
                {
                    case REQUESTS:
                        if (!searching && (filter == Filter.ALL || filter == Filter.REQUESTS))
                        {
                            for (final Request request : newestFirst(requests))
                            {
                                items.add(Item.of(request));
                            }
                        }
                        break;
                    case MESSAGES:
                        if (searching && messageHits != null)
                        {
                            for (final MessageHit hit : messageHits)
                            {
                                items.add(Item.of(hit));
                            }
                        }
                        break;
                    default:
                        final List<Entry> inSection = new ArrayList<>();
                        for (final Entry entry : visible)
                        {
                            if (entry.section(underOnline) == kind)
                            {
                                inSection.add(entry);
                            }
                        }
                        Collections.sort(inSection, kind == SectionKind.PINNED ? pinOrder : order);
                        for (final Entry entry : inSection)
                        {
                            items.add(Item.of(entry));
                        }
                        break;
                }
                if (!items.isEmpty())
                {
                    sections.add(new Section(kind, items));
                }
            }

            final EmptyState state = emptyState(sections, entries, visible, requests, filter, searching, byPresence,
                                                ours);
            return new Snapshot(sections, counts, state);
        }

        /**
         * KHANDAQ (CNT-14): Online keeps exactly the rows whose tile carries the online dot ({@link
         * Entry#presenceDot}), and none while the list does not go by presence.
         */
        private static boolean matches(final Entry entry, final Filter filter, final boolean byPresence)
        {
            switch (filter)
            {
                case ONLINE:
                    return byPresence && entry.presenceDot();
                case REQUESTS:
                    return entry.reach.kind == Reach.Kind.PENDING;
                case TRANSIT:
                    return entry.transitCount > 0;
                case FAVORITES:
                    return entry.isFavorite || alwaysListed(entry);
                case ALL:
                default:
                    return true;
            }
        }

        /**
         * Saved Messages, and the pinned row that stands wherever it does (KHANDAQ 0.2.57): every person has them, so
         * they neither need a star to be among the favorites nor make the list any less empty. KHANDAQ (wave 1): a
         * chat the person pinned is a chat like any other here: the Favorites filter keeps going by the stars.
         */
        private static boolean alwaysListed(final Entry entry)
        {
            return entry.kind == EntryKind.SAVED || entry.pinRank == Entry.PIN_PRODUCT;
        }

        /** The request cards, the newest first. */
        private static List<Request> newestFirst(final List<Request> requests)
        {
            final List<Request> sorted = new ArrayList<>(requests);
            Collections.sort(sorted, new Comparator<Request>()
            {
                @Override
                public int compare(final Request first, final Request second)
                {
                    if (first.date != second.date)
                    {
                        return first.date > second.date ? -1 : 1;
                    }
                    return first.id.compareTo(second.id);
                }
            });
            return sorted;
        }

        /** KHANDAQ (wave 1): the pinned rows by their rank (Entry.pinRank), then as any other rows. */
        static Comparator<Entry> pinOrder(final Comparator<Entry> then)
        {
            return new Comparator<Entry>()
            {
                @Override
                public int compare(final Entry first, final Entry second)
                {
                    if (first.pinRank != second.pinRank)
                    {
                        return first.pinRank < second.pinRank ? -1 : 1;
                    }
                    return then.compare(first, second);
                }
            };
        }

        /** Latest activity first; contacts without a conversation (no activity) last, by name. */
        static Comparator<Entry> rowOrder()
        {
            final Collator collator = Collator.getInstance();
            collator.setStrength(Collator.SECONDARY);
            return new Comparator<Entry>()
            {
                @Override
                public int compare(final Entry first, final Entry second)
                {
                    if (first.activity != second.activity)
                    {
                        return first.activity > second.activity ? -1 : 1;
                    }
                    final int byName = collator.compare(first.title, second.title);
                    if (byName != 0)
                    {
                        return byName;
                    }
                    return first.id.compareTo(second.id);
                }
            };
        }

        private static EmptyState emptyState(final List<Section> sections, final List<Entry> entries,
                                             final List<Entry> visible, final List<Request> requests,
                                             final Filter filter, final boolean searching, final boolean byPresence,
                                             final OnlineSeenBy ours)
        {
            if (searching)
            {
                return sections.isEmpty() ? EmptyState.NO_MATCH : null;
            }

            switch (filter)
            {
                case ONLINE:
                    if (!sections.isEmpty())
                    {
                        return null;
                    }
                    if (ours.asksContacts())
                    {
                        return EmptyState.PRESENCE_HIDDEN;
                    }
                    return byPresence ? EmptyState.NO_ONLINE : EmptyState.PRESENCE_UNKNOWN;
                case REQUESTS:
                    return sections.isEmpty() ? EmptyState.NO_REQUESTS : null;
                case TRANSIT:
                    return sections.isEmpty() ? EmptyState.NO_TRANSIT : null;
                case FAVORITES:
                    for (final Entry entry : visible)
                    {
                        if (!alwaysListed(entry))
                        {
                            return null;
                        }
                    }
                    return EmptyState.NO_FAVORITES;
                case ALL:
                default:
                    if (!requests.isEmpty())
                    {
                        return null;
                    }
                    for (final Entry entry : entries)
                    {
                        if (!alwaysListed(entry))
                        {
                            return null;
                        }
                    }
                    return EmptyState.NOTHING_YET;
            }
        }
    }

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

    /** Case- and diacritic-insensitive form for matching a query, as iOS compares titles. */
    static String fold(final String text)
    {
        if (text == null || text.isEmpty())
        {
            return "";
        }
        final String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /** Where every occurrence of the query starts and ends in {@code text}, ignoring case and marks. */
    static List<int[]> matchRanges(final String text, final String query)
    {
        final List<int[]> ranges = new ArrayList<>();
        final String needle = query == null ? "" : query.trim();
        if (text == null || text.isEmpty() || needle.isEmpty())
        {
            return ranges;
        }
        // Fold character by character so positions in the folded text map back to the original.
        final StringBuilder folded = new StringBuilder();
        final List<Integer> origin = new ArrayList<>();
        int index = 0;
        while (index < text.length())
        {
            final int codePoint = text.codePointAt(index);
            final int next = index + Character.charCount(codePoint);
            final String piece = fold(text.substring(index, next));
            for (int i = 0; i < piece.length(); i++)
            {
                folded.append(piece.charAt(i));
                origin.add(index);
            }
            index = next;
        }
        origin.add(text.length());

        final String foldedText = folded.toString();
        final String foldedNeedle = fold(needle);
        if (foldedNeedle.isEmpty())
        {
            return ranges;
        }
        int from = 0;
        while (from <= foldedText.length() - foldedNeedle.length())
        {
            final int found = foldedText.indexOf(foldedNeedle, from);
            if (found < 0)
            {
                break;
            }
            final int end = found + foldedNeedle.length();
            final int start = origin.get(found);
            int stop = origin.get(end);
            // A folded end inside one original character still covers the whole character.
            if (stop <= start)
            {
                stop = Math.min(text.length(), start + 1);
            }
            ranges.add(new int[]{start, stop});
            from = end;
        }
        return ranges;
    }

    /** The first letters of the first two words, or one letter for a single word. */
    static final class Initials
    {
        private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+");

        private Initials()
        {
        }

        static String from(final String title)
        {
            if (title == null)
            {
                return "";
            }
            final StringBuilder letters = new StringBuilder();
            int words = 0;
            for (final String word : WHITESPACE.split(title))
            {
                // KHANDAQ (docs/NAMES.md §5.2, §5.5): " #A1B2C3" next to a name is the end of the key, not a word.
                if (word.isEmpty() || word.charAt(0) == '#')
                {
                    continue;
                }
                if (words == 2)
                {
                    break;
                }
                final BreakIterator characters = BreakIterator.getCharacterInstance();
                characters.setText(word);
                final int end = characters.next();
                final String first = word.substring(0, end == BreakIterator.DONE ? word.length() : end);
                if (words > 0)
                {
                    // A zero-width non-joiner keeps two Arabic letters in their separate forms.
                    letters.append('‌');
                }
                letters.append(first.toUpperCase(Locale.ROOT));
                words++;
            }
            return letters.toString();
        }
    }

    /**
     * The six identity tones: the initials on a person's or a group's tile. A tone only tells people
     * apart; it never carries a state.
     */
    static final class Tone
    {
        static final int COUNT = 6;

        private Tone()
        {
        }

        /**
         * A stable tone for a key (a public key or a group id): the same person keeps the same colour on
         * every launch and every device, iOS included, so the hash is spelled out (FNV-1a, 32 bit).
         */
        static int index(final String key)
        {
            int hash = 0x811C9DC5;
            final byte[] bytes = (key == null ? "" : key).toUpperCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
            for (final byte value : bytes)
            {
                hash ^= (value & 0xFF);
                hash *= 0x01000193;
            }
            return Integer.remainderUnsigned(hash, COUNT);
        }

        static int wrap(final int index)
        {
            return ((index % COUNT) + COUNT) % COUNT;
        }
    }

    /**
     * What the command line holds: a search, a whole Tox ID that opens "new contact", or the start of one
     * that the row "New contact with this ID" offers while the search goes on.
     */
    static final class Command
    {
        enum Type
        {
            EMPTY,
            QUERY,
            CONTACT_ADDRESS,
            /** 12 to 75 hex characters with a digit among them; the value is that hex, also searched for. */
            PARTIAL_ADDRESS
        }

        static final int TOX_ADDRESS_HEX_LENGTH = 76;
        private static final String[] PREFIXES = {"TOX://", "KHANDAQ://", "TOX:", "KHANDAQ:", "TOX-ID:", "TOXID:"};

        final Type type;
        /** The trimmed query, the address in upper case, or "". */
        final String value;

        private Command(final Type type, final String value)
        {
            this.type = type;
            this.value = value;
        }

        static Command parse(final String raw)
        {
            final String address = standaloneToxAddress(raw);
            if (address != null)
            {
                return new Command(Type.CONTACT_ADDRESS, address);
            }
            final String start = AirNewContactModel.commandCandidate(raw);
            if (start != null && start.length() < TOX_ADDRESS_HEX_LENGTH)
            {
                return new Command(Type.PARTIAL_ADDRESS, start);
            }
            final String trimmed = raw == null ? "" : raw.trim();
            return trimmed.isEmpty() ? new Command(Type.EMPTY, "") : new Command(Type.QUERY, trimmed);
        }

        /**
         * A full 76-character Tox ID typed or pasted on its own, in upper case; null for anything else.
         * Spaces, line breaks, invisible formatting characters and one "tox:"-style prefix are allowed,
         * but every other character has to be part of the ID: a search like "cafe bead" stays a search.
         * A 64-character key is not accepted, since it is also the length of a group ID. The checksum is
         * left to New contact, which already validates it.
         */
        static String standaloneToxAddress(final String raw)
        {
            if (raw == null)
            {
                return null;
            }
            final String upper = raw.toUpperCase(Locale.ROOT);
            final StringBuilder text = new StringBuilder(upper.length());
            int index = 0;
            while (index < upper.length())
            {
                final int codePoint = upper.codePointAt(index);
                index += Character.charCount(codePoint);
                if (isInvisibleOrSpace(codePoint))
                {
                    continue;
                }
                text.appendCodePoint(codePoint);
            }

            String compact = text.toString();
            for (final String prefix : PREFIXES)
            {
                if (compact.startsWith(prefix))
                {
                    compact = compact.substring(prefix.length());
                    break;
                }
            }

            if (compact.length() != TOX_ADDRESS_HEX_LENGTH)
            {
                return null;
            }
            for (int i = 0; i < compact.length(); i++)
            {
                final char c = compact.charAt(i);
                if (!((c >= '0' && c <= '9') || (c >= 'A' && c <= 'F')))
                {
                    return null;
                }
            }
            return compact;
        }

        private static boolean isInvisibleOrSpace(final int codePoint)
        {
            if ((codePoint >= 0x200B && codePoint <= 0x200D) || codePoint == 0xFEFF || codePoint == 0x2060
                || codePoint == 0x00AD || codePoint == 0x2028 || codePoint == 0x2029 || codePoint == 0x00A0
                || codePoint == 0x202F || codePoint == 0x3000)
            {
                return true;
            }
            return Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)
                   || Character.isSpaceChar(codePoint);
        }

        @Override
        public boolean equals(final Object other)
        {
            return other instanceof Command && ((Command) other).type == type && ((Command) other).value.equals(value);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(type, value);
        }

        @Override
        public String toString()
        {
            return type + "(" + value + ")";
        }
    }

    /**
     * The first twelve characters of a key in groups of four: enough to compare with what the person
     * sent, never mistaken for a whole ID.
     */
    static String groupedKey(final String publicKey)
    {
        if (publicKey == null)
        {
            return "";
        }
        final String head = publicKey.toUpperCase(Locale.ROOT).substring(0, Math.min(12, publicKey.length()));
        final StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < head.length(); i += 4)
        {
            if (i > 0)
            {
                grouped.append(' ');
            }
            grouped.append(head, i, Math.min(i + 4, head.length()));
        }
        return grouped.toString();
    }

    /** What a tap on the pill {@code tapped} shows while {@code shown} shows: the pill that shows goes back to All. */
    static Filter afterTap(final Filter shown, final Filter tapped)
    {
        return shown == tapped ? Filter.ALL : tapped;
    }

    /** Index of {@code filter} in {@link Filter#SWIPE_ORDER} moved by {@code step}, or null at either end. */
    static Filter neighbourFilter(final Filter filter, final int step)
    {
        final int index = Filter.SWIPE_ORDER.indexOf(filter) + step;
        if (index < 0 || index >= Filter.SWIPE_ORDER.size())
        {
            return null;
        }
        return Filter.SWIPE_ORDER.get(index);
    }

    /**
     * KHANDAQ (0.2.56, QA 15.11): whether a finger that has moved dx, dy since it came down swipes sideways, at the
     * filters: past the touch slop, and clearly more across than down.
     */
    static boolean isSidewaysSwipe(final float dx, final float dy, final float touchSlop)
    {
        return Math.abs(dx) >= touchSlop && Math.abs(dx) > Math.abs(dy) * 1.5f;
    }

    /** "Away" words for a row: which of the reach strings applies and the number it carries. */
    static final class AwayWords
    {
        enum Unit
        {
            JUST_NOW,
            MINUTES,
            HOURS,
            DAYS,
            LONG_AGO
        }

        final Unit unit;
        final long amount;

        private AwayWords(final Unit unit, final long amount)
        {
            this.unit = unit;
            this.amount = amount;
        }

        static AwayWords of(final long secondsAgo)
        {
            if (secondsAgo < 60L)
            {
                return new AwayWords(Unit.JUST_NOW, 0L);
            }
            if (secondsAgo < 3600L)
            {
                return new AwayWords(Unit.MINUTES, Math.max(1L, secondsAgo / 60L));
            }
            if (secondsAgo < ONE_DAY_SECONDS)
            {
                return new AwayWords(Unit.HOURS, Math.max(1L, secondsAgo / 3600L));
            }
            if (secondsAgo < ONE_DAY_SECONDS * 7L)
            {
                return new AwayWords(Unit.DAYS, Math.max(1L, secondsAgo / ONE_DAY_SECONDS));
            }
            return new AwayWords(Unit.LONG_AGO, 0L);
        }

        /** The same words. */
        boolean same(final AwayWords other)
        {
            return unit == other.unit && amount == other.amount;
        }
    }
}
