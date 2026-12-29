package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, stage 2): the contact dossier (02-plan.md, screen 10), as AirDossierView on iOS. Redesign v2
 * (C08, W1): the kit's contact profile, a page over the whole conversation with its own bar; it slides in from the
 * end and back out, and with animations off it simply appears and goes. The way back of its bar, Open chat and the
 * back key close it.
 *
 * <p>This class only draws and animates: what the dossier says comes in {@link Content}, and every
 * action goes to the {@link Listener}, which is AirChatPanel.
 */
final class AirDossier
{
    interface Listener
    {
        void onDossierCloseRequested();

        /** KHANDAQ (sounds v2, 30.11): the row Notifications was tapped (rule 11). */
        void onDossierNotifications(View anchor);

        /** KHANDAQ (task 16, stage 3, part 2): the row Wallpaper was tapped: the screen of this chat's own. */
        void onDossierWallpaper();

        /** KHANDAQ (task 31): the row Auto-delete messages was tapped: the choices of the chat's timer. */
        void onDossierAutoDelete();

        void onDossierVerify();

        void onDossierUnverify();

        /** KHANDAQ (29.11.2026): "Copy ID" or "Copy key", as {@link Content#copyLabel} says. */
        void onDossierCopy();

        void onDossierShowQr();

        void onDossierRename();

        void onDossierFiles();

        void onDossierBlock();

        void onDossierRemove();

        /** KHANDAQ (task 19C, CNT-12): Clear history, which asks first. */
        void onDossierClearHistory();

        /** Redesign v2 (C08): Call on the profile page, as the header's phone. */
        void onDossierCall();

        /** Redesign v2 (C08): Video call on the profile page, as the header's camera. */
        void onDossierVideoCall();
    }

    /** Everything the dossier shows, in words ready for the screen. */
    static final class Content
    {
        final String name;
        /** Their own name when a nickname hides it, and their status, one per line; empty for none. */
        final String statusLines;
        final int tone;
        final ChatBubbleUiHelper.AvatarMeta photo;
        final AirConversationModel.LinkState link;
        /**
         * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): the words in place of Online and Offline while their
         * presence shows approximately, empty while our own node is not online; null while it is exact.
         */
        @Nullable
        final String approximately;
        final String initials;
        final String linkText;
        final String notifications;
        /** KHANDAQ (sounds v2, 30.11): the contact's muted_until. */
        final long mutedUntil;
        /** KHANDAQ (sounds v2, 30.11): the contact's own sound (rule 10). */
        final String chatSound;
        final String verification;
        final boolean verified;
        final String key;
        /** KHANDAQ (29.11.2026): "Copy ID" once their whole ID is known, "Copy key" until then. */
        final String copyLabel;
        /** The line beside "Copy key": their whole ID comes when they are online with an up-to-date Khandaq. */
        final boolean idLater;
        /**
         * KHANDAQ (task 16, stage 3, part 2): the value of the row Wallpaper: the chat's own wallpaper by the names of
         * the row of Appearance, or Same as all chats.
         */
        final String wallpaper;

        Content(final String name, final String statusLines, final int tone, final ChatBubbleUiHelper.AvatarMeta photo,
                final AirConversationModel.LinkState link,
                @Nullable final String approximately, final String linkText,
                final String notifications, final long mutedUntil,
                final String chatSound, final String verification,
                final boolean verified, final String key, final String copyLabel, final boolean idLater,
                final String wallpaper)
        {
            this.name = name == null ? "" : name;
            this.statusLines = statusLines == null ? "" : statusLines;
            this.tone = tone;
            this.photo = photo;
            this.link = link;
            this.approximately = approximately;
            this.initials = AirModel.Initials.from(this.name);
            this.linkText = linkText;
            this.notifications = notifications;
            this.mutedUntil = mutedUntil;
            this.chatSound = ChatSound.of(chatSound);
            this.verification = verification;
            this.verified = verified;
            this.key = key == null ? "" : key;
            this.copyLabel = copyLabel == null ? "" : copyLabel;
            this.idLater = idLater;
            this.wallpaper = wallpaper == null ? "" : wallpaper;
        }
    }

