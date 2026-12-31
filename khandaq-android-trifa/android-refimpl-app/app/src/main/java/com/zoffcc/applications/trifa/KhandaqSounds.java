package com.zoffcc.applications.trifa;

import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.khandaq.messenger.R;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (sounds, 29.11): the sounds of docs/SOUNDS.md on Android. SoundPolicy decides what plays; this gathers its
 * facts from the phone, keeps the time of the last chat sound for the burst limit, and plays through two SoundPools
 * loaded when the app starts: the chat drops with USAGE_ASSISTANCE_SONIFICATION, the call tones with
 * USAGE_VOICE_COMMUNICATION_SIGNALLING, which follow the call's route and volume. The notification sound is the
 * message channels' (HelperMsgNotification), so the phone's settings and Do Not Disturb apply to it.
 */
final class KhandaqSounds
{
    private static final String TAG = "trifa.Sounds";

    private static final Object LOCK = new Object();
    @Nullable
    private static volatile Context app = null;
    /** The chat drops; package-private for KhandaqSoundsTest, as callPool. */
    @Nullable
    static SoundPool chatPool = null;
    @Nullable
    static SoundPool callPool = null;
    /**
     * KHANDAQ (sounds v2, 30.11): the samples of message_in and message_out of every set (docs/SOUNDS.md, rule 9), by
     * set id; all are loaded at start, so that a set picked plays at once.
     */
    private static final Map<String, int[]> chatSamples = new HashMap<>();
    private static int callOutgoing = 0;
    private static int callConnected = 0;
    private static int callEnded = 0;
    /** The samples each pool has loaded; a sample id counts within its own pool only. */
    private static final Set<Integer> chatLoaded = new HashSet<>();
    private static final Set<Integer> callLoaded = new HashSet<>();
    /** The stream of the loop that plays, 0 when none plays. */
    private static int loopStream = 0;
    /** A loop asked for before its sample was loaded: it starts when the sample is in, if still wanted. */
    @Nullable
    private static SoundPolicy.Sound pendingLoop = null;
    /** SystemClock.elapsedRealtime() when the last chat sound played; 0 when none has. */
    private static long lastChatSoundMs = 0L;

    /** The tones of the one-to-one call, for the call code to drive (HelperCall, CallingActivity). */
    static final CallTones CALL = new CallTones(new CallTones.Player()
    {
        @Override
        public void loop(final SoundPolicy.Sound sound)
        {
            startLoop(sound);
        }

        @Override
        public void stopLoop()
        {
            synchronized (LOCK)
            {
                stopLoopLocked();
            }
        }

        @Override
        public void play(final SoundPolicy.Sound sound)
        {
            synchronized (LOCK)
            {
                final int sample = callSample(sound);
                if ((callPool != null) && callLoaded.contains(sample))
                {
                    callPool.play(sample, 1f, 1f, 1, 0, 1f);
                }
            }
        }
    });

    private KhandaqSounds()
    {
    }

    /** KHANDAQ (04.12.2026): the thread the sounds last loaded on, for the tests. */
    @VisibleForTesting
    static volatile Thread lastLoadThread = null;

    /**
     * Loads the sounds, from MainApplication.onCreate. KHANDAQ (04.12.2026): on a thread of its own, as SoundPool opens
     * each file through the media server, which on a busy device held the main thread past the start of the app
     * ("failed to complete startup"). A sound asked for before its sample is in stays silent, as it did before it
     * loaded; a call tone to loop starts once it is in. The pools tell of their samples on the main thread, as before.
     */
    static void init(final Context context)
    {
        final Context application = context.getApplicationContext();
        app = application;
        new Thread(() -> load(application), "kq-sounds").start();
    }

