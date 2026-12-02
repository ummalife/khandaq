package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (redesign, stage 3, E13): the group conversation's parts of the design, over the activity that
 * still runs the transcript, the composer's buttons and the calls. The header (the group's tile and name),
 * the band with "9 members, 4 online now" and the tiles of who gets a message right now, the line under
 * the field about who gets it with the length counter, and the bar in place of the field when you may only
 * read. The rules are AirGroupModel's; this only reads toxcore off the main thread and draws.
 */
final class AirGroupPanel
{
    private static final String TAG = "trifa.AirGroupPanel";
    /** From this text scale on, the tiles of who gets a message now take the phone size. */
    private static final float LARGE_TEXT_SCALE = 1.3f;

    private final GroupMessageListActivity activity;
    private final View root;
    private final Toolbar toolbar;
    private final View infoTap;
    private final AirTileView tile;
    private final TextView name;
    private final View band;
    private final TextView counts;
    private final View reachRow;
    private final LinearLayout tiles;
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
    private int tileKeysHash;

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

        Snapshot(final String groupId, final String title, final GroupMemberCounts counts,
                 final AirGroupModel.ComposeRight right)
        {
            this.groupId = groupId;
            this.title = title;
            this.counts = counts;
            this.reach = counts.reach;
            this.members = counts.members();
            this.right = right;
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
        band = activity.findViewById(R.id.air_group_band);
        counts = activity.findViewById(R.id.air_group_counts);
        reachRow = activity.findViewById(R.id.air_group_reach_row);
        tiles = activity.findViewById(R.id.air_group_tiles);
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
        readOnlyWhy = activity.findViewById(R.id.air_group_read_only_why);
        ask = activity.findViewById(R.id.air_group_ask);
        replyBar = activity.findViewById(R.id.chat_reply_preview_bar);

        // Both before the activity binds its helpers: the microphone keeps the design's tint between the
        // send arrow's turns, and the reply and edit bar takes the design's colours.
        micSend.setTag(R.id.air_mic_tint, ContextCompat.getColorStateList(activity, R.color.air_icon_button_tint));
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

        // The band and the line under the field each read as one sentence.
        counts.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        counter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        ViewCompat.setScreenReaderFocusable(hintRow, true);
        // A line longer than the row wraps rather than being cut (a long translation, a large text size),
        // as the iOS line does (AirComposeHintView).
        hint.setMaxLines(Integer.MAX_VALUE);

        AirUi.markAsButton(band);
        band.setOnClickListener(v -> activity.open_group_info_activity());
        // The tiles lie in a scroll view, which takes a tap for itself: the strip spans its whole width
        // and opens the dossier too. The band stays the one thing TalkBack offers.
        tiles.setOnClickListener(v -> activity.open_group_info_activity());
        tiles.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        AirUi.markAsButton(infoTap);
        AirUi.markAsButton(ask);
        ask.setOnClickListener(v -> askModerator());
        field.addTextChangedListener(fieldWatcher);
        updateCounter();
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
    }

    // ---- reading ----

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
                // The old member list labels our own row "Name (you)"; the dossier says who you are itself,
                // and the tile takes its letters from the name, so ours is read without that suffix.
                final String name = display.self
                                    ? HelperFriend.format_group_peer_list_display_name(
                                            display.pubkey, HelperGroup.resolve_group_self_raw_name(groupNum))
                                    : display.name;
                final boolean online = AirGroupModel.shownOnline(
                        connected, display.self, HelperGroup.is_group_peer_online(display.connection_status));
                final AirGroupModel.Member member = new AirGroupModel.Member(display.pubkey, name, role, online,
                                                                             display.last_seen_ms, display.self);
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

        // KHANDAQ (inbox #81): the contacts behind members, read here so that the first look has their photos.
        AirMemberContacts.readNow(groupId);

