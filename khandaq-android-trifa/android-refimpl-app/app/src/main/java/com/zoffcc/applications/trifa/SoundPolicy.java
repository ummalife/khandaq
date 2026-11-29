package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (sounds, 29.11): which sound, if any, plays now (docs/SOUNDS.md, the contract of every client). Plain Java:
 * the facts go in, one sound or none comes out, and the unit tests cover every rule. KhandaqSounds gathers the facts
 * on the phone and plays what comes out; CallTones keeps the state of a call.
 */
final class SoundPolicy
{
    /** Rule 4: at most one chat sound (message_in or notification) per this long, across all chats. */
    static final long BURST_MS = 1500L;

    enum Event
    {
        /** A message came: a text, a file, a reaction, a system line. The facts say whose and what it is. */
        MESSAGE_ARRIVED,
        /** One send action of ours: a text, photos or files, a voice message, a location, a forward. */
        MESSAGE_SENT,
        /** Our call rings on the other side. */
        CALL_RINGING_OUT,
        /** A call connected. */
        CALL_CONNECTED,
        /** A call ended, or our call was declined, cancelled or failed. */
        CALL_ENDED,
    }

    enum Sound
    {
        NONE,
        MESSAGE_IN,
        MESSAGE_OUT,
        NOTIFICATION,
        CALL_OUTGOING,
        CALL_CONNECTED,
        CALL_ENDED;

        /** message_in and notification: the chat sounds the burst limit counts (rule 4). */
        boolean isChatArrival()
        {
            return (this == MESSAGE_IN) || (this == NOTIFICATION);
        }
    }

    /**
     * What decides. A new one is a message from someone else, as new, in a chat that is not on screen, with the
     * app in the background, no call, the ringer normal, Do Not Disturb off and "Sounds in chat" on.
     */
    static final class Facts
    {
        /** Our own message, also one our other devices sent or one that came back from a relay or a sync. */
        boolean own;
        /** Fetched as history or backlog: a group's history sync, a relay's backlog, a queue of while we were away. */
        boolean backlog;
        /** A system line (joined, left, renamed), an edit, a reaction or a deletion. */
        boolean systemLine;
        /** The message's chat is the one open and visible. */
        boolean chatOnScreen;
        /** A screen of the app is in front. */
        boolean appInForeground;
        /** The message's chat is muted. */
        boolean muted;
        /** A call goes on: ours, a group's or the phone's. */
        boolean inCall;
        /** The ringer is not normal, or Do Not Disturb is on (interruption filter other than ALL). */
        boolean ringerQuiet;
        /** The switch "Sounds in chat" (ChatSoundPreference). */
        boolean chatSounds = true;
        /** The message is told by a system notification, so the sound is its channel's and the system plays it. */
        boolean systemNotification;
        /** When the last chat sound played, on the clock of {@link #nowMs}; 0 when none has. */
        long lastChatSoundMs;
        long nowMs;
        /** The call is ours, placed from this device. */
        boolean outgoingCall;
        /** The call connected (for CALL_CONNECTED: before this event). */
        boolean callConnected;

        Facts own(final boolean value)
        {
            own = value;
            return this;
        }

        Facts backlog(final boolean value)
        {
            backlog = value;
            return this;
        }

        Facts systemLine(final boolean value)
        {
            systemLine = value;
            return this;
        }

        Facts chatOnScreen(final boolean value)
        {
            chatOnScreen = value;
            return this;
        }

        Facts appInForeground(final boolean value)
        {
            appInForeground = value;
            return this;
        }

        Facts muted(final boolean value)
        {
            muted = value;
            return this;
        }

        Facts inCall(final boolean value)
        {
            inCall = value;
            return this;
        }

        Facts ringerQuiet(final boolean value)
        {
            ringerQuiet = value;
            return this;
        }

        Facts chatSounds(final boolean value)
        {
            chatSounds = value;
            return this;
        }

        Facts systemNotification(final boolean value)
        {
            systemNotification = value;
            return this;
        }

        Facts lastChatSoundMs(final long value)
        {
            lastChatSoundMs = value;
            return this;
        }

        Facts nowMs(final long value)
        {
            nowMs = value;
            return this;
        }

        Facts outgoingCall(final boolean value)
        {
            outgoingCall = value;
            return this;
        }

        Facts callConnected(final boolean value)
        {
            callConnected = value;
            return this;
        }
    }

    private SoundPolicy()
    {
    }

    static Sound decide(final Event event, final Facts f)
    {
        switch (event)
        {
            case MESSAGE_ARRIVED:
                return arrived(f);
            case MESSAGE_SENT:
                // Rule 2, once per send action and never throttled; rules 6 and 7: not in a call, only with the
                // ringer normal and Do Not Disturb off, and only with "Sounds in chat" on.
                return (f.chatSounds && !f.inCall && !f.ringerQuiet) ? Sound.MESSAGE_OUT : Sound.NONE;
            case CALL_RINGING_OUT:
                return Sound.CALL_OUTGOING;
            case CALL_CONNECTED:
                // Once a call, on both sides.
                return f.callConnected ? Sound.NONE : Sound.CALL_CONNECTED;
            case CALL_ENDED:
                // A connected call that ends, and our call declined, cancelled or failed; not a call of theirs that
                // we missed or declined.
                return (f.callConnected || f.outgoingCall) ? Sound.CALL_ENDED : Sound.NONE;
            default:
                return Sound.NONE;
        }
    }

    private static Sound arrived(final Facts f)
    {
        // Rule 1: never our own messages, system lines, edits, reactions or deletions, nor a muted chat.
        if (f.own || f.systemLine || f.muted)
        {
            return Sound.NONE;
        }
        // Rule 6: no chat sound in a call. Rule 4: one chat sound per BURST_MS, so a burst plays once.
        if (f.inCall || withinBurst(f.lastChatSoundMs, f.nowMs))
        {
            return Sound.NONE;
        }
        if (f.chatOnScreen && f.appInForeground)
        {
            // Rule 1: message_in, for a message that arrives as new, with "Sounds in chat" on; rule 6: the ringer
            // normal and Do Not Disturb off.
            return (!f.backlog && f.chatSounds && !f.ringerQuiet) ? Sound.MESSAGE_IN : Sound.NONE;
        }
        // Rule 3: the notification, instead of message_in. A system notification sounds with its channel, and Do Not
        // Disturb, the ringer and the phone's settings of the app are the system's to apply. It also tells what
        // waited for us while we were away: there it is the only tell, so a burst after a reconnect sounds once.
        if (f.systemNotification)
        {
            return Sound.NOTIFICATION;
        }
        // The app plays it itself, with the in-app band or alone: for a message just arrived, the ringer normal and
        // Do Not Disturb off. The backlog of coming back stays quiet, as the band does (AirBandRule).
        return (!f.backlog && !f.ringerQuiet) ? Sound.NOTIFICATION : Sound.NONE;
    }

    /** Rule 4: a chat sound played less than BURST_MS before {@code nowMs}. */
    static boolean withinBurst(final long lastChatSoundMs, final long nowMs)
    {
        return (lastChatSoundMs > 0L) && (nowMs >= lastChatSoundMs) && (nowMs - lastChatSoundMs < BURST_MS);
    }
}
