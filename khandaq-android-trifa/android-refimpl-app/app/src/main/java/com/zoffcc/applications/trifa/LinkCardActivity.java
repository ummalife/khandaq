package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;

import com.zoffcc.applications.sorm.FriendList;

import org.khandaq.messenger.R;

import java.util.Locale;

/**
 * KHANDAQ (links, task 11): the card a link opens (docs/LINKS.md §7). For a person: the name the link gives, marked
 * as given by the link, or the name the app knows; the key label and the whole ID on demand; what the relation is;
 * and one button for the one thing that can be done, by tap only: Add to contacts (the request New contact sends),
 * Send a message, Open chat, Accept request, Unblock, or nothing on our own link. For a group: Open the group or Join
 * the group. A link that cannot be opened says why: damaged (with "Enter an ID yourself"), too new (with the store
 * page) or not ours. A second link to the same target reuses the card on screen instead of stacking another.
 */
public final class LinkCardActivity extends AirScreenActivity
{
    static final String EXTRA_TEXT = "org.khandaq.messenger.LINK_TEXT";
    /**
     * KHANDAQ (task 16, stage 5): the words of the error screen of a link of kind a whose look was refused (damaged or
     * update), which the parser of links, not knowing the kind, would say as update.
     */
    static final String EXTRA_MESSAGE = "org.khandaq.messenger.LINK_MESSAGE";

    /** While our own key is not known yet (Tox still starting), the card asks again this often, this many times. */
    private static final long SELF_POLL_MS = 1000L;
    private static final int SELF_POLLS = 60;
    /**
     * KHANDAQ (APP-13 a2, docs/SPOKEN.md section 4): the keys of the card's controls, the same in every drawing, so
     * that the focus comes back to the control in its place as the card is drawn anew (AirFocusKeep).
     */
    static final String ACTION_KEY = "link.card.action";
    static final String ID_KEY = "link.card.id";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinkCardModel model;
    private boolean idShown;
    private boolean destroyed;
    private int selfPollsLeft = SELF_POLLS;
    @Nullable
    private TextView actionButton;
    /** The line of the relation under the ID ("Request sent") in the card as drawn last; null when it has none. */
    @Nullable
    private TextView stateLine;

    private final Runnable selfPoll = new Runnable()
    {
        @Override
        public void run()
        {
            if (destroyed || model == null || LinkRouter.ownPublicKey() != null || selfPollsLeft-- <= 0)
            {
                if (!destroyed && model != null)
                {
                    refresh();
                }
                return;
            }
            handler.postDelayed(this, SELF_POLL_MS);
        }
    };

    /** The card for this link text (a canonical link, or the raw text of one that cannot be opened). */
    static void open(final Context context, final String text)
    {
        final Intent intent = new Intent(context, LinkCardActivity.class);
        intent.putExtra(EXTRA_TEXT, text);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
    }

    /** The error screen of a link of kind a in the words of its look's refusal (KqExchange.linkMessage). */
    static void openError(final Context context, final String text, @Nullable final String message)
    {
        final Intent intent = new Intent(context, LinkCardActivity.class);
        intent.putExtra(EXTRA_TEXT, text);
        intent.putExtra(EXTRA_MESSAGE, message == null ? KhandaqLink.MESSAGE_DAMAGED : message);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        context.startActivity(intent);
    }

    @Override
    protected int screenTitle()
    {
        return R.string.link_card_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        bindText(getIntent() == null ? null : getIntent().getStringExtra(EXTRA_TEXT));
    }

    @Override
    protected void onNewIntent(final Intent intent)
    {
        super.onNewIntent(intent);
        final String text = intent == null ? null : intent.getStringExtra(EXTRA_TEXT);
        if (model != null && model.sameTarget(text))
        {
            // The same person or group again: this card stays, with what is true now.
            refresh();
            return;
        }
        setIntent(intent);
        idShown = false;
        bindText(text);
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        // Back from the chat, Requests or the block list: the relation may have changed meanwhile.
        if (model != null && !model.busy())
        {
            refresh();
        }
    }

