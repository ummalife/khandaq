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
 * <p>
 * W7 (17.12.2026), the kit's frames `minimized` and `ended`: while the video goes on behind the chat, the chat's strip
 * under its header (ngc_call_strip) says "In call" and the time, a tap on it brings the call back (the activity's);
 * it goes as the call shows or the video stops. After your End the layer shows the call's end instead of the call
 * (ngc_call_ended: the group, "Call ended", the length, Back to chat), over the chat as the call was, until Back to
 * chat or Back. The strip and the end are optional: a layout without them has the call alone.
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
    /** The chat's strip of a call behind it, and its words; null in a layout without it. */
    @Nullable
    private final View strip;
    @Nullable
    private final TextView stripText;
    /** The call's end, a layer over the chat as the call is; null in a layout without it. */
    @Nullable
    private final View ended;
    @Nullable
    private final TextView endedGroup;
    @Nullable
    private final TextView endedLength;
    /** The end's own sides (its layout's), kept inside the bars' insets. */
    private final int endSide;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** The layer is over the chat: the call or its end. */
    private boolean shown = false;
    /** The layer shows the call's end, not the call. */
    private boolean showingEnd = false;
    /** When the video started (the clock of the device since boot), 0 before. */
    private long startedAt = 0L;

    private final Runnable tick = new Runnable()
    {
        @Override
        public void run()
        {
            showTime();
            if ((shown && !showingEnd) || stripShown())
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
        this.strip = activity.findViewById(R.id.ngc_call_strip);
        this.stripText = (strip == null) ? null : strip.findViewById(R.id.ngc_call_strip_text);
        this.ended = activity.findViewById(R.id.ngc_call_ended);
        this.endedGroup = (ended == null) ? null : ended.findViewById(R.id.ngc_call_ended_group);
        this.endedLength = (ended == null) ? null : ended.findViewById(R.id.ngc_call_ended_length);
        this.endSide = (ended == null) ? 0 : ended.getPaddingLeft();
        final View content = activity.findViewById(android.R.id.content);
        layOver(content, screen);
        if (ended != null)
        {
            layOver(content, ended);
            ended.setClickable(true);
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

    /** The video stopped: no clock until it starts again, and no strip. */
    void stopped()
    {
        startedAt = 0L;
        showStrip(false);
    }

    /** The layer is over the chat: the call, or its end. */
    boolean isShown()
    {
        return shown;
    }

    /** The layer shows the call's end. */
    boolean isShowingEnd()
    {
        return shown && showingEnd;
    }

    /** The seconds since the video started; 0 before. */
    long seconds()
    {
        return (startedAt <= 0L) ? 0L : (Math.max(0L, SystemClock.elapsedRealtime() - startedAt) / 1000L);
    }

    /** The screen over the chat with the group's name; nothing more when it shows already. */
    void show(final CharSequence groupName)
    {
        if (title != null)
        {
            title.setText(groupName);
        }
        showingEnd = false;
        if (ended != null)
        {
            ended.setVisibility(View.GONE);
        }
        screen.setVisibility(View.VISIBLE);
        screen.bringToFront();
        showStrip(false);
        cover();
    }

    /**
     * After your End (the video has stopped): the call's end over the chat in place of the call, the group's name and
     * the call's length; the call alone where the layout has no end.
     */
    void showEnded(final CharSequence groupName, final long lengthSeconds)
    {
        if (ended == null)
        {
            hide();
            return;
        }
        if (endedGroup != null)
        {
            endedGroup.setText(groupName);
        }
        if (endedLength != null)
        {
            endedLength.setText(activity.getString(R.string.air_call_duration,
                                                   AirUi.localDigits(activity, HelperCall.callDuration(
                                                           Math.max(0L, lengthSeconds)))));
        }
        showingEnd = true;
        screen.setVisibility(View.GONE);
        ended.setVisibility(View.VISIBLE);
        ended.bringToFront();
        showStrip(false);
        cover();
    }

    /** The layer over the chat, the chat shut under it; nothing more when it is there already. */
    private void cover()
    {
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

    /** The chat again, the video (if any) going on behind it with the strip; nothing when the layer does not show. */
    void hide()
    {
        screen.setVisibility(View.GONE);
        if (ended != null)
        {
            ended.setVisibility(View.GONE);
        }
        if (!shown)
        {
            return;
        }
        shown = false;
        showingEnd = false;
        main.removeCallbacks(tick);
        shutChat(false);
        if (chatRoot != null)
        {
            chatLook.apply(chatRoot);
        }
        showStrip(startedAt > 0L);
        if (stripShown())
        {
            tick.run();
        }
    }

    private boolean stripShown()
    {
        return (strip != null) && (strip.getVisibility() == View.VISIBLE);
    }

    private void showStrip(final boolean show)
    {
        if (strip == null)
        {
            return;
        }
        strip.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show && !shown)
        {
            main.removeCallbacks(tick);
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

    /** The layer keeps out of the system bars as the chat does (its padding is the bars' insets, edge to edge). */
    private void followInsets()
    {
        if (chatRoot == null)
        {
            return;
        }
        followInsets(screen);
        if (ended != null)
        {
            // The end keeps its own sides inside the bars' insets.
            ended.setPadding(chatRoot.getPaddingLeft() + endSide, chatRoot.getPaddingTop(),
                             chatRoot.getPaddingRight() + endSide, chatRoot.getPaddingBottom());
        }
    }

    private void followInsets(final View layer)
    {
        if ((layer.getPaddingLeft() != chatRoot.getPaddingLeft()) || (layer.getPaddingTop() != chatRoot.getPaddingTop())
            || (layer.getPaddingRight() != chatRoot.getPaddingRight())
            || (layer.getPaddingBottom() != chatRoot.getPaddingBottom()))
        {
            layer.setPadding(chatRoot.getPaddingLeft(), chatRoot.getPaddingTop(), chatRoot.getPaddingRight(),
                             chatRoot.getPaddingBottom());
        }
    }

    /** The layer taken out of the chat's layout and laid over the whole window's content, above the chat. */
    private static void layOver(final View content, final View layer)
    {
        if ((content instanceof ViewGroup) && (layer.getParent() != content))
        {
            final ViewParent parent = layer.getParent();
            if (parent instanceof ViewGroup)
            {
                ((ViewGroup) parent).removeView(layer);
            }
            ((ViewGroup) content).addView(layer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                               ViewGroup.LayoutParams.MATCH_PARENT));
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
        final String time = clock(startedAt, SystemClock.elapsedRealtime());
        final String text = time.isEmpty() ? "" : AirUi.localDigits(activity, time);
        if (timer != null)
        {
            timer.setText(text);
        }
        if (stripText != null)
        {
            final String inCall = activity.getString(R.string.air_call_in_call);
            stripText.setText(stripWords(inCall, text));
            stripText.setContentDescription(stripSpoken(inCall, text, SpokenJoin.of(activity)));
        }
    }

    /** The strip's words: "In call", the app's separator and the time; the words alone before the clock starts. */
    static String stripWords(final String inCall, final String time)
    {
        return time.isEmpty() ? inCall : (inCall + AirForward.DOT + time);
    }

    /**
     * What TalkBack says of the strip's words: the words and the time, not the dot between them, but the separator of
     * the language ({@code join}).
     */
    static String stripSpoken(final String inCall, final String time, final SpokenJoin join)
    {
        return time.isEmpty() ? inCall : (inCall + join.parts + time);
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
