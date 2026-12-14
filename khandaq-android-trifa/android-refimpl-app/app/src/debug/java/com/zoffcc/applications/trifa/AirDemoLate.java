package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import java.util.Locale;

/**
 * KHANDAQ (inbox #198, 14.12.2026, docs/MESSAGE-TIME-AND-EDITS.md section 2.4): messages that came late in the made-up
 * demo world (AirDemoWorld), debug builds only, for the one moment a message is dated by on an emulator, where no
 * contact can send one: a text of Amina's written 71 minutes ago that comes now (its msgV3 trailer's time and the time
 * it came), and a text of Yusuf's in Hiking brought by the history of the group, its record 71 minutes old. Amina
 * answers that row as iOS and the desktop write a reply (inbox #162): its head carries when the row was sent, which
 * finds Yusuf's row here only when this app dates the row so too. Started with adb on a world that is seeded already
 * (AirDemoWorldActivity with the extra {@code late}); its rows go with the world on "clear".
 */
final class AirDemoLate
{
    static final String TAG = "trifa.AirDemoLate";
    static final String EXTRA = "late";
    private static final long MINUTE = 60_000L;

    private AirDemoLate()
    {
    }

    static void request(final Context context)
    {
        new Thread(AirDemoLate::run, "air-demo-late").start();
    }

    private static void run()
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
            final long now = System.currentTimeMillis();
            final long written = now - 71L * MINUTE;
            final Message m = new Message();
            m.tox_friendpubkey = AirDemoWorld.KEY_AMINA;
            m.direction = 0;
            m.TOX_MESSAGE_TYPE = 0;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.msg_version = 1;
            m.msg_idv3_hash = String.format(Locale.ROOT, "%064x", now);
            m.msg_id_hash = "";
            m.raw_msgv2_bytes = "";
            m.sent_timestamp = written;
            m.rcvd_timestamp = now;
            m.read = false;
            m.is_new = true;
            m.state = 1;
            m.text = "Written while you were away, it came just now";
            db.insertIntoMessage(m);

            final GroupMessage g = new GroupMessage();
            g.message_id_tox = String.format(Locale.ROOT, "%08x", (int) (now / 1000L));
            g.group_identifier = AirDemoWorld.GROUP_HIKING;
            g.tox_group_peer_pubkey = AirDemoWorld.KEY_YUSUF;
            g.tox_group_peer_role = AirGroupModel.ROLE_USER;
            g.private_message = 0;
            g.tox_group_peername = "Yusuf";
            g.direction = 0;
            g.TOX_MESSAGE_TYPE = 0;
            g.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            g.sent_timestamp = written;
            g.rcvd_timestamp = now;
            g.read = false;
            g.is_new = true;
            g.text = "From the history of the group, written 71 minutes ago";
            g.was_synced = true;
            g.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
            g.sync_confirmations = 0;
            g.msg_id_hash = String.format(Locale.ROOT, "%064x", now + 1L);
            db.insertIntoGroupMessage(g);

            final MessageReplyHelper.ReplyMeta head = new MessageReplyHelper.ReplyMeta();
            head.localMessageId = 1L;
            head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(AirDemoWorld.KEY_YUSUF);
            head.sortTimestampMs = written;
            head.senderName = g.tox_group_peername;
            head.previewText = g.text;
            final GroupMessage r = new GroupMessage();
            r.message_id_tox = String.format(Locale.ROOT, "%08x", (int) (now / 1000L) + 1);
            r.group_identifier = AirDemoWorld.GROUP_HIKING;
            r.tox_group_peer_pubkey = AirDemoWorld.KEY_AMINA;
            r.tox_group_peer_role = AirGroupModel.ROLE_MODERATOR;
            r.private_message = 0;
            r.tox_group_peername = "Amina";
            r.direction = 0;
            r.TOX_MESSAGE_TYPE = 0;
            r.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            r.sent_timestamp = now + 1000L;
            r.rcvd_timestamp = now + 1000L;
            r.read = false;
            r.is_new = true;
            r.text = MessageReplyHelper.encode(head, "I read it in the history just now");
            r.was_synced = false;
            r.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
            r.sync_confirmations = 0;
            r.msg_id_hash = String.format(Locale.ROOT, "%064x", now + 2L);
            db.insertIntoGroupMessage(r);
            AirRepository.requestRefreshNow();
            Log.i(TAG, "done: Amina's late text, a row of the history of Hiking written 71 minutes ago, her reply");
        }
        catch (Throwable e)
        {
            Log.e(TAG, "failed: " + e, e);
        }
    }
}
