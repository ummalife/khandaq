package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.BatteryManager;
import android.os.PowerManager;

import com.zoffcc.applications.sorm.GroupMessage;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_connection_status;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_role;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_private_packet;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (inbox #137): a member asked for the history of a new member (docs/DESIGN-history-new-members.md, sections 2
 * and 3). It answers {@code 02 61} with its verdict and, when it serves, sends the rows on a thread of its own, one
 * serve at a time on the device, and ends with {@code 02 65}.
 *
 * <p>A picture goes as a preview made when its turn comes; the walk of rule 11 counts every preview at its most
 * (36,701 bytes), since making them all before the answer would decode up to 500 pictures for nothing.
 */
final class NewMemberHistoryServer
{
    private static final String TAG = "trifa.NewMemberHistory";
    private static final long RELAYED_BYTES_PER_SECOND = 64L * 1024L;
    private static final long DIRECT_BYTES_PER_SECOND = 512L * 1024L;
    private static final int SEND_TRIES = 10;
    private static final int[] PREVIEW_QUALITIES = {75, 60, 45, 30};
    /** A picture larger than this is not read to make a preview of it. */
    private static final long PREVIEW_SOURCE_MAX = 64L * 1024L * 1024L;
    /** What sendRecords did: sent the records, or found the new member gone, or toxcore refused one (rule 23). */
    private static final int RECORDS_SENT = 0;
    private static final int RECORDS_LEFT = 1;
    private static final int RECORDS_REFUSED = 2;

    /** Answers go at once, also while a serve goes on: a new member waits 8 s for one (rule 17). */
    private static final ExecutorService ANSWERS = Executors.newSingleThreadExecutor();
    private static final ExecutorService SERVES = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean SERVING = new AtomicBoolean(false);
    private static final Random RANDOM = new Random();

    private NewMemberHistoryServer()
    {
    }

    /** A {@code 02 60} from a peer of a group. */
    static void onRequest(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final NewMemberHistory.Request request = NewMemberHistory.readRequest(data, length);
        final Context context = context_s;
        if (request == null || context == null)
        {
            return;
        }
        final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        final String asker = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
        if (groupId == null || asker == null || asker.length() != 64)
        {
            return;
        }
        // toxcore lets an observer send no custom packet: nothing to answer with (rule 15).
        if (tox_group_self_get_role(groupNumber) == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value)
        {
            return;
        }
        ANSWERS.execute(() -> answer(context, groupNumber, groupId, asker, request));
    }

