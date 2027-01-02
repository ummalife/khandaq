package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.json.JSONArray;
import org.json.JSONObject;
import org.khandaq.messenger.BuildConfig;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4 and 10.1): what Android holds of the open profile, as BackupExport lays it
 * out: the Tox save, the block list, the person's own picture, the look and the per-chat map, every chat with a person
 * or a group and Saved Messages, their lines as the contract writes them, and the files on this device by where they
 * are (the encrypted media store for what came, the copies under outgoing for what was sent and for Saved Messages).
 * A "/me" line is a text whose row kept the action type (ToxVars.TOX_MESSAGE_TYPE.kept); Android holds no note on a
 * contact, so that key is never written.
 */
final class AndroidBackupSource implements BackupExport.Source
{
    private static final String SAVED = FavoritesChatHelper.CHAT_ID;
    /** The rows of a chat read at once: a long history is never held whole. */
    static final int PAGE = 500;
    private final Context context;
    private final long now = System.currentTimeMillis();

    AndroidBackupSource(final Context context)
    {
        this.context = context.getApplicationContext();
    }

    @Override
    public String client()
    {
        return "android";
    }

    @Override
    public String app()
    {
        return BuildConfig.VERSION_NAME;
    }

    /** Android's profile has no name of its own beside the Tox name (section 4.1). */
    @Override
    public String name()
    {
        return "";
    }

    @Override
    public long made()
    {
        return now;
    }

    /** Where the laid out chats wait, sealed (BackupSpill); what a backup cut short left there goes first. */
    @Override
    public File spillFolder()
    {
        final File folder = new File(context.getCacheDir(), "backup-spill");
        BackupSpill.sweep(folder, now);
        return folder;
    }

    /** The live save (tox_get_savedata), through a file of the cache that is gone before this returns. */
    @Override
    public byte[] identity() throws IOException
    {
        final File plain = new File(context.getCacheDir(), "backup_identity.tmp");
        try
        {
            MainActivity.export_savedata_file_unsecure("_", plain.getAbsolutePath());
            final byte[] save = Files.readAllBytes(plain.toPath());
            if (!ProfileRestore.isToxSave(save))
            {
                throw new IOException("identity");
            }
            return save;
        }
        finally
        {
            //noinspection ResultOfMethodCallIgnored
            plain.delete();
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the default auto-delete timer of new chats. KHANDAQ
     * (docs/KEEP-HISTORY.md, SYS-08): one that does not read fails the backup, as every read of the settings below.
     */
    @Override
    public long autoDeleteDefault()
    {
        return AutoDeleteFriend.defaultPeriodOrFail();
    }

    /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community, in this profile. */
    @Override
    public boolean communityHintSeen()
    {
        try
        {
            return CommunityAutoJoin.hintSeenOrFail();
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new IllegalStateException("the mark of Got it did not read", e);
        }
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9): who sees that the person is online, once it was changed.
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): read again now; no backup says it was never changed while it does not
     * read.
     */
    @Override
    public OnlineSeenBy onlineSeenBy()
    {
        try
        {
            return OnlineAsks.toldOrFail();
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new IllegalStateException("who sees the person online did not read", e);
        }
    }

    @Override
    public List<String> blocked()
    {
        final List<AirBlockList.Entry> entries;
        try
        {
            entries = AirBlockList.snapshotOrFail();
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new IllegalStateException("the blocked keys did not read", e);
        }
        final List<String> keys = new ArrayList<>();
        for (final AirBlockList.Entry entry : entries)
        {
            final String key = upperKey(entry.publicKey);
            if (key != null && !keys.contains(key))
            {
                keys.add(key);
            }
        }
        return keys;
    }

    /** The person's own picture: a JPEG in the media store (ProfileContentFragment.save_own_avatar). */
    @Override
    public byte[] avatar() throws IOException
    {
        final String path = HelperGeneric.get_g_opts("VFS_OWN_AVATAR_FNAME");
        if (TextUtils.isEmpty(path))
        {
            return null;
        }
        try (InputStream in = openStored(path))
        {
            return in == null ? null : readAll(in, BackupContent.AVATAR_MAX + 1);
        }
    }

    @Override
    public byte[] look(final boolean withPhotos) throws IOException
    {
        return AirAppearanceExchange.fileOfProfile(withPhotos);
    }

    /** The per-chat map of the appearance document, by the chat's key in upper case (KqBackground). */
    @Override
    public Map<String, Object> chatLooks()
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        final JSONObject document = ProfileAppearance.documentJson();
        final JSONObject chats = document == null ? null : document.optJSONObject("chats");
        if (chats == null)
        {
            return out;
        }
        final List<String> keys = new ArrayList<>();
        for (final java.util.Iterator<String> it = chats.keys(); it.hasNext(); )
        {
            keys.add(it.next());
        }
        Collections.sort(keys);
        for (final String key : keys)
        {
            final String upper = upperKey(key);
            final Object entry = chats.opt(key);
            if (upper != null && entry instanceof JSONObject)
            {
                try
                {
                    out.put(upper, KqExchange.parseJson(entry.toString().getBytes(StandardCharsets.UTF_8),
                                                        BackupContent.JSON_DEPTH_MAX));
                }
                catch (KqExchange.Refused ignored)
                {
                    // an entry that does not read again is none
                }
            }
        }
        return out;
    }

