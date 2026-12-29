package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.Layout;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.khandaq.messenger.R;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.TextViewCompat;

/**
 * KHANDAQ (redesign v2, the owner's decision of 16.12.2026, COORDINATION.md 13a): the bottom tabs of the main screen,
 * as the kit's Android bar draws them (Khandaq.html {@code .android .bottom-tabs}).
 *
 * <p>The tabs share the width in the order of {@link AirTabs.Tab}, mirrored right to left, on the field fill with a
 * hairline over them: each 68 high, its icon of 22 in a pill of 60 by 32, the label always under it in the navigation
 * role; the tab on screen has the pill in the selected tint and the icon and label in the accent, its label semibold.
 * When the labels are large (the system's text at 175 % or more, as at the kit's 200 %) or one does not fit its
 * column, the tabs stand in rows of two, at least 48 high, without the icons, the tab on screen on the selected tint
 * (the kit's {@code .huge .bottom-tabs}). A bar of our own, as BottomNavigationView keeps one row whatever the size.
 *
 * <p>TalkBack hears each as a tab ("Chats, tab, 1 of 4, selected"): the collection of the bar, the item's place in it,
 * its state and Material's role word of a tab, which the app says in every language of the set.
 *
 * <p>KHANDAQ (task 56, PARITY APP-15, Android level 4): on a person's bars (AirBars) the bar, its hairline and each
 * tab take their roles of the bar, and a tab under the focus of a keyboard has the ring on the bar around it, outside
 * its plate (design/DESIGN.md "Colours of the whole app", rule 7).
 */
final class AirTabBar extends ViewGroup
{
    /** What a tap on a tab does: the host switches to it, or, for the tab on screen, takes it back to its start. */
    interface Listener
    {
        void onTabChosen(@NonNull AirTabs.Tab tab);
    }

    /** The scale of the system's text from which the tabs stand in rows of two without their icons. */
    static final float HUGE_FROM = 1.75f;

    private final List<Item> items = new ArrayList<>();
    /** What a tab has on offer (a new version on Settings, UpdateFlow), kept over a new set of tabs. */
    private final Map<AirTabs.Tab, CharSequence> offers = new EnumMap<>(AirTabs.Tab.class);
    private final Paint rule = new Paint();
    private final float ruleWidth;
    private final int height;
    private final int target;
    private final int side;
    @Nullable
    private AirTabs.Tab selected;
    @Nullable
    private Listener listener;
    private boolean huge;
    private int columns = 1;

    public AirTabBar(@NonNull final Context context)
    {
        this(context, null);
    }

