package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md section 2): one read of the gallery of a chat, on a worker. The
 * files of the chat as its log reads them (MessageListFragment and GroupMessageListFragment with their files filter),
 * kept by the rules of ChatGallery, each item carrying everything its tile or its row shows: drawing it reads nothing
 * from the store. Nothing here starts, accepts or asks for a file.
 */
final class ChatGalleryRead
{
    /** One item of the gallery as it is drawn. */
    static final class Item
    {
        final boolean group;
        final long id;
        /** Its row of the log, a Message or a GroupMessage, for the viewer and the opening of its file. */
        final Object row;
        final ChatGallery.Kind kind;
        final ChatGallery.State state;
        final ChatGallery.Tap tap;
        final boolean ours;
        /** The progress of its mark (0 to 100) while it is prepared or comes; -1 when none is known. */
        final int percent;
        /** The time its entry shows, and that time of day as the entry writes it. */
        final long timeMs;
        final String time;
        /** A file: its name as its entry shows it, its glyph and its kind and size ("PDF, 840 KB"). */
        final String name;
        final int glyph;
        final String kindAndSize;
        /** A file of sound that is no voice note: it plays in its row. */
        final boolean audioFile;
        /** In a group, who sent it, as the log names them; null between two people. */
        @Nullable
        final String author;
        /** Its bytes here, and whether they are in the encrypted store (the player's choice) or the system's. */
        @Nullable
        final String path;
        final boolean vfs;
        /** Where its picture is read from (a group's file may be kept apart from its row's path). */
        @Nullable
        final String mediaPath;
        @Nullable
        final String exportPath;
        /** What Glide loads its picture from; null when it is not here. */
        @Nullable
        final Object model;
        /** A circle's length by its tag; -1 for anything else. */
        final long circleMs;
        /** A picture a new member got as a preview (docs/DESIGN-history-new-members.md rule 31). */
        final boolean preview;
        /**
         * Theirs not here: its size and the bytes of it here already, 0 when not known (KHANDAQ, 19.12.2026: the room a
         * download in place needs, section 6 item 5).
         */
        final long sizeBytes;
        final long doneBytes;
        /** The name of its file, as the words of no room name it. */
        final String fileName;
        /** Its album, to page through in the viewer; null for an item alone. */
        @Nullable
        MediaAlbumUi.Album album;

        Item(final Builder b)
        {
            group = b.group;
            id = b.id;
            row = b.row;
            kind = b.kind;
            state = b.state;
            tap = b.tap;
            ours = b.ours;
            percent = b.percent;
            timeMs = b.timeMs;
            time = b.time;
            name = b.name;
            glyph = b.glyph;
            kindAndSize = b.kindAndSize;
            audioFile = b.audioFile;
            author = b.author;
            path = b.path;
            vfs = b.vfs;
            mediaPath = b.mediaPath;
            exportPath = b.exportPath;
            model = b.model;
            circleMs = b.circleMs;
            preview = b.preview;
            sizeBytes = b.sizeBytes;
            doneBytes = b.doneBytes;
            fileName = b.fileName;
        }

        /**
         * KHANDAQ (19.12.2026, docs/CHAT-GALLERY.md section 6 item 5): this item as it stands once a tap started its
         * download where it stands: coming, with what of it came, until the next read says where it is.
         */
        Item coming()
        {
            final Builder b = new Builder();
            b.group = group;
            b.id = id;
            b.row = row;
            b.kind = kind;
            b.state = ChatGallery.State.COMING;
            b.tap = ChatGallery.tapOf(kind, ChatGallery.State.COMING);
            b.ours = ours;
            b.percent = Math.max(0, percent);
            b.timeMs = timeMs;
            b.time = time;
            b.name = name;
            b.glyph = glyph;
            b.kindAndSize = kindAndSize;
            b.audioFile = audioFile;
            b.author = author;
            b.path = path;
            b.vfs = vfs;
            b.mediaPath = mediaPath;
            b.exportPath = exportPath;
            b.model = model;
            b.circleMs = circleMs;
            b.preview = preview;
            b.sizeBytes = sizeBytes;
            b.doneBytes = doneBytes;
            b.fileName = fileName;
            final Item coming = new Item(b);
            coming.album = album;
            return coming;
        }