    @Override
    public byte[] chatPicture(final String key) throws IOException
    {
        final KqBackground.Background background = ProfileAppearance.chatBackground(key).background;
        if (!KqBackground.PHOTO.equals(background.kind))
        {
            return null;
        }
        final File photo = ProfileAppearance.photoFile(background.photo);
        return photo == null || !photo.isFile() ? null : Files.readAllBytes(photo.toPath());
    }

    // ---- chats ----

    @Override
    public List<BackupExport.Chat> chats()
    {
        final List<BackupExport.Chat> chats = new ArrayList<>();
        final SharedPreferences pins = context.getSharedPreferences(ChatPins.PREFS_NAME, Context.MODE_PRIVATE);
        final List<String> pinned = ChatPins.pinned(pins);
        final Set<String> seen = new HashSet<>();
        for (final FriendList friend : orma.selectFromFriendList().toList())
        {
            final String key = upperKey(friend.tox_public_key_string);
            if (key == null || friend.is_relay || !seen.add(key))
            {
                continue;
            }
            chats.add(new Person(friend, key, pinned));
        }
        for (final GroupDB group : orma.selectFromGroupDB().toList())
        {
            final String key = upperKey(group.group_identifier);
            if (key == null || !seen.add(key))
            {
                continue;
            }
            chats.add(new Group(group, key, pinned));
        }
        if (orma.selectFromMessage().tox_friendpubkeyEq(SAVED).count() > 0
            || !TextUtils.isEmpty(draftOf(SAVED)))
        {
            chats.add(new Saved(ChatPins.savedPinned(pins)));
        }
        return chats;
    }

    private final class Person implements BackupExport.Chat
    {
        private final FriendList friend;
        private final String key;
        private final List<String> pinned;

        Person(final FriendList friend, final String key, final List<String> pinned)
        {
            this.friend = friend;
            this.key = key;
            this.pinned = pinned;
        }

        @Override
        public Map<String, Object> header()
        {
            final Map<String, Object> h = new LinkedHashMap<>();
            h.put("chat", "person");
            h.put("key", key);
            putText(h, "alias", friend.alias_name, BackupContent.NAME_MAX);
            final long verified;
            try
            {
                verified = AirContactMarks.verifiedMsOrFail(key);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                throw new IllegalStateException("the marks of verified keys did not read", e);
            }
            if (verified > 0)
            {
                h.put("verified", verified);
            }
            putMuted(h, friend.muted_until);
            putText(h, "sound", friend.chat_sound, BackupContent.SOUND_MAX);
            final String listKey = ChatFavoritesHelper.friendKey(friend.tox_public_key_string);
            if (pinned.contains(listKey))
            {
                h.put("pinned", true);
            }
            if (ChatFavoritesHelper.isFavorite(context, listKey))
            {
                h.put("favourite", true);
            }
            putText(h, "draft", draftOf(friend.tox_public_key_string), BackupContent.TEXT_MAX);
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the timer of the chat, with the changes kept for it.
            final List<Object> autoDelete = AutoDeleteBook.toBackup(AutoDeleteFriend.heldOrFail(key), key);
            if (autoDelete != null)
            {
                h.put("autoDelete", autoDelete);
            }
            return h;
        }

        @Override
        public void lines(final BackupExport.LineSink sink) throws IOException
        {
            personLines(friend.tox_public_key_string, key, false, sink);
        }
    }

    private final class Saved implements BackupExport.Chat
    {
        private final boolean pinned;

