package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.res.Resources;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (redesign, stage 3b): the QR code of a key in a dialog, under its heading and over the key in
 * groups of four: a person's public key in the contact dossier, a group key in the group dossier.
 */
final class AirKeyQr
{
    private AirKeyQr()
    {
    }

    /**
     * Shows the code of {@code payload} over {@code activity} with {@code key} under it. A group's payload is its link,
     * "khandaq:group:" and the key, as on iOS, so a camera that reads it knows a group from a person.
     * <p>
     * KHANDAQ (redesign v2, registry C08, 19.12.2026): no mockup, so the code as the My QR code card draws it
     * (AirQrView): black modules of one whole number of pixels on a white card with its quiet zone, in both themes, at
     * most the kit's qr-page across. It was a picture scaled into 240dp, whose modules came out uneven. The code is
     * made here, as My QR code makes its own; zxing is readied at the start (AirQrView.warmUp).
     */
    static void show(final Activity activity, final String payload, final String key, final String heading,
                     final String subtitle)
    {
        if (activity.isFinishing() || activity.isDestroyed())
        {
            return;
        }
        final Resources res = activity.getResources();
        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.addView(text(activity, subtitle, R.style.TextAppearance_KQ_Caption));
        final AirQrView code = new AirQrView(activity);
        code.setText(payload);
        code.setContentDescription(heading);
        // The room the dialog leaves: the screen less the dialog's insets and the box's sides, 2 x (16 + 24)dp.
        final int room = res.getDisplayMetrics().widthPixels - 4 * res.getDimensionPixelSize(R.dimen.kq_space_20);
        code.setSide(Math.min(res.getDimensionPixelSize(R.dimen.kq_size_qr_page), room));
        final LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                   ViewGroup.LayoutParams.WRAP_CONTENT);
        codeParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_16);
        content.addView(code, codeParams);
        final TextView keyText = text(activity, AirConversationModel.keyLines(key, 4), R.style.TextAppearance_KQ_Mono);
        keyText.setTextDirection(View.TEXT_DIRECTION_LTR);
        // Under the code, centred with it (the text alignment, not the gravity, decides here).
        keyText.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        keyText.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams keyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        keyParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_12);
        content.addView(keyText, keyParams);

        // The dialog's own side margins around the content.
        final FrameLayout box = new FrameLayout(activity);
        final int boxSide = res.getDimensionPixelSize(R.dimen.kq_space_24);
        box.setPaddingRelative(boxSide, res.getDimensionPixelSize(R.dimen.kq_space_8), boxSide, 0);
        box.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new ScreenshotGuard.DialogBuilder(activity)
                .setTitle(heading)
                .setView(box)
                .setPositiveButton(R.string.MainActivity_button_ok, null)
                .create();
        AirUi.showDialog(activity, dialog, false);
    }

    private static TextView text(final Activity activity, final String words, final int appearance)
    {
        final TextView view = AirScreenKit.text(activity, appearance, R.color.kq_ink_2);
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        view.setText(words);
        return view;
    }
}
