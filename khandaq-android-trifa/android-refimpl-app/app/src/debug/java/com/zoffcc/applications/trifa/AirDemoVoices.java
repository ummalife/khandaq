package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_FILE_DIR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_PREFIX;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;

/**
 * KHANDAQ (task 29): voice notes, an audio file and a circle one after another in the made-up demo world (AirDemoWorld),
 * debug builds only, for the hand pass of playing the next one by itself (docs/VIDEO-MESSAGES.md) on an emulator, whose
 * microphone and camera are never used. The sounds are tones made on the computer (never a person's voice), put into
 * the app's files/demo_voices by adb before the start: voice_a..voice_d.file.m4a and tone_song.mp3. Started with adb on a
 * world that is seeded already (AirDemoWorldActivity with the extra {@code voices}), it writes the newest rows of the
 * chat with Amina: hers (voice a), ours (voice b), her audio file, her text, our circle made from the made-up source
 * (AirDemoCircles.make), hers (voice c), ours (voice d); and in the hiking group a member's voice note (a) and ours (b).
 * Theirs are kept in the encrypted store, as a file that came is. The rows go with the world on "clear".
 */
final class AirDemoVoices
{
    static final String TAG = "trifa.AirDemoVoices";
    static final String EXTRA = "voices";
    private static final String FOLDER = "demo_voices";
    private static final long SECOND = 1_000L;
    private static final SecureRandom RANDOM = new SecureRandom();

    private AirDemoVoices()
    {
    }

    static void request(final Context context)
    {
        final Context app = context.getApplicationContext();
        new Thread(() -> run(app), "air-demo-voices").start();
    }

    private static void run(final Context app)
    {
        try
        {
            final OrmaDatabase db = TrifaToxService.orma;
            if (db == null || db.selectFromFriendList().tox_public_key_stringEq(AirDemoWorld.KEY_AMINA).toList()
                                .isEmpty())
            {
                Log.w(TAG, "refused: seed the demo world first (world store)");
                return;
            }
            final File dir = new File(app.getFilesDir(), FOLDER);
            final String[] names = {"voice_a.file.m4a", "voice_b.file.m4a", "voice_c.file.m4a", "voice_d.file.m4a",
                                    "tone_song.mp3"};
            for (final String name : names)
            {
                if (!new File(dir, name).isFile())
                {
                    Log.w(TAG, "refused: a sample is missing (put the five into files/" + FOLDER + ")");
                    return;
                }
            }
            final CircleRecorder.Made circle = AirDemoCircles.make(app, 4_300L, dir);
            if (circle == null)
            {
                Log.w(TAG, "failed: the circle was not made");
                return;
            }
            final String amina = AirDemoWorld.KEY_AMINA;
            final long t0 = System.currentTimeMillis() - 120 * SECOND;
            directTheirs(db, amina, new File(dir, "voice_a.file.m4a"), t0);
            directOurs(app, db, amina, new File(dir, "voice_b.file.m4a"), null, t0 + 10 * SECOND);
            directTheirs(db, amina, new File(dir, "tone_song.mp3"), t0 + 20 * SECOND);
            directText(db, amina, "And a video message:", t0 + 30 * SECOND);
            directOurs(app, db, amina, circle.file, circle.tagHex, t0 + 40 * SECOND);
            directTheirs(db, amina, new File(dir, "voice_c.file.m4a"), t0 + 50 * SECOND);
            directOurs(app, db, amina, new File(dir, "voice_d.file.m4a"), null, t0 + 60 * SECOND);

            int groupRows = 0;
            if (db.selectFromGroupDB().group_identifierEq(AirDemoWorld.GROUP_HIKING).count() > 0)
            {
                GroupPeerDB member = null;
                final List<GroupPeerDB> peers = db.selectFromGroupPeerDB()
                                                  .group_identifierEq(AirDemoWorld.GROUP_HIKING).toList();
                for (final GroupPeerDB p : peers)
                {
                    if (!AirDemoWorld.KEY_SELF_IN_GROUPS.equalsIgnoreCase(p.tox_group_peer_pubkey))
                    {
                        member = p;
                        break;
                    }
                }
                if (member != null)
                {
                    groupVoice(db, member, new File(dir, "voice_a.file.m4a"), false, t0 + 70 * SECOND);
                    groupVoice(db, member, new File(dir, "voice_b.file.m4a"), true, t0 + 80 * SECOND);
                    groupRows = 2;
                }
            }
            ChatListUiHelper.invalidate_unread_count_group(AirDemoWorld.GROUP_HIKING);
            AirRepository.requestRefreshNow();
            Log.i(TAG, "done: 7 rows with Amina, " + groupRows + " in the hiking group");
        }
        catch (Throwable e)
        {
            Log.e(TAG, "failed: " + e, e);
        }
    }

