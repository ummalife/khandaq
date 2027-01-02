/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.view.ViewCompat;

import com.zoffcc.applications.sorm.GroupDB;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, stage 5): the group settings, opened from the group dossier and from the menu of a
 * group in the list, drawn as GroupInfoController on iOS (design/DESIGN.md, "Groups on the phone"): your
 * name in this group and the topic, each with what it does; who can join, with the password and the
 * member limit; who can write, with whether only the founder and the moderators change the topic. The
 * founder changes the last two; everyone else reads them with "The group's founder changes this.". A
 * value with a page of its own (name, topic, password, limit) opens on this screen in place of the list,
 * with its field, what it does under it and Save; a refusal or a failure takes the place of that line, a
 * failure with its code under Details. Toasts only confirm.
 *
 * <p>Who may change what, the toxcore calls and the database writes are the old screen's: the founder
 * sets who can join, the password and the topic lock (when the native library has those calls), the
 * member limit and who can write; everyone sets their own name in the group; the topic goes to toxcore,
 * which takes it from the founder and the moderators and, while the topic is not locked, from members
 * too, never from an observer, so its row opens only where toxcore would take it. Reads and writes run
 * on a worker, never on the main thread, and nothing changes by leaving the screen: only Save, a choice
 * or the switch change a setting. The members stay in the dossier.
 *
 * <p>KHANDAQ (inbox #13, 27.11): a group's topic is its name here. Since #46 the topic, while there is one, is the
 * title the group shows in the list and at its top, so it is the name that can change; called "Topic", it read as
 * a second name. Its row, page, notes and lock say the group's name now, the row shows the title the group goes by
 * (the topic, else the name it was created with) and its field starts with it; Save still sets the topic. Khandaq
 * Community, whose name is its own whatever its topic says, keeps its topic row as it was
 * (AirGroupSettingsModel.TopicWords).
 *
 * <p>KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rules 1 to 3, 6, 7 and 35): the group's photo first, for a
 * founder or a moderator only: Choose a photo, or Change photo and Remove the photo, on while the group is connected,
 * else off with why under them (rule 2). The picture comes from the system picker and is squared by the crop of our own photo
 * (AvatarCropActivity); GroupPhotos sets or removes it on the worker, and what did not go is said under the rows.
 *
 * <p>KHANDAQ (redesign v2, W4, the kit's groupSettings): its cards, in the kit's order. The group's card (its tile,
 * name and counts, which opens its Members) with Invite; your name in the group and its name, each a label over its
 * value, in one card; Who can join and Who can write as the kit's selects (the chevron down), the password and the
 * member limit, History for new members and the topic lock as switches, in one card, what each means under it;
 * Notifications as a switch (on, or muted for good; the dossier keeps the times and the sounds); the timer of your
 * own messages; Leave the group. Every change still lands as it is made, a choice, a switch or the Save of a page of
 * one value, so the kit's Save at the foot is kit-only.
 */
public class GroupInfoActivity extends AirScreenActivity
{
    static final String TAG = "trifa.GrpInfoActy";
    /** The group's key in hexadecimal, as every caller puts it. */
    static final String EXTRA_GROUP_ID = "group_id";
    /** KHANDAQ (redesign v2, W4): opened for a result by the dossier or Members, which a Leave here closes. */
    static final int REQUEST_CODE = 0x4B52;
    /** KHANDAQ (W4): opened from the group's Members: the group's card here goes back to them. */
    static final String EXTRA_FROM_MEMBERS = "khandaq.group_info.from_members";
    /**
     * KHANDAQ (docs/NAMES.md §3.5): the group's own name for you that breaks the rules: the page of your name in the
     * group opens with it cleaned and the error of the old one under it; nothing is kept until Save.
     */
    static final String EXTRA_FIX_SELF_NAME = "khandaq.group_info.fix_self_name";

    private static final String STATE_FIELD = "air_gs_field";
    private static final String STATE_TEXT = "air_gs_text";
    /** How many lines a name or a topic wraps to in its field before the field scrolls. */
    private static final int FIELD_MAX_LINES = 4;
    private static final int PRIVACY_PUBLIC = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
    private static final int PRIVACY_PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** Who can write, in the order the choices stand (AirGroupSettingsModel.voiceChoice). */
    private static final int[] VOICE_STATES = {ToxVars.Tox_Group_Voice_State.TOX_GROUP_VOICE_STATE_ALL.value,
                                               ToxVars.Tox_Group_Voice_State.TOX_GROUP_VOICE_STATE_MODERATOR.value,
                                               ToxVars.Tox_Group_Voice_State.TOX_GROUP_VOICE_STATE_FOUNDER.value};
    private static final int[] VOICE_TITLES = {R.string.air_gs_voice_all, R.string.air_gs_voice_moderator,
                                               R.string.air_gs_voice_founder};
    private static final Object WORKER_LOCK = new Object();
    private static Handler worker = null;
    /** The square the crop writes the group's photo to, in the cache; gone once the photo is set or refused. */
    private static final String PHOTO_CROP = "group_photo_crop.jpg";
    /**
     * The page resumed last, until it is destroyed: a change of who can join reads its group at once. No
     * onPause here: leaving the screen changes nothing (AirGroupSettingsModelTest).
     */
    private static volatile WeakReference<GroupInfoActivity> lastShown = new WeakReference<>(null);

    /** A value with a page of its own, and the row of the list that opens it. */
    private enum Field
    {
        SELF_NAME(R.string.air_gs_self_name, R.id.air_gs_self_name_row),
        // KHANDAQ (inbox #13, 27.11): its title is the group's words (fieldTitle); this one is Khandaq Community's.
        TOPIC(R.string.air_gs_topic, R.id.air_gs_topic_row),
        PASSWORD(R.string.air_gs_password, R.id.air_gs_password_row),
        PEER_LIMIT(R.string.air_gs_limit, R.id.air_gs_limit_row);

        @StringRes
        final int title;
        final int row;

        Field(@StringRes final int title, final int row)
        {
            this.title = title;
            this.row = row;
        }
    }

    /** What the screen shows, read off the main thread; the screen writes its own changes into it. */
    private static final class State
    {
        /** toxcore has the group now, so its settings can change here. */
        boolean live;
        /** The native library has the founder's calls for who can join, the password and the topic lock. */
        boolean extended;
        /** Your role, -1 while toxcore does not say. */
        int selfRole = -1;
        /** Your name in this group; empty while toxcore does not say. */
        String selfName = "";
        /** The topic; empty when there is none. */
        String topic = "";
        /**
         * KHANDAQ (inbox #13, 27.11): the name the group was created with, toxcore's, else the stored one; empty while
         * neither says. A group without a topic goes by it.
         */
        String name = "";
        /** TOPIC_LOCK_ENABLED or TOPIC_LOCK_DISABLED, -1 while toxcore does not say. */
        int topicLock = -1;
        /** Who can join (AirGroupModel.privacyToShow): toxcore's or the stored state; -1 when neither says. */
        int privacy = -1;
        /** Who can write as toxcore gives it, -1 while it does not say. */
        int voice = -1;
        /**
         * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 3, rule 2): the member limit as toxcore holds it; 0 while it does
         * not know it, which is never full and shows no number (it showed 100).
         */
        int peerLimit = 0;
        /** KHANDAQ (X-3, section 1, rule 3): the group is connected: the founder's controls are on only then. */
        boolean connected;
        /**
         * KHANDAQ (GRP-05, section 6, rule 6): toxcore holds the group without its shared state yet: its privacy and
         * its limit are toxcore's defaults, not the group's; Who can join says Connecting, the limit no number.
         */
        boolean unsynced;
        /** The peers in the group now, -1 while toxcore does not say. */
        long peers = -1;
        /**
         * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 6, rule 4): the members refused our password and the group
         * takes another (section 4, rule 6): "Invalid group password." with Enter password.
         */
        boolean asksPassword;
        /** KHANDAQ (X-3, section 6): the founder's Set or None as this device set it; null when it did not. */
        @Nullable
        Boolean passwordSetHere;
        /** KHANDAQ (GRP-05, section 6): whether toxcore holds a password; null while it cannot say. */
        @Nullable
        Boolean toxPassword;
        /** KHANDAQ (GRP-10, rule 9.4): who to ask while the join by the group's ID waits; null while none waits. */
        @Nullable
        String waitingLine;
        /** KHANDAQ (task 31): we left the group: it shows nothing of our own auto-delete timer. */
        boolean left;
        /** KHANDAQ (task 31): our own auto-delete timer in the group, in seconds, 0 for off. */
        long ownPeriod;
        /** KHANDAQ (redesign v2, C06): we may set, change or remove the group's photo now (GroupPhotos.canEdit). */
        boolean photoEditable;
        /** We are a founder or a moderator of a group that is not connected: the photo's rows are off (rule 2). */
        boolean photoOff;
        /** The group's photo, for its card and its rows; null for none. */
        @Nullable
        ChatBubbleUiHelper.AvatarMeta photo;
        /**
         * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): we may hide or show the member list now
         * (GroupHiddenList.allowed).
         */
        boolean listEditable;
        /** We are a founder or a moderator of a group that is not connected: the switch is off, with why (rule 2). */
        boolean listOff;
        /** The state held says the list is hidden: the switch is on. */
        boolean listHidden;
        /**
         * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 44 and 45): how many keys are banned here, for the row Banned
         * of a founder or a moderator; 0: no row.
         */
        int bans;
        /**
         * KHANDAQ (redesign v2, W4): the group as its chat's header reads it (title, counts, members), for the card at
         * the top and Invite; null when it could not be read. Not in sameAs: the card follows it on every read.
         */
        @Nullable
        AirGroupPanel.Snapshot group;
        /** KHANDAQ (W4): the group's muted_until, for the switch Notifications (ChatMuteStore). */
        long mutedUntil;

        boolean founder()
        {
            return live && selfRole == AirGroupModel.ROLE_FOUNDER;
        }

        boolean topicOpens()
        {
            return live && AirGroupSettingsModel.canEditTopic(selfRole, topicLock);
        }

        boolean full()
        {
            return AirGroupSettingsModel.isFull(peers, peerLimit);
        }

        /** The same screen: a member coming or going changes nothing here unless the group fills up. */
        boolean sameAs(@Nullable final State other)
        {
            return other != null && live == other.live && extended == other.extended && selfRole == other.selfRole
                   && selfName.equals(other.selfName) && topic.equals(other.topic) && name.equals(other.name)
                   && topicLock == other.topicLock
                   && privacy == other.privacy && voice == other.voice && peerLimit == other.peerLimit
                   && full() == other.full() && asksPassword == other.asksPassword && connected == other.connected
                   && unsynced == other.unsynced && left == other.left && ownPeriod == other.ownPeriod
                   && photoEditable == other.photoEditable && photoOff == other.photoOff
                   && AirGroupPhoto.identity(photo).equals(AirGroupPhoto.identity(other.photo))
                   && listEditable == other.listEditable && listOff == other.listOff
                   && listHidden == other.listHidden && bans == other.bans
                   && mutedUntil == other.mutedUntil
                   && java.util.Objects.equals(passwordSetHere, other.passwordSetHere)
                   && java.util.Objects.equals(toxPassword, other.toxPassword)
                   && TextUtils.equals(waitingLine, other.waitingLine);
        }
    }