    /** Loads the sounds on the calling thread: init's own thread, or a test. */
    static void load(final Context context)
    {
        final Context application = context.getApplicationContext();
        final SoundPool chat;
        final SoundPool call;
        synchronized (LOCK)
        {
            if (chatPool != null)
            {
                return;
            }
            lastLoadThread = Thread.currentThread();
            try
            {
                app = application;
                chatPool = pool(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION);
                callPool = pool(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING);
            }
            catch (Exception e)
            {
                Log.i(TAG, "init:EE:" + e.getMessage());
                return;
            }
            chat = chatPool;
            call = callPool;
        }
        // The files load with no lock held, so a sound asked for meanwhile does not wait for them.
        try
        {
            for (final String set : SoundSet.ALL)
            {
                final int[] raw = chatRaw(set);
                final int[] samples = {chat.load(application, raw[0], 1), chat.load(application, raw[1], 1)};
                synchronized (LOCK)
                {
                    if (chatPool == chat)
                    {
                        chatSamples.put(set, samples);
                    }
                }
            }
            final int outgoing = call.load(application, R.raw.khandaq_call_outgoing, 1);
            final int connected = call.load(application, R.raw.khandaq_call_connected, 1);
            final int ended = call.load(application, R.raw.khandaq_call_ended, 1);
            synchronized (LOCK)
            {
                if (callPool == call)
                {
                    callOutgoing = outgoing;
                    callConnected = connected;
                    callEnded = ended;
                    // A tone may have loaded before its number was known here.
                    startPendingLoopLocked();
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "init:EE:" + e.getMessage());
        }
    }

    /** res/raw of a set's message_in and message_out; Drops keeps the files of version 1. */
    static int[] chatRaw(final String set)
    {
        switch (SoundSet.of(set))
        {
            case SoundSet.CLICKS:
                return new int[]{R.raw.khandaq_clicks_message_in, R.raw.khandaq_clicks_message_out};
            case SoundSet.WOOD:
                return new int[]{R.raw.khandaq_wood_message_in, R.raw.khandaq_wood_message_out};
            case SoundSet.PAPER:
                return new int[]{R.raw.khandaq_paper_message_in, R.raw.khandaq_paper_message_out};
            case SoundSet.BUBBLES:
                return new int[]{R.raw.khandaq_bubbles_message_in, R.raw.khandaq_bubbles_message_out};
            default:
                return new int[]{R.raw.khandaq_message_in, R.raw.khandaq_message_out};
        }
    }

    /** The sample of a set's message_in or message_out ({@code out}), 0 before init. */
    private static int chatSample(final String set, final boolean out)
    {
        synchronized (LOCK)
        {
            final int[] samples = chatSamples.get(SoundSet.of(set));
            return (samples == null) ? 0 : samples[out ? 1 : 0];
        }
    }

    private static SoundPool pool(final int usage)
    {
        final SoundPool pool = new SoundPool.Builder().setMaxStreams(2).setAudioAttributes(
                new AudioAttributes.Builder().setUsage(usage).setContentType(
                        AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
        pool.setOnLoadCompleteListener((loaded, sample, status) -> loaded(loaded, sample, status == 0));
        return pool;
    }

    private static void loaded(final SoundPool pool, final int sample, final boolean ok)
    {
        synchronized (LOCK)
        {
            if (!ok)
            {
                Log.i(TAG, "loaded:failed:" + sample);
                return;
            }
            if (pool == chatPool)
            {
                chatLoaded.add(sample);
            }
            else if (pool == callPool)
            {
                callLoaded.add(sample);
                startPendingLoopLocked();
            }
        }
    }

    // ---- chat sounds ----

    /** One send action of ours (rule 2): message_out, once, when the message is queued. Any thread. */
    static void messageSent()
    {
        final Context context = app;
        if (context == null)
        {
            return;
        }
        final SoundPolicy.Facts facts = new SoundPolicy.Facts().chatSounds(ChatSoundPreference.on).inCall(
                inCall(context)).ringerQuiet(ringerQuiet(context)).busyQuiet(OwnStatus.silencesMessages(context))
                .soundSet(SoundSet.chosen);
        final SoundPolicy.Sound sound = SoundPolicy.decide(SoundPolicy.Event.MESSAGE_SENT, facts);
        if (sound == SoundPolicy.Sound.MESSAGE_OUT)
        {
            playChat(chatSample(facts.soundSet, true));
        }
    }

    /**
     * A message from someone else came (rules 1, 3, 4 and 6), as new or delivered late at {@code sentAtMs} (0 when
     * the sender's time is unknown), to the chat on screen or not, told by a system notification or not. Plays
     * message_in itself; a notification is the caller's to sound, by playing it in the app or by posting a
     * notification that rings. Either counts for the burst limit at once. Any thread.
     */
    static SoundPolicy.Sound messageArrived(final long sentAtMs, final boolean systemLine, final boolean chatOnScreen,
                                            final boolean systemNotification)
    {
        return messageArrived(sentAtMs, systemLine, chatOnScreen, systemNotification, ChatSound.DEFAULT);
    }

    /** KHANDAQ (sounds v2, 30.11): with the chat's own sound (docs/SOUNDS.md, rule 10), "" for Default. */
    static SoundPolicy.Sound messageArrived(final long sentAtMs, final boolean systemLine, final boolean chatOnScreen,
                                            final boolean systemNotification, final String chatSound)
    {
        final Context context = app;
        return arrived(new SoundPolicy.Facts()
                               .backlog(isBacklog(sentAtMs, AirBand.foregroundSinceMs(), System.currentTimeMillis()))
                               .systemLine(systemLine)
                               .chatOnScreen(chatOnScreen)
                               .appInForeground(AirBand.inFront())
                               .inCall((context != null) && inCall(context))
                               .ringerQuiet((context != null) && ringerQuiet(context))
                               .chatSounds(ChatSoundPreference.on)
                               .systemNotification(systemNotification)
                               .busyQuiet(OwnStatus.silencesMessages(context))
                               .soundSet(SoundSet.chosen)
                               .chatSound(chatSound));
    }

    /** Decides on the clock of the burst limit, keeps the time of a chat sound, and plays message_in. */
    static SoundPolicy.Sound arrived(final SoundPolicy.Facts facts)
    {
        final SoundPolicy.Sound sound;
        synchronized (LOCK)
        {
            final long now = SystemClock.elapsedRealtime();
            sound = SoundPolicy.decide(SoundPolicy.Event.MESSAGE_ARRIVED,
                                       facts.lastChatSoundMs(lastChatSoundMs).nowMs(now));
            if (sound.isChatArrival())
            {
                lastChatSoundMs = now;
            }
        }
        if (sound == SoundPolicy.Sound.MESSAGE_IN)
        {
            playChat(chatSample(facts.soundSet, false));
        }
        return sound;
    }

    /**
     * Fetched as backlog: delivered late (sent more than AirBandRule.LATE_DELIVERY_MS before), or within the grace
     * after the app came to the front, when toxcore and the senders' queues hand over what waited.
     */
    static boolean isBacklog(final long sentAtMs, final long foregroundSinceMs, final long nowMs)
    {
        return !AirBandRule.arrivedJustNow(sentAtMs, foregroundSinceMs, nowMs);
    }

    private static void playChat(final int sample)
    {
        synchronized (LOCK)
        {
            if ((chatPool != null) && chatLoaded.contains(sample))
            {
                chatPool.play(sample, 1f, 1f, 1, 0, 1f);
            }
        }
    }

    // ---- what the phone says ----

    /** A call goes on: our one-to-one call (also while it rings), a group's voice chat, or the phone's own call. */
    static boolean inCall(final Context context)
    {
        if (ourCall())
        {
            return true;
        }
        try
        {
            final AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null)
            {
                return false;
            }
            final int mode = audio.getMode();
            return (mode == AudioManager.MODE_IN_CALL) || (mode == AudioManager.MODE_IN_COMMUNICATION)
                   || (mode == AudioManager.MODE_RINGTONE);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * A call of the app's own goes on: a one-to-one call (also while it rings) or a group's voice chat. KHANDAQ (task
     * 49, docs/DESIGN-ear-playback.md): the ear asks this once its route is done, as the communication mode is then its
     * own.
     */
    static boolean ourCall()
    {
        return (Callstate.state != 0) || Callstate.audio_group_active || Callstate.audio_ngc_group_active;
    }

    /** Rule 6: the ringer is not normal, or Do Not Disturb is on (an interruption filter other than ALL). */
    static boolean ringerQuiet(final Context context)
    {
        try
        {
            final AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if ((audio != null) && (audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL))
            {
                return true;
            }
            final NotificationManager nm = (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm == null)
            {
                return false;
            }
            final int filter = nm.getCurrentInterruptionFilter();
            // UNKNOWN: the phone cannot say, which is no reason to keep quiet.
            return (filter != NotificationManager.INTERRUPTION_FILTER_ALL)
                   && (filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    // ---- call tones ----

    private static int callSample(final SoundPolicy.Sound sound)
    {
        switch (sound)
        {
            case CALL_OUTGOING:
                return callOutgoing;
            case CALL_CONNECTED:
                return callConnected;
            case CALL_ENDED:
                return callEnded;
            default:
                return 0;
        }
    }

    private static void startLoop(final SoundPolicy.Sound sound)
    {
        synchronized (LOCK)
        {
            stopLoopLocked();
            if (sound == SoundPolicy.Sound.NONE)
            {
                return;
            }
            // KHANDAQ (04.12.2026): a tone whose pool or file is not in yet starts once it is (the sounds load on a
            // thread of their own).
            pendingLoop = sound;
            startPendingLoopLocked();
        }
    }

    /** The call tone waiting to loop starts, if its file is in. */
    private static void startPendingLoopLocked()
    {
        if ((pendingLoop == null) || (callPool == null))
        {
            return;
        }
        final int sample = callSample(pendingLoop);
        if ((sample == 0) || !callLoaded.contains(sample))
        {
            return;
        }
        pendingLoop = null;
        loopStream = callPool.play(sample, 1f, 1f, 1, -1, 1f);
    }

    private static void stopLoopLocked()
    {
        pendingLoop = null;
        if ((callPool != null) && (loopStream != 0))
        {
            callPool.stop(loopStream);
        }
        loopStream = 0;
    }

    /** Back to before init, for the tests: the pools released, nothing loaded, no chat sound played, no call. */
    static void resetForTest()
    {
        synchronized (LOCK)
        {
            if (chatPool != null)
            {
                chatPool.release();
            }
            if (callPool != null)
            {
                callPool.release();
            }
            chatPool = null;
            callPool = null;
            app = null;
            chatSamples.clear();
            chatLoaded.clear();
            callLoaded.clear();
            loopStream = 0;
            pendingLoop = null;
            lastChatSoundMs = 0L;
        }
        // With no pool it plays nothing, and the call it knew of is over.
        CALL.ended();
    }
}
