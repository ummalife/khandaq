package com.zoffcc.applications.trifa;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * Sends multiple picked attachments one after another to avoid concurrent tox FT / NGC send crashes.
 * All items are staged in the chat first, then transfers run sequentially.
 */
public final class OutgoingAttachmentQueue
{
    private static final String TAG = "trifa.OutgoingAttachQ";

    private static final long WAIT_STEP_MS = 400L;
    private static final long GROUP_FILE_TIMEOUT_MS = 45 * 60 * 1000L;

    private static final Handler MAIN = main_handler_s != null ? main_handler_s : new Handler(Looper.getMainLooper());

    // KHANDAQ (ANR): group staging (add_attachment_from_uri -> resolve size + copy_outgoing_file_to_sdcard_dir,
    // up to KHANDAQ_MAX_FILE_TRANSFER_BYTES) must not run on the UI thread. Unlike the 1:1 path — where
    // add_attachment_from_uri returns immediately and the copy runs async — the group handle is produced
    // synchronously inside the staging loop, so we push the whole batch onto a dedicated single-thread
    // executor. Order is preserved (single thread) and every UI touch inside stageGroupBatch already
    // marshals to MAIN, so nothing changes user-visibly except the frozen frame going away.
    private static final ExecutorService GROUP_STAGE_EXEC = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "outgoing-group-stage");
        t.setDaemon(true);
        return t;
    });

    private static final ConcurrentHashMap<String, ConcurrentLinkedQueue<GroupMessageListActivity.GroupOutgoingFileHandle>> groupSendQueues =
            new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, AtomicBoolean> groupSendRunning = new ConcurrentHashMap<>();

    // KHANDAQ: value = last enqueue timestamp. This map used to be a permanent "seen" set whose
    // keys were only released on staging FAILURE — so the SAME file could be sent to a group only
    // once per process lifetime; every later attempt was silently dropped (tester: photo with an
    // emoji caption "sends only the emoji" — the caption goes out via a separate path). Keep it
    // only as a short double-dispatch guard: an identical uri is rejected within a small window,
    // then allowed again.
    private static final long DUPLICATE_SUPPRESS_MS = 5_000L;
    private static final ConcurrentHashMap<String, ConcurrentHashMap<String, Long>> queuedUriKeys =
            new ConcurrentHashMap<>();

    /** KHANDAQ (#44): the captions waiting for the offer of their file, by captionKey(group, file). */
    private static final ConcurrentHashMap<String, GroupCaption> groupCaptions = new ConcurrentHashMap<>();
    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): our files offered in this run, by
     * captionKey(group, file), the most recent MAX_OFFERED_FILES: the caption of one that rule 7 holds for goes once
     * its file is in here (captionWaitsFor).
     */
    private static final int MAX_OFFERED_FILES = 512;
    private static final Map<String, Boolean> OFFERED_FILES = Collections.synchronizedMap(
            new LinkedHashMap<String, Boolean>()
            {
                @Override
                protected boolean removeEldestEntry(final Map.Entry<String, Boolean> eldest)
                {
                    return size() > MAX_OFFERED_FILES;
                }
            });
    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): what rule 7 decided in this run for the
     * send of each file of ours, by captionKey(group, file): TRUE once an attempt of its send, its first send, a send
     * again or its resume, of one packet too, began where the rule decides for it (NgcGroupFileTransfer); FALSE once an
     * attempt began after that where it no longer decides, kept only over a TRUE. The caption of the file follows it,
     * however the group reads as the caption goes (captionWaitsFor, captionWakes, goesAsRowsOnly). In memory only, at
     * most MAX_DECIDED_FILES: one more, and the run forgets all it kept, the captions of those files reading the rule
     * as they go, as before. Under its own lock.
     */
    private static final int MAX_DECIDED_FILES = 512;
    private static final Map<String, Boolean> DECIDED_FILES = new HashMap<>();

    private OutgoingAttachmentQueue()
    {
    }

    public static void enqueueFriendUris(final Context context, final List<Uri> uris,
                                         final long friendnum, final boolean activityPeer)
    {
        if (context == null || uris == null || uris.isEmpty())
        {
            return;
        }

        final Context appContext = context.getApplicationContext();
        final String key = friendQueueKey(friendnum, activityPeer);
        // KHANDAQ (MED-25): the files the person chose go as files on the main thread too (OutgoingMedia).
        final java.util.Set<String> asFiles = OutgoingMedia.asFilesNow();
        runOnMain(() -> OutgoingMedia.sendingAsFiles(asFiles,
                                                     () -> stageFriendBatch(appContext, uris, friendnum, activityPeer,
                                                                            key)));
    }

    public static void enqueueGroupUris(final Context context, final List<Uri> uris,
                                        final String groupId, final boolean activityPeer)
    {
        enqueueGroupUris(context, uris, groupId, activityPeer, null);
    }

    public static void enqueueGroupUris(final Context context, final List<Uri> uris,
                                        final String groupId, final boolean activityPeer,
                                        final String caption)
    {
        enqueueGroupUris(context, uris, groupId, activityPeer, caption, null);
    }

    /** KHANDAQ (owner task 4): as above; {@code album}, when not null, is the plan of the uris, its items in index order. */
    static void enqueueGroupUris(final Context context, final List<Uri> uris, final String groupId,
                                 final boolean activityPeer, final String caption, final MediaAlbum.Plan album)
    {
        enqueueGroupUris(context, uris, groupId, activityPeer, caption, album, null);
    }

    /**
     * KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): as above; {@code whenCaptionWent}, when not null, runs
     * once, on the thread that let it go: once the caption went (its file's offer, or its watcher, sent it), or once
     * the batch is staged when it has no caption or nothing of it could be staged. What a forward hands the group next
     * waits for it (AirForwardSend.toGroupInOrder): the first text of ours after a file's offer is the file's line.
     */
    static void enqueueGroupUris(final Context context, final List<Uri> uris, final String groupId,
                                 final boolean activityPeer, final String caption, final MediaAlbum.Plan album,
                                 @Nullable final Runnable whenCaptionWent)
    {
        enqueueGroupUris(context, uris, groupId, activityPeer, caption, album, whenCaptionWent, null);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): as above; a batch that is not the screen's goes into
     * the topic {@code topic} (null for General), as a forward chose it; the screen's into the place on screen.
     */
    static void enqueueGroupUris(final Context context, final List<Uri> uris, final String groupId,
                                 final boolean activityPeer, final String caption, final MediaAlbum.Plan album,
                                 @Nullable final Runnable whenCaptionWent, @Nullable final String topic)
    {
        final Runnable released = once(whenCaptionWent);
        if (context == null || uris == null || uris.isEmpty() || groupId == null || groupId.isEmpty())
        {
            released.run();
            return;
        }

        final Context appContext = context.getApplicationContext();
        final String key = groupQueueKey(groupId, activityPeer);
        // KHANDAQ (owner, 28.11; review of PR #279): the reply bar's reply is taken here, as the send is confirmed,
        // and the bar closes; the first file of the batch that writes its row carries it. Taken after a file's copy, on
        // the staging thread, it went to a text sent during the copy, or to nothing once the chat was left.
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.4): with the topic every file of the batch goes into.
        final HelperFileReply.SendReply reply =
                activityPeer ? HelperFileReply.forGroupFile(groupId) : new HelperFileReply.SendReply(null, topic);
        // KHANDAQ (MED-25): the files the person chose go as files on the staging thread too (OutgoingMedia).
        final java.util.Set<String> asFiles = OutgoingMedia.asFilesNow();
        // KHANDAQ (ANR): stage off the UI thread (the heavy file copy lives inside stageGroupBatch).
        GROUP_STAGE_EXEC.execute(() -> {
            try
            {
                OutgoingMedia.sendingAsFiles(asFiles, () -> stageGroupBatch(appContext, uris, groupId, activityPeer,
                                                                            key, caption, reply, album, released));
            }
            catch (Exception e)
            {
                Log.i(TAG, "enqueueGroupUris:EE:" + e.getMessage());
                released.run();
            }
        });
    }

    /** Runs {@code run} at most once; nothing for null. */
    private static Runnable once(@Nullable final Runnable run)
    {
        final AtomicBoolean ran = new AtomicBoolean(false);
        return () -> {
            if ((run != null) && ran.compareAndSet(false, true))
            {
                run.run();
            }
        };
    }

    /**
     * KHANDAQ (inbox #122): runs {@code send} (a text to a group) after the files handed to the queue of a group before
     * it have written their rows, on the same thread, so a forward of texts and files keeps its order.
     */
    static void inGroupOrder(final Runnable send)
    {
        GROUP_STAGE_EXEC.execute(send);
    }

    public static void enqueueFriendUri(final Context context, final Uri uri,
                                        final long friendnum, final boolean activityPeer)
    {
        if (uri == null)
        {
            return;
        }
        final List<Uri> one = new ArrayList<>(1);
        one.add(uri);
        enqueueFriendUris(context, one, friendnum, activityPeer);
    }

    public static void enqueueGroupUri(final Context context, final Uri uri,
                                       final String groupId, final boolean activityPeer)
    {
        if (uri == null)
        {
            return;
        }
        final List<Uri> one = new ArrayList<>(1);
        one.add(uri);
        enqueueGroupUris(context, one, groupId, activityPeer);
    }

    private static void stageFriendBatch(final Context appContext, final List<Uri> uris,
                                         final long friendnum, final boolean activityPeer, final String key)
    {
        String pubkey = null;
        int staged = 0;
        final boolean multi = uris.size() > 1;

        for (Uri uri : uris)
        {
            if (uri == null || !queueAcceptsUri(key, uri))
            {
                continue;
            }

            final boolean startNow = !multi && staged == 0;
            final long messageId = MessageListActivity.add_attachment_from_uri(
                    appContext, uri, friendnum, activityPeer, startNow);
            if (messageId <= 0L)
            {
                queueReleaseUri(key, uri);
                Log.i(TAG, "stageFriendBatch:skip failed, the file was not staged");
                continue;
            }

            staged++;
            try
            {
                final Message m = (Message) orma.selectFromMessage().idEq(messageId).get(0);
                if (m != null && m.tox_friendpubkey != null && !m.tox_friendpubkey.isEmpty())
                {
                    pubkey = m.tox_friendpubkey;
                }
            }
            catch (Exception ignored)
            {
            }
        }

        if (multi && pubkey != null)
        {
            HelperFiletransfer.try_start_next_queued_outgoing_file(pubkey);
        }
    }

    private static void stageGroupBatch(final Context appContext, final List<Uri> uris,
                                        final String groupId, final boolean activityPeer, final String key,
                                        final String caption, final HelperFileReply.SendReply reply,
                                        final MediaAlbum.Plan album, final Runnable released)
    {
        final List<GroupMessageListActivity.GroupOutgoingFileHandle> handles = new ArrayList<>();

        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): each file of the batch is dated with the room of its caption after
        // it (GroupWholeSend.filesWithCaption): the caption goes with the last file written, and a text sent while the
        // files copy stands after it. KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rules 2 and 3): its rows as it
        // is written, every part with the block of the topic of the batch.
        final int captionRows = MediaSendPreviewHelper.groupCaptionRows(caption, (reply == null) ? null : reply.topic);
        GroupWholeSend.filesWithCaption(captionRows, () -> {
            for (int index = 0; index < uris.size(); index++)
            {
                final Uri uri = uris.get(index);
                if (uri == null || !queueAcceptsUri(key, uri))
                {
                    continue;
                }

                // KHANDAQ (owner task 4): an album's item writes its row with its tagged id and its distinct name.
                final GroupMessageListActivity.GroupOutgoingFileHandle handle = MediaAlbumSend.writing(
                        MediaAlbumSend.item(album, index),
                        () -> GroupMessageListActivity.add_attachment_from_uri(
                                appContext, uri, groupId, activityPeer, false, reply));
                if (handle == null)
                {
                    queueReleaseUri(key, uri);
                    Log.w(TAG, "stageGroupBatch:skip, the file was not staged");
                    continue;
                }
                handles.add(handle);
            }
        });

        if (handles.isEmpty())
        {
            if (caption != null)
            {
                // nothing staged — still deliver the caption text like a plain message
                MAIN.postDelayed(() -> {
                    try
                    {
                        MediaSendPreviewHelper.sendGroupCaption(appContext, groupId, caption, 0L,
                                                                (reply == null) ? null : reply.topic);
                    }
                    finally
                    {
                        released.run();
                    }
                }, 1_200L);
                return;
            }
            released.run();
            return;
        }

        if (caption != null)
        {
            // KHANDAQ (#44): the caption goes with the batch's LAST file, the moment that file is offered: its BEGIN
            // went (NgcGroupFileTransfer -> groupFileOffered). Members draw a file's row from its BEGIN, so each one
            // then gets the caption right after the row and puts it into the photo, as a caption sent from iOS. It
            // waited for the whole file to reach everyone, up to 90 s: it came long past the 5 s in which a text
            // after a file is its caption (ChatCaptionHelper), and stood as a message of its own, here too, often
            // with someone's "joined the group" between it and the photo. Registered before any file of the batch
            // starts, so no offer can come before it.
            // KHANDAQ (inbox #47): its rows are written now, waiting to go, so the caption stands under the photo here
            // at once; the offer lets them go (GroupCaptionHold). Written only at the offer, a caption of several
            // photos stood nowhere while the files before its own went, those of the batch and of any batch still
            // going to the group, often for minutes, and was lost with the app closed meanwhile.
            final GroupMessageListActivity.GroupOutgoingFileHandle last = handles.get(handles.size() - 1);
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 33): it stands where its file stands, every part with
            // the block of that topic.
            final List<Long> rows = MediaSendPreviewHelper.writeWaitingGroupCaption(
                    last.groupId, caption, fileSentTimestamp(last.groupId, last.msgIdHash),
                    ForumTopicRules.fileTopic(last.msgIdHash, true));
            final GroupCaption pending = new GroupCaption(appContext, last.groupId, last.msgIdHash, caption, rows,
                                                          released);
            // KHANDAQ (owner task 4): an album wakes once, by item 0 (DESIGN-media-albums.md, section 5.6).
            pending.wakes = (album == null);
            groupCaptions.put(captionKey(last.groupId, last.msgIdHash), pending);
            startGroupCaptionWatcher(pending, key);
        }
        else
        {
            // KHANDAQ (16.12.2026): no text of the batch waits for an offer: what comes after it may go.
            released.run();
        }

        if (handles.size() == 1)
        {
            final GroupMessageListActivity.GroupOutgoingFileHandle handle = handles.get(0);
            HelperGroup.start_group_file_send_by_hash(handle.groupId, handle.msgIdHash);
            return;
        }

        final ConcurrentLinkedQueue<GroupMessageListActivity.GroupOutgoingFileHandle> queue =
                groupSendQueues.computeIfAbsent(key, k -> new ConcurrentLinkedQueue<>());
        for (GroupMessageListActivity.GroupOutgoingFileHandle handle : handles)
        {
            queue.add(handle);
        }
        kickGroupSendWorker(appContext, key);
    }

    /** How long a group caption waits while its file does not move (it waits for a member, or stopped). */
    private static final long GROUP_CAPTION_MAX_WAIT_MS = 90_000L;
    /** The longest a group caption waits at all: the files of a long batch go before its last one. */
    private static final long GROUP_CAPTION_LONGEST_WAIT_MS = 30L * 60L * 1000L;
    private static final long GROUP_CAPTION_POLL_MS = 250L;

    /**
     * KHANDAQ (#44): a caption of a group batch, waiting for the batch's last file to be offered. It is sent once: by
     * that offer (groupFileOffered), or by its watcher when no offer comes for it.
     */
    private static final class GroupCaption
    {
        final Context appContext;
        final String groupId;
        final String msgIdHash;
        final String text;
        /** KHANDAQ (inbox #47): the dates of its rows written with the batch, held; empty when none could be. */
        final List<Long> rows;
        /** KHANDAQ (owner task 4): false for the caption of an album, whose item 0 woke the members away. */
        volatile boolean wakes = true;
        /** KHANDAQ (16.12.2026): what waits for it to go (enqueueGroupUris), run once it went or will not. */
        final Runnable released;
        private final AtomicBoolean sent = new AtomicBoolean(false);

        GroupCaption(final Context appContext, final String groupId, final String msgIdHash, final String text,
                     final List<Long> rows, final Runnable released)
        {
            this.appContext = appContext;
            this.groupId = groupId;
            this.msgIdHash = msgIdHash;
            this.text = text;
            this.rows = rows;
            this.released = released;
        }

        boolean isSent()
        {
            return sent.get();
        }

        /** Sends the caption on the caller's thread, unless it went already; then what waits for it goes on. */
        void send()
        {
            if (!sent.compareAndSet(false, true))
            {
                return;
            }
            try
            {
                groupCaptions.remove(captionKey(groupId, msgIdHash), this);
                List<Long> held = rows;
                if (rows.isEmpty())
                {
                    if (!goesAsRowsOnly(groupId, msgIdHash))
                    {
                        // Its rows were not written with the batch: written now, as it goes.
                        MediaSendPreviewHelper.sendGroupCaption(appContext, groupId, text,
                                                                fileSentTimestamp(groupId, msgIdHash),
                                                                ForumTopicRules.fileTopic(msgIdHash, true));
                        return;
                    }
                    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): while the rule holds for
                    // its file, it goes only as its rows, written now, as the rows of a batch go.
                    held = writtenNow();
                    if (held.isEmpty())
                    {
                        return;
                    }
                    // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Too long): rows written after the file's
                    // first BEGIN went without them did not go, and go nowhere.
                    if (GroupCaptionFields.wentWithout(groupId, msgIdHash, held))
                    {
                        return;
                    }
                }
                for (final long at : held)
                {
                    GroupCaptionHold.release(groupId, at);
                    if (!wakes)
                    {
                        GroupCaptionHold.takeWake(groupId, at);
                    }
                }
                // The group's waiting messages go in their order, with the caption's rows; a flush running for the
                // group takes them in one more pass.
                TrifaToxService.wakeup_tox_thread();
                HelperGroup.flush_pending_group_messages(groupId);
            }
            finally
            {
                released.run();
            }
        }

        /**
         * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): its rows, which its batch did not
         * write, written now right after its file and held until send lets them go: the group's flush then sends them
         * with the wakes of the file (captionWakes). None while they are not written: it goes nowhere then and waits
         * for the file's next offer (its Send again, a resume); none for a file with no row.
         */
        private List<Long> writtenNow()
        {
            final long fileAt = fileSentTimestamp(groupId, msgIdHash);
            final List<Long> written = (fileAt > 0L)
                                       ? MediaSendPreviewHelper.writeWaitingGroupCaption(
                                               groupId, text, fileAt, ForumTopicRules.fileTopic(msgIdHash, true))
                                       : new ArrayList<Long>();
            if (written.isEmpty())
            {
                Log.i(TAG, "groupCaption:not written:" + ((fileAt > 0L) ? "waits" : "no file"));
                if (fileAt > 0L)
                {
                    final GroupCaption again = new GroupCaption(appContext, groupId, msgIdHash, text, written,
                                                                released);
                    again.wakes = wakes;
                    groupCaptions.putIfAbsent(captionKey(groupId, msgIdHash), again);
                }
            }
            return written;
        }
    }

    /**
     * KHANDAQ (#44): our file's offer went to the members (its BEGIN, or the one packet of a small file). A caption that
     * waits for it goes now, on the caller's thread: each member gets it right after the offer and before the chunks
     * of the file. NgcGroupFileTransfer calls this for every own send; most files have no caption waiting.
     */
    static void groupFileOffered(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): offered in this run, its caption may
        // go to the group (captionWaitsFor).
        OFFERED_FILES.put(captionKey(groupId, msgIdHash), Boolean.TRUE);
        final GroupCaption caption = groupCaptions.get(captionKey(groupId, msgIdHash));
        if (caption == null)
        {
            // KHANDAQ (GRP-28, section 12 rule 7): rows of its caption that the group's flush kept for this offer, with
            // no hold of this run (after a restart of the app), go now; so do those of a file the rule decided for in
            // this run (keepRule7Decision), though it weighs nobody in the group now.
            if (GroupFileHolderServe.weighs(HelperGroup.tox_group_by_groupid__wrapper(groupId), groupId)
                || Boolean.TRUE.equals(keptRule7Decision(groupId, msgIdHash)))
            {
                HelperGroup.flush_pending_group_messages(groupId);
            }
            return;
        }
        try
        {
            caption.send();
        }
        catch (Exception e)
        {
            Log.i(TAG, "groupFileOffered:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (#44): sends the caption when no offer of its file takes it: the file went whole without one (a resumed
     * send), it failed, or it did not move for GROUP_CAPTION_MAX_WAIT_MS (it waits for a member, or stopped). While the
     * file goes, or the files of the batch before it do, the caption waits for the offer. Off the main thread: a send
     * to a group that is connecting waits for it a little.
     */
    private static void startGroupCaptionWatcher(final GroupCaption caption, final String queueKey)
    {
        final Thread watcher = new Thread(() -> {
            try
            {
                final long giveUpAt = System.currentTimeMillis() + GROUP_CAPTION_LONGEST_WAIT_MS;
                long stillSince = System.currentTimeMillis();
                while (!caption.isSent() && System.currentTimeMillis() < giveUpAt)
                {
                    if (HelperGroup.is_ngc_outgoing_send_complete(caption.groupId, caption.msgIdHash)
                        || HelperGroup.is_ngc_file_transfer_failed(caption.groupId, caption.msgIdHash)
                        || HelperGroup.ngc_file_transfer_progress_percent(caption.groupId, caption.msgIdHash) >= 100)
                    {
                        break;
                    }
                    if (NgcGroupFileTransfer.isOutgoingGoing(caption.groupId, caption.msgIdHash)
                        || isGroupBatchGoing(queueKey))
                    {
                        stillSince = System.currentTimeMillis();
                    }
                    else if (System.currentTimeMillis() - stillSince >= GROUP_CAPTION_MAX_WAIT_MS)
                    {
                        break;
                    }
                    Thread.sleep(GROUP_CAPTION_POLL_MS);
                }
            }
            catch (InterruptedException ignored)
            {
            }
            catch (Exception e)
            {
                Log.i(TAG, "groupCaptionWatcher:EE:" + e.getMessage());
            }
            try
            {
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a caption that rule 7 keeps
                // for its file's offer stays held and waits for it (groupFileOffered); what waits for it goes on.
                if (captionWaitsFor(HelperGroup.tox_group_by_groupid__wrapper(caption.groupId),
                                    HelperGroup.find_group_message_by_msg_id_hash(caption.groupId, caption.msgIdHash)))
                {
                    caption.released.run();
                }
                else
                {
                    caption.send();
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "groupCaptionWatcher:send:EE:" + e.getMessage());
            }
        }, "group-caption-wait");
        watcher.setDaemon(true);
        watcher.start();
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the file of ours whose caption
     * {@code row}, a text of ours that waits, is a row of (GroupCaptionRows.fileOf); null for any other row, and with
     * no read of the database in a group where rule 7 weighs nobody (GroupFileHolderServe.weighs) and decided for no
     * file of ours in this run (decidedInGroup). Off the main thread.
     */
    @Nullable
    static GroupMessage captionedFile(final long groupNumber, final GroupMessage row)
    {
        return ((row.group_identifier != null) && (GroupFileHolderServe.weighs(groupNumber, row.group_identifier)
                                                   || decidedInGroup(row.group_identifier)))
               ? GroupCaptionRows.fileOf(row) : null;
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether the caption of our file
     * {@code file} waits for the file's offer. While the rule holds for the file (GroupFileHolderServe.OwnSend.holds),
     * its caption goes to the group only once the file was offered in this run (groupFileOffered), if the file is still
     * to go: pending, the pending marks of the earlier runs not read yet, or taken back by its Cancel. A file that went
     * whole lets it go as before. What cannot be read keeps it. Off the main thread: it reads the database.
     * KHANDAQ (30.12.2026): the rule holds for a file it decided for in this run (keepRule7Decision), however the
     * group reads now.
     */
    static boolean captionWaitsFor(final long groupNumber, @Nullable final GroupMessage file)
    {
        if ((file == null) || (file.group_identifier == null) || (file.msg_id_hash == null))
        {
            return false;
        }
        try
        {
            if (OFFERED_FILES.containsKey(captionKey(file.group_identifier, file.msg_id_hash))
                || (!Boolean.TRUE.equals(keptRule7Decision(file.group_identifier, file.msg_id_hash))
                    && !GroupFileHolderServe.ownSend(file).holds(groupNumber)))
            {
                return false;
            }
            return NgcGroupFileTransfer.isOutgoingPending(file.group_identifier, file.msg_id_hash)
                   || !NgcGroupFileTransfer.pendingSendsRead()
                   || HelperGroup.is_ngc_send_cancelled_by_user(file.group_identifier, file.msg_id_hash);
        }
        catch (Exception e)
        {
            Log.i(TAG, "captionWaitsFor:EE:" + e.getMessage());
            return true;
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the members whose contacts the wake of the
     * caption of our file {@code file} may wake: those the file's send goes to, as for the file's own wake
     * (PushPreviewSender.wakeForGroupFile); null, all of them, for no file. KHANDAQ (30.12.2026): as rule 7 decided for
     * the send of the file in this run (keepRule7Decision): where it decided for it, the members the file goes to,
     * weighed as in a group where the rule decides, however the group reads now (OwnSend.admitsAsDecided); where an
     * attempt began after that where it no longer decides, all of them; where the run kept nothing, as before.
     */
    @Nullable
    static Predicate<String> captionWakes(final long groupNumber, @Nullable final GroupMessage file)
    {
        if ((file == null) || (file.group_identifier == null))
        {
            return null;
        }
        final Boolean kept = keptRule7Decision(file.group_identifier, file.msg_id_hash);
        if (Boolean.FALSE.equals(kept))
        {
            return null;
        }
        final GroupFileHolderServe.OwnSend send = GroupFileHolderServe.ownSend(file);
        if (Boolean.TRUE.equals(kept))
        {
            return send::admitsAsDecided;
        }
        return member -> send.admits(groupNumber, member);
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether the caption of our file
     * {@code msgIdHash} whose rows its batch did not write goes only as its rows, written at the file's offer and sent
     * by the group's flush with the wakes of the file (captionWakes): while the rule holds for the file
     * (GroupFileHolderServe.OwnSend.holds), for a file with no row, and when that cannot be read. Off the main thread:
     * it reads the database. KHANDAQ (30.12.2026): and for a file the rule decided for in this run
     * (keepRule7Decision), however the group reads now.
     */
    private static boolean goesAsRowsOnly(final String groupId, final String msgIdHash)
    {
        try
        {
            if (Boolean.TRUE.equals(keptRule7Decision(groupId, msgIdHash)))
            {
                return true;
            }
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            if (!GroupFileHolderServe.weighs(groupNumber, groupId))
            {
                return false;
            }
            final GroupMessage file = HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHash);
            return (file == null) || GroupFileHolderServe.ownSend(file).holds(groupNumber);
        }
        catch (Exception e)
        {
            Log.i(TAG, "goesAsRowsOnly:EE:" + e.getMessage());
            return true;
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): an attempt of the send of our file
     * {@code msgIdHash} to the group {@code groupId} begins, rule 7 deciding for it ({@code decided}) or not, and the
     * run keeps it for the file's caption (DECIDED_FILES): NgcGroupFileTransfer tells its first send, a send again, its
     * resume and the check of a file that waits for a member, and HelperGroup.send_group_image a file of one packet
     * that goes to the group. A FALSE is kept only over a TRUE. One file more than MAX_DECIDED_FILES, and the run
     * forgets all it kept. Any thread.
     */
    static void keepRule7Decision(@Nullable final String groupId, @Nullable final String msgIdHash,
                                  final boolean decided)
    {
        if ((groupId == null) || (msgIdHash == null))
        {
            return;
        }
        final String key = captionKey(groupId, msgIdHash);
        synchronized (DECIDED_FILES)
        {
            if (!decided)
            {
                if (DECIDED_FILES.containsKey(key))
                {
                    DECIDED_FILES.put(key, Boolean.FALSE);
                }
                return;
            }
            if ((DECIDED_FILES.size() >= MAX_DECIDED_FILES) && !DECIDED_FILES.containsKey(key))
            {
                DECIDED_FILES.clear();
            }
            DECIDED_FILES.put(key, Boolean.TRUE);
        }
    }

    /** What the run kept for the send of our file (DECIDED_FILES): TRUE, FALSE, or null where it kept nothing. */
    @Nullable
    private static Boolean keptRule7Decision(@Nullable final String groupId, @Nullable final String msgIdHash)
    {
        if ((groupId == null) || (msgIdHash == null))
        {
            return null;
        }
        synchronized (DECIDED_FILES)
        {
            return DECIDED_FILES.get(captionKey(groupId, msgIdHash));
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether rule 7 decided in this run for a
     * file of ours in the group {@code groupId} (DECIDED_FILES): the flush there reads the files of the captions that
     * wait (captionedFile, HelperGroup.group_waits_for_files), though the rule weighs nobody in the group now.
     */
    static boolean decidedInGroup(@Nullable final String groupId)
    {
        if (groupId == null)
        {
            return false;
        }
        final String prefix = groupId.toLowerCase(Locale.ROOT) + "|";
        synchronized (DECIDED_FILES)
        {
            for (final Map.Entry<String, Boolean> kept : DECIDED_FILES.entrySet())
            {
                if (Boolean.TRUE.equals(kept.getValue()) && kept.getKey().startsWith(prefix))
                {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isGroupBatchGoing(final String queueKey)
    {
        final AtomicBoolean running = groupSendRunning.get(queueKey);
        return running != null && running.get();
    }

    private static String captionKey(final String groupId, final String msgIdHash)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toUpperCase(Locale.ROOT);
    }

    /** When the row of our file says it was sent, 0 when there is no such row. */
    private static long fileSentTimestamp(final String groupId, final String msgIdHash)
    {
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).
                    msg_id_hashEq(msgIdHash).
                    toList();
            if ((rows != null) && !rows.isEmpty())
            {
                return rows.get(0).sent_timestamp;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "fileSentTimestamp:EE:" + e.getMessage());
        }
        return 0L;
    }

    private static void kickGroupSendWorker(final Context appContext, final String key)
    {
        final AtomicBoolean flag = groupSendRunning.computeIfAbsent(key, k -> new AtomicBoolean(false));
        if (!flag.compareAndSet(false, true))
        {
            return;
        }

        final Thread worker = new Thread(() -> runGroupSendWorker(appContext, key), "outgoing-group-" + key);
        worker.setDaemon(true);
        worker.start();
    }

    private static void runGroupSendWorker(final Context appContext, final String key)
    {
        try
        {
            final ConcurrentLinkedQueue<GroupMessageListActivity.GroupOutgoingFileHandle> queue =
                    groupSendQueues.get(key);
            if (queue == null)
            {
                return;
            }

            GroupMessageListActivity.GroupOutgoingFileHandle handle;
            while ((handle = queue.poll()) != null)
            {
                try
                {
                    HelperGroup.start_group_file_send_by_hash(handle.groupId, handle.msgIdHash);
                    waitForGroupFileSend(handle, GROUP_FILE_TIMEOUT_MS);
                }
                catch (Exception e)
                {
                    Log.i(TAG, "runGroupSendWorker:job:EE:" + e.getMessage());
                }
            }
        }
        finally
        {
            final AtomicBoolean flag = groupSendRunning.get(key);
            if (flag != null)
            {
                flag.set(false);
            }
            final ConcurrentLinkedQueue<GroupMessageListActivity.GroupOutgoingFileHandle> queue =
                    groupSendQueues.get(key);
            if (queue != null && !queue.isEmpty())
            {
                kickGroupSendWorker(appContext, key);
            }
        }
    }

    /**
     * KHANDAQ (0.2.56): the files of a batch go one after another; the next one starts once this one's send no longer
     * goes: it went, failed, or waits for a member to send it to (NgcGroupFileTransfer says which, on its row). This
     * said a file not sent itself after 30 s without progress, which a file waiting for a member always reached, and
     * a file at the pace could; and it set the file's transfer as just started, which wiped the "sent" of a file that
     * had already gone.
     */
    private static void waitForGroupFileSend(final GroupMessageListActivity.GroupOutgoingFileHandle handle,
                                             final long timeoutMs)
    {
        if (handle == null)
        {
            return;
        }
        final long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline
               && NgcGroupFileTransfer.isOutgoingGoing(handle.groupId, handle.msgIdHash))
        {
            try
            {
                Thread.sleep(WAIT_STEP_MS);
            }
            catch (InterruptedException ignored)
            {
                return;
            }
        }
    }

    private static void runOnMain(final Runnable runnable)
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            runnable.run();
        }
        else
        {
            MAIN.post(runnable);
        }
    }

    private static boolean queueAcceptsUri(final String queueKey, final Uri uri)
    {
        final ConcurrentHashMap<String, Long> keys =
                queuedUriKeys.computeIfAbsent(queueKey, k -> new ConcurrentHashMap<>());
        final String uriKey = uri.toString();
        final long now = System.currentTimeMillis();
        final Long last = keys.get(uriKey);
        if (last != null && (now - last) < DUPLICATE_SUPPRESS_MS)
        {
            return false;
        }
        keys.put(uriKey, now);
        return true;
    }

    private static void queueReleaseUri(final String queueKey, final Uri uri)
    {
        if (uri == null)
        {
            return;
        }

        final ConcurrentHashMap<String, Long> keys = queuedUriKeys.get(queueKey);
        if (keys != null)
        {
            keys.remove(uri.toString());
        }
    }

    private static String friendQueueKey(final long friendnum, final boolean activityPeer)
    {
        if (activityPeer)
        {
            return "friend:activity";
        }
        return "friend:" + friendnum;
    }

    private static String groupQueueKey(final String groupId, final boolean activityPeer)
    {
        if (activityPeer)
        {
            return "group:activity";
        }
        return "group:" + groupId.toLowerCase();
    }
}
