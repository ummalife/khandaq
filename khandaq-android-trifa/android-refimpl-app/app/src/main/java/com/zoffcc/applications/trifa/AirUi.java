package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewPropertyAnimator;
import android.view.Window;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentDialog;
import androidx.annotation.ColorInt;
import androidx.annotation.IntegerRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign): the small rules every part of the Air screen shares, so a row, a pill and the
 * "you" block say the same thing the same way. Mirrors AirUi on iOS.
 */
final class AirUi
{
    /** Counts above this read "99+". */
    static final int COUNT_CAP = 99;

    private static final int[] TONES = {
            R.color.kq_tone_1, R.color.kq_tone_2, R.color.kq_tone_3,
            R.color.kq_tone_4, R.color.kq_tone_5, R.color.kq_tone_6,
    };

    private AirUi()
    {
    }

    /** A colour of the tokens in the palette in force (KqPalette); any other colour resource as it is. */
    @ColorInt
    static int color(final Context context, final int colorRes)
    {
        return KqPalette.color(context, colorRes);
    }

    /** The initials colour of a person or group tile, from its stable tone index. */
    @ColorInt
    static int toneColor(final Context context, final int tone)
    {
        return color(context, TONES[AirModel.Tone.wrap(tone)]);
    }

    /**
     * KHANDAQ (0.2.60): "You" over our own entries, in tone-5 as on the desktop and iOS. In ink-2, bold over the
     * text, it read as a line of the message.
     */
    @ColorInt
    static int youColor(final Context context)
    {
        return color(context, R.color.kq_tone_5);
    }

