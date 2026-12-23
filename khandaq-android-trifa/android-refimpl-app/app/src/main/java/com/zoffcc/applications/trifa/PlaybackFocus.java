package com.zoffcc.applications.trifa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.ContextCompat;

/**
 * KHANDAQ (task 29, docs/PLAY-NEXT.md sections 2 and 9, decision P10): a voice note, or a circle with sound, holds the
 * audio focus of the system for as long as it and the chain after it play (AUDIOFOCUS_GAIN_TRANSIENT: another app's
 * music pauses and comes back after). A loss of it (another app's sound, a call, the system) pauses what plays and ends
 * the chain, as the headphones going out does (ACTION_AUDIO_BECOMING_NOISY): nothing goes on aloud through the
 * loudspeaker. A short duck is no loss: the system lowers the sound by itself. The chat's own sounds take no focus.
 * The focus goes once nothing plays with sound and the chain neither waits nor brings a circle into view. Everything on
 * the main thread; nothing is said of what plays.
 */
final class PlaybackFocus
{
    private static final String TAG = "trifa.PlaybackFocus";
    /** How long after the last sound the focus is kept: the next one of a chain starts within it. */
    private static final long SETTLE_MS = 300L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Nullable
    private static Context app;
    @Nullable
    private static AudioFocusRequest held;
    @Nullable
    private static BroadcastReceiver noisy;

    @VisibleForTesting
    static final AudioManager.OnAudioFocusChangeListener CHANGE = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        {
            lost();
        }
    };
    private static final Runnable SETTLE = PlaybackFocus::releaseIfSilent;

    private PlaybackFocus()
    {
    }

    /** The app's context, from MainApplication before any screen. */
    static void remember(@Nullable final Context context)
    {
        app = (context == null) ? null : context.getApplicationContext();
    }

    /** A voice note or a circle with sound starts: the focus is held, and the headphones are listened to. */
    static void take()
    {
        MAIN.removeCallbacks(SETTLE);
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): while it plays, at the ear it goes to the earpiece.
        EarPlayback.soundStarts();
        final Context context = app;
        if (context == null || held != null)
        {
            return;
        }
        final AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null)
        {
            return;
        }
        final AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                                                 .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                                                 .build())
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(CHANGE, MAIN)
                .build();
        try
        {
            // Refused (a call holds it): it plays as it did before, and a call ends the chain on its own.
            if (audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            {
                held = request;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "take: not granted");
        }
        if (noisy == null)
        {
            noisy = new BroadcastReceiver()
            {
                @Override
                public void onReceive(final Context c, final Intent intent)
                {
                    if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()))
                    {
                        lost();
                    }
                }
            };
            try
            {
                ContextCompat.registerReceiver(context, noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                                               ContextCompat.RECEIVER_NOT_EXPORTED);
            }
            catch (Exception e)
            {
                noisy = null;
                Log.i(TAG, "take: the output is not listened to");
            }
        }
    }

    /** Something stopped: the focus goes soon if nothing plays with sound by then and no chain goes on. */
    static void settle()
    {
        MAIN.removeCallbacks(SETTLE);
        MAIN.postDelayed(SETTLE, SETTLE_MS);
    }

    /** The focus went to another sound, or the output went: what plays pauses and the chain ends. */
    @VisibleForTesting
    static void lost()
    {
        ChatVoicePlaybackManager.pause();
        CirclePlayback.pauseSound();
        PlayNextChain.cancel();
        release();
    }

    @VisibleForTesting
    static boolean holds()
    {
        return held != null;
    }

    private static void releaseIfSilent()
    {
        if (ChatVoicePlaybackManager.isPlaying() || CirclePlayback.soundPlays() || PlayNextChain.waiting()
            || CirclePlayback.waitsForNext())
        {
            return;
        }
        release();
    }

    @VisibleForTesting
    static void release()
    {
        MAIN.removeCallbacks(SETTLE);
        // KHANDAQ (task 49): nothing plays and no chain goes on: the ear goes, the screen waits for the far.
        EarPlayback.soundStops();
        final Context context = app;
        final AudioFocusRequest request = held;
        held = null;
        if (context == null)
        {
            return;
        }
        if (request != null)
        {
            final AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null)
            {
                audio.abandonAudioFocusRequest(request);
            }
        }
        final BroadcastReceiver receiver = noisy;
        noisy = null;
        if (receiver != null)
        {
            try
            {
                context.unregisterReceiver(receiver);
            }
            catch (Exception ignored)
            {
                // not registered
            }
        }
    }
}