        /** What tells a change of what it shows: the next read keeps the screen as it is when none changed. */
        String signature()
        {
            return id + ":" + kind + ":" + state + ":" + percent + ":" + timeMs + ":" + name + ":" + kindAndSize + ":"
                   + author + ":" + path + ":" + preview + ":" + ((album == null) ? "" : album.grid.anchor);
        }
    }

    /** The parts of an item while it is read. */
    private static final class Builder
    {
        boolean group;
        long id;
        Object row;
        ChatGallery.Kind kind;
        ChatGallery.State state;
        ChatGallery.Tap tap;
        boolean ours;
        int percent = -1;
        long timeMs;
        String time = "";
        String name = "";
        int glyph = R.drawable.kq_ic_file;
        String kindAndSize = "";
        boolean audioFile;
        String author;
        String path;
        boolean vfs;
        String mediaPath;
        String exportPath;
        Object model;
        long circleMs = -1L;
        boolean preview;
        long sizeBytes;
        long doneBytes;
        String fileName = "";
    }

    /** What one read found. */
    static final class Result
    {
        /** The chat is no longer on this device: the gallery closes. */
        final boolean gone;
        /** The chat's name, under the title. */
        final String title;
        /** By ChatGallery.Tab ordinal: the days of the tab, newest first. */
        final List<List<ChatGallery.Section<Item>>> tabs;
        /** The earliest end of an auto-delete among the items, 0 for none: the gallery reads again then. */
        final long nextEndMs;
        /** An item is prepared or comes: its progress is read again soon. */
        final boolean underWay;
        /** The items prepared or coming, whose progress alone is read again (progress). */
        final List<Item> moving;
        final String signature;

        Result(final boolean gone, final String title, final List<List<ChatGallery.Section<Item>>> tabs,
               final long nextEndMs, final List<Item> moving, final String signature)
        {
            this.gone = gone;
            this.title = title;
            this.tabs = tabs;
            this.nextEndMs = nextEndMs;
            this.underWay = !moving.isEmpty();
            this.moving = moving;
            this.signature = signature;
        }
    }

    /** What a read of the progress of the items under way found. */
    static final class Progress
    {
        /** One of them is here now, stopped, waits or went: the gallery reads all again. */
        final boolean stateChanged;
        /** By id, how far each one still under way is (0 to 100, -1 when that is not known). */
        final Map<Long, Integer> percents;
        /** One of them is still under way. */
        final boolean underWay;

        Progress(final boolean stateChanged, final Map<Long, Integer> percents)
        {
            this.stateChanged = stateChanged;
            this.percents = Collections.unmodifiableMap(percents);
            this.underWay = !percents.isEmpty();
        }
    }

    private ChatGalleryRead()
    {
    }

