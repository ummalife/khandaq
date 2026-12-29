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

import org.khandaq.messenger.R;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.Nullable;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.ActionMenuView;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.MenuItemCompat;

import static com.zoffcc.applications.trifa.HelperConference.copy_selected_conference_messages;
import static com.zoffcc.applications.trifa.HelperConference.copy_selected_group_messages;
import static com.zoffcc.applications.trifa.HelperConference.delete_selected_conference_messages;
import static com.zoffcc.applications.trifa.HelperConference.delete_selected_group_messages;
import static com.zoffcc.applications.trifa.HelperMessage.copy_selected_messages;
import static com.zoffcc.applications.trifa.HelperMessage.delete_selected_messages;
import static com.zoffcc.applications.trifa.HelperMessage.save_selected_messages;
import static com.zoffcc.applications.trifa.HelperMessage.show_select_conference_message_info;
import static com.zoffcc.applications.trifa.HelperMessage.show_select_group_message_info;
import static com.zoffcc.applications.trifa.HelperMessage.show_select_message_info;
import static com.zoffcc.applications.trifa.HelperReply.replyToSelectedDirectMessage;
import static com.zoffcc.applications.trifa.HelperReply.replyToSelectedGroupMessage;
import static com.zoffcc.applications.trifa.MainActivity.selected_conference_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages_incoming_file;
import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages_text_only;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages_incoming_file;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages_text_only;
import static com.zoffcc.applications.trifa.MessageListActivity.amode;
import static com.zoffcc.applications.trifa.MessageListActivity.amode_info_menu_item;
import static com.zoffcc.applications.trifa.MessageListActivity.amode_save_menu_item;

public class ToolbarActionMode implements ActionMode.Callback
{
    private static final String TAG = "trifa.ToolbarActionMode";
    /**
     * KHANDAQ (wave 1, 30.11.2026): "Message Info", the dump of a message's fields, is for debugging only: its item
     * shows in a debug build with trace logging (as the developer details of a contact), never in the menu people use.
     */
    static final boolean MESSAGE_INFO = org.khandaq.messenger.BuildConfig.DEBUG && MainActivity.INSANE_TRACE_LOGGING;
    private static final Runnable NOTHING = () -> {
    };

    private Context context;
    /**
     * KHANDAQ (redesign v2, C03 Select): the chat whose field gives its place to the bar of the messages picked while
     * Select is on (AirSelectBar); null in a conference, whose Select keeps all its items here.
     */
    @Nullable
    private final AirSelectBar.Host host;
    private boolean action_active = false;
    // KHANDAQ (0.2.60): the chat bar, hidden while the selection bar lies over it.
    private View hidden_toolbar = null;

    public ToolbarActionMode(Context context)
    {
        this.context = context;
        this.host = AirSelectBar.hostOf(context);
    }

    @Override
    public boolean onCreateActionMode(ActionMode mode, Menu menu)
    {
        Log.i(TAG, "onCreateActionMode");
        mode.getMenuInflater().inflate(R.menu.toolbar_message_activity, menu); // Inflate the menu over action mode
        action_active = false;
        hide_chat_toolbar();
        // KHANDAQ (task 19 B): the jump buttons hide in Select (docs/DESIGN-chatlist-badges.md §5).
        ChatBadgeJumps.setSelecting(true);
        // KHANDAQ (inbox #123): and so does the down button (docs/DESIGN-resume-position.md §6).
        ChatResumeView.setSelecting(true);
        // KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): the bar of the messages picked takes the place of
        // the field, the keyboard going down with it; Back ends this mode first, and the field comes back as it was.
        if (host != null)
        {
            host.selectTakesComposer(true);
        }
        return true;
    }

    /**
     * KHANDAQ (0.2.60): the selection bar lies over the chat bar (windowActionModeOverlay), which can be taller than
     * it: the chat bar's name and status showed under the selection. It is hidden while the selection bar is up and
     * comes back with it; INVISIBLE, so the messages do not move.
     */
    private void hide_chat_toolbar()
    {
        try
        {
            final Activity activity = AirSheet.activityOf(context);
            final View toolbar = activity == null ? null : activity.findViewById(R.id.toolbar);
            if (toolbar != null && toolbar.getVisibility() == View.VISIBLE)
            {
                toolbar.setVisibility(View.INVISIBLE);
                hidden_toolbar = toolbar;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "hide_chat_toolbar:EE:" + e.getMessage());
        }
    }

