package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (links, task 11): the router, the pending slot and the ways in (docs/LINKS.md §7, §8, §9.1, §14.2, §14.4).
 * A link that comes before the profile, at the sign-in, under the PIN or one about to come up waits in the slot and
 * the app starts; the main screen opens its card exactly once, after the unlock, and not over the first-launch ID
 * page. With the app ready the card opens at once. Seven days by the wall clock, last wins, taken once. The VIEW
 * intent goes through LinkActivity whatever the share setting; the Play referrer only ever fills the slot.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class LinkRouterTest
{
    private static final String ISA_ID = "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A";
    private static final String ISA_LINK = "https://khandaq.org/u#1." + ISA_ID + ".AE7226";
    private static final String ISA_LINK_NAMED = "https://khandaq.org/u#1." + ISA_ID
                                                 + ".0JjRgdCwINCU0LDQs9C10YHRgtCw0L3QuA.22A07A";
    private static final String GROUP_LINK =
            "https://khandaq.org/g#1.C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604.6ABFC3";
    private static final String SELF_KEY = "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B2";
    private static final long NOW = 1764547200L;

    /** The app as the router sees it, and what the router asked of it. */
    static class FakeEnv implements LinkRouter.Env
    {
        boolean ready;
        boolean holds;
        long now = NOW;
        final Map<String, String> relations = new HashMap<>();
        int starts;
        final List<String> cards = new ArrayList<>();

        @Override
        public boolean ready(final Context context)
        {
            return ready;
        }

        @Override
        public boolean holdsLinks(final Context context)
        {
            return holds;
        }

        @Nullable
        @Override
        public String selfPublicKey()
        {
            return SELF_KEY;
        }

        @Override
        public String relationOf(final KhandaqLink.Result link)
        {
            final String r = relations.get(link.key());
            return r == null ? KhandaqLink.RELATION_NONE : r;
        }

        @Override
        public long nowSeconds()
        {
            return now;
        }

        @Override
        public void startApp(final Context context)
        {
            starts++;
        }

        @Override
        public void showCard(final Context context, final String text)
        {
            cards.add(text);
        }

        /** KHANDAQ (task 16, stage 5): the links of kind a the router sent on, with the refusal of their look. */
        final List<String> looks = new ArrayList<>();

        @Override
        public void showLook(final Context context, final String text, @Nullable final String refusal)
        {
            looks.add(refusal == null ? text : refusal + " " + text);
        }
    }

    private Context context;
    private FakeEnv env;
    private LinkRouter.Env previous;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        PendingLinkStore.prefs(context).edit().clear().commit();
        env = new FakeEnv();
        previous = LinkRouter.swapEnv(env);
    }

    @After
    public void tearDown()
    {
        LinkRouter.swapEnv(previous);
    }

    // ---- §14.2: cold and warm start, each kind ----

    @Test
    public void a_link_before_the_profile_or_under_a_lock_opens_once_after_the_unlock()
    {
        for (final String link : new String[]{ISA_LINK_NAMED, GROUP_LINK, "tox:" + ISA_ID,
                                              "khandaq://group/C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"})
        {
            env.cards.clear();
            env.starts = 0;
            env.ready = false;
            LinkRouter.open(context, link);
            // Not opened under the lock, and the app starts the way the launcher starts it.
            assertTrue(link, env.cards.isEmpty());
            assertEquals(link, 1, env.starts);
            assertTrue(link, PendingLinkStore.has(context));

            // The main screen comes up on a cold start (onCreateContinue) or a resume, still locked: nothing.
            assertFalse(LinkRouter.deliverPending(context));
            assertTrue(env.cards.isEmpty());
            assertTrue(PendingLinkStore.has(context));

            // Unlocked: the card of the canonical link, once.
            env.ready = true;
            assertTrue(LinkRouter.deliverPending(context));
            assertEquals(Arrays.asList(KhandaqLink.parseLink(link).canonical), env.cards);
            assertFalse(PendingLinkStore.has(context));
            // onCreateContinue and onResume both ask: the second finds nothing.
            assertFalse(LinkRouter.deliverPending(context));
            assertEquals(1, env.cards.size());
        }
    }

    @Test
    public void with_the_app_ready_the_card_opens_at_once_and_nothing_waits()
    {
        env.ready = true;
        LinkRouter.open(context, ISA_LINK_NAMED);
        LinkRouter.open(context, GROUP_LINK);
        assertEquals(Arrays.asList(ISA_LINK_NAMED, GROUP_LINK), env.cards);
        assertEquals(0, env.starts);
        assertFalse(PendingLinkStore.has(context));
    }

    @Test
    public void the_first_launch_id_page_holds_a_waiting_link_until_it_closes()
    {
        env.ready = false;
        LinkRouter.open(context, ISA_LINK);
        env.ready = true;
        env.holds = true;
        assertFalse(LinkRouter.deliverPending(context));
        assertTrue(PendingLinkStore.has(context));
        env.holds = false;
        assertTrue(LinkRouter.deliverPending(context));
        assertEquals(Arrays.asList(ISA_LINK), env.cards);
    }

    @Test
    public void the_id_page_is_up_from_its_mark_until_it_finishes()
    {
        final android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putBoolean(AirFirstLaunchActivity.PREF_ID_PENDING, true).commit();
        assertTrue(AirIdReadyActivity.holdsLinks(context));
        prefs.edit().remove(AirFirstLaunchActivity.PREF_ID_PENDING).commit();
        assertFalse(AirIdReadyActivity.holdsLinks(context));
    }

    // ---- refusals ----

    @Test
    public void a_refused_link_of_ours_waits_and_says_why_after_the_unlock_and_a_foreign_one_is_dropped()
    {
        env.ready = false;
        final String cut = "  https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127\n";
        LinkRouter.open(context, cut);
        assertEquals(1, env.starts);
        env.ready = true;
        assertTrue(LinkRouter.deliverPending(context));
        assertEquals(Arrays.asList(cut.trim()), env.cards);
        final LinkCardModel model = new LinkCardModel(env.cards.get(0), env::relationOf, () -> SELF_KEY,
                                                      LinkCardModelTest.recording(new ArrayList<>()));
        assertEquals(KhandaqLink.Do.SHOW_ERROR, model.decision().action);
        assertEquals(KhandaqLink.MESSAGE_DAMAGED, model.decision().message);

        env.cards.clear();
        env.starts = 0;
        env.ready = false;
        LinkRouter.open(context, "https://example.com/u#1." + ISA_ID + ".AE7226");
        assertFalse(PendingLinkStore.has(context));
        // The person still asked for the app.
        assertEquals(1, env.starts);
        env.ready = true;
        assertFalse(LinkRouter.deliverPending(context));
        assertTrue(env.cards.isEmpty());
    }

    @Test
    public void ready_a_refused_link_opens_the_screen_that_says_why_and_empty_text_nothing()
    {
        env.ready = true;
        LinkRouter.open(context, "https://khandaq.org/u#2." + ISA_ID + ".999FAA");
        LinkRouter.open(context, "   ");
        LinkRouter.open(context, null);
        assertEquals(Arrays.asList("https://khandaq.org/u#2." + ISA_ID + ".999FAA"), env.cards);
        assertEquals(0, env.starts);
    }

    @Test
    public void a_huge_refused_text_is_passed_on_only_as_long_as_it_stays_refused()
    {
        final StringBuilder big = new StringBuilder("https://khandaq.org/u#");
        while (big.length() < 100_000)
        {
            big.append('A');
        }
        // Ready: the screen that says why gets one character past the longest link, still refused as damaged.
        env.ready = true;
        LinkRouter.open(context, big.toString());
        assertEquals(1, env.cards.size());
        final String shown = env.cards.get(0);
        assertEquals(KhandaqLink.MAX_INPUT_CHARS + 1, shown.length());
        assertEquals(KhandaqLink.CODE_TOO_LONG, KhandaqLink.parseLink(shown).code);
        assertEquals(KhandaqLink.MESSAGE_DAMAGED, KhandaqLink.parseLink(shown).message());
        // Not ready: too_long is not kept (only damaged and unsupported_* are, §7), and the app starts.
        env.ready = false;
        LinkRouter.open(context, big.toString());
        assertFalse(PendingLinkStore.has(context));
        assertEquals(1, env.starts);
        // A pair of a surrogate is never cut in two.
        final String pair = big.substring(0, KhandaqLink.MAX_INPUT_CHARS) + "😀tail";
        final String cutPair = LinkRouter.bounded(pair);
        assertEquals(KhandaqLink.MAX_INPUT_CHARS + 2, cutPair.length());
        assertEquals(KhandaqLink.MESSAGE_DAMAGED, KhandaqLink.parseLink(cutPair).message());
        assertEquals(ISA_LINK, LinkRouter.bounded(ISA_LINK));
    }

    // ---- §14.4: the slot ----

    @Test
    public void seven_days_by_the_wall_clock_and_never_from_the_future()
    {
        env.ready = true;
        final long week = KhandaqLink.PENDING_TTL_SECONDS;
        final long[][] cases = {{NOW, NOW, 1}, {NOW - week + 1, NOW, 1}, {NOW - week, NOW, 0}, {NOW + 1, NOW, 0}};
        for (final long[] c : cases)
        {
            env.cards.clear();
            PendingLinkStore.store(context, ISA_LINK, c[0]);
            env.now = c[1];
            assertEquals(Arrays.toString(c), c[2] == 1, LinkRouter.deliverPending(context));
            assertEquals(Arrays.toString(c), c[2] == 1 ? 1 : 0, env.cards.size());
            // Delivered or dropped, the slot is empty afterwards.
            assertFalse(PendingLinkStore.has(context));
        }
    }

    @Test
    public void the_last_link_wins_and_taking_clears_the_slot()
    {
        env.ready = false;
        LinkRouter.open(context, ISA_LINK);
        LinkRouter.open(context, GROUP_LINK);
        assertEquals(GROUP_LINK, PendingLinkStore.take(context, NOW));
        assertNull(PendingLinkStore.take(context, NOW));
        assertFalse(PendingLinkStore.has(context));
    }

    @Test
    public void the_slot_outlives_the_process()
    {
        PendingLinkStore.store(context, ISA_LINK, NOW);
        // Another process reads the same private file.
        assertEquals(ISA_LINK, context.getSharedPreferences(PendingLinkStore.PREFS, Context.MODE_PRIVATE)
                                      .getString("pending_link", null));
        assertEquals(ISA_LINK, PendingLinkStore.take(context, NOW + 60));
    }

    // ---- §9.1: the install referrer ----

    @Test
    public void the_play_referrer_only_fills_the_slot_from_the_install_tap()
    {
        final String referrer = "khandaq://u/1." + ISA_ID + ".AE7226";
        assertTrue(InstallReferrerOnce.keep(context, referrer, NOW - 3600, NOW));
        assertTrue(env.cards.isEmpty());
        assertEquals(0, env.starts);
        // Seven days count from the install tap, not from the first start.
        env.ready = true;
        env.now = NOW - 3600 + KhandaqLink.PENDING_TTL_SECONDS;
        assertFalse(LinkRouter.deliverPending(context));

        assertTrue(InstallReferrerOnce.keep(context, referrer, 0, NOW));
        env.now = NOW + 10;
        assertTrue(LinkRouter.deliverPending(context));
        assertEquals(Arrays.asList(ISA_LINK), env.cards);
    }

    @Test
    public void a_referrer_that_is_not_ours_keeps_nothing()
    {
        assertFalse(InstallReferrerOnce.keep(context, "utm_source=google-play&utm_medium=organic", NOW, NOW));
        assertFalse(InstallReferrerOnce.keep(context, null, NOW, NOW));
        assertFalse(InstallReferrerOnce.keep(context, "", NOW, NOW));
        assertFalse(PendingLinkStore.has(context));
    }

    @Test
    public void a_referrer_still_percent_encoded_is_read_once_decoded()
    {
        final String encoded = "khandaq%3A%2F%2Fu%2F1." + ISA_ID + ".AE7226";
        assertEquals("khandaq://u/1." + ISA_ID + ".AE7226", InstallReferrerOnce.linkOf(encoded));
        assertEquals("KHANDAQ://u/1." + ISA_ID + ".AE7226",
                     InstallReferrerOnce.linkOf("KHANDAQ%3a%2f%2fu%2f1." + ISA_ID + ".AE7226"));
        assertTrue(InstallReferrerOnce.keep(context, encoded, NOW, NOW));
        // The play_store_url of the vectors carries exactly this.
        final String play = KhandaqLink.playStoreUrl(KhandaqLink.KIND_PERSON, ISA_ID);
        final String fromPlay = Uri.parse(play).getQueryParameter("referrer");
        assertEquals("khandaq://u/1." + ISA_ID + ".AE7226", fromPlay);
        assertEquals(ISA_LINK, KhandaqLink.parseLink(InstallReferrerOnce.linkOf(fromPlay)).canonical);
    }

    // ---- the way in: LinkActivity ----

    /** The share setting is not read on this way in: LinkWiringTest holds that in the sources. */
    @Test
    public void a_view_intent_reaches_the_router_once()
    {
        env.ready = true;
        final ActivityController<LinkActivity> first = Robolectric.buildActivity(LinkActivity.class,
                                                                                 view(ISA_LINK_NAMED)).create();
        assertTrue(first.get().isFinishing());
        assertEquals(Arrays.asList(ISA_LINK_NAMED), env.cards);

        // A second link to the same activity: not dropped.
        first.newIntent(view(GROUP_LINK));
        assertEquals(Arrays.asList(ISA_LINK_NAMED, GROUP_LINK), env.cards);

        // Cold: it waits, and the app starts.
        env.ready = false;
        Robolectric.buildActivity(LinkActivity.class, view("tox:" + ISA_ID)).create();
        assertEquals(1, env.starts);
        assertTrue(PendingLinkStore.has(context));

        // Not a VIEW, or a restore after a process death: nothing again.
        Robolectric.buildActivity(LinkActivity.class, new Intent(Intent.ACTION_MAIN)).create();
        Robolectric.buildActivity(LinkActivity.class, view(GROUP_LINK)).create(new android.os.Bundle());
        assertEquals(1, env.starts);
        assertEquals(2, env.cards.size());
    }

    @Test
    public void a_link_never_crashes_the_way_in()
    {
        final FakeEnv failing = new FakeEnv()
        {
            @Override
            public void showCard(final Context context, final String text)
            {
                throw new IllegalStateException("boom");
            }
        };
        failing.ready = true;
        LinkRouter.swapEnv(failing);
        final Activity activity = Robolectric.buildActivity(LinkActivity.class, view(ISA_LINK)).create().get();
        assertTrue(activity.isFinishing());
    }

    // ---- the PIN that is about to come up (AppLockHelper.isLockDue) ----

    @Test
    public void a_pin_due_after_the_timeout_counts_as_locked()
    {
        final android.content.SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        AppLockHelper.markProcessUnlocked();
        AppLockHelper.register((Application) context);
        prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, true).putString(AppLockHelper.PREF_PIN_HASH, "x")
             .putInt(AppLockHelper.PREF_TIMEOUT, 0).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true).commit();
        try
        {
            final ActivityController<Activity> screen = Robolectric.buildActivity(Activity.class).setup();
            assertFalse(AppLockHelper.isLockDue(context));
            // Away from the app longer than the timeout: the next screen asks for the PIN, so a link waits for it.
            screen.pause().stop();
            assertTrue(AppLockHelper.isLockDue(context));
            // A longer timeout: back within it, nothing is due.
            prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 600).commit();
            assertFalse(AppLockHelper.isLockDue(context));
            // Without a PIN (the old password-only lock) there is no gate to wait behind.
            prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 0).remove(AppLockHelper.PREF_PIN_HASH).commit();
            assertFalse(AppLockHelper.isLockDue(context));
            screen.destroy();
        }
        finally
        {
            prefs.edit().clear().commit();
            AppLockHelper.markProcessUnlocked();
        }
    }

    /**
     * KHANDAQ (task 16, stage 5, docs/LINKS.md §7 "ok, a"): a link of kind a opens the import preview of Appearance,
     * never a card and never applied by itself; before the profile or under a lock it waits like every link and opens
     * the preview once after the unlock; a look that does not read says its refusal on the error screen; a person's
     * or a group's link, scanned in Import appearance, still opens its card.
     */
    @Test
    public void a_look_link_opens_the_preview_once_ready_and_a_refused_look_says_why()
    {
        final String look = "https://khandaq.org/a#1.e30.EDB499";
        final String scheme = "khandaq://a/1.e30.EDB499";
        env.ready = true;
        LinkRouter.open(context, look);
        LinkRouter.open(context, "  " + scheme + "\n");
        assertEquals(Arrays.asList(look, scheme), env.looks);
        assertTrue("no card for a look", env.cards.isEmpty());

        env.looks.clear();
        env.ready = false;
        LinkRouter.open(context, look);
        assertTrue("not under the lock", env.looks.isEmpty());
        assertEquals(1, env.starts);
        env.ready = true;
        assertTrue(LinkRouter.deliverPending(context));
        assertEquals(Arrays.asList(look), env.looks);
        assertFalse("once", LinkRouter.deliverPending(context));

        // A look refused for what it holds: its code goes with it (damaged, newer; the envelope's own codes).
        env.looks.clear();
        final String notJson = "https://khandaq.org/a#1.dGhlbWU9YWly.850A4A";
        final String newerTheme = "https://khandaq.org/a#1.eyJ0aGVtZSI6Im5lb24ifQ.29CEFC";
        final String version2 = "https://khandaq.org/a#2.eyJ0aGVtZSI6ImFpciJ9.8580CF";
        for (final String text : new String[]{notJson, newerTheme, version2})
        {
            LinkRouter.open(context, text);
        }
        assertEquals(Arrays.asList(KqExchange.readLink(notJson).code + " " + notJson,
                                   KqExchange.readLink(newerTheme).code + " " + newerTheme,
                                   KqExchange.readLink(version2).code + " " + version2), env.looks);
        assertEquals("damaged", KqExchange.readLink(notJson).code);
        assertEquals("newer", KqExchange.readLink(newerTheme).code);
        assertEquals("unsupported_version", KqExchange.readLink(version2).code);
        // A person's link from the scanner of Import appearance: its card, as any scan.
        LinkRouter.open(context, ISA_LINK);
        assertEquals(Arrays.asList(ISA_LINK), env.cards);
    }

    private static Intent view(final String link)
    {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(link));
    }
}
