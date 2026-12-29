package com.zoffcc.applications.trifa;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.TypedValue;
import android.view.FocusFinder;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import org.khandaq.messenger.R;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (task 26): what a circle shows while it records and in its preview (docs/VIDEO-MESSAGES.md section 1): over
 * the dimmed conversation, the live picture in a circle in the middle, as large as fits and at most 320 dp across, the
 * front camera's mirrored as a mirror is (the file is not); a progress ring around it that fills in a minute, in
 * {@code accent}, 3 wide; in the field's row a red dot that does not blink and the time in tabular figures, then "Slide
 * to cancel" while it is held, or Cancel (the trash glyph), Switch camera and Stop once locked. The preview plays the
 * circle with sound, looping, with Delete and Send; a tap on the circle pauses it and the next plays it on (task 47).
 * Every button has its words for the screen reader.
 */
final class CircleOverlay extends FrameLayout
{
    /** The largest the live circle gets. */
    static final int LIVE_MAX_DP = 320;
    /** Between the circle and its ring. */
    static final int RING_GAP_DP = 4;
    private static final int DOT_DP = 8;
    private static final int BUTTON_DP = 48;

    /** What the buttons do: the recorder's work. */
    interface Actions
    {
        void stop();

        void cancel();

        void switchCamera();

        void send();

        void delete();
    }

    private final Actions actions;
    private final FrameLayout box;
    private final FrameLayout round;
    private final TextureView live;
    private final CircleRingView ring;
    private final LinearLayout row;
    private final View dot;
    private final TextView time;
    private final TextView slide;
    private final ImageButton cancel;
    private final ImageButton switchCamera;
    private final ImageButton stop;
    private final ImageButton delete;
    private final ImageButton send;
    private final View spacer;
    @Nullable
    private TextureView playerView;
    @Nullable
    private ExoPlayer player;
    private long shownSecond = -1L;
    /**
     * The conversation's button the overlay comes over, the camera's (R.id.ml_button_recaudio), which started the
     * circle: its focus goes to Stop as the circle locks, and a focus in the overlay comes back to it as it goes.
     */
    @Nullable
    private View covered;
    /**
     * KHANDAQ (accessibility, APP-13 a7): the views of the conversation under the overlay, out of what TalkBack reads
     * since the circle locked, each with the value it had; none while the conversation is read.
     */
    private final Map<View, Integer> hiddenUnder = new LinkedHashMap<>();
    /**
     * KHANDAQ (accessibility, APP-13 a8): placeKeyFocus placed a keyboard's focus in the overlay as the window left
     * touch mode, for the key that took it out, until the main thread is free again.
     */
    private boolean placedByKey;
    /** KHANDAQ (APP-13 a8): the window leaves touch mode, at a key of a keyboard (placeKeyFocus). */
    private final ViewTreeObserver.OnTouchModeChangeListener touchModeLeft = inTouchMode -> {
        if (!inTouchMode)
        {
            placeKeyFocus();
        }
    };

