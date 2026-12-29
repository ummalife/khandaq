package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.DimenRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.IdRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.annotation.StyleRes;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.widget.TooltipCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, Air): the parts every settings-like screen is built from, mirroring AirKit and
 * AirScrollController.addSection on iOS: a section heading, rows flush on a surface plate, the words
 * under a section, buttons and a key in groups of four. Screens build them in code, so the same
 * section reads the same in the settings tab, the Blocked screen and the screens after them.
 */
final class AirScreenKit
{
    /** Callback of a segmented control: the index of the option chosen. */
    interface SegmentListener
    {
        void onSegmentPicked(int index);
    }

    private AirScreenKit()
    {
    }

    static TextView text(final Context context, @StyleRes final int appearance, final int colorRes)
    {
        final TextView view = new TextView(context);
        TextViewCompat.setTextAppearance(view, appearance);
        view.setTextColor(AirUi.color(context, colorRes));
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        return view;
    }

    /**
     * A section heading, announced as a heading. KHANDAQ (redesign v2): the kit's {@code h3.id-title} (its
     * {@code head()} and {@code group()} over a card, 600 in the ink), the use {@code section-head} of the type uses:
     * {@code heading} 600, as the field's label and as the section heads on iOS.
     */
    static TextView heading(final Context context, final CharSequence title)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        view.setText(title);
        ViewCompat.setAccessibilityHeading(view, true);
        return view;
    }

    /** Words that explain a screen, above its rows or in place of them. */
    static TextView body(final Context context, final CharSequence words)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        view.setText(words);
        return view;
    }

    /** The quiet line under a section, for a consequence the rows do not say themselves. */
    static TextView note(final Context context, final CharSequence words)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        view.setText(words);
        return view;
    }

    /** The surface plate rows sit on, edge to edge, with the card radius. */
    static LinearLayout plate(final Context context)
    {
        final LinearLayout plate = new LinearLayout(context);
        plate.setOrientation(LinearLayout.VERTICAL);
        plate.setBackgroundResource(R.drawable.air_bg_plate);
        plate.setClipToOutline(true);
        return plate;
    }

    /** A plate holding the rows, for a section that is a list. */
    static LinearLayout plateOf(final Context context, final View... rows)
    {
        final LinearLayout plate = plate(context);
        for (View row : rows)
        {
            if (row != null)
            {
                plate.addView(row, matchWidth());
            }
        }
        return plate;
    }

    /**
     * Appends a section to a screen's column: its heading, its parts and the note, 8dp apart; 24dp above
     * it when another section comes first. Either text may be null.
     */
    static LinearLayout addSection(final LinearLayout column, @Nullable final CharSequence title,
                                   @Nullable final CharSequence note, final View... parts)
    {
        final Context context = column.getContext();
        final Resources res = context.getResources();
        final int gap = res.getDimensionPixelSize(R.dimen.kq_space_8);
        final LinearLayout section = new LinearLayout(context);
        section.setOrientation(LinearLayout.VERTICAL);
        boolean first = true;
        if (title != null)
        {
            section.addView(heading(context, title), matchWidth());
            first = false;
        }
        for (View part : parts)
        {
            if (part == null)
            {
                continue;
            }
            final LinearLayout.LayoutParams params = matchWidth();
            params.topMargin = first ? 0 : gap;
            section.addView(part, params);
            first = false;
        }
        if (note != null)
        {
            final LinearLayout.LayoutParams params = matchWidth();
            params.topMargin = first ? 0 : gap;
            section.addView(note(context, note), params);
        }
        final LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = column.getChildCount() == 0 ? 0 : res.getDimensionPixelSize(R.dimen.kq_space_24);
        column.addView(section, params);
        return section;
    }

    /** The design-system button; ink for the one main action of a place. Sized to its label. */
    static TextView button(final Context context, final CharSequence label, final boolean ink)
    {
        final TextView button = new TextView(context, null, 0,
                                             ink ? R.style.Widget_KQ_Air_Button_Ink : R.style.Widget_KQ_Air_Button);
        button.setText(label);
        AirUi.markAsButton(button);
        return button;
    }

    /** The design-system button with an icon before its label, as the dossier's Copy key and QR. */
    static LinearLayout iconButton(final Context context, final CharSequence label, @DrawableRes final int icon)
    {
        final Resources res = context.getResources();
        final LinearLayout button = new LinearLayout(context, null, 0, R.style.Widget_KQ_Air_ButtonRow);
        final ImageView image = new ImageView(context);
        image.setImageResource(icon);
        ImageViewCompat.setImageTintList(image, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink)));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        button.addView(image, new LinearLayout.LayoutParams(size, size));
        final TextView text = new TextView(context, null, 0, R.style.Widget_KQ_Air_ButtonRowText);
        text.setText(label);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                   ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_6));
        button.addView(text, textParams);
        button.setContentDescription(label);
        AirUi.markAsButton(button);
        return button;
    }

    // ---- KHANDAQ (redesign v2): the parts of the kit's pages; each is opt-in, the parts above keep their look ----

    /**
     * The main action of a page in the action colour (kit `accent` under `on-accent`), a pill at least 50dp high that
     * grows to two lines instead of cutting its words; glyph 0 for none.
     */
    static AirGlyphButton accentButton(final Context context, final CharSequence label, @DrawableRes final int glyph)
    {
        return pageButton(context, R.style.Widget_KQ_Air_Button_Accent, R.color.kq_on_accent, label, glyph);
    }

    /** The verb of a question that cannot be taken back (Block, Reset, Delete), white on danger-fill. */
    static AirGlyphButton dangerButton(final Context context, final CharSequence label, @DrawableRes final int glyph)
    {
        return pageButton(context, R.style.Widget_KQ_Air_Button_Danger, R.color.kq_fixed_white, label, glyph);
    }

    /** A quiet action under the main one, words in the action colour on no ground; glyph 0 for none. */
    static AirGlyphButton linkButton(final Context context, final CharSequence label, @DrawableRes final int glyph)
    {
        final AirGlyphButton button = new AirGlyphButton(context, R.style.Widget_KQ_Air_Button_Link,
                                                         R.color.kq_accent);
        button.setText(label);
        button.setGlyph(glyph);
        AirUi.markAsButton(button);
        return button;
    }

    private static AirGlyphButton pageButton(final Context context, @StyleRes final int style,
                                             @ColorRes final int words, final CharSequence label,
                                             @DrawableRes final int glyph)
    {
        final AirGlyphButton button = new AirGlyphButton(context, style, words);
        button.setMinHeight(context.getResources().getDimensionPixelSize(R.dimen.kq_size_page_button));
        button.setText(label);
        button.setGlyph(glyph);
        AirUi.markAsButton(button);
        return button;
    }

    /**
     * A second action with its glyph before its words (Share, Copy ID, Scan QR), a surface tile of the form radius at
     * least 50dp high, the glyph in the action colour; onCard for one inside a card (on the page ground).
     */
    static LinearLayout softButton(final Context context, final CharSequence label, @DrawableRes final int icon,
                                   final boolean onCard)
    {
        final Resources res = context.getResources();
        final LinearLayout button = new LinearLayout(context, null, 0,
                                                     onCard ? R.style.Widget_KQ_Air_ButtonSoft_OnCard
                                                            : R.style.Widget_KQ_Air_ButtonSoft);
        button.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_page_button));
        final ImageView image = new ImageView(context);
        image.setImageResource(icon);
        ImageViewCompat.setImageTintList(image, ColorStateList.valueOf(AirUi.color(context, R.color.kq_accent)));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        button.addView(image, new LinearLayout.LayoutParams(size, size));
        // Label words in ink, on two lines rather than cut (a long language, a large font). KHANDAQ (19.12.2026, main):
        // two lines stand in the middle with their glyph, as one does (HugText), each line centred.
        final TextView text = new HugText(context, null, 0, R.style.Widget_KQ_Air_ButtonRowText);
        text.setEllipsize(null);
        text.setMaxLines(2);
        text.setGravity(Gravity.CENTER);
        text.setText(label);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                   ViewGroup.LayoutParams.WRAP_CONTENT);
        textParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        button.addView(text, textParams);
        button.setContentDescription(label);
        AirUi.markAsButton(button);
        return button;
    }

    /** A card of a page: surface with the form radius of Android; padded for words, flush for rows. */
    static LinearLayout card(final Context context, final boolean padded)
    {
        final LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.air_bg_page_card);
        card.setClipToOutline(true);
        if (padded)
        {
            final int pad = context.getResources().getDimensionPixelSize(R.dimen.kq_spacing_card);
            card.setPaddingRelative(pad, pad, pad, pad);
        }
        return card;
    }

    /** A card of rows, flush, a hairline between them, as the kit's grouped rows. */
    static LinearLayout cardOf(final Context context, final View... rows)
    {
        final LinearLayout card = card(context, false);
        for (View row : rows)
        {
            if (row == null)
            {
                continue;
            }
            if (card.getChildCount() > 0)
            {
                final View rule = new View(context);
                rule.setBackgroundColor(AirUi.color(context, R.color.kq_line));
                rule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                card.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                 context.getResources().getDimensionPixelSize(
                                                                         R.dimen.kq_stroke_hairline)));
            }
            card.addView(row, matchWidth());
        }
        return card;
    }

    /**
     * The tile over the title of a page (a lock, a clock, a refresh): its glyph on a soft ground of the form radius, a
     * picture only, which TalkBack leaves out. The colours are roles (kq_sunken and kq_accent for most pages).
     */
    static FrameLayout heroTile(final Context context, @DrawableRes final int glyph, @ColorRes final int groundRes,
                                @ColorRes final int glyphRes)
    {
        // At kq_size_hero_tile, its corners the kit's avatar-corner of that side.
        final Resources res = context.getResources();
        final float radius = res.getDimension(R.dimen.kq_size_hero_tile)
                             * ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner);
        return glyphGround(context, glyph, groundRes, glyphRes, radius, R.dimen.air_hero_glyph);
    }

    /**
     * The kit's hero disc over a question card (Reset link?): its glyph in the action colour on sunken, at
     * kq_size_hero_disc with the corners kq_radius_hero_disc, centred in a line of its own. A picture only, which
     * TalkBack leaves out: the question says it.
     */
    static View heroDisc(final Context context, @DrawableRes final int glyph)
    {
        return heroDisc(context, glyph, R.color.kq_sunken, R.color.kq_accent, R.dimen.air_hero_disc_glyph);
    }

    /** The hero disc in other colours and glyph size: the kit's id-flag of a request on its way, in transit. */
    static View heroDisc(final Context context, @DrawableRes final int glyph, @ColorRes final int groundRes,
                         @ColorRes final int glyphRes, @DimenRes final int glyphSizeRes)
    {
        final int side = context.getResources().getDimensionPixelSize(R.dimen.kq_size_hero_disc);
        return centred(glyphGround(context, glyph, groundRes, glyphRes,
                                   context.getResources().getDimension(R.dimen.kq_radius_hero_disc), glyphSizeRes),
                       side, side);
    }

    /** A glyph centred on a rounded ground: the hero tile and the hero disc. TalkBack leaves it out. */
    private static FrameLayout glyphGround(final Context context, @DrawableRes final int glyph,
                                           @ColorRes final int groundRes, @ColorRes final int glyphRes,
                                           final float radius, @DimenRes final int glyphSizeRes)
    {
        final Resources res = context.getResources();
        final FrameLayout tile = new FrameLayout(context);
        final GradientDrawable ground = new GradientDrawable();
        ground.setColor(AirUi.color(context, groundRes));
        ground.setCornerRadius(radius);
        tile.setBackground(ground);
        final ImageView image = new ImageView(context);
        image.setImageResource(glyph);
        ImageViewCompat.setImageTintList(image, ColorStateList.valueOf(AirUi.color(context, glyphRes)));
        final int size = res.getDimensionPixelSize(glyphSizeRes);
        tile.addView(image, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return tile;
    }

    /**
     * The round action on a photo (the camera that changes it), as the kit draws it: its glyph in on-accent on the
     * action colour, ringed with the page's ground so it stands off the photo. A picture only: the photo's button
     * says what a tap does.
     */
    static FrameLayout photoAction(final Context context, @DrawableRes final int glyph)
    {
        final Resources res = context.getResources();
        final FrameLayout badge = new FrameLayout(context);
        final GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(AirUi.color(context, R.color.kq_accent));
        round.setStroke(res.getDimensionPixelSize(R.dimen.kq_stroke_rule), AirUi.color(context, R.color.kq_bg));
        badge.setBackground(round);
        final ImageView image = new ImageView(context);
        image.setImageResource(glyph);
        ImageViewCompat.setImageTintList(image, ColorStateList.valueOf(AirUi.color(context, R.color.kq_on_accent)));
        final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        badge.addView(image, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return badge;
    }

    /**
     * The scrim while pressed and the focus ring under a keyboard of a photo that is a button, drawn on the photo in
     * its own corners (the kit's avatar-corner of the side), so neither shows past them; the photo takes the pressed
     * and focused state of its button.
     */
    static void veilPhoto(final AirTileView photo, final int side)
    {
        final Resources res = photo.getResources();
        final float radius = side * ResourcesCompat.getFloat(res, R.dimen.kq_ratio_avatar_corner);
        final GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(AirUi.color(photo.getContext(), R.color.kq_scrim));
        pressed.setCornerRadius(radius);
        final GradientDrawable focused = new GradientDrawable();
        focused.setStroke(res.getDimensionPixelSize(R.dimen.kq_stroke_focus),
                          AirUi.color(photo.getContext(), R.color.kq_focus));
        focused.setCornerRadius(radius);
        final StateListDrawable veil = new StateListDrawable();
        veil.setExitFadeDuration(res.getInteger(R.integer.kq_dur_tap));
        veil.addState(new int[]{android.R.attr.state_pressed}, pressed);
        veil.addState(new int[]{android.R.attr.state_focused}, focused);
        photo.setForeground(veil);
        photo.setDuplicateParentStateEnabled(true);
    }

    /** The hero tile in a line of its own, centred, at its size. */
    static View centred(final View view, final int width, final int height)
    {
        final FrameLayout line = new FrameLayout(view.getContext());
        line.addView(view, new FrameLayout.LayoutParams(width, height, Gravity.CENTER_HORIZONTAL));
        return line;
    }

    /** The title of a page under its hero, centred, a heading for TalkBack. */
    static TextView pageTitle(final Context context, final CharSequence title)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Display, R.color.kq_ink);
        view.setText(title);
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        view.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        ViewCompat.setAccessibilityHeading(view, true);
        return view;
    }

    /** The words under a page's title, centred, in the second ink. */
    static TextView pageBody(final Context context, final CharSequence words)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        view.setText(words);
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        view.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        return view;
    }

    /** The name over a field (Password, Name), labelling it for TalkBack. */
    static TextView fieldLabel(final Context context, final CharSequence words, final View field)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        view.setText(words);
        if (field.getId() == View.NO_ID)
        {
            field.setId(View.generateViewId());
        }
        view.setLabelFor(field.getId());
        return view;
    }

    /**
     * A card with a whole ID (or key) under its title, in mono groups of four that wrap at the card's width, left to
     * right in every language. TalkBack reads the title, then the groups; nothing in it copies (its screen's Copy
     * does, without the spaces).
     */
    static LinearLayout idCard(final Context context, final CharSequence title, final String id)
    {
        final LinearLayout card = card(context, true);
        final TextView heading = text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        heading.setText(title);
        card.addView(heading, matchWidth());
        final TextView digits = text(context, R.style.TextAppearance_KQ_MonoEntry, R.color.kq_ink);
        digits.setTextDirection(View.TEXT_DIRECTION_LTR);
        digits.setTextAlignment(View.TEXT_ALIGNMENT_TEXT_START);
        digits.setText(AirConversationModel.keyLines(id, 0));
        final LinearLayout.LayoutParams params = matchWidth();
        params.topMargin = context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        card.addView(digits, params);
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewCompat.setScreenReaderFocusable(card, true);
        card.setContentDescription(title + SpokenJoin.of(context).label + AirConversationModel.keyLines(id, 0));
        return card;
    }

    /**
     * Buttons in equal parts side by side, 8dp apart, or one under the other when the widest label would
     * not fit its part (a long language, a large font), as AirKit.buttonRow on iOS.
     */
    static LinearLayout buttonRow(final Context context, final View... buttons)
    {
        return buttonRow(context, false, buttons);
    }

    /**
     * KHANDAQ (redesign v2, W7): {@link #buttonRow}, whose buttons stay side by side, as the kit's pair on My QR code,
     * while each label stands whole on two lines in its half; one under the other only when one would not.
     */
    static LinearLayout buttonRowOfTwoLines(final Context context, final View... buttons)
    {
        return buttonRow(context, true, buttons);
    }

    private static LinearLayout buttonRow(final Context context, final boolean twoLines, final View... buttons)
    {
        final ButtonRow row = new ButtonRow(context, twoLines);
        for (View button : buttons)
        {
            if (button != null)
            {
                row.addView(button, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
        }
        return row;
    }

    /** A button that keeps to the start of its line instead of stretching. */
    static View leading(final View view)
    {
        final LinearLayout line = new LinearLayout(view.getContext());
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.START);
        line.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT));
        return line;
    }

    /**
     * A public key in groups of four, four groups a line, left to right in every language. TalkBack reads
     * the groups one after another under the "Key" label.
     */
    static TextView keyText(final Context context, final String key)
    {
        final TextView view = text(context, R.style.TextAppearance_KQ_Mono, R.color.kq_ink);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        view.setText(AirConversationModel.keyLines(key, 4));
        view.setContentDescription(context.getString(R.string.air_dossier_key_title) + SpokenJoin.of(context).label
                                   + AirConversationModel.keyLines(key, 0));
        return view;
    }

    /**
     * A choice of a few short options (kq-seg): a sunken well with the chosen option raised. Each option
     * stays on one line, sized to its label, and the spare width is shared out evenly. When the labels do
     * not fit side by side (large text, a long translation), the options stand one under another in the same
     * well, as the kit's segment stacks them (W9, 18.12.2026); only a label wider than the well itself makes the
     * same choice radio rows (kq-radio), whose words may take two lines. TalkBack reads "name: option" in every form.
     */
    static LinearLayout segment(final Context context, final CharSequence name, final CharSequence[] labels,
                                final int selected, final SegmentListener listener)
    {
        return new SegmentChoice(context, name, labels, labels, selected, listener);
    }

    /** A segment whose answers TalkBack says in other words than it shows ("IBM Plex" for "Plex"). */
    static LinearLayout segment(final Context context, final CharSequence name, final CharSequence[] labels,
                                final CharSequence[] spoken, final int selected, final SegmentListener listener)
    {
        return new SegmentChoice(context, name, labels, spoken, selected, listener);
    }

    /**
     * KHANDAQ (accessibility A-20, A-22): a segment whose answers carry the key {@code focusKey}:index in both their
     * forms (AirFocusKeep), so a screen drawn again for a choice gives the focus back to the answer.
     */
    static LinearLayout segment(final Context context, final CharSequence name, final CharSequence[] labels,
                                final int selected, final SegmentListener listener, final String focusKey)
    {
        return segment(context, name, labels, labels, selected, listener, focusKey);
    }

    /** The same, its answers said in other words than it shows. */
    static LinearLayout segment(final Context context, final CharSequence name, final CharSequence[] labels,
                                final CharSequence[] spoken, final int selected, final SegmentListener listener,
                                final String focusKey)
    {
        final SegmentChoice segment = new SegmentChoice(context, name, labels, spoken, selected, listener);
        segment.keepFocus(focusKey);
        return segment;
    }

    /** A segment's options side by side in its well. */
    static final int SEGMENT_SIDE_BY_SIDE = 0;
    /** A segment's options one under another in its well: the kit's stacked segment (W9). */
    static final int SEGMENT_STACKED = 1;
    /** A segment as radio rows: one label alone is wider than the well. */
    static final int SEGMENT_RADIOS = 2;

    /**
     * The form of a segment whose labels with their sides take {@code natural} side by side and {@code widest} the
     * widest alone, in {@code available} (any for {@code unspecified}), with the well's own sides {@code pads}.
     */
    static int segmentForm(final int natural, final int widest, final int pads, final int available,
                           final boolean unspecified)
    {
        if (unspecified || natural + pads <= available)
        {
            return SEGMENT_SIDE_BY_SIDE;
        }
        return widest + pads <= available ? SEGMENT_STACKED : SEGMENT_RADIOS;
    }

    /**
     * Shows {@code index} chosen in a segment made by {@link #segment}, none for -1, without telling its listener: the
     * value changed elsewhere (a size of the slider that is a preset, or none).
     */
    static void showSegment(final View segment, final int index)
    {
        if (segment instanceof SegmentChoice)
        {
            ((SegmentChoice) segment).show(index);
        }
    }

    /**
     * KHANDAQ (task 55): option {@code index} of a segment made by {@link #segment} takes no tap, in the well and as a
     * radio row, its words in the quiet ink; -1 for none. Again after every showEnabled of the segment, which gives
     * every option its taps back.
     */
    static void segmentOptionOff(final View segment, final int index)
    {
        if (segment instanceof SegmentChoice)
        {
            ((SegmentChoice) segment).off(index);
        }
    }

    /**
     * One answer of a choice (kq-radio): a round mark, filled while chosen, then the title and, when given,
     * its consequence under it. sidePadding is the row's own inset at the start and the end. KHANDAQ (redesign v2):
     * the kit's .id-row as the settings row is, 48 high at least (settings-row), 10 above and below (row-block).
     */
    static LinearLayout choiceRow(final Context context, final CharSequence title,
                                  @Nullable final CharSequence detail, final int sidePadding)
    {
        final Resources res = context.getResources();
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundResource(R.drawable.air_bg_row);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        row.setPaddingRelative(sidePadding, vertical, sidePadding, vertical);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_settings_row));
        row.setClickable(true);
        row.setFocusable(true);

        final FrameLayout mark = new FrameLayout(context);
        final View dot = new View(context);
        final GradientDrawable dotShape = new GradientDrawable();
        dotShape.setShape(GradientDrawable.OVAL);
        dotShape.setColor(AirUi.color(context, R.color.kq_ink));
        dot.setBackground(dotShape);
        final int dotSize = res.getDimensionPixelSize(R.dimen.kq_size_dot);
        mark.addView(dot, new FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER));
        final int markSize = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        final LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(markSize, markSize);
        markParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        markParams.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_12));
        row.addView(mark, markParams);

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView titleView = text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        titleView.setText(title);
        texts.addView(titleView, matchWidth());
        if (detail != null && detail.length() > 0)
        {
            final TextView detailView = text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
            detailView.setText(detail);
            final LinearLayout.LayoutParams detailParams = matchWidth();
            detailParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
            texts.addView(detailView, detailParams);
            row.setContentDescription(title + SpokenJoin.of(context).sentences + detail);
        }
        else
        {
            row.setContentDescription(title);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        row.setTag(R.id.air_ng_mark, mark);
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(RadioButton.class.getName());
                info.setCheckable(true);
                info.setChecked(host.isSelected());
            }
        });
        return row;
    }

    /** One answer of a choice with the row inset of a list (row-inline, 14 at both sides, as AirSettingRow). */
    static LinearLayout choiceRow(final Context context, final CharSequence title, @Nullable final CharSequence detail)
    {
        return choiceRow(context, title, detail,
                         context.getResources().getDimensionPixelSize(R.dimen.kq_spacing_row_inline));
    }

    /** Fills or empties the mark of a choiceRow. */
    static void applyChoice(final LinearLayout row, final boolean selected)
    {
        final Context context = row.getContext();
        row.setSelected(selected);
        final FrameLayout mark = (FrameLayout) row.getTag(R.id.air_ng_mark);
        final GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(context.getResources().getDimensionPixelSize(R.dimen.kq_stroke_strong),
                       AirUi.color(context, selected ? R.color.kq_ink : R.color.kq_line_strong));
        mark.setBackground(ring);
        mark.getChildAt(0).setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
    }

    /**
     * KHANDAQ (redesign v2): an action of a header as a glyph (the kit's reset of Appearance, the QR code of New
     * contact): the glyph, the words TalkBack says and a long press shows, what a tap does. A screen has none unless it
     * asks for one (AirScreenActivity.barIcon, SettingsTabFragment.barAction for the header of the Settings tab).
     */
    static final class BarAction
    {
        @DrawableRes
        final int glyph;
        @StringRes
        final int label;
        final Runnable onTap;

        BarAction(@DrawableRes final int glyph, @StringRes final int label, final Runnable onTap)
        {
            this.glyph = glyph;
            this.label = label;
            this.onTap = onTap;
        }
    }

    /**
     * Puts a header's action at the end of its bar, after the title in every direction: a bare icon button with a
     * target of 48 (Widget.KQ.Air.IconButton). One per bar: it takes the place of the one before.
     */
    static ImageButton putBarIcon(final Toolbar toolbar, final BarAction action)
    {
        dropBarIcon(toolbar);
        return addBarIcon(toolbar, action, R.id.air_bar_action);
    }

    /**
     * KHANDAQ (redesign v2, W4): one more action of a header, beside those it has (the kit's Members has Invite and
     * Group settings): the first one added stands at the very end of the bar, the next one before it.
     */
    static ImageButton addBarIcon(final Toolbar toolbar, final BarAction action, @IdRes final int id)
    {
        final Context context = toolbar.getContext();
        final ImageButton button = new ImageButton(context, null, 0, R.style.Widget_KQ_Air_IconButton);
        button.setId(id);
        button.setImageResource(action.glyph);
        final CharSequence label = context.getString(action.label);
        button.setContentDescription(label);
        TooltipCompat.setTooltipText(button, label);
        button.setOnClickListener(v -> action.onTap.run());
        // KHANDAQ (task 56, level 4): on a person's bars, in the roles of the bar.
        AirBars.iconButton(button, context, AirBars.INK_2);
        final int target = context.getResources().getDimensionPixelSize(R.dimen.kq_size_target_android);
        toolbar.addView(button, new Toolbar.LayoutParams(target, target, Gravity.END | Gravity.CENTER_VERTICAL));
        return button;
    }

    /** Takes a header's action away, if its bar has one. */
    static void dropBarIcon(final Toolbar toolbar)
    {
        final View shown = toolbar.findViewById(R.id.air_bar_action);
        if (shown != null)
        {
            toolbar.removeView(shown);
        }
    }

    /**
     * KHANDAQ (redesign v2, C02, C11): the kit's Android top bar (.android .toolbar) on a toolbar: its way back the
     * kit's arrow (arrow-left) in the second ink as every bare icon button of the kit, its glyph 30 from the edge, the
     * title 18 from the edge without a way back and 59 after one, an action at the end 6 from the edge
     * (air_bar_*). Every page's bar (AirScreenActivity) and the header over Settings and My profile (MainActivity) take
     * it, so a section of Settings and a page opened from it stand alike. Called again after a change of palette, the
     * arrow takes the second ink in force; on a person's bars the bar's (task 56, level 4, {@link #barsOnButtons}).
     */
    static void kitBar(final Toolbar toolbar, @Nullable final ActionBar bar)
    {
        final Context context = toolbar.getContext();
        final Resources res = context.getResources();
        toolbar.setPaddingRelative(res.getDimensionPixelSize(R.dimen.air_bar_padding_start), toolbar.getPaddingTop(),
                                   res.getDimensionPixelSize(R.dimen.kq_space_6), toolbar.getPaddingBottom());
        toolbar.setContentInsetsRelative(res.getDimensionPixelSize(R.dimen.air_bar_title_start), 0);
        toolbar.setContentInsetStartWithNavigation(res.getDimensionPixelSize(R.dimen.air_bar_title_after_back));
        if (bar == null)
        {
            return;
        }
        final Drawable arrow = AppCompatResources.getDrawable(context, R.drawable.kq_ic_arrow_left);
        if (arrow != null)
        {
            final Drawable back = DrawableCompat.wrap(arrow.mutate());
            DrawableCompat.setTint(back, AirBars.colour(context, AirBars.INK_2, R.color.kq_ink_2));
            bar.setHomeAsUpIndicator(back);
        }
        barsOnButtons(toolbar);
    }

    /**
     * KHANDAQ (task 56, level 4): on a person's bars, the buttons a toolbar makes itself: its way back, once it shows,
     * on the plate and the ring of the bar with its arrow in the bar's second ink, as every bare icon button of a bar
     * (AirBars.iconButton); the glyph of its overflow in the bar's second ink. Nothing without bars.
     */
    static void barsOnButtons(final Toolbar toolbar)
    {
        barsOnButtons(toolbar, AirBars.INK_2);
    }

    /**
     * KHANDAQ (task 56, level 4): {@link #barsOnButtons(Toolbar)} with both glyphs in {@code role}: the header of a
     * conversation draws its way back and its menu in ink, so on a bar they take the bar's ink.
     */
    static void barsOnButtons(final Toolbar toolbar, final String role)
    {
        final Context context = toolbar.getContext();
        if (KqPalette.barsOf(context) == null)
        {
            return;
        }
        final Drawable back = toolbar.getNavigationIcon();
        for (int i = 0; back != null && i < toolbar.getChildCount(); i++)
        {
            final View child = toolbar.getChildAt(i);
            if (child instanceof ImageButton && ((ImageButton) child).getDrawable() == back)
            {
                AirBars.iconButton((ImageButton) child, context, role);
            }
        }
        final Drawable more = toolbar.getOverflowIcon();
        if (more != null)
        {
            DrawableCompat.setTint(more.mutate(), AirBars.colour(context, role, R.color.kq_ink_2));
        }
    }

    /**
     * KHANDAQ (redesign v2, W4): the kit's chevron at the end of a row that opens something (.km-person
     * .i-chevron-right): the small glyph in the third ink, pointed to the trailing side, 8 after what stands before it.
     */
    static ImageView rowChevron(final Context context)
    {
        final Resources res = context.getResources();
        final ImageView chevron = new ImageView(context);
        chevron.setImageResource(R.drawable.kq_ic_chevron_down);
        ImageViewCompat.setImageTintList(chevron, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink_3)));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // The icon set's chevron points down; to the trailing side here.
        chevron.setRotation(res.getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? 90f : -90f);
        final int glyph = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(glyph, glyph);
        params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        chevron.setLayoutParams(params);
        return chevron;
    }

    static LinearLayout.LayoutParams matchWidth()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                             ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** The row of buttonRow: it measures the labels first and stands them one under the other if needed. */
    /**
     * KHANDAQ (19.12.2026, main: at 200 % Copy link on two lines stood at the start, Copy ID on one in the middle): a
     * label as wide as its widest line. A text that wraps takes all the width it is given, so its glyph
     * and its words stood at the start of a button whose content is centred; measured again at its widest line, which
     * keeps every break, the two stand in the middle as one line does.
     */
    @SuppressLint("ViewConstructor")
    static class HugText extends TextView
    {
        HugText(final Context context)
        {
            super(context);
        }

        HugText(final Context context, @Nullable final android.util.AttributeSet attrs, final int defStyleAttr,
                final int defStyleRes)
        {
            super(context, attrs, defStyleAttr, defStyleRes);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            final android.text.Layout layout = getLayout();
            if ((layout == null) || (layout.getLineCount() < 2)
                || (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY))
            {
                return;
            }
            final int hug = hugWidth(layout, getCompoundPaddingLeft() + getCompoundPaddingRight());
            if (hug < getMeasuredWidth())
            {
                super.onMeasure(MeasureSpec.makeMeasureSpec(hug, MeasureSpec.EXACTLY), heightMeasureSpec);
            }
        }

        /** The width of the widest line of {@code layout}, whole pixels, with {@code padding}. */
        static int hugWidth(final android.text.Layout layout, final int padding)
        {
            float widest = 0f;
            for (int i = 0; i < layout.getLineCount(); i++)
            {
                widest = Math.max(widest, layout.getLineWidth(i));
            }
            return (int) Math.ceil(widest) + padding;
        }
    }

    @SuppressLint("ViewConstructor")
    private static final class ButtonRow extends LinearLayout
    {
        private final int gap;
        /** Side by side while each label stands whole on two lines in its half (buttonRowOfTwoLines). */
        private final boolean twoLines;

        ButtonRow(final Context context, final boolean twoLines)
        {
            super(context);
            gap = context.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            this.twoLines = twoLines;
            setOrientation(HORIZONTAL);
        }

        /** Whether every shown button, {@code cell} wide, holds its label whole on at most two lines. */
        private boolean labelsWholeIn(final int cell)
        {
            final int exactly = MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY);
            final int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                if (child.getVisibility() == GONE)
                {
                    continue;
                }
                child.measure(exactly, unspecified);
                final TextView label = labelOf(child);
                if (label == null || !wholeOnTwoLines(label))
                {
                    return false;
                }
            }
            return true;
        }

        @Nullable
        private static TextView labelOf(final View view)
        {
            if (view instanceof TextView)
            {
                return (TextView) view;
            }
            if (view instanceof ViewGroup)
            {
                final ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++)
                {
                    final TextView found = labelOf(group.getChildAt(i));
                    if (found != null)
                    {
                        return found;
                    }
                }
            }
            return null;
        }

        /** The label's words all stand on its two lines at most, none of them broken inside. */
        private static boolean wholeOnTwoLines(final TextView label)
        {
            final android.text.Layout layout = label.getLayout();
            final CharSequence words = label.getText();
            if (layout == null || words == null)
            {
                return false;
            }
            final int lines = layout.getLineCount();
            if (lines > 2 || layout.getLineEnd(lines - 1) < words.length())
            {
                return false;
            }
            final int room = label.getMeasuredWidth() - label.getTotalPaddingLeft() - label.getTotalPaddingRight();
            for (final String word : words.toString().split("\\s+"))
            {
                if (android.text.Layout.getDesiredWidth(word, label.getPaint()) > room)
                {
                    return false;
                }
            }
            return true;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            int widest = 0;
            int shown = 0;
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                if (child.getVisibility() == GONE)
                {
                    continue;
                }
                child.measure(unspecified, unspecified);
                widest = Math.max(widest, child.getMeasuredWidth());
                shown++;
            }
            final int available = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
            boolean sideBySide = shown < 2 || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                                 || widest * shown + gap * (shown - 1) <= available;
            if (!sideBySide && twoLines)
            {
                sideBySide = labelsWholeIn((available - gap * (shown - 1)) / shown);
            }
            boolean first = true;
            for (int i = 0; i < getChildCount(); i++)
            {
                final View child = getChildAt(i);
                final LayoutParams params = (LayoutParams) child.getLayoutParams();
                params.width = sideBySide ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
                params.weight = sideBySide ? 1f : 0f;
                final int space = first || child.getVisibility() == GONE ? 0 : gap;
                params.setMarginStart(sideBySide ? space : 0);
                params.topMargin = sideBySide ? 0 : space;
                // The start margin turns into left or right only when resolved; measuring reads those.
                params.resolveLayoutDirection(getLayoutDirection());
                if (child.getVisibility() != GONE)
                {
                    first = false;
                }
            }
            if (getOrientation() != (sideBySide ? HORIZONTAL : VERTICAL))
            {
                setOrientation(sideBySide ? HORIZONTAL : VERTICAL);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }
    }

    /**
     * segment(): the well of options and the radio rows of the same choice. Measuring picks the form: the
     * well with the options side by side when every label fits on one line so, the well with them one under another
     * when each fits a line of its own (the kit's stacked segment), the rows otherwise.
     */
    @SuppressLint("ViewConstructor")
    private static final class SegmentChoice extends LinearLayout
    {
        private final LinearLayout well;
        private final LinearLayout rows;
        private final TextView[] options;
        private final LinearLayout[] radios;
        private final int optionSide;
        private final int wellPad;

        SegmentChoice(final Context context, final CharSequence name, final CharSequence[] labels,
                      final CharSequence[] spoken, final int selected, final SegmentListener listener)
        {
            super(context);
            setOrientation(VERTICAL);
            final Resources res = context.getResources();
            optionSide = res.getDimensionPixelSize(R.dimen.kq_space_8);

            well = new LinearLayout(context);
            well.setOrientation(HORIZONTAL);
            well.setBackgroundResource(R.drawable.air_bg_segment);
            wellPad = res.getDimensionPixelSize(R.dimen.kq_space_2);
            well.setPaddingRelative(wellPad, 0, wellPad, 0);
            rows = new LinearLayout(context);
            rows.setOrientation(VERTICAL);

            options = new TextView[labels.length];
            radios = new LinearLayout[labels.length];
            final SpokenJoin join = SpokenJoin.of(context);
            for (int i = 0; i < labels.length; i++)
            {
                final int index = i;
                final TextView option = new TextView(context);
                TextViewCompat.setTextAppearance(option, R.style.TextAppearance_KQ_Label);
                option.setTextColor(res.getColorStateList(R.color.air_segment_text, context.getTheme()));
                option.setBackgroundResource(R.drawable.air_bg_segment_option);
                option.setGravity(Gravity.CENTER);
                option.setSingleLine(true);
                option.setEllipsize(android.text.TextUtils.TruncateAt.END);
                option.setMinHeight(res.getDimensionPixelSize(R.dimen.kq_size_target_android));
                final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_12);
                option.setPaddingRelative(optionSide, vertical, optionSide, vertical);
                option.setText(labels[i]);
                option.setClickable(true);
                option.setFocusable(true);
                option.setContentDescription(name + join.label + spoken[i]);
                AirUi.markAsToggle(option);
                option.setOnClickListener(v -> pick(index, listener));
                options[i] = option;
                // The width is the label's own, set when measuring; the weight shares out the rest.
                well.addView(option, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                final LinearLayout radio = choiceRow(context, labels[i], null, 0);
                radio.setContentDescription(name + join.label + spoken[i]);
                radio.setOnClickListener(v -> pick(index, listener));
                radios[i] = radio;
                rows.addView(radio, matchWidth());
            }
            show(selected);
            addView(well, matchWidth());
            addView(rows, matchWidth());
            rows.setVisibility(GONE);
        }

        private void pick(final int index, final SegmentListener listener)
        {
            if (options[index].isSelected() || !options[index].isEnabled())
            {
                return;
            }
            show(index);
            listener.onSegmentPicked(index);
        }

        private void show(final int index)
        {
            for (int i = 0; i < options.length; i++)
            {
                options[i].setSelected(i == index);
                applyChoice(radios[i], i == index);
            }
        }

        private void off(final int index)
        {
            if ((index < 0) || (index >= options.length))
            {
                return;
            }
            quiet(options[index]);
            quiet(radios[index]);
        }

        private static void quiet(final View view)
        {
            view.setEnabled(false);
            if (view instanceof TextView)
            {
                ((TextView) view).setTextColor(AirUi.color(view.getContext(), R.color.kq_ink_3));
            }
            if (view instanceof ViewGroup)
            {
                final ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++)
                {
                    quiet(group.getChildAt(i));
                }
            }
        }

        private void keepFocus(final String key)
        {
            for (int i = 0; i < options.length; i++)
            {
                AirFocusKeep.mark(options[i], AirFocusKeep.key(key, i));
                AirFocusKeep.mark(radios[i], AirFocusKeep.key(key, i));
            }
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            final int pads = 2 * wellPad;
            int natural = 0;
            int widest = 0;
            final int[] labelWidths = new int[options.length];
            for (int i = 0; i < options.length; i++)
            {
                final TextView option = options[i];
                labelWidths[i] = (int) Math.ceil(option.getPaint().measureText(option.getText().toString()))
                                 + 2 * optionSide;
                natural += labelWidths[i];
                widest = Math.max(widest, labelWidths[i]);
            }
            final int available = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
            final int form = segmentForm(natural, widest, pads, available,
                                         MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED);
            final boolean inWell = form != SEGMENT_RADIOS;
            applyStacked(form == SEGMENT_STACKED, labelWidths);
            if ((well.getVisibility() == VISIBLE) != inWell)
            {
                well.setVisibility(inWell ? VISIBLE : GONE);
                rows.setVisibility(inWell ? GONE : VISIBLE);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }

        /** The well's options side by side, each its label's width and a share of the rest, or one under another. */
        private void applyStacked(final boolean stack, final int[] labelWidths)
        {
            if (well.getOrientation() != (stack ? VERTICAL : HORIZONTAL))
            {
                well.setOrientation(stack ? VERTICAL : HORIZONTAL);
            }
            well.setPaddingRelative(wellPad, stack ? wellPad : 0, wellPad, stack ? wellPad : 0);
            for (int i = 0; i < options.length; i++)
            {
                final LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) options[i].getLayoutParams();
                params.width = stack ? ViewGroup.LayoutParams.MATCH_PARENT : labelWidths[i];
                params.weight = stack ? 0f : 1f;
            }
        }


    }
}