    /**
     * Reads the gallery of the chat {@code chatKey} (a person's key, Saved Messages', or a group's id). {@code here}
     * holds the ids of files of theirs found complete by an earlier read of this gallery: a file once here stays here,
     * so it is not checked on the disk again. Worker thread only; throws when the store cannot be read.
     */
    static Result read(final Context context, final String chatKey, final boolean group, final long nowMs,
                       final TimeZone zone, final Set<Long> here)
    {
        if (orma == null)
        {
            throw new IllegalStateException("no store");
        }
        final ChatGallery.Shown shown = new ChatGallery.Shown();
        final List<Object> rows = new ArrayList<>();
        final String title;
        if (group)
        {
            final String id = chatKey.toLowerCase(Locale.ROOT);
            final List<GroupDB> found = orma.selectFromGroupDB().group_identifierEq(id).toList();
            if ((found == null) || found.isEmpty())
            {
                return goneResult();
            }
            title = HelperGroup.group_display_text(HelperGroup.get_group_display_name(chatKey, found.get(0).name));
            final List<GroupMessage> files = orma.selectFromGroupMessage().group_identifierEq(id)
                                                 .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value)
                                                 .orderBySent_timestampAsc().toList();
            GroupMessageLayoutHelper.sortMessagesForChatDisplay(files);
            final Set<String> hiddenKeys = GroupHiddenMembers.keysIn(chatKey);
            for (final GroupMessage g : files)
            {
                if (shown.shows(AutoDeleteGroup.expiresOf(g), GroupHiddenMembers.hides(g, hiddenKeys), false, nowMs))
                {
                    rows.add(g);
                }
            }
        }
        else
        {
            if (!FavoritesChatHelper.isFavoritesChat(chatKey) && (HelperFriend.lookup_friendlist_by_pubkey(chatKey)
                                                                  == null))
            {
                return goneResult();
            }
            title = HelperFriend.get_friend_name_from_pubkey(chatKey);
            final List<Message> files = orma.selectFromMessage().tox_friendpubkeyEq(chatKey)
                                            .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value)
                                            .orderBySent_timestampAsc().orderBySent_timestamp_msAsc().toList();
            for (final Message m : files)
            {
                if (shown.shows(AutoDeleteFriend.expiresOf(m), false, AirTranscript.isTrayRow(m), nowMs))
                {
                    rows.add(m);
                }
            }
        }
        final Map<Long, Item> items = new HashMap<>();
        final List<Item> moving = new ArrayList<>();
        for (final Object row : rows)
        {
            final Item item = group ? groupItem(context, (GroupMessage) row, here)
                                    : directItem(context, (Message) row, here);
            items.put(item.id, item);
            if (underWay(item))
            {
                moving.add(item);
            }
        }
        final Map<Long, String> albumOf = new HashMap<>();
        final Map<Long, Integer> indexOf = new HashMap<>();
        albums(group, nowMs, rows, items, albumOf, indexOf);
        final List<List<ChatGallery.Placed<Item>>> byTab = new ArrayList<>();
        for (int t = 0; t < ChatGallery.Tab.values().length; t++)
        {
            byTab.add(new ArrayList<>());
        }
        for (final Object row : rows)
        {
            final Item item = items.get(group ? ((GroupMessage) row).id : ((Message) row).id);
            if (item == null)
            {
                continue;
            }
            final Integer index = indexOf.get(item.id);
            byTab.get(item.kind.tab.ordinal()).add(new ChatGallery.Placed<>(item, item.timeMs, albumOf.get(item.id),
                                                                             (index == null) ? 0 : index));
        }
        final List<List<ChatGallery.Section<Item>>> tabs = new ArrayList<>();
        final StringBuilder signature = new StringBuilder(title);
        for (final List<ChatGallery.Placed<Item>> placed : byTab)
        {
            final List<ChatGallery.Section<Item>> sections = ChatGallery.sections(placed, nowMs, zone);
            tabs.add(Collections.unmodifiableList(sections));
            for (final ChatGallery.Section<Item> section : sections)
            {
                signature.append('|').append(section.day).append(section.mark);
                for (final Item item : section.items)
                {
                    signature.append(';').append(item.signature());
                }
            }
            signature.append("||");
        }
        return new Result(false, title, Collections.unmodifiableList(tabs), shown.nextEndMs(),
                          Collections.unmodifiableList(moving), signature.toString());
    }

    private static Result goneResult()
    {
        return new Result(true, "", Collections.emptyList(), 0L, Collections.emptyList(), "");
    }

    /**
     * Reads again how far the items {@code moving} of the last read are, each by its row alone (PWR-01: not the
     * whole chat); one that is here now, stopped, waits or went says the state changed. Worker thread only; throws
     * when the store cannot be read.
     */
    static Progress progress(final Context context, final boolean group, final List<Item> moving,
                             final Set<Long> here)
    {
        if (orma == null)
        {
            throw new IllegalStateException("no store");
        }
        final Map<Long, Integer> percents = new HashMap<>();
        for (final Item was : moving)
        {
            final Item now;
            if (group)
            {
                final List<GroupMessage> found = orma.selectFromGroupMessage().idEq(was.id).toList();
                now = ((found == null) || found.isEmpty()) ? null : groupItem(context, found.get(0), here);
            }
            else
            {
                final List<Message> found = orma.selectFromMessage().idEq(was.id).toList();
                now = ((found == null) || found.isEmpty()) ? null : directItem(context, found.get(0), here);
            }
            if ((now == null) || (now.state != was.state) || (now.kind != was.kind))
            {
                return new Progress(true, Collections.emptyMap());
            }
            percents.put(was.id, now.percent);
        }
        return new Progress(false, percents);
    }

    private static boolean underWay(final Item item)
    {
        return (item.state == ChatGallery.State.PREPARING) || (item.state == ChatGallery.State.COMING);
    }

    /**
     * The albums among the items (MediaAlbum.assemble, as the log gathers them): each item of a grid gets the
     * grid's key and its index, and the album to page through. A copy of an item, drawn by nobody, is left out.
     */
    private static void albums(final boolean group, final long nowMs, final List<Object> rows,
                               final Map<Long, Item> items, final Map<Long, String> albumOf,
                               final Map<Long, Integer> indexOf)
    {
        final List<MediaAlbum.Row> candidates = new ArrayList<>();
        final Map<Long, Object> rowById = new HashMap<>();
        for (final Object o : rows)
        {
            final MediaAlbum.Row row = MediaAlbumUi.rowOf(o, nowMs);
            if ((row != null) && row.file && MediaAlbumUi.mayBeTag(row.id))
            {
                candidates.add(row);
                rowById.put(row.n, o);
            }
        }
        if (candidates.isEmpty())
        {
            return;
        }
        final MediaAlbum.Assembly assembly = MediaAlbum.assemble(!group, nowMs, candidates);
        for (final MediaAlbum.Grid grid : assembly.grids)
        {
            final String key = "album:" + grid.anchor;
            final List<Object> byIndex = new ArrayList<>(grid.items.size());
            for (final long id : grid.items)
            {
                byIndex.add((id < 0) ? null : rowById.get(id));
            }
            final MediaAlbumUi.Album album = new MediaAlbumUi.Album(group, grid, byIndex, null);
            for (int index = 0; index < grid.items.size(); index++)
            {
                final long id = grid.items.get(index);
                final Item item = (id < 0) ? null : items.get(id);
                if (item == null)
                {
                    continue;
                }
                albumOf.put(id, key);
                indexOf.put(id, index);
                item.album = album;
            }
            for (final long copy : grid.copies)
            {
                items.remove(copy);
            }
        }
    }

    // ---- a person's file ----

    private static Item directItem(final Context context, final Message m, final Set<Long> here)
    {
        final Builder b = new Builder();
        b.group = false;
        b.id = m.id;
        b.row = m;
        b.ours = m.direction == 1;
        b.timeMs = MessageClock.shownMs(m);
        b.time = AirUi.localDigits(context, MessageClock.timeOfDay(context, b.timeMs));
        final String fileName = AirFileEntry.directFileName(m);
        b.fileName = (fileName == null) ? "" : fileName;
        final VideoMessages.Shown circle = CircleRows.direct(m);
        final boolean voiceNote = HelperFiletransfer.isVoiceMessage(m);
        ChatGallery.Transfer transfer = ChatGallery.Transfer.DONE;
        boolean isHere = b.ours || here.contains(m.id);
        if (b.ours)
        {
            final OutgoingFilePreparation.Job copy = OutgoingFilePreparation.ACTIVE.get(m.id);
            if ((copy != null) || m.ft_outgoing_preparing)
            {
                transfer = ChatGallery.Transfer.PREPARING;
                if ((copy != null) && (copy.expectedBytes > 0))
                {
                    b.percent = percent(copy.copiedBytes(), copy.expectedBytes);
                }
            }
        }
        else if (!isHere)
        {
            isHere = HelperFiletransfer.is_message_file_complete(m);
            if (isHere)
            {
                here.add(m.id);
            }
            else
            {
                transfer = directTransfer(m, b);
                if (b.sizeBytes <= 0L)
                {
                    b.sizeBytes = Math.max(0L, ChatFileBubbleHelper.resolveMessageFileSize(m));
                }
            }
        }
        final LargeFileRules.TheirFileKind picture;
        if (isHere || b.ours)
        {
            // KHANDAQ (MED-29): as its entry draws it, a name that gives no type by its first bytes (PictureHead).
            final String mime = PictureHead.drawnType(context, m);
            picture = pictureOf(mime);
            b.audioFile = !voiceNote && (circle == null) && (mime != null) && mime.startsWith("audio/")
                          && !(b.ours && m.storage_frame_work);
        }
        else
        {
            picture = AirFileEntry.beforeBytes(fileName);
        }
        b.kind = ChatGallery.kindOf(circle != null, voiceNote, picture);
        b.state = ChatGallery.stateOf(b.ours, transfer, false);
        b.tap = tap(b);
        b.circleMs = (circle == null) ? -1L : circle.durationMs;
        b.path = m.filename_fullpath;
        b.mediaPath = m.filename_fullpath;
        b.vfs = !b.ours;
        if (b.state == ChatGallery.State.HERE)
        {
            // Where a file of theirs saved to the phone is, as the log opens it (MediaAlbumViewer.openOne).
            b.exportPath = b.ours ? null : HelperFiletransfer.check_if_incoming_file_was_exported(m);
            b.model = MediaAlbumUi.Cell.modelOf(m.filename_fullpath, m.storage_frame_work);
        }
        if (b.kind == ChatGallery.Kind.FILE)
        {
            b.name = HelperFiletransfer.outgoingFileDisplayLabel(context, m);
            long size = ChatFileBubbleHelper.resolveMessageFileSize(m);
            if (size <= 0L)
            {
                size = CircleRows.directSize(m);
            }
            fileText(context, b, fileName, size);
        }
        return new Item(b);
    }

    /** Where a file of theirs that is not here stands, as its entry says it (AirFileEntry.applyDirectState). */
    private static ChatGallery.Transfer directTransfer(final Message m, final Builder b)
    {
        final Filetransfer ft = AirFileEntry.transferOf(m);
        final boolean online = HelperFiletransfer.is_dm_sender_online(m.tox_friendpubkey);
        final FileResume.Wait wait = HelperFiletransfer.direct_file_wait(m, ft, false, online);
        if ((ft != null) && (ft.filesize > 0))
        {
            b.percent = percent(ft.current_position, ft.filesize);
            b.sizeBytes = ft.filesize;
            b.doneBytes = Math.max(0L, Math.min(ft.current_position, ft.filesize));
        }
        if (wait == FileResume.Wait.STOPPED)
        {
            return ChatGallery.Transfer.STOPPED;
        }
        if (wait == FileResume.Wait.CONNECTION)
        {
            return ChatGallery.Transfer.WAITS_CONNECTION;
        }
        switch (AirFileEntry.directState(m, false, false))
        {
            case WAITING:
                return ChatGallery.Transfer.OFFERED;
            case MOVING:
            case PAUSED:
                return ChatGallery.Transfer.MOVING;
            case FAILED:
            default:
                return ChatGallery.Transfer.STOPPED;
        }
    }

    // ---- a group's file ----

    private static Item groupItem(final Context context, final GroupMessage g, final Set<Long> here)
    {
        final Builder b = new Builder();
        b.group = true;
        b.id = g.id;
        b.row = g;
        b.ours = g.direction == 1;
        b.timeMs = MessageClock.shownMs(g);
        b.time = AirUi.localDigits(context, MessageClock.timeOfDay(context, b.timeMs));
        final String fileName = !TextUtils.isEmpty(g.file_name) ? g.file_name
                                                                : ChatMediaHelper.fileDisplayName(g.text, null,
                                                                                                  g.filename_fullpath);
        b.fileName = (fileName == null) ? "" : fileName;
        final VideoMessages.Shown circle = CircleRows.group(g);
        final boolean voiceNote = HelperFiletransfer.isGroupVoiceMessage(g);
        ChatGallery.Transfer transfer = ChatGallery.Transfer.DONE;
        boolean isHere = b.ours || here.contains(g.id);
        if (b.ours)
        {
            final OutgoingFilePreparation.Job copy = GroupOutgoingCopy.ACTIVE.get(g.id);
            if (copy != null)
            {
                transfer = ChatGallery.Transfer.PREPARING;
                if (g.filesize > 0)
                {
                    b.percent = percent(copy.copiedBytes(), g.filesize);
                }
            }
        }
        else if (!isHere)
        {
            isHere = HelperFiletransfer.isGroupMessageMediaReady(g, null);
            if (isHere)
            {
                here.add(g.id);
            }
            else
            {
                transfer = groupTransfer(g, b);
                b.sizeBytes = Math.max(0L, g.filesize);
                b.doneBytes = (b.percent > 0) ? (b.sizeBytes * b.percent) / 100L : 0L;
            }
        }
        final LargeFileRules.TheirFileKind picture;
        if (isHere || b.ours)
        {
            // KHANDAQ (MED-29): as its entry draws it, a name that gives no type by its first bytes (PictureHead).
            picture = HelperFiletransfer.isGroupVideoMessage(context, g) ? LargeFileRules.TheirFileKind.VIDEO
                      : PictureHead.isGroupPicture(context, g) ? LargeFileRules.TheirFileKind.PHOTO
                      : null;
            b.audioFile = !voiceNote && (circle == null) && HelperFiletransfer.isGroupAudioMessage(context, g)
                          && !(b.ours && g.storage_frame_work);
        }
        else
        {
            picture = AirFileEntry.beforeBytes(fileName);
        }
        b.kind = ChatGallery.kindOf(circle != null, voiceNote, picture);
        b.state = ChatGallery.stateOf(b.ours, transfer, false);
        b.tap = tap(b);
        b.circleMs = (circle == null) ? -1L : circle.durationMs;
        b.path = g.filename_fullpath;
        b.mediaPath = HelperFiletransfer.resolveGroupMessageMediaPath(g);
        b.vfs = !b.ours;
        if (b.state == ChatGallery.State.HERE)
        {
            b.model = MediaAlbumUi.Cell.modelOf(b.mediaPath, g.storage_frame_work);
        }
        if (b.ours)
        {
            b.author = context.getString(R.string.air_you);
        }
        else
        {
            b.author = groupAuthor(context, g);
            b.preview = NewMemberHistoryStore.isPreview(NewMemberHistoryStore.prefs(context), g.group_identifier,
                                                        g.msg_id_hash);
        }
        if (b.kind == ChatGallery.Kind.FILE)
        {
            b.name = HelperFiletransfer.groupFileDisplayLabel(context, g);
            fileText(context, b, fileName, g.filesize);
        }
        return new Item(b);
    }

    /**
     * Who an item of another member is from, as the gallery shows and speaks it: the name the group knows them by,
     * isolated, else the label of their key. KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a
     * row of the history whose author nobody confirmed names nobody outside its bubble, so it is "Author not
     * confirmed", as the list of chats says it.
     */
    static String groupAuthor(final Context context, final GroupMessage g)
    {
        if (GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, g))
        {
            return context.getString(R.string.air_group_author_unconfirmed);
        }
        final String named = HelperGroup.group_entry_author_name(g.group_identifier, g.tox_group_peer_pubkey,
                                                                 g.tox_group_peername);
        return (named != null) ? NameRules.isolate(named)
                               : HelperGroup.group_entry_author_label(null, g.tox_group_peer_pubkey);
    }

    /**
     * Where a file of a member that is not here stands, as its entry says it (AirFileEntry.applyGroupState), read
     * without the snapshot of its transfer, which may start one.
     */
    private static ChatGallery.Transfer groupTransfer(final GroupMessage g, final Builder b)
    {
        final String group = g.group_identifier;
        final String hash = g.msg_id_hash;
        final int pct = HelperGroup.ngc_file_transfer_progress_percent(group, hash);
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): one with part of it here waits for its sender, who is away,
        // its progress kept.
        if (NgcGroupFileTransfer.isReceiveWaitingForSender(group, hash))
        {
            b.percent = Math.max(0, pct);
            return ChatGallery.Transfer.WAITS_CONNECTION;
        }
        if (HelperGroup.is_ngc_file_transfer_failed(group, hash) || HelperGroup.is_ngc_transfer_stalled(group, hash))
        {
            // Automatic download off and nothing of it here: it waits to be accepted (AirFileEntry, inbox #106).
            final boolean offered = (pct <= 0) && !HelperGroup.ngc_incoming_download_allowed(g)
                                    && !HelperGroup.is_ngc_incoming_stopped(group, hash);
            return offered ? ChatGallery.Transfer.OFFERED : ChatGallery.Transfer.STOPPED;
        }
        if ((pct >= 0) && (pct < 100))
        {
            b.percent = pct;
            return ChatGallery.Transfer.MOVING;
        }
        if (!HelperGroup.is_group_message_sender_online(g) || !HelperGroup.ngc_incoming_download_allowed(g))
        {
            return ChatGallery.Transfer.OFFERED;
        }
        return ChatGallery.Transfer.MOVING;
    }

    // ---- both ----

    /** What a tap does: an audio file plays in its row (section 6, item 2), else the rule of its kind. */
    private static ChatGallery.Tap tap(final Builder b)
    {
        final ChatGallery.Tap tap = ChatGallery.tapOf(b.kind, b.state);
        return ((tap == ChatGallery.Tap.OPEN) && b.audioFile) ? ChatGallery.Tap.PLAY : tap;
    }

    /**
     * A file that is here, or ours, by the type of its name as its entry is drawn: a photo or a video, null for a file.
     * Whoever sent it and however, as a photo or with File (inbox #176: ChatGalleryPhotoFilesTest).
     */
    @Nullable
    static LargeFileRules.TheirFileKind pictureOf(@Nullable final String mime)
    {
        if (mime == null)
        {
            return null;
        }
        if (mime.startsWith("video/"))
        {
            return LargeFileRules.TheirFileKind.VIDEO;
        }
        return mime.startsWith("image/") ? LargeFileRules.TheirFileKind.PHOTO : null;
    }

    /** The glyph of a file and its second line, its kind and its size, as the head of its entry has them. */
    private static void fileText(final Context context, final Builder b, @Nullable final String fileName,
                                 final long size)
    {
        b.glyph = AirFileEntry.headIcon(false, false, fileName);
        final String bytes = (size > 0L) ? AirByteSize.text(context, size) : null;
        final String kind = AirFileEntry.kindLabel(fileName);
        if (bytes != null)
        {
            b.kindAndSize = AirFileEntry.kindAndSize(kind, bytes);
        }
        else
        {
            b.kindAndSize = (kind == null) ? "" : kind;
        }
    }

    private static int percent(final long done, final long total)
    {
        if (total <= 0L)
        {
            return -1;
        }
        return (int) Math.max(0L, Math.min(100L, (100L * Math.max(0L, done)) / total));
    }
}