        Saved(final boolean pinned)
        {
            this.pinned = pinned;
        }

        @Override
        public Map<String, Object> header()
        {
            final Map<String, Object> h = new LinkedHashMap<>();
            h.put("chat", "saved");
            if (pinned)
            {
                h.put("pinned", true);
            }
            putText(h, "draft", draftOf(SAVED), BackupContent.TEXT_MAX);
            return h;
        }

        @Override
        public void lines(final BackupExport.LineSink sink) throws IOException
        {
            personLines(SAVED, null, true, sink);
        }
    }

    /** The lines of a chat with a person or of Saved Messages, in the order of their time, a page at a time. */
    private void personLines(final String chatId, final String key, final boolean saved,
                             final BackupExport.LineSink sink) throws IOException
    {
        final Set<Long> pins = new HashSet<>(MessagePins.pinnedIds(MessagePins.prefs(context),
                                                                    MessagePins.directKey(chatId)));
        Message previous = null;
        long last = 0;
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): a backup never holds a message that has ended when it is written.
        final long now = System.currentTimeMillis();
        for (int offset = 0; ; offset += PAGE)
        {
            final List<Message> rows = orma.selectFromMessage().tox_friendpubkeyEq(chatId).orderBySent_timestampAsc()
                                           .orderByIdAsc().limit(PAGE, offset).toList();
            for (final Message m : rows)
            {
                final long t = Math.max(last, Math.max(0, m.sent_timestamp));
                final boolean ours = m.direction == 1;
                final Map<String, Object> line = new LinkedHashMap<>();
                line.put("t", t);
                line.put("from", ours || saved ? "me" : key);
                BackupExport.FileBytes bytes = null;
                // KHANDAQ (task 31): a service line of the timer is no message of the backup (PROFILE-BACKUP.md 5).
                if (AutoDeleteFriend.isLine(m))
                {
                    continue;
                }
                // KHANDAQ (task 57): nor a row from a push, which waits for its message (PUSH_PREVIEWS.md).
                if (PushRows.isPushRow(m))
                {
                    continue;
                }
                final long expires = saved ? 0L : AutoDeleteFriend.expiresOf(m);
                if (!AutoDelete.keeps(expires, now))
                {
                    continue;
                }
                if (expires > 0)
                {
                    line.put("expires", expires);
                }
                if (!saved && HelperMessageEdit.isLocalCallLogRow(m))
                {
                    final HelperCall.StoredCall call = HelperCall.storedCall(context, m);
                    if (call == null)
                    {
                        continue;
                    }
                    line.put("from", HelperCall.weCalled(m) ? "me" : key);
                    final Map<String, Object> c = new LinkedHashMap<>();
                    c.put("seconds", call.kind == HelperCall.StoredCall.ANSWERED ? seconds(call.length) : 0L);
                    c.put("answered", call.kind == HelperCall.StoredCall.ANSWERED);
                    line.put("call", c);
                }
                else if (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
                {
                    final FileDB fileRow = m.filedb_id >= 0 ? first(orma.selectFromFileDB().idEq(m.filedb_id).toList())
                                                            : null;
                    final String name = fileName(fileRow != null ? fileRow.file_name : null, m.filename_fullpath);
                    if (name == null)
                    {
                        continue;
                    }
                    final Map<String, Object> f = new LinkedHashMap<>();
                    f.put("name", name);
                    f.put("size", Math.max(0L, fileRow != null ? fileRow.filesize : 0L));
                    f.put("id", fileId(m.ft_id_anchor_hex, chatId, t, name));
                    line.put("file", f);
                    if (!saved && ours)
                    {
                        line.put("state", m.state == ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL.value
                                          ? "delivered" : "sent");
                    }
                    putText(line, "reply", m.reply_header, BackupContent.TEXT_MAX);
                    if (pins.contains(m.id))
                    {
                        line.put("pinned", true);
                    }
                    putReactions(line, m.reactions, key);
                    bytes = storedFile(m.filename_fullpath);
                }
                else
                {
                    if (!BackupContent.text(m.text, BackupContent.TEXT_MAX, false))
                    {
                        continue;
                    }
                    line.put("text", m.text);
                    if (!saved && ours)
                    {
                        line.put("state", textState(m));
                    }
                    if (!saved && m.msg_idv3_hash != null
                        && BackupContent.isKey(m.msg_idv3_hash.toUpperCase(Locale.ROOT)))
                    {
                        line.put("v3", m.msg_idv3_hash.toUpperCase(Locale.ROOT));
                    }
                    if (m.edited && m.edited_timestamp > 0)
                    {
                        line.put("edited", m.edited_timestamp * 1000L);
                    }
                    if (previous != null
                        && previous.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                        && ChatCaptionHelper.is_caption_pair(previous, m))
                    {
                        line.put("caption", true);
                    }
                    if (ToxVars.TOX_MESSAGE_TYPE.isAction(m.TOX_MESSAGE_TYPE))
                    {
                        line.put("action", true);
                    }
                    if (pins.contains(m.id))
                    {
                        line.put("pinned", true);
                    }
                    putReactions(line, m.reactions, key);
                }
                previous = m;
                last = t;
                sink.line(new BackupExport.Line(line, bytes));
            }
            if (rows.size() < PAGE)
            {
                return;
            }
        }
    }

