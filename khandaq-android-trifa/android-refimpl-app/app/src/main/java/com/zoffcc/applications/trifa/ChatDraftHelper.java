package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.HelperGeneric.del_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.get_g_opts;
import static com.zoffcc.applications.trifa.HelperGeneric.normalize_chat_input_text;
import static com.zoffcc.applications.trifa.HelperGeneric.set_g_opts;

final class ChatDraftHelper
{
    private static final String DRAFT_KEY_FRIEND_PREFIX = "draft_f_";
    private static final String DRAFT_KEY_GROUP_PREFIX = "draft_g_";
    // KHANDAQ (inbox #99): the message the draft of a chat answers, kept beside its words.
    private static final String DRAFT_REPLY_KEY_FRIEND_PREFIX = "draft_reply_f_";
    private static final String DRAFT_REPLY_KEY_GROUP_PREFIX = "draft_reply_g_";

    private ChatDraftHelper()
    {
    }

    /**
     * KHANDAQ (inbox #99): the message the draft of a chat answers is kept with the draft and comes back with it.
     * Only the words were kept: a reply begun and left came back as bare text, and went out as a message of its own.
     * Null removes it: no reply is pending, or the one that was went out or was cancelled.
     */
    static void save_friend_reply(final String friend_pubkey, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        save_reply(reply_key_for_friend(friend_pubkey), reply);
    }

    static void save_group_reply(final String group_identifier, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        save_reply(reply_key_for_group(group_identifier), reply);
    }

    @Nullable
    static MessageReplyHelper.ReplyMeta load_friend_reply(final String friend_pubkey)
    {
        return load_reply(reply_key_for_friend(friend_pubkey));
    }

    @Nullable
    static MessageReplyHelper.ReplyMeta load_group_reply(final String group_identifier)
    {
        return load_reply(reply_key_for_group(group_identifier));
    }

