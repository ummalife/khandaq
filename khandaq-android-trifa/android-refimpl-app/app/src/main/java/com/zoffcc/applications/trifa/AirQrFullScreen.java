package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 20, D2, docs/DESIGN-my-profile.md 4.3): your QR code full screen over My profile, so another phone
 * reads it easily: "My QR code", the code black on white at the largest whole-module side up to qr-max inside
 * space-24 margins, your name, "Scan to add me" and Close; Back closes it too. While it is shown the screen is at full
 * brightness: the brightness is an attribute of this dialog's own window, so the system gives the earlier one back
 * when the window goes, and the activity's window is never touched.
 */
final class AirQrFullScreen
{
    private AirQrFullScreen()
    {
    }

    /**
     * The code of {@code link} with {@code title} over it, {@code said} as TalkBack's name of the code, a name and
     * {@code caption} (0 for none) under it, at {@code level}.
     */
    @Nullable
    private static Dialog show(final Activity activity, final String link, @StringRes final int titleText,
                               @StringRes final int said, @Nullable final String name, @StringRes final int caption,
                               final ErrorCorrectionLevel level)
    {
        if (activity.isFinishing() || activity.isDestroyed())
        {
            return null;
        }
        final Resources res = activity.getResources();
        final Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
        // KHANDAQ (task 18, A12b): Block screenshots covers the code as the screen under it.
        ScreenshotGuard.mark(dialog);
        final int margin = res.getDimensionPixelSize(R.dimen.kq_space_24);
        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(margin, margin, margin, margin);

        final TextView title = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
        title.setText(titleText);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        ViewCompat.setAccessibilityHeading(title, true);
        column.addView(title, AirScreenKit.matchWidth());

        final AirQrView code = new AirQrView(activity);
        code.setLevel(level);
        code.setText(link);
        code.setContentDescription(activity.getString(said));
        final DisplayMetrics metrics = res.getDisplayMetrics();
        code.setSide(side(code.moduleCount(), Math.min(metrics.widthPixels, metrics.heightPixels) - 2 * margin,
                          res.getDimensionPixelSize(R.dimen.kq_size_qr_max),
                          res.getDimensionPixelSize(R.dimen.kq_size_qr_compact)));
        final LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        codeParams.topMargin = margin;
        column.addView(code, codeParams);

        final String shown = NameRules.sanitizeIncomingName(name);
        if (!TextUtils.isEmpty(shown))
        {
            final TextView person = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Heading, R.color.kq_ink);
            person.setText(shown);
            person.setGravity(Gravity.CENTER_HORIZONTAL);
            person.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            final LinearLayout.LayoutParams personParams = AirScreenKit.matchWidth();
            personParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_16);
            column.addView(person, personParams);
        }
        if (caption != 0)
        {
            final TextView scan = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_2);
            scan.setText(caption);
            scan.setGravity(Gravity.CENTER_HORIZONTAL);
            scan.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            final LinearLayout.LayoutParams scanParams = AirScreenKit.matchWidth();
            scanParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
            column.addView(scan, scanParams);
        }

        final TextView close = AirScreenKit.button(activity, activity.getString(R.string.air_you_qr_close), false);
        close.setOnClickListener(v -> dialog.dismiss());
        final LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        closeParams.topMargin = margin;
        column.addView(close, closeParams);

        // The column in the middle of the screen; a large font scrolls it instead of cutting it.
        final ScrollView scroller = new ScrollView(activity);
        scroller.setFillViewport(true);
        final LinearLayout middle = new LinearLayout(activity);
        middle.setGravity(Gravity.CENTER);
        middle.addView(column, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        scroller.addView(middle, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setContentView(scroller);
        final Window window = dialog.getWindow();
        if (window != null)
        {
            window.setBackgroundDrawable(new ColorDrawable(AirUi.color(activity, R.color.kq_bg)));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            raiseBrightness(window);
        }
        dialog.show();
        return dialog;
    }

    /** Shows the code of {@code link} over {@code activity}; nothing when the activity is going. */
    @Nullable
    static Dialog show(final Activity activity, final String link, @Nullable final String name)
    {
        return show(activity, link, R.string.air_you_qr_title, R.string.air_you_qr, name, R.string.air_you_qr_scan,
                    AirQrView.LEVEL);
    }

    /**
     * KHANDAQ (task 16, stage 5): the code of an appearance's link, "Export appearance" over it, no name and no words
     * under it, at error correction M (design/DESIGN.md "The link and its QR code").
     */
    @Nullable
    static Dialog showAppearance(final Activity activity, final String link)
    {
        return show(activity, link, R.string.air_appearance_export, R.string.air_appearance_export, null, 0,
                    ErrorCorrectionLevel.M);
    }

    /** Full brightness for this window while it is shown; the system restores the earlier one when it goes. */
    static void raiseBrightness(final Window window)
    {
        final WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL;
        window.setAttributes(attributes);
    }

    /**
     * The side of the full-screen code: the largest whole number of pixels a module, quiet zone included, that stands
     * in {@code room} and is no larger than {@code max}; never under {@code least}, the compact side.
     */
    static int side(final int modules, final int room, final int max, final int least)
    {
        if (modules <= 0)
        {
            return least;
        }
        final int span = modules + 2 * AirQrView.QUIET_MODULES;
        final int module = Math.max(1, Math.min(room, max) / span);
        return Math.max(least, module * span);
    }
}
