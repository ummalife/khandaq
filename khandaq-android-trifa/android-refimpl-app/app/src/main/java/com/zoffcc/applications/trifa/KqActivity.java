package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): every activity of the app is made in the interface
 * size of the open profile (KqInterfaceSize.attach), before AppCompat makes its base context, so its first frame is
 * drawn in it. The activities that cannot extend this one (a list or preference activity, a library's) call
 * KqInterfaceSize.attach in their own attachBaseContext.
 * <p>
 * KHANDAQ (task 16, stage 2b, "Themes on the clients"): and in the palette in force (KqPalette.apply), before
 * super.onCreate; those that cannot extend this one call KqPalette.apply there themselves. One that comes back in front
 * after the palette in force changed under it (a theme applied, a preview put back while it was away) is made again in
 * the palette in force.
 */
public class KqActivity extends AppCompatActivity
{
    /** The overlay this activity was made in. */
    private int overlay = 0;

    @Override
    protected void attachBaseContext(final Context newBase)
    {
        super.attachBaseContext(KqInterfaceSize.attach(newBase));
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState)
    {
        overlay = KqPalette.apply(this);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        if (overlay != KqPalette.overlayInForce(KqPalette.isNight(getResources().getConfiguration())))
        {
            recreate();
        }
    }
}
