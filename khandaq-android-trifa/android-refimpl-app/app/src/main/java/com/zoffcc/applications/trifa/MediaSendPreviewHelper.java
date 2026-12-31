package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

/**
 * Routes gallery picks through {@link MediaSendPreviewActivity} before sending.
 */
public final class MediaSendPreviewHelper
{
    private static final String TAG = "trifa.MediaSendPreview";

    public static final int REQUEST_PREVIEW = 8010;

    public static final String EXTRA_TARGET = "media_send_target";
    public static final String EXTRA_FRIENDNUM = "media_send_friendnum";
    public static final String EXTRA_GROUP_ID = "media_send_group_id";
    public static final String EXTRA_ACTIVITY_PEER = "media_send_activity_peer";
    public static final String EXTRA_URI_LIST = "media_send_uri_list";
    public static final String EXTRA_CAPTION = "media_send_caption";
    /** KHANDAQ (owner task 4): the "Group" switch of the preview; on, 2 to 20 photos and videos go as one album. */
    public static final String EXTRA_GROUPED = "media_send_grouped";
    /**
     * KHANDAQ (MED-25, docs/MEDIA-METADATA.md section 1): to the preview, that its items were picked with File; from it,
     * the uris of those that go as files (not edited there), byte for byte.
     */
    static final String EXTRA_AS_FILES = "media_send_as_files";
    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): to the preview, the topic a send to a group goes
     * into, for the room of its caption; none for General.
     */
    static final String EXTRA_TOPIC = "media_send_topic";

    public static final String TARGET_FRIEND = "friend";
    public static final String TARGET_GROUP = "group";

    private MediaSendPreviewHelper()
    {
    }

    public static void configureGalleryPickerIntent(final Intent intent)
    {
        if (intent == null)
        {
            return;
        }
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    }

    /**
     * KHANDAQ (Figma attachments — no Video/Photos/Audio tabs): build the cleanest media picker the
     * device offers — the modern system Photo Picker on Android 13+ (single clean grid, no tabs),
     * otherwise a media-only document picker (image/* + video/*, no Audio/Files tabs). Results come
     * back the same way (single = getData, multi = getClipData), so onActivityResult is unchanged.
     */
    public static Intent buildMediaPickerIntent(final Context context)
    {
        // KHANDAQ (owner task 4): the picker takes up to 20 photos and videos, an album's most.
        return buildMediaPickerIntent(context, MediaAlbum.MAX_COUNT);
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): the same picker for at most {@code room} more items, for "Add" on the send
     * screen. Integer.MAX_VALUE keeps the picker's own limit, as the chat opens it.
     */
    static Intent buildMediaPickerIntent(final Context context, final int room)
    {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
        {
            final Intent intent = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);
            try
            {
                final int max = pickImagesMax(room, android.provider.MediaStore.getPickImagesMaxLimit());
                if (max > 0)
                {
                    intent.putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX, max);
                }
            }
            catch (Throwable ignored)
            {
            }
            return intent;
        }
        final Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, room > 1);
        intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        return intent;
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): the photo picker's EXTRA_PICK_IMAGES_MAX for a room, or 0 to leave it out.
     * The picker takes a limit above 1 and up to its own only, and cancels on any other, so a room of one picks
     * a single item, which is what it does without the extra.
     */
    static int pickImagesMax(final int room, final int pickerLimit)
    {
        final int max = Math.min(room, pickerLimit);
        return (max > 1) ? max : 0;
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): the photo picker's own limit, which bounds one send as it bounded the first
     * pick; 0 where there is none (the document picker before Android 13).
     */
    static int sendItemLimit()
    {
        int picker = 0;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
        {
            try
            {
                picker = Math.max(0, android.provider.MediaStore.getPickImagesMaxLimit());
            }
            catch (Throwable ignored)
            {
            }
        }
        // KHANDAQ (owner task 4): and never past an album's 20 (DESIGN-media-albums.md 1.1).
        return sendItemLimit(picker);
    }

    /**
     * KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the counter of what is chosen, "Chosen: 7 of 20", on the attach
     * sheet and over the strip of the preview; gone with nothing chosen.
     */
    static void showChosen(final android.widget.TextView counter, final int chosen)
    {
        if (counter == null)
        {
            return;
        }
        if (chosen <= 0)
        {
            counter.setVisibility(android.view.View.GONE);
            return;
        }
        counter.setText(counter.getContext().getString(R.string.album_chosen, chosen, MediaAlbum.MAX_COUNT));
        counter.setVisibility(android.view.View.VISIBLE);
    }

    /**
     * KHANDAQ (redesign v2, C05 preview): whether a video's length fits on its plate in a thumbnail of the strip: the
     * text ({@code text} wide), the play glyph, the gap between them, the plate's sides and its margins no wider than
     * the tile. Where it does not (large text), the plate shows the glyph alone and TalkBack says the length; a tile
     * not measured yet takes no text.
     */
    static boolean lengthPlateFits(final float text, final int glyph, final int gap, final int sides,
                                   final int margins, final int tile)
    {
        return (tile > 0) && (text + glyph + gap + sides + margins <= tile);
    }

    /** One send's most: the picker's own limit (0 for none), at most an album's 20. */
    static int sendItemLimit(final int pickerLimit)
    {
        return (pickerLimit > 0) ? Math.min(pickerLimit, MediaAlbum.MAX_COUNT) : MediaAlbum.MAX_COUNT;
    }

    /** KHANDAQ (Khandaq Testers 8265): how many more items a send of {@code selected} takes; a limit of 0 is none. */
    static int addMoreRoom(final int selected, final int limit)
    {
        if (limit <= 0)
        {
            return Integer.MAX_VALUE;
        }
        return Math.max(0, limit - Math.max(0, selected));
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): what "Add" brings to a send: the picked items it does not hold yet (a picker
     * may offer a chosen photo again), once each, in the order picked, as many as its room takes.
     */
    static <T> List<T> itemsToAdd(final List<T> current, final List<T> picked, final int room,
                                  final java.util.function.Function<T, String> key)
    {
        final List<T> out = new ArrayList<>();
        if ((picked == null) || (room <= 0))
        {
            return out;
        }
        final Set<String> seen = new LinkedHashSet<>();
        if (current != null)
        {
            for (final T item : current)
            {
                if (item != null)
                {
                    seen.add(key.apply(item));
                }
            }
        }
        for (final T item : picked)
        {
            if (out.size() >= room)
            {
                break;
            }
            if ((item != null) && seen.add(key.apply(item)))
            {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * KHANDAQ (Figma attachments grid): is the device media-read permission granted? KHANDAQ (19.12.2026): any of
     * those of this Android (RecentMediaAccess.readPermissions): videos alone, and on 14 the photos the person chose,
     * count too.
     */
    public static boolean hasMediaReadPermission(final Context context)
    {
        return RecentMediaAccess.readable(context);
    }

    /** Recent device images + videos (newest first), as content Uris, for the in-app attach grid. */
    public static ArrayList<Uri> queryRecentMedia(final Context context, final int limit)
    {
        final ArrayList<Uri> out = new ArrayList<>();
        if (context == null || !hasMediaReadPermission(context))
        {
            return out;
        }
        android.database.Cursor c = null;
        try
        {
            final Uri collection = android.provider.MediaStore.Files.getContentUri("external");
            final String[] projection = {
                    android.provider.MediaStore.Files.FileColumns._ID,
                    android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE
            };
            final String selection = android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE + "=? OR "
                    + android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE + "=?";
            final String[] args = {
                    String.valueOf(android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE),
                    String.valueOf(android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
            };
            final String sort = android.provider.MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
            c = context.getContentResolver().query(collection, projection, selection, args, sort);
            if (c != null)
            {
                final int idCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Files.FileColumns._ID);
                final int typeCol = c.getColumnIndexOrThrow(android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE);
                while (c.moveToNext() && out.size() < limit)
                {
                    final long id = c.getLong(idCol);
                    final int type = c.getInt(typeCol);
                    final Uri base = (type == android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
                            ? android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                            : android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                    out.add(android.content.ContentUris.withAppendedId(base, id));
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "queryRecentMedia:EE:" + e.getMessage());
        }
        finally
        {
            if (c != null)
            {
                try { c.close(); } catch (Exception ignored) { }
            }
        }
        return out;
    }

    /** @return true if preview activity was started */
    public static boolean launchPreviewIfNeeded(final Activity activity, final Intent data,
                                                final String target, final long friendnum,
                                                final String groupId, final boolean activityPeer)
    {
        return launchPreviewIfNeeded(activity, data, target, friendnum, groupId, activityPeer, false);
    }

    /**
     * As above; KHANDAQ (MED-25) {@code asFiles}: the items were picked with File, and go as files, byte for byte,
     * unless they are cropped or drawn on in the preview.
     */
    static boolean launchPreviewIfNeeded(final Activity activity, final Intent data, final String target,
                                         final long friendnum, final String groupId, final boolean activityPeer,
                                         final boolean asFiles)
    {
        return launchPreviewIfNeeded(activity, data, target, friendnum, groupId, activityPeer, asFiles, null);
    }

    /**
     * As above; KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long) {@code topic}: the topic of a send to a
     * group that is no send of its screen (a share), null for General.
     */
    static boolean launchPreviewIfNeeded(final Activity activity, final Intent data, final String target,
                                         final long friendnum, final String groupId, final boolean activityPeer,
                                         final boolean asFiles, @Nullable final String topic)
    {
        final List<Uri> uris = collectUris(data);
        if (uris.isEmpty())
        {
            return false;
        }

        persistUriPermissions(activity, uris);

        if (!allPreviewableMedia(activity, uris))
        {
            return false;
        }

        final Intent preview = new Intent(activity, MediaSendPreviewActivity.class);
        preview.putParcelableArrayListExtra(EXTRA_URI_LIST, new ArrayList<>(uris));
        preview.putExtra(EXTRA_TARGET, target);
        preview.putExtra(EXTRA_FRIENDNUM, friendnum);
        preview.putExtra(EXTRA_GROUP_ID, groupId);
        preview.putExtra(EXTRA_ACTIVITY_PEER, activityPeer);
        if (asFiles)
        {
            preview.putParcelableArrayListExtra(EXTRA_AS_FILES, new ArrayList<>(uris));
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): the topic the send goes into, as it goes: a
        // send of the group's screen into the place on screen (sendConfirmedMedia), any other into its own.
        final String sendTopic = !TARGET_GROUP.equals(target) ? null
                                 : (activityPeer ? HelperFileReply.topicForGroupSend(groupId) : topic);
        if (sendTopic != null)
        {
            preview.putExtra(EXTRA_TOPIC, sendTopic);
        }
        grantUriReadPermissions(preview, activity, uris);
        activity.startActivityForResult(preview, REQUEST_PREVIEW);
        return true;
    }

    public static void handlePreviewResult(final Activity activity, final Intent data,
                                           final String target, final long friendnum,
                                           final String groupId, final boolean activityPeer)
    {
        handlePreviewResult(activity, data, target, friendnum, groupId, activityPeer, null, null, null, null);
    }

    /**
     * As above. KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a send to a group that takes more than 15 minutes
     * asks first (GroupLongSend; task 24, D2), and may go to a person instead, with its caption, whose chat opens;
     * {@code afterGroup} runs once it went to the group, {@code done} after any answer, Cancel too. Without a question
     * both run at once. KHANDAQ (SYS-01): {@code left} runs before {@code done} when nothing went, as after Cancel: a
     * share closes the files it held for the send (SharedSources). KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md
     * section 7): {@code topic}, the topic a share's files and their caption go into in the group (null for General);
     * a send of the screen goes into the place on screen.
     */
    static void handlePreviewResult(final Activity activity, final Intent data, final String target,
                                    final long friendnum, final String groupId, final boolean activityPeer,
                                    @Nullable final String topic, @Nullable final Runnable afterGroup,
                                    @Nullable final Runnable left, @Nullable final Runnable done)
    {
        final ArrayList<Uri> uris = (data == null) ? null : data.getParcelableArrayListExtra(EXTRA_URI_LIST);
        if (uris == null || uris.isEmpty())
        {
            if (left != null)
            {
                left.run();
            }
            if (done != null)
            {
                done.run();
            }
            return;
        }

        persistUriPermissions(activity, uris);

        final String caption = data.getStringExtra(EXTRA_CAPTION);
        final boolean grouped = data.getBooleanExtra(EXTRA_GROUPED, true);
        // KHANDAQ (MED-25): items picked with File and not edited go as files, whenever their send runs.
        final ArrayList<Uri> asFiles = data.getParcelableArrayListExtra(EXTRA_AS_FILES);
        if (!TARGET_GROUP.equals(target))
        {
            OutgoingMedia.sendingAsFiles(asFiles, () -> {
                sendConfirmedMedia(activity, uris, caption, target, friendnum, groupId, activityPeer, grouped, null);
            });
            if (done != null)
            {
                done.run();
            }
            return;
        }
        GroupLongSend.sendOrAsk(activity, groupId, uris, new GroupLongSend.Sends()
        {
            /** Whether the send went, to the group or to a person. */
            private boolean went = false;

            @Override
            public void toGroup()
            {
                went = true;
                OutgoingMedia.sendingAsFiles(asFiles, () -> {
                    sendConfirmedMedia(activity, uris, caption, target, friendnum, groupId, activityPeer, grouped,
                                       topic);
                });
                if (afterGroup != null)
                {
                    afterGroup.run();
                }
            }

            @Override
            public void toPerson(final String publicKey, final long friendNumber)
            {
                went = true;
                OutgoingMedia.sendingAsFiles(asFiles, () -> {
                    sendConfirmedMedia(activity, uris, caption, TARGET_FRIEND, friendNumber, null, false, grouped,
                                       null);
                });
                MessageListActivity.show_messagelist_for_friend(activity, publicKey, null);
            }

            @Override
            public void done()
            {
                if (!went && (left != null))
                {
                    left.run();
                }
                if (done != null)
                {
                    done.run();
                }
            }
        });
    }

    /**
     * What the preview confirmed, to its chat. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): to a group,
     * a send of the screen ({@code activityPeer}) goes into the place on screen; any other into {@code topic}, the
     * topic chosen for it (null for General), its caption too.
     */
    static void sendConfirmedMedia(final Context context, final List<Uri> uris, final String caption,
                                   final String target, final long friendnum, final String groupId,
                                   final boolean activityPeer, final boolean grouped, @Nullable final String topic)
    {
        final String words = (caption == null || caption.trim().isEmpty()) ? null : caption.trim();
        // KHANDAQ (task 14): a file over the limit is refused here, named with its size and the limit, before the
        // sound of a send: it played for it, and then a grey line under the field was all that said it did not go.
        final List<Uri> sendable = OutgoingFileLimit.keepFitting(context, uris, TARGET_GROUP.equals(target));
        // KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): the caption of a send to a group takes
        // the block of the members it names now, at Send, for the files that go; a caption to a person its words.
        final String captionText = TARGET_GROUP.equals(target)
                                   ? groupCaptionAtSend(words, groupId,
                                                        activityPeer ? HelperFileReply.topicForGroupSend(groupId)
                                                                     : topic,
                                                        sendable.size(), grouped)
                                   : words;

        // KHANDAQ: GROUP captions must wait for the TRANSFER, not a fixed delay. An NGC receiver
        // only materializes the file bubble once the whole file has arrived, so a caption sent
        // 1.2s after initiation lands long before the photo and renders ABOVE it (tester: "the
        // emoji arrives first, then the photo separately"). The queue sends the caption after the
        // batch's last transfer completes (or fails / times out).
        if (TARGET_GROUP.equals(target))
        {
            final List<Uri> groupUris = new ArrayList<>(sendable);
            // KHANDAQ (sounds, 29.11): the batch and its caption are one send: message_out, once.
            if (!groupUris.isEmpty())
            {
                KhandaqSounds.messageSent();
            }
            else if (captionText != null)
            {
                // Every file was refused: the caption goes as a text, as it did when the group refused them later.
                // KHANDAQ (GRP-16): into the topic the files would have gone into.
                sendGroupCaption(context, groupId, captionText, 0L,
                                 activityPeer ? HelperFileReply.topicForGroupSend(groupId) : topic);
                return;
            }
            // KHANDAQ (owner task 4): two to twenty photos and videos with "Group" on go as one album.
            OutgoingAttachmentQueue.enqueueGroupUris(context, groupUris, groupId, activityPeer, captionText,
                                                     MediaAlbumSend.planFor(context, groupUris, captionText, grouped),
                                                     null, topic);
            return;
        }

        // KHANDAQ (owner, 28.11; review of PR #279): the reply bar's reply is taken once, as the send starts: the first
        // of its files that writes its row carries it, the caption composed below goes plain, in whichever order the
        // rows and the caption come (a dispatch from another thread writes the rows later, on the main thread).
        final String pk = friendCaptionPubkey(context, friendnum, activityPeer);
        final HelperFileReply.SendReply reply = HelperFileReply.startDirectSend(pk);
        // KHANDAQ (0.2.56): the files picked here are one batch: the caption follows them (below).
        final OutgoingFilePreparation.Batch batch = OutgoingFilePreparation.ACTIVE.openBatch();
        // KHANDAQ (owner task 4): 2 to 20 photos and videos with "Group" on go as one album, the caption with its tag.
        final MediaAlbum.Plan album = MediaAlbumSend.planFor(context, sendable, captionText, grouped);
        try
        {
            dispatchAttachments(context, sendable, target, friendnum, groupId, activityPeer, album, null);
        }
        finally
        {
            OutgoingFilePreparation.ACTIVE.closeBatch(batch);
            if (reply != null)
            {
                // After the rows: a dispatch posted to the main thread runs before this.
                new Handler(Looper.getMainLooper()).post(() -> HelperFileReply.endDirectSend(pk, reply));
            }
        }

        if (captionText == null)
        {
            return;
        }

        // KHANDAQ (#127): the caption must not hit the wire before the file is initiated: the receiver stamps
        // each message on arrival and renders the caption ABOVE the photo. Tox keeps per-friend order, so
        // the file's offer (a fast control packet) going first is enough. (1:1 only — groups take the
        // transfer-completion path above.)
        // KHANDAQ (0.2.56): the caption went 1.2 s after Send, but a large video is copied for many seconds
        // before its transfer is queued, so it still went first. It now goes after the copies of its files
        // have ended and their transfers are queued (MessageListActivity.after_outgoing_file_preparations),
        // and not when none of them was. The text is composed now, plain: the reply went with the first file
        // (above); when it goes the field may hold a new text, which stays.
        if (pk == null)
        {
            return;
        }
        final String body = HelperGeneric.normalize_chat_input_text(captionText);
        final String fullText = body;
        // A caption past one message goes as an ordinary text: its parts would share the one id.
        final String captionId = ((album != null) && MediaAlbum.captionFits(body)) ? album.captionId : null;
        MessageListActivity.after_outgoing_file_preparations(() ->
        {
            try
            {
                if (batch.captionGoes())
                {
                    MessageListActivity.send_caption_text(pk, body, fullText, captionId);
                }
                else
                {
                    Log.i(TAG, "sendConfirmedMedia:caption:no file of it was queued");
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "sendConfirmedMedia:caption:EE:" + e.getMessage());
            }
        });
    }

    /**
     * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): the caption Send gives a send of
     * {@code files} items to the group {@code groupId}, into the topic {@code topic} (null for General): its words
     * after the block of the members they name, made now as the field of the chat makes it at its Send, so a member
     * renamed before the caption goes is still the one it names. Its words alone when they name nobody, and when the
     * block would leave its first part no room for words (AirGroupModel.headFits), would make the caption of an album
     * ({@code grouped}, 2 to 20 items) more than one message (MediaAlbum.captionFits), or would take from the fields of
     * a BEGIN the room its words had there (GroupCaptionFields): the handles still name the members as words then.
     */
    static String groupCaptionAtSend(@Nullable final String words, @Nullable final String groupId,
                                     @Nullable final String topic, final int files, final boolean grouped)
    {
        if ((words == null) || words.isEmpty() || (groupId == null) || groupId.isEmpty())
        {
            return words;
        }
        final String wire = GroupMentionHelper.encodeMentionsBlock(
                words, GroupMentionHelper.collectMentionsForOutgoing(words, groupId));
        if (wire.equals(words) || !AirGroupModel.headFits(wire, words, topic))
        {
            return words;
        }
        if (grouped && (files >= MediaAlbum.MIN_COUNT) && (files <= MediaAlbum.MAX_COUNT)
            && !MediaAlbum.captionFits(wire))
        {
            return words;
        }
        if ((files > 0) && GroupCaptionFields.sendOn
            && (takesFieldRoom(words, wire, topic, NgcGroupFileTransfer.VERSION_V1)
                || takesFieldRoom(words, wire, topic, NgcGroupFileTransfer.VERSION_V2)))
        {
            return words;
        }
        return wire;
    }

    /**
     * KHANDAQ (GRP-38): whether the caption {@code wire}, the block of mentions and {@code words}, finds no room in the
     * fields of a BEGIN of {@code version} where its words alone find it (GroupCaptionFields.captionHasRoom).
     */
    private static boolean takesFieldRoom(final String words, final String wire, @Nullable final String topic,
                                          final byte version)
    {
        return GroupCaptionFields.captionHasRoom(words, topic, version)
               && !GroupCaptionFields.captionHasRoom(wire, topic, version);
    }

    /**
     * KHANDAQ (inbox #122): files of a forward (AirForwardSend), on this device already, to a person or a group as
     * {@link #sendConfirmedMedia} sends what was picked: an album by its plan ({@code album}, a new id for this chat;
     * null for files of their own) with its caption after its files, or files of their own with the caption after
     * them. No sound: the forward plays once for all its chats. The files were held to the limit of the chat before.
     * {@code publicKey}: the person's, for the caption. KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1):
     * {@code released}, to a group, runs once the caption went (OutgoingAttachmentQueue.enqueueGroupUris); null to a
     * person. Main thread.
     */
    static void sendForwardedMedia(final Context context, final List<Uri> uris, @Nullable final String caption,
                                   final String target, final long friendnum, @Nullable final String groupId,
                                   @Nullable final MediaAlbum.Plan album, @Nullable final String publicKey,
                                   @Nullable final Runnable released)
    {
        sendForwardedMedia(context, uris, caption, target, friendnum, groupId, album, publicKey, released, null);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): as above; to a group, into the topic {@code topic}:
     * the id of each file and its caption carry it (docs/DESIGN-group-topics.md 12.2, 12.4); null for General.
     */
    static void sendForwardedMedia(final Context context, final List<Uri> uris, @Nullable final String caption,
                                   final String target, final long friendnum, @Nullable final String groupId,
                                   @Nullable final MediaAlbum.Plan album, @Nullable final String publicKey,
                                   @Nullable final Runnable released, @Nullable final String topic)
    {
        if ((context == null) || (uris == null) || uris.isEmpty())
        {
            if (released != null)
            {
                released.run();
            }
            return;
        }
        if (TARGET_GROUP.equals(target))
        {
            // The group's queue stages them in order, and sends the caption with its last file.
            OutgoingAttachmentQueue.enqueueGroupUris(context, uris, groupId, false, caption, album, released, topic);
            return;
        }
        final OutgoingFilePreparation.Batch batch = OutgoingFilePreparation.ACTIVE.openBatch();
        try
        {
            for (int index = 0; index < uris.size(); index++)
            {
                final Uri uri = uris.get(index);
                final String[] item = MediaAlbumSend.item(album, index);
                final String name = (item != null) ? item[1] : uri.getLastPathSegment();
                final long size = (uri.getPath() == null) ? 0L : new java.io.File(uri.getPath()).length();
                // Its row is written now, with the album's id of the item; the copy for sending runs in the background.
                MediaAlbumSend.writing(item, () -> MessageListActivity.add_outgoing_file(
                        context, friendnum, uri.toString(), name, uri, size, false,
                        MessageListActivity.is_chat_on_screen(publicKey), true));
            }
        }
        finally
        {
            OutgoingFilePreparation.ACTIVE.closeBatch(batch);
        }
        if ((caption == null) || (publicKey == null))
        {
            return;
        }
        // After the copies of its files, as the caption of a send from the preview goes; not when none was queued.
        final String captionId = ((album != null) && MediaAlbum.captionFits(caption)) ? album.captionId : null;
        MessageListActivity.after_outgoing_file_preparations(() -> {
            if (batch.captionGoes())
            {
                MessageListActivity.send_caption_text(publicKey, caption, caption, captionId);
            }
        });
    }

    /**
     * Send picked URIs through the legacy attachment path (async friendnum wait, proven stable).
     * KHANDAQ (owner task 4): {@code album}, when not null, is the plan of a send to a person, the uris its items in
     * index order. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 7): to a group, files that are not the
     * screen's go into {@code topic} (null for General); the screen's into the place on screen.
     */
    public static void dispatchAttachments(final Context context, final List<Uri> uris, final String target,
                                           final long friendnum, final String groupId, final boolean activityPeer,
                                           final MediaAlbum.Plan album, @Nullable final String topic)
    {
        if (context == null || uris == null || uris.isEmpty())
        {
            return;
        }
        // KHANDAQ (task 14): those over the limit are refused here, before the sound, which is for those that go.
        final List<Uri> sendable = OutgoingFileLimit.keepFitting(context, uris, TARGET_GROUP.equals(target));
        if (sendable.isEmpty())
        {
            return;
        }
        // KHANDAQ (sounds, 29.11): the files picked together are one send: message_out, once for all of them.
        KhandaqSounds.messageSent();

        // KHANDAQ (#85): for a GROUP, enqueue ALL picked URIs as ONE batch so the sequential
        // group-send worker (stageGroupBatch size>1 branch) serializes them — one file fully sent
        // before the next starts. The previous per-URI enqueueGroupUri fired N immediate sends
        // back-to-back, and send_group_file's cancelStaleOutgoingChunkedSends then killed every
        // in-flight sibling, so only the LAST picked photo/video survived.
        if (TARGET_GROUP.equals(target))
        {
            OutgoingAttachmentQueue.enqueueGroupUris(context, sendable, groupId, activityPeer, null, null, null, topic);
            return;
        }

        for (int index = 0; index < sendable.size(); index++)
        {
            final Uri uri = sendable.get(index);

            final Intent single = new Intent();
            single.setData(uri);
            single.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            MediaAlbumSend.putItem(single, album, index);

            MessageListActivity.add_attachment(context, single, single, friendnum, activityPeer);
        }
    }

    /** As above, files of their own. */
    public static void dispatchAttachments(final Context context, final List<Uri> uris,
                                           final String target, final long friendnum,
                                           final String groupId, final boolean activityPeer)
    {
        dispatchAttachments(context, uris, target, friendnum, groupId, activityPeer, null, null);
    }

    public static void persistUriPermissions(final Context context, final List<Uri> uris)
    {
        if (!(context instanceof Activity) || uris == null)
        {
            return;
        }

        final Activity activity = (Activity) context;
        for (Uri uri : uris)
        {
            if (uri == null)
            {
                continue;
            }
            try
            {
                activity.getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            catch (Exception ignored)
            {
            }
        }
    }

    static void grantUriReadPermissions(final Intent intent, final Context context, final List<Uri> uris)
    {
        if (intent == null || context == null || uris == null || uris.isEmpty())
        {
            return;
        }

        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        final ClipData clip = ClipData.newUri(context.getContentResolver(), "media", uris.get(0));
        for (int i = 1; i < uris.size(); i++)
        {
            clip.addItem(new ClipData.Item(uris.get(i)));
        }
        intent.setClipData(clip);
    }

    /**
     * KHANDAQ (Khandaq Testers 8265): the read grants of a send, handed back to the chat with the result. Items
     * picked by "Add" came with grants the send screen holds, which end with it, before the chat has copied
     * them, wherever the system keeps no lasting grant. Only content URIs travel in the clip: a photo cropped
     * here is a file of this app and needs none, and a file URI in an intent's clip is refused.
     */
    static void grantContentUriReadPermissions(final Intent intent, final Context context, final List<Uri> uris)
    {
        if (uris == null)
        {
            return;
        }
        final List<Uri> content = new ArrayList<>(uris.size());
        for (final Uri uri : uris)
        {
            if ((uri != null) && android.content.ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()))
            {
                content.add(uri);
            }
        }
        try
        {
            grantUriReadPermissions(intent, context, content);
        }
        catch (Exception e)
        {
            // The send goes on: a grant the system made lasting (persistUriPermissions) still holds.
            Log.i(TAG, "grantContentUriReadPermissions:EE:" + e.getMessage());
        }
    }

    /** The chat a caption of media sent from the preview goes to, by the same rules as its files; null for none. */
    private static String friendCaptionPubkey(final Context context, final long friendnum,
                                              final boolean activityPeer)
    {
        String pk = null;
        if (activityPeer && MainActivity.message_list_activity != null)
        {
            pk = MainActivity.message_list_activity.get_friend_pubkey();
        }
        else if (friendnum >= 0 && (context instanceof MessageListActivity || context instanceof ShareActivity))
        {
            // KHANDAQ (task 14): a share's preview names its person by number too, and its caption goes.
            pk = HelperFriend.tox_friend_get_public_key__wrapper(friendnum);
        }
        return (pk == null || pk.isEmpty()) ? null : pk;
    }

    /**
     * KHANDAQ (#44): the date of the first row of a caption on this side. With the file it goes with
     * ({@code fileSentTimestamp > 0}), just after that file's row, so the caption stands right after its photo and
     * the photo takes it (ChatCaptionHelper: the next row, from 0 to 5 s after it), however long the caption waited
     * to go and whatever came in meanwhile; else when it goes.
     */
    static long captionFirstTimestamp(final long fileSentTimestamp, final long now)
    {
        return (fileSentTimestamp > 0L) ? (fileSentTimestamp + 1L) : now;
    }

    // package-private: OutgoingAttachmentQueue delivers group captions once their file is offered.
    // KHANDAQ: sends DIRECTLY into groupId — the caption may fire long after the pick (it waits for
    // its file's offer, after the files of the batch before it), and the group activity might be gone
    // or showing a DIFFERENT group by then, so routing through the activity could drop the text or post
    // it into the wrong chat. fileSentTimestamp: when the row of its file was sent, 0 for a text that goes
    // with no file (captionFirstTimestamp).
    // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): topic is the one it goes into, null for General: every
    // part of it opens with the block of that topic, cut in the room a part has after it.
    static void sendGroupCaption(final Context context, final String groupId, final String caption,
                                 final long fileSentTimestamp, @Nullable final String topic)
    {
        if (groupId == null || groupId.isEmpty() || "-1".equals(groupId)
                || caption == null || caption.trim().isEmpty())
        {
            return;
        }

        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the main thread takes no lane of a group (GroupWholeSend): from
        // there the text goes on the thread the attachments' queue hands a group its texts on, after the files handed
        // to it before.
        if (GroupWholeSend.onMainThread())
        {
            GroupWholeSend.offMain().execute(() -> sendGroupCaption(context, groupId, caption, fileSentTimestamp,
                                                                    topic));
            return;
        }

        try
        {
            TrifaToxService.wakeup_tox_thread();

            final String trimmed = caption.trim();
            if (fileSentTimestamp <= 0L)
            {
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): no file goes with it (a forwarded text, the location pin,
                // a caption whose files were all refused): a text, which goes as one from the field does.
                sendGroupText(groupId, trimmed, topic);
                return;
            }

            // KHANDAQ (0.2.56): a caption longer than one group message goes as several, as a long text from
            // the field does (AirGroupModel.textParts). It was cut at tox_max_message_length() chars, which
            // lost its end, and a Cyrillic caption of that many chars was twice the bytes toxcore takes, so
            // it was refused and not sent at all.
            final List<int[]> parts = captionParts(trimmed, topic);

            final long group_num = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            final long first_sent_timestamp = captionFirstTimestamp(fileSentTimestamp, System.currentTimeMillis());
            // KHANDAQ (task 50): in the group's lane, so no part of it goes between the map of a whole of ours and
            // its last part.
            GroupWholeSend.inLane(groupId, () -> sendCaptionParts(groupId, group_num, trimmed, parts,
                                                                  first_sent_timestamp,
                                                                  ForumTopicRules.blockFor(topic)));
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendGroupCaption:EE:" + e.getMessage());
        }
    }

    /**
     * The parts of a caption with its file, cut and dated as sendGroupCaption says, one message of the group each.
     * While a text of ours waits for the group that a pass of the queue would send (docs/LONG-TEXTS.md 7.1,
     * GroupWholeSend.queueWaits), the rest of a whole of ours among them, all its parts wait behind it, as they wait
     * while the group takes no text. Each part opens with block, that of its topic, "" for none.
     */
    private static void sendCaptionParts(final String groupId, final long group_num, final String trimmed,
                                         final List<int[]> parts, final long first_sent_timestamp,
                                         final String block)
    {
        try
        {
            if (GroupWholeSend.queueWaits(groupId))
            {
                GroupWholeSend.waits(groupId, block + trimmed.substring(parts.get(0)[0], parts.get(0)[1]), true);
                for (int j = 0; j < parts.size(); j++)
                {
                    HelperGroup.insert_into_group_message_db(
                            ownGroupTextRow(groupId, group_num,
                                            block + trimmed.substring(parts.get(j)[0], parts.get(j)[1]),
                                            first_sent_timestamp + j, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX), true);
                }
                HelperGroup.schedule_pending_group_message_flush(groupId);
                return;
            }
            for (int i = 0; i < parts.size(); i++)
            {
                final String msg = block + trimmed.substring(parts.get(i)[0], parts.get(i)[1]);
                final long message_id = HelperGroup.send_group_text_message_resilient(groupId, group_num, msg);
                final boolean queued = (message_id == HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED);
                if (!queued && (message_id < 0))
                {
                    Log.i(TAG, "sendGroupCaption:not sent res=" + message_id + " part=" + i + "/" + parts.size());
                    break;
                }
                // KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5 rule 2): a part that went more than 10 s
                // after its row's time (its file's, for a caption) says that time, right after it; a part that waits
                // says it when the queue sends it (HelperGroup).
                GroupWrittenTime.afterText(groupId, message_id, first_sent_timestamp + i, System.currentTimeMillis());
                // KHANDAQ (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 1): and its signature; a part
                // that waits has none now, and its own when the queue sends it.
                GroupLiveSignature.afterText(groupId, message_id, first_sent_timestamp + i, msg);
                // A part that waits for the group takes the parts after it along, so they go in order.
                final int last = queued ? parts.size() - 1 : i;
                for (int j = i; j <= last; j++)
                {
                    // KHANDAQ (QA 02.10): record the caption on this side whether it went out now or was
                    // queued. Only the queued case used to be written down, so a caption sent straight away
                    // reached the group but never appeared in the sender's own chat, not even after
                    // reopening it (the group activity's own send path has always recorded both).
                    HelperGroup.insert_into_group_message_db(
                            ownGroupTextRow(groupId, group_num,
                                            block + trimmed.substring(parts.get(j)[0], parts.get(j)[1]),
                                            first_sent_timestamp + j,
                                            queued ? HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX
                                                   : HelperGeneric.fourbytes_of_long_to_hex(message_id)), true);
                }
                if (queued)
                {
                    HelperGroup.schedule_pending_group_message_flush(groupId);
                    break;
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendGroupCaption:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text of ours to the group with no file, as a text from the field
     * goes: messages of up to 4096 characters by section 2, what opens it (the header lines of a forward) in the first
     * and counted in none, cut as the queue cuts a text that waited (GroupWholeSend.headOf), each in the group's lane
     * as one message of the group or as its parts right after their map, the members away woken with its first part,
     * its rows dated when it goes and written as its parts come back (GroupWholeSend.sendText). A message whose first
     * part waits for the group waits whole, the rest of one whose first part went part by part; a refusal stops the
     * text. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): into the topic topic, null for none,
     * cut in the room a part has after its block, which opens every part (GroupWholeSend.sendText).
     */
    private static void sendGroupText(final String groupId, final String text, @Nullable final String topic)
    {
        final List<MessageSplitter.GroupCut> messages = AirGroupModel.textMessages(text, topic);
        final long group_num = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        final GroupWholeSend.Stop stop = GroupWholeSend.sendText(groupId, group_num, text, messages,
                                                                 GroupWholeSend.dated(groupId, messages.size()),
                                                                 (words, sent_timestamp, message_id_tox) ->
                                                                         ownGroupTextRow(groupId, group_num, words,
                                                                                         sent_timestamp,
                                                                                         message_id_tox), topic);
        if ((stop.result != 0L) && (stop.result != HelperGroup.GROUP_SEND_QUEUE_WHEN_UNCONNECTED)
            && (stop.result != GroupWholeSend.LANE_IN_USE))
        {
            Log.i(TAG, "sendGroupCaption:not sent res=" + stop.result + " part=" + stop.at);
        }
    }

    /**
     * A text of ours to the group with no file before it (the location pin, a caption whose files were all refused, a
     * forwarded text): dated when it goes.
     */
    static void sendGroupCaption(final Context context, final String groupId, final String caption)
    {
        sendGroupCaption(context, groupId, caption, 0L, null);
    }

    /**
     * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): the parts of a caption to a group, cut as
     * AirGroupModel.textParts cuts a text from the field of the chat: the block of mentions Send gave it is its head,
     * which opens the first part with the first words. Cut as words alone, the line break after the block was the cut,
     * and the block went alone. A caption with no block is cut as before.
     */
    private static List<int[]> captionParts(final String trimmed, @Nullable final String topic)
    {
        return AirGroupModel.textParts(trimmed, GroupMentionHelper.parse(trimmed).bodyText, topic);
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the rows a caption of a group's batch is written in, one message of
     * the group each, as writeWaitingGroupCaption and sendGroupCaption cut it; 0 for none. Each file of its batch
     * keeps their room after it (GroupWholeSend.filesWithCaption). KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2
     * rules 2 and 3): in the topic {@code topic} of the batch, null for none, every part with its block, in the room a
     * part has after it.
     */
    static int groupCaptionRows(@Nullable final String caption, @Nullable final String topic)
    {
        if ((caption == null) || caption.trim().isEmpty())
        {
            return 0;
        }
        final String trimmed = caption.trim();
        return captionParts(trimmed, topic).size();
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): the bytes of the rows a caption of a group's batch
     * is written in, in the topic {@code topic} (null for none), each one message of the group as
     * writeWaitingGroupCaption writes it, the block of the topic opening each; none for no caption.
     */
    static List<byte[]> groupCaptionMessages(@Nullable final String caption, @Nullable final String topic)
    {
        final List<byte[]> messages = new ArrayList<>();
        if ((caption == null) || caption.trim().isEmpty())
        {
            return messages;
        }
        final String trimmed = caption.trim();
        final String block = ForumTopicRules.blockFor(topic);
        for (final int[] part : captionParts(trimmed, topic))
        {
            messages.add((block + trimmed.substring(part[0], part[1])).getBytes(StandardCharsets.UTF_8));
        }
        return messages;
    }

    /**
     * KHANDAQ (inbox #47): writes the caption of a group batch now, waiting to go with the batch's last file, dated as
     * {@link #sendGroupCaption} dates it after that file ({@code fileSentTimestamp}), and gives back the dates of the
     * rows written; none when they could not be. The rows are held (GroupCaptionHold) until the file's offer releases
     * them (OutgoingAttachmentQueue). Written only once the file was offered, the caption stood nowhere on this side
     * while the files of the batch before it went, often for minutes, and was lost with the app closed meanwhile.
     */
    static List<Long> writeWaitingGroupCaption(final String groupId, final String caption,
                                               final long fileSentTimestamp, @Nullable final String topic)
    {
        final List<Long> written = new ArrayList<>();
        if (groupId == null || groupId.isEmpty() || "-1".equals(groupId)
                || caption == null || caption.trim().isEmpty())
        {
            return written;
        }
        try
        {
            final String trimmed = caption.trim();
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): in a topic, every part with its block.
            final String block = ForumTopicRules.blockFor(topic);
            final List<int[]> parts = captionParts(trimmed, topic);
            final long group_num = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            final long first_sent_timestamp = captionFirstTimestamp(fileSentTimestamp, System.currentTimeMillis());
            for (int j = 0; j < parts.size(); j++)
            {
                final long at = first_sent_timestamp + j;
                final com.zoffcc.applications.sorm.GroupMessage m = ownGroupTextRow(
                        groupId, group_num, block + trimmed.substring(parts.get(j)[0], parts.get(j)[1]), at,
                        HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
                // Held before it is written: no flush of the group finds it written and free to go.
                GroupCaptionHold.hold(groupId, at);
                long row_id = -1;
                try
                {
                    row_id = HelperGroup.insert_into_group_message_db(m, true);
                }
                finally
                {
                    if (row_id < 0)
                    {
                        GroupCaptionHold.drop(groupId, at);
                    }
                }
                if (row_id < 0)
                {
                    Log.i(TAG, "writeWaitingGroupCaption:not written part=" + j + "/" + parts.size());
                    break;
                }
                written.add(at);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "writeWaitingGroupCaption:EE:" + e.getMessage());
        }
        return written;
    }

    /** Our row of a text to the group, dated {@code sentTimestamp} here, with toxcore's id or the PENDING one. */
    private static com.zoffcc.applications.sorm.GroupMessage ownGroupTextRow(final String groupId,
                                                                            final long groupNum, final String text,
                                                                            final long sentTimestamp,
                                                                            final String messageIdTox)
    {
        final com.zoffcc.applications.sorm.GroupMessage m = new com.zoffcc.applications.sorm.GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = MainActivity.tox_group_self_get_public_key(groupNum).toUpperCase();
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.tox_group_peername = null;
        m.private_message = 0;
        m.group_identifier = groupId.toLowerCase();
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = text;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = messageIdTox;
        return m;
    }

    public static List<Uri> collectUris(final Intent data)
    {
        final List<Uri> uris = new ArrayList<>();
        if (data == null)
        {
            return uris;
        }

        if (data.getClipData() != null)
        {
            final int count = data.getClipData().getItemCount();
            for (int i = 0; i < count; i++)
            {
                final Uri uri = data.getClipData().getItemAt(i).getUri();
                if (uri != null)
                {
                    uris.add(uri);
                }
            }
        }

        if (uris.isEmpty() && data.getData() != null)
        {
            uris.add(data.getData());
        }

        final List<Uri> deduped = new ArrayList<>();
        final Set<String> seen = new LinkedHashSet<>();
        for (Uri uri : uris)
        {
            if (uri == null)
            {
                continue;
            }
            if (seen.add(uri.toString()))
            {
                deduped.add(uri);
            }
        }

        return deduped;
    }

    static boolean allPreviewableMedia(final Context context, final List<Uri> uris)
    {
        if (uris.isEmpty())
        {
            return false;
        }

        for (Uri uri : uris)
        {
            if (!isPreviewableMedia(context, uri))
            {
                return false;
            }
        }
        return true;
    }

    static boolean isPreviewableMedia(final Context context, final Uri uri)
    {
        if (context == null || uri == null)
        {
            return false;
        }

        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG goes as a file, without the preview of photos, which
        // draws no picture of it.
        try
        {
            final String mime = context.getContentResolver().getType(uri);
            if (mime != null)
            {
                return (mime.startsWith("image/") && !LargeFileRules.svgType(mime)) || mime.startsWith("video/");
            }
        }
        catch (Exception ignored)
        {
        }

        try
        {
            final DocumentFile doc = DocumentFile.fromSingleUri(context, uri);
            if (doc != null)
            {
                final String mime = doc.getType();
                if (mime != null)
                {
                    return (mime.startsWith("image/") && !LargeFileRules.svgType(mime)) || mime.startsWith("video/");
                }
                final String name = doc.getName();
                if (name != null)
                {
                    final String lower = name.toLowerCase();
                    return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                            || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".heic")
                            || lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv")
                            || lower.endsWith(".webm") || lower.endsWith(".3gp");
                }
            }
        }
        catch (Exception ignored)
        {
        }

        return false;
    }

    /**
     * KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): whether {@code uri} is an SVG, which goes as a file: by the type
     * its provider gives it, or, when that is no type of a picture or a video, by its name (LargeFileRules.svgName and
     * svgType), as {@link #isPreviewableMedia} reads a file.
     */
    static boolean isSvg(final Context context, final Uri uri)
    {
        if (context == null || uri == null)
        {
            return false;
        }
        try
        {
            final String mime = context.getContentResolver().getType(uri);
            if (mime != null && (mime.startsWith("image/") || mime.startsWith("video/")))
            {
                return LargeFileRules.svgType(mime);
            }
        }
        catch (Exception ignored)
        {
        }
        try
        {
            final DocumentFile doc = DocumentFile.fromSingleUri(context, uri);
            return (doc != null) && (LargeFileRules.svgType(doc.getType()) || LargeFileRules.svgName(doc.getName()));
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    static boolean isVideoUri(final Context context, final Uri uri)
    {
        try
        {
            final String mime = context.getContentResolver().getType(uri);
            if (mime != null)
            {
                return mime.startsWith("video/");
            }
        }
        catch (Exception ignored)
        {
        }

        try
        {
            final DocumentFile doc = DocumentFile.fromSingleUri(context, uri);
            if (doc != null && doc.getType() != null)
            {
                return doc.getType().startsWith("video/");
            }
        }
        catch (Exception ignored)
        {
        }

        return false;
    }
}