    public AirTabBar(@NonNull final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        final Resources res = context.getResources();
        ruleWidth = res.getDimension(R.dimen.kq_stroke_hairline);
        height = res.getDimensionPixelSize(R.dimen.kq_size_tabs_android);
        target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
        side = res.getDimensionPixelSize(R.dimen.kq_space_4);
        setWillNotDraw(false);
        setBackgroundColor(AirBars.colour(context, AirBars.BAR, R.color.kq_field_fill));
        rule.setColor(AirBars.colour(context, AirBars.LINE, R.color.kq_line));
        ViewCompat.setAccessibilityDelegate(this, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                          @NonNull final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setCollectionInfo(AccessibilityNodeInfoCompat.CollectionInfoCompat.obtain(
                        rows(), columns, false,
                        AccessibilityNodeInfoCompat.CollectionInfoCompat.SELECTION_MODE_SINGLE));
            }
        });
    }

    /** The tabs the bar shows, in their order; the one on screen stays chosen if it is among them. */
    void setTabs(@NonNull final List<AirTabs.Tab> tabs)
    {
        removeAllViews();
        items.clear();
        for (final AirTabs.Tab tab : tabs)
        {
            final Item item = new Item(getContext(), tab);
            item.setOnClickListener(v -> {
                if (listener != null)
                {
                    listener.onTabChosen(tab);
                }
            });
            items.add(item);
            addView(item);
            final CharSequence offer = offers.get(tab);
            if (offer != null)
            {
                item.markOffer(offer);
            }
        }
        showSelected();
        requestLayout();
    }

    /**
     * KHANDAQ (redesign v2): a version on offer marks {@code tab} (Settings) with UpdateFlow's ink dot at the top end
     * corner of its icon, and TalkBack says the offer after the tab's name; null takes it away.
     */
    void markOffer(@NonNull final AirTabs.Tab tab, @Nullable final CharSequence offer)
    {
        if (offer == null)
        {
            offers.remove(tab);
        }
        else
        {
            offers.put(tab, offer);
        }
        for (final Item item : items)
        {
            if (item.tab == tab)
            {
                item.markOffer(offer);
            }
        }
    }

    /**
     * Whether the dot of an offer stands after a tab's label: at 200 % (the kit's .huge) the icons are hidden, so the
     * dot leaves the pill for the label, as a count stands after a filter's name.
     */
    static boolean dotByLabel(final boolean offered, final boolean huge)
    {
        return offered && huge;
    }

    void setListener(@Nullable final Listener listener)
    {
        this.listener = listener;
    }

    /** The tab on screen; null while a screen that is no tab shows (My profile). */
    void setSelected(@Nullable final AirTabs.Tab tab)
    {
        if (tab == selected)
        {
            return;
        }
        selected = tab;
        showSelected();
    }

    @Nullable
    AirTabs.Tab selected()
    {
        return selected;
    }

    /** Whether the tabs stand in rows of two without their icons (the kit's 200 %). */
    boolean huge()
    {
        return huge;
    }

    int columns()
    {
        return columns;
    }

    private int rows()
    {
        return rows(items.size(), columns);
    }

    /** The rows that many tabs take in so many columns. */
    static int rows(final int count, final int columns)
    {
        return count <= 0 || columns <= 0 ? 0 : (count + columns - 1) / columns;
    }

    /** The columns of the bar: every tab in one row, or two a row when the labels are large. */
    static int columns(final int count, final boolean huge)
    {
        return huge ? Math.min(2, count) : count;
    }

    /**
     * Whether the tabs stand in rows of two without their icons: the system's text at {@link #HUGE_FROM} or more, or
     * a label, {@code widestLabel} wide on one line, wider than its column of {@code width / count} less {@code side}
     * on each side.
     */
    static boolean huge(final float fontScale, final float widestLabel, final int width, final int count,
                        final int side)
    {
        return fontScale >= HUGE_FROM - 1e-3f || (count > 0 && widestLabel > width / count - 2 * side);
    }

    /** The start of a column's cell from the left edge, its columns mirrored right to left. */
    static int cellLeft(final int width, final int column, final int columns, final boolean rtl)
    {
        final int start = width * column / columns;
        final int end = width * (column + 1) / columns;
        return rtl ? width - end : start;
    }

    /** The width of a column's cell; the cells of a row fill the width to the pixel. */
    static int cellWidth(final int width, final int column, final int columns)
    {
        return width * (column + 1) / columns - width * column / columns;
    }

    private void showSelected()
    {
        for (final Item item : items)
        {
            item.show(item.tab == selected, huge);
        }
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int count = items.size();
        if (count == 0)
        {
            setMeasuredDimension(width, 0);
            return;
        }
        final boolean wasHuge = huge;
        float widest = 0f;
        for (final Item item : items)
        {
            widest = Math.max(widest, Layout.getDesiredWidth(item.label.getText(), item.label.getPaint()));
        }
        huge = huge(getResources().getConfiguration().fontScale, widest, width, count, side);
        columns = columns(count, huge);
        if (huge != wasHuge)
        {
            showSelected();
        }
        final int least = huge ? target : height;
        int total = 0;
        for (int row = 0; row < rows(); row++)
        {
            int rowHeight = least;
            for (int column = 0; column < columns; column++)
            {
                final int index = row * columns + column;
                if (index >= count)
                {
                    break;
                }
                final Item item = items.get(index);
                item.measure(MeasureSpec.makeMeasureSpec(cellWidth(width, column, columns), MeasureSpec.EXACTLY),
                             MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                rowHeight = Math.max(rowHeight, item.getMeasuredHeight());
            }
            // Every item of a row as high as the row, so the whole cell takes the tap.
            for (int column = 0; column < columns; column++)
            {
                final int index = row * columns + column;
                if (index >= count)
                {
                    break;
                }
                items.get(index).measure(
                        MeasureSpec.makeMeasureSpec(cellWidth(width, column, columns), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY));
            }
            total += rowHeight;
        }
        setMeasuredDimension(width, total + getPaddingTop() + getPaddingBottom());
    }


    @Override
    protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
    {
        final int width = r - l;
        final boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int top = getPaddingTop();
        for (int row = 0; row < rows(); row++)
        {
            int rowHeight = 0;
            for (int column = 0; column < columns; column++)
            {
                final int index = row * columns + column;
                if (index >= items.size())
                {
                    break;
                }
                final Item item = items.get(index);
                final int left = cellLeft(width, column, columns, rtl);
                item.layout(left, top, left + item.getMeasuredWidth(), top + item.getMeasuredHeight());
                rowHeight = Math.max(rowHeight, item.getMeasuredHeight());
            }
            top += rowHeight;
        }
    }

    @Override
    protected void onDraw(@NonNull final Canvas canvas)
    {
        super.onDraw(canvas);
        // The kit's hairline over the bar (box-shadow 0 -1px line).
        canvas.drawRect(0f, 0f, getWidth(), ruleWidth, rule);
    }

    /** One tab: its pill with the icon, its label under it. */
    static final class Item extends LinearLayout
    {
        @NonNull
        final AirTabs.Tab tab;
        final FrameLayout pill;
        final ImageView icon;
        final TextView label;
        private final GradientDrawable pillGround = new GradientDrawable();
        private boolean current;
        private boolean huge;
        private boolean offered;
        @Nullable
        private GradientDrawable labelDot;

        Item(@NonNull final Context context, @NonNull final AirTabs.Tab tab)
        {
            super(context);
            this.tab = tab;
            final Resources res = context.getResources();
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            setPaddingRelative(0, res.getDimensionPixelSize(R.dimen.air_tabs_top), 0,
                               res.getDimensionPixelSize(R.dimen.air_tabs_bottom));
            setClickable(true);
            setFocusable(true);
            final TypedValue ripple = new TypedValue();
            if (context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true))
            {
                setForeground(context.getDrawable(ripple.resourceId));
            }
            // Task 56 (level 4, rule 7): on a person's bars the ring of the focus around the tab, on the bar outside
            // its plate; the plate at the largest text keeps its room (paintOnBars).
            final Drawable ring = AirBars.focusRing(context, res.getDimensionPixelSize(R.dimen.kq_space_2));
            if (ring != null)
            {
                final Drawable pressed = getForeground();
                setForeground(pressed == null ? ring : new LayerDrawable(new Drawable[]{pressed, ring}));
            }

            pill = new FrameLayout(context);
            pillGround.setCornerRadius(res.getDimension(R.dimen.air_tabs_pill_height) / 2f);
            pill.setBackground(pillGround);
            pill.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            icon = new ImageView(context);
            icon.setImageResource(tab.icon);
            final int iconSize = res.getDimensionPixelSize(R.dimen.air_tabs_icon);
            pill.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
            addView(pill, new LayoutParams(res.getDimensionPixelSize(R.dimen.air_tabs_pill_width),
                                           res.getDimensionPixelSize(R.dimen.air_tabs_pill_height)));

            label = new TextView(context);
            label.setText(tab.label);
            label.setGravity(Gravity.CENTER);
            label.setIncludeFontPadding(false);
            final LayoutParams params = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            params.topMargin = res.getDimensionPixelSize(R.dimen.air_tabs_gap);
            final int side = res.getDimensionPixelSize(R.dimen.kq_space_4);
            label.setPaddingRelative(side, 0, side, 0);
            addView(label, params);

            ViewCompat.setAccessibilityDelegate(this, new AccessibilityDelegateCompat()
            {
                @Override
                public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                              @NonNull final AccessibilityNodeInfoCompat info)
                {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    final ViewGroup bar = (ViewGroup) getParent();
                    final int index = bar == null ? 0 : bar.indexOfChild(Item.this);
                    final int columns = bar instanceof AirTabBar ? ((AirTabBar) bar).columns : 1;
                    info.setCollectionItemInfo(AccessibilityNodeInfoCompat.CollectionItemInfoCompat.obtain(
                            index / columns, 1, index % columns, 1, false, current));
                    info.setSelected(current);
                    info.setRoleDescription(getResources().getString(R.string.item_view_role_description));
                }
            });
        }

        /** The dot of an offer on the icon, the offer said after the name; null takes them away. */
        void markOffer(@Nullable final CharSequence offer)
        {
            final Resources res = getResources();
            UpdateFlow.markSettings(pill, label.getText(), offer, AirUi.color(getContext(), R.color.kq_ink),
                                    res.getDimensionPixelSize(R.dimen.kq_size_dot),
                                    res.getDimensionPixelSize(R.dimen.air_tabs_icon));
            // The pill is a picture TalkBack leaves out; the tab says the offer.
            pill.setContentDescription(null);
            setContentDescription(offer == null ? null
                                                : label.getText() + SpokenJoin.of(getContext()).sentences + offer);
            offered = offer != null;
            showLabelDot();
            paintOnBars();
        }

        /** The dot after the label while the icons are hidden; none otherwise. */
        private void showLabelDot()
        {
            label.setCompoundDrawablesRelative(null, null, dotByLabel(offered, huge) ? labelDot() : null, null);
        }

        private Drawable labelDot()
        {
            if (labelDot == null)
            {
                final Resources res = getResources();
                final int side = res.getDimensionPixelSize(R.dimen.kq_size_dot);
                labelDot = new GradientDrawable();
                labelDot.setShape(GradientDrawable.OVAL);
                labelDot.setColor(AirUi.color(getContext(), R.color.kq_ink));
                labelDot.setBounds(0, 0, side, side);
                label.setCompoundDrawablePadding(res.getDimensionPixelSize(R.dimen.kq_space_6));
            }
            return labelDot;
        }

        /**
         * Task 56 (level 4, design/DESIGN.md rule 7): on a person's bars each part of the tab in its role of the bar,
         * over the look show gave it. The chosen tab: its plate SELECTED, at the largest text the cell less the room of
         * the ring; what stands on the plate ON_SELECTED (the icon, the name at the largest text, the dot of an offer);
         * its name under the plate ACCENT. A tab not chosen: its icon and its name INK_2, the dot INK.
         */
        private void paintOnBars()
        {
            final int[] bars = KqPalette.barsOf(getContext());
            if (bars == null)
            {
                return;
            }
            final int plate = bars[KqDerive.barIndex(AirBars.SELECTED)];
            final int onPlate = bars[KqDerive.barIndex(AirBars.ON_SELECTED)];
            final int quiet = bars[KqDerive.barIndex(AirBars.INK_2)];
            label.setTextColor(!current ? quiet : huge ? onPlate : bars[KqDerive.barIndex(AirBars.ACCENT)]);
            icon.setImageTintList(ColorStateList.valueOf(current ? onPlate : quiet));
            pillGround.setColor(current ? plate : android.graphics.Color.TRANSPARENT);
            if (huge && current)
            {
                final Resources res = getResources();
                final GradientDrawable cell = new GradientDrawable();
                cell.setColor(plate);
                cell.setCornerRadius(res.getDimension(R.dimen.kq_radius_control));
                setBackground(new InsetDrawable(cell, res.getDimensionPixelSize(R.dimen.kq_space_6)));
            }
            final int dot = current ? onPlate : bars[KqDerive.barIndex(AirBars.INK)];
            final Object onIcon = pill.getTag(R.id.air_update_dot);
            if (onIcon instanceof GradientDrawable)
            {
                ((GradientDrawable) onIcon).setColor(dot);
            }
            if (labelDot != null)
            {
                labelDot.setColor(dot);
            }
        }

        /** Its look while on screen or not, in the bar's size. */
        void show(final boolean current, final boolean huge)
        {
            this.current = current;
            this.huge = huge;
            setSelected(current);
            final Context context = getContext();
            final int ink = AirUi.color(context, current ? R.color.kq_accent : R.color.kq_ink_2);
            final int tint = AirUi.color(context, R.color.kq_selected);
            TextViewCompat.setTextAppearance(label, current ? R.style.TextAppearance_KQ_Air_NavigationStrong
                                                            : R.style.TextAppearance_KQ_Navigation);
            label.setTextColor(ink);
            icon.setImageTintList(ColorStateList.valueOf(ink));
            pillGround.setColor(current ? tint : android.graphics.Color.TRANSPARENT);
            pill.setVisibility(huge ? GONE : VISIBLE);
            if (huge)
            {
                // A label that is long at this size takes a second line rather than losing its end.
                label.setSingleLine(false);
                label.setMaxLines(Integer.MAX_VALUE);
                label.setEllipsize(null);
                setGravity(Gravity.CENTER);
                if (current)
                {
                    setBackgroundColor(tint);
                }
                else
                {
                    setBackground(null);
                }
            }
            else
            {
                label.setSingleLine(true);
                label.setEllipsize(TextUtils.TruncateAt.END);
                setGravity(Gravity.CENTER_HORIZONTAL);
                setBackground(null);
            }
            showLabelDot();
            paintOnBars();
        }
    }
}