    /**
     * KHANDAQ (09.12.2026): the colour of the active controls of a photo crop (uCrop's Options, both crops). uCrop puts
     * the one colour on its dark tab bar (the selected tab's icon, on #20242F) and on its white rows (the selected
     * ratio, the wheels' middle line and their numbers, on #FFFFFF), and neither ground follows the app's theme. So it is
     * the dark side of the token switch-on, whatever the theme and the palette: the action colour of the redesign v2
     * (16.12.2026) at the lightness where a white knob keeps 4.5:1 and a dark ground 3:1, 3.18:1 on the bar and 4.86:1 on
     * white. The light side of live held it before (3.11:1 and 4.98:1); its green of the kit is 2.66:1 on the bar.
     * CropBarInkTest holds it.
     */
    @ColorInt
    static int cropActiveControls(final Context context)
    {
        final Configuration dark = new Configuration(context.getResources().getConfiguration());
        dark.uiMode = (dark.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
        return ContextCompat.getColor(context.createConfigurationContext(dark), R.color.kq_switch_on);
    }

    /** The system "remove animations" setting (developer options or accessibility). */
    static boolean reducedMotion()
    {
        return !ValueAnimator.areAnimatorsEnabled();
    }

    /** A token duration, capped for reduced motion so state still changes visibly but briefly. */
    static long duration(final Context context, @IntegerRes final int res)
    {
        final int value = context.getResources().getInteger(res);
        if (reducedMotion())
        {
            return Math.min(value, context.getResources().getInteger(R.integer.kq_dur_reduced_max));
        }
        return value;
    }

    /**
     * E21: the words of a refusal or a failure on the line they stand on: a failure in the danger
     * colour, a rule in the second ink. They fade in with a 4 dp rise, at once with reduced motion, and
     * are spoken: by the line, once it shows them (docs/SPOKEN.md section 4).
     */
    static void sayOnLine(final TextView line, final CharSequence text, final boolean failed)
    {
        sayOnLine(line, text, failed, null);
    }

    /**
     * {@link #sayOnLine} for a failure with a code for support (AirErrorCode, stage 5): the words end in
     * Details, and the line opens the code with Copy. A rule has no code; one given with it is ignored.
     */
    static void sayOnLine(final TextView line, final CharSequence text, final boolean failed,
                          @Nullable final String code)
    {
        final Context context = line.getContext();
        final String details = failed ? code : null;
        final CharSequence words = AirErrorDetails.words(context, text, details);
        // Accessibility A (docs/SPOKEN.md sections 4 and 6): nothing of the line is told on its way into sight, its
        // Details either: it says the words once it shows them.
        final SpokenOnce spoken = heldForWords(line, details);
        line.setText(words);
        line.setTextColor(color(context, failed ? R.color.kq_danger : R.color.kq_ink_2));
        line.setVisibility(View.VISIBLE);
        line.animate().cancel();
        if (reducedMotion())
        {
            line.setAlpha(1f);
            line.setTranslationY(0f);
            if (spoken != null)
            {
                spoken.say(words);
            }
        }
        else
        {
            line.setAlpha(0f);
            line.setTranslationY(4f * context.getResources().getDisplayMetrics().density);
            final ViewPropertyAnimator fade = line.animate().alpha(1f).translationY(0f)
                    .setDuration(duration(context, R.integer.kq_dur_state));
            if (spoken != null)
            {
                // Only at the fade's end: a fade cut short by other words or by the line's end says nothing.
                fade.withEndAction(() -> spoken.say(words));
            }
            fade.start();
        }
        if (spoken == null)
        {
            // Kept (section 6): a line a screen reader does not reach, which its row reads (the composer's with
            // Details, AirComposerNotice), and a plain line that opens a code for support, a button, which a live
            // region would read with its role. It waits for a lock to go, as what a screen says by itself (SEC-01),
            // but on a lock's own page.
            ToastGate.say(line, text);
        }
    }

    /**
     * Whether a line of {@link #sayOnLine} says its words itself, through {@link SpokenOnce}: one a screen reader
     * reaches, but a plain line that opens a code for support (AirErrorDetails). A field note (AirStepKit.fieldNote) is
     * a live region of its own, which reads its role anyway: it says them itself, with Details or without.
     */
    private static boolean saysItself(final TextView line, @Nullable final String details)
    {
        return line.isImportantForAccessibility()
               && ((details == null) || details.isEmpty()
                   || (line.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE));
    }

    /**
     * The line made ready for new words of {@link #sayOnLine}: the words before end, said or not, and their Details
     * with them; these get theirs, if any. A line that says its words itself (SpokenOnce) holds back its changes from
     * before that Details goes until it says them: a click taken off or put on is a change, which a live region of its
     * own (a field note) tells at once. Its SpokenOnce, the line's accessibility delegate from then on, is made the
     * first time once that Details has gone, which puts back the delegate the line had before it.
     *
     * @return how the line says the words, held; null for a line whose words are announced
     */
    @Nullable
    static SpokenOnce heldForWords(final TextView line, @Nullable final String details)
    {
        endSaying(line);
        if (!saysItself(line, details))
        {
            AirErrorDetails.attach(line, null);
            AirErrorDetails.attach(line, details);
            return null;
        }
        final SpokenOnce spoken = held(line);
        AirErrorDetails.attach(line, details);
        return spoken;
    }

    /**
     * {@code line}, out of a screen reader's reach, comes into it for words it says itself (the composer's line,
     * AirComposerNotice, APP-13 a14): held first, as {@link #heldForWords} holds a line, so that the change of its
     * reach is held back with the rest of its way into sight. Told, that change goes out at once when nothing was told
     * for 100 ms, with the line as its source, and a screen reader reads it a moment later from the line as it is
     * then: with animations off, a live region that describes the words already, and they are heard a second time.
     */
    static void comesInReach(final TextView line)
    {
        held(line);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** The line's SpokenOnce, holding, and its Details gone; made the first time once they have gone. */
    private static SpokenOnce held(final TextView line)
    {
        final Object tag = line.getTag(R.id.air_line_spoken);
        final SpokenOnce spoken;
        if (tag instanceof SpokenOnce)
        {
            spoken = (SpokenOnce) tag;
            spoken.hold();
            AirErrorDetails.attach(line, null);
        }
        else
        {
            AirErrorDetails.attach(line, null);
            spoken = new SpokenOnce(line);
            line.setTag(R.id.air_line_spoken, spoken);
            spoken.hold();
        }
        return spoken;
    }

    /**
     * The end of the words the line is saying, or waits to say, if any: before other words or none take their place
     * (AirStepKit.showHint).
     */
    static void endSaying(final TextView line)
    {
        final Object tag = line.getTag(R.id.air_line_spoken);
        if (tag instanceof SpokenOnce)
        {
            ((SpokenOnce) tag).end();
        }
    }

    /** Takes such words away: the line goes, with nothing left halfway through its fade. */
    static void endLine(final TextView line)
    {
        endSaying(line);
        AirErrorDetails.attach(line, null);
        line.animate().cancel();
        line.setAlpha(1f);
        line.setTranslationY(0f);
        line.setVisibility(View.GONE);
    }

    /**
     * E21 on a screen that has no line of its own for it: the words stand on a caption line right under
     * {@code anchor} (a field, a button or their row), inserted once into the nearest vertical column
     * around it and found there again, then said as {@link #sayOnLine} says them. False when no such
     * column holds the anchor, so the caller can say it another way.
     */
    static boolean sayUnder(@Nullable final View anchor, final CharSequence text, final boolean failed)
    {
        return sayUnder(anchor, text, failed, null);
    }

    /** {@link #sayUnder} for a failure with a code for support: Details after the words opens it. */
    static boolean sayUnder(@Nullable final View anchor, final CharSequence text, final boolean failed,
                            @Nullable final String code)
    {
        final TextView line = lineUnder(anchor, true);
        if (line == null)
        {
            return false;
        }
        sayOnLine(line, text, failed, code);
        return true;
    }

    /**
     * KHANDAQ (APP-15 level 6): the words under {@code anchor} as {@link #sayUnder} shows them, on the same line, and
     * not said: a screen drawn again in place shows a failure as it stands, and says it only after the tap that
     * brought it (the card of a link). False when no column holds the anchor.
     */
    static boolean showUnder(@Nullable final View anchor, final CharSequence text, final boolean failed)
    {
        final TextView line = lineUnder(anchor, true);
        if (line == null)
        {
            return false;
        }
        line.setText(text);
        line.setTextColor(color(line.getContext(), failed ? R.color.kq_danger : R.color.kq_ink_2));
        line.setVisibility(View.VISIBLE);
        return true;
    }

    /** Takes the words under {@code anchor} away, when there are any: the field changed, or it went through. */
    static void endUnder(@Nullable final View anchor)
    {
        final TextView line = lineUnder(anchor, false);
        if (line != null && line.getVisibility() != View.GONE)
        {
            endLine(line);
        }
    }

    @Nullable
    private static TextView lineUnder(@Nullable final View anchor, final boolean create)
    {
        if (anchor == null)
        {
            return null;
        }
        View child = anchor;
        ViewParent parent = anchor.getParent();
        // A field and its button in one row: the words go under the whole row, in the column holding it.
        while (parent instanceof ViewGroup)
        {
            if (parent instanceof LinearLayout && ((LinearLayout) parent).getOrientation() == LinearLayout.VERTICAL)
            {
                final LinearLayout column = (LinearLayout) parent;
                final int index = column.indexOfChild(child);
                final View next = column.getChildAt(index + 1);
                if (next instanceof TextView && Boolean.TRUE.equals(next.getTag(R.id.air_note_under)))
                {
                    return (TextView) next;
                }
                if (!create)
                {
                    return null;
                }
                final Context context = anchor.getContext();
                final TextView line = AirScreenKit.note(context, "");
                line.setTag(R.id.air_note_under, Boolean.TRUE);
                line.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                line.setVisibility(View.GONE);
                final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.topMargin = context.getResources().getDimensionPixelSize(R.dimen.kq_space_4);
                // Lined up with what it stands under.
                final ViewGroup.LayoutParams above = child.getLayoutParams();
                if (above instanceof ViewGroup.MarginLayoutParams)
                {
                    params.setMarginStart(((ViewGroup.MarginLayoutParams) above).getMarginStart());
                    params.setMarginEnd(((ViewGroup.MarginLayoutParams) above).getMarginEnd());
                }
                column.addView(line, index + 1, params);
                return line;
            }
            child = (View) parent;
            parent = parent.getParent();
        }
        return null;
    }

    /** TalkBack announces a styled text or layout as a button, the way it does a real one. */
    static void markAsButton(final View view)
    {
        markAsButton(view, null);
    }

    /**
     * {@link #markAsButton(View)} with the words TalkBack reads after it, what a tap does ("Opens the
     * member's profile"), as the member rows of the group dossier say theirs. No hint for null.
     */
    static void markAsButton(final View view, @Nullable final CharSequence hint)
    {
        markAsButton(view, hint, null);
    }

    /**
     * {@link #markAsButton(View, CharSequence)} whose events go out as {@code events} sends them, when it is given: the
     * delegate the view had, which may hold some back (SpokenOnce, under the Details of AirErrorDetails).
     */
    static void markAsButton(final View view, @Nullable final CharSequence hint,
                             @Nullable final AccessibilityDelegateCompat events)
    {
        ViewCompat.setAccessibilityDelegate(view, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                if (hint != null)
                {
                    info.setHintText(hint);
                }
            }

            @Override
            public void sendAccessibilityEventUnchecked(final View host, final AccessibilityEvent event)
            {
                if (events == null)
                {
                    super.sendAccessibilityEventUnchecked(host, event);
                    return;
                }
                events.sendAccessibilityEventUnchecked(host, event);
            }
        });
    }

