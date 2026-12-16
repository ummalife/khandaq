package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.text.Spannable;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;

import com.amulyakhare.textdrawable.TextDrawable;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.mikepenz.iconics.IconicsDrawable;
import com.vanniktech.emoji.EmojiUtils;
import com.mikepenz.fontawesome_typeface_library.FontAwesome;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import de.hdodenhof.circleimageview.CircleImageView;


import static com.zoffcc.applications.trifa.HelperGeneric.dp2px;
import static com.zoffcc.applications.trifa.HelperGeneric.hash_to_bucket;
import static com.zoffcc.applications.trifa.HelperGeneric.normalize_chat_input_text;
import static com.zoffcc.applications.trifa.MainActivity.VFS_ENCRYPT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.FRIEND_AVATAR_FILENAME;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_my_toxid;
import static com.zoffcc.applications.trifa.ToxVars.TOX_PUBLIC_KEY_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_ONLY_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_EMOJI_SIZE;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

final class ChatBubbleUiHelper
{
    /**
     * KHANDAQ (#F5): a genuine friend avatar is loadable whenever we have a saved VFS path+file.
     * This USED to also reject FRIEND_AVATAR_FILENAME to hide auto-generated identicons — but
     * identicons are now disabled (Identicon.create_avatar_identicon_for_pubkey is a no-op) and
     * EVERY real received avatar is saved under exactly FRIEND_AVATAR_FILENAME (set_friend_avatar).
     * So that check suppressed exactly the real avatars → friends' photos never showed (placeholder
     * fallback). Drop it: a non-null pathname+filename now means a genuine saved avatar.
     */
    static boolean shouldLoadVfsAvatar(final FriendList friend)
    {
        return friend != null && friend.avatar_pathname != null && friend.avatar_filename != null;
    }

    private ChatBubbleUiHelper()
    {
    }

    static GradientDrawable create_incoming_bubble_drawable(final Context context)
    {
        return create_bubble_drawable(context, false);
    }

    static GradientDrawable create_outgoing_bubble_drawable(final Context context)
    {
        return create_bubble_drawable(context, true);
    }

    private static GradientDrawable create_bubble_drawable(final Context context, final boolean outgoing)
    {
        final float radius = context.getResources().getDimension(R.dimen.tg_bubble_radius);
        final float tail = context.getResources().getDimension(R.dimen.tg_bubble_tail_radius);
        final GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        if (outgoing)
        {
            shape.setCornerRadii(new float[]{radius, radius, radius, radius, tail, tail, radius, radius});
            shape.setColor(AirUi.color(context, R.color.kq_bubble_own));
        }
        else
        {
            shape.setCornerRadii(new float[]{radius, radius, radius, radius, radius, radius, tail, tail});
            shape.setColor(AirUi.color(context, R.color.kq_bubble_other));
            final int stroke = AirUi.color(context, R.color.kq_line);
            if (Color.alpha(stroke) > 0 && stroke != AirUi.color(context, R.color.kq_bubble_other))
            {
                shape.setStroke((int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1f,
                        context.getResources().getDisplayMetrics()), stroke);
            }
        }
        return shape;
    }

    static void apply_incoming_bubble(final ViewGroup container)
    {
        if (container == null)
        {
            return;
        }
        final Context context = container.getContext();
        container.setBackground(create_incoming_bubble_drawable(context));
        final int padH = (int) context.getResources().getDimension(R.dimen.tg_bubble_padding_h);
        final int padV = (int) context.getResources().getDimension(R.dimen.tg_bubble_padding_v);
        container.setPadding(padH, padV, padH, padV);
    }

    static void apply_outgoing_bubble(final ViewGroup container)
    {
        if (container == null)
        {
            return;
        }
        final Context context = container.getContext();
        container.setBackground(create_outgoing_bubble_drawable(context));
        final int padH = (int) context.getResources().getDimension(R.dimen.tg_bubble_padding_h);
        final int padV = (int) context.getResources().getDimension(R.dimen.tg_bubble_padding_v);
        container.setPadding(padH, padV, padH, padV);
    }

