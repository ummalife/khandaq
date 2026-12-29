package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.graphics.Insets;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.core.widget.TextViewCompat;

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 20, D2, docs/DESIGN-my-profile.md 4.3): your QR code full screen over My profile, so another phone
 * reads it easily: the code black on white at the largest whole-module side up to qr-max inside space-24 margins, your
 * name and "Scan to add me"; Back closes it, as the arrow of its bar does. KHANDAQ (inbox #182, Khandaq Testers
 * 06.12.2026: "at night it blinds"): the screen is no brighter by itself; Brightness under the code makes it full while
 * it is on, and a second tap gives the earlier one back. The brightness is an attribute of this dialog's own window,
 * so the system gives the earlier one back when the window goes, and the activity's window is never touched. Redesign
 * v2, the kit's "My QR code": the bar with
 * the arrow and the title on the surface, the code, the name and the words under it on the page's ground; from My
 * profile also the whole ID on its card, Copy ID and Copy link side by side, and Share profile at the foot.
 */
final class AirQrFullScreen
{
    private static final String TAG = "trifa.AirQrFullScreen";

    private AirQrFullScreen()
    {
    }

    /**
     * The code of {@code link} with {@code title} over it, {@code said} as TalkBack's name of the code, a name and
     * {@code caption} (0 for none) under it, at {@code level}; with {@code ownId}, our own code, the ID and the
     * actions of My profile under it.
     */
    @Nullable
    private static Dialog show(final Activity activity, final String link, @StringRes final int titleText,
                               @StringRes final int said, @Nullable final String name, @StringRes final int caption,
                               final ErrorCorrectionLevel level, @Nullable final String ownId)
    {
        if (activity.isFinishing() || activity.isDestroyed())
        {
            return null;
        }
        final Resources res = activity.getResources();
        final Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
        // KHANDAQ (task 18, A12b): Block screenshots covers the code as the screen under it.
        ScreenshotGuard.mark(dialog);
        // KHANDAQ (accessibility A-58): Esc of a hardware keyboard closes it as Back and the arrow of its bar do.
        AirUi.escapeIsBack(dialog);
        final int margin = res.getDimensionPixelSize(R.dimen.kq_space_24);
        final int gap = res.getDimensionPixelSize(R.dimen.kq_space_16);
        // KHANDAQ (QA 20.12.2026): our own code's page stands 16 in from the sides, as on iOS (the kit's 15), so its
        // pair of copies has room for its words; a code alone keeps its 24.
        final int inset = (ownId == null) ? margin : res.getDimensionPixelSize(R.dimen.kq_space_16);

        final LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(AirUi.color(activity, R.color.kq_surface));
        // KHANDAQ (task 56, level 4): on a person's bars the strip under the status bar is the bar of the page's bar,
        // the one under the navigation bar stays on the surface of the foot.
        final int[] custom = KqPalette.barsOf(activity);
        if (custom != null)
        {
            root.setBackground(new AirBarStrips(root, custom[KqDerive.barIndex(AirBars.BAR)],
                                                AirUi.color(activity, R.color.kq_surface)));
        }
        root.addView(bar(activity, dialog, titleText), AirScreenKit.matchWidth());

        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(inset, margin, inset, margin);

        final AirQrView code = new AirQrView(activity);
        code.setLevel(level);
        code.setText(link);
        code.setContentDescription(activity.getString(said));
        final DisplayMetrics metrics = res.getDisplayMetrics();
        final int room = Math.min(metrics.widthPixels, metrics.heightPixels) - 2 * margin;
        // KHANDAQ (QA 20.12.2026): our own code at most qr-page, as the kit's page (.id-qr-frame.big) and iOS have it:
        // on a phone of 1080 x 2400 the ID and its copies stood under the bar of Share, out of sight.
        final int most = (ownId == null) ? room : Math.min(room, res.getDimensionPixelSize(R.dimen.kq_size_qr_page));
        code.setSide(side(code.moduleCount(), most, res.getDimensionPixelSize(R.dimen.kq_size_qr_max),
                          res.getDimensionPixelSize(R.dimen.kq_size_qr_compact)));
        column.addView(code, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));

