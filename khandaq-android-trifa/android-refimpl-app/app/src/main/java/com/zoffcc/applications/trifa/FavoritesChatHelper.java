package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.widget.ImageView;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.CombinedFriendsAndConferences.COMBINED_IS_FAVORITES;
import static com.zoffcc.applications.trifa.HelperFiletransfer.buildOutgoingFileMessageText;
import static com.zoffcc.applications.trifa.HelperFiletransfer.copy_outgoing_file_to_sdcard_dir;
import static com.zoffcc.applications.trifa.HelperFiletransfer.get_vfs_file_length;
import static com.zoffcc.applications.trifa.HelperGeneric.copy_vfs_file_to_real_file;
import static com.zoffcc.applications.trifa.HelperGeneric.display_toast;
import static com.zoffcc.applications.trifa.HelperGeneric.logI;
import static com.zoffcc.applications.trifa.HelperGeneric.normalize_chat_input_text;
import static com.zoffcc.applications.trifa.HelperMessage.insert_into_message_db;
import static com.zoffcc.applications.trifa.MainActivity.friend_list_fragment;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_TMP_DIR;
import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;
import static com.zoffcc.applications.trifa.MainActivity.tox_friend_delete;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_DATA;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_toxid;
import static com.zoffcc.applications.trifa.ToxVars.TOX_PUBLIC_KEY_SIZE;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/** Built-in local-only "Saved Messages" chat (Избранное). */
final class FavoritesChatHelper
{
    private static final String TAG = "FavoritesChatHelper";
    static final String CHAT_ID = "__KHANDAQ_FAVORITES__";
    /** KHANDAQ (task 14): a file refused for its size or for room, which checkSize says when it is asked to. */
    private static final long REFUSED_WITH_REASON = -2L;
    /**
     * KHANDAQ (task 14): the refusals this thread said (checkedSize), so that the summary of a forward to Saved
     * Messages does not say them a second time. Per thread: the copies of a forward run on SavedMessagesCopy's.
     */
    private static final ThreadLocal<int[]> REFUSALS_SAID = ThreadLocal.withInitial(() -> new int[1]);

    private static final String PREF_SELF_MIGRATED = "favorites_self_contact_migrated_v1";

    /** Opens the line that says whose a forwarded text was. */
    private static final String ORIGIN_MARK = "\u21AA ";
    /** Between the name and the title of the group in that line; in Saved Messages only. */
    private static final String ORIGIN_GROUP = " \u00B7 ";

    /**
     * The texts of a forward (inbox #113), oldest first, each under the line that says whose it was: an arrow and the
     * name. Saved Messages stay on this device, and there the line names the group too; to a person or a group it never
     * does, for it says which groups one is in.
     */
    static final class ForwardText
    {
        static final ForwardText NONE = new ForwardText("", "");

        final String toSaved;
        final String toPeople;

        ForwardText(final String toSaved, final String toPeople)
        {
            this.toSaved = toSaved;
            this.toPeople = toPeople;
        }

        boolean isEmpty()
        {
            return toSaved.trim().isEmpty() || toPeople.trim().isEmpty();
        }
    }

    private FavoritesChatHelper()
    {
    }

    static boolean isFavoritesChat(final String pubkey)
    {
        return CHAT_ID.equalsIgnoreCase(pubkey == null ? "" : pubkey.trim());
    }

    static String displayName(final Context context)
    {
        return context.getString(R.string.favorites_chat_title);
    }

    static CombinedFriendsAndConferences buildListItem()
    {
        final CombinedFriendsAndConferences item = new CombinedFriendsAndConferences();
        item.is_friend = COMBINED_IS_FAVORITES;
        return item;
    }

    static void prependPinnedRow(final List<CombinedFriendsAndConferences> items)
    {
        if (items == null)
        {
            return;
        }

        for (int i = items.size() - 1; i >= 0; i--)
        {
            if (items.get(i).is_friend == COMBINED_IS_FAVORITES)
            {
                items.remove(i);
            }
        }
        items.add(0, buildListItem());
    }

    static void bindListAvatar(final ImageView avatar)
    {
        if (avatar == null)
        {
            return;
        }
        avatar.setImageResource(R.drawable.ic_favorites_chat_avatar);
    }

    static int unreadCount()
    {
        if (orma == null)
        {
            return 0;
        }
        try
        {
            // KHANDAQ (task 48, PWR-03): by index_unread_on_Message, the unread rows of Saved Messages, not those of
            // every chat, as the chat list's count of a person (Message.is_newUnread); Air's list reads it at each of
            // its refreshes (AirRepository).
            return orma.selectFromMessage().tox_friendpubkeyEq(CHAT_ID).is_newUnread().count();
        }
        catch (Exception ignored)
        {
            return 0;
        }
    }

    static void markAllRead()
    {
        if (orma == null)
        {
            return;
        }
        try
        {
            orma.updateMessage().tox_friendpubkeyEq(CHAT_ID).is_new(false).execute();
        }
        catch (Exception ignored)
        {
        }
    }

    static void openChat(final Context context)
    {
        openChat(context, null);
    }

