package com.zoffcc.applications.trifa;

import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.preference.PreferenceManager;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import java.nio.ByteBuffer;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1c): what an import over the profile (HelperGeneric.import_toxsave_file_unsecure)
 * left of the chats that the save it brought does not have, outside the tables it wipes: the rows of g_opts kept by the
 * key of a chat, the stars, what the groups show a new member, the push previews, the channels of the chats, the
 * notifications and the files nothing names any more. Taken away at the start of toxcore that loads that save, before
 * anything reads those rows (TrifaToxService.tox_thread_start_fg), by the rule of the own key: with another own key
 * than the profile had before the import (ImportHold.KEY_BEFORE), all that is kept by the key of a contact or of a
 * group goes, with the records of contacts and groups that the profile kept under one key each (OTHER_KEY_ROWS), the
 * pins and the push previews; with the same key, or when the key before is not known, only that of the chats the save
 * does not have. The marks of Khandaq Community stay either way: each is under the start of its own key already
 * (KhandaqCommunity.markKey), and a person who left the Community is not in it again after an import there and back.
 * Since W8b the start wipes those tables, just before this (ImportSwap.atStart).
 * <p>
 * The rows of messages and files (Kind.MESSAGE) go either way, the import took every row they name; so do the
 * notifications of the main space, the copies of the files sent (unless a profile is set aside) and the files of the
 * chats in the encrypted store that no row names. Chats that do not read take nothing kept by a key (with another own
 * key, all of it goes all the same); a read of the rows or of a holder of files that fails takes none of them. Once per
 * import (ImportHold.SWEPT): a part that did not go stays, and what the session makes after it is never taken.
 */
final class ImportLeftovers
{
    private static final String TAG = "trifa.ImportLeftovers";

    /** The hexadecimal digits of a public key or of the id of a group or a conference. */
    private static final int KEY_LENGTH = 64;
    /** What set_g_opts_aside puts after the key of a row it sets aside. */
    private static final String ASIDE = "~kept-";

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
        /** The first 8 hexadecimal digits of the own public key, right after the prefix: these rows stay. */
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

    /**
     * The families of rows of g_opts kept by the key of a chat or of a message, by their writers (named beside each;
     * many keep their prefix private, so the words are written here, and the test finds each in its writer). A row
     * whose key after the prefix is not 64 hexadecimal digits (or the start of the own key, for OWN) is not of it.
     */
    static final List<Family> FAMILIES = Collections.unmodifiableList(Arrays.asList(
            // ChatDraftHelper
            contact("draft_f_"), contact("draft_reply_f_"), group("draft_g_"), group("draft_reply_g_"),
            // AutoDeleteBook
            contact("kqad_f_"), group("kqad_g_"),
            // HelperMessageDelete
            contact("kqdel_f_"),
            // HelperMessageSeen
            contact("kqseen_w_"), contact("kqseen_p_"), contact("kqseen_t_"),
            // KhandaqPushCapability
            contact("khandaq_pushcap_"),
            // HelperFileReoffer
            contact("kqdmsendstop_"),
            // ContactIds
            contact("kq_contact_id:"),
            // DirectTextRoute
            contact("kq_chunks_friend:"),
            // OnlineAsks
            contact("kq_online_ask_contact:"), group("kq_online_ask_member:"),
            // ReplyTargetTombstones
            contact("kq_reply_deleted:f:"), group("kq_reply_deleted:g:"),
            // GroupMessageTombstones
            group("kqngcdeleted_"),
            // HelperGroup
            group("kqngccancel_"), group("kqngcstop_"), group("kqngctap_"), group("kqngcasked_"),
            group("kqngcdeparted_"),
            // GroupOwnNames
            group("kqngcselfname_"),
            // NgcGroupFileTransfer
            group("kqngcsend_"), group("kqngcresume_"), group("kqngcwant_"),
            // NgcHskStore
            group("kqhsksec_"), group("kqhskpub_"), group("kqhskowner_"),
            // NgcHskDirectory
            group("kqhskdir_"),
            // NgcSignedHistory
            group("kqhistver_"),
            // GroupFileHashes
            group("kqngcsha_"),
            // GroupFileTails
            group("kqftail:"),
            // GroupPasswordJoin
            group("kq_group_password_join:"), group("kq_group_password_set:"),
            // LargeFileNotices
            group("kqnotice_"),
            // GroupContactExchange
            group("kq_group_contact_offer_to:"), group("kq_group_contact_waiting:"), group("kq_group_contact_claim:"),
            group("kq_group_contact_member:"), group("kq_group_contact_denied:"),
            // GroupInviteMembers
            group("kq_group_invite_member:"), group("kq_group_invited:"),
            // OwnSentLedger, OwnGroupKeys
            group("kqownsent_"), group("kqownslot_"), group("kqownmeta_"), group("kqownkeys_"),
            // KhandaqCommunity
            own("community.autoJoinDone:"), own("community.left:"), own("community.muted:"),
            own("community.soundRestored:"), own("community.hintSeen:"),
            // PushRows, GroupOutgoingCopy, GroupCaptionFields
            message("kqpr_"), message("kqngcprep_"), message("kqfcap:")));

