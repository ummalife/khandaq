package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (redesign): the Air list. Rows come from {@link AirModel.ListBuilder}; DiffUtil turns a
 * new snapshot into moves and in-place rebinds, so nothing blinks (change animations are off). KHANDAQ (PRS-03): a
 * person going online is one rebind of their row, the dot on its tile, and no move.
 */
final class AirAdapter extends ListAdapter<AirModel.Row, RecyclerView.ViewHolder>
{
    interface Listener
    {
        void onOpen(AirModel.Entry entry);

        /** Long press: the row's action menu, anchored to the row. */
        boolean onMenu(View anchor, AirModel.Entry entry);

        void onOpenMessage(AirModel.MessageHit hit);

        /** Accept (Join on an invitation) on a request's card; {@code control} is the button (A-19: its row). */
        void onAccept(View control, AirModel.Request request);

        /** Decline on a request's or an invitation's card; {@code control} is the button (A-61: its row). */
        void onDecline(View control, AirModel.Request request);
    }

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_REQUEST = 1;
    private static final int TYPE_ENTRY = 2;
    private static final int TYPE_MESSAGE = 3;
    /** KHANDAQ (CNT-07): a rebind of the marks of the chats chosen only, not of a row's photo and words. */
    private static final Object PAYLOAD_CHOICE = new Object();

    static final DiffUtil.ItemCallback<AirModel.Row> DIFF = new DiffUtil.ItemCallback<AirModel.Row>()
    {
        @Override
        public boolean areItemsTheSame(@NonNull final AirModel.Row first, @NonNull final AirModel.Row second)
        {
            return first.id().equals(second.id());
        }

        @Override
        public boolean areContentsTheSame(@NonNull final AirModel.Row first, @NonNull final AirModel.Row second)
        {
            return first.sameContent(second);
        }
    };

    /**
     * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): what turns {@code before} into {@code after} in a list of
     * people drawn from these entries (AirContactsPage): the rows that came, went, moved or read differently
     * (AirModel.Entry.sameRow), and no other.
     */
    static DiffUtil.DiffResult rowChanges(final List<AirModel.Entry> before, final List<AirModel.Entry> after)
    {
        return DiffUtil.calculateDiff(new DiffUtil.Callback()
        {
            @Override
            public int getOldListSize()
            {
                return before.size();
            }

            @Override
            public int getNewListSize()
            {
                return after.size();
            }

            @Override
            public boolean areItemsTheSame(final int oldPosition, final int newPosition)
            {
                return before.get(oldPosition).id.equals(after.get(newPosition).id);
            }

            @Override
            public boolean areContentsTheSame(final int oldPosition, final int newPosition)
            {
                return before.get(oldPosition).sameRow(after.get(newPosition));
            }
        });
    }

