package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.util.Log;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;

/**
 * KHANDAQ (task 26): circles in the made-up demo world (AirDemoWorld), debug builds only, for the screenshots of
 * docs/VIDEO-MESSAGES.md section 5 on an emulator, where no member can send one. Started with adb on a world that is
 * seeded already (AirDemoWorldActivity with the extra {@code circles}), it makes two circles with the recorder's own
 * encoder from the made-up source (CircleTestSource: no camera, no microphone, nobody's picture) and writes into the
 * hiking group: ours, a member's that waits for a tap (nothing of it here), a member's reply to ours, and a member's that
 * is here and not played yet; and ours in the chat with Amina. The rows go with the world on "clear".
 */
final class AirDemoCircles
{
    static final String TAG = "trifa.AirDemoCircles";
    static final String EXTRA = "circles";
    private static final long MINUTE = 60_000L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private AirDemoCircles()
    {
    }

    static void request(final Context context)
    {
        final Context app = context.getApplicationContext();
        new Thread(() -> run(app), "air-demo-circles").start();
    }

    private static void run(final Context app)
    {
        try
        {
            final OrmaDatabase db = TrifaToxService.orma;
            if (db == null || db.selectFromGroupDB().group_identifierEq(AirDemoWorld.GROUP_HIKING).count() == 0)
            {
                Log.w(TAG, "refused: seed the demo world first (world store)");
                return;
            }
            String member = null;
            String memberName = null;
            final List<GroupPeerDB> peers = db.selectFromGroupPeerDB().group_identifierEq(AirDemoWorld.GROUP_HIKING)
                                              .toList();
            for (final GroupPeerDB p : peers)
            {
                if (!AirDemoWorld.KEY_SELF_IN_GROUPS.equalsIgnoreCase(p.tox_group_peer_pubkey))
                {
                    member = p.tox_group_peer_pubkey;
                    memberName = p.peer_name;
                    break;
                }
            }
            if (member == null)
            {
                Log.w(TAG, "refused: the hiking group has no member");
                return;
            }
            final File dir = new File(app.getFilesDir(), "demo_circles");
            if (!dir.isDirectory() && !dir.mkdirs())
            {
                Log.w(TAG, "refused: no folder");
                return;
            }
            final CircleRecorder.Made theirs = make(app, 7_200L, dir);
            final CircleRecorder.Made ours = make(app, 4_300L, dir);
            if (theirs == null || ours == null)
            {
                Log.w(TAG, "failed: a circle was not made");
                return;
            }
            // The newest rows of their chats, so that the list of chats says them.
            final long now = System.currentTimeMillis();
            final long t0 = now - 5 * MINUTE;
            final GroupMessage ourRow = groupCircle(db, member, memberName, ours, true, t0, ours.tagHex);
            groupWaiting(db, member, memberName, t0 + MINUTE);
            groupReply(db, member, memberName, ourRow, t0 + 2 * MINUTE);
            groupCircle(db, member, memberName, theirs, false, t0 + 3 * MINUTE, theirs.tagHex);
            directCircle(app, db, AirDemoWorld.KEY_AMINA, ours, t0 + 4 * MINUTE);
            ChatListUiHelper.invalidate_unread_count_group(AirDemoWorld.GROUP_HIKING);
            AirRepository.requestRefreshNow();
            Log.i(TAG, "done: 2 circles made, 5 rows written");
        }
        catch (Throwable e)
        {
            Log.e(TAG, "failed: " + e, e);
        }
    }