        final GroupMemberCounts counts = GroupMemberCounts.of(
                AirGroupModel.privacyToShow(toxPrivacy, connected, HelperGroup.stored_group_privacy(groupId)), connected,
                System.currentTimeMillis(), self, live, known, read.gone, read.own_previous, read.peer_count);
        final AirGroupModel.ComposeRight right = selfRole < 0 ? AirGroupModel.ComposeRight.WRITE
                                                              : AirGroupModel.ComposeRight.make(selfRole, voice);
        return new Snapshot(groupId, title, counts, right);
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
        final Snapshot last = LAST_SHOWN.get(groupId.toLowerCase(Locale.ROOT));
        if (last != null)
        {
            show(last);
            return;
        }
        // Two quick questions to toxcore, or one row of the database when it does not know the group.
        final String title = title(groupId, HelperGroup.tox_group_by_groupid__wrapper(groupId));
        setText(name, title);
        bindTile(groupId, title);
    }

    void show(final Snapshot s)
    {
        if (s == null)
        {
            return;
        }
        shown = s;
        LAST_SHOWN.put(s.groupId.toLowerCase(Locale.ROOT), s);
        setText(name, s.title);
        bindTile(s.groupId, s.title);

        // KHANDAQ (UX-1, 02.12.2026): while our own node is not online, nothing of the members' presence is known:
        // the line says the state of our node in the words of the Network screen, with no count, and no tile of who
        // gets a message now (head-and-field, "Our own node is off or connecting"). toxcore keeps a group connected
        // for a while after the network goes, so the counts of before stood there, "6 online now" with no network.
        final AirModel.NetworkState own = AirNetworkActivity.stateNow();
        final boolean nodeOnline = AirConversationModel.nodeOnline(own);
        final String header = nodeOnline ? headerText(activity, s.reach)
                                         : activity.getString(AirNetworkActivity.titleOf(own));
        setText(counts, header);
        final boolean writes = s.right == AirGroupModel.ComposeRight.WRITE;
        final List<AirGroupModel.Member> reachable = nodeOnline && s.reach.connected
                                                     ? AirGroupModel.reachableNow(s.members)
                                                     : new ArrayList<AirGroupModel.Member>();
        showTiles(s.groupId, reachable);
        final boolean showsReach = writes && !reachable.isEmpty();
        reachRow.setVisibility(showsReach ? View.VISIBLE : View.GONE);
        // KHANDAQ (UX-1): the group's name stands isolated before our words (docs/NAMES.md §6.2).
        final StringBuilder spoken = new StringBuilder(NameRules.isolate(s.title));
        appendSentence(spoken, header);
        if (showsReach)
        {
            appendSentence(spoken, getNowSpoken(activity, reachable));
        }
        setDescription(band, spoken.toString());
        final StringBuilder title = new StringBuilder(NameRules.isolate(s.title));
        appendSentence(title, header);
        setDescription(infoTap, title.toString());

        if (writes)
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
            if (composer.getVisibility() == View.VISIBLE)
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
                                           : ask.getText() + ". " + activity.getString(R.string.air_group_ask_nobody));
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
    }

    /**
     * "9 members, 4 online now", or "52 online" in a public group: the line under the group's name, in the conversation
     * and its dossier.
     */
    static String headerText(final Context context, final AirGroupModel.Reach reach)
    {
        final String members = context.getResources().getQuantityString(R.plurals.air_group_members_count,
                                                                         reach.total, reach.total);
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

    /** The line under the field: who gets a message now (also the group dossier's note). */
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
                return context.getString(R.string.air_group_hint_one_other);
            case ALL:
                return context.getResources().getQuantityString(R.plurals.air_group_hint_all_format, reach.online,
                                                                reach.online);
            case OPEN:
                return context.getResources().getQuantityString(R.plurals.air_group_hint_open_format, reach.online,
                                                                reach.online);
            case SOME:
            default:
                return context.getResources().getQuantityString(R.plurals.air_group_hint_format, reach.online,
                                                                reach.online, reach.recipients());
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
        setText(hint, hintText(activity, reach));
        switch (reach.dot())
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

    /**
     * The tiles of who gets a message now; rebuilt only when the people change. KHANDAQ (inbox #81): or the photo of
     * the contact behind one of them (AirMemberContacts).
     */
    private void showTiles(final String groupId, final List<AirGroupModel.Member> reachable)
    {
        final StringBuilder keys = new StringBuilder();
        final List<ChatBubbleUiHelper.AvatarMeta> photos = new ArrayList<>();
        for (final AirGroupModel.Member member : reachable)
        {
            final ChatBubbleUiHelper.AvatarMeta photo =
                    member.self ? null : AirMemberContacts.photoOf(groupId, member.publicKey);
            photos.add(photo);
            keys.append(member.toneKey()).append('|').append(member.name).append('|')
                .append(ChatBubbleUiHelper.AvatarMeta.identity(photo)).append(';');
        }
        final int hash = keys.toString().hashCode();
        if (hash == tileKeysHash && tiles.getChildCount() == reachable.size())
        {
            return;
        }
        tileKeysHash = hash;
        tiles.removeAllViews();
        final int side = activity.getResources().getDimensionPixelSize(
                activity.getResources().getConfiguration().fontScale >= LARGE_TEXT_SCALE ? R.dimen.kq_size_tile_phone
                                                                                          : R.dimen.kq_size_tile_desk);
        final int gap = activity.getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        for (int i = 0; i < reachable.size(); i++)
        {
            final AirGroupModel.Member member = reachable.get(i);
            final AirTileView view = new AirTileView(activity);
            view.bind(AirTileView.Kind.PERSON, member.name, AirModel.Tone.index(member.toneKey()));
            ChatBubbleUiHelper.show_member_photo(view, photos.get(i));
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(side, side);
            if (i > 0)
            {
                params.setMarginStart(gap);
            }
            tiles.addView(view, params);
        }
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

    /**
     * The counter once a tenth of the room is left. KHANDAQ (0.2.56): past the limit a new text goes as
     * several messages (AirGroupModel.textParts), so the counter says how many; Send waited there. The
     * reply header travels in the first one. A correction is still refused past its limit.
     */
    void updateCounter()
    {
        String text = null;
        boolean over = false;
        final String body = HelperGeneric.normalize_chat_input_text(String.valueOf(field.getText()));
        if (!body.isEmpty())
        {
            final boolean edit = ChatReplyPreviewController.isEditActive();
            final String outgoing = edit ? body
                                         : MessageReplyHelper.encode(ChatReplyPreviewController.peekPending(), body);
            // KHANDAQ (owner, 28.11): a correction counts the reply header and the mention block it keeps.
            final Integer remaining = edit ? AirConversationModel.composeRemaining(
                                                     utf8Length(ChatReplyPreviewController.editedText(body)),
                                                     HelperMessageEdit.MAX_EDIT_TEXT_BYTES)
                                           : AirGroupModel.composeRemaining(utf8Length(outgoing));
            if (remaining != null)
            {
                final int left = remaining;
                over = edit && left < 0;
                text = left >= 0 ? quantity(R.plurals.air_compose_bytes_left, left)
                                 : edit ? quantity(R.plurals.air_compose_bytes_over_edit, -left)
                                        : quantity(R.plurals.air_compose_parts,
                                                   AirGroupModel.textParts(outgoing, body).size());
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
        if (composer.getVisibility() != View.VISIBLE)
        {
            hintRow.setVisibility(View.GONE);
            return;
        }
        final boolean hasHint = hint.getVisibility() == View.VISIBLE && hint.getText().length() > 0;
        final boolean hasCounter = counter.getVisibility() == View.VISIBLE;
        hintRow.setVisibility(hasHint || hasCounter ? View.VISIBLE : View.GONE);
        final StringBuilder spoken = new StringBuilder();
        if (hasHint)
        {
            appendSentence(spoken, hint.getText().toString());
        }
        if (hasCounter)
        {
            appendSentence(spoken, counter.getText().toString());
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
        new AlertDialog.Builder(activity).setTitle(activity.getString(
                s.right.asksFounder() ? R.string.air_group_ask_founder : R.string.air_group_ask_moderator))
                .setItems(items, (dialog, which) -> {
                    final AirGroupModel.Member member = moderators.get(which);
                    GroupMemberActions.showPrivateMessageDialog(activity, s.groupId, member.publicKey, member.name);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    /**
     * KHANDAQ (UX-1): a moderator in the list of whom to ask, the name isolated before the words of its status, so
     * that an Arabic name does not turn an English line, nor a Latin one an Arabic line (docs/NAMES.md §6.2).
     */
    static String askLine(final Context context, final AirGroupModel.Member member, final long nowMs)
    {
        return NameRules.isolate(member.name) + ", " + statusLine(context, member, nowMs);
    }

    /** KHANDAQ (UX-1): whom a message reaches now, as TalkBack says it, each name isolated (docs/NAMES.md §6.2). */
    static String getNowSpoken(final Context context, final List<AirGroupModel.Member> reachable)
    {
        final List<String> names = new ArrayList<>();
        for (final AirGroupModel.Member member : reachable)
        {
            names.add(NameRules.isolate(member.name));
        }
        return context.getString(R.string.air_group_get_now_spoken_format, TextUtils.join(", ", names));
    }

    /** The second line of a member: the role, then "online" or how long ago this device saw them. */
    static String statusLine(final Context context, final AirGroupModel.Member member, final long nowMs)
    {
        final String presence;
        if (member.online)
        {
            presence = context.getString(R.string.air_reach_live);
        }
        else if (member.lastSeenMs > 0L)
        {
            presence = AirUi.awayText(context, Math.max(0L, nowMs - member.lastSeenMs) / 1000L);
        }
        else
        {
            presence = context.getString(R.string.air_group_member_offline);
        }
        if (!AirGroupModel.isKnownRole(member.role))
        {
            return presence;
        }
        return context.getString(R.string.air_group_member_status_format, roleName(context, member.role), presence);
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

    /** The group's picture in the header: its letters on its tone, Khandaq Community's logo for it. */
    private void bindTile(final String groupId, final String title)
    {
        tile.bind(AirTileView.Kind.GROUP, title, AirModel.Tone.index(groupId));
        if (KhandaqCommunity.isCommunity(groupId))
        {
            tile.showCommunityLogo(); // KHANDAQ (0.2.60)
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

    private static void setDescription(final View view, final CharSequence text)
    {
        if (!TextUtils.equals(view.getContentDescription(), text))
        {
            view.setContentDescription(text);
        }
    }

    /** Marks that already end a sentence, in the four languages of the app. */
    private static final String SENTENCE_ENDS = ".!?\u3002\uff01\uff1f\u061f";

    static void appendSentence(final StringBuilder sentence, final String part)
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
            sentence.append(SENTENCE_ENDS.indexOf(sentence.charAt(end)) >= 0 ? " " : ". ");
        }
        sentence.append(part);
    }
}
