package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.VectorDrawable;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4, WCAG 2.2 4.1.3): Add to contacts on the card of a link
 * (LinkCardActivity.onAction), TalkBack's focus on it and the person's double tap: TalkBack's focus is given to Open
 * chat in the place of Add as the card is drawn anew, and only then the line of the relation says "Request sent",
 * once, by its own live region, in sight; nothing is announced. Drawn anew after that (Show the whole ID), the card
 * gives TalkBack's focus to Hide the ID in its place and says nothing again. SpokenPlacesDeviceTest has the same on a
 * device.
 * <p>
 * What a screen reader hears is read as TalkBack reads the events (SpokenHeard) after each step of the main thread's
 * clock (AirBandSpokenTest.Steps), each with the place of TalkBack's focus as it is read (focusOn) and the live region
 * that says it; frames come on the clock, one each 16 ms (AirBandSpokenTest.framesOnTheClock). TalkBack is on: the
 * accessibility manager on, and exploring by touch.
 * <p>
 * The screen as a unit test can have it (airScreen): built by Robolectric and not created, as
 * AirScreenActivity.onCreate puts the layout air_screen through AppCompat, whose decor needs the app's theme, which a
 * unit test has not; with the app's words, sizes and colours as its resources (screenResources); its column made here
 * as air_screen has it, in its window, which is put in sight (inWindow). The card's model is the device test's: a
 * person's link, no relation to them, our own key another one, and actions that write down what was asked of them;
 * the card is drawn by its own render.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LinkCardSpokenTest
{
    /** A whole ID with its check and a key toxcore takes (AirNewContactModelTest). */
    static final String ADDRESS = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
    /** Past the words a view keeps for a screen reader (SpokenOnce.SAYING_MS), so each act stands alone. */
    static final long AFTER_MS = SpokenOnce.SAYING_MS + 500L;
    /** Our own key on the card: another than the link's, so the card is a person's who is no contact. */
    private static final String SELF_KEY = "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B2";

    @Rule
    public final Screens screens = new Screens();

    /** What the card's actions were asked to do, in turn. */
    private final List<String> calls = new ArrayList<>();
    private LinkCardActivity card;
    private ShadowAccessibilityManager accessibility;
    private SpokenHeard reader;
    private AirBandSpokenTest.Steps steps;

    @Before
    public void setUp()
    {
        // Animations on: this test's own setting, not the one a test before it left.
        AirBandSpokenTest.motion(true);
        final String link = KhandaqLink.buildLink(KhandaqLink.KIND_PERSON, ADDRESS, null);
        final Intent open = new Intent(ApplicationProvider.getApplicationContext(), LinkCardActivity.class)
                .putExtra(LinkCardActivity.EXTRA_TEXT, link);
        card = screens.build(LinkCardActivity.class, open).get();
        airScreen(card);
        ReflectionHelpers.setField(card, "model", new LinkCardModel(link, target -> KhandaqLink.RELATION_NONE,
                                                                   () -> SELF_KEY, written(calls)));
        ReflectionHelpers.callInstanceMethod(card, "render");
        inWindow(card);
        accessibility = talkBack(card);
        reader = new SpokenHeard(accessibility);
        reader.heard();
        final View window = card.getWindow().getDecorView();
        steps = new AirBandSpokenTest.Steps(reader, window, () -> focusOn(window), this::name);
        AirBandSpokenTest.framesOnTheClock();
    }

    @After
    public void tearDown()
    {
        outOfWindow(card);
        if (accessibility != null)
        {
            accessibility.setTouchExplorationEnabled(false);
            accessibility.setEnabled(false);
        }
        AirBandSpokenTest.motion(true);
    }

    @Test
    public void says_the_request_sent_by_its_line_after_talkbacks_focus_came_to_open_chat()
    {
        final String sent = card.getString(R.string.link_card_status_request_sent);
        final String chat = card.getString(R.string.link_card_open_chat);
        final List<AirBandSpokenTest.Said> tapped = tapAdd();
        assertEquals("the request asked for once", Collections.singletonList("add:" + ADDRESS), calls);
        assertEquals("TalkBack's focus given to Open chat in the place of Add, then the words of the line, no more",
                     Arrays.asList("focus: " + chat, "live: " + sent), words(tapped));
        assertEquals("said by the line of the relation, in sight, with TalkBack's focus on Open chat",
                     "live: " + sent + " (on " + chat + ", seen, by the line of the relation)",
                     tapped.get(1).toString());
        final TextView open = control(LinkCardActivity.ACTION_KEY);
        assertEquals(chat, open.getText().toString());
        assertTrue("TalkBack's focus stays on Open chat", open.isAccessibilityFocused());
    }

    @Test
    public void the_card_drawn_anew_after_the_request_says_nothing_again()
    {
        tapAdd();
        assertEquals("the request asked for once", Collections.singletonList("add:" + ADDRESS), calls);
        final TextView show = control(LinkCardActivity.ID_KEY);
        assertEquals(card.getString(R.string.link_card_show_id), show.getText().toString());
        focus(reader, show);
        final List<AirBandSpokenTest.Said> drawn = steps.during(
                () -> assertTrue("the tap", show.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)),
                AFTER_MS);
        assertEquals("TalkBack's focus given to Hide the ID in the place of Show; the line of the relation is still",
                     Collections.singletonList("focus: " + card.getString(R.string.link_card_hide_id)), words(drawn));
    }

    /** TalkBack's focus put on Add to contacts, then its double tap; what TalkBack says from the tap on. */
    private List<AirBandSpokenTest.Said> tapAdd()
    {
        final TextView add = control(LinkCardActivity.ACTION_KEY);
        assertEquals(card.getString(R.string.link_card_add), add.getText().toString());
        focus(reader, add);
        // The person's double tap: TalkBack clicks the node its focus stands on.
        return steps.during(
                () -> assertTrue("the tap", add.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)),
                AFTER_MS);
    }

    /**
     * TalkBack's focus put on {@code view}, as a person's swipe puts it; what TalkBack says of it is read from
     * {@code reader} and let go.
     */
    static void focus(final SpokenHeard reader, final View view)
    {
        assertTrue("TalkBack's focus put on " + view,
                   view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue("TalkBack's focus on " + view, view.isAccessibilityFocused());
        reader.heard();
    }

    /** The control of the card with {@code key} in its drawing now (AirFocusKeep). */
    private TextView control(final String key)
    {
        final View found = AirFocusKeep.find(card.getWindow().getDecorView(), key);
        assertNotNull("the control " + key, found);
        return (TextView) found;
    }

    /** The live region that says words, by its name. */
    private String name(final View view)
    {
        return (view == ReflectionHelpers.getField(card, "stateLine")) ? "the line of the relation"
                                                                        : view.getClass().getSimpleName();
    }

    /** Actions of the card that only write down what was asked of them; Add to contacts as a request that went. */
    private static LinkCardModel.Actions written(final List<String> calls)
    {
        return new LinkCardModel.Actions()
        {
            @Nullable
            @Override
            public String addContact(final String toxId)
            {
                calls.add("add:" + toxId);
                return null;
            }

            @Override
            public void unblock(final String publicKey)
            {
                calls.add("unblock:" + publicKey);
            }

            @Override
            public void acceptRequest(final String publicKey)
            {
                calls.add("accept:" + publicKey);
            }

            @Override
            public void openChat(final String publicKey)
            {
                calls.add("chat:" + publicKey);
            }

            @Override
            public void openGroup(final String groupKey)
            {
                calls.add("group:" + groupKey);
            }

            @Override
            public void joinGroup(final String groupKey, final LinkCardModel.JoinDone done)
            {
                calls.add("join:" + groupKey);
            }
        };
    }

    /** What TalkBack says, each thing in turn, without the state of the screen as it was read. */
    static List<String> words(final List<AirBandSpokenTest.Said> said)
    {
        final List<String> words = new ArrayList<>();
        for (final AirBandSpokenTest.Said one : said)
        {
            words.add(one.words);
        }
        return words;
    }

    /** Where TalkBack's focus stands under {@code root} now: "on " and the words of its view, or "on nothing". */
    static String focusOn(final View root)
    {
        final View focused = accessibilityFocused(root);
        if (focused == null)
        {
            return "on nothing";
        }
        return "on " + ((focused instanceof TextView) ? ((TextView) focused).getText()
                                                      : focused.getContentDescription());
    }

    @Nullable
    private static View accessibilityFocused(final View view)
    {
        if (view.isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = accessibilityFocused(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** TalkBack on, as the accessibility manager tells it: on, and exploring by touch. */
    static ShadowAccessibilityManager talkBack(final Context context)
    {
        final ShadowAccessibilityManager manager =
                shadowOf((AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE));
        manager.setEnabled(true);
        manager.setTouchExplorationEnabled(true);
        return manager;
    }

    /**
     * {@code screen}, an Air screen of the app built by Robolectric and not created, made one a unit test can draw:
     * the app's words, sizes and colours as its resources (screenResources), its window with no title, as the app's
     * theme makes it, and as its content the views of the layout air_screen, made here as the layout has them but its
     * header: the column, which scrolls, and the bar at the bottom, gone until the screen fills it. Returns the bar.
     */
    static LinearLayout airScreen(final AirScreenActivity screen)
    {
        ReflectionHelpers.setField(android.view.ContextThemeWrapper.class, screen, "mResources", screenResources());
        final Resources res = screen.getResources();
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final LinearLayout root = new LinearLayout(screen);
        root.setOrientation(LinearLayout.VERTICAL);
        final ScrollView scroll = new ScrollView(screen);
        scroll.setDefaultFocusHighlightEnabled(false);
        scroll.setFillViewport(true);
        final LinearLayout column = new LinearLayout(screen);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPaddingRelative(side, side, side, res.getDimensionPixelSize(R.dimen.kq_space_32));
        scroll.addView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        final LinearLayout bottom = new LinearLayout(screen);
        bottom.setOrientation(LinearLayout.VERTICAL);
        final int edge = res.getDimensionPixelSize(R.dimen.kq_space_12);
        bottom.setPaddingRelative(side, edge, side, edge);
        bottom.setVisibility(View.GONE);
        root.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        screen.column = column;
        // No title, so no action bar of the platform's, as AppTheme of the manifest makes the window (AppCompat's
        // Platform.AppCompat: android:windowNoTitle, a platform theme with no action bar). A unit test has none of the
        // app's resources, so no AppTheme: the screen has the platform's default theme, with an action bar, and that
        // window asks the screen for its menu once it is on the display, which AppCompat builds only under its theme.
        screen.getWindow().requestFeature(Window.FEATURE_NO_TITLE);
        screen.getWindow().setContentView(root);
        return bottom;
    }

    /**
     * {@code screen}'s window put on the display and in sight, as the system puts the window of an activity that comes
     * to the front (ActivityThread.handleResumeActivity, Activity.makeVisible).
     */
    static void inWindow(final Activity screen)
    {
        final View decor = screen.getWindow().getDecorView();
        final WindowManager.LayoutParams params = screen.getWindow().getAttributes();
        params.type = WindowManager.LayoutParams.TYPE_BASE_APPLICATION;
        screen.getWindowManager().addView(decor, params);
        AirBandSpokenTest.inSight(decor);
    }

    /** {@code screen}'s window taken off the display, if it is on it. */
    static void outOfWindow(@Nullable final Activity screen)
    {
        final View decor = (screen == null) ? null : screen.getWindow().peekDecorView();
        if ((decor != null) && decor.isAttachedToWindow())
        {
            screen.getWindowManager().removeViewImmediate(decor);
        }
    }

    /**
     * The app's words, sizes and colours with a plain ground for any of its drawables
     * (AirReactionFacesTest.appContext), as AppCompatResources reads them too: it reads a drawable's value first,
     * here one that names that drawable alone, and checks once that AppCompat's own vector reads as a vector.
     */
    static Resources screenResources()
    {
        final Resources app = AirReactionFacesTest.appContext().getResources();
        return new Resources(app.getAssets(), app.getDisplayMetrics(), app.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return app.getString(id);
            }

            @Override
            public String getString(final int id, final Object... formatArgs)
            {
                return app.getString(id, formatArgs);
            }

            @Override
            public CharSequence getText(final int id)
            {
                return app.getText(id);
            }

            @Override
            public String getQuantityString(final int id, final int quantity, final Object... formatArgs)
            {
                return app.getQuantityString(id, quantity, formatArgs);
            }

            @Override
            public float getDimension(final int id)
            {
                return app.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return app.getDimensionPixelSize(id);
            }

            @Override
            public int getColor(final int id, @Nullable final Theme theme)
            {
                return app.getColor(id, theme);
            }

            @Override
            public int getInteger(final int id)
            {
                return app.getInteger(id);
            }

            @Override
            public float getFloat(final int id)
            {
                return app.getFloat(id);
            }

            @Override
            public void getValue(final int id, final TypedValue outValue, final boolean resolveRefs)
            {
                final String drawable = BubbleTokens.name(R.drawable.class, id);
                if (drawable == null)
                {
                    app.getValue(id, outValue, resolveRefs);
                    return;
                }
                outValue.type = TypedValue.TYPE_STRING;
                outValue.string = "res/drawable/" + drawable + ".xml";
                outValue.assetCookie = 0;
                outValue.data = id;
                outValue.resourceId = id;
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return (id == R.drawable.abc_vector_test) ? new VectorDrawable() : app.getDrawable(id, theme);
            }

            @Override
            public Configuration getConfiguration()
            {
                return app.getConfiguration();
            }
        };
    }
}
