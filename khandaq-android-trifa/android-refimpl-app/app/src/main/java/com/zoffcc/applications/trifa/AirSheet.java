package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentDialog;
import androidx.annotation.DimenRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.widget.NestedScrollView;
import androidx.core.widget.TextViewCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, E21, stage 5): a sheet from below in the design's words and shapes, for the
 * questions and the small forms that were dialogs: a title, its words, fields with the words under them,
 * the verb on a button and Cancel apart (design/DESIGN.md, "Errors and questions on the phone").
 * {@link AirQuestion} is its one-verb case.
 */
final class AirSheet
{
    final BottomSheetDialog dialog;
    /** The sheet's own themed context, for the views put on it. */
    final Context context;
    /** The sheet's column: the body up to the first verb, the foot from it on ({@link Frame}). */
    private final Frame frame;
    /** Where {@link #add} puts a view: the body, and the foot from the first verb on ({@link #addToFoot}). */
    private LinearLayout into;
    /**
     * KHANDAQ (task 38): the sheet goes with its screen. A screen made again (turned where it does not take the turn
     * itself, or at another font size, theme or language) left its sheet up: no one dismissed it, Android logged
     * WindowLeaked, and the dialog said isShowing() for good, so UpdateFlow took the update window for open and Check
     * for updates showed nothing until the app started again.
     */
    private final ClosesWithScreen closeWithScreen;
    /** A sheet with fields ({@link #withKeyboard}): it takes the keyboard down as it closes. */
    private boolean fields;
    /** A verb in the danger colour, which cannot be taken back: the focus starts on Cancel (X-8). */
    private boolean danger;
    /** The kit's question card ({@link #card}): its words stand centred under the hero and the question. */
    private final boolean centred;
    @Nullable
    private TextView cancelButton;

    /** The sheet over {@code context}'s activity, not shown yet; null when the activity is gone. */
    @Nullable
    static AirSheet create(final Context context, final CharSequence title, @Nullable final CharSequence words)
    {
        final Activity activity = activityOf(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed())
        {
            return null;
        }
        return new AirSheet(activity, null, title, words);
    }

    /**
     * KHANDAQ (redesign v2): the kit's question card from below, not shown yet: {@code hero} (a line with the action's
     * disc or the person's photo, AirScreenKit.heroDisc) centred over the question in display and its consequence,
     * centred; its verb comes filled ({@link #fillVerbThen}) and Cancel as a link ({@link #cancelLink}). Null when
     * the activity is gone.
     */
    @Nullable
    static AirSheet card(final Context context, final View hero, final CharSequence title,
                         @Nullable final CharSequence words)
    {
        final Activity activity = activityOf(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed())
        {
            return null;
        }
        return new AirSheet(activity, hero, title, words);
    }

    private AirSheet(final Activity activity, @Nullable final View hero, final CharSequence title,
                     @Nullable final CharSequence words)
    {
        centred = hero != null;
        dialog = new BottomSheetDialog(activity, R.style.ThemeOverlay_KQ_Air_Sheet)
        {
            @Override
            public void dismiss()
            {
                // Every way out ends here: the verb, Cancel, Back, a tap outside, a swipe down.
                if (fields)
                {
                    keyboardDown();
                }
                super.dismiss();
            }

            @Override
            public boolean onKeyUp(final int keyCode, @NonNull final KeyEvent event)
            {
                return escapeIsBack(this, keyCode, event) || super.onKeyUp(keyCode, event);
            }

            @Override
            protected void onStart()
            {
                super.onStart();
                closeWithScreen.follow(true);
            }

            @Override
            protected void onStop()
            {
                closeWithScreen.follow(false);
                super.onStop();
            }
        };
        closeWithScreen = new ClosesWithScreen(dialog, activity);
        // KHANDAQ (task 18, A12b): Block screenshots covers the sheet as the screen under it.
        ScreenshotGuard.mark(dialog);
        context = dialog.getContext();
        final Resources res = context.getResources();

        frame = new Frame(context);
        frame.setBackgroundResource(R.drawable.air_bg_sheet);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        frame.column.setPaddingRelative(side, res.getDimensionPixelSize(R.dimen.kq_space_8), side,
                                        res.getDimensionPixelSize(R.dimen.kq_space_24));
        into = frame.top;

        final View grip = new View(context);
        grip.setBackgroundResource(R.drawable.air_bg_grip);
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams gripParams = new LinearLayout.LayoutParams(
                res.getDimensionPixelSize(R.dimen.kq_size_grip_width), res.getDimensionPixelSize(R.dimen.kq_size_grip_height));
        gripParams.gravity = Gravity.CENTER_HORIZONTAL;
        gripParams.bottomMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);
        // The grip stands over the body, out of its scroll.
        frame.column.addView(grip, 0, gripParams);

