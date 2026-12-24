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
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.luseen.autolinklibrary.AutoLinkMode;
import com.luseen.autolinklibrary.AutoLinkOnClickListener;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.mikepenz.fontawesome_typeface_library.FontAwesome;
import com.mikepenz.iconics.IconicsDrawable;
import com.zoffcc.applications.sorm.GroupMessage;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.GroupMessageListFragment.group_search_messages_text;
import static com.zoffcc.applications.trifa.HelperFriend.add_friend_real;
import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;
import static com.zoffcc.applications.trifa.HelperGeneric.long_date_time_format;
import static com.zoffcc.applications.trifa.HelperFriend.resolve_name_for_pubkey;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_name__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.PREF__global_font_size;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGES_TIMEDELTA_NO_TIMESTAMP_MS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_ONLY_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_TEXT_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOXURL_PATTERN;

public class GroupMessageListHolder_text_outgoing_read extends RecyclerView.ViewHolder implements View.OnClickListener, View.OnLongClickListener
{
    private static final String TAG = "trifa.MessageListHolder";

    private GroupMessage message_;
    private Context context;

    EmojiTextViewLinks textView;
    ImageView imageView;
    de.hdodenhof.circleimageview.CircleImageView img_avatar;
    TextView date_time;
    ImageView img_corner;
    LinearLayout text_block_group;
    ViewGroup layout_message_container;
    boolean is_selected = false;

    public GroupMessageListHolder_text_outgoing_read(View itemView, Context c)
    {
        super(itemView);

        // Log.i(TAG, "MessageListHolder");

        this.context = c;

        textView = (EmojiTextViewLinks) itemView.findViewById(R.id.m_text);
        imageView = (ImageView) itemView.findViewById(R.id.m_icon);
        img_avatar = (de.hdodenhof.circleimageview.CircleImageView) itemView.findViewById(R.id.img_avatar);
        date_time = (TextView) itemView.findViewById(R.id.date_time);
        img_corner = (ImageView) itemView.findViewById(R.id.img_corner);
        text_block_group = (LinearLayout) itemView.findViewById(R.id.text_block_group);
        layout_message_container = (ViewGroup) itemView.findViewById(R.id.layout_message_container);

        // KHANDAQ (redesign, stage 3b): the group conversation's text rows are entries of the transcript.
        if (AirTranscript.isEntry(itemView))
        {
            AirTranscript.prepare(itemView, textView);
        }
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

        // KHANDAQ (01.12.2026, #102): as in a conversation with one person, a bubble with our mark.
        if (AirTranscript.isEntry(itemView))
        {
            bindEntry(m);
            return;
        }

        String message__text = m.text;

        if (m.private_message == 1)
        {
            try
            {
                if ((m.sent_privately_to_tox_group_peer_pubkey == null) ||
                    (m.sent_privately_to_tox_group_peer_pubkey.length() < 10))
                {
                    message__text = "Private Message to " + "*unknown*" + ":\n" + m.text;
                }
                else
                {
                    String display_peer_name = "*unknown*";

                    try
                    {
                        String peer_name_pubkey_part = m.sent_privately_to_tox_group_peer_pubkey.substring(
                                (m.sent_privately_to_tox_group_peer_pubkey.length() - 6),
                                m.sent_privately_to_tox_group_peer_pubkey.length());


                        String peer_name_name_part = resolve_name_for_pubkey(
                                m.sent_privately_to_tox_group_peer_pubkey,
                                tox_group_peer_get_name__wrapper(m.group_identifier,
                                                                 m.sent_privately_to_tox_group_peer_pubkey));

                        if (peer_name_name_part == null)
                        {
                            peer_name_name_part = display_peer_name;
                        }
                        else
                        {
                            if (peer_name_name_part.equals("-1"))
                            {
                                peer_name_name_part = display_peer_name;
                            }
                        }

                        display_peer_name = NameRules.isolate(peer_name_name_part) + " / " + peer_name_pubkey_part;
                    }
                    catch (Exception e)
                    {
                        e.printStackTrace();
                    }

                    message__text = "Private Message to " + display_peer_name + ":\n" + m.text;
                }
            }
            catch (Exception e)
            {
                message__text = "Private Message to " + "*unknown*" + ":\n" + m.text;
            }
        }

        textView.setTextSize(TypedValue.COMPLEX_UNIT_SP, MESSAGE_TEXT_SIZE[PREF__global_font_size]);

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

        // textView.setText("#" + m.id + ":" + message__text);
        textView.setCustomRegex(TOXURL_PATTERN);

        final GroupMentionHelper.ParsedGroupText parsedGroup = GroupMentionHelper.parse(message__text);
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so.
        HelperReply.markDeletedTarget(parsedGroup.reply, m);
        // KHANDAQ (#T2): render a "khandaq-location:LAT,LON" group message as a map bubble.
        final boolean locationBound = HelperLocationMessage.bind(itemView, textView, parsedGroup.bodyText, true);
        if (!locationBound)
        {
            GroupMessageBubbleTextHelper.bind(textView, parsedGroup, m.group_identifier, context,
                    group_search_messages_text);
        }

        HelperGeneric.fill_own_avatar_icon(context, img_avatar);
        img_avatar.setVisibility(View.GONE);

        final int layoutPosition = this.getAdapterPosition();
        if (MainActivity.group_message_list_fragment != null
                && MainActivity.group_message_list_fragment.adapter != null)
        {
            ChatDateSeparatorHelper.bindInlineDateHeader(itemView, layoutPosition,
                    MainActivity.group_message_list_fragment.adapter);
        }

        final GroupMessageLayoutHelper.RowLayout rowLayout =
                GroupMessageLayoutHelper.layoutFor(m, layoutPosition, context);
        GroupMessageLayoutHelper.applyRowVisibility(itemView, layout_message_container, rowLayout);
        GroupMessageLayoutHelper.applyTopMargin(itemView, rowLayout);
        img_avatar.setVisibility(View.GONE);

        ChatBubbleUiHelper.bind_text_message_bubble(text_block_group, textView, true, parsedGroup.bodyText,
                PREF__global_font_size, parsedGroup.reply != null, false);
        ChatBubbleUiHelper.bind_bubble_time(ChatBubbleUiHelper.find_bubble_time(itemView), date_time,
                HelperGeneric.format_group_message_time(m, true), true, m.edited);
        ChatBubbleUiHelper.bind_outgoing_delivery_status(imageView, m);
        ChatBubbleUiHelper.bind_reply_quote(text_block_group, parsedGroup.reply,
                meta -> HelperReply.scrollToReplyTargetInGroupChat(meta));

        HelperGeneric.set_avatar_img_height_in_chat(img_avatar);
    }

