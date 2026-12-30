package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Checkable;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

/**
 * KHANDAQ (accessibility A-20, A-21, A-22, 22.12.2026; docs/PARITY-settings.md, Appearance, "Where the focus stays"):
 * the screens of the appearance draw their views anew for a choice (Your colours, Chat wallpaper and Sound set their
 * whole column at every tap) or are made again for it (a theme, the mode, Black background, the interface size, under
 * the cross-fade). TalkBack's focus and a keyboard's then went to the top of the screen, or nowhere, after every
 * choice. Each control of such a screen carries a key (mark), the same in every drawing. Before a screen draws again
 * it takes the key of the control holding a focus (keyNow), and after it gives the focus back to the control with that
 * key (restore); when that control goes with the choice (Apply, Cancel, Fix), to the control the choice was about.
 * Across a remake the key waits here (keepAcrossRemake, by ThemeTransitionHelper) for the screen made again
 * (takeKept). The focus comes back once the new drawing is laid out, before its first frame: TalkBack keeps a focus
 * the app gives a new window before it puts its own on the window's first control. The control says its own state
 * (selected, on, its value); nothing more is announced. A finger's taps hold no focus: for them nothing moves, the
 * screen not even scrolled. Public for handOver, which the voice note's player takes from its own package.
 */
public final class AirFocusKeep
{
    /**
     * KHANDAQ (accessibility A-21): how long a slider whose choice makes the screen again waits after a step that no
     * finger made before it chooses (Steps); each step starts the wait again.
     */
    static final long STEP_PAUSE_MS = 1500L;

    /** The key of the control a remake asked to give the focus back to, until the screen made again takes it. */
    @Nullable
    private static String kept = null;

    /**
     * KHANDAQ (APP-15 level 5g): the states a view is drawn in, for redraw's comparison of a text's colours and of a
     * ground: as it stands, pressed, focused, selected, checked, activated, and disabled.
     */
    private static final int[][] STATES = {{android.R.attr.state_enabled},
                                           {android.R.attr.state_enabled, android.R.attr.state_pressed},
                                           {android.R.attr.state_enabled, android.R.attr.state_focused},
                                           {android.R.attr.state_enabled, android.R.attr.state_selected},
                                           {android.R.attr.state_enabled, android.R.attr.state_checked},
                                           {android.R.attr.state_enabled, android.R.attr.state_activated}, {}};

    /** The side, in pixels, a ground of a view not laid out is drawn at to be compared. */
    private static final int GROUND_PX = 48;

    private AirFocusKeep()
    {
    }

    /**
     * KHANDAQ (APP-15 level 5h; docs/PARITY-settings.md, Appearance, "Where the focus stays"): a group of the app's own
     * that lays out its views and draws nothing of its own but its ground and its foreground, as a row of the platform
     * does: the Grid of the tiles of Chat wallpaper, the Flow of the colours, AirSettingRow. redraw compares it as such
     * a row and draws the views in it again in place in turn.
     */
    interface PlainGroup
    {
        /** Whether it is plain now: none of its handlers holds one of its views (a row's switch). */
        default boolean plainNow()
        {
            return true;
        }

        /**
         * This group stood the same as {@code fresh}, its new drawing, and the views of fresh are laid in it in place
         * (redraw): what it holds of its views it takes from fresh, as the views that stand for those (standing), and
         * it turns them for the direction of the screen again. A group that holds none of its views does nothing.
         */
        default void stoodFor(@NonNull final View fresh)
        {
        }
    }

    /** Gives a control its key: the same control has the same key in every drawing of its screen. */
    @NonNull
    static <T extends View> T mark(@NonNull final T view, @NonNull final String key)
    {
        view.setTag(R.id.kq_focus_key, key);
        return view;
    }

    /** The key of one of a list of controls, {@code key}:{@code index} (the options of a segment, the chips). */
    @NonNull
    static String key(@NonNull final String key, final int index)
    {
        return key + ":" + index;
    }

    /** The key a control carries, or null. */
    @Nullable
    static String keyOf(@NonNull final View view)
    {
        final Object key = view.getTag(R.id.kq_focus_key);
        return key instanceof String ? (String) key : null;
    }

