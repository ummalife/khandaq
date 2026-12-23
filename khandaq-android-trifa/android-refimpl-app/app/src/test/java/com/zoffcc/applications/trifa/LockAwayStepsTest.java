package com.zoffcc.applications.trifa;

import com.zoffcc.applications.trifa.PinActivity.AwayWatch;
import com.zoffcc.applications.trifa.PinActivity.Step;

import org.junit.Test;

import static com.zoffcc.applications.trifa.PinActivity.AWAY_CHECK;
import static com.zoffcc.applications.trifa.PinActivity.AWAY_PIN_KEY;
import static com.zoffcc.applications.trifa.PinActivity.AWAY_STAY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (lock, 23.12.2026; docs/DESIGN-spaces.md 11): the steps after a check of the lock count the app's absence as
 * the lock does. The page of the lock takes no absence of the app (AppLockHelper.isAuthScreen), so before, a page went
 * on at its step however long the phone was left: after Forgot PIN, or after the current PIN in Settings, whoever held
 * it after the interval chose the new PIN or saw the new recovery key. Now a step after the check goes back to it, and
 * the recovery key's page asks the PIN before the key shows again. The decision is a table (PinActivity.afterAway),
 * answered once per return past the interval and never while a try or a write is under way (PinActivity.AwayWatch);
 * unit tests run without the app's resources, so the page's wiring is read in its source.
 */
