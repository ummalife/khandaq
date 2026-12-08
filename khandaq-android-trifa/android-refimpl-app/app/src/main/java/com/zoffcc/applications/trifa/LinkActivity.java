package com.zoffcc.applications.trifa;

import android.content.Context;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * KHANDAQ (links, task 11): where the system hands the app a link (docs/LINKS.md §3, §13): the verified
 * https://khandaq.org/&lt;kind&gt; App Link, the khandaq: scheme and the old tox: scheme. It has no window and keeps no
 * place in the back stack: the raw text of the intent (getDataString, never a decoded part of the Uri) goes to the
 * router, and the activity is gone. Before, ShareActivity took these links: it dropped one that came while it was
 * open (an empty onNewIntent) and refused them all while sharing to the app was turned off.
 */
public final class LinkActivity extends Activity
{
    /** KHANDAQ (task 16, stage 4): made in the interface size of the open profile (KqInterfaceSize). */
    @Override
    protected void attachBaseContext(final Context newBase)
    {
        super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);
        // Not again after a restore: the link was handled when the activity was first created.
        if (savedInstanceState == null)
        {
            handle(getIntent());
        }
        finish();
    }

    @Override
    protected void onNewIntent(final Intent intent)
    {
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent);
        finish();
    }

    private void handle(final Intent intent)
    {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()))
        {
            return;
        }
        try
        {
            LinkRouter.open(this, intent.getDataString());
        }
        catch (RuntimeException e)
        {
            // A link must never crash the app; the start screen still opens.
            Log.i("trifa.LinkActivity", "open:EE:" + e.getClass().getSimpleName());
        }
    }
}
