package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.ImageView;

import com.zoffcc.applications.sorm.FriendList;

import org.khandaq.messenger.R;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (ANR, 16.12.2026): the photos of the rows of a conference's members' drawer, looked up off the main thread.
 * <p>
 * Play: "Input dispatching timed out" in ConferenceCustomDrawerPeerItem.bindView. fill_drawer_peer_icon read the
 * member's friend row (or your own photo's name in g_opts) and stat'ed the photo in the encrypted store (IOCipher) on
 * the main thread, row by row at every layout of the drawer: a long write that held the database's lock, or a slow
 * store, froze the screen. A row shows the member's tile at once, as before, and the photo found for that member before
 * over it; the photo is looked up here, one row at a time, and goes over the tile only while the icon is still bound to
 * the same row, so a recycled icon never shows the photo of another member.
 */
final class DrawerPhotos
{
    private static final String TAG = "DrawerPhotos";

    /** What a row shows over its tile: the photo's file in the encrypted store, and its version for Glide's cache. */
    static final class Photo
    {
        final String path;
        /** Null for your own photo, which Glide always loaded without one. */
        @Nullable
        final String signature;

        Photo(final String path, @Nullable final String signature)
        {
            this.path = path;
            this.signature = signature;
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof Photo))
            {
                return false;
            }
            final Photo photo = (Photo) other;
            return path.equals(photo.path) && Objects.equals(signature, photo.signature);
        }

        @Override
        public int hashCode()
        {
            return Objects.hash(path, signature);
        }

        @Override
        public String toString()
        {
            return path + " " + signature;
        }
    }

    /** Where the rows and the files come from. A unit test, which has no database and no store, puts its own. */
    interface Source
    {
        /** The name of your own photo's file (g_opts); null without one. */
        @Nullable
        String ownPhoto();

        /** The friend row of this key; null when the key is no friend of ours. */
        @Nullable
        FriendList friend(String key);

        /** The size of this file in the encrypted store; 0 when it is empty or missing. */
        long size(String path);
    }

    static volatile Source SOURCE = new Source()
    {
        @Override
        public String ownPhoto()
        {
            return HelperGeneric.get_vfs_image_filename_own_avatar();
        }

        @Override
        public FriendList friend(final String key)
        {
            final List<FriendList> rows = TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(
                    key).toList();
            return rows.isEmpty() ? null : rows.get(0);
        }

        @Override
        public long size(final String path)
        {
            return new info.guardianproject.iocipher.File(path).length();
        }
    };

    /** Looks the photos up, one row at a time. A test runs it when it wants. */
    static volatile Executor READER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-drawer-photos");
        thread.setDaemon(true);
        return thread;
    });

    /** Where a photo found goes over its row: the main thread. A test sees it at once. */
    static volatile Executor MAIN = command -> new Handler(Looper.getMainLooper()).post(command);

    /** No photo, kept as the answer of a lookup (the map holds no null). */
    private static final Photo NONE = new Photo("", null);
    /** The answer of the last lookup of a row: (own or friend, key) -> photo or NONE. */
    private static final Map<String, Photo> KNOWN = new ConcurrentHashMap<>();

    private DrawerPhotos()
    {
    }

    /** The photo the last lookup of this row found; null when none was found, or none was made yet. */
    @Nullable
    static Photo known(final String key, final boolean own)
    {
        final Photo photo = KNOWN.get(knownKey(key, own));
        return photo == null || photo == NONE ? null : photo;
    }

    /** The icon is bound to another row, or to one with nothing to look up: an answer on its way is not for it. */
    static void forget(final ImageView icon)
    {
        icon.setTag(R.id.drawer_photo_ask, null);
    }

    /**
     * Looks up off the main thread the photo of the row this icon is bound to now. When the photo found is not the one
     * the row shows ({@code shown}, null for the tile alone), {@code show} hears it on the main thread (null: no photo
     * any more), unless the icon was bound again since. Main thread.
     */
    static void send(final ImageView icon, final String key, final boolean own, @Nullable final Photo shown,
                     final Consumer<Photo> show)
    {
        final Object ask = new Object();
        icon.setTag(R.id.drawer_photo_ask, ask);
        try
        {
            READER.execute(() -> {
                final Photo found = read(key, own);
                KNOWN.put(knownKey(key, own), found == null ? NONE : found);
                if (Objects.equals(found, shown))
                {
                    return;
                }
                MAIN.execute(() -> {
                    if (icon.getTag(R.id.drawer_photo_ask) == ask)
                    {
                        show.accept(found);
                    }
                });
            });
        }
        catch (RuntimeException e)
        {
            // No reader any more: the row keeps what it shows.
            Log.i(TAG, "send:EE:" + e.getMessage());
        }
    }

    /**
     * The photo of a row, as fill_drawer_peer_icon looked it up on the main thread before: your own (its name in
     * g_opts), or the friend's of this key, and only while its file in the store is not empty. Reads the database and
     * the store: off the main thread only. Null: the tile alone.
     */
    @Nullable
    static Photo read(final String key, final boolean own)
    {
        try
        {
            final Source source = SOURCE;
            if (own)
            {
                final String path = source.ownPhoto();
                return path == null || source.size(path) <= 0 ? null : new Photo(path, null);
            }
            final FriendList friend = source.friend(key);
            if (!ChatBubbleUiHelper.shouldLoadVfsAvatar(friend))
            {
                return null;
            }
            final String path = friend.avatar_pathname + "/" + friend.avatar_filename;
            if (source.size(path) <= 0)
            {
                return null;
            }
            return new Photo(path, "_drawer_avatar_" + path + "_" + friend.avatar_update_timestamp);
        }
        catch (Exception e)
        {
            Log.i(TAG, "read:EE:" + e.getMessage());
            return null;
        }
    }

    private static String knownKey(final String key, final boolean own)
    {
        return own ? "own" : "friend:" + key;
    }
}
