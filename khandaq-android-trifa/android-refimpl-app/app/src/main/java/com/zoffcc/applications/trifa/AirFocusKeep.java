package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.recyclerview.widget.RecyclerView;

import org.khandaq.messenger.R;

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

    private AirFocusKeep()
    {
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
        final AccessibilityManager accessibility =
                (AccessibilityManager) root.getContext().getSystemService(Context.ACCESSIBILITY_SERVICE);
        final boolean spoken = accessibility != null && accessibility.isEnabled()
                               && accessibility.isTouchExplorationEnabled();
        if (!spoken && root.isInTouchMode())
        {
            return null;
        }
        for (final String key : keys)
        {
            final View control = key != null ? find(root, key) : null;
            if (control == null)
            {
                continue;
            }
            final boolean field = control instanceof EditText || control.onCheckIsTextEditor();
            if (!spoken && (field || !control.isFocusable() || !control.isEnabled()))
            {
                continue;
            }
            show(control);
            if (!field)
            {
                control.requestFocus();
            }
            if (spoken)
            {
                control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            }
            return control;
        }
        return null;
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
