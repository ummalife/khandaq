package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 15): "Update Khandaq to continue", the screen over the app when this version is below a minimum of a
 * verified manifest fetched within 7 days (docs/UPDATES.md section 4): the reason in the app's own words, the
 * manifest's detail, both versions, what is new, and Update. There is no Later and Back leaves the app; it comes back
 * at every return to the front. While a call, a voice recording or a file transfer goes on, Update is off and a line
 * says why. When Update fails (no store opens, or Play's flow ends without the update) the screen says so, names the
 * store, and offers Continue for now, which holds until the app starts again. Like the PIN screen it never shows the
 * band (AirBand.NoBand), and it is never shown over a call, the PIN or first launch (UpdateBusy).
 * <p>
 * Redesign v2 (no page of its own in the kit, drawn with the kit's parts): the closed bar with the title, the download
 * glyph in its tile over the reason, the detail, the versions and what is new on their plates, More on khandaq.org as a
 * link; Update is the accent button on the bar above the keyboard, Continue for now a link under it.
 */
public class AirUpdateRequiredActivity extends AirScreenActivity implements AirBand.NoBand
{
    private static volatile boolean showing;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable()
    {
        @Override
        public void run()
        {
            refresh();
            main.postDelayed(this, AirUpdateWindow.POLL_MS);
        }
    };
    private UpdateCheck check;
    private TextView note;
    private TextView update;
    private TextView carryOn;
    /** Update failed on this screen: Continue for now is offered, and the failure stays said. */
    @Nullable
    private CharSequence failure;
    private boolean failed;

    /** Opens the screen over from, unless it is up already. Main thread. */
    static void open(final Activity from)
    {
        if (showing)
        {
            return;
        }
        showing = true;
        try
        {
            from.startActivity(new Intent(from, AirUpdateRequiredActivity.class));
        }
        catch (RuntimeException e)
        {
            showing = false;
        }
    }

    static boolean isShowing()
    {
        return showing;
    }

    @Override
    protected int screenTitle()
    {
        return R.string.air_update_title_required;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        showing = true;
        final ActionBar bar = getSupportActionBar();
        if (bar != null)
        {
            // No way back into the app from here: Back leaves it. The bar says the title (redesign v2).
            bar.setDisplayHomeAsUpEnabled(false);
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                moveTaskToBack(true);
            }
        });
        check = UpdateFlow.check(this);
        final UpdatePolicy.Decision decision = check.decide(false, false);
        final AirUpdateWindow.Words words = AirUpdateWindow.words(this, check, decision);
        if (decision.action != UpdatePolicy.Action.REQUIRED || words == null)
        {
            finish();
            return;
        }
        if (bar != null)
        {
            bar.setTitle(words.title);
        }
        final int hero = getResources().getDimensionPixelSize(R.dimen.kq_size_hero_tile);
        column.addView(AirScreenKit.centred(AirScreenKit.heroTile(this, R.drawable.kq_ic_download, R.color.kq_sunken,
                                                                  R.color.kq_accent), hero, hero),
                       AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams reasonParams = AirScreenKit.matchWidth();
        reasonParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_16);
        column.addView(AirScreenKit.pageBody(this, words.reason), reasonParams);
        if (words.detail != null)
        {
            AirScreenKit.addSection(column, null, null, AirScreenKit.body(this, words.detail));
        }
        AirScreenKit.addSection(column, null, null, AirScreenKit.body(this, words.current + "\n" + words.latest));
        if (words.notes != null)
        {
            AirScreenKit.addSection(column, getString(R.string.air_update_whats_new), null,
                                    AirScreenKit.body(this, words.notes));
        }
        if (words.notesUrl != null)
        {
            final TextView more = AirScreenKit.linkButton(this, getString(R.string.air_update_more), 0);
            final String url = words.notesUrl;
            more.setOnClickListener(v -> StorePage.openWeb(this, url));
            final LinearLayout.LayoutParams moreParams = AirScreenKit.matchWidth();
            moreParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            column.addView(more, moreParams);
        }

        // The bar of a step screen (AirStepKit.MainBar): the action, why it waits under it, then the way on.
        final LinearLayout bottom = findViewById(R.id.air_screen_bottom);
        bottom.setVisibility(View.VISIBLE);
        update = AirScreenKit.accentButton(this, getString(R.string.air_update_update), R.drawable.kq_ic_download);
        update.setMaxLines(2);
        update.setOnClickListener(v -> pressUpdate());
        bottom.addView(update, AirScreenKit.matchWidth());
        note = AirScreenKit.note(this, "");
        note.setGravity(Gravity.CENTER_HORIZONTAL);
        final LinearLayout.LayoutParams noteParams = AirScreenKit.matchWidth();
        noteParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_6);
        bottom.addView(note, noteParams);
        carryOn = AirScreenKit.linkButton(this, getString(R.string.air_update_continue), 0);
        carryOn.setOnClickListener(v -> {
            UpdateFlow.continueForNow();
            finish();
        });
        carryOn.setVisibility(View.GONE);
        final LinearLayout.LayoutParams carryOnParams = AirScreenKit.matchWidth();
        carryOnParams.topMargin = getResources().getDimensionPixelSize(R.dimen.kq_space_8);
        bottom.addView(carryOn, carryOnParams);
        refresh();
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        if (check == null || (!failed && check.decide(false, false).action != UpdatePolicy.Action.REQUIRED))
        {
            // A newer manifest lifted the minimum, or this version is the new one.
            finish();
            return;
        }
        main.post(poll);
    }

    @Override
    protected void onPause()
    {
        main.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    protected void onDestroy()
    {
        main.removeCallbacks(poll);
        showing = false;
        super.onDestroy();
    }

    /** What a check changed: the screen goes when this version is no longer below a minimum. */
    void changed()
    {
        if (!failed && check != null && check.decide(false, false).action != UpdatePolicy.Action.REQUIRED)
        {
            finish();
        }
    }

    private void pressUpdate()
    {
        if (UpdateBusy.busy(this, this))
        {
            refresh();
            return;
        }
        UpdateFlow.update(this, check.decide(false, false), store -> {
            if (isFinishing() || isDestroyed())
            {
                return;
            }
            failed = true;
            failure = store == null ? null : getString(R.string.air_update_store_failed, store);
            carryOn.setVisibility(View.VISIBLE);
            refresh();
        });
    }

    /** Update is off while busy and the line says why; after a failure the line says that. */
    private void refresh()
    {
        if (update == null)
        {
            return;
        }
        final boolean busy = UpdateBusy.busy(this, this);
        update.setEnabled(!busy);
        final CharSequence words = busy ? getString(R.string.air_update_busy) : failure;
        note.setText(words);
        note.setVisibility(words == null || words.length() == 0 ? View.GONE : View.VISIBLE);
    }
}