    /** From this system text size on, the pairs of buttons stack, as iOS does at the accessibility sizes. */
    private static final float STACK_FONT_SCALE = 1.3f;

    private final Activity activity;
    private final Listener listener;
    /** The conversation's own layout under the page: out of reach for TalkBack while the page is up. */
    private final View chatRoot;
    private final View root;
    private final ScrollView scroll;
    private final AirTileView tile;
    private final TextView name;
    private final TextView status;
    private final TextView presence;
    private final View rename;
    private final LinearLayout actionsTop;
    private final LinearLayout actionsBottom;
    private final View linkCard;
    private final TextView linkText;
    private final TextView push;
    /** KHANDAQ (sounds v2, 30.11): the value of the row Notifications, and its row. */
    private final TextView mute;
    private final View muteRow;
    /** KHANDAQ (task 16, stage 3, part 2): the value of the row Wallpaper, and its row. */
    private final TextView wallpaper;
    private final View wallpaperRow;
    /** KHANDAQ (task 31): the value of the row Auto-delete messages, and its row. */
    private final TextView autoDelete;
    private final View autoDeleteRow;
    /** KHANDAQ (task 31, section 11 rule 3): `waiting` or `unsupported` under the rows; gone once confirmed. */
    private final TextView autoDeleteNote;
    /** The muted_until the row shows, read again when the time passes. */
    private long shownMutedUntil = 0L;
    private String shownChatSound = ChatSound.DEFAULT;
    private final Runnable muteTick = this::showMute;
    private final TextView verifyText;
    private final View verify;
    private final View unverify;
    private final TextView key;
    private final LinearLayout keyButtons;
    private final View copy;
    private final TextView copyLabel;
    private final TextView copyNote;
    private final View qr;
    private final View block;
    private final View remove;

    private final Interpolator easeOut;
    private boolean open = false;
    private String photoKey = null;
    private String tileTitle = null;
    private boolean stacked = false;