    /** A circle of {@code ms} made by the recorder's encoder from the made-up source, moved into {@code dir}. */
    static CircleRecorder.Made make(final Context app, final long ms, final File dir) throws Exception
    {
        final File work = new File(app.getCacheDir(), "circles");
        if (!work.isDirectory() && !work.mkdirs())
        {
            return null;
        }
        final CircleTestSource source = new CircleTestSource(app);
        final File file = new File(work, VideoMessages.newFileName(RANDOM));
        final CircleEncoder encoder = new CircleEncoder(file, VideoMessages.VIDEO_KBPS, source.sound());
        encoder.start();
        final CountDownLatch first = new CountDownLatch(1);
        source.open(new CircleSource.Sink()
        {
            @Override
            public SurfaceTexture input(final int width, final int height, final int rotationDegrees)
            {
                first.countDown();
                return encoder.newInput(width, height, rotationDegrees);
            }

            @Override
            public void rotation(final int width, final int height, final int rotationDegrees)
            {
                encoder.setRotation(width, height, rotationDegrees);
            }

            @Override
            public void mirrored(final boolean mirrored)
            {
            }

            @Override
            public void failed()
            {
            }
        });
        first.await(5, TimeUnit.SECONDS);
        final long until = System.currentTimeMillis() + ms + 2_000L;
        while (encoder.elapsedMs() < ms && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        source.close();
        final CircleRecorder.Made made = CircleRecorder.finish(encoder, RANDOM);
        if (made == null)
        {
            return null;
        }
        final File kept = new File(dir, made.name);
        if (!made.file.renameTo(kept))
        {
            return null;
        }
        return new CircleRecorder.Made(kept, made.name, made.tagHex, made.durationMs);
    }

    private static GroupMessage groupCircle(final OrmaDatabase db, final String member, final String memberName,
                                            final CircleRecorder.Made circle, final boolean ours, final long timeMs,
                                            final String tag)
    {
        final GroupMessage m = groupRow(member, memberName, ours, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = tag;
        m.path_name = circle.file.getParent();
        m.file_name = circle.name;
        m.filename_fullpath = circle.file.getAbsolutePath();
        m.filesize = circle.file.length();
        m.text = circle.name;
        m.is_new = !ours;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** A member's circle of 12.5 s that waits for a tap: nothing of it is here. */
    private static void groupWaiting(final OrmaDatabase db, final String member, final String memberName,
                                     final long timeMs)
    {
        final GroupMessage m = groupRow(member, memberName, false, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = VideoMessages.newTagHex(RANDOM, 12_500L, VideoMessages.SIDE_PX);
        m.file_name = VideoMessages.newFileName(RANDOM);
        m.path_name = "";
        m.filename_fullpath = "";
        m.filesize = 1_612_345L;
        m.text = m.file_name;
        db.insertIntoGroupMessage(m);
    }

    /** A member's text that answers our circle, quoting it as "Video message". */
    private static void groupReply(final OrmaDatabase db, final String member, final String memberName,
                                   final GroupMessage target, final long timeMs)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = target.id;
        meta.sortTimestampMs = target.sent_timestamp;
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(AirDemoWorld.KEY_SELF_IN_GROUPS);
        meta.senderName = "";
        meta.previewText = "Video message";
        final GroupMessage m = groupRow(member, memberName, false, timeMs);
        m.text = MessageReplyHelper.encode(meta, "The view from the top!");
        m.reply_header = null;
        db.insertIntoGroupMessage(m);
    }

    private static GroupMessage groupRow(final String member, final String memberName, final boolean ours,
                                         final long timeMs)
    {
        final GroupMessage m = new GroupMessage();
        m.message_id_tox = String.format(Locale.ROOT, "%08x", RANDOM.nextInt());
        m.group_identifier = AirDemoWorld.GROUP_HIKING;
        m.tox_group_peer_pubkey = ours ? AirDemoWorld.KEY_SELF_IN_GROUPS : member;
        m.tox_group_peer_role = 0;
        m.private_message = 0;
        m.tox_group_peername = ours ? null : memberName;
        m.direction = ours ? 1 : 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = timeMs;
        m.rcvd_timestamp = timeMs;
        m.read = ours;
        m.is_new = false;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.sync_confirmations = ours ? 3 : 0;
        // The hex case of a group's ids, lower (AirDemoWorld.randomHex).
        m.msg_id_hash = VideoMessages.hex(randomBytes(32)).toLowerCase(Locale.ROOT);
        return m;
    }

    /** Ours in the chat with a person, sent and whole there: a copy of the circle with its own row. */
    private static void directCircle(final Context app, final OrmaDatabase db, final String key,
                                     final CircleRecorder.Made circle, final long timeMs) throws Exception
    {
        final File copy = new File(circle.file.getParentFile(), "d_" + circle.name);
        try (java.io.InputStream in = new java.io.FileInputStream(circle.file))
        {
            if (!WholeFileCopy.copy(in, copy, circle.file.length()))
            {
                return;
            }
        }
        final FileDB f = new FileDB();
        f.kind = 0;
        f.direction = 1;
        f.tox_public_key_string = key;
        f.path_name = copy.getParent();
        f.file_name = circle.name;
        f.filesize = copy.length();
        f.is_in_VFS = false;
        final long fileId = db.insertIntoFileDB(f);
        final Message m = new Message();
        m.tox_friendpubkey = key;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filetransfer_id = -1;
        m.filedb_id = fileId;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.filename_fullpath = copy.getAbsolutePath();
        m.text = HelperFiletransfer.buildOutgoingFileMessageText(app, circle.name, copy.length());
        m.sent_timestamp = timeMs;
        m.rcvd_timestamp = timeMs + 2_000L;
        m.read = true;
        m.is_new = false;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        m.sent_push = 1;
        m.ft_id_anchor_hex = circle.tagHex;
        db.insertIntoMessage(m);
    }

    private static byte[] randomBytes(final int n)
    {
        final byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }
}
