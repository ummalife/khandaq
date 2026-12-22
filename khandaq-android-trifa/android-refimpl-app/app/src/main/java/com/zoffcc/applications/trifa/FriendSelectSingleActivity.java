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

import android.content.Context;
import org.khandaq.messenger.R;

import android.app.ListActivity;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupPeerDB;

import java.lang.ref.WeakReference;
import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class FriendSelectSingleActivity extends ListActivity
{
    /** KHANDAQ (task 16, stage 4): made in the interface size of the open profile (KqInterfaceSize). */
    @Override
    protected void attachBaseContext(final Context newBase)
    {
        super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));
    }

    private static final String TAG = "trifa.FrndSelSingleActy";
    List<FriendSelectSingle> friends_list;

    // KHANDAQ (29.11.2026, inbox #70): inviting to a group, a contact who is in it already (GroupInviteMembers) stays
    // in the list, read but not chosen, with "already in the group", after the rows that can be chosen
    // (DESIGN-group-invite-members.md §3). Who is in the group is read off the main thread, from toxcore and the
    // database, and again when a packet 162 comes or the group's members change while the list is open. The list's
    // rows, with the contacts' relays, are read on it too, first (read_rows).
    private static final ExecutorService GROUP_MEMBERS_READER = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "kq-invite-list"));
    private static volatile WeakReference<FriendSelectSingleActivity> on_screen = new WeakReference<>(null);
    /** The group this list invites to, its id in lower case; null for every other list. */
    private String invite_group_id = null;
    /** The rows in the order they were read: each time who is in the group changes, they are arranged from it. */
    private final List<FriendSelectSingle> rows_as_read = new ArrayList<>();
    private FriendSelectSingleAdapter adapter = null;
    /**
     * KHANDAQ (redesign v2, C06 invite): the rows as arranged (who is in the group last), before the search; the list
     * shows those the search finds (friends_list, the adapter's).
     */
    private final List<FriendSelectSingle> rows_arranged = new ArrayList<>();
    private EditText search = null;
    /** "No chat by that name", as the forward picker says it, when the search finds no row. */
    private TextView none = null;
    private final AtomicBoolean group_members_read_queued = new AtomicBoolean(false);
    private volatile boolean destroyed = false;
    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): the rows follow the presence of the contacts while the list shows,
     * each in its place: the order is the one read when the list opened.
     */
    private final Consumer<AirContactReach> follow_reach = now -> {
        if (adapter != null)
        {
            adapter.show_reach(now, getListView());
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        // KHANDAQ (task 16, stage 2b): the palette in force, before the first view (KqPalette).
        KqPalette.apply(this);
        super.onCreate(savedInstanceState);
        // KHANDAQ (task 16, APP-01): the list stands on the page of the palette in force, not the platform's ground.
        getWindow().setBackgroundDrawable(new ColorDrawable(AirUi.color(this, R.color.kq_bg)));

        Log.i(TAG, "onCreate:001");

        Bundle extras = getIntent().getExtras();
        int also_offline_friends = 0;
        if (extras != null)
        {
            also_offline_friends = extras.getInt("offline", 0);
        }

        int also_ngc_groups = 0;
        if (extras != null)
        {
            also_ngc_groups = extras.getInt("ngc_groups", 0);
        }
        Log.i(TAG, "onCreate:also_ngc_groups=" + also_ngc_groups);

        // KHANDAQ (QA 02.10): sharing from the gallery offered only contacts — the share sheet asks for
        // the local Favorites chat as a target too. Off unless the caller asks (group invites etc.).
        int also_favorites = 0;
        if (extras != null)
        {
            also_favorites = extras.getInt("favorites", 0);
        }
        // KHANDAQ (stage 5): only the Share menu offers the saved chat as a target; when nothing can be chosen,
        // the words say what this list was for, sending something or inviting someone.
        final String nothing_to_choose = getString(also_favorites == 1 ? R.string.share_no_targets
                                                                       : R.string.group_invite_no_friends_available);

        String exclude_group_id = null;
        if (extras != null)
        {
            exclude_group_id = extras.getString("group_id");
            if (exclude_group_id != null)
            {
                exclude_group_id = exclude_group_id.toLowerCase(Locale.ROOT);
            }
        }
        invite_group_id = exclude_group_id;

        // KHANDAQ (ANR, 17.12.2026): the list is read on the list's reader, not on the main thread: who is in the
        // group, the contacts, the groups with their names from toxcore, and the contacts' relays (read_rows). Until
        // it is read the list stays hidden, as an invite's list stays until it is known who is in the group.
        friends_list = new ArrayList<>();
        setContentView(page((also_ngc_groups == 1) || (also_favorites == 1) ? R.string.air_forward_search
                                                                             : R.string.air_invite_search));
        adapter = new FriendSelectSingleAdapter(this, R.layout.friend_select_single_single_list_item_view_custom,
                                                friends_list);
        this.setListAdapter(adapter);
        ViewUtil.fitRootToSystemBars(this); // KHANDAQ (inbox #3, 27.11): Android 16 draws this screen edge to edge.
        // KHANDAQ (21.12.2026): the page has no header, so both system bars stand on its ground.
        AirScreenActivity.styleBars(this, AirUi.color(this, R.color.kq_bg));
        ListView lv = getListView();
        // KHANDAQ (PRS-01): with our own node offline nothing is said of the contacts' presence, from the first row on.
        follow_reach.accept(AirContactReach.unread(AirNetworkActivity.stateNow()));
        // KHANDAQ (29.11.2026, inbox #70): an invite's list is shown once it is read who is in the group, so that
        // nobody in it can be chosen before (show_group_members); every list once its rows are read (show_rows).
        lv.setVisibility(View.INVISIBLE);

        lv.setOnItemClickListener(new AdapterView.OnItemClickListener()
        {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id)
            {
                // KHANDAQ (29.11.2026, inbox #70): a contact in the group already is read, not chosen.
                if (((int) id >= 0) && ((int) id < friends_list.size()) && friends_list.get((int) id).already_member)
                {
                    return;
                }
                Intent data = new Intent();
                try
                {
                    if (friends_list.get((int) id).getType() == 0)
                    {
                        String return_friend_pubkey = "0:" + friends_list.get((int) id).pubkey;
                        data.setData(Uri.parse(return_friend_pubkey));
                    }
                    else if (friends_list.get((int) id).getType() == 2)
                    {
                        String return_ngc_id = "2:" + friends_list.get((int) id).pubkey;
                        data.setData(Uri.parse(return_ngc_id));
                    }
                    else if (friends_list.get((int) id).getType() == FriendSelectSingle.TYPE_FAVORITES)
                    {
                        data.setData(Uri.parse(FriendSelectSingle.TYPE_FAVORITES + ":" + FavoritesChatHelper.CHAT_ID));
                    }
                    setResult(RESULT_OK, data);
                }
                catch (Exception e3)
                {
                    e3.printStackTrace();
                }

                finish();
            }
        });

        final int offline = also_offline_friends;
        final int ngc_groups = also_ngc_groups;
        final String favorites = (also_favorites == 1) ? FavoritesChatHelper.displayName(this) : null;
        final String in_group = exclude_group_id;
        GROUP_MEMBERS_READER.execute(() -> {
            List<FriendSelectSingle> read = null;
            try
            {
                read = read_rows(offline, ngc_groups, favorites, in_group);
            }
            catch (Throwable e)
            {
                Log.i(TAG, "onCreate:read_rows:EE:" + e.getMessage());
            }
            final List<FriendSelectSingle> rows = read;
            runOnUiThread(() -> show_rows(rows, nothing_to_choose));
        });

        Log.i(TAG, "onCreate:010");
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        AirRepository.watchReach(follow_reach);
    }

    @Override
    protected void onStop()
    {
        AirRepository.unwatchReach(follow_reach);
        super.onStop();
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        if (invite_group_id != null)
        {
            on_screen = new WeakReference<>(this);
            read_group_members();
        }
    }

    @Override
    protected void onPause()
    {
        if (on_screen.get() == this)
        {
            on_screen = new WeakReference<>(null);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        super.onDestroy();
    }

    /**
     * KHANDAQ (29.11.2026, inbox #70): a contact told us which member of the group they are, or the group's members
     * changed: the invite list of that group, when it is open, reads who is in the group again.
     */
    static void group_members_changed(final String group_identifier)
    {
        final FriendSelectSingleActivity page = on_screen.get();
        if (page != null && group_identifier != null && group_identifier.equalsIgnoreCase(page.invite_group_id))
        {
            page.read_group_members();
        }
    }

    /** Who is in the group, read on the reader thread and shown on the main one; one read waits at most. */
    private void read_group_members()
    {
        final String group_id = invite_group_id;
        if (group_id == null || adapter == null || destroyed || !group_members_read_queued.compareAndSet(false, true))
        {
            return;
        }
        GROUP_MEMBERS_READER.execute(() -> {
            // A change while this reads asks for another read.
            group_members_read_queued.set(false);
            final Set<String> in_group = GroupInviteMembers.contactsInGroup(group_id);
            runOnUiThread(() -> show_group_members(in_group));
        });
    }

    /**
     * KHANDAQ (ANR, 17.12.2026): the rows of the list, read on the list's reader (onCreate): a contact already in the
     * group to invite to is left out, the contacts (online ones, or all with {@code offline} 1) as their rows read
     * (FriendSelectSingle.as_read) with their relays, then the groups with {@code ngc_groups} 1, after the saved chat
     * when {@code favorites} names it. Empty when there is nothing to choose. The main thread made this read before.
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rules 5 and 8): neither the place of somebody whose presence
     * shows approximately nor their being there tells whether they are connected.
     */
    static List<FriendSelectSingle> read_rows(final int offline, final int ngc_groups, @Nullable final String favorites,
                                              @Nullable final String exclude_group_id)
    {
        final List<FriendSelectSingle> rows = new ArrayList<>();
        final Set<String> existing_group_peer_pubkeys = new HashSet<>();
        if (exclude_group_id != null)
        {
            try
            {
                List<GroupPeerDB> group_peers = orma.selectFromGroupPeerDB().
                        group_identifierEq(exclude_group_id).
                        toList();

                for (GroupPeerDB group_peer : group_peers)
                {
                    if (group_peer.tox_group_peer_pubkey != null)
                    {
                        existing_group_peer_pubkeys.add(group_peer.tox_group_peer_pubkey.toUpperCase());
                    }
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }

        List<com.zoffcc.applications.sorm.FriendList> fl = null;
        try
        {
            fl = orma.selectFromFriendList().
                    is_relayNotEq(true).
                    orderByTOX_CONNECTION_on_offDesc().
                    orderByNotification_silentAsc().
                    orderByLast_online_timestampDesc().
                    toList();
            fl = (fl == null) ? new ArrayList<>() : offered(fl, offline == 1);

            if (ngc_groups == 0 && fl.size() < 1)
            {
                return rows;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            if (ngc_groups == 0)
            {
                return rows;
            }
            fl = new ArrayList<>();
        }

        List<com.zoffcc.applications.sorm.GroupDB> gr = null;
        if (ngc_groups == 1)
        {
            try
            {
                gr = orma.selectFromGroupDB().
                        orderByNotification_silentAsc().
                        orderByNameAsc().
                        toList();
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }

        Log.i(TAG, "read_rows:fl.size()=" + fl.size() + " gr=" + ((gr == null) ? -1 : gr.size()));

        if (favorites != null)
        {
            rows.add(new FriendSelectSingle(favorites, FavoritesChatHelper.CHAT_ID, FriendSelectSingle.TYPE_FAVORITES));
        }

        final List<String> keys = new ArrayList<>();
        for (FriendList f : fl)
        {
            if ((f.tox_public_key_string != null) &&
                existing_group_peer_pubkeys.contains(f.tox_public_key_string.toUpperCase()))
            {
                continue;
            }

            // KHANDAQ (ANR, 17.12.2026): the row shows what was read of the contact here, not read again at its
            // bind.
            rows.add(new FriendSelectSingle(row_name(f), f.tox_public_key_string).as_read(f));
            if (f.tox_public_key_string != null)
            {
                keys.add(f.tox_public_key_string);
            }
        }

        if (gr != null)
        {
            try
            {
                for (GroupDB g : gr)
                {
                    // The row says "Group" under the name in the app's language (FriendSelectSingleAdapter).
                    rows.add(new FriendSelectSingle(group_row_name(g), g.group_identifier, 2));
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "read_rows:EE001:add:gr:" + e.getMessage());
            }
        }

        // The contacts' relays, read here once; the rows' bind read them on the main thread at every bind.
        final Map<String, FriendSelectSingle.Relay> relays = FriendSelectSingleAdapter.read_relays(keys);
        for (final FriendSelectSingle row : rows)
        {
            if (row.getType() == 0)
            {
                row.relay = relays.get(row.pubkey);
            }
        }
        return rows;
    }

    /**
     * KHANDAQ (ANR, 17.12.2026): the rows read (read_rows) shown on the main thread; an empty list says why and
     * closes, as it did when read here; a failed read closes. An invite's list is shown once it is read who is in the
     * group: that read waits on the same reader after this one (onResume, read_group_members).
     */
    private void show_rows(@Nullable final List<FriendSelectSingle> rows, final String nothing_to_choose)
    {
        if (destroyed || isFinishing())
        {
            return;
        }
        if (rows == null)
        {
            finish();
            return;
        }
        if (rows.isEmpty())
        {
            // An empty list says why instead of standing empty, for sharing as for inviting.
            AirComposerNotice.sayOnReturn(nothing_to_choose, false);
            finish();
            return;
        }
        rows_as_read.addAll(rows);
        rows_arranged.addAll(rows);
        show_rows();
        if (invite_group_id == null)
        {
            getListView().setVisibility(View.VISIBLE);
        }
    }

    private void show_group_members(final Set<String> in_group)
    {
        if (destroyed || isFinishing() || adapter == null)
        {
            return;
        }
        final List<FriendSelectSingle> arranged = arrange_rows(rows_as_read, in_group);
        rows_arranged.clear();
        rows_arranged.addAll(arranged);
        show_rows();
        getListView().setVisibility(View.VISIBLE);
    }

    /**
     * KHANDAQ (redesign v2, C06 invite): the kit's page of a contact to choose: the search field (AirQueryField, the
     * hint {@code hint}), the words that say a search found nobody, then the rows on the plate of the page with a
     * hairline between them, as long as they are and no longer, scrolling past the screen. Its list is the one
     * ListActivity shows (android.R.id.list). The keyboard comes only when the field is touched.
     */
    private View page(final int hint)
    {
        final Resources res = getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final int gap = res.getDimensionPixelSize(R.dimen.kq_space_8);
        final LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);

        final AirQueryField query = AirQueryField.inflate(this, hint);
        search = query.input;
        search.addTextChangedListener(new TextWatcher()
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
                show_rows();
            }
        });
        final LinearLayout.LayoutParams query_params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        query_params.setMargins(side, gap, side, gap);
        page.addView(query.root, query_params);

        none = AirScreenKit.note(this, getString(R.string.air_forward_none));
        none.setPaddingRelative(side, gap, side, gap);
        none.setVisibility(View.GONE);
        page.addView(none, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT));

        final ListView list = new ListView(this);
        list.setId(android.R.id.list);
        list.setBackgroundResource(R.drawable.air_bg_plate);
        list.setClipToOutline(true);
        list.setDivider(new ColorDrawable(AirUi.color(this, R.color.kq_line)));
        list.setDividerHeight(res.getDimensionPixelSize(R.dimen.kq_stroke_hairline));
        list.setFooterDividersEnabled(false);
        final LinearLayout.LayoutParams list_params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        list_params.setMargins(side, 0, side, side);
        page.addView(list, list_params);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        return page;
    }

    /** The rows the search finds, in the order arranged; a search that finds none says so. Main thread. */
    private void show_rows()
    {
        if (adapter == null)
        {
            return;
        }
        final String typed = (search == null) ? "" : String.valueOf(search.getText());
        friends_list.clear();
        friends_list.addAll(matching_rows(rows_arranged, typed));
        adapter.notifyDataSetChanged();
        if (none != null)
        {
            none.setVisibility(friends_list.isEmpty() && !typed.trim().isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * KHANDAQ (redesign v2, C06 invite): the rows whose name the search finds, in their order: the forward picker's
     * search (AirForwardTargets.titleMatches: anywhere in the name, case and marks folded); all for an empty search.
     */
    static List<FriendSelectSingle> matching_rows(final List<FriendSelectSingle> rows, final String typed)
    {
        final List<FriendSelectSingle> found = new ArrayList<>();
        for (final FriendSelectSingle row : rows)
        {
            if (AirForwardTargets.titleMatches(row.getName(), typed))
            {
                found.add(row);
            }
        }
        return found;
    }

    /**
     * KHANDAQ (29.11.2026, inbox #70): the rows of the invite list of a group, from the order they were read: a contact
     * in {@code in_group} (keys upper case) is marked as in the group already and comes after every row that can be
     * chosen; each part keeps the order read (DESIGN-group-invite-members.md §3).
     */
    static List<FriendSelectSingle> arrange_rows(final List<FriendSelectSingle> read, final Set<String> in_group)
    {
        final List<FriendSelectSingle> choosable = new ArrayList<>();
        final List<FriendSelectSingle> members = new ArrayList<>();
        for (final FriendSelectSingle row : read)
        {
            row.already_member = (row.getType() == 0) && (row.pubkey != null) && (in_group != null)
                                 && in_group.contains(row.pubkey.trim().toUpperCase(Locale.ROOT));
            (row.already_member ? members : choosable).add(row);
        }
        choosable.addAll(members);
        return choosable;
    }

    /**
     * KHANDAQ (PRS-02): the contacts of {@code read} the list offers, all or those online, in their order; somebody
     * whose presence shows approximately always, after the rest by name.
     */
    private static List<FriendList> offered(final List<FriendList> read, final boolean all)
    {
        final List<FriendList> exact = new ArrayList<>();
        final List<FriendList> approximate = new ArrayList<>();
        for (final FriendList f : read)
        {
            if (AirRepository.contactApproximate(f.tox_public_key_string))
            {
                approximate.add(f);
            }
            else if (all || (f.TOX_CONNECTION_real != 0))
            {
                exact.add(f);
            }
        }
        final Collator collator = Collator.getInstance();
        collator.setStrength(Collator.SECONDARY);
        approximate.sort((left, right) -> collator.compare(row_name(left), row_name(right)));
        exact.addAll(approximate);
        return exact;
    }

    /** The name a contact's row shows: their alias, else their name, cleaned (docs/NAMES.md §5.4). */
    static String row_name(final FriendList f)
    {
        final String shown = HelperFriend.display_name_from_friendlist(f, f.tox_public_key_string);
        return (shown == null) ? HelperFriend.contact_fallback_label(f.tox_public_key_string) : shown;
    }

    /**
     * KHANDAQ (29.11.2026, inbox #70): the contact's name as this list shows it, for "«name» is already in the group";
     * the end of their key when the row would have none.
     */
    static String contact_name(final String public_key)
    {
        String name = null;
        try
        {
            final FriendList f = HelperFriend.main_get_friend(public_key);
            name = (f == null) ? null : row_name(f);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "contact_name:EE:" + e.getMessage());
        }
        return ((name == null) || name.trim().isEmpty()) ? HelperFriend.contact_fallback_label(public_key) : name;
    }

    /**
     * KHANDAQ (0.2.56): a group is offered under the name the chat list shows (AirRepository.groupEntry), toxcore's
     * first. The stored name alone left a group joined by its ID under the start of its ID.
     */
    private static String group_row_name(final GroupDB g)
    {
        String effective_title = null;
        if (g.group_identifier != null)
        {
            try
            {
                effective_title = HelperGroup.get_effective_group_title(
                        HelperGroup.tox_group_by_groupid__wrapper(g.group_identifier), g.group_identifier);
            }
            catch (Throwable e)
            {
                // The native group may be gone while the row is still in the database: the stored name then.
                Log.i(TAG, "group_row_name:EE:" + e.getMessage());
            }
        }
        return HelperGroup.group_list_title(effective_title, g.name, g.group_identifier);
    }
}
