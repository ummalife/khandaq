package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;


import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.drawable.DrawableCompat;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.io.File;
import java.util.List;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.HelperFiletransfer.guess_group_message_file_mime_type;
import static com.zoffcc.applications.trifa.HelperFiletransfer.guess_message_file_mime_type;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isIocipherVirtualPath;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isGroupMessageMediaOpenable;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isGroupMessageMediaReady;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isGroupVoiceMessage;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isMediaFileReadyToView;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isMessageMediaReady;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isVoiceMessage;
import static com.zoffcc.applications.trifa.HelperGeneric.copy_vfs_file_to_real_file;
import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_TMP_DIR;
import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;

public final class ChatMediaHelper
{
    private static final String TAG = "trifa.ChatMediaHelper";

    public static final String EXTRA_MODE = "media_mode";
    public static final String EXTRA_VFS_PATH = "vfs_path";
    public static final String EXTRA_EXPORT_PATH = "export_path";
    public static final String EXTRA_STORAGE_FRAMEWORK = "storage_frame_work";
    public static final String EXTRA_MESSAGE_ID = "message_id";
    public static final String EXTRA_MIME_TYPE = "mime_type";
    // KHANDAQ (Figma): sender name + timestamp shown in the media viewer overlay bar.
    public static final String EXTRA_SENDER_NAME = "sender_name";
    public static final String EXTRA_TIMESTAMP = "timestamp_millis";
    // KHANDAQ (Khandaq Testers 8263): the name of a file the PDF viewer shows and hands to another app.
    public static final String EXTRA_DISPLAY_NAME = "display_name";
    // KHANDAQ (task 14, 03.12.2026): the chat of the message a viewer shows, a person's or a group's, put there by
    // what opens the viewer; Save to the phone of one photo or video reads its row by it and EXTRA_MESSAGE_ID. A
    // viewer without it offers no Save: the chat is never guessed from the path.
    public static final String EXTRA_MESSAGE_CHAT = "message_chat";
    static final String CHAT_PERSON = "person";
    static final String CHAT_GROUP = "group";

    public static final String MODE_IMAGE = "image";
    public static final String MODE_VIDEO = "video";

    static final String PDF_MIME_TYPE = "application/pdf";

    private ChatMediaHelper()
    {
    }

    // 1:1 sender: incoming (direction 0) = friend's display name; outgoing = own name.
    // KHANDAQ (docs/NAMES.md §7, QA 01.12): our own name over the photo through the display path, cleaned, as the
    // chat's header shows it; the viewer showed it as kept ("QA074" under a header of "QA").
    static String senderNameForMessage(final Message message)
    {
        if (message == null)
        {
            return "";
        }
        if (message.direction == 0)
        {
            final String name = HelperFriend.get_friend_name_from_pubkey(message.tox_friendpubkey);
            return (name == null) ? "" : name;
        }
        return NameRules.sanitizeIncomingName(TRIFAGlobals.global_my_name);
    }

    // timestampMillis: Message.sent_timestamp is already in milliseconds (System.currentTimeMillis()).
    static void putMediaMeta(final Intent intent, final String senderName, final long timestampMillis)
    {
        if (intent == null)
        {
            return;
        }
        intent.putExtra(EXTRA_SENDER_NAME, (senderName == null) ? "" : senderName);
        intent.putExtra(EXTRA_TIMESTAMP, timestampMillis);
    }

    /** KHANDAQ (task 14, 03.12.2026): the message a viewer shows, its id and the chat it is in. */
    static void putMessage(final Intent intent, final long messageId, final boolean group)
    {
        if (intent == null)
        {
            return;
        }
        intent.putExtra(EXTRA_MESSAGE_ID, messageId);
        intent.putExtra(EXTRA_MESSAGE_CHAT, group ? CHAT_GROUP : CHAT_PERSON);
    }

    /**
     * KHANDAQ (inbox #137, docs/DESIGN-history-new-members.md rule 31; accessibility A-39): whether the viewer that
     * {@code intent} opened shows a group's picture a new member got as a preview, by the message its opener put in
     * (putMessage). Not for a person's chat, a viewer told no message, a row that is not here, or no database yet.
     */
    static boolean isGroupPreview(final Context context, final Intent intent)
    {
        if ((context == null) || (intent == null) || !CHAT_GROUP.equals(intent.getStringExtra(EXTRA_MESSAGE_CHAT)))
        {
            return false;
        }
        try
        {
            final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(
                    intent.getLongExtra(EXTRA_MESSAGE_ID, -1L)).toList();
            if ((rows == null) || rows.isEmpty())
            {
                return false;
            }
            final GroupMessage m = rows.get(0);
            return NewMemberHistoryStore.isPreview(NewMemberHistoryStore.prefs(context), m.group_identifier,
                                                   m.msg_id_hash);
        }
        catch (Exception e)
        {
            Log.i(TAG, "isGroupPreview:EE:" + e.getMessage());
            return false;
        }
    }

    // KHANDAQ (Figma): fills the media viewer top overlay (back + sender name + date).
    static void bindMediaOverlay(final android.app.Activity activity)
    {
        if (activity == null)
        {
            return;
        }
        darkStatusBar(activity);
        final View backButton = activity.findViewById(R.id.media_overlay_back);
        if (backButton != null)
        {
            backButton.setOnClickListener(v -> activity.finish());
        }

        final Intent intent = activity.getIntent();
        final String senderName = (intent == null) ? "" : intent.getStringExtra(EXTRA_SENDER_NAME);
        final long timestampMillis = (intent == null) ? 0L : intent.getLongExtra(EXTRA_TIMESTAMP, 0L);

        final android.widget.TextView nameView = activity.findViewById(R.id.media_overlay_name);
        if (nameView != null)
        {
            if ((senderName != null) && (!senderName.isEmpty()))
            {
                nameView.setText(senderName);
                nameView.setVisibility(View.VISIBLE);
            }
            else
            {
                nameView.setVisibility(View.GONE);
            }
        }

        final android.widget.TextView dateView = activity.findViewById(R.id.media_overlay_date);
        if (dateView != null)
        {
            if (timestampMillis > 0L)
            {
                dateView.setText(overlayWhen(activity, timestampMillis));
                dateView.setVisibility(View.VISIBLE);
            }
            else
            {
                dateView.setVisibility(View.GONE);
            }
        }
    }

