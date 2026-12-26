package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

import java.util.List;

/**
 * KHANDAQ (redesign, E17; task 20, docs/DESIGN-my-profile.md): My profile, as ProfileMainController on iOS and the
 * desktop's AirYouPage. Who you are first: your photo at avatar-large with the camera that changes it, your name in
 * large type, the state of your node in short words (online, connecting, offline) after its dot, your status line;
 * four actions (Share profile, Copy link, Copy ID, Reset link, the one change of the antispam, in the danger
 * colours); then a compact card with the QR code of your link, which opens full screen. Then Details, closed: how
 * the node is linked (the Network screen's Link row) and the ID in its three named parts; Password and PIN; Log out
 * with what it means; deleting the profile from this device at the bottom, in the danger colour. The name and the
 * status are edited where they stand. Built from AirScreenKit as Settings is; ProfileContentFragment keeps the work
 * (pickers, saving, logging out) and answers the actions.
 */
final class AirYouScreen
{
    /** What the controls of the screen ask of the fragment that owns the profile. */
    interface Actions
    {
        /** The system share menu with "Add me on Khandaq: <link>". */
        void shareProfile();

        void copyLink();

        void copyId();

        /** A new antispam, asked first: old links, QR codes and the old ID stop taking requests, contacts stay. */
        void resetLink();

        void changePhoto(boolean hasPhoto);

        /** The name field lost the focus or Done was pressed; the text as it stands. */
        void commitName(String text);

        /** The status field lost the focus or Done was pressed; the text as it stands. */
        void commitStatus(String text);

        /** The state under the name: the Network screen, as the line under your name on Air. */
        void openNetwork();

        /** KHANDAQ (task 19C, CNT-11): the Status row: Online, Away or Busy to pick. */
        void chooseStatus();

        /** The card of the code: the code full screen, with your name under it. */
        void showQr(String link, @Nullable String name);

        void openSecurity();

        void logOut();

        void deleteProfile();
    }

    /** A Tox ID in hex digits: the public key, then the antispam, then the check. */
    private static final int KEY_DIGITS = 64;
    private static final int ANTISPAM_DIGITS = 8;
    static final int ID_DIGITS = 76;
    /** A name or a status wraps to this many lines and scrolls inside the field beyond them. */
    private static final int FIELD_MAX_LINES = 4;
    /** A label of an action tile in a row: two lines at most, no word broken. */
    static final int TILE_LINES = 2;

    /** What a field hands over when its editing ends. */
    private interface Commit
    {
        void commit(String text);
    }

    private final Context context;
    private final LinearLayout column;
    private final Actions actions;
    private final AirTileView photo;
    private final TextView photoNote;
    private final EditText nameField;
    /** KHANDAQ (docs/NAMES.md §3.3): the error of the name, under its field; the check of what is typed. */
    private final TextView nameError;
    private final OwnNameField nameCheck;
    /** The state of our node in words, under the name after its dot. */
    private final TextView presence;
    private final View presenceDot;
    private final LinearLayout presenceButton;
    private final EditText statusField;
    /** KHANDAQ (task 19C, CNT-11): Status, Online, Away or Busy, under the status line. */
    private final AirSettingRow ownStatusRow;
    private final Tile[] tiles;
    private final QrCard qrCard;
    private final View detailsRow;
    private final ImageView detailsChevron;
    private final LinearLayout parts;
    private final TextView connectionPart;
    private final TextView keyPart;
    private final TextView antispamPart;
    private final TextView checkPart;
    private boolean hasPhoto;
    private boolean detailsOpen;
    @Nullable
    private String shownId;
    /** What the QR code holds now: our link, with the name it was made with. */
    @Nullable
    private String shownQr;
    @Nullable
    private String shownName;
    @Nullable
    private ProfileTabAvatarHelper.OwnPhoto shownPhoto;
    @Nullable
    private String shownPhotoName;
    @Nullable
    private AirModel.NetworkState shownNetwork;

