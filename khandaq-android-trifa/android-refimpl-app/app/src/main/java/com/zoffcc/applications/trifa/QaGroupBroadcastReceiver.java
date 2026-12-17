/**
 * DEBUG-only broadcast receiver for automated group QA (adb am broadcast).
 */
package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.function.BooleanSupplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.TrifaToxService.wakeup_tox_thread;

public class QaGroupBroadcastReceiver extends BroadcastReceiver
{
    private static final String TAG = "trifa.QaGroupRcvr";
    /** Whether a screen of the app is in front now (app_in_front); a test sets its own. */
    static volatile BooleanSupplier in_front = QaGroupBroadcastReceiver::app_in_front;

    public static final String ACTION_CREATE_PUBLIC = "org.khandaq.qa.CREATE_PUBLIC_GROUP";
    public static final String ACTION_CREATE_PRIVATE = "org.khandaq.qa.CREATE_PRIVATE_GROUP";
    public static final String ACTION_JOIN_PUBLIC = "org.khandaq.qa.JOIN_PUBLIC_GROUP";
    public static final String ACTION_SEND_MESSAGE = "org.khandaq.qa.SEND_GROUP_MESSAGE";
    public static final String ACTION_DUMP_MESH = "org.khandaq.qa.DUMP_MESH";
    public static final String ACTION_REVIVE_GROUPS = "org.khandaq.qa.REVIVE_GROUPS";
    public static final String ACTION_LOG_TOX_ID = "org.khandaq.qa.LOG_TOX_ID";
    public static final String ACTION_ADD_FRIEND = "org.khandaq.qa.ADD_FRIEND";
    public static final String ACTION_ACCEPT_FRIEND = "org.khandaq.qa.ACCEPT_FRIEND";
    public static final String ACTION_FORCE_ADD_FRIEND = "org.khandaq.qa.FORCE_ADD_FRIEND";
    public static final String ACTION_SEND_FRIEND_MESSAGE = "org.khandaq.qa.SEND_FRIEND_MESSAGE";
    public static final String ACTION_VERIFY_FRIEND_MESSAGE = "org.khandaq.qa.VERIFY_FRIEND_MESSAGE";
    public static final String ACTION_FORGET_COMMUNITY_MARKS = "org.khandaq.qa.FORGET_COMMUNITY_MARKS";
    public static final String ACTION_LIST_TEMP_FILES = "org.khandaq.qa.LIST_TEMP_FILES";
    public static final String ACTION_REFUSE_GROUP_JOIN = "org.khandaq.qa.REFUSE_GROUP_JOIN";
    public static final String ACTION_GROUP_ROW = "org.khandaq.qa.GROUP_ROW";
    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md): the photo of a group and the roles of its members, between two phones.
    public static final String ACTION_SET_GROUP_PHOTO = "org.khandaq.qa.SET_GROUP_PHOTO";
    public static final String ACTION_REMOVE_GROUP_PHOTO = "org.khandaq.qa.REMOVE_GROUP_PHOTO";
    public static final String ACTION_GROUP_PHOTO = "org.khandaq.qa.GROUP_PHOTO";
    public static final String ACTION_SET_GROUP_ROLE = "org.khandaq.qa.SET_GROUP_ROLE";

    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_GROUP_ID = "group_id";
    public static final String EXTRA_TEXT = "text";
    public static final String EXTRA_TOX_ID = "tox_id";
    /** REFUSE_GROUP_JOIN: toxcore's Tox_Group_Join_Fail (ToxVars.TOX_GROUP_JOIN_FAIL), PEER_LIMIT when left out. */
    public static final String EXTRA_FAIL = "fail";
    /** GROUP_ROW: true removes the row after it is logged. */
    public static final String EXTRA_FORGET = "forget";
    /**
     * SET_GROUP_PHOTO: the seed of the drawn square, 1 to 32 ASCII letters, digits, '-' or '_': its tone and its figure,
     * so that each seed gives a picture of its own.
     */
    public static final String EXTRA_SEED = "seed";
    /** SET_GROUP_PHOTO: the side of the drawn square in pixels, 512 when left out. */
    public static final String EXTRA_SIDE = "side";
    /** SET_GROUP_ROLE: the member's public key in the group, 64 hex digits. */
    public static final String EXTRA_PEER_KEY = "peer_key";
    /** SET_GROUP_ROLE: moderator, user or observer. */
    public static final String EXTRA_ROLE = "role";

    /**
     * The photo and role hooks change only a group of a walk, which its founder named so: never Khandaq Community, the
     * Demo Group or any group of a person.
     */
    static final String WALK_GROUP_PREFIX = "GRP25 walk";
    static final int PHOTO_SIDE_DEFAULT = 512;
    static final int PHOTO_SIDE_MAX = 2048;

    private static String friendPublicKeyFromToxId(@Nullable final String toxId)
    {
        if (toxId == null || toxId.isEmpty())
        {
            return null;
        }
        final String normalized = HelperGeneric.normalize_tox_address(toxId.trim());
        if (normalized == null || normalized.length() < (ToxVars.TOX_PUBLIC_KEY_SIZE * 2))
        {
            return toxId.trim().toUpperCase().substring(0, Math.min(toxId.trim().length(), ToxVars.TOX_PUBLIC_KEY_SIZE * 2));
        }
        return normalized.substring(0, ToxVars.TOX_PUBLIC_KEY_SIZE * 2).toUpperCase();
    }

    @Override
    public void onReceive(final Context context, @Nullable final Intent intent)
    {
        if (!BuildConfig.DEBUG || intent == null || intent.getAction() == null)
        {
            return;
        }

        final String action = intent.getAction();
        // KHANDAQ (17.12.2026, the redesign's snapshot walk): a broadcast while the profile is not running and no
        // screen of the app is in front (Back on its first page) started TrifaToxService from the background, whose
        // startForeground Android 12+ refuses there: the app crashed (ForegroundServiceStartNotAllowedException). Then
        // the broadcast does nothing; the app starts its service from its first screen, as at any start.
        if (!TrifaToxService.TOX_SERVICE_STARTED && !in_front.getAsBoolean())
        {
            HelperGeneric.logI(TAG, "qa_group_broadcast:app in background, nothing done: action=" + action);
            return;
        }

        ensure_app_context(context);

        HelperGeneric.logI(TAG, "qa_group_broadcast:recv action=" + action);

        final Thread t = new Thread(() -> handle_action(context, action, intent), "qa-group-" + action);
        t.setDaemon(true);
        t.start();
    }

    /** Whether a screen of the app is in front: its process is in the foreground, not only a receiver's. */
    static boolean app_in_front()
    {
        final ActivityManager.RunningAppProcessInfo info = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(info);
        return in_front_at(info.importance);
    }

    /** A screen in front (IMPORTANCE_FOREGROUND); a receiver at work alone, a service or a cached process are not. */
    static boolean in_front_at(final int importance)
    {
        return importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    private static void ensure_app_context(@NonNull final Context context)
    {
        if (MainActivity.context_s == null)
        {
            MainActivity.context_s = context.getApplicationContext();
        }
        try
        {
            final Intent svc = new Intent(context, TrifaToxService.class);
            context.startService(svc);
        }
        catch (Exception e)
        {
            Log.w(TAG, "qa_group_broadcast:startService:EE:" + e.getMessage());
        }
        if (!TrifaToxService.TOX_SERVICE_STARTED)
        {
            try
            {
                final Intent launch = new Intent(context, MainActivity.class);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(launch);
            }
            catch (Exception e)
            {
                Log.w(TAG, "qa_group_broadcast:launch:EE:" + e.getMessage());
            }
        }
    }

    private static void handle_action(@NonNull final Context context, @NonNull final String action,
                                      @NonNull final Intent intent)
    {
        if (!HelperGroup.wait_for_tox_ready(120_000L))
        {
            Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=tox_not_ready");
            return;
        }

        wakeup_tox_thread();

        switch (action)
        {
            case ACTION_CREATE_PUBLIC:
            {
                final String name = intent.getStringExtra(EXTRA_NAME);
                if (name == null || name.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_name");
                    return;
                }
                final boolean ok = HelperGroup.create_new_group(
                        ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value,
                        name,
                        R.string.add_public_group_success,
                        R.string.add_public_group_failed,
                        "QA created public group");
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " ok=" + ok + " name=" + name);
                logGroupIdsNamed(name);
                return;
            }
            case ACTION_CREATE_PRIVATE:
            {
                final String name = intent.getStringExtra(EXTRA_NAME);
                if (name == null || name.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_name");
                    return;
                }
                final boolean ok = HelperGroup.create_new_group(
                        ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value,
                        name,
                        R.string.add_private_group_success,
                        R.string.add_private_group_failed,
                        "QA created private group");
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " ok=" + ok + " name=" + name);
                return;
            }
            case ACTION_JOIN_PUBLIC:
            {
                final String group_id = intent.getStringExtra(EXTRA_GROUP_ID);
                if (group_id == null || group_id.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_group_id");
                    return;
                }
                final boolean ok = HelperGroup.join_public_group_by_id(group_id, false);
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " ok=" + ok + " group_id=" + group_id);
                return;
            }
            case ACTION_SEND_MESSAGE:
            {
                final String group_id = intent.getStringExtra(EXTRA_GROUP_ID);
                final String text = intent.getStringExtra(EXTRA_TEXT);
                if (group_id == null || group_id.isEmpty() || text == null || text.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_args");
                    return;
                }
                final long msg_id = HelperGroup.send_group_text_message_resilient(group_id, -1L, text);
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " msg_id=" + msg_id + " group_id="
                        + group_id + " text=" + text);
                return;
            }
            case ACTION_DUMP_MESH:
            {
                HelperGroup.qa_dump_group_mesh(intent.getStringExtra(EXTRA_GROUP_ID));
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action);
                return;
            }
            case ACTION_REVIVE_GROUPS:
            {
                HelperGroup.qa_revive_all_stuck_groups();
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action);
                return;
            }
            case ACTION_LOG_TOX_ID:
            {
                final String tox_id = MainActivity.get_my_toxid();
                HelperGeneric.logI(TAG, "qa_toxid:device=" + tox_id);
                return;
            }
            case ACTION_ADD_FRIEND:
            {
                final String tox_id = intent.getStringExtra(EXTRA_TOX_ID);
                if (tox_id == null || tox_id.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_tox_id");
                    return;
                }
                HelperFriend.add_friend_real(tox_id);
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " tox_id=" + tox_id);
                return;
            }
            case ACTION_ACCEPT_FRIEND:
            {
                final String tox_id = intent.getStringExtra(EXTRA_TOX_ID);
                if (tox_id == null || tox_id.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_tox_id");
                    return;
                }
                final String friendPk = friendPublicKeyFromToxId(tox_id);
                if (friendPk == null)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=invalid_tox_id");
                    return;
                }
                // KHANDAQ (QA live, F2): the same mark as Accept on the card.
                AirRequestStore.markAccepted(friendPk);
                HelperFriend.add_friend_to_system(friendPk, false, null);
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " tox_id=" + friendPk);
                return;
            }
            case ACTION_FORCE_ADD_FRIEND:
            {
                final String tox_id = intent.getStringExtra(EXTRA_TOX_ID);
                if (tox_id == null || tox_id.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_tox_id");
                    return;
                }
                HelperFriend.add_friend_real_norequest(tox_id);
                final String friendPk = friendPublicKeyFromToxId(tox_id);
                final long fn = friendPk != null ? MainActivity.tox_friend_by_public_key(friendPk) : -1L;
                if (friendPk != null && fn >= 0)
                {
                    HelperFriend.ensure_contact_record_for_pubkey(friendPk, fn);
                }
                HelperGeneric.logI(TAG, "qa_force_add_friend:done tox_id=" + friendPk + " fnum=" + fn);
                return;
            }
            case ACTION_SEND_FRIEND_MESSAGE:
            {
                final String tox_id = intent.getStringExtra(EXTRA_TOX_ID);
                final String text = intent.getStringExtra(EXTRA_TEXT);
                if (tox_id == null || tox_id.isEmpty() || text == null || text.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_args");
                    return;
                }
                final String friendPk = friendPublicKeyFromToxId(tox_id);
                if (friendPk == null)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=invalid_tox_id");
                    return;
                }
                final MainActivity.send_message_result res = HelperGeneric.tox_friend_send_message_wrapper(
                        friendPk,
                        ToxVars.TOX_MESSAGE_TYPE.TOX_MESSAGE_TYPE_NORMAL.value,
                        text,
                        System.currentTimeMillis() / 1000L);
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " tox_id=" + tox_id + " msg="
                        + (res != null ? res.msg_num : "null"));
                return;
            }
            case ACTION_VERIFY_FRIEND_MESSAGE:
            {
                final String text = intent.getStringExtra(EXTRA_TEXT);
                if (text == null || text.isEmpty())
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=missing_text");
                    return;
                }
                long count = 0L;
                try
                {
                    if (TrifaToxService.orma != null)
                    {
                        count = TrifaToxService.orma.selectFromMessage().textEq(text).count();
                    }
                }
                catch (Exception e)
                {
                    Log.w(TAG, "qa_friend_verify:EE:" + e.getMessage());
                }
                HelperGeneric.logI(TAG, "qa_friend_verify:found=" + (count > 0) + " text=" + text);
                return;
            }
            case ACTION_FORGET_COMMUNITY_MARKS:
            {
                // KHANDAQ (0.2.57, SPEC-community QA): a test profile as one that never had Khandaq Community marks.
                CommunityAutoJoin.qaForgetMarks();
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action);
                return;
            }
            case ACTION_LIST_TEMP_FILES:
            {
                // KHANDAQ (0.2.57, SPEC-network 1.5 QA): where the bytes of the files under way are, and what is left.
                HelperGeneric.qa_log_temp_dir();
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action);
                return;
            }
            case ACTION_REFUSE_GROUP_JOIN:
            {
                // KHANDAQ (0.2.57, review QA): toxcore's refusal of a join (its join_fail callback) for a group of this
                // profile, as a group that is full refuses it; nobody can fill Khandaq Community to its limit to test.
                final String groupId = intent.getStringExtra(EXTRA_GROUP_ID);
                final int fail = intent.getIntExtra(EXTRA_FAIL,
                                                    ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_PEER_LIMIT.value);
                final long groupNumber = (groupId == null) ? -1 : HelperGroup.tox_group_by_groupid__wrapper(groupId);
                if (groupNumber < 0)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=not_in_tox");
                    return;
                }
                MainActivity.android_tox_callback_group_join_fail_cb_method(groupNumber, fail);
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action + " gn=" + groupNumber + " fail=" + fail);
                return;
            }
            case ACTION_GROUP_ROW:
            {
                // KHANDAQ (0.2.57, review QA): a group's row as the database has it. With forget it is removed while
                // toxcore keeps the group, as an import or a restore of the same profile leaves every group, and the
                // next start makes it again (#202).
                final String groupId = intent.getStringExtra(EXTRA_GROUP_ID);
                if (groupId == null)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=no_group_id");
                    return;
                }
                final String id = groupId.toLowerCase(java.util.Locale.ROOT);
                final java.util.List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_identifierEq(
                        id).toList();
                for (final GroupDB row : rows)
                {
                    HelperGeneric.logI(TAG, "qa_group_row:silent=" + row.notification_silent + " we_left="
                                            + row.group_we_left + " active=" + row.group_active);
                }
                if (rows.isEmpty())
                {
                    HelperGeneric.logI(TAG, "qa_group_row:none");
                }
                if (intent.getBooleanExtra(EXTRA_FORGET, false))
                {
                    TrifaToxService.orma.deleteFromGroupDB().group_identifierEq(id).execute();
                    HelperGeneric.logI(TAG, "qa_group_row:forgotten");
                }
                HelperGeneric.logI(TAG, "qa_group_broadcast:done action=" + action);
                return;
            }
            case ACTION_SET_GROUP_PHOTO:
            {
                final String groupId = walkGroupId(action, intent);
                final String seed = intent.getStringExtra(EXTRA_SEED);
                final int side = intent.getIntExtra(EXTRA_SIDE, PHOTO_SIDE_DEFAULT);
                if (groupId == null)
                {
                    return;
                }
                if (!isSeed(seed) || side < 1 || side > PHOTO_SIDE_MAX)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=bad_seed_or_side");
                    return;
                }
                final Bitmap square = drawnSquare(context, seed, side);
                final GroupPhotos.Result result = GroupPhotos.set(groupId, square);
                square.recycle();
                HelperGeneric.logI(TAG, "qa_group_photo:set result=" + result + " seed=" + seed + " side=" + side);
                logGroupPhoto(context, groupId);
                return;
            }
            case ACTION_REMOVE_GROUP_PHOTO:
            {
                final String groupId = walkGroupId(action, intent);
                if (groupId == null)
                {
                    return;
                }
                HelperGeneric.logI(TAG, "qa_group_photo:remove result=" + GroupPhotos.remove(groupId));
                logGroupPhoto(context, groupId);
                return;
            }
            case ACTION_GROUP_PHOTO:
            {
                final String groupId = GroupPhotoBook.id(intent.getStringExtra(EXTRA_GROUP_ID));
                if (groupId == null)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=no_group_id");
                    return;
                }
                logGroupPhoto(context, groupId);
                return;
            }
            case ACTION_SET_GROUP_ROLE:
            {
                final String groupId = walkGroupId(action, intent);
                final String peerKey = intent.getStringExtra(EXTRA_PEER_KEY);
                final int role = parseRole(intent.getStringExtra(EXTRA_ROLE));
                if (groupId == null)
                {
                    return;
                }
                if (peerKey == null || GroupPhotoBook.id(peerKey) == null || role < 0)
                {
                    Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=bad_peer_key_or_role");
                    return;
                }
                final String failure = GroupMemberActions.setRole(groupId, peerKey.toUpperCase(Locale.ROOT), role);
                HelperGeneric.logI(TAG, "qa_group_role:set role=" + intent.getStringExtra(EXTRA_ROLE) + " peer="
                                        + peerKey.substring(0, 8) + " result=" + (failure == null ? "DONE" : failure));
                return;
            }
            default:
                Log.w(TAG, "qa_group_broadcast:fail unknown action=" + action);
        }
    }

    /** KHANDAQ (GRP-25): the id of each group toxcore holds by that name, for a walk to join or drive it. */
    private static void logGroupIdsNamed(final String name)
    {
        final long[] groups = MainActivity.tox_group_get_grouplist();
        if (groups == null)
        {
            return;
        }
        for (final long groupNumber : groups)
        {
            if (groupNumber >= 0 && name.equals(MainActivity.tox_group_get_name(groupNumber)))
            {
                HelperGeneric.logI(TAG, "qa_group_created:gn=" + groupNumber + " id="
                                        + HelperGroup.tox_group_by_groupnum__wrapper(groupNumber));
            }
        }
    }

    /**
     * The group of the intent when it is a group of a walk this device holds (WALK_GROUP_PREFIX, by the name toxcore
     * keeps); null after a line that says why not.
     */
    @Nullable
    private static String walkGroupId(final String action, final Intent intent)
    {
        final String groupId = GroupPhotoBook.id(intent.getStringExtra(EXTRA_GROUP_ID));
        if (groupId == null)
        {
            Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=no_group_id");
            return null;
        }
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        final String name = groupNumber < 0 ? null : MainActivity.tox_group_get_name(groupNumber);
        if (!isWalkGroupName(name))
        {
            Log.w(TAG, "qa_group_broadcast:fail action=" + action + " reason=not_a_walk_group");
            return null;
        }
        return groupId;
    }

    static boolean isWalkGroupName(@Nullable final String name)
    {
        return name != null && name.startsWith(WALK_GROUP_PREFIX);
    }

    /** 1 to 32 ASCII letters, digits, '-' or '_'. */
    static boolean isSeed(@Nullable final String seed)
    {
        if (seed == null || seed.isEmpty() || seed.length() > 32)
        {
            return false;
        }
        for (int i = 0; i < seed.length(); i++)
        {
            final char c = seed.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '-' || c == '_'))
            {
                return false;
            }
        }
        return true;
    }

    /**
     * The figure of a seed on a square of the side: {the band's width, the disc's x, its y, its radius}, each from a
     * byte of the seed's hash (FNV-1a, as iOS draws it: String.hashCode leaves the high bytes of a short seed empty), so
     * that two seeds draw two pictures even when their tones are the same.
     */
    static int[] figure(final String seed, final int side)
    {
        int h = (int) 2166136261L;
        for (final byte value : seed.getBytes(java.nio.charset.StandardCharsets.UTF_8))
        {
            h ^= (value & 255);
            h *= 16777619;
        }
        return new int[]{side / 16 + side * (h & 255) / 1024, side / 4 + side * ((h >>> 8) & 255) / 512,
                         side / 4 + side * ((h >>> 16) & 255) / 512, side / 10 + side * ((h >>> 24) & 255) / 2048};
    }

    /** toxcore's role for moderator, user or observer; -1 for anything else (a founder is never given). */
    static int parseRole(@Nullable final String role)
    {
        if ("moderator".equals(role))
        {
            return ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_MODERATOR.value;
        }
        if ("user".equals(role))
        {
            return ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value;
        }
        if ("observer".equals(role))
        {
            return ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value;
        }
        return -1;
    }

    /**
     * A square of the seed's tone (the tones of the tiles, by key) with its figure, a band and a disc, in the ground
     * colour of the tokens: no colour of its own.
     */
    private static Bitmap drawnSquare(final Context context, final String seed, final int side)
    {
        final int[] figure = figure(seed, side);
        final Bitmap square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(square);
        canvas.drawColor(AirUi.toneColor(context, AirModel.Tone.index(seed)));
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(AirUi.color(context, R.color.kq_bg));
        paint.setStrokeWidth(figure[0]);
        canvas.drawLine(0, side, side, 0, paint);
        canvas.drawCircle(figure[1], figure[2], figure[3], paint);
        return square;
    }

    /**
     * One line of what this device holds of the group's photo: the state, the first 16 hex digits of its hash (a QA
     * line of a debug build; the app's own logs hold none, rule 33), whether the JPEG is here and its SHA-256 is the
     * hash, whether this device may change it, our role and key in the group, and the photo lines of the log, the last
     * one as stored and as shown now.
     */
    private static void logGroupPhoto(final Context context, final String groupId)
    {
        final GroupPhotoBook book = GroupPhotoBook.app();
        final GroupPhotoRules.State state = book.state(groupId);
        final byte[] jpeg = book.jpeg(groupId, state);
        final String hash = state == null ? "none" : state.hashHex().substring(0, 16);
        final boolean matches = jpeg != null && state.hashIs(GroupPhotoRules.sha256(jpeg));
        final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        final int role = groupNumber < 0 ? -1 : MainActivity.tox_group_self_get_role(groupNumber);
        final String selfKey = groupNumber < 0 ? "none" : MainActivity.tox_group_self_get_public_key(groupNumber);
        int lines = 0;
        GroupMessage last = null;
        GroupSystemLine.Stored lastStored = null;
        for (final GroupMessage m : TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId)
                                                       .tox_group_peer_pubkeyEq(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY)
                                                       .orderByIdAsc().toList())
        {
            final GroupSystemLine.Stored stored = GroupSystemLine.isLocalSystemRow(m) ? GroupSystemLine.parse(m.text)
                                                                                     : null;
            if (stored != null && (stored.kind == GroupSystemLine.Kind.PHOTO_CHANGED
                                   || stored.kind == GroupSystemLine.Kind.PHOTO_REMOVED))
            {
                lines++;
                last = m;
                lastStored = stored;
            }
        }
        final GroupSystemLine.Rendered now = last == null ? null : GroupSystemLine.renderRow(
                GroupSystemLine.words(context), last);
        HelperGeneric.logI(TAG, "qa_group_photo:state set_at=" + (state == null ? 0 : state.setAt) + " size=" + (
                state == null ? 0 : state.size) + " hash16=" + hash + " jpeg=" + (jpeg == null ? 0 : 1)
                                + " jpeg_matches=" + (matches ? 1 : 0) + " can_edit=" + (GroupPhotos.canEdit(groupId)
                                                                                         ? 1 : 0) + " role=" + role
                                + " self_key=" + selfKey + " photo_lines=" + lines + " last_kind=" + (
                                        lastStored == null ? "none" : lastStored.kind.token) + " last_stored="
                                + (lastStored == null ? "" : lastStored.shownWhenStored) + " last_now=" + (
                                        now == null ? "" : now.text));
    }
}
