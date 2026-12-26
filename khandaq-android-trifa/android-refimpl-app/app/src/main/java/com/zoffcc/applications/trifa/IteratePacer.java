package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (power, task 10, P1): how long the tox thread sleeps before the next tox_iterate.
 *
 * <p>Full mode is the loop as it was: 5 ms in a group audio call, 10 ms in a call, 20 ms while a group connects or
 * mends its mesh, 5 ms right after file data moved, else what toxcore asks for (about 50 ms). That was 20 to 50
 * wake-ups a second for as long as the process lived, in the background and with the screen off too.
 *
 * <p>Economy mode sleeps {@link #ECO_MS}, in the background and with the screen off alike. The timers that keep our
 * own links are seconds long (friend ping 8 s and timeout 32 s, group peer ping 12 s, onion 15 s, TCP relay ping
 * 30 s), so friends still see us online and send directly, and a packet waits in the socket buffer at most one sleep.
 * What bounds the sleep is what the network asks of us: with UDP on (always but under Orbot) every phone is a DHT node
 * and an onion relay of others, so each Khandaq phone on an onion path adds its sleep. A request passes three relays,
 * then the node it is for, and the answer the same three back to us, who read it: 8 sleeps when all of them are
 * phones in economy mode (6 relays, the node asked and our own read). toxcore gives a new path up when it has no answer
 * in ONION_PATH_FIRST_TIMEOUT, 4 s. At 200 ms that worst case is 1.6 s and the average 0.8 s; at a second it was 8 s.
 *
 * <p>It is entered only with the app in the background, the screen off, or the chat list alone on the screen (PWR-01,
 * inbox #87: no chat open, no other screen of ours started; {@link #setOnlyTheList}), and only with no call, no file
 * data moving either way in the last {@link #HOLD_MS} (a friend's file or a group's), nothing of ours still being
 * sent, and none of the events below
 * in their hold. On the list a text that comes waits one sleep at most before toxcore reads it; an open chat keeps the
 * full mode, and coming back from it to the list holds the full mode {@link #HOLD_MS}. A group that connects or mends
 * its mesh does not keep it off: its handshakes repeat every few seconds, so a fifth of a second between iterations
 * costs it little while nobody looks; in full mode it gets its 20 ms.
 *
 * <p>It is left at once (the caller cuts the sleep short, {@link IterateSleeper}) on a push ({@link #PUSH_HOLD_MS}),
 * an incoming call, a network change, the screen coming on, the app coming to the front, a screen of ours other than
 * the list opening (for as long as it is started), coming back to the list from one, or a reconnect the user asked for
 * ({@link #HOLD_MS} each). A message, a file offer or a receipt with a friend, in or out, writes the Message table,
 * which holds full mode {@link #HOLD_MS} from the next tick; a text that comes from a friend holds it from the tick
 * that reads it ({@link Wake#MESSAGE}, PWR-01), so that its receipt goes out at once and not one economy sleep later;
 * a call is full mode for as long as it lasts. A group's message holds it only by {@link #groupMessageHolds}: the
 * messages of public groups (Khandaq Community and the others) come at the economy cadence all the same, with their
 * notification as always. It does not depend on push: without push, friends see us online all the same.
 *
 * <p>The setters and {@link #wake} are safe from any thread; {@link #sleepMs} is for the tox thread.
 */
final class IteratePacer
{
    /**
     * The economy sleep, whatever the screen does: see the class comment. Below 250 ms on purpose (PWR-01, inbox
     * #87): toxcore acknowledges a packet that came at once only when it counts more than CRYPTO_PACKET_MIN_RATE (4)
     * packets a second, counted over the time between two iterations (net_crypto.c, send_crypto_packets). One packet
     * in 250 ms is 4.0, which is not more than 4, and its receipt then waits for the request that goes once a second
     * (CRYPTO_SEND_PACKET_INTERVAL); one in about 205 ms is 4.9. A sleep that runs long only brings back the receipt
     * of 250 ms.
     */
    static final long ECO_MS = 200L;
    static final long HOLD_MS = 30_000L;
    static final long PUSH_HOLD_MS = 60_000L;

    static final long GROUP_AUDIO_MS = 5L;
    static final long CALL_MS = 10L;
    static final long FAST_GROUP_MS = 20L;
    static final long FILE_BURST_MS = 5L;
    /** File data moved this recently: 5 ms, as before. */
    static final long FILE_BURST_WINDOW_MS = 200L;

    enum Wake
    {
        PUSH, CALL, NETWORK, USER, GROUP_MESSAGE, MESSAGE
    }

    enum Mode
    {
        FULL, ECONOMY
    }

    /** What the tox thread knows at a tick. */
    static final class Facts
    {
        boolean callActive;
        boolean groupAudio;
        /** A group connects or mends its mesh (needs_fast_group_iterate). */
        boolean fastGroups;
        /** Milliseconds since our file data last moved out, negative when it never did. */
        long sinceOutgoingFileMs = -1L;
        /** Milliseconds since file data last came in, negative when it never did. */
        long sinceIncomingFileMs = -1L;
        /**
         * Milliseconds since a packet of a group's file of ours last went (NgcGroupFileTransfer), negative when none
         * did. It holds the full mode as a friend's file data does (PWR-01, inbox #87), but not the burst of 5 ms:
         * those packets go from the transfer's own thread at its own pace (NgcUploadPace), not from a tick's request.
         */
        long sinceGroupFileSentMs = -1L;
        /** Something of ours is still on its way (OutboxPollGate.sendingUntilMs). */
        boolean sending;
        /** Message was written since the last tick (OrmaDatabase.direct_message_writes). */
        boolean messagesWritten;
        /** The full mode's idle sleep: max(TOX_MIN_NORMAL_ITERATE_DELTA_MS, tox_iteration_interval()). */
        long toxIntervalMs;
    }

    /**
     * Whether an incoming group message holds full mode: a message of a private group, one addressed to us (a mention,
     * or a private message to us in the group), or a reply to our message. Not any other message of a public group.
     */
    static boolean groupMessageHolds(final boolean privateGroup, final boolean addressedToUs, final boolean repliesToUs)
    {
        return privateGroup || addressedToUs || repliesToUs;
    }

    private volatile boolean enabled = true;
    private volatile boolean uiVisible = false;
    private volatile boolean screenOn = true;
    private volatile boolean onlyTheList = false;
    private long holdUntilMs = 0L;
    private volatile Mode lastMode = Mode.FULL;
    private volatile long lastSleepMs = 0L;

    /** The owner's switch (hidden, on the network log screen): off is the full mode always. */
    void setEnabled(final boolean on)
    {
        enabled = on;
    }

    boolean isEnabled()
    {
        return enabled;
    }

    /** Whether one of our screens is started. Coming to the front holds full mode. */
    void setUiVisible(final boolean visible, final long nowMs)
    {
        uiVisible = visible;
        if (visible)
        {
            hold(nowMs, HOLD_MS);
        }
    }

    /**
     * Whether the chat list is the only screen of ours that is started: no chat, no call and no other screen. Coming
     * back to it from another screen holds full mode; any other screen ends the economy mode at once (the caller cuts
     * the sleep short).
     */
    void setOnlyTheList(final boolean only, final long nowMs)
    {
        if (only && !onlyTheList)
        {
            hold(nowMs, HOLD_MS);
        }
        onlyTheList = only;
    }

    /** The screen came on or went off. Coming on holds full mode. */
    void setScreenOn(final boolean on, final long nowMs)
    {
        screenOn = on;
        if (on)
        {
            hold(nowMs, HOLD_MS);
        }
    }

    /** KHANDAQ (Android NET-09, docs/NETWORK.md rule 67): whether the screen is on, as last heard; on until then. */
    boolean isScreenOn()
    {
        return screenOn;
    }

    /** An event that wants full speed now. */
    void wake(final Wake why, final long nowMs)
    {
        hold(nowMs, (why == Wake.PUSH) ? PUSH_HOLD_MS : HOLD_MS);
    }

    private synchronized void hold(final long nowMs, final long forMs)
    {
        holdUntilMs = Math.max(holdUntilMs, nowMs + forMs);
    }

    private synchronized boolean holding(final long nowMs)
    {
        return nowMs < holdUntilMs;
    }

    /**
     * The sleep before the next tox_iterate.
     *
     * @param nowMs a monotonic clock (SystemClock.elapsedRealtime), the clock of the holds
     */
    long sleepMs(final Facts f, final long nowMs)
    {
        if (f.messagesWritten)
        {
            hold(nowMs, HOLD_MS);
        }
        final long ms;
        Mode mode = Mode.FULL;
        if (economyAllowed(f, nowMs))
        {
            mode = Mode.ECONOMY;
            ms = ECO_MS;
        }
        else if (f.callActive)
        {
            ms = f.groupAudio ? GROUP_AUDIO_MS : CALL_MS;
        }
        else if (f.fastGroups)
        {
            ms = FAST_GROUP_MS;
        }
        else if (fileBurst(f))
        {
            ms = FILE_BURST_MS;
        }
        else
        {
            ms = f.toxIntervalMs;
        }
        lastMode = mode;
        lastSleepMs = ms;
        return ms;
    }

    /**
     * As the loop chose before: the outgoing timestamp, once there is one, decides alone; only without any outgoing
     * file data does the incoming one count.
     */
    private static boolean fileBurst(final Facts f)
    {
        if (f.sinceOutgoingFileMs >= 0L)
        {
            return f.sinceOutgoingFileMs < FILE_BURST_WINDOW_MS;
        }
        return (f.sinceIncomingFileMs >= 0L) && (f.sinceIncomingFileMs < FILE_BURST_WINDOW_MS);
    }

    private boolean economyAllowed(final Facts f, final long nowMs)
    {
        if (!enabled || (uiVisible && screenOn && !onlyTheList))
        {
            return false;
        }
        if (f.callActive || f.groupAudio || f.sending)
        {
            return false;
        }
        if (((f.sinceOutgoingFileMs >= 0L) && (f.sinceOutgoingFileMs < HOLD_MS))
            || ((f.sinceIncomingFileMs >= 0L) && (f.sinceIncomingFileMs < HOLD_MS))
            || ((f.sinceGroupFileSentMs >= 0L) && (f.sinceGroupFileSentMs < HOLD_MS)))
        {
            return false;
        }
        return !holding(nowMs);
    }

    /** For the network log: the switch, the mode and the sleep of the last tick. */
    String describe()
    {
        return "economy_loop=" + (enabled ? "on" : "off") + " mode=" + lastMode + " sleep_ms=" + lastSleepMs
               + " only_the_list=" + onlyTheList + " ui_visible=" + uiVisible + " screen_on=" + screenOn;
    }

    Mode lastMode()
    {
        return lastMode;
    }
}
