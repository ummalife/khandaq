package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;

import java.util.function.IntConsumer;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign v2, C06): the choices of an option row of the kit (.km-option: the question, its value and the
 * arrow), offered as the option rows of Settings offer theirs: a list of one choice with the one held marked, and
 * Cancel. Another choice goes to {@code chosen}; the one held, or Cancel, changes nothing. Group settings and New
 * group take it.
 */
final class AirOptionChoice
{
    private AirOptionChoice()
    {
    }

    /** Offers {@code choices} under {@code title}, the one at {@code current} marked (none for -1). */
    static void show(final Context context, @StringRes final int title, final String[] choices, final int current,
                     final IntConsumer chosen)
    {
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(context)
                .setTitle(title)
                .setSingleChoiceItems(choices, current, (d, which) -> {
                    d.dismiss();
                    if (which != current)
                    {
                        chosen.accept(which);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .create();
        AirUi.showDialog(context, dialog, false);
    }
}