        final TextView titleView;
        if (hero == null)
        {
            titleView = AirScreenKit.text(context, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
            titleView.setText(title);
            ViewCompat.setAccessibilityHeading(titleView, true);
        }
        else
        {
            final LinearLayout.LayoutParams heroParams = AirScreenKit.matchWidth();
            heroParams.bottomMargin = res.getDimensionPixelSize(R.dimen.kq_space_16);
            into.addView(hero, heroParams);
            // Display, centred, a heading: AirScreenKit.pageTitle in the sheet's own context.
            titleView = AirScreenKit.pageTitle(context, title);
        }
        into.addView(titleView, AirScreenKit.matchWidth());

        if (words != null && words.length() > 0)
        {
            words(words);
        }
        dialog.setContentView(frame);
    }

    /**
     * What came of an operation that has no line of its own on the screen it returns to: its title and
     * words from below, with OK. False when there is no activity to show it on.
     */
    static boolean tell(final Context context, final CharSequence title, final CharSequence words)
    {
        return tell(context, title, words, null);
    }

    /**
     * {@link #tell}, and {@code closed} run once the sheet is gone ({@link #closesThen}). KHANDAQ (GRP-16,
     * docs/DESIGN-forward-multi.md section 6): a share stands under the sheet of what it came to until it is closed.
     * False, and {@code closed} not run, when there is no activity to show it on.
     */
    static boolean tell(final Context context, final CharSequence title, final CharSequence words,
                        @Nullable final Runnable closed)
    {
        final AirSheet sheet = create(context, title, words);
        if (sheet == null)
        {
            return false;
        }
        closesThen(sheet.dialog, closed);
        sheet.verb(sheet.context.getString(R.string.error_ok_button), false, v -> sheet.dismiss());
        return sheet.show();
    }

    /**
     * {@code closed} run once {@code dialog} is gone, and only once, whichever way it went: its verb, Back, a tap
     * outside, a swipe down, the screen under it gone; each of them ends in its dismiss, and a second dismiss, or one
     * of a dialog never shown, runs nothing. Main thread.
     */
    static void closesThen(final Dialog dialog, @Nullable final Runnable closed)
    {
        final AirMenuBlur.Once once = new AirMenuBlur.Once(closed);
        dialog.setOnDismissListener(d -> once.run());
    }

    /**
     * E21: the outcome of an operation stands under the row or button that started it ({@code anchor}),
     * a failure in the danger colour; where there is no such row (another screen started it), it is said
     * from below instead ({@link #tell}). Main thread only.
     */
    static void sayUnderOrTell(@Nullable final View anchor, final Context context, final CharSequence title,
                               final CharSequence words, final boolean failed)
    {
        // KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): an outcome that comes under a lock waits for it to go, within
        // ten minutes, and stands then where it would have stood: the words under the row are said as they show, also
        // on a screen a page of a lock is coming over.
        ToastGate.later(context, words, ToastGate.Keep.UNTIL_UNLOCK,
                        () -> sayUnderOrTellNow(anchor, context, title, words, failed));
    }

    private static void sayUnderOrTellNow(@Nullable final View anchor, final Context context,
                                          final CharSequence title, final CharSequence words, final boolean failed)
    {
        if (anchor != null && anchor.isAttachedToWindow() && AirUi.sayUnder(anchor, words, failed))
        {
            return;
        }
        if (!tell(context, title, words))
        {
            // The screen went while the work ran: the outcome still reaches the person, once a lock that came
            // meanwhile goes (SEC-01, docs/DESIGN-spaces.md 7.1).
            ToastGate.show(context.getApplicationContext(), words, Toast.LENGTH_LONG, ToastGate.Keep.UNTIL_UNLOCK);
        }
    }