    /** unsent, sent, delivered or read: the marks the conversation shows (AirRepository). */
    private static String textState(final Message m)
    {
        if (m.message_id <= -1 || MessageDeliveryRetryHelper.isDirectFailed(m))
        {
            return "unsent";
        }
        if (!m.read)
        {
            return "sent";
        }
        return HelperMessageSeen.coveredBySeen(m) ? "read" : "delivered";
    }

    private final class Group implements BackupExport.Chat
    {
        private final GroupDB group;
        private final String key;
        private final List<String> pinned;

        Group(final GroupDB group, final String key, final List<String> pinned)
        {
            this.group = group;
            this.key = key;
            this.pinned = pinned;
        }

        @Override
        public Map<String, Object> header()
        {
            final String gid = group.group_identifier;
            final Map<String, Object> h = new LinkedHashMap<>();
            h.put("chat", "group");
            h.put("key", key);
            h.put("name", group.name == null ? "" : truncate(group.name, BackupContent.NAME_MAX));
            putText(h, "selfName", GroupOwnNames.decode(HelperGeneric.get_g_opts(GroupOwnNames.rowKey(gid))),
                    BackupContent.NAME_MAX);
            if (group.group_we_left)
            {
                h.put("left", true);
            }
            final Set<String> hiddenKeys;
            try
            {
                // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): read again now; no backup says that nobody is hidden while
                // the list does not read.
                hiddenKeys = GroupHiddenMembers.keysInOrFail(gid);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                throw new IllegalStateException("the hidden members did not read", e);
            }
            final List<Object> hidden = new ArrayList<>();
            for (final String member : hiddenKeys)
            {
                final String upper = upperKey(member);
                if (upper != null && !hidden.contains(upper))
                {
                    hidden.add(upper);
                }
            }
            if (!hidden.isEmpty())
            {
                h.put("hidden", hidden);
            }
            final int choice = NewMemberHistoryStore.prefs(context).getInt("own:" + gid.toLowerCase(Locale.ROOT), -1);
            if (choice == 0 || choice == 1)
            {
                h.put("newMemberHistory", choice == 1 ? "visible" : "hidden");
            }
            final String seed = signSeed(gid);
            if (seed != null)
            {
                h.put("signKey", seed);
            }
            putMuted(h, group.muted_until);
            putText(h, "sound", group.chat_sound, BackupContent.SOUND_MAX);
            final String listKey = ChatFavoritesHelper.groupKey(gid);
            if (pinned.contains(listKey))
            {
                h.put("pinned", true);
            }
            if (ChatFavoritesHelper.isFavorite(context, listKey))
            {
                h.put("favourite", true);
            }
            final String draft;
            final SortedMap<String, String> topicDrafts;
            try
            {
                // KHANDAQ (SYS-08): read again now; no backup goes without drafts that do not read.
                draft = ChatDraftHelper.load_group_draft_or_fail(gid);
                topicDrafts = ChatDraftHelper.topic_drafts_of_or_fail(gid);
            }
            catch (HelperGeneric.GOptsUnread e)
            {
                throw new IllegalStateException("the drafts did not read", e);
            }
            putText(h, "draft", draft, BackupContent.TEXT_MAX);
            // KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the drafts of its topics; General's is "draft".
            putTopicDrafts(h, topicDrafts);
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): our own auto-delete timer in the group.
            final long own = AutoDeleteGroup.ownPeriodOrFail(gid);
            if (own > 0)
            {
                h.put("autoDeleteOwn", own);
            }
            fitTopicDrafts(h);
            return h;
        }