    /** File/image/video bubbles: theme background, no thick stroke; edge-to-edge for photos/videos. */
    static void apply_file_message_bubble(final ViewGroup container, final boolean outgoing,
                                            final boolean edgeToEdgeMedia)
    {
        if (container == null)
        {
            return;
        }

        final Context context = container.getContext();

        if (edgeToEdgeMedia)
        {
            container.setBackground(null);
            container.setPadding(0, 0, 0, 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
            {
                container.setClipToOutline(false);
                container.setOutlineProvider(null);
            }
            // KHANDAQ (#196): right-align outgoing photos/videos like text (drop own-avatar column)
            if (outgoing) { align_outgoing_media_bubble(container, true); }
            return;
        }

        // voice/file card — restore the default left layout in case this holder was recycled from a photo
        if (outgoing) { align_outgoing_media_bubble(container, false); }
        apply_compact_file_bubble(container, outgoing);
    }

    // KHANDAQ (#196): edge-to-edge outgoing media (photos/videos) hugs the RIGHT edge like text
    // bubbles, with no own-avatar column. rightAlign=false restores the original left/weighted
    // layout so a recycled holder that later shows voice/file is not stuck in the photo arrangement.
    private static void align_outgoing_media_bubble(final ViewGroup bubble, final boolean rightAlign)
    {
        try
        {
            final int m20 = (int) (bubble.getContext().getResources().getDisplayMetrics().density * 20);
            if (bubble.getParent() instanceof LinearLayout)
            {
                final LinearLayout row = (LinearLayout) bubble.getParent();
                row.setGravity(rightAlign ? (Gravity.END | Gravity.CENTER_VERTICAL)
                                          : (Gravity.START | Gravity.TOP));
                final View av = row.findViewById(R.id.img_avatar);
                if (av != null) { av.setVisibility(rightAlign ? View.GONE : View.VISIBLE); }
                final View cr = row.findViewById(R.id.img_corner);
                if (cr != null) { cr.setVisibility(rightAlign ? View.GONE : View.VISIBLE); }
            }
            final ViewGroup.LayoutParams lp = bubble.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams)
            {
                final LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) lp;
                if (rightAlign)
                {
                    llp.weight = 0f;
                    llp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                    llp.leftMargin = 0;
                    llp.rightMargin = m20;
                }
                else
                {
                    llp.weight = 6f;
                    llp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    llp.leftMargin = m20;
                    llp.rightMargin = 0;
                }
                bubble.setLayoutParams(llp);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    /** Compact document/file card — subtle rounded background, minimal padding. */
    static void apply_compact_file_bubble(final ViewGroup container, final boolean outgoing)
    {
        if (container == null)
        {
            return;
        }

        container.setBackground(null);
        container.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
        {
            container.setClipToOutline(false);
            container.setOutlineProvider(null);
        }
    }

    /** The picture of a file, square: its bubble cuts it (#102). */
    static void style_media_preview(final View preview)
    {
        if (preview == null)
        {
            return;
        }
        preview.setElevation(0f);
        preview.setBackgroundColor(Color.TRANSPARENT);
        preview.setPadding(0, 0, 0, 0);
        if (preview instanceof ImageView)
        {
            ((ImageView) preview).setScaleType(ImageView.ScaleType.CENTER_CROP);
            ((ImageView) preview).setAdjustViewBounds(true);
        }
    }

    // KHANDAQ (Figma): photo/video bubbles hug the media at a sane size instead of filling the row
    // full-width with letterbox. Glide loads with .override(these) + FitCenter so the bitmap is the
    // final fitted size (≤ max). The bubble cuts its corners (#102, AirBubbleLayout).
    // KHANDAQ: bumped up — photos looked too small (capped ~62% of screen width). Bigger, closer
    // to Telegram (~70-75% width) while still leaving the bubble margins.
    static final int MEDIA_THUMB_MAX_W_DP = 300;
    static final int MEDIA_THUMB_MAX_H_DP = 400;

    static int media_thumb_max_w_px(final Context context)
    {
        return (int) (context.getResources().getDisplayMetrics().density * MEDIA_THUMB_MAX_W_DP);
    }

    static int media_thumb_max_h_px(final Context context)
    {
        return (int) (context.getResources().getDisplayMetrics().density * MEDIA_THUMB_MAX_H_DP);
    }

    /**
     * Give a video thumbnail a definite box: {@code heightPx} tall, the media width cap wide (never
     * wider than the screen leaves room for).
     *
     * KHANDAQ (QA 02.10): an outgoing media bubble is right-aligned with a WRAP_CONTENT width
     * (align_outgoing_media_bubble), while ft_preview_image is MATCH_PARENT in XML. Before a bitmap
     * arrives the pair measures to width 0, and Glide waits for a non-zero width that never comes —
     * so a sent video vanished the moment its upload finished, leaving only the time and the ticks.
     * Photos never hit this because their load carries an explicit override size.
     */
    static void apply_video_thumb_box(final View preview, final int heightPx)
    {
        if (preview == null)
        {
            return;
        }
        final ViewGroup.LayoutParams lp = preview.getLayoutParams();
        if (lp == null)
        {
            return;
        }
        final android.util.DisplayMetrics dm = preview.getContext().getResources().getDisplayMetrics();
        final int sideRoomPx = (int) (dm.density * 60);
        lp.width = Math.max(1, Math.min(media_thumb_max_w_px(preview.getContext()), dm.widthPixels - sideRoomPx));
        lp.height = heightPx;
        preview.setLayoutParams(lp);
    }

    /** Make a media preview hug its bitmap (wrap_content + FitCenter), not the full row width. */
    static void apply_media_thumb_wrap(final View preview)
    {
        if (preview == null)
        {
            return;
        }
        final ViewGroup.LayoutParams lp = preview.getLayoutParams();
        if (lp != null)
        {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            preview.setLayoutParams(lp);
        }
        if (preview instanceof ImageView)
        {
            ((ImageView) preview).setScaleType(ImageView.ScaleType.FIT_CENTER);
            ((ImageView) preview).setAdjustViewBounds(true);
        }
        release_fixed_frame_size(preview);
    }

    /**
     * ChatFileBubbleHelper.ensureMediaPreviewFrame and ChatTransferProgressHelper.wrapPreviewWithOverlay
     * move the preview into an id-less FrameLayout — a group video gets both, one inside the other — and
     * each frame takes over the layout params of what it wraps as they were at that moment; nothing
     * resizes the frames afterwards. A row recycled from a video to a photo therefore kept the video's
     * box: since apply_video_thumb_box a fixed 300dp width (the photo pinned to the left edge of an empty
     * frame, review of QA 02.10), and from before that a fixed 180dp height that shrank the photo. A photo
     * hugs its bitmap, so every wrapper frame gets its fixed size released.
     */
    private static void release_fixed_frame_size(final View preview)
    {
        View child = preview;
        while (child.getParent() instanceof android.widget.FrameLayout)
        {
            final View frame = (View) child.getParent();
            if (frame.getId() != View.NO_ID)
            {
                return;
            }
            final ViewGroup.LayoutParams lp = frame.getLayoutParams();
            if ((lp != null) && ((lp.width > 0) || (lp.height > 0)))
            {
                if (lp.width > 0)
                {
                    lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                }
                if (lp.height > 0)
                {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                }
                frame.setLayoutParams(lp);
            }
            child = frame;
        }
    }

    static void apply_message_text_style(final EmojiTextViewLinks textView, final boolean outgoing)
    {
        if (textView == null)
        {
            return;
        }
        final Context context = textView.getContext();
        final int textColor = AirUi.color(context,
                outgoing ? R.color.kq_bubble_own_ink : R.color.kq_bubble_other_ink);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                context.getResources().getDimension(R.dimen.tg_bubble_text_size));
        textView.setTextColor(textColor);
        force_spannable_text_color(textView, textColor);
        final int linkColor = AirUi.color(context,
                outgoing ? R.color.kq_bubble_own_link : R.color.kq_bubble_other_link);
        textView.setMentionModeColor(linkColor);
        textView.setHashtagModeColor(linkColor);
        textView.setUrlModeColor(linkColor);
        textView.setPhoneModeColor(linkColor);
        textView.setEmailModeColor(linkColor);
        textView.setCustomModeColor(linkColor);
        textView.setLinkTextColor(linkColor);
    }

    /** One to three emoji and nothing else (AirLargeEmoji), each one the app's set draws: a large emoji (#102). */
    static boolean is_sticker_style_emoji_message(@Nullable final CharSequence rawText)
    {
        if (rawText == null)
        {
            return false;
        }
        final String normalized = normalize_chat_input_text(rawText.toString());
        return AirLargeEmoji.is(normalized) && EmojiUtils.isOnlyEmojis(normalized);
    }

    /**
     * KHANDAQ (task 16, stage 4): the emoji pictures of message text at the message size, a factor of M: the sizes
     * of the old default step times it.
     */
    static void configure_message_emoji_size(final EmojiTextViewLinks textView, final CharSequence displayText,
                                             final float messageSize)
    {
        if (textView == null)
        {
            return;
        }
        textView.applyEmojiSize((int) dp2px(emojiSizeDp(is_sticker_style_emoji_message(displayText), messageSize)));
    }

    /** The emoji of message text in dp at a message size: a large emoji or one among words. */
    static int emojiSizeDp(final boolean large, final float messageSize)
    {
        final int atM = large ? MESSAGE_EMOJI_ONLY_EMOJI_SIZE[MainActivity.PREF_GLOBAL_FONT_SIZE_DEFAULT]
                              : MESSAGE_EMOJI_SIZE[MainActivity.PREF_GLOBAL_FONT_SIZE_DEFAULT];
        return Math.round(atM * messageSize);
    }

    static void configure_message_emoji_size(final EmojiTextViewLinks textView, final CharSequence displayText,
                                             final int fontSizePrefIndex, final boolean forceLargeEmojiOnly)
    {
        if (textView == null)
        {
            return;
        }
        final int emojiSizeDp = forceLargeEmojiOnly || is_sticker_style_emoji_message(displayText)
                ? MESSAGE_EMOJI_ONLY_EMOJI_SIZE[fontSizePrefIndex]
                : MESSAGE_EMOJI_SIZE[fontSizePrefIndex];
        // KHANDAQ (inbox #20, 27.11): without setting the text again (EmojiTextViewLinks.applyEmojiSize).
        textView.applyEmojiSize((int) dp2px(emojiSizeDp));
    }

    /**
     * Apply bubble background for text messages, or transparent sticker layout for 1–3 emoji-only messages.
     */
    static void bind_text_message_bubble(final ViewGroup container, final EmojiTextViewLinks textView,
                                         final boolean outgoing, final CharSequence displayText,
                                         final int fontSizePrefIndex, final boolean hasReplyQuote,
                                         final boolean forceStandardBubble)
    {
        if (container == null || textView == null)
        {
            return;
        }
        final boolean sticker = !forceStandardBubble && !hasReplyQuote
                && is_sticker_style_emoji_message(displayText);
        if (sticker)
        {
            apply_emoji_sticker_message(container, textView, fontSizePrefIndex);
        }
        else
        {
            apply_standard_text_message_bubble(container, textView, outgoing, displayText, fontSizePrefIndex);
        }
    }

    private static void apply_emoji_sticker_message(final ViewGroup container, final EmojiTextViewLinks textView,
                                                    final int fontSizePrefIndex)
    {
        container.setBackground(null);
        container.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
        {
            container.setClipToOutline(false);
        }

        textView.setBackground(null);
        textView.setIncludeFontPadding(false);
        textView.setPadding(0, 0, 0, 0);
        configure_message_emoji_size(textView, null, fontSizePrefIndex, true);

        if (textView.getParent() instanceof ChatBubbleMetaLayout)
        {
            ((ChatBubbleMetaLayout) textView.getParent()).setMetaVisible(false);
        }

        final ViewGroup.LayoutParams lp = textView.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams)
        {
            final LinearLayout.LayoutParams marginParams = (LinearLayout.LayoutParams) lp;
            marginParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            marginParams.weight = 0f;
            textView.setLayoutParams(marginParams);
        }
        else if (lp != null)
        {
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            textView.setLayoutParams(lp);
        }
    }

