package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import info.guardianproject.iocipher.VirtualFileSystem;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4, 6.3 and 10.1): a new Android profile built from the content of a version 2
 * backup, at the start before the swap (ProfileRestore.Builder), in a fresh process where nothing of a profile is open:
 * a new database and media store under a new key beside the live ones, the history and the files written into them as
 * Android writes what came and what it sent, the choices about people and chats where Android keeps them. What lives
 * outside the database (the pins of the chat list, the favourites, the pins of messages by their new row ids, the
 * choice about new members' history) waits in the payload of the swap and is written only once the swap finished.
 * Never sent again: a restored text of ours that was not delivered is marked as one whose sending failed (Send again),
 * outside every loop that sends by itself; a restored group line is never first-hand (it counts as synced).
 */
final class AndroidBackupImport implements ProfileRestore.Builder, BackupContent.Sink
{
    private static final String TAG = "trifa.BackupImport";
    private static final String SAVED = FavoritesChatHelper.CHAT_ID;
    /** Kept away from every loop that sends a text by itself (TrifaToxService, MessageDeliveryWatchdog). */
    private static final int NEVER_RESENT = 99;
    private static final int BLOCKED_KEPT = 1000;

    private final Context context;
    private final SecureRandom random = new SecureRandom();
    private byte[] save;
    /** KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 4.7): the names the save keeps of the contacts, by their key. */
    private Map<String, String> savedNames = Collections.emptyMap();
    // The look, until the per-chat map and its pictures came.
    private JSONObject document;
    private Map<String, Object> chatLooks;
    private final Map<String, String> chatPhotoIds = new LinkedHashMap<>();
    // The chat being read.
    private String chatKind;
    private String chatId;
    private String chatKey;
    // Where the bytes of each file go once its section comes: the rows that name it, by its SHA-256.
    private final Map<String, List<Target>> targets = new LinkedHashMap<>();
    private final Map<String, Long> verified = new LinkedHashMap<>();
    private final List<String> hidden = new ArrayList<>();
    // What waits for the end of the swap (ProfileRestore: the payload).
    private final JSONObject after = new JSONObject();
    private int skipped = 0;
    /** KHANDAQ (task 32): the backup carries Got it on the card of Khandaq Community. */
    private boolean hintSeen = false;
    /** KHANDAQ (PRS-02): who sees that the person is online, as the backup says it; Everyone without it. */
    private OnlineSeenBy seenBy = OnlineSeenBy.EVERYONE;
    /** KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the messages left out because their end had passed. */
    private int autoDeleted = 0;
    /** Where what auto-delete keeps is written: the database being restored, or a test's own. */
    AutoDeleteBook.Restore autoDeleteWrites = AutoDeleteBook.RESTORE_DATABASE;
    private boolean lookNewer = false;
    private boolean filesMissing = false;
    /**
     * KHANDAQ (GRP-37, docs/PROFILE-BACKUP.md 4.7): in the chat being read, the switch on, the rows of the files of
     * ours whose row took a way, "" or a hash, by the id of their line; those of the files of ours whose line keeps no
     * way, likewise; and the rows of a caption of ours by the id of the file they name, which each names at the end of
     * the chat (chatEnd), its file's line before or after it.
     */
    private final Map<String, Long> ourFileRows = new LinkedHashMap<>();
    private final Map<String, Long> ourFilesNoWay = new LinkedHashMap<>();
    private final Map<Long, String> captionRows = new LinkedHashMap<>();
    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark): likewise, the rows of the files of members by their
     * author and the id of their line (theirs), and the rows of a caption of a member by the author and the id of the
     * file they name, which each names at the end of the chat (chatEnd): the file of the same member.
     */
    private final Map<String, Long> theirFileRows = new LinkedHashMap<>();
    private final Map<Long, String> theirCaptionRows = new LinkedHashMap<>();
    private String vfsRoot;
    private String outgoingRoot;

    AndroidBackupImport(final Context context)
    {
        this.context = context.getApplicationContext();
    }

    /** Where a file of the backup is written, and the row that names it. */
    private static final class Target
    {
        final boolean group;
        final long row;
        final String path;
        final boolean vfs;

        Target(final boolean group, final long row, final String path, final boolean vfs)
        {
            this.group = group;
            this.row = row;
            this.path = path;
            this.vfs = vfs;
        }
    }

    @Override
    public ProfileRestore.Built build(final InputStream content, final File database, final File store)
            throws IOException
    {
        if (orma != null)
        {
            throw new IOException("a profile is open");
        }
        final String key = MainActivity.getSecureRandomString(TRIFAGlobals.LEN_TRIFA_AUTOGEN_PASSWORD);
        outgoingRoot = new File(context.getExternalFilesDir(null), "outgoing").getAbsolutePath() + "/";
        vfsRoot = TRIFAGlobals.VFS_FILE_DIR;
        //noinspection ResultOfMethodCallIgnored
        database.getParentFile().mkdirs();
        //noinspection ResultOfMethodCallIgnored
        store.getParentFile().mkdirs();
        final VirtualFileSystem vfs = VirtualFileSystem.get();
        boolean mounted = false;
        try
        {
            MainActivity.open_profile_database(database.getAbsolutePath(), key);
            vfs.createNewContainer(store.getAbsolutePath(), key);
            vfs.mount(key);
            mounted = true;
            final BackupContent.Summary summary = BackupContent.read(content, this);
            finishFiles();
            writeMarks();
            communityMarks();
            onlineSeenByRow();
            skipped = summary.skippedLines;
            final JSONObject notes = new JSONObject();
            notes.put("lookNewer", lookNewer);
            notes.put("noFiles", filesMissing);
            notes.put("skipped", skipped);
            notes.put("autoDeleted", autoDeleted);
            after.put("notes", notes);
            return new ProfileRestore.Built(key, save, after.toString().getBytes(StandardCharsets.UTF_8));
        }
        catch (org.json.JSONException e)
        {
            throw new IOException("payload");
        }
        finally
        {
            try
            {
                OrmaDatabase.shutdown();
            }
            catch (Exception ignored)
            {
            }
            orma = null;
            if (mounted)
            {
                try
                {
                    vfs.unmount();
                }
                catch (Exception e)
                {
                    Log.w(TAG, "unmount: " + e.getClass().getSimpleName());
                }
            }
        }
    }

    /** g_opts: the repair of the texts a restore of 0.2.109 or 0.2.110 wrote as read has run on this profile. */
    static final String READ_REPAIR_KEY = "kq_restored_texts_read_repaired";

    /** The repair's statement: every text of theirs kept as read, which no way but that restore writes. */
    static final String READ_REPAIR_SQL = "update Message set read=false where direction=0 and read=true and "
                                          + "TRIFA_MESSAGE_TYPE="
                                          + TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;

    /**
     * KHANDAQ (PRF-02, 14.12.2026): once per profile, at its start, the texts of theirs that a restore of version 2 on
     * 0.2.109 or 0.2.110 wrote as read are written as the app keeps a text that comes, so that they show their words
     * again ("..." until now). `read` is the receipt of ours: no other way writes it on a text of theirs. True when it
     * ran now.
     */
    static boolean repairRestoredTextsOnce()
    {
        if (orma == null || "1".equals(HelperGeneric.get_g_opts(READ_REPAIR_KEY)))
        {
            return false;
        }
        // KHANDAQ (PRF-02, 14.12.2026): the groups that restore's first start left, read first: the repair takes away
        // the mark of the restore (RestoredGroupsHint says them once).
        final List<String> left = groupsLeftByRestore();
        if (!left.isEmpty())
        {
            HelperGeneric.set_g_opts(RestoredGroupsHint.KEY, String.join(",", left));
        }
        orma.run_multi_sql(READ_REPAIR_SQL);
        HelperGeneric.set_g_opts(READ_REPAIR_KEY, "1");
        return true;
    }

    /**
     * KHANDAQ (PRF-02, 14.12.2026): the groups the first start of a profile restored on 0.2.109 or 0.2.110 left: that
     * restore wrote every group inactive, and HelperGroup.prune_stale_tox_groups left each its save held. The profile
     * is one such restore when a text of a person carries its marks (read, which only it wrote on a text of theirs, and
     * NEVER_RESENT); the groups are the rows it wrote that toxcore never held (number, own peer and count -1, no
     * inviter) and that are marked left. A group a backup made on Android had already left looks the same: the hint
     * names the groups and the person decides.
     */
    static List<String> groupsLeftByRestore()
    {
        final boolean restoredHere = orma.selectFromMessage().directionEq(0).readEq(true)
                                         .TRIFA_MESSAGE_TYPEEq(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value)
                                         .resend_countEq(NEVER_RESENT).count() > 0;
        return leftByRestore(restoredHere, orma.selectFromGroupDB().group_we_leftEq(true).toList());
    }

    /** {@link #groupsLeftByRestore} on what it read: the ids of the rows of the restore marked left. */
    static List<String> leftByRestore(final boolean restoredHere, final List<GroupDB> leftRows)
    {
        final List<String> out = new ArrayList<>();
        if (!restoredHere || leftRows == null)
        {
            return out;
        }
        for (final GroupDB g : leftRows)
        {
            if (g != null && g.group_identifier != null && g.group_we_left && !g.group_active
                && g.tox_group_number == -1 && g.own_peer_number == -1 && g.peer_count == -1
                && "".equals(g.who_invited__tox_public_key_string))
            {
                out.add(g.group_identifier);
            }
        }
        return out;
    }

    // ---- the sections ----

    @Override
    public void meta(final Map<String, Object> meta)
    {
    }

    @Override
    public void identity(final byte[] identity)
    {
        save = identity.clone();
        savedNames = ToxSaveSummary.contactNames(save);
    }

    @Override
    public void profile(final List<String> blocked)
    {
        final List<AirBlockList.Entry> entries = new ArrayList<>();
        for (final String key : blocked)
        {
            if (entries.size() >= BLOCKED_KEPT)
            {
                break;
            }
            entries.add(new AirBlockList.Entry(key, System.currentTimeMillis()));
        }
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, AirBlockList.encode(entries));
    }

    /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community, as it was. */
    @Override
    public void communityHintSeen()
    {
        hintSeen = true;
    }

    /** KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 1): who sees that the person is online, as it was. */
    @Override
    public void onlineSeenBy(final OnlineSeenBy setting)
    {
        seenBy = setting;
    }

    /** KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the default auto-delete timer of new chats, as it was. */
    @Override
    public void autoDeleteDefault(final long seconds)
    {
        if (seconds > 0)
        {
            autoDeleteWrites.defaultPeriod(seconds);
        }
    }

    /** How many messages of the backup this restore left out because their end had passed. */
    int autoDeleted()
    {
        return autoDeleted;
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): a message whose end has passed is not written at all; it is counted
     * for the words after the restore.
     */
    private boolean ended(final Map<String, Object> line)
    {
        final Object expires = line.get("expires");
        if (expires instanceof Number && !AutoDelete.keeps(BackupContent.whole(expires), System.currentTimeMillis()))
        {
            autoDeleted++;
            return true;
        }
        return false;
    }

    /** The end a message of the backup carries goes back with its row, as it was. */
    private void endOf(final Map<String, Object> line, final String chat, final long rowId)
    {
        final Object expires = line.get("expires");
        if (expires instanceof Number && rowId >= 0)
        {
            try
            {
                autoDeleteWrites.end(chat, rowId, BackupContent.whole(expires));
            }
            catch (Exception e)
            {
                Log.w(TAG, "auto-delete end: " + e.getClass().getSimpleName());
            }
        }
    }

    /** The person's own picture decoded and written again as Android writes one the person chose (a JPEG). */
    @Override
    public void avatar(final byte[] picture, final String kind) throws IOException
    {
        final Bitmap decoded = BitmapFactory.decodeByteArray(picture, 0, picture.length);
        if (decoded == null)
        {
            return;
        }
        final Bitmap scaled = scaleDown(decoded, 640);
        final java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
        final String path = TRIFAGlobals.VFS_OWN_AVATAR_DIR + "/avatar.png";
        new info.guardianproject.iocipher.File(TRIFAGlobals.VFS_OWN_AVATAR_DIR).mkdirs();
        try (OutputStream out = new info.guardianproject.iocipher.FileOutputStream(path))
        {
            jpeg.writeTo(out);
        }
        HelperGeneric.set_g_opts("VFS_OWN_AVATAR_FNAME", path);
    }

    /** The look as Apply writes it (KqExchange.applyLook); one of a newer version is not restored (W27). */
    @Override
    public void appearance(final KqExchange.Read read, final byte[] file)
    {
        if (!read.ok)
        {
            lookNewer = KqExchange.NEWER.equals(read.code);
            return;
        }
        String photoId = null;
        if (KqExchange.travelled(read.look) && read.picture != null)
        {
            photoId = writePhoto(read.picture);
        }
        try
        {
            document = (KqExchange.travelled(read.look) && photoId == null)
                       ? null : KqExchange.applyLook(null, read.look, photoId, null);
        }
        catch (RuntimeException e)
        {
            document = null;
        }
        storeDocument();
    }

    @Override
    public void chatLooks(final Map<String, Object> entries)
    {
        chatLooks = entries;
        storeDocument();
    }

    /** A chat's photo decoded and written again under a new id, as stage 3 writes one (KqPhotoFolder). */
    @Override
    public void chatPicture(final String key, final byte[] jpeg)
    {
        final String id = writePhoto(jpeg);
        if (id != null)
        {
            chatPhotoIds.put(key, id);
            storeDocument();
        }
    }

    @Override
    public void chat(final Map<String, Object> header)
    {
        ourFileRows.clear();
        ourFilesNoWay.clear();
        captionRows.clear();
        theirFileRows.clear();
        theirCaptionRows.clear();
        chatKind = (String) header.get("chat");
        chatKey = (String) header.get("key");
        final String draft = (String) header.get("draft");
        try
        {
            switch (chatKind)
            {
                case "person":
                    chatId = chatKey;
                    person(header);
                    if (draft != null)
                    {
                        ChatDraftHelper.restore_friend_draft(chatId, draft);
                    }
                    break;
                case "group":
                    chatId = chatKey.toLowerCase(Locale.ROOT);
                    group(header);
                    if (draft != null)
                    {
                        ChatDraftHelper.restore_group_draft(chatId, draft);
                    }
                    // KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the drafts of its topics, each its topic's again.
                    restoreTopicDrafts(header.get("topicDrafts"));
                    break;
                default:
                    chatId = SAVED;
                    if (draft != null)
                    {
                        ChatDraftHelper.restore_friend_draft(SAVED, draft);
                    }
                    after.put("savedPinned", Boolean.TRUE.equals(header.get("pinned")));
                    break;
            }
        }
        catch (org.json.JSONException e)
        {
            Log.w(TAG, "chat payload");
        }
    }

    /** KHANDAQ (GRP-16): "topicDrafts" as the reader kept it, each draft written back by its topic's id. */
    private void restoreTopicDrafts(final Object drafts)
    {
        if (!(drafts instanceof Map))
        {
            return;
        }
        for (final Map.Entry<?, ?> draft : ((Map<?, ?>) drafts).entrySet())
        {
            if ((draft.getKey() instanceof String) && (draft.getValue() instanceof String))
            {
                ChatDraftHelper.restore_topic_draft(chatId, ((String) draft.getKey()).toLowerCase(Locale.ROOT),
                                                    (String) draft.getValue());
            }
        }
    }

    private void person(final Map<String, Object> h) throws org.json.JSONException
    {
        final FriendList row = new FriendList();
        row.tox_public_key_string = chatKey;
        // KHANDAQ (PRF-02): a person's name lives in the save, not in the line of their chat. The row takes the one
        // the save keeps of them now, as toxcore gives it at the first start, so that the list names them from the
        // first moment; one the save does not name waits for that start (HelperFriend.stored_friend_name_at_start).
        row.name = HelperFriend.stored_friend_name_at_start("", chatKey,
                                                             savedNames.get(chatKey.toUpperCase(Locale.ROOT)));
        row.alias_name = h.containsKey("alias") ? (String) h.get("alias") : "";
        row.status_message = "";
        row.avatar_pathname = null;
        row.avatar_filename = null;
        row.added_timestamp = System.currentTimeMillis();
        row.muted_until = mutedUntil(h.get("muted"));
        row.notification_silent = ChatMute.isForever(row.muted_until);
        row.chat_sound = h.containsKey("sound") ? (String) h.get("sound") : "";
        orma.insertIntoFriendList(row);
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the chat's auto-delete timer and the changes kept for it.
        final AutoDeleteBook.Held timer = AutoDeleteBook.fromBackup(h.get("autoDelete"), chatKey);
        if (timer != null)
        {
            autoDeleteWrites.timer(AutoDeleteBook.personChat(chatKey), AutoDeleteBook.encode(timer));
        }
        if (h.containsKey("verified"))
        {
            verified.put(chatKey, BackupContent.whole(h.get("verified")));
        }
        mark(h, ChatFavoritesHelper.friendKey(chatKey));
    }

    private void group(final Map<String, Object> h) throws org.json.JSONException
    {
        final GroupDB g = new GroupDB();
        g.group_identifier = chatId;
        g.who_invited__tox_public_key_string = "";
        g.name = h.containsKey("name") ? (String) h.get("name") : "";
        g.topic = "";
        g.peer_count = -1;
        g.own_peer_number = -1;
        g.tox_group_number = -1;
        g.group_we_left = Boolean.TRUE.equals(h.get("left"));
        // KHANDAQ (PRF-02, 14.12.2026): a group we are in is an active one, as a group joined is (set_group_active).
        // Inactive, the first start of the restored profile left every group its save holds
        // (HelperGroup.prune_stale_tox_groups leaves a group whose row is inactive) and marked it left.
        g.group_active = !g.group_we_left;
        g.muted_until = mutedUntil(h.get("muted"));
        g.notification_silent = ChatMute.isForever(g.muted_until);
        g.chat_sound = h.containsKey("sound") ? (String) h.get("sound") : "";
        orma.insertIntoGroupDB(g);
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): our own auto-delete timer in the group.
        final long own = AutoDeleteBook.ownFromBackup(h.get("autoDeleteOwn"));
        if (own > 0)
        {
            autoDeleteWrites.timer(AutoDeleteBook.groupChat(chatId), Long.toString(own));
        }
        if (h.containsKey("selfName"))
        {
            HelperGeneric.set_g_opts(GroupOwnNames.rowKey(chatId), (String) h.get("selfName"));
        }
        if (h.get("hidden") instanceof List)
        {
            for (final Object member : (List<?>) h.get("hidden"))
            {
                hidden.add(chatId + ":" + member);
            }
        }
        if (h.containsKey("newMemberHistory"))
        {
            final JSONObject history = optObject(after, "newMemberHistory");
            history.put(chatId, "visible".equals(h.get("newMemberHistory")) ? 1 : 0);
        }
        mark(h, ChatFavoritesHelper.groupKey(chatId));
    }

    /** Pinned and favourite, in the order the chats come (the chat list orders its pins by when they were made). */
    private void mark(final Map<String, Object> h, final String listKey) throws org.json.JSONException
    {
        if (Boolean.TRUE.equals(h.get("pinned")))
        {
            optArray(after, "chatPins").put(listKey);
        }
        if (Boolean.TRUE.equals(h.get("favourite")))
        {
            optArray(after, "favourites").put(listKey);
        }
    }

    @Override
    public void message(final Map<String, Object> line) throws IOException
    {
        try
        {
            if ("group".equals(chatKind))
            {
                groupMessage(line);
            }
            else
            {
                directMessage(line);
            }
        }
        catch (org.json.JSONException e)
        {
            throw new IOException("payload");
        }
    }

    private void directMessage(final Map<String, Object> line) throws org.json.JSONException
    {
        final boolean saved = SAVED.equals(chatId);
        final boolean ours = "me".equals(line.get("from"));
        final long t = BackupContent.whole(line.get("t"));
        if (!saved && ended(line))
        {
            return;
        }
        final String autoDeleteChat = saved ? null : AutoDeleteBook.personChat(chatId);
        if (line.containsKey("call"))
        {
            final Map<?, ?> call = (Map<?, ?>) line.get("call");
            final boolean answered = Boolean.TRUE.equals(call.get("answered"));
            final long seconds = BackupContent.whole(call.get("seconds"));
            final String words = HelperCall.callEntryText(context, !ours, answered ? t : 0,
                                                          answered ? t + seconds * 1000L : 0);
            final Message m = HelperCall.callEntry(chatId, words, !ours, t);
            endOf(line, autoDeleteChat, orma.insertIntoMessage(m));
            return;
        }
        final Message m = new Message();
        m.tox_friendpubkey = chatId;
        m.direction = ours ? 1 : 0;
        m.TOX_MESSAGE_TYPE = keptType(line);
        m.sent_timestamp = t;
        m.sent_timestamp_ms = t;
        m.rcvd_timestamp = saved ? t / 1000L : t;
        m.rcvd_timestamp_ms = t;
        m.is_new = false;
        m.msg_version = 0;
        m.message_id = 1;
        m.read = true;
        m.resend_count = NEVER_RESENT;
        m.sent_push = NEVER_RESENT;
        m.filedb_id = -1;
        m.filetransfer_id = -1;
        if (ours && !saved && "unsent".equals(line.get("state")))
        {
            // Not sent: the mark of a text whose sending failed (MessageDeliveryRetryHelper.isDirectFailed), Send
            // again by hand; every loop that sends by itself passes it (resend_count, sent_push, message_id >= 0).
            m.message_id = 0;
            m.read = false;
            m.send_retries = MessageDeliveryWatchdog.MAX_SEND_RETRIES;
        }
        if (line.containsKey("edited"))
        {
            m.edited = true;
            m.edited_timestamp = BackupContent.whole(line.get("edited")) / 1000L;
        }
        m.reactions = reactions(line.get("reactions"));
        String sha = null;
        if (line.containsKey("file"))
        {
            final Map<?, ?> f = (Map<?, ?>) line.get("file");
            final String name = safeName((String) f.get("name"));
            final long size = BackupContent.whole(f.get("size"));
            sha = (String) f.get("sha256");
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            m.state = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL.value;
            m.ft_id_anchor_hex = (String) f.get("id");
            m.reply_header = line.containsKey("reply") ? (String) line.get("reply") : null;
            final boolean vfs = !ours && !saved;
            final String path = (vfs ? vfsRoot + chatId + "/" : outgoingRoot) + uniqueName(name);
            m.filename_fullpath = sha == null ? null : path;
            m.text = name + "\n" + size + " bytes";
            final FileDB row = new FileDB();
            row.kind = ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_DATA.value;
            row.direction = ours ? 1 : 0;
            row.tox_public_key_string = chatId;
            row.path_name = path.substring(0, path.lastIndexOf('/') + 1);
            row.file_name = name;
            row.filesize = size;
            row.is_in_VFS = vfs;
            m.filedb_id = orma.insertIntoFileDB(row);
            final long id = orma.insertIntoMessage(m);
            if (!saved)
            {
                endOf(line, autoDeleteChat, id);
            }
            if (sha != null)
            {
                target(sha, new Target(false, id, path, vfs));
            }
            else
            {
                filesMissing = true;
            }
            pinned(line, id, MessagePins.directKey(chatId));
            return;
        }
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = (String) line.get("text");
        if (!ours)
        {
            // KHANDAQ (PRF-02, 14.12.2026): a text of theirs as the app keeps one that comes (HelperGeneric.
            // receive_incoming_message): read false, `read` being the receipt of ours. Read, the list drew it with the
            // holder it never fills (MessagelistAdapter, TEXT_INCOMING_HAVE_READ): "..." at "02:09", its layout's own
            // words, in place of every restored text of a person.
            m.read = false;
        }
        if (line.containsKey("v3"))
        {
            m.msg_idv3_hash = (String) line.get("v3");
        }
        final long id = orma.insertIntoMessage(m);
        if (!saved)
        {
            endOf(line, autoDeleteChat, id);
        }
        pinned(line, id, MessagePins.directKey(chatId));
    }

    private void groupMessage(final Map<String, Object> line) throws org.json.JSONException
    {
        final boolean ours = "me".equals(line.get("from"));
        final long t = BackupContent.whole(line.get("t"));
        if (ended(line))
        {
            return;
        }
        final GroupMessage m = new GroupMessage();
        m.group_identifier = chatId;
        m.tox_group_peer_pubkey = ours ? "" : (String) line.get("from");
        m.tox_group_peername = line.containsKey("name") ? (String) line.get("name") : "";
        // KHANDAQ (16.12.2026): a backup keeps no role; 0 would be the founder's (HelperGroup.member_role_for_row).
        m.tox_group_peer_role = -1;
        m.direction = ours ? 1 : 0;
        m.TOX_MESSAGE_TYPE = keptType(line);
        m.sent_timestamp = t;
        m.rcvd_timestamp = t;
        m.read = true;
        m.is_new = false;
        // Never first-hand: the history of the group does not serve a restored line (section 4.7).
        m.was_synced = true;
        m.TRIFA_SYNC_TYPE = Boolean.TRUE.equals(line.get("unconfirmed"))
                            ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value
                            : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        m.sync_confirmations = ours && ("delivered".equals(line.get("state")) || "read".equals(line.get("state")))
                               ? 1 : 0;
        if (line.containsKey("private"))
        {
            m.private_message = 1;
            if (ours)
            {
                m.sent_privately_to_tox_group_peer_pubkey = (String) line.get("private");
            }
        }
        if (line.containsKey("edited"))
        {
            m.edited = true;
            m.edited_timestamp = BackupContent.whole(line.get("edited")) / 1000L;
        }
        m.reactions = reactions(line.get("reactions"));
        if (line.containsKey("file"))
        {
            final Map<?, ?> f = (Map<?, ?>) line.get("file");
            final String name = safeName((String) f.get("name"));
            final String sha = (String) f.get("sha256");
            final boolean vfs = !ours;
            final String path = (vfs ? vfsRoot + chatId + "/" : outgoingRoot) + uniqueName(name);
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
            m.message_id_tox = "";
            m.msg_id_hash = (String) f.get("id");
            m.file_name = name;
            // KHANDAQ (MSG-24): the name it came with, as the backup writes it (section 4.7), which a forward sends
            // it under (FavoritesChatHelper.groupForwardName); its file is kept under a safe name of its own above.
            m.file_name_came = (String) f.get("name");
            m.path_name = path.substring(0, path.lastIndexOf('/') + 1);
            m.filename_fullpath = sha == null ? null : path;
            m.filesize = BackupContent.whole(f.get("size"));
            m.text = name;
            m.reply_header = line.containsKey("reply") ? (String) line.get("reply") : null;
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; 4.7): the switch on, the way its caption
            // took, "" or the hash of the bytes it went in, as the row of a file of ours keeps it, the hash in lower
            // case. No backup carries those bytes: here the file is from before the switch, and each BEGIN of it goes
            // with no fields (section 11.4, One way a file).
            final boolean wayOn = ours && GroupBeginCaption.wayOn();
            final Object way = wayOn ? line.get("captionWay") : null;
            if ("".equals(way) || BackupContent.isKey(way))
            {
                m.begin_caption = ((String) way).toLowerCase(Locale.ROOT);
            }
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark; 4.7): the switch on, the tail the caption of
            // a member's file came in, as the row of such a file keeps it, in lower case: a later BEGIN or record of
            // the file with the same tail writes its caption no second time.
            final boolean tailOn = !ours && GroupBeginCaption.wayOn();
            final Object tail = tailOn ? line.get("captionTail") : null;
            if (BackupContent.isKey(tail))
            {
                m.begin_caption = ((String) tail).toLowerCase(Locale.ROOT);
            }
            // KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): a file of a member dated by when it said it was sent,
            // standing at t, when it came; one without sentAt (a backup made before, or by Android) by t.
            if (!ours && line.containsKey("sentAt"))
            {
                NgcGroupFileTransfer.dateTheirFile(m, BackupContent.whole(line.get("sentAt")), t);
            }
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8): where it stands, as a row that comes does.
            ForumTopicPlaces.beforeInsert(m);
            final long id = orma.insertIntoGroupMessage(m);
            endOf(line, AutoDeleteBook.groupChat(chatId), id);
            if (wayOn && (id > 0) && (m.msg_id_hash != null))
            {
                if (m.begin_caption != null)
                {
                    ourFileRows.put(m.msg_id_hash, id);
                }
                else
                {
                    ourFilesNoWay.put(m.msg_id_hash, id);
                }
            }
            if (tailOn && (id > 0) && (m.msg_id_hash != null))
            {
                theirFileRows.put(theirs(m.tox_group_peer_pubkey, m.msg_id_hash), id);
            }
            if (sha != null)
            {
                target(sha, new Target(true, id, path, vfs));
            }
            else
            {
                filesMissing = true;
            }
            pinned(line, id, MessagePins.groupKey(chatId));
            return;
        }
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = (String) line.get("text");
        m.message_id_tox = line.containsKey("gid") ? ((String) line.get("gid")).toLowerCase(Locale.ROOT) : "";
        // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): a member's text dated by when it was written, standing at t,
        // when it came; one without written (a backup made before, or of a text that did not wait) by t.
        if (!ours && line.containsKey("written"))
        {
            m.written_timestamp = BackupContent.whole(line.get("written"));
        }
        ForumTopicPlaces.beforeInsert(m);
        final long id = orma.insertIntoGroupMessage(m);
        endOf(line, AutoDeleteBook.groupChat(chatId), id);
        pinned(line, id, MessagePins.groupKey(chatId));
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; 4.7): the switch on, a row of a caption of ours
        // names its file at the end of the chat.
        final Object captionOf = line.get("captionOf");
        if (ours && GroupBeginCaption.wayOn() && BackupContent.isKey(captionOf) && (id > 0))
        {
            captionRows.put(id, (String) captionOf);
        }
        // KHANDAQ (GRP-37, section 11.4, The mark): and a row of a caption of a member names the file of that member.
        if (!ours && GroupBeginCaption.wayOn() && BackupContent.isKey(captionOf) && (id > 0))
        {
            theirCaptionRows.put(id, theirs(m.tox_group_peer_pubkey, (String) captionOf));
        }
    }

    /** The key of a member's file in the chat being read: its author and its id, as their lines give them. */
    private static String theirs(final String author, final String id)
    {
        return author + "/" + id;
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; docs/PROFILE-BACKUP.md 4.7): each row of a caption
     * of ours takes the mark of its file's row (the id of that row, no message id of its own), as the write of its
     * file's first BEGIN gave it, when that row took a way, "" or a hash. A file of ours whose line keeps no way, as in
     * a backup made while its caption waited for the first BEGIN of the file, first takes the way "" of a caption that
     * did not go, read back, and then the rows that name it their marks: here it is from before the switch, and its
     * first BEGIN would send rows marked under a file with no way as texts. A row whose file is not in the chat, or is
     * not ours, stays as it was written. Each row of a caption of a member takes the mark of the row of the file of
     * that member it names (docs/LARGE-FILES.md section 11.4, The mark), its line before or after it, so that a later
     * BEGIN or record of the file with the tail of its caption writes it no second time; a row whose file is not in
     * the chat, or is of another member or ours, stays as it was written.
     */
    @Override
    public void chatEnd(final int skippedLines)
    {
        for (final Map.Entry<Long, String> row : captionRows.entrySet())
        {
            try
            {
                Long file = ourFileRows.get(row.getValue());
                if (file == null)
                {
                    file = ourFilesNoWay.remove(row.getValue());
                    if ((file == null) || !notSentWay(file))
                    {
                        continue;
                    }
                    ourFileRows.put(row.getValue(), file);
                }
                orma.updateGroupMessage().idEq(row.getKey()).begin_caption(Long.toString(file)).execute();
            }
            catch (Exception e)
            {
                Log.w(TAG, "caption of a file: " + e.getClass().getSimpleName());
            }
        }
        for (final Map.Entry<Long, String> row : theirCaptionRows.entrySet())
        {
            try
            {
                final Long file = theirFileRows.get(row.getValue());
                if (file != null)
                {
                    orma.updateGroupMessage().idEq(row.getKey()).begin_caption(Long.toString(file)).execute();
                }
            }
            catch (Exception e)
            {
                Log.w(TAG, "caption of a member's file: " + e.getClass().getSimpleName());
            }
        }
        captionRows.clear();
        ourFileRows.clear();
        ourFilesNoWay.clear();
        theirCaptionRows.clear();
        theirFileRows.clear();
    }

    /** The way "" of a caption that did not go on the row {@code file}: true when the row keeps it, read back. */
    private static boolean notSentWay(final long file)
    {
        orma.updateGroupMessage().idEq(file).begin_caption("").execute();
        final List<GroupMessage> now = orma.selectFromGroupMessage().idEq(file).toList();
        return (now != null) && (now.size() == 1) && "".equals(now.get(0).begin_caption);
    }

    /** The bytes of a file the history names, into the first place a row gave it; the others get copies. */
    @Override
    public OutputStream file(final String sha256) throws IOException
    {
        final List<Target> rows = targets.get(sha256);
        if (rows == null || rows.isEmpty())
        {
            return null;
        }
        return open(rows.get(0));
    }

    @Override
    public void fileEnd(final String sha256, final long size) throws IOException
    {
        final List<Target> rows = targets.remove(sha256);
        if (rows == null || rows.size() < 2)
        {
            return;
        }
        for (int i = 1; i < rows.size(); i++)
        {
            try (InputStream in = read(rows.get(0)); OutputStream out = open(rows.get(i)))
            {
                final byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0)
                {
                    out.write(buf, 0, n);
                }
            }
        }
    }

    // ---- after the sections ----

    /** Rows whose file the backup did not hold show as not on this device (no path). */
    private void finishFiles()
    {
        for (final List<Target> rows : targets.values())
        {
            for (final Target row : rows)
            {
                filesMissing = true;
                if (row.group)
                {
                    orma.updateGroupMessage().idEq(row.row).filename_fullpath(null).execute();
                }
                else
                {
                    orma.updateMessage().idEq(row.row).filename_fullpath(null).execute();
                }
            }
        }
        targets.clear();
    }

    /**
     * KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 6): the restored profile never joins Khandaq Community by
     * itself, and its mute stays as the backup gave it (CommunityAutoJoin.markRestored), under the key its save holds.
     */
    void communityMarks()
    {
        if (!CommunityAutoJoin.markRestored(ProfileRestore.publicKeyOf(save), hintSeen))
        {
            Log.w(TAG, "community marks: the save gives no public key");
        }
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 2): the setting's row is there whatever the backup says:
     * it is the mark that the setting was changed. What was said after the backup was made nobody here knows, so
     * everybody is told what the setting says now.
     */
    void onlineSeenByRow()
    {
        HelperGeneric.set_g_opts(OnlineAsks.SETTING_ROW, seenBy.value);
    }

    private void writeMarks()
    {
        if (!verified.isEmpty())
        {
            final Map<String, AirContactMarks.Contact> contacts = new LinkedHashMap<>();
            for (final Map.Entry<String, Long> entry : verified.entrySet())
            {
                contacts.put(AirContactMarks.hashedKey(entry.getKey()), new AirContactMarks.Contact(entry.getValue()));
            }
            HelperGeneric.set_g_opts("air_contact_marks", AirContactMarks.encode(contacts));
        }
        if (!hidden.isEmpty())
        {
            HelperGeneric.set_g_opts(GroupHiddenMembers.OPTS_KEY, String.join("\n", hidden));
        }
    }

    // ---- helpers ----

    private void target(final String sha, final Target target)
    {
        List<Target> rows = targets.get(sha);
        if (rows == null)
        {
            rows = new ArrayList<>();
            targets.put(sha, rows);
        }
        rows.add(target);
    }

    private OutputStream open(final Target target) throws IOException
    {
        final String dir = target.path.substring(0, target.path.lastIndexOf('/'));
        if (target.vfs)
        {
            new info.guardianproject.iocipher.File(dir).mkdirs();
            return new info.guardianproject.iocipher.FileOutputStream(target.path);
        }
        //noinspection ResultOfMethodCallIgnored
        new File(dir).mkdirs();
        return new FileOutputStream(target.path);
    }

    private InputStream read(final Target target) throws IOException
    {
        return target.vfs ? new info.guardianproject.iocipher.FileInputStream(target.path)
                          : new java.io.FileInputStream(target.path);
    }

    private void pinned(final Map<String, Object> line, final long id, final String chatKeyOfPins)
            throws org.json.JSONException
    {
        if (Boolean.TRUE.equals(line.get("pinned")) && chatKeyOfPins != null)
        {
            optArray(optObject(after, "pins"), chatKeyOfPins).put(id);
        }
    }

    /** The type a restored line is kept with: a "/me" line ("action") as an action, as a text that came keeps it. */
    private static int keptType(final Map<String, Object> line)
    {
        return Boolean.TRUE.equals(line.get("action")) ? ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_ACTION.value
                                                       : ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_NORMAL.value;
    }

    /** The contract's reactions as Android keeps them: "me" as -OWN-, every other actor as it came. */
    private static String reactions(final Object value)
    {
        if (!(value instanceof List) || ((List<?>) value).isEmpty())
        {
            return null;
        }
        final JSONArray out = new JSONArray();
        for (final Object item : (List<?>) value)
        {
            final Map<?, ?> r = (Map<?, ?>) item;
            final JSONArray actors = new JSONArray();
            for (final Object actor : (List<?>) r.get("by"))
            {
                actors.put("me".equals(actor) ? HelperMessageReaction.OWN_MARKER : actor);
            }
            try
            {
                out.put(new JSONObject().put("e", r.get("e")).put("p", actors));
            }
            catch (org.json.JSONException ignored)
            {
                // a reaction that does not write is left out
            }
        }
        return out.toString();
    }

    private static long mutedUntil(final Object muted)
    {
        if (muted == null)
        {
            return 0L;
        }
        final long ms = BackupContent.whole(muted);
        return ms == -1 ? ChatMute.FOREVER : ms / 1000L;
    }

    /** A file's name made safe as on receipt: no folder in it, no control characters. */
    private static String safeName(final String name)
    {
        String n = name.replace('/', '_').replace('\\', '_');
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < n.length(); i++)
        {
            final char c = n.charAt(i);
            out.append(c < 0x20 ? '_' : c);
        }
        n = out.toString().trim();
        if (n.isEmpty() || ".".equals(n) || "..".equals(n))
        {
            n = "file";
        }
        return n;
    }

    /** A name no other restored file takes: two files of one name in a chat stay two files. */
    private String uniqueName(final String name)
    {
        final String stem = Long.toHexString(random.nextLong() & Long.MAX_VALUE);
        return stem + "_" + name;
    }

    /** A picture decoded and written again under a new id in the wallpapers' folder; null when it does not decode. */
    private String writePhoto(final byte[] jpeg)
    {
        try
        {
            final Bitmap decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (decoded == null)
            {
                return null;
            }
            final KqPhoto.Encoded encoded = KqPhotoPictures.encode(decoded);
            final byte[] id = new byte[8];
            random.nextBytes(id);
            final String photoId = BackupContent.hex(id).toLowerCase(Locale.ROOT);
            KqPhotoFolder.of(context).write(photoId, encoded.data);
            return photoId;
        }
        catch (Exception e)
        {
            Log.w(TAG, "photo: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** The appearance document in the new database: the look, then the per-chat map with its photos' new ids. */
    private void storeDocument()
    {
        try
        {
            final JSONObject doc = document != null ? new JSONObject(document.toString())
                                                    : KqExchange.applyLook(null, KqExchange.lookOf(null, false), null,
                                                                           null);
            if (chatLooks != null && !chatLooks.isEmpty())
            {
                final JSONObject chats = new JSONObject();
                for (final Map.Entry<String, Object> entry : chatLooks.entrySet())
                {
                    final JSONObject stored = new JSONObject(new String(BackupContent.json(entry.getValue()),
                                                                        StandardCharsets.UTF_8));
                    final String id = chatPhotoIds.get(entry.getKey());
                    if (id != null && KqBackground.PHOTO.equals(stored.optString("kind")))
                    {
                        stored.put("photo", id);
                    }
                    chats.put(entry.getKey(), stored);
                }
                doc.put("chats", chats);
            }
            HelperGeneric.set_g_opts(ProfileAppearance.PROFILE_KEY, doc.toString());
        }
        catch (Exception e)
        {
            Log.w(TAG, "look: " + e.getClass().getSimpleName());
        }
    }

    private static Bitmap scaleDown(final Bitmap source, final int largest)
    {
        final int side = Math.max(source.getWidth(), source.getHeight());
        if (side <= largest)
        {
            return source;
        }
        final float scale = largest / (float) side;
        return Bitmap.createScaledBitmap(source, Math.max(1, Math.round(source.getWidth() * scale)),
                                         Math.max(1, Math.round(source.getHeight() * scale)), true);
    }

    private static JSONObject optObject(final JSONObject parent, final String key) throws org.json.JSONException
    {
        JSONObject child = parent.optJSONObject(key);
        if (child == null)
        {
            child = new JSONObject();
            parent.put(key, child);
        }
        return child;
    }

    private static JSONArray optArray(final JSONObject parent, final String key) throws org.json.JSONException
    {
        JSONArray child = parent.optJSONArray(key);
        if (child == null)
        {
            child = new JSONArray();
            parent.put(key, child);
        }
        return child;
    }
}
