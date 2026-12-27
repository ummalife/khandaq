package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.io.IOException;
import java.io.InputStream;
import java.util.function.BiConsumer;
import java.util.function.LongConsumer;

/**
 * KHANDAQ (MED-29, docs/PARITY.md): as before. A file is drawn and saved by the type of its name; this is the shape
 * the tests of the level run against, and the rule by its first bytes comes with the next commit.
 */
final class PictureHead
{
    static final String NO_TYPE = "application/octet-stream";
    static final int HEAD_BYTES = 64;

    interface Reader
    {
        byte[] head(@Nullable Context context, String path, boolean storageFramework) throws IOException;
    }

    static volatile Reader reader = (context, path, storageFramework) -> new byte[0];
    static volatile LongConsumer redrawDirect = id -> FileRowFacts.redrawWhole.accept(id);
    static volatile BiConsumer<String, String> redrawGroup = HelperGroup::refresh_group_file_row;

    static final class Saved
    {
        final String name;
        final String type;

        Saved(final String name, final String type)
        {
            this.name = name;
            this.type = type;
        }
    }

    private PictureHead()
    {
    }

    /** As before: no type is read from bytes. */
    @Nullable
    static String typeOf(@Nullable final byte[] head)
    {
        return null;
    }

    @Nullable
    static String extensionOf(@Nullable final String type)
    {
        return null;
    }

    /** As before: nothing is read. */
    static byte[] head(final InputStream in) throws IOException
    {
        return new byte[0];
    }

    @Nullable
    static Saved savedAs(final String name, @Nullable final byte[] head)
    {
        return null;
    }

    /** As before: the type of the name. */
    static String drawnType(final Context context, final Message m)
    {
        return HelperFiletransfer.guess_message_file_mime_type(context, m);
    }

    /** As before: the type of the name. */
    static String drawnType(final Context context, final GroupMessage g)
    {
        return HelperFiletransfer.guess_group_message_file_mime_type(context, g);
    }

    /** As before: isGroupImageMessage. */
    static boolean isGroupPicture(final Context context, final GroupMessage g)
    {
        return HelperFiletransfer.isGroupImageMessage(context, g);
    }

    static void forget()
    {
    }
}
