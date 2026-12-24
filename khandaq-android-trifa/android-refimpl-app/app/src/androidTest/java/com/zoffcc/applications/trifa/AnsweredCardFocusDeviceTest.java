package com.zoffcc.applications.trifa;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.google.android.material.snackbar.Snackbar;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-19 and A-61, 23.12.2026; docs/SPOKEN.md sections 4 and 5): on a device, Accept and Decline
 * on a request's card, the app's own cards (AirAdapter, air_request_card) in a list over the app's first screen,
 * answered as AirFragment answers them: whether TalkBack's focus stands in the card is read (AirFocusKeep.spokenRow),
 * the card goes from the list (the adapter's submitList), and once the list is laid out without it the row in its
 * place takes the focus (AirFocusKeep.giveRow); then "Request accepted" comes as the app's toast (AirToast), or
 * "Request declined" with Undo. Undo taken with TalkBack's focus on it brings the card back with the focus, once the
 * card is shown (AirFocusKeep.spokenOn and giveRowShown). TalkBack is the test's own
 * UiAutomation, which asks for touch exploration as TalkBack does: its focus and its double tap are the actions the
 * framework hands the views, and what it is told is every event it gets. A keyboard is the window out of touch mode and
 * its Enter. The requests are the test's, from keys of its own, no person's; no profile is made, and UDP and the local
 * network are off before the app's first start.
 */
@RunWith(AndroidJUnit4.class)
public class AnsweredCardFocusDeviceTest
{
    private static final String TAG = "KQA11Y";
    private static final String PKG = "com.khandaq.messenger";
    private static final String ACCEPTED = "Request accepted";
    private static final String DECLINED = "Request declined";
    /** The test's cards, by the letter in their words and their keys. */
    private static final String[] LETTERS = {"A", "B", "C"};

    private static Instrumentation instr;
    private static UiAutomation ui;
    private static Context app;

    @Nullable
    private FrameLayout column;
    @Nullable
    private RecyclerView list;
    @Nullable
    private AirAdapter adapter;
    /** The test's requests on the list, by their letters. */
    private final List<AirModel.Request> requests = new ArrayList<>();
    /** What the service was told: the cards and rows TalkBack's focus came to, and every announcement. */
    private final List<String> told = Collections.synchronizedList(new ArrayList<>());
    /** The controls a keyboard's focus came to, in turn. */
    private final List<String> keys = Collections.synchronizedList(new ArrayList<>());
    /** When the service was told of the last move of TalkBack's focus, and when the toast stood on the screen. */
    private final AtomicLong spokenAt = new AtomicLong(0L);
    private final AtomicLong shownAt = new AtomicLong(0L);
    /** The toast of the answer, put away after the test, so that the next one finds its own. */
    @Nullable
    private Snackbar toast;
    /** Whether the card Undo brought back stood with TalkBack's focus before its rows were done coming. */
    private final AtomicReference<Boolean> spokenBeforeShown = new AtomicReference<>(null);

    @BeforeClass
    public static void theNetworkOff()
    {
        instr = InstrumentationRegistry.getInstrumentation();
        ui = instr.getUiAutomation();
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ui.setServiceInfo(info);
        app = instr.getTargetContext();
        // The network switches of a test profile, before the app's first start (NetworkDefaults.takeSwitchesOnce).
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
        settings.edit().putBoolean(NetworkDefaults.SWITCHES_TAKEN_KEY, true).putBoolean(NetworkDefaults.UDP, false)
                .putBoolean(NetworkDefaults.LAN, false).commit();
    }

    @After
    public void asBefore()
    {
        ui.setOnAccessibilityEventListener(null);
        onMain(() -> {
            if (toast != null)
            {
                toast.dismiss();
            }
            if ((column != null) && (column.getParent() instanceof ViewGroup))
            {
                ((ViewGroup) column.getParent()).removeView(column);
            }
            return null;
        });
        assertTrue("the toast put away", waitFor(() -> !onScreen(ACCEPTED) && !onScreen(DECLINED), 10_000L));
        spoken(false);
        instr.setInTouchMode(true);
    }

    @Test
    public void talkbacks_double_tap_on_accept_takes_its_focus_to_the_next_card_then_says_accepted()
    {
        spoken(true);
        front(false, LETTERS);

        give(accept("A"));
        forget();
        tap(accept("A"));
        answered("A");

        assertSpokenOn("Accept on card A", card("B"));
        assertToldCard("the card in its place alone told, as one", "B");
        assertTrue("TalkBack's focus moved before the toast came: told at " + spokenAt.get() + ", the toast at "
                   + shownAt.get(), spokenAt.get() > 0L && spokenAt.get() <= shownAt.get());
    }

    @Test
    public void the_last_card_gives_it_to_the_card_before()
    {
        spoken(true);
        front(false, LETTERS);

        give(accept("C"));
        forget();
        tap(accept("C"));
        answered("C");

        assertSpokenOn("Accept on the last card", card("B"));
        assertToldCard("the card before alone told, as one", "B");
    }

    @Test
    public void a_focus_that_stood_elsewhere_stays_and_the_answer_still_comes()
    {
        spoken(true);
        front(false, LETTERS);

        give(card("C"));
        forget();
        // Accept as a switch or the voice press it, TalkBack's focus on card C.
        final View acceptA = accept("A");
        assertTrue(onMain(acceptA::performClick));
        answered("A");

        assertSpokenOn("Accept on card A, TalkBack on card C", card("C"));
        assertEquals("nothing moved TalkBack's focus", Collections.emptyList(), told);
    }

    @Test
    public void a_keyboards_enter_on_accept_goes_to_accept_of_the_next_card()
    {
        front(true, LETTERS);
        assertFalse("a keyboard's window", onMain(() -> list.isInTouchMode()));
        focusOn(accept("A"));
        keys.clear();

        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        answered("A");

        log("a keyboard: its focus on " + focusName() + ", went " + keys);
        final View acceptB = accept("B");
        assertTrue("a keyboard's focus on Accept of card B; it is on " + focusName(), onMain(acceptB::isFocused));
        assertEquals("straight there, through no other control", Collections.singletonList("Accept B"), keys);
        assertEquals("no TalkBack, no focus of its", Collections.emptyList(), told);
    }

    @Test
    public void talkbacks_double_tap_on_decline_takes_its_focus_to_the_next_card_then_says_declined()
    {
        spoken(true);
        front(false, LETTERS);

        give(decline("A"));
        forget();
        tap(decline("A"));
        answered("A", DECLINED);

        assertSpokenOn("Decline on card A", card("B"));
        assertToldCard("the card in its place alone told, as one", "B");
        assertTrue("TalkBack's focus moved before the toast came: told at " + spokenAt.get() + ", the toast at "
                   + shownAt.get(), spokenAt.get() > 0L && spokenAt.get() <= shownAt.get());
    }

    @Test
    public void the_last_card_declined_gives_it_to_the_card_before()
    {
        spoken(true);
        front(false, LETTERS);

        give(decline("C"));
        forget();
        tap(decline("C"));
        answered("C", DECLINED);

        assertSpokenOn("Decline on the last card", card("B"));
        assertToldCard("the card before alone told, as one", "B");
    }

    @Test
    public void a_focus_that_stood_elsewhere_stays_as_a_card_is_declined_and_the_toast_still_comes()
    {
        spoken(true);
        front(false, LETTERS);

        give(card("C"));
        forget();
        // Decline as a switch or the voice press it, TalkBack's focus on card C.
        final View declineA = decline("A");
        assertTrue(onMain(declineA::performClick));
        answered("A", DECLINED);

        assertSpokenOn("Decline on card A, TalkBack on card C", card("C"));
        assertEquals("nothing moved TalkBack's focus", Collections.emptyList(), told);
    }

    @Test
    public void a_keyboards_enter_on_decline_goes_to_decline_of_the_next_card()
    {
        front(true, LETTERS);
        assertFalse("a keyboard's window", onMain(() -> list.isInTouchMode()));
        focusOn(decline("A"));
        keys.clear();

        instr.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        answered("A", DECLINED);

        log("a keyboard: its focus on " + focusName() + ", went " + keys);
        final View declineB = decline("B");
        assertTrue("a keyboard's focus on Decline of card B; it is on " + focusName(), onMain(declineB::isFocused));
        assertEquals("straight there, through no other control", Collections.singletonList("Decline B"), keys);
        assertEquals("no TalkBack, no focus of its", Collections.emptyList(), told);
    }

    @Test
    public void undo_taken_with_talkbacks_focus_brings_the_card_back_with_it()
    {
        spoken(true);
        front(false, LETTERS);
        give(decline("A"));
        tap(decline("A"));
        answered("A", DECLINED);

        final View undo = undo();
        give(undo);
        forget();
        tap(undo);
        back("A");

        assertSpokenOn("Undo of card A", card("A"));
        assertToldCard("the card back alone told, as one", "A");
        assertEquals("the card took TalkBack's focus once it was shown, not before", Boolean.FALSE,
                     spokenBeforeShown.get());
    }

    @Test
    public void undo_taken_with_talkbacks_focus_elsewhere_moves_nothing()
    {
        spoken(true);
        front(false, LETTERS);
        give(decline("A"));
        tap(decline("A"));
        answered("A", DECLINED);

        give(card("C"));
        forget();
        // Undo as a switch or the voice press it, TalkBack's focus on card C.
        final View undo = undo();
        assertTrue(onMain(undo::performClick));
        back("A");

        assertSpokenOn("Undo of card A, TalkBack on card C", card("C"));
        assertEquals("nothing moved TalkBack's focus", Collections.emptyList(), told);
    }

    /**
     * The app's first screen in front, a window of a keyboard or of a finger, and over it a list of the app's own
     * request cards, one for each of {@code letters}, with no heading, as the list of chats shows its requests; what
     * the service gets recorded from then on.
     */
    private void front(final boolean keyboard, final String... letters)
    {
        instr.setInTouchMode(!keyboard);
        final Intent start = app.getPackageManager().getLaunchIntentForPackage(PKG);
        assertNotNull(start);
        start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(start);
        final Activity screen = steady();
        assertNotNull("a screen of the app that stays in front", screen);
        requests.clear();
        for (final String letter : letters)
        {
            // A key of the test's own: the letter 64 times, no person's.
            final StringBuilder key = new StringBuilder();
            while (key.length() < 64)
            {
                key.append(letter);
            }
            requests.add(new AirModel.Request(key.toString(), "Hello from " + letter, "", 0L));
        }
        onMain(() -> {
            list = new RecyclerView(screen);
            list.setLayoutManager(new LinearLayoutManager(screen));
            adapter = new AirAdapter(new Answers());
            list.setAdapter(adapter);
            column = new FrameLayout(screen);
            column.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                              ViewGroup.LayoutParams.WRAP_CONTENT));
            screen.addContentView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                       ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                       Gravity.CENTER));
            adapter.submitList(rows());
            screen.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((was, now) -> {
                if (now != null)
                {
                    keys.add(named(now));
                }
            });
            return null;
        });
        settle();
        for (final String letter : letters)
        {
            assertNotNull("card " + letter + " on the list", onMain(() -> cardOrNull(letter)));
        }
        ui.setOnAccessibilityEventListener(event -> {
            // Read off the event alone: a node read here, on the app's main thread, waits for the app's own
            // (SpokenLineDeviceTest.READER).
            final int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                told.add(words(event));
                spokenAt.set(event.getEventTime());
            }
            else if (type == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                told.add("announcement '" + words(event) + "'");
            }
        });
    }

    /** The rows of the test's requests, as the list of chats builds them. */
    @NonNull
    private List<AirModel.Row> rows()
    {
        return AirModel.ListBuilder.build(Collections.emptyList(), new ArrayList<>(requests), Collections.emptyList(),
                                          AirModel.Filter.ALL, "").rows;
    }

    /**
     * Accept and Decline as AirFragment answers them: Accept by onAccept, spokenRow, sayAccepted and giveRow; Decline
     * by onDecline, spokenRow, sayDeclined and giveRow, then offerUndo, and Undo by sayUndone and giveRowShown.
     */
    private final class Answers implements AirAdapter.Listener
    {
        @Override
        public void onOpen(final AirModel.Entry entry)
        {
        }

        @Override
        public boolean onMenu(final View anchor, final AirModel.Entry entry)
        {
            return false;
        }

        @Override
        public void onOpenMessage(final AirModel.MessageHit hit)
        {
        }

        @Override
        public void onAccept(final View control, final AirModel.Request request)
        {
            final RecyclerView shown = list;
            final int place = AirFocusKeep.spokenRow(shown, control);
            requests.remove(request);
            adapter.submitList(rows(), () -> AirFocusKeep.giveRow(shown, place, () -> {
                toast = AirToast.show(shown, app.getString(R.string.air_nc_accepted_title));
                watch(toast);
            }));
        }

        @Override
        public void onDecline(final View control, final AirModel.Request request)
        {
            final RecyclerView shown = list;
            final int place = AirFocusKeep.spokenRow(shown, control);
            final int at = requests.indexOf(request);
            requests.remove(request);
            adapter.submitList(rows(), () -> AirFocusKeep.giveRow(shown, place, () -> {
                final boolean[] spokenUndo = {false};
                toast = AirToast.make(shown, app.getString(R.string.air_request_declined), AirToast.UNDO_MS)
                        .setAction(R.string.air_undo, v -> spokenUndo[0] = AirFocusKeep.spokenOn(v))
                        .addCallback(new Snackbar.Callback()
                        {
                            @Override
                            public void onDismissed(final Snackbar bar, final int event)
                            {
                                if (event == DISMISS_EVENT_ACTION)
                                {
                                    undone(shown, at, request, spokenUndo[0]);
                                }
                            }
                        });
                watch(toast);
                toast.show();
            }));
        }
    }

    /**
     * Undo: the card back in its place, and with TalkBack's focus on Undo as it was taken, the focus on the card once
     * it is shown (giveRowShown). Whether the card stood with the focus already as the list's rows were done coming is
     * read then, before the focus is given (spokenBeforeShown).
     */
    private void undone(@NonNull final RecyclerView shown, final int at, @NonNull final AirModel.Request request,
                        final boolean spoken)
    {
        requests.add(at, request);
        final List<AirModel.Row> back = rows();
        final String id = AirModel.Item.of(request).id();
        int row = RecyclerView.NO_POSITION;
        for (int i = 0; i < back.size(); i++)
        {
            if (id.equals(back.get(i).id()))
            {
                row = i;
                break;
            }
        }
        final int place = row;
        adapter.submitList(back, () -> {
            if (!spoken)
            {
                return;
            }
            OneShotPreDrawListener.add(shown, () -> {
                // Read here, on the main thread, with no assertion: a failure there would end the app's process.
                final RecyclerView.ItemAnimator animator = shown.getItemAnimator();
                final View card = cardOrNull(request.message.substring(request.message.length() - 1));
                if ((card != null) && (animator != null))
                {
                    animator.isRunning(() -> spokenBeforeShown.set(card.isAccessibilityFocused()));
                }
            });
            AirFocusKeep.giveRowShown(shown, place);
        });
    }

    /** When the toast stood on the screen: shownAt, the first time. */
    private void watch(@NonNull final Snackbar bar)
    {
        bar.getView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(@NonNull final View v)
            {
                shownAt.compareAndSet(0L, SystemClock.uptimeMillis());
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull final View v)
            {
            }
        });
    }

    /** The card of {@code letter} gone, and "Request accepted" on the screen, as the service reads it. */
    private void answered(@NonNull final String letter)
    {
        answered(letter, ACCEPTED);
    }

    /** The card of {@code letter} gone, and the toast's {@code words} on the screen, as the service reads them. */
    private void answered(@NonNull final String letter, @NonNull final String words)
    {
        assertTrue("card " + letter + " gone", waitFor(() -> onMain(() -> cardOrNull(letter) == null), 10_000L));
        assertTrue("'" + words + "' on the screen", waitFor(() -> onScreen(words), 10_000L));
        settle();
        log("card " + letter + " answered, '" + words + "': TalkBack's focus on " + spokenName() + " (the service: "
            + serviceFocus() + "), told " + told + ", the toast shown " + (shownAt.get() - spokenAt.get())
            + " ms after the focus");
    }

    /** The card of {@code letter} back by Undo, and its toast gone. */
    private void back(@NonNull final String letter)
    {
        assertTrue("card " + letter + " back", waitFor(() -> onMain(() -> cardOrNull(letter) != null), 10_000L));
        assertTrue("the toast gone", waitFor(() -> !onScreen(DECLINED), 10_000L));
        settle();
        log("card " + letter + " back: TalkBack's focus on " + spokenName() + " (the service: " + serviceFocus()
            + "), told " + told + ", the card stood with it before it was shown: " + spokenBeforeShown.get());
    }

    /** What the service was told so far forgotten, and when. */
    private void forget()
    {
        told.clear();
        spokenAt.set(0L);
    }

    /** TalkBack's focus put on {@code view}, as its swipe puts it. */
    private void give(@NonNull final View view)
    {
        onMain(() -> view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        settle();
        assertTrue("TalkBack's focus put on " + onMain(() -> named(view)) + "; it is on " + spokenName(),
                   onMain(view::isAccessibilityFocused));
    }

    /** TalkBack's double tap on {@code control}: the click of its node. */
    private void tap(@NonNull final View control)
    {
        assertTrue("the click of " + onMain(() -> named(control)),
                   onMain(() -> control.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)));
    }

    /** A keyboard's focus put on {@code control}. */
    private void focusOn(@NonNull final View control)
    {
        onMain(control::requestFocus);
        settle();
        assertTrue("a keyboard's focus put on " + onMain(() -> named(control)) + "; it is on " + focusName(),
                   onMain(control::isFocused));
    }

    private void assertSpokenOn(@NonNull final String step, @NonNull final View view)
    {
        assertTrue(step + ": TalkBack's focus on " + onMain(() -> named(view)) + "; it is on " + spokenName(),
                   onMain(view::isAccessibilityFocused));
    }

    /** The card of {@code letter} on the list: its row. */
    @NonNull
    private View card(@NonNull final String letter)
    {
        final View card = onMain(() -> cardOrNull(letter));
        assertNotNull("card " + letter, card);
        return card;
    }

    @NonNull
    private View accept(@NonNull final String letter)
    {
        return card(letter).findViewById(R.id.air_request_accept);
    }

    @NonNull
    private View decline(@NonNull final String letter)
    {
        return card(letter).findViewById(R.id.air_request_decline);
    }

    /** Undo of the toast that shows. */
    @NonNull
    private View undo()
    {
        final View undo = onMain(() -> (toast == null) ? null
                                                       : toast.getView().findViewById(
                                                               com.google.android.material.R.id.snackbar_action));
        assertNotNull("Undo on the toast", undo);
        assertTrue("Undo shown", onMain(() -> undo.isShown()));
        return undo;
    }

    /** The row of the card of {@code letter}, by its words, on the main thread; null for none. */
    @Nullable
    private View cardOrNull(@NonNull final String letter)
    {
        final RecyclerView shown = list;
        if (shown == null)
        {
            return null;
        }
        for (int i = 0; i < shown.getChildCount(); i++)
        {
            final View row = shown.getChildAt(i);
            // A card on its way out keeps its words, and no place in the list any more.
            if (letter.equals(letterOf(row))
                && (shown.getChildViewHolder(row).getBindingAdapterPosition() != RecyclerView.NO_POSITION))
            {
                return row;
            }
        }
        return null;
    }

    /**
     * The service told of one move of TalkBack's focus, to the card of {@code letter} as one: the words of the event
     * are the card's, its title and what they wrote, and no other card's.
     */
    private void assertToldCard(@NonNull final String step, @NonNull final String letter)
    {
        final List<String> got = new ArrayList<>(told);
        assertEquals(step + ": told " + got, 1, got.size());
        final String words = got.get(0);
        final String title = app.getString(R.string.air_request_tag);
        assertTrue(step + ": the card's title, '" + title + "', in " + words, words.contains(title));
        assertTrue(step + ": card " + letter + " in " + words, words.contains("Hello from " + letter));
        for (final String other : LETTERS)
        {
            assertFalse(step + ": card " + other + " in " + words,
                        !other.equals(letter) && words.contains("Hello from " + other));
        }
    }

    /** Whether {@code words} stand on the screen, as the service reads it. */
    private static boolean onScreen(@NonNull final String words)
    {
        final AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        return (root != null) && !root.findAccessibilityNodeInfosByText(words).isEmpty();
    }

    /** The letter of the card {@code row} is, by its words; null for a row of none. */
    @Nullable
    private String letterOf(@Nullable final View row)
    {
        final TextView message = (row == null) ? null : row.findViewById(R.id.air_request_message);
        if (message == null)
        {
            return null;
        }
        final String shown = message.getText().toString();
        for (final String letter : LETTERS)
        {
            if (shown.contains("Hello from " + letter))
            {
                return letter;
            }
        }
        return null;
    }

    /** What TalkBack's focus stands on, as the service finds it. */
    @NonNull
    private static String serviceFocus()
    {
        final AccessibilityNodeInfo focus = ui.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        if (focus == null)
        {
            return "nothing";
        }
        return "'" + (TextUtils.isEmpty(focus.getContentDescription()) ? focus.getText()
                                                                         : focus.getContentDescription())
               + "' (" + focus.getClassName() + ", " + focus.getChildCount() + " in it)";
    }

    @NonNull
    private String spokenName()
    {
        return onMain(() -> named(spokenFocus(list)));
    }

    @NonNull
    private String focusName()
    {
        return onMain(() -> named((list == null) ? null : list.getRootView().findFocus()));
    }

    @Nullable
    private static View spokenFocus(@Nullable final View view)
    {
        if (view == null)
        {
            return null;
        }
        if (view.isAccessibilityFocused())
        {
            return view;
        }
        if (view instanceof ViewGroup)
        {
            final ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
            {
                final View found = spokenFocus(group.getChildAt(i));
                if (found != null)
                {
                    return found;
                }
            }
        }
        return null;
    }

    /** A view by its words, and a control of a card by the card's letter as well ("Accept B"). */
    @NonNull
    private String named(@Nullable final View view)
    {
        if (view == null)
        {
            return "nothing";
        }
        String words = null;
        if (!TextUtils.isEmpty(view.getContentDescription()))
        {
            words = view.getContentDescription().toString();
        }
        else if ((view instanceof TextView) && !TextUtils.isEmpty(((TextView) view).getText()))
        {
            words = ((TextView) view).getText().toString();
        }
        final RecyclerView shown = list;
        final View row = (shown == null) ? null : shown.findContainingItemView(view);
        final String letter = letterOf(row);
        if (words == null)
        {
            words = (row == view && letter != null) ? "card" : view.getClass().getSimpleName();
        }
        return (letter == null) ? words : words + " " + letter;
    }

    @NonNull
    private static String words(@NonNull final AccessibilityEvent event)
    {
        return TextUtils.isEmpty(event.getContentDescription()) ? TextUtils.join("", event.getText())
                                                                : event.getContentDescription().toString();
    }

    /** TalkBack's touch exploration for the app, asked by the test's UiAutomation, or given back. */
    private static void spoken(final boolean on)
    {
        final AccessibilityServiceInfo info = ui.getServiceInfo();
        if (on)
        {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        else
        {
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
        }
        ui.setServiceInfo(info);
        final AccessibilityManager manager = (AccessibilityManager) app.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        assertTrue("touch exploration " + (on ? "on" : "off") + " for the app",
                   waitFor(() -> manager.isEnabled() && manager.isTouchExplorationEnabled() == on, 5_000L));
    }

    /** The screen at rest: the drawing done, the events sent. */
    private static void settle()
    {
        instr.waitForIdleSync();
        SystemClock.sleep(500L);
        instr.waitForIdleSync();
    }

    private static void log(@NonNull final String line)
    {
        Log.i(TAG, "accept " + line);
    }

    /**
     * A screen of the app that stays in front: the same one resumed for three seconds, never the start's trampoline
     * (StartMainActivityWrapper), which hands on to the next screen and goes.
     */
    @Nullable
    private static Activity steady()
    {
        Activity last = null;
        long since = 0L;
        final long end = SystemClock.uptimeMillis() + 60_000L;
        while (SystemClock.uptimeMillis() < end)
        {
            final Activity now = resumed();
            if ((now == null) || (now instanceof StartMainActivityWrapper))
            {
                last = null;
            }
            else if (now != last)
            {
                last = now;
                since = SystemClock.uptimeMillis();
            }
            else if (SystemClock.uptimeMillis() - since >= 3000L)
            {
                return now;
            }
            SystemClock.sleep(250L);
        }
        return null;
    }

    @Nullable
    private static Activity resumed()
    {
        return onMain(() -> {
            for (final Activity a : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            {
                return a;
            }
            return null;
        });
    }

    /**
     * What {@code what} gives on the main thread. What fails there fails the test on its own thread: a failure on the
     * main thread would end the app's process, and the run with it.
     */
    private static <T> T onMain(@NonNull final Supplier<T> what)
    {
        final AtomicReference<T> got = new AtomicReference<>();
        final AtomicReference<Throwable> thrown = new AtomicReference<>();
        instr.runOnMainSync(() -> {
            try
            {
                got.set(what.get());
            }
            catch (Throwable t)
            {
                thrown.set(t);
            }
        });
        if (thrown.get() != null)
        {
            throw new AssertionError("on the main thread: " + thrown.get(), thrown.get());
        }
        return got.get();
    }

    private static boolean waitFor(@NonNull final BooleanSupplier condition, final long ms)
    {
        final long end = SystemClock.uptimeMillis() + ms;
        do
        {
            if (condition.getAsBoolean())
            {
                return true;
            }
            SystemClock.sleep(100L);
        }
        while (SystemClock.uptimeMillis() < end);
        return condition.getAsBoolean();
    }
}