        @Override
        public void lines(final BackupExport.LineSink sink) throws IOException
        {
            final String gid = group.group_identifier;
            final Set<Long> pins = new HashSet<>(MessagePins.pinnedIds(MessagePins.prefs(context),
                                                                        MessagePins.groupKey(gid)));
            long last = 0;
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): never a message that has ended when the backup is written.
            final long now = System.currentTimeMillis();
            for (int offset = 0; ; offset += PAGE)
            {
                final List<GroupMessage> rows = orma.selectFromGroupMessage().group_identifierEq(gid)
                                                    .orderBySent_timestampAsc().orderByIdAsc()
                                                    .limit(PAGE, offset).toList();
                for (final GroupMessage m : rows)
                {
                    final String author = upperKey(m.tox_group_peer_pubkey);
                    final boolean ours = m.direction == 1;
                    if (!ours && author == null)
                    {
                        continue; // a line of the group itself (joins, leaves, names): not in a backup
                    }
                    final long expires = AutoDeleteGroup.expiresOf(m);
                    if (!AutoDelete.keeps(expires, now))
                    {
                        continue;
                    }
                    final long t = Math.max(last, Math.max(0, m.sent_timestamp));
                    final Map<String, Object> line = new LinkedHashMap<>();
                    line.put("t", t);
                    line.put("from", ours ? "me" : author);
                    if (expires > 0)
                    {
                        line.put("expires", expires);
                    }
                    putText(line, "name", m.tox_group_peername, BackupContent.NAME_MAX);
                    BackupExport.FileBytes bytes = null;
                    if (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
                    {
                        // KHANDAQ (MSG-24, PROFILE-BACKUP.md: `name` as it came): a member's file by the name it came
                        // with, kept since schema step 10254; else, as before, by the name it is kept under.
                        final String name = fileName(!TextUtils.isEmpty(m.file_name_came) ? m.file_name_came
                                                                                          : m.file_name,
                                                     m.filename_fullpath);
                        if (name == null)
                        {
                            continue;
                        }
                        final Map<String, Object> f = new LinkedHashMap<>();
                        f.put("name", name);
                        f.put("size", Math.max(0L, m.filesize));
                        f.put("id", fileId(m.msg_id_hash, gid, t, name));
                        line.put("file", f);
                        if (ours)
                        {
                            line.put("state", m.sync_confirmations > 0 ? "delivered" : "sent");
                        }
                        putText(line, "reply", m.reply_header, BackupContent.TEXT_MAX);
                        bytes = storedFile(m.filename_fullpath);
                    }
                    else
                    {
                        if (!BackupContent.text(m.text, BackupContent.TEXT_MAX, false))
                        {
                            continue;
                        }
                        line.put("text", m.text);
                        if (ours)
                        {
                            final boolean pending = m.message_id_tox == null || "00000000".equals(m.message_id_tox);
                            line.put("state", pending ? "unsent" : m.sync_confirmations > 0 ? "delivered" : "sent");
                        }
                        if (m.message_id_tox != null && m.message_id_tox.length() == 8
                            && !"00000000".equals(m.message_id_tox) && m.message_id_tox.matches("[0-9a-fA-F]{8}"))
                        {
                            line.put("gid", m.message_id_tox.toUpperCase(Locale.ROOT));
                        }
                        if (m.edited && m.edited_timestamp > 0)
                        {
                            line.put("edited", m.edited_timestamp * 1000L);
                        }
                        if (ToxVars.TOX_MESSAGE_TYPE.isAction(m.TOX_MESSAGE_TYPE))
                        {
                            line.put("action", true);
                        }
                        // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): a member's text its author's 02 69 dated
                        // keeps when it was written, before t, when it came, where it stands.
                        if (!ours && m.written_timestamp > 0L && m.written_timestamp < t)
                        {
                            line.put("written", m.written_timestamp);
                        }
                    }
                    if (m.private_message == 1)
                    {
                        final String other = upperKey(ours ? m.sent_privately_to_tox_group_peer_pubkey
                                                           : m.tox_group_peer_pubkey);
                        if (other != null)
                        {
                            line.put("private", other);
                        }
                    }
                    if (!ours && m.was_synced)
                    {
                        line.put("synced", true);
                    }
                    if (!ours && m.TRIFA_SYNC_TYPE
                                 == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)
                    {
                        line.put("unconfirmed", true);
                    }
                    if (pins.contains(m.id))
                    {
                        line.put("pinned", true);
                    }
                    putReactions(line, m.reactions, null);
                    // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; docs/PROFILE-BACKUP.md 4.7): with
                    // the switch on, the way the caption of a file of ours took, and the file a row of it names; and
                    // (section 11.4, The mark) the tail the caption of a member's file came in, and the file of that
                    // member a row of it names.
                    if (GroupBeginCaption.wayOn())
                    {
                        if (ours)
                        {
                            putCaptionWay(line, m);
                        }
                        else
                        {
                            putCaptionTail(line, m);
                        }
                    }
                    last = t;
                    sink.line(new BackupExport.Line(line, bytes));
                }
                if (rows.size() < PAGE)
                {
                    return;
                }
            }
        }
    }

    // ---- what the sheet says (W10, W12) ----

    /** The bytes of the files of every chat that are on this device. */
    static long filesBytes(final Context context)
    {
        long total = 0;
        final AndroidBackupSource source = new AndroidBackupSource(context);
        for (final Message m : orma.selectFromMessage().TRIFA_MESSAGE_TYPEEq(
                TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value).toList())
        {
            total += source.storedSize(m.filename_fullpath);
        }
        for (final GroupMessage m : orma.selectFromGroupMessage().TRIFA_MESSAGE_TYPEEq(
                TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value).toList())
        {
            total += source.storedSize(m.filename_fullpath);
        }
        return total;
    }

    /** The bytes of the photos of the wallpapers: of every chat's and of the chats' own. */
    static long photosBytes(final Context context)
    {
        long total = 0;
        final File every = ProfileAppearance.exportPhoto();
        if (every != null)
        {
            total += every.length();
        }
        final AndroidBackupSource source = new AndroidBackupSource(context);
        for (final String key : source.chatLooks().keySet())
        {
            try
            {
                final byte[] picture = source.chatPicture(key);
                total += picture == null ? 0 : picture.length;
            }
            catch (IOException ignored)
            {
                // a photo that does not read is not offered
            }
        }
        return total;
    }

    // ---- files ----

    /** Where a row's bytes are: the media store for what came, a file or a document for what was sent. */
    private BackupExport.FileBytes storedFile(final String path)
    {
        if (TextUtils.isEmpty(path))
        {
            return null;
        }
        return () -> openStored(path);
    }

    private long storedSize(final String path)
    {
        try
        {
            if (TextUtils.isEmpty(path))
            {
                return 0;
            }
            if (HelperFiletransfer.isIocipherVirtualPath(path))
            {
                final info.guardianproject.iocipher.File f = new info.guardianproject.iocipher.File(path);
                return f.exists() ? f.length() : 0;
            }
            if (path.startsWith("content://"))
            {
                return 0;
            }
            final File f = new File(path);
            return f.isFile() ? f.length() : 0;
        }
        catch (Exception e)
        {
            return 0;
        }
    }

    private InputStream openStored(final String path) throws IOException
    {
        if (HelperFiletransfer.isIocipherVirtualPath(path))
        {
            final info.guardianproject.iocipher.File f = new info.guardianproject.iocipher.File(path);
            return f.exists() ? new info.guardianproject.iocipher.FileInputStream(f) : null;
        }
        if (path.startsWith("content://"))
        {
            try
            {
                return context.getContentResolver().openInputStream(Uri.parse(path));
            }
            catch (Exception e)
            {
                return null;
            }
        }
        final File f = new File(path);
        return f.isFile() ? new java.io.FileInputStream(f) : null;
    }

    // ---- values ----

    /** The seed of this profile's history-signing key in a group (NgcHskStore), when it is this identity's. */
    private static String signSeed(final String gid)
    {
        final String secret = HelperGeneric.get_g_opts(NgcHskStore.rowKey("kqhsksec_", gid));
        final String owner = HelperGeneric.get_g_opts(NgcHskStore.rowKey("kqhskowner_", gid));
        if (secret == null || secret.length() != 128 || TextUtils.isEmpty(owner)
            || !owner.equalsIgnoreCase(NgcHskStore.toxPubFromToxId(MainActivity.get_my_toxid())))
        {
            return null;
        }
        final String seed = secret.substring(0, 64).toUpperCase(Locale.ROOT);
        return BackupContent.isKey(seed) ? seed : null;
    }

    /** Android's reactions, [{"e", "p": ["-OWN-", KEY]}], as the contract's [{"e", "by": ["me", KEY]}]. */
    private static void putReactions(final Map<String, Object> line, final String stored, final String author)
    {
        if (TextUtils.isEmpty(stored))
        {
            return;
        }
        try
        {
            final JSONArray array = new JSONArray(stored);
            final List<Object> out = new ArrayList<>();
            final Set<String> emoji = new HashSet<>();
            for (int i = 0; i < array.length() && out.size() < BackupContent.REACTIONS_MAX; i++)
            {
                final JSONObject item = array.optJSONObject(i);
                final String e = item == null ? null : item.optString("e", "");
                final JSONArray actors = item == null ? null : item.optJSONArray("p");
                if (e == null || e.isEmpty() || actors == null || !BackupContent.text(e, BackupContent.EMOJI_MAX, false)
                    || !emoji.add(e))
                {
                    continue;
                }
                final List<Object> by = new ArrayList<>();
                for (int j = 0; j < actors.length() && by.size() < BackupContent.ACTORS_MAX; j++)
                {
                    final String actor = actors.optString(j, "");
                    final String value = HelperMessageReaction.OWN_MARKER.equals(actor) ? "me" : upperKey(actor);
                    if (value != null && !by.contains(value))
                    {
                        by.add(value);
                    }
                }
                if (!by.isEmpty())
                {
                    final Map<String, Object> r = new LinkedHashMap<>();
                    r.put("e", e);
                    r.put("by", by);
                    out.add(r);
                }
            }
            if (!out.isEmpty())
            {
                line.put("reactions", out);
            }
        }
        catch (Exception ignored)
        {
            // reactions that do not read travel as none
        }
    }

    /** Muted until (Unix seconds on Android) as the contract's ms, -1 for ever; nothing for not muted. */
    private void putMuted(final Map<String, Object> h, final long mutedUntil)
    {
        if (mutedUntil >= ChatMute.FOREVER)
        {
            h.put("muted", -1L);
        }
        else if (mutedUntil * 1000L > now)
        {
            h.put("muted", mutedUntil * 1000L);
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the draft of a one-to-one chat for the backup, read again now: no backup
     * goes without a draft that does not read.
     */
    private static String draftOf(final String key)
    {
        try
        {
            return ChatDraftHelper.load_friend_draft_or_fail(key);
        }
        catch (HelperGeneric.GOptsUnread e)
        {
            throw new IllegalStateException("the drafts did not read", e);
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): "topicDrafts", the drafts of a group's topics, the smallest id
     * first, by their ids in upper case: at most 100; a draft longer than 64 KiB, or one that would take their words
     * past 64 KiB together, is left out whole and the next ones still go. No key when none goes.
     */
    static void putTopicDrafts(final Map<String, Object> h, final SortedMap<String, String> drafts)
    {
        final Map<String, Object> written = new LinkedHashMap<>();
        int bytes = 0;
        for (final Map.Entry<String, String> draft : drafts.entrySet())
        {
            if (written.size() == BackupContent.TOPIC_DRAFTS_MAX)
            {
                break;
            }
            final String words = draft.getValue();
            if (!BackupContent.text(words, BackupContent.TEXT_MAX, false))
            {
                continue;
            }
            final int size = words.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > BackupContent.TEXT_MAX)
            {
                continue;
            }
            written.put(draft.getKey().toUpperCase(Locale.ROOT), words);
            bytes += size;
        }
        if (!written.isEmpty())
        {
            h.put("topicDrafts", written);
        }
    }

    /**
     * KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): a reader reads a chat line of at most 256 KiB; the drafts of the
     * topics of the greatest ids go until the line is that long, the key with the last of them.
     */
    static void fitTopicDrafts(final Map<String, Object> h)
    {
        final Object value = h.get("topicDrafts");
        if (!(value instanceof Map))
        {
            return;
        }
        @SuppressWarnings("unchecked")
        final Map<String, Object> drafts = (Map<String, Object>) value;
        final List<String> ids = new ArrayList<>(drafts.keySet());
        while (!ids.isEmpty() && BackupContent.json(h).length > BackupContent.LINE_MAX)
        {
            drafts.remove(ids.remove(ids.size() - 1));
            if (drafts.isEmpty())
            {
                h.remove("topicDrafts");
            }
        }
    }

    private static void putText(final Map<String, Object> map, final String key, final String value, final int max)
    {
        if (value != null && !value.isEmpty() && BackupContent.text(value, max, false))
        {
            map.put(key, value);
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/PROFILE-BACKUP.md 4.7): on the line of a file of ours whose caption took a way, captionWay:
     * "" when none of it went in the fields of its BEGIN, else the SHA-256 of the bytes it went in, in upper case; on
     * the line of a row of such a caption that never went as a text, captionOf: the id of its file's line, while its
     * file is here with an id of its own. Nothing on any other line.
     */
    private static void putCaptionWay(final Map<String, Object> line, final GroupMessage m)
    {
        if (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
        {
            if (m.begin_caption == null)
            {
                return;
            }
            final String way = m.begin_caption.isEmpty() ? "" : upperKey(m.begin_caption);
            if (way != null)
            {
                line.put("captionWay", way);
            }
            return;
        }
        if (!GroupBeginCaption.isCaptionRow(m) || line.containsKey("gid") || "unsent".equals(line.get("state")))
        {
            return;
        }
        final GroupMessage file = GroupBeginCaption.fileOf(m);
        final String id = (file == null || file.direction != 1) ? null : upperKey(file.msg_id_hash);
        if (id != null)
        {
            line.put("captionOf", id);
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark; docs/PROFILE-BACKUP.md 4.7): on the line of a
     * member's file whose caption came in the fields of a BEGIN or record, captionTail: the SHA-256 of the bytes it
     * came in, in upper case; on the line of a row of such a caption, captionOf: the id of the line of its file, the
     * file of the same member, while that file is here with an id of its own. Nothing on any other line.
     */
    private static void putCaptionTail(final Map<String, Object> line, final GroupMessage m)
    {
        if (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
        {
            final String tail = upperKey(m.begin_caption);
            if (tail != null)
            {
                line.put("captionTail", tail);
            }
            return;
        }
        if (!GroupBeginCaption.isCaptionRow(m) || line.containsKey("gid"))
        {
            return;
        }
        final GroupMessage file = GroupBeginCaption.fileOf(m);
        final String id = (file == null || file.direction != 0) ? null : upperKey(file.msg_id_hash);
        if (id != null)
        {
            line.put("captionOf", id);
        }
    }

    /** A key of 64 hexadecimal digits in upper case, or null. */
    static String upperKey(final String key)
    {
        if (key == null)
        {
            return null;
        }
        final String upper = key.trim().toUpperCase(Locale.ROOT);
        return BackupContent.isKey(upper) ? upper : null;
    }

    /** The name a file came with, from its row or the end of its path; null for none. */
    private static String fileName(final String name, final String path)
    {
        String n = name;
        if (TextUtils.isEmpty(n) && path != null)
        {
            final int slash = path.lastIndexOf('/');
            n = slash >= 0 ? path.substring(slash + 1) : path;
        }
        if (TextUtils.isEmpty(n))
        {
            return null;
        }
        n = truncate(n, BackupContent.NAME_MAX);
        return BackupContent.text(n, BackupContent.NAME_MAX, false) ? n : null;
    }

    /**
     * The Tox file id of a file row, upper case; a row of an old build without one gets one made from where it stands
     * (the SHA-256 of the chat, the time and the name), so the line still names its file the same way each time.
     */
    private static String fileId(final String stored, final String chat, final long t, final String name)
    {
        final String upper = upperKey(stored);
        if (upper != null)
        {
            return upper;
        }
        return BackupContent.hex(BackupContent.sha256().digest((chat + "\n" + t + "\n" + name)
                                                                  .getBytes(StandardCharsets.UTF_8)));
    }

    private static long seconds(final String length)
    {
        long total = 0;
        if (length == null)
        {
            return 0;
        }
        for (final String part : length.split(":"))
        {
            try
            {
                total = total * 60 + Long.parseLong(part.trim());
            }
            catch (NumberFormatException e)
            {
                return 0;
            }
        }
        return total;
    }

    private static String truncate(final String text, final int maxBytes)
    {
        String out = text;
        while (out.getBytes(StandardCharsets.UTF_8).length > maxBytes)
        {
            out = out.substring(0, out.offsetByCodePoints(0, out.codePointCount(0, out.length()) - 1));
        }
        return out;
    }

    private static <T> T first(final List<T> list)
    {
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    private static byte[] readAll(final InputStream in, final int max) throws IOException
    {
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        final byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0)
        {
            out.write(buf, 0, n);
            if (out.size() > max)
            {
                return null;
            }
        }
        return out.toByteArray();
    }
}
