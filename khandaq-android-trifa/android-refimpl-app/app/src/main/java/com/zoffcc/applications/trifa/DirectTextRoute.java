package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.Message;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH;

/**
 * KHANDAQ (task 50, docs/LONG-TEXTS.md 4.1 and 4.2): how one message of a text to a person goes, and what this profile
 * remembers of what each friend's keepalive said.
 *
 * <p>A message of up to 1334 bytes goes as one Tox message. A longer one goes whole, in chunks (MessageChunker), to a
 * friend whose keepalive since their link came up says they put chunks together. It waits whole for a friend who is
 * remembered so, while they are away or for {@link ConnectionHealthMonitor#FIRST_KEEPALIVE_GRACE_MS} from their link
 * with no keepalive yet, and goes once one says so. To anyone else, and when the keepalive says no or never comes, it
 * goes in parts of one Tox message each (MessageSplitter). The texts written after a whole text that waits wait with
 * it, so the friend has them in their order. The whole text that waited went in parts before: the pass of the texts
 * that wait ran as the friend's link came up, before their keepalive could say anything.
 *
 * <p>What a friend's keepalive said since their link came up is ConnectionHealthMonitor's. What their last keepalive
 * said stands in the profile's globals table, one row for each friend heard, by their key: {@link #SAYS_YES} or
 * {@link #SAYS_NO}; silence changes nothing. Read whole once for a profile, then from memory: any thread asks, the main
 * thread too. A change is taken into memory at once and written on one background thread, in order.
 */
final class DirectTextRoute
{
    private static final String TAG = "trifa.DirectTextRoute";

    /** How a message goes (docs/LONG-TEXTS.md 4.1). */
    enum Goes
    {
        /** As one Tox message: at most 1334 bytes. */
        ONE,
        /** Whole, in chunks, now. */
        CHUNKS,
        /** Whole, once the friend's keepalive says they put chunks together. */
        WAITS,
        /** In parts of one Tox message each. */
        PARTS
    }

    /** A friend heard: their key, upper case, follows. */
    static final String FRIEND_ROW = "kq_chunks_friend:";
    /** Every key of FRIEND_ROW, as keyLike takes it ('_' escaped). */
    private static final String ROWS_LIKE = "kq\\_chunks\\_friend:%";
    /** Their last keepalive said they put chunks together. */
    static final String SAYS_YES = "1";
    /** Their last keepalive said they do not. */
    static final String SAYS_NO = "0";
    /** What {@link #writeIfWholeWaits} returns when the text goes now. */
    static final int GOES_NOW = -2;

