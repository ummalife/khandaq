package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * KHANDAQ (redesign, stage 3, E13): the group conversation's parts of the design, over the activity that
 * still runs the transcript, the composer's buttons and the calls. The header (the group's tile and name,
 * with "9 members, 4 online" under the name), the line under the field with what keeps a message from going
 * and the length counter, and the bar in place of the field when you may only read. The rules are
 * AirGroupModel's; this only reads toxcore off the main thread and draws. KHANDAQ (task 19A, GRP-14): no
 * band under the bar; under the field only no connection, alone, or nobody online.
 */
final class AirGroupPanel
{
    private static final String TAG = "trifa.AirGroupPanel";

    private final GroupMessageListActivity activity;
    private final View root;
    private final Toolbar toolbar;
    private final View infoTap;
    private final AirTileView tile;
    private final TextView name;
    /** The line under the group's name: "128 members, 37 online". */
    private final TextView counts;
    private final View composer;
    private final EditText field;
    private final ImageButton micSend;
    private final View hintRow;
    private final View hintDot;
    private final TextView hint;
    /** E21: what the composer refused or what failed to send, on the line of the hint for a while. */
    private final AirComposerNotice notice;
    private final TextView counter;
    private final View readOnly;
    private final TextView readOnlyText;
    /** An observer's: why there is nobody to write to from here, in place of {@link #ask}. */
    private final TextView readOnlyWhy;
    private final TextView ask;
    private final View replyBar;

