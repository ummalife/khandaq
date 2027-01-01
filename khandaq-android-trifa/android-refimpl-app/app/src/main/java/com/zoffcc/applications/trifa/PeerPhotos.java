package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import java.util.function.LongSupplier;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (ANR, 16.12.2026): the photos of people's rows and headers, looked up off the main thread.
 * <p>
 * Play: "Input dispatching timed out" in ConferenceCustomDrawerPeerItem.bindView. The photo of a row was looked up on
 * the main thread at every bind: the person's friend row (your own photo's name in g_opts) and a stat of the photo in
 * the encrypted store (IOCipher), so a long write that held the database's lock, or a slow store, froze the screen.
 * The same lookup drew the friend and group lists, the chat's header, a profile, the members of a group's bubbles and
 * your own avatar of the older chats (ChatBubbleUiHelper.fill_peer_avatar, fill_own_avatar_icon), and a conference's
 * members' drawer (fill_drawer_peer_icon).
 * <p>
 * A row shows its tile at once, as before, and the photo found for it before over the tile; the photo is looked up
 * here, one at a time, and goes over the tile only while the view is still bound to the same row, so a recycled view
 * never shows the photo of another person.
 */
final class PeerPhotos
{
    private static final String TAG = "PeerPhotos";

    /** How a kind of row looks its photo up and signs it for Glide's cache, as it did on the main thread before. */
    enum Kind
    {
        /** A member of a conference's drawer: "_drawer_avatar_" + their file + "_" + its update, at every bind. */
        DRAWER("_drawer_avatar_", 0L),
        /** Your own row of that drawer: your photo, with no signature, looked up at every bind. */
        DRAWER_OWN(null, 0L),
        /**
         * A person in the lists, the chat's header, a profile and a group's bubbles: "_avatar_" + their file + "_" +
         * its update. A scroll binds the same rows again and again: a person is looked up once in 3 s at most, as the
         * main thread did before (resolve_avatar_meta).
         */
        PEER("_avatar_", 3_000L),
        /**
         * Your own avatar of the older chats and the profile: your photo, signed by its name, size and time, so a new
         * photo under the same name shows. Looked up at every bind, as before: a photo you set shows at once.
         */
        OWN(null, 0L),
        /**
         * KHANDAQ (task 60): your own tile among the members' (the faces of a reaction, the list of who reacted): your
         * photo as Air's own tile signs it (ProfileTabAvatarHelper.OwnPhoto, by its content), so a read of the file,
         * which moves its time, is no new photo. A scroll binds the same chips again and again: looked up once in 3 s
         * at most, as a person is; a photo you set or removed shows at a bind after that.
         */
        YOU(null, 3_000L);

        /** The signature's start of a friend's photo; null for your own. */
        @Nullable
        final String prefix;
        /** How long an answer stands before a bind looks the photo up again; 0: at every bind. */
        final long freshMs;

        Kind(@Nullable final String prefix, final long freshMs)
        {
            this.prefix = prefix;
            this.freshMs = freshMs;
        }

        boolean own()
        {
            return prefix == null;
        }
    }

    /** What a row shows over its tile: the photo's file in the encrypted store, and its version for Glide's cache. */
    static final class Photo
    {
        final String path;
        /** Null for your own photo of the drawer, which Glide always loaded without one. */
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

        /** The time this file in the encrypted store was written last. */
        long modified(String path);

        /** KHANDAQ (task 60): your photo as Air's own tile shows it; null without one. */
        @Nullable
        default ProfileTabAvatarHelper.OwnPhoto you()
        {
            return ProfileTabAvatarHelper.ownPhoto();
        }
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

        @Override
        public long modified(final String path)
        {
            return new info.guardianproject.iocipher.File(path).lastModified();
        }
    };

