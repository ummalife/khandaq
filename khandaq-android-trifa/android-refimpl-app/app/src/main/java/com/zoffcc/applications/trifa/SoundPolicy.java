package com.zoffcc.applications.trifa;

/**
 * KHANDAQ (sounds, 29.11): which sound, if any, plays now (docs/SOUNDS.md, the contract of every client). Plain Java:
 * the facts go in, one sound or none comes out, and the unit tests cover every rule. KhandaqSounds gathers the facts
 * on the phone and plays what comes out; CallTones keeps the state of a call.
 *
 * <p>KHANDAQ (sounds v2, 30.11): {@link #decision} gives the whole decision of version 2 (the "Tests" of the
 * contract): the sound, its file in the chosen set, whether the notification vibrates and the channel variant that
 * posts it. {@link #decide} is its sound.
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
     * KHANDAQ (sounds v2, 30.11): a channel's sound and vibration are fixed when it is made, so each set has two
     * variants of its channel (docs/SOUNDS.md, rule 13): one that vibrates and one that stays still.
     */
    enum Variant
    {
        VIBRATE("vibrate"),
        STILL("still");

        /** The word the channel ids carry. */
        final String id;

        Variant(final String id)
        {
            this.id = id;
        }

        static Variant of(final boolean vibrates)
        {
            return vibrates ? VIBRATE : STILL;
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
        /** KHANDAQ (sounds v2, 30.11): the chat's muted_until (rule 11) and the clock it is read with, in seconds. */
        long mutedUntil;
        long nowSec;
        /** Rule 12: the setting with the ringer mode of this moment. */
        boolean vibrates()
        {
            return KhandaqVibration.vibrates(vibration, ringerMode);
        }

        /** KHANDAQ (sounds v2, 30.11): the chat's own sound (rule 10): "", a set id, "none" or "vibrate". */
        String chatSound = ChatSound.DEFAULT;
        /** KHANDAQ (sounds v2, 30.11): the message mentions us, and the chat is Khandaq Community. */
        boolean mentionsUs;
        boolean community;
        /** A call goes on: ours, a group's or the phone's. */
        boolean inCall;
        /** The ringer is not normal, or Do Not Disturb is on (interruption filter other than ALL). */
        boolean ringerQuiet;
        /** The switch "Sounds in chat" (ChatSoundPreference). */
        boolean chatSounds = true;
        /** KHANDAQ (task 19C, NOT-09): we are Busy and "Sound while Busy" is off (OwnStatus). */
        boolean busyQuiet;
        /** The message is told by a system notification, so the sound is its channel's and the system plays it. */
        boolean systemNotification;
        /** When the last chat sound played, on the clock of {@link #nowMs}; 0 when none has. */
        long lastChatSoundMs;
        long nowMs;
        /** The call is ours, placed from this device. */
        boolean outgoingCall;
        /** The call connected (for CALL_CONNECTED: before this event). */
        boolean callConnected;
        /** KHANDAQ (sounds v2, 30.11): the set chosen on this device (rule 9), by its id. */
        String soundSet = SoundSet.DEFAULT;
        /** KHANDAQ (sounds v2, 30.11): the vibration setting (rule 12) and the ringer mode it reads. */
        String vibration = KhandaqVibration.ALWAYS;
        int ringerMode = android.media.AudioManager.RINGER_MODE_NORMAL;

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

        Facts mutedUntil(final long value)
        {
            mutedUntil = value;
            return this;
        }

        Facts nowSec(final long value)
        {
            nowSec = value;
            return this;
        }

        Facts chatSound(final String value)
        {
            chatSound = ChatSound.of(value);
            return this;
        }

        Facts mentionsUs(final boolean value)
        {
            mentionsUs = value;
            return this;
        }

        Facts community(final boolean value)
        {
            community = value;
            return this;
        }

        /**
         * KHANDAQ (sounds v2, 30.11): the chat holds this message back: muted, by the old flag or for good or for a
         * time not over yet, and not broken by a mention of us (which Khandaq Community does not let through).
         */
        boolean heldBack()
        {
            return muted || ChatMute.holdsBack(mutedUntil, nowSec, mentionsUs, community);
        }

        Facts busyQuiet(final boolean value)
        {
            busyQuiet = value;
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

        Facts soundSet(final String value)
        {
            soundSet = value;
            return this;
        }

        Facts vibration(final String value)
        {
            vibration = KhandaqVibration.of(value);
            return this;
        }

        Facts ringerMode(final int value)
        {
            ringerMode = value;
            return this;
        }

        /** Always or Never, as the switch of version 1 had it. */
        Facts vibrate(final boolean value)
        {
            vibration = value ? KhandaqVibration.ALWAYS : KhandaqVibration.NEVER;
            return this;
        }
    }

    /** KHANDAQ (sounds v2, 30.11): the whole decision for an event. */
    static final class Decision
    {
        /** Whether a message is told at all: a notification, a band, a sound. */
        final boolean show;
        final Sound sound;
        /** The name of the sound's file in res/raw, null for none. */
        final String file;
        /** Whether the notification vibrates. */
        final boolean vibrates;
        /** The variant of the channel that posts the notification. */
        final Variant variant;

        Decision(final boolean show, final Sound sound, final String file, final boolean vibrates)
        {
            this.show = show;
            this.sound = sound;
            this.file = file;
            this.vibrates = vibrates;
            this.variant = Variant.of(vibrates);
        }
    }

    private SoundPolicy()
    {
    }

    /** KHANDAQ (sounds v2, 30.11): the sound, the file of the chosen set that plays it, and the vibration. */
    static Decision decision(final Event event, final Facts f)
    {
        final Sound sound = decide(event, f);
        // Rule 11: a chat muted now shows nothing and neither sounds nor vibrates.
        final boolean held = (event == Event.MESSAGE_ARRIVED) && f.heldBack();
        if (event != Event.MESSAGE_ARRIVED)
        {
            return new Decision(true, sound, file(sound, f.soundSet), f.vibrates());
        }
        // Rule 10: a set of the chat's own gives its notification only; No sound and Vibrate only give no file.
        // Rule 12: Vibrate only vibrates whatever the global row says, No sound never does.
        final String file = ChatSound.soundOff(f.chatSound) ? null
                                                            : file(sound, (sound == Sound.NOTIFICATION)
                                                                          ? ChatSound.notificationSet(f.chatSound,
                                                                                                      f.soundSet)
                                                                          : f.soundSet);
        final boolean vibrates = !held && (ChatSound.VIBRATE.equals(f.chatSound)
                                           || (f.vibrates() && !ChatSound.NONE.equals(f.chatSound)));
        return new Decision(!held, sound, file, vibrates);
    }

    static Sound decide(final Event event, final Facts f)
    {
        switch (event)
        {
            case MESSAGE_ARRIVED:
                return arrived(f);
            case MESSAGE_SENT:
                // Rule 2, once per send action and never throttled; rules 6 and 7: not in a call, only with the
                // ringer normal and Do Not Disturb off, and only with "Sounds in chat" on. KHANDAQ (task 19C,
                // NOT-09): nor while Busy without "Sound while Busy", as on the desktop.
                return (f.chatSounds && !f.inCall && !f.ringerQuiet && !f.busyQuiet) ? Sound.MESSAGE_OUT : Sound.NONE;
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
        // Rule 1: never our own messages, system lines, edits, reactions or deletions, nor a muted chat (rule 11: for
        // good or for a time not over yet, unless a mention of us breaks it). It does not move the burst clock.
        if (f.own || f.systemLine || f.heldBack())
        {
            return Sound.NONE;
        }
        // Rule 10: No sound, the same as "Turn off sound": the chat's notifications come without sound or vibration
        // and message_in does not play in it. Like a mute, it does not move the burst clock.
        if (ChatSound.NONE.equals(f.chatSound))
        {
            return Sound.NONE;
        }
        // KHANDAQ (task 19C, NOT-09): Busy, with "Sound while Busy" off, as on the desktop: no message_in, and the
        // notification shows without its sound. Like a mute, it does not move the burst clock.
        if (f.busyQuiet)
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
            // Rules 10 and 12: no message_in in a chat whose sound is off, Vibrate only included.
            return (!f.backlog && f.chatSounds && !f.ringerQuiet && !ChatSound.soundOff(f.chatSound))
                   ? Sound.MESSAGE_IN : Sound.NONE;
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

    /**
     * KHANDAQ (sounds v2, 30.11): the file in res/raw a sound plays, null for none. The set gives the chat sounds
     * (rule 9), an id it does not know counting as Drops; the call tones are the same in every set.
     */
    static String file(final Sound sound, final String set)
    {
        switch (sound)
        {
            case MESSAGE_IN:
            case MESSAGE_OUT:
            case NOTIFICATION:
                return SoundSet.rawName(set, sound);
            case CALL_OUTGOING:
                return "khandaq_call_outgoing";
            case CALL_CONNECTED:
                return "khandaq_call_connected";
            case CALL_ENDED:
                return "khandaq_call_ended";
            default:
                return null;
        }
    }

    /** Rule 4: a chat sound played less than BURST_MS before {@code nowMs}. */
    static boolean withinBurst(final long lastChatSoundMs, final long nowMs)
    {
        return (lastChatSoundMs > 0L) && (nowMs >= lastChatSoundMs) && (nowMs - lastChatSoundMs < BURST_MS);
    }
}