    /**
     * KHANDAQ (redesign, stage 3b): this row as a bubble of the conversation (AirTranscript.bindGroupText): the
     * line naming the member a private message went to, and our mark: the transit mark while the group is not
     * connected, a clock while it leaves, one check sent, two confirmed. "You" is spoken, and drawn nowhere.
     */
    private void bindEntry(final GroupMessage m)
    {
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

        textView.setCustomRegex(TOXURL_PATTERN);
        final GroupMentionHelper.ParsedGroupText parsedGroup = GroupMentionHelper.parse(m.text);
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so.
        HelperReply.markDeletedTarget(parsedGroup.reply, m);
        AirTranscript.beforeGroupText(textView, m, parsedGroup, false, false);
        final boolean locationBound = HelperLocationMessage.bind(itemView, textView, parsedGroup.bodyText, true);
        if (!locationBound)
        {
            GroupMessageBubbleTextHelper.bind(textView, parsedGroup, m.group_identifier, context,
                                              group_search_messages_text);
        }
        if (text_block_group != null)
        {
            ChatBubbleUiHelper.bind_reply_quote(text_block_group, parsedGroup.reply,
                                                meta -> HelperReply.scrollToReplyTargetInGroupChat(meta));
        }

        final AirTranscript.GroupEntry entry = new AirTranscript.GroupEntry();
        entry.author = context.getString(R.string.air_you);
        if (m.private_message == 1)
        {
            entry.privateNote = context.getString(R.string.air_group_private_note_to_format, NameRules.isolate(privateRecipientName(m)));
        }
        final boolean leaving = MessageStatusHelper.resolveGroupOutgoing(m) == MessageStatusHelper.OutgoingStatus.SENDING;
        entry.status = AirTranscript.groupStatus(m, !leaving || groupTakesMessageNow(m.group_identifier));
        AirTranscript.bindGroupText(itemView, m, parsedGroup, locationBound, entry);
    }

    /**
     * The member a private message of ours went to, by the name the group knows, else by the label of their key
     * (KHANDAQ 02.12.2026, inbox #115), else "A member".
     */
    private String privateRecipientName(final GroupMessage m)
    {
        final String key = m.sent_privately_to_tox_group_peer_pubkey;
        String name = null;
        if ((key != null) && (key.length() >= 10))
        {
            try
            {
                name = resolve_name_for_pubkey(key, tox_group_peer_get_name__wrapper(m.group_identifier, key));
            }
            catch (Exception ignored)
            {
                // No name for that key now.
            }
        }
        final String shown = HelperGroup.group_entry_author_label(
                (name != null) && !name.trim().isEmpty() && !"-1".equals(name) ? name : null, key);
        return shown != null ? shown : context.getString(R.string.air_group_author_unknown);
    }

    /**
     * Whether our waiting message leaves now (a clock) or waits for the group (the transit mark). KHANDAQ (0.2.56): a
     * group connected with nobody else in it keeps the message until a member joins
     * (HelperGroup.is_group_text_send_ready), so it is waiting, not on its way. KHANDAQ (UX-1, 02.12.2026): and so
     * does our own node while it is not online (HelperGroup.own_node_online_now), with the group still counted
     * connected.
     */
    private static boolean groupTakesMessageNow(final String groupId)
    {
        try
        {
            final long groupNum = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            return (groupNum >= 0) && HelperGroup.own_node_online_now()
                   && HelperGroup.is_group_text_send_ready(MainActivity.tox_group_is_connected(groupNum),
                                                           MainActivity.tox_group_peer_count(groupNum));
        }
        catch (Throwable ignored)
        {
            return false;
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

    private void showDialog_url(final Context c, final String title, final String url1)
    {
        String url2 = url1;

        // check to see if protocol is specified in URL, otherwise add "http://"
        if (!url2.contains("://"))
        {
            url2 = "https://" + url1;
        }
        final String url = url2;

        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(this.context);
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

        final AlertDialog alert = builder.create();
        alert.show();
    }

    private void showDialog_email(final Context c, final String title, final String email_addr)
    {
        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(this.context);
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

        final AlertDialog alert = builder.create();
        alert.show();
    }

    private void showDialog_tox(final Context c, final String title, final String toxid)
    {
        final AlertDialog.Builder builder = new ScreenshotGuard.DialogBuilder(this.context);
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
}