    static volatile GroupMessageTombstones.Rows ROWS = HelperMessageDelete.G_OPTS_ROWS;
    static volatile GroupContactExchange.Scan SCAN = GroupContactExchange::scanDatabase;
    /** The profile whose rows are read and written: its database. */
    static volatile Supplier<Object> PROFILE = () -> TrifaToxService.orma;
    /** Writes, one after the other. */
    static volatile Executor WRITER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-chunk-friends");
        thread.setDaemon(true);
        return thread;
    });

    /** What one profile remembers, in memory. */
    private static final class Kept
    {
        /** The profile's database it was read from: another profile opens another one, and this is not theirs. */
        @Nullable
        final Object profile;
        /** By key, upper case: what their last keepalive said. */
        final Map<String, Boolean> said = new ConcurrentHashMap<>();

        Kept(@Nullable final Object profile)
        {
            this.profile = profile;
        }
    }

    private static final Object LOCK = new Object();
    @Nullable
    private static volatile Kept kept = null;

    private DirectTextRoute()
    {
    }

    // ---------------------------------- the rule ----------------------------------

    /**
     * How a message of {@code bytes} UTF-8 bytes goes to a friend: whether their link is up and for how long, what their
     * keepalive said on it (null for none yet) and what is remembered of them (null for a friend never heard).
     */
    static Goes goes(final int bytes, final boolean online, final long onlineMs, @Nullable final Boolean live,
                     @Nullable final Boolean remembered)
    {
        if (bytes <= TOX_MSGV3_MAX_MESSAGE_LENGTH)
        {
            return Goes.ONE;
        }
        if (online)
        {
            if (Boolean.TRUE.equals(live))
            {
                return Goes.CHUNKS;
            }
            if ((live == null) && Boolean.TRUE.equals(remembered)
                && (onlineMs < ConnectionHealthMonitor.FIRST_KEEPALIVE_GRACE_MS))
            {
                return Goes.WAITS;
            }
            return Goes.PARTS;
        }
        return Boolean.TRUE.equals(remembered) ? Goes.WAITS : Goes.PARTS;
    }

    /** What decides how the messages of a text to one friend go, read once for it. */
    static final class Friend
    {
        final boolean online;
        final long onlineMs;
        @Nullable
        final Boolean live;
        @Nullable
        final Boolean remembered;

        Friend(final boolean online, final long onlineMs, @Nullable final Boolean live,
               @Nullable final Boolean remembered)
        {
            this.online = online;
            this.onlineMs = onlineMs;
            this.live = live;
            this.remembered = remembered;
        }

        /** How a message of {@code bytes} UTF-8 bytes goes to them. */
        Goes goes(final int bytes)
        {
            return DirectTextRoute.goes(bytes, online, onlineMs, live, remembered);
        }

        /**
         * Whether {@code message} goes as one row: one Tox message, or whole in chunks now or once their keepalive says
         * so, as long as chunks carry it (MessageChunker.canCarry). MessageSplitter.Whole.
         */
        boolean goesWhole(final String message)
        {
            final Goes goes = goes(utf8Bytes(message));
            return (goes == Goes.ONE)
                   || (((goes == Goes.CHUNKS) || (goes == Goes.WAITS)) && MessageChunker.canCarry(message));
        }

        /** Whether a whole text to them waits now for their keepalive. */
        boolean wholeWaits()
        {
            return goes(TOX_MSGV3_MAX_MESSAGE_LENGTH + 1) == Goes.WAITS;
        }
    }

    /**
     * The friend with {@code pubkey}, toxcore's {@code friendNumber}, as their link ({@code online}, from toxcore or
     * their row), their keepalive and this profile have them at {@code now}.
     */
    static Friend friend(final String pubkey, final long friendNumber, final boolean online, final long now)
    {
        final boolean linked = online && (friendNumber >= 0);
        return new Friend(linked, linked ? ConnectionHealthMonitor.linkedForMs(friendNumber, now) : 0L,
                          linked ? ConnectionHealthMonitor.liveAnswer(friendNumber) : null, remembered(pubkey));
    }

    /** The friend of a row of ours, their link as toxcore has it now. */
    static Friend friendNow(final String pubkey)
    {
        final long friendNumber = (pubkey == null) ? -1L : HelperFriend.tox_friend_by_public_key__wrapper(pubkey);
        final boolean online = (friendNumber >= 0)
                               && (MainActivity.tox_friend_get_connection_status(friendNumber)
                                   != TOX_CONNECTION_NONE.value);
        return friend(pubkey, friendNumber, online, System.currentTimeMillis());
    }

    /**
     * Whether {@code m}, a text of ours that has not gone, to a friend whose link is up, waits whole for their
     * keepalive: then it holds the texts written after it (TrifaToxService.resend_unsent_text_messages).
     */
    static boolean waitsWhole(final Message m, final long friendNumber, final long now)
    {
        return (m != null) && MessageChunker.needsChunks(m.text) && MessageChunker.canCarry(m.text)
               && (friend(m.tox_friendpubkey, friendNumber, true, now).goes(utf8Bytes(m.text)) == Goes.WAITS);
    }

    // ---------------------------------- the texts that wait ----------------------------------

    /**
     * On DirectTextParts.SENDER, for a text to the friend with {@code pubkey} cut into {@code rows}: while a whole text
     * to them waits for their keepalive, this one or one written before it, its rows are written as texts that wait,
     * in their order, and go after it (resend_unsent_text_messages). Returns {@link #GOES_NOW} when no whole text
     * waits, else what DirectTextParts.writeAll returns. Under the lock the texts that wait go by.
     */
    static int writeIfWholeWaits(final String pubkey, final String fullText, final List<int[]> rows,
                                 final long firstSentTimestamp, final boolean showInList,
                                 @Nullable final String captionId)
    {
        if ((TrifaToxService.orma == null) || (pubkey == null) || (fullText == null) || (rows == null)
            || rows.isEmpty())
        {
            return GOES_NOW;
        }
        final Friend friend = friendNow(pubkey);
        // A friend who is away has every text wait anyway; their texts go in their order once their link is up.
        if (!friend.online || !friend.wholeWaits())
        {
            return GOES_NOW;
        }
        synchronized (AirChatPanel.UNSENT_LOCK)
        {
            if (!holdsLongRow(fullText, rows) && !wholeTextWaits(pubkey))
            {
                return GOES_NOW;
            }
            return DirectTextParts.writeAll(fullText, rows, firstSentTimestamp,
                                            (text, sentTimestamp, wakes) ->
                                                    AirChatPanel.queueUnsentText(pubkey, text, sentTimestamp,
                                                                                 showInList, captionId) > 0);
        }
    }

    private static boolean holdsLongRow(final String fullText, final List<int[]> rows)
    {
        for (final int[] row : rows)
        {
            if (MessageChunker.needsChunks(fullText.substring(row[0], row[1])))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a text of ours to the friend with {@code pubkey} that has not gone is longer than one Tox message and goes
     * whole: while their keepalive has not come, it waits. Reads the database: never on the main thread.
     */
    static boolean wholeTextWaits(final String pubkey)
    {
        try
        {
            final List<Message> rows = TrifaToxService.orma.selectFromMessage().
                    tox_friendpubkeyEq(pubkey).
                    directionEq(1).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).
                    message_idEq(-1).
                    readEq(false).
                    toList();
            if (rows != null)
            {
                for (final Message m : rows)
                {
                    if (MessageChunker.needsChunks(m.text) && MessageChunker.canCarry(m.text))
                    {
                        return true;
                    }
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "wholeTextWaits:EE:" + e.getMessage());
        }
        return false;
    }

    /**
     * On Tox's thread, when a keepalive of the friend said something new since their link came up
     * (ConnectionHealthMonitor.onKeepaliveReceived): it is remembered by their key, and when they were remembered as
     * putting chunks together, a whole text to them may wait for it: the texts that wait go now, whole in chunks or in
     * parts.
     */
    static void keepaliveAnswered(final long friendNumber)
    {
        final String pubkey = HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
        if (pubkey == null)
        {
            return;
        }
        final Boolean before = remembered(pubkey);
        remember(pubkey, ConnectionHealthMonitor.reassemblesChunks(friendNumber));
        if (Boolean.TRUE.equals(before))
        {
            TrifaToxService.resend_unsent_text_messages();
        }
    }

    /**
     * On Tox's thread: the friend's link has been up for 10 s with no keepalive (ConnectionHealthMonitor). A whole text
     * to them that waited for one goes in parts now.
     */
    static void keepaliveGraceOver(final long friendNumber)
    {
        if (Boolean.TRUE.equals(remembered(HelperFriend.tox_friend_get_public_key__wrapper(friendNumber))))
        {
            TrifaToxService.resend_unsent_text_messages();
        }
    }

    // ---------------------------------- what is remembered ----------------------------------

    /** What the last keepalive of the friend with {@code pubkey} said, as this profile keeps it; null if never heard. */
    @Nullable
    static Boolean remembered(@Nullable final String pubkey)
    {
        if ((pubkey == null) || pubkey.isEmpty())
        {
            return null;
        }
        return kept().said.get(pubkey.toUpperCase(Locale.ROOT));
    }

    /** A keepalive of the friend with {@code pubkey} said whether they put chunks together: kept when it is news. */
    static void remember(@Nullable final String pubkey, final boolean reassembles)
    {
        if ((pubkey == null) || pubkey.isEmpty())
        {
            return;
        }
        final Kept k = kept();
        if (k.profile == null)
        {
            return;
        }
        final String key = pubkey.toUpperCase(Locale.ROOT);
        final Boolean before = k.said.put(key, reassembles);
        if ((before != null) && (before == reassembles))
        {
            return;
        }
        WRITER.execute(() -> {
            if (kept != k)
            {
                // Another profile is open now.
                return;
            }
            ROWS.put(FRIEND_ROW + key, reassembles ? SAYS_YES : SAYS_NO);
        });
    }

    /** Reads what the open profile keeps, off the caller's thread, before a text has to wait for it. */
    static void readLater()
    {
        WRITER.execute(DirectTextRoute::kept);
    }

    private static Kept kept()
    {
        final Object profile = PROFILE.get();
        final Kept now = kept;
        if ((now != null) && ((now.profile == profile) || (profile == null)))
        {
            return now;
        }
        if (profile == null)
        {
            // No database is open yet: nobody is remembered.
            return new Kept(null);
        }
        synchronized (LOCK)
        {
            final Kept again = kept;
            if ((again != null) && (again.profile == profile))
            {
                return again;
            }
            final Kept read = new Kept(profile);
            for (final Map.Entry<String, String> row : SCAN.rows(ROWS_LIKE, FRIEND_ROW))
            {
                final String key = row.getKey().substring(FRIEND_ROW.length()).toUpperCase(Locale.ROOT);
                if (SAYS_YES.equals(row.getValue()))
                {
                    read.said.put(key, Boolean.TRUE);
                }
                else if (SAYS_NO.equals(row.getValue()))
                {
                    read.said.put(key, Boolean.FALSE);
                }
            }
            kept = read;
            return read;
        }
    }

    private static int utf8Bytes(@Nullable final String text)
    {
        return (text == null) ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }
}
