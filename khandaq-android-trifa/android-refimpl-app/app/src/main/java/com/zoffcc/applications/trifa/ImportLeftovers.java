package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1c): what an import over the profile (HelperGeneric.import_toxsave_file_unsecure)
 * left of the chats that the save it brought does not have, outside the tables it wipes: the rows of g_opts kept by the
 * key of a chat, the stars, what the groups show a new member, the push previews, the channels of the chats, the
 * notifications and the files nothing names any more. Taken away at the start of toxcore that loads that save, before
 * anything reads those rows (TrifaToxService.tox_thread_start_fg), by the rule of the own key: with another own key
 * than the profile had before the import, all that is kept by the key of a contact, of a group or of the own key goes;
 * with the same key, or when the key before is not known, only that of the chats the save does not have.
 * <p>
 * The points of entry only: nothing calls them yet.
 */
final class ImportLeftovers
{
    private ImportLeftovers()
    {
    }

    /** What the key of a family of rows is. */
    enum Kind
    {
        /** The public key of a contact, right after the prefix. */
        CONTACT,
        /** The id of a group or of a conference, right after the prefix. */
        GROUP,
        /** The first 8 hexadecimal digits of the own public key, right after the prefix. */
        OWN,
        /** A message or a file: the import took every one. */
        MESSAGE
    }

    /** A family of rows of g_opts: the start of their keys, and what follows it. */
    static final class Family
    {
        @NonNull
        final String prefix;
        @NonNull
        final Kind kind;

        Family(@NonNull final String prefix, @NonNull final Kind kind)
        {
            this.prefix = prefix;
            this.kind = kind;
        }
    }

    /** The families of rows of g_opts kept by the key of a chat or of a message, by their writers. None yet. */
    static final List<Family> FAMILIES = Collections.emptyList();

    /** The rows of g_opts under one key each that keep records of contacts and groups. None yet. */
    static final List<String> OTHER_KEY_ROWS = Collections.emptyList();

    /** The chats of the save that toxcore loaded. */
    interface Chats
    {
        /** The own public key, 64 hexadecimal digits; null when it does not read. */
        @Nullable
        String ownKey();

        /** The keys of the contacts, the conferences and the groups; null when they do not read. */
        @Nullable
        Collection<String> keys();
    }

    /** The encrypted store, as far as the files of the chats are walked and deleted. */
    interface Store
    {
        /** The names in a folder; null when it is no folder or does not read. */
        @Nullable
        String[] list(@NonNull String folder);

        /** Whether the path is a folder. */
        boolean isFolder(@NonNull String path);

        /** Deletes a file or an empty folder; true when it went. */
        boolean delete(@NonNull String path);
    }

    /** The chats of the save as toxcore has them. None read yet. */
    static final Chats TOXCORE = new Chats()
    {
        @Override
        public String ownKey()
        {
            return null;
        }

        @Override
        public Collection<String> keys()
        {
            return null;
        }
    };

    /** The encrypted store of the open profile; a unit test puts one in memory. It holds nothing yet. */
    @VisibleForTesting
    @NonNull
    static volatile Store store = new Store()
    {
        @Override
        public String[] list(@NonNull final String folder)
        {
            return null;
        }

        @Override
        public boolean isFolder(@NonNull final String path)
        {
            return false;
        }

        @Override
        public boolean delete(@NonNull final String path)
        {
            return false;
        }
    };

    /** At the start of toxcore, before anything reads the rows: what an import left. Nothing yet. */
    static void atStart(@NonNull final Context context, @NonNull final Chats chats)
    {
    }
}
