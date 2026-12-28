package com.zoffcc.applications.trifa;

import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility A-13, WCAG 3.3.1, 4.1.3): a caption too long for an album on the preview of what goes. The
 * words under the field are said once as they come, by the line that shows them (SpokenOnce, docs/SPOKEN.md section
 * 5), not again at each key while they stay, and again when they come back; the field reads them as its error while
 * the caption does not fit, and Send stays off. The screen cannot be built in a JVM test here, so its wiring is read
 * from its sources, as the other wiring tests do; MediaPreviewSpokenDeviceTest checks the same on a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaCaptionErrorTest
{
    private static final String PREVIEW = "src/main/java/com/zoffcc/applications/trifa/MediaSendPreviewActivity.java";
    private static final String WORDS = "The caption is too long: shorten it";

    @Test
    public void the_field_reads_the_words_as_its_error_while_the_caption_does_not_fit()
    {
        final AccessibilityNodeInfoCompat info = AccessibilityNodeInfoCompat.obtain();
        MediaSendPreviewActivity.captionErrorOf(info, WORDS);
        assertTrue(info.isContentInvalid());
        assertEquals(WORDS, String.valueOf(info.getError()));
        MediaSendPreviewActivity.captionErrorOf(info, null);
        assertFalse(info.isContentInvalid());
        assertNull(info.getError());
    }

    @Test
    public void the_field_takes_the_words_the_line_under_it_shows()
    {
        final String code = bare(read(PREVIEW));
        assertInOrder(code, "captionError=findViewById(R.id.media_preview_caption_error);",
                      "captionErrorSpoken=newSpokenOnce(captionError);",
                      "ViewCompat.setAccessibilityDelegate(captionField,newAccessibilityDelegateCompat(){",
                      "super.onInitializeAccessibilityNodeInfo(host,info);",
                      "captionErrorOf(info,(captionError.getVisibility()==View.VISIBLE)?captionError.getText():null);");
    }

    @Test
    public void the_words_are_said_once_as_they_come_and_send_stays_off()
    {
        final String code = bare(read(PREVIEW));
        assertInOrder(body(code, "privatevoidrefreshCaptionLimit()"), "finalbooleanallowed=captionAllowed();",
                      "showCaptionLimit(captionError,captionErrorSpoken,allowed);", "sendButton.setEnabled(allowed);",
                      "sendButton.setAlpha(allowed?1f:0.4f);");
        // Whether they come is known before the line shows them: at a key while they stay, they do not come. The line
        // is held from before it comes into sight (APP-13 a3a, LinesHeldBeforeWordsTest).
        assertInOrder(body(code, "staticvoidshowCaptionLimit(finalTextViewerror,finalSpokenOncespoken,"
                                 + "finalbooleanallowed)"),
                      "finalbooleancomes=!allowed&&(error.getVisibility()!=View.VISIBLE);", "if(comes){spoken.hold();}",
                      "error.setVisibility(allowed?View.GONE:View.VISIBLE);", "if(comes){spoken.say(error.getText());}",
                      "elseif(allowed){spoken.end();}");
    }
}