    AirDossier(final Activity activity, final Listener listener)
    {
        this.activity = activity;
        this.listener = listener;
        // The page stands over the window's whole content, the conversation's header and composer included.
        final ViewGroup content = activity.findViewById(android.R.id.content);
        chatRoot = content.getChildAt(0);
        root = LayoutInflater.from(activity).inflate(R.layout.air_dossier, content, false);
        content.addView(root);
        scroll = root.findViewById(R.id.air_dossier_scroll);
        tile = root.findViewById(R.id.air_dossier_tile);
        name = root.findViewById(R.id.air_dossier_name);
        status = root.findViewById(R.id.air_dossier_status);
        presence = root.findViewById(R.id.air_dossier_presence);
        rename = root.findViewById(R.id.air_dossier_rename);
        actionsTop = root.findViewById(R.id.air_dossier_actions_top);
        actionsBottom = root.findViewById(R.id.air_dossier_actions_bottom);
        linkCard = root.findViewById(R.id.air_dossier_link_card);
        linkText = root.findViewById(R.id.air_dossier_link_text);
        push = root.findViewById(R.id.air_dossier_push);
        mute = root.findViewById(R.id.air_dossier_mute);
        muteRow = root.findViewById(R.id.air_dossier_mute_row);
        wallpaper = root.findViewById(R.id.air_dossier_wallpaper);
        wallpaperRow = root.findViewById(R.id.air_dossier_wallpaper_row);
        autoDelete = root.findViewById(R.id.air_dossier_autodelete);
        autoDeleteRow = root.findViewById(R.id.air_dossier_autodelete_row);
        autoDeleteNote = root.findViewById(R.id.air_dossier_autodelete_note);
        verifyText = root.findViewById(R.id.air_dossier_verify_text);
        verify = root.findViewById(R.id.air_dossier_verify);
        unverify = root.findViewById(R.id.air_dossier_unverify);
        key = root.findViewById(R.id.air_dossier_key);
        keyButtons = root.findViewById(R.id.air_dossier_key_buttons);
        copy = root.findViewById(R.id.air_dossier_copy);
        copyLabel = root.findViewById(R.id.air_dossier_copy_label);
        copyNote = root.findViewById(R.id.air_dossier_copy_note);
        qr = root.findViewById(R.id.air_dossier_qr);
        block = root.findViewById(R.id.air_dossier_block);
        remove = root.findViewById(R.id.air_dossier_remove);
        final View back = root.findViewById(R.id.air_dossier_back);
        final View openChat = root.findViewById(R.id.air_dossier_open_chat);
        final View call = root.findViewById(R.id.air_dossier_call);
        final View video = root.findViewById(R.id.air_dossier_video);
        final View files = root.findViewById(R.id.air_dossier_files);
        final View clear = root.findViewById(R.id.air_dossier_clear);
        easeOut = AnimationUtils.loadInterpolator(activity, R.interpolator.kq_ease_out);

        for (final View button : new View[]{openChat, call, video, files, verify, unverify, copy, qr, clear, block,
                                            remove})
        {
            AirUi.markAsButton(button);
        }
        back.setOnClickListener(v -> listener.onDossierCloseRequested());
        rename.setOnClickListener(v -> listener.onDossierRename());
        // KHANDAQ (task 56, PARITY APP-15, Android level 4): on a person's bars the page's bar is one: its ground, the
        // title in the bar's ink, the way back and Rename in its second ink on its plate. Nothing without bars.
        AirBars.ground(root.findViewById(R.id.air_dossier_bar), activity, AirBars.BAR);
        AirBars.text(root.findViewById(R.id.air_dossier_title), activity, AirBars.INK);
        AirBars.iconButton(root.findViewById(R.id.air_dossier_back), activity, AirBars.INK_2);
        AirBars.iconButton(root.findViewById(R.id.air_dossier_rename), activity, AirBars.INK_2);
        // Open chat is the conversation under the page.
        openChat.setOnClickListener(v -> listener.onDossierCloseRequested());
        call.setOnClickListener(v -> listener.onDossierCall());
        video.setOnClickListener(v -> listener.onDossierVideoCall());
        verify.setOnClickListener(v -> listener.onDossierVerify());
        unverify.setOnClickListener(v -> listener.onDossierUnverify());
        copy.setOnClickListener(v -> listener.onDossierCopy());
        qr.setOnClickListener(v -> listener.onDossierShowQr());
        files.setOnClickListener(v -> listener.onDossierFiles());
        block.setOnClickListener(v -> listener.onDossierBlock());
        remove.setOnClickListener(v -> listener.onDossierRemove());
        clear.setOnClickListener(v -> listener.onDossierClearHistory());

        // KHANDAQ (sounds v2, 30.11): the row Notifications says how things stand and opens Mute notifications.
        muteRow.setOnClickListener(v -> listener.onDossierNotifications(muteRow));
        // KHANDAQ (task 16, stage 3, part 2): the row Wallpaper says this chat's wallpaper and opens its screen.
        wallpaperRow.setOnClickListener(v -> listener.onDossierWallpaper());
        // KHANDAQ (task 31): the row Auto-delete messages says the chat's timer and opens its choices.
        autoDeleteRow.setOnClickListener(v -> listener.onDossierAutoDelete());

        // The cards clip their rows' pressed ground to their corners.
        for (final int card : new int[]{R.id.air_dossier_rows, R.id.air_dossier_danger_card})
        {
            root.findViewById(card).setClipToOutline(true);
        }
        // No insets of its own: the window's content, which the page stands in, already clears the status bar, the
        // navigation bar and the keyboard (ViewUtil.applyImeBottomInsets in MessageListActivity). Taking them again
        // left a band over the page's bar (W5).
        applyTextScale();
    }

    boolean isOpen()
    {
        return open;
    }

    // ---- content ----