    /** Hers, whole and here: a copy in the encrypted store under her folder, as a file that came is kept. */
    private static void directTheirs(final OrmaDatabase db, final String key, final File sample, final long timeMs)
            throws Exception
    {
        final String folder = VFS_PREFIX + VFS_FILE_DIR + "/" + key + "/";
        final String name = unique(sample.getName());
        final long size = toStore(sample, folder, name);
        final FileDB f = new FileDB();
        f.kind = 0;
        f.direction = 0;
        f.tox_public_key_string = key;
        f.path_name = folder;
        f.file_name = name;
        f.filesize = size;
        f.is_in_VFS = true;
        final long fileId = db.insertIntoFileDB(f);
        final Message m = row(key, false, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filetransfer_id = -1;
        m.filedb_id = fileId;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.ft_accepted = true;
        m.filename_fullpath = folder + name;
        m.text = name + "\n" + size + " bytes";
        db.insertIntoMessage(m);
    }

    /** Ours, sent and whole there: a copy of the sample with a file row of its own; a circle carries its tag. */
    private static void directOurs(final Context app, final OrmaDatabase db, final String key, final File sample,
                                   final String tagHex, final long timeMs) throws Exception
    {
        final File copy = new File(sample.getParentFile(), unique("d_" + sample.getName()));
        try (InputStream in = new FileInputStream(sample))
        {
            if (!WholeFileCopy.copy(in, copy, sample.length()))
            {
                throw new IllegalStateException("copy");
            }
        }
        final FileDB f = new FileDB();
        f.kind = 0;
        f.direction = 1;
        f.tox_public_key_string = key;
        f.path_name = copy.getParent();
        f.file_name = copy.getName();
        f.filesize = copy.length();
        f.is_in_VFS = false;
        final long fileId = db.insertIntoFileDB(f);
        final Message m = row(key, true, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filetransfer_id = -1;
        m.filedb_id = fileId;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.filename_fullpath = copy.getAbsolutePath();
        m.text = HelperFiletransfer.buildOutgoingFileMessageText(app, sample.getName(), copy.length());
        if (tagHex != null)
        {
            m.ft_id_anchor_hex = tagHex;
        }
        db.insertIntoMessage(m);
    }

    private static void directText(final OrmaDatabase db, final String key, final String text, final long timeMs)
    {
        final Message m = row(key, false, timeMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.state = 1;
        m.text = text;
        db.insertIntoMessage(m);
    }

    /** A member's voice note (in the encrypted store, as a group file that came) or ours (a plain copy). */
    private static void groupVoice(final OrmaDatabase db, final GroupPeerDB member, final File sample,
                                   final boolean ours, final long timeMs) throws Exception
    {
        final String group = AirDemoWorld.GROUP_HIKING;
        final GroupMessage m = new GroupMessage();
        m.message_id_tox = String.format(Locale.ROOT, "%08x", RANDOM.nextInt());
        m.group_identifier = group;
        m.tox_group_peer_pubkey = ours ? AirDemoWorld.KEY_SELF_IN_GROUPS : member.tox_group_peer_pubkey;
        m.tox_group_peer_role = 0;
        m.private_message = 0;
        m.tox_group_peername = ours ? null : member.peer_name;
        m.direction = ours ? 1 : 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.sent_timestamp = timeMs;
        m.rcvd_timestamp = timeMs;
        m.read = ours;
        m.is_new = false;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.sync_confirmations = ours ? 3 : 0;
        final byte[] id = new byte[32];
        RANDOM.nextBytes(id);
        m.msg_id_hash = VideoMessages.hex(id).toLowerCase(Locale.ROOT);
        if (ours)
        {
            final File copy = new File(sample.getParentFile(), unique("g_" + sample.getName()));
            try (InputStream in = new FileInputStream(sample))
            {
                if (!WholeFileCopy.copy(in, copy, sample.length()))
                {
                    throw new IllegalStateException("copy");
                }
            }
            m.path_name = copy.getParent();
            m.file_name = copy.getName();
            m.filename_fullpath = copy.getAbsolutePath();
            m.filesize = copy.length();
        }
        else
        {
            final String folder = VFS_PREFIX + VFS_FILE_DIR + "/" + group + "/";
            final String name = unique(sample.getName());
            m.path_name = folder;
            m.file_name = name;
            m.filename_fullpath = folder + name;
            m.filesize = toStore(sample, folder, name);
        }
        m.text = m.file_name;
        db.insertIntoGroupMessage(m);
    }

    /** Copies {@code sample} into the encrypted store as {@code folder + name}; its length. */
    private static long toStore(final File sample, final String folder, final String name) throws Exception
    {
        final info.guardianproject.iocipher.File dir = new info.guardianproject.iocipher.File(folder);
        if (!dir.isDirectory() && !dir.mkdirs())
        {
            throw new IllegalStateException("store folder");
        }
        final info.guardianproject.iocipher.File out = new info.guardianproject.iocipher.File(folder + name);
        final byte[] buffer = new byte[16 * 1024];
        try (InputStream in = new FileInputStream(sample);
             OutputStream o = new info.guardianproject.iocipher.FileOutputStream(out))
        {
            int n;
            while ((n = in.read(buffer)) > 0)
            {
                o.write(buffer, 0, n);
            }
        }
        return out.length();
    }

    /** A name of its own: a short random part before the sample's name, so a second run writes new files. */
    private static String unique(final String name)
    {
        return String.format(Locale.ROOT, "%06x_", RANDOM.nextInt(0x1000000)) + name;
    }

    /** A row as AirDemoWorld writes one, nothing to acknowledge or wake: ours delivered, or hers. */
    private static Message row(final String key, final boolean ours, final long timeMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = key;
        m.direction = ours ? 1 : 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.msg_version = 0;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        m.sent_timestamp = timeMs;
        m.is_new = false;
        if (ours)
        {
            m.read = true;
            m.message_id = 1;
            m.resend_count = 1;
            m.sent_push = 1;
            m.rcvd_timestamp = timeMs + 2_000L;
        }
        else
        {
            m.read = false;
            m.rcvd_timestamp = timeMs;
        }
        return m;
    }
}
