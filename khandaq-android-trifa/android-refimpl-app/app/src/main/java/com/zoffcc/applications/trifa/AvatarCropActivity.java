package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.RelativeLayout;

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
            final GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(getResources().getColor(R.color.khandaq_teal));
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
