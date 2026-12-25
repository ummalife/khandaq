/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2022 Zoff <zoff@zoff.cc>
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
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.amulyakhare.textdrawable.TextDrawable;
import com.daimajia.swipe.SwipeLayout;
import com.luseen.autolinklibrary.AutoLinkMode;
import com.luseen.autolinklibrary.AutoLinkOnClickListener;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.mikepenz.google_material_typeface_library.GoogleMaterial;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;

import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.GroupMessageListActivity.add_quote_group_message_text;
import static com.zoffcc.applications.trifa.GroupMessageListFragment.group_search_messages_text;
import static com.zoffcc.applications.trifa.HelperGeneric.darkenColor;
import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;
import static com.zoffcc.applications.trifa.HelperGeneric.hash_to_bucket;
import static com.zoffcc.applications.trifa.HelperGeneric.isColorDarkBrightness;
import static com.zoffcc.applications.trifa.HelperGeneric.lightenColor;
import static com.zoffcc.applications.trifa.HelperGeneric.long_date_time_format;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_name__wrapper;
import static com.zoffcc.applications.trifa.Identicon.bytesToHex;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_chatlist;
import static com.zoffcc.applications.trifa.MainActivity.PREF__global_font_size;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages;
import static com.zoffcc.applications.trifa.TRIFAGlobals.CONFERENCE_CHAT_BG_CORNER_RADIUS_IN_PX;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGES_TIMEDELTA_NO_TIMESTAMP_MS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_ONLY_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_TEXT_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXIRC_NGC_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXIRC_TOKTOK_GROUPID;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXIRC_TOKTOK_IRC_USER_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_CHATCOLOR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

