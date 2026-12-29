package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.vanniktech.emoji.EmojiEditText;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/** Reply preview bar above the chat input (Telegram-style). */
final class ChatReplyPreviewController
{
    // KHANDAQ (owner, 28.11): volatile, a voice note takes it on the recorder's thread (takeReplyForFile).
    @Nullable
    private static volatile MessageReplyHelper.ReplyMeta pendingReply;
    /** KHANDAQ (task 26): the row the bar quotes, when it is at hand: a circle shows its first picture. */
    @Nullable
    private static volatile Object quotedRow;

    // KHANDAQ (#9 message edit): the same bar doubles as the edit banner (mutually exclusive with
    // reply). While set, the send button SAVES the edit instead of sending a new message.
    @Nullable
    private static Message pendingEditDirect;
    @Nullable
    private static GroupMessage pendingEditGroup;
    /**
     * KHANDAQ (task 24): the text the open edit changes is the caption of a photo, a video, a file or an album, edited
     * from the menu of its picture. Saved empty, the caption goes for everyone (HelperMessageEdit.removeDirectCaption).
     */
    private static boolean pendingEditIsCaption;
    /**
     * KHANDAQ (redesign v2, registry C03 editPending, 19.12.2026): the open edit is of a message of the chat with one
     * person that still waits in the In transit tray (AirChatPanel): the plate has the clock and "In transit", and
     * Cancel sending under it, as on iOS (ChatReplyPreviewView.setEditInTransit).
     */
    private static boolean pendingEditInTransit;
    /**
     * KHANDAQ (19.12.2026, as iOS ChatMessageEditor): what the field held when the edit began, a draft or nothing; it
     * comes back when the edit ends, saved or not (clear, takeDraftBeforeEdit). An edit that cannot be saved leaves
     * its words in the field instead (messageGone, the outcomes of a Save), and a second edit keeps the first's draft.
     */
    @Nullable
    private static String draftBeforeEdit;