    /**
     * Decision X-8 (design/DESIGN.md, "Components"): before a verb that cannot be taken back the focus starts on
     * Cancel, as on the desktop, so Enter or the D-pad's centre lets everything be. A touch shows no focus: Cancel is
     * the window's default focus, where the first key of a keyboard or a D-pad lands, and a window already out of
     * touch mode moves the focus there at once.
     */
    static void startOnCancel(@Nullable final View cancel)
    {
        if (cancel == null)
        {
            return;
        }
        cancel.setFocusedByDefault(true);
        cancel.requestFocus();
    }

    /**
     * Words in the danger colour of the palette in force: an answer of a dialog's list that cannot be taken back
     * (decision X-8), as a destructive verb on a button.
     */
    static CharSequence inDanger(final Context context, final CharSequence words)
    {
        final SpannableString out = new SpannableString(words);
        out.setSpan(new ForegroundColorSpan(color(context, R.color.kq_danger)), 0, out.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return out;
    }

    /**
     * KHANDAQ (design/DESIGN.md, "A dialog over a media screen"): a context in the app's theme for a dialog, a sheet, a
     * menu or a field shown over a media screen, whose own theme is dark in both themes (KhandaqMediaTheme): the app's
     * dialog theme (KhandaqAlertDialog), its menus (KhandaqPopupMenu) and the palette in force on the side the screen
     * draws, with the person's colours of the screen, on every role on Android 11 and later (APP-15: the table in
     * force over its own resources). Its surface and its inks come from that one theme; built on the media screen
     * itself, the dialog was AppCompat's dark one, and coloured by the app's inks it drew dark ink on a dark surface.
     * The side is the screen's (KqActivity.drawnDark): AppCompat keeps a dialog in its activity's night mode.
     */
    static Context appThemed(final Context base)
    {
        final boolean night = KqPalette.isNight(base.getResources().getConfiguration());
        final KqPalette.Themed themed = new KqPalette.Themed(base, R.style.AppTheme, night, KqPalette.customOf(base));
        themed.layInForce();
        themed.getTheme().applyStyle(KqPalette.overlayInForce(night), true);
        return themed.everyRole();
    }

    /**
     * Shows a dialog with its buttons as everywhere in the design: labels in normal case (the dialog
     * theme sets capitals), the action in ink or, when it cannot be taken back, in the danger colour
     * with the focus starting on the way out ({@link #startOnCancel}), and the way out in the second ink.
     */
    static void showDialog(final Context context, final androidx.appcompat.app.AlertDialog dialog,
                           final boolean destructive)
    {
        escapeIsBack(dialog);
        dialog.show();
        final Button positive = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        if (positive != null)
        {
            positive.setAllCaps(false);
            positive.setTextColor(color(context, destructive ? R.color.kq_danger : R.color.kq_ink));
        }
        final Button neutral = dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL);
        if (neutral != null)
        {
            neutral.setAllCaps(false);
            neutral.setTextColor(color(context, R.color.kq_ink));
        }
        final Button negative = dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
        if (negative != null)
        {
            negative.setAllCaps(false);
            negative.setTextColor(color(context, R.color.kq_ink_2));
        }
        if (destructive)
        {
            startOnCancel(negative);
        }
    }

