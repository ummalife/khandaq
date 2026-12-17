package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (calls stage, 26.11): the geometry of the call screen's stage, the rules one spec gives iOS,
 * Android and the desktop alike (R1 to R6 and R9): how the big picture scales, the size of your own
 * picture, the place it takes clear of the header and the controls and the corner a release snaps it to.
 * Plain numbers, no views, so the unit tests pin every rule (AirCallStageTest); AirCallStageController
 * applies them to the screen.
 */
final class AirCallStage
{
    /** R3: the short side of your own picture is this share of the stage's short side, in dp. */
    static final float SELF_SHARE = 0.26f;
    static final int SELF_MIN_DP = 88;
    static final int SELF_MAX_DP = 168;
    /** KHANDAQ (#130): a long press makes your own picture this much bigger, another one puts it back. */
    static final float SELF_ENLARGE = 2.2f;
    /** R6: a release lands where the picture's centre would be after this long at the speed it left with. */
    static final float SNAP_PROJECTION_S = 0.15f;
    /**
     * R9, C07 (redesign v2, the kit's .km-portrait): the person's tile of an audio call takes 48 % of the stage's
     * width up to 190 dp, the tokens {@code kq_ratio_call_portrait} and {@code kq_size_call_portrait}, held here so the
     * rule stays pure, and to the tokens by AirCallStageTest; with large text 36 % up to 138, so the words keep their
     * room. Its corners take {@code kq_ratio_call_portrait_corner} (AirCallStageController.sizePersonTile).
     */
    static final float AVATAR_WIDTH_SHARE = 0.48f;
    static final int AVATAR_MAX_DP = 190;
    static final float AVATAR_LARGE_TEXT_SHARE = 0.36f;
    static final int AVATAR_LARGE_TEXT_MAX_DP = 138;
    /** R11: in a short window the tile gives way to the room the middle leaves, and under this it stays out. */
    static final int AVATAR_MIN_DP = 64;
    /** R7: four columns of 96 at most, so the circles do not drift apart on a tablet. */
    static final int ROW_MAX_DP = 4 * 96;

    static final int CORNER_TOP_LEFT = 0;
    static final int CORNER_TOP_RIGHT = 1;
    static final int CORNER_BOTTOM_LEFT = 2;
    static final int CORNER_BOTTOM_RIGHT = 3;

    enum Scale
    {
        /** Covers the stage, the overflow cut off evenly. */
        FILL,
        /** Stands whole inside the stage, the rest in fixed-black. */
        FIT
    }

    private AirCallStage()
    {
    }

    /** Taller than wide; a square counts as landscape. */
    static boolean portrait(final float w, final float h)
    {
        return h > w;
    }

    /**
     * R1: a picture turned the way the stage is fills it; one turned the other way fits, so a landscape
     * camera on a portrait phone is never cut down to its middle third. Unknown sizes fill.
     */
    static Scale scaleFor(final float contentW, final float contentH, final float stageW, final float stageH)
    {
        if (!(contentW > 0f) || !(contentH > 0f) || !(stageW > 0f) || !(stageH > 0f))
        {
            return Scale.FILL;
        }
        return portrait(contentW, contentH) == portrait(stageW, stageH) ? Scale.FILL : Scale.FIT;
    }

    /** The one factor that takes the content to the stage's size, the same on both axes. */
    static float factor(final float contentW, final float contentH, final float stageW, final float stageH,
                        final Scale scale)
    {
        if (!(contentW > 0f) || !(contentH > 0f) || !(stageW > 0f) || !(stageH > 0f))
        {
            return 1f;
        }
        final float fx = stageW / contentW;
        final float fy = stageH / contentH;
        return scale == Scale.FILL ? Math.max(fx, fy) : Math.min(fx, fy);
    }

    /** R1: where the content stands, centred with its aspect kept, {left, top, right, bottom}; a fill overflows. */
    static float[] place(final float contentW, final float contentH, final float stageW, final float stageH,
                         final Scale scale)
    {
        if (!(contentW > 0f) || !(contentH > 0f) || !(stageW > 0f) || !(stageH > 0f))
        {
            return new float[]{0f, 0f, Math.max(0f, stageW), Math.max(0f, stageH)};
        }
        final float f = factor(contentW, contentH, stageW, stageH, scale);
        final float w = contentW * f;
        final float h = contentH * f;
        final float left = (stageW - w) / 2f;
        final float top = (stageH - h) / 2f;
        return new float[]{left, top, left + w, top + h};
    }