    @Override
    protected void onDestroy()
    {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void bindText(@Nullable final String text)
    {
        handler.removeCallbacks(selfPoll);
        model = new LinkCardModel(text, LinkRouter::relationOf, LinkRouter::ownPublicKey, appActions);
        // KHANDAQ (APP-15 level 6): another link is a new card, drawn anew whole (render draws in place): the control
        // in the place of the focus is a new view and is given the focus, and TalkBack reads it as on a new screen.
        final String held = AirFocusKeep.keyNow(column);
        column.removeAllViews();
        render(held);
        if (model.link().isPerson() && LinkRouter.ownPublicKey() == null)
        {
            // Our own link cannot be told from another's until Tox gives our ID: ask again until it does.
            selfPollsLeft = SELF_POLLS;
            handler.postDelayed(selfPoll, SELF_POLL_MS);
        }
    }

    private void refresh()
    {
        model.refresh();
        render();
    }

    // ---- drawing ----

    private void render()
    {
        render(AirFocusKeep.keyNow(column));
    }

    /**
     * KHANDAQ (APP-13 a2, APP-15 level 6; docs/SPOKEN.md section 4): the card is drawn into a new column, which is laid
     * over the one shown in place (AirFocusKeep.redraw): a control that reads and looks as before stays as it is, with
     * the focus TalkBack or a keyboard held on it, and is not said again; a control that changed is drawn anew, and the
     * focus that stood on one of the controls ({@code held}, its key) goes to the control of the same key once it is
     * laid out (AirFocusKeep.restoreInPlace): Add gives it to Open chat, Show the ID to Hide the ID. The button and the
     * line of the relation are those that stand.
     */
    private void render(@Nullable final String held)
    {
        final LinearLayout drawn = new LinearLayout(this);
        drawn.setOrientation(LinearLayout.VERTICAL);
        actionButton = null;
        stateLine = null;
        final String forced = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_MESSAGE);
        final KhandaqLink.Decision decision = model.decision();
        if (forced != null && decision.action != KhandaqLink.Do.SHOW_CARD)
        {
            renderError(drawn, forced, true);
        }
        else if (decision.action == KhandaqLink.Do.SHOW_CARD)
        {
            renderCard(drawn, decision);
        }
        else
        {
            renderError(drawn, decision.message, false);
        }
        AirFocusKeep.redraw(column, drawn);
        actionButton = actionButton == null ? null : AirFocusKeep.standing(actionButton);
        stateLine = stateLine == null ? null : AirFocusKeep.standing(stateLine);
        AirFocusKeep.restoreInPlace(column, held);
    }

