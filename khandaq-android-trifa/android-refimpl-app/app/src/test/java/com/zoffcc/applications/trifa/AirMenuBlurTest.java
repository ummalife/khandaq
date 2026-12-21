package com.zoffcc.applications.trifa;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #186, design/DESIGN.md "The menu, the choice, the light on a message"): under the menu of a message
 * what the dim covers is blurred as well, the message kept sharp in its shape, the header as it is; the blur comes as
 * the dim does, once the menu's window is on the display, goes at once as the menu begins to go, and the dim only once
 * the screen has drawn itself clear. Here the parts it lies on, its radius, the shapes it keeps, the way it comes and
 * goes, what it does when it cannot be laid and on Android 11, then the wiring of the menu.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirMenuBlurTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final float[] CORNERS = {18f, 18f, 18f, 18f, 4f, 4f, 18f, 18f};
    /** The time of the dim's way in here. */
    private static final long SLOW_MS = 2000L;

    /** What the blur told its effects: "blur part radius [shapes]", "clear part", "drawn part" and "shown part". */
    private static final class Told implements AirMenuBlur.Effects
    {
        final Map<View, String> names = new IdentityHashMap<>();
        final List<String> said = new ArrayList<>();
        RuntimeException fails = null;
        RuntimeException drawingFails = null;
        RuntimeException showingFails = null;
        /** What waits for the screen to draw itself: the frame comes when the test runs it. */
        Runnable drawn = null;
        /** What waits for the menu's window to show: it does when the test runs it. */
        Runnable shown = null;

        @Override
        public void blur(final View view, final float radius, final List<AirMenuHighlightUi.Cutout> sharp)
        {
            if (fails != null)
            {
                throw fails;
            }
            final List<String> shapes = new ArrayList<>();
            for (final AirMenuHighlightUi.Cutout cut : sharp)
            {
                shapes.add(cut.box().toShortString() + cut.shown().toShortString());
            }
            said.add("blur " + names.get(view) + " " + radius + " " + shapes);
        }

        @Override
        public void clear(final View view)
        {
            said.add("clear " + names.get(view));
        }

        @Override
        public void afterDrawn(final View view, final Runnable then)
        {
            if (drawingFails != null)
            {
                throw drawingFails;
            }
            said.add("drawn " + names.get(view));
            drawn = then;
        }

        @Override
        public void afterShown(final View view, final Runnable then)
        {
            if (showingFails != null)
            {
                throw showingFails;
            }
            said.add("shown " + names.get(view));
            shown = then;
        }

        /** What was said since the last time, and nothing more. */
        List<String> since()
        {
            final List<String> now = new ArrayList<>(said);
            said.clear();
            return now;
        }
    }

    /** A chat's screen as the two chats lay it out: the header, a rule, a band not shown, the body with the log. */
    private static final class Screen
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final LinearLayout root = new LinearLayout(activity);
        final View header = new View(activity);
        final View rule = new View(activity);
        final View band = new View(activity);
        final FrameLayout body = new FrameLayout(activity);
        final FrameLayout log = new FrameLayout(activity);
        final Told told = new Told();

        Screen()
        {
            root.setOrientation(LinearLayout.VERTICAL);
            root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 56));
            root.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            band.setVisibility(View.GONE);
            root.addView(band, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 30));
            root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            body.addView(log, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.MATCH_PARENT));
            activity.setContentView(root);
            shadowOf(Looper.getMainLooper()).idle();
            told.names.put(root, "root");
            told.names.put(rule, "rule");
            told.names.put(band, "band");
            told.names.put(body, "body");
        }

        View content()
        {
            return activity.findViewById(android.R.id.content);
        }

        /** Where the body's top left corner stands in the window. */
        int[] bodyAt()
        {
            final int[] at = new int[2];
            body.getLocationInWindow(at);
            return at;
        }
    }

    /** What waits for the next frame {@code windows} commits, taken as the window's own ViewRootImpl takes it. */
    private static List<Runnable> frames(final ViewTreeObserver windows)
    {
        final List<Runnable> waiting = ReflectionHelpers.callInstanceMethod(windows, "captureFrameCommitCallbacks");
        return (waiting == null) ? Collections.<Runnable>emptyList() : waiting;
    }

    /** A bubble's shape in the window's coordinates: its box, and what of it shows. */
    private static AirMenuHighlightUi.Cutout cut(final Rect box, final Rect shown)
    {
        return new AirMenuHighlightUi.Cutout(new Rect(box), new Rect(shown), CORNERS);
    }

    @Test
    public void the_radius_follows_the_dim_to_a_half_pixel()
    {
        assertEquals(0f, AirMenuBlur.radius(44f, 0f), 0f);
        assertEquals(0f, AirMenuBlur.radius(44f, -0.2f), 0f);
        assertEquals(0f, AirMenuBlur.radius(44f, Float.NaN), 0f);
        assertEquals(0f, AirMenuBlur.radius(0f, 1f), 0f);
        assertEquals(44f, AirMenuBlur.radius(44f, 1f), 0f);
        assertEquals("never more than at the whole dim", 44f, AirMenuBlur.radius(44f, 1.4f), 0f);
        assertEquals(22f, AirMenuBlur.radius(44f, 0.5f), 0f);
        assertEquals(3.5f, AirMenuBlur.radius(10f, 0.33f), 0f);
        assertEquals("the first frames of the fade lay nothing", 0f, AirMenuBlur.radius(10f, 0.02f), 0f);
        // The radius of the kit: space-16, as RenderEffect takes it.
        assertEquals(16f, BubbleTokens.dimension("air_message_menu_blur"), 0f);
        assertEquals(BubbleTokens.dimension("kq_space_16"), BubbleTokens.dimension("air_message_menu_blur"), 0f);
    }

    @Test
    public void the_blur_lies_where_the_dim_lies_and_the_header_stays()
    {
        final Screen screen = new Screen();
        final ViewGroup content = (ViewGroup) screen.content();
        // The view that holds the header is looked into; the header itself is left; a band not shown is a part too,
        // since it may come while the menu is up.
        assertEquals(Arrays.asList(screen.rule, screen.band, screen.body), AirMenuBlur.parts(content, screen.header));
        // With no header shown, the dim covers all of the screen, and so does the blur.
        assertEquals(Collections.singletonList(screen.root), AirMenuBlur.parts(content, null));
        assertTrue(AirMenuBlur.holds(screen.body, screen.log));
        assertTrue(AirMenuBlur.holds(screen.log, screen.log));
        assertFalse(AirMenuBlur.holds(screen.rule, screen.log));
        assertFalse(AirMenuBlur.holds(screen.log, screen.body));

        // A header in a bar of its own: what else the bar holds is blurred.
        final LinearLayout bar = new LinearLayout(screen.activity);
        final View subtitle = new View(screen.activity);
        screen.root.removeView(screen.header);
        bar.addView(screen.header);
        bar.addView(subtitle);
        screen.root.addView(bar, 0);
        assertEquals(Arrays.asList(subtitle, screen.rule, screen.band, screen.body),
                     AirMenuBlur.parts(content, screen.header));

        assertNotNull(AirMenuBlur.of(content, screen.header, screen.log, 44f, screen.told));
        assertNull("a log outside the screen's content keeps nothing sharp: no blur",
                   AirMenuBlur.of(content, screen.header, new View(screen.activity), 44f, screen.told));
        assertNull(AirMenuBlur.of(null, screen.header, screen.log, 44f, screen.told));
        assertTrue("nothing is laid before the dim comes", screen.told.said.isEmpty());
    }

    @Test
    public void the_message_stays_sharp_and_the_blur_comes_and_goes_with_the_dim()
    {
        final Screen screen = new Screen();
        final AirMenuBlur blur = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(blur);
        final int[] at = screen.bodyAt();
        final Rect box = new Rect(at[0] + 20, at[1] + 100, at[0] + 220, at[1] + 180);
        final List<AirMenuHighlightUi.Cutout> lights = new ArrayList<>(Collections.singletonList(cut(box, box)));
        final String sharp = "[" + new Rect(20, 100, 220, 180).toShortString() + new Rect(20, 100, 220, 180)
                .toShortString() + "]";

        // The menu is unseen until it comes in (it may wait for the keyboard): nothing.
        blur.fade(0f);
        blur.keepSharp(lights);
        assertEquals(Collections.emptyList(), screen.told.since());
        // The shapes are copied: the scrim moves its own into its window afterwards.
        lights.get(0).offset(0, -at[1]);
        blur.fade(1f);
        assertEquals(Arrays.asList("blur rule 44.0 []", "blur band 44.0 []", "blur body 44.0 " + sharp),
                     screen.told.since());

        // Every frame the scrim follows the message: the same place lays nothing again.
        blur.keepSharp(Collections.singletonList(cut(box, box)));
        assertEquals(Collections.emptyList(), screen.told.since());
        // The log moved under the menu: the shape kept sharp moves with it, in the part that holds the log alone.
        final Rect moved = new Rect(box);
        moved.offset(0, -120);
        final Rect shows = new Rect(moved);
        shows.top = at[1];
        blur.keepSharp(Collections.singletonList(cut(moved, shows)));
        assertEquals(Collections.singletonList("blur body 44.0 [" + new Rect(20, -20, 220, 60).toShortString()
                                               + new Rect(20, 0, 220, 60).toShortString() + "]"),
                     screen.told.since());

        // The dim goes: the blur with it, then nothing.
        blur.fade(0.5f);
        assertEquals(3, screen.told.since().size());
        blur.fade(0f);
        assertEquals(Arrays.asList("clear rule", "clear band", "clear body"), screen.told.since());

        // The window went: every part as it was, and nothing from then on.
        blur.fade(1f);
        screen.told.since();
        blur.clear();
        assertEquals(Arrays.asList("clear rule", "clear band", "clear body"), screen.told.since());
        blur.fade(0.7f);
        blur.keepSharp(Collections.singletonList(cut(box, box)));
        assertEquals(Collections.emptyList(), screen.told.since());
    }

    /** The radii laid on the body since the last time, in order. */
    private static List<Float> radii(final Told told)
    {
        final List<Float> radii = new ArrayList<>();
        for (final String one : told.since())
        {
            if (one.startsWith("blur body "))
            {
                radii.add(Float.parseFloat(one.split(" ")[2]));
            }
        }
        return radii;
    }

    @Test
    public void the_blur_comes_only_once_the_menus_window_is_on_the_display()
    {
        final Screen screen = new Screen();
        final View menu = new View(screen.activity);
        screen.told.names.put(menu, "menu");
        final LinearInterpolator curve = new LinearInterpolator();

        // The dim began to come in: the window it is in may not show yet, so nothing is blurred until it does.
        final AirMenuBlur blur = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(blur);
        blur.comeIn(menu, SLOW_MS, curve);
        // Every frame of the dim asks: once is enough.
        blur.comeIn(menu, SLOW_MS, curve);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2000));
        assertEquals(Collections.singletonList("shown menu"), screen.told.since());
        // It shows: the blur comes from none in the time and on the curve of the dim, step by step as its frames come.
        assertNull(blur.coming());
        screen.told.shown.run();
        final ValueAnimator coming = blur.coming();
        assertNotNull(coming);
        coming.pause();
        assertEquals(SLOW_MS, coming.getDuration());
        assertSame(curve, coming.getInterpolator());
        assertEquals("none at its start", Collections.emptyList(), screen.told.since());
        coming.setCurrentFraction(0.25f);
        assertEquals(Collections.singletonList(11f), radii(screen.told));
        coming.setCurrentFraction(0.5f);
        assertEquals(Collections.singletonList(22f), radii(screen.told));
        coming.setCurrentFraction(1f);
        assertEquals(Collections.singletonList(44f), radii(screen.told));
        coming.end();
        // The window may be told of twice (its focus, the latest time): the blur does not come again.
        screen.told.shown.run();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
        assertEquals(Collections.emptyList(), screen.told.since());

        // The menu went before it showed: nothing comes, and it went at once, for nothing was blurred.
        final int[] went = {0};
        final AirMenuBlur gone = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(gone);
        gone.comeIn(menu, SLOW_MS, curve);
        gone.clearThen(() -> went[0]++);
        assertEquals(1, went[0]);
        screen.told.since();
        screen.told.shown.run();
        assertNull(gone.coming());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SLOW_MS * 2));
        assertEquals(Collections.emptyList(), screen.told.since());

        // It goes while the blur comes in: clear, and nothing after.
        final AirMenuBlur cut = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(cut);
        cut.comeIn(menu, SLOW_MS, curve);
        screen.told.shown.run();
        final ValueAnimator partly = cut.coming();
        assertNotNull(partly);
        partly.pause();
        partly.setCurrentFraction(0.5f);
        assertEquals(Collections.singletonList(22f), radii(screen.told));
        cut.clear();
        assertEquals(Arrays.asList("clear rule", "clear band", "clear body"), screen.told.since());
        assertFalse("its way in stops", partly.isStarted());
        partly.setCurrentFraction(0.9f);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SLOW_MS * 2));
        assertEquals(Collections.emptyList(), screen.told.since());

        // A wait that cannot be set up: the blur comes without it.
        final AirMenuBlur unasked = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(unasked);
        screen.told.showingFails = new IllegalStateException("no window here");
        unasked.comeIn(menu, SLOW_MS, curve);
        assertNotNull(unasked.coming());
        unasked.coming().end();
        assertEquals(Collections.singletonList(44f), radii(screen.told));
    }

    @Test
    public void the_blur_goes_at_once_and_the_window_once_the_screen_drew_itself_clear()
    {
        final Screen screen = new Screen();
        final int[] went = {0};
        final Runnable go = () -> went[0]++;

        // Blurred: every part as it was at once, and the window waits for the frame that shows them so.
        final AirMenuBlur blur = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(blur);
        blur.fade(1f);
        screen.told.since();
        blur.clearThen(go);
        assertEquals(Arrays.asList("clear rule", "clear band", "clear body", "drawn body"), screen.told.since());
        assertEquals("the dim stays until the screen has drawn itself clear", 0, went[0]);
        // Nothing is laid while it waits: the scrim still follows the message on every frame.
        blur.fade(1f);
        blur.keepSharp(Collections.singletonList(cut(new Rect(0, 0, 10, 10), new Rect(0, 0, 10, 10))));
        assertEquals(Collections.emptyList(), screen.told.since());
        screen.told.drawn.run();
        assertEquals(1, went[0]);
        // The frame and the latest time may both come: the window goes once.
        screen.told.drawn.run();
        assertEquals(1, went[0]);

        // Nothing blurred (the menu goes before the blur came): the window goes at once, waiting for nothing.
        final AirMenuBlur unseen = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(unseen);
        unseen.fade(0f);
        unseen.clearThen(go);
        assertEquals(2, went[0]);
        assertEquals(Arrays.asList("clear rule", "clear band", "clear body"), screen.told.since());

        // A blur that failed is none: at once too.
        final AirMenuBlur failed = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(failed);
        screen.told.fails = new IllegalStateException("no blur here");
        failed.fade(1f);
        screen.told.fails = null;
        screen.told.since();
        failed.clearThen(go);
        assertEquals(3, went[0]);
        assertFalse(screen.told.since().contains("drawn body"));

        // A wait that cannot be set up never keeps the menu up.
        final AirMenuBlur stuck = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(stuck);
        stuck.fade(1f);
        screen.told.drawingFails = new IllegalStateException("no frames here");
        stuck.clearThen(go);
        assertEquals(4, went[0]);

        // Once: the first run alone.
        final AirMenuBlur.Once once = new AirMenuBlur.Once(go);
        once.run();
        once.run();
        assertEquals(5, went[0]);
    }

    @Test
    public void a_blur_that_cannot_be_laid_leaves_the_dim_alone_and_the_menu_up()
    {
        final Screen screen = new Screen();
        final AirMenuBlur blur = AirMenuBlur.of(screen.content(), screen.header, screen.log, 44f, screen.told);
        assertNotNull(blur);
        screen.told.fails = new IllegalStateException("no blur here");
        blur.fade(1f);
        assertEquals(Arrays.asList("clear rule", "clear band", "clear body"), screen.told.since());
        screen.told.fails = null;
        blur.fade(0.5f);
        blur.keepSharp(Collections.singletonList(cut(new Rect(0, 0, 10, 10), new Rect(0, 0, 10, 10))));
        assertEquals(Collections.emptyList(), screen.told.since());
    }

    @Test
    @Config(sdk = 30)
    public void android_11_keeps_the_dim_alone()
    {
        final Screen screen = new Screen();
        assertNull(AirMenuBlur.of(screen.activity, screen.log));
    }

    @Test
    public void the_mask_is_what_of_the_shape_shows()
    {
        final Rect box = new Rect(30, 200, 230, 280);
        assertEquals(new Rect(0, 0, 200, 80), AirMenuBlur.inMask(cut(box, box)));
        // Its top under the top of the log.
        assertEquals(new Rect(0, 30, 200, 80), AirMenuBlur.inMask(cut(box, new Rect(30, 230, 230, 280))));
        assertNull(AirMenuBlur.inMask(cut(box, new Rect(300, 230, 400, 280))));
        assertNull(AirMenuBlur.inMask(cut(new Rect(30, 200, 30, 280), new Rect(30, 200, 30, 280))));

        // A copy in another view's coordinates leaves the scrim's own as it is.
        final AirMenuHighlightUi.Cutout scrims = cut(box, box);
        final AirMenuHighlightUi.Cutout moved = scrims.moved(-30, -200);
        assertEquals(new Rect(0, 0, 200, 80), moved.box());
        assertEquals(box, scrims.box());
        assertSame(CORNERS, moved.radii());
    }

    @Test
    public void render_effects_lay_the_blur_and_take_it_off()
    {
        final Screen screen = new Screen();
        final AirMenuBlur.Effects rendered = new AirMenuBlur.Rendered();
        final Rect box = new Rect(20, 100, 220, 180);
        rendered.blur(screen.body, 44f, Collections.singletonList(cut(box, new Rect(20, 120, 220, 180))));
        rendered.blur(screen.rule, 44f, Collections.<AirMenuHighlightUi.Cutout>emptyList());
        rendered.clear(screen.body);
        rendered.clear(screen.rule);

        // The window waits for the frame committed (as the screen's ViewRootImpl runs what it captured), once.
        final int[] went = {0};
        rendered.afterDrawn(screen.body, new AirMenuBlur.Once(() -> went[0]++));
        assertEquals(0, went[0]);
        final List<Runnable> committed = ReflectionHelpers.callInstanceMethod(screen.body.getViewTreeObserver(),
                                                                              "captureFrameCommitCallbacks");
        assertEquals(1, committed.size());
        committed.get(0).run();
        assertEquals(1, went[0]);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirMenuBlur.DRAWN_LATEST_MS * 2));
        assertEquals("the latest time was let go of with the frame", 1, went[0]);
        // A screen that draws nothing lets it go at the latest time.
        rendered.afterDrawn(screen.body, new AirMenuBlur.Once(() -> went[0]++));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirMenuBlur.DRAWN_LATEST_MS - 1));
        assertEquals(1, went[0]);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
        assertEquals(2, went[0]);
        final List<Runnable> left = ReflectionHelpers.callInstanceMethod(screen.body.getViewTreeObserver(),
                                                                         "captureFrameCommitCallbacks");
        assertTrue("the frame's call was taken back", (left == null) || left.isEmpty());

        // The menu's window shows once it takes the focus; the blur waits for the frame it draws after that.
        final ViewTreeObserver windows = screen.body.getViewTreeObserver();
        ReflectionHelpers.setField(ReflectionHelpers.getField(screen.body, "mAttachInfo"), "mHasWindowFocus", false);
        rendered.afterShown(screen.body, new AirMenuBlur.Once(() -> went[0]++));
        assertEquals(Collections.emptyList(), frames(windows));
        ReflectionHelpers.callInstanceMethod(windows, "dispatchOnWindowFocusChange",
                                             ClassParameter.from(boolean.class, false));
        assertEquals(Collections.emptyList(), frames(windows));
        ReflectionHelpers.callInstanceMethod(windows, "dispatchOnWindowFocusChange",
                                             ClassParameter.from(boolean.class, true));
        frames(windows).get(0).run();
        assertEquals(3, went[0]);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirMenuBlur.DRAWN_LATEST_MS * 3));
        ReflectionHelpers.callInstanceMethod(windows, "dispatchOnWindowFocusChange",
                                             ClassParameter.from(boolean.class, true));
        assertEquals("asked once", Collections.emptyList(), frames(windows));
        assertEquals(3, went[0]);
        // One that holds the focus already (the menu waited for the keyboard): the next frame.
        ReflectionHelpers.setField(ReflectionHelpers.getField(screen.body, "mAttachInfo"), "mHasWindowFocus", true);
        rendered.afterShown(screen.body, new AirMenuBlur.Once(() -> went[0]++));
        frames(windows).get(0).run();
        assertEquals(4, went[0]);
        // One that never takes it: a frame after the latest time.
        ReflectionHelpers.setField(ReflectionHelpers.getField(screen.body, "mAttachInfo"), "mHasWindowFocus", false);
        rendered.afterShown(screen.body, new AirMenuBlur.Once(() -> went[0]++));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AirMenuBlur.DRAWN_LATEST_MS - 1));
        assertEquals(Collections.emptyList(), frames(windows));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1));
        frames(windows).get(0).run();
        assertEquals(5, went[0]);

        final String code = bare(read(JAVA + "AirMenuBlur.java"));
        // Clamped, so no edge goes dark or clear; the view as it is under the shapes alone, over its blur.
        assertTrue(code.contains("RenderEffect.createBlurEffect(radius,radius,Shader.TileMode.CLAMP);"));
        assertTrue(code.contains("RenderEffect.createBitmapEffect(mask(cut),from,to);"));
        assertTrue(code.contains("RenderEffect.createBlendModeEffect(RenderEffect.createOffsetEffect(0f,0f),shapes,"
                                 + "BlendMode.DST_IN);"));
        assertTrue(code.contains("view.setRenderEffect(RenderEffect.createBlendModeEffect(blurred,kept,"
                                 + "BlendMode.SRC_OVER));"));
        assertTrue(code.contains("shape.addRoundRect(0f,0f,box.width(),box.height(),cut.radii(),Path.Direction.CW);"));
        // RenderEffect only from Android 12, the header only while it shows, the radius of the kit.
        assertInOrder(bare(body(read(JAVA + "AirMenuBlur.java"),
                                "static AirMenuBlur of(final Activity activity, final View log)")),
                      "if(Build.VERSION.SDK_INT<Build.VERSION_CODES.S){returnnull;}",
                      "((header!=null)&&header.isShown())?header:null",
                      "R.dimen.air_message_menu_blur", "newRendered()");
    }

    @Test
    public void the_menu_lays_the_blur_with_its_light_and_takes_it_off_as_it_goes()
    {
        final String popup = read(JAVA + "AirMessagePopup.java");
        // With the light of the message, which the blur keeps sharp.
        assertInOrder(bare(body(popup, "private void light()")), "lit.watch(changes);",
                      "blur=AirMenuBlur.of(activity,list);", "catch(Exceptione)");
        // On every frame the scrim follows the message: the same shapes, in the window's coordinates, before the scrim
        // moves them into its own.
        assertInOrder(bare(body(popup, "private void cutScrim()")), "AirMenuHighlightUi.seen(list.getChildAt(i))",
                      "lights.add(light);", "under.keepSharp(lights);",
                      "light.offset(decorAt[0]-rootAt[0],decorAt[1]-rootAt[1]);", "scrim.leaveOut(lights);");
        // In as the scrim comes, from its first frame that is seen, once the window shows; at once then when animations
        // are off.
        assertTrue(bare(body(popup, "private void placeAndEnter()")).contains(
                "root.animate().alpha(1f).setDuration(motion.inMs).setInterpolator(out).setUpdateListener("
                + "dim->blurComes(out)).start();"));
        assertEquals("{finalAirMenuBlurunder=blur;if((under!=null)&&(root.getAlpha()>0f)){"
                     + "under.comeIn(root,motion.inMs,curve);}}",
                     bare(body(popup, "private void blurComes(final Interpolator curve)")));
        assertFalse("the blur has its own way in", bare(popup).contains("under.fade("));
        // Out at once as the menu begins to go, with the message; the dim fades once the screen has drawn itself clear.
        assertEquals("{if(closing){return;}closing=true;letGo();column.animate().cancel();root.animate().cancel();"
                     + "endBlurThen(()->root.animate().alpha(0f).setDuration(motion.outMs).withEndAction("
                     + "this::dismissNow).start());}", bare(body(popup, "private void close()")));
        assertFalse(bare(body(popup, "private void close()")).contains("blurComes"));
        // Back, or a touch beside the window: at once as before, once the screen has drawn itself clear; the window's
        // own dismissal (dismissNow, a screen that goes) as it is.
        assertTrue(bare(popup).contains("publicvoiddismiss(){if(closing){super.dismiss();}else{goAtOnce();}}};"));
        assertEquals("{closing=true;letGo();column.animate().cancel();root.animate().cancel();"
                     + "endBlurThen(this::dismissNow);}", bare(body(popup, "private void goAtOnce()")));
        assertEquals("{finalAirMenuBlurunder=blur;blur=null;if(under==null){then.run();}else{under.clearThen(then);}}",
                     bare(body(popup, "private void endBlurThen(final Runnable then)")));
        // The message is let go as the menu begins to go, whichever way; a window that goes clears what is left.
        assertFalse(bare(body(popup, "private void unlight()")).contains("blur"));
        assertFalse(bare(body(popup, "private void letGo()")).contains("Blur"));
        assertTrue(bare(body(popup, "private void dismissNow()")).endsWith("endBlur();}"));
        assertTrue(bare(body(popup, "private void onDismissed()")).startsWith("{endKeyboardWait();endBlur();"));
        assertEquals("{finalAirMenuBlurunder=blur;blur=null;if(under!=null){under.clear();}}",
                     bare(body(popup, "private void endBlur()")));
        // The frame waited for is the screen's committed one, at the latest after half a second.
        final String rendered = bare(body(read(JAVA + "AirMenuBlur.java"),
                                          "public void afterDrawn(final View view, final Runnable then)"));
        assertInOrder(rendered, "main.removeCallbacks(this);", "frames.unregisterFrameCommitCallback(this);",
                      "then.run();", "main.postDelayed(drawn,DRAWN_LATEST_MS);",
                      "frames.registerFrameCommitCallback(drawn);", "view.invalidate();");
        assertEquals(500L, AirMenuBlur.DRAWN_LATEST_MS);
    }
}