    /**
     * The key of the control under {@code root} that holds TalkBack's focus, else a keyboard's: the control itself or
     * the nearest one around the view with the focus. Null when none holds a focus (a finger's tap).
     */
    @Nullable
    static String keyNow(@NonNull final View root)
    {
        final AccessibilityManager accessibility =
                (AccessibilityManager) root.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (accessibility != null && accessibility.isEnabled())
        {
            final String spoken = spokenFocus(root, null);
            if (spoken != null)
            {
                return spoken;
            }
        }
        View view = root.findFocus();
        while (view != null)
        {
            final String key = keyOf(view);
            if (key != null)
            {
                return key;
            }
            if (view == root)
            {
                return null;
            }
            final ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /** {@code first}, then {@code more}: the keys a restore tries in turn. */
    @NonNull
    static String[] keys(@Nullable final String first, @NonNull final String... more)
    {
        final String[] keys = new String[more.length + 1];
        keys[0] = first;
        System.arraycopy(more, 0, keys, 1, more.length);
        return keys;
    }

    /** keyNow, or {@code otherwise} when no control of the screen holds a focus. */
    @Nullable
    static String keyNow(@NonNull final View root, @Nullable final String otherwise)
    {
        final String now = keyNow(root);
        return now != null ? now : otherwise;
    }

    /** The key of the control around the view with TalkBack's focus under {@code view}; {@code around} is its own. */
    @Nullable
    private static String spokenFocus(@NonNull final View view, @Nullable final String around)
    {
        if (view.getVisibility() != View.VISIBLE)
        {
            return null;
        }
        final String own = keyOf(view);
        final String key = own != null ? own : around;
        if (key != null && view.createAccessibilityNodeInfo().isAccessibilityFocused())
        {
            return key;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final String found = spokenFocus(group.getChildAt(i), key);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The focus given back to the control under {@code root} with the first of {@code keys} it holds, once the new
     * drawing is laid out and before its first frame (focus). Nothing for no key.
     */
    static void restore(@NonNull final View root, @Nullable final String... keys)
    {
        boolean any = false;
        for (final String key : keys)
        {
            any |= key != null;
        }
        if (!any)
        {
            return;
        }
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener()
        {
            @Override
            public boolean onPreDraw()
            {
                // The observer of the window: the root's own was merged into it when the root came into the window.
                final ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive())
                {
                    observer.removeOnPreDrawListener(this);
                }
                final View control = take(root, keys);
                if (control != null)
                {
                    // A scroll the screen puts back after it is drawn (a post of its own) leaves the control in view.
                    root.post(() -> show(control));
                }
                return true;
            }
        });
    }

    /**
     * Now: the focus given to the control under {@code root} with the first of {@code keys} that can hold it, brought
     * into view. False when none can.
     */
    static boolean focus(@NonNull final View root, @Nullable final String... keys)
    {
        return take(root, keys) != null;
    }

    /**
     * KHANDAQ (APP-15 level 5g; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the key of the control
     * under {@code root} that restore gives the focus to by {@code keys} now, chosen as it chooses it, with no focus
     * moved: for TalkBack the first of them shown, for a keyboard the first that can take its focus. Null for none,
     * and for a finger's taps.
     */
    @Nullable
    static String keyGiven(@NonNull final View root, @Nullable final String... keys)
    {
        final View control = pick(root, keys);
        return control != null ? keyOf(control) : null;
    }

    /**
     * KHANDAQ (APP-15 level 5g): the keys a screen gives the focus back by as the controls a focus waited for come (a
     * warning's Fix as the fixes come; {@code waits} the keys a Fix or a Keep gave the focus by while they were worked
     * out): {@code waits} while the focus stands on the control they gave it to, so that it comes on to the first of
     * them that has come; else the key of the control it stands on, where it was moved meanwhile, also to another of
     * them; none where it stands on no control with a key. Taken before the screen draws again.
     */
    @NonNull
    static String[] afterWait(@NonNull final View root, @Nullable final String[] waits)
    {
        final String held = keyNow(root);
        return waits != null && held != null && held.equals(keyGiven(root, waits)) ? waits : keys(held);
    }

    /**
     * KHANDAQ (APP-15 level 5g): restore, after a drawing in place (redraw), but nothing while the focus stands on the
     * control {@code keys} give it to now: that control stayed as it was drawn, and TalkBack, whose focus did not move,
     * says nothing again.
     */
    static void restoreInPlace(@NonNull final View root, @Nullable final String... keys)
    {
        final String now = keyNow(root);
        if (now == null || !now.equals(keyGiven(root, keys)))
        {
            restore(root, keys);
        }
    }

    /**
     * KHANDAQ (APP-15 level 5g, accessibility A-20; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the
     * views of {@code into} drawn again as those of {@code fresh}, a new drawing of them, in place. A view that is the
     * same as the one of {@code fresh} drawn for it (same) stays as it is drawn, and with it a focus on it, TalkBack's
     * or a keyboard's: TalkBack, whose focus does not move, says nothing again. In a group that stays its views are
     * drawn again in place in turn. A view of {@code fresh} comes where none stood, or for one that is not the same; a
     * view {@code fresh} has not goes. A view that stays takes the LayoutParams of the new drawing and keeps its
     * handlers: those must take what they act on as they are pressed (the warning now in their place), not hold what
     * was drawn; what holds a view of the new drawing acts on the view that stands for it (standing). {@code fresh} is
     * left empty.
     */
    static void redraw(@NonNull final ViewGroup into, @NonNull final ViewGroup fresh)
    {
        int at = 0;
        while (fresh.getChildCount() > 0)
        {
            final View next = fresh.getChildAt(0);
            final ViewGroup.LayoutParams params = next.getLayoutParams();
            fresh.removeViewAt(0);
            final int found = placeOf(into, at, next);
            if (found > at)
            {
                // The views before it are gone from the new drawing.
                into.removeViews(at, found - at);
            }
            final View stood = found >= 0 ? into.getChildAt(at) : null;
            if (stood != null && same(stood, next))
            {
                stood.setLayoutParams(params);
                next.setTag(R.id.kq_focus_stands, stood);
                if (stood instanceof ViewGroup)
                {
                    redraw((ViewGroup) stood, (ViewGroup) next);
                }
                if (stood instanceof PlainGroup)
                {
                    ((PlainGroup) stood).stoodFor(next);
                }
            }
            else
            {
                if (stood != null)
                {
                    into.removeViewAt(at);
                }
                into.addView(next, at, params);
            }
            at++;
        }
        if (into.getChildCount() > at)
        {
            into.removeViews(at, into.getChildCount() - at);
        }
    }

    /**
     * KHANDAQ (APP-15 level 5h; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the view that stands for
     * {@code drawn}, a view of a new drawing that redraw laid in place: the view shown it was the same as, which stayed
     * in its place, else {@code drawn} itself. What holds a view of its own drawing acts on the one that stands (the
     * value a slider of Chat wallpaper shows, the parts the screen draws again).
     */
    @NonNull
    @SuppressWarnings("unchecked")
    static <T extends View> T standing(@NonNull final T drawn)
    {
        final Object stood = drawn.getTag(R.id.kq_focus_stands);
        // same takes a view for one of its own class only.
        return stood instanceof View ? (T) stood : drawn;
    }

    /**
     * The place, from {@code at} on, of the view of {@code into} that {@code next} is drawn for: the first with its
     * key, for a view with one; the one at {@code at} when neither it nor {@code next} has one. -1 for none.
     */
    private static int placeOf(@NonNull final ViewGroup into, final int at, @NonNull final View next)
    {
        final String key = keyOf(next);
        if (key == null)
        {
            return at < into.getChildCount() && keyOf(into.getChildAt(at)) == null ? at : -1;
        }
        for (int i = at; i < into.getChildCount(); i++)
        {
            if (key.equals(keyOf(into.getChildAt(i))))
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * Whether {@code kept} is the same as {@code fresh}, its new drawing, in all a person reads or presses of it and in
     * its look: its class and key; its words, its description of its own (ownDescription) and state description;
     * checked, enabled, selected, shown; whether it can be focused (in touch mode too), clicked and long clicked, is
     * read and is a heading; the role, hint and checked state TalkBack reads of it; its padding, by its start and its
     * end where it is set so (a view in no window yet resolves them from left to right, one shown in the direction of
     * its screen), its least size, its ground and what it draws over it, and whether it is clipped to its outline; a
     * text's colours, size, type, line height, gravity, alignment (drawnAlignment), direction, least size, lines,
     * ellipsis and hyphenation; a row's orientation and gravity. A view whose look is its meaning is never the same,
     * so it is drawn anew: a view of another class than a text, a row or a frame of the platform or a plain group of
     * the app (an image, the dot of a swatch, a slider, a ring of work, a view that draws itself), and a text with an
     * icon by it; a ground or what is drawn over a view is the same only as it draws the same (sameGround). Each
     * property the warnings of Your colours and of an import, the views of Chat wallpaper and those of the card of a
     * link set on their views is here (AppearanceFocusWiringTest).
     */
    private static boolean same(@NonNull final View kept, @NonNull final View fresh)
    {
        if (kept.getClass() != fresh.getClass() || !plain(kept) || !TextUtils.equals(keyOf(kept), keyOf(fresh))
            || !TextUtils.equals(ownDescription(kept), ownDescription(fresh))
            || !TextUtils.equals(ViewCompat.getStateDescription(kept), ViewCompat.getStateDescription(fresh))
            || kept instanceof Checkable && ((Checkable) kept).isChecked() != ((Checkable) fresh).isChecked()
            || kept.isEnabled() != fresh.isEnabled() || kept.isSelected() != fresh.isSelected()
            || kept.getVisibility() != fresh.getVisibility() || kept.isFocusable() != fresh.isFocusable()
            || kept.isFocusableInTouchMode() != fresh.isFocusableInTouchMode()
            || kept.isClickable() != fresh.isClickable() || kept.isLongClickable() != fresh.isLongClickable()
            || kept.getImportantForAccessibility() != fresh.getImportantForAccessibility()
            || ViewCompat.isAccessibilityHeading(kept) != ViewCompat.isAccessibilityHeading(fresh)
            || !sameRole(kept, fresh) || kept.isPaddingRelative() != fresh.isPaddingRelative()
            // KHANDAQ (APP-15 level 6): the pills of Your colours and of Chat wallpaper set theirs by start and end.
            || (kept.isPaddingRelative() ? kept.getPaddingStart() != fresh.getPaddingStart()
                                           || kept.getPaddingEnd() != fresh.getPaddingEnd()
                                         : kept.getPaddingLeft() != fresh.getPaddingLeft()
                                           || kept.getPaddingRight() != fresh.getPaddingRight())
            || kept.getPaddingTop() != fresh.getPaddingTop() || kept.getPaddingBottom() != fresh.getPaddingBottom()
            || !sameGround(kept, kept.getBackground(), fresh.getBackground())
            // KHANDAQ (APP-15 level 5h): a ripple or a row's selection drawn over a view is its look too.
            || !sameGround(kept, kept.getForeground(), fresh.getForeground())
            || kept.getForegroundGravity() != fresh.getForegroundGravity()
            || kept.getMinimumWidth() != fresh.getMinimumWidth() || kept.getMinimumHeight() != fresh.getMinimumHeight()
            || kept.getClipToOutline() != fresh.getClipToOutline())
        {
            return false;
        }
        if (kept instanceof TextView)
        {
            final TextView text = (TextView) kept;
            final TextView next = (TextView) fresh;
            return TextUtils.equals(text.getText(), next.getText()) && noIcon(text) && noIcon(next)
                   && sameColours(text.getTextColors(), next.getTextColors())
                   && text.getTextSize() == next.getTextSize() && Objects.equals(text.getTypeface(), next.getTypeface())
                   && text.getLineHeight() == next.getLineHeight() && text.getGravity() == next.getGravity()
                   && text.getTextAlignment() == drawnAlignment(next)
                   // KHANDAQ (APP-15 level 6): read once measured, as the alignment (the label of a link's card).
                   && text.getTextDirection() == next.getTextDirection() && text.getMinHeight() == next.getMinHeight()
                   && text.getMinWidth() == next.getMinWidth() && text.getMaxLines() == next.getMaxLines()
                   && text.getEllipsize() == next.getEllipsize()
                   && text.getHyphenationFrequency() == next.getHyphenationFrequency();
        }
        if (kept instanceof LinearLayout)
        {
            return ((LinearLayout) kept).getOrientation() == ((LinearLayout) fresh).getOrientation()
                   && ((LinearLayout) kept).getGravity() == ((LinearLayout) fresh).getGravity();
        }
        // A frame of the platform, a plain group of the app: their look is all in the above.
        return true;
    }

    /**
     * Whether {@code view} is a text, a row or a frame of the platform's own, or a group of the app plain now
     * (PlainGroup), whose look is all in what same compares.
     */
    private static boolean plain(@NonNull final View view)
    {
        return view.getClass() == TextView.class || view.getClass() == LinearLayout.class
               || view.getClass() == FrameLayout.class
               || view instanceof PlainGroup && view instanceof ViewGroup && ((PlainGroup) view).plainNow();
    }

    /**
     * The alignment {@code fresh}, a text of the new drawing, is drawn with: it is measured first, as a view in its
     * window is before it is drawn. A view added to a group has the alignment it resolved reset until it is measured
     * (ViewGroup.addView, View.resetRtlProperties), and the default stands meanwhile: the words of a warning, which
     * start their lines at the start (AirScreenKit.text), read otherwise than the same words shown, and were drawn
     * anew at each drawing in place. In no window a text that takes its alignment from its group has the default.
     */
    private static int drawnAlignment(@NonNull final TextView fresh)
    {
        fresh.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return fresh.getTextAlignment();
    }

    /**
     * KHANDAQ (APP-15 level 6): the description {@code view} has of its own: none while it says words as a line does
     * (AirUi.sayOnLine), described as them for SpokenOnce.SAYING_MS. Drawn again with the same words, the line stays as
     * it is and says them to their end; before, it was drawn anew as it said them, and a screen reader that had not
     * read the change yet could miss them (the card of a link drawn again as Tox gives our ID, a failure under Add).
     */
    @Nullable
    private static CharSequence ownDescription(@NonNull final View view)
    {
        final Object spoken = view.getTag(R.id.air_line_spoken);
        return spoken instanceof SpokenOnce && ((SpokenOnce) spoken).saying() ? null : view.getContentDescription();
    }

    /**
     * Whether TalkBack reads the same role, hint and checked state of both: the class name (roleOf), the hint and
     * whether they are checkable and checked, of their nodes. The new drawing is in no window as it is compared, and
     * the node of a view in none names no class of its own (the platform's onInitializeAccessibilityNodeInfoInternal
     * gives nothing then): only what a delegate sets there (AirUi.markAsButton, a choice of AirSettingRow), and a
     * text's hint.
     */
    private static boolean sameRole(@NonNull final View kept, @NonNull final View fresh)
    {
        final AccessibilityNodeInfo node = kept.createAccessibilityNodeInfo();
        final AccessibilityNodeInfo next = fresh.createAccessibilityNodeInfo();
        return TextUtils.equals(roleOf(kept, node), roleOf(fresh, next))
               && TextUtils.equals(node.getHintText(), next.getHintText())
               && node.isCheckable() == next.isCheckable() && node.isChecked() == next.isChecked();
    }

    /**
     * The class name TalkBack reads of {@code view}: the one its node names, as a delegate sets it; with none there
     * (a view in no window), the view's own, which its node names once it is shown.
     */
    @Nullable
    private static CharSequence roleOf(@NonNull final View view, @NonNull final AccessibilityNodeInfo node)
    {
        final CharSequence named = node.getClassName();
        return named != null ? named : view.getAccessibilityClassName();
    }

    /**
     * Whether two grounds look the same: none on both, or grounds of one class that draw the same at the size of
     * {@code kept} in each of STATES. A ground of a resource has a state of its own in each view (a state list makes
     * one for each), so the drawing tells, and a colour drawn in code (a swatch) differs by its colour. A ground that
     * cannot be drawn apart from its view (no ConstantState) is never the same.
     */
    private static boolean sameGround(@NonNull final View kept, @Nullable final Drawable mine,
                                      @Nullable final Drawable theirs)
    {
        if (mine == null || theirs == null)
        {
            return mine == theirs;
        }
        final Drawable.ConstantState one = mine.getConstantState();
        final Drawable.ConstantState two = theirs.getConstantState();
        if (one == null || two == null || mine.getClass() != theirs.getClass())
        {
            return false;
        }
        if (one == two)
        {
            return true;
        }
        final int width = kept.getWidth() > 0 ? kept.getWidth() : GROUND_PX;
        final int height = kept.getHeight() > 0 ? kept.getHeight() : GROUND_PX;
        final Bitmap first = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        final Bitmap second = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try
        {
            for (final int[] state : STATES)
            {
                drawIn(first, one, kept, state);
                drawIn(second, two, kept, state);
                if (!first.sameAs(second))
                {
                    return false;
                }
            }
            return true;
        }
        finally
        {
            first.recycle();
            second.recycle();
        }
    }

    /**
     * A new drawable of {@code ground} drawn over all of {@code into}, in {@code state} with no fade between states, as
     * {@code kept} lays it out: the drawable a view holds is left as it is.
     */
    private static void drawIn(@NonNull final Bitmap into, @NonNull final Drawable.ConstantState ground,
                               @NonNull final View kept, @NonNull final int[] state)
    {
        into.eraseColor(Color.TRANSPARENT);
        final Drawable drawable = ground.newDrawable(kept.getResources(), kept.getContext().getTheme()).mutate();
        drawable.setLayoutDirection(kept.getLayoutDirection());
        drawable.setState(state);
        drawable.jumpToCurrentState();
        drawable.setBounds(0, 0, into.getWidth(), into.getHeight());
        drawable.draw(new Canvas(into));
    }

    /** Whether two lists of the colours of a text give the same colour in each of STATES. */
    private static boolean sameColours(@NonNull final ColorStateList kept, @NonNull final ColorStateList fresh)
    {
        for (final int[] state : STATES)
        {
            if (kept.getColorForState(state, kept.getDefaultColor())
                != fresh.getColorForState(state, fresh.getDefaultColor()))
            {
                return false;
            }
        }
        return true;
    }

    /** Whether a text has no icon by it: none of its compound drawables, relative or not. */
    private static boolean noIcon(@NonNull final TextView text)
    {
        for (final Drawable[] side : new Drawable[][]{text.getCompoundDrawables(), text.getCompoundDrawablesRelative()})
        {
            for (final Drawable drawable : side)
            {
                if (drawable != null)
                {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * KHANDAQ (accessibility A-11, 23.12.2026; docs/SPOKEN.md section 4): a control that goes and the one that takes
     * its place, as Listen and Pause of a voice note at a tap and at the note's end. {@code coming} is shown, and it
     * takes the focus {@code going} held, TalkBack's and a keyboard's, before {@code going} goes: the person stays
     * where they stood, and the control now there says its name as any control TalkBack comes to. A control that held
     * no focus moves none, so a finger's tap with no screen reader leaves the focus as it is; nothing is announced.
     */
    public static void handOver(@NonNull final View going, @NonNull final View coming)
    {
        final boolean shown = going.getVisibility() == View.VISIBLE;
        final boolean keyboard = shown && going.isFocused();
        final boolean spoken = shown && spokenOn(going);
        coming.setVisibility(View.VISIBLE);
        if (keyboard)
        {
            coming.requestFocus();
        }
        if (spoken)
        {
            coming.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }
        going.setVisibility(View.GONE);
    }

    /** Whether TalkBack's focus stands on {@code view} itself (A-61: on Undo of a toast as it is taken). */
    static boolean spokenOn(@NonNull final View view)
    {
        final AccessibilityManager accessibility =
                (AccessibilityManager) view.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        return accessibility != null && accessibility.isEnabled()
               && view.createAccessibilityNodeInfo().isAccessibilityFocused();
    }

    /**
     * KHANDAQ (accessibility A-07, 23.12.2026; docs/SPOKEN.md section 4): the focus {@code from} holds, on itself or on
     * a control in it, TalkBack's and a keyboard's, given to {@code to}, which stands shown: as the bar of a voice note
     * that records takes the focus of the microphone it covers, and gives it back as it goes. Where {@code from} holds
     * none, none moves; nothing is announced.
     */
    static void pass(@NonNull final View from, @NonNull final View to)
    {
        final boolean keyboard = from.hasFocus();
        final AccessibilityManager accessibility =
                (AccessibilityManager) from.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        final boolean spoken = accessibility != null && accessibility.isEnabled() && spokenIn(from);
        if (keyboard)
        {
            to.requestFocus();
        }
        if (spoken)
        {
            to.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }
    }

    /**
     * KHANDAQ (APP-13 a11): whether TalkBack's focus stands on {@code view} or on a view in it, all of them shown, as a
     * press of it is made (ReplyTargetJump.follow: a quote, a button, a row of a list).
     */
    static boolean spokenWithin(@NonNull final View view)
    {
        final AccessibilityManager accessibility =
                (AccessibilityManager) view.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        return accessibility != null && accessibility.isEnabled() && spokenIn(view);
    }

    /** Whether TalkBack's focus stands on {@code view} or on a view in it, all of them shown. */
    private static boolean spokenIn(@NonNull final View view)
    {
        if (view.getVisibility() != View.VISIBLE)
        {
            return false;
        }
        if (view.createAccessibilityNodeInfo().isAccessibilityFocused())
        {
            return true;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                if (spokenIn(group.getChildAt(i)))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * KHANDAQ (accessibility A-19, 23.12.2026; docs/SPOKEN.md section 4): the place in {@code list} of the row of
     * {@code control}, a card answered by its own button (Accept on a request), when TalkBack's focus stands in that
     * row, on it or on a view in it: its adapter position; NO_POSITION when the focus stands elsewhere or there is none
     * (a finger's tap, no screen reader). A keyboard's focus is the list's own: RecyclerView gives it to the row in the
     * place of one that goes.
     */
    static int spokenRow(@NonNull final RecyclerView list, @NonNull final View control)
    {
        final AccessibilityManager accessibility =
                (AccessibilityManager) list.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (accessibility == null || !accessibility.isEnabled())
        {
            return RecyclerView.NO_POSITION;
        }
        final View row = list.findContainingItemView(control);
        return row != null && spokenIn(row) ? list.getChildAdapterPosition(row) : RecyclerView.NO_POSITION;
    }

    /**
     * Once {@code list} is laid out again, before it is drawn: TalkBack's focus on the row now at {@code place}
     * (spokenRow), where the row that held it went from, or on the first row after it that reads anything, else on the
     * nearest before it, as RecyclerView gives a keyboard's focus; then {@code then}, so that what it says comes after
     * the row TalkBack came to. With NO_POSITION only {@code then}, as with a list in no window; a list that leaves
     * its window before it is drawn does neither. Nothing is announced.
     */
    static void giveRow(@NonNull final RecyclerView list, final int place, @NonNull final Runnable then)
    {
        if (!list.isAttachedToWindow())
        {
            then.run();
            return;
        }
        OneShotPreDrawListener.add(list, () -> {
            final View first = place == RecyclerView.NO_POSITION ? null : readAt(list, place);
            if (first != null)
            {
                first.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            }
            then.run();
        });
    }

    /**
     * KHANDAQ (accessibility A-61, 23.12.2026; docs/SPOKEN.md section 4): TalkBack's focus on the row at {@code place}
     * in {@code list}, a row that comes back to the list (a card declined, by Undo), as giveRow gives it, once the list
     * is laid out and its item animations have ended: a row that comes fades in from nothing, and TalkBack's focus is
     * given to no row not yet shown. A list in no window, or that leaves it first, gives none; nothing is announced.
     */
    static void giveRowShown(@NonNull final RecyclerView list, final int place)
    {
        if (!list.isAttachedToWindow())
        {
            return;
        }
        OneShotPreDrawListener.add(list, () -> {
            final RecyclerView.ItemAnimator animator = list.getItemAnimator();
            final Runnable give = () -> {
                final View first = list.isAttachedToWindow() ? readAt(list, place) : null;
                if (first != null)
                {
                    first.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                }
            };
            if (animator == null)
            {
                give.run();
            }
            else
            {
                animator.isRunning(give::run);
            }
        });
    }

    /**
     * The element TalkBack comes to first in the row at {@code place} in {@code list}, else in the first row after it
     * that has one, else in the nearest before it: rows laid out only. Null for none.
     */
    @Nullable
    private static View readAt(@NonNull final RecyclerView list, final int place)
    {
        final RecyclerView.Adapter<?> adapter = list.getAdapter();
        final int count = adapter == null ? 0 : adapter.getItemCount();
        for (int at = place; at < count; at++)
        {
            final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(at);
            if (row == null)
            {
                break;
            }
            final View first = firstRead(row.itemView);
            if (first != null)
            {
                return first;
            }
        }
        for (int at = Math.min(place, count) - 1; at >= 0; at--)
        {
            final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(at);
            if (row == null)
            {
                return null;
            }
            final View first = firstRead(row.itemView);
            if (first != null)
            {
                return first;
            }
        }
        return null;
    }

    /**
     * The element of {@code view} TalkBack comes to first, as it reads a row of a list: the view itself when it is a
     * control or reads words, its own or those of the elements in it that are no controls (a card's title, time and
     * text, read as one); else the first such element in it. Shown and of importance to accessibility; null for none.
     * KHANDAQ (APP-13 a11): also the entry a jump to a message gives TalkBack's focus to (ReplyTargetJump).
     */
    @Nullable
    static View firstRead(@NonNull final View view)
    {
        if (view.getVisibility() != View.VISIBLE)
        {
            return null;
        }
        if (view.isImportantForAccessibility() && (control(view) || reads(view)))
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = firstRead(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** Whether {@code view} is a control: a tap, a long press or a keyboard acts on it. */
    private static boolean control(@NonNull final View view)
    {
        return view.isClickable() || view.isLongClickable() || view.isFocusable();
    }

    /** Whether {@code view} reads words: its own, a description or a text shown, or those of an element in it. */
    private static boolean reads(@NonNull final View view)
    {
        if (view.getVisibility() != View.VISIBLE)
        {
            return false;
        }
        if (view.isImportantForAccessibility() && hasWords(view))
        {
            return true;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View child = group.getChildAt(i);
                // A control's words are its own: TalkBack reads them as it comes to it.
                if (!control(child) && reads(child))
                {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether {@code view} has words of its own: a description, or a text it shows. */
    private static boolean hasWords(@NonNull final View view)
    {
        final CharSequence description = view.getContentDescription();
        if (description != null && description.length() > 0)
        {
            return true;
        }
        return view instanceof TextView && ((TextView) view).getText().length() > 0;
    }

    /**
     * TalkBack's focus on the first control with one of {@code keys}, and a keyboard's unless it is a field that opens
     * the keyboard; without TalkBack the first a keyboard's focus can go to (shown, focusable, enabled, no field). The
     * control taken, or null; a finger's taps (touch mode without TalkBack) take none.
     */
    @Nullable
    private static View take(@NonNull final View root, @Nullable final String... keys)
    {
        final View control = pick(root, keys);
        if (control == null)
        {
            return null;
        }
        show(control);
        if (!field(control))
        {
            control.requestFocus();
        }
        if (touchExplored(root))
        {
            control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
        }
        return control;
    }

    /** The control take gives the focus to, chosen as it chooses it, with no focus moved; null for none. */
    @Nullable
    private static View pick(@NonNull final View root, @Nullable final String... keys)
    {
        final boolean spoken = touchExplored(root);
        if (!spoken && root.isInTouchMode())
        {
            return null;
        }
        for (final String key : keys)
        {
            final View control = key != null ? find(root, key) : null;
            if (control != null && (spoken || !field(control) && control.isFocusable() && control.isEnabled()))
            {
                return control;
            }
        }
        return null;
    }

    /** Whether TalkBack explores the screen by touch: then its focus is the one a control is given. */
    private static boolean touchExplored(@NonNull final View view)
    {
        final AccessibilityManager accessibility =
                (AccessibilityManager) view.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        return accessibility != null && accessibility.isEnabled() && accessibility.isTouchExplorationEnabled();
    }

    /** Whether {@code control} is a field that opens the keyboard. */
    private static boolean field(@NonNull final View control)
    {
        return control instanceof EditText || control.onCheckIsTextEditor();
    }

    /** The whole of {@code control} brought into the screen, as little scrolled as it takes. */
    private static void show(@NonNull final View control)
    {
        if (control.isShown())
        {
            control.requestRectangleOnScreen(new Rect(0, 0, control.getWidth(), control.getHeight()), true);
        }
    }

    /**
     * The shown control under {@code root} (root included) with {@code key}, or null: a choice drawn in two forms (a
     * segment's options or its radio rows) has the key on both, and the form its width took is the one shown.
     */
    @Nullable
    static View find(@NonNull final View root, @NonNull final String key)
    {
        if (key.equals(keyOf(root)) && root.isShown())
        {
            return root;
        }
        if (root instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = find(group.getChildAt(i), key);
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * The key of the control the screen made again gives the focus back to; null keeps none (ThemeTransitionHelper).
     */
    static void keepAcrossRemake(@Nullable final String key)
    {
        kept = key;
    }

    /** The key a remake kept, once: the screen made again takes it, and the next one finds none. */
    @Nullable
    static String takeKept()
    {
        final String key = kept;
        kept = null;
        return key;
    }

    /**
     * KHANDAQ (accessibility A-21): the steps of a slider whose choice makes the screen again (the interface size makes
     * the activity again in it). A finger's drag is chosen as it ends, as before. A step that no finger made (a
     * keyboard's arrows, TalkBack's adjust) is shown at once and chosen STEP_PAUSE_MS after the last one, each step
     * starting the wait again, and only while the slider's window has the focus (a sheet or a menu over the screen
     * waits for it to close). Made again at every step, the screen took the focus away from the slider, and the next
     * step with it. What waits is chosen at once as the screen is left or pauses (chooseWaiting), so the size shown is
     * the size kept. Without a pause (pauses false) every step is chosen at once, as before.
     */
    static final class Steps implements SeekBar.OnSeekBarChangeListener
    {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final SeekBar slider;
        private final boolean pauses;
        /** Shows the size of a position: during a drag, and of a step that waits. */
        private final IntConsumer show;
        /** Chooses the size of a position; true when that makes the screen again. */
        private final IntPredicate choose;
        private final Runnable pause = this::paused;
        private boolean dragging = false;
        /** The position that waits to be chosen, -1 for none. */
        private int waiting = -1;

        Steps(@NonNull final SeekBar slider, final boolean pauses, @NonNull final IntConsumer show,
              @NonNull final IntPredicate choose)
        {
            this.slider = slider;
            this.pauses = pauses;
            this.show = show;
            this.choose = choose;
        }

        @Override
        public void onProgressChanged(final SeekBar seekBar, final int progress, final boolean fromUser)
        {
            if (!fromUser)
            {
                return;
            }
            if (dragging)
            {
                show.accept(progress);
                return;
            }
            if (!pauses)
            {
                choose.test(progress);
                return;
            }
            show.accept(progress);
            waiting = progress;
            main.removeCallbacks(pause);
            main.postDelayed(pause, STEP_PAUSE_MS);
        }

        @Override
        public void onStartTrackingTouch(final SeekBar seekBar)
        {
            drop();
            dragging = true;
        }

        @Override
        public void onStopTrackingTouch(final SeekBar seekBar)
        {
            dragging = false;
            choose.test(seekBar.getProgress());
        }

        private void paused()
        {
            if (!slider.hasWindowFocus())
            {
                // A sheet or a menu over the screen: the screen is not made again under it, only once it is gone.
                main.postDelayed(pause, STEP_PAUSE_MS);
                return;
            }
            chooseWaiting();
        }

        /** The step that waits chosen now; true when that made the screen again, false too when none waits. */
        boolean chooseWaiting()
        {
            if (waiting < 0)
            {
                return false;
            }
            final int progress = waiting;
            drop();
            return choose.test(progress);
        }

        /** The step that waits dropped: the same size was chosen another way (a preset, Default). */
        void drop()
        {
            waiting = -1;
            main.removeCallbacks(pause);
        }
    }
}