    /**
     * KHANDAQ (accessibility A-58, design/DESIGN.md "Esc closes a dialog as Back does"): Esc of a hardware keyboard
     * closes the dialog as Back does, on every version: one Back however long the key is held, none for a release whose
     * press the dialog did not see or that the system cancelled, and a dialog that Back leaves up
     * (setCancelable(false)) stays. The app takes the system's Back itself (android:enableOnBackInvokedCallback), and
     * from Android 13 on only the Back key then goes back in a dialog: Dialog.onKeyUp hands Esc on to onBackPressed
     * only below 13, so Esc closed no dialog. A dialog of a builder has no onKeyUp of the app's (a sheet's is
     * AirSheet.escapeIsBack): its key listener takes Esc, before the views of the dialog and before the dialog itself,
     * which below 13 would go back a second time. The listener sees a key before the window tracks it, so it tracks the
     * press on the window's own dispatcher state, as PopupWindow does for Back. No dialog sets a key listener of its
     * own (AirDialogEscapeWiringTest).
     */
    static void escapeIsBack(final Dialog dialog)
    {
        dialog.setOnKeyListener((shown, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_ESCAPE)
            {
                return false;
            }
            final Window window = dialog.getWindow();
            final View decor = window == null ? null : window.peekDecorView();
            final KeyEvent.DispatcherState keys = decor == null ? null : decor.getKeyDispatcherState();
            if (keys == null)
            {
                return false;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN)
            {
                if (event.getRepeatCount() == 0)
                {
                    keys.startTracking(event, dialog);
                }
                return true;
            }
            if (event.getAction() != KeyEvent.ACTION_UP)
            {
                return false;
            }
            keys.handleUpEvent(event);
            if (event.isTracking() && !event.isCanceled())
            {
                back(dialog);
            }
            return true;
        });
    }

    /** Back on a dialog: the callbacks of a ComponentDialog first, and a cancel only where Back may close it. */
    @SuppressWarnings("deprecation")
    private static void back(final Dialog dialog)
    {
        if (dialog instanceof ComponentDialog)
        {
            ((ComponentDialog) dialog).getOnBackPressedDispatcher().onBackPressed();
        }
        else
        {
            // The platform's own Back of a dialog: it cancels the dialog unless the dialog is held open.
            dialog.onBackPressed();
        }
    }

    /**
     * KHANDAQ (redesign, stage 3): the emoji panel on the design's grounds in both themes; it was a fixed dark grey
     * whatever the theme. Redesign v2 (C04, W1): as the kit's panel, on the ground of the log (bg), its categories in
     * the second ink and the one open in the action colour, a hairline over them (res/layout/emoji_view.xml puts them
     * at the bottom).
     */
    static com.vanniktech.emoji.EmojiPopup.Builder emojiPanelColors(final Context context,
                                                                 final com.vanniktech.emoji.EmojiPopup.Builder builder)
    {
        return builder.setBackgroundColor(color(context, R.color.kq_bg))
                      .setIconColor(color(context, R.color.kq_ink_2))
                      .setSelectedIconColor(color(context, R.color.kq_accent))
                      .setDividerColor(color(context, R.color.kq_line));
    }

    /** A toggle such as a filter pill: announced as a button with its selected state. */
    static void markAsToggle(final View view)
    {
        ViewCompat.setAccessibilityDelegate(view, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                info.setCheckable(false);
                info.setSelected(host.isSelected());
            }
        });
    }

    /** "99+" above the cap, in the digits of the app's language by the decided table (AppDigits). */
    static String countText(final Context context, final int count)
    {
        final java.text.NumberFormat format = AppDigits.integerFormat(locale(context));
        if (count > COUNT_CAP)
        {
            return format.format(COUNT_CAP) + "+";
        }
        return format.format(Math.max(0, count));
    }

    /**
     * KHANDAQ (task 25, batch 0): each text put into our words between FSI and PDI when the app's language is written
     * right to left, so that a value keeps its own order in the sentence ("-30dB" read "30dB-", "#A1B2C3" "A1B2C3#").
     * Translations hold no direction controls; numbers the string formats itself (%d) and a text already isolated
     * are left as they are, and nothing changes in a left-to-right language.
     */
    static Object[] isolatedArgs(final boolean rightToLeft, final Object... args)
    {
        if (!rightToLeft || args == null)
        {
            return args;
        }
        final Object[] out = args.clone();
        for (int i = 0; i < out.length; i++)
        {
            if (out[i] instanceof CharSequence)
            {
                out[i] = isolatedValue(true, (CharSequence) out[i]);
            }
        }
        return out;
    }

    /** One value of ours shown or put into words: between FSI and PDI in a right-to-left language. */
    static String isolatedValue(final boolean rightToLeft, final CharSequence value)
    {
        final String text = value.toString();
        if (!rightToLeft || text.isEmpty() || isIsolated(text))
        {
            return text;
        }
        return NameRules.FSI + text + NameRules.PDI;
    }

    /** {@link #isolatedValue} in the app's language. */
    static String isolatedValue(final Context context, final CharSequence value)
    {
        return isolatedValue(AppLanguages.rightToLeft(locale(context)), value);
    }

    /** {@code context.getString(id, args)} with each text argument isolated in a right-to-left language. */
    static String isolatedString(final Context context, @StringRes final int id, final Object... args)
    {
        return context.getString(id, isolatedArgs(AppLanguages.rightToLeft(locale(context)), args));
    }

    private static boolean isIsolated(final String text)
    {
        final char first = text.charAt(0);
        return (first == NameRules.FSI || first == NameRules.LRI || first == '\u2067')
               && text.charAt(text.length() - 1) == NameRules.PDI;
    }

    static java.util.Locale locale(final Context context)
    {
        return context.getResources().getConfiguration().getLocales().get(0);
    }

    /**
     * The text in the digits {@link #countText} uses, the decided zero of the app's language (AppDigits): a
     * translation's "24", the ":00" after an hour and the old clock formatter (it keeps the language the app started
     * in) then match the numbers the app's language formats itself.
     */
    static String localDigits(final Context context, final String text)
    {
        return AirConversationModel.localDigits(
                text, AppDigits.zero(locale(context)));
    }

    /**
     * The words after a name: "online", "3 min ago", "waiting for reply", "5 online". Empty for saved messages. KHANDAQ
     * (PRS-02): of somebody whose presence shows approximately, "last seen recently" in place of them.
     */
    static String reachText(final Context context, final AirModel.Reach reach)
    {
        final AirPresence.Word word = reach.word();
        if (word != null)
        {
            return context.getString(word.text);
        }
        switch (reach.kind)
        {
            case DIRECT:
                return context.getString(R.string.air_reach_live);
            case RELAY:
                return context.getString(R.string.air_reach_relay);
            case PENDING:
                return context.getString(R.string.air_reach_pending);
            case CONNECTING:
                return context.getString(R.string.air_reach_connecting);
            case GROUP:
                return reach.online > 0 ? context.getString(R.string.air_reach_group_online, reach.online)
                                        : context.getString(R.string.air_reach_group_none);
            case AWAY:
                return awayText(context, reach.secondsAgo);
            case OWN_NODE:
                // KHANDAQ (UX-1, NET-01): nothing of presence is known while our own node is not online; the line of
                // our node over the list says why.
            case LOCAL:
            default:
                return "";
        }
    }

    static String awayText(final Context context, final long secondsAgo)
    {
        final AirModel.AwayWords words = AirModel.AwayWords.of(secondsAgo);
        final int amount = (int) Math.min(Integer.MAX_VALUE, words.amount);
        switch (words.unit)
        {
            case JUST_NOW:
                return context.getString(R.string.air_reach_just_now);
            case MINUTES:
                return context.getResources().getQuantityString(R.plurals.air_reach_minutes, amount, amount);
            case HOURS:
                return context.getResources().getQuantityString(R.plurals.air_reach_hours, amount, amount);
            case DAYS:
                return context.getResources().getQuantityString(R.plurals.air_reach_days, amount, amount);
            case LONG_AGO:
            default:
                return context.getString(R.string.air_reach_long_ago);
        }
    }

    static String networkText(final Context context, final AirModel.NetworkState network)
    {
        switch (network)
        {
            case DIRECT:
                return context.getString(R.string.air_net_direct);
            case RELAY:
                return context.getString(R.string.air_net_relay);
            case OFFLINE:
                return context.getString(R.string.air_net_offline);
            case RESTRICTED:
                return context.getString(R.string.air_net_restricted);
            case CONNECTING:
            default:
                return context.getString(R.string.air_net_connecting);
        }
    }

    static String deliveryWord(final Context context, final AirModel.Delivery delivery)
    {
        if (delivery == null)
        {
            return "";
        }
        switch (delivery)
        {
            case TRANSIT:
                return context.getString(R.string.air_delivery_transit);
            case DELIVERED:
                return context.getString(R.string.air_delivery_delivered);
            case SEEN:
                return context.getString(R.string.air_delivery_seen);
            case SENT:
            default:
                return context.getString(R.string.air_delivery_sent);
        }
    }

    /**
     * The round check of a chat that can be chosen (the forward picker, the chats chosen in the list; a message in a
     * conversation's Select draws the same, roundCheckGround and roundCheckInk): a ring while not chosen; filled with
     * the action colour, with a check in on-accent (redesign v2, as the kit marks a choice).
     * KHANDAQ (20.12.2026, C03 Select): the fill is switch-on under a white check, as iOS marks a choice and
     * design/DESIGN.md names it: the action colour, darker than accent in the dark theme, where white keeps 4.5:1 on it
     * in every palette. It was accent under on-accent, light blue under navy in the dark theme.
     */
    static void drawRoundCheck(final Context context, final ImageView check, final boolean marked)
    {
        if (marked)
        {
            check.setImageResource(R.drawable.kq_ic_check);
            ImageViewCompat.setImageTintList(check, roundCheckInk(context));
        }
        else
        {
            check.setImageDrawable(null);
        }
        check.setBackground(roundCheckGround(context, marked));
    }

    /**
     * The ground of the round check: switch-on once chosen, a ring of line-strong while not. KHANDAQ (20.12.2026, C03
     * Select): also the round mark of a message in a conversation's Select, which its row draws itself (AirBubbleRow).
     */
    static GradientDrawable roundCheckGround(final Context context, final boolean marked)
    {
        final GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        if (marked)
        {
            round.setColor(color(context, R.color.kq_switch_on));
        }
        else
        {
            round.setColor(0);
            round.setStroke(Math.max(1, Math.round(1.5f * context.getResources().getDisplayMetrics().density)),
                            color(context, R.color.kq_line_strong));
        }
        return round;
    }

    /** The check on the ground of a chosen one: white, which keeps 4.5:1 on switch-on in every palette. */
    static ColorStateList roundCheckInk(final Context context)
    {
        return ColorStateList.valueOf(color(context, R.color.kq_fixed_white));
    }

    /** KHANDAQ (0.2.60): whether a row of the list is Khandaq Community, whose tile is the app's icon. */
    static boolean isCommunity(final AirModel.Entry entry)
    {
        return entry.kind == AirModel.EntryKind.GROUP && entry.id.startsWith(AirRepository.GROUP_PREFIX)
               && KhandaqCommunity.isCommunity(entry.id.substring(AirRepository.GROUP_PREFIX.length()));
    }

    static AirTileView.Kind tileKind(final AirModel.Entry entry)
    {
        switch (entry.kind)
        {
            case SAVED:
                return AirTileView.Kind.SAVED;
            case GROUP:
                return AirTileView.Kind.GROUP;
            case DIRECT:
            case CONTACT:
            default:
                return entry.reach.kind == AirModel.Reach.Kind.PENDING ? AirTileView.Kind.PENDING
                                                                       : AirTileView.Kind.PERSON;
        }
    }

    /** One TalkBack sentence for a row, in the order the eye reads it. */
    static String rowDescription(final Context context, final AirModel.Entry entry)
    {
        // KHANDAQ (UX-1): the name isolated before the words said of it (docs/NAMES.md §6.2).
        final StringBuilder text = new StringBuilder(AirTranscript.spokenName(entry.title));
        final SpokenJoin join = SpokenJoin.of(context);
        // KHANDAQ (wave 1, 30.11.2026): TalkBack says what the pin shows.
        if (entry.showsPin())
        {
            append(text, context.getString(R.string.air_row_pinned), join);
        }
        // KHANDAQ (redesign v2, C02): what the bell off shows, as the kit's says it.
        if (entry.muted)
        {
            append(text, context.getString(R.string.air_row_muted), join);
        }
        append(text, reachText(context, entry.reach), join);
        // KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark the row shows, none before a draft or typing.
        append(text, deliveryWord(context, entry.shownDelivery()), join);
        append(text, AirRowPreview.spoken(context, entry), join);
        if (entry.transitCount > 0)
        {
            append(text, context.getString(R.string.air_transit_format, entry.transitCount), join);
        }
        if (entry.unreadCount > 0)
        {
            // KHANDAQ (task 48, C; docs/PARITY.md APP-14): what the badge writes, "99+" past 99, in its digits.
            append(text, context.getString(R.string.air_unread_a11y, countText(context, entry.unreadCount)), join);
        }
        // KHANDAQ (task 19 B): what the marks of the row show, with their counts (docs/DESIGN-chatlist-badges.md §3).
        if (entry.reactionCount > 0)
        {
            append(text, context.getString(R.string.air_badge_reactions_a11y, entry.reactionCount), join);
        }
        if (entry.mentionCount > 0)
        {
            append(text, context.getString(R.string.air_badge_mentions_a11y, entry.mentionCount), join);
        }
        append(text, entry.timeText, join);
        return text.toString();
    }

    private static void append(final StringBuilder text, final String part, final SpokenJoin join)
    {
        if (part != null && !part.isEmpty())
        {
            text.append(join.parts).append(part);
        }
    }
}