    /** Looks the photos up, one at a time. A test runs it when it wants. */
    static volatile Executor READER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "kq-peer-photos");
        thread.setDaemon(true);
        return thread;
    });

    /** Where a photo found goes over its row: the main thread. A test sees it at once. */
    static volatile Executor MAIN = command -> new Handler(Looper.getMainLooper()).post(command);

    /** The clock of an answer's age (Kind.freshMs). A test moves it. */
    static volatile LongSupplier CLOCK = SystemClock::elapsedRealtime;

    /** The answer of the last lookup of a row, and when it came. */
    private static final class Known
    {
        @Nullable
        final Photo photo;
        final long at;

        Known(@Nullable final Photo photo, final long at)
        {
            this.photo = photo;
            this.at = at;
        }
    }

    /** (kind, key) -> the answer of its last lookup. */
    private static final Map<String, Known> KNOWN = new ConcurrentHashMap<>();

    private PeerPhotos()
    {
    }

    /** The photo the last lookup of this row found; null when none was found, or none was made yet. */
    @Nullable
    static Photo known(final Kind kind, final String key)
    {
        final Known known = KNOWN.get(knownKey(kind, key));
        return known == null ? null : known.photo;
    }

    /** Another profile: no photo found is theirs. */
    static void forgetAll()
    {
        KNOWN.clear();
    }

    /** The view is bound to another row, or to one with nothing to look up: an answer on its way is not for it. */
    static void forget(final ImageView view)
    {
        view.setTag(R.id.peer_photo_ask, null);
    }

    /**
     * Looks up off the main thread the photo of the row this view is bound to now, unless the last answer for that
     * row is fresh (Kind.freshMs): then the row already shows it ({@code shown}). When the photo found is not the one
     * the row shows ({@code shown}, null for the tile alone), {@code show} hears it on the main thread (null: no photo
     * any more), unless the view was bound again since. Main thread.
     */
    static void send(final ImageView view, final Kind kind, final String key, @Nullable final Photo shown,
                     final Consumer<Photo> show)
    {
        final Object ask = new Object();
        view.setTag(R.id.peer_photo_ask, ask);
        final String knownKey = knownKey(kind, key);
        final Known before = KNOWN.get(knownKey);
        if (before != null && Objects.equals(before.photo, shown) && CLOCK.getAsLong() - before.at < kind.freshMs)
        {
            return;
        }
        try
        {
            READER.execute(() -> {
                final Photo found = read(kind, key);
                KNOWN.put(knownKey, new Known(found, CLOCK.getAsLong()));
                if (Objects.equals(found, shown))
                {
                    return;
                }
                MAIN.execute(() -> {
                    if (view.getTag(R.id.peer_photo_ask) == ask)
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
     * The photo of a row, as the main thread looked it up before: your own (its name in g_opts), or the friend's of
     * this key, and only while its file in the store is not empty. Reads the database and the store: off the main
     * thread only. Null: the tile alone.
     */
    @Nullable
    static Photo read(final Kind kind, final String key)
    {
        try
        {
            final Source source = SOURCE;
            if (kind == Kind.YOU)
            {
                final ProfileTabAvatarHelper.OwnPhoto you = source.you();
                return you == null ? null : new Photo(you.path, you.signature);
            }
            if (kind.own())
            {
                final String path = source.ownPhoto();
                if (path == null)
                {
                    return null;
                }
                final long size = source.size(path);
                if (size <= 0)
                {
                    return null;
                }
                // KHANDAQ: own avatar path is constant; the cache is keyed on its size and time, so a new photo shows.
                return new Photo(path, kind == Kind.OWN ? path + "_" + size + "_" + source.modified(path) : null);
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
            return new Photo(path, kind.prefix + path + "_" + friend.avatar_update_timestamp);
        }
        catch (Exception e)
        {
            Log.i(TAG, "read:EE:" + e.getMessage());
            return null;
        }
    }

    private static String knownKey(final Kind kind, final String key)
    {
        return kind.own() ? kind.name() : kind.name() + ":" + key;
    }
}