        final String shown = NameRules.sanitizeIncomingName(name);
        if (!TextUtils.isEmpty(shown))
        {
            final TextView person = AirScreenKit.pageTitle(activity, shown);
            final LinearLayout.LayoutParams personParams = AirScreenKit.matchWidth();
            personParams.topMargin = gap;
            column.addView(person, personParams);
        }
        if (caption != 0)
        {
            final TextView scan = AirScreenKit.pageBody(activity, activity.getString(caption));
            final LinearLayout.LayoutParams scanParams = AirScreenKit.matchWidth();
            scanParams.topMargin = res.getDimensionPixelSize(R.dimen.kq_space_4);
            column.addView(scan, scanParams);
        }
        // KHANDAQ (inbox #182): the brightness only by a tap, under the code and its words.
        final LinearLayout.LayoutParams brightParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brightParams.topMargin = gap;
        brightParams.gravity = Gravity.CENTER_HORIZONTAL;
        column.addView(brightness(activity, dialog), brightParams);
        if (ownId != null)
        {
            final LinearLayout.LayoutParams cardParams = AirScreenKit.matchWidth();
            cardParams.topMargin = margin;
            column.addView(AirStepKit.idCard(activity, activity.getString(R.string.profile_label_myid), ownId, null),
                           cardParams);
            final View copyId = AirScreenKit.softButton(activity, activity.getString(R.string.air_you_copy),
                                                        R.drawable.kq_ic_copy, false);
            copyId.setOnClickListener(v -> copy(root, ownId, R.string.profile_label_myid, R.string.air_you_copied));
            final View copyLink = AirScreenKit.softButton(activity, activity.getString(R.string.link_copy),
                                                          R.drawable.kq_ic_link, false);
            copyLink.setOnClickListener(v -> copy(root, link, R.string.link_copy, R.string.link_copied));
            final LinearLayout.LayoutParams rowParams = AirScreenKit.matchWidth();
            rowParams.topMargin = gap;
            // KHANDAQ (redesign v2, W7): side by side as the kit's, the labels on two lines where one is too short;
            // under the other it fell below the bar of Share, out of sight.
            pair(copyId);
            pair(copyLink);
            column.addView(AirScreenKit.buttonRowOfTwoLines(activity, copyId, copyLink), rowParams);
        }

