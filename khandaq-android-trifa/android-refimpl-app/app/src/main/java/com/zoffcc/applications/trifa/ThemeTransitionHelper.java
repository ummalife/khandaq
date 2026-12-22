package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Telegram-style theme switch: snapshot of the current UI, recreate with new night mode,
 * then crossfade the snapshot away over the freshly themed activity.
 */
final class ThemeTransitionHelper
{
    private static final long CROSSFADE_MS = 350L;

    @Nullable
    private static Bitmap pendingSnapshot;
    private static boolean pendingCrossfade;
    /**
     * KHANDAQ (task 16, stage 2b, design/DESIGN.md "Performance"): in a debug build, when the activity was asked to be
     * made again and for what (a mode or a theme); its first frame logs the time it took (tag KqThemeTiming).
     */
    private static long remakeAskedAt = 0L;
    @Nullable
    private static String remakeKind = null;

    private ThemeTransitionHelper()
    {
    }

    static void recreateWithThemeCrossfade(@NonNull final Activity activity, @NonNull final String darkModePrefValue)
    {
        recreateWithThemeCrossfade(activity, darkModePrefValue, null);
    }

    /**
     * KHANDAQ (accessibility A-22, 22.12.2026): every remake of this helper says which control the screen made again
     * gives the focus back to, {@code focusKey} (AirFocusKeep), or none; a remake without one keeps none.
     */
    private static void recreateWithThemeCrossfade(@NonNull final Activity activity,
                                                   @NonNull final String darkModePrefValue,
                                                   @Nullable final String focusKey)
    {
        timeRemake("mode");
        captureSnapshot(activity);
        AirFocusKeep.keepAcrossRemake(focusKey);
        // KHANDAQ (task 16, stage 2): the choice is the open profile's (ProfileAppearance), and the launch screen
        // follows the system whatever it is.
        // KHANDAQ: AppCompatDelegate.setDefaultNightMode() already recreates the started activity
        // (MainActivity does NOT handle uiMode in configChanges). The previous explicit
        // activity.recreate() ran a SECOND recreate → the slow/janky double-rebuild. Let night-mode
        // do the single recreate; scheduleCrossfadeAfterCreate() still plays the crossfade after it.
        ProfileAppearance.choose(darkModePrefValue);
    }

    /**
     * KHANDAQ (task 16, stage 4): the activity made again in what was chosen that no recreate of AppCompat follows
     * (the interface size, KqInterfaceSize), under the same cross-fade as a new theme.
     */
    static void recreateWithCrossfade(@NonNull final Activity activity)
    {
        recreateWithCrossfade(activity, null);
    }

    /** The same, the focus given back to the control with {@code focusKey} (AirFocusKeep) in the screen made again. */
    static void recreateWithCrossfade(@NonNull final Activity activity, @Nullable final String focusKey)
    {
        timeRemake("theme");
        captureSnapshot(activity);
        AirFocusKeep.keepAcrossRemake(focusKey);
        activity.recreate();
    }

    /**
     * KHANDAQ (redesign, E18): the theme segment in settings. A choice that leaves the window as it is
     * (light chosen while the system is light, say) is only stored: no recreate follows it, so a snapshot
     * taken for it would cross-fade over some later, unrelated recreate.
     */
    static void applyThemeChoice(@NonNull final Activity activity, @NonNull final String darkModePrefValue)
    {
        applyThemeChoice(activity, darkModePrefValue, null);
    }

    /** The same, the focus given back to the control with {@code focusKey} when the activity is made again. */
    static void applyThemeChoice(@NonNull final Activity activity, @NonNull final String darkModePrefValue,
                                 @Nullable final String focusKey)
    {
        if (nightOf(darkModePrefValue) != HelperGeneric.is_nightmode_active(activity))
        {
            recreateWithThemeCrossfade(activity, darkModePrefValue, focusKey);
            return;
        }
        ProfileAppearance.choose(darkModePrefValue);
    }

    /**
     * KHANDAQ (task 16, stage 2b, part 2): Restore default appearance. The mode it leaves is put in force; the activity
     * is made again under the cross-fade once, by AppCompat when the mode turns the window to the other side, by
     * itself otherwise (the theme, black, the text settings).
     */
    static void remakeInChoice(@NonNull final Activity activity, @NonNull final String darkModePrefValue)
    {
        remakeInChoice(activity, darkModePrefValue, null);
    }

    /** The same, the focus given back to the control with {@code focusKey} in the activity made again. */
    static void remakeInChoice(@NonNull final Activity activity, @NonNull final String darkModePrefValue,
                               @Nullable final String focusKey)
    {
        if (nightOf(darkModePrefValue) != HelperGeneric.is_nightmode_active(activity))
        {
            recreateWithThemeCrossfade(activity, darkModePrefValue, focusKey);
            return;
        }
        ProfileAppearance.choose(darkModePrefValue);
        recreateWithCrossfade(activity, focusKey);
    }

