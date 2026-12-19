package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox 9639, 19.12.2026): an activity a recreate made is not made again before it was once in front, so a
 * remake that comes back in onStart (AppCompat's, KqActivity's own) happens once, never in a loop; a person's change of
 * look or language, on a screen in front, still remakes it every time.
 */
public class KqActivityRecreateGuardTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_remade_activity_not_yet_in_front_refuses_another_remake()
    {
        assertFalse("a first remake", KqActivity.refusesRecreate(false, false));
        assertTrue("the loop", KqActivity.refusesRecreate(true, false));
        assertFalse("a remade screen in front, changed by the person", KqActivity.refusesRecreate(true, true));
        assertFalse(KqActivity.refusesRecreate(false, true));
    }

    @Test
    public void the_mark_rides_the_saved_state_of_the_remake()
    {
        final String code = ChatPinsTest.read(JAVA + "KqActivity.java");
        final String create = ChatPinsTest.bare(ChatPinsTest.body(code, "protected void onCreate("));
        assertTrue(create.startsWith(
                "{remade=(savedInstanceState!=null)&&savedInstanceState.getBoolean(STATE_REMADE,false);"));
        final String recreate = ChatPinsTest.bare(ChatPinsTest.body(code, "public void recreate()"));
        ChatPinsTest.assertInOrder(recreate, "if(refusesRecreate(remade,resumedOnce)){", "return;}", "recreating=true;",
                                   "super.recreate();");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(code, "protected void onResume()"))
                           .contains("super.onResume();resumedOnce=true;"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(code, "protected void onSaveInstanceState("))
                           .contains("super.onSaveInstanceState(outState);outState.putBoolean(STATE_REMADE,recreating);"));
    }
}