    /** Words in the second ink, under what stands above them. */
    TextView words(final CharSequence text)
    {
        final TextView view = AirScreenKit.text(context, R.style.TextAppearance_KQ_Body, R.color.kq_ink_2);
        view.setText(text);
        if (centred)
        {
            view.setGravity(Gravity.CENTER_HORIZONTAL);
            view.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        }
        return add(view, R.dimen.kq_space_8);
    }

    /**
     * Any view in the width of the sheet, such as a field or the note under it: in the body, which scrolls, or in the
     * foot once a verb is on the sheet ({@link Frame}).
     */
    <V extends View> V add(final V view, @DimenRes final int topMargin)
    {
        final LinearLayout.LayoutParams params = AirScreenKit.matchWidth();
        params.topMargin = context.getResources().getDimensionPixelSize(topMargin);
        into.addView(view, params);
        return view;
    }

    /**
     * KHANDAQ (the owner, 27.12.2026): {@code row}, a view of the body, stays whole in sight while a field of the body
     * has the focus, as the keyboard comes up and as the focus goes from field to field ({@link Body#keepInSight}).
     * In Encrypted backup, with the keyboard up, Include files showed only its top edge under the password.
     */
    AirSheet keepInSight(final View row)
    {
        frame.keepInSight(row);
        return this;
    }

    /**
     * A view in the foot, which stays in sight under the body ({@link Frame}): every verb's button, the first of them
     * starting the foot. Whatever comes after it stays with the verbs, in the order it came.
     */
    <V extends View> V addToFoot(final V view, @DimenRes final int topMargin)
    {
        into = frame.foot;
        return add(view, topMargin);
    }