    /**
     * KHANDAQ (redesign v2, C05 viewer; DECISIONS-W1): when the item was sent, as the kit's viewer writes it under the
     * sender: the day as the log marks it ("Today", "Yesterday", "11 November") and the time of day as the bubble writes
     * it, apart by the app's middle dot (whenOf), in the digits of the language.
     */
    static String overlayWhen(final Context context, final long timestampMillis)
    {
        return AirUi.localDigits(context, whenOf(AirTranscript.dayText(context, timestampMillis),
                                                 MessageClock.timeOfDay(context, timestampMillis)));
    }

    /** The day and the time apart by the app's middle dot (AirForward.DOT); the time alone without a day. */
    static String whenOf(final String day, final String time)
    {
        return (day == null || day.isEmpty()) ? time : day + AirForward.DOT + time;
    }

    /**
     * KHANDAQ (redesign v2, C05 viewer; DECISIONS-W1): a viewer is black up to the top edge: the status bar takes the
     * viewer's own ground, with light icons, in both themes, as the call screen's does.
     */
    static void darkStatusBar(final android.app.Activity activity)
    {
        try
        {
            final View content = activity.findViewById(android.R.id.content);
            final View root = (content instanceof android.view.ViewGroup)
                              && (((android.view.ViewGroup) content).getChildCount() > 0)
                              ? ((android.view.ViewGroup) content).getChildAt(0) : content;
            if ((root == null) || !(root.getBackground() instanceof android.graphics.drawable.ColorDrawable))
            {
                return;
            }
            final android.view.Window window = activity.getWindow();
            window.setStatusBarColor(((android.graphics.drawable.ColorDrawable) root.getBackground()).getColor());
            androidx.core.view.WindowCompat.getInsetsController(window, window.getDecorView())
                                        .setAppearanceLightStatusBars(false);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "darkStatusBar:EE:" + e.getMessage());
        }
    }

    public static void openMessageMedia(final Context context, final Message message, final String exportPath)
    {
        if ((context == null) || (message == null))
        {
            return;
        }

        if (!ensureMessageMediaOpenable(context, message, exportPath))
        {
            return;
        }

        // KHANDAQ (MED-29): a name that gives no type is drawn by its first bytes once whole (PictureHead).
        final String mimeType = PictureHead.drawnType(context, message);

        if ((mimeType != null) && mimeType.startsWith("image/"))
        {
            openImageViewer(context, message, exportPath, mimeType);
            return;
        }

        if ((mimeType != null) && mimeType.startsWith("video/"))
        {
            openVideoViewer(context, message.filename_fullpath, message.id, false, message.storage_frame_work,
                            exportPath, mimeType, senderNameForMessage(message), message.sent_timestamp);
            return;
        }

        // KHANDAQ (Khandaq Testers 8263): a PDF opens in the app; any other document still opens elsewhere.
        if (opensInPdfViewer(mimeType))
        {
            openPdfViewer(context, message.filename_fullpath, message.storage_frame_work, exportPath,
                          fileDisplayName(message.text, null, message.filename_fullpath));
            return;
        }

        if (exportPath != null)
        {
            HelperFiletransfer.open_local_file(exportPath, context);
            return;
        }

        if (VFS_ENCRYPT)
        {
            try
            {
                final Uri uri = Uri.parse(IOCipherContentProvider.FILES_URI + message.filename_fullpath);
                final Intent sendIntent = new Intent(Intent.ACTION_VIEW, uri);
                context.startActivity(sendIntent);
            }
            catch (Exception e)
            {
                Log.i(TAG, "openMessageMedia:fallback:EE:" + e.getMessage());
                AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
            }
        }
    }

    /**
     * KHANDAQ (MED-29): each way to the photo viewer tells it the type it opens by (EXTRA_MIME_TYPE), that of the
     * first bytes for a picture named without a known extension, which its Share and Open in another app hand over.
     */
    public static void openImageViewer(Context context, Message message, String exportPath, String mimeType)
    {
        if ((context == null) || (message == null))
        {
            return;
        }

        if (!isMediaFileReadyToView(message.filename_fullpath, message.storage_frame_work, exportPath))
        {
            showMediaNotReady(context, message, null, exportPath);
            return;
        }

        final String sn = senderNameForMessage(message);
        final long ts = message.sent_timestamp;

        try
        {
            if ((message.storage_frame_work) && (exportPath == null))
            {
                final Intent intent = new Intent(context, ImageviewerActivity_SD.class);
                putMediaMeta(intent, sn, ts);
                putMessage(intent, message.id, false);
                intent.putExtra(EXTRA_MIME_TYPE, mimeType);
                intent.putExtra("image_filename", message.filename_fullpath);
                intent.putExtra("image_cache_key", message.filename_fullpath + "#" + message.id);
                intent.putExtra("storage_frame_work", "1");
                context.startActivity(intent);
                return;
            }

            if (exportPath != null)
            {
                final Intent intent = new Intent(context, ImageviewerActivity_SD.class);
                putMediaMeta(intent, sn, ts);
                putMessage(intent, message.id, false);
                intent.putExtra(EXTRA_MIME_TYPE, mimeType);
                intent.putExtra("image_filename", exportPath);
                intent.putExtra("image_cache_key", exportPath + "#" + message.id);
                context.startActivity(intent);
                return;
            }

            final String localPath = message.filename_fullpath;
            if ((localPath != null) && (!localPath.isEmpty()) && (!localPath.startsWith("content://"))
                    && (!isIocipherVirtualPath(localPath)))
            {
                final java.io.File directLocal = new java.io.File(localPath);
                if (directLocal.isFile() && directLocal.length() > 0L)
                {
                    final Intent intent = new Intent(context, ImageviewerActivity_SD.class);
                putMediaMeta(intent, sn, ts);
                    putMessage(intent, message.id, false);
                    intent.putExtra(EXTRA_MIME_TYPE, mimeType);
                    intent.putExtra("image_filename", directLocal.getAbsolutePath());
                    intent.putExtra("image_cache_key", directLocal.getAbsolutePath() + "#" + message.id);
                    context.startActivity(intent);
                    return;
                }
            }

            if (VFS_ENCRYPT && isIocipherVirtualPath(localPath))
            {
                // KHANDAQ: decrypting a multi-MB image out of the encrypted VFS is a full
                // read+AES+write loop — the video path already does this off the UI thread (see
                // bindVideoPreview), but the image tap ran it inline and froze the UI on every open.
                // Do the copy on a background thread, then start the viewer back on the main thread.
                final long msg_id = message.id;
                final String vfsLocalPath = localPath;
                new Thread(() -> {
                    String cachedPath;
                    try
                    {
                        cachedPath = resolveVfsToCachedPath(vfsLocalPath, "_dmview");
                    }
                    catch (Exception e)
                    {
                        Log.i(TAG, "openImageViewer:vfs_cache:EE:" + e.getMessage());
                        cachedPath = vfsLocalPath;
                    }
                    final String finalPath = cachedPath;
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                        try
                        {
                            final Intent intent = new Intent(context, ImageviewerActivity_SD.class);
                            putMediaMeta(intent, sn, ts);
                            putMessage(intent, msg_id, false);
                            intent.putExtra(EXTRA_MIME_TYPE, mimeType);
                            intent.putExtra("image_filename", finalPath);
                            intent.putExtra("image_cache_key", finalPath + "#" + msg_id);
                            context.startActivity(intent);
                        }
                        catch (Exception e2)
                        {
                            Log.i(TAG, "openImageViewer:vfs_start:EE:" + e2.getMessage());
                        }
                    });
                }, "img-vfs-decrypt").start();
                return;
            }

            final java.io.File direct = new java.io.File(message.filename_fullpath);
            if (direct.exists() && direct.isFile())
            {
                final Intent intent = new Intent(context, ImageviewerActivity_SD.class);
                putMediaMeta(intent, sn, ts);
                putMessage(intent, message.id, false);
                intent.putExtra(EXTRA_MIME_TYPE, mimeType);
                intent.putExtra("image_filename", direct.getAbsolutePath());
                intent.putExtra("image_cache_key", direct.getAbsolutePath() + "#" + message.id);
                context.startActivity(intent);
                return;
            }

            showMediaNotReady(context, message, null, exportPath);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
        }
    }

    public static void openGroupMessageMedia(final Context context, final GroupMessage message,
                                             final String exportPath)
    {
        if ((context == null) || (message == null))
        {
            return;
        }

        final GroupMessage fresh = HelperFiletransfer.reloadGroupMessageFromDb(message);

        // KHANDAQ (#120): an incoming group file that has not been downloaded yet (attachment policy =
        // Никогда / Wi-Fi-only off Wi-Fi, so the broadcast chunks were dropped) renders as a loading
        // placeholder. A tap is an explicit "download it now" — set the per-file bypass marker and kick
        // off the fetch instead of silently doing nothing; progress then replaces the placeholder.
        if ((fresh != null) && (fresh.direction == 0)
                && !HelperFiletransfer.isGroupMessageMediaReady(fresh, null)
                && !HelperGroup.ngc_incoming_download_allowed(fresh))
        {
            HelperGroup.mark_ngc_manual_download_requested(fresh.group_identifier, fresh.msg_id_hash);
            HelperGroup.retry_group_incoming_file_download(fresh);
            HelperGeneric.display_toast(context.getString(R.string.file_transfer_downloading), false, 0);
            return;
        }

        if (!ensureGroupMessageMediaOpenable(context, fresh, exportPath))
        {
            return;
        }

        // KHANDAQ (MED-29): a name that gives no type is drawn by its first bytes once whole (PictureHead).
        final String mimeType = PictureHead.drawnType(context, fresh);

        if ((mimeType != null) && mimeType.startsWith("image/"))
        {
            openGroupImageViewer(context, fresh, exportPath, mimeType);
            return;
        }

        if ((mimeType != null) && mimeType.startsWith("video/"))
        {
            final String mediaPath = HelperFiletransfer.resolveGroupMessageMediaPath(fresh);
            openVideoViewer(context, mediaPath, fresh.id, true, fresh.storage_frame_work, exportPath,
                            mimeType, "", fresh.sent_timestamp);
            return;
        }

        // KHANDAQ (Khandaq Testers 8263): a PDF opens in the app; any other document still opens elsewhere.
        if (opensInPdfViewer(mimeType))
        {
            final String mediaPath = HelperFiletransfer.resolveGroupMessageMediaPath(fresh);
            openPdfViewer(context, mediaPath, fresh.storage_frame_work, exportPath,
                          fileDisplayName(fresh.text, fresh.file_name, mediaPath));
            return;
        }

        if (exportPath != null)
        {
            HelperFiletransfer.open_local_file(exportPath, context);
            return;
        }

        final String mediaPath = HelperFiletransfer.resolveGroupMessageMediaPath(fresh);
        if (VFS_ENCRYPT && (mediaPath != null) && !mediaPath.isEmpty())
        {
            try
            {
                final Uri uri = Uri.parse(IOCipherContentProvider.FILES_URI + mediaPath);
                final Intent sendIntent = new Intent(Intent.ACTION_VIEW, uri);
                context.startActivity(sendIntent);
            }
            catch (Exception e)
            {
                Log.i(TAG, "openGroupMessageMedia:fallback:EE:" + e.getMessage());
                AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
            }
        }
    }

    private static void openGroupImageViewer(final Context context, final GroupMessage message,
                                             final String exportPath, final String mimeType)
    {
        if ((context == null) || (message == null))
        {
            return;
        }

        final String mediaPath = HelperFiletransfer.resolveGroupMessageMediaPath(message);
        if ((mediaPath == null) || mediaPath.isEmpty())
        {
            AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
            return;
        }

        try
        {
            if ((message.storage_frame_work) && (exportPath == null))
            {
                launchGroupImageViewerSd(context, mediaPath, message.id, true, message.sent_timestamp, mimeType);
                return;
            }

            if (exportPath != null)
            {
                launchGroupImageViewerSd(context, exportPath, message.id, false, message.sent_timestamp, mimeType);
                return;
            }

            if ((!mediaPath.startsWith("content://")) && (!isIocipherVirtualPath(mediaPath)))
            {
                final java.io.File directLocal = new java.io.File(mediaPath);
                if (directLocal.isFile() && directLocal.length() > 0L)
                {
                    launchGroupImageViewerSd(context, directLocal.getAbsolutePath(), message.id, false,
                                             message.sent_timestamp, mimeType);
                    return;
                }
            }

            if (VFS_ENCRYPT && isIocipherVirtualPath(mediaPath))
            {
                // Same VFS path + Glide settings as group chat thumbnails (iocipher File + RESOURCE cache).
                launchGroupImageViewerSd(context, mediaPath, message.id, false, message.sent_timestamp, mimeType);
                return;
            }

            final java.io.File direct = new java.io.File(mediaPath);
            if (direct.isFile() && direct.length() > 0L)
            {
                launchGroupImageViewerSd(context, direct.getAbsolutePath(), message.id, false,
                                         message.sent_timestamp, mimeType);
                return;
            }

            AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
        }
    }

    private static void launchGroupImageViewerSd(final Context context, final String imagePath,
                                                 final long messageId, final boolean storageFramework,
                                                 final long timestampSecs, final String mimeType)
    {
        final Intent intent = new Intent(context, ImageviewerActivity_SD.class);
        intent.putExtra("image_filename", imagePath);
        intent.putExtra("image_cache_key", imagePath + "#" + messageId);
        if (storageFramework)
        {
            intent.putExtra("storage_frame_work", "1");
        }
        // Group sender name resolution is deferred (gallery phase); show date only for now.
        putMediaMeta(intent, "", timestampSecs);
        putMessage(intent, messageId, true);
        // KHANDAQ (MED-29): the type it opens by, for its Share and Open in another app (openImageViewer).
        intent.putExtra(EXTRA_MIME_TYPE, mimeType);
        context.startActivity(intent);
    }

    public static void openVideoViewer(Context context, Message message, String exportPath, String mimeType)
    {
        openVideoViewer(context, message.filename_fullpath, message.id, false, message.storage_frame_work, exportPath,
                        mimeType, senderNameForMessage(message), message.sent_timestamp);
    }

    static void openVideoViewer(final Context context, final String vfsPath, final long messageId,
                                final boolean group, final boolean storageFramework, final String exportPath,
                                final String mimeType, final String senderName, final long timestampSecs)
    {
        if (context == null)
        {
            return;
        }

        if (!isMediaFileReadyToView(vfsPath, storageFramework, exportPath))
        {
            return;
        }

        try
        {
            final Intent intent = new Intent(context, MediaViewerActivity.class);
            intent.putExtra(EXTRA_MODE, MODE_VIDEO);
            intent.putExtra(EXTRA_VFS_PATH, vfsPath);
            if (exportPath != null)
            {
                intent.putExtra(EXTRA_EXPORT_PATH, exportPath);
            }
            if (storageFramework)
            {
                intent.putExtra(EXTRA_STORAGE_FRAMEWORK, "1");
            }
            putMessage(intent, messageId, group);
            intent.putExtra(EXTRA_MIME_TYPE, mimeType);
            putMediaMeta(intent, senderName, timestampSecs);
            context.startActivity(intent);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
        }
    }

    /** KHANDAQ (Khandaq Testers 8263): the documents the app shows itself, in PdfViewerActivity. */
    static boolean opensInPdfViewer(final String mimeType)
    {
        return PDF_MIME_TYPE.equalsIgnoreCase(mimeType);
    }

    static void openPdfViewer(final Context context, final String path, final boolean storageFramework,
                              final String exportPath, final String displayName)
    {
        try
        {
            final Intent intent = new Intent(context, PdfViewerActivity.class);
            intent.putExtra(EXTRA_VFS_PATH, path);
            if (exportPath != null)
            {
                intent.putExtra(EXTRA_EXPORT_PATH, exportPath);
            }
            if (storageFramework)
            {
                intent.putExtra(EXTRA_STORAGE_FRAMEWORK, "1");
            }
            intent.putExtra(EXTRA_MIME_TYPE, PDF_MIME_TYPE);
            intent.putExtra(EXTRA_DISPLAY_NAME, displayName);
            context.startActivity(intent);
        }
        catch (Exception e)
        {
            Log.i(TAG, "openPdfViewer:EE:" + e.getClass().getSimpleName());
            AirComposerNotice.say(context.getString(R.string.chat_opening_file_failed), true);
        }
    }

    /** The name a file is shown under: the first line of its message, else its stored name, else its path's. */
    static String fileDisplayName(final String text, final String fileName, final String path)
    {
        final String fromText = HelperFiletransfer.display_name_from_message_text(text);
        if ((fromText != null) && !fromText.isEmpty())
        {
            return fromText;
        }
        if ((fileName != null) && !fileName.isEmpty())
        {
            return fileName;
        }
        if ((path != null) && !path.isEmpty() && !path.startsWith("content://"))
        {
            return new File(path).getName();
        }
        return null;
    }

    public static String messageMediaDisplayLabel(Context context, Message message)
    {
        if (isVoiceMessage(message))
        {
            return context.getString(R.string.voice_message_label);
        }

        final String mimeType = guess_message_file_mime_type(context, message);
        if (mimeType != null)
        {
            if (mimeType.startsWith("image/"))
            {
                return context.getString(R.string.media_label_photo);
            }
            if (mimeType.startsWith("video/"))
            {
                return context.getString(R.string.media_label_video);
            }
            if (mimeType.startsWith("audio/"))
            {
                return context.getString(R.string.media_label_audio);
            }
        }

        return HelperFiletransfer.outgoingFileDisplayLabel(context, message);
    }

    public static String groupMessageMediaDisplayLabel(final Context context, final GroupMessage message)
    {
        if (HelperFiletransfer.isGroupVoiceMessage(message))
        {
            return context.getString(R.string.voice_message_label);
        }

        final String mimeType = guess_group_message_file_mime_type(context, message);
        if (mimeType != null)
        {
            if (mimeType.startsWith("image/"))
            {
                return context.getString(R.string.media_label_photo);
            }
            if (mimeType.startsWith("video/"))
            {
                return context.getString(R.string.media_label_video);
            }
            if (mimeType.startsWith("audio/"))
            {
                return context.getString(R.string.media_label_audio);
            }
        }

        return HelperFiletransfer.groupFileDisplayLabel(context, message);
    }

    public static void bindVideoPreview(final Context context, final Message message, final String exportPath,
                                        final ImageView previewImage)
    {
        bindVideoPreview(context, message.filename_fullpath, message.id, exportPath, previewImage);
    }

    // KHANDAQ (#172): composed video thumbnails (frame + play overlay) cached per
    // file, so a rebind reuses the ready bitmap instead of re-extracting the frame through a spinner.
    // KHANDAQ (task 18, X1c): counted in bytes, an eighth of the heap and no more than 48 MB.
    static final int VIDEO_THUMB_CACHE_BYTES = (int) Math.min(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8);
    private static final android.util.LruCache<String, Bitmap> video_thumb_cache =
            newVideoThumbCache(VIDEO_THUMB_CACHE_BYTES);

    static android.util.LruCache<String, Bitmap> newVideoThumbCache(final int maxBytes)
    {
        return new android.util.LruCache<String, Bitmap>(maxBytes)
        {
            @Override
            protected int sizeOf(String key, Bitmap value)
            {
                return value.getAllocationByteCount();
            }
        };
    }

    @androidx.annotation.VisibleForTesting
    static android.util.LruCache<String, Bitmap> videoThumbCache()
    {
        return video_thumb_cache;
    }

    /** Told the length of a video, on the main thread; -1 when it is not known. */
    interface VideoLengthShown
    {
        void onLength(long durationMs);
    }

    // KHANDAQ (owner task 4, QA 01.12): the lengths found for the pictures above, for a picture bound again.
    private static final android.util.LruCache<String, Long> video_length_cache = new android.util.LruCache<>(48);

    /**
     * A video's picture: its frame and a play button (#172, #173), square-cornered: its bubble cuts it (#102). Its
     * length goes to {@code onLength}, to show over the picture: over a cell of an album (MediaAlbumUi.CellView), over
     * the start of the top of a video on its own (AirFileEntry). Cropped to its share of the grid, a badge drawn on the
     * frame lost its start or the whole of itself. KHANDAQ (task 14, DESIGN-media-albums.md 1.2): {@code playOnFrame}
     * false gives the frame alone, for a cell of an album, which draws its play glyph as a view of its own
     * (MediaAlbumUi.CellView): its place and size follow the plates over the grid. That frame is cached apart.
     */
    static void bindVideoPreview(final Context context, final String vfsPath, final long messageId,
                                 final String exportPath, final ImageView previewImage,
                                 final VideoLengthShown onLength, final boolean playOnFrame)
    {
        bindVideoPreviewSavedLater(context, vfsPath, messageId, () -> exportPath, previewImage, onLength, playOnFrame);
    }

    /**
     * The same, with where a file of theirs was saved to the phone asked on the preview's own thread, only when its
     * picture is not in memory. KHANDAQ (ANR, 17.12.2026): an album's cell on the main thread asked FileDB and the
     * phone's folder for it at every bind (MediaAlbumUi.Cell.drawnDirect).
     */
    static void bindVideoPreviewSavedLater(final Context context, final String vfsPath, final long messageId,
                                           final Supplier<String> exportPath, final ImageView previewImage,
                                           final VideoLengthShown onLength, final boolean playOnFrame,
                                           final boolean circle)
    {
        // KHANDAQ (task 47): a circle's cover is kept apart from the picture of the same file as a video.
        final String cacheKey = (circle ? "cover:" : "") + (playOnFrame ? vfsPath : "frame:" + vfsPath);
        final String previewSig = (circle ? "cover:" : "") + (playOnFrame ? "vid:" : "vidframe:") + messageId + ":"
                                  + vfsPath;
        final RequestOptions glideOptions = new RequestOptions().centerCrop();

        // Cached composed thumb → bind synchronously, no spinner, no flicker (#172).
        // KHANDAQ (beta 2026-11-20): through Glide's memory, which hands the picture back in the same frame.
        // skipMemoryCache(true) made every bind decode it again on another thread: the rows clear the preview first
        // (hideMediaPreview), so it stood blank for a few frames each time a row was drawn whole, and a video being
        // sent to a group blinked with its progress (Khandaq Testers, Android, 8240). The model is the cached bitmap
        // itself, so the memory holds one copy of it at the size of the box.
        final Bitmap cached = video_thumb_cache.get(cacheKey);
        if (cached != null)
        {
            final Long length = video_length_cache.get(vfsPath);
            onLength.onLength((length != null) ? length : -1);
            previewImage.setTag(R.id.ft_preview_image, previewSig);
            GlideApp.with(context).load(cached).
                    diskCacheStrategy(DiskCacheStrategy.NONE).
                    apply(glideOptions).into(previewImage);
            return;
        }

        // Only flash the spinner when the DISPLAYED video actually changes on this view.
        if (! previewSig.equals(previewImage.getTag(R.id.ft_preview_image)))
        {
            previewImage.setImageResource(R.drawable.round_loading_animation);
            previewImage.setTag(R.id.ft_preview_image, previewSig);
            // Not the length of the video this view showed before.
            onLength.onLength(-1);
        }

        // KHANDAQ (W2): where a video has no frame to show, the play plate its own 36 in the middle of the preview,
        // never stretched over it by the preview's crop (centred).
        final android.graphics.drawable.Drawable playOverlay =
                centred(glyphOnMediaPlate(context, R.drawable.kq_ic_play_filled));

        new Thread()
        {
            @Override
            public void run()
            {
                Bitmap frame = null;
                long durationMs = -1;
                String localPath = null;
                String storePath = null;
                try
                {
                    localPath = exportPath.get();
                    if ((localPath == null) || localPath.isEmpty())
                    {
                        localPath = null;
                        final java.io.File direct = new java.io.File(vfsPath);
                        if (direct.exists() && (direct.length() > 0))
                        {
                            localPath = direct.getAbsolutePath();
                        }
                        else if (VFS_ENCRYPT)
                        {
                            // KHANDAQ (task 18, X1c): read from the encrypted store as it is, with no copy of it.
                            storePath = vfsPath;
                        }
                    }

                    if ((localPath != null) || (storePath != null))
                    {
                        // Its frame, its length and (task 14, part 2) its shape for the grid of an album, from one
                        // read of the file.
                        final VideoPreview preview = VideoPreview.read(vfsPath, localPath, storePath,
                                                                       videoThumbMaxSide(context), circle);
                        frame = preview.frame;
                        durationMs = preview.durationMs;
                    }
                }
                catch (Exception e)
                {
                    Log.i(TAG, "bindVideoPreview:EE:" + e.getMessage());
                }

                // KHANDAQ (#173): make a video look like a video — Telegram-style centered play
                // button composed onto the thumbnail itself; its length is shown over it (#102).
                Bitmap composed = null;
                if (frame != null)
                {
                    composed = frame;
                    if (playOnFrame)
                    {
                        composed = composeVideoThumb(frame);
                    }
                    if (composed != frame)
                    {
                        frame.recycle();
                    }
                    video_thumb_cache.put(cacheKey, composed);
                    video_length_cache.put(vfsPath, durationMs);
                }
                else
                {
                    // KHANDAQ (QA 02.10): no decodable frame (a codec this device cannot decode, a
                    // damaged file) — still draw a video tile, not the bare white glyph that was
                    // invisible on the light wallpaper. Not cached: the next bind tries the file again.
                    composed = playOnFrame ? composeVideoThumb(videoPlaceholderFrame()) : videoPlaceholderFrame();
                }

                final Bitmap frameFinal = composed;
                final long lengthFinal = durationMs;
                new Handler(Looper.getMainLooper()).post(new Runnable()
                {
                    @Override
                    public void run()
                    {
                        // A recycled view may already display another message — don't clobber it.
                        if (! previewSig.equals(previewImage.getTag(R.id.ft_preview_image)))
                        {
                            return;
                        }
                        onLength.onLength(lengthFinal);

                        if (frameFinal != null)
                        {
                            // In Glide's memory too, so that the next bind of the cached bitmap finds it there.
                            GlideApp.
                                    with(context).
                                    load(frameFinal).
                                    diskCacheStrategy(DiskCacheStrategy.NONE).
                                    apply(glideOptions).
                                    placeholder(R.drawable.round_loading_animation).
                                    // A cell of an album draws its own play glyph over whatever it shows.
                                    error(playOnFrame ? playOverlay : null).
                                    into(previewImage);
                        }
                        else
                        {
                            // Not through Glide, whose crop would stretch it: the plate as it is, in the middle.
                            GlideApp.with(context).clear(previewImage);
                            previewImage.setImageDrawable(playOverlay);
                        }
                    }
                });
            }
        }.start();
    }

    /** As above, for any video but a circle. */
    static void bindVideoPreviewSavedLater(final Context context, final String vfsPath, final long messageId,
                                           final Supplier<String> exportPath, final ImageView previewImage,
                                           final VideoLengthShown onLength, final boolean playOnFrame)
    {
        bindVideoPreviewSavedLater(context, vfsPath, messageId, exportPath, previewImage, onLength, playOnFrame, false);
    }

    /**
     * KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): the picture of a circle, its cover (VideoPreview.coverOf),
     * in the conversation, in a reply's quote and in the gallery.
     */
    static void bindCirclePreview(final Context context, final String vfsPath, final long messageId,
                                  final String exportPath, final ImageView previewImage,
                                  final VideoLengthShown onLength, final boolean playOnFrame)
    {
        bindVideoPreviewSavedLater(context, vfsPath, messageId, () -> exportPath, previewImage, onLength, playOnFrame,
                                   true);
    }

    /** As above, with the play button on the frame. */
    static void bindVideoPreview(final Context context, final String vfsPath, final long messageId,
                                 final String exportPath, final ImageView previewImage,
                                 final VideoLengthShown onLength)
    {
        bindVideoPreview(context, vfsPath, messageId, exportPath, previewImage, onLength, true);
    }

    /** As above, for a video on its own: its length stands over the start of the top of its picture. */
    static void bindVideoPreview(final Context context, final String vfsPath, final long messageId,
                                 final String exportPath, final ImageView previewImage)
    {
        bindVideoPreview(context, vfsPath, messageId, exportPath, previewImage,
                         durationMs -> AirFileEntry.showLength(previewImage, durationMs));
    }

    /**
     * KHANDAQ (task 18, X1c): the longest side of a video's frame: what the largest box of a preview shows, so that
     * the frame at the video's own size is never made.
     */
    static int videoThumbMaxSide(final Context context)
    {
        return Math.max(1, Math.max(ChatBubbleUiHelper.media_thumb_max_w_px(context),
                                    ChatBubbleUiHelper.media_thumb_max_h_px(context)));
    }

    /** Telegram-style video thumb: frame + centered play circle (#173). */
    static Bitmap composeVideoThumb(final Bitmap frame)
    {
        try
        {
            final Bitmap out = frame.copy(Bitmap.Config.ARGB_8888, true);
            final android.graphics.Canvas canvas = new android.graphics.Canvas(out);
            final int w = out.getWidth();
            final int h = out.getHeight();
            final float base = Math.min(w, h);

            // centered play button: dark translucent circle + white triangle
            drawPlay(canvas, w / 2.0f, h / 2.0f, base * 0.14f);

            return out;
        }
        catch (Exception e)
        {
            return frame;
        }
    }

    /**
     * KHANDAQ (redesign v2, C05): a glyph of the kit in fixed-white on a round plate of media-shade, the plate as large
     * as a control (kq_size_control) and the glyph as an icon (kq_size_icon), as the play mark of an album's video
     * stands on its plate: the play mark over a video's frame in a bubble, Cancel and Retry of a transfer.
     */
    /**
     * KHANDAQ (W2): {@code mark} at its own size in the middle of whatever box it is given: it has no size of its own,
     * so an ImageView lays it over its whole box whatever its scale type (a crop does not stretch it) and it draws
     * centred there.
     */
    static Drawable centred(final Drawable mark)
    {
        return new android.graphics.drawable.DrawableWrapper(mark)
        {
            @Override
            public int getIntrinsicWidth()
            {
                return -1;
            }

            @Override
            public int getIntrinsicHeight()
            {
                return -1;
            }

            @Override
            protected void onBoundsChange(final android.graphics.Rect bounds)
            {
                final Drawable inner = getDrawable();
                if (inner == null)
                {
                    return;
                }
                final int w = Math.max(0, inner.getIntrinsicWidth());
                final int h = Math.max(0, inner.getIntrinsicHeight());
                final int left = bounds.centerX() - w / 2;
                final int top = bounds.centerY() - h / 2;
                inner.setBounds(left, top, left + w, top + h);
            }
        };
    }

    static Drawable glyphOnMediaPlate(final Context context, final int glyph)
    {
        final Resources res = context.getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_size_control);
        final int icon = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        final GradientDrawable plate = new GradientDrawable();
        plate.setShape(GradientDrawable.OVAL);
        plate.setColor(AirUi.color(context, R.color.kq_media_shade));
        plate.setSize(side, side);
        final Drawable source = AppCompatResources.getDrawable(context, glyph);
        if (source == null)
        {
            return plate;
        }
        final Drawable mark = DrawableCompat.wrap(source.mutate());
        DrawableCompat.setTint(mark, AirUi.color(context, R.color.kq_fixed_white));
        final LayerDrawable layers = new LayerDrawable(new Drawable[]{plate, mark});
        layers.setLayerSize(1, icon, icon);
        layers.setLayerGravity(1, Gravity.CENTER);
        return layers;
    }

    /**
     * The play button of a video: a dark translucent circle of {@code radius} round ({@code cx}, {@code cy}) and a white
     * triangle in it, as composeVideoThumb draws it on a frame and the cell of an album draws it as a view of its own.
     */
    static void drawPlay(final android.graphics.Canvas canvas, final float cx, final float cy, final float radius)
    {
        final android.graphics.Paint circlePaint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        circlePaint.setColor(android.graphics.Color.parseColor("#66000000"));
        canvas.drawCircle(cx, cy, radius, circlePaint);

        final android.graphics.Paint trianglePaint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        trianglePaint.setColor(android.graphics.Color.WHITE);
        final float tr = radius * 0.52f;
        final android.graphics.Path triangle = new android.graphics.Path();
        final float tx = cx + tr * 0.15f; // optical centering of the triangle
        triangle.moveTo(tx - tr * 0.8f, cy - tr);
        triangle.lineTo(tx - tr * 0.8f, cy + tr);
        triangle.lineTo(tx + tr, cy);
        triangle.close();
        canvas.drawPath(triangle, trianglePaint);
    }

    public static void bindOutgoingImagePreview(final Context context, final Message message,
                                                final ImageView previewImage)
    {
        if ((context == null) || (message == null) || (previewImage == null))
        {
            return;
        }

        previewImage.setImageResource(R.drawable.round_loading_animation);

        final RequestOptions glideOptions = new RequestOptions().centerCrop();

        try
        {
            if (message.storage_frame_work)
            {
                GlideApp.
                        with(context).
                        load(Uri.parse(message.filename_fullpath)).
                        diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                        skipMemoryCache(false).
                        priority(Priority.LOW).
                        apply(glideOptions).
                        placeholder(R.drawable.round_loading_animation).
                        into(previewImage);
            }
            else
            {
                GlideApp.
                        with(context).
                        load(new File(message.filename_fullpath)).
                        diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                        skipMemoryCache(false).
                        priority(Priority.LOW).
                        apply(glideOptions).
                        placeholder(R.drawable.round_loading_animation).
                        into(previewImage);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "bindOutgoingImagePreview:EE:" + e.getMessage());
        }
    }

    // KHANDAQ (tester feedback): these used to open the media on ANY ACTION_UP, so a long press over
    // a photo/video/file thumbnail opened the file instead of entering multi-select (delete), and the
    // row's long-click never fired over the thumbnail. Use a GestureDetector: a single tap opens the
    // media (or TOGGLES selection when the row is already in selection mode), and a long press forwards
    // to the row's selection long-click via the passed selectionTarget.
    // KHANDAQ (accessibility A-02): the gestures are MediaTap's, which a picture is given by MediaTap.set, so a click
    // that is no finger's (TalkBack, Switch Access, a keyboard) does the same (docs/MEDIA-BOX.md section 7).
    public static MediaTap groupMediaOpenTouchListener(final Context context, final GroupMessage message,
                                                       final String exportPath, final View selectionTarget)
    {
        return new MediaTap(context, () -> !MainActivity.selected_group_messages.isEmpty(),
                            () -> openGroupMessageMedia(context, message, exportPath), selectionTarget);
    }

    // Same gesture behaviour for OUTGOING media, whose open action differs (open_outgoing_message_file):
    // single tap runs openAction (or toggles selection when the row is selected), long press selects.
    // KHANDAQ (#192): a voice-note player handles play/seek touches itself and has no caption to
    // long-press, so the row's long-press (which starts message selection → the "Реакция" toolbar)
    // never fired on a voice note — the internal play button / seekbar consume the touch before it
    // reaches the row. Set a long-click on the player AND every descendant, so whichever child eats
    // the touch still routes a long-press to the row selection (a short tap still plays / seeks).
    public static void routeLongPressToSelection(final Context context, final View mediaView,
                                                 final View selectionTarget)
    {
        if ((mediaView == null) || (selectionTarget == null))
        {
            return;
        }
        final View.OnLongClickListener l = new View.OnLongClickListener()
        {
            @Override
            public boolean onLongClick(View v)
            {
                return selectionTarget.performLongClick();
            }
        };
        applyLongClickRecursive(mediaView, l);
        // the player may (re)build its child views right after bind; re-apply on the next frame too.
        mediaView.post(new Runnable()
        {
            @Override
            public void run()
            {
                applyLongClickRecursive(mediaView, l);
            }
        });
    }

    private static void applyLongClickRecursive(final View v, final View.OnLongClickListener l)
    {
        if (v == null)
        {
            return;
        }
        v.setLongClickable(true);
        v.setOnLongClickListener(l);
        if (v instanceof android.view.ViewGroup)
        {
            final android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
            {
                applyLongClickRecursive(g.getChildAt(i), l);
            }
        }
    }

    public static MediaTap gestureMediaOpenTouchListener(final Context context, final Runnable openAction,
                                                         final View selectionTarget)
    {
        return new MediaTap(context, () -> !MainActivity.selected_messages.isEmpty(), openAction, selectionTarget);
    }

    public static MediaTap mediaOpenTouchListener(final Context context, final Message message,
                                                  final String exportPath, final View selectionTarget)
    {
        return new MediaTap(context, () -> !MainActivity.selected_messages.isEmpty(),
                            () -> openMessageMedia(context, message, exportPath), selectionTarget);
    }

    static String resolveVfsToCachedPath(String vfsPath, String suffix) throws Exception
    {
        if ((vfsPath == null) || vfsPath.isEmpty())
        {
            throw new Exception("empty path");
        }

        info.guardianproject.iocipher.File vfsFile = new info.guardianproject.iocipher.File(vfsPath);
        if (!vfsFile.exists())
        {
            throw new Exception("missing vfs file");
        }

        String extension = "";
        final int dot = vfsPath.lastIndexOf('.');
        if (dot > 0)
        {
            extension = vfsPath.substring(dot);
        }

        final String cacheName = "media_" + Math.abs(vfsPath.hashCode()) + suffix + extension;
        final File cached = new File(SD_CARD_TMP_DIR, cacheName);
        if (cached.exists() && (cached.length() > 0))
        {
            return cached.getAbsolutePath();
        }

        final String tmpName = copy_vfs_file_to_real_file(vfsFile.getParent(), vfsFile.getName(), SD_CARD_TMP_DIR,
                                                          suffix);
        if ((tmpName == null) || tmpName.isEmpty())
        {
            throw new Exception("vfs copy failed");
        }

        final File tmp = new File(SD_CARD_TMP_DIR, tmpName);
        if (!tmp.exists())
        {
            throw new Exception("tmp missing");
        }

        if (tmp.renameTo(cached))
        {
            return cached.getAbsolutePath();
        }

        return tmp.getAbsolutePath();
    }

    static Uri resolvePlaybackUri(Context context, String vfsPath, String exportPath, boolean storageFramework,
                                  String mimeType) throws Exception
    {
        if (storageFramework)
        {
            if ((vfsPath == null) || vfsPath.isEmpty())
            {
                throw new Exception("empty content uri");
            }
            return Uri.parse(vfsPath);
        }

        if ((vfsPath != null) && vfsPath.startsWith("content://"))
        {
            return Uri.parse(vfsPath);
        }

        if ((exportPath != null) && (!exportPath.isEmpty()))
        {
            final File exportFile = new File(exportPath);
            if (!exportFile.exists())
            {
                throw new Exception("export file missing");
            }
            return Uri.fromFile(exportFile);
        }

        final File direct = new File(vfsPath);
        if (direct.exists() && (direct.length() > 0))
        {
            return Uri.fromFile(direct);
        }

        if (VFS_ENCRYPT)
        {
            final String localPath = resolveVfsToCachedPath(vfsPath, "_play");
            final File cached = new File(localPath);
            if (!cached.exists())
            {
                throw new Exception("vfs cache missing");
            }
            return Uri.fromFile(cached);
        }

        if (direct.exists())
        {
            return Uri.fromFile(direct);
        }

        throw new Exception("no local playback path");
    }

    /** A dark 16:9 tile for composeVideoThumb when the video yields no frame. */
    private static Bitmap videoPlaceholderFrame()
    {
        final Bitmap tile = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888);
        tile.eraseColor(android.graphics.Color.parseColor("#FF2E3B38"));
        return tile;
    }

    private static boolean ensureMessageMediaOpenable(final Context context, final Message message,
                                                      final String exportPath)
    {
        if (isMessageMediaReady(message, exportPath))
        {
            return true;
        }

        showMediaNotReady(context, message, null, exportPath);
        return false;
    }

    private static boolean ensureGroupMessageMediaOpenable(final Context context, final GroupMessage message,
                                                           final String exportPath)
    {
        if (isGroupMessageMediaOpenable(message, exportPath))
        {
            return true;
        }

        showMediaNotReady(context, null, message, exportPath);
        return false;
    }

    private static void showMediaNotReady(final Context context, final Message directMessage,
                                          final GroupMessage groupMessage, final String exportPath)
    {
        // Transfer state is shown inline on the file bubble — no blocking dialog.
    }
}