    /** How a change went: done, or failed with the code for support when the call gave one. */
    private static final class Outcome
    {
        static final Outcome DONE = new Outcome(true, null);

        final boolean done;
        @Nullable
        final String code;

        private Outcome(final boolean done, @Nullable final String code)
        {
            this.done = done;
            this.code = code;
        }

        static Outcome failed(@Nullable final String code)
        {
            return new Outcome(false, code);
        }
    }

    /** A change, run on the worker. */
    private interface Write
    {
        Outcome run();
    }

    /** One toxcore call on the group's number, with the JNI bridge's result: 0 or more when it went through. */
    private interface ToxCall
    {
        int run(long groupNum);
    }

    private interface Failure
    {
        void say(@Nullable String code);
    }

    /** What a change that went through writes into the shown state. */
    private interface Update
    {
        void apply(State s);
    }

    private interface Query<T>
    {
        T get();
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Back on the page of one value goes back to the list, once the change on its way is done. */
    private final OnBackPressedCallback fieldBack = new OnBackPressedCallback(false)
    {
        @Override
        public void handleOnBackPressed()
        {
            if (!busy)
            {
                closeField();
            }
        }
    };

    private String groupId = "";
    /** History for new members, as the kit's option row (redesign v2, C06): the question, the value, the arrow. */
    @Nullable
    private AirSettingRow historyRow;
    @Nullable
    private TextView historyNote;
    @Nullable
    private TextView historyFailure;
    /** KHANDAQ (inbox #13, 27.11): the words of the group's topic: its name, or Khandaq Community's topic. */
    private AirGroupSettingsModel.TopicWords words = AirGroupSettingsModel.GROUP_NAME_WORDS;
    private boolean destroyed = false;
    /** A change is on its way to toxcore: further taps wait for it. */
    private boolean busy = false;
    /** What the screen shows; null until the first read. */
    @Nullable
    private State shown = null;
    /** The reads asked for, so a slower earlier one never draws over a later one. */
    private int reads = 0;

    // The list.
    /** Who can join, for the founder, as the kit's option row; under it what the value shown means. */
    @Nullable
    private AirSettingRow joinRow;
    @Nullable
    private TextView joinWhat;
    /** E21: why who can join did not change, under its row. */
    @Nullable
    private TextView joinNote;
    /** Who can write, for the founder, as the kit's option row; under it what the value shown means. */
    @Nullable
    private AirSettingRow writeRow;
    @Nullable
    private TextView writeWhat;
    @Nullable
    private TextView writeNote;
    @Nullable
    private SwitchCompat lockSwitch;
    @Nullable
    private TextView lockNote;
    /** The switch is set back by the screen, not by a tap. */
    private boolean lockQuiet = false;

    // KHANDAQ (redesign v2, W4): the group's card, Invite, and the switches of the kit.
    /** The group's row at the top: its tile, its name and its counts. */
    @Nullable
    private View groupRow;
    @Nullable
    private AirTileView groupTile;
    /** What the card's tile shows, so a read that changed nothing loads nothing (AirGroupPhoto.identity). */
    @Nullable
    private String groupTileShows;
    @Nullable
    private TextView groupTitle;
    @Nullable
    private TextView groupCounts;
    /** E21: what stopped an invitation, under the card. */
    @Nullable
    private TextView inviteNote;
    @Nullable
    private SwitchCompat historySwitch;
    /** The switch is set back by the screen, not by a tap. */
    private boolean historyQuiet = false;
    /** KHANDAQ (GRP-31): Hide the member list, and why it did not change under the card. */
    @Nullable
    private SwitchCompat hiddenListSwitch;
    @Nullable
    private TextView hiddenListFailure;
    /** The switch is set back by the screen, not by a tap. */
    private boolean hiddenListQuiet = false;
    /** The member list of this group was hidden or shown here (on the main thread): the switch says it. */
    private final GroupHiddenList.Listener hiddenListChanged = changedId -> {
        if (changedId != null && changedId.equalsIgnoreCase(this.groupId) && !this.destroyed && this.open == null)
        {
            refresh(false);
        }
    };
    /** KHANDAQ (GRP-33): the entries of this group changed here (on the main thread): the row Banned says them. */
    private final GroupModeration.Listener moderationChanged = changedId -> {
        if (changedId != null && changedId.equalsIgnoreCase(this.groupId) && !this.destroyed && this.open == null)
        {
            refresh(false);
        }
    };
    @Nullable
    private AirSettingRow notificationsRow;
    @Nullable
    private TextView notificationsNote;

