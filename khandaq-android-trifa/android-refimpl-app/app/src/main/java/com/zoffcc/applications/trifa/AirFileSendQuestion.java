package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.net.Uri;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * KHANDAQ (testers' ideas, 0.2.67): a document picked with File no longer goes the moment the picker
 * closes. It is asked about from below, with its name and size and Send, Cancel apart (AirQuestion), in
 * a conversation and in a group alike; only Send sends it. A photo or a video picked the same way, or
 * taken with the camera, opens the media preview instead, which has its own Send.
 */
final class AirFileSendQuestion
{
    private AirFileSendQuestion()
    {
    }

    /**
     * Asks before {@code send} runs. Nothing is sent when the sheet cannot be shown (the activity is going)
     * or when it is left any other way than Send. KHANDAQ (task 14): a file over the limit is not asked about: it
     * is refused at once, with its size and the limit (OutgoingFileLimit), instead of a Send that cannot go.
     */
    static void ask(final Activity activity, final Uri uri, final Runnable send)
    {
        ask(activity, uri, null, send);
    }

    /**
     * As above, in the group {@code groupId}: KHANDAQ (task 14, docs/LARGE-FILES.md section 3) a document that takes
     * the group more than 15 minutes (task 24, D2) is asked about with that time, and may go to a person instead
     * (GroupLongSend).
     */
    static void ask(final Activity activity, final Uri uri, @Nullable final String groupId, final Runnable send)
    {
        asked(activity, uri, groupId, send, null);
    }

    /**
     * KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): as above, then {@code after} once the question is closed,
     * whatever the answer (on Send after the send), or at once when nothing was asked: of the files pasted together
     * the next is asked about only then (ComposerMediaPaste.Sink#ask).
     */
    static void askThen(final Activity activity, final Uri uri, @Nullable final String groupId, final Runnable send,
                        final Runnable after)
    {
        final AtomicBoolean ran = new AtomicBoolean();
        final Runnable then = () -> {
            if (ran.compareAndSet(false, true))
            {
                after.run();
            }
        };
        if (!asked(activity, uri, groupId, () -> {
            send.run();
            then.run();
        }, then))
        {
            then.run();
        }
    }

    /**
     * The question of {@link #ask}: whether one was shown, the sheet or in a group the question of a long send, which
     * runs {@code closed} once it is closed without a send (its Send runs {@code send} instead).
     */
    private static boolean asked(final Activity activity, final Uri uri, @Nullable final String groupId,
                                 final Runnable send, @Nullable final Runnable closed)
    {
        if (activity == null || uri == null || send == null)
        {
            return false;
        }
        final String name = HelperFiletransfer.resolve_attachment_display_name(activity, uri, null);
        final long size = HelperFiletransfer.resolve_uri_file_size(activity, uri);
        final boolean group = activity instanceof GroupMessageListActivity;
        if (OutgoingFileLimit.tooLarge(size, group))
        {
            OutgoingFileLimit.tellOne(activity, name, size, group);
            return false;
        }
        if (group && GroupLongSend.asked(activity, groupId, Collections.singletonList(uri),
                                         GroupLongSend.files(activity, Collections.singletonList(uri), send, closed)))
        {
            return true;
        }
        final Dialog sheet = AirQuestion.ask(activity, activity.getString(R.string.air_file_send_title),
                                             what(activity.getString(R.string.air_file_send_what_format), name,
                                                  size > 0 ? AirByteSize.text(activity, size) : null),
                                             activity.getString(R.string.air_compose_send), false, send);
        if (sheet == null)
        {
            return false;
        }
        if (closed != null)
        {
            sheet.setOnDismissListener(d -> closed.run());
        }
        return true;
    }

    /** "report.pdf, 2.4 MB" in the language's own comma; the name alone when the size is not known. */
    static String what(final String format, final String name, final String size)
    {
        if (size == null || size.isEmpty())
        {
            return name;
        }
        // Both are words already (the size in the app's digits), so no locale formats anything here.
        return String.format(Locale.ROOT, format, name, size);
    }
}