    void bind(final Content content)
    {
        final Context context = activity;
        if (!TextUtils.equals(tileTitle, content.name) || tile.kind() != AirTileView.Kind.PERSON)
        {
            tileTitle = content.name;
            tile.setLargeInitials(context.getResources().getDimension(R.dimen.kq_text_display));
            tile.bind(AirTileView.Kind.PERSON, content.name, content.tone);
            photoKey = null;
        }
        final String nextPhotoKey = content.photo != null && content.photo.loadable
                                    ? content.photo.path + "/" + content.photo.filename + "@" + content.photo.updateTs
                                    : null;
        if (!TextUtils.equals(photoKey, nextPhotoKey))
        {
            photoKey = nextPhotoKey;
            if (nextPhotoKey != null)
            {
                tile.showPhoto(true);
                ChatBubbleUiHelper.load_peer_photo(context, content.photo, tile.photoView());
            }
            else
            {
                tile.showPhoto(false);
                try
                {
                    GlideApp.with(context).clear(tile.photoView());
                }
                catch (Exception ignored)
                {
                }
            }
        }

        name.setText(content.name);
        status.setText(content.statusLines);
        status.setVisibility(content.statusLines.isEmpty() ? View.GONE : View.VISIBLE);
        if (content.approximately == null)
        {
            showPresence(content.link != AirConversationModel.LinkState.NONE);
        }
        else
        {
            showApproximately(content.approximately);
        }

        // KHANDAQ (PRS-02): the link is not said of somebody approximate, up or not.
        linkCard.setVisibility(content.approximately == null ? View.VISIBLE : View.GONE);
        linkText.setText(content.linkText);

        push.setText(content.notifications);
        shownMutedUntil = content.mutedUntil;
        shownChatSound = content.chatSound;
        showMute();
        wallpaper.setText(content.wallpaper);
        wallpaperRow.setContentDescription(activity.getString(R.string.air_wallpaper_chat)
                                           + SpokenJoin.of(activity).parts + content.wallpaper);

        verifyText.setText(content.verification);
        verifyText.setContentDescription(context.getString(R.string.air_dossier_verify_title)
                                         + SpokenJoin.of(context).label + content.verification);
        verify.setVisibility(content.verified ? View.GONE : View.VISIBLE);
        unverify.setVisibility(content.verified ? View.VISIBLE : View.GONE);

        key.setText(AirConversationModel.keyLines(content.key, 4));
        key.setContentDescription(context.getString(R.string.air_dossier_key_title) + SpokenJoin.of(context).label
                                  + TextUtils.join(" ", AirConversationModel.keyGroups(content.key)));
        if (!content.copyLabel.isEmpty() && !TextUtils.equals(copyLabel.getText(), content.copyLabel))
        {
            copyLabel.setText(content.copyLabel);
        }
        copyNote.setVisibility(content.idLater ? View.VISIBLE : View.GONE);
        applyTextScale();
    }

    /**
     * Online with the live dot while the person is linked, by either way (the kit's id-online: how the link goes is
     * the card under it); Offline in the second ink otherwise.
     */
    private void showPresence(final boolean online)
    {
        presence.setText(online ? R.string.air_you_presence_online : R.string.air_you_presence_offline);
        presence.setTextColor(AirUi.color(activity, online ? R.color.kq_live : R.color.kq_ink_2));
        final Drawable dot = online ? AppCompatResources.getDrawable(activity, R.drawable.air_bg_dot) : null;
        presence.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
    }

    /** KHANDAQ (PRS-02): the approximate words in the second ink, without a dot; empty, the line keeps its height. */
    private void showApproximately(final String words)
    {
        presence.setText(words);
        presence.setTextColor(AirUi.color(activity, R.color.kq_ink_2));
        presence.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
    }

    /** At large system text sizes the pairs of buttons stack, as iOS does at the accessibility sizes. */
    private void applyTextScale()
    {
        final boolean next = activity.getResources().getConfiguration().fontScale >= STACK_FONT_SCALE;
        if (next == stacked && keyButtons.getOrientation() == (next ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL))
        {
            return;
        }
        stacked = next;
        stack(actionsTop, next);
        stack(actionsBottom, next);
        stack(keyButtons, next);
    }

    /** Side by side with a gap between them, or one above the other; the first child keeps no margin. */
    private void stack(final LinearLayout row, final boolean vertical)
    {
        row.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        final int gap = activity.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        for (int i = 0; i < row.getChildCount(); i++)
        {
            final View child = row.getChildAt(i);
            final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
            if (vertical)
            {
                lp.width = LinearLayout.LayoutParams.MATCH_PARENT;
                lp.weight = 0f;
            }
            else
            {
                lp.width = 0;
                lp.weight = 1f;
            }
            lp.setMarginStart(i > 0 && !vertical ? gap : 0);
            lp.topMargin = i > 0 && vertical ? gap : 0;
            child.setLayoutParams(lp);
        }
    }

