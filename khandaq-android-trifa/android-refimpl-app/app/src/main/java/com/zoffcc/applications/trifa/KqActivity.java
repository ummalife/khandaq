package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.appcompat.app.AppCompatActivity;

/**
 * KHANDAQ (task 16, stage 4, design/DESIGN.md "Font settings"): every activity of the app is made in the interface
 * size of the open profile (KqInterfaceSize.attach), before AppCompat makes its base context, so its first frame is
 * drawn in it. The activities that cannot extend this one (a list or preference activity, a library's) call
 * KqInterfaceSize.attach in their own attachBaseContext.
 */
public class KqActivity extends AppCompatActivity
{
    @Override
    protected void attachBaseContext(final Context newBase)
    {
        super.attachBaseContext(KqInterfaceSize.attach(newBase));
    }
}
