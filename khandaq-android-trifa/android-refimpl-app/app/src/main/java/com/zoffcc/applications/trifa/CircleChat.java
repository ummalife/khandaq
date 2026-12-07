package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageButton;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (task 26): a conversation's button with circles (docs/VIDEO-MESSAGES.md section 1), the same in a person's
 * chat and a group's. The gesture (AirVoiceHold) goes to the voice note while the button shows the microphone and to a
 * circle (CircleRecorder) while it shows the camera; a tap switches it (CircleButton). The first hold asks for what is
 * missing of the camera and the microphone, the camera first; the answer comes after the finger has left, so the next
 * hold records. Denied, a hold says that Khandaq needs both, with Open Settings, and records nothing.
 */
final class CircleChat
{
    /** The request of the camera and the microphone for a circle. */
    static final int REQUEST_ACCESS = 4426;
    private static final String PREFS = "khandaq_circles";
    private static final String KEY_ASKED = "access_asked";
    /** The camera first, then the microphone. */
    static final String[] ACCESS = {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO};

    private CircleChat()
    {
    }

    /** The gesture's recorder for a conversation: the voice note's {@code voice}, or a circle's for {@code host}. */
    static AirVoiceHold.Recorder recorder(final Activity activity, final ImageButton button, final Drawable mic,
                                          final AirVoiceHold.Recorder voice, final CircleRecorder.Host host)
    {
        return new AirVoiceHold.Recorder()
        {
            @Override
            public boolean sendsWords()
            {
                return voice.sendsWords();
            }

            @Override
            public boolean busy()
            {
                return voice.busy() || CircleRecorder.busy();
            }

            @Override
            public boolean start()
            {
                if (CircleButton.isCamera(activity))
                {
                    return startCircle(activity, host, false);
                }
                return voice.start();
            }

            @Override
            public void lock()
            {
                final CircleRecorder circle = CircleRecorder.current();
                if (circle != null)
                {
                    circle.lock();
                }
                else
                {
                    voice.lock();
                }
            }

            @Override
            public void send()
            {
                final CircleRecorder circle = CircleRecorder.current();
                if (circle != null)
                {
                    circle.lifted();
                }
                else
                {
                    voice.send();
                }
            }

            @Override
            public void drop()
            {
                final CircleRecorder circle = CircleRecorder.current();
                if (circle != null)
                {
                    circle.drop(false);
                }
                else
                {
                    voice.drop();
                }
            }

            @Override
            public void tap(final View v)
            {
                CircleButton.toggle(button, mic);
            }

            @Override
            public void hint(final View v, final int text)
            {
                // A circle says nothing on its lock: its own buttons appear.
                if (CircleRecorder.current() != null && text == R.string.voice_recording_locked)
                {
                    return;
                }
                voice.hint(v, text);
            }
        };
    }

    /**
     * The click of the button with an empty field while nothing records, which is TalkBack's double tap: a circle starts
     * locked at once, with Stop, Switch camera and Cancel as buttons. False while the button shows the microphone.
     */
    static boolean clicked(final Activity activity, final CircleRecorder.Host host)
    {
        if (!CircleButton.isCamera(activity))
        {
            return false;
        }
        startCircle(activity, host, true);
        return true;
    }

    /** A circle starts only with the camera and the microphone; else they are asked for, or the words are said. */
    static boolean startCircle(final Activity activity, final CircleRecorder.Host host, final boolean locked)
    {
        final List<String> missing = missing(activity);
        if (!missing.isEmpty())
        {
            askOrSay(activity, missing);
            return false;
        }
        return CircleRecorder.start(activity, host, locked);
    }

    static List<String> missing(final Context context)
    {
        final List<String> out = new ArrayList<>();
        for (final String p : ACCESS)
        {
            if (ContextCompat.checkSelfPermission(context, p) != PackageManager.PERMISSION_GRANTED)
            {
                out.add(p);
            }
        }
        return out;
    }

    private static void askOrSay(final Activity activity, final List<String> missing)
    {
        final SharedPreferences prefs = activity.getApplicationContext().getSharedPreferences(PREFS,
                                                                                              Context.MODE_PRIVATE);
        boolean systemAsks = !prefs.getBoolean(KEY_ASKED, false);
        for (final String p : missing)
        {
            systemAsks |= ActivityCompat.shouldShowRequestPermissionRationale(activity, p);
        }
        if (systemAsks)
        {
            prefs.edit().putBoolean(KEY_ASKED, true).apply();
            ActivityCompat.requestPermissions(activity, missing.toArray(new String[0]), REQUEST_ACCESS);
        }
        else
        {
            sayNeedsAccess(activity);
        }
    }

    /** The answer to {@link #REQUEST_ACCESS}: refused, the words; nothing starts (the next hold records). */
    static boolean onPermissionsResult(final Activity activity, final int requestCode)
    {
        if (requestCode != REQUEST_ACCESS)
        {
            return false;
        }
        if (!missing(activity).isEmpty())
        {
            sayNeedsAccess(activity);
        }
        return true;
    }

    /** "Khandaq needs the camera and the microphone to record a video message." with Open Settings. */
    static void sayNeedsAccess(final Activity activity)
    {
        if (activity.isFinishing())
        {
            return;
        }
        final androidx.appcompat.app.AlertDialog dialog = new ScreenshotGuard.DialogBuilder(activity)
                .setMessage(R.string.circle_needs_access)
                .setNegativeButton(R.string.air_call_cancel, null)
                .setPositiveButton(R.string.air_call_open_settings,
                                   (d, which) -> HelperCall.openAppSettings(activity))
                .create();
        AirUi.showDialog(activity, dialog, false);
    }
}
