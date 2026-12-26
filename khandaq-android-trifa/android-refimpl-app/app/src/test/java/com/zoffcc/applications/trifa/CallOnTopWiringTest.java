package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CALL-04, task 53; docs/CALL-ON-TOP.md section 9): AirCallOnTop's rule where the call screen uses it. The
 * screen goes into picture in picture by the rule wherever it is asked to, with a request that carries what Android
 * 12 and later are told; those take the screen in themselves before it hears that the person leaves, so they are
 * told again each time the answer can change; Android 8 to 11 are asked as the person leaves; Back minimises.
 */
public class CallOnTopWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The call screen's scene, as each use passes it to the rule. */
    private static final String SCENE = "canEnterPip(),Callstate.state,explaining_call_end,isFinishing()";

    private static String activity()
    {
        return read(JAVA + "CallingActivity.java");
    }

    @Test
    public void the_screen_goes_into_picture_in_picture_by_the_rule_with_what_android_12_is_told()
    {
        assertInOrder(bare(body(activity(), "private void enterPipIfPossible()")),
                      "if(!AirCallOnTop.pictureInPicture(" + SCENE + ")){return;}",
                      "enterPictureInPictureMode(call_picture_params());");
    }

    @Test
    public void android_12_and_later_are_told_to_take_the_screen_in_themselves_while_the_rule_says_so()
    {
        final String source = activity();
        assertInOrder(bare(body(source, "private android.app.PictureInPictureParams call_picture_params()")),
                      ".setAspectRatio(newandroid.util.Rational(9,16));",
                      "if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S){builder.setAutoEnterEnabled("
                      + "AirCallOnTop.autoEnter(Build.VERSION.SDK_INT," + SCENE + "));}",
                      "returnbuilder.build();");
        assertInOrder(bare(body(source, "private void update_call_picture()")),
                      "if((Build.VERSION.SDK_INT<Build.VERSION_CODES.S)||!canEnterPip()){return;}",
                      "setPictureInPictureParams(call_picture_params());");
    }

    @Test
    public void they_are_told_again_as_the_screen_comes_back_as_it_says_why_a_call_ended_and_as_the_call_ends()
    {
        final String source = activity();
        assertInOrder(bare(body(source, "protected void onResume()")),
                      "super.onResume();", "update_call_picture();", "if(explaining_call_end){return;}");
        assertInOrder(bare(body(source, "private void end_call_without_microphone()")),
                      "explaining_call_end=true;", "update_call_picture();", "CallAudioService.stop_me(true);");
        assertInOrder(bare(body(source, "public static void close_calling_activity()")),
                      "Callstate.reset_values();", "activity.runOnUiThread(activity::update_call_picture);",
                      "activity.finish();");
    }

    @Test
    public void android_8_to_11_are_asked_as_the_person_leaves_the_screen()
    {
        assertTrue("onUserLeaveHint asks by the rule", bare(body(activity(), "public void onUserLeaveHint()")).contains(
                "if(AirCallOnTop.enterAsLeaving(Build.VERSION.SDK_INT," + SCENE + ")){enterPipIfPossible();}"));
    }

    @Test
    public void back_minimises_the_call_as_the_minimise_does()
    {
        assertTrue("Back minimises by the rule", bare(body(activity(), "public void handleOnBackPressed()")).contains(
                "if(AirCallOnTop.backMinimises(" + SCENE + ")){enterPipIfPossible();}"));
    }
}
