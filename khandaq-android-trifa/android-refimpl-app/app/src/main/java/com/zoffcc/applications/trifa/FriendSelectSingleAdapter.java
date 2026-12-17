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
import android.graphics.Color;
import android.graphics.drawable.Drawable;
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

import java.util.List;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperFriend.main_get_friend;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperRelay.get_pushurl_for_friend;
import static com.zoffcc.applications.trifa.HelperRelay.get_relay_for_friend;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP;

public class FriendSelectSingleAdapter extends ArrayAdapter<FriendSelectSingle>
{
    List<FriendSelectSingle> datalist;
    Context context;
    int resource;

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

    @NonNull
    @Override
    public View getView(final int position, @Nullable View convertView, @NonNull ViewGroup parent)
    {
        LayoutInflater layoutInflater = LayoutInflater.from(context);
        View view = layoutInflater.inflate(resource, null, false);
        TextView textViewName = view.findViewById(R.id.textViewName);
        TextView textViewStatus = view.findViewById(R.id.textViewStatus);
        de.hdodenhof.circleimageview.CircleImageView avatar = (de.hdodenhof.circleimageview.CircleImageView) view.findViewById(
                R.id.f_avatar_icon);
        ImageView f_status_icon = (ImageView) view.findViewById(R.id.f_status_icon);
        ImageView f_relay_icon = (ImageView) view.findViewById(R.id.f_relay_icon);
        FriendSelectSingle friend_entry = datalist.get(position);
        // KHANDAQ (redesign v2, C06 invite): the group glyph at the end says "in the group already", as the kit's row.
        final View member_glyph = view.findViewById(R.id.f_member_glyph);
        if (member_glyph != null)
        {
            member_glyph.setVisibility((friend_entry.getType() == 0) && friend_entry.already_member ? View.VISIBLE
                                                                                                    : View.GONE);
        }

        if (friend_entry.getType() == 0)
        {
            final FriendList fl = main_get_friend(friend_entry.pubkey);

            // ------ now fill with data ------
            textViewName.setText(friend_entry.getName());
            ChatBubbleUiHelper.fill_friend_list_avatar(context, fl.tox_public_key_string, friend_entry.getName(), avatar);

            // KHANDAQ (Figma): presence as green "в сети" / grey "не в сети" text, not colored dots.
            if (textViewStatus != null)
            {
                final boolean online = fl.TOX_CONNECTION_real != TOX_CONNECTION_NONE.value;
                textViewStatus.setText(online ? R.string.group_info_member_online : R.string.group_info_member_offline);
                // KHANDAQ (task 16, APP-01): the roles of the palette in force (the context is the picker): online in
                // live, as the dossier's dot, the rest in the second ink.
                textViewStatus.setTextColor(AirUi.color(context, online ? R.color.kq_live : R.color.kq_ink_2));
                textViewStatus.setVisibility(View.VISIBLE);
                if (friend_entry.already_member)
                {
                    // KHANDAQ (29.11.2026, inbox #70): in the group already: the note says why it is not offered.
                    textViewStatus.setText(R.string.air_invite_already_member);
                    textViewStatus.setTextColor(AirUi.color(context, R.color.kq_ink_2));
                    textViewName.setTextColor(AirUi.color(context, R.color.kq_ink_2));
                }
            }

            f_status_icon.setVisibility(View.VISIBLE);
            f_relay_icon.setVisibility(View.INVISIBLE);

            String relay_ = get_relay_for_friend(fl.tox_public_key_string);

            if (relay_ != null) // friend HAS a relay
            {
                FriendList relay_fl = main_get_friend(tox_friend_by_public_key__wrapper(relay_));

                if (relay_fl != null)
                {
                    if (fl.TOX_CONNECTION_real == 0)
                    {
                        f_status_icon.setImageResource(R.drawable.circle_red);
                    }
                    else
                    {
                        f_status_icon.setImageResource(R.drawable.circle_green);
                    }

                    if (relay_fl.TOX_CONNECTION_real == 0)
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

                String get_pushurl_for_friend = get_pushurl_for_friend(fl.tox_public_key_string);

                if ((get_pushurl_for_friend != null) && (get_pushurl_for_friend.length() > "https:".length()))
                {
                    // friend has push support
                    f_relay_icon.setImageResource(R.drawable.circle_orange);
                    f_relay_icon.setVisibility(View.VISIBLE);
                }
                else
                {
                    if (fl.TOX_CONNECTION == 0)
                    {
                        f_status_icon.setImageResource(R.drawable.circle_red);
                    }
                    else
                    {
                        f_status_icon.setImageResource(R.drawable.circle_green);
                    }
                }
            }

            try
            {
                if (fl.TOX_CONNECTION_real == TOX_CONNECTION_NONE.value)
                {
                    avatar.setBorderColor(Color.parseColor("#40000000"));
                }
                else if (fl.TOX_CONNECTION_real == TOX_CONNECTION_TCP.value)
                {
                    avatar.setBorderColor(Color.parseColor("#FFCE00"));
                }
                else // UDP
                {
                    avatar.setBorderColor(Color.parseColor("#04B431"));
                }
            }
            catch (Exception e)
            {
                e.printStackTrace();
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
        }
        else if (friend_entry.getType() == FriendSelectSingle.TYPE_FAVORITES)
        {
            // same avatar and subtitle as the pinned row in the chat list
            f_status_icon.setVisibility(View.INVISIBLE);
            f_relay_icon.setVisibility(View.INVISIBLE);
            textViewName.setText(friend_entry.getName());
            FavoritesChatHelper.bindListAvatar(avatar);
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
