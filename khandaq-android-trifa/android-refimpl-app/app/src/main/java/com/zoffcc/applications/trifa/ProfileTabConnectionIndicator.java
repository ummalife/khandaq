package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;

import com.google.android.material.badge.BadgeDrawable;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.MainActivity.main_activity_s;
import static com.zoffcc.applications.trifa.TrifaToxService.is_tox_started;
import static com.zoffcc.applications.trifa.TrifaToxService.manually_logged_out;

/**
 * iOS-style presence dot on the Profile tab avatar: green = online, yellow = connecting (a restricted network too),
 * red = no network.
 * <p>
 * The dot and what a screen reader hears of it come from one state of our node, the one the line under your name in
 * the "you" block shows (AirNetworkActivity.stateNow), in that line's words (AirUi.networkText): Material's
 * NavigationBarItemView adds the content description of a visible badge to the tab's, and a badge without a number
 * says "New notification" by default, which this dot is not. The tab bar is hidden since the redesign
 * (MainActivity.setupBottomNavigation); the dot and its words hold for whenever it shows.
 */
final class ProfileTabConnectionIndicator
{
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    static final int COLOR_ONLINE = 0xFF2E9B4F;     // green
    static final int COLOR_CONNECTING = 0xFFE6A100;  // yellow/amber
    static final int COLOR_OFFLINE = 0xFFD7322F;     // red

    static void updateAsync()
    {
        mainHandler.post(ProfileTabConnectionIndicator::update);
    }

    /** The colour of the dot for the state of our node, the state its words say. */
    static int colorOf(final AirModel.NetworkState state)
    {
        switch (state)
        {
            case DIRECT:
            case RELAY:
                return COLOR_ONLINE;
            case OFFLINE:
                return COLOR_OFFLINE;
            case CONNECTING:
            case RESTRICTED:
            default:
                return COLOR_CONNECTING;
        }
    }

    @SuppressWarnings("RestrictedApi")
    private static void update()
    {
        final MainActivity activity = main_activity_s;
        if (activity == null || activity.isFinishing())
        {
            return;
        }

        final BottomNavigationView nav = activity.findViewById(R.id.bottom_navigation);
        if (nav == null)
        {
            return;
        }

        nav.post(() ->
        {
            try
            {
                if (!is_tox_started || manually_logged_out)
                {
                    nav.removeBadge(R.id.bottom_nav_profile);
                    return;
                }

                final AirModel.NetworkState state = AirNetworkActivity.stateNow();
                final BadgeDrawable badge = nav.getOrCreateBadge(R.id.bottom_nav_profile);
                badge.clearNumber();
                badge.setBackgroundColor(colorOf(state));
                badge.setBadgeGravity(BadgeDrawable.BOTTOM_END);
                badge.setContentDescriptionNumberless(AirUi.networkText(activity, state));
                badge.setVisible(true);
            }
            catch (Throwable ignored)
            {
            }
        });
    }
}
