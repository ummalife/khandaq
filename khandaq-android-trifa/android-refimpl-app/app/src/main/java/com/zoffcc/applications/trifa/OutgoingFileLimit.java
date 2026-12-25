package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (task 14): the largest file that goes, and how a file over it is refused. A file over the limit was
 * refused by a grey line under the field for six seconds, without its size or the limit, after the "sent" sound
 * had played, so the person heard the file go and saw nothing come of it. Now a file over the limit is refused
 * before anything plays, on a sheet from below that names the file, its size and the limit, as the desktop says
 * it in a dialog. The limit in the words is worked out from the cap, so a new cap changes them by itself.
 */
final class OutgoingFileLimit
{
    private static final long MIB = 1024L * 1024L;
    private static final long GIB = 1024L * MIB;
    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 8): an Android before 2 GiB cancels a person's file of this size or
     * more at its offer (its check was {@code >=}), before a byte and at once.
     */
    static final long EARLIER_ANDROID_REFUSES_FROM = TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES;
    /** How soon after the offer that cancel comes: the app cancels it as it arrives, a person would take longer. */
    static final long THEIR_LIMIT_CANCEL_MS = 10_000L;

    private OutgoingFileLimit()
    {
    }

    /** The cap of a file sent to a group (NGC custom packets) or to a person (Tox file transfer). */
    static long capBytes(final boolean group)
    {
        return group ? TRIFAGlobals.FT_OUTGOING_FILESIZE_NGC_MAX_TOTAL
                     : TRIFAGlobals.FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL;
    }

    /**
     * The limit as the words say it: the cap, counted in binary units, written in the decimal units sizes are shown
     * in (200 MiB says "200 MB", 2 GiB "2 GB"). That is a little under the cap, so a file the words allow goes.
     */
    static long shownBytes(final long capBytes)
    {
        if (capBytes >= GIB && capBytes % GIB == 0L)
        {
            return capBytes / GIB * 1_000_000_000L;
        }
        if (capBytes >= MIB && capBytes % MIB == 0L)
        {
            return capBytes / MIB * 1_000_000L;
        }
        return capBytes;
    }

    /** Whether a file of this size is over the cap; an unknown size (0 or less) is left to the checks after it. */
    static boolean tooLarge(final long sizeBytes, final boolean group)
    {
        return sizeBytes > capBytes(group);
    }

    /**
     * "video.mp4 (412.3 MB) is too large: a file can be up to 200 MB." in {@code format}: the name isolated, as
     * every name put into a sentence (NameRules.isolate), the size and the limit already words.
     */
    static String refusal(final String format, final String name, final String size, final String limit)
    {
        return String.format(Locale.ROOT, format, NameRules.isolate(name), size, limit);
    }

    /** The refusal of one file, in the app's language. */
    static String refusal(final Context context, final String name, final long sizeBytes, final boolean group)
    {
        return refusal(context.getString(R.string.air_file_too_large_format), name,
                       AirByteSize.text(context, sizeBytes), AirByteSize.text(context, shownBytes(capBytes(group))));
    }

    /**
     * KHANDAQ (MED-14, docs/LARGE-FILES.md sections 2 and 7): "notes.txt is empty: there is nothing to send." in
     * {@code format}, as the desktop says it: the name isolated, as every name put into a sentence (NameRules.isolate),
     * and never as too large.
     */
    static String emptyWords(final String format, final String name)
    {
        return String.format(Locale.ROOT, format, NameRules.isolate(name));
    }

    /** KHANDAQ (MED-14): a file of 0 bytes refused by the checks of its send, by its name, on the sheet; any thread. */
    static void tellEmpty(final Context context, final String name, final boolean group)
    {
        final List<String> one = new ArrayList<>(1);
        one.add(emptyWords(context.getString(R.string.air_file_empty_format), name));
        tell(context, one, group);
    }

    /**
     * Whether a cancel of our file by the person is their Khandaq refusing its size (section 8): a file an earlier
     * Android does not take, not accepted, no byte gone, and cancelled within 10 s of its offer. A later cancel, or one
     * after a byte, is the person's own.
     */
    static boolean cancelledByTheirLimit(final long sizeBytes, final boolean accepted, final long positionBytes,
                                         final long offeredAtMs, final long nowMs)
    {
        return (sizeBytes >= EARLIER_ANDROID_REFUSES_FROM) && !accepted && (positionBytes <= 0L) && (offeredAtMs > 0L)
               && (nowMs >= offeredAtMs) && ((nowMs - offeredAtMs) <= THEIR_LIMIT_CANCEL_MS);
    }

    /** "Their Khandaq takes files up to 200 MB." */
    static String theirLimit(final Context context)
    {
        return context.getString(R.string.air_file_their_limit_format,
                                 AirByteSize.text(context, shownBytes(TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES)));
    }

    /** The bytes a copy may take where {@code path} is: the usable space of it or of the nearest folder over it. */
    static long freeBytes(@Nullable final String path)
    {
        File at = (path == null) ? null : new File(path);
        while (at != null && !at.exists())
        {
            at = at.getParentFile();
        }
        return (at == null) ? -1L : at.getUsableSpace();
    }

    /**
     * Whether a file of {@code sizeBytes} finds no room for its copy where {@code path} is: it needs its size and
     * max(5 %, 100 MB) more (LargeFileRules.freeSpaceNeeded). An unknown size or free space is left to the copy, which
     * stops whole or not at all.
     */
    static boolean noSpace(final long sizeBytes, final long freeBytes)
    {
        return (sizeBytes > 0L) && (freeBytes >= 0L) && (freeBytes < LargeFileRules.freeSpaceNeeded(sizeBytes));
    }

    /** "Not enough space: video.mp4 needs 2.25 GB, 1.10 GB free." in {@code format}, the name isolated. */
    static String noSpaceWords(final String format, final String name, final String needed, final String free)
    {
        return String.format(Locale.ROOT, format, NameRules.isolate(name), needed, free);
    }

    /**
     * A file whose copy finds no room is refused on the sheet, before anything is written or played; true when it was.
     * Any thread.
     */
    static boolean tellIfNoSpace(final Context context, final String name, final long sizeBytes,
                                 @Nullable final String path, final boolean group)
    {
        final long free = freeBytes(path);
        if (!noSpace(sizeBytes, free))
        {
            return false;
        }
        final List<String> one = new ArrayList<>(1);
        one.add(noSpaceWords(context.getString(R.string.air_file_no_space_format), name,
                             AirByteSize.text(context, LargeFileRules.freeSpaceNeeded(sizeBytes)),
                             AirByteSize.text(context, free)));
        tell(context, one, group);
        return true;
    }

    /**
     * The uris of a Send that fit, in their order. Those over the limit are refused, all of them on one sheet; an
     * empty list when none fits. Main thread: the sizes are the provider's, as the preview reads them.
     */
    static List<Uri> keepFitting(final Context context, final List<Uri> uris, final boolean group)
    {
        final List<Uri> fitting = new ArrayList<>(uris.size());
        final List<String> refusals = new ArrayList<>();
        for (final Uri uri : uris)
        {
            if (uri == null)
            {
                continue;
            }
            final long size = HelperFiletransfer.resolve_uri_file_size(context, uri);
            if (tooLarge(size, group))
            {
                refusals.add(refusal(context, HelperFiletransfer.resolve_attachment_display_name(context, uri, null),
                                     size, group));
            }
            else
            {
                fitting.add(uri);
            }
        }
        tell(context, refusals, group);
        return fitting;
    }

    /** One file refused by the checks of its send (any thread). */
    static void tellOne(final Context context, final String name, final long sizeBytes, final boolean group)
    {
        final List<String> one = new ArrayList<>(1);
        one.add(refusal(context, name, sizeBytes, group));
        tell(context, one, group);
    }

    /**
     * The refusals on a sheet from below, "The file was not sent" over them, one line each, with OK: over {@code
     * context} when it is a screen still there, else over the conversation on screen. Any thread. With no screen at
     * all they come as a toast, so that they still reach the person.
     */
    static void tell(final Context context, final List<String> refusals, final boolean group)
    {
        if (context == null || refusals == null || refusals.isEmpty())
        {
            return;
        }
        final String words = String.join("\n", refusals);
        // Made here, not in a static field: the words and the limit are worked out on the JVM of the tests too.
        new Handler(Looper.getMainLooper()).post(() -> {
            final Activity host = host(context, group);
            final Context app = context.getApplicationContext();
            if (host != null && AirSheet.tell(host, host.getString(R.string.air_file_not_sent_title), words))
            {
                return;
            }
            // SEC-01 (docs/DESIGN-spaces.md 7.1): a refusal can come under a lock; it waits for it to go.
            HelperGeneric.display_toast_with_context(app != null ? app : context, words, true, 0,
                                                     ToastGate.Keep.UNTIL_UNLOCK);
        });
    }

    /** The screen the sheet stands on: {@code context} itself, else the conversation of the send, else the other. */
    @Nullable
    private static Activity host(final Context context, final boolean group)
    {
        if (context instanceof Activity && isUp((Activity) context))
        {
            return (Activity) context;
        }
        final Activity first = group ? MainActivity.group_message_list_activity : MainActivity.message_list_activity;
        final Activity second = group ? MainActivity.message_list_activity : MainActivity.group_message_list_activity;
        if (isUp(first))
        {
            return first;
        }
        return isUp(second) ? second : null;
    }

    private static boolean isUp(@Nullable final Activity activity)
    {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }
}
