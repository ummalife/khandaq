package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.text.BidiFormatter;
import androidx.core.text.TextDirectionHeuristicsCompat;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 15): the window of a new version (docs/UPDATES.md section 8), a sheet from below in the design's words
 * and shapes: the title of its kind, the person's version and the new one ("0.2.99 (10850)"), what is new in the
 * language of the interface with "More on khandaq.org" when the manifest names a page, then Update on the ink button
 * and Later. Back, a tap outside and a swipe down are Later too, as the desktop's cross. While a call, a voice
 * recording or a file transfer goes on, Update is off and a line says why; the sheet looks again every 2 s.
 * The required screen (AirUpdateRequiredActivity) shows the same words.
 */
final class AirUpdateWindow
{
    static final long POLL_MS = 2_000L;

    /** What the window and the required screen say for a decision; the notes are plain text, lines kept. */
    static final class Words
    {
        CharSequence title;
        CharSequence current;
        CharSequence latest;
        /** Required only: the sentence of the minimum's reason, and its detail in the interface's language. */
        @Nullable
        CharSequence reason;
        @Nullable
        CharSequence detail;
        @Nullable
        CharSequence notes;
        @Nullable
        String notesUrl;
    }

    private final Activity activity;
    private final AirSheet sheet;
    private final TextView busyLine;
    private TextView update;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable()
    {
        @Override
        public void run()
        {
            if (showing())
            {
                refresh();
                main.postDelayed(this, POLL_MS);
            }
        }
    };

    private AirUpdateWindow(final Activity activity, final AirSheet sheet, final TextView busyLine)
    {
        this.activity = activity;
        this.sheet = sheet;
        this.busyLine = busyLine;
    }

    /** The interface language as a tag ("ru-RU", "zh-CN"), for the notes (UpdatePolicy.notesLanguage). */
    static String languageTag(final Context context)
    {
        return context.getResources().getConfiguration().getLocales().get(0).toLanguageTag();
    }

    /** A version read left to right in an Arabic sentence too. */
    private static String ltr(final String text)
    {
        return BidiFormatter.getInstance().unicodeWrap(text, TextDirectionHeuristicsCompat.LTR);
    }

    /** The words for the entry on offer; null when there is none. */
    @Nullable
    static Words words(final Context context, final UpdateCheck check, final UpdatePolicy.Decision decision)
    {
        final UpdatePolicy.Entry entry = check.entry();
        if (entry == null)
        {
            return null;
        }
        final boolean required = decision.action == UpdatePolicy.Action.REQUIRED
                                 || "required-busy".equals(decision.why);
        final Words words = new Words();
        words.title = context.getString(required ? R.string.air_update_title_required
                                                 : UpdatePolicy.IMPORTANT.equals(decision.kind)
                                                   ? R.string.air_update_title_important : R.string.air_update_title);
        words.current = context.getString(R.string.air_update_current,
                                          ltr(BuildConfig.VERSION_NAME + " (" + check.running() + ")"));
        words.latest = context.getString(R.string.air_update_new, ltr(
                entry.version + " (" + UpdatePolicy.axisText(UpdatePolicy.ANDROID, entry.axis) + ")"));
        final String language = languageTag(context);
        if (required && entry.minimum != null)
        {
            words.reason = context.getString("compatibility".equals(entry.minimum.reason)
                                             ? R.string.air_update_reason_compatibility
                                             : R.string.air_update_reason_security);
            final String detail = UpdatePolicy.pickNotes(entry.minimum.detail, language);
            words.detail = detail == null ? null : entry.minimum.detail.get(detail);
        }
        final String notes = UpdatePolicy.pickNotes(entry.notes, language);
        words.notes = notes == null ? null : entry.notes.get(notes);
        words.notesUrl = entry.notesUrl;
        return words;
    }

    /** Shows the window of a prompt over activity; null when it cannot. Main thread. */
    @Nullable
    static AirUpdateWindow show(final Activity activity, final UpdateCheck check, final UpdatePolicy.Decision decision)
    {
        final Words words = words(activity, check, decision);
        if (words == null)
        {
            return null;
        }
        final AirSheet sheet = AirSheet.create(activity, words.title, words.current + "\n" + words.latest);
        if (sheet == null)
        {
            return null;
        }
        final Context themed = sheet.context;
        if (words.notes != null)
        {
            sheet.add(AirScreenKit.heading(themed, themed.getString(R.string.air_update_whats_new)),
                      R.dimen.kq_space_16);
            final TextView notes = AirScreenKit.text(themed, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
            notes.setText(words.notes);
            sheet.add(notes, R.dimen.kq_space_8);
        }
        if (words.notesUrl != null)
        {
            final TextView more = AirScreenKit.button(themed, themed.getString(R.string.air_update_more), false);
            final String url = words.notesUrl;
            more.setOnClickListener(v -> StorePage.openWeb(activity, url));
            sheet.add(more, R.dimen.kq_space_12);
        }
        final TextView busyLine = AirScreenKit.note(themed, themed.getString(R.string.air_update_busy));
        // KHANDAQ (task 38): why Update is off stays beside it, under the notes that scroll.
        sheet.addToFoot(busyLine, R.dimen.kq_space_16);
        final AirUpdateWindow window = new AirUpdateWindow(activity, sheet, busyLine);
        final String kind = decision.kind == null ? UpdatePolicy.REGULAR : decision.kind;
        window.update = sheet.verb(themed.getString(R.string.air_update_update), false, v -> {
            if (UpdateBusy.busy(activity, activity))
            {
                window.refresh();
                return;
            }
            sheet.dismissThen(() -> UpdateFlow.update(activity, decision, null));
        });
        sheet.otherVerb(themed.getString(R.string.air_update_later), () -> check.later(kind));
        // Back, a tap outside and a swipe down: Later, as the desktop's cross.
        sheet.dialog.setOnCancelListener(d -> check.later(kind));
        window.refresh();
        if (!sheet.show())
        {
            return null;
        }
        window.main.postDelayed(window.poll, POLL_MS);
        return window;
    }

    /**
     * KHANDAQ (task 38): a window over a screen that is gone is not showing, whatever its dialog says: UpdateFlow then
     * shows the next one. A screen made again took its window's dialog with it unclosed, which said isShowing() for
     * good, and Check for updates showed nothing until the app started again.
     */
    boolean showing()
    {
        return !activity.isFinishing() && !activity.isDestroyed() && sheet.dialog.isShowing();
    }

    void dismiss()
    {
        main.removeCallbacks(poll);
        sheet.dismiss();
    }

    /** Update is off while busy, and the line says why. */
    private void refresh()
    {
        final boolean busy = UpdateBusy.busy(activity, activity);
        update.setEnabled(!busy);
        busyLine.setVisibility(busy ? View.VISIBLE : View.GONE);
    }
}