public class LockAwayStepsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** Every step, back past the interval or not, with its check opened or not: what the page does. */
    private static final Object[][] TABLE = {
            // step, away, opened, what the page does
            {Step.CURRENT, false, false, AWAY_STAY},
            {Step.CURRENT, false, true, AWAY_STAY},
            // A check under way: nothing it opened yet.
            {Step.CURRENT, true, false, AWAY_STAY},
            // A current PIN typed before the absence and answered after it.
            {Step.CURRENT, true, true, AWAY_CHECK},
            {Step.NEW, false, false, AWAY_STAY},
            {Step.NEW, false, true, AWAY_STAY},
            // A new lock's first PIN: nothing to check.
            {Step.NEW, true, false, AWAY_STAY},
            // The new PIN after the current one or after Forgot PIN.
            {Step.NEW, true, true, AWAY_CHECK},
            {Step.REPEAT, false, false, AWAY_STAY},
            {Step.REPEAT, false, true, AWAY_STAY},
            {Step.REPEAT, true, false, AWAY_STAY},
            {Step.REPEAT, true, true, AWAY_CHECK},
            // Forgot PIN's fields are a check themselves.
            {Step.RECOVERY, false, false, AWAY_STAY},
            {Step.RECOVERY, false, true, AWAY_STAY},
            {Step.RECOVERY, true, false, AWAY_STAY},
            {Step.RECOVERY, true, true, AWAY_STAY},
            {Step.PROFILE, false, false, AWAY_STAY},
            {Step.PROFILE, false, true, AWAY_STAY},
            {Step.PROFILE, true, false, AWAY_STAY},
            {Step.PROFILE, true, true, AWAY_STAY},
            // The recovery key's page, whatever made it (a new lock too, with nothing checked before it).
            {Step.KEY, false, false, AWAY_STAY},
            {Step.KEY, false, true, AWAY_STAY},
            {Step.KEY, true, false, AWAY_PIN_KEY},
            {Step.KEY, true, true, AWAY_PIN_KEY},
            // The PIN asked again is the check.
            {Step.AGAIN, false, false, AWAY_STAY},
            {Step.AGAIN, false, true, AWAY_STAY},
            {Step.AGAIN, true, false, AWAY_STAY},
            {Step.AGAIN, true, true, AWAY_STAY},
    };

    // ---- the table ----

    @Test
    public void the_table_covers_every_step_away_or_not_opened_or_not()
    {
        assertEquals("a step added: add its rows", 7, Step.values().length);
        assertEquals(Step.values().length * 4, TABLE.length);
        for (final Step at : Step.values())
        {
            int rows = 0;
            for (final Object[] row : TABLE)
            {
                rows += row[0] == at ? 1 : 0;
            }
            assertEquals(at.name(), 4, rows);
        }
    }

    @Test
    public void each_step_back_from_an_absence_past_the_interval_does_what_the_table_says()
    {
        for (final Object[] row : TABLE)
        {
            final Step at = (Step) row[0];
            final boolean away = (Boolean) row[1];
            final boolean opened = (Boolean) row[2];
            final String name = at + (away ? " away" : " here") + (opened ? ", opened" : ", not opened");
            assertEquals(name, (int) (Integer) row[3], PinActivity.afterAway(away, at, opened));
        }
    }

    // ---- once per return, never while a try or a write is under way ----

    @Test
    public void nothing_is_owed_without_a_return_past_the_interval()
    {
        // A page made after a return knows its count: nothing is owed for it either.
        final AwayWatch watch = new AwayWatch(3);
        watch.started(3);
        assertFalse(watch.owed());
        assertEquals(AWAY_STAY, watch.now(false, Step.NEW, true));
        assertEquals(AWAY_STAY, watch.now(false, Step.KEY, true));
    }

    @Test
    public void a_return_past_the_interval_is_answered_once()
    {
        final AwayWatch watch = new AwayWatch(3);
        watch.started(4);
        assertTrue(watch.owed());
        assertEquals(AWAY_CHECK, watch.now(false, Step.NEW, true));
        assertFalse(watch.owed());
        assertEquals("the check asked again is not voided by the same return", AWAY_STAY,
                     watch.now(false, Step.NEW, true));
        watch.started(4);
        assertFalse("the page starts again with no return since", watch.owed());
        assertEquals(AWAY_STAY, watch.now(false, Step.KEY, true));
    }

    @Test
    public void each_return_past_the_interval_is_answered()
    {
        final AwayWatch watch = new AwayWatch(0);
        watch.started(1);
        assertEquals(AWAY_CHECK, watch.now(false, Step.REPEAT, true));
        watch.started(2);
        assertEquals(AWAY_PIN_KEY, watch.now(false, Step.KEY, false));
        // Two returns while the page was away from the screen: one answer.
        watch.started(4);
        assertEquals(AWAY_PIN_KEY, watch.now(false, Step.KEY, false));
        assertEquals(AWAY_STAY, watch.now(false, Step.KEY, false));
    }

    @Test
    public void the_answer_waits_while_a_try_or_a_write_is_under_way()
    {
        final AwayWatch watch = new AwayWatch(7);
        watch.started(8);
        assertEquals(AWAY_STAY, watch.now(true, Step.REPEAT, true));
        assertEquals(AWAY_STAY, watch.now(true, Step.KEY, true));
        assertTrue("still owed once it ended", watch.owed());
        // The write ended on the recovery key's page.
        assertEquals(AWAY_PIN_KEY, watch.now(false, Step.KEY, true));
        assertFalse(watch.owed());
    }

    @Test
    public void a_step_with_nothing_to_answer_settles_the_return_all_the_same()
    {
        final AwayWatch watch = new AwayWatch(1);
        watch.started(2);
        // A wrong current PIN answered after the return: the check stands, and the return is answered.
        assertEquals(AWAY_STAY, watch.now(false, Step.CURRENT, false));
        assertFalse(watch.owed());
        // The right one typed after it opens the way on.
        assertEquals(AWAY_STAY, watch.now(false, Step.CURRENT, true));
        assertEquals(AWAY_STAY, watch.now(false, Step.NEW, true));
    }

    // ---- the page's wiring ----

    @Test
    public void the_page_looks_at_each_start_and_once_a_try_or_a_write_ended()
    {
        final String pin = pin();
        assertTrue(pin.contains("privatefinalAwayWatchawayWatch=newAwayWatch(AppLockHelper.longLeaves());"));
        assertEquals("super.onStart();awayWatch.started(AppLockHelper.longLeaves());settleAway();",
                     inside(ChatPinsTest.body(pin, "protectedvoidonStart()")));
        assertEquals("returnawayWatch.now(busy,at,forgot||openedMain!=null);",
                     inside(ChatPinsTest.body(pin, "privateintawayNow(finalStepat)")));
        assertEquals("if(step==null||isFinishing()||isDestroyed()){return;}finalintthen=awayNow(step);"
                     + "if(then==AWAY_CHECK){backToCheck();}elseif(then==AWAY_PIN_KEY){askBeforeKey();}",
                     inside(ChatPinsTest.body(pin, "privatevoidsettleAway()")));
        assertTrue(ChatPinsTest.body(pin, "privatevoidsetBusy(finalbooleannow)")
                                .endsWith("if(!now&&awayWatch.owed()){main.post(settle);}}"));
        assertTrue(pin.contains("privatefinalRunnablesettle=this::settleAway;"));
        assertTrue(ChatPinsTest.body(pin, "protectedvoidonDestroy()").contains("main.removeCallbacks(settle);"));
    }

    @Test
    public void a_step_after_the_check_and_a_late_answer_go_back_to_it_and_the_key_waits_for_the_pin()
    {
        final String pin = pin();
        assertTrue("the next step", inside(ChatPinsTest.body(pin, "privatevoidmoveTo(finalStepnext)")).startsWith(
                "if(awayNow(next)==AWAY_CHECK){backToCheck();return;}step=next;"));
        final String key = inside(ChatPinsTest.body(pin, "privatevoidshowKey(finalbyte[]key,finalRunnabledone)"));
        assertTrue("the key's page", key.startsWith(
                "shownKey=key;afterKey=done;if(awayNow(Step.KEY)==AWAY_PIN_KEY){askBeforeKey();return;}"
                + "removeInput();length=0;keyholeHero=pageHero;if(pageHero!=null)"));
        assertTrue("a current PIN answered after the return", ChatPinsTest.body(pin,
                "privatevoidanswered(finalLockSession.Resultresult)").contains(
                "openedMain=result.opened;if(awayNow(Step.CURRENT)==AWAY_CHECK){backToCheck();return;}"
                + "if(MODE_DELETE.equals(mode))"));
    }

    @Test
    public void back_to_the_check_overwrites_what_it_opened_and_asks_it_in_the_lock_s_format()
    {
        final String pin = pin();
        final String back = ChatPinsTest.body(pin, "privatevoidbackToCheck()");
        ChatPinsTest.assertInOrder(back, "biometricCancel.cancel();", "wipeOpened();", "wipeForgot();", "forgot=false;",
                                   "firstEntry=null;", "useFormat(checkFormat);", "showNote(null);",
                                   "moveTo(Step.CURRENT);", "checkWait();");
        assertTrue(pin.contains("checkFormat=format;length=format==LockVault.FORMAT_PASSWORD?0:format;"));
    }

    @Test
    public void the_held_key_shows_again_after_the_pin_of_its_space_only()
    {
        final String pin = pin();
        final String ask = ChatPinsTest.body(pin, "privatevoidaskBeforeKey()");
        ChatPinsTest.assertInOrder(ask, "removeInput();", "pageHero=keyholeHero;keyholeHero=null;",
                                   "column.addView(pageHero,column.indexOfChild(titleView),AirScreenKit.matchWidth());",
                                   "biometrics=false;", "useFormat(format);",
                                   "showNote(MODE_SPACE.equals(mode)?getString(R.string.air_space_pin_note):null);",
                                   "moveTo(Step.AGAIN);", "checkWait();");
        assertFalse("the key stays held", ask.contains("shownKey"));
        assertFalse(ask.contains("afterKey"));
        // The key's page goes whole: its card and its tile with the key and I wrote it down.
        assertTrue(ChatPinsTest.body(pin, "privatevoidremoveInput()").contains(
                "if(\"recovery_key\".equals(tag)||\"recovery_kept\".equals(tag)||\"recovery_card\".equals(tag)"
                + "||\"recovery_hero\".equals(tag))"));
        assertTrue(pin.contains("card.setTag(R.id.air_screen_root,\"recovery_card\");"));
        // Tried at that space's slot only; right, the same key again; else as any try.
        assertTrue(pin.contains("caseAGAIN:attemptAgain(typed);break;"));
        final String again = ChatPinsTest.body(pin, "privatevoidattemptAgain(finalStringtyped)");
        ChatPinsTest.assertInOrder(again, "setBusy(true);", "finalintonly=keySlot;", "lock.attemptAt(typed,only);",
                                   "main.postDelayed(()->answeredAgain(result),Math.max(0L,early));");
        assertEquals("if(!result.right||isDestroyed()||isFinishing()){answered(result);return;}"
                     + "if(result.opened!=null){result.opened.wipe();}setBusy(false);showKey(shownKey,afterKey);",
                     inside(ChatPinsTest.body(pin, "privatevoidansweredAgain(finalLockSession.Resultresult)")));
        assertTrue(pin.contains("keySlot=MODE_SPACE.equals(mode)?1:spaceIndex;"));
        assertTrue("the second space's key after its Forgot PIN",
                   pin.contains("wipeForgot();keySlot=1;showKey(key,()->openSecond(made));"));
        // Its tries count as the lock's; its title is the lock's.
        assertTrue(pin.contains("returnstep==Step.CURRENT||step==Step.RECOVERY||step==Step.PROFILE"
                                + "||step==Step.AGAIN;"));
        assertTrue(pin.contains("caseAGAIN:returnpassword?R.string.air_lock_enter_password"
                                + ":R.string.air_pin_enter_title;"));
    }

    @Test
    public void back_on_the_pin_asked_again_leaves_the_key_unseen_on_a_page_and_nothing_on_the_lock()
    {
        final String back = ChatPinsTest.body(pin(), "privatevoidonBack()");
        ChatPinsTest.assertInOrder(back, "if(step==Step.KEY){declineKey();return;}",
                                   "if(step==Step.AGAIN){if(!unlockMode()&&!busy){declineKey();}return;}",
                                   "if(step==Step.RECOVERY||step==Step.PROFILE)");
    }

    // ---- helpers ----

    private static String pin()
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + "PinActivity.java"));
    }

    /** A body without its outer braces. */
    private static String inside(final String body)
    {
        return body.substring(1, body.length() - 1);
    }
}