    /**
     * R2: what a TextureView needs to show a frame with its own aspect, {sx, sy} about the view's centre:
     * the view stretches every frame to its bounds, and this undoes the stretch, filling or fitting.
     */
    static float[] stretchUndo(final float frameW, final float frameH, final float viewW, final float viewH,
                               final Scale scale)
    {
        if (!(frameW > 0f) || !(frameH > 0f) || !(viewW > 0f) || !(viewH > 0f))
        {
            return new float[]{1f, 1f};
        }
        final float f = factor(frameW, frameH, viewW, viewH, scale);
        return new float[]{frameW * f / viewW, frameH * f / viewH};
    }

    /** R3: the short side of your own picture, dp: a quarter of the stage's short side, kept between the bounds. */
    static int selfShortSideDp(final float stageWdp, final float stageHdp)
    {
        final int s = Math.round(SELF_SHARE * Math.min(stageWdp, stageHdp));
        return Math.max(SELF_MIN_DP, Math.min(SELF_MAX_DP, s));
    }

    /**
     * R2, R3: the size of your own picture, px, {width, height}, for a stage in px. The box takes the aspect
     * of the frame as it shows (after the camera's turn), 3:4 portrait while that is not known yet.
     */
    static int[] selfSize(final float stageW, final float stageH, final float density, final float frameW,
                          final float frameH)
    {
        final boolean known = frameW > 0f && frameH > 0f;
        final float fw = known ? frameW : 3f;
        final float fh = known ? frameH : 4f;
        final float d = density > 0f ? density : 1f;
        final int shortDp = selfShortSideDp(stageW / d, stageH / d);
        final int longDp = Math.round(shortDp * (Math.max(fw, fh) / Math.min(fw, fh)));
        final int shortPx = Math.round(shortDp * d);
        final int longPx = Math.round(longDp * d);
        return portrait(fw, fh) ? new int[]{shortPx, longPx} : new int[]{longPx, shortPx};
    }

    /** KHANDAQ (#130): the long-pressed size, the same aspect, never past the area it stands in. */
    static int[] enlarged(final int[] size, final float maxW, final float maxH)
    {
        return fitInside(Math.round(size[0] * SELF_ENLARGE), Math.round(size[1] * SELF_ENLARGE), maxW, maxH);
    }

    /**
     * KHANDAQ (calls stage, 26.11): R11 for the long-pressed size. The biggest box from the plain size up to the
     * long-pressed one, aspect of the long-pressed one, that its corner (origin) still keeps the gap clear of
     * the obstacles. In a short window (a small phone, a phone on its side) the long press then grows your
     * picture only as far as the room between the header and the row allows, instead of laying it over the
     * name. The plain size when not even a bit more fits.
     */
    static int[] enlargedClear(final int corner, final float[] area, final int[] plain, final int[] wanted,
                               final float[][] obstacles, final float gap)
    {
        if (wanted[0] <= plain[0] || wanted[1] <= 0 || clearAt(corner, area, wanted[0], wanted[1], obstacles, gap))
        {
            return wanted;
        }
        // The last width known to fit and the first known not to; a smaller box never crosses more.
        int fits = plain[0];
        int fails = wanted[0];
        while (fails - fits > 1)
        {
            final int mid = (fits + fails) >>> 1;
            if (clearAt(corner, area, mid, heightFor(mid, wanted), obstacles, gap))
            {
                fits = mid;
            }
            else
            {
                fails = mid;
            }
        }
        return fits > plain[0] ? new int[]{fits, heightFor(fits, wanted)} : plain;
    }

    /** The height of a box this wide with the aspect of shape, floored as fitInside floors it. */
    private static int heightFor(final int w, final int[] shape)
    {
        return (int) Math.floor(w * (shape[1] / (double) shape[0]) + 1e-4);
    }

