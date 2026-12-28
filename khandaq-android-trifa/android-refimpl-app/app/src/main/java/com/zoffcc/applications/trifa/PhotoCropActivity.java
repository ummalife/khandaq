package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Bundle;
import android.view.View;

import com.yalantis.ucrop.UCropActivity;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * KHANDAQ: the crop of a photo ("Edit photo"), as it is for a photo to send; {@link AvatarCropActivity} is the one of a
 * profile or a group photo. Stock uCrop in the palette and the interface size of the open profile, with what the stock
 * activity lacks: from targetSdk 35 a window is drawn behind the system bars, and uCrop 2.2.8 predates insets, so its
 * toolbar (X, title and check) lay under the clock of the status bar and its tabs under the gesture bar. They are
 * padded by the system's bars, which changes nothing where the decor already fits the window between them.
 */
public class PhotoCropActivity extends UCropActivity
{
    /**
     * KHANDAQ (task 16, stage 4): made in the interface size of the open profile (KqInterfaceSize). KHANDAQ (task 56,
     * APP-15): drawn dark whatever the app's mode, as uCrop draws it (black around the photo, dark bars) and as the
     * media screens are (KqActivity.drawnDark): the night resources are taken before AppCompat makes the base context,
     * so KqPalette.apply puts on the dark side of the palette in force, black with the black background, and the
     * person's dark colours. uCrop has no resources of the night, so its own colours stay as they are.
     */
    @Override
    protected void attachBaseContext(final Context newBase)
    {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));
    }

    @Override
    public void onCreate(final Bundle savedInstanceState)
    {
        // KHANDAQ (task 16, stage 2b): the palette in force, before the first view (KqPalette).
        KqPalette.apply(this);
        super.onCreate(savedInstanceState);

        final View root = findViewById(com.yalantis.ucrop.R.id.ucrop_photobox);
        final View toolbar = findViewById(com.yalantis.ucrop.R.id.toolbar);
        final View controls = findViewById(com.yalantis.ucrop.R.id.controls_wrapper);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, wi) ->
        {
            final Insets sys = wi.getInsets(WindowInsetsCompat.Type.systemBars());
            toolbar.setPadding(toolbar.getPaddingLeft(), sys.top, toolbar.getPaddingRight(),
                               toolbar.getPaddingBottom());
            controls.setPadding(0, 0, 0, sys.bottom);
            return wi;
        });
    }
}
