package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.ColorRes;
import androidx.annotation.DimenRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.widget.TextViewCompat;

import com.luseen.autolinklibrary.EmojiTextViewLinks;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (01.12.2026, #102): a text message of a conversation as a bubble (design/DESIGN.md, "Bubbles: the
 * conversation on every client"), with a person, in a group and in Saved Messages. The row holders keep their data
 * binding (links, location, reactions, selection, swipe to reply) and hand the look to this class: the side and the
 * fill, the inks of its words, the author over the first bubble of a run in a group, and the meta: the edited word, the
 * time and our own mark, on the last line of the text when it has room (AirEntryMetaLayout). Where a bubble stands in
 * its run (its corners, the gap above it, whose name and tile it shows) is {@link AirBubbles}'.
 *
 * <p>While the person is away, our texts without a receipt do not stand in the log: they wait in the "in
 * transit" tray of {@link AirChatPanel} and join the log when the person comes online, rising into it.
 * While the person is online the same texts stand in the log as leaving or sent, never in transit.
 */
final class AirTranscript
{
    private static final String TAG = "trifa.AirTranscript";

    /** The faint clock of a message leaving right now. */
    private static final float SENDING_ALPHA = 0.45f;

    /** The open conversation, set by AirChatPanel on the main thread: whose tone and name an author takes. */
    static volatile String personKey = null;
    static volatile String personName = "";
    static volatile boolean personOnline = false;

    private AirTranscript()
    {
    }

    // ---- which rows ----

    /** The row is an entry of the transcript (air_entry_text), not a bubble of another layout. */
    static boolean isEntry(final View itemView)
    {
        return itemView != null && itemView.findViewById(R.id.air_entry_author) != null;
    }

    /**
     * One of our texts to the open conversation's person that waits for them
     * ({@link AirRepository#isWaitingDirectText}) while they are away: it stands in the tray, not in the
     * log. While they are online there is no tray, as on iOS. KHANDAQ (16.12.2026, design/DESIGN.md "In transit
     * tray"): and one of our files they have not taken ({@link AirRepository#isWaitingDirectFile}), with its caption.
     */
    static boolean isTrayRow(final Message m)
    {
        final String key = personKey;
        return !personOnline && key != null && m != null && key.equalsIgnoreCase(m.tox_friendpubkey)
               && (AirRepository.isWaitingDirectText(m) || AirRepository.isWaitingDirectFile(m));
    }

    /** The log without the tray's messages; the same list when there are none. */
    static List<Message> withoutTrayRows(final List<Message> rows)
    {
        if (rows == null)
        {
            return null;
        }
        boolean any = false;
        for (final Message m : rows)
        {
            if (isTrayRow(m))
            {
                any = true;
                break;
            }
        }
        if (!any)
        {
            return rows;
        }
        final List<Message> kept = new ArrayList<>(rows.size());
        for (final Message m : rows)
        {
            if (!isTrayRow(m))
            {
                kept.add(m);
            }
        }
        return kept;
    }

    // ---- day marks ----

    private static final Object DAY_LOCK = new Object();
    private static Locale dayLocale = null;
    private static String dayZone = null;
    private static SimpleDateFormat sameYearFormat = null;
    private static SimpleDateFormat otherYearFormat = null;

    /** "Today", "Yesterday", "11 November", "11 November 2025": the mark above the first entry of a day. */
    static String dayText(final Context context, final long ms)
    {
        if (context == null || ms <= 0L)
        {
            return "";
        }
        final TimeZone zone = TimeZone.getDefault();
        final AirConversationModel.DayKind kind = AirConversationModel.dayKind(ms, System.currentTimeMillis(), zone);
        if (kind == AirConversationModel.DayKind.TODAY)
        {
            return context.getString(R.string.air_day_today);
        }
        if (kind == AirConversationModel.DayKind.YESTERDAY)
        {
            return context.getString(R.string.air_day_yesterday);
        }
        final Locale locale = AirUi.locale(context);
        synchronized (DAY_LOCK)
        {
            if (sameYearFormat == null || !locale.equals(dayLocale) || !zone.getID().equals(dayZone))
            {
                dayLocale = locale;
                dayZone = zone.getID();
                sameYearFormat = dayFormat(locale, zone, AirConversationModel.DayKind.SAME_YEAR);
                otherYearFormat = dayFormat(locale, zone, AirConversationModel.DayKind.OTHER_YEAR);
            }
            final SimpleDateFormat format = kind == AirConversationModel.DayKind.SAME_YEAR ? sameYearFormat
                                                                                         : otherYearFormat;
            return format.format(new Date(ms));
        }
    }

    private static SimpleDateFormat dayFormat(final Locale locale, final TimeZone zone,
                                              final AirConversationModel.DayKind kind)
    {
        final SimpleDateFormat format = new SimpleDateFormat(
                DateFormat.getBestDateTimePattern(locale, kind.dateTemplate()), locale);
        format.setTimeZone(zone);
        return format;
    }

    // ---- an entry ----

    /** The views of an entry, looked up once per holder. */
    private static final class Views
    {
        final ViewGroup container;
        /** KHANDAQ (01.12.2026, #102): the row and its bubble, the container and the group again. */
        @Nullable
        final AirBubbleRow row;
        @Nullable
        final AirBubbleLayout bubble;
        /** Whose colours the meta takes: the bubble's, or those of the plate under a large emoji. */
        AirBubbleFill metaFill = AirBubbleFill.OTHER;
        final ViewGroup group;
        final TextView time;
        final TextView author;
        final ViewGroup meta;
        final TextView edited;
        final TextView retry;
        /** Read more, under an entry that shows only the start of its text (AirLongText). */
        final TextView more;
        final ImageView mark;
        final EmojiTextViewLinks text;
        /** KHANDAQ (owner, 28.11.2026): the text and its meta, the edited word, the time and our mark. */
        @Nullable
        final AirEntryMetaLayout frame;
        /** Group entries only: the private-message line over the text. */
        final TextView note;
        /** KHANDAQ (01.12.2026, #102): where a forwarded message came from ({@link AirForward}). */
        @Nullable
        final TextView forward;
        /** What TalkBack says of the quote over a reply ({@link #spokenQuote}), kept for {@link #refreshState}. */
        String spokenQuote = "";

        Views(final View itemView)
        {
            container = itemView.findViewById(R.id.layout_message_container);
            row = container instanceof AirBubbleRow ? (AirBubbleRow) container : null;
            group = itemView.findViewById(R.id.text_block_group);
            bubble = group instanceof AirBubbleLayout ? (AirBubbleLayout) group : null;
            time = itemView.findViewById(R.id.date_time);
            author = itemView.findViewById(R.id.air_entry_author);
            meta = itemView.findViewById(R.id.air_entry_meta);
            edited = itemView.findViewById(R.id.air_entry_edited);
            retry = itemView.findViewById(R.id.air_entry_retry);
            more = itemView.findViewById(R.id.air_entry_more);
            if (more != null)
            {
                more.setPaintFlags(more.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
                AirUi.markAsButton(more, more.getContext().getString(R.string.air_entry_read_more_hint));
            }
            mark = itemView.findViewById(R.id.m_icon);
            text = itemView.findViewById(R.id.m_text);
            frame = itemView.findViewById(R.id.air_entry_frame);
            note = itemView.findViewById(R.id.air_entry_note);
            forward = itemView.findViewById(R.id.air_entry_forward);
        }
    }

    private static Views views(final View itemView)
    {
        final Object tag = itemView.getTag(R.id.air_entry_views);
        if (tag instanceof Views)
        {
            return (Views) tag;
        }
        final Views views = new Views(itemView);
        itemView.setTag(R.id.air_entry_views, views);
        return views;
    }

    /**
     * Once per holder: the text takes the body face without the bubble's padding, spacing and link
     * colours that EmojiTextViewLinks starts with. Links stay ink, underlined.
     */
    static void prepare(final View itemView, final EmojiTextViewLinks text)
    {
        if (itemView == null || text == null)
        {
            return;
        }
        views(itemView);
        final Context context = text.getContext();
        bodyFace(text);

        final TextView retry = itemView.findViewById(R.id.air_entry_retry);
        if (retry != null)
        {
            AirUi.markAsButton(retry);
            retry.setContentDescription(context.getString(R.string.air_failed_retry) + SpokenJoin.of(context).sentences
                                        + context.getString(R.string.air_failed_retry_hint));
        }
    }

    /**
     * The body face of a message's words, without the padding, the spacing and the link colours that
     * EmojiTextViewLinks starts with. Links are ink, underlined, until a bubble gives them its own inks
     * ({@link #inkWords}). Also the caption of a file, and the reader of a long text.
     */
    static void bodyFace(final EmojiTextViewLinks text)
    {
        final Context context = text.getContext();
        final int ink = AirUi.color(context, R.color.kq_ink);
        TextViewCompat.setTextAppearance(text, R.style.TextAppearance_KQ_Body);
        KqType.applyMessage(text, KqType.REGULAR); // one step heavier with Heavier (KqType.messageFace)
        text.setIncludeFontPadding(false);
        text.setPadding(0, 0, 0, 0);
        text.setLetterSpacing(0f);
        text.setTextColor(ink);
        text.setLinkTextColor(ink);
        text.setMentionModeColor(ink);
        text.setHashtagModeColor(ink);
        text.setUrlModeColor(ink);
        text.setPhoneModeColor(ink);
        text.setEmailModeColor(ink);
        text.setCustomModeColor(ink);
        text.setSelectedStateColor(AirUi.color(context, R.color.kq_ink_2));
        text.enableUnderLine();
    }

    /**
     * The body size and line of an entry's words: the profile's message size, weight and line spacing (task 16,
     * stage 4, design/DESIGN.md "Font settings"). {@code emojiProbe} is the plain text whose emoji may take the
     * sticker size, or null for the usual one.
     */
    static void bodySize(final EmojiTextViewLinks text, @Nullable final CharSequence emojiProbe)
    {
        // KHANDAQ (task 16, stage 4): the faces the profile chose, on every bind, so a list bound after a choice
        // shows it; the same choice is the same typeface and lays nothing out again.
        KqType.applyMessage(text, KqType.REGULAR);
        textSize(text, R.dimen.kq_text_body, R.dimen.kq_line_body);
        ChatBubbleUiHelper.configure_message_emoji_size(text, emojiProbe, textFactor());
    }

    private static void textSize(final TextView text, @DimenRes final int size, @DimenRes final int line)
    {
        sized(text, size, line, ProfileAppearance.spacing());
    }

    /**
     * KHANDAQ (task 16, stage 4): a use of the message size around message text (tokens.json use-role, design/DESIGN.md
     * "Type uses"): the author's name, a quote's name and words, the forward line, the time and the edited word, the
     * composer. Its role ({@code size}, {@code line}) at M as the system draws it times the message size, at most the
     * clamp of message text, its line in proportion to its size; the line spacing is message text's alone, as on
     * iOS. At M it is the role as before.
     */
    static void useSize(@Nullable final TextView view, @DimenRes final int size, @DimenRes final int line)
    {
        if (view != null)
        {
            sized(view, size, line, KqTypeScale.Spacing.NORMAL);
        }
    }

    /**
     * The face of a use of the message size: Plex at its weight, one step heavier with Heavier (as on iOS, where the
     * uses of the message size take Heavier and those of the interface do not).
     */
    static void useFace(@Nullable final TextView view, final int weight)
    {
        if (view != null)
        {
            view.setTypeface(KqType.face(view.getContext(), useWeight(weight)));
        }
    }

    /**
     * The face of a use of the message size that holds our own words (the time, the edited mark, the forward line):
     * as {@link #useFace}, with Naskh first in a Sindhi interface (KqType.ownFace, design/DESIGN.md "Our own words in
     * Sindhi take Naskh").
     */
    static void useOwnFace(@Nullable final TextView view, final int weight)
    {
        if (view != null)
        {
            view.setTypeface(KqType.ownFace(view.getContext(), useWeight(weight)));
        }
    }

    /** A weight of a use of the message size as the profile draws it. */
    static int useWeight(final int weight)
    {
        return ProfileAppearance.heavier() ? KqTypeScale.heavier(weight) : weight;
    }

    private static void sized(final TextView text, @DimenRes final int size, @DimenRes final int line,
                              final KqTypeScale.Spacing spacing)
    {
        final Resources res = text.getResources();
        // At the system's own text scale, never at the interface size (KqInterfaceSize).
        metrics(text, textMetrics(KqInterfaceSize.systemPx(res, size), KqInterfaceSize.systemPx(res, line),
                                  res.getDisplayMetrics().density, textFactor(), spacing));
    }

    /**
     * KHANDAQ (task 16, stage 2b, part 2): message text at the default text settings, the body's size and line as the
     * tokens write them, apart from the message size, the interface size and the system's text size: the words of a
     * theme card (AirThemeCards, design/DESIGN.md "The card, measured").
     */
    static void bodyAtDefault(final TextView text)
    {
        final Resources res = text.getResources();
        final float density = res.getDisplayMetrics().density;
        metrics(text, new float[]{written(res, R.dimen.kq_text_body) * density,
                                  written(res, R.dimen.kq_line_body) * density});
    }

    /** The number of a dimension of the tokens as written (16 of "16sp"), apart from any scale. */
    private static float written(final Resources res, @DimenRes final int dimen)
    {
        final TypedValue value = new TypedValue();
        res.getValue(dimen, value, true);
        return TypedValue.complexToFloat(value.data);
    }

    /** The size and the line of {@code metrics}, in pixels, on a text. */
    private static void metrics(final TextView text, final float[] metrics)
    {
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, metrics[0]);
        // setLineHeight keeps a spacing equal to the line it asks for, so the bubble's multiplier goes first.
        text.setLineSpacing(0f, 1f);
        TextViewCompat.setLineHeight(text, Math.round(metrics[1]));
    }

    /**
     * The size and the line of a role of message text, in pixels: {@code px} and {@code line} are the role at M as the
     * system's text size draws it, times the message size, never above tokens.json type-scale.message-max-px
     * (KqType.cappedMessagePx); the line follows the size the text is shown at and the line spacing, in proportion
     * to Normal (KqTypeScale.lineMultiple).
     */
    static float[] textMetrics(final float px, final float line, final float density, final float factor,
                               final KqTypeScale.Spacing spacing)
    {
        final float asked = px * factor;
        final float shown = KqType.cappedMessagePx(asked, density);
        final float kept = asked > 0f ? shown / asked : 1f;
        return new float[]{shown, line * factor * kept * KqTypeScale.lineMultiple(spacing)};
    }

    // ---- whose it is ----

    /**
     * Ours stand at the end edge: what we wrote, the calls that are known to be ours, all of Saved Messages but a text
     * kept there under a header that names somebody else, which stands at their side (inbox #113, tools/forwards).
     */
    static boolean ours(final Message m)
    {
        if (HelperMessageEdit.isLocalCallLogRow(m))
        {
            return HelperCall.weCalled(m);
        }
        if (FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
        {
            if (!isText(m.TRIFA_MESSAGE_TYPE))
            {
                // KHANDAQ (15.12.2026, inbox #171): a file kept with its line stands at the side of whom it names.
                final AirForward.Shown line = ForwardLineUi.shownInSaved(m);
                return (line == null) || line.ours;
            }
            return forwardOf(m, MessageReplyHelper.parse(m.text).bodyText).ours;
        }
        return m.direction == 1;
    }

    static boolean ours(final GroupMessage m)
    {
        return m.direction == 1;
    }

    /**
     * KHANDAQ (02.12.2026, inbox #113): how the conversation shows the text {@code body} of {@code m}, the words of a
     * forwarded one under one line (AirForward.show, tools/forwards/forward_vectors.json, "reads").
     */
    static AirForward.Shown forwardOf(final Message m, @Nullable final String body)
    {
        final boolean saved = FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
        return AirForward.show(saved ? AirForward.Where.SAVED : AirForward.Where.PERSON, saved || m.direction == 1,
                               true, body, () -> contactsOwnName(m.tox_friendpubkey));
    }

    /** As above, of a message of a group; an author nobody confirmed is named by the label of the key alone. */
    static AirForward.Shown forwardOf(final GroupMessage m, @Nullable final String body)
    {
        return AirForward.show(AirForward.Where.GROUP, ours(m), authorConfirmed(m), body,
                               () -> HelperGroup.own_author_name(m));
    }

    /**
     * Whether a member wrote {@code m} for certain: neither a service line, which no member wrote, nor an entry whose
     * authorship nobody confirmed (KQ-03).
     */
    static boolean authorConfirmed(final GroupMessage m)
    {
        return !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey)
               && !GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, m);
    }

    /** The name a contact gave themselves, cleaned (docs/NAMES.md §1); "" for none, never the alias they have here. */
    static String contactsOwnName(final String publicKey)
    {
        try
        {
            final com.zoffcc.applications.sorm.FriendList friend = HelperFriend.main_get_friend(publicKey);
            return friend == null ? "" : HelperFriend.clean_friend_name(friend.name, publicKey);
        }
        catch (Exception e)
        {
            // No database to ask (a unit test of the look alone): the label of the key.
            return "";
        }
    }

    /**
     * The colours of a message of the conversation with one person: a text of ours the network refused stands on the
     * failure fill (KHANDAQ, redesign v2, C03 delivery, 20.12.2026), the rest by whose it is.
     */
    static AirBubbleFill fillOf(final Message m)
    {
        return refused(m) ? AirBubbleFill.REFUSED : AirBubbleFill.of(ours(m), false, false);
    }

    /**
     * A text of ours to the person that the network refused: the one entry whose mark is red ({@link #statusOf}). The
     * cheap test first, as every bind of a bubble asks.
     */
    static boolean refused(final Message m)
    {
        return m != null && m.direction == 1 && MessageDeliveryRetryHelper.isDirectFailed(m)
               && statusOf(m) == AirConversationModel.EntryStatus.FAILED;
    }

    /** The colours of a message of a group: a private one and one that mentions you have their own. */
    static AirBubbleFill fillOf(final GroupMessage m, final boolean mentionsYou)
    {
        return AirBubbleFill.of(ours(m), m.private_message != 0, mentionsYou);
    }

    /** A text that is nothing but one to three emoji ({@link AirLargeEmoji}), with no quote: it has no bubble. */
    private static boolean isLargeEmoji(final String text)
    {
        return text != null && text.length() <= AirLargeEmoji.LONGEST
               && ChatBubbleUiHelper.is_sticker_style_emoji_message(text);
    }

    private static boolean isLargeEmoji(final MessageReplyHelper.ParsedMessage parsed)
    {
        return parsed != null && parsed.reply == null && isLargeEmoji(parsed.bodyText);
    }

    /**
     * A message of the conversation with one person as a large emoji, without its bubble. Never a refused text of
     * ours (KHANDAQ, C03 delivery, 20.12.2026): it stands in its refused bubble at the size of words, as iOS draws
     * its refused messages.
     */
    static boolean isLargeEmoji(final Message m, final MessageReplyHelper.ParsedMessage parsed)
    {
        return m != null && !refused(m) && isLargeEmoji(parsed);
    }

    private static boolean isLargeEmoji(final GroupMentionHelper.ParsedGroupText parsed)
    {
        return parsed != null && parsed.reply == null && isLargeEmoji(parsed.bodyText);
    }

    /**
     * A message of a group as a large emoji, without its bubble. Never a private one: it keeps its bubble, its lock
     * and its note whatever it holds, even one emoji (DESIGN.md, Bubbles), as on the desktop and on iOS.
     */
    static boolean isLargeEmoji(final GroupMessage m, final GroupMentionHelper.ParsedGroupText parsed)
    {
        return m != null && m.private_message == 0 && isLargeEmoji(parsed);
    }

    // ---- the words, before they are set ----

    /**
     * Before the holder sets the words of a message: the sizes and the inks they keep from then on. The emoji pictures
     * of a text keep the size, and its links the colour, they were set with, so both are the view's by then.
     * KHANDAQ (task 27, docs/DESIGN-emoji.md): the words become what is drawn, without the emoji the rules hide, or
     * "Emoji hidden" in the meta ink when nothing visible is left of them (KhandaqEmojiShown).
     */
    static void beforeText(final EmojiTextViewLinks text, final Message m,
                           final MessageReplyHelper.ParsedMessage parsed)
    {
        final boolean note = KhandaqEmojiShown.draw(text.getContext(), parsed);
        bodySize(text, isLargeEmoji(m, parsed) ? parsed.bodyText : null);
        inkWords(text, fillOf(m));
        if (note)
        {
            text.setTextColor(AirUi.color(text.getContext(), fillOf(m).meta));
        }
    }

    /** The same of a group; a service line is in the caption type, in its own ink. */
    static void beforeGroupText(final EmojiTextViewLinks text, final GroupMessage m,
                                final GroupMentionHelper.ParsedGroupText parsed, final boolean line,
                                final boolean mentionsYou)
    {
        final boolean note = !line && KhandaqEmojiShown.draw(text.getContext(), parsed);
        bodySize(text, !line && isLargeEmoji(m, parsed) ? parsed.bodyText : null);
        if (line)
        {
            textSize(text, R.dimen.kq_text_caption, R.dimen.kq_line_caption);
        }
        inkWords(text, line ? AirBubbleFill.SERVICE : fillOf(m, mentionsYou));
        if (note)
        {
            text.setTextColor(AirUi.color(text.getContext(), fillOf(m, mentionsYou).meta));
        }
    }

    /** The inks of a bubble on the words in it: its ink, its link, and a mention, which is of its ink. */
    static void inkWords(final EmojiTextViewLinks text, final AirBubbleFill fill)
    {
        final Context context = text.getContext();
        final int ink = AirUi.color(context, fill.ink);
        final int link = AirUi.color(context, fill.link);
        text.setTextColor(ink);
        text.setLinkTextColor(link);
        text.setMentionModeColor(ink);
        text.setHashtagModeColor(link);
        text.setUrlModeColor(link);
        text.setPhoneModeColor(link);
        text.setEmailModeColor(link);
        text.setCustomModeColor(link);
        text.setSelectedStateColor(AirUi.color(context, fill.meta));
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 5): a quote line in the meta colour, code on the plate.
        text.setFormatInks(AirUi.color(context, fill.meta), AirUi.color(context, fill.plate));
    }

    // ---- the look of a bubble ----

    /** The side of the bubble of the message {@code id}, its shape and its colours, and where its meta stands. */
    private static void look(final Views views, final long id, final AirBubbleRow.Side side,
                             final AirBubbleLayout.Kind kind, final AirBubbleFill fill)
    {
        final Context context = views.text.getContext();
        final boolean emoji = kind == AirBubbleLayout.Kind.EMOJI;
        if (views.row != null)
        {
            views.row.setSide(side);
        }
        if (views.bubble != null)
        {
            views.bubble.bindMessage(id);
            views.bubble.setLook(kind, fill);
        }
        if (views.frame != null)
        {
            // The meta of a large emoji is a service plate under it.
            views.frame.setPlace(emoji ? AirEntryMetaLayout.Place.UNDER : AirEntryMetaLayout.Place.BY_BODY,
                                 side == AirBubbleRow.Side.END);
            views.frame.setPlateColor(emoji ? AirUi.color(context, AirBubbleFill.SERVICE.fill) : Color.TRANSPARENT);
        }
        views.metaFill = emoji ? AirBubbleFill.SERVICE : fill;
        final int meta = AirUi.color(context, views.metaFill.meta);
        views.time.setTextColor(meta);
        if (views.edited != null)
        {
            views.edited.setTextColor(meta);
        }
        // KHANDAQ (task 16, stage 4): the uses of the message size around the words (message-meta, forward-line,
        // author-name), on every bind, so a list bound after a choice shows it. Redesign v2: the meta in Android's own
        // role `time` (12/15.6, font.android-role), no longer the caption.
        useSize(views.time, R.dimen.kq_text_time, R.dimen.kq_line_time);
        useOwnFace(views.time, KqType.REGULAR);
        useSize(views.edited, R.dimen.kq_text_time, R.dimen.kq_line_time);
        useOwnFace(views.edited, KqType.REGULAR);
        useSize(views.forward, R.dimen.kq_text_label, R.dimen.kq_line_label);
        useOwnFace(views.forward, KqType.MEDIUM);
        // Redesign v2: the author's name in its own role on the phones, author-name (14/600), the kit's .km-author.
        useSize(views.author, R.dimen.kq_text_author_name, R.dimen.kq_line_author_name);
        if (views.more != null)
        {
            views.more.setTextColor(AirUi.color(context, fill.meta));
        }
    }

    /**
     * After the holder has set the text ({@link #beforeText} before it), its links and the location: the look of the
     * bubble. The text keeps the size the user picked in the app's settings, relative to the design's body size.
     */
    static void bindText(final View itemView, final Message m, final MessageReplyHelper.ParsedMessage parsed,
                         final boolean locationBound)
    {
        if (itemView == null || m == null)
        {
            return;
        }
        final Views views = views(itemView);
        if (views.text == null || views.time == null || views.mark == null)
        {
            return;
        }
        final Context context = itemView.getContext();
        final Resources res = context.getResources();
        final boolean outgoing = m.direction == 1;
        final boolean ours = ours(m);
        final boolean callNote = HelperMessageEdit.isLocalCallLogRow(m);
        // KHANDAQ (task 31): a service line of the auto-delete timer is a quiet line in the middle, as in a group.
        final boolean line = AutoDeleteFriend.isLine(m);
        final AirForward.Shown shown = parsed == null || callNote || line ? null : forwardOf(m, parsed.bodyText);
        final boolean cut = !locationBound && !line && parsed != null
                            && AirLongText.isCut(shown == null ? parsed.bodyText : shown.words);
        final AirBubbleFill fill = line ? AirBubbleFill.SERVICE : fillOf(m);

        if (line)
        {
            look(views, m.id, AirBubbleRow.Side.CENTER, AirBubbleLayout.Kind.LINE, AirBubbleFill.SERVICE);
        }
        else
        {
            look(views, m.id, ours ? AirBubbleRow.Side.END : AirBubbleRow.Side.START,
                 !callNote && !locationBound && isLargeEmoji(m, parsed) ? AirBubbleLayout.Kind.EMOJI
                                                                    : AirBubbleLayout.Kind.BUBBLE, fill);
        }
        // KHANDAQ (redesign, E9): a call is an entry with the phone glyph before its words, on a plate as a file's is.
        TextViewCompat.setCompoundDrawablesRelative(views.text, callNote ? callGlyph(context, fill) : null, null,
                                                    null, null);
        views.text.setCompoundDrawablePadding(callNote ? res.getDimensionPixelSize(R.dimen.kq_space_10) : 0);
        views.text.setGravity(Gravity.START | (callNote ? Gravity.CENTER_VERTICAL : Gravity.TOP));
        if (views.frame != null)
        {
            // A call row is not a text: its meta stands beside it, level with its bottom, as beside a file.
            views.frame.setTextBody(!callNote);
        }

        bindTime(views, timeText(context, m, outgoing));
        // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 2): the line of a forward is not what a search finds a
        // message by, and shows no place of its query.
        bindForward(views, shown == null ? null : shown.line, () -> HelperFriend.contact_fallback_label(m.tox_friendpubkey),
                    fill, null);

        if (views.group != null)
        {
            ChatBubbleUiHelper.bind_reply_quote(views.group, parsed == null ? null : parsed.reply,
                                                meta -> HelperReply.scrollToReplyTargetInDirectChat(meta));
            styleQuote(views.group, parsed == null ? null : parsed.reply, fill, false);
        }
        views.spokenQuote = spokenQuote(context, parsed == null ? null : parsed.reply);

        if (views.edited != null)
        {
            views.edited.setText(R.string.message_edited_marker);
            views.edited.setVisibility(m.edited ? View.VISIBLE : View.GONE);
        }
        // KHANDAQ (inbox #185): a tap on it shows what the message said before.
        AirEditHistory.bindMark(views.edited, views.container, m);
        bindMore(views, cut, AirLongTextActivity.KIND_DIRECT, m.id);
        bindRestComes(views, m, cut);

        bindState(views, m);
        serviceLine(views, line);
        if (line)
        {
            views.mark.setVisibility(View.GONE);
        }
    }

    /**
     * KHANDAQ (01.12.2026, #102): where a forwarded message came from, a line of its own over its quote and its words,
     * in the meta colour of its bubble, with the chat's search marked in it as in them. No line in any other message.
     * KHANDAQ (02.12.2026, inbox #113): one line, the outer header's (AirForward.show); {@code authorLabel} is asked
     * only for a line that names the author of the message by the label of their key.
     */
    private static void bindForward(final Views views, @Nullable final AirForward.Line forward,
                                    final Supplier<String> authorLabel, final AirBubbleFill fill,
                                    @Nullable final String search)
    {
        if (views.forward == null)
        {
            return;
        }
        views.forward.setVisibility(forward == null ? View.GONE : View.VISIBLE);
        if (forward == null)
        {
            return;
        }
        final Context context = views.forward.getContext();
        final SpannableString line = new SpannableString(forwardLine(context, forward, authorLabel));
        AirSystemLine.markQuery(context, line, search);
        views.forward.setText(line);
        views.forward.setTextColor(AirUi.color(context, fill.meta));
    }

    /**
     * The words of the line over a forwarded message (design/DESIGN.md, "A forwarded message"): "Forwarded from" and
     * the name, isolated (docs/NAMES.md §6.2), with the group after the dot where the header names one, and "Forwarded"
     * alone, or before the dot and the group, where it names nobody.
     */
    static String forwardLine(final Context context, final AirForward.Line line, final Supplier<String> authorLabel)
    {
        switch (line.kind)
        {
            case AUTHOR:
                return context.getString(R.string.chat_forwarded_from_format, NameRules.isolate(line.name));
            case AUTHOR_LABEL:
                return context.getString(R.string.chat_forwarded_from_format, NameRules.isolate(authorLabel.get()));
            case YOU:
                return context.getString(R.string.chat_forwarded_from_you);
            default:
                final String group = line.group == null ? "" : AirForward.DOT + NameRules.isolate(line.group);
                return line.name.isEmpty() ? context.getString(R.string.chat_forwarded_noname) + group
                                           : context.getString(R.string.chat_forwarded_from_format,
                                                               NameRules.isolate(line.name) + group);
        }
    }

    /** The words of an entry as TalkBack says them: those of a forwarded one after where they came from. */
    private static CharSequence spokenWords(final Views views)
    {
        final CharSequence words = views.text.getText();
        return views.forward == null || views.forward.getVisibility() != View.VISIBLE
               ? words : views.forward.getText() + SpokenJoin.of(views.forward.getContext()).parts + words;
    }

    /**
     * KHANDAQ (inbox #26, 27.11): Read more under an entry that shows only the start of its text (AirLongText); it
     * opens the whole text. Gone, and no button, under every other entry.
     */
    private static void bindMore(final Views views, final boolean cut, final int kind, final long messageId)
    {
        if (views.more == null)
        {
            return;
        }
        views.more.setVisibility(cut ? View.VISIBLE : View.GONE);
        views.more.setOnClickListener(cut ? v -> AirLongTextActivity.open(v.getContext(), kind, messageId) : null);
        views.more.setClickable(cut);
    }

    /**
     * KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push whose words may
     * have been cut ends with an ellipsis, and the line of Read more says instead that the rest comes when its sender is
     * online, a line with no tap. Every other entry has Read more there, as bindMore left it.
     */
    private static void bindRestComes(final Views views, final Message m, final boolean longTextCut)
    {
        if (views.more == null)
        {
            return;
        }
        final Context context = views.more.getContext();
        if ((m.push_row != PushRows.CUT) || longTextCut)
        {
            views.more.setText(R.string.air_entry_read_more);
            return;
        }
        if (views.text != null)
        {
            views.text.append("\u2026");
        }
        final String name = TextUtils.isEmpty(personName) ? HelperFriend.contact_fallback_label(m.tox_friendpubkey)
                                                          : personName;
        views.more.setText(context.getString(R.string.push_row_rest_comes, NameRules.isolate(name)));
        views.more.setVisibility(View.VISIBLE);
        views.more.setOnClickListener(null);
        views.more.setClickable(false);
    }

    /** Whether the entry offers Read more; the line under the text stands while it does. */
    private static boolean showsMore(final Views views)
    {
        return views.more != null && views.more.getVisibility() == View.VISIBLE;
    }

    /**
     * The time of the entry's meta. KHANDAQ (owner, 28.11.2026): it is no column any more, so it takes its own width.
     */
    private static void bindTime(final Views views, final CharSequence time)
    {
        views.time.setText(time);
        views.time.setVisibility(View.VISIBLE);
    }

    /** The phone glyph of a call entry, in the ink and the size of the design's icons, on a plate of its bubble. */
    @Nullable
    private static Drawable callGlyph(final Context context, final AirBubbleFill fill)
    {
        final Drawable icon = AppCompatResources.getDrawable(context, R.drawable.kq_ic_phone);
        final Drawable ground = AppCompatResources.getDrawable(context, R.drawable.air_bg_bubble_plate);
        if (icon == null || ground == null)
        {
            return null;
        }
        final Drawable glyph = DrawableCompat.wrap(icon.mutate());
        DrawableCompat.setTint(glyph, AirUi.color(context, fill.ink));
        final Drawable plate = DrawableCompat.wrap(ground.mutate());
        DrawableCompat.setTint(plate, AirUi.color(context, fill.plate));
        final Resources res = context.getResources();
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_control);
        final int inset = (size - res.getDimensionPixelSize(R.dimen.kq_size_icon)) / 2;
        final LayerDrawable both = new LayerDrawable(new Drawable[]{plate, glyph});
        both.setLayerInset(1, inset, inset, inset, inset);
        both.setBounds(0, 0, size, size);
        return both;
    }

    /**
     * The parts of a bubble that follow the person: the mark, "Retry" and the sentence TalkBack reads. For a payload
     * update, without touching the text.
     */
    static void refreshState(final View itemView, final Message m)
    {
        if (itemView == null || m == null)
        {
            return;
        }
        bindState(views(itemView), m);
    }

    private static void bindState(final Views views, final Message m)
    {
        final Context context = views.text.getContext();
        final boolean outgoing = m.direction == 1;
        // The side and the tint say whose it is, so no name is drawn with one person; TalkBack says it first.
        String fullAuthor = "";
        if (speaksAuthor(m))
        {
            final String name = personName;
            fullAuthor = outgoing ? context.getString(R.string.air_you) : (TextUtils.isEmpty(name) ? "" : name);
        }

        final AirConversationModel.EntryStatus status = statusOf(m);
        // KHANDAQ (accessibility A-06): read from the mark before it shows the new state.
        final boolean notSent = turnsNotSent(views.mark.getTag(R.id.air_entry_status), m.id, status);
        // KHANDAQ (APP-13 a9): and whether it showed this message, whose Retry may hold a focus (showRetry).
        final boolean sameEntry = showed(views.mark.getTag(R.id.air_entry_status), m.id);
        showMark(views.mark, status, m.id, views.metaFill);

        // KHANDAQ (APP-13 a9): the entry says its new state before Retry, going, gives it a focus (showRetry).
        if (views.container != null)
        {
            views.container.setContentDescription(spoken(context, fullAuthor, views.time.getText(), views.spokenQuote,
                                                         spokenWords(views), m.edited, status));
        }
        final boolean failed = status == AirConversationModel.EntryStatus.FAILED;
        if (views.retry != null)
        {
            showRetry(views.retry, views.container, failed, sameEntry);
            views.retry.setOnClickListener(failed ? v -> {
                retried(views.mark, m.id);
                // KHANDAQ (APP-13 a9): the focus on Retry follows the text to the tray, should it go there.
                AirRetryFocus.pressed(v, m.id);
                AirChatPanel.retryEntry(v.getContext(), m);
            } : null);
            views.retry.setClickable(failed);
        }
        // The row under the text holds Read more and Retry; the edited word is in the meta (owner, 28.11.2026). It
        // goes after Retry's focus went to the entry: a row that goes takes the focus in it with it.
        if (views.meta != null)
        {
            views.meta.setVisibility(failed || showsMore(views) ? View.VISIBLE : View.GONE);
        }

        // The container speaks for the entry; the text is reached on its own only for its links.
        final CharSequence shown = views.text.getText();
        final boolean links = shown instanceof Spanned
                              && ((Spanned) shown).getSpans(0, shown.length(), ClickableSpan.class).length > 0;
        views.text.setImportantForAccessibility(links ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                                      : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // KHANDAQ (accessibility A-06, WCAG 4.1.3): one of ours that turns Not sent before the person's eyes is told
        // so, once, with the start of its words (AirChatSpeech); the mark alone changed in silence.
        if (notSent)
        {
            AirChatSpeech.notSent(views.mark, AirChatSpeech.notSentWords(context, shown));
        }
    }

    /**
     * Whether TalkBack says whose an entry of a chat with a person is before its words: not a note of Saved Messages, a
     * call line or a service line of the auto-delete timer (docs/AUTO-DELETE.md section 5.1 rule 8), which are lines of
     * nobody. KHANDAQ (MSG-34 by hand, 15.12.2026): a line of the person's own change was heard as "You, 9:28 PM, Amina
     * set messages to auto-delete after 2 minutes", a local row of ours as every line is.
     */
    static boolean speaksAuthor(final Message m)
    {
        return m != null && !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey)
               && !HelperMessageEdit.isLocalCallLogRow(m) && !AutoDeleteFriend.isLine(m);
    }

    /**
     * Our mark: a clock while it waits or leaves, one check sent, two delivered, red when it was refused.
     * KHANDAQ (0.2.57): two checks in the seen colour once the person's seen watermark covers one sent or delivered.
     */
    static AirConversationModel.EntryStatus statusOf(final Message m)
    {
        // KHANDAQ (task 57, NOT-06): a row from a push wears the clock of a message on its way, and TalkBack says so,
        // until its message takes it (PushRows).
        if (PushRows.isPushRow(m))
        {
            return AirConversationModel.EntryStatus.TRANSIT;
        }
        if (m == null || m.direction != 1 || HelperMessageEdit.isLocalCallLogRow(m) || AutoDeleteFriend.isLine(m)
            || FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey)
            || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_friendpubkey))
        {
            return AirConversationModel.EntryStatus.NONE;
        }
        return AirConversationModel.EntryStatus.ofDirectText(false, m.read,
                                                             MessageDeliveryRetryHelper.isDirectFailed(m),
                                                             m.message_id, personOnline)
                                               .seenIf(HelperMessageSeen.coveredBySeen(m));
    }

    /** The word TalkBack says for a mark, empty for none. */
    static String statusWord(final Context context, final AirConversationModel.EntryStatus status)
    {
        switch (status)
        {
            case TRANSIT:
                return context.getString(R.string.air_delivery_transit);
            case SENDING:
                return context.getString(R.string.air_delivery_sending);
            case SENT:
                return context.getString(R.string.air_delivery_sent);
            case DELIVERED:
                return context.getString(R.string.air_delivery_delivered);
            case SEEN:
                return context.getString(R.string.air_delivery_seen);
            case FAILED:
                return context.getString(R.string.air_delivery_failed);
            case NONE:
            default:
                return "";
        }
    }

    /** Puts the mark of {@code status} on {@code mark} outside a bubble, as a group draws it; tint and opacity as on iOS. */
    static void setMarkIcon(final ImageView mark, final AirConversationModel.EntryStatus status)
    {
        setMarkIcon(mark, status, false);
    }

    /**
     * Puts the mark of {@code status} on {@code mark} outside a bubble: in the tray, in the line of a message's menu.
     * KHANDAQ (0.2.57): in a conversation with one person ({@code direct}) sent and delivered take the muted ink of the
     * time beside them, so that seen stands out; a group, which has no seen, keeps its marks as they were.
     */
    static void setMarkIcon(final ImageView mark, final AirConversationModel.EntryStatus status,
                            final boolean direct)
    {
        final boolean leaving = status == AirConversationModel.EntryStatus.SENDING;
        setMarkIcon(mark, status, direct || leaving ? R.color.kq_ink_3 : R.color.kq_ink, R.color.kq_mark_seen,
                    R.color.kq_transit, R.color.kq_danger);
    }

    /**
     * KHANDAQ (01.12.2026, #102): the mark of {@code status} in a bubble of {@code fill}, or on the plate under a large
     * emoji: the checks and the faint clock in the meta colour, the rest in the colours that mean what they say.
     */
    static void setMarkIcon(final ImageView mark, final AirConversationModel.EntryStatus status,
                            final AirBubbleFill fill)
    {
        setMarkIcon(mark, status, fill.meta, R.color.kq_mark_seen, R.color.kq_transit, R.color.kq_danger);
    }

    /** The mark of {@code status} over a picture, on its plate. */
    static void setMarkIconOverPicture(final ImageView mark, final AirConversationModel.EntryStatus status)
    {
        setMarkIcon(mark, status, R.color.kq_fixed_white, R.color.kq_media_seen, R.color.kq_media_transit,
                    R.color.kq_media_danger);
    }

    private static void setMarkIcon(final ImageView mark, final AirConversationModel.EntryStatus status,
                                    @ColorRes final int checks, @ColorRes final int seen,
                                    @ColorRes final int transit, @ColorRes final int danger)
    {
        final Context context = mark.getContext();
        final int icon;
        final int tint;
        // KHANDAQ (redesign v2): "On its way" and the faint clock are the kit's clock-3.
        switch (status)
        {
            case TRANSIT:
                icon = R.drawable.kq_ic_clock_3;
                tint = transit;
                break;
            case SENDING:
                icon = R.drawable.kq_ic_clock_3;
                tint = checks;
                break;
            case SENT:
                icon = R.drawable.kq_ic_check;
                tint = checks;
                break;
            case DELIVERED:
                icon = R.drawable.kq_ic_check_double;
                tint = checks;
                break;
            case SEEN:
                icon = R.drawable.kq_ic_check_double;
                tint = seen;
                break;
            case FAILED:
                icon = R.drawable.kq_ic_alert;
                tint = danger;
                break;
            case NONE:
            default:
                mark.setImageDrawable(null);
                return;
        }
        mark.setImageResource(icon);
        mark.setImageTintList(ColorStateList.valueOf(AirUi.color(context, tint)));
    }

    static float markAlpha(final AirConversationModel.EntryStatus status)
    {
        return status == AirConversationModel.EntryStatus.SENDING ? SENDING_ALPHA : 1f;
    }

    /** What a mark showed for which message, so a change on the same entry cross-fades, and Not sent is told once. */
    static final class MarkState
    {
        final long messageId;
        final AirConversationModel.EntryStatus status;
        /** Not sent, and its Retry was pressed since: if it stays Not sent, that is told again. */
        final boolean retried;

        MarkState(final long messageId, final AirConversationModel.EntryStatus status)
        {
            this(messageId, status, false);
        }

        MarkState(final long messageId, final AirConversationModel.EntryStatus status, final boolean retried)
        {
            this.messageId = messageId;
            this.status = status;
            this.retried = retried;
        }
    }

    /**
     * KHANDAQ (accessibility A-06, 22.12.2026): whether an entry whose mark showed {@code before} turns Not sent now,
     * before the person's eyes: the mark showed this message in another state (a clock, a check), or showed it Not sent
     * and its Retry was pressed since. An entry drawn anew that was Not sent already, a list drawn again and a holder
     * that showed another message tell nothing: nothing changed on the screen.
     */
    static boolean turnsNotSent(@Nullable final Object before, final long messageId,
                                final AirConversationModel.EntryStatus status)
    {
        if (status != AirConversationModel.EntryStatus.FAILED || !(before instanceof MarkState))
        {
            return false;
        }
        final MarkState shown = (MarkState) before;
        return shown.messageId == messageId && shown.status != AirConversationModel.EntryStatus.NONE
               && (shown.status != AirConversationModel.EntryStatus.FAILED || shown.retried);
    }

    /** Whether the mark of an entry showed {@code messageId} before ({@code before}, its tag): the same entry. */
    static boolean showed(@Nullable final Object before, final long messageId)
    {
        return before instanceof MarkState && ((MarkState) before).messageId == messageId;
    }

    /**
     * KHANDAQ (APP-13 a9, docs/SPOKEN.md section 4, the third way): Retry shows on an entry of ours Not sent and goes
     * as the text goes again, at its press with the person online or by itself (one toxcore refused goes again at
     * the next pass), its entry drawn again in its place. A focus on it, TalkBack's or a keyboard's, went with it, to
     * nowhere or the top of the screen: it goes to the entry itself before Retry goes (AirFocusKeep.handOver), which
     * says its new state, so the person stays with the message the choice was about. A Retry that stays, one gone
     * already and an entry that shows another message now ({@code sameEntry} false) move nothing. With the person
     * away the press takes the text out of the log, and the focus follows it to the tray (AirRetryFocus).
     */
    static void showRetry(@NonNull final View retry, @Nullable final View entry, final boolean failed,
                          final boolean sameEntry)
    {
        if (!failed && sameEntry && entry != null && retry.getVisibility() == View.VISIBLE)
        {
            AirFocusKeep.handOver(retry, entry);
            return;
        }
        retry.setVisibility(failed ? View.VISIBLE : View.GONE);
    }

    /** Retry was pressed on the entry of {@code mark}: if its message stays Not sent, that is told again. */
    static void retried(final ImageView mark, final long messageId)
    {
        final Object shown = mark.getTag(R.id.air_entry_status);
        if (shown instanceof MarkState && ((MarkState) shown).messageId == messageId
            && ((MarkState) shown).status == AirConversationModel.EntryStatus.FAILED)
        {
            mark.setTag(R.id.air_entry_status, new MarkState(messageId, AirConversationModel.EntryStatus.FAILED, true));
        }
    }

    private static void showMark(final ImageView mark, final AirConversationModel.EntryStatus status,
                                 final long messageId, final AirBubbleFill fill)
    {
        final Object before = mark.getTag(R.id.air_entry_status);
        mark.setTag(R.id.air_entry_status, new MarkState(messageId, status));
        mark.animate().cancel();
        if (status == AirConversationModel.EntryStatus.NONE)
        {
            // KHANDAQ (owner, 28.11.2026): gone, not kept invisible: no column waits for a mark, the meta ends
            // with the time.
            mark.setImageDrawable(null);
            mark.setAlpha(1f);
            mark.setVisibility(View.GONE);
            return;
        }
        final float alpha = markAlpha(status);
        mark.setVisibility(View.VISIBLE);
        final boolean change = before instanceof MarkState && ((MarkState) before).messageId == messageId
                               && ((MarkState) before).status != status
                               && ((MarkState) before).status != AirConversationModel.EntryStatus.NONE;
        if (!change || AirUi.reducedMotion() || !mark.isAttachedToWindow())
        {
            setMarkIcon(mark, status, fill);
            mark.setAlpha(alpha);
            return;
        }
        final long half = Math.max(1L, AirUi.duration(mark.getContext(), R.integer.kq_dur_state) / 2L);
        mark.animate().alpha(0f).setDuration(half).withEndAction(() -> {
            setMarkIcon(mark, status, fill);
            mark.animate().alpha(alpha).setDuration(half).start();
        }).start();
    }

    /**
     * KHANDAQ (UX-1): a name as a part of what TalkBack says, of an entry, a file, a row of the list or a hit of the
     * search: isolated (docs/NAMES.md §6.2), so that it does not turn the words around it; "" for none, with no marks.
     */
    static String spokenName(@Nullable final String name)
    {
        return name == null || name.trim().isEmpty() ? "" : NameRules.isolate(name);
    }

    /** One sentence in reading order: who, when, what it answers, what, edited, and the mark of our own. */
    static String spoken(final Context context, final String author, final CharSequence time, final String quote,
                         final CharSequence text, final boolean edited, final AirConversationModel.EntryStatus status)
    {
        final StringBuilder sentence = new StringBuilder();
        final SpokenJoin join = SpokenJoin.of(context);
        append(sentence, spokenName(author), join);
        append(sentence, time == null ? "" : time.toString(), join);
        append(sentence, quote, join);
        append(sentence, text == null ? "" : text.toString(), join);
        if (edited)
        {
            append(sentence, context.getString(R.string.message_edited_marker), join);
        }
        append(sentence, statusWord(context, status), join);
        return sentence.toString();
    }

    /**
     * What TalkBack says of the quote over a reply, "In reply to Amina, the quoted words", as
     * {@link ChatBubbleUiHelper#bind_reply_quote} shows it, one that names nobody as "Reply to a message, Unknown, the
     * quoted words"; "" for an entry that shows none. The container speaks for the entry and TalkBack does not reach
     * the quote under it, so a reply was heard as a message of its own (QA live 0.2.61).
     */
    static String spokenQuote(final Context context, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if (reply == null || reply.previewText == null || reply.previewText.trim().isEmpty())
        {
            return "";
        }
        // KHANDAQ (inbox #115): as the quote names its author.
        final String name = MessageReplyHelper.shownName(reply);
        final String comma = SpokenJoin.of(context).parts;
        final String author;
        if (reply.authorIsSelf)
        {
            author = context.getString(R.string.chat_reply_header_self);
        }
        else if (!name.isEmpty())
        {
            // KHANDAQ (UX-1): as the bar over the field says it, the name isolated (docs/NAMES.md §6.2).
            author = context.getString(R.string.chat_reply_header, NameRules.isolate(name));
        }
        else
        {
            author = context.getString(R.string.chat_reply_header_message) + comma
                     + MessageReplyHelper.shownAuthor(context, reply);
        }
        // KHANDAQ (inbox #10, 27.11): as the quote shows it, of a message deleted here.
        // KHANDAQ (B1): what it says now, as the quote shows it.
        return author + comma + (reply.targetDeleted ? context.getString(R.string.chat_reply_deleted)
                                : MessageReplyHelper.quoteForDisplay(context, MessageReplyHelper.shownWords(context, reply),
                                                                     160));
    }

    private static void append(final StringBuilder sentence, final String part, final SpokenJoin join)
    {
        if (part == null || part.trim().isEmpty())
        {
            return;
        }
        if (sentence.length() > 0)
        {
            sentence.append(join.parts);
        }
        sentence.append(part);
    }

    // ---- a group entry (redesign, stage 3b) ----

    /**
     * What a group entry shows besides its text. The holder works it out: it has the peer lookups and
     * the rules on relayed history (GroupMessageListHolder_text_incoming_not_read).
     */
    static final class GroupEntry
    {
        /** "You", the name, or "Author not confirmed": what stands over the bubble (since W1 without the role). */
        String author = "";
        /**
         * KHANDAQ (redesign v2, W1): what TalkBack says of the author, the name with the founder's or a moderator's role;
         * null for the author as it stands.
         */
        String authorSpoken;
        int authorColor;
        /** "Private message to you" or "Private message to Amina"; null for a message to the group. */
        String privateNote;
        boolean mentionsYou;
        boolean system;
        AirConversationModel.EntryStatus status = AirConversationModel.EntryStatus.NONE;
    }

    /**
     * After the holder has set the text ({@link #beforeGroupText} before it), its mentions, links, location and quote:
     * the look of a group message, the same bubble as in a conversation with one person. Authors are named in full over
     * the first bubble of a run, in their tone, with the founder's or a moderator's role; a message that mentions you
     * and a private one have fills of their own; a service message is a plate in the middle without an author.
     */
    static void bindGroupText(final View itemView, final GroupMessage m,
                              final GroupMentionHelper.ParsedGroupText parsed, final boolean locationBound,
                              final GroupEntry entry)
    {
        if (itemView == null || m == null || entry == null)
        {
            return;
        }
        final Views views = views(itemView);
        if (views.text == null || views.time == null || views.mark == null)
        {
            return;
        }
        final Context context = itemView.getContext();
        final boolean outgoing = m.direction == 1;

        // KHANDAQ (owner, 30.11.2026): a service line is a quiet line in the middle (serviceLine).
        final boolean line = entry.system;
        final AirBubbleFill fill = line ? AirBubbleFill.SERVICE : fillOf(m, entry.mentionsYou);
        // Its words are never read as a message, so never as a forwarded one either.
        final AirForward.Shown shown = line || parsed == null ? null : forwardOf(m, parsed.bodyText);
        final boolean cut = !locationBound && parsed != null
                            && AirLongText.isCut(shown == null ? parsed.bodyText : shown.words);
        if (line)
        {
            look(views, m.id, AirBubbleRow.Side.CENTER, AirBubbleLayout.Kind.LINE, AirBubbleFill.SERVICE);
        }
        else
        {
            look(views, m.id, ours(m) ? AirBubbleRow.Side.END : AirBubbleRow.Side.START,
                 !locationBound && isLargeEmoji(m, parsed) ? AirBubbleLayout.Kind.EMOJI : AirBubbleLayout.Kind.BUBBLE,
                 fill);
        }
        TextViewCompat.setCompoundDrawablesRelative(views.text, null, null, null, null);
        views.text.setCompoundDrawablePadding(0);
        if (views.frame != null)
        {
            views.frame.setTextBody(true);
        }

        bindTime(views, AirUi.localDigits(context, HelperGeneric.format_group_message_time(m, outgoing)));
        bindForward(views, shown == null ? null : shown.line,
                    () -> HelperFriend.member_fallback_label(m.tox_group_peer_pubkey), fill, null);
        if (views.group != null)
        {
            styleQuote(views.group, parsed == null ? null : parsed.reply, fill, true);
        }
        if (views.edited != null)
        {
            views.edited.setText(R.string.message_edited_marker);
            views.edited.setVisibility(m.edited ? View.VISIBLE : View.GONE);
        }
        AirEditHistory.bindMark(views.edited, views.container, m); // inbox #185, as in a conversation with one person
        bindMore(views, cut, AirLongTextActivity.KIND_GROUP, m.id);
        if (views.meta != null)
        {
            views.meta.setVisibility(showsMore(views) ? View.VISIBLE : View.GONE);
        }
        if (views.retry != null)
        {
            views.retry.setVisibility(View.GONE);
            views.retry.setOnClickListener(null);
            views.retry.setClickable(false);
        }
        views.spokenQuote = spokenQuote(context, parsed == null ? null : parsed.reply);
        serviceLine(views, line);
        bindGroupState(views, m, entry);
    }

    /** At most this many lines of a service line; a longer one ends in an ellipsis. */
    static final int SERVICE_LINE_MAX_LINES = 2;

    /**
     * KHANDAQ (owner, 30.11.2026): a service line of a group is a quiet line in the middle of the conversation: since
     * the bubbles (01.12.2026, #102) the caption type in the second ink on the service plate, at most two lines, no
     * meta (TalkBack still says its time with the line). A row used again for any other message gets its look back.
     */
    private static void serviceLine(final Views views, final boolean line)
    {
        views.text.setTextAlignment(line ? View.TEXT_ALIGNMENT_CENTER : View.TEXT_ALIGNMENT_TEXT_START);
        views.text.setMaxLines(line ? SERVICE_LINE_MAX_LINES : Integer.MAX_VALUE);
        views.text.setEllipsize(line ? TextUtils.TruncateAt.END : null);
        if (line)
        {
            views.time.setVisibility(View.GONE);
            if (views.edited != null)
            {
                views.edited.setVisibility(View.GONE);
            }
        }
    }

    /**
     * KHANDAQ (0.2.58): the author over a member's entry in a group opens the member's profile with a tap,
     * as the photo and the name over the old bubble did; {@code open} keeps the holder's rules. TalkBack
     * reaches the name as a button of its own, as it reaches a link in the text. A long press on it is the
     * entry's own (the message's actions), and the list takes a swipe to reply before the name sees it.
     * With {@code open} null the author is words only, as over every other entry: our own, a service line,
     * an author the group could not confirm. The rows of a conversation with one person never call this.
     */
    static void bindAuthorTap(@Nullable final TextView author, @Nullable final View row,
                              @Nullable final View.OnClickListener open)
    {
        if (author == null)
        {
            return;
        }
        final boolean opens = open != null;
        author.setOnClickListener(open);
        // Always taken, as the text's own forwarder does: a long press that the row declines must not
        // become a tap on the name when the finger lifts.
        author.setOnLongClickListener(opens && row != null ? v -> {
            row.performLongClick();
            return true;
        } : null);
        // Null listeners leave the flags as they were: a recycled row that opened a profile must not stay a button.
        author.setClickable(opens);
        author.setLongClickable(opens && row != null);
        author.setImportantForAccessibility(opens ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                                  : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (opens)
        {
            AirUi.markAsButton(author, author.getContext().getString(R.string.group_msg_author_hint));
        }
        else
        {
            author.setAccessibilityDelegate(null);
        }
    }

    // ---- the author's tile beside a group entry (tester 21.11, 8255) ----

    /**
     * From this system text size on, the entries of a group leave the column of the author's tile out so that their
     * text keeps the width, as iOS does at the accessibility sizes; the threshold the redesign's stacked layouts take
     * (AirDossier, AirFileEntry). The name over the first entry of a run still says who wrote it.
     */
    static final float TILE_COLUMN_FONT_SCALE = 1.3f;

    /** Where an entry stands to the column of its author's tile. */
    enum TileSlot
    {
        /** No column: our own entries, a service line, the conversation with one person, the large text sizes. */
        NONE,
        /** The column with the tile in it: the last entry of a run. */
        SHOWN,
        /** The column kept empty, so that the entries of a run keep one line: every other entry of the run. */
        EMPTY
    }

    /**
     * KHANDAQ (tester 21.11, 8255): the tile of the member who wrote a group entry, as Telegram has it. Every entry
     * of another member keeps a column for it before the text, and the last entry of a run shows it,
     * level with the bottom of the entry, while the name stays over the first one. It is the member's tile of the
     * band and the dossier (initials in their tone), or the plain one of an author the group could not confirm
     * (KQ-03) or of none. The holder works it out, as it does the author.
     */
    static final class AuthorTile
    {
        /** The message it was worked out for: a recycled row never shows another message's tile. */
        final long messageId;
        /** The plain tile: neither initials nor a tone, and no tap. */
        final boolean plain;
        final String name;
        final int tone;
        /** What a tap does, the same as a tap on the name; null leaves the tile a picture. */
        @Nullable
        final View.OnClickListener open;
        /**
         * KHANDAQ (inbox #81): the author's key in the group, for the photo of the contact behind them
         * ({@link #bindAuthorPhoto}); null for none.
         */
        @Nullable
        final String memberKey;

        AuthorTile(final long messageId, final boolean plain, @Nullable final String name, final int tone,
                   @Nullable final View.OnClickListener open)
        {
            this(messageId, plain, name, tone, open, null);
        }

        AuthorTile(final long messageId, final boolean plain, @Nullable final String name, final int tone,
                   @Nullable final View.OnClickListener open, @Nullable final String memberKey)
        {
            this.messageId = messageId;
            this.plain = plain;
            this.name = name == null ? "" : name;
            this.tone = tone;
            this.open = open;
            this.memberKey = memberKey;
        }
    }

    /** The slot of an entry: without a tile no column, the tile on the end of a run, the column kept empty before it. */
    static TileSlot tileSlot(final boolean hasTile, final boolean endsRun, final float fontScale)
    {
        if (!hasTile || fontScale >= TILE_COLUMN_FONT_SCALE)
        {
            return TileSlot.NONE;
        }
        return endsRun ? TileSlot.SHOWN : TileSlot.EMPTY;
    }

    /**
     * Draws {@code model} in the tile of a group entry ({@code null} for an entry without one: ours, a service line);
     * its place in the run puts it in its slot ({@link #placeAuthorTile}). A tap on the tile opens the member, as the
     * name does
     * ({@link #bindAuthorTap}), and a long press on it is the entry's (the message's actions). The plain tile, and
     * one without a tap, take no touch: it goes to the entry. TalkBack passes the tile by: the entry says who wrote
     * it, and the name over the first entry of the run is the member's button.
     */
    static void bindAuthorTile(@Nullable final AirTileView tile, @Nullable final View row,
                               @Nullable final GroupMessage m, @Nullable final AuthorTile model)
    {
        if (tile == null || m == null)
        {
            return;
        }
        tile.setTag(R.id.air_entry_tile_model, model);
        if (model != null)
        {
            tile.bind(model.plain ? AirTileView.Kind.UNCONFIRMED : AirTileView.Kind.PERSON, model.plain ? "" : model.name,
                      model.tone);
            bindAuthorPhoto(tile, m);
        }
        final View.OnClickListener open = (model == null || model.plain) ? null : model.open;
        tile.setOnClickListener(open);
        tile.setOnLongClickListener(open != null && row != null ? v -> {
            row.performLongClick();
            return true;
        } : null);
        // Null listeners leave the flags as they were: a recycled tile that opened a member must not stay a button.
        tile.setClickable(open != null);
        tile.setLongClickable(open != null && row != null);
    }

    /**
     * KHANDAQ (inbox #81): over the author's initials, the photo of the contact behind them when we traded IDs with
     * them through this group (AirMemberContacts); again when the group's links come in
     * (GroupMessagelistAdapter.redraw_member_photos). The plain tile of an author the group could not confirm never
     * shows one, and a tile worked out for another message is left alone.
     */
    static void bindAuthorPhoto(@Nullable final AirTileView tile, @Nullable final GroupMessage m)
    {
        if (tile == null || m == null)
        {
            return;
        }
        final Object tag = tile.getTag(R.id.air_entry_tile_model);
        if (!(tag instanceof AuthorTile) || ((AuthorTile) tag).messageId != m.id)
        {
            return;
        }
        final AuthorTile model = (AuthorTile) tag;
        ChatBubbleUiHelper.show_member_photo(tile, model.plain ? null
                                                               : AirMemberContacts.photoOf(m.group_identifier,
                                                                                           model.memberKey));
    }

    /** The tile beside a group entry, a text's or a file's; null for a row without one. */
    @Nullable
    static AirTileView tileOf(final View itemView)
    {
        final AirTileView tile = itemView.findViewById(R.id.air_entry_tile);
        return tile != null ? tile : itemView.<AirTileView>findViewById(R.id.air_file_tile);
    }

    /** The author's name over a group entry, a text's or a file's; null for a row without one. */
    @Nullable
    static TextView authorOf(final View itemView)
    {
        final TextView author = itemView.findViewById(R.id.air_entry_author);
        return author != null ? author : itemView.<TextView>findViewById(R.id.air_file_author);
    }

    /** The author's name over the first bubble of a run ({@code starts}); gone over the others and where there is none. */
    static void showAuthor(@Nullable final TextView author, final boolean starts)
    {
        if (author != null)
        {
            author.setVisibility(starts && !TextUtils.isEmpty(author.getText()) ? View.VISIBLE : View.GONE);
        }
    }

    /** The name over a message of another member; null for ours and for a service line, which draw none. */
    static void nameAuthor(@Nullable final TextView author, @Nullable final String name, final int color)
    {
        if (author == null)
        {
            return;
        }
        // The face of people's words, by the script of the name (task 16, KqType).
        KqType.apply(author, KqType.SEMIBOLD);
        author.setText(KqType.scripted(author.getContext(), name, KqType.SEMIBOLD));
        author.setTextColor(color);
        // Two lines at most, whole at the accessibility sizes.
        author.setMaxLines(KqInterfaceSize.systemScale(author.getResources()) >= TILE_COLUMN_FONT_SCALE
                           ? Integer.MAX_VALUE : AUTHOR_MAX_LINES);
        if (TextUtils.isEmpty(name))
        {
            author.setVisibility(View.GONE);
        }
    }

    /** At most this many lines of an author's name below the accessibility sizes. */
    static final int AUTHOR_MAX_LINES = 2;

    /**
     * Puts the tile of a group entry in its slot by the entry's place in its run ({@code endsRun}: its last bubble),
     * again whenever a neighbour comes or goes and moves the end of the run. A tile the holder worked out for another
     * message (a recycled row it has not bound again) stands for nobody here, so the entry has none. AirBubbleRow
     * keeps the column and stands the tile level with the bottom of the bubble.
     */
    static void placeAuthorTile(@Nullable final AirTileView tile, @Nullable final GroupMessage m,
                                final boolean endsRun)
    {
        if (tile == null || m == null)
        {
            return;
        }
        final Object tag = tile.getTag(R.id.air_entry_tile_model);
        final AuthorTile model = (tag instanceof AuthorTile && ((AuthorTile) tag).messageId == m.id) ? (AuthorTile) tag
                                                                                                       : null;
        // The conversation's own layout at the system's text scale, whatever the interface size (KqInterfaceSize).
        final TileSlot slot = tileSlot(model != null, endsRun, KqInterfaceSize.systemScale(tile.getResources()));
        tile.setVisibility(slot == TileSlot.SHOWN ? View.VISIBLE : slot == TileSlot.EMPTY ? View.INVISIBLE : View.GONE);
    }

    /** The width the column of the tile takes from the content of an entry: the tile and the gap after it, or none. */
    static int authorTileRoom(@Nullable final View tile)
    {
        if (tile == null || tile.getVisibility() == View.GONE)
        {
            return 0;
        }
        final Resources res = tile.getResources();
        // KHANDAQ (redesign v2, W1): the kit's tile of the sender, 32 (tile-sender; it was 28).
        return res.getDimensionPixelSize(R.dimen.kq_size_tile_sender) + res.getDimensionPixelSize(R.dimen.kq_space_8);
    }

    private static void bindGroupState(final Views views, final GroupMessage m, final GroupEntry entry)
    {
        final Context context = views.text.getContext();
        // "You" is drawn nowhere: the side and the tint say it. AirBubbles shows the name over the first of a run.
        nameAuthor(views.author, !entry.system && !ours(m) ? entry.author : null, entry.authorColor);
        // KHANDAQ (26.11.2026): a private message stands out from the messages to the group: its note says who
        // sees it, in the private colour behind a lock, and the bubble has the private fill.
        final boolean privateEntry = !TextUtils.isEmpty(entry.privateNote);
        if (views.note != null)
        {
            views.note.setText(entry.privateNote);
            views.note.setVisibility(privateEntry ? View.VISIBLE : View.GONE);
            bindPrivateNote(views.note, privateEntry);
        }
        // KHANDAQ (owner, 28.11.2026): relayed history without a signature no longer says "sender not verified"
        // under its text, nor to TalkBack: it reads as every other entry of the member (KQ-03 keeps its own name).
        showMark(views.mark, outgoingStatus(m, entry), m.id, views.metaFill);

        if (views.container != null)
        {
            final StringBuilder spokenText = new StringBuilder(
                    spoken(context, (entry.authorSpoken != null) ? entry.authorSpoken : entry.author,
                           views.time.getText(), views.spokenQuote, spokenWords(views),
                           m.edited, outgoingStatus(m, entry)));
            if (!TextUtils.isEmpty(entry.privateNote))
            {
                append(spokenText, entry.privateNote, SpokenJoin.of(context));
            }
            if (entry.mentionsYou && m.direction != 1)
            {
                append(spokenText, context.getString(R.string.air_group_mentions_you), SpokenJoin.of(context));
            }
            views.container.setContentDescription(spokenText.toString());
        }
        final CharSequence shown = views.text.getText();
        // KHANDAQ (owner, 30.11.2026): the names of a service line are buttons of their own over the text, not links.
        final boolean links = (shown instanceof Spanned
                               && ((Spanned) shown).getSpans(0, shown.length(), ClickableSpan.class).length > 0)
                              || AirSystemLine.buttonsOf(views.text) != null;
        views.text.setImportantForAccessibility(links ? View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                                      : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /**
     * The note of a private message: the private colour and the lock before it, at the caption's size; any
     * other entry the row is recycled for gets the note's plain look back.
     */
    private static void bindPrivateNote(final TextView note, final boolean privateEntry)
    {
        final Context context = note.getContext();
        if (!privateEntry)
        {
            note.setTextColor(AirUi.color(context, R.color.kq_ink_2));
            note.setCompoundDrawablesRelative(null, null, null, null);
            return;
        }
        final int ink = AirUi.color(context, R.color.kq_private);
        note.setTextColor(ink);
        final Drawable lock = AppCompatResources.getDrawable(context, R.drawable.kq_ic_lock);
        if (lock != null)
        {
            final Drawable tinted = DrawableCompat.wrap(lock.mutate());
            DrawableCompat.setTint(tinted, ink);
            // KHANDAQ (redesign v2, C06): the kit's small glyph, 16 (it was the size of the words).
            final int size = context.getResources().getDimensionPixelSize(R.dimen.kq_size_icon_small);
            tinted.setBounds(0, 0, size, size);
            note.setCompoundDrawablesRelative(tinted, null, null, null);
            note.setCompoundDrawablePadding(context.getResources().getDimensionPixelSize(R.dimen.kq_space_4));
        }
    }

    private static AirConversationModel.EntryStatus outgoingStatus(final GroupMessage m, final GroupEntry entry)
    {
        return (m.direction == 1 && !entry.system) ? entry.status : AirConversationModel.EntryStatus.NONE;
    }

    /**
     * Our group message's mark: the transit mark while it waits for the group, a clock while it leaves,
     * one check once it left, two once a member's device confirmed it. A private message in a group gets
     * no receipt and counts as sent once the send returned.
     */
    static AirConversationModel.EntryStatus groupStatus(final GroupMessage m, final boolean groupConnected)
    {
        if (m == null || m.direction != 1 || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey))
        {
            return AirConversationModel.EntryStatus.NONE;
        }
        switch (MessageStatusHelper.resolveGroupOutgoing(m))
        {
            case SENDING:
                return groupConnected ? AirConversationModel.EntryStatus.SENDING
                                      : AirConversationModel.EntryStatus.TRANSIT;
            case DELIVERED:
                return AirConversationModel.EntryStatus.DELIVERED;
            case FAILED:
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, The mark): a row of our caption that did not go
                // with its file, the group connected or not; the bind of a group offers no Retry.
                return AirConversationModel.EntryStatus.FAILED;
            case SENT:
            default:
                return AirConversationModel.EntryStatus.SENT;
        }
    }

    // ---- runs of one author ----

    /** Who wrote a group message, when, and whether it takes part in runs (AirBubbleRun). */
    static AirConversationModel.RunKey groupRunKey(final GroupMessage m)
    {
        final long ms = GroupMessageLayoutHelper.effectiveSortTimestampMs(m);
        if (TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey))
        {
            return AirConversationModel.RunKey.line(ms);
        }
        final String author = ours(m) ? ""
                              : (m.tox_group_peer_pubkey == null ? "" : m.tox_group_peer_pubkey.toUpperCase(Locale.ROOT));
        // A private message stands apart from the group's run: its line says to whom it went. KHANDAQ (inbox #65,
        // 29.11.2026): so does an entry the group could not attribute (KQ-03), as on iOS (AirGroupTranscript.runAuthor):
        // it keeps the header "Author not confirmed", and the run of the member it claims does not take it in.
        if (m.private_message != 0)
        {
            return new AirConversationModel.RunKey("private:" + author, ms, false);
        }
        if (GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, m))
        {
            return new AirConversationModel.RunKey("unattributed:" + author, ms, false);
        }
        // KHANDAQ (GRP-16): the block of a topic is no part of what it says (ForumTopicRules.withoutBlock).
        return new AirConversationModel.RunKey(author, ms, !(isText(m.TRIFA_MESSAGE_TYPE) && isLargeEmoji(
                KhandaqEmojiShown.drawn(ForumTopicRules.withoutBlock(m.text)))));
    }

    /** Who wrote a message of the conversation with one person, when, and whether it takes part in runs. */
    static AirConversationModel.RunKey directRunKey(final Message m)
    {
        final boolean outgoing = m.direction == 1;
        final long ms = outgoing ? (m.sent_timestamp > 0 ? m.sent_timestamp : m.rcvd_timestamp)
                                 : (m.rcvd_timestamp > 0 ? m.rcvd_timestamp : m.sent_timestamp);
        if (TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_friendpubkey))
        {
            return AirConversationModel.RunKey.line(ms);
        }
        // A refused text keeps its bubble, one to three emoji too (isLargeEmoji), and so its place in a run.
        return new AirConversationModel.RunKey(runAuthor(m), ms,
                                               !(isText(m.TRIFA_MESSAGE_TYPE) && !refused(m)
                                                 && isLargeEmoji(KhandaqEmojiShown.drawn(m.text))));
    }

    /**
     * Whose run a message of the conversation with one person is in: ours, the person's, or, in Saved Messages, the
     * run of whom the header of a text kept there names (inbox #113), so that two people's forwards stand apart.
     */
    private static String runAuthor(final Message m)
    {
        if (ours(m))
        {
            return "";
        }
        if (!FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey))
        {
            return "peer";
        }
        final AirForward.Shown kept = isText(m.TRIFA_MESSAGE_TYPE) ? null : ForwardLineUi.shownInSaved(m);
        final AirForward.Line line = (kept != null) ? kept.line
                                                    : forwardOf(m, MessageReplyHelper.parse(m.text).bodyText).line;
        return line == null ? "peer" : "said:" + line.name + '\n' + (line.group == null ? "" : line.group);
    }

    private static boolean isText(final int type)
    {
        return type == TRIFA_MSG_TYPE_TEXT.value;
    }

    // ---- sizes ----

    /** The message size of the open profile (task 16, stage 4): a factor of the body at M, 0.8 to 2. */
    static float textFactor()
    {
        return ProfileAppearance.messageSize();
    }

    private static final Object WIDTH_LOCK = new Object();
    private static float widthTextSize = -1f;
    private static String widthLocale = null;
    private static int widthPx = 0;

    /** The clock of a message, in the entry's meta and the tray, in the digits of the app's language. */
    static String timeText(final Context context, final Message m, final boolean outgoing)
    {
        return AirUi.localDigits(context, HelperGeneric.format_chat_message_time(m, outgoing));
    }

    /**
     * The 38dp time column of the in transit tray, widened with the system text size (and for wider digits) so
     * "23:59" stays whole, at most twice as wide. Measured with the paint of {@code time}, a caption in tabular
     * figures. The entries of the log have no time column since 28.11.2026: their time is in the meta.
     */
    static int timeColumnWidth(final TextView time)
    {
        final Resources res = time.getResources();
        // Kept by the size the paint really has, not by the system's font scale: the conversation takes a new
        // scale without being recreated, so its live rows still measure at the old size while the scale is new,
        // and a width kept by the scale was then too narrow for the next screen's larger text.
        final float textSize = time.getTextSize();
        // The old clock formatter keeps the language the app started in; the digits follow the app's (timeText).
        // KHANDAQ (X-9): and the system's clock, 12 or 24 hours, which the times follow (MessageClock).
        final String locale = Locale.getDefault() + "|" + AirUi.locale(time.getContext()) + "|"
                              + MessageClock.twentyFourHours(time.getContext());
        synchronized (WIDTH_LOCK)
        {
            if (widthPx > 0 && textSize == widthTextSize && locale.equals(widthLocale))
            {
                return widthPx;
            }
        }
        float widest = 0f;
        // The widest times of the day on either clock: 00:00 and 23:59, 12:59 and 10:58 on 12 hours.
        final List<String> samples = new ArrayList<>();
        for (final int[] at : new int[][]{{0, 0}, {23, 59}, {12, 59}, {10, 58}, {22, 58}})
        {
            final Calendar sample = Calendar.getInstance();
            sample.set(Calendar.HOUR_OF_DAY, at[0]);
            sample.set(Calendar.MINUTE, at[1]);
            samples.add(MessageClock.timeOfDay(time.getContext(), sample.getTimeInMillis()));
        }
        for (final String sample : samples)
        {
            if (sample != null)
            {
                widest = Math.max(widest, time.getPaint().measureText(AirUi.localDigits(time.getContext(), sample)));
            }
        }
        final int base = res.getDimensionPixelSize(R.dimen.kq_size_time_column_phone);
        final int width = Math.min(2 * base, Math.max(base, (int) Math.ceil(widest)));
        synchronized (WIDTH_LOCK)
        {
            widthTextSize = textSize;
            widthLocale = locale;
            widthPx = width;
        }
        return width;
    }

    // ---- the quote and the reactions ----

    /**
     * The quoted message over a reply ({@link ChatBubbleUiHelper#bind_reply_quote} has put its words): a plate of the
     * bubble, the name in the tone of the quoted person, the words in the bubble's ink, no stripe at the side.
     */
    static void styleQuote(final View group, @Nullable final MessageReplyHelper.ReplyMeta reply,
                           final AirBubbleFill fill, final boolean inGroup)
    {
        final View block = group.findViewById(R.id.chat_reply_quote_block);
        if (block == null || block.getVisibility() != View.VISIBLE)
        {
            return;
        }
        final Context context = group.getContext();
        final Resources res = context.getResources();
        final View bar = group.findViewById(R.id.chat_reply_quote_bar);
        if (bar != null)
        {
            bar.setVisibility(View.GONE);
        }
        block.setBackgroundResource(R.drawable.air_bg_quote);
        block.setBackgroundTintList(ColorStateList.valueOf(AirUi.color(context, fill.plate)));
        final int h = res.getDimensionPixelSize(R.dimen.kq_space_8);
        final int v = res.getDimensionPixelSize(R.dimen.kq_space_4);
        block.setPaddingRelative(h, v, h, v);
        final TextView name = group.findViewById(R.id.chat_reply_quote_name);
        if (name != null)
        {
            // Redesign v2: the name in its own role on the phones, quote-name (13/500), the kit's .km-quote b.
            TextViewCompat.setTextAppearance(name, R.style.TextAppearance_KQ_Quote_Name);
            // The layout asks for bold, which AppCompat keeps across a text appearance: the medium face
            // is already the weight, so the synthetic bold on top of it goes. The face is that of people's
            // words, by the script of the name (task 16, KqType).
            name.setTypeface(KqType.face(context, KqType.MEDIUM), Typeface.NORMAL);
            // KHANDAQ (task 16, stage 4): quote-name and quote-text are uses of the message size.
            useSize(name, R.dimen.kq_text_quote_name, R.dimen.kq_line_quote_name);
            final int ink = quotedColor(context, reply, fill, inGroup);
            name.setTextColor(ink);
            quoteGlyph(name, ink);
        }
        final TextView quoted = group.findViewById(R.id.chat_reply_quote_text);
        if (quoted != null)
        {
            TextViewCompat.setTextAppearance(quoted, R.style.TextAppearance_KQ_Caption);
            useFace(quoted, KqType.REGULAR);
            useSize(quoted, R.dimen.kq_text_caption, R.dimen.kq_line_caption);
            quoted.setTextColor(AirUi.color(context, fill.ink));
        }
    }

    /**
     * KHANDAQ (redesign v2, C03/C06, the kit's .km-quote): the reply glyph before the name of a quote, small (16) and
     * 4 before it, in the name's colour. Made again only when that colour changes, so a bind of the same row draws
     * nothing new.
     */
    static void quoteGlyph(final TextView name, @ColorInt final int ink)
    {
        final Object kept = name.getTag(R.id.chat_reply_quote_name);
        if ((kept instanceof Integer) && ((Integer) kept == ink)
                && (TextViewCompat.getCompoundDrawablesRelative(name)[0] != null))
        {
            return;
        }
        final Context context = name.getContext();
        final Drawable reply = AppCompatResources.getDrawable(context, R.drawable.kq_ic_reply);
        if (reply == null)
        {
            return;
        }
        final Drawable glyph = DrawableCompat.wrap(reply.mutate());
        DrawableCompat.setTint(glyph, ink);
        final Resources res = context.getResources();
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        glyph.setBounds(0, 0, size, size);
        TextViewCompat.setCompoundDrawablesRelative(name, glyph, null, null, null);
        name.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.kq_space_4));
        name.setTag(R.id.chat_reply_quote_name, ink);
    }

    /**
     * The colour of the name over a quote: the tone of the person it is of, ours, or the meta colour for nobody known;
     * in a group with Colored names in groups off, the bubble's ink (docs/TEXT-FORMATTING.md section 7).
     */
    @ColorInt
    static int quotedColor(final Context context, @Nullable final MessageReplyHelper.ReplyMeta reply,
                           final AirBubbleFill fill, final boolean inGroup)
    {
        final boolean self = reply != null && reply.authorIsSelf;
        final boolean nobody = !self && (reply == null || TextUtils.isEmpty(reply.authorKey));
        final int tone = self ? AirUi.youColor(context)
                              : nobody ? 0 : AirUi.toneColor(context, AirModel.Tone.index(reply.authorKey));
        return nameColor(context, inGroup, nobody, tone, fill);
    }

    /**
     * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7, the "names" vectors): the ink of a member's name over a run or
     * over a quote: {@code tone} (the tone of their key, or tone-5 for you), the bubble's ink in a group while Colored
     * names in groups is off, the bubble's meta colour for somebody nobody here knows.
     */
    @ColorInt
    static int nameColor(final Context context, final boolean inGroup, final boolean nobody, @ColorInt final int tone,
                         final AirBubbleFill fill)
    {
        switch (TextFormat.nameInk(inGroup, ChatWordsLook.coloredNamesInGroups(), nobody))
        {
            case TextFormat.INK_META:
                return AirUi.color(context, fill.meta);
            case TextFormat.INK_INK:
                return AirUi.color(context, fill.ink);
            default:
                return tone;
        }
    }

    /**
     * A reaction under a bubble: a pill on the colour of their bubbles, one that holds ours on that of ours. Redesign
     * v2 (the kit's .km-heart): the count at 600, padding 4 and 10; ours on the tint (selected) in the action colour,
     * theirs in the bubble's meta colour, on field-fill inside the bubble (the phones, C03).
     */
    static void styleReactionChip(final TextView chip, final boolean own)
    {
        final Context context = chip.getContext();
        final Resources res = context.getResources();
        TextViewCompat.setTextAppearance(chip, R.style.TextAppearance_KQ_Air_CaptionStrong);
        chip.setIncludeFontPadding(false);
        TextViewCompat.setLineHeight(chip, res.getDimensionPixelSize(R.dimen.kq_line_caption));
        chip.setFontFeatureSettings("tnum");
        chip.setMaxLines(1);
        chip.setTextColor(AirUi.color(context, own ? R.color.kq_accent : AirBubbleFill.OTHER.meta));
        chip.setBackgroundResource(own ? R.drawable.air_bg_reaction_own : R.drawable.air_bg_reaction);
        // KHANDAQ (redesign v2, C03): inside a bubble the ground of theirs is field-fill (AirReactionsLayout.setInside).
        chip.setTag(R.id.air_reaction_own, own);
        final int h = res.getDimensionPixelSize(R.dimen.kq_space_10);
        final int v = res.getDimensionPixelSize(R.dimen.kq_space_4);
        chip.setPaddingRelative(h, v, h, v);
    }

    // ---- arrival ----

    private static final Object ARRIVAL_LOCK = new Object();
    /** A message ({@link AirArrival#key}) to the uptime it begins to come in at. */
    private static final Map<Long, Long> ARRIVALS = new HashMap<>();
    private static long lastUnloaded = 0L;
    /** An arrival nobody draws within this long (scrolled away, another chat) is forgotten. */
    private static final long ARRIVAL_KEEP_MS = 3000L;
    private static Interpolator easeOut = null;

    /** The message of {@code key} ({@link AirArrival#key}) comes in when it is next drawn. */
    static void markArrival(final long key)
    {
        markArrival(key, 0L);
    }

    /**
     * The text of {@code key}, which left the tray, comes in when it is next drawn. Several at once (the tray emptying)
     * come in one by one, {@code kq_dur_stagger} apart; together with reduced motion.
     */
    static void markUnloaded(final Context context, final long key)
    {
        if (context != null)
        {
            markArrival(key, AirUi.reducedMotion() ? 0L : context.getResources().getInteger(R.integer.kq_dur_stagger));
        }
    }

    private static void markArrival(final long key, final long apart)
    {
        if (key == AirArrival.NONE)
        {
            return;
        }
        final long now = SystemClock.uptimeMillis();
        synchronized (ARRIVAL_LOCK)
        {
            final Iterator<Map.Entry<Long, Long>> it = ARRIVALS.entrySet().iterator();
            while (it.hasNext())
            {
                if (now - it.next().getValue() > ARRIVAL_KEEP_MS)
                {
                    it.remove();
                }
            }
            if (ARRIVALS.containsKey(key))
            {
                return;
            }
            final long start = apart > 0L ? Math.max(now, lastUnloaded + apart) : now;
            ARRIVALS.put(key, start);
            if (apart > 0L)
            {
                lastUnloaded = start;
            }
        }
    }

    @Nullable
    private static Long arrivalOf(final long key)
    {
        synchronized (ARRIVAL_LOCK)
        {
            return key == AirArrival.NONE || ARRIVALS.isEmpty() ? null : ARRIVALS.get(key);
        }
    }

    /**
     * The view of the message of {@code key} rises 8dp into place and fades in, or stands in its place. Bound again on
     * the way (the list binds its rows again on an insert), it carries on from where it is. With reduced motion it only
     * fades, in an animation of the view's own, which the system plays when it plays no other.
     */
    static void applyArrival(@Nullable final View view, final long key)
    {
        if (view == null)
        {
            return;
        }
        final Object previous = view.getTag(R.id.air_entry_arrival);
        final Long start = arrivalOf(key);
        final Context context = view.getContext();
        final boolean reduced = AirUi.reducedMotion();
        final long duration = start == null ? 0L : AirUi.duration(context, R.integer.kq_dur_state);
        final long elapsed = start == null ? 0L : SystemClock.uptimeMillis() - start;
        if (start == null || elapsed >= duration)
        {
            if (previous != null)
            {
                view.animate().cancel();
                view.clearAnimation();
                view.setTag(R.id.air_entry_arrival, null);
            }
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        if (previous instanceof Long && (Long) previous == key && (view.getAlpha() < 1f || view.getAnimation() != null))
        {
            // Already coming in on this view: leave the running animation alone.
            return;
        }
        if (easeOut == null)
        {
            easeOut = AnimationUtils.loadInterpolator(context, R.interpolator.kq_ease_out);
        }
        view.animate().cancel();
        view.clearAnimation();
        view.setTag(R.id.air_entry_arrival, key);
        final float done = elapsed <= 0L ? 0f : easeOut.getInterpolation(elapsed / (float) duration);
        if (reduced)
        {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            final AlphaAnimation fade = new AlphaAnimation(done, 1f);
            fade.setInterpolator(easeOut);
            fade.setDuration(Math.min(duration, duration - elapsed));
            view.startAnimation(fade);
            return;
        }
        view.setAlpha(done);
        view.setTranslationY(context.getResources().getDimension(R.dimen.air_reveal_rise) * (1f - done));
        view.animate().alpha(1f).translationY(0f).setInterpolator(easeOut)
            .setStartDelay(elapsed < 0L ? -elapsed : 0L)
            .setDuration(elapsed < 0L ? duration : duration - elapsed)
            .withEndAction(() -> view.setTag(R.id.air_entry_arrival, null))
            .start();
    }
}