public class GroupMessageListHolder_text_incoming_not_read extends RecyclerView.ViewHolder implements View.OnClickListener, View.OnLongClickListener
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
    /** The author over the first bubble of a run; null in the old bubble layout. */
    TextView entry_author;
    /** KHANDAQ (tester 21.11, 8255): the member's tile beside the bubble. */
    AirTileView entry_tile;
    boolean is_selected = false;
    boolean is_system_message = false;
    ImageView img_corner;
    int swipe_state = 0;
    int swipe_state_done = 0;
    SwipeLayout swipeLayout = null;

    public GroupMessageListHolder_text_incoming_not_read(View itemView, Context c)
    {
        super(itemView);

        // Log.i(TAG, "MessageListHolder");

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
        entry_author = (TextView) itemView.findViewById(R.id.air_entry_author);
        entry_tile = itemView.findViewById(R.id.air_entry_tile);

        // KHANDAQ (redesign, stage 3b): the group conversation's text rows are entries of the transcript.
        if (AirTranscript.isEntry(itemView))
        {
            AirTranscript.prepare(itemView, textView);
        }

        swipe_state = 0;
        swipe_state_done = 0;

        swipeLayout = (SwipeLayout) itemView.findViewById(R.id.msg_swipe_container);
        // An entry has no swipe container; swipe to reply runs through the list's ItemTouchHelper (#T3).
        if (swipeLayout == null)
        {
            return;
        }
        swipeLayout.setShowMode(SwipeLayout.ShowMode.PullOut);
        // KHANDAQ (#T3): swipe-to-reply for incoming group text now goes through the RecyclerView-level
        // ItemTouchHelper (reliable from the first open) like every other row type. Disable the old
        // per-ViewHolder daimajia swipe here so the two don't fight over the horizontal drag. The
        // listener below stays registered but never fires while swipe is disabled.
        swipeLayout.setSwipeEnabled(false);

        // KHANDAQ (#31 leak): attach the swipe listener ONCE per ViewHolder here instead of on every
        // bindMessageList — daimajia addSwipeListener() appends without dedup, so re-adding per bind
        // accumulated a listener each rebind. The body only reads instance fields (message_ is refreshed
        // on each bind), so a single registration is correct.
        swipeLayout.addSwipeListener(new SwipeLayout.SwipeListener()
        {
            @Override
            public void onClose(SwipeLayout layout)
            {
                // when the SurfaceView totally cover the BottomView.
                // Log.i(TAG, "onClose: state=");
            }

            @Override
            public void onUpdate(SwipeLayout layout, int leftOffset, int topOffset)
            {
                // you are swiping.
                // Log.i(TAG, "onUpdate: " + leftOffset + " " + topOffset);
                if (leftOffset > 60)
                {
                    swipeLayout.close(true);
                    // Log.i(TAG, "onUpdate: --> close");
                    if (swipe_state == 0)
                    {
                        swipe_state = 1;
                    }
                }
                else if (leftOffset == 0)
                {
                    if (swipe_state == 1)
                    {
                        swipe_state = 0;
                        Log.i(TAG, "onUpdate: --> QUOTE");
                        ChatReplyPreviewController.startReplyToGroupMessage(context, message_);
                    }
                }
            }

            @Override
            public void onStartOpen(SwipeLayout layout)
            {
                // Log.i(TAG, "onStartOpen");
            }

            @Override
            public void onOpen(SwipeLayout layout)
            {
                // when the BottomView totally show.
                // Log.i(TAG, "onOpen");
                swipeLayout.close(true);
            }

            @Override
            public void onStartClose(SwipeLayout layout)
            {
                // Log.i(TAG, "onStartClose");
            }

            @Override
            public void onHandRelease(SwipeLayout layout, float xvel, float yvel)
            {
                // when user's hand released.
                // Log.i(TAG, "onHandRelease");
                swipeLayout.close(true);
            }
        });
    }

    public void bindMessageList(GroupMessage m)
    {
        // KHANDAQ (#192): reaction chips under the bubble; KHANDAQ (parity GRP-09): not those of members hidden here
        final GroupMessage m_react = m;
        // KHANDAQ (inbox #172): with the group's id, for the faces on a chip and who reacted on a long press.
        ChatReactionsUiHelper.bind_reactions_row(itemView, GroupHiddenMembers.shownReactions(m_react),
                m_react.group_identifier, emoji -> HelperMessageReaction.toggleOwnGroupReaction(m_react, emoji));
        // KHANDAQ (MSG-45): a double tap on the message puts the double-tap reaction, as its bar would.
        AirQuickReaction.attachGroup(itemView, m_react);

        message_ = m;

        if (!GroupMessageLayoutHelper.isRenderableMessage(context, m))
        {
            GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container,
                    GroupMessageLayoutHelper.hiddenRowLayout());
            return;
        }

        // KHANDAQ (01.12.2026, #102): as in a conversation with one person, a bubble; the member's tile stands
        // beside the last one of their run (tester 21.11, 8255), not the old avatar.
        if (AirTranscript.isEntry(itemView))
        {
            bindEntry(m);
            return;
        }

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

        // KHANDAQ (GRP-16): an event of a topic taken is a service line too (GroupMessageLayoutHelper.isServiceLine).
        is_system_message = TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(message__tox_peerpubkey) || m.forum_topic_taken;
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

        try
        {
            // KHANDAQ (docs/NAMES.md §5, §9): the member's name by key now, else the one the entry kept, both cleaned;
            // neither: the key's label ("Member #A1B2C3").
            String peer_name = HelperGroup.group_entry_author_name(m.group_identifier, message__tox_peerpubkey,
                                                                   message__tox_peername);
            if (peer_name == null)
            {
                peer_name = HelperFriend.member_fallback_label(message__tox_peerpubkey);
            }

            layout_peer_name_container.setVisibility(View.GONE);
            // What TalkBack says of the line, set again below for a row that names nobody (GRP-29).
            peer_name_text.setContentDescription(null);
            try
            {
                if (message__tox_peerpubkey.compareTo("-1") == 0)
                {
                    peer_name_text.setText("-system-");
                }
                else if (should_hide_claimed_author(is_system_message, m))
                {
                    // KHANDAQ (re-review 2026-08-22, KQ-03): relayed history naming an author whose
                    // signing key has gone stale, handed to us by somebody else. The row is kept
                    // because discarding it would lose real history when a peer loses its key — but
                    // the name is not ours to assert, so it is not shown. The "sender not verified"
                    // marker still applies, and the row still cannot raise a notification.
                    // KHANDAQ (owner, D3 of 22.12.2026; GRP-29): the line of the redesign's bubble.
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

        final String displayText = GroupMessageLayoutHelper.displayTextForMessage(context, m);
        final GroupMentionHelper.ParsedGroupText parsedGroup = GroupMentionHelper.parse(displayText);
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so.
        HelperReply.markDeletedTarget(parsedGroup.reply, m);
        ChatBubbleUiHelper.apply_peer_name_style(peer_name_text, message__tox_peerpubkey);
        ChatBubbleUiHelper.bind_bubble_time(ChatBubbleUiHelper.find_bubble_time(itemView), date_time,
                HelperGeneric.format_group_message_time(m, false), false, m.edited);

        // KHANDAQ (#T2): render a "khandaq-location:LAT,LON" group message as a map bubble (parity with 1:1).
        final boolean locationBound = HelperLocationMessage.bind(itemView, textView, parsedGroup.bodyText, true);
        if (!locationBound)
        {
            GroupMessageBubbleTextHelper.bind(textView, parsedGroup, m.group_identifier, context,
                    group_search_messages_text);
        }
        ChatBubbleUiHelper.bind_reply_quote(textView_container, parsedGroup.reply,
                meta -> HelperReply.scrollToReplyTargetInGroupChat(meta));

        img_corner.setVisibility(View.GONE);
        ChatBubbleUiHelper.hide_delivery_indicator(imageView);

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

        // --------- peer name / avatar grouping (Telegram-style) ---------

        final int my_position = this.getAdapterPosition();
        if (MainActivity.group_message_list_fragment != null
                && MainActivity.group_message_list_fragment.adapter != null)
        {
            ChatDateSeparatorHelper.bindInlineDateHeader(itemView, my_position,
                    MainActivity.group_message_list_fragment.adapter);
        }

        final GroupMessageLayoutHelper.RowLayout rowLayout =
                GroupMessageLayoutHelper.layoutFor(m, my_position, context);
        GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container, rowLayout);
        GroupMessageLayoutHelper.applyTopMargin(itemView, rowLayout);
        if (!is_system_message)
        {
            if (rowLayout.showPeerName)
            {
                peer_name_text.setVisibility(View.VISIBLE);
                if (!PREF__compact_chatlist)
                {
                    layout_peer_name_container.setVisibility(View.VISIBLE);
                }
            }
            else
            {
                layout_peer_name_container.setVisibility(View.GONE);
                peer_name_text.setVisibility(View.GONE);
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
            ChatBubbleUiHelper.hide_delivery_indicator(imageView);
            ChatBubbleUiHelper.bind_text_message_bubble(textView_container, textView, false,
                    parsedGroup.bodyText, PREF__global_font_size, parsedGroup.reply != null, false);
        }

        // KHANDAQ (audit2 #1, step 2 of DESIGN-ngc-signed-history-sync.md): a message relayed to us by
        // history sync carries an author nobody signed for — the transport authenticates the SYNCING
        // peer, not the claimed original sender. Until the signature lands (that needs a protocol
        // version), the least we owe the user is to stop rendering such a row identically to a live,
        // toxcore-authenticated one. This does not remove the forgery, it removes the deception.
        //
        // Placed last on purpose: hide_delivery_indicator(imageView) is called on three separate
        // branches above, so anything set earlier would be wiped. The old Tox conference holder has
        // used this same m_icon slot for a synced/direct dot for years — this is that affordance,
        // brought to NGC groups, where the incoming path leaves the slot unused.
        mark_unverified_sender(is_system_message, m);
    }

    /**
     * KHANDAQ (redesign, stage 3b): this row as a bubble of the conversation (AirTranscript.bindGroupText).
     * The text keeps its mentions, links, location and quote. The author is named in full, in the tone of
     * their key, with the founder's or a moderator's role; relayed history naming an author whose signing
     * key went stale reads "Author not confirmed" instead of the name (KQ-03). KHANDAQ (owner, 28.11.2026):
     * relayed history without a signature reads as every other entry of its member, with no "sender not
     * verified" line and with the member's own tile; it still never notifies.
     */
    private void bindEntry(final GroupMessage m)
    {
        String peerName = m.tox_group_peername;
        String peerPubkey = m.tox_group_peer_pubkey;
        final name_test_pk corrected = correct_pubkey(m);
        if (corrected.changed)
        {
            peerName = corrected.tox_peername;
            peerPubkey = corrected.tox_peerpubkey;
        }
        // KHANDAQ (GRP-16): an event of a topic taken is a service line too (GroupMessageLayoutHelper.isServiceLine).
        is_system_message = TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(peerPubkey) || m.forum_topic_taken;

        final int position = this.getAdapterPosition();
        final GroupMessageLayoutHelper.RowLayout rowLayout = GroupMessageLayoutHelper.layoutFor(m, position, context);
        GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container, rowLayout);
        if (rowLayout.hideEntireRow)
        {
            return;
        }
        if (MainActivity.group_message_list_fragment != null
            && MainActivity.group_message_list_fragment.adapter != null)
        {
            ChatDateSeparatorHelper.bindInlineDateHeader(itemView, position,
                                                         MainActivity.group_message_list_fragment.adapter);
        }

        is_selected = !selected_group_messages.isEmpty() && selected_group_messages.contains(m.id);
        layout_message_container.setOnClickListener(onclick_listener);
        layout_message_container.setOnLongClickListener(onlongclick_listener);
        textView.setOnLongClickListener(view -> {
            layout_message_container.performLongClick();
            return true;
        });

        // KHANDAQ (0.2.58): the name over the entry opens the member's profile, as the old bubble's name did, and
        // so does the member's tile beside the last entry of the run (tester 21.11, 8255).
        final String authorKey = peerPubkey;
        final View.OnClickListener openAuthor = should_open_author_profile(is_system_message, m, authorKey) ? v -> {
            if (!is_selected)
            {
                GroupMessageListActivity.open_group_peer_info_activity(v.getContext(), authorKey,
                                                                       m.group_identifier);
            }
        } : null;

        final AirTranscript.GroupEntry entry = new AirTranscript.GroupEntry();
        entry.system = is_system_message;
        AirTranscript.AuthorTile tile = null;
        if (!is_system_message)
        {
            String tileName = null;
            int tileTone = 0;
            if (should_hide_claimed_author(false, m))
            {
                // KHANDAQ (owner, D3 of 22.12.2026; GRP-29): the author it claims with a question mark and the member
                // that relayed it, in the meta of the bubble; TalkBack hears it in words.
                final GroupRelayedRowLine relayed = GroupRelayedRowLine.ofRow(context, m, peerPubkey);
                entry.author = relayed.line;
                entry.authorSpoken = relayed.spoken;
                entry.authorColor = AirUi.color(context, R.color.kq_bubble_other_meta);
            }
            else
            {
                tileName = entryAuthorName(m, peerName, peerPubkey);
                final String name = tileName != null ? tileName : context.getString(R.string.air_group_author_unknown);
                final int role = entryAuthorRole(m, peerPubkey);
                // KHANDAQ (redesign v2, W1): the name alone over the bubble, as the kit's; TalkBack still hears the
                // founder's or a moderator's role with it.
                entry.author = name;
                entry.authorSpoken = (role == AirGroupModel.ROLE_FOUNDER || role == AirGroupModel.ROLE_MODERATOR)
                                     ? context.getString(R.string.air_group_author_role_format,
                                                         NameRules.isolate(name), AirGroupPanel.roleName(context, role))
                                     : null;
                final boolean keyless = (peerPubkey == null) || peerPubkey.isEmpty();
                tileTone = AirModel.Tone.index(keyless ? name : peerPubkey);
                // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): in its tone, or the ink with Colored names off.
                entry.authorColor = AirTranscript.nameColor(context, true, false, AirUi.toneColor(context, tileTone),
                                                            AirBubbleFill.OTHER);
            }
            if (m.private_message == 1)
            {
                entry.privateNote = context.getString(R.string.air_group_private_note_to_you);
            }
            tile = new AirTranscript.AuthorTile(m.id, should_show_plain_author_tile(m, tileName != null), tileName,
                                                tileTone, openAuthor, peerPubkey);
        }

        // KHANDAQ (owner, 30.11.2026; audit A-1): a service line is never read as a message, whatever a member's name
        // in it looks like: no quote, mention, link or place in it (NAMES.md 6).
        final GroupSystemLine.Rendered systemLine =
                is_system_message ? GroupMessageLayoutHelper.systemLineForDisplay(context, m) : null;
        final String displayText = systemLine != null ? systemLine.text
                                                      : GroupMessageLayoutHelper.displayTextForMessage(context, m);
        final GroupMentionHelper.ParsedGroupText parsedGroup =
                systemLine != null ? wordsOnly(displayText) : GroupMentionHelper.parse(displayText);
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so.
        HelperReply.markDeletedTarget(parsedGroup.reply, m);
        entry.mentionsYou = !is_system_message && mentionsSelf(parsedGroup, m);
        AirTranscript.beforeGroupText(textView, m, parsedGroup, is_system_message, entry.mentionsYou);
        final boolean locationBound =
                systemLine == null && HelperLocationMessage.bind(itemView, textView, parsedGroup.bodyText, true);
        if (systemLine != null)
        {
            HelperLocationMessage.hide(itemView);
            // A member the line names opens as the author of an entry does, by the key the line was written with; a
            // line stored before, and our own name, stay words.
            final AirSystemLine.MemberTap openMember = (from, key) -> {
                if (!is_selected)
                {
                    GroupMessageListActivity.open_group_peer_info_activity(from.getContext(), key,
                                                                           m.group_identifier);
                }
            };
            AirSystemLine.bind(textView, systemLine, selfKeyOf(m.group_identifier), AirSystemLine.style(context),
                               openMember, null);
        }
        else
        {
            AirSystemLine.clear(textView);
            textView.setCustomRegex(TOXURL_PATTERN);
            if (!locationBound)
            {
                GroupMessageBubbleTextHelper.bind(textView, parsedGroup, m.group_identifier, context,
                                                  group_search_messages_text);
            }
        }
        final View quoteHolder = itemView.findViewById(R.id.text_block_group);
        if (quoteHolder != null)
        {
            ChatBubbleUiHelper.bind_reply_quote(quoteHolder, parsedGroup.reply,
                                                meta -> HelperReply.scrollToReplyTargetInGroupChat(meta));
        }
        AirTranscript.bindGroupText(itemView, m, parsedGroup, locationBound, entry);

        // The listener the bubble path sets stays on its views, which an entry never shows.
        AirTranscript.bindAuthorTap(entry_author, layout_message_container, openAuthor);
        AirTranscript.bindAuthorTile(entry_tile, layout_message_container, m, tile);
    }

    /**
     * The member's name as the group knows it now, else the one frozen on the message, else the label of their key;
     * null when there is neither a name nor a key (the entry says "A member" and has the plain tile).
     */
    private String entryAuthorName(final GroupMessage m, final String frozenName, final String peerPubkey)
    {
        // KHANDAQ (docs/NAMES.md §5, §9): by key now, else the name the entry kept, both cleaned. KHANDAQ (02.12.2026,
        // inbox #115): a member without a name is named and drawn by their key, as the chat list, the notification
        // and the entries of their files name them.
        return HelperGroup.group_entry_author_label(
                HelperGroup.group_entry_author_name(m.group_identifier, peerPubkey, frozenName), peerPubkey);
    }

    /** The member's role from toxcore while they are in the peer list, else the one stored on the message. */
    private static int entryAuthorRole(final GroupMessage m, final String peerPubkey)
    {
        try
        {
            final long groupNum = tox_group_by_groupid__wrapper(m.group_identifier);
            if ((groupNum >= 0) && (peerPubkey != null))
            {
                final long peerId = MainActivity.tox_group_peer_by_public_key(groupNum, peerPubkey);
                if (peerId >= 0)
                {
                    final int role = MainActivity.tox_group_peer_get_role(groupNum, peerId);
                    if (AirGroupModel.isKnownRole(role))
                    {
                        return role;
                    }
                }
            }
        }
        catch (Throwable ignored)
        {
            // Not in the peer list now: the stored role below.
        }
        return AirGroupModel.isKnownRole(m.tox_group_peer_role) ? m.tox_group_peer_role : -1;
    }

    /**
     * Whether a message names you: by your key in this group, or by one you had there before a rejoin (parity
     * GRP-08), or, from an older client that sends no key, by the handle of your name in the text. The last
     * check reads the member list, so it runs only for a text with an "@" in it.
     */
    private static boolean mentionsSelf(final GroupMentionHelper.ParsedGroupText parsed, final GroupMessage m)
    {
        if ((parsed == null) || (m.group_identifier == null))
        {
            return false;
        }
        // No key for this group now: only the handle check below.
        final String selfKey = selfKeyOf(m.group_identifier);
        for (final GroupMentionHelper.MentionEntry mention : parsed.mentions)
        {
            if ((mention != null) && (mention.pubkey != null) && (selfKey != null)
                && mention.pubkey.equalsIgnoreCase(selfKey))
            {
                // KHANDAQ (docs/NAMES.md §4): only an entry whose handle is ours as we derive it.
                if (GroupMentionHelper.blockNamesKey(parsed, m.group_identifier, selfKey))
                {
                    return true;
                }
                break;
            }
        }
        // KHANDAQ (parity GRP-08): a key we had in the group before a rejoin names us by itself, with or without "@".
        if (GroupMentionHelper.listsPreviousOwnKey(parsed.mentions, m.group_identifier, selfKey))
        {
            return true;
        }
        return (parsed.bodyText != null) && (parsed.bodyText.indexOf('@') >= 0)
               && GroupMentionHelper.isSelfMentioned(m.text, m.group_identifier);
    }

    /** A text taken as its words only: no quote, mentions or anything else a message may carry. */
    private static GroupMentionHelper.ParsedGroupText wordsOnly(final String text)
    {
        final GroupMentionHelper.ParsedGroupText words = new GroupMentionHelper.ParsedGroupText();
        words.bodyText = text == null ? "" : text;
        return words;
    }

    /** Our own key in the group (a debug build's stand-in's too); null when the group gives none now. */
    static String selfKeyOf(final String group_identifier)
    {
        if (group_identifier == null)
        {
            return null;
        }
        try
        {
            final AirLiveOverride.Source standIn = AirLiveOverride.group(group_identifier);
            return standIn != null ? standIn.groupSelfPublicKey(group_identifier)
                                   : MainActivity.tox_group_self_get_public_key(
                                           tox_group_by_groupid__wrapper(group_identifier));
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    /**
     * Whether a row must carry the "sender not verified" marker — pure, so it can be unit tested.
     *
     * The positive case is awkward to see on a device: it needs an incoming row that arrived via
     * history sync, which needs a second live group peer. Extracting the decision means the rule
     * itself is covered automatically even when the visual case is not reproducible.
     *
     * @param is_system_message system rows have no claimed author to be unverified about
     */
    static boolean should_mark_unverified_sender(final boolean is_system_message, final GroupMessage m)
    {
        return should_mark_unverified_sender(is_system_message, m, false);
    }

    /**
     * KHANDAQ (audit #2 finding 1, step 3): the same rule, with the one thing that can now clear
     * the marker — a signature.
     *
     * @param author_signature_verified the author's own history-signing key verified a signature
     *                                  over this exact row (see NgcSignedHistory). That is the only
     *                                  evidence that ever makes a relayed row trustworthy: the
     *                                  transport authenticates the peer who RELAYED it, never the
     *                                  author it names.
     */
    static boolean should_mark_unverified_sender(final boolean is_system_message, final GroupMessage m,
                                                 final boolean author_signature_verified)
    {
        return !is_system_message && m != null && m.was_synced && !author_signature_verified;
    }

    /**
     * KHANDAQ (re-review 2026-08-22, KQ-03) — whether this row must NOT display the author it names.
     *
     * <p>The marker above says "sender not verified" beside the author's name. The re-review's point
     * is that this is not enough for one specific case: when an author has been absent long enough
     * for their signing key to go stale, another member can relay a record naming them, and a small
     * marker next to a familiar name is easy to overlook. {@code NgcHistoryDowngradePolicy} decides
     * that at insert time and records it on the row, so the list does not have to re-derive it while
     * scrolling — the decision needs the HSK directory and the verdict store, neither of which
     * belongs in a bind path.
     *
     * <p>System messages are excluded for the same reason as the marker: they name no author.
     */
    static boolean should_hide_claimed_author(final boolean is_system_message, final GroupMessage m)
    {
        return !is_system_message && m != null
               && m.TRIFA_SYNC_TYPE
                  == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
    }

    /**
     * KHANDAQ (0.2.58): whether a tap on the author named over this row opens the member's profile. Pure,
     * so it can be unit tested; the file holder asks it too.
     *
     * <p>Only another member's message named by their key in the group: never our own, never a service
     * line, never a name with no member behind it (the IRC bridge's nicks get a made-up key that is not a
     * key), and never relayed history whose author could not be confirmed (KQ-03): that row does not name
     * the author it claims, so it does not lead to them either.
     *
     * @param author_pubkey the key the row is shown under, after the IRC bridge's correction
     */
    static boolean should_open_author_profile(final boolean is_system_message, final GroupMessage m,
                                              final String author_pubkey)
    {
        return !is_system_message && m != null && m.direction == 0
               && !should_hide_claimed_author(false, m)
               && HelperGroup.is_valid_group_peer_pubkey(author_pubkey);
    }

    /**
     * KHANDAQ (tester 21.11, 8255): whether the tile beside another member's entry is the plain one, with neither
     * initials nor a tone and no tap, instead of the member's own. Pure, so it can be unit tested; the file holder
     * asks it too.
     *
     * <p>The plain tile stands for no member: the group could not confirm the author the entry names (KQ-03), or it
     * names nobody. A member's tile beside such an entry would vouch for an author the entry itself does not.
     * KHANDAQ (owner, 28.11.2026): history brought without a signature (every row of a client that does not sign,
     * every file record) is drawn as the member's other entries, with their tile, as it is with their name.
     *
     * @param author_named the entry names its author: a name the group or the message knows, or the label of the
     *                     member's key (inbox #115)
     */
    static boolean should_show_plain_author_tile(final GroupMessage m, final boolean author_named)
    {
        return m == null || !author_named || should_hide_claimed_author(false, m);
    }

    /**
     * Shows the "relayed history, sender not verified" marker on the message's status slot.
     *
     * Deliberately fail-safe: any problem here must leave the bubble exactly as it was rather than
     * break a chat row, so it never throws. System messages are excluded — they have no claimed
     * author to be unverified about.
     */
    private void mark_unverified_sender(final boolean is_system_message, final GroupMessage m)
    {
        try
        {
            if (imageView == null)
            {
                return;
            }
            if (!should_mark_unverified_sender(is_system_message, m,
                                               NgcSignedHistory.isAuthorVerified(m)))
            {
                return;
            }
            imageView.setImageResource(R.drawable.circle_orange);
            // Also the hook the UI test and accessibility read; the icon alone says nothing to either.
            imageView.setContentDescription(context.getString(R.string.group_msg_sender_unverified));
            imageView.setVisibility(View.VISIBLE);
        }
        catch (Exception e)
        {
            // never let a decoration take a chat row down
        }
    }

    @Override
    public void onClick(View v)
    {
        // Log.i(TAG, "onClick");
    }

    @Override
    public boolean onLongClick(final View v)
    {
        // Log.i(TAG, "onLongClick");
        return true;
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