    /**
     * Opens Favorites with {@code fillOutText} pre-filled in the input field (shared text). Not via
     * MessageListActivity.show_messagelist_for_friend: that resolves the pubkey through the native
     * friend lookup, which parses 64 hex characters out of the much shorter CHAT_ID.
     */
    static void openChat(final Context context, final String fillOutText)
    {
        final Intent intent = new Intent(context, MessageListActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        // KHANDAQ (crash fix): openChat is also called from NON-Activity contexts — e.g. add_friend_real
        // passing the app/service context when the user pastes their OWN Tox ID (self-add → open Favorites).
        // startActivity() from a non-Activity context throws "requires the FLAG_ACTIVITY_NEW_TASK flag" and
        // crashed the app. Add NEW_TASK only when the context isn't an Activity, so Activity callers keep
        // their existing task behaviour.
        if (!(context instanceof android.app.Activity))
        {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        if (!TextUtils.isEmpty(fillOutText))
        {
            intent.putExtra("fillouttext", fillOutText);
        }
        intent.putExtra("friendnum", -1L);
        intent.putExtra("friend_pubkey", CHAT_ID);
        context.startActivity(intent);
    }

    static void ensureInitialized(final Context context)
    {
        if (orma == null || context == null)
        {
            return;
        }

        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (prefs.getBoolean(PREF_SELF_MIGRATED, false))
        {
            return;
        }

        try
        {
            final String ownPubkey = ownPublicKeyHex();
            if (ownPubkey != null)
            {
                orma.updateMessage().tox_friendpubkeyEq(ownPubkey).tox_friendpubkey(CHAT_ID).execute();

                try
                {
                    orma.deleteFromFriendList().tox_public_key_stringEq(ownPubkey).execute();
                }
                catch (Exception ignored)
                {
                }

                final long friendnum = tox_friend_by_public_key__wrapper(ownPubkey);
                if (friendnum >= 0)
                {
                    try
                    {
                        tox_friend_delete(friendnum);
                    }
                    catch (Exception ignored)
                    {
                    }
                }

                prefs.edit().putBoolean(PREF_SELF_MIGRATED, true).apply();
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static long sendTextMessage(final String rawText, final boolean updateMessageView)
    {
        return sendTextMessage(rawText, updateMessageView, null);
    }

    /**
     * As above; {@code captionId}, an album caption's tag (MediaAlbum) or the tag of the line of a forwarded file
     * (ForwardLine), is kept as the note's msgV3 id.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): a note holds up to 4096 characters, as a message does; a longer
     * text is kept as several notes, in order, a second apart, the head (a reply's header, a forward's header lines)
     * in the first. Returns the row of the last note, or -1 when one could not be written (the rest are not).
     */
    static long sendTextMessage(final String rawText, final boolean updateMessageView, final String captionId)
    {
        if (orma == null)
        {
            return -1L;
        }

        // KHANDAQ (0.2.56): a note stays on this device, so no Tox limit applies and the whole text is kept,
        // as the send path expects (#14). It was cut at TOX_MSGV3_MAX_MESSAGE_LENGTH bytes, so a long paste
        // into Saved Messages lost its end without a word.
        final String msg = normalize_chat_input_text(rawText);
        if (TextUtils.isEmpty(msg))
        {
            return -1L;
        }

        final List<int[]> notes = MessageSplitter.textRanges(msg, MessageSplitter.headChars(msg),
                                                             MessageSplitter.TEXT_LIMIT_CHARS);
        // As the texts to a person: after the note kept before, so a text forwarded right after sorts after them all.
        final long first = DirectTextStamps.OUTGOING.firstSentTimestamp(CHAT_ID, notes.size(), System.currentTimeMillis());
        long rowId = -1L;
        for (int i = 0; i < notes.size(); i++)
        {
            rowId = writeNote(msg.substring(notes.get(i)[0], notes.get(i)[1]),
                              MessageSplitter.partSentTimestamp(first, i), updateMessageView,
                              (notes.size() == 1) ? captionId : null);
            if (rowId <= 0)
            {
                break;
            }
        }
        refreshChatList();
        return rowId;
    }

    /** One note of Saved Messages, kept at {@code now}; its row, or -1. */
    private static long writeNote(final String msg, final long now, final boolean updateMessageView,
                                  final String captionId)
    {
        final Message m = new Message();
        m.tox_friendpubkey = CHAT_ID;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.state = 1;
        m.sent_timestamp = now;
        m.sent_timestamp_ms = now;
        m.rcvd_timestamp = now / 1000L;
        m.rcvd_timestamp_ms = now;
        m.read = true;
        m.is_new = false;
        m.text = msg;
        m.message_id = 1;
        m.msg_version = 0;
        m.resend_count = 1;
        m.sent_push = 0;
        // KHANDAQ (15.12.2026, inbox #171): or the tag of the line of a forwarded file kept here.
        m.msg_idv3_hash = ForwardLine.isChosenTextId(captionId) ? captionId : "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";

        return insert_into_message_db(m, updateMessageView);
    }

    /** Local-only file/voice note — no Tox file transfer. */
    static long sendLocalOutgoingFile(final Context context, final String filepath, final String filename,
                                      long fileSize, final boolean updateMessageView)
    {
        return sendLocalOutgoingFile(context, filepath, filename, fileSize, updateMessageView, true);
    }

    /**
     * As above; {@code sayRefusal} false for a caller that says the outcome of several files itself
     * (sharing into Saved Messages), so a file over the limit is not said twice.
     */
    static long sendLocalOutgoingFile(final Context context, final String filepath, final String filename,
                                      final long fileSize, final boolean updateMessageView, final boolean sayRefusal)
    {
        final long size = checkedSize(context, filepath, filename, fileSize, sayRefusal);
        if (size < 1L)
        {
            return -1L;
        }
        return copyAndWrite(context, filepath, filename, size, updateMessageView,
                            () -> HelperFileReply.takeForDirectFile(CHAT_ID));
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 4): {@link #sendLocalOutgoingFile} for a file the person picked and
     * sent in Saved Messages. On the main thread the checks stay here, so a refusal is said at once, and the copy with
     * its row goes to SavedMessagesCopy, with the reply the send took and the item of an album it was written for
     * (MediaAlbumSend.writing): 0 then, and the row comes once the copy is complete. A copy that fails says so in the
     * words of a share to Saved Messages. Off the main thread it is {@link #sendLocalOutgoingFile}.
     */
    static long sendPickedFile(final Context context, final String filepath, final String filename,
                               final long fileSize, final boolean updateMessageView)
    {
        if (!SavedMessagesCopy.onMainThread())
        {
            return sendLocalOutgoingFile(context, filepath, filename, fileSize, updateMessageView, true);
        }
        final long size = checkedSize(context, filepath, filename, fileSize, true);
        if (size < 1L)
        {
            return -1L;
        }
        final String reply = HelperFileReply.takeForDirectFile(CHAT_ID);
        final String[] item = MediaAlbumSend.writingItem();
        final Context app = context.getApplicationContext();
        SavedMessagesCopy.start(
                () -> MediaAlbumSend.writing(item, () -> copyAndWrite(app, filepath, filename, size, updateMessageView,
                                                                      () -> reply)),
                () -> AirComposerNotice.say(app.getString(R.string.share_saving_to_favorites), false),
                rowId -> {
                    if (rowId <= 0L)
                    {
                        AirComposerNotice.say(copyFailedWords(app, 1, 1), true);
                    }
                });
        return 0L;
    }

    /**
     * The size of a file that may be kept here, or -1 when it may not: no profile, no name, a size nobody knows, over
     * the limit, or (task 14, section 2) no room for its copy; {@code sayRefusal} says the last two.
     */
    private static long checkedSize(final Context context, final String filepath, final String filename,
                                    final long fileSize, final boolean sayRefusal)
    {
        final long size = checkSize(context, filepath, filename, fileSize, sayRefusal);
        if ((size == REFUSED_WITH_REASON) && sayRefusal)
        {
            REFUSALS_SAID.get()[0]++;
        }
        return Math.max(-1L, size);
    }

    /** As {@link #checkedSize}, {@link #REFUSED_WITH_REASON} for a refusal for size or room. */
    private static long checkSize(final Context context, final String filepath, final String filename,
                                  final long fileSize, final boolean sayRefusal)
    {
        if ((orma == null) || (context == null) || TextUtils.isEmpty(filename))
        {
            logI(TAG, "sendLocalOutgoingFile:invalid args");
            return -1L;
        }

        final long size = (fileSize < 1L) ? resolveSourceFileSize(context, filepath, filename) : fileSize;
        if (size < 1L)
        {
            logI(TAG, "sendLocalOutgoingFile:unknown size path=" + filepath + " name=" + filename);
            return -1L;
        }

        if (size > FT_OUTGOING_FILESIZE_FRIEND_MAX_TOTAL)
        {
            if (sayRefusal)
            {
                // Task 14: the name, the size and the limit on a sheet, as for a file sent to a person.
                OutgoingFileLimit.tellOne(context, filename, size, false);
            }
            return REFUSED_WITH_REASON;
        }
        final String outgoing = SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
        final boolean noRoom = sayRefusal
                               ? OutgoingFileLimit.tellIfNoSpace(context, filename, size, outgoing, false)
                               : OutgoingFileLimit.noSpace(size, OutgoingFileLimit.freeBytes(outgoing));
        return noRoom ? REFUSED_WITH_REASON : size;
    }

    /** The copy into the outgoing folder and its row, with the reply {@code reply} gives once the copy is there. */
    private static long copyAndWrite(final Context context, final String filepath, final String filename,
                                     final long size, final boolean updateMessageView, final Supplier<String> reply)
    {
        final MessageListActivity.outgoing_file_wrapped wrapped =
                copy_outgoing_file_to_sdcard_dir(filepath, filename, size);
        if (wrapped == null)
        {
            logI(TAG, "sendLocalOutgoingFile:copy failed path=" + filepath + " name=" + filename);
            return -1L;
        }

        final long rowId = insertLocalOutgoingFileMessage(context, wrapped, updateMessageView, reply.get());
        logI(TAG, "sendLocalOutgoingFile:done rowId=" + rowId + " file=" + wrapped.filename_wrapped
                + " bytes=" + wrapped.file_size_wrapped);
        return rowId;
    }

    private static long insertLocalOutgoingFileMessage(final Context context,
                                                       final MessageListActivity.outgoing_file_wrapped wrapped,
                                                       final boolean updateMessageView, @Nullable final String reply)
    {
        final java.io.File storedFile = new java.io.File(wrapped.filepath_wrapped, wrapped.filename_wrapped);
        final String fullPath = storedFile.getAbsolutePath();

        final FileDB fileDb = new FileDB();
        fileDb.kind = TOX_FILE_KIND_DATA.value;
        fileDb.direction = TRIFA_FT_DIRECTION_OUTGOING.value;
        fileDb.tox_public_key_string = CHAT_ID;
        fileDb.path_name = wrapped.filepath_wrapped;
        fileDb.file_name = wrapped.filename_wrapped;
        fileDb.filesize = wrapped.file_size_wrapped;
        fileDb.is_in_VFS = false;
        final long filedbId = orma.insertIntoFileDB(fileDb);
        if (filedbId <= 0L)
        {
            return -1L;
        }

        // KHANDAQ (task 50, docs/LONG-TEXTS.md section 5): after the last note of a text kept right before it, which
        // may say a second to come, as a file of ours to a person (DirectTextStamps); a note kept next goes after it.
        final long now = DirectTextStamps.OUTGOING.fileSentTimestamp(CHAT_ID, System.currentTimeMillis());
        final Message m = new Message();
        m.tox_friendpubkey = CHAT_ID;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.filetransfer_id = -1;
        m.filedb_id = filedbId;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.ft_accepted = true;
        m.ft_outgoing_started = true;
        m.ft_outgoing_queued = false;
        m.filename_fullpath = fullPath;
        m.sent_timestamp = now;
        m.sent_timestamp_ms = now;
        m.rcvd_timestamp = now / 1000L;
        m.rcvd_timestamp_ms = now;
        m.read = true;
        m.is_new = false;
        m.text = buildOutgoingFileMessageText(context, wrapped.filename_wrapped, wrapped.file_size_wrapped);
        m.storage_frame_work = false;
        m.sent_push = 0;
        m.filetransfer_kind = TOX_FILE_KIND_DATA.value;
        m.message_id = 1;
        m.msg_version = 0;
        m.resend_count = 1;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        // KHANDAQ (owner, 28.11): a file kept here with the reply bar open answers what the bar quotes, as one sent.
        m.reply_header = reply;
        // KHANDAQ (owner task 4): an album's item kept here takes its tagged id (MediaAlbumSend.writing).
        if (MediaAlbumSend.writingItemId() != null)
        {
            m.ft_id_anchor_hex = MediaAlbumSend.writingItemId().toUpperCase(java.util.Locale.ROOT);
        }

        final long rowId = insert_into_message_db(m, updateMessageView);
        refreshChatList();
        return rowId;
    }

    private static long resolveSourceFileSize(final Context context, final String filepath, final String filename)
    {
        if (TextUtils.isEmpty(filepath))
        {
            return -1L;
        }

        try
        {
            if (filepath.startsWith("content:"))
            {
                final android.net.Uri uri = android.net.Uri.parse(filepath);
                final androidx.documentfile.provider.DocumentFile documentFile =
                        androidx.documentfile.provider.DocumentFile.fromSingleUri(context, uri);
                if (documentFile != null)
                {
                    return documentFile.length();
                }
            }
            else if (filepath.startsWith("file:"))
            {
                // KHANDAQ (#crop-send): the in-app photo editor (uCrop) hands us a file:// URI
                // (file:///data/.../cache/edit_crop_*.jpg). new File("file://...") is not a real path, so
                // size came back < 1 and sendLocalOutgoingFile aborted with "unknown size" — the EDITED
                // photo silently never appeared in the Saved chat. Resolve the real filesystem path.
                final String realPath = android.net.Uri.parse(filepath).getPath();
                if (!TextUtils.isEmpty(realPath))
                {
                    final java.io.File file = new java.io.File(realPath);
                    if (file.isFile())
                    {
                        return file.length();
                    }
                }
            }
            else
            {
                java.io.File file = new java.io.File(filepath, filename);
                if (!file.isFile())
                {
                    file = new java.io.File(filepath);
                }
                if (file.isFile())
                {
                    return file.length();
                }
            }
        }
        catch (Exception ignored)
        {
        }

        return -1L;
    }

    static boolean shouldRefreshFavoritesMessageView()
    {
        return (MainActivity.message_list_activity != null)
                && isFavoritesChat(MainActivity.message_list_activity.get_friend_pubkey());
    }

    static void forwardTextToFavorites(final Context context, final String text)
    {
        if (TextUtils.isEmpty(text))
        {
            return;
        }

        // KHANDAQ (wave 1, 30.11.2026): a forward from Saved Messages to itself shows in the chat on screen.
        final long rowId = sendTextMessage(text, shouldRefreshFavoritesMessageView());
        if (rowId > 0)
        {
            display_toast(context.getString(R.string.forward_to_favorites_done), false, 300);
        }
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): the text of the message {@code id} as a forward sends it (AirForwardSend), under the
     * one header the clients write (AirForward.write, tools/forwards/forward_vectors.json, "writes"): the name its author
     * gave themselves, the label of their key, the word for nobody, or no header at all; the group in Saved Messages
     * only (KHANDAQ, 02.12.2026, inbox #113). {@link ForwardText#NONE} for a file, a message deleted meanwhile, or one
     * without words. KHANDAQ (inbox #122): one message at a time: each goes as a message of its own, never joined to
     * the others of a forward.
     */
    static ForwardText forwardText(final Context context, final long id, final boolean direct)
    {
        if (orma == null)
        {
            return ForwardText.NONE;
        }
        // KHANDAQ (task 25, decision 5): the line of a forward and a service line in the words every client reads.
        final Context wire = WireWords.context(context);
        final String nobody = wire.getString(R.string.chat_forwarded_noname);
        try
        {
            final ForwardRow row = direct ? directRow(orma.selectFromMessage().idEq(id).get(0))
                                          : groupRow(wire, orma.selectFromGroupMessage().idEq(id).get(0));
            if (row == null)
            {
                return ForwardText.NONE;
            }
            final String toSaved = row.written(true, nobody);
            final String toPeople = row.written(false, nobody);
            return new ForwardText((toSaved == null) ? "" : toSaved, (toPeople == null) ? "" : toPeople);
        }
        catch (Exception ignored)
        {
            // A message deleted meanwhile is left out.
            return ForwardText.NONE;
        }
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): the line a forward of the file {@code file}
     * sends with it, into Saved Messages and to people: the header a forward of a text of its row writes (as
     * {@link #forwardText}), then {@code words}, the caption of a picture or an album (null for none);
     * {@code line}, the row of the line it came with here, null for none. "" for no line: a file of our own goes
     * into Saved Messages with its caption alone, as before.
     */
    static ForwardText forwardLine(final Context context, final Object file, @Nullable final Object line,
                                   @Nullable final String words)
    {
        final Context wire = WireWords.context(context);
        final String nobody = wire.getString(R.string.chat_forwarded_noname);
        try
        {
            final String said = (line instanceof Message)
                                ? GroupMentionHelper.cleanForClipboard(((Message) line).text)
                                : (line instanceof GroupMessage)
                                  ? NameRules.withoutKeyTagIsolates(
                                          GroupMessageLayoutHelper.plainTextForMessage(wire, (GroupMessage) line))
                                  : null;
            final ForwardRow row = (file instanceof Message) ? directRow((Message) file, said)
                                                             : groupRow(wire, (GroupMessage) file, said);
            final String toSaved = row.line(true, nobody, words);
            final String toPeople = row.line(false, nobody, words);
            return new ForwardText((toSaved == null) ? "" : toSaved, (toPeople == null) ? "" : toPeople);
        }
        catch (Exception ignored)
        {
            return ForwardText.NONE;
        }
    }

    static void forwardSelectedDirectMessages(final Context context)
    {
        forwardFromIds(context, MainActivity.selected_messages_text_only, true);
    }

    static void forwardSelectedGroupMessages(final Context context)
    {
        forwardFromIds(context, MainActivity.selected_group_messages_text_only, false);
    }

    private static void forwardFromIds(final Context context, final List<Long> ids, final boolean direct)
    {
        if (ids == null || ids.isEmpty() || orma == null)
        {
            return;
        }

        final ArrayList<Long> sorted = new ArrayList<>(ids);
        Collections.sort(sorted, new Comparator<Long>()
        {
            @Override
            public int compare(final Long o1, final Long o2)
            {
                return o1.compareTo(o2);
            }
        });

        final String nobody = WireWords.context(context).getString(R.string.chat_forwarded_noname);
        final StringBuilder sb = new StringBuilder();
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 4): the files are copied off the main thread, after the loop.
        final List<Object> files = new ArrayList<>();
        final boolean refreshUi = shouldRefreshFavoritesMessageView();
        final Iterator<Long> it = sorted.iterator();
        while (it.hasNext())
        {
            try
            {
                final long id = it.next();
                if (direct)
                {
                    final Message message = orma.selectFromMessage().idEq(id).get(0);
                    if (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                    {
                        files.add(message);
                        continue;
                    }
                    final ForwardRow row = directRow(message);
                    appendForwardText(sb, row == null ? null : row.written(true, nobody));
                }
                else
                {
                    final GroupMessage groupMessage = orma.selectFromGroupMessage().idEq(id).get(0);
                    if (groupMessage.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                    {
                        files.add(groupMessage);
                        continue;
                    }
                    // KHANDAQ (owner, 30.11.2026): a service line goes as it is shown, not as it is stored (groupRow).
                    final ForwardRow row = groupRow(context, groupMessage);
                    appendForwardText(sb, row == null ? null : row.written(true, nobody));
                }
            }
            catch (Exception ignored)
            {
            }
        }

        final String text = sb.toString();
        if (files.isEmpty())
        {
            forwarded(context, text, 0, 0, 0);
        }
        else
        {
            // The text goes after the files, as before: once they are copied, on the main thread.
            final Context app = context.getApplicationContext();
            // A file over the limit or without room is said with its reason as it is refused: the summary leaves it
            // out.
            final int[] refusalsSaid = {0};
            SavedMessagesCopy.start(() -> {
                long saved = 0L;
                for (final Object row : files)
                {
                    final int saidBefore = REFUSALS_SAID.get()[0];
                    final boolean done = (row instanceof Message)
                                         ? forwardDirectMessageFileToFavorites(app, (Message) row, refreshUi)
                                         : forwardGroupMessageFileToFavorites(app, (GroupMessage) row, refreshUi);
                    saved += done ? 1L : 0L;
                    refusalsSaid[0] += (!done && (REFUSALS_SAID.get()[0] > saidBefore)) ? 1 : 0;
                }
                return saved;
            }, () -> AirComposerNotice.say(app.getString(R.string.share_saving_to_favorites), false),
                                    saved -> forwarded(app, text, (int) Math.max(0L, saved),
                                                       files.size() - refusalsSaid[0], files.size()));
        }

        ids.clear();
    }

    /**
     * A forward to Saved Messages is over: its sound once, its text after its files, and (task 14) the files that
     * could not be copied said in the words of a share to Saved Messages; {@code unsaid} of the {@code files} were not
     * said as they were refused. Main thread.
     */
    private static void forwarded(final Context context, final String text, final int savedFiles, final int unsaid,
                                  final int files)
    {
        // KHANDAQ (sounds, 29.11): a forward of many messages at once is one send: message_out, once.
        if ((text.length() > 0) || (savedFiles > 0))
        {
            KhandaqSounds.messageSent();
        }
        if (text.length() > 0)
        {
            forwardTextToFavorites(context, text);
        }
        else if (savedFiles > 0)
        {
            display_toast(context.getString(R.string.forward_to_favorites_done), false, 300);
        }
        if (savedFiles < unsaid)
        {
            AirComposerNotice.say(copyFailedWords(context, unsaid - savedFiles, files), true);
        }
    }

    /** "Could not save 1 of 3 files to Saved Messages": the words a share to Saved Messages says (task 14). */
    static String copyFailedWords(final Context context, final int failed, final int files)
    {
        return context.getString(R.string.share_favorites_failed, failed, files);
    }

    /** A text of a forward after those before it, an empty line between two; nothing for none. */
    private static void appendForwardText(final StringBuilder sb, @Nullable final String piece)
    {
        if (TextUtils.isEmpty(piece))
        {
            return;
        }
        if (sb.length() > 0)
        {
            sb.append("\n\n");
        }
        sb.append(piece);
    }

    /** KHANDAQ (02.12.2026, inbox #113): what a forward needs to know of a text to write its header. */
    private static final class ForwardRow
    {
        final AirForward.Where from;
        final boolean ours;
        final String ownName;
        final boolean confirmed;
        final String authorLabel;
        final String text;
        @Nullable
        final String groupTitle;

        ForwardRow(final AirForward.Where from, final boolean ours, final String ownName, final boolean confirmed,
                   final String authorLabel, final String text, @Nullable final String groupTitle)
        {
            this.from = from;
            this.ours = ours;
            this.ownName = ownName;
            this.confirmed = confirmed;
            this.authorLabel = authorLabel;
            this.text = text;
            this.groupTitle = groupTitle;
        }

        /** The text under its header, into Saved Messages or to people; null for one without words. */
        @Nullable
        String written(final boolean toSaved, final String nobody)
        {
            // A line an older version kept in Saved Messages with the title of a group or a nickname of this device
            // alone says nobody when it goes to people (withoutGroupTitles).
            // KHANDAQ (task 27, docs/DESIGN-emoji.md): without the removed emoji; words with nothing left go as none.
            final String said = KhandaqEmojiShown.typed(
                    !toSaved && from == AirForward.Where.SAVED ? withoutGroupTitles(text, nobody) : text);
            if (KhandaqEmojiRules.isBlank(said))
            {
                return null;
            }
            return AirForward.write(from, ours, ownName, confirmed, authorLabel, said, toSaved, groupTitle, nobody);
        }

        /**
         * KHANDAQ (inbox #171): the line of a file of this row, {@link #text} the line it came with (null for none),
         * into Saved Messages or to people, with {@code words} after its header; null for no line.
         */
        @Nullable
        String line(final boolean toSaved, final String nobody, @Nullable final String words)
        {
            final String said = (text == null) ? null
                                               : !toSaved && from == AirForward.Where.SAVED
                                                 ? withoutGroupTitles(text, nobody) : text;
            final String written = AirForward.writeLine(from, ours, ownName, confirmed, authorLabel, said,
                                                        (words == null) ? "" : words, toSaved, groupTitle, nobody);
            return (AirForward.ofLine(written) == null) ? null : written;
        }
    }

    /**
     * A text of the conversation with one person or of Saved Messages, every row of which is ours; null for a file.
     * KHANDAQ (docs/NAMES.md §1): ours goes under our own name, theirs under the name they gave themselves, cleaned,
     * never the nickname they have on this device only.
     */
    @Nullable
    private static ForwardRow directRow(final Message m)
    {
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return null;
        }
        return directRow(m, GroupMentionHelper.cleanForClipboard(m.text));
    }

    /** KHANDAQ (inbox #171): a row of the chat with one person or of Saved Messages, saying {@code text}. */
    private static ForwardRow directRow(final Message m, @Nullable final String text)
    {
        final boolean saved = isFavoritesChat(m.tox_friendpubkey);
        final boolean ours = saved || m.direction == 1;
        return new ForwardRow(saved ? AirForward.Where.SAVED : AirForward.Where.PERSON, ours,
                              ours ? TRIFAGlobals.global_my_name : AirTranscript.contactsOwnName(m.tox_friendpubkey),
                              true, NameRules.withoutKeyTagIsolates(HelperFriend.contact_fallback_label(m.tox_friendpubkey)),
                              text, null);
    }

    /**
     * A text of a group, a service line as it is shown (#450); null for a file. KHANDAQ (inbox #65, 29.11.2026; iOS
     * #342): an entry the chat shows as of an author not confirmed (KQ-03) goes as of nobody, as a reply to it names
     * nobody, and so does a service line, which no member wrote.
     */
    @Nullable
    private static ForwardRow groupRow(final Context context, final GroupMessage row)
    {
        if (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            return null;
        }
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 4): a whole goes in its whole words, by any of its parts.
        final GroupMessage m = GroupWholeShown.whole(row);
        return groupRow(context, m,
                        NameRules.withoutKeyTagIsolates(GroupMessageLayoutHelper.plainTextForMessage(context, m)));
    }

    /** KHANDAQ (inbox #171): a row of a group, saying {@code text}. */
    private static ForwardRow groupRow(final Context context, final GroupMessage m, @Nullable final String text)
    {
        final boolean ours = m.direction == 1;
        return new ForwardRow(AirForward.Where.GROUP, ours, ours ? ourNameIn(m) : HelperGroup.own_author_name(m),
                              AirTranscript.authorConfirmed(m),
                              NameRules.withoutKeyTagIsolates(HelperFriend.member_fallback_label(m.tox_group_peer_pubkey)),
                              text, groupTitle(m.group_identifier));
    }

    /** The name we go by in the group of {@code m}; "" when there is none to ask (no toxcore in a unit test). */
    private static String ourNameIn(final GroupMessage m)
    {
        try
        {
            return HelperGroup.group_entry_author_name(m.group_identifier, m.tox_group_peer_pubkey,
                                                       m.tox_group_peername);
        }
        catch (Throwable ignored)
        {
            return "";
        }
    }

    private static String groupTitle(final String groupIdentifier)
    {
        try
        {
            final String title = HelperGroup.get_effective_group_title(-1, groupIdentifier);
            return (title == null || title.trim().isEmpty()) ? null : title.trim();
        }
        catch (Exception ignored)
        {
            return null;
        }
    }

    /**
     * The words of a message of Saved Messages as they go to people: no line of origin in them names a group, and one
     * that may says {@code nobody}, this device's word for a header that names nobody (inbox #113).
     */
    private static String withoutGroupTitles(final String words, final String nobody)
    {
        if (words == null || !words.contains(ORIGIN_MARK))
        {
            return words;
        }
        final Set<String> titles = new HashSet<>();
        for (final GroupDB group : orma.selectFromGroupDB().toList())
        {
            final String title = groupTitle(group.group_identifier);
            if (title != null)
            {
                titles.add(title);
            }
        }
        final Set<String> contacts = new HashSet<>();
        final Set<String> nicknames = new HashSet<>();
        for (final FriendList friend : orma.selectFromFriendList().toList())
        {
            contacts.add(HelperFriend.clean_friend_name(friend.name, friend.tox_public_key_string));
            nicknames.add(NameRules.sanitizeIncomingName(friend.alias_name));
        }
        // A member whom a group had no name for went by the nickname the contact has here.
        final Set<String> people = new HashSet<>();
        for (final GroupPeerDB peer : orma.selectFromGroupPeerDB().toList())
        {
            people.add(HelperGroup.clean_group_peer_name(peer.peer_name, peer.tox_group_peer_pubkey));
        }
        people.removeAll(nicknames);
        people.addAll(contacts);
        contacts.remove("");
        people.remove("");
        return withoutGroupTitles(words, titles, contacts, people, nobody);
    }

    /**
     * As above. A line of origin opens the text, stands under another one, or comes after the empty line between two
     * messages of one forward, and has words under it; any other line is what the person wrote. "Who · group" goes as
     * "who" when one of {@code people}, the contacts and the members of the groups by their own names, is called so. A
     * line of one name may be of a person, or of a group whose author had no name, and that group may be called otherwise
     * by now: it goes when one of {@code contacts} is called so. The label of a key ("Member #A1B2C3") goes as it is.
     * Any other line goes as {@code nobody}, so that the words under it stay of somebody else (inbox #113): a name
     * nobody has now may be a nickname a contact had here, which an older version wrote.
     */
    static String withoutGroupTitles(final String words, final Set<String> titles, final Set<String> contacts,
                                     final Set<String> people, final String nobody)
    {
        final String[] lines = words.split("\n", -1);
        final StringBuilder kept = new StringBuilder(words.length());
        boolean originComes = true;
        for (int i = 0; i < lines.length; i++)
        {
            String line = lines[i];
            final boolean origin = originComes && line.startsWith(ORIGIN_MARK) && wordsFollow(lines, i + 1);
            originComes = origin || line.trim().isEmpty();
            if (origin)
            {
                final String named = nameIn(line);
                if (!contacts.contains(named) && !AirForward.isLabel(named))
                {
                    final int group = titles.contains(named) ? -1
                                      : line.indexOf(ORIGIN_GROUP, ORIGIN_MARK.length());
                    final String who = group < 0 ? "" : nameIn(line.substring(0, group));
                    line = group >= 0 && (people.contains(who) || AirForward.isLabel(who)) ? line.substring(0, group)
                                                                                           : ORIGIN_MARK + nobody;
                }
            }
            kept.append(line);
            if (i + 1 < lines.length)
            {
                kept.append('\n');
            }
        }
        return kept.toString();
    }

    private static boolean wordsFollow(final String[] lines, final int from)
    {
        for (int i = from; i < lines.length; i++)
        {
            if (!lines[i].trim().isEmpty())
            {
                return true;
            }
        }
        return false;
    }

    /** What a line of origin names. */
    private static String nameIn(final String originLine)
    {
        return originLine.substring(ORIGIN_MARK.length()).replace(String.valueOf(NameRules.FSI), "")
                         .replace(String.valueOf(NameRules.PDI), "").trim();
    }

    static boolean forwardDirectMessageFileToFavorites(final Context context, final Message message,
                                                             final boolean refreshUi)
    {
        final LocalFileSource source = resolveDirectMessageFileSource(message);
        if (source == null)
        {
            return false;
        }
        return sendLocalOutgoingFile(context, source.path, source.name, source.size, refreshUi) > 0L;
    }

    static boolean forwardGroupMessageFileToFavorites(final Context context, final GroupMessage message,
                                                              final boolean refreshUi)
    {
        final LocalFileSource source = resolveGroupMessageFileSource(message);
        if (source == null)
        {
            return false;
        }
        return sendLocalOutgoingFile(context, source.path, source.name, source.size, refreshUi) > 0L;
    }

    /**
     * KHANDAQ (inbox #122): the file of {@code row} (a Message or a GroupMessage) as a forward sends it: a file on the
     * disk under the name it has in the chat, read once for every chat it goes to. One kept in the encrypted store is
     * copied out first, into a folder of its own. Null when it is not here. Not on the main thread.
     */
    @Nullable
    static java.io.File forwardFile(final Object row)
    {
        final LocalFileSource source;
        final String name;
        if (row instanceof Message)
        {
            final Message message = (Message) row;
            source = resolveDirectMessageFileSource(message);
            name = directForwardName(message);
        }
        else if (row instanceof GroupMessage)
        {
            final GroupMessage message = (GroupMessage) row;
            source = resolveGroupMessageFileSource(message);
            name = groupForwardName(message);
        }
        else
        {
            return null;
        }
        if (source == null)
        {
            return null;
        }
        final java.io.File file = new java.io.File(source.path, source.name);
        final String safe = TextUtils.isEmpty(name) ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (safe.isEmpty() || safe.equals(source.name) || safe.startsWith(".") || !isTempCopy(file))
        {
            // A file of its own on the disk goes as it is, and stays where it is.
            return file;
        }
        // A copy out of the encrypted store is named after its hash: it goes under the name it has in the chat.
        final java.io.File folder = new java.io.File(SD_CARD_TMP_DIR, "fwd_" + System.nanoTime());
        final java.io.File named = new java.io.File(folder, safe);
        return (folder.mkdirs() && file.renameTo(named)) ? named : file;
    }

    /**
     * KHANDAQ (15.12.2026, DESIGN-forward-multi.md section 3): the name a file of a person's chat is forwarded under:
     * the one it came with or went out under, which the first line of its message's text keeps ("name\nN bytes"),
     * never the one this device keeps it under (a name taken already is kept with "_", letters and digits and its
     * extension after it: HelperFiletransfer.get_incoming_filetransfer_local_filename), by the rule of forwardName. A
     * group's file: groupForwardName.
     */
    @Nullable
    static String directForwardName(final Message message)
    {
        return forwardName(HelperFiletransfer.display_name_from_message_text(message.text), directFileName(message));
    }

    /**
     * KHANDAQ (MSG-24, DESIGN-forward-multi.md section 3): the name a file of a group is forwarded under: the one a
     * member's file came with (GroupMessage.file_name_came, kept since schema step 10254), never the one this device
     * keeps it under, by the rule of forwardName; one of ours, and a member's that came before that step, under the
     * name it is kept under, as before. Its text cannot say it: a voice note's text is "Voice message".
     */
    @Nullable
    static String groupForwardName(final GroupMessage message)
    {
        final String kept = !TextUtils.isEmpty(message.file_name) ? message.file_name
                                                                  : lastSegment(message.filename_fullpath);
        return forwardName(message.file_name_came, kept);
    }

    /**
     * KHANDAQ (15.12.2026): cameWith, the name a file came with, unless it is empty, "." or could step out of a folder
     * ("/", "\" or ".."): then kept, the name it is kept under here; as the desktop's Air::forwardFileName and the
     * forwardFileName of iOS.
     */
    @Nullable
    static String forwardName(@Nullable final String cameWith, @Nullable final String kept)
    {
        if ((cameWith == null) || cameWith.isEmpty() || ".".equals(cameWith) || cameWith.contains("/")
            || cameWith.contains("\\") || cameWith.contains(".."))
        {
            return kept;
        }
        return cameWith;
    }

    /** Whether {@code file} is a copy this helper made out of the encrypted store (in SD_CARD_TMP_DIR itself). */
    private static boolean isTempCopy(final java.io.File file)
    {
        if (TextUtils.isEmpty(SD_CARD_TMP_DIR) || (file.getParentFile() == null))
        {
            return false;
        }
        try
        {
            return file.getParentFile().getCanonicalPath().equals(new java.io.File(SD_CARD_TMP_DIR).getCanonicalPath());
        }
        catch (java.io.IOException e)
        {
            return false;
        }
    }

    @Nullable
    private static String directFileName(final Message message)
    {
        if (!TextUtils.isEmpty(message.filename_fullpath))
        {
            return lastSegment(message.filename_fullpath);
        }
        try
        {
            return orma.selectFromFileDB().idEq(message.filedb_id).get(0).file_name;
        }
        catch (Exception ignored)
        {
            return null;
        }
    }

    @Nullable
    private static String lastSegment(@Nullable final String path)
    {
        if (TextUtils.isEmpty(path))
        {
            return null;
        }
        final int slash = path.lastIndexOf('/');
        return (slash >= 0) ? path.substring(slash + 1) : path;
    }

    private static final class LocalFileSource
    {
        final String path;
        final String name;
        final long size;

        LocalFileSource(final String path, final String name, final long size)
        {
            this.path = path;
            this.name = name;
            this.size = size;
        }
    }

    private static LocalFileSource resolveDirectMessageFileSource(final Message message)
    {
        if (message == null)
        {
            return null;
        }

        if (!TextUtils.isEmpty(message.filename_fullpath))
        {
            final java.io.File file = new java.io.File(message.filename_fullpath);
            if (file.isFile() && file.length() > 0L)
            {
                return new LocalFileSource(file.getParent(), file.getName(), file.length());
            }
        }

        if (message.filedb_id > 0L)
        {
            try
            {
                final FileDB fileDb = orma.selectFromFileDB().idEq(message.filedb_id).get(0);
                return resolveStoredFileSource(fileDb.path_name, fileDb.file_name, fileDb.filesize);
            }
            catch (Exception ignored)
            {
            }
        }

        return null;
    }

    private static LocalFileSource resolveGroupMessageFileSource(final GroupMessage message)
    {
        if (message == null)
        {
            return null;
        }

        if (!TextUtils.isEmpty(message.filename_fullpath))
        {
            final java.io.File file = new java.io.File(message.filename_fullpath);
            if (file.isFile() && file.length() > 0L)
            {
                return new LocalFileSource(file.getParent(), file.getName(), file.length());
            }
        }

        // KHANDAQ (P0, 0.2.112): only in its folder (HelperFiletransfer.stored_name_of).
        final String name = HelperFiletransfer.stored_name_of(message.path_name, message.file_name,
                                                              message.filename_fullpath, "forward");
        return (name == null) ? null : resolveStoredFileSource(message.path_name, name, message.filesize);
    }

    private static LocalFileSource resolveStoredFileSource(final String pathName, final String fileName,
                                                           final long expectedSize)
    {
        if (TextUtils.isEmpty(pathName) || TextUtils.isEmpty(fileName))
        {
            return null;
        }
        // KHANDAQ (P0, 0.2.112): a stored file is read only in its folder.
        if (HelperFiletransfer.stored_path_or_null(pathName, fileName, "resolveStoredFileSource") == null)
        {
            return null;
        }

        final long actualSize = get_vfs_file_length(pathName, fileName);
        if (actualSize < 1L)
        {
            return null;
        }
        if ((expectedSize > 0L) && (actualSize < expectedSize))
        {
            return null;
        }

        if (VFS_ENCRYPT)
        {
            final String tmpName = copy_vfs_file_to_real_file(pathName, fileName, SD_CARD_TMP_DIR, "_fav");
            if (TextUtils.isEmpty(tmpName))
            {
                return null;
            }
            java.io.File tmpFile = new java.io.File(SD_CARD_TMP_DIR, tmpName);
            if (!tmpFile.isFile() || tmpFile.length() < 1L)
            {
                return null;
            }
            // KHANDAQ (#Saved-voice): copy_vfs_file_to_real_file names the temp "<md5>_fav" with NO
            // extension, dropping the original ".file.m4a" voice marker (and any real extension). The Saved
            // copy then fails isVoiceMessagePath()/mime detection, so a forwarded voice note renders in the
            // plain player as 0:00 + a flat waveform. Keep the original basename (which carries the marker)
            // so the forwarded copy is still recognized. Unique via the md5 temp prefix; falls back to the
            // bare temp if the rename fails.
            final String safeOrig = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (!TextUtils.isEmpty(safeOrig))
            {
                final java.io.File named = new java.io.File(SD_CARD_TMP_DIR, tmpName + "_" + safeOrig);
                if (tmpFile.renameTo(named))
                {
                    tmpFile = named;
                }
            }
            return new LocalFileSource(tmpFile.getParent(), tmpFile.getName(), tmpFile.length());
        }

        return new LocalFileSource(pathName, fileName, actualSize);
    }

    private static void refreshChatList()
    {
        try
        {
            if (friend_list_fragment != null)
            {
                friend_list_fragment.add_all_friends_clear(0);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    private static String ownPublicKeyHex()
    {
        if ((global_my_toxid == null) || (global_my_toxid.length() < (TOX_PUBLIC_KEY_SIZE * 2)))
        {
            return null;
        }
        return global_my_toxid.substring(0, (TOX_PUBLIC_KEY_SIZE * 2)).toUpperCase(Locale.ROOT);
    }
}