    private final Listener listener;
    private Map<String, ChatBubbleUiHelper.AvatarMeta> photos = Collections.emptyMap();
    /** Entries by id: a found message borrows its chat's tile. */
    private Map<String, AirModel.Entry> entries = Collections.emptyMap();
    private String query = "";
    /** KHANDAQ (CNT-07, 12.12.2026): the chats chosen in the list (AirFragment's); none while nothing is chosen. */
    private AirChatChoice choice;
    /** KHANDAQ (GRP-16): what a list of its own draws on a row after the chat list's binding; none here. */
    @Nullable
    private RowDecor rowDecor = null;

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5): a list of its own on these rows (the topics of a group) draws
     * what is its own on each row, once the row is bound as a chat's: the tile, the mark after the preview (the bell
     * of a muted chat), and what TalkBack hears of the row.
     */
    interface RowDecor
    {
        void decorate(View row, AirTileView tile, ImageView after, AirModel.Entry entry);
    }

    AirAdapter(final Listener listener)
    {
        super(DIFF);
        this.listener = listener;
    }

    /** KHANDAQ (GRP-16): the rows bound from now on are drawn so too; null for none. */
    void setRowDecor(@Nullable final RowDecor next)
    {
        rowDecor = next;
    }

    /** Call before {@link #submitList}: rows bound for the new list read these. */
    void setContext(final Map<String, ChatBubbleUiHelper.AvatarMeta> photos, final Map<String, AirModel.Entry> entries)
    {
        this.photos = photos;
        this.entries = entries;
    }

    /** The chats chosen in the list, which the rows of chats mark while a choice goes on. */
    void setChoice(final AirChatChoice next)
    {
        choice = next;
    }

    /** The choice started, changed or ended: the rows of chats draw their marks again, nothing else. */
    void choiceChanged()
    {
        notifyItemRangeChanged(0, getItemCount(), PAYLOAD_CHOICE);
    }

    /** The highlighted words in found messages follow the line; rebinds only those rows. */
    void setQuery(final String next)
    {
        final String value = next == null ? "" : next.trim();
        if (value.equals(query))
        {
            return;
        }
        query = value;
        final List<AirModel.Row> rows = getCurrentList();
        for (int i = 0; i < rows.size(); i++)
        {
            if (rows.get(i).type == AirModel.Row.Type.MESSAGE)
            {
                notifyItemChanged(i);
            }
        }
    }

    @Override
    public int getItemViewType(final int position)
    {
        switch (getItem(position).type)
        {
            case HEADER:
                return TYPE_HEADER;
            case REQUEST:
                return TYPE_REQUEST;
            case MESSAGE:
                return TYPE_MESSAGE;
            case ENTRY:
            default:
                return TYPE_ENTRY;
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
    {
        final LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        switch (viewType)
        {
            case TYPE_HEADER:
                return new HeaderHolder(inflater.inflate(R.layout.air_section_header, parent, false));
            case TYPE_REQUEST:
                return new RequestHolder(inflater.inflate(R.layout.air_request_card, parent, false));
            case TYPE_MESSAGE:
                return new MessageHolder(inflater.inflate(R.layout.air_message_row, parent, false));
            case TYPE_ENTRY:
            default:
                return new EntryHolder(inflater.inflate(R.layout.air_row, parent, false));
        }
    }

    @Override
    public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
    {
        final AirModel.Row row = getItem(position);
        if (holder instanceof HeaderHolder)
        {
            ((HeaderHolder) holder).bind(row);
        }
        else if (holder instanceof RequestHolder)
        {
            ((RequestHolder) holder).bind(row.item.request);
        }
        else if (holder instanceof MessageHolder)
        {
            ((MessageHolder) holder).bind(row.item.message);
        }
        else if (holder instanceof EntryHolder)
        {
            ((EntryHolder) holder).bind(row.item.entry);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position,
                                 @NonNull final List<Object> payloads)
    {
        if (!payloads.isEmpty() && payloads.stream().allMatch(payload -> payload == PAYLOAD_CHOICE))
        {
            if (holder instanceof EntryHolder)
            {
                ((EntryHolder) holder).bindChoice();
            }
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onViewRecycled(@NonNull final RecyclerView.ViewHolder holder)
    {
        super.onViewRecycled(holder);
        // A recycled row must not keep a photo load aimed at it.
        if (holder instanceof EntryHolder)
        {
            clearPhoto(((EntryHolder) holder).tile);
        }
        else if (holder instanceof MessageHolder)
        {
            clearPhoto(((MessageHolder) holder).tile);
        }
        holder.itemView.animate().cancel();
        holder.itemView.setAlpha(1f);
        holder.itemView.setTranslationY(0f);
    }

    /**
     * KHANDAQ (task 16, stage 4): a row of the list in the profile's density (design/DESIGN.md "Chat list"). Its
     * height is the token's, grown with its two lines at the scale the body text takes (KqTypeScale.rowPx): the
     * system's text size times the interface size, as the activity is made in it (KqInterfaceSize.fontScale, the cap
     * of a role included); the compact one keeps 6dp over and under its lines, so they fit its 56dp at the usual text
     * size.
     */
    /** From this font scale on (Android's large accessibility sizes) a row stacks its parts as the kit's x2. */
    static final float LARGE_ROW_FONT_SCALE = 1.3f;

    /**
     * KHANDAQ (QA on the emulator 18.12.2026; the kit's list at 200 %): with the largest text a row puts the time on a
     * line of its own under the name, gives the name and the last message two lines each, and the flags a line under
     * them: the pin and what is in transit at its start, the reaction, the mention and the unread count at its end. On
     * one line each, the name and the message were cut after a word or two.
     */
    static void stackForLargeText(final View row, final TextView name, final TextView time, final TextView preview,
                                  final View[] atStart, final View[] atEnd)
    {
        final LinearLayout lines = row.findViewById(R.id.air_row_lines);
        if (lines == null || !(time.getParent() instanceof ViewGroup))
        {
            return;
        }
        name.setMaxLines(2);
        preview.setMaxLines(2);
        ((ViewGroup) time.getParent()).removeView(time);
        final LinearLayout.LayoutParams timeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timeParams.topMargin = row.getResources().getDimensionPixelSize(R.dimen.kq_space_2);
        lines.addView(time, 1, timeParams);
        final LinearLayout flags = new LinearLayout(row.getContext());
        flags.setOrientation(LinearLayout.HORIZONTAL);
        flags.setGravity(android.view.Gravity.CENTER_VERTICAL);
        for (final View part : atStart)
        {
            moveTo(flags, part);
        }
        flags.addView(new View(row.getContext()), new LinearLayout.LayoutParams(0, 0, 1f));
        for (final View part : atEnd)
        {
            moveTo(flags, part);
        }
        final LinearLayout.LayoutParams flagsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flagsParams.topMargin = row.getResources().getDimensionPixelSize(R.dimen.kq_space_4);
        lines.addView(flags, flagsParams);
    }

    private static void moveTo(final LinearLayout flags, final View part)
    {
        if (part.getParent() instanceof ViewGroup)
        {
            final ViewGroup.LayoutParams params = part.getLayoutParams();
            ((ViewGroup) part.getParent()).removeView(part);
            flags.addView(part, params);
        }
    }

    static void showDensity(final View row, final String density)
    {
        final Resources res = row.getResources();
        final boolean compact = AppearanceDocument.DENSITY_COMPACT.equals(density);
        row.setMinimumHeight(Math.round(rowDp(res, compact) * res.getDisplayMetrics().density));
        final View lines = row.findViewById(R.id.air_row_lines);
        if (lines != null)
        {
            final int margin = res.getDimensionPixelSize(compact ? R.dimen.kq_space_6 : R.dimen.kq_space_10);
            lines.setPaddingRelative(lines.getPaddingStart(), margin, lines.getPaddingEnd(), margin);
        }
    }

    /** The least height of a row, in dp. */
    static float rowDp(final Resources res, final boolean compact)
    {
        final DisplayMetrics metrics = res.getDisplayMetrics();
        final float body = KqTypeScale.ROW_LINES[0][0];
        final float system = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, body, metrics)
                             / (body * metrics.density);
        return KqTypeScale.rowPx(compact ? KqTypeScale.ROW_PHONE_COMPACT : KqTypeScale.ROW_PHONE,
                                 KqTypeScale.ROW_LINES, 1f, system, KqTypeScale.Spacing.NORMAL);
    }

    private void bindTile(final AirTileView tile, final AirModel.Entry entry)
    {
        bindTile(tile, entry, photos);
    }

    /**
     * The tile of a chat: its kind, initials and tone, then its photo from {@code photos} (the repository's, by
     * {@link AirModel.Entry#photoKey}) or none; the Community's logo. Shared with the Calls tab (AirCallsPage).
     */
    static void bindTile(final AirTileView tile, final AirModel.Entry entry,
                         final Map<String, ChatBubbleUiHelper.AvatarMeta> photos)
    {
        tile.bind(AirUi.tileKind(entry), entry.title, entry.tone);
        if (AirUi.isCommunity(entry))
        {
            // KHANDAQ (0.2.60): the app's icon, never a photo loading into a recycled tile.
            clearPhoto(tile);
            tile.showCommunityLogo();
            return;
        }
        final ChatBubbleUiHelper.AvatarMeta photo = entry.photoKey == null ? null : photos.get(entry.photoKey);
        if (photo != null && photo.loadable)
        {
            tile.showPhoto(true);
            ChatBubbleUiHelper.load_peer_photo(tile.getContext(), photo, tile.photoView());
        }
        else
        {
            clearPhoto(tile);
        }
    }

    private static void clearPhoto(final AirTileView tile)
    {
        try
        {
            GlideApp.with(tile.getContext()).clear(tile.photoView());
        }
        catch (Throwable ignored)
        {
            // The activity is going away; nothing to clear.
        }
        tile.photoView().setImageDrawable(null);
        tile.showPhoto(false);
    }

    /** The ground a row of the list stands on: the surface, or the selected tint of a chosen chat (air_bg_row). */
    static int rowGround(final Context context, final boolean chosen)
    {
        return AirUi.color(context, chosen ? R.color.kq_selected : R.color.kq_surface);
    }

    private static void setMarginStart(final View view, final int px)
    {
        final ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (params.getMarginStart() != px)
        {
            params.setMarginStart(px);
            view.setLayoutParams(params);
        }
    }

    /** A plain span that switches the face only, so it works on API 26 with font resources. */
    static final class FaceSpan extends MetricAffectingSpan
    {
        private final Typeface face;

        FaceSpan(final Typeface face)
        {
            this.face = face;
        }

        @Override
        public void updateDrawState(final TextPaint paint)
        {
            apply(paint);
        }

        @Override
        public void updateMeasureState(@NonNull final TextPaint paint)
        {
            apply(paint);
        }

        private void apply(final Paint paint)
        {
            if (face != null)
            {
                paint.setTypeface(face);
            }
        }
    }

    /** The semibold face of people's words, by the script of the text (task 16, KqType). */
    static Typeface strongFace(final Context context)
    {
        return KqType.face(context, KqType.SEMIBOLD);
    }

    /**
     * KHANDAQ (parity APP-05, design/DESIGN.md "Appearance", the font cascade): a view of the list that shows people's
     * words (a chat's name and preview, a message found, the names and the message of a request) takes the faces of
     * the cascade by script at {@code weight}, as names and message text of a conversation do (KqType): Arabic in an
     * English or Russian interface in Plex Sans Arabic, Cyrillic in an Arabic one in Plex Sans. A type style holds one
     * font file, which gave such letters to the system's face. Our own labels keep their styles. A face the app cannot
     * read leaves the style's.
     */
    static void peopleFace(@Nullable final TextView view, final int weight)
    {
        if (view == null)
        {
            return;
        }
        final Typeface face = KqType.face(view.getContext(), weight);
        if (face != null)
        {
            view.setTypeface(face);
        }
    }

    /** People's words as a view of peopleFace draws them: with the spans of the other faces on Android 8 and 9. */
    static CharSequence peopleWords(final Context context, @Nullable final CharSequence text, final int weight)
    {
        return text == null ? "" : KqType.scripted(context, text, weight);
    }

    // ---- holders ----

    final class HeaderHolder extends RecyclerView.ViewHolder
    {
        final TextView title;
        final AirRollingLabel count;
        private AirModel.SectionKind section;

        HeaderHolder(final View view)
        {
            super(view);
            title = view.findViewById(R.id.air_header_title);
            count = view.findViewById(R.id.air_header_count);
            count.configure(R.style.TextAppearance_KQ_Label, AirUi.color(view.getContext(), R.color.kq_ink_2));
        }

        void bind(final AirModel.Row row)
        {
            final Context context = itemView.getContext();
            final boolean sameSection = row.section == section;
            section = row.section;
            title.setText(sectionTitle(row.section));
            // The number rolls only when it changes under the same heading, not when a holder is reused.
            count.setCount(row.count, AirUi.countText(context, row.count), sameSection);
            itemView.setContentDescription(title.getText() + SpokenJoin.of(context).parts
                                           + AirUi.countText(context, row.count));
        }

        private int sectionTitle(final AirModel.SectionKind kind)
        {
            switch (kind)
            {
                case LIVE:
                    // KHANDAQ (PRS-03): the filter Online only.
                    return R.string.air_section_live;
                case CHATS:
                    // KHANDAQ (PRS-03, O5): every row not pinned, whatever our own node and anybody's presence.
                    return R.string.tab_chats;
                case SAVED:
                    return R.string.air_section_saved;
                case MESSAGES:
                    return R.string.air_section_messages;
                case REQUESTS:
                default:
                    return R.string.air_filter_requests;
            }
        }
    }

    final class RequestHolder extends RecyclerView.ViewHolder
    {
        /** KHANDAQ (redesign v2, C02): the kit's glyph before the title: a person, a group for an invitation. */
        final ImageView glyph;
        final TextView tag;
        final TextView time;
        final TextView message;
        final TextView key;
        /** KHANDAQ (redesign v2, C08): the answers with the kit's glyphs, the check before Accept (Join), the cross before Decline. */
        final AirGlyphButton accept;
        final AirGlyphButton decline;
        /** KHANDAQ (GRP-10): Join with a password, on an invitation to a group only. */
        final TextView joinWithPassword;
        private AirModel.Request request;

        RequestHolder(final View view)
        {
            super(view);
            glyph = view.findViewById(R.id.air_request_glyph);
            tag = view.findViewById(R.id.air_request_tag);
            time = view.findViewById(R.id.air_request_time);
            message = view.findViewById(R.id.air_request_message);
            key = view.findViewById(R.id.air_request_key);
            accept = view.findViewById(R.id.air_request_accept);
            decline = view.findViewById(R.id.air_request_decline);
            joinWithPassword = view.findViewById(R.id.air_request_join_password);
            // The check in the fill's words colour, the cross in the action colour on the soft button (the kit's .id-act).
            // A long answer on a narrow phone keeps its words whole before its glyph.
            accept.setGlyph(R.drawable.kq_ic_check).yieldGlyphToWords();
            decline.setGlyph(R.drawable.kq_ic_x, R.color.kq_accent).yieldGlyphToWords();
            AirUi.markAsButton(accept);
            AirUi.markAsButton(decline);
            AirUi.markAsButton(joinWithPassword);
            joinWithPassword.setOnClickListener(v -> {
                final android.app.Activity activity = AirSheet.activityOf(v.getContext());
                if (request != null && request.kind == AirModel.Request.Kind.GROUP_INVITE && activity != null)
                {
                    AirGroupPasswordPrompt.joinWithPassword(activity, v, request);
                }
            });
            accept.setOnClickListener(v -> {
                if (request != null)
                {
                    listener.onAccept(v, request);
                }
            });
            decline.setOnClickListener(v -> {
                if (request != null)
                {
                    listener.onDecline(v, request);
                }
            });
        }

        void bind(final AirModel.Request next)
        {
            request = next;
            final Context context = itemView.getContext();
            time.setText(next.timeText);
            time.setVisibility(next.timeText.isEmpty() ? View.GONE : View.VISIBLE);
            joinWithPassword.setVisibility(next.kind == AirModel.Request.Kind.GROUP_INVITE ? View.VISIBLE : View.GONE);
            glyph.setImageResource(next.kind == AirModel.Request.Kind.GROUP_INVITE ? R.drawable.kq_ic_users
                                                                                   : R.drawable.kq_ic_user);
            if (next.kind == AirModel.Request.Kind.GROUP_INVITE)
            {
                bindInvite(context, next);
                return;
            }
            if (next.kind == AirModel.Request.Kind.GROUP_CONTACT)
            {
                bindGroupContact(context, next);
                return;
            }
            tag.setText(R.string.air_request_tag);
            accept.setText(R.string.friend_request_accept);
            TextViewCompat.setTextAppearance(message, R.style.TextAppearance_KQ_Body);
            peopleFace(message, KqType.REGULAR);
            message.setTextColor(AirUi.color(context, R.color.kq_ink));
            message.setText(peopleWords(context, next.message, KqType.REGULAR));
            message.setVisibility(next.message.isEmpty() ? View.GONE : View.VISIBLE);

            final String grouped = AirModel.groupedKey(next.publicKey);
            // KHANDAQ (task 25): in a right-to-left language the groups of the key keep their order (they read
            // "EB6A BBDC 0142" in Arabic); the spans below find the key inside its isolates.
            final String shownKey = AirUi.isolatedValue(context, grouped);
            final String line = context.getString(R.string.air_request_key_format, shownKey);
            final SpannableString styled = new SpannableString(line);
            final int at = line.indexOf(grouped);
            if (at >= 0 && !grouped.isEmpty())
            {
                final int end = at + grouped.length();
                styled.setSpan(new FaceSpan(ResourcesCompat.getFont(context, R.font.ibm_plex_mono_medium)), at, end,
                               Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                styled.setSpan(new ForegroundColorSpan(AirUi.color(context, R.color.kq_ink_2)), at, end,
                               Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            key.setText(styled);
            // TalkBack reads the key as one string, without the visual grouping.
            key.setContentDescription(context.getString(R.string.air_request_key_format,
                                                        grouped.replace(" ", "")));
        }

        /**
         * KHANDAQ (26.11.2026): an offer from a member of a group names the member, as they are called there,
         * and the group it came from; Accept is a request's.
         */
        private void bindGroupContact(final Context context, final AirModel.Request next)
        {
            tag.setText(R.string.air_request_tag);
            accept.setText(R.string.friend_request_accept);
            TextViewCompat.setTextAppearance(message, R.style.TextAppearance_KQ_Air_BodyStrong);
            peopleFace(message, KqType.SEMIBOLD);
            message.setTextColor(AirUi.color(context, R.color.kq_ink));
            message.setText(peopleWords(context, next.inviterName, KqType.SEMIBOLD));
            message.setVisibility(next.inviterName.isEmpty() ? View.GONE : View.VISIBLE);
            final String line = next.groupName.isEmpty()
                                ? context.getString(R.string.air_group_contact_from_unnamed)
                                : context.getString(R.string.air_group_contact_from_format, NameRules.isolate(next.groupName));
            // The group's name stands out as the inviter's does on an invitation; a span, not the view's
            // colour, so the row recycled for another request keeps the line's own colour.
            final SpannableString styled = new SpannableString(line);
            final int at = next.groupName.isEmpty() ? -1 : line.indexOf(next.groupName);
            if (at >= 0)
            {
                styled.setSpan(new ForegroundColorSpan(AirUi.color(context, R.color.kq_ink_2)), at,
                               at + next.groupName.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            key.setText(styled);
            key.setContentDescription(line);
        }

        /**
         * An invitation names the group and the contact who invites; while they are offline it says that
         * joining waits for them, since toxcore joins through them (E12). KHANDAQ (PRS-02): not of a contact whose
         * presence shows approximately: Join says it, once it is tapped.
         */
        private void bindInvite(final Context context, final AirModel.Request next)
        {
            tag.setText(R.string.air_invite_tag);
            accept.setText(R.string.air_invite_join);
            TextViewCompat.setTextAppearance(message, R.style.TextAppearance_KQ_Air_BodyStrong);
            peopleFace(message, KqType.SEMIBOLD);
            message.setTextColor(AirUi.color(context, R.color.kq_ink));
            message.setText(peopleWords(context, next.groupName, KqType.SEMIBOLD));
            message.setVisibility(next.groupName.isEmpty() ? View.GONE : View.VISIBLE);

            String line = context.getString(R.string.air_invite_from_format, NameRules.isolate(next.inviterName));
            if (next.saysInviterAway())
            {
                line = line + " " + context.getString(R.string.air_invite_wait_format, NameRules.isolate(next.inviterName));
            }
            final SpannableString styled = new SpannableString(line);
            final String name = next.inviterName;
            int at = name.isEmpty() ? -1 : line.indexOf(name);
            while (at >= 0)
            {
                styled.setSpan(new ForegroundColorSpan(AirUi.color(context, R.color.kq_ink_2)), at, at + name.length(),
                               Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                at = line.indexOf(name, at + name.length());
            }
            key.setText(styled);
            key.setContentDescription(line);
        }
    }

    final class EntryHolder extends RecyclerView.ViewHolder
    {
        final AirTileView tile;
        final TextView name;
        final TextView time;
        final ImageView delivery;
        final TextView preview;
        final View transit;
        final TextView transitText;
        /** KHANDAQ (task 19 B): the disc of a new reaction and the @ of an unread mention, before the count. */
        final TextView reaction;
        final TextView mention;
        final TextView unread;
        final ImageView pin;
        /** KHANDAQ (redesign v2, C02): the kit's bell off of a muted chat. */
        final ImageView muted;
        /** KHANDAQ (CNT-07): the round check of a chat while chats are chosen. */
        final ImageView check;
        /** What TalkBack hears of the row while chats are chosen: a check box, ticked or not. */
        private boolean markable;
        private boolean marked;
        private AirModel.Entry entry;
        /** The density the row shows, so a bind in the same one lays nothing out again. */
        private String density;

        EntryHolder(final View view)
        {
            super(view);
            tile = view.findViewById(R.id.air_row_tile);
            name = view.findViewById(R.id.air_row_name);
            time = view.findViewById(R.id.air_row_time);
            delivery = view.findViewById(R.id.air_row_delivery);
            preview = view.findViewById(R.id.air_row_preview);
            transit = view.findViewById(R.id.air_row_transit);
            transitText = view.findViewById(R.id.air_row_transit_text);
            reaction = view.findViewById(R.id.air_row_reaction);
            mention = view.findViewById(R.id.air_row_mention);
            unread = view.findViewById(R.id.air_row_unread);
            pin = view.findViewById(R.id.air_row_pin);
            muted = view.findViewById(R.id.air_row_muted);
            check = view.findViewById(R.id.air_row_check);
            if (view.getResources().getConfiguration().fontScale >= LARGE_ROW_FONT_SCALE)
            {
                stackForLargeText(view, name, time, preview, new View[]{pin, transit},
                                  new View[]{reaction, mention, unread});
            }
            peopleFace(name, KqType.SEMIBOLD);
            peopleFace(preview, KqType.REGULAR);
            // One delegate for the holder's life: RecyclerView keeps the row's own delegate under its own, and reads
            // the state of this moment through it.
            ViewCompat.setAccessibilityDelegate(view, new AccessibilityDelegateCompat()
            {
                @Override
                public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                              @NonNull final AccessibilityNodeInfoCompat info)
                {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    if (markable)
                    {
                        info.setCheckable(true);
                        info.setChecked(marked);
                    }
                }
            });
            time.setFontFeatureSettings("tnum");
            transitText.setFontFeatureSettings("tnum");
            unread.setFontFeatureSettings("tnum");
            view.setOnClickListener(v -> {
                if (entry != null)
                {
                    listener.onOpen(entry);
                }
            });
            view.setOnLongClickListener(v -> entry != null && listener.onMenu(v, entry));
        }

        void bind(final AirModel.Entry next)
        {
            // The dot fades only when the same chat's presence changes, never when a holder is reused for another.
            final boolean sameChat = entry != null && entry.id.equals(next.id);
            entry = next;
            final Context context = itemView.getContext();
            final String shown = ProfileAppearance.density();
            if (!shown.equals(density))
            {
                density = shown;
                showDensity(itemView, shown);
            }
            bindTile(tile, next);
            // KHANDAQ (PRS-01, redesign v2): presence is the dot on the tile; the words of the reach left the row
            // (docs/DESIGN-online-badge.md, decision O1) and stay in what TalkBack says of it (AirUi.rowDescription).
            tile.setPresence(next.presenceDot(), rowGround(context, false), sameChat);
            name.setText(peopleWords(context, next.title, KqType.SEMIBOLD));

            // The kit's "fresh" row: the time in the accent and the last message in ink while there is unread.
            final boolean fresh = next.unreadCount > 0;
            final boolean hasTime = !next.timeText.isEmpty();
            time.setText(next.timeText);
            time.setVisibility(hasTime ? View.VISIBLE : View.GONE);
            time.setTextColor(AirUi.color(context, fresh ? R.color.kq_accent : R.color.kq_ink_2));

            // KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): before the words of a message only.
            final AirModel.Delivery mark = next.shownDelivery();
            final boolean hasDelivery = mark != null;
            if (hasDelivery)
            {
                delivery.setVisibility(View.VISIBLE);
                final int icon;
                final int tint;
                switch (mark)
                {
                    case TRANSIT:
                        // The kit's "on its way" (COORDINATION icons): clock-3, as the flag of the row.
                        icon = R.drawable.kq_ic_clock_3;
                        tint = R.color.kq_transit;
                        break;
                    case DELIVERED:
                        icon = R.drawable.kq_ic_check_double;
                        // KHANDAQ (0.2.57): muted like the time beside it in a row of one person, where seen has
                        // a colour of its own; a group has no seen and keeps its mark as it was.
                        tint = next.kind == AirModel.EntryKind.GROUP ? R.color.kq_ink : R.color.kq_ink_3;
                        break;
                    // KHANDAQ (01.12.2026, #102): the seen mark of every conversation.
                    case SEEN:
                        icon = R.drawable.kq_ic_check_double;
                        tint = R.color.kq_mark_seen;
                        break;
                    case SENT:
                    default:
                        icon = R.drawable.kq_ic_check;
                        tint = R.color.kq_ink_3;
                        break;
                }
                delivery.setImageResource(icon);
                ImageViewCompat.setImageTintList(delivery, ColorStateList.valueOf(AirUi.color(context, tint)));
            }
            else
            {
                delivery.setVisibility(View.GONE);
            }
            setMarginStart(preview, hasDelivery ? context.getResources().getDimensionPixelSize(R.dimen.kq_space_4) : 0);

            // KHANDAQ (redesign v2, C02): a group's sender strong before a middle dot, a media's glyph before its word.
            preview.setText(AirRowPreview.line(context, next));
            preview.setVisibility(next.preview.isEmpty() ? View.GONE : View.VISIBLE);
            preview.setTextColor(AirUi.color(context, next.previewStyle == AirModel.PreviewStyle.HINT ? R.color.kq_ink_3
                                                      : fresh ? R.color.kq_ink : R.color.kq_ink_2));

            if (next.transitCount > 0)
            {
                transit.setVisibility(View.VISIBLE);
                transitText.setText(AirUi.countText(context, next.transitCount));
            }
            else
            {
                transit.setVisibility(View.GONE);
            }
            // KHANDAQ (task 19 B): transit, a new reaction, @, the unread count, the pin (ChatBadges.rowFlags); the
            // layout holds them in that order and mirrors it right to left.
            final java.util.List<ChatBadges.RowFlag> flags = next.flags();
            if (flags.contains(ChatBadges.RowFlag.REACTION))
            {
                reaction.setVisibility(View.VISIBLE);
                reaction.setText(next.reactionEmoji);
            }
            else
            {
                reaction.setVisibility(View.GONE);
                reaction.setText("");
            }
            mention.setVisibility(flags.contains(ChatBadges.RowFlag.MENTION) ? View.VISIBLE : View.GONE);
            if (flags.contains(ChatBadges.RowFlag.UNREAD))
            {
                unread.setVisibility(View.VISIBLE);
                unread.setText(AirUi.countText(context, next.unreadCount));
            }
            else
            {
                unread.setVisibility(View.GONE);
            }
            // KHANDAQ (wave 1, 30.11.2026): as in Telegram, the unread count takes the place of the pin; since task
            // 19 B a new reaction and an unread mention too (AirModel.Entry.pinMarkShows, the PIN of flags()).
            pin.setVisibility(next.pinMarkShows() ? View.VISIBLE : View.GONE);
            // KHANDAQ (redesign v2, C02): the kit's bell off of a muted chat, after the preview.
            muted.setVisibility(next.muted ? View.VISIBLE : View.GONE);

            itemView.setContentDescription(AirUi.rowDescription(context, next));
            if (rowDecor != null)
            {
                rowDecor.decorate(itemView, tile, muted, next);
            }
            bindChoice();
        }

        /**
         * KHANDAQ (CNT-07, 12.12.2026): while chats are chosen every row moves aside for the marks, as the desktop's
         * and iOS's do; a chat that can be chosen shows its round check, a chosen one stands on the selected ground,
         * and TalkBack hears it as checkable and checked. A contact with no conversation has no mark.
         */
        void bindChoice()
        {
            final AirModel.Entry shown = entry;
            if (shown == null)
            {
                return;
            }
            final Context context = itemView.getContext();
            final boolean choosing = choice != null && choice.isActive();
            final boolean choosable = choosing && AirChatChoice.isChoosable(shown);
            final boolean chosen = choosable && choice.contains(shown.id);
            check.setVisibility(choosing ? (choosable ? View.VISIBLE : View.INVISIBLE) : View.GONE);
            if (choosable)
            {
                AirUi.drawRoundCheck(context, check, chosen);
            }
            final Resources res = context.getResources();
            final int aside = choosing ? res.getDimensionPixelSize(R.dimen.kq_size_badge)
                                         + res.getDimensionPixelSize(R.dimen.kq_space_12) : 0;
            setMarginStart(tile, res.getDimensionPixelSize(R.dimen.kq_space_16) + aside);
            setMarginStart(itemView.findViewById(R.id.air_row_lines),
                           res.getDimensionPixelSize(R.dimen.air_text_start) + aside);
            itemView.setActivated(chosen);
            // The ring of the online dot is cut in the ground the row stands on.
            tile.setPresence(tile.presenceShown(), rowGround(context, chosen), false);
            markable = choosable;
            marked = chosen;
            // KHANDAQ (G-36): no long press while chats are chosen. It opens the menu, which a row has not then
            // (AirFragment.onMenu), and TalkBack offered it all the same, with nothing coming of it.
            itemView.setLongClickable(!choosing);
        }
    }

    final class MessageHolder extends RecyclerView.ViewHolder
    {
        final AirTileView tile;
        final TextView title;
        final TextView time;
        final TextView snippet;
        private AirModel.MessageHit hit;

        MessageHolder(final View view)
        {
            super(view);
            tile = view.findViewById(R.id.air_message_tile);
            title = view.findViewById(R.id.air_message_title);
            time = view.findViewById(R.id.air_message_time);
            snippet = view.findViewById(R.id.air_message_snippet);
            time.setFontFeatureSettings("tnum");
            peopleFace(title, KqType.SEMIBOLD);
            peopleFace(snippet, KqType.REGULAR);
            view.setOnClickListener(v -> {
                if (hit != null)
                {
                    listener.onOpenMessage(hit);
                }
            });
        }

        void bind(final AirModel.MessageHit next)
        {
            hit = next;
            final Context context = itemView.getContext();
            final AirModel.Entry chat = entries.get(next.chatId);
            if (chat != null)
            {
                bindTile(tile, chat);
            }
            else
            {
                tile.bind(AirTileView.Kind.PERSON, next.title, AirModel.Tone.index(next.chatId));
                clearPhoto(tile);
            }
            title.setText(peopleWords(context, next.title, KqType.SEMIBOLD));
            time.setText(next.timeText);
            time.setVisibility(next.timeText.isEmpty() ? View.GONE : View.VISIBLE);

            // KHANDAQ (redesign v2, C02): a group's message after who wrote it and a dot, as the kit's row (the name
            // isolated, docs/NAMES.md §6.2); the match strong in ink on the tint, as the kit's mark.
            final String before = next.author.isEmpty() ? "" : NameRules.isolate(next.author) + " \u00b7 ";
            final SpannableString styled = new SpannableString(before + next.snippet);
            final Typeface strong = strongFace(context);
            final int ink = AirUi.color(context, R.color.kq_ink);
            final int tint = AirUi.color(context, R.color.kq_selected);
            for (final int[] range : AirModel.matchRanges(next.snippet, query))
            {
                final int start = before.length() + range[0];
                final int end = before.length() + range[1];
                styled.setSpan(new FaceSpan(strong), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                styled.setSpan(new ForegroundColorSpan(ink), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                styled.setSpan(new BackgroundColorSpan(tint), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            snippet.setText(styled);
            // KHANDAQ (UX-1): the chat's name isolated before the words found (docs/NAMES.md §6.2).
            final String comma = SpokenJoin.of(context).parts;
            itemView.setContentDescription(AirTranscript.spokenName(next.title) + comma
                                           + (next.author.isEmpty() ? "" : NameRules.isolate(next.author) + comma)
                                           + next.snippet + (next.timeText.isEmpty() ? "" : comma + next.timeText));
        }
    }

    // ---- the empty state under the list ----

    interface EmptyListener
    {
        void onEmptyAction(AirModel.EmptyState state);
    }

    /** One row under the list when the filter or the line has nothing; saved messages can stay above it. */
    /**
     * KHANDAQ (redesign v2, C02): the kit's badge of a state in an air_empty view, the soft accent at state-badge with
     * the corners of a tile of its side (avatar-corner), as the kit's .vbadge. The list's empty states and the Calls
     * tab's.
     */
    static void groundEmptyBadge(final View empty)
    {
        final Context context = empty.getContext();
        final Resources res = context.getResources();
        final GradientDrawable ground = new GradientDrawable();
        ground.setColor(AirUi.color(context, R.color.kq_selected));
        ground.setCornerRadius(res.getDimension(R.dimen.kq_size_state_badge)
                               * ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner));
        empty.findViewById(R.id.air_empty_badge).setBackground(ground);
    }

    static final class EmptyFooter extends RecyclerView.Adapter<EmptyFooter.Holder>
    {
        private final EmptyListener listener;
        private AirModel.EmptyState state;
        /** Our own node, whose state titles {@link AirModel.EmptyState#PRESENCE_UNKNOWN}. */
        private AirModel.NetworkState node = AirModel.NetworkState.CONNECTING;

        EmptyFooter(final EmptyListener listener)
        {
            this.listener = listener;
        }

        void setState(final AirModel.EmptyState next, final AirModel.NetworkState ownNode)
        {
            final AirModel.NetworkState nextNode = ownNode == null ? AirModel.NetworkState.CONNECTING : ownNode;
            if (next == state)
            {
                if (next == AirModel.EmptyState.PRESENCE_UNKNOWN && nextNode != node)
                {
                    node = nextNode;
                    notifyItemChanged(0);
                }
                return;
            }
            node = nextNode;
            final AirModel.EmptyState previous = state;
            state = next;
            if (previous == null)
            {
                notifyItemInserted(0);
            }
            else if (next == null)
            {
                notifyItemRemoved(0);
            }
            else
            {
                notifyItemChanged(0);
            }
        }

        AirModel.EmptyState state()
        {
            return state;
        }

        @Override
        public int getItemCount()
        {
            return state == null ? 0 : 1;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.air_empty, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position)
        {
            holder.bind(state, node);
        }

        final class Holder extends RecyclerView.ViewHolder
        {
            final ImageView glyph;
            final TextView title;
            final TextView body;
            final TextView action;

            Holder(final View view)
            {
                super(view);
                groundEmptyBadge(view);
                glyph = view.findViewById(R.id.air_empty_glyph);
                title = view.findViewById(R.id.air_empty_title);
                body = view.findViewById(R.id.air_empty_body);
                action = view.findViewById(R.id.air_empty_action);
                AirUi.markAsButton(action);
                action.setOnClickListener(v -> {
                    if (state != null)
                    {
                        listener.onEmptyAction(state);
                    }
                });
            }

            void bind(final AirModel.EmptyState next, final AirModel.NetworkState ownNode)
            {
                glyph.setImageResource(glyphOf(next));
                switch (next)
                {
                    case NO_ONLINE:
                        title.setText(R.string.air_empty_no_online_title);
                        body.setText(R.string.air_empty_no_online_body);
                        action.setText(R.string.air_empty_show_all);
                        break;
                    case PRESENCE_UNKNOWN:
                        // KHANDAQ (CNT-14): the words of the connection band for our node; never "Nobody online".
                        title.setText(AirNetworkActivity.titleOf(ownNode));
                        body.setText(R.string.air_empty_no_online_body);
                        action.setText(R.string.air_empty_show_all);
                        break;
                    case PRESENCE_HIDDEN:
                        // KHANDAQ (PRS-02): why it is empty is our own setting, which the button opens.
                        title.setText(R.string.air_empty_presence_hidden_title);
                        body.setText(R.string.air_empty_presence_hidden_body);
                        action.setText(R.string.air_empty_presence_hidden_open);
                        break;
                    case NOTHING_YET:
                        title.setText(R.string.air_empty_nothing_title);
                        body.setText(R.string.air_empty_nothing_body);
                        action.setText(R.string.air_new_contact);
                        break;
                    case NO_MATCH:
                        title.setText(R.string.air_empty_no_match_title);
                        body.setText(R.string.air_empty_no_match_body);
                        action.setText(R.string.cancel);
                        break;
                    case NO_REQUESTS:
                        title.setText(R.string.air_empty_no_requests_title);
                        body.setText(R.string.air_empty_no_requests_body);
                        action.setText(R.string.air_empty_show_all);
                        break;
                    case NO_TRANSIT:
                        title.setText(R.string.air_empty_no_transit_title);
                        body.setText(R.string.air_empty_no_transit_body);
                        action.setText(R.string.air_empty_show_all);
                        break;
                    case NO_FAVORITES:
                    default:
                        title.setText(R.string.air_empty_no_favorites_title);
                        body.setText(R.string.air_empty_no_favorites_body);
                        action.setText(R.string.air_empty_show_all);
                        break;
                }
            }
        }
    }

    /**
     * KHANDAQ (redesign v2, C02): the glyph on the badge of an empty state: the list's own (messages) when there is
     * nothing yet, else the glyph of what is missing.
     */
    @DrawableRes
    static int glyphOf(@Nullable final AirModel.EmptyState state)
    {
        if (state == null)
        {
            return R.drawable.kq_ic_messages_square;
        }
        switch (state)
        {
            case NO_MATCH:
                return R.drawable.kq_ic_search;
            case NO_REQUESTS:
                return R.drawable.kq_ic_user_plus;
            case NO_TRANSIT:
                return R.drawable.kq_ic_clock_3;
            case NO_FAVORITES:
                return R.drawable.kq_ic_heart;
            case NO_ONLINE:
                return R.drawable.kq_ic_users;
            case PRESENCE_UNKNOWN:
                return R.drawable.kq_ic_network;
            case PRESENCE_HIDDEN:
                // The glyph of the setting it speaks of (Settings, Privacy).
                return R.drawable.kq_ic_circle_dot;
            case NOTHING_YET:
            default:
                return R.drawable.kq_ic_messages_square;
        }
    }

    /** Callback of the row "New contact with this ID". */
    interface CommandIdListener
    {
        void onCommandIdRow(String hex);
    }

    /**
     * The row "New contact with this ID" over the list (E3), there while the command line holds the start
     * of an ID: 12 to 75 hex characters with a digit. Its note says what is missing or wrong so far.
     */
    static final class CommandIdRow extends RecyclerView.Adapter<CommandIdRow.Holder>
    {
        private final CommandIdListener listener;
        private String hex;
        private String note = "";

        CommandIdRow(final CommandIdListener listener)
        {
            this.listener = listener;
        }

        /** Shows the row for this start of an ID with its note, or hides it for null. */
        void show(final String nextHex, final String nextNote)
        {
            final boolean was = hex != null;
            final String text = nextNote == null ? "" : nextNote;
            if (was && nextHex != null && nextHex.equals(hex) && text.equals(note))
            {
                return;
            }
            hex = nextHex;
            note = text;
            if (was && nextHex == null)
            {
                notifyItemRemoved(0);
            }
            else if (!was && nextHex != null)
            {
                notifyItemInserted(0);
            }
            else if (nextHex != null)
            {
                notifyItemChanged(0);
            }
        }

        boolean shown()
        {
            return hex != null;
        }

        @Override
        public int getItemCount()
        {
            return hex == null ? 0 : 1;
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.air_command_id_row, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull final Holder holder, final int position)
        {
            holder.note.setText(note);
            holder.itemView.setContentDescription(
                    holder.itemView.getContext().getString(R.string.air_cmd_new_contact)
                    + SpokenJoin.of(holder.itemView.getContext()).parts + note);
        }

        final class Holder extends RecyclerView.ViewHolder
        {
            final TextView note;

            Holder(final View view)
            {
                super(view);
                note = view.findViewById(R.id.air_command_id_note);
                final AirTileView tile = view.findViewById(R.id.air_command_id_tile);
                tile.bind(AirTileView.Kind.PENDING, "", 0);
                AirUi.markAsButton(view);
                view.setOnClickListener(v -> {
                    if (hex != null)
                    {
                        listener.onCommandIdRow(hex);
                    }
                });
            }
        }
    }
}
