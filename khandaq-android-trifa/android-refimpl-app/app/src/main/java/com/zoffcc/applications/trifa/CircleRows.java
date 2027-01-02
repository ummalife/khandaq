package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (task 26): which rows of the database are circles (docs/VIDEO-MESSAGES.md section 3, {@code kind_of}), and
 * the words a circle has where it is not drawn: the chat list's "Video message, 0:12" (section 5) and a reply's quote.
 * A row whose id is not a tag is looked at no further, so the lists pay nothing for files that are not circles. Also
 * the played marks of this device (section 5: the unread dot, nothing sent).
 */
final class CircleRows
{
    static final String SEEN = "khandaq_circles_seen";

    private CircleRows()
    {
    }

    /** What a person's file row is shown as; null when it is no circle. */
    @Nullable
    static VideoMessages.Shown direct(@Nullable final Message m)
    {
        if (m == null || m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
        {
            return null;
        }
        final VideoMessages.Tag tag = VideoMessages.readTag(m.ft_id_anchor_hex);
        if (tag == null)
        {
            return null;
        }
        final VideoMessages.Shown shown = VideoMessages.kindOf(directName(m), directSize(m), tag);
        return shown.isCircle() ? shown : null;
    }

    /** What a group's file row is shown as; null when it is no circle. */
    @Nullable
    static VideoMessages.Shown group(@Nullable final GroupMessage g)
    {
        if (g == null || g.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
        {
            return null;
        }
        final VideoMessages.Tag tag = VideoMessages.readTag(g.msg_id_hash);
        if (tag == null)
        {
            return null;
        }
        final String name = ((g.file_name != null) && !g.file_name.isEmpty())
                            ? g.file_name : ChatMediaHelper.fileDisplayName(g.text, null, g.filename_fullpath);
        final VideoMessages.Shown shown = VideoMessages.kindOf(name, g.filesize, tag);
        return shown.isCircle() ? shown : null;
    }

    /** A circle of either table; null for anything else. */
    @Nullable
    static VideoMessages.Shown of(@Nullable final Object row)
    {
        if (row instanceof Message)
        {
            return direct((Message) row);
        }
        if (row instanceof GroupMessage)
        {
            return group((GroupMessage) row);
        }
        return null;
    }

    /** The name a person's file came or went under. */
    @Nullable
    static String directName(final Message m)
    {
        String name = ChatMediaHelper.fileDisplayName(m.text, null, m.filename_fullpath);
        if ((name == null || name.isEmpty()) && m.filetransfer_id > 0)
        {
            try
            {
                name = HelperFiletransfer.get_filetransfer_filename_from_id(m.filetransfer_id);
            }
            catch (Exception ignored)
            {
                // no transfer row
            }
        }
        return name;
    }

    /**
     * The size of a person's file: its transfer's, its own, or the file table's; 0 when none is known. KHANDAQ (ANR,
     * 17.12.2026): on the main thread the file table's is not asked there (every bind of a circle of theirs did): it is
     * the size its sender offered, which the words of a file of theirs keep ("N bytes"), else as read off the main
     * thread (FileRowFacts).
     */
    static long directSize(final Message m)
    {
        long size = ChatFileBubbleHelper.resolveMessageFileSize(m);
        if (size <= 0 && m.filedb_id > 0 && Looper.myLooper() == Looper.getMainLooper())
        {
            final long offered = (m.direction == 0) ? offeredSize(m.text) : 0L;
            size = (offered > 0) ? offered : FileRowFacts.of(m).storedSize;
        }
        else if (size <= 0 && m.filedb_id > 0 && TrifaToxService.orma != null)
        {
            try
            {
                final FileDB file = TrifaToxService.orma.selectFromFileDB().idEq(m.filedb_id).get(0);
                size = (file == null) ? 0L : file.filesize;
            }
            catch (Exception ignored)
            {
                // no file row
            }
        }
        return Math.max(0L, size);
    }

    /** The size in the words of a file of theirs, "name" and "N bytes" on the next line; 0 without them. */
    static long offeredSize(@Nullable final String text)
    {
        final int newline = (text == null) ? -1 : text.indexOf('\n');
        if (newline < 0)
        {
            return 0L;
        }
        final String line = text.substring(newline + 1).trim();
        final String unit = " bytes";
        if (!line.endsWith(unit))
        {
            return 0L;
        }
        try
        {
            return Math.max(0L, Long.parseLong(line.substring(0, line.length() - unit.length())));
        }
        catch (NumberFormatException e)
        {
            return 0L;
        }
    }

    /** "Video message, 0:12": the chat list's words for a circle (a group's caller adds "Amina: "). */
    static String listText(final Context context, final VideoMessages.Shown circle)
    {
        return context.getString(R.string.circle_list_format,
                                 AirUi.localDigits(context, VideoMessages.lengthText(circle.durationMs)));
    }

    /** The chat list's words for the newest row of a chat, when it is a circle; null otherwise. */
    @Nullable
    static String listPreview(final Context context, @Nullable final Object newest)
    {
        try
        {
            final VideoMessages.Shown circle = of(newest);
            return (circle == null) ? null : listText(context, circle);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /** What the screen reader says of a circle: "Video message, 0:12, from Amina", or of ours without the name. */
    static String spoken(final Context context, final VideoMessages.Shown circle, @Nullable final String from,
                         final boolean notPlayed)
    {
        final String length = VideoMessages.lengthText(circle.durationMs);
        final String said = ((from == null) || from.trim().isEmpty())
                            ? context.getString(R.string.circle_list_format, length)
                            : context.getString(R.string.circle_spoken_from_format, length, from);
        return notPlayed ? said + SpokenJoin.of(context).parts + context.getString(R.string.circle_not_played) : said;
    }

    // ---- played on this device (the unread dot) ----

    private static SharedPreferences seen(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(SEEN, Context.MODE_PRIVATE);
    }

    private static String key(final boolean group, final long rowId)
    {
        return (group ? "g" : "p") + rowId;
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1b): whether a key of SEEN is the mark of a circle played (key). */
    static boolean isSeenKey(final String key)
    {
        return key.matches("[gp]-?[0-9]+");
    }

    /** Every chat went (a profile restored or imported over this one): the marks by row id go with them. */
    static void everythingGone(final Context context)
    {
        seen(context).edit().clear().apply();
    }

    /** Whether a circle of theirs was played with sound to its end on this device. */
    static boolean played(final Context context, final boolean group, final long rowId)
    {
        return seen(context).getBoolean(key(group, rowId), false);
    }

    /** Played with sound to its end: its dot goes. Nothing is sent. */
    static void markPlayed(final Context context, final boolean group, final long rowId)
    {
        seen(context).edit().putBoolean(key(group, rowId), true).apply();
    }
}
