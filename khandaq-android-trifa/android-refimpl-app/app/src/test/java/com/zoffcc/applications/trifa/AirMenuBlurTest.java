package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import org.robolectric.util.ReflectionHelpers;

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
 * what the dim covers is blurred as well, the message kept sharp in its shape, the header as it is; the blur follows
 * the dim in, goes at once as the menu begins to go, and the dim only once the screen has drawn itself clear. Here the
 * parts it lies on, its radius, the shapes it keeps, the way it goes, what it does when it cannot be laid and on
 * Android 11, then the wiring of the menu.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirMenuBlurTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final float[] CORNERS = {18f, 18f, 18f, 18f, 4f, 4f, 18f, 18f};

    /** What the blur told its effects, in order: "blur part radius [shapes]", "clear part" and "drawn part". */
    private static final class Told implements AirMenuBlur.Effects
    {
        final Map<View, String> names = new IdentityHashMap<>();
        final List<String> said = new ArrayList<>();
        RuntimeException fails = null;
        RuntimeException drawingFails = null;
        /** What waits for the screen to draw itself: the frame comes when the test runs it. */
        Runnable drawn = null;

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

        // Nothing blurred (the menu waited for the keyboard, unseen): the window goes at once, waiting for nothing.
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
        // In with the scrim's fade; at once with it when animations are off.
        assertTrue(bare(body(popup, "private void placeAndEnter()")).contains(
                "root.animate().alpha(1f).setDuration(motion.inMs).setInterpolator(out).setUpdateListener("
                + "blurFollowsDim).start();"));
        assertTrue(bare(popup).contains("blurFollowsDim=animation->fadeBlur();"));
        assertTrue(bare(body(popup, "private void fadeBlur()")).contains("under.fade(root.getAlpha());"));
        // Out at once as the menu begins to go, with the message; the dim fades once the screen has drawn itself clear.
        assertEquals("{if(closing){return;}closing=true;letGo();column.animate().cancel();root.animate().cancel();"
                     + "endBlurThen(()->root.animate().alpha(0f).setDuration(motion.outMs).withEndAction("
                     + "this::dismissNow).start());}", bare(body(popup, "private void close()")));
        assertFalse(bare(body(popup, "private void close()")).contains("blurFollowsDim"));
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
