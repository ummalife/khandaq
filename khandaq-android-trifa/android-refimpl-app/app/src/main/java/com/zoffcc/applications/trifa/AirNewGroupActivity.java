package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.TextViewCompat;

import com.zoffcc.applications.sorm.FriendList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, E15): New group as one screen instead of two steps, as AirNewGroupController on iOS
 * and design/DESIGN.md "Groups on the phone". The name (one line, up to 48 bytes, not changeable later),
 * who can join with what each choice means, the contacts to invite, and "Create group" on a bar
 * above the keyboard with the reason it waits. The group is named and closed as the founder chose before
 * it exists; a password stays in the group settings.
 */
public final class AirNewGroupActivity extends AirScreenActivity
{
    /**
     * Whether "By invitation only" is chosen when the screen opens. KHANDAQ (0.2.56): false unless the caller asks
     * for it. toxcore never announces a private group, so its key lets nobody in: testers created one, handed out
     * its key and could not join it from any device. A new group is open; invitation only is the founder's choice.
     */
    static final String EXTRA_INVITE_ONLY = "org.khandaq.messenger.NEW_GROUP_INVITE_ONLY";
    /**
     * KHANDAQ (X-1, 12.12.2026): a contact chosen when the screen opens: To new group in the menu of their row
     * (docs/MESSAGE-MENU.md 5.1, the desktop's newGroupRequested).
     */
    static final String EXTRA_CHOSEN_KEY = "org.khandaq.messenger.NEW_GROUP_CHOSEN_KEY";

    /** The search over the contacts shows from this many contacts on, as on iOS. */
    private static final int SEARCH_FROM = 8;
    private static final String STATE_INVITE_ONLY = "air_ng_invite_only";
    private static final String STATE_CHOSEN = "air_ng_chosen";

    private EditText nameField;
    private EditText searchField;
    /** The kit's search (the shared field): shown from SEARCH_FROM contacts, its words as before. */
    private View searchRoot;
    /** Who can join, as the kit's option row (redesign v2, C06), and what the value shown means under it. */
    private AirSettingRow privacyRow;
    private TextView privacyNote;
    private LinearLayout plate;
    private TextView emptyNote;
    private TextView create;
    private TextView why;