    private static void answer(final Context context, final long groupNumber, final String groupId,
                               final String asker, final NewMemberHistory.Request request)
    {
        boolean taken = false;
        boolean handedOver = false;
        try
        {
            final SharedPreferences prefs = NewMemberHistoryStore.prefs(context);
            final long nowMs = System.currentTimeMillis();
            final long nowSeconds = nowMs / 1000L;
            final int setting = NewMemberHistoryStore.held(prefs, groupId);
            NewMemberHistory.Selection selection = new NewMemberHistory.Selection(new ArrayList<>(), 0L);
            final List<GroupMessage> window = new ArrayList<>();
            if (setting == NewMemberHistory.SETTING_VISIBLE)
            {
                final List<NewMemberHistory.Row> stored =
                        asRows(rows(groupId, Math.max(request.since, nowSeconds - NewMemberHistory.WINDOW_SECONDS)));
                selection = NewMemberHistory.select(stored, request.since, request.until, request.most, nowSeconds);
                // KHANDAQ (task 41): the files of its records are those of its window, whatever their form.
                for (final NewMemberHistory.Row row : stored)
                {
                    if (NewMemberHistory.mayGo(row, request.since, request.until, nowSeconds))
                    {
                        window.add((GroupMessage) row.tag);
                    }
                }
            }
            final Battery battery = battery(context);
            final NewMemberHistory.ServerState state = new NewMemberHistory.ServerState(
                    setting, SERVING.get(), NewMemberHistoryStore.servesLastHour(prefs, nowMs),
                    NewMemberHistoryStore.servesLastDay(prefs, nowMs),
                    NewMemberHistoryStore.servedToday(prefs, groupId, asker, nowMs), true, battery.charging,
                    battery.percent, battery.saver, selection.send.size());
            int verdict = NewMemberHistory.verdict(state);
            // One serve at a time on the device: taken here, before the answer says so.
            if (verdict == NewMemberHistory.VERDICT_SERVING)
            {
                taken = SERVING.compareAndSet(false, true);
                if (!taken)
                {
                    verdict = NewMemberHistory.VERDICT_BUSY;
                }
            }
            final long coverFrom = verdict == NewMemberHistory.VERDICT_SERVING ? coverFrom(prefs, groupId) : 0L;
            final int rows = verdict == NewMemberHistory.VERDICT_SERVING ? selection.send.size() : 0;
            final long bytes = verdict == NewMemberHistory.VERDICT_SERVING ? selection.bytes : 0L;
            final boolean answered =
                    send(groupId, asker, NewMemberHistory.answer(request.session, verdict, coverFrom, rows, bytes));
            HelperGeneric.logI(TAG, "answer gid=" + HelperGroup.group_identifier_short(groupId, false) + " asker="
                                    + asker.substring(0, 8) + " verdict=" + verdict + " rows=" + rows + " sent="
                                    + answered);
            if (verdict != NewMemberHistory.VERDICT_SERVING)
            {
                return;
            }
            if (!answered)
            {
                return;
            }
            NewMemberHistoryStore.served(prefs, groupId, asker, nowMs);
            final NewMemberHistory.Selection chosen = selection;
            SERVES.execute(() -> {
                try
                {
                    serve(context, groupNumber, groupId, asker, request.session, chosen, window);
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "serve:EE:" + e.getMessage());
                }
                finally
                {
                    SERVING.set(false);
                }
            });
            handedOver = true;
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "answer:EE:" + e.getMessage());
        }
        finally
        {
            if (taken && !handedOver)
            {
                SERVING.set(false);
            }
        }
    }

    /** The rows of the group from {@code fromSeconds} on, in the order they were stored. */
    private static List<GroupMessage> rows(final String groupId, final long fromSeconds)
    {
        final List<GroupMessage> out = new ArrayList<>();
        try
        {
            final Iterator<GroupMessage> it = orma.selectFromGroupMessage()
                    .group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                    .sent_timestampGe(fromSeconds * 1000L)
                    .orderByIdAsc()
                    .toList().iterator();
            while (it.hasNext())
            {
                out.add(it.next());
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "rows:EE:" + e.getMessage());
        }
        return out;
    }

    static List<NewMemberHistory.Row> asRows(final List<GroupMessage> stored)
    {
        final List<NewMemberHistory.Row> rows = new ArrayList<>();
        for (final GroupMessage gm : stored)
        {
            final boolean text = gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value;
            final boolean file = gm.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value;
            if (!text && !file)
            {
                continue;
            }
            final long bytes = text ? (gm.text == null ? 0 : gm.text.getBytes(StandardCharsets.UTF_8).length)
                                    : Math.max(0L, gm.filesize);
            final boolean picture = file && NewMemberHistory.isPhoto(gm.file_name);
            // NgcHistoryServePolicy leaves out private, second-hand (F-6), pending and authorless rows, as for every
            // serve; a deleted row is no longer in the database (HelperMessageDelete).
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8 rule 1): nor a row that ended or has 60 s or less left.
            final boolean servable = NgcHistoryServePolicy.isServable(gm) && AutoDeleteGroup.serves(gm);
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): nor a row that an entry of the group's moderation
            // keeps out, counted nowhere either.
            final boolean kept = servable && GroupModeration.serves(gm);
            rows.add(new NewMemberHistory.Row(gm.sent_timestamp / 1000L, text, bytes, gm.file_name,
                                              picture ? NewMemberHistory.PREVIEW_MAX : -1L, kept, false, false,
                                              false, true, gm));
        }
        return rows;
    }

    /** Rule 21: when this device joined the group, else its oldest first-hand row there. */
    private static long coverFrom(final SharedPreferences prefs, final String groupId)
    {
        final long joined = NewMemberHistoryStore.joinedAt(prefs, groupId);
        if (joined > 0L)
        {
            return joined;
        }
        try
        {
            final List<GroupMessage> first = orma.selectFromGroupMessage()
                    .group_identifierEq(groupId.toLowerCase(Locale.ROOT)).was_syncedEq(false)
                    .orderBySent_timestampAsc().limit(1).toList();
            if (first != null && !first.isEmpty())
            {
                return first.get(0).sent_timestamp / 1000L;
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "coverFrom:EE:" + e.getMessage());
        }
        return System.currentTimeMillis() / 1000L;
    }

    private static void serve(final Context context, final long groupNumber, final String groupId,
                              final String asker, final int session, final NewMemberHistory.Selection selection,
                              final List<GroupMessage> window)
    {
        int sent = 0;
        long newest = 0L;
        int status = NewMemberHistory.STATUS_COMPLETE;
        // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 4, rule 9 here): the records of the files
        // of its window that do not go whole, every tail withheld; no rows of the session, counted nowhere.
        final GroupFileRecordServer.Plan records =
                GroupFileRecordServer.ofSession(groupId, asker, window, packet -> send(groupId, asker, packet));
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.5): the map of a whole, once, right before the first of its parts that
        // goes; no row of the session, counted nowhere.
        final GroupWholeRelayed.Serve wholes = new GroupWholeRelayed.Serve(groupId, packet -> {
            pause(50, 50);
            return send(groupId, asker, packet);
        });
        for (final NewMemberHistory.Pick pick : selection.send)
        {
            if (HelperGroup.get_group_peernum_from_peer_pubkey(groupId, asker) < 0)
            {
                // The new member left: nobody to tell.
                return;
            }
            // KHANDAQ (task 50): before the records of the files due before the row too; refused ten times over, the
            // serve stops as for a row (rule 23).
            if (!wholes.before((GroupMessage) pick.row.tag))
            {
                status = NewMemberHistory.STATUS_STOPPED;
                break;
            }
            final GroupMessage gm = (GroupMessage) pick.row.tag;
            // KHANDAQ (task 41): first the records of the files before this row that go no other way.
            final int before = sendRecords(groupId, asker, records, records.due(gm));
            if (before == RECORDS_LEFT)
            {
                return;
            }
            if (before == RECORDS_REFUSED)
            {
                status = NewMemberHistory.STATUS_STOPPED;
                break;
            }
            // KHANDAQ (task 31): a row that ended since the selection is not sent; one that has an end, after it.
            if (!AutoDeleteGroup.serves(gm))
            {
                records.drop(gm);
                continue;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): nor one that an entry taken since keeps out.
            if (!GroupModeration.serves(gm))
            {
                records.drop(gm);
                continue;
            }
            AutoDeleteGroup.beforeServe(groupId, asker, gm);
            // KHANDAQ (task 41): a picture's record right before its preview.
            if (pick.form == NewMemberHistory.FORM_PREVIEW && records.has(gm))
            {
                pause(50, 50);
                if (!records.send(gm) && records.refused())
                {
                    status = NewMemberHistory.STATUS_STOPPED;
                    break;
                }
            }
            final boolean ok;
            switch (pick.form)
            {
                case NewMemberHistory.FORM_TEXT:
                    pause(50, 50);
                    // The signed copy right before the unsigned one: of ours, and of a member's whose signature this
                    // device kept (task 40, DESIGN-ngc-signed-history-sync.md section 11 rule 3); none of the others.
                    NgcSignedHistory.sendSignedTextTo(groupId, asker, gm);
                    ok = HelperGroup.send_ngch_syncmsg(groupId, asker, gm);
                    break;
                case NewMemberHistory.FORM_WHOLE:
                    pause(50, 50);
                    ok = HelperGroup.send_ngch_syncfile(groupId, asker, gm);
                    break;
                case NewMemberHistory.FORM_VOICE:
                    ok = sendVoice(groupNumber, groupId, asker, session, gm);
                    break;
                default:
                    pause(100, 100);
                    ok = sendPreview(groupId, asker, session, gm);
                    break;
            }
            if (ok)
            {
                sent++;
                newest = Math.max(newest, pick.row.ts);
            }
            else if (pick.form == NewMemberHistory.FORM_TEXT || pick.form == NewMemberHistory.FORM_WHOLE)
            {
                // toxcore refused it ten times over (rule 23): the serve stops.
                status = NewMemberHistory.STATUS_STOPPED;
                break;
            }
        }
        // The records of the files newer than the last row that went.
        if (status == NewMemberHistory.STATUS_COMPLETE)
        {
            final int after = sendRecords(groupId, asker, records, records.due(null));
            if (after == RECORDS_LEFT)
            {
                return;
            }
            if (after == RECORDS_REFUSED)
            {
                status = NewMemberHistory.STATUS_STOPPED;
            }
        }
        send(groupId, asker, NewMemberHistory.end(session, status, sent, newest));
        HelperGeneric.logI(TAG, "served gid=" + HelperGroup.group_identifier_short(groupId, false) + " asker="
                                + asker.substring(0, 8) + " rows=" + sent + " records=" + records.sent() + " status="
                                + status);
    }

    /**
     * The records of {@code files}, each alone in its file's place, after its end (task 31) as a row; a file that ended
     * since the selection gets none. RECORDS_LEFT when the new member left, RECORDS_REFUSED when toxcore refused one
     * ten times over (rule 23: the serve stops), else RECORDS_SENT.
     */
    private static int sendRecords(final String groupId, final String asker,
                                   final GroupFileRecordServer.Plan records, final List<GroupMessage> files)
    {
        for (final GroupMessage gm : files)
        {
            if (HelperGroup.get_group_peernum_from_peer_pubkey(groupId, asker) < 0)
            {
                return RECORDS_LEFT;
            }
            if (!AutoDeleteGroup.serves(gm))
            {
                records.drop(gm);
                continue;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): nor one that an entry taken since keeps out.
            if (!GroupModeration.serves(gm))
            {
                records.drop(gm);
                continue;
            }
            AutoDeleteGroup.beforeServe(groupId, asker, gm);
            pause(50, 50);
            if (!records.send(gm) && records.refused())
            {
                return RECORDS_REFUSED;
            }
        }
        return RECORDS_SENT;
    }

    /** A voice note whole, as {@code 02 63} and its parts, at the pace of group files (rule 23). */
    private static boolean sendVoice(final long groupNumber, final String groupId, final String asker,
                                     final int session, final GroupMessage gm)
    {
        final byte[] bytes = read(gm, NewMemberHistory.VOICE_MAX);
        if (bytes == null || bytes.length < 1)
        {
            return false;
        }
        final byte[] msgId = msgId(gm);
        final NewMemberHistory.Voice voice = new NewMemberHistory.Voice(
                session, msgId, gm.tox_group_peer_pubkey, gm.sent_timestamp / 1000L,
                HelperGroup.history_sync_author_name(gm), gm.file_name, bytes.length,
                NewMemberHistory.chunksOf(bytes.length), sha256(bytes));
        if (!send(groupId, asker, NewMemberHistory.voice(voice)))
        {
            return false;
        }
        for (int index = 0, at = 0; at < bytes.length; index++, at += NewMemberHistory.CHUNK_PAYLOAD)
        {
            final int length = Math.min(NewMemberHistory.CHUNK_PAYLOAD, bytes.length - at);
            final long peerId = HelperGroup.get_group_peernum_from_peer_pubkey(groupId, asker);
            final boolean relayed = peerId >= 0 && tox_group_peer_get_connection_status(groupNumber, peerId) == 1;
            final long rate = relayed ? RELAYED_BYTES_PER_SECOND : DIRECT_BYTES_PER_SECOND;
            sleep(length * 1000L / rate);
            if (!send(groupId, asker, NewMemberHistory.part(session, msgId, index, bytes, at, length)))
            {
                return false;
            }
        }
        return true;
    }

    /** A picture as a JPEG of at most 320 on its longest side and 36,701 bytes (rule 9). */
    private static boolean sendPreview(final String groupId, final String asker, final int session,
                                       final GroupMessage gm)
    {
        final byte[] jpeg = previewOf(gm);
        if (jpeg == null)
        {
            return false;
        }
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        final NewMemberHistory.Preview preview = new NewMemberHistory.Preview(
                session, msgId(gm), gm.tox_group_peer_pubkey, gm.sent_timestamp / 1000L,
                HelperGroup.history_sync_author_name(gm), gm.file_name, Math.max(0L, gm.filesize), bounds.outWidth,
                bounds.outHeight, jpeg);
        return send(groupId, asker, NewMemberHistory.preview(preview));
    }

    static byte[] previewOf(final GroupMessage gm)
    {
        if (gm.filesize > PREVIEW_SOURCE_MAX)
        {
            return null;
        }
        final byte[] source = read(gm, PREVIEW_SOURCE_MAX);
        if (source == null)
        {
            return null;
        }
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(source, 0, source.length, bounds);
        if (bounds.outWidth < 1 || bounds.outHeight < 1)
        {
            return null;
        }
        final BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (options.inSampleSize * 2)
               >= NewMemberHistory.PREVIEW_SIDE_MAX)
        {
            options.inSampleSize *= 2;
        }
        final Bitmap decoded = BitmapFactory.decodeByteArray(source, 0, source.length, options);
        if (decoded == null)
        {
            return null;
        }
        final float scale = Math.min(1f, NewMemberHistory.PREVIEW_SIDE_MAX
                                         / (float) Math.max(decoded.getWidth(), decoded.getHeight()));
        final int width = Math.max(1, Math.round(decoded.getWidth() * scale));
        final int height = Math.max(1, Math.round(decoded.getHeight() * scale));
        final Bitmap scaled = scale < 1f ? Bitmap.createScaledBitmap(decoded, width, height, true) : decoded;
        try
        {
            for (final int quality : PREVIEW_QUALITIES)
            {
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    && out.size() <= NewMemberHistory.PREVIEW_MAX)
                {
                    return out.toByteArray();
                }
            }
            return null;
        }
        finally
        {
            if (scaled != decoded)
            {
                scaled.recycle();
            }
            decoded.recycle();
        }
    }

    /** The bytes of a row's file, from inside the group's own directory only, at most {@code most}. */
    private static byte[] read(final GroupMessage gm, final long most)
    {
        final String path = HelperFiletransfer.path_inside_dir_or_null(gm.path_name, gm.file_name);
        if (path == null)
        {
            return null;
        }
        try
        {
            final long length;
            final InputStream in;
            if (gm.direction == 1)
            {
                final java.io.File file = new java.io.File(path);
                length = file.length();
                in = new java.io.FileInputStream(file);
            }
            else
            {
                final info.guardianproject.iocipher.File file = new info.guardianproject.iocipher.File(path);
                length = file.length();
                in = new info.guardianproject.iocipher.FileInputStream(file);
            }
            try
            {
                if (length < 1L || length > most)
                {
                    return null;
                }
                final byte[] bytes = new byte[(int) length];
                int at = 0;
                while (at < bytes.length)
                {
                    final int n = in.read(bytes, at, bytes.length - at);
                    if (n < 0)
                    {
                        return null;
                    }
                    at += n;
                }
                return bytes;
            }
            finally
            {
                in.close();
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "read:EE:" + e.getMessage());
            return null;
        }
    }

    private static byte[] msgId(final GroupMessage gm)
    {
        return NewMemberHistory.hex(gm.msg_id_hash);
    }

    private static byte[] sha256(final byte[] bytes)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        }
        catch (Exception e)
        {
            return new byte[32];
        }
    }

    /** A private lossless packet to the member, tried again each second while toxcore refuses it (rule 23). */
    static boolean send(final String groupId, final String peerKey, final byte[] packet)
    {
        for (int attempt = 0; attempt < SEND_TRIES; attempt++)
        {
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            final long peerId = HelperGroup.get_group_peernum_from_peer_pubkey(groupId, peerKey);
            if (groupNumber < 0 || peerId < 0)
            {
                return false;
            }
            if (HelperGroup.is_ngc_custom_packet_send_ok(
                    tox_group_send_custom_private_packet(groupNumber, peerId, 1, packet, packet.length)))
            {
                return true;
            }
            sleep(1000L);
        }
        return false;
    }

    private static void pause(final int least, final int spread)
    {
        sleep(least + RANDOM.nextInt(spread + 1));
    }

    private static void sleep(final long ms)
    {
        if (ms <= 0L)
        {
            return;
        }
        try
        {
            Thread.sleep(ms);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    // ---- the battery (rule 22) ----

    private static final class Battery
    {
        final boolean charging;
        final int percent;
        final boolean saver;

        Battery(final boolean charging, final int percent, final boolean saver)
        {
            this.charging = charging;
            this.percent = percent;
            this.saver = saver;
        }
    }

    private static Battery battery(final Context context)
    {
        boolean charging = false;
        int percent = 100;
        try
        {
            final Intent status = context.getApplicationContext()
                    .registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (status != null)
            {
                final int plugged = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                charging = plugged != 0;
                final int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                final int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0)
                {
                    percent = level * 100 / scale;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "battery:EE:" + e.getMessage());
        }
        boolean saver = MainActivity.PREF__X_battery_saving_mode;
        try
        {
            final PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            saver = saver || (power != null && power.isPowerSaveMode());
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "battery:EE2:" + e.getMessage());
        }
        return new Battery(charging, percent, saver);
    }
}
