package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.khandaq.messenger.R;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.shadows.ShadowChoreographer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-13, APP-15 level 6; docs/SPOKEN.md section 4, "A screen drawn anew"): the card of a link draws itself
 * again in place, as Your colours and Chat wallpaper draw their columns (ColoursColumnFocusTest), so a control that
 * reads and looks as before stays as it is with TalkBack's focus on it, and TalkBack is told nothing again: Add to
 * contacts as the screen is left and comes back, as the same link comes again, as the request it sends fails. The line
 * under Add that says why says it once, at the tap, and stays as it is after, said: as the screen comes back while it
 * says it and once it has, as the same link comes, as the whole ID is shown and hidden; a new failure is said again.
 * A control that changed is drawn anew and given TalkBack's focus once: Show the whole ID and Hide the ID, Open chat
 * once the request went, which the line of the relation then says. Another person's link is a new card, drawn anew
 * whole. The card is of a person not in the contacts, and the test answers its Add (OldAndroidProfile.linkCardAnswers):
 * twice that the messenger is still loading, then that the request went. Each step has the frames on the clock, as
 * WarningFocusSteps.onTheClock: where TalkBack's focus stands is read before the next frame.
 */
public class LinkCardFocusTest extends OnOldAndroid
{
    /** A frame of a phone, 16 ms, as BubbleRows.framesOnTheClock draws them. */
    private static final Duration FRAME = Duration.ofMillis(16);
    private static final int FRAMES = 4;
    /** The time after the frames: past the fade of a line (kq_dur_state) and the words it says at its end. */
    private static final long AFTER_MS = 500L;
    /** Past the time a line says its words for (SpokenOnce.SAYING_MS). */
    private static final long PAST_SAYING_MS = 2500L;

