package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, stage 3b, E14): the group dossier, as AirGroupDossierController on iOS: a screen
 * opened from the group's title, not the folding panel of a person, since the members need the height
 * (design/DESIGN.md, "Groups on the phone"). In order: the name and the counts; your role; who gets a
 * message now, the members by role and online first, each with role and presence, with a search from 20
 * members; the group key in groups of four with Copy, Invite, the QR code and who can join (a group open by
 * invitation only shows who can join and Invite, never its key); notifications; the history (files, service
 * messages, clearing it from this device); the group settings; Leave the group with its consequence. The
 * screen follows the group while it is open.
 *
 * <p>Files and Leave are answered by the conversation under the dossier, through the result
 * ({@link #EXTRA_ACTION}).
 *
 * <p>KHANDAQ (redesign v2, W4): the members stand on a screen of their own, as the kit's Members: the dossier has the
 * row Members with how many there are, which opens this screen again with {@link #EXTRA_MEMBERS} (openMembers). There
 * it is the members alone, under the bar's title Members and the line of the counts, with Invite and Group settings in
 * the bar; who they are, their search, their actions and what an action could not do are the dossier's as before.
 */
public final class AirGroupDossierActivity extends AirScreenActivity
{
    static final int REQUEST_CODE = 0x4B51;
    static final String EXTRA_GROUP_ID = "group_id";
    static final String EXTRA_ACTION = "air_group_dossier_action";
    /** Show the group's files: the conversation's Files filter. */
    static final String ACTION_FILES = "files";
    /** This device left the group: the conversation closes too. */
    static final String ACTION_LEFT = "left";
    /** KHANDAQ (redesign v2, W4): open as the group's Members, the kit's screen of its own (openMembers). */
    static final String EXTRA_MEMBERS = "air_group_dossier_members";
    /** KHANDAQ (W4): Members opened from the group settings: its Group settings goes back to them. */
    static final String EXTRA_FROM_SETTINGS = "air_group_dossier_from_settings";

    private static final String TAG = "trifa.AirGroupDossier";
    /**
     * How often the open screen looks at the group again: presence and roles have no broadcast here. KHANDAQ (task
     * 19A, PWR-02): a look reads the group whole only when it changed (AirGroupPanel.Look).
     */
    private static final long POLL_MS = 3000L;
    private static final int GROUP_KEY_HEX_LENGTH = ToxVars.TOX_GROUP_CHAT_ID_SIZE * 2;
    private static final Object WORKER_LOCK = new Object();
    private static Handler worker = null;
    /** The page on screen, between onResume and onPause: a join or an exit reads its group at once. */
    private static volatile WeakReference<AirGroupDossierActivity> onScreen = new WeakReference<>(null);

    private final Handler main = new Handler(Looper.getMainLooper());
    /** KHANDAQ (inbox #81): the photos of the contacts behind members came in or changed (AirMemberContacts). */
    private final Runnable memberPhotosChanged = new Runnable()
    {
        @Override
        public void run()
        {
            if (!destroyed && !isFinishing())
            {
                refresh();
            }
        }
    };
    /** KHANDAQ (redesign v2, C06): the photo of this group changed here (on the main thread): the head shows it. */
    private final GroupPhotos.Listener photoChanged = changedId -> {
        if (changedId != null && changedId.equalsIgnoreCase(this.groupId) && !this.destroyed && !isFinishing())
        {
            refresh();
        }
    };
    private final Runnable poll = new Runnable()
    {
        @Override
        public void run()
        {
            refresh(false);
            main.postDelayed(this, POLL_MS);
        }
    };
    /** KHANDAQ (task 19A, PWR-02): what the poll saw, read on the worker. */
    private final AirGroupPanel.Look look = new AirGroupPanel.Look();

    private String groupId = "";
    private boolean destroyed = false;
    /** KHANDAQ (redesign v2, W4): this screen is the group's Members, not its dossier (EXTRA_MEMBERS). */
    private boolean membersOnly = false;
    /** KHANDAQ (W4): the dossier's row Members, which says how many there are and opens them. */
    @Nullable
    private AirSettingRow membersRow = null;
    /** KHANDAQ (W4): the line of the counts under the title of Members, as it shows now. */
    @Nullable
    private CharSequence subtitleShown = null;
    @Nullable
    private State shown = null;
    private String query = "";
    /** KHANDAQ (inbox #55): whether this screen has offered the search by name (AirGroupModel.offersSearch). */
    private boolean searchOffered;
    /** What the member rows show now, so an unchanged read leaves them alone. */
    private String membersShown = null;

    private TextView name;
    /** KHANDAQ (redesign v2, C06): the group's tile at the head, its photo or its initials. */
    private AirTileView headTile;
    /** What the head's tile shows, so a read that changed nothing loads nothing (AirGroupPhoto.identity). */
    @Nullable
    private String headTileShows;
    /** KHANDAQ (inbox #13 on iOS, parity 12.12): "Originally “Book club”" under a name the group goes by now. */
    private TextView originalName;
    private TextView counts;
    private View roleSection;
    /** KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 2): what Khandaq Community is, while we are in it. */
    private View communitySection;
    private TextView roleText;
    @Nullable
    private TextView membersHeading;
    @Nullable
    private TextView membersNote;
    /** The kit's search of the members (.km-find): the shared field, shown as AirGroupModel.offersSearch says. */
    @Nullable
    private View search;
    /** The member rows; null on the dossier, whose members are on Members (W4). */
    @Nullable
    private LinearLayout membersHolder;
    /** E21: what a member's action could not do (a role, a removal, adding them), under the members. */
    @Nullable
    private TextView memberActionNote;
    private TextView privacyNote;
    /** 0.2.56: the key, Copy and the QR code, shown for an open group only (AirGroupModel.showsKey). */
    @Nullable
    private TextView keyHeading;
    @Nullable
    private View keyText;
    @Nullable
    private View copyButton;
    @Nullable
    private View qrLine;
    /** The card the key, what it lets in, Copy, Invite and the QR code stand on; gone with nothing on it. */
    @Nullable
    private View keyCard;
    private View invite;
    @Nullable
    private TextView inviteNote;
    private TextView muteNote;
    /** KHANDAQ (sounds v2, 30.11): the row Notifications, the muted_until it shows, and its tick. */
    private AirSettingRow muteRow = null;
    private long shownMutedUntil = 0L;
    private String shownChatSound = ChatSound.DEFAULT;
    private final Runnable muteTick = this::showMute;
    /**
     * KHANDAQ (task 16, stage 3, part 2): the row Wallpaper, the group's own or Same as all chats, and its section
     * (gone once this device left the group, which took the group's own wallpaper with it).
     */
    @Nullable
    private AirSettingRow wallpaperRow = null;
    @Nullable
    private View wallpaperSection = null;
    /** KHANDAQ (GRP-19): the Notifications of the group, gone once we left it (its mute went with it). */
    private View notificationsSection = null;
    private LinearLayout historyPlate;
    private int historySystemCount = -1;
    private View leaveSection;
    private View deleteSection;

    /** What the screen shows, read off the main thread. */
    private static final class State
    {
        final AirGroupPanel.Snapshot group;
        /** toxcore has the group now, so its members can be acted on. */
        final boolean inTox;
        /** Your role, -1 while toxcore does not say. */
        final int selfRole;
        /** Who can join (AirGroupModel.privacyToShow), PRIVACY_UNKNOWN while neither toxcore nor the profile says. */
        final int privacy;
        /** KHANDAQ (sounds v2, 30.11): the group's muted_until (rule 11). */
        final long mutedUntil;
        /** KHANDAQ (sounds v2, 30.11): the group's own sound (rule 10). */
        final String chatSound;
        /** This device left the group: there is nothing to leave or invite to any more. */
        final boolean left;
        final int systemCount;
        /**
         * KHANDAQ (parity with iOS, 12.12.2026): the name the group was made with, toxcore's, display-safe; "" while
         * toxcore does not say, and always for Khandaq Community, which has one name only.
         */
        String originalName = "";
        /**
         * KHANDAQ (GRP-05, docs/GROUP-SETTINGS.md section 6, rule 6): toxcore holds the group without its shared state
         * yet: its privacy is not known, Who can join says Connecting, and the key is not shown.
         */
        boolean unsynced;
        /** KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rule 34): the group's photo, null for its initials. */
        @Nullable
        ChatBubbleUiHelper.AvatarMeta photo;

        State(final AirGroupPanel.Snapshot group, final boolean inTox, final int selfRole, final int privacy,
              final long mutedUntil, final String chatSound, final boolean left, final int systemCount)
        {
            this.group = group;
            this.inTox = inTox;
            this.selfRole = selfRole;
            this.privacy = privacy;
            this.mutedUntil = mutedUntil;
            this.chatSound = ChatSound.of(chatSound);
            this.left = left;
            this.systemCount = systemCount;
        }
    }

    /** Opens the dossier over {@code activity}, which hears Files and Leave in onActivityResult. */
    static void open(final Activity activity, final String groupId)
    {
        final Intent intent = new Intent(activity, AirGroupDossierActivity.class);
        intent.putExtra(EXTRA_GROUP_ID, groupId);
        // The three-argument form: an in-app screen, not a system picker, so the conversation's
        // startActivityForResult does not arm the app lock's one-time suppression for it.
        activity.startActivityForResult(intent, REQUEST_CODE, null);
    }

    /**
     * KHANDAQ (redesign v2, W4): the group's Members over {@code activity}, the kit's screen of its own; a Leave from
     * its Group settings comes back as the dossier's ({@link #ACTION_LEFT}). {@code fromSettings}: Members opened from
     * the group settings, whose Group settings in the bar goes back to them.
     */
    static void openMembers(final Activity activity, final String groupId, final boolean fromSettings)
    {
        final Intent intent = new Intent(activity, AirGroupDossierActivity.class);
        intent.putExtra(EXTRA_GROUP_ID, groupId);
        intent.putExtra(EXTRA_MEMBERS, true);
        intent.putExtra(EXTRA_FROM_SETTINGS, fromSettings);
        activity.startActivityForResult(intent, REQUEST_CODE, null);
    }

    @Override
    protected int screenTitle()
    {
        return getIntent().getBooleanExtra(EXTRA_MEMBERS, false) ? R.string.air_group_members
                                                                  : R.string.air_group_dossier_title;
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
        membersOnly = getIntent().getBooleanExtra(EXTRA_MEMBERS, false);
        if (membersOnly)
        {
            barOfMembers();
        }
        refresh();
    }

    /**
     * KHANDAQ (redesign v2, W4): the bar of Members, as the kit's: the counts under the title, then Invite and Group
     * settings at its end (Invite gone in a group we left, as on the dossier).
     */
    private void barOfMembers()
    {
        // The first one added stands at the very end.
        addBarIcon(R.drawable.kq_ic_settings, R.string.air_group_settings, this::openSettings, R.id.air_members_settings);
        invite = addBarIcon(R.drawable.kq_ic_user_plus, R.string.air_group_invite, this::invite, R.id.air_members_invite);
        invite.setVisibility(View.GONE);
    }

    /**
     * KHANDAQ (QA live 2026-11-14): a member joined or left a group (HelperGroup.on_group_members_changed, on
     * toxcore's thread). The page of that group on screen reads it now; it showed the count from before until
     * its next read, up to 3 s later.
     */
    static void membersChanged(final String groupIdentifier)
    {
        readAgainIfShown(groupIdentifier);
    }

    /**
     * KHANDAQ (0.2.56): who can join the group changed (MainActivity's privacy state callback, on toxcore's
     * thread, after the database has it). The page of that group shows or hides the key at once instead of
     * on its next read.
     */
    static void privacyChanged(final String groupIdentifier)
    {
        readAgainIfShown(groupIdentifier);
    }

    /**
     * KHANDAQ (task 19A, PWR-02): a member's name or role, or the group's title, changed (MainActivity's name,
     * moderation and topic callbacks, on toxcore's thread, after the database has it). The page's poll reads the
     * group whole only when a cheap look sees a change (AirGroupPanel.Look), and these it does not see.
     */
    static void groupChanged(final String groupIdentifier)
    {
        readAgainIfShown(groupIdentifier);
    }

    private static void readAgainIfShown(final String groupIdentifier)
    {
        final AirGroupDossierActivity page = onScreen.get();
        if (page == null || groupIdentifier == null || !groupIdentifier.equalsIgnoreCase(page.groupId))
        {
            return;
        }
        page.main.post(() -> {
            if (!page.destroyed && !page.isFinishing())
            {
                page.refresh();
            }
        });
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        onScreen = new WeakReference<>(this);
        main.removeCallbacks(poll);
        main.postDelayed(poll, POLL_MS);
        AirMemberContacts.addListener(memberPhotosChanged);
        GroupPhotos.addListener(photoChanged);
        if (shown != null)
        {
            // KHANDAQ (0.2.56): back from the group settings, where the founder may have opened the group to
            // anyone with its key: its key shows now, not at the next poll.
            refresh();
        }
        // KHANDAQ (task 16, stage 3, part 2): back from the screen of the group's wallpaper, the row says it.
        showWallpaper();
        // E21: the invite picker closes when there is nobody to invite; its words come back here.
        AirComposerNotice.deliverOnReturn(this::sayAtMembers);
    }

    @Override
    protected void onPause()
    {
        if (onScreen.get() == this)
        {
            onScreen = new WeakReference<>(null);
        }
        main.removeCallbacks(poll);
        AirMemberContacts.removeListener(memberPhotosChanged);
        GroupPhotos.removeListener(photoChanged);
        super.onPause();
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, @Nullable final Intent data)
    {
        super.onActivityResult(requestCode, resultCode, data);
        // KHANDAQ (redesign v2, W4): this device left the group from Members or the group settings above: the dossier
        // and the conversation under it go too.
        if ((requestCode == REQUEST_CODE || requestCode == GroupInfoActivity.REQUEST_CODE) && resultCode == RESULT_OK
            && data != null && ACTION_LEFT.equals(data.getStringExtra(EXTRA_ACTION)))
        {
            finishWith(ACTION_LEFT);
            return;
        }
        if (requestCode != MainActivity.SelectFriendSingleActivity_ID || resultCode != RESULT_OK || data == null
            || data.getData() == null)
        {
            return;
        }
        // "0:" and the key: a contact. The picker lists groups too only when asked to, which it is not here.
        final String picked = data.getData().toString();
        if (!picked.startsWith("0:"))
        {
            return;
        }
        final String key = picked.substring(2);
        if (key.length() != ToxVars.TOX_PUBLIC_KEY_SIZE * 2)
        {
            return;
        }
        final String id = groupId;
        worker().post(() -> {
            HelperGroup.invite_friend_to_group(id, key, text -> main.post(() -> sayAtInvite(text, true)));
            main.post(this::refresh);
        });
    }

    // ---- reading ----

    private static Handler worker()
    {
        synchronized (WORKER_LOCK)
        {
            if (worker == null)
            {
                final HandlerThread thread = new HandlerThread("air-group-dossier", Process.THREAD_PRIORITY_BACKGROUND);
                thread.start();
                worker = new Handler(thread.getLooper());
            }
            return worker;
        }
    }

    /** Reads the group on the worker and shows it. */
    private void refresh()
    {
        refresh(true);
    }

    /** {@code whole} false: the poll's, which reads only when a cheap look sees a change (AirGroupPanel.Look). */
    private void refresh(final boolean whole)
    {
        final String id = groupId;
        worker().post(() -> {
            if (!look.readWhole(id, whole, System.currentTimeMillis()))
            {
                return;
            }
            final State state = read(id);
            main.post(() -> show(state));
        });
    }

    /** toxcore and the database, so never on the main thread. */
    private static State read(final String groupId)
    {
        final AirGroupPanel.Snapshot group = AirGroupPanel.read(groupId);
        final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        int selfRole = -1;
        int toxPrivacy = AirGroupModel.PRIVACY_UNKNOWN;
        if (groupNum >= 0)
        {
            try
            {
                selfRole = MainActivity.tox_group_self_get_role(groupNum);
                toxPrivacy = MainActivity.tox_group_get_privacy_state(groupNum);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read:state:EE:" + e.getMessage());
            }
        }
        final String stored = groupId.toLowerCase(Locale.ROOT);
        long mutedUntil = 0L;
        String chatSound = ChatSound.DEFAULT;
        boolean left = false;
        int storedPrivacy = AirGroupModel.PRIVACY_UNKNOWN;
        try
        {
            final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_identifierEq(stored).toList();
            if (rows != null && !rows.isEmpty())
            {
                mutedUntil = rows.get(0).muted_until;
                chatSound = rows.get(0).chat_sound;
                left = rows.get(0).group_we_left;
                storedPrivacy = rows.get(0).privacy_state;
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:group:EE:" + e.getMessage());
        }
        int systemCount = 0;
        try
        {
            systemCount = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(stored)
                                                .tox_group_peer_pubkeyEq(TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY)
                                                .count();
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:system:EE:" + e.getMessage());
        }
        // KHANDAQ (0.2.56): toxcore's privacy state of a group it has not synced is not the group's; the stored one is.
        // KHANDAQ (GRP-05, section 6, rule 6): nor is the one stored at a join that no member answered yet, nor the
        // one of a group toxcore does not hold yet (AirGroupModel.privacyUnknownHere).
        final boolean unsynced = AirGroupModel.privacyUnknownHere(groupNum >= 0,
                                                                  groupNum >= 0 && HelperGroup.group_synced(groupNum),
                                                                  left);
        final int privacy = AirGroupModel.privacyToShow(toxPrivacy, group.groupConnected, storedPrivacy, unsynced);
        final State state = new State(group, groupNum >= 0, selfRole, privacy, mutedUntil, chatSound, left,
                                      systemCount);
        state.unsynced = unsynced;
        if (groupNum >= 0 && !KhandaqCommunity.isCommunity(groupId))
        {
            try
            {
                // The JNI gives null without the group and "-1" for a name it could not read.
                final String made = MainActivity.tox_group_get_name(groupNum);
                state.originalName = (made == null || "-1".equals(made)) ? "" : HelperGroup.group_display_text(made);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read:name:EE:" + e.getMessage());
            }
        }
        try
        {
            // The database and the encrypted store: here, off the main thread (GroupPhotos.photo).
            state.photo = GroupPhotos.photo(groupId);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:photo:EE:" + e.getClass().getSimpleName());
        }
        return state;
    }

    // ---- drawing ----

    private void show(final State s)
    {
        if (destroyed || isFinishing())
        {
            return;
        }
        if (shown == null)
        {
            build(s);
        }
        shown = s;
        if (membersOnly)
        {
            showMembersScreen(s);
            return;
        }
        name.setText(s.group.title);
        showHeadTile(s);
        // KHANDAQ (parity with iOS): the name the group was made with, under the name it goes by now, says what it is.
        final String original = originalLine(s.originalName, s.group.title);
        originalName.setVisibility(original == null ? View.GONE : View.VISIBLE);
        if (original != null)
        {
            setText(originalName, getString(R.string.air_group_dossier_original_name_format,
                                             NameRules.isolate(original)));
        }
        counts.setText(AirGroupPanel.headerLine(this, s.group));
        if (membersRow != null)
        {
            membersRow.setValue(AppDigits.integerFormat(AirUi.locale(this)).format(s.group.members.size()));
        }

        final int role = roleWords(s.selfRole, s.group.right);
        roleSection.setVisibility(role == 0 ? View.GONE : View.VISIBLE);
        if (role != 0)
        {
            setText(roleText, getString(role));
        }

        if (privacyNote != null)
        {
            final int who = s.privacy == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value
                            ? R.string.air_group_privacy_open_note
                            : (s.privacy == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value
                               ? R.string.air_group_privacy_invite_only_note : 0);
            // KHANDAQ (GRP-05, section 6, rule 6): before the group synced here, Connecting in place of its privacy.
            final int words = who != 0 ? who : (s.unsynced ? R.string.air_network_title_connecting : 0);
            privacyNote.setVisibility(words == 0 ? View.GONE : View.VISIBLE);
            if (words != 0)
            {
                setText(privacyNote, getString(words));
            }
        }
        // KHANDAQ (0.2.56): the key, Copy and the QR code only for an open group. A group open by invitation
        // only is never announced, so its key lets nobody in: the section says how members join and keeps Invite.
        final boolean keyShown = AirGroupModel.showsKey(s.privacy);
        if (keyHeading != null)
        {
            setText(keyHeading, getString(keyShown ? R.string.air_group_key : R.string.air_new_group_privacy));
        }
        for (final View part : new View[]{keyText, copyButton, qrLine})
        {
            if (part != null)
            {
                part.setVisibility(keyShown ? View.VISIBLE : View.GONE);
            }
        }
        if (invite != null)
        {
            invite.setVisibility(s.left ? View.GONE : View.VISIBLE);
        }
        showKeyCard();
        if (s.left)
        {
            endInviteNote();
        }
        fillHistory(s.systemCount);
        // KHANDAQ (GRP-19, section 8, rule 2): Leave the group while we are a member, Delete once we left.
        final GroupLeaveSteps.DossierEnd end = GroupLeaveSteps.dossierEnd(GroupLeaveSteps.State.listed(s.left));
        leaveSection.setVisibility(end == GroupLeaveSteps.DossierEnd.LEAVE ? View.VISIBLE : View.GONE);
        deleteSection.setVisibility(end == GroupLeaveSteps.DossierEnd.DELETE ? View.VISIBLE : View.GONE);
        if (wallpaperSection != null)
        {
            wallpaperSection.setVisibility(s.left ? View.GONE : View.VISIBLE);
        }
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rules 2 and 7): a group left with its history has no
        // notifications any more, as its row's menu offers no Mute.
        if (notificationsSection != null)
        {
            notificationsSection.setVisibility(s.left ? View.GONE : View.VISIBLE);
        }
        if (communitySection != null)
        {
            communitySection.setVisibility(
                    KhandaqCommunity.showsSection(KhandaqCommunity.explainsItself(groupId), !s.left) ? View.VISIBLE
                                                                                                   : View.GONE);
        }
    }

    /**
     * KHANDAQ (redesign v2, W4): Members: the line of the counts under the title, as the conversation's header says it
     * (who is online in live), Invite while we are in the group, and the members.
     */
    private void showMembersScreen(final State s)
    {
        final String header = AirGroupPanel.headerLine(this, s.group);
        final CharSequence line = s.left || !AirConversationModel.nodeOnline(s.group.ownNode)
                                  ? header
                                  : AirGroupPanel.liveCounts(s.group.reach.header(),
                                                             AirGroupPanel.membersText(this, s.group.reach), header,
                                                             AirUi.color(this, R.color.kq_live));
        if (!TextUtils.equals(line, subtitleShown))
        {
            subtitleShown = line;
            setBarSubtitle(line);
        }
        if (invite != null)
        {
            invite.setVisibility(s.left ? View.GONE : View.VISIBLE);
        }
        if (s.left)
        {
            endInviteNote();
        }
        showMembers();
    }

    /** The screen's parts, once; {@link #show} fills them in on every read. */
    private void build(final State s)
    {
        column.removeAllViews();
        if (membersOnly)
        {
            buildMembers();
            return;
        }
        final Resources res = getResources();

        // The group, and how many are here.
        final LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        // KHANDAQ (redesign v2, C06; docs/GROUP-PHOTO.md rules 34 and 35): the group's tile first, 96, its photo or
        // its initials; a tap on a photo opens it whole. A single tile, as the kit's (X3): nothing peeks out above it.
        headTile = new AirTileView(this);
        headTileShows = null;
        final int tileSide = res.getDimensionPixelSize(R.dimen.kq_size_avatar_large);
        final LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(tileSide, tileSide);
        tileParams.bottomMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);
        head.addView(headTile, tileParams);
        name = AirScreenKit.text(this, R.style.TextAppearance_KQ_Display, R.color.kq_ink);
        ViewCompat.setAccessibilityHeading(name, true);
        head.addView(name, AirScreenKit.matchWidth());
        originalName = AirScreenKit.body(this, "");
        originalName.setVisibility(View.GONE);
        final LinearLayout.LayoutParams originalParams = AirScreenKit.matchWidth();
        originalParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
        head.addView(originalName, originalParams);
        counts = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        counts.setFontFeatureSettings("tnum");
        final LinearLayout.LayoutParams countsParams = AirScreenKit.matchWidth();
        countsParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
        head.addView(counts, countsParams);
        AirScreenKit.addSection(column, null, null, head);

        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 2): Khandaq Community says what it is, why the person is in
        // it and what they can do, under its name; there whether the card of its chat was dismissed or not.
        final TextView communityWords = AirScreenKit.body(this, getString(R.string.air_community_hint_info,
                                                                          NameRules.isolate(KhandaqCommunity.DISPLAY_NAME)));
        communityWords.setId(R.id.air_community_hint_section);
        communitySection = AirScreenKit.addSection(column, getString(R.string.air_community_hint_title), null,
                                                   card(communityWords));
        communitySection.setVisibility(View.GONE);

        // Your role and what it allows.
        roleText = AirScreenKit.body(this, "");
        roleSection = AirScreenKit.addSection(column, getString(R.string.air_group_your_role), null, card(roleText));

        // KHANDAQ (redesign v2, W4): the members on a screen of their own, as the kit's Members; here the row that
        // opens it, with how many there are.
        final AirSettingRow members = new AirSettingRow(this, getString(R.string.air_group_members), true)
                .icon(R.drawable.kq_ic_users);
        members.setId(R.id.air_group_members_row);
        members.setOnClickListener(v -> openMembers(this, groupId, false));
        membersRow = members;
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, members));

        // The key, and who can join with it; show() hides the key of a group open by invitation only.
        final String key = s.group.groupId.toUpperCase(Locale.ROOT);
        if (key.length() == GROUP_KEY_HEX_LENGTH)
        {
            final TextView keyLines = AirScreenKit.keyText(this, key);
            keyLines.setContentDescription(getString(R.string.air_group_key) + ": "
                                           + AirConversationModel.keyLines(key, 0));
            keyText = keyLines;
            privacyNote = AirScreenKit.note(this, "");
            final View copy = AirScreenKit.iconButton(this, getString(R.string.air_group_copy_key), R.drawable.kq_ic_copy);
            copy.setOnClickListener(v -> copyKey(key));
            copyButton = copy;
            invite = AirScreenKit.iconButton(this, getString(R.string.air_group_invite), R.drawable.kq_ic_user_plus);
            invite.setOnClickListener(v -> invite());
            final View qr = AirScreenKit.iconButton(this, getString(R.string.air_dossier_qr), R.drawable.kq_ic_scan);
            qr.setOnClickListener(v -> showQr(key));
            qrLine = AirScreenKit.leading(qr);
            // E21: what stopped an invitation stands under the Invite button.
            inviteNote = AirScreenKit.note(this, "");
            inviteNote.setVisibility(View.GONE);
            final View keyParts = card(keyLines, privacyNote, AirScreenKit.buttonRow(this, copy, invite), qrLine);
            keyCard = keyParts;
            final LinearLayout keySection = AirScreenKit.addSection(column, getString(R.string.air_group_key), null,
                                                                    keyParts, inviteNote);
            // addSection puts the heading first when it is given one.
            keyHeading = (TextView) keySection.getChildAt(0);
        }

        // Notifications.
        // KHANDAQ (sounds v2, 30.11): the switch Mute became the row Notifications, which says how things stand and
        // opens Mute notifications (docs/SOUNDS.md, rule 11).
        final AirSettingRow mute = new AirSettingRow(this, getString(R.string.air_dossier_notifications_title), true);
        muteRow = mute;
        shownMutedUntil = s.mutedUntil;
        shownChatSound = s.chatSound;
        mute.setOnClickListener(v -> ChatMuteMenu.show(this, mute, new ChatMuteMenu.Chat(
                ChatMuteStore.Kind.GROUP, groupId, shownMutedUntil, shownChatSound), () -> {
            // On ChatMuteStore's thread, after the write: the row as the database has it now.
            final long now = ChatMuteStore.read(ChatMuteStore.Kind.GROUP, groupId);
            final String sound = ChatMuteStore.readSound(ChatMuteStore.Kind.GROUP, groupId);
            runOnUiThread(() -> {
                shownMutedUntil = now;
                shownChatSound = sound;
                showMute();
            });
        }));
        muteNote = AirScreenKit.note(this, "");
        showMute();
        notificationsSection = AirScreenKit.addSection(column, getString(R.string.air_dossier_notifications_title), null,
                                                       AirScreenKit.plateOf(this, mute), muteNote);

        // KHANDAQ (task 16, stage 3, part 2): the group's own wallpaper, a plate of its own under Notifications.
        final AirSettingRow wallpaper = new AirSettingRow(this, getString(R.string.air_wallpaper_chat), true);
        wallpaperRow = wallpaper;
        wallpaper.setOnClickListener(v -> {
            final String chat = AirWallpapers.groupChat(groupId);
            final State now = shown;
            if (chat != null)
            {
                startActivity(AirWallpaperActivity.forChat(this, chat, (now == null) ? null : now.group.title));
            }
        });
        showWallpaper();
        wallpaperSection = AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, wallpaper));

        // The history on this device.
        historyPlate = AirScreenKit.plate(this);
        AirScreenKit.addSection(column, getString(R.string.air_group_history), getString(R.string.air_group_history_note),
                                historyPlate);

        // Everything else the group has: name, password, member limit, who may write. KHANDAQ (inbox #13, 27.11):
        // the line under it calls the topic the group's name, as the settings do (Khandaq Community: its topic).
        final AirSettingRow settings = new AirSettingRow(this, getString(R.string.air_group_settings), true)
                .detail(getString(AirGroupSettingsModel.topicWords(groupId).settingsDetail));
        settings.setOnClickListener(v -> openSettings());
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, settings));

        // Leaving, with what it means said before it is pressed.
        final TextView leave = AirScreenKit.button(this, getString(R.string.air_group_leave), false);
        leave.setTextColor(AirUi.color(this, R.color.kq_danger));
        leave.setMaxLines(3);
        leave.setOnClickListener(v -> askLeave());
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 6): the question says what leaving means; the line under
        // it says that the history is the person's choice.
        leaveSection = AirScreenKit.addSection(column, null, getString(R.string.air_group_leave_note), leave);
        // Rule 2: a group left with its history offers Delete in place of Leave the group.
        final TextView delete = AirScreenKit.button(this, getString(R.string.layout___delete), false);
        delete.setTextColor(AirUi.color(this, R.color.kq_danger));
        delete.setOnClickListener(v -> askDelete());
        deleteSection = AirScreenKit.addSection(column, null, null, delete);
        deleteSection.setVisibility(View.GONE);
    }

    /**
     * KHANDAQ (redesign v2, W4): Members, as the kit's: what stopped an invitation (E21, under the bar's Invite), the
     * search from 20 members (AirGroupModel.offersSearch), the rows, then who they are and who gets a message now under
     * them (the kit's note under its list), and what a member's action could not do.
     */
    private void buildMembers()
    {
        inviteNote = AirScreenKit.note(this, "");
        inviteNote.setVisibility(View.GONE);
        search = searchField();
        membersHolder = new LinearLayout(this);
        membersHolder.setOrientation(LinearLayout.VERTICAL);
        membersHeading = AirScreenKit.note(this, "");
        membersNote = AirScreenKit.note(this, "");
        memberActionNote = AirScreenKit.note(this, "");
        memberActionNote.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, null, inviteNote, search, membersHolder, membersHeading, membersNote,
                                memberActionNote);
    }

    /**
     * KHANDAQ (redesign v2, C06): a section of the dossier that has no mockup of its own, in the style of the kit's
     * cards: its parts on a padded card under its heading, 8 apart.
     */
    private LinearLayout card(final View... parts)
    {
        final LinearLayout card = AirScreenKit.card(this, true);
        final int gap = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        for (final View part : parts)
        {
            if (part == null)
            {
                continue;
            }
            final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
            params.topMargin = card.getChildCount() == 0 ? 0 : gap;
            card.addView(part, params);
        }
        return card;
    }

    /** The key's card stands while something on it shows; an empty card goes. */
    private void showKeyCard()
    {
        if (!(keyCard instanceof ViewGroup))
        {
            return;
        }
        final ViewGroup card = (ViewGroup) keyCard;
        boolean any = false;
        for (int i = 0; i < card.getChildCount() && !any; i++)
        {
            final View part = card.getChildAt(i);
            any = part.getVisibility() == View.VISIBLE && !(part instanceof ViewGroup && emptyRow((ViewGroup) part));
        }
        card.setVisibility(any ? View.VISIBLE : View.GONE);
    }

    /** A row of buttons none of which shows. */
    private static boolean emptyRow(final ViewGroup row)
    {
        for (int i = 0; i < row.getChildCount(); i++)
        {
            if (row.getChildAt(i).getVisibility() == View.VISIBLE)
            {
                return false;
            }
        }
        return row.getChildCount() > 0;
    }

    /** The kit's search of the members (.km-find): the shared field, with the same filter by name as before. */
    private View searchField()
    {
        final AirQueryField field = AirQueryField.inflate(this, R.string.air_group_search_members);
        field.root.setVisibility(View.GONE);
        field.input.addTextChangedListener(new TextWatcher()
        {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after)
            {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count)
            {
            }

            @Override
            public void afterTextChanged(Editable s)
            {
                query = s.toString().trim();
                showMembers();
            }
        });
        return field.root;
    }

    /** The members as the last read found them, filtered by the search; on Members only (W4). */
    private void showMembers()
    {
        final State s = shown;
        if (s == null || membersHolder == null || membersHeading == null || membersNote == null || search == null)
        {
            return;
        }
        final List<AirGroupModel.Member> members = s.group.members;
        // KHANDAQ (inbox #55, 29.11.2026; as iOS #331): once offered, the search stays, with its words, until the
        // screen closes. It went away, and emptied the field, as soon as the list fell under 20 members: with a
        // member who left a group of 20, or one the list lost for a moment.
        searchOffered = AirGroupModel.offersSearch(members.size(), searchOffered);
        final boolean searchable = searchOffered;
        search.setVisibility(searchable ? View.VISIBLE : View.GONE);
        final boolean writes = s.group.right == AirGroupModel.ComposeRight.WRITE;
        // Under the rows, as the kit's note; not "Members" again under the title Members (W4).
        final String heading = membersTitle(this, s.group, members.size(), writes);
        setText(membersHeading, heading);
        membersHeading.setVisibility(heading.equals(getString(R.string.air_group_members)) ? View.GONE : View.VISIBLE);

        // KHANDAQ (inbox #105): the current members, then those not seen for a long time under a heading of their own.
        final String words = searchable ? query : "";
        final List<AirGroupModel.Member> current = AirGroupModel.filtered(s.group.counts.current, words);
        final List<AirGroupModel.Member> old = AirGroupModel.filtered(s.group.counts.old, words);
        final List<AirGroupModel.Member> found = new ArrayList<>(current);
        found.addAll(old);
        final String note;
        if (found.isEmpty() && searchable && !query.isEmpty())
        {
            note = getString(R.string.air_group_nobody_found);
        }
        else if (writes && !s.left)
        {
            // KHANDAQ (GRP-19): who gets a message now; nothing goes from a group we left, so no words of waiting.
            note = noteText(this, s.group);
        }
        else
        {
            note = "";
        }
        setText(membersNote, AirUi.localDigits(this, note));
        membersNote.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);

        final long now = System.currentTimeMillis();
        final StringBuilder print = new StringBuilder();
        print.append(s.inTox).append('|').append(current.size()).append('\n');
        // KHANDAQ (inbox #81): a member behind whom a contact of ours is shows the contact's photo.
        final List<ChatBubbleUiHelper.AvatarMeta> photos = new ArrayList<>();
        for (final AirGroupModel.Member member : found)
        {
            final ChatBubbleUiHelper.AvatarMeta photo =
                    member.self ? null : AirMemberContacts.photoOf(groupId, member.publicKey);
            photos.add(photo);
            print.append(member.publicKey).append('|').append(member.name).append('|').append(member.self)
                 .append('|').append(AirGroupPanel.statusLine(this, member, now))
                 .append('|').append(ChatBubbleUiHelper.AvatarMeta.identity(photo)).append('\n');
        }
        final String next = print.toString();
        if (next.equals(membersShown))
        {
            return;
        }
        membersShown = next;
        membersHolder.removeAllViews();
        if (!current.isEmpty())
        {
            membersHolder.addView(memberRows(s, current, photos, now), AirScreenKit.matchWidth());
        }
        if (!old.isEmpty())
        {
            AirScreenKit.addSection(membersHolder, getString(R.string.air_group_members_old), null,
                                    memberRows(s, old, photos.subList(current.size(), photos.size()), now));
        }
    }

    /**
     * The heading over the {@code count} members: in a public group the members this device has seen; else who gets a
     * message now, to whoever may write. KHANDAQ (UX-1, NET-01): "Members" while our own node is not online, when
     * nobody gets one, as on every client (docs/MEMBERS.md).
     */
    static String membersTitle(final Context context, final AirGroupPanel.Snapshot group, final int count,
                               final boolean writes)
    {
        switch (group.reach.heading())
        {
            case SEEN:
                return AirUi.localDigits(context, context.getString(R.string.air_group_members_seen_format, count));
            case MEMBERS:
            default:
                return context.getString(writes && AirConversationModel.nodeOnline(group.ownNode)
                                         ? R.string.air_group_who_gets_now : R.string.air_group_members);
        }
    }

    /**
     * The note over the members, for whoever may write: who gets a message now. KHANDAQ (UX-1, NET-01): our own node
     * first, in the words under the field of the chat (AirGroupPanel.showHint), as on iOS.
     */
    static String noteText(final Context context, final AirGroupPanel.Snapshot group)
    {
        final AirConversationModel.ComposeHint ownNode = AirConversationModel.ComposeHint.ownNode(group.ownNode);
        if (ownNode != null)
        {
            return context.getString(AirChatPanel.ownNodeText(ownNode));
        }
        final AirGroupModel.Reach reach = group.reach;
        switch (reach.note())
        {
            case ONLINE:
                return context.getString(R.string.air_group_who_gets_now_open_note_format, reach.online);
            case ONLINE_OF:
                return context.getString(R.string.air_group_who_gets_now_note_format, reach.online, reach.recipients());
            case HINT:
            default:
                return AirGroupPanel.hintText(context, reach);
        }
    }

    /** The rows of one part of the list; {@code photos} begins with the first of them. */
    private LinearLayout memberRows(final State s, final List<AirGroupModel.Member> members,
                                    final List<ChatBubbleUiHelper.AvatarMeta> photos, final long now)
    {
        final LinearLayout plate = AirScreenKit.plate(this);
        for (int i = 0; i < members.size(); i++)
        {
            final AirGroupModel.Member member = members.get(i);
            plate.addView(memberRow(member, photos.get(i), now,
                                    s.inTox && !member.self && !member.publicKey.isEmpty()),
                          AirScreenKit.matchWidth());
        }
        return plate;
    }

    /** A member: tile, name and the role with presence. Yours only says who you are; any other opens the actions. */
    private View memberRow(final AirGroupModel.Member member, @Nullable final ChatBubbleUiHelper.AvatarMeta photo,
                           final long now, final boolean opens)
    {
        final Resources res = getResources();
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.air_bg_row);
        // KHANDAQ (redesign v2, C06): the kit's member row (.km-person), 14 at the sides around a tile of 44.
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_14);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_10);
        row.setPaddingRelative(side, vertical, side, vertical);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android)
                             + res.getDimensionPixelSize(R.dimen.kq_space_8));

        final AirTileView tile = new AirTileView(this);
        tile.bind(member.self ? AirTileView.Kind.ME : AirTileView.Kind.PERSON, member.name,
                  AirModel.Tone.index(member.toneKey()));
        ChatBubbleUiHelper.show_member_photo(tile, photo);
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int tileSize = res.getDimensionPixelSize(R.dimen.kq_size_tile_row);
        row.addView(tile, new LinearLayout.LayoutParams(tileSize, tileSize));

        final LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        final String title = member.self ? getString(R.string.air_group_member_you_format, NameRules.isolate(member.name)) : member.name;
        // Redesign v2: the name of a person in a row at 500 (person-name), the kit's .km-name.
        final TextView nameView = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_BodyMedium, R.color.kq_ink);
        nameView.setText(title);
        nameView.setMaxLines(2);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(nameView, AirScreenKit.matchWidth());

        // Redesign v2 (the kit's km-person): the second line says the presence only; the role stands at the row's end.
        // TalkBack still hears both, as the line said them before (status).
        final String status = AirGroupPanel.statusLine(this, member, now);
        final String presence = AirGroupPanel.presenceLine(this, member, now);
        final LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        if (member.online)
        {
            // A still dot before "online", as in the list's reach line.
            final View dot = new View(this);
            dot.setBackgroundResource(R.drawable.air_bg_dot);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int dotSize = res.getDimensionPixelSize(R.dimen.kq_size_dot);
            final LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dotSize, dotSize);
            dotParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_6));
            statusRow.addView(dot, dotParams);
        }
        final TextView statusView = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        statusView.setFontFeatureSettings("tnum");
        statusView.setText(presence);
        statusView.setMaxLines(2);
        statusView.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(statusView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final LinearLayout.LayoutParams statusParams = AirScreenKit.matchWidth();
        statusParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        texts.addView(statusRow, statusParams);

        final LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0,
                                                                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                                                                    1f);
        textsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        row.addView(texts, textsParams);
        // The role at the end of the row (the kit's km-role: 13 at 500 in the second ink, at most 40% of the row);
        // none when toxcore did not say.
        final String role = AirGroupModel.isKnownRole(member.role) ? AirGroupPanel.roleName(this, member.role) : "";
        if (!role.isEmpty())
        {
            final TextView roleView = AirScreenKit.text(this, R.style.TextAppearance_KQ_Air_CaptionMedium,
                                                        R.color.kq_ink_2);
            roleView.setText(role);
            roleView.setMaxLines(2);
            roleView.setEllipsize(TextUtils.TruncateAt.END);
            roleView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
            roleView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            roleView.setMaxWidth(res.getDisplayMetrics().widthPixels * 2 / 5);
            final LinearLayout.LayoutParams roleParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            roleParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
            row.addView(roleView, roleParams);
        }
        if (opens)
        {
            // KHANDAQ (redesign v2, W4): the kit's chevron at the end of a member who opens something.
            final ImageView chevron = new ImageView(this);
            chevron.setImageResource(R.drawable.kq_ic_chevron_down);
            ImageViewCompat.setImageTintList(chevron, ColorStateList.valueOf(AirUi.color(this, R.color.kq_ink_3)));
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            // The icon set's chevron points down; to the trailing side here.
            chevron.setRotation(res.getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? 90f : -90f);
            final int glyph = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
            final LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(glyph, glyph);
            chevronParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
            row.addView(chevron, chevronParams);
        }
        // KHANDAQ (UX-1): anyone's name isolated in the words said of them, as your own is (docs/NAMES.md §6.2).
        row.setContentDescription((member.self ? title : NameRules.isolate(member.name)) + ", " + status);
        row.setFocusable(true);
        if (opens)
        {
            row.setClickable(true);
            row.setOnClickListener(v -> openMember(member));
            row.setOnLongClickListener(v -> {
                openMember(member);
                return true;
            });
            final String hint = getString(R.string.air_group_member_hint);
            ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat()
            {
                @Override
                public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
                {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(Button.class.getName());
                    info.setHintText(hint);
                }
            });
        }
        return row;
    }

    /** Files, then the service messages while there are any, then clearing the history from this device. */
    private void fillHistory(final int systemCount)
    {
        if (systemCount == historySystemCount)
        {
            return;
        }
        historySystemCount = systemCount;
        historyPlate.removeAllViews();
        // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 1): Attachments, as the person's dossier says it; the
        // conversation opens the gallery of the chat on ACTION_FILES.
        final AirSettingRow files = new AirSettingRow(this, getString(R.string.air_dossier_files), true);
        files.setOnClickListener(v -> finishWith(ACTION_FILES));
        historyPlate.addView(files, AirScreenKit.matchWidth());
        if (systemCount > 0)
        {
            final AirSettingRow system = new AirSettingRow(this, AirUi.localDigits(this, getString(
                    R.string.air_group_remove_system_format, systemCount)), false);
            system.setOnClickListener(v -> askRemoveSystem());
            historyPlate.addView(system, AirScreenKit.matchWidth());
        }
        final AirSettingRow clear = new AirSettingRow(this, getString(R.string.air_group_clear_history), false).danger();
        clear.setOnClickListener(v -> askClearHistory());
        historyPlate.addView(clear, AirScreenKit.matchWidth());
    }

    // ---- actions ----

    private void openMember(final AirGroupModel.Member member)
    {
        if (memberActionNote != null)
        {
            // A new choice: what the last one could not do is no longer the news.
            AirUi.endLine(memberActionNote);
        }
        GroupMemberActions.showActionMenu(this, groupId, member.publicKey, member.name, this::refresh);
    }

    /**
     * E21: what a member's action could not do, under the members it was chosen from, a failure in red
     * and a rule in the second ink. False when this screen is going, so the caller says it elsewhere.
     */
    boolean sayAtMembers(final CharSequence text, final boolean failed)
    {
        return sayAtMembers(text, failed, null);
    }

    /** As above; a failure with a code for support (AirErrorCode) ends in Details, which opens it. */
    boolean sayAtMembers(final CharSequence text, final boolean failed, @Nullable final String code)
    {
        final TextView note = memberActionNote;
        if (note == null || destroyed || isFinishing() || TextUtils.isEmpty(text))
        {
            return false;
        }
        AirUi.sayOnLine(note, text, failed, code);
        // Under a long list it may stand below the edge: brought into sight once it has its height.
        note.post(() -> note.requestRectangleOnScreen(new android.graphics.Rect(0, 0, note.getWidth(),
                                                                                note.getHeight()), false));
        return true;
    }

    /** 0.2.56: a tap that lands as the group turns invitation only copies and shows nothing. */
    private boolean keyShown()
    {
        final State s = shown;
        return s != null && AirGroupModel.showsKey(s.privacy);
    }

    private void copyKey(final String key)
    {
        final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null || !keyShown())
        {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.air_group_key), key));
        // From Android 13 the system shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            toast(R.string.air_group_key_copied);
        }
        else
        {
            column.announceForAccessibility(getString(R.string.air_group_key_copied));
        }
    }

    private void showQr(final String key)
    {
        final State s = shown;
        if (!keyShown())
        {
            return;
        }
        final String title = s == null ? "" : s.group.title;
        // The group's link, as on iOS (GroupJoinHelper), so a camera that reads it knows a group from a person.
        AirKeyQr.show(this, "khandaq:group:" + key, key, getString(R.string.air_group_qr_heading_format, NameRules.isolate(title)),
                      getString(R.string.air_group_qr_subtitle));
    }

    private void invite()
    {
        endInviteNote();
        final State s = shown;
        if (s == null)
        {
            return;
        }
        final Set<String> members = new HashSet<>();
        for (final AirGroupModel.Member member : s.group.members)
        {
            members.add(member.publicKey);
        }
        // The picker lists the contacts who are not in the group yet; with none it has nothing to offer,
        // and that is said here, at the button, instead of in a toast from an empty picker.
        worker().post(() -> {
            final boolean anyone = anyoneToInvite(members);
            main.post(() -> {
                if (destroyed || isFinishing())
                {
                    return;
                }
                if (!anyone)
                {
                    sayAtInvite(getString(R.string.group_invite_no_friends_available), false);
                    return;
                }
                final Intent intent = new Intent(this, FriendSelectSingleActivity.class);
                intent.putExtra("group_id", groupId);
                intent.putExtra("offline", 1);
                startActivityForResult(intent, MainActivity.SelectFriendSingleActivity_ID);
            });
        });
    }

    /** True when a contact outside the group is there to invite: the picker's own list, read the same way. */
    private static boolean anyoneToInvite(final Set<String> memberKeys)
    {
        try
        {
            final List<com.zoffcc.applications.sorm.FriendList> friends = TrifaToxService.orma.selectFromFriendList()
                    .is_relayNotEq(true).toList();
            if (friends == null)
            {
                return false;
            }
            for (final com.zoffcc.applications.sorm.FriendList friend : friends)
            {
                final String key = friend.tox_public_key_string;
                if (key != null && !memberKeys.contains(key.toUpperCase(Locale.ROOT))
                    && !FavoritesChatHelper.isFavoritesChat(key))
                {
                    return true;
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "invite:friends:EE:" + e.getMessage());
            // Unknown: let the picker decide, as before.
            return true;
        }
        return false;
    }

    /** E21: what stopped an invitation, under the Invite button: a rule in the second ink, a failure in red. */
    private void sayAtInvite(final CharSequence text, final boolean failed)
    {
        final TextView note = inviteNote;
        if (note == null || destroyed || TextUtils.isEmpty(text))
        {
            return;
        }
        AirUi.sayOnLine(note, text, failed);
    }

    private void endInviteNote()
    {
        if (inviteNote != null)
        {
            AirUi.endLine(inviteNote);
        }
    }

    /**
     * KHANDAQ (sounds v2, 30.11): the row Notifications and the note under it, for the group's muted_until; shown again
     * at the earliest muted_until still ahead while the screen is there. A choice lands through ChatMuteStore, which
     * keeps the push copy, the wake sets and Khandaq Community's choice (rule 11); the screen reads the row again when
     * the repository refreshes.
     */
    private void showMute()
    {
        if ((muteRow == null) || (muteNote == null))
        {
            return;
        }
        muteRow.removeCallbacks(muteTick);
        final long now = ChatMute.nowSec();
        muteRow.setValue(ChatMuteMenu.stateText(this, shownMutedUntil, shownChatSound, now));
        showMuteNote(ChatMute.isMuted(shownMutedUntil, now));
        final long next = ChatMute.nextChange(now, java.util.Collections.singletonList(shownMutedUntil));
        if (next > 0L)
        {
            muteRow.postDelayed(muteTick, (next - now) * 1000L + 500L);
        }
    }

    /** The row Wallpaper's value: the group's own wallpaper by the names of the row of Appearance, or Same as all. */
    private void showWallpaper()
    {
        if (wallpaperRow != null)
        {
            wallpaperRow.setValue(AirWallpapers.dossierValue(this, ProfileAppearance.chatBackground(
                    AirWallpapers.groupChat(groupId))));
        }
    }

    private void showMuteNote(final boolean muted)
    {
        setText(muteNote, getString(muted ? R.string.air_group_muted_note : R.string.air_group_unmuted_note));
    }

    private void askRemoveSystem()
    {
        AirQuestion.ask(this, getString(R.string.group_delete_system_msgs_title),
                        getString(R.string.air_group_remove_system_message),
                        getString(R.string.air_group_remove_system_action), true, () -> {
                    final String id = groupId.toLowerCase(Locale.ROOT);
                    worker().post(() -> {
                        try
                        {
                            TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(id).tox_group_peer_pubkeyEq(
                                    TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY).execute();
                        }
                        catch (Throwable e)
                        {
                            Log.i(TAG, "removeSystem:EE:" + e.getMessage());
                        }
                        // KHANDAQ (inbox #61): the group's row is drawn again from the messages left.
                        AirRepository.onGroupMessageDeleted(id);
                        refresh();
                    });
                });
    }

    private void askClearHistory()
    {
        AirQuestion.ask(this, getString(R.string.air_group_clear_history_title),
                        getString(R.string.air_group_clear_history_message), getString(R.string.air_group_clear_history),
                        true, () -> {
                    final String id = groupId;
                    worker().post(() -> {
                        clearHistoryHere(id);
                        // As on iOS, back to the conversation, which reads its now empty history on return.
                        main.post(() -> {
                            if (!destroyed)
                            {
                                finish();
                            }
                        });
                    });
                });
    }

    /**
     * Removes the group's messages from this device, with this device's copies of their files. Nothing
     * goes out: the members keep theirs (deleting single messages may retract our own for everyone, this
     * does not).
     */
    private static void clearHistoryHere(final String groupId)
    {
        final String id = groupId.toLowerCase(Locale.ROOT);
        // KHANDAQ (tester 21.11, 8256/8261): a cleared history stays cleared: the messages the members could still
        // serve in a history sync are remembered as deleted.
        HelperMessageDelete.rememberClearedGroupHistory(id);
        try
        {
            final List<GroupMessage> files = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(id)
                                                                 .TRIFA_MESSAGE_TYPEEq(
                                                                         TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
                                                                 .toList();
            if (files != null)
            {
                for (final GroupMessage m : files)
                {
                    deleteLocalCopy(m);
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "clear:files:EE:" + e.getMessage());
        }
        try
        {
            TrifaToxService.orma.deleteFromGroupMessage().group_identifierEq(id).execute();
            ChatBadgeBook.chatGone(ChatBadgeBook.groupChat(id)); // task 19 B: and the marks
            ChatResumeStore.chatGone(MessagePins.groupKey(id)); // inbox #123: and its place
        }
        catch (Throwable e)
        {
            Log.i(TAG, "clear:EE:" + e.getMessage());
        }
        // KHANDAQ (inbox #61): the group's row is drawn again without them, its unread count with it.
        AirRepository.onGroupMessageDeleted(id);
    }

    /** The file of a message, as deleting that message removes it (MainActivity.delete_selected_group_messages_asynchtask). */
    private static void deleteLocalCopy(final GroupMessage m)
    {
        try
        {
            if (m.direction == 0)
            {
                // A received file is kept in the encrypted store.
                // KHANDAQ (P0, 0.2.112): only in its folder (HelperFiletransfer.stored_name_of).
                final String name = HelperFiletransfer.stored_name_of(m.path_name, m.file_name, m.filename_fullpath,
                                                                      "deleteLocalCopy");
                if (!TextUtils.isEmpty(m.path_name) && !TextUtils.isEmpty(name))
                {
                    HelperGeneric.delete_vfs_file(m.path_name, name);
                }
            }
            else if (!m.storage_frame_work && m.filename_fullpath != null
                     && !MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR.isEmpty()
                     && m.filename_fullpath.startsWith(MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR))
            {
                // This app's copy of a file we sent; the original stays where it was picked from.
                // KHANDAQ (QA live, F4): the folder of its own the copy lies in goes with it.
                if (!HelperFiletransfer.delete_outgoing_copy(m.filename_fullpath))
                {
                    Log.i(TAG, "clear:copy:gone");
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "clear:file:EE:" + e.getMessage());
        }
    }

    /** The head's tile, loaded again only when the title or the photo changed; a photo opens whole on a tap. */
    private void showHeadTile(final State s)
    {
        final String shows = s.group.title + "\n" + AirGroupPhoto.identity(s.photo);
        if (headTile == null || shows.equals(headTileShows))
        {
            return;
        }
        headTileShows = shows;
        AirGroupPhoto.showOnTile(this, headTile, groupId, s.group.title, s.photo);
        final ChatBubbleUiHelper.AvatarMeta photo = s.photo;
        final boolean opens = photo != null && photo.loadable && !KhandaqCommunity.isCommunity(groupId);
        if (opens)
        {
            final String title = s.group.title;
            headTile.setOnClickListener(v -> AirGroupPhoto.open(this, title, photo));
            headTile.setContentDescription(getString(R.string.air_group_photo));
            headTile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        else
        {
            headTile.setOnClickListener(null);
            headTile.setClickable(false);
            headTile.setContentDescription(null);
            // The name under it says the group: the initials are not read.
            headTile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
    }

    private void openSettings()
    {
        // KHANDAQ (redesign v2, W4): Members opened from the group settings goes back to them.
        if (membersOnly && getIntent().getBooleanExtra(EXTRA_FROM_SETTINGS, false))
        {
            finish();
            return;
        }
        final Intent intent = new Intent(this, GroupInfoActivity.class);
        intent.putExtra("group_id", groupId);
        intent.putExtra(GroupInfoActivity.EXTRA_FROM_MEMBERS, membersOnly);
        // A Leave there comes back here (onActivityResult); the three-argument form, as open's.
        startActivityForResult(intent, GroupInfoActivity.REQUEST_CODE, null);
    }

    private void askLeave()
    {
        final State s = shown;
        if (s == null)
        {
            return;
        }
        // KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 1): keep the history or delete it, the person's choice.
        GroupListHolder.ask_leave(this, groupId, s.group.title,
                                  s.privacy == ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value,
                                  () -> {
                                      AirRepository.requestRefresh();
                                      finishWith(ACTION_LEFT);
                                  });
    }

    /** KHANDAQ (X-3, section 8, rules 2 and 5): Delete of a group left with its history, asked once. */
    private void askDelete()
    {
        final State s = shown;
        if (s == null)
        {
            return;
        }
        final GroupLeaveSteps.Ask ask = GroupLeaveSteps.Ask.DELETE;
        final GroupLeaveSteps.Step step = GroupLeaveSteps.step(GroupLeaveSteps.State.listed(s.left),
                                                               GroupLeaveSteps.Event.DELETE, GroupLeaveSteps.Choice.DELETE);
        AirQuestion.ask(this, getString(GroupLeaveSteps.title(ask), NameRules.isolate(s.group.title)),
                        getString(GroupLeaveSteps.message(ask, false)),
                        getString(GroupLeaveSteps.answer(ask, GroupLeaveSteps.Choice.DELETE)), true, () -> {
                    GroupListHolder.take_leave_step(groupId, step);
                    AirRepository.requestRefresh();
                    finishWith(ACTION_LEFT);
                });
    }

    /**
     * KHANDAQ (parity with iOS, AirGroupTopicWords.originalNameLine): the name the group was made with while it goes by
     * another one now (its topic); null while it goes by that name, or toxcore does not say it.
     */
    @Nullable
    static String originalLine(@Nullable final String original, @Nullable final String title)
    {
        if (original == null || original.isEmpty() || original.equals(title))
        {
            return null;
        }
        return original;
    }

    private void finishWith(final String action)
    {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_ACTION, action).putExtra(EXTRA_GROUP_ID, groupId));
        finish();
    }

    // ---- small helpers ----

    /**
     * Your role in one or two sentences; 0 while toxcore does not say. KHANDAQ (02.12.2026, GRP-05): a member of a
     * group whose founder left the writing to the moderators or to themselves reads it, so the line says that in the
     * words of the bar that stands in place of the field (AirGroupPanel.readOnlyText), not "You write in the group".
     * The founder, a moderator and an observer keep their lines, as on iOS and the desktop.
     */
    @StringRes
    static int roleWords(final int role, final AirGroupModel.ComposeRight right)
    {
        switch (role)
        {
            case AirGroupModel.ROLE_FOUNDER:
                return R.string.air_group_you_founder;
            case AirGroupModel.ROLE_MODERATOR:
                return R.string.air_group_you_moderator;
            case AirGroupModel.ROLE_USER:
                return right.asks() ? AirGroupPanel.readOnlyText(right) : R.string.air_group_you_user;
            case AirGroupModel.ROLE_OBSERVER:
                return R.string.air_group_you_observer;
            default:
                return 0;
        }
    }

    /** Sets a text only when it differs, so an unchanged read neither lays out nor speaks. */
    private static void setText(final TextView view, final CharSequence text)
    {
        if (!TextUtils.equals(view.getText(), text))
        {
            view.setText(text);
        }
    }
}