    AirYouScreen(final LinearLayout column, final Actions actions, final boolean passwordSet, final int lockFormat)
    {
        this.column = column;
        this.actions = actions;
        context = column.getContext();
        final Resources res = context.getResources();
        // Done in a field hands the focus here, so the field ends its editing without the first
        // focusable view of the window taking it; the column itself is nothing to TalkBack. Out of
        // touch mode (a hardware keyboard) Android would draw its focus highlight over the whole
        // column, so it has none.
        column.setFocusableInTouchMode(true);
        column.setDefaultFocusHighlightEnabled(false);
        column.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int pad16 = res.getDimensionPixelSize(R.dimen.kq_space_16);

        // 1. Who you are (redesign v2, the kit's profile): the photo in the kit's corners with the camera that changes
        // it at its corner, the name, the state of your node in words after its dot, your status line.
        photo = new AirTileView(context);
        photo.setLargeInitials(res.getDimension(R.dimen.kq_text_display));
        final FrameLayout photoButton = new FrameLayout(context);
        final int photoSide = res.getDimensionPixelSize(R.dimen.kq_size_avatar_large);
        photoButton.addView(photo, new FrameLayout.LayoutParams(photoSide, photoSide, Gravity.TOP | Gravity.START));
        final int action = res.getDimensionPixelSize(R.dimen.air_photo_action);
        photoButton.addView(AirScreenKit.photoAction(context, R.drawable.kq_ic_camera),
                            new FrameLayout.LayoutParams(action, action, Gravity.BOTTOM | Gravity.END));
        AirScreenKit.veilPhoto(photo, photoSide);
        photoButton.setClickable(true);
        photoButton.setFocusable(true);
        photoButton.setContentDescription(context.getString(R.string.air_you_photo) + SpokenJoin.of(context).sentences
                                          + context.getString(R.string.air_you_photo_hint));
        AirUi.markAsButton(photoButton);
        photoButton.setOnClickListener(v -> {
            endPhotoNote();
            actions.changePhoto(hasPhoto);
        });
        // The camera stands a little past the photo's corner, as on the first page.
        final int past = res.getDimensionPixelSize(R.dimen.kq_space_4);
        final FrameLayout photoPlace = new FrameLayout(context);
        photoPlace.addView(photoButton, new FrameLayout.LayoutParams(photoSide + past, photoSide + past,
                                                                     Gravity.CENTER_HORIZONTAL));
        // A name is not prose: no spell-check underlines and no word suggestions under it. The status
        // keeps them.
        nameField = field(R.string.air_you_name_placeholder, R.string.air_you_name, ToxVars.TOX_MAX_NAME_LENGTH,
                          InputType.TYPE_TEXT_VARIATION_PERSON_NAME | InputType.TYPE_TEXT_FLAG_CAP_WORDS
                          | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, actions::commitName);
        // KHANDAQ (tester #232, 18.12.2026; the kit's profile): the name 20 at 600, the pencil right after it.
        TextViewCompat.setTextAppearance(nameField, R.style.TextAppearance_KQ_Air_YouName);
        nameField.setTextColor(AirUi.color(context, R.color.kq_ink));
        nameField.setGravity(Gravity.CENTER);
        nameField.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        final HugRow nameRow = new HugRow(context, nameField,
                                          editGlyph(R.string.air_you_edit_name, v -> editName()));
        statusField = field(R.string.air_you_status_placeholder, R.string.air_you_status,
                            ToxVars.TOX_MAX_STATUS_MESSAGE_LENGTH, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
                            actions::commitStatus);
        // E21: a photo that could not be set is said here, under it, until the next try.
        photoNote = AirScreenKit.note(context, "");
        photoNote.setGravity(Gravity.CENTER_HORIZONTAL);
        photoNote.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        photoNote.setVisibility(View.GONE);
        nameError = AirScreenKit.note(context, "");
        nameError.setGravity(Gravity.CENTER_HORIZONTAL);
        nameError.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        nameError.setVisibility(View.GONE);
        nameCheck = OwnNameField.watch(nameField, new OwnNameField.Listener()
        {
            @Override
            public void onValid(final boolean valid)
            {
            }

            @Override
            public void onError(@Nullable final CharSequence error)
            {
                // An emptied field takes the name back when the editing ends: no error for it.
                if (error == null || nameField.getText().toString().trim().isEmpty())
                {
                    AirUi.endLine(nameError);
                }
                else
                {
                    AirUi.sayOnLine(nameError, error, false);
                }
            }
        });
        presence = AirScreenKit.text(context, R.style.TextAppearance_KQ_Label, R.color.kq_ink_2);
        presenceDot = new View(context);
        presenceButton = presencePill(presenceDot, presence);
        final FrameLayout presencePlace = new FrameLayout(context);
        presencePlace.addView(presenceButton, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                     ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                     Gravity.CENTER_HORIZONTAL));
        // The status a quiet line under the state of your node, centred, the pencil after it, as in the kit.
        statusField.setTextColor(AirUi.color(context, R.color.kq_ink_2));
        statusField.setGravity(Gravity.CENTER);
        statusField.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        final HugRow statusRow = new HugRow(context, statusField,
                                            editGlyph(R.string.air_you_edit_status, v -> editStatus()));
        // KHANDAQ (task 19C, CNT-11): your status for your contacts, as the desktop's Status menu has it, one row under
        // your status line; it opens the choice. Nothing sets Away by itself on a phone.
        ownStatusRow = new AirSettingRow(context, context.getString(R.string.air_you_own_status), true)
                .icon(R.drawable.kq_ic_circle_dot);
        ownStatusRow.setOnClickListener(v -> actions.chooseStatus());
        bindOwnStatus(OwnStatus.chosen());
        // KHANDAQ (tester #232, 18.12.2026; the kit's .id-center): the name, the state and the status line one tight
        // centred group under the photo, no room between them but their own lines'; the Status card under them.
        final LinearLayout who = stack(context, photoPlace, photoNote, nameRow, nameError, presencePlace,
                                       statusRow, AirScreenKit.plateOf(context, ownStatusRow));
        tighten(who, nameError, presencePlace, statusRow);
        final LinearLayout.LayoutParams cardParams =
                (LinearLayout.LayoutParams) who.getChildAt(who.getChildCount() - 1).getLayoutParams();
        cardParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);

        // 2. The four actions. KHANDAQ (links, task 11): Share profile, Copy link, Copy ID; KHANDAQ (task 20, F1,
        // F2): Reset link, the one change of the antispam, its glyph in the danger colour. Redesign v2: Share
        // profile is the filled one, as in the kit.
        tiles = new Tile[]{new Tile(context, R.drawable.kq_ic_share, R.string.link_share_profile, Tile.Tone.FILLED),
                           new Tile(context, R.drawable.kq_ic_link, R.string.link_copy, Tile.Tone.PLAIN),
                           new Tile(context, R.drawable.kq_ic_copy, R.string.air_you_copy, Tile.Tone.PLAIN),
                           new Tile(context, R.drawable.kq_ic_refresh, R.string.link_reset, Tile.Tone.DANGER)};
        tiles[0].setOnClickListener(v -> actions.shareProfile());
        tiles[1].setOnClickListener(v -> actions.copyLink());
        tiles[2].setOnClickListener(v -> actions.copyId());
        tiles[3].setOnClickListener(v -> actions.resetLink());
        final Tiles tileGrid = new Tiles(context, tiles);

        // 3. The card of the code: qr-compact, the whole code a tap away (D1, D2).
        qrCard = new QrCard(context);
        qrCard.setOnClickListener(v -> {
            if (shownQr != null)
            {
                actions.showQr(shownQr, shownName);
            }
        });
        // The phone order, or the card upright beside who you are where there is room (2.2).
        AirScreenKit.addSection(column, null, null, new Head(context, who, tileGrid, qrCard));

        // 4. Details and the protection of the profile on one plate, as the kit's: Details a row that opens the parts
        // under it on the same plate, closed on every opening; Password and PIN under them.
        parts = new LinearLayout(context);
        parts.setOrientation(LinearLayout.VERTICAL);
        parts.setPaddingRelative(pad16, res.getDimensionPixelSize(R.dimen.kq_space_4), pad16, pad16);
        // How our node is linked, in the words of the Network screen's Link row, in the language's direction.
        connectionPart = addConnectionPart(parts);
        keyPart = addPart(parts, R.string.air_you_part_key);
        antispamPart = addPart(parts, R.string.air_you_part_antispam);
        checkPart = addPart(parts, R.string.air_you_part_check);
        // Until Tox is up there is no ID: the parts say so.
        setPart(keyPart, R.string.air_you_part_key, null);
        setPart(antispamPart, R.string.air_you_part_antispam, null);
        setPart(checkPart, R.string.air_you_part_check, null);
        parts.setVisibility(View.GONE);
        detailsChevron = new ImageView(context);
        detailsRow = detailsRow(detailsChevron);
        final AirSettingRow security = new AirSettingRow(context, context.getString(R.string.air_you_security), true)
                .icon(R.drawable.kq_ic_key_round);
        security.setOnClickListener(v -> actions.openSecurity());
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(context, detailsRow, parts, security));

        // 5. Log out, with what it means under its words before it is pressed, and deleting the profile from this
        // device in the danger colour, on one plate at the bottom as the kit's, a hairline between them.
        // KHANDAQ (S2; docs/DESIGN-spaces.md 3.3): neither in the second space, as on iOS and the desktop: its lock
        // leaves it, and Delete this space in Settings > Privacy > Lock erases it.
        if (!Spaces.secondLive())
        {
            final AirSettingRow logout = new AirSettingRow(context, context.getString(R.string.air_you_logout), true)
                    .icon(R.drawable.kq_ic_log_out)
                    .detail(context.getString(logoutMeaning(passwordSet, lockFormat)));
            logout.setOnClickListener(v -> actions.logOut());
            final AirSettingRow delete = new AirSettingRow(context, context.getString(R.string.air_you_delete), true)
                    .icon(R.drawable.kq_ic_trash)
                    .danger();
            delete.setOnClickListener(v -> actions.deleteProfile());
            final LinearLayout leave = AirScreenKit.plateOf(context, logout);
            final View rule = new View(context);
            rule.setBackgroundColor(AirUi.color(context, R.color.kq_line));
            rule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            leave.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              res.getDimensionPixelSize(R.dimen.kq_stroke_hairline)));
            leave.addView(delete, AirScreenKit.matchWidth());
            AirScreenKit.addSection(column, null, null, leave);
        }

        bindNetwork(AirModel.NetworkState.CONNECTING);
        bindReady(false);
    }

    /**
     * What logging out means for this profile: with a password it waits for that password, which stands for the PIN of
     * a lock; without one, a lock on (lockFormat, AppLockHelper.lockFormat) asks for its PIN or its password before the
     * profile opens again (KHANDAQ, Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1), and with neither the
     * start screen leads back into it for anyone with the phone.
     */
    @StringRes
    static int logoutMeaning(final boolean passwordSet, final int lockFormat)
    {
        if (passwordSet)
        {
            return R.string.air_you_logout_message;
        }
        if (lockFormat < 0)
        {
            return R.string.air_you_logout_message_no_password;
        }
        return lockFormat == LockVault.FORMAT_PASSWORD ? R.string.air_you_logout_message_lock_password
                                                       : R.string.air_you_logout_message_pin;
    }

    /** KHANDAQ (task 20, F9): an ID the actions can use; before it exists they wait and the card says so. */
    static boolean idReady(@Nullable final String toxId)
    {
        return toxId != null && toxId.length() >= ID_DIGITS;
    }

    /**
     * The pill's words (D6): online, connecting (a restricted network too, as elsewhere in NET-01) or offline. How the
     * node is linked is said in Details, by {@link AirNetworkActivity#linkOf}.
     */
    @StringRes
    static int presenceOf(final AirModel.NetworkState network)
    {
        switch (network)
        {
            case DIRECT:
            case RELAY:
                return R.string.air_you_presence_online;
            case OFFLINE:
                return R.string.air_you_presence_offline;
            case CONNECTING:
            case RESTRICTED:
            default:
                // The title of the Network screen for connecting, as it is.
                return R.string.air_network_title_connecting;
        }
    }

    /** The colour of the dot of the state of your node, as in the "you" block of Air (D6). */
    @ColorRes
    static int dotColor(final AirModel.NetworkState network)
    {
        switch (network)
        {
            case DIRECT:
            case RELAY:
                return R.color.kq_live;
            case OFFLINE:
                return R.color.kq_danger;
            case CONNECTING:
            case RESTRICTED:
            default:
                return R.color.kq_ink_3;
        }
    }

    /** The colour of the words of the state of your node: live while online, as the kit's profile; else ink-2. */
    @ColorRes
    static int wordsColor(final AirModel.NetworkState network)
    {
        return network == AirModel.NetworkState.DIRECT || network == AirModel.NetworkState.RELAY ? R.color.kq_live
                                                                                                 : R.color.kq_ink_2;
    }

    /** E21: why the photo did not change, under the photo in the danger colour. */
    void sayPhotoFailure(final CharSequence text)
    {
        AirUi.sayOnLine(photoNote, text, true);
    }

    void endPhotoNote()
    {
        AirUi.endLine(photoNote);
    }

    /** The QR code and the three parts of the ID; null until Tox is up and there is an ID to show. */
    void bindId(@Nullable final String toxId)
    {
        if (TextUtils.equals(toxId, shownId))
        {
            return;
        }
        shownId = toxId;
        if (!idReady(toxId))
        {
            // No QR at all rather than a placeholder someone could scan.
            shownQr = null;
            qrCard.code.setText(null);
            setPart(keyPart, R.string.air_you_part_key, null);
            setPart(antispamPart, R.string.air_you_part_antispam, null);
            setPart(checkPart, R.string.air_you_part_check, null);
            bindReady(false);
            return;
        }
        drawQr();
        final String id = toxId.toUpperCase(java.util.Locale.ROOT);
        setPart(keyPart, R.string.air_you_part_key, id.substring(0, KEY_DIGITS));
        setPart(antispamPart, R.string.air_you_part_antispam, id.substring(KEY_DIGITS, KEY_DIGITS + ANTISPAM_DIGITS));
        setPart(checkPart, R.string.air_you_part_check, id.substring(KEY_DIGITS + ANTISPAM_DIGITS, ID_DIGITS));
        bindReady(true);
    }

    /** Whether there is an ID to share, copy and show: More asks it for Show QR code. */
    boolean idReady()
    {
        return idReady(shownId) && shownQr != null;
    }

    boolean hasPhoto()
    {
        return hasPhoto;
    }

    /** KHANDAQ (task 20, F9): before the ID the four actions are off and the card says the ID is loading. */
    private void bindReady(final boolean ready)
    {
        for (final Tile tile : tiles)
        {
            tile.setEnabled(ready);
        }
        qrCard.setEnabled(ready);
        qrCard.hint.setText(ready ? R.string.air_you_qr_scan : R.string.myid_not_ready);
        qrCard.bigger.setVisibility(ready ? View.VISIBLE : View.GONE);
        qrCard.setContentDescription(context.getString(R.string.air_you_qr_title) + SpokenJoin.of(context).sentences
                                     + qrCard.hint.getText());
    }

    /**
     * KHANDAQ (links, task 11): the QR code holds our link (docs/LINKS.md §5), with our name as its hint; it is drawn
     * again when the ID or the name changes. A scanner of an older Khandaq still finds the ID in it.
     */
    private void drawQr()
    {
        final String link = OwnLink.of(shownId, shownName);
        if (link == null || link.equals(shownQr))
        {
            return;
        }
        shownQr = link;
        qrCard.code.setText(link);
    }

    /** The name and the status as Tox has them; a field being edited keeps what is typed in it. */
    void bindProfile(@Nullable final String name, @Nullable final String status)
    {
        setIfIdle(nameField, name);
        setIfIdle(statusField, status);
        shownName = name;
        drawQr();
        // The tile carries our initials under the photo: they follow the name.
        bindPhoto(shownPhoto, name);
    }

    /** Our photo over the ink tile with our initials, as in the "you" block of the Air screen. */
    void bindPhoto(@Nullable final ProfileTabAvatarHelper.OwnPhoto own, @Nullable final String name)
    {
        final String title = TextUtils.isEmpty(name) ? context.getString(R.string.air_you) : name;
        if (TextUtils.equals(title, shownPhotoName) && java.util.Objects.equals(own, shownPhoto)
            && hasPhoto == (own != null))
        {
            return;
        }
        photo.bind(AirTileView.Kind.ME, title, 0);
        photo.showPhoto(own != null);
        ProfileTabAvatarHelper.loadOwnPhotoInto(photo.photoView(), context, own);
        hasPhoto = own != null;
        shownPhoto = own;
        shownPhotoName = title;
    }

    /**
     * Redesign v2, the kit's "Delete the profile from this device?": our photo over the question, the tile of the head
     * (the photo, or our initials without one) at the hero's side, centred in a line of its own; a picture only, which
     * TalkBack leaves out: the question and its words say whose profile it is.
     */
    View photoHero(final String name)
    {
        final Resources res = context.getResources();
        final AirTileView hero = new AirTileView(context);
        hero.setLargeInitials(res.getDimension(R.dimen.kq_text_display));
        hero.bind(AirTileView.Kind.ME, name, 0);
        hero.showPhoto(shownPhoto != null);
        ProfileTabAvatarHelper.loadOwnPhotoInto(hero.photoView(), context, shownPhoto);
        hero.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        final int side = res.getDimensionPixelSize(R.dimen.kq_size_hero_disc);
        return AirScreenKit.centred(hero, side, side);
    }

    /** KHANDAQ (task 19C, CNT-11): the status the Status row shows. */
    void bindOwnStatus(final int status)
    {
        ownStatusRow.setValue(context.getString(OwnStatus.words(status)));
    }

    /**
     * KHANDAQ (task 20, D6, F5): the state of our own node in short words under the name, after its dot in the colours
     * of the "you" block, the words in live while online (the kit's profile); how it is linked in Details (the Network
     * screen's Link row).
     */
    void bindNetwork(final AirModel.NetworkState network)
    {
        if (network == shownNetwork)
        {
            return;
        }
        shownNetwork = network;
        final int color = AirUi.color(context, dotColor(network));
        presence.setText(presenceOf(network));
        presence.setTextColor(AirUi.color(context, wordsColor(network)));
        presenceButton.setContentDescription(presence.getText());
        connectionPart.setText(AirNetworkActivity.linkOf(network));
        ((View) connectionPart.getParent()).setContentDescription(
                context.getString(R.string.air_you_connection) + SpokenJoin.of(context).label
                + connectionPart.getText());
        final GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        presenceDot.setBackground(dot);
    }

    /** KHANDAQ (docs/NAMES.md §3.3): a name that was not kept says why, at once. */
    void showNameError()
    {
        nameCheck.showError();
    }

    /** More, Edit name, and the glyph after the name: the caret in the field, all of it chosen. */
    void editName()
    {
        edit(nameField);
    }

    /** More, Edit status, and the glyph after the status line. */
    void editStatus()
    {
        edit(statusField);
    }

    /** Details are closed on every opening of the screen. */
    void closeDetails()
    {
        setDetailsOpen(false);
    }

    /**
     * Ends the editing of a field, which commits it: Done, leaving the tab or the screen. A tap on the
     * screen outside the fields ends it the same way, since the column then takes the focus.
     */
    void finishEditing()
    {
        if (nameField.hasFocus() || statusField.hasFocus())
        {
            column.requestFocus();
        }
    }

    private void edit(final EditText field)
    {
        field.requestFocus();
        field.selectAll();
        final InputMethodManager keyboard = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null)
        {
            keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void hideKeyboard()
    {
        final InputMethodManager keyboard = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keyboard != null)
        {
            keyboard.hideSoftInputFromWindow(column.getWindowToken(), 0);
        }
    }

    private static void setIfIdle(final EditText field, @Nullable final String text)
    {
        final String next = text == null ? "" : text;
        if (!field.hasFocus() && !TextUtils.equals(field.getText(), next))
        {
            field.setText(next);
        }
    }

    /**
     * A field that keeps to what Tox carries and hands its text over when the editing ends, as AirYouField on iOS:
     * without a frame at rest, raised with an ink line while it has the focus (task 20, Editing).
     */
    private EditText field(@StringRes final int placeholder, @StringRes final int name, final int maxBytes,
                           final int textFlags, final Commit commit)
    {
        final Resources res = context.getResources();
        final EditText input = new EditText(context);
        input.setId(View.generateViewId());
        TextViewCompat.setTextAppearance(input, R.style.TextAppearance_KQ_Body);
        input.setTextColor(AirUi.color(context, R.color.kq_ink));
        input.setHintTextColor(AirUi.color(context, R.color.kq_ink_3));
        input.setHint(placeholder);
        input.setBackgroundResource(R.drawable.air_bg_field_quiet);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_8);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_4);
        input.setPaddingRelative(side, vertical, side, vertical);
        // KHANDAQ (tester #232): as tall as its lines, the row of the pencil a little taller (air_you_edit_target).
        input.setMinHeight(0);
        input.setMinimumHeight(0);
        input.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        // One paragraph: without the multi-line flag the text stays one line of Tox text and Enter stays
        // the Done action, but it wraps instead of scrolling sideways, so a long status or a large font
        // keeps the whole text, and the whole placeholder, in view.
        input.setInputType(InputType.TYPE_CLASS_TEXT | textFlags);
        input.setHorizontallyScrolling(false);
        input.setMaxLines(FIELD_MAX_LINES);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setFilters(new InputFilter[]{new AirUtf8Limit(maxBytes)});
        // KHANDAQ (tester #232, 18.12.2026): a TextView is as wide as its hint too, so with a short status the
        // placeholder kept the field the whole width and the pencil at the screen's edge. The hint shows only while
        // the field is empty; TalkBack keeps the field's name (below).
        final String placeholderWords = context.getString(placeholder);
        input.addTextChangedListener(new android.text.TextWatcher()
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
            public void afterTextChanged(final android.text.Editable s)
            {
                final CharSequence want = s.length() == 0 ? placeholderWords : null;
                if (!android.text.TextUtils.equals(want, input.getHint()))
                {
                    input.setHint(want);
                }
            }
        });
        // The heading over the field is gone: TalkBack still says what the field is.
        final String said = context.getString(name);
        ViewCompat.setAccessibilityDelegate(input, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setHintText(said);
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            // Enter on a hardware keyboard comes as IME_NULL with its key event; without this it
            // would move the focus on to the next field instead of ending the editing.
            final boolean enterKey = event != null && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                                                       || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER);
            if (actionId != EditorInfo.IME_ACTION_DONE && !enterKey)
            {
                return false;
            }
            finishEditing();
            return true;
        });
        input.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus)
            {
                return;
            }
            // The keyboard stays only when the focus went on to the other field.
            if (!nameField.hasFocus() && !statusField.hasFocus())
            {
                hideKeyboard();
            }
            commit.commit(input.getText().toString());
        });
        return input;
    }

    /**
     * The pencil after the name and the status (the kit's Edit glyph, ink-2): a button of a target's size around an
     * icon-small glyph.
     */
    private ImageView editGlyph(@StringRes final int said, final View.OnClickListener click)
    {
        final Resources res = context.getResources();
        final ImageView glyph = new ImageView(context);
        glyph.setImageResource(R.drawable.kq_ic_pencil);
        ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink_2)));
        glyph.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        final int icon = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        // KHANDAQ (tester #232): a target of 32 around the glyph, so its row is no taller than the group allows.
        final int target = res.getDimensionPixelSize(R.dimen.air_you_edit_target);
        final int pad = Math.max(0, (target - icon) / 2);
        glyph.setPadding(pad, pad, pad, pad);
        glyph.setMinimumWidth(target);
        glyph.setMinimumHeight(target);
        glyph.setContentDescription(context.getString(said));
        glyph.setBackgroundResource(R.drawable.air_fg_press_veil);
        AirUi.markAsButton(glyph);
        glyph.setOnClickListener(click);
        return glyph;
    }

    /**
     * The state of our node under the name, its dot before the words, on no ground as the kit's profile has it: a
     * button of a target's height that opens the Network screen (F5). The dot is a view of its own, so it stands at
     * the start in either direction.
     */
    private LinearLayout presencePill(final View dot, final TextView words)
    {
        final Resources res = context.getResources();
        final LinearLayout pill = new LinearLayout(context);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        final int dotSide = res.getDimensionPixelSize(R.dimen.kq_size_dot);
        final LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dotSide, dotSide);
        dotParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_6));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pill.addView(dot, dotParams);
        words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        pill.addView(words, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        pill.setForeground(context.getDrawable(R.drawable.air_fg_press_veil));
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_12);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_4);
        pill.setPaddingRelative(side, vertical, side, vertical);
        // KHANDAQ (tester #232): the state between the name and the status line, in the tight group of the kit.
        pill.setMinimumHeight(res.getDimensionPixelSize(R.dimen.air_you_edit_target));
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setClickable(true);
        pill.setFocusable(true);
        AirUi.markAsButton(pill);
        pill.setOnClickListener(v -> actions.openNetwork());
        return pill;
    }

    /**
     * Details, a disclosure closed at first, as a row of the kit's: the id-card glyph in the action colour, the words,
     * the chevron at the end, which turns when it opens the parts of the ID under it.
     */
    private View detailsRow(final ImageView chevron)
    {
        final Resources res = context.getResources();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android)
                             + res.getDimensionPixelSize(R.dimen.kq_space_8));
        // The background first, as AirSettingRow's: setting it resets the padding to its focus inset.
        row.setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_12);
        row.setPaddingRelative(side, vertical, side, vertical);
        final ImageView glyph = new ImageView(context);
        glyph.setImageResource(R.drawable.kq_ic_id_card);
        ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(AirUi.color(context, R.color.kq_accent)));
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int glyphSide = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        final LinearLayout.LayoutParams glyphParams = new LinearLayout.LayoutParams(glyphSide, glyphSide);
        glyphParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_12));
        row.addView(glyph, glyphParams);
        final TextView title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        title.setText(R.string.air_you_details);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        chevron.setImageResource(R.drawable.kq_ic_chevron_down);
        ImageViewCompat.setImageTintList(chevron, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink_3)));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int icon = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        final LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(icon, icon);
        chevronParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        row.addView(chevron, chevronParams);
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription(context.getString(R.string.air_you_details));
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(detailsOpen ? AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_COLLAPSE
                                           : AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_EXPAND);
            }

            @Override
            public boolean performAccessibilityAction(final View host, final int action,
                                                      final android.os.Bundle args)
            {
                if (action == AccessibilityNodeInfoCompat.ACTION_EXPAND
                    || action == AccessibilityNodeInfoCompat.ACTION_COLLAPSE)
                {
                    setDetailsOpen(action == AccessibilityNodeInfoCompat.ACTION_EXPAND);
                    return true;
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        row.setOnClickListener(v -> setDetailsOpen(!detailsOpen));
        return row;
    }

    private void setDetailsOpen(final boolean open)
    {
        detailsOpen = open;
        parts.setVisibility(open ? View.VISIBLE : View.GONE);
        detailsChevron.setRotation(open ? 180f : 0f);
    }

    /** The Connection part: its name, then its words in the language's direction (not the ID's left to right). */
    private TextView addConnectionPart(final LinearLayout plate)
    {
        final LinearLayout part = new LinearLayout(context);
        part.setOrientation(LinearLayout.VERTICAL);
        ViewCompat.setScreenReaderFocusable(part, true);
        final TextView caption = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        caption.setText(R.string.air_you_connection);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        part.addView(caption, AirScreenKit.matchWidth());
        final TextView value = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        value.setText(R.string.air_network_link_none);
        final LinearLayout.LayoutParams valueParams = AirScreenKit.matchWidth();
        valueParams.topMargin = context.getResources().getDimensionPixelSize(R.dimen.kq_space_2);
        part.addView(value, valueParams);
        plate.addView(part, AirScreenKit.matchWidth());
        return value;
    }

    private TextView addPart(final LinearLayout plate, @StringRes final int title)
    {
        final Resources res = context.getResources();
        final LinearLayout part = new LinearLayout(context);
        part.setOrientation(LinearLayout.VERTICAL);
        // TalkBack reads the name of the part and its digits as one.
        ViewCompat.setScreenReaderFocusable(part, true);
        final TextView caption = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        caption.setText(title);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        part.addView(caption, AirScreenKit.matchWidth());
        final TextView value = AirScreenKit.text(context, R.style.TextAppearance_KQ_Mono, R.color.kq_ink);
        // Left to right in every language, as the ID is typed and read out.
        value.setTextDirection(View.TEXT_DIRECTION_LTR);
        value.setTextIsSelectable(false);
        final LinearLayout.LayoutParams valueParams = AirScreenKit.matchWidth();
        valueParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        part.addView(value, valueParams);
        final LinearLayout.LayoutParams partParams = AirScreenKit.matchWidth();
        partParams.topMargin = plate.getChildCount() == 0 ? 0 : res.getDimensionPixelSize(R.dimen.kq_space_12);
        plate.addView(part, partParams);
        return value;
    }

    private void setPart(final TextView value, @StringRes final int title, @Nullable final String digits)
    {
        if (digits == null)
        {
            value.setText(R.string.myid_not_ready);
            value.setContentDescription(null);
            return;
        }
        value.setText(AirConversationModel.keyLines(digits, 4));
        value.setContentDescription(context.getString(title) + SpokenJoin.of(context).label
                                    + AirConversationModel.keyLines(digits, 0));
    }

    // ---- the rules of the arrangement, without views (tests) ----

    /** Parts one under the other, space-8 apart, as in a section of {@link AirScreenKit#addSection}. */
    /** No gap above {@code parts} in {@code stack}: they stand right under the part before them. */
    private static void tighten(final LinearLayout stack, final View... parts)
    {
        for (final View part : parts)
        {
            ((LinearLayout.LayoutParams) part.getLayoutParams()).topMargin = 0;
        }
    }

    private static LinearLayout stack(final Context context, final View... parts)
    {
        final LinearLayout stack = new LinearLayout(context);
        stack.setOrientation(LinearLayout.VERTICAL);
        final int gap = context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        for (final View part : parts)
        {
            final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.topMargin = stack.getChildCount() == 0 ? 0 : gap;
            stack.addView(part, params);
        }
        return stack;
    }

    /** Whether a label stands in {@code width} in {@code lines} lines at most, no word broken over two lines. */
    static boolean labelFits(final CharSequence label, final TextPaint paint, final int width, final int lines)
    {
        if (width <= 0)
        {
            return false;
        }
        for (final String word : label.toString().split("\\s+"))
        {
            if (!word.isEmpty() && paint.measureText(word) > width)
            {
                return false;
            }
        }
        final StaticLayout layout = StaticLayout.Builder.obtain(label, 0, label.length(), paint, width)
                                                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                                                        .setIncludePad(false)
                                                        .build();
        return layout.getLineCount() <= lines;
    }

    /** What decides whether the label of a tile stands in a width: {@link #labelFits} in the app. */
    interface LabelFit
    {
        boolean fits(int width);
    }

    /**
     * The columns of the four tiles in {@code width}: two, as the kit's profile has them, when every label stands in
     * its tile; else one a row, the glyph at the start and the label beside it (docs/DESIGN-my-profile.md 2.1, item 4).
     */
    static int tileColumns(final int width, final int gap, final int padding, final List<? extends LabelFit> labels)
    {
        final int inner = (width - gap) / 2 - 2 * padding;
        for (final LabelFit label : labels)
        {
            if (!label.fits(inner))
            {
                return 1;
            }
        }
        return 2;
    }

    // ---- the views of the screen ----

    /**
     * An action as the kit's profile draws it: its glyph over its label on a card, or at the start of it when the tiles
     * stand one a row. The filled one is the action colour under on-accent; the others carry their glyph in the action
     * colour, or in the danger colour for the one that cannot be taken back.
     */
    @SuppressLint("ViewConstructor")
    static final class Tile extends LinearLayout implements LabelFit
    {
        enum Tone
        {
            FILLED,
            PLAIN,
            DANGER
        }

        private final ImageView glyph;
        final TextView label;
        private final Tone tone;
        private boolean wide;
        /** Whether the shape of {@link #wide} is on the views yet: it changes them only when it changes. */
        private boolean shaped;

        Tile(final Context context, @DrawableRes final int icon, @StringRes final int words, final Tone tone)
        {
            super(context);
            this.tone = tone;
            final Resources res = context.getResources();
            if (tone == Tone.FILLED)
            {
                // Its own scrim, focus ring and the sunken ground while it waits for the ID.
                setBackgroundResource(R.drawable.air_bg_button_accent);
            }
            else
            {
                setBackgroundResource(R.drawable.air_bg_plate);
                setForeground(context.getDrawable(R.drawable.air_fg_press_veil_card));
            }
            setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_you_action));
            glyph = new ImageView(context);
            glyph.setImageResource(icon);
            glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int iconSide = res.getDimensionPixelSize(R.dimen.kq_size_icon);
            addView(glyph, new LayoutParams(iconSide, iconSide));
            // KHANDAQ (19.12.2026, main): as wide as its widest line, so one a row its glyph and words stand in the middle.
            label = new AirScreenKit.HugText(context);
            TextViewCompat.setTextAppearance(label, R.style.TextAppearance_KQ_Air_LabelStrong);
            label.setText(words);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            setContentDescription(context.getString(words));
            setClickable(true);
            setFocusable(true);
            AirUi.markAsButton(this);
            setWide(false);
            tint();
        }

        /**
         * One a row: the glyph and the label beside it, as many lines as it takes, the two in the middle of the card
         * (KHANDAQ, 19.12.2026, main: they stood at its start), as the button of My QR code's and the tiles two a row.
         */
        void setWide(final boolean oneRow)
        {
            if (shaped && wide == oneRow)
            {
                return;
            }
            shaped = true;
            wide = oneRow;
            final Resources res = getResources();
            final int s6 = res.getDimensionPixelSize(R.dimen.kq_space_6);
            final int s8 = res.getDimensionPixelSize(R.dimen.kq_space_8);
            final int s12 = res.getDimensionPixelSize(R.dimen.kq_space_12);
            setOrientation(oneRow ? HORIZONTAL : VERTICAL);
            setGravity(Gravity.CENTER);
            setPaddingRelative(oneRow ? s12 : s8, s12, oneRow ? s12 : s8, s12);
            final LayoutParams params = (LayoutParams) label.getLayoutParams();
            params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            params.weight = 0f;
            params.topMargin = oneRow ? 0 : s6;
            params.setMarginStart(oneRow ? s12 : 0);
            label.setLayoutParams(params);
            label.setGravity(Gravity.CENTER);
            label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            label.setMaxLines(oneRow ? Integer.MAX_VALUE : TILE_LINES);
        }

        boolean isWide()
        {
            return wide;
        }

        @Override
        public boolean fits(final int width)
        {
            return labelFits(label.getText(), label.getPaint(), width, TILE_LINES);
        }

        @Override
        public void setEnabled(final boolean enabled)
        {
            super.setEnabled(enabled);
            tint();
        }

        private void tint()
        {
            final Context context = getContext();
            final int words = !isEnabled() ? R.color.kq_ink_3 : tone == Tone.FILLED ? R.color.kq_on_accent
                                                                                    : R.color.kq_ink;
            final int glyphColor = !isEnabled() ? R.color.kq_ink_3 : tone == Tone.FILLED ? R.color.kq_on_accent
                                                                   : tone == Tone.DANGER ? R.color.kq_danger
                                                                                         : R.color.kq_accent;
            ImageViewCompat.setImageTintList(glyph, ColorStateList.valueOf(AirUi.color(context, glyphColor)));
            label.setTextColor(AirUi.color(context, words));
        }
    }

    /** The four tiles in two rows of two, or one a row, by {@link #tileColumns}. */
    @SuppressLint("ViewConstructor")
    static final class Tiles extends ViewGroup
    {
        private final Tile[] tiles;
        private final int gap;
        private int columns = 2;

        Tiles(final Context context, final Tile[] tiles)
        {
            super(context);
            this.tiles = tiles;
            gap = context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            for (final Tile tile : tiles)
            {
                addView(tile);
            }
        }

        int columns()
        {
            return columns;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int padding = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            columns = tileColumns(width, gap, padding, java.util.Arrays.asList(tiles));
            for (final Tile tile : tiles)
            {
                tile.setWide(columns == 1);
            }
            final int tileWidth = (width - (columns - 1) * gap) / columns;
            int height = 0;
            for (int row = 0; row * columns < tiles.length; row++)
            {
                int tallest = 0;
                for (int i = row * columns; i < Math.min(tiles.length, (row + 1) * columns); i++)
                {
                    tiles[i].measure(MeasureSpec.makeMeasureSpec(tileWidth, MeasureSpec.EXACTLY),
                                     MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                    tallest = Math.max(tallest, tiles[i].getMeasuredHeight());
                }
                // The tiles of a row stand as tall as the tallest of them.
                for (int i = row * columns; i < Math.min(tiles.length, (row + 1) * columns); i++)
                {
                    tiles[i].measure(MeasureSpec.makeMeasureSpec(tileWidth, MeasureSpec.EXACTLY),
                                     MeasureSpec.makeMeasureSpec(tallest, MeasureSpec.EXACTLY));
                }
                height += (row == 0 ? 0 : gap) + tallest;
            }
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            final int width = r - l;
            final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            int top = 0;
            for (int row = 0; row * columns < tiles.length; row++)
            {
                int tallest = 0;
                for (int i = row * columns; i < Math.min(tiles.length, (row + 1) * columns); i++)
                {
                    final Tile tile = tiles[i];
                    final int column = i % columns;
                    final int start = column * (tile.getMeasuredWidth() + gap);
                    final int left = rtl ? width - start - tile.getMeasuredWidth() : start;
                    tile.layout(left, top, left + tile.getMeasuredWidth(), top + tile.getMeasuredHeight());
                    tallest = Math.max(tallest, tile.getMeasuredHeight());
                }
                top += tallest + gap;
            }
        }
    }

    /** A card that can stand upright beside who you are: the code over its words (2.2). */
    interface UprightCard
    {
        /** The width of the card upright: the code and the padding round it. */
        int uprightWidth();

        void setUpright(boolean upright);
    }

    /**
     * The card of the code, one button: "My QR code" over "Scan to add me" and "Make bigger" at the start, the code at
     * qr-compact at the end; the words over the code, centred, when they do not stand beside it (large text, a narrow
     * place); the code over the words, centred, where the card stands upright beside who you are.
     */
    @SuppressLint("ViewConstructor")
    static final class QrCard extends LinearLayout implements UprightCard
    {
        enum Shape
        {
            BESIDE,
            STACKED,
            UPRIGHT
        }

        final TextView title;
        final TextView hint;
        /** The kit's "Make bigger" under the words, while there is a code to make bigger. */
        final TextView bigger;
        final AirQrView code;
        private final LinearLayout words;
        private Shape shape;
        private boolean upright;

        QrCard(final Context context)
        {
            super(context);
            final Resources res = context.getResources();
            setBackgroundResource(R.drawable.air_bg_plate);
            setForeground(context.getDrawable(R.drawable.air_fg_press_veil_card));
            final int pad = res.getDimensionPixelSize(R.dimen.kq_space_16);
            setPaddingRelative(pad, pad, pad, pad);
            words = new LinearLayout(context);
            words.setOrientation(VERTICAL);
            words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
            title.setText(R.string.air_you_qr_title);
            words.addView(title, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                  ViewGroup.LayoutParams.WRAP_CONTENT));
            hint = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
            final LayoutParams hintParams = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT);
            hintParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
            words.addView(hint, hintParams);
            // What a tap on the card does, in the action colour after its glyph, as the kit's card has it; for the
            // eye only, TalkBack hears the card's own hint.
            bigger = AirScreenKit.text(context, R.style.TextAppearance_KQ_Label, R.color.kq_accent);
            bigger.setText(R.string.air_you_qr_bigger);
            final Drawable glyph = context.getDrawable(R.drawable.kq_ic_maximize_2).mutate();
            final int glyphSide = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
            glyph.setBounds(0, 0, glyphSide, glyphSide);
            glyph.setTint(AirUi.color(context, R.color.kq_accent));
            bigger.setCompoundDrawablesRelative(glyph, null, null, null);
            bigger.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.kq_space_6));
            bigger.setGravity(Gravity.CENTER_VERTICAL);
            final LayoutParams biggerParams = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT);
            biggerParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_6);
            words.addView(bigger, biggerParams);
            addView(words);
            code = new AirQrView(context);
            code.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(code);
            setClickable(true);
            setFocusable(true);
            AirUi.markAsButton(this, context.getString(R.string.air_you_qr_opens));
            arrange(Shape.BESIDE);
        }

        boolean beside()
        {
            return shape == Shape.BESIDE;
        }

        Shape shape()
        {
            return shape;
        }

        @Override
        public int uprightWidth()
        {
            code.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                         MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            return code.getMeasuredWidth() + getPaddingStart() + getPaddingEnd();
        }

        @Override
        public void setUpright(final boolean upright)
        {
            this.upright = upright;
        }

        private void arrange(final Shape next)
        {
            if (next == shape)
            {
                return;
            }
            shape = next;
            final Resources res = getResources();
            final boolean besideNow = next == Shape.BESIDE;
            setOrientation(besideNow ? HORIZONTAL : VERTICAL);
            setGravity(besideNow ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
            // Upright the code comes first, the words under it; else the words first.
            final boolean codeFirst = next == Shape.UPRIGHT;
            if ((indexOfChild(code) == 0) != codeFirst)
            {
                removeView(code);
                addView(code, codeFirst ? 0 : getChildCount());
            }
            final int gap = res.getDimensionPixelSize(R.dimen.kq_space_16);
            final LayoutParams wordsParams = besideNow
                                             ? new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                                             : new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                ViewGroup.LayoutParams.WRAP_CONTENT);
            if (codeFirst)
            {
                wordsParams.topMargin = gap;
            }
            words.setLayoutParams(wordsParams);
            final int alignment = besideNow ? View.TEXT_ALIGNMENT_VIEW_START : View.TEXT_ALIGNMENT_CENTER;
            title.setTextAlignment(alignment);
            hint.setTextAlignment(alignment);
            ((LayoutParams) bigger.getLayoutParams()).gravity = besideNow ? Gravity.START : Gravity.CENTER_HORIZONTAL;
            final LayoutParams codeParams = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT);
            if (besideNow)
            {
                codeParams.setMarginStart(gap);
            }
            else if (!codeFirst)
            {
                codeParams.topMargin = gap;
            }
            code.setLayoutParams(codeParams);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            if (upright)
            {
                arrange(Shape.UPRIGHT);
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            final Resources res = getResources();
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            code.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                         MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            final int room = width - getPaddingStart() - getPaddingEnd() - code.getMeasuredWidth()
                             - res.getDimensionPixelSize(R.dimen.kq_space_16);
            boolean fits = room >= res.getDimensionPixelSize(R.dimen.kq_space_64);
            if (fits)
            {
                words.measure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.EXACTLY),
                              MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                fits = words.getMeasuredHeight() <= code.getMeasuredHeight()
                       && labelFits(title.getText(), title.getPaint(), room, Integer.MAX_VALUE)
                       && labelFits(hint.getText(), hint.getPaint(), room, Integer.MAX_VALUE);
            }
            arrange(fits ? Shape.BESIDE : Shape.STACKED);
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /**
     * Who you are, the four actions and the card of the code (docs/DESIGN-my-profile.md 2.1, 2.2). Under
     * {@link #besideRoom} of width they stand in the phone order, one under the other: who you are, space-24, the
     * actions, space-8, the card. From it the card stands upright at the end beside who you are, space-32 between
     * them, and the actions run under both. One rule for every width: a phone turned on its side, a tablet.
     */
    @SuppressLint("ViewConstructor")
    static final class Head extends ViewGroup
    {
        private final View who;
        private final View actions;
        private final View card;
        private final UprightCard upright;
        private final int room;
        private final int sectionGap;
        private final int gap;
        private final int sideGap;
        private boolean wide;

        <T extends View & UprightCard> Head(final Context context, final View who, final View actions, final T card)
        {
            super(context);
            final Resources res = context.getResources();
            this.who = who;
            this.actions = actions;
            this.card = card;
            upright = card;
            room = besideRoom(res);
            sectionGap = res.getDimensionPixelSize(R.dimen.kq_space_24);
            gap = res.getDimensionPixelSize(R.dimen.kq_space_8);
            sideGap = res.getDimensionPixelSize(R.dimen.kq_space_32);
            addView(who);
            addView(actions);
            addView(card);
        }

        /** The room from which the card stands beside who you are: list-column, space-32, the card of qr-compact. */
        static int besideRoom(final Resources res)
        {
            return res.getDimensionPixelSize(R.dimen.kq_size_list_column)
                   + res.getDimensionPixelSize(R.dimen.kq_space_32)
                   + res.getDimensionPixelSize(R.dimen.kq_size_qr_compact)
                   + 2 * res.getDimensionPixelSize(R.dimen.kq_space_16);
        }

        boolean wide()
        {
            return wide;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            final int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            wide = width >= room;
            upright.setUpright(wide);
            final int height;
            if (wide)
            {
                final int cardWidth = Math.min(upright.uprightWidth(), width);
                card.measure(MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY), free);
                who.measure(MeasureSpec.makeMeasureSpec(Math.max(0, width - cardWidth - sideGap), MeasureSpec.EXACTLY),
                            free);
                actions.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), free);
                height = Math.max(who.getMeasuredHeight(), card.getMeasuredHeight()) + sectionGap
                         + actions.getMeasuredHeight();
            }
            else
            {
                final int exactly = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
                who.measure(exactly, free);
                actions.measure(exactly, free);
                card.measure(exactly, free);
                height = who.getMeasuredHeight() + sectionGap + actions.getMeasuredHeight() + gap
                         + card.getMeasuredHeight();
            }
            setMeasuredDimension(width, height);
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            final int width = r - l;
            if (wide)
            {
                final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                final int whoLeft = rtl ? width - who.getMeasuredWidth() : 0;
                who.layout(whoLeft, 0, whoLeft + who.getMeasuredWidth(), who.getMeasuredHeight());
                final int cardLeft = rtl ? 0 : width - card.getMeasuredWidth();
                card.layout(cardLeft, 0, cardLeft + card.getMeasuredWidth(), card.getMeasuredHeight());
                final int top = Math.max(who.getMeasuredHeight(), card.getMeasuredHeight()) + sectionGap;
                actions.layout(0, top, width, top + actions.getMeasuredHeight());
                return;
            }
            who.layout(0, 0, width, who.getMeasuredHeight());
            int top = who.getMeasuredHeight() + sectionGap;
            actions.layout(0, top, width, top + actions.getMeasuredHeight());
            top += actions.getMeasuredHeight() + gap;
            card.layout(0, top, width, top + card.getMeasuredHeight());
        }
    }

    /** The name in the middle, as wide as it is, and the edit glyph right after it. */
    @SuppressLint("ViewConstructor")
    static final class HugRow extends ViewGroup
    {
        private final View field;
        private final View glyph;

        HugRow(final Context context, final View field, final View glyph)
        {
            super(context);
            this.field = field;
            this.glyph = glyph;
            addView(field);
            addView(glyph);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int width = MeasureSpec.getSize(widthMeasureSpec);
            // KHANDAQ (tester #232): the pencil at its target's size (editGlyph's minimum). Measured free, an
            // ImageView takes its drawable's own 24 plus the padding, so it stood 40 high with a 24 glyph, not the
            // kit's 16 in a 32.
            glyph.measure(glyphSpec(glyph.getMinimumWidth()), glyphSpec(glyph.getMinimumHeight()));
            field.measure(MeasureSpec.makeMeasureSpec(Math.max(0, width - glyph.getMeasuredWidth()),
                                                      MeasureSpec.AT_MOST),
                          MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            setMeasuredDimension(width, Math.max(field.getMeasuredHeight(), glyph.getMeasuredHeight()));
        }

        private static int glyphSpec(final int side)
        {
            return side > 0 ? MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
                            : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            final int height = b - t;
            final int both = field.getMeasuredWidth() + glyph.getMeasuredWidth();
            final int start = (r - l - both) / 2;
            final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            final View first = rtl ? glyph : field;
            final View second = rtl ? field : glyph;
            final int firstTop = (height - first.getMeasuredHeight()) / 2;
            first.layout(start, firstTop, start + first.getMeasuredWidth(), firstTop + first.getMeasuredHeight());
            final int secondLeft = start + first.getMeasuredWidth();
            final int secondTop = (height - second.getMeasuredHeight()) / 2;
            second.layout(secondLeft, secondTop, secondLeft + second.getMeasuredWidth(),
                          secondTop + second.getMeasuredHeight());
        }
    }
}