    @Nullable
    private static View bar;
    @Nullable
    private static TextView headerView;
    @Nullable
    private static TextView previewView;
    /** KHANDAQ (redesign v2, C03 reply and edit): what the field does, the reply glyph or the pencil of an edit. */
    @Nullable
    private static ImageView glyphView;
    @Nullable
    private static EmojiEditText inputField;
    /** KHANDAQ (redesign v2, registry C03 editPending): Cancel sending under the plate of an edit in transit. */
    @Nullable
    private static View cancelSendingView;
    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 4): the bar of the steps of a search holds the place of the field
     * (searchHoldsTheField). The bar of a reply or an edit begun stands over the field, out of the field's own view, and
     * stayed over the bar of the steps: it waits under the search now, out of sight, and comes back with the field once
     * the search closes; one begun while the search is open waits the same.
     */
    private static boolean searchHolds;
    /**
     * KHANDAQ (MSG-13, the owner's word of 15.12.2026, as Telegram): closes the search that holds the field, as its X
     * does; given by the chat with the hold (searchHoldsTheField), null while no search holds it. A reply or an edit
     * chosen under the search closes it (closeTheSearch): the field comes back at once with the bar, where it waited
     * out of sight before and the one who chose it saw nothing happen.
     */
    @Nullable
    private static Runnable closesTheSearch;

    private ChatReplyPreviewController()
    {
    }

    static void bind(final Activity activity, final EmojiEditText messageField)
    {
        inputField = messageField;
        bar = activity.findViewById(R.id.chat_reply_preview_bar);
        headerView = activity.findViewById(R.id.chat_reply_header);
        previewView = activity.findViewById(R.id.chat_reply_preview_text);
        glyphView = activity.findViewById(R.id.chat_reply_glyph);
        cancelSendingView = activity.findViewById(R.id.chat_reply_cancel_sending);
        final ImageButton cancel = activity.findViewById(R.id.chat_reply_cancel);
        if (cancel != null)
        {
            cancel.setOnClickListener(v -> clear());
        }
        applyTheme(activity);
        // A chat screen opens with no search of its own open.
        searchHolds = false;
        closesTheSearch = null;
        hideBar();
    }

    static void clear()
    {
        final boolean wasEdit = (pendingEditDirect != null) || (pendingEditGroup != null);
        final String draft = takeDraftBeforeEdit();
        pendingReply = null;
        pendingEditDirect = null;
        pendingEditGroup = null;
        pendingEditIsCaption = false;
        pendingEditInTransit = false;
        hideBar();
        // Cancelling an edit drops its words from the field. KHANDAQ (19.12.2026, as iOS): the draft the field held
        // when the edit began comes back.
        if (wasEdit && inputField != null)
        {
            putInField(draft);
        }
    }

    /**
     * KHANDAQ (19.12.2026): what the field held when the open edit began, given once, for the field after a Save; empty
     * when it held nothing or no edit kept one.
     */
    static String takeDraftBeforeEdit()
    {
        final String draft = draftBeforeEdit;
        draftBeforeEdit = null;
        return (draft == null) ? "" : draft;
    }

    /**
     * KHANDAQ (19.12.2026, as iOS): after a Save of an edit, or a caption saved empty, {@code field} (the chat's)
     * gets back the draft it held when the edit began, or nothing.
     */
    static void giveBackDraft(@Nullable final android.widget.EditText field)
    {
        putIn(field, takeDraftBeforeEdit());
    }

    /** {@code text} in the chat's field, the cursor at its end. */
    private static void putInField(final String text)
    {
        putIn(inputField, text);
    }

    private static void putIn(@Nullable final android.widget.EditText field, final String text)
    {
        if (field == null)
        {
            return;
        }
        field.clearComposingText();
        field.setText(text);
        try
        {
            field.setSelection(Math.min(text.length(), field.length()));
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): the message of this row went at its end. Over the chat
     * on the screen, a reply being written to it loses its bar and an edit of it ends; the field keeps the words either
     * way, as on iOS. A row of the other kind of chat (a person's, a group's) is another message. On the main thread.
     */
    static void messageGone(final boolean group, final long rowId)
    {
        if (inputField == null || showsGroupChat(inputField.getContext()) != group)
        {
            return;
        }
        boolean gone = false;
        final Message editedDirect = pendingEditDirect;
        final GroupMessage editedGroup = pendingEditGroup;
        if ((!group && editedDirect != null && editedDirect.id == rowId)
            || (group && editedGroup != null && editedGroup.id == rowId))
        {
            pendingEditDirect = null;
            pendingEditGroup = null;
            pendingEditIsCaption = false;
            pendingEditInTransit = false;
            // The field keeps the edit's words: the draft before it goes.
            draftBeforeEdit = null;
            gone = true;
        }
        final MessageReplyHelper.ReplyMeta reply = pendingReply;
        if (reply != null && !reply.legacyQuote && reply.localMessageId == rowId)
        {
            pendingReply = null;
            quotedRow = null;
            gone = true;
        }
        if (gone)
        {
            hideBar();
        }
    }

    /** Whether the field of the bar is the one of a group's chat. */
    static boolean showsGroupChat(@Nullable final Context context)
    {
        Context c = context;
        while (c instanceof ContextWrapper)
        {
            if (c instanceof GroupMessageListActivity)
            {
                return true;
            }
            if (c instanceof Activity)
            {
                return false;
            }
            c = ((ContextWrapper) c).getBaseContext();
        }
        return false;
    }

    // KHANDAQ (leak): these static View refs point into the chat Activity's view tree and were never
    // released — the destroyed Activity leaked. Call from the owning Activity's onDestroy. Guard on the
    // caller's own input field so that if a newer chat Activity already re-bound, we don't wipe its refs.
    static void unbind(@Nullable final EmojiEditText messageField)
    {
        if (messageField != null && inputField != messageField)
        {
            return;
        }
        pendingReply = null;
        pendingEditDirect = null;
        pendingEditGroup = null;
        pendingEditIsCaption = false;
        pendingEditInTransit = false;
        draftBeforeEdit = null;
        searchHolds = false;
        closesTheSearch = null;
        bar = null;
        headerView = null;
        previewView = null;
        glyphView = null;
        cancelSendingView = null;
        inputField = null;
    }

    // ---- KHANDAQ (#9 message edit) --------------------------------------------------------------

    static boolean isEditActive()
    {
        return (pendingEditDirect != null) || (pendingEditGroup != null);
    }

    /** KHANDAQ (task 24): the open edit is of a caption, which is saved empty too: the caption then goes. */
    static boolean isCaptionEditActive()
    {
        return pendingEditIsCaption && isEditActive();
    }

    @Nullable
    static Message consumeEditDirect()
    {
        final Message m = pendingEditDirect;
        pendingEditDirect = null;
        pendingEditGroup = null;
        pendingEditIsCaption = false;
        pendingEditInTransit = false;
        pendingReply = null;
        hideBar();
        return m;
    }

    @Nullable
    static GroupMessage consumeEditGroup()
    {
        final GroupMessage m = pendingEditGroup;
        pendingEditDirect = null;
        pendingEditGroup = null;
        pendingEditIsCaption = false;
        pendingEditInTransit = false;
        pendingReply = null;
        hideBar();
        return m;
    }

    /**
     * KHANDAQ (redesign v2, registry C03 editPending, 19.12.2026): the plate of the open edit of a text to a person
     * follows whether it still waits in the In transit tray (AirChatPanel.updateEditInTransit): the clock, "In
     * transit" and Cancel sending under it while it does; the pencil and "Editing" again once it left, and Save then
     * takes the way the rule gives it (HelperMessageEdit.saveDirectEdit). A plate of a reply, or none, stays as it is.
     */
    static void setEditInTransit(final boolean inTransit)
    {
        if (pendingEditDirect == null || inTransit == pendingEditInTransit)
        {
            return;
        }
        pendingEditInTransit = inTransit;
        if (bar != null && headerView != null)
        {
            showEditMode(bar.getContext());
        }
    }

    /** Whether the open edit is of a text still waiting in the In transit tray. */
    static boolean isEditInTransit()
    {
        return pendingEditInTransit && (pendingEditDirect != null);
    }

    /** The 1:1 text the open edit changes, left open. */
    @Nullable
    static Message peekEditDirect()
    {
        return pendingEditDirect;
    }

    /** The group text the open edit changes, left open. */
    @Nullable
    static GroupMessage peekEditGroup()
    {
        return pendingEditGroup;
    }

    /**
     * KHANDAQ (owner, 28.11): the whole text the open edit would save with these words, its reply header and mention
     * block kept; the words alone when no edit is open or its markup cannot be kept. The limit of a correction
     * counts this text.
     */
    static String editedText(final String newBody)
    {
        final String edited = (pendingEditDirect != null)
                              ? HelperMessageEdit.editedDirectText(pendingEditDirect, newBody)
                              : HelperMessageEdit.editedGroupText(pendingEditGroup, newBody);
        return (edited == null) ? newBody : edited;
    }

    static void startEditDirectMessage(final Context context, final Message message)
    {
        startEditDirectMessage(context, message, false);
    }

    /** KHANDAQ (task 24): {@code isCaption}, the text is the caption of a photo, a video, a file or an album. */
    static void startEditDirectMessage(final Context context, final Message message, final boolean isCaption)
    {
        if (message == null)
        {
            return;
        }
        keepDraftBeforeEdit();
        pendingReply = null;
        pendingEditGroup = null;
        pendingEditDirect = message;
        pendingEditIsCaption = isCaption;
        pendingEditInTransit = false;
        showEditBar(context, MessageReplyHelper.parse(message.text == null ? "" : message.text).bodyText);
    }

    /** What the field holds as an edit begins, unless an edit holds it already (its draft is the first's). */
    private static void keepDraftBeforeEdit()
    {
        if (!isEditActive())
        {
            draftBeforeEdit = (inputField == null) ? null : String.valueOf(inputField.getText());
        }
    }

    static void startEditGroupMessage(final Context context, final GroupMessage message)
    {
        startEditGroupMessage(context, message, false);
    }

    /** KHANDAQ (task 24): {@code isCaption}, the text is the caption of a photo, a video, a file or an album. */
    static void startEditGroupMessage(final Context context, final GroupMessage message, final boolean isCaption)
    {
        if (message == null)
        {
            return;
        }
        keepDraftBeforeEdit();
        pendingReply = null;
        pendingEditDirect = null;
        pendingEditGroup = message;
        pendingEditIsCaption = isCaption;
        pendingEditInTransit = false;
        // KHANDAQ (#T5): strip BOTH the reply header and the @mention block ([KQ|m|…][KQ/m]) so the edit
        // prefill shows only the visible text, never the raw wire markers.
        showEditBar(context, GroupMentionHelper.parse(message.text == null ? "" : message.text).bodyText);
    }

    private static void showEditBar(final Context context, final String oldBody)
    {
        final String body = (oldBody == null) ? "" : oldBody;
        if (bar != null && headerView != null && previewView != null)
        {
            applyTheme(context);
            showGlyph(R.drawable.kq_ic_pencil);
            headerView.setText(context.getString(R.string.chat_edit_header));
            // Not the words of a reply this bar showed before.
            headerView.setContentDescription(null);
            showEditMode(context);
            previewView.setText(MessageReplyHelper.previewForDisplay(context, body, 120));
            // An edit is chosen, never restored: under an open search it closes the search, the field back with it.
            closeTheSearch();
            bar.setVisibility(searchHolds ? View.GONE : View.VISIBLE);
        }
        if (inputField != null)
        {
            inputField.setText(body);
            try
            {
                inputField.setSelection(Math.min(body.length(), inputField.length()));
            }
            catch (Exception ignored)
            {
            }
            inputField.requestFocus();
        }
    }

    // ---- KHANDAQ (#9 message edit) --------------------------------------------------------------

    @Nullable
    static MessageReplyHelper.ReplyMeta peekPending()
    {
        return pendingReply;
    }

    /**
     * KHANDAQ (inbox #99): the reply pending over this chat screen's field, for the chat's draft. Null with none, while
     * an edit holds the bar, and when the bar serves another chat screen now: that reply is not this chat's.
     */
    @Nullable
    static MessageReplyHelper.ReplyMeta pendingReplyFor(@Nullable final EmojiEditText messageField)
    {
        if ((messageField == null) || (messageField != inputField) || isEditActive())
        {
            return null;
        }
        return pendingReply;
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the bar serves this chat screen's field, with no reply or edit begun over it: a draft
     * read after the screen drew may still bring its reply back (ChatDraftHelper.open_friend, open_group).
     */
    static boolean waitsEmptyFor(@Nullable final EmojiEditText messageField)
    {
        return (messageField != null) && (messageField == inputField) && (pendingReply == null) && !isEditActive();
    }

    /**
     * KHANDAQ (inbox #99): a chat screen opens with the reply its draft keeps, the bar over the field as the user left
     * it, so the draft's words go out as that reply again. With none, no reply is pending: one begun over another
     * chat's field never goes out with this chat's words. The field does not take the focus, as with the words.
     */
    static void restoreReply(final Context context, @Nullable final MessageReplyHelper.ReplyMeta meta)
    {
        pendingReply = null;
        if (meta != null)
        {
            quotedRow = null;
            show(context, meta, false);
        }
    }

    /**
     * KHANDAQ (owner, 28.11): a file sent with the reply bar open answers what the bar quotes. The first file of the
     * send takes the reply: the header a text reply carries, with an empty body (HelperFileReply), and the bar closes
     * as after a text reply, so the files after it and a caption go without it. Null when the bar holds no reply or
     * an edit is open. Any thread: the bar is closed on the main thread.
     */
    @Nullable
    static synchronized String takeReplyForFile()
    {
        final MessageReplyHelper.ReplyMeta meta = pendingReply;
        if ((meta == null) || isEditActive())
        {
            return null;
        }
        pendingReply = null;
        final Runnable close = () -> {
            // Not a reply begun since, nor an edit.
            if ((pendingReply == null) && !isEditActive())
            {
                hideBar();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            close.run();
        }
        else
        {
            new Handler(Looper.getMainLooper()).post(close);
        }
        return MessageReplyHelper.encode(meta, "");
    }

    static String composeOutgoingText(final String userText)
    {
        if (pendingReply == null)
        {
            return userText == null ? "" : userText;
        }
        final String encoded = MessageReplyHelper.encode(pendingReply, userText);
        clear();
        return encoded;
    }

    static void startReplyToMessage(final Context context, final Message message)
    {
        if (message == null)
        {
            return;
        }
        // KHANDAQ (task 25, decision 5): the quote and the name of ours go on the wire in the words every client reads.
        final Context wire = WireWords.context(context);
        final String previewText = previewTextForDirectMessage(wire, message);
        if (previewText == null || previewText.trim().isEmpty())
        {
            return;
        }
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = message.id;
        // KHANDAQ (inbox #198): the moment its bubble shows, when it was sent and never after it came.
        meta.sortTimestampMs = HelperReply.replyDate(message);
        // KHANDAQ (inbox #46): the tail names the message's author, as iOS and the desktop write it: us for our own
        // message. Every row of the chat carries the person's key, so a reply to our own message named the person,
        // and its quote named no message on the person's side.
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(
                message.direction == 1 ? MessageReplyHelper.ownPublicKey() : message.tox_friendpubkey);
        if (message.direction == 1)
        {
            // KHANDAQ (0.2.58): the person knows you by your profile name.
            nameOwnAuthor(meta, wire.getString(R.string.chat_reply_self_name), TRIFAGlobals.global_my_name);
        }
        else
        {
            // KHANDAQ #198, docs/NAMES.md §5.2, §9: the header names the person by the name they gave themselves,
            // cleaned; never the nickname they have on this device only, nor a hex fallback or a label of the key.
            // KHANDAQ (inbox #115): nor a word of our language: without a name it has the tail of the key alone.
            final FriendList friend = HelperFriend.main_get_friend(message.tox_friendpubkey);
            meta.senderName = (friend == null) ? "" : ReplyHeads.carried(
                    HelperFriend.clean_friend_name(friend.name, message.tox_friendpubkey));
        }
        meta.previewText = previewText;
        quotedRow = message;
        show(context, meta, true);
    }

    static void startReplyToGroupMessage(final Context context, final GroupMessage message)
    {
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a row of a caption that came in the fields of its file's
        // BEGIN or record has no id: a reply to it is a reply to its file.
        if (GroupBeginCaption.isCaptionRow(message))
        {
            final GroupMessage file = GroupBeginCaption.fileOf(message);
            if (file != null)
            {
                startReplyToGroupMessage(context, file);
            }
            return;
        }
        if (message == null || !GroupMessageLayoutHelper.isRenderableMessage(context, message))
        {
            return;
        }
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): a swipe in a group we left starts no reply; nor
        // (MESSAGE-MENU.md 2.2) where we may not write, whose field is not there.
        if (!HelperGroup.group_may_reply(message.group_identifier, message.private_message != 0))
        {
            return;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): nor to a message of a topic closed to us, as Reply in
        // the menu (HelperReply.canReplyToCurrentSelection); a founder and a moderator answer one.
        if (ForumTopicScreens.closedToUs(message.group_identifier, message.forum_topic))
        {
            return;
        }
        if (message.private_message != 0)
        {
            answerPrivately(context, message);
            return;
        }
        // KHANDAQ (task 25, decision 5): the quote and the name of ours go on the wire in the words every client reads.
        final Context wire = WireWords.context(context);
        final String previewText = previewTextForGroupMessage(wire, message);
        if (previewText == null || previewText.trim().isEmpty())
        {
            return;
        }

        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = message.id;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): the reply goes into the topic of the message it
        // answers, wherever it is begun.
        meta.forumTopic = ForumTopicRules.isTopicId(message.forum_topic) ? message.forum_topic : null;
        // KHANDAQ (inbox #162): when it was sent, a row of the history too, never when it came here.
        meta.sortTimestampMs = HelperReply.replyDate(message);
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(message.tox_group_peer_pubkey);
        if (message.direction == 1)
        {
            // KHANDAQ (0.2.58): the group knows you by the name you have in it, else by your profile name.
            // Our own row has no name frozen on it (tox_group_peername is null on what we send).
            nameOwnAuthor(meta, wire.getString(R.string.chat_reply_self_name),
                          groupSelfName(message.group_identifier), TRIFAGlobals.global_my_name);
        }
        else if (TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(message.tox_group_peer_pubkey)
                 || GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, message))
        {
            // KHANDAQ (inbox #65, 29.11.2026; inbox #115): the header travels to every member, so it names nobody, by
            // name or by key, for an entry that the chat shows as of an author not confirmed (KQ-03), nor for a line
            // of the group itself.
            meta.senderPubkeyTail = "";
            meta.senderName = "";
        }
        else
        {
            // KHANDAQ #198, docs/NAMES.md §5.2, §9: the header travels to every member, so it names the author by
            // the member's own name by key (toxcore's now, else its row), else the nickname frozen on the row,
            // cleaned; never the alias a contact has on this device only, nor a label of the key.
            // KHANDAQ (inbox #115): nor a word of our language: without a name it has the tail of the key alone.
            meta.senderName = ReplyHeads.carried(HelperGroup.own_author_name(message));
        }
        meta.previewText = previewText;
        quotedRow = message;
        show(context, meta, true);
    }

    /**
     * KHANDAQ (26.11.2026): Reply on a private message of a group. A reply into the group would quote the
     * private words to every member (DESIGN-group-contacts-private-mentions.md), so the answer goes
     * privately to the other one of the two: the author of a message we got, the recipient of ours.
     */
    private static void answerPrivately(final Context context, final GroupMessage message)
    {
        final String member = message.direction == 1 ? message.sent_privately_to_tox_group_peer_pubkey
                                                     : message.tox_group_peer_pubkey;
        if (member == null || member.length() != 64 || message.group_identifier == null)
        {
            return;
        }
        GroupMemberActions.showPrivateMessageDialog(context, message.group_identifier, member,
                                                    GroupContactExchange.memberName(message.group_identifier, member));
    }

    static void startReplyToPlainText(final Context context, final String quoteText)
    {
        if (quoteText == null || quoteText.trim().isEmpty())
        {
            return;
        }
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.previewText = quoteText;
        meta.senderName = "";
        quotedRow = null;
        show(context, meta, true);
    }

    /**
     * KHANDAQ (0.2.58, as iOS 0.2.56 in ChatReplyController.replyMeta): a reply to our own message. The
     * header travels, and every client shows the name it carries, so it names us as the others in the chat
     * know us: the first of {@code knownAs} that is a name, else by no name (inbox #115). "You" there named the
     * reader on the other side. Only the bar above the field says {@code selfWord} (barName). Pure, so it
     * can be unit tested.
     */
    static void nameOwnAuthor(final MessageReplyHelper.ReplyMeta meta, final String selfWord,
                              @Nullable final String... knownAs)
    {
        meta.senderName = "";
        if (knownAs != null)
        {
            for (final String name : knownAs)
            {
                final String trimmed = name == null ? "" : name.trim();
                // "-1" is what the old name lookups give for none.
                final String carried = "-1".equals(trimmed) ? "" : ReplyHeads.carried(trimmed);
                if (!carried.isEmpty())
                {
                    meta.senderName = carried;
                    break;
                }
            }
        }
        meta.localSenderName = selfWord;
    }

    /** How the bar above the field names the author: as the header does, unless only the bar says "You". */
    static String barName(final MessageReplyHelper.ReplyMeta meta)
    {
        final String local = meta.localSenderName;
        return (local == null || local.isEmpty()) ? meta.senderName : local;
    }

    /**
     * KHANDAQ (0.2.59): the bar answers a message of yours, and says "In reply to yourself" (chat_reply_header_self):
     * "In reply to" + "You" put "You" in the wrong grammatical case in Russian.
     */
    static boolean barRepliesToSelf(final MessageReplyHelper.ReplyMeta meta)
    {
        final String local = meta.localSenderName;
        return local != null && !local.isEmpty();
    }

    /**
     * What the bar above the field shows of the message it answers. KHANDAQ (redesign v2, W1): as the kit's quote, its
     * author alone: the self word over a message of ours, the name it carries (isolated, docs/NAMES.md 6.2), "Reply to
     * a message" when it carries none. TalkBack still hears the words of before (barSpoken).
     */
    static String barTitle(final Context context, final MessageReplyHelper.ReplyMeta meta)
    {
        final String name = barName(meta);
        return ((name == null) || name.isEmpty()) ? context.getString(R.string.chat_reply_header_message)
                                                  : NameRules.isolate(name);
    }

    /** What TalkBack says of the title of the bar: ours, of the one the header names, or just one. */
    static String barSpoken(final Context context, final MessageReplyHelper.ReplyMeta meta)
    {
        if (barRepliesToSelf(meta))
        {
            return context.getString(R.string.chat_reply_header_self);
        }
        final String name = barName(meta);
        return ((name == null) || name.isEmpty())
               ? context.getString(R.string.chat_reply_header_message)
               : context.getString(R.string.chat_reply_header, NameRules.isolate(name));
    }

    /** Our name in this group as its members see it; null while toxcore has none for us or the group is not there. */
    @Nullable
    private static String groupSelfName(@Nullable final String groupIdentifier)
    {
        if (groupIdentifier == null)
        {
            return null;
        }
        try
        {
            return MainActivity.tox_group_self_get_name_safe(HelperGroup.tox_group_by_groupid__wrapper(groupIdentifier));
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private static void show(final Context context, final MessageReplyHelper.ReplyMeta meta, final boolean focus)
    {
        // KHANDAQ (19.12.2026, as iOS): a reply chosen while an edit is open ends the edit with nothing saved, the
        // draft back in the field; the bar was the reply's while Send still saved the edit.
        if (isEditActive())
        {
            clear();
        }
        pendingReply = meta;
        if (bar == null || headerView == null || previewView == null)
        {
            return;
        }
        applyTheme(context);
        showGlyph(R.drawable.kq_ic_reply);
        showCancelSending(false);
        headerView.setText(barTitle(context, meta));
        headerView.setContentDescription(barSpoken(context, meta));
        previewView.setText(MessageReplyHelper.quoteForDisplay(context, meta.previewText, 120));
        // KHANDAQ (task 26): a circle quoted shows as a small circle of its first picture.
        CircleQuote.bind(bar, quotedRow);
        // A reply chosen (focus) closes an open search, the field back with it; one a draft restores closes nothing.
        if (focus)
        {
            closeTheSearch();
        }
        bar.setVisibility(searchHolds ? View.GONE : View.VISIBLE);
        if (focus && (inputField != null))
        {
            inputField.requestFocus();
        }
    }

    /**
     * KHANDAQ (redesign v2, registry C03 editPending): the plate of an open edit in its mode: the pencil and "Editing",
     * or for a message still in transit the clock and "In transit" with Cancel sending under the plate; both in the
     * action colour, as iOS's (ChatReplyPreviewView.setMode).
     */
    private static void showEditMode(final Context context)
    {
        final boolean inTransit = isEditInTransit();
        showGlyph(inTransit ? R.drawable.kq_ic_clock_3 : R.drawable.kq_ic_pencil);
        if (headerView != null)
        {
            headerView.setText(context.getString(inTransit ? R.string.air_filter_transit : R.string.chat_edit_header));
        }
        showCancelSending(inTransit);
    }

    private static void showCancelSending(final boolean shown)
    {
        if (cancelSendingView != null)
        {
            cancelSendingView.setVisibility(shown ? View.VISIBLE : View.GONE);
        }
    }

    /** The glyph at the start of the bar: the pencil of an edit, or the reply's (the kit's quote). */
    private static void showGlyph(final int drawable)
    {
        if (glyphView != null)
        {
            glyphView.setImageResource(drawable);
        }
    }

    private static void hideBar()
    {
        if (bar != null)
        {
            bar.setVisibility(View.GONE);
        }
        showCancelSending(false);
    }

    /**
     * KHANDAQ (MSG-13): the search of the chat takes the place of the field, or gives it back: the bar of a reply or
     * an edit begun goes out of sight with the field, and comes back with it (searchHolds). So does Select's bar
     * (redesign v2, C03 Select; AirFieldHold), and {@code closer} then gives the field back. Main thread.
     */
    static void searchHoldsTheField(final boolean holds, @Nullable final Runnable closer)
    {
        searchHolds = holds;
        closesTheSearch = holds ? closer : null;
        if (holds)
        {
            hideBar();
        }
        else if ((bar != null) && ((pendingReply != null) || isEditActive()))
        {
            bar.setVisibility(View.VISIBLE);
            // KHANDAQ (redesign v2, C03 Select): and Cancel sending under the plate of an edit still in transit, which
            // went with it (hideBar).
            showCancelSending(isEditActive() && isEditInTransit());
        }
    }

    /** KHANDAQ (MSG-13): the search that holds the field closes as its X does (closesTheSearch). Main thread. */
    private static void closeTheSearch()
    {
        final Runnable close = closesTheSearch;
        if (searchHolds && (close != null))
        {
            close.run();
        }
    }

    private static void applyTheme(final Context context)
    {
        if (bar == null || headerView == null || previewView == null)
        {
            return;
        }
        // KHANDAQ (redesign, stage 2): the one-to-one chat tags its bar for the design-system colours.
        if (bar.getTag(R.id.air_reply_style) != null)
        {
            // KHANDAQ (task 16, APP-01): the roles of the palette in force, read in the bar's own (the activity's)
            // context: a token's resource is Air's in every theme, and the context handed in may be the app's.
            // KHANDAQ (redesign v2, C03 reply and edit): the kit's quote on the surface, the name in the action colour.
            final Context themed = bar.getContext();
            bar.setBackgroundColor(AirUi.color(themed, R.color.kq_surface));
            headerView.setTextColor(AirUi.color(themed, R.color.kq_accent));
            previewView.setTextColor(AirUi.color(themed, R.color.kq_ink_2));
            return;
        }
        bar.setBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.tg_reply_preview_bg));
        headerView.setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.tg_reply_preview_header));
        previewView.setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.tg_reply_preview_text));
    }

    @Nullable
    private static String previewTextForDirectMessage(final Context context, final Message message)
    {
        if (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // KHANDAQ (task 26): a reply to a circle quotes it as "Video message" (docs/VIDEO-MESSAGES.md section 5).
            if (CircleRows.direct(message) != null)
            {
                return context.getString(R.string.circle_kind);
            }
            // KHANDAQ (owner task 4): a reply to an album quotes its caption, or "Album: 5 photos" (5.1).
            final String album = MediaAlbumUi.quoteOf(context, false, message.id);
            if (album != null)
            {
                return album;
            }
            // KHANDAQ (inbox #109): one to a photo or a video the caption under it, else its label.
            final MessageListFragment log = MainActivity.message_list_fragment;
            final String caption = ((log == null) || (log.adapter == null))
                                   ? null : MediaAlbumUi.shownText(context, log.adapter.pictureCaptionOf(message));
            return (caption != null) ? caption : ChatMediaHelper.messageMediaDisplayLabel(context, message);
        }
        final String displayText = message.text == null ? "" : message.text;
        final String body = MessageReplyHelper.parse(displayText).bodyText;
        if (body != null && !body.trim().isEmpty())
        {
            return body.trim();
        }
        return displayText.trim().isEmpty() ? null : displayText.trim();
    }

    @Nullable
    private static String previewTextForGroupMessage(final Context context, final GroupMessage message)
    {
        if (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // KHANDAQ (task 26): a reply to a circle quotes it as "Video message" (docs/VIDEO-MESSAGES.md section 5).
            if (CircleRows.group(message) != null)
            {
                return context.getString(R.string.circle_kind);
            }
            // KHANDAQ (owner task 4): a reply to an album quotes its caption, or "Album: 5 photos" (5.1).
            final String album = MediaAlbumUi.quoteOf(context, true, message.id);
            if (album != null)
            {
                return album;
            }
            // KHANDAQ (inbox #109): one to a photo or a video the caption under it, else its label.
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the label alone under a caption that came in the
            // fields of its BEGIN or record.
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            final GroupMessage under = ((log == null) || (log.adapter == null))
                                       ? null : log.adapter.pictureCaptionOf(message);
            final String caption = ((under == null) || GroupBeginCaption.isCaptionRow(under))
                                   ? null : MediaAlbumUi.shownText(context, under);
            return (caption != null) ? caption : ChatMediaHelper.groupMessageMediaDisplayLabel(context, message);
        }
        final String displayText = GroupMessageLayoutHelper.displayTextForMessage(context, message);
        // KHANDAQ (#T5): strip BOTH the reply header and the @mention block so the reply quote never
        // leaks raw [KQ|m|…] markers — locally in the reply bar AND over the wire to recipients.
        // KHANDAQ (owner, 30.11.2026): a service line in its words, through no parser (NAMES.md 6.1).
        final String body = GroupMessageLayoutHelper.plainTextForMessage(context, message);
        if (body != null && !body.trim().isEmpty())
        {
            return body.trim();
        }
        return displayText == null || displayText.trim().isEmpty() ? null : displayText.trim();
    }
}