    /**
     * KHANDAQ (inbox #99): a reply as the draft keeps it: every field the bar over the field and the reply header
     * read. Null for none, and for one with no words to quote, which the bar never holds.
     */
    @Nullable
    static String encode_reply(@Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if ((reply == null) || !has_quote(reply.previewText))
        {
            return null;
        }
        try
        {
            final JSONObject kept = new JSONObject();
            kept.put("id", reply.localMessageId);
            kept.put("tail", (reply.senderPubkeyTail == null) ? "" : reply.senderPubkeyTail);
            kept.put("ts", reply.sortTimestampMs);
            kept.put("name", (reply.senderName == null) ? "" : reply.senderName);
            kept.put("preview", reply.previewText);
            if (reply.localSenderName != null)
            {
                kept.put("self", reply.localSenderName);
            }
            return kept.toString();
        }
        catch (JSONException e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (inbox #99): the reply encode_reply kept; null for none, and for a value that is not one. One that a
     * version up to 0.2.98 kept with a word in place of a name names nobody (inbox #115): its tail may be of an author
     * nobody confirmed, and stays only in a reply to a message of ours.
     */
    @Nullable
    static MessageReplyHelper.ReplyMeta decode_reply(@Nullable final String kept)
    {
        if (TextUtils.isEmpty(kept))
        {
            return null;
        }
        try
        {
            final JSONObject value = new JSONObject(kept);
            final MessageReplyHelper.ReplyMeta reply = new MessageReplyHelper.ReplyMeta();
            reply.localMessageId = value.getLong("id");
            reply.senderPubkeyTail = value.getString("tail");
            reply.sortTimestampMs = value.getLong("ts");
            final String name = value.getString("name");
            reply.senderName = ReplyHeads.carried(name);
            reply.previewText = value.getString("preview");
            reply.localSenderName = value.has("self") ? value.getString("self") : null;
            if (ReplyHeads.isUnknownWord(name) && !ChatReplyPreviewController.barRepliesToSelf(reply))
            {
                reply.senderPubkeyTail = "";
            }
            return has_quote(reply.previewText) ? reply : null;
        }
        catch (JSONException e)
        {
            return null;
        }
    }

    static void save_friend_draft(final String friend_pubkey, final String text)
    {
        save_draft(draft_key_for_friend(friend_pubkey), text);
    }

    static void save_group_draft(final String group_identifier, final String text)
    {
        save_draft(draft_key_for_group(group_identifier), text);
    }

    static String load_friend_draft(final String friend_pubkey)
    {
        return load_draft(draft_key_for_friend(friend_pubkey));
    }

    static String load_group_draft(final String group_identifier)
    {
        return load_draft(draft_key_for_group(group_identifier));
    }

    static void clear_friend_draft(final String friend_pubkey)
    {
        del_g_opts(draft_key_for_friend(friend_pubkey));
        // KHANDAQ (inbox #99): and the message the draft answered.
        save_friend_reply(friend_pubkey, null);
    }

    static void clear_group_draft(final String group_identifier)
    {
        del_g_opts(draft_key_for_group(group_identifier));
        // KHANDAQ (inbox #99): and the message the draft answered.
        save_group_reply(group_identifier, null);
    }

    static boolean has_friend_draft(final String friend_pubkey)
    {
        return !TextUtils.isEmpty(load_friend_draft(friend_pubkey));
    }

    static boolean has_group_draft(final String group_identifier)
    {
        return !TextUtils.isEmpty(load_group_draft(group_identifier));
    }

    static String format_draft_preview(final Context context, final String draft_text)
    {
        String body = ChatListUiHelper.sanitize_preview_body(draft_text);
        body = ChatListUiHelper.truncate_preview(body);
        return context.getString(R.string.chat_list_preview_draft, body);
    }

    private static void save_draft(final String key, final String text)
    {
        if (TextUtils.isEmpty(key))
        {
            return;
        }

        final String normalized = normalize_chat_input_text(text);
        if (TextUtils.isEmpty(normalized))
        {
            del_g_opts(key);
        }
        else
        {
            set_g_opts(key, normalized);
        }
    }

    private static String load_draft(final String key)
    {
        if (TextUtils.isEmpty(key))
        {
            return null;
        }

        final String value = get_g_opts(key);
        if (TextUtils.isEmpty(value))
        {
            return null;
        }

        return value;
    }

    private static String draft_key_for_friend(final String friend_pubkey)
    {
        if (TextUtils.isEmpty(friend_pubkey))
        {
            return null;
        }

        return DRAFT_KEY_FRIEND_PREFIX + friend_pubkey.toUpperCase();
    }

    private static String draft_key_for_group(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return null;
        }

        return DRAFT_KEY_GROUP_PREFIX + group_identifier.toLowerCase();
    }

    private static void save_reply(final String key, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if (TextUtils.isEmpty(key))
        {
            return;
        }

        final String kept = encode_reply(reply);
        if (kept == null)
        {
            del_g_opts(key);
        }
        else
        {
            set_g_opts(key, kept);
        }
    }

    @Nullable
    private static MessageReplyHelper.ReplyMeta load_reply(final String key)
    {
        if (TextUtils.isEmpty(key))
        {
            return null;
        }

        return decode_reply(get_g_opts(key));
    }

    private static String reply_key_for_friend(final String friend_pubkey)
    {
        if (TextUtils.isEmpty(friend_pubkey))
        {
            return null;
        }

        return DRAFT_REPLY_KEY_FRIEND_PREFIX + friend_pubkey.toUpperCase();
    }

    private static String reply_key_for_group(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return null;
        }

        return DRAFT_REPLY_KEY_GROUP_PREFIX + group_identifier.toLowerCase();
    }

    /** A reply quotes words: the bar takes none without them (ChatReplyPreviewController.startReplyTo*). */
    private static boolean has_quote(@Nullable final String preview_text)
    {
        return (preview_text != null) && !preview_text.trim().isEmpty();
    }
}