    /** The card of the link of a person or a group, drawn into {@code into}. */
    private void renderCard(@NonNull final LinearLayout into, final KhandaqLink.Decision decision)
    {
        final KhandaqLink.Result link = decision.link;
        final TextView name = AirScreenKit.text(this, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        // Plain text, never markup, isolated (docs/NAMES.md §6): the name keeps its own direction inside.
        name.setText(NameRules.isolate(shownName(decision)));
        ViewCompat.setAccessibilityHeading(name, true);
        TextView fromLink = null;
        if (KhandaqLink.NAME_FROM_LINK.equals(decision.nameFrom) && !TextUtils.isEmpty(link.displayName))
        {
            fromLink = AirScreenKit.note(this, getString(R.string.link_card_name_from_link));
        }
        final TextView label = AirScreenKit.text(this, R.style.TextAppearance_KQ_Mono, R.color.kq_ink_2);
        label.setTextDirection(View.TEXT_DIRECTION_LTR);
        label.setText(link.label);
        final String whole = link.isPerson() ? link.toxId : link.groupKey;
        final TextView id = AirScreenKit.text(this, R.style.TextAppearance_KQ_Mono, R.color.kq_ink);
        id.setTextDirection(View.TEXT_DIRECTION_LTR);
        id.setTextIsSelectable(true);
        id.setText(AirConversationModel.keyLines(whole, 4));
        id.setVisibility(idShown ? View.VISIBLE : View.GONE);
        final TextView toggle = AirScreenKit.button(this, getString(idShown ? R.string.link_card_hide_id
                                                                            : R.string.link_card_show_id), false);
        AirFocusKeep.mark(toggle, ID_KEY);
        toggle.setOnClickListener(v -> {
            idShown = !idShown;
            render();
        });
        final int status = statusLine(decision.state);
        stateLine = status == 0 ? null : AirScreenKit.body(this, getString(status));
        AirScreenKit.addSection(into, null, null, name, fromLink, label, AirScreenKit.leading(toggle), id, stateLine);

        if (decision.actions.isEmpty())
        {
            return;
        }
        final String action = decision.actions.get(0);
        final TextView button = AirScreenKit.button(this, getString(actionLabel(action, decision.state)), true);
        AirFocusKeep.mark(button, ACTION_KEY);
        button.setMaxLines(2);
        button.setEnabled(!model.busy());
        button.setOnClickListener(v -> onAction(action));
        actionButton = button;
        AirScreenKit.addSection(into, null, null, button);
        if (model.failure() != null)
        {
            // KHANDAQ (APP-15 level 6): shown as it stands, not said: onAction says it after the tap that brought it.
            AirUi.showUnder(button, model.failure(), true);
        }
    }

    /**
     * The words of a refusal, drawn into {@code into}; a look's (kind a) has no "Enter an ID yourself", which is for a
     * person's link.
     */
    private void renderError(@NonNull final LinearLayout into, @Nullable final String message, final boolean look)
    {
        final TextView words = AirScreenKit.body(this, getString(errorText(message)));
        words.setTextColor(AirUi.color(this, R.color.kq_ink));
        TextView button = null;
        if (KhandaqLink.MESSAGE_DAMAGED.equals(message) && !look)
        {
            button = AirScreenKit.button(this, getString(R.string.link_error_enter_id), true);
            button.setOnClickListener(v -> {
                startActivity(new Intent(this, AirNewContactActivity.class));
                finish();
            });
        }
        else if (KhandaqLink.MESSAGE_UPDATE.equals(message))
        {
            button = AirScreenKit.button(this, getString(R.string.link_error_update_app), true);
            button.setOnClickListener(v -> openStorePage());
        }
        AirScreenKit.addSection(into, null, null, words, button == null ? null : AirScreenKit.leading(button));
    }

    /**
     * The name on the card, cleaned by the names contract: ours, the contact's or the group's as this device shows
     * it, else the hint of the link (display_name, already sanitize_incoming_name / sanitize_display_text), else
     * "Contact #A1B2C3".
     */
    private String shownName(final KhandaqLink.Decision decision)
    {
        final KhandaqLink.Result link = decision.link;
        String name = null;
        if (KhandaqLink.NAME_FROM_OWN.equals(decision.nameFrom))
        {
            name = LinkNames.incoming(TRIFAGlobals.global_my_name);
            if (TextUtils.isEmpty(name))
            {
                name = getString(R.string.air_you);
            }
        }
        else if (KhandaqLink.NAME_FROM_LOCAL.equals(decision.nameFrom))
        {
            // display_name_from_friendlist cleans the contact's name (clean_friend_name); a group's name is text.
            name = link.isPerson() ? localContactName(link.publicKey)
                                   : LinkNames.displayText(GroupContactExchange.groupName(link.groupKey));
        }
        if (TextUtils.isEmpty(name))
        {
            name = link.displayName;
        }
        if (TextUtils.isEmpty(name))
        {
            name = getString(link.isPerson() ? R.string.link_card_contact_format : R.string.link_card_group_format,
                             link.label);
        }
        return name;
    }

    @Nullable
    private static String localContactName(final String publicKey)
    {
        final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(publicKey);
        return friend == null ? null : HelperFriend.display_name_from_friendlist(friend, publicKey);
    }

    @StringRes
    private static int statusLine(@Nullable final String state)
    {
        if (state == null)
        {
            return 0;
        }
        switch (state)
        {
            case KhandaqLink.STATE_SELF:
                return R.string.link_card_status_self;
            case KhandaqLink.STATE_BLOCKED:
                return R.string.link_card_status_blocked;
            case KhandaqLink.STATE_REQUEST_SENT:
                return R.string.link_card_status_request_sent;
            case KhandaqLink.STATE_REQUEST_RECEIVED:
                return R.string.link_card_status_request_received;
            default:
                return 0;
        }
    }

    /** The button's words: open_chat reads "Send a message" for a contact and "Open chat" while a request waits. */
    @StringRes
    static int actionLabel(final String action, @Nullable final String state)
    {
        if (KhandaqLink.ACTION_OPEN_CHAT.equals(action) && KhandaqLink.STATE_REQUEST_SENT.equals(state))
        {
            return R.string.link_card_open_chat;
        }
        switch (action)
        {
            case KhandaqLink.ACTION_UNBLOCK:
                return R.string.link_card_unblock;
            case KhandaqLink.ACTION_ACCEPT_REQUEST:
                return R.string.link_card_accept;
            case KhandaqLink.ACTION_ADD_CONTACT:
                return R.string.link_card_add;
            case KhandaqLink.ACTION_OPEN_GROUP:
                return R.string.link_card_group_open;
            case KhandaqLink.ACTION_JOIN_GROUP:
                return R.string.link_card_group_join;
            default:
                return R.string.link_card_send_message;
        }
    }

    @StringRes
    static int errorText(@Nullable final String message)
    {
        if (KhandaqLink.MESSAGE_DAMAGED.equals(message))
        {
            return R.string.link_error_damaged;
        }
        if (KhandaqLink.MESSAGE_UPDATE.equals(message))
        {
            return R.string.link_error_update;
        }
        return R.string.link_error_not_khandaq;
    }

    // ---- acting, by tap only ----

    private void onAction(final String action)
    {
        // The control the focus stood on at the tap, before Off can take a keyboard's from it.
        final String held = AirFocusKeep.keyNow(column);
        final TextView tapped = actionButton;
        if (tapped != null)
        {
            // Off from the tap until the result: a second tap cannot ask twice.
            tapped.setEnabled(false);
        }
        final boolean ran = model.tap(action);
        if (ran && (KhandaqLink.ACTION_OPEN_CHAT.equals(action) || KhandaqLink.ACTION_OPEN_GROUP.equals(action)))
        {
            finish();
            return;
        }
        if (tapped != null && !model.busy())
        {
            // KHANDAQ (APP-15 level 6): done at once (Add), so on again before the drawing: a button that reads as
            // before stays as it is, with TalkBack's focus on it, and a keyboard's, which Off took, comes back to it.
            tapped.setEnabled(true);
        }
        render(held);
        if (!ran)
        {
            return;
        }
        final String failure = model.failure();
        if (failure != null)
        {
            // KHANDAQ (APP-15 level 6): said once, after the drawing, under the button that stands; the drawings after
            // show it as it stands and do not say it again.
            AirUi.sayUnder(actionButton, failure, true);
            return;
        }
        final TextView line = stateLine;
        if (KhandaqLink.ACTION_ADD_CONTACT.equals(action) && line != null)
        {
            // KHANDAQ (APP-13 a2, docs/SPOKEN.md section 4): the line of the relation says "Request sent" once, as it
            // shows it, in place of an announcement: after the new drawing, whose first frame gives the focus back to
            // the control in Add's place (render), so the words come after that control's name.
            final SpokenOnce spoken = new SpokenOnce(line);
            line.post(() -> spoken.say(line.getText()));
        }
    }

    private void openStorePage()
    {
        // KHANDAQ (task 15): the one helper the update window opens the Play page with.
        StorePage.openPlay(this);
    }

    private final LinkCardModel.Actions appActions = new LinkCardModel.Actions()
    {
        @Nullable
        @Override
        public String addContact(final String toxId)
        {
            // The same request, with the same greeting, as New contact with an empty message.
            return HelperFriend.send_friend_request(toxId, AirNewContactModel.requestMessage(
                    "", getString(R.string.air_nc_greeting)));
        }

        @Override
        public void unblock(final String publicKey)
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a list that does not read, read again now, is said so.
            if (AirBlockList.unblockByThePerson(publicKey) == AirBlockList.Unblocked.NOT_READ)
            {
                toast(R.string.add_friend_failed_not_ready);
                return;
            }
            AirRepository.requestRefresh();
        }

        @Override
        public void acceptRequest(final String publicKey)
        {
            final AirRequestStore.Pending pending = AirRequestStore.find(publicKey);
            if (pending == null)
            {
                return;
            }
            if (pending.group != null)
            {
                // An offer from a member of a group: Requests accepts it the way it was made.
                AirBand.openRequests(LinkCardActivity.this);
                return;
            }
            // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): requests or marks that do not read, read again now, are said so.
            if (!AirFragment.acceptContactRequest(publicKey))
            {
                toast(R.string.add_friend_failed_not_ready);
            }
        }

        @Override
        public void openChat(final String publicKey)
        {
            // The key as the contact row has it, which the chat looks its friend number up by.
            final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(publicKey);
            FriendListHolder.show_messagelist_acticvity_for_friend(
                    LinkCardActivity.this, friend != null ? friend.tox_public_key_string : publicKey);
        }

        @Override
        public void openGroup(final String groupKey)
        {
            GroupListHolder.open_group_chat(LinkCardActivity.this, groupKey.toLowerCase(Locale.ROOT));
        }

        @Override
        public void joinGroup(final String groupKey, final LinkCardModel.JoinDone done)
        {
            // KHANDAQ (task 46): as iOS's card, Join a group with the key in it: the password, when the founder set
            // one, is asked there before anything is sent, and Join goes from there (docs/LINKS.md section 7,
            // docs/GROUP-SETTINGS.md section 4).
            done.done(false, null);
            AirJoinGroupActivity.open(LinkCardActivity.this, groupKey);
            finish();
        }
    };
}