    /**
     * The rows of g_opts under one key each that keep records of contacts and groups, by their writers: they go with
     * another own key only. Not the blocks (AirBlockList): a block protects the person whatever the profile.
     */
    static final List<String> OTHER_KEY_ROWS = Collections.unmodifiableList(Arrays.asList(
            // AirContactMarks, AirInviteStore, AirRequestStore
            "air_contact_marks", "air_group_invites", "air_incoming_requests", "air_accepted_requests",
            "air_answered_group_offers", "air_restored_contacts",
            // GroupHiddenMembers, WakeAddressBook, PushRoutes, RestoredGroupsHint
            "group_hidden_members", "wake_address_book", "push_route_friends", "kq_restored_groups_left",
            // HelperGroup
            "kqngcpendingleaves", "kqngcpendinginvites",
            // OwnSentLedger, GroupInviteMembers
            "kqowngroups", "kq_group_invite_member_groups", "kq_group_invited_groups"));

    private static Family contact(final String prefix)
    {
        return new Family(prefix, Kind.CONTACT);
    }

    private static Family group(final String prefix)
    {
        return new Family(prefix, Kind.GROUP);
    }

    private static Family own(final String prefix)
    {
        return new Family(prefix, Kind.OWN);
    }

    private static Family message(final String prefix)
    {
        return new Family(prefix, Kind.MESSAGE);
    }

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

