/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2021 Zoff <zoff@zoff.cc>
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

import org.khandaq.messenger.R;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.mikepenz.fontawesome_typeface_library.FontAwesome;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.FriendList;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperFriend.main_get_friend;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperRelay.get_relay_for_friend;

public class FriendSelectSingleAdapter extends ArrayAdapter<FriendSelectSingle>
{
    private static final String TAG = "trifa.FrndSelSingleAdpt";
    List<FriendSelectSingle> datalist;
    Context context;
    int resource;
    /** KHANDAQ (PRS-01): who is online now; until {@link #show_reach} the rows say what the list read. */
    private AirContactReach reach = AirContactReach.unread(AirModel.NetworkState.DIRECT);

    public FriendSelectSingleAdapter(Context context, int resource, List<FriendSelectSingle> input_datalist)
    {
        super(context, resource, input_datalist);
        this.context = context;
        this.resource = resource;
        this.datalist = input_datalist;
    }

    // KHANDAQ (29.11.2026, inbox #70): inviting to a group, a contact already in it is read, not chosen
    // (DESIGN-group-invite-members.md §3).
    @Override
    public boolean areAllItemsEnabled()
    {
        for (final FriendSelectSingle entry : datalist)
        {
            if (entry.already_member)
            {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean isEnabled(final int position)
    {
        return (position >= 0) && (position < datalist.size()) && !datalist.get(position).already_member;
    }

    /**
     * KHANDAQ (ANR, 17.12.2026): a contact, a group and the saved chat are drawn in rows of their own kind, so that a
     * row given again for reuse (convertView) is one of the same kind: a group's row never keeps a person's picture.
     */
    @Override
    public int getViewTypeCount()
    {
        return 3;
    }

    @Override
    public int getItemViewType(final int position)
    {
        final int type = datalist.get(position).getType();
        return (type == 2) ? 1 : ((type == FriendSelectSingle.TYPE_FAVORITES) ? 2 : 0);
    }

    /** KHANDAQ (ANR, 17.12.2026): the views of a row, found once when it is made and kept with it for its reuse. */
    private static final class Holder
    {
        final TextView name;
        final TextView status;
        final AirTileView avatar;
        final ImageView status_icon;
        final ImageView relay_icon;
        /** The name's ink as the row was made, for a reused row of a contact in the group already. */
        final ColorStateList name_colors;
        /** The contact the row shows now; null for a group and the saved chat. */
        FriendSelectSingle contact = null;

        Holder(final View view)
        {
            name = view.findViewById(R.id.textViewName);
            status = view.findViewById(R.id.textViewStatus);
            avatar = view.findViewById(R.id.f_avatar_icon);
            status_icon = view.findViewById(R.id.f_status_icon);
            relay_icon = view.findViewById(R.id.f_relay_icon);
            name_colors = name.getTextColors();
        }
    }

    /**
     * KHANDAQ (ANR, 17.12.2026): the relay of each contact of {@code keys} that has one, read off the main thread once
     * the list is loaded (FriendSelectSingleActivity.read_relays): the rows' bind read it, the relay's row and the
     * contact's push address in the database on the main thread at every bind of a scroll.
     */
    static Map<String, FriendSelectSingle.Relay> read_relays(final List<String> keys)
    {
        final Map<String, FriendSelectSingle.Relay> relays = new HashMap<>();
        for (final String key : keys)
        {
            try
            {
                final String relay = get_relay_for_friend(key);
                if (relay != null)
                {
                    final FriendList relay_fl = main_get_friend(tox_friend_by_public_key__wrapper(relay));
                    final Integer relay_connection = (relay_fl == null) ? null : relay_fl.TOX_CONNECTION_real;
                    relays.put(key, new FriendSelectSingle.Relay(relay, relay_connection));
                }
            }
            catch (Throwable e)
            {
                Log.i(TAG, "read_relays:EE:" + e.getMessage());
            }
        }
        return relays;
    }

    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): the presence known now. Of the rows {@code list} shows
     * those it changed say it in their places, and no other is drawn again. Returns how many.
     */
    int show_reach(final AirContactReach now, final ViewGroup list)
    {
        final AirContactReach before = reach;
        reach = now;
        int drawn = 0;
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final Object tag = list.getChildAt(i).getTag();
            final FriendSelectSingle contact = (tag instanceof Holder) ? ((Holder) tag).contact : null;
            if (contact != null && (before.known() != now.known()
                                    || !says_same(before.now(contact.pubkey, contact.reach),
                                                  now.now(contact.pubkey, contact.reach))))
            {
                bind_presence((Holder) tag, contact, true);
                drawn++;
            }
        }
        return drawn;
    }

    /** Whether a row says the same of the two: the dot with "online", and the approximate words (PRS-02). */
    private static boolean says_same(final AirModel.Reach one, final AirModel.Reach other)
    {
        return (one.showsOnline() == other.showsOnline()) && (one.word() == other.word());
    }

    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3): a contact's presence, the online dot on the tile and the
     * words under the name, online in live; of one in the group already the note says why it is not offered (29.11.2026,
     * inbox #70), and a screen reader hears "online" after it. While our own node is not online nothing of the others
     * is known: no dot and no word of it. {@code stood}: the row showed them already, so the dot comes with its fade.
     * KHANDAQ (PRS-02): the approximate words in place of both of somebody who asked, or whom we ask, not to show it.
     */
    private void bind_presence(final Holder holder, final FriendSelectSingle contact, final boolean stood)
    {
        final AirModel.Reach now = reach.now(contact.pubkey, contact.reach);
        final boolean online = now.showsOnline();
        holder.avatar.setPresence(online, AirAdapter.rowGround(context, false), stood);
        final TextView textViewStatus = holder.status;
        if (textViewStatus == null)
        {
            return;
        }
        if (contact.already_member)
        {
            textViewStatus.setText(R.string.air_invite_already_member);
            textViewStatus.setTextColor(AirUi.color(context, R.color.kq_ink_2));
            textViewStatus.setContentDescription(online ? context.getString(R.string.air_invite_already_member)
                                                          + SpokenJoin.of(context).parts
                                                          + context.getString(R.string.air_reach_live) : null);
            textViewStatus.setVisibility(View.VISIBLE);
            return;
        }
        // KHANDAQ (Figma): presence as words, not coloured dots. KHANDAQ (task 16, APP-01): in the roles of the palette
        // in force (the context is the picker): online in live, the rest in the second ink.
        final AirPresence.Word word = now.word();
        textViewStatus.setText(online ? R.string.group_info_member_online
                                      : (word == null) ? R.string.group_info_member_offline : word.text);
        textViewStatus.setTextColor(AirUi.color(context, online ? R.color.kq_live : R.color.kq_ink_2));
        textViewStatus.setContentDescription(null);
        textViewStatus.setVisibility(reach.known() ? View.VISIBLE : View.GONE);
    }

    @NonNull
    @Override
    public View getView(final int position, @Nullable View convertView, @NonNull ViewGroup parent)
    {
        // KHANDAQ (ANR, 17.12.2026): a row is made once and used again (convertView), and drawn from what the list read
        // (FriendSelectSingle), not main_get_friend, get_relay_for_friend and get_pushurl_for_friend on the main thread
        // at every bind, with a new row inflated each time.
        View view = convertView;
        Holder holder = (view != null && view.getTag() instanceof Holder) ? (Holder) view.getTag() : null;
        if (holder == null)
        {
            view = LayoutInflater.from(context).inflate(resource, null, false);
            holder = new Holder(view);
            view.setTag(holder);
        }
        TextView textViewName = holder.name;
        TextView textViewStatus = holder.status;
        AirTileView avatar = holder.avatar;
        ImageView f_status_icon = holder.status_icon;
        ImageView f_relay_icon = holder.relay_icon;
        FriendSelectSingle friend_entry = datalist.get(position);
        holder.contact = (friend_entry.getType() == 0) ? friend_entry : null;
        if (holder.contact == null)
        {
            // KHANDAQ (PRS-01): a group and the saved chat have no dot; of a row that was a contact's, it is taken off
            // with the words a screen reader had for it.
            avatar.setPresence(false, AirAdapter.rowGround(context, false), false);
            if (textViewStatus != null)
            {
                textViewStatus.setContentDescription(null);
            }
        }
        // KHANDAQ (redesign v2, C06 invite): the group glyph at the end says "in the group already", as the kit's row.
        final View member_glyph = view.findViewById(R.id.f_member_glyph);
        if (member_glyph != null)
        {
            member_glyph.setVisibility((friend_entry.getType() == 0) && friend_entry.already_member ? View.VISIBLE
                                                                                                    : View.GONE);
        }

        if (friend_entry.getType() == 0)
        {
            // A reused row starts as one just made: the name in its ink, no dot drawn.
            textViewName.setTextColor(holder.name_colors);
            f_status_icon.setImageDrawable(null);
            f_relay_icon.setImageDrawable(null);

            // ------ now fill with data ------
            textViewName.setText(friend_entry.getName());
            // KHANDAQ (PRS-01): the tile of a row with the photo the list read, not a round picture of another size
            // looked up at the bind.
            avatar.bind(AirTileView.Kind.PERSON, friend_entry.getName(), AirModel.Tone.index(friend_entry.pubkey));
            ChatBubbleUiHelper.show_member_photo(avatar, friend_entry.photo);
            bind_presence(holder, friend_entry, false);
            if (friend_entry.already_member)
            {
                textViewName.setTextColor(AirUi.color(context, R.color.kq_ink_2));
            }

            f_status_icon.setVisibility(View.VISIBLE);
            f_relay_icon.setVisibility(View.INVISIBLE);

            final FriendSelectSingle.Relay relay_ = friend_entry.relay;

            if (relay_ != null) // friend HAS a relay
            {
                if (relay_.connection_real != null) // the relay is a friend of ours
                {
                    if (friend_entry.connection_real == 0)
                    {
                        f_status_icon.setImageResource(R.drawable.circle_red);
                    }
                    else
                    {
                        f_status_icon.setImageResource(R.drawable.circle_green);
                    }

                    if (relay_.connection_real == 0)
                    {
                        f_relay_icon.setImageResource(R.drawable.circle_red);
                    }
                    else
                    {
                        f_relay_icon.setImageResource(R.drawable.circle_green);
                    }

                    f_status_icon.setVisibility(View.VISIBLE);
                    f_relay_icon.setVisibility(View.VISIBLE);
                }
            }
            else // friend has no relay
            {
                // Log.d(TAG, "004");

                String get_pushurl_for_friend = friend_entry.push_url;

                if ((get_pushurl_for_friend != null) && (get_pushurl_for_friend.length() > "https:".length()))
                {
                    // friend has push support
                    f_relay_icon.setImageResource(R.drawable.circle_orange);
                    f_relay_icon.setVisibility(View.VISIBLE);
                }
                else
                {
                    if (friend_entry.connection == 0)
                    {
                        f_status_icon.setImageResource(R.drawable.circle_red);
                    }
                    else
                    {
                        f_status_icon.setImageResource(R.drawable.circle_green);
                    }
                }
            }
            // ------ now fill with data ------
        }
        else if (friend_entry.getType() == 2)
        {
            f_status_icon.setVisibility(View.INVISIBLE);
            f_relay_icon.setVisibility(View.INVISIBLE);
            if (textViewStatus != null)
            {
                // KHANDAQ (stage 5): the kind of row in words, where the name used to carry "NGC Group: ".
                textViewStatus.setText(R.string.air_group_dossier_title);
                textViewStatus.setTextColor(AirUi.color(context, R.color.kq_ink_2));
                textViewStatus.setVisibility(View.VISIBLE);
            }
            textViewName.setText(friend_entry.getName());
            avatar.bind(AirTileView.Kind.GROUP, friend_entry.getName(), AirModel.Tone.index(friend_entry.pubkey));
        }
        else if (friend_entry.getType() == FriendSelectSingle.TYPE_FAVORITES)
        {
            // same avatar and subtitle as the pinned row in the chat list
            f_status_icon.setVisibility(View.INVISIBLE);
            f_relay_icon.setVisibility(View.INVISIBLE);
            textViewName.setText(friend_entry.getName());
            avatar.bind(AirTileView.Kind.SAVED, friend_entry.getName(), 0);
            if (textViewStatus != null)
            {
                textViewStatus.setText(R.string.favorites_chat_subtitle);
                textViewStatus.setTextColor(AirUi.color(context, R.color.kq_ink_2));
                textViewStatus.setVisibility(View.VISIBLE);
            }
        }

        return view;
    }
}
