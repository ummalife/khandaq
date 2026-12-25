package com.zoffcc.applications.trifa;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.Layout;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.widget.TextViewCompat;

import java.util.function.BooleanSupplier;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (calls stage, 26.11): the call screen laid out by the call stage spec that iOS and the desktop follow
 * too. The geometry is AirCallStage's; this class puts it on the views of activity_calling.
 *
 * - The other person fills the stage, behind the header and the controls (R1, CustomVideoImageView's stage mode).
 * - Your camera stands in a small box with round corners: the camera's aspect, about a quarter of the stage's
 *   short side, in a corner 16 inside the safe edges and 16 clear of the header and the controls (R2 to R5).
 * - The box can be dragged; let go, it lands in the corner it was thrown at. A tap swaps the two pictures and a
 *   second tap swaps them back. A long press makes it bigger, as #130 did (R6).
 * - The words under the circles stay on one line, smaller where a language needs it, and the row keeps to 384 dp
 *   in the middle of a wide screen (R7). KHANDAQ (redesign v2, C07): 60 circles on a call and 64 while it rings;
 *   where large text leaves the words no room even so, the controls of a call stand two to a row, each circle at the
 *   tap size with its words beside it (AirCallStage.controlsInTwoRows).
 * - The header carries a soft shadow over the picture, and the timer is in tabular figures (R8). With no video
 *   either way the header stands in the middle with the person's tile (R9). KHANDAQ (redesign v2, C07): the tile
 *   takes min(48 % of the width, 190 dp) with corners of 28 % of its side, and the link stands bare under the words
 *   there, its chip only over video, in call-link while it is up; the top bar over the header (the mark, the word,
 *   Flip) is kept clear by your own picture as the header is.
 * - KHANDAQ (redesign v2, C07): with a picture on the stage the big picture is a card, the room between the top bar
 *   and the row 10 in from the sides, its corners 18, call-tile under it; the header stands at its top start over
 *   a gradient of call-ground, the name and the state on one line, and your own picture keeps inside the card. In
 *   picture in picture the picture fills the window as before. The small picture's corners are call-self (14).
 *
 * Main thread only.
 */
final class AirCallStageController
{
    private static final String TAG = "trifa.AirCallStage";
    /** R7: a label shrinks to about 80 % of its size before its end is cut off. */
    private static final float LABEL_MIN_SHARE = 0.8f;
    /** R8: the shadow under the header's words, fixed-black at 50 %, blur 4 and 1 down (dp). */
    private static final float HEADER_SHADOW_ALPHA = 0.5f;
    private static final float HEADER_SHADOW_BLUR_DP = 4f;
    private static final float HEADER_SHADOW_DY_DP = 1f;
    /** C07: the gradient under the header on the video card, call-ground at this much at its top and its middle. */
    private static final float HEADER_GROUND_TOP_ALPHA = 0.92f;
    private static final float HEADER_GROUND_MIDDLE_ALPHA = 0.81f;
    /** R9: the initials in the person's tile take up to this share of its side. */
    private static final float AVATAR_INITIALS_SHARE = 0.36f;

    private final Activity activity;
    private final ViewGroup stage;
    private final CustomVideoImageView remote;
    private final ViewGroup selfBox;
    private final CameraSurfacePreview camera;
    private final ViewGroup chrome;
    /** C07: the top bar (Flip at its end on a video call). */
    private final ViewGroup topBar;
    private final View headZone;
    private final LinearLayout head;
    private final FrameLayout avatarSlot;
    /** C07: the name and the state, two lines in the middle or one at the start of the video card. */
    private final LinearLayout titleLine;
    private final TextView nameView;
    private final TextView stateView;
    /** The name's own letter spacing in the middle (the layout's). */
    private final float nameSpacing;
    /** The header's own padding in the middle (the layout's), start, top, end, bottom. */
    private final int[] middlePadding;
    private final int cardInset;
    private final int cardPaddingSides;
    private final int cardPaddingTop;
    private final int cardPaddingBottom;
    private final int stateGapTop;
    private final int stateGapStart;
    private final int linkGapMiddle;
    private final int linkGapCard;
    private final float cardRadius;
    private final ViewOutlineProvider roundCard;
    private final Drawable cardGround;
    private final Drawable headerGround;
    /** C07: the video card in stage px; empty in the middle, in picture in picture and before the layout. */
    private final Rect card = new Rect();
    /** The header as it stands now: on the video card, or in the middle (the layout's). */
    private boolean headerOnCard = false;
    /** C07: the person's tile alone in picture in picture, with no padding or gap around it. */
    private boolean tileAlone = false;
    /** The gap under the person's tile in the middle (the layout's). */
    private final int tileGapMiddle;
    /** C07: the link's row, a chip over video and bare in the middle. */
    private final View linkRow;
    @Nullable
    private final Drawable linkChip;
    private final AirCallControlRow row;
    private final List<TextView> labels = new ArrayList<>();
    private final List<Float> labelSizes = new ArrayList<>();
    private final float density;
    private final int gap;
    private final float tileZ;
    private final float radius;
    private final AirCallStage.Tiles tiles;
    private final Rect safe = new Rect();
    private final Rect scratch = new Rect();
    /** R5: what shows of the header and of the control row, stage px {left, top, right, bottom}; 0s when hidden. */
    private final float[] headerBox = new float[4];
    private final float[] rowBox = new float[4];
    private final float[][] obstacles = {headerBox, rowBox};
    private final ViewOutlineProvider roundTile;
    private final Drawable selfGround;
    private final Drawable selfBorder;
    private final Drawable remoteGround;
    private final Drawable remoteBorder;
    private final Drawable cameraBars;
    private final TileGestures gestures;
    private final Runnable relayoutSoon = this::relayout;
    /** Settling ends when the snap's animation ends or is cancelled (a new touch, a swap). */
    private final Animator.AnimatorListener settled = new AnimatorListenerAdapter()
    {
        @Override
        public void onAnimationCancel(final Animator animation)
        {
            settling = false;
        }

        @Override
        public void onAnimationEnd(final Animator animation)
        {
            settling = false;
        }
    };
    /** False while the expert zoom of the incoming video keeps the old way: then nothing swaps. */
    private final boolean swappable;

    /** Your camera's frame as it shows on the screen, after the preview's turn; 0 while unknown. */
    private int frameW = 0;
    private int frameH = 0;
    /** R5: where the small picture may stand, stage px {left, top, right, bottom}. */
    private float[] area = new float[]{0f, 0f, 0f, 0f};
    private int tileW = 0;
    private int tileH = 0;
    private boolean dragging = false;
    private boolean settling = false;
    private boolean pictureInPicture = false;
    @Nullable
    private AirTileView avatar = null;
    @Nullable
    private String avatarKey = null;
    /** The name the tile was bound to last (setPerson). */
    @Nullable
    private String avatarName = null;
    private int avatarSide = 0;
    /** C07: the call rings (Decline, With video, Answer) or goes on; the row's circles and paddings follow. */
    private boolean ringing = false;
    /** C07: the controls of a call two to a row, for large text. */
    private boolean twoRows = false;
    private final int callSide;
    private final int ringSide;
    private final int tapSide;
    private final int labelTop;
    private final int labelStart;
    private final int rowTop;
    private final int callSides;
    private final int callBottom;
    private final int ringSides;
    private final int ringBottom;
    /** The view that has the small tile's touch, clicks and TalkBack actions now. */
    @Nullable
    private View wiredSmall = null;

    AirCallStageController(@NonNull final Activity activity)
    {
        this.activity = activity;
        stage = activity.findViewById(R.id.calling_activity_top_viewgroup);
        remote = activity.findViewById(R.id.video_view);
        selfBox = activity.findViewById(R.id.video_box_self_preview_01);
        camera = activity.findViewById(R.id.camera_surfaceview);
        chrome = activity.findViewById(R.id.air_call_chrome);
        topBar = activity.findViewById(R.id.air_call_top_bar);
        headZone = activity.findViewById(R.id.air_call_head_zone);
        head = activity.findViewById(R.id.air_call_head);
        avatarSlot = activity.findViewById(R.id.air_call_avatar_slot);
        linkRow = activity.findViewById(R.id.air_call_link_row);
        linkChip = linkRow.getBackground();
        titleLine = activity.findViewById(R.id.air_call_title_line);
        nameView = activity.findViewById(R.id.air_call_name);
        stateView = activity.findViewById(R.id.right_left_text_1);
        nameSpacing = nameView.getLetterSpacing();
        middlePadding = new int[]{head.getPaddingStart(), head.getPaddingTop(), head.getPaddingEnd(),
                                  head.getPaddingBottom()};
        tileGapMiddle = ((ViewGroup.MarginLayoutParams) avatarSlot.getLayoutParams()).bottomMargin;
        row = activity.findViewById(R.id.bottom);

        final Resources res = activity.getResources();
        density = res.getDisplayMetrics().density;
        gap = res.getDimensionPixelSize(R.dimen.kq_space_16);
        // C07: the small picture's corners, call-self (the kit's .km-self-video, 14).
        radius = res.getDimension(R.dimen.kq_radius_call_self);
        tileZ = res.getDimension(R.dimen.kq_space_2);
        callSide = res.getDimensionPixelSize(R.dimen.kq_size_call_button);
        ringSide = res.getDimensionPixelSize(R.dimen.kq_size_call_button_incoming);
        tapSide = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
        labelTop = res.getDimensionPixelSize(R.dimen.kq_space_8);
        labelStart = res.getDimensionPixelSize(R.dimen.kq_space_6);
        rowTop = res.getDimensionPixelSize(R.dimen.kq_space_20);
        callSides = res.getDimensionPixelSize(R.dimen.kq_space_8);
        callBottom = res.getDimensionPixelSize(R.dimen.kq_space_14);
        ringSides = res.getDimensionPixelSize(R.dimen.kq_space_20);
        ringBottom = res.getDimensionPixelSize(R.dimen.kq_space_32);
        row.setRowGap(res.getDimensionPixelSize(R.dimen.kq_space_10));
        cardInset = res.getDimensionPixelSize(R.dimen.kq_space_10);
        cardPaddingSides = res.getDimensionPixelSize(R.dimen.kq_space_14);
        cardPaddingTop = res.getDimensionPixelSize(R.dimen.kq_space_16);
        cardPaddingBottom = res.getDimensionPixelSize(R.dimen.kq_space_40);
        stateGapTop = res.getDimensionPixelSize(R.dimen.kq_space_10);
        stateGapStart = res.getDimensionPixelSize(R.dimen.kq_space_6);
        linkGapMiddle = res.getDimensionPixelSize(R.dimen.kq_space_14);
        linkGapCard = res.getDimensionPixelSize(R.dimen.kq_space_6);
        cardRadius = res.getDimension(R.dimen.kq_radius_call_tile);
        cardGround = new ColorDrawable(AirUi.color(activity, R.color.kq_call_tile));
        final int ground = AirUi.color(activity, R.color.kq_call_ground);
        headerGround = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{
                ColorUtils.setAlphaComponent(ground, Math.round(255 * HEADER_GROUND_TOP_ALPHA)),
                ColorUtils.setAlphaComponent(ground, Math.round(255 * HEADER_GROUND_MIDDLE_ALPHA)),
                ColorUtils.setAlphaComponent(ground, 0)});
        // C07: the link in the call's own colours, call-link while it is up.
        final AirLinkMarkView linkMark = activity.findViewById(R.id.air_call_link_mark);
        linkMark.setColors(R.color.kq_call_link, R.color.kq_call_ink_2);
        final boolean rtl = res.getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        tiles = new AirCallStage.Tiles(AirCallStage.defaultCorner(rtl));

        roundTile = new ViewOutlineProvider()
        {
            @Override
            public void getOutline(final View view, final Outline outline)
            {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                // R4: the corners clip the picture itself, and the tile casts no shadow over the other picture.
                outline.setAlpha(0f);
            }
        };
        roundCard = new ViewOutlineProvider()
        {
            @Override
            public void getOutline(final View view, final Outline outline)
            {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cardRadius);
                outline.setAlpha(0f);
            }
        };
        selfGround = ContextCompat.getDrawable(activity, R.drawable.air_call_tile_ground);
        selfBorder = ContextCompat.getDrawable(activity, R.drawable.air_call_tile_border);
        remoteGround = ContextCompat.getDrawable(activity, R.drawable.air_call_tile_ground);
        remoteBorder = ContextCompat.getDrawable(activity, R.drawable.air_call_tile_border);
        cameraBars = new ColorDrawable(AirUi.color(activity, R.color.kq_fixed_black));

        styleHeader(activity.findViewById(R.id.air_call_name), activity.findViewById(R.id.right_left_text_1));
        collectLabels(row);

        remote.setStageMode(!MainActivity.PREF__X_zoom_incoming_video);
        swappable = remote.isStageMode();
        remote.setOnStagePicture(this::requestRelayout);
        // Your camera showing or not moves the header (R9) and decides whether the pictures may swap.
        camera.setOnShownChanged(this::requestRelayout);

        gestures = new TileGestures();
        wire(selfBox, remote);

        ViewCompat.setOnApplyWindowInsetsListener(stage, (v, insets) -> {
            // R5: the safe edges are the bars as if they showed (the call screen hides them, and one swiped in must
            // not cover the header) and the cutout.
            final Insets bars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars());
            final Insets cut = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            final int left = Math.max(bars.left, cut.left);
            final int top = Math.max(bars.top, cut.top);
            final int right = Math.max(bars.right, cut.right);
            final int bottom = Math.max(bars.bottom, cut.bottom);
            if ((left != safe.left) || (top != safe.top) || (right != safe.right) || (bottom != safe.bottom))
            {
                safe.set(left, top, right, bottom);
                chrome.setPadding(left, top, right, bottom);
            }
            return WindowInsetsCompat.CONSUMED;
        });
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> requestRelayout());
        ViewCompat.requestApplyInsets(stage);
    }

    /** Your camera's frame as it shows, after the preview's turn (CameraWrapper, on every start and turn). */
    void onCameraFrame(final int width, final int height)
    {
        if ((width == frameW) && (height == frameH))
        {
            return;
        }
        frameW = width;
        frameH = height;
        camera.setFrameSize(width, height);
        requestRelayout();
    }

    /**
     * The person of the call, for the tile of the middle (R9): their name and their public key. KHANDAQ (SEC-05;
     * docs/DESIGN-spaces.md 9.4): no key for a person the call keeps to itself: no photo, and the one of the key
     * before does not come in later; their key again loads their photo again. The same person again changes nothing.
     */
    void setPerson(@Nullable final String title, @Nullable final String key)
    {
        final String name = (title == null) ? "" : title;
        if (avatar == null)
        {
            avatar = new AirTileView(darkContext());
            avatarSlot.addView(avatar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        else if (name.equals(avatarName) && ((key == null) ? (avatarKey == null) : key.equals(avatarKey)))
        {
            return;
        }
        avatarName = name;
        avatarKey = key;
        avatar.bind(AirTileView.Kind.PERSON, name, AirModel.Tone.index(key));
        requestRelayout();
        if (key == null)
        {
            return;
        }
        final AirTileView tile = avatar;
        loadPersonPhoto(activity, tile, key, () -> (tile == avatar) && key.equals(avatarKey));
    }

    /**
     * The person's photo into {@code tile}: read off the main thread, put in while the activity lives and
     * {@code wanted} still holds (the tile is still the person's). No photo leaves the initials. Shared with the wait
     * for a call (CallingWaitingActivity).
     */
    static void loadPersonPhoto(final Activity activity, final AirTileView tile, final String key,
                                final BooleanSupplier wanted)
    {
        final Thread loader = new Thread(() -> {
            ChatBubbleUiHelper.AvatarMeta meta = null;
            try
            {
                meta = ChatBubbleUiHelper.peer_avatar_meta(HelperFriend.main_get_friend(key));
            }
            catch (Exception e)
            {
                Log.w(TAG, "setPerson:photo:EE:" + e.getMessage());
            }
            final ChatBubbleUiHelper.AvatarMeta found = meta;
            if ((found == null) || !found.loadable)
            {
                return;
            }
            tile.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed() || !wanted.getAsBoolean())
                {
                    return;
                }
                ChatBubbleUiHelper.load_peer_photo(activity, found, tile.photoView());
                tile.showPhoto(true);
            });
        }, "air-call-avatar");
        loader.start();
    }

    /** R9: the person's tile at {@code side} px: its initials up to their share of it and its corners of 28 %. */
    static void sizePersonTile(final AirTileView tile, final int side)
    {
        tile.setLargeInitials(side * AVATAR_INITIALS_SHARE);
        tile.setCornerRadius(side * ResourcesCompat.getFloat(tile.getResources(), R.dimen.kq_ratio_call_portrait_corner));
    }

    /**
     * C07: the call rings or goes on. The row takes the kit's circles and paddings of each at once: 64 circles while
     * it rings, with 20 at its sides and 32 under it; 60 on a call, with 8 and 14 (20 over it in both).
     */
    void setRinging(final boolean ringing)
    {
        this.ringing = ringing;
        if (ringing)
        {
            twoRows = false;
        }
        applyRow();
        requestRelayout();
    }

    /** Picture in picture shows the other person alone; the pictures swap back on the way in (R6). */
    void setPictureInPicture(final boolean on)
    {
        pictureInPicture = on;
        if (on)
        {
            tiles.unswap();
        }
        relayout();
    }

    /** Your camera went away: the other person comes back to the stage. */
    void onCameraGone()
    {
        if (tiles.swapped())
        {
            tiles.unswap();
            relayout();
        }
    }

    void requestRelayout()
    {
        stage.removeCallbacks(relayoutSoon);
        stage.post(relayoutSoon);
    }

    /** Puts every view where the rules say. Changes only what differs, so the layout pass it causes settles. */
    void relayout()
    {
        relayout(false);
    }

    private void relayout(final boolean animateSmall)
    {
        final int w = stage.getWidth();
        final int h = stage.getHeight();
        if ((w <= 0) || (h <= 0))
        {
            return;
        }
        final boolean own = ownPictureShown();
        final boolean theirs = remote.hasStagePicture();
        final boolean middle = AirCallStage.personInMiddle(theirs, own);
        placeHeader(middle);
        capRow(w);
        fitRow(w);
        if (!swappable || pictureInPicture || !own || !theirs)
        {
            tiles.unswap();
        }
        measureCard(middle);
        // C07: on the video card the pictures take the card as their stage; else the whole screen as before.
        final boolean onCard = !card.isEmpty();
        final int bigW = onCard ? card.width() : w;
        final int bigH = onCard ? card.height() : h;
        area = onCard ? AirCallStage.ownArea(w, h, card.left, card.top, w - card.right, h - card.bottom, gap)
                      : AirCallStage.ownArea(w, h, safe.left, safe.top, safe.right, safe.bottom, gap);
        measureObstacles();
        final float areaW = area[2] - area[0];
        final float areaH = area[3] - area[1];
        final int[] base = AirCallStage.selfSize(bigW, bigH, density, frameW, frameH);
        final int[] plain = AirCallStage.fitInside(base[0], base[1], areaW, areaH);
        // R11: the long-pressed picture grows only as far as its corner stays clear of the header and the row.
        final int[] size = tiles.enlarged() ? AirCallStage.enlargedClear(tiles.corner(), area, plain,
                                                                         AirCallStage.enlarged(base, areaW, areaH),
                                                                         obstacles, gap)
                                            : plain;
        tileW = size[0];
        tileH = size[1];

        final boolean swapped = tiles.swapped();
        final View small = swapped ? remote : selfBox;
        final View big = swapped ? selfBox : remote;
        if (small != wiredSmall)
        {
            wire(small, big);
        }
        makeBig(big);
        makeSmall(small);
        if (!dragging && (animateSmall || !settling))
        {
            final float[] o = AirCallStage.origin(tiles.corner(), area, tileW, tileH, obstacles, gap);
            moveTo(small, o[0], o[1], animateSmall);
        }
        remote.setStageBoxed(swapped);
        camera.setFrameScale(swapped ? AirCallStage.scaleFor(frameW, frameH, bigW, bigH) : AirCallStage.Scale.FILL);
        fitLabels();
    }

    /** Your camera shows: its box is up and the preview in it is on (the camera switch turns the preview off). */
    private boolean ownPictureShown()
    {
        return (selfBox.getVisibility() == View.VISIBLE) && (camera.getVisibility() == View.VISIBLE);
    }

    // ---- the header (R8, R9) ----

    private void styleHeader(final TextView name, final TextView state)
    {
        final int shade = ColorUtils.setAlphaComponent(AirUi.color(activity, R.color.kq_fixed_black),
                                                       Math.round(255 * HEADER_SHADOW_ALPHA));
        final float blur = HEADER_SHADOW_BLUR_DP * density;
        final float dy = HEADER_SHADOW_DY_DP * density;
        name.setShadowLayer(blur, 0f, dy, shade);
        state.setShadowLayer(blur, 0f, dy, shade);
        state.setFontFeatureSettings("tnum");
    }

    private void placeHeader(final boolean middle)
    {
        final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) head.getLayoutParams();
        final int gravity = middle ? Gravity.CENTER_VERTICAL : Gravity.TOP;
        if (lp.gravity != gravity)
        {
            lp.gravity = gravity;
            head.setLayoutParams(lp);
        }
        placeTitle(!middle);
        placeForPictureInPicture(middle);
        // C07: the link bare under the words in the middle, as the kit draws it; a chip over video (R8).
        final Drawable link = middle ? null : linkChip;
        if (linkRow.getBackground() != link)
        {
            linkRow.setBackground(link);
        }
        int side = 0;
        if (middle && (avatar != null))
        {
            final boolean largeText = activity.getResources().getConfiguration().fontScale > 1f;
            final int preferred = Math.round(AirCallStage.avatarDp(stage.getWidth() / density, largeText) * density);
            side = AirCallStage.avatarSide(preferred, avatarRoom(), Math.round(AirCallStage.AVATAR_MIN_DP * density));
        }
        if (side > 0)
        {
            final ViewGroup.LayoutParams slot = avatarSlot.getLayoutParams();
            if ((slot.width != side) || (slot.height != side))
            {
                slot.width = side;
                slot.height = side;
                avatarSlot.setLayoutParams(slot);
            }
            if (avatarSide != side)
            {
                avatarSide = side;
                sizePersonTile(avatar, side);
            }
        }
        setVisible(avatarSlot, side > 0);
    }

    /**
     * C07: the header at the top start of the video card, over a gradient of call-ground as wide as the card, the
     * name and the state on one line in the body size (the name gives way first), the link under them; or in the
     * middle as the layout has it, two lines in the call's type. Changes only when the place changes.
     */
    private void placeTitle(final boolean onCard)
    {
        if (onCard == headerOnCard)
        {
            return;
        }
        headerOnCard = onCard;
        final FrameLayout.LayoutParams headLp = (FrameLayout.LayoutParams) head.getLayoutParams();
        headLp.setMarginStart(onCard ? cardInset : 0);
        headLp.setMarginEnd(onCard ? cardInset : 0);
        head.setLayoutParams(headLp);
        head.setGravity(onCard ? Gravity.START : Gravity.CENTER_HORIZONTAL);
        head.setBackground(onCard ? headerGround : null);
        if (onCard)
        {
            head.setPaddingRelative(cardPaddingSides, cardPaddingTop, cardPaddingSides, cardPaddingBottom);
        }
        else
        {
            head.setPaddingRelative(middlePadding[0], middlePadding[1], middlePadding[2], middlePadding[3]);
        }

        titleLine.setOrientation(onCard ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        titleLine.setGravity(onCard ? Gravity.START : Gravity.CENTER_HORIZONTAL);
        final LinearLayout.LayoutParams lineLp = (LinearLayout.LayoutParams) titleLine.getLayoutParams();
        lineLp.width = onCard ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        titleLine.setLayoutParams(lineLp);

        // On one line the name takes the weight, so a long one shrinks and the timer keeps its room beside it.
        final LinearLayout.LayoutParams nameLp = (LinearLayout.LayoutParams) nameView.getLayoutParams();
        nameLp.width = onCard ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        nameLp.weight = onCard ? 1f : 0f;
        nameView.setLayoutParams(nameLp);
        nameView.setMaxLines(onCard ? 1 : 2);
        nameView.setGravity(onCard ? Gravity.START : Gravity.CENTER);
        TextViewCompat.setTextAppearance(nameView, onCard ? R.style.TextAppearance_KQ_Air_BodyStrong
                                                          : R.style.TextAppearance_KQ_Call_Name);
        nameView.setLetterSpacing(onCard ? 0f : nameSpacing);

        final LinearLayout.LayoutParams stateLp = (LinearLayout.LayoutParams) stateView.getLayoutParams();
        stateLp.width = onCard ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        stateLp.topMargin = onCard ? 0 : stateGapTop;
        stateLp.setMarginStart(onCard ? stateGapStart : 0);
        stateView.setLayoutParams(stateLp);
        stateView.setGravity(onCard ? Gravity.START : Gravity.CENTER);
        TextViewCompat.setTextAppearance(stateView, onCard ? R.style.TextAppearance_KQ_Body
                                                           : R.style.TextAppearance_KQ_Call_State);
        stateView.setTextColor(AirUi.color(activity, onCard ? R.color.kq_call_ink : R.color.kq_call_ink_2));

        final ViewGroup.MarginLayoutParams linkLp = (ViewGroup.MarginLayoutParams) linkRow.getLayoutParams();
        linkLp.topMargin = onCard ? linkGapCard : linkGapMiddle;
        linkRow.setLayoutParams(linkLp);
    }

    /**
     * C07: in picture in picture an audio call shows the person's tile alone in the middle of the window (it showed
     * an empty dark window): its words and its link are hidden with the controls (CallingActivity.PIP_HIDE_IDS), and
     * no padding or gap is left around the tile; a video call shows its picture alone, the header hidden.
     */
    private void placeForPictureInPicture(final boolean middle)
    {
        setVisible(head, !pictureInPicture || middle);
        final boolean alone = pictureInPicture && middle;
        if (alone == tileAlone)
        {
            return;
        }
        tileAlone = alone;
        if (alone)
        {
            head.setPaddingRelative(0, 0, 0, 0);
        }
        else if (headerOnCard)
        {
            head.setPaddingRelative(cardPaddingSides, cardPaddingTop, cardPaddingSides, cardPaddingBottom);
        }
        else
        {
            head.setPaddingRelative(middlePadding[0], middlePadding[1], middlePadding[2], middlePadding[3]);
        }
        final ViewGroup.MarginLayoutParams slot = (ViewGroup.MarginLayoutParams) avatarSlot.getLayoutParams();
        slot.bottomMargin = alone ? 0 : tileGapMiddle;
        avatarSlot.setLayoutParams(slot);
    }

    /**
     * C07: the video card, the head zone (between the top bar and the row, inside the safe edges) 10 in from its
     * sides; none with the person in the middle, in picture in picture, or before the zone is laid out.
     */
    private void measureCard(final boolean middle)
    {
        card.setEmpty();
        if ((headZone.getWidth() <= 0) || (headZone.getHeight() <= 0))
        {
            return;
        }
        scratch.set(0, 0, headZone.getWidth(), headZone.getHeight());
        stage.offsetDescendantRectToMyCoords(headZone, scratch);
        final int[] room = AirCallStage.videoCard(middle, pictureInPicture, scratch.left, scratch.top, scratch.right,
                                                  scratch.bottom, cardInset);
        if (room != null)
        {
            card.set(room[0], room[1], room[2], room[3]);
        }
    }

    /**
     * R9, R11: the height the tile may take: the head zone less the words, the chip and the gaps at their own
     * height, so a short window shrinks the tile before anything else is cut off.
     */
    private int avatarRoom()
    {
        final int zone = headZone.getHeight();
        if ((zone <= 0) || (head.getWidth() <= 0))
        {
            return Integer.MAX_VALUE;
        }
        // Measured on their own: inside the zone the last lines would be measured as clipped.
        head.measure(View.MeasureSpec.makeMeasureSpec(head.getWidth(), View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int tileGap = ((ViewGroup.MarginLayoutParams) avatarSlot.getLayoutParams()).bottomMargin;
        int words = head.getMeasuredHeight();
        if (avatarSlot.getVisibility() != View.GONE)
        {
            words -= avatarSlot.getMeasuredHeight() + tileGap;
        }
        return zone - words - tileGap;
    }

    /**
     * R9 and R12: the tile in the night colours, since the call screen is dark in both themes. KHANDAQ (task 16, stage
     * 2b, part 2): AppTheme puts every role back to its colour resource (Air), so the palette in force goes on again
     * over it, on its dark side.
     */
    private Context darkContext()
    {
        return darkContext(activity);
    }

    /** A context of {@code base} drawn by night, in the palette in force. */
    static Context darkContext(final Context base)
    {
        final Configuration night = new Configuration(base.getResources().getConfiguration());
        night.uiMode = (night.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
        final ContextThemeWrapper dark = new ContextThemeWrapper(base, R.style.AppTheme);
        dark.applyOverrideConfiguration(night);
        dark.getTheme().applyStyle(KqPalette.overlayInForce(true), true);
        return dark;
    }

    // ---- the control row (R7) ----

    private void collectLabels(final ViewGroup group)
    {
        for (int i = 0; i < group.getChildCount(); i++)
        {
            final View child = group.getChildAt(i);
            if (child instanceof TextView)
            {
                final TextView label = (TextView) child;
                labels.add(label);
                labelSizes.add(label.getTextSize());
                label.addTextChangedListener(new TextWatcher()
                {
                    @Override
                    public void beforeTextChanged(final CharSequence s, final int start, final int count, final int after)
                    {
                    }

                    @Override
                    public void onTextChanged(final CharSequence s, final int start, final int before, final int count)
                    {
                    }

                    @Override
                    public void afterTextChanged(final Editable s)
                    {
                        requestRelayout();
                    }
                });
            }
            else if (child instanceof ViewGroup)
            {
                collectLabels((ViewGroup) child);
            }
        }
    }

    private void fitLabels()
    {
        final TextPaint paint = new TextPaint();
        for (int i = 0; i < labels.size(); i++)
        {
            final TextView label = labels.get(i);
            final int room = label.getWidth() - label.getCompoundPaddingLeft() - label.getCompoundPaddingRight();
            if (room <= 0)
            {
                continue;
            }
            final float size = labelSizes.get(i);
            paint.set(label.getPaint());
            paint.setTextSize(size);
            final CharSequence text = label.getText();
            final float words = paint.measureText(text, 0, text.length());
            final float fitted = AirCallStage.labelSize(size, size * LABEL_MIN_SHARE, words, room);
            if (Math.abs(label.getTextSize() - fitted) > 0.5f)
            {
                label.setTextSize(TypedValue.COMPLEX_UNIT_PX, fitted);
            }
        }
    }

    /**
     * C07: one row, or two to a row where the widest words of the shown controls, at the smallest R7 lets them take,
     * do not fit the column they have in one row. Measured at the words' own sizes in the row's width as capRow
     * gives it, so the choice does not swing with what it changes.
     */
    private void fitRow(final int stageW)
    {
        final int cap = Math.round(AirCallStage.ROW_MAX_DP * density) + row.getPaddingLeft() + row.getPaddingRight();
        final int inner = Math.min(stageW - safe.left - safe.right, cap) - row.getPaddingLeft()
                          - row.getPaddingRight();
        final TextPaint paint = new TextPaint();
        int shown = 0;
        float widest = 0f;
        for (int i = 0; i < row.getChildCount(); i++)
        {
            final View column = row.getChildAt(i);
            if (column.getVisibility() == View.GONE)
            {
                continue;
            }
            shown++;
            final TextView label = labelOf(column);
            if ((label == null) || (label.length() == 0))
            {
                continue;
            }
            final int at = labels.indexOf(label);
            paint.set(label.getPaint());
            paint.setTextSize((at >= 0) ? labelSizes.get(at) : label.getTextSize());
            widest = Math.max(widest, paint.measureText(label.getText(), 0, label.length()));
        }
        if ((shown == 0) || (inner <= 0))
        {
            return;
        }
        final boolean two = AirCallStage.controlsInTwoRows(ringing, widest, LABEL_MIN_SHARE, inner / (float) shown);
        if (two != twoRows)
        {
            twoRows = two;
            applyRow();
        }
    }

    /** The words of a control's column; the expert button's empty pad is none. */
    @Nullable
    private static TextView labelOf(final View column)
    {
        if (!(column instanceof ViewGroup))
        {
            return null;
        }
        final ViewGroup group = (ViewGroup) column;
        for (int i = 0; i < group.getChildCount(); i++)
        {
            final View child = group.getChildAt(i);
            if ((child instanceof TextView) && (child.getId() != R.id.misc_button_pad))
            {
                return (TextView) child;
            }
        }
        return null;
    }

    /**
     * C07: the row as the state and the words want it: its paddings, so many controls to a row, each column a circle
     * over its words or, two to a row, a circle at the tap size with its words beside it. Changes only what differs.
     */
    private void applyRow()
    {
        row.setColumns(twoRows ? 2 : 0);
        final int sides = ringing ? ringSides : callSides;
        final int bottom = ringing ? ringBottom : callBottom;
        if ((row.getPaddingStart() != sides) || (row.getPaddingEnd() != sides) || (row.getPaddingTop() != rowTop)
            || (row.getPaddingBottom() != bottom))
        {
            row.setPaddingRelative(sides, rowTop, sides, bottom);
        }
        final int side = twoRows ? tapSide : (ringing ? ringSide : callSide);
        for (int i = 0; i < row.getChildCount(); i++)
        {
            if (!(row.getChildAt(i) instanceof LinearLayout))
            {
                continue;
            }
            final LinearLayout column = (LinearLayout) row.getChildAt(i);
            final int orientation = twoRows ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
            if (column.getOrientation() != orientation)
            {
                column.setOrientation(orientation);
            }
            column.setGravity(twoRows ? (Gravity.START | Gravity.CENTER_VERTICAL) : Gravity.CENTER_HORIZONTAL);
            for (int j = 0; j < column.getChildCount(); j++)
            {
                final View child = column.getChildAt(j);
                if (child instanceof ImageButton)
                {
                    sizeCircle(child, side);
                }
                else if ((child instanceof TextView) && (child.getId() != R.id.misc_button_pad))
                {
                    placeLabel((TextView) child);
                }
            }
        }
    }

    private static void sizeCircle(final View button, final int side)
    {
        final ViewGroup.LayoutParams lp = button.getLayoutParams();
        if ((lp.width != side) || (lp.height != side))
        {
            lp.width = side;
            lp.height = side;
            button.setLayoutParams(lp);
        }
    }

    /** Under the circle, centred, 8 under it; or beside it, 6 after it, at the start of the rest of the column. */
    private void placeLabel(final TextView label)
    {
        final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) label.getLayoutParams();
        final int width = twoRows ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
        final float weight = twoRows ? 1f : 0f;
        final int start = twoRows ? labelStart : 0;
        final int top = twoRows ? 0 : labelTop;
        if ((lp.width != width) || (lp.weight != weight) || (lp.getMarginStart() != start) || (lp.topMargin != top))
        {
            lp.width = width;
            lp.weight = weight;
            lp.setMarginStart(start);
            lp.topMargin = top;
            label.setLayoutParams(lp);
        }
        final int gravity = twoRows ? (Gravity.START | Gravity.CENTER_VERTICAL) : Gravity.CENTER;
        if (label.getGravity() != gravity)
        {
            label.setGravity(gravity);
        }
    }

    /** R7: four columns of 96 dp at most, centred, inside the row's own side padding. */
    private void capRow(final int stageW)
    {
        final int cap = Math.round(AirCallStage.ROW_MAX_DP * density) + row.getPaddingLeft() + row.getPaddingRight();
        final int width = ((stageW - safe.left - safe.right) > cap) ? cap : ViewGroup.LayoutParams.MATCH_PARENT;
        final ViewGroup.LayoutParams lp = row.getLayoutParams();
        if (lp.width != width)
        {
            lp.width = width;
            row.setLayoutParams(lp);
        }
    }

    // ---- the two pictures (R2 to R6) ----

    /**
     * R5: what shows of the header (the tile, the words as wide as their longest line, the chip) and of the
     * control row (inside its padding), in stage px, for the small picture to keep clear of.
     */
    private void measureObstacles()
    {
        clear(headerBox);
        clear(rowBox);
        // C07: what shows of the top bar is kept clear as the header is.
        if (shown(topBar))
        {
            for (int i = 0; i < topBar.getChildCount(); i++)
            {
                final View child = topBar.getChildAt(i);
                if ((child.getVisibility() != View.VISIBLE) || (child.getWidth() <= 0) || (child.getHeight() <= 0))
                {
                    continue;
                }
                scratch.set(0, 0, child.getWidth(), child.getHeight());
                stage.offsetDescendantRectToMyCoords(child, scratch);
                union(headerBox, scratch);
            }
        }
        if (shown(head))
        {
            addWords(head);
        }
        if (shown(row))
        {
            scratch.set(row.getPaddingLeft(), row.getPaddingTop(), row.getWidth() - row.getPaddingRight(),
                        row.getHeight() - row.getPaddingBottom());
            stage.offsetDescendantRectToMyCoords(row, scratch);
            union(rowBox, scratch);
        }
    }

    /** What shows of a group's children to the header's box; the line of the name and the state by its words. */
    private void addWords(final ViewGroup group)
    {
        for (int i = 0; i < group.getChildCount(); i++)
        {
            final View child = group.getChildAt(i);
            if ((child.getVisibility() != View.VISIBLE) || (child.getWidth() <= 0) || (child.getHeight() <= 0))
            {
                continue;
            }
            if (child == titleLine)
            {
                addWords(titleLine);
                continue;
            }
            contentBounds(child, scratch);
            stage.offsetDescendantRectToMyCoords(child, scratch);
            union(headerBox, scratch);
        }
    }

    /** A child's own bounds; for words only as wide as their longest line, since they stand centred. */
    private static void contentBounds(final View child, final Rect out)
    {
        out.set(0, 0, child.getWidth(), child.getHeight());
        if (!(child instanceof TextView))
        {
            return;
        }
        final TextView text = (TextView) child;
        final Layout layout = text.getLayout();
        if ((layout == null) || (layout.getLineCount() <= 0))
        {
            return;
        }
        float left = Float.MAX_VALUE;
        float right = -Float.MAX_VALUE;
        for (int line = 0; line < layout.getLineCount(); line++)
        {
            left = Math.min(left, layout.getLineLeft(line));
            right = Math.max(right, layout.getLineRight(line));
        }
        final int dx = text.getCompoundPaddingLeft() - text.getScrollX();
        out.left = Math.max(0, (int) Math.floor(left) + dx);
        out.right = Math.max(out.left, Math.min(child.getWidth(), (int) Math.ceil(right) + dx));
    }

    private static void clear(final float[] box)
    {
        box[0] = 0f;
        box[1] = 0f;
        box[2] = 0f;
        box[3] = 0f;
    }

    private static void union(final float[] box, final Rect r)
    {
        if ((box[2] <= box[0]) || (box[3] <= box[1]))
        {
            box[0] = r.left;
            box[1] = r.top;
            box[2] = r.right;
            box[3] = r.bottom;
            return;
        }
        box[0] = Math.min(box[0], r.left);
        box[1] = Math.min(box[1], r.top);
        box[2] = Math.max(box[2], r.right);
        box[3] = Math.max(box[3], r.bottom);
    }

    private boolean shown(final View view)
    {
        return view.isShown() && view.isLaidOut() && (view.getHeight() > 0);
    }

    private void makeBig(final View view)
    {
        view.animate().cancel();
        view.setTranslationZ(0f);
        view.setForeground(null);
        if (card.isEmpty())
        {
            setFrame(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            view.setClipToOutline(false);
            // R1: your camera on the stage stands on fixed-black where it is fitted.
            view.setBackground((view == selfBox) ? cameraBars : null);
            return;
        }
        // C07: the card, its corners clipping the picture, call-tile under the other person's until a frame comes.
        setFrame(view, card.width(), card.height());
        view.setTranslationX(card.left);
        view.setTranslationY(card.top);
        if (view.getOutlineProvider() != roundCard)
        {
            view.setOutlineProvider(roundCard);
        }
        view.setClipToOutline(true);
        view.setBackground((view == selfBox) ? cameraBars : cardGround);
    }

    private void makeSmall(final View view)
    {
        setFrame(view, tileW, tileH);
        view.setTranslationZ(tileZ);
        if (view.getOutlineProvider() != roundTile)
        {
            view.setOutlineProvider(roundTile);
        }
        view.setClipToOutline(true);
        view.setBackground((view == selfBox) ? selfGround : remoteGround);
        view.setForeground((view == selfBox) ? selfBorder : remoteBorder);
    }

    /**
     * The small tile takes the drag, the tap and the long press, and TalkBack's names for them; the big picture
     * goes back to what it does on its own: the other person's view to its zoom, your camera to nothing.
     */
    private void wire(final View small, final View big)
    {
        wiredSmall = small;
        small.setOnTouchListener(gestures);
        small.setOnClickListener(v -> swap());
        small.setOnLongClickListener(v -> toggleEnlarged());
        small.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        describeTile(small, small == remote);

        big.setOnTouchListener((big == remote) ? remote : null);
        big.setOnClickListener(null);
        big.setOnLongClickListener(null);
        big.setClickable(false);
        big.setLongClickable(false);
        ViewCompat.replaceAccessibilityAction(big, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                                              null, null);
        ViewCompat.replaceAccessibilityAction(big,
                                              AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                                              null, null);
        big.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private void setFrame(final View view, final int width, final int height)
    {
        final FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) view.getLayoutParams();
        final int gravity = Gravity.TOP | Gravity.LEFT;
        if ((lp.width != width) || (lp.height != height) || (lp.gravity != gravity) || (lp.leftMargin != 0)
            || (lp.topMargin != 0) || (lp.rightMargin != 0) || (lp.bottomMargin != 0))
        {
            lp.width = width;
            lp.height = height;
            lp.gravity = gravity;
            lp.setMargins(0, 0, 0, 0);
            view.setLayoutParams(lp);
        }
    }

    /** TalkBack names the small picture and says what a double tap and a long press do to it. */
    private void describeTile(final View view, final boolean theirs)
    {
        view.setContentDescription(activity.getString(theirs ? R.string.air_call_their_view : R.string.air_call_self_view));
        ViewCompat.replaceAccessibilityAction(view, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                                              activity.getString(R.string.air_call_swap_views), null);
        ViewCompat.replaceAccessibilityAction(view,
                                              AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                                              activity.getString(tiles.enlarged() ? R.string.air_call_view_smaller
                                                                                  : R.string.air_call_view_bigger),
                                              null);
    }

    private void swap()
    {
        if (!swappable || !remote.hasStagePicture() || !ownPictureShown())
        {
            return;
        }
        tiles.swap();
        relayout();
        final View small = tiles.swapped() ? remote : selfBox;
        // KHANDAQ (accessibility A, docs/SPOKEN.md): the tap that swapped them was the person's own, and the small
        // picture they moved takes the screen reader's focus, which says what it is; the picture tapped is the big one
        // now, which a screen reader does not see. A finger with no screen reader moves no focus.
        small.performAccessibilityAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    private boolean toggleEnlarged()
    {
        tiles.toggleEnlarged();
        relayout();
        describeTile(tiles.swapped() ? remote : selfBox, tiles.swapped());
        return true;
    }

    private void moveTo(final View view, final float x, final float y, final boolean animate)
    {
        if (animate && !AirUi.reducedMotion())
        {
            settling = true;
            view.animate()
                .translationX(x)
                .translationY(y)
                .setDuration(AirUi.duration(activity, R.integer.kq_dur_layout))
                .setInterpolator(AnimationUtils.loadInterpolator(activity, R.interpolator.kq_ease_out))
                .setListener(settled)
                .start();
            return;
        }
        view.animate().cancel();
        settling = false;
        view.setTranslationX(x);
        view.setTranslationY(y);
    }

    private static void setVisible(final View view, final boolean visible)
    {
        final int next = visible ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != next)
        {
            view.setVisibility(next);
        }
    }

    /**
     * R6: drag the small picture anywhere on the stage; let go, it goes to the corner whose place lies nearest
     * to where it was thrown. A tap is a click (swap) and a long press a long click (bigger), so TalkBack reaches
     * both.
     */
    private final class TileGestures implements View.OnTouchListener
    {
        private final int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        private final Runnable longPress = this::onLongPress;
        @Nullable
        private VelocityTracker velocity = null;
        @Nullable
        private View target = null;
        private float downX;
        private float downY;
        private float startX;
        private float startY;
        private boolean moved;
        private boolean longPressed;

        @Override
        public boolean onTouch(final View v, final MotionEvent event)
        {
            switch (event.getActionMasked())
            {
                case MotionEvent.ACTION_DOWN:
                    target = v;
                    downX = event.getRawX();
                    downY = event.getRawY();
                    v.animate().cancel();
                    settling = false;
                    startX = v.getTranslationX();
                    startY = v.getTranslationY();
                    moved = false;
                    longPressed = false;
                    if (velocity != null)
                    {
                        velocity.recycle();
                    }
                    velocity = VelocityTracker.obtain();
                    track(event);
                    v.setPressed(true);
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                {
                    track(event);
                    final float dx = event.getRawX() - downX;
                    final float dy = event.getRawY() - downY;
                    if (!moved && ((dx * dx + dy * dy) > (float) (slop * slop)))
                    {
                        moved = true;
                        dragging = true;
                        v.removeCallbacks(longPress);
                        v.setPressed(false);
                        if (v.getParent() != null)
                        {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    if (moved)
                    {
                        v.setTranslationX(AirCallStage.clamp(startX + dx, 0f, stage.getWidth() - v.getWidth()));
                        v.setTranslationY(AirCallStage.clamp(startY + dy, 0f, stage.getHeight() - v.getHeight()));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    track(event);
                    v.removeCallbacks(longPress);
                    v.setPressed(false);
                    if (moved)
                    {
                        float vx = 0f;
                        float vy = 0f;
                        if (velocity != null)
                        {
                            velocity.computeCurrentVelocity(1000);
                            vx = velocity.getXVelocity();
                            vy = velocity.getYVelocity();
                        }
                        settle(v, vx, vy, false);
                    }
                    else if (!longPressed)
                    {
                        v.performClick();
                    }
                    reset();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    // KHANDAQ (task 23): the system took the touch (its own gesture, the screen leaving): the box
                    // goes back to the corner it had. It landed in the corner nearest to where the touch was taken.
                    v.removeCallbacks(longPress);
                    v.setPressed(false);
                    if (moved)
                    {
                        settle(v, 0f, 0f, true);
                    }
                    reset();
                    return true;
                default:
                    return true;
            }
        }

        /** The finger in screen pixels: the box moves under it, so its own coordinates would hardly change. */
        private void track(final MotionEvent event)
        {
            if (velocity == null)
            {
                return;
            }
            final MotionEvent onScreen = MotionEvent.obtain(event);
            onScreen.setLocation(event.getRawX(), event.getRawY());
            velocity.addMovement(onScreen);
            onScreen.recycle();
        }

        private void onLongPress()
        {
            final View v = target;
            if ((v != null) && !moved)
            {
                longPressed = true;
                v.setPressed(false);
                v.performLongClick();
            }
        }

        private void settle(final View v, final float vx, final float vy, final boolean cancelled)
        {
            dragging = false;
            tiles.setCorner(AirCallStage.releaseCorner(cancelled, tiles.corner(), v.getTranslationX(),
                                                       v.getTranslationY(), v.getWidth(), v.getHeight(), vx, vy,
                                                       area, obstacles, gap));
            relayout(true);
        }

        private void reset()
        {
            dragging = false;
            target = null;
            if (velocity != null)
            {
                velocity.recycle();
                velocity = null;
            }
        }
    }
}