    /** Whether a w by h box in its corner (origin) keeps the gap clear of every obstacle. */
    private static boolean clearAt(final int corner, final float[] area, final float w, final float h,
                                   final float[][] obstacles, final float gap)
    {
        final float[] o = origin(corner, area, w, h, obstacles, gap);
        for (final float[] c : clearances(obstacles, gap, bottomSide(corner)))
        {
            if (o[0] < c[2] && o[0] + w > c[0] && o[1] < c[3] && o[1] + h > c[1])
            {
                return false;
            }
        }
        return true;
    }

    /** A box scaled down with its aspect kept until it fits maxW by maxH; never scaled up. */
    static int[] fitInside(final int w, final int h, final float maxW, final float maxH)
    {
        if (w <= 0 || h <= 0 || !(maxW > 0f) || !(maxH > 0f))
        {
            return new int[]{Math.max(0, w), Math.max(0, h)};
        }
        final double f = Math.min(maxW / (double) w, maxH / (double) h);
        if (f >= 1d)
        {
            return new int[]{w, h};
        }
        // The small epsilon keeps a side that lands exactly on the limit from flooring one pixel short.
        return new int[]{(int) Math.floor(w * f + 1e-4), (int) Math.floor(h * f + 1e-4)};
    }

    /**
     * R5: where your own picture may stand, {left, top, right, bottom}: the stage within its safe edges (the
     * cutout, the status bar, the gesture or button bar), the gap in from them.
     */
    static float[] ownArea(final float stageW, final float stageH, final float safeLeft, final float safeTop,
                           final float safeRight, final float safeBottom, final float gap)
    {
        final float left = safeLeft + gap;
        final float top = safeTop + gap;
        return new float[]{left, top, Math.max(left, stageW - safeRight - gap), Math.max(top, stageH - safeBottom - gap)};
    }

    /** R5: bottom-trailing, which is bottom-left in a right-to-left language. */
    static int defaultCorner(final boolean rtl)
    {
        return rtl ? CORNER_BOTTOM_LEFT : CORNER_BOTTOM_RIGHT;
    }

    static boolean rightSide(final int corner)
    {
        return corner == CORNER_TOP_RIGHT || corner == CORNER_BOTTOM_RIGHT;
    }

    static boolean bottomSide(final int corner)
    {
        return corner == CORNER_BOTTOM_LEFT || corner == CORNER_BOTTOM_RIGHT;
    }

    /**
     * R5: the top-left of your own picture in a corner of the area, the gap clear of what it would cross on
     * the stage, {x, y}. Each obstacle is {left, top, right, bottom} (what shows of the header, the control
     * row); an empty one counts for nothing. Crossing one sends a top corner down below it and a bottom corner
     * up above it, so on a wide stage the picture keeps its corner beside the row and the header. With no
     * room left it stays inside the area all the same; on an axis where it is bigger than the area it is
     * centred. The same rule as iOS (AirCallStage.ownRect).
     */
    static float[] origin(final int corner, final float[] area, final float w, final float h, final float[][] obstacles,
                          final float gap)
    {
        final float areaW = area[2] - area[0];
        final float areaH = area[3] - area[1];
        final float x = w > areaW ? area[0] + (areaW - w) / 2f : (rightSide(corner) ? area[2] - w : area[0]);
        if (h > areaH)
        {
            return new float[]{x, area[1] + (areaH - h) / 2f};
        }
        final boolean bottom = bottomSide(corner);
        float y = bottom ? area[3] - h : area[1];
        final float[][] clear = clearances(obstacles, gap, bottom);
        for (final float[] c : clear)
        {
            if (x < c[2] && x + w > c[0] && y < c[3] && y + h > c[1])
            {
                y = bottom ? c[1] - h : c[3];
            }
        }
        return new float[]{x, clamp(y, area[1], area[3] - h)};
    }

    /** The obstacles grown by the gap, the empty ones left out, in the order a corner meets them. */
    private static float[][] clearances(final float[][] obstacles, final float gap, final boolean fromBottom)
    {
        final List<float[]> list = new ArrayList<>();
        if (obstacles != null)
        {
            for (final float[] o : obstacles)
            {
                if (o != null && o[2] > o[0] && o[3] > o[1])
                {
                    list.add(new float[]{o[0] - gap, o[1] - gap, o[2] + gap, o[3] + gap});
                }
            }
        }
        // A top corner meets the highest first, a bottom corner the lowest.
        Collections.sort(list, (a, b) -> fromBottom ? Float.compare(b[3], a[3]) : Float.compare(a[1], b[1]));
        return list.toArray(new float[0][]);
    }