    /** Shows it over {@code activity}'s content, held or locked. */
    static CircleOverlay show(final Activity activity, final Actions actions, final boolean locked)
    {
        final ViewGroup content = activity.findViewById(android.R.id.content);
        final CircleOverlay overlay = new CircleOverlay(activity, actions);
        overlay.setId(R.id.circle_overlay);
        content.addView(overlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        overlay.placeRow(activity, content);
        overlay.covered = activity.findViewById(R.id.ml_button_recaudio);
        if (locked)
        {
            overlay.setLocked();
        }
        else
        {
            overlay.setHeld();
        }
        return overlay;
    }

    @SuppressLint("ClickableViewAccessibility")
    CircleOverlay(final Context context, final Actions actions)
    {
        super(context);
        this.actions = actions;
        setBackgroundColor(AirUi.color(context, R.color.kq_scrim));
        // The conversation under it takes no touch while it stands.
        setClickable(true);
        setOnTouchListener((v, ev) -> true);
        // KHANDAQ (accessibility, APP-13 a8): itself it takes no keyboard's focus, its controls do. Clickable, it was
        // focusable as any clickable view is since Android 8, and Tab stood on the whole overlay before its controls.
        setFocusable(false);

        box = new FrameLayout(context);
        round = new FrameLayout(context);
        round.setOutlineProvider(CircleRingView.ROUND);
        round.setClipToOutline(true);
        round.setBackgroundColor(AirUi.color(context, R.color.kq_fixed_black));
        live = new TextureView(context);
        live.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        round.addView(live, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        ring = new CircleRingView(context);
        ring.setColor(AirUi.color(context, R.color.kq_accent));
        box.addView(round, new LayoutParams(0, 0, Gravity.CENTER));
        box.addView(ring, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(box, new LayoutParams(0, 0, Gravity.CENTER));

        row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(AirUi.color(context, R.color.kq_surface));
        final int pad = dp(12);
        row.setPadding(pad, 0, pad, 0);
        dot = new View(context);
        final GradientDrawable red = new GradientDrawable();
        red.setShape(GradientDrawable.OVAL);
        red.setColor(AirUi.color(context, R.color.kq_danger));
        dot.setBackground(red);
        dot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        final LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(DOT_DP), dp(DOT_DP));
        dotParams.setMarginEnd(dp(8));
        row.addView(dot, dotParams);
        time = new TextView(context);
        time.setTextAppearance(R.style.TextAppearance_KQ_Body);
        time.setTextColor(AirUi.color(context, R.color.kq_ink));
        time.setFontFeatureSettings("tnum");
        time.setTextDirection(TEXT_DIRECTION_LTR);
        row.addView(time, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        // KHANDAQ (accessibility, APP-13 a3b; docs/SPOKEN.md section 4): the time runs, read once (RunningLine):
        // TalkBack's focus on it read each second; it reads the time as its focus comes to it. It shows nothing but
        // the time, so it runs from here on.
        RunningLine.of(row, time).start();
        slide = new TextView(context);
        slide.setTextAppearance(R.style.TextAppearance_KQ_Body);
        slide.setTextColor(AirUi.color(context, R.color.kq_ink_2));
        slide.setText(R.string.circle_slide_to_cancel);
        slide.setGravity(Gravity.CENTER);
        row.addView(slide, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        spacer = new View(context);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        cancel = button(context, R.drawable.kq_ic_trash, R.string.air_call_cancel, v -> actions.cancel());
        switchCamera = button(context, R.drawable.air_call_ic_switch_camera, R.string.circle_switch_camera,
                              v -> actions.switchCamera());
        // A rounded square of the line icons' weight (circle_ic_stop), as Cancel and Switch camera beside it.
        stop = button(context, R.drawable.circle_ic_stop, R.string.circle_stop, v -> actions.stop());
        delete = button(context, R.drawable.kq_ic_trash, R.string.air_you_delete_action, v -> actions.delete());
        send = button(context, R.drawable.kq_ic_arrow_up, R.string.air_compose_send, v -> actions.send());
        send.setBackground(AirChatPanel.sendIcon(context));
        send.setImageDrawable(null);
        for (final View b : new View[]{delete, cancel, switchCamera, stop, send})
        {
            row.addView(b, new LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP)));
        }
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, dp(56), Gravity.BOTTOM));

        live.setSurfaceTextureListener(new TextureView.SurfaceTextureListener()
        {
            @Override
            public void onSurfaceTextureAvailable(final SurfaceTexture surface, final int width, final int height)
            {
                final CircleRecorder r = CircleRecorder.current();
                if (r != null)
                {
                    r.preview(surface, width, height);
                }
            }

            @Override
            public void onSurfaceTextureSizeChanged(final SurfaceTexture surface, final int width, final int height)
            {
                onSurfaceTextureAvailable(surface, width, height);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(final SurfaceTexture surface)
            {
                final CircleRecorder r = CircleRecorder.current();
                if (r != null)
                {
                    r.preview(null, 0, 0);
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(final SurfaceTexture surface)
            {
            }
        });
        setMirrored(true);
        setElapsed(0L);
    }

    private ImageButton button(final Context context, final int glyph, final int words,
                               final View.OnClickListener work)
    {
        // KHANDAQ (redesign v2, C04): the kit's icon button (Widget.KQ.Air.IconButton): its glyph in the button's ink,
        // which dims while it waits, on the veil a press draws; it had no ground and a fixed ink.
        final ImageButton b = new ImageButton(context, null, 0, R.style.Widget_KQ_Air_IconButton);
        final Drawable icon = ContextCompat.getDrawable(context, glyph);
        b.setImageDrawable(icon == null ? null : icon.mutate());
        b.setContentDescription(context.getString(words));
        b.setOnClickListener(work);
        return b;
    }

    /** The field's row stands where the field's row is; the circle in the middle of what is left above it. */
    private void placeRow(final Activity activity, final ViewGroup content)
    {
        final View field = activity.findViewById(R.id.emoji_bar);
        if (field == null)
        {
            return;
        }
        final int[] at = new int[2];
        final int[] contentAt = new int[2];
        field.getLocationInWindow(at);
        content.getLocationInWindow(contentAt);
        final int bottom = content.getHeight() - (at[1] - contentAt[1] + field.getHeight());
        final LayoutParams params = (LayoutParams) row.getLayoutParams();
        params.height = Math.max(dp(48), field.getHeight());
        params.bottomMargin = Math.max(0, bottom);
        row.setLayoutParams(params);
    }

    @Override
    protected void onMeasure(final int widthSpec, final int heightSpec)
    {
        final int width = MeasureSpec.getSize(widthSpec);
        final int height = MeasureSpec.getSize(heightSpec);
        final LayoutParams rowParams = (LayoutParams) row.getLayoutParams();
        final int above = height - rowParams.height - rowParams.bottomMargin;
        final int side = liveSide(width, above, getResources().getDisplayMetrics().density);
        final int gap = dp(RING_GAP_DP) + Math.round(ring.strokeWidth());
        final int outer = side + 2 * gap;
        final LayoutParams boxParams = (LayoutParams) box.getLayoutParams();
        boxParams.width = outer;
        boxParams.height = outer;
        boxParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        boxParams.topMargin = Math.max(0, (above - outer) / 2);
        final LayoutParams roundParams = (LayoutParams) round.getLayoutParams();
        roundParams.width = side;
        roundParams.height = side;
        roundParams.gravity = Gravity.CENTER;
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    protected void onAttachedToWindow()
    {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnTouchModeChangeListener(touchModeLeft);
    }

    @Override
    protected void onDetachedFromWindow()
    {
        getViewTreeObserver().removeOnTouchModeChangeListener(touchModeLeft);
        super.onDetachedFromWindow();
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8; docs/SPOKEN.md section 5): keys move a keyboard's focus among the overlay's
     * own controls alone, as the overlay covers the conversation: Tab and Shift+Tab go round them, from the last to
     * the first, and an arrow at the edge leaves the focus where it is. Tab went on into the conversation under it,
     * which a7 took out of the reading only.
     */
    @Override
    public View focusSearch(final View focused, final int direction)
    {
        return FocusFinder.getInstance().findNextFocus(this, focused, direction);
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8): Meta+Tab, to the next group of controls, finds none: the overlay is one,
     * and the conversation's toolbar under it is a group of its own (appcompat's Toolbar since Android 8), where
     * Meta+Tab took the focus.
     */
    @Override
    public View keyboardNavigationClusterSearch(final View currentCluster, final int direction)
    {
        return null;
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8): the key that took the window out of touch mode only places the focus, as a
     * window's own first key does where no view has one: Tab, an arrow, Enter or Space, with a modifier or none, does
     * nothing more on the control placeKeyFocus gave it to; it went on past Stop to Cancel, Shift+Tab back to Switch
     * camera, and Enter pressed Stop.
     */
    @Override
    public boolean dispatchKeyEvent(final KeyEvent event)
    {
        if (placedByKey && (event.getAction() == KeyEvent.ACTION_DOWN) && placesOnly(event.getKeyCode()))
        {
            placedByKey = false;
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /**
     * The keys a window leaves touch mode at only to place a focus, where no view has one, by their code alone, with a
     * modifier or none (ViewRootImpl.isNavigationKey).
     */
    static boolean placesOnly(final int keyCode)
    {
        switch (keyCode)
        {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_MOVE_HOME:
            case KeyEvent.KEYCODE_MOVE_END:
            case KeyEvent.KEYCODE_TAB:
            case KeyEvent.KEYCODE_SPACE:
            case KeyEvent.KEYCODE_ENTER:
                return true;
            default:
                return false;
        }
    }

    /** The live circle: as large as fits, at most 320 dp across, with room for its ring. */
    static int liveSide(final int width, final int heightAbove, final float density)
    {
        final int room = Math.min(width, heightAbove) - Math.round(2 * (24 + RING_GAP_DP + CircleRingView.STROKE_DP)
                                                                   * density);
        return Math.max(Math.round(48 * density), Math.min(Math.round(LIVE_MAX_DP * density), room));
    }

    // ---- the states ----

    void setHeld()
    {
        show(true, true, false, false);
    }

    /**
     * KHANDAQ (accessibility, APP-13 a6; docs/SPOKEN.md sections 4 and 5): locked, at a slide up or at once at a tap
     * of TalkBack or Enter, the focus the camera button held, TalkBack's or a keyboard's, goes to Stop, which ends the
     * recording at that place of the row, and TalkBack says it as it says any control it comes to; a focus that stood
     * elsewhere in the conversation goes there too as the conversation leaves the reading (APP-13 a7, hideUnder), and
     * one outside the screen stays. Stop sent an event of a focus, with TalkBack on, wherever the focus stood, and no
     * view took it.
     */
    void setLocked()
    {
        show(true, false, true, false);
        if (covered != null)
        {
            AirFocusKeep.pass(covered, stop);
        }
        hideUnder();
    }

    /**
     * KHANDAQ (accessibility, APP-13 a7; docs/SPOKEN.md sections 4 and 5): once the circle locks, the conversation
     * under the overlay leaves what TalkBack reads while the overlay stands, as it leaves the eye, as the row of the
     * field under the bar of a voice note does: each view beside the overlay in its parent is noHideDescendants, with
     * the value it had kept. A focus in it, TalkBack's or a keyboard's, goes to Stop first, as a view that leaves the
     * reading takes TalkBack's focus with it. A second lock changes nothing. Held, it stays read: the finger holds the
     * camera button.
     */
    private void hideUnder()
    {
        final ViewGroup parent = (ViewGroup) getParent();
        if (parent == null || !hiddenUnder.isEmpty())
        {
            return;
        }
        for (int i = 0; i < parent.getChildCount(); i++)
        {
            final View under = parent.getChildAt(i);
            if (under != this)
            {
                AirFocusKeep.pass(under, stop);
                hiddenUnder.put(under, under.getImportantForAccessibility());
                under.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
        }
    }

    /** The conversation under the overlay back in what TalkBack reads, each view with the value it had (APP-13 a7). */
    private void showUnder()
    {
        for (final Map.Entry<View, Integer> under : hiddenUnder.entrySet())
        {
            under.getKey().setImportantForAccessibility(under.getValue());
        }
        hiddenUnder.clear();
    }

    /**
     * Stopped, while its file is finished: no button does anything more. KHANDAQ (accessibility, APP-13 a7;
     * docs/SPOKEN.md section 5): a keyboard's focus on a button of the row, which a button turned off cannot hold,
     * goes to the circle first, "Video message", which keeps it in the overlay until Send comes with the preview, or
     * until the camera button takes it back as the overlay goes; it fell into the conversation under the overlay.
     * TalkBack's focus stays where it is: on Stop, Send takes it with the preview.
     */
    void setEnding()
    {
        if (row.hasFocus())
        {
            roundForKeys().requestFocus();
        }
        for (final View b : new View[]{cancel, switchCamera, stop})
        {
            b.setEnabled(false);
        }
    }

    /**
     * The circle while the file is finished, a place a keyboard's focus stands on: "Video message" (APP-13 a7). Its
     * words come first (APP-13 a8): out of touch mode, where no view of the window has the focus, as the first key
     * after a circle begun at a touch finds it, a view made focusable takes the focus at once
     * (ViewRootImpl.focusableViewAvailable), and the circle took it as a frame with no words.
     */
    private View roundForKeys()
    {
        round.setContentDescription(getContext().getString(R.string.circle_kind));
        round.setFocusable(true);
        return round;
    }

    /**
     * KHANDAQ (accessibility, APP-13 a8; docs/SPOKEN.md section 5): a circle begun at a touch leaves a keyboard's
     * focus where it was, in the field the person wrote in or nowhere, as Stop takes none in touch mode, and the first
     * key of a keyboard took it into the conversation under the overlay. As the window leaves touch mode it goes to
     * what the overlay's state offers first: Stop, the circle while the file is finished, or Send. Held, it stays,
     * as the finger holds the camera button.
     */
    private void placeKeyFocus()
    {
        final View first;
        if (send.getVisibility() == VISIBLE)
        {
            first = send;
        }
        else if (stop.getVisibility() != VISIBLE)
        {
            return;
        }
        else if (stop.isEnabled())
        {
            first = stop;
        }
        else
        {
            first = roundForKeys();
        }
        if (first.requestFocus())
        {
            placedByKey = true;
            post(() -> placedByKey = false);
        }
    }

    private void show(final boolean recording, final boolean held, final boolean locked, final boolean preview)
    {
        dot.setVisibility(recording ? VISIBLE : GONE);
        time.setVisibility(recording ? VISIBLE : GONE);
        slide.setVisibility(held ? VISIBLE : GONE);
        spacer.setVisibility(held ? GONE : VISIBLE);
        cancel.setVisibility(locked ? VISIBLE : GONE);
        switchCamera.setVisibility(locked ? VISIBLE : GONE);
        stop.setVisibility(locked ? VISIBLE : GONE);
        delete.setVisibility(preview ? VISIBLE : GONE);
        send.setVisibility(preview ? VISIBLE : GONE);
        ring.setVisibility(recording ? VISIBLE : INVISIBLE);
    }

    /** The front camera's picture is shown as a mirror shows it; the file is not mirrored. */
    void setMirrored(final boolean mirrored)
    {
        live.setScaleX(mirrored ? -1f : 1f);
    }

    /** The time recorded and the ring, which fills in a minute. */
    void setElapsed(final long ms)
    {
        ring.setShare(ms / (float) VideoMessages.MAX_MS);
        final long second = Math.max(0L, ms) / 1000L;
        if (second != shownSecond)
        {
            shownSecond = second;
            time.setText(AirUi.localDigits(getContext(), timerText(ms)));
        }
    }

    /** The time of a recording as it runs: m:ss from 0:00. */
    static String timerText(final long ms)
    {
        final long seconds = Math.max(0L, ms) / 1000L;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    /**
     * The preview: the circle plays with sound, looping, with Delete and Send. Nothing goes until Send. KHANDAQ (task
     * 47, docs/VIDEO-MESSAGES.md section 1): a tap on the circle pauses it where it stands and the next plays it on from
     * there; to the screen reader the circle is a button that says what it does, Pause or Play.
     * KHANDAQ (accessibility, APP-13 a6): Send takes Stop's place, and TalkBack's focus on Stop with it, before Stop
     * goes (AirFocusKeep.handOver); Send sent an event of a focus, with TalkBack on, wherever the focus stood, and no
     * view took it. KHANDAQ (APP-13 a7): Send takes the keyboard's focus the circle kept as the file was finished.
     */
    void showPreview(final File file)
    {
        AirFocusKeep.handOver(stop, send);
        if (round.isFocused())
        {
            send.requestFocus();
        }
        show(false, false, false, true);
        live.setVisibility(GONE);
        final TextureView view = new TextureView(getContext());
        view.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        round.addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        playerView = view;
        final ExoPlayer made = new ExoPlayer.Builder(getContext()).build();
        made.setVideoTextureView(view);
        made.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)));
        made.setRepeatMode(Player.REPEAT_MODE_ONE);
        made.prepare();
        made.play();
        player = made;
        round.setOnClickListener(v -> togglePreview());
        round.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        ViewCompat.setAccessibilityDelegate(round, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull final View host,
                                                          @NonNull final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        sayPreview();
    }

    /**
     * The preview pauses where it stands, or plays on from there. KHANDAQ (APP-13 a15): in a call with no sound,
     * from then on.
     */
    void togglePreview()
    {
        if (player == null)
        {
            return;
        }
        quiet(player, KhandaqSounds.inCall(getContext()));
        toggle(player);
        sayPreview();
    }

    /** A tap on a circle that plays pauses it; on one that is paused, plays it on from where it stood. */
    static void toggle(final Player player)
    {
        if (player.getPlayWhenReady())
        {
            player.pause();
        }
        else
        {
            player.play();
        }
    }

    /**
     * KHANDAQ (APP-13 a15): a screen over the conversation: the preview pauses where it stands and says Play, its
     * Send and Delete as they were; after a call's screen with no sound from then on, the file keeping its sound.
     */
    void hold(final boolean call)
    {
        if (player == null)
        {
            return;
        }
        hold(player, call);
        sayPreview();
    }

    /** The player of a preview under a screen: paused, and with no sound from then on after a call's. */
    static void hold(final Player player, final boolean call)
    {
        player.pause();
        quiet(player, call);
    }

    /** KHANDAQ (APP-13 a15): back on the screen, still paused: with a call on, no sound from then on. */
    void quiet(final boolean call)
    {
        if (player != null)
        {
            quiet(player, call);
        }
    }

    /** With a call on, the player's sound off from then on; the file keeps its sound. */
    static void quiet(final Player player, final boolean call)
    {
        if (call)
        {
            player.setVolume(0f);
        }
    }

    /** What a tap on the circle of the preview does, in the words of a circle's player: Pause, or Play. */
    static int previewWords(final boolean plays)
    {
        return plays ? R.string.air_voice_pause : R.string.circle_play;
    }

    private void sayPreview()
    {
        round.setContentDescription(getContext().getString(previewWords(previewPlays())));
    }

    /**
     * The overlay goes. KHANDAQ (accessibility, APP-13 a6): a focus in it, TalkBack's or a keyboard's, comes back to
     * the camera button before it goes (AirFocusKeep.pass), as a bar over the row of the field gives back the focus
     * it took. KHANDAQ (APP-13 a7): the conversation is read again first, so that the camera button can take it.
     */
    void dismiss()
    {
        if (player != null)
        {
            player.release();
            player = null;
        }
        showUnder();
        if (covered != null)
        {
            AirFocusKeep.pass(this, covered);
        }
        final ViewGroup parent = (ViewGroup) getParent();
        if (parent != null)
        {
            parent.removeView(this);
        }
    }

    private int dp(final int value)
    {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                                                    getResources().getDisplayMetrics()));
    }

    /** For the tests: what the row shows now. */
    boolean showsSlide()
    {
        return slide.getVisibility() == VISIBLE;
    }

    boolean showsLockedButtons()
    {
        return stop.getVisibility() == VISIBLE && switchCamera.getVisibility() == VISIBLE
               && cancel.getVisibility() == VISIBLE;
    }

    boolean showsPreviewButtons()
    {
        return send.getVisibility() == VISIBLE && delete.getVisibility() == VISIBLE;
    }

    CharSequence timeText()
    {
        return time.getText();
    }

    float liveScaleX()
    {
        return live.getScaleX();
    }

    /** Whether the preview plays, or would once ready; false while it is paused and when there is none. */
    boolean previewPlays()
    {
        return player != null && player.getPlayWhenReady();
    }

    /** The preview's volume: 1 with its sound, 0 with none (APP-13 a15); 1 where there is none. */
    float previewVolume()
    {
        return (player == null) ? 1f : player.getVolume();
    }

    Rect circleBox()
    {
        return new Rect(box.getLeft() + round.getLeft(), box.getTop() + round.getTop(),
                        box.getLeft() + round.getRight(), box.getTop() + round.getBottom());
    }

    CircleRingView ring()
    {
        return ring;
    }
}