    /**
     * The chats of the save as toxcore has them, read as the start loads them (load_and_add_all_friends and the loads
     * of the conferences and the groups), but each key from toxcore itself: the cache of the keys by friend number is
     * still the profile's before the import here. A number whose key does not read, or a list that does not while
     * toxcore counts chats in it, and none read.
     */
    static final Chats TOXCORE = new Chats()
    {
        @Override
        public String ownKey()
        {
            try
            {
                return MainActivity.get_my_toxid();
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public Collection<String> keys()
        {
            try
            {
                final List<String> keys = new ArrayList<>();
                final long[] friends = MainActivity.tox_self_get_friend_list();
                if (friends == null)
                {
                    return null;
                }
                for (final long friend : friends)
                {
                    final String key = MainActivity.tox_friend_get_public_key(friend);
                    if (!HelperFriend.is_friend_pubkey_answer(key))
                    {
                        return null;
                    }
                    keys.add(key);
                }
                final long[] conferences = MainActivity.tox_conference_get_chatlist();
                if (!ids(keys, conferences, MainActivity.tox_conference_get_chatlist_size(),
                         TRIFAGlobals.CONFERENCE_ID_LENGTH, true))
                {
                    return null;
                }
                final long[] groups = MainActivity.tox_group_get_grouplist();
                if (!ids(keys, groups, MainActivity.tox_group_get_number_groups(), TRIFAGlobals.GROUP_ID_LENGTH,
                         false))
                {
                    return null;
                }
                return keys;
            }
            catch (Throwable e)
            {
                Log.i(TAG, "chats:EE:" + e.getClass().getSimpleName());
                return null;
            }
        }

        /** The ids of the conferences or the groups {@code numbers} into {@code keys}; false when one does not read. */
        private boolean ids(final List<String> keys, @Nullable final long[] numbers, final long counted,
                            final int length, final boolean conference)
        {
            if (numbers == null)
            {
                return counted <= 0L;
            }
            final ByteBuffer buffer = ByteBuffer.allocateDirect(length * 2);
            for (final long number : numbers)
            {
                buffer.clear();
                final int read = conference ? MainActivity.tox_conference_get_id(number, buffer)
                                            : MainActivity.tox_group_get_chat_id(number, buffer);
                if (read != 0)
                {
                    return false;
                }
                final byte[] id = new byte[length];
                buffer.get(id, 0, length);
                keys.add(HelperGeneric.bytes_to_hex(id));
            }
            return true;
        }
    };

    /** The encrypted store of the open profile; a unit test puts one in memory. */
    @VisibleForTesting
    @NonNull
    static volatile Store store = new Store()
    {
        @Override
        public String[] list(@NonNull final String folder)
        {
            try
            {
                return new info.guardianproject.iocipher.File(folder).list();
            }
            catch (Throwable e)
            {
                return null;
            }
        }

        @Override
        public boolean isFolder(@NonNull final String path)
        {
            try
            {
                return new info.guardianproject.iocipher.File(path).isDirectory();
            }
            catch (Throwable e)
            {
                return false;
            }
        }

        @Override
        public boolean delete(@NonNull final String path)
        {
            try
            {
                return new info.guardianproject.iocipher.File(path).delete();
            }
            catch (Throwable e)
            {
                return false;
            }
        }
    };

    /**
     * At the start of toxcore, before anything reads the rows: what an import left, once for it. Each part on its own,
     * so that one that fails leaves the others to go; the mark that the rule ran is written whatever stayed.
     */
    static void atStart(@NonNull final Context context, @NonNull final Chats chats)
    {
        // An import goes into the main space only (ToxProfileImportHelper).
        if (Spaces.secondLive())
        {
            return;
        }
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (!ImportHold.holds(prefs) || swept(prefs))
        {
            return;
        }
        final String before = key(text(prefs, ImportHold.KEY_BEFORE));
        final String own = key(chats.ownKey());
        final boolean another = (before != null) && (own != null) && !before.equals(own);
        final Set<String> present = present(own, chats.keys());
        Log.i(TAG, "atStart: " + (another ? "another own key" : "the same own key, or one not known") + "; the chats "
                   + ((present == null) ? "do not read" : "read"));
        final boolean[] read = {false};
        part("rows", () -> read[0] = rows(another, present));
        if (read[0])
        {
            part("caches", () -> forgetCaches(another));
        }
        part("stars", () -> stars(context, another, present));
        part("new member history", () -> newMemberHistory(context, another, present));
        part("push previews", () -> pushPreviews(context, another, present));
        part("channels", () -> channels(context, another, present));
        part("notifications", () -> SpaceNotifications.removeMainSpace(context));
        part("files sent", () -> {
            if (!KeptProfiles.any(context))
            {
                DbSecretKeyStorage.deleteOutgoingCopies(context);
            }
        });
        part("files of the chats", () -> files(store, present));
        if (!prefs.edit().putBoolean(ImportHold.SWEPT, true).commit())
        {
            Log.w(TAG, "atStart: the mark that the rule ran was not written");
        }
    }

    // ---- the rule ----

    /** The rows of g_opts that go: those of the families, and with another own key the records too. False: unread. */
    private static boolean rows(final boolean another, @Nullable final Set<String> present)
    {
        final List<TRIFADatabaseGlobalsNew> all;
        try
        {
            all = HelperGeneric.read_g_opts_like("%");
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            Log.i(TAG, "rows: they do not read, every one stays");
            return false;
        }
        int gone = 0;
        for (final TRIFADatabaseGlobalsNew row : all)
        {
            if ((row != null) && (row.key != null) && goes(row.key, another, present))
            {
                HelperGeneric.del_g_opts(row.key);
                gone++;
            }
        }
        Log.i(TAG, "rows: " + gone + " of " + all.size() + " went");
        return true;
    }

    /** Whether the row of g_opts under {@code key} goes; a copy set aside (set_g_opts_aside) as its row. */
    private static boolean goes(@NonNull final String key, final boolean another, @Nullable final Set<String> present)
    {
        final int aside = key.indexOf(ASIDE);
        final String row = (aside < 0) ? key : key.substring(0, aside);
        if (another && OTHER_KEY_ROWS.contains(row))
        {
            return true;
        }
        for (final Family family : FAMILIES)
        {
            if (!row.startsWith(family.prefix))
            {
                continue;
            }
            if (family.kind == Kind.MESSAGE)
            {
                return true;
            }
            if (family.kind == Kind.OWN)
            {
                return false;
            }
            final String chat = chatAt(row, family.prefix.length());
            if (chat != null)
            {
                return another || ((present != null) && !present.contains(chat));
            }
        }
        return false;
    }

    /** The 64 hexadecimal digits at {@code from} in capitals, when no other one follows them; else null. */
    @Nullable
    private static String chatAt(@NonNull final String row, final int from)
    {
        final int end = from + KEY_LENGTH;
        if ((row.length() < end) || ((row.length() > end) && (Character.digit(row.charAt(end), 16) >= 0)))
        {
            return null;
        }
        for (int i = from; i < end; i++)
        {
            if (Character.digit(row.charAt(i), 16) < 0)
            {
                return null;
            }
        }
        return row.substring(from, end).toUpperCase(Locale.ROOT);
    }

    /**
     * The caches of the rows the start does not read again forget what they held, once the rows went, so that nothing
     * writes them back; the word of the friends on the routes of wakes with another own key only, whose row stays with
     * the same.
     */
    private static void forgetCaches(final boolean another)
    {
        ChatDraftHelper.forget_all_read();
        AirContactMarks.forgetRead();
        AirInviteStore.forgetRead();
        AirRequestStore.forgetRead();
        GroupHiddenMembers.forgetRead();
        GroupPasswordJoin.forgetRead();
        HelperGroup.forget_group_rows_read();
        NgcGroupFileTransfer.forgetRead();
        HelperMessageSeen.forgetRead();
        LargeFileNotices.forgetRead();
        if (another)
        {
            PushRoutes.forgetRead();
        }
    }

    /** The stars of the chats not brought; with another own key all of them and the pins (Saved stays as chosen). */
    private static void stars(@NonNull final Context context, final boolean another,
                              @Nullable final Set<String> present)
    {
        final SharedPreferences pins = ChatPins.prefs(context);
        if (another)
        {
            pins.edit().remove(ChatFavoritesHelper.PREFS_KEY).remove(ChatPins.PINNED).commit();
            return;
        }
        // The pins of the chats not brought the list of chats takes when it is built (ChatPins.retain).
        final Set<String> stars = (present == null) ? null : pins.getStringSet(ChatFavoritesHelper.PREFS_KEY, null);
        if (stars == null)
        {
            return;
        }
        final Set<String> kept = new HashSet<>();
        for (final String star : stars)
        {
            final int colon = (star == null) ? -1 : star.indexOf(':');
            if ((star != null) && ((colon < 0) || present.contains(star.substring(colon + 1).toUpperCase(Locale.ROOT))))
            {
                kept.add(star);
            }
        }
        if (kept.size() != stars.size())
        {
            pins.edit().putStringSet(ChatFavoritesHelper.PREFS_KEY, kept).commit();
        }
    }

    /** What the groups not brought show a new member; with another own key all of it. */
    private static void newMemberHistory(@NonNull final Context context, final boolean another,
                                         @Nullable final Set<String> present)
    {
        final SharedPreferences history = NewMemberHistoryStore.prefs(context);
        if (another)
        {
            NewMemberHistoryStore.forgetAll(history);
            return;
        }
        if (present == null)
        {
            return;
        }
        for (final String group : NewMemberHistoryStore.groups(history))
        {
            if (!present.contains(group.toUpperCase(Locale.ROOT)))
            {
                NewMemberHistoryStore.forget(history, group);
            }
        }
    }

    /**
     * The keys of the push previews and what comes with them of the contacts not brought; with another own key all of
     * them, the master key too. The copy of the mutes follows the database again.
     */
    private static void pushPreviews(@NonNull final Context context, final boolean another,
                                     @Nullable final Set<String> present)
    {
        if (another)
        {
            PushPreviewStore.wipeAll(context);
        }
        else if (present != null)
        {
            final Set<String> friends = new HashSet<>();
            for (final String name : new String[]{PushPreviewStore.PREFS_PEERS, PushPreviewStore.PREFS_PRESENCE,
                                                  PushPreviewStore.PREFS_WAKE})
            {
                friends.addAll(context.getSharedPreferences(name, Context.MODE_PRIVATE).getAll().keySet());
            }
            friends.addAll(context.getSharedPreferences(PushPreviewStore.PREFS_ALLOWED, Context.MODE_PRIVATE)
                                  .getStringSet(PushPreviewStore.KEY_ALLOWED, Collections.<String>emptySet()));
            for (final PushRows.Kept kept : PushRows.kept(
                    context.getSharedPreferences(PushRows.PREFS, Context.MODE_PRIVATE)))
            {
                friends.add(kept.sender);
            }
            for (final String friend : friends)
            {
                final String key = key(friend);
                if ((key != null) && !present.contains(key))
                {
                    PushPreviewStore.forgetFriend(context, key);
                }
            }
        }
        PushPreviewPeers.refreshMutedChats();
    }

    /** The channels of the chats not brought; with another own key those of every chat. The app's stay. */
    private static void channels(@NonNull final Context context, final boolean another,
                                 @Nullable final Set<String> present)
    {
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (another)
        {
            SoundChannels.chatsGone(nm);
        }
        else
        {
            SoundChannels.chatsGone(nm, present);
        }
    }

    // ---- the files of the chats ----

    /**
     * The files of the chats (TRIFAGlobals.VFS_FILE_DIR) that no row names; the folder of a chat the save does not
     * have once nothing is left in it, never one while the chats do not read. Each delete asks the gate of that folder
     * (DeleteGuard.allowsInChatFiles). Nothing goes while a row that names files does not read.
     */
    private static void files(@NonNull final Store store, @Nullable final Set<String> present)
    {
        final Set<String> held = held();
        if (held == null)
        {
            Log.i(TAG, "files: a row that names files does not read, every file stays");
            return;
        }
        final String root = clean(TRIFAGlobals.VFS_PREFIX + TRIFAGlobals.VFS_FILE_DIR);
        final String[] names = store.list(root);
        if (names == null)
        {
            return;
        }
        final int[] gone = {0, 0};
        for (final String name : names)
        {
            if (TextUtils.isEmpty(name))
            {
                continue;
            }
            final String path = root + "/" + name;
            if (store.isFolder(path))
            {
                final boolean absent = (present != null) && !present.contains(name.toUpperCase(Locale.ROOT));
                empty(store, path, held, absent, gone);
                if (absent)
                {
                    deleteFolder(store, path, gone);
                }
            }
            else
            {
                deleteFile(store, path, held, gone);
            }
        }
        Log.i(TAG, "files: " + gone[0] + " files and " + gone[1] + " folders went");
    }

    /** What no row names in {@code folder} goes; with {@code folders} the folders in it too, once empty. */
    private static void empty(@NonNull final Store store, @NonNull final String folder, @NonNull final Set<String> held,
                              final boolean folders, @NonNull final int[] gone)
    {
        final String[] names = store.list(folder);
        if (names == null)
        {
            return;
        }
        for (final String name : names)
        {
            if (TextUtils.isEmpty(name))
            {
                continue;
            }
            final String path = folder + "/" + name;
            if (store.isFolder(path))
            {
                empty(store, path, held, folders, gone);
                if (folders)
                {
                    deleteFolder(store, path, gone);
                }
            }
            else
            {
                deleteFile(store, path, held, gone);
            }
        }
    }

    private static void deleteFile(@NonNull final Store store, @NonNull final String path,
                                   @NonNull final Set<String> held, @NonNull final int[] gone)
    {
        // A map of the parts of a file (.rxmap) is the file's.
        final String named = path.endsWith(".rxmap") ? path.substring(0, path.length() - ".rxmap".length()) : path;
        if (!held.contains(path) && !held.contains(named) && DeleteGuard.allowsInChatFiles(path) && store.delete(path))
        {
            gone[0]++;
        }
    }

    private static void deleteFolder(@NonNull final Store store, @NonNull final String path, @NonNull final int[] gone)
    {
        final String[] left = store.list(path);
        if ((left != null) && (left.length == 0) && DeleteGuard.allowsInChatFiles(path) && store.delete(path))
        {
            gone[1]++;
        }
    }

    /**
     * Every file of the encrypted store a row names: the photo of a contact, the file of a message, of a message of a
     * group and of a file row; null when one of those does not read.
     */
    @Nullable
    private static Set<String> held()
    {
        final OrmaDatabase db = TrifaToxService.orma;
        if (db == null)
        {
            return null;
        }
        final Set<String> held = new HashSet<>();
        try
        {
            for (final FriendList f : db.selectFromFriendList().toListOrFail())
            {
                hold(held, f.avatar_pathname, f.avatar_filename);
            }
            for (final Message m : db.selectFromMessage().toListOrFail())
            {
                hold(held, m.filename_fullpath, null);
            }
            for (final GroupMessage g : db.selectFromGroupMessage().toListOrFail())
            {
                hold(held, g.filename_fullpath, null);
                hold(held, g.path_name, g.file_name);
            }
            for (final FileDB f : db.selectFromFileDB().toListOrFail())
            {
                hold(held, f.path_name, f.file_name);
            }
        }
        catch (SQLException | RuntimeException e)
        {
            Log.i(TAG, "files:EE:" + e.getClass().getSimpleName());
            return null;
        }
        return held;
    }

    /** The path a row names: {@code path}, or {@code folder} and {@code name} when it gives a name too. */
    private static void hold(@NonNull final Set<String> held, @Nullable final String path, @Nullable final String name)
    {
        if (TextUtils.isEmpty(path) || ((name != null) && name.isEmpty()))
        {
            return;
        }
        held.add(clean((name == null) ? path : path + "/" + name));
    }

    /** A path with one '/' between its parts and none at its end. */
    @NonNull
    private static String clean(@NonNull final String path)
    {
        final String one = path.replaceAll("/+", "/");
        return ((one.length() > 1) && one.endsWith("/")) ? one.substring(0, one.length() - 1) : one;
    }

    // ---- inside ----

    /** Whether the rule ran for the import that holds; a mark that does not read says it did. */
    private static boolean swept(@NonNull final SharedPreferences prefs)
    {
        try
        {
            return prefs.getBoolean(ImportHold.SWEPT, false);
        }
        catch (ClassCastException e)
        {
            return true;
        }
    }

    @Nullable
    private static String text(@NonNull final SharedPreferences prefs, @NonNull final String key)
    {
        try
        {
            return prefs.getString(key, null);
        }
        catch (ClassCastException e)
        {
            return null;
        }
    }

    /** The public key a text starts with, 64 hexadecimal digits in capitals; null for anything else. */
    @Nullable
    private static String key(@Nullable final String text)
    {
        if ((text == null) || (text.length() < KEY_LENGTH))
        {
            return null;
        }
        for (int i = 0; i < KEY_LENGTH; i++)
        {
            if (Character.digit(text.charAt(i), 16) < 0)
            {
                return null;
            }
        }
        return text.substring(0, KEY_LENGTH).toUpperCase(Locale.ROOT);
    }

    /** The keys of the chats in capitals, the own key among them; null when the chats do not read. */
    @Nullable
    private static Set<String> present(@Nullable final String own, @Nullable final Collection<String> keys)
    {
        if (keys == null)
        {
            return null;
        }
        final Set<String> present = new HashSet<>();
        for (final String key : keys)
        {
            if (key != null)
            {
                present.add(key.toUpperCase(Locale.ROOT));
            }
        }
        if (own != null)
        {
            present.add(own);
        }
        return present;
    }

    private static void part(@NonNull final String name, @NonNull final Runnable part)
    {
        try
        {
            part.run();
        }
        catch (RuntimeException e)
        {
            Log.w(TAG, name + ":EE:" + e.getClass().getSimpleName());
        }
    }
}