    /**
     * The verb on its button: the ink button, or the danger colour for what cannot be taken back. The
     * listener decides when the sheet closes ({@link #dismissThen}), so a refusal can stay on it.
     */
    TextView verb(final CharSequence label, final boolean danger, final View.OnClickListener onClick)
    {
        final TextView button = AirScreenKit.button(context, label, !danger);
        if (danger)
        {
            this.danger = true;
            // A verb that waits for something typed reads as waiting, not as red on grey.
            button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                                                   new int[]{AirUi.color(context, R.color.kq_ink_3),
                                                             AirUi.color(context, R.color.kq_danger)}));
        }
        button.setOnClickListener(onClick);
        return addToFoot(button, R.dimen.kq_space_24);
    }

    /** The verb that closes the sheet first and then acts, so whatever it opens comes in over the screen. */
    TextView verbThen(final CharSequence label, final boolean danger, final Runnable action)
    {
        return verb(label, danger, v -> dismissThen(action));
    }

    /**
     * KHANDAQ (redesign v2): the verb of the kit's question card, filled with its glyph before its words: the danger
     * fill for what cannot be taken back (the focus then starts on Cancel, X-8), else the action colour. It closes
     * the sheet first, then acts.
     */
    TextView fillVerbThen(final CharSequence label, @DrawableRes final int glyph, final boolean harm,
                          final Runnable action)
    {
        return fillVerb(label, glyph, harm, v -> dismissThen(action));
    }

    /**
     * The filled verb of {@link #fillVerbThen} whose listener decides when the sheet closes, as {@link #verb}: Erase
     * everything, which acts only after a hold.
     */
    TextView fillVerb(final CharSequence label, @DrawableRes final int glyph, final boolean harm,
                      final View.OnClickListener onClick)
    {
        final TextView button = harm ? AirScreenKit.dangerButton(context, label, glyph)
                                     : AirScreenKit.accentButton(context, label, glyph);
        if (harm)
        {
            danger = true;
        }
        button.setOnClickListener(onClick);
        return addToFoot(button, R.dimen.kq_space_24);
    }

    /** Cancel of the kit's question card: the quiet link under the verb, apart from it. */
    TextView cancelLink()
    {
        final TextView cancel = AirScreenKit.linkButton(context, context.getString(R.string.cancel), 0);
        cancel.setOnClickListener(v -> dismiss());
        cancelButton = cancel;
        return addToFoot(cancel, R.dimen.kq_space_12);
    }

    /** A second way on, under the verb, in the plain button. */
    TextView otherVerb(final CharSequence label, final Runnable action)
    {
        final TextView button = AirScreenKit.button(context, label, false);
        button.setOnClickListener(v -> dismissThen(action));
        return addToFoot(button, R.dimen.kq_space_12);
    }

    /** Cancel, apart from the verb so a hurried thumb does not take the one for the other. */
    TextView cancel(@Nullable final Runnable onCancel)
    {
        final TextView cancel = AirScreenKit.button(context, context.getString(R.string.cancel), false);
        TextViewCompat.setTextAppearance(cancel, R.style.TextAppearance_KQ_Label);
        cancel.setTextColor(AirUi.color(context, R.color.kq_ink_2));
        cancel.setBackgroundResource(R.drawable.air_bg_icon_button);
        cancel.setOnClickListener(v -> {
            if (onCancel == null)
            {
                dismiss();
            }
            else
            {
                dismissThen(onCancel);
            }
        });
        cancelButton = cancel;
        return addToFoot(cancel, R.dimen.kq_space_12);
    }

    /** Closes the sheet and runs {@code after} once it is gone. */
    void dismissThen(@Nullable final Runnable after)
    {
        dialog.setOnDismissListener(after == null ? null : d -> after.run());
        dismiss();
    }

    void dismiss()
    {
        try
        {
            if (dialog.isShowing())
            {
                dialog.dismiss();
            }
        }
        catch (Exception ignored)
        {
            // The activity went while the work behind the sheet ran.
        }
    }

    /** For a sheet that waits on work: Back, a tap outside and a swipe down leave it where it is. */
    AirSheet holdOpen()
    {
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        dialog.getBehavior().setDraggable(false);
        return this;
    }

    /**
     * A sheet with fields opens at its full height and stays above the keyboard, and takes the keyboard
     * down as it closes ({@link #keyboardDown}).
     */
    AirSheet withKeyboard()
    {
        fields = true;
        final BottomSheetBehavior<?> behavior = dialog.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        final Window window = dialog.getWindow();
        if (window != null)
        {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return this;
    }

    /**
     * The keyboard down while the sheet still has its window. The screen under the sheet keeps a keyboard
     * it did not ask for otherwise, as with AirChatPanel's dialogs with a field: a group's read-only bar,
     * where "Write to a moderator" opens a private message, has no field to type in.
     */
    private void keyboardDown()
    {
        final Window window = dialog.getWindow();
        final View decor = window == null ? null : window.peekDecorView();
        final InputMethodManager keyboard = context.getSystemService(InputMethodManager.class);
        if (decor != null && keyboard != null)
        {
            keyboard.hideSoftInputFromWindow(decor.getWindowToken(), 0);
        }
    }

    /**
     * KHANDAQ (task 38): Esc of a hardware keyboard closes a sheet as Back does, one Back for one Esc. The app takes
     * the system's Back itself (android:enableOnBackInvokedCallback), and from Android 13 on a dialog then leaves Esc
     * alone: Dialog.onKeyUp hands Esc on to onBackPressed only below 13, and from 13 on only the Back key goes back.
     * A tracked Esc is answered here on every version and not handed on to Dialog.onKeyUp, so below 13 it does not go
     * back twice. A sheet held open ({@link #holdOpen}) stays, as with Back. AttachSheet's dialog takes it too.
     */
    static boolean escapeIsBack(final ComponentDialog dialog, final int keyCode, final KeyEvent event)
    {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE || !event.isTracking() || event.isCanceled())
        {
            return false;
        }
        dialog.getOnBackPressedDispatcher().onBackPressed();
        return true;
    }

    /**
     * KHANDAQ (task 38): a dialog goes with the screen it stands over. Its dialog follows the screen's lifecycle while
     * it is up, from the dialog's onStart to its onStop, and the screen's ON_DESTROY dismisses it: a screen made again
     * left it up, and Android logged WindowLeaked. AirSheet's dialog and AttachSheet's.
     */
    static final class ClosesWithScreen implements LifecycleEventObserver
    {
        private final Dialog dialog;
        @Nullable
        private final Lifecycle lifecycle;

        ClosesWithScreen(final Dialog dialog, @Nullable final Activity screen)
        {
            this.dialog = dialog;
            lifecycle = (screen instanceof LifecycleOwner) ? ((LifecycleOwner) screen).getLifecycle() : null;
        }

        /** From the dialog's onStart (true) to its onStop (false). */
        void follow(final boolean follow)
        {
            if (lifecycle == null)
            {
                return;
            }
            if (follow)
            {
                lifecycle.addObserver(this);
            }
            else
            {
                lifecycle.removeObserver(this);
            }
        }

        @Override
        public void onStateChanged(@NonNull final LifecycleOwner source, @NonNull final Lifecycle.Event event)
        {
            if (event != Lifecycle.Event.ON_DESTROY)
            {
                return;
            }
            try
            {
                if (dialog.isShowing())
                {
                    dialog.dismiss();
                }
            }
            catch (Exception ignored)
            {
                // Its window went with the screen already.
            }
        }
    }

    /**
     * KHANDAQ (inbox #7, 27.11): a sheet opens whole. A BottomSheetDialog opens at its automatic peek height, the
     * screen's height less nine sixteenths of its width: most of a phone held upright, but on a tablet or a phone on
     * its side little more than the title (160 px of a 2560x1600 tablet in landscape), with the rows and the verbs
     * below the screen until the sheet was dragged up. Without the collapsed state a drag down still closes it.
     */
    static void openWhole(final BottomSheetDialog sheet)
    {
        final BottomSheetBehavior<FrameLayout> behavior = sheet.getBehavior();
        behavior.setSkipCollapsed(true);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    /**
     * Shows the sheet whole ({@link #openWhole}); false when its activity went in the meantime. With a verb that cannot
     * be taken back the focus starts on Cancel (X-8, {@link AirUi#startOnCancel}); a sheet with a field keeps it for
     * typing.
     */
    boolean show()
    {
        openWhole(dialog);
        final Window window = dialog.getWindow();
        if (window != null)
        {
            // The sheet's own window: its navigation bar continues the sheet instead of a black band.
            window.setNavigationBarColor(AirUi.color(context, R.color.kq_raised));
            WindowCompat.getInsetsController(window, window.getDecorView())
                        .setAppearanceLightNavigationBars(!HelperGeneric.is_nightmode_active(context));
        }
        try
        {
            dialog.show();
            if (danger && !fields)
            {
                AirUi.startOnCancel(cancelButton);
            }
            return true;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** A still bar of how much of a long piece of work is done: no endless motion, it moves with the work. */
    static final class Progress extends FrameLayout
    {
        private final View fill;

        Progress(final Context context)
        {
            super(context);
            final Resources res = context.getResources();
            final float radius = res.getDimension(R.dimen.kq_size_bar) / 2f;
            final GradientDrawable track = new GradientDrawable();
            track.setColor(AirUi.color(context, R.color.kq_sunken));
            track.setCornerRadius(radius);
            setBackground(track);
            fill = new View(context);
            final GradientDrawable done = new GradientDrawable();
            done.setColor(AirUi.color(context, R.color.kq_ink));
            done.setCornerRadius(radius);
            fill.setBackground(done);
            addView(fill, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, res.getDimensionPixelSize(R.dimen.kq_size_bar)));
            setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_bar));
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            set(0);
        }

        /** {@code percent} of the work done, 0 to 100. */
        void set(final int percent)
        {
            final float part = Math.max(0, Math.min(100, percent)) / 100f;
            fill.setPivotX(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() : 0f);
            fill.setScaleX(part);
            if (getWidth() == 0)
            {
                // The pivot needs the width, which comes with the first layout.
                post(() -> {
                    fill.setPivotX(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() : 0f);
                    fill.setScaleX(part);
                });
            }
        }
    }

    /**
     * KHANDAQ (task 38): the sheet's own scroll. A sheet was one column with nothing to scroll it: taller than its
     * window (a large font, a phone on its side, the keyboard up), its verbs stood below the screen, out of reach. At
     * font 2.0 the update window showed its title and the start of its notes, Update and Later were gone; on a phone
     * on its side they were gone at 1.0 already. The column is now the grip, the body (everything up to the first
     * verb, in a scroll of its own) and the foot (the first verb and all after it), in one of three ways:
     * <ul>
     * <li>the column fits: as it was;</li>
     * <li>it does not: the foot stays whole at the bottom, and the body above it takes the rest and scrolls;</li>
     * <li>the foot alone takes more than half the room (four verbs at 2.0 on a phone on its side): the whole column
     * scrolls in the frame, so that no verb is out of reach.</li>
     * </ul>
     * BottomSheetBehavior follows one scroll, the first view with nested scrolling on (findScrollingChild). In the
     * first two ways that is the body: the frame lets its drags and its nested scroll by, so the body scrolls under the
     * finger, and a drag down on it takes the sheet down only from the body's top. In the third it is the frame.
     */
    static final class Frame extends NestedScrollView
    {
        /** The grip, the body and the foot, in this order. */
        final LinearLayout column;
        /** Everything up to the first verb, in a scroll of its own. */
        final NestedScrollView body;
        /** What the body scrolls. */
        final LinearLayout top;
        /** The first verb and everything after it. */
        final LinearLayout foot;
        /** The third way: the whole column scrolls in the frame. */
        private boolean folded;

        Frame(final Context context)
        {
            super(context);
            setFocusable(false);
            setNestedScrollingEnabled(false);
            column = new LinearLayout(context);
            column.setOrientation(LinearLayout.VERTICAL);
            body = new Body(context);
            // A keyboard stops on the body only while it has more to show (onLayout).
            body.setFocusable(false);
            top = new LinearLayout(context);
            top.setOrientation(LinearLayout.VERTICAL);
            body.addView(top, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
            foot = new LinearLayout(context);
            foot.setOrientation(LinearLayout.VERTICAL);
            // The body keeps its own height while the column fits, and gives up what the column lacks when it does not.
            column.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            column.addView(foot, AirScreenKit.matchWidth());
            addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        /** The third way ({@link Frame}): the whole column scrolls in the frame. */
        boolean folded()
        {
            return folded;
        }

        /** {@link Body#keepInSight}: a view of the body stays whole in sight while a field of it has the focus. */
        void keepInSight(final View view)
        {
            ((Body) body).keepInSight(view);
        }

        /** The column in the room the sheet gives it, in one of the three ways ({@link Frame}). */
        @Override
        protected void measureChildWithMargins(final View child, final int parentWidthMeasureSpec, final int widthUsed,
                                               final int parentHeightMeasureSpec, final int heightUsed)
        {
            final MarginLayoutParams params = (MarginLayoutParams) child.getLayoutParams();
            final int width = getChildMeasureSpec(parentWidthMeasureSpec, getPaddingLeft() + getPaddingRight()
                                                  + params.leftMargin + params.rightMargin + widthUsed, params.width);
            final int whole = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            if (MeasureSpec.getMode(parentHeightMeasureSpec) == MeasureSpec.UNSPECIFIED)
            {
                child.measure(width, whole);
                fold(false);
                return;
            }
            final int room = Math.max(0, MeasureSpec.getSize(parentHeightMeasureSpec) - getPaddingTop()
                                         - getPaddingBottom() - params.topMargin - params.bottomMargin - heightUsed);
            child.measure(width, MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST));
            final boolean fold = 2 * (foot.getMeasuredHeight() + column.getPaddingBottom()) > room;
            if (fold)
            {
                child.measure(width, whole);
            }
            fold(fold);
        }

        private void fold(final boolean fold)
        {
            if (folded != fold)
            {
                folded = fold;
                setNestedScrollingEnabled(fold);
            }
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            super.onLayout(changed, l, t, r, b);
            // A keyboard reaches words that scroll: Tab stops on the body only while it has more to show, and there
            // its arrows scroll it. A scroll view stops Tab on itself only when nothing in it takes the keyboard, so
            // the body comes before what does (More at khandaq.org of the update window).
            final boolean scrolls = !folded && (body.canScrollVertically(1) || body.canScrollVertically(-1));
            if (body.isFocusable() != scrolls)
            {
                body.setFocusable(scrolls);
                body.setDescendantFocusability(scrolls ? FOCUS_BEFORE_DESCENDANTS : FOCUS_AFTER_DESCENDANTS);
            }
        }

        @Override
        public boolean onInterceptTouchEvent(final MotionEvent event)
        {
            // Unfolded the frame has nothing to scroll: a drag is the body's, or the sheet's.
            return folded && super.onInterceptTouchEvent(event);
        }

        @SuppressLint("ClickableViewAccessibility") // No button: unfolded the frame takes no touch at all.
        @Override
        public boolean onTouchEvent(final MotionEvent event)
        {
            return folded && super.onTouchEvent(event);
        }

        @Override
        public boolean onStartNestedScroll(@NonNull final View child, @NonNull final View target, final int axes,
                                           final int type)
        {
            // Unfolded the body's scroll goes past the frame, to the behavior, which follows the body.
            return folded && super.onStartNestedScroll(child, target, axes, type);
        }
    }

    /**
     * The body's scroll, with a list of the sheet's own in it (the chats of Forward, a member's choices, who reacted).
     * The list's scroll goes through the body, and BottomSheetBehavior takes of a drag down whatever the body cannot
     * scroll back (onNestedPreScroll): the sheet would go down with the list still scrolled. A drag down scrolls the
     * list back first, then the body, and only then takes the sheet down.
     */
    static final class Body extends NestedScrollView
    {
        /** What stays whole in sight while a field of the body has the focus ({@link #keepInSight}); null for none. */
        @Nullable
        private View inSight;
        /** The height or the focus changed while a layout was due: the scroll that keeps it waits for that layout. */
        private boolean keepAfterLayout;

        Body(final Context context)
        {
            super(context);
        }

        /**
         * {@code view}, of this body, stays whole in sight while a field of the body has the focus: as the keyboard
         * comes up (the window resized, the body shorter) and as the focus goes from field to field, the body scrolls
         * down as little as shows it whole, never past the top of the field that has the focus, as the sheet holds it
         * ({@link AirSheet#add}), and never up. Where the two cannot show together the field comes first. Without a
         * field that has the focus nothing moves, and what a finger scrolls stays. Folded ({@link Frame}), the body
         * scrolls with the frame, which keeps the field in sight as before.
         */
        void keepInSight(final View view)
        {
            inSight = view;
            // The keyboard's resize scrolls to the field (NestedScrollView.onSizeChanged) and this scroll follows it:
            // both land at once, as an animated one of either would undo the other.
            setSmoothScrollingEnabled(false);
            keepAfterLayout = true;
            requestLayout();
        }

        @Override
        public void requestChildFocus(final View child, final View focused)
        {
            super.requestChildFocus(child, focused);
            if (inSight != null)
            {
                if (isLayoutRequested())
                {
                    keepAfterLayout = true;
                }
                else
                {
                    keep();
                }
            }
        }

        @Override
        protected void onSizeChanged(final int w, final int h, final int oldw, final int oldh)
        {
            super.onSizeChanged(w, h, oldw, oldh);
            if (inSight != null && h != oldh)
            {
                keepAfterLayout = true;
            }
        }

        @Override
        protected void onLayout(final boolean changed, final int l, final int t, final int r, final int b)
        {
            super.onLayout(changed, l, t, r, b);
            if (keepAfterLayout)
            {
                keepAfterLayout = false;
                keep();
            }
        }

        /** The scroll of {@link #keepInSight}, in the body's own scroll (the body has no padding of its own). */
        private void keep()
        {
            final View focused = findFocus();
            if (inSight == null || focused == null || getChildCount() == 0)
            {
                return;
            }
            final View content = getChildAt(0);
            final View field = heldBy(content, focused);
            if (field == null)
            {
                return;
            }
            final int now = getScrollY();
            final int rowEnd = offset(content, inSight) + inSight.getHeight();
            final int want = Math.max(now, Math.min(rowEnd - getHeight(), offset(content, field)));
            if (want > now)
            {
                // NestedScrollView keeps a scroll within the end of what it scrolls.
                scrollTo(getScrollX(), want);
            }
        }

        /** The view of {@code content} that holds {@code focused}, as the sheet added it; null when none does. */
        @Nullable
        private static View heldBy(final View content, final View focused)
        {
            View at = focused;
            while (at.getParent() instanceof View && at.getParent() != content)
            {
                at = (View) at.getParent();
            }
            return at.getParent() == content ? at : null;
        }

        /** Where {@code view} begins in the scroll of the body that holds {@code content}. */
        private static int offset(final View content, final View view)
        {
            int y = 0;
            View at = view;
            while (at != content && at.getParent() instanceof View)
            {
                y += at.getTop();
                at = (View) at.getParent();
            }
            return y + content.getTop();
        }

        @Override
        public void onNestedPreScroll(@NonNull final View target, final int dx, final int dy,
                                      @NonNull final int[] consumed, final int type)
        {
            if (dy < 0 && target.canScrollVertically(-1))
            {
                return;
            }
            super.onNestedPreScroll(target, dx, dy, consumed, type);
        }
    }

    @Nullable
    static Activity activityOf(Context context)
    {
        while (context instanceof ContextWrapper)
        {
            if (context instanceof Activity)
            {
                return (Activity) context;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
