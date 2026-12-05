package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Arrays;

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
 * <p>
 * KHANDAQ (task 16, stage 2b, part 3, "Your colours"): it holds the person's colours of its side while they are the
 * theme (KqPalette.Holder), taken with the overlay, and is made again when they changed under it.
 */
public class KqActivity extends AppCompatActivity implements KqPalette.Holder
{
    /** The overlay this activity was made in. */
    private int overlay = 0;
    /** The person's colours it was made in, or null. */
    @Nullable
    private int[] custom = null;

    @Override
    protected void attachBaseContext(final Context newBase)
    {
        super.attachBaseContext(KqInterfaceSize.attach(newBase));
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState)
    {
        overlay = KqPalette.apply(this);
        custom = ProfileAppearance.customInForce(KqPalette.isNight(getResources().getConfiguration()));
        super.onCreate(savedInstanceState);
    }

    @Nullable
    @Override
    public int[] customPalette()
    {
        return custom;
    }

    @Override
    protected void onStart()
    {
        super.onStart();
        final boolean night = KqPalette.isNight(getResources().getConfiguration());
        if (overlay != KqPalette.overlayInForce(night)
            || !Arrays.equals(custom, ProfileAppearance.customInForce(night)))
        {
            recreate();
        }
    }
}