    // ---- opening and closing ----

    void open()
    {
        if (open)
        {
            return;
        }
        open = true;
        root.animate().cancel();
        scroll.scrollTo(0, 0);
        root.setVisibility(View.VISIBLE);
        root.bringToFront();
        // The conversation under the page is out of reach, for touch and for TalkBack.
        chatRoot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        if (AirUi.reducedMotion())
        {
            root.setTranslationX(0f);
            root.setAlpha(1f);
            focusHeading();
            return;
        }
        // Slid in from the end of the line: from the right, or from the left in a right-to-left language.
        root.setAlpha(1f);
        root.setTranslationX(slideDistance());
        root.animate().translationX(0f).setInterpolator(easeOut)
            .setDuration(activity.getResources().getInteger(R.integer.kq_dur_reveal)).start();
        focusHeading();
    }

    /** Takes the page away; {@code animated} false at once (the screen is leaving). */
    void close(final boolean animated)
    {
        if (!open)
        {
            return;
        }
        open = false;
        root.animate().cancel();
        chatRoot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if (!animated || !root.isLaidOut() || AirUi.reducedMotion())
        {
            finishClose();
            return;
        }
        root.animate().translationX(slideDistance()).setInterpolator(easeOut)
            .setDuration(activity.getResources().getInteger(R.integer.kq_dur_layout))
            .withEndAction(this::finishCloseIfClosed).start();
    }

    private float slideDistance()
    {
        final float width = root.getWidth() > 0 ? root.getWidth()
                                                : activity.getResources().getDisplayMetrics().widthPixels;
        return root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? -width : width;
    }

    private void finishCloseIfClosed()
    {
        if (!open)
        {
            finishClose();
        }
    }

    private void finishClose()
    {
        root.animate().cancel();
        root.setVisibility(View.GONE);
        root.setTranslationX(0f);
        root.setAlpha(1f);
    }

    private void focusHeading()
    {
        name.post(() -> {
            if (open)
            {
                name.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            }
        });
    }

    /** The header announces what a tap on it does now. */
    static void describeToggle(final View view, final boolean isOpen)
    {
        ViewCompat.replaceAccessibilityAction(view, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                                              view.getContext().getString(isOpen ? R.string.air_dossier_close_hint
                                                                                 : R.string.air_chat_dossier_hint),
                                              null);
    }

    void release()
    {
        root.animate().cancel();
        mute.removeCallbacks(muteTick);
    }

    /**
     * KHANDAQ (task 31): the value of the row Auto-delete messages: "Off", "1 week"; under it the notice of our change
     * that the person has not sent back (section 11, rule 3), null for none.
     */
    void showAutoDelete(final String value, @Nullable final String notice)
    {
        autoDelete.setText(value);
        final boolean noticed = notice != null && !notice.isEmpty();
        autoDeleteNote.setText(noticed ? notice : "");
        autoDeleteNote.setVisibility(noticed ? View.VISIBLE : View.GONE);
        final String comma = SpokenJoin.of(autoDelete.getContext()).parts;
        autoDeleteRow.setContentDescription(autoDelete.getContext().getString(R.string.air_autodelete_title) + comma
                                            + value + (noticed ? comma + notice : ""));
    }

    /**
     * KHANDAQ (sounds v2, 30.11): the value of the row Notifications ("On", "Sound off", "Vibrate only", "Muted until
     * 18:30", "Muted"), shown
     * again at the earliest muted_until still ahead while the dossier is there (docs/SOUNDS.md, rule 11).
     */
    private void showMute()
    {
        mute.removeCallbacks(muteTick);
        final long now = ChatMute.nowSec();
        final String state = ChatMuteMenu.stateText(mute.getContext(), shownMutedUntil, shownChatSound, now);
        mute.setText(state);
        muteRow.setContentDescription(mute.getContext().getString(R.string.air_dossier_notifications_title)
                                      + SpokenJoin.of(mute.getContext()).parts + state);
        final long next = ChatMute.nextChange(now, java.util.Collections.singletonList(shownMutedUntil));
        if (next > 0L)
        {
            mute.postDelayed(muteTick, (next - now) * 1000L + 500L);
        }
    }
}
