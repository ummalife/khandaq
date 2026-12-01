package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.preference.PreferenceManager;
import android.view.View;
import android.view.ViewGroup;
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

    private ThemeTransitionHelper()
    {
    }

    static void recreateWithThemeCrossfade(@NonNull final Activity activity, @NonNull final String darkModePrefValue)
    {
        captureSnapshot(activity);
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(activity);
        settings.edit().putString("dark_mode_pref", darkModePrefValue).apply();
        // KHANDAQ (inbox #108): and the next launch screen.
        LaunchTheme.tell(activity, darkModePrefValue);
        // KHANDAQ: AppCompatDelegate.setDefaultNightMode() already recreates the started activity
        // (MainActivity does NOT handle uiMode in configChanges). The previous explicit
        // activity.recreate() ran a SECOND recreate → the slow/janky double-rebuild. Let night-mode
        // do the single recreate; scheduleCrossfadeAfterCreate() still plays the crossfade after it.
        MainApplication.applyDarkModeFromPref(darkModePrefValue);
    }

    /**
     * KHANDAQ (redesign, E18): the theme segment in settings. A choice that leaves the window as it is
     * (light chosen while the system is light, say) is only stored: no recreate follows it, so a snapshot
     * taken for it would cross-fade over some later, unrelated recreate.
     */
    static void applyThemeChoice(@NonNull final Activity activity, @NonNull final String darkModePrefValue)
    {
        final boolean nightNow = HelperGeneric.is_nightmode_active(activity);
        final boolean nightNext;
        if ("1".equals(darkModePrefValue))
        {
            nightNext = true;
        }
        else if ("2".equals(darkModePrefValue))
        {
            nightNext = false;
        }
        else
        {
            nightNext = (Resources.getSystem().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
        }
        if (nightNext != nightNow)
        {
            recreateWithThemeCrossfade(activity, darkModePrefValue);
            return;
        }
        PreferenceManager.getDefaultSharedPreferences(activity).edit().putString("dark_mode_pref", darkModePrefValue).apply();
        LaunchTheme.tell(activity, darkModePrefValue);
        MainApplication.applyDarkModeFromPref(darkModePrefValue);
    }

    static void scheduleCrossfadeAfterCreate(@NonNull final Activity activity)
    {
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