        // The column in the middle of the page; a large font scrolls it instead of cutting it.
        final ScrollView scroller = new ScrollView(activity);
        scroller.setFillViewport(true);
        scroller.setBackgroundColor(AirUi.color(activity, R.color.kq_bg));
        final LinearLayout middle = new LinearLayout(activity);
        middle.setGravity(Gravity.CENTER);
        middle.addView(column, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                             ViewGroup.LayoutParams.WRAP_CONTENT));
        scroller.addView(middle, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(scroller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (ownId != null)
        {
            // Share profile in the bottom bar, as the kit's page has it: our link, as My profile shares it.
            final LinearLayout foot = new LinearLayout(activity);
            foot.setOrientation(LinearLayout.VERTICAL);
            final int vertical = res.getDimensionPixelSize(R.dimen.kq_space_8);
            foot.setPadding(gap, vertical, gap, vertical);
            final View share = AirScreenKit.accentButton(activity, activity.getString(R.string.link_share_profile),
                                                         R.drawable.kq_ic_share);
            share.setOnClickListener(v -> share(activity, link, name));
            foot.addView(share, AirScreenKit.matchWidth());
            root.addView(foot, AirScreenKit.matchWidth());
        }
        // Edge to edge: the bar clears the status bar and the foot the navigation bar, the surface under both.
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                                                 | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        dialog.setContentView(root);
        final Window window = dialog.getWindow();
        if (window != null)
        {
            window.setBackgroundDrawable(new ColorDrawable(AirUi.color(activity, R.color.kq_bg)));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            styleBars(window, activity);
        }
        dialog.show();
        return dialog;
    }

    @Nullable
    private static Dialog show(final Activity activity, final String link, @StringRes final int titleText,
                               @StringRes final int said, @Nullable final String name, @StringRes final int caption,
                               final ErrorCorrectionLevel level)
    {
        return show(activity, link, titleText, said, name, caption, level, null);
    }

    /**
     * Our own code over {@code activity} (My profile, Settings' profile card, New contact; nothing when the activity
     * is going): the code, then the whole ID {@code toxId} on its card, Copy ID and Copy link, and Share profile at the
     * foot, each doing what My profile's own tile does.
     */
    @Nullable
    static Dialog showOwn(final Activity activity, final String link, @Nullable final String name, final String toxId)
    {
        return show(activity, link, R.string.air_you_qr_title, R.string.air_you_qr, name, R.string.air_you_qr_scan,
                    AirQrView.LEVEL, toxId);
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

    /** The kit's bar on the surface: the arrow that closes the page (TalkBack: Close), then the title. */
    private static View bar(final Activity activity, final Dialog dialog, @StringRes final int titleText)
    {
        final Resources res = activity.getResources();
        final LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_bar_android));
        final int small = res.getDimensionPixelSize(R.dimen.kq_space_4);
        bar.setPaddingRelative(small, 0, res.getDimensionPixelSize(R.dimen.kq_space_16), 0);
        final ImageView back = new ImageView(activity);
        back.setImageResource(R.drawable.kq_ic_arrow_left);
        ImageViewCompat.setImageTintList(back, ColorStateList.valueOf(AirUi.color(activity, R.color.kq_ink)));
        back.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        final int target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
        final int pad = Math.max(0, (target - res.getDimensionPixelSize(R.dimen.kq_size_icon)) / 2);
        back.setPadding(pad, pad, pad, pad);
        back.setBackgroundResource(R.drawable.air_fg_press_veil);
        back.setContentDescription(activity.getString(R.string.air_you_qr_close));
        AirUi.markAsButton(back);
        back.setOnClickListener(v -> dialog.dismiss());
        bar.addView(back, new LinearLayout.LayoutParams(target, target));
        final TextView title = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Air_BarTitle, R.color.kq_ink);
        title.setText(titleText);
        ViewCompat.setAccessibilityHeading(title, true);
        final LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0,
                                                                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                                    1f);
        titleParams.setMarginStart(small);
        bar.addView(title, titleParams);
        // KHANDAQ (task 56, PARITY APP-15, Android level 4): on a person's bars, the bar of the screen under the page:
        // its ground, the arrow and the title in its ink, as they were in ink, the arrow on its plate. Nothing without.
        AirBars.ground(bar, activity, AirBars.BAR);
        AirBars.iconButton(back, activity, AirBars.INK);
        AirBars.text(title, activity, AirBars.INK);
        return bar;
    }

    /** The system bars on the surface over the page, their icons dark in a light theme, as AirScreenActivity's. */
    @SuppressWarnings("deprecation")
    private static void styleBars(final Window window, final Context context)
    {
        WindowCompat.setDecorFitsSystemWindows(window, false);
        final int ground = AirUi.color(context, R.color.kq_surface);
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        final boolean night = HelperGeneric.is_nightmode_active(context);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(!night);
        bars.setAppearanceLightNavigationBars(!night);
        // KHANDAQ (task 56, level 4): on a person's bars the status bar takes the bar of the page's bar, its icons the
        // bar's side whatever the mode.
        final int[] custom = KqPalette.barsOf(context);
        if (custom != null)
        {
            final int bar = custom[KqDerive.barIndex(AirBars.BAR)];
            window.setStatusBarColor(bar);
            bars.setAppearanceLightStatusBars(AirBars.light(bar));
        }
    }

    /** Copies {@code text}; Android 13 and later show their own note of a copy, before it the page says it. */
    private static void copy(final View root, final String text, @StringRes final int label,
                             @StringRes final int copied)
    {
        final Context context = root.getContext();
        try
        {
            final ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null)
            {
                return;
            }
            clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(label), text));
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "copy:EE:" + e.getClass().getSimpleName());
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        {
            AirToast.show(root, context.getString(copied));
        }
        else
        {
            root.announceForAccessibility(context.getString(copied));
        }
    }

    /**
     * Our link to another app, in the words My profile's Share profile sends; KHANDAQ (task 46): with the preview of
     * LinkShare, our name and our tile.
     */
    private static void share(final Activity activity, final String link, @Nullable final String name)
    {
        LinkShare.own(activity, link, name, activity.getString(R.string.link_share_profile));
    }

    /**
     * KHANDAQ (QA 20.12.2026): Copy ID or Copy link as one of the kit's pair of actions (.id-actions .id-act): its
     * words smaller than a single action's (caption at the label's weight, the kit's 0.885 em) and its sides narrower
     * (space-8, the kit's 7), so the Russian Copy link stands on one line in its half on a phone 411 wide; two lines
     * where one is short.
     */
    private static void pair(final View button)
    {
        final Resources res = button.getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_8);
        button.setPaddingRelative(side, button.getPaddingTop(), side, button.getPaddingBottom());
        if (button instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) button;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View child = group.getChildAt(i);
                if (child instanceof TextView)
                {
                    TextViewCompat.setTextAppearance((TextView) child, R.style.TextAppearance_KQ_Air_CaptionMedium);
                }
            }
        }
    }

    /**
     * KHANDAQ (inbox #182): Brightness, a button that turns full brightness on and off for this page (setBrightness),
     * a switch for TalkBack (on or off); off as the page opens.
     */
    private static View brightness(final Activity activity, final Dialog dialog)
    {
        final View button = AirScreenKit.softButton(activity, activity.getString(R.string.air_wallpaper_brightness),
                                                    R.drawable.kq_ic_sun, false);
        ViewCompat.setAccessibilityDelegate(button, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setCheckable(true);
                info.setChecked(host.isSelected());
            }
        });
        button.setOnClickListener(brightnessTap(dialog));
        return button;
    }

    /**
     * A tap of Brightness: full brightness on the dialog's window, or the system's own again, and the button selected
     * while it is full. KHANDAQ (accessibility, APP-13 a6; docs/SPOKEN.md section 4): no event of its own goes to a
     * screen reader; the system's event of the click, which comes after it, finds the switch turned, on or off. The
     * tap sent a second event of a click besides it.
     */
    static View.OnClickListener brightnessTap(final Dialog dialog)
    {
        return v -> {
            final Window window = dialog.getWindow();
            if (window == null)
            {
                return;
            }
            final boolean full = !v.isSelected();
            setBrightness(window, full);
            v.setSelected(full);
        };
    }

    /**
     * Full brightness for this window while {@code full}, else the system's own again; the system restores the earlier
     * one when the window goes.
     */
    static void setBrightness(final Window window, final boolean full)
    {
        final WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.screenBrightness = full ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                                           : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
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