    private static void apply_standard_text_message_bubble(final ViewGroup container,
                                                           final EmojiTextViewLinks textView,
                                                           final boolean outgoing,
                                                           final CharSequence displayText,
                                                           final int fontSizePrefIndex)
    {
        if (outgoing)
        {
            apply_outgoing_bubble(container);
        }
        else
        {
            apply_incoming_bubble(container);
        }
        apply_message_text_style(textView, outgoing);
        configure_message_emoji_size(textView, displayText, fontSizePrefIndex, false);

        if (textView.getParent() instanceof ChatBubbleMetaLayout)
        {
            textView.setPadding(textView.getPaddingLeft(), textView.getPaddingTop(),
                    textView.getPaddingRight(), 0);
            final ChatBubbleMetaLayout metaLayout = (ChatBubbleMetaLayout) textView.getParent();
            metaLayout.setMetaVisible(true);
            metaLayout.scheduleMetaLayout();
            return;
        }

        final ViewGroup.LayoutParams lp = textView.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams)
        {
            final LinearLayout.LayoutParams marginParams = (LinearLayout.LayoutParams) lp;
            if (marginParams.width != ViewGroup.LayoutParams.WRAP_CONTENT)
            {
                marginParams.width = 0;
                marginParams.weight = 1f;
            }
            final Context context = textView.getContext();
            marginParams.bottomMargin = 0;
            textView.setLayoutParams(marginParams);
            final int timePadBottom = (int) context.getResources().getDimension(R.dimen.tg_bubble_time_pad_bottom);
            textView.setPadding(textView.getPaddingLeft(), textView.getPaddingTop(),
                    textView.getPaddingRight(), timePadBottom);
        }
    }

    private static void force_spannable_text_color(final TextView textView, final int textColor)
    {
        final CharSequence current = textView.getText();
        if (current instanceof Spannable)
        {
            final Spannable span = (Spannable) current;
            span.setSpan(new ForegroundColorSpan(textColor), 0, span.length(),
                    Spannable.SPAN_INCLUSIVE_INCLUSIVE);
        }
    }

    static int peer_name_color(final Context context, final String peerPubkey)
    {
        if (peerPubkey == null || peerPubkey.compareTo("-1") == 0)
        {
            return AirUi.color(context, R.color.kq_ink_2);
        }
        return ChatColors.get_shade(
                ChatColors.PeerAvatarColors[hash_to_bucket(peerPubkey, ChatColors.get_size())],
                peerPubkey);
    }

    static void apply_peer_name_style(final TextView peerNameView, final String peerPubkey)
    {
        if (peerNameView == null)
        {
            return;
        }
        final Context context = peerNameView.getContext();
        peerNameView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                context.getResources().getDimension(R.dimen.tg_bubble_peer_name_size));
        peerNameView.setTypeface(peerNameView.getTypeface(), android.graphics.Typeface.BOLD);
        peerNameView.setTextColor(peer_name_color(context, peerPubkey));
        peerNameView.setMaxLines(1);
        peerNameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        final ViewGroup.LayoutParams lp = peerNameView.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams)
        {
            final ViewGroup.MarginLayoutParams marginParams = (ViewGroup.MarginLayoutParams) lp;
            marginParams.bottomMargin = (int) context.getResources().getDimension(R.dimen.tg_peer_name_bubble_bottom);
            peerNameView.setLayoutParams(marginParams);
        }
    }

    static void bind_bubble_time(final TextView bubbleTime, final TextView externalTime,
                                 final String text, final boolean outgoing)
    {
        // KHANDAQ (redesign, stage 3): the time is formatted once per process (MainActivity.df_time_only),
        // and an in-app language change keeps the process, so its digits are put in the app's language here.
        final TextView anchor = (bubbleTime != null) ? bubbleTime : externalTime;
        final String timeText = (anchor != null && text != null) ? AirUi.localDigits(anchor.getContext(), text) : text;
        if (bubbleTime != null)
        {
            bubbleTime.setVisibility(View.VISIBLE);
            bubbleTime.setText(timeText);
            apply_bubble_time_style(bubbleTime, outgoing, true);
            schedule_meta_layout_if_needed(bubbleTime);
            if (externalTime != null)
            {
                externalTime.setVisibility(View.GONE);
            }
            return;
        }

        if (externalTime != null && timeText != null && !timeText.isEmpty())
        {
            externalTime.setVisibility(View.VISIBLE);
            externalTime.setText(timeText);
            apply_bubble_time_style(externalTime, outgoing, false);
        }
        else if (externalTime != null)
        {
            externalTime.setVisibility(View.GONE);
        }
    }

    // KHANDAQ (Android edited-marker parity): show a Telegram-style «изменено» before the timestamp when
    // the message was edited (own + incoming). It shares the grey/small bubble-time style, so
    // "изменено 19:07" reads as a system note. `edited` applies to text messages only (files can't be edited).
    static void bind_bubble_time(final TextView bubbleTime, final TextView externalTime,
                                 final String timeText, final boolean outgoing, final boolean edited)
    {
        String t = timeText;
        if (edited && timeText != null)
        {
            final TextView anchor = (bubbleTime != null) ? bubbleTime : externalTime;
            if (anchor != null)
            {
                t = anchor.getContext().getString(R.string.message_edited_marker) + " " + timeText;
            }
        }
        bind_bubble_time(bubbleTime, externalTime, t, outgoing);
    }

    private static void apply_bubble_time_style(final TextView timeView, final boolean outgoing,
                                                final boolean inlineInBubble)
    {
        final Context context = timeView.getContext();
        timeView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                context.getResources().getDimension(R.dimen.tg_bubble_time_size));
        timeView.setTextColor(AirUi.color(context,
                outgoing ? R.color.kq_bubble_own_meta : R.color.kq_bubble_other_meta));
        if (inlineInBubble)
        {
            final int timePadStart = (int) context.getResources().getDimension(R.dimen.tg_bubble_time_pad_start);
            final int timePadBottom = (int) context.getResources().getDimension(R.dimen.tg_bubble_time_pad_bottom);
            timeView.setPadding(timePadStart, 0, 0, timePadBottom);
            timeView.setGravity(Gravity.BOTTOM);
        }
    }

    static TextView find_bubble_time(final View itemView)
    {
        if (itemView == null)
        {
            return null;
        }
        return itemView.findViewById(R.id.bubble_time);
    }

    static void apply_chat_input_bar_theme(final View emojiBar)
    {
        if (emojiBar == null)
        {
            return;
        }
        emojiBar.setBackgroundColor(AirUi.color(emojiBar.getContext(), R.color.kq_surface));
    }

    static void apply_chat_input_field_theme(final TextView field)
    {
        if (field == null)
        {
            return;
        }
        final Context context = field.getContext();
        field.setTextColor(AirUi.color(context, R.color.kq_ink));
        field.setHintTextColor(AirUi.color(context, R.color.kq_ink_3));
        field.setBackgroundResource(android.R.color.transparent);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP)
        {
            field.setBackgroundTintList(null);
            field.setBackgroundTintMode(null);
        }
    }

    static void apply_chat_header_theme(final View headerRow, final TextView titleView)
    {
        apply_chat_header_theme(null, headerRow, headerRow, titleView, null, null, headerRow.getContext());
    }

    static void apply_chat_header_theme(@Nullable Toolbar toolbar, @Nullable View headerBar,
                                        @Nullable View profileTap, @Nullable TextView titleView,
                                        @Nullable ImageButton phoneIcon, @Nullable ImageButton videoIcon,
                                        Context context)
    {
        if (context == null)
        {
            return;
        }

        // Task 16: the roles of the Air header (AirChatPanel.styleHeader), not the green bar of before.
        final int bg = AirUi.color(context, R.color.kq_surface);
        final int titleColor = AirUi.color(context, R.color.kq_ink);
        final int iconColor = AirUi.color(context, R.color.kq_ink);

        if (toolbar != null)
        {
            toolbar.setBackgroundColor(bg);
        }
        if (headerBar != null)
        {
            headerBar.setBackgroundColor(bg);
        }
        if ((profileTap != null) && (profileTap != headerBar))
        {
            profileTap.setBackgroundColor(Color.TRANSPARENT);
        }
        if (titleView != null)
        {
            titleView.setTextColor(titleColor);
        }

        // KHANDAQ (18.08): shared icon set — the header call/video glyphs come from the same Material
        // vectors iOS ships, instead of FontAwesome (which drew a visibly different phone/camera).
        set_chat_header_action_icon(phoneIcon, R.drawable.ic_header_call, iconColor, context);
        set_chat_header_action_icon(videoIcon, R.drawable.ic_header_video, iconColor, context);
    }

    private static void set_chat_header_action_icon(@Nullable ImageButton button, int drawableRes,
                                                    int color, Context context)
    {
        if (button == null)
        {
            return;
        }

        final android.graphics.drawable.Drawable icon =
                androidx.core.content.ContextCompat.getDrawable(context, drawableRes);
        if (icon == null)
        {
            return;
        }

        final android.graphics.drawable.Drawable tinted =
                androidx.core.graphics.drawable.DrawableCompat.wrap(icon.mutate());
        androidx.core.graphics.drawable.DrawableCompat.setTint(tinted, color);
        button.setImageDrawable(tinted);
    }

    static void set_outgoing_row_gravity(final LinearLayout bubbleRow)
    {
        if (bubbleRow != null)
        {
            bubbleRow.setGravity(Gravity.END);
        }
    }

    private static void schedule_meta_layout_if_needed(final View view)
    {
        if (view == null)
        {
            return;
        }
        View parent = view.getParent() instanceof View ? (View) view.getParent() : null;
        while (parent != null)
        {
            if (parent instanceof ChatBubbleMetaLayout)
            {
                ((ChatBubbleMetaLayout) parent).scheduleMetaLayout();
                return;
            }
            parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
        }
    }

    static void bind_outgoing_delivery_status(final ImageView indicator, final Message message)
    {
        MessageStatusHelper.bindOutgoingIndicator(indicator, message);
        bind_delivery_retry_click(indicator, message, null);
        schedule_meta_layout_if_needed(indicator);
    }

    static void bind_outgoing_delivery_status(final ImageView indicator, final GroupMessage message)
    {
        MessageStatusHelper.bindOutgoingIndicator(indicator, message);
        bind_delivery_retry_click(indicator, null, message);
        schedule_meta_layout_if_needed(indicator);
    }

    private static void bind_delivery_retry_click(final ImageView indicator, final Message directMessage,
                                                  final GroupMessage groupMessage)
    {
        if (indicator == null)
        {
            return;
        }

        final boolean canRetry = (directMessage != null && MessageDeliveryRetryHelper.canRetryDirect(directMessage))
                || (groupMessage != null && MessageDeliveryRetryHelper.canRetryGroup(groupMessage));

        if (!canRetry)
        {
            indicator.setOnClickListener(null);
            indicator.setClickable(false);
            return;
        }

        indicator.setClickable(true);
        indicator.setOnClickListener(v ->
        {
            final android.content.Context ctx = v.getContext();
            if (directMessage != null)
            {
                MessageDeliveryRetryHelper.retryDirectMessage(ctx, directMessage);
            }
            else if (groupMessage != null)
            {
                MessageDeliveryRetryHelper.retryGroupMessage(ctx, groupMessage);
            }
        });
    }

    // KHANDAQ: delivery indicator for outgoing file/media bubbles. The holder passes an explicit
    // status (clock=queued/waiting, single check=transferring, double check=fully sent/delivered).
    static void bind_outgoing_file_status(final ImageView indicator,
                                          final MessageStatusHelper.OutgoingStatus status)
    {
        if (indicator == null)
        {
            return;
        }
        MessageStatusHelper.bindOutgoingIndicatorDirect(indicator, status);
        indicator.setOnClickListener(null);
        indicator.setClickable(false);
    }

    static void hide_delivery_indicator(final ImageView indicator)
    {
        if (indicator != null)
        {
            indicator.setVisibility(View.GONE);
            schedule_meta_layout_if_needed(indicator);
        }
    }

    static void apply_group_incoming_avatar(final CircleImageView avatar)
    {
        if (avatar == null)
        {
            return;
        }
        final Context context = avatar.getContext();
        final int size = (int) context.getResources().getDimension(R.dimen.tg_chat_avatar_in_bubble);
        final ViewGroup.LayoutParams params = avatar.getLayoutParams();
        params.width = size;
        params.height = size;
        avatar.setLayoutParams(params);
        avatar.setBorderWidth(0);
    }

    static void fill_friend_list_avatar(final Context context, final String peerPubkey, final String peerName,
                                        final CircleImageView avatar)
    {
        if (avatar == null || context == null)
        {
            return;
        }

        final int size = (int) context.getResources().getDimension(R.dimen.tg_chat_avatar_size);
        final ViewGroup.LayoutParams params = avatar.getLayoutParams();
        if (params != null)
        {
            params.width = size;
            params.height = size;
            avatar.setLayoutParams(params);
        }
        avatar.setBorderWidth(0);
        fill_peer_avatar(context, peerPubkey, peerName, avatar, size, 22, false);
    }

    // KHANDAQ (#3): the chat-header avatar must stay at the toolbar's 38dp. Reusing
    // fill_friend_list_avatar there blew it up to tg_chat_avatar_size (54dp — sized for the 72dp
    // chat-LIST rows), so it overflowed the wrap_content toolbar, overlapping the status bar and
    // the peer name.
    static void fill_chat_header_avatar(final Context context, final String peerPubkey, final String peerName,
                                        final CircleImageView avatar)
    {
        if (avatar == null || context == null)
        {
            return;
        }

        final int size = (int) (context.getResources().getDisplayMetrics().density * 38);
        final ViewGroup.LayoutParams params = avatar.getLayoutParams();
        if (params != null)
        {
            params.width = size;
            params.height = size;
            avatar.setLayoutParams(params);
        }
        avatar.setBorderWidth(0);
        fill_peer_avatar(context, peerPubkey, peerName, avatar, size, 16, false);
    }

    static void fill_profile_peer_avatar(final Context context, final String peerPubkey, final String peerName,
                                         final CircleImageView avatar)
    {
        if (avatar == null || context == null)
        {
            return;
        }

        int size = Math.min(avatar.getWidth(), avatar.getHeight());
        if (size <= 0)
        {
            size = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 120f,
                    context.getResources().getDisplayMetrics());
        }
        fill_peer_avatar(context, peerPubkey, peerName, avatar, size, 48, false);
    }

    static void fill_profile_peer_icon(final ImageView icon, final String peerPubkey, final String peerName)
    {
        if (icon == null)
        {
            return;
        }

        final Context context = icon.getContext();
        int size = Math.min(icon.getWidth(), icon.getHeight());
        if (size <= 0)
        {
            size = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 120f,
                    context.getResources().getDisplayMetrics());
        }

        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        as_tile(icon, size);
        GlideApp.with(context).clear(icon);

        final int fontPx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 48f,
                context.getResources().getDisplayMetrics());
        icon.setImageDrawable(placeholder_drawable(context, peerPubkey, peerName, size, fontPx, false));
        icon.invalidate();

        if (!VFS_ENCRYPT || peerPubkey == null || peerPubkey.compareTo("-1") == 0)
        {
            return;
        }

        try
        {
            final java.util.List<FriendList> friends = orma.selectFromFriendList().tox_public_key_stringEq(peerPubkey).toList();
            if (friends.isEmpty())
            {
                return;
            }

            final FriendList friend = friends.get(0);
            if (!shouldLoadVfsAvatar(friend))
            {
                return;
            }

            final info.guardianproject.iocipher.File avatarFile =
                    new info.guardianproject.iocipher.File(friend.avatar_pathname + "/" + friend.avatar_filename);
            if (avatarFile.length() <= 0)
            {
                return;
            }

            final RequestOptions glideOptions = new RequestOptions().centerCrop();
            GlideApp.with(context).load(avatarFile).diskCacheStrategy(DiskCacheStrategy.RESOURCE).signature(
                    new com.bumptech.glide.signature.StringSignatureZ(
                            "_profile_avatar_" + friend.avatar_pathname + "/" + friend.avatar_filename + "_" +
                                    friend.avatar_update_timestamp)).skipMemoryCache(false).apply(glideOptions).into(icon);
        }
        catch (Exception ignored)
        {
        }
    }

    static void fill_own_avatar_icon(final Context context, final CircleImageView avatar, final String peerPubkey,
                                     final String peerName)
    {
        if (avatar == null || context == null)
        {
            return;
        }

        final int size = (int) context.getResources().getDimension(R.dimen.tg_chat_avatar_size);
        final ViewGroup.LayoutParams params = avatar.getLayoutParams();
        if (params != null && params.width > 0 && params.height > 0)
        {
            fill_peer_avatar(context, peerPubkey, peerName, avatar, Math.min(params.width, params.height), 16, false,
                             true);
        }
        else
        {
            fill_peer_avatar(context, peerPubkey, peerName, avatar, size, 16, false, true);
        }

        if (!VFS_ENCRYPT)
        {
            return;
        }

        try
        {
            final String fname = HelperGeneric.get_vfs_image_filename_own_avatar();
            if (fname == null)
            {
                return;
            }

            final info.guardianproject.iocipher.File avatarFile = new info.guardianproject.iocipher.File(fname);
            if (avatarFile.length() <= 0)
            {
                return;
            }

            GlideApp.with(context).clear(avatar);
            final RequestOptions glideOptions = new RequestOptions().fitCenter();
            // KHANDAQ: own avatar path is constant — key the cache on length+mtime so replacing the
            // photo actually updates (otherwise the RESOURCE disk cache keeps serving the old image).
            final String sig = fname + "_" + avatarFile.length() + "_" + avatarFile.lastModified();
            GlideApp.with(context).load(avatarFile).diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                    .signature(new com.bumptech.glide.signature.StringSignatureZ(sig)).skipMemoryCache(false)
                    .apply(glideOptions).into(avatar);
        }
        catch (Exception ignored)
        {
        }
    }

    // KHANDAQ (perf): fill_peer_avatar ran a selectFromFriendList query + an encrypted-VFS file .length()
    // stat on the UI thread on EVERY row bind during scroll. Memoize the resolved avatar metadata per
    // pubkey for a short window so a scroll burst does the DB+VFS work once per peer instead of once per
    // bind. Kept fully synchronous (no background thread) so there is no view-recycling race; Glide's own
    // memory cache makes the repeated load cheap. Self-heals within the TTL when an avatar changes.
    static final class AvatarMeta
    {
        final boolean loadable;
        final String path;
        final String filename;
        final long updateTs;

        AvatarMeta(final boolean l, final String p, final String f, final long t)
        {
            loadable = l;
            path = p;
            filename = f;
            updateTs = t;
        }

        /** KHANDAQ (inbox #81): what tells one photo from another, for screens that redraw only on a change. */
        static String identity(@Nullable final AvatarMeta photo)
        {
            return photo == null || !photo.loadable ? "" : photo.path + "/" + photo.filename + "_" + photo.updateTs;
        }
    }

    private static final AvatarMeta AVATAR_META_NONE = new AvatarMeta(false, null, null, 0L);
    private static final long AVATAR_META_CACHE_TTL_MS = 3000L;
    private static final java.util.concurrent.ConcurrentHashMap<String, AvatarMeta> avatar_meta_cache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> avatar_meta_cache_ts =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static AvatarMeta resolve_avatar_meta(final String peerPubkey)
    {
        final Long ts = avatar_meta_cache_ts.get(peerPubkey);
        if (ts != null && (System.currentTimeMillis() - ts) < AVATAR_META_CACHE_TTL_MS)
        {
            final AvatarMeta cached = avatar_meta_cache.get(peerPubkey);
            if (cached != null)
            {
                return cached;
            }
        }
        AvatarMeta v = AVATAR_META_NONE;
        try
        {
            final java.util.List<FriendList> friends =
                    orma.selectFromFriendList().tox_public_key_stringEq(peerPubkey).toList();
            if (!friends.isEmpty())
            {
                final FriendList friend = friends.get(0);
                if (shouldLoadVfsAvatar(friend))
                {
                    final info.guardianproject.iocipher.File avatarFile =
                            new info.guardianproject.iocipher.File(
                                    friend.avatar_pathname + "/" + friend.avatar_filename);
                    if (avatarFile.length() > 0)
                    {
                        v = new AvatarMeta(true, friend.avatar_pathname, friend.avatar_filename,
                                friend.avatar_update_timestamp);
                    }
                }
            }
        }
        catch (Exception ignored)
        {
        }
        avatar_meta_cache.put(peerPubkey, v);
        avatar_meta_cache_ts.put(peerPubkey, System.currentTimeMillis());
        return v;
    }

    /**
     * Air: the photo of a friend row that was already read from the database. Stats the encrypted file,
     * so call it off the main thread; the result goes to {@link #load_peer_photo} on the main thread.
     */
    static AvatarMeta peer_avatar_meta(final FriendList friend)
    {
        if (!VFS_ENCRYPT || friend == null || TrifaToxService.vfs == null)
        {
            return AVATAR_META_NONE;
        }
        try
        {
            if (!shouldLoadVfsAvatar(friend))
            {
                return AVATAR_META_NONE;
            }
            final info.guardianproject.iocipher.File avatarFile =
                    new info.guardianproject.iocipher.File(friend.avatar_pathname + "/" + friend.avatar_filename);
            if (avatarFile.length() <= 0)
            {
                return AVATAR_META_NONE;
            }
            return new AvatarMeta(true, friend.avatar_pathname, friend.avatar_filename, friend.avatar_update_timestamp);
        }
        catch (Exception ignored)
        {
            return AVATAR_META_NONE;
        }
    }

    /** Air: loads a photo resolved by {@link #peer_avatar_meta} into a square tile, cropped to fill it. */
    static void load_peer_photo(final Context context, final AvatarMeta meta, final ImageView target)
    {
        GlideApp.with(context).clear(target);
        if (meta == null || !meta.loadable)
        {
            target.setImageDrawable(null);
            return;
        }
        try
        {
            final info.guardianproject.iocipher.File avatarFile =
                    new info.guardianproject.iocipher.File(meta.path + "/" + meta.filename);
            GlideApp.with(context).load(avatarFile).diskCacheStrategy(DiskCacheStrategy.RESOURCE).signature(
                    new com.bumptech.glide.signature.StringSignatureZ(
                            "_avatar_" + meta.path + "/" + meta.filename + "_" + meta.updateTs))
                    .centerCrop().into(target);
        }
        catch (Exception ignored)
        {
            target.setImageDrawable(null);
        }
    }

    /**
     * KHANDAQ (inbox #81): a member's tile, already bound with their initials: the photo of the contact behind them
     * over it (AirMemberContacts.photoOf), or else the initials, with no photo left loading into a recycled tile.
     */
    static void show_member_photo(@Nullable final AirTileView tile, @Nullable final AvatarMeta photo)
    {
        if (tile == null)
        {
            return;
        }
        final boolean shown = photo != null && photo.loadable;
        try
        {
            load_peer_photo(tile.getContext(), shown ? photo : null, tile.photoView());
        }
        catch (Throwable e)
        {
            // Glide refuses a screen that is going away: the initials stay.
            tile.showPhoto(false);
            return;
        }
        tile.showPhoto(shown);
    }

    private static void fill_peer_avatar(final Context context, final String peerPubkey, final String peerName,
                                        final CircleImageView avatar, final int sizePx, final int fontSp,
                                        final boolean resizeLayout)
    {
        fill_peer_avatar(context, peerPubkey, peerName, avatar, sizePx, fontSp, resizeLayout, false);
    }

    private static void fill_peer_avatar(final Context context, final String peerPubkey, final String peerName,
                                        final CircleImageView avatar, final int sizePx, final int fontSp,
                                        final boolean resizeLayout, final boolean own)
    {
        if (resizeLayout)
        {
            final ViewGroup.LayoutParams params = avatar.getLayoutParams();
            if (params != null)
            {
                params.width = sizePx;
                params.height = sizePx;
                avatar.setLayoutParams(params);
            }
            avatar.setBorderWidth(0);
        }

        as_tile(avatar, sizePx);
        GlideApp.with(context).clear(avatar);
        set_peer_placeholder(avatar, context, peerPubkey, peerName, sizePx, fontSp, own);

        if (!VFS_ENCRYPT || peerPubkey == null || peerPubkey.compareTo("-1") == 0)
        {
            return;
        }

        try
        {
            final AvatarMeta meta = resolve_avatar_meta(peerPubkey);
            if (!meta.loadable)
            {
                return;
            }

            final info.guardianproject.iocipher.File avatarFile =
                    new info.guardianproject.iocipher.File(meta.path + "/" + meta.filename);

            final RequestOptions glideOptions = new RequestOptions().fitCenter();
            GlideApp.with(context).load(avatarFile).diskCacheStrategy(DiskCacheStrategy.RESOURCE).signature(
                    new com.bumptech.glide.signature.StringSignatureZ(
                            "_avatar_" + meta.path + "/" + meta.filename + "_" +
                                    meta.updateTs)).skipMemoryCache(false).apply(glideOptions).into(avatar);
        }
        catch (Exception ignored)
        {
        }
    }

    private static void set_peer_placeholder(final CircleImageView avatar, final Context context,
                                             final String peerPubkey, final String peerName, final int sizePx,
                                             final int fontSp, final boolean own)
    {
        final int fontPx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSp,
                context.getResources().getDisplayMetrics());
        avatar.setImageDrawable(placeholder_drawable(context, peerPubkey, peerName, sizePx, fontPx, own));
        avatar.invalidate();
    }

    static void fill_group_peer_avatar(final Context context, final String peerPubkey, final String peerName,
                                       final CircleImageView avatar)
    {
        if (avatar == null || context == null)
        {
            return;
        }

        apply_group_incoming_avatar(avatar);
        final int size = (int) context.getResources().getDimension(R.dimen.tg_chat_avatar_in_bubble);
        fill_peer_avatar(context, peerPubkey, peerName, avatar, size, 20, false);
    }

    static void fill_drawer_peer_icon(final ImageView icon, final String peerPubkey, final String peerName)
    {
        fill_drawer_peer_icon(icon, peerPubkey, peerName, false);
    }

    static void fill_drawer_peer_icon(final ImageView icon, final String peerPubkey, final String peerName,
                                      final boolean isSelf)
    {
        fill_drawer_peer_icon(icon, peerPubkey, peerName, isSelf, null);
    }

    /** KHANDAQ (inbox #81): {@code groupId}, the member's group, for the photo of the contact behind them. */
    static void fill_drawer_peer_icon(final ImageView icon, final String peerPubkey, final String peerName,
                                      final boolean isSelf, @Nullable final String groupId)
    {
        if (icon == null)
        {
            return;
        }

        String avatarLookupPubkey = peerPubkey;
        if (isSelf)
        {
            try
            {
                if ((global_my_toxid != null) && (global_my_toxid.length() >= (TOX_PUBLIC_KEY_SIZE * 2)))
                {
                    avatarLookupPubkey = global_my_toxid.substring(0, (TOX_PUBLIC_KEY_SIZE * 2));
                }
            }
            catch (Exception ignored)
            {
            }
        }

        final Context context = icon.getContext();
        final int size = (int) dp2px(36);
        final ViewGroup.LayoutParams params = icon.getLayoutParams();
        if (params != null)
        {
            params.width = size;
            params.height = size;
            icon.setLayoutParams(params);
        }
        icon.setPadding(0, 0, 0, 0);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        as_tile(icon, size);
        GlideApp.with(context).clear(icon);

        final int fontPx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16,
                context.getResources().getDisplayMetrics());
        icon.setImageDrawable(placeholder_drawable(context, peerPubkey, peerName, size, fontPx, isSelf));
        icon.invalidate();
        // KHANDAQ (ANR, 16.12.2026): a photo still on its way for the row this icon showed before is not this row's.
        DrawerPhotos.forget(icon);

        if (!VFS_ENCRYPT || avatarLookupPubkey == null || avatarLookupPubkey.compareTo("-1") == 0)
        {
            return;
        }

        // KHANDAQ (inbox #81): a member we traded IDs with through the group shows the contact's photo.
        final AvatarMeta linked = isSelf ? null : AirMemberContacts.photoOf(groupId, peerPubkey);
        if (linked != null)
        {
            try
            {
                final RequestOptions glideOptions = new RequestOptions().centerCrop();
                GlideApp.with(context).load(new info.guardianproject.iocipher.File(linked.path + "/" + linked.filename))
                        .diskCacheStrategy(DiskCacheStrategy.RESOURCE).signature(
                                new com.bumptech.glide.signature.StringSignatureZ(
                                        "_drawer_avatar_" + AvatarMeta.identity(linked)))
                        .skipMemoryCache(false).apply(glideOptions).into(icon);
            }
            catch (Exception ignored)
            {
            }
            return;
        }

        // KHANDAQ (ANR, 16.12.2026, Play "Input dispatching timed out" in ConferenceCustomDrawerPeerItem.bindView): the
        // friend row (your own photo's name in g_opts) and the size of the photo's file in the encrypted store are
        // read off the main thread (DrawerPhotos), not here at every layout of the drawer. The photo found for this
        // row before goes over the tile at once (Glide's memory has it); the lookup changes it only when it changed.
        final DrawerPhotos.Photo known = DrawerPhotos.known(avatarLookupPubkey, isSelf);
        if (known != null)
        {
            show_drawer_photo(icon, known);
        }
        DrawerPhotos.send(icon, avatarLookupPubkey, isSelf, known, photo -> {
            if (photo != null)
            {
                show_drawer_photo(icon, photo);
                return;
            }
            try
            {
                GlideApp.with(context).clear(icon);
                icon.setImageDrawable(placeholder_drawable(context, peerPubkey, peerName, size, fontPx, isSelf));
            }
            catch (Exception ignored)
            {
                // Glide refuses a screen that is going away.
            }
        });
    }

    /** A photo DrawerPhotos found for a row of the members' drawer, over its tile, as the row loaded it before. */
    private static void show_drawer_photo(final ImageView icon, final DrawerPhotos.Photo photo)
    {
        try
        {
            final RequestOptions glideOptions = new RequestOptions().centerCrop();
            final info.guardianproject.iocipher.File avatarFile = new info.guardianproject.iocipher.File(photo.path);
            if (photo.signature == null)
            {
                GlideApp.with(icon.getContext()).load(avatarFile).diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                        .skipMemoryCache(false).apply(glideOptions).into(icon);
                return;
            }
            GlideApp.with(icon.getContext()).load(avatarFile).diskCacheStrategy(DiskCacheStrategy.RESOURCE).signature(
                    new com.bumptech.glide.signature.StringSignatureZ(photo.signature)).skipMemoryCache(false).apply(
                    glideOptions).into(icon);
        }
        catch (Exception ignored)
        {
            // Glide refuses a screen that is going away: the tile stays.
        }
    }

    interface ReplyQuoteClickListener
    {
        void onReplyQuoteClicked(MessageReplyHelper.ReplyMeta replyMeta);
    }

    static void bind_reply_quote(final View bubbleRoot, @Nullable final MessageReplyHelper.ReplyMeta replyMeta,
                                 @Nullable final ReplyQuoteClickListener clickListener)
    {
        if (bubbleRoot == null)
        {
            return;
        }

        final View quoteBlock = bubbleRoot.findViewById(R.id.chat_reply_quote_block);
        final View quoteBar = bubbleRoot.findViewById(R.id.chat_reply_quote_bar);
        final TextView quoteName = bubbleRoot.findViewById(R.id.chat_reply_quote_name);
        final TextView quoteText = bubbleRoot.findViewById(R.id.chat_reply_quote_text);
        if (quoteBlock == null || quoteName == null || quoteText == null)
        {
            return;
        }

        if (replyMeta == null || (replyMeta.previewText == null || replyMeta.previewText.trim().isEmpty()))
        {
            quoteBlock.setVisibility(View.GONE);
            quoteBlock.setOnClickListener(null);
            return;
        }

        final Context context = bubbleRoot.getContext();
        quoteBlock.setVisibility(View.VISIBLE);
        if (quoteBar != null)
        {
            quoteBar.setBackgroundColor(AirUi.color(context, R.color.kq_line_strong));
        }
        // Task 16: on Android 8 and 9 the runs another of our faces draws carry a span of it (KqType).
        quoteName.setText(KqType.scripted(context, MessageReplyHelper.shownAuthor(context, replyMeta), KqType.SEMIBOLD));
        quoteName.setTextColor(AirUi.color(context, R.color.kq_ink));
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so, not what the message said. KHANDAQ
        // (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): else what it says now, once it was edited.
        quoteText.setText(replyMeta.targetDeleted ? context.getString(R.string.chat_reply_deleted)
                          : KqType.scripted(context, MessageReplyHelper.quoteForDisplay(
                                  context, MessageReplyHelper.shownWords(context, replyMeta), 160), KqType.REGULAR));
        quoteText.setTextColor(AirUi.color(context, R.color.kq_ink_2));
        quoteBlock.setBackground(ContextCompat.getDrawable(context, R.drawable.bg_chat_reply_quote));
        // KHANDAQ (task 26): a circle quoted shows as a small circle of its first picture.
        CircleQuote.bind(quoteBlock, replyMeta.targetDeleted ? null : CircleQuote.target(context, replyMeta));
        if (replyMeta.targetDeleted)
        {
            // Nothing to scroll to: the nearest message of that time would be another one.
            quoteBlock.setOnClickListener(null);
            quoteBlock.setClickable(false);
        }
        else if (clickListener != null && !replyMeta.legacyQuote)
        {
            // KHANDAQ (owner, 29.11): the chat the tap reaches can tell the reply it comes from (back to the reply).
            quoteBlock.setOnClickListener(v -> ReplyReturn.tap(v, replyMeta, clickListener));
        }
        else if (clickListener != null)
        {
            quoteBlock.setOnClickListener(v -> ReplyReturn.tap(v, replyMeta, clickListener));
        }
        else
        {
            quoteBlock.setOnClickListener(null);
        }
    }

    /** The colours of a placeholder picture: its ground, the initials, and the line around it unless it is yours. */
    static final class PlaceholderColors
    {
        @ColorInt
        final int ground;
        @ColorInt
        final int ink;
        final boolean outlined;
        @ColorInt
        final int outline;

        PlaceholderColors(@ColorInt final int ground, @ColorInt final int ink, final boolean outlined,
                          @ColorInt final int outline)
        {
            this.ground = ground;
            this.ink = ink;
            this.outlined = outlined;
            this.outline = outline;
        }
    }

    /**
     * KHANDAQ (task 16, design/DESIGN.md "Colour"): a placeholder picture of the older screens is a tile without a
     * photo, as on iOS, the desktop and the Air screens (the "tile" vectors of tools/appearance/theme_vectors.json):
     * the initials in the tone of the key (AirModel.Tone) on sunken inside a line, yours on-ink on ink. One without a
     * key takes the tone of the name, as an author of a group does.
     */
    static PlaceholderColors placeholder_colors(final Context context, @Nullable final String peerPubkey,
                                                @Nullable final String peerName, final boolean own)
    {
        if (own)
        {
            return new PlaceholderColors(AirUi.color(context, R.color.kq_ink), AirUi.color(context, R.color.kq_on_ink),
                                         false, 0);
        }
        final boolean keyless = peerPubkey == null || peerPubkey.isEmpty() || peerPubkey.equals("-1");
        final String toneKey = keyless ? (peerName == null ? "" : peerName) : peerPubkey;
        return new PlaceholderColors(AirUi.color(context, R.color.kq_sunken),
                                     AirUi.toneColor(context, AirModel.Tone.index(toneKey)), true,
                                     AirUi.color(context, R.color.kq_line));
    }

    /**
     * KHANDAQ (parity APP-08, design/DESIGN.md "Colour"): a picture of the older screens is a tile, as on every other
     * screen and client: a square with rounded corners, its photo cropped to it and its placeholder drawn in it
     * (placeholder_drawable). A CircleImageView keeps its class, which the older layouts and holders name, and draws
     * as an ImageView clipped to the tile; its border goes, as a tile has its own line.
     */
    static void as_tile(final ImageView view, final int sizePx)
    {
        if (view instanceof CircleImageView)
        {
            final CircleImageView circle = (CircleImageView) view;
            circle.setBorderWidth(0);
            circle.setDisableCircularTransformation(true);
        }
        final float radius = tile_radius(view.getContext(), sizePx);
        view.setOutlineProvider(new ViewOutlineProvider()
        {
            @Override
            public void getOutline(final View tile, final Outline outline)
            {
                outline.setRoundRect(0, 0, tile.getWidth(), tile.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
        view.invalidateOutline();
    }

    /**
     * The corners of a tile: a row's (AirTileView, radius control), or a sheet's for a picture as large as the head of
     * a profile, as your photo on My profile has them (AirYouScreen).
     */
    static float tile_radius(final Context context, final int sizePx)
    {
        final float density = context.getResources().getDisplayMetrics().density;
        return context.getResources().getDimension(sizePx >= LARGE_TILE_DP * density ? R.dimen.kq_radius_sheet
                                                                                     : R.dimen.kq_radius_control);
    }

    /** From this size on (dp) a tile takes the sheet's corners: the profile's 120, never a row's 36 to 54. */
    static final int LARGE_TILE_DP = 80;

    /**
     * The placeholder picture itself: the initials on a tile of its colours with its hairline over it, the corners of
     * tile_radius (parity APP-08; these screens drew a disc until 12.12.2026).
     */
    private static Drawable placeholder_drawable(final Context context, @Nullable final String peerPubkey,
                                                 @Nullable final String peerName, final int sizePx, final int fontPx,
                                                 final boolean own)
    {
        final PlaceholderColors colors = placeholder_colors(context, peerPubkey, peerName, own);
        final float radius = tile_radius(context, sizePx);
        final TextDrawable initials = TextDrawable.builder().beginConfig().width(sizePx).height(sizePx)
                .textColor(colors.ink).bold().fontSize(fontPx).endConfig()
                .buildRoundRect(peer_initials(peerName, peerPubkey), colors.ground, Math.round(radius));
        final Drawable placeholder;
        if (colors.outlined)
        {
            final GradientDrawable line = new GradientDrawable();
            line.setShape(GradientDrawable.RECTANGLE);
            line.setCornerRadius(radius);
            line.setColor(Color.TRANSPARENT);
            line.setStroke(Math.max(1, Math.round(context.getResources().getDimension(R.dimen.kq_stroke_hairline))),
                           colors.outline);
            placeholder = new LayerDrawable(new Drawable[]{initials, line});
        }
        else
        {
            placeholder = initials;
        }
        placeholder.setBounds(0, 0, sizePx, sizePx);
        return placeholder;
    }

    private static String peer_initials(final String peerName, final String peerPubkey)
    {
        if (peerName != null)
        {
            final String trimmed = peerName.trim();
            if (trimmed.length() > 0 && !trimmed.equals("-1") && !trimmed.equalsIgnoreCase("Unknown"))
            {
                final int codePoint = trimmed.codePointAt(0);
                if (Character.isLetterOrDigit(codePoint))
                {
                    return new String(Character.toChars(codePoint)).toUpperCase(java.util.Locale.ROOT);
                }
            }
        }

        if (peerPubkey != null && peerPubkey.length() >= 2)
        {
            return peerPubkey.substring(peerPubkey.length() - 2).toUpperCase(java.util.Locale.ROOT);
        }

        return "?";
    }
}