    // KHANDAQ (redesign v2, C06): the group's photo.
    /** What did not go of a change of the photo, under its rows. */
    @Nullable
    private TextView photoNote;
    /** A photo is on its way to GroupPhotos: further taps on its rows wait for it. */
    private boolean photoBusy = false;
    private final ActivityResultLauncher<Intent> photoPick =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::onPhotoPicked);
    private final ActivityResultLauncher<Intent> photoCrop =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), this::onPhotoCropped);
    /** The photo of this group changed here (on the main thread): its rows say it. */
    private final GroupPhotos.Listener photoChanged = changedId -> {
        if (changedId != null && changedId.equalsIgnoreCase(this.groupId) && !this.destroyed && this.open == null)
        {
            refresh(false);
        }
    };

    // The page of one value.
    @Nullable
    private Field open;
    @Nullable
    private AirStepKit.LineField field;
    @Nullable
    private TextView fieldNote;
    @Nullable
    private AirStepKit.MainBar saveBar;
    /** The line under the field says a refusal or a failure instead of what the value does. */
    private boolean noteSays = false;

    // A page of one value to open again once the group is read, after the process was gone.
    @Nullable
    private Field pendingField;
    @Nullable
    private String pendingText;
    /** KHANDAQ (docs/NAMES.md §3.5): the legacy name the page of your name opens to fix, once. */
    @Nullable
    private String fixingName;
    /** KHANDAQ (docs/NAMES.md §3.3): the check of your name in the group while its page is open. */
    @Nullable
    private OwnNameField nameCheck;

    @Override
    protected int screenTitle()
    {
        return R.string.air_group_settings;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        final String id = getIntent().getStringExtra(EXTRA_GROUP_ID);
        if (!GroupMessageListActivity.is_valid_group_id(id))
        {
            finish();
            return;
        }
        groupId = id;
        words = AirGroupSettingsModel.topicWords(id);
        GroupPhotos.addListener(photoChanged);
        GroupHiddenList.addListener(hiddenListChanged);
        GroupModeration.addListener(moderationChanged);
        getOnBackPressedDispatcher().addCallback(this, fieldBack);
        final String legacy = getIntent().getStringExtra(EXTRA_FIX_SELF_NAME);
        if (savedInstanceState == null && legacy != null)
        {
            pendingField = Field.SELF_NAME;
            pendingText = NameRules.sanitizeIncomingName(legacy);
            fixingName = legacy;
        }
        if (savedInstanceState != null)
        {
            final String name = savedInstanceState.getString(STATE_FIELD);
            if (name != null)
            {
                try
                {
                    pendingField = Field.valueOf(name);
                    pendingText = savedInstanceState.getString(STATE_TEXT);
                }
                catch (IllegalArgumentException ignored)
                {
                    pendingField = null;
                }
            }
        }
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        lastShown = new WeakReference<>(this);
        // As the old screen did on every return: a group that dropped out of toxcore is brought back,
        // unless this device left it. A page of one value stays as it is.
        if (open == null && !groupId.isEmpty())
        {
            refresh(true);
        }
    }

    /**
     * KHANDAQ (0.2.56): who can join the group changed (MainActivity's privacy state callback, on toxcore's
     * thread, after the database has it). The page of that group reads it again: it showed the old choice until
     * the next return to it. Only a read, so a page under another screen may take it too; with a page of one
     * value open, it only updates what the list shows once that closes (show).
     */
    /** KHANDAQ (GRP-05, GRP-10): the members refused the group, or let it in: its password row is read again. */
    static void refusalChanged(final String groupIdentifier)
    {
        privacyChanged(groupIdentifier);
    }

    static void privacyChanged(final String groupIdentifier)
    {
        reloadIfShown(groupIdentifier);
    }

    /** KHANDAQ (GRP-05): the founder changed the password; the settings of the group say Set or None again. */
    static void passwordChanged(final String groupIdentifier)
    {
        reloadIfShown(groupIdentifier);
    }

    private static void reloadIfShown(final String groupIdentifier)
    {
        final GroupInfoActivity page = lastShown.get();
        if (page == null || groupIdentifier == null || !groupIdentifier.equalsIgnoreCase(page.groupId))
        {
            return;
        }
        page.main.post(() -> {
            if (!page.destroyed && !page.isFinishing())
            {
                page.refresh(false);
            }
        });
    }

    @Override
    protected void onSaveInstanceState(final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        final Field kept = open != null ? open : pendingField;
        if (kept == null)
        {
            return;
        }
        outState.putString(STATE_FIELD, kept.name());
        // A password never goes into the saved state.
        if (kept != Field.PASSWORD)
        {
            final AirStepKit.LineField line = field;
            outState.putString(STATE_TEXT, open != null && line != null ? line.text() : pendingText);
        }
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        GroupPhotos.removeListener(photoChanged);
        GroupHiddenList.removeListener(hiddenListChanged);
        GroupModeration.removeListener(moderationChanged);
        if (lastShown.get() == this)
        {
            lastShown = new WeakReference<>(null);
        }
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---- reading ----

    private static Handler worker()
    {
        synchronized (WORKER_LOCK)
        {
            if (worker == null)
            {
                final HandlerThread thread = new HandlerThread("air-group-settings", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            return worker;
        }
    }

    /** Reads the group on the worker and shows it; {@code ensure} brings it back into toxcore first. */
    private void refresh(final boolean ensure)
    {
        final String id = groupId;
        final int read = ++reads;
        worker().post(() -> {
            final State state = read(id, ensure);
            state.waitingLine = AirGroupPasswordPrompt.waitingLine(this, id);
            main.post(() -> show(state, read));
        });
    }

    /** toxcore and the database, so never on the main thread. */
    private static State read(final String groupId, final boolean ensure)
    {
        final State s = new State();
        final Long found = ask("group", () -> ensure ? HelperGroup.ensure_group_in_tox(groupId)
                                                      : HelperGroup.tox_group_by_groupid__wrapper(groupId));
        final long num = found == null ? -1 : found;
        s.live = num >= 0;
        s.left = Boolean.TRUE.equals(ask("left", () -> HelperGroup.is_group_we_left(groupId)));
        final Long own = ask("auto-delete", () -> AutoDeleteGroup.ownPeriod(groupId));
        s.ownPeriod = own == null ? 0L : own;
        s.extended = Boolean.TRUE.equals(ask("extended", HelperGroup::is_tox_group_extended_state_jni_supported));
        String topic = null;
        String groupName = null;
        int toxPrivacy = AirGroupModel.PRIVACY_UNKNOWN;
        boolean connected = false;
        if (s.live)
        {
            final Integer role = ask("role", () -> MainActivity.tox_group_self_get_role(num));
            s.selfRole = role != null && AirGroupModel.isKnownRole(role) ? role : -1;
            final String name = ask("name", () -> MainActivity.tox_group_self_get_name(num));
            s.selfName = isKnown(name) ? name : "";
            topic = ask("topic", () -> MainActivity.tox_group_get_topic(num));
            groupName = ask("group name", () -> MainActivity.tox_group_get_name(num));
            if (s.extended)
            {
                final Integer lock = ask("lock", () -> HelperGroup.tox_group_get_topic_lock__wrapper(num));
                s.topicLock = lock != null && isLock(lock) ? lock : -1;
            }
            final Integer privacy = ask("privacy", () -> MainActivity.tox_group_get_privacy_state(num));
            toxPrivacy = privacy != null ? privacy : AirGroupModel.PRIVACY_UNKNOWN;
            final Integer connection = ask("connected", () -> MainActivity.tox_group_is_connected(num));
            connected = connection != null
                        && connection == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            final Integer voice = ask("voice", () -> MainActivity.tox_group_get_voice_state(num));
            s.voice = voice != null && AirGroupSettingsModel.voiceChoice(voice) >= 0 ? voice : -1;
            // KHANDAQ (GRP-05, section 6, rule 6): before the group synced here toxcore holds its defaults.
            s.unsynced = !Boolean.TRUE.equals(ask("synced", () -> HelperGroup.group_synced(num)));
            final Integer limit = ask("limit", () -> MainActivity.tox_group_get_peer_limit(num));
            s.peerLimit = !s.unsynced && limit != null && limit > 0 ? limit : 0;
            final Long peers = ask("peers", () -> MainActivity.tox_group_peer_count(num));
            s.peers = peers != null && peers >= 0 ? peers : -1;
            // KHANDAQ (GRP-05, section 6): Set or None to everyone, as toxcore holds the password.
            s.toxPassword = AirGroupSettingsModel.passwordHeld(
                    ask("password", () -> MainActivity.tox_group_get_password_size(num)));
        }
        s.passwordSetHere = ask("set here", () -> GroupPasswordJoin.setHere(groupId));
        s.asksPassword = Boolean.TRUE.equals(
                ask("refused", () -> GroupRefusals.offersPasswordEntry(HelperGroup.REFUSALS_CORE, groupId)));
        // What toxcore does not give, the profile stored: the topic and who can join.
        final GroupDB row = ask("stored", () -> stored(groupId));
        if (!isKnown(topic) && row != null)
        {
            topic = row.topic;
        }
        // KHANDAQ (docs/NAMES.md §8): the topic and the name are shown display-safe.
        s.topic = isKnown(topic) ? NameRules.sanitizeDisplayText(topic) : "";
        // KHANDAQ (inbox #13, 27.11): and the group's name, as the list falls back to it (get_effective_group_title): a
        // group joined by its ID keeps the invitation's name while toxcore does not know one yet.
        if ((!isKnown(groupName) || groupName.isEmpty()) && row != null)
        {
            groupName = row.name;
        }
        if (isKnown(groupName))
        {
            groupName = NameRules.sanitizeDisplayText(groupName);
        }
        s.name = isKnown(groupName) ? groupName : "";
        s.connected = connected;
        // KHANDAQ (0.2.56): as the dossier says it; toxcore's state of a group it has not synced is not the group's.
        s.privacy = AirGroupModel.privacyToShow(toxPrivacy, connected,
                                                row != null ? row.privacy_state : AirGroupModel.PRIVACY_UNKNOWN,
                                                s.unsynced);
        // KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rules 1 to 3): the photo's rows, with the photo it has; on
        // for a founder or a moderator of a connected group, off for one of a group that is not connected, none for
        // anyone else and for Khandaq Community.
        final GroupPhotos.Result photoRights = ask("photo rights", () -> GroupPhotos.get().allowed(groupId));
        s.photoEditable = photoRights == GroupPhotos.Result.DONE;
        s.photoOff = photoRights == GroupPhotos.Result.NOT_CONNECTED && GroupPhotoRules.isManager(s.selfRole);
        // KHANDAQ (redesign v2, W4): for the group's card too, whoever looks.
        s.photo = ask("photo", () -> GroupPhotos.photo(groupId));
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rules 1 to 3 and 25): the switch, for a founder or a moderator of
        // a group that is not Khandaq Community; off for one of a group that is not connected.
        final GroupHiddenList.Result listRights = ask("list rights", () -> GroupHiddenList.allowed(groupId));
        s.listEditable = listRights == GroupHiddenList.Result.DONE;
        s.listOff = listRights == GroupHiddenList.Result.NOT_CONNECTED;
        s.listHidden = Boolean.TRUE.equals(ask("list", () -> GroupHiddenList.isHidden(groupId)));
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 44 and 45): the row Banned, for a manager while one is.
        final Integer bans = ask("bans", () -> GroupModerationRules.banListRow(s.selfRole,
                                                                              GroupModeration.bans(groupId).size()));
        s.bans = bans == null ? 0 : bans;
        s.group = ask("snapshot", () -> AirGroupPanel.read(groupId));
        final Long muted = ask("muted", () -> ChatMuteStore.read(ChatMuteStore.Kind.GROUP, groupId));
        s.mutedUntil = muted == null ? 0L : muted;
        return s;
    }

    @Nullable
    private static GroupDB stored(final String groupId)
    {
        final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB()
                                                       .group_identifierEq(groupId.toLowerCase(Locale.ROOT))
                                                       .toList();
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    /** One read; null when it threw (an older native library, no profile open yet). */
    @Nullable
    private static <T> T ask(final String what, final Query<T> query)
    {
        try
        {
            return query.get();
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:" + what + ":EE:" + e.getMessage());
            return null;
        }
    }

    /** The JNI bridge gives null without toxcore and "-1" for a text it could not read. */
    private static boolean isKnown(@Nullable final String text)
    {
        return text != null && !"-1".equals(text);
    }

    private static boolean isLock(final int lock)
    {
        return lock == AirGroupSettingsModel.TOPIC_LOCK_ENABLED || lock == AirGroupSettingsModel.TOPIC_LOCK_DISABLED;
    }

    // ---- the list ----

    private void show(final State s, final int read)
    {
        if (destroyed || isFinishing() || read != reads)
        {
            return;
        }
        final boolean changed = !s.sameAs(shown);
        shown = s;
        if (open != null)
        {
            // The list is drawn again when the page of one value closes.
            return;
        }
        if (changed || column.getChildCount() == 0)
        {
            build(s);
        }
        // KHANDAQ (W4): the card's counts and tile follow every read, the list rebuilt or not.
        showGroupCard(s);
        final Field pending = pendingField;
        if (pending != null)
        {
            final String text = pendingText;
            pendingField = null;
            pendingText = null;
            if (opens(s, pending))
            {
                openField(pending, text);
                showFixingError();
            }
        }
    }

    /** Whether the row of {@code f} opens its page: the rights of the old screen, as toxcore checks them. */
    private static boolean opens(final State s, final Field f)
    {
        switch (f)
        {
            case SELF_NAME:
                return s.live;
            case TOPIC:
                return s.topicOpens();
            case PASSWORD:
                return s.founder() && s.extended && s.connected;
            default:
                // KHANDAQ (X-3, section 1, rule 3): toxcore takes no change while the group is disconnected here.
                return s.founder() && s.connected;
        }
    }

    private void build(final State s)
    {
        column.removeAllViews();
        joinRow = null;
        joinWhat = null;
        joinNote = null;
        writeRow = null;
        writeWhat = null;
        writeNote = null;
        lockSwitch = null;
        lockNote = null;
        historyRow = null;
        historyNote = null;
        historyFailure = null;
        historySwitch = null;
        hiddenListSwitch = null;
        hiddenListFailure = null;
        photoNote = null;
        groupRow = null;
        groupTile = null;
        groupTileShows = null;
        groupTitle = null;
        groupCounts = null;
        inviteNote = null;
        notificationsRow = null;
        notificationsNote = null;

        if (!s.live)
        {
            AirScreenKit.addSection(column, null, null, AirScreenKit.body(this, getString(R.string.air_gs_not_here)));
        }
        buildGroupCard(s);
        buildPhoto(s);
        buildNames(s);
        // KHANDAQ (redesign v2, W4): the kit's one card of options, in its order; what each means under it.
        final Card options = new Card();
        buildJoin(s, options);
        buildWrite(s, options);
        buildPasswordAndLimit(s, options);
        buildHistory(s, options);
        buildHiddenList(s, options);
        buildTopicLock(s, options);
        buildBans(s, options);
        options.addTo(this, column);
        buildNotifications(s);
        buildAutoDelete(s);
        buildLeave(s);
    }

    /** KHANDAQ (redesign v2, W4): the rows of one of the kit's cards, and what stands under it, in order. */
    private static final class Card
    {
        final java.util.List<View> rows = new java.util.ArrayList<>();
        final java.util.List<View> under = new java.util.ArrayList<>();

        void row(@Nullable final View row)
        {
            if (row != null)
            {
                rows.add(row);
            }
        }

        void under(@Nullable final View line)
        {
            if (line != null)
            {
                under.add(line);
            }
        }

        void addTo(final android.content.Context context, final LinearLayout column)
        {
            if (rows.isEmpty() && under.isEmpty())
            {
                return;
            }
            final java.util.List<View> parts = new java.util.ArrayList<>();
            if (!rows.isEmpty())
            {
                parts.add(AirScreenKit.plateOf(context, rows.toArray(new View[0])));
            }
            parts.addAll(under);
            AirScreenKit.addSection(column, null, null, parts.toArray(new View[0]));
        }
    }

    /**
     * KHANDAQ (redesign v2, W4): the kit's first card: the group, its tile, its name and the counts under it, which
     * opens its Members (back to them when they opened this screen); and Invite while we are in the group. What stopped
     * an invitation stands under the card (E21).
     */
    private void buildGroupCard(final State s)
    {
        final android.content.res.Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setId(R.id.air_gs_group_row);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        row.setPaddingRelative(side, vertical, side, vertical);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_settings_row));
        final AirTileView tile = new AirTileView(this);
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        row.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));
        final LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView title = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_BodyMedium, R.color.kq_ink);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title, AirScreenKit.matchWidth());
        final TextView counts = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
        counts.setFontFeatureSettings("tnum");
        final LinearLayout.LayoutParams countsParams = AirScreenKit.matchWidth();
        countsParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        texts.addView(counts, countsParams);
        final LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT,
                                                                                    1f);
        textsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        row.addView(texts, textsParams);
        row.addView(AirScreenKit.rowChevron(this));
        row.setOnClickListener(v -> openMembers());
        AirUi.markAsButton(row);
        groupRow = row;
        groupTile = tile;
        groupTitle = title;
        groupCounts = counts;

        AirSettingRow invite = null;
        if (!s.left)
        {
            invite = new AirSettingRow(this, getString(R.string.air_group_invite), true).icon(R.drawable.kq_ic_user_plus);
            invite.setId(R.id.air_gs_invite_row);
            invite.setOnClickListener(v -> invite());
        }
        inviteNote = AirScreenKit.note(this, "");
        inviteNote.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, row, invite), inviteNote);
        showGroupCard(s);
    }

    /** The card's tile, name and counts as the last read has them (W4), the line as the chat's header says it. */
    private void showGroupCard(final State s)
    {
        final AirGroupPanel.Snapshot group = s.group;
        if (groupRow == null || groupTile == null || groupTitle == null || groupCounts == null || group == null)
        {
            return;
        }
        if (!TextUtils.equals(groupTitle.getText(), group.title))
        {
            groupTitle.setText(group.title);
        }
        final CharSequence line = AirGroupPanel.liveHeaderLine(this, group);
        if (!TextUtils.equals(groupCounts.getText(), line))
        {
            groupCounts.setText(line);
        }
        groupRow.setContentDescription(NameRules.isolate(group.title) + SpokenJoin.of(this).parts + line);
        final String shows = group.title + "\n" + AirGroupPhoto.identity(s.photo);
        if (!shows.equals(groupTileShows))
        {
            groupTileShows = shows;
            AirGroupPhoto.showOnTile(this, groupTile, groupId, group.title, s.photo);
        }
    }

    /** KHANDAQ (W4): the group's Members; when they opened this screen, back to them. */
    private void openMembers()
    {
        if (getIntent().getBooleanExtra(EXTRA_FROM_MEMBERS, false))
        {
            finish();
            return;
        }
        AirGroupDossierActivity.openMembers(this, groupId, true);
    }

    /** KHANDAQ (W4): Invite, as on Members (GroupInvite). */
    private void invite()
    {
        final State s = shown;
        if (s == null || s.group == null)
        {
            return;
        }
        endLine(inviteNote);
        GroupInvite.start(this, groupId, s.group.members, worker(), main, () -> !destroyed && !isFinishing(),
                          this::sayAtInvite);
    }

    /** E21: what stopped an invitation, under the card: a rule in the second ink, a failure in red. */
    private void sayAtInvite(final CharSequence text, final boolean failed)
    {
        final TextView note = inviteNote;
        if (note == null || destroyed || TextUtils.isEmpty(text))
        {
            return;
        }
        AirUi.sayOnLine(note, text, failed);
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, @Nullable final Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        // KHANDAQ (W4): this device left the group from the Members this screen opened.
        if (requestCode == AirGroupDossierActivity.REQUEST_CODE && resultCode == RESULT_OK && data != null
            && AirGroupDossierActivity.ACTION_LEFT.equals(data.getStringExtra(AirGroupDossierActivity.EXTRA_ACTION)))
        {
            finishLeft();
            return;
        }
        GroupInvite.picked(requestCode, resultCode, data, groupId, worker(), main, this::sayAtInvite,
                           () -> refresh(false));
    }

    /**
     * KHANDAQ (redesign v2, W4): Notifications as the kit's switch: on, or muted for good (ChatMuteStore, which keeps
     * the push copy and the wake sets); a mute for a time shows off, until when on the row's second line. Under it what
     * a mute means, as on the dossier, whose row keeps the times and the sounds. None in a group we left (GRP-19, rules
     * 2 and 7).
     */
    private void buildNotifications(final State s)
    {
        if (s.left)
        {
            return;
        }
        final AirSettingRow row = new AirSettingRow(this, getString(R.string.air_dossier_notifications_title), false);
        row.setId(R.id.air_gs_notifications_row);
        row.withSwitch(!ChatMute.isMutedNow(s.mutedUntil), (button, checked) -> setNotifications(checked));
        notificationsRow = row;
        notificationsNote = AirScreenKit.note(this, "");
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, row), notificationsNote);
        showNotifications(s.mutedUntil);
    }

    /** The second line of Notifications while a mute for a time holds, and what a mute means under it. */
    private void showNotifications(final long mutedUntil)
    {
        if (notificationsRow == null || notificationsNote == null)
        {
            return;
        }
        final long now = ChatMute.nowSec();
        final boolean muted = ChatMute.isMuted(mutedUntil, now);
        notificationsRow.detail(muted && !ChatMute.isForever(mutedUntil)
                                ? ChatMuteMenu.stateText(this, mutedUntil, ChatSound.DEFAULT, now) : null);
        notificationsNote.setText(getString(muted ? R.string.air_group_muted_note : R.string.air_group_unmuted_note));
    }

    private void setNotifications(final boolean on)
    {
        final long mutedUntil = on ? 0L : ChatMute.FOREVER;
        final String id = groupId;
        ChatMuteStore.setAsync(ChatMuteStore.Kind.GROUP, id, mutedUntil, () -> main.post(() -> {
            if (destroyed || isFinishing())
            {
                return;
            }
            final State now = shown;
            if (now != null)
            {
                now.mutedUntil = mutedUntil;
            }
            showNotifications(mutedUntil);
        }));
    }

    /**
     * KHANDAQ (redesign v2, W4): Leave the group at the foot, as the kit's, with what leaving means under it; the
     * question is the dossier's (GroupListHolder.ask_leave). Once left, the screens of the group close down to the list
     * (AirGroupDossierActivity.ACTION_LEFT). None once we left (the dossier offers Delete then).
     */
    private void buildLeave(final State s)
    {
        if (GroupLeaveSteps.dossierEnd(GroupLeaveSteps.State.listed(s.left)) != GroupLeaveSteps.DossierEnd.LEAVE)
        {
            return;
        }
        final TextView leave = AirScreenKit.button(this, getString(R.string.air_group_leave), false);
        leave.setId(R.id.air_gs_leave);
        leave.setTextColor(AirUi.color(this, R.color.kq_danger));
        leave.setMaxLines(3);
        leave.setOnClickListener(v -> askLeave());
        AirScreenKit.addSection(column, null, getString(R.string.air_group_leave_note), leave);
    }

    private void askLeave()
    {
        final State s = shown;
        if (s == null || busy)
        {
            return;
        }
        final String title = s.group != null ? s.group.title
                                             : AirGroupSettingsModel.topicRowValue(words, s.topic, s.name, groupId, "");
        GroupListHolder.ask_leave(this, groupId, title, s.privacy == PRIVACY_PRIVATE, () -> {
            AirRepository.requestRefresh();
            finishLeft();
        });
    }

    /** This device left the group: the screens under this one hear it, the conversation closes too. */
    private void finishLeft()
    {
        setResult(RESULT_OK, new Intent().putExtra(AirGroupDossierActivity.EXTRA_ACTION, AirGroupDossierActivity.ACTION_LEFT)
                                         .putExtra(EXTRA_GROUP_ID, groupId));
        finish();
    }

    /**
     * KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rules 2 and 35): the group's photo, for a founder or a moderator
     * only: Choose a photo when it has none, else Change photo and Remove the photo; under them what did not go. While
     * the group is not connected the rows are there but off, and the line under them says why.
     */
    private void buildPhoto(final State s)
    {
        if (!s.photoEditable && !s.photoOff)
        {
            return;
        }
        final boolean on = s.photoEditable;
        final boolean has = s.photo != null && s.photo.loadable;
        final String chooseTitle = getString(has ? R.string.air_you_change_photo : R.string.air_you_photo_choose);
        final AirSettingRow choose = new AirSettingRow(this, chooseTitle, on)
                .icon(has ? R.drawable.kq_ic_image : R.drawable.kq_ic_image_plus);
        if (on)
        {
            choose.setOnClickListener(v -> pickPhoto());
        }
        else
        {
            offRow(choose, chooseTitle);
        }
        AirSettingRow remove = null;
        if (has)
        {
            final String removeTitle = getString(R.string.air_you_photo_remove);
            remove = new AirSettingRow(this, removeTitle, false).icon(R.drawable.kq_ic_image_minus).danger();
            if (on)
            {
                remove.setOnClickListener(v -> removePhoto());
            }
            else
            {
                offRow(remove, removeTitle);
            }
        }
        photoNote = AirScreenKit.note(this, on ? "" : getString(R.string.air_group_photo_offline));
        photoNote.setVisibility(on ? View.GONE : View.VISIBLE);
        // KHANDAQ (redesign v2, C06): no heading over it, as the kit's group settings have none.
        AirScreenKit.addSection(column, null, null,
                                remove == null ? AirScreenKit.plateOf(this, choose)
                                               : AirScreenKit.plateOf(this, choose, remove),
                                photoNote);
    }

    /** A row of the photo that is off while the group is not connected: dimmed, and read as words only. */
    private static void offRow(final AirSettingRow row, final CharSequence title)
    {
        staticRow(row, title, null);
        row.setAlpha(AirChatPanel.DISABLED_ALPHA);
    }

    /** The system picker, images only, as for our own photo; its return does not lock the app. */
    private void pickPhoto()
    {
        if (photoBusy)
        {
            return;
        }
        endLine(photoNote);
        try
        {
            AppLockHelper.suppressNextLock();
            photoPick.launch(ProfileContentFragment.avatar_picker_intent());
        }
        catch (android.content.ActivityNotFoundException e)
        {
            Log.i(TAG, "photo:pick:EE:" + e.getMessage());
            sayPhoto(R.string.air_group_setting_not_saved);
        }
    }

    private void onPhotoPicked(final ActivityResult result)
    {
        final Intent data = result.getData();
        final Uri picked = result.getResultCode() == RESULT_OK && data != null ? data.getData() : null;
        if (picked == null || destroyed)
        {
            return;
        }
        if (!ProfileContentFragment.picked_avatar_is_image(this, picked))
        {
            sayPhoto(R.string.air_group_photo_unusable);
            return;
        }
        final File crop = new File(getCacheDir(), PHOTO_CROP);
        //noinspection ResultOfMethodCallIgnored
        crop.delete();
        try
        {
            photoCrop.launch(ProfileContentFragment.avatar_crop_intent(this, picked, Uri.fromFile(crop)));
        }
        catch (Exception e)
        {
            Log.i(TAG, "photo:crop:EE:" + e.getMessage());
            sayPhoto(R.string.air_group_setting_not_saved);
        }
    }

    /** The square of the crop, read from the file this screen named, set on the worker. */
    private void onPhotoCropped(final ActivityResult result)
    {
        final File crop = new File(getCacheDir(), PHOTO_CROP);
        if (result.getResultCode() != RESULT_OK || destroyed)
        {
            //noinspection ResultOfMethodCallIgnored
            crop.delete();
            if (result.getResultCode() == com.yalantis.ucrop.UCrop.RESULT_ERROR && !destroyed)
            {
                Log.i(TAG, "photo:crop failed");
                sayPhoto(R.string.air_group_photo_unusable);
            }
            return;
        }
        final String id = groupId;
        changePhoto(() -> {
            try
            {
                final Bitmap square = BitmapFactory.decodeFile(crop.getAbsolutePath());
                if (square == null)
                {
                    return GroupPhotos.Result.UNUSABLE;
                }
                try
                {
                    return GroupPhotos.set(id, square);
                }
                finally
                {
                    square.recycle();
                }
            }
            finally
            {
                //noinspection ResultOfMethodCallIgnored
                crop.delete();
            }
        });
    }

    private void removePhoto()
    {
        if (photoBusy)
        {
            return;
        }
        endLine(photoNote);
        final String id = groupId;
        changePhoto(() -> GroupPhotos.remove(id));
    }

    /** One change of the photo on the worker; DONE reads the group again, anything else is said under the rows. */
    private void changePhoto(final Query<GroupPhotos.Result> change)
    {
        photoBusy = true;
        final String id = groupId;
        worker().post(() -> {
            GroupPhotos.Result outcome;
            try
            {
                outcome = change.get();
            }
            catch (Throwable e)
            {
                Log.i(TAG, "photo:change:EE:" + e.getClass().getSimpleName());
                outcome = GroupPhotos.Result.FAILED;
            }
            final GroupPhotos.Result result = outcome == null ? GroupPhotos.Result.FAILED : outcome;
            final int role = result == GroupPhotos.Result.NOT_ALLOWED ? selfRole(id) : -1;
            main.post(() -> {
                photoBusy = false;
                if (destroyed || isFinishing())
                {
                    return;
                }
                final int words = AirGroupPhoto.failure(result, role);
                if (words == 0)
                {
                    refresh(false);
                }
                else
                {
                    sayPhoto(words);
                }
            });
        });
    }

    /** Our role in the group as toxcore gives it now, -1 when it does not say; on the worker. */
    private static int selfRole(final String groupId)
    {
        final Long found = ask("group", () -> HelperGroup.tox_group_by_groupid__wrapper(groupId));
        if (found == null || found < 0)
        {
            return -1;
        }
        final Integer role = ask("role", () -> MainActivity.tox_group_self_get_role(found));
        return role == null ? -1 : role;
    }

    private void sayPhoto(@StringRes final int words)
    {
        if (photoNote != null)
        {
            AirUi.sayOnLine(photoNote, getString(words), true);
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md sections 2, 5.2 and 9): Auto-delete my messages, after History for new
     * members: our own timer, for the messages we send here from now on, for every member who may write (no observer),
     * never Khandaq Community or a group we left. Nothing goes to the group for it, so it changes while the group is
     * disconnected too; the service line stands on this device only.
     */
    private void buildAutoDelete(final State s)
    {
        if (!AutoDeleteGroup.offers(groupId, s.selfRole, s.left))
        {
            return;
        }
        final String title = getString(R.string.air_autodelete_title_own);
        final AirSettingRow row = new AirSettingRow(this, title, true);
        row.setId(R.id.air_gs_autodelete_row);
        row.setValue(AutoDeleteWords.name(this, s.ownPeriod));
        final String id = groupId;
        row.setOnClickListener(v -> AutoDeleteWords.choose(
                this, title, getString(R.string.air_autodelete_note_own) + "\n"
                             + getString(R.string.air_autodelete_note_old), s.ownPeriod,
                period -> worker().post(() -> {
                    try
                    {
                        AutoDeleteGroup.setOwn(id, period, false);
                    }
                    catch (AutoDeleteBook.NotRead e)
                    {
                        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): our own timer did not read, read again now.
                        main.post(() -> toast(R.string.add_friend_failed_not_ready));
                    }
                    main.post(() -> refresh(false));
                })));
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, row));
    }

    /**
     * KHANDAQ (inbox #137): History for new members, the founder's alone and never for Khandaq Community
     * (docs/DESIGN-history-new-members.md, section 1). KHANDAQ (redesign v2, W4): the kit's switch, on for Visible;
     * the note under the card is the one of the value shown.
     */
    private void buildHistory(final State s, final Card card)
    {
        if (!NewMemberHistorySetting.offered(groupId, s.founder()))
        {
            return;
        }
        final boolean visible = NewMemberHistorySetting.isVisible(this, groupId);
        final AirSettingRow row = new AirSettingRow(this, getString(R.string.air_gs_history_title), false);
        row.setId(R.id.air_gs_history_row);
        historySwitch = row.withSwitch(visible, (button, checked) -> setHistory(checked));
        historyRow = row;
        historyNote = AirScreenKit.note(this, "");
        historyNote.setId(R.id.air_gs_history_note);
        historyFailure = failureLine();
        card.row(row);
        card.under(historyNote);
        card.under(historyFailure);
        showHistory(visible);
    }

    private void showHistory(final boolean visible)
    {
        final AirSettingRow row = historyRow;
        final State s = shown;
        if (row == null || historyNote == null)
        {
            return;
        }
        final String note;
        if (visible)
        {
            note = AirUi.localDigits(this, getString(R.string.air_gs_history_visible_note,
                                                     NewMemberHistory.MOST_ROWS,
                                                     (int) (NewMemberHistory.WINDOW_SECONDS / 86_400L)));
        }
        else if (s != null && s.privacy == PRIVACY_PUBLIC)
        {
            note = getString(R.string.air_gs_history_hidden_note_public);
        }
        else
        {
            note = getString(R.string.air_gs_history_hidden_note_private);
        }
        historyNote.setText(note);
    }

    private void setHistory(final boolean visible)
    {
        if (historyQuiet)
        {
            return;
        }
        if (busy || shown == null)
        {
            setHistoryQuietly(!visible);
            return;
        }
        final String id = groupId;
        final android.content.Context app = getApplicationContext();
        change(() -> NewMemberHistorySetting.choose(app, id, visible) ? Outcome.DONE : Outcome.failed(null), () -> {
            showHistory(visible);
            endLine(historyFailure);
            toast(R.string.air_gs_saved);
        }, code -> {
            // The switch goes back to what the group keeps.
            setHistoryQuietly(!visible);
            sayFailure(historyFailure, code);
        });
    }

    private void setHistoryQuietly(final boolean visible)
    {
        final SwitchCompat view = historySwitch;
        if (view == null)
        {
            return;
        }
        historyQuiet = true;
        view.setChecked(visible);
        historyQuiet = false;
    }

    /**
     * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 25): Hide the member list, to the founder and the moderators and
     * never for Khandaq Community, on while the state held says hidden, with what it does and does not do under the
     * card; off, with why, while the group is not connected (rule 2).
     */
    private void buildHiddenList(final State s, final Card card)
    {
        if (!s.listEditable && !s.listOff)
        {
            return;
        }
        final String title = getString(R.string.air_hidden_list_switch);
        final AirSettingRow row = new AirSettingRow(this, title, false);
        hiddenListSwitch = row.withSwitch(s.listHidden, (button, checked) -> setHiddenList(checked));
        if (!s.listEditable)
        {
            offRow(row, title);
        }
        card.row(row);
        card.under(AirScreenKit.note(this, getString(R.string.air_hidden_list_note)));
        if (!s.listEditable)
        {
            card.under(AirScreenKit.note(this, getString(R.string.air_hidden_list_offline)));
        }
        hiddenListFailure = failureLine();
        card.under(hiddenListFailure);
    }

    private void setHiddenList(final boolean hidden)
    {
        if (hiddenListQuiet)
        {
            return;
        }
        if (busy || shown == null || !shown.listEditable)
        {
            setHiddenListQuietly(!hidden);
            return;
        }
        final String id = groupId;
        change(() -> GroupHiddenList.set(id, hidden) == GroupHiddenList.Result.DONE ? Outcome.DONE
                                                                                   : Outcome.failed(null), () -> {
            endLine(hiddenListFailure);
            toast(R.string.air_gs_saved);
        }, code -> {
            // The switch goes back to what the group keeps.
            setHiddenListQuietly(!hidden);
            sayFailure(hiddenListFailure, code);
        });
    }

    private void setHiddenListQuietly(final boolean hidden)
    {
        final SwitchCompat view = hiddenListSwitch;
        if (view == null)
        {
            return;
        }
        hiddenListQuiet = true;
        view.setChecked(hidden);
        hiddenListQuiet = false;
    }

    /** Your name in this group, then the topic, each with what it does. */
    private void buildNames(final State s)
    {
        // Under the title, not at the trailing side: a name of 128 bytes or a topic of 512 wraps there.
        final String nameTitle = getString(R.string.air_gs_self_name);
        // KHANDAQ (docs/NAMES.md §7): your name shown through the same display path as any other, cleaned; its
        // page edits it as it is.
        final String shownName = NameRules.sanitizeIncomingName(s.selfName);
        // KHANDAQ (redesign v2, W4): the kit's .km-edit: the label over the value, both rows on one card.
        final AirSettingRow name = new AirSettingRow(this, nameTitle, s.live).labelOver(shownName);
        name.setId(R.id.air_gs_self_name_row);
        if (s.live)
        {
            name.setOnClickListener(v -> openField(Field.SELF_NAME, null));
        }
        else
        {
            staticRow(name, nameTitle, shownName);
        }

        // KHANDAQ (inbox #13, 27.11): a group's row is its name, with the title it goes by now, never "No topic".
        final String topicTitle = getString(words.title);
        final String topicValue = AirGroupSettingsModel.topicRowValue(words, s.topic, s.name, groupId,
                                                                      getString(R.string.air_gs_topic_none));
        final boolean topicOpens = s.topicOpens();
        final AirSettingRow topic = new AirSettingRow(this, topicTitle, topicOpens).labelOver(topicValue);
        topic.setId(R.id.air_gs_topic_row);
        if (topicOpens)
        {
            topic.setOnClickListener(v -> openField(Field.TOPIC, null));
        }
        else
        {
            staticRow(topic, topicTitle, topicValue);
        }
        final int note = AirGroupSettingsModel.topicNote(words, !s.live || topicOpens, s.topicLock);
        // What each does, under the card: your name, then the group's.
        AirScreenKit.addSection(column, null, getString(R.string.air_gs_self_name_note) + " " + getString(note),
                                AirScreenKit.plateOf(this, name, topic));
    }

    /**
     * Who can join; for the founder also the password and the member limit. KHANDAQ (redesign v2, C06): the kit's
     * option row, Who can join with its value and, for the founder, the arrow that offers the two choices; under it
     * what the value shown means. No heading over it, as the kit's group settings have none.
     */
    private void buildJoin(final State s, final Card card)
    {
        final String question = getString(R.string.air_gs_join);
        if (s.unsynced)
        {
            // KHANDAQ (GRP-05, section 6, rule 6): toxcore's default is no answer: Connecting, for the founder too.
            final String connecting = getString(R.string.air_network_title_connecting);
            final AirSettingRow row = new AirSettingRow(this, question, false);
            row.setId(R.id.air_gs_join_row);
            row.setValue(connecting);
            staticRow(row, question, connecting);
            card.row(row);
        }
        else if (s.founder() && s.extended)
        {
            final String[] choices = {getString(R.string.air_group_privacy_invite_only),
                                      getString(R.string.air_group_privacy_open)};
            // KHANDAQ (redesign v2, W4): the kit's select, its chevron down.
            final AirSettingRow row = new AirSettingRow(this, question, true).dropdown();
            row.setId(R.id.air_gs_join_row);
            row.setOnClickListener(v -> {
                final State now = shown;
                final int privacy = now == null ? s.privacy : now.privacy;
                chooseOne(R.string.air_gs_join, choices,
                          privacy == PRIVACY_PRIVATE ? 0 : (privacy == PRIVACY_PUBLIC ? 1 : -1),
                          which -> setPrivacy(which == 0 ? PRIVACY_PRIVATE : PRIVACY_PUBLIC));
            });
            joinRow = row;
            joinWhat = AirScreenKit.note(this, "");
            joinNote = failureLine();
            card.row(row);
            card.under(joinWhat);
            card.under(joinNote);
            showPrivacy(s.privacy);
        }
        else
        {
            final AirSettingRow row = privacyRow(s.privacy);
            if (row != null)
            {
                card.row(row);
                card.under(AirScreenKit.note(this, getString(privacyNote(s.privacy))));
            }
        }
    }

    /**
     * KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6): the password and the member limit, to everyone, right after Who
     * can join (AirGroupSettingsModel.settingsView). A member sees the limit, no number while toxcore does not know it
     * and no row then, and while the group is full that it is; the founder's rows open their fields and are off while
     * the group is disconnected. Group password says Set or None to everyone as toxcore holds it (GRP-05,
     * tox_group_get_password_size); while toxcore cannot say, the founder's as this device set it and no row for a
     * member. A group that refused our password says "Invalid group password." with Enter password (rule 4). While a
     * join by the group's ID waits for an invitation, who to ask stands under them (section 4, rule 9.4).
     */
    private void buildPasswordAndLimit(final State s, final Card card)
    {
        final AirGroupSettingsModel.SettingsView view = AirGroupSettingsModel.settingsView(
                s.founder(), s.connected,
                AirGroupSettingsModel.passwordShown(s.toxPassword, s.founder(), s.passwordSetHere), s.peerLimit,
                s.peers, s.asksPassword);
        AirSettingRow password = null;
        AirSettingRow limit = null;
        for (final AirGroupSettingsModel.SettingsRow row : view.rows)
        {
            if (AirGroupSettingsModel.SettingsRow.PASSWORD.equals(row.row))
            {
                password = passwordRow(s, row);
            }
            else
            {
                limit = limitRow(row);
            }
        }
        String note = null;
        for (final String key : view.notes)
        {
            final String words = AirGroupSettingsModel.NOTE_PASSWORD.equals(key)
                                 ? (s.extended ? getString(R.string.air_gs_password_note) : null)
                                 : getString(R.string.air_gs_limit_full);
            if (words != null)
            {
                note = note == null ? words : note + " " + words;
            }
        }
        if (s.waitingLine != null)
        {
            note = note == null ? s.waitingLine : note + " " + s.waitingLine;
        }
        card.row(password);
        card.row(limit);
        if (note != null)
        {
            card.under(AirScreenKit.note(this, note));
        }
    }

    @Nullable
    private AirSettingRow passwordRow(final State s, final AirGroupSettingsModel.SettingsRow row)
    {
        final String title = getString(R.string.air_gs_password);
        if (row.enterPassword)
        {
            final AirSettingRow refused = new AirSettingRow(this, title, true);
            refused.setId(R.id.air_gs_password_row);
            refused.setValue(getString(R.string.air_group_join_refused_password));
            refused.setOnClickListener(v -> AirGroupPasswordPrompt.enterPassword(this, groupId));
            return refused;
        }
        final String value = AirGroupSettingsModel.SettingsRow.SET.equals(row.value)
                             ? getString(R.string.air_gs_password_set)
                             : (AirGroupSettingsModel.SettingsRow.NONE.equals(row.value)
                                ? getString(R.string.air_gs_password_none) : null);
        if (!row.opens)
        {
            // A member: Set or None as toxcore holds it; no row while toxcore cannot say, rather than one that says
            // nothing.
            if (value == null)
            {
                return null;
            }
            final AirSettingRow member = new AirSettingRow(this, title, false);
            member.setId(R.id.air_gs_password_row);
            member.setValue(value);
            staticRow(member, title, value);
            return member;
        }
        if (!s.extended)
        {
            return null;
        }
        final AirSettingRow password = new AirSettingRow(this, title, row.enabled);
        password.setId(R.id.air_gs_password_row);
        password.setValue(value);
        if (row.enabled)
        {
            password.setOnClickListener(v -> openField(Field.PASSWORD, null));
        }
        else
        {
            staticRow(password, title, value);
        }
        return password;
    }

    private AirSettingRow limitRow(final AirGroupSettingsModel.SettingsRow row)
    {
        final String title = getString(R.string.air_gs_limit);
        final AirSettingRow limit = new AirSettingRow(this, title, row.enabled);
        limit.setId(R.id.air_gs_limit_row);
        final String value = row.limit == null ? null : AppDigits.integerFormat(AirUi.locale(this)).format(row.limit);
        limit.setValue(value);
        if (row.enabled)
        {
            limit.setOnClickListener(v -> openField(Field.PEER_LIMIT, null));
        }
        else
        {
            staticRow(limit, title, value);
        }
        return limit;
    }

    /**
     * Who can write; for the founder also whether only the founder and the moderators change the topic. KHANDAQ
     * (redesign v2, C06): the kit's option row, as Who can join.
     */
    private void buildWrite(final State s, final Card card)
    {
        final String question = getString(R.string.air_gs_write);
        if (!s.founder())
        {
            final AirSettingRow row = voiceRow(s.voice);
            if (row != null)
            {
                final int choice = AirGroupSettingsModel.voiceChoice(s.voice);
                final String founderOnly = getString(R.string.air_gs_founder_only);
                card.row(row);
                card.under(AirScreenKit.note(this, choice == 0 ? getString(R.string.air_gs_voice_all_note) + " "
                                                                 + founderOnly : founderOnly));
            }
            return;
        }
        final String[] choices = new String[VOICE_STATES.length];
        for (int i = 0; i < choices.length; i++)
        {
            choices[i] = getString(VOICE_TITLES[i]);
        }
        // KHANDAQ (redesign v2, W4): the kit's select, its chevron down.
        final AirSettingRow row = new AirSettingRow(this, question, true).dropdown();
        row.setId(R.id.air_gs_voice_row);
        row.setOnClickListener(v -> {
            final State now = shown;
            chooseOne(R.string.air_gs_write, choices,
                      AirGroupSettingsModel.voiceChoice(now == null ? s.voice : now.voice),
                      which -> setVoice(VOICE_STATES[which]));
        });
        writeRow = row;
        writeWhat = AirScreenKit.note(this, "");
        writeNote = failureLine();
        card.row(row);
        card.under(writeWhat);
        card.under(writeNote);
        showVoice(s.voice);
    }

    /**
     * For the founder: whether only the founder and the moderators change the group's name, a switch; the old screen
     * showed it only while toxcore answered for the lock. KHANDAQ (W4): the last of the card of options.
     */
    private void buildTopicLock(final State s, final Card card)
    {
        if (!s.founder() || !s.extended || !isLock(s.topicLock))
        {
            return;
        }
        final AirSettingRow lock = new AirSettingRow(this, getString(words.lock), false);
        lock.setId(R.id.air_gs_topic_lock_row);
        lockSwitch = lock.withSwitch(s.topicLock == AirGroupSettingsModel.TOPIC_LOCK_ENABLED,
                                     (button, checked) -> setTopicLock(checked));
        lockNote = failureLine();
        card.row(lock);
        card.under(lockNote);
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 44 and 45): Banned with how many keys are banned here, for a
     * founder or a moderator while one is; it opens their list, where each can be unbanned.
     */
    private void buildBans(final State s, final Card card)
    {
        if (s.bans <= 0)
        {
            return;
        }
        final AirSettingRow row = new AirSettingRow(this, getString(R.string.air_group_moderation_banned_list), true);
        row.setValue(AirUi.countText(this, s.bans));
        row.setOnClickListener(v -> AirGroupBansActivity.open(this, groupId));
        card.row(row);
    }

    /** Who can join as it is, for a member: the question and the choice in words; what it means stands under it. */
    @Nullable
    private AirSettingRow privacyRow(final int privacy)
    {
        final int choice = privacyWord(privacy);
        if (choice == 0)
        {
            return null;
        }
        final String question = getString(R.string.air_gs_join);
        final String value = getString(choice);
        final AirSettingRow row = new AirSettingRow(this, question, false);
        row.setId(R.id.air_gs_join_row);
        row.setValue(value);
        staticRow(row, question, value);
        return row;
    }

    /** The words of who can join, or 0 while it is not known. */
    @StringRes
    private static int privacyWord(final int privacy)
    {
        return privacy == PRIVACY_PRIVATE ? R.string.air_group_privacy_invite_only
                                          : (privacy == PRIVACY_PUBLIC ? R.string.air_group_privacy_open : 0);
    }

    /** What who can join means, or 0 while it is not known. */
    @StringRes
    private static int privacyNote(final int privacy)
    {
        return privacy == PRIVACY_PRIVATE ? R.string.air_group_privacy_invite_only_note
                                          : (privacy == PRIVACY_PUBLIC ? R.string.air_group_privacy_open_note : 0);
    }

    /** Who can write as it is, for a member: the question and the choice in words. */
    @Nullable
    private AirSettingRow voiceRow(final int voice)
    {
        final int choice = AirGroupSettingsModel.voiceChoice(voice);
        if (choice < 0)
        {
            return null;
        }
        final String question = getString(R.string.air_gs_write);
        final String value = getString(VOICE_TITLES[choice]);
        final AirSettingRow row = new AirSettingRow(this, question, false);
        row.setId(R.id.air_gs_voice_row);
        row.setValue(value);
        staticRow(row, question, value);
        return row;
    }

    /** A row that only says how a setting is: no button to TalkBack, its words read as one. */
    private static void staticRow(final AirSettingRow row, final CharSequence title, @Nullable final CharSequence words)
    {
        row.setClickable(false);
        row.setFocusable(false);
        ViewCompat.setAccessibilityDelegate(row, null);
        ViewCompat.setScreenReaderFocusable(row, true);
        row.setContentDescription(TextUtils.isEmpty(words) ? title
                                                           : title + SpokenJoin.of(row.getContext()).sentences + words);
    }

    /**
     * KHANDAQ (redesign v2, C06): the choices of an option row, as the option rows of Settings offer theirs: one of
     * {@code choices}, the one at {@code current} marked (none for -1); another one chosen goes to {@code chosen}.
     */
    private void chooseOne(@StringRes final int title, final String[] choices, final int current,
                           final java.util.function.IntConsumer chosen)
    {
        if (busy || destroyed)
        {
            return;
        }
        AirOptionChoice.show(this, title, choices, current, chosen);
    }

    /** The line under an option row that says what its value means; none when there is nothing to say. */
    private static void showWhat(@Nullable final TextView line, @Nullable final CharSequence words)
    {
        if (line != null)
        {
            line.setText(words);
            line.setVisibility(TextUtils.isEmpty(words) ? View.GONE : View.VISIBLE);
        }
    }

    /** E21: the line a failure stands on under its section, hidden until there is one. */
    private TextView failureLine()
    {
        final TextView line = AirScreenKit.note(this, "");
        line.setVisibility(View.GONE);
        return line;
    }

    private void showPrivacy(final int privacy)
    {
        final AirSettingRow row = joinRow;
        if (row != null)
        {
            final int word = privacyWord(privacy);
            final int note = privacyNote(privacy);
            row.setValue(word == 0 ? null : getString(word));
            showWhat(joinWhat, note == 0 ? null : getString(note));
        }
    }

    private void showVoice(final int voice)
    {
        final AirSettingRow row = writeRow;
        if (row == null)
        {
            return;
        }
        final int choice = AirGroupSettingsModel.voiceChoice(voice);
        row.setValue(choice < 0 ? null : getString(VOICE_TITLES[choice]));
        showWhat(writeWhat, choice == 0 ? getString(R.string.air_gs_voice_all_note) : null);
    }

    // ---- changes on the list ----

    private void setPrivacy(final int privacy)
    {
        final State s = shown;
        if (busy || s == null || s.privacy == privacy)
        {
            return;
        }
        final String id = groupId;
        change(() -> writePrivacy(id, privacy), () -> {
            final State now = shown;
            if (now != null)
            {
                now.privacy = privacy;
            }
            showPrivacy(privacy);
            endLine(joinNote);
            toast(R.string.air_gs_saved);
        }, code -> sayFailure(joinNote, code));
    }

    private void setVoice(final int voice)
    {
        final State s = shown;
        if (busy || s == null || s.voice == voice)
        {
            return;
        }
        final String id = groupId;
        change(() -> writeVoice(id, voice), () -> {
            final State now = shown;
            if (now != null)
            {
                now.voice = voice;
            }
            showVoice(voice);
            endLine(writeNote);
            toast(R.string.air_gs_saved);
        }, code -> sayFailure(writeNote, code));
    }

    private void setTopicLock(final boolean on)
    {
        if (lockQuiet)
        {
            return;
        }
        if (busy || shown == null)
        {
            setLockQuietly(!on);
            return;
        }
        final int lock = on ? AirGroupSettingsModel.TOPIC_LOCK_ENABLED : AirGroupSettingsModel.TOPIC_LOCK_DISABLED;
        final String id = groupId;
        change(() -> writeTopicLock(id, lock), () -> {
            final State now = shown;
            if (now != null)
            {
                now.topicLock = lock;
            }
            endLine(lockNote);
            toast(R.string.air_gs_saved);
        }, code -> {
            // The switch goes back to what the group keeps.
            setLockQuietly(!on);
            sayFailure(lockNote, code);
        });
    }

    private void setLockQuietly(final boolean on)
    {
        final SwitchCompat view = lockSwitch;
        if (view == null)
        {
            return;
        }
        lockQuiet = true;
        view.setChecked(on);
        lockQuiet = false;
    }

    private void sayFailure(@Nullable final TextView line, @Nullable final String code)
    {
        if (line != null)
        {
            AirUi.sayOnLine(line, getString(R.string.air_group_setting_not_saved), true, code);
        }
    }

    private static void endLine(@Nullable final TextView line)
    {
        if (line != null && line.getVisibility() != View.GONE)
        {
            AirUi.endLine(line);
        }
    }

    /** Runs {@code write} on the worker; one change at a time, its outcome back on the main thread. */
    private void change(final Write write, final Runnable done, final Failure failed)
    {
        busy = true;
        setSaveButtonEnabled(false);
        worker().post(() -> {
            Outcome outcome;
            try
            {
                outcome = write.run();
            }
            catch (Throwable e)
            {
                Log.i(TAG, "change:EE:" + e.getMessage());
                outcome = Outcome.failed(null);
            }
            final Outcome result = outcome;
            main.post(() -> {
                busy = false;
                setSaveButtonEnabled(true);
                if (destroyed || isFinishing())
                {
                    return;
                }
                if (result.done)
                {
                    done.run();
                }
                else
                {
                    failed.say(result.code);
                }
            });
        });
    }

    // ---- the page of one value ----

    private void openField(final Field f, @Nullable final String restored)
    {
        final State s = shown;
        if (busy || s == null || open != null || !opens(s, f))
        {
            return;
        }
        open = f;
        fieldBack.setEnabled(true);
        setBarTitle(fieldTitle(f));
        column.removeAllViews();

        final AirStepKit.LineField line = new AirStepKit.LineField(this, getString(fieldTitle(f)), f == Field.PASSWORD);
        final EditText edit = line.edit;
        edit.setId(R.id.air_gs_field);
        // A group's name, topic or password is no account: password managers leave these alone, and what
        // is typed goes into the saved state only through onSaveInstanceState, never a password.
        edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        edit.setSaveEnabled(false);
        switch (f)
        {
            case SELF_NAME:
                // A name is not prose: no spell-check underlines and no suggestions.
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                                  | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                line.limitBytes(ToxVars.TOX_GROUP_MAX_PART_LENGTH);
                wrap(edit);
                break;
            case TOPIC:
                edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
                line.limitBytes(ToxVars.TOX_GROUP_MAX_TOPIC_LENGTH);
                wrap(edit);
                break;
            case PASSWORD:
                line.limitBytes(ToxVars.TOX_GROUP_MAX_PASSWORD_SIZE);
                break;
            default:
                edit.setInputType(InputType.TYPE_CLASS_NUMBER);
                edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AirGroupSettingsModel.PEER_LIMIT_MAX_CHARS)});
                break;
        }
        // KHANDAQ (GRP-05, section 6, rule 1): the founder's field holds the password toxcore keeps, read now, its
        // characters hidden until the eye shows them; never a password from the saved state.
        final String value = f == Field.PASSWORD ? founderPassword(groupId)
                                                 : (restored != null ? restored : initialValue(s, f));
        edit.setText(value);
        edit.setSelection(edit.length());

        final CharSequence hint = hint(f);
        final TextView note = AirStepKit.fieldNote(this, hint);
        note.setId(R.id.air_gs_field_note);
        noteSays = false;
        edit.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(final CharSequence text, final int start, final int count, final int after)
            {
            }

            @Override
            public void onTextChanged(final CharSequence text, final int start, final int before, final int count)
            {
            }

            @Override
            public void afterTextChanged(final Editable text)
            {
                if (noteSays)
                {
                    noteSays = false;
                    AirStepKit.showHint(note, hint);
                }
            }
        });
        AirStepKit.chain(edit, null, this::saveField);

        TextView remove = null;
        if (f == Field.PASSWORD)
        {
            remove = AirStepKit.quietButton(this, getString(R.string.air_gs_password_remove));
            remove.setId(R.id.air_gs_password_remove);
            remove.setOnClickListener(v -> removePassword());
        }
        AirScreenKit.addSection(column, null, null, line, note, remove == null ? null : AirScreenKit.leading(remove));

        field = line;
        fieldNote = note;
        saveBar = new AirStepKit.MainBar(this, getString(R.string.air_gs_save), this::saveField);
        saveBar.button.setId(R.id.air_gs_save);
        if (f == Field.SELF_NAME)
        {
            // KHANDAQ (docs/NAMES.md §3.3): Save only while the name is valid; its error under the field.
            nameCheck = OwnNameField.watch(edit, new OwnNameField.Listener()
            {
                @Override
                public void onValid(final boolean valid)
                {
                    setSaveButtonEnabled(valid && !busy);
                }

                @Override
                public void onError(@Nullable final CharSequence error)
                {
                    if (error != null)
                    {
                        noteSays = true;
                        AirUi.sayOnLine(note, error, false);
                    }
                    else if (noteSays)
                    {
                        noteSays = false;
                        AirStepKit.showHint(note, hint);
                    }
                }
            });
        }
        scrollToTop();
        AirStepKit.showKeyboard(edit);
    }

    private void closeField()
    {
        final Field f = open;
        if (f == null)
        {
            return;
        }
        AirStepKit.hideKeyboard(this, column);
        open = null;
        if (nameCheck != null)
        {
            nameCheck.stop();
            nameCheck = null;
        }
        field = null;
        fieldNote = null;
        saveBar = null;
        noteSays = false;
        fieldBack.setEnabled(false);
        final LinearLayout bottom = findViewById(R.id.air_screen_bottom);
        bottom.removeAllViews();
        bottom.setVisibility(View.GONE);
        setBarTitle(R.string.air_group_settings);
        scrollToTop();
        final State s = shown;
        if (s != null)
        {
            build(s);
        }
        else
        {
            column.removeAllViews();
        }
        // TalkBack comes back to the row the page was opened from.
        final View row = column.findViewById(f.row);
        if (row != null)
        {
            row.post(() -> row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        }
    }

    /** KHANDAQ (inbox #13, 27.11): the title of a value's page and the hint of its field; the topic's are its words. */
    @StringRes
    private int fieldTitle(final Field f)
    {
        return f == Field.TOPIC ? words.title : f.title;
    }

    private String initialValue(final State s, final Field f)
    {
        switch (f)
        {
            case SELF_NAME:
                return s.selfName;
            case TOPIC:
                // KHANDAQ (inbox #13, 27.11): a group's field starts with the name it goes by now.
                return AirGroupSettingsModel.topicFieldValue(words, s.topic, s.name);
            case PEER_LIMIT:
                // Digits as iOS puts them in the field; any script's digits are read back. None while toxcore does
                // not know the limit.
                return s.peerLimit > 0 ? String.valueOf(s.peerLimit) : "";
            default:
                return "";
        }
    }

    /** What the value does, under its field until something is refused or fails. */
    private CharSequence hint(final Field f)
    {
        switch (f)
        {
            case SELF_NAME:
                return getString(R.string.air_gs_self_name_note);
            case TOPIC:
                return getString(words.note);
            case PASSWORD:
                return getString(R.string.air_gs_password_note);
            default:
                return limitRange();
        }
    }

    private String limitRange()
    {
        return AirUi.localDigits(this, getString(R.string.air_gs_limit_range));
    }

    private void saveField()
    {
        final Field f = open;
        final AirStepKit.LineField line = field;
        if (busy || f == null || line == null)
        {
            return;
        }
        final String text = line.text();
        final String id = groupId;
        switch (f)
        {
            case SELF_NAME:
            {
                // KHANDAQ (docs/NAMES.md §3.3): only a name validate_own_name accepts, as it normalizes it.
                final NameRules.Verdict verdict = NameRules.validateOwnName(text, NameRules.Kind.DISPLAY);
                if (!verdict.valid)
                {
                    refuse(NameRules.CODE_EMPTY.equals(verdict.code) ? getString(R.string.air_gs_name_empty)
                                                                     : NameRulesText.message(this, verdict));
                    return;
                }
                final String sent = verdict.normalized;
                change(() -> writeSelfName(id, sent), () -> fieldSaved(s -> s.selfName = sent, R.string.air_gs_saved),
                       this::fieldFailed);
                break;
            }
            case TOPIC:
            {
                // The old screen never cleared the topic: an empty one is not sent.
                final String topic = AirGroupModel.cleanName(text);
                if (topic.isEmpty())
                {
                    refuse(getString(words.empty));
                    return;
                }
                final String sent = HelperGroup.sanitize_group_topic(topic);
                change(() -> writeTopic(id, sent), () -> fieldSaved(s -> s.topic = sent, R.string.air_gs_saved),
                       this::fieldFailed);
                break;
            }
            case PASSWORD:
            {
                // An empty field removes the password, as on the old screen.
                // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 2, rule 2): the white space around it is taken off.
                final String clean = GroupPasswordJoin.typed(text).clean;
                final String password = clean.isEmpty() ? null : clean;
                change(() -> writePassword(id, password),
                       () -> fieldSaved(null, password == null ? R.string.air_gs_password_removed : R.string.air_gs_saved),
                       this::fieldFailed);
                break;
            }
            default:
            {
                final int limit = AirGroupSettingsModel.peerLimit(text);
                if (limit == 0)
                {
                    refuse(limitRange());
                    return;
                }
                change(() -> writePeerLimit(id, limit), () -> fieldSaved(s -> s.peerLimit = limit, R.string.air_gs_saved),
                       this::fieldFailed);
                break;
            }
        }
    }

    private void removePassword()
    {
        final AirStepKit.LineField line = field;
        if (busy || line == null)
        {
            return;
        }
        line.edit.setText("");
        saveField();
    }

    /** The value went through: back to the list with it, the toast, then what toxcore keeps now. */
    private void fieldSaved(@Nullable final Update update, @StringRes final int confirmation)
    {
        final State s = shown;
        if (s != null && update != null)
        {
            update.apply(s);
        }
        closeField();
        toast(confirmation);
        refresh(false);
    }

    private void fieldFailed(@Nullable final String code)
    {
        final TextView note = fieldNote;
        if (note == null)
        {
            return;
        }
        noteSays = true;
        AirUi.sayOnLine(note, getString(R.string.air_group_setting_not_saved), true, code);
    }

    /**
     * KHANDAQ (docs/NAMES.md §3.5): the page opened to fix a legacy name says what was wrong with the old one; an
     * empty suggestion says that a name is needed.
     */
    private void showFixingError()
    {
        final String old = fixingName;
        fixingName = null;
        final TextView note = fieldNote;
        if (old == null || note == null || open != Field.SELF_NAME)
        {
            return;
        }
        final NameRules.Verdict verdict = NameRules.validateOwnName(
                NameRules.sanitizeIncomingName(old).isEmpty() ? "" : old, NameRules.Kind.DISPLAY);
        if (!verdict.valid)
        {
            noteSays = true;
            AirUi.sayOnLine(note, NameRulesText.message(this, verdict), false);
        }
    }

    /** E21: a rule the value breaks, in place of what it does, with one shake of the field. */
    private void refuse(final CharSequence words)
    {
        final TextView note = fieldNote;
        final AirStepKit.LineField line = field;
        if (note == null || line == null)
        {
            return;
        }
        noteSays = true;
        AirUi.sayOnLine(note, words, false);
        AirStepKit.shakeOnce(line);
    }

    private void setSaveButtonEnabled(final boolean enabled)
    {
        final AirStepKit.MainBar bar = saveBar;
        if (bar != null)
        {
            bar.button.setEnabled(enabled);
        }
    }

    private void setBarTitle(@StringRes final int title)
    {
        final ActionBar bar = getSupportActionBar();
        if (bar != null)
        {
            bar.setTitle(title);
        }
    }

    private void scrollToTop()
    {
        final ScrollView scroll = findViewById(R.id.air_screen_scroll);
        if (scroll != null)
        {
            scroll.scrollTo(0, 0);
        }
    }

    /** One paragraph that wraps instead of scrolling sideways, so a long name or topic stays in view. */
    private static void wrap(final EditText edit)
    {
        edit.setHorizontallyScrolling(false);
        edit.setMaxLines(FIELD_MAX_LINES);
    }

    // ---- the writes, on the worker: the old screen's calls and database writes ----

    private static Outcome writeSelfName(final String groupId, final String name)
    {
        // KHANDAQ (docs/NAMES.md §3.3): toxcore gets only a name validate_own_name accepts.
        if (HelperGroup.own_name_to_set(name) == null)
        {
            return Outcome.failed(null);
        }
        // KHANDAQ (tester 21.11, 8257): kept as the group's own name (GroupOwnNames), so that the profile's saves and
        // the joins of the group leave it as it is; the profile name makes the group follow the profile again.
        return call(groupId, null, "self name", num -> MainActivity.tox_group_self_set_name(num, name),
                    () -> HelperGroup.set_group_own_name(groupId, name));
    }

    private static Outcome writeTopic(final String groupId, final String topic)
    {
        // Checks it, sets it and stores it as the old screen did: the database, the lists and the save.
        if (!HelperGroup.save_group_title_if_changed(groupId, topic))
        {
            Log.i(TAG, "topic: not saved");
            return Outcome.failed(null);
        }
        AirRepository.requestRefresh();
        return Outcome.DONE;
    }

    private static Outcome writePassword(final String groupId, @Nullable final String password)
    {
        final Outcome outcome = call(groupId, AirErrorCode.Call.GROUP_FOUNDER_SET_PASSWORD,
                                     password == null ? "password removed" : "password",
                                     num -> HelperGroup.tox_group_founder_set_password__wrapper(num, password), null);
        if (outcome.done)
        {
            // KHANDAQ (X-3, section 6): the founder's Set or None as this device set it.
            GroupPasswordJoin.noteSetHere(groupId, password != null);
        }
        return outcome;
    }

    private static Outcome writePeerLimit(final String groupId, final int limit)
    {
        return call(groupId, AirErrorCode.Call.GROUP_FOUNDER_SET_PEER_LIMIT, "peer limit " + limit,
                    num -> MainActivity.tox_group_founder_set_peer_limit(num, limit), null);
    }

    private static Outcome writePrivacy(final String groupId, final int privacy)
    {
        return call(groupId, AirErrorCode.Call.GROUP_FOUNDER_SET_PRIVACY_STATE, "privacy " + privacy,
                    num -> HelperGroup.tox_group_founder_set_privacy_state__wrapper(num, privacy),
                    () -> HelperGroup.update_group_in_db_privacy_state(groupId, privacy));
    }

    private static Outcome writeVoice(final String groupId, final int voice)
    {
        return call(groupId, AirErrorCode.Call.GROUP_FOUNDER_SET_VOICE_STATE, "voice " + voice,
                    num -> MainActivity.tox_group_founder_set_voice_state(num, voice), null);
    }

    private static Outcome writeTopicLock(final String groupId, final int lock)
    {
        return call(groupId, AirErrorCode.Call.GROUP_FOUNDER_SET_TOPIC_LOCK, "topic lock " + lock,
                    num -> HelperGroup.tox_group_founder_set_topic_lock__wrapper(num, lock), null);
    }

    /**
     * One toxcore call on the group as toxcore has it now. When it goes through, {@code stored} writes what
     * the profile keeps besides the save, and the save follows; when it fails, the code is the one iOS gives
     * for the same failure ({@code code} null: a call iOS gives no code for here).
     */
    private static Outcome call(final String groupId, @Nullable final AirErrorCode.Call code, final String what,
                                final ToxCall toxCall, @Nullable final Runnable stored)
    {
        final long num = groupNumber(groupId);
        if (num < 0)
        {
            Log.i(TAG, what + ": the group is not in toxcore");
            return Outcome.failed(code == null ? null : AirErrorCode.tox(code, AirErrorCode.TOX_GROUP_NOT_FOUND));
        }
        TrifaToxService.wakeup_tox_thread();
        final int result = toxCall.run(num);
        Log.i(TAG, what + ": result=" + result);
        if (result < 0)
        {
            return Outcome.failed(code == null ? null : AirErrorCode.toxResult(code, result));
        }
        if (stored != null)
        {
            stored.run();
        }
        HelperGeneric.update_savedata_file_wrapper_async();
        return Outcome.DONE;
    }

    /** KHANDAQ (GRP-05, section 6, rules 1 and 5): the group's password as toxcore keeps it, "" for none or unknown. */
    private static String founderPassword(final String groupId)
    {
        final long num = groupNumber(groupId);
        if (num < 0)
        {
            return "";
        }
        return AirGroupSettingsModel.passwordText(ask("password", () -> MainActivity.tox_group_get_password(num)));
    }

    private static long groupNumber(final String groupId)
    {
        final Long num = ask("number", () -> HelperGroup.tox_group_by_groupid__wrapper(groupId));
        return num == null ? -1 : num;
    }
}