    /**
     * R6: the corner a release lands in. The box's centre goes on at the speed it was let go with (px per
     * second) for SNAP_PROJECTION_S, and the corner whose place (origin) lies nearest to that point wins.
     */
    static int snapCorner(final float left, final float top, final float w, final float h, final float vx,
                          final float vy, final float[] area, final float[][] obstacles, final float gap)
    {
        final float cx = left + w / 2f + vx * SNAP_PROJECTION_S;
        final float cy = top + h / 2f + vy * SNAP_PROJECTION_S;
        int nearest = CORNER_TOP_LEFT;
        double best = Double.MAX_VALUE;
        for (int corner = CORNER_TOP_LEFT; corner <= CORNER_BOTTOM_RIGHT; corner++)
        {
            final float[] o = origin(corner, area, w, h, obstacles, gap);
            final double d = Math.hypot(o[0] + w / 2f - cx, o[1] + h / 2f - cy);
            if (d < best)
            {
                best = d;
                nearest = corner;
            }
        }
        return nearest;
    }

    /** R6: a dragged picture stays where it can be seen and caught again: v between min and max. */
    static float clamp(final float v, final float min, final float max)
    {
        if (max < min)
        {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }

    /**
     * The turn the other person's picture still needs on screen, clockwise degrees: the phone's own turn
     * (deviceOrientation, the 0, 90, 180 or 270 CallingActivity reads from the accelerometer) less what the
     * display turned by itself. A phone held to portrait turns nothing, so the picture turns all the way; a
     * tablet that turns its display needs nothing more.
     */
    static int remainingRotation(final int deviceOrientation, final int displayRotation)
    {
        final int needed = quarter(360 - quarter(deviceOrientation));
        return quarter(needed - quarter(displayRotation));
    }

    /** Degrees brought to the nearest of 0, 90, 180 and 270. */
    static int quarter(final int degrees)
    {
        int d = degrees % 360;
        if (d < 0)
        {
            d += 360;
        }
        return ((d + 45) / 90 % 4) * 90;
    }

    /**
     * The turn a camera preview needs on a display turned displayRotation degrees (Camera.setDisplayOrientation,
     * as its documentation computes it): the sensor's own mounting, mirrored for the front camera.
     */
    static int cameraDisplayOrientation(final boolean front, final int sensorOrientation, final int displayRotation)
    {
        final int sensor = quarter(sensorOrientation);
        final int display = quarter(displayRotation);
        if (front)
        {
            return quarter(360 - (sensor + display) % 360);
        }
        return quarter(sensor - display + 360);
    }

    /**
     * KHANDAQ (task 23, 06.12.2026): the turn the frames we send need so the other person sees us upright,
     * clockwise degrees: the camera's mounting (sensorOrientation) and how the phone is held (devicePosture, the 0,
     * 90, 180 or 270 CallingActivity reads from the accelerometer in the phone's own axes). The display does not
     * count: the camera's buffer is the sensor's whatever the display does, and adding the display's turn sent us
     * sideways wherever the display turns with the phone (a tablet, a large screen, a window).
     */
    static int sendRotation(final boolean front, final int sensorOrientation, final int devicePosture)
    {
        final int held = quarter(360 - quarter(devicePosture));
        final int sensor = quarter(sensorOrientation);
        if (front)
        {
            return quarter(sensor + held);
        }
        return quarter(sensor - held + 360);
    }

    /**
     * R6 and task 23: where the box lands when a drag ends. Let go, in the corner it was thrown at (snapCorner);
     * taken by the system (ACTION_CANCEL: a gesture of the system, the screen leaving), in the corner it had.
     */
    static int releaseCorner(final boolean cancelled, final int corner, final float left, final float top,
                             final float w, final float h, final float vx, final float vy, final float[] area,
                             final float[][] obstacles, final float gap)
    {
        if (cancelled)
        {
            return corner;
        }
        return snapCorner(left, top, w, h, vx, vy, area, obstacles, gap);
    }

    /** The frame as it shows after a preview turn, {width, height}: a quarter turn trades the sides. */
    static int[] shownFrame(final int width, final int height, final int orientation)
    {
        return sideways(orientation) ? new int[]{height, width} : new int[]{width, height};
    }

    /** True when the frame shows turned a quarter, so its width and height trade places on screen. */
    static boolean sideways(final int rotation)
    {
        return quarter(rotation) % 180 == 90;
    }

    /**
     * R9: with no video either way (an audio call, a call that still rings, both cameras off) the person
     * stands in the middle of the screen with their tile; as soon as a picture shows, theirs or yours, the
     * header goes to the top and leaves the stage to it. iOS decides the same (CallActiveController).
     */
    static boolean personInMiddle(final boolean remotePictureShown, final boolean ownPictureShown)
    {
        return !remotePictureShown && !ownPictureShown;
    }

    /**
     * R4, #247: your camera's box is up in a video call from the moment its camera is to open, with its ground until
     * the first frame, and out of an audio call. KHANDAQ (calls, 27.11): the preview is a TextureView since the calls
     * stage (0.2.70), and a TextureView makes its texture only when it is drawn (TextureView.draw ->
     * getTextureLayer): in the box that stayed hidden until the camera had opened it never was, so the camera never
     * opened, the other side saw nothing, and a video call waited 16 s for the camera before it rang.
     */
    static boolean ownBoxUp(final boolean audioCall, final boolean cameraOpened, final boolean cameraOpening)
    {
        return !audioCall && (cameraOpened || cameraOpening);
    }

    // ---- Task 33 (15.12.2026): their video in any call, our camera switched on and off in the middle of one ----

    /** toxav's flags of the other side of a call (TOXAV_FRIEND_CALL_STATE). */
    static final int CALL_STATE_ERROR = 1;
    static final int CALL_STATE_FINISHED = 2;
    static final int CALL_STATE_SENDING_V = 8;

    /**
     * Task 33: a frame of theirs goes on the stage when it is from the person of the call, the screen is on (the
     * proximity sensor turns it off at the ear) and their video is on as the last state of the call said
     * (theySendVideo), whatever the call began as: the stage turns to it with the first one (personInMiddle). It was
     * dropped while our side went with sound alone, so the video of a video call answered with Answer, and the camera
     * an iPhone turned on in an audio call, never showed while the sound went on.
     */
    static boolean showsTheirFrame(final boolean ofTheCall, final boolean screenOn, final boolean theirVideoOn)
    {
        return ofTheCall && screenOn && theirVideoOn;
    }

    /** Task 33: a state of a call that goes on: neither empty nor ended nor failed. Only such a state says of video. */
    static boolean callGoesOn(final int callState)
    {
        return (callState != 0) && ((callState & (CALL_STATE_FINISHED | CALL_STATE_ERROR)) == 0);
    }

    /**
     * Task 33: a state of a call that goes on says whether they send video (SENDING_V). When it says no, their picture
     * comes off the stage, the person back in the middle (R9), and frames still on their way are dropped until a state
     * says yes again: a stopped camera of theirs stayed frozen on the stage, and a last frame decoded after the stop put
     * it back. A call answered with Answer gets no state until they change something, so their video counts as on until
     * a state says otherwise.
     */
    static boolean theySendVideo(final int callState)
    {
        return (callState & CALL_STATE_SENDING_V) != 0;
    }

    /**
     * Task 33: Camera, the switch of our camera, stands in the row of every call once it is answered, ours or
     * theirs, as on iOS and the desktop: on in a video call, off in one that goes with sound alone (an audio call, a
     * video call answered with Answer), where it starts our picture in the middle of the call. Not while a call
     * rings: that row is Decline, With video and Answer.
     */
    static boolean cameraSwitchShown(final boolean ringing)
    {
        return !ringing;
    }

    /**
     * Task 33: toxav takes a video rate of the settings or of its own suggestions only while our camera is on; with the
     * camera off the rate is kept for it. zoff's toxav flips the video capability the other side reads with every rate
     * of 0 (an XOR), and the encoder's minimum (TOXAV_ENCODER_VIDEO_MIN_BITRATE, set as every call starts) raises a
     * rate of 0 without telling them, so a rate of 0 given to a call that goes with sound alone told them we send video.
     */
    static boolean givesVideoRate(final boolean cameraOn)
    {
        return cameraOn;
    }

    /**
     * Task 33: the video rates toxav is given, in this order, to start our picture in the middle of a call. A rate given
     * straight onto a rate the encoder's minimum raised never tells the other side; 0 first leaves the call's rate at 0
     * (flipping the capability on, or leaving a rate of 0 as it is), and the call's rate after it turns the capability
     * on, from any start.
     */
    static long[] cameraOnRates(final long callVideoBitRate)
    {
        return new long[]{0, Math.max(1, callVideoBitRate)};
    }

    /** R9, C07: the tile of an audio call, dp, of the stage's width in dp; smaller with large text. */
    static int avatarDp(final float stageWidthDp, final boolean largeText)
    {
        final float share = largeText ? AVATAR_LARGE_TEXT_SHARE : AVATAR_WIDTH_SHARE;
        final int most = largeText ? AVATAR_LARGE_TEXT_MAX_DP : AVATAR_MAX_DP;
        return Math.max(0, Math.min(most, Math.round(stageWidthDp * share)));
    }

    /**
     * R9, R11: the side the person's tile takes, px: its own size while the middle has room for it, smaller in
     * a short window (landscape, split screen), and none under minSide, so the name and the state never get
     * cut off for it.
     */
    static int avatarSide(final int preferredSide, final int room, final int minSide)
    {
        return room >= minSide ? Math.min(preferredSide, room) : 0;
    }

    /**
     * R7: the size a one-line label takes so its words fit the column: its own size while they fit, else
     * smaller in proportion, but never under minSize (where the end is cut off instead).
     */
    static float labelSize(final float size, final float minSize, final float wordsWidth, final float room)
    {
        if (!(wordsWidth > 0f) || !(room > 0f) || wordsWidth <= room)
        {
            return size;
        }
        return Math.max(minSize, size * room / wordsWidth);
    }

    /**
     * C07 (redesign v2, the kit's large text): the controls of a call stand in two columns, each circle at the tap size
     * with its words beside it, when the words of one of them, at the smallest R7 lets them take, still do not fit the
     * column they have in one row. A ringing call keeps its row of three, whose circles stay large to answer.
     *
     * @param widestWords the widest words of the shown controls at their own size, px
     * @param minShare    R7's smallest share of a label's size
     * @param columnRoom  the room of the words in one column of the row as one row, px
     */
    static boolean controlsInTwoRows(final boolean ringing, final float widestWords, final float minShare,
                                     final float columnRoom)
    {
        return !ringing && (widestWords > 0f) && (columnRoom > 0f) && (widestWords * minShare > columnRoom);
    }

    /**
     * C07 (redesign v2, the kit's .km-video): with a picture on the stage the big picture is a card, the room between
     * the top bar and the row (the head zone, inside the safe edges) {@code inset} in from its sides, {left, top,
     * right, bottom}; none (null) with the person in the middle, in picture in picture (the picture fills the window)
     * or where the zone leaves no room.
     */
    static int[] videoCard(final boolean personInMiddle, final boolean pictureInPicture, final int zoneLeft,
                           final int zoneTop, final int zoneRight, final int zoneBottom, final int inset)
    {
        if (personInMiddle || pictureInPicture)
        {
            return null;
        }
        final int left = zoneLeft + inset;
        final int right = zoneRight - inset;
        return ((right > left) && (zoneBottom > zoneTop)) ? new int[]{left, zoneTop, right, zoneBottom} : null;
    }

    /** R6: which picture is big. A tap swaps them, another one swaps them back; the corner stays. */
    static final class Tiles
    {
        private boolean swapped;
        private boolean enlarged;
        private int corner;

        Tiles(final int corner)
        {
            this.corner = corner;
        }

        boolean remoteIsBig()
        {
            return !swapped;
        }

        boolean swapped()
        {
            return swapped;
        }

        void swap()
        {
            swapped = !swapped;
        }

        /** Back to the other person big, as when your camera goes away. */
        void unswap()
        {
            swapped = false;
        }

        boolean enlarged()
        {
            return enlarged;
        }

        void toggleEnlarged()
        {
            enlarged = !enlarged;
        }

        void setEnlarged(final boolean next)
        {
            enlarged = next;
        }

        int corner()
        {
            return corner;
        }

        void setCorner(final int next)
        {
            corner = next;
        }
    }
}