    private void show_chat_toolbar()
    {
        final View toolbar = hidden_toolbar;
        hidden_toolbar = null;
        if (toolbar != null)
        {
            toolbar.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public boolean onPrepareActionMode(ActionMode mode, Menu menu)
    {
        // Log.i(TAG, "onPrepareActionMode");

        //Sometimes the menu will not be visible so for that we need to set their visibility manually in this method
        //So here show action menu according to SDK Levels
        if (Build.VERSION.SDK_INT < 11)
        {
            MenuItemCompat.setShowAsAction(menu.findItem(R.id.action_delete), MenuItemCompat.SHOW_AS_ACTION_NEVER);
            MenuItemCompat.setShowAsAction(menu.findItem(R.id.action_copy), MenuItemCompat.SHOW_AS_ACTION_NEVER);
        }
        else
        {
            menu.findItem(R.id.action_delete).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            menu.findItem(R.id.action_copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            menu.findItem(R.id.action_reply).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            final MenuItem forwardItem = menu.findItem(R.id.action_forward);
            if (forwardItem != null)
            {
                forwardItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }
        }

        final MenuItem replyItem = menu.findItem(R.id.action_reply);
        if (replyItem != null)
        {
            replyItem.setVisible(HelperReply.canReplyToCurrentSelection());
        }

        // KHANDAQ (#9): Edit — exactly one OWN text message. QA 02.10: offered even when this
        // message cannot be edited (queued, too old, ...); the tap then says why instead of the item
        // silently missing, which read as "editing does not exist on my phone".
        final MenuItem editItem = menu.findItem(R.id.action_edit);
        if (editItem != null)
        {
            // KHANDAQ (X-9, docs/MESSAGE-TIME-AND-EDITS.md 3.1): only when the rule gives a way, as in the menu.
            editItem.setVisible(HelperMessageEdit.canEditCurrentSelection());
        }

        // KHANDAQ (#192): "Реакция" — exactly one message that can hold a reaction
        final boolean can_react = HelperMessageReaction.canReactToCurrentSelection();
        final MenuItem reactItem = menu.findItem(R.id.action_react);
        if (reactItem != null)
        {
            reactItem.setVisible(can_react);
        }
        // KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): no pill of reactions over the message picked, as
        // there was from 0.2.67: it stood over the message above and took the tap that would pick it (an emulator
        // with Android 16, 20.12.2026). The seven stand over the menu of a message held down; React stays in this
        // bar's menu.

        // KHANDAQ (0.2.57, SPEC-community item 5): Report — exactly one message someone else wrote in a group
        final MenuItem reportItem = menu.findItem(R.id.action_report);
        if (reportItem != null)
        {
            reportItem.setVisible(HelperMessageReport.canReportCurrentSelection());
        }

        // KHANDAQ (wave 1, 30.11.2026): Forward goes to any chat (AirForwardPicker), Saved Messages among them, so it
        // is offered in Saved Messages too; a conference, the old kind of group, has no forward.
        final MenuItem forwardVisItem = menu.findItem(R.id.action_forward);
        if (forwardVisItem != null)
        {
            forwardVisItem.setVisible(selected_conference_messages.isEmpty()
                                      && MainActivity.conference_message_list_activity == null);
        }

        // KHANDAQ (redesign v2, C03 Select; design/DESIGN.md Select): in a chat with a person and in a group, Forward,
        // Copy and Delete stand on the bar in the place of the field (AirSelectBar), which counts the messages picked
        // as the title here did; this bar keeps what acts on one message. A conference keeps them all here.
        if (host != null)
        {
            hideItem(menu, R.id.action_forward);
            hideItem(menu, R.id.action_copy);
            hideItem(menu, R.id.action_delete);
            host.selectionChanged();
        }
        // KHANDAQ (task 56, level 4): on a person's bars the head of a choice in a conversation is its bar; a
        // conference keeps the theme's.
        final Activity activity = (host == null) ? null : AirSheet.activityOf(context);
        if (activity != null)
        {
            barsOnHead(activity, activity.findViewById(androidx.appcompat.R.id.action_mode_bar), menu);
        }

        action_active = false;
        return true;
    }

    /**
     * KHANDAQ (task 56, PARITY APP-15, Android level 4, design/DESIGN.md "Colours of the whole app"): on a person's
     * bars the head of a choice in a conversation, which stands in the place of its header, is its bar: the ground;
     * the glyphs of the items, of their menu and of the arrow that ends the choice in the bar's ink, as the chat bar's
     * theme draws them in ink (ThemeOverlay.KQ.Air.ChatBar), the arrow on the plate and the ring of the bar; the
     * highlight of the items and of their menu stays the system's, as on a header. AppCompat makes the arrow and the
     * views of the items after the first preparing; start_selection prepares again once they stand. Nothing without
     * bars.
     */
    static void barsOnHead(final Context context, @Nullable final View head, final Menu menu)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (bars == null)
        {
            return;
        }
        final ColorStateList ink = ColorStateList.valueOf(bars[KqDerive.barIndex(AirBars.INK)]);
        for (int i = 0; i < menu.size(); i++)
        {
            MenuItemCompat.setIconTintList(menu.getItem(i), ink);
        }
        if (head == null)
        {
            return;
        }
        AirBars.ground(head, context, AirBars.BAR);
        final View close = head.findViewById(androidx.appcompat.R.id.action_mode_close_button);
        if (close instanceof ImageView)
        {
            AirBars.iconButton((ImageView) close, context, AirBars.INK);
        }
        final ActionMenuView items = itemsOf(head);
        final Drawable more = (items == null) ? null : items.getOverflowIcon();
        if (more != null)
        {
            DrawableCompat.setTint(more.mutate(), ink.getDefaultColor());
        }
    }

    /** The view of the items in a head of a choice, or null. */
    @Nullable
    private static ActionMenuView itemsOf(final View view)
    {
        if (view instanceof ActionMenuView)
        {
            return (ActionMenuView) view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final ActionMenuView found = itemsOf(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    private static void hideItem(final Menu menu, final int itemId)
    {
        final MenuItem item = menu.findItem(itemId);
        if (item != null)
        {
            item.setVisible(false);
        }
    }

    @Override
    public boolean onActionItemClicked(ActionMode mode, MenuItem item)
    {
        if (item.getItemId() == R.id.action_report)
        {
            // KHANDAQ (0.2.57, SPEC-community item 5): the mail is built from the selection before it ends. Not a
            // case of the switch below: resource IDs stop being constants (lint NonConstantResourceId).
            action_active = true;
            HelperMessageReport.reportSelectedGroupMessage(context);
            mode.finish();
            return false;
        }
        return act(item.getItemId(), mode::finish, NOTHING);
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): an item of the selection bar ({@code itemId}, R.id.action_*) done on the selection
     * as it is, without the bar: the menu of a message held down (AirMessagePopup) puts the message in the selection
     * and does its Reply, Edit and Delete here, as the bar does. {@code end} ends the selection when the item is done;
     * {@code cancelled} when the question of Delete is let go without an answer.
     */
    static boolean perform(final Context context, final int itemId, final Runnable end, final Runnable cancelled)
    {
        return new ToolbarActionMode(context).act(itemId, end, cancelled);
    }

    private boolean act(final int itemId, final Runnable end, final Runnable cancelled)
    {
        switch (itemId)
        {
            case R.id.action_delete:
                action_active = true;
                // KHANDAQ (redesign v2, C03 delete): how many the person chose, before an album and a caption join
                // them, for the question (askDelete).
                final int chosen = ((selected_group_messages.isEmpty())
                                    && (MainActivity.group_message_list_activity == null))
                                   ? selected_messages.size() : selected_group_messages.size();
                // KHANDAQ (owner task 4): a media album in the selection goes whole (DESIGN-media-albums.md 5.3).
                MediaAlbumActions.expandSelectionForDelete();
                // Toast.makeText(context, "You selected Delete menu.", Toast.LENGTH_SHORT).show(); // Show toast
                if ((selected_conference_messages.isEmpty()) && (MainActivity.conference_message_list_activity == null))
                {

                    if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                    {
                        // normal 1:1 chat view — KHANDAQ (#205): offer «у всех»/«у меня» when the
                        // selection has an own message; the dialog owns mode.finish(), so return early.
                        showDeleteScopeFor1on1(chosen, end, cancelled);
                        return true;
                    }
                    else
                    {
                        // group chat view: KHANDAQ (docs/MESSAGE-MENU.md 2.2, 14.12.2026): the group's question, as the
                        // chat with a person's; it owns the end too.
                        showDeleteScopeForGroup(chosen, end, cancelled);
                        return true;
                    }
                }
                else
                {
                    // conference view
                    delete_selected_conference_messages(context, true, "deleting Messages ...");
                }
                end.run(); // Finish action mode
                break;

            case R.id.action_forward:
            {
                // KHANDAQ (wave 1, 30.11.2026): to any chat, chosen in AirForwardPicker; the texts go with whose they
                // were, as to Saved Messages before. They are read while the selection is still there.
                // KHANDAQ (inbox #122): every message chosen, files, voice notes and albums too, each as a message of
                // its own, to several chats at once; a file not here yet stops it, and says so.
                action_active = true;
                AirForwardSend.Source forwarded = null;
                if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                {
                    forwarded = AirForwardSend.sourceOf(context, false, selected_messages);
                }
                else if ((selected_conference_messages.isEmpty())
                        && (MainActivity.conference_message_list_activity == null))
                {
                    forwarded = AirForwardSend.sourceOf(context, true, selected_group_messages);
                }
                // KHANDAQ (inbox #168, docs/DESIGN-forward-multi.md 9): the selection stays while the picker is open:
                // Cancel, Back and a tap outside bring it back as it was, and Send ends it. Files not here yet keep the
                // picker shut, and the toast says why.
                AirForwardPicker.forward(context, forwarded, end);
                break;
            }

            case R.id.action_reply:
                action_active = true;
                if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                {
                    replyToSelectedDirectMessage(context);
                }
                else if ((selected_conference_messages.isEmpty())
                        && (MainActivity.conference_message_list_activity == null))
                {
                    replyToSelectedGroupMessage(context);
                }
                end.run();
                break;

            case R.id.action_edit:
                // KHANDAQ (#9): prefill the input with the old text; the send button saves the edit
                action_active = true;
                final int editBlockReason = HelperMessageEdit.editBlockReasonForCurrentSelection();
                if (editBlockReason != 0)
                {
                    // E21: why it cannot be edited stands under the field, where the edit would go.
                    AirComposerNotice.say(context.getString(editBlockReason), false);
                }
                else if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                {
                    HelperMessageEdit.editSelectedDirectMessage(context);
                }
                else if ((selected_conference_messages.isEmpty())
                        && (MainActivity.conference_message_list_activity == null))
                {
                    HelperMessageEdit.editSelectedGroupMessage(context);
                }
                end.run();
                break;

            case R.id.action_react:
                // KHANDAQ (#192): quick-bar dialog, pick toggles the own reaction.
                // Deliberately DO NOT set action_active=true: reactSelected*Message captures the
                // target message synchronously into the picker callback, so we let
                // onDestroyActionMode clear the selection and redraw. Leaving the row selected
                // made its next long-press a silent no-op until the chat was re-entered.
                if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                {
                    HelperMessageReaction.reactSelectedDirectMessage(context);
                }
                else if ((selected_conference_messages.isEmpty())
                        && (MainActivity.conference_message_list_activity == null))
                {
                    HelperMessageReaction.reactSelectedGroupMessage(context);
                }
                end.run();
                break;

            case R.id.action_copy:
                action_active = true;
                // Toast.makeText(context, "You selected Copy menu.", Toast.LENGTH_SHORT).show(); // Show toast
                if ((selected_conference_messages.isEmpty()) && (MainActivity.conference_message_list_activity == null))
                {
                    if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                    {
                        // normal chat view
                        copy_selected_messages(context);
                    }
                    else
                    {
                        // group chat view
                        copy_selected_group_messages(context);
                    }
                }
                else
                {
                    // conference view
                    copy_selected_conference_messages(context);
                }
                end.run(); // Finish action mode
                break;

            case R.id.action_save:
                action_active = true;
                // Toast.makeText(context, "You selected Copy menu.", Toast.LENGTH_SHORT).show(); // Show toast
                // KHANDAQ (wave 1, 30.11.2026): Export is the conversation's only. A group's file has its own export
                // button on its row (GroupMessageListHolder_file_incoming_state_cancel), and the group's selection
                // no longer offers the item (GroupMessageListActivity), which did nothing there.
                if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                {
                    // normal chat view
                    save_selected_messages(context);
                }

                end.run(); // Finish action mode
                break;

            case R.id.action_info:
                action_active = true;

                if ((selected_conference_messages.isEmpty()) && (MainActivity.conference_message_list_activity == null))
                {
                    if ((selected_group_messages.isEmpty()) && (MainActivity.group_message_list_activity == null))
                    {
                        // normal chat view
                        show_select_message_info(context);
                    }
                    else
                    {
                        // group chat view
                        show_select_group_message_info(context);
                    }
                }
                else
                {
                    // conference view
                    show_select_conference_message_info(context);
                }
                end.run(); // Finish action mode
                break;
        }
        return false;
    }

    // KHANDAQ (#205): Telegram-style delete scope for a 1:1 chat. If the selection has at least one
    // OWN message in a real (non-Favorites) chat, ask «Удалить у всех» (retract on the peer) vs
    // «Удалить у меня» (local only). Otherwise (incoming-only / Saved Messages) delete locally.
    // KHANDAQ (wave 1, 30.11.2026): {@code end} once deleted; {@code cancelled} when the question is let go (the
    // selection bar stays, the menu of a message lets the message go).
    private void showDeleteScopeFor1on1(final int chosen, final Runnable end, final Runnable cancelled)
    {
        boolean hasOwn = false;
        try
        {
            for (Long mid : selected_messages)
            {
                com.zoffcc.applications.sorm.Message m = TrifaToxService.orma.selectFromMessage().idEq(mid).get(0);
                if (m != null && m.direction == 1 && m.tox_friendpubkey != null
                    && !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
                {
                    hasOwn = true;
                    break;
                }
            }
        }
        catch (Exception ignored)
        {
        }

        if (!hasOwn)
        {
            // Only theirs, or Saved Messages: they go from this device alone, after the question (W2, as the kit).
            askDelete(chosen, new int[]{R.string.layout___delete}, answer -> {
                delete_selected_messages(context, true, false, "deleting Messages ...");
                end.run();
            }, cancelled);
            return;
        }

        // KHANDAQ (#205): with one of ours, for everyone (send_to_peer) or for me (this device alone).
        askDelete(chosen, new int[]{R.string.delete_for_everyone, R.string.delete_for_me}, answer -> {
            delete_selected_messages(context, true, false, "deleting Messages ...",
                                     answer == R.string.delete_for_everyone);
            end.run();
        }, cancelled);
    }

    /**
     * KHANDAQ (redesign v2, C03 delete; W2): the question before messages chosen are deleted, as the kit's card from
     * below (AirSheet): "Delete this message?", or of {@code chosen} messages, each of {@code answers} a verb in the
     * danger colour (X-8: Delete, or Delete for everyone and Delete for me), Cancel apart, where the focus starts.
     * {@code answer} gets the string of the verb tapped, once the sheet is gone; Cancel, Back, a tap outside and a
     * swipe down run {@code cancelled}, as before. Nothing is deleted without an answer: where the sheet cannot show
     * (the screen went), it is as if let go.
     */
    private void askDelete(final int chosen, final int[] answers, final java.util.function.IntConsumer answer,
                           final Runnable cancelled)
    {
        final String question = (chosen <= 1) ? context.getString(R.string.air_delete_message_question)
                                              : context.getResources().getQuantityString(
                R.plurals.air_delete_messages_question, chosen, chosen);
        final AirSheet sheet = AirSheet.create(context, question, null);
        if (sheet == null)
        {
            cancelled.run();
            return;
        }
        for (final int verb : answers)
        {
            sheet.verbThen(context.getString(verb), true, () -> answer.accept(verb));
        }
        sheet.cancel(cancelled);
        sheet.dialog.setOnCancelListener(d -> cancelled.run());
        if (!sheet.show())
        {
            cancelled.run();
        }
    }

    /**
     * KHANDAQ (docs/MESSAGE-MENU.md 2.2, main 14.12.2026): the Delete of a group asks as the chat with a person's does,
     * by HelperMessageDelete.groupDeleteReach: Delete for everyone and Delete for me when every message chosen is ours
     * with its delete for everyone; Delete for me alone when one of ours cannot go for everyone (a private message of
     * the group, a text not sent yet) or a member's is with ours; nothing when none is ours, deleted here as before.
     * Before, a message of ours went for everyone with no question. {@code end} once deleted; {@code cancelled} when
     * the question is let go.
     */
    private void showDeleteScopeForGroup(final int chosen, final Runnable end, final Runnable cancelled)
    {
        final java.util.List<com.zoffcc.applications.sorm.GroupMessage> rows_chosen = new java.util.ArrayList<>();
        try
        {
            for (Long mid : selected_group_messages)
            {
                final java.util.List<com.zoffcc.applications.sorm.GroupMessage> rows =
                        TrifaToxService.orma.selectFromGroupMessage().idEq(mid).toList();
                if (rows != null && !rows.isEmpty())
                {
                    rows_chosen.add(rows.get(0));
                }
            }
        }
        catch (Exception ignored)
        {
        }

        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 6): a founder or a moderator of a connected group, on a
        // member's message they may moderate, gets the moderation sheet in place of the question; it owns the end too.
        if (GroupModerationSheet.open(context, chosen, rows_chosen, end, cancelled))
        {
            return;
        }
        final int[] choices = HelperMessageDelete.groupDeleteChoices(HelperMessageDelete.groupDeleteReach(rows_chosen));
        // None of ours: they go from this device alone, after the question (W2, as the kit), as in a chat with a person.
        final int[] answers = (choices.length == 0) ? new int[]{R.string.layout___delete} : choices;
        askDelete(chosen, answers, answer -> {
            delete_selected_group_messages(context, true, "deleting Messages ...",
                                           answer == R.string.delete_for_everyone);
            end.run();
        }, cancelled);
    }

    @Override
    public void onDestroyActionMode(ActionMode mode)
    {
        show_chat_toolbar();
        // KHANDAQ (redesign v2, C03 Select): the field comes back with its words and the plate of a reply or an edit as
        // they were, the keyboard staying down.
        if (host != null)
        {
            host.selectTakesComposer(false);
        }
        ChatBadgeJumps.setSelecting(false);
        ChatResumeView.setSelecting(false);
        try
        {
            // KHANDAQ: ALWAYS clear the selection + redraw when the action mode ends. This used to be
            // gated on action_active==false, so Reply/Edit/Copy/Save/Info (which set it true) left their
            // rows in selected_messages — the translucent-teal highlight stuck to the row AND the next
            // plain tap silently re-entered multi-select on a phantom, still-non-empty selection.
            // Delete/Forward already refresh the list themselves; a second redraw here is cheap.
            clear_selection();

            try
            {
                if (amode != null)
                {
                    amode = null;
                    amode_save_menu_item = null;
                    amode_info_menu_item = null;
                }
            }
            catch (Exception ignored)
            {
            }

            try
            {
                if (GroupMessageListActivity.amode != null)
                {
                    GroupMessageListActivity.amode = null;
                    GroupMessageListActivity.amode_save_menu_item = null;
                    GroupMessageListActivity.amode_info_menu_item = null;
                }
            }
            catch (Exception ignored)
            {
            }

            try
            {
                if (ConferenceMessageListActivity.amode != null)
                {
                    ConferenceMessageListActivity.amode = null;
                    ConferenceMessageListActivity.amode_save_menu_item = null;
                    ConferenceMessageListActivity.amode_info_menu_item = null;
                }
            }
            catch (Exception ignored)
            {
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }

    /**
     * Nothing selected any more, and the rows say so. KHANDAQ (wave 1, 30.11.2026): also when the menu of a message
     * (AirMessagePopup) lets its message go, with no selection bar to end.
     */
    static void clear_selection()
    {
        try
        {
            {
                selected_conference_messages.clear();

                selected_group_messages.clear();
                selected_group_messages_incoming_file.clear();
                selected_group_messages_text_only.clear();

                selected_messages.clear();
                selected_messages_incoming_file.clear();
                selected_messages_text_only.clear();

                try
                {
                    if (MainActivity.conference_message_list_fragment != null)
                    {
                        // need to redraw all items again here, to remove the selections
                        MainActivity.conference_message_list_fragment.adapter.redraw_all_items();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    if (MainActivity.group_message_list_fragment != null)
                    {
                        // KHANDAQ (user video 17.08): selection-only repaint, same reason as the 1:1
                        // branch below — a full notifyDataSetChanged reloads every visible photo.
                        MainActivity.group_message_list_fragment.adapter.redraw_selection_only();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }

                try
                {
                    if (MainActivity.message_list_fragment != null)
                    {
                        // KHANDAQ (user video 17.08): repaint the selection highlight ONLY. This used
                        // to be redraw_all_items() (notifyDataSetChanged), which reshuffles holders in
                        // an adapter without stable ids and makes every visible photo re-decode from
                        // disk behind a spinner — the "photos reload when I cancel the selection" the
                        // user recorded. The selected_* sets were cleared just above, so the payload
                        // bind paints every row unselected.
                        MainActivity.message_list_fragment.adapter.redraw_selection_only();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }
}