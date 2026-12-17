package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import org.khandaq.messenger.R;

import java.text.NumberFormat;

/**
 * KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 11, 13.3): the question before Erase everything, on the lock screen and
 * in Settings > Privacy > Lock, as the desktop's (D10): what goes, said every time, that it cannot be undone, and that
 * it acts only once its verb is held for 3 seconds. A press without the hold (a screen reader's double tap) is asked
 * once more, and that second question acts on its verb.
 */
final class LockEraseQuestion
{
    /** How long the verb is held (13.3), as long as the desktop's. */
    static final int HOLD_SECONDS = 3;

    private LockEraseQuestion()
    {
    }

    /** The question over activity; erase runs once it is answered. False when there is no screen to ask on. */
    @SuppressLint("ClickableViewAccessibility")
    static boolean ask(final Activity activity, final Runnable erase)
    {
        final NumberFormat numerals = AppDigits.integerFormat(AirUi.locale(activity));
        final String words = activity.getString(R.string.air_lock_erase_message) + " "
                             + activity.getString(R.string.air_lock_erase_hold, numerals.format(HOLD_SECONDS));
        // KHANDAQ (redesign v2, C01, no mockup; as iOS's AirLockEraseController): the kit's question card, the bin on
        // its disc in the danger colour over the question, the verb filled in the danger colour with the bin, Cancel
        // as a link. The hold, its words and the question once more stay.
        final View hero = AirScreenKit.heroDisc(activity, R.drawable.kq_ic_trash_2, R.color.kq_sunken,
                                                R.color.kq_danger, R.dimen.air_hero_disc_glyph);
        final AirSheet sheet = AirSheet.card(activity, hero, activity.getString(R.string.air_lock_erase_everything),
                                             words);
        if (sheet == null)
        {
            return false;
        }
        final boolean[] held = {false};
        final Runnable holdDone = () -> {
            held[0] = true;
            sheet.dismissThen(erase);
        };
        final TextView verb = sheet.fillVerb(activity.getString(R.string.air_lock_erase_everything),
                                             R.drawable.kq_ic_trash_2, true, v -> {
            if (!held[0])
            {
                // A press without the hold: asked once more, and that question acts on its verb.
                sheet.dismissThen(() -> askOnceMore(activity, erase));
            }
        });
        verb.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked())
            {
                case MotionEvent.ACTION_DOWN:
                    held[0] = false;
                    v.removeCallbacks(holdDone);
                    v.postDelayed(holdDone, HOLD_SECONDS * 1000L);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(holdDone);
                    break;
                default:
                    break;
            }
            // The click still comes on the release; after a whole hold it finds held and does nothing.
            return false;
        });
        sheet.cancelLink();
        return sheet.show();
    }

    private static void askOnceMore(final Activity activity, final Runnable erase)
    {
        AirQuestion.ask(activity, activity.getString(R.string.air_lock_erase_everything),
                        activity.getString(R.string.air_lock_erase_message),
                        activity.getString(R.string.air_lock_erase_everything), true, erase);
    }
}
