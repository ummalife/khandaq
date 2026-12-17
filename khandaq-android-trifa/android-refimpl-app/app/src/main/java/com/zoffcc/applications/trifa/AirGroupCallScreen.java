package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.widget.TextView;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * KHANDAQ (redesign v2, C07; W6, 17.12.2026): a group's live video as the kit's group call, on the whole screen: the
 * screen (activity_group_message_list.xml, ngc_video_view_container) takes the place of the chat's header, its log
 * and its composer while it shows, the system bars on the call's ground with light icons, the group's name and the
 * time since the video started over the tiles. Minimise and Back give the chat back while the video goes on; the
 * chat's video item brings the screen again. What the video sends, decodes and plays is GroupMessageListActivity's.
 */
final class AirGroupCallScreen
{
    private static final long TICK_MS = 1000L;

    private final Activity activity;
    private final View screen;
    @Nullable
    private final TextView title;
    @Nullable
    private final TextView timer;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** The views the screen hid, each with its visibility before. */
    private final List<View> hidden = new ArrayList<>();
    private final List<Integer> hiddenWas = new ArrayList<>();
    private boolean shown = false;
    /** When the video started (the clock of the device since boot), 0 before. */
    private long startedAt = 0L;
    private int statusBarWas;
    private int navigationBarWas;
    private boolean lightStatusWas;
    private boolean lightNavigationWas;
    @Nullable
    private Drawable rootBackgroundWas = null;

    private final Runnable tick = new Runnable()
    {
        @Override
        public void run()
        {
            showTime();
            if (shown)
            {
                main.postDelayed(this, TICK_MS);
            }
        }
    };

    AirGroupCallScreen(final Activity activity, final View screen)
    {
        this.activity = activity;
        this.screen = screen;
        this.title = screen.findViewById(R.id.ngc_video_group_name);
        this.timer = screen.findViewById(R.id.ngc_video_timer);
    }

    /** The video starts: its clock from now. */
    void started()
    {
        startedAt = SystemClock.elapsedRealtime();
    }

    /** The video stopped: no clock until it starts again. */
    void stopped()
    {
        startedAt = 0L;
    }

    boolean isShown()
    {
        return shown;
    }

    /** The screen over the chat with the group's name; nothing when it shows already. */
    void show(final CharSequence groupName)
    {
        if (title != null)
        {
            title.setText(groupName);
        }
        screen.setVisibility(View.VISIBLE);
        if (shown)
        {
            return;
        }
        shown = true;
        hideTheRest();
        callBars();
        main.removeCallbacks(tick);
        tick.run();
    }

    /** The chat again, the video going on behind it; nothing when the screen does not show. */
    void hide()
    {
        screen.setVisibility(View.GONE);
        if (!shown)
        {
            return;
        }
        shown = false;
        main.removeCallbacks(tick);
        for (int i = 0; i < hidden.size(); i++)
        {
            hidden.get(i).setVisibility(hiddenWas.get(i));
        }
        hidden.clear();
        hiddenWas.clear();
        chatBars();
    }

    /**
     * Every view beside the screen and beside each of the layouts around it, up to the content of the window, goes
     * for as long as the screen shows: the chat's header, its log, its composer and what stands between them.
     */
    private void hideTheRest()
    {
        View child = screen;
        ViewParent parent = screen.getParent();
        final View content = activity.findViewById(android.R.id.content);
        while ((parent instanceof ViewGroup) && (child != content))
        {
            final ViewGroup group = (ViewGroup) parent;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View other = group.getChildAt(i);
                if ((other != child) && (other.getVisibility() != View.GONE))
                {
                    hidden.add(other);
                    hiddenWas.add(other.getVisibility());
                    other.setVisibility(View.GONE);
                }
            }
            if (group == content)
            {
                break;
            }
            child = group;
            parent = group.getParent();
        }
    }

    /** The system bars on the call's ground with light icons, as the call screen has them, the chat's kept. */
    @SuppressWarnings("deprecation")
    private void callBars()
    {
        final Window window = activity.getWindow();
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        statusBarWas = window.getStatusBarColor();
        navigationBarWas = window.getNavigationBarColor();
        lightStatusWas = bars.isAppearanceLightStatusBars();
        lightNavigationWas = bars.isAppearanceLightNavigationBars();
        final View root = rootOf(screen);
        rootBackgroundWas = (root == null) ? null : root.getBackground();
        final int ground = AirUi.color(activity, R.color.kq_call_ground);
        window.setStatusBarColor(ground);
        window.setNavigationBarColor(ground);
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);
        if (root != null)
        {
            root.setBackgroundColor(ground);
        }
    }

    @SuppressWarnings("deprecation")
    private void chatBars()
    {
        final Window window = activity.getWindow();
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        window.setStatusBarColor(statusBarWas);
        window.setNavigationBarColor(navigationBarWas);
        bars.setAppearanceLightStatusBars(lightStatusWas);
        bars.setAppearanceLightNavigationBars(lightNavigationWas);
        final View root = rootOf(screen);
        if (root != null)
        {
            root.setBackground(rootBackgroundWas);
        }
    }

    /** The layout of the activity, the child of the window's content that holds the screen. */
    @Nullable
    private View rootOf(final View view)
    {
        final View content = activity.findViewById(android.R.id.content);
        View child = view;
        ViewParent parent = view.getParent();
        while (parent instanceof View)
        {
            if (parent == content)
            {
                return child;
            }
            child = (View) parent;
            parent = parent.getParent();
        }
        return null;
    }

    private void showTime()
    {
        if (timer == null)
        {
            return;
        }
        final String time = clock(startedAt, SystemClock.elapsedRealtime());
        timer.setText(time.isEmpty() ? "" : AirUi.localDigits(activity, time));
    }

    /** The time since the video started, "0:07", "4:12", "1:02:03"; "" before it starts. */
    static String clock(final long startedAt, final long now)
    {
        if (startedAt <= 0L)
        {
            return "";
        }
        return HelperCall.callDuration(Math.max(0L, now - startedAt) / 1000L);
    }
}
