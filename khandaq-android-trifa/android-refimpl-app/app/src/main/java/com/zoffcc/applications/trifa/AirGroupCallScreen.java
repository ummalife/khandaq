package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * KHANDAQ (redesign v2, C07; W6, 17.12.2026): a group's live video as the kit's group call, on the whole screen: the
 * screen (activity_group_message_list.xml, ngc_video_view_container) is a layer over the whole chat, its header, its
 * log and its composer, which stay as they are under it: nothing of the chat is hidden or put back, so what changes
 * under it while it shows (the band of a lost network, the line of who types) is right when it goes. While it shows,
 * neither a touch nor TalkBack nor the keyboard's focus reaches the chat; the system bars take the call's ground with
 * light icons, and the chat styles them again its own way when it goes. Over the tiles the group's name and the time
 * since the video started. Minimise and Back give the chat back while the video goes on; the chat's video item brings
 * the screen again. What the video sends, decodes and plays is GroupMessageListActivity's.
 */
final class AirGroupCallScreen
{
    /** The chat's own way of styling the window's bars and ground (AirChatPanel.styleWindow), run as the screen goes. */
    interface ChatLook
    {
        void apply(View chatRoot);
    }

    private static final long TICK_MS = 1000L;

    private final Activity activity;
    private final View screen;
    /** The chat's layout under the screen, the child of the window's content that held the screen. */
    @Nullable
    private final View chatRoot;
    private final ChatLook chatLook;
    @Nullable
    private final TextView title;
    @Nullable
    private final TextView timer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean shown = false;
    /** When the video started (the clock of the device since boot), 0 before. */
    private long startedAt = 0L;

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

    /**
     * Takes the screen out of the chat's layout and lays it over the whole window's content, above the chat, as tall
     * and wide as it, with the chat's insets of the system bars (followed while it shows); it takes every touch.
     */
    AirGroupCallScreen(final Activity activity, final View screen, final ChatLook chatLook)
    {
        this.activity = activity;
        this.screen = screen;
        this.chatLook = chatLook;
        this.chatRoot = rootOf(activity, screen);
        this.title = screen.findViewById(R.id.ngc_video_group_name);
        this.timer = screen.findViewById(R.id.ngc_video_timer);
        final View content = activity.findViewById(android.R.id.content);
        if ((content instanceof ViewGroup) && (screen.getParent() != content))
        {
            final ViewParent parent = screen.getParent();
            if (parent instanceof ViewGroup)
            {
                ((ViewGroup) parent).removeView(screen);
            }
            ((ViewGroup) content).addView(screen, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                                ViewGroup.LayoutParams.MATCH_PARENT));
        }
        screen.setClickable(true);
        if (chatRoot != null)
        {
            chatRoot.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (shown)
                {
                    followInsets();
                }
            });
        }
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

    /** The screen over the chat with the group's name; nothing more when it shows already. */
    void show(final CharSequence groupName)
    {
        if (title != null)
        {
            title.setText(groupName);
        }
        screen.setVisibility(View.VISIBLE);
        screen.bringToFront();
        if (shown)
        {
            return;
        }
        shown = true;
        followInsets();
        shutChat(true);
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
        shutChat(false);
        if (chatRoot != null)
        {
            chatLook.apply(chatRoot);
        }
    }

    /**
     * While the screen shows, the chat under it takes no TalkBack (its views are left out of the tree) and no focus
     * (the keyboard goes with the focus it had); after, both are the chat's again, as a layout has them by default.
     */
    private void shutChat(final boolean shut)
    {
        if (!(chatRoot instanceof ViewGroup))
        {
            return;
        }
        final ViewGroup chat = (ViewGroup) chatRoot;
        final View focused = shut ? chat.findFocus() : null;
        // Blocked first, so the focus that goes cannot land in the chat again.
        chat.setDescendantFocusability(shut ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (focused != null)
        {
            final InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(
                    Context.INPUT_METHOD_SERVICE);
            if (keyboard != null)
            {
                keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
            }
            focused.clearFocus();
        }
        chat.setImportantForAccessibility(shut ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                               : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    /** The screen keeps out of the system bars as the chat does (its padding is the bars' insets, edge to edge). */
    private void followInsets()
    {
        if (chatRoot == null)
        {
            return;
        }
        if ((screen.getPaddingLeft() != chatRoot.getPaddingLeft()) || (screen.getPaddingTop() != chatRoot.getPaddingTop())
            || (screen.getPaddingRight() != chatRoot.getPaddingRight())
            || (screen.getPaddingBottom() != chatRoot.getPaddingBottom()))
        {
            screen.setPadding(chatRoot.getPaddingLeft(), chatRoot.getPaddingTop(), chatRoot.getPaddingRight(),
                              chatRoot.getPaddingBottom());
        }
    }

    /**
     * The system bars on the call's ground with light icons, as the call screen has them: the screen's own ground
     * (?attr/kqCallGround in its layout).
     */
    @SuppressWarnings("deprecation")
    private void callBars()
    {
        final Window window = activity.getWindow();
        final Drawable ground = screen.getBackground();
        if (ground instanceof ColorDrawable)
        {
            window.setStatusBarColor(((ColorDrawable) ground).getColor());
            window.setNavigationBarColor(((ColorDrawable) ground).getColor());
        }
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(false);
        bars.setAppearanceLightNavigationBars(false);
    }

    /** The layout of the activity that holds the screen: the child of the window's content on the screen's way up. */
    @Nullable
    private static View rootOf(final Activity activity, final View view)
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
