package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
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
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
 *
 * <p>KHANDAQ (inbox #184, 21.12.2026): Attachments and the group settings stand above the members, as in Telegram and
 * WhatsApp: one plate right under your role holds Attachments, Group settings and Members, in that order; the history
 * keeps its service messages and clearing it. Nothing else moves.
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
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the dossier of a group with topics opened alone, over the
     * list of chats ({@link #openAlone}): it opens the gallery of its Files itself.
     */
    static final String EXTRA_ALONE = "air_group_dossier_alone";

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
    /**
     * KHANDAQ (GRP-31): the member list of this group was hidden or shown here (on the main thread): Members follow.
     */
    private final GroupHiddenList.Listener hiddenListChanged = changedId -> {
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
    /** KHANDAQ (GRP-16): opened alone, with no conversation under it (EXTRA_ALONE). */
    private boolean alone = false;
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
    /** The current members (AirMemberRows); null on the dossier, whose members are on Members (W4). */
    @Nullable
    private AirMemberRows currentRows;
    /** Those not seen for a long time (inbox #105), and the section they stand in under a heading of their own. */
    @Nullable
    private AirMemberRows oldRows;
    @Nullable
    private View oldSection;
    /** E21: what a member's action could not do (a role, a removal, adding them), under the members. */
    @Nullable
    private TextView memberActionNote;
    /** KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 18): "The other members are hidden", while a row is left out. */
    @Nullable
    private TextView othersHidden;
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
    /** KHANDAQ (task 46): Copy link and Share link, shown with the key (docs/LINKS.md section 5). */
    @Nullable
    private View linkRow;
    /** KHANDAQ (task 46): under Share link, while the group has a password: the link does not hold it. */
    @Nullable
    private TextView passwordNote;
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
        /**
         * KHANDAQ (task 46): the name its link and Share link give the group, as the app shows it; "" for a group with
         * none, where the title falls back to the start of its ID.
         */
        String linkName = "";
        /**
         * KHANDAQ (task 46): the group has a password, as its settings say it (AirGroupSettingsModel.passwordShown):
         * what toxcore holds, else the founder's as this device set it; false while neither says.
         */
        boolean password;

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
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the dossier of a group with topics alone, from the row of
     * the group in the list of chats: no conversation of the group under it, which would read its places. Its Files
     * opens the gallery over it, and a message chosen there the place it stands in, at the message
     * (ForumTopicScreens.openMessage); a Leave or a Delete closes it with the group's list of topics.
     */
    static void openAlone(final Context context, final String groupId)
    {
        final Intent intent = new Intent(context, AirGroupDossierActivity.class);
        intent.putExtra(EXTRA_GROUP_ID, groupId);
        intent.putExtra(EXTRA_ALONE, true);
        context.startActivity(intent);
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
        alone = getIntent().getBooleanExtra(EXTRA_ALONE, false);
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

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 6): what shows of a member's presence changed, in this
     * group or, for null, in any: the page on the screen reads it now (AirMemberPresence.changed).
     */
    static void presenceShownChanged(@Nullable final String groupIdentifier)
    {
        final AirGroupDossierActivity page = onScreen.get();
        readAgainIfShown(groupIdentifier == null && page != null ? page.groupId : groupIdentifier);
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
        GroupHiddenList.addListener(hiddenListChanged);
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
        GroupHiddenList.removeListener(hiddenListChanged);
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
        // KHANDAQ (GRP-16, 12.15; MED-29): alone, the message the gallery went to opens in the place it stands in, at
        // the message, the list of topics under it; the dossier goes then. Back without one, the dossier stays.
        if (requestCode == ChatGalleryReturn.REQUEST_CODE)
        {
            final long id = ChatGalleryReturn.messageFor(resultCode, data, groupId, true);
            if (id != ChatGalleryReturn.NONE)
            {
                ForumTopicScreens.openMessage(this, groupId, id, this::finish);
            }
            return;
        }
        GroupInvite.picked(requestCode, resultCode, data, groupId, worker(), main, this::sayAtInvite, this::refresh);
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
            // KHANDAQ (task 46): the name of the link, toxcore's or the stored one, without the title's fallback.
            final String named = HelperGroup.get_effective_group_title(groupNum, groupId);
            state.linkName = named == null ? "" : named;
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:link name:EE:" + e.getClass().getSimpleName());
        }
        state.password = Boolean.TRUE.equals(passwordShown(groupNum, groupId, selfRole));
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
        for (final View part : new View[]{keyText, copyButton, linkRow, qrLine})
        {
            if (part != null)
            {
                part.setVisibility(keyShown ? View.VISIBLE : View.GONE);
            }
        }
        if (passwordNote != null)
        {
            // A group we left: nothing here knows its password any more, so the line says nothing of it (as on iOS).
            passwordNote.setVisibility(keyShown && s.password && !s.left ? View.VISIBLE : View.GONE);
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
        // KHANDAQ (task 56, level 4): the line stands on the bar, so on a person's bars who is online takes the bar's.
        final CharSequence line = AirGroupPanel.liveHeaderLine(this, s.group,
                                                               AirBars.colour(this, AirBars.LIVE, R.color.kq_live));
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

        // KHANDAQ (inbox #184, 21.12.2026): what a member opens most stands above the members, as in Telegram and
        // WhatsApp, so a group of many keeps it within reach: Attachments, as the person's dossier says it (MED-29,
        // docs/CHAT-GALLERY.md section 1: the conversation opens the gallery of the chat on ACTION_FILES); then
        // everything else the group has: name, password, member limit, who may write (KHANDAQ, inbox #13, 27.11: the
        // line under it calls the topic the group's name, as the settings do; Khandaq Community: its topic).
        final AirSettingRow files = new AirSettingRow(this, getString(R.string.air_dossier_files), true)
                .icon(R.drawable.kq_ic_files);
        files.setId(R.id.air_group_files_row);
        files.setOnClickListener(v -> finishWith(ACTION_FILES));
        final AirSettingRow settings = new AirSettingRow(this, getString(R.string.air_group_settings), true)
                .icon(R.drawable.kq_ic_settings)
                .detail(getString(AirGroupSettingsModel.topicWords(groupId).settingsDetail));
        settings.setId(R.id.air_group_settings_row);
        settings.setOnClickListener(v -> openSettings());
        // KHANDAQ (redesign v2, W4): the members on a screen of their own, as the kit's Members; here the row that
        // opens it, with how many there are.
        final AirSettingRow members = new AirSettingRow(this, getString(R.string.air_group_members), true)
                .icon(R.drawable.kq_ic_users);
        members.setId(R.id.air_group_members_row);
        members.setOnClickListener(v -> openMembers(this, groupId, false));
        membersRow = members;
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, files, settings, members));

        // The key, and who can join with it; show() hides the key of a group open by invitation only.
        final String key = s.group.groupId.toUpperCase(Locale.ROOT);
        if (key.length() == GROUP_KEY_HEX_LENGTH)
        {
            final TextView keyLines = AirScreenKit.keyText(this, key);
            keyLines.setContentDescription(getString(R.string.air_group_key) + SpokenJoin.of(this).label
                                           + AirConversationModel.keyLines(key, 0));
            keyText = keyLines;
            privacyNote = AirScreenKit.note(this, "");
            final View copy = AirScreenKit.iconButton(this, getString(R.string.air_group_copy_key), R.drawable.kq_ic_copy);
            copy.setOnClickListener(v -> copyKey(key));
            copyButton = copy;
            invite = AirScreenKit.iconButton(this, getString(R.string.air_group_invite), R.drawable.kq_ic_user_plus);
            invite.setOnClickListener(v -> invite());
            // KHANDAQ (task 46, docs/LINKS.md section 5): the group's link, copied or shared as one's own is, under
            // them; that its password is not in it, under Share link.
            final View copyLink = AirScreenKit.iconButton(this, getString(R.string.link_copy), R.drawable.kq_ic_link);
            copyLink.setOnClickListener(v -> copyLink(key));
            final View shareLink = AirScreenKit.iconButton(this, getString(R.string.link_group_share),
                                                           R.drawable.kq_ic_share);
            shareLink.setOnClickListener(v -> shareLink(key));
            linkRow = AirScreenKit.buttonRow(this, copyLink, shareLink);
            passwordNote = AirScreenKit.note(this, getString(R.string.link_group_password_note));
            passwordNote.setVisibility(View.GONE);
            final View qr = AirScreenKit.iconButton(this, getString(R.string.air_dossier_qr), R.drawable.kq_ic_scan);
            qr.setOnClickListener(v -> showQr(key));
            qrLine = AirScreenKit.leading(qr);
            // E21: what stopped an invitation stands under the Invite button.
            inviteNote = AirScreenKit.note(this, "");
            inviteNote.setVisibility(View.GONE);
            final View keyParts = card(keyLines, privacyNote, AirScreenKit.buttonRow(this, copy, invite), linkRow,
                                       passwordNote, qrLine);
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
        final LinearLayout members = new LinearLayout(this);
        members.setOrientation(LinearLayout.VERTICAL);
        currentRows = new AirMemberRows(this, this::openMember);
        members.addView(currentRows.plate, AirScreenKit.matchWidth());
        oldRows = new AirMemberRows(this, this::openMember);
        oldSection = AirScreenKit.addSection(members, getString(R.string.air_group_members_old), null, oldRows.plate);
        othersHidden = AirScreenKit.note(this, getString(R.string.air_hidden_list_others));
        othersHidden.setVisibility(View.GONE);
        membersHeading = AirScreenKit.note(this, "");
        membersNote = AirScreenKit.note(this, "");
        memberActionNote = AirScreenKit.note(this, "");
        memberActionNote.setVisibility(View.GONE);
        AirScreenKit.addSection(column, null, null, inviteNote, search, members, othersHidden, membersHeading,
                                membersNote, memberActionNote);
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
        if (s == null || currentRows == null || oldRows == null || oldSection == null || membersHeading == null
            || membersNote == null || search == null)
        {
            return;
        }
        final List<AirGroupModel.Member> members = s.group.members;
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rules 18 to 20): while the list is hidden from us, its rows and
        // its search are the founder's, the moderators' and yours; its numbers stay those of every member.
        final List<AirGroupModel.Member> listed = listedMembers(s.group, members);
        // KHANDAQ (inbox #55, 29.11.2026; as iOS #331): once offered, the search stays, with its words, until the
        // screen closes. It went away, and emptied the field, as soon as the list fell under 20 members: with a
        // member who left a group of 20, or one the list lost for a moment.
        searchOffered = AirGroupModel.offersSearch(listed.size(), searchOffered);
        final boolean searchable = searchOffered;
        search.setVisibility(searchable ? View.VISIBLE : View.GONE);
        final boolean writes = s.group.right == AirGroupModel.ComposeRight.WRITE;
        // Under the rows, as the kit's note; not "Members" again under the title Members (W4).
        final String heading = membersTitle(this, s.group, members.size(), writes);
        setText(membersHeading, heading);
        membersHeading.setVisibility(heading.equals(getString(R.string.air_group_members)) ? View.GONE : View.VISIBLE);

        // KHANDAQ (inbox #105): the current members, then those not seen for a long time under a heading of their own.
        final String words = searchable ? query : "";
        final List<AirGroupModel.Member> current = listedMembers(s.group,
                                                                 AirGroupModel.filtered(s.group.counts.current, words));
        final List<AirGroupModel.Member> old = listedMembers(s.group,
                                                             AirGroupModel.filtered(s.group.counts.old, words));
        if (othersHidden != null)
        {
            othersHidden.setVisibility(listed.size() < members.size() ? View.VISIBLE : View.GONE);
        }
        final String note;
        if (current.isEmpty() && old.isEmpty() && searchable && !query.isEmpty())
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

        // KHANDAQ (PRS-01): the rows stay, and those that say something else now are drawn again (AirMemberRows).
        final long now = System.currentTimeMillis();
        currentRows.show(memberLines(s, current), now);
        currentRows.plate.setVisibility(current.isEmpty() ? View.GONE : View.VISIBLE);
        oldRows.show(memberLines(s, old), now);
        oldSection.setVisibility(old.isEmpty() ? View.GONE : View.VISIBLE);
        // With nobody over them (a search that found only them) the heading stands where the rows began.
        final LinearLayout.LayoutParams oldParams = (LinearLayout.LayoutParams) oldSection.getLayoutParams();
        final int gap = current.isEmpty() ? 0 : getResources().getDimensionPixelSize(R.dimen.kq_space_24);
        if (oldParams.topMargin != gap)
        {
            oldParams.topMargin = gap;
            oldSection.setLayoutParams(oldParams);
        }
    }

    /**
     * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 18): the rows the list shows, in their order: all of them, or,
     * while the list is hidden from us, the founder's, the moderators' (by the role last known) and yours.
     */
    static List<AirGroupModel.Member> listedMembers(final AirGroupPanel.Snapshot group,
                                                    final List<AirGroupModel.Member> rows)
    {
        if (!group.listHidden)
        {
            return rows;
        }
        final List<AirGroupModel.Member> listed = new ArrayList<>();
        for (final AirGroupModel.Member member : rows)
        {
            if (GroupHiddenListRules.shows(true, group.managers.contains(member.publicKey), member.self))
            {
                listed.add(member);
            }
        }
        return listed;
    }

    private List<AirMemberRows.Line> memberLines(final State s, final List<AirGroupModel.Member> members)
    {
        final List<AirMemberRows.Line> lines = new ArrayList<>();
        for (final AirGroupModel.Member member : members)
        {
            // KHANDAQ (inbox #81): a member behind whom a contact of ours is shows the contact's photo.
            lines.add(new AirMemberRows.Line(member, member.self ? null
                                                                 : AirMemberContacts.photoOf(groupId, member.publicKey),
                                             s.group.ownNode, s.inTox));
        }
        return lines;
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

    /**
     * The service messages while there are any, then clearing the history from this device. KHANDAQ (inbox #184,
     * 21.12.2026): Attachments, its first row before, stands above the members.
     */
    private void fillHistory(final int systemCount)
    {
        if (systemCount == historySystemCount)
        {
            return;
        }
        historySystemCount = systemCount;
        historyPlate.removeAllViews();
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
        if (keyShown())
        {
            copy(key, R.string.air_group_key, R.string.air_group_key_copied);
        }
    }

    /** KHANDAQ (task 46): the group's link, as one's own Copy link copies it. */
    private void copyLink(final String key)
    {
        final String link = link(key);
        if (link != null)
        {
            copy(link, R.string.link_copy, R.string.link_copied);
        }
    }

    /** {@code text} onto the clipboard under {@code label}; {@code copied} says it before Android 13. */
    private void copy(final String text, @StringRes final int label, @StringRes final int copied)
    {
        final ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null)
        {
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(label), text));
        // From Android 13 the system shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            toast(copied);
        }
        else
        {
            column.announceForAccessibility(getString(copied));
        }
    }

    /** KHANDAQ (task 46): the group's link to another app, through the share sheet with its preview (LinkShare). */
    private void shareLink(final String key)
    {
        final State s = shown;
        final String link = link(key);
        if (s != null && link != null)
        {
            LinkShare.group(this, groupId, s.linkName, link);
        }
    }

    /**
     * KHANDAQ (task 46, docs/LINKS.md section 5): the group's link, with the name it goes by; null when the key is not
     * shown (a tap that lands as the group turns invitation only) or not one.
     */
    @Nullable
    private String link(final String key)
    {
        final State s = shown;
        return s == null || !keyShown() ? null : GroupLink.of(key, s.linkName);
    }

    private void showQr(final String key)
    {
        final State s = shown;
        if (!keyShown())
        {
            return;
        }
        final String title = s == null ? "" : s.group.title;
        // KHANDAQ (task 46): the group's link of today (docs/LINKS.md), which a camera, a scanner of the app and the
        // page open alike; the link of before ("khandaq:group:") only for a key that makes no link.
        final String link = link(key);
        AirKeyQr.show(this, link != null ? link : "khandaq:group:" + key, key,
                      getString(R.string.air_group_qr_heading_format, NameRules.isolate(title)),
                      getString(R.string.air_group_qr_subtitle));
    }

    /**
     * KHANDAQ (task 46): whether the group has a password, as its settings say it (GRP-05): toxcore's answer, else the
     * founder's as this device set it; null while neither says. toxcore and the profile, so off the main thread.
     */
    @Nullable
    private static Boolean passwordShown(final long groupNum, final String groupId, final int selfRole)
    {
        Boolean held = null;
        if (groupNum >= 0)
        {
            try
            {
                held = AirGroupSettingsModel.passwordHeld(MainActivity.tox_group_get_password_size(groupNum));
            }
            catch (Throwable e)
            {
                // A native library that cannot say yet (GroupPasswordJoin.noteSetHere).
                Log.i(TAG, "read:password:EE:" + e.getClass().getSimpleName());
            }
        }
        Boolean setHere = null;
        try
        {
            setHere = GroupPasswordJoin.setHere(groupId);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:set here:EE:" + e.getClass().getSimpleName());
        }
        return AirGroupSettingsModel.passwordShown(held, selfRole == AirGroupModel.ROLE_FOUNDER, setHere);
    }

    private void invite()
    {
        endInviteNote();
        final State s = shown;
        if (s == null)
        {
            return;
        }
        GroupInvite.start(this, groupId, s.group.members, worker(), main, () -> !destroyed && !isFinishing(),
                          this::sayAtInvite);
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
     * goes to the group: the members keep theirs (deleting single messages may retract our own for everyone,
     * this does not). A member's file that still comes stops here as Cancel stops it, and the members that
     * send it are told so alone (HelperMessageDelete.stopFilesOfClearedHistory).
     */
    static void clearHistoryHere(final String groupId)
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
                // KHANDAQ (MED-16, MED-18, docs/LARGE-FILES.md section 5): before their copies go, a member's file
                // that still comes stops, its senders told, and a serve of one here whole ends.
                HelperMessageDelete.stopFilesOfClearedHistory(id, files);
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
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): alone, the dossier opens the gallery itself: there is no
        // conversation under it to show the files.
        if (alone && ACTION_FILES.equals(action))
        {
            ChatGalleryReturn.open(this, groupId, true);
            return;
        }
        // KHANDAQ (GRP-16, 12.15): a Leave or a Delete closes the list of the group's topics too, wherever the dossier
        // stands, so that the list of chats comes back, as before the topics.
        if (ACTION_LEFT.equals(action))
        {
            ForumTopicListActivity.closeFor(groupId);
        }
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
