package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (APP-13 a9, docs/SPOKEN.md section 4, the third way): the wiring of the focus that follows a text of ours
 * Not sent from its Retry (RetryFocusTest), by the sources: the entry of the log and the tray of the chat need the
 * app's resources, which the unit tests do not load.
 */
public class RetryFocusWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /**
     * bindState: whether the entry showed this message is read before its mark shows the new state; the entry says it
     * before Retry, going, gives it the focus; and the row of Read more and Retry goes only after that, as a row that
     * goes takes the focus in it with it. Retry is shown and hidden through showRetry alone.
     */
    @Test
    public void the_entry_says_its_new_state_before_retry_going_gives_it_the_focus()
    {
        final String source = read(JAVA + "AirTranscript.java");
        final String state = bare(body(source, "private static void bindState("));
        assertInOrder(state,
                      "finalbooleansameEntry=showed(views.mark.getTag(R.id.air_entry_status),m.id);",
                      "showMark(views.mark,status,m.id,views.metaFill);",
                      "views.container.setContentDescription(spoken(",
                      "showRetry(views.retry,views.container,failed,sameEntry);",
                      "views.meta.setVisibility(failed||showsMore(views)?View.VISIBLE:View.GONE);");
        assertFalse("Retry shown or hidden by hand", state.contains("views.retry.setVisibility("));
        assertInOrder(bare(body(source, "static void showRetry(")),
                      "if(!failed&&sameEntry&&entry!=null&&retry.getVisibility()==View.VISIBLE)"
                      + "{AirFocusKeep.handOver(retry,entry);return;}",
                      "retry.setVisibility(failed?View.VISIBLE:View.GONE);");
    }

    /** A press of Retry lets the focus it holds wait for its text before the text goes again. */
    @Test
    public void a_press_of_retry_lets_its_focus_wait_for_its_text()
    {
        final String state = bare(body(read(JAVA + "AirTranscript.java"), "private static void bindState("));
        assertInOrder(state, "views.retry.setOnClickListener(failed?v->{retried(views.mark,m.id);",
                      "AirRetryFocus.pressed(v,m.id);AirChatPanel.retryEntry(v.getContext(),m);}:null);");
    }

    /**
     * The tray, once it shows its texts and stands still, its height and a row that rises into it moved, gives the
     * focus that waits for one of them to its entry, or to its heading while it is folded.
     */
    @Test
    public void the_tray_gives_the_focus_that_waits_to_the_texts_entry_or_its_heading()
    {
        final String panel = read(JAVA + "AirChatPanel.java");
        assertInOrder(bare(body(panel, "private boolean bindTray(")),
                      "changeTray(change,animate&&(shownBefore!=showNow||(trayExpanded&&idsChanged)));",
                      "followRetry();", "returnfalse;");
        assertInOrder(bare(body(panel, "private void followRetry(")),
                      "finallongid=AirRetryFocus.followed();if(id<0L||!trayIds.contains(id)){return;}",
                      "finalViewrow=trayRows.get(id);if(!destroyed){AirRetryFocus.cameTo(id,trayExpanded&&row!=null"
                      + "?row:trayHead);}",
                      "finalValueAnimatormoving=trayHeight;if(moving==null){OneShotPreDrawListener.add(tray,give);"
                      + "return;}",
                      "publicvoidonAnimationCancel(finalAnimatoranimation){cancelled=true;}",
                      "publicvoidonAnimationEnd(finalAnimatoranimation){if(!cancelled){give.run();}}");
    }
}
