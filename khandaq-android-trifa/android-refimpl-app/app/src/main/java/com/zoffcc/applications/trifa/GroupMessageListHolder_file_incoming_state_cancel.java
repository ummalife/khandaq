/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2023 Zoff <zoff@zoff.cc>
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

import android.annotation.SuppressLint;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.amulyakhare.textdrawable.TextDrawable;
import com.bumptech.glide.Priority;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.FitCenter;
import com.bumptech.glide.request.RequestOptions;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;

import java.io.File;
import java.net.URLConnection;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.GroupMessageListActivity.add_quote_group_message_text;
import static com.zoffcc.applications.trifa.GroupMessageListFragment.group_search_messages_text;
import static com.zoffcc.applications.trifa.ChatMediaHelper.bindVideoPreview;
import static com.zoffcc.applications.trifa.ChatMediaHelper.groupMediaOpenTouchListener;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isGroupAudioMessage;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isGroupVideoMessage;
import static com.zoffcc.applications.trifa.HelperFriend.add_friend_real;
import static com.zoffcc.applications.trifa.HelperGeneric.darkenColor;
import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;
import static com.zoffcc.applications.trifa.HelperGeneric.hash_to_bucket;
import static com.zoffcc.applications.trifa.HelperGeneric.isColorDarkBrightness;
import static com.zoffcc.applications.trifa.HelperGeneric.lightenColor;
import static com.zoffcc.applications.trifa.HelperGeneric.short_time_format;
import static com.zoffcc.applications.trifa.HelperFriend.resolve_name_for_pubkey;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_name__wrapper;
import static com.zoffcc.applications.trifa.Identicon.bytesToHex;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_chatlist;
import static com.zoffcc.applications.trifa.MainActivity.PREF__global_font_size;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_EXPORT_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages;
import static com.zoffcc.applications.trifa.MessageListActivity.onClick_message_helper;
import static com.zoffcc.applications.trifa.MessageListActivity.onLongClick_message_helper;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONFERENCE_CHAT_BG_CORNER_RADIUS_IN_PX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGES_TIMEDELTA_NO_TIMESTAMP_MS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_ONLY_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_TEXT_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_TEXT_SIZE_FT_NORMAL;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXIRC_NGC_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXIRC_TOKTOK_GROUPID;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXIRC_TOKTOK_IRC_USER_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_CHATCOLOR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_FTV2;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class GroupMessageListHolder_file_incoming_state_cancel extends RecyclerView.ViewHolder implements View.OnClickListener, View.OnLongClickListener
{
    private static final String TAG = "trifa.MessageListHolder";

    private GroupMessage message_;
    private Context context;

    EmojiTextViewLinks textView;
    ImageView imageView;
    de.hdodenhof.circleimageview.CircleImageView img_avatar;
    TextView date_time;
    ViewGroup textView_container;
    ViewGroup layout_peer_name_container;
    TextView peer_name_text;
    ViewGroup layout_message_container;
    /** The author over the file's entry (AirFileEntry draws it); null in a layout without one. */
    TextView file_author;
    /** KHANDAQ (tester 21.11, 8255): the member's tile beside the entry and the column of the file after it. */
    AirTileView file_tile;
    boolean is_selected = false;
    boolean is_system_message = false;
    ImageView img_corner;
    ViewGroup ft_preview_container;
    ImageButton ft_preview_image;
    ViewGroup ft_export_button_container;
    ImageButton ft_export_button;
    ImageButton ft_share_button;
    me.jagar.chatvoiceplayerlibrary.vVoicePlayerView ft_audio_player;
    com.daimajia.numberprogressbar.NumberProgressBar ft_progressbar;

    public GroupMessageListHolder_file_incoming_state_cancel(View itemView, Context c)
    {
        super(itemView);
        this.context = c;

        textView_container = (ViewGroup) itemView.findViewById(R.id.m_container);
        textView = (EmojiTextViewLinks) itemView.findViewById(R.id.m_text);
        imageView = (ImageView) itemView.findViewById(R.id.m_icon);
        img_avatar = (de.hdodenhof.circleimageview.CircleImageView) itemView.findViewById(R.id.img_avatar);
        date_time = (TextView) itemView.findViewById(R.id.date_time);
        layout_peer_name_container = (ViewGroup) itemView.findViewById(R.id.layout_peer_name_container);
        peer_name_text = (TextView) itemView.findViewById(R.id.peer_name_text);
        layout_message_container = (ViewGroup) itemView.findViewById(R.id.layout_message_container);
        img_corner = (ImageView) itemView.findViewById(R.id.img_corner);
        file_author = (TextView) itemView.findViewById(R.id.air_file_author);
        file_tile = itemView.findViewById(R.id.air_file_tile);

        ft_preview_container = (ViewGroup) itemView.findViewById(R.id.ft_preview_container);
        ft_preview_image = (ImageButton) itemView.findViewById(R.id.ft_preview_image);

        try
        {
            ft_export_button_container = (ViewGroup) itemView.findViewById(R.id.ft_export_button_container);
            ft_export_button = (ImageButton) itemView.findViewById(R.id.ft_export_button);
            ft_share_button = (ImageButton) itemView.findViewById(R.id.ft_share_button);
        }
        catch(Exception e)
        {
            ft_export_button_container = null;
            ft_export_button = null;
            ft_share_button = null;
        }

        ft_audio_player = itemView.findViewById(R.id.ft_audio_player);
        ft_progressbar = itemView.findViewById(R.id.ft_progressbar);
    }

    public void bindMessageList(GroupMessage m)
    {
        AirFileEntry.setCopyActions(itemView, null);
        // KHANDAQ (#192): reaction chips under the bubble; KHANDAQ (parity GRP-09): not those of members hidden here
        final GroupMessage m_react = m;
        // KHANDAQ (inbox #172): with the group's id, for the faces on a chip and who reacted on a long press.
        ChatReactionsUiHelper.bind_reactions_row(itemView, GroupHiddenMembers.shownReactions(m_react),
                m_react.group_identifier, emoji -> HelperMessageReaction.toggleOwnGroupReaction(m_react, emoji));
        // KHANDAQ (MSG-45): a double tap on the message puts the double-tap reaction, as its bar would.
        AirQuickReaction.attachGroup(itemView, m_react);

        message_ = m;

        if (m == null)
        {
            GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container,
                    GroupMessageLayoutHelper.hiddenRowLayout());
            return;
        }

        if (!GroupMessageLayoutHelper.isRenderableMessage(context, m))
        {
            GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container,
                    GroupMessageLayoutHelper.hiddenRowLayout());
            return;
        }

        if (ft_audio_player != null)
        {
            ft_audio_player.setVisibility(View.GONE);
        }
        ChatFileBubbleHelper.hide(itemView);
        ChatFileBubbleHelper.hideMediaPreview(itemView);
        ft_preview_container.setVisibility(View.VISIBLE);
        textView.setVisibility(View.GONE);

        String message__text = m.text;

        if (m.private_message == 1)
        {
            message__text = "Private Message:\n" + m.text;
        }

        if (m.tox_group_peer_role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_FOUNDER.value)
        {
            // TODO: make something nice looking here // message__text = "*Founder Message*\n" + message__text;
        }
        else if (m.tox_group_peer_role == ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_MODERATOR.value)
        {
            // TODO: make something nice looking here // message__text = "+Moderator Message+\n" + message__text;
        }

        String message__tox_peername = m.tox_group_peername;
        String message__tox_peerpubkey = m.tox_group_peer_pubkey;

        /*
        try
        {
            message__text = message__text + "\npeerid=" +
                            tox_group_peer_by_public_key(tox_group_by_groupid__wrapper(m.group_identifier),
                                                         m.tox_group_peer_pubkey);
        }
        catch (Exception e)
        {
        }
        */

        boolean handle_special_name = false;

        name_test_pk res = correct_pubkey(m);
        if (res.changed)
        {
            try
            {
                message__tox_peername = res.tox_peername;
                peer_name_text.setText(NameRules.sanitizeIncomingName(message__tox_peername));
                message__text = res.text;
                if (m.private_message == 1)
                {
                    message__text = "Private Message:\n" + res.text;
                }
                message__tox_peerpubkey = res.tox_peerpubkey;
                handle_special_name = true;
            }
            catch (Exception e)
            {
            }
        }

        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, MESSAGE_TEXT_SIZE[PREF__global_font_size]);

        // Log.i(TAG, "have_avatar_for_pubkey:0000:==========================");

        is_system_message = TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(message__tox_peerpubkey);
        // Log.i(TAG, "is_system_message=" + is_system_message + " message__tox_peerpubkey=" + message__tox_peerpubkey);

        is_selected = false;
        if (selected_group_messages.isEmpty())
        {
            is_selected = false;
        }
        else
        {
            is_selected = selected_group_messages.contains(m.id);
        }

        layout_message_container.setOnClickListener(onclick_listener);
        layout_message_container.setOnLongClickListener(onlongclick_listener);

        textView.setOnClickListener(new View.OnClickListener()
        {
            @Override
            public void onClick(View view)
            {
                layout_message_container.performClick();
            }
        });

        textView.setOnLongClickListener(new View.OnLongClickListener()
        {
            @Override
            public boolean onLongClick(View view)
            {
                layout_message_container.performLongClick();
                return true;
            }
        });

        // Log.i(TAG, "bindMessageList");

        // textView.setText("#" + m.id + ":" + message__text);
        textView.setCustomRegex(TOXURL_PATTERN);
        textView.addAutoLinkMode(ChatLinkModes.words());

        // KHANDAQ (tester 21.11, 8255): the name the member's tile takes its initials from; null for none.
        String tile_name = null;
        try
        {
            // KHANDAQ (docs/NAMES.md §5, §9): the member's name by key now, else the one the entry kept, both cleaned;
            // neither: the key's label ("Member #A1B2C3"). KHANDAQ (02.12.2026, inbox #115): the tile goes by that key
            // as well, as a text entry's does; a tile without initials only for an entry with neither a name nor a key.
            String peer_name = HelperGroup.group_entry_author_label(
                    HelperGroup.group_entry_author_name(m.group_identifier, message__tox_peerpubkey,
                                                        message__tox_peername), message__tox_peerpubkey);
            if (peer_name != null)
            {
                tile_name = peer_name;
            }
            else
            {
                peer_name = HelperFriend.member_fallback_label(message__tox_peerpubkey);
            }

            layout_peer_name_container.setVisibility(View.VISIBLE);
            // What TalkBack says of the line, set again below for a row that names nobody (GRP-29).
            peer_name_text.setContentDescription(null);
            try
            {
                if (message__tox_peerpubkey.compareTo("-1") == 0)
                {
                    peer_name_text.setText("-system-");
                }
                else if (GroupMessageListHolder_text_incoming_not_read
                                 .should_hide_claimed_author(false, m))
                {
                    // KHANDAQ (re-review 2026-08-22, KQ-03): the same rule the text bubble applies.
                    //
                    // A file record can never carry a signature — the 0x03 packet has no signed form
                    // — so a stale-key author's file row is the easiest thing in the protocol to put
                    // somebody else's name on. The row is kept; the identity is not asserted.
                    // KHANDAQ (owner, D3 of 22.12.2026; GRP-29): the line a text of the kind has, which
                    // AirFileEntry.bindGroup puts over the bubble, and what TalkBack says of it.
                    final GroupRelayedRowLine relayed =
                            GroupRelayedRowLine.ofRow(context, m, message__tox_peerpubkey);
                    peer_name_text.setText(relayed.line);
                    peer_name_text.setContentDescription(relayed.spoken);
                }
                else
                {
                    peer_name_text.setText(peer_name);
                }
            }
            catch (Exception e2)
            {
                e2.printStackTrace();
                Log.i(TAG, "bindMessageList:EE2:" + e2.getMessage());

                peer_name_text.setText(peer_name);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "bindMessageList:EE:" + e.getMessage());
        }

        //        textView.setAutoLinkText("" + message__tox_peerpubkey.substring((message__tox_peerpubkey.length() - 6),
        //                //
        //                message__tox_peerpubkey.length())
        //                //
        //                + ":" + message__text);

        if (com.vanniktech.emoji.EmojiUtils.isOnlyEmojis(message__text))
        {
            // text consits only of emojis -> increase size
            textView.setEmojiSize((int) dp2px(MESSAGE_EMOJI_ONLY_EMOJI_SIZE[PREF__global_font_size]));
        }
        else
        {
            textView.setEmojiSize((int) dp2px(MESSAGE_EMOJI_SIZE[PREF__global_font_size]));
        }

        int peer_color_fg = context.getResources().getColor(R.color.colorPrimaryDark);
        int peer_color_bg = context.getResources().getColor(R.color.material_drawer_background);
        int alpha_value = 160;
        // int peer_color_bg_with_alpha = (peer_color_bg & 0x00FFFFFF) | (alpha_value << 24);

        final int linkcolor = lightenColor(Color.BLUE, 0.3f);
        textView.setMentionModeColor(linkcolor);
        textView.setHashtagModeColor(linkcolor);
        textView.setUrlModeColor(linkcolor);
        textView.setPhoneModeColor(linkcolor);
        textView.setEmailModeColor(linkcolor);
        textView.setCustomModeColor(linkcolor);
        textView.setLinkTextColor(linkcolor);
        //
        textView.setTextColor(Color.BLACK);

        try
        {
            if (message__tox_peerpubkey.compareTo("-1") == 0)
            {
                peer_color_bg = TRIFA_SYSTEM_MESSAGE_PEER_CHATCOLOR;
            }
            else
            {
                peer_color_bg = ChatColors.get_shade(
                        ChatColors.PeerAvatarColors[hash_to_bucket(message__tox_peerpubkey, ChatColors.get_size())],
                        message__tox_peerpubkey);
            }
            // peer_color_bg_with_alpha = (peer_color_bg & 0x00FFFFFF) | (alpha_value << 24);
            textView.setTextColor(Color.BLACK);

            if (isColorDarkBrightness(peer_color_bg))
            {
                textView.setTextColor(darkenColor(Color.WHITE, 0.1f));
                //
                final int linkcolor_for_other_bg = darkenColor(Color.YELLOW, 0.1f);
                textView.setMentionModeColor(linkcolor_for_other_bg);
                textView.setHashtagModeColor(linkcolor_for_other_bg);
                textView.setUrlModeColor(linkcolor_for_other_bg);
                textView.setPhoneModeColor(linkcolor_for_other_bg);
                textView.setEmailModeColor(linkcolor_for_other_bg);
                textView.setCustomModeColor(linkcolor_for_other_bg);
                textView.setLinkTextColor(linkcolor_for_other_bg);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        if ((group_search_messages_text == null) || (group_search_messages_text.length() == 0))
        {
            textView.setAutoLinkText("");
        }
        else
        {
            textView.setAutoLinkTextHighlight("", group_search_messages_text);
        }

        boolean have_avatar_for_pubkey = false;
        FriendList fl_temp = null;

        if (!is_system_message)
        {
            ChatBubbleUiHelper.apply_message_text_style(textView, false);
            ChatBubbleUiHelper.apply_peer_name_style(peer_name_text, message__tox_peerpubkey);
        }

        img_corner.setVisibility(View.GONE);
        ChatBubbleUiHelper.hide_delivery_indicator(imageView);
        date_time.setVisibility(View.GONE);

        if (is_system_message)
        {
            img_avatar.setVisibility(View.GONE);
            img_corner.setVisibility(View.GONE);
            imageView.setVisibility(View.GONE);
            textView_container.setMinimumHeight(4);
            textView_container.setPadding((int) dp2px(4), textView_container.getPaddingTop(), (int) dp2px(4),
                                          textView_container.getPaddingBottom()); // left, top, right, bottom
            LinearLayout.LayoutParams parameter = (LinearLayout.LayoutParams) textView_container.getLayoutParams();
            parameter.setMargins((int) dp2px(20), parameter.topMargin, parameter.rightMargin,
                                 parameter.bottomMargin); // left, top, right, bottom
            textView_container.setLayoutParams(parameter);
            // peer_name_text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);

            // -------------------------------
            // make text smaller for system messages
            int system_font_size_used = MESSAGE_TEXT_SIZE[PREF__global_font_size] - 5;
            if (system_font_size_used < 9)
            {
                system_font_size_used = 9;
            }
            textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, system_font_size_used);
            // -------------------------------
        }
        else
        {

            // TODO: do we need to reset here? -> yes
            img_avatar.setVisibility(View.VISIBLE);
            img_corner.setVisibility(View.GONE);
            ChatBubbleUiHelper.hide_delivery_indicator(imageView);
            textView_container.setMinimumHeight((int) dp2px(0));
            LinearLayout.LayoutParams parameter = (LinearLayout.LayoutParams) textView_container.getLayoutParams();
            parameter.setMargins(0, parameter.topMargin, parameter.rightMargin,
                                 parameter.bottomMargin); // left, top, right, bottom
            textView_container.setLayoutParams(parameter);
            // peer_name_text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);

            final String peer_pubkey_for_profile = message__tox_peerpubkey;
            final View.OnClickListener open_peer_profile_listener = new View.OnClickListener()
            {
                @Override
                public void onClick(final View v)
                {
                    if (!is_selected)
                    {
                        GroupMessageListActivity.open_group_peer_info_activity(v.getContext(),
                                peer_pubkey_for_profile, m.group_identifier);
                    }
                }
            };
            img_avatar.setOnClickListener(open_peer_profile_listener);
            layout_peer_name_container.setOnClickListener(open_peer_profile_listener);
            peer_name_text.setOnClickListener(open_peer_profile_listener);

        }

        // KHANDAQ (0.2.58): the entry shows the author in air_file_author (AirFileEntry), not in the views
        // above, which it hides: the name it shows opens the member's profile, by the rule of a text.
        final String author_pubkey = message__tox_peerpubkey;
        final View.OnClickListener open_author =
                GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(is_system_message, m,
                                                                                         author_pubkey) ? v -> {
                    if (!is_selected)
                    {
                        GroupMessageListActivity.open_group_peer_info_activity(v.getContext(), author_pubkey,
                                                                               m.group_identifier);
                    }
                } : null;
        AirTranscript.bindAuthorTap(file_author, layout_message_container, open_author);

        // KHANDAQ (tester 21.11, 8255): the member's tile beside the last bubble of their run, as beside a text, in the
        // tone the author takes over this one (AirFileEntry.bindGroup); AirBubbles puts it in its place, again as
        // neighbours change. KHANDAQ (owner, 28.11.2026): one the history brought has the member's tile too.
        final boolean author_named = (tile_name != null) && !tile_name.trim().isEmpty() && !"-1".equals(tile_name);
        final String tone_key = ((m.tox_group_peer_pubkey == null) || m.tox_group_peer_pubkey.isEmpty())
                                ? tile_name : m.tox_group_peer_pubkey;
        AirTranscript.bindAuthorTile(file_tile, layout_message_container, m,
                                     is_system_message ? null : new AirTranscript.AuthorTile(
                                             m.id, GroupMessageListHolder_text_incoming_not_read
                                                     .should_show_plain_author_tile(m, author_named),
                                             tile_name, AirModel.Tone.index(tone_key), open_author,
                                             author_pubkey));

        // --------- peer name (show only if different from previous message) ---------
        // --------- peer name (show only if different from previous message) ---------
        // --------- peer name (show only if different from previous message) ---------
        peer_name_text.setVisibility(View.GONE);
        int my_position = this.getAdapterPosition();
        if (my_position != RecyclerView.NO_POSITION)
        {
            try
            {
                if (MainActivity.group_message_list_fragment.adapter != null)
                {
                    if (my_position < 1)
                    {
                        peer_name_text.setVisibility(View.VISIBLE);
                    }
                    else
                    {
                        name_test_pk res2 = correct_pubkey(
                                MainActivity.group_message_list_fragment.adapter.get_item(my_position));

                        name_test_pk res3 = correct_pubkey(
                                MainActivity.group_message_list_fragment.adapter.get_item(my_position - 1));

                        String peer_cur = null;
                        String peer_prev = null;

                        if (res2.changed)
                        {
                            peer_cur = res2.tox_peerpubkey;
                        }
                        else
                        {
                            peer_cur = MainActivity.group_message_list_fragment.adapter.get_item(
                                    my_position).tox_group_peer_pubkey;
                        }

                        if (res3.changed)
                        {
                            peer_prev = res3.tox_peerpubkey;
                        }
                        else
                        {
                            peer_prev = MainActivity.group_message_list_fragment.adapter.get_item(
                                    my_position - 1).tox_group_peer_pubkey;
                        }


                        if ((peer_cur == null) || (peer_prev == null))
                        {
                            peer_name_text.setVisibility(View.VISIBLE);
                        }
                        else if (!peer_cur.equals(peer_prev))
                        {
                            peer_name_text.setVisibility(View.VISIBLE);
                        }
                    }
                }
            }
            catch (Exception e)
            {
            }
        }
        // --------- peer name (show only if different from previous message) ---------
        // --------- peer name (show only if different from previous message) ---------
        // --------- peer name (show only if different from previous message) ---------

        // --------- timestamp inside bubble (same as text messages) ---------

        textView.setVisibility(View.GONE);
        try
        {
            ft_export_button_container.setVisibility(View.VISIBLE);
            ft_export_button.setVisibility(View.VISIBLE);
            ft_share_button.setVisibility(View.GONE);
            ft_export_button.setImageResource(android.R.drawable.ic_menu_save);
        }
        catch(Exception e)
        {
        }

        if (ft_audio_player != null)
        {
            ft_audio_player.setVisibility(View.GONE);
        }

        // KHANDAQ (MED-29): a name that gives no type is drawn by its first bytes once whole (PictureHead).
        final boolean is_image = PictureHead.isGroupPicture(context, message_);
        final boolean is_video = isGroupVideoMessage(context, message_);
        final boolean is_audio = isGroupAudioMessage(context, message_);

        // Build the preview image only when the displayed message changes. Progress re-binds otherwise
        // restart the loading spinner / re-decode the partial file every time => visible flicker.
        final String previewSig = "ld:" + (message_.msg_id_hash != null ? message_.msg_id_hash : "");
        final boolean previewAlreadyBuilt = previewSig.equals(ft_preview_image.getTag(R.id.ft_preview_image));
        if (!previewAlreadyBuilt)
        {
            GlideApp.with(context).clear(ft_preview_image);
            // KHANDAQ (redesign, stage 3b): the still plate under the photo until its picture comes.
            ft_preview_image.setImageDrawable(null);
            ft_preview_image.setTag(R.id.ft_preview_image, previewSig);
        }

        // KHANDAQ (#120): incoming media not downloaded yet because the attachment policy forbids
        // auto-download (and no explicit request). Show a clear download icon instead of an endless
        // spinner; the touch listener (openGroupMessageMedia) turns a tap into the explicit fetch.
        final boolean needs_manual_download = (message_.direction == 0) && (is_image || is_video || is_audio)
                && !HelperFiletransfer.isGroupMessageMediaReady(message_, null)
                && !HelperGroup.ngc_incoming_download_allowed(message_);

        // KHANDAQ (task 24, docs/LARGE-FILES.md sections 11.1 and 11.3): a photo or a video of theirs before its
        // bytes stands in the box AirFileEntry draws (the mark of what it waits for, the poster its BEGIN sent, a tap
        // doing its first action), and nothing is read of a file that is not here. Loading it put the play glyph of
        // a missing video, cropped to fill, over that box (a blank white box on the emulator, 07.12.2026), and a load
        // of a missing photo took its mark away. The tag makes a load still under way for this view drop its result.
        final boolean boxBeforeBytes = (message_.direction == 0) && (is_image || is_video)
                                       && !HelperFiletransfer.isGroupMessageMediaReady(message_, null)
                                       && (AirFileEntry.beforeBytes(message_.file_name) != null);
        if (boxBeforeBytes)
        {
            textView.setVisibility(View.GONE);
            ft_preview_container.setVisibility(View.VISIBLE);
            try
            {
                GlideApp.with(context).clear(ft_preview_image);
            }
            catch (Exception ignored)
            {
            }
            ft_preview_image.setTag(R.id.ft_preview_image,
                                    "before:" + (message_.msg_id_hash != null ? message_.msg_id_hash : ""));
            MediaTap.set(ft_preview_image, null, null);
        }
        else if (needs_manual_download)
        {
            ChatFileBubbleHelper.showMediaPreview(itemView, (int) dp2px(150));
            textView.setVisibility(View.GONE);
            try
            {
                GlideApp.with(context).clear(ft_preview_image);
            }
            catch (Exception ignored)
            {
            }
            ft_preview_image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            ft_preview_image.setImageDrawable(new IconicsDrawable(context).
                    icon(GoogleMaterial.Icon.gmd_file_download).color(Color.WHITE).sizeDp(48));
            ft_preview_image.setTag(R.id.ft_preview_image,
                    "dl:" + (message_.msg_id_hash != null ? message_.msg_id_hash : ""));
            MediaTap.set(ft_preview_image, groupMediaOpenTouchListener(context, message_, null, layout_message_container),
                         ChatMediaHelper.groupMessageMediaDisplayLabel(context, message_));
        }
        else if (is_image)
        {
            ChatFileBubbleHelper.showMediaPreview(itemView, (int) dp2px(150));
            textView.setVisibility(View.GONE);

            MediaTap.set(ft_preview_image, groupMediaOpenTouchListener(context, message_, null, layout_message_container),
                         context.getString(R.string.media_label_photo));

            final String mediaPath = HelperFiletransfer.resolveGroupMessageMediaPath(message_);
            // KHANDAQ (Figma): the photo at a sane size (override + FitCenter) instead of the full width of the
            // row; its bubble cuts it (#102).
            ChatBubbleUiHelper.apply_media_thumb_wrap(ft_preview_container);
            ChatBubbleUiHelper.apply_media_thumb_wrap(ft_preview_image);
            final RequestOptions glide_options = new RequestOptions().
                    override(ChatBubbleUiHelper.media_thumb_max_w_px(context),
                            ChatBubbleUiHelper.media_thumb_max_h_px(context)).
                    transform(new FitCenter());

            // KHANDAQ (#67): always (re)issue the load so a recycled/cleared preview is repopulated
            // (served from Glide memory cache on repeat = no flicker); only the spinner reset is gated.
            if (VFS_ENCRYPT && (mediaPath != null))
            {
                info.guardianproject.iocipher.File f2 = new info.guardianproject.iocipher.File(mediaPath);
                try
                {
                    GlideApp.
                            with(context).
                            load(f2).
                            apply(glide_options).
                            diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                            skipMemoryCache(false).
                            priority(Priority.LOW).
                            // KHANDAQ (#172): no placeholder — the gated spinner above covers new
                            // content; same content keeps its bitmap during reload (no flash).
                            into(ft_preview_image);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
            else if (mediaPath != null)
            {
                try
                {
                    GlideApp.
                            with(context).
                            load(new java.io.File(mediaPath)).
                            apply(glide_options).
                            diskCacheStrategy(DiskCacheStrategy.RESOURCE).
                            skipMemoryCache(false).
                            priority(Priority.LOW).
                            // KHANDAQ (#172): no placeholder — the gated spinner above covers new
                            // content; same content keeps its bitmap during reload (no flash).
                            into(ft_preview_image);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        else if (is_video)  // ---- a video ----
        {
            try
            {
                textView.setVisibility(View.GONE);

                ft_preview_container.setVisibility(View.VISIBLE);
                ChatFileBubbleHelper.showMediaPreview(itemView, (int) dp2px(180));

                if (!previewAlreadyBuilt)
                {
                    bindVideoPreview(context, HelperFiletransfer.resolveGroupMessageMediaPath(message_), message_.id, null, ft_preview_image);
                }
                MediaTap.set(ft_preview_image,
                             groupMediaOpenTouchListener(context, message_, null, layout_message_container),
                             context.getString(R.string.media_label_video));
            }
            catch (Exception e)
            {
                e.printStackTrace();
            }
        }
        else if (is_audio) // ---- an audio file ----
        {
            if (PREF__compact_chatlist)
            {
                imageView.setVisibility(View.GONE);
                textView.setVisibility(View.GONE);
            }

            ft_preview_container.setVisibility(View.VISIBLE);
            ChatFileBubbleHelper.hideMediaPreview(itemView);

            if (ft_audio_player != null)
            {
                // KHANDAQ (#126): only attach the player to a fully-assembled voice. A still-downloading
                // chunked voice would otherwise render a dead "play / 00:00:00" control; keep it GONE so the
                // transfer-progress overlay shows real download progress instead, then flips to the player.
                if (HelperFiletransfer.isGroupMessageMediaReady(message_, null))
                {
                    HelperFiletransfer.safeRefreshAudioPlayer(ft_audio_player, message_.filename_fullpath);
                }
                else
                {
                    ft_audio_player.setVisibility(View.GONE);
                }
            }
        }
        else // ---- not an image or a video ----
        {
            textView.setVisibility(View.GONE);
            ChatFileBubbleHelper.hideMediaPreview(itemView);
            if (NgcGroupFileTransfer.shouldUseChunkedTransfer(message_.filesize))
            {
                final int pct = HelperGroup.ngc_file_transfer_progress_percent(message_.group_identifier, message_.msg_id_hash);
                if (pct >= 0 && pct < 100 && ft_progressbar != null)
                {
                    ft_progressbar.setVisibility(View.GONE);
                }
            }
        }

        ft_preview_container.setVisibility(View.VISIBLE);
        if (!is_image && !is_video)
        {
            ChatFileBubbleHelper.hideMediaPreview(itemView);
        }

        try
        {
            ft_export_button.setOnTouchListener(new View.OnTouchListener()
            {
                @Override
                public boolean onTouch(View v, MotionEvent event)
                {
                    if (event.getAction() == MotionEvent.ACTION_UP)
                    {
                        try
                        {
                            ask_export(v, m);
                        }
                        catch (Exception e)
                        {
                        }
                    }
                    return true;
                }
            });
        }
        catch (Exception e)
        {

        }

        // KHANDAQ (redesign, stage 3b): the entry's "Save to the phone" does what the old export button did.
        // KHANDAQ (MED-06, 16.12.2026): and Share hands over the file in the app's store, as a person's does
        // (AirFileEntry.shareSource); a group's Save keeps no place either.
        final GroupMessage copy_m = m;
        AirFileEntry.setCopyActions(itemView, new AirFileEntry.CopyActions()
        {
            @Override
            public void save(final View anchor)
            {
                ask_export(anchor, copy_m);
            }

            @Override
            public boolean canShare()
            {
                return AirFileEntry.canShare(null, copy_m.filename_fullpath);
            }

            @Override
            public void share(final View anchor)
            {
                AirFileEntry.share(anchor, AirFileEntry.shareSource(null, copy_m.filename_fullpath,
                                                                    FavoritesChatHelper.groupForwardName(copy_m)));
            }
        });

        ChatBubbleUiHelper.hide_delivery_indicator(imageView);

        final GroupMessageLayoutHelper.RowLayout rowLayout =
                GroupMessageLayoutHelper.layoutFor(m, my_position, context);
        // KHANDAQ (01.12.2026, #102): no margin of its own; the gap over a bubble is its run's (AirBubbles).
        GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container, rowLayout);
        if (!is_system_message)
        {
            if (!rowLayout.showPeerName)
            {
                layout_peer_name_container.setVisibility(View.GONE);
                peer_name_text.setVisibility(View.GONE);
            }
            else
            {
                peer_name_text.setVisibility(View.VISIBLE);
            }
            if (rowLayout.showAvatar)
            {
                img_avatar.setVisibility(View.VISIBLE);
                ChatBubbleUiHelper.fill_group_peer_avatar(context, message__tox_peerpubkey,
                        peer_name_text.getText().toString(), img_avatar);
            }
            else
            {
                img_avatar.setVisibility(View.INVISIBLE);
            }
            img_corner.setVisibility(View.GONE);
        }

        ChatBubbleUiHelper.bind_bubble_time(ChatBubbleUiHelper.find_bubble_time(itemView), date_time,
                short_time_format(m.sent_timestamp), false);

        ChatTransferProgressHelper.applyGroup(context, itemView, message_, false);
    }

    @Override
    public void onClick(View v)
    {
        // Log.i(TAG, "onClick");
    }

    /**
     * KHANDAQ (redesign, stage 3b): saving a copy outside the app asks from below first, in the app's
     * language and with the verb on the button (the copy is not encrypted); then the old export runs.
     */
    void ask_export(final View v, final GroupMessage m)
    {
        AirFileEntry.askExport(v, () -> {
            try
            {
                final String export_dst_pathname = SD_CARD_FILES_EXPORT_DIR + "/" + m.group_identifier + "/";
                try
                {
                    File dir = new File(export_dst_pathname);
                    dir.mkdirs();
                }
                catch (Exception e)
                {
                }

                new MainActivity.save_selected_group_message_custom_asynchtask(v.getContext(), m.path_name,
                                                                               m.file_name, export_dst_pathname,
                                                                               v).execute();
            }
            catch (Exception e)
            {
            }
        });
    }

    void DetachedFromWindow(boolean release)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
        {
            // since we need MediaDataSource which is only available on Android M and higher
            ft_audio_player.onPause();
            if (release)
            {
                ft_audio_player.onStop();
            }
        }
    }

    @Override
    public boolean onLongClick(final View v)
    {
        // Log.i(TAG, "onLongClick");
        return true;
    }

    private void showDialog_url(final Context c, final String title, final String url1)
    {
        String url2 = url1;

        // check to see if protocol is specified in URL, otherwise add "http://"
        if (!url2.contains("://"))
        {
            url2 = "https://" + url1;
        }
        final String url = url2;

        final androidx.appcompat.app.AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(this.context);
        builder.setMessage(url).setTitle(title).
                setCancelable(false).
                setPositiveButton("OK", new DialogInterface.OnClickListener()
        {
            public void onClick(DialogInterface dialog, int id)
            {
                try
                {
                    Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    c.startActivity(intent);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
                dialog.dismiss();
            }
        }).setNegativeButton("Cancel", new DialogInterface.OnClickListener()
        {
            public void onClick(DialogInterface dialog, int id)
            {
            }
        });

        final androidx.appcompat.app.AlertDialog alert = builder.create();
        alert.show();
    }

    private void showDialog_email(final Context c, final String title, final String email_addr)
    {
        final androidx.appcompat.app.AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(this.context);
        builder.setMessage(email_addr).setTitle(title).
                setCancelable(false).
                setPositiveButton("OK", new DialogInterface.OnClickListener()
        {
            public void onClick(DialogInterface dialog, int id)
            {
                try
                {
                    Intent emailIntent = new Intent(Intent.ACTION_SENDTO,
                                                    Uri.fromParts("mailto", email_addr, null));
                    emailIntent.setType("message/rfc822");
                    // emailIntent.putExtra(Intent.EXTRA_SUBJECT, "Subject");
                    // emailIntent.putExtra(Intent.EXTRA_TEXT, "Body");
                    c.startActivity(Intent.createChooser(emailIntent, "Send email..."));
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
                dialog.dismiss();
            }
        }).setNegativeButton("Cancel", new DialogInterface.OnClickListener()
        {
            public void onClick(DialogInterface dialog, int id)
            {
            }
        });

        final androidx.appcompat.app.AlertDialog alert = builder.create();
        alert.show();
    }

    private void showDialog_tox(final Context c, final String title, final String toxid)
    {
        final androidx.appcompat.app.AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(this.context);
        builder.setMessage(toxid.toUpperCase()).setTitle(title).
                setCancelable(false).
                setPositiveButton("OK", new DialogInterface.OnClickListener()
        {
            public void onClick(DialogInterface dialog, int id)
            {
                try
                {
                    String friend_tox_id = toxid.toUpperCase().replace(" ", "").replaceFirst("tox:",
                                                                                             "").replaceFirst(
                            "TOX:", "").replaceFirst("Tox:", "");
                    add_friend_real(friend_tox_id);
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
                dialog.dismiss();
            }
        }).setNegativeButton("Cancel", new DialogInterface.OnClickListener()
        {
            public void onClick(DialogInterface dialog, int id)
            {
            }
        });

        final AlertDialog alert = builder.create();
        alert.show();
    }

    private View.OnClickListener onclick_listener = new View.OnClickListener()
    {
        @Override
        public void onClick(final View v)
        {
            is_selected = GroupMessageListActivity.onClick_message_helper(v, is_selected, message_);
        }
    };

    private View.OnLongClickListener onlongclick_listener = new View.OnLongClickListener()
    {
        @Override
        public boolean onLongClick(final View v)
        {
            GroupMessageListActivity.long_click_message_return res = GroupMessageListActivity.onLongClick_message_helper(
                    context, v, is_selected, message_);
            is_selected = res.is_selected;
            return res.ret_value;
        }
    };

    class name_test_pk
    {
        boolean changed;
        String tox_peername;
        String text;
        String tox_peerpubkey;
    }

    name_test_pk correct_pubkey(GroupMessage m)
    {
        name_test_pk ret = new name_test_pk();
        ret.changed = false;

        try
        {
            if (m.group_identifier.equals(TOXIRC_TOKTOK_GROUPID))
            {
                try
                {
                    if (m.tox_group_peer_pubkey.equals(TOXIRC_NGC_PUBKEY))
                    {
                        // toxirc messages will be displayed in a special way
                        if (m.text.length() > (3 + 1))
                        {
                            if (m.text.startsWith("<"))
                            {
                                int start_pos = m.text.indexOf("<");
                                int end_pos = m.text.indexOf("> ");

                                if ((start_pos > -1) && (end_pos > -1) && (end_pos > start_pos))
                                {
                                    try
                                    {
                                        String peer_name_corrected = m.text.substring(start_pos + 1, end_pos);

                                        ret.tox_peername = peer_name_corrected;

                                        ret.text = m.text.substring(end_pos + 2);

                                        String new_fake_pubkey = bytesToHex(TrifaSetPatternActivity.sha256(
                                                TrifaSetPatternActivity.StringToBytes2(
                                                        m.tox_group_peer_pubkey + "--" + peer_name_corrected)));

                                        new_fake_pubkey = new_fake_pubkey.substring(1, new_fake_pubkey.length() - 2);
                                        ret.tox_peerpubkey = new_fake_pubkey;
                                        ret.changed = true;
                                    }
                                    catch (Exception e)
                                    {
                                    }
                                }
                            }
                        }
                    }
                }
                catch (Exception ignored)
                {
                }

                try
                {
                    if (ret.tox_peerpubkey.equals(TOXIRC_TOKTOK_IRC_USER_PUBKEY) && ret.changed)
                    {
                        // toktok irc messages will be displayed in a special way
                        if (ret.text.length() > (3 + 1))
                        {
                            if (ret.text.startsWith("<"))
                            {
                                int start_pos = ret.text.indexOf("<");
                                int end_pos = ret.text.indexOf("> ");

                                if ((start_pos > -1) && (end_pos > -1) && (end_pos > start_pos))
                                {
                                    try
                                    {
                                        String peer_name_corrected = ret.text.substring(start_pos + 1, end_pos);

                                        ret.tox_peername = peer_name_corrected;

                                        ret.text = ret.text.substring(end_pos + 2);

                                        String new_fake_pubkey = bytesToHex(TrifaSetPatternActivity.sha256(
                                                TrifaSetPatternActivity.StringToBytes2(
                                                        ret.tox_peerpubkey + "--" + peer_name_corrected)));

                                        new_fake_pubkey = new_fake_pubkey.substring(1, new_fake_pubkey.length() - 2);
                                        ret.tox_peerpubkey = new_fake_pubkey;
                                        ret.changed = true;
                                    }
                                    catch (Exception e)
                                    {
                                    }
                                }
                            }
                        }
                    }
                }
                catch (Exception ignored)
                {
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return ret;
    }
}
