package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Bundle;

/**
 * KHANDAQ (redesign, stage 5): seeds or clears the made-up demo world (AirDemoWorld), debug builds only.
 * Started with adb, it hands the request to a background thread and closes at once; logcat tag
 * trifa.AirDemoWorld says "done" or why it refused. Extras: world (store, bulk or clear), lang (a language tag,
 * en, ru or any whose src/debug strings tools/site-shots/world.py writes: fr, zh-CN, pa-PK),
 * observer (false leaves out the group where you only read), contacts, thread and group_thread (the sizes of
 * the bulk world), files (true adds three files of members, none of their bytes here, to the group you founded,
 * with the tails of their BEGINs), tail_of (a path: the BEGIN tail a send of that file makes, to logcat).
 */
public final class AirDemoWorldActivity extends Activity
{
    @Override
    protected void onCreate(final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        // KHANDAQ (task 26): the extra "circles" adds circles to a world seeded already (AirDemoCircles).
        if (getIntent() != null && getIntent().getBooleanExtra(AirDemoCircles.EXTRA, false))
        {
            AirDemoCircles.request(this);
        }
        // KHANDAQ (MSG-17): the extra "captions" adds a photo of Amina's with a caption of links (AirDemoCaptions).
        else if (getIntent() != null && getIntent().getBooleanExtra(AirDemoCaptions.EXTRA, false))
        {
            // KHANDAQ (MSG-06): with "bare" too, without the captions (Copy Photo).
            AirDemoCaptions.request(this, getIntent().getBooleanExtra(AirDemoCaptions.EXTRA_BARE, false));
        }
        // KHANDAQ (inbox #198): the extra "late" adds a late text of Amina's and a late row of a history (AirDemoLate).
        else if (getIntent() != null && getIntent().getBooleanExtra(AirDemoLate.EXTRA, false))
        {
            AirDemoLate.request(this);
        }
        // KHANDAQ (task 29): the extra "voices" adds voice notes, an audio file and a circle in a row (AirDemoVoices).
        else if (getIntent() != null && getIntent().getBooleanExtra(AirDemoVoices.EXTRA, false))
        {
            AirDemoVoices.request(this);
        }
        else
        {
            AirDemoWorld.request(this, getIntent());
        }
        finish();
    }
}