    private Snapshot shown;
    /** What the tile was last bound to: the group, its title, the key of its photo (null for the initials). */
    private String tileGroupId = null;
    private String tileTitle = null;
    private String tilePhotoKey = null;
    /**
     * KHANDAQ (docs/GROUP-PHOTO.md, redesign v2): a change of a group's photo on this device reads the open group
     * again, whole, off the main thread (GroupMessageListActivity.set_peer_count_header).
     */
    private final GroupPhotos.Listener photoListener = this::onGroupPhotoChanged;
    /**
     * KHANDAQ (GRP-31): a change of its member list, hidden or shown, reads the open group again as a change of its
     * photo does, so that "@" offers what the list says (GroupMentionInputController.showGroup).
     */
    private final GroupHiddenList.Listener hiddenListListener = this::onGroupPhotoChanged;
    /** KHANDAQ (GRP-33): a group that removed or banned us reads the open group again, its field saying why. */
    private final GroupModeration.Listener moderationListener = this::onGroupPhotoChanged;
    /** KHANDAQ (MSG-13): the bar of the steps of a search holds the place of the field (searchHoldsTheField). */
    private boolean searchHolds = false;
    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2, 7.7): whether the edit open in the field changes a row of a
     * caption in place, read by a read of its own; until it answers, the counter counts the words of a text.
     */
    private final GroupCaptionRows.OfOpenEdit captionOfEdit = new GroupCaptionRows.OfOpenEdit(this::updateCounter);
    /** KHANDAQ (PRS-01): hears each read the header shows: the members "@" offers have their online dots from it. */
    @androidx.annotation.Nullable
    Consumer<Snapshot> onShown = null;
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the title of the place of the group on screen, General's or
     * a topic's, asked each time the header is drawn (memory only); null for the group and its feed. It stands where
     * the group's name stands, and the group's name under it in place of the counts.
     */
    java.util.function.Supplier<String> placeTitle = () -> null;
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rule 53): whether the place of the group on screen is a topic
     * closed to us (ForumTopicScreens.closedToUs), asked each time the field is drawn: where we may write in the group,
     * the bar of a read-only group, The topic is closed, stands in place of its field.
     */
    java.util.function.BooleanSupplier placeClosed = () -> false;

    /**
     * KHANDAQ (inbox #5, 27.11): what the last groups opened here showed, by group, main thread only. A group
     * opened again shows it at once ({@link #showFirst}) while its new read is under way, as the conversation
     * with one person shows its first read before the first frame (AirChatPanel.start). Before, the name and
     * the picture filled in a moment after the screen, each time it opened.
     */
    private static final int REMEMBERED_GROUPS = 8;
    private static final Map<String, Snapshot> LAST_SHOWN = new LinkedHashMap<String, Snapshot>(REMEMBERED_GROUPS,
                                                                                                0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, Snapshot> eldest)
        {
            return size() > REMEMBERED_GROUPS;
        }
    };

    private final TextWatcher fieldWatcher = new TextWatcher()
    {
        @Override
        public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
        {
        }

        @Override
        public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
        {
        }

        @Override
        public void afterTextChanged(final Editable s)
        {
            // A change of the words answers a refusal: the line says who gets the message again.
            notice.end();
            updateCounter();
        }
    };

    /** What the panel shows, read off the main thread. */
    static final class Snapshot
    {
        final String groupId;
        final String title;
        /** The two parts of the dossier's list. */
        final GroupMemberCounts counts;
        final AirGroupModel.Reach reach;
        /** In the order of the dossier, both parts. */
        final List<AirGroupModel.Member> members;
        final AirGroupModel.ComposeRight right;
        /**
         * KHANDAQ (UX-1, NET-01): our own node when the group was read. While it is not online the counts and the list
         * have nobody online in them, and the dossier says its state in place of a count.
         */
        final AirModel.NetworkState ownNode;
        /** toxcore's word on the group's connection, our node aside: whether its privacy state is the group's. */
        final boolean groupConnected;
        /**
         * KHANDAQ (GRP-10, docs/GROUP-SETTINGS.md section 4, rule 9.4): while a join of the group by its ID after Enter
         * password waits for an invitation, the name of the contact to ask ("" for a member); null while none waits.
         */
        @androidx.annotation.Nullable
        String waitingInviter;
        /** KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8, rule 2): this device left the group, its history kept. */
        boolean left;
        /**
         * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 39 and 40): what a group left says under its name and in
         * place of its field: "You left this group.", or that it removed or banned us.
         */
        @androidx.annotation.StringRes
        int leftWords = R.string.group_send_left_group;
        /**
         * KHANDAQ (docs/GROUP-PHOTO.md rules 11 and 34): the group's photo for its tile, read with the rest off the
         * main thread; null for the initials, and always for Khandaq Community, which shows its logo.
         */
        @androidx.annotation.Nullable
        ChatBubbleUiHelper.AvatarMeta photo;
        /**
         * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 17): the group's member list is hidden from us: the list, its
         * search and the @mentions show the founder, the moderators and you (rules 18, 20 and 21); the numbers stay.
         */
        boolean listHidden;
        /**
         * The founder and the moderators by their key, upper case, while the list is hidden from us: their role as
         * toxcore gives it, else as this device stored it last, so that they stay listed while the group is not
         * connected (main, 22.12.2026). Empty while the list is shown.
         */
        java.util.Set<String> managers = java.util.Collections.emptySet();

        Snapshot(final String groupId, final String title, final GroupMemberCounts counts,
                 final AirGroupModel.ComposeRight right, final AirModel.NetworkState ownNode,
                 final boolean groupConnected)
        {
            this.groupId = groupId;
            this.title = title;
            this.counts = counts;
            this.reach = counts.reach;
            this.members = counts.members();
            this.right = right;
            this.ownNode = ownNode;
            this.groupConnected = groupConnected;
        }
    }

    AirGroupPanel(final GroupMessageListActivity activity)
    {
        this.activity = activity;
        root = activity.findViewById(android.R.id.content);
        toolbar = activity.findViewById(R.id.toolbar);
        infoTap = activity.findViewById(R.id.ml_header_group_info_tap);
        tile = activity.findViewById(R.id.air_group_tile);
        name = activity.findViewById(R.id.ml_maintext);
        // One line that ends in an ellipsis (AirChatPanel says why).
        name.setSingleLine(true);
        counts = activity.findViewById(R.id.air_group_counts);
        composer = activity.findViewById(R.id.emoji_bar);
        field = activity.findViewById(R.id.ml_new_message);
        micSend = activity.findViewById(R.id.ml_button_recaudio);
        hintRow = activity.findViewById(R.id.air_compose_hint_row);
        hintDot = activity.findViewById(R.id.air_compose_dot);
        hint = activity.findViewById(R.id.air_compose_hint);
        counter = activity.findViewById(R.id.air_compose_counter);
        notice = new AirComposerNotice(hint, hintDot, this::redrawHint);
        readOnly = activity.findViewById(R.id.air_group_read_only);
        readOnlyText = activity.findViewById(R.id.air_group_read_only_text);
        // A live region of its layout, which a role given or taken changes: it tells nothing under a lock (SEC-01,
        // docs/DESIGN-spaces.md 7.1).
        SpokenOnce.quietUnderLock(readOnlyText);
        readOnlyWhy = activity.findViewById(R.id.air_group_read_only_why);
        ask = activity.findViewById(R.id.air_group_ask);
        replyBar = activity.findViewById(R.id.chat_reply_preview_bar);

        // Both before the activity binds its helpers: the microphone keeps the design's tint between the
        // send arrow's turns, and the reply and edit bar takes the design's colours.
        // KHANDAQ (task 42, compact composer): the microphone is a bare glyph in the paperclip's tint, and only Send
        // takes the round plate of the action colour (ChatInputBarHelper.applyLook).
        micSend.setTag(R.id.air_mic_tint, AirChatPanel.bareTint(activity));
        micSend.setTag(R.id.air_mic_plate, Boolean.TRUE);
        if (replyBar != null)
        {
            replyBar.setTag(R.id.air_reply_style, Boolean.TRUE);
        }
    }

    /** After the activity bound the composer: the design's look and the panel's own listeners. */
    void start()
    {
        AirChatPanel.styleWindow(activity, root);
        styleHeader();
        AirChatPanel.styleComposer(activity, composer, field, micSend);
        AirChatPanel.styleReplyBar(activity);
        AirChatPanel.styleVoiceBar(activity, GroupMessageListActivity.voiceRecordingUiHelper);

        // The title and the line under the field each read as one sentence.
        counts.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        counter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        ViewCompat.setScreenReaderFocusable(hintRow, true);
        // A line longer than the row wraps rather than being cut (a long translation, a large text size),
        // as the iOS line does (AirComposeHintView).
        hint.setMaxLines(Integer.MAX_VALUE);

        AirUi.markAsButton(infoTap);
        AirUi.markAsButton(ask);
        ask.setOnClickListener(v -> askModerator());
        field.addTextChangedListener(fieldWatcher);
        updateCounter();
        GroupPhotos.addListener(photoListener);
        GroupHiddenList.addListener(hiddenListListener);
        GroupModeration.addListener(moderationListener);
    }

    /** The activity is going away: nothing of it is told of a group's photo any more. */
    void stop()
    {
        GroupPhotos.removeListener(photoListener);
        GroupHiddenList.removeListener(hiddenListListener);
        GroupModeration.removeListener(moderationListener);
    }

    private void onGroupPhotoChanged(final String groupId)
    {
        final String open = GroupMessageListActivity.group_id;
        if (open != null && open.equalsIgnoreCase(groupId) && !activity.isFinishing())
        {
            activity.set_peer_count_header();
        }
    }

    /** The header in the design's colours; GroupMessageListActivity.apply_chat_header calls it. */
    void styleHeader()
    {
        final int ink = AirUi.color(activity, R.color.kq_ink);
        toolbar.setBackgroundColor(AirUi.color(activity, R.color.kq_surface));
        final Drawable navigation = toolbar.getNavigationIcon();
        if (navigation != null)
        {
            DrawableCompat.setTint(navigation.mutate(), ink);
        }
        final Drawable overflow = toolbar.getOverflowIcon();
        if (overflow != null)
        {
            DrawableCompat.setTint(overflow.mutate(), ink);
        }
        final ActionBar bar = activity.getSupportActionBar();
        if (bar != null)
        {
            bar.setDisplayShowTitleEnabled(false);
        }
        name.setTextColor(ink);
        infoTap.setBackgroundResource(R.drawable.air_bg_icon_button);
        // KHANDAQ (task 56, level 4): on a person's bars, as a person's conversation (AirChatPanel.barsOnHeader); who
        // is online in the counts takes the bar's online as they are bound.
        AirChatPanel.barsOnHeader(activity, toolbar, activity.findViewById(R.id.air_group_rule), name, counts, infoTap,
                                  activity.findViewById(R.id.ml_search_icon), activity.findViewById(R.id.ml_video_icon));
    }

    // ---- reading ----

    /**
     * KHANDAQ (task 19A, PWR-02): what a tick of an open group sees for a few calls into toxcore: our own node's
     * state, the group's number, whether it is connected, how many peers toxcore lists, our role, the voice and the
     * privacy states. Null for a group with a stand-in (AirLiveOverride), which is read whole.
     */
    @androidx.annotation.Nullable
    static String quickLook(@androidx.annotation.Nullable final String groupId)
    {
        if (groupId == null || AirLiveOverride.group(groupId) != null)
        {
            return null;
        }
        final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        final StringBuilder look = new StringBuilder().append(AirNetworkActivity.stateNow()).append('|').append(groupNum);
        if (groupNum >= 0)
        {
            try
            {
                look.append('|').append(MainActivity.tox_group_is_connected(groupNum))
                    .append('|').append(MainActivity.tox_group_peer_count(groupNum))
                    .append('|').append(MainActivity.tox_group_self_get_role(groupNum))
                    .append('|').append(MainActivity.tox_group_get_voice_state(groupNum))
                    .append('|').append(MainActivity.tox_group_get_privacy_state(groupNum));
            }
            catch (Throwable e)
            {
                return null;
            }
        }
        return look.toString();
    }

    /**
     * KHANDAQ (task 19A, PWR-02): whether a tick of an open group reads it whole. A whole read ({@link #read}) is
     * O(members) in toxcore and the database, and the conversation's header ticked one every 2 to 5 s, its dossier one
     * every 3 s, with nothing changed. A tick reads whole only when the {@link #quickLook} changed, or once
     * {@link #WHOLE_EVERY_MS} passed since the last whole read, so the words that age (a member's "offline for 25
     * minutes", the members seen in 30 days) still move on. A read asked for (a member came or went, a change of
     * ours, the screen back in front) is always whole.
     */
    static final class Look
    {
        static final long WHOLE_EVERY_MS = 30_000L;

        private String seenGroup = null;
        private String seen = null;
        private long wholeAtMs = 0L;

        synchronized boolean readWhole(final String groupId, final boolean asked, final long nowMs)
        {
            final String look = quickLook(groupId);
            if (!asked && look != null && look.equals(seen) && TextUtils.equals(groupId, seenGroup)
                && nowMs >= wholeAtMs && nowMs - wholeAtMs < WHOLE_EVERY_MS)
            {
                return false;
            }
            seenGroup = groupId;
            seen = look;
            wholeAtMs = nowMs;
            return true;
        }
    }

    /** A tick's read: the group read whole, or null when {@code look} says nothing changed. */
    @androidx.annotation.Nullable
    static Snapshot readIfChanged(final Look look, final String groupId, final boolean asked, final long nowMs)
    {
        return look.readWhole(groupId, asked, nowMs) ? read(groupId) : null;
    }

    /** The group as the panel shows it: toxcore and the database, so never on the main thread. */
    static Snapshot read(final String groupId)
    {
        final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
        final String title = title(groupId, groupNum);
        boolean connected = false;
        int selfRole = -1;
        int voice = AirGroupModel.VOICE_ALL;
        int toxPrivacy = AirGroupModel.PRIVACY_UNKNOWN;
        final AirLiveOverride.Source standIn = AirLiveOverride.group(groupId);
        if (standIn != null)
        {
            connected = standIn.groupConnected(groupId);
            selfRole = standIn.groupSelfRole(groupId);
        }
        else if (groupNum >= 0)
        {
            try
            {
                connected = MainActivity.tox_group_is_connected(groupNum)
                            == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
                selfRole = MainActivity.tox_group_self_get_role(groupNum);
                voice = MainActivity.tox_group_get_voice_state(groupNum);
                toxPrivacy = MainActivity.tox_group_get_privacy_state(groupNum);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read:state:EE:" + e.getMessage());
            }
        }

        // KHANDAQ (inbox #81): the contacts behind members, read here so that the first look has their photos. KHANDAQ
        // (PRS-02): and before the members, whose presence shows as the contact behind them has it (AirMemberPresence).
        AirMemberContacts.readNow(groupId);

        // KHANDAQ (GRP-31): whether the list is hidden from us, our role as read above (none for a group we left).
        final boolean listHidden = GroupHiddenList.hiddenFrom(groupId, selfRole);
        final java.util.Set<String> managers = new java.util.HashSet<>();
        // KHANDAQ (inbox #105): what GroupMemberCounts, the one rule of every client, counts and lists.
        AirGroupModel.Member self = null;
        final List<AirGroupModel.Member> live = new ArrayList<>();
        final List<AirGroupModel.Member> known = new ArrayList<>();
        HelperGroup.GroupMembersRead read = new HelperGroup.GroupMembersRead();
        try
        {
            read = HelperGroup.read_members_for_counts(groupId);
            for (final HelperGroup.GroupMemberDisplay display : read.members)
            {
                if (display == null || TextUtils.isEmpty(display.pubkey))
                {
                    continue;
                }
                // A role only where the row shows one (AirGroupModel.shownRole): another member's waits for
                // the group to be connected. One toxcore does not list has the role stored with its row (roleOf).
                final int heldRole = display.self ? selfRole
                                                  : display.listed
                                                    ? roleOf(groupId, groupNum, display.pubkey, connected)
                                                    : display.stored_role;
                final int role = AirGroupModel.shownRole(connected, display.self, heldRole);
                if (listHidden)
                {
                    // KHANDAQ (GRP-31): the role last known, toxcore's, else the one stored here (main, 22.12.2026).
                    final int lastRole = display.self || (display.listed && connected)
                                         ? heldRole
                                         : display.listed ? roleOf(groupId, groupNum, display.pubkey, true)
                                                          : display.stored_role;
                    if (GroupPhotoRules.isManager(lastRole))
                    {
                        managers.add(display.pubkey.trim().toUpperCase(java.util.Locale.ROOT));
                    }
                }
                // The old member list labels our own row "Name (you)"; the dossier says who you are itself,
                // and the tile takes its letters from the name, so ours is read without that suffix.
                final String name = display.self
                                    ? HelperFriend.format_group_peer_list_display_name(
                                            display.pubkey, HelperGroup.resolve_group_self_raw_name(groupNum))
                                    : display.name;
                final boolean online = AirGroupModel.shownOnline(
                        connected, display.self, HelperGroup.is_group_peer_online(display.connection_status));
                final AirGroupModel.Member member = new AirGroupModel.Member(
                        display.pubkey, name, role, online, display.last_seen_ms, display.self,
                        !display.self && AirMemberPresence.approximate(groupId, display.pubkey));
                if (display.self)
                {
                    self = member;
                }
                else
                {
                    (display.listed ? live : known).add(member);
                }
            }
            for (final String key : read.listed_left_out)
            {
                // In toxcore's count and in no list: GroupMemberCounts takes the key only.
                live.add(new AirGroupModel.Member(key, "", AirGroupModel.ROLE_UNKNOWN, false, 0L, false));
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "read:members:EE:" + e.getMessage());
        }

        // KHANDAQ (UX-1, NET-01): toxcore counts a group connected, and its members online, for a while after the network
        // goes. While our own node is not online none of that is known: the group counts as not connected and nobody
        // in it, you neither, is online, in its header, its dossier, a member's dossier and the list of whom to ask
        // alike (as iOS, AirGroupMembers.counts). What toxcore says of the group's privacy and roles stays its word.
        final AirModel.NetworkState ownNode = AirNetworkActivity.stateNow();
        final boolean presenceKnown = connected && AirConversationModel.nodeOnline(ownNode);
        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.privacyToShow(toxPrivacy, connected, HelperGroup.stored_group_privacy(groupId)),
                presenceKnown, System.currentTimeMillis(), self, live, known, read.gone, read.own_previous,
                read.peer_count);
        final AirGroupModel.ComposeRight right = selfRole < 0 ? AirGroupModel.ComposeRight.WRITE
                                                              : AirGroupModel.ComposeRight.make(selfRole, voice);
        final Snapshot snapshot = new Snapshot(groupId, title, counts, right, ownNode, connected);
        snapshot.waitingInviter = waitingInviter(groupId);
        snapshot.left = HelperGroup.is_group_we_left(groupId);
        snapshot.leftWords = GroupModeration.leftWords(groupId);
        snapshot.listHidden = listHidden;
        snapshot.managers = managers;
        snapshot.photo = photoOf(groupId);
        return snapshot;
    }

    /** The group's photo (GroupPhotos.photo: the database and the store, off the main thread); null when unreadable. */
    @androidx.annotation.Nullable
    private static ChatBubbleUiHelper.AvatarMeta photoOf(final String groupId)
    {
        try
        {
            return GroupPhotos.photo(groupId);
        }
        catch (Exception e)
        {
            Log.i(TAG, "photoOf:EE:" + e.getMessage());
            return null;
        }
    }

    /** KHANDAQ (GRP-10, rule 9.4): the contact the line asks while a join by the group's ID waits ("" for a member). */
    @androidx.annotation.Nullable
    static String waitingInviter(final String groupId)
    {
        final String key = GroupPasswordJoin.lineFor(groupId);
        if (key == null)
        {
            return null;
        }
        if (!key.isEmpty() && HelperFriend.lookup_friendlist_by_pubkey(key) != null)
        {
            final String name = HelperFriend.get_friend_name_from_pubkey(key);
            return name == null ? "" : name.trim();
        }
        return "";
    }

    /** KHANDAQ (GRP-10, rule 9.4): the words of the line for {@link Snapshot#waitingInviter}. */
    static String waitingText(final Context context, final String inviter)
    {
        return inviter.isEmpty() ? context.getString(R.string.air_group_ask_member)
                                 : context.getString(R.string.air_group_ask_inviter_format, NameRules.isolate(inviter));
    }

    /** The group's name as the panel shows it: toxcore's title, else the stored one, else the start of its ID. */
    private static String title(final String groupId, final long groupNum)
    {
        final String title = HelperGroup.get_effective_group_title(groupNum, groupId);
        if (TextUtils.isEmpty(title))
        {
            // As the group's row in the list (AirRepository.groupEntry) names it.
            return groupId.substring(0, Math.min(8, groupId.length()));
        }
        return title;
    }

    /**
     * Your role in the group as {@link #read} takes it, the stand-in of a debug build first, then toxcore;
     * -1 when neither says. One quick read, as the member menu makes on a tap: the private message
     * sheet asks it when it opens and again on Send (AirGroupModel.writesPrivately).
     */
    /**
     * KHANDAQ (MESSAGE-MENU.md 2.2): what we may write in the group now, by our role and who may write there, as the
     * group's own field has it (read): WRITE while toxcore does not say our role.
     */
    static AirGroupModel.ComposeRight composeRight(final String groupId)
    {
        final int role = selfRole(groupId);
        if (role < 0)
        {
            return AirGroupModel.ComposeRight.WRITE;
        }
        int voice = AirGroupModel.VOICE_ALL;
        if (AirLiveOverride.group(groupId) == null)
        {
            try
            {
                final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
                voice = groupNum < 0 ? AirGroupModel.VOICE_ALL : MainActivity.tox_group_get_voice_state(groupNum);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "composeRight:EE:" + e.getMessage());
            }
        }
        return AirGroupModel.ComposeRight.make(role, voice);
    }

    static int selfRole(final String groupId)
    {
        final AirLiveOverride.Source standIn = AirLiveOverride.group(groupId);
        if (standIn != null)
        {
            return standIn.groupSelfRole(groupId);
        }
        try
        {
            final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            return groupNum < 0 ? -1 : MainActivity.tox_group_self_get_role(groupNum);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "selfRole:EE:" + e.getMessage());
            return -1;
        }
    }

    /**
     * The member's role as the group screens show it (AirGroupModel.shownRole): yours always, another
     * member's none while the group is not connected, so the dossier, the member's own screen and the
     * member menu say the same.
     */
    static int roleOf(final String groupId, final long groupNum, final String publicKey)
    {
        boolean connected = false;
        if (groupNum >= 0)
        {
            try
            {
                connected = MainActivity.tox_group_is_connected(groupNum)
                            == TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
                final String selfKey = MainActivity.tox_group_self_get_public_key(groupNum);
                if (publicKey != null && publicKey.equalsIgnoreCase(selfKey))
                {
                    return AirGroupModel.shownRole(connected, true, MainActivity.tox_group_self_get_role(groupNum));
                }
            }
            catch (Throwable ignored)
            {
                // toxcore does not know the group: not connected.
            }
        }
        return roleOf(groupId, groupNum, publicKey, connected);
    }

    /**
     * As above, for a reader that already asked whether the group is connected: toxcore's role while the
     * member is in the peer list and confirmed, else the one last stored here. A role no row would show is not
     * looked up.
     */
    static int roleOf(final String groupId, final long groupNum, final String publicKey, final boolean groupConnected)
    {
        if (!groupConnected)
        {
            return AirGroupModel.ROLE_UNKNOWN;
        }
        if (groupNum >= 0)
        {
            try
            {
                final long peerId = MainActivity.tox_group_peer_by_public_key(groupNum, publicKey);
                // KHANDAQ (QA live 2026-11-14): a member toxcore lists again, unconfirmed, while it reconnects is
                // reported as a plain member (HelperGroup.group_peer_role_is_known): the stored role then.
                if (HelperGroup.group_peer_role_is_known(groupNum, peerId))
                {
                    final int role = MainActivity.tox_group_peer_get_role(groupNum, peerId);
                    if (AirGroupModel.isKnownRole(role))
                    {
                        return role;
                    }
                }
            }
            catch (Throwable ignored)
            {
                // Not in the peer list now: the stored role below.
            }
        }
        try
        {
            final com.zoffcc.applications.sorm.GroupPeerDB stored = HelperGroup.lookup_group_peer_by_pubkey(groupId,
                                                                                                           publicKey);
            if (stored != null && AirGroupModel.isKnownRole(stored.Tox_Group_Role))
            {
                return stored.Tox_Group_Role;
            }
        }
        catch (Throwable ignored)
        {
            // No stored row.
        }
        return AirGroupModel.ROLE_UNKNOWN;
    }

    // ---- drawing ----

    /**
     * KHANDAQ (inbox #5, 27.11): before the first read comes back, what the group showed the last time it was
     * open here, else its name and picture, so the header does not fill in a moment after the screen. The
     * read that follows (show) puts what is true now in their place. Main thread.
     */
    void showFirst(final String groupId)
    {
        if (TextUtils.isEmpty(groupId))
        {
            return;
        }
        // KHANDAQ (GRP-16): the field of a topic closed to us is not there before the first read either (show).
        if (placeClosed.getAsBoolean())
        {
            composer.setVisibility(View.GONE);
            hintRow.setVisibility(View.GONE);
        }
        final Snapshot last = LAST_SHOWN.get(groupId.toLowerCase(Locale.ROOT));
        if (last != null)
        {
            show(last);
            return;
        }
        // Two quick questions to toxcore, or one row of the database when it does not know the group.
        final String title = title(groupId, HelperGroup.tox_group_by_groupid__wrapper(groupId));
        setText(name, title);
        bindTile(groupId, title, null);
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): General or a topic says its title, the group's name
        // under it.
        final String place = placeTitle.get();
        if (place != null)
        {
            setText(name, place);
            setText(counts, title);
        }
    }

    /** KHANDAQ (GRP-16): the title of the place changed (the topics of the group were read): the header follows. */
    void placeChanged()
    {
        if (shown != null)
        {
            show(shown);
        }
        else
        {
            final String place = placeTitle.get();
            if (place != null)
            {
                setText(name, place);
            }
        }
    }

    /** KHANDAQ (GRP-16): the title of the place on screen, General's or a topic's, said before {@code spoken}. */
    private void placeFirst(final StringBuilder spoken, @androidx.annotation.Nullable final String place)
    {
        if (place == null)
        {
            return;
        }
        final StringBuilder first = new StringBuilder(NameRules.isolate(place));
        appendSentence(first, spoken.toString(), SpokenJoin.of(activity));
        spoken.replace(0, spoken.length(), first.toString());
    }

    /**
     * KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the read the header shows now, whose photo the group's faces of its
     * call show too (GroupMessageListActivity.bind_ngc_faces); null before the first read.
     */
    @androidx.annotation.Nullable
    Snapshot shown()
    {
        return shown;
    }

    /** KHANDAQ (task 16, stage 3, part 2): the group's name as the header shows it now; null before the first read. */
    String shownTitle()
    {
        final Snapshot s = shown;
        return (s == null) ? null : s.title;
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 4): the bar of the steps of a search holds the place of the field
     * (ChatSearchSession): the field, its line and the bar of a group that is read only give way while it is open, and
     * come back as the group's state says once it closes.
     */
    void searchHoldsTheField(final boolean holds)
    {
        if (searchHolds == holds)
        {
            return;
        }
        searchHolds = holds;
        if (holds)
        {
            composer.setVisibility(View.GONE);
            hintRow.setVisibility(View.GONE);
            readOnly.setVisibility(View.GONE);
        }
        else if (shown != null)
        {
            show(shown);
        }
    }

    void show(final Snapshot s)
    {
        if (s == null)
        {
            return;
        }
        shown = s;
        LAST_SHOWN.put(s.groupId.toLowerCase(Locale.ROOT), s);
        if (onShown != null)
        {
            onShown.accept(s);
        }
        // KHANDAQ (GRP-16): General or a topic says its title, the group's name under it.
        final String place = placeTitle.get();
        setText(name, (place != null) ? place : s.title);
        bindTile(s.groupId, s.title, s.photo);
        // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34, Q7): the group's face in its call takes the same photo, the call
        // going on or not (main, 22.12.2026).
        activity.show_ngc_group_photo(s.groupId, s.photo);
        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 1): the card of Khandaq Community, while we are in it.
        AirCommunityCard.bind(root, s.groupId, !s.left);

        // KHANDAQ (UX-1, 02.12.2026): while our own node is not online, nothing of the members' presence is known:
        // the line says the state of our node in the words of the Network screen, with no count (head-and-field,
        // "Our own node is off or connecting"). toxcore keeps a group connected for a while after the network goes,
        // so the counts of before stood there, "6 online" with no network.
        final AirModel.NetworkState own = AirNetworkActivity.stateNow();
        final boolean nodeOnline = AirConversationModel.nodeOnline(own);
        // KHANDAQ (GRP-19): a group left says so under its name, as in its dossier (headerLine).
        final String header = s.left ? activity.getString(s.leftWords)
                                     : nodeOnline ? headerText(activity, s.reach)
                                                  : activity.getString(AirNetworkActivity.titleOf(own));
        // KHANDAQ (redesign v2, group head): who is online now in live, as the list's dot; the rest in ink-2.
        if (place != null)
        {
            // KHANDAQ (GRP-16): the group's name under the title of its place.
            setText(counts, s.title);
        }
        else
        {
            setText(counts, s.left || !nodeOnline ? header
                                                  : liveCounts(s.reach.header(), membersText(activity, s.reach), header,
                                                               AirBars.colour(activity, AirBars.LIVE, R.color.kq_live)));
        }
        final boolean writes = s.right == AirGroupModel.ComposeRight.WRITE;
        // KHANDAQ (UX-1): the group's name stands isolated before our words (docs/NAMES.md §6.2).
        final StringBuilder title = new StringBuilder(NameRules.isolate(s.title));
        // KHANDAQ (GRP-16): General or a topic is said first, then the group it is of.
        placeFirst(title, place);
        appendSentence(title, header, SpokenJoin.of(activity));
        setDescription(infoTap, title.toString());

        if (GroupLeaveSteps.field(GroupLeaveSteps.State.listed(s.left)) == GroupLeaveSteps.Field.LEFT_BAR)
        {
            // KHANDAQ (X-3, section 8, rule 2): a group left with its history: nothing comes and nothing goes, the
            // field gives way to "You left this group.". The field held by a search (searchHoldsTheField) was there
            // too: a reply begun in it goes as well.
            if ((composer.getVisibility() == View.VISIBLE) || searchHolds)
            {
                ChatReplyPreviewController.clear();
            }
            composer.setVisibility(View.GONE);
            hintRow.setVisibility(View.GONE);
            readOnly.setVisibility(View.VISIBLE);
            setText(readOnlyText, activity.getString(s.leftWords));
            ask.setVisibility(View.GONE);
            readOnlyWhy.setVisibility(View.GONE);
        }
        else if (writes && placeClosed.getAsBoolean())
        {
            // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rule 53): a topic closed takes nothing of a member who
            // is no manager: the bar of a read-only group stands in place of its field, and a reply begun goes with
            // the field, as when the group is read only. A founder and a moderator still write in it.
            if ((composer.getVisibility() == View.VISIBLE) || searchHolds)
            {
                ChatReplyPreviewController.clear();
            }
            composer.setVisibility(View.GONE);
            hintRow.setVisibility(View.GONE);
            readOnly.setVisibility(View.VISIBLE);
            setText(readOnlyText, activity.getString(R.string.forum_topic_closed));
            ask.setVisibility(View.GONE);
            readOnlyWhy.setVisibility(View.GONE);
        }
        else if (writes)
        {
            readOnly.setVisibility(View.GONE);
            composer.setVisibility(View.VISIBLE);
            showHint(s.reach);
            updateCounter();
        }
        else
        {
            // In place of the field: why, and whom to ask. A reply or a correction begun before cannot go
            // any more, so its bar goes with the field.
            if ((composer.getVisibility() == View.VISIBLE) || searchHolds)
            {
                ChatReplyPreviewController.clear();
            }
            composer.setVisibility(View.GONE);
            hintRow.setVisibility(View.GONE);
            readOnly.setVisibility(View.VISIBLE);
            setText(readOnlyText, activity.getString(readOnlyText(s.right)));
            if (s.right.asks())
            {
                readOnlyWhy.setVisibility(View.GONE);
                ask.setVisibility(View.VISIBLE);
                final boolean canAsk = !AirGroupModel.moderators(s.members).isEmpty();
                setText(ask, activity.getString(s.right.asksFounder() ? R.string.air_group_ask_founder
                                                                      : R.string.air_group_ask_moderator));
                ask.setEnabled(canAsk);
                ask.setAlpha(canAsk ? 1f : 0.5f);
                setDescription(ask, canAsk ? null
                                           : ask.getText() + SpokenJoin.of(activity).sentences
                                             + activity.getString(R.string.air_group_ask_nobody));
            }
            else
            {
                // An observer: toxcore refuses their private messages too (AirGroupModel.writesPrivately),
                // so no button leads to one; the line says so, word for word as on the computer.
                ask.setVisibility(View.GONE);
                setText(readOnlyWhy, activity.getString(R.string.air_group_observer_no_private));
                readOnlyWhy.setVisibility(View.VISIBLE);
            }
        }
        if (searchHolds)
        {
            composer.setVisibility(View.GONE);
            hintRow.setVisibility(View.GONE);
            readOnly.setVisibility(View.GONE);
        }
    }

    /**
     * "9 members, 4 online", or "52 online" in a public group: the line under the group's name, in the conversation and
     * its dossier.
     */
    static String headerText(final Context context, final AirGroupModel.Reach reach)
    {
        final String members = membersText(context, reach);
        switch (reach.header())
        {
            case OFFLINE:
                return context.getString(R.string.air_group_header_open_offline);
            case ONLY_YOU:
                return context.getString(R.string.air_group_header_open_none);
            case ONLINE:
                return context.getString(R.string.air_reach_group_online, reach.online);
            case MEMBERS_OFFLINE:
                return context.getString(R.string.air_group_header_offline_format, members);
            case MEMBERS_ONLY_YOU:
                return context.getString(R.string.air_group_header_none_format, members);
            case MEMBERS_ONLINE:
            default:
                return context.getString(R.string.air_group_header_format, members, reach.online);
        }
    }

    /**
     * KHANDAQ (redesign v2, W4): {@link #headerLine} with who is online in live ({@link #liveCounts}), as the chat's
     * header says it, for Members and the group settings' card; the plain line while our node is not online or the
     * group was left.
     */
    static CharSequence liveHeaderLine(final Context context, final Snapshot s)
    {
        return liveHeaderLine(context, s, AirUi.color(context, R.color.kq_live));
    }

    /**
     * KHANDAQ (task 56, level 4): {@link #liveHeaderLine(Context, Snapshot)} with who is online in {@code live}: the
     * bar's online where the line stands on a person's bar (under the title of Members).
     */
    static CharSequence liveHeaderLine(final Context context, final Snapshot s, @ColorInt final int live)
    {
        final String header = headerLine(context, s);
        if (s.left || !AirConversationModel.nodeOnline(s.ownNode))
        {
            return header;
        }
        return liveCounts(s.reach.header(), membersText(context, s.reach), header, live);
    }

    static String membersText(final Context context, final AirGroupModel.Reach reach)
    {
        return context.getResources().getQuantityString(R.plurals.air_group_members_count, reach.total, reach.total);
    }

    /**
     * KHANDAQ (redesign v2, group head): {@code header}, {@link #headerText}'s words of a reach of {@code kind} with
     * {@code members}, with the members online in {@code live}: all of "52 online" in a public group, the part after
     * the members in "9 members, 4 online". Nothing is live while no one else is online or the group is not connected,
     * nor in a language whose words do not begin with the members.
     */
    static CharSequence liveCounts(final AirGroupModel.Reach.Header kind, final String members, final String header,
                                   @ColorInt final int live)
    {
        final int start = liveStart(kind, members, header);
        if (start < 0)
        {
            return header;
        }
        final SpannableString spanned = new SpannableString(header);
        spanned.setSpan(new ForegroundColorSpan(live), start, header.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return spanned;
    }

    /** The comma of a list in the app's languages: Latin, Arabic, Ethiopic, Chinese and Japanese. */
    private static final String LIST_SEPARATORS = ",\u060c\u1363\u3001\uff0c";

    /** Where the live part of {@code header} begins; -1 when none of it is. */
    static int liveStart(final AirGroupModel.Reach.Header kind, final String members, final String header)
    {
        if (kind == AirGroupModel.Reach.Header.ONLINE)
        {
            return header.isEmpty() ? -1 : 0;
        }
        if (kind != AirGroupModel.Reach.Header.MEMBERS_ONLINE || members.isEmpty() || !header.startsWith(members))
        {
            return -1;
        }
        int start = members.length();
        // The separator after the members: ", " and its forms in the app's languages.
        while (start < header.length() && (Character.isWhitespace(header.charAt(start))
                                           || LIST_SEPARATORS.indexOf(header.charAt(start)) >= 0))
        {
            start++;
        }
        return start < header.length() ? start : -1;
    }

    /**
     * KHANDAQ (UX-1, NET-01): the line under the name of a group in its dossier: the state of our own node in the words
     * of the Network screen while it is not online, as the chat's header says it (show), else the count.
     */
    static String headerLine(final Context context, final Snapshot s)
    {
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a group left says so, not that it is not connected.
        if (s.left)
        {
            return context.getString(s.leftWords);
        }
        return AirConversationModel.nodeOnline(s.ownNode) ? headerText(context, s.reach)
                                                          : context.getString(AirNetworkActivity.titleOf(s.ownNode));
    }

    /**
     * The line under the field: what keeps a message from going now (also the group dossier's note); empty while it
     * goes. KHANDAQ (task 19A, GRP-14): only the waiting kinds have words (docs/MEMBERS.md); who gets a message is
     * the header's count and the dossier's.
     */
    static String hintText(final Context context, final AirGroupModel.Reach reach)
    {
        switch (reach.hint())
        {
            case OFFLINE:
                return context.getString(R.string.air_group_hint_offline);
            case ALONE:
                return context.getString(R.string.air_group_hint_alone);
            case NOBODY:
                return context.getString(R.string.air_group_hint_none);
            case ONE_OTHER:
            case ALL:
            case OPEN:
            case SOME:
            default:
                return "";
        }
    }

    /**
     * E21: a refusal or a failed send on the line under the field; false while this phone only reads the
     * group and there is no field to say it under.
     */
    boolean sayAtComposer(final CharSequence text, final boolean failed)
    {
        return sayAtComposer(text, failed, null);
    }

    /** {@link #sayAtComposer} for a failure with a code for support, opened from Details under the field. */
    boolean sayAtComposer(final CharSequence text, final boolean failed,
                          @androidx.annotation.Nullable final String code)
    {
        if (composer.getVisibility() != View.VISIBLE)
        {
            return false;
        }
        notice.show(text, failed, code);
        updateHintRow();
        return true;
    }

    /** The line's own words once a notice is over. */
    private void redrawHint()
    {
        updateCounter();
        final Snapshot s = shown;
        if (s != null)
        {
            showHint(s.reach);
        }
        else
        {
            setText(hint, "");
            hintDot.setVisibility(View.GONE);
            updateHintRow();
        }
    }

    private void showHint(final AirGroupModel.Reach reach)
    {
        if (notice.isShown())
        {
            // The notice has the line until it ends; it draws the hint again then.
            return;
        }
        // KHANDAQ (UX-1, 02.12.2026): our own node first, in the words of a person's chat, as on iOS: offline or
        // connecting, a message waits on this phone and goes once the node is back, whoever the group has. The
        // desktop keeps no group message for later, so its Send waits there instead, in words of its own.
        final AirConversationModel.ComposeHint ownNode =
                AirConversationModel.ComposeHint.ownNode(AirNetworkActivity.stateNow());
        if (ownNode != null)
        {
            setText(hint, activity.getString(AirChatPanel.ownNodeText(ownNode)));
            showDot(R.color.kq_transit);
            updateHintRow();
            return;
        }
        String words = hintText(activity, reach);
        // KHANDAQ (GRP-10, rule 9.4): while a join by the group's ID after Enter password waits, who to ask stands in
        // place of the words of offline.
        final Snapshot current = shown;
        if (current != null && current.waitingInviter != null && reach.hint() == AirGroupModel.Reach.Hint.OFFLINE)
        {
            words = waitingText(activity, current.waitingInviter);
        }
        setText(hint, words);
        switch (words.isEmpty() ? AirConversationModel.ComposeHint.Dot.NONE : reach.dot())
        {
            case LIVE:
                showDot(R.color.kq_live);
                break;
            case TRANSIT:
                showDot(R.color.kq_transit);
                break;
            case NONE:
            default:
                hintDot.setVisibility(View.GONE);
                break;
        }
        updateHintRow();
    }

    private void showDot(final int colorRes)
    {
        ViewCompat.setBackgroundTintList(hintDot, ColorStateList.valueOf(AirUi.color(activity, colorRes)));
        hintDot.setVisibility(View.VISIBLE);
    }

    /** The bar in place of the field, and the role line of a member in the dossier (GRP-05). */
    static int readOnlyText(final AirGroupModel.ComposeRight right)
    {
        switch (right)
        {
            case MODERATORS_ONLY:
                return R.string.air_group_read_only_moderators;
            case FOUNDER_ONLY:
                return R.string.air_group_read_only_founder;
            case OBSERVER:
            default:
                return R.string.air_group_read_only_observer;
        }
    }

    // ---- the length of a message ----

    /** KHANDAQ (task 50): whether the open edit changes a text of ours where it waits for the group, no packet. */
    private static boolean editsInPlace()
    {
        return HelperMessageEdit.groupEditWay(ChatReplyPreviewController.peekEditGroup(), System.currentTimeMillis())
               == HelperMessageEdit.EditWay.IN_PLACE;
    }

    /**
     * The counter once a tenth of the room is left. KHANDAQ (0.2.56): past the limit a new text goes as
     * several messages, so the counter says how many; Send waited there. The reply header travels in the
     * first one. A correction is still refused past its limit.
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.7): a new text counts the characters of its words (UTF-16 units) against
     * the 4096 of one message, as a chat with a person does; the reply header is not counted and the mention block is
     * made at Send. Past them it says how many messages it goes as (section 2), whatever parts each of them takes
     * (AirGroupModel.textRows). A correction counts bytes against the 1300 of its packet, as before; one of a text
     * that waits for the group, the characters of its words against the 4096 of a new message (editsInPlace), and
     * one of a caption that waits, its bytes with the markup it keeps against the 1372 of one message of the group
     * (captionOfEdit).
     */
    void updateCounter()
    {
        String text = null;
        boolean over = false;
        final String body = HelperGeneric.normalize_chat_input_text(String.valueOf(field.getText()));
        if (!body.isEmpty() && ChatReplyPreviewController.isEditActive() && editsInPlace()
            && captionOfEdit.keepsOneMessage())
        {
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): a caption that waits keeps one message of the group,
            // its bytes with the markup it keeps, as the native layer counts them and as its Save holds it
            // (HelperMessageEdit.isGroupCaptionInPlaceEditTooLong): it is never a whole (7.1).
            final Integer remaining = AirConversationModel.composeRemaining(
                    AirUtf8Limit.nativeLength(ChatReplyPreviewController.editedText(body)),
                    AirGroupModel.COMPOSE_LIMIT_BYTES);
            if (remaining != null)
            {
                final int left = remaining;
                over = left < 0;
                text = left >= 0 ? quantity(R.plurals.air_compose_bytes_left, left)
                                 : quantity(R.plurals.air_compose_bytes_over_edit, -left);
            }
        }
        else if (!body.isEmpty() && ChatReplyPreviewController.isEditActive() && editsInPlace())
        {
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 2): a text that waits for the group changes where it
            // waits, its words held to the 4096 characters of a new message (HelperMessageEdit
            // .isGroupInPlaceEditTooLong), the reply header and the mention block it keeps not counted.
            final AirConversationModel.TextCounter said = AirConversationModel.textCounter(body, 0, true);
            if (said != null)
            {
                over = said.shows == AirConversationModel.TextCounter.Shows.OVER;
                text = over ? quantity(R.plurals.air_compose_chars_over_edit, said.n)
                            : quantity(R.plurals.air_compose_chars_left, said.n);
            }
        }
        else if (!body.isEmpty() && ChatReplyPreviewController.isEditActive())
        {
            // KHANDAQ (owner, 28.11): a correction counts the reply header and the mention block it keeps.
            final Integer remaining = AirConversationModel.composeRemaining(
                    utf8Length(ChatReplyPreviewController.editedText(body)), HelperMessageEdit.MAX_EDIT_TEXT_BYTES);
            if (remaining != null)
            {
                final int left = remaining;
                over = left < 0;
                text = left >= 0 ? quantity(R.plurals.air_compose_bytes_left, left)
                                 : quantity(R.plurals.air_compose_bytes_over_edit, -left);
            }
        }
        else if (!body.isEmpty())
        {
            final String outgoing = MessageReplyHelper.encode(ChatReplyPreviewController.peekPending(), body);
            final AirConversationModel.TextCounter said = AirConversationModel.textCounter(
                    outgoing, outgoing.length() - body.length(), false);
            if (said != null)
            {
                text = (said.shows == AirConversationModel.TextCounter.Shows.LEFT)
                       ? quantity(R.plurals.air_compose_chars_left, said.n)
                       : quantity(R.plurals.air_compose_parts, said.n);
            }
        }
        if (text == null)
        {
            counter.setVisibility(View.GONE);
        }
        else
        {
            setText(counter, text);
            counter.setTextColor(AirUi.color(activity, over ? R.color.kq_danger : R.color.kq_ink_3));
            counter.setVisibility(View.VISIBLE);
        }
        giveCounterTheLine(over);
        // A correction waits over its limit: the button stays, dimmed, and Send says why when tapped.
        micSend.setAlpha(over ? 0.4f : 1f);
        updateHintRow();
    }

    /**
     * Over the limit the counter takes the line under the field: it is then the one thing to act on.
     * Beside the hint a long sentence was clipped, because a weighted hint makes LinearLayout measure
     * the counter as if the row were empty.
     */
    private void giveCounterTheLine(final boolean over)
    {
        hint.setVisibility(over && !notice.isShown() ? View.GONE : View.VISIBLE);
        if (over)
        {
            hintDot.setVisibility(View.GONE);
        }
        else if (shown != null)
        {
            showHint(shown.reach);
        }
        AirChatPanel.fitCounter(counter, over);
    }

    private void updateHintRow()
    {
        if (searchHolds || (composer.getVisibility() != View.VISIBLE))
        {
            hintRow.setVisibility(View.GONE);
            return;
        }
        final boolean hasHint = hint.getVisibility() == View.VISIBLE && hint.getText().length() > 0;
        final boolean hasCounter = counter.getVisibility() == View.VISIBLE;
        hintRow.setVisibility(hasHint || hasCounter ? View.VISIBLE : View.GONE);
        final StringBuilder spoken = new StringBuilder();
        final SpokenJoin join = SpokenJoin.of(activity);
        if (hasHint)
        {
            appendSentence(spoken, hint.getText().toString(), join);
        }
        if (hasCounter)
        {
            appendSentence(spoken, counter.getText().toString(), join);
        }
        setDescription(hintRow, spoken.toString());
    }

    // ---- asking for the right to write ----

    /**
     * "Write to a moderator": a private message in the group to the one moderator, or a choice among
     * them, online first, when there are several.
     */
    private void askModerator()
    {
        final Snapshot s = shown;
        if (s == null || !s.right.asks())
        {
            return;
        }
        final List<AirGroupModel.Member> moderators = AirGroupModel.moderators(s.members);
        if (moderators.isEmpty())
        {
            return;
        }
        if (moderators.size() == 1)
        {
            final AirGroupModel.Member only = moderators.get(0);
            GroupMemberActions.showPrivateMessageDialog(activity, s.groupId, only.publicKey, only.name);
            return;
        }
        final long now = System.currentTimeMillis();
        final CharSequence[] items = new CharSequence[moderators.size()];
        for (int i = 0; i < moderators.size(); i++)
        {
            items[i] = askLine(activity, moderators.get(i), now);
        }
        final AlertDialog choice = new ScreenshotGuard.DialogBuilder(activity).setTitle(activity.getString(
                s.right.asksFounder() ? R.string.air_group_ask_founder : R.string.air_group_ask_moderator))
                .setItems(items, (dialog, which) -> {
                    final AirGroupModel.Member member = moderators.get(which);
                    GroupMemberActions.showPrivateMessageDialog(activity, s.groupId, member.publicKey, member.name);
                }).setNegativeButton(R.string.cancel, null).create();
        AirUi.showDialog(activity, choice, false);
    }

    /**
     * KHANDAQ (UX-1): a moderator in the list of whom to ask, the name isolated before the words of its status, so
     * that an Arabic name does not turn an English line, nor a Latin one an Arabic line (docs/NAMES.md §6.2).
     */
    static String askLine(final Context context, final AirGroupModel.Member member, final long nowMs)
    {
        return NameRules.isolate(member.name) + SpokenJoin.of(context).parts + statusLine(context, member, nowMs);
    }

    /** The second line of a member: the role, then "online" or how long ago this device saw them. */
    static String statusLine(final Context context, final AirGroupModel.Member member, final long nowMs)
    {
        final String presence = presenceLine(context, member, nowMs);
        if (!AirGroupModel.isKnownRole(member.role))
        {
            return presence;
        }
        return context.getString(R.string.air_group_member_status_format, roleName(context, member.role), presence);
    }

    /** A member's presence alone: online, how long ago, or offline (the second line of the group dossier's row). */
    static String presenceLine(final Context context, final AirGroupModel.Member member, final long nowMs)
    {
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.7): of somebody approximate neither the link nor a time.
        final AirPresence.Word word = member.word(nowMs);
        if (word != null)
        {
            return context.getString(word.text);
        }
        if (member.online)
        {
            return context.getString(R.string.air_reach_live);
        }
        if (member.lastSeenMs > 0L)
        {
            return AirUi.awayText(context, Math.max(0L, nowMs - member.lastSeenMs) / 1000L);
        }
        return context.getString(R.string.air_group_member_offline);
    }

    /** The role in words: "founder", "moderator", "member", "observer"; empty when toxcore did not say. */
    static String roleName(final Context context, final int role)
    {
        switch (role)
        {
            case AirGroupModel.ROLE_FOUNDER:
                return context.getString(R.string.air_group_role_founder);
            case AirGroupModel.ROLE_MODERATOR:
                return context.getString(R.string.air_group_role_moderator);
            case AirGroupModel.ROLE_USER:
                return context.getString(R.string.air_group_role_user);
            case AirGroupModel.ROLE_OBSERVER:
                return context.getString(R.string.air_group_role_observer);
            default:
                return "";
        }
    }

    // ---- small helpers ----

    private String quantity(final int plural, final int count)
    {
        return activity.getResources().getQuantityString(plural, count, count);
    }

    private static int utf8Length(final String text)
    {
        return text == null ? 0 : text.getBytes(StandardCharsets.UTF_8).length;
    }

    /**
     * The group's picture in the header: its letters on its tone, Khandaq Community's logo for it, or the group's photo
     * (docs/GROUP-PHOTO.md, redesign v2). Bound again only when the group, its title or its picture changed, so a read
     * that changed none of them does not reload it.
     */
    private void bindTile(final String groupId, final String title,
                          @androidx.annotation.Nullable final ChatBubbleUiHelper.AvatarMeta photo)
    {
        final boolean community = KhandaqCommunity.isCommunity(groupId);
        if (!TextUtils.equals(tileGroupId, groupId) || !TextUtils.equals(tileTitle, title)
            || tile.kind() != AirTileView.Kind.GROUP)
        {
            tileGroupId = groupId;
            tileTitle = title;
            tilePhotoKey = null;
            tile.bind(AirTileView.Kind.GROUP, title, AirModel.Tone.index(groupId));
            if (community)
            {
                tile.showCommunityLogo(); // KHANDAQ (0.2.60)
            }
        }
        if (community)
        {
            return;
        }
        final String key = GroupPhotos.photoKey(groupId, photo);
        if (TextUtils.equals(tilePhotoKey, key))
        {
            return;
        }
        tilePhotoKey = key;
        ChatBubbleUiHelper.show_member_photo(tile, key == null ? null : photo);
    }

    /** Sets a text only when it differs, so an unchanged read neither lays out nor speaks. */
    private static void setText(final TextView view, final CharSequence text)
    {
        if (!TextUtils.equals(view.getText(), text))
        {
            view.setText(text);
        }
    }

    private static void setDescription(final View view, final CharSequence text)
    {
        if (!TextUtils.equals(view.getContentDescription(), text))
        {
            view.setContentDescription(text);
        }
    }

    /** Marks that already end a sentence, in the four languages of the app. */
    private static final String SENTENCE_ENDS = ".!?\u3002\uff01\uff1f\u061f";

    static void appendSentence(final StringBuilder sentence, final String part, final SpokenJoin join)
    {
        if (part == null || part.trim().isEmpty())
        {
            return;
        }
        if (sentence.length() > 0)
        {
            // A group name may end a sentence of its own ("... answers."): no second stop. KHANDAQ (UX-1): the
            // name stands isolated, so the mark that ends it is the one before its PDI.
            int end = sentence.length() - 1;
            while (end > 0 && sentence.charAt(end) == NameRules.PDI)
            {
                end--;
            }
            sentence.append(SENTENCE_ENDS.indexOf(sentence.charAt(end)) >= 0 ? " " : join.sentences);
        }
        sentence.append(part);
    }
}
