package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.InsetDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, Air): one settings row, as AirSettingRow on iOS. The title and an optional detail
 * line; at the trailing side the value and a chevron when the row opens something, or a switch that the
 * whole row toggles. Rows sit flush on a plate (AirScreenKit.plateOf), 48dp high at least (KHANDAQ, redesign v2:
 * the kit's .id-row, the token settings-row, 10 above and below and 14 at the sides). When the
 * value beside the title would leave the title too narrow for its widest word (a large font), the value
 * goes under the title instead, on a line of its own at the end, as the kit's at 200 % (Appearance: Air).
 * KHANDAQ (APP-15 level 5h): a plain group (AirFocusKeep.PlainGroup), so a row drawn again in place that reads and
 * looks as before stays, with the focus on it (Your photo of Chat wallpaper).
 */
@SuppressLint("ViewConstructor")
final class AirSettingRow extends LinearLayout implements AirFocusKeep.PlainGroup
{
    // KHANDAQ (APP-15 level 5h): the parts shown, taken again from a new drawing laid in place (stoodFor).
    private LinearLayout texts;
    private TextView title;
    private TextView detail;
    private TextView value;
    private TextView valueBelow;
    private ImageView chevron;
    private final int valueSpace;
    @Nullable
    private SwitchCompat toggle;
    @Nullable
    private ImageView lead;
    @Nullable
    private TextView counter;
    @Nullable
    private ImageView check;
    private boolean dangerous;
    /** KHANDAQ (redesign v2, W4): a row that offers its choices points its chevron down, as the kit's select. */
    private boolean dropdown;

    AirSettingRow(final Context context, final CharSequence titleText, final boolean opens)
    {
        super(context);
        final Resources res = context.getResources();
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        // The whole row is the target: settings-row is 48, Android's least.
        setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_settings_row));
        // The background first: its focus ring is an inset, and setting it resets the padding to that inset.
        setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        setPaddingRelative(side, vertical, side, vertical);
        setClickable(true);
        setFocusable(true);

        texts = new LinearLayout(context);
        texts.setOrientation(VERTICAL);
        title = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        title.setText(titleText);
        texts.addView(title, AirScreenKit.matchWidth());
        valueBelow = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        // KHANDAQ (redesign v2, DIFFS.md W3): at the end of its own line, by the chevron, as the kit's.
        valueBelow.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);
        valueBelow.setVisibility(GONE);
        final LayoutParams belowParams = AirScreenKit.matchWidth();
        belowParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        texts.addView(valueBelow, belowParams);
        detail = AirScreenKit.text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);
        detail.setVisibility(GONE);
        final LayoutParams detailParams = AirScreenKit.matchWidth();
        detailParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_2);
        texts.addView(detail, detailParams);
        addView(texts, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        value = AirScreenKit.text(context, R.style.TextAppearance_KQ_Air_LabelRegular, R.color.kq_ink_2);
        value.setMaxLines(2);
        value.setEllipsize(TextUtils.TruncateAt.END);
        value.setTextAlignment(TEXT_ALIGNMENT_VIEW_END);
        value.setVisibility(GONE);
        final LayoutParams valueParams = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        addView(value, valueParams);
        valueSpace = res.getDimensionPixelSize(R.dimen.kq_space_8);

        chevron = new ImageView(context);
        chevron.setImageResource(R.drawable.kq_ic_chevron_down);
        ImageViewCompat.setImageTintList(chevron, ColorStateList.valueOf(AirUi.color(context, R.color.kq_ink_3)));
        chevron.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        chevron.setVisibility(opens ? VISIBLE : GONE);
        final int icon = res.getDimensionPixelSize(R.dimen.kq_size_icon_small);
        final LayoutParams chevronParams = new LayoutParams(icon, icon);
        chevronParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
        addView(chevron, chevronParams);
        pointChevron();

        AirUi.markAsButton(this);
    }

    /** The quiet line under the title. */
    AirSettingRow detail(@Nullable final CharSequence text)
    {
        detail.setText(text);
        detail.setVisibility(TextUtils.isEmpty(text) ? GONE : VISIBLE);
        return this;
    }

    /**
     * KHANDAQ (redesign v2, W4): the kit's .km-edit: the title as the small label (caption in the second ink) over
     * {@code valueText} in the body's size and ink.
     */
    AirSettingRow labelOver(@Nullable final CharSequence valueText)
    {
        TextViewCompat.setTextAppearance(title, R.style.TextAppearance_KQ_Caption);
        title.setTextColor(AirUi.color(getContext(), R.color.kq_ink_2));
        TextViewCompat.setTextAppearance(detail, R.style.TextAppearance_KQ_Body);
        detail.setTextColor(AirUi.color(getContext(), R.color.kq_ink));
        return detail(valueText);
    }

    /** The title again, for a row whose words follow a setting (Change the PIN, or the lock password). */
    void setTitleText(final CharSequence text)
    {
        title.setText(text);
        requestLayout();
    }

    /** The value at the trailing side, or under the title when it does not fit there; empty hides it. */
    void setValue(@Nullable final CharSequence text)
    {
        value.setText(text);
        valueBelow.setText(text);
        value.setVisibility(TextUtils.isEmpty(text) || toggle != null ? GONE : VISIBLE);
        valueBelow.setVisibility(GONE);
        requestLayout();
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final boolean shown = toggle == null && !TextUtils.isEmpty(value.getText());
        boolean below = false;
        if (shown && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED)
        {
            // KHANDAQ (redesign v2, DIFFS.md W3): the room of the words is what the glyph, a count and the chevron
            // leave; the glyph was not counted, and at 200 % the Russian "Appearance" broke inside the word.
            final int room = MeasureSpec.getSize(widthMeasureSpec) - getPaddingStart() - getPaddingEnd() - valueSpace
                             - besideWords();
            below = valueGoesBelow(widestUnbreakable(title), value.getPaint().measureText(value.getText().toString()),
                                   room);
        }
        value.setVisibility(shown && !below ? VISIBLE : GONE);
        valueBelow.setVisibility(shown && below ? VISIBLE : GONE);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Whether the value goes under the title: beside it, the title's widest word would not fit in {@code room}. */
    static boolean valueGoesBelow(final float widestWord, final float valueWidth, final int room)
    {
        return widestWord + valueWidth > room;
    }

    /**
     * The width the row's other parts take beside its words and its value, their margins with them: the glyph, a
     * count, the chevron, a check, a ring of work, whatever is shown.
     */
    private int besideWords()
    {
        int taken = 0;
        for (int i = 0; i < getChildCount(); i++)
        {
            final View child = getChildAt(i);
            if (child == texts || child == value || child.getVisibility() == GONE)
            {
                continue;
            }
            final LayoutParams params = (LayoutParams) child.getLayoutParams();
            int width = params.width;
            if (width < 0)
            {
                child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                              MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                width = child.getMeasuredWidth();
            }
            taken += width + params.getMarginStart() + params.getMarginEnd();
        }
        return taken;
    }

    /** The widest piece of the text a line may not break inside: a word, or one CJK character. */
    private static float widestUnbreakable(final TextView view)
    {
        final String text = view.getText().toString();
        if (text.isEmpty())
        {
            return 0f;
        }
        final java.text.BreakIterator lines = java.text.BreakIterator.getLineInstance(view.getTextLocale());
        lines.setText(text);
        float widest = 0f;
        int start = lines.first();
        for (int end = lines.next(); end != java.text.BreakIterator.DONE; start = end, end = lines.next())
        {
            widest = Math.max(widest, view.getPaint().measureText(text.substring(start, end).trim()));
        }
        return widest;
    }

    /**
     * KHANDAQ (redesign v2): the kit's counter before the chevron (Requests on the Contacts tab): the number in the
     * app's digits, on-accent on the accent, as the unread count of a chat; none at 0. TalkBack reads it after the
     * title.
     */
    void setCount(final int count)
    {
        if (count <= 0)
        {
            if (counter != null)
            {
                counter.setVisibility(GONE);
            }
            return;
        }
        if (counter == null)
        {
            final Resources res = getResources();
            counter = AirScreenKit.text(getContext(), R.style.TextAppearance_KQ_Air_CountStrong, R.color.kq_on_accent);
            counter.setBackgroundResource(R.drawable.air_bg_badge);
            counter.setBackgroundTintList(ColorStateList.valueOf(AirUi.color(getContext(), R.color.kq_accent)));
            counter.setGravity(Gravity.CENTER);
            counter.setMaxLines(1);
            counter.setFontFeatureSettings("tnum");
            final int side = res.getDimensionPixelSize(R.dimen.kq_size_badge);
            counter.setMinWidth(side);
            counter.setMinHeight(side);
            final int pad = res.getDimensionPixelSize(R.dimen.kq_space_6);
            counter.setPaddingRelative(pad, 0, pad, 0);
            final LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
            addView(counter, indexOfChild(chevron), params);
        }
        counter.setText(AirUi.countText(getContext(), count));
        counter.setVisibility(VISIBLE);
    }

    /** The title in the danger colour, for a row whose action cannot be taken back. */
    AirSettingRow danger()
    {
        dangerous = true;
        title.setTextColor(AirUi.color(getContext(), R.color.kq_danger));
        tintLead();
        return this;
    }

    /**
     * KHANDAQ (redesign v2): a glyph at the leading side, as the kit's rows have (Notifications, Log out), in the
     * action colour, or the danger colour on a danger row. A picture only: the title says what the row does.
     */
    AirSettingRow icon(@DrawableRes final int glyph)
    {
        if (lead == null)
        {
            final Resources res = getResources();
            lead = new ImageView(getContext());
            lead.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon);
            final LayoutParams params = new LayoutParams(size, size);
            params.setMarginEnd(res.getDimensionPixelSize(R.dimen.kq_space_12));
            addView(lead, 0, params);
        }
        lead.setImageResource(glyph);
        tintLead();
        return this;
    }

    private void tintLead()
    {
        if (lead != null)
        {
            ImageViewCompat.setImageTintList(lead, ColorStateList.valueOf(
                    AirUi.color(getContext(), dangerous ? R.color.kq_danger : R.color.kq_accent)));
        }
    }

    /**
     * KHANDAQ (redesign v2, C11): one answer of a choice set inline, as the kit's check rows (Notification content,
     * Language): a check at the trailing side in place of the value and the chevron, shown while it is the answer,
     * whose title is then strong in the action colour. TalkBack reads it as a radio button, checked or not. The
     * caller picks the answer with {@link #setChosen}.
     */
    AirSettingRow asChoice()
    {
        if (check == null)
        {
            final Resources res = getResources();
            chevron.setVisibility(GONE);
            value.setVisibility(GONE);
            check = new ImageView(getContext());
            check.setImageResource(R.drawable.kq_ic_check);
            ImageViewCompat.setImageTintList(check, ColorStateList.valueOf(AirUi.color(getContext(),
                                                                                       R.color.kq_accent)));
            check.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            final int size = res.getDimensionPixelSize(R.dimen.kq_size_icon);
            final LayoutParams params = new LayoutParams(size, size);
            params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_8));
            addView(check, params);
            ViewCompat.setAccessibilityDelegate(this, new AccessibilityDelegateCompat()
            {
                @Override
                public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                              @NonNull final AccessibilityNodeInfoCompat info)
                {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(host.isSelected());
                }
            });
            setChosen(false);
        }
        return this;
    }

    /**
     * KHANDAQ (redesign v2, C11): a title that keeps the direction of its own words and stands at the start of the row
     * whatever its script, as the names of the languages, each written in itself: an Arabic name in an English list
     * stays at the start.
     */
    AirSettingRow titleInItsOwnDirection()
    {
        title.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
        title.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);
        return this;
    }

    /** The answer of its choice, or not: the check, and the title strong in the action colour (asChoice). */
    void setChosen(final boolean chosen)
    {
        setSelected(chosen);
        if (check != null)
        {
            // Kept in its place while hidden, so that the titles do not move as the answer changes.
            check.setVisibility(chosen ? VISIBLE : INVISIBLE);
        }
        TextViewCompat.setTextAppearance(title, chosen ? R.style.TextAppearance_KQ_Air_BodyStrong
                                                       : R.style.TextAppearance_KQ_Body);
        title.setTextColor(AirUi.color(getContext(), chosen ? R.color.kq_accent : R.color.kq_ink));
    }

    /**
     * KHANDAQ (redesign v2, X1 of the shots of W1): the kit's switch of the Android phone, the one of every switch of
     * the app: a filled track of switch-android-width by switch-android-height, round, in the accent when on and in the
     * second ink when off (air_switch_track), under a round knob of switch-android-knob in the surface colour
     * (air_switch_thumb), switch-android-inset from the track's ends and centred in its height.
     */
    static void kitSwitch(final SwitchCompat view)
    {
        final Context context = view.getContext();
        final Resources res = context.getResources();
        final int height = res.getDimensionPixelSize(R.dimen.kq_size_switch_android_height);
        final int knob = res.getDimensionPixelSize(R.dimen.kq_size_switch_android_knob);
        final int inset = res.getDimensionPixelSize(R.dimen.kq_size_switch_android_inset);
        // The knob keeps its round in the track's height: what is left of it above and under.
        final int above = Math.max(0, (height - knob) / 2);
        final int below = Math.max(0, height - knob - above);
        view.setTrackDrawable(AppCompatResources.getDrawable(context, R.drawable.air_switch_track_kit));
        view.setThumbDrawable(new InsetDrawable(AppCompatResources.getDrawable(context, R.drawable.air_switch_knob_kit),
                                                inset, above, inset, below));
        // The colours of the states, in place of any tint of a theme.
        view.setTrackTintList(res.getColorStateList(R.color.air_switch_track, context.getTheme()));
        view.setThumbTintList(res.getColorStateList(R.color.air_switch_thumb, context.getTheme()));
        view.setSwitchMinWidth(res.getDimensionPixelSize(R.dimen.kq_size_switch_android_width));
        view.setShowText(false);
    }

    /**
     * A switch at the trailing side instead of the value and chevron. The whole row toggles it and reads
     * as one switch to TalkBack; the listener hears every change, the first setting included only when
     * it is given after this call.
     */
    SwitchCompat withSwitch(final boolean checked, final CompoundButton.OnCheckedChangeListener listener)
    {
        final SwitchCompat view = new SwitchCompat(getContext());
        final Resources res = getResources();
        kitSwitch(view);
        view.setChecked(checked);
        view.setClickable(false);
        view.setFocusable(false);
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setOnCheckedChangeListener(listener);
        final LayoutParams params = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                     ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_12));
        addView(view, params);
        toggle = view;
        value.setVisibility(GONE);
        valueBelow.setVisibility(GONE);
        chevron.setVisibility(GONE);
        setOnClickListener(v -> view.toggle());
        ViewCompat.setAccessibilityDelegate(this, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(view.isChecked());
            }
        });
        return view;
    }

    @Override
    public void onRtlPropertiesChanged(final int layoutDirection)
    {
        super.onRtlPropertiesChanged(layoutDirection);
        pointChevron();
    }

    /**
     * KHANDAQ (redesign v2, W4): a row that offers its choices in place (the kit's .km-option, a select): its chevron
     * points down, in every direction.
     */
    AirSettingRow dropdown()
    {
        dropdown = true;
        pointChevron();
        return this;
    }

    /**
     * The icon set's chevron points down; a row that opens something points it to the trailing side, one that offers
     * its choices (dropdown) keeps it down.
     */
    private void pointChevron()
    {
        chevron.setRotation(dropdown ? 0f : (getLayoutDirection() == LAYOUT_DIRECTION_RTL ? 90f : -90f));
    }

    /**
     * KHANDAQ (APP-15 level 5h): a row with a switch is never laid in place (AirFocusKeep.redraw): its tap and what
     * TalkBack reads of it hold its switch.
     */
    @Override
    public boolean plainNow()
    {
        return toggle == null;
    }

    /**
     * KHANDAQ (APP-15 level 5h): this row stood the same as {@code fresh}, its new drawing, whose views are laid in
     * it in place (AirFocusKeep.redraw): the parts it lays out are the ones shown now, as fresh holds them, and its
     * chevron points as this row's direction does (a chevron of a new drawing is turned by a row not shown yet).
     */
    @Override
    public void stoodFor(@NonNull final View fresh)
    {
        final AirSettingRow drawn = (AirSettingRow) fresh;
        texts = AirFocusKeep.standing(drawn.texts);
        title = AirFocusKeep.standing(drawn.title);
        detail = AirFocusKeep.standing(drawn.detail);
        value = AirFocusKeep.standing(drawn.value);
        valueBelow = AirFocusKeep.standing(drawn.valueBelow);
        chevron = AirFocusKeep.standing(drawn.chevron);
        lead = drawn.lead != null ? AirFocusKeep.standing(drawn.lead) : null;
        counter = drawn.counter != null ? AirFocusKeep.standing(drawn.counter) : null;
        check = drawn.check != null ? AirFocusKeep.standing(drawn.check) : null;
        dangerous = drawn.dangerous;
        dropdown = drawn.dropdown;
        pointChevron();
    }
}
