package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.RelativeLayout;

import androidx.core.widget.ImageViewCompat;

/**
 * KHANDAQ: the crop of a profile or a group photo: {@link PhotoCropActivity} with a big round confirm button above
 * the tabs, as the stock small check in the corner at the top is easy to miss and hard to reach with one hand. That
 * check works too. A photo to send has no such button: its frame is dragged by its corners, and one of them would lie
 * under it.
 */
public class AvatarCropActivity extends PhotoCropActivity
{
    @Override
    public void onCreate(Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);

        final View root = findViewById(com.yalantis.ucrop.R.id.ucrop_photobox);
        if (root instanceof RelativeLayout)
        {
            final float d = getResources().getDisplayMetrics().density;

            final ImageButton confirm = new ImageButton(this);
            confirm.setImageResource(R.drawable.ic_check_white_24);
            // KHANDAQ (task 56, APP-15): the accent of the palette in force on the dark side the crop is drawn in
            // (PhotoCropActivity), a person's own colours included, and the check in the ink drawn on it. In every
            // dark and black palette the accent keeps 4.5:1 on black and the check 4.5:1 on it (KqDeriveTest); the
            // white check on the old teal kept 3.5:1.
            ImageViewCompat.setImageTintList(confirm,
                    ColorStateList.valueOf(AirUi.color(this, R.color.kq_on_accent)));
            final GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(AirUi.color(this, R.color.kq_accent));
            confirm.setBackground(bg);
            confirm.setElevation(8 * d);
            confirm.setContentDescription(getString(R.string.error_ok_button));
            final int pad = (int) (16 * d);
            confirm.setPadding(pad, pad, pad, pad);

            final RelativeLayout.LayoutParams lp =
                    new RelativeLayout.LayoutParams((int) (60 * d), (int) (60 * d));
            lp.addRule(RelativeLayout.ABOVE, com.yalantis.ucrop.R.id.controls_wrapper);
            lp.addRule(RelativeLayout.ALIGN_PARENT_END);
            lp.setMargins(0, 0, (int) (20 * d), (int) (20 * d));
            ((RelativeLayout) root).addView(confirm, lp);

            confirm.setOnClickListener(v -> cropAndSaveImage());
        }
    }
}