    /** Whether a dark_mode_pref value draws dark now: "1" dark, "2" light, anything else as the system. */
    private static boolean nightOf(@NonNull final String darkModePrefValue)
    {
        if ("1".equals(darkModePrefValue))
        {
            return true;
        }
        if ("2".equals(darkModePrefValue))
        {
            return false;
        }
        return (Resources.getSystem().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
               == Configuration.UI_MODE_NIGHT_YES;
    }

    static void scheduleCrossfadeAfterCreate(@NonNull final Activity activity)
    {
        logFirstFrame(activity);
        if (!pendingCrossfade || pendingSnapshot == null)
        {
            return;
        }
        // KHANDAQ (inbox #12, 27.11): the snapshot covers the new window before its first frame, and only its fade
        // waits for that frame. With both posted, the first frame came in the new theme and the next one in the old,
        // under the snapshot, before the fade: every switch flashed new, old, then faded to new.
        final Runnable fade = coverWithSnapshot(activity);
        if (fade != null)
        {
            activity.getWindow().getDecorView().post(fade);
        }
    }

    private static void timeRemake(@NonNull final String kind)
    {
        if (BuildConfig.DEBUG)
        {
            remakeAskedAt = SystemClock.elapsedRealtime();
            remakeKind = kind;
        }
    }

    /** The time from the request to the first frame of the activity made again, once, in a debug build. */
    private static void logFirstFrame(@NonNull final Activity activity)
    {
        if (!BuildConfig.DEBUG || remakeKind == null)
        {
            return;
        }
        final String kind = remakeKind;
        final long asked = remakeAskedAt;
        remakeKind = null;
        final View decor = activity.getWindow().getDecorView();
        decor.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener()
        {
            private boolean logged = false;

            @Override
            public void onDraw()
            {
                if (logged)
                {
                    return;
                }
                logged = true;
                Log.i("KqThemeTiming", kind + " " + (SystemClock.elapsedRealtime() - asked) + " ms");
                // A listener cannot leave the observer while it draws.
                decor.post(() -> decor.getViewTreeObserver().removeOnDrawListener(this));
            }
        });
    }

    private static void captureSnapshot(@NonNull final Activity activity)
    {
        clearPendingSnapshot();
        try
        {
            final View decor = activity.getWindow().getDecorView();
            final int width = decor.getWidth();
            final int height = decor.getHeight();
            if (width <= 0 || height <= 0)
            {
                pendingCrossfade = false;
                return;
            }

            final Bitmap snapshot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            final Canvas canvas = new Canvas(snapshot);
            decor.draw(canvas);
            pendingSnapshot = snapshot;
            pendingCrossfade = true;
        }
        catch (Exception ignored)
        {
            pendingCrossfade = false;
            clearPendingSnapshot();
        }
    }

    /** The old window's snapshot laid over the new one at once; returns its fade, or null when there is none. */
    @Nullable
    private static Runnable coverWithSnapshot(@NonNull final Activity activity)
    {
        if (!pendingCrossfade || pendingSnapshot == null || pendingSnapshot.isRecycled())
        {
            clearPendingSnapshot();
            pendingCrossfade = false;
            return null;
        }

        pendingCrossfade = false;
        final Bitmap snapshot = pendingSnapshot;
        pendingSnapshot = null;

        if (!(activity.getWindow().getDecorView() instanceof ViewGroup))
        {
            snapshot.recycle();
            return null;
        }

        final ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        final ImageView overlay = new ImageView(activity);
        overlay.setScaleType(ImageView.ScaleType.FIT_XY);
        overlay.setImageBitmap(snapshot);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overlay.setContentDescription(activity.getString(R.string.theme_toggle_accessibility));

        decor.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        return () -> fadeOut(activity, decor, overlay, snapshot);
    }

    private static void fadeOut(@NonNull final Activity activity, @NonNull final ViewGroup decor,
                                @NonNull final ImageView overlay, @NonNull final Bitmap snapshot)
    {
        final ValueAnimator animator = ValueAnimator.ofFloat(1f, 0f);
        // Reduced motion: the window still changes with a fade, only a short one.
        animator.setDuration(AirUi.reducedMotion()
                             ? Math.min(CROSSFADE_MS, activity.getResources().getInteger(R.integer.kq_dur_reduced_max))
                             : CROSSFADE_MS);
        animator.setInterpolator(new DecelerateInterpolator(1.5f));
        animator.addUpdateListener(animation ->
        {
            final float alpha = (float) animation.getAnimatedValue();
            overlay.setAlpha(alpha);
        });
        animator.addListener(new AnimatorListenerAdapter()
        {
            @Override
            public void onAnimationEnd(final Animator animation)
            {
                try
                {
                    decor.removeView(overlay);
                }
                catch (Exception ignored)
                {
                }
                overlay.setImageBitmap(null);
                snapshot.recycle();
            }

            @Override
            public void onAnimationCancel(final Animator animation)
            {
                onAnimationEnd(animation);
            }
        });
        animator.start();
    }

    private static void clearPendingSnapshot()
    {
        if (pendingSnapshot != null && !pendingSnapshot.isRecycled())
        {
            pendingSnapshot.recycle();
        }
        pendingSnapshot = null;
    }
}