    private boolean inviteOnly = false;
    /** The chosen contacts by key: a friend number is only a slot of this session. */
    private final Set<String> chosen = new LinkedHashSet<>();
    private List<AirGroupModel.InviteCandidate> candidates = new ArrayList<>();
    /** The contacts the search shows, in the order of the list. */
    private final List<AirInviteRow> rows = new ArrayList<>();
    /** KHANDAQ (GRP-01): a lift of the first contact waits for the next draw of the column. */
    private boolean liftPending = false;
    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md): who is online now. The rows follow it in their places while the
     * screen shows; the order is by who was online when it opened, so nothing moves while the person chooses.
     */
    private AirContactReach reach = AirContactReach.unread(AirNetworkActivity.stateNow());
    private final Consumer<AirContactReach> followReach = now -> {
        reach = now;
        for (final AirInviteRow row : rows)
        {
            row.show(now);
        }
    };

    /** Opens the screen with "By invitation only" or "Open to anyone with the group key" chosen. */
    static void open(final Context context, final boolean inviteOnly)
    {
        open(context, inviteOnly, null);
    }

    /** As {@link #open(Context, boolean)}, with the contact of {@code chosenKey} chosen to be invited. */
    static void open(final Context context, final boolean inviteOnly, @Nullable final String chosenKey)
    {
        final Intent intent = new Intent(context, AirNewGroupActivity.class);
        intent.putExtra(EXTRA_INVITE_ONLY, inviteOnly);
        if (chosenKey != null)
        {
            intent.putExtra(EXTRA_CHOSEN_KEY, chosenKey);
        }
        context.startActivity(intent);
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_new_group_title;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        inviteOnly = getIntent().getBooleanExtra(EXTRA_INVITE_ONLY, false);
        final String asked = getIntent().getStringExtra(EXTRA_CHOSEN_KEY);
        if (savedInstanceState == null && asked != null)
        {
            // The keys of the candidates are upper case (AirGroupModel.InviteCandidate).
            chosen.add(asked.trim().toUpperCase(Locale.ROOT));
        }
        if (savedInstanceState != null)
        {
            inviteOnly = savedInstanceState.getBoolean(STATE_INVITE_ONLY, inviteOnly);
            final String[] kept = savedInstanceState.getStringArray(STATE_CHOSEN);
            if (kept != null)
            {
                chosen.addAll(Arrays.asList(kept));
            }
        }
        candidates = loadCandidates();
        // Only those who can be invited stay chosen: a contact may have been removed meanwhile.
        final Set<String> invitable = new LinkedHashSet<>();
        for (final AirGroupModel.InviteCandidate candidate : candidates)
        {
            if (candidate.canInvite())
            {
                invitable.add(candidate.publicKey);
            }
        }
        chosen.retainAll(invitable);

        buildName();
        buildPrivacy();
        buildInvite();
        buildCreateBar();
        updateChoice();
        reloadList();
        updateButton();
        if (savedInstanceState == null)
        {
            nameField.requestFocus();
        }
        // KHANDAQ (GRP-01): the column grows shorter as the keyboard comes and as the line under the button comes back.
        findViewById(R.id.air_screen_scroll).addOnLayoutChangeListener(
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                    if (bottom - top != oldBottom - oldTop)
                    {
                        liftBeforeNextDraw(v);
                    }
                });
    }

    /**
     * KHANDAQ (GRP-01): {@link #keepFirstRowWhole} before the next draw of {@code column}, in the same pass as the
     * layout that changed its height and after the whole screen is laid out, the bar too: the first draw of a new
     * height already has the first contact whole. A Runnable posted from the layout ran only after that draw, which
     * showed the contact cut. One listener at a time; it takes itself off and is free to be set again before it asks
     * the rule, so a change of height the lift brings sets it again. scrollBy takes effect at once, so the draw goes
     * on with the lift in it.
     */
    private void liftBeforeNextDraw(final View column)
    {
        if (liftPending)
        {
            return;
        }
        liftPending = true;
        column.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener()
        {
            @Override
            public boolean onPreDraw()
            {
                column.getViewTreeObserver().removeOnPreDrawListener(this);
                liftPending = false;
                keepFirstRowWhole();
                return true;
            }
        });
    }

    /**
     * KHANDAQ (GRP-01): how far the column moves up, in pixels, so that the first contact to invite, which the bar
     * with Create group cuts while the keyboard is up, stands whole over it; all in the coordinates of the column.
     * By what the bar cuts, and only when the name field, what the keyboard came for, stays whole under the header
     * after it; else not at all. A column scrolled so far that the field is under the header is the person's own.
     */
    static int firstRowLift(final int rowBottom, final int fieldTop, final int shownTop, final int shownBottom)
    {
        final int cut = rowBottom - shownBottom;
        if (cut <= 0 || fieldTop - shownTop < cut)
        {
            return 0;
        }
        return cut;
    }

    /** KHANDAQ (GRP-01): the first contact whole over the bar, by {@link #firstRowLift}; a tapped one, AirInviteRow. */
    private void keepFirstRowWhole()
    {
        if (rows.isEmpty() || isFinishing())
        {
            return;
        }
        final ScrollView scroll = findViewById(R.id.air_screen_scroll);
        final int shownTop = scroll.getScrollY() + scroll.getPaddingTop();
        final int shownBottom = scroll.getScrollY() + scroll.getHeight() - scroll.getPaddingBottom();
        final Rect row = placeIn(scroll, rows.get(0).view);
        final Rect field = placeIn(scroll, nameField);
        final int lift = firstRowLift(row.bottom, field.top, shownTop, shownBottom);
        if (lift > 0)
        {
            scroll.scrollBy(0, lift);
        }
    }

    /** Where {@code view} stands in the column of {@code scroll}, in the coordinates of its scrolling. */
    private static Rect placeIn(final ScrollView scroll, final View view)
    {
        final Rect place = new Rect(0, 0, view.getWidth(), view.getHeight());
        scroll.offsetDescendantRectToMyCoords(view, place);
        return place;
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        AirRepository.watchReach(followReach);
    }

    @Override
    protected void onStop()
    {
        AirRepository.unwatchReach(followReach);
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(final Bundle outState)
    {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_INVITE_ONLY, inviteOnly);
        outState.putStringArray(STATE_CHOSEN, chosen.toArray(new String[0]));
    }

    // ---- the parts ----

    private void buildName()
    {
        // A name is written as the founder means it: no correction of a word the dictionary lacks.
        nameField = field(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                          | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, getString(R.string.air_new_group_name_placeholder));
        nameField.setId(R.id.air_ng_name_field);
        // KHANDAQ (redesign v2, C06): the words over the field are its label, not a section's heading.
        final TextView label = AirScreenKit.fieldLabel(this, getString(R.string.air_new_group_name), nameField);
        nameField.setSingleLine(true);
        nameField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        nameField.addTextChangedListener(new TextWatcher()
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
                updateButton();
            }
        });
        final LinearLayout section = AirScreenKit.addSection(column, null, getString(R.string.air_new_group_name_note),
                                                             nameField);
        section.addView(label, 0, AirScreenKit.matchWidth());
        ((LinearLayout.LayoutParams) nameField.getLayoutParams()).topMargin =
                getResources().getDimensionPixelSize(R.dimen.kq_space_8);
    }

    /**
     * Who can join, as in Group settings (redesign v2, C06): the kit's option row with its value and the arrow, which
     * offers the two choices; under it what the value shown means. No heading over it.
     */
    private void buildPrivacy()
    {
        final String[] choices = {getString(R.string.air_group_privacy_invite_only),
                                  getString(R.string.air_group_privacy_open)};
        privacyRow = new AirSettingRow(this, getString(R.string.air_new_group_privacy), true);
        privacyRow.setOnClickListener(v -> AirOptionChoice.show(this, R.string.air_new_group_privacy, choices,
                                                                inviteOnly ? 0 : 1, which -> {
                    inviteOnly = which == 0;
                    updateChoice();
                }));
        privacyNote = AirScreenKit.note(this, "");
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, privacyRow), privacyNote);
    }

    private void buildInvite()
    {
        // KHANDAQ (redesign v2, C06): the kit's search over the contacts, the shared field (AirQueryField).
        final AirQueryField query = AirQueryField.inflate(this, R.string.air_invite_search);
        searchField = query.input;
        searchField.setId(R.id.air_ng_search_field);
        searchRoot = query.root;
        searchRoot.setVisibility(candidates.size() < SEARCH_FROM ? View.GONE : View.VISIBLE);
        searchField.addTextChangedListener(new TextWatcher()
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
                reloadList();
            }
        });
        plate = AirScreenKit.plate(this);
        emptyNote = AirScreenKit.note(this, "");
        AirScreenKit.addSection(column, getString(R.string.air_group_invite),
                                getString(R.string.air_new_group_invite_note), searchRoot, plate, emptyNote);
    }

    private void buildCreateBar()
    {
        final LinearLayout bottom = findViewById(R.id.air_screen_bottom);
        why = AirScreenKit.note(this, "");
        create = AirScreenKit.button(this, getString(R.string.air_new_group_create), true);
        create.setOnClickListener(v -> createGroup());
        // TalkBack hears why the button is off as its hint, as on New contact.
        ViewCompat.setAccessibilityDelegate(create, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                if (!host.isEnabled() && why.getVisibility() == View.VISIBLE)
                {
                    info.setHintText(why.getText());
                }
            }
        });
        bottom.addView(create, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams whyParams = AirScreenKit.matchWidth();
        whyParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
        bottom.addView(why, whyParams);
        bottom.setVisibility(View.VISIBLE);
    }

    // ---- state ----

    private void updateChoice()
    {
        privacyRow.setValue(getString(inviteOnly ? R.string.air_group_privacy_invite_only
                                                 : R.string.air_group_privacy_open));
        privacyNote.setText(inviteOnly ? R.string.air_group_privacy_invite_only_note
                                       : R.string.air_group_privacy_open_note);
    }

    /** "Create group" waits for a name that fits; the line under it says why. */
    private void updateButton()
    {
        final String name = AirGroupModel.cleanName(String.valueOf(nameField.getText()));
        final String reason;
        if (name.isEmpty())
        {
            reason = getString(R.string.air_new_group_name_first);
        }
        else if (AirGroupModel.nameOverflow(name) > 0)
        {
            reason = getString(R.string.air_new_group_name_too_long);
        }
        else
        {
            reason = null;
        }
        create.setEnabled(reason == null);
        create.setText(chosen.isEmpty() ? getString(R.string.air_new_group_create)
                                        : getString(R.string.air_new_group_create_invite_format, chosen.size()));
        why.setText(reason);
        why.setVisibility(reason == null ? View.GONE : View.VISIBLE);
    }

    private void reloadList()
    {
        plate.removeAllViews();
        rows.clear();
        final String query = searchRoot.getVisibility() == View.VISIBLE ? String.valueOf(searchField.getText()) : "";
        final List<AirGroupModel.InviteCandidate> shown = AirGroupModel.arranged(candidates, query);
        for (int i = 0; i < shown.size(); i++)
        {
            if (i > 0)
            {
                plate.addView(rule());
            }
            final AirInviteRow row = new AirInviteRow(this, shown.get(i), chosen, this::updateButton);
            row.show(reach);
            rows.add(row);
            plate.addView(row.view, AirScreenKit.matchWidth());
        }
        plate.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
        final String note;
        if (candidates.isEmpty())
        {
            note = getString(R.string.air_invite_no_contacts);
        }
        else if (shown.isEmpty())
        {
            note = getString(R.string.air_invite_nobody_found);
        }
        else
        {
            note = null;
        }
        emptyNote.setText(note);
        emptyNote.setVisibility(note == null ? View.GONE : View.VISIBLE);
    }

    // ---- creating ----

    private void createGroup()
    {
        final String name = AirGroupModel.cleanName(String.valueOf(nameField.getText()));
        if (name.isEmpty() || AirGroupModel.nameOverflow(name) > 0)
        {
            updateButton();
            return;
        }
        create.setEnabled(false);
        final int privacy = inviteOnly ? ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value
                                       : ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PUBLIC.value;
        // The service lines the two old steps stored, so a group made here reads as one made there.
        // E21: a group that was not created is said under the button, not in a toast.
        final String[] failure = new String[1];
        final String created = HelperGroup.create_new_group_id(
                privacy, name, 0, inviteOnly ? R.string.add_private_group_failed : R.string.add_public_group_failed,
                HelperGroup.group_created_line(inviteOnly), null, text -> failure[0] = text);
        if (created == null)
        {
            updateButton();
            if (!TextUtils.isEmpty(failure[0]))
            {
                AirUi.sayOnLine(why, failure[0], true);
            }
            return;
        }
        final List<String> invite = new ArrayList<>();
        for (final AirGroupModel.InviteCandidate candidate : candidates)
        {
            if (candidate.canInvite() && chosen.contains(candidate.publicKey))
            {
                invite.add(candidate.publicKey);
            }
        }
        final int sent = invite.isEmpty() ? 0 : HelperGroup.invite_friends_to_new_group(created, invite);
        AirRepository.requestRefresh();
        GroupListHolder.open_group_chat(this, created);
        if (sent > 0)
        {
            HelperGeneric.display_toast(getResources().getQuantityString(R.plurals.air_invite_sent, sent, sent), false,
                                        300);
        }
        finish();
    }

    /** The contacts that can be asked: online ones are invited now, the others once online (KHANDAQ 0.2.60). */
    private List<AirGroupModel.InviteCandidate> loadCandidates()
    {
        final List<AirGroupModel.InviteCandidate> list = new ArrayList<>();
        try
        {
            for (final FriendList friend : TrifaToxService.orma.selectFromFriendList().is_relayNotEq(true).toList())
            {
                final String key = friend.tox_public_key_string;
                if (TextUtils.isEmpty(key) || HelperFriend.is_own_public_key(key) || FavoritesChatHelper.isFavoritesChat(
                        key) || AirBlockList.isBlocked(key))
                {
                    continue;
                }
                String name = HelperFriend.display_name_from_friendlist(friend, key);
                if (TextUtils.isEmpty(name))
                {
                    name = HelperFriend.contact_fallback_label(key);
                }
                list.add(new AirGroupModel.InviteCandidate(HelperFriend.tox_friend_by_public_key__wrapper(key), key, name,
                                                           AirRepository.friendReachRead(friend), false));
            }
        }
        catch (Throwable e)
        {
            HelperGeneric.logI("trifa.AirNewGroup", "loadCandidates:EE:" + e.getMessage());
        }
        return list;
    }

    // ---- rows ----

    private EditText field(final int inputType, final CharSequence hint)
    {
        final EditText field = new EditText(this);
        field.setInputType(inputType);
        TextViewCompat.setTextAppearance(field, R.style.TextAppearance_KQ_Body);
        field.setTextColor(AirUi.color(this, R.color.kq_ink));
        field.setHintTextColor(AirUi.color(this, R.color.kq_ink_3));
        field.setHint(hint);
        field.setBackgroundResource(R.drawable.air_bg_input);
        final int pad = getResources().getDimensionPixelSize(R.dimen.kq_space_12);
        field.setPaddingRelative(pad, pad, pad, pad);
        field.setMinHeight(getResources().getDimensionPixelSize(R.dimen.kq_size_target_android));
        field.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        field.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return field;
    }

    /** The hairline between rows of a plate, from the text's start as in the lists. */
    private View rule()
    {
        final View rule = new View(this);
        rule.setBackgroundColor(AirUi.color(this, R.color.kq_line));
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                                                                               getResources().getDimensionPixelSize(
                                                                                       R.dimen.kq_stroke_hairline));
        params.setMarginStart(getResources().getDimensionPixelSize(R.dimen.kq_space_16));
        rule.setLayoutParams(params);
        return rule;
    }
}