    @Test
    public void a_control_that_reads_and_looks_as_before_keeps_talkbacks_focus_and_a_failure_is_said_once()
            throws Exception
    {
        start(null, "en-US");
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final String failed = app().getString(R.string.add_friend_failed_not_ready);
        final String sent = app().getString(R.string.link_card_status_request_sent);
        final AccessibilityManager accessibility = ShadowAccessibilityManager.getInstance(app());
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        final List<String> steps = new ArrayList<>();
        try
        {
            final Screen screen = new Screen(OldAndroidProfile.linkCard(app(), false));
            final Activity card = screen.activity();
            OldAndroidProfile.linkCardAnswers(card, failed, failed);
            final List<String> told = OldAndroidProfile.linkCardTells(card);
            steps.add(focus(screen, accessibility, told, "the screen left and back", screen::leaveAndComeBackAtOnce));
            steps.add(focus(screen, accessibility, told, "the same link again",
                            () -> screen.newIntent(OldAndroidProfile.linkCard(app(), false))));
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardToggle(card), ""));
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardToggle(card), ""));
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardButton(card), ", which fails"));
            steps.add(focus(screen, accessibility, told, "the screen left and back as the failure is said",
                            screen::leaveAndComeBackAtOnce));
            idle(PAST_SAYING_MS);
            steps.add(focus(screen, accessibility, told, "the screen left and back once it was said",
                            screen::leaveAndComeBackAtOnce));
            steps.add(focus(screen, accessibility, told, "the same link again with the failure",
                            () -> screen.newIntent(OldAndroidProfile.linkCard(app(), false))));
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardToggle(card),
                                " with the failure"));
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardToggle(card),
                                " with the failure"));
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardButton(card),
                                ", which fails again"));
            steps.add(focus(screen, accessibility, told, "another person's link",
                            () -> screen.newIntent(OldAndroidProfile.linkCard(app(), true))));
            // The card of the other link acts with the app's actions: the test's again, and this time Add goes.
            OldAndroidProfile.linkCardAnswers(card, (String) null);
            steps.add(doubleTap(screen, accessibility, told, OldAndroidProfile.linkCardButton(card), ", which goes"));
            screen.close();
        }
        finally
        {
            shadowOf(accessibility).setTouchExplorationEnabled(false);
            shadowOf(accessibility).setEnabled(false);
        }

        assertEquals(Arrays.asList("TalkBack's focus on Add to contacts, the screen left and back: Add to contacts, the"
                                   + " same view; then []; said []; no line",
                                   "TalkBack's focus on Add to contacts, the same link again: Add to contacts, the same"
                                   + " view; then []; said []; no line",
                                   "TalkBack's double tap on Show the whole ID: nowhere; then [Hide the ID]; said [];"
                                   + " no line",
                                   "TalkBack's double tap on Hide the ID: nowhere; then [Show the whole ID]; said [];"
                                   + " no line",
                                   "TalkBack's double tap on Add to contacts, which fails: Add to contacts, the same"
                                   + " view; then []; said [" + failed + "]; a line",
                                   "TalkBack's focus on Add to contacts, the screen left and back as the failure is"
                                   + " said: Add to contacts, the same view; then []; said []; the same line",
                                   "TalkBack's focus on Add to contacts, the screen left and back once it was said: Add"
                                   + " to contacts, the same view; then []; said []; the same line",
                                   "TalkBack's focus on Add to contacts, the same link again with the failure: Add to"
                                   + " contacts, the same view; then []; said []; the same line",
                                   "TalkBack's double tap on Show the whole ID with the failure: nowhere; then [Hide"
                                   + " the ID]; said []; the same line",
                                   "TalkBack's double tap on Hide the ID with the failure: nowhere; then [Show the"
                                   + " whole ID]; said []; the same line",
                                   "TalkBack's double tap on Add to contacts, which fails again: Add to contacts, the"
                                   + " same view; then []; said [" + failed + "]; the same line",
                                   "TalkBack's focus on Add to contacts, another person's link: nowhere; then [Add to"
                                   + " contacts]; said []; the line gone",
                                   "TalkBack's double tap on Add to contacts, which goes: nowhere; then [Open chat];"
                                   + " said [" + sent + "]; no line"), steps);
    }

    /** TalkBack's focus on Add to contacts, then {@code change}: {@code what} it is (onTheClock). */
    private static String focus(final Screen screen, final AccessibilityManager accessibility,
                                final List<String> told, final String what, final Runnable change)
    {
        final View add = OldAndroidProfile.linkCardButton(screen.activity());
        assertNotNull("no Add to contacts on the card", add);
        return onTheClock(screen, accessibility, told, add,
                          "TalkBack's focus on " + OldAndroidProfile.linkCardIs(add) + ", " + what, change);
    }

    /** TalkBack's focus on {@code target}, then its double tap (onTheClock). */
    private static String doubleTap(final Screen screen, final AccessibilityManager accessibility,
                                    final List<String> told, @Nullable final View target, final String which)
    {
        assertNotNull("no such control on the card", target);
        return onTheClock(screen, accessibility, told, target,
                          "TalkBack's double tap on " + OldAndroidProfile.linkCardIs(target) + which,
                          () -> assertTrue("a double tap",
                                           target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK,
                                                                             null)));
    }

    /**
     * TalkBack's focus on {@code target}, then {@code change}, with the frames of the screen on the clock (as
     * WarningFocusSteps.onTheClock): where TalkBack's focus stands right after it, before a frame, and whether on
     * {@code target}; then, the frames drawn and AFTER_MS on, every view TalkBack's focus was given since, in turn;
     * what the card told since (OldAndroidProfile.linkCardTells); and the line under the button before and after.
     */
    private static String onTheClock(final Screen screen, final AccessibilityManager accessibility,
                                     final List<String> told, final View target, final String step,
                                     final Runnable change)
    {
        final Activity card = screen.activity();
        final Duration delayBefore = ShadowChoreographer.getFrameDelay();
        ShadowChoreographer.setPaused(true);
        ShadowChoreographer.setFrameDelay(FRAME);
        try
        {
            // TalkBack's focus put on the control, unless it stands there already (a step before gave it there): a
            // focus action on the view it stands on does nothing and returns false.
            assertTrue("TalkBack's focus on " + OldAndroidProfile.linkCardIs(target),
                       target.createAccessibilityNodeInfo().isAccessibilityFocused()
                       || target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            final int since = shadowOf(accessibility).getSentAccessibilityEvents().size();
            final int saidBefore = told.size();
            final View lineBefore = OldAndroidProfile.linkCardLine(card);
            change.run();
            final View now = OldAndroidProfile.spokenFocus(card);
            final String after = OldAndroidProfile.linkCardIs(now)
                                 + (now == null ? "" : now == target ? ", the same view" : ", another view");
            for (int frame = 0; frame < FRAMES; frame++)
            {
                shadowOf(Looper.getMainLooper()).idleFor(FRAME);
            }
            idle(AFTER_MS);
            return step + ": " + after + "; then " + given(accessibility, since) + "; said "
                   + new ArrayList<>(told.subList(saidBefore, told.size())) + "; "
                   + line(lineBefore, OldAndroidProfile.linkCardLine(card));
        }
        finally
        {
            ShadowChoreographer.setPaused(false);
            ShadowChoreographer.setFrameDelay(delayBefore);
        }
    }

    /** The words of every view TalkBack's focus was given to by the events sent from the one in place {@code from}. */
    private static List<String> given(final AccessibilityManager accessibility, final int from)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> given = new ArrayList<>();
        for (int i = from; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                given.add(event.getText().isEmpty() ? String.valueOf(event.getContentDescription())
                                                    : event.getText().get(0).toString());
            }
        }
        return given;
    }

    /** The line under the button before a step and after it: none, one come, one gone, the same view or another. */
    private static String line(@Nullable final View before, @Nullable final View after)
    {
        if (before == null)
        {
            return after == null ? "no line" : "a line";
        }
        return after == null ? "the line gone" : after == before ? "the same line" : "another line";
    }
}
