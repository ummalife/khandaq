package com.zoffcc.applications.trifa;

import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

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
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4, WCAG 2.2 4.1.3): the line of the verdict of New contact
 * (AirNewContactActivity.refreshVerdict) says its words once, by its own live region (SpokenOnce), as the person's keys
 * turn the verdict into another kind: a typo, then the whole ID, which comes while the typo's words are still said on
 * the same line; a key that keeps the kind says nothing: another typo, and an ID still short of characters. With an
 * offer to a member of a group waiting, TalkBack's focus on the link of the verdict goes to the line as the link goes,
 * with the line's words, and nothing is said besides; right after the verdict is drawn TalkBack's focus stands on the
 * line, which is what followVerdict asks before it says the line (AirFocusKeep.spokenOn). SpokenPlacesDeviceTest has
 * the same on a device; neither goes through followVerdict itself, whose offer needs toxcore and the database.
 * <p>
 * Read as LinkCardSpokenTest reads, on the same stand (LinkCardSpokenTest.airScreen): the screen built and not
 * created, its form drawn by its own buildForm; its bar of Send is built by the test as buildSendBar builds it
 * (sendBar), as buildSendBar finds its bar through AppCompat's decor, which a unit test has not, and
 * the_bar_of_send_of_the_test_is_built_as_the_screen_builds_it binds the two. Then, as onCreate goes on with no ID
 * handed over, the field is set empty, checked as not typed, and takes the keyboard's focus. The keys are typed as
 * the device test types them (setId, as a paste types them); no name of a person is in the test's data.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NewContactVerdictSpokenTest
{
    private static final String ADDRESS = LinkCardSpokenTest.ADDRESS;
    /** The last character of the check of ADDRESS. */
    private static final int LAST = ADDRESS.length() - 1;
    /** The key of ADDRESS alone: 64 characters, a key and never an ID short of 12 (APP-13 a7). */
    private static final String KEY = ADDRESS.substring(0, 64);
    /** The test's member of a group and the group, of no group the app has. */
    private static final String MEMBER = "A member";
    private static final String GROUP = "Book club";
    private static final String GROUP_ID = "6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A6A11E57A";
    /** The whole ID typed 1 s after a typo: the typo's words still said then (SpokenOnce.SAYING_MS). */
    private static final long TYPED_MS = 1000L;
    /**
     * buildSendBar, line by line, its comments left out: the bar the test builds (sendBar) is built in the same way,
     * but for the bar it fills.
     */
    private static final List<String> BUILD_SEND_BAR = Arrays.asList(
            "private void buildSendBar()",
            "{",
            "    bottom = findViewById(R.id.air_screen_bottom);",
            "    why = AirScreenKit.note(this, \"\");",
            "    whySpoken = new SpokenOnce(why);",
            "    sendError = AirScreenKit.text(this, R.style.TextAppearance_KQ_Caption, R.color.kq_danger);",
            "    sendError.setVisibility(View.GONE);",
            "    sendErrorSpoken = new SpokenOnce(sendError);",
            "    send = AirScreenKit.accentButton(this, getString(R.string.air_nc_send),",
            "                                     R.drawable.kq_ic_user_round_plus);",
            "    send.setOnClickListener(v -> sendRequest());",
            "    ViewCompat.setAccessibilityDelegate(send, new AccessibilityDelegateCompat()",
            "    {",
            "        @Override",
            "        public void onInitializeAccessibilityNodeInfo(final View host,",
            "                                                      final AccessibilityNodeInfoCompat info)",
            "        {",
            "            super.onInitializeAccessibilityNodeInfo(host, info);",
            "            info.setClassName(Button.class.getName());",
            "            if (!host.isEnabled() && why.getVisibility() == View.VISIBLE)",
            "            {",
            "                info.setHintText(why.getText());",
            "            }",
            "        }",
            "    });",
            "    final int gap = getResources().getDimensionPixelSize(R.dimen.kq_space_6);",
            "    final LinearLayout.LayoutParams errorParams = AirScreenKit.matchWidth();",
            "    errorParams.bottomMargin = gap;",
            "    bottom.addView(sendError, errorParams);",
            "    bottom.addView(send, AirScreenKit.matchWidth());",
            "    final LinearLayout.LayoutParams whyParams = AirScreenKit.matchWidth();",
            "    whyParams.topMargin = gap;",
            "    bottom.addView(why, whyParams);",
            "    bottom.setVisibility(View.VISIBLE);",
            "}");

    @Rule
    public final Screens screens = new Screens();

    private AirNewContactActivity contact;
    private ShadowAccessibilityManager accessibility;
    private SpokenHeard reader;
    private AirBandSpokenTest.Steps steps;

    @Before
    public void setUp()
    {
        // Animations on: this test's own setting, not the one a test before it left.
        AirBandSpokenTest.motion(true);
        contact = screens.build(AirNewContactActivity.class).get();
        final LinearLayout bottom = LinkCardSpokenTest.airScreen(contact);
        ReflectionHelpers.callInstanceMethod(contact, "buildForm");
        sendBar(contact, bottom);
        // As onCreate goes on with no ID handed over: the field empty, checked as not typed, with the keyboard's focus.
        setId("", false);
        ReflectionHelpers.<View>getField(contact, "idField").requestFocus();
        LinkCardSpokenTest.inWindow(contact);
        accessibility = LinkCardSpokenTest.talkBack(contact);
        reader = new SpokenHeard(accessibility);
        reader.heard();
        final View window = contact.getWindow().getDecorView();
        steps = new AirBandSpokenTest.Steps(reader, window, () -> LinkCardSpokenTest.focusOn(window), this::name);
        AirBandSpokenTest.framesOnTheClock();
    }

    @After
    public void tearDown()
    {
        LinkCardSpokenTest.outOfWindow(contact);
        if (accessibility != null)
        {
            accessibility.setTouchExplorationEnabled(false);
            accessibility.setEnabled(false);
        }
        AirBandSpokenTest.motion(true);
    }

    @Test
    public void says_a_change_of_the_kind_of_its_verdict_once_by_its_line()
    {
        final List<AirBandSpokenTest.Said> typo = steps.during(() -> setId(typo(LAST), true), TYPED_MS);
        assertEquals("a typo: its verdict said once by its line, in sight",
                     Collections.singletonList(said(R.string.air_nc_verdict_bad)), AirBandSpokenTest.Steps.texts(typo));
        final SpokenOnce line = ReflectionHelpers.getField(contact, "verdictSpoken");
        assertTrue("the typo's words still said as the ID comes whole", line.saying());
        final List<AirBandSpokenTest.Said> whole = steps.during(() -> setId(ADDRESS, true),
                                                                LinkCardSpokenTest.AFTER_MS);
        assertEquals("the whole ID: its verdict said once by the same line, nothing else",
                     Collections.singletonList(said(R.string.air_nc_verdict_ok)), AirBandSpokenTest.Steps.texts(whole));
    }

    @Test
    public void a_key_that_keeps_the_kind_of_its_verdict_says_nothing()
    {
        assertEquals("a typo said", Collections.singletonList(said(R.string.air_nc_verdict_bad)),
                     AirBandSpokenTest.Steps.texts(steps.during(() -> setId(typo(LAST), true),
                                                                LinkCardSpokenTest.AFTER_MS)));
        assertEquals("another typo, a verdict of the same kind: nothing said", Collections.emptyList(),
                     AirBandSpokenTest.Steps.texts(steps.during(() -> setId(typo(LAST - 1), true),
                                                                LinkCardSpokenTest.AFTER_MS)));
        // Short of a whole ID, a key after a key: what is left, the same kind each time, is not said.
        for (final int length : new int[]{70, 69})
        {
            final String typed = ADDRESS.substring(0, length);
            assertEquals(length + " characters of the ID: nothing said", Collections.emptyList(),
                         AirBandSpokenTest.Steps.texts(steps.during(() -> setId(typed, true),
                                                                    LinkCardSpokenTest.AFTER_MS)));
        }
    }

    @Test
    public void the_offer_that_waits_gives_talkbacks_focus_on_its_link_to_the_line_of_the_verdict()
    {
        // KEY typed whole, its verdict the test's own in the page's cache of a key: MEMBER of GROUP, to whom the link
        // sends a contact request through the group.
        ReflectionHelpers.setField(contact, "keyVerdictHex", KEY);
        ReflectionHelpers.setField(contact, "keyVerdict", member(false));
        steps.during(() -> setId(KEY, true), LinkCardSpokenTest.AFTER_MS);
        final View linkLine = ReflectionHelpers.getField(contact, "verdictLinkLine");
        final TextView link = ReflectionHelpers.getField(contact, "verdictLink");
        final TextView line = ReflectionHelpers.getField(contact, "verdictText");
        assertEquals("the link shown", View.VISIBLE, linkLine.getVisibility());
        assertEquals(contact.getString(R.string.air_nc_send_member_request), link.getText().toString());
        LinkCardSpokenTest.focus(reader, link);
        // The offer from the link waiting now, as followVerdict comes to it: the page's verdict drawn again, the cache
        // of the key holding the offer that waits; and where TalkBack's focus stands right after, in the same turn of
        // the main thread, as followVerdict asks before it says the line.
        final boolean[] onLine = new boolean[1];
        final List<AirBandSpokenTest.Said> waits = steps.during(() -> {
            ReflectionHelpers.setField(contact, "keyVerdict", member(true));
            ReflectionHelpers.callInstanceMethod(contact, "refreshVerdict", ClassParameter.from(boolean.class, false));
            onLine[0] = AirFocusKeep.spokenOn(line);
        }, LinkCardSpokenTest.AFTER_MS);
        assertEquals("TalkBack's focus given to the line of the verdict with its words; nothing said besides",
                     Collections.singletonList("focus: " + waitingWords()), LinkCardSpokenTest.words(waits));
        assertTrue("right after the verdict is drawn, where followVerdict asks, TalkBack's focus is on the line",
                   onLine[0]);
        assertEquals("the link gone", View.GONE, linkLine.getVisibility());
        assertTrue("TalkBack's focus stays on the line", line.isAccessibilityFocused());
    }

    @Test
    public void the_bar_of_send_of_the_test_is_built_as_the_screen_builds_it()
    {
        final String source = ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/AirNewContactActivity.java");
        final String signature = "private void buildSendBar()";
        assertEquals("buildSendBar as the test builds its bar (sendBar): a change to one is a change to the other",
                     ChatPinsTest.bare(String.join("\n", BUILD_SEND_BAR)),
                     ChatPinsTest.bare(signature + ChatPinsTest.body(source, signature)));
    }

    /**
     * The bar of Send of New contact as buildSendBar builds it, statement by statement (BUILD_SEND_BAR): the note of
     * why Send is off and the error of a request, each with its own SpokenOnce, and Send, a button to TalkBack with
     * that reason as its hint while it is off; the screen's fields set to them. The bar it fills is the stand's
     * ({@code bottom}), where buildSendBar takes the one of air_screen (findViewById).
     */
    private static void sendBar(final AirNewContactActivity contact, final LinearLayout bottom)
    {
        ReflectionHelpers.setField(contact, "bottom", bottom);
        final TextView why = AirScreenKit.note(contact, "");
        ReflectionHelpers.setField(contact, "why", why);
        ReflectionHelpers.setField(contact, "whySpoken", new SpokenOnce(why));
        final TextView sendError = AirScreenKit.text(contact, R.style.TextAppearance_KQ_Caption, R.color.kq_danger);
        ReflectionHelpers.setField(contact, "sendError", sendError);
        sendError.setVisibility(View.GONE);
        ReflectionHelpers.setField(contact, "sendErrorSpoken", new SpokenOnce(sendError));
        final TextView send = AirScreenKit.accentButton(contact, contact.getString(R.string.air_nc_send),
                                                        R.drawable.kq_ic_user_round_plus);
        ReflectionHelpers.setField(contact, "send", send);
        send.setOnClickListener(v -> ReflectionHelpers.callInstanceMethod(contact, "sendRequest"));
        ViewCompat.setAccessibilityDelegate(send, new AccessibilityDelegateCompat()
        {
            @Override
            public void onInitializeAccessibilityNodeInfo(final View host, final AccessibilityNodeInfoCompat info)
            {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
                if (!host.isEnabled() && why.getVisibility() == View.VISIBLE)
                {
                    info.setHintText(why.getText());
                }
            }
        });
        final int gap = contact.getResources().getDimensionPixelSize(R.dimen.kq_space_6);
        final LinearLayout.LayoutParams errorParams = AirScreenKit.matchWidth();
        errorParams.bottomMargin = gap;
        bottom.addView(sendError, errorParams);
        bottom.addView(send, AirScreenKit.matchWidth());
        final LinearLayout.LayoutParams whyParams = AirScreenKit.matchWidth();
        whyParams.topMargin = gap;
        bottom.addView(why, whyParams);
        bottom.setVisibility(View.VISIBLE);
    }

    /** The ID typed as a paste types it, the person's keys or not (AirNewContactActivity.setId). */
    private void setId(final String hex, final boolean fromUser)
    {
        ReflectionHelpers.callInstanceMethod(contact, "setId", ClassParameter.from(String.class, hex),
                                             ClassParameter.from(boolean.class, fromUser));
    }

    /** ADDRESS with its character at {@code at}, one of its check, typed wrong: a typo. */
    private static String typo(final int at)
    {
        final char kept = ADDRESS.charAt(at);
        return ADDRESS.substring(0, at) + ((kept == '0') ? '1' : '0') + ADDRESS.substring(at + 1);
    }

    /** The test's verdict of KEY: MEMBER of GROUP, an offer to them waiting or not. */
    private static AirNewContactModel.Verdict member(final boolean waiting)
    {
        return AirNewContactModel.Verdict.of(KEY, "", key -> false, key -> false, key -> false,
                                             key -> new AirNewContactModel.GroupMember(GROUP_ID, key, MEMBER, GROUP,
                                                                                       waiting));
    }

    /** The words of {@code id} as the line of the verdict shows them, said by it in sight, TalkBack's focus nowhere. */
    private String said(final int id)
    {
        return "live: " + AirUi.localDigits(contact, contact.getString(id))
               + " (on nothing, seen, by the line of the verdict)";
    }

    /** The words of the line of the verdict while the offer to MEMBER waits, as the page writes them. */
    private String waitingWords()
    {
        return AirUi.localDigits(contact, contact.getString(
                R.string.air_group_contact_waiting_format, NameRules.isolate(MEMBER),
                NameRules.isolate(GroupContactExchange.groupLabel(GROUP_ID, GROUP))));
    }

    /** The live region that says words, by its name. */
    private String name(final View view)
    {
        if (view == ReflectionHelpers.getField(contact, "verdictText"))
        {
            return "the line of the verdict";
        }
        if (view == ReflectionHelpers.getField(contact, "why"))
        {
            return "the reason Send is off";
        }
        if (view == ReflectionHelpers.getField(contact, "sendError"))
        {
            return "the error of the request";
        }
        return view.getClass().getSimpleName();
    }
}
